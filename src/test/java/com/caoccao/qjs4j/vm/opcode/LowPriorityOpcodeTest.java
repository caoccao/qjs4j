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
import com.caoccao.qjs4j.exceptions.JSVirtualMachineException;
import com.caoccao.qjs4j.vm.bytecode.BytecodeOperands;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class LowPriorityOpcodeTest extends OpcodeTest {

    @Test
    public void testApplyEvalWithANonObjectArgumentList() {
        // The compiler always passes APPLY_EVAL an array; anything else is a TypeError from CreateListFromArrayLike.
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitPushConstant(context.getGlobalObject().get("eval"));
        emitter.emitIntOperand(Opcode.PUSH_I32, 1);
        emitter.emitIntOperand(Opcode.APPLY_EVAL, 0);
        emitter.emitOpcode(Opcode.RETURN);
        assertThatThrownBy(() -> execute(emitter, 0)).isInstanceOf(JSVirtualMachineException.class)
                .hasMessageContaining("CreateListFromArrayLike called on non-object");
    }

    @Test
    public void testClosureOpcodesCaptureArrowLexicalState() {
        JSBytecodeFunction outer = (JSBytecodeFunction) context
                .eval("(function () { return () => this.tag + arguments[0]; })");
        JSBytecodeFunction template = (JSBytecodeFunction) Arrays.stream(outer.getBytecode().getConstants())
                .filter(JSBytecodeFunction.class::isInstance).findFirst().orElseThrow();
        // The arrow captures the arguments binding of the function it is in, a local the frame running FCLOSURE has.
        int argumentsLocalIndex = template.getCaptureSourceInfos()[0];
        JSObject receiver = context.createJSObject();
        receiver.set("tag", JSNumber.of(40));
        for (Opcode opcode : new Opcode[]{Opcode.FCLOSURE, Opcode.FCLOSURE8}) {
            BytecodeEmitter emitter = new BytecodeEmitter();
            emitter.emitIntOperand(Opcode.SPECIAL_OBJECT, BytecodeOperands.SPECIAL_OBJECT_ARGUMENTS);
            emitter.emitPutLocal(argumentsLocalIndex);
            emitter.emitPushConstant(template);
            emitter.emitOpcode(Opcode.DROP);
            emitter.emitOpcode(opcode);
            if (opcode == Opcode.FCLOSURE8) {
                emitter.emitU8(0);
            } else {
                emitter.emitU32(0);
            }
            emitter.emitOpcode(Opcode.RETURN);

            JSValue result = execute(emitter, argumentsLocalIndex + 1, JSValue.NO_ARGS, receiver, JSNumber.of(2));
            assertThat(result).isInstanceOf(JSBytecodeFunction.class).isNotSameAs(template);
            JSBytecodeFunction closure = (JSBytecodeFunction) result;
            assertThat(closure.getCapturedThisArg()).isSameAs(receiver);
            assertThat(closure.getPrototype()).isSameAs(template.getPrototype());
            assertNumberValue(closure.call(context, JSUndefined.INSTANCE), 42);
        }
    }

    @Test
    public void testLowLocAndArrayOpcodes() {
        BytecodeEmitter locEmitter = new BytecodeEmitter();
        locEmitter.emitIntOperand(Opcode.PUSH_I32, 1);
        locEmitter.emitPutLocal(0);
        locEmitter.emitOpcode(Opcode.INC_LOC);
        locEmitter.emitU8(0);
        locEmitter.emitOpcode(Opcode.DEC_LOC);
        locEmitter.emitU8(0);
        locEmitter.emitIntOperand(Opcode.PUSH_I32, 5);
        locEmitter.emitOpcode(Opcode.ADD_LOC);
        locEmitter.emitU8(0);
        locEmitter.emitOpcode(Opcode.NOP);
        locEmitter.emitGetLocal(0);
        locEmitter.emitOpcode(Opcode.RETURN);

        assertNumberValue(execute(locEmitter, 1), 6);

        BytecodeEmitter stringAddLocEmitter = new BytecodeEmitter();
        stringAddLocEmitter.emitPushConstant(new JSString("a"));
        stringAddLocEmitter.emitPutLocal(0);
        stringAddLocEmitter.emitPushConstant(new JSString("b"));
        stringAddLocEmitter.emitOpcode(Opcode.ADD_LOC);
        stringAddLocEmitter.emitU8(0);
        stringAddLocEmitter.emitGetLocal(0);
        stringAddLocEmitter.emitOpcode(Opcode.RETURN);

        assertStringValue(execute(stringAddLocEmitter, 1), "ab");

        JSArray array = context.createJSArray(new JSNumber(9), new JSNumber(4));
        BytecodeEmitter getArrayEl3Emitter = new BytecodeEmitter();
        getArrayEl3Emitter.emitPushConstant(array);
        getArrayEl3Emitter.emitIntOperand(Opcode.PUSH_I32, 1);
        emitOpcodes(getArrayEl3Emitter, Opcode.GET_ARRAY_EL3, Opcode.ADD, Opcode.NIP, Opcode.RETURN);

        assertNumberValue(execute(getArrayEl3Emitter, 0), 5);

        BytecodeEmitter getArrayEl3ErrorEmitter = new BytecodeEmitter();
        getArrayEl3ErrorEmitter.emitOpcode(Opcode.UNDEFINED);
        getArrayEl3ErrorEmitter.emitPushConstant(context.createJSObject());
        emitOpcodes(getArrayEl3ErrorEmitter, Opcode.GET_ARRAY_EL3, Opcode.RETURN);

        assertThatThrownBy(() -> execute(getArrayEl3ErrorEmitter, 0)).isInstanceOf(JSVirtualMachineException.class)
                .hasMessageContaining("value has no property");
    }

    @Test
    public void testOneHandlerPerOpcode() throws IOException {
        // Two references to the same method can create different Handler objects. Check their targets instead.
        String source = Files.readString(Path.of("src/main/java/com/caoccao/qjs4j/vm/opcode/Opcode.java"));
        var handlers = Pattern.compile("\\b\\w+::\\w+(?=\\s*\\)\\s*[,;])").matcher(source).results()
                .map(MatchResult::group).toList();
        assertThat(handlers).hasSize(Opcode.values().length).doesNotHaveDuplicates();
    }

    @Test
    public void testOpcodeTableCoversEveryByte() {
        for (Opcode opcode : Opcode.values()) {
            if (opcode != Opcode.INVALID) {
                assertThat(Opcode.fromInt(opcode.getCode())).isSameAs(opcode);
                assertThat(Opcode.decode((byte) opcode.getCode())).isSameAs(opcode);
            }
        }
        assertThat(Opcode.fromInt(-1)).isSameAs(Opcode.INVALID);
        assertThat(Opcode.fromInt(256)).isSameAs(Opcode.INVALID);
        for (int code = 0; code < 256; code++) {
            assertThat(Opcode.decode((byte) code)).isSameAs(Opcode.fromInt(code)).isNotNull();
        }
    }

    @Test
    public void testShortArgAndVarRefOpcodes() {
        BytecodeEmitter argEmitter = new BytecodeEmitter();
        emitOpcodes(argEmitter, Opcode.GET_ARG0, Opcode.GET_ARG1, Opcode.ADD);
        argEmitter.emitIntOperand(Opcode.PUSH_I32, 10);
        argEmitter.emitOpcode(Opcode.PUT_ARG2);
        argEmitter.emitIntOperand(Opcode.PUSH_I32, 11);
        argEmitter.emitOpcode(Opcode.PUT_ARG0);
        argEmitter.emitIntOperand(Opcode.PUSH_I32, 12);
        argEmitter.emitOpcode(Opcode.PUT_ARG1);
        argEmitter.emitIntOperand(Opcode.PUSH_I32, 13);
        argEmitter.emitOpcode(Opcode.PUT_ARG3);
        argEmitter.emitIntOperand(Opcode.PUSH_I32, 20);
        emitOpcodes(argEmitter, Opcode.SET_ARG0, Opcode.DROP);
        argEmitter.emitIntOperand(Opcode.PUSH_I32, 21);
        emitOpcodes(argEmitter, Opcode.SET_ARG1, Opcode.DROP);
        argEmitter.emitIntOperand(Opcode.PUSH_I32, 22);
        emitOpcodes(argEmitter, Opcode.SET_ARG2, Opcode.DROP);
        argEmitter.emitIntOperand(Opcode.PUSH_I32, 23);
        emitOpcodes(argEmitter, Opcode.SET_ARG3, Opcode.DROP, Opcode.GET_ARG2, Opcode.GET_ARG3, Opcode.ADD, Opcode.ADD,
                Opcode.GET_ARG);
        argEmitter.emitU16(0);
        argEmitter.emitOpcode(Opcode.GET_ARG);
        argEmitter.emitU16(1);
        emitOpcodes(argEmitter, Opcode.ADD, Opcode.ADD);
        argEmitter.emitIntOperand(Opcode.PUSH_I32, 100);
        argEmitter.emitOpcode(Opcode.PUT_ARG);
        argEmitter.emitU16(1);
        argEmitter.emitGetLocal(1);
        argEmitter.emitOpcode(Opcode.ADD);
        argEmitter.emitIntOperand(Opcode.PUSH_I32, 200);
        argEmitter.emitOpcode(Opcode.SET_ARG);
        argEmitter.emitU16(0);
        emitOpcodes(argEmitter, Opcode.DROP, Opcode.GET_ARG0, Opcode.ADD, Opcode.RETURN);

        assertNumberValue(execute(argEmitter, 4, JSValue.NO_ARGS, JSUndefined.INSTANCE, new JSNumber(1),
                new JSNumber(2), new JSNumber(3), new JSNumber(4)), 389);

        JSValue[] closureVariables = nativeArguments(1, 2, 3, 4);
        BytecodeEmitter varRefEmitter = new BytecodeEmitter();
        emitOpcodes(varRefEmitter, Opcode.GET_VAR_REF0, Opcode.GET_VAR_REF1, Opcode.ADD);
        varRefEmitter.emitIntOperand(Opcode.PUSH_I32, 30);
        varRefEmitter.emitOpcode(Opcode.PUT_VAR_REF2);
        varRefEmitter.emitIntOperand(Opcode.PUSH_I32, 40);
        varRefEmitter.emitOpcode(Opcode.PUT_VAR_REF0);
        varRefEmitter.emitIntOperand(Opcode.PUSH_I32, 50);
        varRefEmitter.emitOpcode(Opcode.PUT_VAR_REF1);
        varRefEmitter.emitIntOperand(Opcode.PUSH_I32, 60);
        varRefEmitter.emitOpcode(Opcode.PUT_VAR_REF3);
        varRefEmitter.emitIntOperand(Opcode.PUSH_I32, 70);
        emitOpcodes(varRefEmitter, Opcode.SET_VAR_REF0, Opcode.DROP);
        varRefEmitter.emitIntOperand(Opcode.PUSH_I32, 71);
        emitOpcodes(varRefEmitter, Opcode.SET_VAR_REF1, Opcode.DROP);
        varRefEmitter.emitIntOperand(Opcode.PUSH_I32, 72);
        emitOpcodes(varRefEmitter, Opcode.SET_VAR_REF2, Opcode.DROP);
        varRefEmitter.emitIntOperand(Opcode.PUSH_I32, 73);
        emitOpcodes(varRefEmitter, Opcode.SET_VAR_REF3, Opcode.DROP, Opcode.GET_VAR_REF2, Opcode.GET_VAR_REF3,
                Opcode.ADD, Opcode.ADD);
        varRefEmitter.emitIntOperand(Opcode.GET_VAR_REF, 0);
        varRefEmitter.emitIntOperand(Opcode.GET_VAR_REF, 1);
        emitOpcodes(varRefEmitter, Opcode.ADD, Opcode.ADD);
        varRefEmitter.emitIntOperand(Opcode.PUSH_I32, 90);
        varRefEmitter.emitIntOperand(Opcode.PUT_VAR_REF, 1);
        varRefEmitter.emitIntOperand(Opcode.PUSH_I32, 80);
        varRefEmitter.emitIntOperand(Opcode.SET_VAR_REF, 0);
        emitOpcodes(varRefEmitter, Opcode.DROP, Opcode.GET_VAR_REF0, Opcode.GET_VAR_REF1, Opcode.ADD, Opcode.ADD,
                Opcode.RETURN);

        assertNumberValue(execute(varRefEmitter, 0, closureVariables, JSUndefined.INSTANCE), 459);
        assertThat(((JSNumber) closureVariables[0]).value()).isEqualTo(80);
        assertThat(((JSNumber) closureVariables[1]).value()).isEqualTo(90);
        assertThat(((JSNumber) closureVariables[2]).value()).isEqualTo(72);
        assertThat(((JSNumber) closureVariables[3]).value()).isEqualTo(73);
    }

    @Test
    public void testShortCallAndTypeCheckOpcodes() {
        JSNativeFunction sum = new JSNativeFunction(context, "sum", 3, (context, thisArg, args) -> {
            double value = 0;
            for (JSValue arg : args) {
                value += JSTypeConversions.toNumber(context, arg).value();
            }
            return new JSNumber(value);
        }, false);

        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitPushConstant(sum);
        emitter.emitOpcode(Opcode.UNDEFINED);
        emitter.emitIntOperand(Opcode.PUSH_I32, 1);
        emitter.emitOpcode(Opcode.CALL1);

        emitter.emitPushConstant(sum);
        emitter.emitOpcode(Opcode.UNDEFINED);
        emitter.emitIntOperand(Opcode.PUSH_I32, 2);
        emitter.emitIntOperand(Opcode.PUSH_I32, 3);
        emitOpcodes(emitter, Opcode.CALL2, Opcode.ADD);

        emitter.emitPushConstant(sum);
        emitter.emitOpcode(Opcode.UNDEFINED);
        emitter.emitIntOperand(Opcode.PUSH_I32, 4);
        emitter.emitIntOperand(Opcode.PUSH_I32, 5);
        emitter.emitIntOperand(Opcode.PUSH_I32, 6);
        emitOpcodes(emitter, Opcode.CALL3, Opcode.ADD);

        emitOpcodes(emitter, Opcode.UNDEFINED, Opcode.IS_UNDEFINED, Opcode.PLUS, Opcode.ADD);

        emitOpcodes(emitter, Opcode.NULL, Opcode.IS_NULL, Opcode.PLUS, Opcode.ADD);

        emitOpcodes(emitter, Opcode.UNDEFINED, Opcode.TYPEOF_IS_UNDEFINED, Opcode.PLUS, Opcode.ADD);

        emitter.emitPushConstant(sum);
        emitOpcodes(emitter, Opcode.TYPEOF_IS_FUNCTION, Opcode.PLUS, Opcode.ADD, Opcode.RETURN);

        assertNumberValue(execute(emitter, 0), 25);
    }

    @Test
    public void testShortJumpOpcodes() {
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitOpcode(Opcode.PUSH_TRUE);
        emitter.emitIntOperand(Opcode.IF_TRUE8, 5);
        emitter.emitIntOperand(Opcode.PUSH_I32, 100);

        emitter.emitOpcode(Opcode.PUSH_FALSE);
        emitter.emitIntOperand(Opcode.IF_FALSE8, 5);
        emitter.emitIntOperand(Opcode.PUSH_I32, 200);

        emitter.emitIntOperand(Opcode.PUSH_I32, 1);
        emitter.emitIntOperand(Opcode.GOTO8, 5);
        emitter.emitIntOperand(Opcode.PUSH_I32, 999);
        emitter.emitIntOperand(Opcode.PUSH_I32, 2);
        emitter.emitOpcode(Opcode.ADD);

        emitter.emitIntOperand(Opcode.GOTO16, 5);
        emitter.emitIntOperand(Opcode.PUSH_I32, 888);
        emitter.emitIntOperand(Opcode.PUSH_I32, 4);
        emitOpcodes(emitter, Opcode.ADD, Opcode.RETURN);

        assertNumberValue(execute(emitter, 0), 7);
    }

    @Test
    public void testShortLocOpcodes() {
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitIntOperand(Opcode.PUSH_I32, 10);
        emitter.emitOpcode(Opcode.PUT_LOC0);
        emitter.emitIntOperand(Opcode.PUSH_I32, 20);
        emitter.emitOpcode(Opcode.PUT_LOC1);
        emitter.emitIntOperand(Opcode.PUSH_I32, 25);
        emitter.emitOpcode(Opcode.PUT_LOC2);
        emitter.emitIntOperand(Opcode.PUSH_I32, 30);
        emitter.emitIntOperand(Opcode.PUT_LOC8, 2);
        emitter.emitIntOperand(Opcode.PUSH_I32, 40);
        emitter.emitOpcode(Opcode.PUT_LOC3);

        emitter.emitIntOperand(Opcode.PUSH_I32, 60);
        emitOpcodes(emitter, Opcode.SET_LOC0, Opcode.DROP);
        emitter.emitIntOperand(Opcode.PUSH_I32, 70);
        emitOpcodes(emitter, Opcode.SET_LOC1, Opcode.DROP);
        emitter.emitIntOperand(Opcode.PUSH_I32, 80);
        emitOpcodes(emitter, Opcode.SET_LOC2, Opcode.DROP);
        emitter.emitIntOperand(Opcode.PUSH_I32, 90);
        emitOpcodes(emitter, Opcode.SET_LOC3, Opcode.DROP);
        emitter.emitIntOperand(Opcode.PUSH_I32, 50);
        emitter.emitIntOperand(Opcode.SET_LOC8, 0);
        emitter.emitOpcode(Opcode.DROP);

        emitOpcodes(emitter, Opcode.GET_LOC0, Opcode.GET_LOC1, Opcode.ADD, Opcode.GET_LOC2, Opcode.ADD, Opcode.GET_LOC3,
                Opcode.ADD);
        emitter.emitIntOperand(Opcode.GET_LOC8, 0);
        emitOpcodes(emitter, Opcode.ADD, Opcode.RETURN);

        assertNumberValue(execute(emitter, 4), 340);
    }

    @Test
    public void testShortPushAndConstOpcodes() {
        BytecodeEmitter shortPushEmitter = new BytecodeEmitter();
        emitOpcodes(shortPushEmitter, Opcode.PUSH_MINUS1, Opcode.PUSH_7, Opcode.ADD, Opcode.PUSH_I8);
        shortPushEmitter.emitU8(0xFB);
        emitOpcodes(shortPushEmitter, Opcode.ADD, Opcode.PUSH_I16);
        shortPushEmitter.emitU16(0xFC18);
        emitOpcodes(shortPushEmitter, Opcode.ADD, Opcode.RETURN);

        assertNumberValue(execute(shortPushEmitter, 0), -999);

        // PUSH_0 … PUSH_7 each push their own constant: 0 + 1 * 10 + … + 7 * 10^7, read back digit by digit.
        BytecodeEmitter smallIntegerEmitter = new BytecodeEmitter();
        Opcode[] smallIntegerOpcodes = {Opcode.PUSH_0, Opcode.PUSH_1, Opcode.PUSH_2, Opcode.PUSH_3, Opcode.PUSH_4,
                Opcode.PUSH_5, Opcode.PUSH_6, Opcode.PUSH_7};
        smallIntegerEmitter.emitOpcode(Opcode.PUSH_0);
        for (Opcode smallIntegerOpcode : smallIntegerOpcodes) {
            smallIntegerEmitter.emitIntOperand(Opcode.PUSH_I32, 10);
            emitOpcodes(smallIntegerEmitter, Opcode.MUL, smallIntegerOpcode, Opcode.ADD);
        }
        smallIntegerEmitter.emitOpcode(Opcode.RETURN);

        assertNumberValue(execute(smallIntegerEmitter, 0), 1234567);

        BytecodeEmitter const8Emitter = new BytecodeEmitter();
        const8Emitter.emitPushConstant(new JSNumber(42));
        emitOpcodes(const8Emitter, Opcode.DROP, Opcode.PUSH_CONST8);
        const8Emitter.emitU8(0);
        const8Emitter.emitOpcode(Opcode.RETURN);

        assertNumberValue(execute(const8Emitter, 0), 42);

        JSNativeFunction callable = new JSNativeFunction(context, "c", 0, (context, thisArg, args) -> new JSNumber(77),
                false);
        BytecodeEmitter closure8Emitter = new BytecodeEmitter();
        closure8Emitter.emitPushConstant(callable);
        emitOpcodes(closure8Emitter, Opcode.DROP, Opcode.PUSH_EMPTY_STRING, Opcode.DROP, Opcode.FCLOSURE8);
        closure8Emitter.emitU8(0);
        emitOpcodes(closure8Emitter, Opcode.UNDEFINED, Opcode.CALL0, Opcode.RETURN);

        assertNumberValue(execute(closure8Emitter, 0), 77);
    }
}
