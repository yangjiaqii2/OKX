package com.example.quant.agent.platform;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.Set;

/** Frozen fixed-symbol entry settings. Percentages are percentage points, e.g. 0.05 means 5 bps. */
public record ExitPolicy(BigDecimal rPct, BigDecimal tp1R, BigDecimal tp2R, BigDecimal tp3R,
                         BigDecimal tp1Pct, BigDecimal tp2Pct, BigDecimal feePct, BigDecimal slipPct,
                         BigDecimal liquidationBufferPct, int singleTpLevel, int postOnlyMaxRetries,
                         BigDecimal postOnlyMaxDeviationPct, String tp1Type, String tp2Type,
                         String tp3Type, String stopType, String feeSource,
                         BigDecimal stage1LockR, BigDecimal stage2LockR) {
    static final ObjectMapper JSON = new ObjectMapper();
    static final Set<String> TP_TYPES = Set.of("POST_ONLY", "MARK_MARKET");

    public ExitPolicy {
        positive(rPct, "rPct");
        positive(tp1R, "tp1R");
        positive(tp2R, "tp2R");
        positive(tp3R, "tp3R");
        if (tp1R.compareTo(tp2R) >= 0 || tp2R.compareTo(tp3R) >= 0)
            throw new IllegalArgumentException("TP multiples must satisfy 0 < TP1 < TP2 < TP3");
        positive(tp1Pct, "tp1Pct");
        positive(tp2Pct, "tp2Pct");
        if (tp1Pct.add(tp2Pct).compareTo(BigDecimal.valueOf(100)) >= 0)
            throw new IllegalArgumentException("TP1 and TP2 must leave a positive remainder for TP3");
        percentage(rPct, "rPct");
        percentage(feePct, "feePct");
        percentage(slipPct, "slipPct");
        percentage(liquidationBufferPct, "liquidationBufferPct");
        percentage(postOnlyMaxDeviationPct, "postOnlyMaxDeviationPct");
        if (singleTpLevel < 1 || singleTpLevel > 3)
            throw new IllegalArgumentException("singleTpLevel must be 1, 2 or 3");
        if (postOnlyMaxRetries < 0 || postOnlyMaxRetries > 100)
            throw new IllegalArgumentException("postOnlyMaxRetries must be 0 to 100");
        if (tp1Type == null || tp2Type == null || !TP_TYPES.contains(tp1Type) || !TP_TYPES.contains(tp2Type)
                || !"MARK_MARKET".equals(tp3Type) || !"MARK_MARKET".equals(stopType))
            throw new IllegalArgumentException("Unsupported fixed-symbol exit order type");
        if (feeSource == null || feeSource.isBlank()) feeSource = "SYSTEM_FALLBACK";
        // V73-era snapshots used net break-even at TP1 and 1R at TP2.
        if (stage1LockR == null) stage1LockR = BigDecimal.ZERO;
        if (stage2LockR == null) stage2LockR = BigDecimal.ONE;
        if (stage1LockR.signum() < 0 || stage2LockR.compareTo(stage1LockR) < 0)
            throw new IllegalArgumentException("Stop locks must satisfy 0 <= stage1LockR <= stage2LockR");
    }

    public ExitPolicy(BigDecimal rPct, BigDecimal tp1R, BigDecimal tp2R, BigDecimal tp3R,
                      BigDecimal tp1Pct, BigDecimal tp2Pct, BigDecimal feePct, BigDecimal slipPct,
                      BigDecimal liquidationBufferPct, int singleTpLevel, int postOnlyMaxRetries,
                      BigDecimal postOnlyMaxDeviationPct, String tp1Type, String tp2Type, String tp3Type, String stopType) {
        this(rPct, tp1R, tp2R, tp3R, tp1Pct, tp2Pct, feePct, slipPct, liquidationBufferPct,
                singleTpLevel, postOnlyMaxRetries, postOnlyMaxDeviationPct, tp1Type, tp2Type, tp3Type,
                stopType, "SYSTEM_FALLBACK", BigDecimal.ZERO, BigDecimal.ONE);
    }

    public BigDecimal costFraction() { return feePct.add(slipPct).multiply(BigDecimal.valueOf(2)).movePointLeft(2); }
    public BigDecimal riskFraction() { return rPct.movePointLeft(2); }

    public BigDecimal minimumRiskFraction() { return costFraction().multiply(BigDecimal.valueOf(3)); }

    BigDecimal effectiveRiskFraction() { return riskFraction().max(minimumRiskFraction()); }

    ExitPolicy withLadder(BigDecimal first, BigDecimal second, BigDecimal third, BigDecimal lock1, BigDecimal lock2) {
        return withLadder(first, second, third, tp1Pct, tp2Pct, lock1, lock2);
    }

    ExitPolicy withLadder(BigDecimal first, BigDecimal second, BigDecimal third, BigDecimal firstPct,
                          BigDecimal secondPct, BigDecimal lock1, BigDecimal lock2) {
        return new ExitPolicy(rPct, first, second, third, firstPct, secondPct, feePct, slipPct, liquidationBufferPct,
                singleTpLevel, postOnlyMaxRetries, postOnlyMaxDeviationPct, tp1Type, tp2Type, tp3Type, stopType,
                feeSource, lock1, lock2);
    }

    public ExitPolicy withRiskPct(BigDecimal effectivePct) {
        return new ExitPolicy(effectivePct, tp1R, tp2R, tp3R, tp1Pct, tp2Pct, feePct, slipPct, liquidationBufferPct,
                singleTpLevel, postOnlyMaxRetries, postOnlyMaxDeviationPct, tp1Type, tp2Type, tp3Type, stopType, feeSource,
                stage1LockR, stage2LockR);
    }

    public ExitPolicy withFeePct(BigDecimal feePct) {
        return new ExitPolicy(rPct, tp1R, tp2R, tp3R, tp1Pct, tp2Pct, feePct, slipPct, liquidationBufferPct,
                singleTpLevel, postOnlyMaxRetries, postOnlyMaxDeviationPct, tp1Type, tp2Type, tp3Type,
                stopType, "OKX_ACCOUNT_TAKER", stage1LockR, stage2LockR);
    }

    public String toJson() {
        try {
            return JSON.writeValueAsString(this);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Cannot serialize fixed-symbol exit policy", ex);
        }
    }

    public static ExitPolicy fromJson(String json) {
        try {
            return JSON.readValue(json, ExitPolicy.class);
        } catch (JsonProcessingException ex) {
            throw new IllegalArgumentException("Invalid frozen fixed-symbol exit policy", ex);
        }
    }

    private static void positive(BigDecimal value, String key) {
        if (value == null || value.signum() <= 0) throw new IllegalArgumentException(key + " must be positive");
    }

    private static void percentage(BigDecimal value, String key) {
        if (value == null || value.signum() < 0 || value.compareTo(BigDecimal.valueOf(100)) >= 0)
            throw new IllegalArgumentException(key + " must be between 0 and 100 percent");
    }
}
