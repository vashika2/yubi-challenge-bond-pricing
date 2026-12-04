package com.yubi.bondpricing.schedule;

import com.yubi.bondpricing.conventions.HolidayCalendar;
import com.yubi.bondpricing.domain.BondTermSheet;
import com.yubi.bondpricing.domain.CouponType;
import com.yubi.bondpricing.domain.FinancialMath;
import com.yubi.bondpricing.domain.Frequency;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Generates deterministic coupon and principal cash-flow schedules supporting
 * fixed, zero-coupon, step-up, floating, amortizing, and stub-period conventions.
 */
public final class CashFlowScheduleGenerator {

    private final HolidayCalendar calendar;

    public CashFlowScheduleGenerator() {
        this(HolidayCalendar.weekendsOnly());
    }

    public CashFlowScheduleGenerator(HolidayCalendar calendar) {
        this.calendar = calendar;
    }

    public List<CashFlow> generate(BondTermSheet bond) {
        if (bond.couponType() == CouponType.ZERO_COUPON || bond.frequency() == Frequency.ZERO) {
            LocalDate payDate = bond.businessDayConvention().adjust(bond.maturityDate(), calendar);
            BigDecimal dcf = bond.dayCountConvention().yearFraction(
                    bond.issueDate(), bond.maturityDate(), bond.issueDate(), bond.maturityDate(), Frequency.ANNUAL);
            return List.of(new CashFlow(
                    1,
                    bond.issueDate(),
                    bond.maturityDate(),
                    payDate,
                    dcf,
                    BigDecimal.ZERO,
                    BigDecimal.ZERO,
                    bond.faceValue(),
                    BigDecimal.ZERO
            ));
        }

        List<LocalDate> boundaries = buildPeriodBoundaries(bond);
        int numPeriods = boundaries.size() - 1;
        List<CashFlow> cashFlows = new ArrayList<>(numPeriods);

        BigDecimal remainingNotional = bond.faceValue();
        BigDecimal totalRedeemed = BigDecimal.ZERO;
        int months = bond.frequency().monthsPerPeriod();
        boolean eom = isEndOfMonth(bond.maturityDate());

        for (int i = 0; i < numPeriods; i++) {
            LocalDate accrualStart = boundaries.get(i);
            LocalDate accrualEnd = boundaries.get(i + 1);
            boolean isFinal = (i == numPeriods - 1);

            LocalDate refStart = accrualStart;
            LocalDate refEnd = accrualEnd;
            if (i == 0) {
                LocalDate notionalStart = shiftMonths(accrualEnd, -months, eom);
                if (!notionalStart.equals(accrualStart)) {
                    refStart = notionalStart;
                }
            } else if (isFinal) {
                LocalDate notionalEnd = shiftMonths(accrualStart, months, eom);
                if (!notionalEnd.equals(accrualEnd)) {
                    refEnd = notionalEnd;
                }
            }

            BigDecimal dcf = bond.dayCountConvention().yearFraction(
                    accrualStart, accrualEnd, refStart, refEnd, bond.frequency());
            BigDecimal rate = resolveCouponRate(bond, accrualStart);
            BigDecimal coupon = remainingNotional
                    .multiply(rate, FinancialMath.CALC_MC)
                    .multiply(dcf, FinancialMath.CALC_MC);

            BigDecimal principal;
            if (isFinal) {
                principal = bond.faceValue().subtract(totalRedeemed, FinancialMath.CALC_MC);
            } else {
                principal = resolveScheduledPrincipal(bond, accrualEnd, numPeriods, remainingNotional);
            }

            if (principal.compareTo(remainingNotional) > 0) {
                principal = remainingNotional;
            }

            totalRedeemed = totalRedeemed.add(principal, FinancialMath.CALC_MC);
            remainingNotional = bond.faceValue().subtract(totalRedeemed, FinancialMath.CALC_MC);
            if (isFinal) {
                remainingNotional = BigDecimal.ZERO;
            }

            LocalDate paymentDate = bond.businessDayConvention().adjust(accrualEnd, calendar);
            cashFlows.add(new CashFlow(
                    i + 1,
                    accrualStart,
                    accrualEnd,
                    paymentDate,
                    dcf,
                    rate,
                    coupon,
                    principal,
                    remainingNotional
            ));
        }

        return Collections.unmodifiableList(cashFlows);
    }

    private List<LocalDate> buildPeriodBoundaries(BondTermSheet bond) {
        int months = bond.frequency().monthsPerPeriod();
        List<LocalDate> dates = new ArrayList<>();

        if (bond.firstCouponDate() != null) {
            boolean eom = isEndOfMonth(bond.firstCouponDate());
            dates.add(bond.issueDate());
            dates.add(bond.firstCouponDate());
            int step = 1;
            while (true) {
                LocalDate next = shiftMonths(bond.firstCouponDate(), step * months, eom);
                if (!next.isBefore(bond.maturityDate())) {
                    if (!dates.getLast().equals(bond.maturityDate())) {
                        dates.add(bond.maturityDate());
                    }
                    break;
                }
                dates.add(next);
                step++;
            }
            return dates;
        }

        boolean eom = isEndOfMonth(bond.maturityDate());
        dates.add(bond.maturityDate());
        int step = 1;
        while (true) {
            LocalDate prev = shiftMonths(bond.maturityDate(), -step * months, eom);
            if (!prev.isAfter(bond.issueDate())) {
                dates.add(bond.issueDate());
                break;
            }
            dates.add(prev);
            step++;
        }
        Collections.reverse(dates);
        return dates;
    }

    private BigDecimal resolveCouponRate(BondTermSheet bond, LocalDate accrualStart) {
        return switch (bond.couponType()) {
            case FIXED, AMORTIZING -> bond.couponRate();
            case ZERO_COUPON -> BigDecimal.ZERO;
            case STEP_UP -> {
                Map.Entry<LocalDate, BigDecimal> entry = bond.stepUpSchedule().floorEntry(accrualStart);
                yield entry != null ? entry.getValue() : bond.couponRate();
            }
            case FLOATING -> {
                BigDecimal benchmark = bond.floatingBenchmarkRate() != null
                        ? bond.floatingBenchmarkRate()
                        : bond.couponRate();
                BigDecimal spread = bond.floatingSpreadBps() != null
                        ? FinancialMath.bpsToDecimal(bond.floatingSpreadBps())
                        : BigDecimal.ZERO;
                BigDecimal effective = benchmark.add(spread, FinancialMath.CALC_MC);
                yield effective.max(BigDecimal.ZERO);
            }
        };
    }

    private BigDecimal resolveScheduledPrincipal(
            BondTermSheet bond,
            LocalDate accrualEnd,
            int numPeriods,
            BigDecimal remainingNotional
    ) {
        if (!bond.amortizationSchedule().isEmpty()) {
            BigDecimal fraction = bond.amortizationSchedule().get(accrualEnd);
            if (fraction != null && fraction.compareTo(BigDecimal.ZERO) > 0) {
                return bond.faceValue().multiply(fraction, FinancialMath.CALC_MC);
            }
            return BigDecimal.ZERO;
        }
        if (bond.couponType() == CouponType.AMORTIZING && numPeriods > 0) {
            BigDecimal equalPrincipal = FinancialMath.div(bond.faceValue(), BigDecimal.valueOf(numPeriods));
            return equalPrincipal.min(remainingNotional);
        }
        return BigDecimal.ZERO;
    }

    private static boolean isEndOfMonth(LocalDate date) {
        return date.getDayOfMonth() == date.lengthOfMonth();
    }

    private static LocalDate shiftMonths(LocalDate base, int deltaMonths, boolean preserveEom) {
        LocalDate shifted = base.plusMonths(deltaMonths);
        if (preserveEom) {
            return shifted.withDayOfMonth(shifted.lengthOfMonth());
        }
        return shifted;
    }
}
