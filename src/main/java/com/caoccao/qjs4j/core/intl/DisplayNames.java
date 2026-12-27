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

package com.caoccao.qjs4j.core.intl;

import com.caoccao.qjs4j.core.intl.date.DateLocale;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** The names that a locale has for codes of one type, as Intl.DisplayNames gives them: ICU's LocaleDisplayNames. */
public final class DisplayNames {
    private static final Pattern CALENDAR = Pattern.compile("[a-zA-Z0-9]{3,8}(-[a-zA-Z0-9]{3,8})*");
    private static final Pattern CURRENCY = Pattern.compile("[a-zA-Z]{3}");
    /** The fields of a date with their names in CLDR. */
    private static final Map<String, String> FIELDS = Map.ofEntries(Map.entry("day", "day"),
            Map.entry("dayPeriod", "dayperiod"), Map.entry("era", "era"), Map.entry("hour", "hour"),
            Map.entry("minute", "minute"), Map.entry("month", "month"), Map.entry("quarter", "quarter"),
            Map.entry("second", "second"), Map.entry("timeZoneName", "zone"), Map.entry("weekday", "weekday"),
            Map.entry("weekOfYear", "week"), Map.entry("year", "year"));
    private static final Map<String, String> PATTERNS = LocaleInheritance.table(DisplayNameData.PATTERNS);
    /** The former regions that ICU has the name of a present one for. */
    private static final Map<String, String> PRESENT_REGIONS = Map.ofEntries(Map.entry("AN", "CW"),
            Map.entry("BU", "MM"), Map.entry("CS", "RS"), Map.entry("DD", "DE"), Map.entry("DY", "BJ"),
            Map.entry("FX", "FR"), Map.entry("HV", "BF"), Map.entry("NH", "VU"), Map.entry("RH", "ZW"),
            Map.entry("SU", "RU"), Map.entry("TP", "TL"), Map.entry("UK", "GB"), Map.entry("VD", "VN"),
            Map.entry("YD", "YE"), Map.entry("YU", "RS"), Map.entry("ZR", "CD"));
    private final boolean codeForMissingName;
    private final boolean dialects;
    private final Locale locale;
    private final String style;
    private final String type;

    /**
     * Create the names of a type.
     *
     * @param locale
     *            the locale that the names are for
     * @param type
     *            the option {@code type}
     * @param style
     *            the option {@code style}
     * @param fallback
     *            the option {@code fallback}
     * @param languageDisplay
     *            the option {@code languageDisplay}
     */
    public DisplayNames(Locale locale, String type, String style, String fallback, String languageDisplay) {
        this.locale = locale;
        this.type = type;
        this.style = style;
        codeForMissingName = fallback.equals("code");
        dialects = languageDisplay.equals("dialect");
    }

    /** The name of a calendar, currency, script or the like, or the code or null without one. */
    private String codeOrName(String code, String name) {
        return name == null && codeForMissingName ? code : name;
    }

    private String field(String code) {
        String field = FIELDS.get(requireValid(code, FIELDS.containsKey(code)));
        return DateLocale.fieldName(locale, field + (style.equals("long") ? "" : '-' + style));
    }

    private boolean isShort() {
        return !style.equals("long");
    }

    /**
     * The name of a language with its script, region and variants, such as "British English" or "Serbian (Latin,
     * Montenegro)".
     *
     * @param languageId
     *            the canonical language identifier
     * @return the name, or null if a part of it has none and codes are not wanted
     */
    private String language(LanguageId languageId) {
        String script = languageId.script();
        String region = languageId.region();
        String name = null;
        if (dialects && !(script.isEmpty() && region.isEmpty())) {
            // With both a script and a region, ICU only looks for a name that includes both.
            name = CodeNames.LANGUAGES.find(locale, languageId.withoutVariants(), isShort());
        }
        if (name == null) {
            // ICU has the name of the locale that all others inherit from for no language.
            String language = languageId.language().equals(LanguageId.UNDETERMINED) ? "root" : languageId.language();
            name = codeOrName(language, CodeNames.LANGUAGES.find(locale, language, isShort()));
        } else {
            script = "";
            region = "";
        }
        List<String> additions = new ArrayList<>();
        if (!script.isEmpty()) {
            additions.add(script(script));
        }
        if (!region.isEmpty()) {
            additions.add(region(region));
        }
        String variants = languageId.variants("_").toUpperCase(Locale.ROOT);
        if (!variants.isEmpty()) {
            additions.add(codeOrName(variants, CodeNames.VARIANTS.find(locale, variants)));
        }
        if (name == null || additions.contains(null)) {
            return null;
        }
        if (additions.isEmpty()) {
            return name;
        }
        String[] patterns = LocaleInheritance.find(PATTERNS, locale).split("\t");
        String text = additions.get(0);
        for (String addition : additions.subList(1, additions.size())) {
            text = patterns[1].replace("{0}", text).replace("{1}", addition);
        }
        text = patterns[0].contains("\uFF08")
                ? text.replace('\uFF08', '\uFF3B').replace('\uFF09', '\uFF3D')
                : text.replace('(', '[').replace(')', ']');
        return patterns[0].replace("{0}", name).replace("{1}", text);
    }

    /**
     * The name of a code: Intl.DisplayNames.prototype.of.
     *
     * @param code
     *            the code
     * @return the name, the canonical code without one, or null if that is not wanted
     * @throws IllegalArgumentException
     *             if the code is not valid for the type
     */
    public String of(String code) {
        return switch (type) {
            case "calendar" -> {
                String calendar = requireValid(code, CALENDAR.matcher(code).matches()).toLowerCase(Locale.ROOT);
                yield codeOrName(calendar, CodeNames.CALENDARS.find(locale, switch (calendar) {
                    case "ethioaa" -> "ethiopic-amete-alem";
                    case "gregory" -> "gregorian";
                    default -> calendar;
                }, isShort()));
            }
            case "currency" -> {
                String currency = requireValid(code, CURRENCY.matcher(code).matches()).toUpperCase(Locale.ROOT);
                yield codeOrName(currency, CurrencyData.displayName(locale, currency));
            }
            case "dateTimeField" -> field(code);
            case "language" -> language(IntlLocaleTag.canonicalLanguageId(code));
            case "region" ->
                region(requireValid(code, IntlLocaleTag.isValidRegionSubtag(code)).toUpperCase(Locale.ROOT));
            case "script" -> {
                requireValid(code, IntlLocaleTag.isValidScriptSubtag(code));
                yield script(
                        code.substring(0, 1).toUpperCase(Locale.ROOT) + code.substring(1).toLowerCase(Locale.ROOT));
            }
            default -> throw new IllegalArgumentException(type);
        };
    }

    private String region(String region) {
        String name = CodeNames.REGIONS.find(locale, region, isShort());
        if (name == null && PRESENT_REGIONS.containsKey(region)) {
            name = CodeNames.REGIONS.find(locale, PRESENT_REGIONS.get(region));
        }
        return codeOrName(region, name);
    }

    private String script(String script) {
        return codeOrName(script, CodeNames.SCRIPTS.find(locale, script, isShort()));
    }

    private static String requireValid(String code, boolean valid) {
        if (!valid) {
            throw new IllegalArgumentException(code);
        }
        return code;
    }
}
