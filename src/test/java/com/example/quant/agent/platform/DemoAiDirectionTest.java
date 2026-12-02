package com.example.quant.agent.platform;

import com.example.quant.ai.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static com.example.quant.agent.platform.AgentEntryDirection.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class DemoAiDirectionTest {
    final UserLlmProfileService profiles = mock(UserLlmProfileService.class);
    final AiAnalysisService model = mock(AiAnalysisService.class);
    final SingleSymbolAiAdvisor advisor = new SingleSymbolAiAdvisor(profiles, model);
    final TradingAgentEntity agent = new TradingAgentEntity();
    final LlmRuntimeConfig config = new LlmRuntimeConfig("test", "test", "demo-model");

    @BeforeEach void setup() {
        agent.setUserName("alice");
        agent.setRunMode(TradingAgentRunMode.AUTO);
        agent.setDirectionPreference(TradingAgentDirection.BOTH);
        when(profiles.resolveRuntimeConfig("alice", null)).thenReturn(Optional.of(config));
    }

    private SingleSymbolAiAdvisor.AiTradePlan plan(AgentEntryDirection mode, String signal,
                                                    int sl, int tp) {
        agent.setEntryDirection(mode);
        var reply = new ObjectMapper().createObjectNode().put("direction", signal)
                .put("slPrice", sl).put("tpPrice", tp);
        when(model.completeJson(eq(config), anyString(), anyString())).thenReturn(reply);
        return advisor.analyze(agent, "INJ-USDT-SWAP", new BigDecimal("100"), null, null);
    }

    @Test void sameLongSignalPreservesRiskWhenReversed() {
        var follow = plan(FOLLOW, "LONG", 99, 102);
        var reverse = plan(REVERSE, "LONG", 99, 102);
        assertThat(follow.direction()).isEqualTo("LONG");
        assertThat(follow.slPrice()).isEqualByComparingTo("99");
        assertThat(follow.tpPrice()).isEqualByComparingTo("102");
        assertThat(reverse.direction()).isEqualTo("SHORT");
        assertThat(reverse.slPrice()).isEqualByComparingTo("101");
        assertThat(reverse.tpPrice()).isEqualByComparingTo("98");
        assertThat(reverse.signal()).isEqualTo(new SingleSymbolAiAdvisor.Signal("AI", "LONG", REVERSE));
    }

    @Test void invertedShortHonorsFinalSideConstraint() {
        agent.setDirectionPreference(TradingAgentDirection.LONG_ONLY);
        var allowed = plan(REVERSE, "SHORT", 101, 98);
        assertThat(allowed.direction()).isEqualTo("LONG");
        assertThat(allowed.slPrice()).isEqualByComparingTo("99");
        assertThat(allowed.tpPrice()).isEqualByComparingTo("102");
        var skip = plan(REVERSE, "LONG", 99, 102);
        assertThat(skip.direction()).isNull();
        assertThat(skip.reason()).contains("LONG", "REVERSE", "SHORT", "LONG_ONLY");
        assertThat(plan(FOLLOW, "SHORT", 101, 98).direction()).isNull();
    }

    @Test void invalidOrUnavailableModelUsesUnflippedRule() {
        agent.setDirectionPreference(TradingAgentDirection.SHORT_ONLY);
        var invalid = plan(REVERSE, "FLAT", 0, 0);
        assertThat(invalid.direction()).isEqualTo("SHORT");
        assertThat(invalid.signal()).isEqualTo(new SingleSymbolAiAdvisor.Signal("RULE", null, REVERSE));
        when(profiles.resolveRuntimeConfig("alice", null)).thenReturn(Optional.empty());
        var missing = plan(REVERSE, "LONG", 99, 102);
        assertThat(missing.direction()).isEqualTo("SHORT");
        assertThat(missing.signal()).isEqualTo(invalid.signal());
    }

    @Test void exchangeAnalysisIncludesCurrentCostFloorAndFallsBackToAtrThenAgentRisk() {
        String symbol = "ETH-USDT-SWAP";
        ExitPolicy policy = new ExitPolicyResolver().resolve(agent, symbol).withRiskPct(new BigDecimal("1.7"));
        agent.setEntryDirection(FOLLOW);
        when(model.completeJson(eq(config), anyString(), contains("0.6%")))
                .thenReturn(new ObjectMapper().createObjectNode().put("direction", "LONG").put("slPrice", 102));
        var entry = new BigDecimal("100");
        var withAtr = advisor.analyze(agent, symbol, entry, null, new BigDecimal("0.8"), policy);
        assertThat(withAtr.signal().source()).isEqualTo("AI");
        assertThat(withAtr.slPrice()).isEqualByComparingTo("99.04");
        var noAtr = advisor.analyze(agent, symbol, entry, null, null, policy);
        assertThat(noAtr.slPrice()).isEqualByComparingTo("98.3");
        verify(model, times(2)).completeJson(eq(config), anyString(), contains("0.6%"));
        agent.setDirectionPreference(TradingAgentDirection.SHORT_ONLY);
        when(profiles.resolveRuntimeConfig("alice", null)).thenReturn(Optional.empty());
        assertThat(advisor.analyze(agent, symbol, entry, null, null, policy).slPrice()).isEqualByComparingTo("101.7");
        assertThat(advisor.analyze(agent, symbol, entry, null, null).slPrice()).isEqualByComparingTo("100.45");
    }

    @Test void paperUsesTheSavedEntryDirection() {
        agent.setRunMode(TradingAgentRunMode.PAPER);
        var paper = plan(REVERSE, "LONG", 99, 102);
        assertThat(paper.direction()).isEqualTo("SHORT");
        assertThat(paper.signal().mode()).isEqualTo(REVERSE);
    }
}
