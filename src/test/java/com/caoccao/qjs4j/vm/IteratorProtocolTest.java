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

package com.caoccao.qjs4j.vm;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/**
 * The iteration protocol as {@code for...of}, {@code for await}, {@code yield*}, spread, destructuring and the
 * built-ins that iterate run it: a callable proxy is a method like a function, an iterator method's result that is not
 * an object and a {@code next} that is not callable fail with V8's messages, the latter when it is called, and a sync
 * iterator behind {@code for await} or {@code yield*} is closed when its step fails. Compared with V8.
 */
public class IteratorProtocolTest extends BaseJavetTest {
    @Test
    public void testACallableProxyIsAnIterationMethod() {
        assertStringWithJavet(
                """
                        (async () => {
                          const out = [];
                          const proxied = fn => new Proxy(fn, {});
                          let n = 0;
                          const asyncIt = { [Symbol.asyncIterator]() { return this; },
                            next: proxied(function () { return Promise.resolve(n++ ? { done: true } : { value: 7, done: false }); }) };
                          for await (const x of asyncIt) out.push(x);
                          let m = 0;
                          const syncIt = { [Symbol.iterator]() { return this; },
                            next: proxied(function () { return m++ ? { done: true } : { value: 8, done: false }; }) };
                          for await (const x of syncIt) out.push(x);
                          out.push(JSON.stringify([...{ [Symbol.iterator]: proxied(function* () { yield 1; }) }]));
                          out.push(new Map({ [Symbol.iterator]: proxied(function* () { yield [1, 2]; }) }).get(1));
                          out.push(JSON.stringify(Object.fromEntries({ [Symbol.iterator]: proxied(function* () { yield ['a', 2]; }) })));
                          out.push((await Promise.all({ [Symbol.iterator]: proxied(function* () { yield 3; }) })).join());
                          const [x] = { [Symbol.iterator]: proxied(function* () { yield 4; }) };
                          out.push(x);
                          out.push(JSON.stringify([...{ [Symbol.iterator]() {
                            return { d: 0, next: proxied(function () { return this.d++ ? { done: true } : { value: 5 }; }) };
                          } }]));
                          out.push(new Set({ [Symbol.iterator]() {
                            return { d: 0, next: proxied(function () { return this.d++ ? { done: true } : { value: 6 }; }) };
                          } }).has(6));
                          return out.join();
                        })()""");
    }

    @Test
    public void testASpreadReadsNextOnce() {
        assertStringWithJavet(
                """
                        const out = [];
                        try { [...{ [Symbol.iterator]() { return { get next() { throw new Error('next getter'); } }; } }]; }
                        catch (e) { out.push(e.message); }
                        try { [...{ [Symbol.iterator]() { return { next: 1 }; } }]; } catch (e) { out.push(e instanceof TypeError); }
                        try { new Map({ [Symbol.iterator]() { return 5; } }); } catch (e) { out.push(e instanceof TypeError); }
                        out.join()""");
    }

    @Test
    public void testASyncIteratorBehindAnAsyncLoopIsClosedWhenItsStepFails() {
        // V8 closes the sync iterator when next() throws, its result is not an object, or reading done or a not-done
        // value throws, as it does when the value rejects; a done result's rejected value closes nothing.
        assertStringWithJavet("""
                (async () => {
                  const results = [];
                  const source = (r, next) => ({ [Symbol.iterator]() { return this; }, next,
                    return() { r.push('return'); return {}; } });
                  const cases = [
                    ['next throws', () => { throw new Error('snt'); }],
                    ['done throws', () => ({ get done() { throw new Error('sd'); } })],
                    ['value throws', () => ({ done: false, get value() { throw new Error('sv'); } })],
                    ['done value throws', () => ({ done: true, get value() { throw new Error('dv'); } })],
                    ['not an object', () => 3],
                    ['value rejects', () => ({ done: false, value: Promise.reject(new Error('rv')) })],
                    ['done value rejects', () => ({ done: true, value: Promise.reject(new Error('drv')) })]
                  ];
                  for (const [label, next] of cases) {
                    const loop = [];
                    try { for await (const x of source(loop, next)) ; } catch (e) { loop.push(e.message); }
                    const delegated = [];
                    try { await (async function* () { yield* source(delegated, next); })().next(); }
                    catch (e) { delegated.push(e.message); }
                    results.push(label + ': ' + loop.join() + ' / ' + delegated.join());
                  }
                  return results.join(' | ');
                })()""");
    }

    @Test
    public void testDelegationAndLoopsReportProtocolErrorsAsV8Does() {
        assertStringWithJavet(
                """
                        (async () => {
                          const errors = [];
                          const runAsync = async thunk => { try { await thunk(); errors.push('no error'); } catch (e) { errors.push(String(e)); } };
                          const runSync = thunk => { try { thunk(); errors.push('no error'); } catch (e) { errors.push(String(e)); } };
                          await runAsync(() => (async function* () { yield* { [Symbol.iterator]() { return { next: 1 }; } }; })().next());
                          await runAsync(() => (async function* () { yield* { [Symbol.asyncIterator]() { return { next: 1 }; } }; })().next());
                          await runAsync(() => (async function* () { yield* { [Symbol.asyncIterator]() { return 2; } }; })().next());
                          await runAsync(() => (async function* () { yield* { [Symbol.iterator]() { return 2; } }; })().next());
                          runSync(() => (function* () { yield* { [Symbol.iterator]() { return 2; } }; })().next());
                          runSync(() => (function* () { yield* { [Symbol.iterator]() { return { next: 1 }; } }; })().next());
                          runSync(() => (function* () { yield* { [Symbol.iterator]() { return {}; } }; })().next());
                          runSync(() => { for (const x of { [Symbol.iterator]() { return 2; } }) ; });
                          runSync(() => { for (const x of { [Symbol.iterator]() { return { next: 1 }; } }) ; });
                          runSync(() => { for (const x of { [Symbol.iterator]() { return { next: 'n' }; } }) ; });
                          runSync(() => { for (const x of { [Symbol.iterator]() { return { next: null }; } }) ; });
                          runSync(() => { for (const x of { [Symbol.iterator]() { return { next: true }; } }) ; });
                          runSync(() => { for (const x of { [Symbol.iterator]() { return { next: {} }; } }) ; });
                          await runAsync(async () => { for await (const x of { [Symbol.asyncIterator]() { return 2; } }) ; });
                          await runAsync(async () => { for await (const x of { [Symbol.asyncIterator]() { return { next: 1 }; } }) ; });
                          await runAsync(async () => { for await (const x of { [Symbol.iterator]() { return { next: 1 }; } }) ; });
                          await runAsync(async () => { for await (const x of { [Symbol.iterator]() { return 2; } }) ; });
                          await runAsync(async () => { for await (const x of { [Symbol.asyncIterator]() { return {}; } }) ; });
                          runSync(() => [...{ [Symbol.iterator]() { return 2; } }]);
                          runSync(() => { const [a] = { [Symbol.iterator]() { return { next: 1 }; } }; });
                          return errors.join(' | ');
                        })()""");
    }
}
