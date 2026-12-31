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

package com.caoccao.qjs4j.core.function;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSNativeCallback;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;

/**
 * What a built-in method such as {@code DataView.prototype.setInt32} does with a number and a place which is another
 * number: it stores the first at the second in its receiver, and returns undefined. The counterpart of a
 * {@link NumberMethod}. Compiled code calls the methods on a constant.
 */
public interface NumberStore extends JSNativeCallback.Pure {
    /**
     * Whether the store takes place. Everything else, such as an exception, needs the method itself. Another store does
     * not change the answer.
     */
    boolean accepts(JSValue receiver, double place);

    @Override
    default JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
        return evaluate(context, thisArg, args.length, JSValue.argumentOrUndefined(args, 0),
                JSValue.argumentOrUndefined(args, 1));
    }

    /** What the store returns, without making it. */
    @Override
    default JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
        return first instanceof JSNumber place && second instanceof JSNumber && accepts(receiver, place.value())
                ? JSUndefined.INSTANCE
                : null;
    }

    /** The store for a call whose argument behind the numbers is truthy or not. */
    default NumberStore select(boolean option) {
        return option && truthy() != null ? truthy() : this;
    }

    /** The number of bytes that the store changes. */
    int size();

    /** Make the store, which the receiver {@link #accepts}. */
    void store(JSValue receiver, double place, double value);

    /**
     * The store of a call whose argument behind the numbers is truthy, or null if there is no argument that matters.
     */
    NumberStore truthy();
}
