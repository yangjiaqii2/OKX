package com.example.quant.agent.platform;

import com.example.quant.crypto.dto.ContractCandle;
import java.math.BigDecimal;
import java.math.MathContext;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

final class PriceActionContextBuilder {
    private static final String BTC = "BTC-USDT-SWAP";
    private static final long FOUR_HOURS = 14_400;
    private static final long DAY = 86_400;
    private static final BigDecimal LEVEL_SPACING = new BigDecimal("0.006");

    private PriceActionContextBuilder() {}

    static String build(DirectionCandles cache, String symbol, BigDecimal price, Instant now) {
        StringBuilder out = new StringBuilder("合约=").append(symbol).append(" 最新价=").append(price);
        if (cache == null) return out.toString();
        var four = cache.cached(symbol, "4H", now);
        var hour = cache.cached(symbol, "1H", now);
        appendBars(out, "1D", daily(four), 8);
        appendBars(out, "4H", four, 12);
        appendBars(out, "1H", hour, 12);
        appendBars(out, "15m", cache.cached(symbol, "15m", now), 8);
        appendLevels(out, four, hour, price);
        if (hour.size() >= 15) {
            out.append(String.format(Locale.ROOT, "\n1H ATR(14)=%.2f%%", 100 * DirectionalStructureAnalyzer.atrPct(hour, 14)));
        }
        if (!BTC.equalsIgnoreCase(symbol)) {
            var btcHour = cache.cached(BTC, "1H", now);
            if (btcHour.size() >= 24) {
                out.append("\nBTC 24h涨跌=").append(change(btcHour.get(btcHour.size() - 24).open(),
                        btcHour.get(btcHour.size() - 1).close()));
            }
            var btcFour = tail(cache.cached(BTC, "4H", now), 4);
            if (!btcFour.isEmpty()) out.append("\nBTC 4H形态=").append(btcFour.stream().map(PriceActionContextBuilder::shape).toList());
        }
        return out.toString();
    }

    // DirectionCandles supplies contiguous, aligned, closed bars in ascending time order.
    static List<ContractCandle> daily(List<ContractCandle> four) {
        List<ContractCandle> days = new ArrayList<>();
        for (int i = 0; i + 5 < four.size(); i++) {
            var first = four.get(i);
            long start = first.timestamp().getEpochSecond();
            if (Math.floorMod(start, DAY) != 0) continue;
            var last = four.get(i + 5);
            if (last.timestamp().getEpochSecond() != start + 5 * FOUR_HOURS) continue;
            BigDecimal high = first.high(), low = first.low(), volume = BigDecimal.ZERO;
            for (var bar : four.subList(i, i + 6)) {
                high = high.max(bar.high());
                low = low.min(bar.low());
                volume = volume.add(bar.volume());
            }
            days.add(new ContractCandle(first.timestamp(), first.open(), high, low, last.close(), volume));
            i += 5;
        }
        return days;
    }

    private static void appendBars(StringBuilder out, String frame, List<ContractCandle> bars, int count) {
        if (bars.isEmpty()) return;
        out.append('\n').append(frame).append(" 已收盘（UTC，由早到晚，量比取此前最多20根均量）");
        for (int i = Math.max(0, bars.size() - count); i < bars.size(); i++) {
            var bar = bars.get(i);
            out.append('\n').append(bar.timestamp()).append(" O/H/L/C=")
                    .append(price(bar.open())).append('/').append(price(bar.high())).append('/')
                    .append(price(bar.low())).append('/').append(price(bar.close())).append(' ')
                    .append(change(bar.open(), bar.close())).append(' ').append(shape(bar));
            var prior = bars.subList(Math.max(0, i - 20), i);
            BigDecimal total = prior.stream().map(ContractCandle::volume).reduce(BigDecimal.ZERO, BigDecimal::add);
            if (total.signum() == 0) {
                out.append(" 量比未知");
            } else {
                double ratio = bar.volume().multiply(BigDecimal.valueOf(prior.size())).divide(total, MathContext.DECIMAL64).doubleValue();
                out.append(String.format(Locale.ROOT, " %s(%.2fx)", ratio >= 1.5 ? "放量" : ratio <= 0.6 ? "缩量" : "平量", ratio));
            }
        }
    }

    static String shape(ContractCandle bar) {
        BigDecimal range = bar.high().subtract(bar.low());
        BigDecimal body = bar.close().subtract(bar.open());
        BigDecimal size = body.abs();
        String label;
        if (size.movePointRight(1).compareTo(range) <= 0) {
            label = "十字星";
        } else {
            boolean strong = size.movePointRight(1).compareTo(range.multiply(BigDecimal.valueOf(7))) >= 0;
            label = (strong ? "强" : "") + (body.signum() > 0 ? "阳" : "阴");
        }
        if (range.signum() > 0) {
            BigDecimal half = range.multiply(new BigDecimal("0.5"));
            if (bar.high().subtract(bar.open().max(bar.close())).compareTo(half) >= 0) label += " 长上影";
            if (bar.open().min(bar.close()).subtract(bar.low()).compareTo(half) >= 0) label += " 长下影";
        }
        return label;
    }

    private static void appendLevels(StringBuilder out, List<ContractCandle> four, List<ContractCandle> hour, BigDecimal current) {
        List<BigDecimal> highs = new ArrayList<>(), lows = new ArrayList<>();
        collectSwings(tail(four, 45), highs, lows);
        if (!highs.isEmpty()) out.append("\n4H 波段高点=").append(tail(highs, 3));
        if (!lows.isEmpty()) out.append("\n4H 波段低点=").append(tail(lows, 3));
        collectSwings(tail(hour, 48), highs, lows);
        if (current != null && current.signum() > 0) {
            // A former high can become support and a former low can become resistance.
            List<BigDecimal> levels = new ArrayList<>(highs);
            levels.addAll(lows);
            appendSide(out, levels, current, true);
            appendSide(out, levels, current, false);
        }
    }

    private static void collectSwings(List<ContractCandle> bars, List<BigDecimal> highs, List<BigDecimal> lows) {
        for (int i = 2; i + 2 < bars.size(); i++) {
            var pivot = bars.get(i);
            boolean high = true, low = true;
            for (int j = i - 2; j <= i + 2; j++) {
                if (j == i) continue;
                high &= pivot.high().compareTo(bars.get(j).high()) > 0;
                low &= pivot.low().compareTo(bars.get(j).low()) < 0;
            }
            if (high) highs.add(pivot.high());
            if (low) lows.add(pivot.low());
        }
    }

    private static void appendSide(StringBuilder out, List<BigDecimal> levels, BigDecimal current, boolean above) {
        var sorted = levels.stream().filter(level -> level.compareTo(current) == (above ? 1 : -1))
                .sorted(above ? Comparator.naturalOrder() : Comparator.reverseOrder()).toList();
        List<String> nearest = new ArrayList<>();
        BigDecimal previous = null;
        for (var level : sorted) {
            if (previous != null && level.subtract(previous).abs().compareTo(previous.multiply(LEVEL_SPACING)) < 0) continue;
            nearest.add(price(level) + "(" + change(current, level) + ")");
            previous = level;
            if (nearest.size() == 3) break;
        }
        if (!nearest.isEmpty()) out.append(above ? "\n阻力位=" : "\n支撑位=").append(nearest);
    }

    private static String change(BigDecimal base, BigDecimal value) {
        return String.format(Locale.ROOT, "%+.2f%%", value.subtract(base).movePointRight(2).divide(base, MathContext.DECIMAL64));
    }

    private static String price(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    private static <T> List<T> tail(List<T> list, int count) {
        return list.subList(Math.max(0, list.size() - count), list.size());
    }
}
