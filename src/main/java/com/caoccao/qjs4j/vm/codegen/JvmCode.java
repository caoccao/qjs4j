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

package com.caoccao.qjs4j.vm.codegen;

import java.util.ArrayList;

/**
 * The instructions of one method of a {@link JvmClass}.
 * <p>
 * The verifier wants to know the type of each local variable wherever a jump leads. Here a method creates all of its
 * variables before the first such place, and the operand stack is empty there. One description then fits every place.
 */
final class JvmCode {
    static final int AALOAD = 0x32;
    static final int AASTORE = 0x53;
    static final int ACONST_NULL = 0x01;
    private static final int ALOAD = 0x19;
    private static final int ANEWARRAY = 0xBD;
    private static final int ASTORE = 0x3A;
    static final int ATHROW = 0xBF;
    private static final int BIPUSH = 0x10;
    private static final int CHECKCAST = 0xC0;
    static final int D2I = 0x8E;
    static final int D2L = 0x8F;
    static final int DADD = 0x63;
    static final int DALOAD = 0x31;
    static final int DASTORE = 0x52;
    static final int DCMPG = 0x98;
    static final int DCMPL = 0x97;
    private static final int DCONST_0 = 0x0E;
    static final int DDIV = 0x6F;
    private static final int DLOAD = 0x18;
    static final int DMUL = 0x6B;
    private static final int DSTORE = 0x39;
    static final int DSUB = 0x67;
    static final int DUP = 0x59;
    private static final int GETFIELD = 0xB4;
    private static final int GETSTATIC = 0xB2;
    static final int GOTO = 0xA7;
    static final int I2D = 0x87;
    static final int I2L = 0x85;
    static final int IADD = 0x60;
    static final int IAND = 0x7E;
    private static final int ICONST_0 = 0x03;
    static final int IF_ACMPEQ = 0xA5;
    static final int IF_ICMPEQ = 0x9F;
    static final int IF_ICMPGE = 0xA2;
    static final int IF_ICMPGT = 0xA3;
    static final int IF_ICMPLE = 0xA4;
    static final int IF_ICMPLT = 0xA1;
    static final int IF_ICMPNE = 0xA0;
    static final int IFEQ = 0x99;
    static final int IFGE = 0x9C;
    static final int IFGT = 0x9D;
    static final int IFLE = 0x9E;
    static final int IFLT = 0x9B;
    static final int IFNE = 0x9A;
    static final int IFNONNULL = 0xC7;
    static final int IFNULL = 0xC6;
    private static final int IINC = 0x84;
    private static final int ILOAD = 0x15;
    static final int IMUL = 0x68;
    static final int INEG = 0x74;
    private static final int INSTANCEOF = 0xC1;
    private static final int INVOKEINTERFACE = 0xB9;
    private static final int INVOKESPECIAL = 0xB7;
    private static final int INVOKESTATIC = 0xB8;
    private static final int INVOKEVIRTUAL = 0xB6;
    static final int IOR = 0x80;
    static final int IRETURN = 0xAC;
    static final int ISHL = 0x78;
    static final int ISHR = 0x7A;
    private static final int ISTORE = 0x36;
    static final int ISUB = 0x64;
    static final int IXOR = 0x82;
    static final int L2D = 0x8A;
    static final int L2I = 0x88;
    static final int LADD = 0x61;
    static final int LCMP = 0x94;
    private static final int LCONST_0 = 0x09;
    private static final int LDC_W = 0x13;
    private static final int LDC2_W = 0x14;
    private static final int LLOAD = 0x16;
    static final int LMUL = 0x69;
    private static final int LSTORE = 0x37;
    static final int LSUB = 0x65;
    /** No instruction sequence of the compiler has more operands at a time. */
    private static final int MAX_STACK = 16;
    private static final int NEW = 0xBB;
    private static final int NEWARRAY = 0xBC;
    static final int NOP = 0x00;
    private static final int PUTFIELD = 0xB5;
    private static final int PUTSTATIC = 0xB3;
    static final int RETURN = 0xB1;
    private static final int SAME_FRAME_EXTENDED = 251;
    private static final int SAME_LOCALS_1_STACK_ITEM_FRAME_EXTENDED = 247;
    private static final int SIPUSH = 0x11;
    private static final int T_DOUBLE = 7;
    private static final int WIDE = 0xC4;

    private final JvmClass.Bytes code = new JvmClass.Bytes();
    private int frameCount;
    private final JvmClass.Bytes frames = new JvmClass.Bytes();
    private Label handler;
    private int lastFrame = -1;
    /** The types of the variables, the parameters first. */
    private final ArrayList<Class<?>> locals = new ArrayList<>();
    private final JvmClass owner;
    private int slots;
    private Label tryEnd;
    private Label tryStart;

    JvmCode(JvmClass owner) {
        this.owner = owner;
    }

    /** Add a variable or a parameter, and return its slot. */
    int addLocal(Class<?> type) {
        int slot = slots;
        locals.add(type);
        slots += sizeOf(type);
        return slot;
    }

    /** Create an array with a constant length. */
    JvmCode array(Class<?> type, int length) {
        push(length);
        if (type == double.class) {
            code.u1(NEWARRAY).u1(T_DOUBLE);
        } else {
            code.u1(ANEWARRAY).u2(owner.constant(type));
        }
        return this;
    }

    /** Let the jumps to a label lead here. */
    void bind(Label label) {
        bind(label, null);
    }

    private void bind(Label label, Class<?> operand) {
        label.position = code.size();
        for (int jump : label.jumps) {
            patch(jump, label.position);
        }
        label.jumps.clear();
        if (label.position == lastFrame) {
            return;
        }
        int delta = label.position - lastFrame - 1;
        if (operand != null) {
            frames.u1(SAME_LOCALS_1_STACK_ITEM_FRAME_EXTENDED).u2(delta);
            writeType(operand);
        } else if (frameCount == 0) {
            // The first frame describes the variables, and the others refer to it.
            frames.u1(255).u2(delta).u2(locals.size());
            for (Class<?> local : locals) {
                writeType(local);
            }
            frames.u2(0);
        } else if (delta < 64) {
            frames.u1(delta);
        } else {
            frames.u1(SAME_FRAME_EXTENDED).u2(delta);
        }
        lastFrame = label.position;
        frameCount++;
    }

    /** Start the handler of the exceptions between two labels. It finds the exception on the operand stack. */
    void bindHandler(Label start, Label end) {
        tryStart = start;
        tryEnd = end;
        handler = new Label();
        bind(handler, Throwable.class);
    }

    JvmCode cast(Class<?> type) {
        code.u1(CHECKCAST).u2(owner.constant(type));
        return this;
    }

    JvmCode get(JvmClass.Member field) {
        code.u1(GETFIELD).u2(owner.constant(field));
        return this;
    }

    /** Read a static field by its constant. */
    JvmCode getStatic(int field) {
        code.u1(GETSTATIC).u2(field);
        return this;
    }

    JvmCode increment(int slot, int amount) {
        if (slot < 256) {
            code.u1(IINC).u1(slot).u1(amount);
        } else {
            code.u1(WIDE).u1(IINC).u2(slot).u2(amount);
        }
        return this;
    }

    JvmCode instanceOf(Class<?> type) {
        code.u1(INSTANCEOF).u2(owner.constant(type));
        return this;
    }

    JvmCode invoke(JvmClass.Member target) {
        int constant = owner.constant(target);
        if (target.isConstructor()) {
            code.u1(INVOKESPECIAL).u2(constant);
        } else if (target.isStatic()) {
            code.u1(INVOKESTATIC).u2(constant);
        } else if (target.owner().isInterface()) {
            int size = 1;
            for (Class<?> parameter : target.parameters()) {
                size += sizeOf(parameter);
            }
            code.u1(INVOKEINTERFACE).u2(constant).u1(size).u1(0);
        } else {
            code.u1(INVOKEVIRTUAL).u2(constant);
        }
        return this;
    }

    void jump(int instruction, Label target) {
        int start = code.size();
        code.u1(instruction).u2(0);
        if (target.position < 0) {
            target.jumps.add(start);
        } else {
            patch(start, target.position);
        }
    }

    JvmCode load(Class<?> type, int slot) {
        return variable(type == double.class ? DLOAD : type == long.class ? LLOAD : type == int.class ? ILOAD : ALOAD,
                slot);
    }

    /** Create an instance of the class that the method belongs to. */
    JvmCode newInstance() {
        code.u1(NEW).u2(owner.self()).u1(DUP).u1(INVOKESPECIAL).u2(owner.selfConstructor());
        return this;
    }

    /** Add an instruction without operands. */
    JvmCode op(int instruction) {
        code.u1(instruction);
        return this;
    }

    private void patch(int jump, int target) {
        code.set2(jump + 1, target - jump);
    }

    JvmCode push(double value) {
        if (Double.doubleToRawLongBits(value) == 0 || value == 1) {
            code.u1(DCONST_0 + (int) value);
        } else {
            code.u1(LDC2_W).u2(owner.constant(value));
        }
        return this;
    }

    JvmCode push(int value) {
        if (value >= -1 && value <= 5) {
            code.u1(ICONST_0 + value);
        } else if (value == (byte) value) {
            code.u1(BIPUSH).u1(value);
        } else if (value == (short) value) {
            code.u1(SIPUSH).u2(value);
        } else {
            code.u1(LDC_W).u2(owner.constant(value));
        }
        return this;
    }

    JvmCode push(long value) {
        if (value == 0 || value == 1) {
            code.u1(LCONST_0 + (int) value);
        } else {
            code.u1(LDC2_W).u2(owner.constant(value));
        }
        return this;
    }

    JvmCode pushClass(Class<?> type) {
        code.u1(LDC_W).u2(owner.constant(type));
        return this;
    }

    JvmCode pushString(String value) {
        code.u1(LDC_W).u2(owner.constant(value));
        return this;
    }

    JvmCode put(JvmClass.Member field) {
        code.u1(PUTFIELD).u2(owner.constant(field));
        return this;
    }

    /** Write a static field by its constant. */
    JvmCode putStatic(int field) {
        code.u1(PUTSTATIC).u2(field);
        return this;
    }

    /** The bytes of the instructions so far. */
    int size() {
        return code.size();
    }

    JvmCode store(Class<?> type, int slot) {
        return variable(
                type == double.class ? DSTORE : type == long.class ? LSTORE : type == int.class ? ISTORE : ASTORE,
                slot);
    }

    private JvmCode variable(int instruction, int slot) {
        if (slot < 256) {
            code.u1(instruction).u1(slot);
        } else {
            code.u1(WIDE).u1(instruction).u2(slot);
        }
        return this;
    }

    /** Write the content of the Code attribute behind its name. */
    void writeTo(JvmClass.Bytes method) {
        boolean guarded = handler != null;
        int table = frameCount == 0 ? 0 : owner.utf8("StackMapTable");
        method.u4(12 + code.size() + (guarded ? 8 : 0) + (table == 0 ? 0 : 8 + frames.size()));
        method.u2(MAX_STACK).u2(slots).u4(code.size()).append(code).u2(guarded ? 1 : 0);
        if (guarded) {
            method.u2(tryStart.position).u2(tryEnd.position).u2(handler.position).u2(0);
        }
        if (table == 0) {
            method.u2(0);
        } else {
            method.u2(1).u2(table).u4(2 + frames.size()).u2(frameCount).append(frames);
        }
    }

    /** Write the type of a variable or an operand as the verifier knows it. */
    private void writeType(Class<?> type) {
        if (type == int.class) {
            frames.u1(1);
        } else if (type == double.class) {
            frames.u1(3);
        } else if (type == long.class) {
            frames.u1(4);
        } else {
            frames.u1(7).u2(owner.constant(type));
        }
    }

    private static int sizeOf(Class<?> type) {
        return type == double.class || type == long.class ? 2 : 1;
    }

    /** A place in the code that jumps lead to. */
    static final class Label {
        /** The jumps that wait for the position. */
        private final ArrayList<Integer> jumps = new ArrayList<>();
        private int position = -1;

        /** Whether a jump in front of the label leads to it. */
        boolean isUsed() {
            return !jumps.isEmpty();
        }
    }
}
