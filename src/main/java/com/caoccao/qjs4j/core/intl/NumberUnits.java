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

import java.util.Locale;

/** Numbers with a unit. */
final class NumberUnits {
    private NumberUnits() {
    }

    /**
     * Write the unit next to a number.
     *
     * @param number
     *            the formatted number
     * @param unit
     *            the identifier of the unit
     * @param unitDisplay
     *            long, short or narrow, or null for short
     * @param locale
     *            the locale
     * @return the number with its unit
     */
    static String format(String number, String unit, String unitDisplay, Locale locale) {
        if ("percent".equals(unit)) {
            return number + "%";
        }
        String display = unitDisplay != null ? unitDisplay : "short";
        String englishUnit = IntlDurationUnitFormat.formatEnglishTimeUnit(number, unit, display, locale);
        if (englishUnit != null) {
            return englishUnit;
        }
        if (!"kilometer-per-hour".equals(unit)) {
            return number + " " + unit;
        }
        String languageTag = locale.toLanguageTag();
        if (languageTag.startsWith("de")) {
            if ("long".equals(display)) {
                return number + " Kilometer pro Stunde";
            }
            return number + " km/h";
        }
        if (languageTag.startsWith("ja")) {
            if ("long".equals(display)) {
                return "時速 " + number + " キロメートル";
            }
            if ("narrow".equals(display)) {
                return number + "km/h";
            }
            return number + " km/h";
        }
        if (languageTag.startsWith("ko")) {
            if ("long".equals(display)) {
                return "시속 " + number + "킬로미터";
            }
            return number + "km/h";
        }
        if (languageTag.startsWith("zh-TW")) {
            if ("long".equals(display)) {
                return "每小時 " + number + " 公里";
            }
            if ("narrow".equals(display)) {
                return number + "公里/小時";
            }
            return number + " 公里/小時";
        }
        if ("long".equals(display)) {
            return number + " kilometers per hour";
        }
        if ("narrow".equals(display)) {
            return number + "km/h";
        }
        return number + " km/h";
    }
}
