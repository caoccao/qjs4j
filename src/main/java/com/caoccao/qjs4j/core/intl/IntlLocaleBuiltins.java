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
import com.caoccao.qjs4j.core.intl.collation.Collation;
import com.caoccao.qjs4j.core.intl.date.DateLocale;

import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Pattern;

import static com.caoccao.qjs4j.core.intl.IntlBuiltins.canonicalizeLocaleTag;

/** ECMA-402 Intl.Locale construction, accessors and locale information operations. */
public final class IntlLocaleBuiltins {
    private static final String EMPTY_TAG = "First argument to Intl.Locale constructor can't be empty or missing";
    /** A region with the name of a part of it: unicode_subdivision_id. */
    private static final Pattern SUBDIVISION = Pattern.compile("(?:[A-Za-z]{2}|[0-9]{3})[0-9A-Za-z]{1,4}");

    private IntlLocaleBuiltins() {
    }

    static JSValue changeLikelySubtags(JSContext context, JSValue thisArg, boolean maximize) {
        if (!(thisArg instanceof JSIntlLocale intlLocale)) {
            return BuiltinErrors.incompatibleReceiver(context,
                    maximize ? "Intl.Locale.prototype.maximize" : "Intl.Locale.prototype.minimize", thisArg);
        }
        try {
            String tag = intlLocale.getTag();
            String baseTag = IntlLocaleTag.stripExtensions(tag);
            Locale baseLocale = Locale.forLanguageTag(baseTag);
            Locale updated = maximize ? IntlLikelySubtags.maximize(baseLocale) : IntlLikelySubtags.minimize(baseLocale);
            String updatedTag = canonicalizeLocaleTag(updated.toLanguageTag());
            // Append extensions from the original tag
            String extensionSuffix = IntlLocaleTag.getExtensionSuffix(tag);
            if (!extensionSuffix.isEmpty()) {
                updatedTag = updatedTag + extensionSuffix;
            }
            JSIntlLocale result = new JSIntlLocale(context, updated, updatedTag, intlLocale.getCalendar(),
                    intlLocale.getCaseFirst(), intlLocale.getCollation(), intlLocale.getFirstDayOfWeek(),
                    intlLocale.getHourCycle(), intlLocale.getNumberingSystem(), intlLocale.getNumeric(),
                    intlLocale.isNumericSet());
            result.setPrototype(intlLocale.getPrototype());
            return result;
        } catch (IllegalArgumentException e) {
            return context.throwRangeError(e.getMessage());
        }
    }

    static JSValue createLocale(JSContext context, JSObject prototype, JSValue[] args) {
        JSObject resolvedPrototype = IntlFormatOptions.resolveIntlPrototype(context, prototype, "Locale");
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        JSValue tagArg = JSValue.argumentOrUndefined(args, 0);
        if (!(tagArg instanceof JSString) && !(tagArg instanceof JSObject)) {
            return context.throwTypeError(EMPTY_TAG);
        }
        String localeTag = tagArg instanceof JSIntlLocale inputLocale
                ? inputLocale.getTag()
                : JSTypeConversions.toJavaString(context, tagArg);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        IntlOptions options = IntlOptions.coerce(context, JSValue.argumentOrUndefined(args, 1), "Intl.Locale");
        if (options == null) {
            return JSUndefined.INSTANCE;
        }
        if (localeTag.isEmpty()) {
            return context.throwRangeError(EMPTY_TAG);
        }

        try {
            // The tag is checked before any option is read.
            String tag = canonicalizeLocaleTag(localeTag);
            IntlLocaleOptions overrides = IntlLocaleOptions.read(options);
            if (overrides == null) {
                return JSUndefined.INSTANCE;
            }

            String changedTag = overrides.applyTo(tag);
            tag = changedTag.equals(tag) ? tag : canonicalizeLocaleTag(changedTag);
            Locale locale = Locale.forLanguageTag(tag);
            Map<String, String> extensions = IntlLocaleTag.parseUnicodeExtensions(tag);

            String calendar = localeOption(extensions, "ca", null);
            String caseFirst = localeOption(extensions, "kf", "");
            String collation = localeOption(extensions, "co", null);
            String firstDayOfWeek = localeOption(extensions, "fw", "");
            String hourCycle = localeOption(extensions, "hc", null);
            String numberingSystem = localeOption(extensions, "nu", null);
            String numericKeyword = extensions.get("kn");
            boolean numericSet = numericKeyword != null;
            boolean numeric = "true".equals(numericKeyword) || (numericKeyword != null && numericKeyword.isEmpty());

            JSIntlLocale intlLocale = new JSIntlLocale(context, locale, tag, calendar, caseFirst, collation,
                    firstDayOfWeek, hourCycle, numberingSystem, numeric, numericSet);
            intlLocale.setPrototype(resolvedPrototype);
            return intlLocale;
        } catch (IllegalArgumentException e) {
            return context.throwRangeError("Incorrect locale information provided");
        }
    }

    /**
     * Convert a firstDayOfWeek day name to its numeric value (1=Monday through 7=Sunday). Returns -1 if not a
     * recognized day name.
     */
    private static int firstDayOfWeekToNumber(String dayName) {
        if (dayName == null) {
            return -1;
        }
        return switch (dayName) {
            case "mon" -> 1;
            case "tue" -> 2;
            case "wed" -> 3;
            case "thu" -> 4;
            case "fri" -> 5;
            case "sat" -> 6;
            case "sun" -> 7;
            default -> -1;
        };
    }

    public static JSValue getBaseName(JSContext context, JSValue thisArg, JSValue[] args) {
        return localeString(context, thisArg, "baseName", JSIntlLocale::getBaseName);
    }

    public static JSValue getCalendar(JSContext context, JSValue thisArg, JSValue[] args) {
        return localeString(context, thisArg, "calendar", JSIntlLocale::getCalendar);
    }

    public static JSValue getCalendars(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSIntlLocale intlLocale)) {
            return BuiltinErrors.incompatibleReceiver(context, "Intl.Locale.prototype.getCalendars", thisArg);
        }
        String value = intlLocale.getCalendar();
        if (value != null && !value.isEmpty()) {
            return singleStringArray(context, value);
        }
        JSArray result = context.createJSArray();
        for (String calendar : DateLocale.calendars(preferredRegion(intlLocale))) {
            result.push(new JSString(calendar));
        }
        return result;
    }

    public static JSValue getCaseFirst(JSContext context, JSValue thisArg, JSValue[] args) {
        return localeString(context, thisArg, "caseFirst", JSIntlLocale::getCaseFirst);
    }

    public static JSValue getCollation(JSContext context, JSValue thisArg, JSValue[] args) {
        return localeString(context, thisArg, "collation", JSIntlLocale::getCollation);
    }

    public static JSValue getCollations(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSIntlLocale intlLocale)) {
            return BuiltinErrors.incompatibleReceiver(context, "Intl.Locale.prototype.getCollations", thisArg);
        }
        JSArray result = context.createJSArray();
        String collation = intlLocale.getCollation();
        if (collation != null && !collation.isEmpty() && !"standard".equals(collation) && !"search".equals(collation)) {
            result.push(new JSString(collation));
        } else {
            for (String type : Collation.types(intlLocale.getLocale())) {
                result.push(new JSString(type));
            }
        }
        return result;
    }

    public static JSValue getFirstDayOfWeek(JSContext context, JSValue thisArg, JSValue[] args) {
        return localeString(context, thisArg, "firstDayOfWeek", JSIntlLocale::getFirstDayOfWeek);
    }

    public static JSValue getHourCycle(JSContext context, JSValue thisArg, JSValue[] args) {
        return localeString(context, thisArg, "hourCycle", JSIntlLocale::getHourCycle);
    }

    public static JSValue getHourCycles(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSIntlLocale intlLocale)) {
            return BuiltinErrors.incompatibleReceiver(context, "Intl.Locale.prototype.getHourCycles", thisArg);
        }
        String value = intlLocale.getHourCycle();
        if (value == null || value.isEmpty()) {
            value = DateLocale.hourCycle(intlLocale.getLanguage(), preferredRegion(intlLocale));
        }
        return singleStringArray(context, value);
    }

    public static JSValue getLanguage(JSContext context, JSValue thisArg, JSValue[] args) {
        return localeString(context, thisArg, "language", JSIntlLocale::getLanguage);
    }

    public static JSValue getNumberingSystem(JSContext context, JSValue thisArg, JSValue[] args) {
        return localeString(context, thisArg, "numberingSystem", JSIntlLocale::getNumberingSystem);
    }

    public static JSValue getNumberingSystems(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSIntlLocale intlLocale)) {
            return BuiltinErrors.incompatibleReceiver(context, "Intl.Locale.prototype.getNumberingSystems", thisArg);
        }
        String value = intlLocale.getNumberingSystem();
        if (value == null || value.isEmpty()) {
            value = IntlNumberingSystem.defaultOf(intlLocale.getLocale());
        }
        return singleStringArray(context, value);
    }

    public static JSValue getNumeric(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSIntlLocale intlLocale)) {
            return BuiltinErrors.incompatibleReceiver(context, "Intl.Locale.prototype.numeric", thisArg);
        }
        return intlLocale.isNumericSet() ? JSBoolean.valueOf(intlLocale.getNumeric()) : JSBoolean.FALSE;
    }

    public static JSValue getRegion(JSContext context, JSValue thisArg, JSValue[] args) {
        return localeString(context, thisArg, "region", locale -> IntlBuiltins.nullIfEmpty(locale.getRegion()));
    }

    public static JSValue getScript(JSContext context, JSValue thisArg, JSValue[] args) {
        return localeString(context, thisArg, "script", locale -> IntlBuiltins.nullIfEmpty(locale.getScript()));
    }

    public static JSValue getTextInfo(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSIntlLocale intlLocale)) {
            return BuiltinErrors.incompatibleReceiver(context, "Intl.Locale.prototype.getTextInfo", thisArg);
        }
        String direction = TextDirection.of(intlLocale.getLocale());
        JSObject result = context.createJSObject();
        result.createDataProperty(JSPropertyKey.DIRECTION,
                direction == null ? JSUndefined.INSTANCE : new JSString(direction));
        return result;
    }

    public static JSValue getTimeZones(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSIntlLocale intlLocale)) {
            return BuiltinErrors.incompatibleReceiver(context, "Intl.Locale.prototype.getTimeZones", thisArg);
        }
        String region = intlLocale.getRegion();
        if (region == null || region.isEmpty()) {
            return JSUndefined.INSTANCE;
        }
        JSArray result = context.createJSArray();
        for (String zone : RegionTimeZones.of(region)) {
            result.push(new JSString(zone));
        }
        return result;
    }

    public static JSValue getVariants(JSContext context, JSValue thisArg, JSValue[] args) {
        return localeString(context, thisArg, "variants", locale -> IntlBuiltins.nullIfEmpty(locale.getVariant()));
    }

    public static JSValue getWeekInfo(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSIntlLocale intlLocale)) {
            return BuiltinErrors.incompatibleReceiver(context, "Intl.Locale.prototype.getWeekInfo", thisArg);
        }
        DateLocale.Week week = DateLocale.week(preferredRegion(intlLocale));
        int firstDay = firstDayOfWeekToNumber(intlLocale.getFirstDayOfWeek());
        JSArray weekend = context.createJSArray();
        for (int day : week.weekend()) {
            weekend.push(JSNumber.of(day));
        }
        JSObject result = context.createJSObject();
        result.createDataProperty(JSPropertyKey.FIRST_DAY, JSNumber.of(firstDay < 1 ? week.firstDay() : firstDay));
        result.createDataProperty(JSPropertyKey.WEEKEND, weekend);
        return result;
    }

    private static String localeOption(Map<String, String> extensions, String key, String bareValue) {
        String value = extensions.get(key);
        return value != null && (value.isEmpty() || "true".equals(value)) ? bareValue : value;
    }

    static JSValue localeString(JSContext context, JSValue receiver, String name,
            Function<JSIntlLocale, String> getter) {
        if (!(receiver instanceof JSIntlLocale locale)) {
            return BuiltinErrors.incompatibleReceiver(context, "Intl.Locale.prototype." + name, receiver);
        }
        String value = getter.apply(locale);
        return value == null ? JSUndefined.INSTANCE : new JSString(value);
    }

    public static JSValue maximize(JSContext context, JSValue thisArg, JSValue[] args) {
        return changeLikelySubtags(context, thisArg, true);
    }

    public static JSValue minimize(JSContext context, JSValue thisArg, JSValue[] args) {
        return changeLikelySubtags(context, thisArg, false);
    }

    /**
     * RegionPreference of ECMA-402: the region of the extension rg, or else the one of the locale, of the extension sd
     * or of most people who speak the language.
     */
    private static String preferredRegion(JSIntlLocale intlLocale) {
        // The tag has the present codes of regions, and also the extensions after maximize().
        Locale locale = Locale.forLanguageTag(intlLocale.getTag());
        String region = regionOfSubdivision(locale.getUnicodeLocaleType("rg"));
        if (region.isEmpty()) {
            region = locale.getCountry();
        }
        if (region.isEmpty()) {
            region = regionOfSubdivision(locale.getUnicodeLocaleType("sd"));
        }
        return region.isEmpty() ? IntlLikelySubtags.maximize(locale).getCountry() : region;
    }

    /** The region that a part of a region such as usca belongs to, or an empty text. */
    private static String regionOfSubdivision(String subdivision) {
        return subdivision != null && SUBDIVISION.matcher(subdivision).matches()
                ? subdivision.substring(0, Character.isDigit(subdivision.charAt(0)) ? 3 : 2).toUpperCase(Locale.ROOT)
                : "";
    }

    private static JSArray singleStringArray(JSContext context, String value) {
        JSArray result = context.createJSArray();
        result.push(new JSString(value));
        return result;
    }

    public static JSValue toString(JSContext context, JSValue thisArg, JSValue[] args) {
        return localeString(context, thisArg, "toString", JSIntlLocale::getTag);
    }
}
