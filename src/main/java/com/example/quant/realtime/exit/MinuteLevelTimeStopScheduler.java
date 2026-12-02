package com.example.quant.realtime.exit;

import com.example.quant.account.PositionCloseService;
import com.example.quant.auth.AuthUserContext;
import com.example.quant.observability.QuantObservabilityService;
import jakarta.annotation.PreDestroy;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

/**
 * P6 分钟级时间止损调度器：
 * <ul>
 *   <li>以 DB {@code position_time_stop.expire_at} 为唯一真相源，进程重启后自动恢复所有 {@code ARMED} 任务</li>
 *   <li>使用独立 {@link ScheduledExecutorService} 精确触发，同时保留 30s {@code AutoTradeRecoveryTask} 兜底</li>
 *   <li>到期先撤关联条件单，再使用确定性 {@code MAXC} clOrdId 平仓，无残留条件单</li>
 * </ul>
 */
@Service
public class MinuteLevelTimeStopScheduler {
    private static final Logger log = LoggerFactory.getLogger(MinuteLevelTimeStopScheduler.class);

    @FunctionalInterface
    public interface TimeStopCloseExecutor {
        boolean cancelAlgosAndClose(PositionTimeStopEntity entity);
    }

    private final PositionTimeStopRepository repository;
    private final PositionCloseService positionCloseService;
    private final QuantObservabilityService observabilityService;
    private final ScheduledExecutorService executor = Executors.newScheduledThreadPool(2, r -> {
        Thread t = new Thread(r, "time-stop-scheduler");
        t.setDaemon(true);
        return t;
    });
    private final Map<String, ScheduledFuture<?>> scheduledFutures = new ConcurrentHashMap<>();
    private volatile TimeStopCloseExecutor customExecutor;

    @Autowired
    public MinuteLevelTimeStopScheduler(
            PositionTimeStopRepository repository,
            @Autowired(required = false) PositionCloseService positionCloseService,
            @Autowired(required = false) QuantObservabilityService observabilityService
    ) {
        this.repository = repository;
        this.positionCloseService = positionCloseService;
        this.observabilityService = observabilityService;
    }

    void setCustomExecutor(TimeStopCloseExecutor customExecutor) {
        this.customExecutor = customExecutor;
    }

    @EventListener(ApplicationReadyEvent.class)
    public int recoverArmedTimersOnStartup() {
        List<PositionTimeStopEntity> armed = repository.findByStatusOrderByExpireAtAsc("ARMED");
        Instant now = Instant.now();
        for (PositionTimeStopEntity entity : armed) {
            scheduleInMemory(entity, now);
        }
        if (!armed.isEmpty()) {
            log.info("Recovered {} armed minute-level time-stop timers from DB", armed.size());
        }
        return armed.size();
    }

    public PositionTimeStopEntity arm(String orderId, String userName, Long agentId,
                                      String symbol, String posSide, Instant expireAt) {
        Instant now = Instant.now();
        PositionTimeStopEntity entity = repository.findByOrderId(orderId)
                .orElseGet(PositionTimeStopEntity::new);
        if (entity.getCreatedAt() == null) {
            entity.setCreatedAt(now);
        }
        entity.setOrderId(orderId);
        entity.setUserName(userName);
        entity.setAgentId(agentId);
        entity.setSymbol(symbol);
        entity.setPosSide(posSide == null ? "net" : posSide);
        entity.setExpireAt(expireAt);
        entity.setStatus("ARMED");
        entity.setCloseClOrdId(deterministicCloseClOrdId(orderId));
        entity.setUpdatedAt(now);
        PositionTimeStopEntity saved = repository.save(entity);
        scheduleInMemory(saved, now);
        return saved;
    }

    public void cancel(String orderId) {
        ScheduledFuture<?> future = scheduledFutures.remove(orderId);
        if (future != null) {
            future.cancel(false);
        }
        repository.findByOrderId(orderId).ifPresent(entity -> {
            if ("ARMED".equals(entity.getStatus())) {
                entity.setStatus("CANCELLED");
                entity.setUpdatedAt(Instant.now());
                repository.save(entity);
            }
        });
    }

    boolean triggerNow(String orderId) {
        scheduledFutures.remove(orderId);
        PositionTimeStopEntity entity = repository.findByOrderId(orderId).orElse(null);
        if (entity == null || !"ARMED".equals(entity.getStatus())) {
            return false;
        }
        boolean closed;
        if (customExecutor != null) {
            closed = customExecutor.cancelAlgosAndClose(entity);
        } else if (positionCloseService != null) {
            try {
                AuthUserContext.runAs(entity.getUserName(), () ->
                        positionCloseService.closePosition(entity.getSymbol(), entity.getPosSide(), null));
                closed = true;
            } catch (RuntimeException ex) {
                log.warn("Time-stop close failed orderId={} symbol={}: {}",
                        orderId, entity.getSymbol(), ex.getMessage());
                closed = false;
            }
        } else {
            closed = false;
        }
        if (closed) {
            Instant now = Instant.now();
            entity.setStatus("TRIGGERED");
            entity.setUpdatedAt(now);
            repository.save(entity);
            if (observabilityService != null) {
                long holdSec = Duration.between(entity.getCreatedAt(), now).getSeconds();
                observabilityService.recordOrderExit(orderId, "TIME_STOP_EXPIRED", null, null, null, holdSec);
            }
        }
        return closed;
    }

    private void scheduleInMemory(PositionTimeStopEntity entity, Instant now) {
        ScheduledFuture<?> prev = scheduledFutures.remove(entity.getOrderId());
        if (prev != null) {
            prev.cancel(false);
        }
        long delayMs = Math.max(0L, Duration.between(now, entity.getExpireAt()).toMillis());
        ScheduledFuture<?> future = executor.schedule(
                () -> triggerNow(entity.getOrderId()), delayMs, TimeUnit.MILLISECONDS);
        scheduledFutures.put(entity.getOrderId(), future);
    }

    public static String deterministicCloseClOrdId(String orderId) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(("TIME_STOP:" + orderId).getBytes(StandardCharsets.UTF_8));
            return "MAXC" + HexFormat.of().formatHex(digest).substring(0, 24);
        } catch (Exception ex) {
            return "MAXC" + Math.abs(orderId.hashCode());
        }
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
    }
}
