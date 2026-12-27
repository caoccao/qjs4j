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
package com.caoccao.qjs4j.core.error;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/** Compares the errors of built-in functions for wrong arguments with V8. */
public class ArgumentErrorTest extends BaseJavetTest {
    @Test
    public void testArguments() {
        assertStringWithJavet(
                """
                        const shared = new SharedArrayBuffer(8);
                        const resizable = new ArrayBuffer(8, { maxByteLength: 16 });
                        const view = new DataView(new ArrayBuffer(8));
                        [
                          () => new ArrayBuffer(-1), () => new ArrayBuffer(8, { maxByteLength: 4 }), () => ArrayBuffer(1), () => resizable.resize(17), () => new ArrayBuffer(8).resize(1), () => shared.grow(1),
                          () => new Uint8Array(-1), () => new Uint16Array(new ArrayBuffer(3)), () => new Uint16Array(new ArrayBuffer(4), 1), () => new Uint16Array(new ArrayBuffer(4), 2, 2), () => new Uint8Array(new ArrayBuffer(4), 5),
                          () => Uint8Array(1), () => new Uint8Array(1).set([1, 2]), () => new Uint8Array(1).set([1], -1), () => new Uint8Array(1).with(1, 0), () => new BigInt64Array([1]), () => new Uint8Array([1n]), () => new BigInt64Array(1).fill(1),
                          () => new DataView({}), () => new DataView(new ArrayBuffer(1), 2), () => new DataView(new ArrayBuffer(1), 0, 2), () => view.getInt8(8), () => view.setInt16(-1), () => view.setBigInt64(0, 1), () => view.setBigInt64(0, { [Symbol.toPrimitive]: 1 }),
                          () => Atomics.add([], 0, 0), () => Atomics.add(new Float32Array(1), 0, 0), () => Atomics.add(new Int32Array(1), 1, 0), () => Atomics.notify(new Int16Array(1), 0), () => Atomics.wait(new Int32Array(1), 0, 0),
                          () => new Map([1]), () => new Map(1), () => new WeakSet([1]), () => new WeakMap().set(1), () => new WeakRef(1), () => new FinalizationRegistry(1), () => new FinalizationRegistry(() => 1).register(1), () => new Set().union(1), () => new Set().union({ size: -1 }),
                          () => new Array(-1), () => new Array(1.5), () => [].reduce((a) => a), () => [].flatMap(1), () => [1].with(1, 0), () => Array.from(1, 1), () => Array.from({ [Symbol.iterator]: 1 }), () => [].toSorted(1), () => [].at(Symbol()),
                          () => Object.defineProperty(1, 'a', {}), () => Object.defineProperty({}, 'a', 1), () => Object.defineProperty({}, 'a', { get: 1 }), () => Object.defineProperty({}, 'a', { get() {}, value: 1 }), () => Object.create(1), () => Object.setPrototypeOf({}, 1), () => Object.setPrototypeOf({}), () => Object.fromEntries([1]), () => Object.groupBy(1, String),
                          () => Reflect.construct(1), () => Reflect.construct(Date), () => Reflect.construct(Date, 1), () => Reflect.apply(1), () => Reflect.ownKeys(1), () => new Proxy(1, {}), () => new Proxy({}, 1), () => Proxy.revocable(1, {}),
                          () => new RegExp('('), () => new RegExp('a', 'x'), () => 'a'.matchAll(/a/), () => 'a'.replaceAll(/a/, ''), () => 'a'.startsWith(/a/), () => 'a'.repeat(-1), () => 'a'.normalize('x'), () => String.fromCodePoint(-1), () => String.fromCodePoint(1.5), () => String.raw(), () => 'a'.codePointAt(1n),
                          () => (1).toFixed(101), () => (1).toPrecision(0), () => (1).toExponential(-1), () => (1).toString(1), () => 1n.toString(37), () => BigInt(1.5), () => BigInt('x'), () => BigInt(undefined), () => BigInt.asIntN(-1, 1n), () => BigInt.asIntN(1, 1), () => isNaN(1n), () => isFinite(Symbol()), () => Math.max(1n), () => Math.hypot(Symbol(), 1n), () => Date.UTC(Symbol(), 1n), () => new Date(1n),
                          () => Symbol.keyFor(1), () => new Symbol(), () => Symbol(Symbol()), () => new BigInt(1), () => Promise(), () => new Promise(1), () => Promise.resolve.call(1), () => Iterator.from(1), () => new Iterator(), () => [].values().take(-1), () => [].values().drop(NaN), () => [].values().map(1), () => [].values().reduce(1),
                          () => new Date(NaN).toISOString(), () => new Date(0)[Symbol.toPrimitive]('x'), () => Date.prototype[Symbol.toPrimitive].call(1, 'number'), () => structuredCloneOfNothing, () => Function('a', '}'), () => Function('/*', '*/){'), () => Function('function () {}'),
                          () => Error.captureStackTrace(1), () => new AggregateError(1), () => new SuppressedError(Symbol(), 1, Symbol()), () => decodeURIComponent('%'), () => encodeURIComponent('\\ud800'), () => JSON.rawJSON({}), () => JSON.parse('{'), () => new DisposableStack().use(1), () => new DisposableStack().adopt(1, 1),
                        ].map((attempt, index) => { try { attempt(); return `${index}: no error`; } catch (error) { return `${index}: ${error}`; } }).join('\\n');""");
    }

    @Test
    public void testFirstFailingConversionIsTheLastOne() {
        assertStringWithJavet(
                """
                        const log = [];
                        const value = (name, fails) => ({ [Symbol.toPrimitive]() { log.push(name); if (fails) throw new RangeError(name); return 1; } });
                        const attempts = [
                          () => Math.hypot(value('a'), value('b', true), value('c')), () => Math.imul(value('a', true), value('b')), () => Math.max(value('a', true), value('b')), () => Date.UTC(value('a'), value('b', true), value('c')),
                          () => new Date(0).setHours(value('a', true), value('b')), () => 'abc'.substring(value('a', true), value('b')), () => 'abc'.padStart(value('a', true), value('b')), () => 'abc'.replaceAll(value('a', true), value('b')), () => 'abc'.split(value('a'), value('b', true)),
                          () => [1, 2].fill(0, value('a', true), value('b')), () => [1, 2].splice(value('a', true), value('b')), () => new Uint8Array(2).subarray(value('a', true), value('b')), () => new Uint8Array(new ArrayBuffer(8), value('a', true), value('b')),
                          () => new DataView(new ArrayBuffer(8), value('a', true), value('b')), () => new DataView(new ArrayBuffer(8)).setInt8(value('a', true), value('b')), () => Atomics.store(new Int32Array(1), value('a', true), value('b')), () => BigInt.asIntN(value('a', true), value('b')),
                          () => new RegExp(value('a', true), value('b')), () => /a/.compile(value('a', true), value('b')), () => 'a'.localeCompare(value('a', true), value('b')), () => new Intl.Collator('en').compare(value('a', true), value('b')), () => new Intl.PluralRules('en').selectRange(value('a', true), value('b')),
                          () => new Temporal.PlainDate(value('a'), value('b', true), value('c')), () => new Temporal.Duration(value('a'), value('b', true), value('c')), () => new Temporal.PlainTime(value('a', true), value('b')), () => Temporal.PlainDate.from({ day: value('day'), year: value('year'), month: value('month', true) }), () => Function(value('a', true), value('b')),
                        ];
                        attempts.map((attempt) => { log.length = 0; let result; try { attempt(); result = 'no error'; } catch (error) { result = String(error); } return `${result} ${log}`; }).join('\\n');""");
    }

    @Test
    public void testIntlOptions() {
        assertStringWithJavet(
                """
                        const lines = [];
                        for (const [name, options] of Object.entries({
                          Collator: ['usage', 'localeMatcher', 'collation', 'numeric', 'caseFirst', 'sensitivity'],
                          NumberFormat: ['style', 'currency', 'currencyDisplay', 'currencySign', 'unit', 'unitDisplay', 'notation', 'minimumIntegerDigits', 'minimumFractionDigits', 'maximumFractionDigits', 'minimumSignificantDigits', 'roundingIncrement', 'roundingMode', 'roundingPriority', 'trailingZeroDisplay', 'compactDisplay', 'useGrouping', 'signDisplay', 'numberingSystem'],
                          DateTimeFormat: ['calendar', 'numberingSystem', 'hour12', 'hourCycle', 'timeZone', 'weekday', 'era', 'year', 'month', 'day', 'dayPeriod', 'hour', 'minute', 'second', 'fractionalSecondDigits', 'timeZoneName', 'formatMatcher', 'dateStyle', 'timeStyle'],
                          PluralRules: ['type', 'minimumIntegerDigits', 'roundingIncrement', 'roundingMode'], RelativeTimeFormat: ['style', 'numeric', 'numberingSystem'], ListFormat: ['type', 'style'], Segmenter: ['granularity'],
                          DurationFormat: ['style', 'years', 'yearsDisplay', 'hours', 'minutes', 'milliseconds', 'nanoseconds', 'fractionalDigits', 'numberingSystem'], Locale: ['language', 'script', 'region', 'calendar', 'collation', 'firstDayOfWeek', 'hourCycle', 'caseFirst', 'numeric', 'numberingSystem'],
                        })) {
                          for (const option of options) {
                            for (const value of ['', 'x!', 0, 1.5, NaN, null, true, Symbol(), 1n, {}, { toString() { throw new EvalError(option); } }]) {
                              try { new Intl[name]('en', { [option]: value }); lines.push(`${name} ${option}: no error`); }
                              catch (error) { lines.push(`${name} ${option}: ${error}`); }
                            }
                          }
                          for (const options of [null, 1, 'x', Symbol()]) {
                            try { new Intl[name]('en', options); lines.push(`${name}: no error`); } catch (error) { lines.push(`${name}: ${error}`); }
                          }
                          for (const locales of [null, 1, 'x', 'en_US', ['en', 'x'], [1], [undefined], Symbol()]) {
                            try { new Intl[name](locales); lines.push(`${name}: no error`); } catch (error) { lines.push(`${name}: ${error}`); }
                          }
                          try { Intl[name](); lines.push(`${name}: no error`); } catch (error) { lines.push(`${name}: ${error}`); }
                        }
                        lines.join('\\n');""");
    }

    @Test
    public void testRejections() {
        assertStringWithJavet(
                """
                        (async () => {
                          const lines = [];
                          const promise = Promise.resolve();
                          for (const attempt of [
                            () => Promise.all(1), () => Promise.any([]), () => Promise.any([Promise.reject(1)]), () => Promise.all({ [Symbol.iterator]: 1 }), () => Array.fromAsync(1, 1), () => Array.fromAsync({ [Symbol.asyncIterator]: 1 }),
                            () => { const self = new Promise((resolve) => promise.then(() => resolve(self))); return self; }, () => (async function* () {})().next.call(1), () => (async function* () {})().throw(new EvalError('x')), () => AsyncDisposableStack.prototype.disposeAsync.call({}),
                          ]) {
                            try { await attempt(); lines.push('no error'); } catch (error) { lines.push(String(error)); }
                          }
                          return lines.join('\\n');
                        })();""");
    }
}
