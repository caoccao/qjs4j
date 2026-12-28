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
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import com.caoccao.qjs4j.exceptions.JSVirtualMachineException;
import com.caoccao.qjs4j.vm.CallStack;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.bytecode.BytecodeOperands;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class HighPriorityOpcodeTest extends OpcodeTest {
    @Override
    protected boolean strict() {
        return false;
    }

    @Test
    public void testCallResultSurvivesOperandStackGrowth() {
        JSNativeFunction grow = new JSNativeFunction(context, "grow", 0, (context, receiver, args) -> {
            CallStack stack = context.getVirtualMachine().valueStack;
            int top = stack.getStackTop();
            stack.setStackTop(stack.stack.length);
            stack.push(JSUndefined.INSTANCE);
            stack.setStackTop(top);
            return JSNumber.of(41);
        });
        context.getGlobalObject().set("grow", grow);
        assertNumberValue(context.eval("1 + grow()"), 42);
        assertNumberValue(context.eval("1 + grow(...[])"), 42);
    }

    @Test
    public void testInitCtor() {
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitOpcodes(emitter, Opcode.INIT_CTOR, Opcode.RETURN);

        JSObject instance = context.createJSObject();
        assertThat(execute(emitter, 0, JSValue.NO_ARGS, instance)).isSameAs(instance);

        assertThatThrownBy(() -> execute(emitter, 0)).isInstanceOf(JSVirtualMachineException.class)
                .hasMessageContaining("class constructors must be invoked with 'new'");
    }

    @Test
    public void testInitCtorUsesTheResumedOperandStackBase() {
        JSBytecodeFunction child = (JSBytecodeFunction) context.eval("(class extends Object {})");
        VirtualMachine virtualMachine = context.getVirtualMachine();
        StackFrame frame = new StackFrame(child, JSUndefined.INSTANCE, JSValue.NO_ARGS, 0, null, child, 4);
        frame.activate(virtualMachine, null, frame.getStackBase(), frame.getStackBase(), false);

        // A suspended activation can resume above a shallower caller. Its constructed receiver now
        // lies below the original base and must still be consumed as the explicit super() result.
        frame.activate(virtualMachine, null, 0, 0, false);
        JSObject receiver = context.createJSObject();
        frame.push(receiver);
        assertThat(frame.sp).isLessThan(frame.getStackBase());
        ClassOpcodes.handleInitCtor(Opcode.INIT_CTOR, frame);
        assertThat(frame.getThisArg()).isSameAs(receiver);
        assertThat(frame.sp).isEqualTo(1);
        assertThat(frame.pop()).isSameAs(receiver);
    }

    @Test
    public void testIteratorCallAndClose() {
        AtomicInteger closeCount = new AtomicInteger(0);

        JSObject iteratorWithReturn = context.createJSObject();
        JSNativeFunction returnMethod = new JSNativeFunction(context, "return", 0, (context, thisArg, args) -> {
            closeCount.incrementAndGet();
            JSObject result = context.createJSObject();
            result.set("done", JSBoolean.TRUE);
            return result;
        });
        iteratorWithReturn.set("return", returnMethod);

        BytecodeEmitter closeEmitter = new BytecodeEmitter();
        closeEmitter.emitPushConstant(iteratorWithReturn);
        closeEmitter.emitPushConstant(JSUndefined.INSTANCE);
        closeEmitter.emitIntOperand(Opcode.PUSH_I32, 0);
        emitOpcodes(closeEmitter, Opcode.ITERATOR_CLOSE, Opcode.PUSH_TRUE, Opcode.RETURN);

        assertThat(execute(closeEmitter, 0)).isSameAs(JSBoolean.TRUE);
        assertThat(closeCount.get()).isEqualTo(1);

        JSObject iteratorWithoutThrow = context.createJSObject();
        BytecodeEmitter callEmitter = new BytecodeEmitter();
        callEmitter.emitPushConstant(iteratorWithoutThrow);
        callEmitter.emitOpcode(Opcode.UNDEFINED);
        callEmitter.emitIntOperand(Opcode.PUSH_I32, 0);
        callEmitter.emitIntOperand(Opcode.PUSH_I32, 1);
        callEmitter.emitIntOperand(Opcode.ITERATOR_CALL, 1);
        callEmitter.emitOpcode(Opcode.RETURN);

        assertThat(execute(callEmitter, 0)).isSameAs(JSBoolean.TRUE);
    }

    @Test
    public void testIteratorNextAndGetValueDone() {
        JSObject iterator = context.createJSObject();
        JSNativeFunction nextMethod = new JSNativeFunction(context, "next", 1, (context, thisArg, args) -> {
            JSObject result = context.createJSObject();
            result.set("value", args.length > 0 ? args[0] : JSUndefined.INSTANCE);
            result.set("done", JSBoolean.FALSE);
            return result;
        });
        iterator.set("next", nextMethod);

        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitPushConstant(iterator);
        emitter.emitPushConstant(nextMethod);
        emitter.emitIntOperand(Opcode.PUSH_I32, 0);
        emitter.emitIntOperand(Opcode.PUSH_I32, 9);
        emitOpcodes(emitter, Opcode.ITERATOR_NEXT, Opcode.ITERATOR_CHECK_OBJECT, Opcode.ITERATOR_GET_VALUE_DONE,
                Opcode.DROP, Opcode.RETURN);

        assertNumberValue(execute(emitter, 0), 9);
    }

    @Test
    public void testLocAndMathOpcodes() {
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitIntOperand(Opcode.PUSH_I32, 2);
        emitter.emitIntOperand(Opcode.SET_LOC, 0);
        emitter.emitOpcode(Opcode.DROP);
        emitter.emitGetLocal(0);
        emitter.emitIntOperand(Opcode.PUSH_I32, 3);
        emitOpcodes(emitter, Opcode.POW, Opcode.LNOT, Opcode.RETURN);

        assertThat(execute(emitter, 1)).isEqualTo(JSBoolean.FALSE);
    }

    @Test
    public void testRemainderNumberOperands() {
        assertThat(context.eval("""
                [[2147483647, 3, 1], [2147483648, 3, 2], [5.5, 2, 1.5],
                 [7, 2.5, 2], [-4, 2, -0], [-0, 3, -0], [4, -2, 0],
                 [1, 0, NaN], [Infinity, 3, NaN], [3, Infinity, 3]]
                  .every(([x, y, expected]) => Object.is(x % y, expected))
                """)).isEqualTo(JSBoolean.TRUE);
    }

    @Test
    public void testSetProtoAndHomeObject() {
        JSObject prototype = context.createJSObject();
        prototype.set("marker", new JSString("ok"));
        JSObject object = context.createJSObject();

        BytecodeEmitter setProtoEmitter = new BytecodeEmitter();
        setProtoEmitter.emitPushConstant(object);
        setProtoEmitter.emitPushConstant(prototype);
        setProtoEmitter.emitOpcode(Opcode.SET_PROTO);
        setProtoEmitter.emitOpcodeAtom(Opcode.GET_FIELD, "marker");
        setProtoEmitter.emitOpcode(Opcode.RETURN);

        assertStringValue(execute(setProtoEmitter, 0), "ok");

        JSObject homeObject = context.createJSObject();
        JSNativeFunction method = new JSNativeFunction(context, "m", 0,
                (context, thisArg, args) -> JSUndefined.INSTANCE);

        BytecodeEmitter homeObjectEmitter = new BytecodeEmitter();
        homeObjectEmitter.emitPushConstant(homeObject);
        homeObjectEmitter.emitPushConstant(method);
        emitOpcodes(homeObjectEmitter, Opcode.SET_HOME_OBJECT, Opcode.NIP, Opcode.RETURN);

        execute(homeObjectEmitter, 0);
        assertThat(method.getHomeObject()).isSameAs(homeObject);
    }

    @Test
    public void testThrowErrorKinds() {
        // THROW_ERROR's second operand selects the error; the messages are V8's for the same conditions.
        String[][] expected = {{"Assignment to constant variable.", "TypeError"},
                {"Identifier 'x' has already been declared", "SyntaxError"},
                {"Cannot access 'x' before initialization", "ReferenceError"},
                {"Unsupported reference to 'super'", "ReferenceError"},
                {"The iterator does not provide a 'throw' method.", "TypeError"}, {"x", "ReferenceError"}};
        int[] kinds = {BytecodeOperands.THROW_ERROR_ASSIGN_TO_CONSTANT, BytecodeOperands.THROW_ERROR_REDECLARATION,
                BytecodeOperands.THROW_ERROR_UNINITIALIZED, BytecodeOperands.THROW_ERROR_DELETE_SUPER,
                BytecodeOperands.THROW_ERROR_ITERATOR_THROW, BytecodeOperands.THROW_ERROR_REFERENCE};
        for (int i = 0; i < kinds.length; i++) {
            BytecodeEmitter emitter = new BytecodeEmitter();
            emitter.emitOpcodeAtom(Opcode.THROW_ERROR, "x");
            emitter.emitU8(kinds[i]);
            emitter.emitOpcode(Opcode.UNDEFINED);
            emitter.emitOpcode(Opcode.RETURN);
            String[] message = expected[i];
            assertThatThrownBy(() -> execute(emitter, 0)).isInstanceOf(JSVirtualMachineException.class)
                    .hasMessage(message[0])
                    .satisfies(thrown -> assertThat(
                            ((JSVirtualMachineException) thrown).getJsError().get("name").toString())
                            .isEqualTo(message[1]));
            context.clearPendingException();
        }
        BytecodeEmitter invalidEmitter = new BytecodeEmitter();
        invalidEmitter.emitOpcodeAtom(Opcode.THROW_ERROR, "x");
        invalidEmitter.emitU8(99);
        invalidEmitter.emitOpcode(Opcode.RETURN);
        assertThatThrownBy(() -> execute(invalidEmitter, 0)).hasMessageContaining("invalid throw_error type: 99");
    }

    @Test
    public void testVarRefAndVarInitOpcodes() {
        BytecodeEmitter localRefEmitter = new BytecodeEmitter();
        localRefEmitter.emitIntOperand(Opcode.PUSH_I32, 41);
        localRefEmitter.emitPutLocal(0);
        localRefEmitter.emitIntOperand(Opcode.CLOSE_LOC, 0);
        localRefEmitter.emitGetLocal(0);
        localRefEmitter.emitIntOperand(Opcode.PUSH_I32, 1);
        localRefEmitter.emitOpcode(Opcode.ADD);
        localRefEmitter.emitIntOperand(Opcode.SET_VAR_REF, 0);
        localRefEmitter.emitOpcode(Opcode.DROP);
        localRefEmitter.emitIntOperand(Opcode.GET_VAR_REF, 0);
        localRefEmitter.emitOpcode(Opcode.RETURN);

        JSValue[] closureVariables = new JSValue[]{JSUndefined.INSTANCE};
        assertNumberValue(execute(localRefEmitter, 1, closureVariables, JSUndefined.INSTANCE), 42);

        BytecodeEmitter varInitEmitter = new BytecodeEmitter();
        varInitEmitter.emitIntOperand(Opcode.GET_VAR_REF, 0);
        varInitEmitter.emitOpcode(Opcode.DROP);
        varInitEmitter.emitIntOperand(Opcode.PUSH_I32, 7);
        varInitEmitter.emitIntOperand(Opcode.PUT_VAR_INIT, 0);
        varInitEmitter.emitIntOperand(Opcode.GET_VAR_REF, 0);
        varInitEmitter.emitOpcode(Opcode.RETURN);

        JSValue[] initialClosureVariables = new JSValue[]{JSUndefined.INSTANCE};
        assertNumberValue(execute(varInitEmitter, 0, initialClosureVariables, JSUndefined.INSTANCE), 7);
        assertNumberValue(initialClosureVariables[0], 7);

        // GET_VAR's operand is an atom. One outside the atom pool is a corrupted instruction, not a closure
        // variable index.
        for (Opcode variableOpcode : new Opcode[]{Opcode.GET_VAR, Opcode.GET_VAR_UNDEF, Opcode.PUT_VAR}) {
            BytecodeEmitter corruptEmitter = new BytecodeEmitter();
            if (variableOpcode == Opcode.PUT_VAR) {
                corruptEmitter.emitIntOperand(Opcode.PUSH_I32, 1);
            }
            corruptEmitter.emitIntOperand(variableOpcode, 0);
            corruptEmitter.emitOpcode(Opcode.UNDEFINED);
            corruptEmitter.emitOpcode(Opcode.RETURN);
            assertThatThrownBy(() -> execute(corruptEmitter, 0, new JSValue[]{new JSNumber(5)}, JSUndefined.INSTANCE))
                    .isInstanceOf(JSTerminationException.class)
                    .hasRootCauseInstanceOf(ArrayIndexOutOfBoundsException.class);
        }
    }
}
