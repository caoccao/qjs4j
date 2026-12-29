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
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.property.JSPropertyCache;
import com.caoccao.qjs4j.vm.StackFrame;

import static com.caoccao.qjs4j.core.JSObject.PROPERTY_LAYOUT;

/**
 * A property of an object that stays the same for a batch, as a variable. No script runs between the stores of a batch,
 * so nobody can tell whether the object has all values in between or only the last one. The plan loads the property at
 * the start, keeps it in a register like any other variable, and stores it at the end. Compilers call this scalar
 * promotion. A number then needs neither an object of its own nor the work that the garbage collector asks for when an
 * old object gets a new value.
 *
 * @param object
 *            the register that holds the object
 * @param key
 *            the name of the property, which can be private
 */
record ObjectField(int object, JSPropertyKey key) implements ValueLoop.Origin {
    /** Where the object has the property, or -1 if a store does more than to replace a value. */
    private static int find(JSObject object, JSPropertyKey key) {
        return PROPERTY_LAYOUT.findWritable(object, key.getValue());
    }

    /**
     * Whether an object has a property that can have a register.
     *
     * @param object
     *            the object, or anything else
     */
    static boolean isReplaceable(JSContext context, JSValue object, JSPropertyKey key) {
        // A global can have a register of its own, and the length of an object is not one of its fields for a plan.
        return object instanceof JSObject target && target != context.getGlobalObject() && key.toArrayIndex() < 0
                && !JSPropertyKey.LENGTH.equals(key) && find(target, key) >= 0;
    }

    @Override
    public JSValue load(ValueLoop.Input input, StackFrame frame, JSValue[] values) {
        if (!(values[object] instanceof JSObject target) || target == frame.virtualMachine.context.getGlobalObject()) {
            return null;
        }
        int slot = find(target, key);
        return slot < 0 ? null : PROPERTY_LAYOUT.read(target, slot);
    }

    @Override
    public int source() {
        return object;
    }

    @Override
    public void store(StackFrame frame, JSValue[] values, JSValue value) {
        JSObject target = (JSObject) values[object];
        PROPERTY_LAYOUT.replace(target, find(target, key), value);
    }

    /**
     * The condition that no other name in the plan means a property which has a register.
     *
     * @param holders
     *            the registers of objects with such a property
     * @param others
     *            for each of them, the register of an object that the plan uses under the same property name, or in
     *            full
     * @param caches
     *            for each of them, the cache for reads of the other object, which can inherit from the first one, or
     *            null
     */
    record Apart(int[] holders, int[] others, JSPropertyCache[] caches) implements ValueLoop.Origin {
        @Override
        public JSValue load(ValueLoop.Input input, StackFrame frame, JSValue[] values) {
            for (int i = 0; i < holders.length; i++) {
                // Code that a condition skips can name anything else, such as null for an object that is optional.
                if (values[holders[i]] instanceof JSObject holder && (others[i] >= 0 && holder == values[others[i]]
                        || caches[i] != null && caches[i].inheritsFrom(holder))) {
                    return null;
                }
            }
            return JSUndefined.INSTANCE;
        }
    }

    /**
     * The name of the variable in every plan of the loop.
     *
     * @param object
     *            the variable that holds the object
     */
    record Name(ValueLoop.Variable object, JSPropertyKey key) {
    }
}
