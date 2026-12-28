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

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The interpreter switches on {@link OpcodeCodes}, so each constant must be the code of the opcode it is named after,
 * and advances by the operand sizes there, so each must be the size of the opcodes that use it.
 */
public class OpcodeCodesTest {
    @Test
    public void testEachCodeIsItsOpcodes() throws IllegalAccessException {
        List<Field> fields = Arrays.stream(OpcodeCodes.class.getDeclaredFields())
                .filter(field -> Modifier.isStatic(field.getModifiers()) && field.getType() == int.class
                        && !field.getName().startsWith("SIZE_"))
                .toList();
        assertThat(fields).isNotEmpty();
        for (Field field : fields) {
            assertThat(field.getInt(null)).as(field.getName()).isEqualTo(Opcode.valueOf(field.getName()).getCode());
        }
    }

    @Test
    public void testEachSizeIsTheSizeOfTheOpcodesThatUseIt() {
        for (Opcode opcode : List.of(Opcode.INC_LOC, Opcode.DEC_LOC)) {
            assertThat(opcode.getSize()).as(opcode.name()).isEqualTo(OpcodeCodes.SIZE_U8);
        }
        for (Opcode opcode : List.of(Opcode.GET_LOC, Opcode.PUT_LOC, Opcode.SET_LOC, Opcode.GET_LOC_CHECK,
                Opcode.SET_LOC_CHECK, Opcode.PUT_LOC_CHECK, Opcode.CLOSE_LOC, Opcode.GET_VAR_REF,
                Opcode.GET_VAR_REF_CHECK, Opcode.PUT_VAR_REF, Opcode.PUT_VAR_REF_CHECK, Opcode.SET_LOC_UNINITIALIZED,
                Opcode.CALL, Opcode.CALL_METHOD)) {
            assertThat(opcode.getSize()).as(opcode.name()).isEqualTo(OpcodeCodes.SIZE_U16);
        }
        for (Opcode opcode : List.of(Opcode.PUSH_I32, Opcode.PUSH_BIGINT_I32, Opcode.PUSH_CONST, Opcode.IF_FALSE,
                Opcode.IF_TRUE, Opcode.GOTO, Opcode.GET_FIELD, Opcode.GET_FIELD2, Opcode.PUT_FIELD, Opcode.DEFINE_FIELD,
                Opcode.GET_VAR, Opcode.GET_VAR_UNDEF, Opcode.MAKE_VAR_REF, Opcode.CATCH)) {
            assertThat(opcode.getSize()).as(opcode.name()).isEqualTo(OpcodeCodes.SIZE_I32);
        }
    }

    @Test
    public void testStackEffectsAreQuickJSs() {
        // DEF(name, size, n_pop, n_push, format) rows of quickjs-opcode.h; a call's arguments are counted by its
        // operand, which qjs4j's table marks with an n_pop of -1.
        Object[][] rows = {{Opcode.PUSH_I32, 5, 0, 1}, {Opcode.DROP, 1, 1, 0}, {Opcode.DUP, 1, 1, 2},
                {Opcode.SWAP, 1, 2, 2}, {Opcode.ROT3L, 1, 3, 3}, {Opcode.CALL, 3, -1, 1}, {Opcode.APPLY, 3, 3, 1},
                {Opcode.GET_FIELD, 5, 1, 1}, {Opcode.PUT_FIELD, 5, 2, 0}, {Opcode.GET_ARRAY_EL, 1, 2, 1},
                {Opcode.PUT_ARRAY_EL, 1, 3, 0}, {Opcode.IF_FALSE, 5, 1, 0}, {Opcode.GOTO, 5, 0, 0},
                {Opcode.FOR_OF_NEXT, 2, 3, 5}, {Opcode.ADD, 1, 2, 1}, {Opcode.NOP, 1, 0, 0}};
        for (Object[] row : rows) {
            Opcode opcode = (Opcode) row[0];
            assertThat(new int[]{opcode.getSize(), opcode.getPopCount(), opcode.getPushCount()}).as(opcode.name())
                    .containsExactly((int) row[1], (int) row[2], (int) row[3]);
        }
    }
}
