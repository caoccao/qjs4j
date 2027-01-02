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
package com.caoccao.qjs4j.core.property;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPropertyKey;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The lists of properties that shapes keep, and the built-ins and loops that use them. */
public class EnumerablePropertiesTest extends BaseJavetTest {
    private EnumerableProperties list(String source) {
        return ((JSObject) context.eval("(" + source + ")")).getPlainShape().getEnumerableProperties();
    }

    @Test
    public void testChanges() {
        JSObject object = (JSObject) context
                .eval("Object.fromEntries(Array.from({ length: 65 }, (_, i) => ['k' + i, i]))");
        JSShape shape = object.getPlainShape();
        // Most objects like this one are only enumerated once.
        assertThat(shape.getEnumerableProperties()).isNotSameAs(shape.getEnumerableProperties());
        EnumerableProperties first = shape.getEnumerableProperties();
        assertThat(shape.getEnumerableProperties()).isSameAs(first);
        assertThat(first.getNames()).hasSize(65);
        assertThat(first.readDataProperty(object, 3)).hasToString("3");
        object.set("added", object);
        assertThat(object.getPlainShape()).isSameAs(shape);
        assertThat(first.readDataProperty(object, 3)).isNull();
        assertThat(shape.getEnumerableProperties().getNameCount()).isEqualTo(66);
        object.delete("k0");
        assertThat(shape.getEnumerableProperties().getNames()).hasSize(65).doesNotContain(first.getNames()[0]);
    }

    @Test
    public void testForIn() {
        assertStringWithJavet("""
                const o = { b: 1, 3: 2, a: 3, 1: 4 }, log = [];
                for (let i = 0; i < 3; i++) for (const key in o) log.push(key);
                log.join()
                """, """
                const o = { a: 1, b: 2, c: 3, d: 4 }, log = [];
                for (const key in o) {
                  log.push(key);
                  if (key === 'a') delete o.c;
                  if (key === 'b') o.e = 5;
                }
                log.join()
                """, """
                const o = { a: 1, b: 2, c: 3 }, log = [];
                for (const key in o) log.push(key);
                Object.defineProperty(o, 'b', { enumerable: false });
                for (const key in o) log.push(key);
                log.join()
                """,
                """
                        const parent = { p: 1, a: 2 }, o = Object.create(parent, { a: { value: 1 }, b: { value: 2, enumerable: true } });
                        const log = [];
                        for (const key in o) log.push(key);
                        class Point { x = 1; #hidden = 2; method() { return this.#hidden; } }
                        for (const key in new Point()) log.push(key);
                        Object.prototype.inherited = 1;
                        for (const key in { own: 1 }) log.push(key);
                        delete Object.prototype.inherited;
                        for (const key in { own: 1 }) log.push(key);
                        log.join()
                        """,
                """
                        const log = [];
                        for (const value of [[4, 5], 'ab', 7, null, undefined, new Proxy({ x: 1 }, {}), Object.create(new Proxy({ y: 1 }, {}))]) {
                          for (const key in value) log.push(key);
                          log.push('|');
                        }
                        log.join()
                        """);
    }

    @Test
    public void testLists() {
        assertStringWithJavet(
                """
                        const o = { b: 1, a: undefined, c: () => 1, 2: 'two', d: { e: [1] } };
                        const names = Object.keys(o);
                        names.push('x');
                        names[0] = 'y';
                        [Object.keys(o), names, JSON.stringify(o), JSON.stringify(o, ['a', 'b']), JSON.stringify(o, null, 1)].join('|')
                        """,
                """
                        let calls = 0;
                        const o = { a: 1, get b() { calls++; delete o.c; return 2; }, c: 3, d: 4 };
                        const log = [Object.keys(o).join(), calls];
                        log.push(Object.entries(o).join(), calls, Object.values(o).join(), calls, JSON.stringify(o));
                        log.join('|')
                        """, """
                        const o = { a: 1, b: { toJSON() { delete o.c; o.d = 5; return 2; } }, c: 3, d: 4 };
                        [JSON.stringify(o), JSON.stringify(o)].join('|')
                        """,
                """
                        [Object.keys({}), Object.values({}), Object.entries({}), Object.keys([]), Object.keys('ab'), Object.entries([7])].map((list) => JSON.stringify(list)).join('|')
                        """);
    }

    @Test
    public void testOrder() {
        EnumerableProperties properties = list(
                "{ b: 1, [Symbol.iterator]: 2, get 10() { return 3; }, a: 4, get 9() { return 5; }, [Symbol.toStringTag]: 6, get c() { return 7; } }");
        assertThat(properties.getKeys()).extracting(JSPropertyKey::toPropertyString).containsExactly("9", "10", "b",
                "a", "c", JSPropertyKey.SYMBOL_ITERATOR.toPropertyString(),
                JSPropertyKey.SYMBOL_TO_STRING_TAG.toPropertyString());
        assertThat(properties.getNames()).extracting(Object::toString).containsExactly("9", "10", "b", "a", "c");
        assertThat(properties.getOffsets()).containsExactly(4, 2, 0, 3, 6, 1, 5);
        assertThat(properties.hasAccessors()).isTrue();
        EnumerableProperties hidden = list("Object.defineProperty({ a: 1, b: 2, c: 3 }, 'a', { enumerable: false })");
        assertThat(hidden.getOffsets()).containsExactly(1, 2);
        assertThat(hidden.hasAccessors()).isFalse();
        assertThat(list("{}").getNames()).isEmpty();
        assertThat(list("new (class { #x = 1; y = 2; })()").getNames()).extracting(Object::toString)
                .containsExactly("y");
    }

    @Test
    public void testReadDataProperty() {
        JSObject object = (JSObject) context
                .eval("""
                        Object.defineProperty({ b: 1, get c() { throw new Error('getter'); } }, 5, { value: 2, enumerable: true })""");
        EnumerableProperties properties = object.getPlainShape().getEnumerableProperties();
        assertThat(properties.readDataProperty(object, 0)).hasToString("2");
        assertThat(properties.readDataProperty(object, 2)).isNull();
        assertThat(context.hasPendingException()).isFalse();
        object.set("b", object);
        assertThat(properties.readDataProperty(object, 1)).isSameAs(object);
        object.delete("b");
        assertThat(properties.readDataProperty(object, 1)).isNull();
    }
}
