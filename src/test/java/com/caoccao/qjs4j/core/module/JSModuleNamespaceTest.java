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
package com.caoccao.qjs4j.core.module;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;

/** Module namespace objects: what reads, writes, definitions and enumeration do. Compared with V8. */
public class JSModuleNamespaceTest extends ModuleJavetTest {
    @BeforeEach
    @Override
    public void setUp() throws Exception {
        super.setUp();
        writeModule("dep.mjs", """
                export let b = 1;
                export const a = 'a';
                export { a as '1', a as 'x y' };
                export default class D {}
                export function set(value) { b = value; }
                export * as self from './dep.mjs';
                """);
        writeModule("log.mjs", """
                export const lines = [];
                export function log(...reads) {
                  for (const read of reads) {
                    try { lines.push(String(read())); } catch (e) { lines.push(e.name + ': ' + e.message); }
                  }
                }
                """);
    }

    @Test
    public void testDefinitions() throws IOException {
        assertModuleWithJavet(
                """
                        import * as ns from './dep.mjs';
                        import { lines, log } from './log.mjs';
                        log(
                          () => Object.defineProperty(ns, 'b', { value: 1 }) === ns,
                          () => Object.defineProperty(ns, 'b', { value: 2 }),
                          () => Object.defineProperty(ns, 'b', { writable: true, enumerable: true, configurable: false }) === ns,
                          () => Object.defineProperty(ns, 'b', { enumerable: false }),
                          () => Object.defineProperty(ns, 'b', { get() {} }),
                          () => Object.defineProperty(ns, 'other', { value: 1 }),
                          () => Reflect.defineProperty(ns, 'other', { value: 1 }),
                          () => Reflect.defineProperty(ns, Symbol.toStringTag, { value: 'Module' }),
                          () => Object.freeze(ns),
                          () => Object.isFrozen(ns),
                          () => Object.isSealed(Object.seal(ns)),
                          () => Object.isExtensible(ns),
                          () => Object.setPrototypeOf(ns, null) === ns,
                          () => Reflect.setPrototypeOf(ns, {}));
                        globalThis.read = () => lines.join('\\n');
                        """,
                "read()");
    }

    @Test
    public void testEnumeration() throws IOException {
        assertModuleWithJavet("""
                import * as ns from './dep.mjs';
                import { lines, log } from './log.mjs';
                log(
                  () => Reflect.ownKeys(ns).map(String),
                  () => Object.keys(ns),
                  () => Object.entries(ns).map(e => e[0] + typeof e[1]),
                  () => JSON.stringify(Object.getOwnPropertyDescriptors({ ...ns, self: 0 })),
                  () => JSON.stringify(Object.getOwnPropertyDescriptor(ns, 'b')),
                  () => JSON.stringify(Object.getOwnPropertyDescriptor(ns, Symbol.toStringTag)),
                  () => { let s = ''; for (const k in ns) s += k + ';'; return s; },
                  () => { const { a, ...others } = ns; return a + Object.keys(others); });
                globalThis.read = () => lines.join('\\n');
                """, "read()");
    }

    @Test
    public void testEnumerationWithoutAValue() throws IOException {
        writeModule("first.mjs",
                """
                        import * as ns from './second.mjs';
                        import { lines, log } from './log.mjs';
                        const fails = run => () => {
                          let ran = false;
                          try { run(() => { ran = true; }); return 'no error'; } catch (e) { return [e.name, e.message.includes('x'), ran]; }
                        };
                        log(
                          fails(ran => { for (const k in ns) ran(); }),
                          fails(ran => { for (const k in Object.create(ns)) ran(); }),
                          fails(ran => { for (const k in { own: 1, __proto__: ns }) ran(); }),
                          fails(ran => { JSON.stringify(ns, ran); }),
                          fails(() => JSON.stringify(ns)),
                          fails(ran => { JSON.parse('{"first": 1, "second": 2}', function (k, v) { if (k === 'first') this.second = ns; else ran(); return v; }); }),
                          fails(() => Object.keys(ns)),
                          fails(() => Object.values(ns)),
                          fails(() => ({ ...ns })),
                          fails(() => Object.assign({}, ns)),
                          () => ['x' in ns, 'x' in Object.create(ns), Reflect.has(Object.create(Object.create(ns)), 'x')],
                          () => ['y' in ns, 'y' in Object.create(ns)]);
                        """);
        writeModule("second.mjs", "import './first.mjs'; export var a = 0; export let x = 1; export const z = 2;");
        assertModuleWithJavet("""
                import './second.mjs';
                import { lines } from './log.mjs';
                globalThis.read = () => lines.join('\\n');
                """, "read()");
    }

    @Test
    public void testNamesOfStarExports() throws IOException {
        writeModule("star.mjs", "export * from './dep.mjs'; export const own = 1;");
        writeModule("circular-a.mjs", "export * from './circular-b.mjs'; export const a = 'a'; export default 1;");
        writeModule("circular-b.mjs", "export * from './circular-a.mjs'; export const b = 'b';");
        writeModule("both.mjs", "export * from './star.mjs'; export * from './circular-a.mjs'; export default 2;");
        assertModuleWithJavet(
                """
                        import * as star from './star.mjs';
                        import * as a from './circular-a.mjs';
                        import * as b from './circular-b.mjs';
                        import * as both from './both.mjs';
                        globalThis.read = () => [Object.keys(star), 'default' in star, Object.keys(a), Object.keys(b), a.b + b.a,
                          Object.keys(both), both.default].join('|');
                        """,
                "read()");
    }

    @Test
    public void testReads() throws IOException {
        assertModuleWithJavet("""
                import * as ns from './dep.mjs';
                import { lines, log } from './log.mjs';
                log(
                  () => [ns.a, ns.b, ns[1], ns['x y'], ns.default.name, ns.nothing],
                  () => ns.self === ns && ns.self.self.a,
                  () => [ns.set(5), ns.b, Reflect.get(ns, 'b'), Object.create(ns).b],
                  () => ['a' in ns, 'nothing' in ns, 'toString' in ns],
                  () => [Object.hasOwn(ns, 'a'), Object.hasOwn(ns, 'nothing')],
                  () => ns[Symbol.toStringTag],
                  () => Object.prototype.toString.call(ns),
                  () => ns + '',
                  () => ns.nothing(),
                  () => Object.getPrototypeOf(ns),
                  () => ns instanceof Object,
                  () => Object.prototype.propertyIsEnumerable.call(ns, 'a'));
                globalThis.read = () => lines.join('\\n');
                """, "read()");
    }

    @Test
    public void testWrites() throws IOException {
        assertModuleWithJavet("""
                import * as ns from './dep.mjs';
                import { lines, log } from './log.mjs';
                log(
                  () => (ns.b = 2),
                  () => (ns.nothing = 2),
                  () => (ns[0] = 2),
                  () => ns.b++,
                  () => Reflect.set(ns, 'b', 2),
                  () => Reflect.set({}, 'b', 2, ns),
                  () => Object.assign({}, ns).a,
                  () => delete ns.a,
                  () => delete ns.nothing,
                  () => Reflect.deleteProperty(ns, 'a'),
                  () => { const o = Object.create(ns); o.a = 2; },
                  () => { const o = Object.create(ns); o.other = 2; },
                  () => (0, eval)('(function (o) { o.b = 9; o.other = 1; return [o.b, delete o.b]; })')(ns),
                  () => ns.b);
                globalThis.read = () => lines.join('\\n');
                """, "read()");
    }
}
