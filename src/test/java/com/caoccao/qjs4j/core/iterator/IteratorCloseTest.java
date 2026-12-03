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

package com.caoccao.qjs4j.core.iterator;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/**
 * IteratorClose as every built-in, statement and iterator helper runs it, compared with V8. After a normal completion a
 * {@code return} that is not callable, and a {@code return()} that gives back a non-object, are TypeErrors, and an
 * error from {@code return()} replaces the completion. After a throw completion nothing {@code return()} does can
 * replace the original error, and {@code return()} runs once.
 */
public class IteratorCloseTest extends BaseJavetTest {
    @Test
    public void testAnIteratorHelperReturnClosesTheUnderlyingIteratorAndReportsDone() {
        assertStringWithJavet("""
                var log = [];
                var source = { [Symbol.iterator]() { return this; }, next() { return { done: false, value: 1 }; },
                  return() { log.push('return'); return { value: 7, done: false }; } };
                var it = Iterator.from(source).take(5);
                it.next();
                log.push(JSON.stringify(it.return()), JSON.stringify(it.next()));
                log.join()""", """
                var log = [];
                var source = { [Symbol.iterator]() { return this; }, next() { return { done: false, value: 1 }; },
                  return() { log.push('return'); return { value: 7, done: false }; } };
                var it = Iterator.from(source).map(x => x);
                log.push(JSON.stringify(it.return()), JSON.stringify(it.return()));
                log.join()""", """
                var log = [];
                var source = { [Symbol.iterator]() { return this; }, next() { return { done: false, value: 1 }; },
                  return() { log.push('return'); return {}; } };
                var it = Iterator.concat(source);
                log.push(JSON.stringify(it.return()));
                it = Iterator.concat(source);
                it.next();
                log.push(JSON.stringify(it.return()));
                log.join()""", """
                var log = [];
                function iter(name) {
                  return { [Symbol.iterator]() { return this; }, next() { return { done: false, value: 1 }; },
                    return() { log.push(name); return {}; } };
                }
                var it = Iterator.from(iter('outer')).flatMap(x => iter('inner'));
                it.next();
                log.push(JSON.stringify(it.return()));
                log.join()""");
    }

    @Test
    public void testAnIteratorHelperReturnReportsWhatTheUnderlyingReturnGives() {
        assertErrorWithJavet("""
                var source = { next() { return { done: false, value: 1 }; }, return() { return 1; } };
                var it = Iterator.prototype.take.call(source, 5);
                it.next();
                it.return()""", """
                var source = { next() { return { done: false, value: 1 }; }, return() { return 1; } };
                Iterator.prototype.drop.call(source, 0).return()""", """
                var source = { next() { return { done: false, value: 1 }; }, return: 5 };
                Iterator.prototype.map.call(source, x => x).return()""", """
                var source = { [Symbol.iterator]() { return this; }, next() { return { done: false, value: 1 }; },
                  return() { return 1; } };
                var it = Iterator.concat(source);
                it.next();
                it.return()""", """
                var source = { next() { return { done: false, value: 1 }; }, return() { return 1; } };
                var it = Iterator.prototype.take.call(source, 0);
                it.next()""", """
                var source = { next() { return { done: false, value: 1 }; }, return: 5 };
                Iterator.prototype.some.call(source, x => true)""", """
                var source = { next() { return { done: false, value: 1 }; }, return() { return 1; } };
                Iterator.prototype.find.call(source, x => true)""");
    }

    @Test
    public void testAsyncIteratorDisposeRejectsANonCallableReturn() {
        assertStringWithJavet(
                """
                        var AsyncIteratorPrototype = Object.getPrototypeOf(Object.getPrototypeOf(async function* () {}).prototype);
                        var dispose = AsyncIteratorPrototype[Symbol.asyncDispose];
                        Promise.all([dispose.call({ return: 5 }), dispose.call({}), dispose.call({ return() { return 7; } })]
                            .map(p => p.then(v => 'fulfilled ' + v, e => e.name + ': ' + e.message)))
                          .then(results => results.join(' | '))""");
    }

    @Test
    public void testBuiltInsCloseAnIteratorOnceAfterAThrow() {
        assertStringWithJavet("""
                var log = [];
                var it = { [Symbol.iterator]() { return this; }, next() { return { done: false, value: 99 }; },
                  return() { log.push('return'); throw new RangeError('r'); } };
                try { Object.fromEntries(it); } catch (e) { log.push(e.name + ': ' + e.message); }
                log.join()""", """
                var log = [];
                var it = { [Symbol.iterator]() { return this; }, next() { return { done: false, value: 99 }; },
                  return: 5 };
                try { Object.fromEntries(it); } catch (e) { log.push(e.name + ': ' + e.message); }
                log.join()""", """
                var log = [];
                var it = { [Symbol.iterator]() { return this; }, next() { return { done: false, value: 99 }; } };
                Object.defineProperty(it, 'return', { get() { log.push('get'); throw new RangeError('g'); } });
                try { Object.fromEntries(it); } catch (e) { log.push(e.name); }
                log.join()""", """
                var log = [];
                var it = { [Symbol.iterator]() { return this; },
                  next() { return { done: false, value: { get 0() { throw new EvalError('key'); } } }; },
                  return() { log.push('return'); throw new RangeError('r'); } };
                try { Object.fromEntries(it); } catch (e) { log.push(e.name); }
                log.join()""", """
                var log = [];
                var it = { [Symbol.iterator]() { return this; }, next() { return { done: false, value: 1 }; },
                  return() { log.push('return'); throw new RangeError('r'); } };
                try { Object.groupBy(it, () => { throw new EvalError('cb'); }); } catch (e) { log.push(e.name); }
                log.join()""", """
                var log = [];
                var it = { [Symbol.iterator]() { return this; }, next() { return { done: false, value: 1 }; },
                  return() { log.push('return'); throw new RangeError('r'); } };
                try { new Map(it); } catch (e) { log.push(e.name + ': ' + e.message); }
                log.join()""", """
                var log = [];
                var it = { [Symbol.iterator]() { return this; }, next() { return { done: false, value: Symbol('s') }; },
                  return() { log.push('return'); return 1; } };
                try { new WeakMap(it); } catch (e) { log.push(e.name + ': ' + e.message); }
                log.join()""", """
                var log = [];
                var add = Set.prototype.add;
                Set.prototype.add = function () { throw new EvalError('add'); };
                var it = { [Symbol.iterator]() { return this; }, next() { return { done: false, value: 1 }; },
                  return() { log.push('return'); throw new RangeError('r'); } };
                try { new Set(it); } catch (e) { log.push(e.name); } finally { Set.prototype.add = add; }
                log.join()""", """
                var log = [];
                var it = { [Symbol.iterator]() { return this; }, next() { return { done: false, value: 1 }; },
                  return() { log.push('return'); throw new RangeError('r'); } };
                try { Array.from(it, () => { throw new EvalError('map'); }); } catch (e) { log.push(e.name); }
                log.join()""", """
                var log = [];
                var it = { [Symbol.iterator]() { return this; }, next() { return { done: false, value: 1 }; },
                  return() { log.push('return'); throw new RangeError('r'); } };
                try { Map.groupBy(it, () => { throw new EvalError('cb'); }); } catch (e) { log.push(e.name); }
                log.join()""", """
                var log = [];
                var it = { [Symbol.iterator]() { return this; }, next() { return { done: false, value: 1 }; },
                  return() { log.push('return'); throw new RangeError('r'); } };
                try { new Intl.ListFormat('en').format(it); } catch (e) { log.push(e.name + ': ' + e.message); }
                log.join()""");
    }

    @Test
    public void testCallableProxiesAreCallableToTheIteratorBuiltIns() {
        assertStringWithJavet("""
                var double = new Proxy(function (x) { return x * 2; }, {});
                var isTwo = new Proxy(function (x) { return x === 2; }, {});
                [Iterator.from([1, 2]).map(double).toArray().join(), Iterator.from([1, 2]).some(isTwo),
                 Iterator.from([1, 2]).filter(isTwo).toArray().join()].join(';')""", """
                var source = { [Symbol.iterator]: new Proxy(function () { return [7][Symbol.iterator](); }, {}) };
                [Iterator.from(source).next().value, Iterator.concat(source).next().value].join()""", """
                var wrapped = { next: new Proxy(function () { return { done: false, value: 8 }; }, {}),
                  return: new Proxy(function () { return { done: true, value: 3 }; }, {}) };
                var it = Iterator.from(wrapped);
                JSON.stringify([it.next(), it.return()])""", """
                var log = [];
                var it = { __proto__: Iterator.prototype, return: new Proxy(function () { log.push('return'); }, {}) };
                log.push(String(it[Symbol.dispose]()));
                log.join()""", """
                var log = [];
                class M extends Map {}
                M.prototype.set = new Proxy(function (k, v) { log.push(k + '=' + v); return this; }, {});
                new M([['a', 1]]);
                log.join()""",
                """
                        var log = [];
                        var it = { [Symbol.iterator]() { return this; }, next() { return { done: false, value: 1 }; },
                          return: new Proxy(function () { log.push('return'); return {}; }, {}) };
                        try { throw (() => { for (var x of it) throw new EvalError('body'); })(); } catch (e) { log.push(e.name); }
                        log.join()""");
    }

    @Test
    public void testFlatMapClosesTheInnerIteratorBeforeTheOuterOne() {
        assertStringWithJavet("""
                var log = [];
                function iter(name, result) {
                  return { [Symbol.iterator]() { return this; }, next() { return { done: false, value: 1 }; },
                    return() { log.push(name); return result(); } };
                }
                var it = Iterator.from(iter('outer', () => ({}))).flatMap(x => iter('inner', () => 1));
                it.next();
                try { it.return(); } catch (e) { log.push(e.name + ': ' + e.message); }
                log.join()""", """
                var log = [];
                function iter(name, result) {
                  return { [Symbol.iterator]() { return this; }, next() { return { done: false, value: 1 }; },
                    return() { log.push(name); return result(); } };
                }
                var it = Iterator.from(iter('outer', () => 1))
                  .flatMap(x => iter('inner', () => { throw new RangeError('inner'); }));
                it.next();
                try { it.return(); } catch (e) { log.push(e.name); }
                log.join()""", """
                var log = [];
                var outer = { [Symbol.iterator]() { return this; }, next() { return { done: false, value: 1 }; },
                  return() { log.push('outer'); return {}; } };
                var inner = { [Symbol.iterator]() { return this }, next() { throw new EvalError('next'); },
                  return() { log.push('inner'); return {}; } };
                try { Iterator.from(outer).flatMap(x => inner).next(); } catch (e) { log.push(e.name); }
                log.join()""");
    }

    @Test
    public void testIteratorDisposeReturnsUndefinedWhateverReturnGives() {
        assertStringWithJavet("""
                var log = [];
                var it = { __proto__: Iterator.prototype, return() { log.push('return'); return 5; } };
                log.push(String(it[Symbol.dispose]()), String(Iterator.prototype[Symbol.dispose].call({})));
                log.join()""",
                """
                        Number.prototype.return = function () { return typeof this; };
                        try { String(Iterator.prototype[Symbol.dispose].call(5)); } finally { delete Number.prototype.return; }""");
        assertErrorWithJavet("({ __proto__: Iterator.prototype, return: 5 })[Symbol.dispose]()", """
                class C extends Iterator { get return() { return 's'; } }
                new C()[Symbol.dispose]()""");
    }

    @Test
    public void testIteratorFromWrapperKeepsNoStateOfItsOwn() {
        assertStringWithJavet("""
                var calls = 0;
                var wrapped = { next() { calls++; return { done: true, value: calls }; } };
                var it = Iterator.from(wrapped);
                JSON.stringify([it.next(), it.next(), it.return(), it.next(), calls])""", """
                var log = [];
                var wrapped = { next() { return { done: false, value: 1 }; },
                  return() { log.push('return'); return { value: 'r', done: true }; } };
                var it = Iterator.from(wrapped);
                log.push(JSON.stringify(it.return()), JSON.stringify(it.return()));
                log.join()""");
        assertErrorWithJavet("Iterator.from({ next: 5 }).next()",
                "Iterator.from({ next() { return 1; }, return: 5 }).return()",
                "Iterator.from({ [Symbol.iterator]: 5 })", "Iterator.from({ [Symbol.iterator]() { return 5; } })",
                "Iterator.from(5)");
    }

    @Test
    public void testIteratorHelpersReportV8Messages() {
        assertErrorWithJavet("Iterator.from([1]).map(5)", "Iterator.prototype.map.call(5, x => x)",
                "Iterator.from([1]).some(5)", "Iterator.from([]).reduce((a, b) => a)", "Iterator.from([1]).take(NaN)",
                "Iterator.from([1]).take(-1)", "Iterator.from([1]).drop(-Infinity)",
                "Iterator.prototype.map.call({ next: 5 }, x => x).next()",
                "Iterator.prototype.map.call({ next() { return 1; } }, x => x).next()",
                "Iterator.from([1]).flatMap(x => 5).next()",
                "Iterator.from([1]).flatMap(x => ({ [Symbol.iterator]: 5 })).next()",
                "Iterator.from([1]).flatMap(x => ({ [Symbol.iterator]() { return 5; } })).next()", "Iterator.concat(5)",
                "Iterator.concat({ [Symbol.iterator]: 5 })",
                "Iterator.concat({ [Symbol.iterator]() { return 5; } }).next()",
                "var it; it = Iterator.from([1]).map(x => it.next()); it.next()",
                "Iterator.prototype.toArray.call({ next: 5 })");
        assertStringWithJavet(
                """
                        var log = [];
                        var source = { next() { return { done: false, value: 1 }; }, return() { log.push('return'); return {}; } };
                        try { Iterator.prototype.take.call(source, -1); } catch (e) { log.push(e.name); }
                        try { Iterator.prototype.map.call(source, 5); } catch (e) { log.push(e.name); }
                        log.push(JSON.stringify(Iterator.prototype.take.call(source, -0.5).next()));
                        log.join()""");
    }

    @Test
    public void testSetMethodsCloseTheOtherSetsKeysIterator() {
        assertErrorWithJavet("""
                new Set([1, 2]).isSupersetOf({ size: 1, has() { return true; },
                  keys() { return { next() { return { done: false, value: 99 }; }, return: 5 }; } })""", """
                new Set([1, 2]).isSupersetOf({ size: 1, has() { return true; },
                  keys() { return { next() { return { done: false, value: 99 }; }, return() { return 1; } }; } })""",
                """
                        new Set([1, 2]).isSupersetOf({ size: 1, has() { return true; },
                          keys() { return { next() { return { done: false, value: 99 }; }, return: {} }; } })""", """
                        new Set([1, 2]).isSupersetOf({ size: 1, has() { return true; },
                          keys() { return { next() { return { done: false, value: 99 }; },
                            return() { throw new RangeError('r'); } }; } })""", """
                        new Set([1, 2]).isDisjointFrom({ size: 1, has() { return true; },
                          keys() { return { next() { return { done: false, value: 1 }; }, return: 5 }; } })""",
                """
                        new Set([1, 2]).isDisjointFrom({ size: 1, has() { return true; },
                          keys() { return { next() { return { done: false, value: 1 }; }, return() { return 1; } }; } })""",
                """
                        new Set([1, 2]).isDisjointFrom({ size: 1, has() { return true; },
                          keys() { return { next() { return { done: false, value: 1 }; }, return: '' }; } })""",
                """
                        new Set([1, 2]).isDisjointFrom({ size: 1, has() { return true; },
                          keys() { return { next() { return { done: false, value: 1 }; }, return: Symbol('s') }; } })""",
                """
                        new Set([1]).union({ size: 1, has() { return true; }, keys() { return { next() { return 1; } }; } })""");
        assertStringWithJavet(
                """
                        var log = [];
                        function other(ret, value) {
                          return { size: 1, has() { return true; },
                            keys() { return { next() { return { done: false, value: value }; }, return: ret }; } };
                        }
                        log.push(new Set([1, 2]).isSupersetOf(other(undefined, 99)), new Set([1, 2]).isSupersetOf(other(null, 99)),
                          new Set([1, 2]).isDisjointFrom(other(function () { log.push('return'); return {}; }, 1)));
                        log.join()""");
    }

    @Test
    public void testStatementsCloseWithV8Messages() {
        assertErrorWithJavet("""
                var it = { [Symbol.iterator]() { return this; }, next() { return { done: false, value: 1 }; },
                  return() { return 1; } };
                var [a] = it""", """
                var it = { [Symbol.iterator]() { return this; }, next() { return { done: false, value: 1 }; },
                  return: 5 };
                for (var x of it) break""", """
                var it = { [Symbol.iterator]() { return this; }, next() { return { done: false, value: 1 }; },
                  return: {} };
                var [a] = it""", """
                var it = { [Symbol.iterator]() { return this; }, next() { return { done: false, value: 1 }; },
                  return() { return 1; } };
                function* g() { try { yield* it; } finally { } }
                var gen = g();
                gen.next();
                gen.throw(new EvalError('t'))""");
        assertStringWithJavet("""
                var log = [];
                var it = { [Symbol.iterator]() { return this; }, next() { return { done: false, value: 1 }; },
                  return() { log.push('return'); throw new RangeError('r'); } };
                try { for (var x of it) throw new EvalError('body'); } catch (e) { log.push(e.name); }
                try { for (var x of it) break; } catch (e) { log.push(e.name); }
                try { var [a] = it; } catch (e) { log.push(e.name); }
                log.join()""");
    }
}
