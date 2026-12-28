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

import com.caoccao.qjs4j.compilation.compiler.BytecodeEmitter;
import com.caoccao.qjs4j.core.JSArray;
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSIterator;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSRuntimeOptions;
import com.caoccao.qjs4j.core.JSTypedArray;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.value.JSCatchOffset;
import com.caoccao.qjs4j.vm.CallStack;
import com.caoccao.qjs4j.vm.Interpreter;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.function.FunctionTemplate;
import com.caoccao.qjs4j.vm.numeric.NumericLoop;
import com.caoccao.qjs4j.vm.numeric.NumericLoopDecoder;
import com.caoccao.qjs4j.vm.opcode.Opcode;
import com.caoccao.qjs4j.vm.opcode.OpcodeCodes;

/**
 * The loop of a built-in that calls a function for each element of an array, such as {@code reduce} or {@code filter}.
 * The built-in is written in Java, so its loop and the callback are two pieces of code with a call in between. Here the
 * loop exists a second time as bytecode, for the same register plans as the loops of a script. A plan contains the code
 * of the function that its loop calls, and a hot one becomes a single JVM method. V8 inlines a callback into the loop
 * of a built-in in the same way.
 * <p>
 * No interpreter runs this bytecode. The built-in asks a {@link Traversal} for the next elements, which runs whatever
 * the plan covers. The element at which it stops, for example a hole or one for which the callback throws, is the next
 * one for the Java code. No step of its iteration has had an effect.
 * <p>
 * A plan depends on the callback, so each function template keeps the loops that have called it. The loops of its
 * closures share them. They hold no object of a script.
 */
public final class CallbackLoop {
    /** The work of an ordinary call, in steps of a plan. */
    private static final int CALL_WORK = 16;
    private static final int CALLBACK = 0;
    /** The number of values in {@link #RESULT}. */
    private static final int COUNT = 1;
    private static final int ELEMENT = 2;
    private static final int INDEX = 3;
    /** The most iterations of a plan at a time. The code around a loop costs as much as many short iterations. */
    private static final int INTERVAL = ValueLoop.MAX_BATCH;
    private static final int LIMIT = 4;
    private static final int LOCAL_COUNT = 8;
    private static final int MAX_BALANCE = 8 * ValueLoop.MIN_PROGRESS;
    /** The elements that pay for the start of a plan. */
    private static final int MIN_LENGTH = 2;
    private static final int RECEIVER = 5;
    private static final int RESULT = 6;
    private static final int SOURCE = 7;

    /**
     * What the plan has done lately: the iterations it has completed, less what each stop in between costs. As long as
     * there is something left, it goes on right after an element that it does not cover, such as a hole.
     */
    private int balance = MAX_BALANCE;
    /** The loop as bytecode, or null before it is hot. */
    private Code code;
    /** Whether {@link #plan} is up to date. */
    private boolean decoded;
    private final ValueLoop.Doubts doubts = new ValueLoop.Doubts();
    private final Form form;
    private final boolean hasReceiver;
    /** The next loop with the same callback. */
    public final CallbackLoop next;
    private final boolean numeric;
    ValueLoop plan;
    private final boolean reverse;
    /** Whether an iteration of the last run needs the Java code. */
    private boolean stopped;
    /**
     * Whether the results of a traversal have been others than numbers. The plan depends on how an array holds them.
     */
    private boolean storesReferences;
    /** The work of one ordinary iteration. */
    private final int weight;
    /** The work that the Java code has done so far. */
    private long work;

    /**
     * @param callback
     *            the function that the loop calls
     * @param hasReceiver
     *            whether the built-in decides what the function has as {@code this}
     * @param numeric
     *            whether all elements are numbers, apart from holes
     */
    public CallbackLoop(Form form, boolean reverse, boolean hasReceiver, boolean numeric, FunctionTemplate callback,
            CallbackLoop next) {
        this.form = form;
        this.reverse = reverse;
        this.hasReceiver = hasReceiver;
        this.numeric = numeric;
        this.next = next;
        storesReferences = form == Form.SELECT && !numeric;
        weight = CALL_WORK + callback.bytecode.getLength() / OpcodeCodes.SIZE_U16;
    }

    private Code createCode() {
        return isIteration() ? createIterationCode() : createCountedCode();
    }

    private Code createCountedCode() {
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitGetLocal(INDEX);
        emitter.emitGetLocal(LIMIT);
        emitter.emitOpcode(reverse ? Opcode.GT : Opcode.LT);
        int exit = emitter.emitJump(Opcode.IF_FALSE);
        int found = emitBody(emitter);
        int end = emitter.currentOffset();
        emitter.emitIntOperand(reverse ? Opcode.DEC_LOC : Opcode.INC_LOC, INDEX);
        int jump = emitter.currentOffset();
        emitter.patchJump(emitter.emitJump(Opcode.GOTO), 0);
        emitter.patchJump(exit, emitter.currentOffset());
        if (found >= 0) {
            emitter.patchJump(found, emitter.currentOffset());
        }
        emitter.emitOpcode(Opcode.RETURN_UNDEF);
        FunctionTemplate template = new FunctionTemplate(emitter.build(LOCAL_COUNT));
        return new Code(template, NumericLoopDecoder.decodeHeader(template.bytecode, 0, jump), end);
    }

    /**
     * The loop that {@code for (const element of iterator)} would be. It calls the function with the value and the key
     * of an entry, or collects the results for the elements and their indices.
     */
    private Code createIterationCode() {
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitIntOperand(Opcode.FOR_OF_NEXT, 0);
        int exit = emitter.emitJump(Opcode.IF_TRUE);
        emitter.emitIntOperand(Opcode.SET_LOC_UNINITIALIZED, ELEMENT);
        emitter.emitPutLocal(ELEMENT);
        if (form == Form.VISIT_ENTRIES) {
            emitCallee(emitter);
            for (int i = 1; i >= 0; i--) {
                emitter.emitGetLocal(ELEMENT);
                emitter.emitPushConstant(JSNumber.of(i));
                emitter.emitOpcode(Opcode.GET_ARRAY_EL);
            }
            emitter.emitGetLocal(SOURCE);
            emitter.emitIntOperand(Opcode.CALL, 3);
            emitter.emitOpcode(Opcode.DROP);
        } else {
            emitter.emitGetLocal(RESULT);
            emitter.emitGetLocal(COUNT);
            emitCallee(emitter);
            emitter.emitGetLocal(ELEMENT);
            emitter.emitGetLocal(INDEX);
            emitter.emitIntOperand(Opcode.CALL, 2);
            emitter.emitOpcode(Opcode.PUT_ARRAY_EL);
            emitter.emitOpcode(Opcode.DROP);
            emitter.emitIntOperand(Opcode.INC_LOC, COUNT);
            emitter.emitIntOperand(Opcode.INC_LOC, INDEX);
        }
        int jump = emitter.currentOffset();
        emitter.patchJump(emitter.emitJump(Opcode.GOTO), 0);
        emitter.patchJump(exit, emitter.currentOffset());
        emitter.emitOpcode(Opcode.RETURN_UNDEF);
        return new Code(new FunctionTemplate(emitter.build(LOCAL_COUNT)), null, jump);
    }

    /** Emit one iteration. Return the jump out of the loop to patch, or -1. */
    private int emitBody(BytecodeEmitter emitter) {
        boolean collects = form == Form.COLLECT;
        boolean stores = collects || form == Form.STORE;
        if (stores) {
            emitter.emitGetLocal(RESULT);
            emitter.emitGetLocal(collects ? COUNT : INDEX);
        }
        if (form == Form.SELECT) {
            emitter.emitIntOperand(Opcode.SET_LOC_UNINITIALIZED, ELEMENT);
            emitElement(emitter);
            emitter.emitPutLocal(ELEMENT);
        }
        emitCallee(emitter);
        if (form == Form.REDUCE) {
            emitter.emitGetLocal(RESULT);
        }
        if (form == Form.SELECT) {
            emitter.emitGetLocal(ELEMENT);
        } else {
            emitElement(emitter);
        }
        emitter.emitGetLocal(INDEX);
        emitter.emitGetLocal(SOURCE);
        emitter.emitIntOperand(Opcode.CALL, form == Form.REDUCE ? 4 : 3);
        switch (form) {
            case FIND, FIND_FAILURE -> {
                return emitter.emitJump(form == Form.FIND ? Opcode.IF_TRUE : Opcode.IF_FALSE);
            }
            case REDUCE -> emitter.emitPutLocal(RESULT);
            case SELECT -> {
                int skip = emitter.emitJump(Opcode.IF_FALSE);
                emitter.emitGetLocal(RESULT);
                emitter.emitGetLocal(COUNT);
                emitter.emitGetLocal(ELEMENT);
                emitter.emitOpcode(Opcode.PUT_ARRAY_EL);
                emitter.emitOpcode(Opcode.DROP);
                emitter.emitIntOperand(Opcode.INC_LOC, COUNT);
                emitter.patchJump(skip, emitter.currentOffset());
            }
            default -> {
                if (stores) {
                    emitter.emitOpcode(Opcode.PUT_ARRAY_EL);
                }
                emitter.emitOpcode(Opcode.DROP);
                if (collects) {
                    emitter.emitIntOperand(Opcode.INC_LOC, COUNT);
                }
            }
        }
        return -1;
    }

    private void emitCallee(BytecodeEmitter emitter) {
        emitter.emitGetLocal(CALLBACK);
        if (hasReceiver) {
            emitter.emitGetLocal(RECEIVER);
        } else {
            emitter.emitOpcode(Opcode.UNDEFINED);
        }
    }

    private void emitElement(BytecodeEmitter emitter) {
        emitter.emitGetLocal(SOURCE);
        emitter.emitGetLocal(INDEX);
        emitter.emitOpcode(Opcode.GET_ARRAY_EL);
        if (numeric) {
            // The operator does nothing to a number, and tells the plan that it is one.
            emitter.emitOpcode(Opcode.PLUS);
        }
    }

    /**
     * Execute iterations of the plan.
     *
     * @param iterator
     *            the iterator that the loop steps, which is on the operand stack, or null
     * @param most
     *            the most iterations to complete
     * @return the number of completed iterations
     */
    private int execute(StackFrame frame, JSIterator iterator, int most) {
        stopped = true;
        if (!decoded || doubts.addFrom(plan)) {
            plan = iterator == null
                    ? ValueLoopDecoder.decode(frame, code.header, code.end, doubts)
                    : ValueLoopDecoder.decodeIteration(frame, 0, code.end, doubts, form == Form.VISIT_ENTRIES,
                            iterator.peek(1));
            decoded = true;
        }
        if (plan == null) {
            doubts.observe(false);
            return 0;
        }
        VirtualMachine virtualMachine = frame.virtualMachine;
        boolean interprets = virtualMachine.loopCompilationThreshold == Long.MAX_VALUE || plan.lacksCode();
        int limit = plan.limitBatch(interprets ? Math.min(most, Interpreter.BACKWARD_JUMPS_PER_POLL) : most);
        plan.pollEarly(virtualMachine, limit);
        boolean waits = plan.skip > 0;
        int count = plan.execute(frame, virtualMachine.valueStack.stackTop, limit, interprets);
        stopped = count < limit && !(count > 0 && plan.warmsUp());
        if (!waits) {
            balance = Math.min(balance + count, MAX_BALANCE) - (stopped ? ValueLoop.MIN_PROGRESS : 0);
            if (balance > 0) {
                plan.skip = 0;
            } else {
                balance = 0;
            }
        }
        doubts.observe(!waits && plan.skip == 0);
        return count;
    }

    /** Whether the loop steps an iterator. */
    private boolean isIteration() {
        return form == Form.COLLECT_STEPS || form == Form.VISIT_ENTRIES;
    }

    /** Whether this is the loop of a built-in with these properties. */
    public boolean isLike(Form form, boolean reverse, boolean hasReceiver, boolean numeric) {
        return this.form == form && this.reverse == reverse && this.hasReceiver == hasReceiver
                && this.numeric == numeric;
    }

    private static Traversal start(JSContext context, Form form, JSObject source, JSIterator iterator, int length,
            boolean reverse, boolean numeric, JSBytecodeFunction callback, JSValue receiver) {
        FunctionTemplate template = callback.getTemplate();
        CallbackLoop loop = template.caches.getCallbackLoop(form, reverse,
                receiver != JSUndefined.INSTANCE && !template.arrow, numeric, template);
        return new Traversal(loop, context.getVirtualMachine(), source, iterator, length, callback, receiver);
    }

    private static Traversal start(JSContext context, Form form, JSObject source, JSIterator iterator, JSValue callback,
            JSValue receiver) {
        return callback instanceof JSBytecodeFunction function
                ? start(context, form, source, iterator, Integer.MAX_VALUE, false, false, function, receiver)
                : null;
    }

    /**
     * Begin to traverse an array.
     *
     * @param source
     *            what the built-in traverses
     * @param length
     *            the number of elements
     * @param reverse
     *            whether the last element comes first
     * @param callback
     *            the function to call with an element, its index and the array, after the accumulator if there is one
     * @param receiver
     *            what the function has as {@code this}
     * @return the traversal, or null when the built-in has to do without a plan
     */
    public static Traversal start(JSContext context, Form form, JSObject source, long length, boolean reverse,
            JSValue callback, JSValue receiver) {
        if (length < MIN_LENGTH || length > Integer.MAX_VALUE || !(callback instanceof JSBytecodeFunction function)) {
            return null;
        }
        boolean numeric;
        if (source instanceof JSArray array) {
            numeric = array.hasUnboxedElements();
        } else if (source instanceof JSTypedArray array) {
            numeric = !array.hasBigIntElements();
        } else {
            return null;
        }
        return start(context, form, source, null, (int) length, reverse, numeric, function, receiver);
    }

    /**
     * Begin to traverse a map or a set.
     *
     * @param entries
     *            an iterator over the entries of the collection, which no script can reach. Each
     *            {@linkplain Traversal#step step} moves it, and so does the built-in with each element of its own.
     * @param callback
     *            the function to call with a value, its key and the collection
     * @return the traversal, or null when the built-in has to do without a plan
     */
    public static Traversal startEntries(JSContext context, JSObject source, JSIterator entries, JSValue callback,
            JSValue receiver) {
        return start(context, Form.VISIT_ENTRIES, source, entries, callback, receiver);
    }

    /**
     * Begin to collect results for what an iterator gives.
     *
     * @param iterator
     *            an iterator that {@linkplain JSIterator#canPeek() can read ahead} and gives no pairs
     * @param callback
     *            the function to call with each element and its index
     * @return the traversal, or null when the built-in has to do without a plan
     */
    public static Traversal startSteps(JSContext context, JSIterator iterator, JSValue callback, JSValue receiver) {
        return start(context, Form.COLLECT_STEPS, null, iterator, callback, receiver);
    }

    /** The bytecode of a loop, its test and where its step begins. */
    private record Code(FunctionTemplate template, NumericLoopDecoder.Header header, int end) {
    }

    /** What a built-in does with the results of its callback. */
    public enum Form {
        /** Keep them all. The built-in gets them from {@link Traversal#getResults()}. */
        COLLECT,
        /** Keep them all like {@link #COLLECT}. An iterator gives the elements. */
        COLLECT_STEPS,
        /** Stop at the first one that is true. */
        FIND,
        /** Stop at the first one that is false. */
        FIND_FAILURE,
        /** Pass each one to the next call. */
        REDUCE,
        /** Keep the elements for which they are true. */
        SELECT,
        /** Store each one into {@link Traversal#setResult an array} at the index of its element. */
        STORE,
        /** Nothing. */
        VISIT,
        /** Nothing. An iterator gives the elements, which are pairs of a key and a value. */
        VISIT_ENTRIES
    }

    /** One run of a loop. */
    public static final class Traversal {
        /** The most elements that {@link #step} takes from an iterator. */
        public static final int MAX_STEPS = Interpreter.BACKWARD_JUMPS_PER_POLL;
        private final JSValue callback;
        /** The variables of the loop, or null before the first run of a plan. */
        private StackFrame frame;
        /** What gives the elements instead of an array, or null. */
        private final JSIterator iterator;
        private final int limit;
        private final CallbackLoop loop;
        /** The calls of {@link #run} until the loop tries its plan again. */
        private int pause;
        private final JSValue receiver;
        private JSValue result;
        private final JSObject source;
        private final VirtualMachine virtualMachine;

        private Traversal(CallbackLoop loop, VirtualMachine virtualMachine, JSObject source, JSIterator iterator,
                int length, JSValue callback, JSValue receiver) {
            this.loop = loop;
            this.virtualMachine = virtualMachine;
            this.source = source;
            this.iterator = iterator;
            this.callback = callback;
            this.receiver = receiver;
            limit = loop.reverse ? -1 : length;
        }

        private StackFrame createFrame() {
            if (loop.code == null) {
                loop.code = loop.createCode();
            }
            JSValue[] locals = new JSValue[LOCAL_COUNT];
            locals[CALLBACK] = callback;
            locals[LIMIT] = JSNumber.of(limit);
            locals[RECEIVER] = receiver;
            locals[SOURCE] = source;
            return new StackFrame(virtualMachine, loop.code.template, locals);
        }

        private long execute(long index, int most) {
            CallbackLoop loop = this.loop;
            int remaining = (int) Math.min(most, loop.reverse ? index - limit : limit - index);
            if (remaining <= 0) {
                return index;
            }
            pause = Interpreter.BACKWARD_JUMPS_PER_POLL - 1;
            if (!isHot()) {
                loop.work += (long) Math.min(remaining, Interpreter.BACKWARD_JUMPS_PER_POLL) * loop.weight;
                return index;
            }
            if (virtualMachine.pendingException != null || virtualMachine.context.hasPendingException()) {
                return index;
            }
            if (frame == null) {
                frame = createFrame();
            }
            if (loop.form == Form.COLLECT || loop.form == Form.COLLECT_STEPS || loop.form == Form.SELECT) {
                if (result == null || ((JSArray) result).getLength() < remaining) {
                    result = JSArray.createBuffer(virtualMachine.context, remaining, !loop.storesReferences);
                }
            }
            JSValue[] locals = frame.locals;
            locals[COUNT] = JSNumber.of(0);
            locals[INDEX] = JSNumber.of(index);
            locals[RESULT] = result;
            int count = iterator == null ? loop.execute(frame, null, remaining) : iterate(remaining);
            result = locals[RESULT];
            if (!loop.stopped) {
                pause = 0;
            } else if (loop.balance > 0) {
                // The plan can continue after the element at which it has stopped.
                pause = 1;
            }
            return loop.reverse ? index - count : index + count;
        }

        /** The number of values that the last call of {@link #run} has collected. */
        public int getCount() {
            return (int) ((JSNumber) frame.locals[COUNT]).value();
        }

        /** What the last call of the callback has returned, for the next one. */
        public JSValue getResult() {
            return result;
        }

        /** An array that begins with the values that the last call of {@link #run} has collected. */
        public JSArray getResults() {
            JSArray results = (JSArray) result;
            if (!loop.storesReferences && !results.hasUnboxedElements()) {
                loop.storesReferences = true;
                loop.decoded = false;
            }
            return results;
        }

        /** Whether the loop has done enough work for a plan. Without generated code, the steps of the plan run. */
        private boolean isHot() {
            return loop.work >= Math.min(virtualMachine.loopCompilationThreshold,
                    JSRuntimeOptions.DEFAULT_LOOP_COMPILATION_THRESHOLD);
        }

        /** Whether the next call of {@link #run} tries the plan. If not, it handles no element. */
        public boolean isReady() {
            return pause == 0 && isHot();
        }

        /** Execute iterations with the iterator where the plan of a {@code for...of} loop finds it. */
        private int iterate(int most) {
            CallStack stack = virtualMachine.valueStack;
            int top = stack.stackTop;
            if (stack.stack.length - top < NumericLoop.Iteration.RECORD_SIZE) {
                return 0;
            }
            stack.push(iterator);
            stack.push(JSUndefined.INSTANCE);
            stack.pushStackValue(JSCatchOffset.ITERATOR_CLOSE_MARKER);
            try {
                return loop.execute(frame, iterator, most);
            } finally {
                stack.drop(stack.stackTop - top);
            }
        }

        /**
         * Handle elements from an index on as far as the plan goes, which is one interval at most. The next call can
         * continue. After a result of an ordinary call, {@link #setResult} comes first.
         *
         * @return the index of the first element that is left. If it is the same as before, it is time for the ordinary
         *         way to handle one.
         */
        public long run(long index) {
            return run(index, INTERVAL);
        }

        /**
         * @param most
         *            the most elements to handle, which must not be more than one interval
         */
        public long run(long index, int most) {
            if (pause > 0) {
                pause--;
                return index;
            }
            return execute(index, most);
        }

        /** Give {@link Form#REDUCE} what the first call gets, or {@link Form#STORE} the array to store into. */
        public void setResult(JSValue result) {
            this.result = result;
        }

        /**
         * Handle the next elements of the iterator as far as the plan goes.
         *
         * @param index
         *            the index of the first one
         * @param most
         *            the most elements to handle, which must not be more than {@link #MAX_STEPS}
         * @return the number of elements
         */
        public int step(long index, int most) {
            return (int) (run(index, most) - index);
        }
    }
}
