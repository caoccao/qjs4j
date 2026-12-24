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

/**
 * The {@link Opcode#getCode() codes} of the opcodes that {@link Interpreter} executes inline or a handler looks for, as
 * compile-time constants a {@code switch} on an instruction byte can use. Each equals the code of the {@link Opcode}
 * constant of the same name.
 */
final class OpcodeCodes {
    static final int ADD = 155;
    static final int AND = 171;
    static final int CALL = 34;
    static final int CALL_METHOD = 36;
    static final int CLOSE_LOC = 103;
    static final int DEC = 140;
    static final int DEC_LOC = 144;
    static final int DEFINE_FIELD = 73;
    static final int DIV = 153;
    static final int DROP = 14;
    static final int DUP = 17;
    static final int FOR_OF_NEXT = 126;
    static final int GET_ARRAY_EL = 67;
    static final int GET_FIELD = 61;
    static final int GET_FIELD2 = 62;
    static final int GET_LOC = 85;
    static final int GET_LOC_CHECK = 95;
    static final int GET_REF_VALUE = 59;
    static final int GET_VAR = 56;
    static final int GET_VAR_REF = 91;
    static final int GET_VAR_REF_CHECK = 100;
    static final int GET_VAR_UNDEF = 55;
    static final int GOTO = 106;
    static final int GT = 163;
    static final int GTE = 164;
    static final int IF_FALSE = 104;
    static final int IF_TRUE = 105;
    static final int INC = 141;
    static final int INC_LOC = 145;
    static final int IS_UNDEFINED = 240;
    static final int ITERATOR_CLOSE = 130;
    static final int LNOT = 148;
    static final int LT = 161;
    static final int LTE = 162;
    static final int MAKE_VAR_REF = 121;
    static final int MOD = 154;
    static final int MUL = 152;
    static final int NULL = 7;
    static final int OR = 173;
    static final int POST_INC = 143;
    static final int PUSH_CONST = 2;
    static final int PUSH_FALSE = 9;
    static final int PUSH_I32 = 1;
    static final int PUSH_THIS = 8;
    static final int PUSH_TRUE = 10;
    static final int PUT_FIELD = 63;
    static final int PUT_LOC = 86;
    static final int PUT_LOC_CHECK = 96;
    static final int PUT_REF_VALUE = 60;
    static final int PUT_VAR_REF = 92;
    static final int PUT_VAR_REF_CHECK = 101;
    static final int RETURN = 40;
    static final int RETURN_UNDEF = 41;
    static final int SAR = 159;
    static final int SET_LOC = 87;
    static final int SET_LOC_CHECK = 97;
    static final int SET_LOC_UNINITIALIZED = 94;
    static final int SHL = 158;
    /**
     * The size of an instruction with a four-byte operand, such as {@code PUSH_I32}, {@code GOTO} or a field access.
     */
    static final int SIZE_I32 = 5;
    /** The size of an instruction with a two-byte operand, such as {@code GET_LOC} or {@code CALL}. */
    static final int SIZE_U16 = 3;
    /** The size of an instruction with a one-byte operand, such as {@code INC_LOC}. */
    static final int SIZE_U8 = 2;
    static final int STRICT_EQ = 169;
    static final int STRICT_NEQ = 170;
    static final int SUB = 156;
    static final int SWAP = 27;
    static final int UNDEFINED = 6;
    static final int XOR = 172;

    private OpcodeCodes() {
    }
}
