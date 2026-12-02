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

package com.caoccao.qjs4j.builtins.iterator;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.buffer.JSTypedArray;
import com.caoccao.qjs4j.builtins.collection.MapPrototype;
import com.caoccao.qjs4j.builtins.collection.SetPrototype;
import com.caoccao.qjs4j.core.iterator.JSIterator;
import com.caoccao.qjs4j.exceptions.JSVirtualMachineException;

/**
 * Implementation of iterator-related prototype methods. Based on ES2020 iteration protocols.
 */
public final class IteratorPrototype {

    private IteratorPrototype() {
    }

    /**
     * Array.prototype.entries() Returns an iterator of [index, value] pairs.
     */
    public static JSValue arrayEntries(JSContext context, JSValue thisArg, JSValue[] args) {
        return arrayIterator(context, thisArg, ArrayIteration.ENTRIES);
    }

    private static JSValue arrayIterator(JSContext context, JSValue thisArg, ArrayIteration kind) {
        JSObject arrayLike = JSTypeConversions.toObject(context, thisArg);
        if (arrayLike == null) {
            return context.throwTypeError("Cannot convert undefined or null to object");
        }
        long[] index = {0};
        return new JSIterator(context, () -> {
            if (arrayLike instanceof JSTypedArray typed && typed.isOutOfBounds()) {
                context.throwTypeError(
                        "Cannot perform Array Iterator.prototype.next on a typed array backed by a detached or out-of-bounds buffer");
                return JSIterator.IteratorResult.done(context);
            }
            if (index[0] >= getArrayLikeLength(context, arrayLike)) {
                return JSIterator.IteratorResult.done(context);
            }
            if (kind == ArrayIteration.KEYS) {
                return JSIterator.IteratorResult.of(context, JSNumber.of(index[0]++));
            }
            if (kind == ArrayIteration.VALUES) {
                return JSIterator.IteratorResult.of(context, getArrayLikeValue(context, arrayLike, index[0]++));
            }
            JSArray pair = context.createJSArray();
            pair.push(JSNumber.of(index[0]));
            pair.push(getArrayLikeValue(context, arrayLike, index[0]));
            index[0]++;
            return JSIterator.IteratorResult.of(context, pair);
        }, "Array Iterator", false);
    }

    /**
     * Array.prototype.keys() Returns an iterator of array indices.
     */
    public static JSValue arrayKeys(JSContext context, JSValue thisArg, JSValue[] args) {
        return arrayIterator(context, thisArg, ArrayIteration.KEYS);
    }

    /**
     * Array.prototype.values() Returns an iterator of array values.
     */
    public static JSValue arrayValues(JSContext context, JSValue thisArg, JSValue[] args) {
        return arrayIterator(context, thisArg, ArrayIteration.VALUES);
    }

    /**
     * Safely call a function from within a native callback. When a bytecode function throws, the Java exception
     * propagates out, skipping the native callback's error handling. This method catches JSVirtualMachineException and
     * converts it to a pending exception so the caller can handle it normally via context.hasPendingException().
     */
    static JSValue callSafe(JSContext context, JSFunction function, JSValue thisArg, JSValue[] args) {
        try {
            return function.call(context, thisArg, args);
        } catch (JSVirtualMachineException e) {
            context.restoreVMException(e);
            return JSUndefined.INSTANCE;
        }
    }

    static JSValue closeIterator(JSContext context, JSObject iteratorObject) {
        JSValue returnMethod = iteratorObject.get(PropertyKey.RETURN);
        if (context.hasPendingException()) {
            return context.getPendingException();
        }
        if (JSTypeChecking.isNullish(returnMethod)) {
            return JSUndefined.INSTANCE;
        }
        if (!(returnMethod instanceof JSFunction returnFunction)) {
            return context.throwTypeError("not a function");
        }
        JSValue result = callSafe(context, returnFunction, iteratorObject, JSValue.NO_ARGS);
        if (context.hasPendingException()) {
            return context.getPendingException();
        }
        if (!(result instanceof JSObject)) {
            return context.throwTypeError("not an object");
        }
        return result;
    }

    static void closeIteratorIgnoringResult(JSContext context, JSObject iteratorObject) {
        JSValue pendingException = context.getPendingException();
        if (pendingException != null) {
            context.clearPendingException();
        }
        closeIterator(context, iteratorObject);
        if (pendingException != null) {
            context.setPendingException(pendingException);
        }
    }

    static JSObject completed(JSContext context) {
        return iteratorResult(context, JSUndefined.INSTANCE, true);
    }

    /** Create an iterator that opens each source in order. */
    public static JSValue concat(JSContext context, JSValue thisArg, JSValue[] args) {
        return IteratorHelpers.concat(context, args);
    }

    static JSObject createIteratorObject(JSContext context, JSNativeFunction nextFunction,
            JSNativeFunction returnFunction, String toStringTag) {
        nextFunction.initializePrototypeChain(context);
        if (returnFunction != null) {
            returnFunction.initializePrototypeChain(context);
        }
        JSObject iteratorObject;
        if ("Iterator Helper".equals(toStringTag) || "Iterator Wrap".equals(toStringTag)) {
            iteratorObject = new JSWrapOrHelperIteratorObject(context);
        } else {
            iteratorObject = context.createJSObject();
        }
        if (iteratorObject instanceof JSWrapOrHelperIteratorObject wrapOrHelperIteratorObject) {
            wrapOrHelperIteratorObject.setInternalNext(nextFunction);
            wrapOrHelperIteratorObject.setInternalReturn(returnFunction);
        }
        // Use shared iterator-type-specific prototype if available
        JSObject iterProto = (toStringTag != null) ? context.getIteratorPrototype(toStringTag) : null;
        if (iterProto != null) {
            iteratorObject.setPrototype(iterProto);
        } else {
            context.transferPrototype(iteratorObject, JSIterator.NAME);
        }
        if (!(iteratorObject instanceof JSWrapOrHelperIteratorObject)) {
            iteratorObject.defineProperty(PropertyKey.NEXT, nextFunction,
                    PropertyDescriptor.DataState.ConfigurableWritable);
            if (returnFunction != null) {
                iteratorObject.defineProperty(PropertyKey.RETURN, returnFunction,
                        PropertyDescriptor.DataState.ConfigurableWritable);
            }
        }
        // Only set own toStringTag if no shared prototype provides it
        if (toStringTag != null && iterProto == null) {
            iteratorObject.defineProperty(PropertyKey.SYMBOL_TO_STRING_TAG, new JSString(toStringTag),
                    PropertyDescriptor.DataState.Configurable);
        }
        return iteratorObject;
    }

    private static JSValue createIteratorWrap(JSContext context, JSObject wrappedIterator, JSValue wrappedNextMethod) {
        final boolean[] done = {false};

        JSNativeFunction nextFunction = new JSNativeFunction(context, "next", 0,
                (childContext, childThisArg, childArgs) -> {
                    if (done[0]) {
                        return iteratorResult(childContext, JSUndefined.INSTANCE, true);
                    }
                    if (!(wrappedNextMethod instanceof JSFunction wrappedNextFunction)) {
                        return childContext.throwTypeError("not a function");
                    }
                    JSValue wrappedResult = callSafe(childContext, wrappedNextFunction, wrappedIterator,
                            JSValue.NO_ARGS);
                    if (childContext.hasPendingException()) {
                        done[0] = true;
                        return childContext.getPendingException();
                    }
                    if (wrappedResult instanceof JSObject wrappedResultObject) {
                        JSValue doneValue = wrappedResultObject.get(PropertyKey.DONE);
                        if (childContext.hasPendingException()) {
                            done[0] = true;
                            return childContext.getPendingException();
                        }
                        if (JSTypeConversions.toBoolean(doneValue).isBooleanTrue()) {
                            done[0] = true;
                        }
                    }
                    return wrappedResult;
                });

        JSNativeFunction returnFunction = new JSNativeFunction(context, "return", 0,
                (childContext, childThisArg, childArgs) -> {
                    done[0] = true;
                    JSValue returnMethod = wrappedIterator.get(PropertyKey.RETURN);
                    if (childContext.hasPendingException()) {
                        return childContext.getPendingException();
                    }
                    if (JSTypeChecking.isNullish(returnMethod)) {
                        return iteratorResult(childContext, JSUndefined.INSTANCE, true);
                    }
                    if (!(returnMethod instanceof JSFunction returnFunc)) {
                        return childContext.throwTypeError("not a function");
                    }
                    return returnFunc.call(childContext, wrappedIterator);
                });

        return createIteratorObject(context, nextFunction, returnFunction, "Iterator Wrap");
    }

    /** A receiver as V8 names it in an incompatible-receiver error, without running script. */
    private static String describeReceiver(JSContext context, JSValue receiver) {
        if (receiver instanceof JSObject object) {
            return object.getObjectDescriptionForError(true);
        }
        if (receiver instanceof JSSymbol symbol) {
            return "Symbol(" + (symbol.getDescription() == null ? "" : symbol.getDescription()) + ")";
        }
        return JSTypeConversions.toString(context, receiver).value();
    }

    /**
     * Iterator.prototype.drop(limit) Returns an iterator that skips the first limit elements.
     */
    public static JSValue drop(JSContext context, JSValue thisArg, JSValue[] args) {
        return IteratorHelpers.createHelper(context, thisArg, args, IteratorHelpers.HelperOperation.DROP);
    }

    /**
     * Iterator.prototype.every(predicate) Tests whether all elements satisfy the predicate.
     */
    public static JSValue every(JSContext context, JSValue thisArg, JSValue[] args) {
        return IteratorConsumer.EVERY.consume(context, thisArg, args);
    }

    /**
     * Iterator.prototype.filter(predicate) Returns an iterator of elements that satisfy the predicate.
     */
    public static JSValue filter(JSContext context, JSValue thisArg, JSValue[] args) {
        return IteratorHelpers.createHelper(context, thisArg, args, IteratorHelpers.HelperOperation.FILTER);
    }

    /**
     * Iterator.prototype.find(predicate) Returns the first element that satisfies the predicate.
     */
    public static JSValue find(JSContext context, JSValue thisArg, JSValue[] args) {
        return IteratorConsumer.FIND.consume(context, thisArg, args);
    }

    /**
     * Iterator.prototype.flatMap(mapper) Returns an iterator that applies mapper and flattens the result.
     */
    public static JSValue flatMap(JSContext context, JSValue thisArg, JSValue[] args) {
        return IteratorHelpers.createHelper(context, thisArg, args, IteratorHelpers.HelperOperation.FLAT_MAP);
    }

    /**
     * Iterator.prototype.forEach(fn) Calls fn for each element.
     */
    public static JSValue forEach(JSContext context, JSValue thisArg, JSValue[] args) {
        return IteratorConsumer.FOR_EACH.consume(context, thisArg, args);
    }

    /**
     * Iterator.from(object) Creates an iterator from an iterable object.
     */
    public static JSValue from(JSContext context, JSValue thisArg, JSValue[] args) {
        JSValue sourceValue = JSValue.argumentOrUndefined(args, 0);
        // QuickJS: for strings, look up Symbol.iterator on the primitive (not boxed)
        // then call it with the primitive as this. For non-string non-objects, throw.
        boolean isString = sourceValue instanceof JSString;
        if (!isString && !(sourceValue instanceof JSObject)) {
            return context.throwTypeError("Iterator.from called on non-object");
        }

        // For strings, auto-box to find Symbol.iterator but keep raw string for this
        JSValue callThis = sourceValue;
        JSObject lookupObject;
        if (isString) {
            lookupObject = JSTypeConversions.toObject(context, sourceValue);
        } else {
            lookupObject = (JSObject) sourceValue;
        }

        JSObject iteratorObject = lookupObject;
        // For strings, use primitive receiver so strict-mode getters see typeof this === 'string'
        JSValue iteratorMethod = isString
                ? lookupObject.get(PropertyKey.SYMBOL_ITERATOR, sourceValue)
                : lookupObject.get(PropertyKey.SYMBOL_ITERATOR);
        if (context.hasPendingException()) {
            return context.getPendingException();
        }
        if (!(iteratorMethod instanceof JSUndefined) && !(iteratorMethod instanceof JSNull)) {
            if (!(iteratorMethod instanceof JSFunction iteratorFunction)) {
                return context.throwTypeError("not a function");
            }
            JSValue iterValue = iteratorFunction.call(context, callThis);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
            if (!(iterValue instanceof JSObject jsObject)) {
                return context.throwTypeError("not an object");
            }
            iteratorObject = jsObject;
        }

        JSValue nextMethod = iteratorObject.get(PropertyKey.NEXT);
        if (context.hasPendingException()) {
            return context.getPendingException();
        }

        if (isIteratorInstance(context, iteratorObject)) {
            return iteratorObject;
        }

        return createIteratorWrap(context, iteratorObject, nextMethod);
    }

    private static long getArrayLikeLength(JSContext context, JSObject arrayLike) {
        // An array's length is an own data property that no script can turn into an accessor.
        if (arrayLike instanceof JSArray array) {
            return array.getLength();
        }
        return JSTypeConversions.toLength(context, arrayLike.get(PropertyKey.LENGTH));
    }

    private static JSValue getArrayLikeValue(JSContext context, JSObject arrayLike, long index) {
        // A plain element in dense storage reads the same as [[Get]] without building a key; a hole, an accessor or
        // an element kept in the shape takes the ordinary path.
        if (arrayLike instanceof JSArray array && index <= Integer.MAX_VALUE) {
            JSValue element = array.getDenseElement((int) index);
            if (element != null) {
                return element;
            }
        }
        return arrayLike.get(PropertyKey.fromIndexString(index));
    }

    private static boolean isIteratorInstance(JSContext context, JSObject object) {
        // OrdinaryHasInstance(%Iterator%, O); %Iterator%.prototype is non-writable and non-configurable.
        JSObject iteratorPrototypeObject = context.getIntrinsicPrototypeByName(JSIterator.NAME);
        JSObject current = object;
        while (current != null) {
            if (current == iteratorPrototypeObject) {
                return true;
            }
            current = current.getPrototype();
        }
        return false;
    }

    static JSObject iteratorResult(JSContext context, JSValue value, boolean done) {
        JSValue actualValue = value != null ? value : JSUndefined.INSTANCE;
        JSValue doneValue = JSBoolean.valueOf(done);
        JSObject result = new JSIteratorResultObject(context, actualValue, doneValue);
        context.transferPrototype(result, JSObject.NAME);
        return result;
    }

    static IteratorStep iteratorStep(JSContext context, JSObject iteratorObject, JSValue methodValue) {
        if (!(methodValue instanceof JSFunction function)) {
            return context.rejectTypeError("not a function");
        }
        JSValue resultValue = callSafe(context, function, iteratorObject, JSValue.NO_ARGS);
        if (context.hasPendingException()) {
            return null;
        }
        if (!(resultValue instanceof JSObject resultObject)) {
            return context.rejectTypeError("not an object");
        }
        JSValue doneValue = resultObject.get(PropertyKey.DONE);
        if (context.hasPendingException()) {
            return null;
        }
        boolean isDone = JSTypeConversions.toBoolean(doneValue).isBooleanTrue();
        if (isDone) {
            return IteratorStep.DONE;
        }
        JSValue value = resultObject.get(PropertyKey.VALUE);
        if (context.hasPendingException()) {
            return null;
        }
        if (value == null) {
            value = JSUndefined.INSTANCE;
        }
        return new IteratorStep(value, false);
    }

    /**
     * Iterator.prototype.map(mapper) Returns an iterator of mapped values.
     */
    public static JSValue map(JSContext context, JSValue thisArg, JSValue[] args) {
        return IteratorHelpers.createHelper(context, thisArg, args, IteratorHelpers.HelperOperation.MAP);
    }

    /**
     * Map.prototype.entries() - returns iterator Returns an iterator of [key, value] pairs.
     */
    public static JSValue mapEntriesIterator(JSContext context, JSValue thisArg, JSValue[] args) {
        return MapPrototype.entries(context, thisArg, args);
    }

    /**
     * Map.prototype.keys() - returns iterator Returns an iterator of keys.
     */
    public static JSValue mapKeysIterator(JSContext context, JSValue thisArg, JSValue[] args) {
        return MapPrototype.keys(context, thisArg, args);
    }

    /**
     * Map.prototype.values() - returns iterator Returns an iterator of values.
     */
    public static JSValue mapValuesIterator(JSContext context, JSValue thisArg, JSValue[] args) {
        return MapPrototype.values(context, thisArg, args);
    }

    /**
     * Iterator.prototype.next() Returns the next value in the iteration.
     */
    public static JSValue next(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSIterator iterator)) {
            return context.throwTypeError("Iterator.prototype.next called on non-iterator");
        }

        return iterator.next();
    }

    /**
     * The {@code next} of %ArrayIteratorPrototype%, %MapIteratorPrototype%, %SetIteratorPrototype% or
     * %StringIteratorPrototype%: it steps only an iterator of its own kind, since each reads the internal slots of its
     * kind, and otherwise throws V8's TypeError.
     *
     * @param toStringTag
     *            the kind, such as "Set Iterator"
     * @return the native callback
     */
    public static JSNativeCallback nextOfKind(String toStringTag) {
        return (context, thisArg, args) -> {
            if (thisArg instanceof JSIterator iterator && toStringTag.equals(iterator.getToStringTag())) {
                return iterator.next();
            }
            return context.throwTypeError("Method " + toStringTag + ".prototype.next called on incompatible receiver "
                    + describeReceiver(context, thisArg));
        };
    }

    /**
     * Iterator.prototype.reduce(reducer, initialValue) Reduces the iterator to a single value.
     */
    public static JSValue reduce(JSContext context, JSValue thisArg, JSValue[] args) {
        return IteratorConsumer.REDUCE.consume(context, thisArg, args);
    }

    static JSFunction requireCallback(JSContext context, JSObject iterator, JSValue[] args) {
        JSFunction callback = requireFunction(context, JSValue.argumentOrUndefined(args, 0));
        if (callback == null) {
            closeIteratorIgnoringResult(context, iterator);
        }
        return callback;
    }

    static JSFunction requireFunction(JSContext context, JSValue value) {
        if (value instanceof JSFunction function) {
            return function;
        }
        return context.rejectTypeError("not a function");
    }

    static JSObject requireObject(JSContext context, JSValue value) {
        if (value instanceof JSObject jsObject) {
            return jsObject;
        }
        return context.rejectTypeError("not an object");
    }

    /**
     * Set.prototype.entries() - returns iterator Returns an iterator of [value, value] pairs.
     */
    public static JSValue setEntriesIterator(JSContext context, JSValue thisArg, JSValue[] args) {
        return SetPrototype.entries(context, thisArg, args);
    }

    /**
     * Set.prototype.keys() - returns iterator In Set, keys() is the same as values().
     */
    public static JSValue setKeysIterator(JSContext context, JSValue thisArg, JSValue[] args) {
        return SetPrototype.keys(context, thisArg, args);
    }

    /**
     * Set.prototype.values() - returns iterator Returns an iterator of values.
     */
    public static JSValue setValuesIterator(JSContext context, JSValue thisArg, JSValue[] args) {
        return SetPrototype.values(context, thisArg, args);
    }

    /**
     * Iterator.prototype.some(predicate) Tests whether any element satisfies the predicate.
     */
    public static JSValue some(JSContext context, JSValue thisArg, JSValue[] args) {
        return IteratorConsumer.SOME.consume(context, thisArg, args);
    }

    /**
     * String.prototype[Symbol.iterator]() Returns an iterator of string characters.
     */
    public static JSValue stringIterator(JSContext context, JSValue thisArg, JSValue[] args) {
        // ES2024 22.1.5.1: String.prototype[@@iterator]()
        // Step 1: Let O be ? RequireObjectCoercible(this value).
        if (JSTypeChecking.isNullish(thisArg)) {
            return context.throwTypeError("String.prototype[Symbol.iterator] called on null or undefined");
        }
        // Step 2: Let S be ? ToString(O).
        if (thisArg instanceof JSString str) {
            return JSIterator.stringIterator(context, str);
        }
        if (thisArg instanceof JSObject obj) {
            // Fast path for boxed strings
            JSValue primitiveValue = obj.getPrimitiveValue();
            if (primitiveValue instanceof JSString boxedStr) {
                return JSIterator.stringIterator(context, boxedStr);
            }
            // General object: use ToString coercion (handles custom toString)
            JSString str = JSTypeConversions.toString(context, obj);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
            return JSIterator.stringIterator(context, str);
        }
        // Raw non-string primitive (number, boolean, symbol, bigint)
        return context.throwTypeError("String.prototype[Symbol.iterator] requires that 'this' be a String");
    }

    /**
     * Iterator.prototype.take(limit) Returns an iterator of the first limit elements.
     */
    public static JSValue take(JSContext context, JSValue thisArg, JSValue[] args) {
        return IteratorHelpers.createHelper(context, thisArg, args, IteratorHelpers.HelperOperation.TAKE);
    }

    /**
     * Iterator.prototype.toArray() Converts the iterator to an array.
     */
    public static JSValue toArray(JSContext context, JSValue thisArg, JSValue[] args) {
        return IteratorConsumer.TO_ARRAY.consume(context, thisArg, args);
    }

    public static JSValue wrapOrHelperNext(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSWrapOrHelperIteratorObject wrapOrHelperIteratorObject)) {
            return context.throwTypeError("Iterator.prototype.next called on non-iterator");
        }
        JSFunction internalNext = wrapOrHelperIteratorObject.getInternalNext();
        if (internalNext == null) {
            return context.throwTypeError("Iterator.prototype.next called on non-iterator");
        }
        return internalNext.call(context, wrapOrHelperIteratorObject);
    }

    public static JSValue wrapOrHelperReturn(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSWrapOrHelperIteratorObject wrapOrHelperIteratorObject)) {
            return context.throwTypeError("Iterator.prototype.next called on non-iterator");
        }
        JSFunction internalReturn = wrapOrHelperIteratorObject.getInternalReturn();
        if (internalReturn == null) {
            return completed(context);
        }
        return internalReturn.call(context, wrapOrHelperIteratorObject);
    }

    /**
     * Iterator.zip(iterables [, options]) Creates an iterator that zips multiple iterables together.
     */
    public static JSValue zip(JSContext context, JSValue thisArg, JSValue[] args) {
        return IteratorZip.zipIterables(context, args, false);
    }

    /**
     * Iterator.zipKeyed(iterables [, options]) Creates an iterator that zips named iterables together, producing
     * objects.
     */
    public static JSValue zipKeyed(JSContext context, JSValue thisArg, JSValue[] args) {
        return IteratorZip.zipIterables(context, args, true);
    }

    private enum ArrayIteration {
        ENTRIES,
        KEYS,
        VALUES
    }

    record IteratorStep(JSValue value, boolean done) {
        static final IteratorStep DONE = new IteratorStep(JSUndefined.INSTANCE, true);
    }

    private static final class JSWrapOrHelperIteratorObject extends JSObject {
        private JSFunction internalNext;
        private JSFunction internalReturn;

        private JSWrapOrHelperIteratorObject(JSContext context) {
            super(context);
        }

        private JSFunction getInternalNext() {
            return internalNext;
        }

        private JSFunction getInternalReturn() {
            return internalReturn;
        }

        private void setInternalNext(JSFunction internalNext) {
            this.internalNext = internalNext;
        }

        private void setInternalReturn(JSFunction internalReturn) {
            this.internalReturn = internalReturn;
        }
    }
}
