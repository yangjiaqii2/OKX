package com.example.quant.agent.platform;

import com.example.quant.account.ClosePositionRecordEntity;
import com.example.quant.account.ClosePositionRecordRepository;
import com.example.quant.account.PositionSideMatcher;
import com.example.quant.account.PositionSnapshotService;
import com.example.quant.account.dto.PositionSummary;
import com.example.quant.auth.AuthUserContext;
import com.example.quant.config.TradingProperties;
import org.springframework.beans.factory.annotation.Autowired;
import com.example.quant.okxtrade.OkxCurrentOrderService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Objects;
import java.util.function.Supplier;
import org.springframework.stereotype.Service;

/** Shares the entry lock with the scheduler so a manual exit cannot trigger a new entry before deletion. */
@Service
public class SingleSymbolManualClose {
    private static final List<String> PENDING = List.of("CLOSE_SUBMITTING", "CLOSE_SUBMIT_UNKNOWN", "CLOSE_SUBMITTED");
    @Autowired private TradingProperties trading;
    private final ObjectMapper mapper;
    private final SingleSymbolAccountLock lock;
    private final TradingAgentRepository agents;
    private final SingleSymbolTradeRecordRepository trades;
    private final SingleSymbolProtectionLegRepository legs;
    private final ClosePositionRecordRepository closes;
    private final PositionSnapshotService positions;
    private final SingleSymbolRealtimeTradingEngine engine;
    private final OkxCurrentOrderService currentOrders;

    SingleSymbolManualClose(SingleSymbolAccountLock lock, TradingAgentRepository agents,
            SingleSymbolTradeRecordRepository trades, SingleSymbolProtectionLegRepository legs,
            ClosePositionRecordRepository closes, PositionSnapshotService positions, SingleSymbolRealtimeTradingEngine engine,
            ObjectMapper mapper, OkxCurrentOrderService currentOrders) {
        this.mapper = mapper;
        this.currentOrders = currentOrders;
        this.lock = lock;
        this.agents = agents;
        this.trades = trades;
        this.legs = legs;
        this.closes = closes;
        this.positions = positions;
        this.engine = engine;
    }

    public <T> T withAccount(String owner, Supplier<T> work) {
        return underLock(owner, () -> AuthUserContext.withBoundOkxAccount(owner, work));
    }

    public <T> T withManualCloseAccount(String owner, String symbol, Supplier<T> work) {
        return underLock(owner, () -> {
            var fixed = agents.findByUserNameAndActiveSymbol(owner, symbol.trim().toUpperCase(java.util.Locale.ROOT))
                    .filter(a -> a.getMode() == TradingAgentMode.SINGLE_SYMBOL && a.getRunMode() == TradingAgentRunMode.AUTO);
            if (fixed.isEmpty()) return AuthUserContext.callAs(owner, work);
            var agent = fixed.get();
            if (agent.getPendingEntryJson() != null) {
                var intent = pendingIntent(agent);
                FixedSymbolExchangeScope.requireMatch(intent.exitPolicyJson(), intent.exchangeMode(), trading == null ? null : trading.mode());
            }
            trades.findFirstByAgentIdAndStatusOrderByOpenedAtDesc(agent.getId(), "OPEN").ifPresent(this::requireMode);
            return AuthUserContext.withBoundOkxAccount(owner, work);
        });
    }

    private <T> T underLock(String owner, Supplier<T> work) {
        T result = lock.runWaiting(owner, 10, work);
        if (result == null) throw new IllegalStateException("账户交易正在处理中，请稍后重试");
        return result;
    }

    public void bindAndPause(ClosePositionRecordEntity close, PositionSummary position, boolean ownedByOtherStrategy) {
        if (!"isolated".equalsIgnoreCase(close.getMarginMode())) return;
        var match = agents.findByUserNameAndActiveSymbol(close.getUserName(), close.getInstId())
                .filter(a -> a.getMode() == TradingAgentMode.SINGLE_SYMBOL && a.getRunMode() == TradingAgentRunMode.AUTO
                        && PositionSideMatcher.matches(a.getActiveSymbol(), close.getPosSide(), null, position));
        if (match.isEmpty()) return;
        TradingAgentEntity agent = match.get();
        if (agent.getPendingEntryJson() != null) {
            var intent = pendingIntent(agent);
            if (!close.getInstId().equalsIgnoreCase(intent.symbol())
                    || !("long".equals(intent.side()) || "short".equals(intent.side()))) {
                throw new IllegalStateException("开仓意图与持仓无法核对，请等待开仓对账后再平仓");
            }
            if (close.getPosSide().equalsIgnoreCase(intent.side())) {
                pause(agent, "开仓委托尚待对账，已暂停新开仓");
                throw new IllegalStateException("开仓委托尚未确认终态，已暂停新开仓，请在开仓对账完成后再次平仓");
            }
        }
        if (ownedByOtherStrategy || !close.getPosSide().equalsIgnoreCase(agent.getActivePositionSide())) return;
        var owned = trades.findFirstByAgentIdAndStatusOrderByOpenedAtDesc(agent.getId(), "OPEN")
                .filter(t -> Objects.equals(t.getUserName(), close.getUserName())
                        && Objects.equals(t.getSymbol(), close.getInstId())
                        && Objects.equals(t.getOrderId(), agent.getActiveOrderId())
                        && t.getOrderId() != null && close.getPosSide().equalsIgnoreCase(t.getDirection()));
        if (owned.isEmpty()) return;
        requireMode(owned.get());
        if (owned.get().getExitPolicyJson() != null) close.setFixedSymbolExchangeMode(owned.get().getExchangeMode());
        close.setSingleSymbolAgentId(agent.getId());
        pause(agent, "用户手动平仓，已暂停新开仓，等待成交结算");
    }

    private SingleSymbolLiveEntry.Intent pendingIntent(TradingAgentEntity agent) {
        try {
            var intent = mapper.readValue(agent.getPendingEntryJson(), SingleSymbolLiveEntry.Intent.class);
            if (intent == null) throw new IllegalStateException("Invalid pending entry");
            return intent;
        } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
            throw new IllegalStateException("开仓意图无法核对，请等待开仓对账后再平仓", ex);
        }
    }

    private void requireMode(SingleSymbolTradeRecordEntity trade) {
        FixedSymbolExchangeScope.requireMatch(trade.getExitPolicyJson(), trade.getExchangeMode(), trading == null ? null : trading.mode());
    }

    private void pause(TradingAgentEntity agent, String summary) {
        agent.setStatus(TradingAgentStatus.PAUSED);
        agent.setLastDecision("MANUAL_CLOSE");
        agent.setLastSummary(summary);
        agent.setUpdatedAt(Instant.now());
        agents.saveAndFlush(agent);
    }

    // The owner lock spans exchange readback and the final database commit.
    boolean verifyDeletion(TradingAgentEntity agent) {
        if (agent.getPendingEntryJson() != null) throw new IllegalArgumentException("开仓委托仍待对账");
        var last = trades.findFirstByAgentIdOrderByOpenedAtDesc(agent.getId()).orElse(null);
        var open = trades.findFirstByAgentIdAndStatusOrderByOpenedAtDesc(agent.getId(), "OPEN").orElse(null);
        if (open != null && (!agent.getUserName().equals(open.getUserName()) || last == null
                || !Objects.equals(last.getId(), open.getId()) || trades.countByAgentIdAndStatus(agent.getId(), "OPEN") != 1
                || open.getOrderId() == null || open.getOrderId().isBlank() || open.getContractSize() == null || open.getContractSize().signum() <= 0
                || agent.getActiveContractSize() != null && agent.getActiveContractSize().compareTo(open.getContractSize()) != 0
                || !("long".equalsIgnoreCase(open.getDirection()) || "short".equalsIgnoreCase(open.getDirection()))
                || agent.getActiveSymbol() != null && !agent.getActiveSymbol().equalsIgnoreCase(open.getSymbol())
                || agent.getActiveOrderId() != null && !agent.getActiveOrderId().equals(open.getOrderId())
                || agent.getActivePositionSide() != null && !agent.getActivePositionSide().equalsIgnoreCase(open.getDirection()))) {
            throw new IllegalStateException("开仓流水与 Agent 身份无法核对");
        }
        if (last != null) requireMode(last);
        String symbol = agent.getActiveSymbol();
        if (symbol == null) symbol = open != null ? open.getSymbol() : agent.getSymbol();
        if (symbol == null && last != null) symbol = last.getSymbol();
        String side = agent.getActivePositionSide();
        if (side == null && last != null && last.getSymbol().equalsIgnoreCase(symbol)) side = last.getDirection();
        if (side != null && symbol == null) throw new IllegalStateException("持仓的合约无法核对");
        boolean otherBinding = symbol != null && agents.findByUserNameAndActiveSymbol(agent.getUserName(), symbol)
                .filter(other -> !agent.getId().equals(other.getId())).isPresent();
        boolean checkSameSide = symbol != null && (open != null || !otherBinding);
        for (String status : PENDING) {
            for (var receipt : closes.findByUserNameAndStatus(agent.getUserName(), status)) {
                boolean matches = agent.getId().equals(receipt.getSingleSymbolAgentId())
                        || (checkSameSide && receipt.getSingleSymbolAgentId() == null && symbol.equalsIgnoreCase(receipt.getInstId())
                        && "isolated".equalsIgnoreCase(receipt.getMarginMode()) && (side == null || side.equalsIgnoreCase(receipt.getPosSide()))
                        && last != null && receipt.getCreatedAt() != null && !receipt.getCreatedAt().isBefore(last.getOpenedAt()));
                if (matches && !confirmedManualFill(receipt)) throw new IllegalArgumentException("平仓委托仍待交易所确认");
            }
        }
        if (checkSameSide) assertFlatOrMissingInstrument(symbol, side, open == null && agent.getActivePositionSide() == null);
        boolean hasPending = false;
        try {
            hasPending = currentOrders.hasPendingFixedOrder(symbol, side, agent.getId(), checkSameSide, orderIds(agent, last));
        } catch (RuntimeException ex) {
            if (!(open == null && agent.getActivePositionSide() == null && isInstrumentNotFound(ex))) throw ex;
        }
        if (hasPending)
            throw new IllegalArgumentException("交易所仍有可能属于该 Agent 的活动委托，暂不能删除");
        String exchangeMode = open == null ? null : engine.verifyRetiredForDelete(agent, symbol);
        if (legs.existsOutstandingByAgentId(agent.getId())) throw new IllegalArgumentException("退出委托仍待确认");
        if (checkSameSide) assertFlatOrMissingInstrument(symbol, side, open == null && agent.getActivePositionSide() == null);
        if (open != null) {
            agent.setArchivedExchangeMode(exchangeMode);
            agent.setActivePositionSide(open.getDirection());
            agent.setActiveOrderId(open.getOrderId());
            agent.setActiveContractSize(open.getContractSize());
        }
        if (open == null && agent.getActivePositionSide() != null) {
            if (last == null || !"CLOSED".equals(last.getStatus()) || last.getOrderId() == null
                    || !last.getOrderId().equals(agent.getActiveOrderId())) throw new IllegalStateException("持仓与已结算流水无法核对");
            agent.clearActivePosition();
        }
        return open != null;
    }

    private Set<String> orderIds(TradingAgentEntity agent, SingleSymbolTradeRecordEntity trade) {
        Set<String> ids = new HashSet<>();
        ids.add(agent.getActiveOrderId());
        if (trade != null) {
            ids.add(trade.getOrderId());
            ids.add(trade.getEntryClientId());
            if (trade.getEntryClientId() != null) ids.add("A" + trade.getEntryClientId());
            ids.add(trade.getAttachedAlgoId());
            for (var leg : legs.findByTradeIdOrderByGenerationAsc(trade.getId())) {
                ids.add(leg.clientId);
                ids.add(leg.exchangeOrderId);
                if (leg.childOrderIds != null) ids.addAll(List.of(leg.childOrderIds.split(",")));
            }
        }
        ids.remove(null);
        ids.remove("");
        return ids;
    }

    // Execution can already be terminal while fill fees/PnL are still being reconciled.
    // Leave that ledger intact: the account recovery job owns it even after the agent is deleted.
    private boolean confirmedManualFill(ClosePositionRecordEntity receipt) {
        String orderId = receipt.getCloseOrderId();
        String clientId = receipt.getCloseClOrdId();
        if (!"MANUAL".equals(receipt.getSource()) || receipt.getPendingOrderId() != null
                || orderId == null || orderId.isBlank() || clientId == null || clientId.isBlank()) return false;
        var detail = currentOrders.orderDetail(receipt.getInstId(), orderId, clientId);
        if (detail == null) detail = currentOrders.orderHistory(receipt.getInstId(), orderId, clientId);
        return detail != null && orderId.equals(detail.ordId()) && clientId.equals(detail.clOrdId())
                && "filled".equalsIgnoreCase(detail.state()) && detail.filledSize() != null
                && detail.filledSize().signum() > 0 && detail.requestedSize() != null
                && detail.filledSize().compareTo(detail.requestedSize()) == 0;
    }

    private void assertFlatOrMissingInstrument(String symbol, String side, boolean neverOpened) {
        try {
            assertFlat(symbol, side);
        } catch (RuntimeException ex) {
            if (!(neverOpened && isInstrumentNotFound(ex))) throw ex;
        }
    }

    private static boolean isInstrumentNotFound(Throwable ex) {
        for (Throwable cur = ex; cur != null; cur = cur.getCause()) {
            String msg = cur.getMessage();
            if (msg != null && (msg.contains("51001") || msg.toLowerCase().contains("instrument id") && msg.toLowerCase().contains("doesn't exist"))) {
                return true;
            }
        }
        return false;
    }

    private void assertFlat(String symbol, String side) {
        if (positions.verifiedPositions().stream().anyMatch(p -> "isolated".equalsIgnoreCase(p.marginMode())
                && PositionSideMatcher.matches(symbol, side, null, p))) {
            throw new IllegalArgumentException("交易所仍有活跃持仓(" + symbol + " " + side + ")，请平仓后再删除");
        }
    }
}
