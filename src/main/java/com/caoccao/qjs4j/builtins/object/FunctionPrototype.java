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

package com.caoccao.qjs4j.builtins.object;

import com.caoccao.qjs4j.core.*;

/**
 * Implementation of JavaScript Function.prototype methods. Based on ES2020 Function.prototype specification.
 */
public final class FunctionPrototype {
    /** The plan of a loop goes on with the function that this one calls. */
    public static final JSNativeCallback APPLY = FunctionPrototype::apply;
    public static final JSNativeCallback BIND = FunctionPrototype::bind;
    private static final JSString BOUND = new JSString("bound ");
    public static final JSNativeCallback CALL = (JSNativeCallback.Forward) FunctionPrototype::call;

    /**
     * Function.prototype.apply(thisArg, argArray) ES2020 19.2.3.1
     */
    public static JSValue apply(JSContext context, JSValue thisArg, JSValue[] args) {
        // thisArg for apply() is the function itself (or a proxy to a function)
        // Following QuickJS: proxies to functions should work with Function.prototype.apply

        if (!JSTypeChecking.isCallable(thisArg)) {
            return throwNotFunction(context, "apply", thisArg);
        }

        // First argument is the 'this' value for the called function
        JSValue applyThisArg = JSValue.argumentOrUndefined(args, 0);
        JSValue arrayArg = JSValue.argumentOrUndefined(args, 1);
        JSValue[] callArgs = buildArgumentList(context, arrayArg);
        if (callArgs == null) {
            return context.getPendingException();
        }

        return JSCall.call(context, thisArg, applyThisArg, callArgs);
    }

    /**
     * Function.prototype.bind(thisArg, ...args) ES2024 20.2.3.2
     */
    public static JSValue bind(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSObject target) || !JSTypeChecking.isCallable(target)) {
            return context.throwTypeError("Bind must be called on a function");
        }

        // First argument is the 'this' value to bind
        JSValue boundThis = JSValue.argumentOrUndefined(args, 0);

        // Remaining arguments are pre-bound arguments
        int argCount = Math.max(0, args.length - 1);
        JSValue[] boundArgs = new JSValue[argCount];
        if (args.length > 1) {
            System.arraycopy(args, 1, boundArgs, 0, args.length - 1);
        }

        // BoundFunctionCreate comes first, with [[Prototype]] from targetFunction.[[GetPrototypeOf]]().
        JSObject targetPrototype = target.getPrototype();
        if (context.hasPendingException()) {
            return context.getPendingException();
        }

        // Step 5-7: Compute length from target's "length" own property
        // Per spec, read target's "length" property (not use internal getLength())
        // to handle overridden length values including Infinity, NaN, etc.
        double computedLength = 0;
        JSPropertyDescriptor lengthDescriptor = target.getOwnPropertyDescriptor(JSPropertyKey.LENGTH);
        if (context.hasPendingException()) {
            return context.getPendingException();
        }
        if (lengthDescriptor != null) {
            JSValue targetLengthValue = target.get(JSPropertyKey.LENGTH);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
            if (targetLengthValue instanceof JSNumber targetLengthNumber) {
                // ToIntegerOrInfinity truncates towards zero; a negative length and NaN count as zero anyway.
                double targetLength = Math.floor(targetLengthNumber.value());
                computedLength = targetLength > argCount ? targetLength - argCount : 0;
            }
            // If targetLen is not a number, L = 0 (default)
        }

        // Step 12-15: Compute name from target's "name" property
        // Per spec, read target's "name" property (not use internal getName())
        JSValue targetNameValue = target.get(JSPropertyKey.NAME);
        if (context.hasPendingException()) {
            return context.getPendingException();
        }
        JSString boundName = BOUND;
        if (targetNameValue instanceof JSString targetName) {
            if (targetName.length() > JSString.MAX_LENGTH - BOUND.length()) {
                return context.throwRangeError("Invalid string length");
            }
            boundName = JSString.concat(BOUND, targetName);
        }

        // Create bound function with computed length and name
        JSBoundFunction boundFunction = JSBoundFunction.create(target, boundThis, boundArgs, computedLength, boundName);
        boundFunction.setPrototype(targetPrototype);
        return boundFunction;
    }

    private static JSValue[] buildArgumentList(JSContext context, JSValue arrayArg) {
        if (arrayArg == null || JSTypeChecking.isNullish(arrayArg)) {
            return JSValue.NO_ARGS;
        }
        return JSCall.argumentsFromArrayLike(context, arrayArg);
    }

    /**
     * Function.prototype.call(thisArg, ...args) ES2020 19.2.3.3
     */
    public static JSValue call(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!JSTypeChecking.isCallable(thisArg)) {
            return throwNotFunction(context, "call", thisArg);
        }
        JSValue receiver = JSValue.argumentOrUndefined(args, 0);
        JSValue[] arguments = new JSValue[Math.max(0, args.length - 1)];
        if (arguments.length != 0) {
            System.arraycopy(args, 1, arguments, 0, arguments.length);
        }
        return JSCall.call(context, thisArg, receiver, arguments);
    }

    /**
     * get Function.prototype.length ES2020 19.2.3.4
     */
    public static JSValue getLength(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSFunction function)) {
            return context.throwTypeError("Function.prototype.length called on non-function");
        }

        return JSNumber.of(function.getLength());
    }

    /**
     * get Function.prototype.name ES2020 19.2.3.6
     */
    public static JSValue getName(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSFunction function)) {
            return context.throwTypeError("Function.prototype.name called on non-function");
        }

        String name = function.getName();
        return new JSString(name != null ? name : "");
    }

    /**
     * Check if a string is a valid ECMAScript IdentifierName. Also accepts bracket-wrapped names like "[Symbol.match]".
     */
    private static boolean isValidIdentifierName(String name) {
        if (name.isEmpty()) {
            return false;
        }
        // Bracket-wrapped names like [Symbol.match] are valid in NativeFunction syntax
        if (name.startsWith("[") && name.endsWith("]")) {
            return true;
        }
        // First character must be valid ID start: $, _, or letter
        char first = name.charAt(0);
        if (!Character.isJavaIdentifierStart(first)) {
            return false;
        }
        // Remaining characters must be valid ID continue: $, _, digit, or letter
        for (int i = 1; i < name.length(); i++) {
            if (!Character.isJavaIdentifierPart(name.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Function.prototype[Symbol.hasInstance](V) ES2024 20.2.3.6 - OrdinaryHasInstance
     */
    public static JSValue symbolHasInstance(JSContext context, JSValue thisArg, JSValue[] args) {
        JSValue value = JSValue.argumentOrUndefined(args, 0);
        boolean result = JSCall.ordinaryHasInstance(context, thisArg, value);
        return context.hasPendingException() ? context.getPendingException() : JSBoolean.valueOf(result);
    }

    /**
     * Throw V8's TypeError for a method that calls its receiver when the receiver is not callable. Reflect.apply
     * reports it for Function.prototype.apply, too.
     *
     * @param context
     *            the context of the running code
     * @param method
     *            the method's name
     * @param value
     *            the value that is not callable
     * @return the error
     */
    public static JSValue throwNotFunction(JSContext context, String method, JSValue value) {
        String type = JSTypeChecking.typeof(value);
        String kind = value instanceof JSUndefined || value instanceof JSNull
                ? value.toString()
                : (value instanceof JSObject ? "an " : "a ") + type;
        return context.throwTypeError("Function.prototype." + method + " was called on " + JSCall.describeValue(value)
                + ", which is " + kind + " and not a function");
    }

    /**
     * Function.prototype.toString() Following QuickJS js_function_toString.
     */
    public static JSValue toString(JSContext context, JSValue thisArg, JSValue[] args) {
        // QuickJS check_function: accept JSFunction and callable JSProxy
        if (!JSTypeChecking.isCallable(thisArg)) {
            return context.throwTypeError("Function.prototype.toString requires that 'this' be a Function");
        }

        // For bytecode functions with source code, return the original source
        // (QuickJS: b->has_debug && b->debug.source)
        if (thisArg instanceof JSBytecodeFunction bytecodeFunction) {
            if (bytecodeFunction.displaysAsArgumentsObjectInToString()) {
                return new JSString("[object Arguments]");
            }
            String source = bytecodeFunction.getSourceCode();
            if (source != null && !source.isEmpty()) {
                return new JSString(source);
            }
        }

        // QuickJS: for all other cases (native, bound, proxy, bytecode without source),
        // return single-line native source form: "[prefix]name() { [native code] }"
        String prefix;
        if (thisArg instanceof JSBytecodeFunction bytecodeFunction) {
            if (bytecodeFunction.isAsync() && bytecodeFunction.isGenerator()) {
                prefix = "async function *";
            } else if (bytecodeFunction.isAsync()) {
                prefix = "async function ";
            } else if (bytecodeFunction.isGenerator()) {
                prefix = "function *";
            } else {
                prefix = "function ";
            }
        } else {
            prefix = "function ";
        }

        // QuickJS: name = JS_GetProperty(ctx, this_val, JS_ATOM_name)
        // Read the JS "name" property (may differ from internal getName())
        // V8 gives a proxy no name, and does not ask its handler for one.
        String name = "";
        if (thisArg instanceof JSObject functionObject && !(functionObject instanceof JSProxy)) {
            JSValue nameValue = functionObject.get(JSPropertyKey.NAME);
            if (nameValue instanceof JSString nameString) {
                name = nameString.value();
            }
        }

        // Per NativeFunction syntax, the name must be a valid IdentifierName or
        // optionally prefixed with "get "/"set " (NativeFunctionAccessor).
        // Names like "$&" are not valid IdentifierNames and must be omitted.
        String accessor = "";
        String identifierName = name;
        if (name.startsWith("get ") || name.startsWith("set ")) {
            accessor = name.substring(0, 4);
            identifierName = name.substring(4);
        }
        if (!identifierName.isEmpty() && !isValidIdentifierName(identifierName)) {
            identifierName = "";
        }

        return new JSString(prefix + accessor + identifierName + "() { [native code] }");
    }
}
