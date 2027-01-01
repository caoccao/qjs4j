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

import com.caoccao.qjs4j.builtins.text.StringPrototype.CharacterAt;
import com.caoccao.qjs4j.builtins.text.StringPrototype.Range;
import com.caoccao.qjs4j.core.JSArray;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSNativeCallback;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.utils.jvm.JvmCode;
import com.caoccao.qjs4j.vm.loop.ValueLoop;

import java.util.BitSet;

/**
 * Represent temporary substrings by their original string and bounds. Work backwards through nested ranges. An inner
 * range can stay in this form only when the outer one can too. A store, a merge or any other use that needs the
 * characters as a string keeps the ordinary call.
 */
final class StringRanges implements StepOperands {
    /** Long local holding the offset and length of each selected register. */
    final int[] bounds;
    private final JSNativeCallback.Pure[] methods;
    private final BitSet ranges = new BitSet();

    private StringRanges(ValueLoop plan, JSContext realm, JSValue[] samples, int first, Range method) {
        methods = new JSNativeCallback.Pure[plan.steps.length];
        bounds = new int[plan.numbers.length];
        BitSet excluded = StepOperands.nonTemporaries(plan);
        for (int i = first; i < plan.steps.length; i++) {
            ValueLoop.Step step = plan.steps[i];
            methods[i] = i == first ? method : lookup(step, realm, samples);
            if (methods[i] instanceof Range && step.toValue() && !step.toNumber() && !excluded.get(step.output())) {
                ranges.set(step.output());
            }
        }
        for (int i = plan.steps.length - 1; i > first; i--) {
            ValueLoop.Step step = plan.steps[i];
            // The receiver is the only reference. All indices are unboxed numbers.
            if (methods[i] instanceof CharacterAt
                    || methods[i] instanceof Range && step.toValue() && ranges.get(step.output())
                    || step.opcode() == ValueLoop.ELEMENT && !step.toNumber()
                    || step.opcode() == ValueLoop.LENGTH && step.toNumber() && !step.toValue()) {
                continue;
            }
            StepOperands.visit(plan, step, this);
        }
    }

    void declare(JvmCode code) {
        for (int i = ranges.nextSetBit(0); i >= 0; i = ranges.nextSetBit(i + 1)) {
            bounds[i] = code.addLocal(long.class);
        }
    }

    boolean holds(int register) {
        return ranges.get(register);
    }

    JSNativeCallback.Pure method(int index, ValueLoop.Step step) {
        JSNativeCallback.Pure method = methods[index];
        if (method instanceof Range && step.toValue() && holds(step.output())
                || method instanceof CharacterAt && holds(step.left())) {
            return method;
        }
        return null;
    }

    @Override
    public void readNumber(int register) {
        // Numbers have their own locals.
    }

    @Override
    public void readValue(int register) {
        ranges.clear(register);
    }

    static JSValue character(CharacterAt method, JSString source, long bounds, long index) {
        if (method == CharacterAt.AT && index < 0) {
            index += (int) bounds;
        }
        int result = read(method, source, bounds, index);
        if (result < 0) {
            return method.apply("", 0);
        }
        return method == CharacterAt.AT || method == CharacterAt.CHARACTER
                ? JSString.of((char) result)
                : JSNumber.of(result);
    }

    /** Unboxed charCodeAt and codePointAt. An absent code point is undefined, which fails a numeric guard. */
    static double code(CharacterAt method, JSString source, long bounds, long index) {
        int result = read(method, source, bounds, index);
        if (result >= 0) {
            return result;
        }
        return method == CharacterAt.CODE_UNIT ? Double.NaN : JSArray.HOLE;
    }

    /** An absent indexed property may be inherited. Let the interpreter look it up. */
    static JSValue element(JSString source, long bounds, int index) {
        int result = read(CharacterAt.CHARACTER, source, bounds, index);
        return result < 0 ? null : JSString.of((char) result);
    }

    private static JSNativeCallback.Pure lookup(ValueLoop.Step step, JSContext realm, JSValue[] samples) {
        if (step.opcode() != ValueLoop.CALL || step.intrinsic() != null || step.callee() >= 0 || step.arity() > 2
                || step.arity() > 0 && !step.unboxed() || !(samples[step.left()] instanceof JSString string)) {
            return null;
        }
        // The sample selects the code to generate. The generated method checks both the receiver and the target.
        return LoopCompiler.resolve(realm, step.field(), string, step.contract());
    }

    /** Read one code unit or a code point without pairing a surrogate across the end of the range. */
    private static int read(CharacterAt method, JSString source, long bounds, long index) {
        if (index < 0 || index >= (int) bounds) {
            return -1;
        }
        int offset = (int) (bounds >>> 32) + (int) index;
        String text = source.value();
        return method == CharacterAt.CODE_POINT && index + 1 < (int) bounds
                ? text.codePointAt(offset)
                : text.charAt(offset);
    }

    static StringRanges select(ValueLoop plan, JSContext realm, JSValue[] samples) {
        for (int i = 0; i < plan.steps.length; i++) {
            if (lookup(plan.steps[i], realm, samples) instanceof Range method) {
                StringRanges result = new StringRanges(plan, realm, samples, i, method);
                return result.ranges.isEmpty() ? null : result;
            }
        }
        return null;
    }
}
