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
import com.caoccao.qjs4j.builtins.number.MathObject;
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

    @Override
    public int getLength() {
        return length;
    }

    @Override
    public String getName() {
        return name;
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
        if (!isArrayPush() || getRealmContext() != context || requiresNew || getConstructorType() != null
                || context.hasPendingException() || !array.canAppendDense()) {
            return null;
        }
        context.getVirtualMachine().checkExecutionInterrupt();
        return array.appendDense(value);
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
     * Call a pure unary Math built-in with an already numeric argument. Return null if the caller must perform a full
     * native call, including any realm switch or constructor checks.
     */
    public JSNumber tryCallNumber(JSContext context, JSNumber argument) {
        if (callback instanceof MathObject.Unary operation && getRealmContext() == context && !requiresNew
                && getConstructorType() == null) {
            context.getVirtualMachine().checkExecutionInterrupt();
            return operation.apply(argument.value());
        }
        return null;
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
}
