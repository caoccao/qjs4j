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
    /** The bindings among {@link #callerBindings} that a var of the eval code hides, by name. */
    private Map<String, VarRef> hiddenCallerBindings;
    /** The names that the eval code cannot assign: constants, and the names of function expressions. */
    private Set<String> immutableNames;
    private final JSEvalEnvironment parent;
    private JSObject variableObject;

    public JSEvalEnvironment(JSEvalEnvironment parent) {
        this.parent = parent;
    }

    /** Visit the bindings that {@link #getCallerBinding(String)} returns. */
    void forEachCallerBinding(CallerBindingVisitor visitor) {
        callerBindings.forEach((name, home) -> visitor.visit(name, home, constantCallerBindingNames.contains(name)));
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
     * The binding that {@link #getCallerBinding(String)} returns, or the one that a var of the eval code hid, for code
     * that has found no such var any more: it was deleted.
     *
     * @param name
     *            the name
     * @return the binding, or null when the eval exposes none by the name, or only one that cannot change
     */
    public VarRef getCallerBindingBehindVar(String name) {
        VarRef binding = callerBindings.get(name);
        if (binding == null && (!immutableNames.contains(name) || constantCallerBindingNames.contains(name))) {
            binding = hiddenCallerBindings.get(name);
        }
        return binding;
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
     * Whether an eval between the code in this environment and another eval around it exposed a binding under a name.
     * That eval has ended when the overlay of the outer one is the nearest with the name, and its caller's binding is
     * nearer all the same.
     *
     * @param name
     *            the name
     * @param outer
     *            the environment of the outer eval
     * @return true when the overlay of the outer eval has another binding under the name than the code sees
     */
    boolean hasNearerCallerBinding(String name, JSEvalEnvironment outer) {
        for (JSEvalEnvironment environment = this; environment != outer; environment = environment.parent) {
            // A binding that a var hid counts too: the code has found no such var, so it was deleted.
            if (environment.isBoundToCaller(name) || environment.hiddenCallerBindings.containsKey(name)) {
                return true;
            }
        }
        return false;
    }

    /** Whether the eval exposes a binding of its caller under a name, rather than a var of eval code. */
    boolean isBoundToCaller(String name) {
        return callerBindings.containsKey(name)
                || immutableNames.contains(name) && !hiddenCallerBindings.containsKey(name);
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

    /** Whether the binding of the caller that the eval exposes under a name is a function expression's name. */
    boolean isFunctionName(String name) {
        return immutableNames.contains(name) && !constantCallerBindingNames.contains(name)
                && !hiddenCallerBindings.containsKey(name);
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
     * Expose a binding of the caller again that a var of the eval code hid, as the var was deleted.
     *
     * @param name
     *            the name
     * @return the binding, or null when the var hid none
     */
    VarRef restoreCallerBinding(String name) {
        VarRef home = hiddenCallerBindings.remove(name);
        if (home != null && !isFunctionName(name)) {
            callerBindings.put(name, home);
        }
        return home;
    }

    /**
     * Record the caller's bindings the eval exposes. The maps are the overlay's own, so a binding a var of the eval
     * code takes over is in them too.
     *
     * @param callerBindings
     *            the variables of the caller, by name
     * @param hiddenCallerBindings
     *            those that a var of the eval code hides
     * @param immutableNames
     *            the names that cannot be assigned, also those that are bound to a value of their own
     * @param constantCallerBindingNames
     *            the names of constants
     */
    void setCallerBindings(Map<String, VarRef> callerBindings, Map<String, VarRef> hiddenCallerBindings,
            Set<String> immutableNames, Set<String> constantCallerBindingNames) {
        this.callerBindings = callerBindings;
        this.hiddenCallerBindings = hiddenCallerBindings;
        this.immutableNames = immutableNames;
        this.constantCallerBindingNames = constantCallerBindingNames;
    }

    @FunctionalInterface
    interface CallerBindingVisitor {
        void visit(String name, VarRef home, boolean constant);
    }
}
