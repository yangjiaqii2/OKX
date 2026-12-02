package com.example.quant.config;

import org.springframework.context.annotation.Configuration;

/**
 * Micrometer MeterRegistry 由 Spring Boot Actuator + micrometer-registry-prometheus 自动装配为 PrometheusMeterRegistry。
 */
@Configuration
public class MetricsConfig {
}
