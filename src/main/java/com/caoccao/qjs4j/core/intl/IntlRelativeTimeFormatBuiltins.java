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

/** Intl.RelativeTimeFormat construction, formatting and resolved options. */
public final class IntlRelativeTimeFormatBuiltins {
    private IntlRelativeTimeFormatBuiltins() {
    }

    static JSValue create(JSContext context, IntlFormatOptions.ConstructorLocale constructor, IntlOptions options) {
        String numberingSystemOption = options.numberingSystem();
        String style = options.choice(JSPropertyKey.STYLE, "long", "long", "short", "narrow");
        String numeric = options.choice(JSPropertyKey.NUMERIC, "always", "always", "auto");
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }

        IntlFormatOptions.NumberingLocale numbering = IntlFormatOptions.NumberingLocale.resolve(constructor.locale(),
                numberingSystemOption);
        JSIntlRelativeTimeFormat relativeTimeFormat = new JSIntlRelativeTimeFormat(context, numbering.locale(), style,
                numeric, numbering.numberingSystem());
        return constructor.finish(relativeTimeFormat);
    }

    public static JSValue format(JSContext context, JSValue thisArg, JSValue[] args) {
        return formatRelativeTime(context, thisArg, args, false);
    }

    private static JSValue formatRelativeTime(JSContext context, JSValue thisArg, JSValue[] args, boolean parts) {
        String method = parts ? "formatToParts" : "format";
        if (!(thisArg instanceof JSIntlRelativeTimeFormat relativeTimeFormat)) {
            return BuiltinErrors.incompatibleReceiver(context, "Intl.RelativeTimeFormat.prototype." + method, thisArg);
        }
        double value = JSTypeConversions.toDouble(context, JSValue.argumentOrUndefined(args, 0));
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        String unitValue = JSTypeConversions.toJavaString(context, JSValue.argumentOrUndefined(args, 1));
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }

        try {
            return parts
                    ? relativeTimeFormat.formatToParts(context, value, unitValue)
                    : new JSString(relativeTimeFormat.format(value, unitValue));
        } catch (IllegalArgumentException e) {
            return context.throwRangeError(e.getMessage());
        }
    }

    public static JSValue formatToParts(JSContext context, JSValue thisArg, JSValue[] args) {
        return formatRelativeTime(context, thisArg, args, true);
    }

    public static JSValue resolvedOptions(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlServiceObject.resolvedOptions(context, thisArg, JSIntlRelativeTimeFormat.class,
                "RelativeTimeFormat");
    }
}
