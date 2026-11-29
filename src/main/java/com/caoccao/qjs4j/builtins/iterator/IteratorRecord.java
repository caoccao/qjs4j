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

/** The iterator and next method captured by the synchronous iterator builtins. */
record IteratorRecord(JSObject iterator, JSValue nextMethod) {
    static IteratorRecord capture(JSContext context, JSObject iterator) {
        JSValue next = iterator.get(PropertyKey.NEXT);
        return context.hasPendingException() ? null : new IteratorRecord(iterator, next);
    }

    IteratorStep step(JSContext context) {
        return iteratorStep(context, iterator, nextMethod);
    }

    /** GetIteratorFlattenable for zip sources, allowing an iterator without @@iterator. */
    static IteratorRecord flattenable(JSContext context, JSValue value) {
        if (!(value instanceof JSObject object)) {
            return context.rejectTypeError("value is not an object");
        }
        JSValue method = object.get(PropertyKey.SYMBOL_ITERATOR);
        if (context.hasPendingException()) {
            return null;
        }
        return JSTypeChecking.isNullish(method)
                ? capture(context, object)
                : open(context, object, method, "Symbol.iterator is not a function", "iterator is not an object");
    }

    static IteratorRecord iterable(JSContext context, JSObject source, String missing, String invalid) {
        JSValue method = source.get(PropertyKey.SYMBOL_ITERATOR);
        return context.hasPendingException() ? null : open(context, source, method, missing, invalid);
    }

    private static IteratorRecord open(JSContext context, JSObject source, JSValue method, String missing,
            String invalid) {
        if (!(method instanceof JSFunction function)) {
            return context.rejectTypeError(missing);
        }
        JSValue result = callSafe(context, function, source, JSValue.NO_ARGS);
        if (context.hasPendingException()) {
            return null;
        }
        return result instanceof JSObject iterator ? capture(context, iterator) : context.rejectTypeError(invalid);
    }
}
