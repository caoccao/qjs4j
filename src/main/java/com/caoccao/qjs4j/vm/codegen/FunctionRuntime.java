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
package com.caoccao.qjs4j.vm.codegen;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.iterator.JSForInEnumerator;
import com.caoccao.qjs4j.core.iterator.JSIteratorHelper;
import com.caoccao.qjs4j.core.property.GlobalVariableCache;
import com.caoccao.qjs4j.core.property.JSPropertyCache;
import com.caoccao.qjs4j.core.value.JSInternalValue;
import com.caoccao.qjs4j.core.value.JSStackValue;
import com.caoccao.qjs4j.exceptions.JSVirtualMachineException;
import com.caoccao.qjs4j.vm.CallFrame;
import com.caoccao.qjs4j.vm.CompiledFrame;
import com.caoccao.qjs4j.vm.Interpreter;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VarRef;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.function.InstancePlan;
import com.caoccao.qjs4j.vm.loop.GeneralValueLoop;
import com.caoccao.qjs4j.vm.loop.PrivateField;
import com.caoccao.qjs4j.vm.loop.ValueLoop;
import com.caoccao.qjs4j.vm.opcode.CallOpcodes;
import com.caoccao.qjs4j.vm.opcode.ClassPropertyOpcodes;
import com.caoccao.qjs4j.vm.opcode.IteratorOpcodes;
import com.caoccao.qjs4j.vm.opcode.NumericOpcodes;
import com.caoccao.qjs4j.vm.opcode.Opcode;
import com.caoccao.qjs4j.vm.opcode.OpcodeCodes;
import com.caoccao.qjs4j.vm.opcode.OpcodeHandler;
import com.caoccao.qjs4j.vm.opcode.PropertyOpcodes;

import java.util.Arrays;

/**
 * What the code that {@link FunctionCompiler} generates calls. HotSpot compiles the short methods as a part of that
 * code. Each of them either does what an instruction does, or tells that it takes one of the others, before it has
 * changed anything.
 * <p>
 * A value comes as a reference and a number, and goes back as {@link CompiledFunction} describes.
 */
final class FunctionRuntime {
    private FunctionRuntime() {
    }

    /**
     * Whether a variable has something that the code of a loop can start with.
     *
     * @param expected
     *            a value like the one that the code expects, or null if any will do
     * @param same
     *            whether it has to be this one
     */
    static boolean accepts(JSValue value, JSValue expected, boolean same, FunctionProfile profile, int header,
            int input) {
        if (value != VirtualMachine.UNINITIALIZED_MARKER || same) {
            if (same) {
                if (value == expected || value instanceof JSNumber && value.equals(expected)
                        || value instanceof JSString && value.equals(expected)) {
                    return true;
                }
            } else if (expected instanceof JSNumber example) {
                if (value instanceof JSNumber number && (example.value() != 0 || ValueLoop.isInt32(number.value()))) {
                    return true;
                }
            } else if (expected == null || value instanceof JSBoolean) {
                return true;
            }
        }
        profile.generalizeInput(header, input);
        return false;
    }

    /** Read or store a private field that is no data field of the object, or fail. */
    static JSValue accessPrivateField(VirtualMachine virtualMachine, CallFrame frame, JSValue receiver, JSValue name,
            JSValue value, boolean stores) {
        virtualMachine.enterFrame(frame);
        try {
            return result(virtualMachine,
                    ClassPropertyOpcodes.accessPrivateField(virtualMachine, receiver, name, value, stores));
        } catch (RuntimeException e) {
            return thrown(virtualMachine, e);
        }
    }

    /** Add two values if they are numbers, or primitives of which one is a string. */
    static JSValue add(VirtualMachine virtualMachine, JSValue left, double leftNumber, JSValue right,
            double rightNumber) {
        if (left instanceof JSString text) {
            JSString result = right == null ? JSString.tryConcat(text, rightNumber) : JSString.tryConcat(text, right);
            return result != null ? result : CompiledFunction.MISSING;
        }
        if (right instanceof JSString text) {
            JSString result = left == null ? JSString.tryConcat(leftNumber, text) : JSString.tryConcat(left, text);
            return result != null ? result : CompiledFunction.MISSING;
        }
        double x = numberOf(left, leftNumber);
        double y = numberOf(right, rightNumber);
        if (JSArray.isDenseNumber(x) && JSArray.isDenseNumber(y)) {
            virtualMachine.number = x + y;
            return null;
        }
        JSValue sum = calculateBigInts(left, leftNumber, right, rightNumber, OpcodeCodes.ADD);
        return sum != null ? sum : CompiledFunction.MISSING;
    }

    /** Give the interpreter a variable that closures can share. */
    static StackFrame adoptVariable(StackFrame frame, int local, VarRef variable) {
        frame.adoptVariable(local, variable);
        return frame;
    }

    /** What a function sees as {@code this}. */
    static JSValue bindReceiver(VirtualMachine virtualMachine, JSValue callee, JSValue receiver) {
        return ((JSBytecodeFunction) callee).getCallReceiver(virtualMachine.context, receiver);
    }

    static JSValue box(JSValue value, double number) {
        return value != null ? value : JSNumber.of(number);
    }

    /** Compute with two BigInts if both of them are small, as most are. Return null for anything else. */
    static JSValue calculateBigInts(JSValue left, double leftNumber, JSValue right, double rightNumber, int opcode) {
        if (left instanceof JSBigInt first && right instanceof JSBigInt second) {
            long x = first.int32ValueOr(Long.MIN_VALUE);
            long y = second.int32ValueOr(Long.MIN_VALUE);
            if (x != Long.MIN_VALUE && y != Long.MIN_VALUE) {
                long result = NumericOpcodes.compactBigInt(opcode, (int) x, (int) y);
                return result != Long.MIN_VALUE ? new JSBigInt(result) : null;
            }
        }
        return null;
    }

    /**
     * Call a built-in function that takes its arguments as they are.
     *
     * @return null if it does not take these
     */
    static JSValue callDirect(VirtualMachine virtualMachine, CallFrame frame, JSNativeCallback.Direct callback,
            JSValue receiver, int count, JSValue first, JSValue second) {
        virtualMachine.enterFrame(frame);
        virtualMachine.checkExecutionInterrupt();
        try {
            JSValue result = callback.tryCall(virtualMachine.context, receiver, count, first, second);
            return result == null ? null : result(virtualMachine, result);
        } catch (RuntimeException e) {
            return thrown(virtualMachine, e);
        }
    }

    /** Call a built-in function that the code knows. */
    static JSValue callNative(VirtualMachine virtualMachine, CallFrame frame, JSNativeCallback callback, JSValue callee,
            JSValue receiver, JSValue[] arguments) {
        JSContext context = virtualMachine.context;
        if (context.getConstructorNewTarget() != null) {
            return invoke(virtualMachine, frame, callee, receiver, arguments, arguments.length);
        }
        virtualMachine.enterFrame(frame);
        virtualMachine.checkExecutionInterrupt();
        CallFrame saved = virtualMachine.enterNative((JSNativeFunction) callee);
        try {
            return result(virtualMachine, callback.call(context, receiver, arguments));
        } catch (RuntimeException e) {
            return thrown(virtualMachine, e);
        } catch (StackOverflowError e) {
            return result(virtualMachine, context.throwStackOverflow(e, false));
        } finally {
            virtualMachine.nativeCallFrame = saved;
        }
    }

    /** Whether a call reaches a built-in function that the code knows. */
    static boolean calls(VirtualMachine virtualMachine, JSValue callee, JSNativeCallback callback) {
        return callee instanceof JSNativeFunction function && function.canCallDirect(virtualMachine.context, callback);
    }

    /** Take the operands of the interpreter away, which generated code keeps in its variables. */
    static void clearOperands(StackFrame frame) {
        frame.virtualMachine.valueStack.setStackTop(frame.frameStackBase);
        frame.sp = frame.frameStackBase;
    }

    /** Close an iterator that an exception leaves behind. The exception stays pending, whatever that does. */
    static void closeAfterThrow(VirtualMachine virtualMachine, CallFrame frame, JSStackValue iterator, int index,
            JSStackValue next) {
        if (next == IteratorOpcodes.ITERATOR_DONE || next == null && virtualMachine.context.isArrayIterationIntact()) {
            return;
        }
        JSValue exception = virtualMachine.pendingException;
        virtualMachine.pendingException = null;
        virtualMachine.context.clearPendingException();
        virtualMachine.enterFrame(frame);
        int stackTop = virtualMachine.valueStack.stackTop;
        try {
            JSIteratorHelper.closeAfterThrow(virtualMachine.context,
                    (JSObject) toIterator(virtualMachine, iterator, index, next));
        } catch (StackOverflowError e) {
            // What goes wrong as an iterator closes gives way to the exception that has ended the loop.
            virtualMachine.valueStack.setStackTop(stackTop);
        }
        virtualMachine.pendingException = exception;
        virtualMachine.context.clearPendingException();
    }

    /** The arguments of a call in an array of their own. */
    static JSValue[] collect(int total, JSValue value0, double number0, JSValue value1, double number1, JSValue value2,
            double number2, JSValue value3, double number3) {
        int count = total ^ total >> 31;
        if (count == 0) {
            return JSValue.NO_ARGS;
        }
        JSValue[] arguments = new JSValue[count];
        fill(arguments, count, value0, number0, value1, number1, value2, number2, value3, number3);
        return arguments;
    }

    /** Whether two numbers are related as an operator asks. */
    static boolean compare(double left, double right, int opcode) {
        return Interpreter.compare(opcode, left, right);
    }

    /**
     * Create the instance of a class with a constructor of this realm.
     *
     * @return null if the instruction has to do it
     */
    static JSValue construct(VirtualMachine virtualMachine, CallFrame frame, JSValue callee, JSValue[] arguments) {
        JSContext context = virtualMachine.context;
        if (!(callee instanceof JSBytecodeFunction function) || !function.isConstructor()
                || function.getRealmContext() != context || context.getConstructorNewTarget() != null) {
            return null;
        }
        virtualMachine.enterFrame(frame);
        JSObject instance = InstancePlan.tryConstruct(virtualMachine, function, function, arguments, 0,
                arguments.length);
        if (instance != null) {
            return instance;
        }
        CompiledFunction code = function.getTemplate().compiled;
        if (code == null || !code.canConstruct() || !code.accepts(function, arguments.length)
                || function.isDerivedConstructor() || virtualMachine.codeRealm != context
                || !function.canRunCompiled(context)) {
            return null;
        }
        JSObject receiver = CallOpcodes.createReceiver(context, function, function);
        if (receiver == null) {
            return result(virtualMachine, JSUndefined.INSTANCE);
        }
        JSValue result = code.apply(virtualMachine, frame, function, receiver, arguments, ~arguments.length);
        return result == CompiledFunction.THROWN || result instanceof JSObject ? result : receiver;
    }

    static JSValue[] copyArguments(JSValue[] arguments) {
        return arguments.clone();
    }

    /** The jumps back that an activation makes before its first poll. */
    static int countFirstJumps(FunctionProfile profile) {
        return profile.countFirstJumps();
    }

    /** Create the arguments object of a function whose parameters can be variables that it shares, or null. */
    static JSValue createArguments(VirtualMachine virtualMachine, JSValue callee, JSValue[] arguments,
            VarRef[] parameters) {
        JSContext context = virtualMachine.context;
        JSArguments object;
        if (parameters != null) {
            VarRef[] variables = parameters.length == 0 || arguments.length == 0
                    ? null
                    : Arrays.copyOf(parameters, arguments.length);
            object = new JSArguments(context, arguments, false, (JSFunction) callee, variables);
        } else {
            object = new JSArguments(context, arguments, true, null);
        }
        object.setPrototype(context.getObjectPrototype());
        return object;
    }

    static JSValue createArray(VirtualMachine virtualMachine, JSValue[] elements) {
        return virtualMachine.context.createJSArray(elements, 0, elements.length);
    }

    static JSValue createClosure(VirtualMachine virtualMachine, JSValue creator, JSValue receiver, int count,
            JSBytecodeFunction code, VarRef[] variables) {
        JSBytecodeFunction function = (JSBytecodeFunction) creator;
        return OpcodeHandler.createClosure(virtualMachine.context, function, receiver,
                count < 0 ? function : function.getCallNewTarget(), code, variables);
    }

    static JSValue createObject(VirtualMachine virtualMachine) {
        return virtualMachine.context.createJSObject();
    }

    /** The array for rest parameters. */
    static JSValue createRest(VirtualMachine virtualMachine, JSValue[] arguments, int first) {
        return first >= arguments.length
                ? virtualMachine.context.createJSArray()
                : virtualMachine.context.createJSArray(arguments, first, arguments.length - first);
    }

    static VarRef createVariable(JSValue value) {
        return new VarRef(value);
    }

    /** Define a property of a new object that the cache of its name knows. */
    static boolean defineCached(VirtualMachine virtualMachine, JSPropertyCache cache, JSValue receiver, JSValue value) {
        return receiver instanceof JSObject object && cache.define(virtualMachine.context, object, value);
    }

    /**
     * Start an activation.
     *
     * @param charge
     *            what it costs until the first jump back, in units of the interrupt counter
     * @return whether there is room for it
     */
    static boolean enter(VirtualMachine virtualMachine, CallFrame caller, int charge) {
        if (caller != null && caller.getFrameDepth() >= virtualMachine.context.getMaxCallDepth()) {
            virtualMachine.enterFrame(caller);
            virtualMachine.pendingException = virtualMachine.context.throwStackOverflow();
            virtualMachine.context.clearPendingException();
            return false;
        }
        virtualMachine.chargeExecutionInterrupt(charge);
        return true;
    }

    /**
     * Start an activation whose variables other code can see.
     *
     * @return the frame with the variables, which generated code uses in place of its own
     */
    static StackFrame enterFrame(VirtualMachine virtualMachine, CallFrame caller, JSValue callee, JSValue receiver,
            JSValue[] arguments, int count) {
        JSBytecodeFunction function = (JSBytecodeFunction) callee;
        StackFrame frame = virtualMachine.createFrame(function, receiver, arguments, arguments.length, caller,
                count < 0 ? function : function.getCallNewTarget());
        frame.inGeneratedCode = true;
        virtualMachine.enterFrame(frame);
        return frame;
    }

    /** The same for arguments that all are numbers. */
    static JSValue evaluate(VirtualMachine virtualMachine, JSNativeCallback.Pure callback, JSValue receiver, int count,
            double first, double second) {
        virtualMachine.checkExecutionInterrupt();
        return callback.evaluate(virtualMachine.context, receiver, count, first, second);
    }

    /** Call a built-in function without effects. Return null if it does not take the arguments. */
    static JSValue evaluate(VirtualMachine virtualMachine, JSNativeCallback.Pure callback, JSValue receiver, int count,
            JSValue first, JSValue second) {
        virtualMachine.checkExecutionInterrupt();
        try {
            return callback.evaluate(virtualMachine.context, receiver, count, first, second);
        } catch (RuntimeException e) {
            // An ordinary call reports the error.
            return null;
        }
    }

    /**
     * Run the instruction that a frame has got to in the ordinary way. Its operands are all that the operand stack of
     * the frame has.
     *
     * @return false if it has thrown
     */
    static boolean execute(StackFrame frame) {
        VirtualMachine virtualMachine = frame.virtualMachine;
        int pc = frame.pc;
        int operands = frame.sp;
        Opcode opcode = Opcode.decode(frame.instructions[pc]);
        virtualMachine.enterFrame(frame);
        virtualMachine.chargeExecutionInterrupt(1);
        frame.opcodeRequestedReturn = false;
        try {
            opcode.getHandler().call(opcode, frame);
        } catch (RuntimeException | StackOverflowError e) {
            virtualMachine.interpreter.captureHandlerException(frame, e);
        }
        if (virtualMachine.pendingException != null) {
            virtualMachine.valueStack.setStackTop(frame.frameStackBase);
            frame.sp = frame.frameStackBase;
            return false;
        }
        assert frame.pc == pc + opcode.getSize() : opcode;
        if (frame.sp < operands) {
            Arrays.fill(virtualMachine.valueStack.stack, frame.sp, operands, null);
        }
        virtualMachine.valueStack.stackTop = frame.sp;
        return true;
    }

    private static void fill(JSValue[] arguments, int count, JSValue value0, double number0, JSValue value1,
            double number1, JSValue value2, double number2, JSValue value3, double number3) {
        if (count > 0) {
            arguments[0] = box(value0, number0);
        }
        if (count > 1) {
            arguments[1] = box(value1, number1);
        }
        if (count > 2) {
            arguments[2] = box(value2, number2);
        }
        if (count > 3) {
            arguments[3] = box(value3, number3);
        }
    }

    /** The frame of an activation. The first caller creates it. */
    static CallFrame frame(CallFrame frame, VirtualMachine virtualMachine, CallFrame caller, JSValue callee,
            JSValue receiver, int count) {
        return frame != null
                ? frame
                : new CompiledFrame(virtualMachine, caller, (JSBytecodeFunction) callee, receiver, count < 0);
    }

    /** The frame of an activation at an instruction. */
    static CallFrame frame(CallFrame frame, VirtualMachine virtualMachine, CallFrame caller, JSValue callee,
            JSValue receiver, int count, int pc) {
        CallFrame result = frame(frame, virtualMachine, caller, callee, receiver, count);
        result.pc = pc;
        return result;
    }

    /** Read a property that the cache of its name knows. Return null if it does not. */
    static JSValue getCached(VirtualMachine virtualMachine, JSPropertyCache cache, JSValue receiver) {
        return cache.get(virtualMachine.context, receiver);
    }

    /** Read an element with an integer as its key. */
    static JSValue getElement(VirtualMachine virtualMachine, JSValue receiver, int index) {
        double number = JSArray.getUnboxed(receiver, index);
        if (JSArray.isDenseNumber(number)) {
            virtualMachine.number = number;
            return null;
        }
        JSValue value = JSArray.getReference(receiver, index);
        if (value == null) {
            number = JSObject.getUnboxedElement(receiver, index);
            if (JSArray.isDenseNumber(number)) {
                virtualMachine.number = number;
                return null;
            }
            value = ValueLoop.element(receiver, index);
        }
        return value != null ? value : CompiledFunction.MISSING;
    }

    /** Read an element with any key. */
    static JSValue getElement(VirtualMachine virtualMachine, JSValue receiver, JSValue key, double number) {
        double value = numberOf(key, number);
        if (JSArray.isDenseNumber(value)) {
            int index = (int) value;
            return index == value ? getElement(virtualMachine, receiver, index) : CompiledFunction.MISSING;
        }
        JSValue element = receiver instanceof JSObject object ? object.findComputedData(key) : null;
        return element != null ? element : CompiledFunction.MISSING;
    }

    /** Read an element in the ordinary way. */
    static JSValue getElementSlowly(VirtualMachine virtualMachine, CallFrame frame, JSValue receiver, JSValue key) {
        virtualMachine.enterFrame(frame);
        try {
            return result(virtualMachine, PropertyOpcodes.getElement(virtualMachine, receiver, key));
        } catch (RuntimeException e) {
            return thrown(virtualMachine, e);
        }
    }

    /** Read a property that the cache of its name does not know. */
    static JSValue getFieldSlowly(VirtualMachine virtualMachine, CallFrame frame, JSPropertyCache cache,
            JSValue receiver) {
        JSValue value = cache.recordGet(virtualMachine.context, receiver);
        if (value != null) {
            return value;
        }
        JSPropertyKey key = cache.getKey();
        if (receiver instanceof JSString text && JSPropertyKey.LENGTH.equals(key)) {
            return JSNumber.of(text.length());
        }
        virtualMachine.enterFrame(frame);
        try {
            return result(virtualMachine,
                    PropertyOpcodes.getNamedProperty(virtualMachine, frame, receiver, key, key.asString(), receiver));
        } catch (RuntimeException e) {
            return thrown(virtualMachine, e);
        }
    }

    /** Read a global variable. Return null if its cache does not know it. */
    static JSValue getGlobal(VirtualMachine virtualMachine, GlobalVariableCache cache) {
        JSValue value = cache.get(virtualMachine.context);
        return value != null ? value : cache.record(virtualMachine.context);
    }

    /** Read a private field. Return null if the object does not have one with that name. */
    static JSValue getPrivateField(VirtualMachine virtualMachine, PrivateField field, JSValue receiver) {
        return field.evaluate(virtualMachine.context, receiver, 0, JSUndefined.INSTANCE, JSUndefined.INSTANCE);
    }

    /** Whether nothing happens if a loop leaves an array that it iterates without an iterator. */
    static boolean hasNothingToClose(VirtualMachine virtualMachine) {
        return virtualMachine.context.isArrayIterationIntact();
    }

    /**
     * Call something that has no generated code.
     */
    static JSValue invoke(VirtualMachine virtualMachine, CallFrame caller, JSValue callee, JSValue receiver, int count,
            JSValue value0, double number0, JSValue value1, double number1, JSValue value2, double number2,
            JSValue value3, double number3) {
        if (callee instanceof JSNativeFunction function) {
            CallingConvention convention = function.getCallingConvention();
            if (convention == CallingConvention.FORWARD) {
                if (virtualMachine.context.isFunctionCallIntrinsic(function)
                        && receiver instanceof JSBytecodeFunction) {
                    // Function.prototype.call: the first argument is the receiver of the function.
                    virtualMachine.chargeExecutionInterrupt(1);
                    return CompiledFunction.find(receiver, virtualMachine).call(virtualMachine, caller, receiver,
                            count > 0 ? box(value0, number0) : JSUndefined.INSTANCE, Math.max(count - 1, 0), value1,
                            number1, value2, number2, value3, number3, JSUndefined.INSTANCE, 0);
                }
            } else if (convention != CallingConvention.CALLBACK) {
                JSValue result = invokeDirect(virtualMachine, caller, function, receiver, count, box(value0, number0),
                        box(value1, number1));
                if (result != null) {
                    return result;
                }
            }
            return invoke(virtualMachine, caller, function, receiver,
                    collect(count, value0, number0, value1, number1, value2, number2, value3, number3), count);
        }
        if (!(callee instanceof JSBytecodeFunction)) {
            return invoke(virtualMachine, caller, callee, receiver,
                    collect(count, value0, number0, value1, number1, value2, number2, value3, number3), count);
        }
        JSValue[] arguments = virtualMachine.borrowArgsBuffer(count);
        fill(arguments, count, value0, number0, value1, number1, value2, number2, value3, number3);
        JSValue result = invoke(virtualMachine, caller, callee, receiver, arguments, count);
        // Other calls in generated code do without the buffer, so nothing else would take the arguments out of it.
        Arrays.fill(arguments, 0, count, null);
        return result;
    }

    /** Call something that has no generated code with any number of arguments. */
    static JSValue invoke(VirtualMachine virtualMachine, CallFrame caller, JSValue callee, JSValue receiver,
            JSValue[] arguments, int count) {
        virtualMachine.enterFrame(caller);
        if (callee instanceof JSNativeFunction function) {
            virtualMachine.chargeExecutionInterrupt(1);
            return result(virtualMachine,
                    CallOpcodes.invokeNative(virtualMachine, function, receiver, arguments, false));
        }
        try {
            return result(virtualMachine,
                    CallOpcodes.invoke(virtualMachine, caller, callee, receiver, arguments, count));
        } catch (RuntimeException e) {
            return thrown(virtualMachine, e);
        }
    }

    /** Call a native function that takes its arguments as they are. Return null if it does not take these. */
    private static JSValue invokeDirect(VirtualMachine virtualMachine, CallFrame caller, JSNativeFunction function,
            JSValue receiver, int count, JSValue first, JSValue second) {
        virtualMachine.enterFrame(caller);
        try {
            JSValue result = function.tryCallDirect(virtualMachine.context, receiver, count, first, second);
            return result == null ? null : result(virtualMachine, result);
        } catch (RuntimeException e) {
            return thrown(virtualMachine, e);
        }
    }

    static boolean isDifferent(double left, double right) {
        return left != right;
    }

    static boolean isEqual(double left, double right) {
        return left == right;
    }

    /** Whether a value names a property without a conversion that can run code of the script. */
    static boolean isKey(JSValue value, double number) {
        return value == null || value instanceof JSNumber || value instanceof JSString || value instanceof JSSymbol;
    }

    static boolean isTrue(JSValue value) {
        return value == JSBoolean.TRUE;
    }

    /** Whether a loop can take the elements of a value without an iterator. */
    static boolean iteratesDirectly(VirtualMachine virtualMachine, JSValue value) {
        return value instanceof JSArray array && virtualMachine.context.getArrayIterationGuard() != null
                && virtualMachine.context.getArrayIterationGuard().covers(array);
    }

    /** End an activation whose variables other code can see. */
    static void leave(StackFrame frame) {
        frame.end();
    }

    /** Let the interpreter go on with a loop that it has started. */
    static void leaveRegion(StackFrame frame, boolean failure) {
        frame.virtualMachine.enterFrame(frame);
        frame.inGeneratedCode = false;
        if (failure) {
            frame.caches.getProfile().noteExit(frame);
        }
    }

    /** The length of a string, an array or a typed array if it is an integer, or -1. */
    static int lengthOf(JSValue receiver) {
        long length = ValueLoop.lengthOf(receiver);
        return (int) length == length ? (int) length : -1;
    }

    /**
     * What to compare with 0 to find out if two strings or two BigInts are equal, or a number for which
     * {@link JSArray#isDenseNumber} is false.
     */
    static double match(JSValue left, double leftNumber, JSValue right, double rightNumber) {
        return left instanceof JSString text && right instanceof JSString other
                ? JSString.isSameText(text, other) ? 0 : 1
                : order(left, leftNumber, right, rightNumber);
    }

    /**
     * Take the next element of an array that a loop iterates without an iterator.
     *
     * @return {@link CompiledFunction#DONE} at the end, or {@link CompiledFunction#MISSING} if the array does not have
     *         the element itself
     */
    static JSValue nextElement(VirtualMachine virtualMachine, JSStackValue array, int index) {
        JSArray source = (JSArray) array;
        if (index >= source.getLength()) {
            return CompiledFunction.DONE;
        }
        double number = JSArray.getUnboxed(source, index);
        if (JSArray.isDenseNumber(number)) {
            virtualMachine.number = number;
            return null;
        }
        JSValue value = source.getDenseElement(index);
        return value != null ? value : CompiledFunction.MISSING;
    }

    /** The next name of a {@code for...in} loop. */
    static JSValue nextName(VirtualMachine virtualMachine, CallFrame frame, JSStackValue enumerator) {
        virtualMachine.enterFrame(frame);
        return result(virtualMachine, ((JSForInEnumerator) ((JSInternalValue) enumerator).value()).next());
    }

    /** Note what the legacy {@code arguments} accessor of a function shows. */
    static void noteArguments(CallFrame frame, int count, JSValue value0, double number0, JSValue value1,
            double number1, JSValue value2, double number2, JSValue value3, double number3) {
        CompiledFrame.Arguments arguments = new CompiledFrame.Arguments(count ^ count >> 31, value0, number0, value1,
                number1, value2, number2, value3, number3);
        if (frame instanceof CompiledFrame compiled) {
            compiled.setArguments(arguments);
        } else {
            ((StackFrame) frame).setArguments(arguments.toArray());
        }
    }

    /** The same for a function that takes its arguments in an array. */
    static void noteArguments(CallFrame frame, JSValue[] arguments) {
        if (frame instanceof CompiledFrame compiled) {
            compiled.setArguments(arguments);
        } else {
            ((StackFrame) frame).setArguments(arguments);
        }
    }

    /** The number that a value is, or one for which {@link JSArray#isDenseNumber} is false. */
    static double numberOf(JSValue value, double number) {
        return value == null ? number : JSArray.toDenseNumber(value);
    }

    /** The same for their order. */
    static double order(JSValue left, double leftNumber, JSValue right, double rightNumber) {
        if (left instanceof JSString text && right instanceof JSString other) {
            return text.value().compareTo(other.value());
        }
        if (left instanceof JSBigInt first && right instanceof JSBigInt second) {
            return first.value().compareTo(second.value());
        }
        return JSArray.HOLE;
    }

    /** Poll after some jumps back; see {@link FunctionProfile#poll}. */
    static int poll(VirtualMachine virtualMachine, FunctionProfile profile) {
        return profile.poll(virtualMachine);
    }

    static JSValue pop(StackFrame frame) {
        return (JSValue) popInternal(frame);
    }

    static JSStackValue popInternal(StackFrame frame) {
        JSStackValue value = frame.popStackValue();
        // Do not keep the value alive.
        frame.virtualMachine.valueStack.setStackTop(frame.sp);
        return value;
    }

    static StackFrame push(StackFrame frame, double value) {
        return push(frame, JSNumber.of(value));
    }

    static StackFrame push(StackFrame frame, int value) {
        return push(frame, JSNumber.of(value));
    }

    /** Give the interpreter an operand. */
    static StackFrame push(StackFrame frame, JSStackValue value) {
        frame.pushStackValue(value);
        frame.virtualMachine.valueStack.stackTop = frame.sp;
        return frame;
    }

    /** Store a property that the cache of its name knows. Return false if it does not. */
    static boolean putCached(JSPropertyCache cache, JSValue receiver, JSValue value) {
        return receiver instanceof JSObject object && cache.put(object, value);
    }

    /** Store an element. Return false if that takes more than a dense array or a plain object. */
    static boolean putElement(JSValue receiver, int index, JSValue value, double number) {
        if (index < 0) {
            return false;
        }
        if (!(receiver instanceof JSArray array)) {
            return value == null && JSObject.replaceElement(receiver, index, number)
                    || receiver instanceof JSObject object && object.tryStoreElement(index, box(value, number));
        }
        return value == null && (array.setDenseNumber(index, number) || array.fillHole(index, number))
                || array.setDenseElement(index, box(value, number));
    }

    /** Store an element with any key. */
    static boolean putElement(JSValue receiver, JSValue key, double keyNumber, JSValue value, double number) {
        double index = numberOf(key, keyNumber);
        return (int) index == index && putElement(receiver, (int) index, value, number);
    }

    /** Store an element in the ordinary way. Return false if that has thrown. */
    static boolean putElementSlowly(VirtualMachine virtualMachine, CallFrame frame, JSValue receiver, JSValue key,
            JSValue value) {
        virtualMachine.enterFrame(frame);
        return putProperty(virtualMachine, receiver, null, key, value);
    }

    /** Store a property that the cache of its name does not know. Return false if that has thrown. */
    static boolean putFieldSlowly(VirtualMachine virtualMachine, CallFrame frame, JSPropertyCache cache,
            JSValue receiver, JSValue value) {
        if (receiver instanceof JSObject object && cache.recordPut(virtualMachine.context, object, value)) {
            return true;
        }
        virtualMachine.enterFrame(frame);
        return putProperty(virtualMachine, receiver, cache.getKey(), null, value);
    }

    /** Store a private field. Return false if the object does not have one with that name. */
    static boolean putPrivateField(PrivateField field, JSValue receiver, JSValue value) {
        int slot = field.findSlot(receiver);
        if (slot < 0) {
            return false;
        }
        GeneralValueLoop.replace(receiver, slot, value);
        return true;
    }

    private static boolean putProperty(VirtualMachine virtualMachine, JSValue receiver, JSPropertyKey key,
            JSValue computedKey, JSValue value) {
        try {
            PropertyOpcodes.putProperty(virtualMachine, receiver, key, key == null ? null : key.asString(), computedKey,
                    value);
        } catch (RuntimeException e) {
            thrown(virtualMachine, e);
        }
        return virtualMachine.pendingException == null;
    }

    /** Read an operand of the interpreter. */
    static JSStackValue readOperand(StackFrame frame, int index) {
        return frame.stack()[frame.frameStackBase + index];
    }

    /** The variable that a function has captured. */
    static JSValue readVariable(VarRef[] variables, int index) {
        return variables[index].get();
    }

    /** End a variable whose closures keep it. The next one starts with the same value. */
    static VarRef replaceVariable(VarRef variable) {
        return new VarRef(variable.get());
    }

    /** What a call has given, as generated code passes it on. */
    private static JSValue result(VirtualMachine virtualMachine, JSValue value) {
        if (virtualMachine.pendingException != null || virtualMachine.adoptPendingException()) {
            return CompiledFunction.THROWN;
        }
        return value;
    }

    /** Let the interpreter go on with an activation. */
    static JSValue resume(StackFrame frame, boolean failure) {
        VirtualMachine virtualMachine = frame.virtualMachine;
        frame.inGeneratedCode = false;
        if (failure) {
            frame.caches.getProfile().noteExit(frame);
        }
        try {
            return result(virtualMachine, virtualMachine.resume(frame));
        } catch (JSVirtualMachineException e) {
            virtualMachine.captureVMException(e);
            return CompiledFunction.THROWN;
        }
    }

    static StackFrame setLocal(StackFrame frame, int local, double value) {
        return setLocal(frame, local, JSNumber.of(value));
    }

    static StackFrame setLocal(StackFrame frame, int local, int value) {
        return setLocal(frame, local, JSNumber.of(value));
    }

    /** Give the interpreter the value of a variable. */
    static StackFrame setLocal(StackFrame frame, int local, JSValue value) {
        frame.locals[local] = value;
        return frame;
    }

    /** The frame of an activation as the interpreter needs it, with room for the variables. */
    static StackFrame stackFrame(CallFrame frame, VirtualMachine virtualMachine, CallFrame caller, JSValue callee,
            JSValue receiver) {
        if (frame instanceof StackFrame known) {
            return known;
        }
        JSValue[] arguments = frame.copyLegacyArguments();
        StackFrame result = virtualMachine.createFrame((JSBytecodeFunction) callee, receiver, arguments,
                arguments.length, caller, frame.getNewTarget());
        result.inGeneratedCode = true;
        result.pc = frame.pc;
        return result;
    }

    /** The same if the activation need not have a frame yet, for the interpreter to go on at an instruction. */
    static StackFrame stackFrame(CallFrame frame, VirtualMachine virtualMachine, CallFrame caller, JSValue callee,
            JSValue receiver, int count, int pc) {
        return stackFrame(frame(frame, virtualMachine, caller, callee, receiver, count, pc), virtualMachine, caller,
                callee, receiver);
    }

    /** The next value of an iterator, or {@link CompiledFunction#DONE}. */
    static JSValue step(VirtualMachine virtualMachine, CallFrame frame, JSStackValue iterator, JSStackValue next) {
        if (next == IteratorOpcodes.ITERATOR_DONE) {
            return CompiledFunction.DONE;
        }
        virtualMachine.enterFrame(frame);
        try {
            JSStackValue value = IteratorOpcodes.stepIterator(virtualMachine, frame, (JSObject) iterator,
                    (JSValue) next);
            if (virtualMachine.pendingException != null || virtualMachine.adoptPendingException()) {
                return CompiledFunction.THROWN;
            }
            return value == IteratorOpcodes.ITERATOR_DONE ? CompiledFunction.DONE : (JSValue) value;
        } catch (RuntimeException e) {
            return thrown(virtualMachine, e);
        }
    }

    static boolean strictEquals(JSValue left, double leftNumber, JSValue right, double rightNumber) {
        if (left == null && right == null) {
            return leftNumber == rightNumber;
        }
        if (left == null || right == null) {
            return numberOf(left, leftNumber) == numberOf(right, rightNumber);
        }
        return Interpreter.strictEquals(left, right);
    }

    /** The exception that a handler takes. */
    static JSValue takeException(VirtualMachine virtualMachine) {
        JSValue exception = virtualMachine.pendingException;
        virtualMachine.pendingException = null;
        virtualMachine.context.clearPendingException();
        return exception;
    }

    /**
     * Turn an overflow of the Java stack into an exception of the script; see
     * {@link VirtualMachine#captureStackOverflow}.
     */
    static void takeOverflow(VirtualMachine virtualMachine, CallFrame frame, Throwable overflow, boolean handled) {
        virtualMachine.captureStackOverflow(frame, (StackOverflowError) overflow, handled);
    }

    /** The result of code that has thrown, unless the exception is not one for the script. */
    private static JSValue thrown(VirtualMachine virtualMachine, RuntimeException exception) {
        if (!virtualMachine.captureHandlerException(exception)) {
            throw exception;
        }
        return CompiledFunction.THROWN;
    }

    static int toAddress(JSStackValue value) {
        return (Integer) ((JSInternalValue) value).value();
    }

    /** The iterator that a loop would have if it did not iterate an array without one. */
    static JSStackValue toIterator(VirtualMachine virtualMachine, JSStackValue iterator, int index, JSStackValue next) {
        return next != null ? iterator : JSIterator.arrayIterator(virtualMachine.context, (JSArray) iterator, index);
    }

    /** The method that steps an iterator, for one that a loop does without as well. */
    static JSStackValue toNext(VirtualMachine virtualMachine, JSStackValue next) {
        return next != null ? next : virtualMachine.context.getArrayIterationGuard().getNext();
    }

    static JSStackValue toReturnAddress(int address) {
        return new JSInternalValue(address);
    }

    static boolean truthy(JSValue value, double number) {
        return value == null ? number != 0 && number == number : Interpreter.truthy(value);
    }

    static JSValue typeOf(JSValue value) {
        return OpcodeHandler.typeofString(JSTypeChecking.typeof(value));
    }

    /** Replace an argument by the present value of its parameter, if the call has the argument. */
    static JSValue[] withArgument(JSValue[] arguments, int index, JSValue value) {
        if (index < arguments.length) {
            arguments[index] = value;
        }
        return arguments;
    }
}
