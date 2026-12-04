package com.yubi.bondpricing.conventions;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.Set;

/**
 * Business-day holiday calendar abstraction.
 */
@FunctionalInterface
public interface HolidayCalendar {

    boolean isHoliday(LocalDate date);

    default boolean isBusinessDay(LocalDate date) {
        DayOfWeek dow = date.getDayOfWeek();
        return dow != DayOfWeek.SATURDAY && dow != DayOfWeek.SUNDAY && !isHoliday(date);
    }

    static HolidayCalendar weekendsOnly() {
        return date -> false;
    }

    static HolidayCalendar of(Set<LocalDate> holidays) {
        Set<LocalDate> immutable = Set.copyOf(holidays);
        return immutable::contains;
    }
}
