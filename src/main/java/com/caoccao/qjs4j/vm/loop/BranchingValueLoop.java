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
import com.caoccao.qjs4j.vm.Interpreter;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.numeric.NumericLoopDecoder;
import com.caoccao.qjs4j.vm.opcode.OpcodeHandler;

/**
 * A register plan for a body with conditions. A step can continue at another step further on, so {@code if},
 * {@code switch}, {@code ?:}, the logical operators and {@code continue} cost a comparison of registers. Where paths
 * meet, each of them has moved its own value into the register that the rest of the body reads. The locals change only
 * where a path ends, after its last guard.
 * <p>
 * A path that needs more than the plan can do ends in an exit, which works like a failed guard. An iteration that takes
 * it runs in the interpreter, and the plan continues with the next one.
 * <p>
 * Bodies without conditions also run here if they concatenate strings or call functions; see {@link ValueLoop}.
 */
public final class BranchingValueLoop extends ValueLoop {
    public static final int COPY = 19;
    public static final int EQUAL = 20;
    public static final int EXIT = 21;
    public static final int JUMP = 22;
    public static final int LESS = 23;
    public static final int LESS_EQUAL = 24;
    public static final int MOVE = 25;
    public static final int NONZERO = 26;
    public static final int NULLISH = 27;
    public static final int REQUIRE = 28;
    public static final int SAME = 29;
    public static final int TEST = 30;
    public static final int TRUTHY = 31;
    public static final int TYPEOF = 32;
    public static final int UNBOX = 33;
    public static final int UNDETECTABLE = 34;

    BranchingValueLoop(NumericLoopDecoder.Header loop, int stackSpace, int handlerCost, int calls, boolean counterValue,
            double[] numbers, JSValue[] literals, Input[] inputs, Step[] steps, Output[] outputs) {
        super(loop, stackSpace, handlerCost, calls, counterValue, numbers, literals, inputs, steps, new Move[0],
                outputs);
    }

    @Override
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
                    switch (step.opcode()) {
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
                        case SHR :
                            numbers[step.output()] = shiftUnsigned(numbers[step.left()], numbers[step.right()]);
                            continue;
                        case EVALUATE :
                            numbers[step.output()] = step.evaluate(numbers);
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
                            if (step.intrinsic() == null) {
                                // Only the call of a native function checks for an interrupt in the interpreter.
                                virtualMachine.checkExecutionInterrupt();
                            }
                            break;
                        }
                        case FIELD :
                            result = step.field().get(context, values[step.left()]);
                            break;
                        case LENGTH :
                            result = length(values[step.left()]);
                            break;
                        case ELEMENT :
                            result = step.expected()
                                    ? ownElement(values[step.left()], numbers[step.right()])
                                    : element(values[step.left()], numbers[step.right()]);
                            break;
                        case COMPUTED :
                            result = computed(values[step.left()], values[step.right()]);
                            break;
                        case TYPEOF :
                            result = OpcodeHandler.typeofString(JSTypeChecking.typeof(values[step.left()]));
                            break;
                        default :
                            throw new AssertionError(step.opcode());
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
            if (count < limit && Interpreter.compare(loop.comparison(), index, bound)) {
                // The interpreter repeats this iteration and charges all of it.
                virtualMachine.interruptCounter = budget;
            }
        } finally {
            batch.count = count;
            batch.position = position;
        }
    }

    @Override
    void settleFailure(int completed) {
        super.settleFailure(completed);
        returnsSoon = completed >= MIN_PROGRESS;
    }

    @Override
    boolean start(StackFrame frame, int sp, Batch batch) {
        for (Input input : inputs) {
            if (!input.load(frame, batch.numbers, batch.values)) {
                if (input.required()) {
                    // The loop test needs the counter and the limit as numbers in any case.
                    mismatch = input.register() == loop.counter() || input.register() == loop.limit()
                            ? null
                            : input.explain(frame);
                    return false;
                }
                // A path that needs the value finds no reference in its register.
                noteOtherFunction(input, frame);
            }
        }
        return true;
    }

    public static boolean isNonzero(double value) {
        return value != 0 && value == value;
    }

    /** Whether a value equals null loosely, as a few objects of a host do. */
    public static boolean isUndetectable(JSValue value) {
        return JSTypeChecking.isNullish(value) || value instanceof JSObject object && object.isHTMLDDA();
    }

    /** A host can supply the BigInteger of a BigInt, whose methods can reenter the VM. */
    public static boolean runsHostCode(JSValue left, JSValue right) {
        return left instanceof JSBigInt && right instanceof JSBigInt;
    }

    /** The result of a test that something needs as a value, or null to leave it to the interpreter. */
    static JSBoolean test(Step step, double[] numbers, JSValue[] values) {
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
