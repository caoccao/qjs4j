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
import com.caoccao.qjs4j.core.property.PropertyDescriptor;
import com.caoccao.qjs4j.core.property.PropertyKey;
import java.util.List;

/** Iterator helper result with inline value and done properties until its first mutation. */
final class JSIteratorResultObject extends JSObject {
    private static final List<PropertyKey> ITERATOR_RESULT_KEY_LIST = List.of(PropertyKey.VALUE, PropertyKey.DONE);
    private static final PropertyKey[] ITERATOR_RESULT_KEYS = {PropertyKey.VALUE, PropertyKey.DONE};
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
    public boolean defineProperty(PropertyKey key, PropertyDescriptor descriptor) {
        materialize();
        return super.defineProperty(key, descriptor);
    }

    @Override
    public boolean delete(PropertyKey key, boolean throwOnFailure) {
        materialize();
        return super.delete(key, throwOnFailure);
    }

    @Override
    public boolean delete(String propertyName) {
        materialize();
        return super.delete(propertyName);
    }

    @Override
    public PropertyKey[] enumerableKeys() {
        if (pristine) {
            return ITERATOR_RESULT_KEYS.clone();
        }
        return super.enumerableKeys();
    }

    @Override
    public JSValue get(PropertyKey key) {
        JSValue value = pristineValue(key);
        return value != null ? value : super.get(key);
    }

    @Override
    public JSValue get(PropertyKey key, JSValue receiver) {
        JSValue value = pristineValue(key);
        return value != null ? value : super.get(key, receiver);
    }

    @Override
    protected PropertyDescriptor getOwnPropertyDescriptorRaw(PropertyKey key) {
        if (pristine) {
            JSValue value = pristineValue(key);
            return value == null ? null : PropertyDescriptor.defaultData(value);
        }
        return super.getOwnPropertyDescriptorRaw(key);
    }

    @Override
    public List<PropertyKey> getOwnPropertyKeys() {
        if (pristine) {
            return ITERATOR_RESULT_KEY_LIST;
        }
        return super.getOwnPropertyKeys();
    }

    @Override
    public boolean hasOwnProperty(PropertyKey key) {
        if (pristine && (PropertyKey.VALUE.equals(key) || PropertyKey.DONE.equals(key))) {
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
        initProperties(ITERATOR_RESULT_KEYS.clone(), new PropertyDescriptor[]{
                PropertyDescriptor.defaultData(valueValue), PropertyDescriptor.defaultData(doneValue)},
                new JSValue[]{valueValue, doneValue});
        pristine = false;
        valueValue = JSUndefined.INSTANCE;
        doneValue = JSUndefined.INSTANCE;
    }

    @Override
    public PropertyKey[] ownPropertyKeys() {
        if (pristine) {
            return ITERATOR_RESULT_KEYS.clone();
        }
        return super.ownPropertyKeys();
    }

    private JSValue pristineValue(PropertyKey key) {
        if (pristine) {
            if (PropertyKey.VALUE.equals(key)) {
                return valueValue;
            }
            if (PropertyKey.DONE.equals(key)) {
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
    public void set(PropertyKey key, JSValue value) {
        materialize();
        super.set(key, value);
    }

    @Override
    public void set(String propertyName, JSValue value) {
        materialize();
        super.set(propertyName, value);
    }
}
