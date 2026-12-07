package com.example.quant.agent.platform;

import com.example.quant.crypto.dto.ContractCandle;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

import static com.example.quant.agent.platform.DirectionSetupType.*;
import static com.example.quant.agent.platform.MacroBias.*;

@Component
public class DirectionalStructureAnalyzer {
    private static final String BTC_SYMBOL = "BTC-USDT-SWAP";
    private static final double RETEST_DISTANCE = 0.0025;
    private static final double PULLBACK_DISTANCE = 0.0035;
    private final DirectionCandles candles;

    public DirectionalStructureAnalyzer(DirectionCandles candles) {
        this.candles = candles;
    }

    public record Result(MacroBias bias, DirectionSetupType setupType, String direction,
                         boolean midRange, boolean chop, double rangePosition,
                         double ema20DevPct, double rsi14, int htfLongScore, int htfShortScore,
                         boolean chopRegime, double extensionAtr15m, boolean full4hBear, boolean full4hBull,
                         boolean h1ReclaimBull, boolean h1ReclaimBear,
                         boolean flatRangeRegime, String rangeReversionDirection) {
        public Result(MacroBias bias, DirectionSetupType setupType, String direction,
                      boolean midRange, boolean chop, double rangePosition, double ema20DevPct, double rsi14,
                      int htfLongScore, int htfShortScore, boolean chopRegime, double extensionAtr15m,
                      boolean full4hBear, boolean full4hBull, boolean h1ReclaimBull, boolean h1ReclaimBear) {
            this(bias, setupType, direction, midRange, chop, rangePosition, ema20DevPct, rsi14, htfLongScore,
                    htfShortScore, chopRegime, extensionAtr15m, full4hBear, full4hBull, h1ReclaimBull,
                    h1ReclaimBear, false, "WAIT");
        }

        public Result(MacroBias bias, DirectionSetupType setupType, String direction,
                      boolean midRange, boolean chop, double rangePosition, double ema20DevPct, double rsi14,
                      int htfLongScore, int htfShortScore) {
            this(bias, setupType, direction, midRange, chop, rangePosition, ema20DevPct, rsi14,
                    htfLongScore, htfShortScore, false, 0.0, false, false, false, false);
        }

        boolean hasHtf() {
            return htfLongScore > 0 || htfShortScore > 0;
        }

        public Result(MacroBias bias, DirectionSetupType setupType, String direction,
                      boolean midRange, boolean chop, double rangePosition, double ema20DevPct, double rsi14) {
            this(bias, setupType, direction, midRange, chop, rangePosition, ema20DevPct, rsi14, 0, 0);
        }

        public Result(MacroBias bias, DirectionSetupType setupType, String direction,
                      boolean midRange, boolean chop, double rangePosition) {
            this(bias, setupType, direction, midRange, chop, rangePosition, 0.0, 50.0);
        }
    }

    // Project prices onto the trade direction so both sides use identical thresholds.
    private enum Side {
        LONG(1), SHORT(-1);

        final int sign;

        Side(int sign) {
            this.sign = sign;
        }

        double open(ContractCandle c) { return sign * c.open().doubleValue(); }
        double close(ContractCandle c) { return sign * c.close().doubleValue(); }
        double high(ContractCandle c) { return sign * (sign > 0 ? c.high() : c.low()).doubleValue(); }
        double low(ContractCandle c) { return sign * (sign > 0 ? c.low() : c.high()).doubleValue(); }
    }

    public Result analyze(String symbol, double price, Instant now) {
        if (!Double.isFinite(price) || price <= 0) {
            return new Result(UNKNOWN, NONE, "WAIT", false, false, Double.NaN);
        }
        List<ContractCandle> five = candles.get(symbol, "5m", now);
        double dev = 0;
        if (five.size() >= 20) {
            double ema20 = ema(five, five.size(), 20);
            dev = (price - ema20) / ema20;
        }
        double rsi14 = five.size() >= 15 ? rsi(five, five.size()) : 50;
        List<ContractCandle> fourHour = candles.get(symbol, "4H", now);
        List<ContractCandle> hourly = candles.get(symbol, "1H", now);
        List<ContractCandle> fifteen = candles.get(symbol, "15m", now);
        boolean chopRegime = adx(hourly, 14) < 20 && efficiencyRatio(hourly, 20) < .25;
        if (!hasTrendHistory(fourHour, hourly, fifteen)) {
            return new Result(UNKNOWN, NONE, "WAIT", false, false, Double.NaN, dev, rsi14, 0, 0,
                    chopRegime, 0.0, false, false, false, false);
        }
        TrendScores htf = trendScores(price, fourHour, hourly, fifteen);
        if (!BTC_SYMBOL.equalsIgnoreCase(symbol)) blendBtcTrend(htf, hourly, now);
        int diff = htf.longs - htf.shorts;
        MacroBias bias = diff >= 20 ? BULL_BIAS : diff <= -20 ? BEAR_BIAS : RANGE_BIAS;
        double position = bias == RANGE_BIAS ? localPosition(price, fifteen, five, hourly)
                : position(price, hourly, 72);
        boolean middle = bias == RANGE_BIAS && position >= 0.30 && position <= 0.70;
        boolean chop = five.size() >= 33 && choppy(five);
        DirectionSetupType setup = NONE;
        String direction = "WAIT";
        if (!five.isEmpty()) {
            ContractCandle latest = five.get(five.size() - 1);
            if (bias == RANGE_BIAS) {
                Side edge = position <= 0.18 ? Side.LONG : position >= 0.82 ? Side.SHORT : null;
                if (edge != null && ((edge == Side.LONG ? rsi14 <= 38 : rsi14 >= 62) || reversal(latest, edge))) {
                    setup = SWEEP_RECLAIM;
                    direction = edge.name();
                }
            } else if (!chop) {
                Side side = bias == BULL_BIAS ? Side.LONG : Side.SHORT;
                if (fifteen.size() >= 18 && breakout(fifteen, five, side)) {
                    setup = BREAKOUT_RETEST;
                } else if (pullback(fifteen, five, side)) {
                    setup = PULLBACK_CONTINUATION;
                }
                if (setup != NONE) direction = side.name();
            }
        }
        return new Result(bias, setup, direction, middle, chop, position, dev, rsi14, htf.longs, htf.shorts,
                chopRegime, extensionInAtr(price, fifteen),
                htf.full4hBear, htf.full4hBull, htf.h1ReclaimBull, htf.h1ReclaimBear, htf.flatRangeRegime,
                htf.flatRangeRegime ? rangeReversionDirection(hourly, fifteen, five) : "WAIT");
    }

    static double bollingerZ(List<ContractCandle> bars, int period) {
        if (bars == null || period <= 0 || bars.size() < period) return 0.0;
        int start = bars.size() - period;
        double mean = 0, sumSquaredDeviations = 0;
        for (int i = start; i < bars.size(); i++) {
            double value = close(bars, i);
            double delta = value - mean;
            mean += delta / (i - start + 1);
            sumSquaredDeviations += delta * (value - mean);
        }
        double sd = Math.sqrt(sumSquaredDeviations / period);
        return sd > 0 ? (close(bars, bars.size() - 1) - mean) / sd : 0.0;
    }

    private static String rangeReversionDirection(List<ContractCandle> hourly, List<ContractCandle> fifteen,
                                                   List<ContractCandle> five) {
        if (five.isEmpty() || hourly.size() < 20 || fifteen.size() < 20) return "WAIT";
        double z1h = bollingerZ(hourly, 20);
        double z15 = bollingerZ(fifteen, 20);
        ContractCandle last = five.get(five.size() - 1);
        int body = last.close().compareTo(last.open());
        int closeLocation = last.close().subtract(last.low()).compareTo(last.high().subtract(last.close()));
        if (z1h <= -1.6 && z15 <= -1.3 && body > 0 && closeLocation > 0) return "LONG";
        if (z1h >= 1.6 && z15 >= 1.3 && body < 0 && closeLocation < 0) return "SHORT";
        return "WAIT";
    }

    private static boolean hasTrendHistory(List<ContractCandle> fourHour, List<ContractCandle> hourly,
                                           List<ContractCandle> fifteen) {
        return fourHour.size() >= 50 || hourly.size() >= 53 || fifteen.size() >= 20;
    }

    private void blendBtcTrend(TrendScores htf, List<ContractCandle> hourly, Instant now) {
        if (hourly.size() < 25) return;
        var btc1h = candles.get(BTC_SYMBOL, "1H", now);
        if (btc1h.size() < 25) return;
        double corr = hourlyReturnCorrelation(hourly, btc1h, 24);
        if (!Double.isFinite(corr)) return;
        double wBtc = Math.max(0.0, Math.min(0.45, (corr - 0.35) / 0.65 * 0.45));
        if (wBtc == 0) return;
        var fourHour = candles.get(BTC_SYMBOL, "4H", now);
        var fifteen = candles.get(BTC_SYMBOL, "15m", now);
        if (!hasTrendHistory(fourHour, btc1h, fifteen)) return;

        var five = candles.get(BTC_SYMBOL, "5m", now);
        for (var frame : List.of(five, fifteen, btc1h, fourHour)) {
            if (frame.isEmpty()) continue;
            double price = close(frame, frame.size() - 1);
            if (Double.isFinite(price) && price > 0) {
                TrendScores btc = trendScores(price, fourHour, btc1h, fifteen);
                htf.longs = (int) Math.round((1.0 - wBtc) * htf.longs + wBtc * btc.longs);
                htf.shorts = (int) Math.round((1.0 - wBtc) * htf.shorts + wBtc * btc.shorts);
            }
            return;
        }
    }

    static double hourlyReturnCorrelation(List<ContractCandle> a, List<ContractCandle> b, int window) {
        int available = Math.min(a.size(), b.size());
        if (available < 11 || window < 2) return Double.NaN;
        int count = Math.min(window, available - 1);
        double meanA = 0, meanB = 0, varianceA = 0, varianceB = 0, covariance = 0;
        for (int i = 1; i <= count; i++) {
            double x = simpleReturn(a, a.size() - 1 - count + i);
            double y = simpleReturn(b, b.size() - 1 - count + i);
            double dx = x - meanA, dy = y - meanB;
            meanA += dx / i;
            meanB += dy / i;
            varianceA += dx * (x - meanA);
            varianceB += dy * (y - meanB);
            covariance += dx * (y - meanB);
        }
        if (varianceA <= 0 || varianceB <= 0) return Double.NaN;
        return covariance / (Math.sqrt(varianceA) * Math.sqrt(varianceB));
    }

    private static double simpleReturn(List<ContractCandle> bars, int index) {
        double prior = close(bars, index - 1);
        return (close(bars, index) - prior) / prior;
    }

    static double efficiencyRatio(List<ContractCandle> bars, int window) {
        if (bars == null || window <= 0 || bars.size() <= window) return 0.5;
        int end = bars.size() - 1;
        double travel = 0;
        for (int i = end - window + 1; i <= end; i++) {
            travel += Math.abs(close(bars, i) - close(bars, i - 1));
        }
        return travel > 0 ? Math.abs(close(bars, end) - close(bars, end - window)) / travel : 0.0;
    }

    static double adx(List<ContractCandle> bars, int period) {
        if (bars == null || period <= 0 || bars.size() <= 2L * period) return 25.0;
        int start = bars.size() - 2 * period;
        double tr = 0, plus = 0, minus = 0, dxSum = 0, lastDx = 0;
        for (int i = start; i < bars.size(); i++) {
            var bar = bars.get(i);
            var prior = bars.get(i - 1);
            double high = bar.high().doubleValue(), low = bar.low().doubleValue();
            double up = high - prior.high().doubleValue(), down = prior.low().doubleValue() - low;
            double previousClose = prior.close().doubleValue();
            int count = i - start + 1;
            if (count > period) {
                tr -= tr / period;
                plus -= plus / period;
                minus -= minus / period;
            }
            tr += Math.max(high, previousClose) - Math.min(low, previousClose);
            plus += up > down && up > 0 ? up : 0;
            minus += down > up && down > 0 ? down : 0;
            if (count < period) continue;
            // The common TR denominator cancels in the ratio of directional indicators.
            double dx = plus + minus > 0 ? 100 * Math.abs(plus - minus) / (plus + minus) : 0;
            if (i == bars.size() - 1) lastDx = dx;
            else dxSum += dx;
        }
        if (!(tr > 0 && plus + minus > 0)) return 25.0;
        // Seed ADX with the first period of DX values, then apply the last Wilder update.
        return ((period - 1) * (dxSum / period) + lastDx) / period;
    }

    static double extensionInAtr(double price, List<ContractCandle> fifteen) {
        if (fifteen == null || fifteen.size() < 20) return 0.0;
        double atr = atrPct(fifteen, 14) * price;
        return atr > 0 ? (price - ema(fifteen, fifteen.size(), 20)) / atr : 0.0;
    }

    static double atrPct(List<ContractCandle> bars, int period) {
        if (bars == null || period <= 0 || bars.size() <= period) return 0.0;
        int start = bars.size() - period;
        ContractCandle prior = bars.get(start - 1);
        if (prior == null || prior.close() == null) return 0.0;
        double previousClose = prior.close().doubleValue();
        if (!Double.isFinite(previousClose) || previousClose <= 0) return 0.0;
        double total = 0;
        for (int i = start; i < bars.size(); i++) {
            ContractCandle bar = bars.get(i);
            if (bar == null || bar.high() == null || bar.low() == null || bar.close() == null) return 0.0;
            double high = bar.high().doubleValue(), low = bar.low().doubleValue(), close = bar.close().doubleValue();
            if (!Double.isFinite(high) || !(0 < low && low <= close && close <= high)) return 0.0;
            total += Math.max(high, previousClose) - Math.min(low, previousClose);
            previousClose = close;
        }
        double fraction = total / period / previousClose;
        return Double.isFinite(fraction) ? fraction : 0.0;
    }

    private static double localPosition(double price, List<ContractCandle> fifteen, List<ContractCandle> five,
                                        List<ContractCandle> hourly) {
        if (fifteen.size() >= 16) return position(price, fifteen, 16);
        if (five.size() >= 48) return position(price, five, 48);
        return position(price, hourly, 4);
    }

    private static double position(double price, List<ContractCandle> bars, int count) {
        int n = bars.size();
        if (n == 0) return Double.NaN;
        count = Math.min(count, n);
        double low = extreme(bars, n - count, n, Side.LONG, false);
        double high = extreme(bars, n - count, n, Side.LONG, true);
        return high > low ? (price - low) / (high - low) : 0.5;
    }

    private static final class TrendScores {
        int longs;
        int shorts;
        boolean full4hBear;
        boolean full4hBull;
        boolean flatRangeRegime;
        boolean h1ReclaimBull;
        boolean h1ReclaimBear;

        void compare(double value, double reference, int points) {
            if (value > reference) longs += points;
            else if (value < reference) shorts += points;
        }
    }

    private static TrendScores trendScores(double price, List<ContractCandle> fourHour,
                                          List<ContractCandle> hourly, List<ContractCandle> fifteen) {
        TrendScores scores = new TrendScores();
        int n4 = fourHour.size();
        if (n4 >= 50) {
            double fast = ema(fourHour, n4, 20);
            scores.compare(price, fast, 15);
            double slow = ema(fourHour, n4, 50);
            scores.compare(fast, slow, 5);
            scores.full4hBear = price < fast && fast < slow;
            scores.full4hBull = price > fast && fast > slow;
            scores.flatRangeRegime = Math.abs(fast - slow) / price < 0.015 && efficiencyRatio(fourHour, 12) < 0.25;
        }
        int n1 = hourly.size();
        if (n1 >= 53) {
            double fast = ema(hourly, n1, 20);
            scores.compare(price, fast, 15);
            double slow = ema(hourly, n1, 50);
            double previousFast = ema(hourly, n1 - 2, 20);
            scores.compare(fast, slow, 10);
            scores.compare(fast, previousFast, 10);
            scores.h1ReclaimBull = price > slow && fast > previousFast;
            scores.h1ReclaimBear = price < slow && fast < previousFast;
        }
        int n15 = fifteen.size();
        if (n15 >= 20) {
            double fast = ema(fifteen, n15, 20);
            scores.compare(price, fast, 15);
            if (n15 >= 50) {
                scores.compare(fast, ema(fifteen, n15, 50), 10);
                scores.compare(fast, ema(fifteen, n15 - 3, 20), 5);
            }
        }
        return scores;
    }

    private static boolean choppy(List<ContractCandle> five) {
        int n = five.size();
        if (efficiencyRatio(five, 20) >= 0.25) return false;
        int crossings = 0, previous = 0;
        for (int i = n - 13; i < n; i++) {
            int sign = Double.compare(close(five, i), ema(five, i + 1, 20));
            if (sign == 0) continue;
            if (previous != 0 && previous != sign) crossings++;
            previous = sign;
        }
        return crossings >= 3;
    }

    private static boolean pullback(List<ContractCandle> fifteen, List<ContractCandle> five, Side side) {
        int n = five.size();
        ContractCandle latest = five.get(n - 1);
        if (!reversal(latest, side)) return false;
        double touch = side.low(latest);
        if (n > 1) {
            ContractCandle prior = five.get(n - 2);
            if (side.close(prior) < side.open(prior)) touch = Math.min(touch, side.low(prior));
        }
        return nearPullbackLevel(touch, five, n - 1, side)
                || nearPullbackLevel(touch, fifteen, fifteen.size(), side);
    }

    private static boolean nearPullbackLevel(double touch, List<ContractCandle> bars, int end, Side side) {
        if (end < 20) return false;
        double ema = side.sign * ema(bars, end, 20);
        double vwap = side.sign * vwap(bars, end);
        return Math.abs(touch - ema) <= PULLBACK_DISTANCE * Math.abs(ema)
                || Math.abs(touch - vwap) <= PULLBACK_DISTANCE * Math.abs(vwap);
    }

    private static boolean reversal(ContractCandle bar, Side side) {
        double body = side.close(bar) - side.open(bar);
        if (body > 0) return true;
        double wick = side.close(bar) - side.low(bar);
        return wick > 0 && wick >= 1.5 * Math.abs(body)
                && side.close(bar) >= (side.low(bar) + side.high(bar)) / 2;
    }

    private static boolean breakout(List<ContractCandle> fifteen, List<ContractCandle> five, Side side) {
        int n = fifteen.size();
        for (int b = n - 1; b >= n - 2; b--) {
            ContractCandle impulse = fifteen.get(b);
            Instant end = impulse.timestamp().plusSeconds(900);
            int start = five.size();
            while (start > 0 && !five.get(start - 1).timestamp().isBefore(end)) start--;
            int count = five.size() - start;
            if (count < 1 || count > 3 || !five.get(start).timestamp().equals(end)) continue;
            double normalVolume = volume(fifteen, b - 16, b);
            if (normalVolume <= 0 || impulse.volume().doubleValue() < 1.5 * normalVolume) continue;
            for (int lookback : new int[]{16, 4}) {
                double level = extreme(fifteen, b - lookback, b, side, true);
                if (side.open(impulse) > level || side.close(impulse) <= level) continue;
                if (retested(five, start, side, level)) return true;
            }
        }
        return false;
    }

    private static boolean retested(List<ContractCandle> bars, int start, Side side, double level) {
        double lowest = extreme(bars, start, bars.size(), side, false);
        ContractCandle latest = bars.get(bars.size() - 1);
        return lowest >= level && lowest - level <= RETEST_DISTANCE * Math.abs(level)
                && side.close(latest) > side.open(latest);
    }

    private static double close(List<ContractCandle> bars, int index) {
        return bars.get(index).close().doubleValue();
    }

    private static double edge(ContractCandle c, Side side, boolean high) {
        return high ? side.high(c) : side.low(c);
    }

    private static double extreme(List<ContractCandle> bars, int start, int end, Side side, boolean high) {
        double best = edge(bars.get(start), side, high);
        for (int i = start + 1; i < end; i++) {
            double value = edge(bars.get(i), side, high);
            best = high ? Math.max(best, value) : Math.min(best, value);
        }
        return best;
    }

    static double ema(List<ContractCandle> bars, int end, int period) {
        double value = close(bars, 0);
        for (int i = 1; i < period; i++) value += (close(bars, i) - value) / (i + 1);
        double alpha = 2.0 / (period + 1);
        for (int i = period; i < end; i++) value += alpha * (close(bars, i) - value);
        return value;
    }

    private static double volume(List<ContractCandle> bars, int start, int end) {
        double total = 0;
        for (int i = start; i < end; i++) total += bars.get(i).volume().doubleValue();
        return total / (end - start);
    }

    private static double vwap(List<ContractCandle> bars, int end) {
        double total = 0, weighted = 0;
        for (int i = end - 20; i < end; i++) {
            ContractCandle c = bars.get(i);
            double vol = c.volume().doubleValue();
            weighted += (c.high().doubleValue() + c.low().doubleValue() + c.close().doubleValue()) / 3 * vol;
            total += vol;
        }
        return total > 0 ? weighted / total : Double.NaN;
    }

    private static double rsi(List<ContractCandle> bars, int end) {
        double gain = 0, loss = 0;
        for (int i = 1; i < end; i++) {
            double delta = close(bars, i) - close(bars, i - 1);
            if (i > 14) {
                gain *= 13.0 / 14;
                loss *= 13.0 / 14;
            }
            gain += Math.max(0, delta) / 14;
            loss += Math.max(0, -delta) / 14;
        }
        return gain + loss == 0 ? 50 : 100 * gain / (gain + loss);
    }
}
