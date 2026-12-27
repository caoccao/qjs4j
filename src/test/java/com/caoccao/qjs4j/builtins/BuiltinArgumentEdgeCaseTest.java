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

package com.caoccao.qjs4j.builtins;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/**
 * Built-ins treat an empty or missing argument the way the specification and V8 do.
 * <ul>
 * <li>An error constructed with {@code ""} has its own {@code message}; only {@code undefined} leaves it out.</li>
 * <li>{@code Array.prototype.toString} falls back to {@code Object.prototype.toString} when {@code join} is not
 * callable, {@code undefined} included; {@code join} accepts a primitive receiver and renders a cycle as "".</li>
 * <li>A missing argument to a string method is {@code undefined}: {@code "abc".at()} is {@code "a"}, and a missing
 * search string is the string {@code "undefined"}.</li>
 * </ul>
 */
public class BuiltinArgumentEdgeCaseTest extends BaseJavetTest {
    @Test
    public void testArrayIsGuardedOnlyOnceItsLengthAndSeparatorAreRead() {
        // V8 registers an array as being joined after reading its length and converting the separator, so a separator
        // or a length getter that joins the same array still joins it. Registering first rendered the inner join as "".
        assertStringWithJavet("""
                const a = [1, 2];
                const viaSeparator = a.join({ toString() { return a.join('-'); } });
                const b = [1, 2];
                const viaToLocaleString = b.join({ toString() { return b.toLocaleString(); } });
                let joinInner;
                let joinFirst = true;
                const o = { 0: 'x', 1: 'y', get length() {
                  if (joinFirst) { joinFirst = false; joinInner = Array.prototype.join.call(o, '+'); }
                  return 2;
                } };
                const joinOuter = Array.prototype.join.call(o, '/');
                let localeInner;
                let localeFirst = true;
                const p = { 0: 'x', 1: 'y', get length() {
                  if (localeFirst) { localeFirst = false; localeInner = Array.prototype.toLocaleString.call(p); }
                  return 2;
                } };
                const localeOuter = Array.prototype.toLocaleString.call(p);
                const c = [1, 2];
                const cycleInSeparator = c.join({ toString() { return String(c.join(c)); } });
                JSON.stringify([viaSeparator, viaToLocaleString, joinInner, joinOuter, localeInner, localeOuter,
                  cycleInSeparator, c.join(undefined), c.join()])""");
    }

    @Test
    public void testArrayJoinAndToString() {
        assertStringWithJavet(
                """
                        var c = [1];
                        c.push(c);
                        JSON.stringify([c.join(), c.toString(), c.toLocaleString(), String([1, [2, [3]]]), [c, c].join('|')])""",
                """
                        var a = [1, 2];
                        a.join = undefined;
                        var b = [1, 2];
                        b.join = 5;
                        [String(a), String(b), Array.prototype.toString.call({ join: () => 'J' }),
                          Array.prototype.toString.call({})].join(' ')""",
                """
                        [Array.prototype.join.call('abc'), Array.prototype.join.call(5), Array.prototype.join.call(true),
                          Array.prototype.join.call({ length: 2, 0: 'x' })].join(' ')""",
                """
                        var d = [1];
                        var e = [d];
                        d.push(e);
                        var o = { length: 2, 0: 1 };
                        o[1] = o;
                        [d.join('-'), e.join('+'), Array.prototype.join.call(o)].join(' ')""", """
                        var f = [1, 2];
                        f.toString = function () { return 'F' };
                        [f, f].join()""",
                """
                        try { [{ toString() { throw new Error('element') } }, 2].join(); 'no' } catch (x) { x.message }""",
                """
                        try { [1, 2].join({ toString() { throw new Error('separator') } }); 'no' } catch (x) { x.message }""",
                """
                        try { Array.prototype.join.call({ get length() { throw new Error('length') } }); 'no' }
                        catch (x) { x.message }""");
    }

    @Test
    public void testErrorsWithAnEmptyMessage() {
        assertStringWithJavet("""
                JSON.stringify([Error(''), Error(undefined), TypeError(''), Error(0), AggregateError([], ''),
                  SuppressedError(1, 2, ''), RangeError(''), new EvalError(''), new URIError(''), new SyntaxError(''),
                  new ReferenceError(''), Error(), new Error('', { cause: 1 }), AggregateError([])]
                  .map(e => Object.hasOwn(e, 'message')))""", """
                JSON.stringify([Object.getOwnPropertyNames(new Error('', { cause: 1 })), String(new Error('')),
                  Object.getOwnPropertyDescriptor(new TypeError(''), 'message')])""");
    }

    @Test
    public void testErrorsWithAnUndefinedMessageAndOptions() {
        // An undefined message defines none, even when options follow.
        assertStringWithJavet("""
                ['Error', 'TypeError', 'RangeError', 'ReferenceError', 'SyntaxError', 'URIError', 'EvalError']
                  .map(name => {
                    const C = globalThis[name];
                    return [Object.hasOwn(new C(), 'message'), Object.hasOwn(new C(undefined, { cause: 1 }), 'message'),
                      Object.hasOwn(new C('', { cause: 2 }), 'message'), new C(undefined, { cause: 3 }).cause].join();
                  })
                  .concat([[Object.hasOwn(new AggregateError([]), 'message'),
                    Object.hasOwn(new AggregateError([], undefined), 'message'),
                    Object.hasOwn(new AggregateError([], undefined, { cause: 4 }), 'message'),
                    new AggregateError([], undefined, { cause: 4 }).cause].join()])
                  .join(' | ')""");
    }

    @Test
    public void testJoinOfAnArrayLikeWhoseElementThrows() {
        assertStringWithJavet("""
                try {
                  Array.prototype.join.call({ length: 2, get 1() { throw new Error('element getter') } });
                  'no'
                } catch (e) { e.message }""");
    }

    @Test
    public void testMissingArguments() {
        assertStringWithJavet(
                """
                        const calls = [
                            () => [1, 2].with(0), () => [1, 2].with(), () => 'a'.anchor(), () => 'a'.link(), () => 'a'.fontcolor(null), () => Object.hasOwn({ undefined: 1 }), () => Reflect.deleteProperty({}),
                            () => ({ get undefined() { return 1; } }).__lookupGetter__(), () => BigInt.asIntN(8), () => BigInt.asUintN(), () => new Intl.RelativeTimeFormat('en').format(1),
                            () => new Intl.RelativeTimeFormat('en').formatToParts(), () => Object.defineProperty({}), () => Object.defineProperty({}, 'a'), () => Object.defineProperty({}, 'a', 1),
                            () => Reflect.defineProperty({}, 'a'), () => /a/[Symbol.split]().length, () => Array.from(), () => Array.from(null)];
                        calls.map(call => { try { return typeof call() === 'function' ? 'function' : String(call()); } catch (e) { return `${e.name}: ${e.message}`; } }).join('\\n')""");
    }

    @Test
    public void testNumbersFromObjectsThatConvertToBigInts() {
        assertStringWithJavet(
                """
                        const log = [], value = { valueOf: () => 2n ** 60n + 1n }, target = new Proxy(function () { }, { get(o, key) { log.push(key); return o[key]; } });
                        const attempts = [() => Number(value), () => new Number(value).valueOf(), () => Number({ [Symbol.toPrimitive]: (hint) => { log.push(hint); return -5n; } }), () => Number(Object(7n)), () => [8n].map(Number), () => Reflect.construct(Number, [{ valueOf() { throw 'first'; } }], target), () => Reflect.construct(Number, [{ valueOf: () => 1n }], target).constructor === Function, () => Number(Symbol()), () => +value];
                        attempts.map((attempt) => {
                          try { return String(attempt()); } catch (error) { return `threw ${error}`; }
                        }).join('\\n') + log.map(String);""");
    }

    @Test
    public void testObservableSteps() {
        assertStringWithJavet(
                """
                        const log = [], note = (name, value) => (log.push(name), value);
                        const watch = (target, name) => new Proxy(target, {
                          get: (o, key) => note(`${name}.${String(key)}`, Reflect.get(o, key)),
                          deleteProperty: (o, key) => note(`delete ${name}.${String(key)}`, Reflect.deleteProperty(o, key)),
                          set: (o, key, value) => note(`set ${name}.${String(key)}`, Reflect.set(o, key, value)),
                        });
                        const attempts = [
                          () => Array.prototype.splice.call(watch({ length: 5, 0: 0, 1: 1, 4: 4 }, 'o'), 0, 3).length,
                          () => { const o = {}; try { Object.defineProperties(o, { a: { value: 1 }, b: 1 }); } catch (error) { return `${error} ${Object.getOwnPropertyNames(o)}`; } },
                          () => String.raw({ raw: 1 }), () => String.raw({ raw: watch({ length: 2, 0: 'a', 1: 'b' }, 'raw') }, 1),
                          () => 'a'.match(watch({ [Symbol.match]: 1 }, 'matcher')), () => String(RegExp(watch({ [Symbol.match]: true, source: 'x', flags: 'g', constructor: RegExp }, 'pattern'))),
                          () => new Int8Array('-1').length, () => { class T extends Uint8Array { toString() { return 'mine'; } join() { return 'joined'; } } return `${new T(2)} ${String(new T(1))}`; },
                          () => { const a = new Uint8Array(2); a.buffer.transfer(); return String(a); }, () => [].toSpliced.call({ length: 2 ** 53 - 1 }, 0, 0),
                          () => Math.hypot({ valueOf: () => note('first', 1) }, { valueOf() { throw 'second'; } }, { valueOf: () => note('third', 1) }), () => Math.imul({ valueOf() { throw 'x'; } }, { valueOf: () => note('y', 1) }),
                          () => Date.UTC({ valueOf() { throw 'year'; } }, { valueOf: () => note('month', 1) }), () => 'a'.localeCompare({ toString() { throw 'that'; } }, 'invalid_tag'), () => new Intl.Collator('en', null), () => new Intl.NumberFormat('en', { minimumFractionDigits: 1.5 }).resolvedOptions().minimumFractionDigits,
                          () => typeof Iterator.prototype.next, () => [][Symbol.iterator]().next.call({}), () => { const o = {}; Object.setPrototypeOf(o, Iterator.prototype); o.constructor = 1; return Object.getOwnPropertyNames(o); },
                        ];
                        attempts.map((attempt) => {
                          log.length = 0;
                          let result;
                          try { result = String(attempt()); } catch (error) { result = `threw ${error}`; }
                          return `${result} [${log}]`;
                        }).join('\\n')""");
    }

    @Test
    public void testOrderOfConversions() {
        assertStringWithJavet(
                """
                        const log = [];
                        const argument = name => ({ [Symbol.toPrimitive]() { log.push(name); return 1; } }), options = name => new Proxy({}, { get(target, key) { log.push(`${name} ${String(key)}`); } });
                        const target = new Proxy({}, { isExtensible() { log.push('isExtensible'); return true; }, ownKeys() { log.push('ownKeys'); return []; } });
                        const calls = [
                            () => new Date(0).setMilliseconds(argument('a'), argument('b')), () => new Date(0).setSeconds(argument('a'), argument('b'), argument('c')),
                            () => new Date(0).setMinutes(argument('a'), argument('b'), argument('c'), argument('d')), () => new Date(0).setUTCHours(argument('a'), argument('b'), argument('c'), argument('d'), argument('e')),
                            () => new Date(0).setFullYear(argument('a'), argument('b'), argument('c'), argument('d')), () => Object.defineProperty({}, argument('a'), 1), () => BigInt.asIntN(argument('a')),
                            () => Intl.NumberFormat.supportedLocalesOf('a', options('b')), () => new Intl.Locale('a', options('b')), () => new Intl.Segmenter('en', 1), () => new Uint8Array(1).toBase64(1),
                            () => Object.isFrozen(target), () => Object.isSealed(target)];
                        calls.map(call => {
                            log.length = 0;
                            try { call(); } catch (e) { log.push(e.name); }
                            return log.join();
                        }).join('\\n')""");
    }

    @Test
    public void testSearchAfterAnError() {
        assertStringWithJavet(
                """
                        const log = [], search = (exec, flags = '') => {
                          const expression = { get lastIndex() { log.push('get'); return 5; }, set lastIndex(value) { log.push(`set ${value}`); }, exec };
                          try { return RegExp.prototype[Symbol.search].call(expression, 'a'); } catch (error) { return error; }
                        };
                        [search(() => null), search(() => ({ index: 3 })), search(() => { throw 'exec'; }), search(1), search(() => 1), log].join('\\n');""");
    }

    @Test
    public void testStringMethodsWithoutArguments() {
        assertStringWithJavet("""
                JSON.stringify(['abc'.at(), 'abc'.at(undefined), 'abc'.at(-1), ''.at(), 'undefined'.includes(),
                  'xundefined'.indexOf(), 'undefinedundefined'.lastIndexOf(), 'undefinedx'.startsWith(),
                  'xundefined'.endsWith(), 'abc'.includes(), 'abc'.indexOf(), 'abc'.startsWith(), 'abc'.endsWith(),
                  'abc'.lastIndexOf()])""");
    }

    @Test
    public void testThrowingTraps() {
        // An error of a trap closes iterators and rejects promises like the error of a getter.
        assertStringWithJavet(
                """
                        const log = [], bad = new Proxy({}, { get(o, key) { throw new RangeError(String(key)); } }), iterator = { next() { return { done: true }; }, get return() { log.push('return'); } };
                        const caught = (promise) => { promise.catch(() => { }); return promise instanceof Promise; };
                        const attempts = [
                          () => Iterator.prototype.take.call(iterator, bad), () => Iterator.prototype.drop.call(iterator, bad), () => caught(Promise.all(bad)), () => caught(Promise.race(bad)), () => caught(Promise.any(bad)), () => caught(Promise.allSettled(bad)),
                          () => Array.from({ [Symbol.iterator]: () => ({ next: () => ({ value: bad }), get return() { log.push('return'); } }) }, Number), () => new Map([bad]), () => new Set(bad), () => Object.fromEntries([bad]), () => new SuppressedError(1, 2, 'text', bad).message, () => Object.keys(new Proxy({}, { ownKeys() { throw 'keys'; } })),
                          () => Object.prototype.isPrototypeOf.call('a', new Proxy({}, { getPrototypeOf() { log.push('getPrototypeOf'); return null; } })), () => caught(new Promise((resolve) => resolve(bad)))];
                        attempts.map((attempt) => {
                          log.length = 0;
                          try { return `${attempt()} ${log}`; } catch (error) { return `threw ${error} ${log}`; }
                        }).join('\\n');""");
    }
}
