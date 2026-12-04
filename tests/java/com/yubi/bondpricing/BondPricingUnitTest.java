package com.yubi.bondpricing;

import com.yubi.bondpricing.conventions.BusinessDayConvention;
import com.yubi.bondpricing.conventions.DayCountConvention;
import com.yubi.bondpricing.conventions.HolidayCalendar;
import com.yubi.bondpricing.domain.BondTermSheet;
import com.yubi.bondpricing.domain.CouponType;
import com.yubi.bondpricing.domain.DomainException;
import com.yubi.bondpricing.domain.FinancialMath;
import com.yubi.bondpricing.domain.Frequency;
import com.yubi.bondpricing.elasticity.PriceElasticityEngine;
import com.yubi.bondpricing.marketdata.YieldCurve;
import com.yubi.bondpricing.pricing.BondPricingEngine;
import com.yubi.bondpricing.pricing.BondValuationResult;
import com.yubi.bondpricing.schedule.CashFlow;
import com.yubi.bondpricing.schedule.CashFlowScheduleGenerator;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

class BondPricingUnitTest {

    private final BondPricingEngine engine = new BondPricingEngine();

    @Test
    void deterministicBigDecimalMathPrecision() {
        BigDecimal e = FinancialMath.exp(BigDecimal.ONE);
        BigDecimal lnE = FinancialMath.ln(e);
        assertEquals(0, lnE.subtract(BigDecimal.ONE).abs().compareTo(new BigDecimal("1e-25")) <= 0 ? 0 : 1,
                "ln(exp(1)) should equal 1 to 25+ decimal places, got: " + lnE);

        BigDecimal base = new BigDecimal("1.04125");
        BigDecimal exp = new BigDecimal("-7.35");
        BigDecimal actual = FinancialMath.pow(base, exp);
        double expected = Math.pow(1.04125, -7.35);
        assertTrue(actual.subtract(BigDecimal.valueOf(expected)).abs().compareTo(new BigDecimal("1e-12")) < 0);
    }

    @Test
    void dayCountConventionsHandleLeapYearAnd30360() {
        LocalDate d1 = LocalDate.of(2024, 7, 1); // 2024 is leap year
        LocalDate d2 = LocalDate.of(2025, 7, 1);

        BigDecimal isda = DayCountConvention.ACT_ACT_ISDA.yearFraction(d1, d2);
        // 184/366 + 181/365
        BigDecimal expectedIsda = new BigDecimal("184").divide(new BigDecimal("366"), FinancialMath.CALC_MC)
                .add(new BigDecimal("181").divide(new BigDecimal("365"), FinancialMath.CALC_MC), FinancialMath.CALC_MC);
        assertTrue(isda.subtract(expectedIsda).abs().compareTo(new BigDecimal("1e-20")) < 0);

        BigDecimal us30360 = DayCountConvention.THIRTY_360_US.yearFraction(
                LocalDate.of(2026, 1, 31), LocalDate.of(2026, 7, 31));
        assertEquals(0, us30360.compareTo(new BigDecimal("0.5")));

        assertThrows(DomainException.class, () -> DayCountConvention.ACT_365F.yearFraction(d2, d1));
    }

    @Test
    void businessDayAdjustmentsRespectHolidaysAndMonthBoundaries() {
        HolidayCalendar calendar = HolidayCalendar.of(Set.of(LocalDate.of(2026, 11, 30)));
        // 2026-11-29 is Sunday, 2026-11-30 is holiday -> Modified Following rolls back to Friday 2026-11-27
        LocalDate adjusted = BusinessDayConvention.MODIFIED_FOLLOWING.adjust(LocalDate.of(2026, 11, 29), calendar);
        assertEquals(LocalDate.of(2026, 11, 27), adjusted);
    }

    @Test
    void parBondPricesAtFaceValueOnCouponDate() {
        BondTermSheet bond = BondTermSheet.fixedBond(
                "PAR-BOND-01",
                new BigDecimal("100000"),
                new BigDecimal("0.08"),
                Frequency.SEMI_ANNUAL,
                DayCountConvention.THIRTY_360_US,
                LocalDate.of(2025, 1, 15),
                LocalDate.of(2030, 1, 15)
        );
        BondValuationResult res = engine.priceFromYield(bond, LocalDate.of(2026, 1, 15), new BigDecimal("0.08"));
        assertEquals(0, res.accruedInterest().compareTo(BigDecimal.ZERO.setScale(6)));
        assertTrue(res.dirtyPrice().subtract(new BigDecimal("100000")).abs().compareTo(new BigDecimal("0.0001")) < 0);
        assertTrue(res.cleanPrice().subtract(new BigDecimal("100000")).abs().compareTo(new BigDecimal("0.0001")) < 0);
    }

    @Test
    void stepUpAndAmortizingSchedulesConservePrincipal() {
        NavigableMap<LocalDate, BigDecimal> stepUps = new TreeMap<>();
        stepUps.put(LocalDate.of(2025, 1, 1), new BigDecimal("0.070"));
        stepUps.put(LocalDate.of(2027, 1, 1), new BigDecimal("0.085"));

        BondTermSheet stepUpBond = new BondTermSheet(
                "STEP-1", "ISIN1", "Issuer", "INR",
                new BigDecimal("100000"), new BigDecimal("0.070"),
                CouponType.STEP_UP, Frequency.ANNUAL,
                DayCountConvention.THIRTY_360_US, BusinessDayConvention.UNADJUSTED,
                LocalDate.of(2025, 1, 1), LocalDate.of(2029, 1, 1),
                null, stepUps, null, null, null
        );
        List<CashFlow> stepSchedule = new CashFlowScheduleGenerator().generate(stepUpBond);
        assertEquals(4, stepSchedule.size());
        assertEquals(0, stepSchedule.get(0).applicableCouponRate().compareTo(new BigDecimal("0.070")));
        assertEquals(0, stepSchedule.get(2).applicableCouponRate().compareTo(new BigDecimal("0.085")));

        BondTermSheet amortBond = new BondTermSheet(
                "AMORT-1", "ISIN2", "Issuer", "INR",
                new BigDecimal("100000"), new BigDecimal("0.08"),
                CouponType.AMORTIZING, Frequency.ANNUAL,
                DayCountConvention.ACT_365F, BusinessDayConvention.UNADJUSTED,
                LocalDate.of(2025, 1, 1), LocalDate.of(2029, 1, 1),
                null, null, null, null, null
        );
        List<CashFlow> amortSchedule = new CashFlowScheduleGenerator().generate(amortBond);
        BigDecimal sumPrincipal = amortSchedule.stream().map(CashFlow::principalAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertTrue(sumPrincipal.subtract(new BigDecimal("100000")).abs().compareTo(new BigDecimal("0.0001")) < 0);
        assertEquals(0, amortSchedule.getLast().remainingNotional().compareTo(BigDecimal.ZERO));
    }

    @Test
    void ytmAndZSpreadRoundTripsMatchInputPrice() {
        BondTermSheet bond = BondTermSheet.fixedBond(
                "ROUNDTRIP-1",
                new BigDecimal("100000"),
                new BigDecimal("0.085"),
                Frequency.SEMI_ANNUAL,
                DayCountConvention.ACT_365F,
                LocalDate.of(2025, 3, 1),
                LocalDate.of(2030, 3, 1)
        );
        LocalDate settle = LocalDate.of(2026, 11, 15);
        YieldCurve curve = YieldCurve.defaultInrSovereignCurve();
        BigDecimal inputSpread = new BigDecimal("135.50");

        BondValuationResult curveVal = engine.priceFromCurve(bond, settle, curve, inputSpread);
        BigDecimal solvedSpread = engine.solveZSpreadBps(bond, settle, curve, curveVal.dirtyPrice(), false);
        assertTrue(solvedSpread.subtract(inputSpread).abs().compareTo(new BigDecimal("0.001")) < 0);

        BondValuationResult solvedYtm = engine.solveYieldToMaturity(bond, settle, curveVal.cleanPrice(), true);
        assertTrue(solvedYtm.yieldToMaturity().subtract(curveVal.yieldToMaturity()).abs().compareTo(new BigDecimal("1e-6")) < 0);
    }

    @Test
    void priceElasticityCalibrationAndClearingPoint() {
        BondTermSheet bond = BondTermSheet.fixedBond(
                "ELAST-1",
                new BigDecimal("100000"),
                new BigDecimal("0.0825"),
                Frequency.SEMI_ANNUAL,
                DayCountConvention.ACT_365F,
                LocalDate.of(2026, 12, 1),
                LocalDate.of(2031, 12, 1)
        );
        List<PriceElasticityEngine.DemandObservation> quotes = List.of(
                new PriceElasticityEngine.DemandObservation(new BigDecimal("98.50"), new BigDecimal("150000000")),
                new PriceElasticityEngine.DemandObservation(new BigDecimal("100.00"), new BigDecimal("100000000")),
                new PriceElasticityEngine.DemandObservation(new BigDecimal("101.50"), new BigDecimal("67000000"))
        );

        PriceElasticityEngine elasticityEngine = new PriceElasticityEngine(engine);
        PriceElasticityEngine.ClearingPointResult clearing = elasticityEngine.solveClearingPoint(
                bond, LocalDate.of(2026, 12, 1), quotes, new BigDecimal("100000000"));

        assertTrue(clearing.calibratedElasticity().compareTo(BigDecimal.ZERO) < 0);
        assertTrue(clearing.rSquared().compareTo(new BigDecimal("0.99")) > 0);
        assertTrue(clearing.clearingCleanPricePer100().subtract(new BigDecimal("100.00")).abs().compareTo(new BigDecimal("0.50")) < 0);
    }
}
