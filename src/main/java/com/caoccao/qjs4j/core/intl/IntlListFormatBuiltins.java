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
import com.caoccao.qjs4j.core.iterator.JSIteratorHelper;

import java.util.*;

import static com.caoccao.qjs4j.core.intl.IntlBuiltins.*;

/** Intl.ListFormat construction and formatting of iterable string lists. */
public final class IntlListFormatBuiltins {
    private IntlListFormatBuiltins() {
    }

    static JSValue createListFormat(JSContext context, JSObject prototype, JSValue[] args) {
        IntlFormatOptions.ConstructorLocale constructor = IntlFormatOptions.ConstructorLocale.resolve(context,
                prototype, args, "ListFormat");
        if (constructor == null) {
            return JSUndefined.INSTANCE;
        }
        IntlOptions options = IntlOptions.require(context, JSValue.argumentOrUndefined(args, 1), "Intl.ListFormat");
        if (options == null) {
            return JSUndefined.INSTANCE;
        }
        options.localeMatcher();
        String type = options.choice(JSPropertyKey.TYPE, "conjunction", "conjunction", "disjunction", "unit");
        String style = options.choice(JSPropertyKey.STYLE, "long", "long", "short", "narrow");
        return context.hasPendingException()
                ? JSUndefined.INSTANCE
                : constructor.finish(new JSIntlListFormat(context, constructor.locale(), style, type));
    }

    public static JSValue format(JSContext context, JSValue thisArg, JSValue[] args) {
        return formatList(context, thisArg, args, false);
    }

    private static JSValue formatList(JSContext context, JSValue thisArg, JSValue[] args, boolean toParts) {
        if (!(thisArg instanceof JSIntlListFormat listFormat)) {
            String method = toParts ? "formatToParts" : "format";
            return BuiltinErrors.incompatibleReceiver(context, "Intl.ListFormat.prototype." + method, thisArg);
        }
        JSValue listArg = JSValue.argumentOrUndefined(args, 0);
        List<String> values = stringListFromIterable(context, listArg);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        if (!toParts) {
            return new JSString(listFormat.format(values));
        }
        JSArray result = context.createJSArray();
        for (ListPatterns.Part part : listFormat.formatToParts(values)) {
            result.push(createPartObject(context, part.element() ? "element" : "literal", part.text()));
        }
        return result;
    }

    public static JSValue formatToParts(JSContext context, JSValue thisArg, JSValue[] args) {
        return formatList(context, thisArg, args, true);
    }

    public static JSValue resolvedOptions(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlServiceObject.resolvedOptions(context, thisArg, JSIntlListFormat.class, "ListFormat");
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
