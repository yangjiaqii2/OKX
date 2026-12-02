package com.example.quant.agent.platform;

import com.example.quant.account.PositionSnapshotService;
import com.example.quant.account.dto.PositionSummary;
import com.example.quant.auth.AuthUserContext;
import com.example.quant.config.TradingMode;
import com.example.quant.config.TradingProperties;
import com.example.quant.okxtrade.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SingleSymbolProtectionServiceTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final OkxOrderGateway gateway = mock(OkxOrderGateway.class);
    private final PositionSnapshotService positions = mock(PositionSnapshotService.class);
    private final SingleSymbolTradeRecordRepository records = mock(SingleSymbolTradeRecordRepository.class);
    private final SingleSymbolProtectionLegRepository legs = mock(SingleSymbolProtectionLegRepository.class);
    private final OkxInstrumentRulesProvider rules = mock(OkxInstrumentRulesProvider.class);
    private final List<SingleSymbolProtectionLeg> saved = new ArrayList<>();
    private final Map<String,Map<String,String>> active = new LinkedHashMap<>();
    private final SingleSymbolTradeRecordEntity trade = new SingleSymbolTradeRecordEntity();
    private final TradingAgentEntity agent = new TradingAgentEntity();
    private static final String FIRST_TARGET = "SP0000000000000021P1";
    private static final String SECOND_TARGET = "SP0000000000000021Q1";
    private static final String INITIAL_STOP = "SP0000000000000021S1";
    private final String symbol = "INJ-USDT-SWAP";
    private SingleSymbolProtectionService service;

    @BeforeEach void before() {
        AuthUserContext.setCurrentUsername("owner");
        agent.setId(7L); agent.setUserName("owner"); agent.setMode(TradingAgentMode.SINGLE_SYMBOL);
        agent.setRunMode(TradingAgentRunMode.AUTO); agent.setActiveOrderId("42"); agent.setActivePositionSide("short");
        trade.setId(33L); trade.setAgentId(7L); trade.setUserName("owner"); trade.setOrderId("42");
        trade.setDirection("SHORT"); trade.setSymbol(symbol); trade.setSlPrice(new BigDecimal("5.990"));
        when(records.findFirstByAgentIdAndStatusOrderByOpenedAtDesc(7L,"OPEN")).thenReturn(Optional.of(trade));
        when(legs.findByTradeIdOrderByGenerationAsc(33L)).thenAnswer(i -> new ArrayList<>(saved));
        when(legs.saveAndFlush(any())).thenAnswer(i -> {
            SingleSymbolProtectionLeg leg = i.getArgument(0);
            if (!saved.contains(leg)) saved.add(leg);
            return leg;
        });
        when(gateway.queryOrder(Map.of("instId",symbol,"ordId","42"))).thenReturn(response(Map.of(
                "instId",symbol,"side","sell","posSide","net","ordId","42","clOrdId","SS7T4",
                "state","filled","avgPx","5.896","accFillSz","100","tdMode","isolated")));
        when(rules.rules(symbol)).thenReturn(new OkxInstrumentRules(symbol,BigDecimal.ONE,"INJ",
                BigDecimal.ONE,BigDecimal.ONE,new BigDecimal("0.001")));
        when(gateway.currentAlgoOrders(any())).thenAnswer(i -> {
            Map<String,String> q = i.getArgument(0);
            return mapper.valueToTree(Map.of("code","0","data",active.values().stream()
                    .filter(a -> q.get("ordType").equals(a.get("ordType"))).toList()));
        });
        when(gateway.placeAlgoOrder(any(),any())).thenAnswer(i -> {
            Map<String,String> p = i.getArgument(0);
            TradingOperationContext ctx = i.getArgument(1);
            assertThat(ctx.owner()).isEqualTo("owner");
            assertThat(ctx.positionDirection()).isEqualToIgnoringCase("short");
            assertThat(p.get("reduceOnly")).isEqualTo("true");
            Map<String,String> live = new HashMap<>(p);
            live.put("algoId",p.get("algoClOrdId") + "Id");
            live.put("state","live");
            active.put(p.get("algoClOrdId"),live);
            return response(Map.of("sCode","0"));
        });
        position("-100","5.896");
        service = new SingleSymbolProtectionService(records,legs,positions,rules,gateway,
                new TradingProperties(TradingMode.DEMO,false,60,false));
    }

    @AfterEach void after() { AuthUserContext.clear(); }

    @Test void confirmsStopBeforeTargetsAndUsesConfirmedPartialFillsToResizeAndTrail() {
        cycle();
        assertThat(trade.getConfirmedStopPrice()).isNull();
        cycle();
        cycle();
        cycle();
        assertThat(trade.getProtectionStatus()).isEqualTo("PROTECTION_CONFIRMED");
        assertThat(trade.getEntryPrice()).isEqualByComparingTo("5.896");
        assertThat(trade.getTpPrice()).isEqualByComparingTo("5.802");
        assertThat(trade.getTp2Price()).isEqualByComparingTo("5.708");
        assertThat(active.get(FIRST_TARGET).get("sz")).isEqualTo("40");
        assertThat(active.get(SECOND_TARGET).get("sz")).isEqualTo("30");
        active.remove(FIRST_TARGET);
        when(gateway.queryAlgoOrder(Map.of("algoClOrdId",FIRST_TARGET))).thenReturn(response(Map.of(
                "instId",symbol,"side","buy","posSide","net","state","effective","algoClOrdId",FIRST_TARGET,"ordId","99")));
        when(gateway.queryOrder(Map.of("instId",symbol,"ordId","99"))).thenReturn(exitOrder("partially_filled","15"));
        position("-85","5.79");
        when(gateway.amendAlgoOrder(any(),any())).thenAnswer(i -> {
            Map<String,String> amend = i.getArgument(0);
            active.get(INITIAL_STOP).put("sz",amend.get("newSz"));
            if (amend.containsKey("newSlTriggerPx")) active.get(INITIAL_STOP).put("slTriggerPx",amend.get("newSlTriggerPx"));
            return response(Map.of("sCode","0"));
        });
        cycle();
        assertThat(trade.getProtectionStage()).isZero();
        assertThat(active.get(INITIAL_STOP).get("sz")).isEqualTo("85");
        when(gateway.queryOrder(Map.of("instId",symbol,"ordId","99"))).thenReturn(exitOrder("filled","40"));
        position("-60","5.79");
        cycle();
        cycle();
        assertThat(trade.getProtectionStage()).isEqualTo(1);
        assertThat(trade.getConfirmedStopPrice()).isEqualByComparingTo("5.890");
        active.remove(SECOND_TARGET);
        when(gateway.queryAlgoOrder(Map.of("algoClOrdId",SECOND_TARGET))).thenReturn(response(Map.of(
                "instId",symbol,"side","buy","posSide","net","state","effective","algoClOrdId",SECOND_TARGET,"ordIdList",List.of("100"))));
        when(gateway.queryOrder(Map.of("instId",symbol,"ordId","100"))).thenReturn(response(Map.of(
                "instId",symbol,"side","buy","posSide","net","ordId","100","state","filled","accFillSz","30")));
        position("-30","5.65");
        cycle();
        cycle();
        assertThat(trade.getProtectionStage()).isEqualTo(2);
        assertThat(trade.getConfirmedStopPrice()).isEqualByComparingTo("5.744");
        position("-30","5.69");
        cycle();
        assertThat(trade.getConfirmedStopPrice()).isEqualByComparingTo("5.744");
        assertThat(trade.getProtectionStatus()).isEqualTo("RUNNER_PROTECTED");
        verify(gateway,times(3)).placeAlgoOrder(any(),any());
    }

    @Test void keepsLegacyOcoUntilIndependentStopIsVisibleAndSized() {
        active.put("ASS7T4",Map.of("instId",symbol,"posSide","net","side","buy","state","live",
                "algoId","old","algoClOrdId","ASS7T4","ordType","oco","slTriggerPx","5.99","tpTriggerPx","5.90","sz","100"));
        when(gateway.cancelAlgoOrder(any())).thenReturn(response(Map.of("sCode","0")));
        cycle();
        verify(gateway,never()).cancelAlgoOrder(any());
        cycle();
        verify(gateway).cancelAlgoOrder(Map.of("instId",symbol,"algoId","old"));
        verify(gateway,times(1)).placeAlgoOrder(any(),any());
    }

    @Test void flatRetirementWaitsForCancellationReadbackAndIgnoresForeignOrders() {
        cycle();
        when(positions.verifiedPositions()).thenReturn(List.of());
        when(gateway.cancelAlgoOrder(any())).thenReturn(response(Map.of("sCode","0")));
        assertThat(service.retire(agent,symbol,false)).isEqualTo(SingleSymbolProtectionService.ExitResult.WAITING);
        verify(gateway,never()).cancelAlgoOrder(any());
        assertThat(service.retire(agent,symbol)).isEqualTo(SingleSymbolProtectionService.ExitResult.WAITING);
        verify(gateway).cancelAlgoOrder(Map.of("instId",symbol,"algoId",INITIAL_STOP + "Id"));
        active.remove(INITIAL_STOP);
        active.put("foreign",Map.of("ordType","conditional","algoClOrdId","foreign","algoId","unowned"));
        when(gateway.queryAlgoOrder(Map.of("algoClOrdId",INITIAL_STOP))).thenReturn(response(Map.of(
                "instId",symbol,"side","buy","posSide","net","algoClOrdId",INITIAL_STOP,"state","canceled")));
        assertThat(service.retire(agent,symbol)).isEqualTo(SingleSymbolProtectionService.ExitResult.EXTERNAL_OR_UNATTRIBUTED);
        verify(gateway,times(1)).cancelAlgoOrder(any());
        assertThat(trade.getProtectionStatus()).isEqualTo("RETIRED");
    }

    @Test void confirmedTakeProfitsAndAttachedStopExplainTheEntireExitAfterRestart() {
        var target = new SingleSymbolProtectionLeg(33L, "P", 1);
        target.confirmedFill = new BigDecimal("40");
        target.terminal = true;
        saved.add(target);
        trade.setEntryClientId("SS7T4");
        trade.setAttachedAlgoId("stop42");
        trade.setAttachmentTerminal(true); // Simulate an existing row from before V72.
        when(positions.verifiedPositions()).thenReturn(List.of());
        when(gateway.queryAlgoOrder(Map.of("algoId","stop42"))).thenReturn(response(Map.of(
                "instId",symbol,"side","buy","posSide","net","algoClOrdId","ASS7T4","algoId","stop42",
                "state","effective","ordId","99")));
        when(gateway.queryOrder(Map.of("instId",symbol,"ordId","99"))).thenReturn(exitOrder("filled","60"));
        assertThat(service.retire(agent,symbol)).isEqualTo(SingleSymbolProtectionService.ExitResult.STRATEGY_EXIT);
        assertThat(trade.getAttachedExitFill()).isEqualByComparingTo("60");
        assertThat(service.retire(agent,symbol)).isEqualTo(SingleSymbolProtectionService.ExitResult.STRATEGY_EXIT);
        verify(gateway,times(1)).queryAlgoOrder(Map.of("algoId","stop42"));
        target.confirmedFill = new BigDecimal("39");
        assertThat(service.retire(agent,symbol)).isEqualTo(SingleSymbolProtectionService.ExitResult.EXTERNAL_OR_UNATTRIBUTED);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"NOT_RECONCILED","CLOSED"})
    void newlyFilledOwnedPositionIsReconciledAndRereadBeforePartialEntryStop(String staleOwnership) {
        prepareVersionedPartialEntry();
        var repair = mock(com.example.quant.account.PositionReconciliationService.class);
        service.configurePositionOwnership(repair);
        var initial = ownershipPosition("-15",staleOwnership);
        when(positions.verifiedPositions()).thenReturn(List.of(initial));
        when(repair.confirmSingleSymbolEntry("owner",7L,"42","SHORT",initial)).thenReturn(ownershipPosition("-15","MANAGED"));
        cycle();
        verify(repair).confirmSingleSymbolEntry("owner",7L,"42","SHORT",initial);
        assertThat(saved).hasSize(1);
        assertThat(saved.get(0).role).isEqualTo("S");
        assertThat(saved.get(0).requestedSize).isEqualByComparingTo("15");
    }

    @Test void sizeChangeAfterOwnershipRefreshBlocksExchangeWrite() {
        prepareVersionedPartialEntry();
        var repair = mock(com.example.quant.account.PositionReconciliationService.class);
        service.configurePositionOwnership(repair);
        var stale = ownershipPosition("-15","CLOSED");
        when(positions.verifiedPositions()).thenReturn(List.of(stale));
        when(repair.confirmSingleSymbolEntry("owner",7L,"42","SHORT",stale)).thenReturn(ownershipPosition("-20","MANAGED"));
        assertThatThrownBy(this::cycle).hasMessageContaining("changed during ownership confirmation");
        verifyNoInteractionsWithWrites();
    }

    @Test void foreignOwnerOrChangedEnvironmentBlocksBothProtectionAndFlatRetirementBeforeExchangeReads() {
        prepareVersionedPartialEntry();
        AuthUserContext.setCurrentUsername("unrelated");
        assertThatThrownBy(this::cycle).hasMessageContaining("AUTO owner");
        AuthUserContext.setCurrentUsername("owner");
        trade.setExchangeMode("LIVE");
        assertThatThrownBy(this::cycle).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service.retire(agent,symbol)).isInstanceOf(IllegalStateException.class);
        verify(positions,never()).verifiedPositions();
        verify(gateway,never()).queryOrder(any());
        verifyNoInteractionsWithWrites();
    }

    private void verifyNoInteractionsWithWrites() {
        verify(gateway,never()).placeOrder(any(),any());
        verify(gateway,never()).placeAlgoOrder(any(),any());
        verify(gateway,never()).amendAlgoOrder(any(),any());
    }

    private void prepareVersionedPartialEntry() {
        var one = BigDecimal.ONE;
        trade.setExchangeMode("DEMO");
        trade.setInitialStopPrice(trade.getSlPrice());
        trade.setExitPolicyJson(new ExitPolicy(one,one,new BigDecimal("2"),new BigDecimal("3"),
                new BigDecimal("30"),new BigDecimal("30"),new BigDecimal(".05"),new BigDecimal(".01"),
                one,3,2,one,"POST_ONLY","POST_ONLY","MARK_MARKET","MARK_MARKET").toJson());
        when(gateway.queryOrder(Map.of("instId",symbol,"ordId","42"))).thenReturn(response(Map.of(
                "instId",symbol,"side","sell","posSide","net","ordId","42","clOrdId","SS7T4",
                "state","partially_filled","avgPx","5.896","accFillSz","15")));
    }

    private PositionSummary ownershipPosition(String quantity,String ownership) {
        return new PositionSummary(symbol,"net",quantity,new BigDecimal("5.896"),null,null,null,"isolated",
                null,null,null,null,"OKX_DEMO",ownership,"",new BigDecimal("5.896"),null);
    }

    @Test void ambiguousSubmissionSurvivesRestartWithoutSecondPlacement() {
        doThrow(new IllegalStateException("transport lost")).when(gateway).placeAlgoOrder(any(),any());
        assertThatThrownBy(this::cycle).hasMessageContaining("transport lost");
        assertThat(saved).hasSize(1);
        service = new SingleSymbolProtectionService(records,legs,positions,rules,gateway,
                new TradingProperties(TradingMode.DEMO,false,60,false));
        assertThatThrownBy(this::cycle).isInstanceOf(IllegalStateException.class);
        verify(gateway,times(1)).placeAlgoOrder(any(),any());
    }

    private JsonNode exitOrder(String state,String filled) {
        return response(Map.of("instId",symbol,"side","buy","posSide","net","ordId","99","state",state,"accFillSz",filled));
    }
    private void position(String size,String mark) {
        when(positions.verifiedPositions()).thenReturn(List.of(new PositionSummary(symbol,"net",size,new BigDecimal("5.896"),
                null,null,null,"isolated",null,null,null,null,"OKX_DEMO","MANAGED","",new BigDecimal(mark),null)));
    }
    private void cycle() { service.reconcile(agent,symbol); }
    private JsonNode response(Map<String,?> data) {
        return mapper.valueToTree(Map.of("code","0","data",List.of(data)));
    }
}
