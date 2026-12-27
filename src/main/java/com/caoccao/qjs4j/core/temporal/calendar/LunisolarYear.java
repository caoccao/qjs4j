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
 * A year of the Chinese or the Korean calendar. As in ICU4X, there are tables of what was or will be observed for the
 * years around the present. In all others, the solar terms and the new moons are the mean ones, counted from those
 * around the year 2000.
 *
 * @param start
 *            the first day, in days since the epoch
 * @param months
 *            the lengths of the months in the format of the tables: the number of the leap month in the lowest four
 *            bits, then a bit for each of the months from 12 to 1, and one for the leap month, set when it has 30 days
 */
record LunisolarYear(long start, int months) {
    /** Beijing had its own local time until 1929: 1397/180 hours before Greenwich. */
    private static final long BEIJING_OFFSET = 27_940_000L;
    /** The months of the Chinese years from {@link #FIRST_YEAR} on. */
    private static final int[] CHINESE_YEARS = {0x04bd8, 0x04ae0, 0x0a570, 0x054d5, 0x0d260, 0x0d950, 0x16554, 0x056a0,
            0x09ad0, 0x055d2, 0x04ae0, 0x0a5b6, 0x0a4d0, 0x0d250, 0x1d255, 0x0b540, 0x0d6a0, 0x0ada2, 0x095b0, 0x14977,
            0x04970, 0x0a4b0, 0x0b4b5, 0x06a50, 0x06d40, 0x1ab54, 0x02b60, 0x09570, 0x052f2, 0x04970, 0x06566, 0x0d4a0,
            0x0ea50, 0x16a95, 0x05ad0, 0x02b60, 0x186e3, 0x092e0, 0x1c8d7, 0x0c950, 0x0d4a0, 0x1d8a6, 0x0b550, 0x056a0,
            0x1a5b4, 0x025d0, 0x092d0, 0x0d2b2, 0x0a950, 0x0b557, 0x06ca0, 0x0b550, 0x15355, 0x04da0, 0x0a5b0, 0x14573,
            0x052b0, 0x0a9a8, 0x0e950, 0x06aa0, 0x0aea6, 0x0ab50, 0x04b60, 0x0aae4, 0x0a570, 0x05260, 0x0f263, 0x0d950,
            0x05b57, 0x056a0, 0x096d0, 0x04dd5, 0x04ad0, 0x0a4d0, 0x0d4d4, 0x0d250, 0x0d558, 0x0b540, 0x0b6a0, 0x195a6,
            0x095b0, 0x049b0, 0x0a974, 0x0a4b0, 0x0b27a, 0x06a50, 0x06d40, 0x0af46, 0x0ab60, 0x09570, 0x04af5, 0x04970,
            0x064b0, 0x074a3, 0x0ea50, 0x06b58, 0x05ac0, 0x0ab60, 0x096d5, 0x092e0, 0x0c960, 0x0d954, 0x0d4a0, 0x0da50,
            0x07552, 0x056a0, 0x0abb7, 0x025d0, 0x092d0, 0x0cab5, 0x0a950, 0x0b4a0, 0x0baa4, 0x0ad50, 0x055d9, 0x04ba0,
            0x0a5b0, 0x15176, 0x052b0, 0x0a930, 0x07954, 0x06aa0, 0x0ad50, 0x05b52, 0x04b60, 0x0a6e6, 0x0a4e0, 0x0d260,
            0x0ea65, 0x0d530, 0x05aa0, 0x076a3, 0x096d0, 0x04afb, 0x04ad0, 0x0a4d0, 0x1d0b6, 0x0d250, 0x0d520, 0x0dd45,
            0x0b5a0, 0x056d0, 0x055b2, 0x049b0, 0x0a577, 0x0a4b0, 0x0aa50, 0x1b255, 0x06d20, 0x0ada0, 0x14b63, 0x09370,
            0x049f8, 0x04970, 0x064b0, 0x168a6, 0x0ea50, 0x06aa0, 0x1a6c4, 0x0aae0, 0x092e0, 0x0d2e3, 0x0c960, 0x0d557,
            0x0d4a0, 0x0da50, 0x05d55, 0x056a0, 0x0a6d0, 0x055d4, 0x052d0, 0x0a9b8, 0x0a950, 0x0b4a0, 0x0b6a6, 0x0ad50,
            0x055a0, 0x0aba4, 0x0a5b0, 0x052b0, 0x0b273, 0x06930, 0x07337, 0x06aa0, 0x0ad50, 0x14b55, 0x04b60, 0x0a570,
            0x054e4, 0x0d160, 0x0e968, 0x0d520, 0x0daa0, 0x16aa6, 0x056d0, 0x04ae0, 0x0a9d4, 0x0a2d0, 0x0d150, 0x0f252,
            0x0d520, 0x0db27, 0x0b5a0};
    private static final long DAY = 86_400_000L;
    /** The mean length of a month. */
    static final double DAYS_PER_MONTH = 2_551_442_876D / 86_400_000D;
    /** The first year in the tables. */
    static final int FIRST_YEAR = 1900;
    private static final long HOUR = 3_600_000L;
    /** The months of the Korean years from {@link #FIRST_YEAR} on. */
    private static final int[] KOREAN_YEARS = {0x04bd8, 0x04ae0, 0x0a570, 0x054d5, 0x0d260, 0x0d950, 0x16554, 0x056a0,
            0x09ad0, 0x055d2, 0x04ae0, 0x0a5b6, 0x0a4d0, 0x0d250, 0x0da95, 0x0b550, 0x056a0, 0x0ada2, 0x095d0, 0x04bb7,
            0x049b0, 0x0a4b0, 0x0b4b5, 0x06a90, 0x0ad40, 0x0bb54, 0x02b60, 0x095b0, 0x05372, 0x04970, 0x06566, 0x0e4a0,
            0x0ea50, 0x16a95, 0x05b50, 0x02b60, 0x18ae3, 0x092e0, 0x1c8d7, 0x0c950, 0x0d4a0, 0x1d8a6, 0x0b690, 0x056d0,
            0x125b4, 0x025d0, 0x092d0, 0x0d2b2, 0x0a950, 0x0d557, 0x0b4a0, 0x0b550, 0x15555, 0x04db0, 0x025b0, 0x18573,
            0x052b0, 0x0a9b8, 0x06950, 0x06aa0, 0x0aea6, 0x0ab50, 0x04b60, 0x0aae4, 0x0a570, 0x05270, 0x07263, 0x0d950,
            0x06b57, 0x056a0, 0x09ad0, 0x04dd5, 0x04ae0, 0x0a4e0, 0x0d4d4, 0x0d250, 0x0d598, 0x0b540, 0x0d6a0, 0x195a6,
            0x095b0, 0x049b0, 0x0a9b4, 0x0a4b0, 0x0b27a, 0x06a50, 0x06d40, 0x0b756, 0x02b60, 0x095b0, 0x04b75, 0x04970,
            0x064b0, 0x074a3, 0x0ea50, 0x06d98, 0x05ad0, 0x02b60, 0x096e5, 0x092e0, 0x0c960, 0x0e954, 0x0d4a0, 0x0da50,
            0x07552, 0x056c0, 0x0abb7, 0x025d0, 0x092d0, 0x0cab5, 0x0a950, 0x0b4a0, 0x1b4a3, 0x0b550, 0x055d9, 0x04ba0,
            0x0a5b0, 0x05575, 0x052b0, 0x0a950, 0x0b954, 0x06aa0, 0x0ad50, 0x06b52, 0x04b60, 0x0a6e6, 0x0a570, 0x05270,
            0x06a65, 0x0d930, 0x05aa0, 0x0b6a3, 0x096d0, 0x04afb, 0x04ae0, 0x0a4d0, 0x1d0d6, 0x0d250, 0x0d520, 0x0dd45,
            0x0b6a0, 0x096d0, 0x055b2, 0x049b0, 0x0a577, 0x0a4b0, 0x0b250, 0x1b255, 0x06d40, 0x0ada0, 0x18b63, 0x09570,
            0x14978, 0x04970, 0x064b0, 0x168a6, 0x0ea50, 0x06b20, 0x1aac4, 0x0ab60, 0x09370, 0x052e3, 0x0c960, 0x0d557,
            0x0d4a0, 0x0da50, 0x05d55, 0x056a0, 0x0aad0, 0x095d4, 0x092d0, 0x0c9b8, 0x0a950, 0x0b4a0, 0x0b6a6, 0x0ad50,
            0x055a0, 0x0aba4, 0x0a5b0, 0x052b0, 0x0b2b3, 0x0a930, 0x07557, 0x06aa0, 0x0ad50, 0x14b55, 0x04b60, 0x0a570,
            0x054f4, 0x05260, 0x0e968, 0x0d530, 0x05aa0, 0x1aaa6, 0x096d0, 0x04ae0, 0x0aad4, 0x0a4d0, 0x0d260, 0x0f253,
            0x0d520, 0x0db47, 0x0b5a0};
    /** The last year in the tables. */
    static final int LAST_YEAR = 2102;
    private static final long NEW_MOON = new IsoDate(2000, 1, 6).toEpochDay() * DAY + 18 * HOUR + 14 * 60_000L;
    private static final long SOLAR_TERM_LENGTH = 2_629_746_000L;
    private static final long SOLSTICE = new IsoDate(1999, 12, 22).toEpochDay() * DAY + 7 * HOUR + 44 * 60_000L;
    private static final long SYNODIC_MONTH_LENGTH = 2_551_442_876L;
    private static final long YEAR_LENGTH = 31_556_952_000L;

    /**
     * The months of a year in the format of {@link #months()}.
     *
     * @param calendar
     *            the calendar
     * @param year
     *            the year of the ISO calendar in which it begins
     * @return the lengths of the months
     */
    static int months(TemporalCalendarId calendar, int year) {
        return year < FIRST_YEAR || year > LAST_YEAR
                ? of(calendar, year).months
                : (calendar == TemporalCalendarId.DANGI ? KOREAN_YEARS : CHINESE_YEARS)[year - FIRST_YEAR];
    }

    /**
     * Calculate a year that is not in the tables.
     *
     * @param calendar
     *            the calendar
     * @param year
     *            the year of the ISO calendar in which it begins
     * @return the year
     */
    static LunisolarYear of(TemporalCalendarId calendar, int year) {
        long offset = year < FIRST_YEAR ? BEIJING_OFFSET : (calendar == TemporalCalendarId.DANGI ? 9 : 8) * HOUR;
        long solarTerm = lastBefore(new IsoDate(year, 1, 1).toEpochDay(), SOLSTICE + offset, YEAR_LENGTH);
        long newMoon = lastBefore(toDay(solarTerm) + 1, NEW_MOON + offset, SYNODIC_MONTH_LENGTH);
        // The solstice is in the eleventh month of the year before. A month in which no solar term begins is a leap
        // month, but only the first one after a solstice.
        int month = -2;
        boolean hadLeapMonth = false;
        long start = 0;
        int months = 0;
        while (true) {
            long nextNewMoon = newMoon + SYNODIC_MONTH_LENGTH;
            boolean leapMonth = !hadLeapMonth && toDay(nextNewMoon) <= toDay(solarTerm);
            if (!leapMonth) {
                if (month == 12) {
                    return new LunisolarYear(start, months);
                }
                if (month == 0) {
                    start = toDay(newMoon);
                }
            }
            if (leapMonth) {
                hadLeapMonth = true;
            } else {
                month++;
                solarTerm += SOLAR_TERM_LENGTH;
            }
            if (month > 0) {
                months |= (toDay(nextNewMoon) - toDay(newMoon) == 30 ? leapMonth ? 0x10000 : 0x10000 >> month : 0)
                        | (leapMonth ? month : 0);
            }
            newMoon = nextNewMoon;
        }
    }

    /** The last moment of a periodic event before a day begins. */
    private static long lastBefore(long epochDay, long base, long period) {
        return base + Math.floorDiv(epochDay * DAY - 1 - base, period) * period;
    }

    private static long toDay(long moment) {
        return Math.floorDiv(moment, DAY);
    }
}
