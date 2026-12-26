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
import com.caoccao.qjs4j.core.iterator.JSIteratorHelper;

import java.util.*;

import static com.caoccao.qjs4j.core.intl.IntlBuiltins.*;

/** Intl.ListFormat construction and formatting of iterable string lists. */
final class IntlListFormatBuiltins {
    private IntlListFormatBuiltins() {
    }

    static JSValue createListFormat(JSContext context, JSObject prototype, JSValue[] args) {
        JSObject resolvedPrototype = IntlFormatOptions.resolveIntlPrototype(context, prototype, "ListFormat");
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        try {
            Locale locale = resolveLocale(context, args, 0);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }

            // GetOptionsObject: validate options argument
            JSValue optionsArg = JSValue.argumentOrUndefined(args, 1);
            JSValue optionsObj = IntlFormatOptions.getOptionsObject(context, optionsArg);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }

            // Read options in spec order: localeMatcher, type, style
            JSValue matcherError = IntlFormatOptions.localeMatcherError(context, optionsObj, "Intl.ListFormat");
            if (matcherError != null) {
                return matcherError;
            }

            String type = IntlFormatOptions.normalizeOption(
                    IntlFormatOptions.readStringOption(context, optionsObj, JSPropertyKey.TYPE), "conjunction",
                    "conjunction", "disjunction", "unit");
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }

            String style = IntlFormatOptions.normalizeOption(
                    IntlFormatOptions.readStringOption(context, optionsObj, JSPropertyKey.STYLE), "long", "long",
                    "short", "narrow");
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }

            JSIntlListFormat listFormat = new JSIntlListFormat(context, locale, style, type);
            listFormat.setPrototype(resolvedPrototype);
            return listFormat;
        } catch (IllegalArgumentException e) {
            return context.throwRangeError(e.getMessage());
        }
    }

    private static JSValue format(JSContext context, JSValue thisArg, JSValue[] args, boolean toParts) {
        if (!(thisArg instanceof JSIntlListFormat listFormat)) {
            String method = toParts ? "formatToParts" : "format";
            return context.throwTypeError("Intl.ListFormat.prototype." + method + " called on incompatible receiver");
        }
        JSValue listArg = JSValue.argumentOrUndefined(args, 0);
        List<String> values = stringListFromIterable(context, listArg);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        if (!toParts) {
            return new JSString(listFormat.format(values));
        }
        List<JSIntlDurationFormat.ListFormatPart> parts = JSIntlDurationFormat.formatListToParts(listFormat, values);
        JSArray result = context.createJSArray();
        for (int i = 0; i < parts.size(); i++) {
            JSIntlDurationFormat.ListFormatPart part = parts.get(i);
            JSObject partObj = createPartObject(context, part.type(), part.value());
            result.set(i, partObj);
        }
        return result;
    }

    static JSValue listFormatFormat(JSContext context, JSValue thisArg, JSValue[] args) {
        return format(context, thisArg, args, false);
    }

    static JSValue listFormatFormatToParts(JSContext context, JSValue thisArg, JSValue[] args) {
        return format(context, thisArg, args, true);
    }

    /**
     * StringListFromIterable (ECMA-402 §13.5.1): every value of an iterable, each of which must be a string; the first
     * that is not closes the iterator after the TypeError.
     *
     * @return the strings; with an exception pending, the strings read before the failure
     */
    private static List<String> stringListFromIterable(JSContext context, JSValue list) {
        List<String> result = new ArrayList<>();
        if (JSTypeChecking.isUndefinedOrMissing(list)) {
            return result;
        }
        JSIteratorHelper.IteratorRecord iterator = JSIteratorHelper.getIterator(context, list);
        if (iterator == null) {
            return result;
        }
        while (iterator.advance(context)) {
            if (!(iterator.value() instanceof JSString string)) {
                context.throwTypeError(
                        "Iterable yielded " + JSCall.describeValue(iterator.value()) + " which is not a string");
                iterator.closeAfterThrow(context);
                return result;
            }
            result.add(string.value());
        }
        return result;
    }
}
