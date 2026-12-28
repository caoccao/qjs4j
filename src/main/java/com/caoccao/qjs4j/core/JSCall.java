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

import com.caoccao.qjs4j.core.property.PrototypeWalk;
import com.caoccao.qjs4j.core.proxy.JSReflectObject;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.function.InstancePlan;
import com.caoccao.qjs4j.vm.opcode.CallOpcodes;

/** The ECMAScript Call operation, including callable proxies. */
public final class JSCall {
    /** How much of each end an error message shows of a symbol's description that is too long for it. */
    private static final int DESCRIPTION_PART = 56;
    /** How long the description of a symbol can be for an error message to show all of it. */
    private static final int MAX_DESCRIPTION = 128;
    /** How many characters of a string an error message shows that names the string as something not callable. */
    private static final int MAX_STRING_IN_ERROR = 100;

    private JSCall() {
    }

    public static JSValue[] argumentsFromArrayLike(JSContext context, JSValue arrayArg) {
        if (!(arrayArg instanceof JSObject arrayLike)) {
            return context.rejectTypeError("CreateListFromArrayLike called on non-object");
        }

        JSValue lengthValue = arrayLike.get(JSPropertyKey.LENGTH);
        if (context.hasPendingException()) {
            return null;
        }

        long length = JSTypeConversions.toLength(context, lengthValue);
        if (context.hasPendingException()) {
            return null;
        }
        if (length > Integer.MAX_VALUE) {
            return context.rejectRangeError("too many arguments in function call");
        }

        JSValue[] callArgs = new JSValue[(int) length];
        for (int i = 0; i < callArgs.length; i++) {
            JSValue argumentValue = arrayLike.get(JSPropertyKey.fromIndex(i));
            if (context.hasPendingException()) {
                return null;
            }
            callArgs[i] = argumentValue;
        }
        return callArgs;
    }

    public static JSValue call(JSContext context, JSValue callable, JSValue thisArg) {
        return call(context, callable, thisArg, JSValue.NO_ARGS);
    }

    public static JSValue call(JSContext context, JSValue callable, JSValue thisArg, JSValue... args) {
        if (callable instanceof JSProxy proxy) {
            return proxy.apply(context, thisArg, args);
        }
        if (callable instanceof JSNativeFunction function) {
            // It hides the script from what it calls as if the script had called it directly.
            VirtualMachine virtualMachine = context.getVirtualMachine();
            StackFrame caller = virtualMachine.enterNative(function);
            try {
                return function.call(context, thisArg, args);
            } finally {
                virtualMachine.nativeCallFrame = caller;
            }
        }
        if (callable instanceof JSFunction function) {
            return function.call(context, thisArg, args);
        }
        return throwNotFunction(context, callable);
    }

    public static JSValue callConstructor(JSContext context, JSContext constructorContext, JSFunction function,
            JSValue constructThis, JSValue[] args, JSValue newTarget) {
        JSValue savedNewTarget = context.getConstructorNewTarget();
        JSValue savedConstructorContextNewTarget = null;
        JSValue savedNativeNewTarget = constructorContext.getNativeConstructorNewTarget();
        // Script reads new.target from its frame. A native function it calls is not being constructed.
        JSValue nativeNewTarget = function instanceof JSNativeFunction ? newTarget : null;
        context.setConstructorNewTarget(nativeNewTarget);
        if (constructorContext != context) {
            savedConstructorContextNewTarget = constructorContext.getConstructorNewTarget();
            constructorContext.setConstructorNewTarget(nativeNewTarget);
        }
        constructorContext.setNativeConstructorNewTarget(nativeNewTarget);
        JSValue result;
        try {
            if (function instanceof JSNativeFunction nativeFunction) {
                result = nativeFunction.construct(context, constructThis, args);
            } else if (function instanceof JSBytecodeFunction bytecodeFunction) {
                result = constructorContext.getVirtualMachine().execute(bytecodeFunction, constructThis, args,
                        newTarget);
            } else {
                result = function.call(constructorContext, constructThis, args);
            }
            if (constructorContext != context && constructorContext.hasPendingException()) {
                context.setPendingException(constructorContext.getPendingException());
                constructorContext.clearPendingException();
            }
        } finally {
            context.setConstructorNewTarget(savedNewTarget);
            constructorContext.setNativeConstructorNewTarget(savedNativeNewTarget);
            if (constructorContext != context) {
                constructorContext.setConstructorNewTarget(savedConstructorContextNewTarget);
            }
        }
        return result;
    }

    /**
     * [[Call]] of a proxy or a bound function. Both go on to their target, which can be one of them again, any number
     * of times: this is a loop because a script can nest them deeper than the Java stack.
     *
     * @param context
     *            the context of the running code; null to have a proxy find it
     * @param callable
     *            the proxy or the bound function
     * @param thisArg
     *            the {@code this} of the call
     * @param args
     *            the arguments
     * @return the result; null, or any value, with an exception pending
     */
    static JSValue callThroughTargets(JSContext context, JSObject callable, JSValue thisArg, JSValue[] args) {
        JSContext runningContext = context;
        JSValue target = callable;
        while (true) {
            if (target instanceof JSBoundFunction boundFunction) {
                args = boundFunction.prependBoundArgs(args);
                thisArg = boundFunction.getBoundThis();
                target = boundFunction.getTarget();
            } else if (target instanceof JSProxy proxy) {
                runningContext = proxy.resolveExecutionContext(runningContext);
                if (!proxy.isCallable()) {
                    return throwNotFunction(runningContext, proxy);
                }
                JSValue trap = proxy.getCallTrap(runningContext, "apply");
                if (runningContext.hasPendingException()) {
                    return null;
                }
                if (trap != null) {
                    return proxy.callApplyTrap(runningContext, trap, thisArg, args);
                }
                target = proxy.getTarget();
            } else {
                return call(runningContext, target, thisArg, args);
            }
        }
    }

    /**
     * What [[Construct]] of a derived constructor returns once its body has completed without an error.
     *
     * @param context
     *            the realm that runs the caller
     * @param result
     *            what the body returned
     * @param instance
     *            the constructor's {@code this}, which is no object before {@code super()} has returned
     * @return the new object, or the error of the exception thrown
     */
    public static JSValue completeDerivedConstruct(JSContext context, JSValue result, JSValue instance) {
        if (result instanceof JSObject) {
            return result;
        }
        if (!(result instanceof JSUndefined)) {
            return context.throwTypeError("Derived constructors may only return object or undefined");
        }
        if (instance instanceof JSObject) {
            return instance;
        }
        return context.throwReferenceError(
                "Must call super constructor in derived class before accessing 'this' or returning from derived constructor");
    }

    public static JSValue constructOrdinary(JSContext context, JSFunction function, JSValue[] args, JSValue newTarget) {
        JSContext constructorContext = function.getRealmContext() != null ? function.getRealmContext() : context;
        if (function instanceof JSBytecodeFunction bytecode) {
            JSObject instance = InstancePlan.tryConstruct(context.getVirtualMachine(), bytecode, newTarget, args, 0,
                    args.length);
            if (instance != null) {
                return instance;
            }
            // A derived constructor enters with uninitialized this. Only the base constructor reached by super()
            // reads new.target.prototype, which can run a proxy trap or throw.
            if (bytecode.isDerivedConstructor()) {
                JSValue result = callConstructor(context, constructorContext, function, JSUndefined.INSTANCE, args,
                        newTarget);
                if (context.hasPendingException()) {
                    return context.getPendingException();
                }
                return completeDerivedConstruct(context, result,
                        constructorContext.getVirtualMachine().getLastConstructorThisArg());
            }
        }

        if (function instanceof JSNativeFunction nativeFunction && nativeFunction.isSelfConstructing()) {
            JSValue result = callConstructor(context, constructorContext, function, JSUndefined.INSTANCE, args,
                    newTarget);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
            return result instanceof JSObject
                    ? result
                    : context.throwTypeError(function.getName() + " constructor must return an object");
        }

        JSObject prototypeSource = newTarget instanceof JSObject targetObject ? targetObject : function;
        JSObject prototype = context.getPrototypeFromConstructor(prototypeSource,
                context.getIntrinsicDefaultPrototypeName(function));
        if (context.hasPendingException()) {
            return context.getPendingException();
        }
        JSObject receiver = new JSObject(context, prototype);
        JSValue result = callConstructor(context, constructorContext, function, receiver, args, newTarget);
        if (context.hasPendingException()) {
            return context.getPendingException();
        }
        return result instanceof JSObject ? result : receiver;
    }

    /**
     * [[Construct]] of a proxy or a bound function, which goes on to the target as
     * {@link #callThroughTargets(JSContext, JSObject, JSValue, JSValue[])} does.
     *
     * @param context
     *            the context of the running code
     * @param constructor
     *            the proxy or the bound function
     * @param args
     *            the arguments
     * @param newTarget
     *            the {@code new.target}
     * @return the new object; null, or any value, with an exception pending
     */
    public static JSValue constructThroughTargets(JSContext context, JSObject constructor, JSValue[] args,
            JSValue newTarget) {
        JSValue target = constructor;
        while (true) {
            if (target instanceof JSBoundFunction boundFunction) {
                if (!boundFunction.isConstructor()) {
                    return throwNotConstructor(context, boundFunction);
                }
                args = boundFunction.prependBoundArgs(args);
                if (newTarget == target) {
                    newTarget = boundFunction.getTarget();
                }
                target = boundFunction.getTarget();
            } else if (target instanceof JSProxy proxy) {
                if (!proxy.isConstructor()) {
                    return throwNotConstructor(context, proxy);
                }
                JSValue trap = proxy.getCallTrap(context, "construct");
                if (context.hasPendingException()) {
                    return null;
                }
                if (trap != null) {
                    return proxy.callConstructTrap(context, trap, args, newTarget);
                }
                target = proxy.getTarget();
            } else {
                return JSReflectObject.constructWithNewTarget(context, target, args, newTarget);
            }
        }
    }

    /**
     * Name an error the way V8 does without running script: by the {@code name} and {@code message} data properties of
     * an error, or of an object whose {@code toString} is the intrinsic {@code Error.prototype.toString}. A function a
     * script assigned to {@code Error.prototype.toString} does not make an object an error here, as in V8.
     *
     * @param object
     *            the object
     * @return {@code name: message}, or either alone when the other is empty; null when the object is not one
     */
    private static String describeError(JSObject object) {
        if (!(object instanceof JSError)) {
            JSContext objectContext = object.getContext();
            if (objectContext == null || !objectContext
                    .isErrorToStringIntrinsic(object.findDataPropertyForDiagnostics(JSPropertyKey.TO_STRING))) {
                return null;
            }
        }
        String name = object.findDataPropertyForDiagnostics(JSPropertyKey.NAME) instanceof JSString string
                ? string.value()
                : "";
        String message = object.findDataPropertyForDiagnostics(JSPropertyKey.MESSAGE) instanceof JSString string
                ? string.value()
                : "";
        if (name.isEmpty()) {
            return message;
        }
        return message.isEmpty() ? name : name + ": " + message;
    }

    /**
     * Name a value that is not callable the way V8 does when no call expression in the source names it, as when a
     * built-in calls a method it read: the value's type, then the value itself for a primitive that has one —
     * {@code number 1}, {@code string "x"}, {@code object null}, {@code undefined}, {@code object}. Nothing is called.
     *
     * @param value
     *            the value
     * @return its description
     */
    public static String describeNonCallable(JSValue value) {
        String type = JSTypeChecking.typeof(value);
        if (value instanceof JSString string) {
            String text = string.value();
            return type + " \""
                    + (text.length() > MAX_STRING_IN_ERROR ? text.substring(0, MAX_STRING_IN_ERROR) + "<...>" : text)
                    + "\"";
        }
        if (value instanceof JSNull) {
            return type + " null";
        }
        if (value instanceof JSBoolean || value instanceof JSNumber) {
            return type + " " + JSTypeConversions.toJavaString(null, value);
        }
        return type;
    }

    /** V8's TypeError for {@code Function.prototype.apply} of a value that is not callable. */
    public static String describeNotApplicable(JSValue value) {
        return "Function.prototype.apply was called on " + describeValue(value) + ", which is "
                + (value.isNullOrUndefined()
                        ? value
                        : value instanceof JSObject ? "an object" : "a " + JSTypeChecking.typeof(value))
                + " and not a function";
    }

    /**
     * V8's TypeError for a value that should be called but is not callable; see
     * {@link #throwNotFunction(JSContext, JSValue)}.
     */
    public static String describeNotFunction(JSContext context, JSValue value) {
        String message = CallOpcodes.describeFailedCall(context.getVirtualMachine());
        return message != null ? message : describeNonCallable(value) + " is not a function";
    }

    /**
     * Name a proxy the way V8 does without running script: by its target's source text, error description or
     * constructor, and otherwise as an object, whatever the target's tag; a revoked proxy, which has no target, as
     * {@code null}.
     *
     * @param proxy
     *            the proxy
     * @return its description
     */
    private static String describeProxy(JSProxy proxy) {
        JSValue target = proxy;
        while (target instanceof JSProxy targetProxy) {
            if (targetProxy.isRevoked()) {
                return "null";
            }
            target = targetProxy.getTarget();
        }
        if (target instanceof JSFunction function) {
            return function.getObjectDescriptionForError(true);
        }
        if (target instanceof JSObject object) {
            String description = describeError(object);
            if (description == null) {
                description = object.getConstructorDescriptionForDiagnostics();
            }
            if (description != null) {
                return description;
            }
        }
        return "[object Object]";
    }

    /**
     * Name a value in an error message the way V8 does without running script: an error as {@code name: message};
     * another object by its description, {@code #<Object>} or {@code [object Array]}; a proxy as its target, or as an
     * object; a primitive by its string, {@code Symbol(s)} for a symbol.
     *
     * @param value
     *            the value
     * @return its description
     */
    public static String describeValue(JSValue value) {
        if (value instanceof JSProxy proxy) {
            return describeProxy(proxy);
        }
        if (value instanceof JSObject object) {
            String error = describeError(object);
            return error != null ? error : object.getObjectDescriptionForError(true);
        }
        if (value instanceof JSSymbol symbol) {
            String description = symbol.getDescription();
            return description == null || description.length() <= MAX_DESCRIPTION
                    ? symbol.toString()
                    : "Symbol(" + description.substring(0, DESCRIPTION_PART) + "...<omitted>..."
                            + description.substring(description.length() - DESCRIPTION_PART) + ")";
        }
        return JSTypeConversions.toJavaString(null, value);
    }

    /**
     * InstanceofOperator (ES2024 13.10.2).
     *
     * @param context
     *            the context of the running code
     * @param value
     *            the value to test
     * @param target
     *            the value on the right-hand side
     * @return whether the target takes the value for an instance; false with an exception pending when the test failed
     */
    public static boolean instanceOf(JSContext context, JSValue value, JSValue target) {
        if (!(target instanceof JSObject constructor)) {
            context.throwTypeError("Right-hand side of 'instanceof' is not an object");
            return false;
        }
        JSValue method = constructor.get(JSPropertyKey.SYMBOL_HAS_INSTANCE);
        if (context.hasPendingException()) {
            return false;
        }
        if (!JSTypeChecking.isNullish(method)) {
            JSValue result = call(context, method, target, value);
            return !context.hasPendingException() && JSTypeConversions.toBoolean(result) == JSBoolean.TRUE;
        }
        if (!JSTypeChecking.isCallable(target)) {
            context.throwTypeError("Right-hand side of 'instanceof' is not callable");
            return false;
        }
        return ordinaryHasInstance(context, target, value);
    }

    /**
     * The prototype for the object that the running built-in constructor creates: GetPrototypeFromConstructor for
     * new.target, which can run script, or the realm's intrinsic prototype for a call without {@code new}.
     *
     * @param context
     *            the realm of the constructor
     * @param intrinsicName
     *            the name of the intrinsic constructor whose prototype is the default, such as {@code Map} or
     *            {@code Intl.Locale}
     * @return the prototype, or null with an exception pending
     */
    public static JSObject newTargetPrototype(JSContext context, String intrinsicName) {
        return context.getNativeConstructorNewTarget() instanceof JSObject newTarget
                ? context.getPrototypeFromConstructor(newTarget, intrinsicName)
                : context.getIntrinsicPrototypeByName(intrinsicName);
    }

    /**
     * OrdinaryHasInstance (ES2024 7.3.21), what {@code Function.prototype[Symbol.hasInstance]} does.
     *
     * @param context
     *            the context of the running code
     * @param constructor
     *            the constructor
     * @param value
     *            the value to test
     * @return whether the constructor's prototype is in the value's prototype chain; false with an exception pending
     *         when the test failed
     */
    public static boolean ordinaryHasInstance(JSContext context, JSValue constructor, JSValue value) {
        if (constructor instanceof JSBoundFunction boundFunction) {
            // The target can have a method of its own that decides.
            return instanceOf(context, value, boundFunction.getTarget());
        }
        if (!(constructor instanceof JSObject function) || !JSTypeChecking.isCallable(function)
                || !(value instanceof JSObject object)) {
            return false;
        }
        JSValue prototype = function.get(JSPropertyKey.PROTOTYPE);
        if (context.hasPendingException()) {
            return false;
        }
        if (!(prototype instanceof JSObject)) {
            context.throwTypeError(
                    "Function has non-object prototype '" + describeValue(prototype) + "' in instanceof check");
            return false;
        }
        PrototypeWalk walk = new PrototypeWalk(context);
        for (JSObject link = walk.next(object); link != null; link = walk.next(link)) {
            if (link == prototype) {
                return true;
            }
        }
        return false;
    }

    /** Leave V8's TypeError for a {@code Symbol.species} that is not a constructor. The result is null. */
    public static JSValue rejectSpecies(JSContext context) {
        return context.rejectTypeError("object.constructor[Symbol.species] is not a constructor");
    }

    /**
     * SpeciesConstructor (ES2024 7.3.22).
     *
     * @param context
     *            the context of the running code
     * @param object
     *            the object whose {@code constructor} decides
     * @param defaultConstructor
     *            what to return when it names no other constructor
     * @return the constructor; null with an exception pending
     */
    public static JSValue speciesConstructor(JSContext context, JSObject object, JSValue defaultConstructor) {
        JSValue constructor = object.get(JSPropertyKey.CONSTRUCTOR);
        if (context.hasPendingException()) {
            return null;
        }
        if (constructor instanceof JSUndefined) {
            return defaultConstructor;
        }
        if (!(constructor instanceof JSObject constructorObject)) {
            return context.rejectTypeError("The .constructor property is not an object");
        }
        JSValue species = constructorObject.get(JSPropertyKey.SYMBOL_SPECIES);
        if (context.hasPendingException()) {
            return null;
        }
        if (JSTypeChecking.isNullish(species)) {
            return defaultConstructor;
        }
        return JSTypeChecking.isConstructor(species) ? species : rejectSpecies(context);
    }

    /** Throw V8's TypeError for a value that should be constructed but is not a constructor. */
    public static JSValue throwNotConstructor(JSContext context, JSValue value) {
        return context.throwTypeError(describeValue(value) + " is not a constructor");
    }

    /**
     * Throw V8's TypeError for a value that should be called but is not callable. It names what the script calls or
     * iterates, or the value when a native function calls it.
     */
    public static JSValue throwNotFunction(JSContext context, JSValue value) {
        return context.throwTypeError(describeNotFunction(context, value));
    }
}
