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

import static com.caoccao.qjs4j.core.JSObject.PROPERTY_LAYOUT;

import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.global.GlobalLexicalScope;

import java.util.concurrent.atomic.AtomicReferenceFieldUpdater;

/**
 * The inline cache of a name that a function's code resolves in the realm's global scope: where the name was found the
 * last time it was looked up, and how to tell that it would still be found there.
 * <p>
 * A name is either a global lexical binding — a {@code let}, {@code const} or {@code class} at the top level of a
 * script — whose slot the cache holds, or a data property of the global object, which the cache finds at an offset of
 * the global object's shape. A lexical binding keeps its slot for the life of the realm, so the cache only has to check
 * the slot is out of its temporal dead zone. A property stays at its offset while the global object keeps the shape and
 * shape version it had, and while no name has gained a lexical binding, which would shadow it.
 * <p>
 * The cache answers only for code that resolves its free names in the global scope alone — no direct eval in reach, not
 * a module, not direct-eval code (see {@link JSBytecodeFunction#resolvesFreeNamesGlobally()}) — and only while no
 * direct eval overlays the caller's bindings on the global scope. The interpreter checks the code; the cache checks the
 * overlay. Anything it does not answer goes to the interpreter's general lookup.
 * <p>
 * The cache belongs to compiled code, which realms can share, and the realm that first records into it owns it: only
 * that realm records, so only its thread writes, and the cache answers only for the realm it recorded in. Another realm
 * running the same code looks its globals up through the general path.
 */
public final class GlobalVariableCache {
    private static final AtomicReferenceFieldUpdater<GlobalVariableCache, JSContext> OWNER = AtomicReferenceFieldUpdater
            .newUpdater(GlobalVariableCache.class, JSContext.class, "owner");
    private GlobalLexicalScope.Binding binding;
    private JSContext context;
    private int epoch;
    private JSObject globalObject;
    private final JSPropertyKey key;
    private final String name;
    /** The name as a string value, which a reference to the variable carries. */
    private final JSString nameValue;
    private int offset;
    /** The realm that records into this cache, the first to try; null until one has. Read only when recording. */
    private volatile JSContext owner;
    private JSShape shape;
    private int version;
    private boolean writable;

    /**
     * Create the cache of a name.
     *
     * @param name
     *            the name
     */
    public GlobalVariableCache(String name) {
        this.name = name;
        this.key = JSPropertyKey.fromString(name);
        this.nameValue = new JSString(name);
    }

    /**
     * The value of the variable, when the cache knows where it is.
     *
     * @param context
     *            the realm the code runs in
     * @return the value, or null when the general lookup must answer
     */
    public JSValue get(JSContext context) {
        if (!isValid(context)) {
            return null;
        }
        if (binding != null) {
            return binding.getInitializedValue();
        }
        return PROPERTY_LAYOUT.read(globalObject, offset);
    }

    /**
     * The name as a string value, the property operand of a reference to the variable.
     *
     * @return the string
     */
    public JSString getNameValue() {
        return nameValue;
    }

    /**
     * Whether the cache knows where the variable is and an assignment to it can only succeed.
     *
     * @param context
     *            the realm the code runs in
     * @return false when the general assignment must run
     */
    public boolean isAssignable(JSContext context) {
        return isValid(context) && (binding != null ? binding.isAssignable() : writable);
    }

    /**
     * Whether the cache belongs to another realm, for which alone it finds variables.
     *
     * @param context
     *            the realm the code runs in
     * @return true when another realm has recorded into the cache
     */
    public boolean isForeign(JSContext context) {
        JSContext current = owner;
        return current != null && current != context;
    }

    /**
     * Whether a reference to the variable has the global object as its base: the cache knows the variable, which is a
     * global lexical binding or a property of the global object.
     *
     * @param context
     *            the realm the code runs in
     * @return true when the cache resolves the name
     */
    public boolean isGlobalReference(JSContext context) {
        return isValid(context);
    }

    private boolean isValid(JSContext context) {
        if (context != this.context || context.hasEvalOverlayFrames()) {
            return false;
        }
        if (binding != null) {
            return true;
        }
        JSObject global = globalObject;
        JSShape cachedShape = shape;
        return global != null && PROPERTY_LAYOUT.shape(global) == cachedShape && cachedShape.getVersion() == version
                && context.getGlobalLexicalEpoch() == epoch;
    }

    /**
     * Assign the variable, when the cache knows where it is and the assignment can only succeed.
     *
     * @param context
     *            the realm the code runs in
     * @param value
     *            the value
     * @return true when assigned; false when the general assignment must run
     */
    public boolean put(JSContext context, JSValue value) {
        if (!isValid(context)) {
            return false;
        }
        if (binding != null) {
            return binding.assign(value);
        }
        if (!writable) {
            return false;
        }
        PROPERTY_LAYOUT.write(globalObject, offset, value);
        return true;
    }

    /**
     * Look the name up in the global scope and remember where it was found, for code that resolves its free names
     * there.
     *
     * @param context
     *            the realm the code runs in
     * @return the value, or null when the name is not in a place the cache can remember, or is in its temporal dead
     *         zone, or another realm owns the cache
     */
    public JSValue record(JSContext context) {
        JSContext current = owner;
        if (current != context
                && !(current == null && (OWNER.compareAndSet(this, null, context) || owner == context))) {
            return null;
        }
        this.context = null;
        if (context.hasEvalOverlayFrames()) {
            return null;
        }
        GlobalLexicalScope.Binding lexicalBinding = context.getGlobalLexicalBinding(name);
        if (lexicalBinding != null) {
            this.binding = lexicalBinding;
            this.globalObject = null;
            this.shape = null;
            this.context = context;
            return lexicalBinding.getInitializedValue();
        }
        JSObject global = context.getGlobalObject();
        int propertyOffset = PROPERTY_LAYOUT.offset(global, key);
        if (propertyOffset < 0) {
            return null;
        }
        int flags = PROPERTY_LAYOUT.shape(global).getFlagsAt(propertyOffset);
        if ((flags & JSShape.ACCESSOR) != 0) {
            return null;
        }
        this.binding = null;
        this.globalObject = global;
        this.shape = PROPERTY_LAYOUT.shape(global);
        this.version = PROPERTY_LAYOUT.shape(global).getVersion();
        this.offset = propertyOffset;
        this.writable = (flags & JSShape.WRITABLE) != 0;
        this.epoch = context.getGlobalLexicalEpoch();
        this.context = context;
        return PROPERTY_LAYOUT.read(global, propertyOffset);
    }
}
