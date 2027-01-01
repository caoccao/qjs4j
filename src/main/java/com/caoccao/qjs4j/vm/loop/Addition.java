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

import com.caoccao.qjs4j.core.*;

/**
 * The addition of two primitives, in the form of a pure callback, so that a {@link ValueLoop} runs a concatenation as
 * it runs a call of a built-in. The receiver is the operand that needs to be a reference. The other one can stay an
 * unboxed number, whose digits go straight into the result.
 */
public enum Addition implements JSNativeCallback.Pure {
    /** The receiver is the left operand. */
    APPEND,
    /** The receiver is the right operand. */
    PREPEND;

    @Override
    public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
        return evaluate(context, thisArg, 1, JSValue.argumentOrUndefined(args, 0), JSUndefined.INSTANCE);
    }

    @Override
    public JSValue evaluate(JSContext context, JSValue receiver, int arity, double first, double second) {
        if (receiver instanceof JSString text) {
            return this == APPEND ? JSString.tryConcat(text, first) : JSString.tryConcat(first, text);
        }
        return evaluate(context, receiver, arity, JSNumber.of(first), JSUndefined.INSTANCE);
    }

    @Override
    public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
        JSValue left = this == APPEND ? receiver : first;
        JSValue right = this == APPEND ? first : receiver;
        if (left instanceof JSNumber leftNumber && right instanceof JSNumber rightNumber) {
            return JSNumber.of(leftNumber.value() + rightNumber.value());
        }
        return JSString.tryConcat(left, right);
    }
}
