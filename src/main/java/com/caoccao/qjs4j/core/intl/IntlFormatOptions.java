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

import java.util.*;
import java.util.regex.Pattern;

/**
 * Locale resolution and option access shared by Intl constructors.
 */
final class IntlFormatOptions {
    /** The services that ignore the preferences in the extension u of a locale identifier. */
    private static final Set<String> SERVICES_WITHOUT_PREFERENCES = Set.of("DisplayNames", "ListFormat", "PluralRules",
            "Segmenter");

    /**
     * Supported numbering systems with simple digit mappings (per ECMA-402 Table 10). Used by
     * supportedValuesOf("numberingSystem") and validated in constructors.
     */
    static final Set<String> SUPPORTED_NUMBERING_SYSTEMS = Set.of("adlm", "ahom", "arab", "arabext", "bali", "beng",
            "bhks", "brah", "cakm", "cham", "deva", "diak", "fullwide", "gong", "gara", "gonm", "gujr", "gukh", "guru",
            "hanidec", "hmng", "hmnp", "java", "kali", "kawi", "khmr", "knda", "krai", "lana", "lanatham", "laoo",
            "latn", "lepc", "limb", "mathbold", "mathdbl", "mathmono", "mathsanb", "mathsans", "mlym", "modi", "mong",
            "mroo", "mtei", "mymr", "mymrepka", "mymrpao", "mymrshan", "mymrtlng", "nagm", "newa", "nkoo", "olck",
            "onao", "orya", "osma", "outlined", "rohg", "saur", "segment", "shrd", "sind", "sinh", "sora", "sund",
            "sunu", "takr", "talu", "tamldec", "telu", "thai", "tibt", "tirh", "tnsa", "tols", "vaii", "wara", "wcho");

    /**
     * Pattern for Unicode Locale Identifier type: (3*8alphanum) *("-" (3*8alphanum))
     */
    static final Pattern UNICODE_TYPE_PATTERN = Pattern.compile("^[a-zA-Z0-9]{3,8}(-[a-zA-Z0-9]{3,8})*$");

    private IntlFormatOptions() {
    }

    static JSValue constructWithLocaleMatcher(JSContext context, JSObject prototype, JSValue[] args, String name,
            Factory factory) {
        ConstructorLocale constructor = ConstructorLocale.resolve(context, prototype, args, name);
        if (constructor == null) {
            return JSUndefined.INSTANCE;
        }
        IntlOptions options = IntlOptions.coerce(context, JSValue.argumentOrUndefined(args, 1), "Intl." + name);
        if (options == null) {
            return JSUndefined.INSTANCE;
        }
        options.localeMatcher();
        return factory.create(context, constructor, options);
    }

    /**
     * The prototype for the object that an Intl constructor creates, which it reads before its arguments.
     *
     * @return the prototype, or null with an exception pending
     */
    static JSObject resolveIntlPrototype(JSContext context, JSObject defaultPrototype, String intlConstructorName) {
        return context.getNativeConstructorNewTarget() instanceof JSObject
                ? JSCall.newTargetPrototype(context, "Intl." + intlConstructorName)
                : defaultPrototype;
    }

    record ConstructorLocale(JSObject prototype, Locale locale) {
        static ConstructorLocale resolve(JSContext context, JSObject prototype, JSValue[] args, String name) {
            JSObject resolvedPrototype = resolveIntlPrototype(context, prototype, name);
            if (context.hasPendingException()) {
                return null;
            }
            Locale locale = IntlBuiltins.resolveLocale(context, args, 0);
            if (context.hasPendingException()) {
                return null;
            }
            return new ConstructorLocale(resolvedPrototype,
                    SERVICES_WITHOUT_PREFERENCES.contains(name)
                            ? IntlLocaleTag.stripUnicodeExtensions(locale)
                            : locale);
        }

        JSObject finish(JSObject instance) {
            if (prototype != null) {
                instance.setPrototype(prototype);
            }
            return instance;
        }
    }

    @FunctionalInterface
    interface Factory {
        JSValue create(JSContext context, ConstructorLocale constructor, IntlOptions options);
    }

    record NumberingLocale(Locale locale, String numberingSystem) {
        static NumberingLocale resolve(Locale locale, String option) {
            boolean hasExtensions = locale.hasExtensions();
            String extension = hasExtensions
                    ? IntlLocaleTag.parseUnicodeExtensions(locale.toLanguageTag()).get("nu")
                    : null;
            if (extension != null) {
                extension = extension.toLowerCase(Locale.ROOT);
            }
            String system = IntlNumberingSystem.defaultOf(locale);
            if (option != null && SUPPORTED_NUMBERING_SYSTEMS.contains(option)) {
                system = option;
            } else if (extension != null && SUPPORTED_NUMBERING_SYSTEMS.contains(extension)) {
                system = extension;
            }
            Locale resolved = hasExtensions ? IntlLocaleTag.stripUnicodeExtensions(locale) : locale;
            if (system.equals(extension)) {
                resolved = new Locale.Builder().setLocale(resolved).setUnicodeLocaleKeyword("nu", system).build();
            }
            return new NumberingLocale(resolved, system);
        }
    }
}
