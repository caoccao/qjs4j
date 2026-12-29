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

import static com.caoccao.qjs4j.core.intl.IntlNumberOptions.*;

/** Intl.PluralRules construction, selection and resolved options. */
public final class IntlPluralRulesBuiltins {
    private IntlPluralRulesBuiltins() {
    }

    static JSValue create(JSContext context, IntlFormatOptions.ConstructorLocale constructor, IntlOptions options) {
        String type = options.choice(JSPropertyKey.TYPE, "cardinal", "cardinal", "ordinal");
        String notation = readNotation(options);
        String compactDisplay = options.choice(JSPropertyKey.COMPACT_DISPLAY, "short", "short", "long");
        NumberDigits digits = readDigits(options, 0, 3, "compact".equals(notation));
        if (digits == null) {
            return JSUndefined.INSTANCE;
        }
        JSIntlPluralRules pluralRules = new JSIntlPluralRules(context, constructor.locale(), type, notation,
                compactDisplay, digits);
        return constructor.finish(pluralRules);
    }

    public static JSValue resolvedOptions(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlServiceObject.resolvedOptions(context, thisArg, JSIntlPluralRules.class, "PluralRules");
    }

    public static JSValue select(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSIntlPluralRules pluralRules)) {
            return BuiltinErrors.incompatibleReceiver(context, "Intl.PluralRules.prototype.select", thisArg);
        }
        double value = args.length > 0 ? JSTypeConversions.toDouble(context, args[0]) : Double.NaN;
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        return new JSString(pluralRules.select(value));
    }

    public static JSValue selectRange(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSIntlPluralRules pluralRules)) {
            return BuiltinErrors.incompatibleReceiver(context, "Intl.PluralRules.prototype.selectRange", thisArg);
        }
        JSValue startValue = JSValue.argumentOrUndefined(args, 0);
        JSValue endValue = JSValue.argumentOrUndefined(args, 1);
        if (startValue instanceof JSUndefined) {
            return context.throwTypeError("Invalid startRange : undefined");
        }
        if (endValue instanceof JSUndefined) {
            return context.throwTypeError("Invalid endRange : undefined");
        }
        double start = JSTypeConversions.toDouble(context, startValue);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        double end = JSTypeConversions.toDouble(context, endValue);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        if (Double.isNaN(start)) {
            return context.throwRangeError("Invalid startRange : NaN");
        }
        if (Double.isNaN(end)) {
            return context.throwRangeError("Invalid endRange : NaN");
        }
        try {
            return new JSString(pluralRules.selectRange(start, end));
        } catch (IllegalArgumentException e) {
            return context.throwRangeError(e.getMessage());
        }
    }
}
