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

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * The language, script, region and variants at the beginning of a locale identifier. They are replaced as ICU does it
 * where CLDR has others for them now.
 */
final class LanguageId {
    /** What stands for no language. */
    static final String UNDETERMINED = "und";
    private String language;
    private String region = "";
    private String script = "";
    /** The variants in the order that they have in a canonical locale identifier. */
    private final TreeSet<String> variants = new TreeSet<>();

    /**
     * Read a valid language identifier.
     *
     * @param subtags
     *            its subtags
     */
    LanguageId(List<String> subtags) {
        language = subtags.get(0).toLowerCase(Locale.ROOT);
        for (String subtag : subtags.subList(1, subtags.size())) {
            if (IntlLocaleTag.isValidScriptSubtag(subtag)) {
                script = subtag.substring(0, 1).toUpperCase(Locale.ROOT) + subtag.substring(1).toLowerCase(Locale.ROOT);
            } else if (IntlLocaleTag.isValidRegionSubtag(subtag)) {
                region = subtag.toUpperCase(Locale.ROOT);
            } else {
                variants.add(subtag.toLowerCase(Locale.ROOT));
            }
        }
    }

    /** Replace everything that CLDR has something else for. */
    void canonicalize() {
        boolean replaced;
        do {
            // A replacement can be replaced, too, and can make another one possible.
            replaced = replaceLanguage() || replaceRegion() || replaceScript() || replaceVariant();
        } while (replaced);
    }

    String language() {
        return language;
    }

    String region() {
        return region;
    }

    /** Take the parts that are not null. */
    void replace(String newLanguage, String newScript, String newRegion, String newVariants) {
        LanguageId other = new LanguageId(Stream.of(newLanguage == null ? language : newLanguage, newScript, newRegion)
                .filter(Objects::nonNull).toList());
        language = other.language;
        script = newScript == null ? script : other.script;
        region = newRegion == null ? region : other.region;
        if (newVariants != null) {
            variants.clear();
            variants.addAll(List.of(newVariants.toLowerCase(Locale.ROOT).split("-")));
        }
    }

    private boolean replaceLanguage() {
        return !region.isEmpty() && replaceLanguage(language + '-' + region.toLowerCase(Locale.ROOT), true, null)
                || replaceLanguageOfVariant(language) || replaceLanguage(language, false, null)
                || replaceLanguageOfVariant(UNDETERMINED);
    }

    /**
     * Replace the language.
     *
     * @param key
     *            what CLDR can have a replacement for
     * @param withRegion
     *            whether that includes the region
     * @param variant
     *            the variant that it includes, or null
     * @return whether there is a replacement
     */
    private boolean replaceLanguage(String key, boolean withRegion, String variant) {
        String replacement = IntlLocaleAliases.language(key);
        if (replacement == null) {
            return false;
        }
        LanguageId other = new LanguageId(Arrays.asList(replacement.split("-")));
        if (!other.language.equals(UNDETERMINED)) {
            language = other.language;
        }
        if (script.isEmpty()) {
            script = other.script;
        }
        if (withRegion || region.isEmpty()) {
            region = other.region;
        }
        if (variant != null) {
            variants.remove(variant);
        }
        return true;
    }

    private boolean replaceLanguageOfVariant(String language) {
        for (String variant : variants) {
            if (replaceLanguage(language + '-' + variant, false, variant)) {
                return true;
            }
        }
        return false;
    }

    private boolean replaceRegion() {
        List<String> regions = IntlLocaleAliases.regions(region);
        if (regions.isEmpty()) {
            return false;
        }
        region = regions.get(0);
        if (regions.size() > 1) {
            // The region where most people speak the language, if it is one of them.
            String likely = IntlLikelySubtags.maximize(new Locale.Builder()
                    .setLanguage(language.equals(UNDETERMINED) ? "" : language).setScript(script).build()).getCountry();
            if (regions.contains(likely)) {
                region = likely;
            }
        }
        return true;
    }

    private boolean replaceScript() {
        String replacement = IntlLocaleAliases.script(script);
        if (replacement == null) {
            return false;
        }
        script = replacement;
        return true;
    }

    private boolean replaceVariant() {
        for (String variant : variants) {
            String replacement = IntlLocaleAliases.variant(variant);
            if (replacement != null) {
                variants.remove(variant);
                variants.add(replacement);
                if (variant.equals("heploc")) {
                    // The replacement stands for both variants of the Hepburn romanization.
                    variants.remove("hepburn");
                }
                return true;
            }
        }
        return false;
    }

    String script() {
        return script;
    }

    @Override
    public String toString() {
        return variants.isEmpty() ? withoutVariants() : withoutVariants() + '-' + variants("-");
    }

    /** The variants in the order that they have in a canonical locale identifier, joined with a separator. */
    String variants(String separator) {
        return String.join(separator, variants);
    }

    /** The language, the script and the region. */
    String withoutVariants() {
        return language + (script.isEmpty() ? "" : '-' + script) + (region.isEmpty() ? "" : '-' + region);
    }
}
