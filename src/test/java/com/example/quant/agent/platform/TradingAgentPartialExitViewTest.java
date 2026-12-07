package com.example.quant.agent.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.example.quant.auth.AuthUserContext;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class TradingAgentPartialExitViewTest {
    private final TradingAgentRepository agents = mock(TradingAgentRepository.class);
    private final SingleSymbolTradeRecordRepository trades = mock(SingleSymbolTradeRecordRepository.class);
    private final SingleSymbolProtectionLegRepository legs = mock(SingleSymbolProtectionLegRepository.class);
    private final TradingAgentService service = new TradingAgentService(agents, null, null, null, null);
    private final TradingAgentEntity agent = new TradingAgentEntity();
    private final SingleSymbolTradeRecordEntity trade = new SingleSymbolTradeRecordEntity();

    @BeforeEach
    void setUp() {
        agent.setId(7L);
        agent.setUserName("alice");
        agent.setActivePositionSide("LONG");
        agent.setActiveContractSize(new BigDecimal("10"));
        agent.setActiveMarginUsdt(new BigDecimal("80"));
        agent.setAllocatedBudgetUsdt(new BigDecimal("100"));
        agent.setCumulativeRealizedPnlUsdt(new BigDecimal("5"));
        trade.setId(11L);
        trade.setAgentId(agent.getId());
        trade.setStatus("OPEN");
        trade.setDirection("LONG");
        trade.setContractSize(agent.getActiveContractSize());
        trade.setMarginUsdt(agent.getActiveMarginUsdt());
        trade.setEntryPrice(new BigDecimal("100"));
        trade.setInitialNotionalUsdt(new BigDecimal("1000"));
        trade.setActualEntryFeeUsdt(BigDecimal.ONE);
        when(agents.findByUserNameOrderByUpdatedAtDesc("alice")).thenReturn(List.of(agent));
        when(agents.findByIdAndUserName(7L, "alice")).thenReturn(Optional.of(agent));
        when(trades.findFirstByAgentIdAndStatusOrderByOpenedAtDesc(7L, "OPEN"))
                .thenAnswer(invocation -> "OPEN".equals(trade.getStatus()) ? Optional.of(trade) : Optional.empty());
    }

    @Test
    void tp1UpdatesListAndDetailWithoutChangingTheLedger() {
        service.configurePositionRepositories(trades, legs);
        when(legs.findByTradeIdOrderByGenerationAsc(11L)).thenReturn(List.of(tp1()));
        // TP1 earns 8 gross, less 0.2 exit fee and 0.4 of the entry fee.
        assertPosition(service.listForUser("alice").get(0), "12.4000", "112.4000", "6", "48");
        assertPosition(detail(), "12.4000", "112.4000", "6", "48");
        assertThat(agent.getCumulativeRealizedPnlUsdt()).isEqualByComparingTo("5");
        assertThat(agent.getActiveContractSize()).isEqualByComparingTo("10");
        assertThat(agent.getActiveMarginUsdt()).isEqualByComparingTo("80");
    }

    @Test
    void tp2AddsItsOwnNetPnlAndAccountsForItsMakerRebate() {
        service.configurePositionRepositories(trades, legs);
        var tp2 = new SingleSymbolProtectionLeg(11L, "Q", 1);
        tp2.confirmedFill = new BigDecimal("3");
        tp2.averageFillPrice = new BigDecimal("104");
        tp2.signedFeeUsdt = new BigDecimal("0.1");
        when(legs.findByTradeIdOrderByGenerationAsc(11L)).thenReturn(List.of(tp1(), tp2));
        // TP2 adds 12 gross + 0.1 rebate - 0.3 entry fee.
        assertPosition(detail(), "24.2000", "124.2000", "3", "24");
    }

    @Test
    void incompleteFeesStillReduceSizeAndUnconfirmedLegsAreIgnored() {
        service.configurePositionRepositories(trades, legs);
        var pendingFee = new SingleSymbolProtectionLeg(11L, "Q", 1);
        pendingFee.confirmedFill = BigDecimal.ONE;
        pendingFee.averageFillPrice = new BigDecimal("104");
        var unconfirmed = new SingleSymbolProtectionLeg(11L, "T", 1);
        unconfirmed.confirmedFill = null;
        when(legs.findByTradeIdOrderByGenerationAsc(11L)).thenReturn(List.of(tp1(), pendingFee, unconfirmed));
        assertPosition(detail(), "12.4000", "112.4000", "5", "40");
    }

    @Test
    void settledTradeReplacesThePartialAmountEvenWhenConfirmedLegsRemainStored() {
        service.configurePositionRepositories(trades, legs);
        when(legs.findByTradeIdOrderByGenerationAsc(11L)).thenReturn(List.of(tp1()));
        assertPosition(detail(), "12.4000", "112.4000", "6", "48");
        trade.setStatus("CLOSED");
        agent.setCumulativeRealizedPnlUsdt(new BigDecimal("25"));
        agent.clearActivePosition();
        TradingAgentView settled = detail();
        assertThat(settled.cumulativeRealizedPnlUsdt()).isEqualTo("25.0000");
        assertThat(settled.currentEquityUsdt()).isEqualTo("125.0000");
        assertThat(settled.activeContractSize()).isNull();
        assertThat(settled.activeMarginUsdt()).isNull();
    }

    @Test
    void closedTradeIsExcludedEvenWithAnActiveSide() {
        service.configurePositionRepositories(trades, legs);
        trade.setStatus("CLOSED");
        assertPosition(detail(), "5.0000", "105.0000", "10", "80");
        verifyNoInteractions(legs);
    }

    @Test
    void fiveArgumentConstructorPreservesTheStoredValuesWithoutRepositories() {
        assertPosition(detail(), "5.0000", "105.0000", "10", "80");
        verifyNoInteractions(trades, legs);
    }

    private TradingAgentView detail() {
        return AuthUserContext.callAs("alice", () -> service.getForCurrentUser(7L));
    }

    private SingleSymbolProtectionLeg tp1() {
        var leg = new SingleSymbolProtectionLeg(11L, "P", 1);
        leg.confirmedFill = new BigDecimal("4");
        leg.averageFillPrice = new BigDecimal("102");
        leg.signedFeeUsdt = new BigDecimal("-0.2");
        return leg;
    }

    private static void assertPosition(TradingAgentView view, String pnl, String equity, String size, String margin) {
        assertThat(view.cumulativeRealizedPnlUsdt()).isEqualTo(pnl);
        assertThat(view.currentEquityUsdt()).isEqualTo(equity);
        assertThat(view.activeContractSize()).isEqualByComparingTo(size);
        assertThat(view.activeMarginUsdt()).isEqualByComparingTo(margin);
    }
}
