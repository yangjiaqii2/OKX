package com.example.quant.agent.platform;

import com.example.quant.account.ClosePositionRecordEntity;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

record SingleSymbolClosedPosition(BigDecimal realizedPnl, BigDecimal totalFeeUsdt, BigDecimal closePrice, Instant closedAt, BigDecimal fundingFeeUsdt) {
    SingleSymbolClosedPosition(BigDecimal pnl, BigDecimal fee, BigDecimal price, Instant closed) {
        this(pnl, fee, price, closed, null);
    }
    static SingleSymbolClosedPosition fromHistory(JsonNode response, TradingAgentEntity agent, BigDecimal size,
                                                  long earliest, long latest, ClosePositionRecordEntity receipt) {
        return fromHistory(response, agent, agent.getActiveSymbol(), size, earliest, latest, receipt);
    }

    static SingleSymbolClosedPosition fromHistory(JsonNode response, TradingAgentEntity agent, String symbol, BigDecimal size,
                                                  long earliest, long latest, ClosePositionRecordEntity receipt) {
        if (response == null || !"0".equals(response.path("code").asText()) || !response.path("data").isArray()) return null;
        SingleSymbolClosedPosition match = null;
        for (JsonNode row : response.path("data")) {
            String posSide = row.path("posSide").asText();
            String direction = "net".equals(posSide) ? row.path("direction").asText() : posSide;
            long opened = row.path("cTime").asLong(), closed = row.path("uTime").asLong();
            if (!symbol.equalsIgnoreCase(row.path("instId").asText())
                    || !"isolated".equals(row.path("mgnMode").asText())
                    || !agent.getActivePositionSide().equalsIgnoreCase(direction)
                    || !List.of("2", "3", "5").contains(row.path("type").asText())
                    || agent.getArchivedAt() != null && closed > agent.getArchivedAt().toEpochMilli()
                    || opened < earliest || opened > latest || closed < opened) continue;
            BigDecimal closedSize = number(row, "closeTotalPos"), price = number(row, "closeAvgPx");
            BigDecimal pnl = number(row, "realizedPnl"), fee = number(row, "fee");
            if (closedSize == null || size.compareTo(closedSize.abs()) != 0 || price == null || price.signum() <= 0
                    || fee == null || pnl == null) continue;
            if (receipt != null && (closed < receipt.getCreatedAt().toEpochMilli() - 1000
                    || closed > receipt.getUpdatedAt().toEpochMilli() + 1000
                    || price.compareTo(receipt.getAvgPx()) != 0)) continue;
            if (match != null) return null;
            match = new SingleSymbolClosedPosition(pnl, fee.negate(), price, Instant.ofEpochMilli(closed), number(row, "fundingFee"));
        }
        return match;
    }

    static BigDecimal number(JsonNode row, String key) {
        try {
            return new BigDecimal(row.path(key).asText());
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
