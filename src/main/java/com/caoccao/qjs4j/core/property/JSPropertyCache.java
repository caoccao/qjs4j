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

import com.caoccao.qjs4j.core.JSBoolean;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.JSPropertyKey;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReferenceFieldUpdater;

/**
 * The inline cache of the named property a function's code reads, assigns or defines: for each of the last few receiver
 * shapes it met, where the property was, and the shapes that prove it is still there. The instructions of one code that
 * read the same name share its read cache, and so on for assignments and definitions.
 * <p>
 * A cache serves the one {@linkplain Operation operation} it was created for. What a read records proves only that a
 * property can be read, so a cache created for reads never assigns or defines, and the others never read: asked for
 * anything else, a cache answers that the general path must run.
 * <p>
 * Shared shapes make this work: objects built the same way have the same shape, so one entry serves all of them. An
 * entry for a read holds the receiver's shape and, when the property was inherited, every prototype on the way to the
 * one that has it, with their shapes: a receiver with that shape has no own property of the name, and the chain still
 * leads to the property while each prototype is the same object with the same shape. A shape is compared with its
 * {@linkplain JSShape#getVersion() version}, because an owned shape changes in place. An entry for an assignment holds
 * the shape of a receiver with the property, writable, or the shape a receiver without it moves to when it adds the
 * property, with the prototypes that prove no setter or read-only property of the name is inherited. An entry for a
 * definition holds the shape a fresh object moves to.
 * <p>
 * An entry refers to the prototypes it checks weakly, so the cache of a function that lives on does not keep alive a
 * prototype nothing else uses: a receiver whose chain passes through a prototype keeps it alive itself, and an entry
 * whose prototype has been collected matches no receiver.
 * <p>
 * The cache belongs to compiled code, which realms can share, and the realm that first records into it owns it: only
 * that realm records, so only its thread writes. Another realm finds entries for the owner's shapes and realm, which
 * none of its receivers match, and its accesses take the general path. An entry is immutable once made, so a reader on
 * another thread sees each one whole.
 * <p>
 * Only objects whose named properties are ordinary are cached ({@link JSObject#hasOrdinaryNamedProperties()}): plain
 * objects, arrays, maps, sets, functions, dates, regular expressions and the primitive wrappers, for a name that is not
 * an array index, {@code length}, {@code caller} or {@code arguments}, each of which some of them answer for
 * themselves. A read of a property that does not exist is cached as well, as long as there is room for it. Reads also
 * cache typed arrays, unless the name is one of a number such as {@code Infinity}. Only data properties are cached; a
 * read that would run a getter, or anything else the cache does not know, goes to the interpreter's general path.
 */
public final class JSPropertyCache {
    /** In place of an offset: neither the receiver nor anything that it inherits from has the property. */
    private static final int ABSENT = -1;
    /**
     * The lookups a megamorphic cache leaves to the general path before it starts over, empty, to learn the shapes the
     * site meets now.
     */
    private static final int LOOKUPS_PER_MEGAMORPHIC_RETRY = 1024;
    /**
     * Past {@link #MAX_UNRECORDED_MISSES}, the lookups a cache skips for each one it still tries.
     */
    private static final int LOOKUPS_PER_RETRY = 64;
    /** The most prototypes an entry walks; a property found further up is not cached. */
    private static final int MAX_CHAIN_LENGTH = 8;
    /** The most receiver shapes a cache tells apart: past it the oldest entry gives way. */
    private static final int MAX_ENTRIES = 4;
    /**
     * Entries a cache may replace before it is megamorphic: a site that meets more shapes than it holds would otherwise
     * scan every entry, miss, and record a new one on almost every lookup, which costs more than no cache.
     */
    private static final int MAX_EVICTIONS = MAX_ENTRIES * 2;
    /**
     * Lookups a cache may fail to record before it backs off: a site that meets proxies or getters, say, then goes
     * straight to the general path, trying a lookup only once in {@link #LOOKUPS_PER_RETRY}, rather than repeating a
     * lookup that cannot succeed. A lookup that records starts the count again, so the misses of one instruction do not
     * stop another instruction that reads the same name from being cached.
     */
    private static final int MAX_UNRECORDED_MISSES = 16;
    private static final Entry[] NO_ENTRIES = new Entry[0];
    private static final AtomicReferenceFieldUpdater<JSPropertyCache, JSContext> OWNER = AtomicReferenceFieldUpdater
            .newUpdater(JSPropertyCache.class, JSContext.class, "owner");
    private final boolean cacheable;
    private final Entry[] entries;
    private int evictions;
    /** The index that the key is, or -1. An object has such a property among its elements. */
    private final int index;
    private final JSPropertyKey key;
    /**
     * Whether the site has met more shapes than the cache holds: its lookups then skip the entries and look the
     * property up without recording it, which allocates nothing, until {@link #LOOKUPS_PER_MEGAMORPHIC_RETRY} of them
     * have passed. Written only by the owner's thread; another thread that reads a stale value scans the entries or
     * skips them, either of which is correct.
     */
    private boolean megamorphic;
    private int nextEntry;
    private final Operation operation;
    /**
     * The realm that records into this cache, the first to try; null until one has. Read only when recording.
     */
    private volatile JSContext owner;
    private int skippedLookups;
    private int unrecordedMisses;

    /**
     * Create the cache of a named property for one operation.
     *
     * @param key
     *            the property key
     * @param operation
     *            the operation the cache serves
     */
    public JSPropertyCache(JSPropertyKey key, Operation operation) {
        this.key = key;
        this.operation = operation;
        this.entries = new Entry[MAX_ENTRIES];
        this.index = key.toIndex();
        String name = key.isString() ? key.asString() : null;
        this.cacheable = name != null && key.toArrayIndex() < 0 && !"length".equals(name) && !"caller".equals(name)
                && !"arguments".equals(name);
    }

    private void addEntry(Entry entry) {
        unrecordedMisses = 0;
        if (entries[nextEntry] != null) {
            for (int i = 0; i < MAX_ENTRIES; i++) {
                if (entries[i].offset == ABSENT) {
                    // A property that exists is worth more than the knowledge that there is none.
                    entries[i] = entry;
                    return;
                }
            }
        }
        if (entries[nextEntry] != null && ++evictions >= MAX_EVICTIONS) {
            megamorphic = true;
        }
        entries[nextEntry] = entry;
        nextEntry = (nextEntry + 1) % MAX_ENTRIES;
    }

    private boolean assignAndRecord(JSObject object, JSValue value) {
        JSShape shape = PROPERTY_LAYOUT.shape(object);
        int offset = PROPERTY_LAYOUT.offset(object, key);
        if (offset >= 0) {
            int flags = shape.getFlagsAt(offset);
            if ((flags & (JSShape.ACCESSOR | JSShape.WRITABLE)) != JSShape.WRITABLE || PROPERTY_LAYOUT.frozen(object)
                    || shape.isWatched()) {
                return false;
            }
            PROPERTY_LAYOUT.write(object, offset, value);
            record(megamorphic
                    ? null
                    : new Entry(JSObject.class, shape, shape.getVersion(), null, 0, offset, null, null));
            return true;
        }
        if (!PROPERTY_LAYOUT.extensible(object) || !shape.isShared()) {
            return false;
        }
        // An inherited property of the name decides the assignment: only a writable data property lets the receiver
        // add its own, and the cache leaves even that to the general path.
        JSObject[] chain = megamorphic ? null : new JSObject[MAX_CHAIN_LENGTH];
        int chainLength = 0;
        for (JSObject prototype = PROPERTY_LAYOUT.prototype(object); prototype != null; prototype = PROPERTY_LAYOUT
                .prototype(prototype)) {
            if (chainLength == MAX_CHAIN_LENGTH || !PROPERTY_LAYOUT.ordinary(prototype)
                    || PROPERTY_LAYOUT.offset(prototype, key) >= 0) {
                return false;
            }
            if (chain != null) {
                chain[chainLength] = prototype;
            }
            chainLength++;
        }
        PROPERTY_LAYOUT.add(object, key, value);
        record(chain == null || !PROPERTY_LAYOUT.shape(object).isShared()
                ? null
                : new Entry(JSObject.class, shape, 0, chain, chainLength,
                        PROPERTY_LAYOUT.shape(object).getPropertyCount() - 1, PROPERTY_LAYOUT.shape(object), null));
        return true;
    }

    private void countMiss() {
        if (unrecordedMisses < MAX_UNRECORDED_MISSES) {
            unrecordedMisses++;
        }
    }

    /**
     * Define the property on a fresh object, as an object literal does: a writable, enumerable and configurable data
     * property of an extensible plain object that does not have it yet.
     *
     * @param context
     *            the realm the code runs in
     * @param object
     *            the object
     * @param value
     *            the value
     * @return true when defined; false when the general definition must run, or the cache does not serve definitions
     */
    public boolean define(JSContext context, JSObject object, JSValue value) {
        if (index >= 0) {
            return operation == Operation.DEFINE && object.getClass() == JSObject.class
                    && object.defineElement(index, value);
        }
        if (operation != Operation.DEFINE || object.getClass() != JSObject.class
                || !PROPERTY_LAYOUT.extensible(object)) {
            return false;
        }
        JSShape shape = PROPERTY_LAYOUT.shape(object);
        for (Entry entry : megamorphic ? NO_ENTRIES : entries) {
            // A shared shape never changes, so the shape alone shows the property is absent.
            if (entry != null && entry.shape == shape) {
                PROPERTY_LAYOUT.add(object, entry.newShape, value);
                return true;
            }
        }
        if (!isOwnedBy(context)) {
            return false;
        }
        if (!cacheable || !triesRecording() || !shape.isShared() || PROPERTY_LAYOUT.offset(object, key) >= 0) {
            countMiss();
            return false;
        }
        PROPERTY_LAYOUT.add(object, key, value);
        record(megamorphic || !PROPERTY_LAYOUT.shape(object).isShared()
                ? null
                : new Entry(JSObject.class, shape, 0, null, 0, PROPERTY_LAYOUT.shape(object).getPropertyCount() - 1,
                        PROPERTY_LAYOUT.shape(object), null));
        return true;
    }

    /**
     * What some receivers so far have inherited, or null if the cache does not know any. A compiler takes it for an
     * example.
     */
    public JSValue findInherited() {
        for (Entry entry : entries) {
            if (entry != null && entry.chain != null && entry.chain.length > 0 && entry.offset != ABSENT
                    && entry.newShape == null) {
                JSObject holder = entry.chain[entry.chain.length - 1].get();
                if (holder != null && PROPERTY_LAYOUT.offset(holder, key) == entry.offset) {
                    return PROPERTY_LAYOUT.read(holder, entry.offset);
                }
            }
        }
        return null;
    }

    /** Bind a cached own read to one shared shape. An uncached GET_FIELD can still owe a handler poll. */
    public JSObject.OwnProperty findOwnData(JSContext context, JSObject receiver) {
        return get(context, receiver) != null ? JSObject.OwnProperty.find(context, receiver, key) : null;
    }

    /**
     * Where an object has the property, if {@link #put} would only replace its value. Such an assignment changes no
     * layout, so it does not decide about another one.
     *
     * @param object
     *            the receiver
     * @return -1 when the assignment would add the property, or when the general assignment must run
     */
    public int findReplaced(JSObject object) {
        if (operation != Operation.PUT || megamorphic || object.getClass() != JSObject.class) {
            return -1;
        }
        JSShape shape = PROPERTY_LAYOUT.shape(object);
        for (Entry entry : entries) {
            if (entry != null && entry.shape == shape && shape.getVersion() == entry.version) {
                return entry.newShape == null ? entry.offset : -1;
            }
        }
        return -1;
    }

    /**
     * Read the property, when the cache knows where it is.
     *
     * @param context
     *            the realm the code runs in, whose intrinsic prototypes a primitive receiver reads through
     * @param receiver
     *            the receiver
     * @return the value, or null when the general read must run, or the cache does not serve reads
     */
    public JSValue get(JSContext context, JSValue receiver) {
        if (operation != Operation.GET || megamorphic) {
            return null;
        }
        JSObject start;
        JSShape shape;
        Class<?> type;
        if (receiver instanceof JSObject object) {
            start = object;
            shape = PROPERTY_LAYOUT.shape(object);
            type = object.getClass();
        } else {
            start = null;
            shape = null;
            type = receiver.getClass();
        }
        // A read cache only contains data properties. Check the shape before the class at polymorphic sites.
        for (int i = 0; i < MAX_ENTRIES; i++) {
            Entry entry = entries[i];
            // Entries fill from slot zero. A getter or proxy may leave the entire cache empty.
            if (entry == null) {
                return null;
            }
            // A primitive reads through its realm's intrinsic prototype, so its entry is the realm's.
            if (entry.shape == shape && entry.type == type
                    && (shape == null ? entry.realm == context : shape.getVersion() == entry.version)) {
                JSObject holder = entry.validChainEnd(start);
                if (holder != null) {
                    if (entry.offset != ABSENT) {
                        return PROPERTY_LAYOUT.read(holder, entry.offset);
                    }
                    if (PROPERTY_LAYOUT.prototype(holder) == null) {
                        return JSUndefined.INSTANCE;
                    }
                }
            }
        }
        return null;
    }

    public JSPropertyKey getKey() {
        return key;
    }

    /**
     * The receivers that the cache knows now, except for primitives, for those that an assignment adds the property to
     * and for those without a prototype that do not have the property.
     *
     * @return the layouts, none of which is certain to stay in the cache
     */
    public List<CachedLayout> getLayouts() {
        ArrayList<CachedLayout> layouts = new ArrayList<>();
        for (Entry entry : megamorphic ? NO_ENTRIES : entries) {
            // Generated code tells receivers that inherit something by their prototype, which some do not have.
            if (entry != null && entry.shape != null && entry.newShape == null
                    && (entry.chain == null || entry.chain.length > 0)) {
                layouts.add(new CachedLayout(entry.type, entry.shape,
                        entry.shape.isShared() ? CachedLayout.FIXED : entry.version, entry.offset,
                        entry.chain != null));
            }
        }
        return layouts;
    }

    /** A hint for the loop decoder. An empty cache that has backed off can be an implicit call site. */
    public boolean hasOnlyMisses() {
        return !megamorphic && entries[0] == null && unrecordedMisses == MAX_UNRECORDED_MISSES;
    }

    /** A hint for choosing a loop specialization. Only a fresh lookup can validate the actual receiver. */
    public boolean hasReceiverType(Class<? extends JSValue> type) {
        if (!megamorphic) {
            for (Entry entry : entries) {
                if (entry != null && entry.type == type) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Whether the cache knows a receiver that inherits the property from an object.
     *
     * @param prototype
     *            the object that has the property
     * @return true when a read can return a property of the object without the object as its receiver
     */
    public boolean inheritsFrom(JSObject prototype) {
        for (Entry entry : entries) {
            if (entry != null && entry.chain != null && entry.chain.length != 0
                    && entry.chain[entry.chain.length - 1].get() == prototype) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a realm may record into this cache: the one that first tried to. Another realm that runs the same code
     * finds no entry of its own shapes and runs that code through the general path.
     */
    private boolean isOwnedBy(JSContext context) {
        JSContext current = owner;
        return current == context || current == null && (OWNER.compareAndSet(this, null, context) || owner == context);
    }

    private JSValue lookUpAndRecord(JSContext context, JSValue receiver) {
        JSObject holder;
        JSShape receiverShape;
        int receiverVersion;
        Class<?> type;
        int depth = 0;
        if (receiver instanceof JSObject object) {
            holder = object;
            receiverShape = PROPERTY_LAYOUT.shape(object);
            receiverVersion = receiverShape.getVersion();
            type = object.getClass();
        } else {
            if (!(receiver instanceof JSString || receiver instanceof JSNumber || receiver instanceof JSBoolean)) {
                return null;
            }
            // A primitive's chain starts at the realm's intrinsic prototype for its type.
            holder = context.getPrimitivePrototype(receiver);
            receiverShape = null;
            receiverVersion = 0;
            type = receiver.getClass();
            depth = 1;
        }
        while (true) {
            if (!PROPERTY_LAYOUT.ordinary(holder, key)) {
                return null;
            }
            int offset = PROPERTY_LAYOUT.offset(holder, key);
            if (offset >= 0) {
                if ((PROPERTY_LAYOUT.shape(holder).getFlagsAt(offset) & JSShape.ACCESSOR) != 0) {
                    return null;
                }
                if (megamorphic) {
                    record(null);
                    return PROPERTY_LAYOUT.read(holder, offset);
                }
                JSObject[] chain = depth > 0 ? findChain(context, receiver, depth) : null;
                // A primitive reads through its realm's intrinsic prototype, so its entry is the realm's.
                addEntry(new Entry(type, receiverShape, receiverVersion, chain, depth, offset, null,
                        receiverShape == null ? context : null));
                return PROPERTY_LAYOUT.read(holder, offset);
            }
            JSObject prototype = PROPERTY_LAYOUT.prototype(holder);
            if (prototype == null && receiverShape != null && receiverShape.isShared() && !megamorphic
                    && entries[nextEntry] == null) {
                addEntry(new Entry(type, receiverShape, receiverVersion, findChain(context, receiver, depth), depth,
                        ABSENT, null, null));
                return JSUndefined.INSTANCE;
            }
            if (prototype == null || depth == MAX_CHAIN_LENGTH) {
                return null;
            }
            holder = prototype;
            depth++;
        }
    }

    /**
     * Assign the property, when the cache knows the assignment stores a value in a data property: an own writable one,
     * or one a plain extensible object adds because nothing it inherits stops it.
     *
     * @param object
     *            the receiver
     * @param value
     *            the value
     * @return true when assigned; false when the general assignment must run, or the cache does not serve assignments
     */
    public boolean put(JSObject object, JSValue value) {
        if (operation != Operation.PUT || megamorphic || object.getClass() != JSObject.class) {
            return false;
        }
        JSShape shape = PROPERTY_LAYOUT.shape(object);
        for (Entry entry : entries) {
            if (entry != null && entry.shape == shape && shape.getVersion() == entry.version) {
                if (entry.newShape == null) {
                    PROPERTY_LAYOUT.write(object, entry.offset, value);
                    return true;
                }
                if (PROPERTY_LAYOUT.extensible(object) && entry.isChainUnchanged(object)) {
                    PROPERTY_LAYOUT.add(object, entry.newShape, value);
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Remember a lookup that succeeded: as an entry, when the cache made one, and in any case as a success that starts
     * the count of misses again.
     *
     * @param entry
     *            the entry, or null when the lookup is not to be recorded
     */
    private void record(Entry entry) {
        if (entry == null) {
            unrecordedMisses = 0;
        } else {
            addEntry(entry);
        }
    }

    /**
     * Find the property the way a read does, without running anything, and remember where it is for receivers of this
     * shape.
     *
     * @param context
     *            the realm the code runs in
     * @param receiver
     *            the receiver
     * @return the value, or null when the property is not a data property the cache can remember, or the cache does not
     *         serve reads
     */
    public JSValue recordGet(JSContext context, JSValue receiver) {
        if (operation != Operation.GET || !cacheable || !isOwnedBy(context) || !triesRecording()) {
            return null;
        }
        JSValue value = lookUpAndRecord(context, receiver);
        if (value == null) {
            countMiss();
        }
        return value;
    }

    /**
     * Advance the retry schedule for reads a completed batch proved would all miss, including the retries. The next
     * successful recording determines which GET_FIELD still owes a handler poll.
     */
    public void recordGetMisses(JSContext context, int count) {
        if (owner == context && operation == Operation.GET && hasOnlyMisses()) {
            skippedLookups += count;
        }
    }

    /**
     * Assign the property the way an assignment does when the receiver has it as an own writable data property, or when
     * a plain extensible receiver adds it because nothing it inherits stops it, and remember the receiver's shape.
     *
     * @param context
     *            the realm the code runs in
     * @param object
     *            the receiver
     * @param value
     *            the value
     * @return true when assigned; false when the general assignment must run, or the cache does not serve assignments
     */
    public boolean recordPut(JSContext context, JSObject object, JSValue value) {
        if (operation != Operation.PUT || !isOwnedBy(context)) {
            return false;
        }
        if (!cacheable || !triesRecording() || object.getClass() != JSObject.class) {
            countMiss();
            return false;
        }
        if (assignAndRecord(object, value)) {
            return true;
        }
        countMiss();
        return false;
    }

    /**
     * Whether to look the property up: within the budget of misses, always; past it, once in {@link #LOOKUPS_PER_RETRY}
     * lookups. A megamorphic cache looks up without recording, and every {@link #LOOKUPS_PER_MEGAMORPHIC_RETRY} lookups
     * starts over, empty, because the shapes the site meets may have settled since.
     */
    private boolean triesRecording() {
        if (megamorphic && (++skippedLookups & (LOOKUPS_PER_MEGAMORPHIC_RETRY - 1)) == 0) {
            Arrays.fill(entries, null);
            nextEntry = 0;
            evictions = 0;
            megamorphic = false;
        }
        return unrecordedMisses < MAX_UNRECORDED_MISSES || (++skippedLookups & (LOOKUPS_PER_RETRY - 1)) == 0;
    }

    /** The prototypes from the first one that a receiver reads through on. */
    private static JSObject[] findChain(JSContext context, JSValue receiver, int length) {
        JSObject[] chain = new JSObject[length];
        JSObject link = receiver instanceof JSObject object
                ? PROPERTY_LAYOUT.prototype(object)
                : context.getPrimitivePrototype(receiver);
        for (int i = 0; i < length; i++) {
            chain[i] = link;
            link = PROPERTY_LAYOUT.prototype(link);
        }
        return chain;
    }

    /**
     * A sequence of named reads into locals. When all the properties are own data on one shared shape, a single guard
     * covers the sequence because none of the reads can run script. Other receivers use the individual property caches,
     * which can also handle inherited values.
     */
    public static final class Bindings {
        private final JSPropertyCache[] fields;
        private final int[] locals;
        private final int[] offsets;
        private final JSShape shape;

        /**
         * @param source
         *            the first source at this binding site
         * @param fields
         *            the named read caches in source order
         * @param locals
         *            the corresponding local indices
         */
        public Bindings(JSObject source, JSPropertyCache[] fields, int[] locals) {
            if (fields.length != locals.length) {
                throw new IllegalArgumentException("Each field needs a destination local");
            }
            this.fields = fields.clone();
            this.locals = locals.clone();
            JSShape layout = PROPERTY_LAYOUT.shape(source);
            offsets = source.getClass() == JSObject.class && layout.isShared() ? findOffsets(layout) : null;
            shape = offsets == null ? null : layout;
        }

        private int[] findOffsets(JSShape shape) {
            int[] slots = new int[fields.length];
            for (int i = 0; i < fields.length; i++) {
                JSPropertyCache field = fields[i];
                if (!field.cacheable || field.operation != Operation.GET) {
                    return null;
                }
                int slot = shape.getPropertyOffset(field.key);
                if (slot < 0 || (shape.getFlagsAt(slot) & JSShape.ACCESSOR) != 0) {
                    return null;
                }
                slots[i] = slot;
            }
            return slots;
        }

        /** Return the number of initialized locals, stopping before any read that needs the interpreter. */
        public int initialize(JSContext context, JSObject source, JSValue[] values) {
            if (offsets != null && source.getClass() == JSObject.class && PROPERTY_LAYOUT.shape(source) == shape) {
                for (int i = 0; i < offsets.length; i++) {
                    JSValue value = PROPERTY_LAYOUT.read(source, offsets[i]);
                    if (value == null) {
                        return i;
                    }
                    values[locals[i]] = value;
                }
                return offsets.length;
            }
            for (int i = 0; i < fields.length; i++) {
                JSValue value = fields[i].get(context, source);
                if (value == null) {
                    return i;
                }
                values[locals[i]] = value;
            }
            return fields.length;
        }
    }

    /**
     * One receiver shape and where the property is for it.
     */
    private static final class Entry {
        /**
         * The prototypes from the receiver's to the holder, or to the end of the chain, held weakly; null for an own
         * property.
         */
        final WeakReference<JSObject>[] chain;
        final JSShape[] chainShapes;
        final int[] chainVersions;
        /** For an addition, the receiver's shape after it; null for a read or an assignment of an own property. */
        final JSShape newShape;
        final int offset;
        /** For a primitive receiver, the realm whose intrinsic prototype the chain starts at; otherwise null. */
        final JSContext realm;
        /** The receiver's shape; null for a primitive receiver. */
        final JSShape shape;
        /** The receiver's class, or the primitive value's class. */
        final Class<?> type;
        final int version;

        Entry(Class<?> type, JSShape shape, int version, JSObject[] chain, int chainLength, int offset,
                JSShape newShape, JSContext realm) {
            this.type = type;
            this.realm = realm;
            this.shape = shape;
            this.version = version;
            this.offset = offset;
            this.newShape = newShape;
            if (chain == null) {
                this.chain = null;
                this.chainShapes = null;
                this.chainVersions = null;
            } else {
                @SuppressWarnings("unchecked")
                WeakReference<JSObject>[] references = (WeakReference<JSObject>[]) new WeakReference<?>[chainLength];
                this.chain = references;
                this.chainShapes = new JSShape[chainLength];
                this.chainVersions = new int[chainLength];
                for (int i = 0; i < chainLength; i++) {
                    references[i] = new WeakReference<>(chain[i]);
                    this.chainShapes[i] = PROPERTY_LAYOUT.shape(chain[i]);
                    this.chainVersions[i] = PROPERTY_LAYOUT.shape(chain[i]).getVersion();
                }
            }
        }

        /**
         * Whether an addition's receiver still inherits nothing of the name: its prototype chain is the same objects,
         * with the same shapes, and still ends where it ended.
         *
         * @param receiver
         *            the receiver
         * @return true when the chain is unchanged
         */
        boolean isChainUnchanged(JSObject receiver) {
            JSObject end = chain.length == 0 ? receiver : validChainEnd(receiver);
            return end != null && PROPERTY_LAYOUT.prototype(end) == null;
        }

        /**
         * The last object of the entry's chain when the chain from {@code start} still consists of the same objects
         * with the same shapes; {@code start} itself when the entry has no chain.
         *
         * @param start
         *            the receiver, or null for a primitive receiver, whose chain starts at the entry's first prototype
         * @return the object at the end of the chain, or null when the chain has changed or one of its objects has been
         *         collected
         */
        JSObject validChainEnd(JSObject start) {
            WeakReference<JSObject>[] references = chain;
            if (references == null) {
                return start;
            }
            JSObject current = start;
            for (int i = 0; i < references.length; i++) {
                JSObject expected = references[i].get();
                // A collected prototype is on no live receiver's chain.
                if (expected == null || current != null && PROPERTY_LAYOUT.prototype(current) != expected) {
                    return null;
                }
                JSShape expectedShape = chainShapes[i];
                if (PROPERTY_LAYOUT.shape(expected) != expectedShape
                        || expectedShape.getVersion() != chainVersions[i]) {
                    return null;
                }
                current = expected;
            }
            return current;
        }
    }

    /**
     * The operation a cache serves: the instruction it belongs to.
     */
    public enum Operation {
        /** A property an object literal defines: {@code DEFINE_FIELD}. */
        DEFINE,
        /** A named property read: {@code GET_FIELD} and {@code GET_FIELD2}. */
        GET,
        /** A named property assignment: {@code PUT_FIELD}. */
        PUT
    }
}
