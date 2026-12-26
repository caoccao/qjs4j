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

package com.caoccao.qjs4j.builtins.iterator;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.iterator.JSIteratorHelper;

import static com.caoccao.qjs4j.builtins.iterator.IteratorPrototype.*;

/** Eager Iterator.prototype methods that consume a direct iterator to completion or a predicate match. */
enum IteratorConsumer {
    EVERY("every"),
    FIND("find"),
    FOR_EACH("forEach"),
    REDUCE("reduce"),
    SOME("some"),
    TO_ARRAY("toArray");

    private final String methodName;

    IteratorConsumer(String name) {
        methodName = "Iterator.prototype." + name;
    }

    JSValue consume(JSContext context, JSValue receiver, JSValue[] args) {
        JSObject object = requireObject(context, receiver, methodName);
        if (object == null) {
            return context.getPendingException();
        }
        JSValue callback = null;
        if (this != TO_ARRAY) {
            callback = requireCallback(context, object, args, null);
            if (callback == null) {
                return context.getPendingException();
            }
        }
        JSIteratorHelper.IteratorRecord iterator = JSIteratorHelper.getIteratorDirect(context, object);
        if (iterator == null) {
            return context.getPendingException();
        }
        JSArray collected = this == TO_ARRAY ? context.createJSArray() : null;
        JSValue accumulator = args.length > 1 ? args[1] : null;
        long index = 0;
        while (true) {
            if (!iterator.advance(context)) {
                if (context.hasPendingException()) {
                    return context.getPendingException();
                }
                return switch (this) {
                    case EVERY -> JSBoolean.TRUE;
                    case SOME -> JSBoolean.FALSE;
                    case TO_ARRAY -> collected;
                    case REDUCE -> index == 0 && args.length < 2
                            ? context.throwTypeError("Reduce of a done iterator with no initial value")
                            : accumulator;
                    default -> JSUndefined.INSTANCE;
                };
            }
            JSValue value = iterator.value();
            if (this == TO_ARRAY) {
                collected.push(value);
                continue;
            }
            if (this == REDUCE && index == 0 && args.length < 2) {
                accumulator = value;
                index++;
                continue;
            }
            JSNumber counter = JSNumber.of(index++);
            JSValue result = this == REDUCE
                    ? callSafe(context, callback, JSUndefined.INSTANCE, accumulator, value, counter)
                    : callSafe(context, callback, JSUndefined.INSTANCE, value, counter);
            if (context.hasPendingException()) {
                iterator.closeAfterThrow(context);
                return context.getPendingException();
            }
            if (this == REDUCE) {
                accumulator = result;
            } else if (this != FOR_EACH && JSTypeChecking.isTruthy(result) == (this != EVERY)) {
                // IteratorClose with a normal completion: a return() that fails replaces the result.
                if (!JSIteratorHelper.close(context, object)) {
                    return context.getPendingException();
                }
                return this == FIND ? value : JSBoolean.valueOf(this != EVERY);
            }
        }
    }
}
