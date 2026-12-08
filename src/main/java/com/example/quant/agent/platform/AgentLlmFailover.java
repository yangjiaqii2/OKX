package com.example.quant.agent.platform;

import com.example.quant.ai.LlmRuntimeConfig;
import com.example.quant.ai.UserLlmProfileService;
import java.util.List;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Request-local cursor. Follow-up prompts stay on the working profile. */
final class AgentLlmFailover {
    private static final Logger log = LoggerFactory.getLogger(AgentLlmFailover.class);
    private static final Pattern HTTP_STATUS = Pattern.compile("HTTP [1-5][0-9]{2}\\b");

    private final List<LlmRuntimeConfig> configs;
    private final Long agentId;
    private int index;

    private AgentLlmFailover(List<LlmRuntimeConfig> configs, Long agentId) {
        this.configs = configs;
        this.agentId = agentId;
    }

    static AgentLlmFailover resolve(UserLlmProfileService profiles, String owner, Long preferredId, Long agentId) {
        var configs = profiles.resolveRuntimeConfigs(owner, preferredId);
        if (configs == null || configs.isEmpty()) {
            configs = profiles.resolveRuntimeConfig(owner, preferredId).stream().toList();
        }
        return new AgentLlmFailover(configs, agentId);
    }

    boolean isEmpty() {
        return configs.isEmpty();
    }

    String modelName() {
        return configs.get(index).modelName();
    }

    <T> T attempt(String symbol, Function<LlmRuntimeConfig, T> request) {
        while (true) {
            try {
                return request.apply(configs.get(index));
            } catch (RuntimeException ex) {
                boolean canSwitch = index + 1 < configs.size() && !Thread.currentThread().isInterrupted();
                log.warn("LLM request failed agentId={} symbol={} model={} error={} nextModel={}",
                        agentId, symbol, modelName(), errorSummary(ex),
                        canSwitch ? configs.get(index + 1).modelName() : "<none>");
                if (!canSwitch) throw ex;
                index++;
            }
        }
    }

    // Provider errors can echo request data. Log only the status or exception type.
    private static String errorSummary(RuntimeException ex) {
        var status = HTTP_STATUS.matcher(String.valueOf(ex.getMessage()));
        if (status.find()) return status.group();
        return (ex.getCause() == null ? ex : ex.getCause()).getClass().getSimpleName();
    }
}
