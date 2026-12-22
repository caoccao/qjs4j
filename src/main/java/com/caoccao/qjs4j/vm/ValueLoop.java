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

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.property.JSPropertyCache;
import com.caoccao.qjs4j.exceptions.JSTerminationException;

/**
 * A counted loop over a straight-line body that mixes numbers with other values. Every value the body computes has its
 * own register. A number that feeds arithmetic stays unboxed in {@code numbers}. A value that a call, a property read
 * or a binding needs is a reference in {@code values}. The decoder decides which of the two each register keeps, so a
 * block-scoped binding or an intermediate string costs no operand stack traffic.
 * <p>
 * Each step is pure: it runs no script and has no visible effect. A failed guard drops the registers of the unfinished
 * iteration and publishes the ones before it. The interpreter then repeats that iteration from the loop header, where
 * it runs any conversion, getter or exception in the ordinary way.
 * <p>
 * A {@code try} block adds no step, because a step that would throw fails its guard instead. A body with conditions
 * runs in a {@link BranchingValueLoop}. The steps of each class have a loop of their own, so C2 compiles this one for
 * bodies that always run from the first step to the last.
 * <p>
 * The closures of a function share the plan. It holds no object of the running script.
 */
class ValueLoop {
    static final int ADD = 0;
    static final int AND = 1;
    static final int BOX = 2;
    static final int CALL = 3;
    static final int COMPUTED = 4;
    static final int DIV = 5;
    static final int ELEMENT = 6;
    static final int FIELD = 7;
    static final int INT32 = 8;
    static final int LENGTH = 9;
    /** Completed iterations that pay for loading the registers and for the one that failed. */
    static final int MIN_PROGRESS = 32;
    static final int MOD = 10;
    static final int MUL = 11;
    static final int OR = 12;
    /** Intervals to leave to ordinary dispatch, which can teach a property cache the receivers, before trying again. */
    static final int RETRY_INTERVALS = 8;
    static final int SAR = 13;
    static final int SHL = 14;
    static final int SUB = 15;

    static final int XOR = 16;

    /** Calls, whose resolved targets one batch can keep. */
    final int calls;
    final boolean counterValue;
    /** The most handler dispatches the interpreter would charge for one iteration, whichever path it takes. */
    final int handlerCost;
    final Input[] inputs;
    final JSValue[] literals;
    final NumericLoopDecoder.Header loop;
    private final Move[] moves;
    final double[] numbers;
    final Output[] outputs;
    int skip;
    final int stackSpace;
    final Step[] steps;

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
     * Execute at most one poll interval.
     *
     * @return the number of completed iterations, zero when the plan does not apply. The next one starts at the loop
     *         header.
     */
    int execute(StackFrame frame, int sp) {
        VirtualMachine vm = frame.virtualMachine;
        if (skip > 0) {
            skip--;
            return 0;
        }
        if (frame.stack().length - sp < stackSpace
                || vm.interruptCounter <= handlerCost * Interpreter.BACKWARD_JUMPS_PER_POLL) {
            return 0;
        }
        double[] numbers = this.numbers.clone();
        JSValue[] values = literals.clone();
        for (Input input : inputs) {
            if (!input.load(frame, numbers, values)) {
                skip = RETRY_INTERVALS;
                return 0;
            }
        }
        JSContext context = vm.context;
        JSNativeCallback.Pure[] targets = new JSNativeCallback.Pure[calls];
        Step[] steps = this.steps;
        int counter = loop.counter();
        double index = numbers[counter];
        double bound = numbers[loop.limit()];
        int count = 0;
        int position = 0;
        int budget = vm.interruptCounter;
        try {
            iteration : while (count < Interpreter.BACKWARD_JUMPS_PER_POLL
                    && Interpreter.compare(loop.comparison(), index, bound)) {
                budget = vm.interruptCounter;
                if (counterValue) {
                    values[counter] = JSNumber.of(index);
                }
                for (position = 0; position < steps.length; position++) {
                    Step step = steps[position];
                    JSValue result;
                    switch (step.op) {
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
                            vm.checkExecutionInterrupt();
                            break;
                        }
                        case FIELD :
                            result = step.field.get(context, values[step.left]);
                            break;
                        case LENGTH :
                            result = length(values[step.left]);
                            break;
                        case ELEMENT :
                            result = element(values[step.left], numbers[step.right]);
                            break;
                        case COMPUTED :
                            result = computed(values[step.left], values[step.right]);
                            break;
                        default :
                            throw new AssertionError(step.op);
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
            if (count < Interpreter.BACKWARD_JUMPS_PER_POLL && Interpreter.compare(loop.comparison(), index, bound)) {
                // A guard failed. A callback such as trim polls as it runs, which ordinary dispatch will charge again.
                vm.interruptCounter = budget;
                if (count < MIN_PROGRESS) {
                    skip = RETRY_INTERVALS;
                }
            }
        } catch (JSTerminationException e) {
            // Charge through the interrupted call. The stores of its iteration stay uncommitted.
            vm.interruptCounter -= steps[position].cost;
            throw e;
        } finally {
            if (count != 0) {
                for (Output output : outputs) {
                    output.publish(frame, numbers, values);
                }
                frame.locals[counter] = JSNumber.of(index);
                vm.interruptCounter -= count * handlerCost;
            }
        }
        return count;
    }

    /** Whether the plan stopped at one iteration that it leaves to the interpreter and can continue after it. */
    boolean returnsSoon() {
        return false;
    }

    /** The variable that kept the plan from starting, reported once, or null. */
    Variable takeMismatch() {
        return null;
    }

    /** An element named by a number, or an own data property named by a string or a symbol. */
    static JSValue computed(JSValue receiver, JSValue key) {
        if (key instanceof JSNumber number) {
            return element(receiver, number.value());
        }
        return receiver instanceof JSObject object ? object.findComputedData(key) : null;
    }

    static JSValue element(JSValue receiver, double key) {
        int index = (int) key;
        if (index != key || index < 0) {
            return null;
        }
        if (receiver instanceof JSArray array) {
            return array.getDenseElement(index);
        }
        if (receiver instanceof JSString string) {
            return index < string.length() ? JSString.of(string.value().charAt(index)) : null;
        }
        return receiver instanceof JSTypedArray array ? array.getElementOrUndefined(index) : null;
    }

    static JSValue length(JSValue receiver) {
        if (receiver instanceof JSString string) {
            return JSNumber.of(string.length());
        }
        return receiver instanceof JSArray array ? JSNumber.of(array.getLength()) : null;
    }

    /**
     * A value that stays the same for a batch, or a local that carries one from an earlier iteration. Read it again for
     * every batch. Only an ordinary iteration or an interrupt handler can have changed it.
     *
     * @param required
     *            whether the plan needs the value to start. A path that reads any other tests it first.
     */
    record Input(Source source, int index, int register, boolean number, boolean value, boolean required) {
        boolean load(StackFrame frame, double[] numbers, JSValue[] values) {
            JSValue current = switch (source) {
                case CAPTURE -> NumericLoop.receiver(frame, ~index);
                case GLOBAL -> frame.resolvesFreeNamesGlobally() && !frame.hasDynamicVarBindings()
                        ? frame.caches.getGlobalVariableCache(index).get(frame.virtualMachine.context)
                        : null;
                case LOCAL -> frame.locals[index];
            };
            if (current == null || current == VirtualMachine.UNINITIALIZED_MARKER) {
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
    }

    /** Commit a local that the next iteration reads. The guards of this iteration have all passed. */
    record Move(int source, int target, boolean number, boolean value) {
        /** The move that a step makes, or null for any other step. */
        static Move of(Step step) {
            boolean number = step.op == BranchingValueLoop.MOVE;
            return number || step.op == BranchingValueLoop.COPY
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

    /** A local the body assigns. A binding declared inside the body is dead at the loop header and needs no store. */
    record Output(int local, boolean number) {
        void publish(StackFrame frame, double[] numbers, JSValue[] values) {
            frame.locals[local] = number ? JSNumber.of(numbers[local]) : values[local];
        }
    }

    enum Source {
        CAPTURE,
        GLOBAL,
        LOCAL
    }

    /**
     * One operation on registers.
     *
     * @param op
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
     *            the function to call, or -1 when {@code field} names a method of the receiver
     * @param arity
     *            the number of arguments
     * @param site
     *            the index of a call among the calls of the body, or the test that a {@code TEST} stores
     * @param stable
     *            whether the callee and the receiver of a call never change within a batch
     * @param unboxed
     *            whether a call takes its arguments, or a {@code TEST} gives its result, as unboxed numbers
     * @param expected
     *            the outcome of a test that takes the branch, or that a {@code TEST} stores as true
     * @param toNumber
     *            whether a later step needs the result unboxed, which guards that it is a number
     * @param toValue
     *            whether a later step needs the result as a reference
     * @param field
     *            the read cache of a property or method name
     * @param cost
     *            the most handler dispatches of an iteration up to this step
     */
    record Step(int op, int left, int right, int second, int output, int callee, int arity, int site, boolean stable,
            boolean unboxed, boolean expected, boolean toNumber, boolean toValue, JSPropertyCache field, int cost) {
        /** Look the target up as the instruction would. The read cache knows data properties only. */
        JSNativeCallback.Pure resolve(JSContext context, JSValue receiver, JSValue[] values) {
            JSValue target = callee < 0 ? field.get(context, receiver) : values[callee];
            return target instanceof JSNativeFunction function ? function.getPureCallback(context) : null;
        }

        /** The same jump or branch with its target known. The loop steps past the position it finds here. */
        Step to(int target) {
            return new Step(op, left, right, second, target - 1, callee, arity, site, stable, unboxed, expected,
                    toNumber, toValue, field, cost);
        }

        static Step jump(int op, int left, int right, boolean expected, int target, int cost) {
            return new Step(op, left, right, 0, target - 1, -1, 0, 0, false, false, expected, false, false, null, cost);
        }

        static Step move(int op, int source, int target, int cost) {
            return new Step(op, source, source, 0, target, -1, 0, 0, false, false, false, false, false, null, cost);
        }
    }

    /** A binding from outside of the loop body. */
    record Variable(Source source, int index) {
    }
}
