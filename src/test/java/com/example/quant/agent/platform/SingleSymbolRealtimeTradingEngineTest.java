package com.example.quant.agent.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.example.quant.account.PositionSnapshotService;
import com.example.quant.config.SingleSymbolProperties;
import com.example.quant.crypto.OkxRestClient;
import com.example.quant.crypto.dto.ContractCandle;
import com.example.quant.okxtrade.OkxInstrumentRules;
import com.example.quant.okxtrade.OkxInstrumentRulesProvider;
import com.example.quant.okxtrade.OkxOrderGateway;
import com.example.quant.okxtrade.OkxPositionMode;
import com.example.quant.okxtrade.OkxPositionModeProvider;
import com.example.quant.realtime.event.MarketEvent;
import com.example.quant.realtime.state.InMemoryMarketStateStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class SingleSymbolRealtimeTradingEngineTest {

    @Test
    void fixedMarginEquityModel_profitDoesNotCompound_lossReducesNextMargin_exhaustedReturnsZero() {
        TradingAgentEntity agent = new TradingAgentEntity();
        agent.setAllocatedBudgetUsdt(new BigDecimal("50"));

        // 初始 50 刀
        assertEquals(0, new BigDecimal("50").compareTo(agent.currentEquityUsdt()));
        assertEquals(0, new BigDecimal("50").compareTo(agent.nextOrderMarginUsdt()));

        // 赚 15 刀 → 净值 65，但下次仍用 50 刀（不复利）
        agent.setCumulativeRealizedPnlUsdt(new BigDecimal("15"));
        assertEquals(0, new BigDecimal("65").compareTo(agent.currentEquityUsdt()));
        assertEquals(0, new BigDecimal("50").compareTo(agent.nextOrderMarginUsdt()));

        // 再亏 20 刀 → 累计盈亏 -5，净值 45 → 下次用 45 刀
        agent.setCumulativeRealizedPnlUsdt(new BigDecimal("-5"));
        assertEquals(0, new BigDecimal("45").compareTo(agent.currentEquityUsdt()));
        assertEquals(0, new BigDecimal("45").compareTo(agent.nextOrderMarginUsdt()));

        // 再亏 15 刀 → 累计盈亏 -20，净值 30 → 下次用 30 刀
        agent.setCumulativeRealizedPnlUsdt(new BigDecimal("-20"));
        assertEquals(0, new BigDecimal("30").compareTo(agent.currentEquityUsdt()));
        assertEquals(0, new BigDecimal("30").compareTo(agent.nextOrderMarginUsdt()));

        // 亏完 → 净值 0 → 下次 0（自动暂停）
        agent.setCumulativeRealizedPnlUsdt(new BigDecimal("-50"));
        assertEquals(0, BigDecimal.ZERO.compareTo(agent.currentEquityUsdt()));
        assertEquals(0, BigDecimal.ZERO.compareTo(agent.nextOrderMarginUsdt()));
    }

    @Test
    void decideDirection_neverReturnsSkipOrNoTrade() {
        InMemoryMarketStateStore store = new InMemoryMarketStateStore();
        Instant t0 = Instant.parse("2026-11-30T04:00:00Z");
        // 上涨动量
        store.accept(new MarketEvent.CandleEvent("BTC-USDT-SWAP", "1m", t0,
                new BigDecimal("80000"), new BigDecimal("80100"), new BigDecimal("79950"), new BigDecimal("80080"),
                new BigDecimal("10"), true, t0, t0));
        store.accept(new MarketEvent.TickEvent("BTC-USDT-SWAP",
                new BigDecimal("80120"), new BigDecimal("80119"), new BigDecimal("80121"), new BigDecimal("1000"),
                t0.plusSeconds(10), t0.plusSeconds(10)));
        assertEquals("LONG", SingleSymbolRealtimeTradingEngine.decideDirection(
                TradingAgentDirection.BOTH, store.snapshot("BTC-USDT-SWAP")).direction());

        // 空视图也必须返回明确方向
        assertEquals("LONG", SingleSymbolRealtimeTradingEngine.decideDirection(
                TradingAgentDirection.BOTH, null).direction());
        assertEquals("SHORT", SingleSymbolRealtimeTradingEngine.decideDirection(
                TradingAgentDirection.SHORT_ONLY, store.snapshot("BTC-USDT-SWAP")).direction());
        assertEquals("LONG", SingleSymbolRealtimeTradingEngine.decideDirection(
                TradingAgentDirection.LONG_ONLY, null).direction());
    }

    @Test
    void engineRespects1MinuteWarmupThenOpensWithFixedMarginAndContinuesAfterTpClose() throws Exception {
        TradingAgentRepository agentRepo = mock(TradingAgentRepository.class);
        AgentRunRepository runRepo = mock(AgentRunRepository.class);
        OkxOrderGateway gateway = mock(OkxOrderGateway.class);
        OkxInstrumentRulesProvider rulesProvider = mock(OkxInstrumentRulesProvider.class);
        OkxPositionModeProvider posModeProvider = () -> OkxPositionMode.LONG_SHORT;
        PositionSnapshotService positionSnapshotService = mock(PositionSnapshotService.class);
        OkxRestClient restClient = mock(OkxRestClient.class);
        ObjectMapper om = new ObjectMapper();

        InMemoryMarketStateStore store = new InMemoryMarketStateStore();
        Instant now = Instant.now();
        for (int i = 5; i >= 1; i--) {
            Instant t = now.minusSeconds(i * 60L);
            store.accept(new MarketEvent.CandleEvent("BTC-USDT-SWAP", "1m", t,
                    new BigDecimal("79950"), new BigDecimal("80050"), new BigDecimal("79900"),
                    new BigDecimal("80000"), new BigDecimal("100"), true, t, t));
        }
        store.accept(new MarketEvent.BookEvent("BTC-USDT-SWAP",
                List.of(new MarketEvent.BookLevel(new BigDecimal("79999"), new BigDecimal("10"))),
                List.of(new MarketEvent.BookLevel(new BigDecimal("80001"), new BigDecimal("10"))),
                1L, now, now));
        store.accept(new MarketEvent.TickEvent("BTC-USDT-SWAP",
                new BigDecimal("80000"), new BigDecimal("79999"), new BigDecimal("80001"), new BigDecimal("1000"),
                now, now));

        // BTC-USDT-SWAP: ctVal=0.01 BTC, lotSz=0.01, minSz=0.01, tickSz=0.1
        when(rulesProvider.rules("BTC-USDT-SWAP")).thenReturn(new OkxInstrumentRules(
                "BTC-USDT-SWAP", new BigDecimal("0.01"), "BTC",
                new BigDecimal("0.01"), new BigDecimal("0.01"), new BigDecimal("0.1"), 100));

        ObjectNode okResp = om.createObjectNode();
        okResp.put("code", "0");
        okResp.putArray("data").addObject().put("ordId", "ORD-1").put("sCode", "0");
        var leverageAck = om.createObjectNode();
        leverageAck.put("code","0").putArray("data").addObject().put("instId","BTC-USDT-SWAP").put("lever","10")
                .put("mgnMode","isolated").put("posSide","long");
        when(gateway.setLeverage(any())).thenReturn(leverageAck);
        var empty = om.createObjectNode();
        empty.put("code", "0").putArray("data");
        when(restClient.privateGet(startsWith("/api/v5/account/positions?"))).thenReturn(empty);
        when(restClient.privateGet(startsWith("/api/v5/trade/orders-pending?"))).thenReturn(empty);
        when(restClient.privateGet(startsWith("/api/v5/trade/orders-algo-pending?"))).thenReturn(empty);
        when(restClient.tradingMode()).thenReturn(com.example.quant.config.TradingMode.DEMO);
        var tiers = om.createObjectNode();
        tiers.put("code","0").putArray("data").addObject().put("instFamily","BTC-USDT")
                .put("tier","1").put("mmr","0.004").put("maxLever","100").put("minSz","0").put("maxSz","100000");
        when(restClient.publicGet(startsWith("/api/v5/public/position-tiers?"))).thenReturn(tiers);
        var mark = om.createObjectNode();
        mark.put("code","0").putArray("data").addObject().put("instId","BTC-USDT-SWAP").put("markPx","80000").put("ts",now.toEpochMilli());
        when(restClient.publicGet(startsWith("/api/v5/public/mark-price?"))).thenReturn(mark);
        var book = om.createObjectNode();
        var snapshot = book.put("code","0").putArray("data").addObject().put("instId","BTC-USDT-SWAP").put("ts",now.toEpochMilli());
        snapshot.putArray("bids").addArray().add("79999").add("500");
        snapshot.putArray("asks").addArray().add("80000").add("500");
        when(restClient.publicGet(startsWith("/api/v5/market/books?"))).thenReturn(book);
        when(restClient.privateGet("/api/v5/account/balance")).thenReturn(
                om.readTree("{\"code\":\"0\",\"data\":[{\"details\":[{\"ccy\":\"USDT\",\"availBal\":\"1000\"}]}]}"));
        when(restClient.privateGet(startsWith("/api/v5/account/max-size?"))).thenReturn(
                om.readTree("{\"code\":\"0\",\"data\":[{\"instId\":\"BTC-USDT-SWAP\",\"maxBuy\":\"500\"}]}"));
        when(restClient.publicGet(startsWith("/api/v5/public/instruments?"))).thenReturn(okResp);
        when(restClient.privateGet(startsWith("/api/v5/account/trade-fee?"))).thenReturn(
                om.readTree("{\"code\":\"0\",\"data\":[{\"makerU\":\"-0.0002\",\"takerU\":\"-0.0005\"}]}"));
        var lastOrder = new java.util.concurrent.atomic.AtomicReference<Map<String, Object>>();
        when(gateway.placeOrder(any(), any())).thenAnswer(call -> {
            lastOrder.set(call.getArgument(0));
            return okResp;
        });
        when(gateway.queryOrder(any())).thenAnswer(call -> {
            var order = lastOrder.get();
            ObjectNode fill = om.createObjectNode();
            fill.put("code", "0").putArray("data").addObject().put("state", "filled").put("ordId", "ORD-1")
                    .put("clOrdId", order.get("clOrdId").toString()).put("instId", "BTC-USDT-SWAP")
                    .put("accFillSz", order.get("sz").toString()).put("avgPx", "80000").put("side", "buy")
                    .put("cTime", now.toEpochMilli()).put("fillTime", now.toEpochMilli());
            return fill;
        });

        TradingAgentEntity agent = new TradingAgentEntity();
        agent.setId(99L);
        agent.setUserName("admin");
        agent.setName("BTC Test");
        agent.setMode(TradingAgentMode.SINGLE_SYMBOL);
        agent.setActiveSymbol("BTC-USDT-SWAP");
        agent.setStatus(TradingAgentStatus.RUNNING);
        agent.setRunMode(TradingAgentRunMode.AUTO);
        agent.setAllocatedBudgetUsdt(new BigDecimal("50"));
        agent.setMaxLeverage(10);
        agent.setMaxSingleLossPct(new BigDecimal("10"));
        agent.setTpPct(new BigDecimal("0.80"));
        agent.setSlPct(new BigDecimal("0.40"));
        agent.setDirectionPreference(TradingAgentDirection.LONG_ONLY);
        // 仍在 1 分钟预热期内
        agent.setNextTradeAt(now.plusSeconds(45));

        when(agentRepo.findById(99L)).thenReturn(Optional.of(agent));
        when(agentRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(runRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));

        SingleSymbolRealtimeTradingEngine engine = new SingleSymbolRealtimeTradingEngine(
                agentRepo, runRepo, store, gateway, rulesProvider, posModeProvider,
                positionSnapshotService, restClient, new SingleSymbolProperties(), null, om, new ExitPolicyResolver());

        // 1. 预热期内不应下单
        assertNull(engine.processAgent(99L, false));
        verify(gateway, times(0)).placeOrder(any(), any());

        // A reversed signal that conflicts with the agent's direction must stop before sizing or submission.
        var advisor = mock(SingleSymbolAiAdvisor.class);
        var ledger = mock(SingleSymbolTradeRecordRepository.class);
        var reverseLong = new SingleSymbolAiAdvisor.Signal("AI", "LONG", AgentEntryDirection.REVERSE);
        when(advisor.analyze(any(), anyString(), any(), any(), any(), any())).thenReturn(
                new SingleSymbolAiAdvisor.AiTradePlan(null, null, null, "test", "direction conflict", reverseLong));
        engine.configureAiAndLedger(advisor, ledger);
        agent.setNextTradeAt(now.minusSeconds(1));
        assertEquals("SKIP_DIRECTION_CONFLICT", engine.processAgent(99L, false).getDecision());
        verifyNoInteractions(gateway, rulesProvider, ledger);

        var reverseShort = new SingleSymbolAiAdvisor.Signal("AI", "SHORT", AgentEntryDirection.REVERSE);
        when(advisor.analyze(any(), anyString(), any(), any(), any(), any())).thenReturn(
                new SingleSymbolAiAdvisor.AiTradePlan("LONG", new BigDecimal("81280"), new BigDecimal("79360"),
                        "test", "originally bearish", reverseShort));
        agent.setNextTradeAt(now.minusSeconds(1));
        assertEquals("SKIP_EXIT_PLAN", engine.processAgent(99L, false).getDecision());
        verifyNoInteractions(gateway, rulesProvider, ledger);
        var plan = om.createObjectNode().put("rPct", "0.8").put("tp1R", "1.1").put("tp2R", "2.2")
                .put("tp3R", "3.5").put("tp1Pct", "20").put("tp2Pct", "35")
                .put("stage1LockR", "0.25").put("stage2LockR", "1.2");
        when(advisor.analyze(any(), anyString(), any(), any(), any(), any())).thenReturn(
                new SingleSymbolAiAdvisor.AiTradePlan("LONG", null, null, "test", "originally bearish", reverseShort, plan));
        // 2. 满 1 分钟后准时开首单
        agent.setNextTradeAt(now.minusSeconds(1));
        AgentRunEntity openRun = engine.processAgent(99L, false);
        assertNotNull(openRun);
        assertEquals("OPEN_LONG", openRun.getDecision());
        assertEquals("long", agent.getActivePositionSide());
        var recorded = ArgumentCaptor.forClass(SingleSymbolTradeRecordEntity.class);
        verify(ledger).save(recorded.capture());
        assertNotNull(recorded.getValue().getExitPolicyJson());
        assertEquals(0, new BigDecimal("79360").compareTo(recorded.getValue().getInitialStopPrice()));
        assertEquals(0, new BigDecimal("82240").compareTo(recorded.getValue().getTp3Price()));
        var frozen = ExitPolicy.fromJson(recorded.getValue().getExitPolicyJson());
        assertEquals(0, new BigDecimal("1.2").compareTo(frozen.stage2LockR()));
        assertEquals(0, new BigDecimal("20").compareTo(frozen.tp1Pct()));
        assertEquals("REVERSE", recorded.getValue().getAiDirectionMode());
        assertEquals("SHORT", recorded.getValue().getAiRawDirection());
        assertEquals("LONG", recorded.getValue().getDirection());
        assertEquals(0, new BigDecimal("48").compareTo(agent.getActiveMarginUsdt()));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> payloadCaptor = ArgumentCaptor.forClass(Map.class);
        verify(gateway, times(1)).placeOrder(payloadCaptor.capture(), any());
        Map<String, Object> placed = payloadCaptor.getValue();
        assertEquals("BTC-USDT-SWAP", placed.get("instId"));
        assertEquals("market", placed.get("ordType"));
        assertEquals("buy", placed.get("side"));
        assertEquals("long", placed.get("posSide"));
        @SuppressWarnings("unchecked")
        var attachments = (List<Map<String, String>>) placed.get("attachAlgoOrds");
        assertEquals("A" + placed.get("clOrdId"), attachments.get(0).get("attachAlgoClOrdId"));
        assertTrue(attachments.get(0).containsKey("slTriggerPx"));
        assertTrue(!attachments.get(0).containsKey("tpTriggerPx"));

        when(positionSnapshotService.verifiedPositions()).thenReturn(List.of());
        var protection = mock(SingleSymbolProtectionService.class);
        engine.configureProtection(protection, null, null);
        when(ledger.findFirstByAgentIdAndStatusOrderByOpenedAtDesc(99L, "OPEN"))
                .thenReturn(Optional.of(recorded.getValue()));
        when(protection.retire(agent, "BTC-USDT-SWAP")).thenReturn(SingleSymbolProtectionService.ExitResult.STRATEGY_EXIT);
        when(restClient.privateGet(startsWith("/api/v5/account/positions-history"))).thenReturn(empty);
        assertNull(engine.processAgent(99L, false));
        verify(protection).retire(agent, "BTC-USDT-SWAP");
        assertEquals("long", agent.getActivePositionSide());
        verify(gateway, times(1)).placeOrder(any(), any());

        // A fully manual exit plan continues to work with the rule direction if the model is unavailable.
        new ExitPolicyResolver().setOverrides(agent, "BTC-USDT-SWAP", Map.of("rPct", "0.8", "tp1R", "1.1",
                "tp2R", "2.2", "tp3R", "3.5", "tp1Pct", "20", "tp2Pct", "35",
                "stage1LockR", "0.25", "stage2LockR", "1.2"));
        engine.configureAiAndLedger(null, null);

        // 3. 模拟止盈平仓(+15 USDT)后自动继续开下一单，且仍使用 50 USDT 保证金
        ObjectNode histResp = om.createObjectNode();
        histResp.put("code", "0");
        histResp.putArray("data").addObject()
                .put("posSide", "long").put("instId", "BTC-USDT-SWAP").put("mgnMode", "isolated")
                .put("type", "2").put("closeTotalPos", "0.6").put("closeAvgPx", "80123").put("fee", "-0.10")
                .put("cTime", now.toEpochMilli())
                .put("realizedPnl", "15.0")
                .put("uTime", String.valueOf(Instant.now().toEpochMilli()));
        when(restClient.privateGet(startsWith("/api/v5/account/positions-history"))).thenReturn(histResp);

        when(protection.retire(agent, "BTC-USDT-SWAP")).thenReturn(
                SingleSymbolProtectionService.ExitResult.STRATEGY_EXIT,
                SingleSymbolProtectionService.ExitResult.EXTERNAL_OR_UNATTRIBUTED);
        AgentRunEntity nextRun = engine.processAgent(99L, false);
        assertNotNull(nextRun);
        assertEquals("OPEN_LONG", nextRun.getDecision());
        assertEquals(0, new BigDecimal("15").compareTo(agent.getCumulativeRealizedPnlUsdt()));
        assertEquals(0, new BigDecimal("65").compareTo(agent.currentEquityUsdt()));
        assertEquals(0, new BigDecimal("48").compareTo(agent.getActiveMarginUsdt()));
        verify(gateway, times(2)).placeOrder(any(), any());

        // Exchange-side manual exit with remaining equity: close the ledger, pause, and do not reopen.
        AgentRunEntity external = engine.processAgent(99L, false);
        assertEquals("PAUSED_EXTERNAL_CLOSE", external.getDecision());
        assertEquals(TradingAgentStatus.PAUSED, agent.getStatus());
        assertNull(agent.getActivePositionSide());
        assertTrue(agent.currentEquityUsdt().signum() > 0);
        assertNull(engine.processAgent(99L, false));
        verify(gateway, times(2)).placeOrder(any(), any());

        // Resume deliberately to exercise a separate budget-exhaustion exit.
        agent.setStatus(TradingAgentStatus.RUNNING);
        engine.processAgent(99L, true);
        // 4. 模拟亏损 -65 USDT → 净值归零 → 自动暂停不再开单
        ObjectNode lossResp = om.createObjectNode();
        lossResp.put("code", "0");
        lossResp.putArray("data").addObject()
                .put("posSide", "long").put("instId", "BTC-USDT-SWAP").put("mgnMode", "isolated")
                .put("type", "2").put("closeTotalPos", "0.6").put("closeAvgPx", "80123").put("fee", "-0.10")
                .put("cTime", now.toEpochMilli())
                .put("realizedPnl", "-80.0")
                .put("uTime", String.valueOf(Instant.now().toEpochMilli()));
        when(restClient.privateGet(startsWith("/api/v5/account/positions-history"))).thenReturn(lossResp);

        AgentRunEntity pauseRun = engine.processAgent(99L, false);
        assertNotNull(pauseRun);
        assertEquals("PAUSED_BUDGET_EXHAUSTED", pauseRun.getDecision());
        assertEquals(TradingAgentStatus.PAUSED, agent.getStatus());
        assertNull(agent.getActivePositionSide());
        verify(gateway, times(3)).placeOrder(any(), any());
        assertTrue(agent.currentEquityUsdt().signum() <= 0);
    }

    @Test
    void leverageTierDowngradeAndMaxMktSzCapAndDelistedAutoStop() {
        // 1. 固定降级阶梯验证: 100 -> 75 -> 50 -> 20 -> 10 -> 5 -> 3
        assertEquals(List.of(100, 75, 50, 20, 10, 5, 3),
                SingleSymbolRealtimeTradingEngine.buildLeverageCandidates(100, 100));
        assertEquals(List.of(50, 20, 10, 5, 3),
                SingleSymbolRealtimeTradingEngine.buildLeverageCandidates(100, 50));
        assertEquals(List.of(20, 10, 5, 3),
                SingleSymbolRealtimeTradingEngine.buildLeverageCandidates(100, 20));

        // 2. maxMktSz 封顶验证
        OkxInstrumentRules injRules = new OkxInstrumentRules(
                "INJ-USDT-SWAP", new BigDecimal("1"), "INJ",
                new BigDecimal("1"), new BigDecimal("1"), new BigDecimal("0.001"),
                50, new BigDecimal("5000"));
        assertEquals(0, new BigDecimal("5000").compareTo(injRules.capToMaxMarketSize(new BigDecimal("18000"))));
        assertEquals(0, new BigDecimal("1200").compareTo(injRules.capToMaxMarketSize(new BigDecimal("1200"))));

        // 3. 51087 下架合约识别
        assertTrue(SingleSymbolRealtimeTradingEngine.isPermanentSymbolUnavailableError(
                "OKX code=1, details=[sCode=51087, sMsg=Listing canceled for this crypto]"));
    }

    @Test
    void subCentPriceFormattingPreservesPrecision() {
        // PEPE 等极低单价币种不得截断为 0 / 0.00
        assertEquals("0.000003505", SingleSymbolAiAdvisor.fmtPrice(new BigDecimal("0.000003505")));
        assertEquals("0.0000000075", SingleSymbolAiAdvisor.fmtPrice(new BigDecimal("0.0000000075")));
        assertEquals("1.2815", SingleSymbolAiAdvisor.fmtPrice(new BigDecimal("1.281500")));
        assertEquals("67123.45", SingleSymbolAiAdvisor.fmtPrice(new BigDecimal("67123.4500")));

        assertEquals("0.000003505", SingleSymbolRealtimeTradingEngine.fmtPrice(new BigDecimal("0.000003505")));
        assertEquals("0.08523", SingleSymbolRealtimeTradingEngine.fmtPrice(new BigDecimal("0.085230")));
        assertEquals("1.2815", SingleSymbolRealtimeTradingEngine.fmtPrice(new BigDecimal("1.281500")));
        assertEquals("67123.45", SingleSymbolRealtimeTradingEngine.fmtPrice(new BigDecimal("67123.4500")));
    }

    @Test
    void macro3dContextAndRegimeClassificationDistinguishTrendingVsRanging() {
        Instant base = Instant.parse("2026-11-29T00:00:00Z");
        // 1. 72h 持续单边上涨（含低价币 PEPE 精度测试）
        List<ContractCandle> trend1h = new ArrayList<>();
        for (int i = 0; i < 72; i++) {
            BigDecimal open = new BigDecimal("0.00000300").add(new BigDecimal("0.00000001").multiply(BigDecimal.valueOf(i)));
            BigDecimal close = open.add(new BigDecimal("0.00000001"));
            trend1h.add(new ContractCandle(base.plusSeconds(i * 3600L), open, close.add(new BigDecimal("0.000000005")),
                    open.subtract(new BigDecimal("0.000000002")), close, new BigDecimal("1000")));
        }
        StringBuilder trendSb = new StringBuilder();
        SingleSymbolAiAdvisor.appendMacro3dContext(trendSb, new BigDecimal("0.00000372"), trend1h);
        String trendText = trendSb.toString();
        assertTrue(trendText.contains("近3日大周期背景(1H):"), trendText);
        assertTrue(trendText.contains("3日单边偏多"), trendText);
        assertTrue(trendText.contains("根4H K线"), trendText);
        assertTrue(trendText.contains("0.000003"), trendText);

        // 2. 72h 横盘箱体震荡
        List<ContractCandle> range1h = new ArrayList<>();
        for (int i = 0; i < 72; i++) {
            double p = 100.0 + (i % 2 == 0 ? 0.4 : -0.4);
            double prev = 100.0 + (i % 2 == 0 ? -0.4 : 0.4);
            range1h.add(new ContractCandle(base.plusSeconds(i * 3600L),
                    BigDecimal.valueOf(prev), BigDecimal.valueOf(Math.max(p, prev) + 0.1),
                    BigDecimal.valueOf(Math.min(p, prev) - 0.1), BigDecimal.valueOf(p), new BigDecimal("500")));
        }
        StringBuilder rangeSb = new StringBuilder();
        SingleSymbolAiAdvisor.appendMacro3dContext(rangeSb, new BigDecimal("100.0"), range1h);
        assertTrue(rangeSb.toString().contains("3日大箱体震荡"), rangeSb.toString());

        // 3. 5m 盘面状态判定：震荡市 vs 单边趋势
        List<double[]> choppy5m = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            double o = 100.0 + (i % 2 == 0 ? -0.3 : 0.3);
            double c = 100.0 + (i % 2 == 0 ? 0.3 : -0.3);
            choppy5m.add(new double[]{o, Math.max(o, c) + 0.1, Math.min(o, c) - 0.1, c, 100});
        }
        double erChop = SingleSymbolAiAdvisor.computeEfficiencyRatio(choppy5m, 12);
        double adxChop = SingleSymbolAiAdvisor.computeAdx(choppy5m, 14);
        int crossChop = SingleSymbolAiAdvisor.countEmaCrosses(choppy5m, 20, 12);
        String chopRegime = SingleSymbolAiAdvisor.classifyShortTermRegime(erChop, adxChop, crossChop);
        assertTrue(erChop < 0.30, "er=" + erChop);
        assertTrue(crossChop >= 3, "crosses=" + crossChop);
        assertTrue(chopRegime.contains("震荡市") && chopRegime.contains("高抛低吸"), chopRegime);

        List<double[]> strongTrend5m = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            double o = 100.0 + i * 0.5;
            double c = o + 0.5;
            strongTrend5m.add(new double[]{o, c + 0.1, o - 0.05, c, 200});
        }
        double erTrend = SingleSymbolAiAdvisor.computeEfficiencyRatio(strongTrend5m, 12);
        double adxTrend = SingleSymbolAiAdvisor.computeAdx(strongTrend5m, 14);
        int crossTrend = SingleSymbolAiAdvisor.countEmaCrosses(strongTrend5m, 20, 12);
        String trendRegime = SingleSymbolAiAdvisor.classifyShortTermRegime(erTrend, adxTrend, crossTrend);
        assertTrue(erTrend >= 0.50, "er=" + erTrend);
        assertTrue(trendRegime.contains("单边趋势") && trendRegime.contains("顺势跟随"), trendRegime);

        // 4. 震荡 vs 单边差异化 TP/SL 建议参数验证
        String rangeMajorHint = SingleSymbolAiAdvisor.buildRegimeExitGuidance(
                SingleSymbolAiAdvisor.ShortTermRegime.RANGING, SymbolProfile.MAJOR);
        assertTrue(rangeMajorHint.contains("0.45%–0.65%") && rangeMajorHint.contains("tp1R≈0.85") && rangeMajorHint.contains("tp1Pct≈55%"),
                rangeMajorHint);
        String trendMajorHint = SingleSymbolAiAdvisor.buildRegimeExitGuidance(
                SingleSymbolAiAdvisor.ShortTermRegime.TRENDING, SymbolProfile.MAJOR);
        assertTrue(trendMajorHint.contains("0.60%–1.00%") && trendMajorHint.contains("tp3R≈3.20") && trendMajorHint.contains("tp1Pct≈35%"),
                trendMajorHint);
        String rangeMemeHint = SingleSymbolAiAdvisor.buildRegimeExitGuidance(
                SingleSymbolAiAdvisor.ShortTermRegime.RANGING, SymbolProfile.MEME);
        assertTrue(rangeMemeHint.contains("0.65%–0.95%") && rangeMemeHint.contains("tp1Pct≈60%"),
                rangeMemeHint);

        // 5. 重启后 1m 仅 5 根时，通过 REST 回补 5m 即可立刻算出 15m/60m/5m 震荡状态
        List<ContractCandle> rest5m = new ArrayList<>();
        for (int i = 0; i < 24; i++) {
            double o = 2000.0 + (i % 2 == 0 ? -4.0 : 4.0);
            double c = 2000.0 + (i % 2 == 0 ? 4.0 : -4.0);
            rest5m.add(new ContractCandle(base.plusSeconds(i * 300L),
                    BigDecimal.valueOf(o), BigDecimal.valueOf(Math.max(o, c) + 1.0),
                    BigDecimal.valueOf(Math.min(o, c) - 1.0), BigDecimal.valueOf(c), new BigDecimal("50")));
        }
        List<MarketEvent.CandleEvent> only5Bars1m = new ArrayList<>();
        Instant tailStart = base.plusSeconds(24 * 300L);
        for (int i = 0; i < 5; i++) {
            only5Bars1m.add(new MarketEvent.CandleEvent("ETH-USDT-SWAP", "1m", tailStart.plusSeconds(i * 60L),
                    new BigDecimal("2000"), new BigDecimal("2002"), new BigDecimal("1999"),
                    new BigDecimal("2001"), new BigDecimal("10"), true,
                    tailStart.plusSeconds((i + 1) * 60L), tailStart.plusSeconds((i + 1) * 60L)));
        }
        List<double[]> merged = SingleSymbolAiAdvisor.merge5mBars(rest5m, only5Bars1m);
        assertEquals(25, merged.size());
        assertEquals(SingleSymbolAiAdvisor.ShortTermRegime.RANGING, SingleSymbolAiAdvisor.detectShortTermRegime(merged));
        StringBuilder mtf = new StringBuilder();
        SingleSymbolAiAdvisor.appendMultiTimeframeContext(mtf, new BigDecimal("2001"), only5Bars1m, merged);
        String mtfText = mtf.toString();
        assertTrue(mtfText.contains("15m涨跌="), mtfText);
        assertTrue(mtfText.contains("近60m区间="), mtfText);
        assertTrue(mtfText.contains("5m EMA20偏离="), mtfText);
        assertTrue(mtfText.contains("盘面状态判定(5m): 震荡市"), mtfText);
    }
}
