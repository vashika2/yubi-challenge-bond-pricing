package com.yubi.bondpricing.domain;

import com.yubi.bondpricing.conventions.BusinessDayConvention;
import com.yubi.bondpricing.conventions.DayCountConvention;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collections;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Immutable validated fixed-income bond term sheet supporting fixed, zero-coupon,
 * step-up, floating-rate, and amortizing structures with stub-period support.
 */
public record BondTermSheet(
        String instrumentId,
        String isin,
        String issuer,
        String currency,
        BigDecimal faceValue,
        BigDecimal couponRate,
        CouponType couponType,
        Frequency frequency,
        DayCountConvention dayCountConvention,
        BusinessDayConvention businessDayConvention,
        LocalDate issueDate,
        LocalDate maturityDate,
        LocalDate firstCouponDate,
        NavigableMap<LocalDate, BigDecimal> stepUpSchedule,
        BigDecimal floatingBenchmarkRate,
        BigDecimal floatingSpreadBps,
        NavigableMap<LocalDate, BigDecimal> amortizationSchedule
) {
    public BondTermSheet {
        if (instrumentId == null || instrumentId.isBlank()) {
            throw new DomainException("instrumentId is required");
        }
        if (currency == null || currency.isBlank()) {
            currency = "INR";
        }
        Objects.requireNonNull(faceValue, "faceValue is required");
        if (faceValue.compareTo(BigDecimal.ZERO) <= 0) {
            throw new DomainException("faceValue must be positive");
        }
        Objects.requireNonNull(couponType, "couponType is required");
        Objects.requireNonNull(frequency, "frequency is required");
        Objects.requireNonNull(dayCountConvention, "dayCountConvention is required");
        Objects.requireNonNull(businessDayConvention, "businessDayConvention is required");
        Objects.requireNonNull(issueDate, "issueDate is required");
        Objects.requireNonNull(maturityDate, "maturityDate is required");

        if (!maturityDate.isAfter(issueDate)) {
            throw new DomainException("maturityDate must be strictly after issueDate");
        }
        if (firstCouponDate != null) {
            if (!firstCouponDate.isAfter(issueDate) || firstCouponDate.isAfter(maturityDate)) {
                throw new DomainException("firstCouponDate must lie in (issueDate, maturityDate]");
            }
        }
        if (couponType == CouponType.ZERO_COUPON) {
            couponRate = BigDecimal.ZERO;
            frequency = Frequency.ZERO;
        } else {
            if (frequency == Frequency.ZERO) {
                throw new DomainException("Non-zero coupon bond requires a positive payment frequency");
            }
            if (couponRate == null || couponRate.compareTo(BigDecimal.ZERO) < 0) {
                throw new DomainException("couponRate must be non-negative");
            }
        }

        stepUpSchedule = stepUpSchedule == null
                ? Collections.emptyNavigableMap()
                : Collections.unmodifiableNavigableMap(new TreeMap<>(stepUpSchedule));
        amortizationSchedule = amortizationSchedule == null
                ? Collections.emptyNavigableMap()
                : Collections.unmodifiableNavigableMap(new TreeMap<>(amortizationSchedule));

        if (!amortizationSchedule.isEmpty()) {
            BigDecimal sum = BigDecimal.ZERO;
            for (Map.Entry<LocalDate, BigDecimal> entry : amortizationSchedule.entrySet()) {
                if (entry.getValue().compareTo(BigDecimal.ZERO) < 0) {
                    throw new DomainException("Amortization fraction cannot be negative");
                }
                sum = sum.add(entry.getValue());
            }
            if (sum.compareTo(new BigDecimal("1.00000001")) > 0) {
                throw new DomainException("Amortization fractions cannot exceed 1.0, got: " + sum);
            }
        }
    }

    public static BondTermSheet fixedBond(
            String instrumentId,
            BigDecimal faceValue,
            BigDecimal couponRate,
            Frequency frequency,
            DayCountConvention dayCountConvention,
            LocalDate issueDate,
            LocalDate maturityDate
    ) {
        return new BondTermSheet(
                instrumentId,
                instrumentId,
                "Yubi Issuer",
                "INR",
                faceValue,
                couponRate,
                CouponType.FIXED,
                frequency,
                dayCountConvention,
                BusinessDayConvention.MODIFIED_FOLLOWING,
                issueDate,
                maturityDate,
                null,
                null,
                null,
                null,
                null
        );
    }
}
