package com.example.quant.crypto.filter;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class UniverseHardFilterFunnelTest {

    @Test
    void recordsExactAcceptedAndRejectedCountsInFunnel() {
        UniverseFilter passEven = new UniverseFilter() {
            @Override
            public String name() {
                return "even_check";
            }

            @Override
            public FilterResult apply(FilterContext context) {
                return context.instId().endsWith("2") || context.instId().endsWith("4")
                        ? FilterResult.pass(name())
                        : FilterResult.reject(name(), "ODD");
            }
        };
        UniverseHardFilter hardFilter = new UniverseHardFilter(List.of(passEven));

        List<FilterContext> inputs = List.of(
                context("COIN1"),
                context("COIN2"),
                context("COIN3"),
                context("COIN4"),
                context("COIN5")
        );

        FilterOutcome outcome = hardFilter.applyBatch(inputs);
        assertEquals(2, outcome.passed().size());
        assertEquals(3, outcome.rejected().size());
        assertEquals(2, outcome.funnel().accepted());
        assertEquals(3, outcome.funnel().rejected());
        assertEquals(5, outcome.funnel().stages().get("universe_inputs"));
        assertEquals(2, outcome.funnel().stages().get("after_even_check"));
    }

    private static FilterContext context(String instId) {
        return new FilterContext(instId, instId, BigDecimal.TEN, BigDecimal.valueOf(1_000_000),
                null, null, null, null, null);
    }
}
