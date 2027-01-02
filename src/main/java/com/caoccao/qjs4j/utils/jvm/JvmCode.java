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

package com.caoccao.qjs4j.utils.jvm;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;

/**
 * The instructions of one method of a {@link JvmClass}.
 * <p>
 * The verifier wants to know the type of each local variable wherever a jump leads. The operand stack is empty there. A
 * method can create all of its variables before the first such place, so that one description fits every place.
 * Otherwise the code {@linkplain #JvmCode(JvmClass, int) keeps track} of the variables that have a value on every way
 * to a place.
 */
public final class JvmCode {
    public static final int AALOAD = 0x32;
    public static final int AASTORE = 0x53;
    public static final int ACONST_NULL = 0x01;
    private static final int ALOAD = 0x19;
    private static final int ANEWARRAY = 0xBD;
    public static final int ARETURN = 0xB0;
    private static final int ASTORE = 0x3A;
    public static final int ATHROW = 0xBF;
    private static final int BIPUSH = 0x10;
    private static final int CHECKCAST = 0xC0;
    public static final int D2I = 0x8E;
    public static final int D2L = 0x8F;
    public static final int DADD = 0x63;
    public static final int DALOAD = 0x31;
    public static final int DASTORE = 0x52;
    public static final int DCMPG = 0x98;
    public static final int DCMPL = 0x97;
    private static final int DCONST_0 = 0x0E;
    public static final int DDIV = 0x6F;
    private static final int DLOAD = 0x18;
    public static final int DMUL = 0x6B;
    public static final int DNEG = 0x77;
    private static final int DSTORE = 0x39;
    public static final int DSUB = 0x67;
    public static final int DUP = 0x59;
    public static final int DUP2 = 0x5C;
    private static final int GETFIELD = 0xB4;
    private static final int GETSTATIC = 0xB2;
    public static final int GOTO = 0xA7;
    public static final int I2D = 0x87;
    public static final int I2L = 0x85;
    public static final int IADD = 0x60;
    public static final int IALOAD = 0x2E;
    public static final int IAND = 0x7E;
    public static final int IASTORE = 0x4F;
    private static final int ICONST_0 = 0x03;
    public static final int IF_ACMPEQ = 0xA5;
    public static final int IF_ACMPNE = 0xA6;
    public static final int IF_ICMPEQ = 0x9F;
    public static final int IF_ICMPGE = 0xA2;
    public static final int IF_ICMPGT = 0xA3;
    public static final int IF_ICMPLE = 0xA4;
    public static final int IF_ICMPLT = 0xA1;
    public static final int IF_ICMPNE = 0xA0;
    public static final int IFEQ = 0x99;
    public static final int IFGE = 0x9C;
    public static final int IFGT = 0x9D;
    public static final int IFLE = 0x9E;
    public static final int IFLT = 0x9B;
    public static final int IFNE = 0x9A;
    public static final int IFNONNULL = 0xC7;
    public static final int IFNULL = 0xC6;
    private static final int IINC = 0x84;
    private static final int ILOAD = 0x15;
    public static final int IMUL = 0x68;
    public static final int INEG = 0x74;
    private static final int INSTANCEOF = 0xC1;
    private static final int INVOKEINTERFACE = 0xB9;
    private static final int INVOKESPECIAL = 0xB7;
    private static final int INVOKESTATIC = 0xB8;
    private static final int INVOKEVIRTUAL = 0xB6;
    public static final int IOR = 0x80;
    public static final int IREM = 0x70;
    public static final int IRETURN = 0xAC;
    public static final int ISHL = 0x78;
    public static final int ISHR = 0x7A;
    private static final int ISTORE = 0x36;
    public static final int ISUB = 0x64;
    public static final int IUSHR = 0x7C;
    public static final int IXOR = 0x82;
    public static final int L2D = 0x8A;
    public static final int L2I = 0x88;
    public static final int LADD = 0x61;
    public static final int LAND = 0x7F;
    public static final int LCMP = 0x94;
    private static final int LCONST_0 = 0x09;
    private static final int LDC_W = 0x13;
    private static final int LDC2_W = 0x14;
    private static final int LLOAD = 0x16;
    public static final int LMUL = 0x69;
    private static final int LSTORE = 0x37;
    public static final int LSUB = 0x65;
    /** The most operands that an instruction sequence has at a time unless it says otherwise. */
    private static final int MAX_STACK = 16;
    private static final int NEW = 0xBB;
    private static final int NEWARRAY = 0xBC;
    public static final int NOP = 0x00;
    public static final int POP = 0x57;
    private static final int PUTFIELD = 0xB5;
    private static final int PUTSTATIC = 0xB3;
    static final int RETURN = 0xB1;
    private static final int SAME_FRAME_EXTENDED = 251;
    private static final int SAME_LOCALS_1_STACK_ITEM_FRAME_EXTENDED = 247;
    private static final int SIPUSH = 0x11;
    private static final int T_DOUBLE = 7;
    private static final int T_INT = 10;
    private static final int TABLESWITCH = 0xAA;
    private static final int WIDE = 0xC4;

    /** The slots that have a value here, or null if all variables have one before the first jump. */
    private BitSet assigned;
    private final JvmClass.Bytes code = new JvmClass.Bytes();
    /** Where the code has first read a variable without a value, or null. Only assertions look for that. */
    private AssertionError defect;
    private int frameCount;
    private final JvmClass.Bytes frames = new JvmClass.Bytes();
    private int lastFrame = -1;
    /** The types of the variables, the parameters first. */
    private final ArrayList<Class<?>> locals = new ArrayList<>();
    private final int maxStack;
    private final JvmClass owner;
    /** The places that jumps lead to, if the code keeps track of the variables. */
    private final ArrayList<Place> places = new ArrayList<>();
    /** Whether the code goes on from the last instruction, as far as it keeps track. */
    private boolean reachable = true;
    /** The parts of the code with a handler. The JVM takes the first one that covers an instruction. */
    private final ArrayList<Region> regions = new ArrayList<>();
    private int slots;

    public JvmCode(JvmClass owner) {
        this.owner = owner;
        maxStack = MAX_STACK;
    }

    /**
     * Start a method that can create variables at any place. A variable only has to have a value where the code reads
     * it. All parameters have one.
     *
     * @param maxStack
     *            the most operands that an instruction sequence has at a time
     */
    public JvmCode(JvmClass owner, int maxStack) {
        this.owner = owner;
        this.maxStack = maxStack;
        assigned = new BitSet();
    }

    /** Add a variable or a parameter, and return its slot. */
    public int addLocal(Class<?> type) {
        int slot = slots;
        locals.add(type);
        slots += sizeOf(type);
        return slot;
    }

    /** Add a parameter, and return its slot. */
    public int addParameter(Class<?> type) {
        int slot = addLocal(type);
        assigned.set(slot);
        return slot;
    }

    /** Create an array with a constant length. */
    public JvmCode array(Class<?> type, int length) {
        push(length);
        if (type.isPrimitive()) {
            code.u1(NEWARRAY).u1(type == int.class ? T_INT : T_DOUBLE);
        } else {
            code.u1(ANEWARRAY).u2(owner.constant(type));
        }
        return this;
    }

    /** Let the jumps to a label lead here. */
    public void bind(Label label) {
        bindWith(label, null);
    }

    /**
     * Let the jumps to a label lead here. All of them have to come with values for certain variables, also those from
     * code that comes later. The code forgets about the other variables.
     */
    public void bind(Label label, BitSet needed) {
        assert !reachable || contains(assigned, needed) || note(needed);
        assert label.assigned == null || contains(label.assigned, needed) || note(needed);
        assigned = (BitSet) needed.clone();
        label.assigned = (BitSet) needed.clone();
        bind(label);
    }

    /** Start a handler. It finds the exception on the operand stack. */
    public void bindHandler(Label handler) {
        bindWith(handler, Throwable.class);
    }

    /** Start a handler where certain variables have a value, which they do in all of the code that it belongs to. */
    public void bindHandler(Label handler, BitSet needed) {
        assigned = (BitSet) needed.clone();
        handler.assigned = (BitSet) needed.clone();
        bindHandler(handler);
    }

    private void bindWith(Label label, Class<?> operand) {
        label.position = code.size();
        for (int jump : label.jumps) {
            patch(jump, label.position);
        }
        label.jumps.clear();
        for (int[] entry : label.entries) {
            code.set4(entry[0], label.position - entry[1]);
        }
        label.entries.clear();
        if (assigned != null) {
            reach(label, operand);
            return;
        }
        if (label.position == lastFrame) {
            return;
        }
        int delta = label.position - lastFrame - 1;
        if (frameCount == 0) {
            // The first frame describes the variables, and the others refer to it.
            frames.u1(255).u2(delta).u2(locals.size());
            for (Class<?> local : locals) {
                writeType(local);
            }
            frames.u2(operand == null ? 0 : 1);
            if (operand != null) {
                writeType(operand);
            }
        } else if (operand != null) {
            frames.u1(SAME_LOCALS_1_STACK_ITEM_FRAME_EXTENDED).u2(delta);
            writeType(operand);
        } else if (delta < 64) {
            frames.u1(delta);
        } else {
            frames.u1(SAME_FRAME_EXTENDED).u2(delta);
        }
        lastFrame = label.position;
        frameCount++;
    }

    public JvmCode cast(Class<?> type) {
        code.u1(CHECKCAST).u2(owner.constant(type));
        return this;
    }

    /** Add an instruction without operands. */
    public JvmCode emit(int instruction) {
        code.u1(instruction);
        reachable &= instruction != ARETURN && instruction != ATHROW && instruction != IRETURN && instruction != RETURN;
        return this;
    }

    public JvmCode get(JvmClass.Member field) {
        code.u1(GETFIELD).u2(owner.constant(field));
        return this;
    }

    /** The slots that have a value on every way to this place. */
    public BitSet getAssigned() {
        return (BitSet) assigned.clone();
    }

    /**
     * Send the exceptions of a class between two labels to a handler, unless they are part of a region that the code
     * has already.
     */
    public void guard(Label start, Label end, Label handler, Class<? extends Throwable> type) {
        regions.add(new Region(start, end, handler, type == Throwable.class ? 0 : owner.constant(type)));
    }

    /** The place that the code has reached. No jump leads there. */
    public Label here() {
        Label label = new Label();
        label.position = code.size();
        label.assigned = assigned == null ? null : (BitSet) assigned.clone();
        return label;
    }

    /** Add a constant to a variable, which takes a longer instruction if one of them needs more than a byte. */
    public JvmCode increment(int slot, int amount) {
        if (amount != (short) amount) {
            return load(int.class, slot).push(amount).emit(IADD).store(int.class, slot);
        }
        if (slot < 256 && amount == (byte) amount) {
            code.u1(IINC).u1(slot).u1(amount);
        } else {
            code.u1(WIDE).u1(IINC).u2(slot).u2(amount);
        }
        return this;
    }

    public JvmCode instanceOf(Class<?> type) {
        code.u1(INSTANCEOF).u2(owner.constant(type));
        return this;
    }

    public JvmCode invoke(JvmClass.Member target) {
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

    /** Whether the code goes on from the last instruction. Only code that keeps track of its variables can tell. */
    public boolean isReachable() {
        return reachable;
    }

    public void jump(int instruction, Label target) {
        int start = code.size();
        leaveTo(target);
        reachable &= instruction != GOTO;
        code.u1(instruction).u2(0);
        if (target.position < 0) {
            target.jumps.add(start);
        } else {
            patch(start, target.position);
        }
    }

    /** Note the variables that a jump leaves with. */
    private void leaveTo(Label target) {
        if (assigned == null) {
            return;
        }
        if (target.position >= 0) {
            assert contains(assigned, target.assigned) || note(target.assigned);
        } else if (target.assigned == null) {
            target.assigned = (BitSet) assigned.clone();
        } else {
            target.assigned.and(assigned);
        }
    }

    public JvmCode load(Class<?> type, int slot) {
        assert assigned == null || assigned.get(slot) || note(slot);

        return variable(type == double.class ? DLOAD : type == long.class ? LLOAD : type == int.class ? ILOAD : ALOAD,
                slot);
    }

    /** Create an instance of the class that the method belongs to. */
    JvmCode newInstance() {
        code.u1(NEW).u2(owner.self()).u1(DUP).u1(INVOKESPECIAL).u2(owner.selfConstructor());
        return this;
    }

    /** Remember a mistake. It only counts if the method becomes a part of a class. */
    private boolean note(Object slots) {
        if (defect == null) {
            defect = new AssertionError("No value in " + slots);
        }
        return true;
    }

    private void patch(int jump, int target) {
        code.set2(jump + 1, target - jump);
    }

    public JvmCode push(double value) {
        if (Double.doubleToRawLongBits(value) == 0 || value == 1) {
            code.u1(DCONST_0 + (int) value);
        } else {
            code.u1(LDC2_W).u2(owner.constant(value));
        }
        return this;
    }

    public JvmCode push(int value) {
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

    public JvmCode push(long value) {
        if (value == 0 || value == 1) {
            code.u1(LCONST_0 + (int) value);
        } else {
            code.u1(LDC2_W).u2(owner.constant(value));
        }
        return this;
    }

    /** Push an object that the class keeps, as a constant. */
    public JvmCode push(Object object, Class<?> type) {
        code.u1(GETSTATIC).u2(owner.constant(object, type));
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

    public JvmCode put(JvmClass.Member field) {
        code.u1(PUTFIELD).u2(owner.constant(field));
        return this;
    }

    /** Write a static field by its constant. */
    JvmCode putStatic(int field) {
        code.u1(PUTSTATIC).u2(field);
        return this;
    }

    /** Go on at a label with the variables that have a value on every way there. */
    private void reach(Label label, Class<?> operand) {
        if (label.assigned == null) {
            label.assigned = (BitSet) assigned.clone();
        } else if (reachable) {
            label.assigned.and(assigned);
        }
        assigned = (BitSet) label.assigned.clone();
        reachable = true;
        if (!places.isEmpty() && places.get(places.size() - 1).position == label.position) {
            places.remove(places.size() - 1);
        }
        places.add(new Place(label.position, label.assigned, operand));
    }

    /** The bytes of the instructions so far. */
    public int size() {
        return code.size();
    }

    public JvmCode store(Class<?> type, int slot) {
        if (assigned != null) {
            assigned.set(slot);
        }
        return variable(
                type == double.class ? DSTORE : type == long.class ? LSTORE : type == int.class ? ISTORE : ASTORE,
                slot);
    }

    /** Jump to the label that the integer on the operand stack selects, or to the last one if there is none. */
    public void tableSwitch(Label[] targets, Label other) {
        int start = code.size();
        for (Label target : targets) {
            leaveTo(target);
        }
        leaveTo(other);
        reachable = false;
        code.u1(TABLESWITCH);
        while (code.size() % Integer.BYTES != 0) {
            code.u1(0);
        }
        writeEntry(other, start);
        code.u4(0).u4(targets.length - 1);
        for (Label target : targets) {
            writeEntry(target, start);
        }
    }

    private JvmCode variable(int instruction, int slot) {
        if (slot < 256) {
            code.u1(instruction).u1(slot);
        } else {
            code.u1(WIDE).u1(instruction).u2(slot);
        }
        return this;
    }

    private void writeEntry(Label target, int start) {
        if (target.position < 0) {
            target.entries.add(new int[]{code.size(), start});
        }
        code.u4(target.position < 0 ? 0 : target.position - start);
    }

    /** Describe the places that jumps lead to, each with its own variables. */
    private void writePlaces() {
        for (Place place : places) {
            frames.u1(255).u2(place.position - lastFrame - 1);
            lastFrame = place.position;
            frameCount++;
            // A slot without a value counts on its own, also if it is one of two.
            ArrayList<Class<?>> types = new ArrayList<>();
            int slot = 0;
            for (Class<?> local : locals) {
                if (slot >= place.assigned.length()) {
                    break;
                }
                if (place.assigned.get(slot)) {
                    types.add(local);
                } else {
                    types.addAll(Collections.nCopies(sizeOf(local), null));
                }
                slot += sizeOf(local);
            }
            frames.u2(types.size());
            types.forEach(this::writeType);
            frames.u2(place.operand == null ? 0 : 1);
            if (place.operand != null) {
                writeType(place.operand);
            }
        }
    }

    /** Write the content of the Code attribute behind its name. */
    void writeTo(JvmClass.Bytes method) {
        if (defect != null) {
            throw defect;
        }
        writePlaces();
        int table = frameCount == 0 ? 0 : owner.utf8("StackMapTable");
        method.u4(12 + code.size() + 8 * regions.size() + (table == 0 ? 0 : 8 + frames.size()));
        method.u2(maxStack).u2(slots).u4(code.size()).append(code).u2(regions.size());
        for (Region region : regions) {
            method.u2(region.start.position).u2(region.end.position).u2(region.handler.position).u2(region.type);
        }
        if (table == 0) {
            method.u2(0);
        } else {
            method.u2(1).u2(table).u4(2 + frames.size()).u2(frameCount).append(frames);
        }
    }

    /** Write the type of a variable or an operand as the verifier knows it, or null for a slot without a value. */
    private void writeType(Class<?> type) {
        if (type == null) {
            frames.u1(0);
        } else if (type == int.class) {
            frames.u1(1);
        } else if (type == double.class) {
            frames.u1(3);
        } else if (type == long.class) {
            frames.u1(4);
        } else {
            frames.u1(7).u2(owner.constant(type));
        }
    }

    private static boolean contains(BitSet slots, BitSet others) {
        BitSet missing = (BitSet) others.clone();
        missing.andNot(slots);
        return missing.isEmpty();
    }

    private static int sizeOf(Class<?> type) {
        return type == double.class || type == long.class ? 2 : 1;
    }

    /** A place in the code that jumps lead to. */
    public static final class Label {
        /** The slots that have a value on every way here, if the code keeps track of them. */
        private BitSet assigned;
        /** The entries of tables that wait for the position: where each one is, and where its instruction starts. */
        private final ArrayList<int[]> entries = new ArrayList<>();
        /** The jumps that wait for the position. */
        private final ArrayList<Integer> jumps = new ArrayList<>();
        private int position = -1;

        /** Whether a jump in front of the label leads to it. */
        public boolean isUsed() {
            return !jumps.isEmpty() || !entries.isEmpty();
        }
    }

    /** A place that jumps lead to, with the slots that have a value there and the type of the only operand, or null. */
    private record Place(int position, BitSet assigned, Class<?> operand) {
    }

    /** A part of the code whose exceptions go to a handler. The type is the index of their class, or 0 for all. */
    private record Region(Label start, Label end, Label handler, int type) {
    }
}
