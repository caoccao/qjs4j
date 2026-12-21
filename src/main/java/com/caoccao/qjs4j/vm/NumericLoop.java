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

import com.caoccao.qjs4j.builtins.array.ArrayPrototype;
import com.caoccao.qjs4j.builtins.collection.MapPrototype;
import com.caoccao.qjs4j.builtins.collection.SetPrototype;
import com.caoccao.qjs4j.builtins.date.DateConstructor;
import com.caoccao.qjs4j.builtins.number.MathObject;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.property.JSPropertyCache;
import com.caoccao.qjs4j.core.value.JSCatchOffset;
import com.caoccao.qjs4j.core.value.JSStackValue;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import java.util.Arrays;

/**
 * A decoded numeric loop. Each plan checks its guards before committing an iteration's visible writes. The first
 * registers are locals. Constants and intermediate results have their own registers, so a load is just an operand
 * index. Decoded operations are immutable. Working registers belong to the current invocation.
 */
abstract sealed class NumericLoop {
    final int destination;
    final Binary finalOperation;
    final int handlerCost;
    final double[] initial;
    final int[] inputs;
    final Binary[] operations;
    private final int prefixLength;
    final Result result;
    final int stackSpace;

    private NumericLoop(int destination, Result result, int stackSpace, int handlerCost, int[] inputs, double[] initial,
            Binary[] operations) {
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

    /**
     * Load an indexed method receiver or argument. A mask already produces an int, so forward it to the dense read
     * without storing a double and checking it for integrality again. An earlier operation can belong to another
     * operand on the stack, so only consume it when it produces the index register.
     */
    final JSValue evaluateElement(double[] registers, IndexedRead read, JSArray array) {
        int end = read.position;
        if (end != 0) {
            Binary last = operations[end - 1];
            if (last.output == read.index && last.opcode == OpcodeCodes.AND) {
                if (end > 1) {
                    evaluate(registers, 0, end - 1);
                }
                int index = Interpreter.int32(registers[last.left]) & Interpreter.int32(registers[last.right]);
                return index >= 0 ? array.getDenseElement(index) : null;
            }
            evaluate(registers, 0, end);
        }
        double key = registers[read.index];
        int index = (int) key;
        return index >= 0 && index == key ? array.getDenseElement(index) : null;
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
     * Execute at most one poll interval. Return the number of completed iterations, or -1 on a failed guard before any
     * visible change. The interpreter resumes at the loop header with the corresponding interrupt budget.
     */
    final int execute(StackFrame frame, int sp) {
        if (frame.stack().length - sp < stackSpace
                || frame.virtualMachine.interruptCounter <= handlerCost * Interpreter.BACKWARD_JUMPS_PER_POLL) {
            return 0;
        }
        return executeBatch(frame, sp);
    }

    abstract int executeBatch(StackFrame frame, int sp);

    private static JSNativeFunction arrayMethod(StackFrame frame, JSArray array, int atom) {
        JSPropertyCache field = frame.caches.findFieldReadCache(atom);
        return field != null && field.get(frame.virtualMachine.context, array) instanceof JSNativeFunction function
                ? function
                : null;
    }

    private static boolean matches(StackFrame frame, JSObject receiver, int atom, JSNativeCallback callback) {
        JSPropertyCache field = frame.caches.findFieldReadCache(atom);
        JSContext context = frame.virtualMachine.context;
        return field != null && field.get(context, receiver) instanceof JSNativeFunction function
                && function.canCallDirect(context, callback);
    }

    /** A negative operand names a capture. Resolve it in this closure, never in the shared template. */
    private static JSValue receiver(StackFrame frame, int source) {
        if (source >= 0) {
            return frame.locals[source];
        }
        int capture = ~source;
        if (frame.hasDynamicVarBindings() || capture >= frame.varRefs.length || frame.varRefs[capture] == null) {
            return null;
        }
        return frame.varRefs[capture].get();
    }

    /** Commit each push immediately. A failed dense append leaves that iteration for ordinary dispatch. */
    static final class Append extends NumericLoop {
        private final int comparison;
        private final Guard guard;
        private final int increment;
        private final int limit;
        private final UnaryMethod push;

        Append(int counter, int limit, int comparison, int increment, int stackSpace, int[] inputs, double[] initial,
                Binary[] operations, UnaryMethod push, Guard guard) {
            super(counter, new Result(push.input, false), stackSpace, push.callCost, inputs, initial, operations);
            this.comparison = comparison;
            this.guard = guard;
            this.increment = increment;
            this.limit = limit;
            this.push = push;
        }

        @Override
        int executeBatch(StackFrame frame, int sp) {
            if (!(receiver(frame, push.source) instanceof JSArray array)) {
                return -1;
            }
            JSNativeFunction method = arrayMethod(frame, array, push.atom);
            if (method == null) {
                return -1;
            }
            double[] registers = initial.clone();
            for (int input : inputs) {
                if (!(frame.locals[input] instanceof JSNumber number)) {
                    return -1;
                }
                registers[input] = number.value();
            }
            VirtualMachine vm = frame.virtualMachine;
            int count = 0;
            try {
                while (count < Interpreter.BACKWARD_JUMPS_PER_POLL
                        && Interpreter.compare(comparison, registers[destination], registers[limit])) {
                    int start = 0;
                    if (guard != null) {
                        evaluate(registers, 0, guard.position);
                        double test = registers[guard.input];
                        if ((test != 0 && !Double.isNaN(test)) != guard.truthy) {
                            break;
                        }
                        start = guard.position;
                    }
                    evaluate(registers, start, push.position);
                    // The native helper checks callback identity, realm, writable storage and interruption.
                    if (method.tryCallArrayPush(vm.context, array, JSNumber.of(registers[push.input])) == null) {
                        if (count == 0) {
                            return -1;
                        }
                        break;
                    }
                    registers[destination] += increment;
                    count++;
                }
            } catch (JSTerminationException e) {
                vm.interruptCounter -= handlerCost;
                throw e;
            } finally {
                if (count != 0) {
                    frame.locals[destination] = JSNumber.of(registers[destination]);
                    vm.interruptCounter -= count * handlerCost;
                }
            }
            return count;
        }
    }

    record Binary(int opcode, int left, int right, int output) {
        static void execute(Binary[] operations, double[] registers) {
            for (Binary operation : operations) {
                registers[operation.output] = operation.apply(registers[operation.left], registers[operation.right]);
            }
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
    }

    /** Target and numeric operands of a direct or forwarded call. A negative second operand denotes one argument. */
    record Call(int position, int base, int source, int first, int second, int output) {
    }

    /**
     * A single Date.now() supplies a numeric operand. Only the data-property lookups are invariant across the batch.
     * Read the clock at each call and keep the result unboxed until the local is published.
     */
    static final class Clock extends NumericLoop {
        // Let C2 profile native calls in the interpreter before batching them, as for unary Math calls.
        private static final int PROFILE_SAMPLES = 64;
        private final ClockRead clock;
        private final int comparison;
        private final int counter;
        private final int increment;
        private final int limit;
        private int profileSamples;

        Clock(int counter, int limit, int comparison, int increment, int destination, Result result, int stackSpace,
                int handlerCost, int[] inputs, double[] initial, Binary[] operations, ClockRead clock) {
            super(destination, result, stackSpace, handlerCost, inputs, initial, operations);
            this.counter = counter;
            this.limit = limit;
            this.comparison = comparison;
            this.increment = increment;
            this.clock = clock;
        }

        @Override
        int executeBatch(StackFrame frame, int sp) {
            if (profileSamples < PROFILE_SAMPLES) {
                profileSamples++;
                return 0;
            }
            if (!frame.resolvesFreeNamesGlobally() || frame.hasDynamicVarBindings()) {
                return -1;
            }
            VirtualMachine vm = frame.virtualMachine;
            JSValue receiver = frame.caches.getGlobalVariableCache(clock.global).get(vm.context);
            if (!(receiver instanceof JSObject object) || !matches(frame, object, clock.atom, DateConstructor.NOW)) {
                return -1;
            }
            double[] registers = initial.clone();
            for (int input : inputs) {
                if (!(frame.locals[input] instanceof JSNumber number)) {
                    return -1;
                }
                registers[input] = number.value();
            }
            int count = 0;
            try {
                while (count < Interpreter.BACKWARD_JUMPS_PER_POLL
                        && Interpreter.compare(comparison, registers[counter], registers[limit])) {
                    if (clock.position != 0) {
                        evaluate(registers, 0, clock.position);
                    }
                    vm.checkExecutionInterrupt();
                    registers[clock.output] = JSDate.dateNow();
                    // Keep plain timestamps out of the binary-operation profile of evaluateResult.
                    registers[destination] = clock.position == operations.length
                            ? result.value(registers)
                            : evaluateResult(registers, clock.position);
                    registers[counter] += increment;
                    count++;
                }
            } catch (JSTerminationException e) {
                // The interrupted iteration reached CALL_METHOD but did not store its result.
                vm.interruptCounter -= clock.callCost;
                throw e;
            } finally {
                if (count != 0) {
                    frame.locals[destination] = JSNumber.of(registers[destination]);
                    frame.locals[counter] = JSNumber.of(registers[counter]);
                    vm.interruptCounter -= count * handlerCost;
                }
            }
            return count;
        }
    }

    record ClockRead(int position, int global, int atom, int output, int callCost) {
    }

    /**
     * An indexed key controls a numeric local assignment. Dense reads, string or symbol keys and an ordinary chain
     * cannot call script, so a failed guard can leave the entire batch to the interpreter.
     */
    static final class ConditionalStore extends NumericLoop {
        // Let C2 profile ordinary dispatch before removing the indexed read and IN from the interpreter.
        // Sample at existing back-edge polls so individual property tests pay no profiling cost.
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
            VirtualMachine vm = frame.virtualMachine;
            int count = 0;
            while (count < Interpreter.BACKWARD_JUMPS_PER_POLL
                    && Interpreter.compare(comparison, registers[counter], registers[limit])) {
                evaluate(registers, 0, read.position);
                double index = registers[read.index];
                int i = (int) index;
                JSValue key = i >= 0 && i == index ? keys.getDenseElement(i) : null;
                if (!(key instanceof JSString || key instanceof JSSymbol)) {
                    return -1;
                }
                if (object.hasComputedProperty(vm.context, key) == membership.present) {
                    registers[destination] = evaluateResult(registers, read.position);
                }
                registers[counter] += increment;
                count++;
            }
            if (count != 0) {
                frame.locals[destination] = JSNumber.of(registers[destination]);
                frame.locals[counter] = JSNumber.of(registers[counter]);
                vm.interruptCounter -= count * handlerCost;
            }
            return count;
        }

    }

    /** A miss on a speculative indexed read discards the private registers for the entire batch. */
    static final class Counted extends NumericLoop {
        private final int comparison;
        private final int counter;
        private final int increment;
        private final int limit;
        private final IndexedRead read;
        private final boolean reduction;

        Counted(int counter, int limit, int comparison, int increment, int destination, Result result, int stackSpace,
                int handlerCost, int[] inputs, double[] initial, Binary[] operations, IndexedRead read) {
            super(destination, result, stackSpace, handlerCost, inputs, initial, operations);
            this.counter = counter;
            this.limit = limit;
            this.comparison = comparison;
            this.increment = increment;
            this.read = read;
            reduction = read == null && operations.length == 1 && finalOperation != null
                    && finalOperation.left == destination && finalOperation.right == counter;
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
            } else {
                count = 0;
                while (count < Interpreter.BACKWARD_JUMPS_PER_POLL
                        && Interpreter.compare(comparison, registers[counter], registers[limit])) {
                    int start = 0;
                    if (read != null) {
                        evaluate(registers, 0, read.position);
                        if (!read.load(frame.virtualMachine.context, array, registers, field, bindings, values)) {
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
    static sealed class DirectCall extends NumericLoop {
        final Call call;
        private final int comparison;
        private final int counter;
        private final int increment;
        private final int limit;
        private Link link;

        DirectCall(int counter, int limit, int comparison, int increment, int destination, Result result,
                int stackSpace, int handlerCost, int[] inputs, double[] initial, Binary[] operations, Call call) {
            super(destination, result, stackSpace, handlerCost, inputs, initial, operations);
            this.counter = counter;
            this.limit = limit;
            this.comparison = comparison;
            this.increment = increment;
            this.call = call;
        }

        @Override
        int executeBatch(StackFrame frame, int sp) {
            VirtualMachine vm = frame.virtualMachine;
            if (!(receiver(frame, call.source) instanceof JSBytecodeFunction function)) {
                return -1;
            }
            Counted loop = link(frame, function);
            if (loop == null) {
                return -1;
            }
            int count = loop.execute(frame, sp);
            if (count > 0) {
                vm.lastConstructorThisArg = function.getCallReceiver(vm.context, JSUndefined.INSTANCE);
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
            for (Binary op : callee.operations()) {
                body[next++] = new Binary(op.opcode, slot(callee, op.left), slot(callee, op.right),
                        initial.length + op.output);
            }
            // The result may be a parameter, even when the callee has no arithmetic of its own.
            int value = slot(callee, callee.left());
            for (int i = call.position; i < operations.length; i++) {
                Binary op = operations[i];
                body[next++] = new Binary(op.opcode, op.left == call.output ? value : op.left,
                        op.right == call.output ? value : op.right, op.output);
            }
            Result output = result.register == call.output ? new Result(value, result.truncate) : result;
            // The callee reuses the call operands, leaving earlier caller temporaries below its stack base.
            int space = Math.max(stackSpace, call.base + callee.stackSpace());
            return new Counted(counter, limit, comparison, increment, destination, output, space,
                    handlerCost + callee.charge(), inputs, constants, body, null);
        }

        final Counted link(StackFrame frame, JSBytecodeFunction function) {
            VirtualMachine vm = frame.virtualMachine;
            // Avoid touching another realm's caches. canCall checks callability once we know the parameter count.
            JSContext home = function.getHomeContext();
            if (home != null && home != vm.context) {
                return null;
            }
            NumericCallback.Plan callee = function.getTemplate().caches.getNumericCallback();
            if (callee == null || callee.comparison() >= 0 || callee.parameters() == 2 && call.second < 0
                    || !NumericCallback.canCall(vm.context, function, callee.parameters())
                    || frame.getFrameDepth() >= vm.context.getMaxCallDepth() || vm.context.hasPendingException()) {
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
    record FieldReduction(int atom, Binary operation, boolean truncate, int charge) {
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
        private final UnaryMethod method;
        private int profileSamples;

        FieldUpdate(int counter, int limit, int comparison, int increment, int stackSpace, int[] inputs,
                double[] initial, Binary[] operations, UnaryMethod method) {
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
            if (profileSamples < PROFILE_SAMPLES) {
                profileSamples++;
                return 0;
            }
            VirtualMachine vm = frame.virtualMachine;
            JSPropertyCache methods = frame.caches.findFieldReadCache(method.atom);
            if (methods == null || !(receiver(frame, method.source) instanceof JSObject object)
                    || object.getClass() != JSObject.class || vm.pendingException != null
                    || vm.context.hasPendingException() || frame.getFrameDepth() >= vm.context.getMaxCallDepth()
                    || !(methods.get(vm.context, object) instanceof JSBytecodeFunction function) || function.isArrow()
                    || !NumericCallback.canCall(vm.context, function, 1)) {
                return -1;
            }
            FunctionCaches caches = function.getTemplate().caches;
            FieldReduction update = caches.getFieldReduction();
            if (update == null) {
                return -1;
            }
            int cost = handlerCost + update.charge;
            if (vm.interruptCounter <= cost * Interpreter.BACKWARD_JUMPS_PER_POLL) {
                return 0;
            }
            JSPropertyCache read = caches.findFieldReadCache(update.atom);
            JSPropertyCache write = caches.findFieldWriteCache(update.atom);
            if (read == null || write == null || !object.hasOwnProperty(caches.getPropertyKey(update.atom))
                    || !(read.get(vm.context, object) instanceof JSNumber current)) {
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
                vm.lastConstructorThisArg = object;
                vm.interruptCounter -= count * cost;
            }
            return count;
        }
    }

    /**
     * The record keeps the next method captured by GetIterator. Only intrinsic array and generator steps can supply
     * numbers directly. Once consumed, the decoded arithmetic cannot fail, so a later miss commits the completed prefix
     * and leaves the first unconsumed element for the handler.
     */
    static final class ForOf extends NumericLoop {
        // Count initial polls only on the generator path. Batching too early leaves C2 with a poor profile for
        // ordinary next() calls. An array at the same for-of site can specialize immediately.
        private static final int GENERATOR_PROFILE_SAMPLES = 512;
        final int element;
        private int generatorProfileSamples;

        ForOf(int element, int destination, Result result, int stackSpace, int handlerCost, int[] inputs,
                double[] initial, Binary[] operations) {
            super(destination, result, stackSpace, handlerCost, inputs, initial, operations);
            this.element = element;
        }

        private int consumeGenerator(StackFrame frame, int sp, JSStackValue[] stack) {
            VirtualMachine vm = frame.virtualMachine;
            if (sp < frame.frameStackBase + 3 || stack[sp - 1] != JSCatchOffset.ITERATOR_CLOSE_MARKER
                    || !(stack[sp - 3] instanceof JSGenerator generator) || generator.getContext() != vm.context
                    || !(stack[sp - 2] instanceof JSValue next) || !vm.context.isGeneratorNextIntrinsic(next)
                    || vm.pendingException != null || vm.context.hasPendingException()) {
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
                    operations, call);
            this.forward = forward;
        }

        @Override
        int executeBatch(StackFrame frame, int sp) {
            VirtualMachine vm = frame.virtualMachine;
            JSPropertyCache field = frame.caches.findFieldReadCache(forward.atom);
            if (field == null || !(receiver(frame, call.source) instanceof JSBytecodeFunction target)
                    || !vm.context.isFunctionCallIntrinsic(field.get(vm.context, target))) {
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
                    || vm.interruptCounter <= loop.handlerCost * Interpreter.BACKWARD_JUMPS_PER_POLL) {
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
            VirtualMachine vm = frame.virtualMachine;
            int count = 0;
            try {
                while (count < Interpreter.BACKWARD_JUMPS_PER_POLL
                        && Interpreter.compare(loop.comparison, registers[loop.counter], registers[loop.limit])) {
                    vm.checkExecutionInterrupt();
                    registers[destination] = loop.evaluateResult(registers, 0);
                    registers[loop.counter] += loop.increment;
                    count++;
                }
            } catch (JSTerminationException e) {
                // The handler was entered, but the target did not run for this iteration.
                vm.interruptCounter -= forward.callCost;
                throw e;
            } finally {
                if (count != 0) {
                    frame.locals[destination] = JSNumber.of(registers[destination]);
                    frame.locals[loop.counter] = JSNumber.of(registers[loop.counter]);
                    vm.lastConstructorThisArg = target.getCallReceiver(vm.context, thisArg);
                    vm.interruptCounter -= count * loop.handlerCost;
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
                if (!(receiver instanceof JSProxy p) || p.isRevoked() || p.getContext() != context
                        || !(p.getTarget() instanceof JSObject target)) {
                    return null;
                }
                function = callee.value(p.getHandler());
                source = target;
            } else {
                function = callee.getter(receiver);
                source = receiver;
            }
            if (!(function instanceof JSBytecodeFunction f) || f.getTemplate() != template || f.isArrow()
                    || !NumericCallback.canCall(context, f, proxy ? 2 : 0)) {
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
            VirtualMachine vm = frame.virtualMachine;
            JSArray array = read.array(frame);
            if (array == null || vm.pendingException != null || vm.context.hasPendingException()
                    || frame.getFrameDepth() >= vm.context.getMaxCallDepth()) {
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
            evaluate(registers, 0, read.position);
            JSObject object = read.object(array, registers);
            if (object == null) {
                return -1;
            }
            ForwardedRead link = ForwardedRead.link(vm.context, object, frame.caches.getPropertyKey(read.atom));
            if (link == null) {
                return -1;
            }
            int cost = handlerCost + link.charge;
            if (frame.stack().length - sp < stackSpace + (link.proxy ? 2 : 1)
                    || vm.interruptCounter <= cost * Interpreter.BACKWARD_JUMPS_PER_POLL) {
                return 0;
            }
            int count = 0;
            while (true) {
                JSNumber value = link.load(vm.context, object);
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
                evaluate(registers, 0, read.position);
                object = read.object(array, registers);
                if (object == null) {
                    return -1;
                }
            }
            frame.locals[destination] = JSNumber.of(registers[destination]);
            frame.locals[loop.counter] = JSNumber.of(registers[loop.counter]);
            cache.recordGetMisses(vm.context, count);
            vm.lastConstructorThisArg = link.proxy ? ((JSProxy) object).getHandler() : object;
            vm.interruptCounter -= count * cost;
            return count;
        }
    }

    /** Continue the batch only if this numeric branch skips the unoptimized block. */
    record Guard(int position, int input, boolean truthy) {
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
                evaluate(registers, 0, operations.length);
                JSObject object = read.object(array, registers);
                if (object == null || !field.put(object,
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
            VirtualMachine vm = frame.virtualMachine;
            JSArray array = read.array(frame);
            if (array == null || vm.pendingException != null || vm.context.hasPendingException()
                    || frame.getFrameDepth() >= vm.context.getMaxCallDepth()) {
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
            if (vm.interruptCounter <= callee.cost * Interpreter.BACKWARD_JUMPS_PER_POLL) {
                return 0;
            }
            int count = 0;
            while (true) {
                JSNumber number = callee.invoke(vm.context, object);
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
            vm.lastConstructorThisArg = object;
            vm.interruptCounter -= count * callee.cost;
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
                if (!(value instanceof JSNumber x)) {
                    return null;
                }
                if (right == null) {
                    return x;
                }
                return right.get(context, object) instanceof JSNumber y
                        ? Interpreter.binaryNumber(operator, x.value(), y.value())
                        : null;
            }
        }
    }

    /** A local or captured array, optionally followed by a cached field read or a group of named bindings. */
    record IndexedRead(int position, int source, int index, int output, int atom, int bindingPc, int[] targets) {
        JSArray array(StackFrame frame) {
            JSValue value = receiver(frame, source);
            return value instanceof JSArray array ? array : null;
        }

        boolean load(JSContext context, JSArray array, double[] registers, JSPropertyCache field,
                JSPropertyCache.Bindings bindings, JSValue[] values) {
            double key = registers[index];
            int i = (int) key;
            if (i < 0 || i != key) {
                return false;
            }
            JSValue value = array.getDenseElement(i);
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

        JSObject object(JSArray array, double[] registers) {
            double key = registers[index];
            int i = (int) key;
            return i >= 0 && i == key && array.getDenseElement(i) instanceof JSObject object ? object : null;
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

        IndexedWrite(int counter, int limit, int comparison, int increment, int source, int index, int value,
                int stackSpace, int handlerCost, int[] inputs, double[] initial, Binary[] operations) {
            super(counter, new Result(value, false), stackSpace, handlerCost, inputs, initial, operations);
            this.limit = limit;
            this.comparison = comparison;
            this.increment = increment;
            this.source = source;
            this.index = index;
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
            // The counter is the only local updated by this loop. Both the index and value can be expressions.
            int counter = destination;
            int count = 0;
            while (count < Interpreter.BACKWARD_JUMPS_PER_POLL
                    && Interpreter.compare(comparison, registers[counter], registers[limit])) {
                evaluate(registers, 0, operations.length);
                double key = registers[index];
                int slot = (int) key;
                if (slot != key || !array.setDenseNumber(slot, registers[result.register])) {
                    if (count == 0) {
                        return -1;
                    }
                    break;
                }
                registers[counter] += increment;
                count++;
            }
            if (count != 0) {
                frame.locals[counter] = JSNumber.of(registers[counter]);
                frame.virtualMachine.interruptCounter -= count * handlerCost;
            }
            return count;
        }
    }

    /**
     * A dense array supplies keys to the intrinsic Map.get. No script can change the method or the keys between polls.
     * A missing or non-numeric result leaves that iteration to the interpreter, including any coercion.
     */
    static final class MapLookup extends NumericLoop {
        private final int comparison;
        private final int counter;
        private final int increment;
        private final IndexedRead keys;
        private final int limit;
        private final MethodRead read;

        MapLookup(int counter, int limit, int comparison, int increment, int destination, Result result, int stackSpace,
                int handlerCost, int[] inputs, double[] initial, Binary[] operations, IndexedRead keys,
                MethodRead read) {
            super(destination, result, stackSpace, handlerCost, inputs, initial, operations);
            this.counter = counter;
            this.limit = limit;
            this.comparison = comparison;
            this.increment = increment;
            this.keys = keys;
            this.read = read;
        }

        @Override
        int executeBatch(StackFrame frame, int sp) {
            VirtualMachine vm = frame.virtualMachine;
            JSPropertyCache field = frame.caches.findFieldReadCache(read.atom);
            JSArray array = keys.array(frame);
            if (array == null || field == null || !(receiver(frame, read.source) instanceof JSMap map)
                    || !(field.get(vm.context, map) instanceof JSNativeFunction function)
                    || !function.canCallDirect(vm.context, MapPrototype.GET)) {
                return -1;
            }
            double[] registers = initial.clone();
            for (int input : inputs) {
                if (!(frame.locals[input] instanceof JSNumber number)) {
                    return -1;
                }
                registers[input] = number.value();
            }
            int count = 0;
            try {
                while (count < Interpreter.BACKWARD_JUMPS_PER_POLL
                        && Interpreter.compare(comparison, registers[counter], registers[limit])) {
                    JSNumber value = lookup(vm, map, evaluateElement(registers, keys, array));
                    if (value == null) {
                        return count == 0 ? -1 : count;
                    }
                    registers[read.output] = value.value();
                    registers[destination] = evaluateResult(registers, keys.position);
                    registers[counter] += increment;
                    count++;
                }
            } catch (JSTerminationException e) {
                vm.interruptCounter -= read.callCost;
                throw e;
            } finally {
                if (count != 0) {
                    publish(frame, registers, count);
                }
            }
            return count;
        }

        private void publish(StackFrame frame, double[] registers, int count) {
            frame.locals[destination] = JSNumber.of(registers[destination]);
            frame.locals[counter] = JSNumber.of(registers[counter]);
            frame.virtualMachine.interruptCounter -= count * handlerCost;
        }

        private static JSNumber lookup(VirtualMachine vm, JSMap map, JSValue key) {
            // A host-supplied BigInteger can re-enter the VM through hashCode or equals.
            if (key == null || key instanceof JSBigInt) {
                return null;
            }
            vm.checkExecutionInterrupt();
            return map.mapGet(key) instanceof JSNumber number ? number : null;
        }
    }

    /**
     * A numeric Map.set followed by an expression using Map.get on the same receiver. Guard both methods once per
     * batch. The table can grow or change on each write, but neither intrinsic changes the receiver's properties.
     */
    static final class MapUpdate extends NumericLoop {
        private final int comparison;
        private final int counter;
        private final int increment;
        private final int limit;
        private final MethodRead read;
        private final MapWrite write;

        MapUpdate(int counter, int limit, int comparison, int increment, int destination, Result result, int stackSpace,
                int handlerCost, int[] inputs, double[] initial, Binary[] operations, MapWrite write, MethodRead read) {
            super(destination, result, stackSpace, handlerCost, inputs, initial, operations);
            this.counter = counter;
            this.limit = limit;
            this.comparison = comparison;
            this.increment = increment;
            this.write = write;
            this.read = read;
        }

        @Override
        int executeBatch(StackFrame frame, int sp) {
            if (!(receiver(frame, write.source) instanceof JSMap map)
                    || !matches(frame, map, write.atom, MapPrototype.SET)
                    || !matches(frame, map, read.atom, MapPrototype.GET)) {
                return -1;
            }
            double[] registers = initial.clone();
            for (int input : inputs) {
                if (!(frame.locals[input] instanceof JSNumber number)) {
                    return -1;
                }
                registers[input] = number.value();
            }
            int count = 0;
            try {
                while (count < Interpreter.BACKWARD_JUMPS_PER_POLL
                        && Interpreter.compare(comparison, registers[counter], registers[limit])) {
                    evaluate(registers, 0, read.position);
                    JSNumber key = JSNumber.of(registers[write.key]);
                    JSNumber value = JSNumber.of(registers[write.value]);
                    JSNumber index = JSNumber.of(registers[read.index]);
                    // Numeric keys cannot run script. Forward the write for equal keys, otherwise probe before
                    // committing it so a miss or coercion leaves the whole iteration to the interpreter.
                    JSValue found = JSTypeConversions.sameValueZero(key, index) ? value : map.mapGet(index);
                    if (!(found instanceof JSNumber number)) {
                        return count == 0 ? -1 : count;
                    }
                    update(frame.virtualMachine, map, key, value);
                    registers[read.output] = number.value();
                    registers[destination] = evaluateResult(registers, read.position);
                    registers[counter] += increment;
                    count++;
                }
            } finally {
                if (count != 0) {
                    publish(frame, registers, count);
                }
            }
            return count;
        }

        private void publish(StackFrame frame, double[] registers, int count) {
            frame.locals[destination] = JSNumber.of(registers[destination]);
            frame.locals[counter] = JSNumber.of(registers[counter]);
            frame.virtualMachine.interruptCounter -= count * handlerCost;
        }

        private void update(VirtualMachine vm, JSMap map, JSNumber key, JSNumber value) {
            int cost = write.callCost;
            try {
                vm.checkExecutionInterrupt();
                map.mapSet(key, value);
                // An interrupt at the second native entry must observe the write and the old accumulator.
                cost = read.callCost;
                vm.checkExecutionInterrupt();
            } catch (JSTerminationException e) {
                vm.interruptCounter -= cost;
                throw e;
            }
        }
    }

    record MapWrite(int source, int atom, int key, int value, int callCost) {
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

    /** A negative index denotes a call without arguments. */
    record MethodRead(int position, int source, int atom, int index, int output, int callCost) {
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
        private final MethodRead method;
        private int profileSamples;

        PrivateUpdate(int counter, int limit, int comparison, int increment, int destination, Result result,
                int stackSpace, int handlerCost, int[] inputs, double[] initial, Binary[] operations,
                MethodRead method) {
            super(destination, result, stackSpace, handlerCost + METHOD_CHARGE, inputs, initial, operations);
            this.counter = counter;
            this.limit = limit;
            this.comparison = comparison;
            this.increment = increment;
            this.method = method;
        }

        @Override
        int executeBatch(StackFrame frame, int sp) {
            if (profileSamples < PROFILE_SAMPLES) {
                profileSamples++;
                return 0;
            }
            VirtualMachine vm = frame.virtualMachine;
            JSPropertyCache methods = frame.caches.findFieldReadCache(method.atom);
            if (methods == null || !(receiver(frame, method.source) instanceof JSObject object)
                    || object.getClass() != JSObject.class || vm.pendingException != null
                    || vm.context.hasPendingException() || frame.getFrameDepth() >= vm.context.getMaxCallDepth()
                    || !(methods.get(vm.context, object) instanceof JSBytecodeFunction function) || function.isArrow()
                    || !NumericCallback.canCall(vm.context, function, 0)) {
                return -1;
            }
            Step update = resolve(function);
            if (update == null || !(JSObject.PROPERTY_LAYOUT.accessPrivateField(object, update.name(),
                    null) instanceof JSNumber current)) {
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
                    && Interpreter.compare(comparison, registers[counter], registers[limit])) {
                if (method.position != 0) {
                    evaluate(registers, 0, method.position);
                }
                value += update.delta();
                registers[method.output] = value;
                registers[destination] = evaluateResult(registers, method.position);
                registers[counter] += increment;
                count++;
            }
            if (count != 0) {
                if (JSObject.PROPERTY_LAYOUT.accessPrivateField(object, update.name(), JSNumber.of(value)) == null) {
                    return -1;
                }
                frame.locals[destination] = JSNumber.of(registers[destination]);
                frame.locals[counter] = JSNumber.of(registers[counter]);
                vm.lastConstructorThisArg = object;
                vm.interruptCounter -= count * handlerCost;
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
            int op = body.readOpcode(get + 1);
            int index = body.readI32(3);
            JSValue[] constants = body.getConstants();
            if ((op != OpcodeCodes.INC && op != OpcodeCodes.DEC) || index != body.readI32(get + 3) || index < 0
                    || index >= constants.length || !(constants[index] instanceof JSSymbol name)
                    || function.getClassPrivateSymbolRemap() == null) {
                return null;
            }
            JSSymbol mapped = function.getClassPrivateSymbolRemap().get(name);
            return new Step(mapped != null ? mapped : name, op == OpcodeCodes.INC ? 1 : -1);
        }

        private record Step(JSSymbol name, int delta) {
        }
    }

    /**
     * Forward a numeric push to the matching pop. Both lookups must be cached data properties, which exclude indices
     * and length. Only numeric expressions run between the calls, so the temporary element is observable only if the
     * host stops execution at the second native entry.
     */
    static final class PushPop extends NumericLoop {
        private final int comparison;
        private final int counter;
        private final int increment;
        private final int limit;
        private final int popAtom;
        private final int popCost;
        private final UnaryMethod push;

        PushPop(int counter, int limit, int comparison, int increment, int destination, Result result, int stackSpace,
                int handlerCost, int[] inputs, double[] initial, Binary[] operations, UnaryMethod push, int popAtom,
                int popCost) {
            super(destination, result, stackSpace, handlerCost, inputs, initial, operations);
            this.counter = counter;
            this.limit = limit;
            this.comparison = comparison;
            this.increment = increment;
            this.push = push;
            this.popAtom = popAtom;
            this.popCost = popCost;
        }

        void checkPop(VirtualMachine vm, JSArray array, double value) {
            try {
                vm.checkExecutionInterrupt();
            } catch (JSTerminationException e) {
                // Push has completed. Publish its write before unwinding the interrupted pop.
                vm.interruptCounter -= popCost;
                array.pushDenseAndGetLength(new JSValue[]{JSNumber.of(value)});
                throw e;
            }
        }

        // Keep guards and execution together. Inlining this entire batch into Interpreter.run can exhaust
        // C2's inlining budget for the remaining opcodes when this is the first loop to warm up.
        @Override
        int executeBatch(StackFrame frame, int sp) {
            if (!(receiver(frame, push.source) instanceof JSArray array) || !array.hasSpareDenseSlot()
                    || !matches(frame, array, push.atom, ArrayPrototype.PUSH)
                    || !matches(frame, array, popAtom, ArrayPrototype.POP)) {
                return -1;
            }
            double[] registers = initial.clone();
            for (int input : inputs) {
                if (!(frame.locals[input] instanceof JSNumber number)) {
                    return -1;
                }
                registers[input] = number.value();
            }
            VirtualMachine vm = frame.virtualMachine;
            int count = 0;
            try {
                while (count < Interpreter.BACKWARD_JUMPS_PER_POLL
                        && Interpreter.compare(comparison, registers[counter], registers[limit])) {
                    if (push.position != 0) {
                        evaluate(registers, 0, push.position);
                    }
                    // Numeric storage canonicalizes NaN, whereas reference storage preserves its payload.
                    double value = registers[push.input];
                    if (Double.isNaN(value)) {
                        if (count == 0) {
                            return -1;
                        }
                        break;
                    }
                    push.checkEntry(vm);
                    checkPop(vm, array, value);
                    registers[destination] = push.position == operations.length
                            ? result.value(registers)
                            : evaluateResult(registers, push.position);
                    registers[counter] += increment;
                    count++;
                }
            } finally {
                if (count != 0) {
                    publish(frame, registers, count);
                }
            }
            return count;
        }

        // Keep the writeback out of the copies of the finally block that javac emits at each exit.
        private void publish(StackFrame frame, double[] registers, int count) {
            frame.locals[destination] = JSNumber.of(registers[destination]);
            frame.locals[counter] = JSNumber.of(registers[counter]);
            frame.virtualMachine.interruptCounter -= count * handlerCost;
        }

        private static boolean matches(StackFrame frame, JSArray array, int atom, JSNativeCallback callback) {
            JSNativeFunction function = arrayMethod(frame, array, atom);
            return function != null && function.canCallDirect(frame.virtualMachine.context, callback);
        }
    }

    /** A trailing bitwise OR with zero converts the stored value without a separate operation or temporary. */
    record Result(int register, boolean truncate) {
        double value(double[] registers) {
            double number = registers[register];
            return truncate ? Interpreter.int32(number) : number;
        }
    }

    /**
     * A numeric Set.add followed by a Set.has guarding a local store. Neither intrinsic runs script, so the two cached
     * methods stay valid across table growth. Probe the live table after each write, including duplicates.
     */
    static final class SetUpdate extends NumericLoop {
        private final UnaryMethod add;
        private final int comparison;
        private final int counter;
        private final UnaryMethod has;
        private final int increment;
        private final int limit;
        private final boolean present;

        SetUpdate(int counter, int limit, int comparison, int increment, int destination, Result result, int stackSpace,
                int handlerCost, int[] inputs, double[] initial, Binary[] operations, UnaryMethod add, UnaryMethod has,
                boolean present) {
            super(destination, result, stackSpace, handlerCost, inputs, initial, operations);
            this.counter = counter;
            this.limit = limit;
            this.comparison = comparison;
            this.increment = increment;
            this.add = add;
            this.has = has;
            this.present = present;
        }

        @Override
        int executeBatch(StackFrame frame, int sp) {
            if (!(receiver(frame, add.source) instanceof JSSet set) || !matches(frame, set, add.atom, SetPrototype.ADD)
                    || !matches(frame, set, has.atom, SetPrototype.HAS)) {
                return -1;
            }
            double[] registers = initial.clone();
            for (int input : inputs) {
                if (!(frame.locals[input] instanceof JSNumber number)) {
                    return -1;
                }
                registers[input] = number.value();
            }
            VirtualMachine vm = frame.virtualMachine;
            int count = 0;
            try {
                while (count < Interpreter.BACKWARD_JUMPS_PER_POLL
                        && Interpreter.compare(comparison, registers[counter], registers[limit])) {
                    evaluate(registers, 0, has.position);
                    add.checkEntry(vm);
                    set.setAdd(JSNumber.of(registers[add.input]));
                    has.checkEntry(vm);
                    if (set.setHas(JSNumber.of(registers[has.input])) == present) {
                        registers[destination] = evaluateResult(registers, has.position);
                    }
                    registers[counter] += increment;
                    count++;
                }
            } finally {
                // A stop at has observes this iteration's addition but only earlier local stores.
                if (count != 0) {
                    frame.locals[destination] = JSNumber.of(registers[destination]);
                    frame.locals[counter] = JSNumber.of(registers[counter]);
                    vm.interruptCounter -= count * handlerCost;
                }
            }
            return count;
        }
    }

    /**
     * A primitive string and its cached data property cannot change between calls in straight-line numeric code.
     * Resolve both on every batch so neither the receiver nor the intrinsic is retained in the plan.
     */
    static final class StringIndex extends NumericLoop {
        private final int comparison;
        private final int counter;
        private final int increment;
        private final int limit;
        private final MethodRead read;

        StringIndex(int counter, int limit, int comparison, int increment, int destination, Result result,
                int stackSpace, int handlerCost, int[] inputs, double[] initial, Binary[] operations, MethodRead read) {
            super(destination, result, stackSpace, handlerCost, inputs, initial, operations);
            this.counter = counter;
            this.limit = limit;
            this.comparison = comparison;
            this.increment = increment;
            this.read = read;
        }

        @Override
        int executeBatch(StackFrame frame, int sp) {
            VirtualMachine vm = frame.virtualMachine;
            JSPropertyCache field = frame.caches.findFieldReadCache(read.atom);
            if (field == null || !(receiver(frame, read.source) instanceof JSString string)
                    || !(field.get(vm.context, string) instanceof JSNativeFunction function)
                    || !function.isCharCodeAt(vm.context)) {
                return -1;
            }
            double[] registers = initial.clone();
            for (int input : inputs) {
                if (!(frame.locals[input] instanceof JSNumber number)) {
                    return -1;
                }
                registers[input] = number.value();
            }
            String text = null;
            int count = 0;
            try {
                while (count < Interpreter.BACKWARD_JUMPS_PER_POLL
                        && Interpreter.compare(comparison, registers[counter], registers[limit])) {
                    evaluate(registers, 0, read.position);
                    // The native entry checks the deadline and host interrupt on every call.
                    vm.checkExecutionInterrupt();
                    if (text == null) {
                        text = string.value();
                    }
                    // Truncate toward zero, map NaN to zero and leave saturated indices out of range.
                    int index = (int) registers[read.index];
                    registers[read.output] = index >= 0 && index < text.length() ? text.charAt(index) : Double.NaN;
                    registers[destination] = evaluateResult(registers, read.position);
                    registers[counter] += increment;
                    count++;
                }
            } catch (JSTerminationException e) {
                // The current iteration has dispatched the call but has not reached the local store.
                vm.interruptCounter -= read.callCost;
                throw e;
            } finally {
                // An interrupt can leave the completed prefix visible through escaped local bindings.
                if (count != 0) {
                    frame.locals[destination] = JSNumber.of(registers[destination]);
                    frame.locals[counter] = JSNumber.of(registers[counter]);
                    vm.interruptCounter -= count * handlerCost;
                }
            }
            return count;
        }
    }

    /**
     * Resolve each global and method through its live data-property cache once per batch. Only pure, same-realm numeric
     * callbacks can run here, so no lookup can change between calls. Keep the resolved targets off the shared plan.
     */
    static final class Unary extends NumericLoop {
        // Let C2 profile ordinary calls before batching changes the interpreter's operand profiles.
        private static final int PROFILE_SAMPLES = 64;
        private final UnaryCall[] calls;
        private final int comparison;
        private final int counter;
        private final int increment;
        private final int limit;
        private int profileSamples;

        Unary(int counter, int limit, int comparison, int increment, int destination, Result result, int stackSpace,
                int handlerCost, int[] inputs, double[] initial, Binary[] operations, UnaryCall[] calls) {
            super(destination, result, stackSpace, handlerCost, inputs, initial, operations);
            this.counter = counter;
            this.limit = limit;
            this.comparison = comparison;
            this.increment = increment;
            this.calls = calls;
        }

        @Override
        int executeBatch(StackFrame frame, int sp) {
            if (profileSamples < PROFILE_SAMPLES) {
                profileSamples++;
                return 0;
            }
            if (!frame.resolvesFreeNamesGlobally() || frame.hasDynamicVarBindings()) {
                return -1;
            }
            VirtualMachine vm = frame.virtualMachine;
            // A user-defined method can miss on every retry. Check the first target before allocating any buffers.
            MathObject.Unary first = calls[0].resolve(frame.caches, vm.context);
            if (first == null) {
                return -1;
            }
            MathObject.Unary[] targets = new MathObject.Unary[calls.length];
            targets[0] = first;
            for (int i = 1; i < calls.length; i++) {
                targets[i] = calls[i].resolve(frame.caches, vm.context);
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
            int count = 0;
            int index = 0;
            try {
                while (count < Interpreter.BACKWARD_JUMPS_PER_POLL
                        && Interpreter.compare(comparison, registers[counter], registers[limit])) {
                    int position = 0;
                    for (index = 0; index < calls.length; index++) {
                        UnaryCall call = calls[index];
                        if (position < call.position) {
                            evaluate(registers, position, call.position);
                            position = call.position;
                        }
                        vm.checkExecutionInterrupt();
                        registers[call.output] = targets[index].applyAsDouble(registers[call.input]);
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
                vm.interruptCounter -= calls[index].callCost;
                throw e;
            } finally {
                if (count != 0) {
                    frame.locals[destination] = JSNumber.of(registers[destination]);
                    frame.locals[counter] = JSNumber.of(registers[counter]);
                    vm.interruptCounter -= count * handlerCost;
                }
            }
            return count;
        }
    }

    record UnaryCall(int position, int global, int atom, int input, int output, int callCost) {
        private MathObject.Unary resolve(FunctionCaches caches, JSContext context) {
            JSPropertyCache field = caches.findFieldReadCache(atom);
            if (field == null) {
                return null;
            }
            JSValue receiver = caches.getGlobalVariableCache(global).get(context);
            return receiver != null && field.get(context, receiver) instanceof JSNativeFunction function
                    ? function.getUnaryNumberOperation(context)
                    : null;
        }
    }

    record UnaryMethod(int position, int source, int atom, int input, int callCost) {
        private void checkEntry(VirtualMachine vm) {
            try {
                vm.checkExecutionInterrupt();
            } catch (JSTerminationException e) {
                vm.interruptCounter -= callCost;
                throw e;
            }
        }
    }
}
