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
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.JSProxy;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A proxy of a function is callable, so it is accepted wherever a function is: as a getter or setter, a handler of a
 * promise, a method that a built-in looks up, or the constructor of a species.
 */
public class CallableProxyTest extends BaseJavetTest {
    @Test
    public void testAccessorsOfEveryKindOfObject() {
        assertStringWithJavet(
                """
                        const get = new Proxy(function () { return this === globalThis ? 'global' : typeof this; }, {});
                        const make = {
                          plain: () => ({}), array: () => [1, 2], function: () => function () {}, arguments: () => (function (a) { return arguments; })(1),
                          string: () => new String('ab'), date: () => new Date(0), map: () => new Map(), typed: () => new Uint8Array(1),
                          proxy: () => new Proxy({}, {}), inherited: () => Object.create(Object.defineProperty({}, 'x', { get }))
                        };
                        const lines = [];
                        for (const kind in make) {
                          const object = make[kind]();
                          if (kind !== 'inherited') { Object.defineProperty(object, 'x', { get, configurable: true }); }
                          const { x } = object;
                          const descriptor = Object.getOwnPropertyDescriptor(object, 'x');
                          lines.push([kind, object.x, x, Reflect.get(object, 'x', 5), descriptor?.get === get, descriptor?.set].join());
                        }
                        Object.defineProperty(globalThis, 'viaProxy', { get, configurable: true });
                        lines.push(viaProxy, typeof viaProxy);
                        delete globalThis.viaProxy;
                        Object.defineProperty(Number.prototype, 'viaProxy', { get, configurable: true });
                        lines.push((5).viaProxy);
                        delete Number.prototype.viaProxy;
                        lines.join('\\n')""",
                """
                        const array = [1, 2, 3];
                        const stored = [];
                        Object.defineProperty(array, 1, { get: new Proxy(() => 50, {}), set: new Proxy(value => { stored.push(value); }, {}) });
                        array[1] = 9;
                        [array.map(value => value * 2), array.join('-'), stored].join(';')""");
    }

    @Test
    public void testDefinitionsOfAccessors() {
        assertStringWithJavet(
                """
                        const get = new Proxy(() => 5, {});
                        const set = new Proxy(new Proxy(function (value) { this.stored = value; }, {}), {});
                        const ways = {
                          defineProperty: o => Object.defineProperty(o, 'x', { get, set }), defineProperties: o => Object.defineProperties(o, { x: { get, set } }),
                          reflect: o => Reflect.defineProperty(o, 'x', { get, set }), create: () => Object.create({}, { x: { get, set } }),
                          legacy: o => { o.__defineGetter__('x', get); o.__defineSetter__('x', set); return o; }
                        };
                        const lines = [];
                        for (const way in ways) {
                          let object = {};
                          const result = ways[way](object);
                          if (result !== true) { object = result; }
                          object.x = 7;
                          lines.push([way, object.x, object.stored, object.__lookupGetter__('x') === get, object.__lookupSetter__('x') === set,
                            Reflect.defineProperty(object, 'x', { get }), Reflect.defineProperty(object, 'x', { get: () => 5, configurable: way === 'legacy' })].join());
                        }
                        lines.join('\\n')""",
                """
                        const messages = [];
                        for (const value of [5, 'text', null, {}, new Proxy({}, {}), Symbol('s')]) {
                          for (const name of ['get', 'set']) {
                            for (const define of [Object.defineProperty, Reflect.defineProperty, (o, key, d) => Object.defineProperties(o, { [key]: d })]) {
                              try { define({}, 'x', { [name]: value }); messages.push('done'); } catch (e) { messages.push(e.message); }
                            }
                          }
                        }
                        messages.join('\\n')""",
                """
                        // Each step of reading a description can fail, and then no later one runs.
                        const lines = [];
                        const fields = ['enumerable', 'configurable', 'value', 'writable', 'get', 'set'];
                        for (const failing of [...fields, 'none']) {
                          for (const trap of ['has', 'get']) {
                            const log = [];
                            const fail = String.prototype.repeat.bind('x', -1);
                            const description = new Proxy({ enumerable: 1, configurable: 1, get: () => 1, set: () => {} }, {
                              [trap](target, name) { log.push(name); return name === failing ? fail() : Reflect[trap](target, name); }
                            });
                            for (const define of [Object.defineProperty, (o, key, d) => Object.defineProperties(o, { [key]: d })]) {
                              try { define({}, 'x', description); log.push('done'); } catch (e) { log.push(e.name); }
                            }
                            lines.push(log.join());
                          }
                        }
                        lines.join('\\n')""");
    }

    @Test
    public void testDescriptorsHoldTheProxy() {
        JSObject object = (JSObject) context.eval("""
                Object.defineProperty({}, 'x', { get: new Proxy(() => 5, {}), set: new Proxy(() => {}, {}) })""");
        assertThat(object.getOwnPropertyDescriptor(JSPropertyKey.fromString("x")).getGetter())
                .isInstanceOf(JSProxy.class);
        assertThat(object.getOwnPropertyDescriptor(JSPropertyKey.fromString("x")).getSetter())
                .isInstanceOf(JSProxy.class);
        assertThat(object.get("x").toString()).isEqualTo("5");
    }

    @Test
    public void testErrorsOfAccessors() {
        assertStringWithJavet(
                """
                        const { proxy: revoked, revoke } = Proxy.revocable(() => 1, {});
                        revoke();
                        const results = [];
                        for (const accessor of [
                          new Proxy(() => { throw new RangeError('script'); }, {}), new Proxy(String.prototype.repeat.bind('x', -1), {}), revoked,
                          new Proxy(class {}, {}), new Proxy(() => {}, { apply() { throw 'trap'; } })
                        ]) {
                          const object = Object.defineProperty({}, 'x', { get: accessor, set: accessor });
                          for (const act of [() => object.x, () => { object.x = 1; }, () => ({ ...Object.create(object), y: object.x }), () => Reflect.set(object, 'x', 1)]) {
                            try { act(); results.push('done'); } catch (e) { results.push(e.name ?? e); }
                          }
                        }
                        results.join()""",
                """
                        'use strict';
                        const onlyGetter = Object.defineProperty({}, 'x', { get: new Proxy(() => 5, {}) });
                        const onlySetter = Object.defineProperty({}, 'x', { set: new Proxy(() => {}, {}) });
                        try { onlyGetter.x = 1; } catch (e) { e.message + onlySetter.x; }""");
    }

    @Test
    public void testHandlersOfPromises() {
        assertStringWithJavet("""
                Promise.resolve(1).then(new Proxy(value => 'fulfilled' + value, {}))""", """
                Promise.reject(1).then(null, new Proxy(new Proxy(reason => 'rejected' + reason, {}), {}))""", """
                Promise.reject(1).catch(new Proxy(reason => 'caught' + reason, {}))""", """
                Promise.resolve(1).then(new Proxy({}, {}), 5).then(value => 'passed' + value)""", """
                Promise.resolve(1).then(new Proxy(() => { throw 'handler'; }, {})).catch(reason => reason)""",
                """
                        Promise.resolve(1).then(new Proxy(String.prototype.repeat.bind('x', -1), {})).catch(reason => reason.name)""",
                """
                        (async () => {
                          const log = [];
                          const onFinally = new Proxy((...args) => { log.push(args.length); }, {});
                          log.push(await Promise.resolve('value').finally(onFinally));
                          await Promise.reject('reason').finally(onFinally).catch(reason => log.push(reason));
                          await Promise.resolve(1).finally(new Proxy(() => { throw 'finally'; }, {})).catch(reason => log.push(reason));
                          return log.join();
                        })()""",
                """
                        (async () => {
                          class Derived extends Promise {}
                          const derived = Derived.resolve(1).then(new Proxy(value => 'derived' + value, {}));
                          return (derived instanceof Derived) + await derived;
                        })()""");
    }

    @Test
    public void testMethodsThatBuiltInsLookUp() {
        assertStringWithJavet(
                """
                        const proxy = target => new Proxy(target, {});
                        const array = new Uint8Array([1, 2]);
                        array.constructor = { [Symbol.species]: proxy(Uint8Array) };
                        const buffer = new SharedArrayBuffer(4);
                        buffer.constructor = proxy(SharedArrayBuffer);
                        const date = new Date(0);
                        date.toISOString = proxy(() => 'iso');
                        const map = new WeakMap();
                        const key = {};
                        [
                          'abc'.split({ [Symbol.split]: proxy(() => ['split']) }), ({ toString: proxy(() => 'locale') }).toLocaleString(),
                          array.map(value => value + 1), array.slice(1), array.subarray(1), buffer.slice(1).byteLength, JSON.stringify(date),
                          map.getOrInsertComputed(key, proxy(k => k === key)), typeof new FinalizationRegistry(proxy(() => {}))
                        ].join(';')""",
                """
                        const messages = [];
                        for (const act of [
                          () => { const a = new Uint8Array(2); a.constructor = { [Symbol.species]: () => {} }; a.slice(1); },
                          () => { const b = new SharedArrayBuffer(2); b.constructor = { [Symbol.species]: () => {} }; b.slice(1); },
                          () => new FinalizationRegistry(new Proxy({}, {})), () => new WeakMap().getOrInsertComputed({}, {}), () => 'a'.split({ [Symbol.split]: {} })
                        ]) {
                          try { act(); messages.push('done'); } catch (e) { messages.push(e.name); }
                        }
                        messages.join()""");
    }

    @Test
    public void testOwnExecOfRegularExpressions() {
        assertStringWithJavet(
                """
                        const results = [];
                        const regExp = /a/;
                        regExp.exec = new Proxy(function (text) { results.push(this === regExp, text); return text === 'b' ? { index: 1 } : null; }, {});
                        results.push(regExp.test('a'), regExp.test('b'), 'b'.search(regExp));
                        regExp.exec = new Proxy(() => 5, {});
                        try { regExp.test('a'); } catch (e) { results.push(e.name); }
                        regExp.exec = new Proxy({}, {});
                        results.push(regExp.test('a'));
                        results.join()""",
                """
                        const global = /a/g;
                        let calls = 0;
                        global.exec = new Proxy(() => calls++ < 2 ? { 0: 'a', index: calls, length: 1 } : null, {});
                        class Never extends RegExp {}
                        Never.prototype.exec = new Proxy(() => null, {});
                        ['xaxaxa'.replace(global, '-'), new Never('a').test('a'), 'a,b'.split(new Never(',')).length].join()""",
                """
                        const original = RegExp.prototype.exec;
                        RegExp.prototype.exec = new Proxy(original, {});
                        const results = [/a/.test('a'), 'aba'.replace(/a/g, 'x'), 'a,b'.split(/,/).join('|'), [...'aa'.matchAll(/a/g)].length];
                        RegExp.prototype.exec = original;
                        results.join()""");
    }
}
