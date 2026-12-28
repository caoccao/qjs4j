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

package com.caoccao.qjs4j.builtins.date;

import com.caoccao.qjs4j.core.*;

/**
 * Implementation of Date constructor static methods.
 */
public final class DateConstructor {
    /** Both the unboxed and boxed callbacks read the clock on every invocation. */
    public static final JSNativeCallback NOW = new JSNativeCallback.Source(JSDate::dateNow, DateConstructor::now);

    public static JSValue call(JSContext context, JSValue thisArg, JSValue[] args) {
        JSDate date = context.createJSDate(JSDate.dateNow());
        return DatePrototype.toStringMethod(context, date, args);
    }

    public static JSValue now(JSContext context, JSValue thisArg, JSValue[] args) {
        return JSDate.boxedDateNow();
    }

    public static JSValue parse(JSContext context, JSValue thisArg, JSValue[] args) {
        if (args.length == 0) {
            return JSNumber.of(Double.NaN);
        }
        JSString dateString = JSTypeConversions.toString(context, args[0]);
        return JSNumber.of(JSDate.parseDateString(dateString.value()));
    }

    public static JSValue UTC(JSContext context, JSValue thisArg, JSValue[] args) {
        if (args.length == 0) {
            return JSNumber.of(Double.NaN);
        }
        double[] fields = {0, 0, 1, 0, 0, 0, 0};
        int count = Math.min(args.length, 7);
        for (int i = 0; i < count; i++) {
            fields[i] = JSTypeConversions.toDouble(context, args[i]);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
        }
        return JSNumber.of(JSDate.setDateFieldsChecked(fields, false));
    }
}
