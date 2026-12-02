package com.example.quant.agent.platform;

import com.example.quant.auth.AuthUserContext;
import com.example.quant.crypto.OkxRestClient;
import com.example.quant.okxtrade.OkxRestOrderGateway;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class SingleSymbolExecutionFillServiceTest {
    final SingleSymbolExecutionFillRepository fills = mock(SingleSymbolExecutionFillRepository.class);
    final SingleSymbolProtectionLegRepository legs = mock(SingleSymbolProtectionLegRepository.class);
    final OkxRestOrderGateway gateway = mock(OkxRestOrderGateway.class);
    final SingleSymbolExecutionFillService service = new SingleSymbolExecutionFillService(fills,
            mock(SingleSymbolTradeRecordRepository.class), legs, gateway);
    final SingleSymbolTradeRecordEntity trade = new SingleSymbolTradeRecordEntity();
    final List<SingleSymbolExecutionFill> database = new ArrayList<>();
    static final String SYMBOL = "BTC-USDT-SWAP";

    @BeforeEach void setup() {
        trade.setId(42L);
        trade.setExchangeMode("DEMO");
        when(gateway.tradingMode()).thenReturn(com.example.quant.config.TradingMode.DEMO);
        trade.setUserName("alice");
        trade.setDirection("LONG");
        trade.setSymbol(SYMBOL);
        trade.setOrderId("entry");
        trade.setReferenceEntryPrice(BigDecimal.valueOf(100));
        trade.setContractSize(BigDecimal.valueOf(3));
        trade.setStatus("CLOSED");
        trade.setExitPolicyJson("{}");
        when(fills.findByTradeRecordIdInOrderByExecutedAtAscIdAsc(List.of(42L))).thenAnswer(c -> List.copyOf(database));
        when(fills.saveAllAndFlush(anyList())).thenAnswer(c -> {
            List<SingleSymbolExecutionFill> rows = c.getArgument(0);
            database.addAll(rows);
            return rows;
        });
    }

    private ObjectNode fill(String order, String id, String side, String price, String quantity, String fee) {
        return ExitPolicy.JSON.createObjectNode().put("instId", SYMBOL).put("ordId", order).put("tradeId", id)
                .put("posSide", "net").put("side", side).put("fillPx", price).put("fillSz", quantity)
                .put("fee", fee).put("feeCcy", "USDT").put("fillTime", "1760000000123").put("ts", "1760000009999");
    }

    private ObjectNode reply(JsonNode... rows) {
        var reply = ExitPolicy.JSON.createObjectNode().put("code", "0");
        reply.putArray("data").addAll(List.of(rows));
        return reply;
    }

    boolean refresh() { return AuthUserContext.callAs("alice", () -> service.reconcile(trade, 0)); }

    @Test void reconcilesCompleteOrdersOnceAcrossEntryMakerAndMultipleAlgoChildren() {
        var maker = new SingleSymbolProtectionLeg(42L, "P", 1);
        maker.exchangeOrderId = "maker";
        maker.orderType = "post_only";
        maker.confirmedFill = BigDecimal.ONE;
        maker.referencePrice = BigDecimal.valueOf(102);
        var stop = new SingleSymbolProtectionLeg(42L, "S", 1);
        stop.exchangeOrderId = "parentAlgo";
        stop.orderType = "conditional";
        stop.confirmedFill = BigDecimal.valueOf(2);
        stop.referencePrice = BigDecimal.valueOf(100);
        stop.childOrderIds = "child1,child2";
        stop.childFillSizes = "{\"child1\":\"1\",\"child2\":\"1\"}";
        when(legs.findByTradeIdOrderByGenerationAsc(42L)).thenReturn(List.of(maker, stop));
        var a = fill("entry", "111", "buy", "101", "2", "-0.01");
        var b = fill("entry", "112", "buy", "100", "1", "-0.005");
        when(gateway.executionFillsForBoundAccount(SYMBOL, "entry")).thenReturn(reply(b,a,a));
        when(gateway.executionFillsForBoundAccount(SYMBOL, "maker")).thenReturn(reply(fill("maker", "201", "sell", "103", "1", "0.005")));
        when(gateway.executionFillsForBoundAccount(SYMBOL, "child1")).thenReturn(reply(fill("child1", "301", "sell", "99", "1", "-0.01")));
        when(gateway.executionFillsForBoundAccount(SYMBOL, "child2")).thenReturn(reply(), reply(fill("child2", "302", "sell", "98", "1", "-0.01")));
        assertThat(refresh()).isFalse();
        assertThat(database).hasSize(4);
        assertThat(refresh()).isTrue();
        assertThat(database).hasSize(5);
        clearInvocations(gateway);
        assertThat(refresh()).isTrue();
        service.populate(List.of(trade));
        verify(gateway, never()).executionFillsForBoundAccount(anyString(),anyString());
        assertThat(trade.getExecutionFills()).hasSize(5);
        var child = database.stream().filter(f -> "301".equals(f.getExchangeTradeId())).findFirst().orElseThrow();
        assertThat(child.getExecutedAt()).isEqualTo(Instant.ofEpochMilli(1760000000123L));
        assertThat(child.getTriggerPrice()).isEqualByComparingTo("100");
        assertThat(child.getAdverseSlippagePct()).isEqualByComparingTo("1");
        var rebate = database.stream().filter(f -> "201".equals(f.getExchangeTradeId())).findFirst().orElseThrow();
        assertThat(rebate.getSignedFee()).isEqualByComparingTo("0.005");
        assertThat(rebate.getAdverseSlippagePct()).isNegative();
        assertThat(rebate.getTriggerPrice()).isNull();
    }

    @Test void rejectsForeignMismatchedDuplicateOrIncompleteExecutionsWithoutInventingAFeeOrTime() {
        var a = fill("entry", "1", "buy", "100", "3", "-0.01");
        var noTime = a.deepCopy();
        noTime.remove("fillTime");
        when(gateway.executionFillsForBoundAccount(SYMBOL, "entry")).thenReturn(reply(a.deepCopy().put("ordId", "foreign")),
                reply(a, a.deepCopy().put("fee", "0")), reply(noTime), reply(a.deepCopy().put("fee", "")));
        assertThatThrownBy(() -> AuthUserContext.callAs("bob", () -> service.reconcile(trade, 0))).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(gateway);
        for (int i = 0; i < 4; i++) assertThat(refresh()).isFalse();
        assertThat(database).isEmpty();
    }

    @Test void laterPartialEntryAppendsOnlyNewExecutionAndKeepsExistingReference() {
        trade.setDirection("SHORT");
        trade.setStatus("OPEN");
        trade.setContractSize(BigDecimal.ONE);
        var a = fill("entry", "1", "sell", "99", "1", "-0.2").put("feeCcy", "USDC");
        var b = fill("entry", "2", "sell", "101", "1", "-0.3");
        when(gateway.executionFillsForBoundAccount(SYMBOL,"entry")).thenReturn(reply(a),reply(a,b));
        assertThat(refresh()).isFalse();
        trade.setContractSize(BigDecimal.valueOf(2));
        assertThat(refresh()).isFalse();
        assertThat(database).hasSize(2);
        assertThat(database.get(0).getFeeCurrency()).isEqualTo("USDC");
        assertThat(database.get(0).getAdverseSlippagePct()).isEqualByComparingTo("1");
    }

    @Test void archivedDemoFillsCannotBeQueriedInLiveMode() {
        when(gateway.tradingMode()).thenReturn(com.example.quant.config.TradingMode.LIVE);
        assertThatThrownBy(this::refresh).hasMessageContaining("EXCHANGE_MODE_MISMATCH");
        verify(gateway, never()).executionFillsForBoundAccount(anyString(), anyString());
    }

    @Test void historyReadUsesBoundOwnerOnEveryPageAndDeduplicatesCursorOverlap() {
        var client = mock(OkxRestClient.class);
        var rest = new OkxRestOrderGateway(client);
        String path = "/api/v5/trade/fills-history?instType=SWAP&instId=" + SYMBOL + "&ordId=entry";
        var first = reply();
        var array = first.withArray("data");
        for (int i = 100; i >= 1; i--) array.add(fill("entry", Integer.toString(i), "buy","100","1","-0.01").put("billId", "bill" + i));
        var next = reply(array.get(99), fill("entry", "0", "buy","100","1","-0.01").put("billId","earlier"));
        when(client.privateGetForBoundAccount(path)).thenReturn(first);
        when(client.privateGetForBoundAccount(path + "&after=bill1")).thenReturn(next);
        assertThat(rest.executionFillsForBoundAccount(SYMBOL,"entry").path("data").size()).isEqualTo(101);
        verify(client, never()).privateGet(anyString());
    }
}
