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

import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/** Intl.Locale option overrides, read before applying them to the input tag. */
record IntlLocaleOptions(String language, String script, String region, String variants, String calendar,
        String collation, String firstDayOfWeek, String hourCycle, String caseFirst, Boolean numeric,
        String numberingSystem) {

    /** What V8 calls the caller in the errors of the options that are one of a few words. */
    private static final String SERVICE = "locale";
    private static final Pattern LEGACY_TYPE_PATTERN = Pattern.compile("[A-Za-z0-9]+([-_/][A-Za-z0-9]+)*");

    /**
     * Read the options of Intl.Locale in the order of ApplyOptionsToTag and MakeLocaleRecord. Each is checked before
     * the next is read.
     *
     * @param options
     *            the options
     * @return the options; null with an exception pending
     * @throws IllegalArgumentException
     *             if an option cannot be part of a locale. An extension only ends the reading when ICU has no such
     *             value in any of its formats; the other ones are an error once all options have been read.
     */
    static IntlLocaleOptions read(IntlOptions options) {
        options = new IntlOptions(options.context(), options.object(), SERVICE);
        String language = subtag(options, JSPropertyKey.LANGUAGE, IntlLocaleTag::isValidLanguageSubtag);
        String script = subtag(options, JSPropertyKey.SCRIPT, IntlLocaleTag::isValidScriptSubtag);
        String region = subtag(options, JSPropertyKey.REGION, IntlLocaleTag::isValidRegionSubtag);
        String variants = subtag(options, JSPropertyKey.VARIANTS, IntlLocaleTag::isValidVariantsSubtag);
        String calendar = subtag(options, JSPropertyKey.CALENDAR, IntlLocaleOptions::isLegacyType);
        String collation = subtag(options, JSPropertyKey.COLLATION, IntlLocaleOptions::isLegacyType);
        String firstDayOfWeek = subtag(options, JSPropertyKey.FIRST_DAY_OF_WEEK, IntlLocaleOptions::isLegacyType);
        String hourCycle = options.choice(JSPropertyKey.HOUR_CYCLE, null, "h11", "h12", "h23", "h24");
        String caseFirst = options.choice(JSPropertyKey.CASE_FIRST, null, "upper", "lower", "false");
        Boolean numeric = options.logical(JSPropertyKey.NUMERIC);
        String numberingSystem = subtag(options, JSPropertyKey.NUMBERING_SYSTEM, IntlLocaleOptions::isLegacyType);
        if (options.context().hasPendingException()) {
            return null;
        }
        for (String type : new String[]{calendar, collation,
                firstDayOfWeek == null ? null : weekdayToString(firstDayOfWeek), numberingSystem}) {
            if (type != null && !isUnicodeType(type)) {
                throw new IllegalArgumentException("Invalid " + type);
            }
        }
        return new IntlLocaleOptions(language, script, region, variants, calendar, collation,
                firstDayOfWeek == null ? null : weekdayToString(firstDayOfWeek), hourCycle, caseFirst, numeric,
                numberingSystem);
    }

    private static boolean isLegacyType(String value) {
        return LEGACY_TYPE_PATTERN.matcher(value).matches();
    }

    private static boolean isUnicodeType(String value) {
        return IntlFormatOptions.UNICODE_TYPE_PATTERN.matcher(value).matches();
    }

    private static String subtag(IntlOptions options, JSPropertyKey key, Predicate<String> valid) {
        String value = options.string(key);
        if (value != null && !valid.test(value)) {
            throw new IllegalArgumentException("Invalid " + key.toPropertyString());
        }
        return value;
    }

    void applyLanguageId(Locale.Builder builder) {
        if (language != null) {
            builder.setLanguage(language);
        }
        if (script != null) {
            builder.setScript(script);
        }
        if (region != null) {
            builder.setRegion(region);
        }
        if (variants != null) {
            builder.setVariant(variants);
        }
    }

    void applyExtensions(Locale.Builder builder, Map<String, String> extensions) {
        put(extensions, "ca", calendar);
        put(extensions, "co", collation);
        put(extensions, "fw", firstDayOfWeek);
        put(extensions, "hc", hourCycle);
        put(extensions, "kf", caseFirst);
        put(extensions, "kn", numeric == null ? null : numeric.toString());
        put(extensions, "nu", numberingSystem);
        extensions.computeIfPresent("ca", (key, value) -> IntlBuiltins.canonicalizeCalendar(value));

        StringJoiner fields = new StringJoiner("-");
        String attributes = extensions.remove("_attr");
        if (attributes != null && !attributes.isEmpty()) {
            fields.add(attributes);
        }
        for (Map.Entry<String, String> entry : extensions.entrySet()) {
            fields.add(entry.getKey());
            String value = entry.getValue();
            if (!value.isEmpty() && !value.equals("true")) {
                fields.add(value);
            }
        }
        if (fields.length() > 0) {
            builder.setExtension('u', fields.toString());
        }
    }

    private static void put(Map<String, String> extensions, String key, String value) {
        if (value != null) {
            extensions.put(key, value);
        }
    }

    private static String weekdayToString(String value) {
        return switch (value) {
            case "0", "7" -> "sun";
            case "1" -> "mon";
            case "2" -> "tue";
            case "3" -> "wed";
            case "4" -> "thu";
            case "5" -> "fri";
            case "6" -> "sat";
            default -> value;
        };
    }
}
