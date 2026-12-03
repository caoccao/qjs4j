/*
 * Copyright (c) 2025-2026. caoccao.com Sam Cao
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

package com.caoccao.qjs4j.core.temporal;

import com.caoccao.qjs4j.core.temporal.iso.IsoDate;

import java.math.BigInteger;
import java.util.Set;

/**
 * Constants of the Temporal implementation: nanosecond conversion factors, the instant range, and calendar epoch
 * offsets. The supported date range is on {@link IsoDate}.
 */
public final class TemporalConstants {

    public static final BigInteger BI_DAY_NANOSECONDS = BigInteger.valueOf(86_400_000_000_000L);
    public static final BigInteger BI_HOUR_NANOSECONDS = BigInteger.valueOf(3_600_000_000_000L);
    public static final BigInteger BI_MICROSECOND_NANOSECONDS = BigInteger.valueOf(1_000L);
    public static final BigInteger BI_MILLISECOND_NANOSECONDS = BigInteger.valueOf(1_000_000L);
    public static final BigInteger BI_MINUTE_NANOSECONDS = BigInteger.valueOf(60_000_000_000L);
    public static final BigInteger BI_SECOND_NANOSECONDS = BigInteger.valueOf(1_000_000_000L);
    public static final BigInteger BI_WEEK_NANOSECONDS;

    public static final long CALENDAR_UNIT_MAX = 4_294_967_295L;
    public static final long COPTIC_EPOCH_DAY_OFFSET = -615_558L;
    public static final long DAY_NANOSECONDS = 86_400_000_000_000L;
    public static final long ETHIOPIC_EPOCH_DAY_OFFSET = -716_367L;
    public static final long HEBREW_EPOCH_DAY_OFFSET = -2_092_591L;
    public static final long HOUR_NANOSECONDS = 3_600_000_000_000L;

    public static final long ISLAMIC_CIVIL_EPOCH_DAY_OFFSET = -492_148L;
    public static final long ISLAMIC_TBLA_EPOCH_DAY_OFFSET = -492_149L;
    /**
     * The largest absolute time a duration may hold: 2^53 seconds minus one nanosecond.
     */
    public static final BigInteger MAX_ABSOLUTE_TIME_NANOSECONDS;
    /** The latest instant, 10^8 days after the epoch, in nanoseconds: 8.64 * 10^21. */
    public static final BigInteger MAX_INSTANT_NANOSECONDS;
    /**
     * The largest {@code roundingIncrement}, 10^9 (Temporal's maximum, which equals one second in nanoseconds).
     */
    public static final long MAX_ROUNDING_INCREMENT = 1_000_000_000L;

    public static final long MICROSECOND_NANOSECONDS = 1_000L;
    public static final long MILLISECOND_NANOSECONDS = 1_000_000L;

    /** The earliest instant, 10^8 days before the epoch, in nanoseconds. */
    public static final BigInteger MIN_INSTANT_NANOSECONDS;

    public static final long MINUTE_NANOSECONDS = 60_000_000_000L;
    public static final long SECOND_NANOSECONDS = 1_000_000_000L;

    public static final Set<Integer> UMALQURA_KNOWN_LEAP_YEARS_1390_TO_1469 = Set.of(1390, 1392, 1397, 1399, 1403, 1405,
            1406, 1411, 1412, 1414, 1418, 1420, 1425, 1426, 1428, 1433, 1435, 1439, 1441, 1443, 1447, 1448, 1451, 1454,
            1455, 1457, 1462, 1463, 1467, 1469);

    static {
        // Initialized here rather than at their declarations, so that sorting the declarations cannot put one before
        // a field it reads.
        BI_WEEK_NANOSECONDS = BI_DAY_NANOSECONDS.multiply(BigInteger.valueOf(7L));
        MAX_ABSOLUTE_TIME_NANOSECONDS = BigInteger.valueOf(9_007_199_254_740_992L).multiply(BI_SECOND_NANOSECONDS)
                .subtract(BigInteger.ONE);
        MAX_INSTANT_NANOSECONDS = BigInteger.valueOf(100_000_000L).multiply(BI_DAY_NANOSECONDS);
        MIN_INSTANT_NANOSECONDS = MAX_INSTANT_NANOSECONDS.negate();
    }

    private TemporalConstants() {
    }

}
