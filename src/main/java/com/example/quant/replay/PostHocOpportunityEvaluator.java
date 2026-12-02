package com.example.quant.replay;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * P2 策略验证闸门：对每分钟/每轮榜单 Top N 统计后续 1/3/5/10 分钟多空扣费净收益分布、胜率、盈亏比与流动性分层。
 */
public class PostHocOpportunityEvaluator {
    public static final List<Integer> DEFAULT_HORIZONS = List.of(1, 3, 5, 10);
    private static final BigDecimal TEN_THOUSAND = BigDecimal.valueOf(10_000L);
    private static final BigDecimal HIGH_LIQ_THRESHOLD = BigDecimal.valueOf(100_000_000L);
    private static final BigDecimal MID_LIQ_THRESHOLD = BigDecimal.valueOf(10_000_000L);

    public enum RankingMode {
        CHANGE_5M,
        CHANGE_10M,
        VOL_ADJUSTED,
        SNAPSHOT_RANK
    }

    public enum LiquidityTier {
        ALL,
        HIGH,
        MID,
        LOW
    }

    public record SnapshotPoint(
            Instant timestamp,
            String symbol,
            BigDecimal entryPrice,
            BigDecimal volume24h,
            BigDecimal change5mPct,
            BigDecimal change10mPct,
            BigDecimal volAdjustedChange,
            int snapshotRank
    ) {
        public LiquidityTier liquidityTier() {
            if (volume24h == null || volume24h.compareTo(MID_LIQ_THRESHOLD) < 0) {
                return LiquidityTier.LOW;
            }
            if (volume24h.compareTo(HIGH_LIQ_THRESHOLD) >= 0) {
                return LiquidityTier.HIGH;
            }
            return LiquidityTier.MID;
        }
    }

    public record EvalConfig(
            int topN,
            RankingMode rankingMode,
            BigDecimal roundTripFeeBps,
            BigDecimal roundTripSlippageBps,
            List<Integer> horizonsMinutes
    ) {
        public BigDecimal totalCostBps() {
            BigDecimal fee = roundTripFeeBps == null ? BigDecimal.ZERO : roundTripFeeBps;
            BigDecimal slip = roundTripSlippageBps == null ? BigDecimal.ZERO : roundTripSlippageBps;
            return fee.add(slip);
        }
    }

    public record EvaluatedSample(
            SnapshotPoint point,
            LiquidityTier tier,
            Map<Integer, BigDecimal> longNetBpsByHorizon,
            Map<Integer, BigDecimal> shortNetBpsByHorizon
    ) {
    }

    public record HorizonStats(
            int horizonMinutes,
            String direction,
            LiquidityTier tier,
            int sampleCount,
            BigDecimal winRate,
            BigDecimal meanNetBps,
            BigDecimal medianNetBps,
            BigDecimal p10NetBps,
            BigDecimal p25NetBps,
            BigDecimal p75NetBps,
            BigDecimal p90NetBps,
            BigDecimal profitFactor,
            BigDecimal payoffRatio
    ) {
    }

    public record EvaluationReport(
            EvalConfig config,
            List<EvaluatedSample> samples,
            List<HorizonStats> stats
    ) {
    }

    public EvaluationReport evaluate(
            List<SnapshotPoint> snapshotPoints,
            List<MarketCandle1mEntity> candles,
            EvalConfig config
    ) {
        EvalConfig safeConfig = config == null
                ? new EvalConfig(10, RankingMode.CHANGE_5M, new BigDecimal("10"), new BigDecimal("6"), DEFAULT_HORIZONS)
                : config;
        List<Integer> horizons = (safeConfig.horizonsMinutes() == null || safeConfig.horizonsMinutes().isEmpty())
                ? DEFAULT_HORIZONS : safeConfig.horizonsMinutes();
        BigDecimal totalCostBps = safeConfig.totalCostBps();

        Map<String, NavigableMap<Instant, BigDecimal>> closeBySymbol = new LinkedHashMap<>();
        if (candles != null) {
            for (MarketCandle1mEntity c : candles) {
                if (c == null || c.getSymbol() == null || c.getOpenTime() == null || c.getClosePrice() == null) {
                    continue;
                }
                closeBySymbol.computeIfAbsent(c.getSymbol().trim().toUpperCase(), k -> new TreeMap<>())
                        .put(c.getOpenTime(), c.getClosePrice());
            }
        }

        Map<Instant, List<SnapshotPoint>> grouped = new TreeMap<>();
        if (snapshotPoints != null) {
            for (SnapshotPoint p : snapshotPoints) {
                if (p == null || p.timestamp() == null || p.symbol() == null || p.entryPrice() == null
                        || p.entryPrice().signum() <= 0) {
                    continue;
                }
                grouped.computeIfAbsent(p.timestamp(), k -> new ArrayList<>()).add(p);
            }
        }

        List<EvaluatedSample> samples = new ArrayList<>();
        for (List<SnapshotPoint> bucket : grouped.values()) {
            List<SnapshotPoint> ranked = selectTopN(bucket, safeConfig.rankingMode(), safeConfig.topN());
            for (SnapshotPoint p : ranked) {
                NavigableMap<Instant, BigDecimal> series = closeBySymbol.get(p.symbol().trim().toUpperCase());
                if (series == null || series.isEmpty()) {
                    continue;
                }
                Map<Integer, BigDecimal> longMap = new LinkedHashMap<>();
                Map<Integer, BigDecimal> shortMap = new LinkedHashMap<>();
                for (int h : horizons) {
                    Instant targetTime = p.timestamp().plus(Duration.ofMinutes(h));
                    BigDecimal futureClose = lookupCloseAtOrAfter(series, targetTime, Duration.ofMinutes(1));
                    if (futureClose == null || futureClose.signum() <= 0) {
                        continue;
                    }
                    BigDecimal grossLong = futureClose.subtract(p.entryPrice())
                            .multiply(TEN_THOUSAND)
                            .divide(p.entryPrice(), 4, RoundingMode.HALF_UP);
                    BigDecimal grossShort = grossLong.negate();
                    longMap.put(h, grossLong.subtract(totalCostBps));
                    shortMap.put(h, grossShort.subtract(totalCostBps));
                }
                if (!longMap.isEmpty()) {
                    samples.add(new EvaluatedSample(p, p.liquidityTier(), longMap, shortMap));
                }
            }
        }

        List<HorizonStats> stats = new ArrayList<>();
        for (int h : horizons) {
            for (LiquidityTier tier : LiquidityTier.values()) {
                List<BigDecimal> longVals = extract(samples, h, true, tier);
                if (!longVals.isEmpty()) {
                    stats.add(computeStats(h, "LONG", tier, longVals));
                }
                List<BigDecimal> shortVals = extract(samples, h, false, tier);
                if (!shortVals.isEmpty()) {
                    stats.add(computeStats(h, "SHORT", tier, shortVals));
                }
            }
        }
        return new EvaluationReport(safeConfig, List.copyOf(samples), List.copyOf(stats));
    }

    private static List<SnapshotPoint> selectTopN(List<SnapshotPoint> bucket, RankingMode mode, int topN) {
        int limit = Math.max(1, topN);
        Comparator<SnapshotPoint> cmp = switch (mode == null ? RankingMode.CHANGE_5M : mode) {
            case CHANGE_5M -> Comparator.comparing(
                    (SnapshotPoint p) -> p.change5mPct() == null ? BigDecimal.ZERO : p.change5mPct().abs(),
                    Comparator.reverseOrder());
            case CHANGE_10M -> Comparator.comparing(
                    (SnapshotPoint p) -> p.change10mPct() == null ? BigDecimal.ZERO : p.change10mPct().abs(),
                    Comparator.reverseOrder());
            case VOL_ADJUSTED -> Comparator.comparing(
                    (SnapshotPoint p) -> p.volAdjustedChange() == null ? BigDecimal.ZERO : p.volAdjustedChange().abs(),
                    Comparator.reverseOrder());
            case SNAPSHOT_RANK -> Comparator.comparingInt(SnapshotPoint::snapshotRank);
        };
        return bucket.stream()
                .sorted(cmp.thenComparing(SnapshotPoint::symbol))
                .limit(limit)
                .collect(Collectors.toList());
    }

    private static BigDecimal lookupCloseAtOrAfter(NavigableMap<Instant, BigDecimal> series,
                                                   Instant target, Duration maxTolerance) {
        Map.Entry<Instant, BigDecimal> entry = series.ceilingEntry(target);
        if (entry == null) {
            return null;
        }
        if (Duration.between(target, entry.getKey()).compareTo(maxTolerance) > 0) {
            return null;
        }
        return entry.getValue();
    }

    private static List<BigDecimal> extract(List<EvaluatedSample> samples, int horizon,
                                            boolean isLong, LiquidityTier tier) {
        List<BigDecimal> values = new ArrayList<>();
        for (EvaluatedSample s : samples) {
            if (tier != LiquidityTier.ALL && s.tier() != tier) {
                continue;
            }
            BigDecimal val = isLong ? s.longNetBpsByHorizon().get(horizon) : s.shortNetBpsByHorizon().get(horizon);
            if (val != null) {
                values.add(val);
            }
        }
        return values;
    }

    private static HorizonStats computeStats(int horizon, String direction, LiquidityTier tier, List<BigDecimal> values) {
        List<BigDecimal> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        int n = sorted.size();
        BigDecimal sum = BigDecimal.ZERO;
        BigDecimal winSum = BigDecimal.ZERO;
        BigDecimal lossAbsSum = BigDecimal.ZERO;
        int wins = 0;
        int losses = 0;
        for (BigDecimal v : sorted) {
            sum = sum.add(v);
            if (v.signum() > 0) {
                wins++;
                winSum = winSum.add(v);
            } else if (v.signum() < 0) {
                losses++;
                lossAbsSum = lossAbsSum.add(v.abs());
            }
        }
        BigDecimal winRate = BigDecimal.valueOf(wins).divide(BigDecimal.valueOf(n), 4, RoundingMode.HALF_UP);
        BigDecimal mean = sum.divide(BigDecimal.valueOf(n), 4, RoundingMode.HALF_UP);
        BigDecimal profitFactor = lossAbsSum.signum() == 0
                ? (winSum.signum() > 0 ? BigDecimal.valueOf(999) : BigDecimal.ZERO)
                : winSum.divide(lossAbsSum, 4, RoundingMode.HALF_UP);
        BigDecimal avgWin = wins == 0 ? BigDecimal.ZERO : winSum.divide(BigDecimal.valueOf(wins), 4, RoundingMode.HALF_UP);
        BigDecimal avgLoss = losses == 0 ? BigDecimal.ZERO : lossAbsSum.divide(BigDecimal.valueOf(losses), 4, RoundingMode.HALF_UP);
        BigDecimal payoffRatio = avgLoss.signum() == 0
                ? (avgWin.signum() > 0 ? BigDecimal.valueOf(999) : BigDecimal.ZERO)
                : avgWin.divide(avgLoss, 4, RoundingMode.HALF_UP);

        return new HorizonStats(
                horizon, direction, tier, n, winRate, mean,
                quantile(sorted, 0.50),
                quantile(sorted, 0.10),
                quantile(sorted, 0.25),
                quantile(sorted, 0.75),
                quantile(sorted, 0.90),
                profitFactor, payoffRatio
        );
    }

    private static BigDecimal quantile(List<BigDecimal> sorted, double p) {
        if (sorted.size() == 1) {
            return sorted.get(0).setScale(4, RoundingMode.HALF_UP);
        }
        double idx = p * (sorted.size() - 1);
        int lo = (int) Math.floor(idx);
        int hi = (int) Math.ceil(idx);
        if (lo == hi) {
            return sorted.get(lo).setScale(4, RoundingMode.HALF_UP);
        }
        BigDecimal w = BigDecimal.valueOf(idx - lo);
        return sorted.get(lo).add(sorted.get(hi).subtract(sorted.get(lo)).multiply(w))
                .setScale(4, RoundingMode.HALF_UP);
    }
}
