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

package com.caoccao.qjs4j.vm.codegen;

import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.utils.jvm.JvmClass;
import com.caoccao.qjs4j.utils.jvm.JvmCode;
import com.caoccao.qjs4j.vm.loop.Addition;
import com.caoccao.qjs4j.vm.loop.BranchingValueLoop;
import com.caoccao.qjs4j.vm.loop.ValueLoop;

import java.util.BitSet;

/**
 * Scalar replacement of a string built by appending or prepending a loop invariant. Until the string escapes, its base
 * and total length describe it completely. Copies, including the ones at joins, carry both. A different base starts a
 * new run. Only the values live at a batch exit need their characters, even when a guard ends the batch.
 */
final class StringRun implements StepOperands {
    private static final JvmClass.Member FINISH = JvmClass.Member.staticMethod(StringRun.class, "finish", JSValue.class,
            JSValue.class, int.class, JSValue.class, boolean.class);
    private static final JvmClass.Member SIZE = JvmClass.Member.staticMethod(StringRun.class, "size", int.class,
            JSValue.class);

    private final ValueLoop.Step addition;
    private final int base;
    private final JvmCode code;
    /** Registers that may hold the unmaterialized result, including across iterations. */
    private final BitSet derived = new BitSet();
    private boolean escapes;
    /** Registers whose values at the start of the batch must be strings. */
    private final BitSet inputs = new BitSet();
    /** JVM local for each tracked length. Slot zero is the receiver of the generated method. */
    private final int[] lengths;
    private int limit;
    private final int piece;
    private final int[] values;

    private StringRun(JvmCode code, int[] values, ValueLoop.Step addition, int piece) {
        this.code = code;
        this.values = values;
        this.addition = addition;
        this.piece = piece;
        inputs.set(piece);
        base = piece == addition.right() ? addition.left() : addition.right();
        lengths = new int[values.length];
    }

    /** All checks precede the assignment. The output can be the base itself. */
    void add(JvmCode.Label failure) {
        code.load(int.class, lengths[base]).load(int.class, limit).jump(JvmCode.IF_ICMPGT, failure);
        int target = addition.output();
        code.load(int.class, lengths[base]).load(int.class, lengths[piece]).emit(JvmCode.IADD).store(int.class,
                lengths[target]);
        if (base != target) {
            code.load(JSValue.class, values[base]).store(JSValue.class, values[target]);
        }
    }

    void copy(int source, int target) {
        if (derived.get(target)) {
            code.load(int.class, lengths[source]).store(int.class, lengths[target]);
        }
    }

    void declare() {
        limit = code.addLocal(int.class);
        for (int i = 0; i < lengths.length; i++) {
            if (inputs.get(i) || derived.get(i)) {
                lengths[i] = code.addLocal(int.class);
            }
        }
    }

    void enter() {
        code.push(0).store(int.class, limit);
        for (int slot : lengths) {
            if (slot != 0) {
                code.push(0).store(int.class, slot);
            }
        }
    }

    boolean handles(ValueLoop.Step step) {
        return step == addition;
    }

    boolean holds(int register) {
        return derived.get(register);
    }

    /** Stack: base -> string. */
    void leave(int register) {
        if (derived.get(register)) {
            code.load(int.class, lengths[register]).load(JSValue.class, values[piece])
                    .push(piece == addition.left() ? 1 : 0).invoke(FINISH);
        }
    }

    void length(int register, JvmCode.Label failure) {
        code.load(int.class, lengths[register]).push(JSString.MAX_LENGTH).jump(JvmCode.IF_ICMPGT, failure);
        code.load(int.class, lengths[register]);
    }

    void load(JvmCode.Label mismatch) {
        for (int i = 0; i < lengths.length; i++) {
            if (lengths[i] != 0) {
                code.load(JSValue.class, values[i]).invoke(SIZE).store(int.class, lengths[i]);
                if (inputs.get(i)) {
                    code.load(int.class, lengths[i]).push(JSString.MAX_LENGTH).jump(JvmCode.IF_ICMPGT, mismatch);
                }
            }
        }
        code.push(JSString.MAX_LENGTH).load(int.class, lengths[piece]).emit(JvmCode.ISUB).store(int.class, limit);
    }

    @Override
    public void readNumber(int register) {
        // Numbers have their own locals.
    }

    @Override
    public void readValue(int register) {
        escapes |= derived.get(register);
    }

    /** Follow all paths around the loop, including copies through a temporary at a branch. */
    private boolean staysLocal(ValueLoop plan, BitSet written) {
        derived.set(addition.output());
        int count;
        do {
            count = derived.cardinality();
            for (ValueLoop.Step step : plan.steps) {
                if (step.opcode() == BranchingValueLoop.COPY && derived.get(step.left())) {
                    derived.set(step.output());
                }
            }
        } while (count != derived.cardinality());
        if (!derived.get(base) || derived.get(piece) || derived.get(plan.loop.counter())) {
            return false;
        }
        for (ValueLoop.Input input : plan.inputs) {
            if (input.value() && derived.get(input.register())) {
                inputs.set(input.register());
            }
        }
        for (ValueLoop.Step step : plan.steps) {
            if (step == addition) {
                continue;
            }
            if (step.opcode() == BranchingValueLoop.COPY) {
                if (derived.get(step.output()) && !derived.get(step.left())) {
                    // A reset. Read its length once, before the loop.
                    if (written.get(step.left()) || step.left() == plan.loop.counter()) {
                        return false;
                    }
                    inputs.set(step.left());
                }
                continue;
            }
            if (LoopCompiler.writesValue(step) && derived.get(step.output())) {
                return false;
            }
            if (step.opcode() != ValueLoop.LENGTH || !step.toNumber() || step.toValue()) {
                StepOperands.visit(plan, step, this);
            }
        }
        return !escapes;
    }

    /** The difference in lengths counts whole copies, since the piece is fixed throughout the batch. */
    static JSValue finish(JSValue base, int length, JSValue piece, boolean prepend) {
        // This includes an empty piece and a batch that did not append anything.
        if (length == size(base)) {
            return base;
        }
        JSString text = (JSString) base;
        JSString block = (JSString) piece;
        return text.concatRepeated(block, (length - text.length()) / block.length(), prepend);
    }

    static StringRun select(ValueLoop plan, JSValue[] samples, BitSet written, JvmCode code, int[] values) {
        // The plans of calls have all their copies in the steps, including the ones at the back edge.
        if (plan.loop == null || plan.moves.length != 0) {
            return null;
        }
        for (ValueLoop.Step step : plan.steps) {
            if (step.opcode() != ValueLoop.CALL || step.intrinsic() != Addition.APPEND || step.unboxed()
                    || step.toNumber() || !step.toValue()) {
                continue;
            }
            int piece = written.get(step.right()) ? step.left() : step.right();
            if (written.get(piece) || piece == plan.loop.counter() || !(samples[piece] instanceof JSString)) {
                continue;
            }
            StringRun run = new StringRun(code, values, step, piece);
            return run.staysLocal(plan, written) ? run : null;
        }
        return null;
    }

    /** A non-string cannot pass a length guard. A temporary may have no value until its first assignment. */
    static int size(JSValue value) {
        return value instanceof JSString text && text.length() <= JSString.MAX_LENGTH
                ? text.length()
                : JSString.MAX_LENGTH + 1;
    }
}
