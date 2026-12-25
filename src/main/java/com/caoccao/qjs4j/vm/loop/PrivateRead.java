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
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSSymbol;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;

/**
 * Reads a private field of an object, in the form of a pure callback. An object without the field, or with a method or
 * an accessor under the name, leaves the iteration to the interpreter.
 *
 * @param name
 *            the private name of one evaluation of a class
 */
record PrivateRead(JSSymbol name) implements JSNativeCallback.Pure {
    @Override
    public JSValue call(JSContext context, JSValue receiver, JSValue... arguments) {
        return evaluate(context, receiver, 0, JSUndefined.INSTANCE, JSUndefined.INSTANCE);
    }

    @Override
    public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
        return receiver instanceof JSObject object
                ? JSObject.PROPERTY_LAYOUT.accessPrivateField(object, name, null)
                : null;
    }
}
