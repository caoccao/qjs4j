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
import com.caoccao.qjs4j.core.temporal.IsoDate;
import com.caoccao.qjs4j.core.temporal.TemporalError;
import com.caoccao.qjs4j.core.temporal.TemporalOverflow;

/**
 * Fields of a date in some calendar, each of them null when it is not there. The checks and their order are those of
 * V8, which has its own for the ISO calendar and leaves the other ones to ICU4X.
 *
 * @param day
 *            the day of the month
 * @param month
 *            the month's position in the year
 * @param monthCode
 *            the month's code
 * @param year
 *            the year
 * @param era
 *            the era
 * @param eraYear
 *            the year in the era
 */
public record TemporalPartialDate(Integer day, Integer month, IsoMonth monthCode, Integer year, String era,
        Integer eraYear) {
    /** More years than Temporal has, but few enough for calculations with 32 bits. */
    private static final int ISO_YEAR_LIMIT = 300_000;
    /** The years for which ICU4X looks at the other fields at all. */
    private static final int YEAR_LIMIT = 1_040_000;

    /** The month's code as a string, or null without one. */
    public String code() {
        return monthCode == null ? null : monthCode.monthCode();
    }

    /** Whether there is a year, an era or both. */
    private boolean hasYear() {
        return year != null || era != null && eraYear != null;
    }

    private boolean isEmpty() {
        return day == null && month == null && monthCode == null && year == null && era == null && eraYear == null;
    }

    /** The month in the ISO calendar, or 0 after an error. */
    private int isoMonth(JSContext context, String overflow) {
        int resolved;
        if (monthCode == null) {
            resolved = month;
        } else {
            if (!TemporalCalendarId.ISO8601.hasMonthCode(monthCode)) {
                TemporalError.MONTH_CODE_NOT_IN_ISO.raise(context);
                return 0;
            }
            resolved = monthCode.month();
            if (month != null && month != resolved) {
                TemporalError.MONTH_CODE_MISMATCH.raise(context);
                return 0;
            }
        }
        if (resolved > 12 && TemporalOverflow.REJECT.matches(overflow)) {
            TemporalError.INVALID_MONTH.raise(context);
            return 0;
        }
        return Math.min(resolved, 12);
    }

    /** The fields of a date in the ISO calendar, which do not have to be in the range of Temporal, or null. */
    private IsoDate resolveIso(JSContext context, String overflow, boolean monthDay, boolean yearMonth) {
        if (!(monthDay && year != null) && (year != null && (year < -ISO_YEAR_LIMIT || year >= ISO_YEAR_LIMIT))) {
            return TemporalError.DATE_OUT_OF_RANGE.reject(context);
        }
        if (year == null && !monthDay) {
            return TemporalError.YEAR_REQUIRED.reject(context);
        }
        if (day == null && !yearMonth) {
            return TemporalError.DAY_REQUIRED.reject(context);
        }
        if (month == null && monthCode == null) {
            return TemporalError.MONTH_REQUIRED.reject(context);
        }
        int isoYear = year == null ? IsoDate.REFERENCE_ISO_YEAR : year;
        int isoMonth = isoMonth(context, overflow);
        if (isoMonth == 0) {
            return null;
        }
        int lastDay = IsoDate.daysInMonth(isoYear, isoMonth);
        int isoDay = yearMonth ? 1 : day;
        if (isoDay > lastDay && TemporalOverflow.REJECT.matches(overflow)) {
            return TemporalError.INVALID_DAY.reject(context);
        }
        return new IsoDate(isoYear, isoMonth, Math.min(isoDay, lastDay));
    }

    /** The year in a calendar other than ISO 8601, or null after an error. */
    public Integer resolveYear(JSContext context, TemporalCalendarId calendar) {
        if (month == null && monthCode == null || (era == null) != (eraYear == null) || !hasYear()) {
            return TemporalError.FIELDS_INSUFFICIENT.reject(context);
        }
        int given = era == null ? year : eraYear;
        if (given < -YEAR_LIMIT || given > YEAR_LIMIT) {
            return TemporalError.DATE_ERROR.reject(context);
        }
        if (era == null) {
            return year;
        }
        TemporalEra calendarEra = calendar.toTemporalEra(era);
        if (calendarEra == null) {
            return TemporalError.UNKNOWN_ERA.reject(context);
        }
        int resolved = calendar.getEraYearFromEra(calendarEra, eraYear);
        return year != null && year != resolved ? TemporalError.INCONSISTENT_YEAR.reject(context) : resolved;
    }

    /**
     * The date that the fields say.
     *
     * @param context
     *            the context
     * @param calendar
     *            the calendar
     * @param overflow
     *            whether a day or month that the year does not have is an error
     * @return the date, or null after an error
     */
    public IsoDate toDate(JSContext context, TemporalCalendarId calendar, String overflow) {
        IsoDate date;
        if (calendar == TemporalCalendarId.ISO8601) {
            date = resolveIso(context, overflow, false, false);
        } else {
            if (day == null) {
                return TemporalError.FIELDS_INSUFFICIENT.reject(context);
            }
            Integer resolvedYear = resolveYear(context, calendar);
            date = resolvedYear == null
                    ? null
                    : IsoDate.calendarDateToIsoDate(context, calendar, resolvedYear, month, code(), day, overflow);
        }
        return date == null || date.isWithinSupportedRange() ? date : TemporalError.DATE_OUT_OF_RANGE.reject(context);
    }

    /**
     * The date in the reference year that stands for a month and a day.
     *
     * @param context
     *            the context
     * @param calendar
     *            the calendar
     * @param overflow
     *            whether a day or month that the year does not have is an error
     * @return the date, or null after an error
     */
    public IsoDate toMonthDay(JSContext context, TemporalCalendarId calendar, String overflow) {
        if (calendar == TemporalCalendarId.ISO8601) {
            IsoDate date = resolveIso(context, overflow, true, false);
            return date == null ? null : new IsoDate(IsoDate.REFERENCE_ISO_YEAR, date.month(), date.day());
        }
        if (day == null) {
            return (hasYear() ? TemporalError.FIELDS_INSUFFICIENT : TemporalError.MONTH_DAY_WITHOUT_DAY)
                    .reject(context);
        }
        String code = code();
        int resolvedDay = day;
        if (hasYear()) {
            Integer resolvedYear = resolveYear(context, calendar);
            if (resolvedYear == null || !requireYearInRange(context, calendar, resolvedYear)) {
                return null;
            }
            IsoCalendarMonth slot = IsoCalendarMonth.resolve(context, calendar, resolvedYear, month, code, overflow);
            resolvedDay = slot == null ? 0 : IsoDate.regulateDay(context, day, slot.daysInMonth(), overflow);
            if (context.hasPendingException()) {
                return null;
            }
            code = slot.monthCode();
        } else if (era != null || eraYear != null || month != null || monthCode == null) {
            return TemporalError.FIELDS_INSUFFICIENT.reject(context);
        } else if (!calendar.hasMonthCode(monthCode)) {
            return TemporalError.MONTH_CODE_NOT_IN_CALENDAR.reject(context);
        }
        return IsoDate.resolveReferenceIsoDateForMonthDay(context, calendar, code, resolvedDay, overflow);
    }

    /** Whether at least the first or the last day of a year is a date of Temporal. */
    private static boolean requireYearInRange(JSContext context, TemporalCalendarId calendar, int year) {
        TemporalMonths months = TemporalMonths.get(calendar, year);
        IsoCalendarMonth last = months.getByMonthNumber(months.size());
        IsoDate start = TemporalCalendarConversion.toIso(calendar, year, months.getByMonthNumber(1), 1);
        IsoDate end = TemporalCalendarConversion.toIso(calendar, year, last, last.daysInMonth());
        if (start.isWithinSupportedRange() || end.isWithinSupportedRange()) {
            return true;
        }
        (start.isBeyondCalendars() || end.isBeyondCalendars()
                ? TemporalError.DATE_ERROR
                : TemporalError.DATE_OUT_OF_RANGE).raise(context);
        return false;
    }

    /**
     * The first day of the month that the fields say.
     *
     * @param context
     *            the context
     * @param overflow
     *            whether a month that the year does not have is an error
     * @return the date in the ISO calendar, or null after an error
     */
    public IsoDate toIsoYearMonth(JSContext context, String overflow) {
        IsoDate date = resolveIso(context, overflow, false, true);
        return date == null || IsoDate.isValidYearMonth(date.year(), date.month())
                ? date
                : TemporalError.YEAR_MONTH_OUT_OF_RANGE.reject(context);
    }

    /**
     * Take the fields that are not there from a date (CalendarMergeFields). A year is replaced together with its era,
     * and in the Japanese calendar a new month or day can be in another era.
     *
     * @param original
     *            the date
     * @param calendar
     *            the calendar
     * @param withDay
     *            whether the fields have a day
     * @return the fields
     */
    public TemporalPartialDate orElse(IsoDate original, TemporalCalendarId calendar, boolean withDay) {
        IsoCalendarDate fields = original.toIsoCalendarDate(calendar);
        boolean keepMonth = month == null && monthCode == null;
        boolean keepYear = year == null && (!calendar.hasEra() || era == null && eraYear == null);
        boolean keepEra = keepYear && calendar.hasEra()
                && (calendar != TemporalCalendarId.JAPANESE || keepMonth && (day == null || !withDay));
        TemporalEraYear originalEra = keepEra ? TemporalEraYear.fromDate(original, calendar, fields.year()) : null;
        return new TemporalPartialDate(day == null && withDay ? Integer.valueOf(fields.day()) : day, month,
                keepMonth ? IsoMonth.parseByMonthCode(fields.monthCode()) : monthCode,
                keepYear ? Integer.valueOf(fields.year()) : year,
                originalEra == null ? era : originalEra.era().identifier(),
                originalEra == null ? eraYear : originalEra.eraYear());
    }

    /**
     * Replace fields of a date.
     *
     * @param context
     *            the context
     * @param original
     *            the date
     * @param calendar
     *            the calendar
     * @param overflow
     *            whether a day or month that the year does not have is an error
     * @return the date with the fields that are there, or null after an error
     */
    public IsoDate replaceIn(JSContext context, IsoDate original, TemporalCalendarId calendar, String overflow) {
        return isEmpty() ? original : orElse(original, calendar, true).toDate(context, calendar, overflow);
    }

    /** Whether the fields have what the ones of a date need, which is a type error of its own for a plain date. */
    public boolean isDate() {
        return hasYear() && (month != null || monthCode != null) && day != null;
    }
}
