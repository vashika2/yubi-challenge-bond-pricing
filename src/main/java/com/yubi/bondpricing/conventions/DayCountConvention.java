package com.yubi.bondpricing.conventions;

import com.yubi.bondpricing.domain.DomainException;
import com.yubi.bondpricing.domain.FinancialMath;
import com.yubi.bondpricing.domain.Frequency;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.Year;
import java.time.temporal.ChronoUnit;

/**
 * Standard fixed-income day-count conventions implemented with deterministic BigDecimal arithmetic.
 */
public enum DayCountConvention {
    ACT_360 {
        @Override
        public BigDecimal yearFraction(LocalDate start, LocalDate end, LocalDate refStart, LocalDate refEnd, Frequency freq) {
            validateDates(start, end);
            long days = ChronoUnit.DAYS.between(start, end);
            return FinancialMath.div(BigDecimal.valueOf(days), BigDecimal.valueOf(360));
        }
    },
    ACT_365F {
        @Override
        public BigDecimal yearFraction(LocalDate start, LocalDate end, LocalDate refStart, LocalDate refEnd, Frequency freq) {
            validateDates(start, end);
            long days = ChronoUnit.DAYS.between(start, end);
            return FinancialMath.div(BigDecimal.valueOf(days), BigDecimal.valueOf(365));
        }
    },
    ACT_ACT_ISDA {
        @Override
        public BigDecimal yearFraction(LocalDate start, LocalDate end, LocalDate refStart, LocalDate refEnd, Frequency freq) {
            validateDates(start, end);
            if (start.equals(end)) {
                return BigDecimal.ZERO;
            }
            if (start.getYear() == end.getYear()) {
                long days = ChronoUnit.DAYS.between(start, end);
                long denom = Year.isLeap(start.getYear()) ? 366L : 365L;
                return FinancialMath.div(BigDecimal.valueOf(days), BigDecimal.valueOf(denom));
            }

            BigDecimal total = BigDecimal.ZERO;
            LocalDate cursor = start;
            for (int y = start.getYear(); y <= end.getYear(); y++) {
                LocalDate yearEnd = (y == end.getYear()) ? end : LocalDate.of(y + 1, 1, 1);
                long days = ChronoUnit.DAYS.between(cursor, yearEnd);
                long denom = Year.isLeap(y) ? 366L : 365L;
                total = total.add(FinancialMath.div(BigDecimal.valueOf(days), BigDecimal.valueOf(denom)), FinancialMath.CALC_MC);
                cursor = yearEnd;
            }
            return total;
        }
    },
    ACT_ACT_ICMA {
        @Override
        public BigDecimal yearFraction(LocalDate start, LocalDate end, LocalDate refStart, LocalDate refEnd, Frequency freq) {
            validateDates(start, end);
            if (start.equals(end)) {
                return BigDecimal.ZERO;
            }
            if (refStart == null || refEnd == null || freq == null || freq.periodsPerYear() == 0) {
                return ACT_365F.yearFraction(start, end, null, null, freq);
            }
            long actualDays = ChronoUnit.DAYS.between(start, end);
            long refDays = ChronoUnit.DAYS.between(refStart, refEnd);
            if (refDays <= 0) {
                return ACT_365F.yearFraction(start, end, null, null, freq);
            }
            BigDecimal denom = BigDecimal.valueOf(freq.periodsPerYear()).multiply(BigDecimal.valueOf(refDays), FinancialMath.CALC_MC);
            return FinancialMath.div(BigDecimal.valueOf(actualDays), denom);
        }
    },
    THIRTY_360_US {
        @Override
        public BigDecimal yearFraction(LocalDate start, LocalDate end, LocalDate refStart, LocalDate refEnd, Frequency freq) {
            validateDates(start, end);
            int d1 = start.getDayOfMonth() == 31 ? 30 : start.getDayOfMonth();
            int d2 = (end.getDayOfMonth() == 31 && d1 == 30) ? 30 : end.getDayOfMonth();
            return thirty360Fraction(start, end, d1, d2);
        }
    },
    THIRTY_E_360 {
        @Override
        public BigDecimal yearFraction(LocalDate start, LocalDate end, LocalDate refStart, LocalDate refEnd, Frequency freq) {
            validateDates(start, end);
            int d1 = Math.min(start.getDayOfMonth(), 30);
            int d2 = Math.min(end.getDayOfMonth(), 30);
            return thirty360Fraction(start, end, d1, d2);
        }
    };

    public abstract BigDecimal yearFraction(LocalDate start, LocalDate end, LocalDate refStart, LocalDate refEnd, Frequency freq);

    public BigDecimal yearFraction(LocalDate start, LocalDate end) {
        return yearFraction(start, end, null, null, null);
    }

    protected static void validateDates(LocalDate start, LocalDate end) {
        if (start == null || end == null) {
            throw new DomainException("Day-count start and end dates must not be null");
        }
        if (end.isBefore(start)) {
            throw new DomainException("End date " + end + " cannot be before start date " + start);
        }
    }

    private static BigDecimal thirty360Fraction(LocalDate start, LocalDate end, int d1, int d2) {
        long days = 360L * (end.getYear() - start.getYear())
                + 30L * (end.getMonthValue() - start.getMonthValue())
                + (d2 - d1);
        return FinancialMath.div(BigDecimal.valueOf(days), BigDecimal.valueOf(360));
    }
}
