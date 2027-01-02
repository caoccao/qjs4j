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

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSValue;

/**
 * What a {@link GeneralValueLoop} creates from registers in one step, with everything that the object has by then. V8
 * folds the allocations of an object that is still being built in the same way.
 */
public abstract sealed class Creation
        permits BoundCreation, ClosureCreation, CopyCreation, ElementsCreation, InstanceCreation, LiteralCreation {
    private final int[] sources;

    Creation(int[] sources) {
        this.sources = sources;
    }

    /** Create the object from unboxed numbers alone, if {@link #takesNumbers()}. */
    public JSValue create(JSContext context, double[] elements) {
        throw new AssertionError(this);
    }

    /**
     * @param base
     *            the register of what the object builds on, or -1
     * @param unboxed
     *            whether to take the elements from the unboxed numbers
     * @return null to leave the iteration to the interpreter
     */
    final JSValue create(JSContext context, int base, boolean unboxed, double[] numbers, JSValue[] values) {
        int[] sources = this.sources;
        if (unboxed) {
            double[] elements = new double[sources.length];
            for (int i = 0; i < elements.length; i++) {
                elements[i] = numbers[sources[i]];
            }
            return create(context, elements);
        }
        JSValue[] elements = new JSValue[sources.length];
        for (int i = 0; i < elements.length; i++) {
            elements[i] = values[sources[i]];
        }
        return create(context, base < 0 ? null : values[base], elements);
    }

    /**
     * Create the object from these values, which it can keep as its storage.
     *
     * @param base
     *            what the object builds on, such as the prototype of the instances of a class, or null
     * @return null to leave the iteration to the interpreter
     */
    public abstract JSValue create(JSContext context, JSValue base, JSValue[] elements);

    /** The same creation with the registers that the plan has for the values in the end. */
    abstract Creation from(int[] sources);

    /** The register of each value. */
    public final int[] sources() {
        return sources;
    }

    /** Whether the elements can be unboxed numbers. */
    boolean takesNumbers() {
        return false;
    }
}
