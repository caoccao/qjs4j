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

import com.caoccao.qjs4j.core.boxed.JSBigIntObject;
import com.caoccao.qjs4j.core.boxed.JSBooleanObject;
import com.caoccao.qjs4j.core.boxed.JSNumberObject;
import com.caoccao.qjs4j.core.boxed.JSStringObject;
import com.caoccao.qjs4j.core.boxed.JSSymbolObject;
import com.caoccao.qjs4j.core.date.JSDate;
import com.caoccao.qjs4j.core.disposable.JSDisposeCapability;
import com.caoccao.qjs4j.core.error.JSError;
import com.caoccao.qjs4j.core.function.JSBoundFunction;
import com.caoccao.qjs4j.core.function.JSConstructorType;
import com.caoccao.qjs4j.core.function.JSFunction;
import com.caoccao.qjs4j.core.function.JSNativeFunction;
import com.caoccao.qjs4j.core.iterator.JSIterator;
import com.caoccao.qjs4j.core.promise.JSPromise;
import com.caoccao.qjs4j.core.property.PropertyKey;
import com.caoccao.qjs4j.core.proxy.JSProxy;
import com.caoccao.qjs4j.core.regexp.JSRegExp;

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
final class RealmIntrinsics {
    /**
     * The namespace objects whose members {@link #cacheFromGlobalObject} also records.
     */
    private static final List<String> INTRINSIC_NAMESPACES = List.of("Intl", "JSON", "Temporal");
    /**
     * {@code %Array.prototype.values%}, which every unmapped and mapped arguments object gets as its
     * {@code @@iterator}, whatever {@code Array.prototype[Symbol.iterator]} holds by then.
     */
    private JSObject arrayPrototypeValues;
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
    private JSObject cachedDatePrototype;
    private JSObject cachedErrorConstructor;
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
    // Generator prototype chain (not exposed in global scope)
    private JSObject generatorFunctionPrototype;
    /** {@code %GeneratorPrototype%.next}, or null before the realm is initialized. */
    private JSValue generatorNextIntrinsic;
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
    private JSObject numberPrototype;
    /** {@code %Object.prototype.toString%}, or null before the realm has finished initializing. */
    private JSValue objectPrototypeToString;
    private JSObject stringPrototype;
    private JSObject symbolPrototype;

    // The %ThrowTypeError% intrinsic (shared across Function.prototype and strict arguments)
    private JSNativeFunction throwTypeErrorIntrinsic;

    RealmIntrinsics(JSContext context) {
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
    void cacheFromGlobalObject(JSObject globalObject) {
        cachedObjectPrototype = prototypeOrDefault(globalObject.get(JSObject.NAME), cachedObjectPrototype);
        cachedDatePrototype = prototypeOrDefault(globalObject.get(JSDate.NAME), cachedDatePrototype);
        // Installed by the engine itself before this runs.
        cachedPromiseConstructor = (JSObject) globalObject.get(JSPromise.NAME);
        cachedPromisePrototype = prototypeOrDefault(cachedPromiseConstructor, cachedPromisePrototype);
        // Installed by the engine itself before this runs.
        cachedErrorConstructor = (JSObject) globalObject.get(JSError.NAME);
        JSValue regExpCtor = globalObject.get(JSRegExp.NAME);
        if (regExpCtor instanceof JSObject regExpCtorObject) {
            cachedRegExpConstructor = regExpCtorObject;
            cachedRegExpPrototype = prototypeOrDefault(regExpCtorObject, cachedRegExpPrototype);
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
        arrayPrototypeValues = (JSObject) intrinsicPrototypes.get(JSArray.NAME).get(PropertyKey.SYMBOL_ITERATOR);
        errorPrototypeToString = intrinsicPrototypes.get(JSError.NAME).get(PropertyKey.TO_STRING);
        objectPrototypeToString = intrinsicPrototypes.get(JSObject.NAME).get(PropertyKey.TO_STRING);
    }

    private void cacheIntrinsics(JSObject holder, String prefix) {
        for (PropertyKey key : holder.getOwnPropertyKeys()) {
            if (key.isString() && holder.get(key) instanceof JSObject intrinsic) {
                String name = prefix + key.asString();
                intrinsicGlobals.put(name, intrinsic);
                if (intrinsic instanceof JSFunction
                        && intrinsic.get(PropertyKey.PROTOTYPE) instanceof JSObject prototype) {
                    intrinsicPrototypes.put(name, prototype);
                }
            }
        }
    }

    /**
     * {@code %Array.prototype.values%}, or null before the realm has finished initializing.
     */
    JSObject getArrayPrototypeValues() {
        return arrayPrototypeValues;
    }

    /**
     * Get the AsyncFunction constructor (internal use only). Used for setting up prototype chains for async functions.
     */
    JSObject getAsyncFunctionConstructor() {
        return asyncFunctionConstructor;
    }

    JSObject getAsyncGeneratorFunctionPrototype() {
        return asyncGeneratorFunctionPrototype;
    }

    JSObject getAsyncGeneratorPrototype() {
        return asyncGeneratorPrototype;
    }

    JSObject getCachedDatePrototype() {
        return cachedDatePrototype;
    }

    /**
     * The realm's {@code %Error%}, whose {@code stackTraceLimit} bounds every stack trace the realm captures.
     *
     * @return the constructor, or null before the global object is populated
     */
    JSObject getCachedErrorConstructor() {
        return cachedErrorConstructor;
    }

    JSObject getCachedPromiseConstructor() {
        return cachedPromiseConstructor;
    }

    JSObject getCachedPromisePrototype() {
        return cachedPromisePrototype;
    }

    JSObject getCachedRegExpConstructor() {
        return cachedRegExpConstructor;
    }

    JSObject getCachedRegExpPrototype() {
        return cachedRegExpPrototype;
    }

    /**
     * Get the %ThrowTypeError% intrinsic function. This is the single shared function used for Function.prototype
     * caller/arguments and strict mode arguments.callee per ES spec.
     */
    JSValue getDefaultLocaleCompareCollator(Locale locale) {
        return locale.equals(defaultLocaleCompareCollatorLocale) ? defaultLocaleCompareCollator : null;
    }

    /**
     * The prototype of the realm's dispose capabilities, created on first use: no script can reach it.
     */
    JSObject getDisposeCapabilityPrototype() {
        if (disposeCapabilityPrototype == null) {
            disposeCapabilityPrototype = JSDisposeCapability.createPrototype(context);
        }
        return disposeCapabilityPrototype;
    }

    JSContext getFunctionRealm(JSObject constructor) {
        return getFunctionRealmInternal(constructor, 0);
    }

    JSContext getFunctionRealmInternal(JSValue value, int depth) {
        if (depth > 1000) {
            context.throwTypeError("too much recursion");
            return context;
        }
        if (value instanceof JSBoundFunction boundFunction) {
            return getFunctionRealmInternal(boundFunction.getTarget(), depth + 1);
        }
        if (value instanceof JSProxy proxy) {
            if (proxy.isRevoked()) {
                context.throwTypeError("Cannot perform 'get' on a proxy that has been revoked");
                return context;
            }
            return getFunctionRealmInternal(proxy.getTarget(), depth + 1);
        }
        if (value instanceof JSFunction function) {
            JSContext functionContext = function.getHomeContext();
            if (functionContext != null) {
                return functionContext;
            }
        }
        return context;
    }

    /**
     * Get the GeneratorFunction prototype (internal use only). Used for setting up prototype chains for generator
     * functions.
     */
    JSObject getGeneratorFunctionPrototype() {
        return generatorFunctionPrototype;
    }

    String getIntrinsicDefaultPrototypeName(JSFunction function) {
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
    JSObject getIntrinsicGlobal(String name) {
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
    JSObject getIntrinsicPrototypeByName(String constructorName) {
        JSObject prototype = intrinsicPrototypes.get(constructorName);
        if (prototype != null || !intrinsicPrototypes.isEmpty()) {
            return prototype;
        }
        return prototypeOrDefault(context.getGlobalObject().get(constructorName), null);
    }

    JSObject getIteratorPrototype(String tag) {
        return iteratorPrototypes.get(tag);
    }

    Collection<JSObject> getIteratorPrototypes() {
        return iteratorPrototypes.values();
    }

    JSObject getObjectPrototype() {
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
    JSObject getPrimitivePrototype(JSValue value) {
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

    JSObject getPrototypeFromConstructor(JSObject constructor, String intrinsicDefaultPrototypeName) {
        JSValue prototype = constructor.get(PropertyKey.PROTOTYPE);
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

    JSNativeFunction getThrowTypeErrorIntrinsic() {
        return throwTypeErrorIntrinsic;
    }

    boolean isErrorToStringIntrinsic(JSValue function) {
        return function != null && function == errorPrototypeToString;
    }

    boolean isGeneratorNextIntrinsic(JSValue function) {
        return function != null && function == generatorNextIntrinsic;
    }

    /**
     * Whether a function is the intrinsic {@code next} for iterators of the given kind.
     */
    boolean isIteratorNextIntrinsicFor(JSValue function, String toStringTag) {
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
    boolean isObjectToStringIntrinsic(JSValue function) {
        return objectPrototypeToString == null || function == objectPrototypeToString;
    }

    void registerGeneratorNextIntrinsic(JSValue nextFunction) {
        generatorNextIntrinsic = nextFunction;
    }

    void registerIteratorNextIntrinsic(String toStringTag, JSValue nextFunction) {
        iteratorNextIntrinsics.add(nextFunction);
        iteratorNextIntrinsicTags.add(toStringTag);
    }

    void registerIteratorPrototype(String tag, JSObject prototype) {
        iteratorPrototypes.put(tag, prototype);
    }

    /**
     * Drop every intrinsic this holds.
     * <p>
     * Called from {@link JSContext#close()}: each cached prototype is a live handle on the realm.
     */
    void release() {
        arrayPrototypeValues = null;
        bigIntPrototype = null;
        defaultLocaleCompareCollator = null;
        defaultLocaleCompareCollatorLocale = null;
        disposeCapabilityPrototype = null;
        errorPrototypeToString = null;
        objectPrototypeToString = null;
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
        cachedDatePrototype = null;
        cachedErrorConstructor = null;
        cachedObjectPrototype = null;
        cachedPromiseConstructor = null;
        cachedPromisePrototype = null;
        cachedRegExpConstructor = null;
        cachedRegExpPrototype = null;
        generatorFunctionPrototype = null;
        throwTypeErrorIntrinsic = null;
    }

    /**
     * Set the AsyncFunction constructor (internal use only). Called during global object initialization.
     */
    void setAsyncFunctionConstructor(JSObject asyncFunctionConstructor) {
        this.asyncFunctionConstructor = asyncFunctionConstructor;
    }

    void setAsyncGeneratorFunctionPrototype(JSObject asyncGeneratorFunctionPrototype) {
        this.asyncGeneratorFunctionPrototype = asyncGeneratorFunctionPrototype;
    }

    void setAsyncGeneratorPrototype(JSObject asyncGeneratorPrototype) {
        this.asyncGeneratorPrototype = asyncGeneratorPrototype;
    }

    void setDefaultLocaleCompareCollator(Locale locale, JSValue collator) {
        defaultLocaleCompareCollatorLocale = locale;
        defaultLocaleCompareCollator = collator;
    }

    /**
     * Set the GeneratorFunction prototype (internal use only). Called during global object initialization.
     */
    void setGeneratorFunctionPrototype(JSObject generatorFunctionPrototype) {
        this.generatorFunctionPrototype = generatorFunctionPrototype;
    }

    /**
     * Set the %ThrowTypeError% intrinsic function. Called during global object initialization.
     */
    void setThrowTypeErrorIntrinsic(JSNativeFunction throwTypeError) {
        this.throwTypeErrorIntrinsic = throwTypeError;
    }

    boolean transferPrototype(JSObject receiver, JSObject constructor) {
        JSValue prototype = constructor.get(PropertyKey.PROTOTYPE);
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
    boolean transferPrototype(JSObject receiver, String constructorName) {
        JSObject prototype = getIntrinsicPrototypeByName(constructorName);
        if (prototype == null) {
            return false;
        }
        receiver.setPrototype(prototype);
        return true;
    }

    /**
     * Transfer prototype using Get(constructor, "prototype") with full JS semantics. This is used by constructor paths
     * that must observe accessors and propagate abrupt completions.
     */
    boolean transferPrototypeFromConstructor(JSObject receiver, JSObject constructor) {
        JSObject prototype = getPrototypeFromConstructor(constructor, JSObject.NAME);
        if (prototype == null) {
            return false;
        }
        receiver.setPrototype(prototype);
        return true;
    }

    private static JSObject prototypeOrDefault(JSValue constructor, JSObject fallback) {
        if (constructor instanceof JSObject object && object.get(PropertyKey.PROTOTYPE) instanceof JSObject prototype) {
            return prototype;
        }
        return fallback;
    }
}
