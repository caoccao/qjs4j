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

import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPropertyDescriptor;
import com.caoccao.qjs4j.core.JSPropertyKey;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The shape of a JavaScript object: its own property keys in order and each property's attributes. The values live in
 * the object, at the offset the shape gives each key. Based on the QuickJS shape system.
 * <p>
 * Shapes are shared, as in QuickJS. Every realm has an empty {@linkplain #createRoot() root}, and adding a property to
 * an object with a shared shape moves it to the child shape for that key and those attributes, which the parent records
 * the first time it is taken. Objects built the same way — the instances of a class, the results of one object literal,
 * the objects {@code JSON.parse} makes from one record layout — therefore end up with the same shape object, and a
 * cache that has seen the shape once knows the offset of each of their properties. A shared shape never changes: its
 * transitions refer to their children weakly, so a shape no object uses any more is collected, and each child refers to
 * its parent, so the path from the root to a shape in use stays in the tree and building the same layout again reaches
 * the same shape.
 * <p>
 * An object that deletes a property gets the shape it would have if the property had never been added, so it is no
 * different from an object built without it. For the last property that is the shape's parent. For another one the
 * later properties are added again to the shape before it, and the shape records the result for the next object.
 * <p>
 * An object leaves the shared tree for a shape of its own, which it then changes in place, when it changes a property's
 * attributes, grows past {@link #MAX_SHARED_PROPERTY_COUNT} properties or keeps deleting other properties
 * ({@link #MAX_READDED_PROPERTY_COUNT}), and when a shape has already recorded {@link #MAX_TRANSITIONS} transitions: an
 * object used as a dictionary does not grow the tree without bound. Each change to such an owned shape advances its
 * {@linkplain #getVersion() version}, so a cache keyed on the shape object and its version notices it. An owned shape
 * marks a deleted property by clearing its key, and is compacted when enough have been deleted, as QuickJS does.
 * <p>
 * A shape with more than {@link #OFFSET_TABLE_THRESHOLD} properties that is looked up often finds a key by its hash
 * instead of scanning its key array. The table holds nothing but offsets, as in QuickJS, so it costs neither an object
 * for each property nor work for a deleted one.
 * <p>
 * Shapes are confined to the thread of the realm whose root they descend from, like every other object of that realm:
 * the transition table and the single-entry lookup memo are unsynchronised.
 */
public final class JSShape {
    /** The property is an accessor: its slot holds no value, and the object keeps its getter and setter. */
    public static final int ACCESSOR = 1 << 3;
    /** The property is configurable. */
    public static final int CONFIGURABLE = 1 << 2;
    /** A writable, enumerable and configurable data property: what assignment and object literals create. */
    public static final int DEFAULT_DATA = JSShape.WRITABLE | JSShape.ENUMERABLE | JSShape.CONFIGURABLE;
    private static final int[] EMPTY_FLAGS = new int[0];
    private static final JSPropertyKey[] EMPTY_KEYS = new JSPropertyKey[0];
    /** The property is enumerable. */
    public static final int ENUMERABLE = 1 << 1;
    /** 2^32 divided by the golden ratio, which keeps the multiples of nearby numbers apart. */
    private static final int HASH_MULTIPLIER = 0x9E3779B9;
    private static final int INITIAL_CAPACITY = 4;
    /**
     * Lookups by key a shape with more than {@link #OFFSET_TABLE_THRESHOLD} properties answers by scanning its keys
     * before it builds {@link #offsetTable}. A shape on a transition chain is looked up about once, while its object is
     * built, and a table for every step of the chain would be a large part of a realm's footprint, for its built-in
     * objects are built one property at a time. A shape that keeps being looked up gets its table after a few scans.
     */
    private static final int LOOKUPS_BEFORE_OFFSET_TABLE = 8;
    /**
     * The most kinds of copies a shape remembers. Another one takes the place of the last one, so the first ones, which
     * are likely to come again, stay.
     */
    private static final int MAX_COPIES = 4;
    /**
     * The most that the deletions on the way to a shape of the tree may {@linkplain #readdedPropertyCount cost}. An
     * object that would need more gets a shape of its own. The first deletions of a small object cost little and its
     * next ones usually lead back to a shape in use. An object used as a dictionary reaches the limit soon, with no
     * more work than it took to build a large object.
     */
    static final int MAX_READDED_PROPERTY_COUNT = 64;
    /** The most properties a shared shape has; an object that adds more gets a shape of its own. */
    public static final int MAX_SHARED_PROPERTY_COUNT = 64;
    /** The most transitions a shared shape records; an object taking another one gets a shape of its own. */
    static final int MAX_TRANSITIONS = 64;
    /**
     * Property count above which a shape that is looked up often finds keys by their hash instead of scanning its key
     * array. Below it, a linear scan over a handful of keys beats hashing. Most objects in a real program never reach
     * this many properties.
     */
    private static final int OFFSET_TABLE_THRESHOLD = 6;
    /** The data property is writable. */
    public static final int WRITABLE = 1;
    /**
     * How many live properties have an array-index key. The array fast paths ask whether an object has any indexed
     * property at all, and this answers it without a scan.
     */
    private int arrayIndexKeyCount;
    /** Whether an object with this shape has been copied, so that the next copy is worth a description. */
    private boolean copied;
    /** The copies that objects with this shape have been the source of, or null before the second one. */
    private PropertyCopy[] copies;
    private int deletedPropertyCount;
    /** The properties that a script can enumerate, or null until one has done so twice. */
    private EnumerableProperties enumerableProperties;
    /** Whether something has asked for the enumerable properties, so that they are worth the memory the next time. */
    private boolean enumerated;
    private int lastLookupOffset;
    // Single-entry lookup memo. Deliberately unsynchronised: a shape is confined to its realm's thread.
    private Object lastLookupRawKey;
    private int lastLookupVersion;
    /**
     * The properties by the hash of their keys. The low bits of the hash name a place. If that is taken, the entry is
     * some {@linkplain #step(int) steps} further on. The low bits of an entry are one more than the offset of the
     * property. The others are those of the hash, so few lookups compare a wrong key. Zero is a free place, and at
     * least half of them are free. The entry of a deleted property stays and leads to no key. Null until the shape is
     * looked up often enough.
     */
    private int[] offsetTable;
    /**
     * The shape this one was added to, kept so that its transition to this shape lives as long as this shape: null for
     * a root and for an owned shape.
     */
    private final JSShape parent;
    private int propertyCount;
    private int[] propertyFlags;
    private JSPropertyKey[] propertyKeys;
    /** What the deletions on the way to this shape have cost: one for each, and one for each property added again. */
    private final int readdedPropertyCount;
    /** The shapes that deleting each property but the last leads to, by its offset, or null before the first one. */
    private WeakReference<JSShape>[] removals;
    private final boolean shared;
    /** The first transition recorded: the only one most shapes ever have. */
    private int transitionFlags;
    private Object transitionKey;
    /** The transitions recorded beyond the first, or null. */
    private Map<Transition, WeakReference<JSShape>> transitions;
    private WeakReference<JSShape> transitionShape;
    /** Lookups answered by a scan, while {@link #offsetTable} has not been built. */
    private int unmappedLookups;
    private int version;
    /** Whether a store into the object advances the version as well; see {@link #isWatched()}. */
    private boolean watched;

    private JSShape(JSShape parent, JSPropertyKey[] propertyKeys, int[] propertyFlags, int propertyCount,
            int deletedPropertyCount, int arrayIndexKeyCount, int readdedPropertyCount, boolean shared) {
        this.parent = parent;
        this.propertyKeys = propertyKeys;
        this.propertyFlags = propertyFlags;
        this.propertyCount = propertyCount;
        this.deletedPropertyCount = deletedPropertyCount;
        this.arrayIndexKeyCount = arrayIndexKeyCount;
        this.readdedPropertyCount = readdedPropertyCount;
        this.shared = shared;
        this.lastLookupVersion = -1;
    }

    /**
     * The shape an object has after adding a property it does not have.
     * <p>
     * A shared shape answers with the child for the key and flags, created and recorded the first time, or with a shape
     * of the object's own when the tree may not grow any further. An owned shape adds the property in place.
     *
     * @param key
     *            the key, which the shape must not have
     * @param flags
     *            the property's attribute flags
     * @return the object's new shape; the property is at offset {@code getPropertyCount() - 1}
     */
    public JSShape addProperty(JSPropertyKey key, int flags) {
        if (!shared) {
            appendInPlace(key, flags);
            return this;
        }
        return addSharedProperty(key, flags, readdedPropertyCount);
    }

    private JSShape addSharedProperty(JSPropertyKey key, int flags, int readded) {
        JSShape child = findTransition(key, flags);
        return child != null ? child : branch(key, flags, readded);
    }

    private void appendInPlace(JSPropertyKey key, int flags) {
        ensureCapacity(propertyCount + 1);
        appendSlot(key, flags);
        if (offsetTable != null) {
            if (2 * propertyCount > offsetTable.length) {
                buildOffsetTable();
            } else {
                enterOffset(propertyCount - 1);
            }
        }
        onMutated();
    }

    private void appendSlot(JSPropertyKey key, int flags) {
        propertyKeys[propertyCount] = key;
        propertyFlags[propertyCount] = flags;
        if (key.toArrayIndex() >= 0) {
            arrayIndexKeyCount++;
        }
        propertyCount++;
    }

    /** Take another transition than the first one, or make a new one for the key. */
    private JSShape branch(JSPropertyKey key, int flags, int readded) {
        Object rawKey = key.getValue();
        Transition transition = null;
        if (transitions != null) {
            transition = new Transition(rawKey, flags);
            WeakReference<JSShape> reference = transitions.get(transition);
            JSShape child = reference != null ? reference.get() : null;
            if (child != null) {
                return child;
            }
        }
        if (propertyCount >= MAX_SHARED_PROPERTY_COUNT) {
            JSShape owned = toOwned();
            owned.appendInPlace(key, flags);
            return owned;
        }
        JSShape child = new JSShape(this, EMPTY_KEYS, EMPTY_FLAGS, 0, 0, arrayIndexKeyCount, readded, true);
        child.propertyKeys = new JSPropertyKey[propertyCount + 1];
        child.propertyFlags = new int[propertyCount + 1];
        System.arraycopy(propertyKeys, 0, child.propertyKeys, 0, propertyCount);
        System.arraycopy(propertyFlags, 0, child.propertyFlags, 0, propertyCount);
        child.propertyCount = propertyCount;
        child.appendSlot(key, flags);
        if (!recordTransition(rawKey, flags, transition, child)) {
            // The tree has as many branches here as it may have: the child is the object's own.
            return child.toOwned();
        }
        return child;
    }

    private void buildOffsetTable() {
        // Twice the space that the properties need, so an object that grows does not build a table for each of them.
        offsetTable = new int[Integer.highestOneBit(propertyCount) << (shared ? 2 : 3)];
        for (int i = 0; i < propertyCount; i++) {
            if (propertyKeys[i] != null) {
                enterOffset(i);
            }
        }
    }

    /**
     * Change the attribute flags of the property at an offset.
     *
     * @param offset
     *            the property's offset
     * @param flags
     *            its new flags
     * @return the object's new shape: this one when its flags are already those, or when it is owned
     */
    public JSShape changeFlags(int offset, int flags) {
        if (propertyFlags[offset] == flags) {
            return this;
        }
        JSShape owned = shared ? toOwned() : this;
        owned.propertyFlags[offset] = flags;
        owned.onMutated();
        return owned;
    }

    /**
     * Compact an owned shape by removing its deleted properties, following QuickJS compact_properties(). The offsets of
     * the properties after a deleted one move down; the object moves its values to match.
     */
    public void compact() {
        if (deletedPropertyCount == 0) {
            return;
        }
        int newOffset = 0;
        for (int i = 0; i < propertyCount; i++) {
            if (propertyKeys[i] != null) {
                propertyKeys[newOffset] = propertyKeys[i];
                propertyFlags[newOffset] = propertyFlags[i];
                newOffset++;
            }
        }
        // An object that goes on adding and deleting properties needs the space again.
        if (isOversized(propertyKeys.length, newOffset)) {
            propertyKeys = Arrays.copyOf(propertyKeys, 2 * newOffset);
            propertyFlags = Arrays.copyOf(propertyFlags, 2 * newOffset);
        } else {
            Arrays.fill(propertyKeys, newOffset, propertyCount, null);
        }
        propertyCount = newOffset;
        deletedPropertyCount = 0;
        if (offsetTable != null) {
            if (propertyCount <= OFFSET_TABLE_THRESHOLD) {
                offsetTable = null;
            } else if (isOversized(offsetTable.length, 4 * propertyCount)) {
                buildOffsetTable();
            } else {
                Arrays.fill(offsetTable, 0);
                for (int i = 0; i < propertyCount; i++) {
                    enterOffset(i);
                }
            }
        }
        onMutated();
    }

    private void ensureCapacity(int requiredCapacity) {
        int currentCapacity = propertyKeys.length;
        if (currentCapacity >= requiredCapacity) {
            return;
        }
        int newCapacity = Math.max(currentCapacity, INITIAL_CAPACITY);
        while (newCapacity < requiredCapacity) {
            newCapacity <<= 1;
        }
        JSPropertyKey[] newKeys = new JSPropertyKey[newCapacity];
        int[] newFlags = new int[newCapacity];
        System.arraycopy(propertyKeys, 0, newKeys, 0, propertyCount);
        System.arraycopy(propertyFlags, 0, newFlags, 0, propertyCount);
        propertyKeys = newKeys;
        propertyFlags = newFlags;
    }

    /** Add the property at an offset to the table, which has room for it. */
    private void enterOffset(int offset) {
        int[] table = offsetTable;
        int mask = table.length - 1;
        int hash = hash(propertyKeys[offset].getValue());
        int place = hash & mask;
        while (table[place] != 0) {
            place = place + step(hash) & mask;
        }
        table[place] = hash & ~mask | offset + 1;
    }

    private int findByHash(Object rawKey) {
        int[] table = offsetTable;
        int mask = table.length - 1;
        int hash = hash(rawKey);
        int place = hash & mask;
        for (int entry = table[place]; entry != 0; entry = table[place]) {
            if (((entry ^ hash) & ~mask) == 0) {
                int offset = (entry & mask) - 1;
                JSPropertyKey key = propertyKeys[offset];
                if (key != null && (key.getValue() == rawKey || key.getValue().equals(rawKey))) {
                    return offset;
                }
            }
            place = place + step(hash) & mask;
        }
        return -1;
    }

    /**
     * How to copy the enumerable properties of an object with this shape into another object. Many shapes, such as
     * those of objects that a script uses as dictionaries, only ever have one copy. So the first one gets no answer.
     *
     * @param target
     *            the shape of the target
     * @param excluded
     *            a shape with the names to leave out, or null
     * @param assigns
     *            whether to assign the properties, rather than define them
     * @param prototype
     *            what the target inherits from. It decides whether an assignment adds a property or does something
     *            else.
     * @return null when the properties have to be copied one by one
     */
    public PropertyCopy findCopy(JSShape target, JSShape excluded, boolean assigns, JSObject prototype) {
        PropertyCopy[] known = copies;
        if (known != null) {
            for (PropertyCopy copy : known) {
                if (copy.matches(target, excluded, assigns) && (!assigns || copy.allows(prototype))) {
                    return copy.isPossible() ? copy : null;
                }
            }
        }
        if (!copied) {
            copied = true;
            return null;
        }
        PropertyCopy copy = PropertyCopy.of(this, target, excluded, assigns, prototype);
        if (copy == null) {
            return null;
        }
        recordCopy(copy);
        return copy.isPossible() ? copy : null;
    }

    /** Find a key by its hash, once enough lookups have paid for the table. */
    private int findInLargeShape(Object rawKey) {
        if (offsetTable == null) {
            if (++unmappedLookups <= LOOKUPS_BEFORE_OFFSET_TABLE) {
                return scan(rawKey);
            }
            buildOffsetTable();
        }
        return findByHash(rawKey);
    }

    /**
     * The shape that adding a property leads to, if this is the step that the shape has at hand. Most shapes only ever
     * have one. No object with this shape has the property then, so there is no need to look for it.
     *
     * @return null when that does not tell whether an object with this shape has the property
     */
    public JSShape findTransition(JSPropertyKey key, int flags) {
        WeakReference<JSShape> reference = transitionShape;
        Object rawKey = key.getValue();
        return reference != null && transitionFlags == flags
                && (transitionKey == rawKey || transitionKey.equals(rawKey)) ? reference.get() : null;
    }

    /**
     * Get the count of deleted properties.
     */
    public int getDeletedPropertyCount() {
        return deletedPropertyCount;
    }

    /**
     * The properties that a script can enumerate. The shape keeps the list from the second time on. A program can go
     * through a lot of objects once whose shapes are all different, and the lists could take as much memory as the
     * objects.
     */
    public EnumerableProperties getEnumerableProperties() {
        EnumerableProperties known = enumerableProperties;
        if (known == null) {
            known = EnumerableProperties.of(this);
            if (enumerated) {
                enumerableProperties = known;
            }
            enumerated = true;
        }
        return known;
    }

    /**
     * The attribute flags of the property at an offset.
     *
     * @param offset
     *            the offset of a live property
     * @return the flags
     */
    public int getFlagsAt(int offset) {
        return propertyFlags[offset];
    }

    /**
     * Get the number of properties in this shape (including deleted).
     */
    public int getPropertyCount() {
        return propertyCount;
    }

    /**
     * Get the property key at a specific offset. Returns null if offset is invalid or property is deleted.
     */
    public JSPropertyKey getPropertyKeyAt(int offset) {
        if (offset < 0 || offset >= propertyCount) {
            return null;
        }
        return propertyKeys[offset];
    }

    /**
     * Get all property keys in this shape (excluding deleted).
     */
    public JSPropertyKey[] getPropertyKeys() {
        List<JSPropertyKey> result = new ArrayList<>(propertyCount - deletedPropertyCount);
        for (int i = 0; i < propertyCount; i++) {
            if (propertyKeys[i] != null) {
                result.add(propertyKeys[i]);
            }
        }
        return result.toArray(new JSPropertyKey[0]);
    }

    /**
     * Get the offset of a property in the property array. Returns -1 if property not found or deleted. A shape with
     * more than {@link #OFFSET_TABLE_THRESHOLD} properties answers from its offset table once it has been looked up
     * often enough to build one.
     */
    public int getPropertyOffset(JSPropertyKey key) {
        if (key == null) {
            return -1;
        }
        return getPropertyOffsetByRawKey(key.getValue());
    }

    /**
     * Get the offset of a property by raw index key (String / Integer / JSSymbol). Returns -1 if property not found or
     * deleted.
     */
    public int getPropertyOffsetByRawKey(Object rawKey) {
        if (rawKey == null) {
            return -1;
        }
        if (lastLookupVersion == version && lastLookupRawKey == rawKey) {
            return lastLookupOffset;
        }
        int offset = propertyCount > OFFSET_TABLE_THRESHOLD ? findInLargeShape(rawKey) : scan(rawKey);
        lastLookupVersion = version;
        lastLookupRawKey = rawKey;
        lastLookupOffset = offset;
        return offset;
    }

    /**
     * How many changes this shape has had since it was created: always 0 for a shared shape, which never changes.
     *
     * @return the version
     */
    public int getVersion() {
        return version;
    }

    /**
     * Whether any live property of this shape has an array-index key.
     *
     * @return true when at least one property key is an array index
     */
    public boolean hasIndexProperties() {
        return arrayIndexKeyCount > 0;
    }

    /**
     * Check if this shape has a property (not deleted).
     */
    public boolean hasProperty(JSPropertyKey key) {
        return getPropertyOffset(key) >= 0;
    }

    /**
     * Whether objects share this shape, which then never changes.
     *
     * @return true for a shape in a realm's shape tree
     */
    public boolean isShared() {
        return shared;
    }

    /**
     * Whether an assignment to a property that the object has counts as a change of the shape. The caches of
     * assignments leave the object alone then, and a store that does not go through them tells the shape.
     *
     * @return true for the shape of an object that a {@link ProtocolGuard} looks at
     */
    public boolean isWatched() {
        return watched;
    }

    private void onMutated() {
        version++;
        lastLookupRawKey = null;
        if (enumerated || copied) {
            enumerated = false;
            copied = false;
            enumerableProperties = null;
            copies = null;
        }
    }

    /** Record that a property has another value, which only matters for a {@linkplain #isWatched() watched} shape. */
    public void onValueReplaced() {
        if (watched) {
            onMutated();
        }
    }

    /**
     * Find the shape without the property at an offset by adding the later properties to the shape before it.
     *
     * @param offset
     *            the offset of a property that is not the last one
     * @return the shape, or null when the tree may not grow for it
     */
    private JSShape readdLaterProperties(int offset) {
        int readded = readdedPropertyCount + propertyCount - offset;
        if (readded > MAX_READDED_PROPERTY_COUNT) {
            return null;
        }
        JSShape shape = parent;
        for (int i = propertyCount - 1; i > offset; i--) {
            shape = shape.parent;
        }
        for (int i = offset + 1; i < propertyCount; i++) {
            shape = shape.addSharedProperty(propertyKeys[i], propertyFlags[i], readded);
            if (!shape.shared) {
                return null;
            }
        }
        if (removals == null) {
            @SuppressWarnings("unchecked")
            WeakReference<JSShape>[] references = (WeakReference<JSShape>[]) new WeakReference<?>[propertyCount - 1];
            removals = references;
        }
        removals[offset] = new WeakReference<>(shape);
        return shape;
    }

    private void recordCopy(PropertyCopy copy) {
        PropertyCopy[] known = copies;
        if (known == null) {
            copies = new PropertyCopy[]{copy};
            return;
        }
        if (known.length < MAX_COPIES) {
            known = Arrays.copyOf(known, known.length + 1);
            copies = known;
        }
        known[known.length - 1] = copy;
    }

    private boolean recordTransition(Object rawKey, int flags, Transition transition, JSShape child) {
        if (transitionShape == null || transitionShape.get() == null) {
            transitionKey = rawKey;
            transitionFlags = flags;
            transitionShape = new WeakReference<>(child);
            return true;
        }
        if (transitions == null) {
            transitions = new HashMap<>();
        }
        if (transitions.size() >= MAX_TRANSITIONS) {
            // Drop the transitions whose shapes no object uses any more before refusing a new one.
            transitions.values().removeIf(reference -> reference.get() == null);
            if (transitions.size() >= MAX_TRANSITIONS) {
                return false;
            }
        }
        transitions.put(transition != null ? transition : new Transition(rawKey, flags), new WeakReference<>(child));
        return true;
    }

    /**
     * Remove the property at an offset in a shape of the object's own, following QuickJS delete_property(): the key is
     * cleared and the offset stays taken until the shape is {@linkplain #compact() compacted}.
     *
     * @param offset
     *            the offset of a live property
     * @return the object's new shape, which is owned
     */
    public JSShape removeProperty(int offset) {
        JSShape owned = shared ? toOwned() : this;
        JSPropertyKey key = owned.propertyKeys[offset];
        if (key.toArrayIndex() >= 0) {
            owned.arrayIndexKeyCount--;
        }
        owned.propertyKeys[offset] = null;
        owned.propertyFlags[offset] = 0;
        owned.deletedPropertyCount++;
        owned.onMutated();
        return owned;
    }

    private int scan(Object rawKey) {
        if (rawKey instanceof String name) {
            return scanForName(name);
        }
        JSPropertyKey[] keys = propertyKeys;
        for (int i = 0; i < propertyCount; i++) {
            JSPropertyKey key = keys[i];
            if (key != null && (key.getValue() == rawKey || key.getValue().equals(rawKey))) {
                return i;
            }
        }
        return -1;
    }

    /** Strings keep their hash codes, which tell most names apart without a look at the characters. */
    private int scanForName(String name) {
        JSPropertyKey[] keys = propertyKeys;
        int hash = name.hashCode();
        for (int i = 0; i < propertyCount; i++) {
            JSPropertyKey key = keys[i];
            if (key != null && key.getValue() instanceof String other
                    && (other == name || other.hashCode() == hash && other.equals(name))) {
                return i;
            }
        }
        return -1;
    }

    /**
     * A shape of an object's own with some properties of this one, all of them as an object literal defines them.
     *
     * @param offsets
     *            where this shape has the properties, none of which has an array index as its name
     */
    JSShape select(int[] offsets) {
        JSPropertyKey[] keys = new JSPropertyKey[offsets.length];
        for (int i = 0; i < offsets.length; i++) {
            keys[i] = propertyKeys[offsets[i]];
        }
        int[] flags = new int[offsets.length];
        Arrays.fill(flags, DEFAULT_DATA);
        return new JSShape(null, keys, flags, offsets.length, 0, 0, 0, false);
    }

    /**
     * Check if compaction should be performed. Following QuickJS logic: compact if deleted >= 8 AND deleted >=
     * prop_count/2
     */
    public boolean shouldCompact() {
        return deletedPropertyCount >= 8 && deletedPropertyCount >= propertyCount / 2;
    }

    /**
     * A shape of an object's own with this shape's properties, which the object may then change in place.
     *
     * @return the copy
     */
    JSShape toOwned() {
        int capacity = Math.max(propertyCount, INITIAL_CAPACITY);
        JSPropertyKey[] keys = new JSPropertyKey[capacity];
        int[] flags = new int[capacity];
        System.arraycopy(propertyKeys, 0, keys, 0, propertyCount);
        System.arraycopy(propertyFlags, 0, flags, 0, propertyCount);
        return new JSShape(null, keys, flags, propertyCount, deletedPropertyCount, arrayIndexKeyCount, 0, false);
    }

    @Override
    public String toString() {
        StringBuilder builder = new StringBuilder("JSShape{");
        builder.append("properties=[");
        boolean first = true;
        for (int i = 0; i < propertyCount; i++) {
            if (propertyKeys[i] != null) {
                if (!first) {
                    builder.append(", ");
                }
                builder.append(propertyKeys[i].toPropertyString());
                first = false;
            }
        }
        builder.append("], total=").append(propertyCount);
        builder.append(", deleted=").append(deletedPropertyCount);
        builder.append(", shared=").append(shared);
        builder.append("}");
        return builder.toString();
    }

    /**
     * Let every assignment to a property of the object advance the {@linkplain #getVersion() version}.
     *
     * @return the object's new shape, which is owned
     */
    public JSShape watch() {
        JSShape owned = shared ? toOwned() : this;
        if (!owned.watched) {
            owned.watched = true;
            // The caches forget how to assign the properties.
            owned.onMutated();
        }
        return owned;
    }

    /**
     * The shared shape an object has after deleting a property: the one of an object built without it. The offsets of
     * the later properties are one lower there, and the object moves its values to match.
     *
     * @param offset
     *            the offset of the property
     * @return the shape, or null when the object needs a shape of its own to {@linkplain #removeProperty(int) remove}
     *         the property from
     */
    public JSShape withoutProperty(int offset) {
        if (!shared) {
            return null;
        }
        if (offset == propertyCount - 1) {
            return parent;
        }
        WeakReference<JSShape>[] recorded = removals;
        WeakReference<JSShape> reference = recorded != null ? recorded[offset] : null;
        JSShape shape = reference != null ? reference.get() : null;
        return shape != null ? shape : readdLaterProperties(offset);
    }

    /**
     * Create the empty shape a realm's objects start from.
     *
     * @return a shared shape with no properties
     */
    public static JSShape createRoot() {
        return new JSShape(null, EMPTY_KEYS, EMPTY_FLAGS, 0, 0, 0, 0, true);
    }

    /**
     * The attribute flags a property defined with a descriptor has: absent attributes are false, and a descriptor with
     * a getter or a setter defines an accessor.
     *
     * @param descriptor
     *            the descriptor
     * @return the flags
     */
    public static int flagsOf(JSPropertyDescriptor descriptor) {
        int flags = 0;
        if (descriptor.isAccessorDescriptor()) {
            flags |= ACCESSOR;
        } else if (descriptor.isWritable()) {
            flags |= WRITABLE;
        }
        if (descriptor.isEnumerable()) {
            flags |= ENUMERABLE;
        }
        if (descriptor.isConfigurable()) {
            flags |= CONFIGURABLE;
        }
        return flags;
    }

    /** The hash code of a key, whose high bits count in a small table, too. */
    private static int hash(Object rawKey) {
        // Most keys are strings, and C2 can then see which method it is.
        int hash = rawKey instanceof String name ? name.hashCode() : rawKey.hashCode();
        return hash ^ hash >>> 16;
    }

    /** Whether an array is so much larger than what it holds that a smaller one is worth the copy. */
    public static boolean isOversized(int capacity, int count) {
        return capacity > 16 && capacity / 4 > count;
    }

    /**
     * How far to go on from a place that is taken. Names such as key1 and key2 have hash codes in sequence. They get
     * places in a row without a collision, and the steps of other keys lead out of there at once. Any odd number
     * reaches every place.
     */
    private static int step(int hash) {
        return hash * HASH_MULTIPLIER >>> 16 | 1;
    }

    private record Transition(Object rawKey, int flags) {
        Transition {
            Objects.requireNonNull(rawKey);
        }
    }
}
