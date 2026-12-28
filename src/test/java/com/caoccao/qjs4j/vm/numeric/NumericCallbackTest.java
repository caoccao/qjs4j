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

package com.caoccao.qjs4j.vm.numeric;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.function.FunctionTemplate;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class NumericCallbackTest extends BaseJavetTest {
    @Test
    public void testActivationGuards() {
        JSValue named = context.eval("(function keep(v) { return v > 0; })");
        assertThat(NumericCallback.prepare(context, named, JSUndefined.INSTANCE)).isNull();
        try (JSContext foreign = context.getRuntime().createContext()) {
            assertThat(NumericCallback.prepare(context, foreign.eval("v => v + 1"), JSUndefined.INSTANCE)).isNull();
        }
        try (JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setMaxOperandStackSize(3));
                JSContext limited = runtime.createContext()) {
            JSValue callback = limited.eval("v => v + (v + (v + v))");
            NumericCallback numeric = NumericCallback.prepare(limited, callback, JSUndefined.INSTANCE);
            assertThat(numeric).isNotNull();
            assertThat(numeric.tryCall(JSNumber.of(1), 0)).isNull();
        }
        assertStringWithJavet("""
                (() => {
                  const a = [1, 2, 3], log = [];
                  function f(v) { return this.min <= v && arguments[2] === a; }
                  const proxy = new Proxy(f, {apply(fn, self, args) {
                    log.push(args[1]);
                    return Reflect.apply(fn, self, args);
                  }});
                  const limit = 2;
                  return [a.filter(proxy, {min: 2}), log, a.filter(v => v < limit),
                          a.filter((v, i, src) => src[i] === i + 1), a.filter((v, i, src, n = 2) => v > n)].join('|');
                })()
                """);
    }

    @Test
    public void testCallbackRecheckedAfterGetter() {
        JSBytecodeFunction predicate = (JSBytecodeFunction) context.eval("v => v > 0");
        context.getGlobalObject().set("predicate", predicate);
        context.getGlobalObject().set("change",
                new JSNativeFunction(context, "change", 0, (context, receiver, args) -> {
                    predicate.setClassConstructor(true);
                    return JSNumber.of(2);
                }));
        assertEvalString("""
                const values = Array(%d + 1).fill(1);
                Object.defineProperty(values, values.length - 1, {get: change});
                let result = '';
                try { values.filter(predicate); } catch (e) { result = e.name; }
                result
                """.formatted(NumericCallback.WARMUP_COUNT), "TypeError");
    }

    @Test
    public void testCallbackWarmupBelongsToTemplate() {
        JSFunction factory = (JSFunction) context.eval("() => (v, i) => v > i");
        JSValue first = factory.call(context, JSUndefined.INSTANCE);
        JSValue second = factory.call(context, JSUndefined.INSTANCE);
        context.getGlobalObject().set("predicate", first);
        assertThat(NumericCallback.warmupCount(first)).isEqualTo(NumericCallback.WARMUP_COUNT);
        assertEvalNumber("""
                (() => {
                  const input = Array(512);
                  input[511] = 900;
                  const count = input.filter(predicate).length;
                  Object.defineProperty(input, 1, {get() { throw 42; }});
                  try { input.filter(predicate); } catch (e) { return count + e; }
                })()
                """, 43);
        assertThat(NumericCallback.warmupCount(second)).isEqualTo(NumericCallback.WARMUP_COUNT);
        assertEvalNumber("Array(512).fill(400).filter(predicate).length", 400);
        assertThat(NumericCallback.warmupCount(second)).isZero();
        assertThat(NumericCallback.warmupCount(context.eval("(v, i) => v > i")))
                .isEqualTo(NumericCallback.WARMUP_COUNT);
    }

    @Test
    public void testCallDepth() {
        context.getGlobalObject().set("limit", new JSNativeFunction(context, "limit", 0, (context, receiver, args) -> {
            context.setMaxCallDepth(1);
            return JSNumber.of(1);
        }));
        assertEvalString("""
                const values = Array(%d + 1).fill(1);
                Object.defineProperty(values, values.length - 1, {get: limit});
                let result = '';
                try { values.filter(v => v > 0); } catch (e) { result = e.name; }
                result
                """.formatted(NumericCallback.WARMUP_COUNT), "RangeError");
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

    @Test
    public void testComparatorRequiresFullSampleWindow() {
        JSValue subtract = context.eval("(a, b) => a - b");
        JSNumber x = JSNumber.of(1), y = JSNumber.of(2);
        NumericCallback.Difference small = NumericCallback.prepareComparator(context, subtract, 100);
        for (int i = 0; i <= NumericCallback.WARMUP_COUNT; i++) {
            small.tryCompare(x, y);
        }
        assertThat(NumericCallback.warmupCount(subtract)).isEqualTo(NumericCallback.WARMUP_COUNT);
        NumericCallback.Difference large = NumericCallback.prepareComparator(context, subtract, 512);
        for (int i = 0; i < NumericCallback.WARMUP_COUNT; i++) {
            assertThat(large.tryCompare(x, y)).isNull();
        }
        assertThat(NumericCallback.warmupCount(subtract)).isEqualTo(NumericCallback.WARMUP_COUNT);
        assertThat(large.tryCompare(x, y)).isNegative();
        assertThat(NumericCallback.prepareComparator(context, subtract, 512).tryCompare(x, y)).isNegative();
    }

    @Test
    public void testComparatorWarmupAndFallback() {
        assertStringWithJavet("""
                (() => {
                  const compare = (a, b) => a - b;
                  const values = Array.from({length: 512}, (_, i) => (i * 13) % 512);
                  values.sort(compare);
                  const log = [];
                  const object = {valueOf() { log.push('coerce'); return 3; }};
                  const sorted = [5, object, -1, 0].sort(compare);
                  log.push(sorted[0], sorted[1], sorted[2] === object, sorted[3]);
                  try { [1, 2n, 3, 4].sort(compare); } catch (e) { log.push(e.name); }
                  return log.join('|');
                })()
                """);
    }

    @Test
    public void testDifferenceComparatorGuards() {
        JSBytecodeFunction subtract = (JSBytecodeFunction) context.eval("(a, b) => a - b");
        assertThat(NumericCallback.prepareComparator(context, subtract, 3)).isNull();
        NumericCallback.Difference comparator = NumericCallback.prepareComparator(context, subtract, 32);
        assertThat(comparator).isNotNull();
        JSNumber x = JSNumber.of(1), y = JSNumber.of(2);
        for (int i = 0; i < 32; i++) {
            assertThat(comparator.tryCompare(x, y)).isNull();
        }
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        try {
            virtualMachine.interruptCounter = 100;
            assertThat(subtract.call(context, JSUndefined.INSTANCE, x, y)).isEqualTo(JSNumber.of(-1));
            int charge = 100 - virtualMachine.interruptCounter;
            virtualMachine.interruptCounter = charge + 1;
            assertThat(comparator.tryCompare(x, y)).isNegative();
            assertThat(virtualMachine.interruptCounter).isEqualTo(1);
            virtualMachine.interruptCounter = charge;
            assertThat(comparator.tryCompare(x, y)).isNull();
            assertThat(virtualMachine.interruptCounter).isEqualTo(charge);
            virtualMachine.interruptCounter = 100;
            assertThat(comparator.tryCompare(y, x)).isPositive();
            assertThat(comparator.tryCompare(JSNumber.of(-0.0), JSNumber.of(0))).isZero();
            assertThat(comparator.tryCompare(y, JSNumber.of(Double.NaN))).isZero();
            assertThat(comparator.tryCompare(new JSString("1"), y)).isNull();
            assertThat(comparator.tryCompare(x, context.createJSObject())).isNull();
            subtract.setClassConstructor(true);
            assertThat(comparator.tryCompare(x, y)).isNull();
        } finally {
            virtualMachine.interruptCounter = saved;
        }
        for (String code : new String[]{"(a, b) => b", "(a, b) => a - 1", "(a, b) => a + b", "(a, b) => a - b < 0",
                "(a, b) => (a - b) | 0", "(a, b = 0) => a - b"}) {
            assertThat(NumericCallback.prepareComparator(context, context.eval(code), 32)).as(code).isNull();
        }
        // A host can supply a larger arity than the number of locals encoded in the bytecode.
        Bytecode oneLocal = ((JSBytecodeFunction) context.eval("a => a - 1")).getBytecode();
        JSBytecodeFunction padded = new JSBytecodeFunction(context, oneLocal, "cmp", 2, JSValue.NO_ARGS, null, false,
                false, false, false, false, null);
        assertThat(NumericCallback.prepareComparator(context, padded, 32)).isNull();
    }

    @Test
    public void testExposedSpeciesResult() {
        assertStringWithJavet("""
                (() => {
                  const log = [], source = [2, 4, 6, 8].concat(Array(%d).fill(0)), target = [];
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
                """.formatted(NumericCallback.WARMUP_COUNT), """
                (() => {
                  const log = [], source = [1, 2, 3].concat(Array(%d).fill(2));
                  source.constructor = {[Symbol.species]: function() {
                    return new Proxy([], {defineProperty(t,k,d) {
                      log.push(k, d.value);
                      return Reflect.defineProperty(t,k,d);
                    }});
                  }};
                  source.filter(v => v !== 2);
                  return log.join();
                })()
                """.formatted(NumericCallback.WARMUP_COUNT));
    }

    @Test
    public void testFallbackAfterNumericInputs() {
        assertStringWithJavet("""
                (() => {
                  const f = v => (v & 1) === 0;
                  const start = %d, values = Array(start + 4).fill(1);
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
                """.formatted(NumericCallback.WARMUP_COUNT));
    }

    @Test
    public void testFilterResultStorage() {
        assertStringWithJavet("""
                (() => {
                  const obj = {};
                  const values = [0, -0, NaN, 3, 4, 5, 6, 7, obj, undefined, null, 'end'].concat(Array(%d).fill(999));
                  const kept = values.filter(v => v !== 999);
                  const d = Object.getOwnPropertyDescriptor(kept, 8);
                  return [kept.length, Object.is(kept[1], -0), Number.isNaN(kept[2]), d.value === obj,
                          d.writable, d.enumerable, d.configurable, 9 in kept, kept[10] === null, kept[11]].join();
                })()
                """.formatted(NumericCallback.WARMUP_COUNT));
    }

    @Test
    public void testInterruptBudget() {
        JSBytecodeFunction predicate = (JSBytecodeFunction) context.eval("v => (v & 3) === 0");
        NumericCallback numeric = NumericCallback.prepare(context, predicate, JSUndefined.INSTANCE);
        assertThat(numeric).isNotNull();
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        try {
            virtualMachine.interruptCounter = 100;
            JSNumber input = JSNumber.of(4);
            assertThat(predicate.call(context, JSUndefined.INSTANCE, input, JSNumber.of(0), context.createJSArray()))
                    .isSameAs(JSBoolean.TRUE);
            int cost = 100 - virtualMachine.interruptCounter;
            virtualMachine.interruptCounter = cost + 1;
            assertThat(numeric.tryCall(input, 0)).isSameAs(JSBoolean.TRUE);
            assertThat(virtualMachine.interruptCounter).isEqualTo(1);
            virtualMachine.interruptCounter = cost;
            assertThat(numeric.tryCall(input, 0)).isNull();
            assertThat(virtualMachine.interruptCounter).isEqualTo(cost);
            context.getRuntime().requestInterrupt();
            assertThatThrownBy(() -> predicate.call(context, JSUndefined.INSTANCE, input))
                    .isInstanceOf(JSTerminationException.class);
        } finally {
            context.getRuntime().clearInterrupt();
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testMapAfterNumericInputs() {
        assertStringWithJavet("""
                (() => {
                  const n = %d + 1, source = Array(n + 7).fill(2), log = [];
                  const scale = v => v * 2;
                  for (let i = 0; i < %d; i++) source.map(scale);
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
                """.formatted(NumericCallback.WARMUP_COUNT, FunctionTemplate.MAP_WARMUP_COUNT));
    }

    @Test
    public void testMapCallbackArguments() {
        assertStringWithJavet("""
                (() => {
                  const n = %d + 1, source = Array(n + 1).fill(3);
                  const scale = (v, i) => v * 2 + i, match = (v, i) => v === i + 6;
                  let numbers, flags;
                  for (let i = 0; i <= %d; i++) {
                    numbers = source.map(scale);
                    flags = numbers.map(match);
                  }
                  const reads = source.map(function (v, i, a) {
                    return this.bias + a[i] + arguments.length;
                  }, {bias: 7});
                  return [numbers[n], flags[n], typeof flags[n], reads[n]].join();
                })()
                """.formatted(NumericCallback.WARMUP_COUNT, FunctionTemplate.MAP_WARMUP_COUNT));
    }

    @Test
    public void testMapFeedbackIsPerTemplate() {
        JSFunction factory = (JSFunction) context.eval("() => v => v * 2");
        JSValue first = factory.call(context, JSUndefined.INSTANCE);
        JSValue second = factory.call(context, JSUndefined.INSTANCE);
        try (JSContext foreign = context.getRuntime().createContext()) {
            assertThat(NumericCallback.prepareMap(foreign, first, JSUndefined.INSTANCE)).isNull();
        }
        for (int i = 0; i < FunctionTemplate.MAP_WARMUP_COUNT; i++) {
            assertThat(NumericCallback.prepareMap(context, first, JSUndefined.INSTANCE)).isNull();
        }
        NumericCallback numeric = NumericCallback.prepareMap(context, second, JSUndefined.INSTANCE);
        assertThat(numeric).isNotNull();
        assertThat(numeric.tryCall(JSNumber.of(3), 0)).isEqualTo(JSNumber.of(6));
        JSValue other = context.eval("v => v * 2");
        assertThat(NumericCallback.prepareMap(context, other, JSUndefined.INSTANCE)).isNull();
    }

    @Test
    public void testMapNativeCallback() {
        context.getGlobalObject().set("missing",
                new JSNativeFunction(context, "missing", 0, (context, receiver, args) -> null));
        assertEvalString("const result = [1,,3].map(missing); Object.keys(result).join()", "0,2");
    }

    @Test
    public void testMapSpeciesResultChangesDuringTraversal() {
        assertStringWithJavet("""
                (() => {
                  const n = %d + 2, log = [];
                  const scale = v => v * 2, inputs = Array(n).fill(2);
                  for (let i = 0; i < %d; i++) inputs.map(scale);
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
                """.formatted(NumericCallback.WARMUP_COUNT, FunctionTemplate.MAP_WARMUP_COUNT));
    }

    @Test
    public void testNumericPredicates() {
        assertStringWithJavet(
                """
                        (() => {
                          const input = Array(%d).fill(0).concat([-0, 0, 1, 2, -3, 5.5, NaN, Infinity, -Infinity, 4294967297]);
                          const predicates = [
                            v => v, v => v !== v, v => (v & 3) === 1,
                            (v, i) => v * 1.5 - i >= 0, (v, i) => (v ^ i) < (v >> 1),
                            (v, i) => i <= v + i, (v, i) => i > v, (_, i) => i & 1
                          ];
                          return predicates.map(f => input.filter(f).map(v => Object.is(v, -0) ? '-0' : String(v)).join()).join('|');
                        })()
                        """
                        .formatted(NumericCallback.WARMUP_COUNT));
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

    @Test
    public void testSpeciesResultChangesDuringTraversal() {
        assertStringWithJavet("""
                (() => {
                  const log = [];
                  for (const change of [Object.preventExtensions, Object.freeze,
                       a => Object.defineProperty(a, 'length', {writable: false})]) {
                    const target = [], source = Array(%d + 1).fill(2);
                    source.constructor = {[Symbol.species]: function() { return target; }};
                    Object.defineProperty(source, source.length - 1, {get() { change(target); return 2; }});
                    try { source.filter(v => v > 0); } catch (e) { log.push(e.name, target.length, target[0]); }
                  }
                  return log.join();
                })()
                """.formatted(NumericCallback.WARMUP_COUNT));
    }
}
