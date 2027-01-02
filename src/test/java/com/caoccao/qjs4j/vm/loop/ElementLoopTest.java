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
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSRuntime;
import com.caoccao.qjs4j.core.JSRuntimeOptions;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Hot loops over elements that can be missing, those of plain objects, and arguments objects. The plan of such a loop
 * reads a missing element as undefined without the interpreter. Compared with V8.
 */
public class ElementLoopTest extends BaseJavetTest {
    /** Compare scripts with V8, and make sure that a plan of their function {@code run} has completed batches. */
    private void assertNests(String... scripts) {
        assertStringWithJavet(scripts);
        for (String script : scripts) {
            // Only generated code runs a plan for a loop with others inside.
            LoopPlans.requireNest(createCompilingRuntime(), script);
        }
    }

    /** Compare scripts with V8, and with the interpreter when it leaves the loops to plans. */
    private void assertPlans(String... scripts) {
        assertStringWithJavet(scripts);
        for (String script : scripts) {
            try (JSRuntime runtime = createRuntime(); JSContext context = runtime.createContext()) {
                LoopPlans.runWithPlans(context, script);
            }
        }
    }

    @Override
    protected JSRuntime createRuntime() {
        return createCompilingRuntime();
    }

    /** Two names can mean one object, and a copy must not see a store that comes after it. */
    @Test
    public void testAliases() {
        assertPlans("""
                const run = (n) => {
                  const o = { 0: 1, 1: 2, x: 3 }, list = [o, { 1: 5 }, o], keep = [];
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const p = list[i % 3];
                    o[i & 3] = i;
                    s = (s * 3 + (p[1] ?? 7) + (2 in p ? 1 : 2)) | 0;
                    const copy = { ...p, y: i };
                    p[5] = i & 7;
                    s = (s * 3 + Object.keys(p).length + (copy[5] ?? 9)) | 0;
                    keep[i & 3] = copy;
                  }
                  return s + JSON.stringify(list) + JSON.stringify(keep);
                };
                run(5000)
                """, """
                const run = (n) => {
                  const top = {}, middle = Object.create(top), list = [middle, {}, middle];
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    if (i % 50 === 0) delete top[3];
                    top[i % 50 === 9 ? 3 : 4] = i;
                    s = (s * 3 + (list[i % 3][3] ?? 1) + (3 in middle ? 5 : 6)) | 0;
                  }
                  return s + JSON.stringify(top);
                };
                run(5000)
                """);
    }

    /** The object of a function for its arguments does not exist if the plan knows what becomes of it. */
    @Test
    public void testArguments() {
        String script = """
                const slice = Array.prototype.slice;
                function rest() { return slice.call(arguments, 1); }
                function last() { return slice.call(arguments, -2, 5); }
                function all() { return [...arguments, arguments.length]; }
                function sum() { let t = 0; for (const x of arguments) t += x; const [a, b = 4] = arguments; return t * b - a; }
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const r = rest(i, 2, i & 3), l = last(i & 7, 3, 4);
                    s = (s * 3 + r.length + r[1] + l[0] * 5 + l[1] + all(i, 1)[2] + sum(i & 7) + sum(1, i & 3)) | 0;
                  }
                  return s;
                };
                String(run(5000))
                """;
        assertStringWithJavet(script);
        try (JSRuntime runtime = createRuntime(); JSContext context = runtime.createContext()) {
            LoopPlans.runWithPlans(context, script);
            // All of the functions are a part of the plan, and so are their loops.
            assertThat(LoopPlans.findLast((JSBytecodeFunction) context.eval("run"))).isNotNull();
        }
        assertPlans(
                """
                        function last(a, b) { b = 9; const r = Array.prototype.slice.call(arguments, -2, 5); r.push(a); return r; }
                        const run = (n) => {
                          let s = 0;
                          for (let i = 0; i < n; i++) s = (s * 3 + last(i & 7, 3, 4)[0] + last(1, i)[1] * 5) | 0;
                          return s;
                        };
                        String(run(5000))
                        """,
                """
                        function rest() { return Array.prototype.slice.call(arguments, 1); }
                        const run = (n) => {
                          const slice = Array.prototype.slice, log = [];
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            if (i === 3000) Array.prototype.slice = function (from) { return [this.length, from, 7]; };
                            if (i === 4000) Array.prototype.slice = slice;
                            s = (s * 3 + rest(i, 1)[0]) | 0;
                          }
                          return s;
                        };
                        String(run(5000))
                        """);
    }

    /** A built-in leaves out the holes of an array, and the elements that its callback has removed. */
    @Test
    public void testCallbacks() {
        assertNests("""
                const run = (n) => {
                  const a = [, 1, , 2, , 5], b = ['x', , 'y'];
                  let s = 0, t = '';
                  for (let i = 0; i < n; i++) {
                    a.forEach((x, k) => { s = (s * 3 + x + k) | 0; });
                    s = (s + a.reduce((x, y) => x * 2 + y, i & 3) + a.filter((x) => x !== 2).length) | 0;
                    if (a.some((x) => x === undefined)) s += 1000;
                    if (!a.every((x) => x !== undefined)) s += 1000;
                    if (i % 1000 === 0) b.forEach((x) => { t += x; });
                  }
                  return s + t;
                };
                run(5000)
                """,
                """
                        const run = (n) => {
                          const a = [1, , 3];
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            s = (s * 3 + a.findIndex((x) => x === undefined) + (a.find((x) => x !== 1) === undefined ? 2 : 3)) | 0;
                            s = (s + a.findLastIndex((x) => x === undefined)) | 0;
                          }
                          return s;
                        };
                        String(run(5000))
                        """);
        assertPlans("""
                const run = (n) => {
                  const a = [1, 2, 3, 4, 5];
                  let s = 0, missing = 0;
                  for (let i = 0; i < n; i++) {
                    a.push(i & 7);
                    a.forEach((x, k) => { if (x === undefined) missing++; if (k === 1) a.pop(); s = (s * 3 + k) | 0; });
                    if (a.find((x, k) => { if (k === 0) a.length = 4; return x === undefined; }) === undefined) s++;
                    a[4] = 5;
                  }
                  return [s, missing, a].join();
                };
                run(5000)
                """, """
                const run = (n) => {
                  const a = [1, , 3];
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const b = a.map((x) => x + i);
                    s = (s * 3 + b.length + b[0] + (1 in b ? 100 : 0)) | 0;
                  }
                  return s;
                };
                String(run(5000))
                """);
    }

    /** A hole reads as undefined, as long as nothing that the array inherits from has an element. */
    @Test
    public void testHoles() {
        assertNests("""
                const run = (n) => {
                  const a = [1, , 3, , 5], seen = [], grid = [[1, , 2], [, 3]];
                  a[9] = 1;
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    for (const x of a) s = (s * 3 + (x ?? 7)) | 0;
                    const [p, q = 4, , r] = a;
                    s = (s + p + q + (r === undefined ? 1 : 2) + (a[i % 12] ? 5 : 6) + (grid[i & 1][i % 3] ?? 8)) | 0;
                    if ((i % 13) in a) s++;
                    const k = (i * 7) & 31;
                    if (!seen[k]) { seen[k] = true; s += k; }
                    if (i % 64 === 63) seen.length = i & 3;
                  }
                  return s + ':' + seen.length + Object.keys(seen);
                };
                run(5000)
                """);
        assertPlans("""
                const run = (n) => {
                  const a = [1, , 3];
                  let s = 0;
                  try {
                    for (let i = 0; i < n; i++) {
                      if (i === 3000) Array.prototype[1] = 50;
                      if (i === 3500) delete Array.prototype[1];
                      if (i === 4000) Object.prototype[1] = 60;
                      if (i === 4500) { delete Object.prototype[1]; Object.setPrototypeOf(a, [0, 70]); }
                      for (const x of a) s = (s * 3 + (x ?? 7)) | 0;
                      s = (s + (a[i % 3] ?? 9) + (1 in a ? 1 : 2)) | 0;
                    }
                  } finally { delete Array.prototype[1]; delete Object.prototype[1]; Array.prototype.length = 0; }
                  return s;
                };
                String(run(5000))
                """);
    }

    /**
     * A loop reads the holes of its source ahead. They stay undefined only until something that the source inherits
     * from gets the element.
     */
    @Test
    public void testHolesReadAhead() {
        assertPlans("""
                const run = (n) => {
                  const a = [], top = Object.setPrototypeOf({}, Array.prototype);
                  for (let i = 0; i < n; i++) if (i % 3) a[i] = 1;
                  a.length = n;
                  Object.setPrototypeOf(a, top);
                  let s = 0, i = 0;
                  for (const x of a) { if (i === 1501) top[1503] = 7; s = (s * 3 + (x ?? 5)) | 0; i++; }
                  return String(s);
                };
                run(5000)
                """, """
                const run = (n) => {
                  const a = [], top = Object.setPrototypeOf([], Array.prototype);
                  for (let i = 0; i < n; i++) if (i % 3) a[i] = 1;
                  a.length = n;
                  Object.setPrototypeOf(a, top);
                  let s = 0, i = 0;
                  for (const x of a) { if (i < 40) top.push(i); s = (s * 3 + (x ?? 5)) | 0; i++; }
                  return String(s);
                };
                run(5000)
                """,
                """
                        const run = (n) => {
                          const a = [], out = [];
                          for (let i = 0; i < n; i++) if (i % 3) a[i] = 1;
                          a.length = n;
                          let s = 0;
                          try {
                            for (const x of a.values()) { s = (s * 3 + (x ?? 5)) | 0; (out.length === 2000 ? Object.prototype : out)[out.length + 4] = s; out.length++; }
                          } finally { delete Object.prototype[2004]; }
                          return s + out.join();
                        };
                        run(5000)
                        """);
    }

    /** Elements of plain objects, whose indices can come and go. */
    @Test
    public void testPlainObjects() {
        assertNests(
                """
                        const run = (n) => {
                          const table = { 1: 5, 2: 'six', 3: 7 }, count = {}, memo = {};
                          const square = (x) => memo[x] ?? (memo[x] = x * x);
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            const k = (i * 7) & 15, pair = { 0: i, 1: k, name: 'p' };
                            count[k] = (count[k] || 0) + 1;
                            s = (s * 3 + (typeof table[i & 3] === 'string' ? 4 : table[i & 3] ?? 1) + square(i & 31) + pair[0] + pair[1]) | 0;
                            if (k in table) s++;
                            if (Object.hasOwn(table, i & 7)) s += 2;
                            for (const key in table) s = (s + key.length + (typeof table[key] === 'number' ? 1 : 2)) | 0;
                          }
                          return s + JSON.stringify(count) + JSON.stringify(memo);
                        };
                        run(5000)
                        """);
        assertPlans(
                """
                        const run = (n) => {
                          const o = { 0: 0, 1: 1, 2: 2 };
                          let s = 0, gets = 0;
                          for (let i = 0; i < n; i++) {
                            if (i === 2000) Object.defineProperty(o, 1, { get() { gets++; return 5; }, set(v) { gets += v & 1; }, configurable: true });
                            if (i === 3000) Object.defineProperty(o, 1, { value: 1, writable: true, enumerable: true });
                            if (i === 4000) Object.freeze(o);
                            o[i % 4] = i;
                            s = (s * 3 + (o[1] ?? 8)) | 0;
                          }
                          return [s, gets, JSON.stringify(o)].join();
                        };
                        run(5000)
                        """);
    }

    /** A plan looks at the prototypes of a receiver, but not at those of a proxy. */
    @Test
    public void testProxies() {
        assertPlans(
                """
                        const run = (n) => {
                          const log = [], list = [[1, 2], new Proxy({}, { getPrototypeOf() { log.push('trap'); return null; }, get() { return 5; } })];
                          const all = Array.from({ length: n }, () => ({}));
                          let s = 0;
                          for (let i = 0; i < n; i++) { all[i][0] = 1; s += list[i % 50 === 49 ? 1 : 0][i & 1]; }
                          return s + log.join();
                        };
                        run(3000)
                        """);
    }

    /** A store comes before the next question which elements an object has. */
    @Test
    public void testStoresBeforeTests() {
        assertPlans("""
                const run = (n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const o = { x: 1 };
                    if (i % 50 === 7) o[3] = 1;
                    for (const k in o) s++;
                  }
                  return String(s);
                };
                run(20000)
                """, """
                const run = (n) => {
                  const seen = {}, top = {}, heir = Object.create(top);
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const k = i % 97;
                    if (!(k in seen)) seen[k] = i;
                    for (const x in seen) s = (s * 3 + x.length) | 0;
                    if (i === 900) top[2] = 1;
                    for (const x in heir) s += 1000;
                  }
                  return String(s);
                };
                run(2000)
                """,
                """
                        const run = (n) => {
                          const parent = { 9999: 1 }, child = Object.create(parent), names = Array.from({ length: n }, (_, i) => String(i));
                          let found = 0;
                          for (let i = 0; i < n; i++) { parent[i] = 1; if (names[i] in child) found++; }
                          return String(found);
                        };
                        run(3000)
                        """);
        assertPlans("""
                const run = (n) => {
                  const o = {};
                  let s = 0;
                  for (let i = 0; i < n; i++) { o[i >> 3] = i; if ((i >> 3) in o) s++; }
                  return s + ':' + Object.keys(o).length;
                };
                run(5000)
                """, """
                const run = (n) => {
                  const o = {};
                  let s = 0;
                  for (let i = 0; i < n; i++) { o[i >> 5] = i; s = (s * 3 + Object.keys(o).length) | 0; }
                  return s + ':' + Object.keys(o).length;
                };
                run(5000)
                """, """
                const run = (n) => {
                  const o = {};
                  let s = 0;
                  for (let i = 0; i < n; i++) { o[i >> 3] = i; if (Object.hasOwn(o, i >> 3)) s++; }
                  return s + ':' + Object.keys(o).length;
                };
                run(5000)
                """, """
                const run = (n) => {
                  const top = {}, other = { 3: 1 }, list = [other, top], middle = Object.create(Object.create(top));
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    list[i === 4000 ? 1 : 0][3] = i;
                    s = (s * 3 + (middle[3] ?? 7)) | 0;
                  }
                  return s + ':' + top[3];
                };
                run(5000)
                """);
    }

    /** A guard fails after stores that have taken place at once. All of them are taken back. */
    @Test
    public void testUndo() {
        assertNests(
                """
                        const run = (n) => {
                          const a = [1], list = [a, [1]], o = {}, rows = [{ v: 1 }, { get v() { return a.length + Object.keys(o).length; } }];
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            const p = list[i & 1], k = i >> 1;
                            for (let j = 0; j < 2; j++) {
                              a[a.length + 1] = i;
                              if (!(k in o)) s = (s + 5) | 0;
                              o[k] = (o[k] ?? 0) + 1;
                              s = (s * 3 + (p[a.length - 1] ?? 3) + rows[i % 499 === 400 ? j : 0].v) | 0;
                            }
                            s = (s * 3 + a.length) | 0;
                          }
                          return [s, a.length, a.indexOf(4000), JSON.stringify(o)].join();
                        };
                        run(5000)
                        """,
                """
                        const run = (n) => {
                          const a = [1], list = [a, [1]], o = {}, rows = [{ v: 1 }, { get v() { return a.length + Object.keys(o).length; } }];
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            const p = list[i & 1], k = i >> 1;
                            for (let j = 0; j < 2; j++) {
                              a[a.length + 1] = i;
                              if (!(k in o)) s = (s + 5) | 0;
                              o[k] = (o[k] ?? '') + 'x';
                              s = (s * 3 + (p[a.length - 1] ?? 3) + rows[i % 499 === 400 ? 1 - j : 0].v) | 0;
                            }
                            s = (s * 3 + a.length) | 0;
                          }
                          return [s, a.length, a.indexOf(4000), JSON.stringify(o)].join();
                        };
                        run(5000)
                        """);
        assertPlans(
                """
                        const run = (n) => {
                          const o = { 2: 1 }, a = [1], f = [1.5, 2.5], odd = { get v() { return o[2] + a.length + Object.keys(o).length; } }, plain = { v: 1 };
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            for (let j = 0; j < 3; j++) { o[j * 3] = i + j; a[a.length + j] = j; f[j] = i / 2; }
                            o[2] = 'text';
                            delete o.x;
                            s = (s * 3 + (i % 97 === 50 ? odd : plain).v.toString().length + a.length + f[2]) | 0;
                            o[2] = i;
                            o[70000] = 1;
                            if (i % 5 === 0) a.length = 1;
                          }
                          return [s, JSON.stringify(o), JSON.stringify(a), f].join();
                        };
                        run(5000)
                        """);
    }

    private static JSRuntime createCompilingRuntime() {
        return new JSRuntime(new JSRuntimeOptions().setLoopCompilationThreshold(0));
    }
}
