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

package com.caoccao.qjs4j.vm.opcode;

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
    public void testABuiltInClosesTheIteratorWhenItsCallbackThrowsAndNotWhenAStepFails() {
        // A throwing callback closes the iterator, and the callback's error wins over anything return() does; a step
        // that throws leaves it open.
        assertStringWithJavet(
                """
                        const log = [];
                        const step = () => ({ value: 1, done: false });
                        const sources = [
                          () => ({ [Symbol.iterator]() { return { next: step, return() { log.push('return'); return {}; } }; } }),
                          () => ({ [Symbol.iterator]() { return { next: step, return() { throw new Error('return'); } }; } }),
                          () => ({ [Symbol.iterator]() { return { next: step, get return() { throw new Error('getter'); } }; } }),
                          () => ({ [Symbol.iterator]() { return { next: step, return: 1 }; } }),
                        ];
                        const failing = [
                          () => ({ [Symbol.iterator]() { return { next() { return { done: false, get value() { throw new Error('value'); } }; },
                            return() { log.push('closed after value'); return {}; } }; } }),
                          () => ({ [Symbol.iterator]() { return { next() { throw new Error('next'); },
                            return() { log.push('closed after next'); return {}; } }; } }),
                        ];
                        for (const groupBy of [Map.groupBy, Object.groupBy]) {
                          for (const source of sources) {
                            try { groupBy(source(), () => { throw new Error('callback'); }); } catch (e) { log.push(e.message); }
                          }
                          for (const source of failing) {
                            try { groupBy(source(), x => x); } catch (e) { log.push(e.message); }
                          }
                        }
                        log.join()""");
    }

    @Test
    public void testABuiltInReadsNextOnce() {
        assertStringWithJavet(
                """
                        let reads = 0;
                        const iterable = () => ({
                          [Symbol.iterator]() {
                            let i = 0;
                            return { get next() { reads++; return () => (i < 3 ? { value: ['k' + i, i++], done: false } : { done: true }); } };
                          },
                        });
                        const operations = [
                          source => [...source],
                          source => Map.groupBy(source, x => x[0]),
                          source => Object.groupBy(source, x => x[0]),
                          source => Object.fromEntries(source),
                          source => Uint8Array.from(source),
                          source => new Uint8Array(source),
                          source => new AggregateError(source),
                          source => new Set(source),
                          source => new Map(source),
                          source => Array.from(source),
                          source => Promise.all(source),
                        ];
                        const counts = operations.map(operation => {
                          reads = 0;
                          operation(iterable());
                          return reads;
                        });
                        counts.join()""");
    }

    @Test
    public void testABuiltInReportsAProtocolErrorWithV8sMessage() {
        assertErrorWithJavet("Map.groupBy(5, x => x)", "Object.groupBy({}, x => x)", "Object.fromEntries(true)",
                "new AggregateError(null)", "new AggregateError(undefined)", "new Set(1n)", "new Map(Symbol())",
                "new WeakSet({ [Symbol.iterator]: 1 })",
                "Map.groupBy({ get [Symbol.iterator]() { throw new Error('getter'); } }, x => x)",
                "Object.groupBy({ [Symbol.iterator]() { return 5; } }, x => x)",
                "Map.groupBy({ [Symbol.iterator]() { return { next: 1 }; } }, x => x)",
                "Object.fromEntries({ [Symbol.iterator]() { return { next: 'n' }; } })",
                "new AggregateError({ [Symbol.iterator]() { return { next() { return 1; } }; } })",
                "new Set({ [Symbol.iterator]() { return { next() { return 'r'; } }; } })",
                "Array.from({ [Symbol.iterator]() { return { next: null }; } })",
                "Uint8Array.from({ [Symbol.iterator]() { return { next: 1 }; } })",
                "Uint8Array.from({ [Symbol.iterator]: 1 })", "new Uint8Array({ [Symbol.iterator]: 1 })",
                "new Uint8Array({ [Symbol.iterator]() { return 5; } })",
                "new Uint8Array({ [Symbol.iterator]() { return { next: true }; } })", """
                        const array = [1, 2];
                        Object.defineProperty(array, 1, { get() { throw new Error('element'); } });
                        [...array]""");
        assertStringWithJavet("Promise.all(5).catch(e => e.constructor.name + ': ' + e.message)",
                "Promise.race(undefined).catch(e => e.constructor.name + ': ' + e.message)",
                "Promise.any({ [Symbol.iterator]() { return { next: 1 }; } }).catch(e => e.constructor.name + ': ' + e.message)",
                "Promise.allSettled({ [Symbol.iterator]() { return { next() { return 2; } }; } }).catch(e => e.message)");
    }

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
    public void testAnEngineIteratorIsSteppedByTheNextItsRecordRead() {
        assertStringWithJavet("""
                const sources = {
                  array: () => [1, 2].values(),
                  set: () => new Set([1, 2]).values(),
                  map: () => new Map([[1, 1], [2, 2]]).keys(),
                  string: () => '12'[Symbol.iterator](),
                  generator: () => (function* () { yield 1; yield 2; })(),
                };
                const withOwnNext = (create, value) => {
                  const iterator = create();
                  let steps = 0;
                  iterator.next = () => (steps++ ? { done: true } : { value, done: false });
                  return iterator;
                };
                (async () => {
                  const results = [];
                  for (const [kind, create] of Object.entries(sources)) {
                    const make = () => withOwnNext(create, 7);
                    results.push(kind + ': ' + JSON.stringify([
                      [...make()],
                      [...Map.groupBy(make(), x => x).keys()],
                      Object.keys(Object.groupBy(make(), x => x)),
                      Object.fromEntries(withOwnNext(create, ['k', 7])),
                      Math.max(...make()),
                      Array.from(Uint8Array.from(make())),
                      Array.from(new Uint8Array(make())),
                      new AggregateError(make()).errors,
                      [...new Set(make())],
                      Array.from(make()),
                      await Promise.all(make()),
                    ]));
                  }
                  return results.join(' | ');
                })()""", """
                const prototypes = {
                  array: Object.getPrototypeOf([].values()),
                  set: Object.getPrototypeOf(new Set().values()),
                  map: Object.getPrototypeOf(new Map().keys()),
                  string: Object.getPrototypeOf(''[Symbol.iterator]()),
                  generator: Object.getPrototypeOf(Object.getPrototypeOf((function* () {})())),
                };
                let calls = 0;
                for (const prototype of Object.values(prototypes)) {
                  const next = prototype.next;
                  prototype.next = function () { calls++; return next.call(this); };
                }
                const operations = {
                  spread: source => [...source],
                  'Map.groupBy': source => Map.groupBy(source, x => x),
                  'Object.groupBy': source => Object.groupBy(source, x => x),
                  'Uint8Array.from': source => Uint8Array.from(source),
                  'new Uint8Array': source => new Uint8Array(source[Symbol.iterator]()),
                  AggregateError: source => new AggregateError(source),
                  'new Set': source => new Set(source),
                  'Array.from': source => Array.from(source),
                  'Promise.all': source => Promise.all(source),
                };
                const sources = {
                  array: () => [1, 2],
                  set: () => new Set([1, 2]),
                  map: () => new Map([[1, 1], [2, 2]]).keys(),
                  string: () => '12',
                  generator: () => (function* () { yield 1; yield 2; })(),
                };
                const counts = [];
                for (const [name, operation] of Object.entries(operations)) {
                  for (const [kind, create] of Object.entries(sources)) {
                    calls = 0;
                    operation(create());
                    counts.push(name + ' ' + kind + ' ' + calls);
                  }
                }
                calls = 0;
                Object.fromEntries([['a', 1], ['b', 2]]);
                counts.push('Object.fromEntries array ' + calls);
                counts.join(', ')""");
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
    public void testAStringIsIteratedThroughItsPrototypesIteratorMethod() {
        assertStringWithJavet("""
                String.prototype[Symbol.iterator] = function* () { yield 'X'; yield typeof this; };
                (async () => JSON.stringify([
                  [...'ab'],
                  [...Map.groupBy('ab', x => x).keys()],
                  Object.keys(Object.groupBy('ab', x => x)),
                  new AggregateError('ab').errors,
                  [...new Set('ab')],
                  Array.from('ab'),
                  await Promise.all('ab'),
                ]))()""", """
                String.prototype[Symbol.iterator] = function* () { yield ['k', typeof this]; };
                JSON.stringify(Object.fromEntries('ab'))""", """
                String.prototype[Symbol.iterator] = function* () { yield 7; yield this.length; };
                JSON.stringify(Array.from(Uint8Array.from('ab')))""", """
                Number.prototype[Symbol.iterator] = function* () { yield typeof this; };
                (async () => JSON.stringify([
                  [...5],
                  [...Map.groupBy(5, x => x).keys()],
                  Object.keys(Object.groupBy(5, x => x)),
                  new AggregateError(5).errors,
                  [...new Set(5)],
                  Array.from(5),
                  await Promise.all(5),
                ]))()""", """
                const original = String.prototype[Symbol.iterator];
                const receivers = [];
                Object.defineProperty(String.prototype, Symbol.iterator, {
                  get() { 'use strict'; receivers.push(typeof this); return original; },
                  configurable: true,
                });
                const values = [
                  ...'ab',
                  ...Map.groupBy('cd', x => x).keys(),
                  ...Object.keys(Object.groupBy('ef', x => x)),
                  ...new AggregateError('gh').errors,
                  ...new Set('ij'),
                  ...Uint8Array.from('12'),
                ];
                values.join('') + ' ' + receivers.join()""",
                "JSON.stringify([[...'\\u{1F600}a'], new AggregateError('\\u{1F600}a').errors, Array.from('\\u{1F600}a')])");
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
