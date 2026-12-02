package com.example.quant.agent.platform;

import jakarta.persistence.*;
import java.math.BigDecimal;

@Entity
@Table(name = "single_symbol_protection_leg")
class SingleSymbolProtectionLeg implements org.springframework.data.domain.Persistable<String> {
    @Id @Column(name = "client_id") String clientId;
    @Column(name = "trade_id") Long tradeId;
    @Column(name = "role_code") String role;
    int generation;
    @Column(name = "confirmed_fill") BigDecimal confirmedFill = BigDecimal.ZERO;
    boolean terminal;
    boolean market;
    @Column(name = "execution_complete") boolean executionComplete;
    // Non-null for versioned ladder intents. Prices/size describe the original placement.
    @Column(name = "order_type", length = 16) String orderType;
    @Column(name = "exchange_order_id", length = 64) String exchangeOrderId;
    @Column(name = "reference_price", precision = 32, scale = 16) BigDecimal referencePrice;
    @Column(name = "child_fill_sizes", columnDefinition = "TEXT") String childFillSizes;
    @Column(name = "amend_attempts") int amendAttempts;
    @Column(name = "amend_retry_at") Long amendRetryAt;
    @Column(name = "amend_error", length = 128) String amendError;
    @Column(name = "amend_request", length = 100) String amendRequest;
    @Column(name = "child_order_ids", columnDefinition = "TEXT") String childOrderIds;
    @Column(name = "target_price", precision = 32, scale = 16) BigDecimal targetPrice;
    @Column(name = "requested_price", precision = 32, scale = 16) BigDecimal requestedPrice;
    @Column(name = "requested_size", precision = 32, scale = 16) BigDecimal requestedSize;
    @Column(name = "avg_fill_price", precision = 32, scale = 16) BigDecimal averageFillPrice;
    @Column(name = "signed_fee_usdt", precision = 32, scale = 16) BigDecimal signedFeeUsdt;
    @Column(name = "exchange_state", length = 32) String exchangeState;
    @Column(name = "fallback_reason", length = 64) String fallbackReason;

    @Transient private boolean newRecord = true;
    @Override public String getId() { return clientId; }
    @Override public boolean isNew() { return newRecord; }
    @PostPersist @PostLoad void existing() { newRecord = false; }

    protected SingleSymbolProtectionLeg() {}

    SingleSymbolProtectionLeg(Long tradeId, String role, int generation) {
        this.tradeId = tradeId;
        this.role = role;
        this.generation = generation;
        clientId = String.format(java.util.Locale.ROOT, "SP%016x%s%x", tradeId, role, generation);
    }
}
