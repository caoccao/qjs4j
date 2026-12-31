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

package com.caoccao.qjs4j.core.realm;

import com.caoccao.qjs4j.core.JSArray;
import com.caoccao.qjs4j.core.JSBigInt;
import com.caoccao.qjs4j.core.JSBigIntObject;
import com.caoccao.qjs4j.core.JSBoolean;
import com.caoccao.qjs4j.core.JSBooleanObject;
import com.caoccao.qjs4j.core.JSBoundFunction;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSDate;
import com.caoccao.qjs4j.core.JSError;
import com.caoccao.qjs4j.core.JSFunction;
import com.caoccao.qjs4j.core.JSIterator;
import com.caoccao.qjs4j.core.JSMap;
import com.caoccao.qjs4j.core.JSNativeFunction;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSNumberObject;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPromise;
import com.caoccao.qjs4j.core.JSProxy;
import com.caoccao.qjs4j.core.JSRegExp;
import com.caoccao.qjs4j.core.JSSet;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSStringObject;
import com.caoccao.qjs4j.core.JSSymbol;
import com.caoccao.qjs4j.core.JSSymbolObject;
import com.caoccao.qjs4j.core.JSTypedArray;
import com.caoccao.qjs4j.core.JSUint8Array;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.disposable.JSDisposeCapability;
import com.caoccao.qjs4j.core.function.JSConstructorType;
import com.caoccao.qjs4j.core.iterator.CollectionType;
import com.caoccao.qjs4j.core.property.IterationGuard;
import com.caoccao.qjs4j.core.property.PropertyGuard;
import com.caoccao.qjs4j.core.property.ProtocolGuard;
import com.caoccao.qjs4j.core.property.SpeciesGuard;
import com.caoccao.qjs4j.core.property.JSPropertyCache;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * One realm's intrinsic objects, and the rules for finding the right prototype for a new object.
 * <p>
 * QuickJS keeps these on {@code struct JSContext} as {@code class_proto[]} plus a handful of named fields; this is the
 * same set, held together rather than scattered through the context. It holds the prototypes that are looked up often
 * enough to be worth caching ({@code Object}, {@code Date}, {@code Promise}, {@code RegExp}), the ones that are
 * deliberately not reachable from the global object at all (the generator and async-function chains,
 * {@code %ThrowTypeError%}), and the shared iterator prototypes keyed by their {@code Symbol.toStringTag}.
 * <p>
 * It also implements OrdinaryCreateFromConstructor's prototype lookup — {@code getPrototypeFromConstructor} and the
 * {@code getIntrinsicDefaultPrototypeName} mapping behind it — and GetFunctionRealm, both of which have to be able to
 * ask a <em>different</em> realm for its intrinsics, which is why those take a {@link JSContext} rather than reading
 * this one.
 */
public final class RealmIntrinsics {
    /**
     * The namespace objects whose members {@link #cacheFromGlobalObject} also records.
     */
    private static final List<String> INTRINSIC_NAMESPACES = List.of("Intl", "JSON", "Temporal");
    /**
     * The properties of {@code %RegExp.prototype%} that methods such as {@code split} read, also when they create
     * another regular expression.
     */
    private static final JSPropertyKey[] REG_EXP_PROTOCOL = {JSPropertyKey.EXEC, JSPropertyKey.CONSTRUCTOR,
            JSPropertyKey.SYMBOL_MATCH, JSPropertyKey.SYMBOL_MATCH_ALL, JSPropertyKey.SYMBOL_REPLACE,
            JSPropertyKey.SYMBOL_SEARCH, JSPropertyKey.SYMBOL_SPLIT, JSPropertyKey.fromString("flags"),
            JSPropertyKey.fromString("hasIndices"), JSPropertyKey.fromString("global"),
            JSPropertyKey.fromString("ignoreCase"), JSPropertyKey.fromString("multiline"),
            JSPropertyKey.fromString("dotAll"), JSPropertyKey.fromString("unicode"),
            JSPropertyKey.fromString("unicodeSets"), JSPropertyKey.fromString("sticky")};
    /** What iterating an array of this realm depends on, or null until something has asked for it. */
    private IterationGuard arrayIterationGuard;
    /**
     * {@code %Array.prototype.values%}, which every unmapped and mapped arguments object gets as its
     * {@code @@iterator}, whatever {@code Array.prototype[Symbol.iterator]} holds by then.
     */
    private JSObject arrayPrototypeValues;
    /** What tells whether arrays create other arrays with {@code %Array%}. */
    private SpeciesGuard arraySpecies;
    // Internal constructor references (not exposed in global scope)
    private JSObject asyncFunctionConstructor;
    private JSObject asyncGeneratorFunctionPrototype;
    // Async generator prototype chain (not exposed in global scope)
    private JSObject asyncGeneratorPrototype;
    /**
     * {@code %BigInt.prototype%}, {@code %Boolean.prototype%}, {@code %Number.prototype%}, {@code %String.prototype%}
     * and {@code %Symbol.prototype%}: where a property read on a primitive starts. Null until the realm has finished
     * initializing.
     */
    private JSObject bigIntPrototype;
    private JSObject booleanPrototype;
    private JSObject cachedArrayPrototype;
    private JSObject cachedDatePrototype;
    private JSObject cachedErrorConstructor;
    // Cached Function.prototype for fast closure creation
    private JSObject cachedFunctionPrototype;
    // Cached Object.prototype for fast internal object creation
    private JSObject cachedObjectPrototype;
    private JSObject cachedPromiseConstructor;
    private JSObject cachedPromisePrototype;
    private JSObject cachedRegExpConstructor;
    private JSObject cachedRegExpPrototype;
    private final JSContext context;
    /**
     * The collator {@code localeCompare} uses when called without locales and options, and the default locale it was
     * made for: resolving a collator's options on every call made a {@code localeCompare} comparator sort about 15
     * times slower than QuickJS. Released with the other realm objects when the context closes.
     */
    private JSValue defaultLocaleCompareCollator;
    private Locale defaultLocaleCompareCollatorLocale;
    private JSObject disposeCapabilityPrototype;
    /** {@code %Error.prototype.toString%}, or null before the realm has finished initializing. */
    private JSValue errorPrototypeToString;
    /** The original Function.prototype.call, independent of later property changes. */
    private JSValue functionPrototypeCall;
    // Generator prototype chain (not exposed in global scope)
    private JSObject generatorFunctionPrototype;
    /** {@code %GeneratorPrototype%.next}, or null before the realm is initialized. */
    private JSValue generatorNextIntrinsic;
    /** Where {@code Intl} keeps the formatter of an object that a constructor was called on, or null before that. */
    private JSSymbol intlFallbackSymbol;
    /**
     * The realm's global constructors and namespace objects ({@code %Array%}, {@code %JSON%}, ...) by global name, as
     * the global object held them when the realm finished initializing. Empty until then.
     * <p>
     * Engine-created values take their prototype from here, never from the live global binding: a script that assigns
     * {@code Array = function () {}} must not take {@code push} away from every array literal, and a replaced
     * {@code TypeError} must not change what the engine throws. It is also one hash lookup per allocation instead of a
     * global-object lookup followed by a {@code prototype} lookup.
     */
    private final Map<String, JSObject> intrinsicGlobals = new HashMap<>();
    /**
     * The {@code prototype} of each constructor in {@link #intrinsicGlobals}: {@code %Array.prototype%} and so on.
     */
    private final Map<String, JSObject> intrinsicPrototypes = new HashMap<>();
    /**
     * The {@code next} functions of the Array, Map, Set and String iterator prototypes.
     */
    private final List<JSValue> iteratorNextIntrinsics = new ArrayList<>(4);
    /** The kind of iterator each of {@link #iteratorNextIntrinsics} steps, at the same index. */
    private final List<String> iteratorNextIntrinsicTags = new ArrayList<>(4);
    /** Shared iterator prototypes by toStringTag (e.g., "Array Iterator" → %ArrayIteratorPrototype%). */
    private final Map<String, JSObject> iteratorPrototypes = new HashMap<>();
    private IterationGuard mapIterationGuard;
    private JSObject numberPrototype;
    /** {@code %Object.prototype.toString%}, or null before the realm has finished initializing. */
    private JSValue objectPrototypeToString;
    /** What tells whether promises create other promises with {@code %Promise%}. */
    private SpeciesGuard promiseSpecies;
    /** What tells whether promises have the {@code then} of the realm. */
    private PropertyGuard promiseThen;
    /** Where the regular expressions of this realm find {@code exec}, which every operation on one depends on. */
    private final JSPropertyCache regExpExecCache = new JSPropertyCache(JSPropertyKey.EXEC,
            JSPropertyCache.Operation.GET);
    /** Covers what the methods of a string read from a regular expression, which all is on its prototype. */
    private ProtocolGuard regExpProtocol;
    /** The original %RegExp.prototype.exec% for this realm. */
    private JSValue regExpPrototypeExec;
    private ProtocolGuard regExpSpecies;
    private IterationGuard setIterationGuard;
    private IterationGuard stringIterationGuard;
    private JSObject stringPrototype;
    private JSObject symbolPrototype;
    // The %ThrowTypeError% intrinsic (shared across Function.prototype and strict arguments)
    private JSNativeFunction throwTypeErrorIntrinsic;
    private IterationGuard typedArrayIterationGuard;

    private PropertyGuard typedArrayLength;

    public RealmIntrinsics(JSContext context) {
        this.context = context;
    }

    /**
     * Cache the prototypes that are looked up often enough to be worth it.
     * <p>
     * Called once the global object has been populated: each of these is reachable through {@code globalThis} and would
     * otherwise cost two property lookups per allocation.
     *
     * @param globalObject
     *            the realm's global object
     */
    public void cacheFromGlobalObject(JSObject globalObject) {
        cachedObjectPrototype = prototypeOrDefault(globalObject.get(JSObject.NAME), cachedObjectPrototype);
        cachedDatePrototype = prototypeOrDefault(globalObject.get(JSDate.NAME), cachedDatePrototype);
        // Installed by the engine itself before this runs.
        cachedPromiseConstructor = (JSObject) globalObject.get(JSPromise.NAME);
        cachedPromisePrototype = prototypeOrDefault(cachedPromiseConstructor, cachedPromisePrototype);
        // Installed by the engine itself before this runs.
        cachedErrorConstructor = (JSObject) globalObject.get(JSError.NAME);
        JSValue regExpConstructor = globalObject.get(JSRegExp.NAME);
        if (regExpConstructor instanceof JSObject regExpConstructorObject) {
            cachedRegExpConstructor = regExpConstructorObject;
            cachedRegExpPrototype = prototypeOrDefault(regExpConstructorObject, cachedRegExpPrototype);
        }
        cacheIntrinsics(globalObject, "");
        // The members of the namespaces whose constructors and functions the engine itself uses, as
        // "Intl.Collator", "JSON.parse", "Temporal.PlainDate".
        for (String namespace : INTRINSIC_NAMESPACES) {
            JSObject namespaceObject = intrinsicGlobals.get(namespace);
            if (namespaceObject != null) {
                cacheIntrinsics(namespaceObject, namespace + ".");
            }
        }
        bigIntPrototype = intrinsicPrototypes.get(JSBigIntObject.NAME);
        booleanPrototype = intrinsicPrototypes.get(JSBooleanObject.NAME);
        numberPrototype = intrinsicPrototypes.get(JSNumberObject.NAME);
        stringPrototype = intrinsicPrototypes.get(JSStringObject.NAME);
        symbolPrototype = intrinsicPrototypes.get(JSSymbolObject.NAME);
        // Array.prototype and its @@iterator, %Array.prototype.values%, exist once the realm is initialized.
        cachedArrayPrototype = intrinsicPrototypes.get(JSArray.NAME);
        arrayPrototypeValues = (JSObject) cachedArrayPrototype.get(JSPropertyKey.SYMBOL_ITERATOR);
        cachedFunctionPrototype = intrinsicPrototypes.get(JSFunction.NAME);
        errorPrototypeToString = intrinsicPrototypes.get(JSError.NAME).get(JSPropertyKey.TO_STRING);
        functionPrototypeCall = cachedFunctionPrototype.get("call");
        objectPrototypeToString = intrinsicPrototypes.get(JSObject.NAME).get(JSPropertyKey.TO_STRING);
        regExpPrototypeExec = cachedRegExpPrototype == null
                ? null
                : cachedRegExpPrototype.getOwnDataPropertyForDiagnostics(JSPropertyKey.EXEC);
        // The guards exist before the first loop runs. HotSpot would compile a creation on demand into all loops.
        arrayIterationGuard = new IterationGuard(cachedArrayPrototype, arrayPrototypeValues,
                getIteratorPrototype(JSIterator.ARRAY_ITERATOR), getIteratorNextIntrinsic(JSIterator.ARRAY_ITERATOR));
        mapIterationGuard = createIterationGuard(intrinsicPrototypes.get(JSMap.NAME), "Map Iterator");
        setIterationGuard = createIterationGuard(intrinsicPrototypes.get(JSSet.NAME), "Set Iterator");
        stringIterationGuard = createIterationGuard(stringPrototype, "String Iterator");
        typedArrayIterationGuard = createIterationGuard(intrinsicPrototypes.get(JSUint8Array.NAME).getPrototype(),
                JSIterator.ARRAY_ITERATOR);
        if (regExpPrototypeExec != null) {
            regExpProtocol = new ProtocolGuard(cachedRegExpPrototype, REG_EXP_PROTOCOL);
            regExpSpecies = new ProtocolGuard(cachedRegExpConstructor, JSPropertyKey.SYMBOL_SPECIES);
        }
        arraySpecies = new SpeciesGuard(intrinsicGlobals.get(JSArray.NAME), cachedArrayPrototype);
        promiseSpecies = new SpeciesGuard(cachedPromiseConstructor, cachedPromisePrototype);
        promiseThen = PropertyGuard.ofData(cachedPromisePrototype, JSPropertyKey.THEN);
        typedArrayLength = PropertyGuard.ofGetter(intrinsicPrototypes.get(JSUint8Array.NAME).getPrototype(),
                JSPropertyKey.LENGTH);
    }

    private void cacheIntrinsics(JSObject holder, String prefix) {
        for (JSPropertyKey key : holder.getOwnPropertyKeys()) {
            if (key.isString() && holder.get(key) instanceof JSObject intrinsic) {
                String name = prefix + key.asString();
                intrinsicGlobals.put(name, intrinsic);
                if (intrinsic instanceof JSFunction
                        && intrinsic.get(JSPropertyKey.PROTOTYPE) instanceof JSObject prototype) {
                    intrinsicPrototypes.put(name, prototype);
                }
            }
        }
    }

    private IterationGuard createIterationGuard(JSObject prototype, String iteratorTag) {
        return new IterationGuard(prototype, prototype.get(JSPropertyKey.SYMBOL_ITERATOR),
                getIteratorPrototype(iteratorTag), getIteratorNextIntrinsic(iteratorTag));
    }

    /**
     * What tells whether iterating an array of this realm runs only the engine's own code.
     *
     * @return the guard, or null before the realm has finished initializing
     */
    public IterationGuard getArrayIterationGuard() {
        return arrayIterationGuard;
    }

    /**
     * {@code %Array.prototype.values%}, or null before the realm has finished initializing.
     */
    public JSObject getArrayPrototypeValues() {
        return arrayPrototypeValues;
    }

    /**
     * Get the AsyncFunction constructor (internal use only). Used for setting up prototype chains for async functions.
     */
    public JSObject getAsyncFunctionConstructor() {
        return asyncFunctionConstructor;
    }

    public JSObject getAsyncGeneratorFunctionPrototype() {
        return asyncGeneratorFunctionPrototype;
    }

    public JSObject getAsyncGeneratorPrototype() {
        return asyncGeneratorPrototype;
    }

    /**
     * {@code %Array.prototype%}, or null before the realm has finished initializing.
     */
    public JSObject getCachedArrayPrototype() {
        return cachedArrayPrototype;
    }

    public JSObject getCachedDatePrototype() {
        return cachedDatePrototype;
    }

    /**
     * The realm's {@code %Error%}, whose {@code stackTraceLimit} bounds every stack trace the realm captures.
     *
     * @return the constructor, or null before the global object is populated
     */
    public JSObject getCachedErrorConstructor() {
        return cachedErrorConstructor;
    }

    public JSObject getCachedPromiseConstructor() {
        return cachedPromiseConstructor;
    }

    public JSObject getCachedPromisePrototype() {
        return cachedPromisePrototype;
    }

    public JSObject getCachedRegExpConstructor() {
        return cachedRegExpConstructor;
    }

    public JSObject getCachedRegExpPrototype() {
        return cachedRegExpPrototype;
    }

    /**
     * Get the %ThrowTypeError% intrinsic function. This is the single shared function used for Function.prototype
     * caller/arguments and strict mode arguments.callee per ES spec.
     */
    public JSValue getDefaultLocaleCompareCollator(Locale locale) {
        return locale.equals(defaultLocaleCompareCollatorLocale) ? defaultLocaleCompareCollator : null;
    }

    /**
     * The prototype of the realm's dispose capabilities, created on first use: no script can reach it.
     */
    public JSObject getDisposeCapabilityPrototype() {
        if (disposeCapabilityPrototype == null) {
            disposeCapabilityPrototype = JSDisposeCapability.createPrototype(context);
        }
        return disposeCapabilityPrototype;
    }

    public JSObject getFunctionPrototype() {
        return cachedFunctionPrototype;
    }

    /** GetFunctionRealm (ES2024 7.3.25). Proxies and bound functions have the realm of the function that they reach. */
    public JSContext getFunctionRealm(JSObject constructor) {
        JSValue target = constructor;
        while (true) {
            if (target instanceof JSBoundFunction boundFunction) {
                target = boundFunction.getTarget();
            } else if (target instanceof JSProxy proxy) {
                if (proxy.isRevoked()) {
                    context.throwTypeError("Cannot perform 'GetFunctionRealm' on a proxy that has been revoked");
                    return context;
                }
                target = proxy.getTarget();
            } else {
                JSContext homeContext = target instanceof JSFunction function ? function.getHomeContext() : null;
                return homeContext != null ? homeContext : context;
            }
        }
    }

    /**
     * Get the GeneratorFunction prototype (internal use only). Used for setting up prototype chains for generator
     * functions.
     */
    public JSObject getGeneratorFunctionPrototype() {
        return generatorFunctionPrototype;
    }

    /** {@code %Intl%.[[FallbackSymbol]]} of ECMA-402, created on first use. */
    public JSSymbol getIntlFallbackSymbol() {
        if (intlFallbackSymbol == null) {
            intlFallbackSymbol = new JSSymbol("IntlLegacyConstructedSymbol");
        }
        return intlFallbackSymbol;
    }

    public String getIntrinsicDefaultPrototypeName(JSFunction function) {
        JSConstructorType constructorType = function.getConstructorType();
        if (constructorType != null) {
            return constructorType.defaultPrototypeName();
        }
        String functionName = function.getName();
        if (JSFunction.NAME.equals(functionName)) {
            return JSFunction.NAME;
        }
        if ("GeneratorFunction".equals(functionName)) {
            return "GeneratorFunction";
        }
        if ("AsyncFunction".equals(functionName)) {
            return "AsyncFunction";
        }
        if ("AsyncGeneratorFunction".equals(functionName)) {
            return "AsyncGeneratorFunction";
        }
        if (JSIterator.NAME.equals(functionName)) {
            return JSIterator.NAME;
        }
        return JSObject.NAME;
    }

    /**
     * The intrinsic global constructor or namespace object with this name ({@code %Array%}, {@code %JSON%}), whatever
     * the global binding holds now. Until the realm has finished initializing, the global object itself is read.
     *
     * @param name
     *            the global name
     * @return the intrinsic, or null when the realm has none by that name
     */
    public JSObject getIntrinsicGlobal(String name) {
        if (intrinsicGlobals.isEmpty()) {
            return context.getGlobalObject().get(name) instanceof JSObject value ? value : null;
        }
        return intrinsicGlobals.get(name);
    }

    JSObject getIntrinsicPrototype(JSContext realmContext, String intrinsicDefaultPrototypeName) {
        if (JSObject.NAME.equals(intrinsicDefaultPrototypeName)) {
            return realmContext.getObjectPrototype();
        }
        if ("GeneratorFunction".equals(intrinsicDefaultPrototypeName)) {
            JSObject generatorFunctionPrototype = realmContext.getGeneratorFunctionPrototype();
            if (generatorFunctionPrototype != null) {
                return generatorFunctionPrototype;
            }
            return realmContext.getObjectPrototype();
        }
        if ("AsyncGeneratorFunction".equals(intrinsicDefaultPrototypeName)) {
            JSObject asyncGeneratorFunctionPrototype = realmContext.getAsyncGeneratorFunctionPrototype();
            if (asyncGeneratorFunctionPrototype != null) {
                return asyncGeneratorFunctionPrototype;
            }
            return realmContext.getObjectPrototype();
        }
        if ("AsyncFunction".equals(intrinsicDefaultPrototypeName)) {
            JSObject asyncPrototype = prototypeOrDefault(realmContext.getAsyncFunctionConstructor(), null);
            if (asyncPrototype != null) {
                return asyncPrototype;
            }
            intrinsicDefaultPrototypeName = JSFunction.NAME;
        }

        JSObject prototype = realmContext.getIntrinsicPrototypeByName(intrinsicDefaultPrototypeName);
        return prototype != null ? prototype : realmContext.getObjectPrototype();
    }

    /**
     * The {@code prototype} of the intrinsic constructor with this name ({@code %Array.prototype%}), whatever the
     * global binding holds now. Until the realm has finished initializing, the global object itself is read.
     *
     * @param constructorName
     *            the constructor's global name
     * @return the prototype, or null when the realm has no such constructor
     */
    public JSObject getIntrinsicPrototypeByName(String constructorName) {
        JSObject prototype = intrinsicPrototypes.get(constructorName);
        if (prototype != null || !intrinsicPrototypes.isEmpty()) {
            return prototype;
        }
        return prototypeOrDefault(context.getGlobalObject().get(constructorName), null);
    }

    /** {@code %Promise.prototype.then%}, or null outside of the lifetime of the realm. */
    public JSValue getIntrinsicThen() {
        return promiseThen == null ? null : promiseThen.getExpected();
    }

    /**
     * What tells whether iterating such a collection of this realm runs only the engine's own code.
     *
     * @return the guard, or null before the realm has finished initializing
     */
    public IterationGuard getIterationGuard(CollectionType type) {
        return switch (type) {
            case ARRAY -> arrayIterationGuard;
            case MAP -> mapIterationGuard;
            case SET -> setIterationGuard;
            case STRING -> stringIterationGuard;
            case TYPED_ARRAY -> typedArrayIterationGuard;
        };
    }

    /** The intrinsic {@code next} for iterators of the given kind, or null when there is none. */
    private JSValue getIteratorNextIntrinsic(String toStringTag) {
        int index = iteratorNextIntrinsicTags.indexOf(toStringTag);
        return index < 0 ? null : iteratorNextIntrinsics.get(index);
    }

    public JSObject getIteratorPrototype(String tag) {
        return iteratorPrototypes.get(tag);
    }

    public Collection<JSObject> getIteratorPrototypes() {
        return iteratorPrototypes.values();
    }

    public JSObject getObjectPrototype() {
        return cachedObjectPrototype;
    }

    /**
     * The intrinsic prototype a property read on a primitive starts at, the prototype of the wrapper {@code ToObject}
     * would make.
     *
     * @param value
     *            the primitive
     * @return the prototype, or null for an object, null or undefined, or before the realm is initialized
     */
    public JSObject getPrimitivePrototype(JSValue value) {
        if (value instanceof JSString) {
            return stringPrototype;
        }
        if (value instanceof JSNumber) {
            return numberPrototype;
        }
        if (value instanceof JSBoolean) {
            return booleanPrototype;
        }
        if (value instanceof JSSymbol) {
            return symbolPrototype;
        }
        if (value instanceof JSBigInt) {
            return bigIntPrototype;
        }
        return null;
    }

    public JSObject getPrototypeFromConstructor(JSObject constructor, String intrinsicDefaultPrototypeName) {
        JSValue prototype = constructor.get(JSPropertyKey.PROTOTYPE);
        if (context.hasPendingException()) {
            return null;
        }
        if (prototype instanceof JSObject prototypeObject) {
            return prototypeObject;
        }

        JSContext functionRealm = getFunctionRealm(constructor);
        if (context.hasPendingException()) {
            return null;
        }
        return getIntrinsicPrototype(functionRealm, intrinsicDefaultPrototypeName);
    }

    public JSNativeFunction getThrowTypeErrorIntrinsic() {
        return throwTypeErrorIntrinsic;
    }

    /** Whether a promise finds {@code %Promise%} under the name {@code constructor}, without running script. */
    public boolean hasIntrinsicConstructor(JSPromise promise) {
        return promiseSpecies != null && promiseSpecies.inheritsConstructor(promise);
    }

    /** Whether the {@code length} of a typed array is the getter of the realm, which gives the number of elements. */
    public boolean hasIntrinsicLength(JSTypedArray array) {
        return typedArrayLength != null && typedArrayLength.isInheritedThrough(array);
    }

    /** Whether RegExpExec would call this realm's original exec. Finding out runs no getter and no proxy trap. */
    public boolean hasIntrinsicRegExpExec(JSRegExp regexp) {
        if (inheritsIntrinsicRegExpProtocol(regexp)) {
            return true;
        }
        JSValue exec = regExpExecCache.get(context, regexp);
        if (exec == null) {
            exec = regExpExecCache.recordGet(context, regexp);
        }
        return exec != null && exec == regExpPrototypeExec;
    }

    /**
     * Whether everything that the methods of a string ask a regular expression for is as the realm has created it.
     *
     * @param regexp
     *            the regular expression
     * @return false for an instance of a subclass, one of another realm and one that a script has added a property to
     */
    public boolean hasIntrinsicRegExpProtocol(JSRegExp regexp) {
        return inheritsIntrinsicRegExpProtocol(regexp) && regExpSpecies.isIntact();
    }

    /** Whether the species of an array is {@code %Array%}, and no script runs to find out. */
    public boolean hasIntrinsicSpecies(JSArray array) {
        return arraySpecies != null && arraySpecies.covers(array);
    }

    /** Whether the species of a promise is {@code %Promise%}, and no script runs to find out. */
    public boolean hasIntrinsicSpecies(JSPromise promise) {
        return promiseSpecies != null && promiseSpecies.covers(promise);
    }

    /** Whether a promise has the {@code then} of the realm, and no script runs to find out. */
    public boolean hasIntrinsicThen(JSPromise promise) {
        return promiseThen != null && promiseThen.isInheritedBy(promise);
    }

    /** Whether a regular expression finds {@code exec} and the flags of the realm on its prototype. */
    private boolean inheritsIntrinsicRegExpProtocol(JSRegExp regexp) {
        return regexp.hasOnlyLastIndex() && regexp.getPrototype() == cachedRegExpPrototype && regExpProtocol != null
                && regExpProtocol.isIntact();
    }

    public boolean isErrorToStringIntrinsic(JSValue function) {
        return function != null && function == errorPrototypeToString;
    }

    public boolean isFunctionCallIntrinsic(JSValue function) {
        return function != null && function == functionPrototypeCall;
    }

    public boolean isGeneratorNextIntrinsic(JSValue function) {
        return function != null && function == generatorNextIntrinsic;
    }

    /**
     * Whether a function is the intrinsic {@code next} for iterators of the given kind.
     */
    public boolean isIteratorNextIntrinsicFor(JSValue function, String toStringTag) {
        for (int index = 0; index < iteratorNextIntrinsics.size(); index++) {
            if (iteratorNextIntrinsics.get(index) == function) {
                return iteratorNextIntrinsicTags.get(index).equals(toStringTag);
            }
        }
        return false;
    }

    /**
     * Whether a function is {@code %Object.prototype.toString%}; true for any before the realm has finished
     * initializing, when there is nothing to compare against.
     */
    public boolean isObjectToStringIntrinsic(JSValue function) {
        return objectPrototypeToString == null || function == objectPrototypeToString;
    }

    public void registerGeneratorNextIntrinsic(JSValue nextFunction) {
        generatorNextIntrinsic = nextFunction;
    }

    public void registerIteratorNextIntrinsic(String toStringTag, JSValue nextFunction) {
        iteratorNextIntrinsics.add(nextFunction);
        iteratorNextIntrinsicTags.add(toStringTag);
    }

    public void registerIteratorPrototype(String tag, JSObject prototype) {
        iteratorPrototypes.put(tag, prototype);
    }

    /**
     * Drop every intrinsic this holds.
     * <p>
     * Called from {@link JSContext#close()}: each cached prototype is a live handle on the realm.
     */
    public void release() {
        arrayIterationGuard = null;
        mapIterationGuard = null;
        setIterationGuard = null;
        stringIterationGuard = null;
        typedArrayIterationGuard = null;
        arrayPrototypeValues = null;
        arraySpecies = null;
        bigIntPrototype = null;
        defaultLocaleCompareCollator = null;
        defaultLocaleCompareCollatorLocale = null;
        disposeCapabilityPrototype = null;
        intlFallbackSymbol = null;
        errorPrototypeToString = null;
        functionPrototypeCall = null;
        objectPrototypeToString = null;
        regExpPrototypeExec = null;
        regExpProtocol = null;
        regExpSpecies = null;
        booleanPrototype = null;
        numberPrototype = null;
        stringPrototype = null;
        symbolPrototype = null;
        generatorNextIntrinsic = null;
        iteratorNextIntrinsics.clear();
        iteratorNextIntrinsicTags.clear();
        iteratorPrototypes.clear();
        intrinsicGlobals.clear();
        intrinsicPrototypes.clear();
        asyncFunctionConstructor = null;
        asyncGeneratorFunctionPrototype = null;
        asyncGeneratorPrototype = null;
        cachedArrayPrototype = null;
        cachedDatePrototype = null;
        cachedErrorConstructor = null;
        cachedFunctionPrototype = null;
        cachedObjectPrototype = null;
        cachedPromiseConstructor = null;
        cachedPromisePrototype = null;
        promiseSpecies = null;
        promiseThen = null;
        cachedRegExpConstructor = null;
        cachedRegExpPrototype = null;
        generatorFunctionPrototype = null;
        throwTypeErrorIntrinsic = null;
    }

    /**
     * Set the AsyncFunction constructor (internal use only). Called during global object initialization.
     */
    public void setAsyncFunctionConstructor(JSObject asyncFunctionConstructor) {
        this.asyncFunctionConstructor = asyncFunctionConstructor;
    }

    public void setAsyncGeneratorFunctionPrototype(JSObject asyncGeneratorFunctionPrototype) {
        this.asyncGeneratorFunctionPrototype = asyncGeneratorFunctionPrototype;
    }

    public void setAsyncGeneratorPrototype(JSObject asyncGeneratorPrototype) {
        this.asyncGeneratorPrototype = asyncGeneratorPrototype;
    }

    public void setDefaultLocaleCompareCollator(Locale locale, JSValue collator) {
        defaultLocaleCompareCollatorLocale = locale;
        defaultLocaleCompareCollator = collator;
    }

    /**
     * Set the GeneratorFunction prototype (internal use only). Called during global object initialization.
     */
    public void setGeneratorFunctionPrototype(JSObject generatorFunctionPrototype) {
        this.generatorFunctionPrototype = generatorFunctionPrototype;
    }

    /**
     * Set the %ThrowTypeError% intrinsic function. Called during global object initialization.
     */
    public void setThrowTypeErrorIntrinsic(JSNativeFunction throwTypeError) {
        this.throwTypeErrorIntrinsic = throwTypeError;
    }

    public boolean transferPrototype(JSObject receiver, JSObject constructor) {
        JSValue prototype = constructor.get(JSPropertyKey.PROTOTYPE);
        if (prototype instanceof JSObject) {
            receiver.setPrototype((JSObject) prototype);
            return true;
        }
        return false;
    }

    /**
     * Give {@code receiver} the prototype of this realm's intrinsic constructor with the given name.
     *
     * @return false when the realm has no such constructor, leaving the prototype unchanged
     */
    public boolean transferPrototype(JSObject receiver, String constructorName) {
        JSObject prototype = getIntrinsicPrototypeByName(constructorName);
        if (prototype == null) {
            return false;
        }
        receiver.setPrototype(prototype);
        return true;
    }

    private static JSObject prototypeOrDefault(JSValue constructor, JSObject fallback) {
        if (constructor instanceof JSObject object
                && object.get(JSPropertyKey.PROTOTYPE) instanceof JSObject prototype) {
            return prototype;
        }
        return fallback;
    }
}
