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

package com.caoccao.qjs4j.builtins.iterator;

import com.caoccao.qjs4j.core.*;
import static com.caoccao.qjs4j.builtins.iterator.IteratorPrototype.*;

/** Eager Iterator.prototype methods that consume a direct iterator to completion or a predicate match. */
enum IteratorConsumer {
    EVERY,
    FIND,
    FOR_EACH,
    REDUCE,
    SOME,
    TO_ARRAY;

    JSValue consume(JSContext context, JSValue receiver, JSValue[] args) {
        JSObject object = requireObject(context, receiver);
        if (object == null) {
            return context.getPendingException();
        }
        JSFunction callback = null;
        if (this != TO_ARRAY) {
            callback = requireCallback(context, object, args);
            if (callback == null) {
                return context.getPendingException();
            }
        }
        IteratorRecord iterator = IteratorRecord.capture(context, object);
        if (iterator == null) {
            return context.getPendingException();
        }
        JSArray collected = this == TO_ARRAY ? context.createJSArray() : null;
        JSValue accumulator = args.length > 1 ? args[1] : null;
        long index = 0;
        while (true) {
            IteratorPrototype.IteratorStep step = iterator.step(context);
            if (step == null) {
                return context.getPendingException();
            }
            if (step.done()) {
                return switch (this) {
                    case EVERY -> JSBoolean.TRUE;
                    case SOME -> JSBoolean.FALSE;
                    case TO_ARRAY -> collected;
                    case REDUCE ->
                        index == 0 && args.length < 2 ? context.throwTypeError("empty iterator") : accumulator;
                    default -> JSUndefined.INSTANCE;
                };
            }
            JSValue value = step.value();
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
            JSValue[] callbackArgs = this == REDUCE
                    ? new JSValue[]{accumulator, value, counter}
                    : new JSValue[]{value, counter};
            JSValue result = callSafe(context, callback, JSUndefined.INSTANCE, callbackArgs);
            if (context.hasPendingException()) {
                closeIteratorIgnoringResult(context, object);
                return context.getPendingException();
            }
            if (this == REDUCE) {
                accumulator = result;
            } else if (this != FOR_EACH && JSTypeChecking.isTruthy(result) == (this != EVERY)) {
                closeIterator(context, object);
                return context.hasPendingException()
                        ? context.getPendingException()
                        : this == FIND ? value : JSBoolean.valueOf(this != EVERY);
            }
        }
    }
}
