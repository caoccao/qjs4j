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

import com.caoccao.qjs4j.core.JSArray;
import com.caoccao.qjs4j.core.JSTypedArray;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.function.NumberFunction;
import com.caoccao.qjs4j.core.function.NumberMethod;
import com.caoccao.qjs4j.vm.Interpreter;
import com.caoccao.qjs4j.vm.loop.BranchingValueLoop;
import com.caoccao.qjs4j.vm.loop.GeneralValueLoop;
import com.caoccao.qjs4j.vm.loop.LoopNest;
import com.caoccao.qjs4j.vm.loop.ValueLoop;

import java.util.Arrays;
import java.util.BitSet;

/**
 * How the generated code of a plan keeps the numbers of its registers. A plan has a double for each of them. Where the
 * steps show that a register can only hold integers of a limited size, the code has an int or a long instead. That
 * matters most for a sum such as {@code s = (s + x) | 0}. With doubles, each iteration would wait for two conversions
 * of the one before it.
 * <p>
 * A sum without {@code | 0} has no such limit. Within a batch it cannot leave the range in which a double holds every
 * integer, though, if it begins far enough from the end of that range and only integers of 32 bits are added. A long
 * has the same value then. The numbers that a step reads from an array usually are such integers. If they are no more
 * than the terms of a sum, the step checks that and reads them as integers.
 * <p>
 * V8 selects the representation of a value in its optimizing compilers in the same way, from its range and from what
 * its readers make of it.
 */
final class NumberForms implements StepOperands {
    /** Not known to be an integer. */
    private static final int ANY = 64;
    /** The bits of the magnitude that a counter can have at the start of a batch. */
    private static final int COUNTER = 30;
    /** Marks a register whose value does not depend on the counter that {@link #findGrowth} is about. */
    private static final long INDEPENDENT = -1;
    /** The bits of an int besides its sign. */
    private static final int INT = Integer.SIZE - 1;
    /** The bits of an array length. */
    private static final int LENGTH = 32;
    /** The additions and subtractions of an iteration with which the bits of a {@link #SUM} are enough. */
    private static final int MAX_ADDITIONS = 256;
    /** A sum of this many numbers with this many bits is exact as a double and as a long. */
    private static final int MAX_BITS = 48;
    static final int MAX_TERMS = 8;
    /**
     * What {@link #findGrowth} has for a value that an iteration does not get by adding small integers to a variable.
     */
    private static final long NO_GROWTH = -2;
    /** The elements of an array to look at to find out if it holds integers. */
    private static final int SAMPLES = 8;
    /**
     * The bits of a sum. At the start of a batch it has one bit less. The {@link #MAX_ADDITIONS} of an iteration add at
     * most 2 to the power of 40, and those of a whole batch 2 to the power of 50. A double holds each such integer.
     */
    private static final int SUM = 52;
    /** The additions and subtractions of an iteration. */
    private int additions;
    /** The magnitude of the integers in each register, or {@link #ANY}. No integer is a negative zero. */
    private final int[] bits;

    /**
     * The registers whose value from before the loop has to be an integer, which the steps do not show, and those that
     * change from one iteration of a loop inside to the next.
     */
    private final BitSet checked = new BitSet();
    private final BitSet constants = new BitSet();
    /** The bits of the magnitude that a counter can have at the start of a batch. At the end it has one more. */
    private final int counterBits;
    /** The variables that no batch can take further than that. */
    private final BitSet counters = new BitSet();
    /** The steps that read a number which has to be a 32-bit integer. They take a negative zero for a zero. */
    private final BitSet exact = new BitSet();
    /** The registers that only a loop inside changes. They have no value at the start of a batch. */
    private final BitSet inner = new BitSet();
    private final boolean integerFields;
    /** The largest magnitude that a variable can have at the start of a batch. */
    private final double[] limits;
    /** The passes of a batch, each of which makes every addition at most once, and the additions that this allows. */
    private final int maxAdditions;
    private final int maxPasses;
    private final ValueLoop plan;
    /** How many operands read the number of each register. */
    private final int[] readers;
    private final ValueLoop.Step[] steps;
    /** The sums that only an operation on integers reads. It computes them itself; see {@link #isDeferred}. */
    private final BitSet sums = new BitSet();
    /** How many steps write the number of each register. */
    private final int[] writers;

    /**
     * @param samples
     *            what the registers of the plan hold now, as far as it is known
     * @param items
     *            values that an iterator gives, or null
     * @param integers
     *            whether to expect an integer in a variable that the loop only assigns integers to
     * @param integerFields
     *            whether all numeric field reads are guarded as signed integers on entry
     */
    NumberForms(ValueLoop plan, LoopCompiler.Flow flow, JSValue[] samples, double[] items, boolean integers,
            boolean integerFields) {
        this.integerFields = integerFields;
        this.plan = plan;
        steps = plan.steps;
        bits = new int[plan.numbers.length];
        readers = new int[bits.length];
        writers = new int[bits.length];
        limits = new double[bits.length];
        maxPasses = plan instanceof LoopNest ? LoopNest.MAX_PASSES : ValueLoop.MAX_BATCH;
        // An index such as j + 1 fits into an int as well then.
        counterBits = plan instanceof LoopNest ? COUNTER - 1 : COUNTER;
        maxAdditions = MAX_ADDITIONS / (maxPasses / ValueLoop.MAX_BATCH);
        findConstants();
        for (ValueLoop.Step step : steps) {
            StepOperands.visit(plan, step, this);
            if (writesNumber(step)) {
                writers[step.output()]++;
            }
            if (isSum(step)) {
                additions++;
            }
        }
        for (ValueLoop.Move move : plan.moves) {
            writers[move.target()]++;
            readers[move.source()]++;
        }
        for (ValueLoop.Output output : plan.outputs) {
            readers[output.register]++;
        }
        if (integers) {
            findExactReads(samples, items);
        }
        do {
            initialize(integers);
            settle();
        } while (dropExactReads());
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
            case ValueLoop.SHR -> isShifted(right) ? INT : Integer.SIZE;
            case ValueLoop.EVALUATE -> bitsOf(step, functionOf(step));
            case ValueLoop.ADD, ValueLoop.SUB ->
                bitsOfSum(Math.max(bits[left], bits[right]), Math.min(bits[left], bits[right]));
            // Zero times a negative number is a negative zero.
            case ValueLoop.MUL -> isPositive(left) || isPositive(right) ? limit(bits[left] + bits[right]) : ANY;
            case ValueLoop.FIELD -> integerFields ? INT : ANY;
            case ValueLoop.LENGTH -> step.toValue() ? ANY : LENGTH;
            case ValueLoop.CALL -> LoopCompiler.isNumberMethod(step) ? ((NumberMethod) step.intrinsic()).bits() : ANY;
            case ValueLoop.ELEMENT, GeneralValueLoop.NEXT -> isExact(step) ? INT : ANY;
            case BranchingValueLoop.MOVE -> bits[left];
            case BranchingValueLoop.TEST -> step.unboxed() ? 1 : ANY;
            default -> ANY;
        };
    }

    /** The bits of what a function gives that suits the operands of a step. */
    private int bitsOf(ValueLoop.Step step, NumberFunction function) {
        if (function.form().result != int.class) {
            return function.form() == NumberFunction.Form.TEST ? 1 : ANY;
        }
        return function == step.intrinsic().numberFunction() ? INT : Math.max(bits[step.left()], bits[step.right()]);
    }

    /** The bits of the sum of two numbers with these bits. A {@link #SUM} stays one if the other number is small. */
    private int bitsOfSum(int most, int least) {
        return most != SUM ? limit(most + 1) : least <= LENGTH && additions <= maxAdditions ? SUM : ANY;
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

    /**
     * Take back the exact reads that do not make a sum an integer, or whose result a step reads that would notice the
     * difference between the two zeros.
     *
     * @return whether there are any, so that the forms have to be found again
     */
    private boolean dropExactReads() {
        if (exact.isEmpty()) {
            return false;
        }
        // The exact reads that can make a register a zero of the wrong sign.
        BitSet[] origins = new BitSet[bits.length];
        BitSet useful = new BitSet();
        BitSet wrong = new BitSet();
        for (int i = 0; i < steps.length; i++) {
            ValueLoop.Step step = steps[i];
            Origins operands = new Origins(origins);
            StepOperands.visit(plan, step, operands);
            BitSet found = operands.found;
            if (exact.get(i)) {
                found = new BitSet();
                found.set(i);
            } else if (found.isEmpty()) {
                continue;
            } else if (isSum(step) && typeOf(step) != double.class) {
                useful.or(found);
                // Adding a zero to another integer has the same result for both of them.
                boolean lost = step.opcode() == ValueLoop.ADD
                        ? origins[step.left()] == null || origins[step.right()] == null
                        : origins[step.left()] == null;
                if (lost) {
                    continue;
                }
            } else if (isIntegerOperation(step) || isComparison(step)) {
                continue;
            } else if (step.opcode() != BranchingValueLoop.MOVE) {
                wrong.or(found);
                continue;
            }
            if (checked.get(step.output())) {
                wrong.or(found);
            }
            if (origins[step.output()] == null) {
                origins[step.output()] = new BitSet();
            }
            origins[step.output()].or(found);
        }
        for (ValueLoop.Move move : plan.moves) {
            if (move.number() && origins[move.source()] != null) {
                wrong.or(origins[move.source()]);
            }
        }
        BitSet dropped = (BitSet) exact.clone();
        dropped.andNot(useful);
        dropped.or(wrong);
        exact.andNot(dropped);
        return !dropped.isEmpty();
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

    /**
     * Find the steps that read integers from an array. There is nothing to gain unless they go into a sum, which
     * {@link #dropExactReads} finds out.
     */
    private void findExactReads(JSValue[] samples, double[] items) {
        for (int i = 0; i < steps.length; i++) {
            ValueLoop.Step step = steps[i];
            if (step.toNumber() && !step.toValue()
                    && (step.opcode() == ValueLoop.ELEMENT
                            ? holdsIntegers(samples[step.left()])
                            : step.opcode() == GeneralValueLoop.NEXT && items != null && holdsIntegers(items))) {
                exact.set(i);
            }
        }
    }

    /**
     * Find out how far an iteration can move a counter, a variable that it only adds constants to. Where a path gives
     * the counter another value, it starts over with that one.
     *
     * @return the distance, or a negative number if the variable is no counter
     */
    private long findGrowth(int variable) {
        long[] growth = new long[bits.length];
        long[] starts = new long[bits.length];
        Arrays.fill(growth, INDEPENDENT);
        Arrays.fill(starts, INDEPENDENT);
        growth[variable] = 0;
        for (ValueLoop.Step step : steps) {
            if (writesNumber(step)) {
                boolean moves = step.opcode() == BranchingValueLoop.MOVE;
                long distance = moves
                        ? growth[step.left()]
                        : isSum(step) ? findGrowth(growth, step.left(), step.right()) : INDEPENDENT;
                follow(growth, starts, step.output(), distance, moves ? bits[step.left()] : bitsOf(step));
            }
        }
        for (ValueLoop.Move move : plan.moves) {
            if (move.number()) {
                follow(growth, starts, move.target(), growth[move.source()], bits[move.source()]);
            }
        }
        return growth[variable];
    }

    /** The distance of a sum or a difference from the counter that one of its operands holds, plus something. */
    private long findGrowth(long[] growth, int left, int right) {
        if (growth[left] == INDEPENDENT && growth[right] == INDEPENDENT) {
            return INDEPENDENT;
        }
        int term = growth[left] == INDEPENDENT ? left : right;
        long distance = growth[term == left ? right : left];
        return constants.get(term) && bits[term] <= COUNTER && distance != NO_GROWTH
                ? distance + (long) Math.abs(plan.numbers[term])
                : NO_GROWTH;
    }

    /**
     * Note what a step or a move writes into a register.
     *
     * @param starts
     *            how far a value can be from any start of the counter that a register has without depending on it
     * @param count
     *            the bits of what the register gets
     */
    private void follow(long[] growth, long[] starts, int register, long distance, int count) {
        if (distance == INDEPENDENT) {
            // A counter that starts over has to stay as small as it can be at the start of a batch.
            distance = count <= counterBits ? 0 : NO_GROWTH;
            if (growth[register] == INDEPENDENT) {
                starts[register] = farthest(starts[register], distance);
                return;
            }
        }
        growth[register] = farthest(farthest(growth[register], distance), starts[register]);
    }

    /** What computes a step: the function of the step, or the one for integers if the operands are. */
    NumberFunction functionOf(ValueLoop.Step step) {
        NumberFunction function = step.intrinsic().numberFunction();
        return function.integers() != null && bits[step.left()] <= INT && bits[step.right()] <= INT
                ? function.integers()
                : function;
    }

    /**
     * The largest magnitude that a register can have at the start of a batch.
     *
     * @return the magnitude, or 0 when the register can hold any number
     */
    double getLimit(int register) {
        return checked.get(register) && !inner.get(register) && !constants.get(register)
                && typeOf(register) != double.class ? limits[register] : 0;
    }

    /** Begin with the smallest forms, which {@link #settle} widens. */
    private void initialize(boolean integers) {
        checked.clear();
        counters.clear();
        for (int i = 0; i < bits.length; i++) {
            bits[i] = constants.get(i) ? bitsOf(plan.numbers[i]) : 0;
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
        }
        if (plan instanceof LoopNest nest) {
            // These begin with what the way into the loop gives them, but change with every iteration like the others.
            for (LoopNest.Loop loop : nest.loops) {
                for (int parameter : loop.parameters) {
                    checked.set(parameter);
                    inner.set(parameter);
                }
            }
        }
        Arrays.fill(limits, Integer.MAX_VALUE);
        if (plan.loop != null) {
            // A batch only starts here with a small integer as its counter.
            bits[plan.loop.counter()] = INT;
            checked.clear(plan.loop.counter());
        }
    }

    boolean isConstant(int register) {
        return constants.get(register);
    }

    /** Whether the step is a sum that its reader computes. */
    boolean isDeferred(int index) {
        return sums.get(index);
    }

    /** Whether a step reads a number that has to be a 32-bit integer. */
    boolean isExact(int index) {
        return exact.get(index);
    }

    private boolean isExact(ValueLoop.Step step) {
        for (int i = exact.nextSetBit(0); i >= 0; i = exact.nextSetBit(i + 1)) {
            if (steps[i] == step) {
                return true;
            }
        }
        return false;
    }

    private boolean isPositive(int register) {
        return constants.get(register) && plan.numbers[register] > 0 && bits[register] <= INT;
    }

    /** Whether a distance to shift by moves the sign bit of an integer. */
    private boolean isShifted(int distance) {
        return constants.get(distance) && (Interpreter.int32(plan.numbers[distance]) & Integer.SIZE - 1) != 0;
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
        if (counters.get(register) && count <= Integer.SIZE) {
            // The addition that would need another bit is the one that the limit allows for.
            return false;
        }
        int target = checked.get(register) && count > counterBits + 1 ? widenVariable(register, count) : count;
        if (target <= bits[register]) {
            return false;
        }
        bits[register] = target;
        return true;
    }

    /**
     * The bits of a variable that gets a number with more than 31 of them. The next iteration would widen it again, and
     * so on, but a batch is limited.
     */
    private int widenVariable(int register, int count) {
        if (count == ANY) {
            return ANY;
        }
        if (bits[register] <= INT) {
            long growth = findGrowth(register);
            if (growth >= 0 && growth < (1L << counterBits) / maxPasses) {
                limits[register] = 1L << counterBits;
                counters.set(register);
                return counterBits + 1;
            }
        }
        counters.clear(register);
        if (count <= INT) {
            return count;
        }
        limits[register] = 1L << SUM - 1;
        return SUM;
    }

    private static int bitsOf(double value) {
        int integer = (int) value;
        return ValueLoop.isInt32(value) ? Integer.SIZE - Integer.numberOfLeadingZeros(integer ^ integer >> INT) : ANY;
    }

    private static long farthest(long first, long second) {
        return first == NO_GROWTH || second == NO_GROWTH ? NO_GROWTH : Math.max(first, second);
    }

    private static boolean holdsIntegers(double[] numbers) {
        for (int i = 0; i < Math.min(numbers.length, SAMPLES); i++) {
            if ((int) numbers[i] != numbers[i]) {
                return false;
            }
        }
        return numbers.length > 0;
    }

    /** Whether an array holds integers, as far as a few of its elements tell. */
    private static boolean holdsIntegers(JSValue sample) {
        int length = sample instanceof JSArray array && array.hasUnboxedElements()
                ? (int) Math.min(array.getLength(), Integer.MAX_VALUE)
                : sample instanceof JSTypedArray typed && !typed.hasBigIntElements()
                        ? (int) Math.min(typed.getLength(), Integer.MAX_VALUE)
                        : 0;
        double[] numbers = new double[Math.min(length, SAMPLES)];
        for (int i = 0; i < numbers.length; i++) {
            numbers[i] = ValueLoop.elementNumber(sample, (int) ((long) i * length / numbers.length));
        }
        return holdsIntegers(numbers);
    }

    /** Whether a step compares two numbers, or one with zero. */
    private static boolean isComparison(ValueLoop.Step step) {
        return switch (step.opcode() == BranchingValueLoop.TEST ? step.site() : step.opcode()) {
            case BranchingValueLoop.EQUAL, BranchingValueLoop.LESS, BranchingValueLoop.LESS_EQUAL,
                    BranchingValueLoop.NONZERO ->
                true;
            default -> false;
        };
    }

    /** Whether an operation converts its operands to 32-bit integers. */
    private static boolean isIntegerOperation(ValueLoop.Step step) {
        return switch (step.opcode()) {
            case ValueLoop.AND, ValueLoop.INT32, ValueLoop.OR, ValueLoop.SAR, ValueLoop.SHL, ValueLoop.SHR,
                    ValueLoop.XOR ->
                true;
            case ValueLoop.EVALUATE -> step.intrinsic().numberFunction().form().operand == int.class;
            default -> false;
        };
    }

    private static boolean isSum(ValueLoop.Step step) {
        return step.opcode() == ValueLoop.ADD || step.opcode() == ValueLoop.SUB;
    }

    private static int limit(int bits) {
        return bits <= MAX_BITS ? bits : ANY;
    }

    private static Class<?> typeOfBits(int bits) {
        return bits <= INT ? int.class : bits <= SUM ? long.class : double.class;
    }

    static boolean writesNumber(ValueLoop.Step step) {
        return switch (step.opcode()) {
            case ValueLoop.ADD, ValueLoop.AND, ValueLoop.DIV, ValueLoop.EVALUATE, ValueLoop.INT32, ValueLoop.MOD,
                    ValueLoop.MUL, ValueLoop.OR, ValueLoop.SAR, ValueLoop.SHL, ValueLoop.SHR, ValueLoop.SUB,
                    ValueLoop.XOR, BranchingValueLoop.MOVE, BranchingValueLoop.UNBOX ->
                true;
            case BranchingValueLoop.TEST -> step.unboxed() || step.toNumber();
            default -> step.toNumber();
        };
    }

    /** Collects the exact reads that the operands of a step depend on. */
    private static final class Origins implements StepOperands {
        private final BitSet found = new BitSet();
        private final BitSet[] origins;

        Origins(BitSet[] origins) {
            this.origins = origins;
        }

        @Override
        public void readNumber(int register) {
            if (origins[register] != null) {
                found.or(origins[register]);
            }
        }

        @Override
        public void readValue(int register) {
            // Only a number can come from an exact read.
        }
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
