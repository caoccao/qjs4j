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
package com.caoccao.qjs4j.core;

import com.caoccao.qjs4j.BaseJavetTest;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.assertj.core.api.Assertions.*;

/** Calls that reach their function through proxies and bound functions, however many. */
@Timeout(120)
public class CallTargetChainTest extends BaseJavetTest {
    @Test
    public void testArgumentsOfManyBoundFunctions() {
        assertStringWithJavet("""
                function count(...values) { return [values.length, values[0], values[1], values.at(-1)].join(); }
                let bound = count;
                for (let i = 0; i < 2000; i++) { bound = bound.bind(null, i); }
                bound('last') + bound.length""", """
                function sum(a, b, c) { return `${this.name}${a}${b}${c}`; }
                let bound = sum.bind({ name: 'first' }, 1);
                for (let i = 0; i < 100000; i++) { bound = bound.bind({ name: 'other' }); }
                bound(2, 3) + bound.length""");
    }

    @Test
    public void testCallThroughBoundFunctions() {
        assertStringWithJavet(
                """
                        let bound = function(a) { return typeof this + a; };
                        for (let i = 0; i < 100000; i++) { bound = bound.bind({}); }
                        [bound(1), bound.call('x', 2), Reflect.apply(bound, 'x', [3]), ['a'].map(bound), typeof bound].join()""",
                """
                        let mixed = function(a) { return a * 2; };
                        for (let i = 0; i < 100000; i++) { mixed = i % 2 ? new Proxy(mixed, {}) : mixed.bind(null); }
                        String(mixed(21))""");
    }

    @Test
    public void testCallThroughProxies() {
        assertStringWithJavet(
                """
                        let proxy = function(a) { return `called with ${a}`; };
                        for (let i = 0; i < 200000; i++) { proxy = new Proxy(proxy, {}); }
                        [proxy(1), Reflect.apply(proxy, null, [2]), ['a'].map(proxy), 'b'.replace('b', proxy), typeof proxy].join()""",
                """
                        let proxy = function() { return 1; };
                        for (let i = 0; i < 200000; i++) { proxy = new Proxy(proxy, {}); }
                        String(Object.defineProperty({}, 'value', { get: proxy }).value)""");
    }

    @Test
    public void testConstructThroughProxiesAndBoundFunctions() {
        assertStringWithJavet("""
                class Point { constructor(x) { this.x = x; this.target = new.target.name; } }
                let proxy = Point;
                for (let i = 0; i < 200000; i++) { proxy = new Proxy(proxy, {}); }
                JSON.stringify(Reflect.construct(proxy, [1], Point))""",
                """
                        class Point { constructor(x) { this.x = x; this.target = new.target.name; } }
                        let bound = Point;
                        for (let i = 0; i < 100000; i++) { bound = bound.bind(null); }
                        JSON.stringify([new bound(1), Reflect.construct(bound, [2]), Reflect.construct(bound, [3], class Other { })])""",
                """
                        let proxy = Array;
                        for (let i = 0; i < 200000; i++) { proxy = new Proxy(proxy, {}); }
                        String(Reflect.construct(proxy, [1, 2], Array))""");
    }

    @Test
    public void testNameOfManyBoundFunctions() {
        assertStringWithJavet("""
                let bound = function name() { };
                for (let i = 0; i < 100000; i++) { bound = bound.bind(null); }
                [bound.name.length, bound.name.slice(-16), bound.name === bound.name].join()""", """
                const bound = (() => { }).bind().bind();
                const named = Object.defineProperty(() => { }, 'name', { value: 'given' }).bind();
                const nameless = Object.defineProperty(() => { }, 'name', { value: 1 }).bind();
                [bound.name, named.name, nameless.name].join('|')""");
    }

    @Test
    public void testNameThatWouldBeTooLong() {
        // The names stay ropes, which take next to no memory.
        assertStringWithJavet("""
                let part = 'n'.repeat(1024), name = '';
                for (let i = 0; i < 19; i++) { name += part; if (i < 18) { part += part; } }
                const longest = Object.defineProperty(() => { }, 'name', { value: name + 'n'.repeat(1000) });
                const shorter = Object.defineProperty(() => { }, 'name', { value: name + 'n'.repeat(994) });
                let result;
                try { longest.bind(); result = 'bound'; } catch (e) { result = e.name + ': ' + e.message; }
                [longest.name.length, result, shorter.bind().name.length].join()""");
    }

    @Test
    public void testRealmOfTheFunctionAtTheEnd() {
        // The prototype of the new object comes from the realm of new.target's function when it has none itself.
        try (JSContext other = context.getRuntime().createContext()) {
            JSValue function = other.eval("""
                    let target = function() { };
                    target.prototype = null;
                    for (let i = 0; i < 5000; i++) { target = i % 2 ? new Proxy(target, {}) : target.bind(); }
                    target""");
            context.getGlobalObject().set("target", function);
            JSObject created = (JSObject) context.eval("Reflect.construct(Object, [], target)");
            assertThat(created.getPrototype()).isSameAs(other.eval("Object.prototype"))
                    .isNotSameAs(context.eval("Object.prototype"));
        }
    }

    @Test
    public void testTrapsAlongTheChain() {
        assertStringWithJavet(
                """
                        const log = [];
                        let proxy = function(...values) { return `${this}:${values}`; };
                        for (let i = 0; i < 6; i++) {
                          const handler = i % 2 ? {} : { apply(target, receiver, values) { log.push(i); return Reflect.apply(target, receiver, [...values, i]); } };
                          proxy = new Proxy(proxy, handler).bind(i, 'b' + i);
                        }
                        log.push(proxy('a'));
                        log.join()""",
                """
                        const log = [];
                        const handler = new Proxy({}, { get(target, name) { log.push(name); } });
                        class Item { constructor(value) { this.value = value; } }
                        const proxy = new Proxy(new Proxy(Item, handler).bind(null, 1), handler);
                        log.push(new proxy().value);
                        try { proxy(); } catch (e) { log.push(e.name); }
                        log.join()""", """
                        const { proxy, revoke } = Proxy.revocable(() => 1, {});
                        const outer = new Proxy(new Proxy(proxy, {}).bind(), {});
                        const log = [typeof outer, outer()];
                        revoke();
                        log.push(typeof outer);
                        try { outer(); } catch (e) { log.push(e.message); }
                        try { new outer(); } catch (e) { log.push(e.name); }
                        log.join()""", """
                        const proxy = new Proxy(new Proxy(class { }, { construct() { return 1; } }), {});
                        let result;
                        try { new proxy(); } catch (e) { result = e.name; }
                        result""", """
                        const log = [];
                        const proxy = new Proxy({}, { get(target, name) { log.push(name); } });
                        for (const run of [() => proxy(), () => new proxy(), () => new Proxy(proxy, proxy)()]) {
                          try { run(); } catch (e) { log.push(e.name); }
                        }
                        log.join()""");
    }
}
