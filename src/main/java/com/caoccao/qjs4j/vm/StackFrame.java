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

import java.util.HashMap;
import java.util.Map;

/**
 * Represents a call frame (activation record) on the call stack.
 */
public final class StackFrame {
    private static final VarRef[] EMPTY_VARREFS = new VarRef[0];

    private final JSValue[] arguments;
    private final StackFrame caller;
    private VarRef[] closedVarRefs;
    private final JSValue[] closureVars;
    /**
     * Whether this frame has started defining a class with private names. Only then can its operand stack hold the
     * constructor whose private-name remap the class body's closures and private names take, so a frame that has not
     * creates closures without searching its operand stack. It lives on the frame rather than the activation because a
     * class body can await, and a resumed frame is still defining its class.
     */
    private boolean definingPrivateNameClass;
    private VarRef derivedThisRef;
    private Map<String, Integer> dynamicVarBindingLocalIndexes;
    private Map<String, JSValue> dynamicVarBindings;
    private boolean enteredThroughNative;
    /**
     * Whether a closure keeps this frame as the scope its direct {@code eval} resolves names in. Such a closure reads
     * and writes this frame's locals by name after the frame exits, so the frame's VarRefs must stay attached to them.
     */
    private boolean evalDynamicScopeRetained;
    /**
     * The activation running this frame, whose program counter is current while the frame is on the stack.
     */
    private ExecutionContext executionContext;
    private final int frameDepth;
    private final JSFunction function;
    private final JSValue[] locals;
    private VarRef[] localVarRefs;
    private JSArguments mappedArgumentsObject;
    private final JSValue newTarget;
    /**
     * The VarRefs through which the functions a parameter list creates capture this frame's locals, when the body might
     * declare a var through eval that takes over a parameter or the function's own name; null otherwise. Each is open
     * on the same slot as a VarRef of {@link #localVarRefs}, which the body's functions capture, so the two are one
     * binding until such an eval parts them: {@link #detachParameterVarRef(int)}.
     */
    private VarRef[] parameterVarRefs;
    private int programCounter;
    private final int stackBase;
    private JSValue thisArg;
    private JSArguments unmappedArgumentsObject;
    private final VarRef[] varRefs;

    /**
     * Create a stack frame for a function call.
     *
     * @param args
     *            argument values — may be a reusable buffer; values are copied into arguments and locals, so the caller
     *            can reuse the array after this returns.
     * @param argCount
     *            the actual number of arguments (may be &lt; args.length when a shared buffer is used)
     */
    public StackFrame(JSFunction function, JSValue thisArg, JSValue[] args, int argCount, StackFrame caller,
            JSValue newTarget, int stackBase) {
        this.function = function;
        this.thisArg = thisArg;
        this.newTarget = newTarget;
        this.stackBase = stackBase;
        if (caller == null) {
            frameDepth = 1;
        } else {
            frameDepth = caller.frameDepth + 1;
        }

        // Allocate locals array based on function's local count
        // For bytecode functions, get local count from bytecode metadata
        // For native functions, just use args
        int localCount = 0;
        if (function instanceof JSBytecodeFunction bytecodeFunc) {
            localCount = bytecodeFunc.getBytecode().getLocalCount();
        }

        if (localCount > 0) {
            // Create owned copy of arguments from the (possibly shared) buffer.
            // Arguments and locals are separate arrays: GET_ARG reads arguments,
            // GET_LOC reads locals. SET_LOC_UNINITIALIZED may overwrite locals
            // for default-parameter TDZ, but arguments must retain original values.
            this.arguments = new JSValue[argCount];
            System.arraycopy(args, 0, this.arguments, 0, argCount);
            this.locals = new JSValue[localCount];
            System.arraycopy(args, 0, this.locals, 0, Math.min(argCount, localCount));
            // Initialize remaining locals to undefined
            for (int i = argCount; i < localCount; i++) {
                this.locals[i] = JSUndefined.INSTANCE;
            }
            if (function instanceof JSBytecodeFunction bytecodeFunction) {
                int selfLocalIndex = bytecodeFunction.getSelfLocalIndex();
                if (selfLocalIndex >= 0 && selfLocalIndex < localCount) {
                    this.locals[selfLocalIndex] = function;
                }
            }
        } else if (function instanceof JSBytecodeFunction) {
            // A bytecode function with no locals still receives the VM's shared reusable buffer
            // (CallOpcodes.call borrows it whenever the callee is a JSBytecodeFunction). Aliasing
            // it here would let the next borrow — by anything this frame calls — silently rewrite
            // this frame's arguments. Take an owned copy; argCount is 0 or a handful of slots.
            this.arguments = argCount == 0 ? JSValue.NO_ARGS : new JSValue[argCount];
            System.arraycopy(args, 0, this.arguments, 0, argCount);
            this.locals = this.arguments;
        } else {
            // Native functions are always passed an array allocated for the call, never the
            // shared buffer, so it can be adopted directly.
            this.arguments = args;
            this.locals = args;
        }

        // Initialize closure variable references
        // Prefer VarRef[] (reference-based) over JSValue[] (value-based)
        if (function instanceof JSBytecodeFunction bytecodeFunc) {
            VarRef[] funcVarRefs = bytecodeFunc.getVarRefs();
            if (funcVarRefs != null) {
                this.varRefs = funcVarRefs;
                this.closureVars = JSValue.NO_ARGS;
            } else if (bytecodeFunc.getClosureVars() != null) {
                this.closureVars = bytecodeFunc.getClosureVars();
                this.varRefs = EMPTY_VARREFS;
            } else {
                this.closureVars = JSValue.NO_ARGS;
                this.varRefs = EMPTY_VARREFS;
            }
        } else {
            this.closureVars = JSValue.NO_ARGS;
            this.varRefs = EMPTY_VARREFS;
        }
        this.programCounter = 0;
        this.executionContext = null;
        this.caller = caller;
        this.dynamicVarBindings = null;
        this.dynamicVarBindingLocalIndexes = null;
    }

    /**
     * Close a local variable, following QuickJS close_var_refs pattern. Detaches any VarRef for this local from the
     * locals array, freezing its current value. This enables per-iteration binding in for loops: closures from
     * different iterations each get their own frozen value. Also makes the local accessible via getVarRef() for TDZ
     * checks.
     */
    public void closeLocal(int index) {
        if (index < 0 || index >= locals.length) {
            return;
        }

        // Get existing VarRef or create one
        VarRef ref;
        if (localVarRefs != null && index < localVarRefs.length && localVarRefs[index] != null) {
            ref = localVarRefs[index];
        } else {
            ref = getOrCreateLocalVarRef(index);
        }

        // Detach from locals array — copies current value to standalone storage
        ref.close();

        // Clear localVarRefs entry so next FCLOSURE creates a fresh VarRef
        localVarRefs[index] = null;

        // Store the closed VarRef for access via getVarRef (needed for TDZ checks)
        if (closedVarRefs == null) {
            closedVarRefs = new VarRef[locals.length];
        }
        closedVarRefs[index] = ref;
    }

    /**
     * Close the VarRefs still open on this frame's locals as the frame exits: QuickJS {@code close_var_refs}.
     * <p>
     * A captured local is a VarRef into this frame's {@code locals} array, and a closure that outlives the call kept
     * that whole array alive, with every uncaptured local in it: 3,000 closures that each captured one number pinned
     * 3,000 large arrays nobody could reach. Closing moves each captured value into its VarRef, so the frame's array is
     * released. The table is null for a frame that created no closure, so the usual cost is one null check.
     * <p>
     * A frame a closure keeps as its direct-eval scope is left as it is, because that closure resolves this frame's
     * locals by name later, and so is a frame that aliases eval-declared names onto its locals.
     */
    void closeVarRefsOnExit() {
        VarRef[] refs = localVarRefs;
        if (refs == null || evalDynamicScopeRetained || dynamicVarBindingLocalIndexes != null) {
            return;
        }
        VarRef[] parameterRefs = parameterVarRefs;
        if (parameterRefs != null) {
            // Each one and its twin are still one binding: an eval that parted them would have made the frame alias the
            // name, which returned above, and no scope closed the twin, since a parameter list opens none.
            for (int i = 0; i < parameterRefs.length; i++) {
                VarRef parameterRef = parameterRefs[i];
                if (parameterRef != null) {
                    parameterRef.closeWith(refs[i]);
                    refs[i] = null;
                }
            }
            parameterVarRefs = null;
        }
        for (VarRef ref : refs) {
            if (ref != null) {
                ref.close();
            }
        }
        localVarRefs = null;
    }

    /**
     * Detach the open {@link VarRef} an earlier entry into a scope left on one of its locals, as the scope is entered
     * again: closures created during the earlier entry keep the binding they captured, with its value, and closures
     * created now share a fresh one.
     * <p>
     * Only a loop head's bindings used to be closed between iterations, so every {@code let}, {@code const} or class
     * declared inside a loop body was one binding for the whole loop:
     * {@code for (let i = 0; i < 3; i++) { const k = i; fs.push(() => k) }} made three closures that all returned 2.
     *
     * @param index
     *            the local slot index
     */
    public void detachLocalVarRef(int index) {
        // The slot index comes from the compiler, so it is in range whenever the table exists.
        if (localVarRefs != null) {
            VarRef ref = localVarRefs[index];
            if (ref != null) {
                ref.close();
                localVarRefs[index] = null;
            }
        }
    }

    /**
     * Part the parameter list's binding of a local from the body's, as eval code declares a var of the body that takes
     * the local over: the functions the parameter list created keep the parameter, with its value, and the body's,
     * those created before included, see the var in the local.
     *
     * @param index
     *            the local slot index
     */
    public void detachParameterVarRef(int index) {
        if (parameterVarRefs != null) {
            VarRef ref = parameterVarRefs[index];
            if (ref != null) {
                ref.close();
                parameterVarRefs[index] = null;
            }
        }
    }

    /**
     * Read a single argument value by index. Reads from the arguments array (not locals), so TDZ markers set by
     * SET_LOC_UNINITIALIZED do not affect the result.
     */
    public JSValue getArgument(int index) {
        if (index >= 0 && index < arguments.length) {
            JSValue value = arguments[index];
            return value != null ? value : JSUndefined.INSTANCE;
        }
        return JSUndefined.INSTANCE;
    }

    /**
     * Return the argument count (number of arguments actually passed to this call).
     */
    public int getArgumentCount() {
        return arguments.length;
    }

    /**
     * Return the original arguments array. For bytecode functions this is a separate owned copy that is never modified
     * by LOC opcodes, preserving pre-default-parameter values.
     */
    public JSValue[] getArguments() {
        return arguments;
    }

    public JSArguments getArgumentsObject(boolean mapped) {
        return mapped ? mappedArgumentsObject : unmappedArgumentsObject;
    }

    public StackFrame getCaller() {
        return caller;
    }

    public VarRef getDerivedThisRef() {
        return derivedThisRef;
    }

    public JSValue getDynamicVarBinding(String name) {
        if (dynamicVarBindingLocalIndexes != null) {
            Integer localIndex = dynamicVarBindingLocalIndexes.get(name);
            if (localIndex != null && localIndex >= 0 && localIndex < locals.length) {
                return locals[localIndex];
            }
        }
        if (dynamicVarBindings == null) {
            return null;
        }
        return dynamicVarBindings.get(name);
    }

    /**
     * The local a dynamic var binding is, when eval code declared a var named like one of this frame's locals.
     *
     * @param name
     *            the name
     * @return the slot, or -1 when the name aliases no local
     */
    int getDynamicVarBindingAliasIndex(String name) {
        Integer localIndex = dynamicVarBindingLocalIndexes != null ? dynamicVarBindingLocalIndexes.get(name) : null;
        return localIndex != null ? localIndex : -1;
    }

    public Map<String, JSValue> getDynamicVarBindings() {
        return dynamicVarBindings;
    }

    public int getFrameDepth() {
        return frameDepth;
    }

    public JSFunction getFunction() {
        return function;
    }

    /**
     * The frame of the code that lexically encloses this frame's function, where a name the function did not capture is
     * looked up by name: the caller of direct-eval code, or the frame that created a function that looks names up by
     * frame. Any other function's enclosing bindings are its captures, so it has none.
     *
     * @return the frame, or null
     */
    public StackFrame getLexicalParentFrame() {
        JSBytecodeFunction bytecodeFunction = (JSBytecodeFunction) function;
        if (bytecodeFunction.isDirectEvalCode()) {
            return caller;
        }
        return bytecodeFunction.isEvalDynamicScopeLookupEnabled() ? bytecodeFunction.getEvalDynamicScopeFrame() : null;
    }

    /**
     * What this frame's function sees of the locals of {@link #getLexicalParentFrame()}.
     *
     * @return the locals in scope where the function was created, or, for direct-eval code, where eval was called
     */
    public DirectEvalScope getLexicalParentScope() {
        return ((JSBytecodeFunction) function).getEvalDynamicScope();
    }

    public JSValue[] getLocals() {
        return locals;
    }

    public JSValue getNewTarget() {
        return newTarget;
    }

    /**
     * Get or create a VarRef for a local variable at the given index. Used during FCLOSURE to create shared references
     * for captured locals. Multiple closures capturing the same local will share the same VarRef.
     */
    public VarRef getOrCreateLocalVarRef(int localIndex) {
        if (localVarRefs == null) {
            localVarRefs = new VarRef[locals.length];
        }
        if (localVarRefs[localIndex] == null) {
            localVarRefs[localIndex] = new VarRef(locals, localIndex);
        }
        return localVarRefs[localIndex];
    }

    /**
     * Get or create the VarRef through which a function created by the parameter list captures a local, when the body
     * might take the local over with a var that eval code declares. The body's functions capture the local through
     * another VarRef open on the same slot, created with this one, so that the two can be parted:
     * {@link #detachParameterVarRef(int)}.
     */
    public VarRef getOrCreateParameterVarRef(int localIndex) {
        if (parameterVarRefs == null) {
            parameterVarRefs = new VarRef[locals.length];
        }
        VarRef ref = parameterVarRefs[localIndex];
        if (ref == null) {
            ref = new VarRef(locals, localIndex);
            parameterVarRefs[localIndex] = ref;
            getOrCreateLocalVarRef(localIndex);
        }
        return ref;
    }

    /**
     * The program counter of the instruction this frame is executing, or last executed.
     * <p>
     * While the frame runs, the interpreter keeps the count in its activation rather than here, so a frame that called
     * another — the frames a stack trace walks — answers from that activation.
     *
     * @return the program counter
     */
    public int getProgramCounter() {
        return executionContext != null ? executionContext.pc : programCounter;
    }

    public int getStackBase() {
        return stackBase;
    }

    public JSValue getThisArg() {
        return thisArg;
    }

    /**
     * The frame whose variable environment a var of the code running in this frame is in: this frame, unless it runs
     * sloppy direct-eval code, whose variable environment is its caller's (ES2024 PerformEval step 16).
     *
     * @return the frame, a function's or a script's
     */
    public StackFrame getVariableEnvironmentFrame() {
        StackFrame frame = this;
        // Direct-eval code runs in a frame of its own, called by the bytecode frame that called eval.
        while (((JSBytecodeFunction) frame.function).isDirectEvalCode()
                && !((JSBytecodeFunction) frame.function).isStrict()) {
            frame = frame.caller;
        }
        return frame;
    }

    /**
     * Get a closure variable by index. Checks VarRefs (from FCLOSURE) first, then closed VarRefs (from CLOSE_LOC), then
     * falls back to direct JSValue access (class methods, legacy). VarRefs must be checked before closedVarRefs because
     * they use different index spaces (VarRef indices vs local indices) that can collide.
     */
    public JSValue getVarRef(int index) {
        // Use VarRef if available (reference-based capture from FCLOSURE)
        if (index >= 0 && index < varRefs.length) {
            return varRefs[index].get();
        }
        // Check closed VarRefs (from CLOSE_LOC — promotes local to var ref space)
        if (closedVarRefs != null && index >= 0 && index < closedVarRefs.length) {
            VarRef ref = closedVarRefs[index];
            if (ref != null) {
                return ref.get();
            }
        }
        // Fall back to direct JSValue access (class methods, legacy)
        if (index >= 0 && index < closureVars.length) {
            JSValue value = closureVars[index];
            return value != null ? value : JSUndefined.INSTANCE;
        }
        return JSUndefined.INSTANCE;
    }

    /**
     * Get the VarRef at the given closure variable index. Used during FCLOSURE to share VarRef objects with child
     * closures.
     */
    public VarRef getVarRefCell(int index) {
        if (index >= 0 && index < varRefs.length) {
            return varRefs[index];
        }
        return null;
    }

    public boolean hasDynamicVarBinding(String name) {
        if (dynamicVarBindingLocalIndexes != null && dynamicVarBindingLocalIndexes.containsKey(name)) {
            return true;
        }
        return dynamicVarBindings != null && dynamicVarBindings.containsKey(name);
    }

    public boolean hasDynamicVarBindingAlias(String name) {
        return dynamicVarBindingLocalIndexes != null && dynamicVarBindingLocalIndexes.containsKey(name);
    }

    boolean isDefiningPrivateNameClass() {
        return definingPrivateNameClass;
    }

    /**
     * Whether a native function called this frame's function, rather than script: the legacy {@code caller} accessor
     * then reports no caller, as V8 does, since the frame below belongs to the code that called the native function.
     *
     * @return true when entered through a native function
     */
    public boolean isEnteredThroughNative() {
        return enteredThroughNative;
    }

    void markDefiningPrivateNameClass() {
        definingPrivateNameClass = true;
    }

    void markEnteredThroughNative() {
        enteredThroughNative = true;
    }

    public boolean removeDynamicVarBinding(String name) {
        if (hasDynamicVarBindingAlias(name)) {
            return false;
        }
        if (dynamicVarBindings == null) {
            return false;
        }
        return dynamicVarBindings.remove(name) != null;
    }

    /**
     * Record that a closure created here keeps this frame as its direct-eval scope (see {@link #closeVarRefsOnExit()}).
     */
    public void retainForEvalDynamicScope() {
        evalDynamicScopeRetained = true;
    }

    /**
     * Write a single argument value by index. Writes to both arguments and locals to keep them in sync for PUT_ARG.
     */
    public void setArgument(int index, JSValue value) {
        if (index >= 0 && index < arguments.length) {
            arguments[index] = value;
            if (index < locals.length) {
                locals[index] = value;
            }
        }
    }

    public void setArgumentsObject(boolean mapped, JSArguments argumentsObject) {
        if (mapped) {
            mappedArgumentsObject = argumentsObject;
        } else {
            unmappedArgumentsObject = argumentsObject;
        }
    }

    public void setDerivedThisRef(VarRef derivedThisRef) {
        this.derivedThisRef = derivedThisRef;
    }

    public void setDynamicVarBinding(String name, JSValue value) {
        if (dynamicVarBindingLocalIndexes != null) {
            Integer localIndex = dynamicVarBindingLocalIndexes.get(name);
            if (localIndex != null && localIndex >= 0 && localIndex < locals.length) {
                locals[localIndex] = value;
                return;
            }
        }
        if (dynamicVarBindings == null) {
            dynamicVarBindings = new HashMap<>();
        }
        dynamicVarBindings.put(name, value);
    }

    public void setDynamicVarBindingAlias(String name, int localIndex) {
        if (localIndex < 0 || localIndex >= locals.length) {
            return;
        }
        if (dynamicVarBindingLocalIndexes == null) {
            dynamicVarBindingLocalIndexes = new HashMap<>();
        }
        dynamicVarBindingLocalIndexes.put(name, localIndex);
    }

    void setExecutionContext(ExecutionContext executionContext) {
        this.executionContext = executionContext;
    }

    public void setProgramCounter(int pc) {
        this.programCounter = pc;
    }

    public void setThisArg(JSValue thisArg) {
        this.thisArg = thisArg;
    }

    /**
     * Set a closure variable by index. Checks VarRefs first, then closed VarRefs, then falls back to direct access.
     * VarRefs must be checked before closedVarRefs because they use different index spaces (VarRef indices vs local
     * indices) that can collide.
     */
    public void setVarRef(int index, JSValue value) {
        // Use VarRef if available (reference-based capture)
        if (index >= 0 && index < varRefs.length) {
            varRefs[index].set(value);
            return;
        }
        // Check closed VarRefs (from CLOSE_LOC)
        if (closedVarRefs != null && index >= 0 && index < closedVarRefs.length) {
            VarRef ref = closedVarRefs[index];
            if (ref != null) {
                ref.set(value);
                return;
            }
        }
        // Fall back to direct JSValue access (class methods, legacy)
        if (index >= 0 && index < closureVars.length) {
            closureVars[index] = value;
        }
    }
}
