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

package com.caoccao.qjs4j.builtins.array;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.function.JSFunction;
import com.caoccao.qjs4j.core.function.JSNativeFunction;
import com.caoccao.qjs4j.core.iterator.JSAsyncIterator;
import com.caoccao.qjs4j.core.promise.JSPromise;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for Array constructor static methods.
 */
public class ArrayConstructorTest extends BaseJavetTest {

    private void assertElements(JSValue result, JSValue... expected) {
        JSArray array = result.asArray().orElseThrow();
        assertThat(array.getLength()).isEqualTo(expected.length);
        for (int i = 0; i < expected.length; i++) {
            assertThat(array.get(i)).as("element %d", i).isEqualTo(expected[i]);
        }
    }

    private JSPromise awaitFromAsync(JSValue... args) {
        JSPromise promise = ArrayConstructor.fromAsync(context, JSUndefined.INSTANCE, args).asPromise().orElseThrow();
        awaitPromise(promise);
        return promise;
    }

    private JSFunction doubleNumbers() {
        return new JSNativeFunction(context, "double", 1,
                (ctx, receiver, args) -> args[0] instanceof JSNumber num ? JSNumber.of(num.value() * 2) : args[0]);
    }

    private JSValue from(JSValue... args) {
        return ArrayConstructor.from(context, JSUndefined.INSTANCE, args);
    }

    private JSValue fulfilledFromAsync(JSValue... args) {
        JSPromise promise = awaitFromAsync(args);
        assertThat(promise.getState()).isEqualTo(JSPromise.PromiseState.FULFILLED);
        return promise.getResult();
    }

    @Test
    public void testFrom() {
        JSArray source = nativeArray(1, 2, 3);
        assertElements(from(source), nativeArguments(1, 2, 3));
        assertElements(from(new JSString("abc")), nativeArguments("a", "b", "c"));
        assertElements(from(nativeArray(1, 2), doubleNumbers()), nativeArguments(2, 4));

        JSFunction upper = new JSNativeFunction(context, "upper", 1, (ctx, receiver,
                args) -> args[0] instanceof JSString str ? new JSString(str.value().toUpperCase()) : args[0]);
        assertElements(from(new JSString("hello"), upper), nativeArguments("H", "E", "L", "L", "O"));
        assertElements(from(new JSArray(context)));
        assertElements(from(new JSString("")));
        assertPendingTypeError(from());
        assertElements(from(JSNumber.of(123)));
        assertPendingTypeError(from(source, new JSString("not a function")));
    }

    @Test
    public void testFromAcceptsCallableProxiesAndNamesProtocolErrorsAsV8Does() {
        assertStringWithJavet(
                """
                        JSON.stringify([
                          Array.from([1], new Proxy(x => x + 1, {})),
                          Array.from({ [Symbol.iterator]: new Proxy(function* () { yield 3; }, {}) }),
                          Array.from({ [Symbol.iterator]() {
                            return { n: 0, next: new Proxy(function () { return this.n++ ? { done: true } : { value: 4 }; }, {}) };
                          } }),
                          Array.from.call(function (n) { this.n = n; }, { length: 1, 0: 5 })
                        ])""",
                """
                        const errors = [];
                        for (const run of [
                          () => Array.from([1], 5),
                          () => Array.from({ [Symbol.iterator]: 5 }),
                          () => Array.from({ [Symbol.iterator]() { return 5; } }),
                          () => Array.from({ [Symbol.iterator]() { return {}; } }),
                          () => Array.from({ [Symbol.iterator]() { return { next() { return 3; } }; } }),
                          () => Array.from.call(function () { return Object.freeze({}); }, [1]),
                          () => Array.of.call(function () { return Object.freeze({}); }, 1)
                        ]) {
                          try { run(); errors.push('no error'); } catch (e) { errors.push(String(e)); }
                        }
                        errors.join(' | ')""");
    }

    @Test
    public void testFromAsync() {
        JSArray source = nativeArray(1, 2, 3);
        assertElements(fulfilledFromAsync(JSAsyncIterator.fromArray(source, context)), nativeArguments(1, 2, 3));
        assertElements(fulfilledFromAsync(nativeArray(10, 20)), nativeArguments(10, 20));
        assertElements(fulfilledFromAsync(nativeArray(1, 2), doubleNumbers()), nativeArguments(2, 4));
        assertElements(fulfilledFromAsync(new JSString("abc")), nativeArguments("a", "b", "c"));
        assertElements(fulfilledFromAsync(new JSArray(context)));
        assertThat(awaitFromAsync().getState()).isEqualTo(JSPromise.PromiseState.REJECTED);
        assertElements(fulfilledFromAsync(JSNumber.of(123)));
        assertThat(awaitFromAsync(source, new JSString("not a function")).getState())
                .isEqualTo(JSPromise.PromiseState.REJECTED);
    }

    @Test
    public void testFromAsyncAcceptsCallableProxies() {
        // A callable proxy is a mapper, an iterator method, a next method and a return method.
        assertStringWithJavet(
                """
                        (async () => {
                          const out = [];
                          out.push(JSON.stringify(await Array.fromAsync([1], new Proxy(x => x + 1, {}))));
                          out.push(JSON.stringify(await Array.fromAsync({ [Symbol.iterator]: new Proxy(function* () { yield 3; }, {}) })));
                          out.push(JSON.stringify(await Array.fromAsync({ [Symbol.asyncIterator]: new Proxy(async function* () { yield 4; }, {}) })));
                          let n = 0;
                          out.push(JSON.stringify(await Array.fromAsync({ [Symbol.asyncIterator]() { return this; },
                            next: new Proxy(function () { return n++ ? { done: true } : { value: 5 }; }, {}) })));
                          let closed = false;
                          const it = { [Symbol.asyncIterator]() { return this; }, next() { return { value: 1, done: false }; },
                            return: new Proxy(function () { closed = true; return {}; }, {}) };
                          try { await Array.fromAsync(it, () => { throw 'map'; }); } catch (e) { out.push(e + ' ' + closed); }
                          return out.join();
                        })()""");
    }

    @Test
    public void testFromAsyncAdoptsThenablesThroughPromiseResolution() {
        // An element, a mapped value and the finished result are each resolved as Await and the closure's return
        // resolve them: a thenable's then runs in a later job, a nested thenable is adopted too, and a promise
        // subclass is adopted through its own then.
        assertStringWithJavet("""
                const log = [];
                const p = Array.fromAsync({ length: 1, 0: {
                  then(resolve) { log.push('then'); resolve({ then(r) { r(9); } }); }
                }});
                log.push('after');
                p.then(a => log.join() + ' ' + JSON.stringify(a))""",
                """
                        (async () => {
                          const out = [];
                          out.push(JSON.stringify(await Array.fromAsync([1], x => ({ then(r) { r({ then(r2) { r2(x + 1); } }); } }))));
                          out.push(JSON.stringify(await Array.fromAsync({ length: 1, 0: { then: new Proxy(function (r) { r(6); }, {}) } })));
                          class P extends Promise { then(resolve) { resolve(12); } }
                          out.push(JSON.stringify(await Array.fromAsync({ length: 1, 0: P.resolve(1) })));
                          function Result() { return { then(resolve) { resolve(17); } }; }
                          out.push(JSON.stringify(await Array.fromAsync.call(Result, [])));
                          function Rejecting() { return { then(resolve, reject) { reject('rejected target'); } }; }
                          try { await Array.fromAsync.call(Rejecting, { length: 0 }); } catch (e) { out.push(e); }
                          let calls = 0;
                          const thenableResults = { [Symbol.asyncIterator]() { return this; },
                            next() { return calls++ ? { done: true } : { then(r) { r({ value: 5 }); } }; } };
                          out.push(JSON.stringify(await Array.fromAsync(thenableResults)));
                          return out.join(' | ');
                        })()""");
    }

    @Test
    public void testFromAsyncAwaitsFailuresAtEachStep() {
        // An await whose PromiseResolve throws, and a length that cannot be set.
        assertStringWithJavet(
                """
                        (async () => {
                          const out = [];
                          const poisoned = () => {
                            const p = Promise.resolve(1);
                            Object.defineProperty(p, 'constructor', { get() { throw new Error('constructor'); } });
                            return p;
                          };
                          const record = async run => { try { await run(); out.push('fulfilled'); } catch (e) { out.push(e.message); } };
                          await record(() => Array.fromAsync({ length: 1, 0: poisoned() }));
                          let closed = 0;
                          await record(() => Array.fromAsync({ [Symbol.asyncIterator]() { return this; },
                            next() { return poisoned(); }, return() { closed++; return {}; } }));
                          await record(() => Array.fromAsync([1], () => poisoned()));
                          await record(() => Array.fromAsync.call(function () {
                            return Object.defineProperty({}, 'length', { set(v) { throw new Error('length setter'); } });
                          }, []));
                          out.push('closed ' + closed);
                          return out.join();
                        })()""");
    }

    @Test
    public void testFromAsyncAwaitsInTheJobsV8Does() {
        // Every await is one PromiseResolve and one reaction: a step without a mapper continues at once, and the
        // result settles in the job that finds the iteration done. The tick counter shows each job.
        assertStringWithJavet("""
                (async () => {
                  const log = []; let tick = 0;
                  function clock() { if (++tick < 60) Promise.resolve().then(clock); }
                  Promise.resolve().then(clock);
                  const mk = () => { let n = 0; return { [Symbol.asyncIterator]() { return this; },
                    next() { log.push('n' + tick); return n++ < 2 ? { value: n } : { done: true }; } }; };
                  await Array.fromAsync(mk()); log.push('A' + tick);
                  await Array.fromAsync(mk(), x => x); log.push('B' + tick);
                  await Array.fromAsync(mk(), async x => x); log.push('C' + tick);
                  await Array.fromAsync([1, 2]); log.push('D' + tick);
                  await Array.fromAsync([Promise.resolve(1), 2], x => x); log.push('E' + tick);
                  await Array.fromAsync({ length: 2, 0: 1, 1: Promise.resolve(2) }); log.push('F' + tick);
                  await Array.fromAsync({ length: 2, 0: 1, 1: 2 }, async x => x); log.push('G' + tick);
                  await Array.fromAsync({ length: 1, 0: { then(r) { r(5); } } }); log.push('H' + tick);
                  await Array.fromAsync([{ then(r) { r(5); } }]); log.push('I' + tick);
                  await Array.fromAsync({ length: 0 }); log.push('J' + tick);
                  await Array.fromAsync.call(function () { return { then(r) { r(1); } }; }, []); log.push('K' + tick);
                  return log.join();
                })()""",
                """
                        (async () => {
                          const log = []; let tick = 0;
                          function clock() { if (++tick < 40) Promise.resolve().then(clock); }
                          Promise.resolve().then(clock);
                          const it = { [Symbol.asyncIterator]() { return this; }, next() { return { value: 1 }; },
                            return() { log.push('ret' + tick); return Promise.resolve({}); } };
                          try { await Array.fromAsync(it, () => { throw new Error('m'); }); } catch (e) { log.push('m' + tick); }
                          const it2 = { [Symbol.iterator]() { return this; }, next() { return { value: 1 }; },
                            return() { log.push('sret' + tick); return {}; } };
                          try { await Array.fromAsync(it2, () => { throw new Error('m'); }); } catch (e) { log.push('sm' + tick); }
                          const it3 = { [Symbol.iterator]() { return this; }, next() { return { value: 1 }; } };
                          try { await Array.fromAsync(it3, () => { throw new Error('m'); }); } catch (e) { log.push('nm' + tick); }
                          return log.join();
                        })()""");
    }

    @Test
    public void testFromAsyncClosesTheIteratorOnAnyFailureInTheLoop() {
        // As in V8: a failing next(), result, done or value closes the iterator, not only the mapper and the
        // definition; a failure before the loop, in the constructor, does not. A sync iterator is closed by its
        // wrapper as well, so its return() runs twice.
        assertStringWithJavet(
                """
                        (async () => {
                          const results = [];
                          const run = async (label, make, ...rest) => {
                            const r = [];
                            try { await Array.fromAsync(make(r), ...rest); r.push('fulfilled'); } catch (e) { r.push(e.message); }
                            results.push(label + ': ' + r.join());
                          };
                          const asyncSource = (r, next) => ({ [Symbol.asyncIterator]() { return this; }, next,
                            return() { r.push('return'); return {}; } });
                          const syncSource = (r, next) => ({ [Symbol.iterator]() { return this; }, next,
                            return() { r.push('return'); return {}; } });
                          await run('next rejects', r => asyncSource(r, () => Promise.reject(new Error('n'))));
                          await run('next throws', r => asyncSource(r, () => { throw new Error('nt'); }));
                          await run('not an object', r => asyncSource(r, () => 3));
                          await run('done throws', r => asyncSource(r, () => ({ get done() { throw new Error('d'); } })));
                          await run('value throws', r => asyncSource(r, () => ({ done: false, get value() { throw new Error('v'); } })));
                          await run('async mapper', r => asyncSource(r, () => ({ done: false, value: 1 })), async () => { throw new Error('am'); });
                          await run('sync value rejects', r => syncSource(r, () => ({ done: false, value: Promise.reject(new Error('rv')) })));
                          await run('sync next throws', r => syncSource(r, () => { throw new Error('snt'); }));
                          await run('sync done throws', r => syncSource(r, () => ({ get done() { throw new Error('sd'); } })));
                          await run('sync not an object', r => syncSource(r, () => 3));
                          await run('sync mapper', r => syncSource(r, () => ({ done: false, value: 1 })), () => { throw new Error('sm'); });
                          const r = [];
                          try {
                            await Array.fromAsync.call(function () { throw new Error('ctor'); }, asyncSource(r, () => ({ done: true })));
                          } catch (e) { r.push(e.message); }
                          results.push('constructor: ' + r.join());
                          const frozen = [];
                          try {
                            await Array.fromAsync.call(function () { return Object.freeze({}); }, asyncSource(frozen, () => ({ done: false, value: 1 })));
                          } catch (e) { frozen.push(e.message); }
                          results.push('definition: ' + frozen.join());
                          const readonly = [];
                          try {
                            await Array.fromAsync.call(function () { return Object.defineProperty({}, 'length', { value: 0, writable: false }); },
                              asyncSource(readonly, () => ({ done: true })));
                          } catch (e) { readonly.push(e.message); }
                          results.push('length: ' + readonly.join());
                          return results.join(' | ');
                        })()""");
    }

    @Test
    public void testFromAsyncReadsAStringAndAnOwnNextThroughTheProtocol() {
        // A primitive string is iterated by code point through String.prototype[Symbol.iterator], an override
        // included; an engine iterator is stepped through the `next` script gave it.
        assertStringWithJavet("""
                Array.fromAsync('😀a').then(a => a.length + ' ' + (a[0] === '😀'))""", """
                (async () => {
                  const original = String.prototype[Symbol.iterator];
                  String.prototype[Symbol.iterator] = function* () { yield 'x'; };
                  try { return (await Array.fromAsync('ab')).join(); }
                  finally { String.prototype[Symbol.iterator] = original; }
                })()""", """
                const it = [1][Symbol.iterator]();
                it.next = () => ({ done: true });
                Array.fromAsync({ [Symbol.iterator]: () => it }).then(a => String(a.length))""");
    }

    @Test
    public void testFromAsyncRejectsAfterTheIteratorIsClosed() {
        // The iterator's return() is awaited before the rejection, whatever it gives: a promise settled later, a
        // thenable, or an error thrown while calling it. The mapper's errors close it the same way.
        assertStringWithJavet("""
                var log = [];
                var finish;
                var source = {
                  [Symbol.asyncIterator]() { return this; },
                  async next() { return { value: 1, done: false }; },
                  return() { log.push('return'); return new Promise(resolve => { finish = resolve; }); }
                };
                function Result() { return new Proxy({}, { defineProperty() { throw Error('define'); } }); }
                var defined = Array.fromAsync.call(Result, source).catch(e => log.push(e.message));
                (async () => {
                  for (var i = 0; i < 20; i++) await null;
                  log.push('finish');
                  finish({ done: true });
                  await defined;
                  return log.join();
                })()""", """
                var log = [];
                var source = () => ({
                  [Symbol.asyncIterator]() { return this; },
                  next() { return Promise.resolve({ value: 1, done: false }); },
                  return() { log.push('return'); return { then(r) { log.push('then'); r({ done: true }); } }; }
                });
                Promise.allSettled([
                  Array.fromAsync(source(), () => { throw Error('sync map'); }).catch(e => log.push(e.message)),
                  Array.fromAsync(source(), () => Promise.reject(Error('async map'))).catch(e => log.push(e.message))
                ]).then(() => log.join())""",
                """
                        var log = [];
                        var it = { [Symbol.asyncIterator]() { return this; }, next() { return Promise.resolve({ value: 0.5, done: false }); } };
                        it.return = function () { log.push('return'); return {}; };
                        // A native mapper's error closes the iterator too.
                        Array.fromAsync(it, BigInt).catch(e => log.join() + ' ' + e.name)""");
        // When return() itself throws, AsyncIteratorClose returns the original throw completion. V8 leaves this
        // promise pending, so it is not compared with V8.
        JSPromise closedWithAThrow = (JSPromise) context
                .eval("""
                        var log = [];
                        var throwingReturn = {
                          [Symbol.asyncIterator]() { return this; },
                          next() { return Promise.resolve({ value: 1, done: false }); },
                          return() { log.push('return throws'); throw Error('from return'); }
                        };
                        Array.fromAsync(throwingReturn, () => { throw Error('kept'); }).catch(e => log.push(e.message) && log.join())""");
        awaitPromise(closedWithAThrow);
        assertThat(closedWithAThrow.getResult().toString()).isEqualTo("return throws,kept");
        // A return() whose promise rejects is awaited, and the original error still wins; V8 leaves this pending too.
        JSPromise closedWithARejection = (JSPromise) context
                .eval("""
                        Array.fromAsync({ [Symbol.asyncIterator]() { return this; }, next() { return { value: 1 }; },
                          return() { return Promise.reject(new Error('close rejected')); } }, () => { throw new Error('mapper'); })
                          .catch(e => e.message)""");
        awaitPromise(closedWithARejection);
        assertThat(closedWithARejection.getResult().toString()).isEqualTo("mapper");
        // So does a native return() or return getter that fails, without an unhandled rejection of its own.
        JSPromise nativeCloseFailures = (JSPromise) context
                .eval("""
                        var source = (returnDescriptor) => {
                          var it = { [Symbol.asyncIterator]() { return this; }, next() { return Promise.resolve({ value: 0.5, done: false }); } };
                          Object.defineProperty(it, 'return', returnDescriptor);
                          return it;
                        };
                        Promise.allSettled([
                          Array.fromAsync(source({ get: Symbol.prototype.valueOf }), BigInt),
                          Array.fromAsync(source({ value: Symbol.prototype.valueOf }), BigInt)
                        ]).then(results => results.map(r => r.status + ' ' + r.reason.name).join())""");
        awaitPromise(nativeCloseFailures);
        assertThat(nativeCloseFailures.getResult().toString()).isEqualTo("rejected RangeError,rejected RangeError");
    }

    @Test
    public void testFromAsyncRejectsFailedMappedPropertyDefinition() {
        JSPromise promise = context.eval("""
                Array.fromAsync.call(function () { return Object.freeze({}); },
                    {length: 1, 0: Promise.resolve(3)}, async value => value + 1)
                """).asPromise().orElseThrow();
        awaitPromise(promise);
        assertThat(promise.getState()).isEqualTo(JSPromise.PromiseState.REJECTED);
        assertTypeError(promise.getResult());
    }

    @Test
    public void testFromAsyncRejectsWhenConstructingMappingOrSettingTheLengthFails() {
        // Construct(C), a mapper and the final Set(A, "length", k, true) reject the promise when they fail: a setter's
        // error, a length it cannot write, a proxy that breaks its invariant, a native function's pending error.
        assertStringWithJavet(
                """
                                          (async () => {
                                            const out = [];
                                            const throwing = function () { return Object.defineProperty({}, 'length', { set(v) { throw new Error('len ' + v); } }); };
                                            const readOnly = function () { return Object.defineProperty({}, 'length', { value: 0, writable: false }); };
                                            try { await Array.fromAsync.call(throwing, [1, 2]); } catch (e) { out.push(e.message); }
                                            try { await Array.fromAsync.call(throwing, { length: 1, 0: 1 }); } catch (e) { out.push(e.message); }
                                            try { await Array.fromAsync.call(readOnly, [1]); } catch (e) { out.push(e.constructor.name + ': ' + e.message); }
                                    const lying = function () {
                                      return new Proxy(Object.defineProperty({}, 'length', { value: 0 }), { set() { return true; } });
                                    };
                                    try { await Array.fromAsync.call(lying, [1]); } catch (e) { out.push(e.constructor.name); }
                              // A native mapper reports its error as a pending exception, from an array-like and an iterable.
                        try { await Array.fromAsync({ length: 1, 0: 1 }, Symbol.prototype.valueOf); } catch (e) { out.push(e.constructor.name); }
                        try { await Array.fromAsync([1], Symbol.prototype.valueOf); } catch (e) { out.push(e.constructor.name); }
                        // Construct(C) fails before any element: Promise without an executor.
                              try { await Array.fromAsync.call(Promise, []); } catch (e) { out.push(e.message); }
                              try { await Array.fromAsync.call(Promise, { length: 0 }); } catch (e) { out.push(e.message); }
                                            return out.join(' | ');
                                          })()""");
    }

    @Test
    public void testFromAsyncRejectsWithTheDefinitionsOwnError() {
        // A failed definition on an iterable's result closes the iterator and rejects with the trap's own error, or
        // a TypeError when the definition reported false.
        assertStringWithJavet("""
                var log = [];
                var iterable = () => ({ [Symbol.iterator]() {
                  return { next() { return { done: false, value: 1 }; }, return() { log.push('closed'); return {}; } };
                } });
                Promise.all([
                  Array.fromAsync.call(function () {
                    return new Proxy({}, { defineProperty() { throw new RangeError('trap'); } });
                  }, iterable()).catch(e => log.push('throwing trap ' + e.name + ': ' + e.message)),
                  Array.fromAsync.call(function () { return new Proxy({}, { defineProperty() { return false; } }); },
                    iterable()).catch(e => log.push('false trap ' + e.name)),
                  Array.fromAsync.call(function () { return Object.freeze({}); }, [1])
                    .catch(e => log.push('frozen ' + e.name))
                ]).then(() => log.sort().join());""");
    }

    @Test
    public void testFromAsyncRejectsWithV8sErrors() {
        assertStringWithJavet(
                """
                        (async () => {
                          const errors = [];
                          for (const run of [
                            () => Array.fromAsync([1], 5), () => Array.fromAsync([1], 'x'), () => Array.fromAsync([1], {}),
                            () => Array.fromAsync([1], null), () => Array.fromAsync([1], Symbol('s')),
                            () => Array.fromAsync([1], [1, 2]),
                            () => Array.fromAsync({ [Symbol.asyncIterator]: 5 }), () => Array.fromAsync({ [Symbol.iterator]: 5 }),
                            () => Array.fromAsync({ [Symbol.asyncIterator]() { return 5; } }),
                            () => Array.fromAsync({ [Symbol.iterator]() { return 5; } }),
                            () => Array.fromAsync({ [Symbol.asyncIterator]() { return {}; } }),
                            () => Array.fromAsync({ [Symbol.iterator]() { return {}; } }),
                            () => Array.fromAsync({ [Symbol.asyncIterator]() { return this; }, next() { return 3; } }),
                            () => Array.fromAsync({ [Symbol.iterator]() { return { next() { return 3; } }; } }),
                            () => Array.fromAsync(null), () => Array.fromAsync(undefined),
                            () => Array.fromAsync({ get [Symbol.asyncIterator]() { throw new Error('getter'); } }),
                            () => Array.fromAsync({ [Symbol.asyncIterator]() { throw new Error('opened'); } }),
                            () => Array.fromAsync({ [Symbol.asyncIterator]() { return this; }, get next() { throw new Error('next getter'); } }),
                            () => Array.fromAsync({ get length() { throw new Error('length'); } }),
                            () => Array.fromAsync({ length: 1, get 0() { throw new Error('element'); } }),
                            () => Array.fromAsync({ length: 1, 0: Promise.reject(new Error('rejected element')) }),
                            () => Array.fromAsync({ length: 1, 0: 1 }, () => { throw new Error('array-like mapper'); }),
                            () => Array.fromAsync({ length: 1, 0: 1 }, async () => { throw new Error('async array-like mapper'); }),
                            () => Array.fromAsync.call(function () { return Object.freeze({}); }, { length: 1, 0: 1 })
                          ]) {
                            try { await run(); errors.push('no error'); }
                            catch (e) { errors.push((e instanceof TypeError ? 'TypeError ' : '') + (e && e.message)); }
                          }
                          return errors.join(' | ');
                        })()""");
    }

    @Test
    public void testFromAsyncUsesLongLengthsAndChecksArrayCreate() {
        // The length is not narrowed to an int: index 0 is read, and a constructor gets the length as it is.
        // Only ArrayCreate, for a `this` that is not a constructor, has the Array limit.
        assertStringWithJavet(
                """
                        const source = { length: 2 ** 31, get 0() { throw 'first'; } };
                        Array.fromAsync.call(function () { return {}; }, source).then(x => 'len ' + x.length, e => 'err ' + e)""",
                """
                        Array.fromAsync.call(function (n) { throw 'ctor ' + n; }, { length: 2 ** 32 })
                          .then(x => 'len ' + x.length, e => 'err ' + e)""", """
                        Array.fromAsync.call({}, { length: 2 ** 32 }).then(x => 'len ' + x.length, e => 'err ' + e)""",
                """
                        Array.fromAsync.call({}, { length: 2, 0: 'a', 1: 'b' }).then(x => x.join())""");
    }

    @Test
    public void testFromAsyncWithAsyncGenerator() {
        assertStringWithJavet("""
                async function test() {
                  async function* gen() { yield* [0, 1, 2]; }
                  var result = await Array.fromAsync(gen());
                  return JSON.stringify(result);
                }
                test()""");
    }

    @Test
    public void testFromAsyncWithMapping() {
        assertStringWithJavet("""
                async function test() {
                  async function* gen() { yield* [1, 2, 3]; }
                  var result = await Array.fromAsync(gen(), function(v) { return v * 2; });
                  return JSON.stringify(result);
                }
                test()""");
    }

    @Test
    public void testFromAsyncWithNativeIterables() {
        assertStringWithJavet("""
                async function test() {
                  return JSON.stringify(await Array.fromAsync(new Set([1, 2, 3])));
                }
                test()""");
    }

    @Test
    public void testFromAsyncWritesEachResultAtItsIndex() {
        // A constructor may return an array that already holds elements, has a read-only length or cannot grow; the
        // result is written index by index and its length is set, as for any other object.
        assertStringWithJavet(
                """
                        var prefilled = [99];
                        var longer = [99, 98, 97];
                        var readOnlyLength = Object.defineProperty([], 'length', { writable: false, value: 0 });
                        var fixed = Object.preventExtensions([]);
                        var frozen = Object.freeze([1]);
                        function returning(value) { return function Result() { return value; }; }
                        Promise.allSettled([
                          Array.fromAsync.call(returning(prefilled), [42]),
                          Array.fromAsync.call(returning(longer), { length: 1, 0: 42 }),
                          Array.fromAsync.call(returning(longer.slice()), [41, 42]),
                          Array.fromAsync.call(returning(readOnlyLength), [42]),
                          Array.fromAsync.call(returning(fixed), [42]),
                          Array.fromAsync.call(returning(frozen), { length: 1, 0: 2 }),
                          Array.fromAsync.call(returning(Object.defineProperty({}, 'length', { value: 0, writable: false })), [])
                        ]).then(results => JSON.stringify([results.map(r => r.status === 'fulfilled'
                          ? JSON.stringify(r.value) : r.reason.name), prefilled === results[0].value]))""");
    }

    @Test
    public void testFromWithNativeIterables() {
        assertStringWithJavet("JSON.stringify(Array.from(new Set([1, 2, 2, 3])))",
                "JSON.stringify(Array.from(new Map([['a', 1], ['b', 2]])))");
    }

    @Test
    public void testGetSpecies() {
        // Normal case: returns thisArg
        JSObject arrayConstructor = new JSObject(context);
        var getSpecies = nativeMethod(ArrayConstructor::getSpecies);
        assertThat(getSpecies.call(arrayConstructor)).isEqualTo(arrayConstructor);

        // Normal case: with different thisArg
        JSObject customConstructor = new JSObject(context);
        assertThat(getSpecies.call(customConstructor)).isEqualTo(customConstructor);

        // Edge case: undefined thisArg
        assertThat(getSpecies.call(JSUndefined.INSTANCE).isUndefined()).isTrue();
    }

    @Test
    public void testGetSpeciesAccessorDescriptor() {
        assertBooleanWithJavet("""
                (() => {
                  const thisVal = {};
                  const desc = Object.getOwnPropertyDescriptor(Array, Symbol.species);
                  return typeof desc.get === 'function'
                    && desc.set === undefined
                    && desc.enumerable === false
                    && desc.configurable === true
                    && desc.get.name === 'get [Symbol.species]'
                    && typeof desc.get.call === 'function'
                    && desc.get.call(thisVal) === thisVal;
                })()
                """);
    }

    @Test
    public void testIsArray() {
        // Normal case: array
        JSArray arr = new JSArray(context);
        BuiltinAssertions isArray = builtin(ArrayConstructor::isArray);
        isArray.expectValue(JSBoolean.TRUE, arr);

        // Normal case: not array
        isArray.expectValue(JSBoolean.FALSE, "not array");

        isArray.expectValue(JSBoolean.FALSE, new JSObject(context));

        isArray.expectValue(JSBoolean.FALSE, JSNull.INSTANCE);

        // Edge case: no arguments
        isArray.expectValue(JSBoolean.FALSE);
    }

    @Test
    public void testOf() {
        var of = builtin(ArrayConstructor::of);
        assertElements(of.call(1, 2, 3), nativeArguments(1, 2, 3));
        assertElements(of.call());
        assertElements(of.call("hello"), new JSString("hello"));

        JSValue[] mixed = {JSNumber.of(1), new JSString("two"), JSBoolean.TRUE};
        assertElements(of.call(mixed), mixed);
        assertStringWithJavet("JSON.stringify(Array.of(...[1,2,3]))");
    }

    @Test
    public void testTypeof() {
        assertStringWithJavet("typeof Array;");
        assertIntegerWithJavet("Array.length;");
    }
}
