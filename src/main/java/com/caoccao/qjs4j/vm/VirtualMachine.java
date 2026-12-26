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
import com.caoccao.qjs4j.core.function.JSConstructorType;
import com.caoccao.qjs4j.core.iterator.JSGeneratorState;
import com.caoccao.qjs4j.core.value.JSStackValue;
import com.caoccao.qjs4j.exceptions.JSEngineInvariantException;
import com.caoccao.qjs4j.exceptions.JSErrorException;
import com.caoccao.qjs4j.exceptions.JSException;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import com.caoccao.qjs4j.exceptions.JSVirtualMachineException;
import com.caoccao.qjs4j.vm.bytecode.BytecodeOperands;
import com.caoccao.qjs4j.vm.codegen.CompiledLoop;
import com.caoccao.qjs4j.vm.opcode.CallOpcodes;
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
    /** The {@link #executionDeadlineNanoTime} of a VM without a deadline. */
    static final long NO_EXECUTION_DEADLINE = Long.MIN_VALUE;
    /**
     * Calls with at most this many arguments borrow {@link #smallArgsBuffer} instead of allocating an argument array.
     */
    static final int SMALL_ARGS_BUFFER_SIZE = 8;
    public static final JSValue UNINITIALIZED_MARKER = new JSSymbol("UninitializedMarker");
    public JSGeneratorState activeGeneratorState;
    public boolean awaitSuspensionEnabled;
    public JSPromise awaitSuspensionPromise;
    public final JSContext context;
    public StackFrame currentFrame;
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
    /** The {@code this} of the last activation to return, null for a derived constructor without one. */
    public JSValue lastConstructorThisArg;
    /** The steps that a register plan runs before it gets the code of a {@link CompiledLoop}. */
    public long loopCompilationThreshold;
    /** The frame whose script called the native function now running, or null; see {@link CallOpcodes}. */
    public StackFrame nativeCallFrame;
    public JSValue pendingException;
    final JSValue[] singleArgBuffer = new JSValue[1]; // Reusable 1-element args buffer
    public final JSValue[] smallArgsBuffer = new JSValue[SMALL_ARGS_BUFFER_SIZE]; // Reusable small args buffer
    public TailCallRequest tailCallPending; // Set by TAIL_CALL handler for trampoline in execute()
    public final CallStack valueStack;
    public YieldResult yieldResult; // Set when generator yields

    public VirtualMachine(JSContext context) {
        this.valueStack = new CallStack(context.getRuntime().getOptions().getMaxOperandStackSize());
        this.context = context;
        this.interpreter = new Interpreter(this);
        long threshold = context.getRuntime().getOptions().getLoopCompilationThreshold();
        this.loopCompilationThreshold = threshold < 0 ? Long.MAX_VALUE : threshold;
        this.generatorResumeRecords = Collections.emptyList();
    }

    /**
     * Begin an activation of a frame: set its program counter and operand stack, and, for a resumed generator, put back
     * the operands it was suspended with and deliver the value it is resumed with.
     */
    void activateFrame(StackFrame frame, StackFrame caller, int frameStackBase, int restoreStackTop,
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

    private boolean captureConstructorException(JSContext realm) {
        if (!realm.hasPendingException()) {
            return false;
        }
        if (realm != context) {
            context.setPendingException(realm.takePendingException());
        }
        return true;
    }

    /**
     * Convert an engine error that escaped an opcode handler into {@link #pendingException} so the interpreter loop can
     * route it to the script's own catch handlers.
     * <p>
     * Only the three JS error carriers are converted. A bare {@link NullPointerException} or {@link ClassCastException}
     * is an engine defect, not a script error, so it is left to propagate and be reported as an internal engine error.
     *
     * @param e
     *            the exception that escaped the handler
     * @return true when the exception became a pending exception, false when it must propagate
     */
    public boolean captureHandlerException(RuntimeException e) {
        if (e instanceof JSVirtualMachineException vmException) {
            captureVMException(vmException);
            return true;
        }
        if (e instanceof JSException jsException) {
            JSValue errorValue = jsException.getErrorValue();
            pendingException = errorValue != null
                    ? errorValue
                    : context.throwError(
                            jsException.getMessage() != null ? jsException.getMessage() : "Unhandled exception");
            context.clearPendingException();
            return true;
        }
        if (e instanceof JSErrorException errorException) {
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
     * Convert a JSVirtualMachineException to a pendingException so the VM's JS exception handling mechanism (catch
     * handlers on the value stack) can process it.
     */
    public void captureVMException(JSVirtualMachineException e) {
        pendingException = e.getThrownValue();
        if (pendingException == null) {
            pendingException = context.hasPendingException()
                    ? context.getPendingException()
                    : context.throwError(e.getMessage() != null ? e.getMessage() : "Unhandled exception");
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
     * Clear the pending exception in the VM. This is needed when an async function catches an exception.
     */
    public void clearPendingException() {
        this.pendingException = null;
    }

    public JSValue constructFunction(JSFunction function, JSValue[] args, JSValue newTarget) {
        if (function instanceof JSBoundFunction boundFunction) {
            JSFunction targetFunction = boundFunction.getTarget();
            if (!JSTypeChecking.isConstructor(targetFunction)) {
                context.throwTypeError(boundFunction.getName() + " is not a constructor");
                return JSUndefined.INSTANCE;
            }
            JSValue adjustedNewTarget = newTarget == function ? targetFunction : newTarget;
            return constructFunction(targetFunction, boundFunction.prependBoundArgs(args), adjustedNewTarget);
        }
        JSConstructorType constructorType = function.getConstructorType();
        if (constructorType == null) {
            JSValue result = JSCall.constructOrdinary(context, function, args, newTarget);
            return context.hasPendingException() ? null : result;
        }

        JSContext constructorContext = function.getRealmContext() != null ? function.getRealmContext() : context;
        JSObject preResolvedPrototype = null;
        if (isErrorConstructorType(constructorType) && newTarget instanceof JSObject newTargetObject) {
            preResolvedPrototype = resolveConstructorPrototype(constructorContext, function, newTargetObject);
            if (captureConstructorException(constructorContext)) {
                return null;
            }
        }

        JSValue result;
        JSValue savedNewTarget = context.getConstructorNewTarget();
        JSValue savedConstructorContextNewTarget = null;
        JSValue savedNativeConstructorContextNewTarget = constructorContext.getNativeConstructorNewTarget();
        context.setConstructorNewTarget(newTarget);
        if (constructorContext != context) {
            savedConstructorContextNewTarget = constructorContext.getConstructorNewTarget();
            constructorContext.setConstructorNewTarget(newTarget);
        }
        constructorContext.setNativeConstructorNewTarget(newTarget);
        try {
            result = constructorType.create(constructorContext, args);
        } catch (JSErrorException e) {
            context.throwError(e);
            return null;
        } finally {
            constructorContext.setNativeConstructorNewTarget(savedNativeConstructorContextNewTarget);
            if (constructorContext != context) {
                constructorContext.setConstructorNewTarget(savedConstructorContextNewTarget);
            }
            context.setConstructorNewTarget(savedNewTarget);
        }
        if (constructorContext != context && constructorContext.hasPendingException()) {
            context.setPendingException(constructorContext.getPendingException());
            constructorContext.clearPendingException();
        }
        if (context.hasPendingException()) {
            return null;
        }

        // Resolve the prototype from newTarget after constructor argument processing
        // except for Error constructors where spec-observable ordering requires
        // newTarget.prototype lookup before message coercion.
        if (result instanceof JSObject jsObject && !jsObject.isProxy()) {
            JSObject resolvedPrototype = preResolvedPrototype;
            if (resolvedPrototype == null && newTarget instanceof JSObject newTargetObject) {
                resolvedPrototype = resolveConstructorPrototype(constructorContext, function, newTargetObject);
                if (captureConstructorException(constructorContext)) {
                    return null;
                }
            }
            if (resolvedPrototype != null) {
                jsObject.setPrototype(resolvedPrototype);
            } else {
                constructorContext.transferPrototype(jsObject, function);
            }
            if (jsObject instanceof JSDataView dataView && !dataView.validateConstructorState(context)) {
                return null;
            }
        }
        return result;
    }

    public JSPromise consumeAwaitSuspensionPromise() {
        JSPromise promise = awaitSuspensionPromise;
        awaitSuspensionPromise = null;
        return promise;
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

        for (JSPropertyKey key : sourceObject.getOwnPropertyKeys()) {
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

    public JSObject createReferenceObject(Opcode makeRefOpcode, int refIndex, String atomName) {
        StackFrame capturedFrame = currentFrame;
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
                JSFunction currentFunc = currentFrame.getFunction();
                return createArgumentsObject(currentFrame, currentFunc, shouldUseMappedArguments(currentFunc));

            case BytecodeOperands.SPECIAL_OBJECT_MAPPED_ARGUMENTS :
                // Legacy mapped arguments (shares with function parameters)
                JSFunction mappedFunc = currentFrame.getFunction();
                boolean canMap = mappedFunc != null
                        && !(mappedFunc instanceof JSBytecodeFunction bytecodeFunction && bytecodeFunction.isStrict());
                return createArgumentsObject(currentFrame, mappedFunc, canMap);

            case BytecodeOperands.SPECIAL_OBJECT_THIS_FUNC :
                // Return the currently executing function.
                // For arrow functions and eval with super call, return the captured enclosing
                // constructor function (e.g., for super() calls in derived constructors).
                JSFunction thisFunc = currentFrame.getFunction();
                if (thisFunc instanceof JSBytecodeFunction thisBf
                        && (thisBf.isArrow() || thisBf.isEvalSuperCallAllowed())) {
                    JSFunction activeFunc = thisBf.getCapturedActiveFunction();
                    if (activeFunc != null) {
                        return activeFunc;
                    }
                }
                return thisFunc;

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
                String filename = null;
                JSFunction activeFunction = currentFrame.getFunction();
                if (activeFunction != null) {
                    filename = activeFunction.getImportMetaFilename();
                }
                if (filename == null || filename.isEmpty()) {
                    JSStackFrame scriptFrame = context.getCurrentStackFrame();
                    filename = scriptFrame != null ? scriptFrame.filename() : null;
                }
                return context.createImportMetaObject(filename);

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
                        throw new JSVirtualMachineException(
                                context.throwRangeError("Maximum call stack size exceeded"));
                    }
                    if (function == currentFrame.getFunction()) {
                        JSValue result = interpreter.tryRecursiveReturn(function, args, argCount);
                        if (result != null) {
                            lastConstructorThisArg = thisArg;
                            return result;
                        }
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
                StackFrame previousFrame = currentFrame;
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
                } catch (JSVirtualMachineException | JSTerminationException e) {
                    // Restore stack and strict mode on exception
                    frame.closeVarRefsOnExit();
                    frame.leave();
                    restoreExecuteCallerState(restoreStackTop, previousFrame, savedStrictMode);
                    throw e;
                } catch (JSException e) {
                    // Preserve thrown JS values so callers can keep the original error type and realm.
                    frame.closeVarRefsOnExit();
                    frame.leave();
                    restoreExecuteCallerState(restoreStackTop, previousFrame, savedStrictMode);
                    JSValue errorValue = e.getErrorValue();
                    if (errorValue instanceof JSError jsError) {
                        throw new JSVirtualMachineException(jsError);
                    }
                    throw new JSVirtualMachineException(e.getMessage(), errorValue);
                } catch (StackOverflowError stackOverflow) {
                    // Convert JVM StackOverflowError to JS RangeError
                    frame.closeVarRefsOnExit();
                    frame.leave();
                    restoreExecuteCallerState(restoreStackTop, previousFrame, savedStrictMode);
                    JSValue rangeError = context.throwRangeError("Maximum call stack size exceeded");
                    context.clearPendingException();
                    throw new JSVirtualMachineException("Maximum call stack size exceeded", rangeError);
                } catch (JSErrorException e) {
                    // A spec-defined error raised outside an opcode handler (for example while
                    // building the frame). Keep its type instead of flattening it to "VM error".
                    frame.closeVarRefsOnExit();
                    frame.leave();
                    restoreExecuteCallerState(restoreStackTop, previousFrame, savedStrictMode);
                    JSValue errorValue = context.throwError(e);
                    context.clearPendingException();
                    throw new JSVirtualMachineException(e.getDetailedMessage(), errorValue);
                } catch (RuntimeException e) {
                    // Anything reaching here is an engine defect, not a guest-script error. The
                    // previous "VM error: " + e.getMessage() flattened every NullPointerException,
                    // ArrayIndexOutOfBoundsException and ClassCastException into one opaque
                    // message that was frequently just "VM error: null". Say where it happened and
                    // keep the cause. It is raised as a termination, not as a JSVirtualMachineException:
                    // the caller frame's opcode handler turned that into a pending exception, so the
                    // script could catch an engine bug and the Java cause was dropped.
                    frame.closeVarRefsOnExit();
                    frame.leave();
                    restoreExecuteCallerState(restoreStackTop, previousFrame, savedStrictMode);
                    throw new JSTerminationException(describeInternalFailure(function, frame, e), e);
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
        awaitSuspensionPromise = null;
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
        VirtualMachine vm = this;
        JSValue result;
        do {
            TailCallRequest request = vm.tailCallPending;
            vm.tailCallPending = null;
            JSBytecodeFunction function = request.function();
            vm = function.getHomeContext().getVirtualMachine();
            Object previous = vm.foreignTailCaller;
            vm.foreignTailCaller = vm.tailCallBoundary();
            try {
                result = vm.execute(function, request.receiver(), request.args(), request.argCount(),
                        function.getCallNewTarget());
            } finally {
                vm.foreignTailCaller = previous;
            }
        } while (vm.tailCallPending != null);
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
            context.setConstructorNewTarget(constructing);
            context.setNativeConstructorNewTarget(nativeConstructing);
            awaitSuspensionEnabled = previousAwaitSuspensionEnabled;
            activeGeneratorState = previousActiveGeneratorState;
            generatorReturnValue = previousGeneratorReturnValue;
            generatorResumeRecords = previousGeneratorResumeRecords;
            generatorResumeIndex = previousGeneratorResumeIndex;
            yieldResult = previousYieldResult;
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
        } else if (awaitSuspensionPromise != null) {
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
        return currentFrame.getArgument(index);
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

    public StackFrame getCurrentFrame() {
        return currentFrame;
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

    private boolean isErrorConstructorType(JSConstructorType constructorType) {
        return switch (constructorType) {
            case ERROR, EVAL_ERROR, RANGE_ERROR, REFERENCE_ERROR, SYNTAX_ERROR, TYPE_ERROR, URI_ERROR, AGGREGATE_ERROR,
                    SUPPRESSED_ERROR ->
                true;
            default -> false;
        };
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

    public boolean ordinaryHasInstance(JSValue constructorValue, JSValue objectValue) {
        if (constructorValue instanceof JSBoundFunction boundFunction) {
            return ordinaryHasInstance(boundFunction.getTarget(), objectValue);
        }
        if (!(objectValue instanceof JSObject object)) {
            return false;
        }
        if (!(constructorValue instanceof JSObject constructorObject)) {
            return false;
        }

        JSValue prototypeValue = constructorObject.get(JSPropertyKey.PROTOTYPE);
        if (context.hasPendingException()) {
            JSValue pendingException = context.getPendingException();
            if (pendingException instanceof JSError jsError) {
                throw new JSVirtualMachineException(jsError);
            }
            throw new JSVirtualMachineException("instanceof check failed");
        }
        if (!(prototypeValue instanceof JSObject constructorPrototype)) {
            throw new JSVirtualMachineException(context.throwTypeError("Function has non-object prototype '"
                    + JSCall.describeValue(prototypeValue) + "' in instanceof check"));
        }

        JSObject currentPrototype = object.getPrototype();
        while (currentPrototype != null) {
            if (currentPrototype == constructorPrototype) {
                return true;
            }
            currentPrototype = currentPrototype.getPrototype();
        }
        return false;
    }

    /**
     * Invoke proxy apply trap when calling a proxy as a function. Based on QuickJS js_proxy_call (quickjs.c:50338).
     *
     * @param proxy
     *            The proxy being called
     * @param thisArg
     *            The 'this' value for the call
     * @param args
     *            The arguments
     * @return The result of the call
     */
    public JSValue proxyApply(JSProxy proxy, JSValue thisArg, JSValue[] args) {
        if (proxy.isRevoked()) {
            throw new JSException(context.throwTypeError("Cannot perform 'apply' on a proxy that has been revoked"));
        }

        JSValue target = proxy.getTarget();
        if (!JSTypeChecking.isFunction(target)) {
            throw new JSException(context.throwTypeError("proxy is not a function"));
        }

        JSValue applyTrap = proxy.getHandler().get("apply");
        if (applyTrap instanceof JSNull) {
            applyTrap = JSUndefined.INSTANCE;
        }

        if (JSTypeChecking.isUndefinedOrMissing(applyTrap)) {
            if (target instanceof JSProxy targetProxy) {
                return proxyApply(targetProxy, thisArg, args);
            }
            if (target instanceof JSNativeFunction nativeFunc) {
                return nativeFunc.call(context, thisArg, args);
            }
            if (target instanceof JSBytecodeFunction bytecodeFunc) {
                return execute(bytecodeFunc, thisArg, args);
            }
            if (target instanceof JSFunction targetFunc) {
                return targetFunc.call(context, thisArg, args);
            }
            return JSUndefined.INSTANCE;
        }

        if (!(applyTrap instanceof JSFunction applyFunc)) {
            throw new JSException(context.throwTypeError("apply trap is not a function"));
        }

        JSArray argArray = context.createJSArray(args);

        JSValue[] trapArgs = new JSValue[]{proxy.getTarget(), thisArg, argArray};
        return applyFunc.call(context, proxy.getHandler(), trapArgs);
    }

    /**
     * Invoke proxy construct trap when calling a proxy with 'new'. Based on QuickJS js_proxy_call_constructor
     * (quickjs.c:50304).
     *
     * @param proxy
     *            The proxy being constructed
     * @param args
     *            The arguments
     * @return The constructed object
     */
    public JSValue proxyConstruct(JSProxy proxy, JSValue[] args, JSValue newTarget) {
        if (proxy.isRevoked()) {
            throw new JSException(
                    context.throwTypeError("Cannot perform 'construct' on a proxy that has been revoked"));
        }

        JSValue target = proxy.getTarget();
        if (!JSTypeChecking.isConstructor(target)) {
            throw new JSException(context.throwTypeError("proxy is not a constructor"));
        }

        JSValue constructTrap = proxy.getHandler().get("construct");
        if (constructTrap instanceof JSNull) {
            constructTrap = JSUndefined.INSTANCE;
        }

        if (JSTypeChecking.isUndefinedOrMissing(constructTrap)) {
            // ES2024 10.5.13 step 7: If trap is undefined, return ? Construct(target, args, newTarget)
            if (target instanceof JSProxy targetProxy) {
                return proxyConstruct(targetProxy, args, newTarget);
            }
            if (target instanceof JSFunction targetFunc) {
                JSValue result = constructFunction(targetFunc, args, newTarget);
                if (result == null) {
                    throw new JSException(context.getPendingException());
                }
                return result;
            }
            throw new JSException(context.throwTypeError("proxy target is not a constructor"));
        }

        if (!(constructTrap instanceof JSFunction constructFunc)) {
            throw new JSException(context.throwTypeError("construct trap is not a function"));
        }

        JSArray argArray = context.createJSArray(args);

        JSValue[] trapArgs = new JSValue[]{target, argArray, newTarget};

        JSValue result = constructFunc.call(context, proxy.getHandler(), trapArgs);

        if (!(result instanceof JSObject)) {
            throw new JSException(context.throwTypeError("'construct' on proxy: trap returned non-object ('"
                    + JSTypeConversions.toString(context, result) + "')"));
        }

        return result;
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
        awaitSuspensionPromise = null;
        yieldResult = null;
        lastConstructorThisArg = null;
        tailCallPending = null;
        generatorReturnValue = null;
        Arrays.fill(smallArgsBuffer, null);
        singleArgBuffer[0] = null;
    }

    void restoreExecuteCallerState(int restoreStackTop, StackFrame previousFrame, boolean savedStrictMode) {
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
        if (!(exception instanceof JSObject exceptionObj)) {
            return exception.toString();
        }

        String message = ownDataPropertyAsString(exceptionObj, JSPropertyKey.MESSAGE);
        if (message != null) {
            return message;
        }
        String name = ownDataPropertyAsString(exceptionObj, JSPropertyKey.NAME);
        if (name != null) {
            return name;
        }

        // Fall back to Java toString
        return exceptionObj.toString();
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
        currentFrame.setArgument(index, value);
    }

    /**
     * Set an execution deadline for the VM: once it passes, {@link #checkExecutionInterrupt()} ends the evaluation with
     * a {@link JSTerminationException}. The deadline is converted to a {@link System#nanoTime()} reading, so a change
     * to the wall clock afterwards does not move it; a deadline more than {@link #MAX_EXECUTION_DEADLINE_MILLIS} away
     * is that far away.
     *
     * @param deadlineMs
     *            the deadline in {@link System#currentTimeMillis()} milliseconds, or 0 to clear it
     */
    public void setExecutionDeadline(long deadlineMs) {
        if (deadlineMs == 0) {
            executionDeadlineNanoTime = NO_EXECUTION_DEADLINE;
        } else {
            long remainingMs = Math.min(MAX_EXECUTION_DEADLINE_MILLIS,
                    Math.max(0, deadlineMs - System.currentTimeMillis()));
            executionDeadlineNanoTime = System.nanoTime() + remainingMs * 1_000_000L;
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
                pendingException = context.throwRangeError("BigInt shift count is too large");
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
     */
    public JSValue toPropertyKeyValue(JSValue rawKey) {
        if (rawKey instanceof JSString || rawKey instanceof JSSymbol) {
            return rawKey;
        }
        JSPropertyKey key = JSPropertyKey.fromValue(context, rawKey);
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
        StackFrame caller = currentFrame;
        int top = valueStack.stackTop;
        if (caller == null || pendingException != null || top >= valueStack.stack.length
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
    private static String describeInternalFailure(JSBytecodeFunction function, StackFrame frame,
            RuntimeException failure) {
        StringBuilder message = new StringBuilder("Internal engine error");
        message.append(" at pc=").append(frame.pc);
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

    private static JSObject resolveConstructorPrototype(JSContext realm, JSFunction function, JSObject newTarget) {
        return realm.getPrototypeFromConstructor(newTarget, realm.getIntrinsicDefaultPrototypeName(function));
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
