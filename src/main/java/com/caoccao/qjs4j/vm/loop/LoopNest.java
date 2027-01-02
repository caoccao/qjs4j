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

import com.caoccao.qjs4j.core.JSArray;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSIterator;
import com.caoccao.qjs4j.core.JSNativeCallback;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.iterator.CollectionIteration;
import com.caoccao.qjs4j.core.iterator.JSForInEnumerator;
import com.caoccao.qjs4j.core.value.JSCatchOffset;
import com.caoccao.qjs4j.core.value.JSInternalValue;
import com.caoccao.qjs4j.vm.Interpreter;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.codegen.CompiledLoop;

import java.lang.ref.WeakReference;
import java.util.Arrays;
import java.util.List;
import java.util.function.IntPredicate;
import java.util.function.Supplier;

/**
 * A register plan for a loop with other loops inside. Many loops that a script spends its time in are of this kind, or
 * call a function with a loop. The inner ones often end after a few iterations, so everything around a plan of their
 * own costs more than they do.
 * <p>
 * All loops of a nest run on the same registers. At the header of an inner one, the plan knows which of them hold the
 * variables, and the stores of the way there have taken place. So the interpreter can take over at each header when a
 * guard fails, and repeats nothing that anybody could see twice. It then finds what it has on its operand stack at that
 * point, such as the iterator of a {@code for...of} loop, which the plan itself does without. V8 leaves optimized code
 * in the same way.
 * <p>
 * Only generated code runs a nest. As long as there is none, the interpreter does. It also goes on from an inner
 * header, and the plan starts again with the next iteration of the outermost loop.
 */
public final class LoopNest extends GeneralValueLoop {
    /** Begin an iteration of an inner loop. */
    public static final int HEADER = 44;
    private static final int MAX_LONG_CALLS = 16;
    /** The most passes of a batch through the headers. The generated code relies on it like on {@link #MAX_BATCH}. */
    public static final int MAX_PASSES = 1 << 13;
    /** A batch has to have room for as many passes to tell if the plan is worth it. */
    private static final int MIN_PASSES = 1 << 8;
    /** The batch has ended at the start of an iteration of the outermost loop, and the next one can follow. */
    public static final int READY = 0;
    /**
     * The part of the passes that the outermost loop leaves over. It is the best place to end a batch, because the plan
     * can go on from there.
     */
    private static final int RESERVE = 8;
    /** The steps that a pass through a header stands for when a loop has to show that it is worth generated code. */
    static final int STEPS_PER_PASS = 16;

    /**
     * Whether the stores take place at once, by way of an {@link UndoLog}. A loop in a function that the plan contains
     * makes some of them, or a later step of the iteration has to find what they have changed.
     */
    public final boolean logs;
    /** How often a loop in a function that the plan contains has wasted a batch, less those that have done well. */
    private int longCalls;
    /** The loops inside, by the site of the step at their header. */
    public final Loop[] loops;
    /** A batch has to have room for as many passes to be worth its start. */
    private int minPasses = MIN_PASSES;
    /** The passes that the outermost loop leaves over in a batch of full length. */
    private int reserve = MAX_PASSES / RESERVE;
    /**
     * What the registers could hold when the plan was made, which tells the generated code what is worth trying. The
     * plan does not keep the objects of a script alive.
     */
    private List<Supplier<JSValue>> samples = List.of();
    /** Whether a batch has come far enough to be worth its start. */
    private boolean useful;

    LoopNest(int stackSpace, int handlerCost, int calls, double[] numbers, JSValue[] literals, Input[] inputs,
            Step[] invariants, Step[] steps, ValueLoop.Output[] outputs, boolean iterates, Creation[] creations,
            JSNativeCallback.Write[] writes, Loop[] loops, boolean logs) {
        super(null, stackSpace, handlerCost, calls, false, numbers, literals, inputs, invariants, steps, outputs,
                iterates, creations, writes);
        this.loops = loops;
        this.logs = logs;
    }

    /** The passes of the longest batch that ends before the host is due for a look at the script. */
    private int countPasses(int jumps) {
        return Math.min(MAX_PASSES, (jumps - 1) / (handlerCost + 1));
    }

    @Override
    void finish(StackFrame frame, Batch batch) {
        if (batch.iterator != null) {
            // An iteration that ends at an inner loop has taken its value.
            batch.iterator.skip(batch.count + (batch.place > 0 ? 1 : 0));
        }
    }

    /** Generate the code. What is only known inside the loops has the values from when the plan was made. */
    private CompiledLoop generate(Batch batch, boolean integers) {
        JSValue[] values = batch.values.clone();
        for (int i = 0; i < samples.size(); i++) {
            JSValue sample = samples.get(i).get();
            values[i] = sample != null ? sample : values[i];
        }
        return CompiledLoop.of(this, batch, values, integers);
    }

    boolean isUseful() {
        return useful;
    }

    /** Note what the registers can hold in an iteration, as far as it is known. */
    void keepSamples(JSValue[] values) {
        samples = Arrays.stream(values).limit(numbers.length).map(LoopNest::keepSample).toList();
    }

    /** Let the interpreter go on at the header of the outermost loop. */
    private int leave(StackFrame frame, int base, int header, int jumps) {
        frame.pc = header;
        frame.virtualMachine.valueStack.stackTop = frame.sp = base;
        if (jumps < Interpreter.BACKWARD_JUMPS_PER_POLL) {
            frame.pollAfter(jumps, 0);
        }
        return jumps;
    }

    /** Write back the variables of which the frame can have other values, as of the last header. */
    private void publish(StackFrame frame, Batch batch) {
        if (batch.place > 0) {
            publish(frame, batch, loops[batch.place - 1].outputs);
        } else if (batch.count > 0) {
            publish(frame, batch, outputs);
        }
        finish(frame, batch);
    }

    private int run(StackFrame frame, int base, int header, boolean early) {
        VirtualMachine virtualMachine = frame.virtualMachine;
        int next = early ? 1 : Interpreter.BACKWARD_JUMPS_PER_POLL;
        finished = false;
        if (skip > 0) {
            skip--;
            return leave(frame, base, header, next);
        }
        frame.refundJumps();
        int cost = handlerCost + 1;
        if (countPasses(virtualMachine.interruptCounter) < minPasses) {
            virtualMachine.chargeExecutionInterrupt(virtualMachine.interruptCounter);
        }
        int limit = countPasses(virtualMachine.interruptCounter);
        Batch batch = new Batch(virtualMachine, numbers.clone(), literals.clone(), Integer.MAX_VALUE);
        if (frame.stack().length - base < stackSpace || !start(frame, base, batch)) {
            skip = RETRY_INTERVALS;
            return leave(frame, base, header, next);
        }
        if (compiled == null) {
            compiled = generate(batch, true);
            if (compiled == null) {
                skip = Integer.MAX_VALUE;
                return leave(frame, base, header, next);
            }
        }
        limit = compiled.sharePasses(limit);
        batch.passes = limit;
        batch.reserve = limit < MAX_PASSES ? limit / RESERVE : reserve;
        boolean started = false;
        if (logs) {
            batch.log = new UndoLog();
        }
        try {
            started = compiled.run(batch);
        } finally {
            if (logs) {
                batch.log.undo();
            }
            batch.dropMatches();
            publish(frame, batch);
            virtualMachine.interruptCounter -= (limit - batch.passes) * cost;
            frame.caches.observeLoop(limit - batch.passes, true);
        }
        if (compiled.isUnsuitable(started && !batch.inexact)) {
            compiled = generate(batch, false);
        }
        return settle(frame, base, header, batch, limit - batch.passes, early);
    }

    /**
     * Run iterations if the plan applies.
     *
     * @param base
     *            the depth of the operand stack at the header of the outermost loop
     * @param header
     *            this header
     * @param early
     *            whether the interpreter has polled early, because a loop inside has ended. It does so again if the
     *            plan does not run, for the sake of the plan that the loop inside has.
     * @return {@link #READY}, or the jumps after which the interpreter polls again. The frame has the position where it
     *         goes on.
     */
    public int run(StackFrame frame, int base, int header, Doubts doubts, boolean early) {
        boolean waits = skip > 0;
        int jumps = run(frame, base, header, early);
        doubts.observe(!waits && skip == 0);
        return jumps;
    }

    /** Decide how to go on after a batch, and tell the interpreter where. */
    private int settle(StackFrame frame, int base, int header, Batch batch, int completed, boolean early) {
        if (batch.place == 0) {
            frame.pc = header;
            frame.sp = base;
        } else {
            Loop loop = loops[batch.place - 1];
            frame.pc = loop.header;
            frame.sp = base;
            for (StackItem item : loop.stack) {
                item.push(frame, batch);
            }
        }
        frame.virtualMachine.valueStack.stackTop = frame.sp;
        Step last = batch.failed ? steps[batch.position] : null;
        boolean ready = !batch.failed;
        int progress = completed - batch.repeats;
        if (last != null && last.opcode() == HEADER) {
            // A loop in a function has not come to its end.
            if (completed < MIN_PASSES) {
                // That says nothing as long as the code has not run often enough for longer batches.
                ready = batch.count > 0;
                progress = completed;
            } else if (completed <= countPasses(VirtualMachine.INTERRUPT_CHECK_INTERVAL)) {
                // The host has been due for a look at the script.
                ready = true;
                minPasses = countPasses(VirtualMachine.INTERRUPT_CHECK_INTERVAL);
            } else if (progress < batch.repeats) {
                longCalls = Math.min(longCalls + 1, MAX_LONG_CALLS);
                skip = RETRY_INTERVALS << longCalls;
                useful = false;
                return Interpreter.BACKWARD_JUMPS_PER_POLL;
            } else {
                // The next batch ends before a call that it has no room for.
                ready = true;
                reserve = Math.max(reserve, Math.min(2 * batch.repeats, MAX_PASSES / 2));
            }
        }
        // Fewer values than the plan has asked for mean that no other one follows.
        boolean ended = iterates && batch.count == batch.limit && batch.limit < window;
        if (iterates) {
            window = Math.min(2 * batch.count + 1, Interpreter.BACKWARD_JUMPS_PER_POLL);
        }
        if (progress >= MIN_PROGRESS) {
            useful = true;
            frame.caches.keepClimbing();
        }
        if (ready && batch.place == 0 && !ended) {
            if (!batch.failed) {
                longCalls = Math.max(longCalls - 1, 0);
            }
            return READY;
        }
        finished = last != null && last.opcode() == BranchingValueLoop.EXIT && last.expected() || ended;
        if (finished) {
            return Interpreter.BACKWARD_JUMPS_PER_POLL - frame.pollAfterLoop(0);
        }
        if (progress < MIN_PROGRESS) {
            skip = RETRY_INTERVALS;
            if (!early) {
                return Interpreter.BACKWARD_JUMPS_PER_POLL;
            }
        }
        return Interpreter.BACKWARD_JUMPS_PER_POLL - frame.pollAfter(1, 0);
    }

    /**
     * Decode a loop. If it has others inside, or calls functions with loops, the plan is one for all of them.
     *
     * @param header
     *            where an iteration begins
     * @param end
     *            the last jump back to the header
     * @param pairs
     *            whether the iterator of a {@code for...of} loop gives entries
     * @param next
     *            the next value of the iterator, if there is one, or null for another loop
     * @param single
     *            decodes the loop without the ones inside, which can leave iterations to the interpreter
     */
    public static ValueLoop decode(StackFrame frame, int header, int end, Doubts doubts, boolean pairs,
            JSIterator.Ahead next, Supplier<ValueLoop> single) {
        if (!doubts.isNestDue() && !doubts.isNested()) {
            return single.get();
        }
        doubts.noteNest();
        LoopNest nest = ValueLoopDecoder.decodeNest(frame, header, end, doubts, pairs, next);
        return nest != null ? nest : single.get();
    }

    /** One string does as well as another, and an object can be gone when the plan needs other code. */
    private static Supplier<JSValue> keepSample(JSValue value) {
        if (value instanceof JSObject) {
            return new WeakReference<>(value)::get;
        }
        JSValue sample = value instanceof JSString ? JSString.EMPTY : value;
        return () -> sample;
    }

    private static void publish(StackFrame frame, Batch batch, ValueLoop.Output[] outputs) {
        for (ValueLoop.Output output : outputs) {
            output.publish(frame, batch.numbers, batch.values);
        }
    }

    /**
     * Whether a loop with others inside has not run long enough yet for a plan. If it calls functions with loops, only
     * the first plan finds out.
     */
    public static boolean waits(StackFrame frame, int header, int end, Doubts doubts, boolean early) {
        if (!doubts.hasInnerLoop() && !LoopCode.findLoops(frame.bytecode, header, end, header).isEmpty()) {
            doubts.noteInnerLoop();
        }
        return doubts.waitsForNest(frame, early);
    }

    /**
     * The iterator of an array, the method that steps it and the marker that has it closed.
     *
     * @param array
     *            the register with the array
     * @param index
     *            the register with the index of the element that the next step reads
     */
    record ArrayPosition(int array, int index) implements StackItem {
        @Override
        public void push(StackFrame frame, Batch batch) {
            JSContext context = frame.virtualMachine.context;
            frame.push(JSIterator.arrayIterator(context, (JSArray) batch.values[array], (int) batch.numbers[index]));
            frame.push(context.getArrayIterationGuard().getNext());
            frame.pushStackValue(JSCatchOffset.ITERATOR_CLOSE_MARKER);
        }

        @Override
        public int[] registers() {
            return new int[]{array, index};
        }

        @Override
        public StackItem replace(int from, int to) {
            return new ArrayPosition(array == from ? to : array, index == from ? to : index);
        }
    }

    /**
     * The iterator of any built-in collection, the method that steps it and the marker that has it closed.
     *
     * @param source
     *            the register with the collection, or with the cursor of one with keys
     * @param index
     *            the register with the number of values that the loop has had, or with the position in a string
     */
    record CollectionPosition(CollectionIteration iteration, int source, int index) implements StackItem {
        @Override
        public void push(StackFrame frame, Batch batch) {
            JSContext context = frame.virtualMachine.context;
            frame.push(iteration.createIterator(context, batch.values[source], (int) batch.numbers[index]));
            frame.push(context.getIterationGuard(iteration.type()).getNext());
            frame.pushStackValue(JSCatchOffset.ITERATOR_CLOSE_MARKER);
        }

        @Override
        public int[] registers() {
            return new int[]{source, index};
        }

        @Override
        public StackItem replace(int from, int to) {
            return new CollectionPosition(iteration, source == from ? to : source, index == from ? to : index);
        }
    }

    /**
     * What a {@code try} block has on the stack.
     *
     * @param position
     *            the instruction that has pushed it
     */
    record Handler(int position) implements StackItem {
        @Override
        public void push(StackFrame frame, Batch batch) {
            frame.pushStackValue(frame.caches.getCatchOffsetMarker(position));
        }
    }

    /** An inner loop, as the interpreter knows it. */
    public static final class Loop {
        /** Whether the interpreter can take over at the header. */
        public final boolean commits;
        private final int header;
        /** What the variables hold at the header, or nothing if the interpreter cannot take over there. */
        public final ValueLoop.Output[] outputs;
        /** The registers that change from one iteration to the next. */
        public final int[] parameters;
        final StackItem[] stack;

        Loop(int header, boolean commits, int[] parameters, ValueLoop.Output[] outputs, StackItem[] stack) {
            this.header = header;
            this.commits = commits;
            this.parameters = parameters;
            this.outputs = outputs;
            this.stack = stack;
        }

        /** The registers that the interpreter needs for its operand stack. */
        public int[] getStackRegisters() {
            int count = 0;
            for (StackItem item : stack) {
                count += item.registers().length;
            }
            int[] registers = new int[count];
            for (StackItem item : stack) {
                for (int register : item.registers()) {
                    registers[--count] = register;
                }
            }
            return registers;
        }
    }

    /**
     * The enumerator of a {@code for...in} loop.
     *
     * @param object
     *            the register with the object
     * @param names
     *            the register with the array of the names that the loop goes through. The object can have got more
     *            elements since then.
     * @param index
     *            the register with the number of the names that the loop has had
     */
    record NamePosition(int object, int names, int index) implements StackItem {
        @Override
        public void push(StackFrame frame, Batch batch) {
            JSForInEnumerator enumerator = JSForInEnumerator.at(frame.virtualMachine.context,
                    (JSObject) batch.values[object], (JSArray) batch.values[names], (int) batch.numbers[index]);
            frame.pushStackValue(new JSInternalValue(enumerator));
        }

        @Override
        public int[] registers() {
            return new int[]{object, names, index};
        }

        @Override
        public StackItem replace(int from, int to) {
            return new NamePosition(object == from ? to : object, names == from ? to : names,
                    index == from ? to : index);
        }
    }

    /** A variable that has its own way to the frame, because only functions that the plan contains assign it. */
    static final class OuterOutput extends ValueLoop.Output {
        private final int home;
        private final ValueLoop.Origin origin;

        /**
         * @param home
         *            the register of the variable, which has a reference if the plan could load it
         */
        OuterOutput(ValueLoop.Variable variable, int register, boolean number, int home, ValueLoop.Origin origin) {
            super(variable, register, number);
            this.home = home;
            this.origin = origin;
        }

        @Override
        void publish(StackFrame frame, double[] numbers, JSValue[] values) {
            if (values[home] != null) {
                origin.store(frame, values, number ? JSNumber.of(numbers[register]) : values[register]);
            }
        }
    }

    /** A local whose value is in another register than the one that belongs to it. */
    static final class Output extends ValueLoop.Output {
        /** Whether the iteration has declared the local, which is another variable than before then. */
        private final boolean declared;

        Output(ValueLoop.Variable variable, int register, boolean number, boolean declared) {
            super(variable, register, number);
            this.declared = declared;
        }

        @Override
        void publish(StackFrame frame, double[] numbers, JSValue[] values) {
            if (declared) {
                // A closure can still have the variable of an earlier iteration.
                frame.detachLocalVarRef(variable.index());
            }
            frame.locals[variable.index()] = number ? JSNumber.of(numbers[register]) : values[register];
        }
    }

    /** Something that the operand stack has at the header of an inner loop. */
    interface StackItem {
        /** Give the interpreter what the plan does without. */
        void push(StackFrame frame, Batch batch);

        /** The registers that this depends on. */
        default int[] registers() {
            return new int[0];
        }

        /** The same with another register in place of one. */
        default StackItem replace(int from, int to) {
            return this;
        }

        /** The same with the form that a register has, now that this is known. */
        default StackItem settle(IntPredicate isNumber) {
            return this;
        }
    }

    record StackValue(int register, boolean number) implements StackItem {
        @Override
        public void push(StackFrame frame, Batch batch) {
            frame.push(number ? JSNumber.of(batch.numbers[register]) : batch.values[register]);
        }

        @Override
        public int[] registers() {
            return new int[]{register};
        }

        @Override
        public StackItem replace(int from, int to) {
            return register == from ? new StackValue(to, number) : this;
        }

        @Override
        public StackItem settle(IntPredicate isNumber) {
            return new StackValue(register, isNumber.test(register));
        }
    }

    /** A variable without a value, which has been declared but not initialized at the header. */
    static final class Unassigned extends ValueLoop.Output {
        Unassigned(ValueLoop.Variable variable, int register) {
            super(variable, register, false);
        }

        @Override
        void publish(StackFrame frame, double[] numbers, JSValue[] values) {
            frame.detachLocalVarRef(register);
            frame.locals[register] = VirtualMachine.UNINITIALIZED_MARKER;
        }
    }
}
