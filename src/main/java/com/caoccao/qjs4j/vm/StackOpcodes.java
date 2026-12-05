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

import com.caoccao.qjs4j.core.value.JSStackValue;

/** Fixed-width operand-stack permutations. Each instruction supplies constant offsets for its slot moves. */
final class StackOpcodes {
    private StackOpcodes() {
    }

    static void drop(Opcode op, StackFrame frame) {
        frame.sp--;
        frame.pc++;
    }

    static void duplicate(StackFrame frame, int depth, int count) {
        JSStackValue[] stack = frame.stackWithRoom(count);
        int sp = frame.sp;
        int first = sp - depth;
        stack[sp] = stack[first];
        if (count >= 2) {
            stack[sp + 1] = stack[first + 1];
        }
        if (count == 3) {
            stack[sp + 2] = stack[first + 2];
        }
        frame.sp = sp + count;
        frame.pc++;
    }

    static void insertTop(StackFrame frame, int depth) {
        JSStackValue[] stack = frame.stackWithRoom(1);
        int first = frame.sp - depth;
        JSStackValue top = stack[frame.sp - 1];
        System.arraycopy(stack, first, stack, first + 1, depth);
        stack[first] = top;
        frame.sp++;
        frame.pc++;
    }

    static void nip(Opcode op, StackFrame frame) {
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        stack[sp - 2] = stack[sp - 1];
        frame.sp = sp - 1;
        frame.pc++;
    }

    static void rotateLeft(StackFrame frame, int depth) {
        JSStackValue[] stack = frame.stack();
        int first = frame.sp - depth;
        JSStackValue bottom = stack[first];
        System.arraycopy(stack, first + 1, stack, first, depth - 1);
        stack[frame.sp - 1] = bottom;
        frame.pc++;
    }

    /** PERM rotates the operands below the top, ROT3R includes the top. */
    static void rotateRight(StackFrame frame, int width, int topOffset) {
        JSStackValue[] stack = frame.stack();
        int first = frame.sp - topOffset - width;
        JSStackValue top = stack[first + width - 1];
        if (width == 4) {
            stack[first + 3] = stack[first + 2];
        }
        if (width >= 3) {
            stack[first + 2] = stack[first + 1];
        }
        stack[first + 1] = stack[first];
        stack[first] = top;
        frame.pc++;
    }

    static void swap(Opcode op, StackFrame frame) {
        JSStackValue[] stack = frame.stack();
        int sp = frame.sp;
        JSStackValue temporaryValue = stack[sp - 1];
        stack[sp - 1] = stack[sp - 2];
        stack[sp - 2] = temporaryValue;
        frame.pc++;
    }

    static void swapPair(Opcode op, StackFrame frame) {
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
