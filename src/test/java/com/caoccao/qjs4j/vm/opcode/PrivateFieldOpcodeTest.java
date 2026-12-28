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

package com.caoccao.qjs4j.vm.opcode;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import com.caoccao.qjs4j.vm.Interpreter;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VirtualMachine;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class PrivateFieldOpcodeTest extends BaseJavetTest {
    @Test
    public void testAccessorsAndCoercionRunOnce() {
        assertStringWithJavet("""
                const log = [];
                class Counter {
                  n = 2;
                  get #value() { log.push('read'); return this.n; }
                  set #value(v) { log.push('write', v); this.n = v; }
                  inc() { return ++this.#value; }
                  dec() { return this.#value--; }
                }
                const c = new Counter();
                log.push(c.inc(), c.dec(), c.n);
                log.join()
                """, """
                const log = [];
                class Counter {
                  #n;
                  constructor(value) { this.#n = value; }
                  inc() { return ++this.#n; }
                  read() { return this.#n; }
                  postThenRead() { this.#n++; return this.#n; }
                  preThenRead() { --this.#n; return this.#n; }
                }
                const c = new Counter({ valueOf() { log.push('convert'); return '4'; } });
                log.push(c.inc(), c.postThenRead(), c.preThenRead(), c.read());
                const value = { valueOf() { log.push('throw'); throw 42; } };
                const d = new Counter(value);
                try { d.inc(); } catch (e) { log.push(e, d.read() === value); }
                log.join()
                """);
    }

    @Test
    public void testAssignmentsAndCompoundOperations() {
        assertStringWithJavet("""
                class Box {
                  #data;
                  set(value) { return this.#data = value; }
                  read() { return this.#data; }
                  add(value) { return this.#data += value; }
                  init(value) { return this.#data ??= value; }
                  copy(box) { this.#data = box.#data; return box.#data; }
                }
                const a = new Box(), b = new Box();
                const result = [a.init(4), a.init(5), a.add(6), b.copy(a), b.read()];
                result.push(a.set(null), a.read() === null, a.set(undefined) === undefined);
                result.push(a.set(b) === b, a.read() === b, b.set(0), b.init(42));
                result.join()
                """);
    }

    @Test
    public void testDepthBeforeUpdate() {
        context.setMaxCallDepth(2);
        context.eval("""
                class Counter {
                  #count = 0;
                  inc() { return ++this.#count; }
                  read() { return this.#count; }
                }
                const c = new Counter();
                function nested() { return c.inc(); }
                """);
        assertEvalString("try { nested(); } catch (e) { e.name + ':' + c.read(); }", "RangeError:0");
        assertEvalNumber("c.inc(); c.read()", 1);
    }

    @Test
    public void testDirectMethodChecksBudgetBeforeWriting() {
        JSObject receiver = (JSObject) context.eval("""
                class Counter {
                  #n = 7;
                  inc() { return ++this.#n; }
                  dec() { --this.#n; }
                  read() { return this.#n; }
                }
                new Counter()
                """);
        JSBytecodeFunction increment = (JSBytecodeFunction) receiver.get("inc");
        JSBytecodeFunction decrement = (JSBytecodeFunction) receiver.get("dec");
        JSBytecodeFunction read = (JSBytecodeFunction) receiver.get("read");
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int base = virtualMachine.valueStack.getStackTop();
        StackFrame caller = new StackFrame(increment, receiver, JSValue.NO_ARGS, 0, null, JSUndefined.INSTANCE, base);
        caller.activate(virtualMachine, null, base, base, false);
        caller.sp = base;
        int cost = 2 + increment.getBytecode().getLength() / Interpreter.CODE_BYTES_PER_COUNT;
        virtualMachine.interruptCounter = cost;
        caller.push(increment);
        caller.push(receiver);
        virtualMachine.valueStack.setStackTop(caller.sp);
        context.getRuntime().requestInterrupt();
        try {
            assertThatThrownBy(() -> CallOpcodes.callBytecode(caller, increment, receiver, 0, base))
                    .isInstanceOf(JSTerminationException.class).hasMessage("execution interrupted");
        } finally {
            context.getRuntime().clearInterrupt();
        }
        assertThat(virtualMachine.valueStack.getStackTop()).isEqualTo(base);
        // A full call would copy this extra argument into the VM's reusable buffer.
        JSValue[] buffer = virtualMachine.borrowArgsBuffer(1);
        buffer[0] = JSUndefined.INSTANCE;
        caller.sp = base;
        caller.push(increment);
        caller.push(receiver);
        caller.push(JSNumber.of(42));
        virtualMachine.valueStack.setStackTop(caller.sp);
        virtualMachine.interruptCounter = cost + 1;
        assertNumberValue(CallOpcodes.callBytecode(caller, increment, receiver, 1, base), 8);
        assertThat(buffer[0]).isSameAs(JSUndefined.INSTANCE);
        assertThat(virtualMachine.valueStack.getStackTop()).isEqualTo(base);
        assertThat(caller.stack()[base + 2]).isNull();
        assertThat(virtualMachine.interruptCounter).isEqualTo(1);
        assertThat(virtualMachine.getLastConstructorThisArg()).isSameAs(receiver);
        virtualMachine.interruptCounter = VirtualMachine.INTERRUPT_CHECK_INTERVAL;
        caller.stack()[base + 2] = context.createJSObject();
        assertThat(ClassPropertyOpcodes.tryPrivateMethod(caller, decrement, receiver, base))
                .isSameAs(JSUndefined.INSTANCE);
        assertThat(caller.stack()[base + 2]).isNull();
        assertNumberValue(ClassPropertyOpcodes.tryPrivateMethod(caller, read, receiver, base), 7);
    }

    @Test
    public void testDirectMethodUsesCalleeReceiverAndName() {
        assertStringWithJavet("""
                class Counter {
                  #n = 1;
                  inc() { return ++this.#n; }
                  read() { return this.#n; }
                  incrementer() { return () => ++this.#n; }
                  withDefault(n = this.inc()) { return ++this.#n; }
                }
                const a = new Counter(), b = new Counter();
                const log = [a.inc.call(b, 5), a.incrementer().call(b), a.withDefault()];
                try { a.inc.call({}); } catch (e) { log.push(e.name); }
                log.push(a.read(), b.read());
                log.join()
                """);
    }

    @Test
    public void testNameAndDataFieldShareOneDispatch() {
        JSObject receiver = (JSObject) context.eval("""
                class Box {
                  #value = 7;
                  read() { return this.#value; }
                }
                new Box()
                """);
        JSBytecodeFunction read = (JSBytecodeFunction) receiver.get("read");
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int base = virtualMachine.valueStack.getStackTop();
        StackFrame frame = new StackFrame(read, receiver, JSValue.NO_ARGS, 0, null, JSUndefined.INSTANCE, base);
        frame.activate(virtualMachine, null, base, base, false);
        frame.sp = base;
        Opcode.PUSH_THIS.getHandler().call(Opcode.PUSH_THIS, frame);
        assertThat(Opcode.decode(frame.instructions[frame.pc])).isEqualTo(Opcode.PUSH_CONST);
        frame.stack()[frame.sp] = context.createJSObject();
        Opcode.PUSH_CONST.getHandler().call(Opcode.PUSH_CONST, frame);
        assertThat(Opcode.decode(frame.instructions[frame.pc])).isEqualTo(Opcode.RETURN);
        assertThat(frame.sp).isEqualTo(base + 1);
        assertThat(frame.stack()[frame.sp]).isNull();
        assertNumberValue(frame.peek(0), 7);
        Opcode.RETURN.getHandler().call(Opcode.RETURN, frame);
    }

    @Test
    public void testNumericPrefixUpdateUsesOneNamePush() {
        JSObject receiver = (JSObject) context.eval("""
                class Counter {
                  #n = 2147483647;
                  next() { return ++this.#n; }
                  read() { return this.#n; }
                }
                const counter = new Counter();
                counter
                """);
        JSBytecodeFunction next = (JSBytecodeFunction) receiver.get("next");
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int base = virtualMachine.valueStack.getStackTop();
        StackFrame frame = new StackFrame(next, receiver, JSValue.NO_ARGS, 0, null, JSUndefined.INSTANCE, base);
        frame.activate(virtualMachine, null, base, base, false);
        frame.sp = base;
        Opcode.PUSH_THIS.getHandler().call(Opcode.PUSH_THIS, frame);
        Opcode.DUP.getHandler().call(Opcode.DUP, frame);
        assertThat(Opcode.decode(frame.instructions[frame.pc])).isEqualTo(Opcode.PUSH_CONST);
        frame.stack()[frame.sp] = context.createJSObject();
        Opcode.PUSH_CONST.getHandler().call(Opcode.PUSH_CONST, frame);
        assertThat(Opcode.decode(frame.instructions[frame.pc])).isEqualTo(Opcode.RETURN);
        assertThat(frame.sp).isEqualTo(base + 1);
        assertNumberValue(frame.peek(0), 2147483648L);
        assertThat(frame.stack()[frame.sp]).isNull();
        assertThat(frame.stack()[frame.sp + 1]).isNull();
        Opcode.RETURN.getHandler().call(Opcode.RETURN, frame);
        assertEvalNumber("counter.read()", 2147483648L);
    }

    @Test
    public void testOperandStackLimitBeforeWrite() {
        try (JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setMaxOperandStackSize(8));
                JSContext limited = runtime.createContext()) {
            assertThat(limited.eval("""
                    class Counter {
                      #n = 0;
                      pre() { return ++this.#n; }
                      post() { return this.#n++; }
                      read() { return this.#n; }
                    }
                    const c = new Counter();
                    function take() {}
                    let log = '';
                    try { take(1, 2, 3, c.pre()); } catch (e) { log += e.name; }
                    try { take(1, 2, c.post()); } catch (e) { log += e.name; }
                    log += ':' + c.read();
                    try { take(1, 2, c.pre()); take(1, c.post()); } catch (e) { log += e.name; }
                    log + ':' + c.read()
                    """).toString()).isEqualTo("RangeErrorRangeError:0:2");
        }
    }

    @Test
    public void testPrivateNamesBelongToOneClassEvaluation() {
        assertStringWithJavet("""
                const make = () => class {
                  #n = 10;
                  inc() { return ++this.#n; }
                  read() { return this.#n; }
                  arrow() { return () => this.#n; }
                };
                const A = make(), B = make();
                const a = new A(), b = new B(), log = [a.inc(), b.read()];
                b.fromA = a.inc;
                b.captured = a.arrow();
                log.push(b.captured());
                try { b.fromA(); } catch (e) { log.push(e.name); }
                try { Object.create(a).inc(); } catch (e) { log.push(e.name); }
                try { new Proxy(a, {}).inc(); } catch (e) { log.push(e.name); }
                class Derived extends A { #n = 4; dec() { return --this.#n; } }
                const d = new Derived();
                log.push(d.dec(), d.inc(), d.read(), a.read(), b.read());
                log.join()
                """);
    }

    @Test
    public void testUpdateResultsAndNumericBoundaries() {
        assertStringWithJavet(
                """
                        class Counter {
                          #n;
                          constructor(n) { this.#n = n; }
                          inc() { return ++this.#n; }
                          dec() { return --this.#n; }
                          postInc() { return this.#n++; }
                          postDec() { return this.#n--; }
                          up() { this.#n++; }
                          down() { --this.#n; }
                          read() { return this.#n; }
                        }
                        const log = [];
                        for (const n of [2147483647, -2147483648, -0, 0.5, NaN, Infinity, 2147483647n, -2147483648n, 2n ** 90n]) {
                          const c = Object.freeze(new Counter(n));
                          log.push(Object.is(c.postInc(), n), c.read(), c.postDec(), c.dec(), c.inc(123));
                          log.push(typeof c.up(), c.read(), typeof c.down(), c.read(), typeof c.read());
                        }
                        log.join()
                        """);
    }
}
