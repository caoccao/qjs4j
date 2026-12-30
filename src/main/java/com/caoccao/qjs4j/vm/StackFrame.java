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

package com.caoccao.qjs4j.vm;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.property.GlobalVariableCache;
import com.caoccao.qjs4j.core.value.JSStackValue;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.bytecode.DirectEvalScope;
import com.caoccao.qjs4j.vm.function.FunctionCaches;
import com.caoccao.qjs4j.vm.function.FunctionTemplate;
import com.caoccao.qjs4j.vm.loop.ValueLoop;
import com.caoccao.qjs4j.vm.opcode.Opcode;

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
    private static final VarRef[] EMPTY_VAR_REFS = new VarRef[0];

    /** {@link #freeNameScope}: the function's free names resolve in the global scope alone. */
    private static final byte FREE_NAMES_GLOBAL = 1;
    /** {@link #freeNameScope}: a module, an eval or a dynamic scope may bind a free name first. */
    private static final byte FREE_NAMES_SCOPED = 2;
    /** {@link #freeNameScope}: not worked out yet. */
    private static final byte FREE_NAMES_UNKNOWN = 0;
    /** The owned arguments, null while the only argument is held in {@link #singleArgument}. */
    private JSValue[] arguments;
    /** The function's bytecode and shared execution caches, both null for a native call. */
    public final Bytecode bytecode;
    public final FunctionCaches caches;
    /**
     * The frame below, from which the current activation began and which becomes current again when it ends; null while
     * the frame is not running. A closure or a generator can keep a frame, but never those that happened to call it.
     */
    private StackFrame caller;
    private VarRef[] closedVarRefs;
    /**
     * Whether this frame has started defining a class with private names. Only then can its operand stack hold the
     * constructor whose private-name remap the class body's closures and private names take, so a frame that has not
     * creates closures without searching its operand stack. It lives on the frame rather than the activation because a
     * class body can await, and a resumed frame is still defining its class.
     */
    private boolean definingPrivateNameClass;
    private VarRef derivedThisRef;
    private Map<String, Integer> dynamicVarBindingLocalIndexes;
    /** The vars that eval code declared in the function, except those of {@link #parameterVarBindings}. */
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
    public int frameStackBase;
    /** {@link #resolvesFreeNamesGlobally()}, once worked out: one of the {@code FREE_NAMES_*} values. */
    private byte freeNameScope;
    private final JSFunction function;
    /**
     * The global variable cache of the last reference {@code MAKE_VAR_REF} made to a global variable, which the
     * reference's read and write use when the name they are given is the cache's. A hint, checked before each use.
     */
    GlobalVariableCache globalReference;
    /** {@link #bytecode}'s instructions. */
    public final byte[] instructions;
    public final JSValue[] locals;
    private VarRef[] localVarRefs;
    private JSArguments mappedArgumentsObject;
    private final JSValue newTarget;
    /** Set by an opcode that ends the activation: a return, a suspension or a tail call. */
    public boolean opcodeRequestedReturn;
    /** The vars that eval code in the parameter list declared, by name. */
    private Map<String, JSValue> parameterVarBindings;
    /** The program counter of the instruction this frame is executing, or executed last. */
    public int pc;
    /**
     * Whether the code reads a closure variable by an index past this frame's own, which reaches a local
     * {@code CLOSE_LOC} closed (see {@link #getVarRef(int)}). Compiled code never does, and closing a local no closure
     * captured then does nothing.
     */
    private final boolean readsClosedLocals;
    /** The operand stack depth to restore when the current activation ends. */
    int restoreStackTop;
    /** The value an opcode that ended the activation produced. */
    public JSValue returnValue;
    /** The caller's strict mode, restored when the current activation ends. */
    boolean savedStrictMode;
    private JSValue singleArgument;
    /** The operand stack depth while a handler runs; the interpreter loop keeps it in a local in between. */
    public int sp;
    private final int stackBase;
    /** Whether the frame runs strict code of a sloppy function; see {@link #setStrictCode(boolean)}. */
    private boolean strictCode;
    /**
     * The value of {@code this}, or null where only {@link #getDerivedThisRef()} can tell: before {@code super()} has
     * returned in a derived constructor, and in the arrow functions and eval code that started inside one before that.
     */
    public JSValue thisArg;
    private JSArguments unmappedArgumentsObject;
    /**
     * Backward jumps that an early poll will charge although the loop has not made them, as an unsigned byte. The next
     * plan that schedules early polls in this activation returns them. See {@link #pollAfter}.
     */
    public byte unspentJumps;
    public final VarRef[] varRefs;
    /** The VM running the current activation. */
    public VirtualMachine virtualMachine;

    /**
     * Create a stack frame for a function call.
     *
     * @param args
     *            argument values. A bytecode frame takes its own snapshot so the caller can reuse the buffer.
     * @param argCount
     *            the actual number of arguments (may be &lt; args.length when a shared buffer is used)
     */
    public StackFrame(JSFunction function, JSValue thisArg, JSValue[] args, int argCount, StackFrame caller,
            JSValue newTarget, int stackBase) {
        this.function = function;
        this.thisArg = thisArg;
        this.newTarget = newTarget;
        this.stackBase = stackBase;
        this.caller = caller;
        frameDepth = caller == null ? 1 : caller.frameDepth + 1;

        if (function instanceof JSBytecodeFunction bytecodeFunction) {
            FunctionTemplate template = bytecodeFunction.getTemplate();
            bytecode = template.bytecode;
            caches = template.caches;
            instructions = bytecode.getInstructions();
            int localCount = bytecode.getLocalCount();
            // The caller can reuse args immediately. Keep a single argument in the frame until getArguments()
            // needs an array. A frame without local slots uses the owned argument array as its locals.
            if (argCount == 0) {
                arguments = JSValue.NO_ARGS;
            } else if (argCount == 1 && localCount > 0) {
                singleArgument = args[0];
            } else {
                JSValue[] snapshot = new JSValue[argCount];
                System.arraycopy(args, 0, snapshot, 0, argCount);
                arguments = snapshot;
            }
            locals = localCount == 0 ? arguments : initializeLocals(bytecodeFunction, args, argCount, localCount);

            // Prefer reference-based captures over value-based captures.
            VarRef[] functionVarRefs = bytecodeFunction.getVarRefs();
            varRefs = functionVarRefs != null ? functionVarRefs : EMPTY_VAR_REFS;
            readsClosedLocals = template.getAnalysis().varRefOperandLimit() > varRefs.length;
        } else {
            // A native call already owns its arguments.
            bytecode = null;
            caches = null;
            instructions = null;
            arguments = args;
            locals = args;
            varRefs = EMPTY_VAR_REFS;
            readsClosedLocals = false;
        }
    }

    /**
     * Create a frame that holds the variables of a loop which only a register plan runs. The code never becomes an
     * activation, so the frame has no function and is not on the call stack.
     */
    public StackFrame(VirtualMachine virtualMachine, FunctionTemplate template, JSValue[] locals) {
        this.virtualMachine = virtualMachine;
        this.locals = locals;
        function = null;
        newTarget = JSUndefined.INSTANCE;
        thisArg = JSUndefined.INSTANCE;
        arguments = JSValue.NO_ARGS;
        stackBase = virtualMachine.valueStack.stackTop;
        frameDepth = virtualMachine.currentFrame == null ? 0 : virtualMachine.currentFrame.frameDepth;
        bytecode = template.bytecode;
        caches = template.caches;
        instructions = bytecode.getInstructions();
        varRefs = EMPTY_VAR_REFS;
        readsClosedLocals = false;
    }

    /**
     * Begin an activation of this frame: its first, or the resumption of a suspended generator.
     *
     * @param virtualMachine
     *            the VM running the activation
     * @param caller
     *            the frame current when the activation begins
     * @param frameStackBase
     *            the operand stack depth at which the activation's operands start
     * @param restoreStackTop
     *            the operand stack depth to restore when the activation ends
     * @param savedStrictMode
     *            the caller's strict mode, restored when the activation ends
     */
    public void activate(VirtualMachine virtualMachine, StackFrame caller, int frameStackBase, int restoreStackTop,
            boolean savedStrictMode) {
        this.virtualMachine = virtualMachine;
        this.caller = caller;
        this.frameStackBase = frameStackBase;
        this.restoreStackTop = restoreStackTop;
        this.savedStrictMode = savedStrictMode;
        this.opcodeRequestedReturn = false;
        this.unspentJumps = 0;
        this.returnValue = null;
        this.pc = 0;
        this.sp = 0;
    }

    /** Advance by the encoded instruction width, including any operands. */
    public void advance(Opcode opcode) {
        pc += opcode.getSize();
    }

    /** Assign a var that {@link #getParameterVar(String)} finds. */
    void assignParameterVar(JSPropertyKey key, JSValue value) {
        parameterVarBindings.put(key.asString(), value);
    }

    public CallStack beginStackOpcode() {
        CallStack stack = virtualMachine.valueStack;
        stack.stackTop = sp;
        return stack;
    }

    public boolean capturePendingException() {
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
        VarRef varRef = localVarRefs == null || index < 0 || index >= localVarRefs.length ? null : localVarRefs[index];
        if (varRef == null) {
            if (readsClosedLocals) {
                closeUncapturedLocal(index);
            }
            return;
        }
        closeVarRef(index, varRef);
    }

    /** Close a local no closure captured, for code that reads it afterwards by a closure variable index. */
    private void closeUncapturedLocal(int index) {
        if (index >= varRefs.length && index < locals.length
                && index < ((JSBytecodeFunction) function).getTemplate().getAnalysis().varRefOperandLimit()) {
            closeVarRef(index, getOrCreateLocalVarRef(index));
        }
    }

    private void closeVarRef(int index, VarRef varRef) {
        // Detach from locals array — copies current value to standalone storage
        varRef.close();

        // Clear localVarRefs entry so next FCLOSURE creates a fresh VarRef
        localVarRefs[index] = null;

        // Store the closed VarRef for access via getVarRef (needed for TDZ checks)
        if (closedVarRefs == null) {
            closedVarRefs = new VarRef[locals.length];
        }
        closedVarRefs[index] = varRef;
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
        VarRef[] varRefs = localVarRefs;
        if (varRefs == null || evalDynamicScopeRetained || dynamicVarBindingLocalIndexes != null) {
            return;
        }
        for (VarRef varRef : varRefs) {
            if (varRef != null) {
                varRef.close();
            }
        }
        localVarRefs = null;
    }

    /**
     * Declare a var of eval code that is no local of the function, unless eval code has declared it before.
     *
     * @param name
     *            the name of the var
     * @param inParameterList
     *            whether the eval code is in a parameter list that is not simple. Its functions do not see the vars
     *            that eval code in the body declares, which are others although they have the same name. The body sees
     *            both.
     */
    public void declareDynamicVar(String name, boolean inParameterList) {
        Map<String, JSValue> bindings = inParameterList ? parameterVarBindings : dynamicVarBindings;
        if (bindings == null) {
            bindings = new HashMap<>();
            if (inParameterList) {
                parameterVarBindings = bindings;
            } else {
                dynamicVarBindings = bindings;
            }
        }
        bindings.putIfAbsent(name, JSUndefined.INSTANCE);
    }

    /**
     * Delete a var that eval code declared in this frame's function, for the eval code running that sees it too. One
     * that is a local of the function as well cannot be deleted.
     *
     * @param key
     *            the name of the var
     * @return true when there is no such var afterwards
     */
    public boolean deleteDynamicVarBinding(JSPropertyKey key) {
        String name = key.asString();
        return !hasDynamicVarBindingAlias(name)
                && (dynamicVarBindings != null && dynamicVarBindings.remove(name) != null
                        || parameterVarBindings != null && parameterVarBindings.remove(name) != null);
    }

    /** Delete a var that {@link #getParameterVar(String)} finds. */
    boolean deleteParameterVar(JSPropertyKey key) {
        parameterVarBindings.remove(key.asString());
        return true;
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
            VarRef varRef = localVarRefs[index];
            if (varRef != null) {
                varRef.close();
                localVarRefs[index] = null;
            }
        }
    }

    /**
     * Decide how to go on after a loop has ended in a plan.
     *
     * @return the iterations to count since the last poll. That is more than there have been if the interpreter is to
     *         poll soon; see {@link #pollAfterLoop}. It does not if the loop has been short, unless it is part of
     *         another one that could have a plan for both.
     */
    public int endLoop(int completed, int count) {
        return completed >= ValueLoop.MIN_PROGRESS || caches.canClimb() ? pollAfterLoop(count) : count;
    }

    public void failStackTypeError(Opcode opcode, String message) {
        raiseTypeError(message);
        virtualMachine.valueStack.push(JSUndefined.INSTANCE);
        finishStackOpcode(opcode);
    }

    /** Publish the next instruction and the operand stack depth after a handler completes. */
    public void finishOpcode(int nextPc, int stackPointer) {
        sp = stackPointer;
        pc = nextPc;
    }

    public void finishOpcode(Opcode opcode, int stackPointer) {
        finishOpcode(pc + opcode.getSize(), stackPointer);
    }

    /** A handler using CallStack.push/pop takes its final depth from that stack. */
    public void finishStackOpcode(int nextPc) {
        finishOpcode(nextPc, virtualMachine.valueStack.stackTop);
    }

    public void finishStackOpcode(Opcode opcode) {
        finishOpcode(opcode, virtualMachine.valueStack.stackTop);
    }

    /** A getter or call can grow the backing stack while it runs. Publish to its current array. */
    public void finishWithResult(Opcode opcode, int resultSlot, JSValue value) {
        virtualMachine.valueStack.stack[resultSlot] = value;
        finishOpcode(opcode, resultSlot + 1);
    }

    /**
     * Read a single argument by index from the original arguments, independently of locals, so TDZ markers set by
     * SET_LOC_UNINITIALIZED do not affect the result.
     */
    public JSValue getArgument(int index) {
        if (arguments == null) {
            return index == 0 && singleArgument != null ? singleArgument : JSUndefined.INSTANCE;
        }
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
        return arguments == null ? 1 : arguments.length;
    }

    /**
     * Return the original arguments array. For bytecode functions this is a separate owned copy that is never modified
     * by LOC opcodes, preserving pre-default-parameter values.
     */
    public JSValue[] getArguments() {
        if (arguments == null) {
            arguments = new JSValue[]{singleArgument};
            singleArgument = null;
        }
        return arguments;
    }

    public JSArguments getArgumentsObject(boolean mapped) {
        return mapped ? mappedArgumentsObject : unmappedArgumentsObject;
    }

    /**
     * The frame below on the call stack: that of the code that called this frame's function or resumed its generator.
     *
     * @return the frame, or null for the first one and for a frame that is not running
     */
    public StackFrame getCaller() {
        return caller;
    }

    /**
     * The binding of {@code this} that a derived constructor shares with the arrow functions and the eval code inside
     * it. It exists from the first time one of them asks for it.
     *
     * @return the binding, or null when {@code this} is not in a derived constructor
     */
    public VarRef getDerivedThisRef() {
        if (derivedThisRef == null && function instanceof JSBytecodeFunction constructor
                && constructor.isDerivedConstructor()) {
            derivedThisRef = new VarRef(thisArg != null ? thisArg : VirtualMachine.UNINITIALIZED_MARKER);
        }
        return derivedThisRef;
    }

    public JSValue getDynamicVarBinding(String name) {
        if (dynamicVarBindingLocalIndexes != null) {
            Integer localIndex = dynamicVarBindingLocalIndexes.get(name);
            if (localIndex != null && localIndex >= 0 && localIndex < locals.length) {
                return locals[localIndex];
            }
        }
        JSValue value = dynamicVarBindings != null ? dynamicVarBindings.get(name) : null;
        return value != null ? value : getParameterVar(name);
    }

    /**
     * The local a dynamic var binding is, when eval code declared a var named like one of this frame's locals.
     *
     * @param name
     *            the name
     * @return the slot, or -1 when the name aliases no local
     */
    public int getDynamicVarBindingAliasIndex(String name) {
        Integer localIndex = dynamicVarBindingLocalIndexes != null ? dynamicVarBindingLocalIndexes.get(name) : null;
        return localIndex != null ? localIndex : -1;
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
        return ((JSBytecodeFunction) function).getEvalDynamicScopeFrame();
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

    /** The value of a var that eval code in the parameter list declared, or null when there is none of that name. */
    public JSValue getParameterVar(String name) {
        return parameterVarBindings != null ? parameterVarBindings.get(name) : null;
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
        return thisArg != null ? thisArg : JSUndefined.INSTANCE;
    }

    /**
     * The frame whose variable environment a var of the code running in this frame is in: this frame, unless it runs
     * sloppy direct-eval code, whose variable environment is its caller's (ES2024 PerformEval step 16).
     *
     * @return the frame, a function's or a script's
     */
    public StackFrame getVariableEnvironmentFrame() {
        StackFrame frame = this;
        // Direct-eval code runs in a frame of its own.
        while (((JSBytecodeFunction) frame.function).isDirectEvalCode()
                && !((JSBytecodeFunction) frame.function).isStrict()) {
            frame = frame.getLexicalParentFrame();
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
            VarRef varRef = closedVarRefs[index];
            if (varRef != null) {
                return varRef.get();
            }
        }
        JSValue[] closureVariables = valueCaptures();
        if (index >= 0 && index < closureVariables.length) {
            JSValue value = closureVariables[index];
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

    /** Whether {@code super()} has returned in a derived constructor or in anything that shares its {@code this}. */
    public boolean hasBoundDerivedThis() {
        return thisArg instanceof JSObject || derivedThisRef != null && derivedThisRef.get() instanceof JSObject;
    }

    public boolean hasDynamicVarBinding(String name) {
        if (dynamicVarBindingLocalIndexes != null && dynamicVarBindingLocalIndexes.containsKey(name)) {
            return true;
        }
        return dynamicVarBindings != null && dynamicVarBindings.containsKey(name) || getParameterVar(name) != null;
    }

    private boolean hasDynamicVarBindingAlias(String name) {
        return dynamicVarBindingLocalIndexes != null && dynamicVarBindingLocalIndexes.containsKey(name);
    }

    /**
     * Whether eval code has declared a var in this frame's function, which a captured name can then denote instead of
     * the capture.
     *
     * @return true when the frame has a dynamic var binding or an alias of one
     */
    public boolean hasDynamicVarBindings() {
        return dynamicVarBindings != null || dynamicVarBindingLocalIndexes != null || parameterVarBindings != null;
    }

    /** Bind {@code this} once {@code super()} has returned, for everything that shares the binding. */
    public void initializeDerivedThis(JSObject value) {
        thisArg = value;
        if (derivedThisRef != null) {
            derivedThisRef.set(value);
        }
    }

    /** Whether a closure shares the variable that a local holds now. */
    public boolean isCaptured(int local) {
        return localVarRefs != null && localVarRefs[local] != null;
    }

    public boolean isDefiningPrivateNameClass() {
        return definingPrivateNameClass;
    }

    /** Whether this frame runs the constructor whose {@code this} an arrow function or eval code shares. */
    public boolean isDerivedConstructorOf(StackFrame inner) {
        return derivedThisRef != null && derivedThisRef == inner.derivedThisRef
                && function instanceof JSBytecodeFunction constructor && constructor.isDerivedConstructor();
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

    /** Whether the frame runs a script, a module or eval code rather than a function. */
    public boolean isProgram() {
        return function instanceof JSBytecodeFunction bytecodeFunction && bytecodeFunction.isProgram();
    }

    /**
     * Whether the frame has begun strict code of a sloppy function and not ended it. It stays so while a generator or
     * an async function is suspended there.
     */
    boolean isStrictCode() {
        return strictCode;
    }

    /**
     * End the current activation of this frame, for good or, for a generator, until it is resumed.
     *
     * @return the frame below, which becomes current again
     */
    StackFrame leave() {
        StackFrame below = caller;
        caller = null;
        return below;
    }

    public void markDefiningPrivateNameClass() {
        definingPrivateNameClass = true;
    }

    void markEnteredThroughNative() {
        enteredThroughNative = true;
    }

    public int operandI32() {
        return bytecode.readU32(pc + 1);
    }

    public int operandU16() {
        return bytecode.readU16(pc + 1);
    }

    public int operandU8() {
        return bytecode.readU8(pc + 1);
    }

    public JSValue peek(int offset) {
        return (JSValue) stack()[sp - 1 - offset];
    }

    /**
     * Have the interpreter poll after a few jumps. That poll charges a whole interval, so the frame keeps what the loop
     * has not used of it. A function that returns first pays for the interval as any other loop does.
     */
    public int pollAfter(int jumps, int count) {
        int completed = Interpreter.BACKWARD_JUMPS_PER_POLL - jumps;
        if (completed < count) {
            virtualMachine.interruptCounter -= count - completed;
        } else {
            unspentJumps = (byte) (completed - count);
        }
        return completed;
    }

    /**
     * Have the interpreter poll soon after a loop has ended in a plan. A loop around it can have a plan for both, which
     * starts at its own jump. Otherwise that loop is likely to start the inner one again right after this jump.
     *
     * @param count
     *            the iterations of the loop to charge; see {@link #pollAfter}
     */
    public int pollAfterLoop(int count) {
        return pollAfter(caches.climb() ? 1 : 2, count);
    }

    public JSValue pop() {
        return (JSValue) stack()[--sp];
    }

    public JSStackValue popStackValue() {
        return stack()[--sp];
    }

    public void push(JSValue value) {
        pushStackValue(value);
    }

    public void pushStackValue(JSStackValue value) {
        CallStack valueStack = virtualMachine.valueStack;
        if (sp >= valueStack.stack.length) {
            valueStack.stackTop = sp;
            valueStack.pushStackValue(value);
            sp = valueStack.stackTop;
        } else {
            valueStack.stack[sp++] = value;
        }
    }

    /**
     * Raise the error of a property definition that an object refused: the exception of a proxy's trap, or the
     * TypeError that tells the reason.
     */
    public void raiseDefinitionError(JSObject object, JSPropertyKey key) {
        JSContext context = virtualMachine.context;
        if (context.hasPendingException()) {
            setErrorAsPending(context.getPendingException());
        } else if (object instanceof JSBytecodeFunction function && function.isClassConstructor()
                && JSPropertyKey.PROTOTYPE.equals(key)) {
            raiseTypeError("Classes may not have a static property named 'prototype'");
        } else {
            setErrorAsPending(object.throwDefinePropertyFailure(context, key));
        }
    }

    public void raiseReferenceError(String message) {
        setErrorAsPending(virtualMachine.context.throwReferenceError(message));
    }

    public void raiseTypeError(String message) {
        setErrorAsPending(virtualMachine.context.throwTypeError(message));
    }

    /** Return the part of the last poll interval that the frame did not use. */
    public void refundJumps() {
        virtualMachine.interruptCounter += Byte.toUnsignedInt(unspentJumps);
        unspentJumps = 0;
    }

    /**
     * Whether the function's free names resolve in the global scope alone, which the global variable caches need: a
     * property of the function, worked out at the activation's first global access rather than when it starts, since
     * most activations, a comparator's or a callback's, make none.
     *
     * @return true when a free name is a global binding or nothing
     */
    public boolean resolvesFreeNamesGlobally() {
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

    public void set(int offset, JSValue value) {
        virtualMachine.valueStack.stack[sp - 1 - offset] = value;
    }

    /**
     * Write an argument and its corresponding simple parameter binding, if any.
     */
    public void setArgument(int index, JSValue value) {
        if (index >= 0 && index < getArgumentCount()) {
            getArguments()[index] = value;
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

    /** Run inside a derived constructor, as one of its arrow functions or its eval code. */
    public void setDerivedThisRef(VarRef derivedThisRef) {
        this.derivedThisRef = derivedThisRef;
        thisArg = derivedThisRef.get() instanceof JSObject object ? object : null;
    }

    /** Assign a var that {@link #getDynamicVarBinding(String)} finds, or declare one in the function's body. */
    public void setDynamicVarBinding(String name, JSValue value) {
        if (dynamicVarBindingLocalIndexes != null) {
            Integer localIndex = dynamicVarBindingLocalIndexes.get(name);
            if (localIndex != null && localIndex >= 0 && localIndex < locals.length) {
                locals[localIndex] = value;
                return;
            }
        }
        if (getParameterVar(name) != null && (dynamicVarBindings == null || !dynamicVarBindings.containsKey(name))) {
            parameterVarBindings.put(name, value);
            return;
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

    public void setErrorAsPending(JSValue errorValue) {
        virtualMachine.pendingException = errorValue;
        virtualMachine.context.clearPendingException();
    }

    public void setProgramCounter(int pc) {
        this.pc = pc;
    }

    /** Begin strict code of a sloppy function, as a class definition is, or end it. */
    void setStrictCode(boolean strict) {
        strictCode = strict;
        if (strict) {
            virtualMachine.context.enterStrictMode();
        } else {
            virtualMachine.context.exitStrictMode();
        }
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
            VarRef varRef = closedVarRefs[index];
            if (varRef != null) {
                varRef.set(value);
                return;
            }
        }
        JSValue[] closureVariables = valueCaptures();
        if (index >= 0 && index < closureVariables.length) {
            closureVariables[index] = value;
        }
    }

    /**
     * The backing array. JavaScript run by a handler (a getter, a call, a coercion) can replace it when the stack
     * grows, so a handler that has run JavaScript reads it again before writing a result.
     */
    public JSStackValue[] stack() {
        return virtualMachine.valueStack.stack;
    }

    /**
     * The backing array, grown first if it cannot hold {@code count} more operands above {@link #sp}. A handler that
     * writes past {@link #sp} directly takes its array from here; past the ceiling this raises the same
     * {@code RangeError} as {@link #push(JSValue)}.
     */
    public JSStackValue[] stackWithRoom(int count) {
        CallStack valueStack = virtualMachine.valueStack;
        if (sp + count > valueStack.stack.length) {
            valueStack.stackTop = sp;
            valueStack.ensureCapacity(sp + count);
        }
        return valueStack.stack;
    }

    /** Only the legacy fallback uses captures by value. The function owns that array for its lifetime. */
    private JSValue[] valueCaptures() {
        return function instanceof JSBytecodeFunction bytecodeFunction && bytecodeFunction.getVarRefs() == null
                ? bytecodeFunction.getClosureVariables()
                : JSValue.NO_ARGS;
    }

    /** Only supplied simple parameters initialize bindings. Extra arguments never occupy body locals. */
    private static JSValue[] initializeLocals(JSBytecodeFunction function, JSValue[] args, int argCount,
            int localCount) {
        JSValue[] bindings;
        int supplied = argCount == 0 ? 0 : Math.min(argCount, positionalParameterCount(function));
        if (supplied == 0) {
            bindings = new JSValue[localCount];
            Arrays.fill(bindings, JSUndefined.INSTANCE);
        } else if (supplied == 1) {
            bindings = new JSValue[localCount];
            bindings[0] = args[0];
            if (localCount > 1) {
                Arrays.fill(bindings, 1, localCount, JSUndefined.INSTANCE);
            }
        } else if (supplied >= localCount) {
            // Every slot is a supplied parameter. C2 can allocate and populate the array together.
            bindings = Arrays.copyOf(args, localCount, JSValue[].class);
        } else {
            bindings = new JSValue[localCount];
            System.arraycopy(args, 0, bindings, 0, supplied);
            Arrays.fill(bindings, supplied, localCount, JSUndefined.INSTANCE);
        }
        int selfLocalIndex = function.getSelfLocalIndex();
        if (selfLocalIndex >= 0 && selfLocalIndex < localCount) {
            bindings[selfLocalIndex] = function;
        }
        return bindings;
    }

    /** The VM supplies simple parameter locals. Non-simple lists bind their locals from GET_ARG and REST. */
    public static int positionalParameterCount(JSBytecodeFunction function) {
        return function.hasParameterExpressions() ? 0 : Math.max(0, function.getLength());
    }
}
