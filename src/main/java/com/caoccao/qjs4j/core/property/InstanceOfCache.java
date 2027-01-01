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

import com.caoccao.qjs4j.core.*;

import java.lang.ref.WeakReference;

/**
 * A constructor layout observed at one instanceof instruction. A function inheriting directly from the realm's
 * Function.prototype inherits its non-writable, non-configurable @@hasInstance unless it has an own property. The shape
 * and version establish that absence and the offset of an own prototype data property. Neither the prototype value nor
 * any link in the instance's chain is stable under a shape guard.
 */
public final class InstanceOfCache {
    /** Limit work before the intrinsic's interrupt check, including on cyclic chains installed by a host. */
    private static final int MAX_CHAIN_LENGTH = 8;
    /** A shared function template must not keep the realm which populated this cache alive. */
    private final WeakReference<JSObject> functionPrototype;
    private int offset;
    /** A shape can reach a realm through a symbol key and its weak collection entries. */
    private WeakReference<JSShape> shape;
    private int version;

    public InstanceOfCache(JSContext context) {
        functionPrototype = new WeakReference<>(context.getIntrinsicPrototypeByName(JSFunction.NAME));
    }

    private int findSlot(JSShape layout) {
        if (layout.hasProperty(JSPropertyKey.SYMBOL_HAS_INSTANCE)) {
            return -1;
        }
        int slot = layout.getPropertyOffset(JSPropertyKey.PROTOTYPE);
        if (slot < 0 || (layout.getFlagsAt(slot) & JSShape.ACCESSOR) != 0) {
            return -1;
        }
        if (shape == null || shape.refersTo(null)) {
            shape = new WeakReference<>(layout);
        } else if (!shape.refersTo(layout)) {
            // Alternating constructors must not allocate a new weak reference on every change of layout.
            return slot;
        }
        version = layout.getVersion();
        offset = slot;
        return slot;
    }

    /**
     * Resolve the intrinsic and its prototype data slot. A caller may reuse the value only while no script or host code
     * can run. A null result requires ordinary dispatch, even for a primitive left operand.
     */
    public JSValue resolvePrototype(JSContext context, JSFunction constructor) {
        // Only the realm that recorded the intrinsic may read or update the cached slot.
        JSObject expected = functionPrototype.get();
        if (expected == null || PROPERTY_LAYOUT.prototype(constructor) != expected || expected.getContext() != context
                || constructor instanceof JSBoundFunction) {
            return null;
        }
        JSShape layout = PROPERTY_LAYOUT.shape(constructor);
        int slot = shape != null && shape.refersTo(layout) && version == layout.getVersion()
                ? offset
                : findSlot(layout);
        return slot < 0 ? null : PROPERTY_LAYOUT.read(constructor, slot);
    }

    /** Return null before any observable action when the full instanceof algorithm must run. */
    public JSBoolean test(JSContext context, JSFunction constructor, JSValue value) {
        JSValue prototype = resolvePrototype(context, constructor);
        return prototype == null ? null : testPrototype(prototype, value);
    }

    /** OrdinaryHasInstance rejects a primitive receiver before requiring an object prototype. */
    public static JSBoolean testPrototype(JSValue prototype, JSValue value) {
        if (!(value instanceof JSObject object)) {
            return JSBoolean.FALSE;
        }
        if (!(prototype instanceof JSObject target)) {
            return null;
        }
        // Never invoke a proxy trap or a host override speculatively. The general path can restart at the receiver.
        for (int depth = 0; depth < MAX_CHAIN_LENGTH && object.getClass() == JSObject.class; depth++) {
            object = PROPERTY_LAYOUT.prototype(object);
            if (object == target) {
                return JSBoolean.TRUE;
            }
            if (object == null) {
                return JSBoolean.FALSE;
            }
        }
        return null;
    }
}
