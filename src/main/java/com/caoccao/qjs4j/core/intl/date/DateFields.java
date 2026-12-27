/*
 * Copyright (c) 2026-2027. caoccao.com Sam Cao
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

package com.caoccao.qjs4j.core.intl.date;

import com.caoccao.qjs4j.core.temporal.IsoDate;
import com.caoccao.qjs4j.core.temporal.calendar.IsoCalendarDate;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalCalendarId;

import java.time.ZonedDateTime;

/**
 * The fields of a date in a calendar, with the numbers that the names in the data of CLDR have.
 *
 * @param calendar
 *            the calendar
 * @param dateTime
 *            the date in the calendar of ISO 8601, and the time
 * @param era
 *            the number of the era, or of the cycle of 60 years in a lunisolar calendar
 * @param year
 *            the year of the era or the cycle
 * @param month
 *            the number of the month, from 0. In the Hebrew calendar the 6th month only exists in leap years.
 * @param leapMonth
 *            whether the month is a repeated one of a lunisolar calendar
 * @param day
 *            the day of the month
 * @param relatedYear
 *            the year of ISO 8601 that most of the year is in
 */
record DateFields(TemporalCalendarId calendar, ZonedDateTime dateTime, int era, int year, int month, boolean leapMonth,
        int day, int relatedYear) {
    private static final int CYCLE = 60;
    /** The first year of the first cycle of years. */
    private static final int FIRST_CYCLE = -2636;
    /** The first days of the Japanese eras, with their numbers as the first element. */
    private static final int[][] JAPANESE_ERAS = japaneseEras();

    private static int[][] japaneseEras() {
        String[] eras = DateFormatData.JAPANESE_ERAS.split(" ");
        int[][] starts = new int[eras.length][4];
        for (int index = 0; index < eras.length; index++) {
            String[] fields = eras[index].split(":");
            for (int field = 0; field < 4; field++) {
                starts[index][field] = Integer.parseInt(fields[field]);
            }
        }
        return starts;
    }

    boolean isHebrewLeapYear() {
        return Math.floorMod(year * 12L + 17, 19L) >= 12;
    }

    static DateFields of(ZonedDateTime dateTime, TemporalCalendarId calendar) {
        if (calendar == TemporalCalendarId.GREGORY) {
            int year = dateTime.getYear();
            return new DateFields(calendar, dateTime, year > 0 ? 1 : 0, year > 0 ? year : 1 - year,
                    dateTime.getMonthValue() - 1, false, dateTime.getDayOfMonth(), year);
        }
        IsoDate date = new IsoDate(dateTime.getYear(), dateTime.getMonthValue(), dateTime.getDayOfMonth());
        IsoCalendarDate fields = date.toIsoCalendarDate(calendar);
        int year = fields.year();
        int era = 0;
        int relatedYear = year;
        String monthCode = fields.monthCode();
        int month = Integer.parseInt(monthCode.substring(1, 3)) - 1;
        boolean leapMonth = monthCode.length() > 3;
        switch (calendar) {
            case COPTIC -> era = 1;
            case ISO8601, ROC -> {
                era = year > 0 ? 1 : 0;
                year = year > 0 ? year : 1 - year;
            }
            case ETHIOPIC -> {
                era = year > 0 ? 1 : 0;
                year = year > 0 ? year : year + 5500;
            }
            case ISLAMIC_CIVIL, ISLAMIC_TBLA, ISLAMIC_UMALQURA -> {
                era = year > 0 ? 0 : 1;
                year = year > 0 ? year : 1 - year;
            }
            case HEBREW -> {
                month += leapMonth || month > 4 ? 1 : 0;
                leapMonth = false;
            }
            case JAPANESE -> {
                int[] start = JAPANESE_ERAS[0];
                for (int[] candidate : JAPANESE_ERAS) {
                    if (new IsoDate(candidate[1], candidate[2], candidate[3]).compareTo(date) > 0) {
                        break;
                    }
                    start = candidate;
                }
                era = start[0];
                year = year - start[1] + 1;
            }
            case CHINESE, DANGI -> {
                // The years are counted in cycles of 60 years.
                era = Math.floorDiv(year - FIRST_CYCLE, CYCLE) + 1;
                year = Math.floorMod(year - FIRST_CYCLE, CYCLE) + 1;
            }
            default -> {
            }
        }
        return new DateFields(calendar, dateTime, era, year, month, leapMonth, fields.day(), relatedYear);
    }
}
