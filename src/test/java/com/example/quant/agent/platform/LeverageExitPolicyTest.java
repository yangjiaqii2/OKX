package com.example.quant.agent.platform;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LeverageExitPolicyTest {
    private final TradingAgentEntity agent = new TradingAgentEntity();
    private final ExitPolicyResolver resolver = new ExitPolicyResolver();
    private final ExitPolicy base = resolver.resolve(agent, "ETH-USDT-SWAP");

    @Test void seventyFiveTimesLadderAndEarlyBreakEvenUseEffectiveRisk() {
        var policy = ExitPolicyResolver.calibrate(agent, base.withRiskPct(n("0.60")), 75);
        assertThat(policy.tp1R()).isGreaterThanOrEqualTo(n("0.65"));
        assertThat(policy.tp1R().multiply(n("45")).setScale(2, RoundingMode.HALF_UP)).isEqualByComparingTo("30");
        assertThat(policy.tp2R()).isGreaterThanOrEqualTo(n("1.35"));
        assertThat(policy.tp3R()).isGreaterThanOrEqualTo(n("2.10"));
        var grossR = policy.tp1R().multiply(policy.tp1Pct()).add(policy.tp2R().multiply(policy.tp2Pct()))
                .add(policy.tp3R().multiply(n("100").subtract(policy.tp1Pct()).subtract(policy.tp2Pct())))
                .movePointLeft(2);
        assertThat(grossR.setScale(4, RoundingMode.HALF_UP)).isEqualByComparingTo("1.4114");
        checkLadder(policy);

        var early = SingleSymbolLadderExecution.effectiveEarlyBreakEvenR(SymbolProfile.MAJOR, 75, policy);
        assertThat(early).isEqualByComparingTo("0.50").isLessThan(policy.tp1R());
        var move = policy.effectiveRiskFraction().multiply(early);
        assertThat(move).isGreaterThanOrEqualTo(policy.costFraction().multiply(n("1.10")));
        var roe = move.multiply(n("75"));
        assertThat(roe.multiply(n("4000"))).isEqualByComparingTo("900").isLessThan(n("1000"));
        assertThat(roe.multiply(n("70"))).isEqualByComparingTo("15.75").isGreaterThan(n("3.70"));
    }

    @ParameterizedTest
    @CsvSource({"25,1.28,2.60,4", "49,0.70,1.40,2.20", "50,0.65,1.35,2.10", "75,0.65,1.35,2.10"})
    void appliesTierCapsHardFloorsAndStageLockRepairs(int leverage, String first, String second, String third) {
        var input = base.withRiskPct(BigDecimal.ONE).withLadder(n("2"), n("3"), n("4"), n("1.9"), n("2.9"));
        var policy = ExitPolicyResolver.calibrate(agent, input, leverage);
        assertThat(policy.tp1R()).isEqualByComparingTo(first);
        assertThat(policy.tp2R()).isEqualByComparingTo(second);
        assertThat(policy.tp3R()).isEqualByComparingTo(third);
        assertThat(policy.stage1LockR()).isEqualByComparingTo(policy.tp1R().multiply(n("0.45")));
        assertThat(policy.stage2LockR()).isEqualByComparingTo(policy.tp1R());
        checkLadder(policy);
    }

    @ParameterizedTest
    @CsvSource({"25,0.55,0.70", "50,0.50,0.65"})
    void keepsGeneratedStagesSpacedAboveManualFirstTarget(int leverage, String gap2, String gap3) {
        resolver.setOverrides(agent, "ETH-USDT-SWAP", Map.of("tp1R", "2"));
        var input = base.withLadder(n("2"), n("2.05"), n("2.10"), n("0"), n("1"));
        var policy = ExitPolicyResolver.calibrate(agent, input, leverage);
        assertThat(policy.tp1R()).isEqualByComparingTo("2");
        assertThat(policy.tp2R().subtract(policy.tp1R())).isEqualByComparingTo(gap2);
        assertThat(policy.tp3R().subtract(policy.tp2R())).isEqualByComparingTo(gap3);
        checkLadder(policy);
    }

    @Test void capsGeneratedAllocationsAndReservesTheRemainderAroundManualOverrides() {
        var proposal = ExitPolicy.JSON.createObjectNode().put("rPct", "0.60").put("tp1R", "1")
                .put("tp2R", "2").put("tp3R", "3").put("stage1LockR", "0.25").put("stage2LockR", "1")
                .put("tp1Pct", "68").put("tp2Pct", "30");
        var input = ExitPolicyResolver.forTrade(agent, base, proposal).policy();
        assertThat(ExitPolicyResolver.calibrate(agent, input, 24)).isEqualTo(input);
        var capped = ExitPolicyResolver.calibrate(agent, input, 75);
        assertThat(capped.tp1Pct()).isEqualByComparingTo("40");
        assertThat(capped.tp2Pct()).isEqualByComparingTo("30");

        proposal.put("tp1Pct", "43").put("tp2Pct", "48");
        var both = ExitPolicyResolver.calibrate(agent, ExitPolicyResolver.forTrade(agent, base, proposal).policy(), 75);
        assertThat(both.tp1Pct()).isEqualByComparingTo("40");
        assertThat(both.tp2Pct()).isEqualByComparingTo("40");

        resolver.setOverrides(agent, "ETH-USDT-SWAP", Map.of("tp1Pct", "60"));
        proposal.put("tp2Pct", "35");
        var mixed = ExitPolicyResolver.calibrate(agent, ExitPolicyResolver.forTrade(agent, base, proposal).policy(), 75);
        assertThat(mixed.tp1Pct()).isEqualByComparingTo("60");
        assertThat(mixed.tp2Pct()).isEqualByComparingTo("20");

        resolver.setOverrides(agent, "ETH-USDT-SWAP", Map.of("tp2Pct", "55"));
        mixed = ExitPolicyResolver.calibrate(agent, ExitPolicyResolver.forTrade(agent, base, proposal).policy(), 75);
        assertThat(mixed.tp1Pct()).isEqualByComparingTo("25");
        assertThat(mixed.tp2Pct()).isEqualByComparingTo("55");

        resolver.setOverrides(agent, "ETH-USDT-SWAP", Map.of("tp1Pct", "60", "tp2Pct", "35"));
        var fixed = ExitPolicyResolver.calibrate(agent, ExitPolicyResolver.forTrade(agent, base, proposal).policy(), 75);
        assertThat(fixed.tp1Pct()).isEqualByComparingTo("60");
        assertThat(fixed.tp2Pct()).isEqualByComparingTo("35");
    }

    @ParameterizedTest
    @CsvSource({"25,0.70,1.40,2.20", "75,0.65,1.35,2.10"})
    void raisesGeneratedTargetsBelowTheHardFloors(int leverage, String first, String second, String third) {
        var input = base.withLadder(n(".2"), n(".4"), n(".6"), n(".1"), n(".3"));
        var policy = ExitPolicyResolver.calibrate(agent, input, leverage);
        assertThat(policy.tp1R()).isEqualByComparingTo(first);
        assertThat(policy.tp2R()).isEqualByComparingTo(second);
        assertThat(policy.tp3R()).isEqualByComparingTo(third);
        checkLadder(policy);
    }

    @Test void rejectsFixedTargetsThatLeaveNoRoomForGeneratedFloors() {
        resolver.setOverrides(agent, "ETH-USDT-SWAP", Map.of("tp3R", "1.80"));
        var input = base.withLadder(n(".3"), n(".8"), n("1.80"), n(".1"), n(".4"));
        assertThatThrownBy(() -> ExitPolicyResolver.calibrate(agent, input, 75))
                .isInstanceOf(ExitPolicyResolver.LeveragePolicyConflict.class);
    }

    @Test void preservesManualFieldsAndLowLeveragePolicy() {
        resolver.setOverrides(agent, "ETH-USDT-SWAP", Map.of("tp1R", "1.4", "stage1LockR", "0.7"));
        var input = resolver.resolve(agent, "ETH-USDT-SWAP").withLadder(n("1.4"), n("2"), n("3"), n(".7"), n("1"));
        var calibrated = ExitPolicyResolver.calibrate(agent, input, 75);
        assertThat(calibrated.tp1R()).isEqualByComparingTo("1.4");
        assertThat(calibrated.stage1LockR()).isEqualByComparingTo(".7");
        checkLadder(calibrated);
        assertThat(ExitPolicyResolver.calibrate(agent, input, 10)).isEqualTo(input);
        assertThat(ExitPolicyResolver.calibrate(agent, input, 20)).isEqualTo(input);
    }

    @Test void defersToTp1WhenTheEarlyThresholdReachesOrExceedsTheFirstTarget() {
        var policy = base.withRiskPct(n("1")).withLadder(n(".50"), n("1"), n("2"), n("0"), n("0"));
        assertThat(SingleSymbolLadderExecution.effectiveEarlyBreakEvenR(SymbolProfile.MAJOR, 75, policy)).isNull();
        assertThat(SingleSymbolLadderExecution.effectiveEarlyBreakEvenR(SymbolProfile.MAJOR, 25, base.withRiskPct(n("0.40")))).isNull();
    }

    private static void checkLadder(ExitPolicy p) {
        assertThat(p.tp1R()).isPositive().isLessThan(p.tp2R());
        assertThat(p.tp2R()).isLessThan(p.tp3R());
        assertThat(p.stage1LockR()).isNotNegative().isLessThan(p.tp1R());
        assertThat(p.stage2LockR()).isGreaterThanOrEqualTo(p.stage1LockR()).isLessThan(p.tp2R());
    }

    private static BigDecimal n(String value) { return new BigDecimal(value); }
}
