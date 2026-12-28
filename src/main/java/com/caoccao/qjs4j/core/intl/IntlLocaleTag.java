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

import com.caoccao.qjs4j.utils.Ascii;

import java.util.*;

/** BCP 47 and Unicode locale identifier validation, alias resolution and extension parsing for Intl. */
public final class IntlLocaleTag {
    private IntlLocaleTag() {
    }

    private static String canonicalizeExtension(String[] parts, int start, int end) {
        StringJoiner result = new StringJoiner("-");
        String singleton = parts[start++];
        result.add(singleton);
        boolean transform = singleton.equals("t");
        if (!transform && !singleton.equals("u")) {
            while (start < end) {
                result.add(parts[start++]);
            }
            return result.toString();
        }
        int fieldStart = start;
        while (fieldStart < end
                && !(transform ? isTransformFieldKey(parts[fieldStart]) : parts[fieldStart].length() == 2)) {
            fieldStart++;
        }
        List<String> beforeFields = Arrays.asList(parts).subList(start, fieldStart);
        if (transform && !beforeFields.isEmpty()) {
            LanguageId source = new LanguageId(beforeFields);
            source.canonicalize();
            result.add(source.toString().toLowerCase(Locale.ROOT));
        } else {
            new TreeSet<>(beforeFields).forEach(result::add);
        }
        if (transform) {
            transformFields(parts, fieldStart, end).stream().sorted().forEach(field -> {
                String key = field.substring(0, 2);
                result.add(key).add(IntlLocaleAliases.value(key, field.substring(3)));
            });
            return result.toString();
        }
        Map<String, String> fields = new TreeMap<>();
        readFields(parts, fieldStart, end, fields);
        fields.forEach((key, value) -> {
            String canonical = IntlLocaleAliases.value(key, value);
            result.add(key);
            if (!canonical.isEmpty() && !canonical.equals("true")) {
                result.add(canonical);
            }
        });
        return result.toString();
    }

    /**
     * The canonical form of a locale identifier: CanonicalizeUnicodeLocaleId of ECMA-402.
     *
     * @param localeTag
     *            the locale identifier
     * @return the canonical form, with the present codes of withdrawn languages and regions, and with the variants,
     *         extensions and their fields in alphabetical order
     * @throws IllegalArgumentException
     *             if the locale identifier is not valid
     */
    static String canonicalizeLocaleTag(String localeTag) {
        validate(localeTag);
        String[] parts = localeTag.toLowerCase(Locale.ROOT).split("-");
        int end = endOfLanguageId(parts, 0, parts.length, localeTag, false);
        LanguageId languageId = new LanguageId(Arrays.asList(parts).subList(0, end));
        languageId.canonicalize();
        StringBuilder result = new StringBuilder(languageId.toString());
        Map<String, String> extensions = new TreeMap<>();
        while (end < parts.length && !parts[end].equals("x")) {
            int start = end;
            end = endOfExtension(parts, start + 1);
            extensions.put(parts[start], canonicalizeExtension(parts, start, end));
        }
        for (String extension : extensions.values()) {
            result.append('-').append(extension);
        }
        // The private use subtags are always the last ones.
        for (; end < parts.length; end++) {
            result.append('-').append(parts[end]);
        }
        return result.toString();
    }

    /**
     * The canonical form of a language identifier.
     *
     * @param tag
     *            the language identifier
     * @return the canonical form
     * @throws IllegalArgumentException
     *             if the language identifier is not valid or has an extension
     */
    static LanguageId canonicalLanguageId(String tag) {
        validate(tag);
        String[] parts = tag.split("-");
        if (endOfLanguageId(parts, 0, parts.length, tag, false) < parts.length) {
            throw new IllegalArgumentException("Invalid language: " + tag);
        }
        LanguageId languageId = new LanguageId(Arrays.asList(parts));
        languageId.canonicalize();
        return languageId;
    }

    private static int endOfExtension(String[] parts, int start) {
        while (start < parts.length && parts[start].length() > 1) {
            start++;
        }
        return start;
    }

    /** Scan script, region and variants following a language subtag in a language identifier. */
    private static int endOfLanguageId(String[] parts, int language, int end, String tag, boolean transform) {
        int i = language + 1;
        if (i < end && isValidScriptSubtag(parts[i])) {
            i++;
            if (transform && i < end && isValidScriptSubtag(parts[i])) {
                throw new IllegalArgumentException("Invalid language tag: duplicate script in tlang: " + tag);
            }
        }
        if (i < end && isValidRegionSubtag(parts[i])) {
            i++;
        }
        if (i < end && hasVariantShape(parts[i])) {
            Set<String> variants = new HashSet<>();
            do {
                String variant = parts[i++].toLowerCase(Locale.ROOT);
                if (!variants.add(variant)) {
                    String detail = transform ? "duplicate variant in tlang" : "duplicate variant '" + variant + "'";
                    throw new IllegalArgumentException("Invalid language tag: " + detail + ": " + tag);
                }
            } while (i < end && hasVariantShape(parts[i]));
        }
        return i;
    }

    private static int extensionOffset(String tag, int from) {
        for (int i = tag.indexOf('-', from); i >= 0; i = tag.indexOf('-', i + 1)) {
            if (i + 2 == tag.length() || i + 2 < tag.length() && tag.charAt(i + 2) == '-') {
                return i;
            }
        }
        return tag.length();
    }

    /**
     * Get the extension suffix of a locale tag (everything from the first singleton onward), including the leading
     * hyphen. Returns "" if no extensions.
     */
    static String getExtensionSuffix(String tag) {
        return tag.substring(extensionOffset(tag, 0));
    }

    private static boolean hasVariantShape(String subtag) {
        int length = subtag.length();
        return length >= 5 && length <= 8 || length == 4 && Ascii.isDigit(subtag.charAt(0));
    }

    private static boolean isAsciiAlpha(String subtag) {
        for (int i = 0; i < subtag.length(); i++) {
            char character = subtag.charAt(i);
            if (!(character >= 'a' && character <= 'z' || character >= 'A' && character <= 'Z')) {
                return false;
            }
        }
        return true;
    }

    private static boolean isAsciiAlphanumeric(String subtag) {
        for (int i = 0; i < subtag.length(); i++) {
            if (!Ascii.isLetterOrDigit(subtag.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Check if a string is a transform extension field key (2 chars: letter/digit + letter/digit).
     */
    private static boolean isTransformFieldKey(String key) {
        if (key.length() != 2) {
            return false;
        }
        char first = key.charAt(0);
        char second = key.charAt(1);
        // BCP 47 / UTS 35: tkey = alpha digit
        return Ascii.isLetter(first) && Ascii.isDigit(second);
    }

    /**
     * Validate language subtag: unicode_language_subtag = alpha{2,3} | alpha{5,8}
     */
    static boolean isValidLanguageSubtag(String language) {
        return language != null && language.length() >= 2 && language.length() <= 8 && language.length() != 4
                && isAsciiAlpha(language);
    }

    /**
     * Validate region subtag: unicode_region_subtag = alpha{2} | digit{3}
     */
    static boolean isValidRegionSubtag(String region) {
        if (region == null || region.isEmpty()) {
            return false;
        }
        int length = region.length();
        if (length == 2) {
            return Ascii.isLetter(region.charAt(0)) && Ascii.isLetter(region.charAt(1));
        }
        if (length == 3) {
            return Ascii.isDigit(region.charAt(0)) && Ascii.isDigit(region.charAt(1))
                    && Ascii.isDigit(region.charAt(2));
        }
        return false;
    }

    /**
     * Validate script subtag: unicode_script_subtag = alpha{4}
     */
    static boolean isValidScriptSubtag(String script) {
        return script != null && script.length() == 4 && isAsciiAlpha(script);
    }

    /**
     * Validate variants subtag: each variant is (alphanum{5,8} | digit alphanum{3}), separated by hyphens. No
     * duplicates (case-insensitive).
     */
    static boolean isValidVariantsSubtag(String variants) {
        if (variants == null || variants.isEmpty()) {
            return false;
        }
        Set<String> seen = new HashSet<>();
        for (String part : variants.split("-", -1)) {
            if (!hasVariantShape(part) || !seen.add(part.toLowerCase(Locale.ROOT))) {
                return false;
            }
            for (int i = 0; i < part.length(); i++) {
                if (!Ascii.isLetterOrDigit(part.charAt(i))) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * Parse Unicode extension keys and attributes from a BCP 47 locale tag. Attributes (3-8 alphanum subtags before any
     * 2-char key) are stored under the special key "_attr" as a sorted hyphen-separated string.
     */
    static Map<String, String> parseUnicodeExtensions(String localeTag) {
        Map<String, String> extensions = new HashMap<>();
        if (localeTag == null) {
            return extensions;
        }
        String[] parts = localeTag.toLowerCase(Locale.ROOT).split("-");
        for (int i = 1; i < parts.length; i++) {
            if ("x".equals(parts[i])) {
                break;
            }
            if ("u".equals(parts[i])) {
                int end = endOfExtension(parts, ++i);
                int start = i;
                while (i < end && parts[i].length() != 2) {
                    i++;
                }
                if (i > start) {
                    Arrays.sort(parts, start, i);
                    extensions.put("_attr", String.join("-", Arrays.asList(parts).subList(start, i)));
                }
                readFields(parts, i, end, extensions);
                break;
            }
        }
        return extensions;
    }

    /** Read the fields of the extension u. If one is there twice, only the first one counts. */
    private static void readFields(String[] parts, int start, int end, Map<String, String> fields) {
        while (start < end) {
            String key = parts[start++];
            StringJoiner value = new StringJoiner("-");
            while (start < end && parts[start].length() != 2) {
                value.add(parts[start++]);
            }
            fields.putIfAbsent(key, value.toString());
        }
    }

    /**
     * Strip all extensions (-u-..., -x-..., etc.) from a locale tag, returning just the language-script-region-variant
     * part.
     */
    public static String stripExtensions(String tag) {
        if (tag.length() == 1 || tag.length() > 1 && tag.charAt(1) == '-') {
            return "";
        }
        return tag.substring(0, extensionOffset(tag, 0));
    }

    /**
     * Strip unicode extension subtags from a locale tag.
     */
    static Locale stripUnicodeExtensions(Locale locale) {
        String tag = locale.toLanguageTag();
        String stripped = stripUnicodeExtensions(tag);
        return stripped.length() == tag.length() ? locale : Locale.forLanguageTag(stripped);
    }

    static String stripUnicodeExtensions(String tag) {
        int start = tag.indexOf("-u-");
        int privateUse = tag.indexOf("-x-");
        if (start < 0 || privateUse >= 0 && privateUse < start || tag.startsWith("x-")) {
            return tag;
        }
        return tag.substring(0, start) + tag.substring(extensionOffset(tag, start + 2));
    }

    /**
     * The part of a locale identifier that decides which locale a service uses: the language identifier and the
     * extension with the preferences of the user.
     *
     * @param tag
     *            the canonical locale identifier
     * @return the locale
     */
    static Locale toServiceLocale(String tag) {
        String base = stripExtensions(tag);
        String withoutPreferences = stripUnicodeExtensions(tag);
        int start = tag.indexOf("-u-");
        return Locale.forLanguageTag(withoutPreferences.length() == tag.length()
                ? base
                : base + tag.substring(start, start + tag.length() - withoutPreferences.length()));
    }

    /** The fields of the extension t, each one with its key and its value. */
    private static List<String> transformFields(String[] parts, int start, int end) {
        List<String> fields = new ArrayList<>();
        while (start < end) {
            int next = start + 1;
            while (next < end && !isTransformFieldKey(parts[next])) {
                next++;
            }
            fields.add(String.join("-", Arrays.asList(parts).subList(start, next)));
            start = next;
        }
        return fields;
    }

    /**
     * Check a locale identifier: IsStructurallyValidLanguageTag of ECMA-402. A variant or an extension must not be
     * there twice.
     *
     * @param tag
     *            the locale identifier
     * @throws IllegalArgumentException
     *             if the locale identifier is not valid
     */
    private static void validate(String tag) {
        String[] parts = tag.split("-", -1);
        for (String part : parts) {
            if (part.isEmpty() || part.length() > 8 || !isAsciiAlphanumeric(part)) {
                throw new IllegalArgumentException("Invalid language tag: " + tag);
            }
        }
        if (!isValidLanguageSubtag(parts[0])) {
            throw new IllegalArgumentException("Invalid language tag: " + tag);
        }
        int index = endOfLanguageId(parts, 0, parts.length, tag, false);
        Set<Character> singletons = new HashSet<>();
        while (index < parts.length) {
            String part = parts[index++];
            if (part.length() != 1) {
                throw new IllegalArgumentException("Invalid language tag: " + tag);
            }
            char singleton = Character.toLowerCase(part.charAt(0));
            if (!singletons.add(singleton)) {
                throw new IllegalArgumentException(
                        "Invalid language tag: duplicate extension singleton '" + singleton + "': " + tag);
            }
            // Any other subtags can follow the one for private use.
            int end = singleton == 'x' ? parts.length : endOfExtension(parts, index);
            if (end == index) {
                throw new IllegalArgumentException("Invalid language tag: extension singleton without value: " + tag);
            }
            if (singleton == 't') {
                validateTransformExtension(tag, parts, index, end);
            } else if (singleton == 'u') {
                for (int i = index; i < end; i++) {
                    if (parts[i].length() == 2 && Ascii.isDigit(parts[i].charAt(1))) {
                        throw new IllegalArgumentException(
                                "Invalid language tag: Unicode extension key second char must be letter: " + tag);
                    }
                }
            }
            index = end;
        }
    }

    /**
     * Validate the structure of a transform extension (t-extension) in a BCP 47 tag. Per UTS 35: t-extension = "t" ("-"
     * tlang)? ("-" tfield)* tlang = unicode_language_id (2-3 or 5-8 alpha language, optional script/region/variants)
     * tfield = tkey tvalue+ (tkey = 2 chars alphanum+alpha, tvalue = 3-8 alphanum)
     */
    private static void validateTransformExtension(String tag, String[] parts, int index, int end) {
        if (!isTransformFieldKey(parts[index])) {
            if (!isValidLanguageSubtag(parts[index])) {
                throw new IllegalArgumentException("Invalid language tag: invalid tlang in t-extension: " + tag);
            }
            if (index + 1 < end && parts[index + 1].length() == 3 && isAsciiAlpha(parts[index + 1])) {
                throw new IllegalArgumentException("Invalid language tag: extlang not allowed in tlang: " + tag);
            }
            index = endOfLanguageId(parts, index, end, tag, true);
        }
        while (index < end) {
            if (!isTransformFieldKey(parts[index++])) {
                throw new IllegalArgumentException("Invalid language tag: unexpected subtag in t-extension: " + tag);
            }
            int start = index;
            while (index < end && !isTransformFieldKey(parts[index])) {
                int length = parts[index++].length();
                if (length < 3 || length > 8) {
                    throw new IllegalArgumentException("Invalid language tag: invalid tvalue: " + tag);
                }
            }
            if (index == start) {
                throw new IllegalArgumentException("Invalid language tag: tfield key without value: " + tag);
            }
        }
    }
}
