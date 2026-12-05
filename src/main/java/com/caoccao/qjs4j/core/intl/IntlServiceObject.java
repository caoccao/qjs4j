/*
 * Copyright (c) 2025-2026. caoccao.com Sam Cao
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
import com.caoccao.qjs4j.core.property.PropertyKey;
import java.util.Locale;

/** An Intl service exposes its initialized options as own data properties on a fresh ordinary object. */
abstract class IntlServiceObject extends IntlLocaleObject {
    IntlServiceObject(JSContext context, Locale locale) {
        super(context, locale);
    }

    abstract void defineResolvedOptions(JSObject options);

    String resolvedLocaleTag() {
        return getLocale().toLanguageTag();
    }

    static JSValue resolvedOptions(JSContext context, JSValue receiver, Class<? extends IntlServiceObject> type,
            String name) {
        if (!type.isInstance(receiver)) {
            return context
                    .throwTypeError("Intl." + name + ".prototype.resolvedOptions called on incompatible receiver");
        }
        IntlServiceObject service = type.cast(receiver);
        JSObject options = context.createJSObject();
        options.createDataProperty(PropertyKey.LOCALE, new JSString(service.resolvedLocaleTag()));
        service.defineResolvedOptions(options);
        return options;
    }
}
