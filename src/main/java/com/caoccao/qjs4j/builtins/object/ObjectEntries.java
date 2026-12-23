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

package com.caoccao.qjs4j.builtins.object;

import com.caoccao.qjs4j.builtins.iterator.ElementCallback;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.iterator.JSIteratorHelper;

/** Consumes an iterable for Object.fromEntries and Object.groupBy. */
final class ObjectEntries {
    private ObjectEntries() {
    }

    /**
     * Steps 4d to 4k of Object.fromEntries for one entry: read its key and value, and define the property.
     *
     * @return true when defined; false with an exception pending, after which the iterator is closed
     */
    private static boolean addEntry(JSContext context, JSObject result, JSValue nextItem) {
        if (!(nextItem instanceof JSObject entry)) {
            context.throwTypeError("Iterator value " + JSCall.describeValue(nextItem) + " is not an entry object");
            return false;
        }
        try {
            JSValue keyValue = readEntryElement(entry, JSPropertyKey.ZERO);
            if (context.hasPendingException()) {
                return false;
            }
            JSValue entryValue = readEntryElement(entry, JSPropertyKey.ONE);
            if (context.hasPendingException()) {
                return false;
            }
            JSPropertyKey key = JSPropertyKey.fromValue(context, keyValue);
            if (context.hasPendingException()) {
                return false;
            }
            // CreateDataPropertyOrThrow, not Set
            result.defineProperty(key, JSPropertyDescriptor.defaultData(entryValue));
            return true;
        } catch (RuntimeException exception) {
            // A script error that left a bytecode getter or toString as a Java exception; an engine defect is rethrown.
            context.setPendingException(context.takeRejectionReason(exception));
            return false;
        }
    }

    /**
     * One element of Object.groupBy: the callback's key, and the element appended to that key's group.
     *
     * @return true when grouped; false with an exception pending, after which the iterator is closed
     */
    private static boolean addToGroup(JSContext context, JSObject result, ElementCallback callback, JSValue element,
            long index) {
        JSPropertyKey key;
        try {
            JSValue keyValue = callback.call(element, index);
            if (context.hasPendingException()) {
                return false;
            }
            key = JSPropertyKey.fromValue(context, keyValue);
            if (context.hasPendingException()) {
                return false;
            }
        } catch (RuntimeException exception) {
            // A script error that left the callback or toString as a Java exception; an engine defect is rethrown.
            context.setPendingException(context.takeRejectionReason(exception));
            return false;
        }
        JSValue existingGroup = result.get(key);
        JSArray group;
        if (existingGroup instanceof JSArray existingArray) {
            group = existingArray;
        } else {
            group = context.createJSArray();
            result.set(key, group);
        }
        group.push(element);
        return true;
    }

    static JSValue collect(JSContext context, JSValue items, JSValue callback) {
        JSIteratorHelper.IteratorRecord iteratorRecord = JSIteratorHelper.getIterator(context, items);
        if (iteratorRecord == null) {
            return context.getPendingException();
        }

        JSObject result;
        if (callback == null) {
            result = context.createJSObject();
        } else {
            result = new JSObject(context);
            result.setPrototype(null);
        }

        ElementCallback groupKey = callback == null ? null : new ElementCallback(context, callback);
        long index = 0;
        // A step that fails leaves the iterator open; a failure with the element closes it.
        while (iteratorRecord.advance(context)) {
            boolean added = groupKey == null
                    ? addEntry(context, result, iteratorRecord.value())
                    : addToGroup(context, result, groupKey, iteratorRecord.value(), index++);
            if (!added) {
                iteratorRecord.closeAfterThrow(context);
                return JSUndefined.INSTANCE;
            }
        }
        return context.hasPendingException() ? JSUndefined.INSTANCE : result;
    }

    /** Read index 0 or 1 directly for plain array elements. A hole or accessor still needs ordinary [[Get]]. */
    private static JSValue readEntryElement(JSObject entry, JSPropertyKey key) {
        if (entry instanceof JSArray array) {
            JSValue value = array.getDenseElement(key.toIndex());
            if (value != null) {
                return value;
            }
        }
        return entry.get(key);
    }
}
