package com.example.quant.crypto;

import com.example.quant.okxtrade.OkxApiRejectedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.core.IntervalFunction;
import io.github.resilience4j.micrometer.tagged.TaggedCircuitBreakerMetrics;
import io.github.resilience4j.micrometer.tagged.TaggedRateLimiterMetrics;
import io.github.resilience4j.micrometer.tagged.TaggedRetryMetrics;
import io.github.resilience4j.ratelimiter.RateLimiter;
import io.github.resilience4j.ratelimiter.RateLimiterConfig;
import io.github.resilience4j.ratelimiter.RateLimiterRegistry;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.retry.RetryRegistry;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * OKX REST 接口分组限流、429/50011 指数退避重试与熔断保护（基于 Resilience4j）。
 *
 * <p>分组限频依据 OKX V5 REST 官方文档（2 秒窗口，预留 ~10% 安全余量）：
 * <ul>
 *   <li>{@code MARKET_CANDLES} ({@code /api/v5/market/candles}, {@code history-candles}): 官方 20/2s -> 18/2s</li>
 *   <li>{@code MARKET_BOOKS} ({@code /api/v5/market/books}): 官方 20/2s -> 18/2s</li>
 *   <li>{@code MARKET_OTHER} ({@code /api/v5/market/*}): 官方 20/2s -> 18/2s</li>
 *   <li>{@code PUBLIC_DATA} ({@code /api/v5/public/*}, {@code /api/v5/support/*}): 官方 20/2s -> 18/2s</li>
 *   <li>{@code RUBIK_STAT} ({@code /api/v5/rubik/*}): 官方 10/2s -> 9/2s</li>
 *   <li>{@code ACCOUNT} ({@code /api/v5/account/*}): 官方 10/2s -> 9/2s</li>
 *   <li>{@code TRADE} ({@code /api/v5/trade/*}): 官方 60/2s -> 50/2s</li>
 * </ul>
 *
 * <p>重试安全规则：
 * <ul>
 *   <li>GET 请求：对 HTTP 429、OKX 50011、HTTP 5xx 及瞬态 IO/超时做指数退避重试。</li>
 *   <li>POST 请求：<b>仅</b>对明确未执行即被限流拒绝的 HTTP 429 / OKX 50011 重试；
 *       对 5xx / IO / 超时<b>绝不</b>盲目重试，交由 {@code OkxTradeAdapter} 的 {@code clOrdId} 对账恢复。</li>
 * </ul>
 */
@Component
public class OkxRestResilience {
    private static final Logger log = LoggerFactory.getLogger(OkxRestResilience.class);

    public enum EndpointGroup {
        MARKET_CANDLES("okx-market-candles", 18, Duration.ofSeconds(2)),
        MARKET_BOOKS("okx-market-books", 18, Duration.ofSeconds(2)),
        MARKET_OTHER("okx-market-other", 18, Duration.ofSeconds(2)),
        PUBLIC_DATA("okx-public-data", 18, Duration.ofSeconds(2)),
        RUBIK_STAT("okx-rubik-stat", 9, Duration.ofSeconds(2)),
        ACCOUNT("okx-account", 9, Duration.ofSeconds(2)),
        TRADE("okx-trade", 50, Duration.ofSeconds(2));

        private final String id;
        private final int limitForPeriod;
        private final Duration refreshPeriod;

        EndpointGroup(String id, int limitForPeriod, Duration refreshPeriod) {
            this.id = id;
            this.limitForPeriod = limitForPeriod;
            this.refreshPeriod = refreshPeriod;
        }

        public String id() {
            return id;
        }

        public int limitForPeriod() {
            return limitForPeriod;
        }

        public Duration refreshPeriod() {
            return refreshPeriod;
        }
    }

    private final RateLimiterRegistry rateLimiterRegistry;
    private final RetryRegistry retryRegistry;
    private final CircuitBreakerRegistry circuitBreakerRegistry;
    private final MeterRegistry meterRegistry;
    private final Map<EndpointGroup, RateLimiter> rateLimiters = new EnumMap<>(EndpointGroup.class);
    private final Map<EndpointGroup, CircuitBreaker> circuitBreakers = new EnumMap<>(EndpointGroup.class);
    private final Map<EndpointGroup, Retry> getRetries = new EnumMap<>(EndpointGroup.class);
    private final Map<EndpointGroup, Retry> postRetries = new EnumMap<>(EndpointGroup.class);

    @Autowired
    public OkxRestResilience(MeterRegistry meterRegistry) {
        this(meterRegistry, Duration.ofMillis(300), 3, Duration.ofSeconds(4));
    }

    public static OkxRestResilience defaultInstance() {
        return new OkxRestResilience(new SimpleMeterRegistry(), Duration.ofMillis(300), 3, Duration.ofSeconds(4));
    }

    OkxRestResilience(MeterRegistry meterRegistry, Duration initialBackoff, int maxAttempts, Duration rateLimitTimeout) {
        this.meterRegistry = meterRegistry == null ? new SimpleMeterRegistry() : meterRegistry;
        this.rateLimiterRegistry = RateLimiterRegistry.ofDefaults();
        this.retryRegistry = RetryRegistry.ofDefaults();
        this.circuitBreakerRegistry = CircuitBreakerRegistry.ofDefaults();

        IntervalFunction backoff = IntervalFunction.ofExponentialRandomBackoff(
                initialBackoff.toMillis(), 2.0, 0.25);

        for (EndpointGroup group : EndpointGroup.values()) {
            RateLimiterConfig rlConfig = RateLimiterConfig.custom()
                    .limitForPeriod(group.limitForPeriod())
                    .limitRefreshPeriod(group.refreshPeriod())
                    .timeoutDuration(rateLimitTimeout)
                    .build();
            rateLimiters.put(group, rateLimiterRegistry.rateLimiter(group.id(), rlConfig));

            CircuitBreakerConfig cbConfig = CircuitBreakerConfig.custom()
                    .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                    .slidingWindowSize(20)
                    .minimumNumberOfCalls(10)
                    .failureRateThreshold(50.0f)
                    .waitDurationInOpenState(Duration.ofSeconds(15))
                    .permittedNumberOfCallsInHalfOpenState(3)
                    .recordException(OkxRestResilience::countsAsCircuitFailure)
                    .build();
            circuitBreakers.put(group, circuitBreakerRegistry.circuitBreaker(group.id(), cbConfig));

            RetryConfig getRetryConfig = RetryConfig.custom()
                    .maxAttempts(Math.max(1, maxAttempts))
                    .intervalFunction(backoff)
                    .retryOnException(OkxRestResilience::isRetryableForGet)
                    .build();
            Retry getRetry = retryRegistry.retry(group.id() + "-get", getRetryConfig);
            getRetry.getEventPublisher().onRetry(event ->
                    log.warn("OKX REST retry group={} method=GET attempt={} reason={}",
                            group.id(), event.getNumberOfRetryAttempts(),
                            event.getLastThrowable() == null ? "-" : event.getLastThrowable().getMessage()));
            getRetries.put(group, getRetry);

            RetryConfig postRetryConfig = RetryConfig.custom()
                    .maxAttempts(Math.max(1, maxAttempts))
                    .intervalFunction(backoff)
                    .retryOnException(OkxRestResilience::isRateLimitFailure)
                    .build();
            Retry postRetry = retryRegistry.retry(group.id() + "-post", postRetryConfig);
            postRetry.getEventPublisher().onRetry(event ->
                    log.warn("OKX REST rate-limit retry group={} method=POST attempt={} reason={}",
                            group.id(), event.getNumberOfRetryAttempts(),
                            event.getLastThrowable() == null ? "-" : event.getLastThrowable().getMessage()));
            postRetries.put(group, postRetry);
        }

        TaggedRateLimiterMetrics.ofRateLimiterRegistry(rateLimiterRegistry).bindTo(this.meterRegistry);
        TaggedRetryMetrics.ofRetryRegistry(retryRegistry).bindTo(this.meterRegistry);
        TaggedCircuitBreakerMetrics.ofCircuitBreakerRegistry(circuitBreakerRegistry).bindTo(this.meterRegistry);
    }

    public <T> T execute(String path, String method, Supplier<T> supplier) {
        EndpointGroup group = classify(path);
        boolean isPost = "POST".equalsIgnoreCase(method);
        RateLimiter rateLimiter = rateLimiters.get(group);
        CircuitBreaker circuitBreaker = circuitBreakers.get(group);
        Retry retry = isPost ? postRetries.get(group) : getRetries.get(group);

        Supplier<T> guarded = () -> {
            try {
                T result = supplier.get();
                incrementRequest(group, isPost ? "POST" : "GET", "success");
                return result;
            } catch (RuntimeException ex) {
                if (isHttp429(ex)) {
                    incrementRateLimitHit(group, "HTTP_429");
                } else if (isOkx50011(ex)) {
                    incrementRateLimitHit(group, "OKX_50011");
                }
                incrementRequest(group, isPost ? "POST" : "GET", "error");
                throw ex;
            }
        };

        Supplier<T> withRateLimiter = RateLimiter.decorateSupplier(rateLimiter, guarded);
        Supplier<T> withCircuitBreaker = CircuitBreaker.decorateSupplier(circuitBreaker, withRateLimiter);
        Supplier<T> withRetry = Retry.decorateSupplier(retry, withCircuitBreaker);
        return withRetry.get();
    }

    public static EndpointGroup classify(String path) {
        if (path == null || path.isBlank()) {
            return EndpointGroup.PUBLIC_DATA;
        }
        String normalized = path.trim();
        if (normalized.startsWith("/api/v5/market/candles")
                || normalized.startsWith("/api/v5/market/history-candles")) {
            return EndpointGroup.MARKET_CANDLES;
        }
        if (normalized.startsWith("/api/v5/market/books")) {
            return EndpointGroup.MARKET_BOOKS;
        }
        if (normalized.startsWith("/api/v5/market/")) {
            return EndpointGroup.MARKET_OTHER;
        }
        if (normalized.startsWith("/api/v5/rubik/")) {
            return EndpointGroup.RUBIK_STAT;
        }
        if (normalized.startsWith("/api/v5/account/")) {
            return EndpointGroup.ACCOUNT;
        }
        if (normalized.startsWith("/api/v5/trade/")) {
            return EndpointGroup.TRADE;
        }
        return EndpointGroup.PUBLIC_DATA;
    }

    public MeterRegistry meterRegistry() {
        return meterRegistry;
    }

    public CircuitBreaker circuitBreaker(EndpointGroup group) {
        return circuitBreakers.get(group);
    }

    static boolean isRateLimitFailure(Throwable ex) {
        return isHttp429(ex) || isOkx50011(ex);
    }

    static boolean isRetryableForGet(Throwable ex) {
        if (isRateLimitFailure(ex)) {
            return true;
        }
        if (ex instanceof OkxApiRejectedException) {
            return false;
        }
        String message = ex == null ? "" : String.valueOf(ex.getMessage());
        if (message.startsWith("OKX HTTP 5")) {
            return true;
        }
        Throwable cause = ex;
        while (cause != null) {
            if (cause instanceof HttpTimeoutException || cause instanceof IOException) {
                return true;
            }
            cause = cause.getCause();
        }
        return false;
    }

    private static boolean countsAsCircuitFailure(Throwable ex) {
        if (ex instanceof OkxApiRejectedException && !isOkx50011(ex)) {
            // 业务拒绝（如 51008 余额不足、51016 重复 clOrdId）不是基础设施故障，不触发熔断
            return false;
        }
        if (isRateLimitFailure(ex)) {
            return true;
        }
        String message = ex == null ? "" : String.valueOf(ex.getMessage());
        if (message.startsWith("OKX HTTP 5")) {
            return true;
        }
        Throwable cause = ex;
        while (cause != null) {
            if (cause instanceof HttpTimeoutException || cause instanceof IOException) {
                return true;
            }
            cause = cause.getCause();
        }
        return false;
    }

    private static boolean isHttp429(Throwable ex) {
        if (ex == null || ex.getMessage() == null) {
            return false;
        }
        return ex.getMessage().startsWith("OKX HTTP 429");
    }

    private static boolean isOkx50011(Throwable ex) {
        if (ex == null) {
            return false;
        }
        String msg = ex.getMessage();
        return msg != null && (msg.contains("code=50011") || msg.contains("sCode=50011") || msg.contains("\"50011\""));
    }

    private void incrementRateLimitHit(EndpointGroup group, String code) {
        Counter.builder("okx.rest.rate_limit_hit")
                .tag("group", group.id())
                .tag("code", code)
                .register(meterRegistry)
                .increment();
    }

    private void incrementRequest(EndpointGroup group, String method, String outcome) {
        Counter.builder("okx.rest.requests")
                .tag("group", group.id())
                .tag("method", method)
                .tag("outcome", outcome)
                .register(meterRegistry)
                .increment();
    }
}
