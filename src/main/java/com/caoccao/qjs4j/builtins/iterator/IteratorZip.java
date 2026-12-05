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
import com.caoccao.qjs4j.core.function.JSNativeFunction;
import com.caoccao.qjs4j.core.iterator.JSIteratorHelper;
import com.caoccao.qjs4j.core.property.PropertyDescriptor;
import com.caoccao.qjs4j.core.property.PropertyKey;
import com.caoccao.qjs4j.exceptions.JSVirtualMachineException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static com.caoccao.qjs4j.builtins.iterator.IteratorPrototype.*;

/** State and iterator acquisition shared by Iterator.zip and Iterator.zipKeyed. */
final class IteratorZip {
    private final List<JSIteratorHelper.IteratorRecord> iterators;
    private final PropertyKey[] keys;
    private final JSValue[] keyStrings;
    private final String mode;
    private final JSValue[] padding;
    private int remaining;
    private State state = State.START;

    private IteratorZip(List<JSIteratorHelper.IteratorRecord> iterators, String mode, JSValue[] padding,
            PropertyKey[] keys) {
        this.iterators = iterators;
        this.mode = mode;
        this.padding = padding;
        this.keys = keys;
        keyStrings = cacheKeyStrings(keys);
        remaining = iterators.size();
    }

    private JSValue buildZipResult(JSContext context, JSValue[] values) {
        if (keys == null) {
            return context.createJSArray(values, true);
        }
        JSObject row = keyStrings == null
                ? new JSObject(context)
                : new JSZipKeyedResultObject(context, keys, keyStrings);
        PropertyDescriptor[] descriptors = new PropertyDescriptor[keys.length];
        for (int i = 0; i < keys.length; i++) {
            descriptors[i] = PropertyDescriptor.defaultData(values[i]);
        }
        row.initProperties(keys.clone(), descriptors, values);
        return row;
    }

    private JSValue close(JSContext context, JSValue receiver, JSValue[] args) {
        if (state == State.EXECUTING) {
            return context.throwTypeError("Generator is already running");
        }
        if (state == State.DONE) {
            return completed(context);
        }
        // A return before the first next is already complete during IteratorClose.
        state = state == State.START ? State.DONE : State.EXECUTING;
        try {
            return closeAll(context, iterators, null);
        } finally {
            state = State.DONE;
        }
    }

    private JSValue create(JSContext context) {
        return createIteratorObject(context, new JSNativeFunction(context, "next", 0, this::next),
                new JSNativeFunction(context, "return", 0, this::close), "Iterator Helper");
    }

    private JSValue differentLengths(JSContext context) {
        return finish(context, context.throwTypeError("iterators have different lengths"));
    }

    private JSValue finish(JSContext context, JSValue error) {
        state = State.DONE;
        return closeAll(context, iterators, error);
    }

    private JSValue finishStrict(JSContext context, int exhausted) {
        if (exhausted != 0) {
            return differentLengths(context);
        }
        // Only the first iterator may signal the end of a strict zip.
        for (int i = 1; i < iterators.size(); i++) {
            JSIteratorHelper.IteratorRecord record = iterators.get(i);
            if (step(context, i, record)) {
                return differentLengths(context);
            }
            if (context.hasPendingException()) {
                return finish(context, context.getPendingException());
            }
        }
        state = State.DONE;
        return completed(context);
    }

    private JSValue next(JSContext context, JSValue receiver, JSValue[] args) {
        if (state == State.EXECUTING) {
            return context.throwTypeError("Generator is already running");
        }
        if (state == State.DONE || remaining == 0) {
            state = State.DONE;
            return completed(context);
        }
        state = State.EXECUTING;
        try {
            JSValue[] values = new JSValue[iterators.size()];
            for (int i = 0; i < values.length; i++) {
                JSIteratorHelper.IteratorRecord record = iterators.get(i);
                if (record != null) {
                    if (step(context, i, record)) {
                        values[i] = record.value();
                        continue;
                    }
                    if (context.hasPendingException()) {
                        return finish(context, context.getPendingException());
                    }
                    if ("shortest".equals(mode)) {
                        return finish(context, null);
                    }
                    if ("strict".equals(mode)) {
                        return finishStrict(context, i);
                    }
                }
                values[i] = padding != null && padding[i] != null ? padding[i] : JSUndefined.INSTANCE;
            }
            if (remaining == 0) {
                state = State.DONE;
                return completed(context);
            }
            JSValue row = buildZipResult(context, values);
            state = State.YIELD;
            return iteratorResult(context, row, false);
        } catch (RuntimeException e) {
            state = State.DONE;
            throw e;
        }
    }

    /**
     * Step one of the zipped iterators; one that is done or failed is removed from the zip.
     *
     * @return true with a value; false when done or failed, which a pending exception tells apart
     */
    private boolean step(JSContext context, int index, JSIteratorHelper.IteratorRecord record) {
        if (record.advance(context)) {
            return true;
        }
        iterators.set(index, null);
        remaining--;
        return false;
    }

    private static JSValue[] cacheKeyStrings(PropertyKey[] keys) {
        if (keys == null) {
            return null;
        }
        JSValue[] strings = new JSValue[keys.length];
        for (int i = 0; i < keys.length; i++) {
            if (!keys[i].isString()) {
                return null;
            }
            strings[i] = new JSString(keys[i].asString());
        }
        return strings;
    }

    /**
     * IteratorCloseAll(iterators, completion): close every iterator in reverse order. With a throw completion every
     * close is one after a throw; with a normal completion, the first close that fails becomes the completion, and the
     * closes after it are ones after a throw.
     *
     * @param error
     *            the throw completion's error, or null for a normal completion
     * @return the done result; the error, pending, when there is one
     */
    private static JSValue closeAll(JSContext context, List<JSIteratorHelper.IteratorRecord> records, JSValue error) {
        context.clearPendingException();
        for (int i = records.size() - 1; i >= 0; i--) {
            JSIteratorHelper.IteratorRecord record = records.get(i);
            if (record == null) {
                continue;
            }
            if (error == null) {
                if (!JSIteratorHelper.close(context, record.iterator())) {
                    error = context.takePendingException();
                }
            } else {
                context.setPendingException(error);
                record.closeAfterThrow(context);
                context.clearPendingException();
            }
        }
        if (error != null) {
            context.setPendingException(error);
            return error;
        }
        return completed(context);
    }

    /**
     * Get and validate the "mode" option. Returns "shortest", "longest", or "strict".
     */
    private static String getAndValidateMode(JSContext context, JSObject options) {
        JSValue modeValue = options.get(PropertyKey.fromString("mode"));
        if (context.hasPendingException()) {
            return null;
        }
        if (modeValue instanceof JSUndefined) {
            return "shortest";
        }
        // Must be a string primitive (not a String wrapper), no coercion
        if (!(modeValue instanceof JSString modeStr)) {
            return context.rejectTypeError("mode must be a string");
        }
        String mode = modeStr.value();
        if (!"shortest".equals(mode) && !"longest".equals(mode) && !"strict".equals(mode)) {
            return context.rejectTypeError("mode must be 'shortest', 'longest', or 'strict'");
        }
        return mode;
    }

    /**
     * GetOptionsObject(options) - ES2024 spec
     */
    private static JSObject getOptionsObject(JSContext context, JSValue options) {
        if (options instanceof JSUndefined) {
            JSObject nullProto = context.createJSObject();
            nullProto.setPrototype(null);
            return nullProto;
        }
        if (options instanceof JSObject obj) {
            return obj;
        }
        return context.rejectTypeError("options must be an object or undefined");
    }

    /**
     * GetIterator(object, sync) with the zip's own TypeError messages.
     *
     * @return the iterator record; null with an exception pending
     */
    private static JSIteratorHelper.IteratorRecord openIterable(JSContext context, JSObject source, String missing,
            String invalid) {
        JSValue method = source.get(PropertyKey.SYMBOL_ITERATOR);
        if (context.hasPendingException()) {
            return null;
        }
        if (!JSTypeChecking.isCallable(method)) {
            return context.rejectTypeError(missing);
        }
        JSValue result = callSafe(context, method, source);
        if (context.hasPendingException()) {
            return null;
        }
        return result instanceof JSObject iterator
                ? JSIteratorHelper.getIteratorDirect(context, iterator)
                : context.rejectTypeError(invalid);
    }

    static JSValue zipIterables(JSContext context, JSValue[] args, boolean keyed) {
        JSValue iterablesArg = JSValue.argumentOrUndefined(args, 0);
        JSValue optionsArg = JSValue.argumentOrUndefined(args, 1);

        // Step 1: If iterables is not an Object, throw a TypeError exception.
        if (!(iterablesArg instanceof JSObject iterablesObject)) {
            return context.throwTypeError("iterables is not an object");
        }

        // Step 2: GetOptionsObject
        JSObject options = getOptionsObject(context, optionsArg);
        if (options == null) {
            return context.getPendingException();
        }

        // Step 3-5: Get and validate mode
        String mode = getAndValidateMode(context, options);
        if (mode == null) {
            return context.getPendingException();
        }

        // Step 6-8: Handle padding for "longest" mode
        JSValue paddingOption = JSUndefined.INSTANCE;
        if ("longest".equals(mode)) {
            paddingOption = options.get(PropertyKey.fromString("padding"));
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
            if (!(paddingOption instanceof JSUndefined) && !(paddingOption instanceof JSObject)) {
                return context.throwTypeError("padding must be an object or undefined");
            }
        }

        if (keyed) {
            return zipProperties(context, iterablesObject, mode,
                    paddingOption instanceof JSObject object ? object : null);
        }
        return zipSequence(context, iterablesObject, mode, paddingOption);
    }

    private static JSValue zipProperties(JSContext context, JSObject object, String mode, JSObject paddingObject) {
        List<JSIteratorHelper.IteratorRecord> records = new ArrayList<>();
        try {
            List<PropertyKey> ownKeys = object.getOwnPropertyKeys();
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
            PropertyKey[] keys = new PropertyKey[ownKeys.size()];
            for (PropertyKey key : ownKeys) {
                boolean enumerable = object.isOwnPropertyEnumerable(key);
                if (context.hasPendingException()) {
                    return closeAll(context, records, context.getPendingException());
                }
                if (!enumerable) {
                    continue;
                }
                JSValue value = object.get(key);
                if (context.hasPendingException()) {
                    return closeAll(context, records, context.getPendingException());
                }
                if (!(value instanceof JSUndefined)) {
                    JSIteratorHelper.IteratorRecord record = getIteratorFlattenable(context, value,
                            "value is not an object");
                    if (record == null) {
                        return closeAll(context, records, context.getPendingException());
                    }
                    keys[records.size()] = key;
                    records.add(record);
                }
            }
            JSValue[] padding = null;
            if (paddingObject != null) {
                padding = new JSValue[records.size()];
                for (int i = 0; i < padding.length; i++) {
                    padding[i] = paddingObject.get(keys[i]);
                    if (context.hasPendingException()) {
                        return closeAll(context, records, context.getPendingException());
                    }
                }
            }
            if (records.size() != keys.length) {
                keys = Arrays.copyOf(keys, records.size());
            }
            return new IteratorZip(records, mode, padding, keys).create(context);
        } catch (JSVirtualMachineException e) {
            context.restoreVMException(e);
            return closeAll(context, records, context.getPendingException());
        }
    }

    private static JSValue zipSequence(JSContext context, JSObject iterable, String mode, JSValue paddingOption) {
        JSIteratorHelper.IteratorRecord input = openIterable(context, iterable, "iterables is not iterable",
                "iterator result is not an object");
        if (input == null) {
            return context.getPendingException();
        }
        List<JSIteratorHelper.IteratorRecord> records = new ArrayList<>();
        while (true) {
            if (!input.advance(context)) {
                if (context.hasPendingException()) {
                    return closeAll(context, records, context.getPendingException());
                }
                break;
            }
            JSIteratorHelper.IteratorRecord record = getIteratorFlattenable(context, input.value(),
                    "value is not an object");
            if (record == null) {
                records.add(0, input); // Close the input after the iterators it produced.
                return closeAll(context, records, context.getPendingException());
            }
            records.add(record);
        }

        JSValue[] padding = null;
        if (paddingOption instanceof JSObject object) {
            JSIteratorHelper.IteratorRecord pad = openIterable(context, object, "padding is not iterable",
                    "padding iterator is not an object");
            if (pad == null) {
                return closeAll(context, records, context.getPendingException());
            }
            padding = new JSValue[records.size()];
            int i = 0;
            for (; i < padding.length; i++) {
                if (!pad.advance(context)) {
                    if (context.hasPendingException()) {
                        return closeAll(context, records, context.getPendingException());
                    }
                    break;
                }
                padding[i] = pad.value();
            }
            if (i == padding.length && !JSIteratorHelper.close(context, pad.iterator())) {
                return closeAll(context, records, context.getPendingException());
            }
        }
        return new IteratorZip(records, mode, padding, null).create(context);
    }

    /**
     * Specialized zipKeyed result object that caches key strings for Object.keys(). It falls back automatically if the
     * object shape becomes non-trivial.
     */
    private static final class JSZipKeyedResultObject extends JSObject {
        private final JSValue[] cachedKeyStrings;
        private final PropertyKey[] expectedKeys;
        private boolean pristine;

        private JSZipKeyedResultObject(JSContext context, PropertyKey[] expectedKeys, JSValue[] cachedKeyStrings) {
            super(context);
            this.expectedKeys = expectedKeys;
            this.cachedKeyStrings = cachedKeyStrings;
            this.pristine = true;
        }

        @Override
        public boolean defineProperty(PropertyKey key, PropertyDescriptor descriptor) {
            pristine = false;
            return super.defineProperty(key, descriptor);
        }

        @Override
        public boolean delete(PropertyKey key, boolean throwOnFailure) {
            pristine = false;
            return super.delete(key, throwOnFailure);
        }

        @Override
        public boolean delete(String propertyName) {
            pristine = false;
            return super.delete(propertyName);
        }

        @Override
        public JSValue[] enumerableStringKeyValuesFastPath() {
            if (!pristine) {
                return null;
            }
            return cachedKeyStrings;
        }

        @Override
        public JSValue[] enumerableStringPropertyValuesFastPath() {
            if (!pristine) {
                return null;
            }
            return propertyValues.length == expectedKeys.length
                    ? propertyValues
                    : Arrays.copyOf(propertyValues, expectedKeys.length);
        }

        @Override
        public void set(int index, JSValue value) {
            pristine = false;
            super.set(index, value);
        }

        @Override
        public void set(PropertyKey key, JSValue value) {
            pristine = false;
            super.set(key, value);
        }

        @Override
        public void set(String propertyName, JSValue value) {
            pristine = false;
            super.set(propertyName, value);
        }

    }

    private enum State {
        DONE,
        EXECUTING,
        START,
        YIELD
    }
}
