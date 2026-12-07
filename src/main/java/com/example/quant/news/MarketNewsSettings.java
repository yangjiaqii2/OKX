package com.example.quant.news;

import java.time.Instant;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("quant.news")
public record MarketNewsSettings(
        @DefaultValue("true") boolean enabled,
        List<Instant> macroEvents,
        List<String> rssFeeds,
        String cryptopanicApiKey,
        @DefaultValue("developer") String cryptopanicPlan,
        String finnhubApiKey) {
    public MarketNewsSettings {
        macroEvents = macroEvents == null ? List.of() : List.copyOf(macroEvents);
        rssFeeds = rssFeeds == null ? List.of() : rssFeeds.stream().filter(s -> !s.isBlank()).distinct().toList();
    }

    boolean hasFinnhub() {
        return finnhubApiKey != null && !finnhubApiKey.isBlank();
    }

    boolean hasCryptoPanic() {
        return cryptopanicApiKey != null && !cryptopanicApiKey.isBlank();
    }
}
