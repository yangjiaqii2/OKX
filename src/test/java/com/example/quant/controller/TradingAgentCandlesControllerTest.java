package com.example.quant.controller;

import com.example.quant.agent.platform.TradingAgentService;
import com.example.quant.agent.platform.TradingAgentView;
import com.example.quant.crypto.OkxRestClient;
import com.example.quant.realtime.event.MarketEvent.CandleEvent;
import com.example.quant.realtime.state.InMemoryMarketStateStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class TradingAgentCandlesControllerTest {
    private static final String PATH = "/api/quant/agents/7/candles";
    private static final String MARKET = "/api/v5/market/candles?instId=BTC-USDT-SWAP&bar=";
    private final OkxRestClient rest = mock(OkxRestClient.class);
    private final InMemoryMarketStateStore store = mock(InMemoryMarketStateStore.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        var agents = mock(TradingAgentService.class);
        var view = new ObjectMapper().convertValue(Map.of("activeSymbol", "BTC-USDT-SWAP",
                "activeEntryPrice", BigDecimal.TEN), TradingAgentView.class);
        when(agents.getForCurrentUser(7L)).thenReturn(view);
        var controller = new TradingAgentController(agents, null, null, null, null);
        controller.configureRealtimeTradingEngine(null, null, store, rest, null);
        mvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    @ParameterizedTest
    @CsvSource({"5M,5m,5m", "15M,15m,15m", "1h,1H,1H", "4h,4H,4H", "24h,24H,1D"})
    void higherIntervalsAlwaysUseMappedRestBar(String input, String normalized, String okxBar) throws Exception {
        givenLiveHistory(20);
        String url = MARKET + okxBar + "&limit=120";
        when(rest.publicGet(url)).thenReturn(new ObjectMapper().readTree("""
                {"data":[["300","12","15","11","13","6"],["100","10","12","9","11","4"],["200","11","13","10","12","5"]]}
                """));

        mvc.perform(get(PATH).param("bar", input).param("limit", "200")).andExpect(status().isOk())
                .andExpect(jsonPath("$.bar").value(normalized))
                .andExpect(jsonPath("$.symbol").value("BTC-USDT-SWAP"))
                .andExpect(jsonPath("$.candles.length()").value(3))
                .andExpect(jsonPath("$.candles[0].ts").value(100))
                .andExpect(jsonPath("$.candles[1].ts").value(200))
                .andExpect(jsonPath("$.candles[2].ts").value(300))
                .andExpect(jsonPath("$.candles[0].o").value(10))
                .andExpect(jsonPath("$.candles[0].h").value(12))
                .andExpect(jsonPath("$.candles[0].l").value(9))
                .andExpect(jsonPath("$.candles[0].c").value(11))
                .andExpect(jsonPath("$.candles[0].v").value(4))
                .andExpect(jsonPath("$.candles[0].vol").value(4))
                .andExpect(jsonPath("$.lastPrice").value(13))
                .andExpect(jsonPath("$.changePct").value(30))
                .andExpect(jsonPath("$.entryPrice").value(10))
                .andExpect(jsonPath("$.unrealizedPnl").value(0));
        verify(rest).publicGet(url);
    }

    @ParameterizedTest
    @CsvSource({"1M", "unknown", "1D"})
    void normalizedMinuteBarPrefersAvailableLiveCandles(String input) throws Exception {
        givenLiveHistory(20);
        mvc.perform(get(PATH).param("bar", input)).andExpect(status().isOk())
                .andExpect(jsonPath("$.bar").value("1m"))
                .andExpect(jsonPath("$.candles.length()").value(20))
                .andExpect(jsonPath("$.candles[0].v").value(1))
                .andExpect(jsonPath("$.candles[0].vol").value(1));
        verifyNoInteractions(rest);
    }

    @Test
    void missingParametersAndInsufficientLiveHistoryUseDefaultRestRequest() throws Exception {
        givenLiveHistory(19);
        String url = MARKET + "1m&limit=60";
        when(rest.publicGet(url)).thenReturn(new ObjectMapper().readTree("{\"data\":[]}"));
        mvc.perform(get(PATH)).andExpect(status().isOk())
                .andExpect(jsonPath("$.bar").value("1m"))
                .andExpect(jsonPath("$.candles").isEmpty());
        verify(rest).publicGet(url);
    }

    private void givenLiveHistory(int count) {
        List<CandleEvent> candles = IntStream.range(0, count).mapToObj(i -> new CandleEvent("BTC-USDT-SWAP", "1m",
                Instant.ofEpochSecond(i * 60L), BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN,
                BigDecimal.TEN, BigDecimal.ONE, true, null, null)).toList();
        when(store.snapshot("BTC-USDT-SWAP")).thenReturn(new InMemoryMarketStateStore.SymbolMarketView(
                "BTC-USDT-SWAP", candles, null, null, null, null, null, null, null, null, null));
    }
}
