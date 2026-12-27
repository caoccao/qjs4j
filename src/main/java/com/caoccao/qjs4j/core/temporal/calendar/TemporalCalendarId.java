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

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.temporal.IsoDate;
import com.caoccao.qjs4j.core.temporal.TemporalConstants;
import com.caoccao.qjs4j.core.temporal.TemporalError;
import com.caoccao.qjs4j.core.temporal.TemporalUtils;
import com.caoccao.qjs4j.core.temporal.iso.IsoStringParser;
import com.caoccao.qjs4j.utils.Ascii;

import java.time.DateTimeException;
import java.time.chrono.HijrahChronology;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

public enum TemporalCalendarId {
    BUDDHIST("buddhist", true),
    CHINESE("chinese", false),
    COPTIC("coptic", true),
    DANGI("dangi", false),
    ETHIOAA("ethioaa", true),
    ETHIOPIC("ethiopic", true),
    GREGORY("gregory", true),
    HEBREW("hebrew", true),
    INDIAN("indian", true),
    ISLAMIC_CIVIL("islamic-civil", true),
    ISLAMIC_TBLA("islamic-tbla", true),
    ISLAMIC_UMALQURA("islamic-umalqura", true),
    ISO8601("iso8601", false),
    JAPANESE("japanese", true),
    PERSIAN("persian", true),
    ROC("roc", true);

    /** The eras of each calendar; see {@link #eraTable()}. */
    private static final Map<TemporalCalendarId, Map<String, TemporalEra>> ERAS = eraTable();
    private static final int MAX_REFERENCE_ISO_DATE_CACHE_SIZE = 4_096;
    private static final int MAX_REFERENCE_ISO_DATE_YEAR_CACHE_SIZE = 1_024;
    private static final int MAX_REFERENCE_ISO_YEAR = 2050;
    private static final int MIN_REFERENCE_ISO_YEAR = 1900;
    private static final ConcurrentHashMap<TemporalReferenceIsoDateLookupKey, IsoDate> REFERENCE_ISO_DATE_HIT_CACHE = new ConcurrentHashMap<>();
    private static final Queue<TemporalReferenceIsoDateLookupKey> REFERENCE_ISO_DATE_HIT_CACHE_EVICTION_QUEUE = new ConcurrentLinkedQueue<>();
    private static final Set<TemporalReferenceIsoDateLookupKey> REFERENCE_ISO_DATE_MISS_CACHE = ConcurrentHashMap
            .newKeySet();
    private static final Queue<TemporalReferenceIsoDateLookupKey> REFERENCE_ISO_DATE_MISS_CACHE_EVICTION_QUEUE = new ConcurrentLinkedQueue<>();
    private static final ConcurrentHashMap<Long, TemporalReferenceIsoDateYearIndex> REFERENCE_ISO_DATE_YEAR_CACHE = new ConcurrentHashMap<>();
    private static final Queue<Long> REFERENCE_ISO_DATE_YEAR_CACHE_EVICTION_QUEUE = new ConcurrentLinkedQueue<>();

    private final boolean era;
    private final String identifier;

    TemporalCalendarId(String identifier, boolean era) {
        this.era = era;
        this.identifier = identifier;
    }

    public IsoCalendarMonth findMonthSlotByCode(int calendarYear, String monthCode) {
        TemporalMonths monthSlots = TemporalMonths.get(this, calendarYear);
        return monthSlots.getByMonthCode(monthCode);
    }

    public IsoCalendarMonth findMonthSlotByNumber(int calendarYear, int monthNumber) {
        TemporalMonths monthSlots = TemporalMonths.get(this, calendarYear);
        return monthSlots.getByMonthNumber(monthNumber);
    }

    public IsoDate findReferenceIsoDateAtOrBelow(String monthCode, int maximumDayOfMonth) {
        if (maximumDayOfMonth < 1) {
            return null;
        }
        int constrainedMaximumDay = Math.min(maximumDayOfMonth, 31);
        for (int candidateDayOfMonth = constrainedMaximumDay; candidateDayOfMonth >= 1; candidateDayOfMonth--) {
            IsoDate candidateReferenceIsoDate = findReferenceIsoDateExact(monthCode, candidateDayOfMonth);
            if (candidateReferenceIsoDate != null) {
                return candidateReferenceIsoDate;
            }
        }
        return null;
    }

    public IsoDate findReferenceIsoDateExact(String monthCode, int dayOfMonth) {
        if (dayOfMonth < 1 || dayOfMonth > 31) {
            return null;
        }
        TemporalReferenceIsoDateLookupKey referenceIsoDateLookupKey = new TemporalReferenceIsoDateLookupKey(this,
                monthCode, dayOfMonth);
        IsoDate cachedReferenceIsoDate = REFERENCE_ISO_DATE_HIT_CACHE.get(referenceIsoDateLookupKey);
        if (cachedReferenceIsoDate != null) {
            return cachedReferenceIsoDate;
        }
        if (REFERENCE_ISO_DATE_MISS_CACHE.contains(referenceIsoDateLookupKey)) {
            return null;
        }

        IsoDate resolvedReferenceIsoDate = findReferenceIsoDateExactUncached(monthCode, dayOfMonth);
        if (resolvedReferenceIsoDate == null) {
            TemporalUtils.putBoundedSetEntry(REFERENCE_ISO_DATE_MISS_CACHE,
                    REFERENCE_ISO_DATE_MISS_CACHE_EVICTION_QUEUE, referenceIsoDateLookupKey,
                    MAX_REFERENCE_ISO_DATE_CACHE_SIZE);
            return null;
        } else {
            TemporalUtils.putBoundedMapEntry(REFERENCE_ISO_DATE_HIT_CACHE, REFERENCE_ISO_DATE_HIT_CACHE_EVICTION_QUEUE,
                    referenceIsoDateLookupKey, resolvedReferenceIsoDate, MAX_REFERENCE_ISO_DATE_CACHE_SIZE);
            return resolvedReferenceIsoDate;
        }
    }

    private IsoDate findReferenceIsoDateExactUncached(String monthCode, int dayOfMonth) {
        for (int isoYear = IsoDate.REFERENCE_ISO_YEAR; isoYear >= MIN_REFERENCE_ISO_YEAR; isoYear--) {
            IsoDate candidateReferenceIsoDate = findReferenceIsoDateForIsoYear(isoYear, monthCode, dayOfMonth);
            if (candidateReferenceIsoDate != null) {
                return candidateReferenceIsoDate;
            }
        }
        for (int isoYear = IsoDate.REFERENCE_ISO_YEAR + 1; isoYear <= MAX_REFERENCE_ISO_YEAR; isoYear++) {
            IsoDate candidateReferenceIsoDate = findReferenceIsoDateForIsoYear(isoYear, monthCode, dayOfMonth);
            if (candidateReferenceIsoDate != null) {
                return candidateReferenceIsoDate;
            }
        }
        return null;
    }

    private IsoDate findReferenceIsoDateForIsoYear(int isoYear, String monthCode, int dayOfMonth) {
        long calendarYearCacheKey = TemporalUtils.getCalendarYearCacheKey(this, isoYear);
        TemporalReferenceIsoDateYearIndex yearIndex = REFERENCE_ISO_DATE_YEAR_CACHE.get(calendarYearCacheKey);
        if (yearIndex == null) {
            TemporalReferenceIsoDateYearIndex createdYearIndex = TemporalReferenceIsoDateYearIndex.create(this,
                    isoYear);
            TemporalUtils.putBoundedMapEntry(REFERENCE_ISO_DATE_YEAR_CACHE,
                    REFERENCE_ISO_DATE_YEAR_CACHE_EVICTION_QUEUE, calendarYearCacheKey, createdYearIndex,
                    MAX_REFERENCE_ISO_DATE_YEAR_CACHE_SIZE);
            yearIndex = REFERENCE_ISO_DATE_YEAR_CACHE.get(calendarYearCacheKey);
            if (yearIndex == null) {
                yearIndex = createdYearIndex;
            }
        }
        return yearIndex.findExact(monthCode, dayOfMonth);
    }

    public int getEraYearFromEra(TemporalEra era, int eraYear) {
        switch (this) {
            case GREGORY -> {
                if (era == TemporalEra.BCE) {
                    return 1 - eraYear;
                } else {
                    return eraYear;
                }
            }
            case JAPANESE -> {
                return era.getEraYearByJapaneseEraYear(eraYear);
            }
            case ROC -> {
                if (era == TemporalEra.BROC) {
                    return 1 - eraYear;
                } else {
                    return eraYear;
                }
            }
            case ETHIOPIC -> {
                if (era == TemporalEra.AA) {
                    return eraYear - 5500;
                } else {
                    return eraYear;
                }
            }
            case ISLAMIC_CIVIL, ISLAMIC_TBLA, ISLAMIC_UMALQURA -> {
                if (era == TemporalEra.BH) {
                    return 1 - eraYear;
                } else {
                    return eraYear;
                }
            }
            default -> {
                return eraYear;
            }
        }
    }

    public boolean hasEra() {
        return era;
    }

    /** Whether some year of the calendar has a month with this code. */
    public boolean hasMonthCode(IsoMonth monthCode) {
        int month = monthCode.month();
        if (monthCode.leapMonth()) {
            return isChineseOrDangiCalendar() ? month >= 1 && month <= 12 : this == HEBREW && month == 5;
        }
        return month >= 1 && (month <= 12 || month == 13 && (this == COPTIC || this == ETHIOPIC || this == ETHIOAA));
    }

    public String identifier() {
        return identifier;
    }

    public boolean isCalendarLeapYear(int calendarYear) {
        return switch (this) {
            case ISO8601, GREGORY, JAPANESE -> TemporalUtils.isLeapYear(calendarYear);
            case BUDDHIST -> TemporalUtils.isLeapYear(calendarYear - 543);
            case ROC -> TemporalUtils.isLeapYear(calendarYear + 1911);
            case COPTIC, ETHIOPIC -> TemporalUtils.alexandrianLeapYear(calendarYear);
            case ETHIOAA -> TemporalUtils.alexandrianLeapYear(calendarYear - 5500);
            case HEBREW -> TemporalUtils.isHebrewLeapYear(calendarYear);
            case INDIAN -> TemporalUtils.isLeapYear(calendarYear + 78);
            case ISLAMIC_CIVIL, ISLAMIC_TBLA -> TemporalUtils.islamicDaysInMonth(calendarYear, 12) == 30;
            case ISLAMIC_UMALQURA -> TemporalConstants.UMALQURA_KNOWN_LEAP_YEARS_1390_TO_1469.contains(calendarYear)
                    || (calendarYear < 1390 || calendarYear > 1469) && umalquraDaysInMonth(calendarYear, 12) == 30;
            case PERSIAN -> IsoGregorianYear.isPersianLeapYear(calendarYear);
            case CHINESE, DANGI -> LunisolarYear.months(this, calendarYear) % 16 != 0;
        };
    }

    public boolean isChineseOrDangiCalendar() {
        return this == CHINESE || this == DANGI;
    }

    public String resolveFallbackMonthCodeForMissingLeapMonth(String leapMonthCode) {
        IsoMonth monthCodeData = IsoMonth.parseByMonthCode(leapMonthCode);
        if (monthCodeData == null || !monthCodeData.leapMonth()) {
            return null;
        }
        if (this == HEBREW && "M05L".equals(leapMonthCode)) {
            return "M06";
        }
        if (this == CHINESE || this == DANGI) {
            return IsoMonth.toMonthCode(monthCodeData.month());
        }
        return null;
    }

    public TemporalEra toTemporalEra(String eraIdentifier) {
        if (eraIdentifier == null) {
            return null;
        }
        Map<String, TemporalEra> eras = ERAS.get(this);
        return eras == null ? null : eras.get(eraIdentifier.toLowerCase(Locale.ROOT));
    }

    /**
     * The era names each calendar accepts, in lower case, and the era each denotes: a calendar not listed has no eras.
     *
     * @return the table
     */
    private static Map<TemporalCalendarId, Map<String, TemporalEra>> eraTable() {
        Map<String, TemporalEra> gregorian = Map.of("ce", TemporalEra.CE, "ad", TemporalEra.CE, "bce", TemporalEra.BCE,
                "bc", TemporalEra.BCE);
        Map<String, TemporalEra> japanese = new HashMap<>(gregorian);
        japanese.putAll(Map.of("meiji", TemporalEra.MEIJI, "taisho", TemporalEra.TAISHO, "showa", TemporalEra.SHOWA,
                "heisei", TemporalEra.HEISEI, "reiwa", TemporalEra.REIWA));
        Map<String, TemporalEra> islamic = Map.of("ah", TemporalEra.AH, "bh", TemporalEra.BH);
        Map<TemporalCalendarId, Map<String, TemporalEra>> table = new EnumMap<>(TemporalCalendarId.class);
        table.put(GREGORY, gregorian);
        table.put(JAPANESE, Map.copyOf(japanese));
        table.put(ROC, Map.of("roc", TemporalEra.ROC, "minguo", TemporalEra.ROC, "broc", TemporalEra.BROC, "before-roc",
                TemporalEra.BROC));
        table.put(BUDDHIST, Map.of("be", TemporalEra.BE));
        table.put(COPTIC, Map.of("am", TemporalEra.AM));
        table.put(HEBREW, Map.of("am", TemporalEra.AM));
        table.put(ETHIOAA, Map.of("aa", TemporalEra.AA));
        table.put(ETHIOPIC, Map.of("aa", TemporalEra.AA, "am", TemporalEra.AM));
        table.put(INDIAN, Map.of("shaka", TemporalEra.SHAKA, "saka", TemporalEra.SHAKA));
        table.put(ISLAMIC_CIVIL, islamic);
        table.put(ISLAMIC_TBLA, islamic);
        table.put(ISLAMIC_UMALQURA, islamic);
        table.put(PERSIAN, Map.of("ap", TemporalEra.AP));
        return table;
    }

    /**
     * The calendar that a method gets: the one of a Temporal object, an identifier, or a string that names one or none
     * (ToTemporalCalendarIdentifier).
     *
     * @param context
     *            the context
     * @param value
     *            the argument
     * @return the calendar, or null after an error
     */
    public static TemporalCalendarId fromArgument(JSContext context, JSValue value) {
        if (value instanceof JSObject object) {
            TemporalCalendarId calendar = ofTemporalObject(object);
            return calendar == null ? TemporalError.CALENDAR_ARGUMENT.reject(context) : calendar;
        }
        if (!(value instanceof JSString text)) {
            return TemporalError.CALENDAR_ARGUMENT.reject(context);
        }
        TemporalCalendarId calendar = fromIdentifier(text.value());
        if (calendar == null) {
            calendar = IsoStringParser.parseCalendar(text.value());
        }
        return calendar == null ? TemporalError.INVALID_CALENDAR.reject(context) : calendar;
    }

    /**
     * The calendar that a constructor gets, which can only be an identifier.
     *
     * @param context
     *            the context
     * @param value
     *            the argument
     * @return the calendar, ISO 8601 for undefined, or null after an error
     */
    public static TemporalCalendarId fromConstructorArgument(JSContext context, JSValue value) {
        if (JSTypeChecking.isUndefinedOrMissing(value)) {
            return ISO8601;
        }
        if (!(value instanceof JSString identifier)) {
            return TemporalError.CALENDAR_NOT_STRING.reject(context);
        }
        TemporalCalendarId calendar = fromIdentifier(identifier.value());
        return calendar == null
                ? context.rejectRangeError("Temporal error: Unknown calendar type " + identifier.value() + ".")
                : calendar;
    }

    public static TemporalCalendarId fromIdentifier(String calendarIdentifier) {
        if (calendarIdentifier == null) {
            return null;
        }
        return switch (Ascii.toLowerCase(calendarIdentifier)) {
            case "buddhist" -> BUDDHIST;
            case "chinese" -> CHINESE;
            case "coptic" -> COPTIC;
            case "dangi" -> DANGI;
            case "ethioaa", "ethiopic-amete-alem" -> ETHIOAA;
            case "ethiopic" -> ETHIOPIC;
            case "gregory" -> GREGORY;
            case "hebrew" -> HEBREW;
            case "indian" -> INDIAN;
            case "islamic-civil", "islamicc" -> ISLAMIC_CIVIL;
            case "islamic-tbla" -> ISLAMIC_TBLA;
            case "islamic-umalqura" -> ISLAMIC_UMALQURA;
            case "iso8601" -> ISO8601;
            case "japanese" -> JAPANESE;
            case "persian" -> PERSIAN;
            case "roc" -> ROC;
            default -> null;
        };
    }

    /**
     * The calendar of a Temporal object with a date.
     *
     * @param object
     *            the object
     * @return the calendar, or null for another object
     */
    public static TemporalCalendarId ofTemporalObject(JSObject object) {
        return object instanceof JSTemporalDateValue date ? date.getCalendarId() : null;
    }

    static int umalquraDaysInMonth(int islamicYear, int islamicMonth) {
        if (TemporalUtils.isUnsupportedUmalquraYear(islamicYear)) {
            return TemporalUtils.islamicDaysInMonth(islamicYear, islamicMonth);
        }
        try {
            return HijrahChronology.INSTANCE.date(islamicYear, islamicMonth, 1).lengthOfMonth();
        } catch (DateTimeException dateTimeException) {
            return TemporalUtils.islamicDaysInMonth(islamicYear, islamicMonth);
        }
    }

}
