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

import com.caoccao.qjs4j.compilation.compiler.BytecodeEmitter;
import com.caoccao.qjs4j.core.*;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The handlers of opcodes the interpreter runs inline. Each handler is still the opcode's whole implementation, offered
 * by {@link Opcode#getHandler()}, so it is run here directly on an activated frame.
 */
public class InlineOpcodeHandlerTest extends OpcodeTest {
    private StackFrame activate(BytecodeEmitter emitter, int localCount, JSValue thisArg) {
        JSBytecodeFunction function = new JSBytecodeFunction(context, emitter.build(localCount), "handlers", 0,
                JSValue.NO_ARGS, null, true, false, false, false, true, "function handlers() { [bytecode] }");
        VirtualMachine vm = context.getVirtualMachine();
        int base = vm.valueStack.getStackTop();
        StackFrame frame = new StackFrame(function, thisArg, JSValue.NO_ARGS, 0, vm.getCurrentFrame(),
                JSUndefined.INSTANCE, base);
        frame.activate(vm, vm.getCurrentFrame(), base, base, context.isStrictMode());
        frame.sp = base;
        vm.currentFrame = frame;
        return frame;
    }

    @Test
    public void testArrayElementConsumesOnlyACachedField() {
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitOpcode(Opcode.GET_ARRAY_EL);
        int field = emitter.currentOffset();
        emitter.emitOpcodeAtom(Opcode.GET_FIELD, "x");
        int end = emitter.currentOffset();
        emitter.emitOpcode(Opcode.RETURN);
        JSObject point = context.createJSObject();
        point.set("x", JSNumber.of(7));
        JSArray array = context.createJSArray(point);
        StackFrame frame = activate(emitter, 0, JSUndefined.INSTANCE);
        frame.push(array);
        frame.push(JSNumber.of(0));
        PropertyOpcodes.handleGetArrayEl(Opcode.GET_ARRAY_EL, frame);
        assertThat(frame.pc).isEqualTo(field);
        assertThat(frame.sp).isEqualTo(frame.frameStackBase + 1);
        assertThat(frame.pop()).isSameAs(point);

        assertNumberValue(frame.caches.getFieldReadCache(0).recordGet(context, point), 7);
        point.set("x", JSNumber.of(9));
        frame.pc = 0;
        frame.push(array);
        frame.push(JSNumber.of(0));
        PropertyOpcodes.handleGetArrayEl(Opcode.GET_ARRAY_EL, frame);
        assertThat(frame.sp).isEqualTo(frame.frameStackBase + 1);
        if (Runtime.version().feature() < 25) {
            assertThat(frame.pc).isEqualTo(end);
            assertNumberValue(frame.peek(0), 9);
        } else {
            assertThat(frame.pc).isEqualTo(field);
            assertThat(frame.peek(0)).isSameAs(point);
        }
    }

    @Test
    public void testArrayElementWithReceiverLeavesCachedFieldForDispatch() {
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitOpcode(Opcode.GET_ARRAY_EL2);
        int field = emitter.currentOffset();
        emitter.emitOpcodeAtom(Opcode.GET_FIELD, "x");
        emitter.emitOpcode(Opcode.RETURN);
        JSObject point = context.createJSObject();
        point.set("x", JSNumber.of(7));
        JSArray array = context.createJSArray(point);
        StackFrame frame = activate(emitter, 0, JSUndefined.INSTANCE);
        assertNumberValue(frame.caches.getFieldReadCache(0).recordGet(context, point), 7);
        frame.push(array);
        frame.push(JSNumber.of(0));
        PropertyOpcodes.handleGetArrayEl2(Opcode.GET_ARRAY_EL2, frame);
        assertThat(frame.pc).isEqualTo(field);
        assertThat(frame.sp).isEqualTo(frame.frameStackBase + 2);
        assertThat(frame.peek(0)).isSameAs(point);
        assertThat(frame.peek(1)).isSameAs(array);
    }

    @Test
    public void testBigIntLiteralChainStopsAtZeroDivisor() {
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitIntOperand(Opcode.PUSH_BIGINT_I32, 3);
        emitter.emitOpcode(Opcode.MUL);
        emitter.emitIntOperand(Opcode.PUSH_BIGINT_I32, 1);
        emitter.emitOpcode(Opcode.ADD);
        emitter.emitIntOperand(Opcode.PUSH_BIGINT_I32, 0);
        int division = emitter.currentOffset();
        emitOpcodes(emitter, Opcode.DIV, Opcode.RETURN);

        StackFrame frame = activate(emitter, 0, JSUndefined.INSTANCE);
        frame.push(new JSBigInt(7));
        VirtualMachine vm = context.getVirtualMachine();
        int saved = vm.interruptCounter;
        try {
            vm.interruptCounter = 6;
            Opcode.PUSH_BIGINT_I32.getHandler().call(Opcode.PUSH_BIGINT_I32, frame);
            assertThat(frame.pc).isEqualTo(division);
            assertThat(frame.sp).isEqualTo(frame.frameStackBase + 2);
            assertThat(frame.peek(1)).isEqualTo(new JSBigInt(22));
            assertThat(frame.peek(0)).isEqualTo(new JSBigInt(0));
            assertThat(vm.interruptCounter).isEqualTo(2);
        } finally {
            vm.interruptCounter = saved;
        }
    }

    @Test
    public void testClosingAndReenteringALocalsScope() {
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitIntOperand(Opcode.CLOSE_LOC, 0);
        emitter.emitIntOperand(Opcode.SET_LOC_UNINITIALIZED, 0);
        StackFrame frame = activate(emitter, 1, JSUndefined.INSTANCE);
        frame.locals[0] = JSNumber.of(5);
        VarRef captured = frame.getOrCreateLocalVarRef(0);

        Opcode.CLOSE_LOC.getHandler().call(Opcode.CLOSE_LOC, frame);
        assertThat(frame.pc).isEqualTo(3);
        assertThat(captured.isOpen()).isFalse();
        assertThat(captured.get()).isEqualTo(JSNumber.of(5));

        VarRef recaptured = frame.getOrCreateLocalVarRef(0);
        Opcode.SET_LOC_UNINITIALIZED.getHandler().call(Opcode.SET_LOC_UNINITIALIZED, frame);
        assertThat(frame.pc).isEqualTo(6);
        assertThat(recaptured.isOpen()).isFalse();
        assertThat(frame.locals[0]).isSameAs(VirtualMachine.UNINITIALIZED_MARKER);
    }

    @Test
    public void testPushingThisAndReturningIt() {
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitOpcode(Opcode.PUSH_THIS);
        emitter.emitOpcode(Opcode.RETURN);
        JSString receiver = new JSString("receiver");
        VirtualMachine vm = context.getVirtualMachine();
        StackFrame caller = vm.getCurrentFrame();
        StackFrame frame = activate(emitter, 0, receiver);
        int base = frame.sp;

        Opcode.PUSH_THIS.getHandler().call(Opcode.PUSH_THIS, frame);
        assertThat(frame.pc).isEqualTo(1);
        assertThat(frame.sp).isEqualTo(base + 1);
        assertThat(frame.peek(0)).isSameAs(receiver);

        Opcode.RETURN.getHandler().call(Opcode.RETURN, frame);
        assertThat(frame.opcodeRequestedReturn).isTrue();
        assertThat(frame.returnValue).isSameAs(receiver);
        assertThat(vm.valueStack.getStackTop()).isEqualTo(base);
        assertThat(vm.getCurrentFrame()).isSameAs(caller);
    }

    @Test
    public void testReturnUndefined() {
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitOpcode(Opcode.PUSH_TRUE);
        emitter.emitOpcode(Opcode.DROP);
        emitter.emitOpcode(Opcode.RETURN_UNDEF);
        assertThat(execute(emitter, 0)).isSameAs(JSUndefined.INSTANCE);
    }

    @Test
    public void testTypedArrayStorePreservesAssignmentAndPoll() {
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitOpcode(Opcode.GET_ARRAY_EL);
        emitter.emitOpcodeConstant(Opcode.PUSH_CONST, JSNumber.of(0.5));
        emitter.emitOpcode(Opcode.MUL);
        emitter.emitIntOperand(Opcode.GET_LOC, 0);
        emitter.emitOpcode(Opcode.ADD);
        emitter.emitIntOperand(Opcode.PUSH_I32, 511);
        emitter.emitOpcode(Opcode.AND);
        emitter.emitOpcode(Opcode.PUT_ARRAY_EL);
        int end = emitter.currentOffset();
        emitter.emitOpcode(Opcode.RETURN);
        StackFrame frame = activate(emitter, 1, JSUndefined.INSTANCE);
        JSUint8Array target = context.createJSUint8Array(1);
        JSFloat64Array source = context.createJSFloat64Array(1);
        source.setElement(0, 6);
        frame.locals[0] = JSNumber.of(256);
        VirtualMachine vm = frame.virtualMachine;
        int saved = vm.interruptCounter;
        try {
            for (int budget = 1; budget <= 2; budget++) {
                frame.pc = 0;
                frame.sp = frame.frameStackBase;
                frame.push(target);
                frame.push(JSNumber.of(0));
                frame.push(source);
                frame.push(JSNumber.of(0));
                vm.interruptCounter = budget;
                PropertyOpcodes.handleGetArrayEl(Opcode.GET_ARRAY_EL, frame);
                assertThat(vm.interruptCounter).isEqualTo(1);
                if (budget == 1) {
                    assertThat(frame.pc).isEqualTo(1);
                    assertThat(frame.sp).isEqualTo(frame.frameStackBase + 3);
                    assertNumberValue(frame.peek(0), 6);
                    assertThat(target.getElement(0)).isZero();
                } else {
                    assertThat(frame.pc).isEqualTo(end);
                    assertThat(frame.sp).isEqualTo(frame.frameStackBase + 1);
                    assertNumberValue(frame.peek(0), 259);
                    assertThat(target.getElement(0)).isEqualTo(3);
                }
            }
        } finally {
            vm.interruptCounter = saved;
        }
    }
}
