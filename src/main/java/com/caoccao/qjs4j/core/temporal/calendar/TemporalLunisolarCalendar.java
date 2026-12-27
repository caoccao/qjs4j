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

/** Converts dates between the ISO calendar and the Chinese and the Korean calendar. */
final class TemporalLunisolarCalendar {
    private static final long[] CHINESE_YEARS;
    private static final long[] DANGI_YEARS;
    /** The first day of {@link LunisolarYear#FIRST_YEAR}. */
    private static final long FIRST_DAY = new IsoDate(1900, 1, 31).toEpochDay();
    static {
        CHINESE_YEARS = yearStarts(TemporalCalendarId.CHINESE);
        DANGI_YEARS = yearStarts(TemporalCalendarId.DANGI);
    }

    private TemporalLunisolarCalendar() {
    }

    static IsoCalendarDate fromIso(IsoDate date, TemporalCalendarId calendar) {
        long epochDay = date.toEpochDay();
        // A year begins in January or February.
        int year = date.year();
        long start = startOfYear(calendar, year);
        if (epochDay < start) {
            year--;
            start = startOfYear(calendar, year);
        }
        return TemporalMonths.get(calendar, year).dateAtDayOffset(year, epochDay - start);
    }

    /** The months from the start of {@link LunisolarYear#FIRST_YEAR} to the start of another year. */
    static long monthsBeforeYear(TemporalCalendarId calendar, int year) {
        // Months begin at most two days before or after the mean new moons, wherever the year is.
        return Math.round((startOfYear(calendar, year) - FIRST_DAY) / LunisolarYear.DAYS_PER_MONTH);
    }

    private static long startOfYear(TemporalCalendarId calendar, int year) {
        long[] starts = calendar == TemporalCalendarId.DANGI ? DANGI_YEARS : CHINESE_YEARS;
        int index = year - LunisolarYear.FIRST_YEAR;
        return index >= 0 && index < starts.length ? starts[index] : LunisolarYear.of(calendar, year).start();
    }

    static IsoDate toIso(TemporalCalendarId calendar, int year, IsoCalendarMonth month, int day) {
        return IsoDate.createFromEpochDay(startOfYear(calendar, year)
                + TemporalMonths.get(calendar, year).daysBeforeMonth(month.monthNumber()) + day - 1);
    }

    private static long[] yearStarts(TemporalCalendarId calendar) {
        long[] starts = new long[LunisolarYear.LAST_YEAR - LunisolarYear.FIRST_YEAR + 2];
        starts[0] = FIRST_DAY;
        for (int i = 1; i < starts.length; i++) {
            TemporalMonths months = TemporalMonths.get(calendar, LunisolarYear.FIRST_YEAR + i - 1);
            starts[i] = starts[i - 1] + months.daysBeforeMonth(months.size() + 1);
        }
        return starts;
    }
}
