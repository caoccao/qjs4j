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

package com.caoccao.qjs4j.core;

import com.caoccao.qjs4j.builtins.array.ArrayPrototype;
import com.caoccao.qjs4j.builtins.collection.MapPrototype;
import com.caoccao.qjs4j.builtins.collection.SetPrototype;
import com.caoccao.qjs4j.builtins.date.DateConstructor;
import com.caoccao.qjs4j.builtins.number.MathObject;
import com.caoccao.qjs4j.builtins.object.FunctionPrototype;
import com.caoccao.qjs4j.builtins.text.StringPrototype;
import com.caoccao.qjs4j.exceptions.JSException;
import com.caoccao.qjs4j.exceptions.JSVirtualMachineException;

/**
 * Represents a native (Java-implemented) JavaScript function.
 */
public final class JSNativeFunction extends JSFunction {
    public static final String NAME = JSFunction.NAME;
    private final JSNativeCallback callback;
    /** Whether the functions this one calls report its caller as theirs; see {@link #isCallerTransparent()}. */
    private boolean callerTransparent;
    private final CallingConvention convention;
    private final boolean isConstructor;
    private final int length;
    private final String name;
    private final boolean requiresNew;

    public JSNativeFunction(JSContext context, String name, int length, JSNativeCallback callback) {
        this(context, name, length, callback, false, false);
    }

    public JSNativeFunction(JSContext context, String name, int length, JSNativeCallback callback,
            boolean isConstructor) {
        this(context, name, length, callback, isConstructor, false);
    }

    public JSNativeFunction(JSContext context, String name, int length, JSNativeCallback callback,
            boolean isConstructor, boolean requiresNew) {
        super(context); // Initialize as JSObject
        this.name = name;
        this.length = length;
        this.callback = callback;
        convention = CallingConvention.forCallback(callback);
        this.isConstructor = isConstructor;
        this.requiresNew = requiresNew;

        initializeNameAndLength(name == null ? "" : name, JSNumber.of(length));

        // Native functions have a prototype property only if they are constructors
        if (isConstructor) {
            initializeConstructorPrototype(JSPropertyDescriptor.DataState.ConfigurableWritable);
        }
    }

    @Override
    public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
        if (requiresNew && context.getConstructorNewTarget() == null) {
            String constructorName = name != null ? name : "constructor";
            String errorMessage;
            if (JSPromise.NAME.equals(constructorName)) {
                errorMessage = "Promise constructor cannot be invoked without 'new'";
            } else {
                errorMessage = "Constructor " + constructorName + " requires 'new'";
            }
            return context.throwTypeError(errorMessage);
        }
        return callInRealm(context, getRealmContext(), callback, thisArg, args);
    }

    private boolean canCallDirect(JSContext context) {
        return getRealmContext() == context && !requiresNew && getConstructorType() == null
                && !context.hasPendingException();
    }

    /** A decoded loop also guards the receiver and checks for interruption at each native entry. */
    public boolean canCallDirect(JSContext context, JSNativeCallback expected) {
        return callback == expected && canCallDirect(context);
    }

    public CallingConvention getCallingConvention() {
        return convention;
    }

    @Override
    public int getLength() {
        return length;
    }

    @Override
    public String getName() {
        return name;
    }

    /**
     * Return the pure numeric operation only when the caller can omit native frame and realm setup. The caller must
     * still check for interruption at each invocation.
     */
    public MathObject.Unary getUnaryNumberOperation(JSContext context) {
        return callback instanceof MathObject.Unary operation && canCallDirect(context) ? operation : null;
    }

    @Override
    protected boolean hasOrdinaryNamedProperties() {
        return true;
    }

    /** Whether this is the original push callback, independent of its property name or receiver. */
    public boolean isArrayPush() {
        return callback == ArrayPrototype.PUSH;
    }

    /**
     * Whether a function this one calls sees its caller through it, for the legacy {@code caller} accessor: true for
     * the built-ins that only forward a call, {@code Function.prototype.call} and {@code apply}, {@code Reflect.apply}
     * and an indirect {@code eval}, as in V8. Any other native function is the caller's boundary, and the function it
     * calls has no caller.
     *
     * @return true when transparent
     */
    public boolean isCallerTransparent() {
        return callerTransparent;
    }

    /** A loop can use the UTF-16 code unit directly only for this callback in its own realm. */
    public boolean isCharCodeAt(JSContext context) {
        return callback == StringPrototype.CharacterAt.CODE_UNIT && canCallDirect(context);
    }

    public boolean isConstructor() {
        return isConstructor;
    }

    public void markCallerTransparent() {
        callerTransparent = true;
    }

    public boolean requiresNew() {
        return requiresNew;
    }

    @Override
    public String toString() {
        // QuickJS/V8 native function string form is single-line.
        String displayName = (name != null) ? name : "";
        return "function " + displayName + "() { [native code] }";
    }

    /**
     * A single dense append cannot run script. Leave other callbacks, realms and observable writes to the native call,
     * which supplies the argument array and sets up the caller for any setter or proxy trap.
     */
    public JSNumber tryCallArrayPush(JSContext context, JSArray array, JSValue value) {
        return isArrayPush() && canCallDirect(context) ? array.tryAppendDense(context, value) : null;
    }

    /**
     * The built-in keyed operations neither coerce their operands nor call script. Check the actual callback and
     * receiver before bypassing the native argument array. Return null to leave a miss to the ordinary call.
     */
    public JSValue tryCallCollection(JSContext context, JSValue receiver, JSValue key, JSValue value) {
        // A host-supplied BigInteger can override hashCode or equals and re-enter the VM.
        if (key instanceof JSBigInt || getRealmContext() != context || requiresNew || getConstructorType() != null) {
            return null;
        }
        if (receiver instanceof JSMap map) {
            if (callback == MapPrototype.GET) {
                context.getVirtualMachine().checkExecutionInterrupt();
                return map.mapGet(key);
            }
            if (callback == MapPrototype.SET) {
                context.getVirtualMachine().checkExecutionInterrupt();
                map.mapSet(key, value);
                return map;
            }
            if (callback == MapPrototype.HAS) {
                context.getVirtualMachine().checkExecutionInterrupt();
                return JSBoolean.valueOf(map.mapHas(key));
            }
        } else if (receiver instanceof JSSet set) {
            if (callback == SetPrototype.ADD) {
                context.getVirtualMachine().checkExecutionInterrupt();
                set.setAdd(key);
                return set;
            }
            if (callback == SetPrototype.HAS) {
                context.getVirtualMachine().checkExecutionInterrupt();
                return JSBoolean.valueOf(set.setHas(key));
            }
        }
        return null;
    }

    /**
     * Invoke a built-in using its calling convention. A null result requests the normal native call, with all operands
     * intact. The caller has evaluated every argument, including any the built-in ignores.
     */
    public JSValue tryCallDirect(JSContext context, JSValue receiver, JSValue key, JSValue value) {
        if (convention == CallingConvention.NULLARY) {
            if (!canCallDirect(context)) {
                return null;
            }
            context.getVirtualMachine().checkExecutionInterrupt();
            return context.getVirtualMachine().dateNow();
        }
        if (convention == CallingConvention.DIRECT) {
            return context.hasPendingException() ? null : tryCallCollection(context, receiver, key, value);
        }
        if (convention == CallingConvention.STRING_INDEX && receiver instanceof JSString string
                && key instanceof JSNumber index && canCallDirect(context)) {
            context.getVirtualMachine().checkExecutionInterrupt();
            // The cast truncates toward zero, maps NaN to zero and saturates outside the string's index range.
            return ((StringPrototype.CharacterAt) callback).apply(string.value(), (long) index.value());
        }
        return null;
    }

    /**
     * Call a pure unary Math built-in with an already numeric argument. Return null if the caller must perform a full
     * native call, including any realm switch or constructor checks.
     */
    public JSNumber tryCallNumber(JSContext context, JSNumber argument) {
        MathObject.Unary operation = getUnaryNumberOperation(context);
        if (operation != null) {
            context.getVirtualMachine().checkExecutionInterrupt();
            return operation.apply(argument.value());
        }
        return null;
    }

    /** Single-argument built-ins must decline any operand that might re-enter script. */
    public JSValue tryCallUnary(JSContext context, JSValue receiver, JSValue argument) {
        if (convention != CallingConvention.DIRECT) {
            return tryCallDirect(context, receiver, argument, JSUndefined.INSTANCE);
        }
        if (receiver instanceof JSArray array) {
            return tryCallArrayPush(context, array, argument);
        }
        if (context.hasPendingException()) {
            return null;
        }
        return tryCallCollection(context, receiver, argument, JSUndefined.INSTANCE);
    }

    @Override
    public JSValueType type() {
        return JSValueType.FUNCTION;
    }

    /**
     * Call a native function of another realm than its caller's. The callback runs as that realm's code, so a getter or
     * a proxy trap it reaches leaves its error in that realm's context, where the callback looks for it; the error the
     * callback leaves there is moved to the caller's context. An exception that context held before the call is not the
     * callback's: it is set aside for the call and put back after it.
     */
    private static JSValue callInOtherRealm(JSContext context, JSContext callbackContext, JSNativeCallback callback,
            JSValue thisArg, JSValue[] args) {
        JSRuntime runtime = callbackContext.getRuntime();
        JSContext previousExecutingContext = runtime.getCurrentExecutingContext();
        JSValue earlierException = callbackContext.takePendingException();
        runtime.setCurrentExecutingContext(callbackContext);
        try {
            JSValue result = callback.call(callbackContext, thisArg, args);
            if (callbackContext.hasPendingException()) {
                context.setPendingException(callbackContext.getPendingException());
                callbackContext.clearPendingException();
            }
            return result;
        } catch (JSException | JSVirtualMachineException exception) {
            if (callbackContext.hasPendingException()) {
                context.setPendingException(callbackContext.getPendingException());
                callbackContext.clearPendingException();
            }
            throw exception;
        } finally {
            runtime.setCurrentExecutingContext(previousExecutingContext);
            if (earlierException != null) {
                callbackContext.setPendingException(earlierException);
            }
        }
    }

    public static JSValue callInRealm(JSContext context, JSContext callbackContext, JSNativeCallback callback,
            JSValue thisArg, JSValue[] args) {
        context.getVirtualMachine().checkExecutionInterrupt();
        if (callbackContext != context && callbackContext != null) {
            return callInOtherRealm(context, callbackContext, callback, thisArg, args);
        }
        return callback.call(callbackContext, thisArg, args);
    }

    /** Argument layout for calls from the interpreter. Ordinary callbacks own their argument arrays. */
    public enum CallingConvention {
        CALLBACK,
        DIRECT,
        FORWARD,
        /** Ignore all supplied arguments after their evaluation. */
        NULLARY,
        STRING_INDEX,
        UNARY_NUMBER;

        /** Resolve once from the actual callback so aliases and replacements retain their own calling convention. */
        static CallingConvention forCallback(JSNativeCallback callback) {
            // Group the operation enums behind a single type check when creating an ordinary callback.
            if (callback instanceof Enum<?>) {
                if (callback instanceof MathObject.Unary) {
                    return UNARY_NUMBER;
                }
                if (callback instanceof StringPrototype.CharacterAt) {
                    return STRING_INDEX;
                }
            }
            if (callback == FunctionPrototype.CALL) {
                return FORWARD;
            }
            if (callback == DateConstructor.NOW) {
                return NULLARY;
            }
            if (callback == ArrayPrototype.PUSH || callback == MapPrototype.GET || callback == MapPrototype.HAS
                    || callback == MapPrototype.SET || callback == SetPrototype.ADD || callback == SetPrototype.HAS) {
                return DIRECT;
            }
            return CALLBACK;
        }
    }
}
