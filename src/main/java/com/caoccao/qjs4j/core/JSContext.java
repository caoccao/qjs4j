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

import com.caoccao.qjs4j.builtins.array.ArrayJoinStack;
import com.caoccao.qjs4j.compilation.ast.SourceLocation;
import com.caoccao.qjs4j.core.disposable.JSDisposeCapability;
import com.caoccao.qjs4j.core.error.*;
import com.caoccao.qjs4j.core.eval.CompilationCache;
import com.caoccao.qjs4j.core.eval.EvalRunner;
import com.caoccao.qjs4j.core.eval.GlobalEval;
import com.caoccao.qjs4j.core.function.JSConstructorType;
import com.caoccao.qjs4j.core.function.RandomNumbers;
import com.caoccao.qjs4j.core.global.GlobalLexicalScope;
import com.caoccao.qjs4j.core.interop.JavaInterop;
import com.caoccao.qjs4j.core.iterator.CollectionType;
import com.caoccao.qjs4j.core.module.ModuleLoader;
import com.caoccao.qjs4j.core.property.IterationGuard;
import com.caoccao.qjs4j.core.property.GlobalVariableCache;
import com.caoccao.qjs4j.core.property.JSShape;
import com.caoccao.qjs4j.core.realm.RealmIntrinsics;
import com.caoccao.qjs4j.core.regexp.RegExpCompilationCache;
import com.caoccao.qjs4j.core.regexp.RegExpLegacyStatics;
import com.caoccao.qjs4j.core.regexp.SearchResultsCache;
import com.caoccao.qjs4j.core.runtime.JSValueFactory;
import com.caoccao.qjs4j.core.value.JSStackValue;
import com.caoccao.qjs4j.exceptions.JSErrorException;
import com.caoccao.qjs4j.exceptions.JSException;
import com.caoccao.qjs4j.exceptions.JSRangeErrorException;
import com.caoccao.qjs4j.exceptions.JSVirtualMachineException;
import com.caoccao.qjs4j.utils.unicode.UnicodePropertyResolver;
import com.caoccao.qjs4j.vm.CallFrame;
import com.caoccao.qjs4j.vm.VirtualMachine;

import java.util.*;

/**
 * Represents a JavaScript execution context. Based on QuickJS JSContext structure.
 * <p>
 * A context is an independent JavaScript execution environment with: - Its own global object and built-in objects - Its
 * own module cache - Its own call stack and exception state - Shared runtime resources (atoms, GC, job queue)
 * <p>
 * Multiple contexts can exist in a single runtime, each isolated from the others (separate globals, separate module
 * namespaces).
 */
public final class JSContext implements AutoCloseable {
    /**
     * Upper bound on the failures retained by {@link #recordMicrotaskFailure(Throwable)}, so a repeatedly failing
     * microtask cannot itself become a leak.
     */
    private static final int MAX_RECORDED_MICROTASK_FAILURES = 64;
    /**
     * Arrays whose {@code join} or {@code toLocaleString} is running, by identity: V8's cycle detection.
     */
    private final ArrayJoinStack arrayJoinStack;
    private final Deque<JSStackFrame> callStack;
    private boolean closed;
    // The code compiled from the same source, which its evaluations share
    private final CompilationCache compilationCache;
    // Temporarily holds new.target during native constructor calls
    // so native constructors can check if called directly vs from subclass
    private JSValue constructorNewTarget;
    /** The first layout of a function that is a constructor. */
    private final JSShape constructorShape;
    private JSValue currentThis;
    // Builds error values and their stack traces; see JSErrorReporter
    private final JSErrorReporter errorReporter;
    // Runs source: the eval pipeline; see EvalRunner
    private final EvalRunner evalRunner;
    /**
     * How many module bodies threw instead of running to completion.
     * <p>
     * See {@link #getFailedModuleBodyEvaluationCount()}.
     */
    private int failedModuleBodyEvaluationCount;
    private final List<JSFinalizationRegistry> finalizationRegistries;
    /** The layout of the object that a constructor starts with as its {@code prototype}. */
    private final JSShape functionPrototypeShape;
    /** The first layout of any other function. */
    private final JSShape functionShape;
    // Global declaration tracking for cross-script collision detection
    // Following QuickJS global_var_obj pattern (GlobalDeclarationInstantiation)
    private final GlobalLexicalScope globalLexicalScope;
    /**
     * How many of the module bodies that ran were pulled in to satisfy an import.
     * <p>
     * See {@link #getImportedModuleBodyEvaluationCount()}.
     */
    private int importedModuleBodyEvaluationCount;
    private boolean inCatchHandler;
    private final JSShape initialArrayShape;
    private final JSShape iteratorResultShape;
    private JavaInterop javaInterop;
    private final JSGlobalObject jsGlobalObject;
    private int maxCallDepth;
    private IJSMicrotaskFailureCallback microtaskFailureCallback;
    // Failures that escaped a microtask, oldest first
    private final List<Throwable> microtaskFailures = new ArrayList<>();
    // Microtask queue for promise resolution and async operations
    private final JSMicrotaskQueue microtaskQueue;
    /**
     * How many module bodies have begun executing in this context.
     * <p>
     * See {@link #getModuleBodyEvaluationCount()}.
     */
    private int moduleBodyEvaluationCount;
    // Loads, links and evaluates modules; see ModuleLoader
    private final ModuleLoader moduleLoader;
    private JSValue nativeConstructorNewTarget;
    private JSValue pendingException;
    private IJSPromiseRejectCallback promiseRejectCallback;
    // What Math.random draws from
    private final RandomNumbers randomNumbers = new RandomNumbers();
    // The realm's intrinsic objects and prototype-resolution rules; see RealmIntrinsics
    private final RealmIntrinsics realmIntrinsics;
    // The compiled patterns that RegExp objects with the same source and flags share
    private final RegExpCompilationCache regExpCompilationCache;
    // RegExp.input / .lastMatch / .lastParen / .leftContext / .rightContext / .$1-$9
    private final RegExpLegacyStatics regExpLegacyStatics;
    /** The layout of the array a match returns, as QuickJS keeps it in {@code regexp_result_shape}. */
    private final JSShape regExpResultShape;
    /** The layout of a new regular expression, whose only property is {@code lastIndex}. */
    private final JSShape regExpShape;
    /**
     * The empty shape this realm's objects start from, and the root of the tree of shapes they share. Each realm has
     * its own, so shapes stay confined to the realm's thread like the objects that use them.
     */
    private final JSShape rootShape = JSShape.createRoot();
    private final JSRuntime runtime;
    private final SearchResultsCache searchResultsCache;
    private int stackDepth;
    private boolean strictMode;
    private final UnicodePropertyResolver unicodePropertyResolver;
    // Allocates built-in objects with their prototypes attached; see JSValueFactory
    private final JSValueFactory valueFactory;
    private final VirtualMachine virtualMachine;
    private boolean waitable;

    /**
     * Create a new execution context.
     */
    JSContext(JSRuntime runtime) {
        // Reserve these shared layouts before the root's bounded transition table can fill up.
        this.iteratorResultShape = rootShape.addProperty(JSPropertyKey.VALUE, JSShape.DEFAULT_DATA)
                .addProperty(JSPropertyKey.DONE, JSShape.DEFAULT_DATA);
        this.initialArrayShape = rootShape.addProperty(JSPropertyKey.LENGTH, JSShape.WRITABLE);
        this.regExpResultShape = initialArrayShape.addProperty(JSPropertyKey.INDEX, JSShape.DEFAULT_DATA)
                .addProperty(JSPropertyKey.INPUT, JSShape.DEFAULT_DATA)
                .addProperty(JSPropertyKey.GROUPS, JSShape.DEFAULT_DATA);
        this.regExpShape = rootShape.addProperty(JSPropertyKey.LAST_INDEX, JSShape.WRITABLE);
        this.functionShape = rootShape.addProperty(JSPropertyKey.LENGTH, JSShape.CONFIGURABLE)
                .addProperty(JSPropertyKey.NAME, JSShape.CONFIGURABLE);
        this.constructorShape = functionShape.addProperty(JSPropertyKey.PROTOTYPE, JSShape.WRITABLE);
        this.functionPrototypeShape = rootShape.addProperty(JSPropertyKey.CONSTRUCTOR,
                JSShape.WRITABLE | JSShape.CONFIGURABLE);
        this.callStack = new ArrayDeque<>();
        this.arrayJoinStack = new ArrayJoinStack();
        this.errorReporter = new JSErrorReporter(this);
        this.globalLexicalScope = new GlobalLexicalScope();
        this.waitable = true;
        this.inCatchHandler = false;
        this.finalizationRegistries = new ArrayList<>();
        this.realmIntrinsics = new RealmIntrinsics(this);
        this.jsGlobalObject = new JSGlobalObject(this);
        // The runtime's configured call depth, so JSRuntimeOptions.setMaxCallDepth is a limit the
        // engine actually applies.
        this.maxCallDepth = runtime.getOptions().getMaxCallDepth();
        this.microtaskQueue = new JSMicrotaskQueue(this);
        this.evalRunner = new EvalRunner(this, globalLexicalScope);
        this.moduleLoader = new ModuleLoader(this);
        this.pendingException = null;
        this.runtime = runtime;
        this.unicodePropertyResolver = new UnicodePropertyResolver();
        this.compilationCache = new CompilationCache();
        this.regExpCompilationCache = new RegExpCompilationCache(this);
        this.searchResultsCache = new SearchResultsCache();
        this.regExpLegacyStatics = new RegExpLegacyStatics();
        this.stackDepth = 0;
        this.strictMode = false;
        this.valueFactory = new JSValueFactory(this);
        this.virtualMachine = new VirtualMachine(this);
        this.nativeConstructorNewTarget = null;

        this.currentThis = jsGlobalObject.getGlobalObject();
        initializeGlobalObject();
        if (runtime.getOptions().isJavaInteropEnabled()) {
            getJavaInterop().installGlobals();
        }
    }

    void captureErrorStackTrace() {
        errorReporter.captureErrorStackTrace(callStack);
    }

    public void captureStackTrace(JSObject error) {
        errorReporter.captureStackTrace(error);
    }

    public boolean captureStackTrace(JSObject target, JSObject skipFunction) {
        return errorReporter.captureStackTrace(target, skipFunction);
    }

    public void captureStackTraceOfNewError(JSError error, JSObject skipFunction) {
        errorReporter.captureStackTraceOfNewError(error, skipFunction);
    }

    /** Poll for a host-requested interrupt while executing a native operation in this context. */
    public void checkExecutionInterrupt() {
        virtualMachine.checkExecutionInterruptForNative();
    }

    /**
     * Clear the pending exception in both context and VM. This is needed when an async function catches an exception.
     */
    public void clearAllPendingExceptions() {
        clearPendingException();
        clearErrorStackTrace();
        virtualMachine.clearPendingException();
    }

    private void clearCallStack() {
        callStack.clear();
    }

    public void clearErrorStackTrace() {
        errorReporter.clearErrorStackTrace();
    }

    /**
     * Discard the recorded microtask failures.
     */
    public void clearMicrotaskFailures() {
        microtaskFailures.clear();
    }

    /**
     * Clear the pending exception.
     */
    public void clearPendingException() {
        this.pendingException = null;
    }

    /**
     * Reset the transient execution state an eval activation leaves behind.
     * <p>
     * The stack depth is re-derived from the call stack rather than decremented, so a frame the VM abandoned on an
     * abrupt exit cannot leave the counter drifting.
     */
    public void clearTransientEvalState() {
        stackDepth = callStack.size();
        inCatchHandler = false;
        currentThis = jsGlobalObject.getGlobalObject();
    }

    /**
     * Close this context and release its realm.
     * <p>
     * The post-close contract is that this context owns nothing: every collection it holds is empty, every cached
     * intrinsic and host callback is dropped, and the global object is stripped of its properties and its prototype. An
     * embedder that keeps a reference to the context, to the global object, or to a value it read out of the realm
     * therefore retains that one object and not the realm graph behind it.
     * <p>
     * Clearing a selection of collections is not enough for that claim. The global object alone reaches every
     * intrinsic, every constructor and everything a script attached to {@code globalThis}, so leaving it populated left
     * the entire realm reachable through a closed context — as did the declaration tables, the cached prototypes and
     * the host callbacks.
     * <p>
     * Idempotent: a second call does nothing.
     */
    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        // Before the queue is cleared: a wait that another agent notifies enqueues a job here, and one that stayed
        // would take a notification from a context that is still open.
        runtime.getAtomicsObject().cancelAsyncWaits(this);
        // Clear all caches
        moduleLoader.clearModuleCache();
        clearCallStack();
        clearPendingException();
        clearErrorStackTrace();
        // State that would otherwise outlive close(): pending promise reactions would be abandoned
        // with no callback, and the realm's binding tables, iterator prototypes, finalization
        // registries and import.meta cache would all stay reachable through the
        // context object.
        microtaskQueue.clear();
        globalLexicalScope.clear();
        finalizationRegistries.clear();
        microtaskFailures.clear();
        // Host callbacks: an embedder's listener can reach arbitrary application state.
        microtaskFailureCallback = null;
        promiseRejectCallback = null;
        if (javaInterop != null) {
            javaInterop.clear();
            javaInterop = null;
        }
        // Cached intrinsics. Each one is a live handle on the realm.
        realmIntrinsics.release();
        // Transient execution values.
        constructorNewTarget = null;
        nativeConstructorNewTarget = null;
        currentThis = null;
        compilationCache.release();
        regExpCompilationCache.release();
        searchResultsCache.release();
        // RegExp legacy static state holds the last subject string, which can be arbitrarily large.
        regExpLegacyStatics.release();
        virtualMachine.reset();
        // Last: everything above may still need the realm while it runs.
        jsGlobalObject.getGlobalObject().releaseProperties();
        // Remove from runtime
        runtime.destroyContext(this);
    }

    public boolean consumeGlobalFunctionBindingInitialization(String name) {
        return globalLexicalScope.consumeFunctionBindingInitialization(name);
    }

    public boolean consumeScheduledDirectEvalCall() {
        return evalRunner.consumeScheduledDirectEvalCall();
    }

    /**
     * The {@code import.meta} object of the last module that was loaded under a name. Before there is one, the object
     * that the next module of the name will have, for the host to add properties to.
     *
     * @param filename
     *            the module's file name
     * @return the module's {@code import.meta}
     */
    public JSObject createImportMetaObject(String filename) {
        return moduleLoader.createImportMetaObject(filename);
    }

    /**
     * Create an ordinary iterator result in this realm. Each result owns its value slots; its shape supplies the
     * writable, enumerable and configurable attributes of both properties.
     */
    public JSObject createIteratorResult(JSValue value, boolean done) {
        JSObject result = createJSObject();
        result.shape = iteratorResultShape;
        result.propertyValues = new JSValue[]{value != null ? value : JSUndefined.INSTANCE, JSBoolean.valueOf(done)};
        return result;
    }

    public JSAggregateError createJSAggregateError(String message) {
        return valueFactory.initializeError(new JSAggregateError(this, message));
    }

    /**
     * Create a new JSArray with proper prototype chain. Sets the array's prototype to Array.prototype from the global
     * object.
     *
     * @return A new JSArray instance with prototype set
     */
    public JSArray createJSArray() {
        return valueFactory.createJSArray();
    }

    /**
     * Create a new JSArray of numbers, taking ownership of a freshly allocated array of them.
     */
    public JSArray createJSArray(double[] ownedNumbers) {
        return valueFactory.initializeArray(new JSArray(this, ownedNumbers));
    }

    /**
     * Create a new JSArray from consecutive values of a larger array, such as the operand stack or a call's arguments,
     * with the proper prototype chain.
     *
     * @param source
     *            The array to read; the new array does not keep it
     * @param start
     *            Index of the first value
     * @param count
     *            Number of values
     * @return A new JSArray instance with prototype set
     */
    public JSArray createJSArray(JSStackValue[] source, int start, int count) {
        return valueFactory.initializeArray(new JSArray(this, source, start, count));
    }

    /**
     * Create a new JSArray with specified values and proper prototype chain. Sets the array's prototype to
     * Array.prototype from the global object.
     *
     * @param values
     *            Initial values of the array
     * @return A new JSArray instance with prototype set
     */
    public JSArray createJSArray(JSValue... values) {
        return valueFactory.initializeArray(new JSArray(this, values));
    }

    /**
     * Create a new JSArray taking ownership of a freshly allocated values array. Internal fast path to avoid an extra
     * defensive copy in hot built-in paths. An array of a subclass of {@link JSValue} is copied all the same.
     */
    public JSArray createJSArray(JSValue[] values, boolean takeOwnership) {
        return valueFactory.initializeArray(new JSArray(this, values, takeOwnership));
    }

    /**
     * Create a new JSArray with specified length and proper prototype chain. Sets the array's prototype to
     * Array.prototype from the global object.
     *
     * @param length
     *            Initial length of the array; must be in {@code [0, 2^32 - 1]}
     * @return A new JSArray instance with prototype set
     * @throws JSRangeErrorException
     *             when {@code length} is not a valid ECMAScript array length
     */
    public JSArray createJSArray(long length) {
        return valueFactory.createJSArray(length);
    }

    /**
     * Create a new JSArray with specified length, capacity, and proper prototype chain. Sets the array's prototype to
     * Array.prototype from the global object.
     *
     * @param length
     *            Initial length of the array; must be in {@code [0, 2^32 - 1]}
     * @param capacity
     *            Initial capacity of the array
     * @return A new JSArray instance with prototype set
     * @throws JSRangeErrorException
     *             when {@code length} is not a valid ECMAScript array length
     */
    public JSArray createJSArray(long length, int capacity) {
        return valueFactory.initializeArray(new JSArray(this, length, capacity));
    }

    /**
     * Create a new JSArrayBuffer with proper prototype chain.
     *
     * @param byteLength
     *            The length in bytes
     * @return A new JSArrayBuffer instance with prototype set
     */
    public JSArrayBuffer createJSArrayBuffer(long byteLength) {
        return valueFactory.initializePrototype(new JSArrayBuffer(this, byteLength), JSArrayBuffer.NAME);
    }

    /**
     * Create a new resizable JSArrayBuffer with proper prototype chain.
     *
     * @param byteLength
     *            The initial length in bytes
     * @param maxByteLength
     *            The maximum length in bytes, or -1 for non-resizable
     * @return A new JSArrayBuffer instance with prototype set
     */
    public JSArrayBuffer createJSArrayBuffer(long byteLength, long maxByteLength) {
        return valueFactory.initializePrototype(new JSArrayBuffer(this, byteLength, maxByteLength), JSArrayBuffer.NAME);
    }

    /**
     * ES2024 7.3.34 ArraySpeciesCreate(originalArray, length). Following QuickJS JS_ArraySpeciesCreate.
     *
     * @return the new array-like object, or null if an exception was set on context
     */
    public JSValue createJSArraySpecies(JSObject originalArray, long length) {
        JSValue constructor = findArraySpecies(originalArray);
        return constructor == null ? null : createJSArraySpecies(constructor, length);
    }

    /**
     * The second half of ArraySpeciesCreate.
     *
     * @param constructor
     *            what {@link #findArraySpecies} has found
     * @return the new array-like object, or null if an exception was set on context
     */
    public JSValue createJSArraySpecies(JSValue constructor, long length) {
        return valueFactory.createJSArraySpecies(constructor, length);
    }

    public JSBigInt64Array createJSBigInt64Array(IJSArrayBuffer buffer, long byteOffset, long length) {
        return valueFactory.initializeTypedArray(new JSBigInt64Array(this, buffer, byteOffset, length));
    }

    /**
     * Create a new JSBigInt64Array with proper prototype chain.
     *
     * @param length
     *            The length of the array
     * @return A new JSBigInt64Array instance with prototype set
     */
    public JSBigInt64Array createJSBigInt64Array(long length) {
        return valueFactory.initializeTypedArray(new JSBigInt64Array(this, length));
    }

    public JSBigIntObject createJSBigIntObject(JSBigInt value) {
        return valueFactory.initializePrototype(new JSBigIntObject(this, value), JSBigIntObject.NAME);
    }

    public JSBigUint64Array createJSBigUint64Array(IJSArrayBuffer buffer, long byteOffset, long length) {
        return valueFactory.initializeTypedArray(new JSBigUint64Array(this, buffer, byteOffset, length));
    }

    /**
     * Create a new JSBigUint64Array with proper prototype chain.
     *
     * @param length
     *            The length of the array
     * @return A new JSBigUint64Array instance with prototype set
     */
    public JSBigUint64Array createJSBigUint64Array(long length) {
        return valueFactory.initializeTypedArray(new JSBigUint64Array(this, length));
    }

    public JSBooleanObject createJSBooleanObject(JSBoolean value) {
        return valueFactory.initializePrototype(new JSBooleanObject(this, value), JSBooleanObject.NAME);
    }

    /**
     * Create a new JSDataView with proper prototype chain.
     *
     * @param buffer
     *            The ArrayBuffer to view
     * @param byteOffset
     *            The offset in bytes
     * @param byteLength
     *            The length in bytes
     * @return A new JSDataView instance with prototype set
     */
    public JSDataView createJSDataView(IJSArrayBuffer buffer, long byteOffset, long byteLength) {
        return valueFactory.initializePrototype(new JSDataView(this, buffer, byteOffset, byteLength), JSDataView.NAME);
    }

    /**
     * Create a new JSDate with proper prototype chain.
     *
     * @param timeValue
     *            The time value in milliseconds
     * @return A new JSDate instance with prototype set
     */
    public JSDate createJSDate(double timeValue) {
        return valueFactory.createJSDate(timeValue);
    }

    public JSDisposableStack createJSDisposableStack() {
        return valueFactory.initializePrototype(new JSDisposableStack(this), JSDisposableStack.NAME);
    }

    /**
     * Create the dispose capability of a scope with {@code using} declarations, whose methods its compiled code calls.
     *
     * @return a capability with no resources
     */
    public JSDisposeCapability createJSDisposeCapability() {
        return new JSDisposeCapability(this, realmIntrinsics.getDisposeCapabilityPrototype());
    }

    public JSError createJSError(String message) {
        return valueFactory.initializeError(new JSError(this, message));
    }

    public JSEvalError createJSEvalError(String message) {
        return valueFactory.initializeError(new JSEvalError(this, message));
    }

    public JSFloat16Array createJSFloat16Array(IJSArrayBuffer buffer, long byteOffset, long length) {
        return valueFactory.initializeTypedArray(new JSFloat16Array(this, buffer, byteOffset, length));
    }

    /**
     * Create a new JSFloat16Array with proper prototype chain.
     *
     * @param length
     *            The length of the array
     * @return A new JSFloat16Array instance with prototype set
     */
    public JSFloat16Array createJSFloat16Array(long length) {
        return valueFactory.initializeTypedArray(new JSFloat16Array(this, length));
    }

    public JSFloat32Array createJSFloat32Array(IJSArrayBuffer buffer, long byteOffset, long length) {
        return valueFactory.initializeTypedArray(new JSFloat32Array(this, buffer, byteOffset, length));
    }

    /**
     * Create a new JSFloat32Array with proper prototype chain.
     *
     * @param length
     *            The length of the array
     * @return A new JSFloat32Array instance with prototype set
     */
    public JSFloat32Array createJSFloat32Array(long length) {
        return valueFactory.initializeTypedArray(new JSFloat32Array(this, length));
    }

    public JSFloat64Array createJSFloat64Array(IJSArrayBuffer buffer, long byteOffset, long length) {
        return valueFactory.initializeTypedArray(new JSFloat64Array(this, buffer, byteOffset, length));
    }

    /**
     * Create a new JSFloat64Array with proper prototype chain.
     *
     * @param length
     *            The length of the array
     * @return A new JSFloat64Array instance with prototype set
     */
    public JSFloat64Array createJSFloat64Array(long length) {
        return valueFactory.initializeTypedArray(new JSFloat64Array(this, length));
    }

    public JSInt16Array createJSInt16Array(IJSArrayBuffer buffer, long byteOffset, long length) {
        return valueFactory.initializeTypedArray(new JSInt16Array(this, buffer, byteOffset, length));
    }

    /**
     * Create a new JSInt16Array with proper prototype chain.
     *
     * @param length
     *            The length of the array
     * @return A new JSInt16Array instance with prototype set
     */
    public JSInt16Array createJSInt16Array(long length) {
        return valueFactory.initializeTypedArray(new JSInt16Array(this, length));
    }

    public JSInt32Array createJSInt32Array(IJSArrayBuffer buffer, long byteOffset, long length) {
        return valueFactory.initializeTypedArray(new JSInt32Array(this, buffer, byteOffset, length));
    }

    /**
     * Create a new JSInt32Array with proper prototype chain.
     *
     * @param length
     *            The length of the array
     * @return A new JSInt32Array instance with prototype set
     */
    public JSInt32Array createJSInt32Array(long length) {
        return valueFactory.initializeTypedArray(new JSInt32Array(this, length));
    }

    public JSInt8Array createJSInt8Array(IJSArrayBuffer buffer, long byteOffset, long length) {
        return valueFactory.initializeTypedArray(new JSInt8Array(this, buffer, byteOffset, length));
    }

    /**
     * Create a new JSInt8Array with proper prototype chain.
     *
     * @param length
     *            The length of the array
     * @return A new JSInt8Array instance with prototype set
     */
    public JSInt8Array createJSInt8Array(long length) {
        return valueFactory.initializeTypedArray(new JSInt8Array(this, length));
    }

    /**
     * Create a new JSMap with proper prototype chain.
     *
     * @return A new JSMap instance with prototype set
     */
    public JSMap createJSMap() {
        return valueFactory.initializePrototype(new JSMap(this), JSMap.NAME);
    }

    public JSNumberObject createJSNumberObject(JSNumber value) {
        return valueFactory.initializePrototype(new JSNumberObject(this, value), JSNumberObject.NAME);
    }

    /**
     * Create a new JSObject with proper prototype chain. Sets the object's prototype to Object.prototype from the
     * global object.
     *
     * @return A new JSObject instance with prototype set
     */
    public JSObject createJSObject() {
        return valueFactory.createJSObject();
    }

    /**
     * Create a new JSPromise with proper prototype chain.
     *
     * @return A new JSPromise instance with prototype set
     */
    public JSPromise createJSPromise() {
        return valueFactory.createJSPromise();
    }

    public JSRangeError createJSRangeError(String message) {
        return valueFactory.initializeError(new JSRangeError(this, message));
    }

    public JSReferenceError createJSReferenceError(String message) {
        return valueFactory.initializeError(new JSReferenceError(this, message));
    }

    /** Create another regular expression with the pattern and the flags of one. */
    public JSRegExp createJSRegExp(JSRegExp template) {
        return valueFactory.createJSRegExp(template);
    }

    /**
     * Create a new JSRegExp with proper prototype chain.
     *
     * @param pattern
     *            The regular expression pattern
     * @param flags
     *            The regular expression flags
     * @return A new JSRegExp instance with prototype set
     */
    public JSRegExp createJSRegExp(String pattern, String flags) {
        return valueFactory.createJSRegExp(pattern, flags);
    }

    /**
     * Create a new JSSet with proper prototype chain.
     *
     * @return A new JSSet instance with prototype set
     */
    public JSSet createJSSet() {
        return valueFactory.initializePrototype(new JSSet(this), JSSet.NAME);
    }

    public JSStringObject createJSStringObject() {
        return valueFactory.initializePrototype(new JSStringObject(this), JSStringObject.NAME);
    }

    public JSStringObject createJSStringObject(JSString value) {
        return valueFactory.initializePrototype(new JSStringObject(this, value), JSStringObject.NAME);
    }

    public JSSuppressedError createJSSuppressedError(String message) {
        return valueFactory.initializeError(new JSSuppressedError(this, message));
    }

    public JSSymbolObject createJSSymbolObject(JSSymbol value) {
        return valueFactory.initializePrototype(new JSSymbolObject(this, value), JSSymbolObject.NAME);
    }

    public JSSyntaxError createJSSyntaxError(String message) {
        return valueFactory.initializeError(new JSSyntaxError(this, message));
    }

    public JSTypeError createJSTypeError(String message) {
        return valueFactory.initializeError(new JSTypeError(this, message));
    }

    public JSUint16Array createJSUint16Array(IJSArrayBuffer buffer, long byteOffset, long length) {
        return valueFactory.initializeTypedArray(new JSUint16Array(this, buffer, byteOffset, length));
    }

    /**
     * Create a new JSUint16Array with proper prototype chain.
     *
     * @param length
     *            The length of the array
     * @return A new JSUint16Array instance with prototype set
     */
    public JSUint16Array createJSUint16Array(long length) {
        return valueFactory.initializeTypedArray(new JSUint16Array(this, length));
    }

    public JSUint32Array createJSUint32Array(IJSArrayBuffer buffer, long byteOffset, long length) {
        return valueFactory.initializeTypedArray(new JSUint32Array(this, buffer, byteOffset, length));
    }

    /**
     * Create a new JSUint32Array with proper prototype chain.
     *
     * @param length
     *            The length of the array
     * @return A new JSUint32Array instance with prototype set
     */
    public JSUint32Array createJSUint32Array(long length) {
        return valueFactory.initializeTypedArray(new JSUint32Array(this, length));
    }

    public JSUint8Array createJSUint8Array(IJSArrayBuffer buffer, long byteOffset, long length) {
        return valueFactory.initializeTypedArray(new JSUint8Array(this, buffer, byteOffset, length));
    }

    /**
     * Create a new JSUint8Array with proper prototype chain.
     *
     * @param length
     *            The length of the array
     * @return A new JSUint8Array instance with prototype set
     */
    public JSUint8Array createJSUint8Array(long length) {
        return valueFactory.initializeTypedArray(new JSUint8Array(this, length));
    }

    public JSUint8ClampedArray createJSUint8ClampedArray(IJSArrayBuffer buffer, long byteOffset, long length) {
        return valueFactory.initializeTypedArray(new JSUint8ClampedArray(this, buffer, byteOffset, length));
    }

    /**
     * Create a new JSUint8ClampedArray with proper prototype chain.
     *
     * @param length
     *            The length of the array
     * @return A new JSUint8ClampedArray instance with prototype set
     */
    public JSUint8ClampedArray createJSUint8ClampedArray(long length) {
        return valueFactory.initializeTypedArray(new JSUint8ClampedArray(this, length));
    }

    public JSURIError createJSURIError(String message) {
        return valueFactory.initializeError(new JSURIError(this, message));
    }

    /**
     * Create a new JSWeakMap with proper prototype chain.
     *
     * @return A new JSWeakMap instance with prototype set
     */
    public JSWeakMap createJSWeakMap() {
        return valueFactory.initializePrototype(new JSWeakMap(this), JSWeakMap.NAME);
    }

    /**
     * Create a new JSWeakSet with proper prototype chain.
     *
     * @return A new JSWeakSet instance with prototype set
     */
    public JSWeakSet createJSWeakSet() {
        return valueFactory.initializePrototype(new JSWeakSet(this), JSWeakSet.NAME);
    }

    /**
     * Create the array {@code RegExp.prototype.exec} returns.
     *
     * @param captures
     *            The matched text and the captures; the array takes ownership
     * @param index
     *            Where the match starts
     * @param input
     *            The subject
     * @param groups
     *            The named groups, or undefined
     * @return A new JSArray instance with prototype set
     */
    public JSArray createRegExpResult(JSValue[] captures, int index, JSString input, JSValue groups) {
        JSValue[] properties = {JSNumber.of(captures.length), JSNumber.of(index), input, groups};
        return valueFactory.initializeArray(new JSArray(this, regExpResultShape, properties, captures));
    }

    void defineStack(JSObject target) {
        errorReporter.defineStack(target);
    }

    /**
     * Where the code about to be evaluated by {@code eval} is evaluated, for its stack frames.
     *
     * @return {@code eval at caller (location)}, or null when no script frame is calling
     */
    public String describeEvalOrigin() {
        return errorReporter.describeEvalOrigin();
    }

    /**
     * Enqueue a microtask to be executed.
     *
     * @param microtask
     *            The microtask to enqueue
     */
    public void enqueueMicrotask(JSMicrotaskQueue.Microtask microtask) {
        microtaskQueue.enqueue(microtask);
    }

    /**
     * Enqueue a microtask that belongs to an evaluation.
     *
     * @param evaluation
     *            the evaluation, or null for none
     * @param microtask
     *            the microtask to enqueue
     */
    public void enqueueMicrotask(PendingEvaluation evaluation, JSMicrotaskQueue.Microtask microtask) {
        microtaskQueue.enqueue(evaluation == null || !evaluation.isPending()
                ? microtask
                : () -> evaluation.run(runtime, microtask::execute));
    }

    /**
     * Enter strict mode.
     */
    public void enterStrictMode() {
        this.strictMode = true;
    }

    /**
     * Evaluate JavaScript code in this context.
     * <p>
     * In full implementation, this would: 1. Parse the source code 2. Compile to bytecode 3. Execute the bytecode 4.
     * Return the completion value
     *
     * @param code
     *            JavaScript source code
     * @return The completion value, or exception if eval throws
     */
    public JSValue eval(String code) {
        return evalRunner.evalOrThrow(evalRunner.eval(code, "<eval>", false, false, false, false));
    }

    /**
     * Evaluate code with source location information.
     *
     * @param code
     *            JavaScript source code
     * @param filename
     *            Source filename for stack traces
     * @param isModule
     *            Whether to evaluate as module (vs script)
     * @return The completion value, which is undefined for a module with an export declaration; for one with a
     *         top-level await that is still waiting once the jobs have run, such as on a timer the host has yet to run,
     *         the promise of its completion
     */
    public JSValue eval(String code, String filename, boolean isModule) {
        return evalRunner.evalOrThrow(evalRunner.eval(code, filename, isModule, false, false, false));
    }

    /**
     * Eval js value.
     *
     * @param code
     *            the code
     * @param filename
     *            the filename
     * @param isModule
     *            the is module
     * @param isDirectEval
     *            the is direct eval
     * @return the js value
     */
    public JSValue eval(String code, String filename, boolean isModule, boolean isDirectEval) {
        return evalRunner.evalOrThrow(evalRunner.eval(code, filename, isModule, isDirectEval, false, false));
    }

    /**
     * Evaluate code as a direct eval of the JavaScript function that is running, whose variables it sees and whose
     * variable environment its vars are in, or as an indirect eval when none is.
     *
     * @param code
     *            the source
     * @param filename
     *            the name the code gives as its own
     * @param inheritedStrictMode
     *            whether the code is strict without a directive of its own. It always is when the running function is.
     * @return the completion value
     * @throws JSException
     *             when the code fails, or when the running function cannot show its variables. That is only possible if
     *             it has {@linkplain JSRuntimeOptions#setLoopCompilationThreshold generated code} and the host has not
     *             been called by a call, but by a getter, a conversion or an iterator. The function runs without such
     *             code from then on.
     */
    public JSValue evalDirect(String code, String filename, boolean inheritedStrictMode) {
        requireOpen();
        return GlobalEval.evaluateDirect(this, code, filename, inheritedStrictMode);
    }

    public JSValue evalIndirect(String code, String filename) {
        return evalRunner.evalOrThrow(evalRunner.eval(code, filename, false, true, false, false));
    }

    /** The eval pipeline, for the {@code eval} function. */
    public EvalRunner evalRunner() {
        return evalRunner;
    }

    public JSValue evalWithProgramLexicalsAsLocals(String code, String filename, boolean isModule) {
        return evalRunner.evalOrThrow(evalRunner.eval(code, filename, isModule, false, true, true));
    }

    /**
     * Exit strict mode.
     */
    public void exitStrictMode() {
        this.strictMode = false;
    }

    /**
     * The first half of ArraySpeciesCreate, which can run script.
     *
     * @return the constructor, undefined for an ordinary array that no script has seen yet, or null if an exception was
     *         set on context
     */
    public JSValue findArraySpecies(JSObject originalArray) {
        return valueFactory.findArraySpecies(originalArray);
    }

    /**
     * The name of the script or module that the running code is in, which a specifier in the code is relative to
     * (ES2024 9.4.1 GetActiveScriptOrModule). A function keeps the name of the one that it was created in.
     *
     * @return the name, or null when there is none
     */
    public String getActiveFilename() {
        CallFrame frame = virtualMachine.getCurrentFrame();
        String filename = frame == null ? null : frame.getFunction().getImportMetaFilename();
        if (filename != null && !filename.isEmpty() && !filename.startsWith("<")) {
            return filename;
        }
        JSStackFrame stackFrame = getCurrentStackFrame();
        return stackFrame != null ? stackFrame.filename() : null;
    }

    /**
     * What tells whether iterating an array of this realm runs only the engine's own code.
     *
     * @return the guard, or null before the realm has finished initializing
     */
    public IterationGuard getArrayIterationGuard() {
        return realmIntrinsics.getArrayIterationGuard();
    }

    /**
     * The arrays whose {@code join} or {@code toLocaleString} is running in this realm. A join that meets an array
     * already on it renders that array as the empty string, as V8 does, instead of recursing until the stack overflows.
     *
     * @return the set, by identity
     */
    public Set<JSObject> getArrayJoinStack() {
        return arrayJoinStack;
    }

    /**
     * {@code %Array.prototype.values%}, the {@code @@iterator} of every arguments object.
     *
     * @return the intrinsic, or null before the realm has finished initializing
     */
    public JSObject getArrayPrototypeValuesIntrinsic() {
        return realmIntrinsics.getArrayPrototypeValues();
    }

    public JSObject getAsyncFunctionConstructor() {
        return realmIntrinsics.getAsyncFunctionConstructor();
    }

    public JSObject getAsyncGeneratorFunctionPrototype() {
        return realmIntrinsics.getAsyncGeneratorFunctionPrototype();
    }

    public JSObject getAsyncGeneratorPrototype() {
        return realmIntrinsics.getAsyncGeneratorPrototype();
    }

    public JSObject getCachedArrayPrototype() {
        return realmIntrinsics.getCachedArrayPrototype();
    }

    public JSObject getCachedDatePrototype() {
        return realmIntrinsics.getCachedDatePrototype();
    }

    public JSObject getCachedErrorConstructor() {
        return realmIntrinsics.getCachedErrorConstructor();
    }

    public JSObject getCachedPromisePrototype() {
        return realmIntrinsics.getCachedPromisePrototype();
    }

    public JSObject getCachedRegExpConstructor() {
        return realmIntrinsics.getCachedRegExpConstructor();
    }

    public JSObject getCachedRegExpPrototype() {
        return realmIntrinsics.getCachedRegExpPrototype();
    }

    /**
     * Get the full call stack.
     */
    public List<JSStackFrame> getCallStack() {
        return new ArrayList<>(callStack);
    }

    /** The code this realm has compiled from strings. */
    public CompilationCache getCompilationCache() {
        return compilationCache;
    }

    /**
     * The {@code new.target} of the native constructor that is running. Script reads its own from its frame, and what
     * script calls is not being constructed, so this is null while script runs.
     */
    public JSValue getConstructorNewTarget() {
        return constructorNewTarget;
    }

    /**
     * Get the current stack frame.
     */
    public JSStackFrame getCurrentStackFrame() {
        return callStack.peek();
    }

    /**
     * Get the current 'this' binding.
     */
    public JSValue getCurrentThis() {
        return currentThis;
    }

    /**
     * The collator {@code String.prototype.localeCompare} made for the given default locale, if it made one.
     *
     * @param locale
     *            the JVM's current default locale
     * @return the cached collator, or null when none was made for this locale
     */
    public JSValue getDefaultLocaleCompareCollator(Locale locale) {
        return realmIntrinsics.getDefaultLocaleCompareCollator(locale);
    }

    public List<StackTraceElement> getErrorStackTrace() {
        return errorReporter.getErrorStackTrace();
    }

    /** {@code %Function.prototype%}, or null until the realm has finished initializing. */
    public JSObject getFunctionPrototype() {
        return realmIntrinsics.getFunctionPrototype();
    }

    /** The layout of the object that a constructor starts with as its {@code prototype}. */
    JSShape getFunctionPrototypeShape() {
        return functionPrototypeShape;
    }

    public JSContext getFunctionRealm(JSObject constructor) {
        return realmIntrinsics.getFunctionRealm(constructor);
    }

    /**
     * The shared layout of a function with its first properties: the length, the name and a constructor's prototype.
     */
    JSShape getFunctionShape(boolean constructor) {
        return constructor ? constructorShape : functionShape;
    }

    public JSObject getGeneratorFunctionPrototype() {
        return realmIntrinsics.getGeneratorFunctionPrototype();
    }

    /**
     * The cell of a global lexical binding, which a {@link GlobalVariableCache} keeps.
     *
     * @param name
     *            the name
     * @return the cell, or null when the name has no global lexical binding
     */
    public GlobalLexicalScope.Binding getGlobalLexicalBinding(String name) {
        return globalLexicalScope.getBinding(name);
    }

    /**
     * Get the names currently bound in the realm's global lexical scope.
     * <p>
     * Exposed so an embedder — and this project's own tests — can observe that {@link #close()} actually releases realm
     * state.
     *
     * @return a snapshot of the global lexical binding names
     */
    public Set<String> getGlobalLexicalBindingNames() {
        return globalLexicalScope.getBindingNames();
    }

    /**
     * A count that moves whenever a name gains a global lexical binding, which shadows a property of the global object
     * of the same name.
     *
     * @return the epoch
     */
    public int getGlobalLexicalEpoch() {
        return globalLexicalScope.getEpoch();
    }

    public JSObject getGlobalObject() {
        return jsGlobalObject.getGlobalObject();
    }

    /**
     * How many of the module bodies counted by {@link #getModuleBodyEvaluationCount()} belong to modules pulled in to
     * satisfy an import.
     * <p>
     * The difference between the two counts is what a host needs to distinguish a graph that failed to link from one
     * that linked and then threw. A module whose import cannot be resolved may still have evaluated the dependency it
     * imports <em>from</em> — so "something ran" does not mean the module the host asked for ran. When the two counts
     * differ, it did.
     *
     * @return the number of imported module bodies that have started executing
     */
    public int getImportedModuleBodyEvaluationCount() {
        return importedModuleBodyEvaluationCount;
    }

    /** The shared layout of an array with just its writable, non-enumerable, non-configurable length. */
    JSShape getInitialArrayShape() {
        return initialArrayShape;
    }

    /** The key of the formatter that {@code Intl.NumberFormat.call(object)} leaves in an object of this realm. */
    public JSSymbol getIntlFallbackSymbol() {
        return realmIntrinsics.getIntlFallbackSymbol();
    }

    public String getIntrinsicDefaultPrototypeName(JSFunction function) {
        return realmIntrinsics.getIntrinsicDefaultPrototypeName(function);
    }

    /**
     * The realm's intrinsic global constructor or namespace object with this name ({@code %Array%}, {@code %JSON%}),
     * unaffected by later assignments to the global binding.
     *
     * @param name
     *            the global name, such as {@code "Array"}
     * @return the intrinsic, or null when the realm has none by that name
     */
    public JSObject getIntrinsicGlobal(String name) {
        return realmIntrinsics.getIntrinsicGlobal(name);
    }

    /**
     * The realm's intrinsic {@code %Promise%}: the constructor PromiseResolve compares a promise's {@code constructor}
     * with, to decide whether {@code await} can use the promise as it is.
     *
     * @return the constructor, or null before the global object is populated
     */
    public JSObject getIntrinsicPromiseConstructor() {
        return realmIntrinsics.getCachedPromiseConstructor();
    }

    /**
     * The {@code prototype} of the realm's intrinsic constructor with this name ({@code %Array.prototype%}), unaffected
     * by later assignments to the global binding.
     *
     * @param constructorName
     *            the constructor's global name, such as {@code "Array"}
     * @return the prototype, or null when the realm has no such constructor
     */
    public JSObject getIntrinsicPrototypeByName(String constructorName) {
        return realmIntrinsics.getIntrinsicPrototypeByName(constructorName);
    }

    /** The realm's intrinsic {@code %Promise.prototype.then%}, or null outside of the lifetime of the realm. */
    public JSValue getIntrinsicThen() {
        return realmIntrinsics.getIntrinsicThen();
    }

    /** What tells whether iterating such a collection runs only the engine's own code, or null during startup. */
    public IterationGuard getIterationGuard(CollectionType type) {
        return realmIntrinsics.getIterationGuard(type);
    }

    public JSObject getIteratorPrototype(String tag) {
        return realmIntrinsics.getIteratorPrototype(tag);
    }

    public Collection<JSObject> getIteratorPrototypes() {
        return realmIntrinsics.getIteratorPrototypes();
    }

    /**
     * The Java class and object bridge belonging to this context. Obtaining it does not install script globals.
     *
     * @return the bridge
     */
    public JavaInterop getJavaInterop() {
        requireOpen();
        if (javaInterop == null) {
            javaInterop = new JavaInterop(this);
        }
        return javaInterop;
    }

    public JSGlobalObject getJSGlobalObject() {
        return jsGlobalObject;
    }

    /**
     * The maximum number of nested activations in this context.
     *
     * @return the maximum call depth
     */
    public int getMaxCallDepth() {
        return maxCallDepth;
    }

    /**
     * The maximum call depth.
     *
     * @return the maximum number of nested activations
     * @deprecated use {@link #getMaxCallDepth()}
     */
    @Deprecated
    public int getMaxStackDepth() {
        return maxCallDepth;
    }

    /**
     * Get the callback that observes failures escaping a microtask.
     *
     * @return the callback, or {@code null} when none is installed
     */
    public IJSMicrotaskFailureCallback getMicrotaskFailureCallback() {
        return microtaskFailureCallback;
    }

    /**
     * Get the failures that escaped a microtask, oldest first.
     * <p>
     * The list is capped so a repeatedly failing microtask cannot itself become a leak; once it is full the oldest
     * entries are dropped.
     *
     * @return a snapshot of the recorded failures
     */
    public List<Throwable> getMicrotaskFailures() {
        return new ArrayList<>(microtaskFailures);
    }

    /**
     * Get the microtask queue for this context.
     */
    public JSMicrotaskQueue getMicrotaskQueue() {
        return microtaskQueue;
    }

    /**
     * How many module bodies have begun executing in this context.
     * <p>
     * ECMAScript loads, links and evaluates a module graph as three stages, and a conformance suite's negative module
     * tests declare which of the three they fail in. This engine still performs all three inside one {@code eval}, so a
     * host that has to tell them apart cannot do it by catching the error alone: a link failure and an evaluation
     * failure can carry the same constructor. The count moves exactly once per module body, at the point where that
     * module's imports have all been resolved and its own code is about to run, so a host can ask the one question the
     * stages differ on — whether anything was evaluated at all.
     * <p>
     * It counts every module body in the graph, dependencies included, and never decreases.
     *
     * @return the number of module bodies that have started executing
     */
    public int getModuleBodyEvaluationCount() {
        return moduleBodyEvaluationCount;
    }

    public JSValue getNativeConstructorNewTarget() {
        return nativeConstructorNewTarget;
    }

    public JSObject getObjectPrototype() {
        return realmIntrinsics.getObjectPrototype();
    }

    public JSValue getPendingException() {
        return pendingException;
    }

    /**
     * The intrinsic prototype a property read on a primitive starts at ({@code %String.prototype%} for a string, and so
     * on): the prototype of the wrapper {@code ToObject} would make.
     *
     * @param value
     *            the primitive
     * @return the prototype, or null for an object, null or undefined, or before the realm is initialized
     */
    public JSObject getPrimitivePrototype(JSValue value) {
        return realmIntrinsics.getPrimitivePrototype(value);
    }

    public IJSPromiseRejectCallback getPromiseRejectCallback() {
        return promiseRejectCallback;
    }

    public JSObject getPrototypeFromConstructor(JSObject constructor, String intrinsicDefaultPrototypeName) {
        return realmIntrinsics.getPrototypeFromConstructor(constructor, intrinsicDefaultPrototypeName);
    }

    /** The generator behind the realm's {@code Math.random}. */
    public RandomNumbers getRandomNumbers() {
        return randomNumbers;
    }

    /** The compiled patterns that the regular expressions of this realm share. */
    public RegExpCompilationCache getRegExpCompilationCache() {
        return regExpCompilationCache;
    }

    public String getRegExpLegacyCapture(int captureIndex) {
        return regExpLegacyStatics.getCapture(captureIndex);
    }

    public String getRegExpLegacyInput() {
        return regExpLegacyStatics.getInput();
    }

    public String getRegExpLegacyLastMatch() {
        return regExpLegacyStatics.getLastMatch();
    }

    public String getRegExpLegacyLastParen() {
        return regExpLegacyStatics.getLastParen();
    }

    public String getRegExpLegacyLeftContext() {
        return regExpLegacyStatics.getLeftContext();
    }

    public String getRegExpLegacyRightContext() {
        return regExpLegacyStatics.getRightContext();
    }

    /** Where the realm keeps its last successful match. */
    public RegExpLegacyStatics getRegExpLegacyStatics() {
        return regExpLegacyStatics;
    }

    /** The shared layout of a regular expression with just its writable, non-enumerable, non-configurable lastIndex. */
    JSShape getRegExpShape() {
        return regExpShape;
    }

    /**
     * The empty shape this realm's objects start from.
     *
     * @return the root of the realm's shape tree
     */
    public JSShape getRootShape() {
        return rootShape;
    }

    /**
     * The realm whose code is running: the context the runtime records for the running code, or this one when none is
     * recorded. Strictness belongs to the code that performs an operation, and the errors that code's operations raise
     * belong to its realm, so a failed assignment or {@code delete} on an object of another realm asks this context,
     * not the object's own, whether to throw, and throws in it.
     *
     * @return the running realm
     */
    public JSContext getRunningContext() {
        JSContext running = runtime.getCurrentExecutingContext();
        return running != null ? running : this;
    }

    public JSRuntime getRuntime() {
        return runtime;
    }

    public SearchResultsCache getSearchResultsCache() {
        return searchResultsCache;
    }

    /**
     * Get the current call stack depth.
     */
    public int getStackDepth() {
        return stackDepth;
    }

    /**
     * The frames of the stack trace captured for an object, read without running any script.
     * <p>
     * {@code stack} is an accessor whose first read computes the {@code Name: message} line through
     * {@code Error.prototype.toString}, which can run script. A host reporting an uncaught error needs the frames
     * without that, and pairs them with a headline of its own.
     *
     * @param object
     *            an error, or an object {@code Error.captureStackTrace} was applied to
     * @return the frames, one {@code "    at ..."} line each, possibly empty; or null when none were captured
     */
    public String getStackFramesForDiagnostics(JSObject object) {
        JSStackTrace stackTrace = errorReporter.getStackTrace(object);
        return stackTrace != null ? stackTrace.getFrames() : null;
    }

    public JSNativeFunction getThrowTypeErrorIntrinsic() {
        return realmIntrinsics.getThrowTypeErrorIntrinsic();
    }

    public UnicodePropertyResolver getUnicodePropertyResolver() {
        return unicodePropertyResolver;
    }

    /**
     * Get the virtual machine for this context.
     */
    public VirtualMachine getVirtualMachine() {
        return virtualMachine;
    }

    public boolean hasGlobalConstDeclaration(String name) {
        return globalLexicalScope.hasConstDeclaration(name);
    }

    public boolean hasGlobalLexicalBinding(String name) {
        return globalLexicalScope.hasLexicalBinding(name);
    }

    /**
     * Whether a promise finds the {@code %Promise%} of this realm under the name {@code constructor}, without running
     * script.
     */
    public boolean hasIntrinsicConstructor(JSPromise promise) {
        return realmIntrinsics.hasIntrinsicConstructor(promise);
    }

    /** Whether the {@code length} of a typed array gives the number of its elements, and no script runs to find out. */
    public boolean hasIntrinsicLength(JSTypedArray array) {
        return realmIntrinsics.hasIntrinsicLength(array);
    }

    /** Whether a match of the regular expression would run this realm's original RegExp.prototype.exec. */
    public boolean hasIntrinsicRegExpExec(JSRegExp regexp) {
        return realmIntrinsics.hasIntrinsicRegExpExec(regexp);
    }

    /**
     * Whether everything that the methods of a string ask a regular expression for is as this realm has created it.
     * They can match without asking then, and no script can tell.
     */
    public boolean hasIntrinsicRegExpProtocol(JSRegExp regexp) {
        return realmIntrinsics.hasIntrinsicRegExpProtocol(regexp);
    }

    /** Whether the species of an array is the {@code %Array%} of this realm, and no script runs to find out. */
    public boolean hasIntrinsicSpecies(JSArray array) {
        return realmIntrinsics.hasIntrinsicSpecies(array);
    }

    /** Whether the species of a promise is the {@code %Promise%} of this realm, and no script runs to find out. */
    public boolean hasIntrinsicSpecies(JSPromise promise) {
        return realmIntrinsics.hasIntrinsicSpecies(promise);
    }

    /** Whether a promise has the {@code then} of this realm, and no script runs to find out. */
    public boolean hasIntrinsicThen(JSPromise promise) {
        return realmIntrinsics.hasIntrinsicThen(promise);
    }

    /**
     * Whether any module body failed, rather than the graph failing to link.
     * <p>
     * A module graph can fail in two quite different ways that carry the same error: an import that names an export
     * nothing provides fails while the graph is linked, and a dependency whose body throws fails while the graph is
     * evaluated. This engine pulls a dependency in and evaluates it in one step, so "a body ran" cannot tell them apart
     * on its own — a failed import may well have evaluated the module it was importing from. "A body failed" can,
     * because a link failure raises its error with every body it touched having run to completion.
     * <p>
     * Both shapes of failure count: a body that threw, and a top-level-await body that finished but whose evaluation
     * promise rejected. Only the body's own failure counts — a module marked as failed because something it imported
     * failed did not fail itself, and a graph that could not be linked marks records that way too.
     *
     * @return true when a module body failed
     */
    public boolean hasModuleBodyEvaluationFailed() {
        return failedModuleBodyEvaluationCount > 0;
    }

    /**
     * Check if there's a pending exception.
     */
    public boolean hasPendingException() {
        return pendingException != null;
    }

    /**
     * Initialize the global object with built-in properties. Delegates to JSGlobalObject to set up all global functions
     * and properties.
     */
    private void initializeGlobalObject() {
        jsGlobalObject.initialize();
        // Cache the hot-path prototypes (e.g., iteratorResult, createJSObject) now that the
        // constructors they hang off exist.
        realmIntrinsics.cacheFromGlobalObject(jsGlobalObject.getGlobalObject());
    }

    public boolean isActiveGlobalFunctionBindingConfigurable() {
        return globalLexicalScope.isActiveFunctionBindingConfigurable();
    }

    /** Whether a value is the {@code %Array%} of this realm. */
    public boolean isArrayConstructor(JSValue value) {
        return value instanceof JSNativeFunction function && function.getConstructorType() == JSConstructorType.ARRAY
                && function.getRealmContext() == this;
    }

    /** Whether iterating an ordinary array of this realm runs only the engine's own code. */
    public boolean isArrayIterationIntact() {
        IterationGuard guard = getArrayIterationGuard();
        return guard != null && guard.isIntact();
    }

    /**
     * Whether {@link #close()} has been called on this context.
     *
     * @return true when the context is closed
     */
    public boolean isClosed() {
        return closed;
    }

    /**
     * Whether a function is this realm's intrinsic {@code Error.prototype.toString}, the function that installed it,
     * whatever {@code Error.prototype.toString} holds now.
     *
     * @param function
     *            a value
     * @return true when the value is the intrinsic
     */
    public boolean isErrorToStringIntrinsic(JSValue function) {
        return realmIntrinsics.isErrorToStringIntrinsic(function);
    }

    /** Whether the callee is this realm's original {@code Function.prototype.call}. */
    public boolean isFunctionCallIntrinsic(JSValue function) {
        return realmIntrinsics.isFunctionCallIntrinsic(function);
    }

    /**
     * Whether a function is this realm's intrinsic {@code %GeneratorPrototype%.next}, which steps a generator with
     * {@code undefined} as the value sent in.
     *
     * @param function
     *            a value read as an iterator's next method
     * @return true when the function is the intrinsic
     */
    public boolean isGeneratorNextIntrinsic(JSValue function) {
        return realmIntrinsics.isGeneratorNextIntrinsic(function);
    }

    public boolean isGlobalLexicalBindingInitialized(String name) {
        return globalLexicalScope.isBindingInitialized(name);
    }

    /**
     * Whether a function is the intrinsic {@code next} of the Array, Map, Set or String iterator prototype that steps
     * this iterator: the one for its own kind, so a {@code next} borrowed from another kind is not.
     *
     * @param function
     *            a value read as an iterator's next method
     * @param iterator
     *            the iterator it would step
     * @return true when the function is the intrinsic for the iterator's kind
     */
    public boolean isIteratorNextIntrinsicFor(JSValue function, JSIterator iterator) {
        return realmIntrinsics.isIteratorNextIntrinsicFor(function, iterator.getToStringTag());
    }

    /**
     * Whether a function is this realm's intrinsic {@code Object.prototype.toString}, the function that installed it,
     * whatever {@code Object.prototype.toString} holds now; true for any before the realm has finished initializing.
     *
     * @param function
     *            a value
     * @return true when the value is the intrinsic
     */
    boolean isObjectToStringIntrinsic(JSValue function) {
        return realmIntrinsics.isObjectToStringIntrinsic(function);
    }

    public boolean isStrictMode() {
        return strictMode;
    }

    public boolean isWaitable() {
        return waitable;
    }

    /**
     * Import a module as {@code import(specifier)} does, and run the jobs that it leaves. When this is called by code
     * that is running, only a module that waits for a top-level await has them run.
     * <p>
     * When the host has ended code that ran for a module with a top-level await, by an interrupt or an execution
     * deadline, the next import of the module, or of one that waits for it, loads and evaluates it anew.
     *
     * @param specifier
     *            the specifier
     * @param referrerFilename
     *            the name of the script or module that a relative specifier is relative to, or null
     * @return the namespace of the module
     * @throws JSException
     *             when the module, or one that it names, cannot be loaded or linked, or has thrown
     */
    public JSObject loadDynamicImportModule(String specifier, String referrerFilename) {
        return loadDynamicImportModule(specifier, referrerFilename, null);
    }

    /**
     * Import a module with attributes; see {@link #loadDynamicImportModule(String, String)}.
     *
     * @param importAttributes
     *            the attributes, such as {@code type}, or null for none
     */
    public JSObject loadDynamicImportModule(String specifier, String referrerFilename,
            Map<String, String> importAttributes) {
        return moduleLoader.importModule(specifier, referrerFilename, importAttributes, false, null);
    }

    /**
     * Import a module as {@code import.defer(specifier)} does: its namespace evaluates it when it is first used.
     *
     * @see #loadDynamicImportModule(String, String, Map)
     */
    public JSObject loadDynamicImportModuleDeferred(String specifier, String referrerFilename,
            Map<String, String> importAttributes) {
        return moduleLoader.importModule(specifier, referrerFilename, importAttributes, true, null);
    }

    /**
     * A global {@code let}, {@code const} or {@code class} binding in one lookup, where
     * {@link #hasGlobalLexicalBinding}, {@link #isGlobalLexicalBindingInitialized} and
     * {@link #readGlobalLexicalBinding} take three.
     *
     * @param name
     *            the binding name
     * @return null when there is no such binding; otherwise its value, which
     *         {@link #isUninitializedGlobalLexicalBinding} recognizes while it is in its temporal dead zone
     */
    public JSValue lookupGlobalLexicalBinding(String name) {
        return globalLexicalScope.readBinding(name);
    }

    /**
     * The realm's module loader.
     *
     * @return the module loader
     */
    public ModuleLoader moduleLoader() {
        return moduleLoader;
    }

    void pollFinalizationRegistries() {
        for (int registryIndex = 0; registryIndex < finalizationRegistries.size(); registryIndex++) {
            finalizationRegistries.get(registryIndex).pollCleanups();
        }
    }

    /**
     * Pop the current stack frame.
     */
    public JSStackFrame popStackFrame() {
        if (callStack.isEmpty()) {
            return null;
        }
        stackDepth--;
        return callStack.pop();
    }

    /**
     * Process all pending microtasks. This should be called at the end of each task in the event loop.
     */
    public void processMicrotasks() {
        requireOpen();
        microtaskQueue.processMicrotasks();
        pollFinalizationRegistries();
    }

    /**
     * Push a new stack frame. Returns false if stack limit exceeded.
     */
    public boolean pushStackFrame(JSStackFrame frame) {
        if (stackDepth >= maxCallDepth) {
            return false;
        }
        callStack.push(frame);
        stackDepth++;
        return true;
    }

    public JSValue readGlobalLexicalBinding(String name) {
        return globalLexicalScope.readBinding(name);
    }

    /**
     * Count a module body that failed rather than running to completion.
     * <p>
     * See {@link #hasModuleBodyEvaluationFailed()}. A top-level-await body that finished and then rejected counts too,
     * which is why the module loader reports it rather than the eval pipeline.
     */
    public void recordFailedModuleBodyEvaluation() {
        failedModuleBodyEvaluationCount++;
    }

    /**
     * Record a failure that escaped a microtask.
     * <p>
     * Draining the microtask queue has no caller to propagate to, so without this a throwing {@code .then()} handler —
     * or an engine defect surfacing as a {@link NullPointerException} — disappeared with no trace at all. Failures are
     * always recorded; an installed {@link IJSMicrotaskFailureCallback} sees them immediately, and with no callback
     * installed they are logged so they cannot pass unnoticed.
     *
     * @param failure
     *            the exception that escaped the microtask
     */
    public void recordMicrotaskFailure(Throwable failure) {
        if (failure == null) {
            return;
        }
        while (microtaskFailures.size() >= MAX_RECORDED_MICROTASK_FAILURES) {
            microtaskFailures.remove(0);
        }
        microtaskFailures.add(failure);
        IJSMicrotaskFailureCallback callback = microtaskFailureCallback;
        if (callback != null) {
            callback.onMicrotaskFailure(failure);
            return;
        }
        // Never silent. A JSException is not left to the promise reject callback: a failure
        // escaping a microtask is not a promise rejection, so that callback never sees it.
        System.err.println("Unhandled failure in microtask");
        failure.printStackTrace(System.err);
    }

    /**
     * Count a module body that is about to start executing.
     * <p>
     * See {@link #getModuleBodyEvaluationCount()} and {@link #getImportedModuleBodyEvaluationCount()}.
     *
     * @param imported
     *            whether another module names the module, rather than the host having asked for it
     */
    public void recordModuleBodyEvaluation(boolean imported) {
        moduleBodyEvaluationCount++;
        if (imported) {
            importedModuleBodyEvaluationCount++;
        }
    }

    public void registerFinalizationRegistry(JSFinalizationRegistry registry) {
        finalizationRegistries.add(registry);
    }

    public void registerGeneratorNextIntrinsic(JSValue nextFunction) {
        realmIntrinsics.registerGeneratorNextIntrinsic(nextFunction);
    }

    public void registerIteratorNextIntrinsic(String toStringTag, JSValue nextFunction) {
        realmIntrinsics.registerIteratorNextIntrinsic(toStringTag, nextFunction);
    }

    public void registerIteratorPrototype(String tag, JSObject prototype) {
        realmIntrinsics.registerIteratorPrototype(tag, prototype);
    }

    /** Record a RangeError and return the null sentinel used by native conversions. */
    public <T> T rejectRangeError(String message) {
        throwRangeError(message);
        return null;
    }

    /** Record a TypeError and return the null sentinel used by native conversions. */
    public <T> T rejectTypeError(String message) {
        throwTypeError(message);
        return null;
    }

    /**
     * Fail fast when an operation is attempted on a closed context.
     * <p>
     * Without this check, {@code close()} followed by {@code eval()} would silently work and mask lifecycle bugs in
     * embedder code. This is one of the few places a raw Java exception is right: it is embedder API misuse, not a
     * JavaScript error.
     *
     * @throws IllegalStateException
     *             when this context is closed
     */
    public void requireOpen() {
        if (closed) {
            throw new IllegalStateException("JSContext is closed");
        }
    }

    /** Restore a guest exception at a boundary that reports failures through this context. */
    public void restoreVMException(JSVirtualMachineException exception) {
        JSValue value = exception.getThrownValue();
        if (value != null) {
            setPendingException(value);
        } else if (!hasPendingException()) {
            throwError(exception.getMessage() != null ? exception.getMessage() : "Unhandled exception");
        }
    }

    public void scheduleDirectEvalCall() {
        evalRunner.scheduleDirectEvalCall();
    }

    public void setAsyncFunctionConstructor(JSObject asyncFunctionConstructor) {
        realmIntrinsics.setAsyncFunctionConstructor(asyncFunctionConstructor);
    }

    public void setAsyncGeneratorFunctionPrototype(JSObject asyncGeneratorFunctionPrototype) {
        realmIntrinsics.setAsyncGeneratorFunctionPrototype(asyncGeneratorFunctionPrototype);
    }

    public void setAsyncGeneratorPrototype(JSObject asyncGeneratorPrototype) {
        realmIntrinsics.setAsyncGeneratorPrototype(asyncGeneratorPrototype);
    }

    public void setConstructorNewTarget(JSValue newTarget) {
        this.constructorNewTarget = newTarget;
    }

    /**
     * Set the current 'this' binding.
     */
    public void setCurrentThis(JSValue thisValue) {
        this.currentThis = thisValue != null ? thisValue : jsGlobalObject.getGlobalObject();
    }

    /**
     * Keep the collator {@code String.prototype.localeCompare} made without locales and options.
     *
     * @param locale
     *            the default locale it was made for
     * @param collator
     *            the collator
     */
    public void setDefaultLocaleCompareCollator(Locale locale, JSValue collator) {
        realmIntrinsics.setDefaultLocaleCompareCollator(locale, collator);
    }

    public void setGeneratorFunctionPrototype(JSObject generatorFunctionPrototype) {
        realmIntrinsics.setGeneratorFunctionPrototype(generatorFunctionPrototype);
    }

    public void setGlobalFunctionBindingInitializations(Set<String> functionNames, boolean configurable) {
        globalLexicalScope.setFunctionBindingInitializations(functionNames, configurable);
    }

    /**
     * Inject a Java class, instance, or primitive as a script global. Java instances retain their identity and expose
     * their public members. This also works when global Java class lookup is disabled.
     *
     * @param name
     *            the global property name
     * @param value
     *            the Java value, or null
     * @return the injected JavaScript value
     */
    public JSValue setJavaGlobal(String name, Object value) {
        Objects.requireNonNull(name);
        JSValue wrapped = getJavaInterop().wrap(value);
        getGlobalObject().set(name, wrapped);
        return wrapped;
    }

    /**
     * Set the maximum number of nested activations in this context, overriding the runtime's
     * {@link JSRuntimeOptions#setMaxCallDepth(int)}.
     *
     * @param maxCallDepth
     *            the maximum call depth, at least 1
     * @throws IllegalArgumentException
     *             when the depth is below 1: zero or a negative depth refused every evaluation, the top-level code
     *             included, with a RangeError
     */
    public void setMaxCallDepth(int maxCallDepth) {
        if (maxCallDepth < 1) {
            throw new IllegalArgumentException("maxCallDepth must be at least 1: " + maxCallDepth);
        }
        this.maxCallDepth = maxCallDepth;
    }

    /**
     * Set the maximum call depth.
     *
     * @param depth
     *            the maximum number of nested activations, at least 1
     * @deprecated use {@link #setMaxCallDepth(int)}
     */
    @Deprecated
    public void setMaxStackDepth(int depth) {
        setMaxCallDepth(depth);
    }

    /**
     * Install a callback that observes failures escaping a microtask.
     *
     * @param callback
     *            the callback, or {@code null} to remove the current one
     */
    public void setMicrotaskFailureCallback(IJSMicrotaskFailureCallback callback) {
        this.microtaskFailureCallback = callback;
    }

    public void setNativeConstructorNewTarget(JSValue newTarget) {
        this.nativeConstructorNewTarget = newTarget;
    }

    /**
     * Set the pending exception.
     */
    public void setPendingException(JSValue exception) {
        if (!inCatchHandler) {
            this.pendingException = exception;
            captureErrorStackTrace();
        }
    }

    /**
     * Set the promise rejection callback. This callback is invoked when a promise rejection occurs in an await
     * expression. If the callback returns true, the rejection is considered handled and the catch clause will take
     * effect instead of throwing an exception.
     */
    public void setPromiseRejectCallback(IJSPromiseRejectCallback callback) {
        this.promiseRejectCallback = callback;
    }

    public void setRegExpLegacyInput(String inputValue) {
        regExpLegacyStatics.setInput(inputValue);
    }

    public void setThrowTypeErrorIntrinsic(JSNativeFunction throwTypeError) {
        realmIntrinsics.setThrowTypeErrorIntrinsic(throwTypeError);
    }

    public void setWaitable(boolean waitable) {
        this.waitable = waitable;
    }

    /** Take the pending exception and clear exception state from the context and VM. */
    public JSValue takeExecutionException() {
        JSValue exception = getPendingException();
        clearAllPendingExceptions();
        return exception;
    }

    /** Read and clear this context's pending exception. */
    public JSValue takePendingException() {
        JSValue exception = pendingException;
        pendingException = null;
        return exception;
    }

    /**
     * The value a promise is rejected with when JavaScript code it ran threw.
     * <p>
     * Only the three JavaScript error carriers are converted, as the interpreter converts them. Any other exception is
     * an engine defect: it is rethrown, to be reported as an internal engine error with its Java stack trace, rather
     * than becoming a rejection the script can catch with a reason such as {@code "null"}.
     *
     * @param exception
     *            the exception the code threw
     * @return the rejection reason
     * @throws RuntimeException
     *             the exception itself, when it is not a JavaScript completion
     */
    public JSValue takeRejectionReason(RuntimeException exception) {
        if (!isJavaScriptCompletion(exception)) {
            throw exception;
        }
        if (hasPendingException()) {
            return takeExecutionException();
        }
        if (exception instanceof JSException jsException) {
            return jsException.getErrorValue();
        }
        if (exception instanceof JSVirtualMachineException virtualMachineException) {
            if (virtualMachineException.getJsValue() != null) {
                return virtualMachineException.getJsValue();
            }
            if (virtualMachineException.getJsError() != null) {
                return virtualMachineException.getJsError();
            }
            JSValue error = throwError(String.valueOf(virtualMachineException.getMessage()));
            clearPendingException();
            return error;
        }
        JSValue error = throwError((JSErrorException) exception);
        clearPendingException();
        return error;
    }

    public JSError throwAggregateError(String message) {
        return errorReporter.throwError(JSAggregateError.NAME, message);
    }

    public JSError throwError(JSError jsError) {
        return errorReporter.throwError(jsError);
    }

    public JSError throwError(JSErrorException jsErrorException) {
        return errorReporter.throwError(jsErrorException);
    }

    public JSError throwError(String message) {
        return errorReporter.throwError(message);
    }

    public JSError throwError(String errorType, String message) {
        return errorReporter.throwError(errorType, message);
    }

    public JSError throwError(String errorType, String message, SourceLocation sourceLocation) {
        return errorReporter.throwError(errorType, message, sourceLocation);
    }

    public JSError throwEvalError(String message) {
        return errorReporter.throwError(JSEvalError.NAME, message);
    }

    public JSError throwRangeError(String message) {
        return errorReporter.throwError(JSRangeError.NAME, message);
    }

    public JSError throwReferenceError(String message) {
        return errorReporter.throwError(JSReferenceError.NAME, message);
    }

    /**
     * Throw the RangeError for code that has gone too deep.
     *
     * @return the error
     * @throws StackOverflowError
     *             if there is no room on the Java stack to create the error
     */
    public JSError throwStackOverflow() {
        return errorReporter.throwStackOverflow();
    }

    /**
     * Throw the RangeError for code that has used up the Java stack.
     *
     * @param overflow
     *            what the caller has caught
     * @param required
     *            whether this is the last chance for a handler of the script to catch the error
     * @return the error
     * @throws StackOverflowError
     *             the same one if a caller further out is to create the error, because there is no room for it yet
     */
    public JSError throwStackOverflow(StackOverflowError overflow, boolean required) {
        return errorReporter.throwStackOverflow(overflow, required);
    }

    public JSError throwSyntaxError(String message) {
        return errorReporter.throwError(JSSyntaxError.NAME, message);
    }

    public JSError throwSyntaxError(String message, SourceLocation sourceLocation) {
        return errorReporter.throwError(JSSyntaxError.NAME, message, sourceLocation);
    }

    public JSError throwTypeError(String message) {
        return errorReporter.throwError(JSTypeError.NAME, message);
    }

    public JSError throwTypeError(String message, SourceLocation sourceLocation) {
        return errorReporter.throwError(JSTypeError.NAME, message, sourceLocation);
    }

    public JSError throwURIError(String message) {
        return errorReporter.throwError(JSURIError.NAME, message);
    }

    public boolean transferPrototype(JSObject receiver, JSObject constructor) {
        return realmIntrinsics.transferPrototype(receiver, constructor);
    }

    public boolean transferPrototype(JSObject receiver, String constructorName) {
        return realmIntrinsics.transferPrototype(receiver, constructorName);
    }

    /** Record a successful match: see {@link RegExpLegacyStatics#update}. */
    public void updateRegExpLegacyStatics(String subject, int[] offsets) {
        regExpLegacyStatics.update(subject, offsets);
    }

    public void writeGlobalLexicalBinding(String name, JSValue value) {
        globalLexicalScope.writeBinding(name, value);
    }

    /**
     * Whether a Java exception carries a JavaScript completion: a {@link JSException}, a
     * {@link JSVirtualMachineException} or a {@link JSErrorException}. Anything else that escapes engine code — a
     * {@link NullPointerException}, a {@link ClassCastException} — is an engine defect, not a script error.
     *
     * @param exception
     *            the exception
     * @return true for one of the three carriers
     */
    public static boolean isJavaScriptCompletion(Throwable exception) {
        return exception instanceof JSException || exception instanceof JSVirtualMachineException
                || exception instanceof JSErrorException;
    }

    /**
     * Whether a value {@link #lookupGlobalLexicalBinding} returned marks a binding in its temporal dead zone.
     *
     * @param value
     *            a value returned by {@link #lookupGlobalLexicalBinding}
     * @return true while the binding is uninitialized
     */
    public static boolean isUninitializedGlobalLexicalBinding(JSValue value) {
        return GlobalLexicalScope.isUninitialized(value);
    }
}
