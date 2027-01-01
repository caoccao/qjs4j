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
import com.caoccao.qjs4j.core.function.NumberFunction;
import com.caoccao.qjs4j.core.function.NumberMethod;
import com.caoccao.qjs4j.core.property.GlobalVariableCache;
import com.caoccao.qjs4j.core.property.JSPropertyCache;
import com.caoccao.qjs4j.vm.Interpreter;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VarRef;
import com.caoccao.qjs4j.vm.function.FunctionCaches;
import com.caoccao.qjs4j.vm.function.FunctionTemplate;

import java.util.BitSet;

/**
 * A script function whose code is part of a register plan, because the loop calls it. V8's optimizing compilers inline
 * calls in the same way. The call costs nothing then: the arguments are registers already, no frame and no array of
 * rest parameters exist, and conditions on constant arguments are settled as the plan is decoded.
 * <p>
 * The plan has the code of the function, not the function itself, because a closure belongs to the running script. Each
 * batch checks that the variable or the method still leads to a function with this code. Its captures come from that
 * function. If each iteration can call another function, a {@link FunctionCheck} in front of the inlined code makes
 * sure that it is one with the same code. Such a function must not use captures. If the objects inherit it as a method,
 * each iteration makes sure instead that it is {@linkplain Same the function} that the batch has found first. That one
 * can.
 * <p>
 * If a plan cannot load what belongs to a function that only some iterations call, those iterations go to the
 * interpreter, and the others run on registers. The exception is a variable that the other iterations read, too, by way
 * of another closure.
 */
final class InlinedFunction implements ValueLoop.Origin {
    /** The unary plus of a string. */
    static final NumberMethod TO_NUMBER = new NumberMethod((value, ignored) -> JSTypeConversions.toUnboxedNumber(value),
            0, NumberMethod.ANY, null);
    /** The code in place of a built-in, or null for a script function. */
    private final BuiltinCode builtin;
    /** Whether the loop creates an object with the function, by {@code new} or as the parent of such a constructor. */
    private final boolean constructs;
    /** The functions that run at the same time, up to and including this one, besides the one with the loop. */
    private final int depth;
    /** Whether each iteration finds the function anew. */
    final boolean dynamic;
    final Key key;
    /** The register that holds the function. */
    private final int register;

    InlinedFunction(Key key, BuiltinCode builtin, int register, boolean constructs, boolean dynamic, int depth) {
        this.key = key;
        this.builtin = builtin;
        this.register = register;
        this.constructs = constructs;
        this.dynamic = dynamic;
        this.depth = depth;
    }

    /** Whether this is the code of a built-in that returns a new array. */
    boolean createsArray() {
        return builtin != null && builtin.createsArray();
    }

    /** The function that the register holds, or null when it has other code. */
    JSBytecodeFunction find(JSValue[] values) {
        return values[register] instanceof JSBytecodeFunction function && function.getTemplate() == key.template
                ? function
                : null;
    }

    boolean isSame(FunctionTemplate template, int register, boolean constructs, boolean dynamic, int depth) {
        return key.template == template && this.register == register && this.constructs == constructs
                && this.dynamic == dynamic && this.depth == depth;
    }

    /** Whether the calls of the plan run the function, with room for as many frames as there would be. */
    @Override
    public JSValue load(ValueLoop.Input input, StackFrame frame, JSValue[] values) {
        JSContext context = frame.virtualMachine.context;
        return frame.getFrameDepth() + depth <= context.getMaxCallDepth() && (dynamic || runs(values, context))
                ? JSUndefined.INSTANCE
                : null;
    }

    /** Whether a call of the function in the register does what its code in the plan does. */
    private boolean runs(JSValue[] values, JSContext context) {
        if (builtin != null) {
            return values[register] instanceof JSNativeFunction function && function.getCode(context) == builtin;
        }
        JSBytecodeFunction function = find(values);
        return function != null && canInline(function, constructs, context);
    }

    @Override
    public int source() {
        return dynamic ? ValueLoopGraph.UNASSIGNED : register;
    }

    /**
     * Whether a call of a function does no more than run its code with a new frame. The conditions concern the closure
     * and not only its code.
     *
     * @param constructs
     *            whether the function creates an object. A derived constructor only runs in this way.
     */
    static boolean canInline(JSBytecodeFunction function, boolean constructs, JSContext context) {
        return (constructs
                ? function.isConstructor() && function.getRealmContext() == context
                : function.isDirectlyCallable(context) && !function.isDerivedConstructor())
                && function.getCapturedDerivedThisRef() == null && function.resolvesFreeNamesGlobally();
    }

    /** Guard a primitive await without boxing a number. The loop retains the operand and only tests for failure. */
    enum Await implements JSNativeCallback.Pure {
        /** A primitive is fulfilled with the original operand. */
        PRIMITIVE;

        @Override
        public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
            return evaluate(context, thisArg, args.length, JSValue.argumentOrUndefined(args, 0), JSUndefined.INSTANCE);
        }

        @Override
        public JSValue evaluate(JSContext context, JSValue receiver, int arity, double first, double second) {
            return context.getVirtualMachine().canContinueAwait() ? JSUndefined.INSTANCE : null;
        }

        @Override
        public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
            return !(first instanceof JSObject) && context.getVirtualMachine().canContinueAwait()
                    ? JSUndefined.INSTANCE
                    : null;
        }
    }

    /**
     * A part of a bound function that stays the same for a batch.
     *
     * @param register
     *            the register that holds the function
     */
    record Bound(int register, BoundPart part) implements ValueLoop.Origin {
        @Override
        public JSValue load(ValueLoop.Input input, StackFrame frame, JSValue[] values) {
            return part.find(values[register]);
        }

        @Override
        public int source() {
            return register;
        }
    }

    /**
     * Takes apart a bound function in an iteration, in the form of a pure callback. A call of it is one of its target.
     *
     * @param index
     *            the index of an argument, or one of the constants
     * @param count
     *            the number of arguments that the function has to have
     */
    record BoundPart(int index, int count) implements JSNativeCallback.Pure {
        static final int RECEIVER = -1;
        static final int TARGET = -2;

        @Override
        public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
            return find(thisArg);
        }

        @Override
        public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
            return find(receiver);
        }

        JSValue find(JSValue value) {
            if (!(value instanceof JSBoundFunction function) || function.getBoundArgumentCount() != count) {
                return null;
            }
            return switch (index) {
                case RECEIVER -> function.getBoundThis();
                case TARGET -> function.getTarget();
                default -> function.getBoundArgument(index);
            };
        }
    }

    /**
     * The condition that a call still finds a built-in function whose part the plan takes, because it computes its
     * {@link NumberFunction} or calls what the function would call.
     *
     * @param register
     *            the register that holds the function
     */
    record Builtin(int register, JSNativeCallback callback) implements ValueLoop.Origin {
        @Override
        public JSValue load(ValueLoop.Input input, StackFrame frame, JSValue[] values) {
            return values[register] instanceof JSNativeFunction function
                    && function.canCallDirect(frame.virtualMachine.context, callback) ? JSUndefined.INSTANCE : null;
        }

        @Override
        public int source() {
            return register;
        }

        /**
         * What a call finds the function by.
         *
         * @param variable
         *            the variable with the function, or with the object that has the method
         * @param method
         *            the name of the method, or null
         */
        record Name(ValueLoop.Variable variable, String method) {
        }
    }

    /** A variable that an inlined function has captured. */
    record Capture(InlinedFunction function, int index) implements ValueLoop.Origin {
        /** The variable, or null when there is no such function or variable. */
        VarRef find(JSValue[] values) {
            JSBytecodeFunction target = function.find(values);
            VarRef[] varRefs = target == null ? null : target.getVarRefs();
            return varRefs == null || index >= varRefs.length ? null : varRefs[index];
        }

        @Override
        public JSValue load(ValueLoop.Input input, StackFrame frame, JSValue[] values) {
            VarRef varRef = find(values);
            return varRef == null ? null : varRef.get();
        }

        @Override
        public void store(StackFrame frame, JSValue[] values, JSValue value) {
            find(values).set(value);
        }
    }

    /** Checks in an iteration that an object is of the class for which the plan has been made. */
    record ClassCheck(Class<?> type) implements JSNativeCallback.Pure {
        @Override
        public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
            return evaluate(context, thisArg, 0, JSUndefined.INSTANCE, JSUndefined.INSTANCE);
        }

        @Override
        public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
            return receiver.getClass() == type ? receiver : null;
        }
    }

    /**
     * The condition that two names in the plan mean the same variable only where the plan has one register for both. A
     * closure can share a variable with the function that has the loop or with another closure. The next closures with
     * the same code can have captured other variables.
     *
     * @param shared
     *            the captures of the inlined functions
     * @param own
     *            the captures that the function with the loop uses
     * @param declared
     *            the locals that each iteration declares again, which are not the variables that a closure has captured
     */
    record Closures(Shared[] shared, int[] own, BitSet declared) implements ValueLoop.Origin {
        @Override
        public JSValue load(ValueLoop.Input input, StackFrame frame, JSValue[] values) {
            VarRef[] varRefs = new VarRef[shared.length];
            for (int i = 0; i < shared.length; i++) {
                ValueLoop.Variable variable = shared[i].variable;
                VarRef varRef = shared[i].capture.find(values);
                varRefs[i] = varRef;
                if (varRef == null) {
                    // Only a path that calls the function needs the variable, and it finds out about the function.
                    continue;
                }
                int local = findLocal(varRef, frame, declared);
                if (local != (variable.source() == ValueLoop.Source.LOCAL ? variable.index() : -1)) {
                    return null;
                }
                for (int index : own) {
                    boolean same = variable.source() == ValueLoop.Source.CAPTURE && variable.owner() == null
                            && variable.index() == index;
                    VarRef captured = index < frame.varRefs.length ? frame.varRefs[index] : null;
                    if (captured != null && varRef.isSameBinding(captured) != same) {
                        return null;
                    }
                }
                for (int j = 0; j < i; j++) {
                    if (varRefs[j] != null && varRef.isSameBinding(varRefs[j]) != variable.equals(shared[j].variable)) {
                        return null;
                    }
                }
            }
            return JSUndefined.INSTANCE;
        }

        /** The local of the function with the loop that a closure has captured, or -1. */
        static int findLocal(VarRef varRef, StackFrame frame, BitSet declared) {
            int local = varRef.indexIn(frame.locals);
            return local >= 0 && declared.get(local) ? -1 : local;
        }
    }

    /** What storing a number and reading it again makes of it. */
    record Conversion(NumberFunction numberFunction) implements JSNativeCallback.Pure {
        @Override
        public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
            return evaluate(context, thisArg, args.length, JSValue.argumentOrUndefined(args, 0), JSUndefined.INSTANCE);
        }

        @Override
        public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
            return first instanceof JSNumber number
                    ? numberFunction.box(numberFunction.compute(number.value(), 0))
                    : null;
        }
    }

    /** A method like {@link Method}, but of the object that a variable of the loop has at the start of a batch. */
    record FirstMethod(int variable, int atom, FunctionCaches caches) implements ValueLoop.Origin {
        @Override
        public JSValue load(ValueLoop.Input input, StackFrame frame, JSValue[] values) {
            return new Method(variable, atom, caches).load(input, frame, values);
        }
    }

    /** A global that only inlined functions name. They resolve it as any code of the realm does. */
    record Global(GlobalVariableCache cache) implements ValueLoop.Origin {
        @Override
        public JSValue load(ValueLoop.Input input, StackFrame frame, JSValue[] values) {
            return input.loadGlobal(cache, frame.virtualMachine.context);
        }

        @Override
        public void store(StackFrame frame, JSValue[] values, JSValue value) {
            if (!cache.put(frame.virtualMachine.context, value)) {
                throw new IllegalStateException("A batch changed where a global is");
            }
        }
    }

    /** The global object, unless a read in the code of an inlined function can find its properties by inheritance. */
    record GlobalObject(FunctionCaches caches) implements ValueLoop.Origin {
        @Override
        public JSValue load(ValueLoop.Input input, StackFrame frame, JSValue[] values) {
            return input.loadGlobalObject(caches, frame.virtualMachine.context);
        }
    }

    /** The object that all instances of a class inherit from. A batch reads it once. */
    record InstancePrototype(int constructor) implements ValueLoop.Origin {
        @Override
        public JSValue load(ValueLoop.Input input, StackFrame frame, JSValue[] values) {
            return values[constructor] instanceof JSBytecodeFunction function ? function.getInstancePrototype() : null;
        }

        @Override
        public int source() {
            return constructor;
        }
    }

    /**
     * The name of an inlined function.
     *
     * @param number
     *            tells functions with the same code apart
     */
    record Key(FunctionTemplate template, int number) {
    }

    /**
     * A method of an object that stays the same for a batch, which a call finds in the property cache of its name.
     *
     * @param receiver
     *            the register that holds the object
     */
    record Method(int receiver, int atom, FunctionCaches caches) implements ValueLoop.Origin {
        @Override
        public JSValue load(ValueLoop.Input input, StackFrame frame, JSValue[] values) {
            JSPropertyCache cache = caches.findFieldReadCache(atom);
            return cache != null && values[receiver] instanceof JSObject object
                    ? cache.get(frame.virtualMachine.context, object)
                    : null;
        }

        @Override
        public int source() {
            return receiver;
        }
    }

    /**
     * A variable that only inlined functions assign. See {@link ValueLoop.OuterOutput}. If the plan could not load it,
     * no path has assigned it either.
     */
    static final class Output extends ValueLoop.Output {
        private final ValueLoop.Origin origin;

        Output(ValueLoop.Variable variable, int register, boolean number, ValueLoop.Origin origin) {
            super(variable, register, number);
            this.origin = origin;
        }

        @Override
        void publish(StackFrame frame, double[] numbers, JSValue[] values) {
            if (values[register] != null) {
                origin.store(frame, values, number ? JSNumber.of(numbers[register]) : values[register]);
            }
        }
    }

    /** The constructor that {@code super()} runs, if it is a script function, too. */
    record Parent(int constructor) implements ValueLoop.Origin {
        @Override
        public JSValue load(ValueLoop.Input input, StackFrame frame, JSValue[] values) {
            return values[constructor] instanceof JSBytecodeFunction function
                    && function.getPrototype() instanceof JSBytecodeFunction parent ? parent : null;
        }

        @Override
        public int source() {
            return constructor;
        }
    }

    /** What an inlined function that depends on nothing but itself has as {@code this}. */
    record Receiver(InlinedFunction function) implements ValueLoop.Origin {
        @Override
        public JSValue load(ValueLoop.Input input, StackFrame frame, JSValue[] values) {
            JSBytecodeFunction target = function.find(values);
            return target == null ? null : target.getCallReceiver(frame.virtualMachine.context, JSUndefined.INSTANCE);
        }
    }

    /** Checks in an iteration, in the form of a pure callback, that a call finds the function of the first one. */
    enum Same implements JSNativeCallback.Pure {
        FUNCTION;

        @Override
        public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
            return evaluate(context, thisArg, args.length, args[0], JSUndefined.INSTANCE);
        }

        @Override
        public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
            return receiver == first ? receiver : null;
        }
    }

    /**
     * A capture of an inlined function, and the variable that it is.
     *
     * @param variable
     *            the variable, under the name that the plan knows it by
     * @param origin
     *            what loads the variable, or null when the function with the loop has it, too
     */
    record Shared(Capture capture, ValueLoop.Variable variable, ValueLoop.Origin origin) {
    }

    /**
     * Checks in an iteration, in the form of a pure callback, what kind of object a value is, or if it is truthy. The
     * constants have a class of their own each, so that HotSpot knows what the code of a plan calls.
     */
    enum ValueCheck implements JSNativeCallback.Pure {
        ARRAY {
            @Override
            boolean passes(JSValue receiver) {
                return receiver instanceof JSArray;
            }
        },
        FALSY {
            @Override
            boolean passes(JSValue receiver) {
                return !Interpreter.truthy(receiver);
            }
        },
        FUNCTION {
            @Override
            boolean passes(JSValue receiver) {
                return receiver instanceof JSFunction;
            }
        },
        MAP {
            @Override
            boolean passes(JSValue receiver) {
                return receiver instanceof JSMap;
            }
        },
        OBJECT {
            @Override
            boolean passes(JSValue receiver) {
                return receiver instanceof JSObject;
            }
        },
        SET {
            @Override
            boolean passes(JSValue receiver) {
                return receiver instanceof JSSet;
            }
        },
        TRUTHY {
            @Override
            boolean passes(JSValue receiver) {
                return Interpreter.truthy(receiver);
            }
        },
        /** A typed array that still has its elements. */
        TYPED_ARRAY {
            @Override
            boolean passes(JSValue receiver) {
                return receiver instanceof JSTypedArray array && !array.isOutOfBounds();
            }
        };

        @Override
        public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
            return evaluate(context, thisArg, 0, JSUndefined.INSTANCE, JSUndefined.INSTANCE);
        }

        @Override
        public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
            return passes(receiver) ? receiver : null;
        }

        abstract boolean passes(JSValue receiver);
    }
}
