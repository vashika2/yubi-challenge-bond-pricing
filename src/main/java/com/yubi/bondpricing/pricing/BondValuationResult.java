package com.yubi.bondpricing.pricing;

import com.yubi.bondpricing.schedule.CashFlow;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Immutable valuation and risk analytics output for a bond instrument.
 */
public record BondValuationResult(
        String instrumentId,
        LocalDate settlementDate,
        BigDecimal faceValue,
        BigDecimal dirtyPrice,
        BigDecimal cleanPrice,
        BigDecimal accruedInterest,
        BigDecimal dirtyPricePer100,
        BigDecimal cleanPricePer100,
        BigDecimal yieldToMaturity,
        BigDecimal zSpreadBps,
        BigDecimal macaulayDuration,
        BigDecimal modifiedDuration,
        BigDecimal dv01,
        BigDecimal convexity,
        List<CashFlow> futureCashFlows,
        long computeTimeNanos
) {
}
