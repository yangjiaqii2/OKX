package com.example.quant.agent.platform;

import com.example.quant.crypto.OkxMarketService;
import com.example.quant.crypto.dto.ContractCandle;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class DirectionCandles {
    private static final Logger log = LoggerFactory.getLogger(DirectionCandles.class);
    private static final Duration TIMEOUT = Duration.ofSeconds(3);
    private static final Map<String, Frame> FRAMES = Map.of(
            "1m", new Frame(60, 15),
            "5m", new Frame(300, 45),
            "15m", new Frame(900, 120),
            "1H", new Frame(3600, 300),
            "4H", new Frame(14400, 600));

    private record Frame(int seconds, int ttl) {
        long lastOpen(Instant now) {
            return Math.floorDiv(now.getEpochSecond(), seconds) * seconds - seconds;
        }
    }
    private record Key(String symbol, String bar) {}
    private record Entry(Instant fetchedAt, long lastOpen, List<ContractCandle> candles) {}

    private final OkxMarketService market;
    private final Map<Key, Entry> cache = new ConcurrentHashMap<>();

    public DirectionCandles(OkxMarketService market) {
        this.market = market;
    }

    public List<ContractCandle> get(String symbol, String bar, Instant now) {
        if (symbol == null || symbol.isBlank() || bar == null || now == null) return List.of();
        Frame frame = FRAMES.get(bar);
        if (frame == null) return List.of();
        long lastOpen = frame.lastOpen(now);
        return cache.compute(new Key(symbol, bar), (key, cached) -> {
            if (cached != null && cached.lastOpen() == lastOpen && !now.isBefore(cached.fetchedAt())) {
                int ttl = cached.candles().isEmpty() ? 10 : frame.ttl();
                if (now.isBefore(cached.fetchedAt().plusSeconds(ttl))) return cached;
            }
            try {
                List<ContractCandle> fetched = market.candles(symbol, bar, 120, TIMEOUT);
                return new Entry(now, lastOpen, closedHistory(fetched, lastOpen, frame.seconds()));
            } catch (RuntimeException ex) {
                log.debug("Direction candles unavailable for {} {}", symbol, bar, ex);
                return new Entry(now, lastOpen, List.of());
            }
        }).candles();
    }

    // Read the immutable closed series for this decision bucket without refreshing it.
    List<ContractCandle> cached(String symbol, String bar, Instant now) {
        Frame frame = FRAMES.get(bar);
        if (frame == null || symbol == null || now == null) return List.of();
        Entry entry = cache.get(new Key(symbol, bar));
        long lastOpen = frame.lastOpen(now);
        return entry != null && entry.lastOpen() == lastOpen ? entry.candles() : List.of();
    }

    // Every window used by the analyzer ends at the latest closed candle and has no gaps.
    private static List<ContractCandle> closedHistory(List<ContractCandle> candles, long lastOpen, int step) {
        if (candles == null) return List.of();
        TreeMap<Long, ContractCandle> byOpen = new TreeMap<>();
        for (ContractCandle c : candles) {
            if (c == null || c.timestamp() == null || !valid(c)) continue;
            long t = c.timestamp().getEpochSecond();
            if (c.timestamp().getNano() == 0 && t <= lastOpen && t % step == 0) byOpen.put(t, c);
        }
        ArrayDeque<ContractCandle> series = new ArrayDeque<>();
        for (long t = lastOpen; byOpen.containsKey(t); t -= step) series.addFirst(byOpen.get(t));
        return List.copyOf(series);
    }

    private static boolean valid(ContractCandle c) {
        if (!positive(c.open()) || !positive(c.close()) || !positive(c.low()) || !positive(c.high())
                || c.volume() == null || c.volume().signum() < 0 || !Double.isFinite(c.volume().doubleValue())) return false;
        return c.high().compareTo(c.open().max(c.close())) >= 0 && c.low().compareTo(c.open().min(c.close())) <= 0;
    }

    private static boolean positive(BigDecimal value) {
        return value != null && value.doubleValue() > 0 && Double.isFinite(value.doubleValue());
    }
}
