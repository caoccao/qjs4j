/*
 * Copyright (c) 2025-2027. caoccao.com Sam Cao
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.caoccao.qjs4j.core.temporal.duration;

import com.caoccao.qjs4j.core.temporal.IsoDate;
import com.caoccao.qjs4j.core.temporal.TemporalUnit;
import com.caoccao.qjs4j.core.temporal.calendar.CalendarYearMonth;
import com.caoccao.qjs4j.core.temporal.calendar.IsoCalendarDate;
import com.caoccao.qjs4j.core.temporal.calendar.IsoCalendarMonth;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalCalendarId;

public record TemporalDurationDateWeek(long years, long months, long weeks, long days) {
    public static final TemporalDurationDateWeek ZERO = new TemporalDurationDateWeek(0, 0, 0, 0);

    /**
     * CalendarDateUntil: the calendar units between two dates.
     *
     * @param first
     *            the date to begin at
     * @param second
     *            the other date, which can be earlier
     * @param calendar
     *            the calendar
     * @param largestUnit
     *            the largest unit of the result
     * @return the duration
     */
    public static TemporalDurationDateWeek calendarDateUntil(IsoDate first, IsoDate second, TemporalCalendarId calendar,
            TemporalUnit largestUnit) {
        int sign = Integer.signum(second.compareTo(first));
        if (sign == 0) {
            return ZERO;
        }
        if (largestUnit != TemporalUnit.YEAR && largestUnit != TemporalUnit.MONTH) {
            return withRemainingDays(0, 0, second.toEpochDay() - first.toEpochDay(), largestUnit);
        }
        IsoCalendarDate start = first.toIsoCalendarDate(calendar);
        IsoCalendarDate end = second.toIsoCalendarDate(calendar);
        int years = 0;
        if (largestUnit == TemporalUnit.YEAR) {
            years = end.year() - start.year();
            if (surpassesInYear(sign, start, end, calendar)) {
                years -= sign;
            }
        }
        // A month is complete on the day with the same number, even if it does not have that day.
        IsoCalendarMonth startMonth = IsoCalendarMonth.constrain(calendar, start.year() + years, start.monthCode());
        CalendarYearMonth month = new CalendarYearMonth(start.year() + years, startMonth.monthNumber());
        long months = month.monthsUntil(calendar, new CalendarYearMonth(end.year(), end.month()));
        if (sign * Integer.compare(start.day(), end.day()) > 0) {
            months -= sign;
        }
        long lastDay = month.plusMonths(calendar, months).toDate(calendar, start.day()).toEpochDay();
        return withRemainingDays(years, months, second.toEpochDay() - lastDay, largestUnit);
    }

    /** NonISODateSurpasses: whether a date is beyond the end if it is moved to the year of the end. */
    private static boolean surpassesInYear(int sign, IsoCalendarDate start, IsoCalendarDate end,
            TemporalCalendarId calendar) {
        // The codes sort like the months. A leap month comes after the month with the same number.
        int comparison = start.monthCode().compareTo(end.monthCode());
        if (comparison == 0) {
            comparison = Integer.compare(start.day(), end.day());
        }
        if (sign * comparison > 0) {
            return true;
        }
        comparison = Integer.compare(IsoCalendarMonth.constrain(calendar, end.year(), start.monthCode()).monthNumber(),
                end.month());
        if (comparison == 0) {
            comparison = Integer.compare(start.day(), end.day());
        }
        return sign * comparison > 0;
    }

    private static TemporalDurationDateWeek withRemainingDays(long years, long months, long dayDifference,
            TemporalUnit largestUnit) {
        long weeks = 0;
        if (largestUnit == TemporalUnit.WEEK) {
            weeks = dayDifference / 7;
            dayDifference = dayDifference % 7;
        }
        return new TemporalDurationDateWeek(years, months, weeks, dayDifference);
    }

    public TemporalDurationDateWeek adjust(long newDays, Long newWeeks, Long newMonths) {
        long adjustedMonths = newMonths == null ? months : newMonths;
        long adjustedWeeks = newWeeks == null ? weeks : newWeeks;
        return new TemporalDurationDateWeek(years, adjustedMonths, adjustedWeeks, newDays);
    }

    public int sign() {
        if (years > 0 || months > 0 || weeks > 0 || days > 0) {
            return 1;
        } else if (years < 0 || months < 0 || weeks < 0 || days < 0) {
            return -1;
        } else {
            return 0;
        }
    }
}
