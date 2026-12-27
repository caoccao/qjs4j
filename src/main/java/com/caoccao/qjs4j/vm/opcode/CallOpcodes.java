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

package com.caoccao.qjs4j.vm.opcode;

import com.caoccao.qjs4j.compilation.lexer.JSKeyword;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.proxy.JSReflectObject;
import com.caoccao.qjs4j.core.value.JSStackValue;
import com.caoccao.qjs4j.exceptions.*;
import com.caoccao.qjs4j.utils.ByteArrayAccess;
import com.caoccao.qjs4j.vm.CallStack;
import com.caoccao.qjs4j.vm.Interpreter;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.bytecode.BytecodeOperands;
import com.caoccao.qjs4j.vm.bytecode.CallSites;
import com.caoccao.qjs4j.vm.function.InstancePlan;

/** Function, constructor and direct eval calls, including tail-call frame replacement. */
public final class CallOpcodes {
    private CallOpcodes() {
    }

    /** The callee snapshots these arguments on entry. The common counts need no copy loop. */
    private static JSValue[] bytecodeArguments(VirtualMachine vm, int first, int count) {
        if (count == 0) {
            return JSValue.NO_ARGS;
        }
        JSStackValue[] stack = vm.valueStack.stack;
        JSValue[] args = vm.smallArgsBuffer;
        switch (count) {
            case 1 -> args[0] = (JSValue) stack[first];
            case 2 -> {
                args[0] = (JSValue) stack[first];
                args[1] = (JSValue) stack[first + 1];
            }
            case 3 -> {
                args[0] = (JSValue) stack[first];
                args[1] = (JSValue) stack[first + 1];
                args[2] = (JSValue) stack[first + 2];
            }
            default -> {
                if (count > args.length) {
                    args = new JSValue[count];
                }
                copyArguments(stack, first, args, count);
            }
        }
        return args;
    }

    /**
     * The arguments end at the top of the operand stack in both layouts. The base for the callee and its result must be
     * explicit because {@code fn.call(thisArg, ...args)} has an extra operand below the arguments.
     */
    public static JSValue callBytecode(StackFrame frame, JSBytecodeFunction function, JSValue receiver,
            int argumentCount, int calleeSlot) {
        VirtualMachine virtualMachine = frame.virtualMachine;
        int firstArgument = frame.sp - argumentCount;
        JSValue direct = null;
        if (receiver instanceof JSObject object) {
            direct = Interpreter.tryFieldMethod(frame, function, object, firstArgument);
            if (direct == null && function.getClassPrivateSymbolRemap() != null) {
                direct = ClassPropertyOpcodes.tryPrivateMethod(frame, function, object, calleeSlot);
            }
        }
        if (direct == null && argumentCount > 0
                && function.getBytecode().getLength() == Interpreter.BINARY_RETURN_BYTES) {
            direct = Interpreter.tryBinaryReturn(frame, function, receiver, firstArgument);
        }
        if (direct != null) {
            virtualMachine.valueStack.setStackTop(calleeSlot);
            return direct;
        }
        JSValue[] args = bytecodeArguments(virtualMachine, firstArgument, argumentCount);
        virtualMachine.valueStack.stackTop = calleeSlot;
        try {
            JSValue result = virtualMachine.execute(function,
                    function.getCallReceiver(virtualMachine.context, receiver), args, argumentCount,
                    function.getCallNewTarget());
            return callResult(virtualMachine, result);
        } catch (JSVirtualMachineException e) {
            // execute() reports every failure this way; binding the receiver of such a function cannot fail.
            virtualMachine.captureVMException(e);
            return JSUndefined.INSTANCE;
        } catch (StackOverflowError e) {
            virtualMachine.captureStackOverflow(frame, e);
            return JSUndefined.INSTANCE;
        }
    }

    /**
     * Call what a call that is spelled {@code eval(...)} resolved to, which may be an ordinary function.
     * <p>
     * Stack: function args -> result, or function receiver args -> result when {@code hasReceiver}
     */
    private static void callEval(StackFrame frame, int count, boolean hasReceiver) {
        VirtualMachine vm = frame.virtualMachine;
        int first = frame.sp - count;
        int slot = first - (hasReceiver ? 2 : 1);
        JSValue callee = (JSValue) frame.stack()[slot];
        JSValue receiver = hasReceiver ? (JSValue) frame.stack()[slot + 1] : JSUndefined.INSTANCE;
        JSValue[] args = JSValue.NO_ARGS;
        if (count != 0) {
            args = callee instanceof JSBytecodeFunction ? vm.borrowArgsBuffer(count) : new JSValue[count];
            copyArguments(frame.stack(), first, args, count);
        }
        vm.valueStack.stackTop = slot;
        JSValue result = callee instanceof JSNativeFunction function
                ? invokeNative(vm, function, receiver, args, true)
                : invoke(frame, callee, receiver, args, count);
        finishCall(frame, slot, result);
    }

    /** Only full-width calls with four or more arguments reach this path. */
    private static void callMany(StackFrame frame, int argCount) {
        VirtualMachine vm = frame.virtualMachine;
        JSStackValue[] stack = frame.stack();
        int first = frame.sp - argCount;
        int slot = first - 2;
        JSValue callee = (JSValue) stack[slot];
        JSValue receiver = (JSValue) stack[slot + 1];
        JSValue result;
        if (callee instanceof JSNativeFunction function) {
            CallingConvention convention = function.getCallingConvention();
            if (convention != CallingConvention.CALLBACK) {
                if (convention == CallingConvention.FORWARD) {
                    if (tryForwardCall(frame, function, receiver, (JSValue) stack[first], argCount - 1, slot)) {
                        return;
                    }
                } else {
                    result = function.tryCallDirect(vm.context, receiver, argCount, (JSValue) stack[first],
                            (JSValue) stack[first + 1]);
                    if (result != null) {
                        for (int i = slot + 1; i < frame.sp; i++) {
                            stack[i] = null;
                        }
                        finishCall(frame, slot, result);
                        return;
                    }
                }
            }
            JSValue[] args = new JSValue[argCount];
            copyArguments(stack, first, args, argCount);
            vm.valueStack.stackTop = slot;
            result = invokeNative(vm, function, receiver, args, false);
        } else {
            JSValue[] args = callee instanceof JSBytecodeFunction
                    ? vm.borrowArgsBuffer(argCount)
                    : new JSValue[argCount];
            copyArguments(stack, first, args, argCount);
            vm.valueStack.stackTop = slot;
            result = invoke(frame, callee, receiver, args, argCount);
        }
        finishCall(frame, slot, result);
    }

    /** [[Call]] of a proxy. A failure leaves the exception pending in the VM. */
    private static JSValue callProxy(VirtualMachine vm, JSProxy proxy, JSValue receiver, JSValue[] args) {
        try {
            return callResult(vm, proxy.apply(vm.context, receiver, args));
        } catch (JSException | JSVirtualMachineException | JSErrorException e) {
            vm.captureHandlerException(e);
            return JSUndefined.INSTANCE;
        }
    }

    private static JSValue callResult(VirtualMachine vm, JSValue result) {
        if (vm.context.hasPendingException()) {
            vm.pendingException = vm.context.getPendingException();
            return JSUndefined.INSTANCE;
        }
        return result;
    }

    /**
     * Stack: ... slot ... args -> .... [[Construct]] of a function of this realm, whose arguments are the top operands.
     * A failure leaves the exception pending in the VM.
     */
    private static JSValue construct(VirtualMachine vm, JSBytecodeFunction function, JSValue newTarget, int count,
            int slot) {
        CallStack stack = vm.valueStack;
        JSObject instance = InstancePlan.tryConstruct(vm, function, newTarget, stack.stack, stack.stackTop - count,
                count);
        if (instance != null) {
            stack.setStackTop(slot);
            return instance;
        }
        JSContext context = vm.context;
        // Script reads new.target from its frame. A native function it calls is not being constructed.
        JSValue constructing = context.getConstructorNewTarget();
        context.setConstructorNewTarget(null);
        try {
            JSObject receiver = null;
            if (!function.isDerivedConstructor()) {
                // Finding the prototype can run script, so the arguments stay on the stack until then.
                receiver = createReceiver(context, function, newTarget);
                if (receiver == null) {
                    stack.setStackTop(slot);
                    return callResult(vm, JSUndefined.INSTANCE);
                }
            }
            JSValue[] args = bytecodeArguments(vm, stack.stackTop - count, count);
            stack.stackTop = slot;
            JSValue result = vm.execute(function, receiver == null ? JSUndefined.INSTANCE : receiver, args, count,
                    newTarget);
            if (context.hasPendingException()) {
                return callResult(vm, result);
            }
            if (receiver != null) {
                return result instanceof JSObject ? result : receiver;
            }
            return callResult(vm, JSCall.completeDerivedConstruct(context, result, vm.lastConstructorThisArg));
        } catch (JSVirtualMachineException e) {
            vm.captureVMException(e);
            return JSUndefined.INSTANCE;
        } finally {
            context.setConstructorNewTarget(constructing);
        }
    }

    /** Stack: constructor args -> empty. The caller has popped the count and will bind the result to this. */
    static JSValue constructSuper(StackFrame frame, JSNumber argumentCount) {
        int count = (int) argumentCount.value();
        VirtualMachine vm = frame.virtualMachine;
        CallStack stack = vm.valueStack;
        int first = stack.stackTop - count;
        if (count != argumentCount.value() || count < 0 || first <= frame.frameStackBase) {
            throw new JSEngineInvariantException("Invalid super argument count");
        }
        JSValue constructor = (JSValue) stack.stack[first - 1];
        if (!JSTypeChecking.isConstructor(constructor)) {
            stack.setStackTop(first - 1);
            frame.raiseTypeError(notSuperConstructor(frame, constructor));
            return JSUndefined.INSTANCE;
        }
        if (constructor instanceof JSBytecodeFunction function && function.getRealmContext() == vm.context) {
            return construct(vm, function, frame.getNewTarget(), count, first - 1);
        }
        JSValue[] args = count == 0 ? JSValue.NO_ARGS : new JSValue[count];
        copyArguments(stack.stack, first, args, count);
        stack.setStackTop(first - 1);
        try {
            return callResult(vm,
                    JSReflectObject.constructWithNewTarget(vm.context, constructor, args, frame.getNewTarget()));
        } catch (JSVirtualMachineException exception) {
            vm.captureVMException(exception);
            return JSUndefined.INSTANCE;
        }
    }

    /**
     * DROP and PUT_LOC_CHECK run without an interrupt poll. The handler advances past the call itself. Leave an
     * uninitialized binding for the interpreter to report at the store instruction.
     */
    private static boolean consumeResult(StackFrame frame, JSValue result) {
        byte[] code = frame.instructions;
        int next = frame.pc + OpcodeCodes.SIZE_U16;
        if (next >= code.length || code[frame.pc] != OpcodeCodes.CALL_METHOD && code[frame.pc] != OpcodeCodes.CALL) {
            return false;
        }
        switch (code[next]) {
            case OpcodeCodes.DROP :
                frame.pc++;
                return true;
            case OpcodeCodes.PUT_LOC_CHECK :
                if (next <= code.length - OpcodeCodes.SIZE_U16) {
                    int index = ByteArrayAccess.read16(code, next + 1);
                    if (index < frame.locals.length && frame.locals[index] != VirtualMachine.UNINITIALIZED_MARKER) {
                        frame.locals[index] = result;
                        frame.pc += OpcodeCodes.SIZE_U16;
                        return true;
                    }
                }
        }
        return false;
    }

    /**
     * Whether V8 has the conversion of an object to a primitive value that is about to happen in C++: in a built-in
     * that is implemented there, for the key that {@code in} tests and for the one that an assignment converts. The
     * error for a {@code Symbol.toPrimitive} that is not callable has another text there.
     */
    public static boolean convertsNatively(VirtualMachine vm) {
        StackFrame frame = vm.currentFrame;
        if (frame == null || frame == vm.nativeCallFrame) {
            return false;
        }
        return switch (Opcode.fromInt(frame.instructions[frame.pc] & 0xFF)) {
            case APPLY, APPLY_EVAL, CALL, CALL_CONSTRUCTOR, CALL_METHOD, EVAL, IN, INIT_CTOR, PUT_ARRAY_EL, TAIL_CALL,
                    TAIL_CALL_METHOD ->
                true;
            default -> false;
        };
    }

    private static void copyArguments(JSStackValue[] stack, int start, JSValue[] args, int count) {
        for (int i = 0; i < count; i++) {
            args[i] = (JSValue) stack[start + i];
        }
    }

    private static JSObject createReceiver(JSContext context, JSBytecodeFunction function, JSValue newTarget) {
        JSObject prototype = newTarget instanceof JSBytecodeFunction target ? target.getInstancePrototype() : null;
        if (prototype == null) {
            prototype = context.getPrototypeFromConstructor((JSObject) newTarget,
                    context.getIntrinsicDefaultPrototypeName(function));
            if (context.hasPendingException()) {
                return null;
            }
        }
        return new JSObject(context, prototype);
    }

    /**
     * V8's TypeError for a call that fails because what it calls is not callable. V8 finds the instruction that the
     * script has got to and names what that is about, even when the call is made on the way, by a proxy whose trap is
     * not callable or by a getter: {@code o.f is not a function} for a call or {@code new}, {@code o is not iterable}
     * where the value was going to be iterated.
     *
     * @param vm
     *            the VM of the running script
     * @return the message; null when nothing is named there, because no script is running, because a native function
     *         makes the call, or because the instruction computes something else
     */
    public static String describeFailedCall(VirtualMachine vm) {
        StackFrame frame = vm.currentFrame;
        return frame == null || frame == vm.nativeCallFrame
                ? null
                : frame.bytecode.getMetadata().getCallSites().describeNotFunction(frame.pc);
    }

    /** The interpreter has already read the count to locate the callee. Keep a separate C2 profile per arity. */
    public static void dispatchByArity(Opcode op, StackFrame frame, int count) {
        switch (count) {
            case 0 -> handleCall0(op, frame);
            case 1 -> handleCall1(op, frame);
            case 2 -> handleCall2(op, frame);
            case 3 -> handleCall3(op, frame);
            default -> {
                callMany(frame, count);
                frame.pc += OpcodeCodes.SIZE_U16;
            }
        }
    }

    private static void finishCall(StackFrame frame, int slot, JSValue result) {
        // Calling script may replace the stack. A callback or proxy can signal failure through the context.
        VirtualMachine vm = frame.virtualMachine;
        result = callResult(vm, result);
        CallStack stack = vm.valueStack;
        if (vm.pendingException == null && consumeResult(frame, result)) {
            stack.stack[slot] = null;
            stack.stackTop = frame.sp = slot;
        } else {
            stack.stack[slot] = result;
            stack.stackTop = frame.sp = slot + 1;
        }
    }

    /**
     * Stack: ... outer receiver inner receiver number -> ... result. Keep intermediate values unboxed while the next
     * call takes just this result and its already evaluated callee accepts a number directly. A miss leaves the outer
     * call and its operands for normal dispatch.
     */
    private static void finishNumberExpression(StackFrame frame, JSStackValue[] stack, int slot, double result) {
        VirtualMachine vm = frame.virtualMachine;
        byte[] code = frame.instructions;
        // The handler advances past one call. Leave compact and tail calls at their own instruction.
        int consumed = 0;
        int base = frame.frameStackBase;
        int pc = frame.pc;
        if (code[pc] == OpcodeCodes.CALL || code[pc] == OpcodeCodes.CALL_METHOD) {
            int next = pc + OpcodeCodes.SIZE_U16;
            while (next < code.length) {
                if (code[next] != OpcodeCodes.CALL && code[next] != OpcodeCodes.CALL_METHOD) {
                    // Inline arithmetic uses the same unboxed operands as a numeric literal.
                    consumed = Interpreter.tryNumericChain(code, next, stack, slot, result, base);
                    frame.pc += consumed;
                    break;
                }
                if (next > code.length - OpcodeCodes.SIZE_U16 || ByteArrayAccess.read16(code, next + 1) != 1
                        || slot < base + 2 || !(stack[slot - 2] instanceof JSNativeFunction outer)
                        || !(stack[slot - 1] instanceof JSValue)) {
                    break;
                }
                if (!(outer.getDirectCallback(vm.context) instanceof JSNativeCallback.UnaryNumber operation)) {
                    break;
                }
                // Charge both the skipped handler dispatch and the native entry.
                frame.pc = next;
                vm.checkExecutionInterruptForExecute();
                vm.checkExecutionInterrupt();
                result = operation.applyAsDouble(result);
                stack[slot] = null;
                stack[slot - 1] = null;
                slot -= 2;
                next += OpcodeCodes.SIZE_U16;
            }
        }
        stack[slot] = consumed == 0 ? JSNumber.of(result) : null;
        vm.valueStack.stackTop = frame.sp = slot + 1 - consumed;
    }

    private static JSValue guestException(VirtualMachine vm, JSException exception) {
        vm.pendingException = exception.getErrorValue();
        vm.context.clearPendingException();
        return JSUndefined.INSTANCE;
    }

    static void handleApply(Opcode op, StackFrame frame) {
        int pc = frame.pc;
        int isConstructorCall = frame.operandU16();
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        JSValue argsArrayValue = (JSValue) stack[--sp];
        JSValue functionValue = (JSValue) stack[--sp];
        JSValue thisArgValue = (JSValue) stack[--sp];

        JSValue result;
        try {
            if (isConstructorCall != 0) {
                // A `new` with spread arguments names its callee; a super(...) call names the super constructor and
                // the class, as V8 does.
                if (!JSTypeChecking.isConstructor(functionValue)) {
                    frame.raiseTypeError(
                            frame.bytecode.getMetadata().getCallSites().getKind(pc) == CallSites.Kind.SUPER_CALL
                                    ? notSuperConstructor(frame, functionValue)
                                    : notConstructor(frame, functionValue));
                    frame.finishWithResult(op, sp, JSUndefined.INSTANCE);
                    return;
                }
                JSValue constructorNewTarget = thisArgValue;
                if (constructorNewTarget.isNullOrUndefined()) {
                    constructorNewTarget = functionValue;
                }
                result = JSReflectObject.construct(frame.virtualMachine.context, JSUndefined.INSTANCE,
                        new JSValue[]{functionValue, argsArrayValue, constructorNewTarget});
            } else {
                JSValue[] applyArgs = frame.virtualMachine.buildApplyArguments(argsArrayValue, true);
                if (applyArgs == null) {
                    frame.virtualMachine.pendingException = frame.virtualMachine.context.getPendingException();
                    frame.finishWithResult(op, sp, JSUndefined.INSTANCE);
                    return;
                }
                if (functionValue instanceof JSProxy proxyFunction && JSTypeChecking.isCallable(proxyFunction)) {
                    result = callProxy(frame.virtualMachine, proxyFunction, thisArgValue, applyArgs);
                } else if (functionValue instanceof JSFunction applyFunction) {
                    result = applyFunction.call(frame.virtualMachine.context, thisArgValue, applyArgs);
                } else {
                    frame.raiseTypeError(notFunction(frame, functionValue));
                    frame.finishWithResult(op, sp, JSUndefined.INSTANCE);
                    return;
                }
            }
        } catch (JSVirtualMachineException exception) {
            frame.virtualMachine.captureVMException(exception);
            frame.finishWithResult(op, sp, JSUndefined.INSTANCE);
            return;
        }

        frame.finishWithResult(op, sp, callResult(frame.virtualMachine, result));
    }

    static void handleApplyEval(Opcode op, StackFrame frame) {
        boolean hasReceiver = (frame.operandU16() & BytecodeOperands.EVAL_FLAG_RECEIVER) != 0;
        JSValue argsArrayValue = frame.pop();

        // Building the arguments can run getters, which can replace the backing array: push through the checked path.
        JSValue[] applyArgs = frame.virtualMachine.buildApplyArguments(argsArrayValue, true);
        if (applyArgs == null) {
            frame.virtualMachine.pendingException = frame.virtualMachine.context.getPendingException();
            frame.sp -= hasReceiver ? 2 : 1;
            frame.push(JSUndefined.INSTANCE);
        } else {
            for (JSValue applyArg : applyArgs) {
                frame.push(applyArg);
            }
            callEval(frame, applyArgs.length, hasReceiver);
        }
        frame.advance(op);
    }

    static void handleCall(Opcode op, StackFrame frame) {
        dispatchByArity(op, frame, frame.operandU16());
    }

    /**
     * Use NO_ARGS directly without testing the argument count. Do not merge this call site with other arities. That
     * adds branches and mixes their C2 profiles.
     */
    static void handleCall0(Opcode op, StackFrame frame) {
        VirtualMachine vm = frame.virtualMachine;
        JSStackValue[] stack = frame.stack();
        int slot = frame.sp - 2;
        JSValue callee = (JSValue) stack[slot];
        JSValue receiver = (JSValue) stack[slot + 1];
        JSValue result;
        if (callee instanceof JSNativeFunction function) {
            CallingConvention convention = function.getCallingConvention();
            if (convention != CallingConvention.CALLBACK) {
                if (convention == CallingConvention.FORWARD) {
                    if (tryForwardCall(frame, function, receiver, JSUndefined.INSTANCE, 0, slot)) {
                        frame.advance(op);
                        return;
                    }
                } else {
                    result = function.tryCallDirect(vm.context, receiver, 0, JSUndefined.INSTANCE,
                            JSUndefined.INSTANCE);
                    if (result != null) {
                        stack[slot + 1] = null;
                        finishCall(frame, slot, result);
                        frame.advance(op);
                        return;
                    }
                }
            }
            vm.valueStack.stackTop = slot;
            if (function.requiresNew()) {
                result = missingNew(vm, function);
            } else {
                StackFrame saved = vm.enterNative(function);
                try {
                    result = function.call(vm.context, receiver, JSValue.NO_ARGS);
                } catch (JSException | JSVirtualMachineException | JSErrorException e) {
                    vm.captureHandlerException(e);
                    result = JSUndefined.INSTANCE;
                } finally {
                    vm.nativeCallFrame = saved;
                }
            }
        } else {
            vm.valueStack.stackTop = slot;
            result = invoke(frame, callee, receiver, JSValue.NO_ARGS, 0);
        }
        finishCall(frame, slot, result);
        frame.advance(op);
    }

    /**
     * Load the single argument once for both numeric and ordinary calls. Do not merge this call site with other
     * arities. That adds branches and mixes their C2 profiles.
     */
    static void handleCall1(Opcode op, StackFrame frame) {
        VirtualMachine vm = frame.virtualMachine;
        JSStackValue[] stack = frame.stack();
        int slot = frame.sp - 3;
        JSValue callee = (JSValue) stack[slot];
        JSValue receiver = (JSValue) stack[slot + 1];
        JSValue arg0 = (JSValue) stack[slot + 2];
        JSValue result;
        if (callee instanceof JSNativeFunction function) {
            CallingConvention convention = function.getCallingConvention();
            if (convention != CallingConvention.CALLBACK) {
                if (convention == CallingConvention.UNARY_NUMBER) {
                    if (tryNumberCall(frame, function, arg0, slot)) {
                        frame.advance(op);
                        return;
                    }
                } else if (convention == CallingConvention.FORWARD) {
                    if (tryForwardCall(frame, function, receiver, arg0, 0, slot)) {
                        frame.advance(op);
                        return;
                    }
                } else {
                    result = function.tryCallUnary(vm.context, receiver, arg0);
                    if (result != null) {
                        stack[slot + 1] = null;
                        stack[slot + 2] = null;
                        finishCall(frame, slot, result);
                        frame.advance(op);
                        return;
                    }
                }
            }
            vm.valueStack.stackTop = slot;
            if (function.requiresNew()) {
                result = missingNew(vm, function);
            } else {
                StackFrame saved = vm.enterNative(function);
                try {
                    result = function.call(vm.context, receiver, new JSValue[]{arg0});
                } catch (JSException | JSVirtualMachineException | JSErrorException e) {
                    vm.captureHandlerException(e);
                    result = JSUndefined.INSTANCE;
                } finally {
                    vm.nativeCallFrame = saved;
                }
            }
        } else {
            JSValue[] args = callee instanceof JSBytecodeFunction ? vm.borrowArgsBuffer(1) : new JSValue[1];
            args[0] = arg0;
            vm.valueStack.stackTop = slot;
            result = invoke(frame, callee, receiver, args, 1);
        }
        finishCall(frame, slot, result);
        frame.advance(op);
    }

    /**
     * Load the two arguments at fixed offsets and build an exact-size array. Do not merge this call site with other
     * arities. That adds branches and mixes their C2 profiles.
     */
    static void handleCall2(Opcode op, StackFrame frame) {
        VirtualMachine vm = frame.virtualMachine;
        JSStackValue[] stack = frame.stack();
        int slot = frame.sp - 4;
        JSValue callee = (JSValue) stack[slot];
        JSValue receiver = (JSValue) stack[slot + 1];
        JSValue arg0 = (JSValue) stack[slot + 2];
        JSValue arg1 = (JSValue) stack[slot + 3];
        JSValue result;
        if (callee instanceof JSNativeFunction function) {
            CallingConvention convention = function.getCallingConvention();
            if (convention != CallingConvention.CALLBACK) {
                if (convention == CallingConvention.FORWARD) {
                    if (tryForwardCall(frame, function, receiver, arg0, 1, slot)) {
                        frame.advance(op);
                        return;
                    }
                } else {
                    result = function.tryCallDirect(vm.context, receiver, 2, arg0, arg1);
                    if (result != null) {
                        stack[slot + 1] = null;
                        stack[slot + 2] = null;
                        stack[slot + 3] = null;
                        finishCall(frame, slot, result);
                        frame.advance(op);
                        return;
                    }
                }
            }
            vm.valueStack.stackTop = slot;
            if (function.requiresNew()) {
                result = missingNew(vm, function);
            } else {
                StackFrame saved = vm.enterNative(function);
                try {
                    result = function.call(vm.context, receiver, new JSValue[]{arg0, arg1});
                } catch (JSException | JSVirtualMachineException | JSErrorException e) {
                    vm.captureHandlerException(e);
                    result = JSUndefined.INSTANCE;
                } finally {
                    vm.nativeCallFrame = saved;
                }
            }
        } else {
            JSValue[] args = callee instanceof JSBytecodeFunction ? vm.borrowArgsBuffer(2) : new JSValue[2];
            args[0] = arg0;
            args[1] = arg1;
            vm.valueStack.stackTop = slot;
            result = invoke(frame, callee, receiver, args, 2);
        }
        finishCall(frame, slot, result);
        frame.advance(op);
    }

    /**
     * Keep the three argument loads and array stores straight-line. Do not merge this call site with other arities.
     * That adds branches and mixes their C2 profiles.
     */
    static void handleCall3(Opcode op, StackFrame frame) {
        VirtualMachine vm = frame.virtualMachine;
        JSStackValue[] stack = frame.stack();
        int slot = frame.sp - 5;
        JSValue callee = (JSValue) stack[slot];
        JSValue receiver = (JSValue) stack[slot + 1];
        JSValue arg0 = (JSValue) stack[slot + 2];
        JSValue arg1 = (JSValue) stack[slot + 3];
        JSValue arg2 = (JSValue) stack[slot + 4];
        JSValue result;
        if (callee instanceof JSNativeFunction function) {
            CallingConvention convention = function.getCallingConvention();
            if (convention != CallingConvention.CALLBACK) {
                if (convention == CallingConvention.FORWARD) {
                    if (tryForwardCall(frame, function, receiver, arg0, 2, slot)) {
                        frame.advance(op);
                        return;
                    }
                } else {
                    result = function.tryCallDirect(vm.context, receiver, 3, arg0, arg1);
                    if (result != null) {
                        stack[slot + 1] = null;
                        stack[slot + 2] = null;
                        stack[slot + 3] = null;
                        stack[slot + 4] = null;
                        finishCall(frame, slot, result);
                        frame.advance(op);
                        return;
                    }
                }
            }
            vm.valueStack.stackTop = slot;
            if (function.requiresNew()) {
                result = missingNew(vm, function);
            } else {
                StackFrame saved = vm.enterNative(function);
                try {
                    result = function.call(vm.context, receiver, new JSValue[]{arg0, arg1, arg2});
                } catch (JSException | JSVirtualMachineException | JSErrorException e) {
                    vm.captureHandlerException(e);
                    result = JSUndefined.INSTANCE;
                } finally {
                    vm.nativeCallFrame = saved;
                }
            }
        } else {
            JSValue[] args = callee instanceof JSBytecodeFunction ? vm.borrowArgsBuffer(3) : new JSValue[3];
            args[0] = arg0;
            args[1] = arg1;
            args[2] = arg2;
            vm.valueStack.stackTop = slot;
            result = invoke(frame, callee, receiver, args, 3);
        }
        finishCall(frame, slot, result);
        frame.advance(op);
    }

    static void handleCallConstructor(Opcode op, StackFrame frame) {
        int argumentCount = frame.operandU16();
        VirtualMachine virtualMachine = frame.virtualMachine;
        JSContext context = virtualMachine.context;
        JSStackValue[] stack = virtualMachine.valueStack.stack;
        int sp = frame.sp - argumentCount - 1;
        JSValue constructor = (JSValue) stack[sp];
        if (constructor instanceof JSBytecodeFunction function && function.isConstructor()
                && function.getRealmContext() == context) {
            frame.finishWithResult(op, sp, construct(virtualMachine, function, function, argumentCount, sp));
            return;
        }
        if (constructor instanceof JSNativeFunction function && argumentCount <= 2) {
            JSValue instance = function.tryConstruct(context, argumentCount,
                    argumentCount > 0 ? (JSValue) stack[sp + 1] : JSUndefined.INSTANCE,
                    argumentCount > 1 ? (JSValue) stack[sp + 2] : JSUndefined.INSTANCE);
            if (instance != null) {
                virtualMachine.valueStack.setStackTop(sp);
                frame.finishWithResult(op, sp, instance);
                return;
            }
        }

        // Pop arguments (constructors pass args to native/bytecode functions that rely on args.length)
        JSValue[] args = argumentCount == 0 ? JSValue.NO_ARGS : new JSValue[argumentCount];
        copyArguments(stack, sp + 1, args, argumentCount);
        virtualMachine.valueStack.stackTop = sp;

        // The constructor runs JavaScript, which can replace the backing array, so the result is published to the
        // current one.
        JSValue constructed = JSUndefined.INSTANCE;
        if (JSTypeChecking.isConstructor(constructor)) {
            try {
                constructed = callResult(virtualMachine, JSReflectObject.constructSimple(context, constructor, args));
            } catch (JSException | JSVirtualMachineException | JSErrorException e) {
                virtualMachine.captureHandlerException(e);
            }
        } else {
            frame.raiseTypeError(notConstructor(frame, constructor));
        }
        frame.finishWithResult(op, sp, constructed);
    }

    static void handleCallMethod(Opcode op, StackFrame frame) {
        dispatchByArity(op, frame, frame.operandU16());
    }

    static void handleEval(Opcode op, StackFrame frame) {
        int pc = frame.pc;
        int argumentCount = frame.operandU16();
        int flags = frame.bytecode.readU16(pc + 3);
        boolean hasReceiver = (flags & BytecodeOperands.EVAL_FLAG_RECEIVER) != 0;
        if ((flags & BytecodeOperands.EVAL_FLAG_TAIL_CALL) != 0) {
            tailCall(op, frame, argumentCount, true, hasReceiver);
            return;
        }
        callEval(frame, argumentCount, hasReceiver);
        frame.pc = pc + op.getSize();
    }

    static void handleTailCall(Opcode op, StackFrame frame) {
        tailCall(op, frame, frame.operandU16(), false, true);
    }

    static void handleTailCallMethod(Opcode op, StackFrame frame) {
        tailCall(op, frame, frame.operandU16(), false, true);
    }

    private static JSValue invoke(StackFrame frame, JSValue callee, JSValue receiver, JSValue[] args, int argCount) {
        VirtualMachine vm = frame.virtualMachine;
        if (callee instanceof JSProxy proxy && JSTypeChecking.isCallable(proxy)) {
            return callProxy(vm, proxy, receiver, args);
        }
        if (callee instanceof JSFunction function) {
            return invokeFunction(vm, function, receiver, args, argCount);
        }
        frame.raiseTypeError(notFunction(frame, callee));
        return JSUndefined.INSTANCE;
    }

    private static JSValue invokeFunction(VirtualMachine virtualMachine, JSFunction function, JSValue receiver,
            JSValue[] args, int argCount) {
        JSContext context = virtualMachine.context;
        // A class's static initializer runs once, with the class as its receiver and its home object.
        if (function instanceof JSBytecodeFunction bytecodeFunction && receiver instanceof JSObject receiverObject
                && bytecodeFunction.getTemplate().isStaticInitializer()) {
            bytecodeFunction.setHomeObject(receiverObject);
        }

        if (function instanceof JSBytecodeFunction bytecodeFunc && bytecodeFunc.isClassConstructor()) {
            JSContext errorContext = function.getRealmContext() != null ? function.getRealmContext() : context;
            virtualMachine.pendingException = errorContext.throwTypeError(bytecodeFunc.describeMissingNew());
            errorContext.clearPendingException();
            return JSUndefined.INSTANCE;
        }

        if (function instanceof JSBytecodeFunction bytecodeFunc) {
            try {
                // Call through the function's call method to handle async wrapping.
                // Pass argCount so the borrowed buffer (which may be oversized) is
                // handled correctly by StackFrame and generator/async paths.
                return bytecodeFunc.call(context, receiver, args, argCount);
            } catch (JSException e) {
                return guestException(virtualMachine, e);
            } catch (JSVirtualMachineException e) {
                virtualMachine.captureVMException(e);
                return JSUndefined.INSTANCE;
            }
        } else if (function instanceof JSBoundFunction boundFunc) {
            // Call bound function - the receiver is ignored for bound functions
            try {
                return boundFunc.call(context, receiver, args);
            } catch (JSVirtualMachineException e) {
                virtualMachine.captureVMException(e);
                return JSUndefined.INSTANCE;
            }
        } else {
            return JSUndefined.INSTANCE;
        }
    }

    private static JSValue invokeNative(VirtualMachine virtualMachine, JSNativeFunction nativeFunc, JSValue receiver,
            JSValue[] args, boolean directEvalSyntax) {
        JSContext context = virtualMachine.context;
        if (nativeFunc.requiresNew()) {
            return missingNew(virtualMachine, nativeFunc);
        }
        // Direct eval is a call spelled eval(...) whose callee is this realm's %eval% itself.
        boolean directEval = directEvalSyntax && nativeFunc == context.getIntrinsicGlobal(JSKeyword.EVAL);
        StackFrame saved = directEval ? virtualMachine.nativeCallFrame : virtualMachine.enterNative(nativeFunc);
        try {
            return directEval
                    ? JSGlobalObject.GlobalFunction.eval(context, context, args, true)
                    : nativeFunc.call(context, receiver, args);
        } catch (JSException | JSVirtualMachineException | JSErrorException e) {
            virtualMachine.captureHandlerException(e);
            return JSUndefined.INSTANCE;
        } finally {
            virtualMachine.nativeCallFrame = saved;
        }
    }

    private static JSValue missingNew(VirtualMachine vm, JSNativeFunction function) {
        vm.pendingException = function.throwMissingNew(vm.context);
        vm.context.clearPendingException();
        return JSUndefined.INSTANCE;
    }

    /** V8's TypeError for {@code new} with what is not a constructor. */
    private static String notConstructor(StackFrame frame, JSValue callee) {
        CallSites sites = frame.bytecode.getMetadata().getCallSites();
        CallSites.Kind kind = sites.getKind(frame.pc);
        return (kind == null || kind == CallSites.Kind.ARRAY_CALL
                ? JSCall.describeValue(callee)
                : sites.getName(frame.pc)) + " is not a constructor";
    }

    /** V8's TypeError for a call of what is not a function. */
    private static String notFunction(StackFrame frame, JSValue callee) {
        CallSites sites = frame.bytecode.getMetadata().getCallSites();
        if (sites.getKind(frame.pc) == CallSites.Kind.ARRAY_CALL) {
            return JSCall.describeNotApplicable(callee);
        }
        String message = sites.describeNotFunction(frame.pc);
        return message != null ? message : JSCall.describeNonCallable(callee) + " is not a function";
    }

    /**
     * V8's TypeError for a {@code super(...)} call whose super constructor is not a constructor:
     * {@code Super constructor null of A is not a constructor}. V8 names a function without a name {@code null}, such
     * as %Function.prototype%, the super constructor of a class that extends null.
     */
    static String notSuperConstructor(StackFrame frame, JSValue superConstructor) {
        String superName = superConstructor instanceof JSFunction function
                ? function.getName()
                : JSCall.describeValue(superConstructor);
        JSFunction activeFunction = frame.getFunction();
        String className = activeFunction != null && !activeFunction.getName().isEmpty()
                ? activeFunction.getName()
                : "anonymous class";
        return "Super constructor " + (superName == null || superName.isEmpty() ? "null" : superName) + " of "
                + className + " is not a constructor";
    }

    private static void tailCall(Opcode op, StackFrame frame, int count, boolean directEval, boolean hasReceiver) {
        VirtualMachine vm = frame.virtualMachine;
        JSStackValue[] stack = vm.valueStack.stack;
        int firstArgument = frame.sp - count;
        int calleeSlot = firstArgument - (hasReceiver ? 2 : 1);
        // The result of a derived constructor also depends on its this, so its frame has to stay.
        if (stack[calleeSlot] instanceof JSBytecodeFunction function && !function.isClassConstructor()
                && !function.isAsync() && !function.isGenerator()
                && !(frame.getFunction() instanceof JSBytecodeFunction caller && caller.isDerivedConstructor())) {
            JSValue[] args = vm.borrowArgsBuffer(count);
            copyArguments(stack, firstArgument, args, count);
            vm.valueStack.stackTop = calleeSlot;
            JSContext home = function.getHomeContext();
            JSValue receiver = function.getCallReceiver(home != null ? home : vm.context,
                    hasReceiver ? (JSValue) stack[calleeSlot + 1] : JSUndefined.INSTANCE);
            vm.tailCallPending = new VirtualMachine.TailCallRequest(function, receiver, args, count);
        } else {
            if (directEval) {
                callEval(frame, count, hasReceiver);
            } else {
                // A tail call is the last instruction of this frame. Keep its position for the caller.
                int pc = frame.pc;
                dispatchByArity(op, frame, count);
                frame.pc = pc;
            }
            // Let the interpreter unwind before a native caller can use a failed callback's return value.
            if (vm.pendingException != null) {
                frame.advance(op);
                return;
            }
            frame.returnValue = frame.pop();
        }
        vm.lastConstructorThisArg = frame.thisArg;
        vm.finalizeExecuteReturn(frame);
        frame.opcodeRequestedReturn = true;
    }

    /** Forward the original Function.prototype.call to a target in this realm. */
    private static boolean tryForwardCall(StackFrame frame, JSNativeFunction function, JSValue receiver,
            JSValue thisArg, int targetCount, int calleeSlot) {
        VirtualMachine vm = frame.virtualMachine;
        if (!(receiver instanceof JSBytecodeFunction target) || !vm.context.isFunctionCallIntrinsic(function)
                || !target.isDirectlyCallable(vm.context)) {
            return false;
        }
        // Match the native entry check even when the interpreter's next poll is not due.
        vm.checkExecutionInterrupt();
        JSValue result = callBytecode(frame, target, thisArg, targetCount, calleeSlot);
        finishCall(frame, calleeSlot, result);
        return true;
    }

    /** Apply a unary operation without boxing a result that feeds a longer numeric expression. */
    private static boolean tryNumberCall(StackFrame frame, JSNativeFunction function, JSValue argument, int slot) {
        if (!(argument instanceof JSNumber number)) {
            return false;
        }
        VirtualMachine vm = frame.virtualMachine;
        if (!(function.getDirectCallback(vm.context) instanceof JSNativeCallback.UnaryNumber operation)) {
            return false;
        }
        JSStackValue[] stack = frame.stack();
        vm.checkExecutionInterrupt();
        double result = operation.applyAsDouble(number.value());
        stack[slot + 1] = null;
        stack[slot + 2] = null;
        // A unary result on an otherwise empty stack can go straight to a local or be dropped.
        if (slot == frame.frameStackBase) {
            finishCall(frame, slot, JSNumber.of(result));
        } else {
            finishNumberExpression(frame, stack, slot, result);
        }
        return true;
    }
}
