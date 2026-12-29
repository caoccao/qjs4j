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

package com.caoccao.qjs4j.core.global;

import com.caoccao.qjs4j.builtins.array.*;
import com.caoccao.qjs4j.builtins.buffer.AtomicsObject;
import com.caoccao.qjs4j.builtins.buffer.DataViewConstructor;
import com.caoccao.qjs4j.builtins.date.DateConstructor;
import com.caoccao.qjs4j.builtins.date.DatePrototype;
import com.caoccao.qjs4j.builtins.iterator.AsyncGeneratorPrototype;
import com.caoccao.qjs4j.builtins.iterator.AsyncIteratorPrototype;
import com.caoccao.qjs4j.builtins.iterator.IteratorConstructor;
import com.caoccao.qjs4j.builtins.iterator.IteratorPrototype.IteratorObjectKind;
import com.caoccao.qjs4j.builtins.iterator.IteratorPrototype;
import com.caoccao.qjs4j.builtins.number.BigIntConstructor;
import com.caoccao.qjs4j.builtins.number.NumberConstructor;
import com.caoccao.qjs4j.builtins.object.*;
import com.caoccao.qjs4j.builtins.promise.PromiseConstructor;
import com.caoccao.qjs4j.builtins.regexp.RegExpConstructor;
import com.caoccao.qjs4j.builtins.regexp.RegExpPrototype;
import com.caoccao.qjs4j.builtins.regexp.RegExpStringIteratorPrototype;
import com.caoccao.qjs4j.builtins.temporal.TemporalNow;
import com.caoccao.qjs4j.builtins.text.StringConstructor;
import com.caoccao.qjs4j.builtins.text.StringPrototype;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.JSGlobalObject.GlobalFunction;
import com.caoccao.qjs4j.core.buffer.JSTypedArrayKind;
import com.caoccao.qjs4j.core.function.JSConstructorType;
import com.caoccao.qjs4j.core.function.NumberFunction;
import com.caoccao.qjs4j.core.intl.IntlLegacyConstructor;
import com.caoccao.qjs4j.core.intl.IntlSegmentsBuiltins;
import com.caoccao.qjs4j.core.intl.JSIntlObject;
import com.caoccao.qjs4j.exceptions.JSErrorType;

import java.util.*;

/** Installs the built-in globals and their prototype chains for a realm. */
public final class GlobalObjectInitializer {
    private final JSConsole console;
    private final JSContext context;
    private final JSObject globalObject;
    private final JSONObject jsonObject;

    private GlobalObjectInitializer(JSContext context, JSObject globalObject, JSConsole console,
            JSONObject jsonObject) {
        this.context = context;
        this.globalObject = globalObject;
        this.console = console;
        this.jsonObject = jsonObject;
    }

    /**
     * Create the prototype of generator functions. Its {@code prototype} is what the generators inherit from, whose
     * first property has to be the link back.
     */
    private JSObject createGeneratorFunctionPrototype(JSObject generator, String name, JSNativeCallback call,
            boolean inheritFunctionConstructor) {
        JSObject prototype = (JSObject) generator.get(JSPropertyKey.CONSTRUCTOR);
        JSNativeFunction constructor = new JSNativeFunction(context, name, 1, call, true);
        constructor.markSelfConstructing();
        constructor.markCallerTransparent();
        if (inheritFunctionConstructor
                && globalObject.get(JSPropertyKey.fromString(JSFunction.NAME)) instanceof JSObject function) {
            constructor.setPrototype(function);
        }
        constructor.defineProperty(JSPropertyKey.PROTOTYPE, prototype, JSPropertyDescriptor.DataState.None);
        prototype.defineProperty(JSPropertyKey.PROTOTYPE, generator, JSPropertyDescriptor.DataState.Configurable);
        prototype.defineProperty(JSPropertyKey.CONSTRUCTOR, constructor, JSPropertyDescriptor.DataState.Configurable);
        defineToStringTag(prototype, name);
        return prototype;
    }

    /** Create an object that generators inherit from, linked to the prototype of their functions. */
    private JSObject createGeneratorPrototype(JSObject iteratorPrototype) {
        JSObject functionPrototype = context.createJSObject();
        context.transferPrototype(functionPrototype, JSFunction.NAME);
        JSObject generatorPrototype = context.createJSObject();
        generatorPrototype.setPrototype(iteratorPrototype);
        generatorPrototype.defineProperty(JSPropertyKey.CONSTRUCTOR, functionPrototype,
                JSPropertyDescriptor.DataState.Configurable);
        return generatorPrototype;
    }

    private void defineInitializedMethod(JSObject target, JSPropertyKey key, String name, int length,
            JSNativeCallback callback) {
        JSNativeFunction method = new JSNativeFunction(context, name, length, callback);
        method.initializePrototypeChain(context);
        target.defineProperty(key, method, JSPropertyDescriptor.DataState.ConfigurableWritable);
    }

    /**
     * Initialize the global object with all built-in global properties and functions. Scripts can see the order, which
     * is V8's here and in the objects themselves.
     */
    private void initialize() {
        initializeObjectConstructor();
        initializeFunctionConstructor();
        initializeAsyncFunctionConstructor();
        initializeArrayConstructor();
        initializeNumberConstructor();
        initializeGlobalValues();
        initializeBooleanConstructor();
        initializeStringConstructor();
        initializeSymbolConstructor();
        initializeDateConstructor();
        initializePromiseConstructor();
        initializeRegExpConstructor();
        initializeErrorConstructors();
        defineBuiltin(globalObject, "globalThis", globalObject);
        initializeJSONObject();
        initializeMathObject();
        initializeIntlObject();
        GlobalConstructor.ARRAY_BUFFER.install(globalObject);
        initializeAtomicsObject();
        initializeTypedArrayConstructors();
        initializeDataViewConstructor();
        GlobalConstructor.MAP.install(globalObject);
        initializeBigIntConstructor();
        GlobalConstructor.SET.install(globalObject);
        initializeIteratorConstructor();
        initializeGeneratorPrototype();
        initializeAsyncGeneratorPrototype();
        GlobalConstructor.WEAK_MAP.install(globalObject);
        GlobalConstructor.WEAK_SET.install(globalObject);
        initializeProxyConstructor();
        initializeReflectObject();
        GlobalConstructor.FINALIZATION_REGISTRY.install(globalObject);
        GlobalConstructor.WEAK_REF.install(globalObject);
        GlobalConstructor.DISPOSABLE_STACK.install(globalObject);
        GlobalConstructor.ASYNC_DISPOSABLE_STACK.install(globalObject);
        initializeGlobalFunctions();
        initializeConsoleObject();
        if (context.getRuntime().getOptions().isTemporalEnabled()) {
            initializeTemporalObject();
        }
        GlobalConstructor.SHARED_ARRAY_BUFFER.install(globalObject);
        if (context.getRuntime().getOptions().isShadowRealmEnabled()) {
            GlobalConstructor.SHADOW_REALM.install(globalObject);
        }
        // Object.prototype.toString.call(globalThis) -> [object global]
        defineToStringTag(globalObject, "global");

        // Initialize function prototype chains after all built-ins are set up.
        // Walk global properties AND context-stored objects not reachable from global
        // (iterator prototypes, generator/async-generator function prototypes).
        Set<JSObject> visited = new HashSet<>();
        initializeFunctionPrototypeChains(globalObject, visited);
        for (JSObject iteratorPrototype : context.getIteratorPrototypes()) {
            initializeFunctionPrototypeChains(iteratorPrototype, visited);
        }
        if (context.getGeneratorFunctionPrototype() != null) {
            initializeFunctionPrototypeChains(context.getGeneratorFunctionPrototype(), visited);
        }
        if (context.getAsyncGeneratorFunctionPrototype() != null) {
            initializeFunctionPrototypeChains(context.getAsyncGeneratorFunctionPrototype(), visited);
        }
        if (context.getAsyncGeneratorPrototype() != null) {
            initializeFunctionPrototypeChains(context.getAsyncGeneratorPrototype(), visited);
        }

        // Per ES2024 20.5.6.2: The [[Prototype]] of each NativeError constructor is Error.
        // This must run after initializeFunctionPrototypeChains which sets all to Function.prototype.
        initializeNativeErrorPrototypeChains();

        // Set the global object's prototype to Object.prototype so inherited
        // methods like propertyIsEnumerable, hasOwnProperty, toString are available.
        context.transferPrototype(globalObject, JSObject.NAME);
    }

    /**
     * Initialize Array constructor and prototype.
     */
    private void initializeArrayConstructor() {
        // Create Array.prototype as an Array exotic object per ES spec 23.1.3
        // (matching QuickJS JS_NewArray for JS_CLASS_ARRAY)
        JSArray arrayPrototype = new JSArray(context, 0, 0);
        context.transferPrototype(arrayPrototype, JSObject.NAME);
        // Create Array constructor as a function
        JSNativeFunction arrayConstructor = new JSNativeFunction(context, JSArray.NAME, 1, ArrayConstructor::call,
                true);
        linkConstructor(arrayConstructor, arrayPrototype, JSConstructorType.ARRAY);
        IntrinsicFunctions.ARRAY_PROTOTYPE.install(arrayPrototype);

        // Array.prototype[Symbol.*]
        arrayPrototype.defineProperty(JSPropertyKey.SYMBOL_ITERATOR, arrayPrototype.get(JSPropertyKey.VALUES),
                JSPropertyDescriptor.DataState.ConfigurableWritable);
        arrayPrototype.defineProperty(JSPropertyKey.SYMBOL_UNSCOPABLES, ArrayPrototype.createUnscopablesObject(context),
                JSPropertyDescriptor.DataState.Configurable);

        // Array static methods (writable, non-enumerable, configurable per spec)
        IntrinsicFunctions.ARRAY_CONSTRUCTOR.install(arrayConstructor);

        // Symbol.species getter
        defineSpeciesGetter(arrayConstructor, ArrayConstructor::getSpecies);

        defineBuiltin(globalObject, JSArray.NAME, arrayConstructor);
    }

    /**
     * Initialize AsyncFunction constructor and prototype. AsyncFunction is not exposed in global scope but is available
     * via async function constructors.
     */
    private void initializeAsyncFunctionConstructor() {
        // Create AsyncFunction.prototype that inherits from Function.prototype
        JSObject asyncFunctionPrototype = context.createJSObject();
        context.transferPrototype(asyncFunctionPrototype, JSFunction.NAME);

        // Create AsyncFunction constructor
        // AsyncFunction is not normally exposed, but we need it for the prototype chain
        JSNativeFunction asyncFunctionConstructor = new JSNativeFunction(context, "AsyncFunction", 1,
                FunctionConstructor::callAsync, true);
        asyncFunctionConstructor.markSelfConstructing();
        JSValue functionConstructorValue = globalObject.get(JSFunction.NAME);
        if (functionConstructorValue instanceof JSObject functionConstructorObject) {
            asyncFunctionConstructor.setPrototype(functionConstructorObject);
        }
        asyncFunctionConstructor.defineProperty(JSPropertyKey.PROTOTYPE, asyncFunctionPrototype,
                JSPropertyDescriptor.DataState.None);
        // Not writable, unlike the constructors of other prototypes (ES2024 27.7.3.1).
        asyncFunctionPrototype.defineProperty(JSPropertyKey.CONSTRUCTOR, asyncFunctionConstructor,
                JSPropertyDescriptor.DataState.Configurable);
        defineToStringTag(asyncFunctionPrototype, "AsyncFunction");

        // Store AsyncFunction in the context (not in global scope)
        // This is used internally for setting up prototype chains for async bytecode functions
        context.setAsyncFunctionConstructor(asyncFunctionConstructor);
    }

    /**
     * Initialize AsyncGenerator and AsyncGeneratorFunction prototypes. Based on QuickJS JS_AddIntrinsicPromise
     * (AsyncGeneratorFunction section).
     * <p>
     * Prototype chain: - AsyncGenerator.prototype inherits from AsyncIteratorPrototype -
     * AsyncGeneratorFunction.prototype inherits from Function.prototype - AsyncGeneratorFunction.prototype.prototype =
     * AsyncGenerator.prototype (configurable) - AsyncGenerator.prototype.constructor = AsyncGeneratorFunction.prototype
     * (configurable)
     */
    private void initializeAsyncGeneratorPrototype() {
        // Create AsyncIteratorPrototype (has Symbol.asyncIterator)
        JSObject asyncIteratorPrototype = context.createJSObject();
        defineInitializedMethod(asyncIteratorPrototype, JSPropertyKey.SYMBOL_ASYNC_ITERATOR, "[Symbol.asyncIterator]",
                0, (context, thisArg, args) -> thisArg);
        defineInitializedMethod(asyncIteratorPrototype, JSPropertyKey.SYMBOL_ASYNC_DISPOSE, "[Symbol.asyncDispose]", 0,
                AsyncIteratorPrototype::symbolAsyncDispose);

        // Create AsyncGenerator.prototype inheriting from AsyncIteratorPrototype
        JSObject asyncGeneratorPrototype = createGeneratorPrototype(asyncIteratorPrototype);

        // Shared methods dispatch using the receiver's internal generator state.
        defineInitializedMethod(asyncGeneratorPrototype, JSPropertyKey.NEXT, "next", 1, AsyncGeneratorPrototype::next);
        defineInitializedMethod(asyncGeneratorPrototype, JSPropertyKey.RETURN, "return", 1,
                AsyncGeneratorPrototype::return_);
        defineInitializedMethod(asyncGeneratorPrototype, JSPropertyKey.THROW, "throw", 1,
                AsyncGeneratorPrototype::throw_);

        // AsyncGenerator.prototype[Symbol.toStringTag] = "AsyncGenerator" (configurable)
        defineToStringTag(asyncGeneratorPrototype, "AsyncGenerator");
        context.setAsyncGeneratorPrototype(asyncGeneratorPrototype);

        context.setAsyncGeneratorFunctionPrototype(createGeneratorFunctionPrototype(asyncGeneratorPrototype,
                "AsyncGeneratorFunction", FunctionConstructor::callAsyncGenerator, false));
    }

    /**
     * Initialize Atomics object.
     */
    private void initializeAtomicsObject() {
        // The runtime's own instance, not whatever its options object currently holds: every
        // context of one runtime has to bind these functions to the same object, and a mutation of
        // the options between two createContext() calls must not put them on different ones.
        AtomicsObject atomicsObject = context.getRuntime().getAtomicsObject();
        JSObject atomics = context.createJSObject();
        defineMethod(atomics, "load", 2, atomicsObject::load);
        defineMethod(atomics, "store", 3, atomicsObject::store);
        defineMethod(atomics, "add", 3, atomicsObject::add);
        defineMethod(atomics, "sub", 3, atomicsObject::sub);
        defineMethod(atomics, "and", 3, atomicsObject::and);
        defineMethod(atomics, "or", 3, atomicsObject::or);
        defineMethod(atomics, "xor", 3, atomicsObject::xor);
        defineMethod(atomics, "exchange", 3, atomicsObject::exchange);
        defineMethod(atomics, "compareExchange", 4, atomicsObject::compareExchange);
        defineMethod(atomics, "isLockFree", 1, atomicsObject::isLockFree);
        defineMethod(atomics, "wait", 4, atomicsObject::wait);
        defineMethod(atomics, "waitAsync", 4, atomicsObject::waitAsync);
        defineMethod(atomics, "notify", 3, atomicsObject::notify);
        defineMethod(atomics, "pause", 0, atomicsObject::pause);
        markCallerTransparent(atomics, "isLockFree", "notify", "pause", "wait", "waitAsync");
        defineToStringTag(atomics, "Atomics");

        defineBuiltin(globalObject, "Atomics", atomics);
    }

    /**
     * Initialize BigInt constructor and static methods.
     */
    private void initializeBigIntConstructor() {
        // Create BigInt.prototype
        JSObject bigIntPrototype = context.createJSObject();
        // Create BigInt constructor
        JSNativeFunction bigIntConstructor = new JSNativeFunction(context, JSBigInt.NAME, 1, BigIntConstructor::call,
                true);
        linkConstructor(bigIntConstructor, bigIntPrototype, JSConstructorType.BIG_INT_OBJECT);
        IntrinsicFunctions.BIG_INT_PROTOTYPE.install(bigIntPrototype);
        defineToStringTag(bigIntPrototype, JSBigInt.NAME);

        // BigInt static methods
        defineMethod(bigIntConstructor, "asUintN", 2, BigIntConstructor::asUintN);
        defineMethod(bigIntConstructor, "asIntN", 2, BigIntConstructor::asIntN);
        markCallerTransparent(bigIntConstructor, "asIntN", "asUintN");

        defineBuiltin(globalObject, JSBigInt.NAME, bigIntConstructor);
    }

    /**
     * Initialize Boolean constructor and prototype.
     */
    private void initializeBooleanConstructor() {
        // Create Boolean.prototype as a Boolean object with [[BooleanData]] = false
        // Per QuickJS: JS_SetObjectData(ctx, ctx->class_proto[JS_CLASS_BOOLEAN], JS_NewBool(ctx, FALSE))
        JSBooleanObject booleanPrototype = new JSBooleanObject(context, false);
        context.transferPrototype(booleanPrototype, JSObject.NAME);
        // Create Boolean constructor
        JSNativeFunction booleanConstructor = new JSNativeFunction(context, JSBoolean.NAME, 1,
                BooleanConstructor.Conversion.BOOLEAN, true);
        linkConstructor(booleanConstructor, booleanPrototype, JSConstructorType.BOOLEAN_OBJECT);
        defineMethod(booleanPrototype, "toString", 0, BooleanPrototype::toString);
        defineMethod(booleanPrototype, "valueOf", 0, BooleanPrototype::valueOf);

        defineBuiltin(globalObject, JSBoolean.NAME, booleanConstructor);
    }

    /**
     * Initialize console object with all console API methods.
     */
    private void initializeConsoleObject() {
        JSObject consoleObject = context.createJSObject();
        installConsoleMethod(consoleObject, "debug", console::debug);
        installConsoleMethod(consoleObject, "error", console::error);
        installConsoleMethod(consoleObject, "info", console::info);
        consoleObject.set("log", new JSNativeFunction(context, "log", 1, console::log));
        installConsoleMethod(consoleObject, "warn", console::warn);
        installConsoleMethod(consoleObject, "dir", console::dir);
        installConsoleMethod(consoleObject, "dirxml", console::dirxml);
        installConsoleMethod(consoleObject, "table", console::table);
        installConsoleMethod(consoleObject, "trace", console::trace);
        installConsoleMethod(consoleObject, "group", console::group);
        installConsoleMethod(consoleObject, "groupCollapsed", console::groupCollapsed);
        installConsoleMethod(consoleObject, "groupEnd", console::groupEnd);
        installConsoleMethod(consoleObject, "clear", console::clear);
        installConsoleMethod(consoleObject, "count", console::count);
        installConsoleMethod(consoleObject, "countReset", console::countReset);
        installConsoleMethod(consoleObject, "assert", console::assert_);
        installConsoleMethod(consoleObject, "time", console::time);
        installConsoleMethod(consoleObject, "timeLog", console::timeLog);
        installConsoleMethod(consoleObject, "timeEnd", console::timeEnd);
        defineToStringTag(consoleObject, "console");

        defineBuiltin(globalObject, "console", consoleObject);
    }

    private void initializeDataViewConstructor() {
        JSObject prototype = context.createJSObject();
        JSNativeFunction constructor = new JSNativeFunction(context, JSDataView.NAME, 1, DataViewConstructor::call,
                true, true);
        linkConstructor(constructor, prototype, JSConstructorType.DATA_VIEW);
        IntrinsicFunctions.DATA_VIEW_PROTOTYPE.install(prototype);
        defineToStringTag(prototype, JSDataView.NAME);
        defineBuiltin(globalObject, JSDataView.NAME, constructor);
    }

    /**
     * Initialize Date constructor and prototype.
     */
    private void initializeDateConstructor() {
        JSObject datePrototype = context.createJSObject();
        JSNativeFunction dateConstructor = new JSNativeFunction(context, JSDate.NAME, 7, DateConstructor::call, true);
        linkConstructor(dateConstructor, datePrototype, JSConstructorType.DATE);

        IntrinsicFunctions.DATE_PROTOTYPE.install(datePrototype);
        if (context.getRuntime().getOptions().isTemporalEnabled()) {
            defineMethod(datePrototype, "toTemporalInstant", 0, DatePrototype::toTemporalInstant);
        }
        datePrototype.defineProperty(JSPropertyKey.SYMBOL_TO_PRIMITIVE,
                new JSNativeFunction(context, "[Symbol.toPrimitive]", 1, DatePrototype::symbolToPrimitive),
                JSPropertyDescriptor.DataState.Configurable);

        IntrinsicFunctions.DATE_CONSTRUCTOR.install(dateConstructor);

        defineBuiltin(globalObject, JSDate.NAME, dateConstructor);
    }

    /**
     * Initialize Error constructors.
     */
    private void initializeErrorConstructors() {
        // NativeError prototypes inherit from Error.prototype, so Error comes first. The enum has another order.
        for (JSErrorType type : List.of(JSErrorType.Error, JSErrorType.AggregateError, JSErrorType.EvalError,
                JSErrorType.RangeError, JSErrorType.ReferenceError, JSErrorType.SyntaxError, JSErrorType.TypeError,
                JSErrorType.URIError, JSErrorType.SuppressedError)) {
            defineBuiltin(globalObject, type.name(), type.create(context));
        }
    }

    /**
     * Initialize Function constructor and prototype.
     */
    private void initializeFunctionConstructor() {
        // Create Function.prototype as a function (not a plain object)
        // According to ECMAScript spec, Function.prototype is itself a function
        // Use null name so toString() shows "function () {}" not "function anonymous() {}"
        JSNativeFunction functionPrototype = new JSNativeFunction(context, null, 0,
                (context, thisObject, args) -> JSUndefined.INSTANCE);
        // Remove the auto-created properties - Function.prototype has custom property descriptors
        // From the last one, which leads back through the shapes that the object has had.
        functionPrototype.delete(JSPropertyKey.PROTOTYPE);
        functionPrototype.delete(JSPropertyKey.NAME);
        functionPrototype.delete(JSPropertyKey.LENGTH);

        functionPrototype.defineProperty(JSPropertyKey.LENGTH, JSNumber.of(0),
                JSPropertyDescriptor.DataState.Configurable);
        functionPrototype.defineProperty(JSPropertyKey.NAME, JSString.EMPTY,
                JSPropertyDescriptor.DataState.Configurable);

        // Function constructor should be a function, not a plain object
        JSNativeFunction functionConstructor = new JSNativeFunction(context, JSFunction.NAME, 1,
                FunctionConstructor::call, true);
        functionConstructor.markSelfConstructing();
        functionConstructor.markCallerTransparent();
        linkConstructor(functionConstructor, functionPrototype);
        IntrinsicFunctions.FUNCTION_PROTOTYPE.install(functionPrototype);

        String restrictedFunctionPropertyMessage = "'caller', 'callee', and 'arguments' properties may not be accessed on strict mode functions or the arguments objects for calls to them";

        // Shared %ThrowTypeError% intrinsic for strict arguments.callee and restricted accessors.
        JSNativeFunction throwTypeError = new JSNativeFunction(context, "", 0, (childContext, thisObject, args) -> {
            return childContext.throwTypeError(restrictedFunctionPropertyMessage);
        });
        // Per ES spec 10.2.4: %ThrowTypeError% is frozen with non-configurable length and name.
        throwTypeError.defineProperty(JSPropertyKey.LENGTH, JSNumber.of(0), JSPropertyDescriptor.DataState.None);
        throwTypeError.defineProperty(JSPropertyKey.NAME, JSString.EMPTY, JSPropertyDescriptor.DataState.None);
        throwTypeError.preventExtensions();
        // Store as the %ThrowTypeError% intrinsic for sharing with strict arguments.callee
        context.setThrowTypeErrorIntrinsic(throwTypeError);

        functionPrototype.defineProperty(JSPropertyKey.fromString("arguments"), throwTypeError, throwTypeError,
                JSPropertyDescriptor.AccessorState.Configurable);
        functionPrototype.defineProperty(JSPropertyKey.fromString("caller"), throwTypeError, throwTypeError,
                JSPropertyDescriptor.AccessorState.Configurable);

        // Function.prototype[Symbol.hasInstance] - implements OrdinaryHasInstance
        // Per ES spec 19.2.3.6: writable: false, enumerable: false, configurable: false
        JSNativeFunction hasInstanceFunction = new JSNativeFunction(context, "[Symbol.hasInstance]", 1,
                FunctionPrototype::symbolHasInstance);
        functionPrototype.defineProperty(JSPropertyKey.SYMBOL_HAS_INSTANCE, hasInstanceFunction,
                JSPropertyDescriptor.DataState.None);

        // Per ECMAScript spec, Function.prototype's [[Prototype]] is Object.prototype
        context.transferPrototype(functionPrototype, JSObject.NAME);

        defineBuiltin(globalObject, JSFunction.NAME, functionConstructor);
    }

    /**
     * Recursively initialize prototype chains for all JSFunction instances in the global object. This must be called
     * after Function.prototype is set up.
     */
    private void initializeFunctionPrototypeChains(JSObject object, Set<JSObject> visitedObjectSet) {
        // This ensures all JSFunction instances inherit from Function.prototype
        // Avoid infinite recursion by tracking visited objects
        if (visitedObjectSet.contains(object)) {
            return;
        }
        visitedObjectSet.add(object);

        List<JSPropertyKey> keys = object.getOwnPropertyKeys();
        for (JSPropertyKey key : keys) {
            JSPropertyDescriptor descriptor = object.getOwnPropertyDescriptor(key);
            if (descriptor == null) {
                continue;
            }

            // Walk data descriptor values using the current slot value.
            // Do not read descriptor.getValue() because data descriptors in this runtime
            // are not updated when writable properties are reassigned.
            if (descriptor.isDataDescriptor()) {
                initializeFunctionPrototypeChainsForValue(object.get(key), visitedObjectSet);
            }
            // Walk accessor descriptor functions.
            if (descriptor.hasGetter()) {
                initializeFunctionPrototypeChainsForValue(descriptor.getGetter(), visitedObjectSet);
            }
            if (descriptor.hasSetter()) {
                initializeFunctionPrototypeChainsForValue(descriptor.getSetter(), visitedObjectSet);
            }
        }

        // Also walk the [[Prototype]] chain to reach functions on non-global intrinsics
        // (e.g., %TypedArray% which is the prototype of typed array constructors)
        JSObject prototype = object.getPrototype();
        if (prototype != null) {
            initializeFunctionPrototypeChains(prototype, visitedObjectSet);
        }
    }

    private void initializeFunctionPrototypeChainsForValue(JSValue value, Set<JSObject> visitedObjectSet) {
        if (value instanceof JSFunction function) {
            if (function.getPrototype() == null) {
                function.initializePrototypeChain(context);
            }
            initializeFunctionPrototypeChains(function, visitedObjectSet);
        } else if (value instanceof JSObject subObject) {
            initializeFunctionPrototypeChains(subObject, visitedObjectSet);
        }
    }

    /**
     * Initialize Generator and GeneratorFunction prototypes. Based on QuickJS JS_AddIntrinsicGenerator.
     * <p>
     * Prototype chain: - Generator.prototype inherits from Iterator.prototype - GeneratorFunction.prototype inherits
     * from Function.prototype - GeneratorFunction.prototype.prototype = Generator.prototype (configurable) -
     * Generator.prototype.constructor = GeneratorFunction.prototype (configurable)
     */
    private void initializeGeneratorPrototype() {
        // Get Iterator.prototype for Generator.prototype to inherit from
        JSObject iteratorConstructor = (JSObject) globalObject.get(JSIterator.NAME);
        JSObject iteratorPrototype = (JSObject) iteratorConstructor.get(JSPropertyKey.PROTOTYPE);

        // Create Generator.prototype inheriting from Iterator.prototype
        // This gives generators Symbol.iterator automatically
        JSObject generatorPrototype = createGeneratorPrototype(iteratorPrototype);

        // Generator.prototype methods: writable+configurable (not enumerable)
        // Matches QuickJS js_generator_proto_funcs using JS_ITERATOR_NEXT_DEF
        IntrinsicFunctions.GENERATOR_PROTOTYPE.install(generatorPrototype);
        context.registerGeneratorNextIntrinsic(generatorPrototype.get(JSPropertyKey.NEXT));

        // Symbol.toStringTag = "Generator" (configurable only)
        // Matches QuickJS JS_PROP_STRING_DEF("[Symbol.toStringTag]", "Generator", JS_PROP_CONFIGURABLE)
        defineToStringTag(generatorPrototype, "Generator");

        context.setGeneratorFunctionPrototype(createGeneratorFunctionPrototype(generatorPrototype, "GeneratorFunction",
                FunctionConstructor::callGenerator, true));
    }

    private void initializeGlobalFunctions() {
        IntrinsicFunctions.GLOBAL_URI_FUNCTIONS.install(globalObject);
        // Capture the realm context so that eval code runs in the correct realm
        // even when called cross-realm (e.g., other.eval('code')).
        final JSContext realmContext = context;
        JSNativeFunction evalFunction = new JSNativeFunction(context, "eval", 1,
                (callerContext, thisArg, args) -> GlobalFunction.eval(realmContext, callerContext, args));
        evalFunction.markCallerTransparent();
        globalObject.defineProperty(JSPropertyKey.fromString("eval"), evalFunction,
                JSPropertyDescriptor.DataState.ConfigurableWritable);
        IntrinsicFunctions.GLOBAL_NUMBER_FUNCTIONS.install(globalObject);
    }

    /** Define the values of the global object, which are not writable, enumerable or configurable. */
    private void initializeGlobalValues() {
        globalObject.defineProperty(JSPropertyKey.fromString("Infinity"), JSNumber.of(Double.POSITIVE_INFINITY),
                JSPropertyDescriptor.DataState.None);
        globalObject.defineProperty(JSPropertyKey.fromString("NaN"), JSNumber.of(Double.NaN),
                JSPropertyDescriptor.DataState.None);
        globalObject.defineProperty(JSPropertyKey.fromString("undefined"), JSUndefined.INSTANCE,
                JSPropertyDescriptor.DataState.None);
    }

    /**
     * Initialize Intl object.
     */
    private void initializeIntlObject() {
        JSObject intlObject = context.createJSObject();
        defineMethod(intlObject, "getCanonicalLocales", 1, JSIntlObject::getCanonicalLocales);
        defineMethod(intlObject, "supportedValuesOf", 1, JSIntlObject::supportedValuesOf);
        markCallerTransparent(intlObject, "getCanonicalLocales", "supportedValuesOf");

        installIntlConstructor(intlObject, "DateTimeFormat", 0, false, IntrinsicFunctions.DATE_TIME_FORMAT_PROTOTYPE,
                JSIntlObject::createDateTimeFormat);
        installIntlConstructor(intlObject, "NumberFormat", 0, false, IntrinsicFunctions.NUMBER_FORMAT_PROTOTYPE,
                JSIntlObject::createNumberFormat);
        installIntlConstructor(intlObject, "Collator", 0, false, IntrinsicFunctions.COLLATOR_PROTOTYPE,
                JSIntlObject::createCollator);
        installIntlConstructor(intlObject, "PluralRules", 0, true, IntrinsicFunctions.PLURAL_RULES_PROTOTYPE,
                JSIntlObject::createPluralRules);
        installIntlConstructor(intlObject, "RelativeTimeFormat", 0, true,
                IntrinsicFunctions.RELATIVE_TIME_FORMAT_PROTOTYPE, JSIntlObject::createRelativeTimeFormat);
        installIntlConstructor(intlObject, "ListFormat", 0, true, IntrinsicFunctions.LIST_FORMAT_PROTOTYPE,
                JSIntlObject::createListFormat);
        installIntlConstructor(intlObject, "Locale", 1, true, IntrinsicFunctions.LOCALE_PROTOTYPE,
                JSIntlObject::createLocale);
        installIntlConstructor(intlObject, "DisplayNames", 2, true, IntrinsicFunctions.DISPLAY_NAMES_PROTOTYPE,
                JSIntlObject::createDisplayNames);
        JSObject segmentDataPrototype = context.createJSObject();
        defineInitializedMethod(segmentDataPrototype, JSPropertyKey.fromString("containing"), "containing", 1,
                IntlSegmentsBuiltins::containing);
        defineInitializedMethod(segmentDataPrototype, JSPropertyKey.SYMBOL_ITERATOR, "[Symbol.iterator]", 0,
                IntlSegmentsBuiltins::symbolIterator);
        installIntlConstructor(intlObject, "Segmenter", 0, true, IntrinsicFunctions.SEGMENTER_PROTOTYPE, (context,
                prototype, args) -> JSIntlObject.createSegmenter(context, prototype, segmentDataPrototype, args));
        installIntlConstructor(intlObject, "DurationFormat", 0, true, IntrinsicFunctions.DURATION_FORMAT_PROTOTYPE,
                JSIntlObject::createDurationFormat);
        defineToStringTag(intlObject, "Intl");

        defineBuiltin(globalObject, "Intl", intlObject);
    }

    /**
     * Initialize Iterator constructor and prototype. Based on ECMAScript 2024 Iterator specification.
     */
    private void initializeIteratorConstructor() {
        JSObject iteratorPrototype = context.createJSObject();

        JSNativeFunction iteratorConstructor = new JSNativeFunction(context, JSIterator.NAME, 0,
                IteratorConstructor::call, true, true);
        iteratorConstructor.defineProperty(JSPropertyKey.PROTOTYPE, iteratorPrototype,
                JSPropertyDescriptor.DataState.None);
        IntrinsicFunctions.ITERATOR_CONSTRUCTOR.install(iteratorConstructor);

        JSNativeFunction constructorGetter = new JSNativeFunction(context, "get constructor", 0,
                (childContext, thisArg, args) -> iteratorConstructor, false);
        JSNativeFunction constructorSetter = new JSNativeFunction(context, "set constructor", 1,
                (childContext, thisArg, args) -> IteratorPrototype.setIgnoringPrototype(childContext, thisArg,
                        iteratorPrototype, JSPropertyKey.CONSTRUCTOR, JSValue.argumentOrUndefined(args, 0),
                        "set Iterator.prototype.constructor"),
                false);
        iteratorPrototype.defineProperty(JSPropertyKey.CONSTRUCTOR, JSPropertyDescriptor.accessorDescriptor(
                constructorGetter, constructorSetter, JSPropertyDescriptor.AccessorState.Configurable));
        IntrinsicFunctions.ITERATOR_PROTOTYPE.install(iteratorPrototype);
        iteratorPrototype.defineProperty(JSPropertyKey.SYMBOL_ITERATOR,
                new JSNativeFunction(context, "[Symbol.iterator]", 0, (childContext, thisArg, args) -> thisArg),
                JSPropertyDescriptor.DataState.ConfigurableWritable);

        JSNativeFunction toStringTagGetter = new JSNativeFunction(context, "get [Symbol.toStringTag]", 0,
                (childContext, thisArg, args) -> new JSString(JSIterator.NAME), false);
        JSNativeFunction toStringTagSetter = new JSNativeFunction(context, "set [Symbol.toStringTag]", 1,
                (childContext, thisArg, args) -> IteratorPrototype.setIgnoringPrototype(childContext, thisArg,
                        iteratorPrototype, JSPropertyKey.SYMBOL_TO_STRING_TAG, JSValue.argumentOrUndefined(args, 0),
                        "set Iterator.prototype[Symbol.toStringTag]"),
                false);
        iteratorPrototype.defineProperty(JSPropertyKey.SYMBOL_TO_STRING_TAG, JSPropertyDescriptor.accessorDescriptor(
                toStringTagGetter, toStringTagSetter, JSPropertyDescriptor.AccessorState.Configurable));

        iteratorPrototype.defineProperty(JSPropertyKey.SYMBOL_DISPOSE,
                new JSNativeFunction(context, "[Symbol.dispose]", 0, IteratorPrototype::symbolDispose),
                JSPropertyDescriptor.DataState.ConfigurableWritable);

        // Create shared iterator-type-specific prototypes inheriting from Iterator.prototype
        // Each has its own 'next' (writable, configurable) and Symbol.toStringTag per ES2024 spec
        for (String tag : new String[]{JSIterator.ARRAY_ITERATOR, "Map Iterator", "Set Iterator", "String Iterator",
                JSIterator.SEGMENT_ITERATOR}) {
            JSObject prototype = new JSObject(context);
            prototype.setPrototype(iteratorPrototype);
            defineMethod(prototype, "next", 0, IteratorPrototype.nextOfKind(tag));
            context.registerIteratorNextIntrinsic(tag, prototype.get(JSPropertyKey.NEXT));
            prototype.defineProperty(JSPropertyKey.SYMBOL_TO_STRING_TAG, new JSString(tag),
                    JSPropertyDescriptor.DataState.Configurable);
            context.registerIteratorPrototype(tag, prototype);
        }

        JSObject iteratorHelperPrototype = new JSObject(context);
        iteratorHelperPrototype.setPrototype(iteratorPrototype);
        defineMethod(iteratorHelperPrototype, "next", 0, IteratorPrototype.stepOf(IteratorObjectKind.HELPER));
        defineMethod(iteratorHelperPrototype, "return", 0, IteratorPrototype.returnOf(IteratorObjectKind.HELPER));
        iteratorHelperPrototype.defineProperty(JSPropertyKey.SYMBOL_TO_STRING_TAG, new JSString("Iterator Helper"),
                JSPropertyDescriptor.DataState.Configurable);
        context.registerIteratorPrototype(IteratorObjectKind.HELPER.tag, iteratorHelperPrototype);

        JSObject regExpStringIteratorPrototype = new JSObject(context);
        regExpStringIteratorPrototype.setPrototype(iteratorPrototype);
        defineMethod(regExpStringIteratorPrototype, "next", 0, RegExpStringIteratorPrototype::next);
        regExpStringIteratorPrototype.defineProperty(JSPropertyKey.SYMBOL_TO_STRING_TAG,
                new JSString("RegExp String Iterator"), JSPropertyDescriptor.DataState.Configurable);
        context.registerIteratorPrototype("RegExp String Iterator", regExpStringIteratorPrototype);

        // Create %WrapForValidIteratorPrototype% for Iterator.from wrapper objects
        // This prototype inherits from Iterator.prototype and provides next/return methods
        JSObject wrapForValidIteratorPrototype = new JSObject(context);
        wrapForValidIteratorPrototype.setPrototype(iteratorPrototype);
        defineMethod(wrapForValidIteratorPrototype, "next", 0, IteratorPrototype.stepOf(IteratorObjectKind.WRAPPER));
        defineMethod(wrapForValidIteratorPrototype, "return", 0,
                IteratorPrototype.returnOf(IteratorObjectKind.WRAPPER));
        context.registerIteratorPrototype(IteratorObjectKind.WRAPPER.tag, wrapForValidIteratorPrototype);

        defineBuiltin(globalObject, JSIterator.NAME, iteratorConstructor);
    }

    /**
     * Initialize JSON object.
     */
    private void initializeJSONObject() {
        JSObject json = context.createJSObject();
        defineMethod(json, "parse", 2, (context, thisArg, args) -> jsonObject.parse(thisArg, args));
        defineMethod(json, "stringify", 3, (context, thisArg, args) -> jsonObject.stringify(thisArg, args));
        defineMethod(json, "rawJSON", 1, (context, thisArg, args) -> jsonObject.rawJSON(thisArg, args));
        defineMethod(json, "isRawJSON", 1, (context, thisArg, args) -> jsonObject.isRawJSON(thisArg, args));
        markCallerTransparent(json, "parse", "stringify", "rawJSON", "isRawJSON");
        defineToStringTag(json, "JSON");

        defineBuiltin(globalObject, "JSON", json);
    }

    /**
     * Initialize Math object.
     */
    private void initializeMathObject() {
        JSObject math = context.createJSObject();

        IntrinsicFunctions.MATH.install(math);
        IntrinsicConstant.install(math, IntrinsicConstant.MATH);
        defineToStringTag(math, "Math");

        defineBuiltin(globalObject, "Math", math);
    }

    /**
     * Set [[Prototype]] of each NativeError constructor to the Error constructor. Per ES2024 20.5.6.2: The value of the
     * [[Prototype]] internal slot of a NativeError constructor is the Error constructor.
     */
    private void initializeNativeErrorPrototypeChains() {
        JSValue errorConstructor = globalObject.get(JSError.NAME);
        if (!(errorConstructor instanceof JSObject errorObject)) {
            return;
        }
        for (JSErrorType type : JSErrorType.values()) {
            if (type == JSErrorType.Error) {
                continue;
            }
            JSValue constructor = globalObject.get(type.name());
            if (constructor instanceof JSObject constructorObject) {
                constructorObject.setPrototype(errorObject);
            }
        }
    }

    /**
     * Initialize Number constructor and prototype.
     */
    private void initializeNumberConstructor() {
        // Create Number.prototype as a Number object with [[NumberData]] = +0 (ES2024 20.1.3)
        JSNumberObject numberPrototype = new JSNumberObject(context, 0.0);
        context.transferPrototype(numberPrototype, JSObject.NAME);
        // Create Number constructor
        JSNativeFunction numberConstructor = new JSNativeFunction(context, JSNumberObject.NAME, 1,
                new JSNativeCallback.Primitive(NumberConstructor::call, JSValue.class, NumberFunction.CONVERSION),
                true);
        linkConstructor(numberConstructor, numberPrototype, JSConstructorType.NUMBER_OBJECT);
        IntrinsicFunctions.NUMBER_PROTOTYPE.install(numberPrototype);
        defineBuiltin(globalObject, JSNumberObject.NAME, numberConstructor);
        IntrinsicFunctions.GLOBAL_PARSE_FUNCTIONS.install(globalObject);

        // Number static methods. Number.parseInt and Number.parseFloat are the global functions.
        IntrinsicFunctions.NUMBER_CONSTRUCTOR.install(numberConstructor);
        defineBuiltin(numberConstructor, "parseFloat", globalObject.get("parseFloat"));
        defineBuiltin(numberConstructor, "parseInt", globalObject.get("parseInt"));
        IntrinsicConstant.install(numberConstructor, IntrinsicConstant.NUMBER);
    }

    /**
     * Initialize Object constructor and static methods.
     */
    private void initializeObjectConstructor() {
        // Create Object.prototype
        JSObject objectPrototype = context.createJSObject();
        JSNativeFunction objectConstructor = new JSNativeFunction(context, JSObject.NAME, 1, ObjectConstructor::call,
                true);
        objectConstructor.markSelfConstructing();
        linkConstructor(objectConstructor, objectPrototype);
        IntrinsicFunctions.OBJECT_PROTOTYPE.install(objectPrototype);

        // Define __proto__ as an accessor property
        JSNativeFunction prototypeGetter = new JSNativeFunction(context, "get __proto__", 0,
                ObjectPrototype::__proto__Getter);
        JSNativeFunction prototypeSetter = new JSNativeFunction(context, "set __proto__", 1,
                ObjectPrototype::__proto__Setter);
        prototypeGetter.markCallerTransparent();
        prototypeSetter.markCallerTransparent();
        JSPropertyDescriptor prototypeDescriptor = JSPropertyDescriptor.accessorDescriptor(prototypeGetter,
                prototypeSetter, JSPropertyDescriptor.AccessorState.Configurable);
        objectPrototype.defineProperty(JSPropertyKey.PROTO, prototypeDescriptor);
        IntrinsicFunctions.OBJECT_PROTOTYPE_AFTER_PROTO.install(objectPrototype);

        // Object.prototype is an immutable prototype exotic object per ES2024 9.4.7
        objectPrototype.setImmutablePrototype();

        // Object static methods
        IntrinsicFunctions.OBJECT_CONSTRUCTOR.install(objectConstructor);

        defineBuiltin(globalObject, JSObject.NAME, objectConstructor);
    }

    /**
     * Initialize Promise constructor and prototype methods.
     */
    private void initializePromiseConstructor() {
        // Create Promise.prototype
        JSObject promisePrototype = context.createJSObject();
        // Create Promise constructor as JSNativeFunction
        JSNativeFunction promiseConstructor = new JSNativeFunction(context, JSPromise.NAME, 1, PromiseConstructor::call,
                true, true);
        context.transferPrototype(promiseConstructor, JSFunction.NAME);
        linkConstructor(promiseConstructor, promisePrototype, JSConstructorType.PROMISE);
        IntrinsicFunctions.PROMISE_PROTOTYPE.install(promisePrototype);
        defineToStringTag(promisePrototype, JSPromise.NAME);

        // Static methods
        IntrinsicFunctions.PROMISE_CONSTRUCTOR.install(promiseConstructor);
        defineSpeciesGetter(promiseConstructor, PromiseConstructor::getSpecies);

        defineBuiltin(globalObject, JSPromise.NAME, promiseConstructor);
    }

    /**
     * Initialize Proxy constructor.
     */
    private void initializeProxyConstructor() {
        // Create Proxy constructor as JSNativeFunction
        // Proxy requires 'new' and takes 2 arguments (target, handler)
        JSNativeFunction proxyConstructor = new JSNativeFunction(context, JSProxy.NAME, 2, ProxyConstructor::call, true,
                true);
        proxyConstructor.setConstructorType(JSConstructorType.PROXY);
        context.transferPrototype(proxyConstructor, JSFunction.NAME);

        // Proxy has no "prototype" own property per QuickJS / spec.
        proxyConstructor.delete(JSPropertyKey.PROTOTYPE);

        // Add static methods.
        defineMethod(proxyConstructor, "revocable", 2, ProxyConstructor::revocable);

        defineBuiltin(globalObject, JSProxy.NAME, proxyConstructor);
    }

    /**
     * Initialize Reflect object.
     */
    private void initializeReflectObject() {
        JSObject reflect = context.createJSObject();
        IntrinsicFunctions.REFLECT.install(reflect);
        defineToStringTag(reflect, "Reflect");

        defineBuiltin(globalObject, "Reflect", reflect);
    }

    /**
     * Initialize RegExp constructor and prototype.
     */
    private void initializeRegExpConstructor() {
        // Create RegExp.prototype
        JSObject regexpPrototype = context.createJSObject();
        JSNativeFunction regexpConstructor = new JSNativeFunction(context, JSRegExp.NAME, 2, RegExpConstructor::call,
                true);
        linkConstructor(regexpConstructor, regexpPrototype, JSConstructorType.REGEXP);
        IntrinsicFunctions.REGEXP_PROTOTYPE.install(regexpPrototype);
        regexpPrototype.defineProperty(JSPropertyKey.SYMBOL_MATCH,
                new JSNativeFunction(context, "[Symbol.match]", 1, RegExpPrototype::symbolMatch),
                JSPropertyDescriptor.DataState.ConfigurableWritable);
        regexpPrototype.defineProperty(JSPropertyKey.SYMBOL_MATCH_ALL,
                new JSNativeFunction(context, "[Symbol.matchAll]", 1, RegExpPrototype::symbolMatchAll),
                JSPropertyDescriptor.DataState.ConfigurableWritable);
        regexpPrototype.defineProperty(JSPropertyKey.SYMBOL_REPLACE,
                new JSNativeFunction(context, "[Symbol.replace]", 2, RegExpPrototype::symbolReplace),
                JSPropertyDescriptor.DataState.ConfigurableWritable);
        regexpPrototype.defineProperty(JSPropertyKey.SYMBOL_SEARCH,
                new JSNativeFunction(context, "[Symbol.search]", 1, RegExpPrototype::symbolSearch),
                JSPropertyDescriptor.DataState.ConfigurableWritable);
        regexpPrototype.defineProperty(JSPropertyKey.SYMBOL_SPLIT,
                new JSNativeFunction(context, "[Symbol.split]", 2, RegExpPrototype::symbolSplit),
                JSPropertyDescriptor.DataState.ConfigurableWritable);

        // AnnexB legacy RegExp static accessor properties.
        // Each getter validates SameValue(C, thisValue) per GetLegacyRegExpStaticProperty.
        for (String legacyGetterSetterName : new String[]{"input", "$_"}) {
            JSNativeFunction legacyGetter = new JSNativeFunction(context, "get " + legacyGetterSetterName, 0,
                    (context, thisArg, args) -> {
                        if (thisArg != regexpConstructor) {
                            return context.throwTypeError("Generic static accessor property access is not supported");
                        }
                        return new JSString(context.getRegExpLegacyInput());
                    }, false);
            JSNativeFunction legacySetter = new JSNativeFunction(context, "set " + legacyGetterSetterName, 1,
                    (context, thisArg, args) -> {
                        if (thisArg != regexpConstructor) {
                            return context.throwTypeError("Generic static accessor property access is not supported");
                        }
                        JSValue inputArgumentValue = JSValue.argumentOrUndefined(args, 0);
                        JSString inputString = JSTypeConversions.toString(context, inputArgumentValue);
                        if (context.hasPendingException()) {
                            return JSUndefined.INSTANCE;
                        }
                        context.setRegExpLegacyInput(inputString.value());
                        return JSUndefined.INSTANCE;
                    }, false);
            regexpConstructor.defineProperty(JSPropertyKey.fromString(legacyGetterSetterName), legacyGetter,
                    legacySetter, JSPropertyDescriptor.AccessorState.Configurable);
        }
        for (String legacyGetterName : new String[]{"lastMatch", "$&", "lastParen", "$+", "leftContext", "$`",
                "rightContext", "$'"}) {
            JSNativeFunction legacyGetter = new JSNativeFunction(context, "get " + legacyGetterName, 0,
                    (context, thisArg, args) -> {
                        if (thisArg != regexpConstructor) {
                            return context.throwTypeError("Generic static accessor property access is not supported");
                        }
                        String legacyValue;
                        if ("$&".equals(legacyGetterName) || "lastMatch".equals(legacyGetterName)) {
                            legacyValue = context.getRegExpLegacyLastMatch();
                        } else if ("$'".equals(legacyGetterName) || "rightContext".equals(legacyGetterName)) {
                            legacyValue = context.getRegExpLegacyRightContext();
                        } else if ("$+".equals(legacyGetterName) || "lastParen".equals(legacyGetterName)) {
                            legacyValue = context.getRegExpLegacyLastParen();
                        } else if ("$`".equals(legacyGetterName) || "leftContext".equals(legacyGetterName)) {
                            legacyValue = context.getRegExpLegacyLeftContext();
                        } else {
                            legacyValue = "";
                        }
                        return new JSString(legacyValue);
                    }, false);
            regexpConstructor.defineProperty(JSPropertyKey.fromString(legacyGetterName), legacyGetter,
                    JSPropertyDescriptor.AccessorState.Configurable);
        }
        // $1..$9
        for (int i = 1; i <= 9; i++) {
            final String dollarName = "$" + i;
            final int captureIndex = i;
            JSNativeFunction dollarGetter = new JSNativeFunction(context, "get " + dollarName, 0,
                    (context, thisArg, args) -> {
                        if (thisArg != regexpConstructor) {
                            return context.throwTypeError("Generic static accessor property access is not supported");
                        }
                        return new JSString(context.getRegExpLegacyCapture(captureIndex));
                    }, false);
            regexpConstructor.defineProperty(JSPropertyKey.fromString(dollarName), dollarGetter,
                    JSPropertyDescriptor.AccessorState.Configurable);
        }

        defineMethod(regexpConstructor, "escape", 1, RegExpConstructor::escape);
        defineSpeciesGetter(regexpConstructor, RegExpConstructor::getSpecies);

        defineBuiltin(globalObject, JSRegExp.NAME, regexpConstructor);
    }

    /**
     * Initialize String constructor and prototype.
     */
    private void initializeStringConstructor() {
        // Create String.prototype - per ES spec, it is itself a String object whose value is ""
        JSObject stringPrototype = new JSStringObject(context);
        context.transferPrototype(stringPrototype, JSObject.NAME);
        // String.prototype.length is a data property with value 0 (not writable, not enumerable, not configurable)
        stringPrototype.defineProperty(JSPropertyKey.LENGTH, JSNumber.of(0), JSPropertyDescriptor.DataState.None);

        // Create String constructor
        JSNativeFunction stringConstructor = new JSNativeFunction(context, JSString.NAME, 1,
                StringConstructor.Conversion.STRING, true);
        linkConstructor(stringConstructor, stringPrototype, JSConstructorType.STRING_OBJECT);
        IntrinsicFunctions.STRING_PROTOTYPE.install(stringPrototype);

        // String.prototype[Symbol.iterator]
        stringPrototype.defineProperty(JSPropertyKey.SYMBOL_ITERATOR,
                new JSNativeFunction(context, "[Symbol.iterator]", 0, StringPrototype::symbolIterator),
                JSPropertyDescriptor.DataState.ConfigurableWritable);

        // Add static methods
        IntrinsicFunctions.STRING_CONSTRUCTOR.install(stringConstructor);

        defineBuiltin(globalObject, JSString.NAME, stringConstructor);
    }

    /**
     * Initialize Symbol constructor and static methods.
     */
    private void initializeSymbolConstructor() {
        // Create Symbol.prototype that inherits from Object.prototype
        JSObject symbolPrototype = context.createJSObject();
        context.transferPrototype(symbolPrototype, JSObject.NAME);

        // Create Symbol constructor
        // Note: Symbol cannot be called with 'new' in JavaScript (throws TypeError)
        // Symbol objects are created using Object(symbolValue) for use with Proxy
        JSNativeFunction symbolConstructor = new JSNativeFunction(context, JSSymbol.NAME, 0, SymbolConstructor::call,
                true);
        linkConstructor(symbolConstructor, symbolPrototype, JSConstructorType.SYMBOL_OBJECT);

        defineMethod(symbolPrototype, "toString", 0, SymbolPrototype::toString);
        defineMethod(symbolPrototype, "valueOf", 0, SymbolPrototype::valueOf);
        defineGetter(symbolPrototype, "description", SymbolPrototype::getDescription);
        defineToStringTag(symbolPrototype, JSSymbol.NAME);
        symbolPrototype.defineProperty(JSPropertyKey.SYMBOL_TO_PRIMITIVE,
                new JSNativeFunction(context, "[Symbol.toPrimitive]", 1, SymbolPrototype::symbolToPrimitive),
                JSPropertyDescriptor.DataState.Configurable);

        // Symbol static methods
        defineMethod(symbolConstructor, "for", 1, SymbolConstructor::for_);
        defineMethod(symbolConstructor, "keyFor", 1, SymbolConstructor::keyFor);
        markCallerTransparent(symbolConstructor, "for", "keyFor");

        // Well-known symbols (ES2015+)
        IntrinsicConstant.install(symbolConstructor, IntrinsicConstant.SYMBOL);

        defineBuiltin(globalObject, JSSymbol.NAME, symbolConstructor);
    }

    private void initializeTemporalNow(JSObject temporalObject) {
        JSObject nowObject = context.createJSObject();
        defineMethod(nowObject, "instant", 0, TemporalNow::instant);
        defineMethod(nowObject, "timeZoneId", 0, TemporalNow::timeZoneId);
        defineMethod(nowObject, "plainDateTimeISO", 0, TemporalNow::plainDateTimeISO);
        defineMethod(nowObject, "zonedDateTimeISO", 0, TemporalNow::zonedDateTimeISO);
        defineMethod(nowObject, "plainDateISO", 0, TemporalNow::plainDateISO);
        defineMethod(nowObject, "plainTimeISO", 0, TemporalNow::plainTimeISO);
        markCallerTransparent(nowObject, "plainDateISO", "plainDateTimeISO", "plainTimeISO", "zonedDateTimeISO");
        defineToStringTag(nowObject, "Temporal.Now");

        defineBuiltin(temporalObject, "Now", nowObject);
    }

    private void initializeTemporalObject() {
        JSObject temporalObject = context.createJSObject();
        // Register Temporal on globalThis first so prototype lookup works during construction
        defineBuiltin(globalObject, "Temporal", temporalObject);

        initializeTemporalNow(temporalObject);
        TemporalIntrinsic.PLAIN_DATE.install(temporalObject);
        TemporalIntrinsic.PLAIN_TIME.install(temporalObject);
        TemporalIntrinsic.PLAIN_DATE_TIME.install(temporalObject);
        TemporalIntrinsic.ZONED_DATE_TIME.install(temporalObject);
        TemporalIntrinsic.DURATION.install(temporalObject);
        TemporalIntrinsic.INSTANT.install(temporalObject);
        TemporalIntrinsic.PLAIN_YEAR_MONTH.install(temporalObject);
        TemporalIntrinsic.PLAIN_MONTH_DAY.install(temporalObject);
        defineToStringTag(temporalObject, "Temporal");
    }

    /**
     * Initialize all TypedArray constructors. Per ES spec, creates the %TypedArray% intrinsic (shared parent) and
     * individual typed array constructors that inherit from it.
     */
    private void initializeTypedArrayConstructors() {
        JSValue arrayToString = JSUndefined.INSTANCE;
        JSValue arrayConstructorValue = globalObject.get(JSArray.NAME);
        if (arrayConstructorValue instanceof JSObject arrayConstructor) {
            JSValue arrayPrototypeValue = arrayConstructor.get(JSPropertyKey.PROTOTYPE);
            if (arrayPrototypeValue instanceof JSObject arrayPrototype) {
                arrayToString = arrayPrototype.get(JSPropertyKey.TO_STRING);
            }
        }

        // Create %TypedArray%.prototype — the shared prototype for all typed array prototypes
        JSObject typedArrayPrototype = context.createJSObject();

        // Create %TypedArray% constructor — abstract, throws if called directly
        // Per spec: %TypedArray% is not exposed as a global but is the [[Prototype]] of all typed array constructors
        JSNativeFunction typedArrayConstructor = new JSNativeFunction(context, "TypedArray", 0, (context, thisArg,
                args) -> context.throwTypeError("Abstract class TypedArray not directly constructable"), true);
        context.transferPrototype(typedArrayConstructor, JSFunction.NAME);
        linkConstructor(typedArrayConstructor, typedArrayPrototype);

        IntrinsicFunctions.TYPED_ARRAY_PROTOTYPE.install(typedArrayPrototype);
        if (arrayToString instanceof JSFunction) {
            typedArrayPrototype.defineProperty(JSPropertyKey.TO_STRING, arrayToString,
                    JSPropertyDescriptor.DataState.ConfigurableWritable);
        } else {
            defineMethod(typedArrayPrototype, "toString", 0, TypedArrayPrototype::toString);
        }
        typedArrayPrototype.defineProperty(JSPropertyKey.SYMBOL_TO_STRING_TAG,
                new JSNativeFunction(context, "get [Symbol.toStringTag]", 0, TypedArrayPrototype::getToStringTag),
                JSPropertyDescriptor.AccessorState.Configurable);
        typedArrayPrototype.defineProperty(JSPropertyKey.SYMBOL_ITERATOR, typedArrayPrototype.get(JSPropertyKey.VALUES),
                JSPropertyDescriptor.DataState.ConfigurableWritable);

        // Add static methods to %TypedArray%
        defineMethod(typedArrayConstructor, "of", 0, TypedArrayConstructor::of);
        defineMethod(typedArrayConstructor, "from", 1, TypedArrayConstructor::from);
        defineSpeciesGetter(typedArrayConstructor, TypedArrayConstructor::getSpecies);

        for (JSTypedArrayKind kind : JSTypedArrayKind.INSTALLATION_ORDER) {
            // Each concrete typed array prototype inherits from %TypedArray%.prototype
            JSObject prototype = context.createJSObject();
            prototype.setPrototype(typedArrayPrototype);
            // Each concrete constructor inherits from %TypedArray%
            JSNativeFunction constructor = new JSNativeFunction(context, kind.name, 3, kind.callback, true, true);
            constructor.setPrototype(typedArrayConstructor);
            constructor.defineProperty(JSPropertyKey.PROTOTYPE, prototype, JSPropertyDescriptor.DataState.None);
            constructor.setConstructorType(kind.type);
            constructor.defineProperty(JSPropertyKey.fromString("BYTES_PER_ELEMENT"), JSNumber.of(kind.bytesPerElement),
                    JSPropertyDescriptor.DataState.None);

            prototype.defineProperty(JSPropertyKey.CONSTRUCTOR, constructor,
                    JSPropertyDescriptor.DataState.ConfigurableWritable);
            prototype.defineProperty(JSPropertyKey.fromString("BYTES_PER_ELEMENT"), JSNumber.of(kind.bytesPerElement),
                    JSPropertyDescriptor.DataState.None);

            // Add Uint8Array-specific base64/hex methods
            if (JSUint8Array.NAME.equals(kind.name)) {
                // Static methods on constructor
                defineMethod(constructor, "fromBase64", 1, Uint8ArrayBase64Hex::fromBase64);
                defineMethod(constructor, "fromHex", 1, Uint8ArrayBase64Hex::fromHex);
                markCallerTransparent(constructor, "fromBase64", "fromHex");

                // Prototype methods
                IntrinsicFunctions.UINT8_ARRAY_PROTOTYPE.install(prototype);
            }

            defineBuiltin(globalObject, kind.name, constructor);
        }
    }

    private void installConsoleMethod(JSObject target, String name, JSNativeCallback callback) {
        target.set(name, new JSNativeFunction(context, name, 0, callback));
    }

    private void installIntlConstructor(JSObject intl, String name, int length, boolean requiresNew,
            IntrinsicFunctions methods, IntlConstructor factory) {
        JSObject prototype = context.createJSObject();
        JSNativeFunction constructor = new JSNativeFunction(context, name, length, (context, receiver, args) -> {
            if (context.getNativeConstructorNewTarget() != null) {
                return factory.create(context, prototype, args);
            }
            if (requiresNew) {
                return context.throwTypeError("Constructor Intl." + name + " requires 'new'");
            }
            JSValue service = factory.create(context, prototype, args);
            return methods == IntrinsicFunctions.COLLATOR_PROTOTYPE
                    ? service
                    : IntlLegacyConstructor.chain(context, name, receiver, service);
        }, true);
        constructor.markSelfConstructing();
        constructor.markCallerTransparent();
        linkConstructor(constructor, prototype);
        methods.install(prototype);
        defineToStringTag(prototype, "Intl." + name);
        if (methods != IntrinsicFunctions.LOCALE_PROTOTYPE) {
            defineMethod(constructor, "supportedLocalesOf", 1, (context, receiver, args) -> JSIntlObject
                    .supportedLocalesOf(context, args, "Intl." + name + ".supportedLocalesOf"));
            markCallerTransparent(constructor, "supportedLocalesOf");
        }
        defineBuiltin(intl, name, constructor);
    }

    static void defineBuiltin(JSObject target, String name, JSValue value) {
        target.defineProperty(JSPropertyKey.fromString(name), value,
                JSPropertyDescriptor.DataState.ConfigurableWritable);
    }

    static void defineGetter(JSObject prototype, String name, JSNativeCallback getter) {
        JSNativeFunction getterFunction = new JSNativeFunction(prototype.getContext(), "get " + name, 0, getter);
        prototype.defineProperty(JSPropertyKey.fromString(name), getterFunction,
                JSPropertyDescriptor.AccessorState.Configurable);
    }

    static void defineMethod(JSObject target, String name, int length, JSNativeCallback callback) {
        defineBuiltin(target, name, new JSNativeFunction(target.getContext(), name, length, callback));
    }

    static void defineSpeciesGetter(JSObject constructor, JSNativeCallback callback) {
        constructor.defineProperty(JSPropertyKey.SYMBOL_SPECIES,
                new JSNativeFunction(constructor.getContext(), "get [Symbol.species]", 0, callback),
                JSPropertyDescriptor.AccessorState.Configurable);
    }

    static void defineToStringTag(JSObject target, String tag) {
        target.defineProperty(JSPropertyKey.SYMBOL_TO_STRING_TAG, new JSString(tag),
                JSPropertyDescriptor.DataState.Configurable);
    }

    public static void initialize(JSContext context, JSObject globalObject, JSConsole console, JSONObject jsonObject) {
        new GlobalObjectInitializer(context, globalObject, console, jsonObject).initialize();
    }

    static void linkConstructor(JSObject constructor, JSObject prototype) {
        linkConstructor(constructor, prototype, null);
    }

    static void linkConstructor(JSObject constructor, JSObject prototype, JSConstructorType type) {
        constructor.defineProperty(JSPropertyKey.PROTOTYPE, prototype, JSPropertyDescriptor.DataState.None);
        if (type != null) {
            constructor.setConstructorType(type);
        }
        prototype.defineProperty(JSPropertyKey.CONSTRUCTOR, constructor,
                JSPropertyDescriptor.DataState.ConfigurableWritable);
    }

    /**
     * Mark built-ins so that a function they call reports the script that called them as its legacy {@code caller}; see
     * {@link JSNativeFunction#isCallerTransparent()}.
     */
    static void markCallerTransparent(JSObject holder, String... names) {
        for (String name : names) {
            ((JSNativeFunction) holder.get(JSPropertyKey.fromString(name))).markCallerTransparent();
        }
    }

    @FunctionalInterface
    private interface IntlConstructor {
        JSValue create(JSContext context, JSObject prototype, JSValue[] args);
    }
}
