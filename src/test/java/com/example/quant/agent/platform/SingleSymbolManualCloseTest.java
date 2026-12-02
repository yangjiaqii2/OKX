package com.example.quant.agent.platform;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.example.quant.account.ClosePositionRecordEntity;
import com.example.quant.account.ClosePositionRecordRepository;
import com.example.quant.account.PositionSnapshotService;
import com.example.quant.account.dto.PositionSummary;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SingleSymbolManualCloseTest {
    private final TradingAgentRepository agents = mock(TradingAgentRepository.class);
    private final SingleSymbolTradeRecordRepository trades = mock(SingleSymbolTradeRecordRepository.class);
    private final SingleSymbolProtectionLegRepository legs = mock(SingleSymbolProtectionLegRepository.class);
    private final ClosePositionRecordRepository closes = mock(ClosePositionRecordRepository.class);
    private final PositionSnapshotService positions = mock(PositionSnapshotService.class);
    private final SingleSymbolRealtimeTradingEngine engine = mock(SingleSymbolRealtimeTradingEngine.class);
    private final com.example.quant.okxtrade.OkxCurrentOrderService orders = mock(com.example.quant.okxtrade.OkxCurrentOrderService.class);
    private final SingleSymbolManualClose manual = new SingleSymbolManualClose(null, agents, trades, legs, closes, positions, engine, new com.fasterxml.jackson.databind.ObjectMapper(), orders);
    private final TradingAgentEntity agent = new TradingAgentEntity();
    private final SingleSymbolTradeRecordEntity trade = new SingleSymbolTradeRecordEntity();
    private final ClosePositionRecordEntity close = new ClosePositionRecordEntity();

    @BeforeEach
    void init() {
        agent.setId(7L);
        agent.setUserName("alice");
        agent.setMode(TradingAgentMode.SINGLE_SYMBOL);
        agent.setRunMode(TradingAgentRunMode.AUTO);
        agent.setStatus(TradingAgentStatus.RUNNING);
        agent.setActiveSymbol("ETH-USDT-SWAP");
        agent.setActivePositionSide("long");
        agent.setActiveOrderId("entry7");
        trade.setId(27L);
        trade.setUserName("alice");
        trade.setStatus("CLOSED");
        trade.setContractSize(java.math.BigDecimal.ONE);
        trade.setOrderId("entry7");
        trade.setSymbol(agent.getActiveSymbol());
        trade.setDirection("LONG");
        trade.setOpenedAt(Instant.EPOCH);
        close.setUserName("alice");
        close.setInstId(trade.getSymbol());
        close.setMarginMode("isolated");
        close.setPosSide("long");
        close.setCreatedAt(Instant.now());
        when(agents.findByUserNameAndActiveSymbol("alice", trade.getSymbol())).thenReturn(Optional.of(agent));
        when(trades.findFirstByAgentIdOrderByOpenedAtDesc(7L)).thenReturn(Optional.of(trade));
    }

    private PositionSummary position(String size, String mode) {
        return new PositionSummary(agent.getActiveSymbol(), "net", size, null, null, null, null,
                mode, null, null, null, null, "OKX_DEMO");
    }

    @Test
    void manualClosePausesOnlyTheOwnedEntryAndPreservesActivePositionUntilSettlement() {
        when(trades.findFirstByAgentIdAndStatusOrderByOpenedAtDesc(7L, "OPEN")).thenReturn(Optional.of(trade));
        manual.bindAndPause(close, position("-1", "isolated"), false);
        assertNull(close.getSingleSymbolAgentId());
        assertEquals(TradingAgentStatus.RUNNING, agent.getStatus());
        manual.bindAndPause(close, position("1", "isolated"), false);
        assertEquals(Long.valueOf(7), close.getSingleSymbolAgentId());
        assertEquals(TradingAgentStatus.PAUSED, agent.getStatus());
        assertEquals("long", agent.getActivePositionSide());
    }

    @Test
    void versionedReceiptPinsOriginalModeAndRejectsManualCloseOrDeletionInAnotherEnvironment() {
        var demo = new com.example.quant.config.TradingProperties(com.example.quant.config.TradingMode.DEMO, false, 120, false);
        org.springframework.test.util.ReflectionTestUtils.setField(manual, "trading", demo);
        trade.setExitPolicyJson("{}");
        trade.setExchangeMode("LIVE");
        when(trades.findFirstByAgentIdAndStatusOrderByOpenedAtDesc(7L, "OPEN")).thenReturn(Optional.of(trade));
        assertThrows(IllegalStateException.class, () -> manual.bindAndPause(close, position("1", "isolated"), false));
        assertThrows(IllegalStateException.class, () -> manual.verifyDeletion(agent));
        verifyNoInteractions(positions, engine);
        assertNull(close.getSingleSymbolAgentId());
        trade.setExchangeMode("DEMO");
        manual.bindAndPause(close, position("1", "isolated"), false);
        assertEquals("DEMO", close.getFixedSymbolExchangeMode());
        assertEquals(Long.valueOf(7), close.getSingleSymbolAgentId());
    }

    @Test
    void stalePausedMarkerMayDeleteAfterFlatSettlementWithoutTouchingOppositeOrCrossPosition() {
        agent.setStatus(TradingAgentStatus.PAUSED);
        when(positions.verifiedPositions()).thenReturn(List.of(position("-1", "isolated"), position("2", "cross")));
        assertDoesNotThrow(() -> manual.verifyDeletion(agent));
        verifyNoInteractions(engine);
        verify(positions, times(2)).verifiedPositions();
        verify(trades, never()).delete(any());
    }

    @Test
    void unfinishedSameSideEntryBlocksManualCloseBeforeLedgerExists() throws Exception {
        agent.clearActivePosition();
        var intent = new SingleSymbolLiveEntry.Intent("SS1", trade.getSymbol(), "long", 10, null, null, null, null, null, null, null);
        agent.setPendingEntryJson(new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(intent));
        assertThrows(IllegalStateException.class, () -> manual.bindAndPause(close, position("1", "isolated"), true));
        assertEquals(TradingAgentStatus.PAUSED, agent.getStatus());
        assertNotNull(agent.getPendingEntryJson());
        verifyNoInteractions(trades);
        close.setPosSide("short");
        assertDoesNotThrow(() -> manual.bindAndPause(close, position("-1", "isolated"), false));
    }

    @Test
    void blocksPendingClosePendingEntryAndUnretiredProtection() {
        when(closes.findByUserNameAndStatus("alice", "CLOSE_SUBMIT_UNKNOWN")).thenReturn(List.of(close));
        assertThrows(IllegalArgumentException.class, () -> manual.verifyDeletion(agent));
        verifyNoInteractions(engine, positions);
        agent.setPendingEntryJson("pending");
        assertThrows(IllegalArgumentException.class, () -> manual.verifyDeletion(agent));
        agent.setPendingEntryJson(null);
        agent.clearActivePosition();
        when(closes.findByUserNameAndStatus("alice", "CLOSE_SUBMIT_UNKNOWN")).thenReturn(List.of());
        when(legs.existsOutstandingByAgentId(7L)).thenReturn(true);
        assertThrows(IllegalArgumentException.class, () -> manual.verifyDeletion(agent));
    }

    @Test
    void submittedManualCloseWithPartialAccountingAllowsDeletionOnlyAfterConfirmedFillAndFlatPosition() {
        agent.clearActivePosition();
        trade.setStatus("CLOSED");
        close.setStatus("CLOSE_SUBMITTED");
        close.setPnlCompleteness("PARTIAL");
        close.setSource("MANUAL");
        close.setCloseOrderId("order9");
        close.setCloseClOrdId("manual9");
        when(closes.findByUserNameAndStatus("alice", "CLOSE_SUBMITTED")).thenReturn(List.of(close));
        String symbol = trade.getSymbol();
        var quantity = new java.math.BigDecimal("22905");
        var filled = new com.example.quant.okxtrade.OkxCurrentOrderService.OrderDetail(
                "order9", "manual9", "filled", quantity, quantity, null, Instant.now());
        when(orders.orderDetail(symbol, "order9", "manual9")).thenReturn(
                new com.example.quant.okxtrade.OkxCurrentOrderService.OrderDetail(
                        "order9", "manual9", "partially_filled", quantity, java.math.BigDecimal.ONE, null, Instant.now()),
                new com.example.quant.okxtrade.OkxCurrentOrderService.OrderDetail(
                        "different", "manual9", "filled", quantity, quantity, null, Instant.now()),
                filled);
        assertThrows(IllegalArgumentException.class, () -> manual.verifyDeletion(agent));
        assertThrows(IllegalArgumentException.class, () -> manual.verifyDeletion(agent));
        when(positions.verifiedPositions()).thenReturn(List.of(position("1", "isolated")), List.of());
        assertThrows(IllegalArgumentException.class, () -> manual.verifyDeletion(agent));
        assertDoesNotThrow(() -> manual.verifyDeletion(agent));
        assertEquals("CLOSE_SUBMITTED", close.getStatus());
        assertEquals("PARTIAL", close.getPnlCompleteness());
        verify(closes, never()).save(any());
    }

    @Test
    void flatUnboundOpenTradeCanArchiveOnlyAfterExecutionIsConfirmed() {
        agent.setActiveSymbol(null);
        agent.clearActivePosition();
        trade.setStatus("OPEN");
        when(trades.findFirstByAgentIdAndStatusOrderByOpenedAtDesc(7L, "OPEN")).thenReturn(Optional.of(trade));
        when(trades.countByAgentIdAndStatus(7L, "OPEN")).thenReturn(1L);
        when(orders.hasPendingFixedOrder(trade.getSymbol(), "LONG", 7L, true, java.util.Set.of("entry7"))).thenReturn(true, false);
        assertThrows(IllegalArgumentException.class, () -> manual.verifyDeletion(agent));
        verifyNoInteractions(engine);
        when(engine.verifyRetiredForDelete(agent, trade.getSymbol())).thenReturn("DEMO");
        assertTrue(manual.verifyDeletion(agent));
        verify(engine).verifyRetiredForDelete(agent, trade.getSymbol());
        assertEquals("entry7", agent.getActiveOrderId());
        assertEquals("OPEN", trade.getStatus());
    }

    @Test
    void blocksUnknownSnapshotAndPositionReopenedDuringReconciliation() {
        when(positions.verifiedPositions()).thenThrow(new IllegalStateException("exchange unavailable"));
        assertThrows(IllegalStateException.class, () -> manual.verifyDeletion(agent));
        verifyNoInteractions(engine);
        doReturn(List.of(), List.of(position("1", "isolated"))).when(positions).verifiedPositions();
        assertThrows(IllegalArgumentException.class, () -> manual.verifyDeletion(agent));
    }
}
