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
package com.caoccao.qjs4j.core.function;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSRuntime;
import com.caoccao.qjs4j.core.JSRuntimeOptions;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A built-in constructor reads the prototype of new.target exactly once, before, between or after the conversions of
 * its arguments, as its algorithm has it.
 */
public class ConstructorPrototypeTest extends BaseJavetTest {
    @Test
    public void testCollectionsAndPromises() {
        assertStringWithJavet(
                """
                        const lines = [];
                        const iterable = log => ({ get [Symbol.iterator]() { log.push('iterator'); return function* () {}; } });
                        for (const C of [Map, Set, WeakMap, WeakSet, Promise]) {
                          const argument = C === Promise ? log => () => { log.push('executor'); } : iterable;
                          for (const get of [target => target.prototype, () => { throw new RangeError('prototype'); }]) {
                            for (const make of [
                              (args, handler) => new (new Proxy(C, handler))(...args), (args, handler) => Reflect.construct(C, args, new Proxy(C, handler)),
                              (args, handler) => Reflect.construct(class extends C {}, args, new Proxy(C, handler)),
                              (args, handler) => new (new Proxy(C, handler).bind(null, ...args))()
                            ]) {
                              const log = [];
                              const handler = { get(target, name) { if (name !== 'prototype') { return target[name]; } log.push(name); return get(target); } };
                              try { log.push(Object.getPrototypeOf(make([argument(log)], handler)) === C.prototype); } catch (e) { log.push(e.message); }
                              lines.push(C.name + log.join());
                            }
                          }
                        }
                        lines.join('\\n')""",
                """
                        // The methods that add the elements come from the prototype.
                        const added = [];
                        class Watching extends Map { set(key, value) { added.push(key); return super.set(key, value); } }
                        const direct = new Watching([[1, 2]]);
                        const reflected = Reflect.construct(Map, [[[3, 4]]], Watching);
                        let error;
                        try { Reflect.construct(Set, [[1]], class { static { this.prototype.add = 5; } }); } catch (e) { error = e.name; }
                        [added, reflected.get(3), error].join()""",
                """
                        // The executor of a promise sees nothing yet, but its prototype has been read.
                        let order = '';
                        const target = new Proxy(function () {}, { get(target, name) { order += name; return Array.prototype; } });
                        const promise = Reflect.construct(Promise, [() => { order += ',executor'; }], target);
                        order + (Object.getPrototypeOf(promise) === Array.prototype)""");
    }

    @Test
    public void testDefaultPrototypes() {
        assertStringWithJavet(
                """
                        const none = Object.defineProperty(function () {}.bind(), 'prototype', { value: 5 });
                        const args = { DataView: [new ArrayBuffer(1)], Promise: [() => {}], FinalizationRegistry: [() => {}], WeakRef: [{}] };
                        const wrong = [];
                        for (const name of ['Array', 'ArrayBuffer', 'Boolean', 'DataView', 'Date', 'Error', 'FinalizationRegistry', 'Function', 'Map', 'Number',
                          'Object', 'Promise', 'RegExp', 'Set', 'SharedArrayBuffer', 'String', 'TypeError', 'Uint8Array', 'WeakMap', 'WeakRef', 'WeakSet']) {
                          const C = globalThis[name];
                          if (Object.getPrototypeOf(Reflect.construct(C, args[name] ?? [], none)) !== C.prototype) { wrong.push(name); }
                          if (Object.getPrototypeOf(Reflect.construct(C, args[name] ?? [], Array)) !== Array.prototype) { wrong.push(name + ' Array'); }
                        }
                        for (const name of ['Collator', 'DateTimeFormat', 'ListFormat', 'Locale', 'NumberFormat', 'PluralRules', 'RelativeTimeFormat', 'Segmenter']) {
                          if (Object.getPrototypeOf(Reflect.construct(Intl[name], ['en'], none)) !== Intl[name].prototype) { wrong.push(name); }
                          if (Object.getPrototypeOf(Reflect.construct(Intl[name], ['en'], Array)) !== Array.prototype) { wrong.push(name + ' Array'); }
                        }
                        'wrong:' + wrong.join()""");
    }

    @Test
    public void testFunctionConstructors() {
        assertStringWithJavet(
                """
                        const lines = [];
                        const constructors = [Function, (function* () {}).constructor, (async () => {}).constructor, (async function* () {}).constructor];
                        for (const C of constructors) {
                          for (const get of [target => target.prototype, () => { throw new RangeError('prototype'); }]) {
                            const log = [];
                            const body = { toString() { log.push('body'); return 'return 1'; } };
                            try {
                              const made = new (new Proxy(C, { get(target, name) { log.push(name); return get(target); } }))(body);
                              log.push(Object.getPrototypeOf(made) === C.prototype, made.name);
                            } catch (e) { log.push(e.name + e.message); }
                            lines.push(log.join());
                          }
                        }
                        lines.join('\\n')""",
                """
                        let log = '';
                        try { Reflect.construct(Function, ['('], new Proxy(Function, { get() { log += 'read'; } })); } catch (e) { log += e.name; }
                        log""");
    }

    @Test
    public void testIntlConstructors() {
        assertStringWithJavet(
                """
                        const lines = [];
                        for (const name of ['Collator', 'DateTimeFormat', 'ListFormat', 'Locale', 'NumberFormat', 'PluralRules', 'RelativeTimeFormat', 'Segmenter']) {
                          for (const throws of [false, true]) {
                            const log = [];
                            const options = { get localeMatcher() { log.push('matcher'); }, get numeric() { log.push('numeric'); } };
                            const handler = {
                              get(target, key) { log.push(key); if (throws) { throw new RangeError('prototype'); } return target[key]; }
                            };
                            try {
                              log.push(Object.getPrototypeOf(new (new Proxy(Intl[name], handler))('en', options)) === Intl[name].prototype);
                            } catch (e) { log.push(e.message); }
                            lines.push(name + log.join());
                          }
                        }
                        lines.join('\\n')""",
                """
                        const log = [];
                        const handler = { get(target, key) { log.push(key); return target[key]; } };
                        for (const args of [[], [5], ['en', { calendar: '!' }]]) {
                          try { new (new Proxy(Intl.Locale, handler))(...args); } catch (e) { log.push(e.name); }
                        }
                        log.join()""");
    }

    @Test
    public void testObjectsArraysAndBuffers() {
        assertStringWithJavet(
                """
                        const lines = [];
                        const number = (log, name) => ({ valueOf() { log.push(name); return 1; } });
                        const make = {
                          Array: () => [-1], ArrayBuffer: log => [number(log, 'length'), { get maxByteLength() { log.push('maximum'); return 8; } }],
                          DataView: log => [new ArrayBuffer(8), number(log, 'offset'), number(log, 'length')], Date: log => [number(log, 'year'), number(log, 'month')],
                          Number: log => [number(log, 'value')], Object: () => [5], RegExp: log => [{ toString() { log.push('pattern'); return 'a'; } }, 'g'],
                          SharedArrayBuffer: log => [number(log, 'length')], String: log => [{ toString() { log.push('value'); return 'a'; } }],
                          Uint8Array: log => [[number(log, 'element')]], Float32Array: log => [new ArrayBuffer(8), number(log, 'offset')], Int8Array: log => [number(log, 'length')]
                        };
                        for (const name in make) {
                          for (const throws of [false, true]) {
                            const log = [];
                            const handler = {
                              get(target, key) { log.push(key); if (throws) { throw new RangeError('prototype'); } return target[key]; }
                            };
                            for (const construct of [args => new (new Proxy(globalThis[name], handler))(...args), args => Reflect.construct(class extends globalThis[name] {}, args, new Proxy(globalThis[name], handler))]) {
                              try { log.push(Object.getPrototypeOf(construct(make[name](log))) === globalThis[name].prototype); } catch (e) { log.push(e.message); }
                            }
                            lines.push(name + log.join());
                          }
                        }
                        lines.join('\\n')""",
                """
                        // A conversion that fails ends the construction.
                        const log = [];
                        const options = { get maxByteLength() { log.push('maximum'); } };
                        const target = Object.defineProperty(function () {}.bind(), 'prototype', { get() { log.push('prototype'); } });
                        for (const C of [ArrayBuffer, SharedArrayBuffer]) {
                          for (const args of [[Symbol(), options], [-1, options], [1, { maxByteLength: Symbol() }], [2, { maxByteLength: 1 }]]) {
                            try { Reflect.construct(C, args, target); } catch (e) { log.push(e.name); }
                          }
                        }
                        log.join()""");
    }

    @Test
    public void testShadowRealms() {
        try (JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setShadowRealmEnabled(true));
                JSContext realm = runtime.createContext()) {
            assertThat(realm.eval("""
                    const log = [];
                    const handler = { get(target, name) { log.push(name); return target[name]; } };
                    const made = new (new Proxy(ShadowRealm, handler))();
                    log.push(Object.getPrototypeOf(made) === ShadowRealm.prototype, made.evaluate('1 + 1'));
                    log.push(Object.getPrototypeOf(Reflect.construct(ShadowRealm, [], Array)) === Array.prototype);
                    log.join()""").toString()).isEqualTo("prototype,true,2,true");
        }
    }

    @Test
    public void testTemporalConstructors() {
        try (JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setTemporalEnabled(true));
                JSContext temporal = runtime.createContext()) {
            // V8 has the same order: the arguments, the prototype.
            assertThat(temporal
                    .eval("""
                            const lines = [];
                            const number = (log, name) => ({ valueOf() { log.push(name); return 1; } });
                            const make = {
                              Duration: log => [number(log, 'years')], Instant: log => [{ [Symbol.toPrimitive]() { log.push('ns'); return 1n; } }],
                              PlainDate: log => [number(log, 'year'), 1, 1], PlainDateTime: log => [number(log, 'year'), 1, 1], PlainMonthDay: log => [number(log, 'month'), 1],
                              PlainTime: log => [number(log, 'hour')], PlainYearMonth: log => [number(log, 'year'), 1], ZonedDateTime: () => [0n, 'UTC']
                            };
                            const none = Object.defineProperty(function () {}.bind(), 'prototype', { value: 5 });
                            for (const name in make) {
                              const log = [];
                              const C = Temporal[name];
                              const handler = { get(target, key) { log.push(key); return target[key]; } };
                              const made = new (new Proxy(C, handler))(...make[name](log));
                              log.push(Object.getPrototypeOf(made) === C.prototype);
                              log.push(Object.getPrototypeOf(Reflect.construct(C, make[name]([]), none)) === C.prototype);
                              lines.push(name + ' ' + log.join());
                            }
                            lines.join(';')""")
                    .toString()).isEqualTo(
                            "Duration years,prototype,true,true;Instant ns,prototype,true,true;PlainDate year,prototype,true,true;"
                                    + "PlainDateTime year,prototype,true,true;PlainMonthDay month,prototype,true,true;"
                                    + "PlainTime hour,prototype,true,true;PlainYearMonth year,prototype,true,true;"
                                    + "ZonedDateTime prototype,true,true");
        }
    }

    @Test
    public void testTypedArraysOfObjectsReadThePrototypeFirst() {
        // ES2024 23.2.5.1 allocates the array before it looks at the object. V8 reads the iterator or the length first.
        assertThat(context
                .eval("""
                        const lines = [];
                        const make = {
                          iterable: log => ({ get [Symbol.iterator]() { log.push('iterator'); return function* () {}; } }),
                          arrayLike: log => ({ get length() { log.push('length'); return 1; }, get 0() { log.push('element'); return 1; } })
                        };
                        for (const kind in make) {
                          const log = [];
                          const handler = { get(target, name) { log.push(name); return target[name]; } };
                          new (new Proxy(Uint8Array, handler))(make[kind](log));
                          lines.push(log.join());
                        }
                        lines.join(';')""")
                .toString()).isEqualTo("prototype,iterator;prototype,length,element");
    }
}
