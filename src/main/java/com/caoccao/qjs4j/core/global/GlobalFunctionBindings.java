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

package com.caoccao.qjs4j.core.global;

import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.JSPropertyDescriptor;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.exceptions.JSException;

import java.util.Set;

/** Global function and var declaration checks shared by script, direct and indirect eval. */
public final class GlobalFunctionBindings {
    private GlobalFunctionBindings() {
    }

    public static void checkEvalVariables(JSObject global, Set<String> variables, Set<String> functions) {
        for (String name : variables) {
            if (!functions.contains(name)) {
                checkVar(global, name);
            }
        }
    }

    /** CanDeclareGlobalFunction, with an exception when the global object cannot take the function. */
    public static void checkFunction(JSObject global, String name) {
        JSPropertyDescriptor existing = global.getOwnPropertyDescriptor(JSPropertyKey.fromString(name));
        if (existing == null) {
            checkVar(global, name);
        } else if (!existing.isConfigurable()
                && (existing.isAccessorDescriptor() || !existing.isWritable() || !existing.isEnumerable())) {
            throw new JSException(
                    global.getContext().throwTypeError("Identifier '" + name + "' has already been declared"));
        }
    }

    /** CanDeclareGlobalVar, with an exception when the global object cannot take the variable. */
    public static void checkVar(JSObject global, String name) {
        if (!global.isExtensible() && !global.hasOwnProperty(JSPropertyKey.fromString(name))) {
            throw new JSException(
                    global.getContext().throwTypeError("Cannot add property " + name + ", object is not extensible"));
        }
    }

    /** CreateGlobalVarBinding for a var of eval code, which can be deleted. One that exists keeps its value. */
    public static void createEvalVar(JSObject global, String name) {
        JSPropertyKey key = JSPropertyKey.fromString(name);
        if (!global.hasOwnProperty(key)) {
            global.defineProperty(key, JSUndefined.INSTANCE, JSPropertyDescriptor.DataState.All);
        }
    }

    /** Create the global binding of a function of eval code, which the code gives the function to. */
    public static void prepareEvalFunction(JSObject global, String name) {
        JSPropertyKey key = JSPropertyKey.fromString(name);
        JSPropertyDescriptor existing = global.getOwnPropertyDescriptor(key);
        if (existing == null || existing.isConfigurable()) {
            JSValue value = existing != null && existing.hasValue() ? existing.getValue() : JSUndefined.INSTANCE;
            global.createDataProperty(key, value);
        }
    }
}
