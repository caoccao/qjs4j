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

import com.caoccao.qjs4j.compilation.compiler.BytecodeEmitter;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.vm.CallFrame;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VarRef;
import com.caoccao.qjs4j.vm.VirtualMachine;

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
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int base = virtualMachine.valueStack.getStackTop();
        StackFrame frame = new StackFrame(function, thisArg, JSValue.NO_ARGS, 0, virtualMachine.getCurrentFrame(),
                JSUndefined.INSTANCE, base);
        frame.activate(virtualMachine, virtualMachine.getCurrentFrame(), base, base, context.isStrictMode());
        frame.sp = base;
        virtualMachine.currentFrame = frame;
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
        VirtualMachine virtualMachine = context.getVirtualMachine();
        int saved = virtualMachine.interruptCounter;
        try {
            virtualMachine.interruptCounter = 6;
            Opcode.PUSH_BIGINT_I32.getHandler().call(Opcode.PUSH_BIGINT_I32, frame);
            assertThat(frame.pc).isEqualTo(division);
            assertThat(frame.sp).isEqualTo(frame.frameStackBase + 2);
            assertThat(frame.peek(1)).isEqualTo(new JSBigInt(22));
            assertThat(frame.peek(0)).isEqualTo(new JSBigInt(0));
            assertThat(virtualMachine.interruptCounter).isEqualTo(2);
        } finally {
            virtualMachine.interruptCounter = saved;
        }
    }

    @Test
    public void testBigIntLiteralPreservesAdjacentArgument() {
        JSBigInt key = new JSBigInt(42);
        context.getGlobalObject().set("key", key);
        context.getGlobalObject().set("first",
                new JSNativeFunction(context, "first", 2, (context, receiver, args) -> args[0]));
        assertThat(context.eval("""
                first(key, 1n)
                """)).isSameAs(key);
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
    public void testComputedStringReadAfterNullNativeGetter() {
        int[] calls = {0};
        context.getGlobalObject().set("hostGetter",
                new JSNativeFunction(context, "hostGetter", 0, (context, receiver, args) -> {
                    calls[0]++;
                    return null;
                }));
        assertNumberValue(context.eval("""
                (() => {
                  const o = Object.create({ get x() { return this.y; } });
                  o.y = 42;
                  Object.defineProperty(o, 'x', { get: hostGetter });
                  function read(obj, key) { return obj[key]; }
                  return read(o, 'x');
                })()
                """), 42);
        assertThat(calls[0]).isEqualTo(1);
    }

    @Test
    public void testComputedStringReadKeepsReceiver() {
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitOpcode(Opcode.GET_ARRAY_EL2);
        int next = emitter.currentOffset();
        emitter.emitOpcode(Opcode.RETURN);
        JSObject receiver = context.createJSObject();
        receiver.set("x", JSNumber.of(7));
        StackFrame frame = activate(emitter, 0, JSUndefined.INSTANCE);
        frame.push(receiver);
        frame.push(new JSString("x"));
        PropertyOpcodes.handleGetArrayEl2(Opcode.GET_ARRAY_EL2, frame);
        assertThat(frame.pc).isEqualTo(next);
        assertThat(frame.sp).isEqualTo(frame.frameStackBase + 2);
        assertThat(frame.peek(1)).isSameAs(receiver);
        assertNumberValue(frame.peek(0), 7);
    }

    @Test
    public void testDenseWriteConsumesOnlyADiscardedResult() {
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitOpcodes(emitter, Opcode.PUT_ARRAY_EL, Opcode.DROP);
        int second = emitter.currentOffset();
        emitOpcodes(emitter, Opcode.PUT_ARRAY_EL, Opcode.RETURN);
        StackFrame frame = activate(emitter, 0, JSUndefined.INSTANCE);
        JSArray array = context.createJSArray(JSNumber.of(0));
        JSObject value = context.createJSObject();
        frame.push(array);
        frame.push(JSNumber.of(1));
        frame.push(value);
        frame.push(array);
        frame.push(JSNumber.of(0));
        frame.push(JSNumber.of(7));
        PropertyOpcodes.handlePutArrayEl(Opcode.PUT_ARRAY_EL, frame);
        assertThat(frame.pc).isEqualTo(second);
        assertThat(frame.sp).isEqualTo(frame.frameStackBase + 3);
        assertNumberValue(array.get(0), 7);

        PropertyOpcodes.handlePutArrayEl(Opcode.PUT_ARRAY_EL, frame);
        assertThat(Opcode.decode(frame.instructions[frame.pc])).isEqualTo(Opcode.RETURN);
        assertThat(frame.sp).isEqualTo(frame.frameStackBase + 1);
        assertThat(frame.peek(0)).isSameAs(value);
        assertThat(array.get(1)).isSameAs(value);
    }

    @Test
    public void testObjectBindingLoadsStopAtTheOriginalDepth() {
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitOpcodes(emitter, Opcode.TO_OBJECT, Opcode.DROP, Opcode.DROP);
        emitter.emitIntOperand(Opcode.GET_LOC_CHECK, 0);
        int second = emitter.currentOffset();
        emitter.emitIntOperand(Opcode.GET_LOC_CHECK, 1);
        int third = emitter.currentOffset();
        emitter.emitIntOperand(Opcode.GET_LOC_CHECK, 2);
        emitter.emitOpcode(Opcode.RETURN);
        StackFrame frame = activate(emitter, 3, JSUndefined.INSTANCE);
        JSObject source = context.createJSObject();
        frame.locals[0] = JSNumber.of(11);
        frame.locals[1] = VirtualMachine.UNINITIALIZED_MARKER;
        frame.locals[2] = JSNumber.of(33);
        frame.push(source);
        frame.push(source);
        OpcodeHandler.handleToObject(Opcode.TO_OBJECT, frame);
        assertThat(frame.pc).isEqualTo(second);
        assertThat(frame.sp).isEqualTo(frame.frameStackBase + 1);
        assertNumberValue(frame.pop(), 11);
        assertThat(frame.stack()[frame.frameStackBase + 1]).isNull();

        frame.pc = 0;
        frame.locals[1] = JSNumber.of(22);
        frame.push(source);
        frame.push(source);
        OpcodeHandler.handleToObject(Opcode.TO_OBJECT, frame);
        assertThat(frame.pc).isEqualTo(third);
        assertThat(frame.sp).isEqualTo(frame.frameStackBase + 2);
        assertNumberValue(frame.pop(), 22);
        assertNumberValue(frame.pop(), 11);
    }

    @Test
    public void testPushingThisAndReturningIt() {
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitOpcode(Opcode.PUSH_THIS);
        emitter.emitOpcode(Opcode.RETURN);
        JSString receiver = new JSString("receiver");
        VirtualMachine virtualMachine = context.getVirtualMachine();
        CallFrame caller = virtualMachine.getCurrentFrame();
        StackFrame frame = activate(emitter, 0, receiver);
        int base = frame.sp;

        Opcode.PUSH_THIS.getHandler().call(Opcode.PUSH_THIS, frame);
        assertThat(frame.pc).isEqualTo(1);
        assertThat(frame.sp).isEqualTo(base + 1);
        assertThat(frame.peek(0)).isSameAs(receiver);

        Opcode.RETURN.getHandler().call(Opcode.RETURN, frame);
        assertThat(frame.opcodeRequestedReturn).isTrue();
        assertThat(frame.returnValue).isSameAs(receiver);
        assertThat(virtualMachine.valueStack.getStackTop()).isEqualTo(base);
        assertThat(virtualMachine.getCurrentFrame()).isSameAs(caller);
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
        VirtualMachine virtualMachine = frame.virtualMachine;
        int saved = virtualMachine.interruptCounter;
        try {
            for (int budget = 1; budget <= 2; budget++) {
                frame.pc = 0;
                frame.sp = frame.frameStackBase;
                frame.push(target);
                frame.push(JSNumber.of(0));
                frame.push(source);
                frame.push(JSNumber.of(0));
                virtualMachine.interruptCounter = budget;
                PropertyOpcodes.handleGetArrayEl(Opcode.GET_ARRAY_EL, frame);
                assertThat(virtualMachine.interruptCounter).isEqualTo(1);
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
            virtualMachine.interruptCounter = saved;
        }
    }
}
