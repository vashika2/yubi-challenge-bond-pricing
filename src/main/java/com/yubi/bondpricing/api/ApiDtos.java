package com.yubi.bondpricing.api;

import com.yubi.bondpricing.conventions.BusinessDayConvention;
import com.yubi.bondpricing.conventions.DayCountConvention;
import com.yubi.bondpricing.domain.BondTermSheet;
import com.yubi.bondpricing.domain.CouponType;
import com.yubi.bondpricing.domain.Frequency;
import com.yubi.bondpricing.elasticity.PriceElasticityEngine;
import com.yubi.bondpricing.marketdata.YieldCurve;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.NavigableMap;
import java.util.TreeMap;

/**
 * Validated REST API request and response contracts.
 */
public final class ApiDtos {

    private ApiDtos() {
    }

    public record TermSheetDto(
            @NotBlank String instrumentId,
            String isin,
            String issuer,
            String currency,
            @NotNull @Positive BigDecimal faceValue,
            BigDecimal couponRate,
            @NotNull CouponType couponType,
            @NotNull Frequency frequency,
            @NotNull DayCountConvention dayCountConvention,
            BusinessDayConvention businessDayConvention,
            @NotNull LocalDate issueDate,
            @NotNull LocalDate maturityDate,
            LocalDate firstCouponDate,
            NavigableMap<LocalDate, BigDecimal> stepUpSchedule,
            BigDecimal floatingBenchmarkRate,
            BigDecimal floatingSpreadBps,
            NavigableMap<LocalDate, BigDecimal> amortizationSchedule
    ) {
        public BondTermSheet toDomain() {
            return new BondTermSheet(
                    instrumentId,
                    isin == null ? instrumentId : isin,
                    issuer == null ? "Yubi Corporate Issuer" : issuer,
                    currency == null ? "INR" : currency,
                    faceValue,
                    couponRate,
                    couponType,
                    frequency,
                    dayCountConvention,
                    businessDayConvention == null ? BusinessDayConvention.MODIFIED_FOLLOWING : businessDayConvention,
                    issueDate,
                    maturityDate,
                    firstCouponDate,
                    stepUpSchedule == null ? null : new TreeMap<>(stepUpSchedule),
                    floatingBenchmarkRate,
                    floatingSpreadBps,
                    amortizationSchedule == null ? null : new TreeMap<>(amortizationSchedule)
            );
        }
    }

    public record PriceBondRequest(
            @NotNull @Valid TermSheetDto bond,
            @NotNull LocalDate settlementDate,
            BigDecimal yield,
            BigDecimal zSpreadBps
    ) {
    }

    public record SolveYtmRequest(
            @NotNull @Valid TermSheetDto bond,
            @NotNull LocalDate settlementDate,
            @NotNull @Positive BigDecimal targetPrice,
            boolean cleanPrice
    ) {
    }

    public record BatchPriceRequest(
            @NotEmpty List<@Valid PriceBondRequest> items,
            Integer workerThreads
    ) {
    }

    public record ElasticityRequest(
            @NotNull @Valid TermSheetDto bond,
            @NotNull LocalDate settlementDate,
            @NotEmpty List<PriceElasticityEngine.DemandObservation> demandQuotes,
            @NotNull @Positive BigDecimal targetIssuanceNotional
    ) {
    }

    public record UpdateCurveRequest(
            @NotBlank String snapshotId,
            @NotNull LocalDate valuationDate,
            @NotBlank String currency,
            @NotBlank String curveId,
            @NotEmpty List<YieldCurve.Knot> knots
    ) {
    }
}
