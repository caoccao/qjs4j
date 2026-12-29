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

package com.caoccao.qjs4j.vm.numeric;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.property.InstanceOfCache;
import com.caoccao.qjs4j.core.property.JSPropertyCache;
import com.caoccao.qjs4j.core.value.JSCatchOffset;
import com.caoccao.qjs4j.core.value.JSStackValue;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import com.caoccao.qjs4j.vm.Interpreter;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VarRef;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.function.FunctionCaches;
import com.caoccao.qjs4j.vm.function.FunctionTemplate;
import com.caoccao.qjs4j.vm.loop.GeneralValueLoop;
import com.caoccao.qjs4j.vm.loop.ValueLoop;
import com.caoccao.qjs4j.vm.loop.ValueLoopDecoder;
import com.caoccao.qjs4j.vm.opcode.IteratorOpcodes;
import com.caoccao.qjs4j.vm.opcode.NumericOpcodes;
import com.caoccao.qjs4j.vm.opcode.Opcode;
import com.caoccao.qjs4j.vm.opcode.OpcodeCodes;

import java.util.Arrays;
import java.util.function.DoubleUnaryOperator;

/**
 * A decoded numeric loop. Each plan checks its guards before committing an iteration's visible writes. The first
 * registers are locals. Constants and intermediate results have their own registers, so a load is just an operand
 * index. Decoded operations are immutable. Working registers belong to the current invocation.
 */
public abstract sealed class NumericLoop {
    public final NumericLoop alternate;
    final int destination;
    final Binary finalOperation;
    final int handlerCost;
    final double[] initial;
    final int[] inputs;
    final Binary[] operations;
    private final int prefixLength;
    /** What takes the loop to generated code, or null. */
    LoopPromotion promotion;
    final Result result;
    final int stackSpace;

    private NumericLoop(int destination, Result result, int stackSpace, int handlerCost, int[] inputs, double[] initial,
            Binary[] operations) {
        this(destination, result, stackSpace, handlerCost, inputs, initial, operations, null);
    }

    private NumericLoop(int destination, Result result, int stackSpace, int handlerCost, int[] inputs, double[] initial,
            Binary[] operations, NumericLoop alternate) {
        this.alternate = alternate;
        this.destination = destination;
        this.result = result;
        this.stackSpace = stackSpace;
        this.handlerCost = handlerCost;
        this.inputs = inputs;
        this.initial = initial;
        this.operations = operations;
        // An identity function can return an earlier argument even when a later argument did arithmetic.
        int last = operations.length - 1;
        finalOperation = last >= 0 && operations[last].output == result.register ? operations[last] : null;
        prefixLength = finalOperation == null ? operations.length : last;
    }

    final void evaluate(double[] registers, int start, int end) {
        for (int i = start; i < end; i++) {
            Binary operation = operations[i];
            registers[operation.output] = operation.apply(registers[operation.left], registers[operation.right]);
        }
    }

    final JSValue evaluateElement(double[] registers, IndexedRead read, JSArray array) {
        int index = evaluateIndex(registers, 0, read.position, read.index);
        return index >= 0 ? array.getDenseElement(index) : null;
    }

    /**
     * Forward an integer index directly to an element access. Only the producer of this index can skip its register
     * write. Earlier arithmetic may belong to another operand on the stack.
     */
    final int evaluateIndex(double[] registers, int start, int end, int index) {
        if (start < end) {
            Binary last = operations[end - 1];
            if (last.output == index && last.opcode == OpcodeCodes.AND) {
                if (start < end - 1) {
                    evaluate(registers, start, end - 1);
                }
                return Interpreter.int32(registers[last.left]) & Interpreter.int32(registers[last.right]);
            }
            evaluate(registers, start, end);
        }
        double key = registers[index];
        int slot = (int) key;
        return slot == key ? slot : -1;
    }

    /** Forward the last arithmetic result to the local store without writing and reloading a temporary. */
    final double evaluateResult(double[] registers, int start) {
        if (start < prefixLength) {
            evaluate(registers, start, prefixLength);
        }
        Binary operation = finalOperation;
        if (operation == null) {
            return result.value(registers);
        }
        double value = operation.apply(registers[operation.left], registers[operation.right]);
        return result.truncate ? Interpreter.int32(value) : value;
    }

    /**
     * Execute at most one poll interval. Return the number of back edges to charge, or -1 on a failed guard before any
     * visible change. A plan can count extra jumps to schedule an early poll (see {@link StackFrame#pollAfter}). The
     * interpreter resumes at the loop header with the published locals.
     */
    public final int execute(StackFrame frame, int sp) {
        LoopPromotion promotion = this.promotion;
        return promotion == null ? executeNumbers(frame, sp) : promotion.execute(this, frame, sp);
    }

    abstract int executeBatch(StackFrame frame, int sp);

    /** Execute a batch with this plan, or with the alternate one. */
    final int executeNumbers(StackFrame frame, int sp) {
        if (frame.stack().length - sp < stackSpace
                || frame.virtualMachine.interruptCounter <= handlerCost * Interpreter.BACKWARD_JUMPS_PER_POLL) {
            return 0;
        }
        // The same bytecode can call different functions across activations. Try another implementation only
        // before any visible effect, with its own stack and interrupt guards.
        int count = executeBatch(frame, sp);
        return count < 0 && alternate != null ? alternate.execute(frame, sp) : count;
    }

    /** The register plan that has taken over the loop, or null as long as this plan runs all of it. */
    public final ValueLoop getPromoted() {
        return promotion == null ? null : promotion.values;
    }

    /** Whether generated code has completed iterations of the last batch. */
    public boolean hasGeneratedCode() {
        return promotion != null && promotion.hasRun();
    }

    /** A negative operand names a capture. Resolve it in this closure, never in the shared template. */
    public static JSValue receiver(StackFrame frame, int source) {
        if (source >= 0) {
            return frame.locals[source];
        }
        int capture = ~source;
        if (frame.hasDynamicVarBindings() || capture >= frame.varRefs.length || frame.varRefs[capture] == null) {
            return null;
        }
        return frame.varRefs[capture].get();
    }

    record Binary(int opcode, int left, int right, int output) {
        static void execute(Binary[] operations, double[] registers) {
            for (Binary operation : operations) {
                registers[operation.output] = operation.apply(registers[operation.left], registers[operation.right]);
            }
        }

        /** A binary update can take its accumulator and next input directly from JVM locals. */
        static Binary reduction(Binary[] operations, Result result, int accumulator, int input) {
            if (operations.length != 1) {
                return null;
            }
            Binary operation = operations[0];
            return operation.output == result.register && operation.left == accumulator && operation.right == input
                    ? operation
                    : null;
        }

        double apply(double x, double y) {
            return switch (opcode) {
                case OpcodeCodes.ADD -> x + y;
                case OpcodeCodes.SUB -> x - y;
                case OpcodeCodes.MUL -> x * y;
                case OpcodeCodes.AND -> Interpreter.int32(x) & Interpreter.int32(y);
                case OpcodeCodes.OR -> Interpreter.int32(x) | Interpreter.int32(y);
                case OpcodeCodes.XOR -> Interpreter.int32(x) ^ Interpreter.int32(y);
                case OpcodeCodes.SHL -> Interpreter.int32(x) << Interpreter.int32(y);
                case OpcodeCodes.SAR -> Interpreter.int32(x) >> Interpreter.int32(y);
                default -> throw new AssertionError(opcode);
            };
        }

        double evaluate(double[] registers) {
            return apply(registers[left], registers[right]);
        }
    }

    /** Target and numeric operands of a direct or forwarded call. A negative second operand denotes one argument. */
    record Call(int position, int base, int source, int atom, int first, int second, int output) {
    }

    /**
     * A pure expression can publish its captured result once per poll. Keep these closure and numeric profiles
     * independent of Counted, which also executes inlined calls and has no captured destination.
     */
    static final class Captured extends NumericLoop {
        // Profile ordinary capture reads and writes before batching removes them from the interpreter.
        private static final int PROFILE_SAMPLES = 512;
        private final int capture;
        private final NumericLoopDecoder.Header loop;
        private int profileSamples;

        Captured(NumericLoopDecoder.Header loop, int capture, int destination, Result result, int stackSpace,
                int handlerCost, int[] inputs, double[] initial, Binary[] operations) {
            super(destination, result, stackSpace, handlerCost, inputs, initial, operations);
            this.loop = loop;
            this.capture = capture;
        }

        @Override
        int executeBatch(StackFrame frame, int sp) {
            if (profileSamples < PROFILE_SAMPLES) {
                profileSamples++;
                return 0;
            }
            // The template is shared across closures. Resolve this invocation's cell anew after each poll.
            if (frame.hasDynamicVarBindings() || capture >= frame.varRefs.length) {
                return -1;
            }
            VarRef cell = frame.varRefs[capture];
            if (cell == null || !(cell.get() instanceof JSNumber current)) {
                return -1;
            }
            double[] registers = initial.clone();
            for (int input : inputs) {
                if (!(frame.locals[input] instanceof JSNumber number)) {
                    return -1;
                }
                registers[input] = number.value();
            }
            registers[destination] = current.value();
            double index = registers[loop.counter()];
            double bound = registers[loop.limit()];
            int count = 0;
            while (count < Interpreter.BACKWARD_JUMPS_PER_POLL
                    && Interpreter.compare(loop.comparison(), index, bound)) {
                registers[loop.counter()] = index;
                registers[destination] = evaluateResult(registers, 0);
                index += loop.increment();
                count++;
            }
            if (count != 0) {
                cell.set(JSNumber.of(registers[destination]));
                frame.locals[loop.counter()] = JSNumber.of(index);
                frame.virtualMachine.interruptCounter -= count * handlerCost;
            }
            return count;
        }
    }

    /**
     * The same register program as a Number loop, with signed 32-bit BigInt operands and exact widened results. Keep
     * the counter and limit as Numbers. Only the local store observes the result of an expression, so a failed
     * operation can leave the entire iteration (including promotion or an exception) to ordinary dispatch.
     */
    static final class CompactBigInt extends NumericLoop {
        private final NumericLoopDecoder.Header loop;

        CompactBigInt(NumericLoopDecoder.Header loop, int destination, Result result, int stackSpace, int handlerCost,
                int[] inputs, double[] initial, Binary[] operations) {
            super(destination, result, stackSpace, handlerCost, inputs, initial, operations);
            this.loop = loop;
        }

        private boolean evaluate(int[] registers) {
            for (Binary operation : operations) {
                long value = NumericOpcodes.compactBigInt(operation.opcode, registers[operation.left],
                        registers[operation.right]);
                if (value != (int) value) {
                    return false;
                }
                registers[operation.output] = (int) value;
            }
            return true;
        }

        @Override
        int executeBatch(StackFrame frame, int sp) {
            if (!(frame.locals[loop.counter()] instanceof JSNumber counter)
                    || !(frame.locals[loop.limit()] instanceof JSNumber limit)) {
                return -1;
            }
            int[] registers = new int[initial.length];
            for (int i = frame.bytecode.getLocalCount(); i < initial.length; i++) {
                registers[i] = (int) initial[i];
            }
            for (int input : inputs) {
                if (input == loop.counter() || input == loop.limit()) {
                    continue;
                }
                if (!(frame.locals[input] instanceof JSBigInt number)) {
                    return -1;
                }
                long value = number.int32ValueOr(Long.MIN_VALUE);
                if (value != (int) value) {
                    return -1;
                }
                registers[input] = (int) value;
            }
            double index = counter.value();
            double bound = limit.value();
            int count = 0;
            while (count < Interpreter.BACKWARD_JUMPS_PER_POLL
                    && Interpreter.compare(loop.comparison(), index, bound)) {
                if (!evaluate(registers)) {
                    if (count == 0) {
                        return -1;
                    }
                    break;
                }
                registers[destination] = registers[result.register];
                index += loop.increment();
                count++;
            }
            if (count != 0) {
                frame.locals[destination] = new JSBigInt(registers[destination]);
                frame.locals[loop.counter()] = JSNumber.of(index);
                frame.virtualMachine.interruptCounter -= count * handlerCost;
            }
            return count;
        }
    }

    /**
     * A predicate on a dense element controls a numeric local assignment. Bind the invariant operand once per batch.
     * Only side-effect-free tests can run here, so a failed guard can discard the private registers.
     */
    static final class ComparisonStore extends NumericLoop {
        // Let C2 profile ordinary dispatch before removing the indexed read and predicate from the interpreter.
        private static final int PROFILE_SAMPLES = 512;
        private final JSBoolean expected;
        private final NumericLoopDecoder.Header loop;
        private final IndexedPredicate predicate;
        private int profileSamples;
        private final IndexedRead read;

        ComparisonStore(NumericLoopDecoder.Header loop, int destination, Result result, int stackSpace, int handlerCost,
                int[] inputs, double[] initial, Binary[] operations, IndexedRead read, IndexedPredicate predicate,
                boolean whenTrue) {
            super(destination, result, stackSpace, handlerCost, inputs, initial, operations);
            this.loop = loop;
            this.read = read;
            this.predicate = predicate;
            this.expected = JSBoolean.valueOf(whenTrue);
        }

        @Override
        int executeBatch(StackFrame frame, int sp) {
            if (profileSamples < PROFILE_SAMPLES) {
                profileSamples++;
                return 0;
            }
            JSArray array = read.array(frame);
            IndexedPredicate.Test test = predicate.bind(frame);
            if (array == null || test == null) {
                return -1;
            }
            double[] registers = initial.clone();
            for (int input : inputs) {
                if (!(frame.locals[input] instanceof JSNumber number)) {
                    return -1;
                }
                registers[input] = number.value();
            }
            int comparison = loop.comparison();
            int counter = loop.counter();
            int increment = loop.increment();
            double limit = registers[loop.limit()];
            int count = 0;
            try {
                while (count < Interpreter.BACKWARD_JUMPS_PER_POLL
                        && Interpreter.compare(comparison, registers[counter], limit)) {
                    JSValue element = evaluateElement(registers, read, array);
                    JSBoolean matched = element == null ? null : test.matches(element);
                    if (matched == null) {
                        return -1;
                    }
                    if (matched == expected) {
                        registers[destination] = evaluateResult(registers, read.position);
                    }
                    registers[counter] += increment;
                    count++;
                }
            } catch (JSTerminationException e) {
                // All charged handlers precede the conditional store. Publish only completed iterations.
                publish(frame, registers, count);
                frame.virtualMachine.interruptCounter -= handlerCost;
                throw e;
            }
            publish(frame, registers, count);
            return count;
        }

        private void publish(StackFrame frame, double[] registers, int count) {
            if (count != 0) {
                frame.locals[destination] = JSNumber.of(registers[destination]);
                frame.locals[loop.counter()] = JSNumber.of(registers[loop.counter()]);
                frame.virtualMachine.interruptCounter -= count * handlerCost;
            }
        }
    }

    /**
     * An indexed key controls a numeric local assignment. Dense reads, string or symbol keys and an ordinary chain
     * cannot call script, so a failed guard can leave the entire batch to the interpreter.
     */
    static final class ConditionalStore extends NumericLoop {
        // Let C2 profile ordinary dispatch before removing the indexed read and IN from the interpreter.
        // Keep property lookup in its own loop. Sharing a predicate call site with comparisons makes it
        // megamorphic and prevents C2 from inlining the lookup on mixed workloads.
        private static final int PROFILE_SAMPLES = 512;
        private final int comparison;
        private final int counter;
        private final int increment;
        private final int limit;
        private final Membership membership;
        private int profileSamples;
        private final IndexedRead read;

        ConditionalStore(int counter, int limit, int comparison, int increment, int destination, Result result,
                int stackSpace, int handlerCost, int[] inputs, double[] initial, Binary[] operations, IndexedRead read,
                Membership membership) {
            super(destination, result, stackSpace, handlerCost, inputs, initial, operations);
            this.counter = counter;
            this.limit = limit;
            this.comparison = comparison;
            this.increment = increment;
            this.read = read;
            this.membership = membership;
        }

        @Override
        int executeBatch(StackFrame frame, int sp) {
            if (profileSamples < PROFILE_SAMPLES) {
                profileSamples++;
                return 0;
            }
            JSArray keys = read.array(frame);
            JSObject object = membership.target(frame);
            if (keys == null || object == null) {
                return -1;
            }
            double[] registers = initial.clone();
            for (int input : inputs) {
                if (!(frame.locals[input] instanceof JSNumber number)) {
                    return -1;
                }
                registers[input] = number.value();
            }
            VirtualMachine virtualMachine = frame.virtualMachine;
            double bound = registers[limit];
            int count = 0;
            while (count < Interpreter.BACKWARD_JUMPS_PER_POLL
                    && Interpreter.compare(comparison, registers[counter], bound)) {
                JSValue key = evaluateElement(registers, read, keys);
                if (!(key instanceof JSString || key instanceof JSSymbol)) {
                    return -1;
                }
                if (object.hasComputedProperty(virtualMachine.context, key) == membership.present) {
                    registers[destination] = evaluateResult(registers, read.position);
                }
                registers[counter] += increment;
                count++;
            }
            if (count != 0) {
                frame.locals[destination] = JSNumber.of(registers[destination]);
                frame.locals[counter] = JSNumber.of(registers[counter]);
                virtualMachine.interruptCounter -= count * handlerCost;
            }
            return count;
        }

    }

    /** A miss on a speculative indexed read discards the private registers for the entire batch. */
    static final class Counted extends NumericLoop {
        private final int comparison;
        private final int counter;
        private final int increment;
        private final boolean independentOperands;
        private final int limit;
        private final IndexedRead read;
        private final boolean reduction;

        Counted(int counter, int limit, int comparison, int increment, int destination, Result result, int stackSpace,
                int handlerCost, int[] inputs, double[] initial, Binary[] operations, IndexedRead read,
                NumericLoop alternate) {
            super(destination, result, stackSpace, handlerCost, inputs, initial, operations, alternate);
            this.counter = counter;
            this.limit = limit;
            this.comparison = comparison;
            this.increment = increment;
            this.read = read;
            // The decoder gives each intermediate result a fresh register. If the two last producers
            // feed the final operation independently, neither temporary needs to reach the register file.
            int last = operations.length - 1;
            independentOperands = read == null && last >= 2 && finalOperation != null
                    && operations[last - 2].output == finalOperation.left
                    && operations[last - 1].output == finalOperation.right
                    && operations[last - 1].left != finalOperation.left
                    && operations[last - 1].right != finalOperation.left;
            reduction = read == null && Binary.reduction(operations, result, destination, counter) != null;
        }

        /** Evaluate the two operands in source order without reassociating floating-point operations. */
        private int combine(double[] registers) {
            int prefix = operations.length - 3;
            Binary left = operations[prefix];
            Binary right = operations[prefix + 1];
            double bound = registers[limit];
            int count = 0;
            while (count < Interpreter.BACKWARD_JUMPS_PER_POLL
                    && Interpreter.compare(comparison, registers[counter], bound)) {
                if (prefix != 0) {
                    evaluate(registers, 0, prefix);
                }
                double value = finalOperation.apply(left.evaluate(registers), right.evaluate(registers));
                registers[destination] = result.truncate ? Interpreter.int32(value) : value;
                registers[counter] += increment;
                count++;
            }
            return count;
        }

        @Override
        int executeBatch(StackFrame frame, int sp) {
            JSArray array = read == null ? null : read.array(frame);
            if (read != null && array == null) {
                return -1;
            }
            double[] registers = initial.clone();
            for (int input : inputs) {
                if (!(frame.locals[input] instanceof JSNumber number)) {
                    return -1;
                }
                registers[input] = number.value();
            }
            // The template may have been decoded before any object reached the property caches. Link them at
            // execution time so that a later activation can specialize after a primitive or an empty array.
            JSPropertyCache field = null;
            JSPropertyCache.Bindings bindings = null;
            if (read != null && read.atom >= 0) {
                field = frame.caches.findFieldReadCache(read.atom);
                if (field == null) {
                    return -1;
                }
            }
            if (read != null && read.bindingPc >= 0) {
                bindings = frame.caches.findObjectBindings(read.bindingPc);
                if (bindings == null) {
                    return -1;
                }
            }
            JSValue[] values = bindings == null ? null : new JSValue[frame.locals.length];
            int count;
            if (reduction) {
                count = reduce(registers);
            } else if (independentOperands) {
                count = combine(registers);
            } else {
                count = 0;
                while (count < Interpreter.BACKWARD_JUMPS_PER_POLL
                        && Interpreter.compare(comparison, registers[counter], registers[limit])) {
                    int start = 0;
                    if (read != null) {
                        JSValue value = evaluateElement(registers, read, array);
                        if (!read.load(frame.virtualMachine.context, value, registers, field, bindings, values)) {
                            return -1;
                        }
                        start = read.position;
                    }
                    registers[destination] = evaluateResult(registers, start);
                    registers[counter] += increment;
                    count++;
                }
            }
            if (count != 0) {
                if (bindings != null) {
                    for (int local : read.targets) {
                        frame.detachLocalVarRef(local);
                        frame.locals[local] = values[local];
                    }
                }
                frame.locals[destination] = JSNumber.of(registers[destination]);
                frame.locals[counter] = JSNumber.of(registers[counter]);
                frame.virtualMachine.interruptCounter -= count * handlerCost;
            }
            return count;
        }

        /** Keep both loop-carried values in JVM locals for a reduction over the counter. */
        private int reduce(double[] registers) {
            double index = registers[counter];
            double bound = registers[limit];
            double value = registers[destination];
            int count = 0;
            while (count < Interpreter.BACKWARD_JUMPS_PER_POLL && Interpreter.compare(comparison, index, bound)) {
                value = finalOperation.apply(value, index);
                if (result.truncate) {
                    value = Interpreter.int32(value);
                }
                index += increment;
                count++;
            }
            registers[destination] = value;
            registers[counter] = index;
            return count;
        }
    }

    /**
     * Resolve the live callee on every batch. Between polls the caller and callee only compute numbers, so neither can
     * rebind the function or observe intermediate call frames. Leave a due interrupt to the exact call site.
     */
    public static sealed class DirectCall extends NumericLoop {
        final Call call;
        private final int comparison;
        private final int counter;
        private final int increment;
        private final int limit;
        private Link link;

        DirectCall(int counter, int limit, int comparison, int increment, int destination, Result result,
                int stackSpace, int handlerCost, int[] inputs, double[] initial, Binary[] operations, Call call,
                NumericLoop alternate) {
            super(destination, result, stackSpace, handlerCost, inputs, initial, operations, alternate);
            this.counter = counter;
            this.limit = limit;
            this.comparison = comparison;
            this.increment = increment;
            this.call = call;
        }

        @Override
        int executeBatch(StackFrame frame, int sp) {
            VirtualMachine virtualMachine = frame.virtualMachine;
            JSValue target = receiver(frame, call.source);
            JSValue thisArg = JSUndefined.INSTANCE;
            if (call.atom >= 0) {
                JSPropertyCache field = frame.caches.findFieldReadCache(call.atom);
                if (field == null || !(target instanceof JSObject)) {
                    return -1;
                }
                thisArg = target;
                target = field.get(virtualMachine.context, target);
            }
            if (!(target instanceof JSBytecodeFunction function)) {
                return -1;
            }
            Counted loop = link(frame, function);
            if (loop == null) {
                return -1;
            }
            int count = loop.execute(frame, sp);
            if (count > 0) {
                virtualMachine.lastConstructorThisArg = function.getCallReceiver(virtualMachine.context, thisArg);
            }
            return count;
        }

        /**
         * Inline the arithmetic when the target plan changes. Parameters name the caller's argument registers. The
         * remaining callee slots have a disjoint range, including the constants. No closure, frame or receiver is
         * retained by the cache.
         */
        private Counted inline(NumericCallback.Plan callee) {
            double[] constants = Arrays.copyOf(initial, initial.length + callee.initial().length);
            System.arraycopy(callee.initial(), 0, constants, initial.length, callee.initial().length);
            Binary[] body = new Binary[operations.length + callee.operations().length];
            System.arraycopy(operations, 0, body, 0, call.position);
            int next = call.position;
            for (Binary operation : callee.operations()) {
                body[next++] = new Binary(operation.opcode, slot(callee, operation.left), slot(callee, operation.right),
                        initial.length + operation.output);
            }
            // The result may be a parameter, even when the callee has no arithmetic of its own.
            int value = slot(callee, callee.output());
            for (int i = call.position; i < operations.length; i++) {
                Binary operation = operations[i];
                body[next++] = new Binary(operation.opcode, operation.left == call.output ? value : operation.left,
                        operation.right == call.output ? value : operation.right, operation.output);
            }
            Result output = result.register == call.output ? new Result(value, result.truncate) : result;
            // The callee reuses the call operands, leaving earlier caller temporaries below its stack base.
            int space = Math.max(stackSpace, call.base + callee.stackSpace());
            return new Counted(counter, limit, comparison, increment, destination, output, space,
                    handlerCost + callee.charge(), inputs, constants, body, null, null);
        }

        final Counted link(StackFrame frame, JSBytecodeFunction function) {
            VirtualMachine virtualMachine = frame.virtualMachine;
            // Avoid touching another realm's caches. canCall checks callability once we know the parameter count.
            JSContext home = function.getHomeContext();
            if (home != null && home != virtualMachine.context) {
                return null;
            }
            NumericCallback.Plan callee = function.getTemplate().caches.getNumericCallback();
            if (callee == null || callee.parameters() == 2 && call.second < 0
                    || !NumericCallback.canCall(virtualMachine.context, function, callee.parameters())
                    || frame.getFrameDepth() >= virtualMachine.context.getMaxCallDepth()
                    || virtualMachine.context.hasPendingException()) {
                return null;
            }
            Link current = link;
            if (current == null || current.callee != callee) {
                current = new Link(callee, inline(callee));
                link = current;
            }
            return current.loop;
        }

        private int slot(NumericCallback.Plan callee, int register) {
            if (register >= callee.parameters()) {
                return initial.length + register;
            }
            return register == 0 ? call.first : call.second;
        }

        private record Link(NumericCallback.Plan callee, Counted loop) {
        }
    }

    /** A method whose only effect is this.x = this.x op argument, optionally followed by ToInt32. */
    public record FieldReduction(int atom, Binary operation, boolean truncate, int charge) {
    }

    /**
     * A discarded call on a fixed receiver. Between interrupt polls only numeric arithmetic can observe the updated
     * field, so keep its value in a local until the batch commits. Resolve the method again even on a shape hit:
     * another closure or an interrupt handler can replace the function without changing the layout.
     */
    static final class FieldUpdate extends NumericLoop {
        // Let C2 profile ordinary calls and property stores before batching removes most of them.
        // Sample at existing back-edge polls so individual calls pay no profiling cost.
        private static final int PROFILE_SAMPLES = 512;
        private final int comparison;
        private final int increment;
        private final int limit;
        private final Method method;
        private int profileSamples;

        FieldUpdate(int counter, int limit, int comparison, int increment, int stackSpace, int[] inputs,
                double[] initial, Binary[] operations, Method method) {
            // Direct bytecode calls pay the callee's entry charge instead of a CALL_METHOD handler poll.
            super(counter, new Result(method.input, false), stackSpace, method.callCost - 1, inputs, initial,
                    operations);
            this.limit = limit;
            this.comparison = comparison;
            this.increment = increment;
            this.method = method;
        }

        @Override
        int executeBatch(StackFrame frame, int sp) {
            VirtualMachine virtualMachine = frame.virtualMachine;
            JSPropertyCache methods = frame.caches.findFieldReadCache(method.atom);
            if (methods == null || !(receiver(frame, method.source) instanceof JSObject object)
                    || object.getClass() != JSObject.class || virtualMachine.pendingException != null
                    || virtualMachine.context.hasPendingException()
                    || frame.getFrameDepth() >= virtualMachine.context.getMaxCallDepth()
                    || !(methods.get(virtualMachine.context, object) instanceof JSBytecodeFunction function)
                    || function.isArrow() || !NumericCallback.canCall(virtualMachine.context, function, 1)) {
                return -1;
            }
            FunctionCaches caches = function.getTemplate().caches;
            FieldReduction update = caches.getFieldReduction();
            if (update == null) {
                return -1;
            }
            if (profileSamples < PROFILE_SAMPLES) {
                profileSamples++;
                return 0;
            }
            int cost = handlerCost + update.charge;
            if (virtualMachine.interruptCounter <= cost * Interpreter.BACKWARD_JUMPS_PER_POLL) {
                return 0;
            }
            JSPropertyCache read = caches.findFieldReadCache(update.atom);
            JSPropertyCache write = caches.findFieldWriteCache(update.atom);
            if (read == null || write == null || !object.hasOwnProperty(caches.getPropertyKey(update.atom))
                    || !(read.get(virtualMachine.context, object) instanceof JSNumber current)) {
                return -1;
            }
            double[] registers = initial.clone();
            for (int input : inputs) {
                if (!(frame.locals[input] instanceof JSNumber number)) {
                    return -1;
                }
                registers[input] = number.value();
            }
            double value = current.value();
            int count = 0;
            while (count < Interpreter.BACKWARD_JUMPS_PER_POLL
                    && Interpreter.compare(comparison, registers[destination], registers[limit])) {
                // A plain argument is already in its register. Keep that case out of the C2 profile of
                // evaluateResult, where most other loops finish with a binary operation.
                if (method.position != 0) {
                    evaluate(registers, 0, method.position);
                }
                value = update.operation.apply(value, registers[method.input]);
                if (update.truncate) {
                    value = Interpreter.int32(value);
                }
                registers[destination] += increment;
                count++;
            }
            if (count != 0) {
                // A failed writable-slot guard must leave the entire batch for ordinary dispatch.
                if (!write.put(object, JSNumber.of(value))) {
                    return -1;
                }
                frame.locals[destination] = JSNumber.of(registers[destination]);
                virtualMachine.lastConstructorThisArg = object;
                virtualMachine.interruptCounter -= count * cost;
            }
            return count;
        }
    }

    /**
     * The record keeps the next method captured by GetIterator. Only intrinsic array and generator steps can supply
     * numbers directly. Once consumed, the decoded arithmetic cannot fail, so a later miss commits the completed prefix
     * and leaves the first unconsumed element for the handler.
     */
    public static final class ForOf extends NumericLoop {
        // Count initial polls only on the generator path. Batching too early leaves C2 with a poor profile for
        // ordinary next() calls. An array at the same for-of site can specialize immediately.
        private static final int GENERATOR_PROFILE_SAMPLES = 512;
        final int element;
        private int generatorProfileSamples;

        ForOf(int element, int destination, Result result, int stackSpace, int handlerCost, int[] inputs,
                double[] initial, Binary[] operations, NumericLoop alternate) {
            super(destination, result, stackSpace, handlerCost, inputs, initial, operations, alternate);
            this.element = element;
        }

        private int consumeGenerator(StackFrame frame, int sp, JSStackValue[] stack) {
            VirtualMachine virtualMachine = frame.virtualMachine;
            if (sp < frame.frameStackBase + 3 || stack[sp - 1] != JSCatchOffset.ITERATOR_CLOSE_MARKER
                    || !(stack[sp - 3] instanceof JSGenerator generator)
                    || generator.getContext() != virtualMachine.context || !(stack[sp - 2] instanceof JSValue next)
                    || !virtualMachine.context.isGeneratorNextIntrinsic(next) || virtualMachine.pendingException != null
                    || virtualMachine.context.hasPendingException()) {
                return -1;
            }
            YieldLoop loop = generator.prepareYieldLoop();
            if (loop == null) {
                return -1;
            }
            if (generatorProfileSamples < GENERATOR_PROFILE_SAMPLES) {
                generatorProfileSamples++;
                return 0;
            }
            return loop.consume(this, frame, sp);
        }

        @Override
        int executeBatch(StackFrame frame, int sp) {
            JSStackValue[] stack = frame.stack();
            // Keep the dense array path independent of generator guards and type profiles.
            if (sp < frame.frameStackBase + 3 || stack[sp - 1] != JSCatchOffset.ITERATOR_CLOSE_MARKER
                    || !(stack[sp - 3] instanceof JSIterator iterator) || !(stack[sp - 2] instanceof JSValue next)
                    || !frame.virtualMachine.context.isIteratorNextIntrinsicFor(next, iterator)) {
                return consumeGenerator(frame, sp, stack);
            }
            for (int input : inputs) {
                if (!(frame.locals[input] instanceof JSNumber)) {
                    return -1;
                }
            }
            JSStackValue first = iterator.tryStepDenseNumber();
            if (!(first instanceof JSNumber number)) {
                // Back off on a failed guard. Normal completion at a poll boundary keeps the plan warm.
                return first == IteratorOpcodes.ITERATOR_DONE ? 0 : -1;
            }
            double[] registers = initial.clone();
            for (int input : inputs) {
                registers[input] = ((JSNumber) frame.locals[input]).value();
            }
            int count = 0;
            while (true) {
                registers[element] = number.value();
                registers[destination] = evaluateResult(registers, 0);
                if (++count == Interpreter.BACKWARD_JUMPS_PER_POLL
                        || !(iterator.tryStepDenseNumber() instanceof JSNumber following)) {
                    break;
                }
                number = following;
            }
            frame.locals[element] = number;
            frame.locals[destination] = JSNumber.of(registers[destination]);
            frame.virtualMachine.interruptCounter -= count * handlerCost;
            return count;
        }
    }

    /** A forwarded receiver is either a literal or a global data read. Never retain the current global value. */
    record Forward(int atom, JSValue literal, int global, int callCost) {
        private JSValue resolveThis(StackFrame frame) {
            if (literal != null) {
                return literal;
            }
            if (!frame.resolvesFreeNamesGlobally() || frame.hasDynamicVarBindings()) {
                return null;
            }
            JSValue value = frame.caches.getGlobalVariableCache(global).get(frame.virtualMachine.context);
            return value == JSNull.INSTANCE || value == JSUndefined.INSTANCE ? value : null;
        }
    }

    /**
     * Function.prototype.call forwards a nullish receiver and numeric arguments. The property cache must still resolve
     * to this realm's intrinsic on each batch. Only the arithmetic is shared with a direct call because the native
     * entry checks for interruption on every iteration.
     */
    static final class ForwardedCall extends DirectCall {
        private final Forward forward;

        ForwardedCall(int counter, int limit, int comparison, int increment, int destination, Result result,
                int stackSpace, int handlerCost, int[] inputs, double[] initial, Binary[] operations, Call call,
                Forward forward) {
            super(counter, limit, comparison, increment, destination, result, stackSpace, handlerCost, inputs, initial,
                    operations, call, null);
            this.forward = forward;
        }

        @Override
        int executeBatch(StackFrame frame, int sp) {
            VirtualMachine virtualMachine = frame.virtualMachine;
            JSPropertyCache field = frame.caches.findFieldReadCache(forward.atom);
            if (field == null || !(receiver(frame, call.source) instanceof JSBytecodeFunction target)
                    || !virtualMachine.context.isFunctionCallIntrinsic(field.get(virtualMachine.context, target))) {
                return -1;
            }
            JSValue thisArg = forward.resolveThis(frame);
            if (thisArg == null) {
                return -1;
            }
            Counted loop = link(frame, target);
            if (loop == null) {
                return -1;
            }
            // The linked body includes the target's operand stack and activation charge.
            if (frame.stack().length - sp < loop.stackSpace
                    || virtualMachine.interruptCounter <= loop.handlerCost * Interpreter.BACKWARD_JUMPS_PER_POLL) {
                return 0;
            }
            double[] registers = loop.initial.clone();
            for (int input : inputs) {
                if (!(frame.locals[input] instanceof JSNumber number)) {
                    return -1;
                }
                registers[input] = number.value();
            }
            return run(frame, target, thisArg, loop, registers);
        }

        private int run(StackFrame frame, JSBytecodeFunction target, JSValue thisArg, Counted loop,
                double[] registers) {
            VirtualMachine virtualMachine = frame.virtualMachine;
            int count = 0;
            try {
                while (count < Interpreter.BACKWARD_JUMPS_PER_POLL
                        && Interpreter.compare(loop.comparison, registers[loop.counter], registers[loop.limit])) {
                    virtualMachine.checkExecutionInterrupt();
                    registers[destination] = loop.evaluateResult(registers, 0);
                    registers[loop.counter] += loop.increment;
                    count++;
                }
            } catch (JSTerminationException e) {
                // The handler was entered, but the target did not run for this iteration.
                virtualMachine.interruptCounter -= forward.callCost;
                throw e;
            } finally {
                if (count != 0) {
                    frame.locals[destination] = JSNumber.of(registers[destination]);
                    frame.locals[loop.counter] = JSNumber.of(registers[loop.counter]);
                    virtualMachine.lastConstructorThisArg = target.getCallReceiver(virtualMachine.context, thisArg);
                    virtualMachine.interruptCounter -= count * loop.handlerCost;
                }
            }
            return count;
        }
    }

    /**
     * A batch-local pair of slots for an implicit call and the field it returns. Each receiver can have a different
     * closure, even on the same shape. Check the live function against the decoded template on every read.
     */
    private record ForwardedRead(boolean proxy, JSObject.OwnProperty callee, FunctionTemplate template,
            JSObject.OwnProperty field, int charge) {
        JSNumber load(JSContext context, JSObject receiver) {
            JSValue function;
            JSObject source;
            if (proxy) {
                if (!(receiver instanceof JSProxy proxyReceiver) || proxyReceiver.isRevoked()
                        || proxyReceiver.getContext() != context
                        || !(proxyReceiver.getTarget() instanceof JSObject target)) {
                    return null;
                }
                function = callee.value(proxyReceiver.getHandler());
                source = target;
            } else {
                function = callee.getter(receiver);
                source = receiver;
            }
            if (!(function instanceof JSBytecodeFunction bytecodeFunction) || bytecodeFunction.getTemplate() != template
                    || bytecodeFunction.isArrow()
                    || !NumericCallback.canCall(context, bytecodeFunction, proxy ? 2 : 0)) {
                return null;
            }
            // A forwarding trap returns the actual own data value. Nothing can mutate the target between the
            // read and the proxy invariant check. Leave NaN to the general comparison.
            return field.value(source) instanceof JSNumber number && !Double.isNaN(number.value()) ? number : null;
        }

        static ForwardedRead link(JSContext context, JSObject receiver, JSPropertyKey key) {
            if (receiver instanceof JSProxy proxy) {
                return linkProxy(context, proxy, key);
            }
            JSObject.OwnProperty callee = JSObject.OwnProperty.find(context, receiver, key);
            if (callee == null || !(callee.getter(receiver) instanceof JSBytecodeFunction function)) {
                return null;
            }
            FunctionTemplate template = function.getTemplate();
            Bytecode code = template.bytecode;
            int length = code.getLength();
            // get name() { return this.field; }
            if (length != 1 + OpcodeCodes.SIZE_I32 + 1 || code.readOpcode(0) != OpcodeCodes.PUSH_THIS
                    || code.readOpcode(1) != OpcodeCodes.GET_FIELD
                    || code.readOpcode(length - 1) != OpcodeCodes.RETURN) {
                return null;
            }
            JSPropertyCache cache = template.caches.findFieldReadCache(code.readI32(2));
            JSObject.OwnProperty field = cache == null ? null : cache.findOwnData(context, receiver);
            // The caller pays for its GET_FIELD miss and the getter entry.
            int charge = 1 + (1 + length / Interpreter.CODE_BYTES_PER_COUNT);
            return field == null ? null : new ForwardedRead(false, callee, template, field, charge);
        }

        private static ForwardedRead linkProxy(JSContext context, JSProxy proxy, JSPropertyKey key) {
            if (proxy.isRevoked() || proxy.getContext() != context || !(proxy.getTarget() instanceof JSObject target)) {
                return null;
            }
            JSObject handler = proxy.getHandler();
            JSObject.OwnProperty callee = JSObject.OwnProperty.find(context, handler, JSPropertyKey.GET);
            if (callee == null || !(callee.value(handler) instanceof JSBytecodeFunction function)) {
                return null;
            }
            FunctionTemplate template = function.getTemplate();
            Bytecode code = template.bytecode;
            int length = code.getLength();
            // get(target, key) { return target[key]; }
            int second = OpcodeCodes.SIZE_U16;
            if (length != 2 * second + 2 || code.getLocalCount() < 2 || code.readOpcode(0) != OpcodeCodes.GET_LOC
                    || code.readU16(1) != 0 || code.readOpcode(second) != OpcodeCodes.GET_LOC
                    || code.readU16(second + 1) != 1 || code.readOpcode(length - 2) != OpcodeCodes.GET_ARRAY_EL
                    || code.readOpcode(length - 1) != OpcodeCodes.RETURN) {
                return null;
            }
            JSObject.OwnProperty field = JSObject.OwnProperty.find(context, target, key);
            // The caller's GET_FIELD miss, the trap entry and the trap's GET_ARRAY_EL.
            int charge = 1 + (1 + length / Interpreter.CODE_BYTES_PER_COUNT) + 1;
            return field == null ? null : new ForwardedRead(true, callee, template, field, charge);
        }
    }

    /**
     * A named field that consistently missed the data cache can be a getter or proxy trap. Keep that profile separate
     * from Counted.executeBatch so C2 sees only ordinary data reads there. Fall back to the original plan if a later
     * activation populates the cache. Neither plan retains a receiver across batches.
     */
    static final class Forwarding extends NumericLoop {
        // Let C2 profile the ordinary interpreter and implicit calls before batching removes most of them.
        private static final int PROFILE_SAMPLES = 512;
        private final Counted loop;
        private int profileSamples;

        Forwarding(Counted loop) {
            super(loop.destination, loop.result, loop.stackSpace, loop.handlerCost, loop.inputs, loop.initial,
                    loop.operations);
            this.loop = loop;
        }

        @Override
        int executeBatch(StackFrame frame, int sp) {
            IndexedRead read = loop.read;
            JSPropertyCache cache = frame.caches.findFieldReadCache(read.atom);
            if (cache == null || !cache.hasOnlyMisses()) {
                return loop.executeBatch(frame, sp);
            }
            if (profileSamples < PROFILE_SAMPLES) {
                profileSamples++;
                return 0;
            }
            VirtualMachine virtualMachine = frame.virtualMachine;
            JSArray array = read.array(frame);
            if (array == null || virtualMachine.pendingException != null || virtualMachine.context.hasPendingException()
                    || frame.getFrameDepth() >= virtualMachine.context.getMaxCallDepth()) {
                return -1;
            }
            double[] registers = initial.clone();
            for (int input : inputs) {
                if (!(frame.locals[input] instanceof JSNumber number)) {
                    return -1;
                }
                registers[input] = number.value();
            }
            if (!Interpreter.compare(loop.comparison, registers[loop.counter], registers[loop.limit])) {
                return 0;
            }
            if (!(evaluateElement(registers, read, array) instanceof JSObject object)) {
                return -1;
            }
            ForwardedRead link = ForwardedRead.link(virtualMachine.context, object,
                    frame.caches.getPropertyKey(read.atom));
            if (link == null) {
                return -1;
            }
            int cost = handlerCost + link.charge;
            if (frame.stack().length - sp < stackSpace + (link.proxy ? 2 : 1)
                    || virtualMachine.interruptCounter <= cost * Interpreter.BACKWARD_JUMPS_PER_POLL) {
                return 0;
            }
            int count = 0;
            while (true) {
                JSNumber value = link.load(virtualMachine.context, object);
                if (value == null) {
                    return -1;
                }
                registers[read.output] = value.value();
                registers[destination] = evaluateResult(registers, read.position);
                registers[loop.counter] += loop.increment;
                count++;
                if (count == Interpreter.BACKWARD_JUMPS_PER_POLL
                        || !Interpreter.compare(loop.comparison, registers[loop.counter], registers[loop.limit])) {
                    break;
                }
                if (!(evaluateElement(registers, read, array) instanceof JSObject next)) {
                    return -1;
                }
                object = next;
            }
            frame.locals[destination] = JSNumber.of(registers[destination]);
            frame.locals[loop.counter] = JSNumber.of(registers[loop.counter]);
            cache.recordGetMisses(virtualMachine.context, count);
            virtualMachine.lastConstructorThisArg = link.proxy ? ((JSProxy) object).getHandler() : object;
            virtualMachine.interruptCounter -= count * cost;
            return count;
        }
    }

    /**
     * A loop with another test or step than a {@link NumericLoopDecoder.Header} describes, such as
     * {@code i < a.length}, {@code i += 2}, a global counter or {@code while}. The whole iteration runs on the
     * registers of a {@link GeneralValueLoop}, which leaves its unfinished iteration at the loop test.
     */
    public static sealed class General extends NumericLoop {
        private static final Result NOTHING = new Result(0, false);
        /** Whether {@link #values} is up to date. The first batch finds out which functions the loop calls. */
        private boolean decoded;
        private final ValueLoop.Doubts doubts = new ValueLoop.Doubts();
        final int end;
        final int header;
        /** What the previous batch completed. A loop can end right where a batch does. */
        private int previous;
        public GeneralValueLoop values;

        private General(int header, int end, NumericLoop alternate) {
            super(0, NOTHING, 0, 0, new int[0], new double[0], new Binary[0], alternate);
            this.header = header;
            this.end = end;
        }

        GeneralValueLoop decodeValues(StackFrame frame, int sp, ValueLoop.Doubts doubts) {
            return ValueLoopDecoder.decodeGeneral(frame, header, end, doubts);
        }

        /**
         * Return the number of completed iterations, or a larger one that makes the interpreter poll again after fewer
         * jumps.
         */
        @Override
        int executeBatch(StackFrame frame, int sp) {
            frame.refundJumps();
            GeneralValueLoop values = this.values;
            if (!decoded || doubts.addFrom(values)) {
                values = decodeValues(frame, sp, doubts);
                this.values = values;
                decoded = true;
            }
            if (values == null) {
                doubts.observe(false);
                return 0;
            }
            values.pollEarly(frame.virtualMachine);
            boolean waits = values.skip > 0;
            int count = values.execute(frame, sp);
            doubts.observe(!waits && values.skip == 0);
            int recent = previous + count;
            previous = count;
            if (values.returnsSoon()) {
                // One iteration needs the interpreter.
                return frame.pollAfter(1, count);
            }
            if (values.isFinished() && recent >= ValueLoop.MIN_PROGRESS) {
                // An outer loop is likely to start this one again, right after a jump of its own.
                return frame.pollAfter(2, count);
            }
            return count;
        }

        @Override
        public boolean hasGeneratedCode() {
            return values != null && values.compiled != null;
        }

        public static NumericLoop of(Bytecode code, int header, int jump) {
            return new General(header, NumericLoopDecoder.findLastJump(code, header, jump), null);
        }
    }

    /** Continue the batch only if this numeric branch skips the unoptimized block. */
    record Guard(int position, int input, boolean truthy) {
    }

    /**
     * Stack: array index -> number at each read, followed by a local store or array index number -> empty. Each read
     * splits the arithmetic at its original position. Resolve storage once per poll, but read and write in program
     * order even when views overlap. A guard miss publishes only the completed prefix.
     */
    static final class Indexed extends NumericLoop {
        private final NumericLoopDecoder.Header loop;
        private final IndexedRead[] reads;
        private final IndexedStore store;

        Indexed(NumericLoopDecoder.Header loop, int destination, Result result, int stackSpace, int handlerCost,
                int[] inputs, double[] initial, Binary[] operations, IndexedRead[] reads, IndexedStore store) {
            super(destination, result, stackSpace, handlerCost, inputs, initial, operations);
            this.loop = loop;
            this.reads = reads;
            this.store = store;
        }

        @Override
        int executeBatch(StackFrame frame, int sp) {
            VirtualMachine virtualMachine = frame.virtualMachine;
            if (virtualMachine.pendingException != null || virtualMachine.context.hasPendingException()) {
                return -1;
            }
            JSObject target = store == null ? null : elements(frame, store.source);
            if (store != null && target == null) {
                return -1;
            }
            JSObject[] sources = new JSObject[reads.length];
            for (int i = 0; i < reads.length; i++) {
                sources[i] = elements(frame, reads[i].source);
                if (sources[i] == null) {
                    return -1;
                }
            }
            double[] registers = initial.clone();
            for (int input : inputs) {
                if (!(frame.locals[input] instanceof JSNumber number)) {
                    return -1;
                }
                registers[input] = number.value();
            }
            // Keep the induction variable independent of the stores to element and register arrays.
            double counter = registers[loop.counter()];
            double bound = registers[loop.limit()];
            int count = 0;
            while (count < Interpreter.BACKWARD_JUMPS_PER_POLL
                    && Interpreter.compare(loop.comparison(), counter, bound)) {
                registers[loop.counter()] = counter;
                if (!step(registers, sources, target)) {
                    if (count == 0) {
                        return -1;
                    }
                    break;
                }
                counter += loop.increment();
                count++;
            }
            if (count != 0) {
                if (store == null) {
                    frame.locals[destination] = JSNumber.of(registers[destination]);
                }
                frame.locals[loop.counter()] = JSNumber.of(counter);
                virtualMachine.interruptCounter -= count * handlerCost;
            }
            return count;
        }

        private boolean step(double[] registers, JSObject[] sources, JSObject target) {
            int start = 0;
            for (int i = 0; i < reads.length; i++) {
                IndexedRead read = reads[i];
                int slot = evaluateIndex(registers, start, read.position, read.index);
                if (slot < 0 || !load(sources[i], registers, read.output, slot)) {
                    return false;
                }
                start = read.position;
            }
            double value = evaluateResult(registers, start);
            if (store == null) {
                registers[destination] = value;
                return true;
            }
            return store.write(target, registers[store.index], value);
        }

        /** A speculative read must be repeatable. Shared memory can change even without a call or poll. */
        private static JSObject elements(StackFrame frame, int source) {
            JSValue value = receiver(frame, source);
            if (value instanceof JSArray array) {
                return array;
            }
            return value instanceof JSTypedArray array && array.getContext() == frame.virtualMachine.context
                    && !array.hasBigIntElements() && !array.getBuffer().isShared() ? array : null;
        }

        private static boolean load(JSObject source, double[] registers, int output, int index) {
            if (source instanceof JSArray array) {
                if (!(array.getDenseElement(index) instanceof JSNumber number)) {
                    return false;
                }
                registers[output] = number.value();
            } else {
                JSTypedArray array = (JSTypedArray) source;
                if (index >= array.getLength()) {
                    return false;
                }
                registers[output] = array.getElement(index);
            }
            return true;
        }
    }

    /**
     * Assign a numeric expression to a named property of an array element. Resolve the array in this activation and
     * check the live write cache for every receiver. Neither a dense read nor a cached store can invoke script.
     */
    static final class IndexedFieldWrite extends NumericLoop {
        // Let C2 profile ordinary property writes before batching removes most of them from the interpreter.
        // Count existing back-edge polls, never individual stores.
        private static final int PROFILE_SAMPLES = 4096;
        private final int atom;
        private final int comparison;
        private final int increment;
        private final int limit;
        private final JSNumber literal;
        private int profileSamples;
        private final IndexedRead read;

        IndexedFieldWrite(int counter, int limit, int comparison, int increment, int value, int stackSpace,
                int handlerCost, int[] inputs, double[] initial, Binary[] operations, IndexedRead read, int atom,
                JSNumber literal) {
            super(counter, new Result(value, false), stackSpace, handlerCost, inputs, initial, operations);
            this.limit = limit;
            this.comparison = comparison;
            this.increment = increment;
            this.read = read;
            this.atom = atom;
            this.literal = literal;
        }

        @Override
        int executeBatch(StackFrame frame, int sp) {
            if (profileSamples < PROFILE_SAMPLES) {
                profileSamples++;
                return 0;
            }
            JSArray array = read.array(frame);
            JSPropertyCache field = frame.caches.findFieldWriteCache(atom);
            if (array == null || field == null) {
                return -1;
            }
            // Reuse a literal or an unchanged local's box across all receivers in this batch.
            JSNumber invariant = literal;
            double[] registers = initial.clone();
            for (int input : inputs) {
                if (!(frame.locals[input] instanceof JSNumber number)) {
                    return -1;
                }
                registers[input] = number.value();
                if (input == result.register && input != destination) {
                    invariant = number;
                }
            }
            int count = 0;
            while (count < Interpreter.BACKWARD_JUMPS_PER_POLL
                    && Interpreter.compare(comparison, registers[destination], registers[limit])) {
                // The value precedes the receiver on the stack. Evaluating the index also computes that value.
                if (!(evaluateElement(registers, read, array) instanceof JSObject object) || !field.put(object,
                        invariant != null ? invariant : JSNumber.of(registers[result.register]))) {
                    if (count == 0) {
                        return -1;
                    }
                    break;
                }
                registers[destination] += increment;
                count++;
            }
            // Resume at the first uncommitted assignment, including when a later element needs a setter.
            if (count != 0) {
                frame.locals[destination] = JSNumber.of(registers[destination]);
                frame.virtualMachine.interruptCounter -= count * handlerCost;
            }
            return count;
        }
    }

    /**
     * An inherited method returning a numeric field or a binary expression over two fields of this. Once the first
     * receiver proves that the method is inherited, other plain objects with the same shape and prototype resolve the
     * same function until the next poll. The field value still comes from each receiver. Neither cache lookup runs
     * script, so a miss can discard the entire batch.
     */
    static final class IndexedMethod extends NumericLoop {
        /** PUSH_THIS, GET_FIELD name. The two call operands leave room for two such loads. */
        private static final int LOAD_SIZE = 1 + OpcodeCodes.SIZE_I32;
        private final int comparison;
        private final int counter;
        private final int increment;
        private final int limit;
        private final int method;
        private final IndexedRead read;

        IndexedMethod(int counter, int limit, int comparison, int increment, int destination, Result result,
                int stackSpace, int handlerCost, int[] inputs, double[] initial, Binary[] operations, IndexedRead read,
                int method) {
            super(destination, result, stackSpace, handlerCost, inputs, initial, operations);
            this.counter = counter;
            this.limit = limit;
            this.comparison = comparison;
            this.increment = increment;
            this.read = read;
            this.method = method;
        }

        @Override
        int executeBatch(StackFrame frame, int sp) {
            VirtualMachine virtualMachine = frame.virtualMachine;
            JSArray array = read.array(frame);
            if (array == null || virtualMachine.pendingException != null || virtualMachine.context.hasPendingException()
                    || frame.getFrameDepth() >= virtualMachine.context.getMaxCallDepth()) {
                return -1;
            }
            double[] registers = initial.clone();
            for (int input : inputs) {
                if (!(frame.locals[input] instanceof JSNumber number)) {
                    return -1;
                }
                registers[input] = number.value();
            }
            if (!Interpreter.compare(comparison, registers[counter], registers[limit])) {
                return 0;
            }
            if (!(evaluateElement(registers, read, array) instanceof JSObject object)) {
                return -1;
            }
            // Resolve once before the loop so C2 can hoist the invariant method and slot checks.
            FieldMethod callee = resolveMethod(frame, object);
            if (callee == null) {
                return -1;
            }
            if (virtualMachine.interruptCounter <= callee.cost * Interpreter.BACKWARD_JUMPS_PER_POLL) {
                return 0;
            }
            int count = 0;
            while (true) {
                JSNumber number = callee.invoke(virtualMachine.context, object);
                if (number == null) {
                    return -1;
                }
                registers[read.output] = number.value();
                registers[destination] = evaluateResult(registers, read.position);
                registers[counter] += increment;
                count++;
                if (count == Interpreter.BACKWARD_JUMPS_PER_POLL
                        || !Interpreter.compare(comparison, registers[counter], registers[limit])) {
                    break;
                }
                if (!(evaluateElement(registers, read, array) instanceof JSObject next)) {
                    return -1;
                }
                object = next;
            }
            frame.locals[destination] = JSNumber.of(registers[destination]);
            frame.locals[counter] = JSNumber.of(registers[counter]);
            virtualMachine.lastConstructorThisArg = object;
            virtualMachine.interruptCounter -= count * callee.cost;
            return count;
        }

        private JSPropertyCache field(FunctionTemplate template, int pc) {
            Bytecode code = template.bytecode;
            if (code.readOpcode(pc) != OpcodeCodes.PUSH_THIS || code.readOpcode(pc + 1) != OpcodeCodes.GET_FIELD) {
                return null;
            }
            return template.caches.findFieldReadCache(code.readI32(pc + 2));
        }

        private FieldMethod resolveMethod(StackFrame frame, JSObject object) {
            JSContext context = frame.virtualMachine.context;
            JSPropertyCache methods = frame.caches.findFieldReadCache(method);
            if (methods == null || object.getClass() != JSObject.class
                    || object.hasOwnProperty(frame.caches.getPropertyKey(method))
                    || !(methods.get(context, object) instanceof JSBytecodeFunction function)
                    || !function.isDirectlyCallable(context) || function.isArrow() || function.isDerivedConstructor()
                    || function.getCapturedDerivedThisRef() != null || function.getSelfLocalIndex() >= 0) {
                return null;
            }
            FunctionTemplate template = function.getTemplate();
            Bytecode code = template.bytecode;
            int length = code.getLength();
            if ((length != LOAD_SIZE + 1 && length != 2 * LOAD_SIZE + 2)
                    || code.readOpcode(length - 1) != OpcodeCodes.RETURN) {
                return null;
            }
            JSPropertyCache left = field(template, 0);
            if (left == null) {
                return null;
            }
            int cost = handlerCost + 1 + length / Interpreter.CODE_BYTES_PER_COUNT;
            JSObject.OwnProperty own = left.findOwnData(context, object);
            if (length == LOAD_SIZE + 1) {
                return new FieldMethod(object, left, null, -1, cost, own);
            }
            JSPropertyCache right = field(template, LOAD_SIZE);
            return right == null ? null : new FieldMethod(object, left, right, code.readOpcode(length - 2), cost, own);
        }

        /** Valid only within this batch. The live receiver and property caches never enter the shared plan. */
        private record FieldMethod(JSObject first, JSPropertyCache left, JSPropertyCache right, int operator, int cost,
                JSObject.OwnProperty own) {
            JSNumber invoke(JSContext context, JSObject object) {
                JSValue value;
                if (own != null) {
                    // The slot guard establishes a plain receiver with the first object's shape. The prototype
                    // must also match for the inherited method to be the same.
                    value = own.value(object);
                    if (value == null || first.getPrototype() != object.getPrototype()) {
                        return null;
                    }
                } else {
                    if (!JSObject.PROPERTY_LAYOUT.sameShapeAndPrototype(first, object)) {
                        return null;
                    }
                    value = left.get(context, object);
                }
                if (!(value instanceof JSNumber leftNumber)) {
                    return null;
                }
                if (right == null) {
                    return leftNumber;
                }
                return right.get(context, object) instanceof JSNumber rightNumber
                        ? Interpreter.binaryNumber(operator, leftNumber.value(), rightNumber.value())
                        : null;
            }
        }
    }

    /** A decoded binary test. Only the returned test may retain this activation's operand or realm. */
    record IndexedPredicate(Opcode opcode, int pc, int source, JSNumber literal) {
        Test bind(StackFrame frame) {
            JSValue right = literal != null ? literal : receiver(frame, source);
            if (right == null || right == VirtualMachine.UNINITIALIZED_MARKER) {
                return null;
            }
            VirtualMachine virtualMachine = frame.virtualMachine;
            return switch (opcode) {
                case INSTANCEOF -> {
                    if (!(right instanceof JSFunction constructor) || virtualMachine.pendingException != null
                            || virtualMachine.context.hasPendingException()) {
                        yield null;
                    }
                    InstanceOfCache cache = frame.caches.getInstanceOfCache(pc, virtualMachine.context);
                    yield value -> {
                        JSBoolean result = cache.test(virtualMachine.context, constructor, value);
                        if (result != null) {
                            // Intrinsic @@hasInstance checks for interruption on every call.
                            virtualMachine.checkExecutionInterrupt();
                        }
                        return result;
                    };
                }
                case STRICT_EQ, STRICT_NEQ ->
                    value -> JSBoolean.valueOf(Interpreter.strictEquals(value, right) == (opcode == Opcode.STRICT_EQ));
                case LT, LTE, GT, GTE -> {
                    if (!(right instanceof JSNumber bound)) {
                        yield null;
                    }
                    int comparison = opcode.getCode();
                    yield value -> value instanceof JSNumber number
                            ? JSBoolean.valueOf(Interpreter.compare(comparison, number.value(), bound.value()))
                            : null;
                }
                default -> throw new AssertionError(opcode);
            };
        }

        @FunctionalInterface
        interface Test {
            /** Null requests ordinary dispatch before any conversion, trap or custom call. */
            JSBoolean matches(JSValue value);
        }
    }

    /** A local or captured array, optionally followed by a cached field read or a group of named bindings. */
    public record IndexedRead(int position, int source, int index, int output, int atom, int bindingPc, int[] targets) {
        JSArray array(StackFrame frame) {
            JSValue value = receiver(frame, source);
            return value instanceof JSArray array ? array : null;
        }

        boolean load(JSContext context, JSValue value, double[] registers, JSPropertyCache field,
                JSPropertyCache.Bindings bindings, JSValue[] values) {
            if (value == null) {
                return false;
            }
            if (bindings != null) {
                if (!(value instanceof JSObject object)
                        || bindings.initialize(context, object, values) != targets.length) {
                    return false;
                }
                for (int target : targets) {
                    if (!(values[target] instanceof JSNumber number)) {
                        return false;
                    }
                    registers[target] = number.value();
                }
                return true;
            }
            if (field != null) {
                value = field.get(context, value);
            }
            if (!(value instanceof JSNumber number)) {
                return false;
            }
            registers[output] = number.value();
            return true;
        }

    }

    record IndexedStore(int source, int index) {
        boolean write(JSObject target, double key, double value) {
            int slot = (int) key;
            if (slot < 0 || slot != key) {
                return false;
            }
            if (target instanceof JSArray array) {
                return array.setDenseNumber(slot, value);
            }
            JSTypedArray array = (JSTypedArray) target;
            if (slot >= array.getLength()) {
                return false;
            }
            array.setElement(slot, value);
            return true;
        }
    }

    /**
     * Stack: array index value -> empty. Each completed store is visible. On a miss, commit the counter and interrupt
     * cost of the completed prefix so the handler retries only the first unconsumed assignment.
     */
    static final class IndexedWrite extends NumericLoop {
        private final int comparison;
        private final int increment;
        private final int index;
        private final int limit;
        private final int source;

        IndexedWrite(Indexed indexed) {
            super(indexed.destination, indexed.result, indexed.stackSpace, indexed.handlerCost, indexed.inputs,
                    indexed.initial, indexed.operations, indexed);
            limit = indexed.loop.limit();
            comparison = indexed.loop.comparison();
            increment = indexed.loop.increment();
            source = indexed.store.source;
            index = indexed.store.index;
        }

        @Override
        int executeBatch(StackFrame frame, int sp) {
            if (!(receiver(frame, source) instanceof JSArray array)) {
                return -1;
            }
            double[] registers = initial.clone();
            for (int input : inputs) {
                if (!(frame.locals[input] instanceof JSNumber number)) {
                    return -1;
                }
                registers[input] = number.value();
            }
            // Keep the loop-carried counter in a JVM local. C2 cannot prove that the dense backing array
            // and the double[] registers never alias, so reloading the counter after a store can stall the loop.
            double counter = registers[destination];
            double bound = registers[limit];
            int count = 0;
            while (count < Interpreter.BACKWARD_JUMPS_PER_POLL && Interpreter.compare(comparison, counter, bound)) {
                registers[destination] = counter;
                int slot = evaluateIndex(registers, 0, operations.length, index);
                if (!array.setDenseNumber(slot, registers[result.register])) {
                    if (count == 0) {
                        return -1;
                    }
                    break;
                }
                counter += increment;
                count++;
            }
            if (count != 0) {
                frame.locals[destination] = JSNumber.of(counter);
                frame.virtualMachine.interruptCounter -= count * handlerCost;
            }
            return count;
        }
    }

    /**
     * A {@code for...of} loop over a built-in collection, such as an array, a {@code Map}, a {@code Set}, a string or
     * what their {@code keys}, {@code values} and {@code entries} return. The body runs on the registers of a
     * {@link GeneralValueLoop}. A loop over entries has a plan of its own, in which the two elements of an entry have
     * registers and the array around them exists only where the body needs it.
     * <p>
     * The first loop over a collection of the right kind decodes the plan, because the code alone does not tell what it
     * iterates.
     */
    public static final class Iteration extends General {
        /** The iterator, its next method and the marker that has ITERATOR_CLOSE and the unwinder close it. */
        public static final int RECORD_SIZE = 3;
        private final boolean pairs;

        private Iteration(int header, int end, boolean pairs, NumericLoop alternate) {
            super(header, end, alternate);
            this.pairs = pairs;
        }

        @Override
        GeneralValueLoop decodeValues(StackFrame frame, int sp, ValueLoop.Doubts doubts) {
            return decode(frame, sp, header, end, doubts, pairs);
        }

        @Override
        int executeBatch(StackFrame frame, int sp) {
            if (!appliesTo(frame, sp, pairs)) {
                return -1;
            }
            int count = super.executeBatch(frame, sp);
            return values == null ? -1 : count;
        }

        /** Whether the loop steps an iterator whose values the plan can read without calling anything. */
        static boolean appliesTo(StackFrame frame, int sp, boolean pairs) {
            JSStackValue[] stack = frame.stack();
            return sp >= frame.frameStackBase + RECORD_SIZE && stack[sp - 1] == JSCatchOffset.ITERATOR_CLOSE_MARKER
                    && stack[sp - 3] instanceof JSIterator iterator && stack[sp - 2] instanceof JSValue next
                    && iterator.hasPairs() == pairs && iterator.canPeek()
                    && frame.virtualMachine.context.isIteratorNextIntrinsicFor(next, iterator);
        }

        private static GeneralValueLoop decode(StackFrame frame, int sp, int header, int end, ValueLoop.Doubts doubts,
                boolean pairs) {
            JSIterator iterator = (JSIterator) frame.stack()[sp - RECORD_SIZE];
            return ValueLoopDecoder.decodeIteration(frame, header, end, doubts, pairs, iterator.peek(1));
        }

        /** Decode a loop over single values, whose iterator is on top of the stack. */
        static GeneralValueLoop decodeSingle(StackFrame frame, int sp, int header, int end, ValueLoop.Doubts doubts) {
            return decode(frame, sp, header, end, doubts, false);
        }

        public static NumericLoop of(Bytecode code, int header, int jump) {
            int end = NumericLoopDecoder.findLastJump(code, header, jump);
            return new Iteration(header, end, false, new Iteration(header, end, true, null));
        }
    }

    record Membership(int source, boolean present) {
        private static final int MAX_CHAIN_LENGTH = 8;

        /** Recheck this activation's entire chain before a batch. A proxy must never see a speculative lookup. */
        JSObject target(StackFrame frame) {
            if (!(receiver(frame, source) instanceof JSObject object)) {
                return null;
            }
            // Bound the walk even on cycles installed by the host.
            int remaining = MAX_CHAIN_LENGTH;
            for (JSObject current = object; current != null; current = current.getPrototype()) {
                if (remaining-- == 0 || current.getClass() != JSObject.class) {
                    return null;
                }
            }
            return object;
        }
    }

    /** The operands of a method call. Negative argument indices denote absent operands. */
    record Method(int position, int source, int atom, int input, int second, int output, int callCost) {
        JSNativeCallback.Direct bind(StackFrame frame, JSValue target) {
            JSNativeFunction function = function(frame, target);
            return function == null ? null : function.getDirectCallback(frame.virtualMachine.context);
        }

        private JSNativeFunction function(StackFrame frame, JSValue target) {
            JSPropertyCache field = frame.caches.findFieldReadCache(atom);
            return target != null && field != null
                    && field.get(frame.virtualMachine.context, target) instanceof JSNativeFunction function
                            ? function
                            : null;
        }

        private void checkEntry(VirtualMachine virtualMachine) {
            try {
                virtualMachine.checkExecutionInterrupt();
            } catch (JSTerminationException e) {
                virtualMachine.interruptCounter -= callCost;
                throw e;
            }
        }
    }

    /**
     * A statement, a consumed result, or both on one receiver. The native binding supplies the effects. No receiver or
     * callback is retained in the shared plan. A failed guard leaves the whole iteration to ordinary dispatch.
     */
    public static final class MethodCalls extends NumericLoop {
        private final int comparison;
        private final boolean conditional;
        private final int counter;
        private final Guard guard;
        private final int increment;
        public final IndexedRead keys;
        private final int limit;
        private final boolean present;
        /** A cold branch can coincide with the start of a batch. */
        private boolean previousFull;
        private final Method read;
        final Method write;

        MethodCalls(NumericCallLinker.Body body, Method write, Method read, boolean conditional, boolean present) {
            super(body.destination() < 0 ? body.header().counter() : body.destination(),
                    body.result() == null ? new Result(write.input, false) : body.result(), body.space(), body.cost(),
                    body.inputs(), body.initial(), body.operations());
            var header = body.header();
            counter = header.counter();
            limit = header.limit();
            comparison = header.comparison();
            increment = header.increment();
            guard = body.guard();
            keys = body.read();
            this.write = write;
            this.read = read;
            this.conditional = conditional;
            this.present = present;
        }

        /** Feed a final mask directly to the integer number cache, avoiding a double temporary and range retest. */
        private JSNumber argument(double[] registers, int start, Method call) {
            if (start < call.position) {
                Binary last = operations[call.position - 1];
                if (last.output == call.input && last.opcode == OpcodeCodes.AND) {
                    if (start < call.position - 1) {
                        evaluate(registers, start, call.position - 1);
                    }
                    return JSNumber
                            .of(Interpreter.int32(registers[last.left]) & Interpreter.int32(registers[last.right]));
                }
                evaluate(registers, start, call.position);
            }
            return JSNumber.of(registers[call.input]);
        }

        void checkInverse(VirtualMachine virtualMachine, JSValue target, JSNativeCallback.Write writer, double value) {
            try {
                read.checkEntry(virtualMachine);
            } catch (JSTerminationException e) {
                // A stop between cancelling calls must observe the completed first effect.
                JSNumber argument = JSNumber.of(value);
                writer.store().put(null, target, argument, argument);
                throw e;
            }
        }

        @Override
        int executeBatch(StackFrame frame, int sp) {
            JSValue target = receiver(frame, write != null ? write.source : read.source);
            JSNativeCallback.Write writer = null;
            if (write != null) {
                if (!(write.bind(frame, target) instanceof JSNativeCallback.Write binding)
                        || !binding.type().isInstance(target) || binding.arity() != (write.second < 0 ? 1 : 2)) {
                    return -1;
                }
                writer = binding;
            }
            if (read == null) {
                if (guard == null) {
                    return executeWrites(frame, target, writer);
                }
                frame.refundJumps();
                int count = executeWrites(frame, target, writer);
                previousFull = count == Interpreter.BACKWARD_JUMPS_PER_POLL;
                return count;
            }
            if (read.input < 0) {
                JSNativeFunction function = read.function(frame, target);
                JSNativeCallback inverse = writer == null || writer.effect() != JSNativeCallback.Effect.REVERSIBLE
                        ? null
                        : writer.forwardTo(target);
                if (inverse == null || function == null
                        || !function.canCallDirect(frame.virtualMachine.context, inverse)) {
                    return -1;
                }
                return executeInverse(frame, target, writer);
            }
            if (writer != null && !writer.keyed() || !(read.bind(frame, target) instanceof JSNativeCallback.Read reader)
                    || !reader.type().isInstance(target) || reader.predicate() != conditional) {
                return -1;
            }
            if (writer != null) {
                if (!conditional
                        && (writer.effect() != JSNativeCallback.Effect.ASSIGN || writer.forwardTo(target) != reader)) {
                    return -1;
                }
                return executePair(frame, target, writer, reader);
            }
            JSArray array = keys == null ? null : keys.array(frame);
            if (keys != null && array == null) {
                return -1;
            }
            return executeReads(frame, target, array, reader);
        }

        /** A reversible write and its inverse have no net effect unless interrupted between calls. */
        private int executeInverse(StackFrame frame, JSValue target, JSNativeCallback.Write writer) {
            double[] registers = registers(frame);
            if (registers == null) {
                return -1;
            }
            VirtualMachine virtualMachine = frame.virtualMachine;
            double bound = registers[limit];
            int count = 0;
            try {
                while (count < Interpreter.BACKWARD_JUMPS_PER_POLL
                        && Interpreter.compare(comparison, registers[counter], bound)) {
                    if (write.position > 0) {
                        evaluate(registers, 0, write.position);
                    }
                    double value = registers[write.input];
                    if (Double.isNaN(value)) {
                        return count == 0 ? -1 : count;
                    }
                    write.checkEntry(virtualMachine);
                    checkInverse(virtualMachine, target, writer, value);
                    registers[read.output] = value;
                    registers[destination] = write.position == operations.length
                            ? result.value(registers)
                            : evaluateResult(registers, write.position);
                    registers[counter] += increment;
                    count++;
                }
            } finally {
                publish(frame, registers, count);
            }
            return count;
        }

        /**
         * Compute both operands before a write. Neither the operands nor a successful native operation can run script.
         */
        private int executePair(StackFrame frame, JSValue target, JSNativeCallback.Write writer,
                JSNativeCallback.Read reader) {
            double[] registers = registers(frame);
            if (registers == null) {
                return -1;
            }
            VirtualMachine virtualMachine = frame.virtualMachine;
            double bound = registers[limit];
            int count = 0;
            try {
                while (count < Interpreter.BACKWARD_JUMPS_PER_POLL
                        && Interpreter.compare(comparison, registers[counter], bound)) {
                    JSNumber index = argument(registers, 0, write);
                    JSNumber value = write.second < 0 ? index : JSNumber.of(registers[write.second]);
                    JSNumber key = argument(registers, write.position, read);
                    if (conditional) {
                        // A predicate always succeeds and can observe the committed write.
                        write.checkEntry(virtualMachine);
                        writer.store().put(null, target, index, value);
                        read.checkEntry(virtualMachine);
                        if (reader.get().apply(target, key) == JSBoolean.valueOf(present)) {
                            registers[destination] = evaluateResult(registers, read.position);
                        }
                    } else {
                        // Probe first so a miss or coercion never replays a visible write.
                        JSValue found = JSTypeConversions.sameValueZero(index, key)
                                ? value
                                : reader.get().apply(target, key);
                        if (!(found instanceof JSNumber number)) {
                            return count == 0 ? -1 : count;
                        }
                        write.checkEntry(virtualMachine);
                        writer.store().put(null, target, index, value);
                        read.checkEntry(virtualMachine);
                        registers[read.output] = number.value();
                        registers[destination] = evaluateResult(registers, read.position);
                    }
                    registers[counter] += increment;
                    count++;
                }
            } finally {
                publish(frame, registers, count);
            }
            return count;
        }

        private int executeReads(StackFrame frame, JSValue target, JSArray array, JSNativeCallback.Read reader) {
            double[] registers = registers(frame);
            if (registers == null) {
                return -1;
            }
            VirtualMachine virtualMachine = frame.virtualMachine;
            double bound = registers[limit];
            int count = 0;
            try {
                while (count < Interpreter.BACKWARD_JUMPS_PER_POLL
                        && Interpreter.compare(comparison, registers[counter], bound)) {
                    JSValue key = keys == null ? argument(registers, 0, read) : evaluateElement(registers, keys, array);
                    // A host-supplied BigInteger can reenter the VM through hashCode or equals.
                    if (key == null || key instanceof JSBigInt) {
                        return count == 0 ? -1 : count;
                    }
                    read.checkEntry(virtualMachine);
                    JSValue found = reader.get().apply(target, key);
                    if (conditional) {
                        if (found == JSBoolean.valueOf(present)) {
                            registers[destination] = evaluateResult(registers, read.position);
                        }
                    } else if (found instanceof JSNumber number) {
                        registers[read.output] = number.value();
                        registers[destination] = evaluateResult(registers, read.position);
                    } else {
                        return count == 0 ? -1 : count;
                    }
                    registers[counter] += increment;
                    count++;
                }
            } finally {
                publish(frame, registers, count);
            }
            return count;
        }

        private int executeWrites(StackFrame frame, JSValue target, JSNativeCallback.Write writer) {
            double[] registers = registers(frame);
            if (registers == null) {
                return -1;
            }
            VirtualMachine virtualMachine = frame.virtualMachine;
            double bound = registers[limit];
            int count = 0;
            try {
                while (count < Interpreter.BACKWARD_JUMPS_PER_POLL
                        && Interpreter.compare(comparison, registers[counter], bound)) {
                    int start = 0;
                    if (guard != null) {
                        evaluate(registers, 0, guard.position);
                        double test = registers[guard.input];
                        if ((test != 0 && !Double.isNaN(test)) != guard.truthy) {
                            // Interpret the uncovered branch once, then rebind the receiver and arguments.
                            // Frequent misses leave the rest of the interval to ordinary dispatch.
                            return previousFull || count >= ValueLoop.MIN_PROGRESS ? frame.pollAfter(1, count) : count;
                        }
                        start = guard.position;
                    }
                    if (start < write.position) {
                        evaluate(registers, start, write.position);
                    }
                    JSNumber first = JSNumber.of(registers[write.input]);
                    write.checkEntry(virtualMachine);
                    if (writer.store().put(null, target, first,
                            write.second < 0 ? first : JSNumber.of(registers[write.second])) == null) {
                        return count == 0 ? -1 : count;
                    }
                    registers[counter] += increment;
                    count++;
                }
            } finally {
                publish(frame, registers, count);
            }
            return count;
        }

        private void publish(StackFrame frame, double[] registers, int count) {
            if (count != 0) {
                if (read != null) {
                    frame.locals[destination] = JSNumber.of(registers[destination]);
                }
                frame.locals[counter] = JSNumber.of(registers[counter]);
                frame.virtualMachine.interruptCounter -= count * handlerCost;
            }
        }

        private double[] registers(StackFrame frame) {
            double[] registers = initial.clone();
            for (int input : inputs) {
                if (!(frame.locals[input] instanceof JSNumber number)) {
                    return null;
                }
                registers[input] = number.value();
            }
            return registers;
        }
    }

    /** A source that ignores its operand reuses its own output slot as the unused input. */
    record NumberCall(int position, int global, int source, int atom, int input, int output, int callCost) {
        private DoubleUnaryOperator resolve(StackFrame frame) {
            FunctionCaches caches = frame.caches;
            JSContext context = frame.virtualMachine.context;
            JSPropertyCache field = caches.findFieldReadCache(atom);
            if (field == null) {
                return null;
            }
            if (global >= 0 && (!frame.resolvesFreeNamesGlobally() || frame.hasDynamicVarBindings())) {
                return null;
            }
            JSValue receiver = global >= 0
                    ? caches.getGlobalVariableCache(global).get(context)
                    : receiver(frame, source);
            if (receiver == null || !(field.get(context, receiver) instanceof JSNativeFunction function)) {
                return null;
            }
            JSNativeCallback.Direct direct = function.getDirectCallback(context);
            return direct == null ? null : direct.bindNumber(receiver, input == output ? 0 : 1);
        }
    }

    /**
     * Resolve each global and method through its live data-property cache once per batch. Only non-reentrant,
     * same-realm numeric callbacks can run here, so no lookup can change between calls. Keep the resolved targets off
     * the shared plan.
     */
    public static final class NumberCalls extends NumericLoop {
        // Let C2 profile ordinary calls before batching changes the interpreter's operand profiles.
        private static final int PROFILE_SAMPLES = 64;
        private final NumberCall[] calls;
        private final boolean chain;
        private final int comparison;
        private final int counter;
        private final int increment;
        private final int limit;
        private int profileSamples;

        NumberCalls(int counter, int limit, int comparison, int increment, int destination, Result result,
                int stackSpace, int handlerCost, int[] inputs, double[] initial, Binary[] operations,
                NumberCall[] calls, NumericLoop alternate) {
            super(destination, result, stackSpace, handlerCost, inputs, initial, operations, alternate);
            this.counter = counter;
            this.limit = limit;
            this.comparison = comparison;
            this.increment = increment;
            this.calls = calls;
            boolean linear = calls.length > 1;
            for (int i = 1; i < calls.length; i++) {
                if (calls[i].position != calls[0].position || calls[i].input != calls[i - 1].output) {
                    linear = false;
                    break;
                }
            }
            chain = linear;
        }

        @Override
        int executeBatch(StackFrame frame, int sp) {
            VirtualMachine virtualMachine = frame.virtualMachine;
            // A user-defined method can miss on every retry. Check the first target before allocating any buffers.
            DoubleUnaryOperator first = calls[0].resolve(frame);
            if (first == null) {
                return -1;
            }
            if (calls[0].global >= 0 && profileSamples < PROFILE_SAMPLES) {
                profileSamples++;
                return 0;
            }
            if (calls.length == 1) {
                return operations.length == 0 ? executeSingle(frame, first) : executeExpression(frame, first);
            }
            DoubleUnaryOperator[] targets = new DoubleUnaryOperator[calls.length];
            targets[0] = first;
            for (int i = 1; i < calls.length; i++) {
                targets[i] = calls[i].resolve(frame);
                if (targets[i] == null) {
                    return -1;
                }
            }
            double[] registers = initial.clone();
            for (int input : inputs) {
                if (!(frame.locals[input] instanceof JSNumber number)) {
                    return -1;
                }
                registers[input] = number.value();
            }
            double bound = registers[limit];
            int count = 0;
            int index = 0;
            try {
                while (count < Interpreter.BACKWARD_JUMPS_PER_POLL
                        && Interpreter.compare(comparison, registers[counter], bound)) {
                    int position = calls[0].position;
                    if (position != 0) {
                        evaluate(registers, 0, position);
                    }
                    if (chain) {
                        // Consecutive calls with one consumer can pass the result in a JVM local.
                        double value = registers[calls[0].input];
                        for (index = 0; index < targets.length; index++) {
                            virtualMachine.checkExecutionInterrupt();
                            value = targets[index].applyAsDouble(value);
                        }
                        registers[calls[calls.length - 1].output] = value;
                    } else {
                        for (index = 0; index < calls.length; index++) {
                            NumberCall call = calls[index];
                            if (position < call.position) {
                                evaluate(registers, position, call.position);
                                position = call.position;
                            }
                            virtualMachine.checkExecutionInterrupt();
                            registers[call.output] = targets[index].applyAsDouble(registers[call.input]);
                        }
                    }
                    // Finish the remaining arithmetic in the same registers as the calls. Keep the floating-point
                    // result profile separate from the integer reductions that C2 inlines into iterator loops.
                    evaluate(registers, position, operations.length);
                    registers[destination] = result.value(registers);
                    registers[counter] += increment;
                    count++;
                }
            } catch (JSTerminationException e) {
                // Charge through the interrupted call, leaving this iteration's store uncommitted.
                virtualMachine.interruptCounter -= calls[index].callCost;
                throw e;
            } finally {
                if (count != 0) {
                    frame.locals[destination] = JSNumber.of(registers[destination]);
                    frame.locals[counter] = JSNumber.of(registers[counter]);
                    virtualMachine.interruptCounter -= count * handlerCost;
                }
            }
            return count;
        }

        /** A single operation with arithmetic on either side has no inner call dispatch. */
        private int executeExpression(StackFrame frame, DoubleUnaryOperator target) {
            NumberCall call = calls[0];
            double[] registers = initial.clone();
            for (int input : inputs) {
                if (!(frame.locals[input] instanceof JSNumber number)) {
                    return -1;
                }
                registers[input] = number.value();
            }
            VirtualMachine virtualMachine = frame.virtualMachine;
            int count = 0;
            try {
                while (count < Interpreter.BACKWARD_JUMPS_PER_POLL
                        && Interpreter.compare(comparison, registers[counter], registers[limit])) {
                    double argument;
                    if (call.position == 1 && operations[0].output == call.input) {
                        Binary input = operations[0];
                        argument = input.apply(registers[input.left], registers[input.right]);
                    } else {
                        evaluate(registers, 0, call.position);
                        argument = registers[call.input];
                    }
                    virtualMachine.checkExecutionInterrupt();
                    registers[call.output] = target.applyAsDouble(argument);
                    registers[destination] = evaluateResult(registers, call.position);
                    registers[counter] += increment;
                    count++;
                }
            } catch (JSTerminationException e) {
                virtualMachine.interruptCounter -= call.callCost;
                throw e;
            } finally {
                if (count != 0) {
                    frame.locals[destination] = JSNumber.of(registers[destination]);
                    frame.locals[counter] = JSNumber.of(registers[counter]);
                    virtualMachine.interruptCounter -= count * handlerCost;
                }
            }
            return count;
        }

        /** One call and a local store need no temporary registers or inner dispatch loop. */
        private int executeSingle(StackFrame frame, DoubleUnaryOperator target) {
            NumberCall call = calls[0];
            for (int input : inputs) {
                if (!(frame.locals[input] instanceof JSNumber)) {
                    return -1;
                }
            }
            double index = ((JSNumber) frame.locals[counter]).value();
            double bound = ((JSNumber) frame.locals[limit]).value();
            double value = ((JSNumber) frame.locals[destination]).value();
            double fixed = call.input < frame.bytecode.getLocalCount()
                    ? ((JSNumber) frame.locals[call.input]).value()
                    : initial[call.input];
            int count = 0;
            VirtualMachine virtualMachine = frame.virtualMachine;
            try {
                while (count < Interpreter.BACKWARD_JUMPS_PER_POLL && Interpreter.compare(comparison, index, bound)) {
                    virtualMachine.checkExecutionInterrupt();
                    double argument = call.input == counter ? index : call.input == destination ? value : fixed;
                    value = target.applyAsDouble(argument);
                    if (result.truncate) {
                        value = Interpreter.int32(value);
                    }
                    index += increment;
                    count++;
                }
            } catch (JSTerminationException e) {
                virtualMachine.interruptCounter -= call.callCost;
                throw e;
            } finally {
                if (count != 0) {
                    frame.locals[destination] = JSNumber.of(value);
                    frame.locals[counter] = JSNumber.of(index);
                    virtualMachine.interruptCounter -= count * handlerCost;
                }
            }
            return count;
        }
    }

    /**
     * A method returning ++this.#x or --this.#x supplies one operand of a numeric expression. Resolve the live method
     * and private name at each poll. Only numeric code can observe intermediate values, so the batch can commit one
     * field write after evaluating each prefix operation in order.
     */
    static final class PrivateUpdate extends NumericLoop {
        /** PUSH_THIS, DUP, PUSH_CONST, GET_PRIVATE_FIELD, INC or DEC, PUSH_CONST, PUT_PRIVATE_FIELD, RETURN. */
        private static final int METHOD_BYTES = 2 + 2 * (OpcodeCodes.SIZE_I32 + 1) + 2;
        // Entry plus the PUSH_CONST handler, as in ClassPropertyOpcodes.tryPrivateMethod.
        private static final int METHOD_CHARGE = 2 + METHOD_BYTES / Interpreter.CODE_BYTES_PER_COUNT;
        // Give C2 a representative profile of ordinary method calls before removing them from the loop.
        private static final int PROFILE_SAMPLES = 512;
        private final int comparison;
        private final int counter;
        private final int increment;
        private final int limit;
        private final Method method;
        private int profileSamples;

        PrivateUpdate(int counter, int limit, int comparison, int increment, int destination, Result result,
                int stackSpace, int handlerCost, int[] inputs, double[] initial, Binary[] operations, Method method,
                NumericLoop alternate) {
            super(destination, result, stackSpace, handlerCost + METHOD_CHARGE, inputs, initial, operations, alternate);
            this.counter = counter;
            this.limit = limit;
            this.comparison = comparison;
            this.increment = increment;
            this.method = method;
        }

        @Override
        int executeBatch(StackFrame frame, int sp) {
            VirtualMachine virtualMachine = frame.virtualMachine;
            JSPropertyCache methods = frame.caches.findFieldReadCache(method.atom);
            if (methods == null || !(receiver(frame, method.source) instanceof JSObject object)
                    || object.getClass() != JSObject.class || virtualMachine.pendingException != null
                    || virtualMachine.context.hasPendingException()
                    || frame.getFrameDepth() >= virtualMachine.context.getMaxCallDepth()
                    || !(methods.get(virtualMachine.context, object) instanceof JSBytecodeFunction function)
                    || function.isArrow() || !NumericCallback.canCall(virtualMachine.context, function, 0)) {
                return -1;
            }
            Step update = resolve(function);
            if (update == null || !(JSObject.PROPERTY_LAYOUT.accessPrivateField(object, update.name(),
                    null) instanceof JSNumber current)) {
                return -1;
            }
            if (profileSamples < PROFILE_SAMPLES) {
                profileSamples++;
                return 0;
            }
            double[] registers = initial.clone();
            for (int input : inputs) {
                if (!(frame.locals[input] instanceof JSNumber number)) {
                    return -1;
                }
                registers[input] = number.value();
            }
            double value = current.value();
            // The decoder keeps the bound distinct from every store. Arithmetic can read the counter,
            // so publish it to the registers while keeping the loop-carried values in JVM locals.
            double index = registers[counter];
            double bound = registers[limit];
            int count = 0;
            while (count < Interpreter.BACKWARD_JUMPS_PER_POLL && Interpreter.compare(comparison, index, bound)) {
                registers[counter] = index;
                if (method.position != 0) {
                    evaluate(registers, 0, method.position);
                }
                value += update.delta();
                registers[method.output] = value;
                registers[destination] = evaluateResult(registers, method.position);
                index += increment;
                count++;
            }
            if (count != 0) {
                if (JSObject.PROPERTY_LAYOUT.accessPrivateField(object, update.name(), JSNumber.of(value)) == null) {
                    return -1;
                }
                frame.locals[destination] = JSNumber.of(registers[destination]);
                frame.locals[counter] = JSNumber.of(index);
                virtualMachine.lastConstructorThisArg = object;
                virtualMachine.interruptCounter -= count * handlerCost;
            }
            return count;
        }

        /** Match the entire body before committing any write. The same template can have different private names. */
        private static Step resolve(JSBytecodeFunction function) {
            Bytecode body = function.getBytecode();
            int get = 2 + OpcodeCodes.SIZE_I32;
            int put = METHOD_BYTES - 2;
            if (body.getLength() != METHOD_BYTES || body.readOpcode(0) != OpcodeCodes.PUSH_THIS
                    || body.readOpcode(1) != OpcodeCodes.DUP || body.readOpcode(2) != OpcodeCodes.PUSH_CONST
                    || body.readOpcode(get) != Opcode.GET_PRIVATE_FIELD.getCode()
                    || body.readOpcode(get + 2) != OpcodeCodes.PUSH_CONST
                    || body.readOpcode(put) != Opcode.PUT_PRIVATE_FIELD.getCode()
                    || body.readOpcode(put + 1) != OpcodeCodes.RETURN) {
                return null;
            }
            int opcode = body.readOpcode(get + 1);
            int index = body.readI32(3);
            JSValue[] constants = body.getConstants();
            if ((opcode != OpcodeCodes.INC && opcode != OpcodeCodes.DEC) || index != body.readI32(get + 3) || index < 0
                    || index >= constants.length || !(constants[index] instanceof JSSymbol name)
                    || function.getClassPrivateSymbolRemap() == null) {
                return null;
            }
            JSSymbol mapped = function.getClassPrivateSymbolRemap().get(name);
            return new Step(mapped != null ? mapped : name, opcode == OpcodeCodes.INC ? 1 : -1);
        }

        private record Step(JSSymbol name, int delta) {
        }
    }

    /** A trailing bitwise OR with zero converts the stored value without a separate operation or temporary. */
    record Result(int register, boolean truncate) {
        double value(double[] registers) {
            double number = registers[register];
            return truncate ? Interpreter.int32(number) : number;
        }
    }

}
