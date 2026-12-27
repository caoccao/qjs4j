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

package com.caoccao.qjs4j.vm.bytecode;

import com.caoccao.qjs4j.core.JSCall;
import com.caoccao.qjs4j.core.JSSymbol;
import com.caoccao.qjs4j.core.JSValue;

import java.util.Arrays;

/**
 * How the errors of a code name what an instruction calls or iterates. V8 looks for the expression at the position of
 * the instruction that failed, whatever the instruction was doing: when the {@code next} method of an iterator in
 * {@code [...o]} is not callable, the error is {@code o is not iterable}.
 */
public final class CallSites {
    /** Stands in a pattern's message for the description of a value that no expression names. */
    public static final String DESCRIPTION = "\u0001";
    private static final String NO_ITERATOR = " is not iterable (cannot read property Symbol(Symbol.iterator))";
    static final CallSites NONE = new CallSites(new int[0], new String[0], new Kind[0]);
    /** Stands in a pattern's message for the value, which is null or undefined. */
    public static final String VALUE = "\u0000";
    private final Kind[] kinds;
    private final String[] names;
    private final int[] offsets;

    /**
     * @param offsets
     *            the program counters of the named instructions, in ascending order
     * @param names
     *            the names, by index
     * @param kinds
     *            what the instructions do, by index
     */
    public CallSites(int[] offsets, String[] names, Kind[] kinds) {
        this.offsets = offsets;
        this.names = names;
        this.kinds = kinds;
    }

    private String describe(int index) {
        // The instruction that spreads the arguments of a call is right before the call.
        return kinds[index] == Kind.ARGUMENTS
                ? describe(index + 1)
                : DESCRIPTION.equals(names[index]) ? null : names[index] + kinds[index].failure;
    }

    /**
     * The message for an object pattern whose value is null or undefined.
     *
     * @param pc
     *            the program counter of the instruction that checks the value
     * @param value
     *            the value
     * @return the message, or null when the instruction does not belong to a pattern
     */
    public String describeNotDestructurable(int pc, JSValue value) {
        int index = find(pc);
        return index < 0 ? null : nameSource(index, value).replace(VALUE, value.toString());
    }

    /**
     * The message for a call that fails because what it calls is not callable, wherever it comes from.
     *
     * @param pc
     *            the program counter of the instruction that has got to the call
     * @return the message; null when nothing is named there and the error describes the value
     */
    public String describeNotFunction(int pc) {
        int index = find(pc);
        return index < 0 ? null : describe(index);
    }

    /**
     * The message for a value without an iterator method.
     *
     * @param pc
     *            the program counter of the instruction that iterates it
     * @param value
     *            the value
     * @return the message
     */
    public String describeNotIterable(int pc, JSValue value) {
        int index = find(pc);
        if (index < 0) {
            return JSCall.describeNonCallable(value) + NO_ITERATOR;
        }
        boolean nullish = value.isNullOrUndefined();
        return switch (kinds[index]) {
            case ARGUMENTS -> nullish
                    ? names[index] + " is not iterable (cannot read property " + value + ")"
                    : "Spread syntax requires ...iterable[Symbol.iterator] to be a function";
            case CALL -> names[index] + NO_ITERATOR;
            case PATTERN -> nullish
                    ? describeUnreadable(pc, JSSymbol.ITERATOR.toString(), value)
                    : nameSource(index, value) + NO_ITERATOR;
            default -> describe(index);
        };
    }

    /**
     * The message for an object pattern that has got to the read of a property of null or undefined.
     *
     * @param pc
     *            the program counter of the instruction that reads the property
     * @param key
     *            the property
     * @param value
     *            the value
     * @return the message, or null when the instruction does not belong to a pattern whose source has a name
     */
    public String describeUnreadable(int pc, String key, JSValue value) {
        int index = find(pc);
        return index < 0 || kinds[index] != Kind.PATTERN
                ? null
                : "Cannot destructure property '" + key + "' of '" + nameSource(index, value) + "' as it is " + value
                        + ".";
    }

    private int find(int pc) {
        return Arrays.binarySearch(offsets, pc);
    }

    /**
     * @param pc
     *            the program counter of a call instruction
     * @return what the instruction does; null when it has no name
     */
    public Kind getKind(int pc) {
        int index = find(pc);
        return index < 0 ? null : kinds[index];
    }

    /**
     * @param pc
     *            the program counter of a call instruction
     * @return the name of the callee; null when the callee is to be described by its value
     */
    public String getName(int pc) {
        int index = find(pc);
        return index < 0 ? null : names[index];
    }

    private String nameSource(int index, JSValue value) {
        return names[index].replace(DESCRIPTION, JSCall.describeNonCallable(value));
    }

    /** What an instruction does with what is named. */
    public enum Kind {
        /** Spreads the last argument of a call. The call follows. */
        ARGUMENTS(null),
        /** Calls or constructs with an array of the arguments, as {@code Reflect.apply} does. */
        ARRAY_CALL(" is not a function"),
        /** Iterates the result of a call and awaits the elements. */
        ASYNC_CALL_ITERATION(" is not a function or its return value is not async iterable"),
        /** Iterates a value and awaits the elements. */
        ASYNC_ITERATION(" is not async iterable"),
        /** Calls or constructs. */
        CALL(" is not a function"),
        /** Iterates the result of a call. */
        CALL_ITERATION(" is not a function or its return value is not iterable"),
        /** Iterates a value. */
        ITERATION(" is not iterable"),
        /** Takes the value apart that an object pattern found in what is named. */
        PATTERN(" is not a function"),
        /** Calls the parent's constructor. */
        SUPER_CALL(" is not a function");

        private final String failure;

        Kind(String failure) {
            this.failure = failure;
        }
    }
}
