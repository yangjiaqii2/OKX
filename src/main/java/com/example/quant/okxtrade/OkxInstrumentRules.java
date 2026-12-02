package com.example.quant.okxtrade;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;

public record OkxInstrumentRules(
        String instId,
        BigDecimal contractValue,
        String contractValueCurrency,
        BigDecimal lotSize,
        BigDecimal minSize,
        BigDecimal tickSize,
        int maxLeverage,
        BigDecimal maxMarketSize
) {
    private static final BigDecimal DEFAULT_STEP = BigDecimal.ONE;

    public OkxInstrumentRules(
            String instId,
            BigDecimal contractValue,
            String contractValueCurrency,
            BigDecimal lotSize,
            BigDecimal minSize,
            BigDecimal tickSize
    ) {
        this(instId, contractValue, contractValueCurrency, lotSize, minSize, tickSize, 0, BigDecimal.ZERO);
    }

    public OkxInstrumentRules(
            String instId,
            BigDecimal contractValue,
            String contractValueCurrency,
            BigDecimal lotSize,
            BigDecimal minSize,
            BigDecimal tickSize,
            int maxLeverage
    ) {
        this(instId, contractValue, contractValueCurrency, lotSize, minSize, tickSize, maxLeverage, BigDecimal.ZERO);
    }

    public OkxInstrumentRules {
        contractValue = positiveOrDefault(contractValue, BigDecimal.ONE);
        lotSize = positiveOrDefault(lotSize, DEFAULT_STEP);
        minSize = positiveOrDefault(minSize, lotSize);
        tickSize = positiveOrDefault(tickSize, BigDecimal.ZERO);
        contractValueCurrency = contractValueCurrency == null || contractValueCurrency.isBlank()
                ? baseCurrency(instId)
                : contractValueCurrency;
        maxLeverage = Math.max(0, maxLeverage);
        maxMarketSize = maxMarketSize != null && maxMarketSize.signum() > 0 ? maxMarketSize : BigDecimal.ZERO;
    }

    public static OkxInstrumentRules defaultFor(String instId) {
        return new OkxInstrumentRules(instId, BigDecimal.ONE, baseCurrency(instId),
                DEFAULT_STEP, DEFAULT_STEP, BigDecimal.ZERO, 0, BigDecimal.ZERO);
    }

    /**
     * 将张数按 OKX 单笔市价最大下单张数 {@code maxMktSz} 封顶（向下按 lotSz 对齐）。
     */
    public BigDecimal capToMaxMarketSize(BigDecimal contractSize) {
        if (contractSize == null || contractSize.signum() <= 0) {
            return BigDecimal.ZERO;
        }
        if (maxMarketSize != null && maxMarketSize.signum() > 0 && contractSize.compareTo(maxMarketSize) > 0) {
            BigDecimal capped = floorToLot(maxMarketSize);
            return capped.compareTo(minSize) < 0 ? BigDecimal.ZERO : capped;
        }
        return contractSize;
    }

    /**
     * Clamps requested leverage to this contract's OKX maximum leverage when known.
     */
    public int clampLeverage(int requestedLeverage) {
        int safeRequested = Math.max(1, requestedLeverage);
        if (maxLeverage > 0) {
            return Math.max(1, Math.min(safeRequested, maxLeverage));
        }
        return safeRequested;
    }

    public BigDecimal contractSizeFromBaseQuantity(BigDecimal baseQuantity, BigDecimal price) {
        if (baseQuantity == null || baseQuantity.signum() <= 0) {
            return BigDecimal.ZERO;
        }
        if (contractValueInQuoteCurrency()) {
            if (price == null || price.signum() <= 0) {
                return BigDecimal.ZERO;
            }
            return baseQuantity.multiply(price).divide(contractValue, 16, RoundingMode.DOWN);
        }
        return baseQuantity.divide(contractValue, 16, RoundingMode.DOWN);
    }

    public BigDecimal normalizeEntrySize(BigDecimal baseQuantity, BigDecimal price) {
        BigDecimal rawContracts = contractSizeFromBaseQuantity(baseQuantity, price);
        if (rawContracts.signum() <= 0) {
            return BigDecimal.ZERO;
        }
        BigDecimal normalized = floorToLot(rawContracts);
        return normalized.compareTo(minSize) < 0 ? BigDecimal.ZERO : normalized;
    }

    public BigDecimal floorToLot(BigDecimal value) {
        return floorToStep(value, lotSize);
    }

    public BigDecimal normalizePrice(BigDecimal price) {
        if (price == null || price.signum() <= 0 || tickSize.signum() <= 0) {
            return price;
        }
        BigDecimal rounded = price.divide(tickSize, 0, RoundingMode.HALF_UP).multiply(tickSize);
        if (rounded.signum() <= 0) {
            return tickSize;
        }
        return rounded.stripTrailingZeros();
    }

    private boolean contractValueInQuoteCurrency() {
        String normalized = contractValueCurrency == null ? "" : contractValueCurrency.toUpperCase(Locale.ROOT);
        return "USDT".equals(normalized) || "USD".equals(normalized) || "USDC".equals(normalized);
    }

    public boolean contractValueInQuoteCurrencyForAudit() { return contractValueInQuoteCurrency(); }

    private static BigDecimal floorToStep(BigDecimal value, BigDecimal step) {
        if (value == null || value.signum() <= 0) {
            return BigDecimal.ZERO;
        }
        if (step == null || step.signum() <= 0) {
            return value.stripTrailingZeros();
        }
        return value.divide(step, 0, RoundingMode.DOWN).multiply(step).stripTrailingZeros();
    }

    private static BigDecimal positiveOrDefault(BigDecimal value, BigDecimal fallback) {
        return value != null && value.signum() > 0 ? value : fallback;
    }

    private static String baseCurrency(String instId) {
        if (instId == null) {
            return "";
        }
        int index = instId.indexOf('-');
        return index > 0 ? instId.substring(0, index) : instId;
    }
}
