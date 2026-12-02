package com.example.quant.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 启动时输出脱敏后的关键生效配置快照，避免 YAML 缩进或环境变量覆盖静默失效。
 */
@Component
public class EffectiveConfigSnapshotLogger {
    private static final Logger log = LoggerFactory.getLogger(EffectiveConfigSnapshotLogger.class);

    private final TradingProperties tradingProperties;
    private final AgentProperties agentProperties;
    private final int schedulingPoolSize;

    public EffectiveConfigSnapshotLogger(
            TradingProperties tradingProperties,
            AgentProperties agentProperties,
            @Value("${quant.scheduling.pool-size:8}") int schedulingPoolSize
    ) {
        this.tradingProperties = tradingProperties;
        this.agentProperties = agentProperties;
        this.schedulingPoolSize = schedulingPoolSize;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void logEffectiveConfigSnapshot() {
        AgentProperties.Providers providers = agentProperties.selection().providers();
        AgentProperties.Providers.CoinGecko cg = providers.getCoingecko();
        AgentProperties.Providers.Derivatives deriv = providers.derivatives();
        log.info(
                "Effective config snapshot: tradingMode={}, autoTradeEnabled={}, deepAnalysisLimit={}, "
                        + "deepAnalysisConcurrency={}, topCandidateLimit={}, scanRoundTimeoutSec={}, "
                        + "schedulingPoolSize={}, coingeckoEnabled={}, coingeckoMode={}, coingeckoRpm={}, "
                        + "oiEnabled={}, fundingEnabled={}, extremeFundingRate={}, recoveryEnabled={}",
                tradingProperties.mode(),
                agentProperties.autoTrade().enabled(),
                agentProperties.deepAnalysisLimit(),
                agentProperties.selection().deepAnalysisConcurrency(),
                agentProperties.topCandidateLimit(),
                agentProperties.timeout().scanRoundTimeoutSeconds(),
                Math.max(SchedulingConfig.MIN_POOL_SIZE, schedulingPoolSize),
                cg.isEnabled(),
                cg.getApiMode(),
                cg.getRateLimitPerMinute(),
                deriv.openInterestEnabled(),
                deriv.fundingEnabled(),
                deriv.extremeFundingRate(),
                agentProperties.recovery().enabled()
        );
    }
}
