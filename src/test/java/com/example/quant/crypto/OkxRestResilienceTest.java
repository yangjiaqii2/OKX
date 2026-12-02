package com.example.quant.crypto;

import com.example.quant.okxtrade.OkxApiRejectedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OkxRestResilienceTest {

    @Test
    void classifiesEndpointGroupsByOkxPath() {
        assertEquals(OkxRestResilience.EndpointGroup.MARKET_CANDLES,
                OkxRestResilience.classify("/api/v5/market/candles?instId=BTC-USDT-SWAP"));
        assertEquals(OkxRestResilience.EndpointGroup.MARKET_BOOKS,
                OkxRestResilience.classify("/api/v5/market/books?instId=BTC-USDT-SWAP&sz=50"));
        assertEquals(OkxRestResilience.EndpointGroup.RUBIK_STAT,
                OkxRestResilience.classify("/api/v5/rubik/stat/contracts/open-interest-history"));
        assertEquals(OkxRestResilience.EndpointGroup.ACCOUNT,
                OkxRestResilience.classify("/api/v5/account/balance"));
        assertEquals(OkxRestResilience.EndpointGroup.TRADE,
                OkxRestResilience.classify("/api/v5/trade/order"));
        assertEquals(OkxRestResilience.EndpointGroup.PUBLIC_DATA,
                OkxRestResilience.classify("/api/v5/public/funding-rate"));
    }

    @Test
    void retriesHttp429WithBackoffAndRecordsMetric() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        OkxRestResilience resilience = new OkxRestResilience(registry, Duration.ofMillis(10), 3, Duration.ofSeconds(2));
        AtomicInteger attempts = new AtomicInteger();

        String result = resilience.execute("/api/v5/market/candles", "GET", () -> {
            if (attempts.incrementAndGet() < 3) {
                throw new IllegalStateException("OKX HTTP 429: Too Many Requests");
            }
            return "OK";
        });

        assertEquals("OK", result);
        assertEquals(3, attempts.get());
        double hits = registry.get("okx.rest.rate_limit_hit")
                .tag("group", "okx-market-candles")
                .tag("code", "HTTP_429")
                .counter()
                .count();
        assertEquals(2.0, hits);
    }

    @Test
    void retriesOkx50011OnPostAndRecordsMetric() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        OkxRestResilience resilience = new OkxRestResilience(registry, Duration.ofMillis(10), 3, Duration.ofSeconds(2));
        AtomicInteger attempts = new AtomicInteger();

        String result = resilience.execute("/api/v5/trade/order", "POST", () -> {
            if (attempts.incrementAndGet() == 1) {
                throw new OkxApiRejectedException("OKX code=50011, msg=Rate limit reached");
            }
            return "SUBMITTED";
        });

        assertEquals("SUBMITTED", result);
        assertEquals(2, attempts.get());
        double hits = registry.get("okx.rest.rate_limit_hit")
                .tag("group", "okx-trade")
                .tag("code", "OKX_50011")
                .counter()
                .count();
        assertEquals(1.0, hits);
    }

    @Test
    void doesNotBlindlyRetryPostOnIoException() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        OkxRestResilience resilience = new OkxRestResilience(registry, Duration.ofMillis(10), 3, Duration.ofSeconds(2));
        AtomicInteger attempts = new AtomicInteger();

        assertThrows(IllegalStateException.class, () ->
                resilience.execute("/api/v5/trade/order", "POST", () -> {
                    attempts.incrementAndGet();
                    throw new IllegalStateException("OKX request failed", new IOException("connection reset"));
                }));

        assertEquals(1, attempts.get());
    }

    @Test
    void businessRejectionDoesNotOpenCircuitBreaker() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        OkxRestResilience resilience = new OkxRestResilience(registry, Duration.ofMillis(5), 1, Duration.ofSeconds(2));

        for (int i = 0; i < 15; i++) {
            assertThrows(OkxApiRejectedException.class, () ->
                    resilience.execute("/api/v5/trade/order", "POST", () -> {
                        throw new OkxApiRejectedException("OKX code=51008, msg=Insufficient balance");
                    }));
        }

        assertEquals(CircuitBreaker.State.CLOSED,
                resilience.circuitBreaker(OkxRestResilience.EndpointGroup.TRADE).getState());
    }
}
