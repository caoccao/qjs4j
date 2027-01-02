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
import com.caoccao.qjs4j.core.function.NumberStore;
import com.caoccao.qjs4j.core.function.RandomNumbers;
import com.caoccao.qjs4j.core.property.JSPropertyCache;
import com.caoccao.qjs4j.vm.Interpreter;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.numeric.NumericLoop;
import com.caoccao.qjs4j.vm.numeric.NumericLoopDecoder;
import com.caoccao.qjs4j.vm.opcode.OpcodeHandler;

/**
 * A register plan for a loop with any test and any step, such as {@code i < a.length}, {@code i += 2}, a global counter
 * or {@code while}. Both are steps like those of the body. The path that leaves the loop ends in an exit, and the
 * interpreter repeats the test that fails and goes on after the loop.
 * <p>
 * A {@code for...of} loop over a built-in collection reads the values of a batch ahead. No step can change the
 * collection, so they are the ones that the iterator would give. The iterator moves past those of the completed
 * iterations at the end, and the interpreter takes the step that finds no further value.
 * <p>
 * A loop that creates objects or stores into them runs here, too, also if it is a counted one. A store only checks that
 * it will succeed. The stores of an iteration take place together after its last guard, so an iteration that the
 * interpreter has to repeat has changed nothing.
 * <p>
 * The other operations are the ones of a {@link BranchingValueLoop}. They have a loop of their own here, because C2
 * compiles such a loop for all the plans that run in it.
 */
public sealed class GeneralValueLoop extends ValueLoop permits LoopNest {
    /**
     * Append an element to an array that the plan has created since the interpreter could last take over. That happens
     * at once, unlike the stores that wait for the end of the iteration.
     */
    public static final int APPEND = 45;
    /** Make the stores of the iteration, whose guards have all passed, and keep its matches. */
    public static final int COMMIT = 37;
    /** Create an object, an array or a function; see {@link Creation}. */
    public static final int CREATE = 38;
    /**
     * Leave an iteration in which two registers hold typed arrays with the same buffer or, unless it is expected, the
     * same object.
     */
    public static final int DISTINCT = 39;
    /** Register an object that a call has created with the receiver of the call. */
    public static final int LINK = 43;
    /** The next value of the iterator, or the first element of a pair. */
    public static final int NEXT = 35;
    /** The second element of a pair. */
    public static final int NEXT_SECOND = 36;
    /** Store the value of a property whose name is a string that the script computes. Only a nest has such a step. */
    public static final int PUT_COMPUTED = 46;
    /** Store an element of an array or a typed array, or a number in a view if there is a {@link NumberStore}. */
    public static final int PUT_ELEMENT = 40;
    /** Store into a collection with a built-in method. */
    public static final int PUT_ITEM = 41;
    /** Store the value of a property that an object has. */
    public static final int PUT_VALUE = 42;
    public final Creation[] creations;
    /** The generator of the random numbers that the steps draw, or null. */
    public final RandomNumbers generator;
    /** Steps with the same result in every iteration, which a batch runs once before the first one. */
    public final Step[] invariants;
    /** Whether each iteration takes a value from the iterator whose record is on top of the stack. */
    public final boolean iterates;
    /** Whether the plan uses the values of the iterator only as numbers. */
    public final boolean iteratesNumbers;
    /** Whether a step replaces the last match of the realm. */
    public final boolean records;
    /** The most stores that an iteration makes. */
    private final int stores;
    /** The values to read ahead. A loop that keeps leaving the plan would read most of them again. */
    int window = Interpreter.BACKWARD_JUMPS_PER_POLL;
    public final JSNativeCallback.Write[] writes;

    GeneralValueLoop(NumericLoopDecoder.Header loop, int stackSpace, int handlerCost, int calls, boolean counterValue,
            double[] numbers, JSValue[] literals, Input[] inputs, Step[] invariants, Step[] steps, Output[] outputs,
            boolean iterates, Creation[] creations, JSNativeCallback.Write[] writes) {
        super(loop, stackSpace, handlerCost, calls, counterValue, numbers, literals, inputs, steps, new Move[0],
                outputs);
        this.invariants = invariants;
        this.iterates = iterates;
        this.creations = creations;
        this.writes = writes;
        // A step has to check each number, because a hole can stand for something else.
        boolean numeric = false;
        boolean records = false;
        RandomNumbers generator = null;
        int stores = 0;
        for (Step step : steps) {
            if (step.opcode() == NEXT || step.opcode() == NEXT_SECOND) {
                numeric = step.opcode() == NEXT && step.toNumber() && !step.toValue();
            }
            records |= step.contract() == JSNativeCallback.Contract.RECORDING;
            if (step.opcode() == EVALUATE
                    && step.intrinsic().numberFunction().operation() instanceof RandomNumbers randomNumbers) {
                generator = randomNumbers;
            }
            stores += step.opcode() >= PUT_ELEMENT && step.opcode() <= LINK ? 1 : 0;
        }
        iteratesNumbers = numeric;
        this.generator = generator;
        this.records = records;
        this.stores = stores;
    }

    /**
     * Only the sole store site of a simple loop can reuse its receiver checks. Another site, even on a different path,
     * could write to a prototype. A nest can also have mutations tracked by its undo log.
     */
    public boolean canPrepareStore(int site) {
        return !(this instanceof LoopNest) && stores == 1 && !writes[site].keyed()
                && writes[site].store() instanceof JSNativeCallback.PreparedStore;
    }

    /**
     * Make the stores of an iteration in their order. Each one has passed its check. An earlier one can only have moved
     * it off the direct path, as an element of {@code Array.prototype} does. The ordinary operation has the same result
     * then, and meets no setter.
     *
     * @param slots
     *            where the object of each store has the property
     */
    private void commit(JSContext context, Step[] stores, int[] slots, int count, double[] numbers, JSValue[] values) {
        for (int i = 0; i < count; i++) {
            Step store = stores[i];
            JSValue receiver = values[store.left()];
            switch (store.opcode()) {
                case PUT_ELEMENT -> {
                    double key = numbers[store.right()];
                    if (store.intrinsic() instanceof NumberStore method) {
                        method.store(receiver, key, numbers[store.second()]);
                    } else if (store.unboxed()) {
                        putElement(receiver, key, numbers[store.second()]);
                    } else {
                        putElement(receiver, key, values[store.second()]);
                    }
                }
                case LINK -> link(receiver, values[store.right()]);
                case PUT_VALUE -> replace(receiver, slots[i],
                        store.unboxed() ? JSNumber.of(numbers[store.right()]) : values[store.right()]);
                default -> putItem(context, writes[store.site()], receiver,
                        store.unboxed() ? JSNumber.of(numbers[store.right()]) : values[store.right()],
                        values[store.second()]);
            }
        }
    }

    /** Run the steps that stay the same for a batch. Return false when a guard fails. */
    private boolean computeInvariants(JSContext context, double[] numbers, JSValue[] values) {
        for (Step step : invariants) {
            int opcode = step.opcode();
            if (opcode == BOX) {
                values[step.output()] = JSNumber.of(numbers[step.left()]);
            } else if (opcode == COMPUTED || opcode == ELEMENT || opcode == FIELD || opcode == LENGTH) {
                JSValue receiver = values[step.left()];
                JSValue result = switch (opcode) {
                    case COMPUTED -> computed(receiver, values[step.right()]);
                    case ELEMENT -> step.expected()
                            ? ownElement(receiver, numbers[step.right()])
                            : element(receiver, numbers[step.right()]);
                    case FIELD -> step.field().get(context, receiver);
                    default -> length(receiver);
                };
                if (result == null || step.toNumber() && !(result instanceof JSNumber)) {
                    return false;
                }
                numbers[step.output()] = result instanceof JSNumber number ? number.value() : 0;
                values[step.output()] = result;
            } else if (opcode == EVALUATE) {
                numbers[step.output()] = step.evaluate(numbers);
            } else {
                numbers[step.output()] = compute(opcode, numbers[step.left()], numbers[step.right()]);
            }
        }
        return true;
    }

    @Override
    void finish(StackFrame frame, Batch batch) {
        if (batch.iterator != null) {
            batch.iterator.skip(batch.count);
        }
        if (loop != null) {
            super.finish(frame, batch);
        }
    }

    @Override
    void interpret(Batch batch) {
        VirtualMachine virtualMachine = batch.virtualMachine;
        double[] numbers = batch.numbers;
        JSValue[] values = batch.values;
        JSContext context = virtualMachine.context;
        JSIterator.Ahead next = batch.items;
        JSNativeCallback.Pure[] targets = new JSNativeCallback.Pure[calls];
        JSObject global = context.getGlobalObject();
        JSObject source = batch.source;
        Step[] stores = new Step[this.stores];
        int[] slots = new int[this.stores];
        int pending = 0;
        Step[] steps = this.steps;
        int limit = batch.limit;
        int count = batch.count;
        int position = 0;
        int budget = virtualMachine.interruptCounter;
        RandomNumbers generator = this.generator;
        // Where the generator is after the completed iterations.
        long first = generator == null ? 0 : generator.getFirst();
        long second = generator == null ? 0 : generator.getSecond();
        try {
            iteration : while (count < limit && (loop == null || isInRange(numbers))) {
                budget = virtualMachine.interruptCounter;
                if (counterValue) {
                    values[loop.counter()] = JSNumber.of(numbers[loop.counter()]);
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
                            // The target stays the same for a batch in these cases, because no step can change a
                            // binding, and the decoder allows no store under the name of a method that the plan calls.
                            boolean stable = step.stable() || receiver instanceof JSString;
                            JSNativeCallback.Pure target = stable ? targets[step.site()] : null;
                            if (target == null) {
                                target = step.resolve(context, receiver, values);
                                if (target == null || step.expected() && target instanceof JSNativeCallback.Read) {
                                    // A store into a collection that this iteration has not made yet can matter.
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
                        case NEXT :
                            result = iteratesNumbers
                                    ? JSArray.fromDenseNumber(batch.itemNumbers[count])
                                    : next.values()[count];
                            break;
                        case NEXT_SECOND :
                            result = next.seconds()[count];
                            break;
                        case BranchingValueLoop.TYPEOF :
                            result = OpcodeHandler.typeofString(JSTypeChecking.typeof(values[step.left()]));
                            break;
                        case CREATE :
                            result = creations[step.site()].create(context, step.left(), step.unboxed(), numbers,
                                    values);
                            break;
                        case DISTINCT :
                            if (step.expected()
                                    ? JSTypedArray.overlaps(values[step.left()], values[step.right()])
                                    : JSTypedArray.sharesElements(values[step.left()], values[step.right()])) {
                                break iteration;
                            }
                            continue;
                        case APPEND :
                            // Only the code of a built-in, which this method never runs, hides the length.
                            if (step.unboxed()
                                    ? !append(values[step.left()], numbers[step.right()])
                                    : !append(values[step.left()], values[step.right()])) {
                                break iteration;
                            }
                            continue;
                        case LINK :
                            stores[pending++] = step;
                            continue;
                        case PUT_ELEMENT :
                            if (step.intrinsic() instanceof NumberStore store
                                    ? !acceptsNumber(store, values[step.left()], numbers[step.right()], source)
                                    : !acceptsElement(values[step.left()], numbers[step.right()],
                                            step.unboxed() ? null : values[step.second()], source)) {
                                break iteration;
                            }
                            stores[pending++] = step;
                            continue;
                        case PUT_ITEM :
                            if (!acceptsItem(context, step.field(), writes[step.site()], values[step.left()],
                                    step.unboxed() ? null : values[step.right()], source)) {
                                break iteration;
                            }
                            virtualMachine.checkExecutionInterrupt();
                            stores[pending++] = step;
                            continue;
                        case PUT_VALUE : {
                            int slot = step.intrinsic() instanceof PrivateField field
                                    ? field.findSlot(values[step.left()])
                                    : findSlot(step.field(), values[step.left()], global);
                            if (slot < 0) {
                                break iteration;
                            }
                            slots[pending] = slot;
                            stores[pending++] = step;
                            continue;
                        }
                        case COMMIT :
                            commit(context, stores, slots, pending, numbers, values);
                            pending = 0;
                            if (records) {
                                batch.keepMatches();
                            }
                            continue;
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
                if (loop != null) {
                    numbers[loop.counter()] += loop.increment();
                }
                count++;
                if (generator != null) {
                    first = generator.getFirst();
                    second = generator.getSecond();
                }
            }
            if (count < limit && (loop == null || isInRange(numbers))) {
                // The interpreter repeats this iteration and charges all of it.
                virtualMachine.interruptCounter = budget;
            }
        } finally {
            batch.count = count;
            batch.position = position;
            if (generator != null) {
                generator.restore(first, second);
            }
        }
    }

    /** Whether a variable belongs to the test of a counted loop, which needs it as a number in any case. */
    private boolean isHeader(Input input) {
        return loop != null && (input.register() == loop.counter() || input.register() == loop.limit());
    }

    /** Whether the test of a counted loop holds. */
    private boolean isInRange(double[] numbers) {
        return Interpreter.compare(loop.comparison(), numbers[loop.counter()], numbers[loop.limit()]);
    }

    @Override
    void settle(Batch batch) {
        int count = batch.count;
        if (loop != null && !isInRange(batch.numbers)) {
            finished = true;
            return;
        }
        if (count == batch.limit) {
            if (iterates && count < window) {
                // Without another value the loop is over, unless the next one takes script to read.
                finished = true;
            } else if (count < Interpreter.BACKWARD_JUMPS_PER_POLL) {
                returnsSoon = true;
                window = Math.min(2 * window, Interpreter.BACKWARD_JUMPS_PER_POLL);
            }
            return;
        }
        Step last = steps[batch.position];
        if (last.opcode() == BranchingValueLoop.EXIT && last.expected()) {
            finished = true;
        } else {
            settleFailure(count);
        }
    }

    @Override
    void settleFailure(int completed) {
        super.settleFailure(completed);
        if (completed >= MIN_PROGRESS) {
            returnsSoon = true;
            window = Math.min(2 * completed, Interpreter.BACKWARD_JUMPS_PER_POLL);
        }
    }

    @Override
    boolean start(StackFrame frame, int sp, Batch batch) {
        for (Input input : inputs) {
            if (!input.load(frame, batch.numbers, batch.values)) {
                if (input.required()) {
                    mismatch = isHeader(input) ? null : input.explain(frame);
                    return false;
                }
                // A path that needs the value finds no reference in its register.
                noteOtherFunction(input, frame);
            }
        }
        if (!computeInvariants(batch.virtualMachine.context, batch.numbers, batch.values)) {
            return false;
        }
        if (records) {
            batch.recordMatches();
        }
        if (iterates) {
            JSIterator iterator = (JSIterator) frame.stack()[sp - NumericLoop.Iteration.RECORD_SIZE];
            batch.iterator = iterator;
            if (iteratesNumbers) {
                batch.itemNumbers = iterator.peekNumbers(window);
                batch.limit = batch.itemNumbers.length;
            } else {
                batch.items = iterator.peek(window);
                batch.limit = batch.items.count();
            }
            batch.source = iterator.getSource();
        }
        return true;
    }

    /**
     * Whether an object takes an element. The collection that the loop iterates must not change.
     *
     * @param value
     *            the element, or null for an unboxed number
     */
    public static boolean acceptsElement(JSValue receiver, double key, JSValue value, JSObject source) {
        int index = (int) key;
        if (index != key || index < 0) {
            return false;
        }
        if (receiver instanceof JSArray array) {
            return array.acceptsDenseElement(index) && !changesSource(array, source);
        }
        if (receiver instanceof JSTypedArray array) {
            return (value == null || value instanceof JSNumber) && array.acceptsNumber(index)
                    && !JSTypedArray.sharesElements(array, source);
        }
        return receiver instanceof JSObject object && object.acceptsElement(index) && !changesSource(object, source);
    }

    /** Whether a call still runs the store that the plan has for it, and the collection takes the item. */
    public static boolean acceptsItem(JSContext context, JSPropertyCache field, JSNativeCallback.Write write,
            JSValue receiver, JSValue first, JSObject source) {
        return findsStore(context, field, write, receiver) && acceptsItem(write, receiver, first, source);
    }

    /**
     * Whether a collection takes an item. The one that the loop iterates must not change. A null first argument denotes
     * an unboxed number, which passes the same check as any JSNumber.
     */
    public static boolean acceptsItem(JSNativeCallback.Write write, JSValue receiver, JSValue first, JSObject source) {
        return !changesSource(receiver, source) && write.accepts(receiver, first);
    }

    /** Whether a view takes a number. The collection that the loop iterates can have the same buffer. */
    public static boolean acceptsNumber(NumberStore store, JSValue receiver, double place, JSObject source) {
        return store.accepts(receiver, place) && (int) place == place
                && (source == null || !JSTypedArray.sharesElements(receiver, source));
    }

    /** Append an element for {@link #APPEND}. Return false if the array does not take it. */
    public static boolean append(JSValue receiver, double number) {
        return ((JSArray) receiver).appendDenseNumber(number);
    }

    public static boolean append(JSValue receiver, JSValue value) {
        return ((JSArray) receiver).tryAppendDense(null, value) != null;
    }

    /**
     * Whether a store can change what a loop has read ahead from the collection that it iterates. That is the case for
     * the collection itself. A hole only reads as undefined as long as nothing that an array inherits from has the
     * element.
     *
     * @param source
     *            the collection, or null if the loop has none
     */
    static boolean changesSource(JSValue receiver, JSObject source) {
        return receiver == source || source instanceof JSArray && JSTypedArray.sharesElements(source, receiver);
    }

    /** Append an element to an array that nothing reads before {@link ArrayOperation#PUBLISH_RESULT}. */
    public static boolean collect(JSValue receiver, double number) {
        return ((JSArray) receiver).appendHiddenNumber(number);
    }

    public static boolean collect(JSValue receiver, JSValue value) {
        return ((JSArray) receiver).appendHidden(value);
    }

    /** Where an object has the property that a store replaces, or -1. A global can have a register. */
    public static int findSlot(JSPropertyCache field, JSValue receiver, JSObject global) {
        return receiver instanceof JSObject object && object != global ? field.findReplaced(object) : -1;
    }

    /** Whether a call of a method still runs the store that the plan has for it. */
    public static boolean findsStore(JSContext context, JSPropertyCache field, JSNativeCallback.Write write,
            JSValue receiver) {
        return field.get(context, receiver) instanceof JSNativeFunction function
                && function.canCallDirect(context, write);
    }

    /** Register an object that a call of a {@link JSNativeCallback.Linking} method has created. */
    public static void link(JSValue receiver, JSValue created) {
        ((JSNativeCallback.Linked) created).link(receiver);
    }

    /** Check the receiver of the only store of a loop. The iterated collection must not change. */
    public static int prepareStore(JSNativeCallback.Write write, JSValue receiver, JSObject source) {
        return write.type().isInstance(receiver) && !changesSource(receiver, source)
                ? ((JSNativeCallback.PreparedStore) write.store()).prepare(receiver)
                : -1;
    }

    /** Store an element that {@link #acceptsElement} has allowed. */
    public static void putElement(JSValue receiver, double key, double number) {
        int index = (int) key;
        if (receiver instanceof JSTypedArray array) {
            array.setElement(index, number);
        } else if (receiver instanceof JSArray array
                ? !array.setDenseNumber(index, number) && !array.fillHole(index, number)
                : !JSObject.replaceElement(receiver, index, number)) {
            putElement(receiver, key, JSNumber.of(number));
        }
    }

    public static void putElement(JSValue receiver, double key, JSValue value) {
        if (receiver instanceof JSTypedArray) {
            putElement(receiver, key, ((JSNumber) value).value());
            return;
        }
        int index = (int) key;
        if (!(receiver instanceof JSArray array)) {
            ((JSObject) receiver).storeElement(index, value);
        } else if (!array.setDenseElement(index, value)) {
            array.set(index, value);
        }
    }

    /** Make a store that {@link #acceptsItem} has allowed. */
    public static void putItem(JSContext context, JSNativeCallback.Write write, JSValue receiver, JSValue first,
            JSValue second) {
        if (write.store().put(null, receiver, first, second) == null) {
            write.call(context, receiver, first);
        }
    }

    /** Store the value of a property that an object has. Its layout has not changed since the slot was found. */
    public static void replace(JSValue receiver, int slot, JSValue value) {
        JSObject.PROPERTY_LAYOUT.replace((JSObject) receiver, slot, value);
    }

    /** The only store in this iteration. Its binding accepts a primitive numeric argument. */
    public static boolean tryPutItem(JSNativeCallback.Write write, JSValue receiver, double value, JSObject source) {
        return !changesSource(receiver, source) && write.type().isInstance(receiver)
                && ((JSNativeCallback.NumericStore) write.store()).putNumber(receiver, value);
    }

    /** Make a store unless the collection does not take the item. It must be the only one of its iteration. */
    public static boolean tryPutItem(JSNativeCallback.Write write, JSValue receiver, JSValue first, JSValue second,
            JSObject source) {
        return !changesSource(receiver, source) && write.tryStore(receiver, first, second) != null;
    }

    /** Store a number in place of another one if an array keeps them unboxed. */
    public static boolean tryPutNumber(JSValue receiver, int index, double number, JSObject source) {
        return receiver instanceof JSArray array && array != source && array.setDenseNumber(index, number);
    }

    /** Store a value in place of another one if an array keeps references. */
    public static boolean tryPutReference(JSValue receiver, int index, JSValue value, JSObject source) {
        return receiver instanceof JSArray array && array != source && array.replaceReference(index, value);
    }
}
