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

import java.util.*;

import static com.caoccao.qjs4j.core.intl.IntlBuiltins.*;

/** Intl.Collator construction, locale options and bound comparison. */
final class IntlCollatorBuiltins {
    /**
     * Check if a collation value is valid/supported.
     */
    private static final Set<String> VALID_COLLATION_TYPES = Set.of("big5han", "compat", "dict", "direct", "ducet",
            "emoji", "eor", "gb2312", "phonebk", "phonetic", "pinyin", "reformed", "searchjl", "stroke", "trad",
            "unihan", "zhuyin");

    private IntlCollatorBuiltins() {
    }

    /**
     * Build resolved locale tag including applied unicode extensions. Extension keys are only included when the
     * resolved value matches the original unicode extension value. Sorted alphabetically per BCP 47.
     */
    private static String buildResolvedLocaleTag(Locale baseLocale, String collation, boolean numeric, String caseFirst,
            Map<String, String> unicodeExtensions) {
        StringBuilder tag = new StringBuilder(IntlLocaleTag.stripUnicodeExtensions(baseLocale).toLanguageTag());
        int baseLength = tag.length();
        appendMatchingExtension(tag, baseLength, "co", collation, unicodeExtensions.get("co"));
        appendMatchingExtension(tag, baseLength, "kf", caseFirst, unicodeExtensions.get("kf"));
        if (numeric && unicodeExtensions.containsKey("kn") && !"false".equals(unicodeExtensions.get("kn"))) {
            tag.append(tag.length() == baseLength ? "-u-kn" : "-kn");
        }
        return tag.toString();
    }

    static JSValue collatorCompare(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSIntlCollator collator)) {
            return BuiltinErrors.incompatibleReceiver(context, "Intl.Collator.prototype.compare", thisArg);
        }
        String left = JSTypeConversions.toJavaString(context, JSValue.argumentOrUndefined(args, 0));
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        String right = JSTypeConversions.toJavaString(context, JSValue.argumentOrUndefined(args, 1));
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        return JSNumber.of(collator.compare(left, right));
    }

    /**
     * Getter for Intl.Collator.prototype.compare. Per ECMA-402 §10.3.3, this is an accessor property that returns a
     * bound compare function.
     */
    static JSValue collatorCompareGetter(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSIntlCollator collator)) {
            return BuiltinErrors.incompatibleReceiver(context, "get Intl.Collator.prototype.compare", thisArg);
        }
        // Return the cached bound compare function, creating it on first access
        return collator.getOrCreateBoundFunction(context, 2, IntlCollatorBuiltins::collatorCompare);
    }

    static JSValue createCollator(JSContext context, JSObject prototype, JSValue[] args, String service) {
        IntlFormatOptions.ConstructorLocale constructor = IntlFormatOptions.ConstructorLocale.resolve(context,
                prototype, args, "Collator");
        if (constructor == null) {
            return JSUndefined.INSTANCE;
        }
        IntlOptions options = IntlOptions.coerce(context, JSValue.argumentOrUndefined(args, 1), service);
        if (options == null) {
            return JSUndefined.INSTANCE;
        }
        String usage = options.choice(JSPropertyKey.USAGE, "sort", "sort", "search");
        options.localeMatcher();
        String optionCollation = options.unicodeType(JSPropertyKey.COLLATION);
        Boolean numericOption = options.logical(JSPropertyKey.NUMERIC);
        String caseFirst = options.choice(JSPropertyKey.CASE_FIRST, null, "upper", "lower", "false");
        String sensitivity = options.choice(JSPropertyKey.SENSITIVITY, null, "base", "accent", "case", "variant");
        Boolean ignorePunctuationOption = options.logical(JSPropertyKey.IGNORE_PUNCTUATION);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }

        Locale locale = constructor.locale();
        String language = locale.getLanguage();
        // Unicode extension keys of the locale tag (e.g. en-u-kn-true-co-phonebk) are defaults for the options.
        Map<String, String> unicodeExtensions = IntlLocaleTag.parseUnicodeExtensions(locale.toLanguageTag());
        String extensionCollation = unicodeExtensions.get("co");
        String collation = supportedCollation(language, optionCollation)
                ? optionCollation
                : supportedCollation(language, extensionCollation) ? extensionCollation : "default";
        boolean numeric = numericOption != null
                ? numericOption
                : unicodeExtensions.containsKey("kn") && !"false".equals(unicodeExtensions.get("kn"));
        if (caseFirst == null) {
            String extension = unicodeExtensions.get("kf");
            // CLDR's Danish tailoring orders uppercase first, and ICU reports that as the resolved default.
            caseFirst = "upper".equals(extension) || "lower".equals(extension) || "false".equals(extension)
                    ? extension
                    : "da".equals(language) ? "upper" : "false";
        }
        if (sensitivity == null) {
            sensitivity = "search".equals(usage) ? "base" : "variant";
        }
        // Punctuation is ignored by default in Thai only.
        boolean ignorePunctuation = ignorePunctuationOption != null ? ignorePunctuationOption : "th".equals(language);

        Locale resolvedLocale = IntlLocaleTag.stripUnicodeExtensions(locale);
        String resolvedLocaleTag = buildResolvedLocaleTag(locale, collation, numeric, caseFirst, unicodeExtensions);
        JSIntlCollator collator = new JSIntlCollator(context, resolvedLocale, sensitivity, usage, collation, numeric,
                caseFirst, ignorePunctuation, resolvedLocaleTag);
        return constructor.finish(collator);
    }

    /**
     * Check if a collation type is supported for a given locale language. Based on CLDR data for common locale-specific
     * collation types.
     */
    private static boolean supportedCollation(String language, String collation) {
        if (collation == null || !VALID_COLLATION_TYPES.contains(collation)) {
            return false;
        }
        return switch (language) {
            case "de" -> "phonebk".equals(collation) || "eor".equals(collation);
            case "es" -> "trad".equals(collation) || "eor".equals(collation);
            case "zh" -> "pinyin".equals(collation) || "stroke".equals(collation) || "zhuyin".equals(collation)
                    || "big5han".equals(collation) || "gb2312".equals(collation) || "unihan".equals(collation);
            case "ja", "ko" -> "unihan".equals(collation) || "searchjl".equals(collation);
            case "si" -> "dict".equals(collation);
            case "sv" -> "reformed".equals(collation);
            case "en" -> "ducet".equals(collation) || "emoji".equals(collation) || "eor".equals(collation);
            case "ln" -> "phonetic".equals(collation);
            case "hi" -> "direct".equals(collation);
            default -> false;
        };
    }
}
