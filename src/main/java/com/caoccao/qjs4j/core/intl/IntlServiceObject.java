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

import com.caoccao.qjs4j.core.error.BuiltinErrors;

import com.caoccao.qjs4j.core.*;

import java.util.Locale;

/** An Intl service exposes its initialized options as own data properties on a fresh ordinary object. */
public abstract class IntlServiceObject extends IntlLocaleObject {
    protected IntlServiceObject(JSContext context, Locale locale) {
        super(context, locale);
    }

    protected abstract void defineResolvedOptions(JSObject options);

    protected String resolvedLocaleTag() {
        return getLocale().toLanguageTag();
    }

    static JSValue resolvedOptions(JSContext context, JSValue receiver, Class<? extends IntlServiceObject> type,
            String name) {
        if (!type.isInstance(receiver)) {
            // The two constructors that can also be called on an existing object have V8 look for it in a helper.
            boolean unwraps = receiver instanceof JSObject
                    && ("DateTimeFormat".equals(name) || "NumberFormat".equals(name));
            return BuiltinErrors.incompatibleReceiver(context,
                    unwraps ? "Unwrap" + name : "Intl." + name + ".prototype.resolvedOptions", receiver);
        }
        IntlServiceObject service = type.cast(receiver);
        JSObject options = context.createJSObject();
        options.createDataProperty(JSPropertyKey.LOCALE, new JSString(service.resolvedLocaleTag()));
        service.defineResolvedOptions(options);
        return options;
    }
}
