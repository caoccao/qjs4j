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
package com.caoccao.qjs4j.core.property;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.JSObject;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.assertj.core.api.Assertions.*;

/** Walks along prototype chains with proxies, which can be endless. */
public class PrototypeWalkTest extends BaseJavetTest {
    @Test
    @Timeout(60)
    public void testChainsThatTheHostHasClosed() {
        // The host can close a chain without a proxy. The loop need not lead back to where the walk starts.
        for (int length : new int[]{1, 2, 3, 100}) {
            JSObject last = context.createJSObject();
            JSObject first = last;
            for (int i = 1; i < length; i++) {
                JSObject object = context.createJSObject();
                object.setPrototype(first);
                first = object;
            }
            last.setPrototype(first);
            JSObject start = context.createJSObject();
            start.setPrototype(first);
            context.getGlobalObject().set("start", start);
            assertThat(context
                    .eval("""
                            (() => {
                              const errors = [];
                              for (const walk of [() => start instanceof Array, () => Array.prototype.isPrototypeOf(start), () => { for (const key in start); }]) {
                                try { errors.push(walk()); } catch (e) { errors.push(e.name + ': ' + e.message); }
                              }
                              return errors.join();
                            })()""")
                    .toString()).as("cycle of %d", length).isEqualTo(
                            "RangeError: Cyclic prototype chain,RangeError: Cyclic prototype chain,RangeError: Cyclic prototype chain");
        }
    }

    @Test
    @Timeout(60)
    public void testEndlessChains() {
        assertStringWithJavet(
                """
                        const named = new Proxy({}, { getPrototypeOf() { return named; } });
                        const cyclic = new Proxy({}, {});
                        cyclic.__proto__ = cyclic;
                        const fresh = new Proxy({}, { getPrototypeOf() { return new Proxy({}, this); } });
                        const errors = [];
                        for (const proxy of [named, cyclic, fresh, Object.create(named)]) {
                          for (const walk of [() => proxy instanceof Object, () => Array.prototype.isPrototypeOf(proxy), () => Reflect.apply(Function.prototype[Symbol.hasInstance], Array.bind(), [proxy])]) {
                            try { errors.push(walk()); } catch (e) { errors.push(e.name + e.message); }
                          }
                        }
                        errors.join()""",
                """
                        const proxy = new Proxy({ next() {} }, { getPrototypeOf() { return proxy; } });
                        const errors = [];
                        for (const walk of [() => Object.prototype.__lookupGetter__.call(proxy, 'x'), () => Object.prototype.__lookupSetter__.call(proxy, 'x'), () => Iterator.from(proxy)]) {
                          try { walk(); errors.push('done'); } catch (e) { errors.push(e.name); }
                        }
                        errors.join()""");
    }

    @Test
    public void testErrorsOfTraps() {
        assertStringWithJavet(
                """
                        const errors = [];
                        for (const getPrototypeOf of [() => { throw new RangeError('script'); }, String.prototype.repeat.bind('x', -1), () => 5]) {
                          const proxy = new Proxy({ next() {} }, { getPrototypeOf });
                          for (const walk of [() => proxy instanceof Array, () => Array.prototype.isPrototypeOf(proxy), () => proxy.__lookupGetter__('x'), () => Iterator.from(proxy)]) {
                            try { walk(); errors.push('done'); } catch (e) { errors.push(e.name); }
                          }
                        }
                        errors.join()""");
    }

    @Test
    public void testLimitOfProxies() {
        // The walk passes 102,400 proxies and no more.
        assertStringWithJavet("""
                const results = [];
                for (const length of [1000, 102399, 102400]) {
                  let calls = 0;
                  const proxy = new Proxy({}, { getPrototypeOf() { return calls++ < length ? proxy : null; } });
                  try { results.push(proxy instanceof Array); } catch (e) { results.push(e.name); }
                  results.push(calls);
                }
                results.join()""");
    }

    @Test
    public void testReceiversThatAreNoLinksOfTheirChain() {
        assertStringWithJavet(
                """
                        [
                          Object.prototype.isPrototypeOf.call(5, {}), Object.prototype.isPrototypeOf.call(null, 5), Array.prototype.isPrototypeOf(Array.prototype),
                          Iterator.from(Iterator.prototype) === Iterator.prototype, Iterator.from([].values()) instanceof Iterator
                        ].join()""",
                """
                        try { Object.prototype.isPrototypeOf.call(undefined, {}); } catch (e) { e.message; }""");
    }

    @Test
    @Timeout(60)
    public void testStackTracesRunNoTraps() {
        assertStringWithJavet(
                """
                        let calls = 0;
                        const place = () => new Error('x').stack.split('\\n')[2].trim().split(' (')[0];
                        class K { m() { return place(); } }
                        const trapped = new Proxy({ m() { return place(); } }, { getPrototypeOf() { calls++; return trapped; } });
                        [trapped.m(), new Proxy(new K(), {}).m(), Object.create(new Proxy(new K(), {})).m(), new K().m(), calls].join()""");
    }
}
