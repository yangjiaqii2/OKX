package com.example.quant.agent.platform;

import com.example.quant.okxtrade.OkxApiRejectedException;
import com.example.quant.okxtrade.OkxOrderGateway;
import com.example.quant.okxtrade.OrderNotSubmittedException;
import com.example.quant.okxtrade.TradingOperationType;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static com.example.quant.agent.platform.SingleSymbolProtectionService.*;

/** A journaled placement is read by its own client ID after restart or lost acknowledgement. */
final class SingleSymbolExitOrders {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(SingleSymbolExitOrders.class);
    private final SingleSymbolProtectionLegRepository repository;
    private final OkxOrderGateway gateway;
    final SingleSymbolTradeRecordEntity trade;
    final String side;
    final List<SingleSymbolProtectionLeg> legs;
    final Map<String, JsonNode> working = new HashMap<>();
    RuntimeException readFailure;

    SingleSymbolExitOrders(SingleSymbolProtectionLegRepository repository, OkxOrderGateway gateway,
            SingleSymbolTradeRecordEntity trade, JsonNode entry, List<JsonNode> pending) {
        this.repository = repository;
        this.gateway = gateway;
        this.trade = trade;
        side = required(entry, "posSide");
        legs = new ArrayList<>(repository.findByTradeIdOrderByGenerationAsc(trade.getId()));
        Map<String, JsonNode> pendingByClient = new HashMap<>();
        for (JsonNode order : pending) {
            String id = value(order, "algoClOrdId");
            if (!id.isBlank() && pendingByClient.putIfAbsent(id, order) != null)
                throw new IllegalStateException("Duplicate exchange protection identity " + id);
        }
        adoptAttachedStop(entry, pendingByClient);
        for (var leg : legs) {
            if (leg.terminal) continue;
            try {
                refresh(leg, pendingByClient.get(leg.clientId));
            } catch (RuntimeException ex) {
                readFailure = ex;
            }
        }
    }

    private void adoptAttachedStop(JsonNode entry, Map<String, JsonNode> pending) {
        String client = "A" + required(entry, "clOrdId");
        if (legs.stream().anyMatch(l -> client.equals(l.clientId))) return;
        String id = null;
        JsonNode live = pending.get(client);
        if (live != null) {
            checkCloseIdentity(trade, live, side);
            id = required(live, "algoId");
        } else {
            for (JsonNode item : entry.path("attachAlgoOrds")) {
                if (client.equals(value(item, "attachAlgoClOrdId"))) {
                    id = value(item, "attachAlgoId");
                    break;
                }
            }
        }
        if (id == null || id.isBlank()) return;
        if (live == null) {
            // OKX can announce a parent attachment ID before its independent order exists.
            try {
                JsonNode detail = row(gateway.queryAlgoOrder(Map.of("algoId",id)));
                checkCloseIdentity(trade, detail, side);
                if (!client.equals(required(detail,"algoClOrdId")) || !id.equals(required(detail,"algoId")))
                    throw new IllegalStateException("Attachment identity mismatch");
                pending.put(client,detail);
            } catch (OkxApiRejectedException ex) {
                if (ex.getMessage() != null && ex.getMessage().contains("51603")) return;
                throw ex;
            }
        }
        var leg = new SingleSymbolProtectionLeg(trade.getId(), "A", 1);
        leg.clientId = client;
        leg.exchangeOrderId = id;
        leg.orderType = "conditional";
        leg.requestedSize = positive(entry, "accFillSz");
        leg.requestedPrice = trade.getInitialStopPrice();
        leg.targetPrice = leg.requestedPrice;
        leg.referencePrice = leg.targetPrice;
        repository.saveAndFlush(leg);
        legs.add(leg);
        trade.setAttachedAlgoId(id);
    }

    private void refresh(SingleSymbolProtectionLeg leg, JsonNode pending) {
        if (!"conditional".equals(leg.orderType)) {
            var order = row(gateway.queryOrder(Map.of("instId", trade.getSymbol(), "clOrdId", leg.clientId)));
            checkCloseIdentity(trade, order, side);
            if (!leg.clientId.equals(required(order, "clOrdId"))
                    || !leg.orderType.equals(required(order,"ordType")))
                throw new IllegalStateException("Regular exit identity mismatch");
            String state = required(order, "state");
            if (Set.of("live","partially_filled").contains(state)) working.put(leg.role, order);
            else if (!terminalOrder(order)) throw new IllegalStateException("Unknown regular exit state");
            observe(leg, required(order,"ordId"), state, List.of(order), terminalOrder(order));
            return;
        }
        Map<String,String> key = leg.exchangeOrderId != null
                ? Map.of("algoId",leg.exchangeOrderId) : Map.of("algoClOrdId",leg.clientId);
        JsonNode algo = pending != null ? pending : row(gateway.queryAlgoOrder(key));
        checkCloseIdentity(trade, algo, side);
        String id = required(algo, "algoId");
        if (!leg.clientId.equals(required(algo,"algoClOrdId"))
                || leg.exchangeOrderId != null && !leg.exchangeOrderId.equals(id))
            throw new IllegalStateException("Conditional exit identity mismatch");
        String state = required(algo, "state");
        if ("live".equals(state)) {
            String prefix = stopRole(leg.role) ? "sl" : "tp";
            if (!"mark".equals(value(algo, prefix + "TriggerPxType"))
                    || decimal(algo,prefix + "OrdPx").compareTo(BigDecimal.ONE.negate()) != 0
                    || positive(algo,prefix + "TriggerPx").signum() <= 0)
                throw new IllegalStateException("Unexpected exit trigger type or price");
            var reference = positive(algo, prefix + "TriggerPx");
            if (!equal(leg.referencePrice,reference)) {
                leg.referencePrice = reference;
                repository.saveAndFlush(leg);
            }
            String confirmedRequest = fmt(positive(algo,"sz")) + "/" + fmt(reference);
            if (confirmedRequest.equals(leg.amendRequest)) {
                leg.amendRequest = null;
                leg.amendError = null;
                leg.amendRetryAt = null;
                leg.amendAttempts = 0;
                repository.saveAndFlush(leg);
            }
            working.put(leg.role, algo);
            observe(leg, id, state, List.of(), false);
            return;
        }
        BigDecimal finalReference = decimal(algo,stopRole(leg.role) ? "slTriggerPx" : "tpTriggerPx");
        if (finalReference.signum() > 0 && !equal(leg.referencePrice,finalReference)) {
            leg.referencePrice = finalReference;
            repository.saveAndFlush(leg);
        }
        boolean done = Set.of("effective","canceled","order_failed").contains(state);
        var children = childIds(algo);
        if (children.isEmpty() && !Set.of("canceled","order_failed").contains(state))
            throw new IllegalStateException("Awaiting trigger child");
        List<JsonNode> orders = new ArrayList<>();
        for (String child : children) {
            JsonNode order = row(gateway.queryOrder(Map.of("instId", trade.getSymbol(), "ordId", child)));
            checkCloseIdentity(trade, order, side);
            if (!child.equals(required(order,"ordId"))) throw new IllegalStateException("Exit child identity mismatch");
            done &= terminalOrder(order);
            orders.add(order);
        }
        observe(leg, id, state, orders, done);
    }

    private void observe(SingleSymbolProtectionLeg leg, String id, String state, List<JsonNode> orders, boolean done) {
        if (leg.exchangeOrderId != null && !leg.exchangeOrderId.equals(id))
            throw new IllegalStateException("Exit exchange ID changed");
        BigDecimal quantity = BigDecimal.ZERO;
        BigDecimal priceTimesQuantity = BigDecimal.ZERO;
        BigDecimal fee = BigDecimal.ZERO;
        for (JsonNode order : orders) {
            var filled = new BigDecimal(required(order, "accFillSz"));
            if (filled.signum() < 0) throw new IllegalStateException("Negative exit fill");
            if (filled.signum() == 0) continue;
            quantity = quantity.add(filled);
            BigDecimal avg = decimal(order,"avgPx");
            if (avg.signum() <= 0) priceTimesQuantity = null;
            else if (priceTimesQuantity != null) priceTimesQuantity = priceTimesQuantity.add(avg.multiply(filled));
            if (value(order,"fee").isBlank() || !"USDT".equalsIgnoreCase(value(order,"feeCcy"))) fee = null;
            else if (fee != null) fee = fee.add(signedUsdtFee(order));
        }
        if (leg.confirmedFill.compareTo(quantity) > 0) throw new IllegalStateException("Exit fill regressed");
        BigDecimal avg = quantity.signum() > 0 && priceTimesQuantity != null
                ? priceTimesQuantity.divide(quantity,16,RoundingMode.HALF_UP) : null;
        boolean complete = done && (quantity.signum() == 0 || avg != null && fee != null);
        String childIds = orders.isEmpty() ? null : orders.stream().map(o -> required(o,"ordId"))
                .sorted().collect(java.util.stream.Collectors.joining(","));
        var childSizes = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
        orders.forEach(o -> childSizes.put(required(o,"ordId"),required(o,"accFillSz")));
        String sizes = childSizes.toString();
        if (Objects.equals(sizes,leg.childFillSizes) && Objects.equals(childIds,leg.childOrderIds) && Objects.equals(state,leg.exchangeState) && Objects.equals(id,leg.exchangeOrderId)
                && leg.confirmedFill.compareTo(quantity) == 0 && equal(leg.signedFeeUsdt,fee)
                && equal(leg.averageFillPrice,avg) && leg.terminal == complete && leg.executionComplete == done) return;
        leg.exchangeOrderId = id;
        leg.exchangeState = state;
        leg.childOrderIds = childIds;
        leg.childFillSizes = sizes;
        leg.confirmedFill = quantity;
        leg.averageFillPrice = avg;
        leg.signedFeeUsdt = fee;
        leg.executionComplete = done;
        leg.terminal = complete;
        repository.saveAndFlush(leg);
    }

    static BigDecimal signedUsdtFee(JsonNode order) {
        BigDecimal fee = new BigDecimal(required(order, "fee"));
        if (fee.signum() != 0 && !"USDT".equalsIgnoreCase(value(order, "feeCcy")))
            throw new IllegalStateException("Unconfirmed USDT settlement currency");
        return fee;
    }

    private static boolean equal(BigDecimal left, BigDecimal right) {
        return left == null ? right == null : right != null && left.compareTo(right) == 0;
    }

    void submit(String role, String type, BigDecimal size, BigDecimal target, BigDecimal price, String fallback) {
        if (isExecuting(role)) throw new IllegalStateException("Exit leg already pending");
        int generation = legs.stream().filter(l -> role.equals(l.role)).mapToInt(l -> l.generation).max().orElse(0) + 1;
        var leg = new SingleSymbolProtectionLeg(trade.getId(), role, generation);
        leg.market = "market".equals(type);
        leg.orderType = type;
        leg.requestedSize = size;
        leg.targetPrice = target;
        leg.referencePrice = target;
        leg.requestedPrice = price;
        leg.fallbackReason = fallback;
        leg.exchangeState = "submitting";
        repository.saveAndFlush(leg);
        legs.add(leg);
        Map<String,String> payload = new LinkedHashMap<>(Map.of("instId",trade.getSymbol(),"tdMode","isolated",
                "posSide",side,"side",closeSide(trade),"reduceOnly","true","sz",fmt(size),"ordType",type));
        try {
            if ("conditional".equals(type)) {
                boolean stop = stopRole(role);
                String prefix = stop ? "sl" : "tp";
                payload.put("algoClOrdId",leg.clientId);
                payload.put(prefix + "TriggerPx",fmt(price));
                payload.put(prefix + "TriggerPxType","mark");
                payload.put(prefix + "OrdPx","-1");
                acceptedWrite(gateway.placeAlgoOrder(payload,context(trade,stop
                        ? TradingOperationType.PLACE_STOP_LOSS : TradingOperationType.PLACE_TAKE_PROFIT)));
            } else {
                payload.put("clOrdId",leg.clientId);
                if ("post_only".equals(type)) payload.put("px",fmt(price));
                acceptedWrite(gateway.placeOrder(new LinkedHashMap<>(payload),context(trade,TradingOperationType.REDUCE_POSITION)));
            }
        } catch (OkxApiRejectedException | OrderNotSubmittedException rejected) {
            // Explicit rejection and pre-wire failures may be retried; timeout/duplicate IDs remain journaled.
            leg.exchangeState = "rejected";
            leg.terminal = true;
            repository.saveAndFlush(leg);
            throw rejected;
        }
    }

    boolean isExecuting(String role) {
        return legs.stream().anyMatch(l -> role.equals(l.role) && !l.terminal && !l.executionComplete);
    }

    void amend(String role, JsonNode order, BigDecimal size, BigDecimal price) {
        Map<String,String> amend = new LinkedHashMap<>(Map.of("instId",trade.getSymbol(),"tdMode","isolated",
                "posSide",side,"algoId",required(order,"algoId"),"newSz",fmt(size)));
        String prefix = stopRole(role) ? "Sl" : "Tp";
        if (price != null) {
            amend.put("new" + prefix + "TriggerPx",fmt(price));
            amend.put("new" + prefix + "TriggerPxType","mark");
            amend.put("new" + prefix + "OrdPx","-1");
        }
        var leg = legs.stream().filter(l -> l.clientId.equals(value(order,"algoClOrdId"))).findFirst().orElseThrow();
        String request = fmt(size) + "/" + fmt(price == null ? positive(order,stopRole(role) ? "slTriggerPx" : "tpTriggerPx") : price);
        long now = System.currentTimeMillis();
        if (request.equals(leg.amendRequest) && leg.amendRetryAt != null && now < leg.amendRetryAt) return;
        if (!request.equals(leg.amendRequest)) leg.amendAttempts = 0;
        leg.amendRequest = request;
        leg.amendAttempts++;
        leg.amendRetryAt = now + Math.min(30_000L,1_000L << Math.min(5,leg.amendAttempts - 1));
        leg.amendError = "AWAITING_EXCHANGE_CONFIRMATION";
        repository.saveAndFlush(leg);
        try {
            acceptedWrite(gateway.amendAlgoOrder(amend,context(trade,TradingOperationType.AMEND_PROTECTION)));
        } catch (RuntimeException ex) {
            leg.amendError = ex.getClass().getSimpleName();
            repository.saveAndFlush(leg);
            log.warn("Protection amendment pending tradeId={} role={} attempts={} reason={}",
                    trade.getId(),role,leg.amendAttempts,leg.amendError);
            throw ex;
        }
    }

    void cancel(SingleSymbolProtectionLeg leg, JsonNode order) {
        if ("conditional".equals(leg.orderType)) {
            acceptedWrite(gateway.cancelAlgoOrder(Map.of("instId",trade.getSymbol(),"algoId",required(order,"algoId"))));
        } else {
            acceptedWrite(gateway.cancelOrder(Map.of("instId",trade.getSymbol(),"clOrdId",leg.clientId)));
        }
    }

    static boolean stopRole(String role) { return "S".equals(role) || "A".equals(role); }

    private static void acceptedWrite(JsonNode response) {
        if (response != null && !value(response,"code").isBlank() && !"0".equals(value(response,"code")))
            throw OkxApiRejectedException.fromResponse(response,"Exit order rejected " + value(response,"code"));
        accepted(response);
    }
}
