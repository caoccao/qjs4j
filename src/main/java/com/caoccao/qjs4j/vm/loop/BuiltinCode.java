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

import com.caoccao.qjs4j.builtins.array.ArrayChange;
import com.caoccao.qjs4j.compilation.compiler.BytecodeEmitter;
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSNativeCallback;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSSymbol;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.iterator.CollectionType;
import com.caoccao.qjs4j.vm.opcode.Opcode;

import java.util.Map;

/**
 * What a built-in that calls a function for each element of a collection would look like as a script. The plan of a
 * loop that calls the built-in goes on in this code, and from there in the code of the function, as it does for the
 * calls of script functions. So the steps of {@code list.find(item => item.id === id)} become a part of the loop around
 * it. V8 inlines these built-ins into the code of their callers in the same way.
 * <p>
 * A sort is such code as well. Its function compares two elements of a copy, which the built-in would sort in the same
 * way. The code has {@linkplain SortStep steps} for what it does with the copy as a whole.
 * <p>
 * Only a plan uses this code. A guard fails where an array has a hole that the code does not expect or is no array at
 * all, where a callback has made it shorter, or where an array of another class is due, and the interpreter then calls
 * the built-in itself. The code need not handle any of that.
 *
 * @param type
 *            what the built-in goes through
 */
public record BuiltinCode(Kind kind, CollectionType type) {
    /** The parameter after the callback: what it has as {@code this}, or the first value of an accumulator. */
    private static final int ARGUMENT = 1;
    private static final int CALLBACK = 0;
    private static final int ELEMENT = 2;
    /** Where the part of a sorted array ends in which an element belongs. */
    private static final int HIGH = 8;
    private static final int INDEX = 3;
    /**
     * An element of an array that the callback has returned to {@link Kind#FLAT_MAP}, an entry of a map, or an index
     * between {@link #LOW} and {@link #HIGH}.
     */
    private static final int ITEM = 4;
    private static final int LIMIT = 5;
    private static final int LOCAL_COUNT = 10;
    /** Where that part begins. */
    private static final int LOW = 9;
    private static final int PARAMETERS = 2;
    /**
     * The local with the new array or the accumulator. The plan creates the array before the code begins, unless it is
     * the copy that a sort works on.
     */
    static final int RESULT = 6;
    private static final int SOURCE = 7;
    /** What the code does without instructions, by the constants that stand for it. */
    private static final Map<JSValue, JSNativeCallback.Pure> STEPS = Map.of(new JSSymbol("copy"), SortStep.COPY,
            new JSSymbol("exchange"), ArrayChange.EXCHANGE, new JSSymbol("move"), SortStep.MOVE);

    /** The array gets another element. The index is only there for the instruction. */
    private void append(BytecodeEmitter emitter, Runnable value) {
        emitter.emitGetLocal(RESULT);
        emitter.emitGetLocal(INDEX);
        value.run();
        emitter.emitOpcode(Opcode.DEFINE_ARRAY_EL);
        emitter.emitOpcode(Opcode.DROP);
        emitter.emitOpcode(Opcode.DROP);
    }

    private void call(BytecodeEmitter emitter) {
        emitter.emitGetLocal(CALLBACK);
        if (reduces()) {
            emitter.emitOpcode(Opcode.UNDEFINED);
            emitter.emitGetLocal(RESULT);
        } else {
            emitter.emitGetLocal(ARGUMENT);
        }
        emitter.emitGetLocal(ELEMENT);
        emitter.emitGetLocal(INDEX);
        emitter.emitGetLocal(SOURCE);
        emitter.emitIntOperand(Opcode.CALL, reduces() ? 4 : 3);
    }

    /**
     * Create a function with the code, which no script ever sees.
     *
     * @param count
     *            the number of arguments of the call. An accumulator starts with the first element if there is no other
     *            value for it.
     * @param holes
     *            whether to expect holes in the array, for a built-in that {@linkplain #skipsHoles leaves them out}
     */
    JSBytecodeFunction createFunction(JSContext context, int count, boolean holes) {
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitOpcode(Opcode.PUSH_THIS);
        emitter.emitPutLocal(SOURCE);
        if (type.isKeyed()) {
            emitEntries(emitter);
            return createFunction(context, emitter);
        }
        if (sorts()) {
            emitSort(emitter);
            return createFunction(context, emitter);
        }
        emitter.emitGetLocal(SOURCE);
        emitter.emitOpcodeAtom(Opcode.GET_FIELD, "length");
        emitter.emitPutLocal(LIMIT);
        if (isReverse()) {
            emitter.emitGetLocal(LIMIT);
            emitter.emitOpcode(Opcode.DEC);
        } else {
            emitter.emitPushConstant(JSNumber.of(0));
        }
        emitter.emitPutLocal(INDEX);
        if (reduces()) {
            if (count > ARGUMENT) {
                emitter.emitGetLocal(ARGUMENT);
                emitter.emitPutLocal(RESULT);
            } else {
                // The interpreter throws the error for an array without elements. No plan has this instruction.
                emitter.emitGetLocal(LIMIT);
                int filled = emitter.emitJump(Opcode.IF_TRUE);
                emitter.emitOpcode(Opcode.UNDEFINED);
                emitter.emitOpcode(Opcode.THROW);
                emitter.patchJump(filled, emitter.currentOffset());
                readElement(emitter, SOURCE, INDEX, RESULT);
                step(emitter);
            }
        }
        int start = emitter.currentOffset();
        emitter.emitGetLocal(INDEX);
        if (isReverse()) {
            emitter.emitPushConstant(JSNumber.of(0));
            emitter.emitOpcode(Opcode.GTE);
        } else {
            emitter.emitGetLocal(LIMIT);
            emitter.emitOpcode(Opcode.LT);
        }
        int exit = emitter.emitJump(Opcode.IF_FALSE);
        int hole = -1;
        if (holes) {
            emitter.emitGetLocal(INDEX);
            emitter.emitGetLocal(SOURCE);
            emitter.emitOpcode(Opcode.IN);
            hole = emitter.emitJump(Opcode.IF_FALSE);
        }
        readElement(emitter, SOURCE, INDEX, ELEMENT);
        emitBody(emitter);
        if (holes) {
            emitter.patchJump(hole, emitter.currentOffset());
        }
        step(emitter);
        emitter.patchJump(emitter.emitJump(Opcode.GOTO), start);
        emitter.patchJump(exit, emitter.currentOffset());
        switch (kind) {
            case EVERY, SOME -> emitter.emitOpcode(kind == Kind.EVERY ? Opcode.PUSH_TRUE : Opcode.PUSH_FALSE);
            case FIND_INDEX, FIND_LAST_INDEX -> emitter.emitPushConstant(JSNumber.of(-1));
            case FILTER, FLAT_MAP, MAP, REDUCE, REDUCE_RIGHT -> emitter.emitGetLocal(RESULT);
            default -> emitter.emitOpcode(Opcode.UNDEFINED);
        }
        emitter.emitOpcode(Opcode.RETURN);
        return createFunction(context, emitter);
    }

    private JSBytecodeFunction createFunction(JSContext context, BytecodeEmitter emitter) {
        JSBytecodeFunction function = new JSBytecodeFunction(context, emitter.build(LOCAL_COUNT), "", PARAMETERS, null,
                null, false, false, false, false, true, null);
        if (!findsHoles()) {
            function.getTemplate().caches.markSkipsHoles();
        }
        return function;
    }

    /** Whether the built-in returns a new array. */
    boolean createsArray() {
        return kind == Kind.FILTER || kind == Kind.FLAT_MAP || kind == Kind.MAP;
    }

    /** Emit the call of the callback and what becomes of its result. */
    private void emitBody(BytecodeEmitter emitter) {
        switch (kind) {
            case FLAT_MAP -> {
                // The loop makes sure that there is an array to go through.
                call(emitter);
                emitLoop(emitter, () -> append(emitter, () -> emitter.emitGetLocal(ITEM)));
            }
            case FOR_EACH -> {
                call(emitter);
                emitter.emitOpcode(Opcode.DROP);
            }
            case MAP -> append(emitter, () -> call(emitter));
            case REDUCE, REDUCE_RIGHT -> {
                call(emitter);
                emitter.emitPutLocal(RESULT);
            }
            default -> {
                call(emitter);
                int next = emitter.emitJump(kind == Kind.EVERY ? Opcode.IF_TRUE : Opcode.IF_FALSE);
                if (kind == Kind.FILTER) {
                    append(emitter, () -> emitter.emitGetLocal(ELEMENT));
                } else {
                    switch (kind) {
                        case EVERY, SOME ->
                            emitter.emitOpcode(kind == Kind.SOME ? Opcode.PUSH_TRUE : Opcode.PUSH_FALSE);
                        case FIND, FIND_LAST -> emitter.emitGetLocal(ELEMENT);
                        default -> emitter.emitGetLocal(INDEX);
                    }
                    emitter.emitOpcode(Opcode.RETURN);
                }
                emitter.patchJump(next, emitter.currentOffset());
            }
        }
    }

    /** Emit the calls for the entries of a map or a set. The value comes first, and a set has it as its key, too. */
    private void emitEntries(BytecodeEmitter emitter) {
        emitter.emitGetLocal(SOURCE);
        emitLoop(emitter, () -> {
            emitter.emitGetLocal(CALLBACK);
            emitter.emitGetLocal(ARGUMENT);
            for (int part = 1; part >= 0; part--) {
                emitter.emitGetLocal(ITEM);
                if (type == CollectionType.MAP) {
                    emitter.emitPushConstant(JSNumber.of(part));
                    emitter.emitOpcode(Opcode.GET_ARRAY_EL);
                }
            }
            emitter.emitGetLocal(SOURCE);
            emitter.emitIntOperand(Opcode.CALL, 3);
            emitter.emitOpcode(Opcode.DROP);
        });
        emitter.emitOpcode(Opcode.UNDEFINED);
        emitter.emitOpcode(Opcode.RETURN);
    }

    /** Emit a loop that iterates the value on the operand stack and has each item in the local for it. */
    private static void emitLoop(BytecodeEmitter emitter, Runnable body) {
        emitter.emitOpcode(Opcode.FOR_OF_START);
        int start = emitter.currentOffset();
        emitter.emitIntOperand(Opcode.FOR_OF_NEXT, 0);
        int exit = emitter.emitJump(Opcode.IF_TRUE);
        emitter.emitPutLocal(ITEM);
        body.run();
        emitter.patchJump(emitter.emitJump(Opcode.GOTO), start);
        emitter.patchJump(exit, emitter.currentOffset());
        emitter.emitOpcode(Opcode.DROP);
        emitter.emitOpcode(Opcode.ITERATOR_CLOSE);
    }

    /**
     * Emit a sort by binary insertion. It makes the same comparisons in the same order as the built-in does for an
     * array of this length, because a comparison function can count them.
     */
    private void emitSort(BytecodeEmitter emitter) {
        emitStep(emitter, SortStep.COPY, SOURCE);
        emitter.emitPutLocal(RESULT);
        emitter.emitGetLocal(RESULT);
        emitter.emitOpcodeAtom(Opcode.GET_FIELD, "length");
        emitter.emitPutLocal(LIMIT);
        emitter.emitPushConstant(JSNumber.of(1));
        emitter.emitPutLocal(INDEX);
        int start = emitter.currentOffset();
        emitter.emitGetLocal(INDEX);
        emitter.emitGetLocal(LIMIT);
        emitter.emitOpcode(Opcode.LT);
        int exit = emitter.emitJump(Opcode.IF_FALSE);
        readElement(emitter, RESULT, INDEX, ELEMENT);
        emitter.emitPushConstant(JSNumber.of(0));
        emitter.emitPutLocal(LOW);
        emitter.emitGetLocal(INDEX);
        emitter.emitPutLocal(HIGH);
        int search = emitter.currentOffset();
        emitter.emitGetLocal(LOW);
        emitter.emitGetLocal(HIGH);
        emitter.emitOpcode(Opcode.ADD);
        emitter.emitPushConstant(JSNumber.of(1));
        emitter.emitOpcode(Opcode.SAR);
        emitter.emitPutLocal(ITEM);
        emitter.emitGetLocal(CALLBACK);
        emitter.emitOpcode(Opcode.UNDEFINED);
        emitter.emitGetLocal(ELEMENT);
        emitter.emitGetLocal(RESULT);
        emitter.emitGetLocal(ITEM);
        emitter.emitOpcode(Opcode.GET_ARRAY_EL);
        emitter.emitIntOperand(Opcode.CALL, 2);
        emitter.emitPushConstant(JSNumber.of(0));
        emitter.emitOpcode(Opcode.LT);
        int above = emitter.emitJump(Opcode.IF_FALSE);
        emitter.emitGetLocal(ITEM);
        emitter.emitPutLocal(HIGH);
        int below = emitter.emitJump(Opcode.GOTO);
        emitter.patchJump(above, emitter.currentOffset());
        emitter.emitGetLocal(ITEM);
        emitter.emitOpcode(Opcode.INC);
        emitter.emitPutLocal(LOW);
        emitter.patchJump(below, emitter.currentOffset());
        emitter.emitGetLocal(LOW);
        emitter.emitGetLocal(HIGH);
        emitter.emitOpcode(Opcode.LT);
        emitter.patchJump(emitter.emitJump(Opcode.IF_TRUE), search);
        emitStep(emitter, SortStep.MOVE, RESULT, INDEX, LOW);
        emitter.emitOpcode(Opcode.DROP);
        step(emitter);
        emitter.patchJump(emitter.emitJump(Opcode.GOTO), start);
        emitter.patchJump(exit, emitter.currentOffset());
        if (kind == Kind.SORT) {
            emitStep(emitter, ArrayChange.EXCHANGE, SOURCE, RESULT);
        } else {
            emitter.emitGetLocal(RESULT);
        }
        emitter.emitOpcode(Opcode.RETURN);
    }

    /**
     * Emit a step, which looks like the call of a function.
     *
     * @param locals
     *            the locals with the receiver and the arguments
     */
    private static void emitStep(BytecodeEmitter emitter, JSNativeCallback.Pure step, int... locals) {
        STEPS.forEach((constant, other) -> {
            if (other == step) {
                emitter.emitPushConstant(constant);
            }
        });
        for (int local : locals) {
            emitter.emitGetLocal(local);
        }
        emitter.emitIntOperand(Opcode.CALL, locals.length - 1);
    }

    /** The step that a constant stands for, or null. No script has such constants. */
    static JSNativeCallback.Pure findStep(JSValue constant) {
        return STEPS.get(constant);
    }

    /** Whether the callback gets undefined for a hole and for an element that it has removed. */
    private boolean findsHoles() {
        return switch (kind) {
            case FIND, FIND_INDEX, FIND_LAST, FIND_LAST_INDEX -> true;
            default -> false;
        };
    }

    private boolean isReverse() {
        return kind == Kind.FIND_LAST || kind == Kind.FIND_LAST_INDEX || kind == Kind.REDUCE_RIGHT;
    }

    private boolean reduces() {
        return kind == Kind.REDUCE || kind == Kind.REDUCE_RIGHT;
    }

    /** Whether the code can go on behind a hole. What {@link Kind#MAP} creates would have one at the same place. */
    boolean skipsHoles() {
        return type == CollectionType.ARRAY && !findsHoles() && !sorts() && kind != Kind.MAP;
    }

    /** Whether the callback compares two elements. */
    boolean sorts() {
        return kind == Kind.SORT || kind == Kind.TO_SORTED;
    }

    private void step(BytecodeEmitter emitter) {
        emitter.emitIntOperand(isReverse() ? Opcode.DEC_LOC : Opcode.INC_LOC, INDEX);
    }

    private static void readElement(BytecodeEmitter emitter, int array, int index, int target) {
        emitter.emitGetLocal(array);
        emitter.emitGetLocal(index);
        emitter.emitOpcode(Opcode.GET_ARRAY_EL);
        emitter.emitPutLocal(target);
    }

    /** What a built-in does with the results of its callback. */
    public enum Kind {
        EVERY,
        FILTER,
        FIND,
        FIND_INDEX,
        FIND_LAST,
        FIND_LAST_INDEX,
        /** The callback has to return arrays. */
        FLAT_MAP,
        FOR_EACH,
        MAP,
        REDUCE,
        REDUCE_RIGHT,
        SOME,
        /** The callback compares two elements. */
        SORT,
        /** The same with a new array for the elements. */
        TO_SORTED
    }
}
