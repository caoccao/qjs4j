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

import com.caoccao.qjs4j.core.module.JSModuleNamespace;
import com.caoccao.qjs4j.core.proxy.ProxyDescriptorInvariants;
import com.caoccao.qjs4j.core.proxy.ProxyOwnKeys;

import java.util.ArrayList;
import java.util.List;

/**
 * Represents a JavaScript Proxy object. Proxies wrap a target object and intercept operations on it via handler traps.
 * Based on ES2020 Proxy specification (simplified).
 */
public final class JSProxy extends JSObject {
    public static final String NAME = "Proxy";
    /** Whether the proxy has [[Call]] and [[Construct]], which its target settles when the proxy is created. */
    private final boolean callable;
    private final boolean constructor;
    private final JSObject handler;
    private boolean revoked = false;
    private final JSValue target;

    /**
     * Create a new Proxy.
     *
     * @param context
     *            The execution context
     * @param target
     *            The target object or function to wrap
     * @param handler
     *            The handler object with trap functions
     */
    public JSProxy(JSContext context, JSValue target, JSObject handler) {
        super(context);
        this.target = target;
        this.handler = handler;
        this.callable = JSTypeChecking.isCallable(target);
        this.constructor = JSTypeChecking.isConstructor(target);
    }

    /**
     * Apply trap for function proxies. ES2020 9.5.13 [[Call]]
     */
    public JSValue apply(JSContext context, JSValue thisArg, JSValue[] args) {
        return JSCall.callThroughTargets(context, this, thisArg, args);
    }

    /** Call the trap for [[Call]], which {@link #getCallTrap} has read. */
    JSValue callApplyTrap(JSContext runningContext, JSValue trap, JSValue thisArg, JSValue[] args) {
        return callTrap(runningContext, runningContext, trap, target, thisArg, runningContext.createJSArray(args));
    }

    /** Call the trap for [[Construct]], which {@link #getCallTrap} has read. */
    JSValue callConstructTrap(JSContext runningContext, JSValue trap, JSValue[] args, JSValue newTarget) {
        JSValue result = callTrap(runningContext, runningContext, trap, target, runningContext.createJSArray(args),
                newTarget);
        if (runningContext.hasPendingException()) {
            return null;
        }
        return result instanceof JSObject
                ? result
                : runningContext.rejectTypeError(
                        "'construct' on proxy: trap returned non-object ('" + JSCall.describeValue(result) + "')");
    }

    /** Call a trap. The result is undefined, or null, when the trap leaves an exception pending in the caller. */
    private JSValue callTrap(JSContext caller, JSContext trapContext, JSValue trap, JSValue... args) {
        try {
            // Keep the native trap's interrupt and cross-realm exception boundary without allocating a JS function.
            return trap instanceof JSProxy proxy
                    ? JSNativeFunction.callInRealm(caller, trapContext, proxy::apply, handler, args)
                    : ((JSFunction) trap).call(caller, handler, args);
        } catch (RuntimeException failure) {
            // An uncaught error of script leaves its activation as a Java exception.
            caller.setPendingException(caller.takeRejectionReason(failure));
            return JSUndefined.INSTANCE;
        }
    }

    private boolean checkExtensibility(boolean prevent) {
        JSContext runningContext = resolveExecutionContext(null);
        String operation = prevent ? "preventExtensions" : "isExtensible";
        if (rejectRevoked(runningContext, operation)) {
            return false;
        }
        JSObject object = (JSObject) target;
        JSValue trap = getTrap(operation, runningContext);
        if (runningContext.hasPendingException()) {
            return false;
        }
        if (trap == null) {
            return prevent ? object.preventExtensionsWithResult() : object.isExtensible();
        }
        JSValue result = callTrap(runningContext, runningContext, trap, target);
        if (runningContext.hasPendingException()) {
            return false;
        }
        boolean reported = JSTypeConversions.toBoolean(result) == JSBoolean.TRUE;
        if (prevent && !reported) {
            return false;
        }
        // The target can be a proxy too, whose traps can throw. That holds for all the checks of what a trap reports.
        boolean extensible = object.isExtensible();
        if (runningContext.hasPendingException()) {
            return false;
        }
        if (prevent) {
            if (extensible) {
                runningContext.throwTypeError(
                        "'preventExtensions' on proxy: trap returned truish but the proxy target is extensible");
                return false;
            }
        } else if (reported != extensible) {
            runningContext.throwTypeError(
                    "'isExtensible' on proxy: trap result does not reflect extensibility of proxy target (which is '"
                            + !reported + "')");
            return false;
        }
        return reported;
    }

    /**
     * Construct trap for constructor proxies. ES2020 9.5.14 [[Construct]]
     */
    public JSValue construct(JSContext context, JSValue[] args, JSValue newTarget) {
        return JSCall.constructThroughTargets(resolveExecutionContext(context), this, args, newTarget);
    }

    /**
     * Override defineProperty to route through proxy trap mechanism. ES2020 9.5.6 [[DefineOwnProperty]]
     */
    @Override
    public boolean defineProperty(JSPropertyKey key, JSPropertyDescriptor descriptor) {
        return definePropertyWithResult(resolveExecutionContext(null), key, descriptor);
    }

    public boolean definePropertyWithResult(JSContext context, JSPropertyKey key, JSPropertyDescriptor descriptor) {
        JSContext runningContext = context != null ? context : this.context;
        if (rejectRevoked(runningContext, "defineProperty")) {
            return false;
        }
        // Since JSFunction extends JSObject, target is always a JSObject
        JSObject targetObject = (JSObject) target;

        JSValue trap = getTrap("defineProperty", runningContext);
        if (runningContext.hasPendingException()) {
            return false;
        }
        if (trap == null) {
            return targetObject.defineProperty(key, descriptor);
        }

        // Convert descriptor to object
        JSObject descriptorObject = descriptor.toPartialDescriptorObject(runningContext);

        // Call trap: handler.defineProperty(target, property, descriptor)
        JSValue result = callTrap(runningContext, runningContext, trap, target, toKeyValue(key), descriptorObject);
        if (runningContext.hasPendingException()) {
            return false;
        }

        boolean booleanResult = JSTypeConversions.toBoolean(result) == JSBoolean.TRUE;
        if (!booleanResult) {
            return false;
        }

        JSPropertyDescriptor current = targetObject.getOwnPropertyDescriptor(key);
        if (runningContext.hasPendingException()) {
            return false;
        }
        boolean extensible = targetObject.isExtensible();
        return !runningContext.hasPendingException()
                && ProxyDescriptorInvariants.validateDefinition(runningContext, key, descriptor, current, extensible);
    }

    public boolean definePropertyWithResult(JSPropertyKey key, JSPropertyDescriptor descriptor) {
        return definePropertyWithResult(resolveExecutionContext(null), key, descriptor);
    }

    /**
     * Override delete to intercept property deletion.
     */
    @Override
    public boolean delete(JSPropertyKey key, boolean throwOnFailure) {
        JSContext runningContext = resolveExecutionContext(null);
        boolean strictMode = throwOnFailure;
        if (rejectRevoked(runningContext, "deleteProperty")) {
            return false;
        }

        JSObject targetObject = (JSObject) target;
        JSValue deleteTrapFunction = getTrap("deleteProperty", runningContext);
        if (runningContext.hasPendingException()) {
            return false;
        }
        if (deleteTrapFunction != null) {
            JSValue[] args = new JSValue[]{target, toKeyValue(key)};
            JSValue result = callTrap(runningContext, runningContext, deleteTrapFunction, args);
            if (runningContext.hasPendingException()) {
                return false;
            }
            boolean success = JSTypeConversions.toBoolean(result) == JSBoolean.TRUE;

            if (success) {
                return ProxyDescriptorInvariants.canHideProperty(runningContext, targetObject, key, true);
            }
            if (strictMode) {
                runningContext.throwTypeError("'deleteProperty' on proxy: trap returned falsish for property '"
                        + key.toPropertyString() + "'");
                return false;
            }
            return success;
        }

        // No trap, forward to target.
        return targetObject.delete(key, throwOnFailure);
    }

    @Override
    public JSPropertyKey[] enumerableKeys() {
        List<JSPropertyKey> ownKeys = getOwnPropertyKeys();
        List<JSPropertyKey> enumerableKeys = new ArrayList<>(ownKeys.size());
        for (JSPropertyKey key : ownKeys) {
            JSPropertyDescriptor descriptor = getOwnPropertyDescriptor(key);
            if (descriptor == null && resolveExecutionContext(null).hasPendingException()) {
                break;
            }
            if (descriptor != null && descriptor.isEnumerable()) {
                enumerableKeys.add(key);
            }
        }
        return enumerableKeys.toArray(new JSPropertyKey[0]);
    }

    /**
     * Override get to intercept property access by index.
     */
    @Override
    public JSValue get(int index) {
        return get(JSPropertyKey.fromIndex(index));
    }

    /**
     * Override get to intercept property access.
     */
    @Override
    public JSValue get(JSPropertyKey key) {
        // Use this proxy as the receiver
        return getInternal(key, resolveExecutionContext(null), this);
    }

    /**
     * Override get to intercept property access by string.
     */
    @Override
    public JSValue get(String propertyName) {
        return get(JSPropertyKey.fromString(propertyName));
    }

    /**
     * Start [[Call]] or [[Construct]]: check that the proxy still has its target, and read the trap. V8 calls these two
     * traps without checking them. The error for one that is not callable is that of any such call, and names the
     * function that the script calls.
     *
     * @return the trap; null for none, and with an exception pending when the proxy has been revoked or the trap cannot
     *         be read or called
     */
    JSValue getCallTrap(JSContext runningContext, String operation) {
        if (rejectRevoked(runningContext, operation)) {
            return null;
        }
        JSValue trap = readTrap(operation, runningContext);
        if (trap == null || JSTypeChecking.isCallable(trap)) {
            return trap;
        }
        JSCall.throwNotFunction(runningContext, trap);
        return null;
    }

    public JSObject getHandler() {
        return handler;
    }

    /**
     * Internal get implementation that accepts a receiver parameter for prototype chain support.
     */
    private JSValue getInternal(JSPropertyKey key, JSContext context, JSValue receiver) {
        JSContext runningContext = resolveExecutionContext(context);
        if (rejectRevoked(runningContext, "get")) {
            return null;
        }

        // Check if handler has 'get' trap
        JSValue getTrap = handler.get(JSPropertyKey.GET);
        if (runningContext.hasPendingException()) {
            return null;
        }
        if (getTrap != null && !(getTrap instanceof JSUndefined) && !(getTrap instanceof JSNull)) {
            if (JSTypeChecking.isCallable(getTrap)) {
                JSValue[] args = new JSValue[]{target, toKeyValue(key), receiver};
                JSValue trapResult = callTrap(runningContext, runningContext, getTrap, args);
                if (runningContext.hasPendingException()) {
                    return null;
                }

                // Check invariant: non-configurable accessor without getter must return undefined
                // Since JSFunction extends JSObject, target is always a JSObject
                if (target instanceof JSObject targetObject) {
                    JSPropertyDescriptor targetDescriptor = targetObject.getOwnPropertyDescriptor(key);
                    if (runningContext.hasPendingException()) {
                        return null;
                    }
                    if (targetDescriptor != null && !targetDescriptor.isConfigurable()
                            && targetDescriptor.isAccessorDescriptor() && targetDescriptor.getGetter() == null) {
                        // Non-configurable accessor without getter
                        if (!(trapResult instanceof JSUndefined)) {
                            String keyString = key.isString() ? key.asString() : String.valueOf(key.getValue());
                            return runningContext.rejectTypeError("'get' on proxy: property '" + keyString
                                    + "' is a non-configurable accessor property on the proxy target and does not have a getter function, but the trap did not return 'undefined' (got '"
                                    + JSCall.describeValue(trapResult) + "')");
                        }
                    }

                    // Check invariant: non-writable, non-configurable data property must return same value
                    if (targetDescriptor != null && targetDescriptor.isDataDescriptor()
                            && !targetDescriptor.isConfigurable() && !targetDescriptor.isWritable()) {
                        // Non-writable, non-configurable data property
                        if (!sameValue(trapResult, targetDescriptor.getValue())) {
                            String keyString = key.isString() ? key.asString() : String.valueOf(key.getValue());
                            return runningContext.rejectTypeError("'get' on proxy: property '" + keyString
                                    + "' is a read-only and non-configurable data property on the proxy target but the proxy did not return its actual value (expected '"
                                    + JSCall.describeValue(targetDescriptor.getValue()) + "' but got '"
                                    + JSCall.describeValue(trapResult) + "')");
                        }
                    }
                }
                return trapResult;
            } else {
                return rejectTrap("get", getTrap, runningContext);
            }
        }
        // No trap, forward to target
        // Following QuickJS js_proxy_get: forward to target
        // Since JSFunction now extends JSObject, all targets are JSObjects
        if (target instanceof JSObject targetObject) {
            try {
                return targetObject.get(key, receiver);
            } catch (StackOverflowError e) {
                return rejectEndlessLookup(runningContext, e);
            }
        }
        return JSUndefined.INSTANCE;
    }

    /** The first target on the chain of proxies that is no proxy itself. */
    private JSObject getOrdinaryTarget() {
        JSValue object = target;
        while (object instanceof JSProxy proxy) {
            object = proxy.target;
        }
        return (JSObject) object;
    }

    /**
     * Override getOwnPropertyDescriptor to intercept Object.getOwnPropertyDescriptor(). ES2020 9.5.5 [[GetOwnProperty]]
     */
    @Override
    protected JSPropertyDescriptor getOwnPropertyDescriptorRaw(JSPropertyKey key) {
        JSContext runningContext = resolveExecutionContext(null);
        if (rejectRevoked(runningContext, "getOwnPropertyDescriptor")) {
            return null;
        }

        JSObject targetObject = (JSObject) target;

        JSValue trap = getTrap("getOwnPropertyDescriptor", runningContext);
        if (runningContext.hasPendingException()) {
            return null;
        }
        if (trap == null) {
            return targetObject.getOwnPropertyDescriptor(key);
        }

        // Call trap: handler.getOwnPropertyDescriptor(target, property)
        JSValue trapResult = callTrap(runningContext, runningContext, trap, target, toKeyValue(key));
        if (runningContext.hasPendingException()) {
            return null;
        }

        // Result must be undefined or object
        if (!(trapResult instanceof JSUndefined) && !(trapResult instanceof JSObject)) {
            return runningContext.rejectTypeError(
                    "'getOwnPropertyDescriptor' on proxy: trap returned neither object nor undefined for property '"
                            + key.toPropertyString() + "'");
        }

        JSPropertyDescriptor targetDescriptor = targetObject.getOwnPropertyDescriptor(key);
        if (runningContext.hasPendingException() || trapResult instanceof JSUndefined && targetDescriptor == null) {
            return null;
        }
        if (trapResult instanceof JSUndefined && !targetDescriptor.isConfigurable()) {
            return runningContext
                    .rejectTypeError("'getOwnPropertyDescriptor' on proxy: trap returned undefined for property '"
                            + key.toPropertyString() + "' which is non-configurable in the proxy target");
        }
        boolean targetExtensible = targetObject.isExtensible();
        if (runningContext.hasPendingException()) {
            return null;
        }
        if (trapResult instanceof JSUndefined) {
            return targetExtensible
                    ? null
                    : runningContext.rejectTypeError(
                            "'getOwnPropertyDescriptor' on proxy: trap returned undefined for property '"
                                    + key.toPropertyString() + "' which exists in the non-extensible proxy target");
        }

        JSPropertyDescriptor resultDescriptor = toPropertyDescriptor((JSObject) trapResult);
        if (runningContext.hasPendingException()) {
            return null;
        }
        // The fields that the trap has left out count as undefined and false.
        if (resultDescriptor.hasGetter() || resultDescriptor.hasSetter()) {
            resultDescriptor.completeAsAccessor();
        } else {
            resultDescriptor.completeAsData();
        }
        return ProxyDescriptorInvariants.canReport(runningContext, key, resultDescriptor, targetDescriptor,
                targetExtensible) ? resultDescriptor : null;
    }

    /**
     * Override getOwnPropertyKeys to intercept Object.keys(), etc. This follows QuickJS js_proxy_getOwnPropertyNames
     * implementation.
     * <p>
     * A failing trap reports the error through the context's pending exception and returns an empty list. Returning
     * {@code null} instead would make every one of the ~35 callers of {@link JSObject#getOwnPropertyKeys()} throw a
     * {@link NullPointerException}, which the VM then reports as an opaque internal error rather than as the trap's own
     * {@code TypeError}.
     */
    @Override
    public List<JSPropertyKey> getOwnPropertyKeys() {
        JSContext runningContext = resolveExecutionContext(null);
        if (rejectRevoked(runningContext, "ownKeys")) {
            return new ArrayList<>();
        }

        JSValue ownKeysTrapFunction = getTrap("ownKeys", runningContext);
        if (runningContext.hasPendingException()) {
            return new ArrayList<>();
        }
        if (ownKeysTrapFunction != null) {
            JSValue result = callTrap(runningContext, runningContext, ownKeysTrapFunction, target);
            if (runningContext.hasPendingException()) {
                return new ArrayList<>();
            }
            return ProxyOwnKeys.read(runningContext, (JSObject) target, result);
        }

        // No trap, forward to target
        return ((JSObject) target).getOwnPropertyKeys();
    }

    /**
     * Override getPrototype to intercept Object.getPrototypeOf(). ES2020 9.5.1 [[GetPrototypeOf]]
     */
    @Override
    public JSObject getPrototype() {
        JSContext runningContext = resolveExecutionContext(null);
        if (rejectRevoked(runningContext, "getPrototypeOf")) {
            return null;
        }

        JSObject targetObject = (JSObject) target;

        JSValue trap = getTrap("getPrototypeOf", runningContext);
        if (runningContext.hasPendingException()) {
            return null;
        }
        if (trap == null) {
            return targetObject.getPrototype();
        }

        // Call trap: handler.getPrototypeOf(target)
        JSValue result = callTrap(runningContext, runningContext, trap, target);
        if (runningContext.hasPendingException()) {
            return null;
        }

        // Validate result is null or object
        if (!(result instanceof JSNull) && !(result instanceof JSObject)) {
            return runningContext.rejectTypeError("'getPrototypeOf' on proxy: trap returned neither object nor null");
        }
        JSObject handlerPrototype = result instanceof JSNull ? null : (JSObject) result;

        // Check invariants if target is not extensible
        boolean extensible = targetObject.isExtensible();
        if (runningContext.hasPendingException()) {
            return null;
        }
        if (!extensible) {
            JSObject targetPrototype = targetObject.getPrototype();
            if (runningContext.hasPendingException()) {
                return null;
            }
            if (!sameValue(targetPrototype, handlerPrototype)) {
                return runningContext.rejectTypeError(
                        "'getPrototypeOf' on proxy: proxy target is non-extensible but the trap did not return its actual prototype");
            }
        }

        return handlerPrototype;
    }

    public JSValue getTarget() {
        return target;
    }

    /**
     * Read a trap from the handler, which is any callable value, a proxy included. A getter on the handler runs in its
     * own realm and leaves its error in the executing context.
     *
     * @return the trap; null for none, and with the exception pending when reading it threw or it is not callable
     */
    private JSValue getTrap(String trapName, JSContext runningContext) {
        JSValue trap = readTrap(trapName, runningContext);
        return trap == null || JSTypeChecking.isCallable(trap) ? trap : rejectTrap(trapName, trap, runningContext);
    }

    /**
     * Override get method with receiver tracking for prototype chain support.
     */
    @Override
    protected JSValue getWithReceiver(JSPropertyKey key, JSValue receiver, int depth) {
        return getInternal(key, resolveExecutionContext(null), receiver);
    }

    /**
     * Override has to intercept 'in' operator.
     */
    @Override
    protected boolean has(JSPropertyKey key, int depth) {
        JSContext runningContext = resolveExecutionContext(null);
        if (rejectRevoked(runningContext, "has")) {
            return false;
        }

        JSObject targetObject = (JSObject) target;
        JSValue hasTrapFunction = getTrap("has", runningContext);
        if (runningContext.hasPendingException()) {
            return false;
        }
        if (hasTrapFunction != null) {
            JSValue[] args = new JSValue[]{target, toKeyValue(key)};
            JSValue result = callTrap(runningContext, runningContext, hasTrapFunction, args);
            if (runningContext.hasPendingException()) {
                return false;
            }
            boolean trapResult = JSTypeConversions.toBoolean(result) == JSBoolean.TRUE;

            if (!trapResult) {
                ProxyDescriptorInvariants.canHideProperty(runningContext, targetObject, key, false);
            }
            return trapResult;
        }

        // No trap, forward to target
        try {
            return targetObject.has(key);
        } catch (StackOverflowError e) {
            rejectEndlessLookup(runningContext, e);
            return false;
        }
    }

    @Override
    public boolean hasOwnProperty(JSPropertyKey key) {
        return getOwnPropertyDescriptor(key) != null;
    }

    /**
     * A proxy's traps decide the whole lookup, so a proxy in someone else's prototype chain is always dispatched to
     * rather than walked through.
     *
     * @param key
     *            the property being looked up
     * @return always true
     */
    @Override
    protected boolean interceptsPropertyLookup(JSPropertyKey key) {
        return true;
    }

    boolean isCallable() {
        return callable;
    }

    boolean isConstructor() {
        return constructor;
    }

    /**
     * Override isExtensible to intercept Object.isExtensible(). ES2020 9.5.3 [[IsExtensible]]
     */
    @Override
    public boolean isExtensible() {
        return checkExtensibility(false);
    }

    /**
     * Check if this proxy has been revoked.
     *
     * @return true if revoked, false otherwise
     */
    public boolean isRevoked() {
        return revoked;
    }

    /**
     * Override preventExtensions to intercept Object.preventExtensions(). ES2020 9.5.4 [[PreventExtensions]]
     */
    @Override
    public void preventExtensions() {
        JSContext runningContext = resolveExecutionContext(null);
        boolean success = preventExtensionsWithResult();
        if (runningContext.hasPendingException()) {
            return;
        }
        if (!success) {
            runningContext.throwTypeError("'preventExtensions' on proxy: trap returned falsish");
        }
    }

    public boolean preventExtensionsWithResult() {
        return checkExtensibility(true);
    }

    /**
     * Context-aware assignment entry point used by VM/Reflect paths that must preserve current execution realm for
     * TypeError construction.
     */
    public void proxySet(JSContext runningContext, JSPropertyKey key, JSValue value) {
        proxySetInternal(runningContext, key, value, this, true);
    }

    public void proxySet(JSContext runningContext, JSPropertyKey key, JSValue value, JSObject receiver) {
        proxySetInternal(runningContext, key, value, receiver, true);
    }

    private boolean proxySetInternal(JSContext runningContext, JSPropertyKey key, JSValue value, JSValue receiver,
            boolean throwOnFailure) {
        JSContext effectiveContext = resolveExecutionContext(runningContext);
        if (rejectRevoked(effectiveContext, "set")) {
            return false;
        }

        JSObject targetObject = (JSObject) target;
        JSContext trapContext = resolveExecutionContext(null);
        JSValue setTrapFunction = getTrap("set", trapContext);
        if (effectiveContext.hasPendingException()) {
            return false;
        }
        if (setTrapFunction != null) {
            JSValue[] args = new JSValue[]{target, toKeyValue(key), value, receiver};
            JSValue result = callTrap(effectiveContext, trapContext, setTrapFunction, args);
            if (effectiveContext.hasPendingException()) {
                return false;
            }
            boolean trapResult = JSTypeConversions.toBoolean(result) == JSBoolean.TRUE;

            if (!trapResult) {
                if (throwOnFailure && effectiveContext.isStrictMode()) {
                    throwFalsishSet(effectiveContext, key);
                }
                return false;
            }

            JSPropertyDescriptor targetDescriptor = targetObject.getOwnPropertyDescriptor(key);
            if (effectiveContext.hasPendingException()) {
                return false;
            }
            if (targetDescriptor != null) {
                if (targetDescriptor.isDataDescriptor() && !targetDescriptor.isConfigurable()
                        && !targetDescriptor.isWritable()) {
                    if (!sameValue(targetDescriptor.getValue(), value)) {
                        effectiveContext.throwTypeError("'set' on proxy: trap returned truish for property '"
                                + key.toPropertyString()
                                + "' which exists in the proxy target as a non-configurable and non-writable data property with a different value");
                        return false;
                    }
                } else if (targetDescriptor.isAccessorDescriptor() && !targetDescriptor.isConfigurable()
                        && targetDescriptor.getSetter() == null) {
                    effectiveContext.throwTypeError("'set' on proxy: trap returned truish for property '"
                            + key.toPropertyString()
                            + "' which exists in the proxy target as a non-configurable and non-writable accessor property without a setter");
                    return false;
                }
            }
            return true;
        }

        boolean success;
        try {
            success = targetObject instanceof JSProxy targetProxy
                    ? targetProxy.proxySetInternal(effectiveContext, key, value, receiver, throwOnFailure)
                    : targetObject.setWithResult(key, value, receiver);
        } catch (StackOverflowError e) {
            rejectEndlessLookup(effectiveContext, e);
            return false;
        }
        if (!success && throwOnFailure && effectiveContext.isStrictMode() && !effectiveContext.hasPendingException()) {
            throwSetFailure(effectiveContext, key, receiver);
        }
        return success;
    }

    public boolean proxySetWithReceiver(JSPropertyKey key, JSValue value, JSValue receiver) {
        return proxySetInternal(resolveExecutionContext(null), key, value, receiver, false);
    }

    /** Read a trap from the handler without checking that it is callable, and otherwise as {@link #getTrap} does. */
    private JSValue readTrap(String trapName, JSContext runningContext) {
        JSValue trap = handler.get(JSPropertyKey.fromString(trapName));
        return runningContext.hasPendingException() || JSTypeChecking.isUndefinedOrMissing(trap)
                || trap instanceof JSNull ? null : trap;
    }

    /**
     * Leave the RangeError for a lookup that has used up the stack: a proxy can be a prototype of its own target.
     * Native callers reject a promise with it or close an iterator, as with any other error of a lookup.
     */
    private JSValue rejectEndlessLookup(JSContext runningContext, StackOverflowError overflow) {
        runningContext.throwStackOverflow(overflow, false);
        return null;
    }

    private boolean rejectRevoked(JSContext runningContext, String operation) {
        if (revoked) {
            runningContext.throwTypeError("Cannot perform '" + operation + "' on a proxy that has been revoked");
        }
        return revoked;
    }

    private JSValue rejectTrap(String trapName, JSValue trap, JSContext runningContext) {
        return runningContext.rejectTypeError("'" + JSCall.describeValue(trap) + "' returned for property '" + trapName
                + "' of object '#<Object>' is not a function");
    }

    JSContext resolveExecutionContext(JSContext explicitContext) {
        return explicitContext != null ? explicitContext : context.getRunningContext();
    }

    /**
     * Revoke this proxy. After revocation, all proxy operations will throw TypeError. ES2020 26.2.2.1.1
     */
    public void revoke() {
        this.revoked = true;
    }

    /**
     * Override set to intercept property assignment by index.
     */
    @Override
    public void set(int index, JSValue value) {
        set(JSPropertyKey.fromIndex(index), value);
    }

    /**
     * Override set to intercept property assignment.
     */
    @Override
    public void set(JSPropertyKey key, JSValue value) {
        proxySetInternal(resolveExecutionContext(null), key, value, this, true);
    }

    /** The [[Set]] of an object that inherits from this proxy. */
    boolean set(JSPropertyKey key, JSValue value, JSObject receiver, boolean throwOnFailure) {
        return proxySetInternal(resolveExecutionContext(null), key, value, receiver, throwOnFailure);
    }

    /**
     * Override set to intercept property assignment by string.
     */
    @Override
    public void set(String propertyName, JSValue value) {
        set(JSPropertyKey.fromString(propertyName), value);
    }

    /**
     * Override setPrototype to intercept Object.setPrototypeOf(). ES2020 9.5.2 [[SetPrototypeOf]]
     */
    @Override
    public void setPrototype(JSObject prototype) {
        JSContext runningContext = resolveExecutionContext(null);
        boolean success = setPrototypeWithResult(prototype);
        if (runningContext.hasPendingException()) {
            return;
        }
        if (!success) {
            runningContext.throwTypeError("'setPrototypeOf' on proxy: trap returned falsish");
        }
    }

    public boolean setPrototypeWithResult(JSObject prototype) {
        JSContext runningContext = resolveExecutionContext(null);
        if (rejectRevoked(runningContext, "setPrototypeOf")) {
            return false;
        }

        JSObject targetObject = (JSObject) target;

        JSValue trapFunction = getTrap("setPrototypeOf", runningContext);
        if (runningContext.hasPendingException()) {
            return false;
        }
        if (trapFunction == null) {
            // No trap - forward to target per ES2020 9.5.2 step 5
            if (targetObject instanceof JSProxy targetProxy) {
                return targetProxy.setPrototypeWithResult(prototype);
            }
            JSObject.SetPrototypeResult result = targetObject.setPrototypeChecked(prototype);
            return result == JSObject.SetPrototypeResult.SUCCESS;
        }

        // Call trap: handler.setPrototypeOf(target, prototype)
        JSValue[] args = new JSValue[]{target, prototype == null ? JSNull.INSTANCE : prototype};
        JSValue result = callTrap(runningContext, runningContext, trapFunction, args);
        if (runningContext.hasPendingException()) {
            return false;
        }

        // Convert to boolean
        boolean booleanResult = JSTypeConversions.toBoolean(result).isBooleanTrue();
        if (booleanResult) {
            // Check invariants if target is not extensible
            boolean extensible = targetObject.isExtensible();
            if (runningContext.hasPendingException()) {
                return false;
            }
            if (!extensible) {
                JSObject targetPrototype = targetObject.getPrototype();
                if (runningContext.hasPendingException()) {
                    return false;
                }
                if (!sameValue(targetPrototype, prototype)) {
                    runningContext.throwTypeError(
                            "'setPrototypeOf' on proxy: trap returned truish for setting a new prototype on the non-extensible proxy target");
                    return false;
                }
            }
        }
        return booleanResult;
    }

    @Override
    public boolean setWithResult(JSPropertyKey key, JSValue value) {
        return proxySetInternal(resolveExecutionContext(null), key, value, this, false);
    }

    @Override
    public boolean setWithResult(JSPropertyKey key, JSValue value, JSObject receiver) {
        return proxySetInternal(resolveExecutionContext(null), key, value, receiver, false);
    }

    @Override
    public boolean setWithResult(JSPropertyKey key, JSValue value, JSValue receiver) {
        return proxySetInternal(resolveExecutionContext(null), key, value, receiver, false);
    }

    private void throwFalsishSet(JSContext runningContext, JSPropertyKey key) {
        runningContext
                .throwTypeError("'set' on proxy: trap returned falsish for property '" + key.toPropertyString() + "'");
    }

    /**
     * Throw the TypeError for an assignment that the target has refused, with the reason for it. V8 has it from the
     * object that refused; here the objects are looked at again, which runs no script.
     */
    private void throwSetFailure(JSContext runningContext, JSPropertyKey key, JSValue receiver) {
        String keyName = key.toPropertyString();
        JSObject holder = (JSObject) target;
        while (holder != null && !(holder instanceof JSProxy) && !holder.hasOwnProperty(key)) {
            holder = holder.prototype;
        }
        if (holder instanceof JSProxy proxy) {
            if (proxy.handler.findDataPropertyForDiagnostics(JSPropertyKey.SET) instanceof JSObject) {
                proxy.throwFalsishSet(runningContext, key);
            } else {
                proxy.throwSetFailure(runningContext, key, receiver);
            }
            return;
        }
        JSPropertyDescriptor property = holder == null || holder instanceof JSModuleNamespace
                ? null
                : holder.getOwnPropertyDescriptor(key);
        if (property != null && property.isAccessorDescriptor()) {
            runningContext.throwTypeError("Cannot set property " + keyName + " of " + JSCall.describeValue(holder)
                    + " which has only a getter");
        } else if (property != null && property.isWritable() && receiver instanceof JSProxy) {
            runningContext
                    .throwTypeError("'defineProperty' on proxy: trap returned falsish for property '" + keyName + "'");
        } else if (holder != null) {
            runningContext.throwTypeError("Cannot assign to read only property '" + keyName + "' of "
                    + JSTypeChecking.typeof(receiver) + " '" + JSCall.describeValue(receiver) + "'");
        } else if (receiver instanceof JSProxy proxy && proxy.getOrdinaryTarget().isExtensible()) {
            runningContext
                    .throwTypeError("'defineProperty' on proxy: trap returned falsish for property '" + keyName + "'");
        } else {
            runningContext.throwTypeError("Cannot " + (receiver instanceof JSProxy ? "define" : "add") + " property "
                    + keyName + ", object is not extensible");
        }
    }

    private JSValue toKeyValue(JSPropertyKey key) {
        if (key.isSymbol()) {
            return key.asSymbol();
        }
        return new JSString(key.toPropertyString());
    }

    /**
     * Helper to convert JSObject to JSPropertyDescriptor.
     */
    private JSPropertyDescriptor toPropertyDescriptor(JSObject object) {
        return JSPropertyDescriptor.readDefinition(resolveExecutionContext(null), object);
    }

    @Override
    public String toString() {
        return "[object Proxy]";
    }

    public static JSObject create(JSContext context, JSValue... args) {
        // Proxy requires exactly 2 arguments: target and handler
        if (args.length < 2) {
            return context.throwTypeError("Cannot create proxy with a non-object as target or handler");
        }
        // Target must be an object (since JSFunction extends JSObject, this covers both)
        JSValue target = args[0];
        if (!(target instanceof JSObject) || !(args[1] instanceof JSObject handler)) {
            return context.throwTypeError("Cannot create proxy with a non-object as target or handler");
        }
        // Create Proxy object
        // Note: We don't set the proxy's internal prototype from the target.
        // The proxy intercepts prototype operations via getPrototypeOf/setPrototypeOf traps.
        return new JSProxy(context, target, handler);
    }
}
