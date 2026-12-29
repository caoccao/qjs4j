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
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.JSValue;

import java.util.Arrays;

/**
 * What it takes to copy the enumerable properties of an object with one shape into an object with another one: the
 * shape that the target has afterwards, and where each value goes. Two objects with the same shapes need the same
 * steps, so the shape of the source keeps this for the next copy, until it changes. V8 has side-step transitions in its
 * maps for the same purpose, and uses them for spread properties and for {@code Object.assign}.
 * <p>
 * All properties are data properties. An array index could be in an object under two kinds of keys, so there is no such
 * description for shapes with one.
 */
public final class PropertyCopy {
    private final boolean assigns;
    /** The names that the copy leaves out, or null. */
    private final JSShape excluded;
    private final int excludedVersion;
    /** The shape of the target after the copy, and the prototypes for which that is right. */
    private final InstanceLayout layout;
    /** Where the source has each value, or null when a property of the target or of its prototypes is in the way. */
    private final int[] offsets;
    /** Where the target gets it. */
    private final int[] slots;
    private final JSShape target;
    /** Whether the values of the target are those of the source in the same places. */
    private final boolean whole;

    private PropertyCopy(JSShape target, JSShape excluded, boolean assigns, InstanceLayout layout, int[] offsets,
            int[] slots) {
        this.target = target;
        this.excluded = excluded;
        this.assigns = assigns;
        this.layout = layout;
        this.offsets = offsets;
        this.slots = slots;
        excludedVersion = excluded == null ? 0 : excluded.getVersion();
        boolean whole = target.getPropertyCount() == 0;
        for (int i = 0; offsets != null && i < offsets.length; i++) {
            whole &= offsets[i] == i && slots[i] == i;
        }
        this.whole = whole;
    }

    /** Whether the prototype of the target lets the copy add properties without running a setter. */
    boolean allows(JSObject prototype) {
        return layout.matches(prototype);
    }

    /** Whether this describes a copy, rather than that the properties have to be copied one by one. */
    boolean isPossible() {
        return offsets != null;
    }

    /** Whether the values of the target are those of the source in the same places, so that it can take a copy. */
    public boolean isWhole() {
        return whole;
    }

    boolean matches(JSShape target, JSShape excluded, boolean assigns) {
        return this.target == target && this.excluded == excluded && this.assigns == assigns
                && (excluded == null || excluded.getVersion() == excludedVersion);
    }

    /** Note for the slots of the target that their values come from the source of a part. */
    void resolve(int part, int[] parts, int[] sourceOffsets) {
        for (int i = 0; i < slots.length; i++) {
            parts[slots[i]] = part;
            sourceOffsets[slots[i]] = offsets[i];
        }
    }

    /** The shape of the target after the copy. */
    public JSShape shape() {
        return layout.shape();
    }

    /** Copy the values of a source into those of the target, which have room for the new ones. */
    public void transfer(JSValue[] source, JSValue[] target) {
        int[] offsets = this.offsets;
        int[] slots = this.slots;
        for (int i = 0; i < offsets.length; i++) {
            target[slots[i]] = source[offsets[i]];
        }
    }

    /**
     * Follow the copy from shape to shape.
     *
     * @param prototype
     *            what the target inherits from. It only matters for an assignment.
     * @return a copy that is not {@linkplain #isPossible possible} if a property is in the way, or null when the shapes
     *         of the realm cannot describe the result
     */
    static PropertyCopy of(JSShape source, JSShape target, JSShape excluded, boolean assigns, JSObject prototype) {
        EnumerableProperties properties = source.getEnumerableProperties();
        if (!target.isShared() || properties.hasAccessors() || source.hasIndexProperties()
                || target.hasIndexProperties() || excluded != null && excluded.hasIndexProperties()
                || properties.getOffsets().length + target.getPropertyCount() > JSShape.MAX_SHARED_PROPERTY_COUNT) {
            return null;
        }
        JSPropertyKey[] keys = properties.getKeys();
        InstanceLayout.Builder builder = new InstanceLayout.Builder(target, assigns ? prototype : null);
        int[] offsets = new int[keys.length];
        int[] slots = new int[keys.length];
        int count = 0;
        for (int i = 0; i < keys.length; i++) {
            if (excluded != null && excluded.hasProperty(keys[i])) {
                continue;
            }
            int existing = target.getPropertyOffset(keys[i]);
            int required = assigns ? JSShape.WRITABLE : JSShape.DEFAULT_DATA;
            int relevant = assigns ? JSShape.WRITABLE | JSShape.ACCESSOR : -1;
            if (existing >= 0
                    ? (target.getFlagsAt(existing) & relevant) != required
                    : assigns && builder.inherits(keys[i])) {
                return new PropertyCopy(target, excluded, assigns, builder.build(), null, null);
            }
            int slot = assigns ? builder.assign(keys[i]) : builder.define(keys[i]);
            if (slot < 0) {
                // Without a chain of plain objects, nothing tells when this can change.
                return assigns && !builder.hasChain()
                        ? null
                        : new PropertyCopy(target, excluded, assigns, builder.build(), null, null);
            }
            offsets[count] = properties.getOffsets()[i];
            slots[count++] = slot;
        }
        return new PropertyCopy(target, excluded, assigns, builder.build(), Arrays.copyOf(offsets, count),
                Arrays.copyOf(slots, count));
    }
}
