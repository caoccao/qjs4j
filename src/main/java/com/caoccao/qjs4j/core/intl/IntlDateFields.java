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

import com.caoccao.qjs4j.core.JSPropertyKey;

/** The date component widths of an Intl.DateTimeFormat. */
record IntlDateFields(String weekday, String era, String year, String month, String day) {

    static IntlDateFields read(IntlOptions options) {
        return new IntlDateFields(options.textWidth(JSPropertyKey.WEEKDAY), options.textWidth(JSPropertyKey.ERA),
                options.numericWidth(JSPropertyKey.YEAR),
                options.choice(JSPropertyKey.MONTH, null, "numeric", "2-digit", "long", "short", "narrow"),
                options.numericWidth(JSPropertyKey.DAY));
    }

    boolean specified() {
        return weekday != null || year != null || month != null || day != null;
    }

    /**
     * Add the fields to a skeleton.
     *
     * @param skeleton
     *            the skeleton
     * @param components
     *            the letters that these fields can have
     */
    void addTo(StringBuilder skeleton, StringBuilder components) {
        add(skeleton, components, text('E', weekday), "Ec");
        add(skeleton, components, text('G', era), "G");
        add(skeleton, components, number('y', year), "yrUG");
        add(skeleton, components,
                "numeric".equals(month) || "2-digit".equals(month) ? number('M', month) : text('M', month), "ML");
        add(skeleton, components, number('d', day), "d");
    }

    static void add(StringBuilder skeleton, StringBuilder components, String field, String letters) {
        if (field != null) {
            skeleton.append(field);
            components.append(letters);
        }
    }

    static String number(char letter, String width) {
        return width == null ? null : "2-digit".equals(width) ? "" + letter + letter : String.valueOf(letter);
    }

    private static String text(char letter, String width) {
        return width == null
                ? null
                : String.valueOf(letter).repeat("long".equals(width) ? 4 : "narrow".equals(width) ? 5 : 3);
    }
}
