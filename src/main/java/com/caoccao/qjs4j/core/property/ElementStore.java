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

import com.caoccao.qjs4j.core.JSArray;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSValue;

import java.util.Arrays;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The properties of an object whose keys are array indices, apart from those with names, as V8 keeps the elements of an
 * object apart from its properties. All of them are writable, enumerable and configurable data properties. An index
 * with other attributes is a key of the {@linkplain JSShape shape}.
 * <p>
 * An element is at its index as long as enough of the indices are in use. Otherwise a hash table finds it. Numbers stay
 * unboxed until the first element of another type arrives.
 */
public final class ElementStore {
    /** An index that no element can have: a free place in the hash table. */
    private static final int FREE = -1;
    /** 2^32 divided by the golden ratio, which keeps the multiples of nearby numbers apart. */
    private static final int HASH_MULTIPLIER = 0x9E3779B9;
    /** Differs between processes, so that no script or JSON text can choose indices that all start at one place. */
    private static final int HASH_SEED = ThreadLocalRandom.current().nextInt();
    private static final int INITIAL_CAPACITY = 4;
    private static final int INITIAL_TABLE_SIZE = 8;
    /** The most places for each element before a hash table takes less space. */
    private static final int MAX_PLACES_PER_ELEMENT = 8;
    /** The most places for each element after others have been removed. */
    private static final int MAX_PLACES_PER_REMAINING_ELEMENT = 32;
    /** Up to this many places, elements are at their indices, however few there are. */
    private static final int MAX_UNCHECKED_CAPACITY = 64;
    private static final double[] NO_NUMBERS = new double[0];

    /**
     * The index of the element in each place of the hash table, or null when each element is at its index. The size is
     * a power of two, and at least half of the places are free.
     */
    private int[] indices;
    /** The indices in ascending order, or null until something needs them and after they have changed. */
    private Listing listing;
    /** The elements while all of them are numbers. Exactly one of this and {@link #references} is not null. */
    private double[] numbers;
    private JSValue[] references;
    private int size;

    public ElementStore() {
        numbers = NO_NUMBERS;
    }

    private ElementStore(ElementStore other) {
        indices = other.indices == null ? null : other.indices.clone();
        numbers = other.numbers == null ? null : other.numbers.clone();
        references = other.references == null ? null : other.references.clone();
        size = other.size;
    }

    /**
     * Create a store with an element for each index from 0 on.
     *
     * @param ownedValues
     *            the elements, none of which is null. The store takes over the array.
     */
    public ElementStore(JSValue[] ownedValues) {
        references = ownedValues;
        size = ownedValues.length;
    }

    private void boxNumbers() {
        double[] before = numbers;
        JSValue[] values = new JSValue[before.length];
        for (int i = 0; i < before.length; i++) {
            values[i] = JSArray.fromDenseNumber(before[i]);
        }
        references = values;
        numbers = null;
    }

    private int capacity() {
        return numbers != null ? numbers.length : references.length;
    }

    public boolean contains(int index) {
        int place = find(index);
        return place >= 0 && isTaken(place);
    }

    public ElementStore copy() {
        return new ElementStore(this);
    }

    /**
     * Copy the names and the elements in the order of their indices, one after another.
     *
     * @param target
     *            the array that gets them
     */
    public void copyEntries(JSValue[] target) {
        JSValue[] names = getNames();
        int[] order = listing.indices;
        for (int i = 0; i < order.length; i++) {
            target[2 * i] = names[i];
            target[2 * i + 1] = get(order[i]);
        }
    }

    /**
     * Copy the elements in the order of their indices.
     *
     * @param target
     *            the array that gets them
     */
    public void copyValues(JSValue[] target) {
        int[] order = getIndices();
        JSValue[] values = references;
        double[] unboxed = numbers;
        for (int i = 0; i < order.length; i++) {
            int source = indices == null ? order[i] : find(order[i]);
            target[i] = values != null ? values[source] : JSArray.fromDenseNumber(unboxed[source]);
        }
    }

    /**
     * Where the element with an index is or could be, or -1 if there is no place for it.
     *
     * @param index
     *            the index, which must not be negative
     */
    private int find(int index) {
        if (indices == null) {
            return index < capacity() ? index : -1;
        }
        int place = findPlace(indices, index);
        return indices[place] == index ? place : -1;
    }

    /**
     * The element with an index.
     *
     * @param index
     *            the index, which must not be negative
     * @return null if there is none
     */
    public JSValue get(int index) {
        JSValue[] values = references;
        if (values != null && indices == null) {
            return index < values.length ? values[index] : null;
        }
        int place = find(index);
        return place < 0 ? null : values != null ? values[place] : JSArray.fromDenseNumber(numbers[place]);
    }

    /** The indices of the elements in ascending order. The array belongs to the store, and stays as it is. */
    public int[] getIndices() {
        return getListing().indices;
    }

    private Listing getListing() {
        Listing known = listing;
        if (known == null) {
            known = new Listing(listIndices());
            listing = known;
        }
        return known;
    }

    /**
     * The names of an object's elements and its other properties as an array that no script may see.
     *
     * @param shape
     *            the shape of the object, whose enumerable properties come after the elements
     */
    public JSArray getNameList(JSContext context, JSShape shape) {
        Listing known = listing;
        if (known != null && known.nameList != null && known.isFor(shape)) {
            return known.nameList;
        }
        JSArray list = context.createJSArray(getNames(shape), true);
        listing.nameList = list;
        return list;
    }

    /** The indices as strings, in the same order. The array belongs to the store, and stays as it is. */
    public JSValue[] getNames() {
        return getListing().getNames();
    }

    /**
     * The same, followed by the names of an object's other enumerable properties.
     *
     * @param shape
     *            the shape of the object
     */
    public JSValue[] getNames(JSShape shape) {
        Listing known = getListing();
        if (!known.isFor(shape)) {
            JSValue[] others = shape.getEnumerableProperties().getNames();
            JSValue[] names = known.getNames();
            if (others.length > 0) {
                names = Arrays.copyOf(names, size + others.length);
                System.arraycopy(others, 0, names, size, others.length);
            }
            known.allNames = names;
            known.nameList = null;
            known.shape = shape;
            known.version = shape.getVersion();
        }
        return known.allNames;
    }

    /**
     * What {@link #get} returns if the store only has numbers, without an object for it.
     *
     * @param index
     *            the index, which must not be negative
     * @return the number, or a value for which {@link JSArray#isDenseNumber} is false
     */
    public double getNumber(int index) {
        double[] values = numbers;
        if (values == null) {
            return JSArray.HOLE;
        }
        if (indices == null) {
            return index < values.length ? values[index] : JSArray.HOLE;
        }
        int place = find(index);
        return place < 0 ? JSArray.HOLE : values[place];
    }

    /** What {@link #get} returns unless the store keeps the element unboxed. */
    public JSValue getReference(int index) {
        JSValue[] values = references;
        if (values == null) {
            return null;
        }
        int place = indices == null ? index < values.length ? index : -1 : find(index);
        return place < 0 ? null : values[place];
    }

    /** The number of elements. */
    public int getSize() {
        return size;
    }

    /** Make room for an element with an index for which there is no place. */
    private void grow(int index) {
        if (indices != null) {
            growTable();
            return;
        }
        int capacity = capacity();
        // The first element can stay the only one.
        long spare = size == 0 ? 0 : index >> 1;
        int next = Math.max(INITIAL_CAPACITY, (int) Math.min(index + spare + 1, Integer.MAX_VALUE - 8));
        if (index >= next || next > MAX_UNCHECKED_CAPACITY && next / MAX_PLACES_PER_ELEMENT > size) {
            rehash(tableSize(size + 1));
        } else if (numbers != null) {
            numbers = Arrays.copyOf(numbers, next);
            Arrays.fill(numbers, capacity, next, JSArray.HOLE);
        } else {
            references = Arrays.copyOf(references, next);
        }
    }

    /** Enlarge the hash table, or do without it if enough of the indices are in use by now. */
    private void growTable() {
        int last = 0;
        for (int index : indices) {
            last = Math.max(last, index);
        }
        if (last / (MAX_PLACES_PER_ELEMENT / 2) >= size) {
            rehash(tableSize(size + 1));
            return;
        }
        int[] keys = indices;
        double[] oldNumbers = numbers;
        JSValue[] oldReferences = references;
        indices = null;
        newPlaces(last + 1);
        for (int i = 0; i < keys.length; i++) {
            if (keys[i] != FREE) {
                move(oldNumbers, oldReferences, i, keys[i]);
            }
        }
    }

    public boolean isEmpty() {
        return size == 0;
    }

    /**
     * Whether the store has had the same indices since {@link #getIndices} returned an array. It answers at once, and
     * returns false when it does not know.
     */
    public boolean isListing(int[] order) {
        return listing != null && listing.indices == order;
    }

    /** Whether all elements have been numbers so far, which the store keeps unboxed. */
    public boolean isNumeric() {
        return numbers != null;
    }

    private boolean isTaken(int place) {
        return numbers != null ? JSArray.isDenseNumber(numbers[place]) : references[place] != null;
    }

    private int[] listIndices() {
        int[] result = new int[size];
        int count = 0;
        for (int i = 0, end = capacity(); i < end && count < result.length; i++) {
            if (isTaken(i)) {
                result[count++] = indices == null ? i : indices[i];
            }
        }
        if (indices != null) {
            Arrays.sort(result);
        }
        return result;
    }

    private void move(double[] oldNumbers, JSValue[] oldReferences, int from, int to) {
        if (oldNumbers != null) {
            numbers[to] = oldNumbers[from];
        } else {
            references[to] = oldReferences[from];
        }
    }

    /** Replace the storage by an empty one of the same kind. */
    private void newPlaces(int capacity) {
        if (numbers != null) {
            numbers = new double[capacity];
            Arrays.fill(numbers, JSArray.HOLE);
        } else {
            references = new JSValue[capacity];
        }
    }

    /**
     * Add an element, or replace the one with the same index.
     *
     * @param index
     *            the index, which must not be negative
     */
    public void put(int index, JSValue value) {
        if (value instanceof JSNumber number && numbers != null) {
            putNumber(index, number.value());
            return;
        }
        if (numbers != null) {
            boxNumbers();
        }
        int place = reserve(index);
        if (references[place] == null) {
            size++;
            listing = null;
        }
        references[place] = value;
    }

    /** The same for a number, which needs no object as long as the store only has numbers. */
    public void putNumber(int index, double value) {
        if (numbers == null) {
            put(index, JSNumber.of(value));
            return;
        }
        int place = reserve(index);
        if (!JSArray.isDenseNumber(numbers[place])) {
            size++;
            listing = null;
        }
        numbers[place] = JSArray.toStoredDouble(value);
    }

    /** Move all elements to a hash table of another size. */
    private void rehash(int tableSize) {
        int[] keys = indices;
        double[] oldNumbers = numbers;
        JSValue[] oldReferences = references;
        int capacity = capacity();
        int[] table = new int[tableSize];
        Arrays.fill(table, FREE);
        newPlaces(tableSize);
        for (int i = 0; i < capacity; i++) {
            if (oldNumbers != null ? JSArray.isDenseNumber(oldNumbers[i]) : oldReferences[i] != null) {
                int index = keys == null ? i : keys[i];
                int place = findPlace(table, index);
                table[place] = index;
                move(oldNumbers, oldReferences, i, place);
            }
        }
        indices = table;
    }

    /**
     * Remove an element.
     *
     * @param index
     *            the index, which must not be negative
     * @return the element, or null if there was none
     */
    public JSValue remove(int index) {
        int place = find(index);
        if (place < 0 || !isTaken(place)) {
            return null;
        }
        JSValue removed = numbers != null ? JSNumber.of(numbers[place]) : references[place];
        if (indices != null) {
            place = removeIndex(place);
        }
        if (numbers != null) {
            numbers[place] = JSArray.HOLE;
        } else {
            references[place] = null;
        }
        size--;
        listing = null;
        shrink();
        return removed;
    }

    /**
     * Remove all elements from an index on. This looks at every place once, and does not need the order.
     *
     * @param length
     *            the first index to remove
     */
    public void removeFrom(long length) {
        int before = size;
        for (int place = indices == null ? (int) Math.min(length, capacity()) : 0; place < capacity();) {
            if (!isTaken(place) || indices != null && indices[place] < length) {
                place++;
                continue;
            }
            // Another element can move to the place, unless it is the one that is free afterwards.
            int free = indices == null ? place : removeIndex(place);
            if (numbers != null) {
                numbers[free] = JSArray.HOLE;
            } else {
                references[free] = null;
            }
            size--;
        }
        if (size != before) {
            listing = null;
            shrink();
        }
    }

    /**
     * Free a place of the hash table. An element after it that had to go past this place moves there, so that a search
     * can always end at a free place.
     *
     * @return the place that is free in the end
     */
    private int removeIndex(int place) {
        int[] table = indices;
        int mask = table.length - 1;
        int free = place;
        for (int i = place + 1 & mask; table[i] != FREE; i = i + 1 & mask) {
            int start = start(table, table[i]);
            if ((i - start & mask) >= (i - free & mask)) {
                table[free] = table[i];
                move(numbers, references, i, free);
                free = i;
            }
        }
        table[free] = FREE;
        return free;
    }

    /** Overwrite an element that the store keeps unboxed. Return false if there is none. */
    public boolean replaceNumber(int index, double value) {
        double[] values = numbers;
        if (values == null) {
            return false;
        }
        int place = indices == null ? index < values.length ? index : -1 : find(index);
        if (place < 0 || !JSArray.isDenseNumber(values[place])) {
            return false;
        }
        values[place] = JSArray.toStoredDouble(value);
        return true;
    }

    /** Overwrite an element that the store keeps as a reference. Return false if there is none. */
    public boolean replaceReference(int index, JSValue value) {
        JSValue[] values = references;
        if (values == null) {
            return false;
        }
        int place = indices == null ? index < values.length ? index : -1 : find(index);
        if (place < 0 || values[place] == null) {
            return false;
        }
        values[place] = value;
        return true;
    }

    /** The place for the element with an index, which can be free. */
    private int reserve(int index) {
        int[] table = indices;
        if (table == null) {
            if (index < capacity()) {
                return index;
            }
        } else {
            int place = findPlace(table, index);
            if (table[place] == index) {
                return place;
            }
            if (2 * (size + 1) <= table.length) {
                table[place] = index;
                return place;
            }
        }
        grow(index);
        return reserve(index);
    }

    /** Give back most of the places when hardly any is in use. Looking at all of them takes too long then. */
    private void shrink() {
        int capacity = capacity();
        if (capacity > MAX_UNCHECKED_CAPACITY && capacity / MAX_PLACES_PER_REMAINING_ELEMENT > size) {
            rehash(tableSize(size + 1));
        }
    }

    /** The elements in the order of their indices if all of them are numbers, or null. */
    public double[] toNumbers() {
        if (numbers == null) {
            return null;
        }
        int[] order = getIndices();
        double[] result = new double[order.length];
        for (int i = 0; i < result.length; i++) {
            result[i] = getNumber(order[i]);
        }
        return result;
    }

    /** The place of an index, or the free one where a search for it ends. */
    private static int findPlace(int[] table, int index) {
        int mask = table.length - 1;
        int place = start(table, index);
        while (table[place] != index && table[place] != FREE) {
            place = place + 1 & mask;
        }
        return place;
    }

    /** Where to start to look for an index. */
    private static int start(int[] table, int index) {
        int hash = (index ^ HASH_SEED) * HASH_MULTIPLIER;
        return (hash ^ hash >>> 15) * HASH_MULTIPLIER >>> 1 + Integer.numberOfLeadingZeros(table.length);
    }

    /** The size of a hash table that has room for twice as many elements before it grows again. */
    private static int tableSize(int count) {
        return Math.max(INITIAL_TABLE_SIZE, Integer.highestOneBit(count) << 2);
    }

    /** What an enumeration of the elements needs as long as their indices stay the same. */
    private static final class Listing {
        /** The names and those of the other properties of an object with a certain shape, or null. */
        private JSValue[] allNames;
        final int[] indices;
        /** The same as an array of the script's kind. */
        private JSArray nameList;
        private JSValue[] names;
        private JSShape shape;
        private int version;

        Listing(int[] indices) {
            this.indices = indices;
        }

        JSValue[] getNames() {
            JSValue[] known = names;
            if (known == null) {
                known = new JSValue[indices.length];
                for (int i = 0; i < known.length; i++) {
                    known[i] = JSString.ofNumber(indices[i]);
                }
                names = known;
            }
            return known;
        }

        /** Whether {@link #allNames} ends with the names of a shape. */
        boolean isFor(JSShape other) {
            return shape == other && version == other.getVersion();
        }
    }
}
