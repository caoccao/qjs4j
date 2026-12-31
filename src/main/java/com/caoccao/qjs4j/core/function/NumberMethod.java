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

import com.caoccao.qjs4j.core.JSArray;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSNativeCallback;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;

/**
 * What a built-in method such as {@code DataView.prototype.getInt32} reads from its receiver, as Java code that takes
 * and returns unboxed numbers. It has no effect, so a caller can run it ahead, repeat it or drop its result. In
 * contrast to a {@link NumberFunction}, the result depends on what the receiver has at the time.
 * <p>
 * Compiled code calls the operation on a constant. HotSpot then inlines it, and nothing is left of the call but the
 * read and the checks in front of it. V8's optimizing compilers replace calls of the same methods by loads.
 *
 * @param operation
 *            the code
 * @param arity
 *            the numbers that the operation takes besides the receiver: none or one
 * @param bits
 *            how many bits the magnitude of the result has if it always is an integer, and never a negative zero, or
 *            {@link #ANY}
 * @param truthy
 *            the method that stands for a call whose argument behind the numbers is truthy, such as the one that says
 *            {@code littleEndian}. It is null if there is no argument that matters.
 */
public record NumberMethod(Operation operation, int arity, int bits,
        NumberMethod truthy) implements JSNativeCallback.Pure {
    /** The result can be any number. */
    public static final int ANY = 64;

    @Override
    public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
        return evaluate(context, thisArg, args.length, JSValue.argumentOrUndefined(args, 0), JSUndefined.INSTANCE);
    }

    @Override
    public JSValue evaluate(JSContext context, JSValue receiver, int arity, double first, double second) {
        return JSArray.fromDenseNumber(operation.compute(receiver, first));
    }

    @Override
    public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
        if (this.arity == 0) {
            return evaluate(context, receiver, arity, 0, 0);
        }
        return first instanceof JSNumber number ? evaluate(context, receiver, arity, number.value(), 0) : null;
    }

    /** The method for a call whose argument behind the numbers is truthy or not. */
    public NumberMethod select(boolean option) {
        return option && truthy != null ? truthy : this;
    }

    @FunctionalInterface
    public interface Operation {
        /**
         * @param operand
         *            the number, without a meaning if the method takes none
         * @return the result, or something for which {@link JSArray#isDenseNumber} is false if the method itself has to
         *         be called, for example because it throws
         */
        double compute(JSValue receiver, double operand);
    }
}
