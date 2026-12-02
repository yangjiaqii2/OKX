package com.example.quant.realtime.exit;

import com.example.quant.agent.platform.TradingAgentEntity;
import com.example.quant.crypto.OkxSigner;
import com.example.quant.realtime.ws.OkxBusinessAlgoWebSocketProtocol;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
class P6ExitAndTimeStopTest {

    @Autowired
    private MinuteLevelTimeStopScheduler timeStopScheduler;

    @Autowired
    private PositionTimeStopRepository timeStopRepository;

    @Test
    void singleSymbolExitPlannerUsesAgentParamsAndCollapsesSmallSizeToOneTpLeg() {
        TradingAgentEntity agent = new TradingAgentEntity();
        agent.setSlPct(new BigDecimal("1.0"));
        agent.setTpPct(new BigDecimal("2.0"));
        agent.setMaxHoldMinutes(12);

        // Large size -> splits into 2 TP legs
        var twoLeg = SingleSymbolExitPlanner.plan(
                agent, "LONG", new BigDecimal("100"), null,
                new BigDecimal("10"), new BigDecimal("1"), true);
        assertEquals(0, new BigDecimal("99").compareTo(twoLeg.stopLossPrice()));
        assertEquals(2, twoLeg.takeProfitLegs().size());
        assertEquals(12, twoLeg.maxHoldMinutes());

        // Small size (1 contract with minSize=1) -> collapses to 1 TP leg (no TP1_MIN_SIZE_UNEXPRESSIBLE)
        var oneLeg = SingleSymbolExitPlanner.plan(
                agent, "LONG", new BigDecimal("100"), null,
                new BigDecimal("1"), new BigDecimal("1"), true);
        assertEquals(1, oneLeg.takeProfitLegs().size());
        assertEquals(0, new BigDecimal("102").compareTo(oneLeg.takeProfitLegs().get(0).price()));
    }

    @Test
    void timeStopRecoversFromDbAfterRestartAndTriggersDeterministicClose() throws Exception {
        String orderId = "p6-ord-" + UUID.randomUUID().toString().substring(0, 8);
        CountDownLatch closedLatch = new CountDownLatch(1);
        List<String> closeIds = new ArrayList<>();
        timeStopScheduler.setCustomExecutor(entity -> {
            closeIds.add(entity.getCloseClOrdId());
            closedLatch.countDown();
            return true;
        });

        // Simulate row persisted before crash with expireAt already in the past
        PositionTimeStopEntity row = new PositionTimeStopEntity();
        row.setOrderId(orderId);
        row.setUserName("alice");
        row.setAgentId(9L);
        row.setSymbol("BTC-USDT-SWAP");
        row.setPosSide("long");
        row.setExpireAt(Instant.now().minusSeconds(1));
        row.setStatus("ARMED");
        row.setCloseClOrdId(MinuteLevelTimeStopScheduler.deterministicCloseClOrdId(orderId));
        row.setCreatedAt(Instant.now().minusSeconds(60));
        row.setUpdatedAt(Instant.now().minusSeconds(60));
        timeStopRepository.save(row);

        int recovered = timeStopScheduler.recoverArmedTimersOnStartup();
        assertTrue(recovered >= 1);
        assertTrue(closedLatch.await(3, TimeUnit.SECONDS));
        assertEquals(1, closeIds.size());
        assertTrue(closeIds.get(0).startsWith("MAXC"));

        // Wait briefly for scheduler thread to commit TRIGGERED status after customExecutor returns
        long deadline = System.currentTimeMillis() + 2000L;
        PositionTimeStopEntity updated = timeStopRepository.findByOrderId(orderId).orElseThrow();
        while (!"TRIGGERED".equals(updated.getStatus()) && System.currentTimeMillis() < deadline) {
            Thread.sleep(10L);
            updated = timeStopRepository.findByOrderId(orderId).orElseThrow();
        }
        assertEquals("TRIGGERED", updated.getStatus());
    }

    @Test
    void businessOrdersAlgoProtocolParsesAndDispatchesUpdates() throws Exception {
        OkxBusinessAlgoWebSocketProtocol protocol = new OkxBusinessAlgoWebSocketProtocol(
                new ObjectMapper(), new OkxSigner());
        List<OkxBusinessAlgoWebSocketProtocol.AlgoOrderUpdate> updates = new ArrayList<>();
        protocol.addListener(updates::add);

        String sub = protocol.buildSubscribeOrdersAlgoMessage();
        assertTrue(sub.contains("orders-algo"));

        int parsed = protocol.handleMessage("""
                {"arg":{"channel":"orders-algo","instType":"SWAP"},
                 "data":[{"algoId":"12345","algoClOrdId":"qa123sl","instId":"BTC-USDT-SWAP","state":"effective","ordId":"999"}]}
                """);
        assertEquals(1, parsed);
        assertEquals("effective", updates.get(0).state());
        assertEquals("BTC-USDT-SWAP", updates.get(0).instId());
    }
}
