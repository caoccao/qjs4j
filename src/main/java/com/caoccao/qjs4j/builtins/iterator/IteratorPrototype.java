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

package com.caoccao.qjs4j.builtins.iterator;

import com.caoccao.qjs4j.builtins.collection.MapPrototype;
import com.caoccao.qjs4j.builtins.collection.SetPrototype;
import com.caoccao.qjs4j.builtins.number.NumberPrototype;
import com.caoccao.qjs4j.builtins.text.JoinBuilder;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.error.BuiltinErrors;
import com.caoccao.qjs4j.core.iterator.IteratorKind;
import com.caoccao.qjs4j.core.iterator.JSIteratorHelper;
import com.caoccao.qjs4j.core.property.PropertyOperations;
import com.caoccao.qjs4j.core.property.PrototypeWalk;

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
        return arrayIterator(context, thisArg, IteratorKind.ENTRIES);
    }

    private static JSValue arrayIterator(JSContext context, JSValue thisArg, IteratorKind kind) {
        JSObject source = JSTypeConversions.toObject(context, thisArg);
        if (source == null) {
            return context.throwTypeError("Cannot convert undefined or null to object");
        }
        return JSIterator.indexedIterator(context, source, kind);
    }

    /**
     * Array.prototype.keys() Returns an iterator of array indices.
     */
    public static JSValue arrayKeys(JSContext context, JSValue thisArg, JSValue[] args) {
        return arrayIterator(context, thisArg, IteratorKind.KEYS);
    }

    /**
     * Array.prototype.values() Returns an iterator of array values.
     */
    public static JSValue arrayValues(JSContext context, JSValue thisArg, JSValue[] args) {
        return thisArg instanceof JSArray array
                ? JSIterator.arrayIterator(context, array)
                : arrayIterator(context, thisArg, IteratorKind.VALUES);
    }

    /**
     * Call a function from a native callback, with a script error that leaves a bytecode function as a Java exception
     * captured as the pending exception, so that the caller tests {@code context.hasPendingException()} for every
     * failure. An engine defect is not a script error and propagates.
     *
     * @return the result; undefined with an exception pending when the call failed
     */
    static JSValue callSafe(JSContext context, JSValue function, JSValue thisArg, JSValue... args) {
        try {
            return JSCall.call(context, function, thisArg, args);
        } catch (RuntimeException exception) {
            context.setPendingException(context.takeRejectionReason(exception));
            return JSUndefined.INSTANCE;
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
            JSNativeFunction returnFunction, IteratorObjectKind kind) {
        nextFunction.initializePrototypeChain(context);
        if (returnFunction != null) {
            returnFunction.initializePrototypeChain(context);
        }
        JSObject iterator = new JSWrapOrHelperIteratorObject(context, kind, nextFunction, returnFunction);
        iterator.setPrototype(context.getIteratorPrototype(kind.tag));
        return iterator;
    }

    /**
     * The %WrapForValidIteratorPrototype% object Iterator.from returns for an iterator that does not inherit from
     * %Iterator.prototype%. It keeps no state of its own: {@code next} calls the wrapped iterator's {@code next} read
     * when it was wrapped, and {@code return} calls its {@code return}, or reports done when it has none.
     */
    private static JSValue createIteratorWrap(JSContext context, JSObject wrappedIterator, JSValue wrappedNextMethod) {
        JSNativeFunction nextFunction = new JSNativeFunction(context, "next", 0,
                (childContext, childThisArg, childArgs) -> callSafe(childContext, wrappedNextMethod, wrappedIterator));
        JSNativeFunction returnFunction = new JSNativeFunction(context, "return", 0,
                (childContext, childThisArg, childArgs) -> {
                    JSValue returnMethod = getMethod(childContext, wrappedIterator, JSPropertyKey.RETURN);
                    if (childContext.hasPendingException()) {
                        return childContext.getPendingException();
                    }
                    return returnMethod == null
                            ? iteratorResult(childContext, JSUndefined.INSTANCE, true)
                            : callSafe(childContext, returnMethod, wrappedIterator);
                });
        return createIteratorObject(context, nextFunction, returnFunction, IteratorObjectKind.WRAPPER);
    }

    /**
     * %Iterator.prototype%[Symbol.dispose]() (explicit resource management): call the receiver's {@code return} with no
     * arguments when it has one, and return undefined whatever it returns. {@code return} is read as GetMethod reads
     * it, from a primitive receiver's prototype too.
     */
    public static JSValue dispose(JSContext context, JSValue thisArg, JSValue[] args) {
        if (thisArg.isNullOrUndefined()) {
            return context.throwTypeError("Cannot read properties of " + thisArg + " (reading 'return')");
        }
        JSObject object = JSTypeConversions.toObject(context, thisArg);
        JSValue returnMethod = object.get(JSPropertyKey.RETURN, thisArg);
        if (context.hasPendingException()) {
            return context.getPendingException();
        }
        if (returnMethod instanceof JSUndefined || returnMethod instanceof JSNull) {
            return JSUndefined.INSTANCE;
        }
        if (!JSTypeChecking.isCallable(returnMethod)) {
            return context.throwTypeError(notCallableProperty(returnMethod, JSPropertyKey.RETURN, object));
        }
        callSafe(context, returnMethod, thisArg);
        return context.hasPendingException() ? context.getPendingException() : JSUndefined.INSTANCE;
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
                ? lookupObject.get(JSPropertyKey.SYMBOL_ITERATOR, sourceValue)
                : lookupObject.get(JSPropertyKey.SYMBOL_ITERATOR);
        if (context.hasPendingException()) {
            return context.getPendingException();
        }
        if (!(iteratorMethod instanceof JSUndefined) && !(iteratorMethod instanceof JSNull)) {
            if (!JSTypeChecking.isCallable(iteratorMethod)) {
                return context.throwTypeError(
                        notCallableProperty(iteratorMethod, JSPropertyKey.SYMBOL_ITERATOR, lookupObject));
            }
            JSValue iteratorValue = callSafe(context, iteratorMethod, callThis);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
            if (!(iteratorValue instanceof JSObject jsObject)) {
                return context.throwTypeError(JSCall.describeValue(lookupObject) + " is not iterable");
            }
            iteratorObject = jsObject;
        }

        JSValue nextMethod = iteratorObject.get(JSPropertyKey.NEXT);
        if (context.hasPendingException()) {
            return context.getPendingException();
        }

        boolean instance = isIteratorInstance(context, iteratorObject);
        if (context.hasPendingException()) {
            return context.getPendingException();
        }
        if (instance) {
            return iteratorObject;
        }

        return createIteratorWrap(context, iteratorObject, nextMethod);
    }

    /**
     * GetIteratorFlattenable(value, reject-primitives) (ES2025 7.4.5): the iterator of an object that has a
     * {@code Symbol.iterator} method, or the object itself when it has none, with {@code next} read once.
     *
     * @param nonObjectMessage
     *            the TypeError message when the value is not an object, or null to say that the value is not iterable
     * @return the iterator record; null with an exception pending
     */
    static JSIteratorHelper.IteratorRecord getIteratorFlattenable(JSContext context, JSValue value,
            String nonObjectMessage) {
        if (!(value instanceof JSObject object)) {
            return context.rejectTypeError(
                    nonObjectMessage != null ? nonObjectMessage : JSCall.describeValue(value) + " is not iterable");
        }
        JSValue method = getMethod(context, object, JSPropertyKey.SYMBOL_ITERATOR);
        if (context.hasPendingException()) {
            return null;
        }
        JSObject iterator = object;
        if (method != null) {
            JSValue result = callSafe(context, method, object);
            if (context.hasPendingException()) {
                return null;
            }
            if (!(result instanceof JSObject resultObject)) {
                return context.rejectTypeError(JSCall.describeValue(object) + " is not iterable");
            }
            iterator = resultObject;
        }
        return JSIteratorHelper.getIteratorDirect(context, iterator);
    }

    /**
     * GetMethod(object, key): the callable, null when the property is undefined or null, and null with V8's TypeError
     * pending when it is neither callable nor absent, or when reading it threw.
     */
    static JSValue getMethod(JSContext context, JSObject object, JSPropertyKey key) {
        JSValue method = object.get(key);
        if (context.hasPendingException() || method instanceof JSUndefined || method instanceof JSNull) {
            return null;
        }
        if (!JSTypeChecking.isCallable(method)) {
            return context.rejectTypeError(notCallableProperty(method, key, object));
        }
        return method;
    }

    /**
     * Iterator.prototype.includes(searchElement [, skippedElements]) Tells whether a value comes after the given number
     * of elements.
     */
    public static JSValue includes(JSContext context, JSValue thisArg, JSValue[] args) {
        JSObject iterator = requireObject(context, thisArg, "Iterator.prototype.includes");
        if (iterator == null) {
            return context.getPendingException();
        }
        JSValue skippedElements = JSValue.argumentOrUndefined(args, 1);
        double skipped = 0;
        if (!(skippedElements instanceof JSUndefined)) {
            skipped = skippedElements instanceof JSNumber number ? number.value() : Double.NaN;
            if (skipped != Math.rint(skipped)) {
                context.throwTypeError("skippedElements argument must be undefined or an integer");
            } else if (skipped < 0 || skipped > NumberPrototype.MAX_SAFE_INTEGER && !Double.isInfinite(skipped)) {
                context.throwRangeError(JSCall.describeValue(skippedElements) + " must be positive");
            }
            if (context.hasPendingException()) {
                JSIteratorHelper.closeAfterThrow(context, iterator);
                return context.getPendingException();
            }
        }
        JSIteratorHelper.IteratorRecord iterated = JSIteratorHelper.getIteratorDirect(context, iterator);
        if (iterated == null) {
            return context.getPendingException();
        }
        JSValue searchElement = JSValue.argumentOrUndefined(args, 0);
        double index = 0;
        while (iterated.advance(context)) {
            if (index < skipped) {
                index++;
            } else if (JSTypeConversions.sameValueZero(iterated.value(), searchElement)) {
                return iterated.close(context) ? JSBoolean.TRUE : context.getPendingException();
            }
        }
        return context.hasPendingException() ? context.getPendingException() : JSBoolean.FALSE;
    }

    private static boolean isIteratorInstance(JSContext context, JSObject object) {
        // OrdinaryHasInstance(%Iterator%, O); %Iterator%.prototype is non-writable and non-configurable.
        JSObject iteratorPrototypeObject = context.getIntrinsicPrototypeByName(JSIterator.NAME);
        PrototypeWalk walk = new PrototypeWalk(context);
        for (JSObject link = walk.next(object); link != null; link = walk.next(link)) {
            if (link == iteratorPrototypeObject) {
                return true;
            }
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

    /**
     * Iterator.prototype.join(separator) Concatenates the elements, as Array.prototype.join does.
     */
    public static JSValue join(JSContext context, JSValue thisArg, JSValue[] args) {
        JSObject iterator = requireObject(context, thisArg, "Iterator.prototype.join");
        if (iterator == null) {
            return context.getPendingException();
        }
        JSValue separatorValue = JSValue.argumentOrUndefined(args, 0);
        JSString separator = separatorValue instanceof JSUndefined
                ? JoinBuilder.COMMA
                : JSTypeConversions.toString(context, separatorValue);
        if (context.hasPendingException()) {
            JSIteratorHelper.closeAfterThrow(context, iterator);
            return context.getPendingException();
        }
        JSIteratorHelper.IteratorRecord iterated = JSIteratorHelper.getIteratorDirect(context, iterator);
        if (iterated == null) {
            return context.getPendingException();
        }
        JoinBuilder result = new JoinBuilder(context);
        boolean first = true;
        while (iterated.advance(context)) {
            // As in V8, a result that is too long does not close the iterator.
            if (!first && !result.append(separator)) {
                return context.getPendingException();
            }
            first = false;
            JSValue value = iterated.value();
            if (!value.isNullOrUndefined()) {
                JSString text = JSTypeConversions.toString(context, value);
                if (context.hasPendingException()) {
                    iterated.closeAfterThrow(context);
                    return context.getPendingException();
                }
                if (!result.append(text)) {
                    return context.getPendingException();
                }
            }
        }
        return context.hasPendingException() ? context.getPendingException() : result.finish();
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
     * The {@code next} of %ArrayIteratorPrototype%, %MapIteratorPrototype%, %SetIteratorPrototype%,
     * %StringIteratorPrototype% or %SegmentIteratorPrototype%: it steps only an iterator of its own kind, since each
     * reads the internal slots of its kind, and otherwise throws V8's TypeError.
     *
     * @param toStringTag
     *            the kind, such as "Set Iterator"
     * @return the native callback
     */
    public static JSNativeCallback nextOfKind(String toStringTag) {
        String method = JSIterator.SEGMENT_ITERATOR.equals(toStringTag)
                ? "%SegmentIterator.prototype%.next"
                : toStringTag + ".prototype.next";
        return (context, thisArg, args) -> {
            if (thisArg instanceof JSIterator iterator && toStringTag.equals(iterator.getToStringTag())) {
                return iterator.next();
            }
            return BuiltinErrors.incompatibleReceiver(context, method, thisArg);
        };
    }

    /** V8's TypeError message for a property GetMethod read that is not callable. */
    public static String notCallableProperty(JSValue method, JSPropertyKey key, JSObject object) {
        return "'" + JSCall.describeValue(method) + "' returned for property '" + key.toPropertyString()
                + "' of object '" + JSCall.describeValue(object) + "' is not a function";
    }

    /**
     * Iterator.prototype.reduce(reducer, initialValue) Reduces the iterator to a single value.
     */
    public static JSValue reduce(JSContext context, JSValue thisArg, JSValue[] args) {
        return IteratorConsumer.REDUCE.consume(context, thisArg, args);
    }

    /**
     * The callback argument of an iterator helper, which must be callable; when it is not, the iterator is closed after
     * the TypeError, as {@code IteratorClose(iterated, ThrowCompletion(TypeError))} requires.
     *
     * @param name
     *            what the error names instead of the callback, or null
     * @return the callback; null with an exception pending
     */
    static JSValue requireCallback(JSContext context, JSObject iterator, JSValue[] args, String name) {
        JSValue callback = JSValue.argumentOrUndefined(args, 0);
        if (JSTypeChecking.isCallable(callback)) {
            return callback;
        }
        if (name != null) {
            context.throwTypeError(name + " is not a function");
        } else {
            JSCall.throwNotFunction(context, callback);
        }
        JSIteratorHelper.closeAfterThrow(context, iterator);
        return null;
    }

    /**
     * The receiver of an iterator helper, which must be an object.
     *
     * @param methodName
     *            the method as V8 names it, such as {@code Iterator.prototype.map}
     * @return the receiver; null with an exception pending
     */
    static JSObject requireObject(JSContext context, JSValue value, String methodName) {
        if (value instanceof JSObject jsObject) {
            return jsObject;
        }
        return context.rejectTypeError(methodName + " called on non-object");
    }

    /** The {@code return} of %IteratorHelperPrototype% or %WrapForValidIteratorPrototype%. */
    public static JSNativeCallback returnOf(IteratorObjectKind kind) {
        return (context, thisArg, args) -> {
            if (!(thisArg instanceof JSWrapOrHelperIteratorObject iterator) || iterator.kind != kind) {
                return BuiltinErrors.incompatibleReceiver(context, kind.methodPrefix + "return", thisArg);
            }
            return iterator.internalReturn == null
                    ? completed(context)
                    : iterator.internalReturn.call(context, iterator);
        };
    }

    /**
     * Set.prototype.entries() - returns iterator Returns an iterator of [value, value] pairs.
     */
    public static JSValue setEntriesIterator(JSContext context, JSValue thisArg, JSValue[] args) {
        return SetPrototype.entries(context, thisArg, args);
    }

    /**
     * SetterThatIgnoresPrototypeProperties (ES2025 27.1.4.1): define an own property on any object but the home object,
     * whose property looks read-only, or assign the receiver's own.
     *
     * @param method
     *            the setter as V8 names it
     */
    public static JSValue setIgnoringPrototype(JSContext context, JSValue receiver, JSObject home, JSPropertyKey key,
            JSValue value, String method) {
        if (!(receiver instanceof JSObject object)) {
            return context.throwTypeError(method + " called on non-object");
        }
        if (object == home) {
            return context.throwTypeError("Cannot assign to read only property '" + key.toPropertyString()
                    + "' of object '" + JSCall.describeValue(home) + "'");
        }
        JSPropertyDescriptor descriptor = object.getOwnPropertyDescriptor(key);
        if (context.hasPendingException()) {
            return context.getPendingException();
        }
        if (descriptor == null) {
            if (!object.createDataProperty(key, value) && !context.hasPendingException()) {
                object.throwDefinePropertyFailure(context, key);
            }
        } else {
            PropertyOperations.setOrThrow(context, object, key, value);
        }
        return context.hasPendingException() ? context.getPendingException() : JSUndefined.INSTANCE;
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

    /** The {@code next} of %IteratorHelperPrototype% or %WrapForValidIteratorPrototype%. */
    public static JSNativeCallback stepOf(IteratorObjectKind kind) {
        return (context, thisArg,
                args) -> thisArg instanceof JSWrapOrHelperIteratorObject iterator && iterator.kind == kind
                        ? iterator.internalNext.call(context, iterator)
                        : BuiltinErrors.incompatibleReceiver(context, kind.methodPrefix + "next", thisArg);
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
        if (thisArg instanceof JSString primitive) {
            return JSIterator.stringIterator(context, primitive);
        }
        if (thisArg instanceof JSObject object) {
            // Fast path for boxed strings
            JSValue primitiveValue = object.getPrimitiveValue();
            if (primitiveValue instanceof JSString boxedString) {
                return JSIterator.stringIterator(context, boxedString);
            }
            // General object: use ToString coercion (handles custom toString)
            JSString string = JSTypeConversions.toString(context, object);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
            return JSIterator.stringIterator(context, string);
        }
        JSString string = JSTypeConversions.toString(context, thisArg);
        return context.hasPendingException()
                ? context.getPendingException()
                : JSIterator.stringIterator(context, string);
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

    /** The two kinds of iterator objects whose methods the prototype has and whose steps the object has. */
    public enum IteratorObjectKind {
        /** An object of an iterator helper, {@code Iterator.concat} or {@code Iterator.zip}. */
        HELPER("Iterator Helper", "Iterator Helper.prototype."),
        /** What {@code Iterator.from} wraps an iterator in that does not inherit from %Iterator.prototype%. */
        WRAPPER("Iterator Wrap", "%WrapForValidIteratorPrototype%.");

        private final String methodPrefix;
        /** What the realm registers the prototype as. */
        public final String tag;

        IteratorObjectKind(String tag, String methodPrefix) {
            this.tag = tag;
            this.methodPrefix = methodPrefix;
        }
    }

    private static final class JSWrapOrHelperIteratorObject extends JSObject {
        private final JSFunction internalNext;
        private final JSFunction internalReturn;
        private final IteratorObjectKind kind;

        private JSWrapOrHelperIteratorObject(JSContext context, IteratorObjectKind kind, JSFunction internalNext,
                JSFunction internalReturn) {
            super(context);
            this.kind = kind;
            this.internalNext = internalNext;
            this.internalReturn = internalReturn;
        }
    }
}
