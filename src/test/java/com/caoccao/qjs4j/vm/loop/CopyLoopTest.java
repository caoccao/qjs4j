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
package com.caoccao.qjs4j.vm.loop;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.*;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

/** Loops that copy the properties of objects or list them. Compared with V8. */
public class CopyLoopTest extends BaseJavetTest {
    /** Run a counted loop, which is the first one in a function, and return its plan or null. */
    private ValueLoop plan(String source, String... arguments) {
        JSBytecodeFunction function = (JSBytecodeFunction) context.eval("(" + source + ")");
        JSValue[] values = new JSValue[arguments.length + 1];
        values[0] = JSNumber.of(5000);
        for (int i = 0; i < arguments.length; i++) {
            values[i + 1] = context.eval(arguments[i]);
        }
        function.call(context, JSUndefined.INSTANCE, values);
        return LoopPlans.find(function);
    }

    @Test
    public void testAssignmentsBeforeAndAfterACopy() {
        assertStringWithJavet("""
                const o = { x: 0, y: 0 }, kept = [];
                for (let i = 0; i < 2000; i++) {
                  o.x = i;
                  kept[i & 3] = { ...o };
                }
                JSON.stringify(kept)
                """, """
                const o = { x: 0, y: 0 }, p = o, kept = [];
                for (let i = 0; i < 2000; i++) {
                  p.x = i;
                  kept[i & 3] = { ...o, z: i };
                  p.y = i;
                }
                JSON.stringify(kept)
                """, """
                const o = { x: 0, y: 0 }, other = { x: 0 }, kept = [];
                for (let i = 0; i < 2000; i++) {
                  const copy = { ...o };
                  o.x = i;
                  other.x = -i;
                  kept[i & 3] = copy;
                }
                JSON.stringify([kept, other])
                """, """
                const o = { x: 0, y: 0 }, kept = [];
                for (let i = 0; i < 2000; i++) {
                  o.x = i;
                  kept[i & 3] = Object.values(o);
                  kept[4 + (i & 3)] = Object.entries(o);
                  kept[8 + (i & 3)] = Object.keys(o);
                }
                JSON.stringify(kept)
                """, """
                const a = { x: 0, y: 1 }, b = { x: 0, y: 1 }, kept = [];
                for (let i = 0; i < 2000; i++) {
                  a.x = i;
                  b.x = -1;
                  const { y, ...rest } = a;
                  kept[i & 3] = [{ ...a }, Object.values(a), Object.entries(a), rest];
                }
                JSON.stringify(kept)
                """, """
                const a = { x: 0, y: 1 }, kept = [];
                for (let i = 0; i < 2000; i++) {
                  const made = { x: 1 };
                  kept[4] = made;
                  if (i & 1) a.x = i;
                  made.x = 2;
                  kept[i & 3] = { ...a };
                }
                JSON.stringify(kept)
                """, """
                var shared = 0;
                const kept = [];
                for (let i = 0; i < 2000; i++) {
                  shared = i;
                  kept[i & 3] = ({ ...globalThis }).shared;
                }
                kept.join()
                """, """
                const o = { x: 1, y: 2 }, kept = [];
                for (let i = 0; i < 2000; i++) {
                  const copy = { ...o };
                  copy.x = i;
                  copy.z = -i;
                  kept[i & 3] = copy;
                }
                JSON.stringify([o, kept])
                """);
    }

    @Test
    public void testChangingSources() {
        assertStringWithJavet(
                """
                        const sources = [{ x: 1, y: 2 }, { y: 1, x: 2 }, { x: 1 }, { z: 1, x: 3 }, { w: 1, x: 4 }, { v: 1, x: 5 }], kept = [];
                        for (let i = 0; i < 3000; i++) {
                          kept[i % 6] = { a: i, ...sources[i % 6], x: i };
                        }
                        JSON.stringify(kept)
                        """,
                """
                        const o = { x: 1, y: 2 }, q = { y: 3, z: 4 }, kept = [];
                        for (let i = 0; i < 3000; i++) {
                          kept[i & 7] = { ...o, ...(i % 3 === 0 && q) };
                        }
                        JSON.stringify(kept)
                        """, """
                        const values = [undefined, { x: 1 }, null, 5, true, 7n, Symbol('s')], kept = [];
                        for (let i = 0; i < 3000; i++) {
                          kept[i % 7] = { ...values[(i + 1) % 7], y: i };
                        }
                        JSON.stringify(kept)
                        """, """
                        let calls = 0;
                        const plain = { x: 1, y: 2 }, kept = [];
                        const special = { get x() { return ++calls; }, y: 3 };
                        for (let i = 0; i < 3000; i++) {
                          const { y, ...rest } = i % 500 === 300 ? special : plain;
                          if (i & 1) kept[i & 7] = rest;
                        }
                        JSON.stringify([calls, kept])
                        """,
                """
                        const log = [];
                        let source = { x: 1, y: 2 }, last;
                        for (let i = 0; i < 3000; i++) {
                          if (i === 1000) source = new Proxy({ x: 5 }, { ownKeys(target) { log.push(i); return Reflect.ownKeys(target); } });
                          if (i === 1003) source = [1, 2];
                          if (i === 1006) source = 'ab';
                          if (i === 1009) source = Object.freeze({ x: 6, y: 7 });
                          last = { ...source, i };
                          if (i >= 999 && i <= 1010) log.push(JSON.stringify(last), Object.isFrozen(last));
                        }
                        log.join()
                        """,
                """
                        const source = { x: 1, y: 2 }, log = [];
                        for (let i = 0; i < 3000; i++) {
                          if (i === 1000) Object.defineProperty(source, 'x', { enumerable: false });
                          if (i === 1500) delete source.y;
                          if (i === 2000) source.added = i;
                          const copy = { ...source, i };
                          if (i % 500 === 1) log.push(JSON.stringify(copy), Object.keys(source));
                        }
                        log.join()
                        """);
    }

    @Test
    public void testDeletionFromACopy() {
        assertStringWithJavet("""
                const o = { x: 1, y: 2 }, kept = [];
                for (let i = 0; i < 2000; i++) {
                  const copy = { ...o, x: i };
                  delete copy.x;
                  kept[i & 3] = copy;
                }
                JSON.stringify(kept)
                """, """
                const o = { x: 1, y: 2 }, kept = [];
                for (let i = 0; i < 2000; i++) {
                  const copy = { z: i, ...o };
                  delete copy.y;
                  kept[i & 3] = [copy, copy.y, 'y' in copy, copy.z];
                }
                JSON.stringify(kept)
                """);
    }

    @Test
    public void testLists() {
        assertStringWithJavet("""
                const o = { b: 1, a: 'two', [Symbol('s')]: 3 };
                let keys = 0, values, entries;
                for (let i = 0; i < 2000; i++) {
                  keys += Object.keys(o).length;
                  values = Object.values(o);
                  entries = Object.entries(o);
                  values.push(i);
                }
                JSON.stringify([keys, values, entries])
                """, """
                const o = { b: 1, 7: 2, a: 3, 2: 4 };
                const kept = [];
                for (let i = 0; i < 2000; i++) {
                  const keys = Object.keys(o);
                  keys[0] = i;
                  kept[i & 3] = keys;
                }
                JSON.stringify([kept, Object.keys(o), Object.values(o), Object.entries(o)])
                """, """
                const objects = [{ x: 1 }, { y: 1, z: 2 }, [1, 2, 3], 'four', { get g() { return 5; } }];
                let s = '';
                for (let i = 0; i < 2000; i++) {
                  const o = objects[i % 5];
                  s = i % 5 + ':' + Object.keys(o) + Object.values(o) + s.slice(0, 50);
                }
                s
                """, """
                let s = 0;
                for (let i = 0; i < 2000; i++) {
                  for (const [key, value] of Object.entries({ a: i, b: 2 })) s = (s + key.length + value) | 0;
                }
                String(s)
                """);
    }

    @Test
    public void testNames() {
        // What a copy has can hide what the literal has, and the other way round.
        assertStringWithJavet("""
                const o = { x: 1, y: 2 }, kept = [];
                for (let i = 0; i < 2000; i++) {
                  const before = { x: i, z: i, ...o }, after = { ...o, x: i, z: i };
                  kept[i & 3] = [before.x, before.z, before.y, before.none, after.x, after.z, after.y, before, after];
                }
                JSON.stringify(kept)
                """, """
                const o = { x: 1, m() { return this.x; } }, kept = [];
                for (let i = 0; i < 2000; i++) {
                  const copy = { ...o, x: i };
                  kept[i & 3] = [copy.m(), copy.m === o.m, copy.none?.(), copy.hasOwnProperty('m')];
                }
                JSON.stringify(kept)
                """, """
                const o = JSON.parse('{ "__proto__": 1, "x": 2 }'), kept = [];
                for (let i = 0; i < 2000; i++) {
                  kept[i & 3] = { ...o, i };
                }
                [Object.keys(kept[0]), Object.getPrototypeOf(kept[0]) === Object.prototype, kept[0].__proto__].join()
                """,
                """
                        const kept = [];
                        Object.prototype.inherited = 1;
                        Object.defineProperty(Object.prototype, 'x', { set() { throw new Error('called'); }, configurable: true });
                        try {
                          const o = { x: 1, y: 2 };
                          for (let i = 0; i < 2000; i++) kept[i & 3] = { ...o, y: i };
                        } finally {
                          delete Object.prototype.inherited;
                          delete Object.prototype.x;
                        }
                        JSON.stringify(kept)
                        """);
    }

    @Test
    public void testNested() {
        assertStringWithJavet("""
                let state = { count: 0, list: [1], user: { name: 'a', age: 1 } };
                const first = state;
                for (let i = 0; i < 2000; i++) {
                  state = { ...state, count: state.count + 1, user: { ...state.user, age: i } };
                }
                JSON.stringify([first, state, first.list === state.list])
                """, """
                const a = { x: 1 }, b = { y: 2 }, kept = [];
                for (let i = 0; i < 2000; i++) {
                  kept[i & 3] = { ...{ ...a, i }, ...{ z: i, ...b }, ...{ x: i } };
                }
                JSON.stringify(kept)
                """, """
                const list = Array.from({ length: 600 }, (_, i) => ({ id: i, tag: 't' + (i & 3) }));
                JSON.stringify(list.map((o) => ({ ...o, id: -o.id })).filter((o) => o.id % 97 === 0))
                """, """
                const o = { x: 1, y: 2 };
                let copies = [];
                for (let i = 0; i < 2000; i++) {
                  const copy = i & 1 ? { ...o, i } : { i, ...o };
                  copies[i & 3] = copy;
                }
                JSON.stringify(copies)
                """);
    }

    @Test
    public void testPlans() {
        for (String source : new String[]{"""
                function (n, o) {
                  const kept = [];
                  for (let i = 0; i < n; i++) kept[i & 7] = { ...o };
                }
                """, """
                function (n, o) {
                  const kept = [];
                  for (let i = 0; i < n; i++) kept[i & 7] = { a: i, ...o, x: i };
                }
                """, """
                function (n, o, q) {
                  const kept = [];
                  for (let i = 0; i < n; i++) kept[i & 7] = { ...o, ...q, z: 1 };
                }
                """, """
                function (n, o) {
                  const kept = [];
                  for (let i = 0; i < n; i++) {
                    const { x, ...others } = o;
                    kept[i & 7] = others;
                  }
                }
                """}) {
            ValueLoop plan = plan(source, "({ x: 1, y: 2 })", "({ y: 3, z: 4 })");
            assertThat(plan).as(source).isInstanceOfSatisfying(GeneralValueLoop.class,
                    general -> assertThat(general.creations).hasSize(1).hasOnlyElementsOfType(CopyCreation.class));
            assertThat(plan.skip).as(source).isZero();
        }
        // The properties of a literal that nothing else needs only move from one list of registers to the other.
        assertThat(plan("""
                function (n) {
                  const kept = [];
                  for (let i = 0; i < n; i++) kept[i & 7] = { ...{ x: i, y: 2 }, z: 3 };
                }
                """)).isInstanceOfSatisfying(GeneralValueLoop.class,
                general -> assertThat(general.creations).hasSize(1).hasOnlyElementsOfType(LiteralCreation.class));
        for (String source : new String[]{"""
                function (n, o) {
                  let s = 0;
                  for (let i = 0; i < n; i++) s += Object.keys(o).length;
                }
                """, """
                function (n, o) {
                  let s = 0;
                  for (let i = 0; i < n; i++) s += Object.values(o).length;
                }
                """, """
                function (n, o) {
                  let s = 0;
                  for (let i = 0; i < n; i++) s += Object.entries(o).length;
                }
                """}) {
            ValueLoop plan = plan(source, "({ x: 1, y: 2 })");
            assertThat(Arrays.stream(plan.steps).map(ValueLoop.Step::opcode)).as(source).contains(ValueLoop.CALL,
                    ValueLoop.LENGTH);
            assertThat(plan.skip).as(source).isZero();
        }
    }

    @Test
    public void testRestPatterns() {
        assertStringWithJavet("""
                const o = { x: 1, y: 2, z: 3, [Symbol.iterator]: 4 }, kept = [];
                for (let i = 0; i < 2000; i++) {
                  const { x, ...rest } = o, { ...all } = o, { x: a, y: b, z: c, ...none } = o;
                  kept[i & 3] = [x, rest, all, a + b + c, none, Object.getOwnPropertySymbols(rest).length];
                }
                JSON.stringify(kept)
                """, """
                const o = { x: 1, y: 2 }, kept = [];
                for (let i = 0; i < 2000; i++) {
                  const { x = i, missing = i, ...rest } = i & 1 ? o : { y: i, z: i };
                  rest.y = -i;
                  kept[i & 3] = [x, missing, rest];
                }
                JSON.stringify(kept)
                """, """
                const o = { x: 1, y: 2, z: 3 }, kept = [];
                const omit = ({ x, ...rest }) => rest;
                for (let i = 0; i < 2000; i++) {
                  kept[i & 3] = omit(omit({ ...o, i }));
                }
                JSON.stringify(kept)
                """, """
                const o = { x: 1, y: 2, 5: 'five' }, kept = [];
                for (let i = 0; i < 2000; i++) {
                  const { ['x']: x, 5: five, ...rest } = o;
                  kept[i & 3] = [x, five, rest];
                }
                JSON.stringify(kept)
                """);
        assertErrorWithJavet("""
                let source = { x: 1 };
                for (let i = 0; i < 2000; i++) {
                  const { x, ...rest } = source;
                  if (i === 1500) source = null;
                }
                """);
    }
}
