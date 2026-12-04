package com.yubi.bondpricing;

import com.yubi.bondpricing.conventions.BusinessDayConvention;
import com.yubi.bondpricing.conventions.DayCountConvention;
import com.yubi.bondpricing.domain.BondTermSheet;
import com.yubi.bondpricing.domain.CouponType;
import com.yubi.bondpricing.domain.FinancialMath;
import com.yubi.bondpricing.domain.Frequency;
import com.yubi.bondpricing.engine.BatchPricingService;
import com.yubi.bondpricing.marketdata.MarketDataRegistry;
import com.yubi.bondpricing.pricing.BondPricingEngine;
import com.yubi.bondpricing.pricing.BondValuationResult;
import com.yubi.bondpricing.schedule.CashFlow;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Property-based invariant verification suite covering financial parity,
 * monotonicity, convexity, principal conservation, and concurrency determinism.
 */
class BondPricingInvariantsTest {

    private final BondPricingEngine engine = new BondPricingEngine();

    @Property(tries = 100)
    void cleanPlusAccruedEqualsDirtyAcrossAllConventions(
            @ForAll @IntRange(min = 1, max = 20) int yearsToMaturity,
            @ForAll @IntRange(min = 0, max = 1500) int couponBps,
            @ForAll @IntRange(min = 50, max = 1800) int yieldBps,
            @ForAll @IntRange(min = 1, max = 360) int settleOffsetDays,
            @ForAll DayCountConvention dcc,
            @ForAll Frequency freq
    ) {
        if (freq == Frequency.ZERO) {
            return;
        }
        LocalDate issue = LocalDate.of(2024, 1, 15);
        LocalDate maturity = issue.plusYears(yearsToMaturity);
        LocalDate settle = issue.plusDays(Math.min(settleOffsetDays, yearsToMaturity * 365L - 1));
        if (!settle.isBefore(maturity)) {
            settle = issue.plusDays(10);
        }

        BondTermSheet bond = new BondTermSheet(
                "INV-PARITY", "ISIN", "Issuer", "INR",
                new BigDecimal("100000"),
                BigDecimal.valueOf(couponBps).divide(BigDecimal.valueOf(10_000)),
                CouponType.FIXED,
                freq,
                dcc,
                BusinessDayConvention.MODIFIED_FOLLOWING,
                issue,
                maturity,
                null, null, null, null, null
        );

        BigDecimal yield = BigDecimal.valueOf(yieldBps).divide(BigDecimal.valueOf(10_000));
        BondValuationResult res = engine.priceFromYield(bond, settle, yield);

        BigDecimal diff = res.dirtyPrice().subtract(res.cleanPrice().add(res.accruedInterest())).abs();
        assertTrue(diff.compareTo(new BigDecimal("0.000005")) <= 0,
                "Dirty != Clean + Accrued: diff=" + diff);
        assertTrue(res.accruedInterest().compareTo(BigDecimal.ZERO) >= 0);
    }

    @Property(tries = 80)
    void priceYieldMonotonicityAndPositiveConvexity(
            @ForAll @IntRange(min = 2, max = 20) int yearsToMaturity,
            @ForAll @IntRange(min = 100, max = 1200) int couponBps,
            @ForAll @IntRange(min = 200, max = 1400) int yieldBps,
            @ForAll Frequency freq
    ) {
        CouponType type = (freq == Frequency.ZERO) ? CouponType.ZERO_COUPON : CouponType.FIXED;
        LocalDate issue = LocalDate.of(2024, 6, 1);
        LocalDate maturity = issue.plusYears(yearsToMaturity);
        LocalDate settle = LocalDate.of(2025, 9, 15);

        BondTermSheet bond = new BondTermSheet(
                "INV-MONO", "ISIN", "Issuer", "INR",
                new BigDecimal("100000"),
                BigDecimal.valueOf(couponBps).divide(BigDecimal.valueOf(10_000)),
                type,
                freq,
                DayCountConvention.ACT_365F,
                BusinessDayConvention.MODIFIED_FOLLOWING,
                issue,
                maturity,
                null, null, null, null, null
        );

        BigDecimal y = BigDecimal.valueOf(yieldBps).divide(BigDecimal.valueOf(10_000));
        BigDecimal delta = new BigDecimal("0.0050"); // 50 bps
        BigDecimal pLow = engine.priceFromYield(bond, settle, y.subtract(delta)).dirtyPrice();
        BigDecimal pMid = engine.priceFromYield(bond, settle, y).dirtyPrice();
        BigDecimal pHigh = engine.priceFromYield(bond, settle, y.add(delta)).dirtyPrice();

        // Strict negative monotonicity
        assertTrue(pLow.compareTo(pMid) > 0, "Expected P(y-d) > P(y)");
        assertTrue(pMid.compareTo(pHigh) > 0, "Expected P(y) > P(y+d)");

        // Positive convexity: midpoint average strictly above P(y)
        BigDecimal avgEnds = pLow.add(pHigh).divide(FinancialMath.TWO, FinancialMath.CALC_MC);
        assertTrue(avgEnds.compareTo(pMid) > 0, "Expected positive convexity");
    }

    @Property(tries = 80)
    void principalConservationAndStrictScheduleOrdering(
            @ForAll @IntRange(min = 1, max = 15) int years,
            @ForAll CouponType couponType,
            @ForAll DayCountConvention dcc
    ) {
        Frequency freq = (couponType == CouponType.ZERO_COUPON) ? Frequency.ZERO : Frequency.SEMI_ANNUAL;
        LocalDate issue = LocalDate.of(2025, 1, 10);
        LocalDate maturity = issue.plusYears(years);
        BigDecimal face = new BigDecimal("250000");

        BondTermSheet bond = new BondTermSheet(
                "INV-SCHED", "ISIN", "Issuer", "INR",
                face,
                new BigDecimal("0.0775"),
                couponType,
                freq,
                dcc,
                BusinessDayConvention.MODIFIED_FOLLOWING,
                issue,
                maturity,
                null, null, null, new BigDecimal("125"), null
        );

        List<CashFlow> schedule = engine.generateSchedule(bond);
        assertFalse(schedule.isEmpty());

        BigDecimal totalPrincipal = BigDecimal.ZERO;
        LocalDate prevDate = issue;
        for (CashFlow cf : schedule) {
            assertFalse(cf.accrualEnd().isBefore(prevDate));
            assertTrue(cf.dayCountFraction().compareTo(BigDecimal.ZERO) >= 0);
            totalPrincipal = totalPrincipal.add(cf.principalAmount(), FinancialMath.CALC_MC);
            prevDate = cf.accrualEnd();
        }
        assertTrue(totalPrincipal.subtract(face).abs().compareTo(new BigDecimal("0.0001")) <= 0,
                "Principal conservation violated: sum=" + totalPrincipal + " face=" + face);
        assertEquals(0, schedule.getLast().remainingNotional().compareTo(BigDecimal.ZERO));
    }

    @Property(tries = 60)
    void ytmRoundTripInvariant(
            @ForAll @IntRange(min = 2, max = 15) int years,
            @ForAll @IntRange(min = 0, max = 1200) int couponBps,
            @ForAll @IntRange(min = 100, max = 1500) int yieldBps
    ) {
        LocalDate issue = LocalDate.of(2024, 4, 1);
        LocalDate maturity = issue.plusYears(years);
        LocalDate settle = LocalDate.of(2025, 10, 18);

        BondTermSheet bond = BondTermSheet.fixedBond(
                "INV-YTM",
                new BigDecimal("100000"),
                BigDecimal.valueOf(couponBps).divide(BigDecimal.valueOf(10_000)),
                Frequency.SEMI_ANNUAL,
                DayCountConvention.ACT_365F,
                issue,
                maturity
        );

        BigDecimal inputYield = BigDecimal.valueOf(yieldBps).divide(BigDecimal.valueOf(10_000));
        BondValuationResult priced = engine.priceFromYield(bond, settle, inputYield);
        BondValuationResult solved = engine.solveYieldToMaturity(bond, settle, priced.cleanPrice(), true);

        assertTrue(solved.yieldToMaturity().subtract(priced.yieldToMaturity()).abs()
                .compareTo(new BigDecimal("0.000005")) <= 0);
    }

    @Property(tries = 10)
    void parallelBatchExecutionIsBitForBitDeterministic(@ForAll @IntRange(min = 2, max = 8) int workerThreads) {
        MarketDataRegistry registry = new MarketDataRegistry();
        BatchPricingService batchService = new BatchPricingService(engine, registry);

        List<BatchPricingService.BatchPricingItem> items = new ArrayList<>(120);
        LocalDate settle = LocalDate.of(2026, 12, 1);
        for (int i = 0; i < 120; i++) {
            BondTermSheet bond = BondTermSheet.fixedBond(
                    "PAR-BATCH-" + i,
                    new BigDecimal("100000"),
                    BigDecimal.valueOf(600 + (i * 5L)).divide(BigDecimal.valueOf(10_000)),
                    i % 2 == 0 ? Frequency.SEMI_ANNUAL : Frequency.QUARTERLY,
                    DayCountConvention.values()[i % DayCountConvention.values().length],
                    LocalDate.of(2024, 1, 15).plusDays(i),
                    LocalDate.of(2029, 1, 15).plusMonths(i % 24)
            );
            items.add(new BatchPricingService.BatchPricingItem(
                    bond,
                    settle,
                    i % 3 == 0 ? null : new BigDecimal("0.0785"),
                    BigDecimal.valueOf(50 + i)
            ));
        }

        BatchPricingService.BatchPricingResponse seq = batchService.priceBatchSequential(items);
        BatchPricingService.BatchPricingResponse par = batchService.priceBatchParallel(items, workerThreads);

        assertEquals(seq.results().size(), par.results().size());
        for (int i = 0; i < items.size(); i++) {
            assertEquals(seq.results().get(i).dirtyPrice(), par.results().get(i).dirtyPrice());
            assertEquals(seq.results().get(i).cleanPrice(), par.results().get(i).cleanPrice());
            assertEquals(seq.results().get(i).yieldToMaturity(), par.results().get(i).yieldToMaturity());
        }
    }
}
