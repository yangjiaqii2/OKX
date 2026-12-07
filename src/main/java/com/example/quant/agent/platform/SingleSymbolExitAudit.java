package com.example.quant.agent.platform;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/** Execution attribution uses confirmed cumulative facts per unique local exit order. */
@Service
public class SingleSymbolExitAudit {
    private static final MathContext MC = MathContext.DECIMAL128;
    private final SingleSymbolProtectionLegRepository legs;

    private final SingleSymbolExecutionFillService fills;

    public SingleSymbolExitAudit(SingleSymbolProtectionLegRepository legs, SingleSymbolExecutionFillService fills) {
        this.legs = legs;
        this.fills = fills;
    }

    public record Execution(String level, String type, String orderId, String childOrderIds, String state, int attempt,
                            BigDecimal targetPrice, BigDecimal referencePrice, BigDecimal requestedPrice,
                            BigDecimal size, BigDecimal filled, BigDecimal averageFillPrice,
                            BigDecimal adverseSlippagePct, BigDecimal signedFeeUsdt, BigDecimal netPnlUsdt,
                            String fallbackReason) {}

    public void populate(List<SingleSymbolTradeRecordEntity> trades) {
        var ids = trades.stream().filter(t -> t.getExitPolicyJson() != null).map(SingleSymbolTradeRecordEntity::getId).toList();
        if (ids.isEmpty()) return;
        fills.populate(trades);
        Map<Long,List<SingleSymbolProtectionLeg>> grouped = legs.findByTradeIdInOrderByTradeIdAscGenerationAscClientIdAsc(ids)
                .stream().collect(Collectors.groupingBy(l -> l.tradeId));
        for (var trade : trades)
            trade.setExitExecutions(grouped.getOrDefault(trade.getId(), List.of()).stream().map(l -> execution(trade,l)).toList());
    }

    static Execution execution(SingleSymbolTradeRecordEntity trade, SingleSymbolProtectionLeg leg) {
        boolean isLong = "LONG".equalsIgnoreCase(trade.getDirection());
        BigDecimal ref = leg.referencePrice == null ? leg.requestedPrice : leg.referencePrice;
        BigDecimal slip = null, net = null;
        if (leg.confirmedFill.signum() > 0 && leg.averageFillPrice != null) {
            if (ref != null && ref.signum() > 0) {
                BigDecimal adverse = isLong ? ref.subtract(leg.averageFillPrice) : leg.averageFillPrice.subtract(ref);
                slip = adverse.divide(ref, MC).movePointRight(2);
            }
            net = realizedNetUsdt(trade,leg);
        }
        return new Execution(level(leg.role),leg.orderType,leg.exchangeOrderId,leg.childOrderIds,leg.exchangeState,leg.generation,
                leg.targetPrice,ref,leg.requestedPrice,leg.requestedSize,leg.confirmedFill,leg.averageFillPrice,
                slip,leg.signedFeeUsdt,net,leg.fallbackReason);
    }

    static BigDecimal realizedNetUsdt(SingleSymbolTradeRecordEntity trade, SingleSymbolProtectionLeg leg) {
        if (leg.averageFillPrice == null || leg.signedFeeUsdt == null || trade.getActualEntryFeeUsdt() == null
                || trade.getInitialNotionalUsdt() == null || trade.getEntryPrice() == null
                || trade.getEntryPrice().signum() <= 0) return null;
        BigDecimal fraction = leg.confirmedFill.divide(trade.getContractSize(), MC);
        return gross(trade,leg.averageFillPrice,fraction).add(leg.signedFeeUsdt)
                .subtract(trade.getActualEntryFeeUsdt().multiply(fraction));
    }

    private static String level(String role) {
        return switch (role) {
            case "P" -> "TP1";
            case "Q" -> "TP2";
            case "T" -> "FINAL_TP";
            case "A", "S" -> "SL";
            default -> "MARKET_EXIT";
        };
    }

    public record CurrentOrder(@com.fasterxml.jackson.annotation.JsonUnwrapped com.example.quant.okxtrade.OkxCurrentOrderView order,
                               Long strategyTradeId, String exitLevel) {}

    public List<CurrentOrder> labelOrders(String owner, List<com.example.quant.okxtrade.OkxCurrentOrderView> orders) {
        var ids = orders.stream().map(SingleSymbolExitAudit::clientId).filter(s -> s != null && !s.isBlank()).toList();
        var byId = owner == null || ids.isEmpty() ? Map.<String,SingleSymbolProtectionLeg>of()
                : legs.currentOwned(owner, ids).stream().collect(Collectors.toMap(l -> l.clientId, l -> l));
        return orders.stream().map(order -> {
            var id = clientId(order);
            var leg = id == null ? null : byId.get(id);
            return new CurrentOrder(order, leg == null ? null : leg.tradeId, leg == null ? null : level(leg.role));
        }).toList();
    }

    private static String clientId(com.example.quant.okxtrade.OkxCurrentOrderView order) {
        return order.algoClOrdId() == null || order.algoClOrdId().isBlank() ? order.clOrdId() : order.algoClOrdId();
    }

    void settle(SingleSymbolTradeRecordEntity trade) {
        if (trade.getExitPolicyJson() == null) return;
        var orders = legs.findByTradeIdOrderByGenerationAsc(trade.getId());
        trade.setTheoreticalNetUsdt(theoreticalNet(trade, orders));
    }

    static BigDecimal theoreticalNet(SingleSymbolTradeRecordEntity trade, Collection<SingleSymbolProtectionLeg> orders) {
        BigDecimal accounted = BigDecimal.ZERO, gross = BigDecimal.ZERO;
        for (var leg : orders) {
            if (leg.confirmedFill.signum() == 0) continue;
            // Maker reprices are measured against the original target, stops against the last working trigger.
            BigDecimal ref = "P".equals(leg.role) || "Q".equals(leg.role) || "T".equals(leg.role)
                    ? leg.targetPrice : leg.referencePrice;
            if (ref == null || ref.signum() <= 0) return null;
            gross = gross.add(gross(trade,ref,leg.confirmedFill.divide(trade.getContractSize(), MC)));
            accounted = accounted.add(leg.confirmedFill);
        }
        if (accounted.compareTo(trade.getContractSize()) != 0) return null;
        return gross.subtract(trade.getInitialNotionalUsdt().multiply(ExitPolicy.fromJson(trade.getExitPolicyJson()).costFraction()));
    }

    private static BigDecimal gross(SingleSymbolTradeRecordEntity trade, BigDecimal exit, BigDecimal quantityFraction) {
        BigDecimal move = exit.subtract(trade.getEntryPrice()).divide(trade.getEntryPrice(), MC);
        if ("SHORT".equalsIgnoreCase(trade.getDirection())) move = move.negate();
        return trade.getInitialNotionalUsdt().multiply(quantityFraction).multiply(move);
    }
}
