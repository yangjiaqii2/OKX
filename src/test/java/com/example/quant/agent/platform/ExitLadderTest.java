package com.example.quant.agent.platform;

import com.example.quant.okxtrade.OkxInstrumentRules;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class ExitLadderTest {
    private static BigDecimal n(String value) { return new BigDecimal(value); }
    private final ExitPolicy policy = new ExitPolicyResolver().resolve(new TradingAgentEntity(), "BTC-USDT-SWAP");
    private final OkxInstrumentRules rules = new OkxInstrumentRules("BTC-USDT-SWAP", n("1"), "BTC", n("1"), n("1"), n("0.01"));

    @Test void targetsMirrorTheActualRiskInBothDirections() {
        var longTargets = ExitLadder.targets(n("100"), n("1"), true, policy, rules);
        var shortTargets = ExitLadder.targets(n("100"), n("1"), false, policy, rules);
        assertThat(longTargets.tp1()).isEqualByComparingTo("101.5");
        assertThat(longTargets.tp2()).isEqualByComparingTo("102.5");
        assertThat(longTargets.tp3()).isEqualByComparingTo("104");
        assertThat(shortTargets.tp1()).isEqualByComparingTo("98.5");
        assertThat(shortTargets.tp2()).isEqualByComparingTo("97.5");
        assertThat(shortTargets.tp3()).isEqualByComparingTo("96");
    }

    @Test void lotRemainderAlwaysBelongsToFinalExit() {
        var split = ExitLadder.split(n("11"), policy, rules);
        assertThat(split.tp1()).isEqualByComparingTo("3");
        assertThat(split.tp2()).isEqualByComparingTo("3");
        assertThat(split.tp3()).isEqualByComparingTo("5");
        assertThat(split.single()).isFalse();
        var single = ExitLadder.split(n("2"), policy, rules);
        assertThat(single.single()).isTrue();
        assertThat(single.tp3()).isEqualByComparingTo("2");
    }

    @Test void skippedMakerAndPartiallyFilledMakerUseDifferentBreakEvenPrices() {
        assertThat(ExitLadder.breakEven(n("100"), true, n("0.002"), n("0"), n("10000"), n("1"), n(".01")))
                .isEqualByComparingTo("100.20");
        // 30 USDT net realized, 7,000 USDT initial notional remains; round in the protective direction.
        assertThat(ExitLadder.breakEven(n("100"), true, n("0.002"), n("30"), n("10000"), n(".7"), n(".01")))
                .isEqualByComparingTo("99.78");
        assertThat(ExitLadder.breakEven(n("100"), false, n("0.002"), n("30"), n("10000"), n(".7"), n(".01")))
                .isEqualByComparingTo("100.22");
    }
}
