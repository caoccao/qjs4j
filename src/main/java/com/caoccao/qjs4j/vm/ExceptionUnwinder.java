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
import com.caoccao.qjs4j.core.iterator.JSIteratorHelper;
import com.caoccao.qjs4j.core.value.JSCatchOffset;
import com.caoccao.qjs4j.core.value.JSStackValue;
import com.caoccao.qjs4j.exceptions.*;
import com.caoccao.qjs4j.vm.VirtualMachine.PendingExceptionAction;
import com.caoccao.qjs4j.vm.opcode.IteratorOpcodes;

import static com.caoccao.qjs4j.vm.VirtualMachine.GENERATOR_RETURN_SIGNAL;

/** Routes abrupt completions through iterator, catch and finally markers on the operand stack. */
final class ExceptionUnwinder {
    private ExceptionUnwinder() {
    }

    /**
     * Auto-close an iterator during exception unwinding. Following QuickJS JS_IteratorClose semantics: - If
     * isThrowCompletion is true, close errors are suppressed (original error preserved). - If isThrowCompletion is
     * false (a generator's return completion), a close error is left in {@code pendingException} for the unwinder,
     * replacing the return completion.
     */
    private static void autoCloseIterator(StackFrame frame, JSObject iterator, boolean throwing) {
        VirtualMachine virtualMachine = frame.virtualMachine;
        JSContext context = virtualMachine.context;
        if (throwing) {
            JSIteratorHelper.closeAfterThrow(context, iterator);
        } else if (!JSIteratorHelper.close(context, iterator, JSIteratorHelper.CloseWording.STATEMENT)) {
            virtualMachine.pendingException = context.takePendingException();
        }
    }

    private static boolean captureCloseError(VirtualMachine virtualMachine, boolean throwing) {
        if (!virtualMachine.context.hasPendingException()) {
            return false;
        }
        JSValue error = virtualMachine.context.takePendingException();
        if (!throwing) {
            virtualMachine.pendingException = error;
        }
        return true;
    }

    private static void captureCloseException(VirtualMachine virtualMachine, boolean throwing,
            JSVirtualMachineException error) {
        if (throwing) {
            virtualMachine.context.clearPendingException();
        } else {
            virtualMachine.captureVMException(error);
        }
    }

    private static JSPromise closeAsyncIterator(StackFrame frame, JSObject iterator, JSValue completion) {
        VirtualMachine virtualMachine = frame.virtualMachine;
        JSContext context = virtualMachine.context;
        boolean throwing = completion != GENERATOR_RETURN_SIGNAL;
        JSValue closeResult;
        try {
            JSValue method = iterator.get(JSPropertyKey.RETURN);
            if (captureCloseError(virtualMachine, throwing)) {
                return null;
            }
            if (method.isNullOrUndefined()) {
                return null;
            }
            closeResult = JSCall.call(context, method, iterator);
        } catch (JSVirtualMachineException error) {
            captureCloseException(virtualMachine, throwing, error);
            return null;
        } catch (JSException | JSErrorException error) {
            context.setPendingException(context.takeRejectionReason(error));
            captureCloseError(virtualMachine, throwing);
            return null;
        }
        if (captureCloseError(virtualMachine, throwing)) {
            return null;
        }
        JSPromise awaited = context.createJSPromise();
        awaited.resolve(context, closeResult);
        JSPromise continuation = context.createJSPromise();
        JSNativeFunction fulfilled = new JSNativeFunction(context, "", 1, (childContext, receiver, args) -> {
            JSValue nextCompletion = completion;
            if (!throwing && !(args[0] instanceof JSObject)) {
                nextCompletion = childContext.throwTypeError("iterator result is not an object");
                childContext.clearPendingException();
            }
            continuation.reject(nextCompletion);
            return JSUndefined.INSTANCE;
        });
        JSNativeFunction rejected = new JSNativeFunction(context, "", 1, (childContext, receiver, args) -> {
            continuation.reject(throwing ? completion : args[0]);
            return JSUndefined.INSTANCE;
        });
        awaited.observe(context, fulfilled, rejected);
        return continuation;
    }

    /** The Java exception with which a call ends that has thrown something in the script. */
    static JSVirtualMachineException describe(VirtualMachine virtualMachine, JSValue exception) {
        if (exception instanceof JSError jsError) {
            String vmMessage = jsError.getVmMessage();
            return vmMessage != null && !vmMessage.isEmpty()
                    ? new JSVirtualMachineException(vmMessage, jsError)
                    : new JSVirtualMachineException(jsError);
        }
        return new JSVirtualMachineException("Unhandled exception: " + virtualMachine.safeExceptionToString(exception),
                exception);
    }

    static PendingExceptionAction unwind(StackFrame frame) {
        VirtualMachine virtualMachine = frame.virtualMachine;
        if (virtualMachine.pendingException == null) {
            return PendingExceptionAction.NONE;
        }

        JSValue exception = virtualMachine.pendingException;
        virtualMachine.pendingException = null;
        virtualMachine.context.clearPendingException();

        boolean foundHandler = false;
        while (virtualMachine.valueStack.stackTop > frame.frameStackBase) {
            JSStackValue stackValue = virtualMachine.valueStack.stack[--virtualMachine.valueStack.stackTop];
            if (stackValue instanceof JSCatchOffset catchOffset) {
                if (catchOffset.isIteratorCloseMarker()) {
                    // Iterator enumerator marker (from FOR_OF_START). Following QuickJS:
                    // auto-close the iterator unless it has already reported done. Stack below is:
                    // [iter, next]. Pop next method, then close iterator.
                    boolean iteratorDone = virtualMachine.valueStack.stack[--virtualMachine.valueStack.stackTop] == IteratorOpcodes.ITERATOR_DONE;
                    int iteratorIndex = virtualMachine.valueStack.stackTop - 1;
                    if (iteratorIndex >= frame.frameStackBase) {
                        JSValue iteratorValue = (JSValue) virtualMachine.valueStack.stack[iteratorIndex];
                        virtualMachine.valueStack.stackTop--; // pop iter
                        if (!iteratorDone) {
                            // FOR_OF_START stores only an object here: GetIterator rejects anything else.
                            JSObject iteratorObject = (JSObject) iteratorValue;
                            // A throw completion keeps its exception whatever the close does. A return
                            // completion is replaced by a close that fails, and that failure is an
                            // ordinary exception the catch handlers below may take.
                            if (catchOffset.isAsyncIteratorCloseMarker() && virtualMachine.awaitSuspensionEnabled
                                    && virtualMachine.activeGeneratorState != null) {
                                JSPromise continuation = closeAsyncIterator(frame, iteratorObject, exception);
                                if (continuation != null) {
                                    virtualMachine.awaitSuspensionPromise = continuation;
                                    frame.sp = virtualMachine.valueStack.stackTop;
                                    virtualMachine.saveActiveGeneratorSuspendedExecutionState(frame, frame.pc,
                                            virtualMachine.valueStack.stack, frame.sp, frame.frameStackBase);
                                    virtualMachine.requestOpcodeReturnFromExecute(frame, JSUndefined.INSTANCE);
                                    return PendingExceptionAction.RETURN;
                                }
                            } else {
                                autoCloseIterator(frame, iteratorObject, exception != GENERATOR_RETURN_SIGNAL);
                            }
                            if (virtualMachine.pendingException != null) {
                                exception = virtualMachine.pendingException;
                                virtualMachine.pendingException = null;
                                virtualMachine.context.clearPendingException();
                            }
                        }
                    }
                    continue;
                }
                // A return completion runs finally blocks only; an exception a finally block throws
                // is not the return signal, so it replaces the return and every handler sees it.
                if (exception == GENERATOR_RETURN_SIGNAL && !catchOffset.isFinally()) {
                    continue;
                }
                virtualMachine.valueStack.pushStackValue(exception);
                frame.pc = catchOffset.offset();
                foundHandler = true;
                if (frame.isStrictCode()) {
                    // Strict code of a sloppy function is part of an expression, which has no handlers.
                    frame.setStrictCode(false);
                }
                virtualMachine.context.clearPendingException();
                break;
            }
        }
        frame.sp = virtualMachine.valueStack.stackTop;

        if (foundHandler) {
            return PendingExceptionAction.CONTINUE;
        }

        if (exception == GENERATOR_RETURN_SIGNAL) {
            virtualMachine.finalizeExecuteReturn(frame);
            virtualMachine.context.clearPendingException();
            frame.returnValue = virtualMachine.generatorReturnValue;
            return PendingExceptionAction.RETURN;
        }

        virtualMachine.finalizeExecuteReturn(frame);
        throw describe(virtualMachine, exception);
    }
}
