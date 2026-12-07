package com.example.quant.agent.platform;

import com.example.quant.okxtrade.OkxInstrumentRules;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

/** Pure price and contract-size calculations for exchange-backed fixed-symbol trades. */
final class ExitLadder {
    private static final MathContext PRECISION = MathContext.DECIMAL128;
    record Targets(BigDecimal tp1, BigDecimal tp2, BigDecimal tp3) {
        BigDecimal at(int level) {
            return switch (level) {
                case 1 -> tp1;
                case 2 -> tp2;
                case 3 -> tp3;
                default -> throw new IllegalArgumentException("Unknown profit level " + level);
            };
        }
    }
    record Split(BigDecimal tp1, BigDecimal tp2, BigDecimal tp3, boolean single) {}

    static Targets targets(BigDecimal entry, BigDecimal risk, boolean isLong, ExitPolicy policy, OkxInstrumentRules rules) {
        if (risk.signum() <= 0 || entry.signum() <= 0 || rules.tickSize().signum() <= 0) {
            throw new IllegalArgumentException("Entry, initial risk and tick must be positive");
        }
        BigDecimal signed = isLong ? risk : risk.negate();
        var result = new Targets(target(entry, signed, policy.tp1R(), rules.tickSize()),
                target(entry, signed, policy.tp2R(), rules.tickSize()),
                target(entry, signed, policy.tp3R(), rules.tickSize()));
        if (result.tp1().compareTo(result.tp2()) == 0 || result.tp2().compareTo(result.tp3()) == 0)
            throw new IllegalArgumentException("Distinct targets require more than one price tick");
        return result;
    }

    private static BigDecimal target(BigDecimal entry, BigDecimal signedRisk, BigDecimal multiple, BigDecimal tick) {
        // Discard division noise from ROE-to-R conversion before rounding to the exchange grid.
        BigDecimal target = entry.add(signedRisk.multiply(multiple), PRECISION);
        BigDecimal rounded = target.divide(tick, 0, signedRisk.signum() > 0 ? RoundingMode.CEILING : RoundingMode.FLOOR).multiply(tick);
        if (rounded.signum() <= 0) throw new IllegalArgumentException("Target outside positive price range");
        return rounded;
    }

    static Split split(BigDecimal initial, ExitPolicy policy, OkxInstrumentRules rules) {
        BigDecimal min = rules.minSize();
        if (initial.signum() <= 0 || initial.compareTo(rules.floorToLot(initial)) != 0)
            throw new IllegalArgumentException("Invalid initial contract quantity");
        BigDecimal first = rules.floorToLot(initial.multiply(policy.tp1Pct()).movePointLeft(2));
        BigDecimal second = rules.floorToLot(initial.multiply(policy.tp2Pct()).movePointLeft(2));
        // Always reserve a tradable terminal exit, including when a configured early allocation is very large.
        if (first.compareTo(min) < 0 || initial.subtract(first).compareTo(min) < 0) first = BigDecimal.ZERO;
        if (second.compareTo(min) < 0 || initial.subtract(first).subtract(second).compareTo(min) < 0) second = BigDecimal.ZERO;
        return new Split(first, second, initial.subtract(first).subtract(second), first.signum() == 0 && second.signum() == 0);
    }

    static BigDecimal breakEven(BigDecimal entry, boolean isLong, BigDecimal costFraction, BigDecimal realizedNetUsdt,
                                BigDecimal initialNotionalUsdt, BigDecimal remainingFraction, BigDecimal tick) {
        if (initialNotionalUsdt.signum() <= 0 || remainingFraction.signum() <= 0
                || remainingFraction.compareTo(BigDecimal.ONE) > 0 || tick.signum() <= 0)
            throw new IllegalArgumentException("Invalid break-even exposure");
        BigDecimal offset = costFraction.subtract(realizedNetUsdt.divide(initialNotionalUsdt.multiply(remainingFraction), PRECISION));
        BigDecimal price = entry.multiply(isLong ? BigDecimal.ONE.add(offset) : BigDecimal.ONE.subtract(offset));
        return price.divide(tick, 0, isLong ? RoundingMode.CEILING : RoundingMode.FLOOR).multiply(tick);
    }

    private ExitLadder() {}
}
