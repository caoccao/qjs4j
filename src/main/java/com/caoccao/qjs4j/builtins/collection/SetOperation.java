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

package com.caoccao.qjs4j.builtins.collection;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.error.BuiltinErrors;
import com.caoccao.qjs4j.core.iterator.JSIteratorHelper;
import com.caoccao.qjs4j.utils.DtoaConverter;

/** Set composition methods, including observable access to the other set-like object's methods. */
enum SetOperation {
    DIFFERENCE("difference"),
    INTERSECTION("intersection"),
    IS_DISJOINT_FROM("isDisjointFrom"),
    IS_SUBSET_OF("isSubsetOf"),
    IS_SUPERSET_OF("isSupersetOf"),
    SYMMETRIC_DIFFERENCE("symmetricDifference"),
    UNION("union");

    private final String method;

    SetOperation(String method) {
        this.method = method;
    }

    JSValue apply(JSContext context, JSValue receiver, JSValue[] args) {
        if (!(receiver instanceof JSSet set)) {
            return BuiltinErrors.incompatibleReceiver(context, "Set.prototype." + method, receiver);
        }
        if (!(JSValue.argumentOrUndefined(args, 0) instanceof JSObject setLike)) {
            return context.throwTypeError("Set.prototype." + method + " argument must be an object");
        }
        SetRecord other = getSetRecord(context, setLike);
        if (other == null) {
            return JSUndefined.INSTANCE;
        }
        return switch (this) {
            case IS_SUBSET_OF -> set.size() > other.size ? JSBoolean.FALSE : visitOwnKeys(context, set, other, null);
            case IS_SUPERSET_OF ->
                set.size() < other.size ? JSBoolean.FALSE : checkOtherKeys(context, set, other, true);
            case IS_DISJOINT_FROM -> set.size() <= other.size
                    ? visitOwnKeys(context, set, other, null)
                    : checkOtherKeys(context, set, other, false);
            case DIFFERENCE, INTERSECTION -> filter(context, set, other);
            case UNION, SYMMETRIC_DIFFERENCE -> merge(context, set, other);
        };
    }

    private JSValue filter(JSContext context, JSSet set, SetRecord other) {
        JSSet result = this == DIFFERENCE ? copySet(context, set) : context.createJSSet();
        if (set.size() <= other.size) {
            // Difference iterates its snapshot. Intersection observes mutations of the receiver.
            return visitOwnKeys(context, this == DIFFERENCE ? result : set, other, result);
        }
        JSIteratorHelper.IteratorRecord keys = getKeysIteratorRecord(context, other);
        if (keys == null) {
            return JSUndefined.INSTANCE;
        }
        while (advance(context, keys)) {
            if (this == DIFFERENCE) {
                result.setDelete(keys.value());
            } else if (set.setHas(keys.value())) {
                result.setAdd(keys.value());
            }
        }
        return context.hasPendingException() ? JSUndefined.INSTANCE : result;
    }

    private JSValue merge(JSContext context, JSSet set, SetRecord record) {
        // GetKeysIterator before copying SetData.
        // The iterator's next getter may modify the set.
        JSIteratorHelper.IteratorRecord iteratorRecord = getKeysIteratorRecord(context, record);
        if (iteratorRecord == null) {
            return JSUndefined.INSTANCE;
        }
        JSSet newSet = copySet(context, set);
        while (advance(context, iteratorRecord)) {
            JSValue value = iteratorRecord.value();
            if (this == SYMMETRIC_DIFFERENCE && set.setHas(value)) {
                newSet.setDelete(value);
            } else {
                newSet.setAdd(value);
            }
        }
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        return newSet;
    }

    private JSValue visitOwnKeys(JSContext context, JSSet source, SetRecord other, JSSet result) {
        JSSet.IterationCursor cursor = source.createIterationCursor();
        while (true) {
            context.checkExecutionInterrupt();
            JSValue item = source.nextIterationValue(cursor);
            if (item == null) {
                return result == null ? JSBoolean.TRUE : result;
            }
            JSValue has = JSCall.call(context, other.hasFunction, other.objectValue, item);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            boolean present = JSTypeConversions.toBoolean(has).isBooleanTrue();
            if (result == null) {
                if (present != (this == IS_SUBSET_OF)) {
                    return JSBoolean.FALSE;
                }
            } else if (present) {
                if (this == DIFFERENCE) {
                    result.setDelete(item);
                } else {
                    result.setAdd(item);
                }
            }
        }
    }

    /**
     * Step the other set's keys iterator, polling the host interrupt first, since each step may run no script.
     *
     * @return true with a value; false when done or failed, which a pending exception tells apart
     */
    private static boolean advance(JSContext context, JSIteratorHelper.IteratorRecord iteratorRecord) {
        context.checkExecutionInterrupt();
        return iteratorRecord.advance(context);
    }

    private static JSValue checkOtherKeys(JSContext context, JSSet set, SetRecord record, boolean expectPresent) {
        JSIteratorHelper.IteratorRecord iteratorRecord = getKeysIteratorRecord(context, record);
        if (iteratorRecord == null) {
            return JSUndefined.INSTANCE;
        }
        while (advance(context, iteratorRecord)) {
            if (set.setHas(iteratorRecord.value()) != expectPresent) {
                // IteratorClose with a normal completion: a return() that fails replaces the result.
                return iteratorRecord.close(context) ? JSBoolean.FALSE : JSUndefined.INSTANCE;
            }
        }
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        return JSBoolean.TRUE;
    }

    private static JSSet copySet(JSContext context, JSSet sourceSet) {
        JSSet newSet = context.createJSSet();
        JSSet.IterationCursor cursor = sourceSet.createIterationCursor();
        while (true) {
            context.checkExecutionInterrupt();
            JSValue value = sourceSet.nextIterationValue(cursor);
            if (value == null) {
                break;
            }
            newSet.setAdd(value);
        }
        return newSet;
    }

    /** GetKeysIterator: call the set-like's keys, and read the iterator's next once, which must be callable. */
    private static JSIteratorHelper.IteratorRecord getKeysIteratorRecord(JSContext context, SetRecord setRecord) {
        JSValue iteratorValue = JSCall.call(context, setRecord.keysFunction, setRecord.objectValue);
        if (context.hasPendingException()) {
            return null;
        }
        if (!(iteratorValue instanceof JSObject iteratorObject)) {
            return context.rejectTypeError("Result of the keys method is not an object");
        }
        JSIteratorHelper.IteratorRecord iteratorRecord = JSIteratorHelper.getIteratorDirect(context, iteratorObject);
        if (iteratorRecord != null && !JSTypeChecking.isCallable(iteratorRecord.nextMethod())) {
            return rejectMethod(context, JSPropertyKey.NEXT);
        }
        return iteratorRecord;
    }

    private static JSValue getMethod(JSContext context, JSObject object, JSPropertyKey key) {
        JSValue method = object.get(key);
        if (context.hasPendingException()) {
            return null;
        }
        if (!JSTypeChecking.isCallable(method)) {
            return rejectMethod(context, key);
        }
        return method;
    }

    private static SetRecord getSetRecord(JSContext context, JSObject object) {
        JSValue sizeValue = object.get(JSPropertyKey.SIZE);
        if (context.hasPendingException()) {
            return null;
        }
        double number = JSTypeConversions.toDouble(context, sizeValue);
        if (context.hasPendingException()) {
            return null;
        }
        if (Double.isNaN(number)) {
            return context.rejectTypeError("The .size property is NaN");
        }
        // ToIntegerOrInfinity. An infinite size becomes the largest one.
        if (number <= -1) {
            return context.rejectRangeError("'" + DtoaConverter.convert(Math.ceil(number)) + "' is an invalid size");
        }
        long size = (long) number;

        JSValue hasValue = getMethod(context, object, JSPropertyKey.HAS);
        if (hasValue == null) {
            return null;
        }
        JSValue keysValue = getMethod(context, object, JSPropertyKey.KEYS);
        if (keysValue == null) {
            return null;
        }
        return new SetRecord(object, size, hasValue, keysValue);
    }

    /**
     * Leave the error for a method of the set-like that is not callable. V8 names it by its key: {@code string "has"}.
     */
    private static <T> T rejectMethod(JSContext context, JSPropertyKey key) {
        JSCall.throwNotFunction(context, new JSString(key.toPropertyString()));
        return null;
    }

    private record SetRecord(JSValue objectValue, long size, JSValue hasFunction, JSValue keysFunction) {
    }
}
