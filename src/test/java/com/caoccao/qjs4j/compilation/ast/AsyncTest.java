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

package com.caoccao.qjs4j.compilation.ast;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.JSPromiseRejectEvent;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Advanced tests for async/await functionality, focusing on proper asynchronous behavior, promise chaining, and
 * execution suspension/resumption.
 */
public class AsyncTest extends BaseJavetTest {
    @Test
    void testAsyncArrowAwaitParameterRejected() {
        // 'await' is always rejected as an async arrow parameter (sloppy and strict)
        assertErrorWithJavet("async await => 1", "async aw\\u0061it => 1", "'use strict'; async await => 1",
                "'use strict'; async aw\\u0061it => 1");
    }

    @Test
    void testAsyncArrowEvalArgumentsAllowedInSloppyMode() {
        // eval and arguments are allowed as async arrow params in sloppy mode
        assertIntegerWithJavet("(async eval => 1)()", "(async arguments => 1)()");
    }

    @Test
    void testAsyncArrowEvalArgumentsRejectedInStrictMode() {
        // eval and arguments are rejected as async arrow params in strict mode
        assertErrorWithJavet("'use strict'; async eval => 1", "'use strict'; async arguments => 1");
    }

    @Test
    void testAsyncArrowFunction() {
        assertStringWithJavet("""
                const test = async () => {
                    return 'hello';
                };
                test();""");
    }

    @Test
    void testAsyncArrowReservedWordParametersRejected() {
        // Reserved words are always rejected as async arrow parameters
        assertErrorWithJavet("async break => 1", "async case => 1", "async class => 1", "async const => 1",
                "async continue => 1", "async delete => 1", "async do => 1", "async else => 1", "async enum => 1",
                "async export => 1", "async extends => 1", "async false => 1", "async finally => 1", "async for => 1",
                "async function => 1", "async if => 1", "async import => 1", "async in => 1", "async instanceof => 1",
                "async new => 1", "async null => 1", "async return => 1", "async super => 1", "async switch => 1",
                "async this => 1", "async throw => 1", "async true => 1", "async try => 1", "async typeof => 1",
                "async var => 1", "async void => 1", "async while => 1", "async with => 1");
    }

    @Test
    void testAsyncArrowStrictReservedParametersAllowedInSloppyMode() {
        // Strict reserved words are allowed as async arrow params in sloppy mode
        assertIntegerWithJavet("(async yield => 1)()", "(async let => 1)()", "(async implements => 1)()",
                "(async interface => 1)()", "(async package => 1)()", "(async private => 1)()",
                "(async protected => 1)()", "(async public => 1)()", "(async static => 1)()");
    }

    @Test
    void testAsyncArrowStrictReservedParametersRejectedInStrictMode() {
        // Strict reserved words are rejected as async arrow params in strict mode
        assertErrorWithJavet("'use strict'; async yield => 1", "'use strict'; async let => 1",
                "'use strict'; async implements => 1", "'use strict'; async interface => 1",
                "'use strict'; async package => 1", "'use strict'; async private => 1",
                "'use strict'; async protected => 1", "'use strict'; async public => 1",
                "'use strict'; async static => 1");
    }

    @Test
    void testAsyncAwaitWithPromiseAll() {
        // Test using Promise.all with async/await
        assertStringWithJavet("""
                async function test() {
                    const results = await Promise.all([
                        Promise.resolve(1),
                        Promise.resolve(2),
                        Promise.resolve(3)
                    ]);
                    return results;
                }
                JSON.stringify(test());""");
    }

    @Test
    void testAsyncDisposeAwaitsTheReturnResult() {
        // %AsyncIteratorPrototype%[@@asyncDispose] resolves what return() gives; a PromiseResolve that throws rejects.
        assertStringWithJavet(
                """
                        (async () => {
                          const proto = Object.getPrototypeOf(Object.getPrototypeOf((async function* () {}).prototype));
                          const p = Promise.resolve(1);
                          Object.defineProperty(p, 'constructor', { get() { throw new Error('constructor'); } });
                          const out = [];
                          try { await proto[Symbol.asyncDispose].call({ return() { return p; } }); } catch (e) { out.push(e.message); }
                          out.push(String(await proto[Symbol.asyncDispose].call({ return() { return { then(r) { r(5); } }; } })));
                          return out.join();
                        })()""");
    }

    @Test
    void testAsyncEscapedNotKeyword() {
        // ES2024 12.7.1: `async` with Unicode escapes is an identifier, not a keyword.
        assertErrorWithJavet("\\u0061sync function f(){}");
    }

    @Test
    void testAsyncFunctionErrorHandling() {
        assertUndefinedWithJavet("""
                async function test() {
                    throw 'test error';
                }
                const promise = test();
                if (promise.state === 'rejected') {
                    throw promise.result;
                }""");
    }

    @Test
    void testAsyncFunctionIsAsync() {
        // Test that a bytecode function has the isAsync flag set correctly
        assertBooleanWithJavet("""
                async function test() {
                    return 1;
                }
                test.constructor.name === 'AsyncFunction';""");
    }

    @Test
    void testAsyncFunctionReturnsPromise() {
        assertIntegerWithJavet("""
                async function test() {
                    return 42;
                }
                test();""");
    }

    @Test
    void testAsyncFunctionToString() {
        assertStringWithJavet("""
                async function myAsyncFunction() {
                    return 1; // Test
                }
                String(myAsyncFunction);""");
    }

    @Test
    void testAsyncFunctionWithMultipleAwaits() {
        assertIntegerWithJavet("""
                async function test() {
                    const a = await 10;
                    const b = await 20;
                    return a + b;
                }
                test();""");
    }

    @Test
    void testAsyncFunctionWithoutReturn() {
        assertBooleanWithJavet("""
                async function test() {
                    const x = 42;
                }
                test() === undefined;""");
    }

    @Test
    void testAsyncFunctionWithPromiseResolution() {
        // Test that async functions properly work with promises that resolve asynchronously
        assertObjectWithJavet("""
                let resolved = false;
                async function test() {
                    const promise = new Promise(function(resolve) {
                        resolved = true;
                        resolve(42);
                    });
                    const value = await promise;
                    return value;
                }
                const result = test();
                [resolved, result];""");
    }

    @Test
    void testAsyncGeneratorBasic() {
        // Test basic async generator syntax (if implemented)
        assertStringWithJavet("""
                async function* generator() {
                    yield 1;
                    yield 2;
                    yield 3;
                }
                const gen = generator();
                typeof gen;""");
    }

    @Test
    void testAsyncLineTerminatorNotAsyncFunction() {
        // ES2024: [no LineTerminator here] between `async` and `function`.
        // A line terminator makes `async` an identifier, not a keyword modifier.
        assertErrorWithJavet("async\nfunction foo() {}");
    }

    @Test
    void testAsyncUnicodeEscapeIdentifierUsage() {
        assertStringWithJavet("var async = 42; \\u0061sync.toString()");
    }

    @Test
    void testAwaitAdoptsAPromiseSubclassThroughItsThen() {
        // PromiseResolve uses a promise as it is only when its constructor is the intrinsic Promise; a subclass's own
        // `then` decides what await, return() and the async iteration of a sync iterable see.
        assertStringWithJavet("""
                class P extends Promise { then(resolve) { resolve(12); } }
                (async () => {
                  const p = P.resolve(1);
                  const g = (async function* () {})();
                  const r0 = (await g.return(p)).value;
                  const g2 = (async function* () { yield 1; })();
                  await g2.next();
                  const r1 = (await g2.return(p)).value;
                  const g3 = (async function* () { try { yield 1; } finally { } })();
                  await g3.next();
                  const r3 = (await g3.return(p)).value;
                  const out = [];
                  for await (const x of [p]) out.push(x);
                  const g4 = (async function* () { yield* [p]; })();
                  const r4 = (await g4.next()).value;
                  return [await p, r0, r1, r3, out, r4].join();
                })()""", """
                (async () => {
                  let reads = 0;
                  const p = Promise.resolve(7);
                  Object.defineProperty(p, 'constructor', { get() { reads++; return Promise; } });
                  const q = Promise.resolve(8);
                  Object.defineProperty(q, 'constructor', { get() { throw new Error('ctor'); } });
                  let thrown;
                  try { await q; } catch (e) { thrown = e.message; }
                  return [await p, reads, thrown].join();
                })()""");
        // An intrinsic promise is still waited on as it is, in the same number of jobs.
        assertStringWithJavet("""
                (async () => {
                  let tick = 0; const log = [];
                  function clock() { if (++tick < 30) Promise.resolve().then(clock); }
                  Promise.resolve().then(clock);
                  await Promise.resolve(1); log.push('a' + tick);
                  await 2; log.push('b' + tick);
                  const g = (async function* () { yield 1; })();
                  await g.next(); log.push('c' + tick);
                  await g.return(Promise.resolve(3)); log.push('d' + tick);
                  for await (const x of [Promise.resolve(4)]) log.push('e' + tick);
                  const proto = Object.getPrototypeOf(Object.getPrototypeOf((async function* () {}).prototype));
                  await proto[Symbol.asyncDispose].call({ return() { return Promise.resolve(1); } });
                  log.push('f' + tick);
                  return log.join();
                })()""");
    }

    @Test
    void testAwaitAfterFor() {
        // An escaped await after `for` is read as the keyword it spells; outside an async function the keyword is
        // reserved.
        assertErrorWithJavet("async function f(){ for \\u0061wait (x of []) {} }", "for \\u0061wait (x of []) {}",
                "function f(){ for \\u0061wait (x of []) {} }", "for await (x of []) {}",
                "function f(){ for await (x of []) {} }");
        assertBooleanWithJavet("async function f(){ for await (x of []) {} } typeof f === 'function'");
    }

    @Test
    void testAwaitIdentifierInNonAsyncNestedInAsyncBody() {
        // await as identifier inside non-async function nested in async function body
        assertBooleanWithJavet("async function f() { let a = function(a = await) {}; } typeof f === 'function'",
                "async function* f() { let a = function(a = await) {}; } typeof f === 'function'");
    }

    @Test
    void testAwaitIdentifierWithDivision() {
        // In non-async context, await is an identifier and / is division
        assertIntegerWithJavet("var await = 10; await / 2", "var await = 10; await / 5 + await / 2");
    }

    @Test
    void testAwaitIdentifierWithDivisionInFunction() {
        assertIntegerWithJavet("function f() { var await = 6; return await / 3; } f()");
    }

    @Test
    void testAwaitInAsyncFunctionParameterDefaultsRejected() {
        assertErrorWithJavet("async function f(a = await) {}", "async function* f(a = await) {}",
                "let f = async function(a = await) {}", "let f = async function*(a = await) {}");
    }

    @Test
    void testAwaitInExpression() {
        assertIntegerWithJavet("""
                async function test() {
                    return (await 5) + (await 10);
                }
                test();""");
    }

    @Test
    void testAwaitInNestedAsyncArrowBodyAllowed() {
        // await in nested async arrow body within async arrow parameter defaults is allowed
        assertBooleanWithJavet("typeof (async (a = async () => { await 1; }) => {}) === 'function'");
    }

    @Test
    void testAwaitInNestedAsyncFunctionBodyAllowed() {
        // await in nested async function body within async parameter defaults is allowed
        assertBooleanWithJavet("async function f(a = async function() { await 1; }) {} typeof f === 'function'",
                "async function* f(a = async function*() { await 1; }) {} typeof f === 'function'");
    }

    @Test
    void testAwaitInNestedAsyncFunctionParameterDefaultsRejected() {
        assertErrorWithJavet("function f(a = async function(a = await) {}) {}",
                "function f() { a = async function(a = await) {}; }",
                "async function f() { a = async function(a = await) {}; }",
                "async function* f() { a = async function*(a = await) {}; }");
    }

    @Test
    void testAwaitPromise() {
        assertIntegerWithJavet("""
                async function test() {
                    const promise = Promise.resolve(100);
                    const value = await promise;
                    return value;
                }
                test();""");
    }

    @Test
    void testAwaitPromiseChain() {
        assertIntegerWithJavet("""
                async function test() {
                    const value = await Promise.resolve(10).then(function(x) { return x * 2; });
                    return value;
                }
                test();""");
    }

    @Test
    void testAwaitRejectedPromise() {
        // Promise.reject(...) has no handler when it is created; the await then attaches one. The
        // await itself used to be reported as the unhandled rejection.
        List<JSPromiseRejectEvent> events = new ArrayList<>();
        context.setPromiseRejectCallback((event, promise, result) -> events.add(event));
        assertStringWithJavet("""
                async function test() {
                    try {
                        await Promise.reject(new Error('rejected'));
                        return 'should not reach here';
                    } catch (e) {
                        return 'caught: ' + e.message;
                    }
                }
                test();""");
        context.setPromiseRejectCallback(null);
        // Once for the sloppy run and once for the strict one.
        assertThat(events).containsExactly(JSPromiseRejectEvent.PromiseRejectWithNoHandler,
                JSPromiseRejectEvent.PromiseHandlerAddedAfterReject, JSPromiseRejectEvent.PromiseRejectWithNoHandler,
                JSPromiseRejectEvent.PromiseHandlerAddedAfterReject);
    }

    @Test
    void testAwaitSimpleValue() {
        assertIntegerWithJavet("""
                async function test() {
                    const value = await 42;
                    return value;
                }
                test();""");
    }

    @Test
    void testAwaitWithRegexInAsyncContext() {
        // In async context, await /regex/ correctly rescans / as regex
        assertStringWithJavet("async function f() { return typeof (await /test/g); } f()");
    }

    @Test
    void testConcurrentAsyncFunctions() {
        assertObjectWithJavet("""
                let results = [];
                async function task1() {
                    await 1;
                    results.push('task1');
                    return 'done1';
                }
                async function task2() {
                    await 2;
                    results.push('task2');
                    return 'done2';
                }
                const p1 = task1();
                const p2 = task2();
                Promise.all([p1, p2, results]);""");
    }

    @Test
    void testForAwaitOfASyncIterableRunsNoInheritedSetter() {
        // The wrapper a loop puts around a sync iterator is internal: starting the loop or a yield* over one runs no
        // setter script installed for `return` or `throw`, and one that would throw changes nothing.
        assertStringWithJavet("""
                (async () => {
                  const events = [];
                  for (const name of ['return', 'throw']) {
                    Object.defineProperty(Object.prototype, name, { configurable: true,
                      set(fn) { events.push('setter ' + name + ' ' + typeof fn); } });
                  }
                  try {
                    for await (const x of [1]) events.push('got ' + x);
                    for await (const x of [2]) { events.push('got ' + x); break; }
                    const g = (async function* () { yield* [3]; })();
                    events.push('delegated ' + (await g.next()).value);
                    events.push('returned ' + (await g.return(4)).value);
                  } finally {
                    delete Object.prototype.return;
                    delete Object.prototype.throw;
                  }
                  return events.join();
                })()""", """
                (async () => {
                  const events = [];
                  Object.defineProperty(Object.prototype, 'throw', { configurable: true,
                    set(fn) { throw new Error('setter ran'); } });
                  try { for await (const x of [1]) events.push('got ' + x); }
                  catch (e) { events.push(e.message); }
                  finally { delete Object.prototype.throw; }
                  return events.join();
                })()""");
    }

    @Test
    void testForAwaitOfLoop() {
        assertStringWithJavet("""
                async function test() {
                    const values = [1, 2, 3];
                    const results = [];
                    for await (const value of values) {
                        results.push(value);
                    }
                    return JSON.stringify(results);
                }
                test();""");
    }

    @Test
    void testForAwaitOfWithObjectRestGetter() {
        assertIntegerWithJavet("""
                async function test() {
                    let getterCount = 0;
                    const asyncIter = (async function*() {
                        yield {
                            get v() {
                                getterCount++;
                                return 2;
                            }
                        };
                    })();
                    let iterCount = 0;
                    for await (const {...rest} of asyncIter) {
                        if (rest.v !== 2) {
                            return -1;
                        }
                        iterCount++;
                    }
                    return getterCount * 10 + iterCount;
                }
                test();""");
    }

    @Test
    void testForAwaitOfWithObjectRestSkipsNonEnumerable() {
        assertIntegerWithJavet("""
                async function test() {
                    const source = { a: 3, b: 4 };
                    Object.defineProperty(source, "x", { value: 5, enumerable: false });
                    const asyncIter = (async function*() {
                        yield source;
                    })();
                    let iterCount = 0;
                    for await (const {...rest} of asyncIter) {
                        if (rest.a !== 3 || rest.b !== 4 || rest.x !== undefined) {
                            return -1;
                        }
                        iterCount++;
                    }
                    return iterCount;
                }
                test();""");
    }

    @Test
    void testMultipleSequentialAwaits() {
        assertStringWithJavet("""
                let order = [];
                async function test() {
                    order.push(1);
                    await 'first';
                    order.push(2);
                    await 'second';
                    order.push(3);
                    return JSON.stringify(order);
                }
                test();""");
    }

    @Test
    void testNestedAsyncFunctions() {
        assertIntegerWithJavet("""
                async function inner() {
                    return 42;
                }
                async function outer() {
                    const value = await inner();
                    return value * 2;
                }
                outer();""");
    }

    @Test
    public void testSyncForOfLoopNested() {
        assertIntegerWithJavet("""
                function test() {
                  let sum = 0;
                  const outer = [1, 2];
                  const inner = [10, 20];
                  for (const i of outer) {
                    for (const j of inner) {
                      sum += i * j;
                    }
                  }
                  return sum;
                }
                test()""");
    }

    @Test
    public void testSyncForOfLoopWithBreak() {
        assertIntegerWithJavet("""
                function test() {
                  let sum = 0;
                  const arr = [1, 2, 3, 4, 5];
                  for (const item of arr) {
                    if (item > 3) break;
                    sum += item;
                  }
                  return sum;
                }
                test()""");
    }

    @Test
    public void testSyncForOfLoopWithContinue() {
        assertIntegerWithJavet("""
                function test() {
                  let sum = 0;
                  const arr = [1, 2, 3, 4, 5];
                  for (const item of arr) {
                    if (item % 2 === 0) continue;
                    sum += item;
                  }
                  return sum;
                }
                test()""");
    }

    @Test
    public void testSyncForOfLoopWithEmptyArray() {
        assertIntegerWithJavet("""
                function test() {
                  let count = 0;
                  const arr = [];
                  for (const item of arr) {
                    count++;
                  }
                  return count;
                }
                test()""");
    }

    @Test
    public void testSyncForOfLoopWithLetAndConst() {
        assertIntegerWithJavet("""
                function test() {
                  let sum1 = 0;
                  let sum2 = 0;
                  const arr = [1, 2, 3];
                  for (let item of arr) {
                    sum1 += item;
                  }
                  for (const item of arr) {
                    sum2 += item;
                  }
                  return sum1 + sum2;
                }
                test()""");
    }

    @Test
    public void testSyncForOfLoopWithString() {
        assertStringWithJavet("""
                function test() {
                  let result = '';
                  const str = 'abc';
                  for (const char of str) {
                    result += char + '-';
                  }
                  return result;
                }
                test()""");
    }

}
