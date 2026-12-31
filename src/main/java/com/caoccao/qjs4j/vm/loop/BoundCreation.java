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

import com.caoccao.qjs4j.builtins.object.FunctionPrototype;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSValue;

import java.util.Arrays;

/**
 * Creates a bound function. The values are the function that it calls, what that has as {@code this}, and the arguments
 * in front of those of the call.
 */
final class BoundCreation extends Creation {
    BoundCreation(int[] sources) {
        super(sources);
    }

    /** @return null for a name that is too long, which is an error of the script */
    @Override
    public JSValue create(JSContext context, JSValue base, JSValue[] elements) {
        JSValue result = FunctionPrototype.bind(context, elements[0], Arrays.copyOfRange(elements, 1, elements.length));
        if (context.hasPendingException()) {
            context.clearPendingException();
            return null;
        }
        return result;
    }

    @Override
    BoundCreation from(int[] sources) {
        return new BoundCreation(sources);
    }
}
