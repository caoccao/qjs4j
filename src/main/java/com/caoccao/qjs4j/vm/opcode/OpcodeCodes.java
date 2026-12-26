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

import com.caoccao.qjs4j.vm.Interpreter;

/**
 * The {@link Opcode#getCode() codes} of the opcodes that {@link Interpreter} executes inline or a handler looks for, as
 * compile-time constants a {@code switch} on an instruction byte can use. Each equals the code of the {@link Opcode}
 * constant of the same name.
 */
public final class OpcodeCodes {
    public static final int ADD = 155;
    public static final int AND = 171;
    public static final int CALL = 34;
    public static final int CALL_METHOD = 36;
    public static final int CLOSE_LOC = 103;
    public static final int DEC = 140;
    public static final int DEC_LOC = 144;
    public static final int DEFINE_FIELD = 73;
    public static final int DIV = 153;
    public static final int DROP = 14;
    public static final int DUP = 17;
    public static final int FOR_OF_NEXT = 126;
    public static final int GET_ARRAY_EL = 67;
    public static final int GET_FIELD = 61;
    public static final int GET_FIELD2 = 62;
    public static final int GET_LOC = 85;
    public static final int GET_LOC_CHECK = 95;
    public static final int GET_REF_VALUE = 59;
    public static final int GET_VAR = 56;
    public static final int GET_VAR_REF = 91;
    public static final int GET_VAR_REF_CHECK = 100;
    public static final int GET_VAR_UNDEF = 55;
    public static final int GOTO = 106;
    public static final int GT = 163;
    public static final int GTE = 164;
    public static final int IF_FALSE = 104;
    public static final int IF_TRUE = 105;
    public static final int INC = 141;
    public static final int INC_LOC = 145;
    public static final int IS_UNDEFINED = 240;
    public static final int ITERATOR_CLOSE = 130;
    public static final int LNOT = 148;
    public static final int LT = 161;
    public static final int LTE = 162;
    public static final int MAKE_VAR_REF = 121;
    public static final int MOD = 154;
    public static final int MUL = 152;
    public static final int NULL = 7;
    public static final int OR = 173;
    public static final int POST_INC = 143;
    public static final int PUSH_CONST = 2;
    public static final int PUSH_FALSE = 9;
    public static final int PUSH_I32 = 1;
    public static final int PUSH_THIS = 8;
    public static final int PUSH_TRUE = 10;
    public static final int PUT_FIELD = 63;
    public static final int PUT_LOC = 86;
    public static final int PUT_LOC_CHECK = 96;
    public static final int PUT_REF_VALUE = 60;
    public static final int PUT_VAR_REF = 92;
    public static final int PUT_VAR_REF_CHECK = 101;
    public static final int RETURN = 40;
    public static final int RETURN_UNDEF = 41;
    public static final int SAR = 159;
    public static final int SET_LOC = 87;
    public static final int SET_LOC_CHECK = 97;
    public static final int SET_LOC_UNINITIALIZED = 94;
    public static final int SHL = 158;
    /**
     * The size of an instruction with a four-byte operand, such as {@code PUSH_I32}, {@code GOTO} or a field access.
     */
    public static final int SIZE_I32 = 5;
    /** The size of an instruction with a two-byte operand, such as {@code GET_LOC} or {@code CALL}. */
    public static final int SIZE_U16 = 3;
    /** The size of an instruction with a one-byte operand, such as {@code INC_LOC}. */
    public static final int SIZE_U8 = 2;
    public static final int STRICT_EQ = 169;
    public static final int STRICT_NEQ = 170;
    public static final int SUB = 156;
    public static final int SWAP = 27;
    public static final int UNDEFINED = 6;
    public static final int XOR = 172;

    private OpcodeCodes() {
    }
}
