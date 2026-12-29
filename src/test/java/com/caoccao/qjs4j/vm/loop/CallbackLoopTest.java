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

package com.caoccao.qjs4j.vm.loop;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSIterator;
import com.caoccao.qjs4j.core.JSMap;
import com.caoccao.qjs4j.core.JSNativeFunction;
import com.caoccao.qjs4j.core.JSArray;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.JSRuntime;
import com.caoccao.qjs4j.core.JSRuntimeOptions;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import com.caoccao.qjs4j.vm.VirtualMachine;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Built-ins that call a function for each element. Their loops get generated code at once here, unless noted. */
public class CallbackLoopTest extends BaseJavetTest {
    /** Run a traversal without the Java code of a built-in. Return the index of the first element that is left. */
    private long cover(CallbackLoop.Form form, String source, String callback) {
        return start(form, source, callback, JSUndefined.INSTANCE).run(0);
    }

    @Override
    protected JSRuntime createRuntime() {
        return new JSRuntime(new JSRuntimeOptions().setLoopCompilationThreshold(0));
    }

    private CallbackLoop.Traversal start(CallbackLoop.Form form, String source, String callback, JSValue receiver) {
        JSObject elements = (JSObject) context.eval(source);
        long length = (long) ((JSNumber) elements.get(JSPropertyKey.LENGTH)).value();
        CallbackLoop.Traversal traversal = CallbackLoop.start(context, form, elements, length, false,
                context.eval(callback), receiver);
        assertThat(traversal).isNotNull();
        if (form == CallbackLoop.Form.REDUCE) {
            traversal.setResult(JSNumber.of(0));
        }
        return traversal;
    }

    @Test
    public void testArguments() {
        assertStringWithJavet(
                """
                        (() => {
                          const values = Array.from({ length: 40 }, (_, i) => i * 3), scale = { by: 2 };
                          const log = [];
                          for (let round = 0; round < 3; round++) {
                            log.push(values.map(function (v, i, a) { return this.by * v + i + a.length + arguments.length; }, scale).join());
                            log.push(values.map((...all) => all.length + ':' + all[1] + (all[2] === values)).join());
                            log.push(values.reduce((...all) => all[0] + all[1] * all[2] + all.length + (all[3] === values), 0));
                            log.push(values.reduceRight((sum, v, i, a) => sum * 0.5 + v - i + a[i], 1));
                            log.push(values.filter(function (v) { return typeof this === 'object' && v > this.by; }, scale).length);
                            log.push(values.filter(function (v) { 'use strict'; return this === undefined && v > 9; }).length);
                            log.push(values.filter(function (v) { return this === globalThis && v > 9; }).length);
                            log.push(values.map((v, i, a, missing = 5) => v + missing).join());
                            log.push(Array.from(values, function (v, i) { return v * this.by + arguments.length; }, scale).join());
                            log.push([...Map.groupBy(values, function (v, i) { return arguments.length + v % 3 + i % 2; })].join(';'));
                          }
                          return log.join('|');
                        })()""");
    }

    /** The same callback can get arrays that keep their numbers in different ways. */
    @Test
    public void testArrayKinds() {
        context.eval(
                """
                        var kinds = [Array.from({ length: 900 }, (_, i) => i), new Int32Array(900).fill(3), new Float64Array(900).fill(0.5),
                          Array.from({ length: 900 }, (_, i) => i / 2), new Uint8Array(900).fill(7)];
                        var add = (a, v) => a + v;""");
        JSValue callback = context.eval("add");
        int[] covered = new int[5];
        for (int i = 0; i < 1000; i++) {
            JSObject elements = (JSObject) context.eval("kinds[" + i % 5 + "]");
            CallbackLoop.Traversal traversal = CallbackLoop.start(context, CallbackLoop.Form.REDUCE, elements, 900,
                    false, callback, JSUndefined.INSTANCE);
            traversal.setResult(JSNumber.of(0));
            covered[i % 5] = (int) traversal.run(0);
        }
        assertThat(covered).containsOnly(900);
    }

    @Test
    public void testBodiesWithOtherVariables() {
        assertStringWithJavet("""
                (() => {
                  const input = Array(512).fill(2);
                  let sum = 0, other = 1, count = 0;
                  input.forEach(v => { sum = sum + v + other; });
                  input.forEach((v, i, a) => { sum = sum + a[i]; });
                  input.forEach(function (v) { count++; sum = sum + this.scale * v; }, {scale: 3});
                  input.forEach((v, i, a, scale = ++count) => { sum = sum + v; });
                  try { input.forEach(v => { late = v; }); } catch (e) { return [sum, count, e.name].join(); }
                  let late;
                })()
                """);
    }

    @Test
    public void testCallDepth() {
        context.getGlobalObject().set("limit", new JSNativeFunction(context, "limit", 0, (context, receiver, args) -> {
            context.setMaxCallDepth(1);
            return JSNumber.of(1);
        }));
        assertEvalString("""
                const values = Array(257).fill(1);
                Object.defineProperty(values, values.length - 1, {get: limit});
                let result = '';
                try { values.filter(v => v > 0); } catch (e) { result = e.name; }
                result
                """, "RangeError");
    }

    /** What a callback does to the array or to other variables is visible to the calls after it. */
    @Test
    public void testChangesByCallback() {
        assertStringWithJavet(
                """
                        (() => {
                          const log = [];
                          for (let round = 0; round < 3; round++) {
                            const values = Array.from({ length: 50 }, (_, i) => i), other = [1, 2, 3];
                            log.push(values.map((v, i, a) => { a[i + 1] = v + 2; return v; }).join());
                            log.push(values.map((v, i, a) => { if (i === 20) a.length = 30; return v; }).length, values.length);
                            log.push(values.map((v, i, a) => { if (i === 5) delete a[7]; return v; }).join());
                            log.push(values.map((v, i, a) => { if (i === 3) a[9] = 'x'; return v; }).join());
                            log.push(values.filter((v, i, a) => { a[i] = -1; return v > 10; }).join(), values.join());
                            log.push(other.map((v, i, a) => { a.push(v * 10); return v; }).join(), other.join());
                            let previous = 0;
                            log.push(values.map((v) => { const last = previous; previous = v; return last; }).join(), previous);
                            let count = 0;
                            log.push(values.some((v, i) => { count++; return i === 17; }), count);
                            log.push(values.every((v, i) => { count += 2; return i < 11; }), count);
                            const holder = { total: 0 };
                            values.forEach((v) => { holder.total += v; });
                            log.push(holder.total);
                            log.push([...Map.groupBy(values, (v, i) => { values[i] = 7; return v & 1; })].join(';'), values.join());
                            log.push(Array.from(values, (v, i) => { if (i < 20) values[i + 1] = i; return v; }).join());
                          }
                          return log.join('|');
                        })()""",
                """
                            (() => {
                              // The new array is not visible before the built-in returns, unless a constructor has kept it.
                              const log = [];
                              let kept;
                              class List extends Array { constructor(n) { super(n); kept = this; } }
                              const values = List.from({ length: 40 }, (_, i) => i + 1);
                              for (let round = 0; round < 3; round++) {
                                log.push(values.map((v, i) => v + (kept[i - 1] ?? 0)).join());
                                log.push(values.filter((v, i) => kept.length < 9).join());
                                log.push(List.from([5, 6, 7, 8, 9, 10, 11, 12], (v, i) => v + (kept[i - 1] ?? 0)).join());
                        log.push(List.from([5, 6, 7, 8, 9, 10, 11, 12], (v) => v + kept.length).join());
                              }
                              return log.join('|');
                            })()""");
    }

    @Test
    public void testClosuresAndReentry() {
        assertStringWithJavet("""
                (() => {
                  function make(sum) {
                    return [(v, i) => { sum = (sum + v - i) | 0; }, () => sum];
                  }
                  const [add, first] = make(12), [other, second] = make(-3);
                  const values = Array(512).fill(2), log = [];
                  Object.defineProperty(values, 300, {get() {
                    delete values[300];
                    log.push(first());
                    new Int32Array(300).fill(4).forEach(add);
                    values.forEach(other);
                    log.push(first(), second());
                    return 8;
                  }, configurable: true});
                  log.push(values.forEach(add), first(), second());
                  return log.join('|');
                })()
                """);
    }

    @Test
    public void testCoercionAndHoles() {
        assertStringWithJavet("""
                (() => {
                  const log = [];
                  const f = v => (v & 1) === 0;
                  const values = [0, {valueOf() {
                    log.push('coerce', [2,3,4].filter(f).join());
                    delete values[2];
                    values[3] = 4;
                    return 2;
                  }}, 1, 7, '6', 8];
                  const proto = Object.create(Array.prototype);
                  Object.defineProperty(proto, 2, {get() { log.push('inherited'); return 10; }});
                  Object.setPrototypeOf(values, proto);
                  const kept = values.filter(f);
                  try { [0, 1n, 2].filter(f); } catch (e) { log.push(e.name); }
                  return [kept[1] === values[1], kept.join(), ...log].join('|');
                })()
                """);
    }

    /** A callback without a plan, or with one that keeps failing, costs no element and calls nothing twice. */
    @Test
    public void testElementsWithoutPlan() {
        assertStringWithJavet(
                """
                        (() => {
                          const values = Array.from({ length: 700 }, (_, i) => i), log = [];
                          for (let round = 0; round < 3; round++) {
                            let calls = 0;
                            log.push(values.map((v) => { calls++; return [v].concat(v).length; }).length, calls);
                            log.push(values.filter((v) => { calls++; return v % 7 ? v & 1 : JSON.stringify({ v }).length > 7; }).length, calls);
                            log.push(values.reduce((sum, v) => { calls++; return sum + (v % 40 ? v : Number(new Date(v))); }, 0), calls);
                            log.push(values.map((v) => { calls++; return v % 100 ? v : `${{ toString() { return 'v' + v; } }}`; }).join().length, calls);
                            log.push(values.map(async (v) => v).length, values.map(function* (v) { yield v; }).length);
                            log.push(values.map(parseInt).length, values.map(Math.sqrt).length, values.map(String.prototype.at, 'abc').length);
                            log.push(values.map(((a, b) => a * b).bind(null, 3))[9]);
                          }
                          return log.join('|');
                        })()""");
    }

    @Test
    public void testEntries() {
        assertStringWithJavet(
                """
                        (() => {
                          const log = [];
                          for (let round = 0; round < 3; round++) {
                            for (const size of [0, 1, 2, 40, 300, 1100]) {
                              const map = new Map(Array.from({ length: size }, (_, i) => ['k' + i, i])), set = new Set(map.values());
                              let sum = 0, text = '';
                              map.forEach((v, k, m) => { sum += v + (m === map); text = k; });
                              set.forEach((v, k, s) => { sum += v * 2 + (v === k) + (s === set); });
                              map.forEach(function (v) { sum += this.by * v + arguments.length; }, { by: 3 });
                              map.forEach((...all) => { sum += all.length; });
                              log.push(sum, text, map.forEach((v) => v), set.forEach((v) => v));
                            }
                            // Entries that a callback adds are visited, too, and those that it removes are not.
                            const map = new Map(Array.from({ length: 500 }, (_, i) => [i, i])), seen = [];
                            map.forEach((v, k) => {
                              seen.push(k);
                              if (k === 100) for (let i = 101; i < 200; i++) map.delete(i);
                              if (k === 300) map.set('new', 1);
                              if (k === 400 && v === 400) map.delete(400), map.set(400, 2);
                              if (k === 450) map.set(460, 'changed');
                              if (k === 460) seen.push(v);
                            });
                            log.push(seen.join());
                            let count = 0;
                            const set = new Set([1, 2, 3]);
                            set.forEach((v) => { if (count++ < 600) { set.delete(v); set.add(v); } });
                            log.push(count, [...set].join());
                            set.forEach((v) => { if (v === 1) set.clear(), set.add(9); log.push(v); });
                            try { map.forEach((v, k) => { if (k === 350) throw new Error('at ' + k); count++; }); } catch (e) { log.push(e.message, count); }
                            map.forEach((v, k) => { if (k < 3) map.forEach((w, i) => { count += w === v ? 1 : 0; }); });
                            const other = new Map(), list = [];
                            map.forEach((v, k) => { other.set(v, k); list.push(k); });
                            log.push(count, other.size, list.length);
                          }
                          return log.join('|');
                        })()""");
        // The plan covers whole intervals, not only the entries that the Java code would leave to it.
        JSObject map = (JSObject) context.eval("new Map(Array.from({ length: 600 }, (_, i) => [i, i]))");
        JSIterator entries = JSIterator.mapEntriesIterator(context, (JSMap) map);
        CallbackLoop.Traversal traversal = CallbackLoop.startEntries(context, map, entries,
                context.eval("let sum = 0; (v, k) => { sum += v + k; }"), JSUndefined.INSTANCE);
        for (int count : new int[]{256, 256, 88, 0}) {
            assertThat(traversal.step(0, CallbackLoop.Traversal.MAX_STEPS)).isEqualTo(count);
        }
        assertThat(entries.peek(1).count()).isZero();
        assertThat(context.eval("sum")).isEqualTo(JSNumber.of(600 * 599));
        assertThat(context.getVirtualMachine().valueStack.getStackTop()).isZero();
    }

    @Test
    public void testErrors() {
        assertStringWithJavet(
                """
                        (() => {
                          const values = Array.from({ length: 90 }, (_, i) => i), log = [];
                          for (let round = 0; round < 3; round++) {
                            for (const stop of [0, 1, 40, 89]) {
                              const seen = [];
                              for (const run of [
                                (f) => values.map(f), (f) => values.filter(f), (f) => values.forEach(f), (f) => values.some(f),
                                (f) => values.reduce((a, v) => f(v)), (f) => Array.from(values, f), (f) => Map.groupBy(values, f),
                                (f) => new Float64Array(values).map(f), (f) => new Int8Array(values).filter(f)]) {
                                let last = -1;
                                try {
                                  run((v) => { last = v; if (v === stop) throw new RangeError('at ' + v); return 0; });
                                  seen.push('none');
                                } catch (e) { seen.push(e.name + e.message + last); }
                              }
                              log.push(seen.join());
                            }
                            try { values.map((v) => v < 60 ? v : missing); } catch (e) { log.push(e.message); }
                            try { values.reduce((sum, v) => v < 60 ? sum + v : null.x, 0); } catch (e) { log.push(e.name); }
                            try { values.concat([1n]).reduce((sum, v) => sum + v, 0); } catch (e) { log.push(e.message); }
                          }
                          return log.join('|');
                        })()""");
    }

    @Test
    public void testExposedSpeciesResult() {
        assertStringWithJavet("""
                (() => {
                  const log = [], source = [2, 4, 6, 8].concat(Array(256).fill(0)), target = [];
                  source.constructor = {[Symbol.species]: function(n) { log.push(n); return target; }};
                  const proto = Object.create(Array.prototype);
                  Object.defineProperty(proto, 0, {set(v) { log.push('setter'); }});
                  Object.setPrototypeOf(target, proto);
                  Object.defineProperty(source, 1, {get() {
                    log.push(target.length, target[0]);
                    target.push(9, 10);
                    return 4;
                  }});
                  Object.defineProperty(source, 2, {get() {
                    log.push(target.length, target[1]);
                    Object.defineProperty(target, 2, {value: 7, configurable: false});
                    return 6;
                  }});
                  try { source.filter(v => v > 0); } catch (e) { log.push(e.name); }
                  return [target.join(), ...log].join('|');
                })()
                """, """
                (() => {
                  const log = [], source = [1, 2, 3].concat(Array(256).fill(2));
                  source.constructor = {[Symbol.species]: function() {
                    return new Proxy([], {defineProperty(t,k,d) {
                      log.push(k, d.value);
                      return Reflect.defineProperty(t,k,d);
                    }});
                  }};
                  source.filter(v => v !== 2);
                  return log.join();
                })()
                """);
    }

    @Test
    public void testFallbackAfterNumericInputs() {
        assertStringWithJavet("""
                (() => {
                  const f = v => (v & 1) === 0;
                  const start = 256, values = Array(start + 4).fill(1);
                  let calls = 0;
                  const object = {valueOf() {
                    calls++;
                    delete values[start + 1];
                    values[start + 2] = 4;
                    const inner = Array(start + 1).fill(2);
                    return inner.filter(f).length * 2;
                  }};
                  values[start] = object;
                  values[start + 1] = 2;
                  values[start + 3] = '6';
                  const kept = values.filter(f);
                  values[start] = 1n;
                  let error;
                  try { values.filter(f); } catch (e) { error = e.name; }
                  return [calls, kept[0] === object, kept.length, kept[1], kept[2], error].join('|');
                })()
                """);
    }

    @Test
    public void testFilterResultStorage() {
        assertStringWithJavet("""
                (() => {
                  const obj = {};
                  const values = [0, -0, NaN, 3, 4, 5, 6, 7, obj, undefined, null, 'end'].concat(Array(256).fill(999));
                  const kept = values.filter(v => v !== 999);
                  const d = Object.getOwnPropertyDescriptor(kept, 8);
                  return [kept.length, Object.is(kept[1], -0), Number.isNaN(kept[2]), d.value === obj,
                          d.writable, d.enumerable, d.configurable, 9 in kept, kept[10] === null, kept[11]].join();
                })()
                """);
    }

    @Test
    public void testForms() {
        assertStringWithJavet(
                """
                        (() => {
                          const show = (v) => Object.is(v, -0) ? '-0' : typeof v === 'object' ? JSON.stringify(v) : typeof v + String(v);
                          const log = [];
                          for (const length of [0, 1, 2, 3, 31, 32, 33, 257, 1023, 1024, 1025, 2500]) {
                            const integers = Array.from({ length }, (_, i) => (i * 7919) % 1000 - 300);
                            const lists = [integers, integers.map((v) => v / 8), integers.map((v) => 'k' + v), integers.map((v) => ({ v })),
                              integers.map((v, i) => i % 5 ? v : [null, undefined, true, '7', -0][(i / 5) % 5])];
                            const holes = integers.slice();
                            for (let i = 3; i < length; i += 50) delete holes[i];
                            lists.push(holes);
                            for (const list of lists) {
                              const results = [
                                list.map((v) => v), list.map((v, i) => i), list.map((v, i) => ({ v, i })).slice(-2), list.map((v) => [v]).slice(-2),
                                list.map((v) => typeof v), list.map((v) => v + 1), list.map((v) => v === list[2]),
                                list.filter((v) => v), list.filter((v, i) => i % 3 === 0), list.filter((v) => v > 100), list.filter((v) => typeof v === 'number'),
                                [list.reduce((a, v) => a + v, 0)], [list.reduce((a, v, i) => a + i, 0)], [list.reduceRight((a, v) => a + v, '')],
                                [list.reduce((a, v) => v > a ? v : a, -Infinity)], [list.reduce((a, v) => a - v, 0.5)],
                                [list.some((v) => v === 250), list.every((v) => v !== 250), list.find((v) => v > 600), list.findIndex((v) => v > 600),
                                 list.findLast((v) => v < -200), list.findLastIndex((v) => v < -200), list.some((v) => v === undefined)],
                                [...Map.groupBy(list, (v, i) => i & 3).values()].flat(), Array.from(list, (v, i) => v === undefined ? i : v)];
                              let sum = 0, text = '';
                              list.forEach((v, i) => { sum += i; text = v; });
                              results.push([sum, text]);
                              let hash = 0;
                              for (const result of results) {
                                const shown = result.length + result.map(show).join();
                                for (let i = 0; i < shown.length; i++) hash = (hash * 31 + shown.charCodeAt(i)) | 0;
                                log.push(result.length);
                              }
                              log.push(hash);
                            }
                          }
                          return log.join();
                        })()""",
                """
                        (() => {
                          const log = [];
                          for (const Type of [Int8Array, Uint8Array, Uint8ClampedArray, Int16Array, Uint16Array, Int32Array, Uint32Array,
                            Float32Array, Float64Array]) {
                            for (const length of [0, 2, 40, 1500]) {
                              const list = Type.from({ length }, (_, i) => i * 37.5 - 90);
                              let sum = 0;
                              list.forEach((v, i) => { sum += v * i; });
                              log.push(sum, list.map((v) => v * 1.5 - 7).reduce((a, v) => a + v, 0), list.map((v) => v === 7 ? '9' : { valueOf: () => v }).at(-1),
                                list.filter((v) => v > 50).join().length, list.filter((v, i) => i & 1).constructor === Type, list.map((v) => NaN).at(0),
                                list.reduceRight((a, v, i) => a + v - i, 0), list.find((v) => v > 90), list.findLastIndex((v) => v < 80),
                                list.some((v) => v === 1), list.every((v) => v >= -128));
                            }
                          }
                          const big = BigInt64Array.from({ length: 40 }, (_, i) => BigInt(i));
                          log.push(big.map((v) => v * 2n).join(), big.filter((v) => v & 1n).join(), big.reduce((a, v) => a + v, 0n));
                          try { big.map((v) => 1); } catch (e) { log.push(e.name); }
                          return log.join();
                        })()""");
    }

    @Test
    public void testGetterAndCoercionFallback() {
        assertStringWithJavet("""
                (() => {
                  let sum = 0;
                  const values = Array(512).fill(1), log = [];
                  const add = v => { sum = (sum + v) | 0; };
                  const proto = Object.create(Array.prototype);
                  Object.defineProperty(proto, 302, {get() { log.push('inherited', sum); return 5; }});
                  Object.setPrototypeOf(values, proto);
                  Object.defineProperty(values, 300, {get() {
                    log.push(sum);
                    sum = {valueOf() { log.push('coerce'); return 7; }};
                    delete values[301];
                    delete values[302];
                    values.push(80);
                    return 2;
                  }});
                  values[303] = {valueOf() { log.push(sum); sum = 99; return 3; }};
                  values[304] = '4';
                  values[306] = 1n;
                  try { values.forEach(add); } catch (e) { log.push(e.name, sum); }
                  return log.join('|');
                })()
                """);
    }

    @Test
    public void testGetterThatChangesCallback() {
        JSBytecodeFunction predicate = (JSBytecodeFunction) context.eval("v => v > 0");
        context.getGlobalObject().set("predicate", predicate);
        context.getGlobalObject().set("change",
                new JSNativeFunction(context, "change", 0, (context, receiver, args) -> {
                    predicate.setClassConstructor(true);
                    return JSNumber.of(2);
                }));
        assertEvalString("""
                const values = Array(257).fill(1);
                Object.defineProperty(values, values.length - 1, {get: change});
                let result = '';
                try { values.filter(predicate); } catch (e) { result = e.name; }
                result
                """, "TypeError");
    }

    @Test
    public void testGetterThatChangesCallbackWithCapture() {
        JSBytecodeFunction callback = (JSBytecodeFunction) context
                .eval("(() => { let s = 0; return v => { s = s + v; }; })()");
        context.getGlobalObject().set("add", callback);
        context.getGlobalObject().set("change",
                new JSNativeFunction(context, "change", 0, (context, receiver, args) -> {
                    callback.setClassConstructor(true);
                    return JSNumber.of(2);
                }));
        assertEvalString("""
                const values = Array(512).fill(1);
                Object.defineProperty(values, 300, {get: change});
                let result = '';
                try { values.forEach(add); } catch (e) { result = e.name; }
                result
                """, "TypeError");
        assertThat(callback.getVarRefs()[0].get()).isEqualTo(JSNumber.of(300));
    }

    /** An element that a plan does not cover costs one ordinary call, wherever it is. */
    @Test
    public void testHoles() {
        context.eval("""
                var hole = Array.from({ length: 1000 }, (_, i) => i);
                delete hole[3];
                var word = hole.slice();
                word[3] = 'x';""");
        for (String source : new String[]{"hole", "word"}) {
            CallbackLoop.Traversal traversal = start(CallbackLoop.Form.VISIT, source, "v => v * 2",
                    JSUndefined.INSTANCE);
            assertThat(traversal.run(0)).as(source).isEqualTo(3);
            assertThat(traversal.run(3)).as(source).isEqualTo(3);
            assertThat(traversal.run(4)).as(source).isEqualTo(1000);
        }
        // A plan that never gets far is not worth another attempt after each element.
        CallbackLoop.Traversal traversal = start(CallbackLoop.Form.VISIT,
                "Array.from({ length: 1000 }, (_, i) => i % 3 ? i : 'x')", "v => v * 2", JSUndefined.INSTANCE);
        int attempts = 0;
        for (int i = 0; i < 1000; i++) {
            attempts += traversal.isReady() ? 1 : 0;
            i = (int) traversal.run(i);
        }
        assertThat(attempts).isBetween(2, 40);
    }

    @Test
    public void testInterrupts() {
        context.eval("var values = Array.from({ length: 5000 }, (_, i) => i), sum = 0;");
        String script = "for (;;) values.forEach((v) => { sum = (sum + v) | 0; });";
        VirtualMachine virtualMachine = context.getVirtualMachine();
        virtualMachine.setExecutionDeadline(System.currentTimeMillis() + 50);
        try {
            assertThatThrownBy(() -> context.eval(script)).isInstanceOf(JSTerminationException.class);
        } finally {
            virtualMachine.setExecutionDeadline(0);
        }
        // The counter pays for each element, so a plan cannot run past the next poll.
        context.eval("var total = 0;");
        CallbackLoop.Traversal traversal = start(CallbackLoop.Form.VISIT, "values", "v => { total = total + v; }",
                JSUndefined.INSTANCE);
        int before = virtualMachine.interruptCounter = 20_000;
        assertThat(traversal.run(0)).isEqualTo(1024);
        assertThat(before - virtualMachine.interruptCounter).isBetween(1024, 1024 * 8);
    }

    /** A traversal begins, continues and ends with each number of elements that a plan handles at a time. */
    @Test
    public void testIntervals() {
        CallbackLoop.Traversal traversal = start(CallbackLoop.Form.COLLECT, "Array.from({ length: 2500 }, (_, i) => i)",
                "v => v + 1", JSUndefined.INSTANCE);
        long index = 0;
        for (int count : new int[]{1024, 1024, 452}) {
            assertThat(traversal.isReady()).isTrue();
            long next = traversal.run(index);
            assertThat(next - index).isEqualTo(count);
            assertThat(traversal.getCount()).isEqualTo(count);
            assertThat(traversal.getResults().getDenseNumber(count - 1)).isEqualTo(next);
            index = next;
        }
        assertThat(traversal.run(index)).isEqualTo(2500);
        traversal = start(CallbackLoop.Form.VISIT, "Array.from({ length: 90 }, (_, i) => i === 70 ? {} : i)",
                "v => v * 2", JSUndefined.INSTANCE);
        assertThat(traversal.run(0, 10)).isEqualTo(10);
        assertThat(traversal.run(10, 20)).isEqualTo(30);
        assertThat(traversal.run(30)).isEqualTo(70);
        // The Java code handles the element at which the plan has stopped. The plan continues with the next one.
        assertThat(traversal.run(70)).isEqualTo(70);
        assertThat(traversal.run(71)).isEqualTo(90);
    }

    /** What an iterator gives need not be the elements of its array, nor begin with the first one. */
    @Test
    public void testIterators() {
        assertStringWithJavet(
                """
                        (() => {
                          const log = [], values = Array.from({ length: 700 }, (_, i) => i * 10), same = (v) => v, third = (v) => v % 3;
                          for (let round = 0; round < 3; round++) {
                            log.push(Array.from(values.keys(), same).slice(0, 4).join(), Array.from(values.keys(), same).length);
                            let iterator = values.values();
                            iterator.next();
                            iterator.next();
                            log.push(Array.from(iterator, (v, i) => v + i).slice(0, 4).join(), Array.from(iterator, same).length);
                            iterator = values.values();
                            log.push(Array.from(iterator, (v, i) => { if (i === 400) iterator.next(); return v; }).slice(399, 403).join());
                            iterator = values.values();
                            iterator.next();
                            log.push([...Map.groupBy(iterator, third).keys()].join(), [...Map.groupBy(values.keys(), third).values()][1].slice(0, 5).join());
                            log.push(Array.from(values.entries(), ([i, v]) => v + i).slice(-3).join());
                            log.push(Array.from(new Set(values), (v, i) => v - i).slice(-3).join(), Array.from(new Map([[1, 2], [3, 4]]), ([k, v]) => k * v).join());
                            log.push(Array.from('a\\u{1F600}b', (v, i) => v.length + i).join(), Array.from(new Uint8Array([5, 6, 7]), (v, i) => v * i).join());
                            log.push(Array.from(new Uint8Array([5, 6, 7]).keys(), same).join(), Array.from([, 1, , 2], (v) => typeof v).join());
                            log.push(Array.from({ length: 3 }, (v, i) => i).join(), Array.from((function* () { yield 4; yield 5; })(), (v, i) => v * i).join());
                            // A callback changes elements before and after the iterator has got to them.
                            for (const change of [(v, i) => { if (i + 1 < list.length) list[i + 1] = i * 2; return v % 3; },
                              (v, i) => { list[i] = -1; return v % 3; }, (v, i) => { if (i < 300) list.push(i); return v % 3; },
                              (v, i) => { if (i === 500) list.length = 550; return v % 3; }]) {
                              var list = Array.from({ length: 600 }, (_, i) => i % 97);
                              const groups = Map.groupBy(list, change);
                              log.push([...groups.keys()].join(), [...groups.values()].map((group) => group.length + ':' + group.slice(0, 9)).join());
                              list = Array.from({ length: 600 }, (_, i) => i % 97);
                              log.push(Array.from(list, change).slice(-20).join(''));
                            }
                          }
                          return log.join('|');
                        })()""");
    }

    @Test
    public void testMapAfterNumericInputs() {
        assertStringWithJavet("""
                (() => {
                  const n = 257, source = Array(n + 7).fill(2), log = [];
                  const scale = v => v * 2;
                  for (let i = 0; i < 256; i++) source.map(scale);
                  source[n] = -0;
                  source[n + 1] = NaN;
                  source[n + 2] = {valueOf() {
                    delete source[n + 3];
                    source[n + 4] = '7';
                    log.push(Array(n + 1).fill(3).map(scale)[n]);
                    return 4;
                  }};
                  const proto = Object.create(Array.prototype);
                  Object.defineProperty(proto, n + 5, {get() { log.push('get'); return 5; }});
                  Object.setPrototypeOf(source, proto);
                  delete source[n + 5];
                  const result = source.map(scale);
                  const d = Object.getOwnPropertyDescriptor(result, n + 5);
                  log.push(result.length, Object.is(result[n], -0), Number.isNaN(result[n + 1]),
                           result[n + 2], n + 3 in result, result[n + 4], d.value,
                           d.writable, d.enumerable, d.configurable);
                  source[n + 6] = 1n;
                  try { source.map(scale); } catch (e) { log.push(e.name); }
                  return log.join();
                })()
                """);
    }

    @Test
    public void testMapCallbackArguments() {
        assertStringWithJavet("""
                (() => {
                  const n = 257, source = Array(n + 1).fill(3);
                  const scale = (v, i) => v * 2 + i, match = (v, i) => v === i + 6;
                  let numbers, flags;
                  for (let i = 0; i <= 256; i++) {
                    numbers = source.map(scale);
                    flags = numbers.map(match);
                  }
                  const reads = source.map(function (v, i, a) {
                    return this.bias + a[i] + arguments.length;
                  }, {bias: 7});
                  return [numbers[n], flags[n], typeof flags[n], reads[n]].join();
                })()
                """);
    }

    @Test
    public void testMapSpeciesResultChangesDuringTraversal() {
        assertStringWithJavet("""
                (() => {
                  const n = 258, log = [];
                  const scale = v => v * 2, inputs = Array(n).fill(2);
                  for (let i = 0; i < 256; i++) inputs.map(scale);
                  for (const change of [Object.preventExtensions, Object.freeze,
                       a => Object.defineProperty(a, n, {value: 9, configurable: false}),
                       a => { a.length = 1; }]) {
                    const target = Array(n + 2), source = Array(n + 2).fill(2);
                    const proto = Object.create(Array.prototype);
                    Object.defineProperty(proto, n - 1, {set(v) { log.push('setter', v); }});
                    Object.setPrototypeOf(target, proto);
                    source.constructor = {[Symbol.species]: function() { return target; }};
                    Object.defineProperty(source, n, {get() {
                      log.push(target[n - 1], n in target);
                      change(target);
                      return 3;
                    }});
                    try { source.map(scale); } catch (e) { log.push(e.name); }
                    log.push(target.length, target[n], target[n + 1]);
                  }
                  return log.join();
                })()
                """);
    }

    @Test
    public void testNativeCallback() {
        context.getGlobalObject().set("missing",
                new JSNativeFunction(context, "missing", 0, (context, receiver, args) -> null));
        assertEvalString("const result = [1,,3].map(missing); Object.keys(result).join()", "0,2");
    }

    @Test
    public void testNumericBoundaries() {
        assertStringWithJavet("""
                (() => {
                  const input = new Float64Array(512), log = [];
                  for (const value of [2 ** 31, 2 ** 32 + 3.75, -2147483649, NaN, Infinity, -Infinity, -0]) {
                    let sum = 1;
                    input[511] = value;
                    input.forEach(v => { sum = (sum + v) | 0; });
                    log.push(sum);
                  }
                  return log.join();
                })()
                """);
    }

    @Test
    public void testNumericPredicates() {
        assertStringWithJavet(
                """
                        (() => {
                          const input = Array(256).fill(0).concat([-0, 0, 1, 2, -3, 5.5, NaN, Infinity, -Infinity, 4294967297]);
                          const predicates = [
                            v => v, v => v !== v, v => (v & 3) === 1,
                            (v, i) => v * 1.5 - i >= 0, (v, i) => (v ^ i) < (v >> 1),
                            (v, i) => i <= v + i, (v, i) => i > v, (_, i) => i & 1
                          ];
                          return predicates.map(f => input.filter(f).map(v => Object.is(v, -0) ? '-0' : String(v)).join()).join('|');
                        })()
                        """);
    }

    @Test
    public void testOperandOrder() {
        assertStringWithJavet("""
                function run(values) {
                  let a = 1.5, b = 1.5, c = 7, d = 0;
                  values.forEach(v => { a = a - v; });
                  values.forEach(v => { b = v - b; });
                  values.forEach(v => { c = (c * v) | 0; });
                  values.forEach((v, i) => { d = d ^ i; });
                  return [a, b, c, d].join();
                }
                run(Array(256).fill(1).concat([3, -1.5, 0.125, 2147483648, 17]))
                """);
    }

    /** Numbers that turn out not to be integers cost a few attempts, and then the code does without integers. */
    @Test
    public void testOtherNumbersThanExpected() {
        // The code looks at every hundredth of the 800 elements.
        context.eval("var values = Array.from({ length: 800 }, (_, i) => i % 100 ? i + 0.5 : i);");
        JSValue callback = context.eval("(a, v) => a + v");
        JSObject values = (JSObject) context.eval("values");
        long first = -1;
        long last = -1;
        for (int i = 0; i < 400; i++) {
            CallbackLoop.Traversal traversal = CallbackLoop.start(context, CallbackLoop.Form.REDUCE, values, 800, false,
                    callback, JSUndefined.INSTANCE);
            traversal.setResult(JSNumber.of(0));
            last = traversal.run(0);
            first = first < 0 ? last : first;
        }
        assertThat(first).isEqualTo(1);
        assertThat(last).isEqualTo(800);
    }

    /** The plans have to cover these bodies completely, not only give the right results by way of the Java code. */
    @Test
    public void testPlans() {
        context.eval(
                """
                        var numbers = Array.from({ length: 1000 }, (_, i) => i), halves = numbers.map((v) => v / 2);
                        var words = numbers.map((v) => 'w' + v), objects = numbers.map((v) => ({ v, w: 'w' + v }));
                        var bytes = new Uint8Array(1000), doubles = new Float64Array(1000), limit = 5, seen = 0, list = numbers.slice();
                        function twice(v) { return v * 2; }""");
        for (String source : new String[]{"numbers", "halves", "words", "objects", "bytes", "doubles"}) {
            for (String callback : new String[]{"v => v", "(v, i) => i * 2", "v => ({ v })", "v => [v, 1]",
                    "v => typeof v", "v => v === limit", "(v, i, a) => a[i] === v",
                    "function (v) { return arguments.length; }", "(...all) => all.length", "v => `${v}!`",
                    "(v, i) => i % 2 ? v : 0", "v => v ? 1 : 2", "(v, i) => { seen = i; return v; }",
                    "(v, i) => { list[i] = i; return v; }", "(v, i) => twice(i)"}) {
                if (source.equals("objects") && callback.contains("${v}")) {
                    continue;
                }
                for (CallbackLoop.Form form : new CallbackLoop.Form[]{CallbackLoop.Form.VISIT,
                        CallbackLoop.Form.COLLECT, CallbackLoop.Form.SELECT}) {
                    assertThat(cover(form, source, "(" + callback + ")")).as(form + " " + source + " " + callback)
                            .isEqualTo(1000);
                }
            }
        }
        for (String callback : new String[]{"(a, v) => a + v", "(a, v) => a > v ? a : v", "(a, v, i) => a + i",
                "(a, v) => (a * 31 + v) | 0", "(a, v) => Math.abs(a - v)"}) {
            for (String source : new String[]{"numbers", "halves", "bytes", "doubles"}) {
                assertThat(cover(CallbackLoop.Form.REDUCE, source, callback)).as(source + " " + callback)
                        .isEqualTo(1000);
            }
        }
        assertThat(cover(CallbackLoop.Form.FIND, "numbers", "v => v === 777")).isEqualTo(777);
        assertThat(cover(CallbackLoop.Form.FIND_FAILURE, "objects", "o => o.v < 777")).isEqualTo(777);
        // An ordinary call shows the cache of the assignment where the objects have the property.
        CallbackLoop.Traversal traversal = start(CallbackLoop.Form.VISIT, "objects",
                "var increment = o => { o.v = o.v + 1; }; increment(objects[0]); increment", JSUndefined.INSTANCE);
        assertThat(traversal.run(0)).isEqualTo(1000);
    }

    /** Without generated code, the steps of the plans run. */
    @Test
    public void testPlansWithoutGeneratedCode() {
        disableGeneratedCode();
        assertStringWithJavet(
                """
                        (() => {
                          const values = Array.from({ length: 3000 }, (_, i) => i), log = [];
                          for (let round = 0; round < 20; round++) {
                            let sum = 0;
                            values.forEach((v, i) => { sum += v * i; });
                            log.push(sum, values.map((v) => v * 2).at(-1), values.filter((v) => v % 3 === 0).length);
                            log.push(values.reduce((a, v) => a + v, 0.5), values.find((v) => v > 2900), Map.groupBy(values, (v) => v & 7).get(3).length);
                            log.push(Array.from(values, (v, i) => 'v' + i).at(-1));
                          }
                          return log.join();
                        })()""");
    }

    @Test
    public void testReentry() {
        assertStringWithJavet(
                """
                        (() => {
                          const values = Array.from({ length: 60 }, (_, i) => i), log = [];
                          const add = (a, v) => a + v;
                          for (let round = 0; round < 3; round++) {
                            log.push(values.map((v) => values.reduce(add, v)).reduce(add, 0));
                            const nested = (depth) => (v) => depth === 0 ? v : values.slice(0, 5).map(nested(depth - 1)).reduce(add, v);
                            log.push(values.map(nested(2)).reduce(add, 0));
                            const source = values.slice();
                            Object.defineProperty(source, 30, { get() { return source.slice(0, 20).reduce(add, 0); } });
                            log.push(source.reduce(add, 0), source.map((v) => v + 1)[30]);
                          }
                          return log.join();
                        })()""");
    }

    @Test
    public void testRepeatedTraversalsObserveEarlyChanges() {
        assertStringWithJavet("""
                (() => {
                  const input = Array(512).fill(1), log = [];
                  const test = (v, i) => v > i;
                  input.filter(test);
                  input[0] = {valueOf() {
                    delete input[1];
                    input[2] = 5;
                    log.push(input.slice(2).filter(test).length);
                    return 2;
                  }};
                  const selected = input.filter(test);
                  const groups = Map.groupBy([1, 0, '5', 2], test);
                  return [selected[0] === input[0], selected.length, selected[1],
                          groups.get(true), groups.get(false), ...log].join('|');
                })()
                """, """
                (() => {
                  function make(sum) {
                    return [(v, i) => { sum = sum + v - i; }, () => sum];
                  }
                  const [add, first] = make(0), [other, second] = make(10);
                  const input = Array(512).fill(1);
                  input.forEach(add);
                  const log = [];
                  Object.defineProperty(input, 1, {get() {
                    log.push(second());
                    new Uint8Array([5, 6]).forEach(other);
                    delete input[2];
                    return 3;
                  }});
                  input.forEach(other);
                  return [first(), second(), ...log].join('|');
                })()
                """, """
                (() => {
                  const subtract = (a, v) => a - v;
                  const input = Array(512).fill(1), log = [input.reduce(subtract, 1000)];
                  input[510] = {valueOf() {
                    delete input[509];
                    log.push(new Uint8Array([2, 3]).reduceRight(subtract, 7));
                    return 4;
                  }};
                  log.push(input.reduceRight(subtract));
                  input[0] = 1n;
                  try { input.reduce(subtract, 0); } catch (e) { log.push(e.name); }
                  return log.join('|');
                })()
                """);
    }

    /** Values go into an array together only if that is what defining each of them would do. */
    @Test
    public void testResultsInArrays() {
        JSArray source = JSArray.createBuffer(context, 5, true);
        assertThat(source.getDenseNumber(4)).isZero();
        JSArray words = (JSArray) context.eval("['a', 'b', 'c']");
        for (String[] test : new String[][]{{"[]", "true", "0,0,0,a,b"}, {"[7]", "true", "0,0,0,a,b"},
                {"[7, 8, 9, 10, 11, 12]", "true", "0,0,0,a,b,12"}, {"['x']", "true", "0,0,0,a,b"},
                {"new Array(4)", "true", "0,0,0,a,b"}, {"new Array(20000)", "true", "0,0,0,a,b"},
                {"Object.freeze([7])", "false", "7"}, {"Object.preventExtensions([])", "false", ""},
                {"Object.assign([7], { p: 1 })", "false", "7"},
                {"Object.defineProperty([7], 0, { get() { return 5; } })", "false", "5"},
                {"Object.defineProperty([7], 'length', { writable: false })", "false", "7"}}) {
            JSArray target = (JSArray) context.eval(test[0]);
            boolean defined = target.defineDenseElements(0, source, 3) && target.defineDenseElements(3, words, 2);
            assertThat(defined).as(test[0]).isEqualTo(Boolean.parseBoolean(test[1]));
            context.getGlobalObject().set("target", target);
            assertThat(context.eval("target.slice(0, 9).join().replace(/,+$/, '')").toString()).as(test[0])
                    .isEqualTo(test[2]);
        }
        JSArray target = (JSArray) context.eval("[1, 2]");
        assertThat(target.defineDenseElements(3, source, 1)).as("a gap").isFalse();
        assertThat(target.defineDenseElements(2, source, 5)).isTrue();
        assertThat(target.getLength()).isEqualTo(7);
    }

    @Test
    public void testSpeciesResultChangesDuringTraversal() {
        assertStringWithJavet("""
                (() => {
                  const log = [];
                  for (const change of [Object.preventExtensions, Object.freeze,
                       a => Object.defineProperty(a, 'length', {writable: false})]) {
                    const target = [], source = Array(257).fill(2);
                    source.constructor = {[Symbol.species]: function() { return target; }};
                    Object.defineProperty(source, source.length - 1, {get() { change(target); return 2; }});
                    try { source.filter(v => v > 0); } catch (e) { log.push(e.name, target.length, target[0]); }
                  }
                  return log.join();
                })()
                """);
    }

    /** A sum of integers is exact beyond 32 bits, and continues with other numbers. */
    @Test
    public void testSums() {
        assertStringWithJavet(
                """
                        (() => {
                          const log = [], add = (a, v) => a + v, count = (n, v) => v > 0 ? n + 1 : n;
                          const show = (v) => Object.is(v, -0) ? '-0' : String(v);
                          for (const last of [1, -1, 0.5, -0, 2 ** 31, -(2 ** 31), 2 ** 40, NaN, Infinity, '7', undefined, null]) {
                            for (const fill of [0, -0, 3, 2 ** 31 - 1, -(2 ** 31), 2 ** 32]) {
                              const values = new Array(300).fill(fill);
                              values[250] = last;
                              for (const start of [0, -0, 2 ** 30, 2 ** 31 - 5, -(2 ** 31), 2 ** 51, 2 ** 53 - 1000, 2 ** 53, 1e300, 0.25]) {
                                log.push(show(values.reduce(add, start)), show(values.reduceRight(add, start)), show(values.reduce((a, v) => a - v, start)),
                                  show(values.reduce(count, start)), show(values.reduce((a, v) => v - a, start)));
                              }
                              log.push(show(values.reduce(add)), show(new Float64Array(values).reduce(add)), show(values.reduce((a, v) => v, 5)));
                            }
                          }
                          return log.join();
                        })()""");
    }

    @Test
    public void testUnusualReceivers() {
        assertStringWithJavet(
                """
                        (() => {
                          const log = [], double = (v) => v * 2;
                          for (let round = 0; round < 3; round++) {
                            const arrayLike = { length: 5, 0: 1, 2: 3, 4: 5 };
                            log.push(Array.prototype.map.call(arrayLike, double).join(), Array.prototype.map.call('12345', double).join());
                            log.push(Array.prototype.reduce.call(new Set([1]), (a, v) => a + v, 9), Array.prototype.filter.call(arrayLike, double).join());
                            const frozen = Object.freeze([1, 2, 3, 4]);
                            log.push(frozen.map(double).join(), frozen.filter(double).join(), Object.isFrozen(frozen.map(double)));
                            const proxy = new Proxy([1, 2, 3, 4], { get(t, k, r) { log.push(String(k)); return Reflect.get(t, k, r); } });
                            log.push(proxy.map(double).join(), Array.from(proxy, double).join());
                            const accessor = [1, 2, 3, 4];
                            Object.defineProperty(accessor, 2, { get() { return 10; }, enumerable: true });
                            log.push(accessor.map(double).join(), accessor.reduce((a, v) => a + v));
                            const inherited = [1, , 3, , 5];
                            Object.setPrototypeOf(inherited, Object.create(Array.prototype, { 1: { value: 20 } }));
                            log.push(inherited.map(double).join(), inherited.filter(() => true).join(), 3 in inherited.map(double));
                            log.push([].reduce((a, v) => a + v, 'empty'), [7].reduce((a, v) => a + v), [, 7, , 8].reduce((a, v) => a + v));
                            try { [, , ,].reduce((a, v) => a); } catch (e) { log.push(e.name); }
                          }
                          return log.join('|');
                        })()""");
    }
}
