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

/** The time component widths of an Intl.DateTimeFormat. */
record IntlTimeFields(String dayPeriod, String hour, String minute, String second) {

    static IntlTimeFields read(IntlOptions options) {
        return new IntlTimeFields(options.textWidth(JSPropertyKey.DAY_PERIOD), options.numericWidth(JSPropertyKey.HOUR),
                options.numericWidth(JSPropertyKey.MINUTE), options.numericWidth(JSPropertyKey.SECOND));
    }

    boolean specified() {
        return dayPeriod != null || hour != null || minute != null || second != null;
    }

    /**
     * Add the fields to a skeleton.
     *
     * @param skeleton
     *            the skeleton
     * @param components
     *            the letters that these fields can have
     * @param hourLetter
     *            the letter for the hours of the hour cycle
     */
    void addTo(StringBuilder skeleton, StringBuilder components, char hourLetter) {
        IntlDateFields.add(skeleton, components,
                dayPeriod == null
                        ? null
                        : "long".equals(dayPeriod) ? "BBBB" : "narrow".equals(dayPeriod) ? "BBBBB" : "B",
                "Bb");
        IntlDateFields.add(skeleton, components, IntlDateFields.number(hourLetter, hour), "HhKk");
        IntlDateFields.add(skeleton, components, IntlDateFields.number('m', minute), "m");
        IntlDateFields.add(skeleton, components, IntlDateFields.number('s', second), "s");
    }
}
