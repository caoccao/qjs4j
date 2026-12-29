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

/** Intl.DisplayNames construction, names and resolved options. */
public final class IntlDisplayNamesBuiltins {
    private IntlDisplayNamesBuiltins() {
    }

    /**
     * Intl.DisplayNames constructor factory. Per ECMA-402 §12.1.1: OrdinaryCreateFromConstructor (step 2) runs before
     * locale/options processing. Options are read in order: localeMatcher → style → type → fallback → languageDisplay
     */
    static JSValue createDisplayNames(JSContext context, JSObject prototype, JSValue[] args) {
        IntlFormatOptions.ConstructorLocale constructor = IntlFormatOptions.ConstructorLocale.resolve(context,
                prototype, args, "DisplayNames");
        if (constructor == null) {
            return JSUndefined.INSTANCE;
        }
        IntlOptions options = IntlOptions.require(context, JSValue.argumentOrUndefined(args, 1), "Intl.DisplayNames");
        if (options == null) {
            return JSUndefined.INSTANCE;
        }
        options.localeMatcher();
        String style = options.choice(JSPropertyKey.STYLE, "long", "long", "short", "narrow");
        String type = options.choice(JSPropertyKey.TYPE, null, "language", "region", "script", "currency", "calendar",
                "dateTimeField");
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        if (type == null) {
            return context.throwTypeError("invalid_argument");
        }
        String fallback = options.choice(JSPropertyKey.FALLBACK, "code", "code", "none");
        String languageDisplay = options.choice(JSPropertyKey.LANGUAGE_DISPLAY, "dialect", "dialect", "standard");
        return context.hasPendingException()
                ? JSUndefined.INSTANCE
                : constructor.finish(
                        new JSIntlDisplayNames(context, constructor.locale(), style, type, fallback, languageDisplay));
    }

    /**
     * Intl.DisplayNames.prototype.of(code)
     */
    public static JSValue of(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSIntlDisplayNames displayNames)) {
            return BuiltinErrors.incompatibleReceiver(context, "Intl.DisplayNames.prototype.of", thisArg);
        }
        String code = JSTypeConversions.toJavaString(context, JSValue.argumentOrUndefined(args, 0));
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        JSValue result = displayNames.of(context, code);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        return result;
    }

    /**
     * Intl.DisplayNames.prototype.resolvedOptions() Returns a new object with properties in the specified order.
     */
    public static JSValue resolvedOptions(JSContext context, JSValue thisArg, JSValue[] args) {
        return IntlServiceObject.resolvedOptions(context, thisArg, JSIntlDisplayNames.class, "DisplayNames");
    }
}
