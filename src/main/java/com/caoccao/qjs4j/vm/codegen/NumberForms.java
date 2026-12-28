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

import com.caoccao.qjs4j.vm.loop.BranchingValueLoop;
import com.caoccao.qjs4j.vm.loop.GeneralValueLoop;
import com.caoccao.qjs4j.vm.loop.ValueLoop;

import java.util.BitSet;

/**
 * How the generated code of a plan keeps the numbers of its registers. A plan has a double for each of them. Where the
 * steps show that a register can only hold integers of a limited size, the code has an int or a long instead. That
 * matters most for a sum such as {@code s = (s + x) | 0}. With doubles, each iteration would wait for two conversions
 * of the one before it.
 * <p>
 * V8 selects the representation of a value in its optimizing compilers in the same way, from its range and from what
 * its readers make of it.
 */
final class NumberForms implements StepOperands {
    /** Not known to be an integer. */
    private static final int ANY = 64;
    /** The bits of an int besides its sign. */
    private static final int INT = Integer.SIZE - 1;
    /** The bits of an array length. */
    private static final int LENGTH = 32;
    /** A sum of this many numbers with this many bits is exact as a double and as a long. */
    private static final int MAX_BITS = 48;
    static final int MAX_TERMS = 8;

    /** The magnitude of the integers in each register, or {@link #ANY}. No integer is a negative zero. */
    private final int[] bits;
    /** The registers whose value from before the loop has to be an integer, which the steps do not show. */
    private final BitSet checked = new BitSet();
    private final BitSet constants = new BitSet();
    private final ValueLoop plan;
    /** How many operands read the number of each register. */
    private final int[] readers;
    private final ValueLoop.Step[] steps;
    /** The sums that only an operation on integers reads. It computes them itself; see {@link #isDeferred}. */
    private final BitSet sums = new BitSet();
    /** How many steps write the number of each register. */
    private final int[] writers;

    /**
     * @param integers
     *            whether to expect an integer in a variable that the loop only assigns integers to
     */
    NumberForms(ValueLoop plan, LoopCompiler.Flow flow, boolean integers) {
        this.plan = plan;
        steps = plan.steps;
        bits = new int[plan.numbers.length];
        readers = new int[bits.length];
        writers = new int[bits.length];
        findConstants();
        for (int i = 0; i < bits.length; i++) {
            bits[i] = constants.get(i) ? bitsOf(plan.numbers[i]) : 0;
        }
        for (ValueLoop.Step step : steps) {
            StepOperands.visit(plan, step, this);
            if (writesNumber(step)) {
                writers[step.output()]++;
            }
        }
        for (ValueLoop.Move move : plan.moves) {
            writers[move.target()]++;
            readers[move.source()]++;
        }
        for (ValueLoop.Input input : plan.inputs) {
            if (!constants.get(input.register())) {
                bits[input.register()] = integers && writers[input.register()] > 0 ? INT : ANY;
                checked.set(input.register());
            }
        }
        if (plan instanceof GeneralValueLoop general) {
            for (ValueLoop.Step step : general.invariants) {
                bits[step.output()] = ANY;
            }
        }
        for (ValueLoop.Output output : plan.outputs) {
            bits[output.register] = integers ? Math.max(bits[output.register], INT) : ANY;
            checked.set(output.register);
            readers[output.register]++;
        }
        if (plan.loop != null) {
            // A batch only starts here with a small integer as its counter.
            bits[plan.loop.counter()] = INT;
            checked.clear(plan.loop.counter());
        }
        settle();
        for (int i = steps.length - 1; i >= 0; i--) {
            if (canDefer(i, flow)) {
                sums.set(i);
            }
        }
    }

    /** The number of bits of the exact result of a step, or {@link #ANY}. */
    private int bitsOf(ValueLoop.Step step) {
        int left = step.left();
        int right = step.right();
        return switch (step.opcode()) {
            // A constant without a sign bit limits the result.
            case ValueLoop.AND -> Math.min(isPositive(left) ? bits[left] : INT, isPositive(right) ? bits[right] : INT);
            case ValueLoop.INT32 -> Math.min(bits[left], INT);
            case ValueLoop.OR, ValueLoop.SAR, ValueLoop.SHL, ValueLoop.XOR -> INT;
            case ValueLoop.ADD, ValueLoop.SUB -> limit(Math.max(bits[left], bits[right]) + 1);
            // Zero times a negative number is a negative zero.
            case ValueLoop.MUL -> isPositive(left) || isPositive(right) ? limit(bits[left] + bits[right]) : ANY;
            case ValueLoop.LENGTH -> step.toValue() ? ANY : LENGTH;
            case BranchingValueLoop.MOVE -> bits[left];
            case BranchingValueLoop.TEST -> step.unboxed() ? 1 : ANY;
            default -> ANY;
        };
    }

    /**
     * Whether an operation on integers can compute a sum itself, which has no other reader. The sum of doubles that
     * turn out to be integers then needs no conversion of the result.
     */
    private boolean canDefer(int index, LoopCompiler.Flow flow) {
        ValueLoop.Step sum = steps[index];
        int output = sum.output();
        if (sum.opcode() != ValueLoop.ADD && sum.opcode() != ValueLoop.SUB || bitsOf(sum) != ANY || readers[output] != 1
                || writers[output] != 1 || countTerms(index, 0) > MAX_TERMS) {
            return false;
        }
        for (int i = index + 1; i < steps.length && flow.labels[i] == null; i++) {
            ValueLoop.Step step = steps[i];
            if (reads(step, output)) {
                if (!sums.get(i)) {
                    return isIntegerOperation(step);
                }
                // The reader is a part of a sum itself, so it takes even longer until something reads the operands.
                output = step.output();
            }
            if (flow.endsBlock(i)
                    || writesNumber(step) && (step.output() == sum.left() || step.output() == sum.right())) {
                return false;
            }
        }
        return false;
    }

    /** Add the operands of a sum to a count. Each can be the result of another sum in front of it. */
    private int countTerms(int index, int count) {
        return countTerms(steps[index].right(), index, countTerms(steps[index].left(), index, count));
    }

    private int countTerms(int register, int before, int count) {
        // Only the single reader of a sum can compute it, so no sum counts twice.
        for (int i = before - 1; i >= 0 && count <= MAX_TERMS && readers[register] == 1; i--) {
            ValueLoop.Step step = steps[i];
            if (writesNumber(step) && step.output() == register) {
                return step.opcode() == ValueLoop.ADD || step.opcode() == ValueLoop.SUB
                        ? countTerms(i, count)
                        : count + 1;
            }
        }
        return count + 1;
    }

    /** Find the registers that no batch and no step writes. */
    private void findConstants() {
        constants.set(0, bits.length);
        for (ValueLoop.Input input : plan.inputs) {
            if (input.number()) {
                constants.clear(input.register());
            }
        }
        if (plan instanceof GeneralValueLoop general) {
            for (ValueLoop.Step step : general.invariants) {
                constants.clear(step.output());
            }
        }
        for (ValueLoop.Step step : steps) {
            if (writesNumber(step)) {
                constants.clear(step.output());
            }
        }
        for (ValueLoop.Move move : plan.moves) {
            if (move.number()) {
                constants.clear(move.target());
            }
        }
        if (plan.loop != null) {
            constants.clear(plan.loop.counter());
        }
    }

    boolean isConstant(int register) {
        return constants.get(register);
    }

    /** Whether the step is a sum that its reader computes. */
    boolean isDeferred(int index) {
        return sums.get(index);
    }

    private boolean isPositive(int register) {
        return constants.get(register) && plan.numbers[register] > 0 && bits[register] <= INT;
    }

    /** Whether the code has to check the register before the first iteration. */
    boolean needsCheck(int register) {
        return checked.get(register) && !constants.get(register) && typeOf(register) != double.class;
    }

    @Override
    public void readNumber(int register) {
        readers[register]++;
    }

    private boolean reads(ValueLoop.Step step, int register) {
        Search search = new Search(register);
        StepOperands.visit(plan, step, search);
        return search.found;
    }

    @Override
    public void readValue(int register) {
        // Only numbers have different forms.
    }

    /** Widen the registers until each of them can hold what every step writes there. */
    private void settle() {
        for (boolean changed = true; changed;) {
            changed = false;
            for (ValueLoop.Step step : steps) {
                changed |= writesNumber(step) && widen(step.output(), bitsOf(step));
            }
            for (ValueLoop.Move move : plan.moves) {
                changed |= move.number() && widen(move.target(), bits[move.source()]);
            }
        }
    }

    /** The type of the local variable for a register. */
    Class<?> typeOf(int register) {
        return typeOfBits(bits[register]);
    }

    /** The type in which a step can compute its result. */
    Class<?> typeOf(ValueLoop.Step step) {
        return typeOfBits(bitsOf(step));
    }

    private boolean widen(int register, int count) {
        // The next iteration would widen a variable again, up to the last bit.
        int target = checked.get(register) && count > INT ? ANY : count;
        if (target <= bits[register]) {
            return false;
        }
        bits[register] = target;
        return true;
    }

    private static int bitsOf(double value) {
        int integer = (int) value;
        return ValueLoop.isInt32(value) ? Integer.SIZE - Integer.numberOfLeadingZeros(integer ^ integer >> INT) : ANY;
    }

    /** Whether an operation converts its operands to 32-bit integers. */
    private static boolean isIntegerOperation(ValueLoop.Step step) {
        return switch (step.opcode()) {
            case ValueLoop.AND, ValueLoop.INT32, ValueLoop.OR, ValueLoop.SAR, ValueLoop.SHL, ValueLoop.XOR -> true;
            default -> false;
        };
    }

    private static int limit(int bits) {
        return bits <= MAX_BITS ? bits : ANY;
    }

    private static Class<?> typeOfBits(int bits) {
        return bits <= INT ? int.class : bits <= MAX_BITS ? long.class : double.class;
    }

    static boolean writesNumber(ValueLoop.Step step) {
        return switch (step.opcode()) {
            case ValueLoop.ADD, ValueLoop.AND, ValueLoop.DIV, ValueLoop.INT32, ValueLoop.MOD, ValueLoop.MUL,
                    ValueLoop.OR, ValueLoop.SAR, ValueLoop.SHL, ValueLoop.SUB, ValueLoop.XOR, BranchingValueLoop.MOVE,
                    BranchingValueLoop.UNBOX ->
                true;
            case BranchingValueLoop.TEST -> step.unboxed() || step.toNumber();
            default -> step.toNumber();
        };
    }

    /** Finds out whether a step reads the number of a register. */
    private static final class Search implements StepOperands {
        private boolean found;
        private final int register;

        Search(int register) {
            this.register = register;
        }

        @Override
        public void readNumber(int register) {
            found |= register == this.register;
        }

        @Override
        public void readValue(int register) {
            // The search is about numbers.
        }
    }
}
