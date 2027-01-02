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

package com.caoccao.qjs4j.core;

import com.caoccao.qjs4j.core.function.NumberFunction;
import com.caoccao.qjs4j.core.function.NumberMethod;
import com.caoccao.qjs4j.core.function.NumberStore;
import com.caoccao.qjs4j.core.function.RandomNumbers;
import com.caoccao.qjs4j.core.iterator.CollectionIteration;
import com.caoccao.qjs4j.exceptions.JSErrorException;
import com.caoccao.qjs4j.exceptions.JSException;
import com.caoccao.qjs4j.vm.loop.BuiltinCode;
import java.util.function.DoubleSupplier;
import java.util.function.DoubleUnaryOperator;
import java.util.function.Function;

@FunctionalInterface
public interface JSNativeCallback {
    default JSValue call(JSContext context, JSValue thisArg) {
        return call(context, thisArg, JSValue.NO_ARGS);
    }

    JSValue call(JSContext context, JSValue thisArg, JSValue... args);

    /** The convention belongs to the callback, regardless of which property or binding holds it. */
    default CallingConvention convention() {
        return CallingConvention.CALLBACK;
    }

    /** The callback for a function of a realm. One that depends on the state of the realm has another one for each. */
    default JSNativeCallback forRealm(JSContext context) {
        return this;
    }

    /**
     * A method that changes the elements of the array which is its receiver, and does nothing else that a script can
     * see. A caller that runs ahead notes the change, and takes it back if the call does not happen.
     */
    interface Change extends Pure {
        @Override
        default Contract contract() {
            return Contract.CHANGING;
        }

        /** Whether the result is the receiver. */
        boolean returnsReceiver();

        /**
         * Find what it takes to undo a change that is about to be made, besides the result and the number of elements.
         *
         * @return undefined if that is nothing, or null to request the ordinary call
         */
        default JSValue save(JSContext context, JSArray array, JSValue first, JSValue second) {
            return JSUndefined.INSTANCE;
        }

        /**
         * Take back the last change of an array. This cannot fail.
         *
         * @param length
         *            the number of elements before the change
         * @param saved
         *            what {@link #save} has found
         * @param result
         *            what the method has returned
         */
        void undo(JSArray array, int length, JSValue saved, JSValue result);
    }

    /** What a caller has to do that runs a {@link Pure} callback ahead of the script. */
    enum Contract {
        /** Take back the change if the call does not happen; see {@link Change}. */
        CHANGING,
        /** Put back the {@linkplain RandomNumbers generator} of the random numbers if the call does not happen. */
        DRAWING,
        /**
         * Register the object that the callback has created, once the call is certain to happen; see {@link Linking}.
         */
        LINKING,
        /**
         * Make sure that no store of an element which comes before the call in the script is still to be made if the
         * first argument can get it. The result depends on which elements it has.
         */
        LISTING,
        /** Nothing. */
        PURE,
        /**
         * Make sure that no store which comes before the call in the script is still to be made. The result depends on
         * the values that the properties of the first argument have.
         */
        READING,
        /** Put back the last match if the call does not happen; see {@link Recording}. */
        RECORDING,
        /**
         * Make sure that no store into an array which comes before the call in the script is still to be made if the
         * array can be the receiver. The result depends on its elements.
         */
        SCANNING,
        /** The same for a store into any array. The result depends on the elements of arrays inside of the receiver. */
        TRAVERSING
    }

    /**
     * Optional calling convention for callbacks with a non-reentrant implementation. A direct call must check its
     * operands before polling and cannot run script or depend on a native call frame. Return null before any effect to
     * request the ordinary call with the original receiver and complete argument array.
     */
    interface Direct extends JSNativeCallback {
        /**
         * Binding is a pure lookup. The result must implement the full call for this receiver and arity without
         * reentry, exceptions or changes to JS-visible state. Its caller polls before each invocation.
         */
        default DoubleUnaryOperator bindNumber(JSValue receiver, int arity) {
            return null;
        }

        @Override
        default CallingConvention convention() {
            return CallingConvention.DIRECT;
        }

        /**
         * What the callback does if it is a store of a number at a place that is another number. A caller that has them
         * unboxed can make the store without a call.
         *
         * @return null when it does something else
         */
        default NumberStore numberStore() {
            return null;
        }

        JSValue tryCall(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second);
    }

    /**
     * ASSIGN and INSERT always succeed for guarded inputs and affect only the supplied SameValueZero key. Only ASSIGN
     * guarantees that a value read for the key returns the second operand.
     */
    enum Effect {
        ASSIGN,
        INSERT,
        REVERSIBLE
    }

    /** Forward the first argument as this and the remaining arguments to the receiver. */
    @FunctionalInterface
    interface Forward extends JSNativeCallback {
        @Override
        default CallingConvention convention() {
            return CallingConvention.FORWARD;
        }
    }

    /**
     * A built-in that returns an iterator over its receiver, such as {@code Map.prototype.entries}. It only creates the
     * iterator, so a caller can do without one that a loop goes through right away.
     */
    record Iterating(JSNativeCallback callback, CollectionIteration iteration) implements JSNativeCallback {
        @Override
        public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
            return callback.call(context, thisArg, args);
        }
    }

    /** An object that a {@link Linking} method has created. */
    interface Linked {
        /**
         * Register the object with the receiver of the call that has created it. That succeeds and runs no script, but
         * scripts can see it, so it takes place once for each call, in the order of the calls.
         */
        void link(JSValue receiver);
    }

    /**
     * A method that creates an object and registers it with its receiver, as {@code then} does with a promise. The two
     * parts are apart here: {@link #evaluate} only creates the object, which is {@link Linked}. A caller that runs
     * ahead drops the object if the call does not happen, and links it otherwise.
     */
    interface Linking extends Pure {
        @Override
        default Contract contract() {
            return Contract.LINKING;
        }

        /** The new object is like the receiver. */
        @Override
        default JSValue sample(JSContext context, JSValue receiver, JSValue first, JSValue second) {
            return receiver;
        }

        @Override
        default JSValue tryCall(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
            JSValue result = Pure.super.tryCall(context, receiver, arity, first, second);
            if (result != null) {
                ((Linked) result).link(receiver);
            }
            return result;
        }
    }

    /**
     * A unary store that can consume a number directly when its result is discarded. The caller has checked the
     * receiver type and polled for interruption. A refusal must leave the receiver unchanged.
     */
    interface NumericStore extends Store {
        boolean putNumber(JSValue receiver, double value);
    }

    /**
     * A unary store whose receiver checks can be shared by consecutive calls. Preparation has no effects and returns a
     * slot or a negative number to leave the loop. The slot is valid only for that receiver, until any other mutation
     * or script execution. A successful store must preserve it. Each call checks its argument and any changing limits,
     * and returns false without effects if the ordinary operation is needed.
     */
    interface PreparedStore extends NumericStore {
        int prepare(JSValue receiver);

        boolean putPrepared(JSValue receiver, int slot, double value);

        boolean putPrepared(JSValue receiver, int slot, JSValue value);
    }

    /**
     * An ordinary callback that is pure on a receiver of one type and at most two primitive arguments: converting them
     * runs no script. It can still raise an exception, such as a RangeError for a count. An ordinary call leaves that
     * pending. A caller that runs ahead drops it, because the call it stands for may never happen.
     *
     * @param numberFunction
     *            what the callback computes from numbers, or null
     */
    record Primitive(JSNativeCallback callback, Class<? extends JSValue> type,
            NumberFunction numberFunction) implements Pure {
        public Primitive(JSNativeCallback callback, Class<? extends JSValue> type) {
            this(callback, type, null);
        }

        /** An object can run script as it converts, and neither a symbol nor a BigInt converts to a number. */
        public static boolean accepts(JSValue argument) {
            return !(argument instanceof JSObject || argument instanceof JSSymbol || argument instanceof JSBigInt);
        }

        private boolean accepts(JSValue receiver, int arity, JSValue first, JSValue second) {
            // A missing argument is undefined, which passes the test.
            return accepts(first) && accepts(second) && arity <= 2 && type.isInstance(receiver);
        }

        private static JSValue[] arguments(int arity, JSValue first, JSValue second) {
            return switch (arity) {
                case 0 -> JSValue.NO_ARGS;
                case 1 -> new JSValue[]{first};
                default -> new JSValue[]{first, second};
            };
        }

        @Override
        public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
            return callback.call(context, thisArg, args);
        }

        /** The result for arguments that all are numbers, or null. */
        private JSValue compute(int arity, JSValue first, JSValue second) {
            // A third argument matters to a function that folds.
            if (!numberFunction.accepts(arity) || arity > 2 && numberFunction.folds()
                    || !(first instanceof JSNumber number)) {
                return null;
            }
            if (numberFunction.form().arity == 1) {
                return numberFunction.box(numberFunction.compute(number.value(), 0));
            }
            return second instanceof JSNumber other
                    ? numberFunction.box(numberFunction.compute(number.value(), other.value()))
                    : null;
        }

        @Override
        public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
            JSValue result = numberFunction == null ? null : compute(arity, first, second);
            if (result != null) {
                return result;
            }
            if (!accepts(receiver, arity, first, second)) {
                return null;
            }
            try {
                result = callback.call(context, receiver, arguments(arity, first, second));
            } catch (JSException | JSErrorException | StackOverflowError e) {
                result = null;
            }
            if (context.hasPendingException()) {
                context.clearPendingException();
                return null;
            }
            return result;
        }

        @Override
        public JSValue tryCall(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
            JSValue result = numberFunction == null ? null : compute(arity, first, second);
            if (result == null && !accepts(receiver, arity, first, second)) {
                return null;
            }
            context.getVirtualMachine().checkExecutionInterrupt();
            return result != null ? result : callback.call(context, receiver, arguments(arity, first, second));
        }
    }

    /**
     * A function of its operands alone. It runs no script and has no effect, so a caller can drop the result and repeat
     * the call. That lets a loop run a whole iteration ahead and give it back to ordinary dispatch when a later step
     * fails. A callback that counts its calls is not pure. One that reads the clock is, because no script can tell a
     * repeated call from a slower one. For some others, the caller has to do what their {@link Contract} says.
     */
    interface Pure extends Direct {
        default Contract contract() {
            return Contract.PURE;
        }

        /**
         * The same function for number arguments. An implementation that needs no boxed argument overrides this. The
         * operand of a missing argument has no meaning.
         */
        default JSValue evaluate(JSContext context, JSValue receiver, int arity, double first, double second) {
            return evaluate(context, receiver, arity, arity > 0 ? JSNumber.of(first) : JSUndefined.INSTANCE,
                    arity > 1 ? JSNumber.of(second) : JSUndefined.INSTANCE);
        }

        /**
         * Evaluate without the interrupt check of a native call, and without leaving an exception pending.
         *
         * @param arity
         *            the number of arguments supplied. The operand of a missing argument is undefined.
         * @return null to request the ordinary call with the same operands
         */
        JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second);

        /**
         * What the callback computes if all of its arguments are numbers, whatever the receiver is. A caller that has
         * them unboxed can compute it without a call.
         *
         * @return null when there is no such function
         */
        default NumberFunction numberFunction() {
            return null;
        }

        /**
         * What the callback reads from its receiver, by way of a number at most. A caller that has the number unboxed
         * can read it without a call.
         *
         * @return null when there is no such method
         */
        default NumberMethod numberMethod() {
            return null;
        }

        /**
         * A value like the ones that calls with such operands return, from which a plan learns about what it does with
         * the result.
         *
         * @return null when it would take a call to find out
         */
        default JSValue sample(JSContext context, JSValue receiver, JSValue first, JSValue second) {
            return null;
        }

        @Override
        default JSValue tryCall(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
            JSValue result = evaluate(context, receiver, arity, first, second);
            if (result != null) {
                context.getVirtualMachine().checkExecutionInterrupt();
            }
            return result;
        }
    }

    /**
     * An ordinary callback that only looks at an object. It is pure whenever the answer comes from what the object
     * itself has, so that no script can run.
     *
     * @param answer
     *            gives the answer, or null to request the ordinary call
     * @param contract
     *            what the answer depends on
     */
    record Query(JSNativeCallback callback, Answer answer, Contract contract) implements Pure {
        @Override
        public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
            return callback.call(context, thisArg, args);
        }

        @Override
        public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
            return answer.find(context, receiver, arity, first, second);
        }

        @Override
        public JSValue sample(JSContext context, JSValue receiver, JSValue first, JSValue second) {
            return first == null ? null : evaluate(context, receiver, 1, first, JSUndefined.INSTANCE);
        }

        /** The question that a {@link Query} answers. The operand of a missing argument is undefined. */
        @FunctionalInterface
        public interface Answer {
            JSValue find(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second);
        }
    }

    /**
     * A keyed read is side-effect-free and can be repeated. A predicate always returns a boolean. Missing arguments are
     * undefined and arguments after the key are ignored. The guarded implementation cannot throw or reenter the VM.
     */
    record Read(JSNativeCallback callback, Class<? extends JSValue> type, Reader get,
            boolean predicate) implements Pure {
        @Override
        public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
            return callback.call(context, thisArg, args);
        }

        @Override
        public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
            // A host-supplied BigInteger can reenter the VM through hashCode or equals.
            return !type.isInstance(receiver) || first instanceof JSBigInt ? null : get.apply(receiver, first);
        }

        @Override
        public JSValue tryCall(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
            // A host-supplied BigInteger can reenter the VM through hashCode or equals.
            if (!type.isInstance(receiver) || first instanceof JSBigInt) {
                return null;
            }
            context.getVirtualMachine().checkExecutionInterrupt();
            return get.apply(receiver, first);
        }
    }

    @FunctionalInterface
    interface Reader {
        JSValue apply(JSValue receiver, JSValue key);
    }

    /** A {@link Source} that belongs to the realm of the function. */
    record RealmSource(Function<JSContext, DoubleSupplier> sample, JSNativeCallback boxed) implements JSNativeCallback {
        @Override
        public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
            return boxed.call(context, thisArg, args);
        }

        @Override
        public JSNativeCallback forRealm(JSContext context) {
            return new Source(sample.apply(context), boxed);
        }
    }

    /**
     * A function like the pure ones, except that it records in the realm the match that it has found, from where
     * {@code RegExp.$1} and the others read it. A caller that runs ahead can only repeat the call after it has put back
     * the record of the last call that is certain to happen. Only a getter reads the record, and no such caller runs
     * one.
     */
    interface Recording extends Pure {
        @Override
        default Contract contract() {
            return Contract.RECORDING;
        }
    }

    /**
     * Sample a fresh value for each call. The boxed form may cache the representation of the current value.
     *
     * @param numberFunction
     *            the function that takes the sample
     */
    record Source(DoubleSupplier sample, JSNativeCallback boxed,
            NumberFunction numberFunction) implements Pure, DoubleUnaryOperator {
        public Source(DoubleSupplier sample, JSNativeCallback boxed) {
            this(sample, boxed, NumberFunction.source(sample));
        }

        @Override
        public double applyAsDouble(double ignored) {
            return sample.getAsDouble();
        }

        @Override
        public DoubleUnaryOperator bindNumber(JSValue receiver, int arity) {
            return arity == 0 ? this : null;
        }

        @Override
        public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
            return boxed.call(context, thisArg, JSValue.NO_ARGS);
        }

        @Override
        public Contract contract() {
            return sample instanceof RandomNumbers ? Contract.DRAWING : Contract.PURE;
        }

        @Override
        public CallingConvention convention() {
            return CallingConvention.NULLARY;
        }

        @Override
        public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
            return boxed.call(context, receiver, JSValue.NO_ARGS);
        }

        @Override
        public JSValue tryCall(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
            context.getVirtualMachine().checkExecutionInterrupt();
            return boxed.call(context, receiver, JSValue.NO_ARGS);
        }
    }

    /** A null context means that the caller already checked for interruption. */
    @FunctionalInterface
    interface Store {
        JSValue put(JSContext context, JSValue receiver, JSValue first, JSValue second);
    }

    /**
     * A built-in that calls a function of the script for each element of an array.
     *
     * @param code
     *            what it does as code for the plan of a loop that calls it
     */
    record Traversing(JSNativeCallback callback, BuiltinCode code) implements JSNativeCallback {
        @Override
        public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
            return callback.call(context, thisArg, args);
        }
    }

    /** A numeric unary call ignores its receiver and can pass its result directly to a numeric consumer. */
    interface UnaryNumber extends Direct, DoubleUnaryOperator {
        @Override
        default DoubleUnaryOperator bindNumber(JSValue receiver, int arity) {
            return arity == 1 ? this : null;
        }

        @Override
        default CallingConvention convention() {
            return CallingConvention.UNARY_NUMBER;
        }

        @Override
        default JSValue tryCall(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
            if (arity != 1 || !(first instanceof JSNumber number)) {
                return null;
            }
            context.getVirtualMachine().checkExecutionInterrupt();
            return JSNumber.of(applyAsDouble(number.value()));
        }
    }

    /**
     * A keyed store accepts undefined for missing arguments, ignores excess ones and returns the receiver. The store
     * may change only the underlying storage, without throwing, changing method bindings or reentering the VM. The
     * optional pure lookup returns the exact callback that reads back the assigned value, or a nullary inverse that
     * restores the receiver and returns its non-NaN input unchanged. Returning null disables forwarding.
     */
    record Write(JSNativeCallback callback, Class<? extends JSValue> type, int arity, Effect effect, Store store,
            Function<JSValue, JSNativeCallback> readBack) implements Direct {
        @Override
        public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
            return callback.call(context, thisArg, args);
        }

        public Write {
            if (effect == null || effect == Effect.REVERSIBLE && arity != 1 || effect == Effect.ASSIGN && arity != 2
                    || effect == Effect.INSERT && arity != 1 || store instanceof NumericStore && arity != 1) {
                throw new IllegalArgumentException("Invalid native write contract");
            }
        }

        /**
         * Whether the store takes place with these operands. A store into another object, or another one into this
         * object, does not change that.
         */
        public boolean accepts(JSValue receiver, JSValue first) {
            return type.isInstance(receiver) && (keyed()
                    ? !(first instanceof JSBigInt)
                    : !(receiver instanceof JSArray array) || array.canAppendDense());
        }

        public JSNativeCallback forwardTo(JSValue receiver) {
            return readBack == null ? null : readBack.apply(receiver);
        }

        public boolean keyed() {
            return effect == Effect.ASSIGN || effect == Effect.INSERT;
        }

        /** Make the store, or return null without any effect if it does not take place with these operands. */
        public JSValue tryStore(JSValue receiver, JSValue first, JSValue second) {
            return type.isInstance(receiver) && !(keyed() && first instanceof JSBigInt)
                    ? store.put(null, receiver, first, second)
                    : null;
        }

        @Override
        public JSValue tryCall(JSContext context, JSValue receiver, int count, JSValue first, JSValue second) {
            if (!type.isInstance(receiver)) {
                return null;
            }
            if (keyed()) {
                if (first instanceof JSBigInt) {
                    return null;
                }
                context.getVirtualMachine().checkExecutionInterrupt();
                return store.put(null, receiver, first, second);
            }
            return count == arity ? store.put(context, receiver, first, second) : null;
        }
    }
}
