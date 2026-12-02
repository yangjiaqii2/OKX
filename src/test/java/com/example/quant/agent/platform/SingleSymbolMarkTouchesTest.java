package com.example.quant.agent.platform;

import com.example.quant.crypto.OkxRestClient;
import com.example.quant.realtime.event.MarketEvent;
import com.example.quant.realtime.state.InMemoryMarketStateStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class SingleSymbolMarkTouchesTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final InMemoryMarketStateStore store = new InMemoryMarketStateStore();
    private final OkxRestClient rest = mock(OkxRestClient.class);
    private final SingleSymbolMarkTouches touches = new SingleSymbolMarkTouches(rest,store);
    private final String symbol = "X-USDT-SWAP";

    @Test void catchesBriefPostFillMarkTouchAndRecoversOnlyCompletedPostFillCandlesOnRestart() {
        var trade = new SingleSymbolTradeRecordEntity();
        trade.setId(7L); trade.setSymbol(symbol);
        var entry = mapper.createObjectNode().put("fillTime","70000");
        mark("150",60_000); // prior to the fill
        mark("101",70_001);
        mark("100",72_000);
        assertThat(touches.favorable(trade,entry,true,false,78_000)).isEqualByComparingTo("101");
        var response = mapper.valueToTree(Map.of("code","0","data",List.of(
                List.of("240000","101","250","97","98","0"), // unclosed
                List.of("180000","101","104","98","100","1"),
                List.of("120000","100","103","99","101","1"),
                List.of("60000","100","150","10","100","1")))); // partly before fill
        when(rest.publicGet(anyString(),any(Duration.class))).thenReturn(response);
        var restarted = new SingleSymbolMarkTouches(rest,new InMemoryMarketStateStore());
        assertThat(restarted.favorable(trade,entry,true,true,256_000)).isEqualByComparingTo("104");
        assertThat(restarted.favorable(trade,entry,true,true,257_000)).isEqualByComparingTo("104");
        verify(rest,times(1)).publicGet(contains("history-mark-price-candles"),any(Duration.class));
    }

    private void mark(String price,long millis) {
        var time = Instant.ofEpochMilli(millis);
        store.accept(new MarketEvent.MarkEvent(symbol,new BigDecimal(price),time,time));
    }
}
