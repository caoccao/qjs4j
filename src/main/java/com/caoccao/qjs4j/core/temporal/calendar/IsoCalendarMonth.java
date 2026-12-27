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

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.temporal.TemporalError;
import com.caoccao.qjs4j.core.temporal.TemporalOverflow;

public record IsoCalendarMonth(int monthNumber, boolean leapMonth, String monthCode, int daysInMonth) {

    /** The month with a code, or the one that takes the place of a leap month in a year without it. */
    public static IsoCalendarMonth constrain(TemporalCalendarId calendar, int year, String monthCode) {
        TemporalMonths months = TemporalMonths.get(calendar, year);
        IsoCalendarMonth month = months.getByMonthCode(monthCode);
        return month == null
                ? months.getByMonthCode(calendar.resolveFallbackMonthCodeForMissingLeapMonth(monthCode))
                : month;
    }

    /**
     * The month that the fields of a date say.
     *
     * @param context
     *            the context
     * @param calendarId
     *            the calendar
     * @param calendarYear
     *            the year
     * @param month
     *            the month's position in the year, or null
     * @param monthCode
     *            the month's code, or null when there is a position
     * @param overflow
     *            whether a month that the year does not have is an error
     * @return the month, or null after an error
     */
    public static IsoCalendarMonth resolve(JSContext context, TemporalCalendarId calendarId, int calendarYear,
            Integer month, String monthCode, String overflow) {
        TemporalMonths months = TemporalMonths.get(calendarId, calendarYear);
        boolean reject = TemporalOverflow.REJECT.matches(overflow);
        if (monthCode == null) {
            if (month > months.size() && reject) {
                return TemporalError.MONTH_OUT_OF_RANGE.reject(context);
            }
            IsoCalendarMonth result = months.getByMonthNumber(Math.min(month, months.size()));
            return result == null ? TemporalError.DATE_ERROR.reject(context) : result;
        }
        IsoMonth code = IsoMonth.parseByMonthCode(monthCode);
        if (code == null || !calendarId.hasMonthCode(code)) {
            return TemporalError.MONTH_CODE_NOT_IN_CALENDAR.reject(context);
        }
        IsoCalendarMonth result = reject
                ? months.getByMonthCode(monthCode)
                : constrain(calendarId, calendarYear, monthCode);
        if (result == null) {
            return TemporalError.MONTH_CODE_NOT_IN_YEAR.reject(context);
        }
        return month != null && month != result.monthNumber()
                ? TemporalError.INCONSISTENT_MONTH.reject(context)
                : result;
    }
}
