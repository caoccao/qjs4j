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
import java.util.Set;

/** The direction in which a language is written, which is that of its script. */
final class TextDirection {
    private static final Set<String> LEFT_TO_RIGHT = Set.of(ScriptData.LEFT_TO_RIGHT.split(" "));
    private static final Set<String> RIGHT_TO_LEFT = Set.of(ScriptData.RIGHT_TO_LEFT.split(" "));

    private TextDirection() {
    }

    /**
     * The direction of a locale (TextDirectionOfLocale of ECMA-402). A locale without a script has the one that its
     * language most likely has in its region.
     *
     * @param locale
     *            the locale
     * @return {@code ltr}, {@code rtl}, or null if CLDR does not know the script or its direction
     */
    static String of(Locale locale) {
        String script = locale.getScript();
        if (script.isEmpty()) {
            script = IntlLikelySubtags.maximize(locale).getScript();
        }
        return RIGHT_TO_LEFT.contains(script) ? "rtl" : LEFT_TO_RIGHT.contains(script) ? "ltr" : null;
    }
}
