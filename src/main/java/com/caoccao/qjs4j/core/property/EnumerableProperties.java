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
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSValue;

import java.util.Arrays;
import java.util.Comparator;
import java.util.stream.IntStream;

/**
 * The own enumerable properties of the objects with one shape, in the order of {@code OrdinaryOwnPropertyKeys} (ES2024
 * 10.1.11.1): array indices, other strings, symbols. A shape makes the list when something enumerates one of its
 * objects, and keeps it for later ones, like the enum cache in a map of V8. Private names are not part of it.
 * <p>
 * The list is out of date as soon as its shape changes. So get the arrays before anything can change the object. They
 * belong to the list, and a caller that hands one to a script makes a copy.
 */
public final class EnumerableProperties {
    /** The offsets of shapes whose properties are all enumerable and in order, by their number. */
    private static final int[][] SEQUENCES = new int[16][];

    static {
        for (int i = 0; i < SEQUENCES.length; i++) {
            SEQUENCES[i] = IntStream.range(0, i).toArray();
        }
    }

    private final boolean accessors;
    /** Prototypes that have no property with the name of one of these, or null as long as none is known. */
    private InstanceLayout additions;
    /** The keys of the properties, or null until something needs them. */
    private JSPropertyKey[] keys;
    private final int nameCount;
    /** The names in an array for the engine, or null until something needs it. */
    private JSArray nameList;
    /** The names of the properties as values, or null until something needs them. */
    private JSValue[] names;
    private final int[] offsets;
    /**
     * Whether these are all properties of the shape in the order that they have there, each of them one that an object
     * literal defines.
     */
    private final boolean ordinary;
    private final JSShape shape;
    private final int version;

    private EnumerableProperties(JSShape shape, int[] offsets, int nameCount, boolean accessors, boolean ordinary) {
        this.shape = shape;
        version = shape.getVersion();
        this.offsets = offsets;
        this.nameCount = nameCount;
        this.accessors = accessors;
        this.ordinary = ordinary;
    }

    /**
     * Where the source has the properties of a copy with so many of them that it needs a {@linkplain #select shape of
     * its own}.
     *
     * @param excluded
     *            a shape with the names to leave out, or null
     * @param assigns
     *            whether to assign the properties, rather than define them
     * @param prototype
     *            what the target inherits from
     * @return null when the copy can share its shape, or when the properties have to be copied one by one
     */
    public int[] findCopied(JSShape excluded, boolean assigns, JSObject prototype) {
        if (offsets.length <= JSShape.MAX_SHARED_PROPERTY_COUNT || accessors || shape.hasIndexProperties()
                || excluded != null && excluded.hasIndexProperties() || assigns && !isAddition(prototype)) {
            return null;
        }
        if (excluded == null) {
            return offsets;
        }
        int[] left = new int[excluded.getPropertyCount()];
        for (int i = 0; i < left.length; i++) {
            left[i] = shape.getPropertyOffset(excluded.getPropertyKeyAt(i));
        }
        int[] copied = new int[offsets.length];
        int count = 0;
        for (int offset : offsets) {
            boolean found = false;
            for (int other : left) {
                found |= other == offset;
            }
            if (!found) {
                copied[count++] = offset;
            }
        }
        return count <= JSShape.MAX_SHARED_PROPERTY_COUNT ? null : Arrays.copyOf(copied, count);
    }

    /** The keys. Those that are strings come first, and there are {@link #getNameCount()} of them. */
    public JSPropertyKey[] getKeys() {
        JSPropertyKey[] known = keys;
        if (known == null) {
            known = new JSPropertyKey[offsets.length];
            for (int i = 0; i < known.length; i++) {
                known[i] = shape.getPropertyKeyAt(offsets[i]);
            }
            keys = known;
        }
        return known;
    }

    public int getNameCount() {
        return nameCount;
    }

    /** The keys that are strings, as an array that no script may see. */
    public JSArray getNameList(JSContext context) {
        JSArray known = nameList;
        if (known == null) {
            known = context.createJSArray(getNames().clone(), true);
            nameList = known;
        }
        return known;
    }

    /** The keys that are strings, as values. */
    public JSValue[] getNames() {
        JSValue[] known = names;
        if (known == null) {
            known = nameCount == 0 ? JSValue.NO_ARGS : new JSValue[nameCount];
            for (int i = 0; i < nameCount; i++) {
                known[i] = new JSString(shape.getPropertyKeyAt(offsets[i]).toPropertyString());
            }
            names = known;
        }
        return known;
    }

    /** Where an object with the shape has each of the properties. */
    public int[] getOffsets() {
        return offsets;
    }

    /** Whether reading one of the properties can run a getter. */
    public boolean hasAccessors() {
        return accessors;
    }

    /** Whether an assignment of each property only adds it to an object that inherits from a prototype. */
    private boolean isAddition(JSObject prototype) {
        if (additions != null && additions.matches(prototype)) {
            return true;
        }
        InstanceLayout.Builder builder = new InstanceLayout.Builder(shape, prototype);
        for (JSPropertyKey key : getKeys()) {
            if (!builder.inheritsNothing(key)) {
                return false;
            }
        }
        additions = builder.build();
        return true;
    }

    /**
     * Read a data property by its position in this enumeration. The names are a snapshot, but the values must be read
     * one at a time because processing an earlier value can run script. An owned shape can change in place.
     *
     * @return the current value, or null when the caller must look up the original key
     */
    public JSValue readDataProperty(JSObject object, int index) {
        if (object.getNamedShape() != shape || shape.getVersion() != version) {
            return null;
        }
        int offset = offsets[index];
        if (accessors && (shape.getFlagsAt(offset) & JSShape.ACCESSOR) != 0) {
            return null;
        }
        return JSObject.PROPERTY_LAYOUT.read(object, offset);
    }

    /** The shape of a copy that has the properties at these offsets, which are its own. */
    public JSShape select(int[] copied) {
        return ordinary && copied == offsets ? shape.toOwned() : shape.select(copied);
    }

    /** Copy the values of the source at some offsets. */
    public JSValue[] select(int[] copied, JSValue[] values) {
        if (ordinary && copied == offsets) {
            return Arrays.copyOf(values, copied.length);
        }
        JSValue[] selected = new JSValue[copied.length];
        for (int i = 0; i < selected.length; i++) {
            selected[i] = values[copied[i]];
        }
        return selected;
    }

    static EnumerableProperties of(JSShape shape) {
        int count = shape.getPropertyCount();
        int[] offsets = null;
        int found = 0;
        int nameCount = 0;
        boolean accessors = false;
        boolean symbolsLast = true;
        boolean ordinary = true;
        for (int i = 0; i < count; i++) {
            JSPropertyKey key = shape.getPropertyKeyAt(i);
            if (key == null || (shape.getFlagsAt(i) & JSShape.ENUMERABLE) == 0
                    || key.isSymbol() && key.asSymbol().isPrivateName()) {
                ordinary = false;
                if (offsets == null) {
                    offsets = new int[count];
                    for (int j = 0; j < i; j++) {
                        offsets[j] = j;
                    }
                }
                continue;
            }
            ordinary &= shape.getFlagsAt(i) == JSShape.DEFAULT_DATA;
            accessors |= (shape.getFlagsAt(i) & JSShape.ACCESSOR) != 0;
            symbolsLast &= key.isSymbol() || nameCount == found;
            nameCount += key.isSymbol() ? 0 : 1;
            if (offsets != null) {
                offsets[found] = i;
            }
            found++;
        }
        if (found < SEQUENCES.length && (offsets == null || found == 0)) {
            offsets = SEQUENCES[found];
        } else {
            offsets = offsets == null ? IntStream.range(0, count).toArray() : Arrays.copyOf(offsets, found);
        }
        if (!symbolsLast || shape.hasIndexProperties()) {
            ordinary = false;
            offsets = IntStream.of(offsets).boxed()
                    .sorted(Comparator.comparingLong(offset -> rank(shape.getPropertyKeyAt(offset))))
                    .mapToInt(Integer::intValue).toArray();
        }
        return new EnumerableProperties(shape, offsets, nameCount, accessors, ordinary);
    }

    /** The place of a key in the order. Keys with the same rank stay in the order in which they were added. */
    private static long rank(JSPropertyKey key) {
        long index = key.toArrayIndex();
        return index >= 0 ? index : key.isSymbol() ? Long.MAX_VALUE : Long.MAX_VALUE - 1;
    }
}
