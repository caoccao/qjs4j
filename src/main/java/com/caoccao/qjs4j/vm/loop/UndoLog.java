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

import com.caoccao.qjs4j.core.JSArray;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSDataView;
import com.caoccao.qjs4j.core.JSFunction;
import com.caoccao.qjs4j.core.JSMap;
import com.caoccao.qjs4j.core.JSNativeCallback;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSSet;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSTypedArray;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.function.NumberStore;

import java.util.Arrays;

import static com.caoccao.qjs4j.core.JSObject.PROPERTY_LAYOUT;

/**
 * Makes the stores of a {@link LoopNest} at once, and takes them back if the interpreter has to repeat them.
 * <p>
 * The stores of a plan usually wait for the end of the iteration, after its last guard. A loop in a function that the
 * plan contains can make any number of them, and the interpreter cannot take over inside of it. So these stores take
 * place in the order of the script, and the log keeps what was there before. No script runs until the iteration is
 * certain to complete, which empties the log, or until all of its stores have been taken back. That includes an
 * iteration that ends with an exception of the host.
 */
public final class UndoLog {
    private static final byte APPENDED = 0;
    /** Bytes of a buffer. Behind this kind are those for 2, 4 and 8 bytes. */
    private static final byte BYTES = 7;
    /** A built-in method that has changed an array. */
    private static final byte CHANGE = 6;
    private static final byte ELEMENT = 1;
    private static final byte ENTRY = 2;
    /** An element past the end of an array, which had another length before. */
    private static final byte EXTENDED = 11;
    private static final int INITIAL_CAPACITY = 16;
    /** The most elements of arrays that the log keeps for changes. A loop in a function can change them many times. */
    private static final int MAX_KEPT_ELEMENTS = 1 << 20;
    private static final byte NEW_ENTRY = 3;
    private static final byte NUMBER = 4;
    private static final byte PROPERTY = 5;

    /** The methods of the changes. */
    private JSNativeCallback.Change[] changes = new JSNativeCallback.Change[0];
    private int count;
    /** The elements that the changes have saved. */
    private long keptElements;
    /** The keys of the entries of a map or a set, or what else a change has saved. */
    private JSValue[] keys = JSValue.NO_ARGS;
    private byte[] kinds = new byte[0];
    /** The numbers that were there before, or the bits that a view or a typed array had. */
    private double[] numbers = new double[0];
    private JSObject[] objects = new JSObject[0];
    /** The index of an element, the slot of a property, the offset of a number in a view or the length of an array. */
    private int[] places = new int[0];
    private JSValue[] values = JSValue.NO_ARGS;

    /**
     * Change an array as one of its methods does.
     *
     * @param source
     *            the collection that the loop iterates, which must not change
     * @return the result, or null, with nothing changed, when that takes the method itself
     */
    public JSValue change(JSNativeCallback.Change change, JSContext context, JSValue receiver, int arity, JSValue first,
            JSValue second, JSObject source) {
        if (!(receiver instanceof JSArray array) || GeneralValueLoop.changesSource(array, source)) {
            return null;
        }
        JSValue saved = change.save(context, array, first, second);
        if (saved instanceof JSArray elements) {
            keptElements += elements.getLength();
        }
        if (saved == null || keptElements > MAX_KEPT_ELEMENTS) {
            return null;
        }
        if (count == kinds.length) {
            // There is nothing to undo if this fails.
            grow();
        }
        int length = (int) array.getLength();
        JSValue result = change.evaluate(context, array, arity, first, second);
        if (result != null) {
            int entry = note(array, CHANGE, length);
            changes[entry] = change;
            keys[entry] = saved;
            values[entry] = result;
        }
        return result;
    }

    /** Keep the stores so far. */
    public void commit() {
        count = 0;
        keptElements = 0;
    }

    private void grow() {
        int capacity = Math.max(2 * count, INITIAL_CAPACITY);
        changes = Arrays.copyOf(changes, capacity);
        keys = Arrays.copyOf(keys, capacity);
        kinds = Arrays.copyOf(kinds, capacity);
        numbers = Arrays.copyOf(numbers, capacity);
        objects = Arrays.copyOf(objects, capacity);
        places = Arrays.copyOf(places, capacity);
        values = Arrays.copyOf(values, capacity);
    }

    /**
     * Note a store that is about to take place. Return the number under which the log keeps what else it needs. That is
     * only known afterwards, and so are the arrays that keep it, because the log can grow.
     */
    private int note(JSObject object, byte kind, int place) {
        if (count == kinds.length) {
            grow();
        }
        objects[count] = object;
        kinds[count] = kind;
        places[count] = place;
        return count++;
    }

    /**
     * Store an element of an array, a typed array or a plain object.
     *
     * @param source
     *            the collection that the loop iterates, which must not change
     * @return false, with nothing changed, when that takes more than a store
     */
    public boolean putElement(JSValue receiver, double key, double number, JSObject source) {
        int index = (int) key;
        if (receiver instanceof JSArray array && index == key && index >= 0 && array != source) {
            double before = array.getDenseNumber(index);
            if (JSArray.isDenseNumber(before) && array.setDenseNumber(index, number)) {
                int entry = note(array, NUMBER, index);
                numbers[entry] = before;
                return true;
            }
        } else if (receiver instanceof JSTypedArray array) {
            if (!GeneralValueLoop.acceptsElement(array, key, null, source)) {
                return false;
            }
            // Another view can read the bytes as something else, so all bits of a NaN matter.
            int entry = note(array, NUMBER, index);
            numbers[entry] = Double.longBitsToDouble(array.getBits(index));
            array.setElement(index, number);
            return true;
        } else if (index == key) {
            double before = JSObject.getUnboxedElement(receiver, index);
            if (JSArray.isDenseNumber(before) && JSObject.replaceElement(receiver, index, number)) {
                int entry = note((JSObject) receiver, NUMBER, index);
                numbers[entry] = before;
                return true;
            }
        }
        return putElement(receiver, key, JSNumber.of(number), source);
    }

    /** The same for any value. */
    public boolean putElement(JSValue receiver, double key, JSValue value, JSObject source) {
        if (!GeneralValueLoop.acceptsElement(receiver, key, value, source)) {
            return false;
        }
        int index = (int) key;
        if (receiver instanceof JSTypedArray array) {
            return putElement(array, key, ((JSNumber) value).value(), source);
        }
        JSObject object = (JSObject) receiver;
        if (!(object instanceof JSArray array)) {
            int entry = note(object, ELEMENT, index);
            values[entry] = object.getOwnElement(index);
        } else if (index == array.getLength()) {
            note(array, APPENDED, index);
        } else if (index > array.getLength()) {
            note(array, EXTENDED, (int) array.getLength());
        } else {
            int entry = note(array, ELEMENT, index);
            values[entry] = array.getDenseElement(index);
        }
        GeneralValueLoop.putElement(object, key, value);
        return true;
    }

    /** Store into a collection as one of its methods does. */
    public boolean putItem(JSNativeCallback.Write write, JSValue receiver, JSValue first, JSValue second,
            JSObject source) {
        if (!GeneralValueLoop.acceptsItem(write, receiver, first, source)) {
            return false;
        }
        if (receiver instanceof JSArray array) {
            note(array, APPENDED, 0);
        } else if (receiver instanceof JSMap map) {
            JSValue before = map.mapGet(first);
            int entry = note(map, map.mapHas(first) ? ENTRY : NEW_ENTRY, 0);
            keys[entry] = first;
            values[entry] = before;
        } else if (receiver instanceof JSSet set) {
            if (set.setHas(first)) {
                return true;
            }
            int entry = note(set, NEW_ENTRY, 0);
            keys[entry] = first;
        } else {
            return false;
        }
        GeneralValueLoop.putItem(((JSObject) receiver).getContext(), write, receiver, first, second);
        return true;
    }

    /**
     * Store the value of a property whose name is a string that the script computes. A plan looks up functions only
     * once for a batch, so the property must not hold one.
     *
     * @param global
     *            the global object, whose properties can have registers
     * @return false, with nothing changed, unless a plain object has the property
     */
    public boolean putNamed(JSValue receiver, JSValue key, JSValue value, JSObject global) {
        if (!(receiver instanceof JSObject object) || object == global || !(key instanceof JSString name)) {
            return false;
        }
        int slot = PROPERTY_LAYOUT.findWritable(object, name.value());
        if (slot < 0 || PROPERTY_LAYOUT.read(object, slot) instanceof JSFunction) {
            return false;
        }
        replace(object, slot, value);
        return true;
    }

    /**
     * Store a number as a method of a view does.
     *
     * @return false, with nothing changed, when that takes the method itself
     */
    public boolean putNumber(NumberStore store, JSValue receiver, double place, double number, JSObject source) {
        if (!GeneralValueLoop.acceptsNumber(store, receiver, place, source)) {
            return false;
        }
        JSDataView view = (JSDataView) receiver;
        int size = store.size();
        int entry = note(view, (byte) (BYTES + Integer.numberOfTrailingZeros(size)), (int) place);
        numbers[entry] = Double.longBitsToDouble(view.getBits(view.locate(place, size), size, false));
        store.store(view, place, number);
        return true;
    }

    /** Store the value of a property that an object has. */
    public void replace(JSValue receiver, int slot, JSValue value) {
        JSObject object = (JSObject) receiver;
        int entry = note(object, PROPERTY, slot);
        values[entry] = PROPERTY_LAYOUT.read(object, slot);
        PROPERTY_LAYOUT.replace(object, slot, value);
    }

    /** Take back the stores since the last {@link #commit}, the last one first. */
    void undo() {
        keptElements = 0;
        while (count > 0) {
            int last = --count;
            JSObject object = objects[last];
            switch (kinds[last]) {
                case APPENDED -> ((JSArray) object).popDense();
                case CHANGE -> changes[last].undo((JSArray) object, places[last], keys[last], values[last]);
                case ELEMENT -> {
                    if (object instanceof JSArray array) {
                        array.setDenseElement(places[last], values[last]);
                    } else {
                        object.restoreElement(places[last], values[last]);
                    }
                }
                case ENTRY -> ((JSMap) object).mapSet(keys[last], values[last]);
                case EXTENDED -> ((JSArray) object).setLength(places[last]);
                case NEW_ENTRY -> {
                    if (object instanceof JSMap map) {
                        map.mapDelete(keys[last]);
                    } else {
                        ((JSSet) object).setDelete(keys[last]);
                    }
                }
                case NUMBER -> {
                    if (object instanceof JSTypedArray array) {
                        array.putBits(places[last], Double.doubleToRawLongBits(numbers[last]));
                    } else {
                        GeneralValueLoop.putElement(object, places[last], numbers[last]);
                    }
                }
                case PROPERTY -> PROPERTY_LAYOUT.replace(object, places[last], values[last]);
                default -> {
                    JSDataView view = (JSDataView) object;
                    int size = 1 << kinds[last] - BYTES;
                    view.putBits(view.locate(places[last], size), size, false,
                            Double.doubleToRawLongBits(numbers[last]));
                }
            }
        }
    }
}
