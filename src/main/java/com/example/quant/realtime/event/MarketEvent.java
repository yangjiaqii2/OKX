package com.example.quant.realtime.event;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * 统一行情事件抽象：实盘（P4 LiveWsSource）与历史回放（P2 ReplayMarketEventSource）共用，
 * 确保 P5 规则引擎在实盘与回放中运行完全一致的代码路径。
 */
public sealed interface MarketEvent permits
        MarketEvent.CandleEvent,
        MarketEvent.TickEvent,
        MarketEvent.MarkEvent,
        MarketEvent.BookEvent,
        MarketEvent.TradeEvent {

    String symbol();

    Instant eventTime();

    Instant receivedAt();

    record CandleEvent(
            String symbol,
            String bar,
            Instant openTime,
            BigDecimal open,
            BigDecimal high,
            BigDecimal low,
            BigDecimal close,
            BigDecimal volume,
            boolean confirmed,
            Instant eventTime,
            Instant receivedAt
    ) implements MarketEvent {
    }

    record TickEvent(
            String symbol,
            BigDecimal lastPrice,
            BigDecimal bidPrice,
            BigDecimal askPrice,
            BigDecimal volume24h,
            Instant eventTime,
            Instant receivedAt
    ) implements MarketEvent {
    }

    /** OKX risk/trigger price, independent of order-book and traded prices. */
    record MarkEvent(String symbol, BigDecimal price, Instant eventTime, Instant receivedAt) implements MarketEvent {}

    record BookLevel(BigDecimal price, BigDecimal size) {
    }

    record BookEvent(
            String symbol,
            List<BookLevel> bids,
            List<BookLevel> asks,
            Long checksum,
            Instant eventTime,
            Instant receivedAt
    ) implements MarketEvent {
    }

    record TradeEvent(
            String symbol,
            String tradeId,
            String side,
            BigDecimal price,
            BigDecimal size,
            Instant eventTime,
            Instant receivedAt
    ) implements MarketEvent {
    }
}
