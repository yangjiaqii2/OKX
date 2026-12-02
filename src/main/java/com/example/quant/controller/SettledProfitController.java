package com.example.quant.controller;

import com.example.quant.agent.execution.SettledProfitService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class SettledProfitController {
    private final SettledProfitService service;

    public SettledProfitController(SettledProfitService service) {
        this.service = service;
    }

    @GetMapping("/api/quant/auto-trade/profit/settled")
    public SettledProfitService.Summary settledProfit() {
        return service.summary();
    }
}
