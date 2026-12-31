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

import java.lang.ref.WeakReference;

/**
 * Tells whether iterating a built-in collection runs nothing but the engine's own code, so that nobody can see whether
 * there is an iterator at all. There is one guard each for arrays, maps, sets, strings and typed arrays. V8 calls these
 * conditions iterator protectors.
 * <p>
 * For arrays, it holds while {@code Array.prototype[Symbol.iterator]} and {@code %ArrayIteratorPrototype%.next} are the
 * intrinsic functions and no array iterator inherits a {@code return} method. A script can change any of that, so every
 * use asks again. The shapes of the objects involved show that nothing was added, removed or redefined since the last
 * time. The two functions are data properties, whose values a shape does not cover.
 */
public final class IterationGuard {
    /** A longer prototype chain than this never passes. */
    private static final int MAX_CHAIN_LENGTH = 8;
    /** The prototype of the iterators and everything it inherits from, or null until the guard has held once. */
    private JSObject[] chain;
    private final JSObject collectionPrototype;
    /**
     * The last prototype between a collection and their common one, such as that of a kind of typed array. It can
     * belong to a class of the script, which the guard does not keep alive.
     */
    private WeakReference<JSObject> commonPrototype = new WeakReference<>(null);
    private JSShape commonPrototypeShape;
    private int commonPrototypeVersion;
    /** A shape without {@code Symbol.iterator} that the collections share. A shared shape never changes. */
    private JSShape commonShape;
    /** The link of the chain whose {@code Symbol.iterator} an iterator inherits, or null if there is no such one. */
    private JSObject identityHolder;
    private int identityOffset;
    /** What an iterator inherits as {@code Symbol.iterator} from the start on, which returns its receiver. */
    private final JSValue iteratorIdentity;
    private final JSObject iteratorPrototype;
    private final JSValue next;
    private int nextOffset;
    /** The shape of the prototype of the collections, followed by the shapes of the chain. */
    private JSShape[] shapes;
    private final JSValue values;
    private int valuesOffset;
    private int[] versions;

    /**
     * @param collectionPrototype
     *            what the collections inherit from, such as {@code %Array.prototype%}
     * @param values
     *            its intrinsic {@code Symbol.iterator}, such as {@code %Array.prototype.values%}
     * @param iteratorPrototype
     *            what their iterators inherit from, such as {@code %ArrayIteratorPrototype%}
     * @param next
     *            the intrinsic method of that name there
     */
    public IterationGuard(JSObject collectionPrototype, JSValue values, JSObject iteratorPrototype, JSValue next) {
        this.collectionPrototype = collectionPrototype;
        this.values = values;
        this.iteratorPrototype = iteratorPrototype;
        this.next = next;
        iteratorIdentity = iteratorPrototype == null ? null : iteratorPrototype.get(JSPropertyKey.SYMBOL_ITERATOR);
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

    /**
     * Whether an object finds {@code Symbol.iterator} on the prototype of the collections, also as an instance of a
     * subclass. This says nothing about what it finds there.
     */
    public boolean covers(JSObject collection) {
        JSObject prototype = PROPERTY_LAYOUT.prototype(collection);
        if (prototype != collectionPrototype && !inherits(prototype)) {
            return false;
        }
        JSShape shape = PROPERTY_LAYOUT.shape(collection);
        if (shape == commonShape) {
            return true;
        }
        if (!PROPERTY_LAYOUT.ordinary(collection, JSPropertyKey.SYMBOL_ITERATOR)
                || shape.getPropertyOffset(JSPropertyKey.SYMBOL_ITERATOR) >= 0) {
            return false;
        }
        if (commonShape == null && shape.isShared()) {
            commonShape = shape;
        }
        return true;
    }

    /** Find the properties again after a change, which can be one that does not matter. */
    private boolean examine() {
        chain = null;
        int iteratorOffset = PROPERTY_LAYOUT.offset(collectionPrototype, JSPropertyKey.SYMBOL_ITERATOR);
        int stepOffset = PROPERTY_LAYOUT.offset(iteratorPrototype, JSPropertyKey.NEXT);
        if (!isData(collectionPrototype, iteratorOffset) || !isData(iteratorPrototype, stepOffset)) {
            return false;
        }
        int length = 0;
        identityHolder = null;
        for (JSObject link = iteratorPrototype; link != null; link = PROPERTY_LAYOUT.prototype(link)) {
            if (++length > MAX_CHAIN_LENGTH || !PROPERTY_LAYOUT.ordinary(link)
                    || PROPERTY_LAYOUT.offset(link, JSPropertyKey.RETURN) >= 0) {
                return false;
            }
            int offset = identityHolder == null ? PROPERTY_LAYOUT.offset(link, JSPropertyKey.SYMBOL_ITERATOR) : -1;
            if (isData(link, offset)) {
                identityHolder = link;
                identityOffset = offset;
            } else if (offset >= 0) {
                // A getter gives the iterator.
                return false;
            }
        }
        JSObject[] links = new JSObject[length];
        shapes = new JSShape[length + 1];
        versions = new int[length + 1];
        JSObject link = collectionPrototype;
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
     * The method that steps an iterator of a collection.
     *
     * @return the intrinsic method, such as {@code %ArrayIteratorPrototype%.next}
     */
    public JSValue getNext() {
        return next;
    }

    private boolean hasIntrinsicMethods() {
        return PROPERTY_LAYOUT.read(collectionPrototype, valuesOffset) == values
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

    /** Whether an object finds {@code Symbol.iterator} on the prototype of the collections. */
    private boolean inherits(JSObject prototype) {
        if (prototype != null && prototype == commonPrototype.get()
                && PROPERTY_LAYOUT.shape(prototype) == commonPrototypeShape
                && commonPrototypeShape.getVersion() == commonPrototypeVersion
                && PROPERTY_LAYOUT.prototype(prototype) == collectionPrototype) {
            return true;
        }
        JSObject link = prototype;
        for (int i = 0; link != collectionPrototype; i++) {
            if (link == null || i == MAX_CHAIN_LENGTH || !PROPERTY_LAYOUT.ordinary(link)
                    || PROPERTY_LAYOUT.shape(link).getPropertyOffset(JSPropertyKey.SYMBOL_ITERATOR) >= 0) {
                return false;
            }
            link = PROPERTY_LAYOUT.prototype(link);
        }
        commonPrototype = new WeakReference<>(prototype);
        commonPrototypeShape = PROPERTY_LAYOUT.shape(prototype);
        commonPrototypeVersion = commonPrototypeShape.getVersion();
        return true;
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
        if (PROPERTY_LAYOUT.prototype(array) != collectionPrototype) {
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
     * Whether the condition holds for the collections in general.
     *
     * @return true when the intrinsic methods are in place and an iterator has nothing to close
     */
    public boolean isIntact() {
        return isUnchanged() ? hasIntrinsicMethods() : examine();
    }

    /**
     * Whether iterating an iterator that a method has returned, such as {@code entries}, goes on with the iterator
     * itself, and all of the condition holds for that.
     */
    public boolean isIntactForIterators() {
        return isIntact() && identityHolder != null
                && PROPERTY_LAYOUT.read(identityHolder, identityOffset) == iteratorIdentity;
    }

    private boolean isUnchanged() {
        JSObject[] links = chain;
        if (links == null || !isUnchanged(collectionPrototype, 0)) {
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
