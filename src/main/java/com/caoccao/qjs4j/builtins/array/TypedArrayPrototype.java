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

package com.caoccao.qjs4j.builtins.array;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.vm.loop.CallbackLoop;
import com.caoccao.qjs4j.core.error.BuiltinErrors;
import com.caoccao.qjs4j.core.iterator.IteratorKind;
import com.caoccao.qjs4j.core.proxy.JSReflectObject;

import java.util.Set;

public final class TypedArrayPrototype {
    /** The methods whose error for a detached buffer does not mention views that are out of bounds. */
    private static final Set<String> DETACHED_ONLY = Set.of("%TypedArray%.prototype.keys",
            "%TypedArray%.prototype.reduce");
    /** The methods whose error for a wrong receiver names the method; the other methods share one text. */
    private static final Set<String> NAMED_FOR_RECEIVER = Set.of("%TypedArray%.prototype.at",
            "%TypedArray%.prototype.join", "%TypedArray%.prototype.slice", "%TypedArray%.prototype.sort",
            "%TypedArray%.prototype.subarray", "%TypedArray%.prototype.toLocaleString",
            "%TypedArray%.prototype.toReversed", "%TypedArray%.prototype.toSorted");

    private TypedArrayPrototype() {
    }

    public static JSValue at(JSContext context, JSValue thisArg, JSValue[] args) {
        ArrayLikeElements elements = ArrayLikeElements.typed(context, thisArg, "%TypedArray%.prototype.at");
        return elements == null ? context.getPendingException() : elements.at(args);
    }

    /**
     * TypedArrayCreateFromCtor (ES2024 23.2.4.2).
     *
     * @param length
     *            the elements that the array has to have room for, or 0
     * @param methodName
     *            the name of the calling method within %TypedArray%, for the error
     * @return the array; null with an exception pending
     */
    static JSTypedArray constructTypedArray(JSContext context, JSValue constructor, JSValue[] args, long length,
            String methodName) {
        JSValue result = JSReflectObject.constructSimple(context, constructor, args);
        if (context.hasPendingException()) {
            return null;
        }
        if (!(result instanceof JSTypedArray typedArray)) {
            return BuiltinErrors.rejectReceiver(context, "%TypedArray%." + methodName, result);
        }
        if (typedArray.getBuffer().isDetached()) {
            return context.rejectTypeError(BuiltinErrors.describeInvalidView("%TypedArray%." + methodName));
        }
        if (typedArray.getLength() < length) {
            return context.rejectTypeError("Derived TypedArray constructor created an array which was too small");
        }
        return typedArray;
    }

    static JSValue convertElement(JSContext context, boolean bigInt, JSValue value) {
        return bigInt ? JSTypeConversions.toBigInt(context, value) : JSTypeConversions.toNumber(context, value);
    }

    public static JSValue copyWithin(JSContext context, JSValue thisArg, JSValue[] args) {
        return TypedArrayCopy.copyWithin(context, thisArg, args);
    }

    private static JSValue createIterator(JSContext context, JSValue thisArg, String method, IteratorKind kind) {
        JSTypedArray typedArray = validateTypedArray(context, thisArg, method);
        if (typedArray == null) {
            return context.getPendingException();
        }
        return JSIterator.indexedIterator(context, typedArray, kind);
    }

    static JSTypedArray createSameType(JSContext context, JSTypedArray typedArray, long length) {
        JSValue constructor = context.getIntrinsicGlobal(typedArray.getTypedArrayName());
        JSValue result = JSReflectObject.constructSimple(context, constructor, new JSValue[]{JSNumber.of(length)});
        if (context.hasPendingException()) {
            return null;
        }
        if (!(result instanceof JSTypedArray resultArray)) {
            return context.rejectTypeError("TypedArray constructor did not return a TypedArray");
        }
        return resultArray;
    }

    public static JSValue entries(JSContext context, JSValue thisArg, JSValue[] args) {
        return createIterator(context, thisArg, "%TypedArray%.prototype.entries", IteratorKind.ENTRIES);
    }

    public static JSValue every(JSContext context, JSValue thisArg, JSValue[] args) {
        return ArrayIteration.EVERY.onTypedArray(context, thisArg, args);
    }

    public static JSValue fill(JSContext context, JSValue thisArg, JSValue[] args) {
        return TypedArrayCopy.fill(context, thisArg, args);
    }

    public static JSValue filter(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTypedArray typedArray = toTypedArrayForCallback(context, thisArg, args, "%TypedArray%.prototype.filter");
        if (typedArray == null) {
            return context.getPendingException();
        }
        JSValue callbackFunction = args[0];
        JSValue callbackThisArg = JSValue.argumentOrUndefined(args, 1);
        long length = typedArray.getLength();

        // Collect kept elements
        JSArray kept = context.createJSArray();
        CallbackLoop.Traversal traversal = CallbackLoop.start(context, CallbackLoop.Form.SELECT, typedArray, length,
                false, callbackFunction, callbackThisArg);
        for (long k = 0; k < length; k++) {
            context.checkExecutionInterrupt();
            if (traversal != null) {
                for (long next; (next = traversal.run(k)) != k; k = next) {
                    ArraySpecies.define(context, kept, kept.getLength(), traversal.getResults(), traversal.getCount());
                }
                if (k == length) {
                    break;
                }
            }
            JSValue element = typedArray.getElementOrUndefined(k);
            JSValue selected = ArrayLikeElements.callElement(context, callbackFunction, callbackThisArg, element, k,
                    typedArray);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
            if (JSTypeConversions.toBoolean(selected) == JSBoolean.TRUE) {
                kept.push(element);
            }
        }

        // TypedArraySpeciesCreate (includes validation)
        JSTypedArray resultArray = speciesOfLength(context, typedArray, kept.getLength(), "filter");
        if (resultArray == null) {
            return context.getPendingException();
        }
        for (long i = 0; i < kept.getLength(); i++) {
            context.checkExecutionInterrupt();
            resultArray.set(JSPropertyKey.fromIndex(i), kept.getDenseElement((int) i));
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
        }
        return resultArray;
    }

    public static JSValue find(JSContext context, JSValue thisArg, JSValue[] args) {
        return ArrayIteration.FIND.onTypedArray(context, thisArg, args);
    }

    public static JSValue findIndex(JSContext context, JSValue thisArg, JSValue[] args) {
        return ArrayIteration.FIND_INDEX.onTypedArray(context, thisArg, args);
    }

    public static JSValue findLast(JSContext context, JSValue thisArg, JSValue[] args) {
        return ArrayIteration.FIND_LAST.onTypedArray(context, thisArg, args);
    }

    public static JSValue findLastIndex(JSContext context, JSValue thisArg, JSValue[] args) {
        return ArrayIteration.FIND_LAST_INDEX.onTypedArray(context, thisArg, args);
    }

    public static JSValue forEach(JSContext context, JSValue thisArg, JSValue[] args) {
        ArrayLikeElements elements = ArrayLikeElements.typedCallback(context, thisArg, args,
                "%TypedArray%.prototype.forEach");
        return elements == null ? context.getPendingException() : elements.forEach(args);
    }

    public static JSValue getBuffer(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTypedArray typedArray = toTypedArray(context, thisArg, "get %TypedArray%.prototype.buffer");
        if (typedArray == null) {
            return context.getPendingException();
        }
        IJSArrayBuffer buffer = typedArray.getBuffer();
        if (buffer instanceof JSValue value) {
            return value;
        }
        return context.throwTypeError("TypedArray buffer is not a JSValue");
    }

    public static JSValue getByteLength(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTypedArray typedArray = toTypedArray(context, thisArg, "get TypedArray.prototype.byteLength");
        if (typedArray == null) {
            return context.getPendingException();
        }
        // Per ES spec: return 0 for detached buffers and out-of-bounds views
        if (typedArray.isOutOfBounds()) {
            return JSNumber.of(0);
        }
        return JSNumber.of(typedArray.getByteLength());
    }

    public static JSValue getByteOffset(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTypedArray typedArray = toTypedArray(context, thisArg, "get TypedArray.prototype.byteOffset");
        if (typedArray == null) {
            return context.getPendingException();
        }
        // Per ES spec: return 0 for detached buffers and out-of-bounds views
        if (typedArray.isOutOfBounds()) {
            return JSNumber.of(0);
        }
        return JSNumber.of(typedArray.getByteOffset());
    }

    public static JSValue getLength(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTypedArray typedArray = toTypedArray(context, thisArg, "get TypedArray.prototype.length");
        if (typedArray == null) {
            return context.getPendingException();
        }
        return JSNumber.of(typedArray.getLength());
    }

    public static JSValue getToStringTag(JSContext context, JSValue thisArg, JSValue[] args) {
        if (thisArg instanceof JSTypedArray typedArray) {
            // Per ES spec: return the TypedArrayName (e.g., "Float64Array"), not [object Float64Array]
            return new JSString(typedArray.getTypedArrayName());
        }
        return JSUndefined.INSTANCE;
    }

    public static JSValue includes(JSContext context, JSValue thisArg, JSValue[] args) {
        return search(context, thisArg, args, ElementSearch.INCLUDES);
    }

    public static JSValue indexOf(JSContext context, JSValue thisArg, JSValue[] args) {
        return search(context, thisArg, args, ElementSearch.INDEX_OF);
    }

    public static JSValue join(JSContext context, JSValue thisArg, JSValue[] args) {
        ArrayLikeElements elements = ArrayLikeElements.typed(context, thisArg, "%TypedArray%.prototype.join");
        return elements == null ? context.getPendingException() : ArrayJoin.join(context, elements, args, false);
    }

    public static JSValue keys(JSContext context, JSValue thisArg, JSValue[] args) {
        return createIterator(context, thisArg, "%TypedArray%.prototype.keys", IteratorKind.KEYS);
    }

    public static JSValue lastIndexOf(JSContext context, JSValue thisArg, JSValue[] args) {
        return search(context, thisArg, args, ElementSearch.LAST_INDEX_OF);
    }

    public static JSValue map(JSContext context, JSValue thisArg, JSValue[] args) {
        JSTypedArray typedArray = validateTypedArray(context, thisArg, "%TypedArray%.prototype.map");
        if (typedArray == null) {
            return context.getPendingException();
        }
        JSValue callbackFunction = JSValue.argumentOrUndefined(args, 0);
        if (!JSTypeChecking.isCallable(callbackFunction)) {
            // V8 names the value itself here, not its kind as in the other methods.
            return context.throwTypeError(JSCall.describeValue(callbackFunction) + " is not a function");
        }
        JSValue callbackThisArg = JSValue.argumentOrUndefined(args, 1);
        long length = typedArray.getLength();

        // TypedArraySpeciesCreate with same length
        JSTypedArray resultArray = speciesOfLength(context, typedArray, length, "map");
        if (resultArray == null) {
            return context.getPendingException();
        }

        CallbackLoop.Traversal traversal = CallbackLoop.start(context, CallbackLoop.Form.STORE, typedArray, length,
                false, callbackFunction, callbackThisArg);
        if (traversal != null) {
            traversal.setResult(resultArray);
        }
        for (long k = 0; k < length; k++) {
            context.checkExecutionInterrupt();
            k = ArrayLikeElements.traverse(traversal, k);
            if (k == length) {
                break;
            }
            JSValue element = typedArray.getElementOrUndefined(k);
            JSValue mappedValue = ArrayLikeElements.callElement(context, callbackFunction, callbackThisArg, element, k,
                    typedArray);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
            resultArray.set(JSPropertyKey.fromIndex(k), mappedValue);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
        }
        return resultArray;
    }

    public static JSValue reduce(JSContext context, JSValue thisArg, JSValue[] args) {
        return reduce(context, thisArg, args, "%TypedArray%.prototype.reduce", false);
    }

    private static JSValue reduce(JSContext context, JSValue thisArg, JSValue[] args, String methodName,
            boolean reverse) {
        ArrayLikeElements elements = ArrayLikeElements.typedCallback(context, thisArg, args, methodName);
        return elements == null ? context.getPendingException() : elements.reduce(args, reverse);
    }

    public static JSValue reduceRight(JSContext context, JSValue thisArg, JSValue[] args) {
        return reduce(context, thisArg, args, "%TypedArray%.prototype.reduceRight", true);
    }

    public static JSValue reverse(JSContext context, JSValue thisArg, JSValue[] args) {
        return TypedArrayCopy.reverse(context, thisArg, args);
    }

    private static JSValue search(JSContext context, JSValue thisArg, JSValue[] args, ElementSearch search) {
        ArrayLikeElements elements = ArrayLikeElements.typed(context, thisArg, search.typedArrayMethodName);
        return elements == null ? context.getPendingException() : elements.search(args, search);
    }

    public static JSValue set(JSContext context, JSValue thisArg, JSValue[] args) {
        return TypedArrayCopy.set(context, thisArg, args);
    }

    public static JSValue slice(JSContext context, JSValue thisArg, JSValue[] args) {
        return TypedArrayCopy.slice(context, thisArg, args);
    }

    public static JSValue some(JSContext context, JSValue thisArg, JSValue[] args) {
        return ArrayIteration.SOME.onTypedArray(context, thisArg, args);
    }

    public static JSValue sort(JSContext context, JSValue thisArg, JSValue[] args) {
        JSValue compareArg = JSValue.argumentOrUndefined(args, 0);
        if (!SortOperations.isComparator(context, compareArg)) {
            return context.getPendingException();
        }
        JSTypedArray typedArray = validateTypedArray(context, thisArg, "%TypedArray%.prototype.sort");
        if (typedArray == null) {
            return context.getPendingException();
        }
        long length = typedArray.getLength();
        if (length <= 1) {
            return typedArray;
        }

        return SortOperations.sortTypedArray(context, typedArray, typedArray, length, compareArg);
    }

    static JSValue speciesConstructor(JSContext context, JSTypedArray exemplar) {
        // TypedArraySpeciesCreate's default constructor is the intrinsic one for the exemplar's element type.
        return JSCall.speciesConstructor(context, exemplar, context.getIntrinsicGlobal(exemplar.getTypedArrayName()));
    }

    static JSTypedArray speciesOfLength(JSContext context, JSTypedArray array, long length, String methodName) {
        JSValue constructor = speciesConstructor(context, array);
        return constructor == null
                ? null
                : constructTypedArray(context, constructor, new JSValue[]{JSNumber.of(length)}, length,
                        "prototype." + methodName);
    }

    public static JSValue subarray(JSContext context, JSValue thisArg, JSValue[] args) {
        return TypedArrayCopy.subarray(context, thisArg, args);
    }

    public static JSValue toLocaleString(JSContext context, JSValue thisArg, JSValue[] args) {
        ArrayLikeElements elements = ArrayLikeElements.typed(context, thisArg, "%TypedArray%.prototype.toLocaleString");
        return elements == null ? context.getPendingException() : ArrayJoin.join(context, elements, args, true);
    }

    public static JSValue toReversed(JSContext context, JSValue thisArg, JSValue[] args) {
        return TypedArrayCopy.toReversed(context, thisArg, args);
    }

    public static JSValue toSorted(JSContext context, JSValue thisArg, JSValue[] args) {
        // Step 1: Validate compareFn first (before this-value validation per spec)
        JSValue compareArg = JSValue.argumentOrUndefined(args, 0);
        if (!SortOperations.isComparator(context, compareArg)) {
            return context.getPendingException();
        }

        JSTypedArray typedArray = validateTypedArray(context, thisArg, "%TypedArray%.prototype.toSorted");
        if (typedArray == null) {
            return context.getPendingException();
        }
        long length = typedArray.getLength();

        // Create new typed array of same type (not species - ignores species per spec)
        JSTypedArray resultArray = createSameType(context, typedArray, length);
        if (resultArray == null) {
            return context.getPendingException();
        }

        return SortOperations.sortTypedArray(context, typedArray, resultArray, length, compareArg);
    }

    public static JSValue toString(JSContext context, JSValue thisArg, JSValue[] args) {
        // TypedArray.prototype.toString delegates to Array.prototype.join
        // which uses the "join" method from the object
        if (thisArg.isNullOrUndefined()) {
            return context.throwTypeError("Cannot convert undefined or null to object");
        }
        if (thisArg instanceof JSObject jsObject) {
            JSValue joinFunction = jsObject.get(JSPropertyKey.fromString("join"));
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
            if (JSTypeChecking.isCallable(joinFunction)) {
                JSValue result = JSCall.call(context, joinFunction, thisArg);
                if (context.hasPendingException()) {
                    return context.getPendingException();
                }
                return result;
            }
        }
        return JSTypeConversions.toString(context, thisArg);
    }

    static JSTypedArray toTypedArray(JSContext context, JSValue thisArg, String methodName) {
        if (!(thisArg instanceof JSTypedArray typedArray)) {
            return methodName.startsWith("get ") || NAMED_FOR_RECEIVER.contains(methodName)
                    ? BuiltinErrors.rejectReceiver(context, methodName, thisArg)
                    : context.rejectTypeError("this is not a typed array.");
        }
        return typedArray;
    }

    /**
     * Validate the receiver and buffer before checking the callback, as required by the typed-array methods. Callers
     * capture the iteration length after this validation and retain it across callback side effects.
     */
    static JSTypedArray toTypedArrayForCallback(JSContext context, JSValue thisArg, JSValue[] args, String methodName) {
        JSTypedArray typedArray = validateTypedArray(context, thisArg, methodName);
        if (typedArray == null) {
            return null;
        }
        JSValue callback = JSValue.argumentOrUndefined(args, 0);
        if (!JSTypeChecking.isCallable(callback)) {
            JSCall.throwNotFunction(context, callback);
            return null;
        }
        return typedArray;
    }

    static JSTypedArray validateTypedArray(JSContext context, JSValue thisArg, String methodName) {
        JSTypedArray typedArray = toTypedArray(context, thisArg, methodName);
        if (typedArray == null) {
            return null;
        }
        if (typedArray.isOutOfBounds()) {
            return context.rejectTypeError(DETACHED_ONLY.contains(methodName)
                    ? BuiltinErrors.describeDetached(methodName)
                    : BuiltinErrors.describeInvalidView(methodName));
        }
        return typedArray;
    }

    public static JSValue values(JSContext context, JSValue thisArg, JSValue[] args) {
        return createIterator(context, thisArg, "%TypedArray%.prototype.values", IteratorKind.VALUES);
    }

    public static JSValue withMethod(JSContext context, JSValue thisArg, JSValue[] args) {
        return TypedArrayCopy.withMethod(context, thisArg, args);
    }
}
