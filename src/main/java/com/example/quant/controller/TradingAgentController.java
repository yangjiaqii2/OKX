package com.example.quant.controller;

import com.example.quant.account.OkxCredentialStore;
import com.example.quant.account.PositionSnapshotService;
import com.example.quant.account.dto.PositionSummary;
import com.example.quant.agent.platform.AgentMemoryService;
import com.example.quant.agent.platform.DirectionSignalAuditService;
import com.example.quant.news.NewsDirectionGuard;
import java.time.Instant;
import com.example.quant.agent.platform.SaveAgentMemoryRequest;
import com.example.quant.agent.platform.SaveTradingAgentRequest;
import com.example.quant.agent.platform.SingleSymbolRealtimeTradingEngine;
import com.example.quant.agent.platform.SingleSymbolTradeRecordEntity;
import com.example.quant.agent.platform.SingleSymbolExitAudit;
import com.example.quant.agent.platform.SingleSymbolTradeRecordRepository;
import com.example.quant.agent.platform.TradingAgentMode;
import com.example.quant.agent.platform.TradingAgentOrchestrator;
import com.example.quant.agent.platform.TradingAgentService;
import com.example.quant.agent.platform.TradingAgentView;
import com.example.quant.auth.AdminOnly;
import com.example.quant.auth.AuthUserContext;
import com.example.quant.crypto.OkxRestClient;
import com.example.quant.crypto.UserPrivateWebSocketPool;
import com.example.quant.realtime.event.MarketEvent;
import com.example.quant.realtime.state.InMemoryMarketStateStore;
import com.example.quant.system.SystemControlService;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.PageRequest;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/quant/agents")
public class TradingAgentController {
    private final TradingAgentService agentService;
    private final TradingAgentOrchestrator orchestrator;
    private final AgentMemoryService memoryService;
    private final UserPrivateWebSocketPool wsPool;
    private final SystemControlService systemControlService;
    private SingleSymbolRealtimeTradingEngine realtimeTradingEngine;
    private SingleSymbolTradeRecordRepository tradeRecordRepository;
    private InMemoryMarketStateStore marketStateStore;
    private OkxRestClient okxRestClient;
    private PositionSnapshotService positionSnapshotService;

    @Autowired(required = false)
    void configureRealtimeTradingEngine(
            SingleSymbolRealtimeTradingEngine realtimeTradingEngine,
            SingleSymbolTradeRecordRepository tradeRecordRepository,
            InMemoryMarketStateStore marketStateStore,
            OkxRestClient okxRestClient,
            PositionSnapshotService positionSnapshotService
    ) {
        this.realtimeTradingEngine = realtimeTradingEngine;
        this.tradeRecordRepository = tradeRecordRepository;
        this.marketStateStore = marketStateStore;
        this.okxRestClient = okxRestClient;
        this.positionSnapshotService = positionSnapshotService;
    }

    @Autowired
    public TradingAgentController(
            TradingAgentService agentService,
            TradingAgentOrchestrator orchestrator,
            AgentMemoryService memoryService,
            UserPrivateWebSocketPool wsPool,
            SystemControlService systemControlService
    ) {
        this.agentService = agentService;
        this.orchestrator = orchestrator;
        this.memoryService = memoryService;
        this.wsPool = wsPool;
        this.systemControlService = systemControlService;
    }

    @RestController
    @RequestMapping("/api/trading-agents")
    public static class DirectionReports {
        private final DirectionSignalAuditService audit;
        private final NewsDirectionGuard news;

        public DirectionReports(DirectionSignalAuditService audit, NewsDirectionGuard news) {
            this.audit = audit;
            this.news = news;
        }

        @GetMapping("/direction-audit/stats")
        public DirectionSignalAuditService.Report directionStats(@RequestParam(defaultValue = "24") int hours,
                                                                @RequestParam(required = false) String symbol) {
            if (hours < 1) throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.BAD_REQUEST, "hours must be positive");
            return audit.stats(AuthUserContext.currentUsername().orElseThrow(), hours, symbol);
        }

        @GetMapping("/news/status")
        public Object newsStatus() {
            return news.status(null, Instant.now());
        }
    }

    @GetMapping("/exit-policy/defaults")
    public Object exitPolicyDefaults(@RequestParam String symbol) {
        return agentService.exitPolicyDefaults(symbol);
    }

    @GetMapping("/exit-policy/migration-report")
    public Object exitPolicyMigrationReport() {
        return agentService.exitCostReportForCurrentUser();
    }

    @GetMapping("/templates")
    public Object templates() {
        return agentService.listTemplates();
    }

    @GetMapping("/ws-status")
    public Object wsStatus() {
        String user = AuthUserContext.currentUsername().orElse(OkxCredentialStore.SYSTEM_USER);
        return wsPool.statusForUser(user);
    }

    @GetMapping
    public Object list() {
        return agentService.listForCurrentUser();
    }

    @GetMapping("/{id}")
    public Object detail(@PathVariable Long id) {
        return agentService.getForCurrentUser(id);
    }

    @PostMapping
    public Object save(@RequestBody SaveTradingAgentRequest request) {
        return retryOnOptimisticLock(() -> agentService.saveForCurrentUser(request));
    }

    @PostMapping("/{id}/start")
    public Object start(@PathVariable Long id) {
        return retryOnOptimisticLock(() -> agentService.startForCurrentUser(id));
    }

    @PostMapping("/{id}/pause")
    public Object pause(@PathVariable Long id) {
        return retryOnOptimisticLock(() -> agentService.pauseForCurrentUser(id));
    }

    @PostMapping("/{id}/run-once")
    public Object runOnce(@PathVariable Long id) {
        TradingAgentView view = agentService.getForCurrentUser(id);
        if (realtimeTradingEngine != null && TradingAgentMode.SINGLE_SYMBOL.name().equals(view.mode())) {
            return realtimeTradingEngine.runNowForAgent(id);
        }
        return orchestrator.runSingleAgentNow(id);
    }

    @GetMapping("/{id}/runs")
    public Object runs(@PathVariable Long id, @RequestParam(defaultValue = "20") int limit) {
        return agentService.listRunsForCurrentUser(id, limit);
    }

    @org.springframework.beans.factory.annotation.Autowired private SingleSymbolExitAudit exitAudit;

    @GetMapping("/all-trades")
    public Object allTrades(
            @RequestParam(defaultValue = "100") int limit,
            @RequestParam(required = false) String status
    ) {
        if (tradeRecordRepository == null) {
            return List.of();
        }
        String user = AuthUserContext.currentUsername().orElse(OkxCredentialStore.SYSTEM_USER);
        int capped = Math.max(1, Math.min(200, limit));
        Map<Long, String> agentNames = new LinkedHashMap<>();
        for (TradingAgentView v : agentService.listForCurrentUser()) {
            agentNames.put(v.id(), v.name());
        }
        List<SingleSymbolTradeRecordEntity> records = tradeRecordRepository
                .findByUserNameOrderByOpenedAtDesc(user, PageRequest.of(0, capped));
        List<Map<String, Object>> out = new ArrayList<>();
        for (SingleSymbolTradeRecordEntity r : records) {
            if (status != null && !status.isBlank() && !status.equalsIgnoreCase(r.getStatus())) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", r.getId());
            row.put("agentId", r.getAgentId());
            row.put("agentName", agentNames.getOrDefault(r.getAgentId(), "Agent #" + r.getAgentId()));
            row.put("symbol", r.getSymbol());
            row.put("direction", r.getDirection());
            row.put("orderId", r.getOrderId());
            row.put("marginUsdt", r.getMarginUsdt());
            row.put("leverage", r.getLeverage());
            row.put("contractSize", r.getContractSize());
            row.put("entryPrice", r.getEntryPrice());
            row.put("tpPrice", r.getTpPrice());
            row.put("slPrice", r.getSlPrice());
            row.put("tp2Price", r.getTp2Price());
            row.put("tp3Price", r.getTp3Price());
            row.put("protectionStage", r.getProtectionStage());
            row.put("theoreticalNetUsdt", r.getTheoreticalNetUsdt());
            row.put("exitPrice", r.getExitPrice());
            row.put("realizedPnlUsdt", r.getRealizedPnlUsdt());
            row.put("feeUsdt", r.getFeeUsdt());
            row.put("status", r.getStatus());
            row.put("aiModel", r.getAiModel());
            row.put("aiDirectionMode", r.getAiDirectionMode());
            row.put("aiRawDirection", r.getAiRawDirection());
            row.put("signalSource", r.getSignalSource());
            row.put("analysisReason", r.getAnalysisReason());
            row.put("openedAt", r.getOpenedAt());
            row.put("closedAt", r.getClosedAt());
            out.add(row);
        }
        return out;
    }

    @GetMapping("/{id}/trades")
    public Object trades(@PathVariable Long id, @RequestParam(defaultValue = "30") int limit) {
        agentService.getForCurrentUser(id); // 校验归属
        if (tradeRecordRepository == null) {
            return List.of();
        }
        String user = AuthUserContext.currentUsername().orElse(OkxCredentialStore.SYSTEM_USER);
        int capped = Math.max(1, Math.min(100, limit));
        var trades = tradeRecordRepository.findByAgentIdAndUserNameOrderByOpenedAtDesc(id, user, PageRequest.of(0, capped));
        exitAudit.populate(trades);
        return trades;
    }

    @GetMapping("/{id}/candles")
    public Object candles(@PathVariable Long id, @RequestParam(defaultValue = "60") int limit,
                          @RequestParam(defaultValue = "1m") String bar) {
        String normalizedBar = switch (bar.trim().toLowerCase(Locale.ROOT)) {
            case "5m" -> "5m";
            case "15m" -> "15m";
            case "1h" -> "1H";
            case "4h" -> "4H";
            case "24h" -> "24H";
            default -> "1m";
        };
        TradingAgentView view = agentService.getForCurrentUser(id);
        String symbol = view.activeSymbol() != null && !view.activeSymbol().isBlank()
                ? view.activeSymbol()
                : (view.symbolWhitelist() != null && !view.symbolWhitelist().isBlank()
                        ? view.symbolWhitelist().split(",")[0].trim().toUpperCase()
                        : "BTC-USDT-SWAP");
        if (!symbol.contains("-")) {
            symbol = symbol + "-USDT-SWAP";
        }
        int capped = Math.max(10, Math.min(120, limit));
        List<Map<String, Object>> bars = new ArrayList<>();
        BigDecimal lastPrice = null;

        // WS 只缓存 1m；其他周期直接取交易所对应周期的历史数据。
        InMemoryMarketStateStore.SymbolMarketView live = marketStateStore == null ? null : marketStateStore.snapshot(symbol);
        if (live != null) {
            lastPrice = live.lastPrice();
        }
        if ("1m".equals(normalizedBar) && live != null && live.candles1m() != null && live.candles1m().size() >= Math.min(20, capped)) {
            List<MarketEvent.CandleEvent> list = live.candles1m();
            int start = Math.max(0, list.size() - capped);
            for (int i = start; i < list.size(); i++) {
                MarketEvent.CandleEvent c = list.get(i);
                bars.add(Map.of(
                        "ts", c.openTime().toEpochMilli(),
                        "o", c.open(),
                        "h", c.high(),
                        "l", c.low(),
                        "c", c.close(),
                        "v", c.volume(),
                        "vol", c.volume()
                ));
            }
        } else if (okxRestClient != null) {
            try {
                String okxBar = "24H".equals(normalizedBar) ? "1D" : normalizedBar;
                JsonNode data = okxRestClient.publicGet("/api/v5/market/candles?instId="
                        + OkxRestClient.encode(symbol) + "&bar=" + okxBar + "&limit=" + capped).path("data");
                if (data != null && data.isArray()) {
                    for (JsonNode row : data) {
                        if (row.isArray() && row.size() >= 6) {
                            BigDecimal volume = new BigDecimal(row.get(5).asText());
                            bars.add(Map.of(
                                    "ts", row.get(0).asLong(),
                                    "o", new BigDecimal(row.get(1).asText()),
                                    "h", new BigDecimal(row.get(2).asText()),
                                    "l", new BigDecimal(row.get(3).asText()),
                                    "c", new BigDecimal(row.get(4).asText()),
                                    "v", volume,
                                    "vol", volume
                            ));
                        }
                    }
                }
            } catch (Exception ignored) {
                // Keep any successfully decoded candles.
            }
            bars.sort(Comparator.comparingLong(candle -> (long) candle.get("ts")));
        }
        if (lastPrice == null && !bars.isEmpty()) {
            lastPrice = (BigDecimal) bars.get(bars.size() - 1).get("c");
        }
        BigDecimal changePct = BigDecimal.ZERO;
        if (bars.size() >= 2 && lastPrice != null) {
            BigDecimal firstOpen = (BigDecimal) bars.get(0).get("o");
            if (firstOpen != null && firstOpen.signum() > 0) {
                changePct = lastPrice.subtract(firstOpen)
                        .divide(firstOpen, 6, RoundingMode.HALF_UP)
                        .multiply(BigDecimal.valueOf(100))
                        .setScale(2, RoundingMode.HALF_UP);
            }
        }

        BigDecimal unrealizedPnl = BigDecimal.ZERO;
        if (positionSnapshotService != null && view.activePositionSide() != null) {
            try {
                for (PositionSummary p : positionSnapshotService.positions()) {
                    if (symbol.equalsIgnoreCase(p.instId())
                            && ("net".equalsIgnoreCase(p.posSide()) || view.activePositionSide().equalsIgnoreCase(p.posSide()))) {
                        if (p.unrealizedPnl() != null) {
                            unrealizedPnl = p.unrealizedPnl();
                        }
                        break;
                    }
                }
            } catch (Exception ignored) {
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("symbol", symbol);
        out.put("bar", normalizedBar);
        out.put("entryPrice", view.activeEntryPrice());
        out.put("lastPrice", lastPrice);
        out.put("changePct", changePct);
        out.put("unrealizedPnl", unrealizedPnl);
        out.put("candles", bars);
        return out;
    }

    @GetMapping("/{id}/memories")
    public Object memories(@PathVariable Long id) {
        return memoryService.listForCurrentUser(id);
    }

    @PostMapping("/{id}/memories")
    public Object addMemory(@PathVariable Long id, @RequestBody SaveAgentMemoryRequest request) {
        return memoryService.addForCurrentUser(id, request);
    }

    @PostMapping("/{id}/memories/{memoryId}/pin")
    public Object togglePinMemory(@PathVariable Long id, @PathVariable Long memoryId) {
        return memoryService.togglePinForCurrentUser(id, memoryId);
    }

    @DeleteMapping("/{id}/memories/{memoryId}")
    public Object deleteMemory(@PathVariable Long id, @PathVariable Long memoryId) {
        memoryService.deleteForCurrentUser(id, memoryId);
        return memoryService.listForCurrentUser(id);
    }

    @PostMapping("/{id}/reflect")
    public Object reflect(@PathVariable Long id) {
        return memoryService.reflectNowForCurrentUser(id);
    }

    @DeleteMapping("/{id}")
    public Object delete(@PathVariable Long id) {
        retryOnOptimisticLock(() -> {
            agentService.deleteForCurrentUser(id);
            return Boolean.TRUE;
        });
        return agentService.listForCurrentUser();
    }

    private static <T> T retryOnOptimisticLock(Supplier<T> action) {
        OptimisticLockingFailureException last = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                return action.get();
            } catch (OptimisticLockingFailureException ex) {
                last = ex;
                if (attempt < 2) {
                    try {
                        Thread.sleep(120L * (attempt + 1));
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw ex;
                    }
                }
            }
        }
        throw last;
    }

    @AdminOnly
    @GetMapping("/admin/overview")
    public Object adminOverview() {
        return agentService.adminOverview(
                systemControlService.emergencyStopEnabled(),
                wsPool.poolSnapshot()
        );
    }

    @AdminOnly
    @PostMapping("/admin/pause-all")
    public Object pauseAllRunningAgents() {
        int pausedCount = agentService.pauseAllRunningAgents();
        systemControlService.emergencyStop();
        return Map.of(
                "pausedCount", pausedCount,
                "overview", agentService.adminOverview(
                        systemControlService.emergencyStopEnabled(),
                        wsPool.poolSnapshot()
                )
        );
    }
}
