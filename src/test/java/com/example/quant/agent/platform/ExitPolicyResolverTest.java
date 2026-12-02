package com.example.quant.agent.platform;

import com.example.quant.agent.exit.NetProfitExitPolicy;
import com.example.quant.ai.AiAnalysisService;
import com.example.quant.ai.LlmRuntimeConfig;
import com.example.quant.ai.UserLlmProfileService;
import com.example.quant.auth.AuthUserContext;
import com.example.quant.config.SingleSymbolProperties;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class ExitPolicyResolverTest {
    @Test
    void bindsDeploymentOverridesForFullInstrumentIds() {
        var source = new MapConfigurationPropertySource(Map.of(
                "quant.single-symbol.exit-defaults.tp1-pct", "27",
                "quant.single-symbol.exit-symbols[BTC-USDT-SWAP].slip-pct", "0.018"));
        var properties = new Binder(source).bind("quant.single-symbol", SingleSymbolProperties.class).get();
        var resolver = new ExitPolicyResolver(properties, null);
        var policy = resolver.resolve(fixed("BTC-USDT-SWAP"), "BTC-USDT-SWAP");
        assertThat(policy.tp1Pct()).isEqualByComparingTo("27");
        assertThat(policy.slipPct()).isEqualByComparingTo("0.018");
    }

    @Test
    void reportQueriesOnlyAuthenticatedOwner() {
        var agents = mock(TradingAgentRepository.class);
        var service = new TradingAgentService(agents, null, null, null, ExitPolicy.JSON);
        when(agents.findByUserNameOrderByUpdatedAtDesc("alice")).thenReturn(List.of(fixed("ETH-USDT-SWAP")));
        var report = AuthUserContext.callAs("alice", service::exitCostReportForCurrentUser);
        assertThat(report.filteredAgents()).isOne();
        assertThatThrownBy(() -> AuthUserContext.callAs(null, service::exitCostReportForCurrentUser))
                .hasMessage("Authenticated account required");
        verify(agents).findByUserNameOrderByUpdatedAtDesc("alice");
        verifyNoMoreInteractions(agents);
    }

    @Test
    void resolvesEachFieldIndependentlyAndClearingOverridesRestoresInheritance() {
        var properties = new SingleSymbolProperties();
        properties.setExitDefaults(Map.of("r-pct", "0.7", "fee-pct", "0.09"));
        properties.setExitSymbols(Map.of("ETH-USDT-SWAP", Map.of("r-pct", "0.65", "slip-pct", "0.03")));
        var resolver = new ExitPolicyResolver(properties, null);
        var agent = fixed("ETH-USDT-SWAP");
        resolver.setOverrides(agent, agent.getActiveSymbol(), Map.of("rPct", "0.62", "feePct", "0.055"));
        var result = resolver.describe(agent, agent.getActiveSymbol());
        assertThat(result.policy().rPct()).isEqualByComparingTo("0.62");
        assertThat(result.policy().slipPct()).isEqualByComparingTo("0.03");
        assertThat(result.policy().feeSource()).isEqualTo("AGENT_FALLBACK");
        assertThat(result.policy().costFraction()).isEqualByComparingTo("0.0017");
        assertThat(result.sources()).containsEntry("rPct", "AGENT").containsEntry("slipPct", "SYMBOL");
        resolver.setOverrides(agent, agent.getActiveSymbol(), Map.of());
        assertThat(agent.getExitPolicyOverrides()).isNull();
        assertThat(resolver.resolve(agent, agent.getActiveSymbol()).rPct()).isEqualByComparingTo("0.65");
        assertThat(resolver.resolve(agent, "BTC-USDT-SWAP").slipPct()).isEqualByComparingTo("0.01");
        assertThat(resolver.resolve(agent, "SOL-USDT-SWAP").rPct()).isEqualByComparingTo("0.7");
    }

    @Test
    void freezesAccountFeeUnderTheOwnerAndFallsBackWhenFeeLookupFails() {
        var fees = mock(NetProfitExitPolicy.class);
        var resolver = new ExitPolicyResolver(new SingleSymbolProperties(), fees);
        var agent = fixed("BTC-USDT-SWAP");
        when(fees.feeRatesForBoundAccount(agent.getActiveSymbol())).thenAnswer(invocation -> {
            assertThat(AuthUserContext.currentUsername()).contains("alice");
            return new NetProfitExitPolicy.FeeRates(BigDecimal.ZERO, new BigDecimal("0.00035"));
        }).thenThrow(new IllegalStateException("unavailable"));
        var actual = AuthUserContext.callAs("other", () -> {
            ExitPolicy result = resolver.resolveForAccount(agent, agent.getActiveSymbol());
            assertThat(AuthUserContext.currentUsername()).contains("other");
            return result;
        });
        assertThat(actual.feePct()).isEqualByComparingTo("0.035");
        assertThat(actual.feeSource()).isEqualTo("OKX_ACCOUNT_TAKER");
        assertThat(ExitPolicy.fromJson(actual.toJson())).isEqualTo(actual);
        var fallback = resolver.resolveForAccount(agent, agent.getActiveSymbol());
        assertThat(fallback.feePct()).isEqualByComparingTo("0.05");
        assertThat(fallback.feeSource()).isEqualTo("SYSTEM_FALLBACK");
    }

    @Test
    void rejectsUnsafeOrUnsupportedOverridesWithoutPersistingThem() {
        var resolver = new ExitPolicyResolver();
        var agent = fixed("BTC-USDT-SWAP");
        for (var overrides : List.of(Map.of("tp1Pct", "70", "tp2Pct", "30"), Map.of("tp3Type", "POST_ONLY"),
                Map.of("tp1R", "1", "tp2R", "1"), Map.of("stopType", "POST_ONLY"), Map.of("singleTpLevel", "0"),
                Map.of("postOnlyMaxRetries", "1.5"), Map.of("rPct", "0"), Map.of("slipPct", "-1"),
                Map.of("feeSource", "actual"))) {
            assertThatThrownBy(() -> resolver.setOverrides(agent, agent.getActiveSymbol(), overrides))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThat(agent.getExitPolicyOverrides()).isNull();
        }
    }

    @Test
    void mergesOnlyMissingStrategyFieldsAndRetainsAccountCosts() {
        var resolver = new ExitPolicyResolver();
        var agent = fixed("BTC-USDT-SWAP");
        resolver.setOverrides(agent, agent.getActiveSymbol(), Map.of("tp1Pct", "80", "rPct", "1.2"));
        var base = resolver.resolve(agent, agent.getActiveSymbol()).withFeePct(new BigDecimal("0.035"));
        var proposed = ExitPolicy.JSON.createObjectNode().put("rPct", "0.5").put("tp1R", "1.1")
                .put("tp2R", "1.7").put("tp3R", "2.6").put("tp1Pct", "33").put("tp2Pct", "12")
                .put("stage1LockR", "0.25").put("stage2LockR", "1.2").put("feePct", "0").put("slipPct", "0");
        var merged = ExitPolicyResolver.forTrade(agent, base, proposed);
        assertThat(merged.policy().tp1Pct()).isEqualByComparingTo("80");
        assertThat(merged.policy().tp2Pct()).isEqualByComparingTo("12");
        assertThat(merged.policy().rPct()).isEqualByComparingTo("1.2");
        assertThat(merged.policy().feeSource()).isEqualTo("OKX_ACCOUNT_TAKER");
        assertThat(merged.policy().feePct()).isEqualByComparingTo("0.035");
        assertThat(merged.policy().slipPct()).isEqualByComparingTo("0.01");
        proposed.put("tp2Pct", "21");
        assertThat(ExitPolicyResolver.forTrade(agent, base, proposed).policy()).isNull();
        proposed.remove("stage1LockR");
        assertThat(ExitPolicyResolver.forTrade(agent, base, proposed).reason()).contains("stage1LockR", "跳过");
        assertThat(ExitPolicyResolver.forTrade(agent, base, null).policy()).isNull();
    }

    @Test
    void reversedModelSignalUsesTheSameGeneratedRiskMultiplesForTheFinalSide() {
        var agent = fixed("BTC-USDT-SWAP");
        agent.setDirectionPreference(TradingAgentDirection.BOTH);
        agent.setEntryDirection(AgentEntryDirection.REVERSE);
        var config = new LlmRuntimeConfig("test", "test", "mock-model");
        var profiles = mock(UserLlmProfileService.class);
        var model = mock(AiAnalysisService.class);
        when(profiles.resolveRuntimeConfig("alice", null)).thenReturn(Optional.of(config));
        var reply = ExitPolicy.JSON.createObjectNode().put("direction", "SHORT");
        reply.putObject("exitPlan").put("rPct", "0.7").put("tp1R", "1.2").put("tp2R", "2.3")
                .put("tp3R", "3.6").put("tp1Pct", "25").put("tp2Pct", "35").put("stage1LockR", "0.3")
                .put("stage2LockR", "1.4");
        when(model.completeJson(eq(config), contains("exitPlan"), contains("stage2LockR"))).thenReturn(reply);
        var base = new ExitPolicyResolver().resolve(agent, agent.getActiveSymbol());
        var decision = new SingleSymbolAiAdvisor(profiles, model)
                .analyze(agent, agent.getActiveSymbol(), new BigDecimal("100"), null, null, base);
        assertThat(decision.direction()).isEqualTo("LONG");
        var generated = ExitPolicyResolver.forTrade(agent, base, decision.exitPlan());
        assertThat(generated.policy().stage2LockR()).isEqualByComparingTo("1.4");
        assertThat(generated.policy().tp3R()).isEqualByComparingTo("3.6");
    }

    @Test
    void reportSkipsPaperAndUnboundAndKeepsOnlyStrictlyFilteredConfigsWithRoundedUpRecommendation() {
        var resolver = new ExitPolicyResolver();
        var eth = fixed("ETH-USDT-SWAP");
        resolver.setOverrides(eth, eth.getActiveSymbol(), Map.of("feePct", "0.051", "rPct", "0.60"));
        var boundary = fixed("SOL-USDT-SWAP");
        resolver.setOverrides(boundary, boundary.getActiveSymbol(), Map.of("rPct", "0.60"));
        var paper = fixed("ETH-USDT-SWAP");
        paper.setRunMode(TradingAgentRunMode.PAPER);
        var report = ExitCostMigrationReport.forAgents(List.of(eth, boundary, fixed("BTC-USDT-SWAP"), paper, fixed(null)), resolver);
        assertThat(report.scannedAgents()).isEqualTo(3);
        assertThat(report.filteredAgents()).isOne();
        var row = report.agents().get(0);
        assertThat(row.requiredRPct()).isEqualByComparingTo("0.606");
        assertThat(row.recommendedRPct()).isEqualByComparingTo("0.61");
        assertThat(row.reason()).isEqualTo("R_BELOW_THREE_TIMES_COST");
        assertThat(row.feeSource()).isEqualTo("AGENT_FALLBACK");
    }

    private static TradingAgentEntity fixed(String symbol) {
        var agent = new TradingAgentEntity();
        agent.setUserName("alice");
        agent.setMode(TradingAgentMode.SINGLE_SYMBOL);
        agent.setRunMode(TradingAgentRunMode.AUTO);
        agent.setActiveSymbol(symbol);
        return agent;
    }
}
