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
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.vm.VarRef;

import java.util.HashMap;
import java.util.Map;

/**
 * The bindings around the call of a direct eval, by name. The code of the eval looks its free names up here, as do the
 * functions it creates, also after the eval has returned: a loop's binding stays that of the iteration that called
 * eval. The environment of an eval that eval code calls is nested in the one of that code. The variables that sloppy
 * eval code declares in a function are not here but in the function's frame, which is asked first.
 */
public final class JSEvalEnvironment {
    private final Map<String, JSEvalBinding> bindings = new HashMap<>();
    private final JSEvalEnvironment parent;
    private JSObject variableObject;

    /**
     * @param parent
     *            the environment that the calling function has, as eval code created it, or null
     */
    JSEvalEnvironment(JSEvalEnvironment parent) {
        this.parent = parent;
    }

    /** Bind a name, in place of a binding it has. */
    void bind(String name, VarRef variable, JSEvalBinding.Kind kind) {
        bindings.put(name, new JSEvalBinding(name, variable, kind));
    }

    /**
     * The nearest binding of a name around the call.
     *
     * @param name
     *            the name
     * @return the binding, or null when there is none before the bindings of the module or the global scope
     */
    public JSEvalBinding getBinding(String name) {
        for (JSEvalEnvironment environment = this; environment != null; environment = environment.parent) {
            JSEvalBinding binding = environment.bindings.get(name);
            if (binding != null) {
                return binding;
            }
        }
        return null;
    }

    /**
     * The object the eval code puts the functions in whose var bindings a simple catch parameter of the caller's hides
     * from it (Annex B.3.4), for the eval to give them to the bindings once the code has run: QuickJS's variable
     * object, {@code OP_SPECIAL_OBJECT_VAR_OBJECT}, for those names only.
     *
     * @param context
     *            the context that creates the object the first time
     * @return the object
     */
    public JSObject getVariableObject(JSContext context) {
        if (variableObject == null) {
            variableObject = context.createJSObject();
        }
        return variableObject;
    }

    /** Whether this environment itself, not one around it, binds a name. */
    boolean isBound(String name) {
        return bindings.containsKey(name);
    }

    /** The variable object, or null when the eval code put nothing in it. */
    JSObject peekVariableObject() {
        return variableObject;
    }
}
