package com.example.quant.agent.platform;

import com.example.quant.crypto.dto.ContractCandle;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static com.example.quant.agent.platform.DirectionSetupType.*;
import static com.example.quant.agent.platform.MacroBias.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DirectionalStructureAnalyzerTest {
    private static final Instant NOW = Instant.parse("2025-09-12T12:10:00Z");
    private final DirectionCandles cache = mock(DirectionCandles.class);
    private final DirectionalStructureAnalyzer analyzer = new DirectionalStructureAnalyzer(cache);
    private List<ContractCandle> four = series(80, 14400, 92, 0.1);
    private List<ContractCandle> hour = series(80, 3600, 92, 0.1);
    private List<ContractCandle> fifteen = series(40, 900, 100, 0);
    private final List<ContractCandle> five = series(55, 300, 100, 0);

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void opposingBtcTrendReversesWeakEtherBiasSymmetrically(boolean bearishBtc) {
        String eth = "ETH-USDT-SWAP";
        String btc = "BTC-USDT-SWAP";
        int sign = bearishBtc ? -1 : 1;
        when(cache.get(eth, "4H", NOW)).thenReturn(series(50, 14400, 100, -sign * .1));
        double ethPrice = 100 - sign * 5;
        assertThat(analyzer.analyze(eth, ethPrice, NOW).bias()).isEqualTo(bearishBtc ? BULL_BIAS : BEAR_BIAS);

        when(cache.get(btc, "4H", NOW)).thenReturn(series(50, 14400, 1000, sign));
        var btcHourly = series(53, 3600, 1000, sign);
        when(cache.get(btc, "1H", NOW)).thenReturn(btcHourly);
        when(cache.get(eth, "1H", NOW)).thenReturn(btcHourly.subList(28, 53));
        when(cache.get(btc, "15m", NOW)).thenReturn(series(50, 900, 1000, sign));
        var result = analyzer.analyze(eth, ethPrice, NOW);
        // Identical hourly returns give BTC 45% of the blend (85 points versus ETH's opposing 20).
        assertThat(result.htfLongScore()).isEqualTo(bearishBtc ? 11 : 38);
        assertThat(result.htfShortScore()).isEqualTo(bearishBtc ? 38 : 11);
        assertThat(result.bias()).isEqualTo(bearishBtc ? BEAR_BIAS : BULL_BIAS);
    }

    @ParameterizedTest @CsvSource({"0,0,0", "49,52,19"})
    void etherRetainsOwnScoresWithoutUsableBtcHistory(int n4, int n1, int n15) {
        String btc = "BTC-USDT-SWAP";
        when(cache.get(btc, "4H", NOW)).thenReturn(series(n4, 14400, 1000, -1));
        when(cache.get(btc, "1H", NOW)).thenReturn(series(n1, 3600, 1000, -1));
        when(cache.get(btc, "15m", NOW)).thenReturn(series(n15, 900, 1000, -1));
        when(cache.get("ETH-USDT-SWAP", "1H", NOW)).thenReturn(series(53, 3600, 92, .1));
        var result = analyzer.analyze("ETH-USDT-SWAP", 100, NOW);
        assertThat(result.htfLongScore()).isEqualTo(35);
        assertThat(result.htfShortScore()).isZero();
        assertThat(result.bias()).isEqualTo(BULL_BIAS);
    }

    @Test void btcPriceUsesTheLastCloseFromTheFinestAvailableFrame() {
        String btc = "BTC-USDT-SWAP";
        String eth = "ETH-USDT-SWAP";
        when(cache.get(eth, "4H", NOW)).thenReturn(series(50, 14400, 100, 0));
        when(cache.get(btc, "4H", NOW)).thenReturn(series(50, 14400, 1000, 1));
        var hourly = series(25, 3600, 1024, -1);
        when(cache.get(eth, "1H", NOW)).thenReturn(hourly);
        when(cache.get(btc, "1H", NOW)).thenReturn(hourly);
        // The hourly price is below BTC's 4H EMA20, so only its 5 EMA-cross points are long.
        assertThat(analyzer.analyze(eth, 100, NOW).htfLongScore()).isEqualTo(2);
        when(cache.get(btc, "15m", NOW)).thenReturn(series(2, 900, 1000, 80));
        assertThat(analyzer.analyze(eth, 100, NOW).htfLongScore()).isEqualTo(9);
        when(cache.get(btc, "5m", NOW)).thenReturn(series(2, 300, 1080, -80));
        assertThat(analyzer.analyze(eth, 100, NOW).htfLongScore()).isEqualTo(2);
    }

    @ParameterizedTest
    @CsvSource({"0,1,20,0", "0.28,0.96,20,0", "-1,0,20,0", "0.6,0.8,17,3"})
    void btcBlendScalesWithPositiveHourlyReturnCorrelation(double shared, double independent,
                                                           int longs, int shorts) {
        var eth = hourlyReturns(1, 0);
        var btc = hourlyReturns(shared, independent);
        assertThat(DirectionalStructureAnalyzer.hourlyReturnCorrelation(eth, btc, 24))
                .isCloseTo(shared, within(1e-10));
        when(cache.get("ETH", "1H", NOW)).thenReturn(eth);
        when(cache.get("ETH", "4H", NOW)).thenReturn(series(50, 14400, 90, .1));
        when(cache.get("BTC-USDT-SWAP", "1H", NOW)).thenReturn(btc);
        when(cache.get("BTC-USDT-SWAP", "4H", NOW)).thenReturn(series(50, 14400, 150, -.1));
        var result = analyzer.analyze("ETH", 100, NOW);
        assertThat(result.htfLongScore()).isEqualTo(longs);
        assertThat(result.htfShortScore()).isEqualTo(shorts);
    }

    private static List<ContractCandle> hourlyReturns(double shared, double independent) {
        List<ContractCandle> bars = series(25, 3600, 100, 0);
        double price = 100;
        for (int i = 0; i < 24; i++) {
            // Two zero-mean, orthogonal return series over six four-hour cycles.
            price *= 1 + .01 * (shared * (i % 2 == 0 ? 1 : -1) + independent * (i % 4 < 2 ? 1 : -1));
            replace(bars, i + 1, price, price, price, price, 100);
        }
        return bars;
    }

    @Test void shortOrFlatHourlyHistoryDoesNotCoupleToBtc() {
        var hourly = hourlyReturns(1, 0);
        var flat = series(25, 3600, 100, 0);
        assertThat(DirectionalStructureAnalyzer.hourlyReturnCorrelation(hourly.subList(0, 10), hourly, 24)).isNaN();
        assertThat(DirectionalStructureAnalyzer.hourlyReturnCorrelation(hourly, flat, 24)).isNaN();
        when(cache.get("BTC-USDT-SWAP", "4H", NOW)).thenReturn(series(50, 14400, 150, -.1));
        when(cache.get("ETH", "4H", NOW)).thenReturn(series(50, 14400, 90, .1));
        for (var history : List.of(hourly.subList(1, 25), flat)) {
            when(cache.get("ETH", "1H", NOW)).thenReturn(history);
            when(cache.get("BTC-USDT-SWAP", "1H", NOW)).thenReturn(hourly);
            assertThat(analyzer.analyze("ETH", 100, NOW).htfLongScore()).isEqualTo(20);
            when(cache.get("ETH", "1H", NOW)).thenReturn(hourly);
            when(cache.get("BTC-USDT-SWAP", "1H", NOW)).thenReturn(history);
            assertThat(analyzer.analyze("ETH", 100, NOW).htfLongScore()).isEqualTo(20);
        }
    }

    @Test void hourlyIndicatorsUseOnlyTheirTrailingWindowAndHandleFlatOrShortHistory() {
        var ramp = series(29, 3600, 100, 1);
        assertThat(DirectionalStructureAnalyzer.adx(ramp, 14)).isEqualTo(100);
        assertThat(DirectionalStructureAnalyzer.adx(ramp.subList(1, 29), 14)).isEqualTo(25);
        assertThat(DirectionalStructureAnalyzer.efficiencyRatio(ramp, 20)).isOne();
        assertThat(DirectionalStructureAnalyzer.efficiencyRatio(null, 20)).isEqualTo(.5);
        var flat = series(29, 3600, 100, 0);
        assertThat(DirectionalStructureAnalyzer.efficiencyRatio(flat, 20)).isZero();
        assertThat(DirectionalStructureAnalyzer.adx(flat, 14)).isEqualTo(25);
        for (int i = 0; i < flat.size(); i++) {
            double price = 100 + i % 2;
            replace(flat, i, price, price, price - .2, price + .2, 100);
        }
        hour = flat;
        four.clear();
        fifteen = series(19, 900, 100, 0);
        assertThat(analyze(102, false).chopRegime()).isTrue();
        assertThat(DirectionalStructureAnalyzer.extensionInAtr(100, fifteen)).isZero();
    }

    @Test void wilderAdxSeedsFromAverageDxAndSmoothsTheLastObservation() {
        var bars = series(6, 3600, 100, 0);
        int[] closes = {12, 100, 102, 101, 104, 103};
        for (int i = 0; i < closes.length; i++) {
            int price = closes[i];
            replace(bars, i, price, price, price - 1, price + 1, 100);
        }
        double seed = (100.0 / 3 + 100.0 * 3.5 / 4.5) / 2;
        double expected = (seed + 100.0 * .75 / 3.25) / 2;
        assertThat(DirectionalStructureAnalyzer.adx(bars, 2)).isCloseTo(expected, within(1e-10));
        assertThat(DirectionalStructureAnalyzer.adx(mirror(bars), 2)).isCloseTo(expected, within(1e-10));
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void higherTimeframeFlagsAndExtensionMirrorAcrossDirections(boolean bearish) {
        var result = analyze(101, bearish);
        assertThat(result.full4hBull()).isEqualTo(!bearish);
        assertThat(result.h1ReclaimBull()).isEqualTo(!bearish);
        assertThat(result.full4hBear()).isEqualTo(bearish);
        assertThat(result.h1ReclaimBear()).isEqualTo(bearish);
        double livePrice = bearish ? 99 : 101;
        assertThat(result.extensionAtr15m()).isCloseTo((livePrice - 100) / (.004 * livePrice), within(1e-10));
        assertThat(result.chopRegime()).isFalse();
    }

    @Test void atrUsesLatestTrueRangesIncludingGapsAndNormalizesByLastClose() {
        var bars = series(16, 900, 100, 0);
        replace(bars, 0, 500, 500, 500, 500, 100);
        for (int i = 2; i < 15; i++) replace(bars, i, 100, 100, 99, 101, 100);
        replace(bars, 15, 108, 108, 107, 109, 100);
        assertThat(DirectionalStructureAnalyzer.atrPct(bars, 14)).isCloseTo((13 * 2 + 9) / 14.0 / 108, within(1e-12));
        assertThat(DirectionalStructureAnalyzer.atrPct(bars.subList(2, 16), 14)).isZero();
        replace(bars, 15, 0, 0, 0, 0, 100);
        assertThat(DirectionalStructureAnalyzer.atrPct(bars, 14)).isZero();
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void opposingFourHourAndHourlyTrendsCanBalanceAtTheRangeMiddle(boolean shortSide) {
        four = series(50, 14400, 101, .1);
        hour = series(53, 3600, 99, -.1);
        var result = analyze(100, shortSide);
        assertThat(result.bias()).isEqualTo(RANGE_BIAS);
        assertThat(result.midRange()).isTrue();
        assertThat(result.setupType()).isEqualTo(NONE);
    }

    @Test void insufficientHistoryInEveryFrameIsUnknownAndCannotProduceASetup() {
        four = series(49, 14400, 100, 0);
        hour = series(52, 3600, 100, 0);
        fifteen = series(19, 900, 100, 0);
        var result = analyze(100.2, false);
        assertThat(result.bias()).isEqualTo(UNKNOWN);
        assertThat(result.setupType()).isEqualTo(NONE);
        assertThat(result.rangePosition()).isNaN();
        assertThat(result.ema20DevPct()).isCloseTo(.002, within(1e-10));
        assertThat(result.rsi14()).isEqualTo(50);
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void lowerSwingHighsDoNotOverrideAlignedTrend(boolean shortSide) {
        int n = hour.size();
        replace(hour, n - 10, 99, 99, 98.8, 105, 100);
        replace(hour, n - 4, 99.6, 99.6, 99.4, 104, 100);
        assertThat(analyze(100, shortSide).bias()).isEqualTo(shortSide ? BEAR_BIAS : BULL_BIAS);
    }

    @ParameterizedTest
    @CsvSource({"50,53,50,85", "49,53,50,65", "50,52,50,50", "50,53,49,70",
            "50,53,20,70", "50,53,19,55", "0,0,50,30", "0,0,49,15"})
    void eachWarmedUpFrameContributesItsOwnPoints(int n4, int n1, int n15, int points) {
        four = series(n4, 14400, 92, .1);
        hour = series(n1, 3600, 92, .1);
        fifteen = series(n15, 900, 92, .1);
        for (boolean shortSide : List.of(false, true)) {
            var result = analyze(100, shortSide);
            assertThat(result.htfLongScore()).isEqualTo(shortSide ? 0 : points);
            assertThat(result.htfShortScore()).isEqualTo(shortSide ? points : 0);
            assertThat(result.bias()).isEqualTo(points < 20 ? RANGE_BIAS : shortSide ? BEAR_BIAS : BULL_BIAS);
        }
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void reversalWinsBeforeTheFastAndSlowEmasCross(boolean shortSide) {
        four = series(53, 14400, 100, -.2);
        hour = series(53, 3600, 100, -.2);
        fifteen = series(53, 900, 100, -.2);
        replace(hour, 52, 90, 100, 90, 100, 100);
        replace(fifteen, 52, 90, 100, 90, 100, 100);
        var result = analyze(100, shortSide);
        assertThat(result.htfLongScore()).isEqualTo(shortSide ? 25 : 60);
        assertThat(result.htfShortScore()).isEqualTo(shortSide ? 60 : 25);
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void rangeSweepRequiresTheOuterEighteenPercent(boolean shortSide) {
        four = series(50, 14400, 65, 0);
        hour = series(53, 3600, 110, 0);
        fifteen = series(16, 900, 100, 0);
        for (int i = 0; i < fifteen.size(); i++) replace(fifteen, i, 100, 100, 50, 150, 100);
        replace(five, five.size() - 1, 67, 68, 67, 68, 100);
        assertSetup(analyze(68, shortSide), SWEEP_RECLAIM, shortSide);
        assertThat(analyze(69, shortSide).setupType()).isEqualTo(NONE);
    }

    @Test void bollingerUsesOnlyTheLastWindowAndPopulationDeviation() {
        var bars = series(4, 900, 1, 1);
        replace(bars, 0, 500, 500, 499, 501, 100);
        assertThat(DirectionalStructureAnalyzer.bollingerZ(bars, 3)).isCloseTo(Math.sqrt(1.5), within(1e-12));
        assertThat(DirectionalStructureAnalyzer.bollingerZ(series(20, 900, .0731, 0), 20)).isZero();
        assertThat(DirectionalStructureAnalyzer.bollingerZ(bars, 5)).isZero();
        assertThat(DirectionalStructureAnalyzer.bollingerZ(null, 20)).isZero();
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void flatRangeRequiresBothTimeframeExtremesAndAConfirmedFiveMinuteClose(boolean shortSide) {
        four = series(50, 14400, 100, 0);
        hour = series(20, 3600, 100, 0);
        fifteen = series(20, 900, 100, 0);
        replace(five, five.size() - 1, 96, 97, 95, 98, 100);
        replace(hour, 19, 100, 97, 96, 101, 100);
        var result = analyze(97, shortSide);
        assertThat(result.flatRangeRegime()).isTrue();
        assertThat(result.rangeReversionDirection()).isEqualTo("WAIT");
        replace(fifteen, 19, 100, 97, 96, 101, 100);
        assertThat(analyze(97, shortSide).rangeReversionDirection()).isEqualTo(shortSide ? "SHORT" : "LONG");
        replace(five, five.size() - 1, 96, 97, 96, 98, 100);
        assertThat(analyze(97, shortSide).rangeReversionDirection()).isEqualTo("WAIT");
        replace(five, five.size() - 1, 98, 97, 95, 98, 100);
        assertThat(analyze(97, shortSide).rangeReversionDirection()).isEqualTo("WAIT");
        five.clear();
        assertThat(analyze(97, shortSide).rangeReversionDirection()).isEqualTo("WAIT");
    }

    @ParameterizedTest
    @CsvSource({"1.70,1.37,false", "1.75,1.35,false", "1.75,1.37,true"})
    void rangeThresholdsAreSpecificToEachTimeframe(double hourlyDrop, double fifteenDrop, boolean confirmed) {
        four = series(50, 14400, 100, 0);
        hour = series(20, 3600, 100, 0);
        fifteen = series(20, 900, 100, 0);
        for (var bars : List.of(hour, fifteen)) {
            for (int i = 0; i < 18; i++) {
                double close = i % 2 == 0 ? 99 : 101;
                replace(bars, i, 100, close, 99, 101, 100);
            }
        }
        // These last closes bracket |z1h| = 1.6 and |z15| = 1.3 independently.
        replace(hour, 19, 100, 100 - hourlyDrop, 98, 100, 100);
        replace(fifteen, 19, 100, 100 - fifteenDrop, 98, 100, 100);
        replace(five, five.size() - 1, 98, 99, 97, 100, 100);
        assertThat(analyze(99, false).rangeReversionDirection()).isEqualTo(confirmed ? "LONG" : "WAIT");
        assertThat(analyze(99, true).rangeReversionDirection()).isEqualTo(confirmed ? "SHORT" : "WAIT");
    }

    @Test void flatRangeRequiresFourHourHistoryNarrowSpreadAndLowEfficiencyIndependently() {
        four = series(49, 14400, 100, 0);
        assertThat(analyze(100, false).flatRangeRegime()).isFalse();
        four = series(50, 14400, 100, .01);
        assertThat(analyze(100, false).flatRangeRegime()).isFalse();
        four = series(50, 14400, 100, 0);
        for (int i = 0; i < 25; i++) replace(four, i, 80, 80, 79, 81, 100);
        assertThat(analyze(100, false).flatRangeRegime()).isFalse();
    }

    @Test void flatFractionalPricesGiveNeitherSidePoints() {
        four = series(50, 14400, .0731, 0);
        hour = series(53, 3600, .0731, 0);
        fifteen = series(50, 900, .0731, 0);
        var result = analyze(.0731, false);
        assertThat(result.htfLongScore()).isZero();
        assertThat(result.htfShortScore()).isZero();
        assertThat(result.bias()).isEqualTo(RANGE_BIAS);
    }

    @Test void lowEfficiencyAndRepeatedCrossesBlockAlignedTrend() {
        for (int i = 0; i < five.size(); i++) {
            double p = 100 + (i % 2 == 0 ? 0.10 : -0.10);
            replace(five, i, 100, p, Math.min(100, p) - .02, Math.max(100, p) + .02, 100);
        }
        var result = analyze(100, false);
        assertThat(result.bias()).isEqualTo(BULL_BIAS);
        assertThat(result.chop()).isTrue();
        assertThat(result.setupType()).isEqualTo(NONE);
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void pullbackAcceptsOrdinaryVolumeAndWiderTouchButNeedsAReversal(boolean shortSide) {
        int n = five.size();
        replace(five, n - 2, 100.12, 99.99, 99.96, 100.13, 50);
        replace(five, n - 1, 99.98, 100.16, 99.95, 100.20, 100);
        assertSetup(analyze(100.16, shortSide), PULLBACK_CONTINUATION, shortSide);
        replace(five, n - 1, 100.07, 100.12, 99.95, 100.13, 100);
        assertSetup(analyze(100.12, shortSide), PULLBACK_CONTINUATION, shortSide);
        replace(five, n - 2, 100.12, 99.99, 99.96, 100.13, 100);
        // An adverse body can also reject the level with a long wick.
        replace(five, n - 1, 100.14, 100.12, 99.95, 100.15, 100);
        assertSetup(analyze(100.12, shortSide), PULLBACK_CONTINUATION, shortSide);
        replace(five, n - 2, 100.48, 100.33, 100.32, 100.50, 50);
        replace(five, n - 1, 100.32, 100.52, 100.30, 100.54, 100);
        assertSetup(analyze(100.52, shortSide), PULLBACK_CONTINUATION, shortSide);
        replace(five, n - 1, 100.52, 100.32, 100.30, 100.54, 100);
        assertThat(analyze(100.32, shortSide).setupType()).isEqualTo(NONE);
        replace(five, n - 2, 101.15, 101.02, 101, 101.20, 100);
        replace(five, n - 1, 101.02, 101.15, 101, 101.20, 100);
        assertThat(analyze(101.15, shortSide).setupType()).isEqualTo(NONE);
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void breakoutRequiresVolumeAndRetestAfterTheFifteenMinuteClose(boolean shortSide) {
        int n = five.size(), b = fifteen.size() - 1;
        replace(fifteen, b, 100, 100.65, 99.98, 100.75, 150);
        // Previous 15m highs are all 100.20. Only the 12:00 and 12:05 candles may confirm.
        replace(five, n - 2, 100.45, 100.32, 100.20, 100.48, 90);
        replace(five, n - 1, 100.32, 100.57, 100.28, 100.60, 100);
        assertSetup(analyze(100.57, shortSide), BREAKOUT_RETEST, shortSide);
        replace(fifteen, b, 100, 100.65, 99.98, 100.75, 149);
        // This fixture also forms a pullback. It must never qualify as a breakout on insufficient volume.
        assertThat(analyze(100.57, shortSide).setupType()).isNotEqualTo(BREAKOUT_RETEST);
        replace(fifteen, b, 100, 100.65, 99.98, 100.75, 150);
        replace(five, n - 2, 100.45, 100.32, 100.19, 100.48, 90);
        assertThat(analyze(100.57, shortSide).setupType()).isNotEqualTo(BREAKOUT_RETEST);
        replace(fifteen, b - 1, 100, 100.65, 99.98, 100.75, 150);
        replace(fifteen, b, 100.65, 100.32, 100.20, 100.68, 100);
        for (int i = n - 5; i < n; i++) replace(five, i, 100.32, 100.57, 100.20, 100.60, 100);
        assertThat(analyze(100.57, shortSide).setupType()).isNotEqualTo(BREAKOUT_RETEST);
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void localEdgeAndRsiCanReverseEvenAtTheOppositeThreeDayExtreme(boolean mirrored) {
        four = series(80, 14400, 101.5, 0);
        hour = series(80, 3600, 101.5, 0);
        replace(hour, hour.size() - 60, 101.5, 101.5, 99, 149, 100);
        // The 17th most recent 15m candle must not influence the four-hour range.
        replace(fifteen, fifteen.size() - 17, 100, 100, 98, 125, 100);
        for (int i = fifteen.size() - 16; i < fifteen.size(); i++) replace(fifteen, i, 100, 100, 98, 102, 100);
        for (int i = 0; i < five.size(); i++) {
            double c = 98.8 + i * .05;
            replace(five, i, c - .04, c, c - .05, c, 100);
        }
        var result = analyze(101.5, mirrored);
        assertThat(result.bias()).isEqualTo(RANGE_BIAS);
        assertThat(result.rangePosition()).isCloseTo(mirrored ? .125 : .875, within(1e-10));
        assertThat(result.rsi14()).isCloseTo(mirrored ? 0 : 100, within(1e-10));
        // The latest candle still follows the impulse. RSI alone confirms the edge.
        assertSetup(result, SWEEP_RECLAIM, !mirrored);
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void localEdgeAcceptsReversingBodyOrWickWithNeutralRsi(boolean shortSide) {
        four = series(80, 14400, 99.85, 0);
        hour = series(80, 3600, 99.85, 0);
        int n = five.size() - 1;
        replace(five, n, 99.98, 100, 99.96, 100.01, 100);
        assertSetup(analyze(99.85, shortSide), SWEEP_RECLAIM, shortSide);
        replace(five, n, 100.01, 100, 99.95, 100.02, 100);
        assertSetup(analyze(99.85, shortSide), SWEEP_RECLAIM, shortSide);
        replace(five, n, 100.04, 100, 100, 100.05, 100);
        assertThat(analyze(99.85, shortSide).setupType()).isEqualTo(NONE);
    }

    @Test void rangeFallsBackAtExactWindowLengthsAndShortIndicatorsDefaultToNeutral() {
        four = series(80, 14400, 100.2, 0);
        hour = series(80, 3600, 100.2, 0);
        fifteen.subList(0, fifteen.size() - 15).clear();
        // Only the newest 48 five-minute candles span the fallback window.
        replace(five, five.size() - 49, 100, 100, 98, 130, 100);
        replace(five, five.size() - 48, 100, 100, 99, 101, 100);
        var result = analyze(100.2, false);
        assertThat(result.rangePosition()).isCloseTo(.6, within(1e-10));
        assertThat(result.ema20DevPct()).isCloseTo(.002, within(1e-10));
        five.subList(0, five.size() - 47).clear();
        replace(hour, hour.size() - 5, 100, 100, 97, 120, 100);
        for (int i = hour.size() - 4; i < hour.size(); i++) replace(hour, i, 100, 100, 97, 101, 100);
        assertThat(analyze(100.2, false).rangePosition()).isCloseTo(.8, within(1e-10));
        five.subList(0, five.size() - 14).clear();
        replace(five, five.size() - 1, 100, 100.2, 100, 100.2, 100);
        result = analyze(100.2, false);
        assertThat(result.ema20DevPct()).isZero();
        assertThat(result.rsi14()).isEqualTo(50);
    }

    private static void assertSetup(DirectionalStructureAnalyzer.Result result, DirectionSetupType type, boolean shortSide) {
        assertThat(result.setupType()).isEqualTo(type);
        assertThat(result.direction()).isEqualTo(shortSide ? "SHORT" : "LONG");
    }

    private DirectionalStructureAnalyzer.Result analyze(double price, boolean shortSide) {
        stub("4H", four, shortSide);
        stub("1H", hour, shortSide);
        stub("15m", fifteen, shortSide);
        stub("5m", five, shortSide);
        return analyzer.analyze("TEST", shortSide ? 200 - price : price, NOW);
    }

    private void stub(String bar, List<ContractCandle> bars, boolean shortSide) {
        when(cache.get("TEST", bar, NOW)).thenReturn(shortSide ? mirror(bars) : bars);
    }

    private static List<ContractCandle> series(int count, int step, double base, double increment) {
        List<ContractCandle> bars = new ArrayList<>();
        long end = NOW.getEpochSecond() / step * step;
        for (int i = 0; i < count; i++) {
            double close = base + increment * i;
            bars.add(candle(Instant.ofEpochSecond(end - (long) (count - i) * step),
                    close, close, close - .2, close + .2, 100));
        }
        return bars;
    }

    private static List<ContractCandle> mirror(List<ContractCandle> bars) {
        return bars.stream().map(c -> candle(c.timestamp(), 200 - c.open().doubleValue(),
                200 - c.close().doubleValue(), 200 - c.high().doubleValue(),
                200 - c.low().doubleValue(), c.volume().doubleValue())).toList();
    }

    private static void replace(List<ContractCandle> bars, int i, double o, double c, double l, double h, double v) {
        bars.set(i, candle(bars.get(i).timestamp(), o, c, l, h, v));
    }

    private static ContractCandle candle(Instant t, double o, double c, double l, double h, double v) {
        return new ContractCandle(t, BigDecimal.valueOf(o), BigDecimal.valueOf(h), BigDecimal.valueOf(l),
                BigDecimal.valueOf(c), BigDecimal.valueOf(v));
    }
}
