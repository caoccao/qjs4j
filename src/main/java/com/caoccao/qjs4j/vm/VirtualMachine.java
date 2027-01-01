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
import com.caoccao.qjs4j.core.property.JSShape;
import com.caoccao.qjs4j.core.iterator.JSGeneratorState;
import com.caoccao.qjs4j.core.promise.AwaitReaction;
import com.caoccao.qjs4j.core.value.JSCatchOffset;
import com.caoccao.qjs4j.core.value.JSStackValue;
import com.caoccao.qjs4j.exceptions.JSEngineInvariantException;
import com.caoccao.qjs4j.exceptions.JSErrorException;
import com.caoccao.qjs4j.exceptions.JSException;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import com.caoccao.qjs4j.exceptions.JSVirtualMachineException;
import com.caoccao.qjs4j.vm.bytecode.BytecodeOperands;
import com.caoccao.qjs4j.vm.codegen.CompiledFunction;
import com.caoccao.qjs4j.vm.codegen.CompiledLoop;
import com.caoccao.qjs4j.vm.opcode.GeneratorOpcodes;
import com.caoccao.qjs4j.vm.opcode.Opcode;
import com.caoccao.qjs4j.vm.opcode.OpcodeCodes;

import java.math.BigInteger;
import java.util.*;

/**
 * The JavaScript virtual machine bytecode interpreter. Executes compiled bytecode using a stack-based architecture.
 */
public final class VirtualMachine {
    private static final JSBigInt BIGINT_ONE = new JSBigInt(1);
    private static final JSStackValue[] EMPTY_SUSPENDED_STACK = new JSStackValue[0];
    /**
     * The exception value a generator's return completion travels through its {@code finally} blocks as.
     * <p>
     * {@code generator.return(v)} resumes the generator with a return completion, which must run every enclosing
     * {@code finally} block and skip every {@code catch}. It is unwound like an exception, but carried as this private
     * value rather than as {@code v} itself, so the unwinder can tell it from an exception a {@code finally} block
     * throws: that throw replaces the return completion and is catchable. The value being returned is held in
     * {@link #generatorReturnValue}, and in the generator's state while it is suspended inside a {@code finally}. Using
     * {@code v} as the payload made a throw in a {@code finally} indistinguishable from the return, so it was
     * swallowed, and a {@code yield} in a {@code finally} later rethrew {@code v} as an ordinary exception.
     */
    public static final JSValue GENERATOR_RETURN_SIGNAL = new JSSymbol("GeneratorReturnSignal");
    /**
     * Interrupt-counter decrements between checks of the deadline and the host's interrupt request. The interpreter
     * decrements the counter per backward jump and per handler it runs, as QuickJS polls on its jumps and calls, and on
     * entry to an activation by one for each {@link Interpreter#CODE_BYTES_PER_COUNT} bytes of code it can run going
     * forward: a loop polls every ~65K turns, and code that runs straight through every ~65K instructions.
     */
    public static final int INTERRUPT_CHECK_INTERVAL = 0xFFFF;
    /**
     * The furthest an execution deadline can be: half the range of {@link System#nanoTime()} differences, about 146
     * years, so that the deadline reading cannot wrap past the readings before it.
     */
    static final long MAX_EXECUTION_DEADLINE_MILLIS = Long.MAX_VALUE / 2 / 1_000_000L;
    /** How many functions that call each other in a circle are recognized as a recursion. */
    private static final int MAX_RECURSION_CYCLE = 8;
    /** The {@link #executionDeadlineNanoTime} of a VM without a deadline. */
    static final long NO_EXECUTION_DEADLINE = Long.MIN_VALUE;
    /**
     * Calls with at most this many arguments borrow {@link #smallArgsBuffer} instead of allocating an argument array.
     */
    static final int SMALL_ARGS_BUFFER_SIZE = 8;
    public static final JSValue UNINITIALIZED_MARKER = new JSSymbol("UninitializedMarker");

    static {
        // HotSpot compiles the interpreter as if all frames were of the only class that it has loaded so far. It would
        // have to begin again with the first function that gets generated code.
        Objects.requireNonNull(CompiledFrame.class);
    }

    public JSGeneratorState activeGeneratorState;
    /** The promise or primitive at which execution suspended, or null until the next suspension. */
    private JSValue awaited;
    public boolean awaitSuspensionEnabled;
    /** The realm in which functions can run in generated code, or null if they cannot. */
    public JSContext codeRealm;
    public final JSContext context;
    public CallFrame currentFrame;
    /**
     * The {@link System#nanoTime()} reading at which {@link #checkExecutionInterrupt()} ends the evaluation, or
     * {@link #NO_EXECUTION_DEADLINE}.
     */
    long executionDeadlineNanoTime = NO_EXECUTION_DEADLINE;
    /** Identifies the caller below a tail call driven from another realm. Nested ordinary calls drive their own. */
    private Object foreignTailCaller;
    public int generatorResumeIndex;
    List<JSGeneratorState.ResumeRecord> generatorResumeRecords;
    public JSValue generatorReturnValue; // The value of the return completion GENERATOR_RETURN_SIGNAL stands for
    public final Interpreter interpreter;
    public int interruptCounter;
    /** Calls {@link #checkExecutionInterrupt()}, for code that takes a long time and does not know the VM. */
    public final Runnable interruptProbe = this::checkExecutionInterrupt;
    /** The {@code this} of the last activation to return, null for a derived constructor without one. */
    public JSValue lastConstructorThisArg;
    /**
     * The steps that a register plan runs before it gets the code of a {@link CompiledLoop}, and the work of a regular
     * expression before it gets code.
     */
    public long loopCompilationThreshold;
    /** The frame whose script called the native function now running, or null; see {@link #enterNative}. */
    public CallFrame nativeCallFrame;
    /** The number that generated code has just returned; see {@link CompiledFunction}. */
    public double number;
    public JSValue pendingException;
    final JSValue[] singleArgBuffer = new JSValue[1]; // Reusable 1-element args buffer
    public final JSValue[] smallArgsBuffer = new JSValue[SMALL_ARGS_BUFFER_SIZE]; // Reusable small args buffer
    public TailCallRequest tailCallPending; // Set by TAIL_CALL handler for trampoline in execute()
    public final CallStack valueStack;
    public YieldResult yieldResult; // Set when generator yields

    public VirtualMachine(JSContext context) {
        this.valueStack = new CallStack(context.getRuntime().getOptions().getMaxOperandStackSize());
        this.context = context;
        codeRealm = context;
        this.interpreter = new Interpreter(this);
        long threshold = context.getRuntime().getOptions().getLoopCompilationThreshold();
        this.loopCompilationThreshold = threshold < 0 ? Long.MAX_VALUE : threshold;
        this.generatorResumeRecords = Collections.emptyList();
    }

    /**
     * Begin an activation of a frame: set its program counter and operand stack, and, for a resumed generator, put back
     * the operands it was suspended with and deliver the value it is resumed with.
     */
    void activateFrame(StackFrame frame, CallFrame caller, int frameStackBase, int restoreStackTop,
            boolean savedStrictMode, JSGeneratorState generatorStateForExecution, boolean resumeGeneratorExecution) {
        frame.activate(this, caller, frameStackBase, restoreStackTop, savedStrictMode);
        if (resumeGeneratorExecution) {
            if (frame.isStrictCode()) {
                context.enterStrictMode();
            }
            restoreGeneratorFrame(frame, frameStackBase, generatorStateForExecution);
        } else {
            frame.sp = valueStack.stackTop;
        }
    }

    public JSValue addValues(JSValue left, JSValue right) {
        JSValue leftPrimitive = JSTypeConversions.toPrimitive(context, left, JSTypeConversions.PreferredType.DEFAULT);
        if (context.hasPendingException()) {
            capturePendingException();
            return JSUndefined.INSTANCE;
        }
        JSValue rightPrimitive = JSTypeConversions.toPrimitive(context, right, JSTypeConversions.PreferredType.DEFAULT);
        if (context.hasPendingException()) {
            capturePendingException();
            return JSUndefined.INSTANCE;
        }

        if (leftPrimitive instanceof JSString || rightPrimitive instanceof JSString) {
            JSString leftString = JSTypeConversions.toString(context, leftPrimitive);
            JSString rightString = JSTypeConversions.toString(context, rightPrimitive);
            if (context.hasPendingException()) {
                capturePendingException();
                return JSUndefined.INSTANCE;
            }
            // Check before concatenating: `s = s + s` in a loop reached OutOfMemoryError rather
            // than the RangeError the specification calls for.
            if ((long) leftString.length() + rightString.length() > JSString.MAX_LENGTH) {
                pendingException = context.throwRangeError("Invalid string length");
                context.clearPendingException();
                return JSUndefined.INSTANCE;
            }
            // A long result stays a rope, so appending in a loop does not copy the whole string each time.
            return JSString.concat(leftString, rightString);
        }

        JSValue leftNumeric = toNumericValue(leftPrimitive);
        if (context.hasPendingException()) {
            capturePendingException();
            return JSUndefined.INSTANCE;
        }
        JSValue rightNumeric = toNumericValue(rightPrimitive);
        if (context.hasPendingException()) {
            capturePendingException();
            return JSUndefined.INSTANCE;
        }
        if (leftNumeric instanceof JSBigInt leftBigInt && rightNumeric instanceof JSBigInt rightBigInt) {
            return leftBigInt.add(rightBigInt);
        }
        if (leftNumeric instanceof JSBigInt || rightNumeric instanceof JSBigInt) {
            return throwMixedBigIntTypeError();
        }
        return JSNumber.of(((JSNumber) leftNumeric).value() + ((JSNumber) rightNumeric).value());
    }

    /**
     * Take over an exception that the context has pending.
     *
     * @return whether there was one
     */
    public boolean adoptPendingException() {
        if (context.hasPendingException()) {
            pendingException = context.takePendingException();
            return true;
        }
        return false;
    }

    /**
     * Take the suspension, if any, and schedule the continuation. PromiseResolve on a primitive always gives a new
     * fulfilled promise that only the reaction could see, so enqueue its job directly.
     */
    public boolean attachAwaitReaction(AwaitReaction reaction) {
        JSValue value = awaited;
        if (value == null) {
            return false;
        }
        awaited = null;
        if (value instanceof JSPromise promise) {
            promise.addReaction(reaction);
        } else {
            reaction.enqueue(false, value);
        }
        return true;
    }

    /**
     * Return a reusable args buffer for the given argument count. For 0 args, returns JSValue.NO_ARGS (shared empty).
     * For 1-8 args, returns smallArgsBuffer (caller fills it). For &gt;8 args, allocates a new array.
     * <p>
     * The returned buffer (except NO_ARGS) is owned by this VM, and there is exactly one of it. The contract is
     * therefore strict: <strong>the caller must fill the buffer and hand it to {@link StackFrame} — which copies it —
     * before anything that can run user code, because the engine is deeply re-entrant and a getter, a
     * {@code Symbol.toPrimitive}, a Proxy trap or a {@code valueOf} reaching this method again would overwrite the
     * outer call's arguments.</strong> Filling the buffer only reads from the value stack, so the window is closed
     * today; the hazard is that a future reordering of argument evaluation reopens it silently, with a wrong answer
     * rather than a crash.
     *
     * @param argCount
     *            the number of arguments the caller is about to fill in
     * @return a buffer of at least {@code argCount} slots
     */
    public JSValue[] borrowArgsBuffer(int argCount) {
        if (argCount == 0) {
            return JSValue.NO_ARGS;
        }
        if (argCount <= SMALL_ARGS_BUFFER_SIZE) {
            return smallArgsBuffer;
        }
        return new JSValue[argCount];
    }

    public JSValue[] buildApplyArguments(JSValue argsArrayValue, boolean allowNullOrUndefined) {
        if (allowNullOrUndefined && argsArrayValue.isNullOrUndefined()) {
            return JSValue.NO_ARGS;
        }
        return JSCall.argumentsFromArrayLike(context, argsArrayValue);
    }

    /**
     * Whether the reaction for a fulfilled await would be the very next job, with the same frame and realm. The first
     * await must return to the caller, even inside another job. Check the queue at each await, including the volatile
     * flag for arrivals from other threads. A later arrival would follow this reaction in FIFO order. Leave deadlines,
     * interrupts and the lifetime of a module evaluation to the ordinary suspension path.
     */
    public boolean canContinueAwait() {
        JSGeneratorState state = activeGeneratorState;
        return state != null && state.isResumedFromAwait() && state.getSuspendedFrame() == currentFrame
                && executionDeadlineNanoTime == NO_EXECUTION_DEADLINE && !context.getRuntime().shouldInterrupt()
                && context.getRuntime().getPendingEvaluation() == null && !context.hasPendingException()
                && !context.getMicrotaskQueue().hasPendingMicrotasks();
    }

    /**
     * Convert an engine error that escaped an opcode handler into {@link #pendingException} so the interpreter loop can
     * route it to the script's own catch handlers.
     * <p>
     * Only the three JS error carriers are converted. A bare {@link NullPointerException} or {@link ClassCastException}
     * is an engine defect, not a script error, so it is left to propagate and be reported as an internal engine error.
     *
     * @param exception
     *            the exception that escaped the handler
     * @return true when the exception became a pending exception, false when it must propagate
     */
    public boolean captureHandlerException(RuntimeException exception) {
        if (exception instanceof JSVirtualMachineException virtualMachineException) {
            captureVMException(virtualMachineException);
            return true;
        }
        if (exception instanceof JSException jsException) {
            JSValue errorValue = jsException.getErrorValue();
            pendingException = errorValue != null
                    ? errorValue
                    : context.throwError(
                            jsException.getMessage() != null ? jsException.getMessage() : "Unhandled exception");
            context.clearPendingException();
            return true;
        }
        if (exception instanceof JSErrorException errorException) {
            pendingException = context.throwError(errorException);
            context.clearPendingException();
            return true;
        }
        return false;
    }

    public void capturePendingException() {
        if (pendingException == null && context.hasPendingException()) {
            pendingException = context.getPendingException();
        }
    }

    /**
     * Take the error a store into an object left pending. A failed assignment in strict code raises its TypeError in
     * the running realm, which is this VM's ({@link JSContext#getRunningContext()}), so it is taken from there as it
     * is. An error an object of another realm raised from its own internals, such as an array's
     * {@code RangeError: Invalid array length}, is pending in that realm; the engine creates such an error in the
     * running realm, as V8 does, so it is created again here by name and message. No script error reaches the other
     * realm's slot: a setter's or a trap's error is pending where the call left it, in the running realm.
     *
     * @param sourceContext
     *            the realm of the object stored into
     */
    public void capturePendingExceptionFromContext(JSContext sourceContext) {
        if (sourceContext != null && sourceContext != context && sourceContext.hasPendingException()) {
            JSValue sourceException = sourceContext.takePendingException();
            if (sourceException instanceof JSError sourceError) {
                pendingException = context.throwError(sourceError.getErrorName(), sourceError.getMessage().value());
                context.clearPendingException();
            } else {
                pendingException = sourceException;
            }
            return;
        }
        if (context.hasPendingException()) {
            pendingException = context.takePendingException();
        }
    }

    /**
     * Give the script the RangeError for a call that has used up the Java stack.
     *
     * @param frame
     *            the frame with the call
     * @param handled
     *            whether the script has a handler around the call
     * @throws StackOverflowError
     *             the same one if there is no room for the error in this frame either
     */
    public void captureStackOverflow(CallFrame frame, StackOverflowError overflow, boolean handled) {
        enterFrame(frame);
        context.getRuntime().setCurrentExecutingContext(context);
        pendingException = context.throwStackOverflow(overflow, handled && !isRepeatedFurtherOut(frame));
        context.clearPendingException();
    }

    /**
     * Give the script the RangeError for an opcode handler that has used up the Java stack. The activations that the
     * handler started have ended, but the last ones may not have had the stack to restore the state of their callers.
     *
     * @param frame
     *            the frame that runs the handler, with the operand stack depth it had before
     * @param overflow
     *            what the handler has thrown
     * @throws StackOverflowError
     *             the same one if there is no room for the error in this frame either
     */
    public void captureStackOverflow(StackFrame frame, StackOverflowError overflow) {
        restoreExecuteCallerState(Math.min(valueStack.stackTop, frame.sp), frame, isStrict(frame));
        boolean handled = false;
        for (int i = frame.frameStackBase; i < valueStack.stackTop && !handled; i++) {
            handled = valueStack.stack[i] instanceof JSCatchOffset;
        }
        captureStackOverflow(frame, overflow, handled);
    }

    /**
     * Convert a JSVirtualMachineException to a pendingException so the VM's JS exception handling mechanism (catch
     * handlers on the value stack) can process it.
     */
    public void captureVMException(JSVirtualMachineException exception) {
        pendingException = exception.getThrownValue();
        if (pendingException == null) {
            pendingException = context.hasPendingException()
                    ? context.getPendingException()
                    : context.throwError(
                            exception.getMessage() != null ? exception.getMessage() : "Unhandled exception");
        }
        context.clearPendingException();
    }

    /**
     * Account for a loop that handled many elements at once, so that an interrupt or an expired deadline is noticed as
     * promptly as if each element had been a step of its own.
     *
     * @param steps
     *            the elements handled since the last call
     */
    public void chargeExecutionInterrupt(int steps) {
        interruptCounter -= steps;
        if (interruptCounter <= 0) {
            interruptCounter = INTERRUPT_CHECK_INTERVAL;
            checkExecutionInterrupt();
        }
    }

    /**
     * Check whether the host wants this evaluation to stop.
     * <p>
     * Both the deadline and {@link JSRuntime#shouldInterrupt()} raise a {@link JSTerminationException} so a script
     * cannot keep itself alive by wrapping its own loop in {@code try}/{@code catch}.
     *
     * @throws JSTerminationException
     *             when the deadline has passed or the host asked to interrupt
     */
    public void checkExecutionInterrupt() {
        // nanoTime readings are compared by difference: they may be negative, and may wrap.
        if (executionDeadlineNanoTime != NO_EXECUTION_DEADLINE && System.nanoTime() - executionDeadlineNanoTime >= 0) {
            throw new JSTerminationException("execution timeout");
        }
        if (context.getRuntime().shouldInterrupt()) {
            throw new JSTerminationException("execution interrupted");
        }
    }

    public void checkExecutionInterruptForExecute() {
        if (--interruptCounter <= 0) {
            interruptCounter = INTERRUPT_CHECK_INTERVAL;
            checkExecutionInterrupt();
        }
    }

    public void checkExecutionInterruptForNative() {
        checkExecutionInterruptForExecute();
    }

    /**
     * Check for an interrupt once the counter has run out. The function that is running then is likely to be a hot one,
     * so it is also the moment to find out if its loops could run in plans.
     */
    void checkExecutionInterruptOfInterval() {
        checkExecutionInterrupt();
        if (currentFrame instanceof StackFrame frame) {
            frame.caches.tryEarlyPoll();
        }
    }

    /**
     * Clear the pending exception in the VM. This is needed when an async function catches an exception.
     */
    public void clearPendingException() {
        this.pendingException = null;
    }

    public void copyDataProperties(JSValue targetValue, JSValue sourceValue, JSValue excludeListValue) {
        if (!(targetValue instanceof JSObject targetObject)) {
            throw new JSVirtualMachineException(context.throwTypeError("copy target must be an object"));
        }
        if (sourceValue == null || sourceValue.isNullOrUndefined()) {
            return;
        }

        JSObject sourceObject = toObject(sourceValue);
        if (sourceObject == null) {
            return;
        }

        JSShape excludedNames = excludeListValue instanceof JSObject object ? object.getPlainShape() : null;
        if ((excludedNames != null || excludeListValue == null || excludeListValue.isNullOrUndefined())
                && targetObject.copyProperties(sourceObject, excludedNames, false)) {
            return;
        }

        Set<JSPropertyKey> excludedKeys = null;
        if (excludeListValue instanceof JSArray excludeArray) {
            excludedKeys = new HashSet<>();
            for (int i = 0; i < excludeArray.getLength(); i++) {
                excludedKeys.add(JSPropertyKey.fromValue(context, excludeArray.get(i)));
            }
        } else if (excludeListValue instanceof JSObject excludeObject) {
            excludedKeys = new HashSet<>();
            Collections.addAll(excludedKeys, excludeObject.ownPropertyKeys());
        } else if (excludeListValue != null && !excludeListValue.isNullOrUndefined()) {
            excludedKeys = new HashSet<>();
            excludedKeys.add(JSPropertyKey.fromValue(context, excludeListValue));
        }

        List<JSPropertyKey> keys = sourceObject.getOwnPropertyKeys();
        if (context.hasPendingException()) {
            pendingException = context.takePendingException();
            return;
        }
        for (JSPropertyKey key : keys) {
            if (isExcludedPropertyKey(excludedKeys, key)) {
                continue;
            }
            JSPropertyDescriptor descriptor = sourceObject.getOwnPropertyDescriptor(key);
            if (descriptor == null || !descriptor.isEnumerable()) {
                if (context.hasPendingException()) {
                    pendingException = context.takePendingException();
                    return;
                }
                continue;
            }
            JSValue propertyValue = sourceObject.get(key);
            if (context.hasPendingException()) {
                pendingException = context.takePendingException();
                return;
            }
            // ES2024 7.3.25 CopyDataProperties step 4.c.ii is CreateDataPropertyOrThrow, an own
            // property definition. Using [[Set]] here would consult the target's prototype chain,
            // so an Object.prototype setter or non-writable data property would intercept the copy
            // and the property would never land on the result object.
            boolean created = targetObject.createDataProperty(key, propertyValue);
            if (context.hasPendingException()) {
                pendingException = context.takePendingException();
                return;
            }
            if (!created) {
                pendingException = context
                        .throwTypeError("Cannot create property '" + key.toPropertyString() + "' on the copy target");
                context.clearPendingException();
                return;
            }
        }
    }

    JSValue createArgumentsObject(StackFrame frame, JSFunction function, boolean mapped) {
        JSArguments cachedArgumentsObject = frame.getArgumentsObject(mapped);
        if (cachedArgumentsObject != null) {
            return cachedArgumentsObject;
        }

        JSValue[] args = frame.getArguments();
        JSArguments argumentsObject;
        if (mapped && function != null) {
            int formalArgCount = function.getLength();
            int mappedCount = Math.min(args.length, formalArgCount);
            VarRef[] mappedVarRefs = mappedCount > 0 ? new VarRef[args.length] : null;
            for (int i = 0; i < mappedCount; i++) {
                mappedVarRefs[i] = frame.getOrCreateLocalVarRef(i);
            }
            argumentsObject = new JSArguments(context, args, false, function, mappedVarRefs);
        } else {
            // Per ES2024 10.4.4.6 CreateUnmappedArgumentsObject: all unmapped arguments objects
            // have ThrowTypeError accessor for callee, whether the function is strict or has
            // non-simple parameters. Pass isStrict=true so callee uses the shared intrinsic.
            argumentsObject = new JSArguments(context, args, true, null);
        }
        context.transferPrototype(argumentsObject, JSObject.NAME);
        frame.setArgumentsObject(mapped, argumentsObject);
        return argumentsObject;
    }

    /** The frame of an activation that generated code has started, as the interpreter needs it to go on. */
    public StackFrame createFrame(JSBytecodeFunction function, JSValue thisArg, JSValue[] args, int argCount,
            CallFrame caller, JSValue newTarget) {
        int stackTop = valueStack.stackTop;
        StackFrame frame = new StackFrame(function, thisArg, args, argCount, caller, newTarget, stackTop);
        frame.virtualMachine = this;
        frame.frameStackBase = stackTop;
        frame.restoreStackTop = stackTop;
        frame.sp = stackTop;
        frame.savedStrictMode = isStrict(caller);
        if (caller != null && caller == nativeCallFrame) {
            frame.markEnteredThroughNative();
        }
        return frame;
    }

    public JSObject createReferenceObject(Opcode makeRefOpcode, int refIndex, String atomName) {
        StackFrame capturedFrame = (StackFrame) currentFrame;
        JSObject referenceObject = new JSObject(context);
        JSPropertyKey key = JSPropertyKey.fromString(atomName);

        JSNativeFunction getter = new JSNativeFunction(context, "get " + atomName, 0,
                (childContext, thisArg, args) -> readReferenceValue(capturedFrame, makeRefOpcode, refIndex), false);
        JSNativeFunction setter = new JSNativeFunction(context, "set " + atomName, 1, (childContext, thisArg, args) -> {
            JSValue value = JSValue.argumentOrUndefined(args, 0);
            writeReferenceValue(capturedFrame, makeRefOpcode, refIndex, value);
            return JSUndefined.INSTANCE;
        }, false);

        referenceObject.defineProperty(key,
                JSPropertyDescriptor.accessorDescriptor(getter, setter, JSPropertyDescriptor.AccessorState.All));
        return referenceObject;
    }

    /**
     * Create special runtime objects based on object type. Based on QuickJS OP_SPECIAL_OBJECT opcode (quickjs.c).
     *
     * @param objectType
     *            the kind, one of the {@code BytecodeOperands.SPECIAL_OBJECT_*} values
     * @param currentFrame
     *            Current stack frame for context
     * @return The created special object
     */
    public JSValue createSpecialObject(int objectType, StackFrame currentFrame) {
        switch (objectType) {
            case BytecodeOperands.SPECIAL_OBJECT_ARGUMENTS :
                // An arrow function never asks: it captures the arguments binding of the function it is in, as
                // QuickJS resolves arguments to a closure variable.
                JSFunction currentFunction = currentFrame.getFunction();
                return createArgumentsObject(currentFrame, currentFunction, shouldUseMappedArguments(currentFunction));

            case BytecodeOperands.SPECIAL_OBJECT_MAPPED_ARGUMENTS :
                // Legacy mapped arguments (shares with function parameters)
                JSFunction mappedFunction = currentFrame.getFunction();
                boolean canMap = mappedFunction != null
                        && !(mappedFunction instanceof JSBytecodeFunction bytecodeFunction
                                && bytecodeFunction.isStrict());
                return createArgumentsObject(currentFrame, mappedFunction, canMap);

            case BytecodeOperands.SPECIAL_OBJECT_THIS_FUNCTION :
                // Return the currently executing function.
                // For arrow functions and eval with super call, return the captured enclosing
                // constructor function (e.g., for super() calls in derived constructors).
                JSFunction thisFunction = currentFrame.getFunction();
                if (thisFunction instanceof JSBytecodeFunction thisBytecodeFunction
                        && (thisBytecodeFunction.isArrow() || thisBytecodeFunction.isEvalSuperCallAllowed())) {
                    JSFunction activeFunction = thisBytecodeFunction.getCapturedActiveFunction();
                    if (activeFunction != null) {
                        return activeFunction;
                    }
                }
                return thisFunction;

            case BytecodeOperands.SPECIAL_OBJECT_NEW_TARGET :
                // Return new.target.
                // Propagated from constructor invocation paths (new / Reflect.construct).
                return currentFrame.getNewTarget();

            case BytecodeOperands.SPECIAL_OBJECT_HOME_OBJECT :
                // Return the home object for super property access
                JSObject homeObject = currentFrame.getFunction().getHomeObject();
                return homeObject != null ? homeObject : JSUndefined.INSTANCE;

            case BytecodeOperands.SPECIAL_OBJECT_NULL_PROTOTYPE :
                return new JSObject(context);

            case BytecodeOperands.SPECIAL_OBJECT_DISPOSE_CAPABILITY :
                return context.createJSDisposeCapability();

            case BytecodeOperands.SPECIAL_OBJECT_EVAL_VARIABLES :
                return new EvalVariables(context, currentFrame, false);

            case BytecodeOperands.SPECIAL_OBJECT_PARAMETER_EVAL_VARIABLES :
                return new EvalVariables(context, currentFrame, true);

            case BytecodeOperands.SPECIAL_OBJECT_STRICT_CODE :
            case BytecodeOperands.SPECIAL_OBJECT_STRICT_CODE_END :
                currentFrame.setStrictCode(objectType == BytecodeOperands.SPECIAL_OBJECT_STRICT_CODE);
                return JSUndefined.INSTANCE;

            case BytecodeOperands.SPECIAL_OBJECT_VAR_OBJECT :
                // Only direct eval code asks for it, for the functions whose var bindings a catch parameter hides.
                return currentFrame.getFunction().getEvalEnvironment().getVariableObject(context);

            case BytecodeOperands.SPECIAL_OBJECT_IMPORT_META :
                // The parser accepts import.meta in the code of a module only.
                return currentFrame.getFunction().getImportMeta().getObject();

            default :
                throw new JSEngineInvariantException("Unknown special object type: " + objectType);
        }
    }

    public JSGeneratorState.ResumeRecord currentGeneratorResumeRecord() {
        return generatorResumeIndex < generatorResumeRecords.size()
                ? generatorResumeRecords.get(generatorResumeIndex)
                : null;
    }

    void ensureConstantObjectPrototype(JSObject object) {
        if (!object.markConstantPrototypeInitialized()) {
            return;
        }

        if (object instanceof JSArray) {
            context.transferPrototype(object, JSArray.NAME);
        } else if (object instanceof JSRegExp) {
            context.transferPrototype(object, JSRegExp.NAME);
        }

        // Template objects may contain nested constant objects (e.g. template.raw array).
        for (JSPropertyKey key : object.getOwnPropertyKeys()) {
            JSPropertyDescriptor descriptor = object.getOwnPropertyDescriptor(key);
            if (descriptor == null || !descriptor.hasValue()) {
                continue;
            }
            JSValue value = descriptor.getValue();
            if (value instanceof JSObject nestedObject) {
                ensureConstantObjectPrototype(nestedObject);
            }
        }
    }

    /**
     * Make the frame of generated code the current one, before something runs that can ask who is running. The code
     * leaves that out for everything else.
     */
    public void enterFrame(CallFrame frame) {
        if (currentFrame != frame) {
            currentFrame = frame;
            if (isStrict(frame)) {
                context.enterStrictMode();
            } else {
                context.exitStrictMode();
            }
        }
    }

    /**
     * Note that the running script calls a native function. The functions that this one calls then have no caller for
     * the legacy {@code caller} accessor, and no call instruction names them in an error. A function that is
     * {@linkplain JSNativeFunction#isCallerTransparent() transparent} changes neither.
     *
     * @param function
     *            the native function
     * @return the value of {@link #nativeCallFrame} to restore after the call
     */
    public CallFrame enterNative(JSNativeFunction function) {
        CallFrame saved = nativeCallFrame;
        if (!function.isCallerTransparent()) {
            nativeCallFrame = currentFrame;
        }
        return saved;
    }

    /**
     * Execute a bytecode function.
     */
    public JSValue execute(JSBytecodeFunction function, JSValue thisArg, JSValue[] args) {
        return execute(function, thisArg, args, args.length, JSUndefined.INSTANCE);
    }

    /**
     * Execute a bytecode function with an explicit argument count. When args comes from a reusable buffer, argCount may
     * be less than args.length.
     */
    public JSValue execute(JSBytecodeFunction function, JSValue thisArg, JSValue[] args, int argCount,
            JSValue newTarget) {
        JSRuntime runtime = context.getRuntime();
        if (currentFrame == null && function.getPendingEvaluation() != null && runtime.getPendingEvaluation() == null) {
            return executeCallback(function, thisArg, args, argCount, newTarget);
        }
        // The runtime records the realm whose code is running, for the proxy traps and getters that run without being
        // told who called them. Entering code of another realm, even this VM's again under one of another realm's
        // activations, records this realm until the activation leaves.
        JSContext previousExecutingContext = runtime.getCurrentExecutingContext();
        boolean entersRealm = previousExecutingContext != context;
        if (entersRealm) {
            runtime.setCurrentExecutingContext(context);
        }
        // execute() is re-entrant: opcode handlers, native functions and proxy traps all call it.
        // Clearing the exception state unconditionally on entry destroyed any exception a native
        // callee had set immediately before invoking a bytecode function, and a nested activation
        // stamped on the outer one's in-flight state. Save it and put it back on the way out.
        JSValue callerPendingException = pendingException;
        JSValue callerContextException = context.getPendingException();
        try {
            if (callerPendingException != null) {
                pendingException = null;
            }
            if (callerContextException != null) {
                context.clearPendingException();
            }
            // A tail call retires the current frame. Calls within this realm reuse the same Java frame.
            tailCallLoop : while (true) {
                JSGeneratorState generatorStateForExecution = activeGeneratorState;
                boolean resumeGeneratorExecution = generatorStateForExecution != null
                        && generatorStateForExecution.getFunction() == function
                        && generatorStateForExecution.hasSuspendedExecutionState()
                        && generatorStateForExecution.hasPendingResumeRecord();
                // Check the depth before changing strict mode or eliding a recursive frame. A resumed generator
                // continues an existing frame.
                if (!resumeGeneratorExecution && currentFrame != null) {
                    if (currentFrame.getFrameDepth() >= context.getMaxCallDepth()) {
                        throw new JSVirtualMachineException(context.throwStackOverflow());
                    }
                    if (function == currentFrame.getFunction()) {
                        JSValue result = interpreter.tryRecursiveReturn(function, args, argCount);
                        if (result != null) {
                            lastConstructorThisArg = thisArg;
                            return result;
                        }
                    }
                }
                CompiledFunction compiled = codeRealm == null || !function.canRunCompiled(codeRealm)
                        ? null
                        : function.getTemplate().compiled;
                if (compiled == null) {
                    compiled = function.getTemplate().caches.countActivation(this, function);
                }
                if (compiled != null && compiled.accepts(function, argCount)) {
                    if (newTarget == function.getCallNewTarget()) {
                        return runCompiled(compiled, function, thisArg, args, argCount);
                    }
                    if (compiled.canConstruct() && !function.isDerivedConstructor()) {
                        return runCompiled(compiled, function, thisArg, args, ~argCount);
                    }
                }
                // Save the current caller stack position so function exit can restore it.
                int callerStackTop = valueStack.getStackTop();
                // Always use callerStackTop as the frame's operand stack base.
                // For resumed generators, the suspended stack values are relative and
                // will be correctly placed at the current caller position. Using the
                // original suspended stackBase would write into the caller's stack
                // region when the generator is resumed at a different call depth.
                int frameStackBase = callerStackTop;
                int restoreStackTop = callerStackTop;

                // Save and set strict mode based on function
                // Following QuickJS: each function has its own strict mode flag
                boolean savedStrictMode = context.isStrictMode();
                if (function.isStrict()) {
                    context.enterStrictMode();
                } else {
                    context.exitStrictMode();
                }

                // Create or restore stack frame
                StackFrame frame = resumeGeneratorExecution
                        ? generatorStateForExecution.getSuspendedFrame()
                        : new StackFrame(function, thisArg, args, argCount, currentFrame, newTarget, callerStackTop);
                if (!resumeGeneratorExecution) {
                    // A fresh frame already has the initial pc and return state. Its operands start at the
                    // caller's stack top, which is also the depth to restore on return.
                    frame.virtualMachine = this;
                    frame.frameStackBase = callerStackTop;
                    frame.restoreStackTop = callerStackTop;
                    frame.sp = callerStackTop;
                    frame.savedStrictMode = savedStrictMode;
                    if (currentFrame != null && currentFrame == nativeCallFrame) {
                        frame.markEnteredThroughNative();
                    }
                    if (function.isDerivedConstructor()) {
                        // Nothing to read before super() has returned.
                        frame.thisArg = null;
                    } else if (function.isArrow() && function.getCapturedDerivedThisRef() != null) {
                        frame.setDerivedThisRef(function.getCapturedDerivedThisRef());
                    } else if (function.isEvalSuperCallAllowed() && function.getCapturedDerivedThisRef() != null) {
                        frame.setDerivedThisRef(function.getCapturedDerivedThisRef());
                    }
                }
                CallFrame previousFrame = currentFrame;
                currentFrame = frame;

                try {
                    if (resumeGeneratorExecution) {
                        activateFrame(frame, previousFrame, frameStackBase, restoreStackTop, savedStrictMode,
                                generatorStateForExecution, true);
                    }
                    JSValue result = interpreter.run(frame);
                    if (tailCallPending != null) {
                        TailCallRequest request = tailCallPending;
                        function = request.function();
                        JSContext home = function.getHomeContext();
                        if (home != null && home != context) {
                            // The active driver can take this transfer only if it entered the frame that just retired.
                            if (foreignTailCaller == tailCallBoundary()) {
                                return result;
                            }
                            break tailCallLoop;
                        }
                        tailCallPending = null;
                        thisArg = request.receiver();
                        args = request.args();
                        argCount = request.argCount();
                        newTarget = function.getCallNewTarget();
                        continue tailCallLoop;
                    }
                    return result;
                } catch (RuntimeException | StackOverflowError | JSTerminationException e) {
                    throw leaveFailed(function, frame, previousFrame, savedStrictMode, e);
                }
            }
        } finally {
            // Restore the caller's exception state, but never overwrite one this activation raised.
            if (callerPendingException != null && pendingException == null) {
                pendingException = callerPendingException;
            }
            if (callerContextException != null && !context.hasPendingException()) {
                context.setPendingException(callerContextException);
            }
            if (entersRealm) {
                runtime.setCurrentExecutingContext(previousExecutingContext);
            }
        }
        return executeForeignTailCalls();
    }

    public JSValue execute(JSBytecodeFunction function, JSValue thisArg, JSValue[] args, JSValue newTarget) {
        return execute(function, thisArg, args, args.length, newTarget);
    }

    public JSValue executeAsyncFunction(JSGeneratorState state) {
        yieldResult = null;
        awaited = null;
        JSGeneratorState previousActiveGeneratorState = activeGeneratorState;
        boolean previousAwaitSuspensionEnabled = awaitSuspensionEnabled;
        activeGeneratorState = state;
        awaitSuspensionEnabled = true;
        try {
            JSBytecodeFunction function = state.getFunction();
            return execute(function, state.getThisArg(), state.getArgs(), function.getCallNewTarget());
        } finally {
            activeGeneratorState = previousActiveGeneratorState;
            awaitSuspensionEnabled = previousAwaitSuspensionEnabled;
        }
    }

    /**
     * Execute a function that the host calls, such as the callback of a timer, for the evaluation of its module, which
     * can wait for the call.
     */
    private JSValue executeCallback(JSBytecodeFunction function, JSValue thisArg, JSValue[] args, int argCount,
            JSValue newTarget) {
        JSValue[] result = new JSValue[1];
        function.getPendingEvaluation().run(context.getRuntime(),
                () -> result[0] = execute(function, thisArg, args, argCount, newTarget));
        return result[0];
    }

    /** Run each segment on its callee's VM. Even a chain that changes realms on every call has constant stack depth. */
    private JSValue executeForeignTailCalls() {
        VirtualMachine virtualMachine = this;
        JSValue result;
        do {
            TailCallRequest request = virtualMachine.tailCallPending;
            virtualMachine.tailCallPending = null;
            JSBytecodeFunction function = request.function();
            virtualMachine = function.getHomeContext().getVirtualMachine();
            Object previous = virtualMachine.foreignTailCaller;
            virtualMachine.foreignTailCaller = virtualMachine.tailCallBoundary();
            try {
                result = virtualMachine.execute(function, request.receiver(), request.args(), request.argCount(),
                        function.getCallNewTarget());
            } finally {
                virtualMachine.foreignTailCaller = previous;
            }
        } while (virtualMachine.tailCallPending != null);
        return result;
    }

    /**
     * Execute a generator function with state management. Resumes from the saved state when the generator has yielded.
     */
    public JSValue executeGenerator(JSGeneratorState state) {
        JSBytecodeFunction function = state.getFunction();
        JSValue thisArg = state.getThisArg();
        JSValue[] args = state.getArgs();
        List<JSGeneratorState.ResumeRecord> previousGeneratorResumeRecords = generatorResumeRecords;
        int previousGeneratorResumeIndex = generatorResumeIndex;
        YieldResult previousYieldResult = yieldResult;

        // Clear any previous yield result
        yieldResult = null;
        state.setAwaitSuspended(false);

        // A generator that has started resumes from its suspended frame, which execute() restores; one that has not
        // starts from the top with the resume records it was given.
        boolean useSuspendedExecutionState = state.hasSuspendedExecutionState() && state.hasPendingResumeRecord();
        generatorResumeRecords = useSuspendedExecutionState ? Collections.emptyList() : state.getResumeRecords();
        generatorResumeIndex = 0;

        JSGeneratorState previousActiveGeneratorState = activeGeneratorState;
        activeGeneratorState = state;
        boolean previousAwaitSuspensionEnabled = awaitSuspensionEnabled;
        JSValue previousGeneratorReturnValue = generatorReturnValue;
        // A return completion this generator was carrying when it suspended inside a finally block.
        generatorReturnValue = state.getReturnCompletionValue();
        if (function.isAsync()) {
            awaitSuspensionEnabled = true;
        }
        // A native constructor can iterate the generator. What the body calls is not being constructed.
        JSValue constructing = context.getConstructorNewTarget();
        JSValue nativeConstructing = context.getNativeConstructorNewTarget();
        context.setConstructorNewTarget(null);
        context.setNativeConstructorNewTarget(null);
        JSValue result;
        YieldResult currentYieldResult;
        try {
            // Execute (or resume) the generator
            result = execute(function, thisArg, args);
            currentYieldResult = yieldResult;
            // Kept across the suspension: a yield or await inside a finally block that a return
            // completion entered resumes still carrying that completion.
            state.setReturnCompletionValue(generatorReturnValue);
        } finally {
            // The calls come last: they can fail at the end of the Java stack.
            awaitSuspensionEnabled = previousAwaitSuspensionEnabled;
            activeGeneratorState = previousActiveGeneratorState;
            generatorReturnValue = previousGeneratorReturnValue;
            generatorResumeRecords = previousGeneratorResumeRecords;
            generatorResumeIndex = previousGeneratorResumeIndex;
            yieldResult = previousYieldResult;
            context.setConstructorNewTarget(constructing);
            context.setNativeConstructorNewTarget(nativeConstructing);
        }

        // Check if generator yielded
        if (currentYieldResult != null) {
            state.setState(JSGeneratorState.State.SUSPENDED_YIELD);
            if (currentYieldResult == GeneratorOpcodes.PLAIN_YIELD) {
                state.setLastYieldValue(result);
            } else {
                state.setLastYieldResult(currentYieldResult);
            }
            return result;
        } else if (awaited != null) {
            state.setAwaitSuspended(true);
            state.setState(JSGeneratorState.State.SUSPENDED_YIELD);
            // An await resumes with its value alone, whatever the last yield was.
            state.setLastYieldResult(null);
            return JSUndefined.INSTANCE;
        } else {
            // Generator completed (returned)
            state.setLastYieldResult(null);
            state.setCompleted(true);
            return result;
        }
    }

    /** Resume a synchronous generator with next(value). Only a plain yield can discard that input. */
    public JSValue executeGeneratorNext(JSGeneratorState state, JSValue value) {
        if (state.hasSuspendedExecutionState() && !state.hasPendingResumeRecord()) {
            if (state.getLastYieldType() == YieldResult.Type.YIELD && state.getSuspendedStackValues().length == 0
                    && !state.getFunction().isAsync()) {
                JSValue yielded = interpreter.tryYieldLoop(state.getSuspendedFrame(),
                        state.getSuspendedProgramCounter());
                if (yielded != null) {
                    state.setLastYieldValue(yielded);
                    return yielded;
                }
            }
            state.setPendingResumeRecord(JSGeneratorState.ResumeKind.NEXT, value);
        }
        return executeGenerator(state);
    }

    /**
     * Leave the frame of a bytecode activation for good, by a return, a tail call or an exception that no handler in it
     * catches. A suspension (yield, await) is not an exit: it goes through {@link #requestOpcodeReturnFromExecute} and
     * keeps the frame's VarRefs open for the resumption.
     */
    public void finalizeExecuteReturn(StackFrame frame) {
        frame.closeVarRefsOnExit();
        restoreExecuteCallerState(frame.restoreStackTop, frame.leave(), frame.savedStrictMode);
    }

    public JSValue getArgumentValue(int index) {
        return ((StackFrame) currentFrame).getArgument(index);
    }

    public JSString getComputedNameString(JSValue keyValue) {
        if (keyValue instanceof JSSymbol symbol) {
            return symbolName(symbol);
        }
        JSPropertyKey key = JSPropertyKey.fromValue(context, keyValue);
        if (key.isSymbol()) {
            return symbolName(key.asSymbol());
        }
        return new JSString(key.toPropertyString());
    }

    public CallFrame getCurrentFrame() {
        return currentFrame;
    }

    /**
     * The frame of the running function for code that uses its variables by name, which is a direct eval. The functions
     * of a script that have one run in the interpreter. A host can also evaluate code in any function that calls it. As
     * that can declare more variables, the VM does without the generated code of functions from then on.
     *
     * @return the frame, or null if no function is running
     * @throws JSException
     *             when the function runs in generated code. The host has not been called by a call then, but by a
     *             getter or something else that a function does without one. A second attempt succeeds.
     */
    public StackFrame getInterpretedFrame() {
        if (currentFrame == null) {
            return null;
        }
        if (currentFrame instanceof StackFrame frame && !frame.inGeneratedCode) {
            Opcode opcode = Opcode.decode(frame.instructions[frame.pc]);
            if (opcode != Opcode.EVAL && opcode != Opcode.APPLY_EVAL) {
                codeRealm = null;
            }
            return frame;
        }
        codeRealm = null;
        throw new JSException(context.throwError(
                "Cannot evaluate code in a function that a getter, a conversion or an iterator has interrupted"));
    }

    public JSValue getLastConstructorThisArg() {
        return lastConstructorThisArg;
    }

    /**
     * Get the last yield result from generator execution. Used to check if the yield was a yield* (delegation).
     */
    public YieldResult getLastYieldResult() {
        return yieldResult;
    }

    public JSValue incrementNumericValue(JSValue numeric, int delta) {
        if (numeric instanceof JSBigInt bigInt) {
            return delta >= 0 ? bigInt.add(BIGINT_ONE) : bigInt.subtract(BIGINT_ONE);
        }
        return JSNumber.of(((JSNumber) numeric).value() + delta);
    }

    public JSValue incrementValue(JSValue value, int delta) {
        return incrementNumericValue(toNumericValue(value), delta);
    }

    public void initializeConstantValueIfNeeded(JSValue constantValue) {
        if (constantValue instanceof JSFunction functionValue) {
            functionValue.initializePrototypeChain(context);
        } else if (constantValue instanceof JSObject objectValue) {
            ensureConstantObjectPrototype(objectValue);
        }
    }

    private boolean isExcludedPropertyKey(Set<JSPropertyKey> excludedKeys, JSPropertyKey key) {
        if (excludedKeys == null || excludedKeys.isEmpty()) {
            return false;
        }
        if (excludedKeys.contains(key)) {
            return true;
        }
        long canonicalIndex = key.toArrayIndex();
        if (canonicalIndex < 0 || canonicalIndex > Integer.MAX_VALUE) {
            return false;
        }
        if (excludedKeys.contains(JSPropertyKey.fromIndex((int) canonicalIndex))) {
            return true;
        }
        return excludedKeys.contains(JSPropertyKey.fromIndexString(canonicalIndex));
    }

    public boolean isUninitialized(JSValue value) {
        return value == UNINITIALIZED_MARKER;
    }

    /**
     * Leave an activation that has thrown, and restore the state of its caller.
     *
     * @param failure
     *            what the activation has thrown
     * @return the exception that the caller gets, unless it ends the evaluation
     */
    private RuntimeException leaveFailed(JSBytecodeFunction function, StackFrame frame, CallFrame previousFrame,
            boolean savedStrictMode, Throwable failure) {
        frame.closeVarRefsOnExit();
        frame.leave();
        restoreExecuteCallerState(frame.restoreStackTop, previousFrame, savedStrictMode);
        if (failure instanceof JSTerminationException termination) {
            throw termination;
        }
        if (failure instanceof JSVirtualMachineException exception) {
            return exception;
        }
        if (failure instanceof JSException exception) {
            // Preserve thrown JS values so callers can keep the original error type and realm.
            JSValue errorValue = exception.getErrorValue();
            return errorValue instanceof JSError jsError
                    ? new JSVirtualMachineException(jsError)
                    : new JSVirtualMachineException(exception.getMessage(), errorValue);
        }
        if (failure instanceof StackOverflowError overflow) {
            // An overflow outside an opcode handler, or one that left the handler no room for the error.
            JSError rangeError = context.throwStackOverflow(overflow, false);
            context.clearPendingException();
            return new JSVirtualMachineException(rangeError);
        }
        if (failure instanceof JSErrorException exception) {
            // A spec-defined error raised outside an opcode handler (for example while building the frame). Keep its
            // type instead of flattening it to an internal one.
            JSValue errorValue = context.throwError(exception);
            context.clearPendingException();
            return new JSVirtualMachineException(exception.getDetailedMessage(), errorValue);
        }
        // Anything reaching here is an engine defect, not a guest-script error. Say where it happened and keep the
        // cause. It is raised as a termination, not as a JSVirtualMachineException, which the opcode handler of the
        // caller would turn into a pending exception that the script could catch.
        throw new JSTerminationException(describeInternalFailure(function, frame, (RuntimeException) failure), failure);
    }

    public NumericPair numericPair(JSValue left, JSValue right) {
        JSValue leftNumeric = toNumericValue(left);
        if (pendingException != null) {
            return null;
        }
        JSValue rightNumeric = toNumericValue(right);
        if (pendingException != null) {
            return null;
        }
        boolean leftIsBigInt = leftNumeric instanceof JSBigInt;
        boolean rightIsBigInt = rightNumeric instanceof JSBigInt;
        if (leftIsBigInt != rightIsBigInt) {
            throwMixedBigIntTypeError();
            return null;
        }
        return new NumericPair(leftNumeric, rightNumeric, leftIsBigInt);
    }

    JSValue readReferenceValue(StackFrame frame, Opcode makeRefOpcode, int refIndex) {
        JSValue referenceValue;
        switch (makeRefOpcode) {
            case MAKE_LOC_REF -> {
                if (refIndex < 0 || refIndex >= frame.getLocals().length) {
                    return JSUndefined.INSTANCE;
                }
                referenceValue = frame.getLocals()[refIndex];
            }
            case MAKE_ARG_REF -> {
                if (refIndex < 0 || refIndex >= frame.getArgumentCount()) {
                    return JSUndefined.INSTANCE;
                }
                referenceValue = frame.getArgument(refIndex);
            }
            case MAKE_VAR_REF_REF -> referenceValue = frame.getVarRef(refIndex);
            default -> {
                return JSUndefined.INSTANCE;
            }
        }
        if (isUninitialized(referenceValue)) {
            throwVariableUninitializedReferenceError(makeRefOpcode == Opcode.MAKE_VAR_REF_REF
                    ? capturedVariableName(frame, refIndex)
                    : localVariableName(frame, refIndex));
        }
        return referenceValue;
    }

    public void requestOpcodeReturnFromExecute(StackFrame frame, JSValue returnValue) {
        restoreExecuteCallerState(frame.restoreStackTop, frame.leave(), frame.savedStrictMode);
        frame.returnValue = returnValue;
        frame.opcodeRequestedReturn = true;
    }

    /**
     * Release the VM's retained execution state.
     * <p>
     * Called from {@link JSContext#close()}. The value stack alone is up to 65,536 slots, and every slot that still
     * holds a value pins whatever object graph that value references.
     */
    public void reset() {
        valueStack.setStackTop(0);
        currentFrame = null;
        activeGeneratorState = null;
        generatorResumeRecords = Collections.emptyList();
        generatorResumeIndex = 0;
        pendingException = null;
        awaited = null;
        yieldResult = null;
        lastConstructorThisArg = null;
        tailCallPending = null;
        generatorReturnValue = null;
        Arrays.fill(smallArgsBuffer, null);
        singleArgBuffer[0] = null;
    }

    void restoreExecuteCallerState(int restoreStackTop, CallFrame previousFrame, boolean savedStrictMode) {
        // setStackTop rather than a raw field write: it clears the frame's vacated operand slots so
        // the values they held stop pinning object graphs.
        valueStack.setStackTop(restoreStackTop);
        currentFrame = previousFrame;
        if (savedStrictMode) {
            context.enterStrictMode();
        } else {
            context.exitStrictMode();
        }
    }

    private void restoreGeneratorFrame(StackFrame frame, int frameStackBase,
            JSGeneratorState generatorStateForExecution) {
        valueStack.stackTop = frameStackBase;
        JSStackValue[] suspendedStackValues = generatorStateForExecution.getSuspendedStackValues();
        if (suspendedStackValues != null && suspendedStackValues.length > 0) {
            // The generator can resume above the depth it was suspended at.
            valueStack.ensureCapacity(frameStackBase + suspendedStackValues.length);
            System.arraycopy(suspendedStackValues, 0, valueStack.stack, frameStackBase, suspendedStackValues.length);
        }
        frame.sp = frameStackBase + (suspendedStackValues == null ? 0 : suspendedStackValues.length);
        int suspendedProgramCounter = generatorStateForExecution.getSuspendedProgramCounter();
        frame.pc = suspendedProgramCounter;
        YieldResult.Type yieldType = generatorStateForExecution.getLastYieldType();
        JSGeneratorState.ResumeRecord pendingResumeRecord = generatorStateForExecution.consumePendingResumeRecord();
        if (pendingResumeRecord != null) {
            if (yieldType == YieldResult.Type.YIELD_STAR) {
                generatorResumeRecords = Collections.singletonList(pendingResumeRecord);
                generatorResumeIndex = 0;
            } else if (yieldType == YieldResult.Type.ASYNC_YIELD_STAR) {
                // An async yield* step resumes with what it received and how; its loop delegates the request.
                frame.push(pendingResumeRecord.value());
                frame.push(JSNumber.of(switch (pendingResumeRecord.kind()) {
                    case NEXT -> 0;
                    case RETURN -> 1;
                    case THROW -> 2;
                }));
            } else if (pendingResumeRecord.kind() == JSGeneratorState.ResumeKind.THROW) {
                pendingException = pendingResumeRecord.value();
                context.setPendingException(pendingResumeRecord.value());
            } else if (pendingResumeRecord.kind() == JSGeneratorState.ResumeKind.RETURN) {
                generatorReturnValue = pendingResumeRecord.value();
                pendingException = GENERATOR_RETURN_SIGNAL;
                context.setPendingException(GENERATOR_RETURN_SIGNAL);
            } else if (yieldType == YieldResult.Type.INITIAL_YIELD) {
                // INITIAL_YIELD starts the body with no input (QuickJS exec_no_arg). Only a yield expression
                // or an await consumes the value supplied on resumption.
                generatorStateForExecution.setLastYieldResult(null);
            } else {
                frame.push(pendingResumeRecord.value());
            }
        }
    }

    /**
     * Go on with an activation that generated code has started.
     *
     * @param frame
     *            the frame, with its variables, operands and program counter
     * @return the result of the activation
     */
    public JSValue resume(StackFrame frame) {
        CallFrame caller = frame.getCaller();
        enterFrame(frame);
        try {
            return interpreter.run(frame);
        } catch (RuntimeException | StackOverflowError | JSTerminationException e) {
            throw leaveFailed((JSBytecodeFunction) frame.getFunction(), frame, caller, frame.savedStrictMode, e);
        }
    }

    /** Run the generated code of a function for something that has none itself. */
    private JSValue runCompiled(CompiledFunction compiled, JSBytecodeFunction function, JSValue receiver,
            JSValue[] args, int argCount) {
        CallFrame caller = currentFrame;
        boolean strict = context.isStrictMode();
        int stackTop = valueStack.stackTop;
        JSValue result;
        try {
            result = compiled.start(this, caller, function, receiver, args, argCount);
        } catch (StackOverflowError overflow) {
            restoreExecuteCallerState(stackTop, caller, strict);
            JSError rangeError = context.throwStackOverflow(overflow, false);
            context.clearPendingException();
            throw new JSVirtualMachineException(rangeError);
        } catch (JSVirtualMachineException e) {
            throw e;
        } catch (RuntimeException e) {
            // The script gets its exceptions in another way, so this is a defect of the engine or the host.
            JSBytecodeFunction running = currentFrame != null
                    && currentFrame.getFunction() instanceof JSBytecodeFunction other ? other : function;
            throw new JSTerminationException(describeInternalFailure(running, currentFrame, e), e);
        } finally {
            restoreExecuteCallerState(stackTop, caller, strict);
        }
        if (result == null) {
            return JSNumber.of(number);
        }
        if (result == CompiledFunction.THROWN) {
            JSValue exception = pendingException;
            pendingException = null;
            context.clearPendingException();
            throw ExceptionUnwinder.describe(this, exception);
        }
        return result;
    }

    /**
     * Safely convert an exception object to a string without calling JavaScript methods. This is used when already in
     * an exception state to avoid cascading failures.
     * <p>
     * Own data properties only. {@code JSObject.get} invokes accessors, so reading {@code message} that way ran
     * arbitrary user code <em>during</em> exception unwinding — exactly the cascading failure this method exists to
     * prevent — and the {@code catch (Exception e)} around it hid whatever that code did, including a second pending
     * exception overwriting the one being reported.
     *
     * @param exception
     *            the thrown value
     * @return a description of the thrown value built without running any script
     */
    String safeExceptionToString(JSValue exception) {
        if (exception == null) {
            return "null";
        }

        // For primitive values, use direct conversion
        if (!(exception instanceof JSObject exceptionObject)) {
            return exception.toString();
        }

        String message = ownDataPropertyAsString(exceptionObject, JSPropertyKey.MESSAGE);
        if (message != null) {
            return message;
        }
        String name = ownDataPropertyAsString(exceptionObject, JSPropertyKey.NAME);
        if (name != null) {
            return name;
        }

        // Fall back to Java toString
        return exceptionObject.toString();
    }

    public void saveActiveGeneratorSuspendedExecutionState(StackFrame frame, int programCounter, JSStackValue[] stack,
            int stackTop, int stackBase) {
        if (activeGeneratorState == null) {
            return;
        }
        int stackLength = Math.max(0, stackTop - stackBase);
        JSStackValue[] suspendedStackValues = EMPTY_SUSPENDED_STACK;
        if (stackLength > 0) {
            suspendedStackValues = new JSStackValue[stackLength];
            System.arraycopy(stack, stackBase, suspendedStackValues, 0, stackLength);
        }
        activeGeneratorState.saveSuspendedExecutionState(frame, programCounter, suspendedStackValues);
    }

    public void setArgumentValue(int index, JSValue value) {
        // A write through PUT_ARG also updates its corresponding simple parameter binding, if any.
        ((StackFrame) currentFrame).setArgument(index, value);
    }

    /**
     * Set an execution deadline for the VM: once it passes, {@link #checkExecutionInterrupt()} ends the evaluation with
     * a {@link JSTerminationException}. The deadline is converted to a {@link System#nanoTime()} reading, so a change
     * to the wall clock afterwards does not move it; a deadline more than {@link #MAX_EXECUTION_DEADLINE_MILLIS} away
     * is that far away.
     *
     * @param deadlineMillis
     *            the deadline in {@link System#currentTimeMillis()} milliseconds, or 0 to clear it
     */
    public void setExecutionDeadline(long deadlineMillis) {
        if (deadlineMillis == 0) {
            executionDeadlineNanoTime = NO_EXECUTION_DEADLINE;
        } else {
            long remainingMillis = Math.min(MAX_EXECUTION_DEADLINE_MILLIS,
                    Math.max(0, deadlineMillis - System.currentTimeMillis()));
            executionDeadlineNanoTime = System.nanoTime() + remainingMillis * 1_000_000L;
        }
        this.interruptCounter = INTERRUPT_CHECK_INTERVAL;
    }

    public void setObjectName(JSValue objectValue, JSString nameValue) {
        if (!(objectValue instanceof JSObject object)) {
            return;
        }
        if (objectValue instanceof JSNativeFunction) {
            object.defineProperty(JSPropertyKey.NAME, nameValue, JSPropertyDescriptor.DataState.Configurable);
            return;
        }
        JSPropertyDescriptor existingNameDescriptor = object.getOwnPropertyDescriptor(JSPropertyKey.NAME);
        if (existingNameDescriptor != null) {
            // Match QuickJS js_object_has_name():
            // - accessor or non-data descriptors count as already named
            // - data descriptors with non-string values count as already named
            // - data descriptors with non-empty string values count as already named
            // only empty-string data name can be replaced.
            if (!existingNameDescriptor.isDataDescriptor() || !existingNameDescriptor.hasValue()) {
                return;
            }
            JSValue existingNameValue = existingNameDescriptor.getValue();
            if (!(existingNameValue instanceof JSString existingNameString)) {
                return;
            }
            if (!existingNameString.value().isEmpty()) {
                return;
            }
        }
        object.defineProperty(JSPropertyKey.NAME, nameValue, JSPropertyDescriptor.DataState.Configurable);
    }

    public JSValue shiftBigInt(JSBigInt value, JSBigInt shiftCount, boolean leftShiftOperator) {
        BigInteger count = shiftCount.value();
        boolean countPositive = count.signum() >= 0;
        boolean performLeftShift = leftShiftOperator == countPositive;
        BigInteger magnitude = count.abs();
        if (magnitude.bitLength() > 31) {
            if (performLeftShift) {
                pendingException = context.throwRangeError("Maximum BigInt size exceeded");
                return JSUndefined.INSTANCE;
            }
            return new JSBigInt(value.value().signum() < 0 ? -1 : 0);
        }
        int shift = magnitude.intValue();
        return performLeftShift ? value.shiftLeft(shift) : value.shiftRight(shift);
    }

    boolean shouldUseMappedArguments(JSFunction function) {
        return function instanceof JSBytecodeFunction bytecodeFunction && !bytecodeFunction.isStrict()
                && !bytecodeFunction.isArrow() && !bytecodeFunction.hasParameterExpressions();
    }

    /**
     * Return a reusable 1-element args array containing the given value. The returned array is owned by this VM —
     * callers must not retain it.
     */
    public JSValue[] singleArg(JSValue value) {
        singleArgBuffer[0] = value;
        return singleArgBuffer;
    }

    /** Suspend on a primitive or on the promise that PromiseResolve gave for an object. */
    public void suspendAwait(StackFrame frame, JSValue value) {
        assert !(value instanceof JSObject) || value instanceof JSPromise;
        awaited = value;
        saveActiveGeneratorSuspendedExecutionState(frame, frame.pc, valueStack.stack, frame.sp, frame.frameStackBase);
        requestOpcodeReturnFromExecute(frame, JSUndefined.INSTANCE);
    }

    /** The frame below a tail activation, or the VM itself at top level. Null means no driver is active. */
    private Object tailCallBoundary() {
        return currentFrame != null ? currentFrame : this;
    }

    JSValue throwMixedBigIntTypeError() {
        pendingException = context.throwTypeError("Cannot mix BigInt and other types, use explicit conversions");
        return JSUndefined.INSTANCE;
    }

    /**
     * Raise the temporal-dead-zone ReferenceError, naming the variable when it is known.
     * <p>
     * A message that names nothing, such as {@code "variable is uninitialized"}, would give the developer nothing to go
     * on for a TDZ error in a large function, even though the local variable names are in the bytecode. The wording
     * matches V8's, which the engine is tested against.
     *
     * @param variableName
     *            the variable's name, or {@code null} when it is not recoverable
     */
    public void throwVariableUninitializedReferenceError(String variableName) {
        String message = variableName == null || variableName.isEmpty()
                ? "Cannot access a variable before initialization"
                : "Cannot access '" + variableName + "' before initialization";
        throw new JSVirtualMachineException(context.throwReferenceError(message));
    }

    public JSValue toNumericValue(JSValue value) {
        JSValue primitive;
        try {
            primitive = JSTypeConversions.toPrimitive(context, value, JSTypeConversions.PreferredType.NUMBER);
        } catch (JSVirtualMachineException e) {
            captureVMException(e);
            return JSNumber.of(Double.NaN);
        }
        capturePendingException();
        if (primitive instanceof JSBigInt || primitive instanceof JSNumber) {
            return primitive;
        }
        JSValue result = JSTypeConversions.toNumber(context, primitive);
        capturePendingException();
        return result;
    }

    /**
     * Convert a value to an object (auto-boxing for primitives). Returns null for null and undefined. Since JSFunction
     * now extends JSObject, functions are already objects.
     */
    public JSObject toObject(JSValue value) {
        return JSTypeConversions.toObject(context, value);
    }

    /**
     * Convert a runtime value to an ECMAScript property key value (string or symbol).
     *
     * @throws JSVirtualMachineException
     *             when the conversion has thrown
     */
    public JSValue toPropertyKeyValue(JSValue rawKey) {
        if (rawKey instanceof JSString || rawKey instanceof JSSymbol) {
            return rawKey;
        }
        JSPropertyKey key = JSPropertyKey.fromValue(context, rawKey);
        if (context.hasPendingException()) {
            throw new JSVirtualMachineException("The conversion to a property key has thrown",
                    context.getPendingException());
        }
        if (key.isSymbol()) {
            return key.asSymbol();
        }
        if (key.isIndex()) {
            return JSNumber.of(key.asIndex());
        }
        String keyString = key.asString();
        return new JSString(keyString != null ? keyString : key.toPropertyString());
    }

    /**
     * Try a getter whose entire body is PUSH_THIS, GET_FIELD, RETURN. An implicit call has no argument slots to reuse,
     * so the receiver must fit above the caller's published stack top. The field method checks the receiver binding,
     * depth and interrupt budget and reads only cached data properties.
     *
     * @return the field value, or null to call the getter normally
     */
    public JSValue tryFieldGetter(JSBytecodeFunction function, JSObject receiver) {
        byte[] code = function.getBytecode().getInstructions();
        if (code.length != 1 + OpcodeCodes.SIZE_I32 + 1 || code[code.length - 1] != OpcodeCodes.RETURN) {
            return null;
        }
        int top = valueStack.stackTop;
        if (!(currentFrame instanceof StackFrame caller) || pendingException != null || top >= valueStack.stack.length
                || !function.isDirectlyCallable(context)) {
            return null;
        }
        JSValue result = Interpreter.tryFieldMethod(caller, function, receiver, caller.sp);
        if (result != null) {
            // PUSH_THIS would overwrite a discarded operand here and RETURN would release it.
            valueStack.stack[top] = null;
        }
        return result;
    }

    void writeReferenceValue(StackFrame frame, Opcode makeRefOpcode, int refIndex, JSValue value) {
        switch (makeRefOpcode) {
            case MAKE_LOC_REF -> {
                if (refIndex >= 0 && refIndex < frame.getLocals().length) {
                    if (isUninitialized(frame.getLocals()[refIndex])) {
                        throwVariableUninitializedReferenceError(localVariableName(frame, refIndex));
                    }
                    frame.getLocals()[refIndex] = value;
                }
            }
            case MAKE_ARG_REF -> {
                if (refIndex >= 0 && refIndex < frame.getArgumentCount()) {
                    frame.setArgument(refIndex, value);
                }
            }
            case MAKE_VAR_REF_REF -> {
                if (isUninitialized(frame.getVarRef(refIndex))) {
                    throwVariableUninitializedReferenceError(capturedVariableName(frame, refIndex));
                }
                frame.setVarRef(refIndex, value);
            }
            default -> {
            }
        }
    }

    /**
     * The name of a variable that the running function captured.
     *
     * @param frame
     *            the active stack frame
     * @param captureIndex
     *            the index among the function's captures
     * @return the declared name, or {@code null} when it is unavailable
     */
    public static String capturedVariableName(StackFrame frame, int captureIndex) {
        return frame.getFunction() instanceof JSBytecodeFunction function
                ? function.getCapturedVarName(captureIndex)
                : null;
    }

    /**
     * Build a diagnostic message for an engine defect that escaped the interpreter loop.
     *
     * @param function
     *            the function being executed
     * @param frame
     *            the frame being executed
     * @param failure
     *            the escaping exception
     * @return a message naming the function, the program counter and the failure type
     */
    private static String describeInternalFailure(JSBytecodeFunction function, CallFrame frame,
            RuntimeException failure) {
        StringBuilder message = new StringBuilder("Internal engine error");
        message.append(" at pc=").append(frame == null ? 0 : frame.pc);
        if (function != null) {
            String functionName = function.getName();
            message.append(" in ")
                    .append(functionName == null || functionName.isEmpty() ? "<anonymous>" : functionName);
        }
        message.append(": ").append(failure.getClass().getName());
        String failureMessage = failure.getMessage();
        if (failureMessage != null && !failureMessage.isEmpty()) {
            message.append(": ").append(failureMessage);
        }
        return message.toString();
    }

    /**
     * Whether a value is the marker a generator's {@code return()} unwinds the body with: a return completion that runs
     * finally blocks and disposes resources on its way out, which is not an error.
     *
     * @param value
     *            the value
     * @return true for the marker
     */
    public static boolean isGeneratorReturnSignal(JSValue value) {
        return value == GENERATOR_RETURN_SIGNAL;
    }

    /**
     * Whether a call further out is at the same place of the same code, which means inside the same handlers: in a
     * recursion, every call but the outermost one can leave an overflow to the next.
     */
    private static boolean isRepeatedFurtherOut(CallFrame frame) {
        CallFrame outer = frame.getCaller();
        for (int i = 0; i < MAX_RECURSION_CYCLE && outer != null; i++) {
            if (outer.getBytecode() == frame.getBytecode() && outer.pc == frame.pc) {
                return true;
            }
            outer = outer.getCaller();
        }
        return false;
    }

    /** Whether the code of a frame is strict, which decides what a failed assignment does. */
    private static boolean isStrict(CallFrame frame) {
        return frame != null && (((JSBytecodeFunction) frame.getFunction()).isStrict()
                || frame instanceof StackFrame activation && activation.isStrictCode());
    }

    /**
     * Whether a binding's value is the marker of its temporal dead zone: declared, not yet initialized.
     *
     * @param value
     *            the value
     * @return true for the marker
     */
    public static boolean isUninitializedMarker(JSValue value) {
        return value == UNINITIALIZED_MARKER;
    }

    /**
     * Resolve a local variable's declared name from the running function's bytecode.
     *
     * @param frame
     *            the active stack frame
     * @param localIndex
     *            the local slot index
     * @return the declared name, or {@code null} when it is unavailable
     */
    public static String localVariableName(StackFrame frame, int localIndex) {
        if (frame == null || localIndex < 0) {
            return null;
        }
        JSFunction function = frame.getFunction();
        if (!(function instanceof JSBytecodeFunction bytecodeFunction)) {
            return null;
        }
        String[] names = bytecodeFunction.getBytecode().getLocalVarNames();
        return names != null && localIndex < names.length ? names[localIndex] : null;
    }

    /**
     * Read an own data property as a string without invoking any accessor or Proxy trap.
     * <p>
     * {@code getOwnPropertyDescriptor} is virtual, and {@link JSProxy} overrides it with the
     * {@code getOwnPropertyDescriptor} trap, so reading through it would re-enter guest code for a thrown Proxy —
     * during exception unwinding, which is exactly what this path exists to avoid.
     * {@code getOwnDataPropertyForDiagnostics} is {@code final} and reads physical storage only.
     *
     * @param object
     *            the object to read from
     * @param key
     *            the property key
     * @return the property rendered as a string, or {@code null} when it is absent, is an accessor, or belongs to a
     *         Proxy
     */
    private static String ownDataPropertyAsString(JSObject object, JSPropertyKey key) {
        JSValue value = object.getOwnDataPropertyForDiagnostics(key);
        if (value instanceof JSString stringValue) {
            return stringValue.value();
        }
        if (JSTypeChecking.isUndefinedOrMissing(value)) {
            return null;
        }
        return value.toString();
    }

    private static JSString symbolName(JSSymbol symbol) {
        String description = symbol == null ? null : symbol.getDescription();
        if (symbol != null && symbol.isPrivateName()) {
            return new JSString(description);
        }
        if (description == null) {
            return JSString.EMPTY;
        }
        return new JSString("[" + description + "]");
    }
    public record NumericPair(JSValue left, JSValue right, boolean bigInt) {
    }

    enum PendingExceptionAction {
        CONTINUE,
        NONE,
        RETURN
    }

    /** Replacement activation prepared by a tail-call opcode. */
    public record TailCallRequest(JSBytecodeFunction function, JSValue receiver, JSValue[] args, int argCount) {
    }
}
