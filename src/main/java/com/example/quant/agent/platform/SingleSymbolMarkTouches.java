package com.example.quant.agent.platform;

import com.example.quant.crypto.OkxRestClient;
import com.example.quant.realtime.state.InMemoryMarketStateStore;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Uses only mark observations after the exchange fill. Historical bars overlapping entry are ambiguous. */
@Component
final class SingleSymbolMarkTouches {
    private static final Logger log = LoggerFactory.getLogger(SingleSymbolMarkTouches.class);
    private static final long MINUTE = 60_000L;
    private final OkxRestClient rest;
    private final InMemoryMarketStateStore market;
    private final Map<Long, Window> windows = new ConcurrentHashMap<>();

    SingleSymbolMarkTouches(OkxRestClient rest, InMemoryMarketStateStore market) {
        this.rest = rest;
        this.market = market;
    }

    BigDecimal favorable(SingleSymbolTradeRecordEntity trade, JsonNode entry, boolean isLong, boolean backfill, long now) {
        long filledAt = entry.path("fillTime").asLong(0);
        if (filledAt <= 0 && trade.getOpenedAt() != null) filledAt = trade.getOpenedAt().toEpochMilli();
        if (filledAt <= 0 || filledAt > now) return null;
        final long start = filledAt;
        var window = windows.compute(trade.getId(),(k,old) -> old == null || old.start != start ? new Window(start) : old);
        var recent = market.favorableMarkSince(trade.getSymbol(),Instant.ofEpochMilli(start),isLong);
        synchronized (window) {
            window.include(recent,isLong);
            long fullMinutesEnd = now / MINUTE * MINUTE;
            if (backfill && window.next < fullMinutesEnd && now >= window.retryAt) {
                try {
                    // One request per pass also bounds catch-up work after a long outage.
                    long end = Math.min(fullMinutesEnd, window.next + 100 * MINUTE);
                    String path = "/api/v5/market/history-mark-price-candles?instId=" + OkxRestClient.encode(trade.getSymbol())
                            + "&bar=1m&limit=100&after=" + end;
                    var bars = SingleSymbolProtectionService.data(rest.publicGet(path,Duration.ofSeconds(2)));
                    var sorted = new TreeMap<Long,BigDecimal>();
                    for (JsonNode bar : bars) {
                        if (!bar.isArray() || bar.size() < 6 || !"1".equals(bar.get(5).asText())) continue;
                        long ts = bar.get(0).asLong(0);
                        if (ts < window.next || ts >= end || ts % MINUTE != 0) continue;
                        BigDecimal px = new BigDecimal(bar.get(isLong ? 2 : 3).asText());
                        if (px.signum() > 0) sorted.put(ts,px);
                    }
                    for (var px : sorted.values()) window.include(px,isLong);
                    // A missing bar cannot be treated as an interval with no target touch.
                    while (sorted.containsKey(window.next)) window.next += MINUTE;
                    if (window.next < end) window.retryAt = now + 10_000;
                } catch (RuntimeException ex) {
                    window.retryAt = now + 10_000;
                    log.warn("Mark candle recovery pending tradeId={} from={} reason={}",
                            trade.getId(),window.next,ex.getClass().getSimpleName());
                }
            }
            return window.favorable;
        }
    }

    void clear(Long tradeId) { windows.remove(tradeId); }

    private static final class Window {
        final long start;
        long next;
        long retryAt;
        BigDecimal favorable;
        Window(long start) {
            this.start = start;
            this.next = (start + MINUTE - 1) / MINUTE * MINUTE;
        }
        void include(BigDecimal price, boolean isLong) {
            if (price != null) favorable = favorable == null ? price : isLong ? favorable.max(price) : favorable.min(price);
        }
    }
}
