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

package com.caoccao.qjs4j.vm.loop;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.function.NumberFunction;
import com.caoccao.qjs4j.core.property.GlobalVariableCache;
import com.caoccao.qjs4j.core.property.JSPropertyCache;
import com.caoccao.qjs4j.core.regexp.RegExpLegacyStatics;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import com.caoccao.qjs4j.vm.Interpreter;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.codegen.CompiledLoop;
import com.caoccao.qjs4j.vm.function.FunctionCaches;
import com.caoccao.qjs4j.vm.numeric.NumericLoop;
import com.caoccao.qjs4j.vm.numeric.NumericLoopDecoder;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * A counted loop over a straight-line body that mixes numbers with other values. Every value the body computes has its
 * own register. A number that feeds arithmetic stays unboxed in {@code numbers}. A value that a call, a property read
 * or a binding needs is a reference in {@code values}. The decoder decides which of the two each register keeps, so a
 * block-scoped binding or an intermediate string costs no operand stack traffic.
 * <p>
 * No step runs script, and none has a visible effect before the last guard of its iteration, except that a match
 * replaces the last one. A failed guard drops the registers of the unfinished iteration, takes its matches back and
 * publishes the iterations before it. The interpreter then repeats that iteration from the loop header, where it runs
 * any conversion, getter or exception in the ordinary way.
 * <p>
 * A {@code try} block adds no step, because a step that would throw fails its guard instead. A body with conditions,
 * concatenations or calls of functions runs in a {@link BranchingValueLoop}, and a loop with a test or a step of
 * another form, or one that creates objects or stores into them, in a {@link GeneralValueLoop}. The steps of each class
 * have a loop of their own. C2 arranges it by how often each kind of step has run, so the bodies of arithmetic, reads
 * and method calls here need one apart from the others.
 * <p>
 * A script function that the loop calls becomes a part of the body; see {@link InlinedFunction}. The closures of a
 * function share the plan. It holds no object of the running script.
 * <p>
 * A plan that has done enough work gets JVM bytecode of its own; see {@link CompiledLoop}. It still loads the registers
 * and publishes them, and its steps can take over after any iteration.
 */
public class ValueLoop {
    public static final int ADD = 0;
    public static final int AND = 1;
    public static final int BOX = 2;
    public static final int CALL = 3;
    public static final int COMPUTED = 4;
    public static final int DIV = 5;
    public static final int ELEMENT = 6;
    /** Compute the {@link NumberFunction} of a built-in function that the loop calls, or of an operator. */
    public static final int EVALUATE = 7;
    public static final int FIELD = 8;
    public static final int INT32 = 9;
    public static final int LENGTH = 10;
    /** The most iterations of a batch. The generated code relies on it to tell how far a sum can grow. */
    public static final int MAX_BATCH = 1024;
    /** Completed iterations that pay for loading the registers and for the one that failed. */
    public static final int MIN_PROGRESS = 32;
    public static final int MOD = 11;
    public static final int MUL = 12;
    public static final int OR = 13;
    /** Intervals to leave to ordinary dispatch, which can teach a property cache the receivers, before trying again. */
    static final int RETRY_INTERVALS = 8;
    public static final int SAR = 14;
    public static final int SHL = 15;
    public static final int SHR = 16;
    public static final int SUB = 17;

    public static final int XOR = 18;

    /** Calls, whose resolved targets one batch can keep. */
    final int calls;
    /** The generated code of the steps, or null as long as the plan has not run enough. */
    public CompiledLoop compiled;
    public final boolean counterValue;
    /** Whether the plan assumes that some value is a number, although the function that takes it does not need one. */
    boolean expectsNumbers;
    /** Whether the last run ended because the loop did. The steps of a counted loop do not tell. */
    boolean finished;
    /**
     * The most handler dispatches the interpreter would charge for one iteration, whichever path it takes. An array
     * pattern counts as one, although it can take more.
     */
    final int handlerCost;
    public final Input[] inputs;
    public final JSValue[] literals;
    /** The test and the step of a counted loop, or null when the steps include both. */
    public final NumericLoopDecoder.Header loop;
    /**
     * The variable that kept the plan from starting, or null. A body without conditions only reports a function that it
     * computes itself.
     */
    Mismatch mismatch;
    public final Move[] moves;
    public final double[] numbers;
    public final Output[] outputs;
    boolean returnsSoon;
    public int skip;
    final int stackSpace;
    public final Step[] steps;
    /** Whether the last run stopped in between because HotSpot has not compiled the generated code yet. */
    private boolean warmsUp;
    /** The steps that the plan has run without generated code, or a negative number once it has asked for that. */
    private long work;

    ValueLoop(NumericLoopDecoder.Header loop, int stackSpace, int handlerCost, int calls, boolean counterValue,
            double[] numbers, JSValue[] literals, Input[] inputs, Step[] steps, Move[] moves, Output[] outputs) {
        this.loop = loop;
        this.stackSpace = stackSpace;
        this.handlerCost = handlerCost;
        this.calls = calls;
        this.counterValue = counterValue;
        this.numbers = numbers;
        this.literals = literals;
        this.inputs = inputs;
        this.steps = steps;
        this.moves = moves;
        this.outputs = outputs;
    }

    /**
     * Execute a batch. It can be longer than a poll interval once the generated code has run for a while. The jumps
     * that the interpreter does not know about are charged here then.
     *
     * @return the number of completed iterations, but not more than one interval, zero when the plan does not apply.
     *         The next one starts at the loop header.
     */
    public final int execute(StackFrame frame, int sp) {
        int count = execute(frame, sp, getBatchLimit(), true);
        if (count > Interpreter.BACKWARD_JUMPS_PER_POLL) {
            frame.virtualMachine.interruptCounter -= count - Interpreter.BACKWARD_JUMPS_PER_POLL;
            return Interpreter.BACKWARD_JUMPS_PER_POLL;
        }
        return count;
    }

    /**
     * @param limit
     *            the most iterations to complete. The interrupt counter has to cover them.
     * @param complete
     *            whether to run the steps where the generated code does not
     */
    final int execute(StackFrame frame, int sp, int limit, boolean complete) {
        VirtualMachine virtualMachine = frame.virtualMachine;
        finished = false;
        returnsSoon = false;
        warmsUp = false;
        if (skip > 0) {
            skip--;
            return 0;
        }
        if (frame.stack().length - sp < stackSpace || virtualMachine.interruptCounter <= handlerCost * limit) {
            return 0;
        }
        Batch batch = new Batch(virtualMachine, numbers.clone(), literals.clone(), limit);
        if (!start(frame, sp, batch)) {
            skip = RETRY_INTERVALS;
            return 0;
        }
        try {
            if (complete) {
                iterate(batch);
                settle(batch);
            } else {
                iterateCompiled(batch);
            }
        } catch (JSTerminationException e) {
            // Charge through the interrupted call. The stores of its iteration stay uncommitted.
            virtualMachine.interruptCounter -= steps[batch.position].cost;
            throw e;
        } finally {
            batch.dropMatches();
            if (batch.count != 0) {
                for (Output output : outputs) {
                    output.publish(frame, batch.numbers, batch.values);
                }
                finish(frame, batch);
                virtualMachine.interruptCounter -= batch.count * handlerCost;
            }
        }
        return batch.count;
    }

    /**
     * Execute the iterations that the generated code covers. The plan gets the code here if it has none. The caller has
     * another way to run what is left of an interval, unless the loop {@link #isFinished()}.
     *
     * @param limit
     *            the most iterations to complete, as {@link #limitBatch} allows them
     * @return the number of completed iterations
     */
    public final int executeCompiled(StackFrame frame, int sp, int limit) {
        return execute(frame, sp, limit, false);
    }

    /** Publish the position of the loop after the completed iterations of a batch. */
    void finish(StackFrame frame, Batch batch) {
        frame.locals[loop.counter()] = JSNumber.of(batch.numbers[loop.counter()]);
    }

    /** The most iterations of a batch that {@link #execute(StackFrame, int)} runs. */
    private int getBatchLimit() {
        return compiled != null && compiled.isSettled() ? limitBatch(MAX_BATCH) : Interpreter.BACKWARD_JUMPS_PER_POLL;
    }

    /**
     * Run iterations of a batch step by step, up to its limit, the end of the loop or a guard that fails. Generated
     * code does the same; see {@link CompiledLoop#run}.
     */
    void interpret(Batch batch) {
        VirtualMachine virtualMachine = batch.virtualMachine;
        double[] numbers = batch.numbers;
        JSValue[] values = batch.values;
        JSContext context = virtualMachine.context;
        JSNativeCallback.Pure[] targets = new JSNativeCallback.Pure[calls];
        Step[] steps = this.steps;
        int counter = loop.counter();
        double index = numbers[counter];
        double bound = numbers[loop.limit()];
        int limit = batch.limit;
        int count = batch.count;
        int position = 0;
        int budget = virtualMachine.interruptCounter;
        try {
            iteration : while (count < limit && Interpreter.compare(loop.comparison(), index, bound)) {
                budget = virtualMachine.interruptCounter;
                if (counterValue) {
                    values[counter] = JSNumber.of(index);
                }
                for (position = 0; position < steps.length; position++) {
                    Step step = steps[position];
                    JSValue result;
                    switch (step.opcode) {
                        case ADD :
                            numbers[step.output] = numbers[step.left] + numbers[step.right];
                            continue;
                        case SUB :
                            numbers[step.output] = numbers[step.left] - numbers[step.right];
                            continue;
                        case MUL :
                            numbers[step.output] = numbers[step.left] * numbers[step.right];
                            continue;
                        case DIV :
                            numbers[step.output] = numbers[step.left] / numbers[step.right];
                            continue;
                        case MOD :
                            numbers[step.output] = numbers[step.left] % numbers[step.right];
                            continue;
                        case AND :
                            numbers[step.output] = Interpreter.int32(numbers[step.left])
                                    & Interpreter.int32(numbers[step.right]);
                            continue;
                        case OR :
                            numbers[step.output] = Interpreter.int32(numbers[step.left])
                                    | Interpreter.int32(numbers[step.right]);
                            continue;
                        case XOR :
                            numbers[step.output] = Interpreter.int32(numbers[step.left])
                                    ^ Interpreter.int32(numbers[step.right]);
                            continue;
                        case SHL :
                            numbers[step.output] = Interpreter.int32(numbers[step.left]) << Interpreter
                                    .int32(numbers[step.right]);
                            continue;
                        case SAR :
                            numbers[step.output] = Interpreter.int32(numbers[step.left]) >> Interpreter
                                    .int32(numbers[step.right]);
                            continue;
                        case SHR :
                            numbers[step.output] = shiftUnsigned(numbers[step.left], numbers[step.right]);
                            continue;
                        case EVALUATE :
                            numbers[step.output] = step.evaluate(numbers);
                            continue;
                        case INT32 :
                            numbers[step.output] = Interpreter.int32(numbers[step.left]);
                            continue;
                        case BOX :
                            values[step.output] = JSNumber.of(numbers[step.left]);
                            continue;
                        case CALL : {
                            JSValue receiver = values[step.left];
                            // No step can change a binding, a prototype or a method. A receiver that never changes, and
                            // any string, therefore reach the same method for the whole batch.
                            boolean stable = step.stable || receiver instanceof JSString;
                            JSNativeCallback.Pure target = stable ? targets[step.site] : null;
                            if (target == null) {
                                target = step.resolve(context, receiver, values);
                                if (target == null) {
                                    break iteration;
                                }
                                if (stable) {
                                    targets[step.site] = target;
                                }
                            }
                            result = step.unboxed
                                    ? target.evaluate(context, receiver, step.arity, numbers[step.right],
                                            numbers[step.second])
                                    : target.evaluate(context, receiver, step.arity, values[step.right],
                                            values[step.second]);
                            if (result == null) {
                                break iteration;
                            }
                            if (step.intrinsic == null) {
                                // Only the call of a native function checks for an interrupt in the interpreter.
                                virtualMachine.checkExecutionInterrupt();
                            }
                            break;
                        }
                        case FIELD :
                            result = step.field.get(context, values[step.left]);
                            break;
                        case LENGTH :
                            result = length(values[step.left]);
                            break;
                        case ELEMENT :
                            result = step.expected
                                    ? ownElement(values[step.left], numbers[step.right])
                                    : element(values[step.left], numbers[step.right]);
                            break;
                        case COMPUTED :
                            result = computed(values[step.left], values[step.right]);
                            break;
                        default :
                            throw new AssertionError(step.opcode);
                    }
                    if (result == null) {
                        break iteration;
                    }
                    if (step.toNumber) {
                        if (!(result instanceof JSNumber number)) {
                            break iteration;
                        }
                        numbers[step.output] = number.value();
                    }
                    if (step.toValue) {
                        values[step.output] = result;
                    }
                }
                for (Move move : moves) {
                    move.apply(numbers, values);
                }
                index += loop.increment();
                numbers[counter] = index;
                count++;
            }
            if (count < limit && Interpreter.compare(loop.comparison(), index, bound)) {
                // A guard failed. A callback such as trim polls as it runs, which ordinary dispatch will charge again.
                virtualMachine.interruptCounter = budget;
            }
        } finally {
            batch.count = count;
            batch.position = position;
        }
    }

    /** Whether the last run ended because the loop did. */
    public final boolean isFinished() {
        return finished;
    }

    /**
     * Run the iterations of a batch. A plan that has done enough work gets generated code. The interpreter of the steps
     * can continue after any iteration of that code, and does so for most of a batch until HotSpot has compiled it.
     */
    private void iterate(Batch batch) {
        CompiledLoop compiled = this.compiled;
        if (compiled == null) {
            interpret(batch);
            // A body that only assigns a value has no step.
            work += (long) batch.count * Math.max(steps.length, 1);
            if (work >= batch.virtualMachine.loopCompilationThreshold) {
                // Do not try again if the plan is not suitable.
                work = Long.MIN_VALUE;
                this.compiled = CompiledLoop.of(this, batch, true);
            }
            return;
        }
        int limit = batch.limit;
        int end = loop == null ? limit : loop.countIterations(batch.numbers, limit);
        if (end <= 0) {
            interpret(batch);
            return;
        }
        int share = compiled.share(end);
        batch.limit = share;
        boolean started = compiled.run(batch);
        batch.limit = limit;
        if (compiled.isUnsuitable(started && !batch.inexact)) {
            this.compiled = CompiledLoop.of(this, batch, false);
        }
        if (batch.count == share ? share < end : !started || batch.inexact) {
            // The steps do not depend on integers.
            interpret(batch);
        }
    }

    /** Run what the generated code covers of a batch. That is a small part until HotSpot has compiled it. */
    private void iterateCompiled(Batch batch) {
        if (compiled == null && work >= 0) {
            work = Long.MIN_VALUE;
            compiled = CompiledLoop.of(this, batch, true);
        }
        int limit = batch.limit;
        int end = loop == null ? limit : loop.countIterations(batch.numbers, limit);
        if (compiled == null || end <= 0) {
            finished = end == 0;
            return;
        }
        int share = compiled.share(end);
        batch.limit = share;
        boolean started = compiled.run(batch);
        if (compiled.isUnsuitable(started && !batch.inexact)) {
            compiled = CompiledLoop.of(this, batch, false);
        }
        if (batch.count == share && share < end) {
            warmsUp = true;
            return;
        }
        if (started && !batch.inexact) {
            batch.limit = batch.count == share ? limit : share;
            settle(batch);
            finished |= loop != null && batch.count == end && end < limit;
        }
    }

    /** Whether there has been an attempt to generate code for the plan without a result. */
    final boolean lacksCode() {
        return compiled == null && work < 0;
    }

    /** The most iterations of a batch, unless they would owe the interrupt counter more than it can hold. */
    public final int limitBatch(int limit) {
        return Math.min(limit, (VirtualMachine.INTERRUPT_CHECK_INTERVAL - 1) / Math.max(handlerCost, 1));
    }

    /**
     * Note that a call finds another function than the one that the plan computes. The plan can start nevertheless if
     * some paths do without the call.
     */
    final void noteOtherFunction(Input input, StackFrame frame) {
        if (input.variable.source == Source.BUILTIN) {
            mismatch = input.explain(frame);
        }
    }

    /**
     * Poll for an interrupt ahead of time if the counter does not cover another batch. Ordinary dispatch would have to
     * run the loop up to the next poll otherwise.
     */
    public final void pollEarly(VirtualMachine virtualMachine) {
        pollEarly(virtualMachine, getBatchLimit());
    }

    /**
     * @param limit
     *            the most iterations of the next batch
     */
    public final void pollEarly(VirtualMachine virtualMachine, int limit) {
        if (skip == 0 && virtualMachine.interruptCounter <= handlerCost * limit) {
            virtualMachine.chargeExecutionInterrupt(virtualMachine.interruptCounter);
        }
    }

    /** Whether the plan stopped at one iteration that it leaves to the interpreter and can continue after it. */
    public final boolean returnsSoon() {
        return returnsSoon;
    }

    /** Decide how to go on after a batch. */
    void settle(Batch batch) {
        if (batch.count < batch.limit
                && Interpreter.compare(loop.comparison(), batch.numbers[loop.counter()], batch.numbers[loop.limit()])) {
            settleFailure(batch.count);
        }
    }

    /** Leave an iteration whose guard has failed to the interpreter. */
    void settleFailure(int completed) {
        if (completed < MIN_PROGRESS) {
            skip = RETRY_INTERVALS;
        }
    }

    /** Load the registers of a batch. Return false when the plan cannot start. */
    boolean start(StackFrame frame, int sp, Batch batch) {
        for (Input input : inputs) {
            if (!input.load(frame, batch.numbers, batch.values)) {
                noteOtherFunction(input, frame);
                return false;
            }
        }
        return true;
    }

    /** The variable that kept the plan from starting, reported once, or null. */
    final Mismatch takeMismatch() {
        Mismatch reported = mismatch;
        mismatch = null;
        return reported;
    }

    /**
     * Whether the last run of {@link #executeCompiled} stopped in between only to let HotSpot compile the code first.
     */
    final boolean warmsUp() {
        return warmsUp;
    }

    /** The result of an arithmetic operation outside of the loops, whose steps have it inline. */
    static double compute(int opcode, double left, double right) {
        return switch (opcode) {
            case ADD -> left + right;
            case AND -> Interpreter.int32(left) & Interpreter.int32(right);
            case DIV -> left / right;
            case INT32 -> Interpreter.int32(left);
            case MOD -> left % right;
            case MUL -> left * right;
            case OR -> Interpreter.int32(left) | Interpreter.int32(right);
            case SAR -> Interpreter.int32(left) >> Interpreter.int32(right);
            case SHL -> Interpreter.int32(left) << Interpreter.int32(right);
            case SHR -> shiftUnsigned(left, right);
            case SUB -> left - right;
            case XOR -> Interpreter.int32(left) ^ Interpreter.int32(right);
            default -> throw new AssertionError(opcode);
        };
    }

    /** An element named by a number, or an own data property named by a string or a symbol. */
    public static JSValue computed(JSValue receiver, JSValue key) {
        if (key instanceof JSNumber number) {
            return element(receiver, number.value());
        }
        return receiver instanceof JSObject object ? object.findComputedData(key) : null;
    }

    public static JSValue element(JSValue receiver, double key) {
        int index = (int) key;
        return index == key ? element(receiver, index) : null;
    }

    public static JSValue element(JSValue receiver, int index) {
        if (index < 0) {
            return null;
        }
        if (receiver instanceof JSArray array) {
            JSValue element = array.getDenseElement(index);
            return element != null ? element : array.getMissingElement(index);
        }
        if (receiver instanceof JSString string) {
            return index < string.length() ? JSString.of(string.value().charAt(index)) : null;
        }
        if (receiver instanceof JSTypedArray array) {
            return array.getElementOrUndefined(index);
        }
        return receiver instanceof JSObject object ? object.findElement(index) : null;
    }

    /** An element that is a number. For anything else, {@link JSArray#isDenseNumber} is false. */
    public static double elementNumber(JSValue receiver, double key) {
        int index = (int) key;
        return elementNumber(receiver, index == key ? index : -1);
    }

    public static double elementNumber(JSValue receiver, int index) {
        if (index >= 0) {
            if (receiver instanceof JSArray array) {
                return array.getDenseNumber(index);
            }
            double number = JSObject.getUnboxedElement(receiver, index);
            if (JSArray.isDenseNumber(number)) {
                return number;
            }
        }
        return JSArray.toDenseNumber(element(receiver, index));
    }

    /** Whether a number is a 32-bit integer. A negative zero is not. */
    public static boolean isInt32(double value) {
        return (int) value == value && Double.doubleToRawLongBits(value) != Long.MIN_VALUE;
    }

    /** Whether a number is an integer up to a magnitude. A negative zero is not. */
    public static boolean isInteger(double value, double limit) {
        return Math.abs(value) <= limit && (long) value == value && Double.doubleToRawLongBits(value) != Long.MIN_VALUE;
    }

    public static JSValue length(JSValue receiver) {
        long length = lengthOf(receiver);
        return length >= 0 ? JSNumber.of(length) : null;
    }

    /** The length of a string, an array or a typed array, or -1. */
    public static long lengthOf(JSValue receiver) {
        if (receiver instanceof JSString string) {
            return string.length();
        }
        if (receiver instanceof JSArray array) {
            return array.getLength();
        }
        return receiver instanceof JSTypedArray array && array.hasIntrinsicLength() ? array.getLength() : -1;
    }

    /** The same for code that {@linkplain FunctionCaches#skipsHoles leaves out holes}: null unless there is one. */
    public static JSValue ownElement(JSValue receiver, double key) {
        int index = (int) key;
        return receiver instanceof JSArray array
                ? index == key && index >= 0 ? array.getDenseElement(index) : null
                : element(receiver, key);
    }

    /** The operator {@code >>>}. */
    static double shiftUnsigned(double left, double right) {
        return Integer.toUnsignedLong(Interpreter.int32(left) >>> Interpreter.int32(right));
    }

    /** The registers of the iterations up to one poll, and how far they have come. */
    public static final class Batch {
        /** The completed iterations. */
        public int count;
        /** Whether a guard or the end of the loop has ended the batch of a {@link LoopNest}, and not its length. */
        public boolean failed;
        /** Whether a number that had to be an integer has been another one. */
        public boolean inexact;
        /** The values that an iterator gives if the plan only uses them as numbers, or null. */
        public double[] itemNumbers;
        /** The values that an iterator gives, or null. */
        public JSIterator.Ahead items;
        JSIterator iterator;
        /** The most iterations to complete. */
        public int limit;
        /** Makes the stores of a {@link LoopNest} that do not wait, or null. */
        public UndoLog log;
        /** The last match of an iteration that is certain to complete, or null after {@link JSContext#close()}. */
        private RegExpLegacyStatics.Match match;
        /** Where the realm keeps its last match, or null if no step replaces it. */
        private RegExpLegacyStatics matches;
        public final double[] numbers;
        /** The passes through the headers of a {@link LoopNest} that are left. */
        public int passes;
        /**
         * The last header of a {@link LoopNest} that the batch has come to: 0 for that of the outermost loop, or 1 more
         * than the site of an inner one.
         */
        public int place;
        /** The step whose call has thrown, or the exit that has ended the batch. It means nothing after another end. */
        public int position;
        /** The passes through the headers of loops in functions that the interpreter has to repeat. */
        public int repeats;
        /** The passes that the outermost loop of a {@link LoopNest} leaves over. */
        public int reserve;
        /** The collection of the iterator, or null. */
        public JSObject source;
        public final JSValue[] values;
        public final VirtualMachine virtualMachine;

        Batch(VirtualMachine virtualMachine, double[] numbers, JSValue[] values, int limit) {
            this.virtualMachine = virtualMachine;
            this.numbers = numbers;
            this.values = values;
            this.limit = limit;
        }

        /** Take back the matches of an iteration that has not completed. The interpreter repeats it. */
        void dropMatches() {
            if (matches != null) {
                matches.setMatch(match);
            }
        }

        /** Keep the matches so far. The iteration is certain to complete. */
        public void keepMatches() {
            match = matches.getMatch();
        }

        /** Prepare for steps that replace the last match. */
        void recordMatches() {
            matches = virtualMachine.context.getRegExpLegacyStatics();
            keepMatches();
        }
    }

    /** The variables that a loop cannot count on, as the plans it had so far have shown. */
    public static final class Doubts {
        private static final int MAX_NEST_FAILURES = 20;
        private static final int MAX_PATIENCE = 1 << 20;
        private static final int MIN_PATIENCE = 16;
        /** Intervals since the last one in which the plan made no progress. */
        private int busy;
        /** Whether the loop has given up a plan that {@linkplain #expectsNumbers assumed} something about a value. */
        private boolean cautious;
        /** The additions of the functions that had concatenated strings when a plan was last decoded. */
        private int concatenations;
        /** Variables that a path has to test before it uses them. */
        private Set<Variable> doubtful = Set.of();
        /** The caches of the functions whose code the plan contains. */
        private List<FunctionCaches> functions = List.of();
        /** The passes after which it is time for a plan with the loops inside. */
        private long hotPasses = Long.MAX_VALUE;
        /** Intervals since the last one in which the plan made progress. */
        private int idle;
        /** Whether the loop has another one inside, or calls a function with one. */
        private boolean innerLoop;
        private final int minPatience;
        /** Whether the plan leaves out what only a plan with an {@link UndoLog} can do. */
        private boolean missesLog;
        /** Whether that is why the loop has no plan that does well. */
        private boolean needsLog;
        /** Whether there has been an attempt to have such a plan since the loop has last changed. */
        private boolean nested;
        /**
         * The plans with loops inside, one after the other, that have got generated code and gained nothing from it.
         */
        private int nestFailures;
        /** The passes through the loop and the ones inside since the last attempt to have a plan for all of them. */
        private long passes;
        /** The intervals without progress after which a new plan is worth its cost. */
        private int patience;
        /** Variables that did not exist or could not change when the body was about to assign them. */
        private Set<Variable> rejecting = Set.of();
        private boolean stale;
        private Mismatch suspect;

        public Doubts() {
            this(MIN_PATIENCE);
        }

        /**
         * @param minPatience
         *            the intervals without progress after which the first plan is given up. A loop that has another way
         *            to run can wait longer.
         */
        public Doubts(int minPatience) {
            this.minPatience = minPatience;
            patience = minPatience;
        }

        /**
         * Whether to decode a plan again, because an addition has concatenated strings for the first time or because
         * the same variable has stopped the plan twice. Once can be a variable that has no value yet. The next plan
         * makes no assumption about it and loads it where a path reads it.
         */
        public boolean addFrom(ValueLoop plan) {
            if (isNestDue()) {
                return true;
            }
            if (stale && missesLog) {
                // Without a log, a plan with the loops inside may do as well.
                needsLog |= nested || !innerLoop;
                innerLoop = true;
            }
            if (stale && plan != null) {
                cautious = plan.expectsNumbers;
                if (plan instanceof LoopNest nest) {
                    nestFailures = nest.isUseful() ? 0 : Math.min(nestFailures + 1, MAX_NEST_FAILURES);
                }
                nested = false;
            }
            if (stale || concatenations != countConcatenations()) {
                stale = false;
                observe(functions);
                return true;
            }
            Mismatch mismatch = plan == null ? null : plan.takeMismatch();
            if (mismatch == null || !mismatch.equals(suspect)) {
                suspect = mismatch == null ? suspect : mismatch;
                return false;
            }
            if (mismatch.variable.source.isCall()) {
                // The next plan contains the function that the loop calls then.
                suspect = null;
                return false;
            }
            Set<Variable> known = mismatch.rejects ? rejecting : doubtful;
            if (known.contains(mismatch.variable)) {
                return false;
            }
            HashSet<Variable> variables = new HashSet<>(known);
            variables.add(mismatch.variable);
            if (mismatch.rejects) {
                rejecting = variables;
            } else {
                doubtful = variables;
            }
            return true;
        }

        /** Whether the loop still has to show that a plan with the loops inside is worth its cost. */
        boolean awaitsNest() {
            return innerLoop && !nested;
        }

        private int countConcatenations() {
            int count = 0;
            for (FunctionCaches caches : functions) {
                count += caches.countConcatenations();
            }
            return count;
        }

        /** Whether the loop has another one inside, or calls a function with one. */
        public boolean hasInnerLoop() {
            return innerLoop;
        }

        /**
         * Whether the last plan of this loop did not run for a while. It expected a number where the values can be of
         * several types. The next one has the function test or convert a value that need not be a number.
         */
        boolean isCautious() {
            return cautious;
        }

        boolean isDoubtful(Variable variable) {
            return doubtful.contains(variable) || rejecting.contains(variable);
        }

        /** Whether it is time for a plan with the loops inside. */
        boolean isNestDue() {
            return awaitsNest() && passes >= hotPasses;
        }

        /** Whether the loop has run long enough for a plan with the loops inside, which can have to be made again. */
        boolean isNested() {
            return innerLoop && nested;
        }

        /** Whether an assignment to the variable needs the interpreter. */
        boolean isRejecting(Variable variable) {
            return rejecting.contains(variable);
        }

        /** Whether the next plan with the loops inside needs an {@link UndoLog}. */
        boolean needsLog() {
            return needsLog;
        }

        /** Note that a plan leaves out what happens in a loop. */
        void noteInnerLoop() {
            innerLoop = true;
        }

        /**
         * Note that a plan leaves out what only one with an {@link UndoLog} can do, such as a read of an array right
         * after a store into another element.
         *
         * @param always
         *            whether every iteration does it. Otherwise the plan has to show that it does badly.
         */
        void noteMissingLog(boolean always) {
            missesLog = true;
            needsLog |= always;
            innerLoop |= always;
        }

        /** Note that there has been an attempt to have a plan with the loops inside. */
        void noteNest() {
            nested = true;
            passes = 0;
        }

        /**
         * Note whether the plan ran in an interval of the loop. What the loop calls and reads can be of another kind
         * than before. If it has not used its plan for a while, or has none, it is time for a new one. The wait doubles
         * each time, so a loop that no plan covers does not keep paying, and starts over once a plan has done well.
         */
        public void observe(boolean progress) {
            if (progress) {
                idle = 0;
                if (++busy == patience) {
                    busy = 0;
                    patience = minPatience;
                }
                return;
            }
            busy = 0;
            if (++idle >= patience) {
                idle = 0;
                patience = Math.min(2 * patience, MAX_PATIENCE);
                stale = true;
            }
        }

        /** Note what the functions have done so far. The plan with their code builds on it. */
        void observe(List<FunctionCaches> functions) {
            this.functions = functions;
            concatenations = countConcatenations();
        }

        /**
         * Count the passes through a loop with others inside. A plan for all of them has to wait until they have done
         * enough work.
         *
         * @param early
         *            whether the interpreter has polled for this loop, because one inside has ended
         * @return whether the loop still waits
         */
        public boolean waitsForNest(StackFrame frame, boolean early) {
            if (!awaitsNest()) {
                return false;
            }
            long threshold = frame.virtualMachine.loopCompilationThreshold;
            if (threshold == Long.MAX_VALUE) {
                // Only generated code runs such a plan.
                innerLoop = false;
                return false;
            }
            hotPasses = threshold / LoopNest.STEPS_PER_PASS << nestFailures;
            passes += frame.caches.takeInnerJumps() + (early ? 1 : Interpreter.BACKWARD_JUMPS_PER_POLL);
            frame.caches.keepClimbing();
            return passes < hotPasses;
        }
    }

    /**
     * A value that stays the same for a batch, or a variable that carries one from an earlier iteration. Read it again
     * for every batch, because ordinary iterations can run in between.
     *
     * @param required
     *            whether the plan needs the value to start. A path that reads any other tests it first.
     * @param assigned
     *            whether a path of the plan assigns a variable from outside of the function. One that rejects the
     *            assignment, as a constant does, counts as missing.
     * @param origin
     *            what loads a value that the function with the loop does not name itself, or null
     */
    public record Input(Variable variable, int register, boolean number, boolean value, boolean required,
            boolean assigned, Origin origin) {
        /** Why the plan did not start with this value, or null when that says nothing about the variable. */
        Mismatch explain(StackFrame frame) {
            boolean rejects = false;
            int index = variable.index;
            if (variable.source == Source.ARRAY_ITERATION || variable.source == Source.OBJECT_PROTOTYPE
                    || variable.source == Source.UNSHARED) {
                // A script has changed how arrays iterate or what objects inherit, or has captured a variable. It can
                // undo that, or the next iteration closes the variable. Until then the plan does not start.
                return null;
            }
            if (variable.source == Source.PROPERTY) {
                // The next plan stores the property as the iterations do.
                return new Mismatch(variable, true);
            }
            if (variable.source == Source.GLOBAL) {
                JSContext context = frame.virtualMachine.context;
                GlobalVariableCache cache = origin instanceof InlinedFunction.Global global
                        ? global.cache()
                        : frame.caches.getGlobalVariableCache(index);
                if (cache.isForeign(context)) {
                    // Another realm that runs the same code uses the plan. This one never can.
                    return null;
                }
                rejects = assigned && !cache.isAssignable(context);
            } else if (variable.source == Source.CAPTURE && origin == null) {
                JSValue current = NumericLoop.receiver(frame, ~index);
                rejects = assigned && (current == null || current == VirtualMachine.UNINITIALIZED_MARKER);
            }
            return new Mismatch(variable, rejects);
        }

        /** What the variable holds, or null when a plan cannot use it. */
        JSValue find(StackFrame frame, JSValue[] values) {
            JSValue current = origin != null ? origin.load(this, frame, values) : loadOwn(frame);
            return current == VirtualMachine.UNINITIALIZED_MARKER ? null : current;
        }

        boolean load(StackFrame frame, double[] numbers, JSValue[] values) {
            JSValue current = find(frame, values);
            if (current == null) {
                return false;
            }
            if (number) {
                if (!(current instanceof JSNumber operand)) {
                    return false;
                }
                numbers[register] = operand.value();
            }
            if (value) {
                values[register] = current;
            }
            return true;
        }

        JSValue loadGlobal(GlobalVariableCache cache, JSContext context) {
            JSValue current = cache.get(context);
            if (!assigned) {
                return current;
            }
            // The initializer of a var is a store that ordinary dispatch does not teach the cache about.
            current = current != null ? current : cache.record(context);
            return cache.isAssignable(context) ? current : null;
        }

        private JSValue loadOwn(StackFrame frame) {
            int index = variable.index;
            return switch (variable.source) {
                case ARRAY_ITERATION ->
                    frame.virtualMachine.context.isArrayIterationIntact() ? JSUndefined.INSTANCE : null;
                case CAPTURE -> NumericLoop.receiver(frame, ~index);
                case GLOBAL -> frame.resolvesFreeNamesGlobally() && !frame.hasDynamicVarBindings()
                        ? loadGlobal(frame.caches.getGlobalVariableCache(index), frame.virtualMachine.context)
                        : null;
                case GLOBAL_OBJECT -> loadGlobalObject(frame.caches, frame.virtualMachine.context);
                case LOCAL -> frame.locals[index];
                case THIS -> frame.thisArg;
                case UNSHARED -> frame.isCaptured(index) ? null : JSUndefined.INSTANCE;
                default -> throw new AssertionError(variable);
            };
        }

        /** The global object, unless a read by the name in the index can find its properties by inheritance. */
        JSValue loadGlobalObject(FunctionCaches caches, JSContext context) {
            JSObject object = context.getGlobalObject();
            return variable.index >= 0 && caches.getFieldReadCache(variable.index).inheritsFrom(object) ? null : object;
        }
    }

    /**
     * A variable that kept a plan from starting.
     *
     * @param rejects
     *            whether the body assigns the variable, which does not exist or cannot change
     */
    record Mismatch(Variable variable, boolean rejects) {
    }

    /** Commit a variable that the next iteration reads. The guards of this iteration have all passed. */
    public record Move(int source, int target, boolean number, boolean value) {
        /** The move that a step makes, or null for any other step. */
        static Move of(Step step) {
            boolean number = step.opcode == BranchingValueLoop.MOVE;
            return number || step.opcode == BranchingValueLoop.COPY
                    ? new Move(step.left, step.output, number, !number)
                    : null;
        }

        void apply(double[] numbers, JSValue[] values) {
            if (number) {
                numbers[target] = numbers[source];
            }
            if (value) {
                values[target] = values[source];
            }
        }
    }

    /** Loads what a function that the loop calls brings along; see {@link InlinedFunction}. */
    interface Origin {
        /**
         * @param values
         *            the registers, which hold the inputs in front of this one
         * @return null when the plan cannot use the value
         */
        JSValue load(Input input, StackFrame frame, JSValue[] values);

        /** The register that decides about the value and must not change during a batch, or -1. */
        default int source() {
            return ValueLoopGraph.UNASSIGNED;
        }

        /** Give a variable the value that it has after a batch. */
        default void store(StackFrame frame, JSValue[] values, JSValue value) {
            throw new AssertionError(this);
        }
    }

    /**
     * A capture or a global that the body assigns. No script runs between the assignments of a batch, so storing the
     * last value once has the effect of all of them.
     */
    static final class OuterOutput extends Output {
        OuterOutput(Variable variable, int register, boolean number) {
            super(variable, register, number);
        }

        @Override
        void publish(StackFrame frame, double[] numbers, JSValue[] values) {
            JSValue value = number ? JSNumber.of(numbers[register]) : values[register];
            int index = variable.index;
            if (variable.source == Source.CAPTURE) {
                frame.varRefs[index].set(value);
            } else if (!frame.caches.getGlobalVariableCache(index).put(frame.virtualMachine.context, value)) {
                throw new IllegalStateException("A batch changed where a global is");
            }
        }
    }

    /**
     * A local the body assigns. A binding declared inside the body is dead at the loop header and needs no store.
     * <p>
     * An {@link OuterOutput} has a class of its own, so C2 keeps its code out of the loops that only assign locals.
     */
    public static class Output {
        final boolean number;
        public final int register;
        final Variable variable;

        Output(Variable variable, int register, boolean number) {
            this.variable = variable;
            this.register = register;
            this.number = number;
        }

        void publish(StackFrame frame, double[] numbers, JSValue[] values) {
            // The register of a local has the number of the local.
            frame.locals[register] = number ? JSNumber.of(numbers[register]) : values[register];
        }

        static Output of(Variable variable, int register, boolean number) {
            return variable.source == Source.LOCAL
                    ? new Output(variable, register, number)
                    : new OuterOutput(variable, register, number);
        }
    }

    enum Source {
        /** No value, but the condition that an array pattern on an array runs no script. */
        ARRAY_ITERATION,
        /** What a bound function calls, or what it calls that with. */
        BOUND,
        /** No value, but the condition that a call finds the built-in function that the plan computes. */
        BUILTIN,
        CAPTURE,
        /** What the closures that the plan creates in one place have in common. */
        CLOSURE,
        /** No value, but the condition that the closures share exactly the variables that they shared before. */
        CLOSURES,
        /** A function whose code the plan contains. */
        FUNCTION,
        GLOBAL,
        /** The object that has the globals as properties. */
        GLOBAL_OBJECT,
        LOCAL,
        /** What a call finds as a method of an object that stays the same. */
        METHOD,
        /** No value, but the condition that a new object inherits nothing under the names that the plan assigns. */
        OBJECT_PROTOTYPE,
        /** No value, but the condition that no property with a register has another name in the plan. */
        PROPERTIES,
        /** A property of an object that stays the same, which the plan assigns. */
        PROPERTY,
        /** What the instances of a class inherit from, or the parent of its constructor. */
        PROTOTYPE,
        THIS,
        /** No value, but the condition that no closure has captured the variable that the first iteration closes. */
        UNSHARED;

        /** Whether the value depends on functions rather than on a variable. */
        boolean isCall() {
            return this == BOUND || this == CLOSURE || this == CLOSURES || this == FUNCTION || this == METHOD
                    || this == PROTOTYPE;
        }
    }

    /**
     * One operation on registers.
     *
     * @param opcode
     *            the operation
     * @param left
     *            the left operand, the receiver, or the value to move or test
     * @param right
     *            the right operand, the key or the first argument
     * @param second
     *            the second argument
     * @param output
     *            the result. A jump and a test that holds as {@code expected} continue after this position instead.
     * @param callee
     *            the function to call, or -1 when {@code field} names a method of the receiver or the call has an
     *            {@code intrinsic}
     * @param arity
     *            the number of arguments
     * @param site
     *            the index of a call among the calls of the body, or the test that a {@code TEST} stores
     * @param stable
     *            whether a call has the same target for a whole batch
     * @param unboxed
     *            whether a call takes its arguments, or a {@code TEST} gives its result, as unboxed numbers
     * @param expected
     *            the outcome of a test that takes the branch, or that a {@code TEST} stores as true. For an
     *            {@code EXIT}, whether it leaves the loop. For a {@code DISTINCT}, whether both registers may hold the
     *            same array, because the indices differ.
     * @param toNumber
     *            whether a later step needs the result unboxed, which guards that it is a number
     * @param toValue
     *            whether a later step needs the result as a reference
     * @param field
     *            the read cache of a property or method name
     * @param intrinsic
     *            what a call without a function object runs, the function that an {@code EVALUATE} computes, or null
     * @param cost
     *            the most handler dispatches of an iteration up to this step
     * @param contract
     *            what the plan does for a call of a method
     */
    public record Step(int opcode, int left, int right, int second, int output, int callee, int arity, int site,
            boolean stable, boolean unboxed, boolean expected, boolean toNumber, boolean toValue, JSPropertyCache field,
            JSNativeCallback.Pure intrinsic, int cost, JSNativeCallback.Contract contract) {
        Step(int opcode, int left, int right, int second, int output, int callee, int arity, int site, boolean stable,
                boolean unboxed, boolean expected, boolean toNumber, boolean toValue, JSPropertyCache field,
                JSNativeCallback.Pure intrinsic, int cost) {
            this(opcode, left, right, second, output, callee, arity, site, stable, unboxed, expected, toNumber, toValue,
                    field, intrinsic, cost, JSNativeCallback.Contract.PURE);
        }

        /** Whether this is a call of something else than a method, such as a concatenation. */
        boolean callsFunction() {
            return opcode == CALL && field == null;
        }

        /** Whether the step only needs to check that its receiver is an object. */
        public boolean checksObject() {
            return opcode == CALL && intrinsic == InlinedFunction.ValueCheck.OBJECT;
        }

        /** The result of an {@link #EVALUATE}. */
        double evaluate(double[] numbers) {
            return intrinsic.numberFunction().compute(numbers[left], numbers[right]);
        }

        /** Look the target up as the instruction would. The read cache knows data properties only. */
        JSNativeCallback.Pure resolve(JSContext context, JSValue receiver, JSValue[] values) {
            if (intrinsic != null) {
                return intrinsic;
            }
            JSValue target = callee < 0 ? field.get(context, receiver) : values[callee];
            if (!(target instanceof JSNativeFunction function)) {
                return null;
            }
            return function.getPureCallback(context, contract);
        }

        /** The same jump or branch with its target known. The loop steps past the position it finds here. */
        Step to(int target) {
            return new Step(opcode, left, right, second, target - 1, callee, arity, site, stable, unboxed, expected,
                    toNumber, toValue, field, intrinsic, cost, contract);
        }

        static Step jump(int opcode, int left, int right, boolean expected, int target, int cost) {
            return new Step(opcode, left, right, 0, target - 1, -1, 0, 0, false, false, expected, false, false, null,
                    null, cost);
        }

        static Step move(int opcode, int source, int target, int cost) {
            return new Step(opcode, source, source, 0, target, -1, 0, 0, false, false, false, false, false, null, null,
                    cost);
        }
    }

    /**
     * A variable from outside of the loop body. Its name means the same in the next plan of the loop.
     *
     * @param index
     *            the number of the local or the capture, or the atom of the global
     * @param owner
     *            null if the function with the loop has such a variable. Otherwise the name of a global, the
     *            {@link InlinedFunction.Key} of a function that the loop calls, or the {@link ObjectField.Name} of a
     *            property.
     */
    record Variable(Source source, int index, Object owner) {
        Variable(Source source, int index) {
            this(source, index, null);
        }
    }
}
