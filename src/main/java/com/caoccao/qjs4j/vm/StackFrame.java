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
import com.caoccao.qjs4j.core.property.GlobalVariableCache;
import com.caoccao.qjs4j.core.value.JSStackValue;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * A call frame (activation record) on the call stack, and the interpreter state of the activation running it: QuickJS
 * {@code JSStackFrame}.
 * <p>
 * One object per call carries the function's locals and captures, its program counter and operand-stack depth, and what
 * the interpreter restores when the call returns, so a call allocates a single frame object. A generator's frame is
 * suspended with its locals and resumed by a later activation, which {@link #activate} re-establishes; a frame is never
 * running in two activations at once, because a running generator cannot be resumed.
 */
public final class StackFrame {
    private static final VarRef[] EMPTY_VARREFS = new VarRef[0];

    /** {@link #freeNameScope}: the function's free names resolve in the global scope alone. */
    private static final byte FREE_NAMES_GLOBAL = 1;
    /** {@link #freeNameScope}: a module, an eval or a dynamic scope may bind a free name first. */
    private static final byte FREE_NAMES_SCOPED = 2;
    /** {@link #freeNameScope}: not worked out yet. */
    private static final byte FREE_NAMES_UNKNOWN = 0;
    final JSValue[] arguments;
    /** The function's bytecode; null in the frame of a native function. */
    final Bytecode bytecode;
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
    private final int frameDepth;
    /**
     * Operand stack depth at which the current activation's operands start: the caller's depth when it began.
     */
    int frameStackBase;
    /** {@link #resolvesFreeNamesGlobally()}, once worked out: one of the {@code FREE_NAMES_*} values. */
    private byte freeNameScope;
    private final JSFunction function;
    /**
     * The global variable cache of the last reference {@code MAKE_VAR_REF} made to a global variable, which the
     * reference's read and write use when the name they are given is the cache's. A hint, checked before each use.
     */
    GlobalVariableCache globalReference;
    /** {@link #bytecode}'s instructions. */
    final byte[] instructions;
    final JSValue[] locals;
    private VarRef[] localVarRefs;
    private JSArguments mappedArgumentsObject;
    private final JSValue newTarget;
    /** Set by an opcode that ends the activation: a return, a suspension or a tail call. */
    boolean opcodeRequestedReturn;
    /**
     * The VarRefs through which the functions a parameter list creates capture this frame's locals, when the body might
     * declare a var through eval that takes over a parameter or the function's own name; null otherwise. Each is open
     * on the same slot as a VarRef of {@link #localVarRefs}, which the body's functions capture, so the two are one
     * binding until such an eval parts them: {@link #detachParameterVarRef(int)}.
     */
    private VarRef[] parameterVarRefs;
    /** The program counter of the instruction this frame is executing, or executed last. */
    int pc;
    /** The frame that was current when the current activation began, which becomes current again when it ends. */
    StackFrame previousFrame;
    /**
     * Whether the code reads a closure variable by an index past this frame's own, which reaches a local
     * {@code CLOSE_LOC} closed (see {@link #getVarRef(int)}). Compiled code never does, and closing a local no closure
     * captured then does nothing.
     */
    private final boolean readsClosedLocals;
    /** The operand stack depth to restore when the current activation ends. */
    int restoreStackTop;
    /** The value an opcode that ended the activation produced. */
    JSValue returnValue;
    /** The caller's strict mode, restored when the current activation ends. */
    boolean savedStrictMode;
    /** The operand stack depth while a handler runs; the interpreter loop keeps it in a local in between. */
    int sp;
    private final int stackBase;
    private JSValue thisArg;
    private JSArguments unmappedArgumentsObject;
    final VarRef[] varRefs;
    /** The VM running the current activation. */
    VirtualMachine virtualMachine;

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
            this.bytecode = bytecodeFunc.getBytecode();
            this.instructions = bytecode.getInstructions();
            localCount = bytecode.getLocalCount();
        } else {
            this.bytecode = null;
            this.instructions = null;
        }

        if (localCount > 0) {
            JSBytecodeFunction bytecodeFunction = (JSBytecodeFunction) function;
            // Snapshot only the actual arguments from the caller's reusable buffer.
            JSValue[] actualArguments = argCount == 0 ? JSValue.NO_ARGS : new JSValue[argCount];
            System.arraycopy(args, 0, actualArguments, 0, argCount);
            // A full array copy lets the JVM allocate and populate locals together. Retain only the supplied
            // simple parameters. Missing parameters and body locals start as undefined.
            JSValue[] bindings = Arrays.copyOf(actualArguments, localCount, JSValue[].class);
            int suppliedParameters = Math.min(argCount, positionalParameterCount(bytecodeFunction));
            for (int i = suppliedParameters; i < localCount; i++) {
                bindings[i] = JSUndefined.INSTANCE;
            }
            int selfLocalIndex = bytecodeFunction.getSelfLocalIndex();
            if (selfLocalIndex >= 0 && selfLocalIndex < localCount) {
                bindings[selfLocalIndex] = function;
            }
            this.arguments = actualArguments;
            this.locals = bindings;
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
        this.caller = caller;
        this.dynamicVarBindings = null;
        this.dynamicVarBindingLocalIndexes = null;
        this.readsClosedLocals = bytecode != null && bytecode.getVarRefOperandLimit() > varRefs.length;
    }

    /**
     * Begin an activation of this frame: its first, or the resumption of a suspended generator.
     *
     * @param virtualMachine
     *            the VM running the activation
     * @param previousFrame
     *            the frame current when the activation begins
     * @param frameStackBase
     *            the operand stack depth at which the activation's operands start
     * @param restoreStackTop
     *            the operand stack depth to restore when the activation ends
     * @param savedStrictMode
     *            the caller's strict mode, restored when the activation ends
     */
    void activate(VirtualMachine virtualMachine, StackFrame previousFrame, int frameStackBase, int restoreStackTop,
            boolean savedStrictMode) {
        this.virtualMachine = virtualMachine;
        this.previousFrame = previousFrame;
        this.frameStackBase = frameStackBase;
        this.restoreStackTop = restoreStackTop;
        this.savedStrictMode = savedStrictMode;
        this.opcodeRequestedReturn = false;
        this.returnValue = null;
        this.pc = 0;
        this.sp = 0;
    }

    /**
     * Move past the current instruction. Handlers advance the program counter in one of three ways: a handler of a
     * single one-byte opcode increments {@link #pc}; a handler shared by opcodes of different sizes calls this; and a
     * handler that read {@link #pc} into a local before decoding its operands stores {@code pc + op.getSize()}.
     */
    void advance(Opcode op) {
        pc += op.getSize();
    }

    CallStack beginStackOpcode() {
        CallStack stack = virtualMachine.valueStack;
        stack.stackTop = sp;
        return stack;
    }

    boolean capturePendingException() {
        JSContext context = virtualMachine.context;
        if (context.hasPendingException()) {
            virtualMachine.pendingException = context.takePendingException();
            return true;
        }
        return false;
    }

    /**
     * Close a local variable, following QuickJS close_var_refs pattern. Detaches any VarRef for this local from the
     * locals array, freezing its current value. This enables per-iteration binding in for loops: closures from
     * different iterations each get their own frozen value. Also makes the local accessible via getVarRef() for TDZ
     * checks.
     * <p>
     * A local no closure has captured has no VarRef to detach, and closing it does nothing, as in QuickJS: a loop whose
     * body creates no closure allocates nothing per iteration. The exception is code that reads the local afterwards by
     * a closure variable index past the frame's own closure variables, which compiled code never uses: it still sees
     * the value the local had when it was closed.
     */
    public void closeLocal(int index) {
        VarRef ref = localVarRefs == null || index < 0 || index >= localVarRefs.length ? null : localVarRefs[index];
        if (ref == null) {
            if (readsClosedLocals) {
                closeUncapturedLocal(index);
            }
            return;
        }
        closeVarRef(index, ref);
    }

    /** Close a local no closure captured, for code that reads it afterwards by a closure variable index. */
    private void closeUncapturedLocal(int index) {
        if (index >= varRefs.length && index < locals.length && index < bytecode.getVarRefOperandLimit()) {
            closeVarRef(index, getOrCreateLocalVarRef(index));
        }
    }

    private void closeVarRef(int index, VarRef ref) {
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
     * Closing only a loop head's bindings between iterations would make every {@code let}, {@code const} or class
     * declared inside a loop body one binding for the whole loop:
     * {@code for (let i = 0; i < 3; i++) { const k = i; fs.push(() => k) }} would make three closures that all return
     * 2.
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

    void failStackTypeError(Opcode op, String message) {
        raiseTypeError(message);
        virtualMachine.valueStack.push(JSUndefined.INSTANCE);
        finishStackOpcode(op);
    }

    /** Publish the next instruction and the operand stack depth after a handler completes. */
    void finishOpcode(int nextPc, int stackPointer) {
        sp = stackPointer;
        pc = nextPc;
    }

    void finishOpcode(Opcode op, int stackPointer) {
        finishOpcode(pc + op.getSize(), stackPointer);
    }

    /** A handler using CallStack.push/pop takes its final depth from that stack. */
    void finishStackOpcode(int nextPc) {
        finishOpcode(nextPc, virtualMachine.valueStack.stackTop);
    }

    void finishStackOpcode(Opcode op) {
        finishOpcode(op, virtualMachine.valueStack.stackTop);
    }

    /** A getter or call can grow the backing stack while it runs. Publish to its current array. */
    void finishWithResult(Opcode op, int resultSlot, JSValue value) {
        virtualMachine.valueStack.stack[resultSlot] = value;
        finishOpcode(op, resultSlot + 1);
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
     *
     * @return the program counter
     */
    public int getProgramCounter() {
        return pc;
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

    /**
     * Whether eval code has declared a var in this frame's function, which a captured name can then denote instead of
     * the capture.
     *
     * @return true when the frame has a dynamic var binding or an alias of one
     */
    boolean hasDynamicVarBindings() {
        return dynamicVarBindings != null || dynamicVarBindingLocalIndexes != null;
    }

    /** Decode an index from the four compact opcodes or the following u16 operand. */
    int indexOperand(Opcode op, Opcode firstCompact) {
        return op.getSize() == 1 ? op.getCode() - firstCompact.getCode() : operandU16();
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

    int operandI32() {
        return bytecode.readU32(pc + 1);
    }

    int operandU16() {
        return bytecode.readU16(pc + 1);
    }

    int operandU8() {
        return bytecode.readU8(pc + 1);
    }

    JSValue peek(int offset) {
        return (JSValue) stack()[sp - 1 - offset];
    }

    JSValue pop() {
        return (JSValue) stack()[--sp];
    }

    JSStackValue popStackValue() {
        return stack()[--sp];
    }

    void push(JSValue value) {
        pushStackValue(value);
    }

    void pushStackValue(JSStackValue value) {
        CallStack valueStack = virtualMachine.valueStack;
        if (sp >= valueStack.stack.length) {
            valueStack.stackTop = sp;
            valueStack.pushStackValue(value);
            sp = valueStack.stackTop;
        } else {
            valueStack.stack[sp++] = value;
        }
    }

    void raiseReferenceError(String message) {
        setErrorAsPending(virtualMachine.context.throwReferenceError(message));
    }

    void raiseTypeError(String message) {
        setErrorAsPending(virtualMachine.context.throwTypeError(message));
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
     * Whether the function's free names resolve in the global scope alone, which the global variable caches need: a
     * property of the function, worked out at the activation's first global access rather than when it starts, since
     * most activations, a comparator's or a callback's, make none.
     *
     * @return true when a free name is a global binding or nothing
     */
    boolean resolvesFreeNamesGlobally() {
        byte scope = freeNameScope;
        if (scope == FREE_NAMES_UNKNOWN) {
            scope = function instanceof JSBytecodeFunction bytecodeFunction
                    && bytecodeFunction.resolvesFreeNamesGlobally() ? FREE_NAMES_GLOBAL : FREE_NAMES_SCOPED;
            freeNameScope = scope;
        }
        return scope == FREE_NAMES_GLOBAL;
    }

    /**
     * Record that a closure created here keeps this frame as its direct-eval scope (see {@link #closeVarRefsOnExit()}).
     */
    public void retainForEvalDynamicScope() {
        evalDynamicScopeRetained = true;
    }

    void set(int offset, JSValue value) {
        virtualMachine.valueStack.stack[sp - 1 - offset] = value;
    }

    /**
     * Write an argument and its corresponding simple parameter binding, if any.
     */
    public void setArgument(int index, JSValue value) {
        if (index >= 0 && index < arguments.length) {
            arguments[index] = value;
            if (index < locals.length && function instanceof JSBytecodeFunction bytecodeFunction
                    && index < positionalParameterCount(bytecodeFunction)) {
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

    void setErrorAsPending(JSValue errorValue) {
        virtualMachine.pendingException = errorValue;
        virtualMachine.context.clearPendingException();
    }

    public void setProgramCounter(int pc) {
        this.pc = pc;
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

    /** Compact integer and jump instructions carry a signed byte or short. */
    int signedCompactOperand(Opcode op) {
        return op.getSize() == 2 ? instructions[pc + 1] : (short) operandU16();
    }

    /**
     * The backing array. JavaScript run by a handler (a getter, a call, a coercion) can replace it when the stack
     * grows, so a handler that has run JavaScript reads it again before writing a result.
     */
    JSStackValue[] stack() {
        return virtualMachine.valueStack.stack;
    }

    /**
     * The backing array, grown first if it cannot hold {@code count} more operands above {@link #sp}. A handler that
     * writes past {@link #sp} directly takes its array from here; past the ceiling this raises the same
     * {@code RangeError} as {@link #push(JSValue)}.
     */
    JSStackValue[] stackWithRoom(int count) {
        CallStack valueStack = virtualMachine.valueStack;
        if (sp + count > valueStack.stack.length) {
            valueStack.stackTop = sp;
            valueStack.ensureCapacity(sp + count);
        }
        return valueStack.stack;
    }

    /** The VM supplies simple parameter locals. Non-simple lists bind their locals from GET_ARG and REST. */
    private static int positionalParameterCount(JSBytecodeFunction function) {
        return function.hasParameterExpressions() ? 0 : Math.max(0, function.getLength());
    }
}
