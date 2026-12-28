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

import com.caoccao.qjs4j.core.value.JSStackValue;
import com.caoccao.qjs4j.vm.StackFrame;

/** Fixed-width operand-stack permutations. Each instruction supplies constant offsets for its slot moves. */
final class StackOpcodes {
    private StackOpcodes() {
    }

    static void drop(Opcode opcode, StackFrame frame) {
        frame.sp--;
        frame.pc++;
    }

    static void handleDup(Opcode opcode, StackFrame frame) {
        JSStackValue[] stack = frame.stackWithRoom(1);
        int sp = frame.sp;
        stack[sp] = stack[sp - 1];
        frame.sp = sp + 1;
        frame.pc++;
    }

    static void handleDup1(Opcode opcode, StackFrame frame) {
        JSStackValue[] stack = frame.stackWithRoom(1);
        int sp = frame.sp;
        stack[sp] = stack[sp - 2];
        frame.sp = sp + 1;
        frame.pc++;
    }

    static void handleDup2(Opcode opcode, StackFrame frame) {
        JSStackValue[] stack = frame.stackWithRoom(2);
        int sp = frame.sp;
        stack[sp] = stack[sp - 2];
        stack[sp + 1] = stack[sp - 1];
        frame.sp = sp + 2;
        frame.pc++;
    }

    static void handleDup3(Opcode opcode, StackFrame frame) {
        JSStackValue[] stack = frame.stackWithRoom(3);
        int sp = frame.sp;
        stack[sp] = stack[sp - 3];
        stack[sp + 1] = stack[sp - 2];
        stack[sp + 2] = stack[sp - 1];
        frame.sp = sp + 3;
        frame.pc++;
    }

    static void handleInsert2(Opcode opcode, StackFrame frame) {
        JSStackValue[] stack = frame.stackWithRoom(1);
        int first = frame.sp - 2;
        JSStackValue top = stack[frame.sp - 1];
        System.arraycopy(stack, first, stack, first + 1, 2);
        stack[first] = top;
        frame.sp++;
        frame.pc++;
    }

    static void handleInsert3(Opcode opcode, StackFrame frame) {
        JSStackValue[] stack = frame.stackWithRoom(1);
        int first = frame.sp - 3;
        JSStackValue top = stack[frame.sp - 1];
        System.arraycopy(stack, first, stack, first + 1, 3);
        stack[first] = top;
        frame.sp++;
        frame.pc++;
    }

    static void handleInsert4(Opcode opcode, StackFrame frame) {
        JSStackValue[] stack = frame.stackWithRoom(1);
        int first = frame.sp - 4;
        JSStackValue top = stack[frame.sp - 1];
        System.arraycopy(stack, first, stack, first + 1, 4);
        stack[first] = top;
        frame.sp++;
        frame.pc++;
    }

    static void handlePerm3(Opcode opcode, StackFrame frame) {
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        JSStackValue top = stack[sp - 2];
        stack[sp - 2] = stack[sp - 3];
        stack[sp - 3] = top;
        frame.pc++;
    }

    static void handlePerm4(Opcode opcode, StackFrame frame) {
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        JSStackValue top = stack[sp - 2];
        stack[sp - 2] = stack[sp - 3];
        stack[sp - 3] = stack[sp - 4];
        stack[sp - 4] = top;
        frame.pc++;
    }

    static void handlePerm5(Opcode opcode, StackFrame frame) {
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        JSStackValue top = stack[sp - 2];
        stack[sp - 2] = stack[sp - 3];
        stack[sp - 3] = stack[sp - 4];
        stack[sp - 4] = stack[sp - 5];
        stack[sp - 5] = top;
        frame.pc++;
    }

    static void handleRot3L(Opcode opcode, StackFrame frame) {
        JSStackValue[] stack = frame.stack();
        int first = frame.sp - 3;
        JSStackValue bottom = stack[first];
        System.arraycopy(stack, first + 1, stack, first, 2);
        stack[frame.sp - 1] = bottom;
        frame.pc++;
    }

    static void handleRot3R(Opcode opcode, StackFrame frame) {
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        JSStackValue top = stack[sp - 1];
        stack[sp - 1] = stack[sp - 2];
        stack[sp - 2] = stack[sp - 3];
        stack[sp - 3] = top;
        frame.pc++;
    }

    static void handleRot4L(Opcode opcode, StackFrame frame) {
        JSStackValue[] stack = frame.stack();
        int first = frame.sp - 4;
        JSStackValue bottom = stack[first];
        System.arraycopy(stack, first + 1, stack, first, 3);
        stack[frame.sp - 1] = bottom;
        frame.pc++;
    }

    static void handleRot5L(Opcode opcode, StackFrame frame) {
        JSStackValue[] stack = frame.stack();
        int first = frame.sp - 5;
        JSStackValue bottom = stack[first];
        System.arraycopy(stack, first + 1, stack, first, 4);
        stack[frame.sp - 1] = bottom;
        frame.pc++;
    }

    static void nip(Opcode opcode, StackFrame frame) {
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        stack[sp - 2] = stack[sp - 1];
        frame.sp = sp - 1;
        frame.pc++;
    }

    static void swap(Opcode opcode, StackFrame frame) {
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        JSStackValue temporaryValue = stack[sp - 1];
        stack[sp - 1] = stack[sp - 2];
        stack[sp - 2] = temporaryValue;
        frame.pc++;
    }

    static void swapPair(Opcode opcode, StackFrame frame) {
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        JSStackValue firstPairLeft = stack[sp - 4];
        JSStackValue firstPairRight = stack[sp - 3];
        stack[sp - 4] = stack[sp - 2];
        stack[sp - 3] = stack[sp - 1];
        stack[sp - 2] = firstPairLeft;
        stack[sp - 1] = firstPairRight;
        frame.pc++;
    }
}
