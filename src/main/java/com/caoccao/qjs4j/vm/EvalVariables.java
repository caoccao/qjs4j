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

package com.caoccao.qjs4j.vm;

import com.caoccao.qjs4j.core.*;

/**
 * The variables that sloppy eval code declares in a function, as an object to resolve names on before the bindings and
 * the with objects around the function. A variable is there from the moment eval code declares it, for as long as it is
 * not deleted.
 */
final class EvalVariables extends JSObject {
    private final StackFrame frame;
    /** Whether only the variables that the parameter list declares are here. */
    private final boolean parameterList;

    EvalVariables(JSContext context, StackFrame frame, boolean parameterList) {
        super(context);
        this.frame = frame;
        this.parameterList = parameterList;
    }

    @Override
    public boolean delete(JSPropertyKey key, boolean throwOnFailure) {
        return parameterList ? frame.deleteParameterVar(key) : frame.deleteDynamicVarBinding(key);
    }

    /** The value of a variable, or null when there is none of that name. */
    private JSValue getVariable(JSPropertyKey key) {
        if (!key.isString()) {
            return null;
        }
        return parameterList ? frame.getParameterVar(key.asString()) : frame.getDynamicVarBinding(key.asString());
    }

    @Override
    protected JSValue getWithReceiver(JSPropertyKey key, JSValue receiver, int depth) {
        JSValue value = getVariable(key);
        return value != null ? value : JSUndefined.INSTANCE;
    }

    @Override
    public boolean hasOwnProperty(JSPropertyKey key) {
        return getVariable(key) != null;
    }

    @Override
    public void set(JSPropertyKey key, JSValue value) {
        if (parameterList) {
            frame.assignParameterVar(key, value);
        } else {
            frame.setDynamicVarBinding(key.asString(), value);
        }
    }
}
