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
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import org.junit.jupiter.api.Test;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class NumericLoopTest extends BaseJavetTest {
    private void checkBudget(JSBytecodeFunction function, int amount) {
        VirtualMachine vm = context.getVirtualMachine();
        int saved = vm.interruptCounter;
        int interval = Interpreter.BACKWARD_JUMPS_PER_POLL;
        int n = 5 * interval + 17;
        int entry = 1 + function.getBytecode().getLength() / Interpreter.CODE_BYTES_PER_COUNT;
        // Two handlers per iteration plus five complete blocks of backward jumps.
        int cost = entry + 2 * n + 5 * interval;
        try {
            vm.interruptCounter = cost + 1;
            assertNumberValue(function.call(context, JSUndefined.INSTANCE, JSNumber.of(n)), n * amount);
            assertThat(vm.interruptCounter).isEqualTo(1);
            vm.interruptCounter = entry + 3 * interval * 3 + 17;
            context.getRuntime().requestInterrupt();
            assertThatThrownBy(() -> function.call(context, JSUndefined.INSTANCE, JSNumber.of(n)))
                    .isInstanceOf(JSTerminationException.class);
            assertThat(vm.valueStack.getStackTop()).isZero();
        } finally {
            context.getRuntime().clearInterrupt();
            vm.interruptCounter = saved;
        }
    }

    @Test
    public void testCapturedArrayBelongsToTheClosure() {
        assertStringWithJavet("""
                function make(a) {
                  return n => {
                    let s = 0;
                    for (let i = 0; i < n; ++i) s = (s + a[i & 1].x) | 0;
                    return s;
                  };
                }
                const a = [{x: 1}, {x: 2}];
                const first = make(a);
                const second = make([{y: 0, x: 7}, {x: 8}]);
                const log = [first(1025), second(2001)];
                a[1].x = 5;
                log.push(first(1025));
                Object.defineProperty(a[0], 'x', {get() { return ++a[1].x; }});
                log.push(first(1501), second(1025));
                log.join()
                """);
    }

    @Test
    public void testColdBindingsCanSpecializeLater() {
        JSObject fixture = (JSObject) context.eval("""
                function sum(a, n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const {x} = a[i & 1];
                    s = (s + x) | 0;
                  }
                  return s;
                }
                ({sum, primitives: [1, 2], points: [{x: 2}, {x: 4}]})
                """);
        JSBytecodeFunction function = (JSBytecodeFunction) fixture.get("sum");
        Bytecode code = function.getBytecode();
        FunctionCaches caches = function.getTemplate().getCaches();
        int jump = find(code, Opcode.GOTO);
        int header = jump + OpcodeCodes.SIZE_I32 + code.readI32(jump + 1);
        int check = find(code, Opcode.TO_OBJECT);
        assertNumberValue(function.call(context, JSUndefined.INSTANCE, fixture.get("primitives"), JSNumber.of(600)), 0);
        assertThat(caches.findObjectBindings(check)).isNull();
        assertNumberValue(function.call(context, JSUndefined.INSTANCE, fixture.get("points"), JSNumber.of(4096)),
                12288);
        assertThat(caches.findObjectBindings(check)).isNotNull();
        assertThat(caches.sampleLoop(header, jump)).isNotNull();
    }

    @Test
    public void testForOfCapturedNextAndSharedCursor() {
        assertStringWithJavet("""
                (() => {
                  function sum(iterable) {
                    let s = 0;
                    for (const v of iterable) s = (s + v) | 0;
                    return s;
                  }
                  const a = Array.from({length: 1050}, (_, i) => i);
                  const warm = sum(a);
                  const it = a.values();
                  it.next();
                  const log = [];
                  delete a[607];
                  const proto = Object.create(Array.prototype);
                  Object.defineProperty(proto, '607', {get() {
                    log.push('getter', it.next().value);
                    a.push(23);
                    return 17;
                  }});
                  Object.setPrototypeOf(a, proto);
                  a[903] = {valueOf() { log.push('coerce'); a.length = 947; return 42; }};
                  const result = sum({[Symbol.iterator]() { return it; }});
                  a.push(10);
                  return [warm, result, it.next().done, ...log].join();
                })()
                """, """
                (() => {
                  function sum(a) {
                    let s = 0;
                    for (const v of a) s = (s + v) | 0;
                    return s;
                  }
                  const items = Array.from({length: 2600}, (_, i) => i);
                  const warm = sum(items);
                  let calls = 0;
                  const it = items.values();
                  const next = it.next;
                  it.next = function() {
                    ++calls;
                    if (calls === 40) this.next = next;
                    return next.call(this);
                  };
                  return [warm, sum(it), calls, sum(items.keys()), sum(new Set(items))].join();
                })()
                """);
    }

    @Test
    public void testForOfCompletionAndFailedGuard() {
        JSObject fixture = (JSObject) context.eval("""
                function sum(a) {
                  let s = 0;
                  for (const v of a) s = (s + v) | 0;
                  return s;
                }
                ({sum, numbers: Array(1024).fill(2), strings: Array(600).fill("0")})
                """);
        JSBytecodeFunction sum = (JSBytecodeFunction) fixture.get("sum");
        Bytecode code = sum.getBytecode();
        FunctionCaches caches = sum.getTemplate().getCaches();
        int header = find(code, Opcode.FOR_OF_NEXT);
        int jump = find(code, Opcode.GOTO);
        assertNumberValue(sum.call(context, JSUndefined.INSTANCE, fixture.get("numbers")), 2048);
        // Exhaustion on a batch boundary leaves the plan warm. A non-number at its first step defers it.
        assertThat(caches.sampleLoop(header, jump)).isInstanceOf(NumericLoop.ForOf.class);
        assertNumberValue(sum.call(context, JSUndefined.INSTANCE, fixture.get("strings")), 0);
        assertThat(caches.sampleLoop(header, jump)).isNull();
        assertNumberValue(sum.call(context, JSUndefined.INSTANCE, fixture.get("numbers")), 2048);
    }

    @Test
    public void testForOfInterruptBudget() {
        JSObject fixture = (JSObject) context.eval("""
                function sum(a) {
                  let s = 0;
                  for (const x of a) s = s + x;
                  return s;
                }
                ({sum, empty: [], values: Array(1301).fill(1), it: Array.from({length: 1301}, (_, i) => i).values()})
                """);
        JSBytecodeFunction sum = (JSBytecodeFunction) fixture.get("sum");
        VirtualMachine vm = context.getVirtualMachine();
        int saved = vm.interruptCounter;
        try {
            int interval = Interpreter.BACKWARD_JUMPS_PER_POLL;
            vm.interruptCounter = 10000;
            assertNumberValue(sum.call(context, JSUndefined.INSTANCE, fixture.get("empty")), 0);
            int fixed = 10000 - vm.interruptCounter;
            // Each element owes one FOR_OF_NEXT. Each full interval also owes the backward jumps.
            vm.interruptCounter = fixed + 1301 + 1301 / interval * interval + 1;
            assertNumberValue(sum.call(context, JSUndefined.INSTANCE, fixture.get("values")), 1301);
            assertThat(vm.interruptCounter).isEqualTo(1);
            JSIterator iterator = (JSIterator) fixture.get("it");
            // Arm the interrupt after the native iterator factory's entry check, just before the first step.
            iterator.set(JSPropertyKey.SYMBOL_ITERATOR,
                    new JSNativeFunction(context, "values", 0, (ctx, self, args) -> {
                        vm.interruptCounter = 6 * interval;
                        ctx.getRuntime().requestInterrupt();
                        return iterator;
                    }));
            assertThatThrownBy(() -> sum.call(context, JSUndefined.INSTANCE, iterator))
                    .isInstanceOf(JSTerminationException.class);
            context.getRuntime().clearInterrupt();
            assertThat(vm.valueStack.getStackTop()).isZero();
            assertNumberValue((JSNumber) iterator.stepValue(), 3 * interval);
        } finally {
            context.getRuntime().clearInterrupt();
            vm.interruptCounter = saved;
        }
    }

    @Test
    public void testForOfLateAbruptCompletion() {
        assertStringWithJavet("""
                (() => {
                  function sum(it) {
                    let s = 0;
                    try {
                      for (const v of it) s = s + v;
                    } catch (e) { return s + ':' + e; }
                    return s;
                  }
                  const log = [];
                  const a = Array(1024).fill(1);
                  const it = a.values();
                  it.return = () => { log.push('close'); return {}; };
                  a[607] = {valueOf() { log.push('convert'); throw 'stop'; }};
                  log.push(sum(it), it.next().value);
                  const b = Array(1024).fill(2);
                  const other = b.values();
                  other.return = () => { log.push('unexpected close'); return {}; };
                  delete b[610];
                  Object.setPrototypeOf(b, {get 610() { log.push('get'); throw 'step'; }});
                  log.push(sum(other), other.next().value);
                  return log.join();
                })()
                """);
    }

    @Test
    public void testForOfNumericBody() {
        assertStringWithJavet("""
                (() => {
                  function fold(a, seed, factor) {
                    let result = seed;
                    for (const x of a) result = (result + x) * factor;
                    return result;
                  }
                  function bits(a) {
                    let s = 0;
                    for (const x of a) s = (s ^ (x * 31337)) + (x >> 4);
                    return s;
                  }
                  const a = Array.from({length: 2049}, (_, i) => i * 0.125);
                  const log = [fold(a, 7, 0.5), bits(a), fold(a, Infinity, 1)];
                  for (const n of [0, 255, 256, 511, 512, 513, 768, 769, 1024, 1025]) {
                    log.push(Object.is(fold(Array(n).fill(-0), -0, 1), -0));
                  }
                  return log.join();
                })()
                """);
    }

    @Test
    public void testInterruptBudget() {
        JSBytecodeFunction function = (JSBytecodeFunction) context.eval("""
                (() => {
                  const rows = [{x: 1, y: 2}, {x: 2, y: 1}];
                  return n => {
                    let s = 0;
                    for (let i = 0; i < n; i++) {
                      const {x, y} = rows[i & 1];
                      s = (s + x + y) | 0;
                    }
                    return s;
                  };
                })()
                """);
        checkBudget(function, 3);
        JSBytecodeFunction field = (JSBytecodeFunction) context.eval("""
                (() => {
                  const rows = [{x: 5}, {x: 5}];
                  return n => {
                    let s = 0;
                    for (let i = 0; i < n; i++) s = (s + rows[i & 1].x) | 0;
                    return s;
                  };
                })()
                """);
        checkBudget(field, 5);
    }

    @Test
    public void testLateGuardFailure() {
        assertStringWithJavet("""
                function sum(a, n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    const {x, y} = a[i];
                    s = (s + x + y) | 0;
                  }
                  return s;
                }
                const log = [];
                const points = Array.from({length: 1100}, (_, i) => ({x: i, y: 1}));
                points[607] = {x: 5, get y() { log.push('getter'); return points[608].x++; }};
                points[700] = new Proxy({x: 2, y: 3}, {get(t, k) { log.push(k); return t[k]; }});
                log.push(sum(points, 1100), points[608].x);
                log.join()
                """, """
                function sum(a, n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) s = (s + a[i]) | 0;
                  return s;
                }
                const a = Array.from({length: 1031}, (_, i) => i);
                const log = [];
                delete a[620];
                Object.setPrototypeOf(a, {get 620() { log.push('hole'); return 3; }});
                a[693] = {valueOf() { log.push('convert'); return 41; }};
                log.push(sum(a, 1031));
                log.join()
                """, """
                function run(a, n) {
                  let s = 0;
                  try {
                    for (let i = 0; i < n; i++) s = (s + a[i].x) | 0;
                  } catch(e) { return s + ':' + e; }
                }
                const a = Array.from({length: 1100}, () => ({x: 1}));
                a[899] = {get x() { throw 'stop'; }};
                run(a, 1100)
                """);
    }

    @Test
    public void testLoopFeedback() {
        JSBytecodeFunction function = (JSBytecodeFunction) context.eval("""
                (n => {
                  let s = 0;
                  for (let i = 0; i < n; i++) s = (s + i) | 0;
                  return s;
                })
                """);
        Bytecode code = function.getBytecode();
        FunctionCaches caches = function.getTemplate().getCaches();
        int jump = find(code, Opcode.GOTO);
        int header = jump + OpcodeCodes.SIZE_I32 + code.readI32(jump + 1);
        assertNumberValue(function.call(context, JSUndefined.INSTANCE, JSNumber.of(19)), 171);
        assertThat(caches.sampleLoop(header, jump)).isNull();
        NumericLoop plan = caches.sampleLoop(header, jump);
        assertThat(plan).isNotNull();
        assertThat(caches.sampleLoop(header, jump)).isSameAs(plan);
        assertThat(new FunctionCaches(code).sampleLoop(header, jump)).isNull();
        assertNumberValue(function.call(context, JSUndefined.INSTANCE, JSNumber.of(1025)), 524800);
        Bytecode padded = new Bytecode(Arrays.copyOf(code.getInstructions(), 500), JSValue.NO_ARGS, new String[0],
                code.getLocalCount());
        assertThat(NumericLoopDecoder.isCandidate(padded, header, jump)).isTrue();
        assertThat(NumericLoopDecoder.isCandidate(padded, header, 495)).isFalse();
    }

    @Test
    public void testNumericSemanticsAndBoundaries() {
        assertStringWithJavet("""
                function run(n, seed) {
                  let s = seed;
                  for (let i = 0; i < n; i++) s = (s + (i * 9000001 ^ i >> 3)) | 0;
                  return s;
                }
                [0, 1, 255, 256, 511, 512, 513, 768, 769, 1024, 1024.5, 72000]
                  .map(n => run(n, 2147483647)).join()
                """, """
                function sum(n, a, b) {
                  let s = a;
                  for (let i = n; i > b; --i) s = s * 0.75 + i * 0.125;
                  return s;
                }
                [sum(2048, 2, 0), sum(1500, NaN, 1), sum(1537, Infinity, 2)].join()
                """, """
                function scale(n, factor) {
                  let x = -0;
                  for (let i = 0; i < n; i++) x = x * factor;
                  return Object.is(x, -0);
                }
                [scale(1234, 3), scale(1025, -2), scale(1024, -2)].join()
                """, """
                function sum(n, a) {
                  let s = 0;
                  for (let i = 0; i < n; i++) s = s + a[i & 1];
                  return s;
                }
                [sum(1600, [1, 2]), sum(600, [1, 'a']), sum(2000, [1, 2])].join()
                """);
    }

    private static int find(Bytecode code, Opcode opcode) {
        for (int pc = 0; pc < code.getLength();) {
            Opcode op = Opcode.decode(code.getInstructions()[pc]);
            if (op == opcode) {
                return pc;
            }
            pc += op.getSize();
        }
        throw new AssertionError(opcode);
    }
}
