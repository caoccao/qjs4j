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
import com.caoccao.qjs4j.vm.Interpreter;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.function.FunctionCaches;
import com.caoccao.qjs4j.vm.function.FunctionTemplate;
import com.caoccao.qjs4j.vm.opcode.Opcode;
import com.caoccao.qjs4j.vm.opcode.OpcodeCodes;

import org.junit.jupiter.api.Test;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class NumericLoopTest extends BaseJavetTest {
    private void checkBudget(JSBytecodeFunction function, int amount) {
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        int interval = Interpreter.BACKWARD_JUMPS_PER_POLL;
        int iterations = 5 * interval + 17;
        int entry = 1 + function.getBytecode().getLength() / Interpreter.CODE_BYTES_PER_COUNT;
        // Two handlers per iteration plus five complete blocks of backward jumps.
        int cost = entry + 2 * iterations + 5 * interval;
        try {
            pollLate(function);
            virtualMachine.interruptCounter = cost + 1;
            assertNumberValue(function.call(context, JSUndefined.INSTANCE, JSNumber.of(iterations)),
                    iterations * amount);
            assertThat(virtualMachine.interruptCounter).isEqualTo(1);
            pollLate(function);
            virtualMachine.interruptCounter = entry + 3 * interval * 3 + 17;
            context.getRuntime().requestInterrupt();
            assertThatThrownBy(() -> function.call(context, JSUndefined.INSTANCE, JSNumber.of(iterations)))
                    .isInstanceOf(JSTerminationException.class);
            assertThat(virtualMachine.valueStack.getStackTop()).isZero();
        } finally {
            context.getRuntime().clearInterrupt();
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testAppendAdmitsOnlyArrayReceivers() {
        disableGeneratedCode();
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                ((a, n) => { for (let i = 0; i < n; ++i) a.push(i); return a.length; })
                """);
        JSValue object = context.eval("({length: 0, push: Array.prototype.push})");
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, object, JSNumber.of(1536)), 1536);
        Bytecode code = loop.getBytecode();
        int jump = find(code, Opcode.GOTO);
        int header = jump + OpcodeCodes.SIZE_I32 + code.readI32(jump + 1);
        // The plan depends only on the call shape. Binding must reject the borrowed method before a write.
        NumericLoop plan = NumericLoopDecoder.decode(code, header, jump, loop.getTemplate().getCaches());
        assertThat(plan).isInstanceOf(NumericLoop.MethodCalls.class);
        JSValue[] args = {object, JSNumber.of(1536)};
        VirtualMachine virtualMachine = context.getVirtualMachine();
        StackFrame frame = new StackFrame(loop, JSUndefined.INSTANCE, args, args.length, null, null, 0);
        frame.activate(virtualMachine, null, 0, 0, false);
        frame.locals[2] = JSNumber.of(0);
        assertThat(plan.execute(frame, 0)).isEqualTo(-1);
        assertNumberValue(((JSObject) object).get("length"), 1536);
        assertNumberValue(frame.locals[2], 0);
    }

    @Test
    public void testAppendAndIndexedWriteTrailers() {
        disableGeneratedCode();
        // The PUSH_I32 operand contains the byte for CALL_METHOD just before the indexed store.
        JSBytecodeFunction write = (JSBytecodeFunction) context.eval("""
                ((a, n) => { for (let i = 0; i < n; i++) a[i & 1023] = 0x240000; })
                """);
        Bytecode store = write.getBytecode();
        int back = find(store, Opcode.GOTO);
        assertThat(NumericLoopDecoder.decode(store, back + OpcodeCodes.SIZE_I32 + store.readI32(back + 1), back,
                write.getTemplate().getCaches())).isInstanceOf(NumericLoop.IndexedWrite.class);

        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                ((a, n) => {
                  for (let i = 0; i < n; i++) {
                    if (((i - 389) | 0) === 0) a = [];
                    a.push(2 * i + 1);
                  }
                  return a.length;
                })
                """);
        JSArray first = (JSArray) context.eval("[]");
        JSValue[] args = {first, JSNumber.of(1536)};
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, args), 1536 - 389);
        assertThat(first.getLength()).isEqualTo(389);
        assertNumberValue(first.get(388), 777);

        Bytecode code = loop.getBytecode();
        int jump = find(code, Opcode.GOTO);
        int header = jump + OpcodeCodes.SIZE_I32 + code.readI32(jump + 1);
        NumericLoop plan = loop.getTemplate().getCaches().sampleLoop(header, jump);
        assertThat(plan).isInstanceOf(NumericLoop.MethodCalls.class);
        assertThat(plan.handlerCost).isOne();
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        StackFrame frame = new StackFrame(loop, JSUndefined.INSTANCE, args, args.length, null, null, 0);
        frame.activate(virtualMachine, null, 0, 0, false);
        frame.locals[2] = JSNumber.of(380);
        try {
            virtualMachine.interruptCounter = 10000;
            context.getRuntime().requestInterrupt();
            assertThatThrownBy(() -> plan.execute(frame, 0)).isInstanceOf(JSTerminationException.class);
            context.getRuntime().clearInterrupt();
            assertThat(virtualMachine.interruptCounter).isEqualTo(9999);
            assertThat(first.getLength()).isEqualTo(389);
            assertThat(plan.execute(frame, 0)).isEqualTo(9);
            assertThat(virtualMachine.interruptCounter).isEqualTo(9990);
            assertThat(first.getLength()).isEqualTo(398);
            assertNumberValue(first.get(397), 777);
            assertNumberValue(frame.locals[2], 389);
            assertThat(plan.execute(frame, 0)).isZero();
            assertThat(first.getLength()).isEqualTo(398);
        } finally {
            context.getRuntime().clearInterrupt();
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testAppendGuards() {
        assertStringWithJavet("""
                function make(a) {
                  return n => { for (let i = n; i > 0; --i) a.add(i * 2); };
                }
                const a = ['x'];
                a.add = Array.prototype.push;
                const append = make(a);
                append(1025);
                let calls = 0;
                a.add = () => ++calls;
                append(2100);
                Object.defineProperty(a, 'add', {get() { ++calls; return Array.prototype.push; }});
                append(2500);
                [a.length, a[0], a[1], a[1025], a[1026], calls].join()
                """, """
                function extend(a, n) {
                  let calls = 0;
                  const replacement = () => ++calls;
                  for (let i = 0; i < n; ++i) {
                    if ((i + 109) & 512) a.push = replacement;
                    a.push(i);
                  }
                  return [calls, a.length, a[402]].join();
                }
                [extend([], 1700), extend([], 2000)].join()
                """, """
                function fill(a, n, k) {
                  let hits = 0;
                  for (let i = 0; i < n; ++i) {
                    if (k) ++hits;
                    a.push(i * k);
                  }
                  return [hits, a.length, String(a[700]), Object.is(a[550], -0)].join();
                }
                const log = [fill([], 1200, -0), fill([], 1200, NaN), fill([], 1200, 2)];
                let sets = 0;
                const a = new Proxy([], {set(t,k,v) { ++sets; t[k] = v; return true; }});
                log.push(fill(a, 2600, 0), sets);
                try { fill(Object.freeze([]), 1000, 0); } catch (e) { log.push(e.name); }
                log.join()
                """);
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
    public void testClockBatchAndInterrupt() {
        disableGeneratedCode();
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                (n => {
                  let t = 0;
                  for (let i = 0; i < n; ++i) t = Date.now();
                  return t;
                })
                """);
        JSValue[] args = {JSNumber.of(32768)};
        assertThat(((JSNumber) loop.call(context, JSUndefined.INSTANCE, args)).value()).isPositive();
        Bytecode code = loop.getBytecode();
        int jump = find(code, Opcode.GOTO);
        int header = jump + OpcodeCodes.SIZE_I32 + code.readI32(jump + 1);
        NumericLoop plan = loop.getTemplate().getCaches().sampleLoop(header, jump);
        assertThat(plan).isInstanceOf(NumericLoop.NumberCalls.class);
        assertThat(plan.stackSpace).isEqualTo(2);
        assertThat(plan.handlerCost).isOne();
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        int interval = Interpreter.BACKWARD_JUMPS_PER_POLL;
        StackFrame frame = new StackFrame(loop, JSUndefined.INSTANCE, args, args.length, null, null, 0);
        frame.activate(virtualMachine, null, 0, 0, false);
        frame.locals[1] = JSNumber.of(0);
        frame.locals[2] = JSNumber.of(0);
        try {
            virtualMachine.interruptCounter = interval;
            assertThat(plan.execute(frame, 0)).isZero();
            virtualMachine.interruptCounter++;
            assertThat(plan.execute(frame, frame.stack().length - 1)).isZero();
            context.getRuntime().requestInterrupt();
            assertThatThrownBy(() -> plan.execute(frame, 0)).isInstanceOf(JSTerminationException.class);
            context.getRuntime().clearInterrupt();
            assertThat(virtualMachine.interruptCounter).isEqualTo(interval);
            assertNumberValue(frame.locals[1], 0);
            assertNumberValue(frame.locals[2], 0);

            virtualMachine.interruptCounter++;
            long start = System.currentTimeMillis();
            assertThat(plan.execute(frame, 0)).isEqualTo(interval);
            long end = System.currentTimeMillis();
            assertThat(virtualMachine.interruptCounter).isOne();
            assertThat(((JSNumber) frame.locals[1]).value()).isBetween((double) Math.min(start, end),
                    (double) Math.max(start, end));
            assertNumberValue(frame.locals[2], interval);
            frame.locals[0] = JSNumber.of(interval + 3);
            virtualMachine.interruptCounter = 10000;
            assertThat(plan.execute(frame, 0)).isEqualTo(3);
            assertNumberValue(frame.locals[2], interval + 3);
            assertThat(virtualMachine.interruptCounter).isEqualTo(9997);

            try (JSContext foreign = context.getRuntime().createContext()) {
                JSObject date = (JSObject) context.eval("Date");
                date.set("now", foreign.eval("Date.now"));
                frame.locals[2] = JSNumber.of(0);
                virtualMachine.interruptCounter = 10000;
                assertThat(plan.execute(frame, 0)).isEqualTo(-1);
                assertThat(virtualMachine.interruptCounter).isEqualTo(10000);
                assertNumberValue(frame.locals[2], 0);
            }
        } finally {
            context.getRuntime().clearInterrupt();
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testClockExpression() {
        disableGeneratedCode();
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                globalThis.timer = {read: Date.now};
                ((n, end) => {
                  let s = 0;
                  for (let i = n; i > end; --i) s = (s + i + timer.read() * 0) | 0;
                  return s;
                })
                """);
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, JSNumber.of(32768), JSNumber.of(0)), 536887296);
        Bytecode code = loop.getBytecode();
        int jump = find(code, Opcode.GOTO);
        int header = jump + OpcodeCodes.SIZE_I32 + code.readI32(jump + 1);
        assertThat(loop.getTemplate().getCaches().sampleLoop(header, jump)).isInstanceOf(NumericLoop.NumberCalls.class);
    }

    @Test
    public void testClockLookupAndFallback() {
        assertStringWithJavet("""
                globalThis.timer = {read: Date.now};
                function run(n) {
                  let t = 0;
                  for (let i = 0; i < n; ++i) t = timer.read();
                  return t;
                }
                const log = [run(32768) > 0];
                let calls = 0;
                timer.read = function() { return this === timer ? ++calls : -1; };
                log.push(run(2049), calls);
                let reads = 0;
                Object.defineProperty(timer, 'read', {get() {
                  if (++reads === 2600) throw 'stop';
                  return Date.now;
                }});
                try { run(3073); } catch (e) { log.push(e, reads); }
                globalThis.timer = new Proxy({read: Date.now}, {
                  get(t, key) { ++reads; return t[key]; }
                });
                log.push(run(3073) > 0, reads);
                log.join()
                """, """
                globalThis.clock = Date;
                function run(n, x, end) {
                  let s = 0;
                  for (let i = n; i > end; --i) s = (s + x + clock.now() * 0) | 0;
                  return s;
                }
                const log = [run(32771, 3, 0)];
                let calls = 0;
                log.push(run(1537, {valueOf() { ++calls; return 2; }}, 0), calls);
                Object.defineProperty(globalThis, 'clock', {get() { ++calls; return Date; }});
                log.push(run(3073, 5, 0), calls);
                log.join()
                """);
    }

    @Test
    public void testColdBindingsCanSpecializeLater() {
        disableGeneratedCode();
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
    public void testConditionalStoreBatch() {
        disableGeneratedCode();
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                ((keys, object, n) => {
                  let hits = 0;
                  for (let i = 0; i < n; ++i) if (keys[i & 3] in object) ++hits;
                  return hits;
                })
                """);
        JSArray keys = (JSArray) context.eval("['0abc', 'missing', Symbol.for('ok'), '0']");
        JSObject object = (JSObject) context.eval("({ '0abc': 1, [Symbol.for('ok')]: 2 })");
        // Run past the initial dispatch profiling period before testing individual batches.
        JSValue[] args = {keys, object, JSNumber.of(160000)};
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, args), 80000);
        Bytecode code = loop.getBytecode();
        int jump = find(code, Opcode.GOTO);
        int header = jump + OpcodeCodes.SIZE_I32 + code.readI32(jump + 1);
        NumericLoop plan = loop.getTemplate().getCaches().sampleLoop(header, jump);
        assertThat(plan).isInstanceOf(NumericLoop.ConditionalStore.class);
        assertThat(plan.handlerCost).isEqualTo(2);
        assertThat(plan.stackSpace).isEqualTo(3);
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int interval = Interpreter.BACKWARD_JUMPS_PER_POLL;
        int saved = virtualMachine.interruptCounter;
        StackFrame frame = new StackFrame(loop, JSUndefined.INSTANCE, args, args.length, null, null, 0);
        frame.activate(virtualMachine, null, 0, 0, false);
        frame.locals[3] = JSNumber.of(0);
        frame.locals[4] = JSNumber.of(0);
        try {
            virtualMachine.interruptCounter = 2 * interval;
            assertThat(plan.execute(frame, 0)).isZero();
            virtualMachine.interruptCounter++;
            assertThat(plan.execute(frame, frame.stack().length - 2)).isZero();
            assertThat(plan.execute(frame, frame.stack().length - 3)).isEqualTo(interval);
            assertNumberValue(frame.locals[3], interval / 2);
            assertNumberValue(frame.locals[4], interval);
            assertThat(virtualMachine.interruptCounter).isOne();

            // A key requiring conversion after a hit must leave both locals and the interrupt budget untouched.
            keys.set(1, object);
            virtualMachine.interruptCounter = 2 * interval + 1;
            assertThat(plan.execute(frame, 0)).isEqualTo(-1);
            assertNumberValue(frame.locals[3], interval / 2);
            assertNumberValue(frame.locals[4], interval);
            assertThat(virtualMachine.interruptCounter).isEqualTo(2 * interval + 1);
        } finally {
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testConditionalStoreClosuresAndUpdates() {
        assertStringWithJavet("""
                function make(keys, target) {
                  return n => {
                    let total = 0;
                    for (let i = 0; i < n; i++) {
                      if (!(keys[(i * 3) & 3] in target)) total = (total + i * 7) | 0;
                    }
                    return total;
                  };
                }
                const proto = { get inherited() { throw Error('unexpected get'); } };
                const obj = Object.create(proto);
                obj[0] = 4;
                const a = make(['inherited', '0', '00', '0abc'], obj);
                const b = make(['x', 'y', 'z', 'w'], { y: 1 });
                const log = [a(160001), b(1602)];
                delete proto.inherited;
                obj['00'] = 1;
                obj['0abc'] = 2;
                log.push(a(1555), b(1301));
                log.join()
                """);
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                (() => {
                  const keys = ['x', 'y'], target = { x: 1, y: 2 };
                  return n => {
                    let s = 0;
                    for (let i = 0; i < n; ++i) if (keys[i & 1] in target) --s;
                    return s;
                  };
                })()
                """);
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, JSNumber.of(160000)), -160000);
        checkBudget(loop, -1);
    }

    @Test
    public void testConditionalStoreFallbacks() {
        assertStringWithJavet("""
                function count(keys, target, n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) if (keys[i & 3] in target) s++;
                  return s;
                }
                const keys = ['x', 'y', 'x', 'y'], target = { x: 1 };
                const log = [count(keys, target, 160000)];
                let traps = 0, conversions = 0, gets = 0;
                // Each case must run past the eight polls deferred by a previous guard miss.
                Object.setPrototypeOf(target, new Proxy({}, {has() { return (++traps & 1) === 0; }}));
                log.push(count(keys, target, 3073), traps);
                Object.setPrototypeOf(target, null);
                keys[1] = { [Symbol.toPrimitive]() { ++conversions; delete target.x; return 'x'; } };
                log.push(count(keys, target, 3073), conversions);
                delete keys[1];
                Object.setPrototypeOf(keys, { get 1() { ++gets; return 'y'; } });
                log.push(count(keys, { y: 1 }, 3073), gets);
                function scan(late, obj, n) {
                  let hits = 0;
                  for (let i = 0; i < n; i++) if (late[i & 1023] in obj) hits++;
                  return hits;
                }
                const late = Array(1024).fill('x');
                log.push(scan(late, { x: 1 }, 160000));
                late[705] = { toString() { throw Error('conversion'); } };
                try { scan(late, { x: 1 }, late.length); } catch (e) { log.push(e.message); }
                log.join()
                """);
    }

    @Test
    public void testConditionalStoreRejectsTransformedKeys() {
        for (String expression : new String[]{"keys[i & 3] + 1", "keys[i & 3].x", "keys[i & 3].key()"}) {
            JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                    ((keys, object, n) => {
                      let hits = 0;
                      for (let i = 0; i < n; ++i) if ((%s) in object) ++hits;
                      return hits;
                    })
                    """.formatted(expression));
            Bytecode code = loop.getBytecode();
            int jump = find(code, Opcode.GOTO);
            int header = jump + OpcodeCodes.SIZE_I32 + code.readI32(jump + 1);
            assertThat(NumericLoopDecoder.decode(code, header, jump, loop.getTemplate().getCaches())).as(expression)
                    .isNull();
        }
    }

    @Test
    public void testDirectCallBatchGuards() {
        disableGeneratedCode();
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                ((f, n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) s = f(s, i) | 0;
                  return s;
                })
                """);
        JSBytecodeFunction add = (JSBytecodeFunction) context.eval("((a, b) => a + b)");
        // Pass the initial profiling period even on JDK 21 before testing individual batches.
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, add, JSNumber.of(262144)), -131072);
        JSValue[] args = {add, JSNumber.of(1024)};
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, args), 523776);
        Bytecode code = loop.getBytecode();
        int jump = find(code, Opcode.GOTO);
        int header = jump + OpcodeCodes.SIZE_I32 + code.readI32(jump + 1);
        NumericLoop plan = loop.getTemplate().getCaches().sampleLoop(header, jump);
        assertThat(plan).isInstanceOf(NumericLoop.DirectCall.class);
        assertThat(plan.stackSpace).isEqualTo(4);
        assertThat(plan.result.truncate()).isTrue();
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        int interval = Interpreter.BACKWARD_JUMPS_PER_POLL;
        int charge = 1 + add.getBytecode().getLength() / Interpreter.CODE_BYTES_PER_COUNT;
        StackFrame frame = new StackFrame(loop, JSUndefined.INSTANCE, args, args.length, null, null, 0);
        frame.activate(virtualMachine, null, 0, 0, false);
        frame.locals[2] = JSNumber.of(0);
        frame.locals[3] = JSNumber.of(0);
        try {
            virtualMachine.interruptCounter = interval * charge;
            assertThat(plan.execute(frame, 0)).isZero();
            virtualMachine.interruptCounter++;
            assertThat(plan.execute(frame, frame.stack().length - 3)).isZero();
            assertThat(plan.execute(frame, frame.stack().length - 4)).isEqualTo(interval);
            assertNumberValue(frame.locals[2], interval * (interval - 1) / 2);
            assertNumberValue(frame.locals[3], interval);
            assertThat(virtualMachine.interruptCounter).isEqualTo(1);
            virtualMachine.interruptCounter = 10000;
            try (JSContext foreign = context.getRuntime().createContext()) {
                frame.locals[0] = foreign.eval("((a, b) => a - b)");
                assertThat(plan.execute(frame, 0)).isEqualTo(-1);
            }
            frame.locals[0] = add;
            add.setClassConstructor(true);
            assertThat(plan.execute(frame, 0)).isEqualTo(-1);
            add.setClassConstructor(false);
            frame.locals[2] = VirtualMachine.UNINITIALIZED_MARKER;
            assertThat(plan.execute(frame, 0)).isEqualTo(-1);
            assertThat(virtualMachine.interruptCounter).isEqualTo(10000);
            assertNumberValue(frame.locals[3], interval);

            int entry = 1 + code.getLength() / Interpreter.CODE_BYTES_PER_COUNT;
            // After three complete batches the next callee must poll before executing its body.
            pollLate(loop);
            virtualMachine.interruptCounter = entry + 3 * interval * (charge + 1) + charge;
            context.getRuntime().requestInterrupt();
            assertThatThrownBy(() -> loop.call(context, JSUndefined.INSTANCE, args))
                    .isInstanceOf(JSTerminationException.class);
            assertThat(virtualMachine.valueStack.getStackTop()).isZero();
        } finally {
            context.getRuntime().clearInterrupt();
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testDirectCallCalleeChangesAndFallback() {
        assertStringWithJavet("""
                (() => {
                  function make(f) {
                    return [n => {
                      let s = 0;
                      for (let i = 0; i < n; i++) s = f(s, i) | 0;
                      return s;
                    }, next => { f = next; }];
                  }
                  const add = (x, y) => x + y, sub = (x, y) => x - y;
                  const [sum, change] = make(add), [difference] = make(sub);
                  const log = [sum(262145), difference(1025)];
                  change((x, y) => x * 3 ^ y);
                  log.push(sum(1537));
                  change(new Proxy(sub, {apply(fn, self, args) {
                    log.push(args[1], self === undefined);
                    change(add);
                    return Reflect.apply(fn, self, args);
                  }}));
                  log.push(sum(3073));
                  change((x, y) => { if (y === 777) throw x; return x + y; });
                  try { sum(1801); } catch (e) { log.push(e); }
                  return log.join();
                })()
                """, """
                (() => {
                  function run(f, n, limit) {
                    let s = 1;
                    for (let i = n; i > limit; i--) s = (s + f(i * 3 - 1) * 2) | 0;
                    return s;
                  }
                  let calls = 0;
                  const log = [run(x => x ^ 1, 262145, 0), run(x => x < 42, 3073, 0),
                               run((x, y) => x + y, 3073, 0), run((x, y = ++calls) => x + y, 3073, 0)];
                  log.push(run(x => ({ valueOf() { calls++; return x; } }), 3073, 0), calls);
                  return log.join();
                })()
                """);
    }

    @Test
    public void testDirectCallRegisterMapping() {
        assertStringWithJavet("""
                (() => {
                  function run(f, n) {
                    let s = 1;
                    for (let i = 0; i < n; i++) s = ((s ^ 31) + f(i + 1, i - 2) * 3) | 0;
                    return s;
                  }
                  const first = x => x, second = (x, y) => y;
                  const combine = (x, y) => (y * 0.25 - x * 1.5) + (x & 7);
                  return [run(first, 262145), run(second, 1025), run(combine, 1025),
                          run(x => x * 2 + 5, 1025), run(first, 1025)].join();
                })()
                """, """
                (() => {
                  function run(f, s, n) {
                    for (let i = 0; i < n; i++) s = f(s, i + 1);
                    return s;
                  }
                  const identity = x => x;
                  return [Object.is(run(identity, -0, 262144), -0), run(identity, Infinity, 1024),
                          run((x, i) => i, 0, 1024), run((x, i) => x + i, NaN, 1024)].join();
                })()
                """, """
                (() => {
                  function run(f, n) {
                    let s = 0;
                    for (let i = 0; i < n; i++) s = f(s + 2, i * 5) | 0;
                    return s;
                  }
                  return [run(x => x, 262144), run((x, y) => y, 1024)].join();
                })()
                """);
    }

    @Test
    public void testFieldUpdateBatchAndInterrupt() {
        disableGeneratedCode();
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                ((o, n) => { for (let i = 0; i < n; ++i) o.step(i); return o.x; })
                """);
        JSObject object = (JSObject) context.eval("({x: 0, step(v) { this.x = (this.x + v) | 0; }})");
        JSBytecodeFunction step = (JSBytecodeFunction) object.get("step");
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, object, JSNumber.of(262144)), -131072);
        object.set("x", JSNumber.of(0));
        JSValue[] args = {object, JSNumber.of(1024)};
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, args), 523776);
        Bytecode code = loop.getBytecode();
        int jump = find(code, Opcode.GOTO);
        int header = jump + OpcodeCodes.SIZE_I32 + code.readI32(jump + 1);
        NumericLoop plan = loop.getTemplate().getCaches().sampleLoop(header, jump);
        assertThat(plan).isInstanceOf(NumericLoop.FieldUpdate.class);
        assertThat(plan.stackSpace).isEqualTo(3);
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        int depth = context.getMaxCallDepth();
        int interval = Interpreter.BACKWARD_JUMPS_PER_POLL;
        int charge = 1 + step.getBytecode().getLength() / Interpreter.CODE_BYTES_PER_COUNT;
        StackFrame frame = new StackFrame(loop, JSUndefined.INSTANCE, args, args.length, null, null, 0);
        frame.activate(virtualMachine, null, 0, 0, false);
        frame.locals[2] = JSNumber.of(0);
        try {
            object.set("x", JSNumber.of(1));
            virtualMachine.interruptCounter = interval * charge;
            assertThat(plan.execute(frame, 0)).isZero();
            virtualMachine.interruptCounter++;
            assertThat(plan.execute(frame, frame.stack().length - 2)).isZero();
            assertThat(plan.execute(frame, frame.stack().length - 3)).isEqualTo(interval);
            assertNumberValue(object.get("x"), 1 + interval * (interval - 1) / 2);
            assertNumberValue(frame.locals[2], interval);
            assertThat(virtualMachine.lastConstructorThisArg).isSameAs(object);
            assertThat(virtualMachine.interruptCounter).isOne();

            JSValue replacement = context.eval("(function (v) { this.x = this.x - v; })");
            object.set("step", replacement);
            virtualMachine.interruptCounter = 10000;
            // The new function has no property feedback, even though the receiver shape still matches.
            assertThat(plan.execute(frame, 0)).isEqualTo(-1);
            object.set("step", step);
            context.setMaxCallDepth(1);
            assertThat(plan.execute(frame, 0)).isEqualTo(-1);
            context.setMaxCallDepth(depth);
            assertThat(virtualMachine.interruptCounter).isEqualTo(10000);
            assertNumberValue(frame.locals[2], interval);
            assertNumberValue(object.get("x"), 1 + interval * (interval - 1) / 2);

            int entry = 1 + code.getLength() / Interpreter.CODE_BYTES_PER_COUNT;
            int completed = 3 * interval;
            object.set("x", JSNumber.of(0));
            pollLate(loop);
            virtualMachine.interruptCounter = entry + completed * (charge + 1) + charge;
            context.getRuntime().requestInterrupt();
            assertThatThrownBy(() -> loop.call(context, JSUndefined.INSTANCE, args))
                    .isInstanceOf(JSTerminationException.class);
            context.getRuntime().clearInterrupt();
            assertThat(virtualMachine.valueStack.getStackTop()).isZero();
            assertNumberValue(object.get("x"), completed * (completed - 1) / 2);

            // Refill both read caches for the frozen layout. Only the final store should miss.
            assertThat(object.freeze()).isTrue();
            assertThat(loop.getTemplate().caches.findFieldReadCache(code.readI32(find(code, Opcode.GET_FIELD2) + 1))
                    .recordGet(context, object)).isSameAs(step);
            int field = step.getTemplate().caches.getFieldReduction().atom();
            assertThat(step.getTemplate().caches.findFieldReadCache(field).recordGet(context, object))
                    .isSameAs(object.get("x"));
            virtualMachine.lastConstructorThisArg = JSUndefined.INSTANCE;
            virtualMachine.interruptCounter = 10000;
            assertThat(plan.execute(frame, 0)).isEqualTo(-1);
            assertThat(virtualMachine.interruptCounter).isEqualTo(10000);
            assertThat(virtualMachine.lastConstructorThisArg).isSameAs(JSUndefined.INSTANCE);
            assertNumberValue(frame.locals[2], interval);
            assertNumberValue(object.get("x"), completed * (completed - 1) / 2);
        } finally {
            context.getRuntime().clearInterrupt();
            context.setMaxCallDepth(depth);
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testFieldUpdateClosuresAndNumbers() {
        assertStringWithJavet("""
                (() => {
                  function make(o) {
                    return n => { for (let i = 0; i < n; i++) o.step(i); return o.x; };
                  }
                  const a = {x: 2147483640.5, step(v) { this.x = (this.x + v) | 0; }};
                  const b = {x: 0.25, step(v) { this.x = this.x - v; }};
                  const first = make(a), second = make(b);
                  const log = [first(262147), second(1301)];
                  a.step = b.step;
                  log.push(first(1019), second(2222));
                  return log.join();
                })()
                """, """
                (() => {
                  class Counter { step(v) { this.x = this.x ^ v; } }
                  const o = new Counter();
                  o.x = -123;
                  function run(n, end) {
                    for (let i = n; i >= end; --i) o.step((i + 3) * 2);
                    return o.x;
                  }
                  const a = run(262144, 0);
                  Counter.prototype.step = function (v) { this.x = this.x + v; };
                  return [a, run(1601, 0)].join();
                })()
                """);
    }

    @Test
    public void testFieldUpdateFallbacks() {
        assertStringWithJavet("""
                (() => {
                  const o = {x: 0, step(v) { this.x = this.x + v; }};
                  function run(n) { for (let i = 0; i < n; ++i) o.step(i); }
                  run(262144);
                  let x = 0, gets = 0, sets = 0;
                  Object.defineProperty(o, 'x', {
                    get() { ++gets; return x; },
                    set(v) { ++sets; x = v; }
                  });
                  run(2049);
                  return [x, gets, sets].join();
                })()
                """, """
                (() => {
                  const o = {x: 1, step(v) { this.x = this.x + v; }};
                  function run(n) { for (let i = 0; i < n; ++i) o.step(i); }
                  run(262144);
                  o.x = '';
                  run(1025);
                  return o.x;
                })()
                """);
        JSBytecodeFunction otherField = (JSBytecodeFunction) context.eval("(function (v) { this.y = this.x + v; })");
        assertThat(otherField.getTemplate().caches.getFieldReduction()).isNull();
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
        disableGeneratedCode();
        JSObject fixture = (JSObject) context.eval("""
                function sum(a) {
                  let s = 0;
                  for (const v of a) s = (s + v) | 0;
                  return s;
                }
                ({sum, numbers: Array(1024).fill(2), strings: Array(600).fill("0"),
                  steps: {[Symbol.iterator]: () => ({i: 0, next() { return {done: this.i++ === 600, value: 1}; }})}})
                """);
        JSBytecodeFunction sum = (JSBytecodeFunction) fixture.get("sum");
        Bytecode code = sum.getBytecode();
        FunctionCaches caches = sum.getTemplate().getCaches();
        int header = find(code, Opcode.FOR_OF_NEXT);
        int jump = find(code, Opcode.GOTO);
        assertNumberValue(sum.call(context, JSUndefined.INSTANCE, fixture.get("numbers")), 2048);
        // Exhaustion on a batch boundary leaves the plan warm, and a value that is not a number leaves the loop to the
        // plan for any values. An iterator that only a call can step defers both.
        assertThat(caches.sampleLoop(header, jump)).isInstanceOf(NumericLoop.ForOf.class);
        assertNumberValue(sum.call(context, JSUndefined.INSTANCE, fixture.get("strings")), 0);
        assertThat(caches.sampleLoop(header, jump)).isInstanceOf(NumericLoop.ForOf.class);
        assertNumberValue(sum.call(context, JSUndefined.INSTANCE, fixture.get("steps")), 600);
        assertThat(caches.sampleLoop(header, jump)).isNull();
        assertNumberValue(sum.call(context, JSUndefined.INSTANCE, fixture.get("numbers")), 2048);
    }

    @Test
    public void testForOfInterruptBudget() {
        disableGeneratedCode();
        JSObject fixture = (JSObject) context.eval("""
                function sum(a) {
                  let s = 0;
                  for (const x of a) s = s + x;
                  return s;
                }
                ({sum, empty: [], values: Array(1301).fill(1), it: Array.from({length: 1301}, (_, i) => i).values()})
                """);
        JSBytecodeFunction sum = (JSBytecodeFunction) fixture.get("sum");
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        try {
            int interval = Interpreter.BACKWARD_JUMPS_PER_POLL;
            virtualMachine.interruptCounter = 10000;
            assertNumberValue(sum.call(context, JSUndefined.INSTANCE, fixture.get("empty")), 0);
            int fixed = 10000 - virtualMachine.interruptCounter;
            // Each element owes one FOR_OF_NEXT. Each full interval also owes the backward jumps.
            virtualMachine.interruptCounter = fixed + 1301 + 1301 / interval * interval + 1;
            assertNumberValue(sum.call(context, JSUndefined.INSTANCE, fixture.get("values")), 1301);
            assertThat(virtualMachine.interruptCounter).isEqualTo(1);
            JSIterator iterator = (JSIterator) fixture.get("it");
            pollLate(sum);
            // Arm the interrupt after the native iterator factory's entry check, just before the first step.
            iterator.set(JSPropertyKey.SYMBOL_ITERATOR,
                    new JSNativeFunction(context, "values", 0, (context, self, args) -> {
                        virtualMachine.interruptCounter = 6 * interval;
                        context.getRuntime().requestInterrupt();
                        return iterator;
                    }));
            assertThatThrownBy(() -> sum.call(context, JSUndefined.INSTANCE, iterator))
                    .isInstanceOf(JSTerminationException.class);
            context.getRuntime().clearInterrupt();
            assertThat(virtualMachine.valueStack.getStackTop()).isZero();
            assertNumberValue((JSNumber) iterator.stepValue(), 3 * interval);
        } finally {
            context.getRuntime().clearInterrupt();
            virtualMachine.interruptCounter = saved;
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
    public void testForwardedCallBatchGuards() {
        disableGeneratedCode();
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                ((f, n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) s = f.forward(null, s, i) | 0;
                  return s;
                })
                """);
        JSBytecodeFunction add = (JSBytecodeFunction) context.eval("'use strict'; (function (a, b) { return a + b; })");
        JSValue intrinsic = add.get("call");
        add.set("forward", intrinsic);
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, add, JSNumber.of(262144)), -131072);
        Bytecode code = loop.getBytecode();
        int jump = find(code, Opcode.GOTO);
        int header = jump + OpcodeCodes.SIZE_I32 + code.readI32(jump + 1);
        NumericLoop plan = loop.getTemplate().getCaches().sampleLoop(header, jump);
        assertThat(plan).isInstanceOf(NumericLoop.ForwardedCall.class);
        assertThat(plan.stackSpace).isEqualTo(5);
        assertThat(plan.handlerCost).isOne();
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        int interval = Interpreter.BACKWARD_JUMPS_PER_POLL;
        int cost = interval * (2 + add.getBytecode().getLength() / Interpreter.CODE_BYTES_PER_COUNT);
        JSValue[] args = {add, JSNumber.of(1024)};
        StackFrame frame = new StackFrame(loop, JSUndefined.INSTANCE, args, args.length, null, null, 0);
        frame.activate(virtualMachine, null, 0, 0, false);
        frame.locals[2] = JSNumber.of(0);
        frame.locals[3] = JSNumber.of(0);
        try {
            virtualMachine.interruptCounter = cost;
            assertThat(plan.execute(frame, 0)).isZero();
            virtualMachine.interruptCounter++;
            assertThat(plan.execute(frame, frame.stack().length - 4)).isZero();
            context.getRuntime().requestInterrupt();
            assertThatThrownBy(() -> plan.execute(frame, 0)).isInstanceOf(JSTerminationException.class);
            context.getRuntime().clearInterrupt();
            assertThat(virtualMachine.interruptCounter).isEqualTo(cost);
            assertNumberValue(frame.locals[2], 0);
            assertNumberValue(frame.locals[3], 0);
            virtualMachine.interruptCounter++;
            assertThat(plan.execute(frame, frame.stack().length - 5)).isEqualTo(interval);
            assertThat(virtualMachine.interruptCounter).isOne();
            assertThat(virtualMachine.lastConstructorThisArg).isSameAs(JSNull.INSTANCE);
            assertNumberValue(frame.locals[2], interval * (interval - 1) / 2);
            assertNumberValue(frame.locals[3], interval);

            try (JSContext foreign = context.getRuntime().createContext()) {
                add.set("forward", foreign.eval("Function.prototype.call"));
                virtualMachine.interruptCounter = 10000;
                assertThat(plan.execute(frame, 0)).isEqualTo(-1);
                add.set("forward", intrinsic);
                add.setClassConstructor(true);
                assertThat(plan.execute(frame, 0)).isEqualTo(-1);
                assertThat(virtualMachine.interruptCounter).isEqualTo(10000);
                assertNumberValue(frame.locals[3], interval);
            }
        } finally {
            context.getRuntime().clearInterrupt();
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testForwardedCallLookupAndFallback() {
        assertStringWithJavet("""
                function run(f, n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) s = f.call(null, s, i) | 0;
                  return s;
                }
                const add = (a, b) => a + b;
                const log = [run(add, 262144), run((a, b) => a - b, 4097)];
                add.call = (receiver, a, b) => a + 1;
                log.push(run(add, 4097));
                add.call = Function.prototype.call;
                log.push(run(add, 4097));
                let gets = 0;
                Object.defineProperty(add, 'call', {get() {
                  gets++;
                  return gets % 2 ? Function.prototype.call : (receiver, a, b) => a - b;
                }});
                log.push(run(add, 4097), gets);
                let calls = 0;
                const proxy = new Proxy(add, {apply(t, self, args) { calls++; return t(...args); }});
                log.push(run(proxy, 4097), calls, gets);
                log.push(run(function(a, b) { 'use strict'; return this === null ? a + 2 : 0; }, 4097));
                log.join()
                """);
    }

    @Test
    public void testForwardedCallReceiverLookup() {
        assertStringWithJavet("""
                function run(f, n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) s = f.call(receiver, s, i) | 0;
                  return s;
                }
                const add = (a, b) => a + b;
                globalThis.receiver = undefined;
                const log = [run(add, 262144)];
                let gets = 0;
                Object.defineProperty(globalThis, 'receiver', { configurable: true, get() {
                  gets++;
                  if (gets === 513) add.call = () => -1;
                  return null;
                }});
                log.push(run(add, 4097), gets);
                delete globalThis.receiver;
                log.join()
                """, """
                function run(f, undefined, n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) s = f.call(undefined, s, i) | 0;
                  return s;
                }
                const read = function(a, b) { return a + this.offset; };
                [run((a, b) => a + b, undefined, 4097), run(read, {offset: 3}, 4097)].join()
                """);
    }

    @Test
    public void testForwardedCallRegisterMapping() {
        assertStringWithJavet("""
                function make(f) {
                  return n => {
                    let s = 0;
                    for (let i = 0; i < n; i++) s = s + f.call(null, (i + 1) * 2, i - 3) * 3;
                    return s;
                  };
                }
                const a = make((x, y) => x - y), b = make(x => x);
                const c = make((x, y) => y);
                [a(262144), b(4097), c(4097), a(4097)].join()
                """, """
                function run(f, x, n) {
                  let s = 0;
                  for (let i = n; i > 0; i--) s += f.call(undefined, x);
                  return s;
                }
                const twice = x => x * 2;
                let conversions = 0;
                const obj = {valueOf() { conversions++; return 3; }};
                [run(twice, 1.5, 262144), run(twice, obj, 4097), conversions,
                 run((x, y) => x + y, 4, 4097), run(twice, -2, 4097)].join()
                """);
    }

    @Test
    public void testForwardedReadBatchGuards() {
        disableGeneratedCode();
        JSObject fixture = (JSObject) context.eval("""
                (() => {
                  const getters = [1, 2].map(x => ({x, get value() { return this.x; }}));
                  const proxies = [1, 2].map(value =>
                    new Proxy({value}, {get(target, key) { return target[key]; }}));
                  function sum(a, n) {
                    let s = 0;
                    for (let i = 0; i < n; ++i) s = (s + a[i & 1].value) | 0;
                    return s;
                  }
                  return {getters, proxies, sum, other(target, key) { return 7; }};
                })()
                """);
        JSBytecodeFunction loop = (JSBytecodeFunction) fixture.get("sum");
        JSArray getters = (JSArray) fixture.get("getters");
        JSArray proxies = (JSArray) fixture.get("proxies");
        JSProxy second = (JSProxy) proxies.get(1);
        // Warm the ordinary call profile and end on a one-element batch.
        JSValue[] args = {proxies, JSNumber.of(262145)};
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, args), 393217);
        Bytecode code = loop.getBytecode();
        int jump = find(code, Opcode.GOTO);
        int header = jump + OpcodeCodes.SIZE_I32 + code.readI32(jump + 1);
        NumericLoop plan = loop.getTemplate().getCaches().sampleLoop(header, jump);
        assertThat(plan).isInstanceOf(NumericLoop.Forwarding.class);
        VirtualMachine virtualMachine = context.getVirtualMachine();
        StackFrame frame = new StackFrame(loop, JSUndefined.INSTANCE, args, args.length, null, null, 0);
        frame.activate(virtualMachine, null, 0, 0, false);
        frame.locals[2] = JSNumber.of(0);
        frame.locals[3] = JSNumber.of(0);
        int saved = virtualMachine.interruptCounter;
        int depth = context.getMaxCallDepth();
        int interval = Interpreter.BACKWARD_JUMPS_PER_POLL;
        try {
            NumericLoop cold = NumericLoopDecoder.decode(code, header, jump, frame.caches);
            assertThat(cold).isInstanceOf(NumericLoop.Forwarding.class);
            virtualMachine.interruptCounter = 10000;
            assertThat(cold.execute(frame, 0)).isZero();
            assertThat(virtualMachine.interruptCounter).isEqualTo(10000);

            // GET_FIELD, the trap's entry charge and GET_ARRAY_EL in the trap.
            virtualMachine.interruptCounter = (plan.handlerCost + 5) * interval;
            assertThat(plan.execute(frame, 0)).isZero();
            virtualMachine.interruptCounter++;
            assertThat(plan.execute(frame, frame.stack().length - plan.stackSpace - 1)).isZero();
            assertThat(plan.execute(frame, 0)).isEqualTo(interval);
            assertNumberValue(frame.locals[2], interval * 1.5);
            assertNumberValue(frame.locals[3], interval);
            assertThat(virtualMachine.lastConstructorThisArg).isSameAs(second.getHandler());
            assertThat(virtualMachine.interruptCounter).isOne();

            virtualMachine.interruptCounter = 10000;
            virtualMachine.lastConstructorThisArg = JSUndefined.INSTANCE;
            context.setMaxCallDepth(1);
            assertThat(plan.execute(frame, 0)).isEqualTo(-1);
            context.setMaxCallDepth(depth);
            JSValue original = second.getHandler().get("get");
            second.getHandler().set("get", fixture.get("other"));
            assertThat(plan.execute(frame, 0)).isEqualTo(-1);
            second.getHandler().set("get", original);
            second.revoke();
            assertThat(plan.execute(frame, 0)).isEqualTo(-1);
            assertThat(virtualMachine.interruptCounter).isEqualTo(10000);
            assertThat(virtualMachine.lastConstructorThisArg).isSameAs(JSUndefined.INSTANCE);
            assertNumberValue(frame.locals[2], interval * 1.5);
            assertNumberValue(frame.locals[3], interval);

            // The same loop can switch to a getter. Its inner GET_FIELD must hit the live data cache.
            assertNumberValue(loop.call(context, JSUndefined.INSTANCE, getters, JSNumber.of(2048)), 3072);
            frame.locals[0] = getters;
            virtualMachine.interruptCounter = (plan.handlerCost + 3) * interval + 1;
            assertThat(plan.execute(frame, 0)).isEqualTo(interval);
            assertThat(virtualMachine.interruptCounter).isOne();
            assertThat(virtualMachine.lastConstructorThisArg).isSameAs(getters.get(1));
            ((JSObject) getters.get(1)).set("x", new JSString("3"));
            virtualMachine.interruptCounter = 10000;
            assertThat(plan.execute(frame, 0)).isEqualTo(-1);
            assertNumberValue(frame.locals[2], interval * 3);
            assertNumberValue(frame.locals[3], interval * 2);
            assertThat(virtualMachine.interruptCounter).isEqualTo(10000);

            // Once the outer cache learns a data property, use its regular read without a call charge.
            JSArray data = (JSArray) context.eval("[{value: 4}, {value: 8}]");
            pollLate(loop);
            virtualMachine.interruptCounter = 60000;
            assertNumberValue(loop.call(context, JSUndefined.INSTANCE, data, JSNumber.of(2048)), 12288);
            // After 16 misses the cache retries every 64 reads. The short final proxy batch advanced that
            // schedule by one, leaving 14 more GET_FIELD polls before the first successful retry.
            int entry = 1 + code.getLength() / Interpreter.CODE_BYTES_PER_COUNT;
            assertThat(60000 - virtualMachine.interruptCounter).isEqualTo(entry + 2048 * (plan.handlerCost + 1) + 14);
            frame.locals[0] = data;
            virtualMachine.interruptCounter = plan.handlerCost * interval + 1;
            assertThat(plan.execute(frame, 0)).isEqualTo(interval);
            assertThat(virtualMachine.interruptCounter).isOne();
            assertNumberValue(frame.locals[2], interval * 9);
            assertNumberValue(frame.locals[3], interval * 3);

            // An early switch to ordinary data must not wait for the implicit call profile to warm up.
            virtualMachine.interruptCounter = cold.handlerCost * interval + 1;
            assertThat(cold.execute(frame, 0)).isEqualTo(interval);
            assertThat(virtualMachine.interruptCounter).isOne();
            assertNumberValue(frame.locals[2], interval * 15);
            assertNumberValue(frame.locals[3], interval * 4);
        } finally {
            context.setMaxCallDepth(depth);
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testForwardedReadFallback() {
        assertStringWithJavet("""
                (() => {
                  let calls = 0;
                  const targets = [{value: 1}, {value: 2}];
                  const handlers = targets.map(() => ({get(t, k) { return t[k]; }}));
                  const items = targets.map((t, i) => new Proxy(t, handlers[i]));
                  function sum(n) {
                    let s = 0;
                    for (let i = n, end = 0; i > end; --i) s = s + 2 * items[(i ^ 1) & 1].value;
                    return s;
                  }
                  const log = [sum(262145)];
                  targets[1].value = 7;
                  log.push(sum(4097));
                  const get = handlers[1].get;
                  Object.defineProperty(handlers[1], 'get', {get() { calls++; return get; }});
                  log.push(sum(4097), calls);
                  Object.defineProperty(targets[0], 'value', {get() { calls++; return 3; }});
                  log.push(sum(4097), calls);
                  items[1] = new Proxy(Object.freeze({value: 4}), {get() { calls++; return 5; }});
                  try { sum(4097); } catch (e) { log.push(e.name, calls); }
                  return log.join();
                })()
                """, """
                (() => {
                  let calls = 0;
                  const items = [1, 2].map(x => ({x, y: 7, get value() { return this.x; }}));
                  function sum() {
                    let s = 0;
                    for (let i = 0, n = 262145; i < n; ++i) s = s + items[i & 1].value;
                    return s;
                  }
                  const log = [sum()];
                  Object.defineProperty(items[1], 'value', {get() { return this.y; }});
                  log.push(sum());
                  Object.defineProperty(items[0], 'x', {get() { calls++; return 5; }});
                  log.push(sum(), calls);
                  items[1] = new Proxy({value: 2}, {get(t, k) { throw 'stop'; }});
                  try { sum(); } catch (e) { log.push(e, calls); }
                  return log.join();
                })()
                """);
    }

    @Test
    public void testGuardedStoresRebindAfterBranch() {
        assertStringWithJavet("""
                function run(n) {
                  const a = [], b = new Set();
                  let target = a;
                  a.put = Array.prototype.push;
                  b.put = Set.prototype.add;
                  for (let i = 0; i < n; i++) {
                    if ((i & 511) === 0) target = target === a ? b : a;
                    target.put(i * 2);
                  }
                  return [a.length, a[0], a[a.length - 1], b.size, b.has(4096)].join();
                }
                [run(4097), run(5000)].join()
                """, """
                function run(n) {
                  const a = [];
                  let calls = 0;
                  for (let i = 0; i < n; i++) {
                    if ((i ^ 1536) === 0) a.push = function(v) { calls++; this[0] = v; };
                    a.push(i);
                  }
                  return [a.length, a[0], a[1535], calls].join();
                }
                run(4096)
                """);
    }

    @Test
    public void testGuardedStoresResumeAfterOneIteration() {
        disableGeneratedCode();
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                ((m, n) => {
                  for (let i = 0; i < n; i++) {
                    if ((i & 511) === 0) m.clear();
                    m.set(i, i + 1);
                  }
                  return m.size;
                })
                """);
        JSMap map = (JSMap) context.eval("new Map()");
        JSValue[] args = {map, JSNumber.of(2049)};
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, args), 1);
        Bytecode code = loop.getBytecode();
        int jump = find(code, Opcode.GOTO);
        int header = jump + OpcodeCodes.SIZE_I32 + code.readI32(jump + 1);
        NumericLoop plan = loop.getTemplate().caches.sampleLoop(header, jump);
        assertThat(plan).isInstanceOf(NumericLoop.MethodCalls.class);
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        int interval = Interpreter.BACKWARD_JUMPS_PER_POLL;
        StackFrame frame = new StackFrame(loop, JSUndefined.INSTANCE, args, args.length, null, null, 0);
        frame.activate(virtualMachine, null, 0, 0, false);
        frame.locals[2] = JSNumber.of(512 - interval);
        try {
            virtualMachine.interruptCounter = 10000;
            assertThat(plan.execute(frame, 0)).isEqualTo(interval);
            assertNumberValue(frame.locals[2], 512);
            int budget = virtualMachine.interruptCounter;
            // The guard fails on the first step of a batch. Only the next jump needs ordinary dispatch.
            assertThat(plan.execute(frame, 0)).isEqualTo(interval - 1);
            assertThat(virtualMachine.interruptCounter).isEqualTo(budget);
            assertNumberValue(frame.locals[2], 512);
            assertThat(Byte.toUnsignedInt(frame.unspentJumps)).isEqualTo(interval - 1);
            // Model the next back edge. A second miss without progress must back off.
            virtualMachine.interruptCounter -= interval;
            assertThat(plan.execute(frame, 0)).isZero();
            assertThat(frame.unspentJumps).isZero();
            assertThat(virtualMachine.interruptCounter).isEqualTo(budget - 1);
            frame.locals[2] = JSNumber.of(400);
            assertThat(plan.execute(frame, 0)).isEqualTo(interval - 1);
            assertNumberValue(frame.locals[2], 512);
            assertThat(Byte.toUnsignedInt(frame.unspentJumps)).isEqualTo(interval - 1 - 112);
            assertThat(virtualMachine.interruptCounter).isEqualTo(budget - 1 - 112 * plan.handlerCost);
        } finally {
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testIndependentOperandsAndSharedInputs() {
        assertStringWithJavet("""
                function run(s, n) {
                  for (let i = 0; i < n; ++i) s = (((s + 1) * 3) - (i ^ 7)) | 0;
                  return s;
                }
                [run(0, 4097), run(0x7fffffff, 1537)].join()
                """, """
                function run(s, n) {
                  for (let i = 0; i < n; ++i) s = (s * 0.125) - (i * 0.25);
                  return s;
                }
                [run(-0, 3001), run(Infinity, 1234), run(NaN, 2048)].join()
                """, """
                function run(f, s, n) {
                  for (let i = 0; i < n; ++i) s = f(s + 1, i) | 0;
                  return s;
                }
                [run((x, y) => x - (x * y), 5, 262145), run((x, y) => x - (y * x), 9, 2049)].join()
                """);
    }

    @Test
    public void testIndexedFieldWriteBatchAndInterrupt() {
        disableGeneratedCode();
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                ((a, n) => { for (let i = 0; i < n; i++) a[i].x = i; })
                """);
        warmFieldWrite(loop, JSNumber.of(0));
        Bytecode code = loop.getBytecode();
        int jump = find(code, Opcode.GOTO);
        int header = jump + OpcodeCodes.SIZE_I32 + code.readI32(jump + 1);
        JSArray array = (JSArray) context.eval("Array.from({length: 1200}, () => ({x: -1}))");
        JSValue[] args = {array, JSNumber.of(1200)};
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        int interval = Interpreter.BACKWARD_JUMPS_PER_POLL;
        int first = 3 * interval;
        try {
            pollLate(loop);
            // A dense read and a backward jump per write, including the decoded batches.
            virtualMachine.interruptCounter = 1 + code.getLength() / Interpreter.CODE_BYTES_PER_COUNT + 2 * first;
            context.getRuntime().requestInterrupt();
            assertThatThrownBy(() -> loop.call(context, JSUndefined.INSTANCE, args))
                    .isInstanceOf(JSTerminationException.class);
            context.getRuntime().clearInterrupt();
            assertThat(virtualMachine.valueStack.getStackTop()).isZero();
            assertNumberValue(((JSObject) array.get(first - 1)).get("x"), first - 1);
            assertNumberValue(((JSObject) array.get(first)).get("x"), -1);

            NumericLoop plan = loop.getTemplate().getCaches().sampleLoop(header, jump);
            assertThat(plan).isInstanceOf(NumericLoop.IndexedFieldWrite.class);
            assertThat(plan.handlerCost).isOne();
            assertThat(plan.stackSpace).isEqualTo(3);
            StackFrame frame = new StackFrame(loop, JSUndefined.INSTANCE, args, args.length, null, null, 0);
            frame.activate(virtualMachine, null, 0, 0, false);
            frame.locals[2] = JSNumber.of(first);
            int stop = first + 19;
            assertThat(((JSObject) array.get(stop)).freeze()).isTrue();
            virtualMachine.interruptCounter = interval;
            assertThat(plan.execute(frame, 0)).isZero();
            virtualMachine.interruptCounter++;
            assertThat(plan.execute(frame, frame.stack().length - 2)).isZero();
            assertNumberValue(((JSObject) array.get(first)).get("x"), -1);
            assertThat(plan.execute(frame, frame.stack().length - 3)).isEqualTo(19);
            assertNumberValue(((JSObject) array.get(stop - 1)).get("x"), stop - 1);
            assertNumberValue(((JSObject) array.get(stop)).get("x"), -1);
            assertNumberValue(((JSObject) array.get(stop + 1)).get("x"), -1);
            assertNumberValue(frame.locals[2], stop);
            assertThat(virtualMachine.interruptCounter).isEqualTo(interval + 1 - 19);
            virtualMachine.interruptCounter = interval + 1;
            assertThat(plan.execute(frame, 0)).isEqualTo(-1);
            assertThat(virtualMachine.interruptCounter).isEqualTo(interval + 1);
        } finally {
            context.getRuntime().clearInterrupt();
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testIndexedFieldWriteFallback() {
        assertStringWithJavet("""
                (() => {
                  const make = () => Array.from({length: 1200}, () => ({x: -1}));
                  const a = make(), b = make(), log = [];
                  let target = new Array(1024).fill({x: -1});
                  function write(n) {
                    for (let i = 0; i < n; ++i) target[i].x = 2 * i + 1;
                  }
                  for (let run = 0; run < 1100; ++run) write(1024);
                  target = a;
                  a[613] = {set x(v) {
                    log.push(v, a[612].x, a[614].x);
                    a[600].x = -2;
                    target = b;
                  }};
                  // Put each miss in a different batch so each one leaves decoded execution.
                  delete b[809];
                  Object.setPrototypeOf(b, {get 809() {
                    log.push(b[808].x, b[810].x);
                    return b[0];
                  }});
                  b[1051] = new Proxy({}, {set(o, k, v) { log.push(k, v); return true; }});
                  write(1200);
                  return [...log, a[600].x, a[614].x, b[0].x, b[613].x, b[614].x, b[1199].x].join();
                })()
                """, """
                (() => {
                  function write(a, n) {
                    'use strict';
                    try { for (let i = 0; i < n; ++i) a[i].x = i; }
                    catch (e) { return e.name; }
                  }
                  const warmup = new Array(1024).fill({x: -1});
                  for (let run = 0; run < 1100; ++run) write(warmup, 1024);
                  const a = Array.from({length: 1200}, () => ({x: -1}));
                  Object.freeze(a[681]);
                  return [write(a, 1200), a[680].x, a[681].x, a[682].x].join();
                })()
                """);
    }

    @Test
    public void testIndexedFieldWriteNumbersAndClosures() {
        assertStringWithJavet("""
                (() => {
                  function make(a) {
                    return (n, end, scale) => {
                      for (let i = n; i >= end; --i) a[(i * 3) & 7].y = i * scale;
                      return a.map(o => Object.is(o.y, -0) ? '-0' : String(o.y)).join();
                    };
                  }
                  const a = Array.from({length: 8}, () => ({y: 0}));
                  const b = a.map(() => ({x: 1, y: 2}));
                  const f = make(a), g = make(b);
                  return [f(1100000, 0, 1.5), g(1500, 0, -0), a[2].y, f(1300, 0, NaN), g(1500, 0, '3')].join('|');
                })()
                """);
    }

    @Test
    public void testIndexedFieldWriteReusesInvariantNumbers() {
        disableGeneratedCode();
        JSArray array = (JSArray) context.eval("Array.from({length: 1200}, () => ({x: 0}))");
        JSNumber value = new JSNumber(1.5);
        for (String expression : new String[]{"v", "1.5", "5000"}) {
            JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                    ((a, n, v) => { for (let i = 0; i < n; ++i) a[i].x = %s; })
                    """.formatted(expression));
            warmFieldWrite(loop, value);
            VirtualMachine virtualMachine = context.getVirtualMachine();
            int saved = virtualMachine.interruptCounter;
            try {
                virtualMachine.interruptCounter = VirtualMachine.INTERRUPT_CHECK_INTERVAL;
                loop.call(context, JSUndefined.INSTANCE, array, JSNumber.of(1200), value);
            } finally {
                virtualMachine.interruptCounter = saved;
            }
            Bytecode code = loop.getBytecode();
            int jump = find(code, Opcode.GOTO);
            int header = jump + OpcodeCodes.SIZE_I32 + code.readI32(jump + 1);
            assertThat(loop.getTemplate().getCaches().sampleLoop(header, jump))
                    .isInstanceOf(NumericLoop.IndexedFieldWrite.class);
            JSValue stored = ((JSObject) array.get(600)).get("x");
            assertNumberValue(stored, expression.equals("5000") ? 5000 : 1.5);
            assertThat(((JSObject) array.get(900)).get("x")).isSameAs(stored);
            if (expression.equals("v")) {
                assertThat(stored).isSameAs(value);
            }
        }
    }

    @Test
    public void testIndexedMethodBatchGuards() {
        disableGeneratedCode();
        JSObject fixture = (JSObject) context.eval("""
                (() => {
                  const base = {read() { return this.x; }};
                  const proto = Object.create(Object.create(base));
                  const items = [1, 2].map(x => Object.assign(Object.create(proto), {x, y: 3}));
                  function sum(a, n) {
                    let s = 0;
                    for (let i = 0; i < n; ++i) s = (s + a[i & 1].read()) | 0;
                    return s;
                  }
                  return {items, base, sum, product() { return this.x * this.y; }};
                })()
                """);
        JSBytecodeFunction loop = (JSBytecodeFunction) fixture.get("sum");
        JSObject base = (JSObject) fixture.get("base");
        JSArray items = (JSArray) fixture.get("items");
        JSValue[] args = {items, JSNumber.of(1024)};
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, args), 1536);
        Bytecode code = loop.getBytecode();
        int jump = find(code, Opcode.GOTO);
        int header = jump + OpcodeCodes.SIZE_I32 + code.readI32(jump + 1);
        NumericLoop plan = loop.getTemplate().getCaches().sampleLoop(header, jump);
        assertThat(plan).isInstanceOf(NumericLoop.IndexedMethod.class);
        assertThat(plan.stackSpace).isEqualTo(4);
        VirtualMachine virtualMachine = context.getVirtualMachine();
        StackFrame frame = new StackFrame(loop, JSUndefined.INSTANCE, args, args.length, null, null, 0);
        frame.activate(virtualMachine, null, 0, 0, false);
        frame.locals[2] = JSNumber.of(0);
        frame.locals[3] = JSNumber.of(0);
        int saved = virtualMachine.interruptCounter;
        int depth = context.getMaxCallDepth();
        int interval = Interpreter.BACKWARD_JUMPS_PER_POLL;
        try {
            // GET_ARRAY_EL and the entry charge of a seven-byte method. CALL_METHOD runs inline.
            virtualMachine.interruptCounter = 3 * interval;
            assertThat(plan.execute(frame, 0)).isZero();
            virtualMachine.interruptCounter++;
            assertThat(plan.execute(frame, frame.stack().length - 3)).isZero();
            assertThat(plan.execute(frame, frame.stack().length - 4)).isEqualTo(interval);
            assertNumberValue(frame.locals[2], interval / 2 * 3);
            assertNumberValue(frame.locals[3], interval);
            assertThat(virtualMachine.lastConstructorThisArg).isSameAs(items.get(1));
            assertThat(virtualMachine.interruptCounter).isEqualTo(1);

            base.set("read", fixture.get("product"));
            virtualMachine.interruptCounter = 10000;
            assertThat(plan.execute(frame, 0)).isEqualTo(-1);
            assertNumberValue(loop.call(context, JSUndefined.INSTANCE, args), 4608);
            virtualMachine.interruptCounter = 5 * interval + 1;
            assertThat(plan.execute(frame, 0)).isEqualTo(interval);
            assertThat(virtualMachine.interruptCounter).isEqualTo(1);
            assertNumberValue(frame.locals[2], interval / 2 * 12);
            assertNumberValue(frame.locals[3], 2 * interval);

            virtualMachine.interruptCounter = 10000;
            context.setMaxCallDepth(1);
            assertThat(plan.execute(frame, 0)).isEqualTo(-1);
            context.setMaxCallDepth(depth);
            JSObject second = (JSObject) items.get(1);
            second.set("y", new JSString("4"));
            virtualMachine.lastConstructorThisArg = JSUndefined.INSTANCE;
            assertThat(plan.execute(frame, 0)).isEqualTo(-1);
            assertThat(virtualMachine.lastConstructorThisArg).isSameAs(JSUndefined.INSTANCE);
            assertNumberValue(frame.locals[2], interval / 2 * 12);
            assertNumberValue(frame.locals[3], 2 * interval);
            assertThat(virtualMachine.interruptCounter).isEqualTo(10000);
        } finally {
            context.setMaxCallDepth(depth);
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testIndexedMethodFallback() {
        assertStringWithJavet("""
                (() => {
                  const objects = [
                    {x: 1, y: 7, read() { return this.x; }},
                    {x: 2, y: 8, read() { return this.y; }}
                  ];
                  function sum(n) {
                    let s = 0;
                    for (let i = 0; i < n; ++i) s += objects[i & 1].read();
                    return s;
                  }
                  const log = [sum(4096)];
                  objects[0].read = objects[1].read;
                  log.push(sum(4097));
                  return log.join();
                })()
                """, """
                (() => {
                  const base = {read() { return this.x; }};
                  const items = [1, 2].map(x => Object.assign(Object.create(base), {x}));
                  function sum(n) {
                    let s = 0;
                    for (let i = 0; i < n; ++i) s = s + items[i & 1].read();
                    return s;
                  }
                  const log = [sum(4096)];
                  Object.setPrototypeOf(items[1], {read() { return 7; }});
                  log.push(sum(4097));
                  Object.setPrototypeOf(items[1], base);
                  items[1].x = 5;
                  log.push(sum(4097));
                  base.x = 9;
                  items[0] = Object.create(base);
                  items[1] = Object.create(base);
                  log.push(sum(4097));
                  base.x = 3;
                  log.push(sum(4097));
                  return log.join();
                })()
                """, """
                (() => {
                  const base = {read() { return this.x; }}, middle = Object.create(base);
                  const a = Array.from({length: 1301}, (_, x) => Object.assign(Object.create(middle), {x}));
                  const log = [];
                  function run(n) {
                    let s = 0;
                    try {
                      for (let i = 0; i < n; i++) s = (s + a[i].read()) | 0;
                    } catch (e) { log.push(String(e)); }
                    return s;
                  }
                  log.push(run(a.length));
                  Object.setPrototypeOf(a[615], {read() { log.push("other"); return -1; }});
                  a[660].read = function() { log.push("own"); return 0; };
                  a[700] = new Proxy(a[700], {get(t, k) { log.push(k); return t[k]; }});
                  Object.defineProperty(a[751], "x", {get() { log.push("x"); return ++a[752].x; }});
                  a[920].x = {valueOf() { log.push("convert"); return 7; }};
                  Object.defineProperty(a[980], "read", {get() { throw "stop"; }});
                  log.push(run(a.length), a[752].x);
                  return log.join();
                })()
                """, """
                (() => {
                  const base = {m() { return this.x; }};
                  const array = [1, 2].map(x => Object.assign(Object.create(base), {x, y: 0.25}));
                  function total(n, low) {
                    let s = 0;
                    for (let i = n; i > low; --i) s += 2 * array[(i + 1) & 1].m();
                    return s;
                  }
                  let calls = 0;
                  const log = [total(1051, 0)];
                  base.m = function() { return this.x - this.y; };
                  log.push(total(1051, 0));
                  Object.defineProperty(base, "m", {get() {
                    ++calls;
                    return function() { return this.y; };
                  }});
                  log.push(total(1051, 0), calls);
                  return log.join();
                })()
                """);
    }

    @Test
    public void testIndexedWriteBatchAndInterrupt() {
        disableGeneratedCode();
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                ((a, n) => {
                  for (let i = 0; i < n; i++) a[i] = i;
                })
                """);
        Bytecode code = loop.getBytecode();
        int jump = find(code, Opcode.GOTO);
        int header = jump + OpcodeCodes.SIZE_I32 + code.readI32(jump + 1);
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        int interval = Interpreter.BACKWARD_JUMPS_PER_POLL;
        JSArray array = (JSArray) context.eval("new Array(2048).fill(-1)");
        JSValue[] args = {array, JSNumber.of(2048)};
        try {
            // The first two intervals sample the loop. The third performs the stores as one batch.
            int entry = 1 + code.getLength() / Interpreter.CODE_BYTES_PER_COUNT;
            virtualMachine.interruptCounter = entry + 3 * interval * 2;
            context.getRuntime().requestInterrupt();
            assertThatThrownBy(() -> loop.call(context, JSUndefined.INSTANCE, args))
                    .isInstanceOf(JSTerminationException.class);
            context.getRuntime().clearInterrupt();
            assertThat(virtualMachine.valueStack.getStackTop()).isZero();
            assertNumberValue(array.get(3 * interval - 1), 3 * interval - 1);
            assertNumberValue(array.get(3 * interval), -1);

            NumericLoop plan = loop.getTemplate().getCaches().sampleLoop(header, jump);
            assertThat(plan).isInstanceOf(NumericLoop.IndexedWrite.class);
            assertThat(plan.stackSpace).isEqualTo(3);
            StackFrame frame = new StackFrame(loop, JSUndefined.INSTANCE, args, args.length, null, null, 0);
            frame.activate(virtualMachine, null, 0, 0, false);
            int first = 3 * interval;
            frame.locals[2] = JSNumber.of(first);
            array.delete(JSPropertyKey.fromIndex(first + 19), true);
            virtualMachine.interruptCounter = interval;
            assertThat(plan.execute(frame, 0)).isZero();
            virtualMachine.interruptCounter++;
            assertThat(plan.execute(frame, frame.stack().length - 2)).isZero();
            assertNumberValue(array.get(first), -1);
            assertThat(plan.execute(frame, frame.stack().length - 3)).isEqualTo(19);
            assertNumberValue(array.get(first + 18), first + 18);
            assertThat(array.hasElement(first + 19)).isFalse();
            assertNumberValue(array.get(first + 20), -1);
            assertNumberValue(frame.locals[2], first + 19);
            assertThat(virtualMachine.interruptCounter).isEqualTo(interval + 1 - 19);
            virtualMachine.interruptCounter = interval + 1;
            frame.locals[2] = JSNumber.of(first + 20);
            assertThat(array.freeze()).isTrue();
            assertThat(plan.execute(frame, 0)).isEqualTo(-1);
            assertNumberValue(array.get(first + 20), -1);
            assertThat(virtualMachine.interruptCounter).isEqualTo(interval + 1);
        } finally {
            context.getRuntime().clearInterrupt();
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testIndexedWriteFallback() {
        assertStringWithJavet("""
                (() => {
                  const a = new Array(1400).fill(-1), b = a.slice(), log = [];
                  let target = a;
                  function write(n) {
                    for (let i = 0; i < n; ++i) target[i] = i;
                  }
                  delete a[613];
                  Object.setPrototypeOf(a, {set 613(v) {
                    log.push(v, this[612], this[614]);
                    this[600] = 77;
                    target = b;
                  }});
                  write(1400);
                  return [...log, a[600], a[614], b[613], b[614], b[1399]].join();
                })()
                """, """
                (() => {
                  const a = new Array(1200).fill(-1);
                  delete a[699];
                  Object.setPrototypeOf(a, {set 699(v) { throw v; }});
                  try {
                    for (let i = 0, n = 1200; i < n; i++) a[i] = i * 2;
                  } catch (e) { return [e, a[698], a[700]].join(); }
                })()
                """, """
                (() => {
                  function write(a, n) {
                    'use strict';
                    try { for (let i = 0; i < n; i++) a[i & 7] = i; }
                    catch (e) { return e.name; }
                    return a[7];
                  }
                  const a = new Array(8).fill(0), log = [write(a, 1024)];
                  const b = new Array(8).fill(0);
                  let calls = 0;
                  Object.defineProperty(b, 7, {set(v) { calls += v; }});
                  log.push(write(b, 1024), calls, write(Object.freeze(a), 1024), a[7]);
                  return log.join();
                })()
                """);
    }

    @Test
    public void testIndexedWriteNumbersAndClosures() {
        assertStringWithJavet("""
                (() => {
                  function make(a) {
                    return (n, end, scale) => {
                      for (let i = n; i >= end; --i) a[(i + 1) & 15] = i * scale;
                      return a.map(x => Object.is(x, -0) ? '-0' : String(x)).join();
                    };
                  }
                  const a = new Array(16).fill(0), b = a.slice();
                  const f = make(a), g = make(b);
                  const log = [f(1400, 0, 1.5), g(1500, 0, -0), a[1], f(1300, 0, NaN), 1 in a];
                  log.push(f(1500, 0, '3'));
                  b[3] = 'boxed';
                  log.push(g(4096, 0, 2));
                  return log.join('|');
                })()
                """, """
                (() => {
                  function write(a, n, offset) {
                    for (let i = 0; i < n; i++) a[i + offset] = i;
                  }
                  const a = new Array(1400).fill(-1);
                  write(a, 1100, 0);
                  write(a, 1100, 0.5);
                  for (let i = 1100, end = 0; i >= end; --i) a[i - 450] = i;
                  return [a[1099.5], a[-1], a[-450], a[0], a[650], a[651], a[1099]].join();
                })()
                """);
    }

    @Test
    public void testInterruptBudget() {
        disableGeneratedCode();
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
        disableGeneratedCode();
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
        assertThat(new FunctionTemplate(code).getCaches().sampleLoop(header, jump)).isNull();
        assertNumberValue(function.call(context, JSUndefined.INSTANCE, JSNumber.of(1025)), 524800);
        Bytecode padded = new Bytecode(Arrays.copyOf(code.getInstructions(), 1100), JSValue.NO_ARGS, new String[0],
                code.getLocalCount());
        assertThat(NumericLoopDecoder.isCandidate(padded, header, jump)).isTrue();
        // A body with many conditions can still be a candidate. A longer one is not worth a plan.
        assertThat(NumericLoopDecoder.isCandidate(padded, header, header + 1024)).isTrue();
        assertThat(NumericLoopDecoder.isCandidate(padded, header, header + 1025)).isFalse();
        // A long loop must not make a large function keep a table for all of its code. A short one always could.
        Bytecode large = new Bytecode(Arrays.copyOf(code.getInstructions(), 2049), JSValue.NO_ARGS, new String[0],
                code.getLocalCount());
        assertThat(NumericLoopDecoder.isCandidate(large, header, header + 193)).isFalse();
        assertThat(NumericLoopDecoder.isCandidate(large, header, header + 192)).isTrue();
    }

    @Test
    public void testMapLookupBatchGuards() {
        disableGeneratedCode();
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                ((keys, map, n) => {
                  let sum = 0;
                  for (let i = 0; i < n; i++) sum = (sum + map.get(keys[i & 1])) | 0;
                  return sum;
                })
                """);
        JSArray keys = (JSArray) context.eval("['x', 'y']");
        JSMap map = (JSMap) context.eval("new Map([['x', 2], ['y', 3], [1n, 4]])");
        // Pass the initial call profiling period on JDK 21 before testing individual batches.
        JSValue[] args = {keys, map, JSNumber.of(160000)};
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, args), 400000);
        Bytecode code = loop.getBytecode();
        int jump = find(code, Opcode.GOTO);
        int header = jump + OpcodeCodes.SIZE_I32 + code.readI32(jump + 1);
        NumericLoop plan = loop.getTemplate().getCaches().sampleLoop(header, jump);
        assertThat(plan).isInstanceOf(NumericLoop.MethodCalls.class);
        assertThat(plan.handlerCost).isEqualTo(2);
        assertThat(plan.stackSpace).isEqualTo(6);
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        int interval = Interpreter.BACKWARD_JUMPS_PER_POLL;
        StackFrame frame = new StackFrame(loop, JSUndefined.INSTANCE, args, args.length, null, null, 0);
        frame.activate(virtualMachine, null, 0, 0, false);
        frame.locals[3] = JSNumber.of(0);
        frame.locals[4] = JSNumber.of(0);
        try {
            virtualMachine.interruptCounter = 2 * interval;
            assertThat(plan.execute(frame, 0)).isZero();
            virtualMachine.interruptCounter++;
            assertThat(plan.execute(frame, frame.stack().length - 5)).isZero();
            context.getRuntime().requestInterrupt();
            assertThatThrownBy(() -> plan.execute(frame, 0)).isInstanceOf(JSTerminationException.class);
            context.getRuntime().clearInterrupt();
            assertThat(virtualMachine.interruptCounter).isEqualTo(2 * interval - 1);
            assertNumberValue(frame.locals[3], 0);
            assertNumberValue(frame.locals[4], 0);

            virtualMachine.interruptCounter = 2 * interval + 1;
            assertThat(plan.execute(frame, frame.stack().length - 6)).isEqualTo(interval);
            assertThat(virtualMachine.interruptCounter).isOne();
            // Commit the hit before the first miss. The interpreter still owes the missing read and its coercion.
            keys.set(1, new JSString("missing"));
            virtualMachine.interruptCounter = 10000;
            assertThat(plan.execute(frame, 0)).isOne();
            assertNumberValue(frame.locals[3], interval / 2 * 5 + 2);
            assertNumberValue(frame.locals[4], interval + 1);
            keys.set(1, new JSBigInt(1));
            assertThat(plan.execute(frame, 0)).isEqualTo(-1);
            keys.set(1, new JSString("y"));
            try (JSContext foreign = context.getRuntime().createContext()) {
                map.getPrototype().set("get", foreign.eval("Map.prototype.get"));
                assertThat(plan.execute(frame, 0)).isEqualTo(-1);
            }
            assertThat(virtualMachine.interruptCounter).isEqualTo(9998);
        } finally {
            context.getRuntime().clearInterrupt();
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testMapLookupClosuresAndKeys() {
        assertStringWithJavet("""
                (() => {
                  const key = {}, symbol = Symbol(), keys = [NaN, -0, key, symbol];
                  function make(map, items) {
                    map.read = Map.prototype.get;
                    return (n, scale, start) => {
                      let sum = 0;
                      for (let i = n; i >= start; --i) sum += scale * map.read(items[(i * 3) & 3]);
                      return sum;
                    };
                  }
                  const a = make(new Map([[NaN, 1], [0, 3], [key, 5], [symbol, 7]]), keys);
                  const b = make(new Map([['x', 2.5]]), ['x', 'x', 'x', 'x']);
                  return [a(160000, 2, 0), b(4097, 3, 0), a(4098, -1, 0)].join();
                })()
                """);
    }

    @Test
    public void testMapLookupFallback() {
        assertStringWithJavet("""
                (() => {
                  const map = new Map([['x', 2]]), keys = Array(1024).fill('x');
                  function run(n) {
                    let sum = 0;
                    for (let i = 0; i < n; ++i) sum += map.get(keys[i & 1023]);
                    return sum;
                  }
                  const log = [run(160000)];
                  const proto = Object.create(Array.prototype);
                  Object.defineProperty(proto, 613, {get() {
                    log.push('key');
                    map.get = () => 7;
                    return 'x';
                  }});
                  Object.setPrototypeOf(keys, proto);
                  delete keys[613];
                  log.push(run(4096));
                  Object.setPrototypeOf(keys, Array.prototype);
                  keys[613] = 'x';
                  let reads = 0;
                  Object.defineProperty(map, 'get', {get() { ++reads; return Map.prototype.get; }});
                  log.push(run(4096), reads);
                  return log.join();
                })()
                """, """
                (() => {
                  const map = new Map([['a', 1], ['b', 2]]), keys = Array(1024).fill('a');
                  let calls = 0;
                  keys[613] = 'b';
                  function run(n) {
                    let s = 0;
                    for (let i = 0; i < n; ++i) s = (s + map.get(keys[i & 1023])) | 0;
                    return s;
                  }
                  const baseline = run(160000);
                  map.set('b', {valueOf() { ++calls; map.set('a', 4); return 5; }});
                  return [baseline, run(4096), calls].join();
                })()
                """);
    }

    @Test
    public void testMapLookupIndexExpressions() {
        assertStringWithJavet("""
                (() => {
                  const keys = Array.from({length: 2048}, (_, i) => i & 1);
                  const map = new Map([[0, 3], [1, 5]]);
                  function sum(n) {
                    let s = 0;
                    for (let i = 0; i < n; ++i) s = (s & 63) + map.get(keys[i]);
                    return s;
                  }
                  return [sum(2048), sum(1025)].join();
                })()
                """, """
                (() => {
                  const keys = Array.from({length: 1024}, (_, i) => (i >>> 2) & 1);
                  keys[-1] = 2;
                  const map = new Map([[0, 1], [1, 3], [2, 7]]);
                  function sum(n, mask) {
                    let s = 0;
                    for (let i = 0; i < n; ++i) s += map.get(keys[(1022 - i) & mask]);
                    return s;
                  }
                  return [sum(1024, 4294967299), sum(1024, -1)].join();
                })()
                """);
    }

    @Test
    public void testMapUpdateBatchGuards() {
        disableGeneratedCode();
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                ((map, n) => {
                  let sum = 0;
                  for (let i = 0; i < n; i++) {
                    map.set((i & 7) + 2, i + 5);
                    sum = (sum + map.get(i & 1)) | 0;
                  }
                  return sum;
                })
                """);
        JSMap map = (JSMap) context.eval("new Map([[0, 2], [1, 3]])");
        JSValue[] args = {map, JSNumber.of(160000)};
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, args), 400000);
        Bytecode code = loop.getBytecode();
        int jump = find(code, Opcode.GOTO);
        int header = jump + OpcodeCodes.SIZE_I32 + code.readI32(jump + 1);
        NumericLoop plan = loop.getTemplate().getCaches().sampleLoop(header, jump);
        assertThat(plan).isInstanceOf(NumericLoop.MethodCalls.class);
        assertThat(plan.handlerCost).isEqualTo(2);
        assertThat(plan.stackSpace).isEqualTo(5);
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        int interval = Interpreter.BACKWARD_JUMPS_PER_POLL;
        StackFrame frame = new StackFrame(loop, JSUndefined.INSTANCE, args, args.length, null, null, 0);
        frame.activate(virtualMachine, null, 0, 0, false);
        frame.locals[2] = JSNumber.of(0);
        frame.locals[3] = JSNumber.of(0);
        map.mapDelete(JSNumber.of(2));
        try {
            virtualMachine.interruptCounter = 2 * interval;
            assertThat(plan.execute(frame, 0)).isZero();
            virtualMachine.interruptCounter++;
            assertThat(plan.execute(frame, frame.stack().length - 4)).isZero();
            context.getRuntime().requestInterrupt();
            assertThatThrownBy(() -> plan.execute(frame, 0)).isInstanceOf(JSTerminationException.class);
            context.getRuntime().clearInterrupt();
            assertThat(virtualMachine.interruptCounter).isEqualTo(2 * interval);
            assertThat(map.mapHas(JSNumber.of(2))).isFalse();

            virtualMachine.interruptCounter++;
            assertThat(plan.execute(frame, frame.stack().length - 5)).isEqualTo(interval);
            assertThat(virtualMachine.interruptCounter).isOne();
            assertNumberValue(map.mapGet(JSNumber.of(2)), interval - 3);
            // The first iteration commits. The second must leave both calls and the local store untouched.
            map.mapDelete(JSNumber.of(1));
            map.mapDelete(JSNumber.of(3));
            virtualMachine.interruptCounter = 10000;
            assertThat(plan.execute(frame, 0)).isOne();
            assertNumberValue(frame.locals[2], interval / 2 * 5 + 2);
            assertNumberValue(frame.locals[3], interval + 1);
            assertNumberValue(map.mapGet(JSNumber.of(2)), interval + 5);
            assertThat(map.mapHas(JSNumber.of(3))).isFalse();
            map.mapSet(JSNumber.of(1), JSNull.INSTANCE);
            assertThat(plan.execute(frame, 0)).isEqualTo(-1);
            map.mapSet(JSNumber.of(1), JSNumber.of(3));
            try (JSContext foreign = context.getRuntime().createContext()) {
                map.getPrototype().set("set", foreign.eval("Map.prototype.set"));
                assertThat(plan.execute(frame, 0)).isEqualTo(-1);
            }
            assertThat(map.mapHas(JSNumber.of(3))).isFalse();
            assertThat(virtualMachine.interruptCounter).isEqualTo(9998);
        } finally {
            context.getRuntime().clearInterrupt();
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testMapUpdateFallback() {
        assertStringWithJavet("""
                (() => {
                  const map = new Map(), log = [];
                  function run(n) {
                    let s = 0;
                    for (let i = 0; i < n; i++) {
                      map.set(i, i);
                      s = (s + map.get(i + 1)) | 0;
                    }
                    return s;
                  }
                  for (let i = 0; i <= 4096; ++i) map.set(i, 1);
                  log.push(run(4096));
                  map.set(612, -1);
                  map.set(613, {valueOf() {
                    log.push(map.get(612));
                    map.get = function(k) { return this.has(k) ? 2 : 3; };
                    return 7;
                  }});
                  log.push(run(4096), map.size);
                  let reads = 0, writes = 0;
                  Object.defineProperty(map, 'get', {get() { ++reads; return Map.prototype.get; }});
                  map.set = function(k, v) { ++writes; return Map.prototype.set.call(this, k, v + 1); };
                  log.push(run(4096), reads, writes, Map.prototype.get.call(map, 4095));
                  return log.join();
                })()
                """, """
                (() => {
                  const map = new Map(), keys = Array.from({length: 1024}, (_, i) => i);
                  let seen = false;
                  Object.defineProperty(keys, 613, {get() {
                    seen = map.has(613);
                    map.get = () => -1;
                    return 613;
                  }});
                  function run(n) {
                    let s = 0;
                    for (let i = 0; i < n; ++i) {
                      map.set(i, i);
                      s += map.get(keys[i]);
                    }
                    return s;
                  }
                  return [run(1024), seen, map.size].join();
                })()
                """, """
                (() => {
                  const a = new Map(), b = new Map([[0, 2], [1, 5]]);
                  function run(n) {
                    let s = 0;
                    for (let i = 0; i < n; ++i) {
                      a.set(i & 1, i);
                      s += b.get(i & 1);
                    }
                    return s;
                  }
                  return [run(4096), ...a.values(), ...b.values()].join();
                })()
                """);
    }

    @Test
    public void testMapUpdateKeyEqualityAndGrowth() {
        assertStringWithJavet("""
                (() => {
                  function make(map) {
                    map.write = Map.prototype.set;
                    map.read = Map.prototype.get;
                    return (n, k, j) => {
                      let s = 0;
                      for (let i = 0; i < n; ++i) {
                        map.write(k, i * 0.5);
                        s += map.read(j);
                      }
                      return s;
                    };
                  }
                  const a = new Map(), b = new Map();
                  const first = make(a), second = make(b);
                  return [first(4096, NaN, NaN), second(701, -0, 0), first(999, 0, -0),
                          ...a.keys(), ...a.values(), 1 / b.keys().next().value, b.get(0)].join();
                })()
                """, """
                (() => {
                  const m = new Map([[0, 1]]);
                  const it = m.keys();
                  it.next();
                  function run(n) {
                    let s = 0;
                    for (let i = 1; i < n; i++) {
                      m.set(i, s + i);
                      s = (s ^ m.get(i - 1)) | 0;
                    }
                    return s;
                  }
                  return [run(4097), m.size, it.next().value, m.get(255), m.get(4096)].join();
                })()
                """);
    }

    @Test
    public void testNumericResultConversion() {
        assertStringWithJavet("""
                function run(n, values, mask) {
                  let a = 0, b = 0, c = 0, d = 0, e = 0;
                  for (let i = 0; i < n; i++) a = (a + values[i & 3]) | 0;
                  for (let i = 0; i < n; i++) b = values[(i & 3) | 0];
                  for (let i = 0; i < n; i++) c = ((c + i) | 0) | mask;
                  for (let i = 0; i < n; i++) d = (values[i & 3] | 0) + 0.75;
                  for (const value of values) e = (e + value) | 0;
                  return [a, b, c, d, e].join();
                }
                const values = Array.from({length: 1027}, (_, i) => [NaN, Infinity, -1.75, 4294967299.5][i & 3]);
                [767, 768, 769, 1024, 1027].map(n => run(n, values, 5)).join('|')
                """);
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

    @Test
    public void testPrivateUpdateBatch() {
        disableGeneratedCode();
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                ((o, n, s) => {
                    for (let i = 0; i < n; i++) s = (s + o.step()) | 0;
                    return s;
                })
                """);
        JSObject object = (JSObject) context.eval("""
                new class {
                    #x = 0;
                    step() { return ++this.#x; }
                    reset(x) { this.#x = x; }
                    value() { return this.#x; }
                }()
                """);
        JSBytecodeFunction step = (JSBytecodeFunction) object.get("step");
        JSFunction value = (JSFunction) object.get("value");
        int warm = 262144;
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, object, JSNumber.of(warm), JSNumber.of(0)),
                warm / 2);
        Bytecode code = loop.getBytecode();
        int jump = find(code, Opcode.GOTO);
        int header = jump + OpcodeCodes.SIZE_I32 + code.readI32(jump + 1);
        NumericLoop plan = loop.getTemplate().caches.sampleLoop(header, jump);
        assertThat(plan).isInstanceOf(NumericLoop.PrivateUpdate.class);
        assertThat(plan.stackSpace).isEqualTo(4);
        JSValue[] args = {object, JSNumber.of(1024), JSNumber.of(0)};
        StackFrame frame = new StackFrame(loop, JSUndefined.INSTANCE, args, args.length, null, null, 0);
        VirtualMachine virtualMachine = context.getVirtualMachine();
        frame.activate(virtualMachine, null, 0, 0, false);
        frame.locals[3] = JSNumber.of(0);
        int saved = virtualMachine.interruptCounter;
        int depth = context.getMaxCallDepth();
        int interval = Interpreter.BACKWARD_JUMPS_PER_POLL;
        int charge = 2 + step.getBytecode().getLength() / Interpreter.CODE_BYTES_PER_COUNT;
        try {
            virtualMachine.interruptCounter = interval * charge;
            assertThat(plan.execute(frame, 0)).isZero();
            virtualMachine.interruptCounter++;
            assertThat(plan.execute(frame, frame.stack().length - 3)).isZero();
            context.setMaxCallDepth(1);
            assertThat(plan.execute(frame, 0)).isEqualTo(-1);
            context.setMaxCallDepth(depth);
            assertThat(plan.execute(frame, frame.stack().length - 4)).isEqualTo(interval);
            assertThat(virtualMachine.interruptCounter).isOne();
            assertThat(virtualMachine.lastConstructorThisArg).isSameAs(object);
            assertNumberValue(frame.locals[2], interval * warm + interval * (interval + 1) / 2);
            assertNumberValue(frame.locals[3], interval);
            assertNumberValue(value.call(context, object), warm + interval);

            int entry = 1 + code.getLength() / Interpreter.CODE_BYTES_PER_COUNT;
            pollLate(loop);
            virtualMachine.interruptCounter = entry + 3 * interval * (charge + 1) + charge;
            context.getRuntime().requestInterrupt();
            assertThatThrownBy(() -> loop.call(context, JSUndefined.INSTANCE, args))
                    .isInstanceOf(JSTerminationException.class);
            context.getRuntime().clearInterrupt();
            assertThat(virtualMachine.valueStack.getStackTop()).isZero();
            assertNumberValue(value.call(context, object), warm + 4 * interval);

            // Replace the method in place so the inherited cache still hits, with a different private name.
            JSValue borrowed = context.eval("(class { #x; step() { return ++this.#x; } }).prototype.step");
            object.getPrototype().set("step", borrowed);
            virtualMachine.interruptCounter = 10000;
            assertThat(plan.execute(frame, 0)).isEqualTo(-1);
            assertThat(virtualMachine.interruptCounter).isEqualTo(10000);
            assertNumberValue(value.call(context, object), warm + 4 * interval);

            object.getPrototype().set("step", step);
            JSObject coercible = (JSObject) context.eval("({calls: 0, valueOf() { return ++this.calls; }})");
            ((JSFunction) object.get("reset")).call(context, object, coercible);
            virtualMachine.interruptCounter = 10000;
            assertThat(plan.execute(frame, 0)).isEqualTo(-1);
            assertThat(virtualMachine.interruptCounter).isEqualTo(10000);
            assertThat(value.call(context, object)).isSameAs(coercible);
            assertNumberValue(coercible.get("calls"), 0);
            assertNumberValue(frame.locals[2], interval * warm + interval * (interval + 1) / 2);
            assertNumberValue(frame.locals[3], interval);
        } finally {
            context.getRuntime().clearInterrupt();
            context.setMaxCallDepth(depth);
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testPrivateUpdateMethodGuards() {
        assertStringWithJavet("""
                (() => {
                  function make(x) {
                    return new class {
                      #x = x;
                      step() { return ++this.#x; }
                      down() { return --this.#x; }
                      value() { return this.#x; }
                    }();
                  }
                  function loop(o) {
                    return (n, end) => {
                      let s = 0;
                      for (let i = n; i >= end; --i) s = (s + i * 2) - o.step();
                      return s;
                    };
                  }
                  const a = make(0.25), b = make(7.5);
                  const first = loop(a), second = loop(b);
                  const log = [first(262144, 1), second(2000, 2)];
                  a.step = a.down;
                  log.push(first(2000, 1), a.value(), b.value());
                  a.step = b.step;
                  try { first(2000, 1); } catch (e) { log.push(e.name); }
                  return [...log, a.value(), b.value()].join();
                })()
                """, """
                (() => {
                  class C {
                    #v;
                    constructor(x) { this.#v = x; }
                    step() { return ++this.#v; }
                  }
                  function run(o, n) {
                    let s = 0;
                    for (let i = 0; i < n; i++) s = o.step();
                    return s;
                  }
                  const log = [run(new C(0), 262144), run(new C(3n), 1601)];
                  let effects = 0;
                  log.push(run(new C({valueOf() { effects++; return 0.5; }}), 1400));
                  C.prototype.step = function() { return ++effects; };
                  log.push(run(new C(0), 1300), effects);
                  return log.join();
                })()
                """);
    }

    @Test
    public void testPushPopBatchAndInterrupts() {
        disableGeneratedCode();
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                ((a, n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) {
                    a.push(i);
                    s = (s + a.pop()) | 0;
                  }
                  return s;
                })
                """);
        JSArray array = (JSArray) context.eval("[11, 12]");
        JSValue[] args = {array, JSNumber.of(1024)};
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, args), 523776);
        Bytecode code = loop.getBytecode();
        int jump = find(code, Opcode.GOTO);
        int header = jump + OpcodeCodes.SIZE_I32 + code.readI32(jump + 1);
        NumericLoop plan = loop.getTemplate().getCaches().sampleLoop(header, jump);
        assertThat(plan).isInstanceOf(NumericLoop.MethodCalls.class);
        assertThat(plan.stackSpace).isEqualTo(3);
        assertThat(plan.handlerCost).isEqualTo(2);
        int interval = Interpreter.BACKWARD_JUMPS_PER_POLL;
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        StackFrame frame = new StackFrame(loop, JSUndefined.INSTANCE, args, args.length, null, null, 0);
        frame.activate(virtualMachine, null, 0, 0, false);
        frame.locals[2] = JSNumber.of(0);
        frame.locals[3] = JSNumber.of(0);
        try {
            virtualMachine.interruptCounter = interval * 2;
            assertThat(plan.execute(frame, 0)).isZero();
            virtualMachine.interruptCounter++;
            assertThat(plan.execute(frame, frame.stack().length - 2)).isZero();
            assertThat(plan.execute(frame, 0)).isEqualTo(interval);
            assertThat(virtualMachine.interruptCounter).isEqualTo(1);
            assertNumberValue(frame.locals[2], interval * (interval - 1) / 2);
            assertNumberValue(frame.locals[3], interval);
            assertThat(array.getLength()).isEqualTo(2);
            assertThat(array.get(2)).isSameAs(JSUndefined.INSTANCE);

            virtualMachine.interruptCounter = 10000;
            frame.locals[2] = VirtualMachine.UNINITIALIZED_MARKER;
            assertThat(plan.execute(frame, 0)).isEqualTo(-1);
            frame.locals[2] = JSNumber.of(0);
            frame.locals[3] = JSNumber.of(interval);
            context.getRuntime().requestInterrupt();
            assertThatThrownBy(() -> plan.execute(frame, 0)).isInstanceOf(JSTerminationException.class);
            assertThat(virtualMachine.interruptCounter).isEqualTo(9999);
            assertThat(array.getLength()).isEqualTo(2);
            // Stop at the second native entry after a successful push.
            NumericLoop.MethodCalls pair = (NumericLoop.MethodCalls) plan;
            var writer = (JSNativeCallback.Write) pair.write.bind(frame, array);
            assertThatThrownBy(() -> pair.checkInverse(virtualMachine, array, writer, interval))
                    .isInstanceOf(JSTerminationException.class);
            assertThat(virtualMachine.interruptCounter).isEqualTo(9997);
            assertNumberValue(array.get("length"), 3);
            assertNumberValue(array.get(2), interval);
            assertNumberValue(frame.locals[3], interval);
            context.getRuntime().clearInterrupt();
            frame.locals[0] = context.eval("Object.freeze([1, 2])");
            assertThat(plan.execute(frame, 0)).isEqualTo(-1);
            frame.locals[0] = array;
            try (JSContext foreign = context.getRuntime().createContext()) {
                context.getGlobalObject().set("otherPop", foreign.eval("Array.prototype.pop"));
                context.eval("Array.prototype.pop = otherPop");
                assertThat(plan.execute(frame, 0)).isEqualTo(-1);
                assertNumberValue(array.get(2), interval);
            }
        } finally {
            context.getRuntime().clearInterrupt();
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testPushPopExpressionsAndClosures() {
        assertStringWithJavet("""
                function make(a) {
                  a.add = Array.prototype.push;
                  a.take = Array.prototype.pop;
                  return (n, k) => {
                    let s = 1;
                    for (let i = n; i > 0; --i) {
                      a.add((i + s) * k);
                      s = (s - i + a.take() * 3) | 0;
                    }
                    return [s, a.length, a[0], a.length in a].join();
                  };
                }
                const first = make([1, 2]), second = make(['x']);
                [first(1025, 2), second(1600, 0.25), first(1200, NaN), second(901, -1)].join()
                """, """
                const a = [];
                function last(a, n, k) {
                  let s = 0;
                  for (let i = 0; i < n; ++i) { a.push(i * k); s = a.pop(); }
                  return Object.is(s, -0) ? '-0' : String(s);
                }
                function bits(a, n) {
                  let x = 1.5, y = 0;
                  for (let i = 0; i < n; ++i) { a.push(0); x = x | a.pop(); }
                  for (let i = 0; i < n; ++i) { a.push(i | 0); y = a.pop(); }
                  return [x, y].join();
                }
                function late(a, n, k) {
                  let s = 0;
                  for (let i = 0; i < n; ++i) { a.push((i - 700) * k); s = a.pop(); }
                  return s;
                }
                [last(a, 1024, -0), last(a, 1200, NaN), last(a, 902, Infinity),
                  bits(a, 1457), late(a, 701, Infinity), a.length].join()
                """);
    }

    @Test
    public void testPushPopGuards() {
        assertStringWithJavet("""
                function sum(a, n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) { a.push(i); s += a.pop(); }
                  return s;
                }
                const a = [], log = [sum(a, 1025)];
                let calls = 0;
                const pop = a.pop;
                a.pop = function() { ++calls; return pop.call(this) + 1; };
                // Run beyond the retry interval after each failed guard.
                log.push(sum(a, 2500), calls);
                Object.defineProperty(a, 'pop', {get() { calls += this.length; return pop; }});
                log.push(sum(a, 2500), calls);
                const b = new Proxy([], {deleteProperty(t, k) { ++calls; return Reflect.deleteProperty(t, k); }});
                log.push(sum(b, 2500), calls);
                const c = [], proto = Object.create(Array.prototype);
                Object.defineProperty(proto, '0', {set(v) { calls += v; }, get() { return 7; }});
                Object.setPrototypeOf(c, proto);
                log.push(sum(c, 2500), calls, c.length);
                for (const bad of [Object.freeze([]), Object.preventExtensions([]),
                                   Object.defineProperty([], 'length', {writable: false})]) {
                  try { sum(bad, 700); } catch (e) { log.push(e.name, bad.length); }
                }
                log.join()
                """, """
                function transfer(a, b, n) {
                  let s = 0;
                  for (let i = 0; i < n; ++i) { a.push(i); s += b.pop(); }
                  return [s, a.length, b.length].join();
                }
                const a = [], b = new Array(1024).fill(3);
                [transfer(a, a, 1024), transfer(a, b, 1024)].join()
                """);
    }

    @Test
    public void testSetUpdateBatchGuards() {
        disableGeneratedCode();
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                ((set, n) => {
                  let hits = 0;
                  for (let i = 0; i < n; ++i) {
                    set.add(i);
                    if (set.has(i * 2)) ++hits;
                  }
                  return hits;
                })
                """);
        JSSet set = context.createJSSet();
        JSValue[] args = {set, JSNumber.of(4096)};
        assertNumberValue(loop.call(context, JSUndefined.INSTANCE, args), 1);
        Bytecode code = loop.getBytecode();
        int jump = find(code, Opcode.GOTO);
        int header = jump + OpcodeCodes.SIZE_I32 + code.readI32(jump + 1);
        NumericLoop plan = loop.getTemplate().getCaches().sampleLoop(header, jump);
        assertThat(plan).isInstanceOf(NumericLoop.MethodCalls.class);
        assertThat(plan.handlerCost).isEqualTo(2);
        assertThat(plan.stackSpace).isEqualTo(4);
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        int interval = Interpreter.BACKWARD_JUMPS_PER_POLL;
        StackFrame frame = new StackFrame(loop, JSUndefined.INSTANCE, args, args.length, null, null, 0);
        frame.activate(virtualMachine, null, 0, 0, false);
        frame.locals[2] = JSNumber.of(0);
        frame.locals[3] = JSNumber.of(0);
        set.setClear();
        try {
            virtualMachine.interruptCounter = 2 * interval;
            assertThat(plan.execute(frame, 0)).isZero();
            virtualMachine.interruptCounter++;
            assertThat(plan.execute(frame, frame.stack().length - 3)).isZero();
            context.getRuntime().requestInterrupt();
            assertThatThrownBy(() -> plan.execute(frame, 0)).isInstanceOf(JSTerminationException.class);
            context.getRuntime().clearInterrupt();
            assertThat(virtualMachine.interruptCounter).isEqualTo(2 * interval);
            assertThat(set.size()).isZero();

            virtualMachine.interruptCounter++;
            assertThat(plan.execute(frame, frame.stack().length - 4)).isEqualTo(interval);
            assertThat(virtualMachine.interruptCounter).isOne();
            assertThat(set.size()).isEqualTo(interval);
            assertNumberValue(frame.locals[2], 1);
            assertNumberValue(frame.locals[3], interval);

            virtualMachine.interruptCounter = 10000;
            frame.locals[2] = JSNull.INSTANCE;
            assertThat(plan.execute(frame, 0)).isEqualTo(-1);
            frame.locals[2] = JSNumber.of(1);
            try (JSContext foreign = context.getRuntime().createContext()) {
                set.getPrototype().set("has", foreign.eval("Set.prototype.has"));
                assertThat(plan.execute(frame, 0)).isEqualTo(-1);
            }
            assertThat(set.size()).isEqualTo(interval);
            assertThat(virtualMachine.interruptCounter).isEqualTo(10000);
        } finally {
            context.getRuntime().clearInterrupt();
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testSetUpdateClosuresAndKeys() {
        assertStringWithJavet("""
                (() => {
                  function make(set) {
                    set.insert = Set.prototype.add;
                    set.contains = Set.prototype.has;
                    return (n, key, probe) => {
                      let hits = 0;
                      for (let i = 0; i < n; ++i) {
                        set.insert(key);
                        if (set.contains(probe)) hits++;
                      }
                      return hits;
                    };
                  }
                  const a = new Set(), b = new Set();
                  const first = make(a), second = make(b);
                  return [first(4096, NaN, NaN), second(701, -0, 0), first(999, 0.5, -0),
                          first(768, 0.5, 0.5), ...a, 1 / b.values().next().value].join();
                })()
                """, """
                (() => {
                  const set = new Set([0]);
                  const it = set.values();
                  it.next();
                  function run(n) {
                    let s = 0;
                    for (let i = n; i > 0; --i) {
                      set.add(i + s);
                      if (!set.has((i * 3) & 8191)) s = (s + i * 31) | 0;
                    }
                    return s;
                  }
                  return [run(4097), set.size, it.next().value, run(1023), set.size].join();
                })()
                """);
    }

    @Test
    public void testSetUpdateFallbacks() {
        assertStringWithJavet("""
                (() => {
                  const set = new Set();
                  set.has = Set.prototype.has;
                  let reads = 0, writes = 0;
                  function run(n) {
                    let s = 0;
                    for (let i = 0; i < n; ++i) {
                      set.add(i);
                      if (set.has(i)) s++;
                    }
                    return s;
                  }
                  const log = [run(4096)];
                  set.clear();
                  set.has = Set.prototype.delete;
                  log.push(run(4096), set.size);
                  set.has = Set.prototype.has;
                  set.add = function(k) { ++writes; return Set.prototype.add.call(this, k + 1); };
                  log.push(run(4096), writes);
                  delete set.add;
                  set.clear();
                  Object.defineProperty(set, 'has', {get() {
                    if (!Set.prototype.has.call(this, reads++)) throw Error('missing write');
                    return Set.prototype.has;
                  }});
                  return [...log, run(4096), reads, set.size].join();
                })()
                """, """
                (() => {
                  const a = new Set(), b = new Set([5]);
                  function run(n) {
                    let s = 0;
                    for (let i = 0; i < n; ++i) {
                      a.add(i & 7);
                      if (b.has(i & 7)) ++s;
                    }
                    return s;
                  }
                  return [run(4096), ...a, ...b].join();
                })()
                """, """
                (() => {
                  const set = new Set(), keys = Array.from({length: 1024}, (_, i) => i);
                  let seen = false;
                  Object.defineProperty(keys, 613, {get() {
                    seen = set.has(613);
                    set.has = () => false;
                    return 613;
                  }});
                  function run(n) {
                    let s = 0;
                    for (let i = 0; i < n; ++i) {
                      set.add(i);
                      if (set.has(keys[i])) s++;
                    }
                    return s;
                  }
                  return [run(1024), seen, set.size].join();
                })()
                """);
    }

    @Test
    public void testStringIndexBatchGuards() {
        disableGeneratedCode();
        JSBytecodeFunction function = (JSBytecodeFunction) context.eval("""
                ((text, n) => {
                  let sum = 0;
                  for (let i = 0; i < n; i++) sum = (sum + text.charCodeAt(i & 1)) | 0;
                  return sum;
                })
                """);
        Bytecode code = function.getBytecode();
        int jump = find(code, Opcode.GOTO);
        int header = jump + OpcodeCodes.SIZE_I32 + code.readI32(jump + 1);
        JSValue[] args = {new JSString("AB"), JSNumber.of(1024)};
        assertNumberValue(function.call(context, JSUndefined.INSTANCE, args), 512 * 131);
        NumericLoop plan = function.getTemplate().getCaches().sampleLoop(header, jump);
        assertThat(plan).isInstanceOf(NumericLoop.NumberCalls.class);
        assertThat(plan.result.truncate()).isTrue();
        assertThat(plan.operations).hasSize(2);
        // The peak stack holds sum, method, receiver, i and the mask.
        assertThat(plan.stackSpace).isEqualTo(5);
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        int interval = Interpreter.BACKWARD_JUMPS_PER_POLL;
        StackFrame frame = new StackFrame(function, JSUndefined.INSTANCE, args, args.length, null, null, 0);
        frame.activate(virtualMachine, null, 0, 0, false);
        frame.locals[2] = JSNumber.of(0);
        frame.locals[3] = JSNumber.of(0);
        try {
            virtualMachine.interruptCounter = interval;
            assertThat(plan.execute(frame, 0)).isZero();
            virtualMachine.interruptCounter = interval + 1;
            assertThat(plan.execute(frame, frame.stack().length - 4)).isZero();
            context.getRuntime().requestInterrupt();
            assertThatThrownBy(() -> plan.execute(frame, 0)).isInstanceOf(JSTerminationException.class);
            context.getRuntime().clearInterrupt();
            assertThat(virtualMachine.interruptCounter).isEqualTo(interval);
            virtualMachine.interruptCounter = interval + 1;
            assertNumberValue(frame.locals[2], 0);
            assertNumberValue(frame.locals[3], 0);
            assertThat(plan.execute(frame, 0)).isEqualTo(interval);
            assertThat(virtualMachine.interruptCounter).isEqualTo(1);
            assertNumberValue(frame.locals[2], interval / 2 * 131);
            assertNumberValue(frame.locals[3], interval);
            virtualMachine.interruptCounter = 10000;
            try (JSContext foreign = context.getRuntime().createContext()) {
                context.getGlobalObject().set("other", foreign.eval("String.prototype.charCodeAt"));
                context.eval("String.prototype.charCodeAt = other");
                assertThat(plan.execute(frame, 0)).isEqualTo(-1);
                assertNumberValue(frame.locals[3], interval);
            }
        } finally {
            context.getRuntime().clearInterrupt();
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testStringIndexConversionAndCodeUnits() {
        assertStringWithJavet("""
                function sum(text, n, offset) {
                  let total = 0;
                  for (let i = 0; i < n; ++i) total = (total + text.charCodeAt((i & 3) + offset)) | 0;
                  return total;
                }
                const log = [-0.75, NaN, -0, 0.9, 1.1, Infinity, -Infinity, 2 ** 40, -2].map(
                  offset => sum('A😀Ω', 1795, offset));
                let calls = 0;
                log.push(sum('x', 1031, {valueOf() { calls++; return 0; }}), calls);
                log.push(sum('', 1011, 0), sum(new String('box'), 1068, 0));
                log.join()
                """, """
                function make(text) {
                  return (n, floor) => {
                    let s = 0;
                    for (let i = n; i > floor; --i) s = s * 0.5 + text.charCodeAt(i & 1);
                    return s;
                  };
                }
                const a = make('xy'), b = make('😃'), c = make('a');
                [a(512, 0), b(513, 0), a(768, 0), b(1281, 0), c(1025, 0), a(1536, 0)].join()
                """);
    }

    @Test
    public void testStringIndexLookupAndFallback() {
        assertStringWithJavet("""
                function run(text, n) {
                  let sum = 0;
                  for (let i = 0; i < n; i++) sum = (sum + text.unit(i & 1)) | 0;
                  return sum;
                }
                const p = String.prototype, original = p.charCodeAt, log = [];
                p.unit = original;
                try {
                  log.push(run('AZ', 1024));
                  p.unit = p.codePointAt;
                  log.push(run('😀', 1030));
                  let calls = 0;
                  p.unit = function(i) { calls++; return i + 9; };
                  log.push(run('AZ', 1030), calls);
                  p.unit = original;
                  log.push(run('AZ', 4096));
                  let reads = 0;
                  Object.defineProperty(p, 'unit', {configurable: true, get() {
                    if (++reads === 779) throw 'stop';
                    return original;
                  }});
                  try { run('AZ', 1030); } catch (e) { log.push(e, reads); }
                  const proxy = new Proxy({}, {get() { ++reads; return i => 7 - i; }});
                  log.push(run(proxy, 1024), reads);
                } finally { delete p.unit; }
                log.join()
                """, """
                function run(text, n) {
                  let s = 0, calls = 0;
                  for (let i = 0; i < n; i++) s = s + text.charCodeAt(i & 1, ++calls);
                  for (let i = 0; i < n; i++) s = s + text.charCodeAt(text.charCodeAt(i & 1) & 1);
                  for (let i = 0; i < n; i++) s = s + text.charCodeAt();
                  return [s, calls].join();
                }
                run('AB', 1201)
                """);
    }

    @Test
    public void testUnaryBatchGuards() {
        disableGeneratedCode();
        JSBytecodeFunction function = (JSBytecodeFunction) context.eval("""
                (n => {
                  let s = 0;
                  for (let i = 0; i < n; i++) s += Math.floor(Math.sqrt(i));
                  return s;
                })
                """);
        Bytecode code = function.getBytecode();
        int jump = find(code, Opcode.GOTO);
        int header = jump + OpcodeCodes.SIZE_I32 + code.readI32(jump + 1);
        // Warm both the ordinary call sites and the decoded loop.
        JSValue[] args = {JSNumber.of(32768)};
        assertNumberValue(function.call(context, JSUndefined.INSTANCE, args), 3938017);
        NumericLoop plan = function.getTemplate().getCaches().sampleLoop(header, jump);
        assertThat(plan).isInstanceOf(NumericLoop.NumberCalls.class);
        // The sum, two method/receiver pairs and the argument are live at the inner call.
        assertThat(plan.stackSpace).isEqualTo(6);
        assertThat(plan.handlerCost).isEqualTo(2);
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        int interval = Interpreter.BACKWARD_JUMPS_PER_POLL;
        StackFrame frame = new StackFrame(function, JSUndefined.INSTANCE, args, args.length, null, null, 0);
        frame.activate(virtualMachine, null, 0, 0, false);
        frame.locals[1] = JSNumber.of(0);
        frame.locals[2] = JSNumber.of(0);
        try {
            virtualMachine.interruptCounter = 2 * interval;
            assertThat(plan.execute(frame, 0)).isZero();
            virtualMachine.interruptCounter++;
            assertThat(plan.execute(frame, frame.stack().length - 5)).isZero();
            context.getRuntime().requestInterrupt();
            assertThatThrownBy(() -> plan.execute(frame, 0)).isInstanceOf(JSTerminationException.class);
            context.getRuntime().clearInterrupt();
            assertThat(virtualMachine.interruptCounter).isEqualTo(2 * interval);
            assertNumberValue(frame.locals[1], 0);
            assertNumberValue(frame.locals[2], 0);
            virtualMachine.interruptCounter++;
            assertThat(plan.execute(frame, 0)).isEqualTo(interval);
            assertThat(virtualMachine.interruptCounter).isEqualTo(1);
            assertNumberValue(frame.locals[1], 2600);
            assertNumberValue(frame.locals[2], interval);
            try (JSContext foreign = context.getRuntime().createContext()) {
                JSObject math = (JSObject) context.eval("Math");
                math.set("floor", foreign.eval("Math.floor"));
                virtualMachine.interruptCounter = 10000;
                assertThat(plan.execute(frame, 0)).isEqualTo(-1);
                assertThat(virtualMachine.interruptCounter).isEqualTo(10000);
                assertNumberValue(frame.locals[1], 2600);
                assertNumberValue(frame.locals[2], interval);
            }
        } finally {
            context.getRuntime().clearInterrupt();
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testUnaryLookupAndFallback() {
        assertStringWithJavet("""
                globalThis.ops = {outer: Math.floor, inner: Math.sqrt};
                function sum(n) {
                  let s = 0;
                  for (let i = 0; i < n; i++) s += ops.outer(ops.inner(i));
                  return s;
                }
                const log = [sum(32768)];
                ops.outer = Math.ceil;
                log.push(sum(1537));
                let calls = 0;
                ops.inner = function(x) { ++calls; return this === ops ? x * 2 : -1; };
                log.push(sum(1537), calls);
                ops.inner = Math.sqrt;
                let reads = 0;
                // Allow the loop to retry after the previous guard failure before the getter throws.
                Object.defineProperty(ops, 'outer', {get() {
                  if (++reads === 2600) throw 'stop';
                  return Math.floor;
                }});
                try { sum(3073); } catch (e) { log.push(e, reads); }
                globalThis.ops = new Proxy({outer: Math.abs, inner: Math.sign}, {
                  get(t, key) { ++reads; return t[key]; }
                });
                log.push(sum(3073), reads);
                log.join()
                """, """
                globalThis.tools = Math;
                function run(n, x) {
                  let s = 0;
                  for (let i = 0; i < n; i++) s = (s + tools.abs(x)) | 0;
                  return s;
                }
                const log = [run(32768, -3)];
                let calls = 0;
                log.push(run(1280, {valueOf() { ++calls; return -7; }}), calls);
                Object.defineProperty(globalThis, 'tools', {get() { ++calls; return Math; }});
                log.push(run(3073, 5), calls);
                log.join()
                """, """
                function sum(n, shadow) {
                  if (shadow) eval("var Math = {abs(x) { return x + 3; }}");
                  let s = 0;
                  for (let i = 0; i < n; i++) s += Math.abs(i);
                  return s;
                }
                const log = [sum(32768, false), sum(1537, true), sum(3073, false)];
                log.join()
                """);
    }

    @Test
    public void testUnaryNumericExpressions() {
        assertStringWithJavet("""
                function run(n, x) {
                  let a = 0, b = 0, c = 0;
                  for (let i = 0; i < n; i++) a = (a + Math.ceil(Math.sqrt(i + x) * 2) + Math.sign(i - x)) | 0;
                  for (let i = n; i > 0; --i) b = Math.sign(Math.ceil(x));
                  for (let i = 0; i < n; i++) c = Math.abs(Math.floor(Math.sqrt(i)));
                  return [a, b, Object.is(b, -0), c].join();
                }
                [0, -0, -0.5, 1.25, Infinity, -Infinity, NaN].map(x => run(32768, x)).join('|')
                """);
    }

    private void warmFieldWrite(JSBytecodeFunction loop, JSNumber value) {
        // Four poll intervals per invocation, enough to finish the write profile on this site.
        JSArray array = (JSArray) context.eval("new Array(1024).fill({x: 0})");
        for (int run = 0; run < 1100; run++) {
            loop.call(context, JSUndefined.INSTANCE, array, JSNumber.of(1024), value);
        }
    }

    private static int find(Bytecode code, Opcode expected) {
        for (int pc = 0; pc < code.getLength();) {
            Opcode opcode = Opcode.decode(code.getInstructions()[pc]);
            if (opcode == expected) {
                return pc;
            }
            pc += opcode.getSize();
        }
        throw new AssertionError(expected);
    }

}
