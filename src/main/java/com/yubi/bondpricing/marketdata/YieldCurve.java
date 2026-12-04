package com.yubi.bondpricing.marketdata;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.yubi.bondpricing.domain.DomainException;
import com.yubi.bondpricing.domain.FinancialMath;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * Immutable, thread-safe zero-rate yield curve with O(log N) binary-search
 * piecewise-linear interpolation and flat boundary extrapolation.
 */
public final class YieldCurve {

    public record Knot(BigDecimal tenorYears, BigDecimal zeroRate) {
        public Knot {
            if (tenorYears == null || tenorYears.compareTo(BigDecimal.ZERO) < 0) {
                throw new DomainException("Curve tenorYears must be >= 0");
            }
            if (zeroRate == null) {
                throw new DomainException("Curve zeroRate must not be null");
            }
        }
    }

    private final String curveId;
    private final BigDecimal[] tenors;
    private final BigDecimal[] rates;

    @JsonCreator
    public YieldCurve(
            @JsonProperty("curveId") String curveId,
            @JsonProperty("knots") List<Knot> knots
    ) {
        if (curveId == null || curveId.isBlank()) {
            throw new DomainException("curveId is required");
        }
        if (knots == null || knots.isEmpty()) {
            throw new DomainException("YieldCurve requires at least one knot");
        }
        List<Knot> sorted = knots.stream()
                .sorted(Comparator.comparing(Knot::tenorYears))
                .toList();

        this.curveId = curveId;
        this.tenors = new BigDecimal[sorted.size()];
        this.rates = new BigDecimal[sorted.size()];
        for (int i = 0; i < sorted.size(); i++) {
            if (i > 0 && sorted.get(i).tenorYears().compareTo(sorted.get(i - 1).tenorYears()) == 0) {
                throw new DomainException("Duplicate tenorYears in curve: " + sorted.get(i).tenorYears());
            }
            tenors[i] = sorted.get(i).tenorYears();
            rates[i] = sorted.get(i).zeroRate();
        }
    }

    @JsonProperty("curveId")
    public String curveId() {
        return curveId;
    }

    @JsonProperty("knots")
    public List<Knot> knots() {
        Knot[] list = new Knot[tenors.length];
        for (int i = 0; i < tenors.length; i++) {
            list[i] = new Knot(tenors[i], rates[i]);
        }
        return List.of(list);
    }

    public BigDecimal zeroRate(BigDecimal tenorYears) {
        if (tenorYears.compareTo(tenors[0]) <= 0) {
            return rates[0];
        }
        int last = tenors.length - 1;
        if (tenorYears.compareTo(tenors[last]) >= 0) {
            return rates[last];
        }

        int idx = Arrays.binarySearch(tenors, tenorYears, BigDecimal::compareTo);
        if (idx >= 0) {
            return rates[idx];
        }
        int upper = -idx - 1;
        int lower = upper - 1;

        BigDecimal t0 = tenors[lower];
        BigDecimal t1 = tenors[upper];
        BigDecimal r0 = rates[lower];
        BigDecimal r1 = rates[upper];
        BigDecimal weight = FinancialMath.div(
                tenorYears.subtract(t0, FinancialMath.CALC_MC),
                t1.subtract(t0, FinancialMath.CALC_MC)
        );
        return r0.add(r1.subtract(r0, FinancialMath.CALC_MC).multiply(weight, FinancialMath.CALC_MC), FinancialMath.CALC_MC);
    }

    /**
     * Continuous compounding discount factor: exp(-(z(t) + zSpread) * t).
     */
    public BigDecimal discountFactor(BigDecimal tenorYears, BigDecimal zSpreadBps) {
        if (tenorYears.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ONE;
        }
        BigDecimal spread = zSpreadBps == null ? BigDecimal.ZERO : FinancialMath.bpsToDecimal(zSpreadBps);
        BigDecimal rate = zeroRate(tenorYears).add(spread, FinancialMath.CALC_MC);
        BigDecimal exponent = rate.multiply(tenorYears, FinancialMath.CALC_MC).negate();
        return FinancialMath.exp(exponent);
    }

    public static YieldCurve defaultInrSovereignCurve() {
        return new YieldCurve("INR-GSEC-BENCHMARK", List.of(
                new Knot(new BigDecimal("0.25"), new BigDecimal("0.0660")),
                new Knot(new BigDecimal("0.50"), new BigDecimal("0.0672")),
                new Knot(new BigDecimal("1.00"), new BigDecimal("0.0685")),
                new Knot(new BigDecimal("2.00"), new BigDecimal("0.0695")),
                new Knot(new BigDecimal("5.00"), new BigDecimal("0.0710")),
                new Knot(new BigDecimal("10.00"), new BigDecimal("0.0725")),
                new Knot(new BigDecimal("30.00"), new BigDecimal("0.0740"))
        ));
    }
}
