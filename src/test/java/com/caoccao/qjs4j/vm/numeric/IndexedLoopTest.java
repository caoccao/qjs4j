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
import com.caoccao.qjs4j.vm.opcode.Opcode;
import com.caoccao.qjs4j.vm.opcode.OpcodeCodes;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class IndexedLoopTest extends BaseJavetTest {
    @Test
    public void testBatchBoundariesAndGuards() {
        disableGeneratedCode();
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                ((out, a, b, n) => {
                  for (let i = 0; i < n; i++) out[i] = a[i] + b[i] * 2;
                })
                """);
        NumericLoop plan = decode(loop);
        assertThat(plan).isInstanceOf(NumericLoop.Indexed.class);
        int interval = Interpreter.BACKWARD_JUMPS_PER_POLL;
        int first = 2 * interval;
        int stop = first + 23;
        JSArrayBuffer buffer = context.createJSArrayBuffer(stop, 4 * interval);
        JSUint8Array source = context.createJSUint8Array(buffer, 0, -1);
        JSArray dense = (JSArray) context.eval("new Array(2048).fill(1.5)");
        JSFloat32Array target = context.createJSFloat32Array(4 * interval);
        JSValue[] args = {target, source, dense, JSNumber.of(4 * interval)};
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        try {
            StackFrame frame = new StackFrame(loop, JSUndefined.INSTANCE, args, args.length, null, null, 0);
            frame.activate(virtualMachine, null, 0, 0, false);
            frame.locals[4] = JSNumber.of(first);
            source.setElement(stop - 1, 5);
            // Two loads and one store. An interrupt due inside this interval belongs to its original handler.
            virtualMachine.interruptCounter = 3 * interval;
            assertThat(plan.execute(frame, 0)).isZero();
            virtualMachine.interruptCounter++;
            assertThat(plan.execute(frame, frame.stack().length - plan.stackSpace + 1)).isZero();
            assertThat(plan.execute(frame, 0)).isEqualTo(stop - first);
            assertThat(target.getElement(first - 1)).isZero();
            assertThat(target.getElement(first)).isEqualTo(3);
            assertThat(target.getElement(stop - 1)).isEqualTo(8);
            assertThat(target.getElement(stop)).isZero();
            assertNumberValue(frame.locals[4], stop);
            assertThat(virtualMachine.interruptCounter).isEqualTo(3 * interval + 1 - 3 * (stop - first));

            virtualMachine.interruptCounter = 10000;
            assertThat(plan.execute(frame, 0)).isEqualTo(-1);
            buffer.resize(4 * interval);
            source.setElement(stop, 4);
            assertThat(plan.execute(frame, 0)).isEqualTo(interval);
            assertThat(target.getElement(stop)).isEqualTo(7);
            buffer.detach();
            assertThat(plan.execute(frame, 0)).isEqualTo(-1);
            frame.locals[1] = context.createJSUint8Array(new JSSharedArrayBuffer(context, 2048), 0, 2048);
            assertThat(plan.execute(frame, 0)).isEqualTo(-1);
            frame.locals[1] = context.createJSBigInt64Array(2048);
            assertThat(plan.execute(frame, 0)).isEqualTo(-1);
            frame.locals[1] = dense;
            frame.locals[0] = context.createJSBigUint64Array(2048);
            assertThat(plan.execute(frame, 0)).isEqualTo(-1);
            assertNumberValue(frame.locals[4], stop + interval);
            assertThat(virtualMachine.interruptCounter).isEqualTo(10000 - 3 * interval);
        } finally {
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testInterruptWithCompactOffset() {
        disableGeneratedCode();
        JSBytecodeFunction loop = (JSBytecodeFunction) context.eval("""
                ((out, a, n) => {
                  for (let i = 0; i < n; i++) out[i] = a[(i - 3) & 31] + i;
                })
                """);
        NumericLoop plan = decode(loop);
        assertThat(plan).isInstanceOf(NumericLoop.Indexed.class);
        assertThat(plan.handlerCost).isEqualTo(3);
        int interval = Interpreter.BACKWARD_JUMPS_PER_POLL;
        int stop = 3 * interval + 11;
        JSInt32Array out = context.createJSInt32Array(4 * interval);
        JSUint8Array source = context.createJSUint8Array(32);
        source.setElement((stop - 4) & 31, 42);
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        try {
            int entry = 1 + loop.getBytecode().getLength() / Interpreter.CODE_BYTES_PER_COUNT;
            virtualMachine.interruptCounter = entry + 3 * interval + stop * 3 + 3;
            context.getRuntime().requestInterrupt();
            assertThatThrownBy(() -> loop.call(context, JSUndefined.INSTANCE, out, source, JSNumber.of(4 * interval)))
                    .isInstanceOf(JSTerminationException.class);
            assertThat(out.getElement(stop - 1)).isEqualTo(stop - 1 + 42);
            assertThat(out.getElement(stop)).isZero();
            assertThat(virtualMachine.valueStack.getStackTop()).isZero();
        } finally {
            context.getRuntime().clearInterrupt();
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testOverlappingViewsAndConversions() {
        assertStringWithJavet("""
                (() => {
                  const buf = new ArrayBuffer(2048);
                  const src = new Uint8Array(buf, 7, 1800), dst = new Uint8Array(buf, 8, 1800);
                  src[0] = 173;
                  for (let i = 0, n = 1800; i < n; i++) dst[i] = (src[i] * 7) ^ i;
                  return [dst[513], dst[1023], dst[1799]].join();
                })()
                """, """
                (() => {
                  function update(dst, src, n, scale) {
                    for (let i = 0; i < n; ++i) dst[(i - 1) & 7] = src[i & 7] * scale;
                    return Array.from(dst, v => Object.is(v, -0) ? '-0' : String(v)).join();
                  }
                  const values = [0, -0, NaN, 0.25, 0.75, -1.5, 4294967299, Infinity];
                  const types = [Int8Array, Int16Array, Int32Array, Uint8Array, Uint8ClampedArray,
                                 Uint16Array, Uint32Array, Float16Array, Float32Array, Float64Array];
                  const log = [];
                  for (const T of types) {
                    log.push(update(new T(8), values, 2049, 2));
                    log.push(update(new Array(8).fill(0), new T(values), 2049, -1));
                  }
                  return log.join('|');
                })()
                """, """
                (() => {
                  const a = new Float64Array(16), b = new Uint16Array(8), out = new Array(8).fill(0);
                  function sum(lo, n) {
                    let s = 0;
                    for (let i = n; i >= lo; --i) s = (s + a[b[i & 7]] * out[(i + 2) & 7]) | 0;
                    return s;
                  }
                  for (let i = 0, n = 1600; i < n; i++) b[i & 7] = (i * 3) & 15;
                  for (let i = 0, n = 1600; i < n; i++) a[i & 15] = i * 0.75;
                  for (let i = 0, n = 1600; i < n; i++) out[b[i & 7] & 7] = a[i & 15] + i;
                  return [sum(0, 1703), sum(1, 2189)].join();
                })()
                """);
    }

    @Test
    public void testResumeAtFirstUnconsumedAccess() {
        assertStringWithJavet("""
                (() => {
                  const a = new Array(1400).fill(2), b = new Array(1400).fill(5), log = [];
                  const x = new Uint16Array(1400), y = new Uint16Array(1400);
                  let src = a, dst = x;
                  delete a[613];
                  Object.setPrototypeOf(a, {get 613() {
                    log.push(x[612], x[613]);
                    src = b;
                    dst = y;
                    return 9;
                  }});
                  function copy(n) {
                    for (let i = 0; i < n; i++) dst[i] = src[i] + i;
                  }
                  copy(1400);
                  return [...log, x[613], x[614], y[613], y[614], y[1399]].join();
                })()
                """, """
                (() => {
                  const a = new Uint16Array(1800).fill(3), b = new Array(1800).fill(0), log = [];
                  delete b[841];
                  Object.setPrototypeOf(b, {set 841(v) { log.push(v, this[840]); throw v; }});
                  try {
                    for (let i = 0, n = 1800; i < n; ++i) b[i] = a[i] + a[(i - 1) & 15] + i;
                  } catch (e) { log.push(e, b[842]); }
                  return log.join();
                })()
                """, """
                (() => {
                  function run(src, dst, n, offset) {
                    for (let i = 0; i < n; i++) dst[i & 7] = src[i + offset] + i;
                    return dst.join();
                  }
                  const a = new Uint16Array(1027).fill(3), b = new Float64Array(8);
                  const log = [run(a, b, 1031, 0), run(a, b, 1500, 0.5)];
                  for (const [src, dst] of [[new BigInt64Array(1500), b], [a, new BigUint64Array(8)]]) {
                    try { log.push(run(src, dst, 1500, 0)); } catch (e) { log.push(e.name); }
                  }
                  return log.join('|');
                })()
                """);
    }

    @Test
    public void testSingleAccessPlansOnTypedStorage() {
        disableGeneratedCode();
        JSBytecodeFunction write = (JSBytecodeFunction) context.eval("""
                ((a, n) => { for (let i = 0; i < n; i++) a[i] = i; })
                """);
        JSBytecodeFunction read = (JSBytecodeFunction) context.eval("""
                ((a, n) => {
                  let s = 0;
                  for (let i = 0; i < n; i++) s += a[i];
                  return s;
                })
                """);
        int length = Interpreter.BACKWARD_JUMPS_PER_POLL;
        JSInt32Array array = context.createJSInt32Array(length);
        JSValue[] args = {array, JSNumber.of(length)};
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        try {
            virtualMachine.interruptCounter = 10000;
            StackFrame writer = new StackFrame(write, JSUndefined.INSTANCE, args, args.length, null, null, 0);
            writer.activate(virtualMachine, null, 0, 0, false);
            writer.locals[2] = JSNumber.of(0);
            assertThat(decode(write).execute(writer, 0)).isEqualTo(length);
            assertThat(array.getElement(length - 1)).isEqualTo(length - 1);
            StackFrame reader = new StackFrame(read, JSUndefined.INSTANCE, args, args.length, null, null, 0);
            reader.activate(virtualMachine, null, 0, 0, false);
            reader.locals[2] = JSNumber.of(0);
            reader.locals[3] = JSNumber.of(0);
            assertThat(decode(read).execute(reader, 0)).isEqualTo(length);
            assertNumberValue(reader.locals[2], length * (length - 1) / 2);
            assertThat(virtualMachine.interruptCounter).isEqualTo(10000 - 2 * length);
        } finally {
            virtualMachine.interruptCounter = saved;
        }
    }

    private static NumericLoop decode(JSBytecodeFunction loop) {
        Bytecode code = loop.getBytecode();
        for (int pc = 0; pc < code.getLength();) {
            Opcode opcode = Opcode.decode(code.getInstructions()[pc]);
            if (opcode == Opcode.GOTO) {
                int header = pc + OpcodeCodes.SIZE_I32 + code.readI32(pc + 1);
                return NumericLoopDecoder.decode(code, header, pc, loop.getTemplate().getCaches());
            }
            pc += opcode.getSize();
        }
        throw new AssertionError("Missing loop back edge");
    }
}
