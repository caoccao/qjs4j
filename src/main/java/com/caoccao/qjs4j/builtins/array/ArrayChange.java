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

package com.caoccao.qjs4j.builtins.array;

import com.caoccao.qjs4j.core.JSArray;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSNativeCallback;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;

/**
 * The methods of {@code Array.prototype} that change an array, and the last step of its sort. They run no script on an
 * ordinary array whose elements are all its own, and can take the change back.
 */
public enum ArrayChange implements JSNativeCallback.Change {
    /**
     * The receiver gets the elements of the first argument, a sorted copy that no script has seen, and the other way.
     */
    EXCHANGE(ArrayChange::reject) {
        @Override
        JSValue change(JSContext context, JSArray array, int arity, JSValue first, JSValue second) {
            return array.exchangeElements((JSArray) first) ? array : null;
        }

        @Override
        public JSValue save(JSContext context, JSArray array, JSValue first, JSValue second) {
            return first;
        }

        @Override
        public void undo(JSArray array, int length, JSValue saved, JSValue result) {
            array.takeElements((JSArray) saved);
        }
    },
    FILL(ArrayPrototype::fill) {
        @Override
        JSValue change(JSContext context, JSArray array, int arity, JSValue first, JSValue second) {
            long length = array.getLength();
            return DenseCopies.isIndex(second)
                    && array.fillDense(length, first, DenseCopies.position(second, length, 0), length) ? array : null;
        }

        @Override
        public JSValue save(JSContext context, JSArray array, JSValue first, JSValue second) {
            long start = DenseCopies.position(second, array.getLength(), 0);
            return array.copyRange(context, start, array.getLength() - start);
        }

        @Override
        public void undo(JSArray array, int length, JSValue saved, JSValue result) {
            JSArray elements = (JSArray) saved;
            array.replaceElements(length - (int) elements.getLength(), elements);
        }
    },
    /** A hole needs the ordinary method, because the result does not tell that there has been one. */
    POP(ArrayPrototype::pop) {
        @Override
        JSValue change(JSContext context, JSArray array, int arity, JSValue first, JSValue second) {
            int last = (int) array.getLength() - 1;
            return last < 0 ? noElement(array) : array.getDenseElement(last) != null ? array.popDense() : null;
        }

        @Override
        public void undo(JSArray array, int length, JSValue saved, JSValue result) {
            if (array.getLength() < length) {
                array.tryAppendDense(null, result);
            }
        }
    },
    REVERSE(ArrayPrototype::reverse) {
        @Override
        JSValue change(JSContext context, JSArray array, int arity, JSValue first, JSValue second) {
            return array.getLength() <= MAX_LENGTH && array.reverseDense() ? array : null;
        }

        @Override
        public void undo(JSArray array, int length, JSValue saved, JSValue result) {
            array.reverseElements(0, length / 2);
        }
    },
    /** The same goes for a hole here. */
    SHIFT(ArrayPrototype::shift) {
        @Override
        JSValue change(JSContext context, JSArray array, int arity, JSValue first, JSValue second) {
            return array.getLength() == 0
                    ? noElement(array)
                    : array.getDenseElement(0) != null ? array.shiftDense() : null;
        }

        @Override
        public void undo(JSArray array, int length, JSValue saved, JSValue result) {
            if (array.getLength() < length) {
                array.unshiftDense(new JSValue[]{result});
            }
        }
    },
    /** Only what removes elements. The result has them. */
    SPLICE(ArrayPrototype::splice) {
        @Override
        JSValue change(JSContext context, JSArray array, int arity, JSValue first, JSValue second) {
            if (arity == 0 || !DenseCopies.isIndex(first) || arity == 2 && !(second instanceof JSNumber)
                    || !context.hasIntrinsicSpecies(array)) {
                return null;
            }
            long length = array.getLength();
            long start = DenseCopies.position(first, length, 0);
            long count = second instanceof JSNumber number
                    ? Math.max(0, Math.min((long) number.value(), length - start))
                    : length - start;
            JSArray removed = array.copyRange(context, start, count);
            return removed != null && array.spliceDense(length, start, count, JSValue.NO_ARGS) ? removed : null;
        }

        @Override
        public JSValue save(JSContext context, JSArray array, JSValue first, JSValue second) {
            return JSNumber.of(DenseCopies.position(first, array.getLength(), 0));
        }

        @Override
        public void undo(JSArray array, int length, JSValue saved, JSValue result) {
            array.insertElements((int) ((JSNumber) saved).value(), (JSArray) result);
        }
    },
    UNSHIFT(ArrayPrototype::unshift) {
        @Override
        JSValue change(JSContext context, JSArray array, int arity, JSValue first, JSValue second) {
            JSValue[] values = switch (arity) {
                case 0 -> JSValue.NO_ARGS;
                case 1 -> new JSValue[]{first};
                default -> new JSValue[]{first, second};
            };
            return array.unshiftDense(values) ? JSNumber.of(array.getLength()) : null;
        }

        @Override
        public void undo(JSArray array, int length, JSValue saved, JSValue result) {
            array.spliceDense(array.getLength(), 0, array.getLength() - length, JSValue.NO_ARGS);
        }
    };

    /** The most elements that {@link #REVERSE} exchanges at once. The host can interrupt the method after as many. */
    private static final int MAX_LENGTH = 1 << 16;
    /** A change of an array with more elements takes long enough to let the host interrupt it before. */
    private static final int MAX_LENGTH_WITHOUT_POLL = 1 << 10;

    /** The method for all other cases. */
    private final JSNativeCallback method;

    ArrayChange(JSNativeCallback method) {
        this.method = method;
    }

    @Override
    public JSValue call(JSContext context, JSValue thisArg, JSValue... args) {
        return method.call(context, thisArg, args);
    }

    /** Make the change. Return null, with nothing changed, if it takes the ordinary method. */
    abstract JSValue change(JSContext context, JSArray array, int arity, JSValue first, JSValue second);

    @Override
    public JSValue evaluate(JSContext context, JSValue receiver, int arity, JSValue first, JSValue second) {
        if (arity > 2 || !(receiver instanceof JSArray array)) {
            return null;
        }
        if (array.getLength() > MAX_LENGTH_WITHOUT_POLL) {
            context.getVirtualMachine().checkExecutionInterrupt();
        }
        return change(context, array, arity, first, second);
    }

    @Override
    public boolean returnsReceiver() {
        return this == EXCHANGE || this == FILL || this == REVERSE;
    }

    /** What removing an element from an empty array gives, or null if that takes the method, which can throw. */
    private static JSValue noElement(JSArray array) {
        return array.hasFastElements() ? JSUndefined.INSTANCE : null;
    }

    private static JSValue reject(JSContext context, JSValue thisArg, JSValue... args) {
        throw new UnsupportedOperationException("No script can call this step");
    }
}
