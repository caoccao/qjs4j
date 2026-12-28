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
import com.caoccao.qjs4j.core.intl.date.DateLocale;
import com.caoccao.qjs4j.exceptions.JSException;

import java.util.*;
import java.util.function.Predicate;

import static com.caoccao.qjs4j.core.intl.IntlBuiltins.*;

/** Canonicalization, resolution and supported-locale matching for Intl constructors. */
final class IntlLocaleList {
    private IntlLocaleList() {
    }

    static List<String> canonicalizeLocaleList(JSContext context, JSValue localeValue) {
        if (JSTypeChecking.isUndefinedOrMissing(localeValue)) {
            return List.of();
        }
        if (localeValue instanceof JSNull) {
            context.throwTypeError("Cannot convert undefined or null to object");
            return List.of();
        }
        if (localeValue instanceof JSString string) {
            return singletonLocale(context, string.value());
        }
        if (localeValue instanceof JSIntlLocale locale) {
            return singletonLocale(context, locale.getTag());
        }
        LinkedHashSet<String> localeTags = new LinkedHashSet<>();
        // Step 4: Let O be ToObject(locales)
        JSObject localeObject;
        if (localeValue instanceof JSObject object) {
            localeObject = object;
        } else {
            localeObject = JSTypeConversions.toObject(context, localeValue);
            if (context.hasPendingException()) {
                return List.of();
            }
        }
        // Step 5: Let len be ToLength(Get(O, "length"))
        JSValue lengthValue = localeObject.get(JSPropertyKey.LENGTH);
        if (context.hasPendingException()) {
            return List.of();
        }
        long length;
        if (JSTypeChecking.isUndefinedOrMissing(lengthValue)) {
            length = 0;
        } else {
            double lengthNumber = JSTypeConversions.toDouble(context, lengthValue);
            if (context.hasPendingException()) {
                return List.of();
            }
            if (Double.isNaN(lengthNumber) || lengthNumber < 0) {
                length = 0;
            } else {
                length = (long) Math.min(lengthNumber, (double) Long.MAX_VALUE);
            }
        }
        // Step 6: Iterate from 0 to len
        for (long i = 0; i < length; i++) {
            JSPropertyKey key = JSPropertyKey.fromString(String.valueOf(i));
            // Step 7b: Let present be HasProperty(O, Pk)
            boolean present;
            try {
                present = localeObject.has(key);
            } catch (JSException e) {
                // Proxy has trap may throw
                return List.of();
            }
            if (context.hasPendingException()) {
                return List.of();
            }
            if (!present) {
                continue;
            }
            JSValue element = localeObject.get(key);
            if (context.hasPendingException()) {
                return List.of();
            }
            if (!(element instanceof JSString) && !(element instanceof JSObject)) {
                context.throwTypeError("Language ID should be string or object.");
                return List.of();
            }
            // Per ECMA-402, if element has [[InitializedLocale]], use its [[Locale]] tag. Each tag is checked before
            // the next element is read.
            String tag = element instanceof JSIntlLocale locale
                    ? locale.getTag()
                    : JSTypeConversions.toJavaString(context, element);
            String canonical = context.hasPendingException() ? null : canonicalTag(context, tag);
            if (canonical == null) {
                return List.of();
            }
            localeTags.add(canonical);
        }
        return new ArrayList<>(localeTags);
    }

    private static String canonicalTag(JSContext context, String tag) {
        try {
            return IntlLocaleTag.canonicalizeLocaleTag(tag);
        } catch (IllegalArgumentException e) {
            return context.rejectRangeError("Invalid language tag: " + tag);
        }
    }

    private static Locale firstLocale(JSContext context, JSValue locales, Predicate<String> usable) {
        for (String tag : canonicalizeLocaleList(context, locales)) {
            if (usable.test(tag)) {
                return IntlLocaleTag.toServiceLocale(tag);
            }
        }
        return context.hasPendingException() ? null : Locale.getDefault();
    }

    static JSValue getCanonicalLocales(JSContext context, JSValue thisArg, JSValue[] args) {
        try {
            List<String> localeList = canonicalizeLocaleList(context, JSValue.argumentOrUndefined(args, 0));
            JSArray localesArray = context.createJSArray();
            for (String localeTag : localeList) {
                localesArray.push(new JSString(localeTag));
            }
            return localesArray;
        } catch (IllegalArgumentException e) {
            return context.throwRangeError(e.getMessage());
        }
    }

    private static boolean isSupported(String tag) {
        int end = tag.indexOf('-');
        return DateLocale.hasLanguage(end < 0 ? tag : tag.substring(0, end));
    }

    /**
     * The first one of the requested locales, or else the default locale.
     *
     * @return the locale, or null with an exception pending
     */
    static Locale requestedLocale(JSContext context, JSValue locales) {
        return firstLocale(context, locales, tag -> true);
    }

    /**
     * The first one of the requested locales whose language CLDR has data for, or else the default locale.
     *
     * @return the locale, or null with an exception pending
     */
    static Locale resolveLocale(JSContext context, JSValue locales) {
        return firstLocale(context, locales, IntlLocaleList::isSupported);
    }

    private static List<String> singletonLocale(JSContext context, String tag) {
        String canonical = canonicalTag(context, tag);
        return canonical == null ? List.of() : List.of(canonical);
    }

    static JSValue supportedLocalesOf(JSContext context, JSValue[] args, String service) {
        try {
            List<String> canonicalLocales = List.of();
            if (args.length > 0) {
                canonicalLocales = canonicalizeLocaleList(context, args[0]);
                if (context.hasPendingException()) {
                    return JSUndefined.INSTANCE;
                }
            }
            IntlOptions options = IntlOptions.coerce(context, JSValue.argumentOrUndefined(args, 1), service);
            if (options == null) {
                return JSUndefined.INSTANCE;
            }
            options.localeMatcher();
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            JSArray localesArray = context.createJSArray();
            for (String localeTag : canonicalLocales) {
                if (isSupported(localeTag)) {
                    localesArray.push(new JSString(localeTag));
                }
            }
            return localesArray;
        } catch (IllegalArgumentException e) {
            return context.throwRangeError(e.getMessage());
        }
    }
}
