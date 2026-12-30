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

import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSNativeFunction;
import com.caoccao.qjs4j.core.JSSymbol;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.vm.CallFrame;
import com.caoccao.qjs4j.vm.VirtualMachine;

import java.util.Arrays;

/**
 * The code of a function as a JVM method, which {@link FunctionCompiler} generates.
 * <p>
 * Generated code passes a value as two: a reference, and a number that counts where the reference is null. So a number
 * needs no object on its way from one function to another. A method that returns a value leaves a number in
 * {@link VirtualMachine#number} and returns null.
 * <p>
 * Each function has a class of its own. HotSpot sees which ones a call in generated code reaches, and compiles the
 * callee as a part of the caller if there are few of them.
 */
public abstract class CompiledFunction {
    /** The arguments that {@link #call} takes. */
    static final int DIRECT_ARGUMENTS = 4;
    /** Stands for the end of an iteration. */
    static final JSValue DONE = new JSSymbol("done");
    /** Calls anything that has no code of this kind. */
    static final CompiledFunction GENERAL = new General();
    /** Stands for a value that has to be found in the ordinary way. */
    static final JSValue MISSING = new JSSymbol("missing");
    /** Stands for the result of code that has thrown. The exception is pending in the VM. */
    public static final JSValue THROWN = new JSSymbol("thrown");

    /**
     * Whether the code can run a call with a number of arguments. Others can ask a sloppy function for all of them, but
     * {@link #call} does not pass on more than it has room for.
     */
    public boolean accepts(JSBytecodeFunction function, int count) {
        return count <= DIRECT_ARGUMENTS || function.isStrict() || function.isArrow();
    }

    /**
     * Call the function with any number of arguments.
     *
     * @param count
     *            how many arguments the call has, or the bitwise complement of that if it comes from {@code new}
     * @param arguments
     *            an array with at least as many elements as there are arguments, which nobody else uses any more
     */
    public JSValue apply(VirtualMachine virtualMachine, CallFrame caller, JSValue callee, JSValue receiver,
            JSValue[] arguments, int count) {
        if (count > DIRECT_ARGUMENTS && !accepts((JSBytecodeFunction) callee, count)) {
            return FunctionRuntime.invoke(virtualMachine, caller, callee, receiver, arguments, count);
        }
        return call(virtualMachine, caller, callee, receiver, count, argument(arguments, count, 0), 0,
                argument(arguments, count, 1), 0, argument(arguments, count, 2), 0, argument(arguments, count, 3), 0);
    }

    /**
     * Call the function.
     *
     * @param caller
     *            the frame of the calling code, or null if the host calls
     * @param callee
     *            the function
     * @param receiver
     *            the {@code this} of the call, before the function binds it
     * @param count
     *            how many arguments the call has. The others are undefined.
     * @return the result, or null if it is the number in the VM, or {@link #THROWN}
     */
    public abstract JSValue call(VirtualMachine virtualMachine, CallFrame caller, JSValue callee, JSValue receiver,
            int count, JSValue value0, double number0, JSValue value1, double number1, JSValue value2, double number2,
            JSValue value3, double number3);

    /** Whether a call can come from {@code new}. Its argument count is {@link #apply negative} then. */
    public boolean canConstruct() {
        return false;
    }

    /**
     * Call the function with arguments that the caller goes on to use for something else.
     *
     * @see #apply
     */
    public JSValue start(VirtualMachine virtualMachine, CallFrame caller, JSValue callee, JSValue receiver,
            JSValue[] arguments, int count) {
        return apply(virtualMachine, caller, callee, receiver, arguments, count);
    }

    static JSValue argument(JSValue[] arguments, int count, int index) {
        return index < (count ^ count >> 31) ? arguments[index] : JSUndefined.INSTANCE;
    }

    /**
     * The code that a call reaches.
     *
     * @return null if the interpreter has to make the call, because the host can want the variables of the caller
     */
    static CompiledFunction find(JSValue callee, VirtualMachine virtualMachine) {
        if (callee instanceof JSBytecodeFunction function) {
            CompiledFunction code = function.getTemplate().compiled;
            JSContext realm = virtualMachine.codeRealm;
            if (code != null && realm != null && !function.isClassConstructor() && function.canRunCompiled(realm)) {
                return code;
            }
        } else if (callee instanceof JSNativeFunction function && function.belongsToHost()) {
            return null;
        }
        return GENERAL;
    }

    /** The way to anything without generated code: the interpreter, a native function or an error. */
    private static final class General extends CompiledFunction {
        @Override
        public JSValue apply(VirtualMachine virtualMachine, CallFrame caller, JSValue callee, JSValue receiver,
                JSValue[] arguments, int count) {
            return FunctionRuntime.invoke(virtualMachine, caller, callee, receiver, arguments, count);
        }

        @Override
        public JSValue call(VirtualMachine virtualMachine, CallFrame caller, JSValue callee, JSValue receiver,
                int count, JSValue value0, double number0, JSValue value1, double number1, JSValue value2,
                double number2, JSValue value3, double number3) {
            return FunctionRuntime.invoke(virtualMachine, caller, callee, receiver, count, value0, number0, value1,
                    number1, value2, number2, value3, number3);
        }
    }

    /** A function with more parameters than {@link #call} passes, or one that uses all of its arguments. */
    abstract static class Wide extends CompiledFunction {
        @Override
        public final boolean accepts(JSBytecodeFunction function, int count) {
            return true;
        }

        @Override
        public abstract JSValue apply(VirtualMachine virtualMachine, CallFrame caller, JSValue callee, JSValue receiver,
                JSValue[] arguments, int count);

        @Override
        public final JSValue call(VirtualMachine virtualMachine, CallFrame caller, JSValue callee, JSValue receiver,
                int count, JSValue value0, double number0, JSValue value1, double number1, JSValue value2,
                double number2, JSValue value3, double number3) {
            JSValue[] arguments = FunctionRuntime.collect(count, value0, number0, value1, number1, value2, number2,
                    value3, number3);
            return apply(virtualMachine, caller, callee, receiver, arguments, count);
        }

        @Override
        public final JSValue start(VirtualMachine virtualMachine, CallFrame caller, JSValue callee, JSValue receiver,
                JSValue[] arguments, int count) {
            return apply(virtualMachine, caller, callee, receiver, Arrays.copyOf(arguments, count ^ count >> 31),
                    count);
        }
    }
}
