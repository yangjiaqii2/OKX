package com.example.quant.realtime.ws;

import com.example.quant.config.RealtimeProperties;
import com.example.quant.config.TradingMode;
import com.example.quant.config.TradingProperties;
import com.example.quant.realtime.event.MarketEvent;
import com.example.quant.realtime.state.InMemoryMarketStateStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class P4RealtimeWsTest {

    @Test
    void parsesPublicAndBusinessFramesUpdatesMemoryStateAndDropsMalformedOrOutOfOrder() {
        Instant fixedNow = Instant.ofEpochMilli(1_700_000_005_000L);
        Clock clock = Clock.fixed(fixedNow, ZoneOffset.UTC);
        InMemoryMarketStateStore store = new InMemoryMarketStateStore();
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        RealtimeProperties props = new RealtimeProperties();
        TradingProperties trading = new TradingProperties(TradingMode.DEMO, false, 120, false);

        OkxRealtimeMarketWebSocketClient client = new OkxRealtimeMarketWebSocketClient(
                props, trading, store, null, new ObjectMapper(), registry,
                (uri, listener) -> new CompletableFuture<>(), clock);

        List<MarketEvent> received = new ArrayList<>();
        client.subscribe("BTC-USDT-SWAP", received::add);
        assertEquals(Set.of("BTC-USDT-SWAP"), client.subscribedSymbols());

        // 1. Valid books5 frame
        client.handleRawMessage("public", """
                {"arg":{"channel":"books5","instId":"BTC-USDT-SWAP"},
                 "data":[{"bids":[["50000","2"],["49999","3"]],"asks":[["50010","1"],["50020","2"]],"ts":"1700000004900"}]}
                """);
        // 2. Valid trade frame
        client.handleRawMessage("public", """
                {"arg":{"channel":"trades","instId":"BTC-USDT-SWAP"},
                 "data":[{"tradeId":"1","side":"buy","px":"50005","sz":"4","ts":"1700000004950"}]}
                """);
        // 3. Valid building 1m candle on business endpoint
        client.handleRawMessage("business", """
                {"arg":{"channel":"candle1m","instId":"BTC-USDT-SWAP"},
                 "data":[["1700000000000","49990","50020","49980","50008","120","0","0","0"]]}
                """);
        // 4. Out-of-order older book frame -> must be dropped
        client.handleRawMessage("public", """
                {"arg":{"channel":"books5","instId":"BTC-USDT-SWAP"},
                 "data":[{"bids":[["49000","1"]],"asks":[["49010","1"]],"ts":"1700000001000"}]}
                """);
        // 5. Inverted book (bid > ask) -> must be dropped
        client.handleRawMessage("public", """
                {"arg":{"channel":"books5","instId":"BTC-USDT-SWAP"},
                 "data":[{"bids":[["51000","1"]],"asks":[["50000","1"]],"ts":"1700000004999"}]}
                """);
        // 6. Malformed JSON -> must be dropped
        client.handleRawMessage("public", "{broken-json");

        client.handleRawMessage("public", """
                {"arg":{"channel":"mark-price","instId":"BTC-USDT-SWAP"},
                 "data":[{"instId":"BTC-USDT-SWAP","markPx":"49995","ts":"1700000004980"}]}
                """);
        assertEquals(new BigDecimal("49995"),store.favorableMarkSince("BTC-USDT-SWAP",Instant.EPOCH,true));
        assertEquals(4, received.size());
        InMemoryMarketStateStore.SymbolMarketView view = store.snapshot("BTC-USDT-SWAP");
        assertNotNull(view);
        assertEquals(0, new BigDecimal("50008").compareTo(view.lastPrice()));
        assertEquals(1, view.candles1m().size());
        assertEquals(0, new BigDecimal("50000").compareTo(view.bestBid()));
        assertEquals(0, new BigDecimal("50010").compareTo(view.bestAsk()));
        assertTrue(view.spreadBps().compareTo(BigDecimal.ZERO) > 0);
        assertEquals(3.0, registry.get("quant.ws.messages.dropped").counter().count());
    }
}
