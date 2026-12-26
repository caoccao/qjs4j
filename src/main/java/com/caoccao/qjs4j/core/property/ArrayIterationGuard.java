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

package com.caoccao.qjs4j.core.property;

import static com.caoccao.qjs4j.core.JSObject.PROPERTY_LAYOUT;

import com.caoccao.qjs4j.core.JSArray;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.JSValue;

/**
 * Tells whether iterating an array runs nothing but the engine's own code, so that nobody can see whether there is an
 * iterator at all. V8 calls this condition the array iterator protector.
 * <p>
 * It holds while {@code Array.prototype[Symbol.iterator]} and {@code %ArrayIteratorPrototype%.next} are the intrinsic
 * functions and no array iterator inherits a {@code return} method. A script can change any of that, so every use asks
 * again. The shapes of the objects involved show that nothing was added, removed or redefined since the last time. The
 * two functions are data properties, whose values a shape does not cover.
 */
public final class ArrayIterationGuard {
    /** A longer prototype chain than this never passes. */
    private static final int MAX_CHAIN_LENGTH = 8;
    private final JSObject arrayPrototype;
    /** {@code %ArrayIteratorPrototype%} and everything it inherits from, or null until the guard has held once. */
    private JSObject[] chain;
    /** A shape without {@code Symbol.iterator} that arrays share. A shared shape never changes. */
    private JSShape commonShape;
    private final JSObject iteratorPrototype;
    private final JSValue next;
    private int nextOffset;
    /** The shape of the array prototype, followed by the shapes of the chain. */
    private JSShape[] shapes;
    private final JSValue values;
    private int valuesOffset;
    private int[] versions;

    /**
     * @param arrayPrototype
     *            {@code %Array.prototype%}
     * @param values
     *            {@code %Array.prototype.values%}
     * @param iteratorPrototype
     *            {@code %ArrayIteratorPrototype%}
     * @param next
     *            {@code %ArrayIteratorPrototype%.next}
     */
    public ArrayIterationGuard(JSObject arrayPrototype, JSValue values, JSObject iteratorPrototype, JSValue next) {
        this.arrayPrototype = arrayPrototype;
        this.values = values;
        this.iteratorPrototype = iteratorPrototype;
        this.next = next;
    }

    /**
     * Whether iterating an array can only read its elements, one after the other. Reading an element can still run a
     * getter.
     *
     * @param array
     *            the array
     * @return true when no script can tell that there is no iterator
     */
    public boolean covers(JSArray array) {
        return inheritsValues(array) && isIntact();
    }

    /** Find the properties again after a change, which can be one that does not matter. */
    private boolean examine() {
        chain = null;
        int iteratorOffset = PROPERTY_LAYOUT.offset(arrayPrototype, JSPropertyKey.SYMBOL_ITERATOR);
        int stepOffset = PROPERTY_LAYOUT.offset(iteratorPrototype, JSPropertyKey.NEXT);
        if (!isData(arrayPrototype, iteratorOffset) || !isData(iteratorPrototype, stepOffset)) {
            return false;
        }
        int length = 0;
        for (JSObject link = iteratorPrototype; link != null; link = PROPERTY_LAYOUT.prototype(link)) {
            if (++length > MAX_CHAIN_LENGTH || !PROPERTY_LAYOUT.ordinary(link)
                    || PROPERTY_LAYOUT.offset(link, JSPropertyKey.RETURN) >= 0) {
                return false;
            }
        }
        JSObject[] links = new JSObject[length];
        shapes = new JSShape[length + 1];
        versions = new int[length + 1];
        JSObject link = arrayPrototype;
        for (int i = 0; i <= length; i++) {
            shapes[i] = PROPERTY_LAYOUT.shape(link);
            versions[i] = shapes[i].getVersion();
            if (i < length) {
                link = i == 0 ? iteratorPrototype : PROPERTY_LAYOUT.prototype(link);
                links[i] = link;
            }
        }
        valuesOffset = iteratorOffset;
        nextOffset = stepOffset;
        chain = links;
        return hasIntrinsicMethods();
    }

    /**
     * The method that steps an array iterator.
     *
     * @return {@code %ArrayIteratorPrototype%.next}
     */
    public JSValue getNext() {
        return next;
    }

    private boolean hasIntrinsicMethods() {
        return PROPERTY_LAYOUT.read(arrayPrototype, valuesOffset) == values
                && PROPERTY_LAYOUT.read(iteratorPrototype, nextOffset) == next;
    }

    /**
     * Whether an iterator of the engine inherits no {@code return} method, which a loop or a pattern that stops early
     * would have to call. The iterators of arrays, maps, sets and strings differ in their first prototype only.
     *
     * @param iterator
     *            the iterator
     * @return false when the ordinary lookup has to find out
     */
    public boolean hasNothingToClose(JSObject iterator) {
        JSObject prototype = PROPERTY_LAYOUT.prototype(iterator);
        return prototype != null && PROPERTY_LAYOUT.shape(iterator).getPropertyCount() == 0 && isIntact()
                && (prototype == iteratorPrototype || PROPERTY_LAYOUT.ordinary(prototype)
                        && PROPERTY_LAYOUT.prototype(prototype) == PROPERTY_LAYOUT.prototype(iteratorPrototype)
                        && PROPERTY_LAYOUT.offset(prototype, JSPropertyKey.RETURN) < 0);
    }

    /**
     * Whether an array finds {@code Symbol.iterator} on {@code %Array.prototype%}. This says nothing about what it
     * finds there.
     *
     * @param array
     *            the array
     * @return true when the array is an ordinary one of this realm without a property of its own in the way
     */
    public boolean inheritsValues(JSArray array) {
        if (PROPERTY_LAYOUT.prototype(array) != arrayPrototype) {
            return false;
        }
        JSShape shape = PROPERTY_LAYOUT.shape(array);
        if (shape == commonShape) {
            return true;
        }
        if (shape.getPropertyOffset(JSPropertyKey.SYMBOL_ITERATOR) >= 0) {
            return false;
        }
        if (commonShape == null && shape.isShared()) {
            commonShape = shape;
        }
        return true;
    }

    /**
     * Whether the condition holds for arrays in general.
     *
     * @return true when the intrinsic methods are in place and an array iterator has nothing to close
     */
    public boolean isIntact() {
        return isUnchanged() ? hasIntrinsicMethods() : examine();
    }

    private boolean isUnchanged() {
        JSObject[] links = chain;
        if (links == null || !isUnchanged(arrayPrototype, 0)) {
            return false;
        }
        JSObject expected = iteratorPrototype;
        for (int i = 0; i < links.length; i++) {
            if (links[i] != expected || !isUnchanged(expected, i + 1)) {
                return false;
            }
            expected = PROPERTY_LAYOUT.prototype(expected);
        }
        return expected == null;
    }

    private boolean isUnchanged(JSObject object, int index) {
        JSShape shape = shapes[index];
        return PROPERTY_LAYOUT.shape(object) == shape && shape.getVersion() == versions[index];
    }

    private static boolean isData(JSObject object, int offset) {
        return offset >= 0 && (PROPERTY_LAYOUT.shape(object).getFlagsAt(offset) & JSShape.ACCESSOR) == 0;
    }
}
