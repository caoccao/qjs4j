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

import java.util.*;
import java.util.function.Function;
import java.util.regex.Pattern;

import static com.caoccao.qjs4j.core.intl.IntlBuiltins.canonicalizeLocaleTag;

/** ECMA-402 Intl.Locale construction, accessors and locale information operations. */
final class IntlLocaleBuiltins {
    private static final String EMPTY_TAG = "First argument to Intl.Locale constructor can't be empty or missing";
    /**
     * The time zones of each region (CLDR): a region code, then its zones, one per indented line. A region not listed
     * has {@code Etc/UTC}.
     */
    private static final Map<String, List<String>> REGION_TIME_ZONES = regionTimeZones("""
            US
                America/Adak
                America/Anchorage
                America/Boise
                America/Chicago
                America/Denver
                America/Detroit
                America/Indiana/Indianapolis
                America/Indiana/Knox
                America/Indiana/Marengo
                America/Indiana/Petersburg
                America/Indiana/Tell_City
                America/Indiana/Vevay
                America/Indiana/Vincennes
                America/Indiana/Winamac
                America/Juneau
                America/Kentucky/Louisville
                America/Kentucky/Monticello
                America/Los_Angeles
                America/Menominee
                America/Metlakatla
                America/New_York
                America/Nome
                America/North_Dakota/Beulah
                America/North_Dakota/Center
                America/North_Dakota/New_Salem
                America/Phoenix
                America/Sitka
                America/Yakutat
                Pacific/Honolulu
            GB
                Europe/London
            DE
                Europe/Berlin
                Europe/Busingen
            FR
                Europe/Paris
            JP
                Asia/Tokyo
            CN
                Asia/Shanghai
                Asia/Urumqi
            IN
                Asia/Kolkata
            BR
                America/Araguaina
                America/Bahia
                America/Belem
                America/Boa_Vista
                America/Campo_Grande
                America/Cuiaba
                America/Eirunepe
                America/Fortaleza
                America/Manaus
                America/Noronha
                America/Porto_Velho
                America/Recife
                America/Rio_Branco
                America/Santarem
                America/Sao_Paulo
            AU
                Antarctica/Macquarie
                Australia/Adelaide
                Australia/Brisbane
                Australia/Broken_Hill
                Australia/Darwin
                Australia/Eucla
                Australia/Hobart
                Australia/Lindeman
                Australia/Lord_Howe
                Australia/Melbourne
                Australia/Perth
                Australia/Sydney
            CA
                America/Atikokan
                America/Dawson
                America/Dawson_Creek
                America/Edmonton
                America/Fort_Nelson
                America/Glace_Bay
                America/Goose_Bay
                America/Halifax
                America/Iqaluit
                America/Moncton
                America/Rankin_Inlet
                America/Regina
                America/Resolute
                America/St_Johns
                America/Swift_Current
                America/Toronto
                America/Vancouver
                America/Whitehorse
                America/Winnipeg
                America/Yellowknife
            RU
                Asia/Anadyr
                Asia/Barnaul
                Asia/Chita
                Asia/Irkutsk
                Asia/Kamchatka
                Asia/Khandyga
                Asia/Krasnoyarsk
                Asia/Magadan
                Asia/Novokuznetsk
                Asia/Novosibirsk
                Asia/Omsk
                Asia/Sakhalin
                Asia/Srednekolymsk
                Asia/Tomsk
                Asia/Ust-Nera
                Asia/Vladivostok
                Asia/Yakutsk
                Asia/Yekaterinburg
                Europe/Astrakhan
                Europe/Kaliningrad
                Europe/Kirov
                Europe/Moscow
                Europe/Samara
                Europe/Saratov
                Europe/Ulyanovsk
                Europe/Volgograd
            NZ
                Pacific/Auckland
                Pacific/Chatham
            MX
                America/Bahia_Banderas
                America/Cancun
                America/Chihuahua
                America/Ciudad_Juarez
                America/Hermosillo
                America/Matamoros
                America/Mazatlan
                America/Merida
                America/Mexico_City
                America/Monterrey
                America/Ojinaga
                America/Tijuana
            IT
                Europe/Rome
            ES
                Africa/Ceuta
                Atlantic/Canary
                Europe/Madrid
            KR
                Asia/Seoul
            SE
                Europe/Stockholm
            NO
                Europe/Oslo
            FI
                Europe/Helsinki
            DK
                Europe/Copenhagen
            PL
                Europe/Warsaw
            CZ
                Europe/Prague
            AT
                Europe/Vienna
            CH
                Europe/Zurich
            NL
                Europe/Amsterdam
            BE
                Europe/Brussels
            PT
                Atlantic/Azores
                Atlantic/Madeira
                Europe/Lisbon
            GR
                Europe/Athens
            TR
                Europe/Istanbul
            IE
                Europe/Dublin
            IL
                Asia/Jerusalem
            EG
                Africa/Cairo
            ZA
                Africa/Johannesburg
            NG
                Africa/Lagos
            KE
                Africa/Nairobi
            SG
                Asia/Singapore
            TH
                Asia/Bangkok
            ID
                Asia/Jakarta
                Asia/Jayapura
                Asia/Makassar
                Asia/Pontianak
            PH
                Asia/Manila
            MY
                Asia/Kuala_Lumpur
                Asia/Kuching
            VN
                Asia/Ho_Chi_Minh
            PK
                Asia/Karachi
            BD
                Asia/Dhaka
            AR
                America/Argentina/Buenos_Aires
                America/Argentina/Catamarca
                America/Argentina/Cordoba
                America/Argentina/Jujuy
                America/Argentina/La_Rioja
                America/Argentina/Mendoza
                America/Argentina/Rio_Gallegos
                America/Argentina/Salta
                America/Argentina/San_Juan
                America/Argentina/San_Luis
                America/Argentina/Tucuman
                America/Argentina/Ushuaia
            CL
                America/Punta_Arenas
                America/Santiago
                Pacific/Easter
            CO
                America/Bogota
            PE
                America/Lima
            UA
                Europe/Kyiv
                Europe/Simferopol
            RO
                Europe/Bucharest
            HU
                Europe/Budapest
            AQ
                Antarctica/Casey
                Antarctica/Davis
                Antarctica/DumontDUrville
                Antarctica/Mawson
                Antarctica/McMurdo
                Antarctica/Palmer
                Antarctica/Rothera
                Antarctica/Syowa
                Antarctica/Troll
                Antarctica/Vostok""");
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
            Locale locale = IntlLocaleTag.parseLocaleTag(localeTag);
            IntlLocaleOptions overrides = IntlLocaleOptions.read(options);
            if (overrides == null) {
                return JSUndefined.INSTANCE;
            }

            // Strip Java-added private use for grandfathered tags.
            // Java maps grandfathered tags like "cel-gaulish" to "xtg-x-cel-gaulish"
            // but the x-cel-gaulish part is not from user input and must be removed.
            if (!localeTag.toLowerCase(Locale.ROOT).contains("-x-") && locale.getExtension('x') != null) {
                locale = new Locale.Builder().setLocale(locale).setExtension('x', null).build();
            }

            // Apply language/script/region/variants overrides from options
            Locale.Builder builder = new Locale.Builder().setLocale(locale);
            overrides.applyLanguageId(builder);
            Map<String, String> extensions = new TreeMap<>(
                    IntlLocaleTag.parseUnicodeExtensions(locale.toLanguageTag()));
            overrides.applyExtensions(builder, extensions);
            locale = builder.build();
            String rawTag = locale.toLanguageTag();
            // Java omits "und" prefix for undetermined language with only extensions/private-use
            if (locale.getLanguage().isEmpty() && rawTag.startsWith("x-")) {
                rawTag = "und-" + rawTag;
            }
            String tag = canonicalizeLocaleTag(rawTag);

            // Compute final values for the JSIntlLocale fields from the merged extensions
            String calendar = localeOption(extensions, "ca", null);
            String caseFirst = localeOption(extensions, "kf", "");
            String collation = localeOption(extensions, "co", null);
            String firstDayOfWeek = localeOption(extensions, "fw", "");
            String hourCycle = localeOption(extensions, "hc", null);
            String numberingSystem = localeOption(extensions, "nu", null);
            String finalKn = extensions.get("kn");
            boolean numericSet = finalKn != null;
            boolean numeric = "true".equals(finalKn) || (finalKn != null && finalKn.isEmpty());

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

    /**
     * Get the default first day of the week for a locale. Returns 1-7 (1=Monday through 7=Sunday).
     */
    private static int getLocaleDefaultFirstDay(Locale locale) {
        // Java's Calendar.getFirstDayOfWeek() returns Calendar.SUNDAY=1 through Calendar.SATURDAY=7
        int javaFirstDay = Calendar.getInstance(locale).getFirstDayOfWeek();
        // Convert Java's numbering (Sun=1..Sat=7) to ISO (Mon=1..Sun=7)
        if (javaFirstDay == Calendar.SUNDAY) {
            return 7;
        }
        return javaFirstDay - 1;
    }

    /**
     * Get timezone IDs for a given ISO 3166 region code.
     */
    private static List<String> getTimeZonesForRegion(String region) {
        return REGION_TIME_ZONES.getOrDefault(region, List.of("Etc/UTC"));
    }

    static JSValue localeGetCalendars(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSIntlLocale intlLocale)) {
            return BuiltinErrors.incompatibleReceiver(context, "Intl.Locale.prototype.getCalendars", thisArg);
        }
        String value = intlLocale.getCalendar();
        if (value != null && !value.isEmpty()) {
            return singleStringArray(context, value);
        }
        JSArray result = context.createJSArray();
        for (String calendar : DateLocale.calendars(preferredRegion(intlLocale.getLocale()))) {
            result.push(new JSString(calendar));
        }
        return result;
    }

    static JSValue localeGetCollations(JSContext context, JSValue thisArg, JSValue[] args) {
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

    static JSValue localeGetHourCycles(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSIntlLocale intlLocale)) {
            return BuiltinErrors.incompatibleReceiver(context, "Intl.Locale.prototype.getHourCycles", thisArg);
        }
        String value = intlLocale.getHourCycle();
        if (value == null || value.isEmpty()) {
            Locale locale = intlLocale.getLocale();
            value = DateLocale.hourCycle(locale.getLanguage(), preferredRegion(locale));
        }
        return singleStringArray(context, value);
    }

    static JSValue localeGetNumberingSystems(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSIntlLocale intlLocale)) {
            return BuiltinErrors.incompatibleReceiver(context, "Intl.Locale.prototype.getNumberingSystems", thisArg);
        }
        String value = intlLocale.getNumberingSystem();
        return singleStringArray(context, value == null || value.isEmpty() ? "latn" : value);
    }

    static JSValue localeGetNumeric(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSIntlLocale intlLocale)) {
            return BuiltinErrors.incompatibleReceiver(context, "Intl.Locale.prototype.numeric", thisArg);
        }
        return intlLocale.isNumericSet() ? JSBoolean.valueOf(intlLocale.getNumeric()) : JSBoolean.FALSE;
    }

    static JSValue localeGetTextInfo(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSIntlLocale intlLocale)) {
            return BuiltinErrors.incompatibleReceiver(context, "Intl.Locale.prototype.getTextInfo", thisArg);
        }
        JSObject result = context.createJSObject();
        // Determine text direction based on locale's script or language
        String direction = "ltr";
        String lang = intlLocale.getLanguage();
        String script = intlLocale.getScript();
        if ("Arab".equals(script) || "Hebr".equals(script) || "Thaa".equals(script) || "Syrc".equals(script)) {
            direction = "rtl";
        } else if ("ar".equals(lang) || "he".equals(lang) || "fa".equals(lang) || "ur".equals(lang) || "yi".equals(lang)
                || "ps".equals(lang) || "sd".equals(lang) || "ckb".equals(lang)) {
            direction = "rtl";
        }
        result.createDataProperty(JSPropertyKey.DIRECTION, new JSString(direction));
        return result;
    }

    static JSValue localeGetTimeZones(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSIntlLocale intlLocale)) {
            return BuiltinErrors.incompatibleReceiver(context, "Intl.Locale.prototype.getTimeZones", thisArg);
        }
        String region = intlLocale.getRegion();
        if (region == null || region.isEmpty()) {
            return JSUndefined.INSTANCE;
        }
        JSArray result = context.createJSArray();
        List<String> zones = getTimeZonesForRegion(region.toUpperCase(Locale.ROOT));
        for (String zone : zones) {
            result.push(new JSString(zone));
        }
        return result;
    }

    static JSValue localeGetWeekInfo(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSIntlLocale intlLocale)) {
            return BuiltinErrors.incompatibleReceiver(context, "Intl.Locale.prototype.getWeekInfo", thisArg);
        }
        JSObject result = context.createJSObject();

        // Determine firstDay from fw extension or locale default
        int firstDay = firstDayOfWeekToNumber(intlLocale.getFirstDayOfWeek());
        if (firstDay < 1) {
            firstDay = getLocaleDefaultFirstDay(intlLocale.getLocale());
        }
        result.createDataProperty(JSPropertyKey.FIRST_DAY, JSNumber.of(firstDay));

        // Weekend days: default Sat-Sun (6, 7) for most locales
        JSArray weekend = context.createJSArray();
        weekend.push(JSNumber.of(6));
        weekend.push(JSNumber.of(7));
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

    /**
     * RegionPreference of ECMA-402: the region of the extension rg, or else the one of the locale, of the extension sd
     * or of most people who speak the language.
     */
    private static String preferredRegion(Locale locale) {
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

    private static Map<String, List<String>> regionTimeZones(String lines) {
        Map<String, List<String>> table = new HashMap<>();
        List<String> zones = null;
        for (String line : lines.split("\n")) {
            if (line.startsWith(" ")) {
                zones.add(line.trim());
            } else {
                zones = new ArrayList<>();
                table.put(line.trim(), zones);
            }
        }
        table.replaceAll((region, regionZones) -> regionZones.stream().sorted().toList());
        return Map.copyOf(table);
    }

    private static JSArray singleStringArray(JSContext context, String value) {
        JSArray result = context.createJSArray();
        result.push(new JSString(value));
        return result;
    }

}
