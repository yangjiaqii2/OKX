package com.example.quant.agent.platform;

import com.example.quant.ai.AiAnalysisService;
import com.example.quant.ai.LlmRuntimeConfig;
import com.example.quant.ai.UserLlmProfileService;
import com.example.quant.crypto.OkxMarketService;
import com.example.quant.crypto.dto.ContractCandle;
import com.example.quant.realtime.event.MarketEvent;
import com.example.quant.realtime.state.InMemoryMarketStateStore;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * 单币实时交易 AI 决策顾问：
 * <ul>
 *   <li>读取实时 1m K 线、盘口深度、买卖成交失衡与 ATR14</li>
 *   <li>调用用户 BYOK 大模型强制给出方向（LONG 或 SHORT，禁止观望）+ 动态止盈价 + 动态止损价</li>
 *   <li>模型不可用时返回规则方向；交易所自动开仓仍需要完整的退出方案</li>
 * </ul>
 */
@Service
public class SingleSymbolAiAdvisor {
    private static final Logger log = LoggerFactory.getLogger(SingleSymbolAiAdvisor.class);
    private static final BigDecimal MIN_SL_PCT = new BigDecimal("0.0030"); // 0.30%
    private static final BigDecimal MAX_SL_PCT = new BigDecimal("0.0150"); // 1.50%
    private static final BigDecimal MIN_TP_PCT = new BigDecimal("0.0050"); // 0.50%
    private static final BigDecimal MAX_TP_PCT = new BigDecimal("0.0300"); // 3.00%
    private static final BigDecimal MIN_RR = new BigDecimal("1.30");
    private static final BigDecimal MAX_RR = new BigDecimal("2.50");
    private static final BigDecimal FALLBACK_TP_PCT = new BigDecimal("0.0080"); // 0.80%
    private static final BigDecimal FALLBACK_SL_PCT = new BigDecimal("0.0045"); // 0.45%

    public record Signal(String source, String rawDirection, AgentEntryDirection mode) {}

    public record AiTradePlan(
            String direction,
            BigDecimal tpPrice,
            BigDecimal slPrice,
            String modelName,
            String reason,
            Signal signal,
            JsonNode exitPlan
    ) {
        AiTradePlan(String direction, BigDecimal tpPrice, BigDecimal slPrice, String modelName, String reason, Signal signal) {
            this(direction, tpPrice, slPrice, modelName, reason, signal, null);
        }
    }

    private static final Duration MACRO_CACHE_TTL = Duration.ofMinutes(5);
    private static final Duration BARS5M_CACHE_TTL = Duration.ofMinutes(1);
    private static final Duration MACRO_FETCH_TIMEOUT = Duration.ofSeconds(4);

    private record CachedMacroCandles(List<ContractCandle> candles1h, Instant fetchedAt) {}

    private final UserLlmProfileService llmProfileService;
    private final AiAnalysisService aiAnalysisService;
    private final OkxMarketService okxMarketService;
    private final ConcurrentHashMap<String, CachedMacroCandles> macroCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CachedMacroCandles> bars5mCache = new ConcurrentHashMap<>();

    public SingleSymbolAiAdvisor(
            UserLlmProfileService llmProfileService,
            AiAnalysisService aiAnalysisService
    ) {
        this(llmProfileService, aiAnalysisService, null);
    }

    @Autowired
    public SingleSymbolAiAdvisor(
            @Autowired(required = false) UserLlmProfileService llmProfileService,
            @Autowired(required = false) AiAnalysisService aiAnalysisService,
            @Autowired(required = false) OkxMarketService okxMarketService
    ) {
        this.llmProfileService = llmProfileService;
        this.aiAnalysisService = aiAnalysisService;
        this.okxMarketService = okxMarketService;
    }

    public AiTradePlan analyze(
            TradingAgentEntity agent,
            String symbol,
            BigDecimal livePrice,
            InMemoryMarketStateStore.SymbolMarketView view,
            BigDecimal atr14
    ) {
        return analyze(agent, symbol, livePrice, view, atr14, null);
    }

    AiTradePlan analyze(TradingAgentEntity agent, String symbol, BigDecimal livePrice,
                        InMemoryMarketStateStore.SymbolMarketView view, BigDecimal atr14, ExitPolicy policy) {
        SymbolProfile profile = SymbolProfile.classify(symbol, livePrice, view, atr14);
        int cappedMaxLever = Math.min(Math.max(1, agent.getMaxLeverage()), profile.maxLeverageCap());
        int effectiveLeverage = SingleSymbolRealtimeTradingEngine.estimateEffectiveLeverage(
                SingleSymbolRealtimeTradingEngine.buildLeverageCandidates(cappedMaxLever, 0), policy);
        return analyze(agent, symbol, livePrice, view, atr14, policy, effectiveLeverage, profile);
    }

    AiTradePlan analyze(TradingAgentEntity agent, String symbol, BigDecimal livePrice,
                        InMemoryMarketStateStore.SymbolMarketView view, BigDecimal atr14, ExitPolicy policy,
                        Integer effectiveLeverage) {
        SymbolProfile profile = SymbolProfile.classify(symbol, livePrice, view, atr14);
        return analyze(agent, symbol, livePrice, view, atr14, policy, effectiveLeverage, profile);
    }

    private AiTradePlan analyze(TradingAgentEntity agent, String symbol, BigDecimal livePrice,
                        InMemoryMarketStateStore.SymbolMarketView view, BigDecimal atr14, ExitPolicy policy,
                        Integer effectiveLeverage, SymbolProfile profile) {
        SingleSymbolRealtimeTradingEngine.DirectionDecision ruleFallback =
                profile.decideRuleDirection(agent.getDirectionPreference(), livePrice, view);

        AgentEntryDirection mode = agent.getEntryDirection();
        if (llmProfileService == null || aiAnalysisService == null) {
            return fallbackPlan(ruleFallback.direction(), livePrice, atr14, policy, mode, "REALTIME_RULE", ruleFallback.reason());
        }

        Optional<LlmRuntimeConfig> runtimeOpt;
        try {
            runtimeOpt = llmProfileService.resolveRuntimeConfig(agent.getUserName(), agent.getLlmProfileId());
        } catch (RuntimeException unavailable) {
            return fallbackPlan(ruleFallback.direction(), livePrice, atr14, policy, mode, "RULE_FALLBACK",
                    "个人模型配置读取失败，使用行情规则 · " + ruleFallback.reason());
        }
        if (runtimeOpt.isEmpty()) {
            return fallbackPlan(ruleFallback.direction(), livePrice, atr14, policy, mode, "REALTIME_RULE",
                    "未配置个人大模型，降级实时指标: " + ruleFallback.reason());
        }

        LlmRuntimeConfig runtime = runtimeOpt.get();
        String regimeGuidance = """
                【多周期与盘面状态自适应原则（优先遵循）】
                - 重要执行约束：你输出的 direction 会【立刻按当前最新价市价成交】，系统不会帮你挂单等回调或等反抽！严禁在理由里写「等反抽到某价位再空/等回踩再多」却输出与当前短线动能相反的方向。
                - 短线即时动能约束：当 60s 买盘占比 > 65% 且最近 1m/5m 正在拉升走高时，禁止逆势立刻市价做空；当 60s 买盘占比 < 35% 且最近 1m/5m 正在急跌走低时，禁止逆势立刻市价抄底（除非已明确到达 5m/1H 强极值位且出现放量滞涨/长影线反转信号）。
                - 先看近3日大周期（1H/4H）定大势与关键支撑/阻力位，避免在3日强压力位顶部追多或在3日强支撑位底部追空；
                - 再按 5m 盘面状态自动切换打法：
                  · 震荡市（ER < 0.30 且 ADX < 22 或频繁穿越 EMA20）：切换【高抛低吸/均值回归】，区间上沿优先 SHORT、下沿优先 LONG，止盈设紧凑快进快出；
                  · 单边趋势（ER >= 0.50 或 ADX >= 28 且不穿 EMA20）：切换【顺势跟随】，严格顺 5m/1H 主趋势方向开仓，禁止逆势摸顶抄底，止盈适当放宽吃趋势；
                  · 过渡期：优先顺 5m/1m 即时量价与盘口主导方向，结合 3日大势位置共振决策。""";

        String systemPrompt = """
                你是专业加密货币永续合约短线实时交易 AI。
                规则：
                1. 综合近3日大周期（1H/4H）、5m/15m 盘面状态（ER、ADX、EMA20 偏离、RSI14、区间分位）与 1m 盘口微结构，必须给出明确交易方向 LONG 或 SHORT，绝对禁止观望/SKIP/NO_TRADE。
                2. 止盈止损必须贴合当前波动，不能差距过大：止损距离严格控制在 0.3%–1.5%，止盈距离严格控制在 0.6%–3.0%，盈亏比 1.5–2.5（系统后续会随盈利逐级上移/下移止损）。
                3. 杠杆已由系统按币种画像与强平缓冲自动预降级，无需重复提示强平风险，把 reason 集中在 3日位置/震荡或单边状态/量价与盘口依据上。
                4. 严格只输出合法 JSON：
                {"direction":"LONG"|"SHORT","tpPrice":数字,"slPrice":数字,"reason":"60字以内中文分析依据"}
                """ + "\n" + regimeGuidance + "\n币种画像策略（" + profile.label() + "）：" + profile.promptGuidance();

        List<ContractCandle> macro1h = loadMacro1hCandles(symbol);
        List<ContractCandle> rest5m = load5mCandles(symbol);
        List<double[]> merged5m = merge5mBars(rest5m, view == null ? null : view.candles1m());
        ShortTermRegime shortTermRegime = detectShortTermRegime(merged5m);
        String regimeExitHint = buildRegimeExitGuidance(shortTermRegime, profile);
        String userPrompt = buildMarketDigest(agent, symbol, livePrice, view, atr14, effectiveLeverage, profile, macro1h, merged5m);
        if (policy != null) {
            systemPrompt = """
                    根据当前合约多周期行情（近3日1H/4H大势、5m震荡/单边状态、15m趋势指标、1m盘口）分析短线方向和退出方案。只输出 JSON，direction 为 LONG 或 SHORT，reason 为简短中文依据（聚焦3日位置、震荡/单边状态、量价与盘口，杠杆已由系统按币种画像与强平缓冲自动预降级，无需重复提示强平风险）。
                    同一 JSON 的 exitPlan 对象必须补全以下未手填参数，所有数值用十进制数，最多 12 位小数。
                    rPct 是初始止损距离百分比，范围 0.3 至 1.5；tp1R、tp2R、tp3R 是递增的三个止盈风险倍数，生成值不得超过 10。
                    【本轮盘面状态专属止盈止损参数建议（请优先按此区间生成）】：""" + regimeExitHint + """
                    tp1Pct、tp2Pct 是各档平初始仓位的百分比（TP1/TP2 默认挂 POST_ONLY 限价 Maker 单降手续费），两者都为正且合计小于 100。TP3 平掉余仓。
                    stage1LockR、stage2LockR 是触及 TP1、TP2 后锁住的风险倍数，不得为负，第二档不少于第一档，各自小于所触及的目标。
                    TP1 后还要满足整笔净保本。多空共用正的距离和倍数。保留用户手填值，根据本轮行情生成其余数值。
                    """ + "\n" + regimeGuidance + "\n币种画像策略（" + profile.label() + "）：" + profile.promptGuidance();
            var manual = ExitPolicyResolver.overrides(agent);
            userPrompt += "\n手填参数：" + manual + "。待生成："
                    + ExitPolicyResolver.STRATEGY_FIELDS.stream().filter(field -> !manual.containsKey(field)).toList()
                    + "。本轮三倍往返成本底线为 " + policy.minimumRiskFraction().movePointRight(2).stripTrailingZeros().toPlainString()
                    + "%。止损经成本底线和交易所价格步长调整后，构成本轮实际 1R。";
        }
        String customPrompt = agent.getSystemPrompt();
        if (customPrompt != null && !customPrompt.isBlank()) {
            systemPrompt += "\n用户专属策略补充（在不违反上述 JSON 格式与风控边界的前提下优先遵循）：" + customPrompt.trim();
        }
        try {
            JsonNode json = aiAnalysisService.completeJson(runtime, systemPrompt, userPrompt);
            String rawDir = json.path("direction").asText("").trim().toUpperCase(java.util.Locale.ROOT);
            boolean explicitDirection = "LONG".equals(rawDir) || "SHORT".equals(rawDir);
            if (!explicitDirection) {
                return fallbackPlan(ruleFallback.direction(), livePrice, atr14, policy, mode, "RULE_FALLBACK",
                        "AI 未给出有效方向，使用行情规则 · " + ruleFallback.reason());
            }
            String direction = rawDir;
            Signal signal = new Signal("AI", rawDir, mode);
            BigDecimal aiTp = parsePositive(json.path("tpPrice"));
            BigDecimal aiSl = parsePositive(json.path("slPrice"));
            String reason = json.path("reason").asText("").trim();
            if (reason.isEmpty()) {
                reason = "AI 实时分析判定 " + direction;
            }
            BigDecimal validSl = validateSl(direction, livePrice, aiSl, atr14, policy);
            BigDecimal validTp = validateTp(direction, livePrice, aiTp, validSl, atr14);
            if (mode == AgentEntryDirection.REVERSE) {
                direction = "LONG".equals(rawDir) ? "SHORT" : "LONG";
                validSl = livePrice.add(livePrice.subtract(validSl));
                validTp = livePrice.add(livePrice.subtract(validTp));
                reason = "[" + profile.label() + " · 反向开仓: AI=" + rawDir + "→实际=" + direction + "] " + reason;
            } else {
                reason = "[" + profile.label() + "] " + reason;
            }
            if (!allowsDirection(agent.getDirectionPreference(), direction)) {
                String conflict = "AI=" + rawDir + " · " + mode + " → " + direction
                        + "，与 Agent 方向限制 " + agent.getDirectionPreference() + " 冲突";
                return new AiTradePlan(null, null, null, runtime.modelName(), conflict, signal);
            }
            return new AiTradePlan(direction, validTp, validSl, runtime.modelName(), reason, signal, json.path("exitPlan"));
        } catch (Exception ex) {
            log.warn("SingleSymbolAiAdvisor fallback agentId={} symbol={} error={}", agent.getId(), symbol, ex.getClass().getSimpleName());
            return fallbackPlan(ruleFallback.direction(), livePrice, atr14, policy, mode, "RULE_FALLBACK",
                    "模型调用失败，使用行情规则 · " + ruleFallback.reason());
        }
    }

    private List<ContractCandle> loadMacro1hCandles(String symbol) {
        if (okxMarketService == null || symbol == null || symbol.isBlank()) {
            return List.of();
        }
        Instant now = Instant.now();
        CachedMacroCandles cached = macroCache.get(symbol);
        if (cached != null && Duration.between(cached.fetchedAt(), now).compareTo(MACRO_CACHE_TTL) < 0) {
            return cached.candles1h();
        }
        try {
            List<ContractCandle> fetched = okxMarketService.candles(symbol, "1H", 75, MACRO_FETCH_TIMEOUT);
            if (fetched != null && !fetched.isEmpty()) {
                macroCache.put(symbol, new CachedMacroCandles(fetched, now));
                return fetched;
            }
        } catch (Exception ex) {
            log.debug("Failed to load 3-day 1H macro candles for {}: {}", symbol, ex.getMessage());
        }
        return cached != null ? cached.candles1h() : List.of();
    }

    private List<ContractCandle> load5mCandles(String symbol) {
        if (okxMarketService == null || symbol == null || symbol.isBlank()) {
            return List.of();
        }
        Instant now = Instant.now();
        CachedMacroCandles cached = bars5mCache.get(symbol);
        if (cached != null && Duration.between(cached.fetchedAt(), now).compareTo(BARS5M_CACHE_TTL) < 0) {
            return cached.candles1h();
        }
        try {
            List<ContractCandle> fetched = okxMarketService.candles(symbol, "5m", 60, MACRO_FETCH_TIMEOUT);
            if (fetched != null && !fetched.isEmpty()) {
                bars5mCache.put(symbol, new CachedMacroCandles(fetched, now));
                return fetched;
            }
        } catch (Exception ex) {
            log.debug("Failed to load 5m candles for {}: {}", symbol, ex.getMessage());
        }
        return cached != null ? cached.candles1h() : List.of();
    }

    static List<double[]> merge5mBars(List<ContractCandle> rest5m, List<MarketEvent.CandleEvent> candles1m) {
        java.util.TreeMap<Long, double[]> byBucket = new java.util.TreeMap<>();
        long lastRestBucket = Long.MIN_VALUE;
        if (rest5m != null) {
            for (ContractCandle c : rest5m) {
                if (c.timestamp() == null) continue;
                long bucket = c.timestamp().getEpochSecond() / 300L;
                byBucket.put(bucket, new double[]{
                        c.open().doubleValue(), c.high().doubleValue(),
                        c.low().doubleValue(), c.close().doubleValue(), c.volume().doubleValue()
                });
                if (bucket > lastRestBucket) lastRestBucket = bucket;
            }
        }
        if (candles1m != null && !candles1m.isEmpty()) {
            java.util.TreeMap<Long, double[]> liveBuckets = new java.util.TreeMap<>();
            for (MarketEvent.CandleEvent c : candles1m) {
                if (c.openTime() == null) continue;
                long bucket = c.openTime().getEpochSecond() / 300L;
                if (bucket <= lastRestBucket) continue;
                double o = c.open().doubleValue(), h = c.high().doubleValue(),
                        l = c.low().doubleValue(), cl = c.close().doubleValue(), v = c.volume().doubleValue();
                double[] cur = liveBuckets.get(bucket);
                if (cur == null) {
                    liveBuckets.put(bucket, new double[]{o, h, l, cl, v});
                } else {
                    cur[1] = Math.max(cur[1], h);
                    cur[2] = Math.min(cur[2], l);
                    cur[3] = cl;
                    cur[4] += v;
                }
            }
            byBucket.putAll(liveBuckets);
        }
        List<double[]> all = new ArrayList<>(byBucket.values());
        return all.size() > 60 ? new ArrayList<>(all.subList(all.size() - 60, all.size())) : all;
    }

    static String buildMarketDigest(
            TradingAgentEntity agent,
            String symbol,
            BigDecimal livePrice,
            InMemoryMarketStateStore.SymbolMarketView view,
            BigDecimal atr14,
            Integer effectiveLeverage,
            SymbolProfile profile,
            List<ContractCandle> macro1h,
            List<double[]> bars5m
    ) {
        int displayLever = (effectiveLeverage != null && effectiveLeverage > 0)
                ? effectiveLeverage : agent.getMaxLeverage();
        StringBuilder sb = new StringBuilder();
        sb.append("合约=").append(symbol)
                .append(" | 币种画像=").append(profile.label())
                .append(" | 最新价=").append(livePrice.toPlainString())
                .append(" | 实际生效杠杆=").append(displayLever).append("x");
        if (atr14 != null && atr14.signum() > 0) {
            BigDecimal atrPct = atr14.divide(livePrice, 6, RoundingMode.HALF_UP).multiply(BigDecimal.valueOf(100));
            sb.append(" | ATR14(1m)=").append(fmtPrice(atr14))
                    .append("(").append(atrPct.setScale(3, RoundingMode.HALF_UP)).append("%)");
        }
        if (view != null) {
            if (view.spreadBps() != null) {
                sb.append(" | 点差bps=").append(view.spreadBps().setScale(2, RoundingMode.HALF_UP));
            }
            if (view.tradeBuyImbalance() != null) {
                sb.append(" | 60s买盘占比=").append(
                        view.tradeBuyImbalance().multiply(BigDecimal.valueOf(100)).setScale(1, RoundingMode.HALF_UP)).append("%");
            }
            if (view.top5BidDepthUsdt() != null && view.top5AskDepthUsdt() != null) {
                sb.append(" | 买5深度=").append(view.top5BidDepthUsdt().setScale(0, RoundingMode.HALF_UP))
                        .append(" / 卖5深度=").append(view.top5AskDepthUsdt().setScale(0, RoundingMode.HALF_UP));
            }
        }
        appendMacro3dContext(sb, livePrice, macro1h);
        if (view != null) {
            List<MarketEvent.CandleEvent> candles = view.candles1m();
            String profileFeatures = profile.buildProfileFeatures(livePrice, view);
            if (!profileFeatures.isBlank()) {
                sb.append("\n").append(profileFeatures);
            }
            if ((candles != null && !candles.isEmpty()) || (bars5m != null && !bars5m.isEmpty())) {
                appendMultiTimeframeContext(sb, livePrice, candles == null ? List.of() : candles, bars5m == null ? List.of() : bars5m);
                if (candles != null && !candles.isEmpty()) {
                    int start = Math.max(0, candles.size() - 10);
                    sb.append("\n最近10根1m K线(O/H/L/C/V):\n");
                    for (int i = start; i < candles.size(); i++) {
                        MarketEvent.CandleEvent c = candles.get(i);
                        sb.append(String.format("%s/%s/%s/%s/%s\n",
                                c.open().stripTrailingZeros().toPlainString(),
                                c.high().stripTrailingZeros().toPlainString(),
                                c.low().stripTrailingZeros().toPlainString(),
                                c.close().stripTrailingZeros().toPlainString(),
                                c.volume().stripTrailingZeros().toPlainString()));
                    }
                }
            }
        }
        return sb.toString();
    }

    static void appendMacro3dContext(StringBuilder sb, BigDecimal livePrice, List<ContractCandle> candles1h) {
        if (candles1h == null || candles1h.size() < 6 || livePrice == null || livePrice.signum() <= 0) {
            return;
        }
        int total = candles1h.size();
        int lookback = Math.min(72, total);
        List<ContractCandle> window3d = candles1h.subList(total - lookback, total);
        BigDecimal firstOpen = window3d.get(0).open();
        BigDecimal hi3d = window3d.get(0).high();
        BigDecimal lo3d = window3d.get(0).low();
        List<double[]> bars1h = new ArrayList<>(lookback);
        for (ContractCandle c : window3d) {
            if (c.high().compareTo(hi3d) > 0) hi3d = c.high();
            if (c.low().compareTo(lo3d) < 0) lo3d = c.low();
            bars1h.add(new double[]{
                    c.open().doubleValue(), c.high().doubleValue(),
                    c.low().doubleValue(), c.close().doubleValue(), c.volume().doubleValue()
            });
        }
        StringBuilder macro = new StringBuilder();
        double chg3d = firstOpen.signum() > 0
                ? livePrice.subtract(firstOpen).divide(firstOpen, 6, RoundingMode.HALF_UP).doubleValue() * 100.0 : 0.0;
        macro.append(String.format("近%dh涨跌=%+.2f%%", lookback, chg3d));
        if (lookback >= 24) {
            BigDecimal open24 = window3d.get(lookback - 24).open();
            if (open24.signum() > 0) {
                double chg24 = livePrice.subtract(open24).divide(open24, 6, RoundingMode.HALF_UP).doubleValue() * 100.0;
                macro.append(String.format(" | 24h涨跌=%+.2f%%", chg24));
            }
        }
        if (hi3d.compareTo(lo3d) > 0) {
            double pos3d = livePrice.subtract(lo3d).divide(hi3d.subtract(lo3d), 4, RoundingMode.HALF_UP).doubleValue() * 100.0;
            double amp3d = hi3d.subtract(lo3d).divide(lo3d, 6, RoundingMode.HALF_UP).doubleValue() * 100.0;
            macro.append(String.format(" | 3日区间=[%s,%s](振幅%.2f%%) 分位=%.0f%%",
                    fmtPrice(lo3d), fmtPrice(hi3d), amp3d, pos3d));
        }
        double ema20 = computeEma(bars1h, Math.min(20, bars1h.size()));
        if (ema20 > 0) {
            double dev1h = (livePrice.doubleValue() - ema20) / ema20 * 100.0;
            macro.append(String.format(" | 1H EMA20偏离=%+.2f%%", dev1h));
        }
        double er1h = computeEfficiencyRatio(bars1h, Math.min(24, bars1h.size()));
        double adx1h = computeAdx(bars1h, 14);
        String macroRegime;
        if ((er1h >= 0.42 || adx1h >= 28.0) && Math.abs(chg3d) >= 1.5) {
            macroRegime = chg3d > 0 ? "3日单边偏多" : "3日单边偏空";
        } else if (er1h < 0.30 && (adx1h < 0 || adx1h < 22.0)) {
            macroRegime = "3日大箱体震荡";
        } else {
            macroRegime = chg3d >= 0 ? "3日震荡偏多" : "3日震荡偏空";
        }
        macro.append(String.format(" | 1H趋势状态=%s(ER=%.2f%s)",
                macroRegime, er1h, adx1h >= 0 ? String.format(", ADX=%.1f", adx1h) : ""));
        sb.append("\n近3日大周期背景(1H): ").append(macro);

        List<double[]> bars4h = aggregate4h(window3d);
        if (bars4h.size() >= 3) {
            int start4 = Math.max(0, bars4h.size() - 12);
            sb.append("\n最近").append(bars4h.size() - start4).append("根4H K线(O/H/L/C/V):\n");
            for (int i = start4; i < bars4h.size(); i++) {
                double[] b = bars4h.get(i);
                sb.append(String.format("%s/%s/%s/%s/%s\n",
                        fmtPrice(BigDecimal.valueOf(b[0])),
                        fmtPrice(BigDecimal.valueOf(b[1])),
                        fmtPrice(BigDecimal.valueOf(b[2])),
                        fmtPrice(BigDecimal.valueOf(b[3])),
                        BigDecimal.valueOf(b[4]).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()));
            }
        }
    }

    private static List<double[]> aggregate4h(List<ContractCandle> candles1h) {
        List<double[]> out = new ArrayList<>();
        long curBucket = Long.MIN_VALUE;
        double[] cur = null;
        for (ContractCandle c : candles1h) {
            if (c.timestamp() == null) continue;
            long bucket = c.timestamp().getEpochSecond() / 14400L;
            double o = c.open().doubleValue();
            double h = c.high().doubleValue();
            double l = c.low().doubleValue();
            double cl = c.close().doubleValue();
            double v = c.volume().doubleValue();
            if (bucket != curBucket || cur == null) {
                cur = new double[]{o, h, l, cl, v};
                out.add(cur);
                curBucket = bucket;
            } else {
                cur[1] = Math.max(cur[1], h);
                cur[2] = Math.min(cur[2], l);
                cur[3] = cl;
                cur[4] += v;
            }
        }
        return out;
    }

    static void appendMultiTimeframeContext(
            StringBuilder sb, BigDecimal livePrice, List<MarketEvent.CandleEvent> candles1m, List<double[]> bars5m
    ) {
        int n = candles1m.size();
        // 15m / 60m 涨跌幅与区间分位（重启初期 1m 不足时自动用回补的 5m K 线兜底）
        StringBuilder ctx = new StringBuilder();
        if (n >= 15) {
            BigDecimal ref15 = candles1m.get(n - 15).open();
            if (ref15 != null && ref15.signum() > 0) {
                double chg15 = livePrice.subtract(ref15).divide(ref15, 6, RoundingMode.HALF_UP).doubleValue() * 100.0;
                ctx.append(String.format("15m涨跌=%+.2f%%", chg15));
            }
        } else if (bars5m.size() >= 3) {
            double ref15 = bars5m.get(bars5m.size() - 3)[0];
            if (ref15 > 0) {
                double chg15 = (livePrice.doubleValue() - ref15) / ref15 * 100.0;
                ctx.append(String.format("15m涨跌=%+.2f%%", chg15));
            }
        }
        if (n >= 30) {
            int window = Math.min(60, n);
            BigDecimal hi = candles1m.get(n - window).high();
            BigDecimal lo = candles1m.get(n - window).low();
            for (int i = n - window; i < n; i++) {
                hi = hi.max(candles1m.get(i).high());
                lo = lo.min(candles1m.get(i).low());
            }
            if (hi.compareTo(lo) > 0) {
                double posPct = livePrice.subtract(lo).divide(hi.subtract(lo), 4, RoundingMode.HALF_UP).doubleValue() * 100.0;
                if (!ctx.isEmpty()) ctx.append(" | ");
                ctx.append(String.format("近%dm区间=[%s,%s] 分位=%.0f%%",
                        window, fmtPrice(lo), fmtPrice(hi), posPct));
            }
        } else if (bars5m.size() >= 6) {
            int w5 = Math.min(12, bars5m.size());
            int start5 = bars5m.size() - w5;
            double hi = bars5m.get(start5)[1], lo = bars5m.get(start5)[2];
            for (int i = start5; i < bars5m.size(); i++) {
                hi = Math.max(hi, bars5m.get(i)[1]);
                lo = Math.min(lo, bars5m.get(i)[2]);
            }
            if (hi > lo) {
                double posPct = (livePrice.doubleValue() - lo) / (hi - lo) * 100.0;
                if (!ctx.isEmpty()) ctx.append(" | ");
                ctx.append(String.format("近%dm区间=[%s,%s] 分位=%.0f%%",
                        w5 * 5, fmtPrice(BigDecimal.valueOf(lo)), fmtPrice(BigDecimal.valueOf(hi)), posPct));
            }
        }

        // 5m K 线（REST 历史回补 + 实时 1m 合并，重启后立即可用）
        String regimeLine = null;
        if (bars5m.size() >= 6) {
            int emaPeriod = Math.min(20, bars5m.size());
            double ema20 = computeEma(bars5m, emaPeriod);
            if (ema20 > 0) {
                double dev = (livePrice.doubleValue() - ema20) / ema20 * 100.0;
                if (!ctx.isEmpty()) ctx.append(" | ");
                ctx.append(String.format("5m EMA20偏离=%+.2f%%", dev));
            }
            double rsi = computeRsi14(bars5m);
            if (rsi >= 0) {
                if (!ctx.isEmpty()) ctx.append(" | ");
                ctx.append(String.format("5m RSI14=%.1f", rsi));
            }
            double er5m = computeEfficiencyRatio(bars5m, Math.min(12, bars5m.size()));
            double adx5m = computeAdx(bars5m, 14);
            int crosses = countEmaCrosses(bars5m, emaPeriod, Math.min(12, bars5m.size()));
            regimeLine = classifyShortTermRegime(er5m, adx5m, crosses);
        } else if (n >= 15) {
            List<double[]> bars1m = new ArrayList<>(n);
            for (MarketEvent.CandleEvent c : candles1m) {
                bars1m.add(new double[]{c.open().doubleValue(), c.high().doubleValue(), c.low().doubleValue(), c.close().doubleValue(), c.volume().doubleValue()});
            }
            double rsi = computeRsi14(bars1m);
            if (rsi >= 0) {
                if (!ctx.isEmpty()) ctx.append(" | ");
                ctx.append(String.format("1m RSI14=%.1f", rsi));
            }
        }
        if (!ctx.isEmpty()) {
            sb.append("\n多周期趋势上下文: ").append(ctx);
        }
        if (regimeLine != null) {
            sb.append("\n盘面状态判定(5m): ").append(regimeLine);
        }
        if (bars5m.size() >= 3) {
            int start5 = Math.max(0, bars5m.size() - 12);
            sb.append("\n最近").append(bars5m.size() - start5).append("根5m K线(O/H/L/C/V):\n");
            for (int i = start5; i < bars5m.size(); i++) {
                double[] b = bars5m.get(i);
                sb.append(String.format("%s/%s/%s/%s/%s\n",
                        fmtPrice(BigDecimal.valueOf(b[0])),
                        fmtPrice(BigDecimal.valueOf(b[1])),
                        fmtPrice(BigDecimal.valueOf(b[2])),
                        fmtPrice(BigDecimal.valueOf(b[3])),
                        BigDecimal.valueOf(b[4]).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()));
            }
        }
    }

    private static List<double[]> aggregate5m(List<MarketEvent.CandleEvent> candles1m) {
        List<double[]> out = new java.util.ArrayList<>();
        long curBucket = Long.MIN_VALUE;
        double[] cur = null;
        for (MarketEvent.CandleEvent c : candles1m) {
            if (c.openTime() == null) continue;
            long bucket = c.openTime().getEpochSecond() / 300L;
            double o = c.open().doubleValue();
            double h = c.high().doubleValue();
            double l = c.low().doubleValue();
            double cl = c.close().doubleValue();
            double v = c.volume().doubleValue();
            if (bucket != curBucket || cur == null) {
                cur = new double[]{o, h, l, cl, v};
                out.add(cur);
                curBucket = bucket;
            } else {
                cur[1] = Math.max(cur[1], h);
                cur[2] = Math.min(cur[2], l);
                cur[3] = cl;
                cur[4] += v;
            }
        }
        return out;
    }

    private static double computeEma(List<double[]> bars, int period) {
        if (bars.isEmpty() || period <= 0) return -1;
        double k = 2.0 / (period + 1.0);
        double ema = bars.get(0)[3];
        for (int i = 1; i < bars.size(); i++) {
            ema = bars.get(i)[3] * k + ema * (1.0 - k);
        }
        return ema;
    }

    static double computeEfficiencyRatio(List<double[]> bars, int window) {
        if (bars == null || bars.size() < 4 || window < 4) return 0.0;
        int w = Math.min(window, bars.size());
        int start = bars.size() - w;
        double net = Math.abs(bars.get(bars.size() - 1)[3] - bars.get(start)[0]);
        double path = Math.abs(bars.get(start)[3] - bars.get(start)[0]);
        for (int i = start + 1; i < bars.size(); i++) {
            path += Math.abs(bars.get(i)[3] - bars.get(i - 1)[3]);
        }
        if (path <= 1e-18) return 0.0;
        return Math.min(1.0, net / path);
    }

    static double computeAdx(List<double[]> bars, int period) {
        if (bars == null || bars.size() < 8) return -1.0;
        int n = bars.size();
        int p = Math.min(period, Math.max(5, (n - 2) / 2));
        if (n < p + 2) return -1.0;
        double smoothTr = 0.0, smoothPlusDm = 0.0, smoothMinusDm = 0.0;
        for (int i = 1; i <= p; i++) {
            double h = bars.get(i)[1], l = bars.get(i)[2];
            double prevH = bars.get(i - 1)[1], prevL = bars.get(i - 1)[2], prevC = bars.get(i - 1)[3];
            double upMove = h - prevH;
            double downMove = prevL - l;
            smoothPlusDm += (upMove > downMove && upMove > 0) ? upMove : 0.0;
            smoothMinusDm += (downMove > upMove && downMove > 0) ? downMove : 0.0;
            smoothTr += Math.max(h - l, Math.max(Math.abs(h - prevC), Math.abs(l - prevC)));
        }
        List<Double> dxValues = new ArrayList<>();
        double dx0 = calcDx(smoothTr, smoothPlusDm, smoothMinusDm);
        if (dx0 >= 0) dxValues.add(dx0);
        for (int i = p + 1; i < n; i++) {
            double h = bars.get(i)[1], l = bars.get(i)[2];
            double prevH = bars.get(i - 1)[1], prevL = bars.get(i - 1)[2], prevC = bars.get(i - 1)[3];
            double upMove = h - prevH;
            double downMove = prevL - l;
            double plusDm = (upMove > downMove && upMove > 0) ? upMove : 0.0;
            double minusDm = (downMove > upMove && downMove > 0) ? downMove : 0.0;
            double tr = Math.max(h - l, Math.max(Math.abs(h - prevC), Math.abs(l - prevC)));
            smoothTr = smoothTr - (smoothTr / p) + tr;
            smoothPlusDm = smoothPlusDm - (smoothPlusDm / p) + plusDm;
            smoothMinusDm = smoothMinusDm - (smoothMinusDm / p) + minusDm;
            double dx = calcDx(smoothTr, smoothPlusDm, smoothMinusDm);
            if (dx >= 0) dxValues.add(dx);
        }
        if (dxValues.isEmpty()) return -1.0;
        int initCount = Math.min(p, dxValues.size());
        double adx = 0.0;
        for (int i = 0; i < initCount; i++) adx += dxValues.get(i);
        adx /= initCount;
        for (int i = initCount; i < dxValues.size(); i++) {
            adx = ((adx * (p - 1)) + dxValues.get(i)) / p;
        }
        return adx;
    }

    private static double calcDx(double tr, double plusDm, double minusDm) {
        if (tr <= 1e-18) return -1.0;
        double plusDi = 100.0 * plusDm / tr;
        double minusDi = 100.0 * minusDm / tr;
        double sum = plusDi + minusDi;
        return sum <= 1e-18 ? 0.0 : 100.0 * Math.abs(plusDi - minusDi) / sum;
    }

    static int countEmaCrosses(List<double[]> bars, int period, int lookback) {
        if (bars == null || bars.size() < 4 || period <= 0) return 0;
        double k = 2.0 / (period + 1.0);
        double ema = bars.get(0)[3];
        int start = Math.max(1, bars.size() - lookback);
        int crosses = 0;
        int prevSign = 0;
        for (int i = 1; i < bars.size(); i++) {
            ema = bars.get(i)[3] * k + ema * (1.0 - k);
            if (i >= start) {
                double diff = bars.get(i)[3] - ema;
                int sign = diff > 0 ? 1 : (diff < 0 ? -1 : 0);
                if (sign != 0) {
                    if (prevSign != 0 && sign != prevSign) {
                        crosses++;
                    }
                    prevSign = sign;
                }
            }
        }
        return crosses;
    }

    enum ShortTermRegime {
        RANGING, TRENDING, TRANSITION
    }

    static ShortTermRegime detectShortTermRegime(List<double[]> bars5m) {
        if (bars5m == null || bars5m.size() < 6) {
            return ShortTermRegime.TRANSITION;
        }
        int emaPeriod = Math.min(20, bars5m.size());
        double er = computeEfficiencyRatio(bars5m, Math.min(12, bars5m.size()));
        double adx = computeAdx(bars5m, 14);
        int crosses = countEmaCrosses(bars5m, emaPeriod, Math.min(12, bars5m.size()));
        if (er >= 0.50 || (adx >= 28.0 && crosses <= 1)) {
            return ShortTermRegime.TRENDING;
        }
        if (er < 0.30 && ((adx >= 0 && adx < 22.0) || crosses >= 3)) {
            return ShortTermRegime.RANGING;
        }
        return ShortTermRegime.TRANSITION;
    }

    static String buildRegimeExitGuidance(ShortTermRegime regime, SymbolProfile profile) {
        return switch (regime) {
            case RANGING -> switch (profile) {
                case STABLE -> "【震荡市·稳定币】rPct≈0.30%–0.45%，tp1R≈0.80 / tp2R≈1.25 / tp3R≈1.70，tp1Pct≈55% / tp2Pct≈30%，stage1LockR≈0.20 / stage2LockR≈0.80（快进快出）。";
                case MAJOR -> "【震荡市·主流币】止损守底线防插针 rPct≈0.45%–0.65%（不得低于成本底线），止盈收紧早落袋 tp1R≈0.85 / tp2R≈1.40 / tp3R≈1.90，tp1Pct≈55% / tp2Pct≈30%，stage1LockR≈0.25 / stage2LockR≈0.85。";
                case ALT, MEME -> "【震荡市·山寨/Meme】止损防毛刺插针 rPct≈0.65%–0.95%，止盈收紧早落袋 tp1R≈0.80 / tp2R≈1.30 / tp3R≈1.80，tp1Pct≈60% / tp2Pct≈25%，stage1LockR≈0.25 / stage2LockR≈0.80。";
            };
            case TRENDING -> switch (profile) {
                case STABLE -> "【单边市·稳定币】rPct≈" + profile.suggestedRiskRange() + "，" + profile.tpGuidance() + "。";
                case MAJOR -> "【大单边·主流币】rPct≈0.60%–1.00%，放宽止盈吃趋势 tp1R≈1.00 / tp2R≈2.00 / tp3R≈3.20，tp1Pct≈35% / tp2Pct≈35%（留 65% 吃主升/主跌浪），stage1LockR≈0.25 / stage2LockR≈1.00。";
                case ALT, MEME -> "【大单边·山寨/Meme】rPct≈0.80%–1.30%，tp1R≈0.95 / tp2R≈1.80 / tp3R≈2.80，tp1Pct≈45% / tp2Pct≈30%，stage1LockR≈0.25 / stage2LockR≈0.95。";
            };
            case TRANSITION -> "【过渡期·" + profile.label() + "】rPct 建议区间 " + profile.suggestedRiskRange() + "；" + profile.tpGuidance() + "。";
        };
    }

    static String classifyShortTermRegime(double er, double adx, int emaCrosses) {
        String adxPart = adx >= 0 ? String.format(", ADX=%.1f", adx) : "";
        if (er >= 0.50 || (adx >= 28.0 && emaCrosses <= 1)) {
            return String.format("单边趋势 (ER=%.2f%s, EMA20穿越=%d次) → 切换【顺势跟随】模式", er, adxPart, emaCrosses);
        }
        if (er < 0.30 && ((adx >= 0 && adx < 22.0) || emaCrosses >= 3)) {
            return String.format("震荡市 (ER=%.2f%s, EMA20穿越=%d次) → 切换【高抛低吸/均值回归】模式", er, adxPart, emaCrosses);
        }
        return String.format("过渡整理 (ER=%.2f%s, EMA20穿越=%d次) → 结合3日大势与盘口共振决策", er, adxPart, emaCrosses);
    }

    private static double computeRsi14(List<double[]> bars) {
        int n = bars.size();
        if (n < 7) return -1;
        int period = Math.min(14, n - 1);
        double gain = 0.0, loss = 0.0;
        for (int i = n - period; i < n; i++) {
            double diff = bars.get(i)[3] - bars.get(i - 1)[3];
            if (diff > 0) gain += diff;
            else loss -= diff;
        }
        if (gain == 0.0 && loss == 0.0) return 50.0;
        if (loss == 0.0) return 100.0;
        double rs = (gain / period) / (loss / period);
        return 100.0 - (100.0 / (1.0 + rs));
    }

    private static boolean allowsDirection(TradingAgentDirection preference, String direction) {
        return switch (preference) {
            case LONG_ONLY -> "LONG".equals(direction);
            case SHORT_ONLY -> "SHORT".equals(direction);
            case BOTH -> true;
        };
    }

    private static BigDecimal validateTp(
            String direction, BigDecimal entry, BigDecimal candidate, BigDecimal validSl, BigDecimal atr14
    ) {
        boolean isLong = "LONG".equals(direction);
        BigDecimal slDist = validSl != null ? entry.subtract(validSl).abs() : entry.multiply(FALLBACK_SL_PCT);
        BigDecimal minTpDist = entry.multiply(MIN_TP_PCT).max(slDist.multiply(MIN_RR));
        BigDecimal maxTpDist = entry.multiply(MAX_TP_PCT).min(slDist.multiply(MAX_RR));
        if (maxTpDist.compareTo(minTpDist) < 0) {
            maxTpDist = minTpDist;
        }
        BigDecimal chosenDist;
        if (candidate != null && candidate.signum() > 0) {
            BigDecimal rawDist = isLong ? candidate.subtract(entry) : entry.subtract(candidate);
            if (rawDist.signum() > 0) {
                chosenDist = rawDist.max(minTpDist).min(maxTpDist);
            } else {
                chosenDist = slDist.multiply(new BigDecimal("1.8")).max(minTpDist).min(maxTpDist);
            }
        } else {
            BigDecimal atrDist = (atr14 != null && atr14.signum() > 0)
                    ? atr14.multiply(new BigDecimal("2.0")) : entry.multiply(FALLBACK_TP_PCT);
            chosenDist = atrDist.max(minTpDist).min(maxTpDist);
        }
        return isLong ? entry.add(chosenDist) : entry.subtract(chosenDist);
    }

    private static BigDecimal validateSl(String direction, BigDecimal entry, BigDecimal candidate,
                                         BigDecimal atr14, ExitPolicy policy) {
        boolean isLong = "LONG".equals(direction);
        BigDecimal distance = candidate == null ? null
                : (isLong ? entry.subtract(candidate) : candidate.subtract(entry));
        BigDecimal chosen;
        if (distance != null && distance.signum() > 0) {
            chosen = distance;
        } else if ((policy != null || candidate == null) && atr14 != null && atr14.signum() > 0) {
            chosen = atr14.multiply(new BigDecimal("1.2"));
        } else {
            BigDecimal fallback = entry.multiply(policy == null ? FALLBACK_SL_PCT : policy.riskFraction());
            return isLong ? entry.subtract(fallback) : entry.add(fallback);
        }
        chosen = chosen.max(entry.multiply(MIN_SL_PCT)).min(entry.multiply(MAX_SL_PCT));
        return isLong ? entry.subtract(chosen) : entry.add(chosen);
    }

    private static AiTradePlan fallbackPlan(String direction, BigDecimal entry, BigDecimal atr14, ExitPolicy policy, AgentEntryDirection mode, String model, String reason) {
        BigDecimal sl = validateSl(direction, entry, null, atr14, policy);
        BigDecimal tp = validateTp(direction, entry, null, sl, atr14);
        return new AiTradePlan(direction, tp, sl, model, reason, new Signal("RULE", null, mode));
    }

    static String fmtPrice(BigDecimal v) {
        if (v == null || v.signum() == 0) return "0";
        BigDecimal abs = v.abs();
        if (abs.compareTo(BigDecimal.ONE) >= 0) {
            return v.setScale(4, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
        }
        if (abs.compareTo(new BigDecimal("0.01")) >= 0) {
            return v.setScale(6, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
        }
        return v.round(new java.math.MathContext(5, RoundingMode.HALF_UP)).stripTrailingZeros().toPlainString();
    }

    private static BigDecimal parsePositive(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) return null;
        try {
            BigDecimal v = node.isNumber() ? node.decimalValue() : new BigDecimal(node.asText("").trim());
            return v.signum() > 0 ? v : null;
        } catch (Exception ex) {
            return null;
        }
    }
}
