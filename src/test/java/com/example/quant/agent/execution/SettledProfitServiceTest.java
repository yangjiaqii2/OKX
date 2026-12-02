package com.example.quant.agent.execution;

import com.example.quant.account.ClosePositionRecordEntity;
import com.example.quant.account.ClosePositionRecordRepository;
import com.example.quant.agent.platform.SingleSymbolTradeRecordEntity;
import com.example.quant.agent.platform.SingleSymbolTradeRecordRepository;
import com.example.quant.auth.AuthUserContext;
import com.example.quant.ledger.TradeFillEntity;
import com.example.quant.ledger.TradeFillRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest(showSql = false, properties = "spring.datasource.url=jdbc:h2:mem:settled_profit;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
class SettledProfitServiceTest {
    @Autowired SingleSymbolTradeRecordRepository fixed;
    @Autowired ClosePositionRecordRepository closes;
    @Autowired TradeFillRepository fills;

    private static final String SYMBOL = "BTC-USDT-SWAP";
    private static final Instant BEFORE = Instant.parse("2026-10-31T15:59:59Z");
    private static final Instant AFTER = BEFORE.plusSeconds(1);

    @Test
    void aggregatesFullOwnedExchangeHistoryByShanghaiSettlementDateAfterAgentDeletion() {
        var service = new SettledProfitService(fixed, closes, fills);
        for (int i = 0; i <= 500; i++) fixed("alice", "order-" + i, BEFORE);
        fixed("alice", "PAPER-9", AFTER);
        fixed("bob", "order-501", BEFORE);
        var manualFixed = receipt("alice", null, "exit-fixed", AFTER);
        manualFixed.setSingleSymbolAgentId(100L);
        closes.save(manualFixed);

        // An adopted manual exit can occur on the next Shanghai day; its anonymous fill, duplicate
        // receipt, and fixed-symbol round trip must each contribute only once.
        closes.save(receipt("alice", null, "exit-scan", BEFORE));
        closes.save(receipt("alice", "p1", "exit-scan", BEFORE));
        fills.save(fill("p1", "entry-scan", "e1", "buy", "0", "-0.2", BEFORE));
        fills.save(fill(null, "exit-scan", "e2", "sell", "-10", "-0.1", AFTER));
        closes.save(receipt("alice", "overlap", "exit-copy", BEFORE));
        fills.save(fill("overlap", "order-500", "f1", "buy", "0", "-0.1", BEFORE));
        fills.save(fill("overlap", "exit-copy", "f2", "sell", "1", "-0.1", AFTER));

        var unknownFunding = receipt("alice", "unknown-funding", "exit-pending", AFTER);
        unknownFunding.setFundingFee(null);
        closes.save(unknownFunding);
        closes.save(receipt("alice", null, "external", BEFORE));

        var result = AuthUserContext.callAs("alice", service::summary);
        assertThat(result.dailyNetUsdt()).hasSize(2);
        assertThat(result.dailyNetUsdt().get(LocalDate.of(2026, 10, 31))).isEqualByComparingTo("501");
        assertThat(result.dailyNetUsdt().get(LocalDate.of(2026, 11, 1))).isEqualByComparingTo("-10.8");
        assertThat(result.totalNetUsdt()).isEqualByComparingTo("490.2");
        assertThat(result.awaitingSettlement()).isEqualTo(1);
        assertThat(AuthUserContext.callAs("bob", service::summary).totalNetUsdt()).isEqualByComparingTo("1");
    }

    @Test
    void emptyAndZeroProfitAreDistinctFromAnUnauthenticatedRequest() {
        var service = new SettledProfitService(fixed, closes, fills);
        assertThatThrownBy(service::summary).isInstanceOf(ResponseStatusException.class);
        assertThat(AuthUserContext.callAs("new-owner", service::summary).totalNetUsdt()).isZero();
        fixed("today-owner", "today-order", Instant.now());
        assertThat(AuthUserContext.callAs("today-owner", service::summary).todayNetUsdt()).isEqualByComparingTo("1");
    }

    private void fixed(String owner, String order, Instant time) {
        var trade = new SingleSymbolTradeRecordEntity();
        trade.setAgentId(100L); // History has no dependency on an extant agent.
        trade.setUserName(owner);
        trade.setSymbol(SYMBOL);
        trade.setOrderId(order);
        trade.setDirection("LONG");
        trade.setStatus("CLOSED");
        trade.setOpenedAt(time.minusSeconds(60));
        trade.setClosedAt(time);
        trade.setContractSize(BigDecimal.ONE);
        trade.setEntryPrice(BigDecimal.TEN);
        trade.setMarginUsdt(BigDecimal.ONE);
        trade.setRealizedPnlUsdt(BigDecimal.ONE);
        fixed.save(trade);
    }

    private static ClosePositionRecordEntity receipt(String owner, String pending, String order, Instant time) {
        var receipt = new ClosePositionRecordEntity();
        receipt.setUserName(owner);
        receipt.setInstId(SYMBOL);
        receipt.setPendingOrderId(pending);
        receipt.setCloseOrderId(order);
        receipt.setFundingFee(new BigDecimal("-0.5"));
        receipt.setSize(BigDecimal.ONE);
        receipt.setStatus("CLOSED");
        receipt.setPnlCompleteness("COMPLETE");
        receipt.setSource("MANUAL");
        receipt.setCreatedAt(time);
        receipt.setUpdatedAt(time);
        return receipt;
    }

    private static TradeFillEntity fill(String pending, String order, String tradeId, String side,
                                        String gross, String fee, Instant time) {
        var fill = new TradeFillEntity();
        fill.setUserName("alice");
        fill.setInstId(SYMBOL);
        fill.setPendingOrderId(pending);
        fill.setOrdId(order);
        fill.setTradeId(tradeId);
        fill.setSide(side);
        fill.setFeeCurrency("USDT");
        fill.setFillTime(time);
        fill.setFillSize(BigDecimal.ONE);
        fill.setFillPnl(new BigDecimal(gross));
        fill.setFee(new BigDecimal(fee));
        return fill;
    }
}
