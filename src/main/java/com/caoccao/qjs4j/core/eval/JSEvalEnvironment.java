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

package com.caoccao.qjs4j.core.eval;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.vm.VarRef;

import java.util.Map;
import java.util.Set;

/**
 * The identity of one direct eval's lexical environment. The eval code carries it, every function created inside the
 * eval inherits it, and a direct eval nested in that code gets an environment chained to it. The overlay a direct eval
 * installs on the global object is only visible to code whose environment is the eval's own or nested within it: a
 * function the eval merely calls, or one an earlier eval created, resolves its free names on its own.
 */
public final class JSEvalEnvironment {
    /** The caller's bindings the eval exposes, by name, which a direct eval's caller always has. */
    private Map<String, VarRef> callerBindings;
    /** The names among {@link #callerBindings} that are constant. */
    private Set<String> constantCallerBindingNames;
    private final JSEvalEnvironment parent;
    private JSObject variableObject;

    public JSEvalEnvironment(JSEvalEnvironment parent) {
        this.parent = parent;
    }

    /**
     * A binding of the eval's caller, or of a function enclosing it, that the eval exposes under a name: the eval code
     * reads and writes it on the overlay while it runs, and a function it created by name afterwards, as a function
     * that captured it would.
     *
     * @param name
     *            the name
     * @return the binding, or null when the eval exposes none by the name, or only one that cannot change
     */
    public VarRef getCallerBinding(String name) {
        return callerBindings.get(name);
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

    /**
     * Whether a binding {@link #getCallerBinding(String)} returns is constant.
     *
     * @param name
     *            the name of the binding
     * @return true for a {@code const} or {@code using} binding
     */
    public boolean isConstantCallerBinding(String name) {
        return constantCallerBindingNames.contains(name);
    }

    /** Whether code in this environment sees the bindings of {@code other}: it is that environment or nested in it. */
    public boolean isWithin(JSEvalEnvironment other) {
        for (JSEvalEnvironment environment = this; environment != null; environment = environment.parent) {
            if (environment == other) {
                return true;
            }
        }
        return false;
    }

    /** The variable object, or null when the eval code put nothing in it. */
    public JSObject peekVariableObject() {
        return variableObject;
    }

    /**
     * Record the caller's bindings the eval exposes. The maps are the overlay's own, so a binding a var of the eval
     * code takes over is in them too.
     */
    public void setCallerBindings(Map<String, VarRef> callerBindings, Set<String> constantCallerBindingNames) {
        this.callerBindings = callerBindings;
        this.constantCallerBindingNames = constantCallerBindingNames;
    }
}
