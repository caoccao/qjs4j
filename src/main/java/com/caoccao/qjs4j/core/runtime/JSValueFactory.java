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

package com.caoccao.qjs4j.core.runtime;

import com.caoccao.qjs4j.core.JSArray;
import com.caoccao.qjs4j.core.JSArrayBuffer;
import com.caoccao.qjs4j.core.JSCall;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSDate;
import com.caoccao.qjs4j.core.JSError;
import com.caoccao.qjs4j.core.JSNull;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPromise;
import com.caoccao.qjs4j.core.JSRegExp;
import com.caoccao.qjs4j.core.JSSharedArrayBuffer;
import com.caoccao.qjs4j.core.JSTypeChecking;
import com.caoccao.qjs4j.core.JSTypedArray;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.proxy.JSReflectObject;
import com.caoccao.qjs4j.core.regexp.RegExpCompilationCache;

/**
 * Allocates the realm's built-in objects with their prototypes already attached.
 * <p>
 * The public factories on {@link JSContext} use the shared initializers here for prototype installation and stack-trace
 * capture. Allocations that depend on cached intrinsics or run JavaScript use the realm directly.
 * <p>
 * The realm state it needs is read back through {@code context}: the cached {@code Object}, {@code Date},
 * {@code Promise} and {@code RegExp} prototypes for the hot paths, and {@code transferPrototype} for everything else.
 */
public final class JSValueFactory {
    private final JSContext context;

    public JSValueFactory(JSContext context) {
        this.context = context;
    }

    private JSValue createDefaultSpeciesArray(long length) {
        if (length > 0xFFFFFFFFL) {
            return context.throwRangeError("Invalid array length");
        }
        return createJSArray(length);
    }

    public JSArray createJSArray() {
        return createJSArray(0);
    }

    public JSArray createJSArray(long length) {
        // A JavaScript array length is a uint32, so narrowing it to int for the capacity hint can
        // produce a negative value (4294967295L narrows to -1) and a NegativeArraySizeException.
        // Clamp instead: the hint is only a dense-storage sizing suggestion. The length itself is
        // validated by the JSArray constructor, which rejects anything outside [0, 2^32 - 1].
        return context.createJSArray(length, (int) Math.min(Math.max(length, 0), JSArray.MAX_DENSE_SIZE));
    }

    /**
     * Create what {@link #findArraySpecies} has found a constructor for.
     *
     * @return the new object, or null if there is an exception
     */
    public JSValue createJSArraySpecies(JSValue constructor, long length) {
        // Step 7: If C is undefined, return ArrayCreate(length)
        if (constructor instanceof JSUndefined) {
            return createDefaultSpeciesArray(length);
        }

        // Step 8: If IsConstructor(C) is false, throw a TypeError exception
        if (!JSTypeChecking.isConstructor(constructor)) {
            return JSCall.rejectSpecies(context);
        }

        // Step 9: Return ? Construct(C, « length »)
        JSValue result = JSReflectObject.constructSimple(context, constructor, new JSValue[]{JSNumber.of(length)});
        if (context.hasPendingException()) {
            return null;
        }
        return result;
    }

    public JSDate createJSDate(double timeValue) {
        JSDate jsDate = new JSDate(context, timeValue);
        return initializePrototype(jsDate, context.getCachedDatePrototype(), JSDate.NAME);
    }

    public JSObject createJSObject() {
        JSObject jsObject = new JSObject(context);
        return initializePrototype(jsObject, context.getObjectPrototype(), JSObject.NAME);
    }

    public JSPromise createJSPromise() {
        JSPromise jsPromise = new JSPromise(context);
        return initializePrototype(jsPromise, context.getCachedPromisePrototype(), JSPromise.NAME);
    }

    /** Create another regular expression with the pattern and the flags of one. */
    public JSRegExp createJSRegExp(JSRegExp template) {
        RegExpCompilationCache.Entry compiled = template.getCompiled();
        JSObject prototype = context.getCachedRegExpPrototype();
        return prototype == null
                || compiled.backtrackLimit() != context.getRuntime().getOptions().getRegExpBacktrackLimit()
                        ? createJSRegExp(compiled.pattern(), compiled.flags())
                        : template.copy(context, prototype);
    }

    public JSRegExp createJSRegExp(String pattern, String flags) {
        JSRegExp jsRegExp = new JSRegExp(context, pattern, flags);
        return initializePrototype(jsRegExp, context.getCachedRegExpPrototype(), JSRegExp.NAME);
    }

    /**
     * The first half of ArraySpeciesCreate.
     *
     * @return the constructor, undefined for an ordinary array, or null if there is an exception
     */
    public JSValue findArraySpecies(JSObject originalArray) {
        // Step 3: If IsArray(originalArray) is false, return ArrayCreate(length)
        int arrayStatus = JSTypeChecking.isArray(context, originalArray);
        if (arrayStatus < 0) {
            return null;
        }
        if (arrayStatus == 0) {
            return JSUndefined.INSTANCE;
        }

        if (originalArray instanceof JSArray array && context.hasIntrinsicSpecies(array)) {
            return JSUndefined.INSTANCE;
        }

        // Step 4: Let C be ? Get(originalArray, "constructor")
        JSValue constructor = originalArray.get(JSPropertyKey.CONSTRUCTOR);
        if (context.hasPendingException()) {
            return null;
        }

        // Step 5: If IsConstructor(C) is true, cross-realm check.
        // ES2024 10.4.2.3 ArraySpeciesCreate step 6.a-c:
        // if constructor realm differs and C is that realm's intrinsic %Array%,
        // treat C as undefined.
        if (JSTypeChecking.isConstructor(constructor) && constructor instanceof JSObject constructorObject) {
            JSContext constructorRealm = context.getFunctionRealm(constructorObject);
            if (context.hasPendingException()) {
                return null;
            }
            if (constructorRealm != context) {
                JSValue realmArrayConstructor = constructorRealm.getIntrinsicGlobal(JSArray.NAME);
                if (constructor == realmArrayConstructor) {
                    constructor = JSUndefined.INSTANCE;
                }
            }
        }

        // Step 6: If Type(C) is Object, get Symbol.species
        if (constructor instanceof JSObject constructorObject) {
            constructor = constructorObject.get(JSPropertyKey.SYMBOL_SPECIES);
            if (context.hasPendingException()) {
                return null;
            }
            if (constructor instanceof JSNull) {
                constructor = JSUndefined.INSTANCE;
            }
        }
        // The intrinsic constructor does what ArrayCreate does.
        return constructor == context.getIntrinsicGlobal(JSArray.NAME) ? JSUndefined.INSTANCE : constructor;
    }

    public JSArray initializeArray(JSArray array) {
        return initializePrototype(array, context.getCachedArrayPrototype(), JSArray.NAME);
    }

    public <T extends JSError> T initializeError(T error) {
        context.transferPrototype(error, error.getErrorName());
        context.captureStackTraceOfNewError(error, null);
        return error;
    }

    private <T extends JSObject> T initializePrototype(T value, JSObject cached, String constructorName) {
        if (cached != null) {
            value.setPrototype(cached);
            return value;
        }
        return initializePrototype(value, constructorName);
    }

    public <T extends JSObject> T initializePrototype(T value, String constructorName) {
        context.transferPrototype(value, constructorName);
        return value;
    }

    public <T extends JSTypedArray> T initializeTypedArray(T typedArray) {
        context.transferPrototype(typedArray, typedArray.getTypedArrayName());
        var buffer = typedArray.getBuffer();
        if (buffer instanceof JSObject jsObject && jsObject.getPrototype() == null) {
            context.transferPrototype(jsObject, buffer.isShared() ? JSSharedArrayBuffer.NAME : JSArrayBuffer.NAME);
        }
        return typedArray;
    }
}
