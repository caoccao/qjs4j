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

package com.caoccao.qjs4j.core;

import com.caoccao.qjs4j.core.function.JSConstructorType;
import com.caoccao.qjs4j.core.iterator.CollectionIteration;
import com.caoccao.qjs4j.exceptions.JSException;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import com.caoccao.qjs4j.exceptions.JSVirtualMachineException;
import com.caoccao.qjs4j.vm.loop.BuiltinCode;

/**
 * Represents a native (Java-implemented) JavaScript function.
 */
public final class JSNativeFunction extends JSFunction {
    /** Whether a class of callbacks belongs to the engine. A host can be in the same archive under other names. */
    private static final ClassValue<Boolean> ENGINE_CALLBACKS = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            String packageName = JSNativeFunction.class.getPackageName();
            return type.getProtectionDomain() == JSNativeFunction.class.getProtectionDomain()
                    && type.getName().startsWith(packageName.substring(0, packageName.lastIndexOf('.') + 1));
        }
    };
    public static final String NAME = JSFunction.NAME;
    /** The answer of {@link #belongsToHost()}, or null before the first question. */
    private Boolean belongsToHost;
    private final JSNativeCallback callback;
    /** Whether the functions this one calls report its caller as theirs; see {@link #isCallerTransparent()}. */
    private boolean callerTransparent;
    /** What the function does as code for a plan, or null. */
    private final BuiltinCode code;
    private final CallingConvention convention;
    private final boolean isConstructor;
    private final int length;
    private final String name;
    private final boolean requiresNew;
    /** Whether [[Construct]] leaves the object to the callback; see {@link #markSelfConstructing()}. */
    private boolean selfConstructing;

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
        if (callback instanceof JSNativeCallback.Traversing traversing) {
            this.callback = traversing.callback();
            code = traversing.code();
        } else {
            this.callback = callback;
            code = null;
        }
        convention = callback.convention();
        this.isConstructor = isConstructor;
        this.requiresNew = requiresNew;

        initializeNameAndLength(new JSString(name == null ? "" : name), JSNumber.of(length));

        // Native functions have a prototype property only if they are constructors
        if (isConstructor) {
            initializeConstructorPrototype(JSPropertyDescriptor.DataState.ConfigurableWritable);
        }
    }

    /** Whether the host has written the function. It can evaluate code with the variables of the caller. */
    public boolean belongsToHost() {
        if (belongsToHost == null) {
            belongsToHost = !ENGINE_CALLBACKS.get(callback.getClass());
        }
        return belongsToHost;
    }

    /**
     * The [[Call]] of this function, which constructs nothing even when a native constructor makes it, as one calls its
     * executor, an iterator's methods or a conversion method: the callback sees no new.target.
     * <p>
     * A callback that uses up the Java stack leaves a RangeError like any other, so that a native caller closes its
     * iterator or rejects its promise.
     */
    @Override
    public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
        if (requiresNew) {
            return throwMissingNew(context);
        }
        try {
            JSContext realm = getRealmContext();
            if (realm == context && realm.getConstructorNewTarget() == null) {
                checkExecutionInterrupt(context);
                return callback.call(context, thisArg, args);
            }
            return callWithoutNewTarget(realm, context, thisArg, args);
        } catch (StackOverflowError e) {
            return context.throwStackOverflow(e, false);
        }
    }

    /** Call from another realm or from a native constructor, whose new.target is set aside for the call. */
    private JSValue callWithoutNewTarget(JSContext realm, JSContext context, JSValue thisArg, JSValue[] args) {
        if (realm == null) {
            return callInRealm(context, null, callback, thisArg, args);
        }
        JSValue newTarget = realm.getConstructorNewTarget();
        JSValue nativeNewTarget = realm.getNativeConstructorNewTarget();
        realm.setConstructorNewTarget(null);
        realm.setNativeConstructorNewTarget(null);
        try {
            return callInRealm(context, realm, callback, thisArg, args);
        } finally {
            realm.setConstructorNewTarget(newTarget);
            realm.setNativeConstructorNewTarget(nativeNewTarget);
        }
    }

    /** Recheck a bound direct callback after an operation that can run script. */
    public boolean canCallDirect(JSContext context) {
        return getRealmContext() == context && !requiresNew && !context.hasPendingException();
    }

    /** A decoded loop also guards the receiver and checks for interruption at each native entry. */
    public boolean canCallDirect(JSContext context, JSNativeCallback expected) {
        return callback == expected && canCallDirect(context);
    }

    /**
     * Check for an interrupt before a call, which an evaluation can be waiting for, as for one that settles a promise.
     */
    private void checkExecutionInterrupt(JSContext context) {
        try {
            context.getVirtualMachine().checkExecutionInterrupt();
        } catch (JSTerminationException interrupt) {
            PendingEvaluation evaluation = getPendingEvaluation();
            if (evaluation != null) {
                evaluation.interrupt();
            }
            throw interrupt;
        }
    }

    /**
     * Run the callback as this function's [[Construct]]. {@link JSCall#callConstructor} has set the realm's new.target.
     */
    JSValue construct(JSContext context, JSValue thisArg, JSValue[] args) {
        try {
            return callInRealm(context, getRealmContext(), callback, thisArg, args);
        } catch (StackOverflowError e) {
            return context.throwStackOverflow(e, false);
        }
    }

    /** What the function does. Code that calls it itself has to check with {@link #canCallDirect} first. */
    public JSNativeCallback getCallback() {
        return callback;
    }

    public CallingConvention getCallingConvention() {
        return convention;
    }

    /** What a call of the function does as code for a plan, or null. Check the live function on each entry. */
    public BuiltinCode getCode(JSContext context) {
        return code != null && canCallDirect(context) ? code : null;
    }

    /** Check the live function on each entry, even on a property cache hit. */
    public JSNativeCallback.Direct getDirectCallback(JSContext context) {
        if (convention == CallingConvention.CALLBACK || convention == CallingConvention.FORWARD) {
            return null;
        }
        return callback instanceof JSNativeCallback.Direct direct && canCallDirect(context) ? direct : null;
    }

    /** What the iterator that a call of the function returns goes through, or null. Check the live function. */
    public CollectionIteration getIteration(JSContext context) {
        return callback instanceof JSNativeCallback.Iterating iterating && canCallDirect(context)
                ? iterating.iteration()
                : null;
    }

    @Override
    public int getLength() {
        return length;
    }

    @Override
    public String getName() {
        return name;
    }

    /** The callback, when a caller can repeat a call it has already made. Check the live function on each entry. */
    public JSNativeCallback.Pure getPureCallback(JSContext context) {
        return getPureCallback(context, JSNativeCallback.Contract.PURE);
    }

    /** The callback, when a caller can run it ahead that keeps to the contract. */
    public JSNativeCallback.Pure getPureCallback(JSContext context, JSNativeCallback.Contract contract) {
        return getDirectCallback(context) instanceof JSNativeCallback.Pure pure && pure.contract() == contract
                ? pure
                : null;
    }

    /** What {@code new} does with this constructor and arguments that convert without running script, or null. */
    public JSNativeCallback.Pure getPureConstructor(JSContext context) {
        JSConstructorType type = getConstructorType();
        return type != null && getRealmContext() == context && !context.hasPendingException()
                ? type.getPureConstructor()
                : null;
    }

    @Override
    protected boolean hasOrdinaryNamedProperties() {
        return true;
    }

    /**
     * Whether a function this one calls sees its caller through it, for the legacy {@code caller} accessor: true for
     * the built-ins that only forward a call, such as {@code Function.prototype.call} and an indirect {@code eval}, and
     * for those that V8 has implemented in C++, such as {@code JSON.parse}. They leave no JavaScript frame there. Any
     * other native function is the caller's boundary, and the function it calls has no caller.
     *
     * @return true when transparent
     */
    public boolean isCallerTransparent() {
        return callerTransparent;
    }

    public boolean isConstructor() {
        return isConstructor;
    }

    /** Whether the callback creates the object that {@code new} returns; see {@link #markSelfConstructing()}. */
    boolean isSelfConstructing() {
        return selfConstructing;
    }

    public void markCallerTransparent() {
        callerTransparent = true;
    }

    /**
     * Mark a constructor whose callback creates the object itself, with the {@linkplain JSCall#newTargetPrototype
     * prototype of new.target}, which it reads at the point of its algorithm that does. {@code new} gives the callback
     * no object as {@code this} then, for which it would have to read the prototype a second time.
     */
    public void markSelfConstructing() {
        selfConstructing = true;
    }

    public boolean requiresNew() {
        return requiresNew;
    }

    @Override
    public void setConstructorType(JSConstructorType type) {
        super.setConstructorType(type);
        callerTransparent |= type != null && !type.hidesCaller();
    }

    /**
     * Throw the TypeError for a call of a constructor that needs {@code new}. The error belongs to this function's
     * realm, and is pending in the caller's context, where a caller of another realm looks for it.
     *
     * @param context
     *            the caller's context
     * @return the error
     */
    public JSValue throwMissingNew(JSContext context) {
        JSContext realm = getRealmContext() != null ? getRealmContext() : context;
        String constructorName = name != null ? name : "constructor";
        JSValue error = realm.throwTypeError(JSPromise.NAME.equals(constructorName)
                ? "Promise constructor cannot be invoked without 'new'"
                : "Constructor " + constructorName + " requires 'new'");
        if (realm != context) {
            realm.clearPendingException();
            context.setPendingException(error);
        }
        return error;
    }

    @Override
    public String toString() {
        // QuickJS/V8 native function string form is single-line.
        String displayName = (name != null) ? name : "";
        return "function " + displayName + "() { [native code] }";
    }

    /** Argument evaluation is complete. A miss leaves all arguments available for ordinary dispatch. */
    public JSValue tryCallDirect(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
        JSNativeCallback.Direct direct = getDirectCallback(context);
        return direct == null ? null : direct.tryCall(context, receiver, arity, first, second);
    }

    public JSValue tryCallUnary(JSContext context, JSValue receiver, JSValue argument) {
        return tryCallDirect(context, receiver, 1, argument, JSUndefined.INSTANCE);
    }

    /**
     * Create the object of {@code new} with this constructor, when that runs no script.
     *
     * @param arity
     *            the number of arguments supplied, at most two. The operand of a missing argument is undefined.
     * @return null, with nothing changed, to request the ordinary construction
     */
    public JSValue tryConstruct(JSContext context, int arity, JSValue first, JSValue second) {
        JSNativeCallback.Pure constructor = getPureConstructor(context);
        return constructor == null ? null : constructor.evaluate(context, JSUndefined.INSTANCE, arity, first, second);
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
