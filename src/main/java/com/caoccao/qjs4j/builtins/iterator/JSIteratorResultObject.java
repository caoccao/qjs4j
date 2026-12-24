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

import java.util.List;

/** Iterator helper result with inline value and done properties until its first mutation. */
final class JSIteratorResultObject extends JSObject {
    private static final List<JSPropertyKey> ITERATOR_RESULT_KEY_LIST = List.of(JSPropertyKey.VALUE,
            JSPropertyKey.DONE);
    private static final JSPropertyKey[] ITERATOR_RESULT_KEYS = {JSPropertyKey.VALUE, JSPropertyKey.DONE};
    private JSValue doneValue;
    private boolean pristine;
    private JSValue valueValue;

    JSIteratorResultObject(JSContext context, JSValue valueValue, JSValue doneValue) {
        super(context);
        this.valueValue = valueValue;
        this.doneValue = doneValue;
        this.pristine = true;
    }

    @Override
    public void definePrivatePropertyDirect(JSPropertyKey key, JSPropertyDescriptor descriptor) {
        materialize();
        super.definePrivatePropertyDirect(key, descriptor);
    }

    @Override
    public boolean defineProperty(JSPropertyKey key, JSPropertyDescriptor descriptor) {
        materialize();
        return super.defineProperty(key, descriptor);
    }

    @Override
    public boolean delete(JSPropertyKey key, boolean throwOnFailure) {
        materialize();
        return super.delete(key, throwOnFailure);
    }

    @Override
    public boolean delete(String propertyName) {
        materialize();
        return super.delete(propertyName);
    }

    @Override
    public JSPropertyKey[] enumerableKeys() {
        if (pristine) {
            return ITERATOR_RESULT_KEYS.clone();
        }
        return super.enumerableKeys();
    }

    @Override
    public JSValue get(JSPropertyKey key) {
        JSValue value = pristineValue(key);
        return value != null ? value : super.get(key);
    }

    @Override
    public JSValue get(JSPropertyKey key, JSValue receiver) {
        JSValue value = pristineValue(key);
        return value != null ? value : super.get(key, receiver);
    }

    @Override
    protected JSPropertyDescriptor getOwnPropertyDescriptorRaw(JSPropertyKey key) {
        if (pristine) {
            JSValue value = pristineValue(key);
            return value == null ? null : JSPropertyDescriptor.defaultData(value);
        }
        return super.getOwnPropertyDescriptorRaw(key);
    }

    @Override
    public List<JSPropertyKey> getOwnPropertyKeys() {
        if (pristine) {
            return ITERATOR_RESULT_KEY_LIST;
        }
        return super.getOwnPropertyKeys();
    }

    @Override
    public boolean hasOwnProperty(JSPropertyKey key) {
        if (pristine && (JSPropertyKey.VALUE.equals(key) || JSPropertyKey.DONE.equals(key))) {
            return true;
        }
        return super.hasOwnProperty(key);
    }

    @Override
    public boolean hasOwnProperty(String propertyName) {
        if (pristine && ("value".equals(propertyName) || "done".equals(propertyName))) {
            return true;
        }
        return super.hasOwnProperty(propertyName);
    }

    private void materialize() {
        if (!pristine) {
            return;
        }
        initProperties(ITERATOR_RESULT_KEYS.clone(), new JSPropertyDescriptor[]{
                JSPropertyDescriptor.defaultData(valueValue), JSPropertyDescriptor.defaultData(doneValue)},
                new JSValue[]{valueValue, doneValue});
        pristine = false;
        valueValue = JSUndefined.INSTANCE;
        doneValue = JSUndefined.INSTANCE;
    }

    @Override
    public JSPropertyKey[] ownPropertyKeys() {
        if (pristine) {
            return ITERATOR_RESULT_KEYS.clone();
        }
        return super.ownPropertyKeys();
    }

    private JSValue pristineValue(JSPropertyKey key) {
        if (pristine) {
            if (JSPropertyKey.VALUE.equals(key)) {
                return valueValue;
            }
            if (JSPropertyKey.DONE.equals(key)) {
                return doneValue;
            }
        }
        return null;
    }

    @Override
    public void set(int index, JSValue value) {
        materialize();
        super.set(index, value);
    }

    @Override
    public void set(JSPropertyKey key, JSValue value) {
        materialize();
        super.set(key, value);
    }

    @Override
    public void set(String propertyName, JSValue value) {
        materialize();
        super.set(propertyName, value);
    }
}
