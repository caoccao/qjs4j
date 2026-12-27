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

package com.caoccao.qjs4j.core.temporal.iso;

import com.caoccao.qjs4j.core.temporal.calendar.TemporalCalendarId;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalMonths;

public record IsoYearMonth(int year, int monthNumber) {
    private static final long HEBREW_CYCLE_MONTHS = 235;
    private static final long HEBREW_CYCLE_YEARS = 19;
    private static final int YEAR_LIMIT = 300_000;

    public static IsoYearMonth getNextMonth(TemporalCalendarId calendarId, IsoYearMonth currentIndex) {
        TemporalMonths monthSlots = TemporalMonths.get(calendarId, currentIndex.year());
        if (currentIndex.monthNumber() < monthSlots.size()) {
            return new IsoYearMonth(currentIndex.year(), currentIndex.monthNumber() + 1);
        }
        return new IsoYearMonth(currentIndex.year() + 1, 1);
    }

    public static IsoYearMonth getPreviousMonth(TemporalCalendarId calendarId, IsoYearMonth currentIndex) {
        if (currentIndex.monthNumber() > 1) {
            return new IsoYearMonth(currentIndex.year(), currentIndex.monthNumber() - 1);
        }
        int previousYear = currentIndex.year() - 1;
        TemporalMonths previousYearSlots = TemporalMonths.get(calendarId, previousYear);
        return new IsoYearMonth(previousYear, previousYearSlots.size());
    }

    /**
     * Add months. Calendars with the same number of months in every year, and the cycles of the Hebrew calendar, need
     * no step for each month.
     *
     * @param calendar
     *            the calendar
     * @param months
     *            the months, which can be negative
     * @return the month, or null for one that is far outside the range of Temporal
     */
    public IsoYearMonth plusMonths(TemporalCalendarId calendar, long months) {
        if (!calendar.isChineseOrDangiCalendar() && calendar != TemporalCalendarId.HEBREW) {
            int monthsPerYear = TemporalMonths.get(calendar, year).size();
            long index = monthNumber - 1L + months;
            return new IsoYearMonth((int) (year + Math.floorDiv(index, monthsPerYear)),
                    Math.floorMod(index, monthsPerYear) + 1);
        }
        IsoYearMonth result = this;
        long remaining = months;
        if (calendar == TemporalCalendarId.HEBREW) {
            result = new IsoYearMonth((int) (year + months / HEBREW_CYCLE_MONTHS * HEBREW_CYCLE_YEARS), monthNumber);
            remaining = months % HEBREW_CYCLE_MONTHS;
        }
        while (remaining != 0 && Math.abs(result.year) < YEAR_LIMIT) {
            result = remaining > 0 ? getNextMonth(calendar, result) : getPreviousMonth(calendar, result);
            remaining -= Long.signum(remaining);
        }
        return remaining == 0 ? result : null;
    }
}
