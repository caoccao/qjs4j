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

package com.caoccao.qjs4j.compilation.compiler;

import com.caoccao.qjs4j.compilation.ast.Program;
import com.caoccao.qjs4j.compilation.lexer.Lexer;
import com.caoccao.qjs4j.compilation.parser.Parser;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.function.JSBytecodeFunction;
import com.caoccao.qjs4j.exceptions.JSCompilerException;
import com.caoccao.qjs4j.vm.Bytecode;
import com.caoccao.qjs4j.vm.Opcode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The public compilers create a program's functions, classes, regular expressions and template strings arrays in the
 * realm they are given, and follow that realm's runtime options. A strict tail call compiles through each entry point
 * with a context; without one, a program compiles while it creates no engine object, and the construct that would is a
 * {@link JSCompilerException} naming it rather than a {@link NullPointerException}.
 */
public class CompilerRealmContractTest {
    private static final String STRICT_TAIL_CALL = "function f(n) { 'use strict'; return n === 0 ? 'done' : f(n - 1); }";

    @Test
    public void testAStrictTailCallCompilesThroughEachEntryPoint() {
        for (boolean properTailCalls : new boolean[]{false, true}) {
            JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setProperTailCalls(properTailCalls));
            try (JSContext context = runtime.createContext()) {
                BytecodeCompiler bytecodeCompiler = new BytecodeCompiler();
                bytecodeCompiler.setContext(context);
                JSBytecodeFunction viaBytecodeCompiler = firstFunction(
                        bytecodeCompiler.compile(parse(STRICT_TAIL_CALL)));
                assertThat(usesTailCall(viaBytecodeCompiler)).isEqualTo(properTailCalls);

                JSBytecodeFunction viaCompiler = firstFunction(new Compiler(STRICT_TAIL_CALL, "tail.js")
                        .setContext(context).compile(false).function().getBytecode());
                assertThat(usesTailCall(viaCompiler)).isEqualTo(properTailCalls);

                assertThat(context.eval(STRICT_TAIL_CALL + " f(3)").toString()).isEqualTo("done");
            } finally {
                runtime.close();
            }
        }
    }

    @Test
    public void testWithoutAContextOnlyProgramsWithoutEngineObjectsCompile() {
        assertThat(new BytecodeCompiler().compile(parse("let n = 1; `t${n}`;")).getLength()).isPositive();
        String[][] cases = {{STRICT_TAIL_CALL, "A function"}, {"(() => 1)", "A function"},
                {"/re/g", "A regular expression"}, {"class A { m() {} }", "A class"},
                {"tag`x`", "A tagged template's strings array"}};
        for (String[] testCase : cases) {
            assertThatThrownBy(() -> new BytecodeCompiler().compile(parse(testCase[0]))).as(testCase[0])
                    .isInstanceOf(JSCompilerException.class).hasMessage(
                            testCase[1] + " is created in a realm: give the compiler a JSContext before compiling it");
        }
    }

    private static JSBytecodeFunction firstFunction(Bytecode program) {
        for (JSValue constant : program.getConstants()) {
            if (constant instanceof JSBytecodeFunction function) {
                return function;
            }
        }
        throw new AssertionError("no function constant");
    }

    private static Program parse(String source) {
        return new Parser(new Lexer(source)).parse();
    }

    private static boolean usesTailCall(JSBytecodeFunction function) {
        Bytecode bytecode = function.getBytecode();
        byte[] instructions = bytecode.getInstructions();
        for (int pc = 0; pc < bytecode.getLength(); pc += Opcode.decode(instructions[pc]).getSize()) {
            if (Opcode.decode(instructions[pc]) == Opcode.TAIL_CALL) {
                return true;
            }
        }
        return false;
    }
}
