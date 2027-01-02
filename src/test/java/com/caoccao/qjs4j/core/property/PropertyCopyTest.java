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
import com.caoccao.qjs4j.core.JSValue;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Copies of all properties of an object, whose shape remembers the way to do that from the second one on. */
public class PropertyCopyTest extends BaseJavetTest {
    private JSShape shape(String source) {
        return ((JSObject) context.eval("(" + source + ")")).getPlainShape();
    }

    @Test
    public void testAssignmentIntoOtherKindsOfTargets() {
        assertStringWithJavet(
                """
                        const log = [], source = { x: 1, y: 2 };
                        const targets = [
                          () => ({}), () => ({ y: 0, z: 0 }), () => Object.create(null), () => Object.create({ x: 5 }), () => [],
                          () => Object.preventExtensions({ x: 0 }), () => Object.seal({ x: 0, y: 0 }), () => Object.freeze({ x: 0 }),
                          () => Object.defineProperty({}, 'y', { value: 0, configurable: true }),
                          () => ({ set x(value) { log.push('own ' + value); } }),
                          () => Object.create({ set y(value) { log.push('inherited ' + value); } }),
                          () => Object.create(Object.defineProperty({}, 'x', { value: 0 })),
                          () => Object.defineProperty({}, 'x', { value: 0, writable: true }), () => () => 1,
                        ];
                        for (const target of targets) {
                          for (let i = 0; i < 4; i++) {
                            try {
                              const result = Object.assign(target(), source);
                              log.push(Object.entries(result), Object.getOwnPropertyNames(result).includes('x'));
                            } catch (error) {
                              log.push(error.message);
                            }
                          }
                        }
                        log.join('|')
                        """,
                """
                        // What one kind of target allows says nothing about another one.
                        const log = [], source = { x: 1, y: 2 };
                        for (let round = 0; round < 4; round++) {
                          for (const prototype of [null, Object.prototype, { set x(value) { log.push(value); } }, null]) {
                            for (let i = 0; i < 3; i++) log.push(Object.keys(Object.assign(Object.create(prototype), source)));
                          }
                        }
                        log.join('|')
                        """,
                """
                        const log = [], source = { x: 1, y: 2 };
                        for (let i = 0; i < 12; i++) {
                          if (i === 4) Object.defineProperty(Object.prototype, 'x', { set(value) { log.push('set ' + value); }, configurable: true });
                          if (i === 8) delete Object.prototype.x;
                          log.push(JSON.stringify(Object.assign({}, source)), JSON.stringify({ ...source }));
                        }
                        log.join('|')
                        """,
                """
                        const log = [];
                        for (let i = 0; i < 5; i++) {
                          const target = { a: 1 };
                          log.push(JSON.stringify(Object.assign(target, { b: 2 }, null, { a: 3, c: i }, 'xy', undefined, { b: 4 })));
                        }
                        log.join('|')
                        """,
                """
                        const source = JSON.parse('{ "__proto__": { "x": 1 }, "y": 2 }'), log = [];
                        for (let i = 0; i < 5; i++) {
                          const target = Object.assign({}, source);
                          log.push(target.x, Object.keys(target), Object.keys({ ...source }));
                        }
                        log.join('|')
                        """);
    }

    @Test
    public void testDescription() {
        JSShape source = shape("{ x: 1, y: 2 }");
        JSShape root = context.getRootShape();
        // Most shapes only have one copy.
        assertThat(source.findCopy(root, null, false, null)).isNull();
        PropertyCopy copy = source.findCopy(root, null, false, null);
        assertThat(copy.isWhole()).isTrue();
        assertThat(copy.shape()).isSameAs(source);
        assertThat(source.findCopy(root, null, false, null)).isSameAs(copy);
        PropertyCopy rest = source.findCopy(root, shape("{ x: 0 }"), false, null);
        assertThat(rest.isWhole()).isFalse();
        assertThat(rest.shape()).isSameAs(shape("{ y: 0 }"));
        PropertyCopy added = source.findCopy(shape("{ y: 0, z: 0 }"), null, false, null);
        assertThat(added.shape()).isSameAs(shape("{ y: 0, z: 0, x: 0 }"));
        JSValue[] values = new JSValue[]{context.eval("0"), context.eval("3"), null};
        added.transfer(new JSValue[]{context.eval("1"), context.eval("2")}, values);
        assertThat(values).extracting(JSValue::toString).containsExactly("2", "3", "1");
    }

    @Test
    public void testDescriptionNeedsSharedShapes() {
        JSShape root = context.getRootShape();
        for (String object : new String[]{"{ get x() { return 1; } }",
                "Object.defineProperty({}, 1, { value: 1, enumerable: true })",
                "Object.fromEntries(Array.from({ length: 65 }, (_, i) => ['k' + i, i]))"}) {
            JSShape source = shape(object);
            source.findCopy(root, null, false, null);
            assertThat(source.findCopy(root, null, false, null)).as(object).isNull();
        }
        JSShape source = shape("{ x: 1 }");
        source.findCopy(root, null, false, null);
        assertThat(source.findCopy(shape("{ get x() { return 1; } }"), null, false, null)).isNull();
        assertThat(source.findCopy(shape("Object.freeze({ y: 1 })"), null, false, null)).isNull();
    }

    @Test
    public void testLargeObjects() {
        assertStringWithJavet(
                """
                        const large = {}, log = [];
                        for (let i = 0; i < 100; i++) large['k' + i] = i;
                        for (let i = 0; i < 4; i++) {
                          const copy = { ...large };
                          copy.k3 = 'changed';
                          delete copy.k5;
                          copy.added = i;
                          log.push(Object.keys(copy).length, copy.k99, large.k3, large.k5, large.added, Object.keys(copy).at(-1));
                        }
                        delete large.k7;
                        log.push(Object.keys({ ...large }).length, 'k7' in { ...large }, Object.keys({ a: 1, ...large, b: 2 }).length);
                        const { k0, k1, none, ...rest } = large;
                        log.push(Object.keys(rest).length, 'k0' in rest, 'k1' in rest, rest.k99, Object.keys(rest)[0]);
                        for (let i = 0; i < 3; i++) {
                          const assigned = Object.assign({}, large), bare = Object.assign(Object.create(null), large);
                          assigned.k50 = 'changed';
                          log.push(Object.keys(assigned).length, assigned.k50, large.k50, Object.getPrototypeOf(bare));
                        }
                        Object.defineProperty(large, 'k60', { writable: false, configurable: true });
                        Object.defineProperty(large, 'k61', { get() { return 'getter ' + Object.keys(this).length; }, enumerable: true });
                        for (let i = 0; i < 3; i++) {
                          const copy = i === 1 ? Object.assign({}, large) : { ...large };
                          copy.k60 = 'writable';
                          log.push(copy.k60, copy.k61, JSON.stringify(Object.getOwnPropertyDescriptor(copy, 'k61')));
                        }
                        delete large.k61;
                        const intact = { ...large };
                        Object.defineProperty(intact, 'k60', { writable: false });
                        for (let i = 0; i < 3; i++) {
                          const copy = { ...intact };
                          copy.k60 = i;
                          log.push(copy.k60, JSON.stringify(Object.getOwnPropertyDescriptor(copy, 'k60')));
                        }
                        const plain = { ...large };
                        plain.k60 = 'writable';
                        log.push(plain.k60, Object.isFrozen({ ...Object.freeze({ ...large }) }));
                        const called = [];
                        Object.assign(Object.create({ set k42(value) { called.push(value); } }), large);
                        log.push(called);
                        Object.defineProperty(large, 'k9', { enumerable: false });
                        log.push('k9' in { ...large }, 'k9' in large);
                        log.join()
                        """);
    }

    @Test
    public void testLiteralsWithOtherProperties() {
        assertStringWithJavet("""
                const log = [], source = { x: 1, y: 2 };
                for (let i = 0; i < 4; i++) {
                  const literal = { get x() { return 'getter'; }, set y(value) { log.push(value); }, ...source };
                  log.push(JSON.stringify(Object.getOwnPropertyDescriptors(literal)));
                  log.push(JSON.stringify({ y: 0, a: 0, ...source, b: i }));
                  log.push(JSON.stringify({ 1: 'one', ...source, ...{ 0: 'zero', x: 3 } }));
                }
                log.join('|')
                """);
    }

    @Test
    public void testSharedShapeOfCopies() {
        assertThat(shape("{ ...{ x: 1, y: 2 } }")).isSameAs(shape("{ x: 3, y: 4 }"));
        // An object with too many properties to share its shape has copies that do not share theirs.
        context.eval("var large = Object.fromEntries(Array.from({ length: 65 }, (_, i) => ['k' + i, i]));");
        JSShape large = shape("large");
        JSShape copy = shape("{ ...large }");
        assertThat(copy.isShared()).isFalse();
        assertThat(copy).isNotSameAs(large);
        assertThat(copy.getPropertyKeys()).containsExactly(large.getPropertyKeys());
        // The copies of one that has become small share a shape again.
        context.eval("""
                var shrunk = { a: 1, b: 2 };
                for (let i = 0; i < 70; i++) shrunk['t' + i] = i;
                for (let i = 0; i < 70; i++) delete shrunk['t' + i];
                """);
        assertThat(shape("shrunk").isShared()).isFalse();
        for (int i = 0; i < 3; i++) {
            assertThat(shape("{ ...shrunk }")).isSameAs(shape("{ a: 1, b: 2 }"));
            assertThat(shape("Object.assign({}, shrunk)")).isSameAs(shape("{ a: 1, b: 2 }"));
        }
    }
}
