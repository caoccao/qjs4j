/*
 * Copyright (c) 2025-2026. caoccao.com Sam Cao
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

import com.caoccao.qjs4j.core.JSPropertyDescriptor;
import com.caoccao.qjs4j.core.JSPropertyKey;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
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
 * An object leaves the shared tree for a shape of its own, which it then changes in place, when it deletes a property,
 * changes a property's attributes, or grows past {@link #MAX_SHARED_PROPERTY_COUNT} properties, and when a shape has
 * already recorded {@link #MAX_TRANSITIONS} transitions: an object used as a dictionary does not grow the tree without
 * bound. Each change to such an owned shape advances its {@linkplain #getVersion() version}, so a cache keyed on the
 * shape object and its version notices it. An owned shape marks a deleted property by clearing its key, and is
 * compacted when enough have been deleted, as QuickJS does.
 * <p>
 * A shape with more than {@link #OFFSET_MAP_THRESHOLD} properties keeps a {@code HashMap} from key to offset, built on
 * its first lookup, instead of scanning its key array linearly.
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
    private static final int INITIAL_CAPACITY = 4;
    /**
     * Lookups by key a shape with more than {@link #OFFSET_MAP_THRESHOLD} properties answers by scanning its keys
     * before it builds {@link #offsetByKey}. A shape on a transition chain is looked up about once, while its object is
     * built, and the map would be its largest part: a chain of N shapes indexed at every step holds about N squared
     * over two map entries, which is most of a realm's footprint, for its built-in objects are built one property at a
     * time. A shape that keeps being looked up gets its map after a few scans.
     */
    private static final int LOOKUPS_BEFORE_OFFSET_MAP = 8;
    /** The most properties a shared shape has; an object that adds more gets a shape of its own. */
    static final int MAX_SHARED_PROPERTY_COUNT = 64;
    /** The most transitions a shared shape records; an object taking another one gets a shape of its own. */
    static final int MAX_TRANSITIONS = 64;
    /**
     * Property count above which a shape that is looked up often keeps a {@code HashMap} from key to offset instead of
     * scanning its key array. Below it, a linear scan over a handful of keys beats hashing, and the map's own footprint
     * would dominate: most objects in a real program never reach this many properties.
     */
    private static final int OFFSET_MAP_THRESHOLD = 6;
    /** The data property is writable. */
    public static final int WRITABLE = 1;
    /**
     * How many live properties have an array-index key. The array fast paths ask whether an object has any indexed
     * property at all, and this answers it without a scan.
     */
    private int arrayIndexKeyCount;
    private int deletedPropCount;
    private int lastLookupOffset;
    // Single-entry lookup memo. Deliberately unsynchronised: a shape is confined to its realm's thread.
    private Object lastLookupRawKey;
    private int lastLookupVersion;
    /** The offset of each key's property, by the key's raw value, once the shape is looked up often enough. */
    private Map<Object, Integer> offsetByKey;
    /**
     * The shape this one was added to, kept so that its transition to this shape lives as long as this shape: null for
     * a root and for an owned shape.
     */
    private final JSShape parent;
    private int propertyCount;
    private int[] propertyFlags;
    private JSPropertyKey[] propertyKeys;
    private final boolean shared;
    /** The first transition recorded: the only one most shapes ever have. */
    private int transitionFlags;
    private Object transitionKey;
    /** The transitions recorded beyond the first, or null. */
    private Map<Transition, WeakReference<JSShape>> transitions;
    private WeakReference<JSShape> transitionShape;
    /** Lookups answered by a scan, while {@link #offsetByKey} has not been built. */
    private int unmappedLookups;
    private int version;

    private JSShape(JSShape parent, JSPropertyKey[] propertyKeys, int[] propertyFlags, int propertyCount,
            int deletedPropCount, int arrayIndexKeyCount, boolean shared) {
        this.parent = parent;
        this.propertyKeys = propertyKeys;
        this.propertyFlags = propertyFlags;
        this.propertyCount = propertyCount;
        this.deletedPropCount = deletedPropCount;
        this.arrayIndexKeyCount = arrayIndexKeyCount;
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
        Object rawKey = key.getValue();
        if (transitionShape != null && transitionFlags == flags
                && (transitionKey == rawKey || transitionKey.equals(rawKey))) {
            JSShape child = transitionShape.get();
            if (child != null) {
                return child;
            }
        }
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
        JSShape child = new JSShape(this, EMPTY_KEYS, EMPTY_FLAGS, 0, 0, arrayIndexKeyCount, true);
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

    private void appendInPlace(JSPropertyKey key, int flags) {
        ensureCapacity(propertyCount + 1);
        appendSlot(key, flags);
        if (offsetByKey != null) {
            offsetByKey.put(key.getValue(), propertyCount - 1);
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

    private void buildOffsetMap() {
        // Sized so the default load factor of 0.75 never makes the map rehash while it is being filled.
        offsetByKey = new HashMap<>(propertyCount * 4 / 3 + 1);
        for (int i = 0; i < propertyCount; i++) {
            if (propertyKeys[i] != null) {
                offsetByKey.put(propertyKeys[i].getValue(), i);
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
        if (deletedPropCount == 0) {
            return;
        }
        int keptPropertyCount = propertyCount - deletedPropCount;
        JSPropertyKey[] compactedKeys = new JSPropertyKey[keptPropertyCount];
        int[] compactedFlags = new int[keptPropertyCount];
        int newOffset = 0;
        for (int i = 0; i < propertyCount; i++) {
            if (propertyKeys[i] != null) {
                compactedKeys[newOffset] = propertyKeys[i];
                compactedFlags[newOffset] = propertyFlags[i];
                newOffset++;
            }
        }
        propertyKeys = compactedKeys;
        propertyFlags = compactedFlags;
        propertyCount = keptPropertyCount;
        deletedPropCount = 0;
        offsetByKey = null;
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

    /**
     * Get the count of deleted properties.
     */
    public int getDeletedPropCount() {
        return deletedPropCount;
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
        List<JSPropertyKey> result = new ArrayList<>(propertyCount - deletedPropCount);
        for (int i = 0; i < propertyCount; i++) {
            if (propertyKeys[i] != null) {
                result.add(propertyKeys[i]);
            }
        }
        return result.toArray(new JSPropertyKey[0]);
    }

    /**
     * Get the offset of a property in the property array. Returns -1 if property not found or deleted. A shape with
     * more than {@link #OFFSET_MAP_THRESHOLD} properties answers from its offset map once it has been looked up often
     * enough to build one.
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
        int offset;
        if (offsetByKey == null && propertyCount > OFFSET_MAP_THRESHOLD
                && ++unmappedLookups > LOOKUPS_BEFORE_OFFSET_MAP) {
            buildOffsetMap();
        }
        if (offsetByKey != null) {
            Integer cachedOffset = offsetByKey.get(rawKey);
            offset = cachedOffset != null ? cachedOffset : -1;
        } else {
            offset = -1;
            for (int i = 0; i < propertyCount; i++) {
                JSPropertyKey propertyKey = propertyKeys[i];
                if (propertyKey == null) {
                    continue;
                }
                Object propertyValue = propertyKey.getValue();
                if (propertyValue == rawKey || propertyValue.equals(rawKey)) {
                    offset = i;
                    break;
                }
            }
        }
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

    private void onMutated() {
        version++;
        lastLookupRawKey = null;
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
     * Remove the property at an offset, following QuickJS delete_property(): the key is cleared and the offset stays
     * taken until the shape is {@linkplain #compact() compacted}.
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
        if (owned.offsetByKey != null) {
            owned.offsetByKey.remove(key.getValue());
        }
        owned.propertyKeys[offset] = null;
        owned.propertyFlags[offset] = 0;
        owned.deletedPropCount++;
        owned.onMutated();
        return owned;
    }

    /**
     * Check if compaction should be performed. Following QuickJS logic: compact if deleted >= 8 AND deleted >=
     * prop_count/2
     */
    public boolean shouldCompact() {
        return deletedPropCount >= 8 && deletedPropCount >= propertyCount / 2;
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
        return new JSShape(null, keys, flags, propertyCount, deletedPropCount, arrayIndexKeyCount, false);
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder("JSShape{");
        sb.append("properties=[");
        boolean first = true;
        for (int i = 0; i < propertyCount; i++) {
            if (propertyKeys[i] != null) {
                if (!first) {
                    sb.append(", ");
                }
                sb.append(propertyKeys[i].toPropertyString());
                first = false;
            }
        }
        sb.append("], total=").append(propertyCount);
        sb.append(", deleted=").append(deletedPropCount);
        sb.append(", shared=").append(shared);
        sb.append("}");
        return sb.toString();
    }

    /**
     * Create the empty shape a realm's objects start from.
     *
     * @return a shared shape with no properties
     */
    public static JSShape createRoot() {
        return new JSShape(null, EMPTY_KEYS, EMPTY_FLAGS, 0, 0, 0, true);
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

    private record Transition(Object rawKey, int flags) {
        Transition {
            Objects.requireNonNull(rawKey);
        }
    }
}
