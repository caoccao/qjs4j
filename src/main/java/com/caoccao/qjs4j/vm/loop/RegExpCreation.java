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
import com.caoccao.qjs4j.core.JSRegExp;
import com.caoccao.qjs4j.core.JSValue;

/**
 * Creates the object of a regular expression literal, in the form of a pure callback without operands. All objects
 * share the compiled pattern.
 *
 * @param template
 *            the regular expression that the compiler has created, which no script can reach
 */
record RegExpCreation(JSRegExp template) implements JSNativeCallback.Pure {
    @Override
    public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
        return context.createJSRegExp(template);
    }

    @Override
    public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
        return context.createJSRegExp(template);
    }
}
