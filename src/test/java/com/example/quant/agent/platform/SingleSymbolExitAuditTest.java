package com.example.quant.agent.platform;

import static org.assertj.core.api.Assertions.assertThat;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

class SingleSymbolExitAuditTest {
    private static BigDecimal n(String text) { return new BigDecimal(text); }

    @Test void accountOwnedOrderLabelPreservesTheExistingFlatResponse() {
        var orders = org.mockito.Mockito.mock(SingleSymbolProtectionLegRepository.class);
        var maker = new SingleSymbolProtectionLeg(17L,"P",1);
        maker.clientId = "maker-17";
        org.mockito.Mockito.when(orders.currentOwned("alice", List.of("maker-17"))).thenReturn(List.of(maker));
        var view = new com.example.quant.okxtrade.OkxCurrentOrderView("BTC-USDT-SWAP","234",null,
                "maker-17",null,"EXIT","sell","long","post_only",true,n("3"),null,n("101"),null,null,"live",null,null);
        var audit = new SingleSymbolExitAudit(orders,null);
        var json = new com.fasterxml.jackson.databind.ObjectMapper().valueToTree(audit.labelOrders("alice",List.of(view))).get(0);
        assertThat(json.path("ordId").asText()).isEqualTo("234");
        assertThat(json.path("reduceOnly").asBoolean()).isTrue();
        assertThat(json.path("exitLevel").asText()).isEqualTo("TP1");
        assertThat(json.path("strategyTradeId").asLong()).isEqualTo(17);
        assertThat(audit.labelOrders("bob",List.of(view)).get(0).exitLevel()).isNull();
    }

    @Test void theoryUsesTargetForMakerAndLastConfirmedTriggerForStopAndAccountsOnlyMatchingSize() {
        var trade = new SingleSymbolTradeRecordEntity();
        trade.setDirection("LONG");
        trade.setEntryPrice(n("100")); trade.setContractSize(n("100"));
        trade.setInitialNotionalUsdt(n("10000")); trade.setActualEntryFeeUsdt(n("5"));
        trade.setExitPolicyJson(new ExitPolicyResolver().resolve(new TradingAgentEntity(), "BTC-USDT-SWAP").toJson());
        var maker = new SingleSymbolProtectionLeg(1L, "P", 1);
        maker.confirmedFill = n("30"); maker.averageFillPrice = n("101.1"); maker.signedFeeUsdt = n("0.2");
        maker.targetPrice = n("101"); maker.referencePrice = n("101"); maker.requestedPrice = n("101.1");
        var stop = new SingleSymbolProtectionLeg(1L, "A", 1);
        stop.confirmedFill = n("70"); stop.referencePrice = n("100.15"); stop.targetPrice = n("99");
        assertThat(SingleSymbolExitAudit.execution(trade,maker).netPnlUsdt()).isEqualByComparingTo("31.70");
        assertThat(SingleSymbolExitAudit.execution(trade,maker).adverseSlippagePct()).isNegative();
        assertThat(SingleSymbolExitAudit.theoreticalNet(trade,List.of(maker,stop))).isEqualByComparingTo("28.50");
        stop.confirmedFill = n("69");
        assertThat(SingleSymbolExitAudit.theoreticalNet(trade,List.of(maker,stop))).isNull();
    }
}
