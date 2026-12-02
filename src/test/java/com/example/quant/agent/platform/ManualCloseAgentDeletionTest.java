package com.example.quant.agent.platform;

import com.example.quant.account.ClosePositionRecordEntity;
import com.example.quant.account.ClosePositionRecordRepository;
import com.example.quant.account.PositionSnapshotService;
import com.example.quant.okxtrade.OkxCurrentOrderService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class ManualCloseAgentDeletionTest {
    @Autowired TradingAgentRepository agents;
    @Autowired SingleSymbolTradeRecordRepository trades;
    @Autowired SingleSymbolProtectionLegRepository legs;
    @Autowired ClosePositionRecordRepository closes;
    @Autowired DataSource dataSource;

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void deletingFlatAgentReleasesBindingAndPreservesSettledOrOutstandingLedgers(boolean pendingSettlement) {
        String symbol = "INJ-USDT-SWAP", owner = "manual-delete-test";
        Instant opened = Instant.parse("2026-11-30T08:04:21Z");
        var agent = new TradingAgentEntity();
        agent.setUserName(owner);
        agent.setName("manual test");
        agent.setCreatedAt(opened);
        agent.setUpdatedAt(opened);
        agent.setMode(TradingAgentMode.SINGLE_SYMBOL);
        agent.setRunMode(TradingAgentRunMode.AUTO);
        agent.setActiveSymbol(symbol);
        agents.saveAndFlush(agent);

        BigDecimal size = new BigDecimal("22905");
        var trade = new SingleSymbolTradeRecordEntity();
        trade.setAgentId(agent.getId());
        trade.setUserName(owner);
        trade.setSymbol(symbol);
        trade.setDirection("LONG");
        trade.setOrderId("entry1");
        trade.setStatus(pendingSettlement ? "OPEN" : "CLOSED");
        trade.setProtectionStatus("RETIRED");
        trade.setEntryPrice(new BigDecimal("5.99"));
        trade.setMarginUsdt(BigDecimal.TEN);
        trade.setContractSize(size);
        trade.setLeverage(1);
        trade.setOpenedAt(opened);
        if (!pendingSettlement) trade.setClosedAt(opened.plusSeconds(1800));
        trades.saveAndFlush(trade);

        var receipt = new ClosePositionRecordEntity();
        receipt.setUserName(owner);
        receipt.setInstId(symbol);
        receipt.setPosSide("long");
        receipt.setMarginMode("isolated");
        receipt.setSource("MANUAL");
        receipt.setStatus("CLOSE_SUBMITTED");
        receipt.setPnlCompleteness("PARTIAL");
        receipt.setCreatedAt(opened.plusSeconds(1700));
        receipt.setUpdatedAt(receipt.getCreatedAt());
        receipt.setCloseOrderId("close9");
        receipt.setCloseClOrdId("client9");
        closes.saveAndFlush(receipt);

        var orders = mock(OkxCurrentOrderService.class);
        var positions = mock(PositionSnapshotService.class);
        when(orders.orderDetail(symbol, "close9", "client9")).thenReturn(
                new OkxCurrentOrderService.OrderDetail("close9", "client9", "filled", size, size, null, trade.getClosedAt()));
        when(positions.verifiedPositions()).thenReturn(List.of());
        var mapper = new ObjectMapper();
        var service = new TradingAgentService(agents, null, null, null, mapper);
        var engine = mock(SingleSymbolRealtimeTradingEngine.class);
        when(engine.verifyRetiredForDelete(agent, symbol)).thenReturn("DEMO");
        ReflectionTestUtils.setField(service, "singleSymbolManualClose", new SingleSymbolManualClose(
                new SingleSymbolAccountLock(dataSource), agents, trades, legs, closes, positions,
                engine, mapper, orders));
        service.deleteForUser(owner, agent.getId());
        agents.flush();
        assertThat(agents.findByIdAndUserName(agent.getId(), owner)).isEmpty();
        assertThat(agents.findByUserNameOrderByUpdatedAtDesc(owner)).isEmpty();
        assertThat(agents.countByUserName(owner)).isZero();
        assertThat(agents.findByUserNameAndActiveSymbol(owner, symbol)).isEmpty();
        if (pendingSettlement) {
            assertThat(agents.findById(agent.getId())).isPresent();
            assertThat(agents.findByArchivedAtIsNotNullAndActivePositionSideIsNotNull())
                    .extracting(TradingAgentEntity::getId).contains(agent.getId());
            assertThat(trades.findById(trade.getId())).get().extracting(SingleSymbolTradeRecordEntity::getStatus).isEqualTo("OPEN");
        } else {
            assertThat(agents.findById(agent.getId())).isEmpty();
        }
        assertThat(trades.findById(trade.getId())).isPresent();
        assertThat(closes.findById(receipt.getId())).get().extracting(ClosePositionRecordEntity::getPnlCompleteness)
                .isEqualTo("PARTIAL");
        assertThat(closes.findOwnersWithStatusIn(List.of("CLOSE_SUBMITTED"))).contains(owner);
    }
}
