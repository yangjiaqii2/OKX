package com.example.quant.agent.platform;

import com.example.quant.realtime.event.MarketEvent;
import com.example.quant.realtime.state.InMemoryMarketStateStore;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 合约币种画像：按币种属性 + 实时波动率自动分类，为不同类型合约提供差异化的
 * 「多空判定逻辑 + 专属特征指标 + 杠杆上限」。所有类别均保持正常自动开仓，不做禁开拦截。
 */
public enum SymbolProfile {
    STABLE("稳定币", 10, "0.3%–0.6%", new BigDecimal("0.60"),
            "建议 tp1R≈0.8、tp2R≈1.3、tp3R≈1.8，tp1Pct≈50%（快进快出，见好就收）",
            """
            【稳定币多空判定逻辑 — 锚定均值回归，禁止追涨杀跌】
            - 做空条件：最新价高于 1.0000 锚定价（或高于 60m 均价 / 区间分位 > 60%），优先判 SHORT 吃回归；
            - 做多条件：最新价低于 1.0000 锚定价（或低于 60m 均价 / 区间分位 < 40%），优先判 LONG 吃回归；
            - 若紧贴锚定价，则按买卖五档厚度与挂单失衡判回归方向；止损贴近最小可行距离，止盈倍数 tp1R/tp2R/tp3R 设得更紧凑以便及时落袋。"""),
    MAJOR("主流币", 100, "0.5%–1.0%", new BigDecimal("0.80"),
            "建议 tp1R≈1.0、tp2R≈1.8、tp3R≈2.8，tp1Pct≈35%、tp2Pct≈35%（先落袋 35%，留 65% 吃趋势，浮盈达 0.8R 时系统自动提前推净保本止损）",
            """
            【主流币多空判定逻辑 — 大周期趋势跟随 + 回踩确认】
            - 做多条件：5m EMA20 偏离为正或 15m 趋势向上、高低点抬升，回踩不破近期结构低点时顺势判 LONG；
            - 做空条件：5m EMA20 偏离为负或 15m 趋势向下、高低点下移，反抽受阻时顺势判 SHORT；
            - 1m 买盘占比和盘口仅作顺势入场确认，不要仅凭单根 1m 噪音逆 5m/15m 主趋势摸顶抄底；止损设在结构位外侧（0.5%–1.0%）。"""),
    ALT("山寨币", 50, "0.6%–1.3%", new BigDecimal("0.85"),
            "建议 tp1R≈1.0、tp2R≈2.0、tp3R≈3.2，tp1Pct≈40%、tp2Pct≈30%（抗抖动，浮盈达 0.85R 时系统自动提前推净保本止损）",
            """
            【山寨币多空判定逻辑 — 量价共振 + 盘口深度验证，防假突破】
            - 做多条件：放量突破（量比 > 1.3）且买卖五档买盘占优、5m 结构未背离时判 LONG；若无量拉高且卖五明显压制，改判 SHORT 抓回落；
            - 做空条件：放量下破（量比 > 1.3）且卖盘深度占优时判 SHORT；若无量急跌且买五承接极强，改判 LONG 抓反抽；
            - 止损留足抗抖动空间（0.6%–1.3%）。"""),
    MEME("Meme/高波动", 20, "0.8%–1.5%", new BigDecimal("0.70"),
            "建议 tp1R≈0.9、tp2R≈1.6、tp3R≈2.5，tp1Pct≈50%、tp2Pct≈30%（情绪来去极快，TP1 先落袋一半现金，浮盈达 0.7R 时系统自动提前推净保本止损）",
            """
            【Meme/高波动多空判定逻辑 — 情绪过冲与插针反转，严禁追顶杀底】
            - 做空条件：60m 区间分位 > 80% 或 RSI14 > 70，尤其是出现长上影线（上影占比 > 35%）或放量滞涨时，判 SHORT 吃情绪回吐；
            - 做多条件：60m 区间分位 < 20% 或 RSI14 < 30，尤其是出现长下影线（下影占比 > 35%）或急跌缩量企稳时，判 LONG 吃反抽；
            - 处于区间中位（20%–80%）时再结合 5m 动量与盘口失衡顺势判定；止损设宽（0.8%–1.5%）防单根插针扫损，TP1 适当提高减仓比例尽早锁利。""");

    private static final Set<String> STABLE_BASES = Set.of(
            "USDC", "DAI", "FDUSD", "USDE", "TUSD", "PYUSD", "USDG", "USDP", "EURC", "AEUR"
    );
    private static final Set<String> MAJOR_BASES = Set.of(
            "BTC", "ETH", "SOL", "BNB", "XRP"
    );
    private static final Set<String> MEME_BASES = Set.of(
            "DOGE", "SHIB", "PEPE", "WIF", "BONK", "FLOKI", "TRUMP", "MELANIA",
            "POPCAT", "MEW", "BOME", "NEIRO", "PENGU", "FARTCOIN", "PNUT", "MOODENG",
            "BRETT", "TURBO", "SPX", "MEME", "PEOPLE", "ORDI", "SATS", "1000PEPE",
            "1000SHIB", "1000BONK", "1000FLOKI", "1000SATS", "BABYDOGE"
    );

    private static final BigDecimal HIGH_VOL_ATR_PCT = new BigDecimal("0.0035");   // 1m ATR > 0.35%
    private static final BigDecimal HIGH_VOL_RANGE_PCT = new BigDecimal("0.0300"); // 60m 振幅 > 3.0%

    private final String label;
    private final int maxLeverageCap;
    private final String suggestedRiskRange;
    private final BigDecimal earlyBreakEvenR;
    private final String tpGuidance;
    private final String promptGuidance;

    SymbolProfile(String label, int maxLeverageCap, String suggestedRiskRange,
                  BigDecimal earlyBreakEvenR, String tpGuidance, String promptGuidance) {
        this.label = label;
        this.maxLeverageCap = maxLeverageCap;
        this.suggestedRiskRange = suggestedRiskRange;
        this.earlyBreakEvenR = earlyBreakEvenR;
        this.tpGuidance = tpGuidance;
        this.promptGuidance = promptGuidance;
    }

    public String label() {
        return label;
    }

    public int maxLeverageCap() {
        return maxLeverageCap;
    }

    public String suggestedRiskRange() {
        return suggestedRiskRange;
    }

    public BigDecimal earlyBreakEvenR() {
        return earlyBreakEvenR;
    }

    public String tpGuidance() {
        return tpGuidance;
    }

    public String promptGuidance() {
        return promptGuidance;
    }

    /**
     * 为不同币种画像生成专属特征摘要，喂给 AI 做差异化多空判定。
     */
    public String buildProfileFeatures(BigDecimal livePrice, InMemoryMarketStateStore.SymbolMarketView view) {
        if (livePrice == null || livePrice.signum() <= 0) {
            return "";
        }
        List<MarketEvent.CandleEvent> candles = view == null ? null : view.candles1m();
        return switch (this) {
            case STABLE -> {
                double pegBps = (livePrice.doubleValue() - 1.0) * 10_000.0;
                String meanPart = "";
                if (candles != null && !candles.isEmpty()) {
                    int start = Math.max(0, candles.size() - 60);
                    double sum = 0.0;
                    for (int i = start; i < candles.size(); i++) sum += candles.get(i).close().doubleValue();
                    double avg = sum / (candles.size() - start);
                    double devBps = (livePrice.doubleValue() - avg) / avg * 10_000.0;
                    meanPart = String.format(" | 相对60m均价偏离=%+.2f bps", devBps);
                }
                yield String.format("稳定币专属特征: 相对1.0000锚定偏离=%+.2f bps%s", pegBps, meanPart);
            }
            case MEME -> {
                if (candles == null || candles.isEmpty()) yield "";
                MarketEvent.CandleEvent last = candles.get(candles.size() - 1);
                double h = last.high().doubleValue(), l = last.low().doubleValue();
                double o = last.open().doubleValue(), c = last.close().doubleValue();
                double range = Math.max(1e-12, h - l);
                double upperWickPct = (h - Math.max(o, c)) / range * 100.0;
                double lowerWickPct = (Math.min(o, c) - l) / range * 100.0;
                double volRatio = recentVolumeRatio(candles);
                yield String.format("Meme/高波动专属特征: 最新1m上影占比=%.0f%% | 下影占比=%.0f%% | 量比=%.2fx",
                        upperWickPct, lowerWickPct, volRatio);
            }
            case ALT -> {
                if (candles == null || candles.isEmpty()) yield "";
                double volRatio = recentVolumeRatio(candles);
                yield String.format("山寨专属特征: 最新1m量比=%.2fx（>1.3为放量突破/放量下破信号）", volRatio);
            }
            case MAJOR -> {
                if (candles == null || candles.size() < 5) yield "";
                double volRatio = recentVolumeRatio(candles);
                yield String.format("主流专属特征: 趋势量比=%.2fx", volRatio);
            }
        };
    }

    /**
     * 规则兜底多空判定：按币种画像走各自独立的多空逻辑（不再全币种统一套用同一套公式）。
     */
    public SingleSymbolRealtimeTradingEngine.DirectionDecision decideRuleDirection(
            TradingAgentDirection preference,
            BigDecimal livePrice,
            InMemoryMarketStateStore.SymbolMarketView view
    ) {
        if (preference == TradingAgentDirection.LONG_ONLY) {
            return new SingleSymbolRealtimeTradingEngine.DirectionDecision("LONG", "[" + label + "] 方向偏好=只做多");
        }
        if (preference == TradingAgentDirection.SHORT_ONLY) {
            return new SingleSymbolRealtimeTradingEngine.DirectionDecision("SHORT", "[" + label + "] 方向偏好=只做空");
        }
        if (view == null || livePrice == null || livePrice.signum() <= 0) {
            return SingleSymbolRealtimeTradingEngine.decideDirection(preference, view);
        }
        List<MarketEvent.CandleEvent> candles = view.candles1m();
        return switch (this) {
            case STABLE -> {
                double ref = 1.0;
                if (candles != null && !candles.isEmpty()) {
                    int start = Math.max(0, candles.size() - 60);
                    double sum = 0.0;
                    for (int i = start; i < candles.size(); i++) sum += candles.get(i).close().doubleValue();
                    ref = sum / (candles.size() - start);
                }
                double diffBps = (livePrice.doubleValue() - ref) / ref * 10_000.0;
                String dir = diffBps >= 0 ? "SHORT" : "LONG";
                yield new SingleSymbolRealtimeTradingEngine.DirectionDecision(
                        dir, String.format("[稳定币均值回归] 偏离均价=%+.2f bps → %s", diffBps, dir));
            }
            case MEME -> {
                if (candles != null && candles.size() >= 10) {
                    int n = candles.size();
                    int start = Math.max(0, n - 60);
                    double hi = candles.get(start).high().doubleValue();
                    double lo = candles.get(start).low().doubleValue();
                    for (int i = start + 1; i < n; i++) {
                        hi = Math.max(hi, candles.get(i).high().doubleValue());
                        lo = Math.min(lo, candles.get(i).low().doubleValue());
                    }
                    double posPct = hi > lo ? (livePrice.doubleValue() - lo) / (hi - lo) * 100.0 : 50.0;
                    if (posPct >= 80.0) {
                        yield new SingleSymbolRealtimeTradingEngine.DirectionDecision(
                                "SHORT", String.format("[Meme过冲反转] 60m分位=%.0f%% 高位防追多 → SHORT", posPct));
                    }
                    if (posPct <= 20.0) {
                        yield new SingleSymbolRealtimeTradingEngine.DirectionDecision(
                                "LONG", String.format("[Meme过冲反转] 60m分位=%.0f%% 低位防追空 → LONG", posPct));
                    }
                }
                var base = SingleSymbolRealtimeTradingEngine.decideDirection(preference, view);
                yield new SingleSymbolRealtimeTradingEngine.DirectionDecision(base.direction(), "[Meme中位顺势] " + base.reason());
            }
            case MAJOR -> {
                if (candles != null && candles.size() >= 15) {
                    double ref15 = candles.get(candles.size() - 15).open().doubleValue();
                    double chg15 = (livePrice.doubleValue() - ref15) / Math.max(1e-12, ref15) * 100.0;
                    String dir = chg15 >= 0 ? "LONG" : "SHORT";
                    yield new SingleSymbolRealtimeTradingEngine.DirectionDecision(
                            dir, String.format("[主流趋势跟随] 15m涨跌=%+.2f%% → %s", chg15, dir));
                }
                var base = SingleSymbolRealtimeTradingEngine.decideDirection(preference, view);
                yield new SingleSymbolRealtimeTradingEngine.DirectionDecision(base.direction(), "[主流顺势] " + base.reason());
            }
            case ALT -> {
                var base = SingleSymbolRealtimeTradingEngine.decideDirection(preference, view);
                yield new SingleSymbolRealtimeTradingEngine.DirectionDecision(base.direction(), "[山寨量价盘口] " + base.reason());
            }
        };
    }

    private static double recentVolumeRatio(List<MarketEvent.CandleEvent> candles) {
        if (candles == null || candles.size() < 2) return 1.0;
        int n = candles.size();
        int start = Math.max(0, n - 15);
        double sum = 0.0;
        int cnt = 0;
        for (int i = start; i < n - 1; i++) {
            sum += candles.get(i).volume().doubleValue();
            cnt++;
        }
        double avg = cnt > 0 ? sum / cnt : 0.0;
        double latest = candles.get(n - 1).volume().doubleValue();
        return avg > 0 ? latest / avg : 1.0;
    }

    public static SymbolProfile classify(
            String symbol,
            BigDecimal livePrice,
            InMemoryMarketStateStore.SymbolMarketView view,
            BigDecimal atr14
    ) {
        String base = extractBase(symbol);
        if (STABLE_BASES.contains(base)) {
            return STABLE;
        }
        if (MEME_BASES.contains(base)) {
            return MEME;
        }
        if (MAJOR_BASES.contains(base)) {
            return MAJOR;
        }
        // 非主流币若实时波动率极高（1m ATR > 0.35% 或 60m 振幅 > 3%），动态归入高波动画像保护
        if (isHighVolatility(livePrice, view, atr14)) {
            return MEME;
        }
        return ALT;
    }

    private static boolean isHighVolatility(
            BigDecimal livePrice, InMemoryMarketStateStore.SymbolMarketView view, BigDecimal atr14
    ) {
        if (livePrice == null || livePrice.signum() <= 0) {
            return false;
        }
        if (atr14 != null && atr14.signum() > 0) {
            BigDecimal atrPct = atr14.divide(livePrice, 6, RoundingMode.HALF_UP);
            if (atrPct.compareTo(HIGH_VOL_ATR_PCT) >= 0) {
                return true;
            }
        }
        if (view != null && view.candles1m() != null && view.candles1m().size() >= 10) {
            List<MarketEvent.CandleEvent> candles = view.candles1m();
            int n = candles.size();
            int start = Math.max(0, n - 60);
            BigDecimal hi = candles.get(start).high();
            BigDecimal lo = candles.get(start).low();
            for (int i = start + 1; i < n; i++) {
                hi = hi.max(candles.get(i).high());
                lo = lo.min(candles.get(i).low());
            }
            if (lo.signum() > 0) {
                BigDecimal rangePct = hi.subtract(lo).divide(lo, 6, RoundingMode.HALF_UP);
                if (rangePct.compareTo(HIGH_VOL_RANGE_PCT) >= 0) {
                    return true;
                }
            }
        }
        return false;
    }

    static String extractBase(String symbol) {
        if (symbol == null || symbol.isBlank()) {
            return "";
        }
        String norm = symbol.trim().toUpperCase(Locale.ROOT);
        int dash = norm.indexOf('-');
        return dash > 0 ? norm.substring(0, dash) : norm;
    }
}
