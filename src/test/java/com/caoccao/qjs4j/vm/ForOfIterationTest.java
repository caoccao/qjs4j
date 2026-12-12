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
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSGenerator;
import com.caoccao.qjs4j.core.JSNativeFunction;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.iterator.JSGeneratorState;
import com.caoccao.qjs4j.core.iterator.JSIteratorHelper;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.exceptions.JSException;
import com.caoccao.qjs4j.exceptions.JSRangeErrorException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code FOR_OF_NEXT}: an engine iterator or generator whose {@code next} is the intrinsic one is stepped without
 * building a result object, and an iterator record's {@code [[Done]]} flag lives in the record rather than in a VM-wide
 * set keyed by the iterator object. Compared with V8.
 */
public class ForOfIterationTest extends BaseJavetTest {
    @Test
    public void testABorrowedNextStepsOnlyItsOwnKindOfIterator() {
        // Each built-in iterator's next reads the internal state of its own kind, so a next borrowed from another kind
        // throws, both when for-of calls it and when it is called directly. A typed array iterator is an Array
        // Iterator.
        assertStringWithJavet(
                """
                        var make = {
                          array: () => [17].values(),
                          set: () => new Set([17]).values(),
                          map: () => new Map([[1, 17]]).values(),
                          string: () => 'x'[Symbol.iterator](),
                          typed: () => new Uint8Array([17]).values()
                        };
                        var out = [];
                        for (var from in make) {
                          for (var to in make) {
                            var it = make[to]();
                            it.next = make[from]().next;
                            try { var seen = []; for (var v of it) seen.push(v); out.push(from + '>' + to + ':' + seen.join()); }
                            catch (e) { out.push(from + '>' + to + ':' + e.name + ': ' + e.message); }
                          }
                        }
                        for (var receiver of [1, 'abc', undefined, Symbol('s'), Symbol(), {}, [], new Map(), Object.create(null), new (class Widget {})()]) {
                          try { [].values().next.call(receiver); } catch (e) { out.push(e.message); }
                        }
                        out.join('\\n')""");
    }

    @Test
    public void testANativeReturnMethodThatThrows() {
        // IteratorClose: a throw completion keeps its exception whatever return() does; a break takes return()'s.
        // The same with a script return() is V8's "body,RangeError".
        context.getGlobalObject().set("nativeRangeErrorReturn",
                new JSNativeFunction(context, "return", 0, (ctx, thisArg, args) -> {
                    throw new JSRangeErrorException("from return");
                }));
        context.getGlobalObject().set("nativeJSExceptionReturn",
                new JSNativeFunction(context, "return", 0, (ctx, thisArg, args) -> {
                    throw new JSException(new JSString("thrown value"));
                }));
        assertThat(context
                .eval("""
                        var out = [];
                        function makeIterable(ret) {
                          return { [Symbol.iterator]() { return { next() { return { done: false, value: 1 }; }, return: ret }; } };
                        }
                        for (const ret of [nativeRangeErrorReturn, nativeJSExceptionReturn]) {
                          try { for (const v of makeIterable(ret)) { throw new Error('body'); } } catch (e) { out.push(e.message); }
                          try { for (const v of makeIterable(ret)) { break; } } catch (e) { out.push(e instanceof Error ? e.name : String(e)); }
                        }
                        out.join()""")
                .toString()).isEqualTo("body,RangeError,body,thrown value");
        // for await: V8 gives the same for a script return().
        context.eval(
                """
                        var asyncOut = [];
                        function makeAsyncIterable(ret) {
                          return { [Symbol.asyncIterator]() { return { next() { return Promise.resolve({ done: false, value: 1 }); }, return: ret }; } };
                        }
                        (async () => {
                          for (const ret of [nativeRangeErrorReturn, nativeJSExceptionReturn]) {
                            try { for await (const v of makeAsyncIterable(ret)) { throw new Error('body'); } } catch (e) { asyncOut.push(e.message); }
                            try { for await (const v of makeAsyncIterable(ret)) { break; } } catch (e) { asyncOut.push(e instanceof Error ? e.name : String(e)); }
                          }
                        })();""");
        context.processMicrotasks();
        assertThat(context.eval("asyncOut.join()").toString()).isEqualTo("body,RangeError,body,thrown value");
        // A generator's return() while suspended in the loop is a return completion: return()'s error replaces it.
        assertThat(context
                .eval("""
                        var generatorOut = [];
                        function* gen(ret) { for (const v of makeIterable(ret)) { yield v; } }
                        for (const ret of [nativeRangeErrorReturn, nativeJSExceptionReturn]) {
                          var g = gen(ret); g.next();
                          try { g.return(9); generatorOut.push('returned'); } catch (e) { generatorOut.push(e instanceof Error ? e.name : String(e)); }
                        }
                        generatorOut.join()""")
                .toString()).isEqualTo("RangeError,thrown value");
    }

    @Test
    public void testAReplacedNextIsCalled() {
        assertStringWithJavet("""
                var proto = Object.getPrototypeOf([][Symbol.iterator]());
                var intrinsic = proto.next;
                var calls = 0;
                proto.next = function () { calls++; return intrinsic.call(this); };
                var sum = 0;
                for (var v of [1, 2, 3]) sum += v;
                proto.next = intrinsic;
                for (var w of [4]) sum += w;
                [sum, calls].join()""", """
                var it = [1, 2, 3][Symbol.iterator]();
                it.next = function () { return { done: true, value: 'own' }; };
                var seen = [];
                for (var v of { [Symbol.iterator]() { return it; } }) seen.push(v);
                String(seen.length)""");
    }

    @Test
    public void testDoneIsPerIteratorRecord() {
        assertStringWithJavet(
                """
                        var closed = [0, 0, 0];
                        function make(index, steps) {
                          return { [Symbol.iterator]() {
                            var n = 0;
                            return { next() { return { done: n++ >= steps, value: n }; }, return() { closed[index]++; return {}; } };
                          } };
                        }
                        try { var [a = (() => { throw 1; })()] = make(0, 0); } catch (e) {}
                        try { var [b, c = (() => { throw 1; })()] = make(1, 1); } catch (e) {}
                        try { var [d = (() => { throw 1; })()] = make(2, 5); } catch (e) {}
                        var shared = [1, 2, 3][Symbol.iterator]();
                        var pairs = [];
                        for (var x of { [Symbol.iterator]() { return shared; } }) {
                          for (var y of { [Symbol.iterator]() { return shared; } }) pairs.push(x + '' + y);
                        }
                        [closed.join(), pairs.join()].join('|')""");
    }

    @Test
    public void testEngineIteratorsStepWithoutResultObjects() {
        assertStringWithJavet("""
                var out = [];
                for (var v of [1, , 3]) out.push(v);
                for (var [k, val] of new Map([['a', 1], ['b', 2]])) out.push(k + val);
                for (var s of new Set(['x', 'y'])) out.push(s);
                for (var ch of 'h\\u{1F600}i') out.push(ch.length);
                for (var e of [10, 20].entries()) out.push(e.join(':'));
                for (var key of new Map([[1, 'one']]).keys()) out.push(key);
                var arr = [1, 2];
                for (var grow of arr) { if (arr.length < 4) arr.push(grow * 10); out.push(grow); }
                JSON.stringify(out)""", """
                var log = [];
                var it = [1, 2, 3][Symbol.iterator]();
                for (var v of { [Symbol.iterator]() { return it; } }) { if (v === 2) break; }
                log.push(JSON.stringify(it.next()), JSON.stringify(it.next()));
                function* gen() { try { yield 1; yield 2; } finally { log.push('closed'); } }
                for (var g of gen()) { break; }
                try { for (var t of new Set([1])) throw new Error('body'); } catch (e) { log.push(e.message); }
                log.join()""");
    }

    @Test
    public void testEngineIteratorsThatCannotBeSteppedDirectly() {
        // A patched next is called as a method; a typed array detached mid-loop makes the next step throw.
        assertStringWithJavet("""
                var r = [];
                var it = [1, 2].values(); it.next = function () { r.push('patched'); return { done: true }; };
                for (const v of { [Symbol.iterator]() { return it; } }) r.push(v);
                var ta = new Uint8Array(2);
                try { for (const v of ta) { r.push('v' + v); ta.buffer.transfer(); } } catch (e) { r.push(e.name); }
                r.join()""");
    }

    @Test
    public void testGeneratorDelegatedResultGetters() {
        // yield* reads done once. The consumer must read it again, and only then may it read value.
        assertStringWithJavet("""
                var log = [];
                function* outer() {
                  yield* {
                    [Symbol.iterator]() { return this; },
                    next() {
                      return {
                        get done() { log.push('done'); return false; },
                        get value() { log.push('value'); return 42; }
                      };
                    },
                    return() { log.push('close'); return {done: true}; }
                  };
                }
                for (const v of outer()) { log.push(v); break; }
                log.join()""", """
                var log = [];
                function* outer() {
                  yield* {
                    [Symbol.iterator]() { return this; },
                    next() {
                      if (this.started) return {done: true};
                      this.started = true;
                      let reads = 0;
                      return {
                        get done() { log.push('done'); return ++reads === 2; },
                        get value() { throw new Error('unreachable'); }
                      };
                    }
                  };
                }
                var it = outer();
                for (const v of it) log.push(v);
                log.push(...outer());
                log.join()""", """
                var log = [];
                function* outer() {
                  yield* {
                    [Symbol.iterator]() { return this; },
                    next() {
                      return { done: false, get value() { throw 'value'; } };
                    }
                  };
                }
                var it = outer();
                it.return = () => { log.push('closed'); return {}; };
                try { for (const v of it) log.push(v); } catch (e) { log.push(e); }
                try { log.push(...outer()); } catch (e) { log.push(e); }
                log.join()""");
    }

    @Test
    public void testGeneratorDelegatedValueGetterFailure() {
        JSGenerator generator = (JSGenerator) context.eval("""
                (function* () {
                  yield* {
                    [Symbol.iterator]() { return this; },
                    next() { return { done: false, get value() { throw 'value'; } }; }
                  };
                })()""");
        assertThat(generator.step()).isSameAs(JSIteratorHelper.ITERATOR_DONE);
        assertThat(context.takePendingException()).isEqualTo(new JSString("value"));
    }

    @Test
    public void testGeneratorNestedDestructuring() {
        assertStringWithJavet("""
                function* inner() { yield 1; yield 2; }
                function* outer() {
                  const [...a] = inner();
                  yield a.join();
                  yield 3;
                }
                const [...b] = outer();
                JSON.stringify(b)""", """
                var log = [];
                function* fail() { yield 1; throw 'step'; }
                function* outer() {
                  try { yield 2; } finally { log.push('closed'); }
                }
                var it = fail();
                it.return = () => { log.push('unexpected'); return {}; };
                try {
                  for (const x of outer()) { const [...rest] = it; }
                } catch (e) { log.push(e); }
                log.join()""");
    }

    @Test
    public void testGeneratorNextIsCapturedOnce() {
        assertStringWithJavet("""
                function* g() { yield 1; yield 2; return 3; }
                var it = g(), log = [], next = it.next;
                Object.defineProperty(it, 'next', {
                  configurable: true, get() { log.push('get'); return next; }
                });
                for (const x of it) {
                  log.push(x);
                  Object.defineProperty(it, 'next', {value() { throw 'replaced'; }});
                }
                try { for (const x of it) log.push(x); } catch (e) { log.push(e); }
                log.join()""", """
                var log = [];
                var it = (function* () {
                  try { for (const x of it) log.push(x); } catch (e) { log.push(e.name); }
                  yield 7;
                  throw 'step';
                })();
                it.return = () => { log.push('closed'); return {}; };
                try { for (const x of it) log.push(x); } catch (e) { log.push(e); }
                log.push(it.next().done);
                log.join()""");
    }

    @Test
    public void testGeneratorValuesAndResultIdentity() {
        assertStringWithJavet("""
                var obj = { get done() { throw 'done'; }, get value() { throw 'value'; } };
                function* gen() { yield undefined; yield obj; yield null; return 77; }
                var out = [];
                for (const x of gen()) out.push(x === obj ? 'object' : String(x));
                var [a, b, c, d] = gen();
                var it = gen(), first = it.next(), second = it.next();
                out.push(b === obj, c === null, d === undefined, first !== second,
                         first.value === undefined, second.value === obj, ...[...gen()].map(x => x === obj));
                out.join()""", """
                function* gen(n) { yield n; yield n + 1; }
                var out = [];
                for (const x of gen(2)) {
                  for (const y of gen(x)) out.push(x, y);
                }
                out.join()""");
    }

    @Test
    public void testInitialResumeHasNoInputSlot() {
        JSBytecodeFunction function = (JSBytecodeFunction) context
                .eval("(function* () { yield 1; yield 2 + (yield 3); return 5; })");
        JSGeneratorState state = new JSGeneratorState(function, JSUndefined.INSTANCE, JSValue.NO_ARGS);
        context.getVirtualMachine().executeGenerator(state);
        JSGenerator generator = new JSGenerator(context, state);
        assertThat(generator.next(JSNumber.of(99)).get(JSPropertyKey.VALUE)).isEqualTo(JSNumber.of(1));
        assertThat(state.getSuspendedStackValues()).isEmpty();
        YieldResult first = state.getLastYieldResult();
        assertThat(first.type()).isEqualTo(YieldResult.Type.YIELD);
        assertThat(first.isYieldStar()).isFalse();
        assertThat(first.isAsyncYieldStar()).isFalse();
        assertThat(first.value()).isEqualTo(JSNumber.of(1));
        assertThat(generator.step()).isEqualTo(JSNumber.of(3));
        assertThat(state.getSuspendedStackValues()).containsExactly(JSNumber.of(2));
        assertThat(generator.next(JSNumber.of(40)).get(JSPropertyKey.VALUE)).isEqualTo(JSNumber.of(42));
        assertThat(first.value()).isEqualTo(JSNumber.of(1));
        assertThat(generator.step()).isSameAs(JSIteratorHelper.ITERATOR_DONE);
        assertThat(generator.step()).isSameAs(JSIteratorHelper.ITERATOR_DONE);
        assertThat(state.getLastYieldResult()).isNull();
    }
}
