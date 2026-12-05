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

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.function.JSNativeFunction;
import com.caoccao.qjs4j.core.property.PropertyDescriptor;
import com.caoccao.qjs4j.core.property.PropertyKey;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * How an object keeps its own properties: attributes in its shape, values in the object, and the getter and setter of
 * each accessor property beside them.
 */
public class JSObjectPropertyStorageTest extends BaseJavetTest {
    @Test
    public void testAccessorsSurviveCompaction() {
        assertStringWithJavet("""
                (() => {
                  let stored = 0;
                  const o = { get g() { return 7; } };
                  for (let i = 0; i < 10; i++) {
                    o['p' + i] = i;
                  }
                  Object.defineProperty(o, 's', { set(v) { stored = v; }, configurable: true });
                  for (let i = 0; i < 10; i++) {
                    delete o['p' + i];
                  }
                  o.s = 5;
                  return [o.g, stored, Object.getOwnPropertyNames(o)].join();
                })()""", """
                (() => {
                  const o = { a: 1 };
                  Object.defineProperty(o, 'a', { get() { return 'accessor'; }, configurable: true });
                  const asAccessor = o.a;
                  Object.defineProperty(o, 'a', { value: 'data', writable: true });
                  return asAccessor + ' ' + o.a + ' ' + JSON.stringify(Object.getOwnPropertyDescriptor(o, 'a'));
                })()""");
    }

    @Test
    public void testEnumerableKeysSkipNonEnumerableProperties() {
        // Named string keys only, then an index and a symbol among them, which take the ordered path.
        JSObject named = (JSObject) context.eval("Object.defineProperty({ a: 1, c: 3 }, 'b', { value: 2 })");
        assertThat(Arrays.stream(named.enumerableKeys()).map(PropertyKey::toPropertyString)).containsExactly("a", "c");
        JSObject mixed = (JSObject) context.eval("""
                Object.defineProperty({ 2: 'two', a: 1, [Symbol.iterator]: 3 }, 'b', { value: 2 })""");
        assertThat(Arrays.stream(mixed.enumerableKeys()).map(PropertyKey::toPropertyString)).containsExactly("2", "a",
                "Symbol(Symbol.iterator)");
    }

    @Test
    public void testInitPropertiesWithAccessor() {
        resetContext();
        JSObject object = context.createJSObject();
        JSNativeFunction getter = new JSNativeFunction(context, "get", 0, (ctx, thisArg, args) -> new JSString("got"));
        object.initProperties(new PropertyKey[]{PropertyKey.fromString("value"), PropertyKey.fromString("plain")},
                new PropertyDescriptor[]{
                        PropertyDescriptor.accessorDescriptor(getter, null, PropertyDescriptor.AccessorState.All),
                        PropertyDescriptor.defaultData(new JSString("data"))},
                new JSValue[]{JSUndefined.INSTANCE, new JSString("data")});
        assertThat(object.get(PropertyKey.fromString("value")).toJavaObject()).isEqualTo("got");
        assertThat(object.get(PropertyKey.fromString("plain")).toJavaObject()).isEqualTo("data");
        assertThat(object.getOwnPropertyDescriptor(PropertyKey.fromString("value")).getGetter()).isSameAs(getter);
    }
}
