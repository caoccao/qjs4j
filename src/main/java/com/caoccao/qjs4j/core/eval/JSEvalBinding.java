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

package com.caoccao.qjs4j.core.eval;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.vm.VarRef;
import com.caoccao.qjs4j.vm.VirtualMachine;

/**
 * A binding around the call of a direct eval, which the eval code reads and writes in place.
 *
 * @param name
 *            the name
 * @param variable
 *            the variable, which it shares with the functions that capture it
 * @param kind
 *            what an assignment does
 */
public record JSEvalBinding(String name, VarRef variable, Kind kind) {
    /**
     * Read the binding.
     *
     * @param context
     *            the realm of the code
     * @return the value; undefined, with a pending ReferenceError, for a binding in its temporal dead zone
     */
    public JSValue get(JSContext context) {
        JSValue value = variable.get();
        if (VirtualMachine.isUninitializedMarker(value)) {
            throwUninitialized(context);
            return JSUndefined.INSTANCE;
        }
        return value;
    }

    /**
     * Assign the binding. One in its temporal dead zone rejects the assignment before anything else, a constant's
     * included.
     *
     * @param context
     *            the realm of the code, which has a pending exception when the assignment fails
     * @param value
     *            the value
     */
    public void set(JSContext context, JSValue value) {
        if (VirtualMachine.isUninitializedMarker(variable.get())) {
            throwUninitialized(context);
        } else if (kind == Kind.VARIABLE) {
            variable.set(value);
        } else if (kind == Kind.CONSTANT || context.isStrictMode()) {
            context.throwTypeError("Assignment to constant variable.");
        }
    }

    private void throwUninitialized(JSContext context) {
        context.throwReferenceError("Cannot access '" + name + "' before initialization");
    }

    /** What an assignment does. */
    public enum Kind {
        /** It throws: a {@code const} or {@code using} binding. */
        CONSTANT,
        /** It throws in strict code and has no effect in other code: the own name of a function expression. */
        FUNCTION_NAME,
        /** It gives the variable another value. */
        VARIABLE
    }
}
