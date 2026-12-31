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

package com.caoccao.qjs4j.vm.loop;

import com.caoccao.qjs4j.builtins.array.ArrayChange;
import com.caoccao.qjs4j.core.JSArray;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSNativeCallback;
import com.caoccao.qjs4j.core.JSValue;

/**
 * What the {@linkplain BuiltinCode code} of a sort does with whole arrays, in the form of a pure callback. The
 * comparison function can change the array that a script sorts, which must not matter. So the code sorts a copy that
 * nobody else knows of, and the array gets the elements of the copy at the end with {@link ArrayChange#EXCHANGE}.
 */
enum SortStep implements JSNativeCallback.Pure {
    /**
     * A copy of the receiver. The built-in treats missing and undefined elements in a different way, and more elements
     * than {@link #MAX_LENGTH} as well.
     */
    COPY {
        @Override
        public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
            return receiver instanceof JSArray array ? array.copySortable(context, MAX_LENGTH) : null;
        }
    },
    /** The element of a copy at the first index moves down to the second one. */
    MOVE {
        @Override
        public JSValue evaluate(JSContext context, JSValue receiver, int arity, double first, double second) {
            ((JSArray) receiver).moveElementDown((int) first, (int) second);
            return receiver;
        }

        @Override
        public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
            return evaluate(context, receiver, arity, JSArray.toDenseNumber(first), JSArray.toDenseNumber(second));
        }
    };

    /**
     * The most elements that the built-in sorts by binary insertion alone, as V8 does. V8 has the code of a sort with a
     * comparison function in that of the caller up to this length.
     */
    static final int MAX_LENGTH = 15;

    @Override
    public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
        return evaluate(context, thisArg, args.length, JSValue.argumentOrUndefined(args, 0),
                JSValue.argumentOrUndefined(args, 1));
    }
}
