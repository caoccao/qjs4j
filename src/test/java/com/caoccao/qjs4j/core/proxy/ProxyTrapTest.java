/*
 * Copyright (c) 2026-2027. caoccao.com Sam Cao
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
package com.caoccao.qjs4j.core.proxy;

import com.caoccao.qjs4j.BaseJavetTest;

import org.junit.jupiter.api.Test;

/**
 * What a proxy takes for a trap, and what becomes of an exception that the trap throws. Any callable value is a trap,
 * and so is a proxy of one.
 */
public class ProxyTrapTest extends BaseJavetTest {
    @Test
    public void testAssignmentsAndDefinitionsKeepTheTrapsException() {
        // The operation fails because of the trap's exception, which is the one to report.
        assertStringWithJavet(
                """
                        'use strict';
                        class Return { constructor(object) { return object; } }
                        class Field extends Return { q = 1; }
                        class Computed extends Return { ['q'] = 1; }
                        const results = [];
                        for (const trap of [String.prototype.repeat.bind('x', -1), eval.bind(null, 'throw 7'), 1, () => false]) {
                          for (const act of [
                            proxy => { proxy.q = 1; }, proxy => new Field(proxy), proxy => new Computed(proxy),
                            proxy => Object.defineProperty(proxy, 'q', { value: 1 }), proxy => Object.assign(proxy, { q: 1 })
                          ]) {
                            try { act(new Proxy({}, { defineProperty: trap })); results.push('done'); } catch (e) { results.push(e.name ?? e); }
                          }
                        }
                        results.join()""",
                """
                        class Return { constructor(object) { return object; } }
                        class Field extends Return { q = 1; }
                        class Computed extends Return { ['q'] = 1; }
                        const results = [];
                        for (const C of [Field, Computed]) {
                          for (const object of [
                            Object.freeze({}), Object.defineProperty({}, 'q', { value: 2 }), new Proxy({}, { defineProperty: () => false })
                          ]) {
                            try { new C(object); } catch (e) { results.push(e.message); }
                          }
                        }
                        results.join(';')""",
                """
                        'use strict';
                        const results = [];
                        for (const handler of [
                          { setPrototypeOf: String.prototype.repeat.bind('x', -1) },
                          { getOwnPropertyDescriptor: String.prototype.repeat.bind('x', -1) }
                        ]) {
                          const proxy = new Proxy({ z: 1 }, handler);
                          try { proxy.__proto__ = null; results.push('done'); } catch (e) { results.push(e.name); }
                          try { proxy.z = 5; results.push('done'); } catch (e) { results.push(e.name); }
                        }
                        results.join()""");
    }

    @Test
    public void testExceptionsOfNativeTraps() {
        // A native function, a revoked proxy and a class leave their exception pending instead of throwing in Java.
        assertStringWithJavet(
                """
                        const { proxy: revoked, revoke } = Proxy.revocable(function () {}, {});
                        revoke();
                        const traps = {
                          repeat: String.prototype.repeat.bind('x', -1), nested: new Proxy(String.prototype.repeat.bind('x', -1), {}),
                          uri: decodeURI.bind(null, '%'), eval: eval.bind(null, 'throw 7'), script: () => { throw new RangeError('script'); },
                          revoked, constructor: class K {}
                        };
                        const uses = {
                          apply: p => p(), construct: p => new p(), defineProperty: p => Reflect.defineProperty(p, 'q', { value: 1 }),
                          deleteProperty: p => delete p.z, get: p => p.z, getOwnPropertyDescriptor: p => Object.hasOwn(p, 'z'),
                          getPrototypeOf: p => Object.getPrototypeOf(p), has: p => 'z' in p, isExtensible: p => Object.isExtensible(p),
                          ownKeys: p => Reflect.ownKeys(p), preventExtensions: p => Reflect.preventExtensions(p),
                          set: p => { p.z = 1; }, setPrototypeOf: p => Reflect.setPrototypeOf(p, null)
                        };
                        const lines = [];
                        for (const name in uses) {
                          for (const kind in traps) {
                            for (const target of [Object.assign(() => {}, { z: 1 }), Object.freeze(Object.assign(function () {}, { z: 1 }))]) {
                              const proxy = new Proxy(name === 'construct' ? function () {} : target, { [name]: traps[kind] });
                              try { uses[name](proxy); lines.push(name + kind + 'done'); } catch (e) {
                                lines.push([name, kind, kind === 'constructor' ? e.name : e.message ?? e].join());
                              }
                            }
                          }
                        }
                        lines.join('\\n')""");
    }

    @Test
    public void testForwardingToAnotherProxy() {
        // Without a trap of its own, a proxy reports what its target does, and only Object.preventExtensions throws.
        assertBooleanWithJavet("""
                Reflect.preventExtensions(new Proxy(new Proxy({}, { preventExtensions: () => false }), {}))""", """
                Reflect.preventExtensions(new Proxy(new Uint8Array(new ArrayBuffer(4, { maxByteLength: 8 })), {}))""",
                """
                        Reflect.preventExtensions(new Proxy(new Proxy({}, {}), {}))""");
        assertStringWithJavet("""
                try {
                  Object.preventExtensions(new Proxy(new Proxy({}, { preventExtensions: () => false }), {}));
                } catch (e) { e.message; }""");
    }

    @Test
    public void testProxiesAsTraps() {
        assertStringWithJavet(
                """
                        const uses = {
                          apply: p => p(1, 2), construct: p => typeof new p(), defineProperty: p => Reflect.defineProperty(p, 'q', { value: 1, configurable: true }),
                          deleteProperty: p => delete p.z, get: p => p.z, getOwnPropertyDescriptor: p => Object.keys(p).join(),
                          getPrototypeOf: p => p instanceof Object, has: p => 'z' in p, isExtensible: p => Object.isExtensible(p),
                          ownKeys: p => Reflect.ownKeys(p).length, preventExtensions: p => Object.preventExtensions(p) === p,
                          set: p => { p.z = 4; return p.z; }, setPrototypeOf: p => Reflect.setPrototypeOf(p, null)
                        };
                        const lines = [];
                        for (const name in uses) {
                          const log = [];
                          const handler = {};
                          const watch = {
                            apply(trap, self, args) { log.push(self === handler, args.length); return Reflect.apply(trap, self, args); }
                          };
                          for (const trap of [new Proxy(Reflect[name], {}), new Proxy(new Proxy(Reflect[name], {}), {}), new Proxy(Reflect[name], watch)]) {
                            handler[name] = trap;
                            lines.push([name, uses[name](new Proxy(Object.assign(function () { return arguments.length; }, { z: 3 }), handler)), ...log].join());
                          }
                        }
                        lines.join('\\n')""",
                """
                        const handler = new Proxy(function () { return 'called'; }, {});
                        handler.apply = handler;
                        new Proxy(function () {}, handler)()""");
    }

    @Test
    public void testReportedValuesThatContradictTheTarget() {
        // The message names both values without running script.
        assertStringWithJavet(
                """
                        const calls = [];
                        const value = { toString() { calls.push('toString'); return ''; } };
                        const target = Object.defineProperties({}, { data: { value }, map: { value: new Map() }, accessor: { set() {} } });
                        const messages = [];
                        for (const reported of [value, 5, 'text', Symbol('s'), null, [], () => {}]) {
                          const proxy = new Proxy(target, { get: () => reported });
                          for (const name in Object.getOwnPropertyDescriptors(target)) {
                            try { messages.push(proxy[name] === value); } catch (e) { messages.push(e.message); }
                          }
                        }
                        [calls.length, ...messages].join('\\n')""");
    }

    @Test
    public void testValuesThatAreNoTraps() {
        assertStringWithJavet(
                """
                        const uses = {
                          defineProperty: p => Reflect.defineProperty(p, 'q', { value: 1 }), deleteProperty: p => delete p.z, get: p => p.z,
                          getOwnPropertyDescriptor: p => Object.hasOwn(p, 'z'), getPrototypeOf: p => Object.getPrototypeOf(p) === Object.prototype,
                          has: p => 'z' in p, isExtensible: p => Object.isExtensible(p), ownKeys: p => Reflect.ownKeys(p).join(),
                          preventExtensions: p => Reflect.preventExtensions(p), set: p => { p.z = 1; }, setPrototypeOf: p => Reflect.setPrototypeOf(p, null)
                        };
                        const lines = [];
                        for (const name in uses) {
                          for (const trap of [null, undefined, 1, 'text', Symbol('s'), [], {}, /x/, new Proxy({}, {})]) {
                            try { lines.push(uses[name](new Proxy({ z: 1 }, { [name]: trap }))); } catch (e) { lines.push(e.message); }
                          }
                        }
                        lines.join('\\n')""",
                """
                              // Naming the value in the message runs no script.
                              const calls = [];
                              const trap = { toString() { calls.push('toString'); return ''; }, get [Symbol.toPrimitive]() { calls.push('toPrimitive'); } };
                              for (const name of ['get', 'isExtensible', 'defineProperty']) {
                                const proxy = new Proxy({ z: 1 }, { [name]: trap });
                        try { Object.isExtensible(proxy); Object.freeze(proxy).z; } catch (e) { calls.push(e.name); }
                              }
                              calls.join()""",
                """
                        const { proxy, revoke } = Proxy.revocable(function () {}, {});
                        revoke();
                        const messages = [];
                        for (const act of [
                          () => proxy(), () => new proxy(), () => Reflect.defineProperty(proxy, 'q', {}), () => delete proxy.z, () => proxy.z,
                          () => Reflect.getOwnPropertyDescriptor(proxy, 'z'), () => Object.getPrototypeOf(proxy), () => 'z' in proxy,
                          () => Object.isExtensible(proxy), () => Reflect.ownKeys(proxy), () => Reflect.preventExtensions(proxy),
                          () => { proxy.z = 1; }, () => Reflect.setPrototypeOf(proxy, null)
                        ]) {
                          try { act(); } catch (e) { messages.push(e.message); }
                        }
                        messages.join('\\n')""");
    }
}
