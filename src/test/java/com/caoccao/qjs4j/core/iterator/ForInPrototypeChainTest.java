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

package com.caoccao.qjs4j.core.iterator;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.JSObject;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.assertj.core.api.Assertions.*;

/** The keys of for-in loops along prototype chains, with and without proxies. */
public class ForInPrototypeChainTest extends BaseJavetTest {
    @Test
    @Timeout(60)
    public void testChainThatTheHostHasClosed() {
        JSObject first = context.createJSObject();
        JSObject second = context.createJSObject();
        first.set("a", context.eval("1"));
        second.set("b", context.eval("2"));
        first.setPrototype(second);
        second.setPrototype(first);
        context.getGlobalObject().set("cyclic", first);
        assertThat(context.eval("""
                let result;
                try { for (const key in cyclic); } catch (e) { result = e.name + ': ' + e.message; }
                result""").toString()).isEqualTo("RangeError: Cyclic prototype chain");
    }

    @Test
    @Timeout(60)
    public void testEndlessChains() {
        assertStringWithJavet("""
                const proxy = new Proxy({ a: 1 }, {});
                Object.setPrototypeOf(proxy, proxy);
                let result = '';
                try { for (const key in proxy) { result += key; } } catch (e) { result += e.name + ': ' + e.message; }
                result""", """
                let calls = 0;
                const proxy = new Proxy({ a: 1 }, { getPrototypeOf() { calls++; return proxy; } });
                let result = '';
                try { for (const key in proxy) { result += key; } } catch (e) { result += e.name + ': ' + e.message; }
                result + calls""", """
                let calls = 0;
                const proxy = new Proxy({}, { getPrototypeOf() { calls++; return new Proxy({}, this); } });
                let result = '';
                try { for (const key in proxy) { result += key; } } catch (e) { result += e.name + ': ' + e.message; }
                result + calls""", """
                let calls = 0;
                const proxy = new Proxy({}, { getPrototypeOf() { return calls++ < 1000 ? proxy : { last: 1 }; } });
                let result = '';
                for (const key in proxy) { result += key; }
                result + calls""");
    }

    @Test
    public void testLongChain() {
        assertStringWithJavet("""
                let object = { last: 1, hidden: 1 };
                for (let i = 0; i < 50000; i++) { object = Object.create(object); }
                Object.defineProperty(object, 'hidden', { value: 1 }).first = 1;
                let result = '';
                for (const key in object) { result += key; }
                result""");
    }

    @Test
    public void testLoopOverAnObjectEndsAtTheFirstProxy() {
        // As in V8. The specification has the keys behind the proxy as well.
        assertStringWithJavet("""
                const proxy = new Proxy({ a: 1 }, { getPrototypeOf() { return { b: 1 }; } });
                const keys = [];
                for (const key in Object.create(proxy, { own: { value: 1, enumerable: true } })) { keys.push(key); }
                for (const key in Object.create(Object.create(proxy))) { keys.push(key); }
                for (const key in proxy) { keys.push(key); }
                keys.join()""",
                """
                        const log = [];
                        const handler = { getPrototypeOf(target) { log.push('prototype'); return Reflect.getPrototypeOf(target); }, ownKeys(target) { log.push('keys'); return Reflect.ownKeys(target); } };
                        const proxy = new Proxy(Object.create(new Proxy({ b: 1 }, handler), { a: { value: 1, enumerable: true } }), handler);
                        for (const key in Object.create(proxy)) { log.push(key); }
                        log.join()""",
                """
                        const proxy = new Proxy({ a: 1 }, {});
                        const object = Object.create(proxy);
                        Object.setPrototypeOf(proxy, object);
                        const keys = [];
                        for (const key in object) { keys.push(key); }
                        keys.join()""",
                """
                        const object = Object.create(new Proxy({ a: 1 }, { getPrototypeOf() { throw new Error('prototype'); } }));
                        let result = '';
                        try { for (const key in object) { result += key; } } catch (e) { result += e.message; }
                        result""",
                """
                        Object.setPrototypeOf(String.prototype, new Proxy({ a: 1 }, { getPrototypeOf() { return { b: 1 }; } }));
                        const keys = [];
                        for (const key in 'xy') { keys.push(key); }
                        keys.join()""");
    }

    @Test
    public void testProxyIsAskedForAPropertyWhenTheLoopReachesIt() {
        assertStringWithJavet(
                """
                        const log = [];
                        const handler = new Proxy({}, { get(target, trap) { log.push(trap); } });
                        const proxy = new Proxy(Object.create({ c: 1 }, { a: { value: 1, enumerable: true }, b: { value: 1 } }), handler);
                        for (const key in proxy) { log.push(key); }
                        log.join()""",
                """
                        const proxy = new Proxy({ a: 1, b: 2 }, { getOwnPropertyDescriptor(target, key) { if (key === 'b') { throw new Error('b'); } return Reflect.getOwnPropertyDescriptor(target, key); } });
                        let result = '';
                        for (const key in proxy) { result += key; break; }
                        try { for (const key in proxy) { result += key; } } catch (e) { result += 'error ' + e.message; }
                        result""",
                """
                        const proxy = new Proxy({ a: 1 }, { ownKeys() { return ['a', 'inherited']; } });
                        Object.setPrototypeOf(proxy, { inherited: 1, last: 1 });
                        const keys = [];
                        for (const key in proxy) { keys.push(key); }
                        keys.join()""");
    }
}
