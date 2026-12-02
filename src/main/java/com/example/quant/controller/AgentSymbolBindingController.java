package com.example.quant.controller;

import com.example.quant.agent.platform.AgentSymbolBindingLogEntity;
import com.example.quant.agent.platform.AgentSymbolBindingService;
import com.example.quant.auth.AuthUserContext;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/quant/agents/{agentId}/binding")
public class AgentSymbolBindingController {
    private final AgentSymbolBindingService bindingService;

    public AgentSymbolBindingController(AgentSymbolBindingService bindingService) {
        this.bindingService = bindingService;
    }

    @PostMapping
    public AgentSymbolBindingService.BindResult bind(
            @PathVariable Long agentId,
            @RequestBody AgentSymbolBindingService.BindRequest request
    ) {
        return bindingService.bind(currentUser(), agentId, request);
    }

    @PostMapping("/renew")
    public AgentSymbolBindingService.BindResult renew(
            @PathVariable Long agentId,
            @RequestParam(defaultValue = "180") int additionalMinutes
    ) {
        return bindingService.renew(currentUser(), agentId, additionalMinutes);
    }

    @DeleteMapping
    public AgentSymbolBindingService.BindResult unbind(
            @PathVariable Long agentId,
            @RequestParam(required = false) String reason
    ) {
        return bindingService.unbind(currentUser(), agentId, reason);
    }

    @GetMapping("/logs")
    public List<AgentSymbolBindingLogEntity> logs(@PathVariable Long agentId) {
        return bindingService.bindingLogs(agentId);
    }

    @GetMapping("/active-symbols")
    public Map<String, Object> activeSymbols(@PathVariable Long agentId) {
        return Map.of("agentId", agentId, "activeSymbols", bindingService.activeBoundSymbols());
    }

    private static String currentUser() {
        return AuthUserContext.currentUsername().orElse("admin");
    }
}
