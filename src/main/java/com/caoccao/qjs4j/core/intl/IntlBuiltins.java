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
import com.caoccao.qjs4j.core.error.BuiltinErrors;

import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.time.ZoneId;
import java.util.*;

/**
 * Implementation of Intl object and Intl.* prototype methods.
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
     * The collations, per ECMA-402, which must not include {@code standard} or {@code search}; no major Collator
     * implementation accepts {@code compat}.
     */
    private static final List<String> SUPPORTED_COLLATIONS = List.of("""
            big5han dict direct ducet emoji eor gb2312 phonebk phonetic pinyin reformed searchjl stroke trad unihan
            zhuyin""".split("\\s+"));

    /**
     * Lazy-initialized map of lowercased timezone ID → canonical casing. Built from ZoneId.getAvailableZoneIds() plus
     * supplementary valid IANA timezone IDs that Java's ZoneId does not include.
     */
    private static volatile Map<String, String> TIMEZONE_LOOKUP_MAP;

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
        StringBuilder sb = new StringBuilder(calendar.length());
        for (int i = 0; i < calendar.length(); i++) {
            char c = calendar.charAt(i);
            if (c >= 'A' && c <= 'Z') {
                sb.append((char) (c + 32));
            } else {
                sb.append(c);
            }
        }
        String lowered = sb.toString();
        // Deprecated calendars: implementation-defined fallback
        if ("islamic".equals(lowered) || "islamic-rgsa".equals(lowered)) {
            return "islamic-civil";
        }
        return IntlLocaleAliases.calendar(lowered);
    }

    static String canonicalizeLocaleTag(String localeTag) {
        return IntlLocaleTag.canonicalizeLocaleTag(localeTag);
    }

    public static JSValue collatorCompare(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlCollatorBuiltins.collatorCompare(context, thisArg, args);
    }

    public static JSValue collatorCompareGetter(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlCollatorBuiltins.collatorCompareGetter(context, thisArg, args);
    }

    public static JSValue collatorResolvedOptions(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlServiceObject.resolvedOptions(context, thisArg, JSIntlCollator.class, "Collator");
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

    /**
     * Intl.DisplayNames constructor factory. Per ECMA-402 §12.1.1: OrdinaryCreateFromConstructor (step 2) runs before
     * locale/options processing. Options are read in order: localeMatcher → style → type → fallback → languageDisplay
     */
    public static JSValue createDisplayNames(JSContext context, JSObject prototype, JSValue[] args) {
        IntlFormatOptions.ConstructorLocale constructor = IntlFormatOptions.ConstructorLocale.resolve(context,
                prototype, args, "DisplayNames");
        if (constructor == null) {
            return JSUndefined.INSTANCE;
        }
        IntlOptions options = IntlOptions.require(context, JSValue.argumentOrUndefined(args, 1), "Intl.DisplayNames");
        if (options == null) {
            return JSUndefined.INSTANCE;
        }
        options.localeMatcher();
        String style = options.choice(JSPropertyKey.STYLE, "long", "long", "short", "narrow");
        String type = options.choice(JSPropertyKey.TYPE, null, "language", "region", "script", "currency", "calendar",
                "dateTimeField");
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        if (type == null) {
            return context.throwTypeError("invalid_argument");
        }
        String fallback = options.choice(JSPropertyKey.FALLBACK, "code", "code", "none");
        String languageDisplay = options.choice(JSPropertyKey.LANGUAGE_DISPLAY, "dialect", "dialect", "standard");
        return context.hasPendingException()
                ? JSUndefined.INSTANCE
                : constructor.finish(
                        new JSIntlDisplayNames(context, constructor.locale(), style, type, fallback, languageDisplay));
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

    static JSObject createPartObject(JSContext context, String type, String value) {
        JSObject part = context.createJSObject();
        part.set("type", new JSString(type));
        part.set("value", new JSString(value));
        return part;
    }

    static JSObject createPartObject(JSContext context, String type, String value, String source) {
        JSObject part = createPartObject(context, type, value);
        part.set("source", new JSString(source));
        return part;
    }

    public static JSValue createPluralRules(JSContext context, JSObject prototype, JSValue[] args) {
        return IntlFormatOptions.constructWithLocaleMatcher(context, prototype, args, "PluralRules",
                IntlPluralRulesBuiltins::create);
    }

    public static JSValue createRelativeTimeFormat(JSContext context, JSObject prototype, JSValue[] args) {
        return IntlFormatOptions.constructWithLocaleMatcher(context, prototype, args, "RelativeTimeFormat",
                IntlBuiltins::relativeTimeFormat);
    }

    public static JSValue createSegmenter(JSContext context, JSObject prototype, JSObject segmentsPrototype,
            JSValue[] args) {
        JSObject resolvedPrototype = IntlFormatOptions.resolveIntlPrototype(context, prototype, "Segmenter");
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        List<String> requestedLocales = IntlLocaleList.canonicalizeLocaleList(context,
                JSValue.argumentOrUndefined(args, 0));
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        Locale locale = Locale.getDefault();
        for (String localeTag : requestedLocales) {
            Locale candidateLocale = IntlLocaleList.supportedLocale(localeTag);
            if (candidateLocale != null) {
                locale = candidateLocale;
                break;
            }
        }
        IntlOptions options = IntlOptions.require(context, JSValue.argumentOrUndefined(args, 1), "Intl.Segmenter");
        if (options == null) {
            return JSUndefined.INSTANCE;
        }
        options.localeMatcher();
        String granularity = options.choice(JSPropertyKey.GRANULARITY, "grapheme", "grapheme", "word", "sentence");
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        JSIntlSegmenter segmenter = new JSIntlSegmenter(context, locale, granularity, segmentsPrototype);
        if (resolvedPrototype != null) {
            segmenter.setPrototype(resolvedPrototype);
        }
        return segmenter;
    }

    public static JSValue dateTimeFormatFormat(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlDateTimeFormatBuiltins.dateTimeFormatFormat(context, thisArg, args);
    }

    /**
     * Getter for Intl.DateTimeFormat.prototype.format.
     */
    public static JSValue dateTimeFormatFormatGetter(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlDateTimeFormatBuiltins.dateTimeFormatFormatGetter(context, thisArg, args);
    }

    /**
     * Intl.DateTimeFormat.prototype.formatRange(startDate, endDate)
     */
    public static JSValue dateTimeFormatFormatRange(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlDateTimeFormatBuiltins.dateTimeFormatFormatRange(context, thisArg, args);
    }

    /**
     * Intl.DateTimeFormat.prototype.formatRangeToParts(startDate, endDate)
     */
    public static JSValue dateTimeFormatFormatRangeToParts(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlDateTimeFormatBuiltins.dateTimeFormatFormatRangeToParts(context, thisArg, args);
    }

    /**
     * Intl.DateTimeFormat.prototype.formatToParts(date)
     */
    public static JSValue dateTimeFormatFormatToParts(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlDateTimeFormatBuiltins.dateTimeFormatFormatToParts(context, thisArg, args);
    }

    public static JSValue dateTimeFormatResolvedOptions(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlServiceObject.resolvedOptions(context, thisArg, JSIntlDateTimeFormat.class, "DateTimeFormat");
    }

    public static void defineStringOption(JSObject options, String key, String value) {
        if (value != null) {
            options.createDataProperty(JSPropertyKey.fromString(key), new JSString(value));
        }
    }

    /**
     * Intl.DisplayNames.prototype.of(code)
     */
    public static JSValue displayNamesOf(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSIntlDisplayNames displayNames)) {
            return BuiltinErrors.incompatibleReceiver(context, "Intl.DisplayNames.prototype.of", thisArg);
        }
        String code = JSTypeConversions.toJavaString(context, JSValue.argumentOrUndefined(args, 0));
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        JSValue result = displayNames.of(context, code);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        return result;
    }

    /**
     * Intl.DisplayNames.prototype.resolvedOptions() Returns a new object with properties in the specified order.
     */
    public static JSValue displayNamesResolvedOptions(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlServiceObject.resolvedOptions(context, thisArg, JSIntlDisplayNames.class, "DisplayNames");
    }

    /**
     * Intl.DurationFormat.prototype.format(duration)
     */
    public static JSValue durationFormatFormat(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlDurationFormatBuiltins.durationFormatFormat(context, thisArg, args);
    }

    /**
     * Intl.DurationFormat.prototype.formatToParts(duration)
     */
    public static JSValue durationFormatFormatToParts(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlDurationFormatBuiltins.durationFormatFormatToParts(context, thisArg, args);
    }

    /**
     * Intl.DurationFormat.prototype.resolvedOptions()
     */
    public static JSValue durationFormatResolvedOptions(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlServiceObject.resolvedOptions(context, thisArg, JSIntlDurationFormat.class, "DurationFormat");
    }

    private static JSValue formatRelativeTime(JSContext context, JSValue thisArg, JSValue[] args, boolean parts) {
        String method = parts ? "formatToParts" : "format";
        if (!(thisArg instanceof JSIntlRelativeTimeFormat relativeTimeFormat)) {
            return BuiltinErrors.incompatibleReceiver(context, "Intl.RelativeTimeFormat.prototype." + method, thisArg);
        }
        double value = JSTypeConversions.toDouble(context, JSValue.argumentOrUndefined(args, 0));
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        String unitValue = JSTypeConversions.toJavaString(context, JSValue.argumentOrUndefined(args, 1));
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }

        try {
            return parts
                    ? relativeTimeFormat.formatToParts(context, value, unitValue)
                    : new JSString(relativeTimeFormat.format(value, unitValue));
        } catch (IllegalArgumentException e) {
            return context.throwRangeError(e.getMessage());
        }
    }

    public static JSValue getCanonicalLocales(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlLocaleList.getCanonicalLocales(context, thisArg, args);
    }

    /**
     * Get the default hourCycle for a locale by inspecting the locale's time format pattern.
     */
    static String getLocaleDefaultHourCycle(Locale locale) {
        DateFormat df = DateFormat.getTimeInstance(DateFormat.SHORT, locale);
        if (df instanceof SimpleDateFormat sdf) {
            String pattern = sdf.toPattern();
            if (pattern.contains("K")) {
                return "h11"; // 0-11 hour (ja, ko)
            }
            if (pattern.contains("h")) {
                return "h12"; // 1-12 hour (en, es)
            }
            if (pattern.contains("H")) {
                return "h23"; // 0-23 hour (fr, de)
            }
            if (pattern.contains("k")) {
                return "h24"; // 1-24 hour
            }
        }
        return "h23"; // Default fallback
    }

    static Map<String, String> getTimezoneLookupMap() {
        if (TIMEZONE_LOOKUP_MAP == null) {
            synchronized (JSIntlObject.class) {
                if (TIMEZONE_LOOKUP_MAP == null) {
                    Map<String, String> map = new HashMap<>();
                    // Add all ZoneId timezone IDs
                    for (String id : ZoneId.getAvailableZoneIds()) {
                        map.putIfAbsent(id.toLowerCase(Locale.ROOT), id);
                    }
                    // Add supplementary valid IANA IDs
                    for (String id : SUPPLEMENTARY_TIMEZONE_IDS) {
                        map.putIfAbsent(id.toLowerCase(Locale.ROOT), id);
                    }
                    TIMEZONE_LOOKUP_MAP = map;
                }
            }
        }
        return TIMEZONE_LOOKUP_MAP;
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

    public static JSValue listFormatFormat(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlListFormatBuiltins.listFormatFormat(context, thisArg, args);
    }

    public static JSValue listFormatFormatToParts(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlListFormatBuiltins.listFormatFormatToParts(context, thisArg, args);
    }

    public static JSValue listFormatResolvedOptions(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlServiceObject.resolvedOptions(context, thisArg, JSIntlListFormat.class, "ListFormat");
    }

    public static JSValue localeGetBaseName(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlLocaleBuiltins.localeString(context, thisArg, "baseName", JSIntlLocale::getBaseName);
    }

    public static JSValue localeGetCalendar(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlLocaleBuiltins.localeString(context, thisArg, "calendar", JSIntlLocale::getCalendar);
    }

    public static JSValue localeGetCalendars(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlLocaleBuiltins.localeGetCalendars(context, thisArg, args);
    }

    public static JSValue localeGetCaseFirst(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlLocaleBuiltins.localeString(context, thisArg, "caseFirst", JSIntlLocale::getCaseFirst);
    }

    public static JSValue localeGetCollation(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlLocaleBuiltins.localeString(context, thisArg, "collation", JSIntlLocale::getCollation);
    }

    public static JSValue localeGetCollations(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlLocaleBuiltins.localeGetCollations(context, thisArg, args);
    }

    public static JSValue localeGetFirstDayOfWeek(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlLocaleBuiltins.localeString(context, thisArg, "firstDayOfWeek", JSIntlLocale::getFirstDayOfWeek);
    }

    public static JSValue localeGetHourCycle(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlLocaleBuiltins.localeString(context, thisArg, "hourCycle", JSIntlLocale::getHourCycle);
    }

    public static JSValue localeGetHourCycles(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlLocaleBuiltins.localeGetHourCycles(context, thisArg, args);
    }

    public static JSValue localeGetLanguage(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlLocaleBuiltins.localeString(context, thisArg, "language", JSIntlLocale::getLanguage);
    }

    public static JSValue localeGetNumberingSystem(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlLocaleBuiltins.localeString(context, thisArg, "numberingSystem", JSIntlLocale::getNumberingSystem);
    }

    public static JSValue localeGetNumberingSystems(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlLocaleBuiltins.localeGetNumberingSystems(context, thisArg, args);
    }

    public static JSValue localeGetNumeric(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlLocaleBuiltins.localeGetNumeric(context, thisArg, args);
    }

    public static JSValue localeGetRegion(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlLocaleBuiltins.localeString(context, thisArg, "region", locale -> nullIfEmpty(locale.getRegion()));
    }

    public static JSValue localeGetScript(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlLocaleBuiltins.localeString(context, thisArg, "script", locale -> nullIfEmpty(locale.getScript()));
    }

    public static JSValue localeGetTextInfo(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlLocaleBuiltins.localeGetTextInfo(context, thisArg, args);
    }

    public static JSValue localeGetTimeZones(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlLocaleBuiltins.localeGetTimeZones(context, thisArg, args);
    }

    public static JSValue localeGetVariants(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlLocaleBuiltins.localeString(context, thisArg, "variants",
                locale -> nullIfEmpty(locale.getVariant()));
    }

    public static JSValue localeGetWeekInfo(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlLocaleBuiltins.localeGetWeekInfo(context, thisArg, args);
    }

    public static JSValue localeMaximize(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlLocaleBuiltins.changeLikelySubtags(context, thisArg, true);
    }

    public static JSValue localeMinimize(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlLocaleBuiltins.changeLikelySubtags(context, thisArg, false);
    }

    public static JSValue localeToString(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlLocaleBuiltins.localeString(context, thisArg, "toString", JSIntlLocale::getTag);
    }

    static String nullIfEmpty(String value) {
        return (value != null && !value.isEmpty()) ? value : null;
    }

    public static JSValue numberFormatFormat(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlNumberFormatBuiltins.numberFormatFormat(context, thisArg, args);
    }

    public static JSValue numberFormatFormatGetter(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlNumberFormatBuiltins.numberFormatFormatGetter(context, thisArg, args);
    }

    public static JSValue numberFormatFormatRange(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlNumberFormatBuiltins.numberFormatFormatRange(context, thisArg, args);
    }

    public static JSValue numberFormatFormatRangeToParts(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlNumberFormatBuiltins.numberFormatFormatRangeToParts(context, thisArg, args);
    }

    public static JSValue numberFormatFormatToParts(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlNumberFormatBuiltins.numberFormatFormatToParts(context, thisArg, args);
    }

    public static JSValue numberFormatResolvedOptions(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlServiceObject.resolvedOptions(context, thisArg, JSIntlNumberFormat.class, "NumberFormat");
    }

    public static JSValue pluralRulesResolvedOptions(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlServiceObject.resolvedOptions(context, thisArg, JSIntlPluralRules.class, "PluralRules");
    }

    public static JSValue pluralRulesSelect(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlPluralRulesBuiltins.pluralRulesSelect(context, thisArg, args);
    }

    public static JSValue pluralRulesSelectRange(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlPluralRulesBuiltins.pluralRulesSelectRange(context, thisArg, args);
    }

    private static JSValue relativeTimeFormat(JSContext context, IntlFormatOptions.ConstructorLocale constructor,
            IntlOptions options) {
        String numberingSystemOption = options.numberingSystem();
        String style = options.choice(JSPropertyKey.STYLE, "long", "long", "short", "narrow");
        String numeric = options.choice(JSPropertyKey.NUMERIC, "always", "always", "auto");
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }

        IntlFormatOptions.NumberingLocale numbering = IntlFormatOptions.NumberingLocale.resolve(constructor.locale(),
                numberingSystemOption);
        JSIntlRelativeTimeFormat relativeTimeFormat = new JSIntlRelativeTimeFormat(context, numbering.locale(), style,
                numeric, numbering.numberingSystem());
        return constructor.finish(relativeTimeFormat);
    }

    public static JSValue relativeTimeFormatFormat(JSContext context, JSValue thisArg, JSValue[] args) {
        return formatRelativeTime(context, thisArg, args, false);
    }

    public static JSValue relativeTimeFormatFormatToParts(JSContext context, JSValue thisArg, JSValue[] args) {
        return formatRelativeTime(context, thisArg, args, true);
    }

    public static JSValue relativeTimeFormatResolvedOptions(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlServiceObject.resolvedOptions(context, thisArg, JSIntlRelativeTimeFormat.class,
                "RelativeTimeFormat");
    }

    public static Locale resolveLocale(JSContext context, JSValue[] args, int index) {
        return IntlLocaleList.resolveLocale(context, args, index);
    }

    public static JSValue segmenterResolvedOptions(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlServiceObject.resolvedOptions(context, thisArg, JSIntlSegmenter.class, "Segmenter");
    }

    public static JSValue segmenterSegment(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSIntlSegmenter segmenter)) {
            return BuiltinErrors.incompatibleReceiver(context, "Intl.Segmenter.prototype.segment", thisArg);
        }
        JSValue stringValue = JSValue.argumentOrUndefined(args, 0);
        JSString text = JSTypeConversions.toString(context, stringValue);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        return segmenter.createSegments(text.value());
    }

    public static JSValue segmentsContaining(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSIntlSegments segments)) {
            return BuiltinErrors.incompatibleReceiver(context, "%Segments.prototype%.containing", thisArg);
        }
        JSValue indexValue = JSValue.argumentOrUndefined(args, 0);
        return segments.containing(context, indexValue);
    }

    public static JSValue segmentsIterator(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSIntlSegments segments)) {
            return BuiltinErrors.incompatibleReceiver(context, "%SegmentIsPrototype%[@@iterator]", thisArg);
        }
        return segments.createIterator(context);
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
    public static JSValue supportedValuesOf_Intl(JSContext context, JSValue thisArg, JSValue[] args) {
        String key = JSTypeConversions.toJavaString(context, JSValue.argumentOrUndefined(args, 0));
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        List<String> values = switch (key) {
            case "calendar" -> SUPPORTED_CALENDARS;
            case "collation" -> SUPPORTED_COLLATIONS;
            case "currency" ->
                Currency.getAvailableCurrencies().stream().map(Currency::getCurrencyCode).sorted().toList();
            case "numberingSystem" -> IntlFormatOptions.SUPPORTED_NUMBERING_SYSTEMS.stream().sorted().toList();
            case "timeZone" -> ZoneId.getAvailableZoneIds().stream()
                    .filter(id -> !id.startsWith("SystemV/") && !NON_CANONICAL_TIME_ZONES.contains(id)).sorted()
                    .toList();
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
