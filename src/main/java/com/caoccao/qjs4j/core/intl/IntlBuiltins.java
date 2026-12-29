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

package com.caoccao.qjs4j.core.intl;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.intl.collation.Collation;

import java.time.ZoneId;
import java.util.*;

/**
 * Implementation of the Intl object, and what its constructors have in common.
 */
public abstract class IntlBuiltins {
    /**
     * Identifiers {@code java.time} knows that are not canonical IANA time zone names: links, deprecated short names
     * and the POSIX-style zones. Intl.supportedValuesOf leaves them out.
     */
    private static final Set<String> NON_CANONICAL_TIME_ZONES = Set.of("""
            Africa/Asmera Africa/Timbuktu America/Argentina/ComodRivadavia America/Atka America/Buenos_Aires
            America/Catamarca America/Coral_Harbour America/Cordoba America/Ensenada America/Fort_Wayne America/Godthab
            America/Indianapolis America/Jujuy America/Knox_IN America/Louisville America/Mendoza America/Montreal
            America/Nipigon America/Pangnirtung America/Porto_Acre America/Rainy_River America/Rosario
            America/Santa_Isabel America/Shiprock America/Thunder_Bay America/Virgin America/Yellowknife
            Antarctica/South_Pole Asia/Ashkhabad Asia/Calcutta Asia/Choibalsan Asia/Chongqing Asia/Chungking Asia/Dacca
            Asia/Harbin Asia/Istanbul Asia/Kashgar Asia/Katmandu Asia/Macao Asia/Rangoon Asia/Saigon Asia/Tel_Aviv
            Asia/Thimbu Asia/Ujung_Pandang Asia/Ulan_Bator Atlantic/Faeroe Atlantic/Jan_Mayen Australia/ACT
            Australia/Canberra Australia/Currie Australia/LHI Australia/NSW Australia/North Australia/Queensland
            Australia/South Australia/Tasmania Australia/Victoria Australia/West Australia/Yancowinna Brazil/Acre
            Brazil/DeNoronha Brazil/East Brazil/West CET CST6CDT Canada/Atlantic Canada/Central Canada/Eastern
            Canada/Mountain Canada/Newfoundland Canada/Pacific Canada/Saskatchewan Canada/Yukon Chile/Continental
            Chile/EasterIsland Cuba EET EST EST5EDT Egypt Eire Etc/GMT Etc/GMT+0 Etc/GMT-0 Etc/GMT0 Etc/Greenwich
            Etc/UCT Etc/UTC Etc/Universal Etc/Zulu Europe/Belfast Europe/Kiev Europe/Nicosia Europe/Tiraspol
            Europe/Uzhgorod Europe/Zaporozhye GB GB-Eire GMT GMT+0 GMT-0 GMT0 Greenwich HST Hongkong Iceland Iran
            Israel Jamaica Japan Kwajalein Libya MET MST MST7MDT Mexico/BajaNorte Mexico/BajaSur Mexico/General NZ
            NZ-CHAT Navajo PRC PST8PDT Pacific/Enderbury Pacific/Johnston Pacific/Ponape Pacific/Samoa Pacific/Truk
            Pacific/Yap Poland Portugal ROC ROK Singapore Turkey UCT US/Alaska US/Aleutian US/Arizona US/Central
            US/East-Indiana US/Eastern US/Hawaii US/Indiana-Starke US/Michigan US/Mountain US/Pacific US/Samoa
            Universal W-SU WET Zulu""".split("\\s+"));
    static final Set<String> SANCTIONED_SIMPLE_UNITS;
    private static final List<String> SORTED_SIMPLE_UNITS = List.of("acre", "bit", "byte", "celsius", "centimeter",
            "day", "degree", "fahrenheit", "fluid-ounce", "foot", "gallon", "gigabit", "gigabyte", "gram", "hectare",
            "hour", "inch", "kilobit", "kilobyte", "kilogram", "kilometer", "liter", "megabit", "megabyte", "meter",
            "microsecond", "mile", "mile-scandinavian", "milliliter", "millimeter", "millisecond", "minute", "month",
            "nanosecond", "ounce", "percent", "petabyte", "pound", "second", "stone", "terabit", "terabyte", "week",
            "yard", "year");
    /**
     * Supplementary valid IANA timezone IDs not present in ZoneId.getAvailableZoneIds(). These are real IANA TZDB
     * entries that some JDK versions omit.
     */
    private static final String[] SUPPLEMENTARY_TIMEZONE_IDS = {"EST", "MST", "HST", // IANA backward-compat Zone
                                                                                     // entries
            "GMT+0", "GMT-0", "GMT0", // IANA backward-compat Link entries
            "ROC", // Republic of China → Asia/Taipei
    };

    /**
     * The canonical calendars, per ECMA-402. {@code islamic} and {@code islamic-rgsa} are not among them:
     * DateTimeFormat resolves them to {@code islamic-civil}.
     */
    private static final List<String> SUPPORTED_CALENDARS = List.of("""
            buddhist chinese coptic dangi ethioaa ethiopic gregory hebrew indian islamic-civil islamic-tbla
            islamic-umalqura iso8601 japanese persian roc""".split("\\s+"));
    /**
     * Lazy-initialized map of lowercased timezone ID → canonical casing. Built from ZoneId.getAvailableZoneIds() plus
     * supplementary valid IANA timezone IDs that Java's ZoneId does not include.
     */
    private static volatile Map<String, String> timezoneLookupMap;

    static {
        SANCTIONED_SIMPLE_UNITS = Set.copyOf(SORTED_SIMPLE_UNITS);
    }

    protected IntlBuiltins() {
    }

    static void appendMatchingExtension(StringBuilder tag, int baseLength, String key, String resolved,
            String requested) {
        if (resolved != null && resolved.equals(requested)) {
            tag.append(tag.length() == baseLength ? "-u-" : "-").append(key).append('-').append(resolved);
        }
    }

    /**
     * Canonicalize a calendar identifier per ECMA-402: - ASCII-only lowercase (not locale-sensitive) - Legacy alias
     * mapping (e.g., "islamicc" → "islamic-civil") - Deprecated calendar fallback ("islamic", "islamic-rgsa" →
     * "islamic-civil")
     */
    static String canonicalizeCalendar(String calendar) {
        if (calendar == null) {
            return null;
        }
        // ASCII-only lowercase
        StringBuilder builder = new StringBuilder(calendar.length());
        for (int i = 0; i < calendar.length(); i++) {
            char character = calendar.charAt(i);
            if (character >= 'A' && character <= 'Z') {
                builder.append((char) (character + 32));
            } else {
                builder.append(character);
            }
        }
        String lowered = builder.toString();
        // Deprecated calendars: implementation-defined fallback
        if ("islamic".equals(lowered) || "islamic-rgsa".equals(lowered)) {
            return "islamic-civil";
        }
        return IntlLocaleAliases.value("ca", lowered);
    }

    static String canonicalizeLocaleTag(String localeTag) {
        return IntlLocaleTag.canonicalizeLocaleTag(localeTag);
    }

    public static JSValue createCollator(JSContext context, JSObject prototype, JSValue[] args) {
        return createCollator(context, prototype, args, "Intl.Collator");
    }

    /**
     * Create the collator of a method that takes the constructor's arguments.
     *
     * @param service
     *            the method, for the errors to name
     */
    public static JSValue createCollator(JSContext context, JSObject prototype, JSValue[] args, String service) {
        return IntlCollatorBuiltins.createCollator(context, prototype, args, service);
    }

    public static JSValue createDateTimeFormat(JSContext context, JSObject prototype, JSValue[] args) {
        return createDateTimeFormat(context, prototype, args, "any", "date", null, "Intl.DateTimeFormat");
    }

    /**
     * Create the formatter of a method that takes the constructor's arguments (CreateDateTimeFormat).
     *
     * @param required
     *            "date", "time" or "any": which components keep the defaults away
     * @param defaults
     *            "date", "time" or "all": which components are added when there are none
     * @param timeZone
     *            the time zone of what is formatted, which the options must not name then, or null
     * @param service
     *            the method, for the errors to name
     */
    public static JSValue createDateTimeFormat(JSContext context, JSObject prototype, JSValue[] args, String required,
            String defaults, String timeZone, String service) {
        return IntlDateTimeFormatBuiltins.createDateTimeFormat(context, prototype, args, required, defaults, timeZone,
                service);
    }

    public static JSValue createDisplayNames(JSContext context, JSObject prototype, JSValue[] args) {
        return IntlDisplayNamesBuiltins.createDisplayNames(context, prototype, args);
    }

    /**
     * Intl.DurationFormat constructor.
     */
    public static JSValue createDurationFormat(JSContext context, JSObject prototype, JSValue[] args) {
        return createDurationFormat(context, prototype, args, "Intl.DurationFormat");
    }

    /**
     * Create the formatter of a method that takes the constructor's arguments.
     *
     * @param service
     *            the method, for the errors to name
     */
    public static JSValue createDurationFormat(JSContext context, JSObject prototype, JSValue[] args, String service) {
        return IntlDurationFormatBuiltins.createDurationFormat(context, prototype, args, service);
    }

    public static JSValue createListFormat(JSContext context, JSObject prototype, JSValue[] args) {
        return IntlListFormatBuiltins.createListFormat(context, prototype, args);
    }

    public static JSValue createLocale(JSContext context, JSObject prototype, JSValue[] args) {
        return IntlLocaleBuiltins.createLocale(context, prototype, args);
    }

    public static JSValue createNumberFormat(JSContext context, JSObject prototype, JSValue[] args) {
        return createNumberFormat(context, prototype, args, "Intl.NumberFormat");
    }

    /**
     * Create the formatter of a method that takes the constructor's arguments.
     *
     * @param service
     *            the method, for the errors to name
     */
    public static JSValue createNumberFormat(JSContext context, JSObject prototype, JSValue[] args, String service) {
        return IntlNumberFormatBuiltins.createNumberFormat(context, prototype, args, service);
    }

    /**
     * Create one of the objects of a {@code formatToParts} method.
     */
    public static JSObject createPartObject(JSContext context, String type, String value) {
        JSObject part = context.createJSObject();
        part.createDataProperty(JSPropertyKey.TYPE, new JSString(type));
        part.createDataProperty(JSPropertyKey.VALUE, new JSString(value));
        return part;
    }

    /**
     * Create one of the objects of a {@code formatRangeToParts} method, which tells the end of the range that the part
     * belongs to.
     */
    public static JSObject createPartObject(JSContext context, String type, String value, String source) {
        JSObject part = createPartObject(context, type, value);
        part.createDataProperty(JSPropertyKey.SOURCE, new JSString(source));
        return part;
    }

    public static JSValue createPluralRules(JSContext context, JSObject prototype, JSValue[] args) {
        return IntlFormatOptions.constructWithLocaleMatcher(context, prototype, args, "PluralRules",
                IntlPluralRulesBuiltins::create);
    }

    public static JSValue createRelativeTimeFormat(JSContext context, JSObject prototype, JSValue[] args) {
        return IntlFormatOptions.constructWithLocaleMatcher(context, prototype, args, "RelativeTimeFormat",
                IntlRelativeTimeFormatBuiltins::create);
    }

    public static JSValue createSegmenter(JSContext context, JSObject prototype, JSObject segmentsPrototype,
            JSValue[] args) {
        return IntlSegmenterBuiltins.createSegmenter(context, prototype, segmentsPrototype, args);
    }

    public static void defineStringOption(JSObject options, String key, String value) {
        if (value != null) {
            options.createDataProperty(JSPropertyKey.fromString(key), new JSString(value));
        }
    }

    public static JSValue getCanonicalLocales(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlLocaleList.getCanonicalLocales(context, thisArg, args);
    }

    static Map<String, String> getTimezoneLookupMap() {
        if (timezoneLookupMap == null) {
            synchronized (JSIntlObject.class) {
                if (timezoneLookupMap == null) {
                    Map<String, String> map = new HashMap<>();
                    // Add all ZoneId timezone IDs
                    for (String id : ZoneId.getAvailableZoneIds()) {
                        map.putIfAbsent(id.toLowerCase(Locale.ROOT), id);
                    }
                    // Add supplementary valid IANA IDs
                    for (String id : SUPPLEMENTARY_TIMEZONE_IDS) {
                        map.putIfAbsent(id.toLowerCase(Locale.ROOT), id);
                    }
                    timezoneLookupMap = map;
                }
            }
        }
        return timezoneLookupMap;
    }

    /**
     * Check if a calendar name is supported by the Java platform.
     */
    static boolean isSupportedCalendar(String calendar) {
        if (calendar == null) {
            return false;
        }
        // Known supported calendars
        return switch (calendar) {
            case "buddhist", "chinese", "coptic", "dangi", "ethioaa", "ethiopic", "gregory", "hebrew", "indian",
                    "islamic-civil", "islamic-tbla", "islamic-umalqura", "iso8601", "japanese", "persian", "roc" ->
                true;
            default -> false;
        };
    }

    static String nullIfEmpty(String value) {
        return (value != null && !value.isEmpty()) ? value : null;
    }

    /** The canonical names of the time zones that formatters know, in alphabetical order. */
    static List<String> primaryTimeZones() {
        return ZoneId.getAvailableZoneIds().stream()
                .filter(id -> !id.startsWith("SystemV/") && !NON_CANONICAL_TIME_ZONES.contains(id)).sorted().toList();
    }

    /**
     * The first locale that a script asks for, whether or not there is data for it.
     *
     * @return the locale, the default one if the script has none, or null with an exception pending
     */
    public static Locale requestedLocale(JSContext context, JSValue[] args, int index) {
        return IntlLocaleList.requestedLocale(context, JSValue.argumentOrUndefined(args, index));
    }

    /**
     * The first locale that a script asks for and that there is data for.
     *
     * @return the locale, the default one if the script has none, or null with an exception pending
     */
    public static Locale resolveLocale(JSContext context, JSValue[] args, int index) {
        return IntlLocaleList.resolveLocale(context, JSValue.argumentOrUndefined(args, index));
    }

    /**
     * The {@code supportedLocalesOf} of a constructor.
     *
     * @param service
     *            the method, for the errors to name
     */
    public static JSValue supportedLocalesOf(JSContext context, JSValue[] args, String service) {
        return IntlLocaleList.supportedLocalesOf(context, args, service);
    }

    /**
     * Intl.supportedValuesOf(key) Returns a sorted array of supported unique values for the given key. See ECMA-402
     * §8.3.2
     */
    public static JSValue supportedValuesOf(JSContext context, JSValue thisArg, JSValue[] args) {
        String key = JSTypeConversions.toJavaString(context, JSValue.argumentOrUndefined(args, 0));
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        List<String> values = switch (key) {
            case "calendar" -> SUPPORTED_CALENDARS;
            case "collation" -> List.copyOf(Collation.types());
            case "currency" -> CurrencyData.codes();
            case "numberingSystem" -> IntlFormatOptions.SUPPORTED_NUMBERING_SYSTEMS.stream().sorted().toList();
            case "timeZone" -> primaryTimeZones();
            case "unit" -> SORTED_SIMPLE_UNITS;
            default -> null;
        };
        if (values == null) {
            return context.throwRangeError("Invalid key : " + key);
        }
        JSArray result = context.createJSArray();
        for (String value : values) {
            result.push(new JSString(value));
        }
        return result;
    }
}
