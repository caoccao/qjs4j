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
 * A register plan for a body with conditions. A step can continue at another step further on, so {@code if},
 * {@code switch}, {@code ?:}, the logical operators and {@code continue} cost a comparison of registers. Where paths
 * meet, each of them has moved its own value into the register that the rest of the body reads. The locals change only
 * where a path ends, after its last guard.
 * <p>
 * A path that needs more than the plan can do ends in an exit, which works like a failed guard. An iteration that takes
 * it runs in the interpreter, and the plan continues with the next one.
 */
final class BranchingValueLoop extends ValueLoop {
    static final int COPY = 17;
    static final int EQUAL = 18;
    static final int EXIT = 19;
    static final int JUMP = 20;
    static final int LESS = 21;
    static final int LESS_EQUAL = 22;
    static final int MOVE = 23;
    static final int NONZERO = 24;
    static final int NULLISH = 25;
    static final int REQUIRE = 26;
    static final int SAME = 27;
    static final int TEST = 28;
    static final int TRUTHY = 29;
    static final int TYPEOF = 30;
    static final int UNBOX = 31;
    static final int UNDETECTABLE = 32;

    /** The variable that kept the plan from starting, or null. */
    private Variable mismatch;
    private boolean returnsSoon;

    BranchingValueLoop(NumericLoopDecoder.Header loop, int stackSpace, int handlerCost, int calls, boolean counterValue,
            double[] numbers, JSValue[] literals, Input[] inputs, Step[] steps, Output[] outputs) {
        super(loop, stackSpace, handlerCost, calls, counterValue, numbers, literals, inputs, steps, new Move[0],
                outputs);
    }

    @Override
    int execute(StackFrame frame, int sp) {
        VirtualMachine vm = frame.virtualMachine;
        returnsSoon = false;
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
                // The loop test needs the counter and the limit as numbers in any case.
                mismatch = input.register() == loop.counter() || input.register() == loop.limit()
                        ? null
                        : new Variable(input.source(), input.index());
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
                        case UNBOX :
                            if (!(values[step.left()] instanceof JSNumber operand)) {
                                break iteration;
                            }
                            numbers[step.output()] = operand.value();
                            continue;
                        case MOVE :
                            numbers[step.output()] = numbers[step.left()];
                            continue;
                        case COPY :
                            values[step.output()] = values[step.left()];
                            continue;
                        case JUMP :
                            position = step.output();
                            continue;
                        case LESS :
                            if (numbers[step.left()] < numbers[step.right()] == step.expected()) {
                                position = step.output();
                            }
                            continue;
                        case LESS_EQUAL :
                            if (numbers[step.left()] <= numbers[step.right()] == step.expected()) {
                                position = step.output();
                            }
                            continue;
                        case EQUAL :
                            if (numbers[step.left()] == numbers[step.right()] == step.expected()) {
                                position = step.output();
                            }
                            continue;
                        case NONZERO :
                            if (isNonzero(numbers[step.left()]) == step.expected()) {
                                position = step.output();
                            }
                            continue;
                        case SAME :
                            if (runsHostCode(values[step.left()], values[step.right()])) {
                                break iteration;
                            }
                            if (Interpreter.strictEquals(values[step.left()], values[step.right()]) == step
                                    .expected()) {
                                position = step.output();
                            }
                            continue;
                        case TRUTHY :
                            if (values[step.left()] instanceof JSBigInt) {
                                break iteration;
                            }
                            if (Interpreter.truthy(values[step.left()]) == step.expected()) {
                                position = step.output();
                            }
                            continue;
                        case NULLISH :
                            if (JSTypeChecking.isNullish(values[step.left()]) == step.expected()) {
                                position = step.output();
                            }
                            continue;
                        case UNDETECTABLE :
                            if (isUndetectable(values[step.left()]) == step.expected()) {
                                position = step.output();
                            }
                            continue;
                        case REQUIRE :
                            if (values[step.left()] == null) {
                                break iteration;
                            }
                            continue;
                        case EXIT :
                            break iteration;
                        case TEST :
                            result = test(step, numbers, values);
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
                        case TYPEOF :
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
                index += loop.increment();
                numbers[counter] = index;
                count++;
            }
            if (count < Interpreter.BACKWARD_JUMPS_PER_POLL && Interpreter.compare(loop.comparison(), index, bound)) {
                // The interpreter repeats this iteration and charges all of it.
                vm.interruptCounter = budget;
                if (count < MIN_PROGRESS) {
                    skip = RETRY_INTERVALS;
                } else {
                    returnsSoon = true;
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
                frame.locals[counter] = JSNumber.of(index);
                vm.interruptCounter -= count * handlerCost;
            }
        }
        return count;
    }

    @Override
    boolean returnsSoon() {
        return returnsSoon;
    }

    @Override
    Variable takeMismatch() {
        Variable variable = mismatch;
        mismatch = null;
        return variable;
    }

    private static boolean isNonzero(double value) {
        return value != 0 && value == value;
    }

    /** Whether a value equals null loosely, as a few objects of a host do. */
    private static boolean isUndetectable(JSValue value) {
        return JSTypeChecking.isNullish(value) || value instanceof JSObject object && object.isHTMLDDA();
    }

    /** A host can supply the BigInteger of a BigInt, whose methods can reenter the VM. */
    private static boolean runsHostCode(JSValue left, JSValue right) {
        return left instanceof JSBigInt && right instanceof JSBigInt;
    }

    /** The result of a test that something needs as a value, or null to leave it to the interpreter. */
    private static JSBoolean test(Step step, double[] numbers, JSValue[] values) {
        int left = step.left();
        int right = step.right();
        boolean result;
        switch (step.site()) {
            case LESS -> result = numbers[left] < numbers[right];
            case LESS_EQUAL -> result = numbers[left] <= numbers[right];
            case EQUAL -> result = numbers[left] == numbers[right];
            case NONZERO -> result = isNonzero(numbers[left]);
            case NULLISH -> result = JSTypeChecking.isNullish(values[left]);
            case UNDETECTABLE -> result = isUndetectable(values[left]);
            case SAME -> {
                if (runsHostCode(values[left], values[right])) {
                    return null;
                }
                result = Interpreter.strictEquals(values[left], values[right]);
            }
            case TRUTHY -> {
                if (values[left] instanceof JSBigInt) {
                    return null;
                }
                result = Interpreter.truthy(values[left]);
            }
            default -> throw new AssertionError(step.site());
        }
        return JSBoolean.valueOf(result == step.expected());
    }
}
