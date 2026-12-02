package com.example.quant.realtime.event;

@FunctionalInterface
public interface MarketEventListener {
    void onEvent(MarketEvent event);
}
