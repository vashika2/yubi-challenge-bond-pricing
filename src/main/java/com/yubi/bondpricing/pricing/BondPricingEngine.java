package com.yubi.bondpricing.pricing;

import com.yubi.bondpricing.conventions.HolidayCalendar;
import com.yubi.bondpricing.domain.BondTermSheet;
import com.yubi.bondpricing.domain.CouponType;
import com.yubi.bondpricing.domain.DomainException;
import com.yubi.bondpricing.domain.FinancialMath;
import com.yubi.bondpricing.domain.Frequency;
import com.yubi.bondpricing.marketdata.YieldCurve;
import com.yubi.bondpricing.schedule.CashFlow;
import com.yubi.bondpricing.schedule.CashFlowScheduleGenerator;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Deterministic, thread-safe fixed-income pricing and risk analytics engine.
 * Computes dirty/clean prices, accrued interest, YTM, Z-spread, duration, DV01, and convexity
 * using 34-digit Decimal128 arithmetic.
 */
@Service
public class BondPricingEngine {

    private static final BigDecimal ONE_BPS = new BigDecimal("0.0001");
    private static final BigDecimal SOLVER_TOLERANCE = new BigDecimal("1e-12");
    private static final int MAX_SOLVER_ITERATIONS = 80;

    private final CashFlowScheduleGenerator scheduleGenerator;

    public BondPricingEngine() {
        this(new CashFlowScheduleGenerator(HolidayCalendar.weekendsOnly()));
    }

    public BondPricingEngine(CashFlowScheduleGenerator scheduleGenerator) {
        this.scheduleGenerator = scheduleGenerator;
    }

    public List<CashFlow> generateSchedule(BondTermSheet bond) {
        return scheduleGenerator.generate(bond);
    }

    public BondValuationResult priceFromYield(BondTermSheet bond, LocalDate settlementDate, BigDecimal yield) {
        long startNanos = System.nanoTime();
        validateSettlementDate(bond, settlementDate);
        validateYield(bond, yield);

        List<CashFlow> fullSchedule = scheduleGenerator.generate(bond);
        List<CashFlow> futureCashFlows = filterFutureCashFlows(fullSchedule, settlementDate);
        BigDecimal accrued = computeAccruedInterest(bond, fullSchedule, settlementDate);

        YieldMetrics metrics = evaluateYieldMetrics(bond, fullSchedule, futureCashFlows, settlementDate, yield);
        BigDecimal dirty = metrics.dirtyPrice();
        BigDecimal clean = dirty.subtract(accrued, FinancialMath.CALC_MC);

        BigDecimal dirtyUp = evaluateYieldMetrics(bond, fullSchedule, futureCashFlows, settlementDate,
                yield.add(ONE_BPS, FinancialMath.CALC_MC)).dirtyPrice();
        BigDecimal dirtyDown = evaluateYieldMetrics(bond, fullSchedule, futureCashFlows, settlementDate,
                yield.subtract(ONE_BPS, FinancialMath.CALC_MC)).dirtyPrice();
        BigDecimal dv01 = FinancialMath.div(dirtyDown.subtract(dirtyUp, FinancialMath.CALC_MC), FinancialMath.TWO);

        long elapsed = System.nanoTime() - startNanos;
        return buildResult(
                bond, settlementDate, dirty, clean, accrued, yield, BigDecimal.ZERO,
                metrics.macaulayDuration(), metrics.modifiedDuration(), dv01, metrics.convexity(),
                futureCashFlows, elapsed
        );
    }

    public BondValuationResult priceFromCurve(
            BondTermSheet bond,
            LocalDate settlementDate,
            YieldCurve curve,
            BigDecimal zSpreadBps
    ) {
        long startNanos = System.nanoTime();
        validateSettlementDate(bond, settlementDate);
        BigDecimal spreadBps = zSpreadBps == null ? BigDecimal.ZERO : zSpreadBps;

        List<CashFlow> fullSchedule = scheduleGenerator.generate(bond);
        List<CashFlow> futureCashFlows = filterFutureCashFlows(fullSchedule, settlementDate);
        BigDecimal accrued = computeAccruedInterest(bond, fullSchedule, settlementDate);

        BigDecimal dirty = BigDecimal.ZERO;
        for (CashFlow cf : futureCashFlows) {
            BigDecimal tYears = yearFractionFromSettlement(bond, settlementDate, cf);
            BigDecimal df = curve.discountFactor(tYears, spreadBps);
            dirty = dirty.add(cf.totalAmount().multiply(df, FinancialMath.CALC_MC), FinancialMath.CALC_MC);
        }

        BigDecimal clean = dirty.subtract(accrued, FinancialMath.CALC_MC);
        BigDecimal impliedYtm = solveYieldFromDirtyPrice(bond, fullSchedule, futureCashFlows, settlementDate, dirty);
        YieldMetrics metrics = evaluateYieldMetrics(bond, fullSchedule, futureCashFlows, settlementDate, impliedYtm);

        BigDecimal dirtyUp = BigDecimal.ZERO;
        BigDecimal dirtyDown = BigDecimal.ZERO;
        BigDecimal spreadUp = spreadBps.add(BigDecimal.ONE, FinancialMath.CALC_MC);
        BigDecimal spreadDown = spreadBps.subtract(BigDecimal.ONE, FinancialMath.CALC_MC);
        for (CashFlow cf : futureCashFlows) {
            BigDecimal tYears = yearFractionFromSettlement(bond, settlementDate, cf);
            dirtyUp = dirtyUp.add(cf.totalAmount().multiply(curve.discountFactor(tYears, spreadUp), FinancialMath.CALC_MC), FinancialMath.CALC_MC);
            dirtyDown = dirtyDown.add(cf.totalAmount().multiply(curve.discountFactor(tYears, spreadDown), FinancialMath.CALC_MC), FinancialMath.CALC_MC);
        }
        BigDecimal dv01 = FinancialMath.div(dirtyDown.subtract(dirtyUp, FinancialMath.CALC_MC), FinancialMath.TWO);

        long elapsed = System.nanoTime() - startNanos;
        return buildResult(
                bond, settlementDate, dirty, clean, accrued, impliedYtm, spreadBps,
                metrics.macaulayDuration(), metrics.modifiedDuration(), dv01, metrics.convexity(),
                futureCashFlows, elapsed
        );
    }

    public BondValuationResult solveYieldToMaturity(
            BondTermSheet bond,
            LocalDate settlementDate,
            BigDecimal targetPrice,
            boolean isCleanPrice
    ) {
        long startNanos = System.nanoTime();
        validateSettlementDate(bond, settlementDate);
        if (targetPrice == null || targetPrice.compareTo(BigDecimal.ZERO) <= 0) {
            throw new DomainException("Target price must be strictly positive");
        }

        List<CashFlow> fullSchedule = scheduleGenerator.generate(bond);
        List<CashFlow> futureCashFlows = filterFutureCashFlows(fullSchedule, settlementDate);
        BigDecimal accrued = computeAccruedInterest(bond, fullSchedule, settlementDate);
        BigDecimal targetDirty = isCleanPrice ? targetPrice.add(accrued, FinancialMath.CALC_MC) : targetPrice;

        BigDecimal solvedYtm = solveYieldFromDirtyPrice(bond, fullSchedule, futureCashFlows, settlementDate, targetDirty);
        BondValuationResult priced = priceFromYield(bond, settlementDate, solvedYtm);
        long elapsed = System.nanoTime() - startNanos;

        return new BondValuationResult(
                priced.instrumentId(),
                priced.settlementDate(),
                priced.faceValue(),
                priced.dirtyPrice(),
                priced.cleanPrice(),
                priced.accruedInterest(),
                priced.dirtyPricePer100(),
                priced.cleanPricePer100(),
                priced.yieldToMaturity(),
                priced.zSpreadBps(),
                priced.macaulayDuration(),
                priced.modifiedDuration(),
                priced.dv01(),
                priced.convexity(),
                priced.futureCashFlows(),
                elapsed
        );
    }

    public BigDecimal solveZSpreadBps(
            BondTermSheet bond,
            LocalDate settlementDate,
            YieldCurve curve,
            BigDecimal targetPrice,
            boolean isCleanPrice
    ) {
        validateSettlementDate(bond, settlementDate);
        if (targetPrice == null || targetPrice.compareTo(BigDecimal.ZERO) <= 0) {
            throw new DomainException("Target price must be strictly positive");
        }
        List<CashFlow> fullSchedule = scheduleGenerator.generate(bond);
        List<CashFlow> futureCashFlows = filterFutureCashFlows(fullSchedule, settlementDate);
        BigDecimal accrued = computeAccruedInterest(bond, fullSchedule, settlementDate);
        BigDecimal targetDirty = isCleanPrice ? targetPrice.add(accrued, FinancialMath.CALC_MC) : targetPrice;

        BigDecimal lo = new BigDecimal("-5000");
        BigDecimal hi = new BigDecimal("10000");
        BigDecimal fLo = curvePrice(bond, futureCashFlows, settlementDate, curve, lo).subtract(targetDirty, FinancialMath.CALC_MC);
        BigDecimal fHi = curvePrice(bond, futureCashFlows, settlementDate, curve, hi).subtract(targetDirty, FinancialMath.CALC_MC);
        if (fLo.signum() * fHi.signum() > 0) {
            throw new DomainException("Target price outside Z-spread solver bracket [-5000, 10000] bps");
        }

        for (int i = 0; i < MAX_SOLVER_ITERATIONS; i++) {
            BigDecimal mid = FinancialMath.div(lo.add(hi, FinancialMath.CALC_MC), FinancialMath.TWO);
            BigDecimal fMid = curvePrice(bond, futureCashFlows, settlementDate, curve, mid).subtract(targetDirty, FinancialMath.CALC_MC);
            if (fMid.abs().compareTo(new BigDecimal("1e-10")) <= 0
                    || hi.subtract(lo, FinancialMath.CALC_MC).abs().compareTo(new BigDecimal("1e-9")) <= 0) {
                return FinancialMath.roundOutput(mid);
            }
            if (fMid.signum() == fLo.signum()) {
                lo = mid;
                fLo = fMid;
            } else {
                hi = mid;
            }
        }
        return FinancialMath.roundOutput(FinancialMath.div(lo.add(hi, FinancialMath.CALC_MC), FinancialMath.TWO));
    }

    public BigDecimal computeAccruedInterest(
            BondTermSheet bond,
            List<CashFlow> fullSchedule,
            LocalDate settlementDate
    ) {
        if (bond.couponType() == CouponType.ZERO_COUPON
                || bond.frequency() == Frequency.ZERO
                || !settlementDate.isAfter(bond.issueDate())
                || !settlementDate.isBefore(bond.maturityDate())) {
            return BigDecimal.ZERO;
        }

        for (CashFlow cf : fullSchedule) {
            if (!settlementDate.isBefore(cf.accrualStart()) && settlementDate.isBefore(cf.accrualEnd())) {
                if (settlementDate.equals(cf.accrualStart())) {
                    return BigDecimal.ZERO;
                }
                BigDecimal activeNotional = cf.remainingNotional().add(cf.principalAmount(), FinancialMath.CALC_MC);
                BigDecimal accruedFraction = bond.dayCountConvention().yearFraction(
                        cf.accrualStart(), settlementDate, cf.accrualStart(), cf.accrualEnd(), bond.frequency());
                return activeNotional
                        .multiply(cf.applicableCouponRate(), FinancialMath.CALC_MC)
                        .multiply(accruedFraction, FinancialMath.CALC_MC);
            }
        }
        return BigDecimal.ZERO;
    }

    private BigDecimal curvePrice(
            BondTermSheet bond,
            List<CashFlow> futureCashFlows,
            LocalDate settlementDate,
            YieldCurve curve,
            BigDecimal zSpreadBps
    ) {
        BigDecimal pv = BigDecimal.ZERO;
        for (CashFlow cf : futureCashFlows) {
            BigDecimal tYears = yearFractionFromSettlement(bond, settlementDate, cf);
            pv = pv.add(cf.totalAmount().multiply(curve.discountFactor(tYears, zSpreadBps), FinancialMath.CALC_MC),
                    FinancialMath.CALC_MC);
        }
        return pv;
    }

    /**
     * Safeguarded Newton-Raphson + bisection root-finder for YTM.
     * Provably convergent due to strict monotonicity of option-free bond PV in yield.
     */
    private BigDecimal solveYieldFromDirtyPrice(
            BondTermSheet bond,
            List<CashFlow> fullSchedule,
            List<CashFlow> futureCashFlows,
            LocalDate settlementDate,
            BigDecimal targetDirtyPrice
    ) {
        if (targetDirtyPrice.compareTo(BigDecimal.ZERO) <= 0) {
            throw new DomainException("Target dirty price must be strictly positive");
        }

        int f = bond.frequency().effectiveCompoundingPeriods();
        BigDecimal minValidYield = BigDecimal.valueOf(-f).add(new BigDecimal("0.0001"), FinancialMath.CALC_MC);
        BigDecimal lo = new BigDecimal("-0.50").max(minValidYield);
        BigDecimal hi = new BigDecimal("1.00");

        while (evaluateYieldMetrics(bond, fullSchedule, futureCashFlows, settlementDate, lo).dirtyPrice()
                .compareTo(targetDirtyPrice) < 0) {
            lo = lo.subtract(new BigDecimal("0.50"), FinancialMath.CALC_MC).max(minValidYield);
            if (lo.compareTo(minValidYield) == 0) {
                break;
            }
        }
        while (evaluateYieldMetrics(bond, fullSchedule, futureCashFlows, settlementDate, hi).dirtyPrice()
                .compareTo(targetDirtyPrice) > 0) {
            hi = hi.multiply(FinancialMath.TWO, FinancialMath.CALC_MC);
            if (hi.compareTo(new BigDecimal("50")) > 0) {
                throw new DomainException("Target price too low to solve finite YTM");
            }
        }

        BigDecimal fLo = evaluateYieldMetrics(bond, fullSchedule, futureCashFlows, settlementDate, lo)
                .dirtyPrice().subtract(targetDirtyPrice, FinancialMath.CALC_MC);
        BigDecimal fHi = evaluateYieldMetrics(bond, fullSchedule, futureCashFlows, settlementDate, hi)
                .dirtyPrice().subtract(targetDirtyPrice, FinancialMath.CALC_MC);
        if (fLo.signum() * fHi.signum() > 0) {
            throw new DomainException("Target dirty price " + targetDirtyPrice + " is outside solvable yield bracket");
        }

        BigDecimal y = bond.couponRate() != null && bond.couponRate().compareTo(BigDecimal.ZERO) > 0
                ? bond.couponRate()
                : FinancialMath.div(lo.add(hi, FinancialMath.CALC_MC), FinancialMath.TWO);
        if (y.compareTo(lo) <= 0 || y.compareTo(hi) >= 0) {
            y = FinancialMath.div(lo.add(hi, FinancialMath.CALC_MC), FinancialMath.TWO);
        }

        for (int iter = 0; iter < MAX_SOLVER_ITERATIONS; iter++) {
            YieldMetrics m = evaluateYieldMetrics(bond, fullSchedule, futureCashFlows, settlementDate, y);
            BigDecimal diff = m.dirtyPrice().subtract(targetDirtyPrice, FinancialMath.CALC_MC);
            if (diff.abs().compareTo(SOLVER_TOLERANCE) <= 0
                    || hi.subtract(lo, FinancialMath.CALC_MC).abs().compareTo(SOLVER_TOLERANCE) <= 0) {
                return y;
            }

            if (diff.signum() > 0) {
                lo = y;
            } else {
                hi = y;
            }

            // dP/dy = -dirtyPrice * modifiedDuration
            BigDecimal deriv = m.dirtyPrice().multiply(m.modifiedDuration(), FinancialMath.CALC_MC).negate();
            BigDecimal candidate = null;
            if (deriv.abs().compareTo(new BigDecimal("1e-18")) > 0) {
                candidate = y.subtract(FinancialMath.div(diff, deriv), FinancialMath.CALC_MC);
            }
            if (candidate == null || candidate.compareTo(lo) <= 0 || candidate.compareTo(hi) >= 0) {
                y = FinancialMath.div(lo.add(hi, FinancialMath.CALC_MC), FinancialMath.TWO);
            } else {
                y = candidate;
            }
        }
        return y;
    }

    private YieldMetrics evaluateYieldMetrics(
            BondTermSheet bond,
            List<CashFlow> fullSchedule,
            List<CashFlow> futureCashFlows,
            LocalDate settlementDate,
            BigDecimal yield
    ) {
        int f = bond.frequency().effectiveCompoundingPeriods();
        BigDecimal fDec = BigDecimal.valueOf(f);
        BigDecimal periodicRate = BigDecimal.ONE.add(FinancialMath.div(yield, fDec), FinancialMath.CALC_MC);
        if (periodicRate.compareTo(BigDecimal.ZERO) <= 0) {
            throw new DomainException("Yield causes non-positive compounding factor: " + yield);
        }

        BigDecimal dirtyPrice = BigDecimal.ZERO;
        BigDecimal weightedTimeSum = BigDecimal.ZERO;
        BigDecimal convexitySum = BigDecimal.ZERO;
        BigDecimal periodStepYears = FinancialMath.div(BigDecimal.ONE, fDec);

        for (int idx = 0; idx < futureCashFlows.size(); idx++) {
            CashFlow cf = futureCashFlows.get(idx);
            BigDecimal periodsAway = computePeriodsFromSettlement(bond, fullSchedule, futureCashFlows, settlementDate, idx);
            BigDecimal yearsAway = FinancialMath.div(periodsAway, fDec);
            BigDecimal df = FinancialMath.pow(periodicRate, periodsAway.negate());
            BigDecimal pv = cf.totalAmount().multiply(df, FinancialMath.CALC_MC);

            dirtyPrice = dirtyPrice.add(pv, FinancialMath.CALC_MC);
            weightedTimeSum = weightedTimeSum.add(yearsAway.multiply(pv, FinancialMath.CALC_MC), FinancialMath.CALC_MC);
            BigDecimal convFactor = yearsAway.multiply(yearsAway.add(periodStepYears, FinancialMath.CALC_MC), FinancialMath.CALC_MC);
            convexitySum = convexitySum.add(convFactor.multiply(pv, FinancialMath.CALC_MC), FinancialMath.CALC_MC);
        }

        if (dirtyPrice.compareTo(BigDecimal.ZERO) <= 0) {
            return new YieldMetrics(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
        }
        BigDecimal macDur = FinancialMath.div(weightedTimeSum, dirtyPrice);
        BigDecimal modDur = FinancialMath.div(macDur, periodicRate);
        BigDecimal periodicRateSq = periodicRate.multiply(periodicRate, FinancialMath.CALC_MC);
        BigDecimal convexity = FinancialMath.div(convexitySum, dirtyPrice.multiply(periodicRateSq, FinancialMath.CALC_MC));
        return new YieldMetrics(dirtyPrice, macDur, modDur, convexity);
    }

    /**
     * Street-convention period distance from settlementDate to future cash flow idx:
     * fraction of current period remaining + subsequent period count.
     */
    private BigDecimal computePeriodsFromSettlement(
            BondTermSheet bond,
            List<CashFlow> fullSchedule,
            List<CashFlow> futureCashFlows,
            LocalDate settlementDate,
            int futureIdx
    ) {
        int f = bond.frequency().effectiveCompoundingPeriods();
        if (bond.couponType() == CouponType.ZERO_COUPON || bond.frequency() == Frequency.ZERO) {
            BigDecimal tYears = bond.dayCountConvention().yearFraction(
                    settlementDate, bond.maturityDate(), bond.issueDate(), bond.maturityDate(), Frequency.ANNUAL);
            return tYears.multiply(BigDecimal.valueOf(f), FinancialMath.CALC_MC);
        }

        CashFlow firstFuture = futureCashFlows.get(0);
        BigDecimal firstPeriodFraction;
        if (!settlementDate.isAfter(firstFuture.accrualStart())) {
            // Forward settlement before accrual start of first future cash flow
            BigDecimal years = bond.dayCountConvention().yearFraction(
                    settlementDate, firstFuture.accrualEnd(), firstFuture.accrualStart(), firstFuture.accrualEnd(), bond.frequency());
            firstPeriodFraction = years.multiply(BigDecimal.valueOf(f), FinancialMath.CALC_MC);
        } else {
            BigDecimal fullPeriodDcf = firstFuture.dayCountFraction();
            if (fullPeriodDcf.compareTo(BigDecimal.ZERO) <= 0) {
                firstPeriodFraction = BigDecimal.ONE;
            } else {
                BigDecimal remDcf = bond.dayCountConvention().yearFraction(
                        settlementDate, firstFuture.accrualEnd(),
                        firstFuture.accrualStart(), firstFuture.accrualEnd(), bond.frequency());
                firstPeriodFraction = FinancialMath.div(remDcf, fullPeriodDcf);
            }
        }
        return firstPeriodFraction.add(BigDecimal.valueOf(futureIdx), FinancialMath.CALC_MC);
    }

    private BigDecimal yearFractionFromSettlement(BondTermSheet bond, LocalDate settlementDate, CashFlow cf) {
        return bond.dayCountConvention().yearFraction(
                settlementDate, cf.accrualEnd(), cf.accrualStart(), cf.accrualEnd(), bond.frequency());
    }

    private List<CashFlow> filterFutureCashFlows(List<CashFlow> fullSchedule, LocalDate settlementDate) {
        List<CashFlow> future = fullSchedule.stream()
                .filter(cf -> cf.accrualEnd().isAfter(settlementDate))
                .toList();
        if (future.isEmpty()) {
            throw new DomainException("No remaining cash flows after settlementDate " + settlementDate);
        }
        return future;
    }

    private void validateSettlementDate(BondTermSheet bond, LocalDate settlementDate) {
        if (settlementDate == null) {
            throw new DomainException("settlementDate is required");
        }
        if (!settlementDate.isBefore(bond.maturityDate())) {
            throw new DomainException("settlementDate must be strictly before maturityDate");
        }
    }

    private void validateYield(BondTermSheet bond, BigDecimal yield) {
        if (yield == null) {
            throw new DomainException("yield is required");
        }
        int f = bond.frequency().effectiveCompoundingPeriods();
        if (yield.compareTo(BigDecimal.valueOf(-f)) <= 0) {
            throw new DomainException("yield must be strictly greater than -" + f);
        }
    }

    private BondValuationResult buildResult(
            BondTermSheet bond,
            LocalDate settlementDate,
            BigDecimal dirty,
            BigDecimal clean,
            BigDecimal accrued,
            BigDecimal ytm,
            BigDecimal zSpreadBps,
            BigDecimal macDur,
            BigDecimal modDur,
            BigDecimal dv01,
            BigDecimal convexity,
            List<CashFlow> futureCashFlows,
            long elapsedNanos
    ) {
        BigDecimal per100Factor = FinancialMath.div(FinancialMath.HUNDRED, bond.faceValue());
        return new BondValuationResult(
                bond.instrumentId(),
                settlementDate,
                FinancialMath.roundPrice(bond.faceValue()),
                FinancialMath.roundPrice(dirty),
                FinancialMath.roundPrice(clean),
                FinancialMath.roundPrice(accrued),
                FinancialMath.roundPrice(dirty.multiply(per100Factor, FinancialMath.CALC_MC)),
                FinancialMath.roundPrice(clean.multiply(per100Factor, FinancialMath.CALC_MC)),
                FinancialMath.roundOutput(ytm),
                FinancialMath.roundOutput(zSpreadBps),
                FinancialMath.roundOutput(macDur),
                FinancialMath.roundOutput(modDur),
                FinancialMath.roundPrice(dv01),
                FinancialMath.roundOutput(convexity),
                futureCashFlows,
                elapsedNanos
        );
    }

    private record YieldMetrics(
            BigDecimal dirtyPrice,
            BigDecimal macaulayDuration,
            BigDecimal modifiedDuration,
            BigDecimal convexity
    ) {
    }
}
