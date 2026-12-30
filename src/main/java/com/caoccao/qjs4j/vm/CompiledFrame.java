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

package com.caoccao.qjs4j.vm;

import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;

/**
 * The frame of a function that generated code runs. Its variables are in the local variables of that code, so it only
 * says who is running. The code creates it before it does something that can ask, and not at all for a function that
 * only computes something.
 */
public final class CompiledFrame extends CallFrame {
    /** The same for a function that takes its arguments in an array, or null. */
    private JSValue[] argumentArray;
    /** The present values of the parameters, or null for a function without the legacy accessor for them. */
    private Arguments arguments;
    private final boolean enteredThroughNative;

    /**
     * @param constructs
     *            whether {@code new} has called the function
     */
    public CompiledFrame(VirtualMachine virtualMachine, CallFrame caller, JSBytecodeFunction function, JSValue receiver,
            boolean constructs) {
        super(function, receiver, constructs ? function : function.getCallNewTarget(), caller, depthAbove(caller));
        enteredThroughNative = caller != null && caller == virtualMachine.nativeCallFrame;
    }

    @Override
    public JSValue[] copyLegacyArguments() {
        return argumentArray != null
                ? argumentArray.clone()
                : arguments == null ? JSValue.NO_ARGS : arguments.toArray();
    }

    @Override
    public Bytecode getBytecode() {
        return ((JSBytecodeFunction) function).getBytecode();
    }

    @Override
    public boolean isEnteredThroughNative() {
        return enteredThroughNative;
    }

    /** Note what the legacy {@code arguments} accessor of the function shows from now on. */
    public void setArguments(Arguments arguments) {
        this.arguments = arguments;
    }

    public void setArguments(JSValue[] arguments) {
        argumentArray = arguments;
    }

    /**
     * The arguments of a call in generated code, which has a number where the reference is null.
     *
     * @param count
     *            how many there are
     */
    public record Arguments(int count, JSValue value0, double number0, JSValue value1, double number1, JSValue value2,
            double number2, JSValue value3, double number3) {
        public JSValue[] toArray() {
            JSValue[] array = new JSValue[count];
            for (int i = 0; i < count; i++) {
                array[i] = switch (i) {
                    case 0 -> box(value0, number0);
                    case 1 -> box(value1, number1);
                    case 2 -> box(value2, number2);
                    case 3 -> box(value3, number3);
                    default -> JSUndefined.INSTANCE;
                };
            }
            return array;
        }

        private static JSValue box(JSValue value, double number) {
            return value != null ? value : JSNumber.of(number);
        }
    }
}
