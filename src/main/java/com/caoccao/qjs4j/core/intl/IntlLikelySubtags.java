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

import java.util.Locale;

/**
 * The subtags that a language tag most likely has if it leaves them out. CLDR has them for paths of a language, a
 * script and a region, in which an asterisk stands for a subtag that the tag does not have.
 */
public final class IntlLikelySubtags {
    private static final LocaleDataCache<Locale, Locale> MAXIMIZED = new LocaleDataCache<>();

    private IntlLikelySubtags() {
    }

    private static Locale addLikelySubtags(Locale locale) {
        String language = locale.getLanguage();
        String script = locale.getScript().equals("Zzzz") ? "" : locale.getScript();
        String region = locale.getCountry().equals("ZZ") ? "" : locale.getCountry();
        String path = part(language);
        String likely = find(path);
        if (likely == null || !language.isEmpty() && !script.isEmpty() && !region.isEmpty()) {
            return locale;
        }
        if (likely.isEmpty()) {
            path += find(path + '-' + part(script)) == null ? "-*" : '-' + part(script);
            likely = find(path);
        }
        if (likely.isEmpty()) {
            likely = findFirst(path + '-' + part(region), path + "-*", "*-*-" + part(region), "*-*-*");
        }
        String[] subtags = likely.split("-");
        return languageId(language.isEmpty() ? subtags[0] : language, script.isEmpty() ? subtags[1] : script,
                region.isEmpty() ? subtags[2] : region, locale.getVariant());
    }

    /**
     * The likely subtags of a path.
     *
     * @param path
     *            the path
     * @return the subtags, an empty text if only longer paths have some, or null
     */
    private static String find(String path) {
        String paths = LikelySubtagData.paths(path.charAt(0));
        int start = paths.indexOf('\n' + path + '=');
        if (start < 0) {
            return paths.contains('\n' + path + '-') ? "" : null;
        }
        return paths.substring(start + path.length() + 2, paths.indexOf('\n', start + 1));
    }

    /** The likely subtags of the first path that has some. */
    private static String findFirst(String... paths) {
        for (String path : paths) {
            String likely = find(path);
            if (likely != null) {
                return likely;
            }
        }
        throw new IllegalArgumentException(paths[0]);
    }

    private static Locale languageId(String language, String script, String region, String variant) {
        return new Locale.Builder().setLanguage(language).setScript(script).setRegion(region).setVariant(variant)
                .build();
    }

    /**
     * Add the likely subtags to a language tag.
     *
     * @param locale
     *            the language tag
     * @return the language tag with a language, a script and a region, or the same one if CLDR does not know the
     *         language
     */
    public static Locale maximize(Locale locale) {
        return MAXIMIZED.get(locale, IntlLikelySubtags::addLikelySubtags);
    }

    static Locale minimize(Locale locale) {
        Locale maximized = maximize(locale);
        String maxLanguage = maximized.getLanguage();
        String maxScript = maximized.getScript();
        String maxRegion = maximized.getCountry();
        String variant = locale.getVariant();

        // Try language only
        Locale languageOnly = languageId(maxLanguage, "", "", "");
        Locale languageOnlyMax = maximize(languageOnly);
        if (languageOnlyMax.getScript().equals(maxScript) && languageOnlyMax.getCountry().equals(maxRegion)) {
            return languageId(maxLanguage, "", "", variant);
        }

        // Try language-region
        Locale languageRegion = languageId(maxLanguage, "", maxRegion, "");
        Locale languageRegionMax = maximize(languageRegion);
        if (languageRegionMax.getScript().equals(maxScript)) {
            return languageId(maxLanguage, "", maxRegion, variant);
        }

        // Try language-script
        Locale languageScript = languageId(maxLanguage, maxScript, "", "");
        Locale languageScriptMax = maximize(languageScript);
        if (languageScriptMax.getCountry().equals(maxRegion)) {
            return languageId(maxLanguage, maxScript, "", variant);
        }

        // Can't minimize further, return maximized
        return languageId(maxLanguage, maxScript, maxRegion, variant);
    }

    private static String part(String subtag) {
        return subtag.isEmpty() ? "*" : subtag;
    }
}
