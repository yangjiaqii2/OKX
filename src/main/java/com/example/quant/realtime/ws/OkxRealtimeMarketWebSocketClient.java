package com.example.quant.realtime.ws;

import com.example.quant.agent.platform.AgentSymbolBindingService;
import com.example.quant.config.RealtimeProperties;
import com.example.quant.config.TradingMode;
import com.example.quant.config.TradingProperties;
import com.example.quant.realtime.event.MarketEvent;
import com.example.quant.realtime.event.MarketEventListener;
import com.example.quant.realtime.event.MarketEventSource;
import com.example.quant.realtime.state.InMemoryMarketStateStore;
import com.example.quant.replay.MarketCandle1mEntity;
import com.example.quant.replay.MarketCandle1mService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.annotation.PreDestroy;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * P4 OKX 实时行情双端点 WebSocket 客户端（独立于现有 Private WS）：
 * <ul>
 *   <li>Public 端点（{@code /ws/v5/public}）：订阅已绑定币种的 {@code tickers}、{@code books5}、{@code trades}</li>
 *   <li>Business 端点（{@code /ws/v5/business}）：订阅已绑定币种的 {@code candle1m}（OKX V5 官方已迁移至 business 端点，且省略已弃用的 8443 端口）</li>
 *   <li>支持运行期动态增减订阅、心跳检测、指数退避+抖动重连、重连后自动 REST 补齐 1m K 线</li>
 *   <li>热路径仅更新 {@link InMemoryMarketStateStore} 并派发内存事件；已收盘 1m K 线异步批量落库</li>
 * </ul>
 */
@Service
public class OkxRealtimeMarketWebSocketClient implements MarketEventSource, AgentSymbolBindingService.BindingChangeListener {
    private static final Logger log = LoggerFactory.getLogger(OkxRealtimeMarketWebSocketClient.class);
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(6);

    @FunctionalInterface
    public interface WsConnector {
        CompletableFuture<WebSocket> connect(URI uri, WebSocket.Listener listener);
    }

    private final RealtimeProperties properties;
    private final TradingProperties tradingProperties;
    private final InMemoryMarketStateStore stateStore;
    private final MarketCandle1mService candle1mService;
    private final ObjectMapper objectMapper;
    private final WsConnector connector;
    private final Clock clock;

    private final Map<String, List<MarketEventListener>> listenersBySymbol = new ConcurrentHashMap<>();
    private final Set<String> desiredSymbols = ConcurrentHashMap.newKeySet();
    private final ConcurrentLinkedQueue<MarketCandle1mEntity> pendingCandleFlush = new ConcurrentLinkedQueue<>();
    private final ExecutorService asyncIoPool = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "okx-ws-async-io");
        t.setDaemon(true);
        return t;
    });

    private final EndpointSession publicSession;
    private final EndpointSession businessSession;
    private volatile AgentSymbolBindingService bindingService;

    private final Timer messageLatencyTimer;
    private final Counter disconnectCounter;
    private final Counter droppedCounter;
    private final Counter backfillCounter;
    private volatile boolean started;

    @Autowired
    public OkxRealtimeMarketWebSocketClient(
            RealtimeProperties properties,
            TradingProperties tradingProperties,
            InMemoryMarketStateStore stateStore,
            @Autowired(required = false) MarketCandle1mService candle1mService,
            @Autowired(required = false) AgentSymbolBindingService bindingService,
            ObjectMapper objectMapper,
            MeterRegistry meterRegistry
    ) {
        this(properties, tradingProperties, stateStore, candle1mService, objectMapper, meterRegistry,
                (uri, listener) -> HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build()
                        .newWebSocketBuilder().connectTimeout(CONNECT_TIMEOUT).buildAsync(uri, listener),
                Clock.systemUTC());
        if (bindingService != null) {
            this.bindingService = bindingService;
            bindingService.addBindingChangeListener(this);
        }
    }

    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    public void syncOnStartup() {
        AgentSymbolBindingService svc = this.bindingService;
        if (svc != null && properties.ws().enabled()) {
            try {
                Set<String> active = svc.activeBoundSymbols();
                if (!active.isEmpty()) {
                    onBindingsChanged(active);
                }
            } catch (Exception ex) {
                log.warn("OkxRealtimeMarketWebSocketClient startup sync failed: {}", ex.getMessage());
            }
        }
    }

    OkxRealtimeMarketWebSocketClient(
            RealtimeProperties properties,
            TradingProperties tradingProperties,
            InMemoryMarketStateStore stateStore,
            MarketCandle1mService candle1mService,
            ObjectMapper objectMapper,
            MeterRegistry meterRegistry,
            WsConnector connector,
            Clock clock
    ) {
        this.properties = properties == null ? new RealtimeProperties() : properties;
        this.tradingProperties = tradingProperties;
        this.stateStore = stateStore;
        this.candle1mService = candle1mService;
        this.objectMapper = objectMapper == null ? new ObjectMapper() : objectMapper;
        this.connector = connector;
        this.clock = clock == null ? Clock.systemUTC() : clock;

        this.publicSession = new EndpointSession("public", List.of("tickers", "books5", "trades", "mark-price"));
        this.businessSession = new EndpointSession("business", List.of("candle1m"));

        this.messageLatencyTimer = Timer.builder("quant.ws.message.latency")
                .description("OKX WS message latency from exchange timestamp to local receive")
                .publishPercentileHistogram()
                .register(meterRegistry);
        this.disconnectCounter = Counter.builder("quant.ws.disconnects")
                .description("OKX realtime WS disconnect count")
                .register(meterRegistry);
        this.droppedCounter = Counter.builder("quant.ws.messages.dropped")
                .description("Dropped malformed or out-of-order WS messages")
                .register(meterRegistry);
        this.backfillCounter = Counter.builder("quant.ws.reconnect.backfills")
                .description("REST 1m candle backfills triggered after WS reconnect")
                .register(meterRegistry);
        Gauge.builder("quant.ws.subscriptions", desiredSymbols, Set::size)
                .description("Active subscribed symbols on realtime WS")
                .register(meterRegistry);
    }

    @Override
    public void subscribe(String symbol, MarketEventListener listener) {
        if (symbol == null || symbol.isBlank() || listener == null) {
            return;
        }
        String key = symbol.trim().toUpperCase(Locale.ROOT);
        listenersBySymbol.computeIfAbsent(key, k -> new CopyOnWriteArrayList<>()).add(listener);
        if (desiredSymbols.add(key)) {
            syncSubscriptions();
        }
    }

    @Override
    public void unsubscribe(String symbol, MarketEventListener listener) {
        if (symbol == null || symbol.isBlank() || listener == null) {
            return;
        }
        String key = symbol.trim().toUpperCase(Locale.ROOT);
        List<MarketEventListener> list = listenersBySymbol.get(key);
        if (list != null) {
            list.remove(listener);
            if (list.isEmpty()) {
                listenersBySymbol.remove(key);
                if (desiredSymbols.remove(key)) {
                    syncSubscriptions();
                }
            }
        }
    }

    @Override
    public void onBindingsChanged(Set<String> activeSymbols) {
        Set<String> target = new HashSet<>();
        if (activeSymbols != null) {
            activeSymbols.forEach(s -> {
                if (s != null && !s.isBlank()) {
                    target.add(s.trim().toUpperCase(Locale.ROOT));
                }
            });
        }
        target.addAll(listenersBySymbol.keySet());
        desiredSymbols.retainAll(target);
        desiredSymbols.addAll(target);
        syncSubscriptions();
    }

    @Override
    public Set<String> subscribedSymbols() {
        return Set.copyOf(desiredSymbols);
    }

    @Override
    public void start() {
        started = true;
        maintainConnections();
    }

    @Override
    @PreDestroy
    public void stop() {
        started = false;
        publicSession.close();
        businessSession.close();
        flushConfirmedCandles();
        asyncIoPool.shutdownNow();
    }

    @Scheduled(fixedDelay = 1000L, initialDelay = 5000L)
    public void maintainConnections() {
        if (!properties.ws().enabled() && !started) {
            return;
        }
        if (desiredSymbols.isEmpty()) {
            return;
        }
        Instant now = clock.instant();
        publicSession.maintain(resolveUri(true), now);
        businessSession.maintain(resolveUri(false), now);
    }

    @Scheduled(fixedDelay = 5000L, initialDelay = 10000L)
    public void flushConfirmedCandles() {
        if (candle1mService == null || pendingCandleFlush.isEmpty()) {
            return;
        }
        Map<String, List<MarketCandle1mEntity>> bySymbol = new ConcurrentHashMap<>();
        MarketCandle1mEntity item;
        int drained = 0;
        while (drained < 500 && (item = pendingCandleFlush.poll()) != null) {
            bySymbol.computeIfAbsent(item.getSymbol(), k -> new ArrayList<>()).add(item);
            drained++;
        }
        bySymbol.forEach((sym, list) -> {
            try {
                candle1mService.upsertCandles(sym, list);
            } catch (RuntimeException ex) {
                log.warn("Async 1m candle flush failed symbol={} count={}: {}", sym, list.size(), ex.getMessage());
            }
        });
    }

    /**
     * 解析并处理一条原始 OKX WS JSON 文本帧（package-private 便于单元测试与故障注入）。
     */
    void handleRawMessage(String endpointName, String raw) {
        if (raw == null || raw.isBlank() || "pong".equals(raw)) {
            return;
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(raw);
        } catch (Exception ex) {
            droppedCounter.increment();
            return;
        }
        String event = root.path("event").asText("");
        if ("subscribe".equals(event) || "unsubscribe".equals(event)) {
            return;
        }
        if ("error".equals(event)) {
            log.warn("OKX realtime WS error endpoint={} code={} msg={}",
                    endpointName, root.path("code").asText(""), root.path("msg").asText(""));
            droppedCounter.increment();
            return;
        }
        String channel = root.path("arg").path("channel").asText("");
        String instId = root.path("arg").path("instId").asText("").trim().toUpperCase(Locale.ROOT);
        JsonNode data = root.path("data");
        if (channel.isEmpty() || instId.isEmpty() || !data.isArray() || data.isEmpty()) {
            return;
        }
        Instant now = clock.instant();
        for (JsonNode row : data) {
            MarketEvent parsed = parseEvent(channel, instId, row, now);
            if (parsed == null) {
                droppedCounter.increment();
                continue;
            }
            if (parsed.eventTime() != null && !now.isBefore(parsed.eventTime())) {
                long latencyMs = Duration.between(parsed.eventTime(), now).toMillis();
                if (latencyMs >= 0 && latencyMs < 60_000L) {
                    messageLatencyTimer.record(latencyMs, TimeUnit.MILLISECONDS);
                }
            }
            boolean accepted = stateStore.accept(parsed);
            if (!accepted) {
                droppedCounter.increment();
                continue;
            }
            if (parsed instanceof MarketEvent.CandleEvent ce && ce.confirmed()) {
                enqueueConfirmedCandle(ce);
            }
            dispatchToListeners(instId, parsed);
        }
    }

    private MarketEvent parseEvent(String channel, String instId, JsonNode row, Instant now) {
        try {
            if ("mark-price".equals(channel)) {
                Instant ts = parseMillis(row.path("ts").asText(""));
                BigDecimal px = parseDecimal(row.path("markPx").asText(""));
                if (!instId.equals(row.path("instId").asText("")) || ts == null || ts.isAfter(now)
                        || px == null || px.signum() <= 0)
                    return null;
                return new MarketEvent.MarkEvent(instId,px,ts,now);
            }
            if ("tickers".equals(channel)) {
                Instant ts = parseMillis(row.path("ts").asText(""));
                BigDecimal last = parseDecimal(row.path("last").asText(""));
                BigDecimal bid = parseDecimal(row.path("bidPx").asText(""));
                BigDecimal ask = parseDecimal(row.path("askPx").asText(""));
                BigDecimal vol24h = parseDecimal(row.path("volCcy24h").asText(""));
                if (ts == null || last == null) return null;
                return new MarketEvent.TickEvent(instId, last, bid, ask, vol24h, ts, now);
            }
            if ("books5".equals(channel)) {
                Instant ts = parseMillis(row.path("ts").asText(""));
                List<MarketEvent.BookLevel> bids = parseLevels(row.path("bids"));
                List<MarketEvent.BookLevel> asks = parseLevels(row.path("asks"));
                Long checksum = row.has("checksum") ? row.path("checksum").asLong() : null;
                if (ts == null || bids.isEmpty() || asks.isEmpty()) return null;
                return new MarketEvent.BookEvent(instId, bids, asks, checksum, ts, now);
            }
            if ("trades".equals(channel)) {
                Instant ts = parseMillis(row.path("ts").asText(""));
                String tradeId = row.path("tradeId").asText("");
                String side = row.path("side").asText("");
                BigDecimal px = parseDecimal(row.path("px").asText(""));
                BigDecimal sz = parseDecimal(row.path("sz").asText(""));
                if (ts == null || px == null || sz == null) return null;
                return new MarketEvent.TradeEvent(instId, tradeId, side, px, sz, ts, now);
            }
            if (channel.startsWith("candle") && row.isArray() && row.size() >= 9) {
                Instant openTime = parseMillis(row.get(0).asText(""));
                BigDecimal open = parseDecimal(row.get(1).asText(""));
                BigDecimal high = parseDecimal(row.get(2).asText(""));
                BigDecimal low = parseDecimal(row.get(3).asText(""));
                BigDecimal close = parseDecimal(row.get(4).asText(""));
                BigDecimal vol = parseDecimal(row.get(5).asText(""));
                boolean confirmed = "1".equals(row.get(8).asText("0"));
                if (openTime == null || open == null || high == null || low == null || close == null || vol == null) {
                    return null;
                }
                return new MarketEvent.CandleEvent(instId, channel.substring("candle".length()),
                        openTime, open, high, low, close, vol, confirmed, now, now);
            }
        } catch (RuntimeException ex) {
            return null;
        }
        return null;
    }

    private void enqueueConfirmedCandle(MarketEvent.CandleEvent ce) {
        MarketCandle1mEntity e = new MarketCandle1mEntity();
        e.setSymbol(ce.symbol());
        e.setOpenTime(ce.openTime());
        e.setOpenPrice(ce.open());
        e.setHighPrice(ce.high());
        e.setLowPrice(ce.low());
        e.setClosePrice(ce.close());
        e.setVolume(ce.volume());
        e.setConfirmed(true);
        e.setSource("WS_BUSINESS");
        e.setCreatedAt(ce.receivedAt());
        pendingCandleFlush.offer(e);
    }

    private void dispatchToListeners(String symbol, MarketEvent event) {
        List<MarketEventListener> listeners = listenersBySymbol.get(symbol);
        if (listeners == null || listeners.isEmpty()) {
            return;
        }
        for (MarketEventListener listener : listeners) {
            try {
                listener.onEvent(event);
            } catch (RuntimeException ex) {
                log.warn("MarketEventListener error symbol={}: {}", symbol, ex.getMessage());
            }
        }
    }

    private void syncSubscriptions() {
        publicSession.syncSymbols(desiredSymbols);
        businessSession.syncSymbols(desiredSymbols);
    }

    private void triggerReconnectBackfill(Set<String> symbols) {
        if (candle1mService == null || symbols == null || symbols.isEmpty()) {
            return;
        }
        backfillCounter.increment();
        for (String sym : symbols) {
            asyncIoPool.submit(() -> {
                try {
                    candle1mService.backfillFromOkxRest(sym, 30);
                } catch (RuntimeException ex) {
                    log.warn("Reconnect 1m backfill failed symbol={}: {}", sym, ex.getMessage());
                }
            });
        }
    }

    private URI resolveUri(boolean isPublic) {
        boolean isDemo = tradingProperties == null || tradingProperties.mode() == TradingMode.DEMO
                || tradingProperties.mode() == TradingMode.DISABLED;
        String raw = isPublic
                ? (isDemo ? properties.ws().demoPublicUrl() : properties.ws().publicUrl())
                : (isDemo ? properties.ws().demoBusinessUrl() : properties.ws().businessUrl());
        return URI.create(raw);
    }

    private long nextBackoffMs(int attempt) {
        List<Long> table = properties.ws().reconnectBackoffMs();
        long base = table.get(Math.min(Math.max(0, attempt), table.size() - 1));
        long jitter = (long) (base * ThreadLocalRandom.current().nextDouble(0.0, 0.25));
        return base + jitter;
    }

    private static List<MarketEvent.BookLevel> parseLevels(JsonNode arr) {
        List<MarketEvent.BookLevel> levels = new ArrayList<>();
        if (arr != null && arr.isArray()) {
            for (JsonNode item : arr) {
                if (item.isArray() && item.size() >= 2) {
                    BigDecimal px = parseDecimal(item.get(0).asText(""));
                    BigDecimal sz = parseDecimal(item.get(1).asText(""));
                    if (px != null && sz != null) {
                        levels.add(new MarketEvent.BookLevel(px, sz));
                    }
                }
            }
        }
        return List.copyOf(levels);
    }

    private static Instant parseMillis(String raw) {
        if (raw == null || raw.isBlank()) return null;
        return Instant.ofEpochMilli(Long.parseLong(raw.trim()));
    }

    private static BigDecimal parseDecimal(String raw) {
        if (raw == null || raw.isBlank()) return null;
        return new BigDecimal(raw.trim());
    }

    final class EndpointSession {
        private final String name;
        private final List<String> channels;
        private final Set<String> activeSubs = ConcurrentHashMap.newKeySet();
        private volatile WebSocket socket;
        private volatile Instant lastMessageAt = Instant.EPOCH;
        private volatile Instant lastPingAt = Instant.EPOCH;
        private volatile Instant nextReconnectAt = Instant.EPOCH;
        private volatile boolean connecting;
        private int reconnectAttempt;
        private boolean everConnected;

        EndpointSession(String name, List<String> channels) {
            this.name = name;
            this.channels = channels;
        }

        synchronized void maintain(URI uri, Instant now) {
            if (socket != null) {
                long silentSec = Duration.between(lastMessageAt, now).toSeconds();
                if (silentSec >= properties.ws().heartbeatTimeoutSeconds()) {
                    log.warn("OKX realtime WS stale endpoint={} silentSec={}, aborting", name, silentSec);
                    socket.abort();
                    onDisconnected(now);
                    return;
                }
                if (Duration.between(lastPingAt, now).toSeconds() >= properties.ws().heartbeatIntervalSeconds()) {
                    lastPingAt = now;
                    socket.sendText("ping", true);
                }
                return;
            }
            if (connecting || now.isBefore(nextReconnectAt)) {
                return;
            }
            connecting = true;
            StringBuilder buffer = new StringBuilder();
            connector.connect(uri, new WebSocket.Listener() {
                @Override
                public void onOpen(WebSocket ws) {
                    synchronized (EndpointSession.this) {
                        socket = ws;
                        connecting = false;
                        lastMessageAt = clock.instant();
                        lastPingAt = clock.instant();
                        boolean wasReconnect = everConnected;
                        everConnected = true;
                        reconnectAttempt = 0;
                        activeSubs.clear();
                        syncSymbols(desiredSymbols);
                        if (wasReconnect && "business".equals(name)) {
                            triggerReconnectBackfill(Set.copyOf(desiredSymbols));
                        }
                    }
                    ws.request(1);
                }

                @Override
                public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
                    buffer.append(data);
                    if (last) {
                        String msg = buffer.toString();
                        buffer.setLength(0);
                        lastMessageAt = clock.instant();
                        handleRawMessage(name, msg);
                    }
                    ws.request(1);
                    return null;
                }

                @Override
                public CompletionStage<?> onClose(WebSocket ws, int statusCode, String reason) {
                    onDisconnected(clock.instant());
                    return null;
                }

                @Override
                public void onError(WebSocket ws, Throwable error) {
                    log.warn("OKX realtime WS error endpoint={}: {}", name, error.getMessage());
                    onDisconnected(clock.instant());
                }
            }).whenComplete((ws, err) -> {
                if (err != null) {
                    connecting = false;
                    onDisconnected(clock.instant());
                }
            });
        }

        synchronized void syncSymbols(Set<String> target) {
            if (socket == null) {
                return;
            }
            Set<String> toAdd = new HashSet<>(target);
            toAdd.removeAll(activeSubs);
            Set<String> toRemove = new HashSet<>(activeSubs);
            toRemove.removeAll(target);

            if (!toAdd.isEmpty()) {
                sendOp("subscribe", toAdd);
                activeSubs.addAll(toAdd);
            }
            if (!toRemove.isEmpty()) {
                sendOp("unsubscribe", toRemove);
                activeSubs.removeAll(toRemove);
            }
        }

        synchronized void close() {
            if (socket != null) {
                socket.abort();
                socket = null;
            }
            activeSubs.clear();
        }

        private synchronized void onDisconnected(Instant now) {
            if (socket != null) {
                socket = null;
            }
            connecting = false;
            activeSubs.clear();
            disconnectCounter.increment();
            long delayMs = nextBackoffMs(reconnectAttempt++);
            nextReconnectAt = now.plusMillis(delayMs);
        }

        private void sendOp(String op, Set<String> symbols) {
            try {
                ObjectNode root = objectMapper.createObjectNode();
                root.put("op", op);
                ArrayNode args = root.putArray("args");
                for (String sym : symbols) {
                    for (String ch : channels) {
                        args.addObject().put("channel", ch).put("instId", sym);
                    }
                }
                socket.sendText(objectMapper.writeValueAsString(root), true);
            } catch (Exception ex) {
                log.warn("OKX realtime WS sendOp failed endpoint={} op={}: {}", name, op, ex.getMessage());
            }
        }
    }
}
