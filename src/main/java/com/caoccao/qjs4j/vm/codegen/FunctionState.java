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
package com.caoccao.qjs4j.vm.codegen;

import com.caoccao.qjs4j.core.JSBoolean;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.loop.ValueLoop;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * What the {@link FunctionCompiler} knows about the locals and the operand stack at some place: the form that each
 * value has there, and which variables of the generated code hold it.
 * <p>
 * The operand stack only exists here. An instruction that moves operands generates no code, and one that pushes a local
 * or a constant does not either.
 */
final class FunctionState {
    private static final int ROOM = 8;

    /** Whether the frame has the present values of the parameters. */
    boolean arguments;
    int depth;
    /** Whether the variable for the frame holds one. */
    boolean frame;
    final Item[] locals;
    Item[] stack;

    FunctionState(int locals) {
        this(new Item[locals], new Item[ROOM], 0, false, false);
        Arrays.fill(this.locals, Item.UNUSED);
    }

    private FunctionState(Item[] locals, Item[] stack, int depth, boolean frame, boolean arguments) {
        this.locals = locals;
        this.stack = stack;
        this.depth = depth;
        this.frame = frame;
        this.arguments = arguments;
    }

    FunctionState copy() {
        return new FunctionState(locals.clone(), stack.clone(), depth, frame, arguments);
    }

    /** A home that no operand uses. The first ones belong to the locals. */
    int findHome() {
        return findHome(locals.length);
    }

    /** The first home from a given one on that no operand uses. */
    int findHome(int home) {
        int free = home;
        for (int i = 0; i < depth; i++) {
            if (stack[i].uses(free)) {
                free++;
                i = -1;
            }
        }
        return free;
    }

    /** Take in another way to the same place. Return whether that changes anything. */
    boolean join(FunctionState other) {
        if (depth != other.depth) {
            throw new AssertionError(depth + " or " + other.depth + " operands");
        }
        boolean changed = frame && !other.frame || arguments && !other.arguments;
        frame &= other.frame;
        arguments &= other.arguments;
        for (int i = 0; i < locals.length; i++) {
            Item item = locals[i].join(other.locals[i]);
            changed |= !item.equals(locals[i]);
            locals[i] = item;
        }
        for (int i = 0; i < depth; i++) {
            Item item = stack[i].join(other.stack[i]);
            changed |= !item.equals(stack[i]);
            stack[i] = item;
        }
        return changed;
    }

    Item peek(int offset) {
        return stack[depth - 1 - offset];
    }

    Item pop() {
        return stack[--depth];
    }

    void push(Item item) {
        if (depth == stack.length) {
            stack = Arrays.copyOf(stack, depth + ROOM);
        }
        stack[depth++] = item;
    }

    /** Note that a home now holds its value in another form as well. */
    void refine(Item item, Item refined) {
        if (item.home < 0) {
            return;
        }
        if (item.home < locals.length && locals[item.home].equals(item)) {
            locals[item.home] = refined;
        }
        for (int i = 0; i < depth; i++) {
            if (stack[i].equals(item)) {
                stack[i] = refined;
            }
        }
    }

    void set(int offset, Item item) {
        stack[depth - 1 - offset] = item;
    }

    /** The instructions at which a {@code finally} block can go on. */
    record Addresses(Set<Integer> places) {
    }

    /**
     * The elements of an array that has not been created.
     *
     * @param index
     *            how many an iterator has passed
     */
    record Elements(List<Item> items, int index) {
    }

    enum Form {
        /**
         * The instruction at which a {@code finally} block goes on, as an integer unless it is always the same. The
         * detail is the set of the possible ones.
         */
        ADDRESS,
        /** A reference, or a number if that is null. */
        ANY,
        /** An array that has not been created, because it only passes the elements on. */
        ARRAY,
        /** An integer that is 0 or 1. */
        BOOLEAN,
        /** A value that is always the same and needs no variable. */
        CONSTANT,
        /** The iterator of such an array, with the elements that are left. */
        ELEMENTS,
        INTEGER,
        /** Something on the operand stack that is no value of the script. */
        INTERNAL,
        /** An iterator, or an array that the loop iterates without one and the index of the next element. */
        ITERATOR,
        /** The marker of a handler or of an iterator, which is always the same. */
        MARKER,
        /** The method that steps an iterator, or null for an array without one. */
        NEXT,
        /** A number that is not known to be an integer. */
        NUMBER,
        /** A reference, which can also be one to a number. */
        REFERENCE,
        /** The frame has the value, because other code can change it. */
        SHARED,
        /** Nobody reads the local any more. */
        UNUSED;

        boolean isNumeric() {
            return this == INTEGER || this == NUMBER;
        }
    }

    /**
     * A local or an operand.
     *
     * @param home
     *            tells the variables that hold the value: the number of a local, or a higher one
     * @param detail
     *            what is always the same, or null
     * @param hole
     *            whether the value can be the marker of a variable that has not been initialized
     * @param sample
     *            a value that this one has probably been before, or null. It only tells what is worth trying.
     */
    record Item(Form form, int home, Object detail, boolean hole, JSValue sample) {
        static final int NOWHERE = -1;
        static final Item UNUSED = new Item(Form.UNUSED, NOWHERE, null, false);

        Item(Form form, int home, Object detail, boolean hole) {
            this(form, home, detail, hole, null);
        }

        static Item constant(JSValue value) {
            return new Item(Form.CONSTANT, NOWHERE, value, value == VirtualMachine.UNINITIALIZED_MARKER, value);
        }

        static Item of(Form form, int home) {
            return new Item(form, home, null, false);
        }

        Item at(int home) {
            return new Item(form, home, detail, hole, sample);
        }

        /** The same with an example of the value. */
        Item like(JSValue sample) {
            return new Item(form, home, detail, hole, sample);
        }

        @Override
        public boolean equals(Object object) {
            return object instanceof Item other && form == other.form && home == other.home && hole == other.hole
                    && isSame(detail, other.detail);
        }

        /** The form that a variable for the value has. */
        Form generalForm() {
            if (form == Form.CONSTANT) {
                return detail instanceof JSNumber number
                        ? ValueLoop.isInt32(number.value()) ? Form.INTEGER : Form.NUMBER
                        : detail instanceof JSBoolean ? Form.BOOLEAN : Form.REFERENCE;
            }
            return form;
        }

        @Override
        public int hashCode() {
            return form.hashCode() * 31 + home;
        }

        boolean isConstant(JSValue value) {
            return form == Form.CONSTANT && detail == value;
        }

        /** Whether this is a value of the script. */
        boolean isValue() {
            return switch (form) {
                case ANY, BOOLEAN, CONSTANT, INTEGER, NUMBER, REFERENCE -> true;
                default -> false;
            };
        }

        /** Whether a home belongs to this item or to an element of an array that has not been created. */
        boolean uses(int home) {
            return this.home == home || detail instanceof Elements elements
                    && elements.items.stream().anyMatch(element -> element.uses(home));
        }

        /** The instructions at which a {@code finally} block can go on. */
        Set<Integer> addresses() {
            return ((Addresses) detail).places;
        }

        /** What is known about a value that is one of two. */
        Item join(Item other) {
            if (form == other.form && isSame(detail, other.detail) && hole == other.hole) {
                return this;
            }
            if (form == Form.ADDRESS && other.form == Form.ADDRESS) {
                Set<Integer> places = new TreeSet<>(addresses());
                places.addAll(other.addresses());
                return new Item(form, home, new Addresses(places), false);
            }
            Form result = join(generalForm(), other.generalForm());
            return new Item(result, home, null, hole || other.hole, sample == other.sample ? sample : null);
        }

        private static boolean isSame(Object first, Object second) {
            return first == second
                    || first instanceof JSNumber left && second instanceof JSNumber right
                            && Double.doubleToRawLongBits(left.value()) == Double.doubleToRawLongBits(right.value())
                    || first != null && !(first instanceof JSNumber) && !(first instanceof JSValue)
                            && first.equals(second);
        }

        private static Form join(Form first, Form second) {
            if (first == second) {
                return first;
            }
            if (first.isNumeric() && second.isNumeric()) {
                return Form.NUMBER;
            }
            if (first == Form.UNUSED || second == Form.UNUSED) {
                return Form.UNUSED;
            }
            if (first.isNumeric() || second.isNumeric() || first == Form.ANY || second == Form.ANY) {
                return Form.ANY;
            }
            if (first == Form.BOOLEAN && second == Form.REFERENCE
                    || first == Form.REFERENCE && second == Form.BOOLEAN) {
                return Form.REFERENCE;
            }
            throw new AssertionError(first + " or " + second);
        }
    }
}
