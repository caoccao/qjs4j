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

import com.caoccao.qjs4j.builtins.number.BigIntConstructor;
import com.caoccao.qjs4j.builtins.object.SymbolConstructor;
import com.caoccao.qjs4j.compilation.lexer.JSKeyword;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.collection.JSKeyedCollection;
import com.caoccao.qjs4j.core.function.JSConstructorType;
import com.caoccao.qjs4j.core.proxy.JSReflectObject;
import com.caoccao.qjs4j.core.value.JSStackValue;
import com.caoccao.qjs4j.exceptions.*;

/** Function, constructor and direct eval calls, including tail-call frame replacement. */
final class CallOpcodes {
    private CallOpcodes() {
    }

    private static void call(StackFrame frame, int argCount, boolean directEvalSyntax) {
        VirtualMachine virtualMachine = frame.virtualMachine;
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;

        // A direct eval has no receiver slot. In both layouts the result replaces the callee.
        int firstArgument = sp - argCount;
        int calleeIndex = firstArgument - (directEvalSyntax ? 1 : 2);
        JSValue callee = (JSValue) stack[calleeIndex];
        JSValue receiver = directEvalSyntax ? JSUndefined.INSTANCE : (JSValue) stack[calleeIndex + 1];
        if (!directEvalSyntax && virtualMachine.context.isFunctionCallIntrinsic(callee)
                && receiver instanceof JSBytecodeFunction target && target.isDirectlyCallable(virtualMachine.context)) {
            callIntrinsic(frame, target, argCount, calleeIndex);
            return;
        }

        virtualMachine.valueStack.stackTop = calleeIndex;
        JSValue result = receiver instanceof JSKeyedCollection
                ? tryCollectionCall(virtualMachine, callee, receiver, stack, firstArgument, argCount)
                : null;
        if (result != null) {
            result = callResult(virtualMachine, result);
        } else if (argCount == 1 && !directEvalSyntax && callee instanceof JSNativeFunction function) {
            if (function.isArrayPush() && tryArrayPush(frame, function)) {
                return;
            }
            result = invokeUnaryNative(virtualMachine, function, receiver, (JSValue) stack[firstArgument]);
        } else {
            JSValue[] args = JSValue.NO_ARGS;
            if (argCount > 0) {
                args = callee instanceof JSBytecodeFunction
                        ? virtualMachine.borrowArgsBuffer(argCount)
                        : new JSValue[argCount];
                copyArguments(stack, firstArgument, args, argCount);
            }
            result = invoke(frame, callee, receiver, args, argCount, directEvalSyntax);
        }
        // Calling script may reallocate the stack.
        virtualMachine.valueStack.stack[calleeIndex] = result;
        frame.sp = calleeIndex + 1;
        virtualMachine.valueStack.stackTop = frame.sp;
    }

    /**
     * Call a bytecode function that {@link JSBytecodeFunction#isDirectlyCallable can be called directly}, as
     * {@code CALL} and {@code CALL_METHOD} do. The stack holds the function, receiver and arguments, in that order.
     *
     * @param frame
     *            the calling frame, with its operand stack depth published
     * @param function
     *            the callee
     * @param argumentCount
     *            the number of arguments
     * @return the result, or undefined with an exception pending
     */
    static JSValue callBytecode(StackFrame frame, JSBytecodeFunction function, int argumentCount) {
        int calleeSlot = frame.sp - argumentCount - 2;
        return callBytecode(frame, function, (JSValue) frame.stack()[calleeSlot + 1], argumentCount, calleeSlot);
    }

    /**
     * The arguments end at the top of the operand stack in both layouts. The base for the callee and its result must be
     * explicit because {@code fn.call(thisArg, ...args)} has an extra operand below the arguments.
     */
    private static JSValue callBytecode(StackFrame frame, JSBytecodeFunction function, JSValue receiver,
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
        JSValue[] args = virtualMachine.borrowArgsBuffer(argumentCount);
        copyArguments(virtualMachine.valueStack.stack, firstArgument, args, argumentCount);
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
        }
    }

    /** Forward the original Function.prototype.call to a target in this realm. */
    private static void callIntrinsic(StackFrame frame, JSBytecodeFunction target, int argCount, int calleeSlot) {
        VirtualMachine vm = frame.virtualMachine;
        // Match the native entry check even when the interpreter's next poll is not due.
        vm.checkExecutionInterrupt();
        JSValue receiver = argCount == 0 ? JSUndefined.INSTANCE : (JSValue) frame.stack()[calleeSlot + 2];
        JSValue result = callBytecode(frame, target, receiver, Math.max(0, argCount - 1), calleeSlot);
        vm.valueStack.stack[calleeSlot] = result;
        frame.sp = calleeSlot + 1;
        vm.valueStack.stackTop = frame.sp;
    }

    private static JSValue callResult(VirtualMachine vm, JSValue result) {
        if (vm.context.hasPendingException()) {
            vm.pendingException = vm.context.getPendingException();
            return JSUndefined.INSTANCE;
        }
        return result;
    }

    private static void copyArguments(JSStackValue[] stack, int start, JSValue[] args, int count) {
        for (int i = 0; i < count; i++) {
            args[i] = (JSValue) stack[start + i];
        }
    }

    /**
     * How the TypeError a call or {@code new} with an unusable callee raises names it: as the compiler named the callee
     * ({@code o.a.b is not a function}), or, for a literal callee, by its value.
     */
    private static String describeCallee(StackFrame frame, JSValue callee) {
        String description = frame.bytecode.getMetadata().getCallDescription(frame.pc);
        if (description != null) {
            return description;
        }
        // Described without running script: a literal's text, or "object" for a value the compiler did not name.
        if (callee instanceof JSString str) {
            return "\"" + str.value() + "\"";
        }
        if (callee instanceof JSObject) {
            return "object";
        }
        return JSAsyncIterator.describeIteratorResult(callee);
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
                // A `new` with spread arguments names its callee; a super(...) call has no description, and names the
                // super constructor and the class, as V8 does.
                String description = frame.bytecode.getMetadata().getCallDescription(pc);
                if (!JSTypeChecking.isConstructor(functionValue)) {
                    frame.raiseTypeError(description != null
                            ? description + " is not a constructor"
                            : notSuperConstructor(frame, functionValue));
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
                if (functionValue instanceof JSProxy proxyFunction) {
                    result = frame.virtualMachine.proxyApply(proxyFunction, thisArgValue, applyArgs);
                } else if (functionValue instanceof JSFunction applyFunction) {
                    result = applyFunction.call(frame.virtualMachine.context, thisArgValue, applyArgs);
                } else {
                    frame.raiseTypeError(describeCallee(frame, functionValue) + " is not a function");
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
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        JSValue argsArrayValue = (JSValue) stack[--sp];
        JSValue callee = (JSValue) stack[--sp];

        // Building the arguments can run getters, which can replace the backing array: push through the checked path.
        JSValue[] applyArgs = frame.virtualMachine.buildApplyArguments(argsArrayValue, true);
        frame.sp = sp;
        if (applyArgs == null) {
            frame.virtualMachine.pendingException = frame.virtualMachine.context.getPendingException();
            frame.push(JSUndefined.INSTANCE);
        } else {
            frame.push(callee);
            for (JSValue applyArg : applyArgs) {
                frame.push(applyArg);
            }
            call(frame, applyArgs.length, true);
        }
        frame.advance(op);
    }

    static void handleCall(Opcode op, StackFrame frame) {
        int argumentCount = frame.indexOperand(op, Opcode.CALL0);
        call(frame, argumentCount, false);
        frame.advance(op);
    }

    static void handleCallConstructor(Opcode op, StackFrame frame) {
        int argumentCount = frame.operandU16();
        VirtualMachine virtualMachine = frame.virtualMachine;
        JSContext context = virtualMachine.context;
        JSStackValue[] stack = virtualMachine.valueStack.stack;
        int sp = frame.sp;

        // Pop arguments (constructors pass args to native/bytecode functions that rely on args.length)
        JSValue[] args = argumentCount == 0 ? JSValue.NO_ARGS : new JSValue[argumentCount];
        sp -= argumentCount;
        copyArguments(stack, sp, args, argumentCount);
        // Pop constructor
        JSValue constructor = (JSValue) stack[--sp];
        virtualMachine.valueStack.stackTop = sp;

        // The constructor runs JavaScript, which can replace the backing array, so the result is published to the
        // current one.
        JSValue constructed = JSUndefined.INSTANCE;
        // Handle proxy construct trap (QuickJS: js_proxy_call_constructor)
        if (constructor instanceof JSProxy jsProxy) {
            // Following QuickJS JS_CallConstructorInternal:
            // Check if target is a constructor BEFORE checking for construct trap
            JSValue target = jsProxy.getTarget();
            if (JSTypeChecking.isConstructor(target)) {
                constructed = virtualMachine.proxyConstruct(jsProxy, args, jsProxy);
            } else {
                context.throwTypeError("proxy is not a constructor");
                virtualMachine.pendingException = context.getPendingException();
            }
        } else if (constructor instanceof JSFunction jsFunction) {
            // Check if the function is constructable
            if (!JSTypeChecking.isConstructor(jsFunction)) {
                String description = frame.bytecode.getMetadata().getCallDescription(frame.pc);
                context.throwTypeError(
                        (description != null ? description : jsFunction.getName()) + " is not a constructor");
                virtualMachine.pendingException = context.getPendingException();
            } else {
                JSValue result;
                try {
                    result = virtualMachine.constructFunction(jsFunction, args, jsFunction);
                } catch (JSVirtualMachineException e) {
                    virtualMachine.captureVMException(e);
                    result = null;
                }
                if (result == null || context.hasPendingException()) {
                    if (virtualMachine.pendingException == null) {
                        virtualMachine.pendingException = context.takePendingException();
                    }
                } else {
                    constructed = result;
                }
            }
        } else {
            context.throwTypeError(describeCallee(frame, constructor) + " is not a constructor");
            virtualMachine.pendingException = context.getPendingException();
        }
        frame.finishWithResult(op, sp, constructed);
    }

    static void handleEval(Opcode op, StackFrame frame) {
        int pc = frame.pc;
        int argumentCount = frame.operandU16();
        int evalFlags = frame.bytecode.readU16(pc + 3);
        boolean inClassFieldInitializer = (evalFlags & BytecodeOperands.EVAL_FLAG_CLASS_FIELD_INITIALIZER) != 0;
        int tailFlag = evalFlags & BytecodeOperands.EVAL_FLAG_TAIL_CALL;

        // Schedule class field eval flag before the eval function is called
        if (inClassFieldInitializer) {
            frame.virtualMachine.context.scheduleClassFieldEvalCall();
        }

        if (tailFlag != 0) {
            tailCall(op, frame, argumentCount, true);
            return;
        }
        call(frame, argumentCount, true);
        frame.pc = pc + op.getSize();
    }

    static void handleTailCall(Opcode op, StackFrame frame) {
        tailCall(op, frame, frame.operandU16(), false);
    }

    private static JSValue invoke(StackFrame frame, JSValue callee, JSValue receiver, JSValue[] args, int argCount,
            boolean directEvalSyntax) {
        VirtualMachine vm = frame.virtualMachine;
        if (callee instanceof JSNativeFunction nativeFunction) {
            return invokeNative(vm, nativeFunction, receiver, args, directEvalSyntax);
        }
        if (callee instanceof JSProxy proxy) {
            return vm.proxyApply(proxy, receiver, args);
        }
        if (callee instanceof JSFunction function) {
            return invokeFunction(vm, function, receiver, args, argCount);
        }
        frame.raiseTypeError(describeCallee(frame, callee) + " is not a function");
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
            virtualMachine.pendingException = errorContext
                    .throwTypeError("Class constructor " + function.getName() + " cannot be invoked without 'new'");
            errorContext.clearPendingException();
            return JSUndefined.INSTANCE;
        }

        if (function instanceof JSBytecodeFunction bytecodeFunc) {
            try {
                // Call through the function's call method to handle async wrapping.
                // Pass argCount so the borrowed buffer (which may be oversized) is
                // handled correctly by StackFrame and generator/async paths.
                JSValue result = bytecodeFunc.call(context, receiver, args, argCount);
                return callResult(virtualMachine, result);
            } catch (JSException e) {
                return guestException(virtualMachine, e);
            } catch (JSVirtualMachineException e) {
                virtualMachine.captureVMException(e);
                return JSUndefined.INSTANCE;
            }
        } else if (function instanceof JSBoundFunction boundFunc) {
            // Call bound function - the receiver is ignored for bound functions
            try {
                JSValue result = boundFunc.call(context, receiver, args);
                // Check for pending exception after bound function call
                return callResult(virtualMachine, result);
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
        JSConstructorType ctorType = nativeFunc.getConstructorType();
        if (ctorType == JSConstructorType.SYMBOL_OBJECT) {
            JSValue result = SymbolConstructor.call(context, receiver, args);
            return result;
        }
        if (ctorType == JSConstructorType.BIG_INT_OBJECT) {
            JSValue result = BigIntConstructor.call(context, receiver, args);
            return result;
        }
        if (nativeFunc.requiresNew()) {
            JSContext errorContext = nativeFunc.getRealmContext() != null ? nativeFunc.getRealmContext() : context;
            String constructorName = nativeFunc.getName() != null ? nativeFunc.getName() : "constructor";
            String errorMessage = switch (constructorName) {
                case JSPromise.NAME -> "Promise constructor cannot be invoked without 'new'";
                default -> "Constructor " + constructorName + " requires 'new'";
            };
            virtualMachine.pendingException = errorContext.throwTypeError(errorMessage);
            errorContext.clearPendingException();
            return JSUndefined.INSTANCE;
        }
        try {
            JSValue result;
            // Direct eval is a call spelled eval(...) whose callee is this realm's %eval% itself: another realm's
            // eval, or an embedder's function named "eval", is an ordinary call.
            if (directEvalSyntax && nativeFunc == context.getIntrinsicGlobal(JSKeyword.EVAL)) {
                result = JSGlobalObject.GlobalFunction.eval(context, context, args, true);
            } else if (nativeFunc.isCallerTransparent()) {
                result = nativeFunc.call(context, receiver, args);
            } else {
                // Script a native function calls back into is entered through it: its frames record that, for the
                // legacy `caller` accessor.
                StackFrame savedNativeCallFrame = virtualMachine.nativeCallFrame;
                virtualMachine.nativeCallFrame = virtualMachine.currentFrame;
                try {
                    result = nativeFunc.call(context, receiver, args);
                } finally {
                    virtualMachine.nativeCallFrame = savedNativeCallFrame;
                }
            }
            return callResult(virtualMachine, result);
        } catch (JSException e) {
            return guestException(virtualMachine, e);
        } catch (JSVirtualMachineException e) {
            virtualMachine.captureVMException(e);
            return JSUndefined.INSTANCE;
        } catch (JSErrorException e) {
            virtualMachine.pendingException = context.throwError(e);
            context.clearPendingException();
            return JSUndefined.INSTANCE;
        }
    }

    /** A pure Math operation on a Number cannot re-enter script. Other callbacks can retain their argument array. */
    private static JSValue invokeUnaryNative(VirtualMachine vm, JSNativeFunction function, JSValue receiver,
            JSValue argument) {
        if (argument instanceof JSNumber number) {
            JSNumber result = function.tryCallNumber(vm.context, number);
            if (result != null) {
                return callResult(vm, result);
            }
        }
        return invokeNative(vm, function, receiver, new JSValue[]{argument}, false);
    }

    /**
     * V8's TypeError for a {@code super(...)} call whose super constructor is not a constructor:
     * {@code Super constructor null of A is not a constructor}. The super constructor of a class that extends null is
     * %Function.prototype%, which V8 names {@code null}.
     */
    private static String notSuperConstructor(StackFrame frame, JSValue superConstructor) {
        JSContext context = frame.virtualMachine.context;
        String superName = superConstructor == context.getIntrinsicPrototypeByName(JSFunction.NAME)
                ? "null"
                : JSCall.describeValue(superConstructor);
        JSFunction activeFunction = frame.getFunction();
        String className = activeFunction != null && !activeFunction.getName().isEmpty()
                ? activeFunction.getName()
                : "anonymous class";
        return "Super constructor " + superName + " of " + className + " is not a constructor";
    }

    private static void tailCall(Opcode op, StackFrame frame, int count, boolean directEval) {
        VirtualMachine vm = frame.virtualMachine;
        JSStackValue[] stack = vm.valueStack.stack;
        int firstArgument = frame.sp - count;
        int calleeSlot = firstArgument - (directEval ? 1 : 2);
        if (stack[calleeSlot] instanceof JSBytecodeFunction function && !function.isClassConstructor()
                && !function.isAsync() && !function.isGenerator()) {
            JSValue[] args = vm.borrowArgsBuffer(count);
            copyArguments(stack, firstArgument, args, count);
            vm.valueStack.stackTop = calleeSlot;
            JSContext home = function.getHomeContext();
            JSValue receiver = function.getCallReceiver(home != null ? home : vm.context,
                    directEval ? JSUndefined.INSTANCE : (JSValue) stack[calleeSlot + 1]);
            vm.tailCallPending = new VirtualMachine.TailCallRequest(function, receiver, args, count);
        } else {
            call(frame, count, directEval);
            if (directEval && vm.pendingException != null) {
                frame.advance(op);
                return;
            }
            frame.returnValue = frame.pop();
        }
        vm.lastConstructorThisArg = frame.getThisArg();
        vm.finalizeExecuteReturn(frame);
        frame.opcodeRequestedReturn = true;
    }

    /**
     * Stack: push, receiver, argument. All operands have been evaluated. Leave them untouched on a miss, so the normal
     * native call can run any setters or proxy traps with its own argument array and caller frame.
     */
    private static boolean tryArrayPush(StackFrame frame, JSNativeFunction function) {
        VirtualMachine vm = frame.virtualMachine;
        int slot = vm.valueStack.stackTop;
        JSStackValue[] stack = frame.stack();
        if (!(stack[slot + 1] instanceof JSArray array)) {
            return false;
        }
        JSNumber length = function.tryCallArrayPush(vm.context, array, (JSValue) stack[slot + 2]);
        if (length == null) {
            return false;
        }

        // call() already lowered stackTop, so clear the consumed operands here. The handler advances past
        // CALL_METHOD. Skip only the extra byte for DROP, which runs without an interrupt poll.
        stack[slot + 1] = null;
        stack[slot + 2] = null;
        byte[] code = frame.instructions;
        int next = frame.pc + OpcodeCodes.SIZE_U16;
        if (code[frame.pc] == OpcodeCodes.CALL_METHOD && next < code.length && code[next] == OpcodeCodes.DROP) {
            frame.pc++;
            stack[slot] = null;
            frame.sp = slot;
        } else {
            stack[slot] = length;
            frame.sp = slot + 1;
            vm.valueStack.stackTop = frame.sp;
        }
        return true;
    }

    /** Stack: function receiver args -> result. All arguments have already been evaluated. */
    private static JSValue tryCollectionCall(VirtualMachine vm, JSValue callee, JSValue receiver, JSStackValue[] stack,
            int firstArgument, int argCount) {
        if (!(callee instanceof JSNativeFunction function)) {
            return null;
        }
        JSValue key = argCount > 0 ? (JSValue) stack[firstArgument] : JSUndefined.INSTANCE;
        JSValue value = argCount > 1 ? (JSValue) stack[firstArgument + 1] : JSUndefined.INSTANCE;
        return function.tryCallCollection(vm.context, receiver, key, value);
    }
}
