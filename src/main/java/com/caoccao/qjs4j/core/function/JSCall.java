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

package com.caoccao.qjs4j.core.function;

import com.caoccao.qjs4j.core.JSBoolean;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSNull;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSSymbol;
import com.caoccao.qjs4j.core.JSTypeChecking;
import com.caoccao.qjs4j.core.JSTypeConversions;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.error.JSError;
import com.caoccao.qjs4j.core.property.PropertyKey;
import com.caoccao.qjs4j.core.proxy.JSProxy;

/** The ECMAScript Call operation, including callable proxies. */
public final class JSCall {
    private JSCall() {
    }

    public static JSValue[] argumentsFromArrayLike(JSContext context, JSValue arrayArg) {
        if (!(arrayArg instanceof JSObject arrayLike)) {
            return context.rejectTypeError("CreateListFromArrayLike called on non-object");
        }

        JSValue lengthValue = arrayLike.get(PropertyKey.LENGTH);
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
            JSValue argumentValue = arrayLike.get(PropertyKey.fromIndex(i));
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
        if (callable instanceof JSFunction function) {
            return function.call(context, thisArg, args);
        }
        return context.throwTypeError(describeNonCallable(callable) + " is not a function");
    }

    public static JSValue callConstructor(JSContext context, JSContext constructorContext, JSFunction function,
            JSValue constructThis, JSValue[] args, JSValue newTarget) {
        JSValue savedNewTarget = context.getConstructorNewTarget();
        JSValue savedConstructorContextNewTarget = null;
        JSValue savedNativeConstructorContextNewTarget = null;
        context.setConstructorNewTarget(newTarget);
        if (constructorContext != context) {
            savedConstructorContextNewTarget = constructorContext.getConstructorNewTarget();
            constructorContext.setConstructorNewTarget(newTarget);
        }
        JSValue result;
        try {
            if (function instanceof JSNativeFunction nativeFunc) {
                savedNativeConstructorContextNewTarget = constructorContext.getNativeConstructorNewTarget();
                constructorContext.setNativeConstructorNewTarget(newTarget);
                result = nativeFunc.call(context, constructThis, args);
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
            if (function instanceof JSNativeFunction) {
                constructorContext.setNativeConstructorNewTarget(savedNativeConstructorContextNewTarget);
            }
            if (constructorContext != context) {
                constructorContext.setConstructorNewTarget(savedConstructorContextNewTarget);
            }
        }
        return result;
    }

    public static JSValue constructOrdinary(JSContext context, JSFunction function, JSValue[] args, JSValue newTarget) {
        JSObject thisObject = new JSObject(context);
        JSObject prototypeSource = newTarget instanceof JSObject targetObject ? targetObject : function;
        JSObject prototype = context.getPrototypeFromConstructor(prototypeSource,
                context.getIntrinsicDefaultPrototypeName(function));
        if (context.hasPendingException()) {
            return context.getPendingException();
        }
        if (prototype != null) {
            thisObject.setPrototype(prototype);
        }

        // Check if this is a derived constructor
        boolean isDerived = function instanceof JSBytecodeFunction bcFunc && bcFunc.isDerivedConstructor();
        // For derived constructors, use JSUndefined as initial this
        // (this must be initialized by super() call)
        JSValue constructThis = isDerived ? JSUndefined.INSTANCE : thisObject;

        JSContext constructorContext = function.getRealmContext() != null ? function.getRealmContext() : context;
        JSValue result = callConstructor(context, constructorContext, function, constructThis, args, newTarget);

        if (context.hasPendingException()) {
            return context.getPendingException();
        }
        if (result instanceof JSObject) {
            return result;
        }
        if (isDerived) {
            if (!(result instanceof JSUndefined)) {
                return context.throwTypeError("Derived constructors may only return object or undefined");
            }
            // Use lastConstructorThisArg saved by RETURN/RETURN_UNDEF before frame was popped
            JSValue finalThis = constructorContext.getVirtualMachine().getLastConstructorThisArg();
            if (finalThis instanceof JSObject) {
                return finalThis;
            }
            return context.throwReferenceError(
                    "Must call super constructor in derived class before accessing 'this' or returning from derived constructor");
        }
        return thisObject;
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
                    .isErrorToStringIntrinsic(object.findDataPropertyForDiagnostics(PropertyKey.TO_STRING))) {
                return null;
            }
        }
        String name = object.findDataPropertyForDiagnostics(PropertyKey.NAME) instanceof JSString string
                ? string.value()
                : "";
        String message = object.findDataPropertyForDiagnostics(PropertyKey.MESSAGE) instanceof JSString string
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
            return type + " \"" + string.value() + "\"";
        }
        if (value instanceof JSNull) {
            return type + " null";
        }
        if (value instanceof JSBoolean || value instanceof JSNumber) {
            return type + " " + JSTypeConversions.toJavaString(null, value);
        }
        return type;
    }

    /**
     * Name a proxy the way V8 does without running script: by its target's error description or constructor, and
     * otherwise as an object, whatever the target's tag; a revoked proxy, which has no target, as {@code null}.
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
            return symbol.toString();
        }
        return JSTypeConversions.toJavaString(null, value);
    }
}
