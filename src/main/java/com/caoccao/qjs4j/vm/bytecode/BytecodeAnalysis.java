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

package com.caoccao.qjs4j.vm.bytecode;

import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.vm.opcode.Opcode;

/**
 * Facts derived from a function's own instructions and the capture operands of its nested functions.
 *
 * @param varRefOperandLimit
 *            one past the highest closure variable index. A frame uses it to distinguish a closed local accessed
 *            through a closure operand from a local that can be discarded.
 * @param hasDirectEvalCall
 *            whether the code calls {@code eval}, which can use any variable
 * @param usesReceiver
 *            whether the code or an arrow function in it can use {@code this}, {@code new.target} or {@code super}.
 *            Only then does it matter to an arrow function what these are where it is created.
 */
public record BytecodeAnalysis(int varRefOperandLimit, boolean hasDirectEvalCall, boolean usesReceiver) {
    public static BytecodeAnalysis analyze(Bytecode bytecode) {
        byte[] instructions = bytecode.getInstructions();
        boolean directEval = false;
        boolean receiver = false;
        int limit = 0;
        for (int pc = 0; pc < instructions.length;) {
            Opcode opcode = Opcode.decode(instructions[pc]);
            int index = switch (opcode) {
                case EVAL, APPLY_EVAL -> {
                    directEval = true;
                    yield -1;
                }
                case GET_SUPER, GET_SUPER_VALUE, INIT_CTOR, PUSH_THIS, PUT_SUPER_VALUE, SPECIAL_OBJECT -> {
                    receiver = true;
                    yield -1;
                }
                case GET_VAR_REF, PUT_VAR_REF, SET_VAR_REF, GET_VAR_REF_CHECK, PUT_VAR_REF_CHECK,
                        PUT_VAR_REF_CHECK_INIT ->
                    bytecode.readU16(pc + 1);
                case GET_VAR_REF0, PUT_VAR_REF0, SET_VAR_REF0 -> 0;
                case GET_VAR_REF1, PUT_VAR_REF1, SET_VAR_REF1 -> 1;
                case GET_VAR_REF2, PUT_VAR_REF2, SET_VAR_REF2 -> 2;
                case GET_VAR_REF3, PUT_VAR_REF3, SET_VAR_REF3 -> 3;
                case MAKE_VAR_REF_REF -> bytecode.readU16(pc + 5);
                default -> -1;
            };
            limit = Math.max(limit, index + 1);
            pc += opcode.getSize();
        }
        // A closure's capture of one of this code's closure variables is the variable's index, encoded below zero.
        for (JSValue constant : bytecode.getConstants()) {
            receiver |= constant instanceof JSBytecodeFunction function && function.isArrow()
                    && function.getTemplate().getAnalysis().usesReceiver();
            if (constant instanceof JSBytecodeFunction function && function.getCaptureSourceInfos() != null) {
                for (int info : function.getCaptureSourceInfos()) {
                    if (info < 0) {
                        limit = Math.max(limit, -info);
                    }
                }
            }
        }
        return new BytecodeAnalysis(limit, directEval, receiver || directEval);
    }
}
