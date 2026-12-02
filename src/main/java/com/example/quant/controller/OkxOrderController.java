package com.example.quant.controller;

import com.example.quant.okxtrade.OkxCurrentOrderService;
import com.example.quant.agent.platform.SingleSymbolExitAudit;
import com.example.quant.auth.AuthUserContext;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/quant/okx/orders")
public class OkxOrderController {
    private final OkxCurrentOrderService currentOrderService;

    private final SingleSymbolExitAudit audit;

    public OkxOrderController(OkxCurrentOrderService currentOrderService, SingleSymbolExitAudit audit) {
        this.audit = audit;
        this.currentOrderService = currentOrderService;
    }

    @GetMapping("/current")
    public Object currentOrders() {
        return audit.labelOrders(AuthUserContext.currentUsername().orElse(null), currentOrderService.currentOrders());
    }

    @GetMapping("/algo")
    public Object currentAlgoOrders() {
        return audit.labelOrders(AuthUserContext.currentUsername().orElse(null), currentOrderService.currentAlgoOrders());
    }
}
