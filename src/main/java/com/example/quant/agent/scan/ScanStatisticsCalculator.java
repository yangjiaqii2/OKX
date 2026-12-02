package com.example.quant.agent.scan;

import com.example.quant.crypto.dto.ContractCandidate;
import com.example.quant.crypto.dto.ContractScoreBreakdown;
import com.example.quant.crypto.filter.FilterOutcome;
import com.example.quant.crypto.selection.V2ScoreDimension;
import com.example.quant.crypto.selection.V2SelectionScoreResult;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 截断 Top N 之前基于全量已评分候选计算分布、各因子均分与拒绝原因排行。
 */
public final class ScanStatisticsCalculator {
    private ScanStatisticsCalculator() {
    }

    public static Map<String, BigDecimal> scoreDistribution(
            List<ContractCandidate> allScored,
            Map<String, V2SelectionScoreResult> v2Scores
    ) {
        Map<String, BigDecimal> stats = new LinkedHashMap<>();
        if (allScored == null || allScored.isEmpty()) {
            return stats;
        }
        List<BigDecimal> v1 = new ArrayList<>(allScored.size());
        List<BigDecimal> v2 = new ArrayList<>();
        for (ContractCandidate c : allScored) {
            if (c == null) continue;
            v1.add(BigDecimal.valueOf(c.score()));
            if (v2Scores != null) {
                V2SelectionScoreResult res = v2Scores.get(c.instId());
                if (res != null && res.rankingScore() != null) {
                    v2.add(res.rankingScore());
                }
            }
        }
        putQuantiles(stats, "v1", v1);
        putQuantiles(stats, "v2", v2);
        return stats;
    }

    public static Map<String, BigDecimal> factorAverages(
            List<ContractCandidate> allScored,
            Map<String, V2SelectionScoreResult> v2Scores
    ) {
        Map<String, BigDecimal> avgs = new LinkedHashMap<>();
        if (allScored == null || allScored.isEmpty()) {
            return avgs;
        }
        long trend = 0, volume = 0, volatility = 0, liquidity = 0, oiFunding = 0, market = 0, newsRisk = 0;
        int breakdownCount = 0;
        for (ContractCandidate c : allScored) {
            if (c == null || c.scoreBreakdown() == null) continue;
            ContractScoreBreakdown b = c.scoreBreakdown();
            trend += b.trend();
            volume += b.volume();
            volatility += b.volatility();
            liquidity += b.liquidity();
            oiFunding += b.oiFunding();
            market += b.market();
            newsRisk += b.newsRisk();
            breakdownCount++;
        }
        if (breakdownCount > 0) {
            avgs.put("v1_trend", avg(trend, breakdownCount));
            avgs.put("v1_volume", avg(volume, breakdownCount));
            avgs.put("v1_volatility", avg(volatility, breakdownCount));
            avgs.put("v1_liquidity", avg(liquidity, breakdownCount));
            avgs.put("v1_oi_funding", avg(oiFunding, breakdownCount));
            avgs.put("v1_market", avg(market, breakdownCount));
            avgs.put("v1_news_risk", avg(newsRisk, breakdownCount));
        }

        if (v2Scores != null && !v2Scores.isEmpty()) {
            for (V2ScoreDimension dim : V2ScoreDimension.values()) {
                BigDecimal sum = BigDecimal.ZERO;
                int count = 0;
                for (V2SelectionScoreResult res : v2Scores.values()) {
                    if (res == null || res.dimensionScores() == null) continue;
                    BigDecimal val = res.dimensionScores().get(dim);
                    if (val != null) {
                        sum = sum.add(val);
                        count++;
                    }
                }
                if (count > 0) {
                    avgs.put("v2_" + dim.name().toLowerCase(Locale.ROOT),
                            sum.divide(BigDecimal.valueOf(count), 2, RoundingMode.HALF_UP));
                }
            }
        }
        return avgs;
    }

    public static Map<String, Integer> rejectReasonCounts(
            FilterOutcome outcome,
            List<ContractCandidate> allScored
    ) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        if (outcome != null && outcome.rejected() != null) {
            for (FilterOutcome.RejectedCandidate rej : outcome.rejected()) {
                if (rej == null || rej.rejection() == null) continue;
                String key = rej.rejection().filterName() + ":" + safeReason(rej.rejection().reason());
                counts.merge(key, 1, Integer::sum);
            }
        }
        if (allScored != null) {
            for (ContractCandidate c : allScored) {
                if (c == null) continue;
                if (!"AUTO_TRADE_ALLOWED".equals(c.action())) {
                    String signalKey = "scan_signal:" + (c.signalType() == null ? "UNKNOWN" : c.signalType().name());
                    counts.merge(signalKey, 1, Integer::sum);
                }
            }
        }
        return sortByCountDesc(counts);
    }

    public static Map<String, Integer> sortByCountDesc(Map<String, Integer> counts) {
        Map<String, Integer> sorted = new LinkedHashMap<>();
        counts.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder())
                        .thenComparing(Map.Entry.comparingByKey()))
                .forEach(e -> sorted.put(e.getKey(), e.getValue()));
        return sorted;
    }

    private static void putQuantiles(Map<String, BigDecimal> target, String prefix, List<BigDecimal> values) {
        if (values.isEmpty()) {
            return;
        }
        Collections.sort(values);
        target.put(prefix + "_min", scale2(values.get(0)));
        target.put(prefix + "_p25", scale2(percentile(values, 0.25)));
        target.put(prefix + "_median", scale2(percentile(values, 0.50)));
        target.put(prefix + "_p75", scale2(percentile(values, 0.75)));
        target.put(prefix + "_p90", scale2(percentile(values, 0.90)));
        target.put(prefix + "_max", scale2(values.get(values.size() - 1)));
    }

    static BigDecimal percentile(List<BigDecimal> sorted, double p) {
        if (sorted.isEmpty()) {
            return BigDecimal.ZERO;
        }
        if (sorted.size() == 1) {
            return sorted.get(0);
        }
        double idx = p * (sorted.size() - 1);
        int lo = (int) Math.floor(idx);
        int hi = (int) Math.ceil(idx);
        if (lo == hi) {
            return sorted.get(lo);
        }
        BigDecimal weight = BigDecimal.valueOf(idx - lo);
        BigDecimal diff = sorted.get(hi).subtract(sorted.get(lo));
        return sorted.get(lo).add(diff.multiply(weight));
    }

    private static BigDecimal avg(long sum, int count) {
        return BigDecimal.valueOf(sum).divide(BigDecimal.valueOf(count), 2, RoundingMode.HALF_UP);
    }

    private static BigDecimal scale2(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP);
    }

    private static String safeReason(String reason) {
        if (reason == null || reason.isBlank()) {
            return "UNKNOWN";
        }
        String trimmed = reason.trim();
        return trimmed.length() > 80 ? trimmed.substring(0, 80) : trimmed;
    }
}
