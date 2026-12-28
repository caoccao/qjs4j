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

import com.caoccao.qjs4j.core.JSCall;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPropertyDescriptor;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.error.BuiltinErrors;

/**
 * What {@code Intl.NumberFormat} and {@code Intl.DateTimeFormat} do for code from before ES2015, which calls them
 * without {@code new} on an object that inherits from their prototype. The object gets a formatter in a property that
 * only {@code format} and {@code resolvedOptions} read (the normative optional parts of ECMA-402).
 */
public final class IntlLegacyConstructor {
    private IntlLegacyConstructor() {
    }

    /**
     * ChainNumberFormat and ChainDateTimeFormat of ECMA-402.
     *
     * @param context
     *            the context of the constructor
     * @param name
     *            the name of the constructor, which was called without {@code new}
     * @param receiver
     *            what it was called on
     * @param formatter
     *            the new formatter
     * @return the receiver when it is an instance of the constructor, otherwise the formatter
     */
    public static JSValue chain(JSContext context, String name, JSValue receiver, JSValue formatter) {
        if (!(formatter instanceof IntlServiceObject)) {
            // The constructor has failed.
            return formatter;
        }
        boolean isInstance = JSCall.ordinaryHasInstance(context, constructor(context, name), receiver);
        if (context.hasPendingException()) {
            return context.getPendingException();
        }
        if (!isInstance) {
            return formatter;
        }
        JSObject object = (JSObject) receiver;
        JSPropertyKey key = JSPropertyKey.fromSymbol(context.getIntlFallbackSymbol());
        if (!object.defineProperty(key,
                JSPropertyDescriptor.dataDescriptor(formatter, JSPropertyDescriptor.DataState.None))) {
            return context.hasPendingException()
                    ? context.getPendingException()
                    : object.throwDefinePropertyFailure(context, key);
        }
        return object;
    }

    private static JSObject constructor(JSContext context, String name) {
        return context.getIntrinsicGlobal("Intl." + name);
    }

    /**
     * UnwrapNumberFormat and UnwrapDateTimeFormat of ECMA-402.
     *
     * @param context
     *            the context of the method that needs the formatter
     * @param receiver
     *            what the method was called on
     * @param type
     *            the type of the formatter
     * @param name
     *            the name of its constructor
     * @return the formatter, or null with an exception pending
     */
    static <T extends IntlServiceObject> T unwrap(JSContext context, JSObject receiver, Class<T> type, String name) {
        if (type.isInstance(receiver)) {
            return type.cast(receiver);
        }
        boolean isInstance = JSCall.ordinaryHasInstance(context, constructor(context, name), receiver);
        if (context.hasPendingException()) {
            return null;
        }
        if (isInstance) {
            JSValue formatter = receiver.get(JSPropertyKey.fromSymbol(context.getIntlFallbackSymbol()));
            if (context.hasPendingException()) {
                return null;
            }
            if (type.isInstance(formatter)) {
                return type.cast(formatter);
            }
        }
        return BuiltinErrors.rejectReceiver(context, "Unwrap" + name, receiver);
    }
}
