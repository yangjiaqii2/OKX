package com.example.quant.agent.platform;

import com.example.quant.crypto.OkxMarketService;
import com.example.quant.crypto.dto.ContractCandle;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class PriceActionContextBuilderTest {
    private static final Instant NOW = Instant.parse("2026-08-18T08:00:00Z");
    private static final String SYMBOL = "ETH-USDT-SWAP", BTC = "BTC-USDT-SWAP";
    private final OkxMarketService market = mock(OkxMarketService.class);
    private final DirectionCandles cache = new DirectionCandles(market);

    private static ContractCandle bar(Instant ts, int o, int h, int l, int c, int v) {
        return new ContractCandle(ts, BigDecimal.valueOf(o), BigDecimal.valueOf(h), BigDecimal.valueOf(l),
                BigDecimal.valueOf(c), BigDecimal.valueOf(v));
    }

    private void warm(String symbol, String frame, List<ContractCandle> bars) {
        when(market.candles(eq(symbol), eq(frame), anyInt(), any())).thenReturn(bars);
        cache.get(symbol, frame, NOW);
    }

    @Test void aggregatesSixClosedUtcSlotsAndShowsOnlyTheLastEightCompleteDays() {
        Instant start = Instant.parse("2026-08-07T20:00:00Z");
        var bars = IntStream.rangeClosed(0, 63).mapToObj(i ->
                bar(start.plusSeconds(i * 14400L), 100 + i, 103 + i, 98 + i, 101 + i, 1 + i)).toList();
        warm(SYMBOL, "4H", bars); // Includes the still-open 08:00 candle.
        var days = PriceActionContextBuilder.daily(cache.cached(SYMBOL, "4H", NOW));
        assertThat(days).hasSize(10);
        assertThat(days.get(0)).isEqualTo(bar(Instant.parse("2026-08-08T00:00:00Z"), 101, 109, 99, 107, 27));
        assertThat(days.get(9).timestamp()).isEqualTo(Instant.parse("2026-08-17T00:00:00Z"));
        String text = PriceActionContextBuilder.build(cache, SYMBOL, BigDecimal.TEN, NOW);
        String daily = text.substring(text.indexOf("1D 已收盘"), text.indexOf("4H 已收盘"));
        assertThat(daily.lines().count()).isEqualTo(9);
        assertThat(daily).contains("2026-08-10", "2026-08-17").doesNotContain("2026-08-09", "2026-08-18");
        assertThat(text.substring(text.indexOf("4H 已收盘")).lines().count()).isEqualTo(13);
        verify(market, times(1)).candles(anyString(), anyString(), anyInt(), any());
    }

    @ParameterizedTest @CsvSource({"100,110,100,110,强阳", "110,110,100,100,强阴", "102,110,100,106,阳",
            "106,110,100,102,阴", "105,110,100,105,十字星 长上影 长下影", "100,100,100,100,十字星"})
    void labelsBodyAndShadows(int o, int h, int l, int c, String expected) {
        assertThat(PriceActionContextBuilder.shape(bar(NOW, o, h, l, c, 1))).isEqualTo(expected);
    }

    @Test void clustersNearbySwingsAcrossFramesAndKeepsClosestThreeOnEachSide() {
        for (String frame : List.of("4H", "1H")) {
            int step = frame.equals("4H") ? 14400 : 3600;
            List<ContractCandle> bars = new ArrayList<>();
            for (int i = 0; i < 23; i++) {
                int offset = i % 5 == 2 ? 10 * (1 + i / 5) : 1;
                if (offset > 1 && frame.equals("1H")) offset++;
                bars.add(bar(NOW.minusSeconds((23L - i) * step), 1000, 1000 + offset, 1000 - offset, 1000, 1));
            }
            warm(SYMBOL, frame, bars);
        }
        String text = PriceActionContextBuilder.build(cache, SYMBOL, BigDecimal.valueOf(1000), NOW);
        assertThat(text).contains("阻力位=[1010(+1.00%), 1020(+2.00%), 1030(+3.00%)]",
                "支撑位=[990(-1.00%), 980(-2.00%), 970(-3.00%)]",
                "4H 波段高点=[1020, 1030, 1040]", "4H 波段低点=[980, 970, 960]");
    }

    @Test void reportsBtcReferenceHourlyAtrAndTrailingRelativeVolumeWithoutFetching() {
        var hours = IntStream.range(0, 24).mapToObj(i ->
                bar(NOW.minusSeconds((24L - i) * 3600), 100, 112, 99, 110, 10)).toList();
        warm(BTC, "1H", hours);
        warm(SYMBOL, "1H", hours);
        warm(BTC, "4H", IntStream.range(0, 5).mapToObj(i ->
                bar(NOW.minusSeconds((5L - i) * 14400), 100, 110, 100, 110, 1)).toList());
        warm(SYMBOL, "15m", IntStream.range(0, 9).mapToObj(i ->
                bar(NOW.minusSeconds((9L - i) * 900), 100, 110, 100, 110, i == 8 ? 15 : 10)).toList());
        clearInvocations(market);
        String text = PriceActionContextBuilder.build(cache, SYMBOL, BigDecimal.TEN, NOW);
        assertThat(text).contains("BTC 24h涨跌=+10.00%", "BTC 4H形态=[强阳, 强阳, 强阳, 强阳]",
                "1H ATR(14)=11.82%", "放量(1.50x)", "平量(1.00x)");
        assertThat(text.substring(text.indexOf("1H 已收盘"), text.indexOf("15m 已收盘")).lines().count()).isEqualTo(13);
        assertThat(text.substring(text.indexOf("15m 已收盘"), text.indexOf("1H ATR")).lines().count()).isEqualTo(9);
        assertThat(PriceActionContextBuilder.build(cache, BTC, BigDecimal.TEN, NOW)).doesNotContain("BTC 24h", "BTC 4H");
        verifyNoInteractions(market);
    }

    @Test void missingOrStaleBucketsAreOmittedWithoutRestAndShortSeriesStillRender() {
        assertThat(PriceActionContextBuilder.build(cache, SYMBOL, BigDecimal.TEN, NOW)).doesNotContain("已收盘", "ATR", "BTC");
        verifyNoInteractions(market);
        warm(SYMBOL, "1H", List.of(bar(NOW.minusSeconds(3600), 10, 10, 10, 10, 0)));
        assertThat(PriceActionContextBuilder.build(cache, SYMBOL, BigDecimal.TEN, NOW))
                .contains("1H 已收盘", "量比未知").doesNotContain("ATR", "BTC");
        assertThat(PriceActionContextBuilder.build(cache, SYMBOL, BigDecimal.TEN, NOW.plusSeconds(3600)))
                .doesNotContain("已收盘");
        verify(market, times(1)).candles(anyString(), anyString(), anyInt(), any());
    }
}
