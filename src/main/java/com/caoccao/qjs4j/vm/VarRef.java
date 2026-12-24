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

package com.caoccao.qjs4j.vm;

import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;

/**
 * A mutable reference cell for closure variables. Following QuickJS JSVarRef pattern: enables shared mutable access to
 * variables captured by closures.
 * <p>
 * An open VarRef points to a slot in a JSValue[] array (typically a parent function's locals array). Multiple closures
 * capturing the same variable share the same VarRef, so mutations through one closure are visible to all others and to
 * the parent function.
 * <p>
 * {@link #close()} detaches the VarRef from the shared storage by moving the current value into the VarRef itself. It
 * runs when a loop scope is re-entered or {@code CLOSE_LOC} executes, which gives each iteration its own binding, and
 * when the frame that owns the storage exits, so that a closure keeps only the variables it captured alive rather than
 * the whole frame (QuickJS {@code close_var_refs}).
 */
public final class VarRef {
    /**
     * The slot index in {@link #storage}; 0 once {@link #closeWith(VarRef)} has moved the VarRef onto a cell of its
     * own.
     */
    private int index;
    /**
     * The shared slot array while the VarRef is open; null once it is closed.
     */
    private JSValue[] storage;
    /**
     * The variable's value once the VarRef is closed.
     */
    private JSValue value;

    /**
     * Create a standalone, already closed VarRef wrapping a single value. Used for class method private symbols and
     * other cases where no shared storage is needed.
     *
     * @param value
     *            The initial value
     */
    public VarRef(JSValue value) {
        this.storage = null;
        this.index = 0;
        this.value = value;
    }

    /**
     * Create a VarRef pointing to a slot in a storage array. Used for capturing locals from a parent frame.
     *
     * @param storage
     *            The backing array (e.g., parent's locals)
     * @param index
     *            The slot index in the array
     */
    public VarRef(JSValue[] storage, int index) {
        this.storage = storage;
        this.index = index;
    }

    /**
     * Detach this VarRef from its shared storage array, keeping the current value. The original slot can then be reused
     * (for the next loop iteration) or released (when its frame exits) without affecting the closures that hold this
     * VarRef. Closing a closed VarRef does nothing.
     */
    public void close() {
        JSValue[] slots = storage;
        if (slots != null) {
            value = slots[index];
            storage = null;
        }
    }

    /**
     * Detach this VarRef and {@code twin}, both open on the same slot, from the shared storage as one binding: they
     * move onto a cell of their own that keeps the slot's value, so a write through either is still seen through the
     * other. Closing each one alone would give each its own copy.
     *
     * @param twin
     *            another VarRef open on the same slot
     */
    void closeWith(VarRef twin) {
        JSValue[] cell = {storage[index]};
        storage = cell;
        index = 0;
        twin.storage = cell;
        twin.index = 0;
    }

    /**
     * Get the current value.
     */
    public JSValue get() {
        JSValue[] slots = storage;
        JSValue v = slots != null ? slots[index] : value;
        return v != null ? v : JSUndefined.INSTANCE;
    }

    /**
     * The slot that this VarRef points to.
     *
     * @param slots
     *            the locals of a frame
     * @return the index of the slot, or -1 when the VarRef holds something else than one of these locals
     */
    public int indexIn(JSValue[] slots) {
        return storage == slots ? index : -1;
    }

    /**
     * Whether this VarRef still points into shared storage.
     *
     * @return true until {@link #close()} runs
     */
    public boolean isOpen() {
        return storage != null;
    }

    /** Whether a write through one VarRef shows in the other. */
    public boolean isSameBinding(VarRef other) {
        return this == other || storage != null && storage == other.storage && index == other.index;
    }

    /**
     * Set the value. While the VarRef is open this writes through to the backing storage, so the owning frame and every
     * closure sharing the slot see the update.
     */
    public void set(JSValue value) {
        JSValue[] slots = storage;
        if (slots != null) {
            slots[index] = value;
        } else {
            this.value = value;
        }
    }
}
