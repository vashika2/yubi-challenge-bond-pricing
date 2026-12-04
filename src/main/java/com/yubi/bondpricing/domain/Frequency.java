package com.yubi.bondpricing.domain;

/**
 * Coupon payment frequencies supported by the bond pricing engine.
 */
public enum Frequency {
    ANNUAL(1, 12),
    SEMI_ANNUAL(2, 6),
    QUARTERLY(4, 3),
    MONTHLY(12, 1),
    ZERO(0, 0);

    private final int periodsPerYear;
    private final int monthsPerPeriod;

    Frequency(int periodsPerYear, int monthsPerPeriod) {
        this.periodsPerYear = periodsPerYear;
        this.monthsPerPeriod = monthsPerPeriod;
    }

    public int periodsPerYear() {
        return periodsPerYear;
    }

    public int monthsPerPeriod() {
        return monthsPerPeriod;
    }

    public int effectiveCompoundingPeriods() {
        return periodsPerYear == 0 ? 2 : periodsPerYear;
    }
}
