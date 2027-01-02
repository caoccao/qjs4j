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

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSNativeCallback;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSValue;

/** An operator that looks for a property without reading it, in the form of a pure callback. */
enum PropertyTest implements JSNativeCallback.Pure {
    /** The operator {@code in}. The receiver is the object, and the argument is the key. */
    IN;

    @Override
    public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
        return evaluate(context, thisArg, args.length, args[0], args[0]);
    }

    @Override
    public JSValue evaluate(JSContext context, JSValue receiver, int arity, double first, double second) {
        int index = (int) first;
        return receiver instanceof JSObject object && index == first && index >= 0 ? object.testElement(index) : null;
    }

    @Override
    public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
        return receiver instanceof JSObject object ? object.testComputedProperty(first) : null;
    }
}
