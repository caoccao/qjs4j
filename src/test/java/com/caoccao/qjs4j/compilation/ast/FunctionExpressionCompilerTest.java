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

package com.caoccao.qjs4j.compilation.ast;

import com.caoccao.qjs4j.BaseTest;
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.opcode.Opcode;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

public class FunctionExpressionCompilerTest extends BaseTest {
    private List<Opcode> decodeOpcodes(Bytecode bytecode) {
        List<Opcode> opcodes = new ArrayList<>();
        int pc = 0;
        while (pc < bytecode.getLength()) {
            int code = bytecode.readOpcode(pc);
            Opcode opcode = Opcode.fromInt(code);
            int step = opcode.getSize();
            if (opcode == Opcode.INVALID && pc + 1 < bytecode.getLength()) {
                int extendedCode = 0x100 + bytecode.readU8(pc + 1);
                Opcode extendedOpcode = Opcode.fromInt(extendedCode);
                if (extendedOpcode != Opcode.INVALID) {
                    opcode = extendedOpcode;
                    step = extendedOpcode.getSize() + 1;
                }
            }
            opcodes.add(opcode);
            pc += step;
        }
        return opcodes;
    }

    @Test
    void testAsyncFunctionExpressionImplicitReturnUsesReturnAsync() {
        assertThat(context.eval("""
                const f = async function () {
                    const answer = 42;
                };
                f;
                """)).isInstanceOfSatisfying(JSBytecodeFunction.class, function -> {
            assertThat(function.isAsync()).isTrue();
            assertThat(decodeOpcodes(function.getBytecode())).contains(Opcode.RETURN_ASYNC);
        });
    }

    @Test
    void testAsyncFunctionExpressionReturnUsesReturnAsync() {
        assertThat(context.eval("""
                const f = async function () {
                    return 42;
                };
                f;
                """)).isInstanceOfSatisfying(JSBytecodeFunction.class, function -> {
            assertThat(function.isAsync()).isTrue();
            assertThat(decodeOpcodes(function.getBytecode())).contains(Opcode.RETURN_ASYNC);
        });
    }

    @Test
    void testAsyncGeneratorFunctionExpressionYieldStarUsesAsyncYieldStarOpcode() {
        assertThat(context.eval("""
                const g = async function* () {
                    yield* [1, 2];
                };
                g;
                """)).isInstanceOfSatisfying(JSBytecodeFunction.class, function -> {
            assertThat(function.isAsync()).isTrue();
            assertThat(function.isGenerator()).isTrue();
            List<Opcode> opcodes = decodeOpcodes(function.getBytecode());
            assertThat(opcodes).contains(Opcode.ASYNC_YIELD_STAR);
            assertThat(opcodes).doesNotContain(Opcode.YIELD_STAR);
        });
    }

    @Test
    void testAsyncIdentifierCanBeUsedAsBindingName() {
        assertEvalNumber("""
                let async = 3;
                async;
                """, 3);
    }

    @Test
    void testAsyncSingleParameterArrowExpressionStatementParses() {
        assertThat(context.eval("async x => x;")).isInstanceOfSatisfying(JSBytecodeFunction.class, function -> {
            assertThat(function.isAsync()).isTrue();
            assertThat(function.isArrow()).isTrue();
        });
    }
}
