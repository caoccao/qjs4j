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

package com.caoccao.qjs4j.vm.loop;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSNativeCallback;
import com.caoccao.qjs4j.core.JSNativeFunction;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;

/**
 * Creates an object with a built-in constructor, in the form of a pure callback whose receiver is the constructor. A
 * plan has one for each place that does so. The generated code of the plan knows it as a constant, so C2 can inline the
 * constructor and fold the allocation of an object that does not leave the iteration.
 *
 * @param constructor
 *            what the constructor does with arguments that convert without running script
 */
record NativeConstruction(JSNativeCallback.Pure constructor) implements JSNativeCallback.Pure {
    @Override
    public JSValue call(JSContext context, JSValue receiver, JSValue... arguments) {
        return constructor.call(context, JSUndefined.INSTANCE, arguments);
    }

    @Override
    public JSValue evaluate(JSContext context, JSValue receiver, int arity, double first, double second) {
        return matches(context, receiver)
                ? constructor.evaluate(context, JSUndefined.INSTANCE, arity, first, second)
                : null;
    }

    @Override
    public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
        return matches(context, receiver)
                ? constructor.evaluate(context, JSUndefined.INSTANCE, arity, first, second)
                : null;
    }

    /** Whether the variable still has the constructor, and that of the running realm. */
    private boolean matches(JSContext context, JSValue receiver) {
        return receiver instanceof JSNativeFunction function && function.getPureConstructor(context) == constructor;
    }
}
