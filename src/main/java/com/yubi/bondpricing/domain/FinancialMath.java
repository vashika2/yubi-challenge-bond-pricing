package com.yubi.bondpricing.domain;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

/**
 * Deterministic IEEE-754 Decimal128 (34-digit) financial arithmetic utilities.
 * Eliminates binary floating-point drift across JVMs and CPU architectures.
 */
public final class FinancialMath {

    public static final MathContext CALC_MC = MathContext.DECIMAL128;
    public static final int OUTPUT_SCALE = 8;
    public static final int PRICE_SCALE = 6;
    public static final RoundingMode OUTPUT_ROUNDING = RoundingMode.HALF_EVEN;

    public static final BigDecimal ZERO = BigDecimal.ZERO;
    public static final BigDecimal ONE = BigDecimal.ONE;
    public static final BigDecimal TWO = BigDecimal.valueOf(2);
    public static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    public static final BigDecimal BPS_DIVISOR = BigDecimal.valueOf(10_000);
    private static final BigDecimal EPSILON = new BigDecimal("1e-36");
    private static final BigDecimal LN_THRESHOLD = new BigDecimal("0.01");
    private static final BigDecimal EXP_THRESHOLD = new BigDecimal("0.1");

    private FinancialMath() {
    }

    public static BigDecimal div(BigDecimal num, BigDecimal den) {
        if (den.compareTo(ZERO) == 0) {
            throw new DomainException("Division by zero in financial calculation");
        }
        return num.divide(den, CALC_MC);
    }

    public static BigDecimal bpsToDecimal(BigDecimal bps) {
        return div(bps, BPS_DIVISOR);
    }

    public static BigDecimal decimalToBps(BigDecimal rate) {
        return rate.multiply(BPS_DIVISOR, CALC_MC);
    }

    public static BigDecimal roundOutput(BigDecimal value) {
        return value.setScale(OUTPUT_SCALE, OUTPUT_ROUNDING);
    }

    public static BigDecimal roundPrice(BigDecimal value) {
        return value.setScale(PRICE_SCALE, OUTPUT_ROUNDING);
    }

    /**
     * Computes natural logarithm ln(x) for x > 0 using Java 21 BigDecimal.sqrt range reduction
     * and the rapidly converging artanh series.
     */
    public static BigDecimal ln(BigDecimal x) {
        if (x == null || x.compareTo(ZERO) <= 0) {
            throw new DomainException("ln(x) requires x > 0, got: " + x);
        }
        if (x.compareTo(ONE) == 0) {
            return ZERO;
        }

        int k = 0;
        BigDecimal reduced = x;
        while (reduced.subtract(ONE, CALC_MC).abs().compareTo(LN_THRESHOLD) > 0) {
            reduced = reduced.sqrt(CALC_MC);
            k++;
        }

        // ln(r) = 2 * (z + z^3/3 + z^5/5 + ...) where z = (r - 1) / (r + 1)
        BigDecimal z = div(reduced.subtract(ONE, CALC_MC), reduced.add(ONE, CALC_MC));
        BigDecimal z2 = z.multiply(z, CALC_MC);
        BigDecimal term = z;
        BigDecimal sum = z;
        int n = 3;
        while (term.abs().compareTo(EPSILON) > 0) {
            term = term.multiply(z2, CALC_MC);
            BigDecimal addend = div(term, BigDecimal.valueOf(n));
            sum = sum.add(addend, CALC_MC);
            if (addend.abs().compareTo(EPSILON) <= 0) {
                break;
            }
            n += 2;
        }

        BigDecimal factor = TWO.pow(k, CALC_MC).multiply(TWO, CALC_MC);
        return sum.multiply(factor, CALC_MC);
    }

    /**
     * Computes e^x deterministically using argument halving and Taylor series.
     */
    public static BigDecimal exp(BigDecimal x) {
        if (x == null) {
            throw new DomainException("exp(x) argument must not be null");
        }
        if (x.compareTo(ZERO) == 0) {
            return ONE;
        }

        int k = 0;
        BigDecimal reduced = x;
        while (reduced.abs().compareTo(EXP_THRESHOLD) > 0) {
            reduced = div(reduced, TWO);
            k++;
            if (k > 64) {
                throw new DomainException("Exponent magnitude out of supported range: " + x);
            }
        }

        BigDecimal sum = ONE;
        BigDecimal term = ONE;
        int n = 1;
        while (term.abs().compareTo(EPSILON) > 0) {
            term = div(term.multiply(reduced, CALC_MC), BigDecimal.valueOf(n));
            sum = sum.add(term, CALC_MC);
            n++;
        }

        for (int i = 0; i < k; i++) {
            sum = sum.multiply(sum, CALC_MC);
        }
        return sum;
    }

    /**
     * Computes base^exponent deterministically for base > 0.
     */
    public static BigDecimal pow(BigDecimal base, BigDecimal exponent) {
        if (base == null || exponent == null) {
            throw new DomainException("pow arguments must not be null");
        }
        if (exponent.compareTo(ZERO) == 0) {
            return ONE;
        }
        if (base.compareTo(ZERO) <= 0) {
            throw new DomainException("pow(base, exp) requires base > 0, got: " + base);
        }
        if (base.compareTo(ONE) == 0) {
            return ONE;
        }
        return exp(exponent.multiply(ln(base), CALC_MC));
    }
}
