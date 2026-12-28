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

package com.caoccao.qjs4j.core.proxy;

import com.caoccao.qjs4j.builtins.object.FunctionPrototype;
import com.caoccao.qjs4j.core.JSArray;
import com.caoccao.qjs4j.core.JSBoolean;
import com.caoccao.qjs4j.core.JSBoundFunction;
import com.caoccao.qjs4j.core.JSCall;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSDataView;
import com.caoccao.qjs4j.core.JSFunction;
import com.caoccao.qjs4j.core.JSNativeFunction;
import com.caoccao.qjs4j.core.JSNull;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSProxy;
import com.caoccao.qjs4j.core.JSRegExp;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSTypeChecking;
import com.caoccao.qjs4j.core.JSTypeConversions;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.JSPropertyDescriptor;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.function.JSConstructorType;
import com.caoccao.qjs4j.exceptions.JSErrorException;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VirtualMachine;

/**
 * Implementation of Reflect object static methods. Based on ES2020 Reflect specification. The Reflect object provides
 * methods for interceptable JavaScript operations.
 */
public final class JSReflectObject {

    /**
     * Reflect.apply(target, thisArg, argumentsList) ES2020 26.1.1 Calls a target function with specified this value and
     * arguments.
     */
    public static JSValue apply(JSContext context, JSValue thisArg, JSValue[] args) {
        JSValue target = JSValue.argumentOrUndefined(args, 0);
        if (!JSTypeChecking.isCallable(target)) {
            return FunctionPrototype.throwNotFunction(context, "apply", target);
        }

        JSValue functionThisArg = JSValue.argumentOrUndefined(args, 1);
        JSValue arrayArg = JSValue.argumentOrUndefined(args, 2);
        JSValue[] functionArgs = JSCall.argumentsFromArrayLike(context, arrayArg);
        if (functionArgs == null) {
            return context.getPendingException();
        }

        return JSCall.call(context, target, functionThisArg, functionArgs);
    }

    private static void applyConstructorPrototype(JSContext context, JSObject object, JSFunction constructor,
            JSObject prototype) {
        if (prototype != null) {
            object.setPrototype(prototype);
        } else {
            context.transferPrototype(object, constructor);
        }
    }

    /**
     * Reflect.construct(target, argumentsList, newTarget) ES2020 26.1.2 Acts like the 'new' operator, but as a
     * function.
     */
    public static JSValue construct(JSContext context, JSValue thisArg, JSValue[] args) {
        JSValue target = JSValue.argumentOrUndefined(args, 0);
        if (!JSTypeChecking.isConstructor(target)) {
            return JSCall.throwNotConstructor(context, target);
        }
        // V8 has no new.target on ARM processors if there is no list of arguments, but on others it is the target.
        JSValue newTarget = args.length > 2 ? args[2] : target;
        if (!JSTypeChecking.isConstructor(newTarget)) {
            return JSCall.throwNotConstructor(context, newTarget);
        }

        JSValue arrayArg = JSValue.argumentOrUndefined(args, 1);
        JSValue[] constructorArgs = JSCall.argumentsFromArrayLike(context, arrayArg);
        if (constructorArgs == null) {
            return context.getPendingException();
        }

        return constructFunction(context, target, constructorArgs, newTarget);
    }

    private static JSValue constructBuiltIn(JSContext context, JSFunction function, JSConstructorType constructorType,
            JSValue[] args, JSValue newTarget) {
        // RegExp: ES2024 22.2.3.1 ordering:
        // Step 4-5: Extract raw pattern/flags (reads internal slots)
        // Step 6: RegExpAlloc(newTarget) → prototype lookup
        // Step 7-9: ToString(flags) → compile
        if (constructorType == JSConstructorType.REGEXP) {
            // Step 4-5: Extract raw args BEFORE prototype lookup
            JSValue[] rawArgs = JSRegExp.extractRawArgs(context, args);
            if (rawArgs == null || context.hasPendingException()) {
                return context.getPendingException();
            }

            // Step 6: Resolve prototype from newTarget
            JSObject resolvedPrototype = newTargetPrototype(context, function, newTarget);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }

            // Step 7-9: ToString and compile
            JSValue result = JSRegExp.createFromRawArgs(context, rawArgs[0], rawArgs[1]);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
            if (result instanceof JSRegExp regexp) {
                applyConstructorPrototype(context, regexp, function, resolvedPrototype);
                if (newTarget != function) {
                    regexp.disableLegacyFeatures();
                }
            }
            return result;
        }

        JSObject resolvedPrototype = null;
        if (constructorType.readsPrototypeFirst(args)) {
            resolvedPrototype = newTargetPrototype(context, function, newTarget);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
        }

        JSValue savedConstructorNewTarget = context.getConstructorNewTarget();
        JSValue savedNativeConstructorNewTarget = context.getNativeConstructorNewTarget();
        context.setConstructorNewTarget(newTarget);
        context.setNativeConstructorNewTarget(newTarget);
        JSValue result;
        try {
            result = constructorType.create(context, args);
        } catch (JSErrorException e) {
            return context.throwError(e);
        } finally {
            context.setConstructorNewTarget(savedConstructorNewTarget);
            context.setNativeConstructorNewTarget(savedNativeConstructorNewTarget);
        }
        if (context.hasPendingException()) {
            return context.getPendingException();
        }

        if (result instanceof JSObject jsObject && !jsObject.isProxy() && !constructorType.createsWithPrototype()) {
            if (resolvedPrototype == null) {
                resolvedPrototype = newTargetPrototype(context, function, newTarget);
                if (context.hasPendingException()) {
                    return context.getPendingException();
                }
            }
            applyConstructorPrototype(context, jsObject, function, resolvedPrototype);
            if (jsObject instanceof JSDataView dataView && !dataView.validateConstructorState(context)) {
                return context.getPendingException();
            }
        }
        return result;
    }

    private static JSValue constructFunction(JSContext context, JSValue target, JSValue[] args, JSValue newTarget) {
        if (target instanceof JSProxy || target instanceof JSBoundFunction) {
            return JSCall.constructThroughTargets(context, (JSObject) target, args, newTarget);
        }
        if (!(target instanceof JSFunction function)) {
            return JSCall.throwNotConstructor(context, target);
        }

        JSConstructorType constructorType = function.getConstructorType();
        if (constructorType == null) {
            return JSCall.constructOrdinary(context, function, args, newTarget);
        }

        // A built-in constructor runs in its own realm, which its errors belong to.
        JSContext realm = function.getRealmContext();
        if (realm != null && realm != context) {
            return JSNativeFunction.callInRealm(context, realm, (realmContext, receiver,
                    arguments) -> constructFunction(realmContext, target, arguments, newTarget), JSUndefined.INSTANCE,
                    args);
        }

        VirtualMachine virtualMachine = context.getVirtualMachine();
        StackFrame caller = virtualMachine.nativeCallFrame;
        if (constructorType.hidesCaller()) {
            virtualMachine.nativeCallFrame = virtualMachine.getCurrentFrame();
        }
        try {
            return constructBuiltIn(context, function, constructorType, args, newTarget);
        } finally {
            virtualMachine.nativeCallFrame = caller;
        }
    }

    /**
     * Construct a value using the given target as both constructor and newTarget. Equivalent to `new target(...args)`.
     */
    public static JSValue constructSimple(JSContext context, JSValue target, JSValue[] args) {
        return constructFunction(context, target, args, target);
    }

    public static JSValue constructWithNewTarget(JSContext context, JSValue target, JSValue[] args, JSValue newTarget) {
        if (!JSTypeChecking.isConstructor(newTarget)) {
            return JSCall.throwNotConstructor(context, newTarget);
        }
        return constructFunction(context, target, args, newTarget);
    }

    /**
     * Reflect.defineProperty(target, propertyKey, attributes) ES2020 26.1.3
     */
    public static JSValue defineProperty(JSContext context, JSValue thisArg, JSValue[] args) {
        return ReflectTarget.property(context, "defineProperty", args, JSReflectObject::definePropertyOnTarget);
    }

    private static JSValue definePropertyOnTarget(JSContext context, JSObject target, JSPropertyKey key,
            JSValue[] args) {
        JSValue description = JSValue.argumentOrUndefined(args, 2);
        if (!(description instanceof JSObject attributes)) {
            return context
                    .throwTypeError("Property description must be an object: " + JSCall.describeValue(description));
        }

        JSPropertyDescriptor descriptor = JSPropertyDescriptor.readDefinition(context, attributes);
        if (descriptor == null) {
            return context.getPendingException();
        }

        if (target instanceof JSProxy proxy) {
            return JSBoolean.valueOf(proxy.definePropertyWithResult(context, key, descriptor));
        }
        return JSBoolean.valueOf(target.defineProperty(key, descriptor));
    }

    /**
     * Reflect.deleteProperty(target, propertyKey) ES2020 26.1.4 Deletes a property from an object (like the 'delete'
     * operator).
     */
    public static JSValue deleteProperty(JSContext context, JSValue thisArg, JSValue[] args) {
        return ReflectTarget.apply(context, "deleteProperty", args, JSReflectObject::deletePropertyOnTarget);
    }

    private static JSValue deletePropertyOnTarget(JSContext context, JSObject target, JSValue[] args) {
        JSPropertyKey key = JSPropertyKey.fromValue(context, JSTypeConversions.toPrimitiveNatively(context,
                JSValue.argumentOrUndefined(args, 1), JSTypeConversions.PreferredType.STRING));
        if (context.hasPendingException()) {
            return context.getPendingException();
        }
        boolean wasStrictMode = context.isStrictMode();
        try {
            if (wasStrictMode) {
                context.exitStrictMode();
            }
            return JSBoolean.valueOf(target.delete(key));
        } finally {
            if (wasStrictMode) {
                context.enterStrictMode();
            }
        }
    }

    /**
     * Reflect.get(target, propertyKey, receiver) ES2020 26.1.6 Gets the value of a property on an object.
     */
    public static JSValue get(JSContext context, JSValue thisArg, JSValue[] args) {
        return ReflectTarget.property(context, "get", args, JSReflectObject::getOnTarget);
    }

    private static JSValue getOnTarget(JSContext context, JSObject target, JSPropertyKey key, JSValue[] args) {
        JSValue receiver = args.length > 2 ? args[2] : target;
        JSValue result = target.get(key, receiver);
        // Cross-realm: if the getter moved the exception to the receiver's context,
        // transfer it back to the caller's context so it can be properly thrown.
        if (!context.hasPendingException() && receiver instanceof JSObject receiverObject
                && receiverObject.getContext() != null && receiverObject.getContext() != context
                && receiverObject.getContext().hasPendingException()) {
            context.setPendingException(receiverObject.getContext().getPendingException());
            receiverObject.getContext().clearPendingException();
        }
        return result;
    }

    /**
     * Reflect.getOwnPropertyDescriptor(target, propertyKey) ES2020 26.1.7
     */
    public static JSValue getOwnPropertyDescriptor(JSContext context, JSValue thisArg, JSValue[] args) {
        return ReflectTarget.property(context, "getOwnPropertyDescriptor", args,
                JSReflectObject::getOwnPropertyDescriptorOnTarget);
    }

    private static JSValue getOwnPropertyDescriptorOnTarget(JSContext context, JSObject target, JSPropertyKey key,
            JSValue[] args) {
        JSPropertyDescriptor descriptor = target.getOwnPropertyDescriptor(key);
        if (descriptor == null) {
            return JSUndefined.INSTANCE;
        }
        return descriptor.toDescriptorObject(context);
    }

    /**
     * Reflect.getPrototypeOf(target) ES2020 26.1.8 Gets the prototype of an object.
     */
    public static JSValue getPrototypeOf(JSContext context, JSValue thisArg, JSValue[] args) {
        return ReflectTarget.apply(context, "getPrototypeOf", args, JSReflectObject::getPrototypeOfOnTarget);
    }

    private static JSValue getPrototypeOfOnTarget(JSContext context, JSObject target, JSValue[] args) {
        JSObject prototype = target.getPrototype();
        return prototype != null ? prototype : JSNull.INSTANCE;
    }

    /**
     * Reflect.has(target, propertyKey) ES2020 26.1.9 Checks if an object has a property (like the 'in' operator).
     */
    public static JSValue has(JSContext context, JSValue thisArg, JSValue[] args) {
        return ReflectTarget.apply(context, "has", args, (childContext, target, arguments) -> {
            JSPropertyKey key = JSPropertyKey.fromValue(childContext, JSTypeConversions.toPrimitiveNatively(
                    childContext, JSValue.argumentOrUndefined(arguments, 1), JSTypeConversions.PreferredType.STRING));
            return childContext.hasPendingException()
                    ? childContext.getPendingException()
                    : JSBoolean.valueOf(target.has(key));
        });
    }

    /**
     * Reflect.isExtensible(target) ES2020 26.1.10 Checks if an object is extensible.
     */
    public static JSValue isExtensible(JSContext context, JSValue thisArg, JSValue[] args) {
        return ReflectTarget.apply(context, "isExtensible", args,
                (childContext, target, arguments) -> JSBoolean.valueOf(target.isExtensible()));
    }

    private static JSObject newTargetPrototype(JSContext context, JSFunction function, JSValue newTarget) {
        return newTarget instanceof JSObject object
                ? context.getPrototypeFromConstructor(object, context.getIntrinsicDefaultPrototypeName(function))
                : null;
    }

    /**
     * Reflect.ownKeys(target) ES2020 26.1.11 Returns an array of the target object's own property keys.
     */
    public static JSValue ownKeys(JSContext context, JSValue thisArg, JSValue[] args) {
        return ReflectTarget.apply(context, "ownKeys", args, JSReflectObject::ownKeysOnTarget);
    }

    private static JSValue ownKeysOnTarget(JSContext context, JSObject target, JSValue[] args) {
        JSArray result = context.createJSArray();
        for (JSPropertyKey key : target.ownPropertyKeys()) {
            if (key.isSymbol()) {
                result.push(key.asSymbol());
            } else {
                result.push(new JSString(key.toPropertyString()));
            }
        }
        return result;
    }

    /**
     * Reflect.preventExtensions(target) ES2020 26.1.12 Prevents new properties from being added to an object.
     */
    public static JSValue preventExtensions(JSContext context, JSValue thisArg, JSValue[] args) {
        return ReflectTarget.apply(context, "preventExtensions", args,
                (childContext, target, arguments) -> JSBoolean.valueOf(target.preventExtensionsWithResult()));
    }

    /**
     * Reflect.set(target, propertyKey, value, receiver) ES2020 26.1.13 Sets the value of a property on an object.
     */
    public static JSValue set(JSContext context, JSValue thisArg, JSValue[] args) {
        return ReflectTarget.property(context, "set", args, JSReflectObject::setOnTarget);
    }

    private static JSValue setOnTarget(JSContext context, JSObject target, JSPropertyKey key, JSValue[] args) {
        JSValue value = JSValue.argumentOrUndefined(args, 2);
        JSValue receiver = args.length > 3 ? args[3] : target;

        boolean success = target instanceof JSProxy proxy
                ? proxy.proxySetWithReceiver(key, value, receiver)
                : target.setWithResult(key, value, receiver);
        if (context.hasPendingException()) {
            return context.getPendingException();
        }
        return JSBoolean.valueOf(success);
    }

    /**
     * Reflect.setPrototypeOf(target, prototype) ES2020 26.1.14 Sets the prototype of an object.
     */
    public static JSValue setPrototypeOf(JSContext context, JSValue thisArg, JSValue[] args) {
        return ReflectTarget.apply(context, "setPrototypeOf", args, JSReflectObject::setPrototypeOfOnTarget);
    }

    private static JSValue setPrototypeOfOnTarget(JSContext context, JSObject target, JSValue[] args) {
        JSValue prototypeArg = JSValue.argumentOrUndefined(args, 1);
        JSObject prototype;
        if (prototypeArg instanceof JSNull) {
            prototype = null;
        } else if (prototypeArg instanceof JSObject prototypeObject) {
            prototype = prototypeObject;
        } else {
            return context.throwTypeError(
                    "Object prototype may only be an Object or null: " + JSCall.describeValue(prototypeArg));
        }

        if (target instanceof JSProxy proxy) {
            return JSBoolean.valueOf(proxy.setPrototypeWithResult(prototype));
        }

        // Following QuickJS: Reflect.setPrototypeOf uses throw_flag=FALSE (returns boolean)
        JSObject.SetPrototypeResult result = target.setPrototypeChecked(prototype);
        return JSBoolean.valueOf(result == JSObject.SetPrototypeResult.SUCCESS);
    }
}
