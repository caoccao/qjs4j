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
import com.caoccao.qjs4j.core.temporal.TemporalUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Calendar month slot container and cache.
 * <p>
 * The name follows the existing user request.
 */
public final class TemporalMonths extends ArrayList<IsoCalendarMonth> {
    private static final ConcurrentHashMap<Long, TemporalMonths> CACHE = new ConcurrentHashMap<>();
    private static final Queue<Long> CACHE_EVICTION_QUEUE = new ConcurrentLinkedQueue<>();
    private static final int CACHE_SIZE = 2_048;
    private final Map<String, IsoCalendarMonth> monthSlotsByCode;

    private TemporalMonths() {
        super();
        monthSlotsByCode = new HashMap<>();
    }

    private void addMonth(int regularMonth, boolean leap, int days) {
        String code = IsoMonth.toMonthCode(regularMonth);
        addMonthSlot(new IsoCalendarMonth(size() + 1, leap, leap ? code + "L" : code, days));
    }

    private void addMonthSlot(IsoCalendarMonth monthSlot) {
        add(monthSlot);
        monthSlotsByCode.put(monthSlot.monthCode(), monthSlot);
    }

    private void addRegularMonths(int count, int days) {
        for (int i = 0; i < count; i++) {
            addMonth(size() + 1, false, days);
        }
    }

    IsoCalendarDate dateAtDayOffset(int year, long dayOffset) {
        for (int index = 0; index < size(); index++) {
            IsoCalendarMonth month = get(index);
            if (dayOffset < month.daysInMonth()) {
                return new IsoCalendarDate(year, month.monthNumber(), month.monthCode(), (int) dayOffset + 1);
            }
            dayOffset -= month.daysInMonth();
        }
        IsoCalendarMonth last = get(size() - 1);
        return new IsoCalendarDate(year, last.monthNumber(), last.monthCode(), last.daysInMonth());
    }

    int daysBeforeMonth(int monthNumber) {
        int days = 0;
        for (int index = 0; index < monthNumber - 1; index++) {
            days += get(index).daysInMonth();
        }
        return days;
    }

    int daysInYear() {
        return daysBeforeMonth(size() + 1);
    }

    public IsoCalendarMonth getByMonthCode(String monthCode) {
        return monthSlotsByCode.get(monthCode);
    }

    public IsoCalendarMonth getByMonthNumber(int monthNumber) {
        if (monthNumber < 1 || monthNumber > size()) {
            return null;
        }
        return get(monthNumber - 1);
    }

    /**
     * The months between the start of a certain year of the calendar and the start of another year.
     *
     * @param calendar
     *            the calendar
     * @param year
     *            the other year
     * @return the number of months, which is only good for comparisons with the one of another year
     */
    static long countBeforeYear(TemporalCalendarId calendar, int year) {
        return switch (calendar) {
            case CHINESE, DANGI -> TemporalLunisolarCalendar.monthsBeforeYear(calendar, year);
            case HEBREW -> Math.floorDiv(235L * year - 234L, 19L);
            default -> (long) year * get(calendar, year).size();
        };
    }

    private static TemporalMonths create(TemporalCalendarId calendar, int year) {
        return switch (calendar) {
            case HEBREW -> createHebrew(year);
            case CHINESE, DANGI -> createLunisolar(calendar, year);
            case COPTIC, ETHIOPIC -> createAlexandrian(year);
            case ETHIOAA -> createAlexandrian(year - 5500);
            case INDIAN -> createIndian(year);
            case PERSIAN -> createPersian(year);
            case ISLAMIC_CIVIL, ISLAMIC_TBLA, ISLAMIC_UMALQURA -> createIslamic(calendar, year);
            case BUDDHIST -> createGregorianLike(year - 543);
            case ROC -> createGregorianLike(year + 1911);
            default -> createGregorianLike(year);
        };
    }

    private static TemporalMonths createAlexandrian(int year) {
        TemporalMonths months = new TemporalMonths();
        months.addRegularMonths(12, 30);
        months.addMonth(13, false, TemporalUtils.alexandrianLeapYear(year) ? 6 : 5);
        return months;
    }

    private static TemporalMonths createGregorianLike(int year) {
        TemporalMonths months = new TemporalMonths();
        for (int month = 1; month <= 12; month++) {
            months.addMonth(month, false, IsoDate.daysInMonth(year, month));
        }
        return months;
    }

    private static TemporalMonths createHebrew(int year) {
        long yearLength = TemporalUtils.isHebrewYearLength(year);
        TemporalMonths months = new TemporalMonths();
        months.addMonth(1, false, 30);
        months.addMonth(2, false, yearLength % 10 == 5 ? 30 : 29);
        months.addMonth(3, false, yearLength % 10 == 3 ? 29 : 30);
        months.addMonth(4, false, 29);
        months.addMonth(5, false, 30);
        if (TemporalUtils.isHebrewLeapYear(year)) {
            months.addMonth(5, true, 30);
        }
        for (int month = 6; month <= 12; month++) {
            months.addMonth(month, false, month % 2 == 0 ? 29 : 30);
        }
        return months;
    }

    private static TemporalMonths createIndian(int year) {
        TemporalMonths months = new TemporalMonths();
        months.addMonth(1, false, TemporalUtils.isLeapYear(year + 78) ? 31 : 30);
        months.addRegularMonths(5, 31);
        months.addRegularMonths(6, 30);
        return months;
    }

    private static TemporalMonths createIslamic(TemporalCalendarId calendar, int year) {
        TemporalMonths months = new TemporalMonths();
        for (int month = 1; month <= 12; month++) {
            int days = calendar == TemporalCalendarId.ISLAMIC_UMALQURA
                    ? TemporalCalendarId.umalquraDaysInMonth(year, month)
                    : TemporalUtils.islamicDaysInMonth(year, month);
            months.addMonth(month, false, days);
        }
        return months;
    }

    private static TemporalMonths createLunisolar(TemporalCalendarId calendar, int year) {
        TemporalMonths months = new TemporalMonths();
        int lengths = LunisolarYear.months(calendar, year);
        for (int month = 1; month <= 12; month++) {
            months.addMonth(month, false, (lengths & 0x10000 >> month) != 0 ? 30 : 29);
            if (month == (lengths & 0xF)) {
                months.addMonth(month, true, (lengths & 0x10000) != 0 ? 30 : 29);
            }
        }
        return months;
    }

    private static TemporalMonths createPersian(int year) {
        TemporalMonths months = new TemporalMonths();
        months.addRegularMonths(6, 31);
        months.addRegularMonths(5, 30);
        months.addMonth(12, false, PersianYear.isLeapYear(year) ? 30 : 29);
        return months;
    }

    public static TemporalMonths get(TemporalCalendarId calendarId, int calendarYear) {
        long cacheKey = TemporalUtils.getCalendarYearCacheKey(calendarId, calendarYear);
        TemporalMonths cachedMonths = CACHE.get(cacheKey);
        if (cachedMonths != null) {
            return cachedMonths;
        }
        TemporalMonths createdMonths = create(calendarId, calendarYear);
        TemporalUtils.putBoundedMapEntry(CACHE, CACHE_EVICTION_QUEUE, cacheKey, createdMonths, CACHE_SIZE);
        TemporalMonths resolvedMonths = CACHE.get(cacheKey);
        if (resolvedMonths != null) {
            return resolvedMonths;
        }
        return createdMonths;
    }
}
