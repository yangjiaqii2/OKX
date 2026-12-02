package com.example.quant.replay;

import com.example.quant.realtime.event.MarketEvent;
import com.example.quant.realtime.event.MarketEventListener;
import com.example.quant.realtime.event.MarketEventSource;
import java.io.BufferedReader;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 确定性历史回放事件源：从 DB（{@code market_candle_1m}）、内存事件列表或 CSV 按时间严格升序派发事件。
 */
public class ReplayMarketEventSource implements MarketEventSource {
    private final Map<String, List<MarketEventListener>> listenersBySymbol = new ConcurrentHashMap<>();
    private final List<MarketEvent> events;
    private volatile boolean running;

    public ReplayMarketEventSource(List<? extends MarketEvent> events) {
        List<MarketEvent> copy = new ArrayList<>();
        if (events != null) {
            for (MarketEvent e : events) {
                if (e != null && e.symbol() != null && e.eventTime() != null) {
                    copy.add(e);
                }
            }
        }
        copy.sort(Comparator.comparing(MarketEvent::eventTime).thenComparing(MarketEvent::symbol));
        this.events = List.copyOf(copy);
    }

    public static ReplayMarketEventSource fromDatabase(
            MarketCandle1mRepository repository,
            Instant fromInclusive,
            Instant toInclusive
    ) {
        List<MarketCandle1mEntity> rows = repository.findByOpenTimeBetweenOrderByOpenTimeAscSymbolAsc(
                fromInclusive, toInclusive);
        List<MarketEvent> mapped = rows.stream()
                .map(ReplayMarketEventSource::toCandleEvent)
                .map(e -> (MarketEvent) e)
                .toList();
        return new ReplayMarketEventSource(mapped);
    }

    public static ReplayMarketEventSource fromCsv(Path csvPath) throws IOException {
        List<MarketEvent> loaded = new ArrayList<>();
        try (BufferedReader reader = Files.newBufferedReader(csvPath, StandardCharsets.UTF_8)) {
            String line = reader.readLine(); // header
            if (line == null) {
                return new ReplayMarketEventSource(List.of());
            }
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) continue;
                String[] parts = line.split(",");
                if (parts.length < 7) continue;
                String symbol = parts[0].trim().toUpperCase(Locale.ROOT);
                Instant openTime = Instant.parse(parts[1].trim());
                BigDecimal open = new BigDecimal(parts[2].trim());
                BigDecimal high = new BigDecimal(parts[3].trim());
                BigDecimal low = new BigDecimal(parts[4].trim());
                BigDecimal close = new BigDecimal(parts[5].trim());
                BigDecimal volume = new BigDecimal(parts[6].trim());
                loaded.add(new MarketEvent.CandleEvent(
                        symbol, "1m", openTime, open, high, low, close, volume,
                        true, openTime, openTime));
            }
        }
        return new ReplayMarketEventSource(loaded);
    }

    @Override
    public void subscribe(String symbol, MarketEventListener listener) {
        if (symbol == null || symbol.isBlank() || listener == null) {
            return;
        }
        String key = symbol.trim().toUpperCase(Locale.ROOT);
        listenersBySymbol.computeIfAbsent(key, k -> new CopyOnWriteArrayList<>()).add(listener);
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
            }
        }
    }

    @Override
    public Set<String> subscribedSymbols() {
        return Set.copyOf(listenersBySymbol.keySet());
    }

    @Override
    public void start() {
        running = true;
        for (MarketEvent event : events) {
            if (!running) {
                break;
            }
            String key = event.symbol().trim().toUpperCase(Locale.ROOT);
            List<MarketEventListener> listeners = listenersBySymbol.get(key);
            if (listeners == null || listeners.isEmpty()) {
                continue;
            }
            for (MarketEventListener listener : listeners) {
                listener.onEvent(event);
            }
        }
        running = false;
    }

    @Override
    public void stop() {
        running = false;
    }

    public int totalEventCount() {
        return events.size();
    }

    private static MarketEvent.CandleEvent toCandleEvent(MarketCandle1mEntity e) {
        return new MarketEvent.CandleEvent(
                e.getSymbol(), "1m", e.getOpenTime(),
                e.getOpenPrice(), e.getHighPrice(), e.getLowPrice(), e.getClosePrice(),
                e.getVolume(), e.isConfirmed(), e.getOpenTime(), e.getOpenTime());
    }
}
