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

package com.caoccao.qjs4j.builtins.iterator;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.property.JSPropertyCache;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for Generator.prototype methods.
 */
public class GeneratorPrototypeTest extends BaseJavetTest {
    private void assertGeneratorThrowResult(JSValue result) {
        assertThat(result).isInstanceOfSatisfying(JSObject.class, error -> {
            assertThat(error.get("name")).isNotNull();
            assertThat(error.get("message")).isNotNull();
        });
        assertThat(context.getPendingException()).isNotNull();
    }

    @Test
    public void testAsyncDelegationAwaitsAThenableInALaterJob() {
        // An async iterator's thenable result is awaited as Await does: its then runs after the current job, a callable
        // proxy counts as a then, and a throw after the first resolution is ignored. A later next() awaits a thenable
        // result the same way.
        assertStringWithJavet(
                """
                        var log = [];
                        var it = {
                          [Symbol.asyncIterator]() { return this; },
                          next() { return { then(resolve) { log.push('then'); resolve({ done: false, value: 17 }); throw Error('late'); } }; }
                        };
                        var proxied = {
                          [Symbol.asyncIterator]() { return this; },
                          next() { return { then: new Proxy(function (resolve) { log.push('proxy then'); resolve({ done: false, value: 18 }); }, {}) }; }
                        };
                        var calls = 0;
                        var secondIsThenable = {
                          [Symbol.asyncIterator]() { return this; },
                          next() {
                            return ++calls === 1
                              ? { done: false, value: 'plain' }
                              : { then(resolve) { log.push('second then'); resolve({ done: true, value: 'end' }); } };
                          }
                        };
                        var first = (async function* () { yield* it; })().next().then(r => log.push(r.value), e => log.push(e.message));
                        var second = (async function* () { yield* proxied; })().next().then(r => log.push(r.value), e => log.push(e.message));
                        log.push('sync');
                        Promise.all([first, second]).then(() => {
                          var delegating = (async function* () { return yield* secondIsThenable; })();
                          return delegating.next().then(r => log.push(r.value)).then(() => delegating.next())
                            .then(r => log.push(r.value + ' ' + r.done));
                        }).then(() => log.join())""");
    }

    @Test
    public void testAsyncDelegationAwaitsOnlyAnAsyncIteratorsResult() {
        // yield* over a sync iterator awaits the result's value only; over an async iterator it awaits the result.
        assertStringWithJavet(
                """
                        var log = [];
                        function wrap(result) {
                          return (async function* () { yield* { [Symbol.iterator]() { return { next() { return result; } }; } }; })();
                        }
                        var thenable = { done: false, value: 1, then(resolve) { log.push('then called'); resolve({ done: true }); } };
                        var asyncThenable = { then(resolve) { log.push('async then'); resolve({ done: false, value: 4 }); } };
                        Promise.all([
                          wrap(thenable).next().then(v => log.push('thenable ' + JSON.stringify(v))),
                          wrap(Promise.resolve({ done: false, value: 2 })).next().then(v => log.push('promise ' + JSON.stringify(v))),
                          wrap({ done: false, value: Promise.resolve(3) }).next().then(v => log.push('value promise ' + JSON.stringify(v))),
                          (async function* () { yield* { [Symbol.asyncIterator]() { return { next() { return asyncThenable; } }; } }; })()
                            .next().then(v => log.push('async ' + JSON.stringify(v)))
                        ]).then(() => log.sort().join('\\n'));""");
    }

    @Test
    public void testAsyncDelegationPassesAnAsyncIteratorsValuesThrough() {
        // yield* over an async iterator awaits each result object but not the value in it, on every step, whether the
        // result is a promise or a plain object. A later result that is not an object, or whose done or value getter
        // throws, rejects the step.
        assertStringWithJavet(
                """
                            function delegateTo(results) {
                              var i = 0;
                              var it = { [Symbol.asyncIterator]() { return this; }, next() { return results[i++](); } };
                              return (async function* () { yield* it; })();
                            }
                            (async () => {
                              var out = [];
                              var promised = delegateTo([1, 2, 3].map(n => () => Promise.resolve({ done: false, value: Promise.resolve('v' + n) })));
                              var plain = delegateTo([1, 2, 3].map(n => () => ({ done: false, value: Promise.resolve('p' + n) })));
                              for (var k = 0; k < 3; k++) {
                                out.push(typeof (await promised.next()).value.then, typeof (await plain.next()).value.then);
                              }
                              var first = () => ({ done: false, value: 1 });
                              for (var second of [() => Promise.resolve(5), () => ({ get done() { throw Error('done getter'); } }),
                                () => ({ done: false, get value() { throw Error('value getter'); } }),
                        () => ({ get then() { throw Error('then getter'); } })]) {
                                var g = delegateTo([first, second]);
                                await g.next();
                                try { await g.next(); out.push('fulfilled'); } catch (e) { out.push(e.name + (e.name === 'TypeError' ? '' : ' ' + e.message)); }
                              }
                              return out.join();
                            })()""");
    }

    @Test
    public void testAsyncDelegationReadsASyncIteratorsReturnAndThrowResults() {
        // A sync delegate's return() and throw() results are read like next()'s: done and value, and the value is
        // awaited, but a then on the result object is never read.
        assertStringWithJavet(
                """
                        var end = { done: true, value: 'ok', get then() { throw Error('observed then'); } };
                        var sync = () => ({
                          [Symbol.iterator]() { return this; },
                          next() { return { done: false, value: 1 }; },
                          return() { return end; },
                          throw() { return end; }
                        });
                        (async () => {
                          var out = [];
                          for (var kind of ['return', 'throw']) {
                            var g = (async function* () { return yield* sync(); })();
                            await g.next();
                            try { out.push(kind + ' ' + JSON.stringify(await g[kind]('x'))); } catch (e) { out.push(kind + ' ' + e.message); }
                          }
                          var awaited = (async function* () {
                            return yield* {
                              [Symbol.iterator]() { return this; },
                              next() { return { done: false, value: 1 }; },
                              return(x) { return { done: true, value: Promise.resolve('awaited ' + x) }; }
                            };
                          })();
                          await awaited.next();
                          out.push('value ' + JSON.stringify(await awaited.return('r')));
                          return out.join(' | ');
                        })()""");
    }

    @Test
    public void testBasicYield() {
        assertIntegerWithJavet("function* gen() { yield 1; yield 2; yield 3; } var g = gen(); g.next().value");
    }

    @Test
    public void testCustomGenerator() {
        // Create a custom generator that yields specific values
        final int[] counter = {0};
        JSGenerator generator = JSGenerator.fromIteratorFunction(context, () -> {
            counter[0]++;
            if (counter[0] == 1) {
                return JSIterator.IteratorResult.of(context, new JSString("first"));
            } else if (counter[0] == 2) {
                return JSIterator.IteratorResult.of(context, new JSString("second"));
            } else {
                return JSIterator.IteratorResult.done(context);
            }
        });

        // Test the custom generator
        var next = builtin(GeneratorPrototype::next, generator);
        JSValue result = next.call();
        assertIteratorResult(result, new JSString("first"), false);

        result = next.call();
        assertIteratorResult(result, new JSString("second"), false);

        result = next.call();
        assertIteratorResult(result, JSUndefined.INSTANCE, true);
    }

    @Test
    public void testDelegatingPropagatesErrorsFromTheDelegate() {
        assertStringWithJavet(
                """
                        (() => {
                          const out = [];
                          const attempt = (f) => { try { f(); out.push('no error'); } catch (e) { out.push(String(e)); } };
                          function* a() { yield* { [Symbol.iterator]() { return { get next() { throw 'N'; } }; } }; }
                          attempt(() => a().next());
                          function* b() {
                            yield* { [Symbol.iterator]() { return this; }, next() { return { get done() { throw 'D'; } }; } };
                          }
                          attempt(() => b().next());
                          const r = { [Symbol.iterator]() { return this; }, next() { return { done: false }; }, get return() { throw 'R'; } };
                          function* c() { yield* r; }
                          const ic = c();
                          ic.next();
                          attempt(() => ic.return(1));
                          const t = {
                            [Symbol.iterator]() { return this; }, next() { return { done: false }; },
                            throw() { return { get done() { throw 'T'; } }; },
                          };
                          function* d() { yield* t; }
                          const id = d();
                          id.next();
                          attempt(() => id.throw(1));
                          return out.join(', ');
                        })()""");
    }

    @Test
    public void testDelegatingThrowToAnIteratorThatFinishes() {
        assertStringWithJavet("""
                const it = {
                  [Symbol.iterator]() { return this; },
                  next() { return { done: false, value: 1 }; },
                  throw(v) { return { done: true, value: 't' + v }; },
                };
                function* g() { const r = yield* it; return 'r=' + r; }
                const gi = g();
                gi.next();
                JSON.stringify(gi.throw('E'))""");
    }

    @Test
    public void testDelegatingThrowToAnIteratorWithoutThrow() {
        assertStringWithJavet(
                """
                        var log = [];
                        var inner = () => ({ next() { return { done: false, value: 1 }; }, return() { log.push('closed'); return {}; } });
                        function* sync() { yield* { [Symbol.iterator]: inner }; }
                        async function* async() { yield* { [Symbol.asyncIterator]: inner }; }
                        var it = sync(); it.next();
                        try { it.throw(new Error('x')); } catch (e) { log.push(e.name + ': ' + e.message); }
                        var ait = async();
                        ait.next().then(() => ait.throw(new Error('y'))).then(() => 'resolved', e => e.name + ': ' + e.message)
                          .then(outcome => log.concat(outcome).join(' | '));""");
    }

    @Test
    public void testDelegatingToAnIteratorReadsItsNextOnce() {
        // GetIterator reads next once; every step of the delegation calls that method.
        assertStringWithJavet("""
                const it = {
                  [Symbol.iterator]() { return this; }, n: 0,
                  next() { this.next = 1; return { done: ++this.n > 2, value: this.n }; },
                };
                function* g() { yield* it; }
                let reads = 0;
                const it2 = {
                  [Symbol.iterator]() { return this; }, n: 0,
                  get next() { reads++; return () => ({ done: ++this.n > 3, value: this.n }); },
                };
                function* g2() { yield* it2; }
                [JSON.stringify([...g()]), JSON.stringify([...g2()]), reads].join(' ')""");
        assertBooleanWithJavet("""
                (() => {
                  function* g() { yield* { [Symbol.iterator]() { return { next: 1 }; } }; }
                  try { g().next(); return false; } catch (e) { return e instanceof TypeError; }
                })()""", """
                (() => {
                  function* g() { yield* { [Symbol.iterator]() { return {}; } }; }
                  try { g().next(); return false; } catch (e) { return e instanceof TypeError; }
                })()""");
    }

    @Test
    public void testDoneAfterCompletion() {
        assertBooleanWithJavet("function* gen() { yield 1; } var g = gen(); g.next(); g.next().done === true");
    }

    @Test
    public void testEmptyGenerator() {
        // Create an empty generator
        JSArray emptyArray = new JSArray(context);
        JSGenerator generator = JSGenerator.fromArray(context, emptyArray);

        // Normal case: next() on empty generator
        JSValue result = callBuiltin(GeneratorPrototype::next, generator);
        assertIteratorResult(result, JSUndefined.INSTANCE, true);

        // Normal case: return on empty generator
        JSGenerator generator2 = JSGenerator.fromArray(context, emptyArray);
        assertIteratorResult(callBuiltin(GeneratorPrototype::returnMethod, generator2, "done"), new JSString("done"),
                true);
    }

    @Test
    public void testEmptyGeneratorEval() {
        assertBooleanWithJavet("function* gen() {} var g = gen(); g.next().done === true");
    }

    @Test
    public void testEmptyGeneratorValueIsUndefined() {
        assertBooleanWithJavet("function* gen() {} var g = gen(); g.next().value === undefined");
    }

    @Test
    public void testForOfLoop() {
        assertIntegerWithJavet(
                "function* gen() { yield 1; yield 2; yield 3; } var sum = 0; for (var v of gen()) sum += v; sum");
    }

    @Test
    public void testGeneratorIsIterable() {
        assertBooleanWithJavet("function* gen() { yield 1; } var g = gen(); g[Symbol.iterator]() === g");
    }

    @Test
    public void testGeneratorReturnIsDone() {
        assertBooleanWithJavet(
                "function* gen() { yield 1; return 99; } var g = gen(); g.next(); g.next().done === true");
    }

    @Test
    public void testGeneratorWithReturn() {
        assertIntegerWithJavet("function* gen() { yield 1; return 99; } var g = gen(); g.next(); g.next().value");
    }

    @Test
    public void testIteratorResultCacheStoresUndefinedForJavaNull() {
        JSPropertyCache cache = new JSPropertyCache(JSPropertyKey.VALUE, JSPropertyCache.Operation.GET);
        JSObject first = context.createIteratorResult(JSNumber.of(7), false);
        assertThat(cache.recordGet(context, first)).isEqualTo(JSNumber.of(7));
        JSObject next = context.createIteratorResult(null, false);
        assertThat(cache.get(context, next)).isSameAs(JSUndefined.INSTANCE);
        assertThat(cache.get(context, new JSIterator.IteratorResult(context, null, true).toObject()))
                .isSameAs(JSUndefined.INSTANCE);
    }

    @Test
    public void testIteratorResultsHaveIndependentOwnDataProperties() {
        assertBooleanWithJavet("""
                (() => {
                  function* sequence() { yield 7; return 9; }
                  const iterator = sequence();
                  let calls = 0, first, last, exhausted;
                  try {
                    Object.defineProperties(Object.prototype, {
                      value: { set() { calls++; }, configurable: true },
                      done: { value: 'inherited', writable: false, configurable: true }
                    });
                    first = iterator.next();
                    last = iterator.next();
                    exhausted = iterator.next();
                  } finally {
                    delete Object.prototype.value;
                    delete Object.prototype.done;
                  }
                  for (const result of [first, last, exhausted]) {
                    if (Object.getPrototypeOf(result) !== Object.prototype ||
                        Reflect.ownKeys(result).join(',') !== 'value,done') return false;
                    for (const key of ['value', 'done']) {
                      const d = Object.getOwnPropertyDescriptor(result, key);
                      if (!d.writable || !d.enumerable || !d.configurable) return false;
                    }
                  }
                  if (calls !== 0 || first.value !== 7 || first.done !== false ||
                      last.value !== 9 || last.done !== true ||
                      exhausted.value !== undefined || exhausted.done !== true) return false;
                  Object.freeze(first);
                  delete last.done;
                  last.value = 42;
                  return first.value === 7 && first.done === false && last.value === 42 &&
                    !Object.hasOwn(last, 'done') && exhausted.done === true;
                })()
                """);
    }

    @Test
    public void testMultipleGeneratorInstances() {
        assertIntegerWithJavet(
                "function* gen() { yield 1; yield 2; } var g1 = gen(); var g2 = gen(); g1.next(); g1.next().value + g2.next().value");
    }

    @Test
    public void testNext() {
        // Create a simple generator from array
        JSArray array = nativeArray(1, 2, 3);
        JSGenerator generator = JSGenerator.fromArray(context, array);

        // Normal case: first next() call
        var next = builtin(GeneratorPrototype::next, generator);
        JSValue result = next.call();
        assertIteratorResult(result, new JSNumber(1.0), false);

        // Normal case: second next() call
        assertIteratorResult(next.call(), new JSNumber(2.0), false);

        // Normal case: third next() call
        assertIteratorResult(next.call(), new JSNumber(3.0), false);

        // Normal case: fourth next() call (done)
        assertIteratorResult(next.call(), JSUndefined.INSTANCE, true);

        // Normal case: subsequent calls after done
        assertIteratorResult(next.call(), JSUndefined.INSTANCE, true);

        // Normal case: next() with value argument (ignored in this simple implementation)
        result = next.call("ignored");
        assertIteratorResult(result, JSUndefined.INSTANCE, true);

        // Edge case: called on non-generator
        var nextMethod = nativeMethod(GeneratorPrototype::next);
        assertTypeError(nextMethod.call("not a generator"));
        assertThat(context.getPendingException()).isNotNull();

        // Edge case: called on null
        assertTypeError(nextMethod.call(JSNull.INSTANCE));
        assertThat(context.getPendingException()).isNotNull();
    }

    @Test
    public void testNextAfterDone() {
        assertBooleanWithJavet(
                "function* gen() { yield 1; } var g = gen(); g.next(); g.next(); g.next().value === undefined");
    }

    @Test
    public void testNextValueUndefinedWhenDone() {
        assertBooleanWithJavet("function* gen() { yield 1; } var g = gen(); g.next(); g.next().value === undefined");
    }

    @Test
    public void testReturn() {
        // Create a generator
        JSArray array = nativeArray(1, 2, 3);
        JSGenerator generator = JSGenerator.fromArray(context, array);

        // Normal case: return with value
        var returnMethod = nativeMethod(GeneratorPrototype::returnMethod);
        JSValue result = returnMethod.call(generator, "returned");
        assertIteratorResult(result, new JSString("returned"), true);

        // Normal case: subsequent next() calls after return
        // QuickJS: completed generator's next() returns {value: undefined, done: true}
        result = callBuiltin(GeneratorPrototype::next, generator);
        assertIteratorResult(result, JSUndefined.INSTANCE, true);

        // Normal case: return without value (undefined)
        JSGenerator generator2 = JSGenerator.fromArray(context, array);
        assertIteratorResult(returnMethod.call(generator2), JSUndefined.INSTANCE, true);

        // Edge case: called on non-generator
        assertTypeError(returnMethod.call(new JSObject(context), 42));
        assertThat(context.getPendingException()).isNotNull();

        // Edge case: called on undefined
        assertTypeError(returnMethod.call(JSUndefined.INSTANCE, 42));
        assertThat(context.getPendingException()).isNotNull();
    }

    @Test
    public void testReturnCompletesGenerator() {
        assertBooleanWithJavet(
                "function* gen() { yield 1; yield 2; } var g = gen(); g.next(); g.return(42).done === true");
    }

    @Test
    public void testReturnValue() {
        assertIntegerWithJavet("function* gen() { yield 1; yield 2; } var g = gen(); g.next(); g.return(42).value");
    }

    @Test
    public void testReturnWithoutValue() {
        assertBooleanWithJavet("function* gen() { yield 1; } var g = gen(); g.return().value === undefined");
    }

    @Test
    public void testSequentialYields() {
        assertIntegerWithJavet(
                "function* gen() { yield 10; yield 20; yield 30; } var g = gen(); g.next(); g.next(); g.next().value");
    }

    @Test
    public void testSpreadOperator() {
        assertIntegerWithJavet("function* gen() { yield 1; yield 2; yield 3; } var arr = [...gen()]; arr.length");
    }

    @Test
    public void testThrow() {
        // Create a generator
        JSArray array = nativeArray(1, 2);
        JSGenerator generator = JSGenerator.fromArray(context, array);

        // Normal case: throw with exception
        var throwMethod = nativeMethod(GeneratorPrototype::throwMethod);
        JSValue result = throwMethod.call(generator, "test exception");
        // In this simplified implementation, throw completes the generator and returns an error
        assertGeneratorThrowResult(result);

        // Normal case: throw without exception (undefined)
        JSGenerator generator2 = JSGenerator.fromArray(context, array);
        result = throwMethod.call(generator2);
        assertGeneratorThrowResult(result);

        // Edge case: called on non-generator
        result = throwMethod.call(123, "error");
        assertTypeError(result);
        assertThat(context.getPendingException()).isNotNull();

        // Edge case: called on null
        result = throwMethod.call(JSNull.INSTANCE, "error");
        assertTypeError(result);
        assertThat(context.getPendingException()).isNotNull();
    }

    @Test
    public void testThrowIntoGeneratorCanBeCaught() {
        assertStringWithJavet(
                "function* gen() { try { yield 1; } catch (e) { return 'caught:' + e; } } var g = gen(); g.next(); g.throw('x').value");
    }

    @Test
    public void testThrowOnCompletedGeneratorThrowsRawValue() {
        assertBooleanWithJavet(
                "function* gen() { yield 1; } var g = gen(); g.next(); try { g.throw('z'); false; } catch (e) { e === 'z'; }");
    }

    @Test
    public void testThrowOnSuspendedStartThrowsRawValueAndClosesGenerator() {
        assertBooleanWithJavet(
                "function* gen() { yield 1; } var g = gen(); var ok; try { g.throw('s'); ok = false; } catch (e) { ok = (e === 's'); } ok && g.next().done === true");
    }

    @Test
    public void testThrowTryFinallyWithinTryTest262Style() {
        // Full test262-style: throw into try-finally, yield from finally,
        // then next() re-throws original exception, generator completes
        assertStringWithJavet("""
                var unreachable = 0;
                function* g() {
                  yield 1;
                  try {
                    yield 2;
                    unreachable += 1;
                  } finally {
                    yield 3;
                  }
                  yield 4;
                }
                var iter = g();
                var result;
                result = iter.next();
                if (result.value !== 1 || result.done !== false) throw new Error('step1');
                result = iter.next();
                if (result.value !== 2 || result.done !== false) throw new Error('step2');
                result = iter.throw(new Error('hello'));
                if (result.value !== 3 || result.done !== false) throw new Error('step3');
                if (unreachable !== 0) throw new Error('unreachable');
                var threw = false;
                try { iter.next(); } catch(e) { threw = (e instanceof Error && e.message === 'hello'); }
                if (!threw) throw new Error('expected throw');
                result = iter.next();
                if (result.value !== undefined || result.done !== true) throw new Error('final');
                'ALL PASS'""");
    }

    @Test
    public void testThrowWithCustomErrorAndFinallyYield() {
        assertStringWithJavet("""
                function Test262Error(msg) { this.message = msg || ''; }
                Test262Error.prototype = Object.create(Error.prototype);
                """
                + """
                        function* g() {
                          yield 1;
                          try {
                            yield 2;
                          } finally {
                            yield 3;
                          }
                          yield 4;
                        }
                        var iter = g();
                        var results = [];
                        results.push(JSON.stringify(iter.next()));
                        results.push(JSON.stringify(iter.next()));
                        results.push(JSON.stringify(iter.throw(new Test262Error('hello'))));
                        try { iter.next(); results.push('NO_THROW'); } catch(e) { results.push('THREW:' + (e instanceof Test262Error)); }
                        results.push(JSON.stringify(iter.next()));
                        results.join('|')""");
    }

    @Test
    public void testThrowWithFinallyYieldThenNextRethrows() {
        assertStringWithJavet("""
                function* g() {
                  yield 1;
                  try {
                    yield 2;
                  } finally {
                    yield 3;
                  }
                  yield 4;
                }
                var iter = g();
                var results = [];
                results.push(JSON.stringify(iter.next()));
                results.push(JSON.stringify(iter.next()));
                results.push(JSON.stringify(iter.throw(new Error('hello'))));
                try { iter.next(); results.push('NO_THROW'); } catch(e) { results.push('THREW:' + e.message); }
                results.push(JSON.stringify(iter.next()));
                results.join('|')""");
    }

    @Test
    public void testYieldExpression() {
        assertIntegerWithJavet("function* gen() { var x = yield 1; yield x + 10; } var g = gen(); g.next().value");
    }

    @Test
    public void testYieldExpressionReceivesNextValue() {
        assertIntegerWithJavet(
                "function* gen() { var x = yield 1; return x + 1; } var g = gen(); g.next(); g.next(41).value");
    }

    @Test
    public void testYieldStarDelegatedIteratorMissingReturnMethodDoesNotAffectNext() {
        assertStringWithJavet("""
                var IsHTMLDDA = {}.IsHTMLDDA;
                var iter = {
                  [Symbol.iterator]() { return this; },
                  next() { return { a: 1 }; },
                  return: IsHTMLDDA,
                };
                var outer = (function* () { yield* iter; })();
                JSON.stringify(outer.next());""");
    }
}
