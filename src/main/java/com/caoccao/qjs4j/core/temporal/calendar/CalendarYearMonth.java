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

package com.caoccao.qjs4j.core.temporal.calendar;

import com.caoccao.qjs4j.core.temporal.IsoDate;

/**
 * A month of a calendar.
 *
 * @param year
 *            the year
 * @param month
 *            the position of the month in the year, from 1 on
 */
public record CalendarYearMonth(int year, int month) {
    /** Years in which {@link #LUNISOLAR_CYCLE_MONTHS} pass in the calendars with leap months, or almost. */
    private static final long LUNISOLAR_CYCLE_YEARS = 19L;
    private static final long LUNISOLAR_CYCLE_MONTHS = 235L;

    /** The number of months from this month to another one, negative if that one is earlier. */
    public long monthsUntil(TemporalCalendarId calendar, CalendarYearMonth other) {
        return TemporalMonths.countBeforeYear(calendar, other.year) + other.month
                - TemporalMonths.countBeforeYear(calendar, year) - month;
    }

    /**
     * Add months.
     *
     * @param calendar
     *            the calendar
     * @param months
     *            the months, which can be negative
     * @return the month
     */
    public CalendarYearMonth plusMonths(TemporalCalendarId calendar, long months) {
        if (!calendar.isLunisolar()) {
            int monthsPerYear = TemporalMonths.get(calendar, year).size();
            long index = month - 1L + months;
            return new CalendarYearMonth((int) (year + Math.floorDiv(index, monthsPerYear)),
                    Math.floorMod(index, monthsPerYear) + 1);
        }
        int resultYear = (int) (year + Math.floorDiv(months * LUNISOLAR_CYCLE_YEARS, LUNISOLAR_CYCLE_MONTHS));
        long count = TemporalMonths.countBeforeYear(calendar, year) + month - 1 + months;
        while (count < TemporalMonths.countBeforeYear(calendar, resultYear)) {
            resultYear--;
        }
        while (count >= TemporalMonths.countBeforeYear(calendar, resultYear + 1)) {
            resultYear++;
        }
        return new CalendarYearMonth(resultYear,
                (int) (count - TemporalMonths.countBeforeYear(calendar, resultYear)) + 1);
    }

    /**
     * A day of the month, or its last day if it does not have that many. The date can be outside the range of Temporal.
     */
    public IsoDate toDate(TemporalCalendarId calendar, int day) {
        IsoCalendarMonth slot = TemporalMonths.get(calendar, year).getByMonthNumber(month);
        return TemporalCalendarConversion.toIso(calendar, year, slot, Math.min(day, slot.daysInMonth()));
    }
}
