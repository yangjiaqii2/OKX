package com.example.quant.agent.platform;

import com.example.quant.okxtrade.OkxOrderGateway;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class SingleSymbolExitRetryPersistenceTest {
    @Autowired SingleSymbolProtectionLegRepository legs;
    @Autowired EntityManager entityManager;

    @Test void lostAmendAckSurvivesPersistenceReloadAndExactReadbackClearsRetry() {
        var trade = new SingleSymbolTradeRecordEntity();
        trade.setId(10300021L);
        trade.setDirection("LONG"); trade.setUserName("owner"); trade.setSymbol("X-USDT-SWAP");
        var leg = new SingleSymbolProtectionLeg(trade.getId(),"S",1);
        leg.orderType = "conditional";
        legs.saveAndFlush(leg);
        var json = new ObjectMapper();
        var entry = json.createObjectNode().put("posSide","net").put("clOrdId","SS7");
        var stop = json.createObjectNode().put("algoClOrdId",leg.clientId).put("algoId","789").put("instId",trade.getSymbol())
                .put("side","sell").put("posSide","net").put("slOrdPx","-1").put("slTriggerPxType","mark")
                .put("slTriggerPx","99").put("sz","100").put("state","live");
        var exchange = mock(OkxOrderGateway.class);
        when(exchange.amendAlgoOrder(any(),any())).thenThrow(new IllegalStateException("response lost"));
        var book = new SingleSymbolExitOrders(legs,exchange,trade,entry,List.of(stop));
        assertThatThrownBy(() -> book.amend("S",stop,new BigDecimal("90"),new BigDecimal("100")))
                .hasMessageContaining("response lost");
        entityManager.clear();
        var persisted = legs.findById(leg.clientId).orElseThrow();
        assertThat(persisted.amendAttempts).isOne();
        assertThat(persisted.amendError).isEqualTo("IllegalStateException");
        assertThat(persisted.amendRetryAt).isPositive();
        // A second process reading the same durable request must first wait for readback.
        persisted.amendRetryAt = System.currentTimeMillis() + 60_000;
        legs.saveAndFlush(persisted);
        entityManager.clear();
        var restored = new SingleSymbolExitOrders(legs,exchange,trade,entry,List.of(stop));
        restored.amend("S",stop,new BigDecimal("90"),new BigDecimal("100"));
        verify(exchange,times(1)).amendAlgoOrder(any(),any());
        stop.put("sz","90").put("slTriggerPx","100");
        new SingleSymbolExitOrders(legs,exchange,trade,entry,List.of(stop));
        entityManager.clear();
        var confirmed = legs.findById(leg.clientId).orElseThrow();
        assertThat(confirmed.amendAttempts).isZero();
        assertThat(confirmed.amendError).isNull();
        assertThat(confirmed.referencePrice).isEqualByComparingTo("100");
    }
}
