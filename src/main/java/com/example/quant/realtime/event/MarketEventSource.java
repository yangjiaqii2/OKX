package com.example.quant.realtime.event;

import java.util.Set;

/**
 * 行情事件源抽象：实盘由 OKX WS 实现（P4），历史验证由回放驱动实现（P2）。
 */
public interface MarketEventSource {
    void subscribe(String symbol, MarketEventListener listener);

    void unsubscribe(String symbol, MarketEventListener listener);

    Set<String> subscribedSymbols();

    void start();

    void stop();
}
