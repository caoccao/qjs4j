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

package com.caoccao.qjs4j.vm.opcode;

import com.caoccao.qjs4j.compilation.compiler.BytecodeEmitter;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.exceptions.JSEngineInvariantException;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import org.junit.jupiter.api.Test;

import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Bytecode in a shape the compiler never emits breaks an engine invariant. The opcode raises
 * {@link JSEngineInvariantException}, which no script {@code catch} or promise can see: the interpreter ends the
 * evaluation with {@link JSTerminationException} and keeps the invariant failure as its cause.
 */
public class EngineInvariantOpcodeTest extends OpcodeTest {
    private void assertInvariantFailure(String message, Consumer<BytecodeEmitter> body) {
        BytecodeEmitter emitter = new BytecodeEmitter();
        body.accept(emitter);
        emitter.emitOpcode(Opcode.RETURN);
        assertThatThrownBy(() -> execute(emitter, 0)).isInstanceOf(JSTerminationException.class).rootCause()
                .isInstanceOf(JSEngineInvariantException.class).hasMessage(message);
    }

    @Test
    public void testMalformedArrayAndIteratorOperands() {
        assertInvariantFailure("APPEND: first argument must be an array", emitter -> {
            emitOpcodes(emitter, Opcode.UNDEFINED, Opcode.PUSH_0, Opcode.UNDEFINED, Opcode.APPEND);
        });
        assertInvariantFailure("APPEND: second argument must be a number", emitter -> {
            emitter.emitIntOperand(Opcode.ARRAY_FROM, 0);
            emitOpcodes(emitter, Opcode.UNDEFINED, Opcode.UNDEFINED, Opcode.APPEND);
        });
        assertInvariantFailure("DEFINE_ARRAY_EL: first argument must be an array", emitter -> {
            emitOpcodes(emitter, Opcode.UNDEFINED, Opcode.PUSH_0, Opcode.UNDEFINED, Opcode.DEFINE_ARRAY_EL);
        });
        assertInvariantFailure("DEFINE_ARRAY_EL: second argument must be a number", emitter -> {
            emitter.emitIntOperand(Opcode.ARRAY_FROM, 0);
            emitOpcodes(emitter, Opcode.UNDEFINED, Opcode.UNDEFINED, Opcode.DEFINE_ARRAY_EL);
        });
        assertInvariantFailure("Invalid for-in enumerator", emitter -> {
            emitOpcodes(emitter, Opcode.UNDEFINED, Opcode.FOR_IN_NEXT);
        });
    }

    @Test
    public void testMalformedClassDefinitions() {
        assertInvariantFailure("DEFINE_CLASS: constructor must be a function", emitter -> {
            emitOpcodes(emitter, Opcode.UNDEFINED, Opcode.UNDEFINED);
            emitter.emitOpcodeAtom(Opcode.DEFINE_CLASS, "C");
            emitter.emitU8(0);
        });
        assertInvariantFailure("DEFINE_METHOD_COMPUTED: unsupported method flags 3", emitter -> {
            emitOpcodes(emitter, Opcode.OBJECT, Opcode.PUSH_0, Opcode.UNDEFINED);
            emitter.emitOpcodeU8(Opcode.DEFINE_METHOD_COMPUTED, 3);
        });
    }

    @Test
    public void testMalformedInstanceOfOperands() {
        assertInvariantFailure("Stack underflow in pop: stackTop=0", emitter -> emitter.emitOpcode(Opcode.INSTANCEOF));
        assertInvariantFailure(
                "Internal engine error: pop found JSCatchOffset where a value was expected, at stackTop=0", emitter -> {
                    emitter.emitIntOperand(Opcode.CATCH, 0);
                    emitter.emitPushConstant(context.eval("Object"));
                    emitter.emitOpcode(Opcode.INSTANCEOF);
                });
    }

    @Test
    public void testMalformedOperandsOfOtherOpcodes() {
        assertInvariantFailure("Unknown special object type: 99", emitter -> {
            emitter.emitOpcodeU8(Opcode.SPECIAL_OBJECT, 99);
        });
        assertInvariantFailure("REGEXP constant is not a JSRegExp", emitter -> {
            emitter.emitOpcodeConstant(Opcode.REGEXP, JSNumber.of(1));
        });
        assertInvariantFailure("Invalid ret value", emitter -> {
            emitOpcodes(emitter, Opcode.UNDEFINED, Opcode.RET);
        });
        // Outside an async function an await settles its promise by draining the microtasks; one that nothing will
        // ever settle cannot be awaited there.
        assertInvariantFailure("Promise did not settle after processing microtasks", emitter -> {
            emitter.emitPushConstant(context.createJSPromise());
            emitter.emitOpcode(Opcode.AWAIT);
        });
    }

    @Test
    public void testMissingPowerOperand() {
        assertInvariantFailure("Stack underflow in pop: stackTop=0", emitter -> {
            emitOpcodes(emitter, Opcode.PUSH_1, Opcode.POW);
        });
    }

    @Test
    public void testPowerOperandIsAnInternalMarker() {
        assertInvariantFailure(
                "Internal engine error: pop found JSCatchOffset where a value was expected, at stackTop=0", emitter -> {
                    emitter.emitIntOperand(Opcode.CATCH, 0);
                    emitOpcodes(emitter, Opcode.PUSH_1, Opcode.POW);
                });
    }
}
