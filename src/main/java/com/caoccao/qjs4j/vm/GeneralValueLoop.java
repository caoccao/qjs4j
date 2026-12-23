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
import com.caoccao.qjs4j.exceptions.JSTerminationException;

/**
 * A register plan for a loop with any test and any step, such as {@code i < a.length}, {@code i += 2}, a global counter
 * or {@code while}. Both are steps like those of the body. The path that leaves the loop ends in an exit, and the
 * interpreter repeats the test that fails and goes on after the loop.
 * <p>
 * A {@code for...of} loop over a built-in collection reads the values of a batch ahead. No step can change the
 * collection, so they are the ones that the iterator would give. The iterator moves past those of the completed
 * iterations at the end, and the interpreter takes the step that finds no further value.
 * <p>
 * The operations are the ones of a {@link BranchingValueLoop}. They have a loop of their own here, because C2 compiles
 * such a loop for all the plans that run in it.
 */
final class GeneralValueLoop extends ValueLoop {
    /** The next value of the iterator, or the first element of a pair. */
    static final int NEXT = 33;
    /** The second element of a pair. */
    static final int NEXT_SECOND = 34;
    /** Steps with the same result in every iteration, which a batch runs once before the first one. */
    final Step[] invariants;
    /** Whether each iteration takes a value from the iterator whose record is on top of the stack. */
    private final boolean iterates;
    private Outcome outcome = Outcome.PAUSED;
    /** The values to read ahead. A loop that keeps leaving the plan would read most of them again. */
    private int window = Interpreter.BACKWARD_JUMPS_PER_POLL;

    GeneralValueLoop(int stackSpace, int handlerCost, int calls, double[] numbers, JSValue[] literals, Input[] inputs,
            Step[] invariants, Step[] steps, Output[] outputs, boolean iterates) {
        super(null, stackSpace, handlerCost, calls, false, numbers, literals, inputs, steps, new Move[0], outputs);
        this.invariants = invariants;
        this.iterates = iterates;
    }

    /** Run the steps that stay the same for a batch. Return false when a guard fails. */
    private boolean computeInvariants(JSContext context, double[] numbers, JSValue[] values) {
        for (Step step : invariants) {
            int op = step.op();
            if (op == BOX) {
                values[step.output()] = JSNumber.of(numbers[step.left()]);
            } else if (op == COMPUTED || op == ELEMENT || op == FIELD || op == LENGTH) {
                JSValue receiver = values[step.left()];
                JSValue result = switch (op) {
                    case COMPUTED -> computed(receiver, values[step.right()]);
                    case ELEMENT -> element(receiver, numbers[step.right()]);
                    case FIELD -> step.field().get(context, receiver);
                    default -> length(receiver);
                };
                if (result == null || step.toNumber() && !(result instanceof JSNumber)) {
                    return false;
                }
                numbers[step.output()] = result instanceof JSNumber number ? number.value() : 0;
                values[step.output()] = result;
            } else {
                double left = numbers[step.left()];
                double right = numbers[step.right()];
                numbers[step.output()] = switch (op) {
                    case ADD -> left + right;
                    case AND -> Interpreter.int32(left) & Interpreter.int32(right);
                    case DIV -> left / right;
                    case INT32 -> Interpreter.int32(left);
                    case MOD -> left % right;
                    case MUL -> left * right;
                    case OR -> Interpreter.int32(left) | Interpreter.int32(right);
                    case SAR -> Interpreter.int32(left) >> Interpreter.int32(right);
                    case SHL -> Interpreter.int32(left) << Interpreter.int32(right);
                    case SUB -> left - right;
                    case XOR -> Interpreter.int32(left) ^ Interpreter.int32(right);
                    default -> throw new AssertionError(op);
                };
            }
        }
        return true;
    }

    @Override
    int execute(StackFrame frame, int sp) {
        VirtualMachine vm = frame.virtualMachine;
        outcome = Outcome.PAUSED;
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
            // A path that needs a value the plan could not load finds no reference in its register.
            if (!input.load(frame, numbers, values) && input.required()) {
                mismatch = input.explain(frame);
                skip = RETRY_INTERVALS;
                return 0;
            }
        }
        JSContext context = vm.context;
        if (!computeInvariants(context, numbers, values)) {
            skip = RETRY_INTERVALS;
            return 0;
        }
        JSIterator iterator = null;
        JSIterator.Ahead next = null;
        int limit = Interpreter.BACKWARD_JUMPS_PER_POLL;
        if (iterates) {
            iterator = (JSIterator) frame.stack()[sp - NumericLoop.Iteration.RECORD_SIZE];
            next = iterator.peek(window);
            limit = next.count();
        }
        JSNativeCallback.Pure[] targets = new JSNativeCallback.Pure[calls];
        Step[] steps = this.steps;
        int count = 0;
        int position = 0;
        int budget = vm.interruptCounter;
        try {
            iteration : while (count < limit) {
                budget = vm.interruptCounter;
                for (position = 0; position < steps.length; position++) {
                    Step step = steps[position];
                    JSValue result;
                    switch (step.op()) {
                        case ADD :
                            numbers[step.output()] = numbers[step.left()] + numbers[step.right()];
                            continue;
                        case SUB :
                            numbers[step.output()] = numbers[step.left()] - numbers[step.right()];
                            continue;
                        case MUL :
                            numbers[step.output()] = numbers[step.left()] * numbers[step.right()];
                            continue;
                        case DIV :
                            numbers[step.output()] = numbers[step.left()] / numbers[step.right()];
                            continue;
                        case MOD :
                            numbers[step.output()] = numbers[step.left()] % numbers[step.right()];
                            continue;
                        case AND :
                            numbers[step.output()] = Interpreter.int32(numbers[step.left()])
                                    & Interpreter.int32(numbers[step.right()]);
                            continue;
                        case OR :
                            numbers[step.output()] = Interpreter.int32(numbers[step.left()])
                                    | Interpreter.int32(numbers[step.right()]);
                            continue;
                        case XOR :
                            numbers[step.output()] = Interpreter.int32(numbers[step.left()])
                                    ^ Interpreter.int32(numbers[step.right()]);
                            continue;
                        case SHL :
                            numbers[step.output()] = Interpreter.int32(numbers[step.left()]) << Interpreter
                                    .int32(numbers[step.right()]);
                            continue;
                        case SAR :
                            numbers[step.output()] = Interpreter.int32(numbers[step.left()]) >> Interpreter
                                    .int32(numbers[step.right()]);
                            continue;
                        case INT32 :
                            numbers[step.output()] = Interpreter.int32(numbers[step.left()]);
                            continue;
                        case BOX :
                            values[step.output()] = JSNumber.of(numbers[step.left()]);
                            continue;
                        case BranchingValueLoop.UNBOX :
                            if (!(values[step.left()] instanceof JSNumber operand)) {
                                break iteration;
                            }
                            numbers[step.output()] = operand.value();
                            continue;
                        case BranchingValueLoop.MOVE :
                            numbers[step.output()] = numbers[step.left()];
                            continue;
                        case BranchingValueLoop.COPY :
                            values[step.output()] = values[step.left()];
                            continue;
                        case BranchingValueLoop.JUMP :
                            position = step.output();
                            continue;
                        case BranchingValueLoop.LESS :
                            if (numbers[step.left()] < numbers[step.right()] == step.expected()) {
                                position = step.output();
                            }
                            continue;
                        case BranchingValueLoop.LESS_EQUAL :
                            if (numbers[step.left()] <= numbers[step.right()] == step.expected()) {
                                position = step.output();
                            }
                            continue;
                        case BranchingValueLoop.EQUAL :
                            if (numbers[step.left()] == numbers[step.right()] == step.expected()) {
                                position = step.output();
                            }
                            continue;
                        case BranchingValueLoop.NONZERO :
                            if (BranchingValueLoop.isNonzero(numbers[step.left()]) == step.expected()) {
                                position = step.output();
                            }
                            continue;
                        case BranchingValueLoop.SAME :
                            if (BranchingValueLoop.runsHostCode(values[step.left()], values[step.right()])) {
                                break iteration;
                            }
                            if (Interpreter.strictEquals(values[step.left()], values[step.right()]) == step
                                    .expected()) {
                                position = step.output();
                            }
                            continue;
                        case BranchingValueLoop.TRUTHY :
                            if (values[step.left()] instanceof JSBigInt) {
                                break iteration;
                            }
                            if (Interpreter.truthy(values[step.left()]) == step.expected()) {
                                position = step.output();
                            }
                            continue;
                        case BranchingValueLoop.NULLISH :
                            if (JSTypeChecking.isNullish(values[step.left()]) == step.expected()) {
                                position = step.output();
                            }
                            continue;
                        case BranchingValueLoop.UNDETECTABLE :
                            if (BranchingValueLoop.isUndetectable(values[step.left()]) == step.expected()) {
                                position = step.output();
                            }
                            continue;
                        case BranchingValueLoop.REQUIRE :
                            if (values[step.left()] == null) {
                                break iteration;
                            }
                            continue;
                        case BranchingValueLoop.EXIT :
                            break iteration;
                        case BranchingValueLoop.TEST :
                            result = BranchingValueLoop.test(step, numbers, values);
                            if (step.unboxed() && result != null) {
                                numbers[step.output()] = result == JSBoolean.TRUE ? 1 : 0;
                                continue;
                            }
                            break;
                        case CALL : {
                            JSValue receiver = values[step.left()];
                            // See ValueLoop: the target stays the same for a batch in these cases.
                            boolean stable = step.stable() || receiver instanceof JSString;
                            JSNativeCallback.Pure target = stable ? targets[step.site()] : null;
                            if (target == null) {
                                target = step.resolve(context, receiver, values);
                                if (target == null) {
                                    break iteration;
                                }
                                if (stable) {
                                    targets[step.site()] = target;
                                }
                            }
                            result = step.unboxed()
                                    ? target.evaluate(context, receiver, step.arity(), numbers[step.right()],
                                            numbers[step.second()])
                                    : target.evaluate(context, receiver, step.arity(), values[step.right()],
                                            values[step.second()]);
                            if (result == null) {
                                break iteration;
                            }
                            vm.checkExecutionInterrupt();
                            break;
                        }
                        case FIELD :
                            result = step.field().get(context, values[step.left()]);
                            break;
                        case LENGTH :
                            result = length(values[step.left()]);
                            break;
                        case ELEMENT :
                            result = element(values[step.left()], numbers[step.right()]);
                            break;
                        case COMPUTED :
                            result = computed(values[step.left()], values[step.right()]);
                            break;
                        case NEXT :
                            result = next.values()[count];
                            break;
                        case NEXT_SECOND :
                            result = next.seconds()[count];
                            break;
                        case BranchingValueLoop.TYPEOF :
                            result = OpcodeHandler.typeofString(JSTypeChecking.typeof(values[step.left()]));
                            break;
                        default :
                            throw new AssertionError(step.op());
                    }
                    if (result == null) {
                        break iteration;
                    }
                    if (step.toNumber()) {
                        if (!(result instanceof JSNumber number)) {
                            break iteration;
                        }
                        numbers[step.output()] = number.value();
                    }
                    if (step.toValue()) {
                        values[step.output()] = result;
                    }
                }
                count++;
            }
            if (count == limit) {
                if (iterates && limit < window) {
                    // Without another value the loop is over, unless the next one takes script to read.
                    outcome = Outcome.FINISHED;
                } else if (limit < Interpreter.BACKWARD_JUMPS_PER_POLL) {
                    outcome = Outcome.LEFT;
                    window = Math.min(2 * window, Interpreter.BACKWARD_JUMPS_PER_POLL);
                }
            } else {
                // The interpreter repeats this iteration and charges all of it.
                vm.interruptCounter = budget;
                if (steps[position].op() == BranchingValueLoop.EXIT && steps[position].expected()) {
                    outcome = Outcome.FINISHED;
                } else if (count < MIN_PROGRESS) {
                    skip = RETRY_INTERVALS;
                } else {
                    outcome = Outcome.LEFT;
                    window = Math.min(2 * count, Interpreter.BACKWARD_JUMPS_PER_POLL);
                }
            }
        } catch (JSTerminationException e) {
            // Charge through the interrupted call. The stores of its iteration stay uncommitted.
            vm.interruptCounter -= steps[position].cost();
            throw e;
        } finally {
            if (count != 0) {
                for (Output output : outputs) {
                    output.publish(frame, numbers, values);
                }
                if (iterator != null) {
                    iterator.skip(count);
                }
                vm.interruptCounter -= count * handlerCost;
            }
        }
        return count;
    }

    /** Whether the last run ended because the loop did. */
    boolean isFinished() {
        return outcome == Outcome.FINISHED;
    }

    @Override
    boolean returnsSoon() {
        return outcome == Outcome.LEFT;
    }

    /** How the last run ended. */
    private enum Outcome {
        /** The loop is over. */
        FINISHED,
        /** One iteration needs the interpreter, or the values that were read ahead have run out. */
        LEFT,
        /** The interval is over, or the plan did not start. */
        PAUSED
    }
}
