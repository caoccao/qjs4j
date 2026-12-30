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

import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSNativeCallback;
import com.caoccao.qjs4j.core.JSNativeFunction;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.vm.function.FunctionTemplate;

/**
 * Checks in an iteration, in the form of a pure callback, that a call finds a function that does what the plan has in
 * place of the call. It returns the function, or null to leave the iteration to the interpreter. A function that has
 * passed once does so for the rest of the batch.
 *
 * @param code
 *            the {@link FunctionTemplate} of a script function, or the {@link BuiltinCode} or the
 *            {@link JSNativeCallback} of a built-in
 */
public record FunctionCheck(Object code) implements JSNativeCallback.Pure {
    @Override
    public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
        return evaluate(context, thisArg, 0, JSUndefined.INSTANCE, JSUndefined.INSTANCE);
    }

    @Override
    public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
        return passes(context, receiver) ? receiver : null;
    }

    private boolean passes(JSContext context, JSValue callee) {
        if (callee instanceof JSBytecodeFunction function) {
            return function.getTemplate() == code && InlinedFunction.canInline(function, false, context);
        }
        return callee instanceof JSNativeFunction function && (code instanceof JSNativeCallback callback
                ? function.canCallDirect(context, callback)
                : code instanceof BuiltinCode && function.getCode(context) == code);
    }
}
