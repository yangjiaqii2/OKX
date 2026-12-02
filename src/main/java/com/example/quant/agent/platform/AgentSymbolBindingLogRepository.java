package com.example.quant.agent.platform;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AgentSymbolBindingLogRepository extends JpaRepository<AgentSymbolBindingLogEntity, Long> {
    List<AgentSymbolBindingLogEntity> findByAgentIdOrderByCreatedAtDesc(Long agentId);
}
