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

import java.util.Arrays;

/**
 * The years of the Persian calendar. As in ICU4X ({@code persian.rs} of its {@code calendrical_calculations}), eight
 * years in every 33 are leap years. In the years from 1178 to 3000, that differs in some places from the equinox at
 * 52.5 degrees east, which a table corrects.
 */
final class PersianYear {
    private static final long CYCLE_DAYS = 12_053L;
    private static final long CYCLE_YEARS = 33L;
    /** The first day of the year 1, in days since the epoch. */
    private static final long FIRST_DAY = -492_268L;
    /** Leap years of the cycles that are not. The years that follow them are leap years instead. */
    private static final int[] SHORT_YEARS = {1502, 1601, 1634, 1667, 1700, 1733, 1766, 1799, 1832, 1865, 1898, 1931,
            1964, 1997, 2030, 2059, 2063, 2096, 2129, 2158, 2162, 2191, 2195, 2224, 2228, 2257, 2261, 2290, 2294, 2323,
            2327, 2356, 2360, 2389, 2393, 2422, 2426, 2455, 2459, 2488, 2492, 2521, 2525, 2554, 2558, 2587, 2591, 2620,
            2624, 2653, 2657, 2686, 2690, 2719, 2723, 2748, 2752, 2756, 2781, 2785, 2789, 2818, 2822, 2847, 2851, 2855,
            2880, 2884, 2888, 2913, 2917, 2921, 2946, 2950, 2954, 2979, 2983, 2987};

    private PersianYear() {
    }

    static IsoCalendarDate fromEpochDay(long epochDay) {
        int year = (int) Math.floorDiv((epochDay - FIRST_DAY) * CYCLE_YEARS, CYCLE_DAYS) + 1;
        // The estimate assumes leap years that are spread evenly.
        while (epochDay < start(year)) {
            year--;
        }
        while (epochDay >= start(year + 1)) {
            year++;
        }
        return TemporalMonths.get(TemporalCalendarId.PERSIAN, year).dateAtDayOffset(year, epochDay - start(year));
    }

    static boolean isLeapYear(int year) {
        return start(year + 1) - start(year) == 366;
    }

    /** The first day of a year, in days since the epoch. */
    static long start(int year) {
        long start = FIRST_DAY + 365L * (year - 1L) + Math.floorDiv(8L * year + 21, CYCLE_YEARS);
        return Arrays.binarySearch(SHORT_YEARS, year - 1) >= 0 ? start - 1 : start;
    }
}
