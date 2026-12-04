package com.yubi.bondpricing.conventions;

import java.time.LocalDate;

/**
 * Payment date adjustment conventions for non-business days.
 */
public enum BusinessDayConvention {
    UNADJUSTED {
        @Override
        public LocalDate adjust(LocalDate date, HolidayCalendar calendar) {
            return date;
        }
    },
    FOLLOWING {
        @Override
        public LocalDate adjust(LocalDate date, HolidayCalendar calendar) {
            LocalDate d = date;
            while (!calendar.isBusinessDay(d)) {
                d = d.plusDays(1);
            }
            return d;
        }
    },
    MODIFIED_FOLLOWING {
        @Override
        public LocalDate adjust(LocalDate date, HolidayCalendar calendar) {
            LocalDate forward = FOLLOWING.adjust(date, calendar);
            if (forward.getMonth() != date.getMonth()) {
                return PRECEDING.adjust(date, calendar);
            }
            return forward;
        }
    },
    PRECEDING {
        @Override
        public LocalDate adjust(LocalDate date, HolidayCalendar calendar) {
            LocalDate d = date;
            while (!calendar.isBusinessDay(d)) {
                d = d.minusDays(1);
            }
            return d;
        }
    };

    public abstract LocalDate adjust(LocalDate date, HolidayCalendar calendar);
}
