package com.example.quant.config;

import java.math.BigDecimal;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.BindHandler;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.handler.NoUnboundElementsBindHandler;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
class P0ConfigAndSchedulingTest {

    @Autowired
    private AgentProperties agentProperties;

    @Autowired
    private TaskScheduler taskScheduler;

    @Test
    void coingeckoAndDerivativesBindUnderProviders() {
        AgentProperties.Providers providers = agentProperties.selection().providers();
        assertTrue(providers.getCoingecko().isEnabled());
        assertEquals("DEMO", providers.getCoingecko().getApiMode());
        assertEquals(20, providers.getCoingecko().getRateLimitPerMinute());
        assertTrue(providers.derivatives().openInterestEnabled());
        assertTrue(providers.derivatives().fundingEnabled());
        assertEquals(0, new BigDecimal("0.0030").compareTo(providers.derivatives().extremeFundingRate()));
    }

    @Test
    void unknownNestedPropertyUnderBreakoutFailsStrictBinding() {
        MapConfigurationPropertySource source = new MapConfigurationPropertySource(Map.of(
                "quant.agent.selection.breakout.coingecko.enabled", "true"
        ));
        Binder binder = new Binder(source);
        assertThrows(BindException.class, () ->
                binder.bind("quant.agent", Bindable.of(AgentProperties.class),
                        new NoUnboundElementsBindHandler(BindHandler.DEFAULT)));
    }

    @Test
    void schedulerHasAtLeastSixThreadsAndDoesNotBlockHeartbeatDuringLongScan() throws Exception {
        ThreadPoolTaskScheduler poolScheduler = assertInstanceOf(ThreadPoolTaskScheduler.class, taskScheduler);
        assertTrue(poolScheduler.getPoolSize() >= SchedulingConfig.MIN_POOL_SIZE);

        CountDownLatch scanStarted = new CountDownLatch(1);
        CountDownLatch releaseScan = new CountDownLatch(1);
        CountDownLatch heartbeatDone = new CountDownLatch(1);
        AtomicBoolean heartbeatRanWhileScanBlocked = new AtomicBoolean(false);

        poolScheduler.submit(() -> {
            scanStarted.countDown();
            try {
                releaseScan.await(3, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        });
        assertTrue(scanStarted.await(2, TimeUnit.SECONDS));

        poolScheduler.submit(() -> {
            heartbeatRanWhileScanBlocked.set(true);
            heartbeatDone.countDown();
        });

        assertTrue(heartbeatDone.await(2, TimeUnit.SECONDS));
        assertTrue(heartbeatRanWhileScanBlocked.get());
        releaseScan.countDown();
    }
}
