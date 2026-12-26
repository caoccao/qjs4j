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
package com.caoccao.qjs4j.core.proxy;

import com.caoccao.qjs4j.BaseJavetTest;

import org.junit.jupiter.api.Test;

/** The errors of calls and constructions through proxies: which callee they name, and how. */
public class ProxyCallErrorTest extends BaseJavetTest {
    @Test
    public void testCalleeOfTrapThatIsNotCallable() {
        assertStringWithJavet(
                """
                        const proxy = new Proxy(function() { }, { apply: 1, construct: {} });
                        const holder = { proxy, key: { proxy } };
                        class Explicit extends proxy { constructor() { super(); } }
                        class ExplicitSpread extends proxy { constructor(...values) { super(...values); } }
                        class Implicit extends proxy { }
                        const calls = [
                            () => proxy(), () => holder.proxy(1), () => holder.key['proxy'](1, 2), () => proxy(...[1]), () => (0, proxy)(),
                            () => proxy`a`, () => proxy?.(), () => proxy.call(1), () => proxy.apply(null, []), () => proxy.bind(1)(),
                            () => Reflect.apply(proxy, null, []), () => new proxy, () => new holder.proxy(1), () => new holder.key.proxy(...[1]),
                            () => new (0, proxy)(), () => new (proxy.bind(1))(), () => Reflect.construct(proxy, []), () => new Explicit(),
                            () => new ExplicitSpread(1), () => new Implicit()];
                        calls.map(call => { try { return call(); } catch (e) { return `${e.name}: ${e.message}`; } }).join('\\n')""",
                """
                        const inner = new Proxy(() => 1, { apply: 'trap' });
                        const proxies = [new Proxy(inner, {}), new Proxy(new Proxy(inner, {}), {}), new Proxy(() => 1, { apply: inner })];
                        proxies.map(proxy => { try { return proxy(); } catch (e) { return e.message; } }).join('\\n')""");
    }

    @Test
    public void testConstructorsWithoutConstruct() {
        assertStringWithJavet(
                """
                        const functions = [
                            () => 1, async () => 1, async function asynchronous() { }, function* generator() { }, { method() { } }.method,
                            Math.max, Math.max.bind(), {}, [], new Date(0), /a/, new Error('error'), new Map(), Object.create(null),
                            class { }.prototype, () => { return 'a long text, of which the message has the beginning and the end only: 1234567890 1234567890 1234567890 1234567890'; }];
                        const constructions = [
                            value => Reflect.construct(value, []), value => Reflect.construct(Array, [], value), value => new value,
                            value => class extends value { }, value => Promise.resolve.call(value), value => Promise.all.call(value, []),
                            value => Uint8Array.of.call(value), value => Uint8Array.from.call(value, [])];
                        functions.flatMap(target => [target, new Proxy(target, {}), new Proxy(new Proxy(target, {}), {})]).flatMap(
                            value => constructions.map(construct => {
                                try { return construct(value); } catch (e) { return `${e.name}: ${e.message}`; }
                            })).join('\\n')""");
    }

    @Test
    public void testNativeCallersOfTrapThatIsNotCallable() {
        assertStringWithJavet(
                """
                        const traps = [1, 0, 'text', 'x'.repeat(200), true, Symbol('trap'), 10n, {}, [], /a/, new Proxy({}, {})];
                        const calls = [
                            proxy => [1].map(proxy), proxy => [2, 1].sort(proxy), proxy => new Map([[1, 2]]).forEach(proxy),
                            proxy => 'a'.replace('a', proxy), proxy => Array.from([1], proxy), proxy => `${{ toString: proxy }}`,
                            proxy => +{ valueOf: proxy }, proxy => Object.defineProperty({}, 'x', { get: proxy }).x,
                            proxy => 1 instanceof { [Symbol.hasInstance]: proxy }, proxy => new Map([[1, 2]]).forEach.call(new Map([[1, 2]]), proxy),
                            proxy => Reflect.apply([].map, [1], [proxy]), proxy => [].map.bind([1])(proxy), proxy => new Proxy([].map, {}).call([1], proxy),
                            proxy => JSON.parse('1', proxy), proxy => JSON.stringify(1, proxy)];
                        traps.flatMap(trap => calls.map(call => {
                            try { return call(new Proxy(() => 1, { apply: trap })); } catch (e) { return `${e.name}: ${e.message}`; }
                        })).join('\\n')""",
                """
                        const traps = [1, 'text', {}, null];
                        const proxies = traps.map(trap => new Proxy(function() { return {}; }, { construct: trap }));
                        const calls = [
                            proxy => Array.of.call(proxy, 1), proxy => Array.from.call(proxy, [1]), proxy => Uint8Array.of.call(proxy, 1),
                            proxy => Object.assign([1], { constructor: { [Symbol.species]: proxy } }).map(x => x).length,
                            proxy => Object.assign([1], { constructor: { [Symbol.species]: proxy } }).concat().length,
                            proxy => Object.assign(new ArrayBuffer(1), { constructor: { [Symbol.species]: proxy } }).slice()];
                        proxies.flatMap(proxy => calls.map(call => {
                            try { return String(call(proxy)); } catch (e) { return `${e.name}: ${e.message}`; }
                        })).join('\\n')""");
    }

    @Test
    public void testPromiseOfTrapThatIsNotCallable() {
        assertStringWithJavet(
                """
                        const proxy = new Proxy(() => 1, { apply: 1 });
                        Promise.allSettled([
                            new Promise(proxy), Promise.resolve(1).then(proxy), Promise.try(proxy), (async () => await { then: proxy })(),
                            (async () => { const source = { [Symbol.asyncIterator]: proxy }; for await (const value of source) ; })(),
                            (async () => { const source = { [Symbol.asyncIterator]: () => ({ next: proxy }) }; for await (const value of source) ; })()
                        ]).then(results => results.map(result => `${result.status} ${result.reason?.message}`).join('\\n'))""");
    }

    @Test
    public void testRevokedProxies() {
        assertStringWithJavet(
                """
                        const revoked = target => { const { proxy, revoke } = Proxy.revocable(target, {}); revoke(); return proxy; };
                        const calls = [
                            proxy => proxy(), proxy => new proxy, proxy => Reflect.apply(proxy, null, []), proxy => Reflect.construct(proxy, []),
                            proxy => Reflect.construct(Array, [], proxy), proxy => Array.isArray(proxy), proxy => [].concat(proxy),
                            proxy => JSON.stringify(proxy), proxy => Promise.resolve.call(proxy), proxy => [1].map(proxy),
                            proxy => Object.assign([1], { constructor: proxy }).map(x => x), proxy => class extends proxy { }];
                        [class { }, () => 1, {}, []].flatMap(target => calls.map(call => {
                            try { return String(call(revoked(target))); } catch (e) { return `${e.name}: ${e.message}`; }
                        })).join('\\n')""");
    }

}
