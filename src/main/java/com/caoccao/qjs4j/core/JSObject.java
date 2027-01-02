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

package com.caoccao.qjs4j.core;

import com.caoccao.qjs4j.compilation.lexer.JSKeyword;
import com.caoccao.qjs4j.core.collection.JSWeakEntryTable;
import com.caoccao.qjs4j.core.function.JSConstructorType;
import com.caoccao.qjs4j.core.interop.JavaObjectConverter;
import com.caoccao.qjs4j.core.module.JSModuleNamespace;
import com.caoccao.qjs4j.core.property.ElementStore;
import com.caoccao.qjs4j.core.property.EnumerableProperties;
import com.caoccao.qjs4j.core.property.JSPropertyCache;
import com.caoccao.qjs4j.core.property.JSShape;
import com.caoccao.qjs4j.core.property.ObjectLayout;
import com.caoccao.qjs4j.core.property.PropertyCopy;
import com.caoccao.qjs4j.core.property.PrototypeWalk;
import com.caoccao.qjs4j.exceptions.JSRangeErrorException;
import com.caoccao.qjs4j.exceptions.JSVirtualMachineException;
import com.caoccao.qjs4j.vm.function.InstancePlan;

import java.util.*;
import java.util.stream.Stream;

/**
 * Represents a JavaScript object. Based on QuickJS object implementation and its shapes.
 * <p>
 * Following QuickJS approach: - The {@link JSShape} holds the own property keys and their attributes, and objects built
 * the same way share it - Property values stored in parallel array indexed by offset, and the getter and setter of each
 * accessor property beside them - An object that deletes a property gets the shape of one built without it - An object
 * that reconfigures a property or keeps deleting them moves to a shape of its own, which property deletion compacts
 * when a threshold is reached - Sparse properties (numeric indices) stored separately
 */
public non-sealed class JSObject extends JSValue {
    /** {@link #objectFlags} bit: an Array exotic object, as QuickJS {@code class_id == JS_CLASS_ARRAY}. */
    static final byte ARRAY_OBJECT = 1;

    /** {@link #objectFlags} bit: the VM has already transferred the realm prototype onto this bytecode constant. */
    static final byte CONSTANT_PROTOTYPE_INITIALIZED = 1 << 1;
    /**
     * {@link #objectFlags} bit: every property is non-configurable and non-writable, and the object is not extensible.
     */
    static final byte FROZEN = 1 << 2;
    /** {@link #objectFlags} bit: the [[IsHTMLDDA]] internal slot (Annex B test262 host object). */
    static final byte HTML_DDA = 1 << 3;
    /** {@link #objectFlags} bit: an immutable prototype exotic object, whose [[SetPrototypeOf]] rejects any change. */
    static final byte IMMUTABLE_PROTOTYPE = 1 << 4;
    private static final int INITIAL_PROPERTY_VALUE_CAPACITY = 4;
    private static final JSPropertyKey LEGACY_ARGUMENTS_KEY = JSPropertyKey.fromString(JSKeyword.ARGUMENTS);
    private static final JSPropertyKey LEGACY_CALLER_KEY = JSPropertyKey.fromString("caller");
    /**
     * Maximum number of prototype links a chain walk will follow.
     * <p>
     * The walks are recursive so that a {@link JSProxy} anywhere in the chain still gets its traps invoked, which means
     * this bound is only meaningful if the Java stack can hold that many frames. It cannot hold 10,000: measured
     * against this engine, a plain property read overflows at ~8,000 frames on the default stack and at ~2,000 on a 512
     * KB stack, so a bound of 10,000 would never be the binding limit and a deep chain would die with a
     * {@code StackOverflowError} instead. 1,000 is comfortably reachable on a 512 KB stack and is far beyond any real
     * prototype chain.
     */
    private static final int MAX_PROTOTYPE_DEPTH = 1000;
    /** The longest source text of a function that an error message has in full. */
    private static final int MAX_SOURCE_LENGTH_IN_ERROR = 128;
    public static final String NAME = "Object";
    private static final int[] NO_INDICES = new int[0];
    /** {@link #objectFlags} bit: [[Extensible]] is false. */
    static final byte NOT_EXTENSIBLE = 1 << 5;
    /** @hidden The property caches use this accessor without exposing writable slots to callers. */
    public static final ObjectLayout PROPERTY_LAYOUT = new ObjectLayout() {
        @Override
        protected void add(JSObject object, JSPropertyKey key, JSValue value) {
            object.addOwnDataProperty(key, value, JSShape.DEFAULT_DATA);
        }

        @Override
        protected void add(JSObject object, JSShape shape, JSValue value) {
            object.addOwnDataProperty(shape, value);
        }

        @Override
        protected void copyElements(JSObject object, JSObject source) {
            if (source.storedElements != null) {
                object.copyElements(source.storedElements);
            }
        }

        @Override
        protected JSObject create(JSContext context, JSObject prototype, JSShape shape, JSValue[] values) {
            return new JSObject(context, prototype, shape, values);
        }

        @Override
        protected boolean extensible(JSObject object) {
            return (object.objectFlags & NOT_EXTENSIBLE) == 0;
        }

        @Override
        protected boolean frozen(JSObject object) {
            return (object.objectFlags & FROZEN) != 0;
        }

        @Override
        protected JSObject getter(JSObject object, int offset) {
            return object.getterAt(offset);
        }

        @Override
        public JSShape namedShape(JSObject object) {
            return object.getNamedShape();
        }

        @Override
        protected int offset(JSObject object, JSPropertyKey key) {
            return object.getOwnPropertyOffset(key);
        }

        @Override
        protected boolean ordinary(JSObject object) {
            return object.hasOrdinaryNamedProperties();
        }

        @Override
        protected boolean ordinary(JSObject object, JSPropertyKey key) {
            return object.hasOrdinaryNamedProperties()
                    || object instanceof JSTypedArray array && array.hasOrdinaryProperty(key);
        }

        @Override
        public JSShape plainShape(JSObject object) {
            return object.getPlainShape();
        }

        @Override
        protected JSObject prototype(JSObject object) {
            return object.prototype;
        }

        @Override
        public JSValue read(JSObject object, int offset) {
            return object.propertyValues[offset];
        }

        @Override
        protected JSShape shape(JSObject object) {
            return object.shape;
        }

        @Override
        protected JSValue[] values(JSObject object) {
            return object.propertyValues;
        }

        @Override
        protected void watch(JSObject object) {
            object.shape = object.shape.watch();
        }

        @Override
        protected void write(JSObject object, int offset, JSValue value) {
            object.propertyValues[offset] = value;
        }
    };
    /** {@link #objectFlags} bit: every property is non-configurable and the object is not extensible. */
    static final byte SEALED = 1 << 6;
    /**
     * The getter and setter of each accessor property, at twice its offset and the slot after; null until the object
     * has an accessor property. A shape holds only each property's attributes, so the functions live in the object, as
     * the values of data properties do.
     */
    private JSObject[] accessorFunctions;
    protected JSConstructorType constructorType; // Internal slot for [[Constructor]] type (not accessible from JS)
    protected final JSContext context;
    /**
     * The object's one-bit states, as in QuickJS's {@code JSObject} bit fields: {@link #ARRAY_OBJECT},
     * {@link #CONSTANT_PROTOTYPE_INITIALIZED}, {@link #FROZEN}, {@link #HTML_DDA}, {@link #IMMUTABLE_PROTOTYPE},
     * {@link #NOT_EXTENSIBLE} and {@link #SEALED}. Every bit is clear on a new object.
     */
    byte objectFlags;
    protected JSValue[] propertyValues;
    protected JSObject prototype;
    /** The slots few objects use; null until one of them is set. */
    private RareSlots rareSlots;
    protected JSShape shape;
    /**
     * The properties with an array index as their key and default attributes, or null when there are none. A plain
     * object and an {@code arguments} object keep them here, and an array those that are not in its dense storage. In
     * any other object, and with other attributes, they are in the shape. No index is in both. Freezing or sealing a
     * plain object or an array leaves the elements here. The flags of the object tell their attributes then.
     * <p>
     * Nearly every object leaves the field null. Its place is behind the fields that a new object fills.
     */
    ElementStore storedElements;

    /**
     * Create an empty object with no prototype. It starts with its realm's empty shape.
     */
    public JSObject(JSContext context) {
        this.context = Objects.requireNonNull(context, "context");
        this.shape = context.getRootShape();
        this.propertyValues = JSValue.NO_ARGS;
        this.prototype = null;
    }

    /**
     * Create an object with a specific prototype.
     */
    public JSObject(JSContext context, JSObject prototype) {
        this(context);
        this.prototype = prototype;
    }

    /** Create an object with its first own properties, whose values it takes over. */
    JSObject(JSContext context, JSObject prototype, JSShape shape, JSValue[] propertyValues) {
        this.context = context;
        this.prototype = prototype;
        this.shape = shape;
        this.propertyValues = propertyValues;
    }

    /**
     * Whether a store of an element into a plain object only adds it or replaces its value. Storing another element,
     * there or in another object, does not change that.
     *
     * @param index
     *            the index, which must not be negative
     */
    public final boolean acceptsElement(int index) {
        return isPlain() && (storedElements != null && (objectFlags & FROZEN) == 0 && storedElements.contains(index)
                || (objectFlags & NOT_EXTENSIBLE) == 0 && !shape.hasIndexProperties() && !inheritsElements());
    }

    /**
     * Add an own data property the object does not have, with the given attribute flags, without the checks of
     * {@code [[DefineOwnProperty]]}: the caller has established that the key is absent, is not an array index and that
     * the object is extensible.
     *
     * @param key
     *            the property key
     * @param value
     *            the value
     * @param flags
     *            the attribute flags, which do not include {@link JSShape#ACCESSOR}
     */
    final void addOwnDataProperty(JSPropertyKey key, JSValue value, int flags) {
        shape = shape.addProperty(key, flags);
        int newOffset = shape.getPropertyCount() - 1;
        ensurePropertyValueCapacity(newOffset + 1);
        propertyValues[newOffset] = value;
    }

    /**
     * Move to the shape that adding a data property to this object's shape leads to, and store the property's value: an
     * addition a {@link JSPropertyCache} has seen before, which needs no lookup.
     *
     * @param newShape
     *            the shape, a child of this object's shared shape whose last property is the one added
     * @param value
     *            the value
     */
    void addOwnDataProperty(JSShape newShape, JSValue value) {
        int newOffset = newShape.getPropertyCount() - 1;
        ensurePropertyValueCapacity(newOffset + 1);
        shape = newShape;
        propertyValues[newOffset] = value;
    }

    /**
     * Call the getter of an accessor property for a read. The getter runs in its own realm, and its error is left
     * pending in the context of the code that reads the property, where that code looks for it, whichever realms the
     * object, the receiver and the getter belong to: the realm whose code is running, or, when no code is, the
     * receiver's.
     *
     * @param getter
     *            the getter, a function or a proxy of one
     * @param receiver
     *            the receiver, the getter's {@code this}
     * @return the getter's result; with the getter's error pending, the error or undefined
     */
    private JSValue callGetter(JSObject getter, JSValue receiver) {
        JSContext readerContext = context.getRuntime().getCurrentExecutingContext();
        if (readerContext == null) {
            readerContext = receiver instanceof JSObject receiverObject && receiverObject.context != null
                    ? receiverObject.context
                    : context;
        }
        try {
            if (getter instanceof JSBytecodeFunction function && receiver instanceof JSObject object) {
                JSValue value = readerContext.getVirtualMachine().tryFieldGetter(function, object);
                if (value != null) {
                    return value;
                }
            }
            JSValue result = getter instanceof JSFunction function
                    ? function.call(readerContext, receiver)
                    : JSCall.call(readerContext, getter, receiver);
            if (readerContext.hasPendingException()) {
                return result != null ? result : readerContext.getPendingException();
            }
            return result;
        } catch (JSVirtualMachineException e) {
            // A bytecode getter's uncaught error leaves its activation as a Java exception.
            JSValue exception = e.getJsError() != null
                    ? e.getJsError()
                    : e.getJsValue() != null ? e.getJsValue() : readerContext.throwError(e.getMessage());
            readerContext.setPendingException(exception);
            return JSUndefined.INSTANCE;
        }
    }

    private boolean callSetter(JSPropertyKey key, JSObject receiver, JSObject setter, JSValue value,
            boolean throwOnFailure) {
        if (setter == null) {
            return failSetWithoutSetter(key, throwOnFailure);
        }
        if (isIgnoredLegacyFunctionPropertyWrite(key, receiver, setter)) {
            return true;
        }
        // A pre-existing pending exception does not imply that this setter failed.
        JSValue before = context.getPendingException();
        JSCall.call(context, setter, receiver, value);
        JSValue after = context.getPendingException();
        return after == null || after == before;
    }

    private void clearAccessorFunctionsAt(int offset) {
        if (accessorFunctions != null && offset * 2 + 1 < accessorFunctions.length) {
            accessorFunctions[offset * 2] = null;
            accessorFunctions[offset * 2 + 1] = null;
        }
    }

    /**
     * Compact properties by removing deleted properties. Following QuickJS compact_properties() logic.
     */
    protected void compactProperties() {
        if (shape.getDeletedPropertyCount() == 0) {
            return; // Nothing to compact
        }

        // Move the values before compacting the shape, whose key of a deleted property is null.
        int propertyCount = shape.getPropertyCount();
        int kept = 0;
        for (int i = 0; i < propertyCount; i++) {
            if (shape.getPropertyKeyAt(i) != null) {
                propertyValues[kept] = propertyValues[i];
                if (accessorFunctions != null) {
                    moveAccessorFunctions(i, kept);
                }
                kept++;
            }
        }
        // Now compact the shape to match. Only an owned shape has deleted properties.
        shape.compact();
        // Adding properties after deleting some is common, so keep the space unless most of it is unused.
        if (JSShape.isOversized(propertyValues.length, kept)) {
            propertyValues = Arrays.copyOf(propertyValues, 2 * kept);
        } else {
            Arrays.fill(propertyValues, kept, propertyCount, null);
        }
        for (int i = kept; i < propertyCount; i++) {
            clearAccessorFunctionsAt(i);
        }
    }

    /** Add the elements of another object, whose indices are not in the shape. */
    final void copyElements(ElementStore source) {
        ElementStore own = storedElements;
        if (own == null) {
            storedElements = source.copy();
            return;
        }
        for (int index : source.getIndices()) {
            own.put(index, source.get(index));
        }
    }

    /**
     * Copy consecutive elements of an object that is no array, if it has all of them and that runs no script.
     *
     * @return null when the elements have to be read one by one
     */
    public final JSValue[] copyElements(long start, long count) {
        if (this instanceof JSArray || !storesElements() || start + count > Integer.MAX_VALUE
                || count > (storedElements == null ? 0 : storedElements.getSize())) {
            return null;
        }
        JSValue[] values = new JSValue[(int) count];
        for (int i = 0; i < values.length; i++) {
            int index = (int) start + i;
            if (!storedElements.contains(index)) {
                return null;
            }
            values[i] = findElement(index);
        }
        return values;
    }

    private boolean copyNamedProperties(JSObject source, JSShape excluded, boolean assigns) {
        if (!source.shape.isShared() && shape.getPropertyCount() == 0
                && source.shape.getPropertyCount() > JSShape.MAX_SHARED_PROPERTY_COUNT) {
            EnumerableProperties properties = source.shape.getEnumerableProperties();
            int[] copied = properties.findCopied(excluded, assigns, prototype);
            if (copied != null) {
                propertyValues = properties.select(copied, source.propertyValues);
                shape = properties.select(copied);
                return true;
            }
        }
        PropertyCopy copy = source.shape.findCopy(shape, excluded, assigns, prototype);
        if (copy == null) {
            return !assigns && defineProperties(source, excluded);
        }
        JSShape next = copy.shape();
        if (copy.isWhole()) {
            propertyValues = Arrays.copyOf(source.propertyValues, next.getPropertyCount());
        } else {
            ensurePropertyValueCapacity(next.getPropertyCount());
            copy.transfer(source.propertyValues, propertyValues);
        }
        shape = next;
        return true;
    }

    /**
     * Copy the enumerable properties of a plain object into this one, if neither object can run script. That takes one
     * step for all of them where the shapes tell the place of each value, and one for the elements.
     *
     * @param source
     *            the object to copy from
     * @param excluded
     *            a shape with the names to leave out, or null
     * @param assigns
     *            whether to assign the properties, as {@code Object.assign} does, rather than define them
     * @return false when the ordinary algorithm has to copy them
     */
    public final boolean copyProperties(JSObject source, JSShape excluded, boolean assigns) {
        if (!isPlain() || (objectFlags & NOT_EXTENSIBLE) != 0 || !source.isPlain() || shape.isWatched()) {
            return false;
        }
        ElementStore copied = source.storedElements;
        if (copied != null && (shape.hasIndexProperties() || excluded != null && excluded.hasIndexProperties()
                || assigns && inheritsElements()) || !copyNamedProperties(source, excluded, assigns)) {
            return false;
        }
        if (copied != null) {
            copyElements(copied);
        }
        return true;
    }

    /** CreateDataProperty defines an own, writable, enumerable and configurable data property. */
    public boolean createDataProperty(JSPropertyKey key, JSValue value) {
        return defineProperty(key, value, JSPropertyDescriptor.DataState.All);
    }

    /**
     * Define an element with default attributes.
     *
     * @return false, with nothing changed, when the index is a key of the shape or cannot be added
     */
    public final boolean defineElement(int index, JSValue value) {
        if (storedElements != null && (objectFlags & SEALED) == 0 && storedElements.contains(index)) {
            storedElements.put(index, value);
            return true;
        }
        if ((objectFlags & NOT_EXTENSIBLE) != 0 || !storesElements()
                || shape.hasIndexProperties() && getOwnPropertyOffset(JSPropertyKey.fromIndex(index)) >= 0) {
            return false;
        }
        putElement(index, value);
        return true;
    }

    /**
     * Define a property whose key can be an index. An element that gets other attributes leaves the elements.
     *
     * @return what remains to be defined in the shape, or null if the property is an element now
     */
    private JSPropertyDescriptor defineElement(JSPropertyKey key, JSPropertyDescriptor descriptor) {
        int index = key.toIndex();
        if (index < 0) {
            return descriptor;
        }
        JSValue element = storedElements == null ? null : storedElements.get(index);
        JSPropertyDescriptor complete = descriptor;
        if (element != null) {
            // The fields that the descriptor has replace those of the element, the others stay.
            complete = describeElement(element);
            complete.mergeFrom(descriptor);
        }
        if (isElement(complete) && (element != null || storesElements() && getOwnPropertyOffset(key) < 0)) {
            putElement(index, complete.getValue());
            return null;
        }
        if (element != null) {
            removeElement(index);
        }
        return complete;
    }

    /**
     * Add a private field, method or accessor to this object, or the missing half of a private accessor. Private
     * elements are not properties: an object that is not extensible gets them too, and neither a proxy's traps nor the
     * {@code [[DefineOwnProperty]]} of an exotic object sees them.
     */
    public void definePrivatePropertyDirect(JSPropertyKey key, JSPropertyDescriptor descriptor) {
        definePropertyInternal(key, descriptor);
    }

    /**
     * Define the enumerable properties of a plain object as data properties of this one, one after the other.
     *
     * @return false when that can run script or fail
     */
    private boolean defineProperties(JSObject source, JSShape excluded) {
        EnumerableProperties properties = source.shape.getEnumerableProperties();
        if (properties.hasAccessors() || excluded != null && excluded.hasIndexProperties()) {
            return false;
        }
        JSPropertyKey[] keys = properties.getKeys();
        int[] offsets = properties.getOffsets();
        for (int i = 0; i < keys.length; i++) {
            JSValue value = source.propertyValues[offsets[i]];
            if ((excluded == null || !excluded.hasProperty(keys[i])) && !defineProperty(keys[i],
                    value != null ? value : JSUndefined.INSTANCE, JSPropertyDescriptor.DataState.All)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Define an accessor property with a getter and a setter.
     */
    public boolean defineProperty(JSPropertyKey key, JSObject getter, JSObject setter,
            JSPropertyDescriptor.AccessorState state) {
        return defineProperty(key, JSPropertyDescriptor.accessorDescriptor(getter, setter, state));
    }

    /**
     * Define an accessor property with a getter and no setter.
     */
    public boolean defineProperty(JSPropertyKey key, JSObject getter, JSPropertyDescriptor.AccessorState state) {
        return defineProperty(key, JSPropertyDescriptor.accessorDescriptor(getter, null, state));
    }

    /**
     * [[DefineOwnProperty]] per ES spec. Returns true if the property was successfully defined, false if the object is
     * not extensible and the property does not already exist.
     */
    public boolean defineProperty(JSPropertyKey key, JSPropertyDescriptor descriptor) {
        if ((objectFlags & NOT_EXTENSIBLE) != 0 && !hasOwnProperty(key)) {
            return false;
        }

        // ValidateAndApplyPropertyDescriptor: check current property constraints.
        // Raw: `current` is only read for validation below and never escapes this method.
        JSPropertyDescriptor current = getOwnPropertyDescriptorRaw(key);
        if (current != null && !current.isConfigurable()) {
            // Step 4a: Cannot make non-configurable property configurable
            if (descriptor.hasConfigurable() && descriptor.isConfigurable()) {
                return false;
            }
            // Step 4b: Cannot change enumerable of non-configurable property
            if (descriptor.hasEnumerable() && descriptor.isEnumerable() != current.isEnumerable()) {
                return false;
            }
            // Step 6: Cannot convert between data and accessor if non-configurable
            boolean descriptorIsAccessor = descriptor.isAccessorDescriptor();
            boolean currentIsAccessor = current.isAccessorDescriptor();
            if (descriptorIsAccessor != currentIsAccessor) {
                // Trying to change property type on non-configurable property
                if (descriptor.hasValue() || descriptor.hasWritable() || descriptor.hasGetter()
                        || descriptor.hasSetter()) {
                    return false;
                }
            }
            // Step 7a: Data property specific checks when non-configurable
            if (!currentIsAccessor && !descriptorIsAccessor && !current.isWritable()) {
                // Cannot set writable to true when current is non-writable, non-configurable
                if (descriptor.hasWritable() && descriptor.isWritable()) {
                    return false;
                }
                // Cannot change value when non-writable, non-configurable
                if (descriptor.hasValue()) {
                    JSValue currentValue = current.getValue();
                    JSValue newValue = descriptor.getValue();
                    if (!sameValue(currentValue, newValue)) {
                        return false;
                    }
                }
            }
            // Step 7b (accessor): Cannot change getter/setter on non-configurable accessor
            if (currentIsAccessor && descriptorIsAccessor) {
                if (descriptor.hasGetter() && descriptor.getGetter() != current.getGetter()) {
                    return false;
                }
                if (descriptor.hasSetter() && descriptor.getSetter() != current.getSetter()) {
                    return false;
                }
            }
        }

        // ValidateAndApplyPropertyDescriptor step 9: "For each field of Desc that
        // is present, set the corresponding attribute of the property named P of
        // object O to the value of the field." Absent fields keep their current
        // values. Build a merged descriptor so defineProperty receives the full
        // picture (current attributes + overrides from descriptor).
        if (current != null) {
            JSPropertyDescriptor merged = new JSPropertyDescriptor();
            merged.mergeFrom(current);
            merged.mergeFrom(descriptor);
            definePropertyInternal(key, merged);
        } else {
            // New property: apply default attribute values per ES2024 10.1.6.3 step 5.
            // "If IsGenericDescriptor(Desc) or IsDataDescriptor(Desc), create an own data
            // property [...] with default attribute values."
            // "Else, Desc must be an accessor Property Descriptor so, create an own accessor
            // property [...] with default attribute values."
            JSPropertyDescriptor completed = new JSPropertyDescriptor();
            completed.mergeFrom(descriptor);
            if (completed.isAccessorDescriptor()) {
                completed.completeAsAccessor();
            } else {
                completed.completeAsData();
            }
            definePropertyInternal(key, completed);
        }
        return true;
    }

    /**
     * [[DefineOwnProperty]] for a data descriptor. Equivalent to defineProperty(key,
     * JSPropertyDescriptor.dataDescriptor(value, state)). A plain object needs no descriptor for a property like those
     * of an object literal that it does not have yet, or has with the same attributes.
     */
    public boolean defineProperty(JSPropertyKey key, JSValue value, JSPropertyDescriptor.DataState state) {
        if (state == JSPropertyDescriptor.DataState.All && getClass() == JSObject.class && value != null) {
            long index = key.toArrayIndex();
            if (index >= 0) {
                return index <= Integer.MAX_VALUE && defineElement((int) index, value)
                        || defineProperty(key, JSPropertyDescriptor.dataDescriptor(value, state));
            }
            boolean extensible = (objectFlags & NOT_EXTENSIBLE) == 0;
            JSShape next = extensible ? shape.findTransition(key, JSShape.DEFAULT_DATA) : null;
            if (next != null) {
                addOwnDataProperty(next, value);
                return true;
            }
            int offset = getOwnPropertyOffset(key);
            if (offset >= 0 && shape.getFlagsAt(offset) == JSShape.DEFAULT_DATA) {
                propertyValues[offset] = value;
                shape.onValueReplaced();
                return true;
            }
            if (offset < 0 && extensible) {
                addOwnDataProperty(key, value, JSShape.DEFAULT_DATA);
                return true;
            }
        }
        return defineProperty(key, JSPropertyDescriptor.dataDescriptor(value, state));
    }

    /**
     * Define a new property with a descriptor. This is the internal method that always succeeds (used by freeze, seal,
     * etc.).
     */
    protected void definePropertyInternal(JSPropertyKey key, JSPropertyDescriptor descriptor) {
        // Other objects have an index in the shape, too. They do without a call.
        if (storedElements != null || getClass() == JSObject.class || this instanceof JSArguments) {
            descriptor = defineElement(key, descriptor);
            if (descriptor == null) {
                return;
            }
        }

        // Use getOwnPropertyOffset to handle integer/string key equivalence (e.g., 0 vs "0")
        int existingOffset = getOwnPropertyOffset(key);
        if (existingOffset >= 0) {
            // Property exists: the fields the descriptor has replace the property's, the others stay.
            JSPropertyDescriptor merged = descriptorAt(existingOffset);
            merged.mergeFrom(descriptor);
            storeAt(existingOffset, merged);
            return;
        }

        int flags = JSShape.flagsOf(descriptor);
        shape = shape.addProperty(key, flags);
        int newOffset = shape.getPropertyCount() - 1;
        ensurePropertyValueCapacity(newOffset + 1);
        if ((flags & JSShape.ACCESSOR) != 0) {
            propertyValues[newOffset] = JSUndefined.INSTANCE;
            setAccessorFunctionsAt(newOffset, descriptor.getGetter(), descriptor.getSetter());
        } else {
            propertyValues[newOffset] = descriptor.hasValue() ? descriptor.getValue() : JSUndefined.INSTANCE;
        }
    }

    /**
     * The {@code delete} operator: {@code [[Delete]]} followed by the strict-mode failure throw.
     * <p>
     * Only the operator throws. Specification algorithms that call {@code [[Delete]]} internally —
     * {@code InternalizeJSONProperty} is one — must not inherit the ambient strict mode, so they call
     * {@link #delete(JSPropertyKey, boolean)} with {@code false} instead. Reading {@code context.isStrictMode()} inside
     * {@code [[Delete]]} made every internal deletion behave as though the calling script had written {@code delete}.
     *
     * @param key
     *            the property key
     * @return true when the property is gone afterwards
     */
    public boolean delete(JSPropertyKey key) {
        return delete(key, context.getRunningContext().isStrictMode());
    }

    /**
     * {@code [[Delete]]}, optionally raising the {@code delete} operator's {@code TypeError}.
     *
     * @param key
     *            the property key
     * @param throwOnFailure
     *            true to throw a {@code TypeError} when the property cannot be deleted
     * @return true when the property is gone afterwards
     */
    public boolean delete(JSPropertyKey key, boolean throwOnFailure) {
        int index = storedElements == null ? -1 : key.toIndex();
        if (index >= 0 && storedElements.contains(index)) {
            if ((objectFlags & (SEALED | FROZEN)) != 0) {
                return failDelete(key, throwOnFailure);
            }
            removeElement(index);
            return true;
        }

        // Find property in shape and check if it exists
        JSPropertyKey shapeKey = getOwnShapeKey(key);
        if (shapeKey == null) {
            return true; // Property doesn't exist, deletion successful
        }

        // Cannot delete an existing own property from sealed or frozen objects.
        if ((objectFlags & (SEALED | FROZEN)) != 0) {
            return failDelete(key, throwOnFailure);
        }

        int offset = shape.getPropertyOffset(shapeKey);

        // Check if property is configurable before removing
        if ((shape.getFlagsAt(offset) & JSShape.CONFIGURABLE) == 0) {
            return failDelete(key, throwOnFailure);
        }

        removeShapePropertyAt(offset);
        return true;
    }

    /**
     * Delete a property. Returns true if deletion was successful. Following QuickJS delete_property() logic.
     */
    public boolean delete(String propertyName) {
        return delete(JSPropertyKey.fromString(propertyName));
    }

    /**
     * The {@code delete} operator can search the shape of a plain object by string or symbol directly, as
     * {@link #getComputedProperty} does, and its elements by a number. A deletion that fails and every other object
     * need the general algorithm.
     */
    public final boolean deleteComputedProperty(JSContext caller, JSValue key) {
        if (getClass() != JSObject.class || (objectFlags & (SEALED | FROZEN)) != 0) {
            return delete(JSPropertyKey.fromValue(caller, key));
        }
        if (key instanceof JSString || key instanceof JSSymbol) {
            // Avoid caching missing keys in the shared empty shape.
            int offset = shape.getPropertyCount() == 0
                    ? -1
                    : shape.getPropertyOffsetByRawKey(key instanceof JSString string ? string.value() : key);
            if (offset >= 0 ? (shape.getFlagsAt(offset) & JSShape.CONFIGURABLE) != 0 : !mayBeIndex(key)) {
                if (offset >= 0) {
                    removeShapePropertyAt(offset);
                }
                return true;
            }
        } else if (storedElements != null) {
            int index = JSPropertyKey.toIndex(key);
            if (index >= 0 && storedElements.contains(index)) {
                removeElement(index);
                return true;
            }
        }
        return delete(JSPropertyKey.fromValue(caller, key));
    }

    /** The descriptor of an element with this value. The attributes depend on the flags of the object. */
    final JSPropertyDescriptor describeElement(JSValue value) {
        JSPropertyDescriptor descriptor = JSPropertyDescriptor.defaultData(value);
        if ((objectFlags & (SEALED | FROZEN)) != 0) {
            descriptor.setConfigurable(false);
            descriptor.setWritable((objectFlags & FROZEN) == 0);
        }
        return descriptor;
    }

    /**
     * The descriptor of the own property at an offset, made from its attributes in the shape and its value or functions
     * in this object.
     *
     * @param offset
     *            the offset of a live property
     * @return a complete descriptor the caller owns
     */
    private JSPropertyDescriptor descriptorAt(int offset) {
        int flags = shape.getFlagsAt(offset);
        JSPropertyDescriptor descriptor = new JSPropertyDescriptor();
        if ((flags & JSShape.ACCESSOR) != 0) {
            descriptor.setGetter(getterAt(offset));
            descriptor.setSetter(setterAt(offset));
        } else {
            JSValue value = propertyValues[offset];
            descriptor.setValue(value != null ? value : JSUndefined.INSTANCE);
            descriptor.setWritable((flags & JSShape.WRITABLE) != 0);
        }
        descriptor.setEnumerable((flags & JSShape.ENUMERABLE) != 0);
        descriptor.setConfigurable((flags & JSShape.CONFIGURABLE) != 0);
        return descriptor;
    }

    private void ensurePropertyValueCapacity(int requiredCapacity) {
        if (propertyValues.length >= requiredCapacity) {
            return;
        }
        // An array starts with room for its length alone, so its first named property gets the usual capacity.
        int newCapacity = Math.max(propertyValues.length, INITIAL_PROPERTY_VALUE_CAPACITY);
        while (newCapacity < requiredCapacity) {
            newCapacity <<= 1;
        }
        propertyValues = Arrays.copyOf(propertyValues, newCapacity);
    }

    /**
     * Get own enumerable property keys.
     */
    public JSPropertyKey[] enumerableKeys() {
        return getOrderedOwnKeys(true).toArray(new JSPropertyKey[0]);
    }

    /** The values of the own enumerable properties of a plain object if all of them are numbers in its elements. */
    public final double[] enumerableNumbersFastPath() {
        EnumerableProperties properties = storedElements == null ? null : findEnumerableProperties();
        return properties != null && properties.getNameCount() == 0 ? storedElements.toNumbers() : null;
    }

    /**
     * Fast path for {@code Object.entries}: the name and the value of each own enumerable string property, one after
     * the other. Returns null when reading them can run script, or when the object is not a plain one.
     */
    public final JSValue[] enumerableStringEntriesFastPath() {
        EnumerableProperties properties = findEnumerableProperties();
        if (properties == null || properties.hasAccessors()) {
            return null;
        }
        JSValue[] names = properties.getNames();
        int[] offsets = properties.getOffsets();
        int count = storedElements == null ? 0 : storedElements.getSize();
        JSValue[] entries = new JSValue[2 * (count + names.length)];
        if (count > 0) {
            storedElements.copyEntries(entries);
            count *= 2;
        }
        for (int i = 0; i < names.length; i++) {
            JSValue value = propertyValues[offsets[i]];
            entries[count++] = names[i];
            entries[count++] = value != null ? value : JSUndefined.INSTANCE;
        }
        return entries;
    }

    /**
     * Fast path for own enumerable string property names as JS strings. Returns null when generic lookup is required.
     */
    public JSValue[] enumerableStringKeyValuesFastPath() {
        EnumerableProperties properties = findEnumerableProperties();
        return properties == null ? null : listNames(properties);
    }

    /**
     * Fast path for own enumerable string property values. Returns null when generic property ordering or accessor
     * semantics are required.
     */
    public JSValue[] enumerableStringPropertyValuesFastPath() {
        EnumerableProperties properties = findEnumerableProperties();
        if (properties == null || properties.hasAccessors()) {
            return null;
        }
        int[] offsets = properties.getOffsets();
        int count = storedElements == null ? 0 : storedElements.getSize();
        JSValue[] values = new JSValue[count + properties.getNameCount()];
        if (count > 0) {
            storedElements.copyValues(values);
        }
        for (int i = count; i < values.length; i++) {
            JSValue value = propertyValues[offsets[i - count]];
            values[i] = value != null ? value : JSUndefined.INSTANCE;
        }
        return values;
    }

    /**
     * Java equality on an ECMAScript object is identity, and is {@code final} so it stays that way.
     * <p>
     * An override over guest-visible state, such as a {@link JSError}'s {@code name} and {@code message}, would
     * silently give every Java collection in the engine that holds objects — weak collections, prototype-walk guards,
     * the {@code for}-{@code in} visited set, the VM's exhausted-iterator set — value semantics for that one subclass,
     * so two distinct errors with the same message would become one entry, and computing a hash would run whatever
     * accessor a script had installed on {@code message}. Sealing the contract here means no subclass can introduce
     * that by accident: an override is a compile error rather than a behaviour change.
     *
     * @param other
     *            the object to compare with
     * @return true only when {@code other} is this same object
     */
    @Override
    public final boolean equals(Object other) {
        return this == other;
    }

    /**
     * Fail an assignment that would add a property to an object that is not extensible, with V8's wording.
     *
     * @return false
     */
    private boolean failAddProperty(JSPropertyKey key, boolean throwOnFailure) {
        JSContext running = context.getRunningContext();
        if (throwOnFailure && running.isStrictMode()) {
            running.throwTypeError("Cannot add property " + key.toPropertyString() + ", object is not extensible");
        }
        return false;
    }

    /**
     * Fail an assignment whose receiver, this object, refuses to define the property.
     *
     * @return false
     */
    private boolean failDefine(JSPropertyKey key, boolean throwOnFailure) {
        JSContext running = context.getRunningContext();
        if (!throwOnFailure || !running.isStrictMode() || running.hasPendingException()) {
            return false;
        }
        if (this instanceof JSArray && key.toArrayIndex() >= 0) {
            // An extensible array only refuses an element that would change a read-only length.
            return failSet(JSPropertyKey.LENGTH, true);
        }
        throwDefinePropertyFailure(running, key);
        return false;
    }

    /** Report that a property cannot be deleted. */
    final boolean failDelete(JSPropertyKey key, boolean throwOnFailure) {
        if (throwOnFailure) {
            context.getRunningContext().throwTypeError(
                    "Cannot delete property '" + key.toPropertyString() + "' of " + getObjectDescriptionForError(true));
        }
        return false;
    }

    private boolean failSet(JSPropertyKey key, boolean throwOnFailure) {
        JSContext running = context.getRunningContext();
        if (throwOnFailure && running.isStrictMode()) {
            running.throwTypeError("Cannot assign to read only property '" + key.toPropertyString() + "' of "
                    + getObjectDescriptionForError(false));
        }
        return false;
    }

    /**
     * Fail an assignment to an accessor property that has no setter, with V8's wording, which names the missing setter
     * rather than reporting a write to a read-only property. It names this object, which has the property.
     *
     * @param key
     *            the property key
     * @param throwOnFailure
     *            true to throw in strict mode
     * @return false
     */
    private boolean failSetWithoutSetter(JSPropertyKey key, boolean throwOnFailure) {
        JSContext running = context.getRunningContext();
        if (throwOnFailure && running.isStrictMode()) {
            running.throwTypeError("Cannot set property " + key.toPropertyString() + " of "
                    + getObjectDescriptionForError(true) + " which has only a getter");
        }
        return false;
    }

    /**
     * A computed read that finds an own data property on a plain object by its string or symbol key. It runs no script
     * and has no visible effect, so a caller can repeat it.
     *
     * @param key
     *            the property key
     * @return the value, or null when an ordinary read must run
     */
    public final JSValue findComputedData(JSValue key) {
        if (getClass() != JSObject.class || rareSlots != null || storedElements == null && shape.hasIndexProperties()) {
            return null;
        }
        if (shape.getPropertyCount() != 0 && (key instanceof JSString || key instanceof JSSymbol)) {
            int offset = shape.getPropertyOffsetByRawKey(key instanceof JSString string ? string.value() : key);
            if (offset >= 0) {
                return (shape.getFlagsAt(offset) & JSShape.ACCESSOR) == 0 ? propertyValues[offset] : null;
            }
        }
        // Only a key that is not in the shape can be an index.
        return storedElements == null ? null : getOwnElement(JSPropertyKey.toIndex(key));
    }

    /**
     * Read a data property along the prototype chain for diagnostics, guaranteeing that no script runs.
     * <p>
     * Error objects keep {@code name} on their prototype, so a diagnostic reader has to walk. The walk stops at a
     * {@link JSProxy} — its properties are only reachable by running a trap — and is bounded so a cyclic chain
     * installed through the raw {@link #setPrototype(JSObject)} API cannot hang exception reporting.
     *
     * @param key
     *            the property key
     * @return the value, or {@code null} when it is absent, is an accessor, or the walk met a Proxy
     * @see #getOwnDataPropertyForDiagnostics(JSPropertyKey)
     */
    public final JSValue findDataPropertyForDiagnostics(JSPropertyKey key) {
        JSObject current = this;
        for (int depth = 0; current != null && depth < MAX_PROTOTYPE_DEPTH; depth++) {
            if (current instanceof JSProxy) {
                return null;
            }
            JSPropertyDescriptor descriptor = current.readOwnPropertyFromStorage(key);
            if (descriptor != null) {
                return descriptor.isDataDescriptor() ? descriptor.getValue() : null;
            }
            current = current.prototype;
        }
        return null;
    }

    /**
     * What an ordinary read of an element gives, if that is certain without running script. A hole reads as undefined
     * then, because nothing that the object inherits from has any elements. V8 has a protector for that.
     *
     * @param index
     *            the index, which must not be negative
     * @return null when an ordinary read has to find out
     */
    public final JSValue findElement(int index) {
        if (this instanceof JSArray array) {
            JSValue element = array.getDenseElement(index);
            return element != null ? element : array.getMissingElement(index);
        }
        if (!storesElements()) {
            return null;
        }
        JSValue element = this instanceof JSArguments arguments ? arguments.getParameterValue(index) : null;
        if (element == null && storedElements != null) {
            element = storedElements.get(index);
        }
        return element != null ? element : lacksElement() ? JSUndefined.INSTANCE : null;
    }

    /**
     * The own enumerable properties of a plain object that come after its elements, or null if an index in the shape
     * can come between them.
     */
    public final EnumerableProperties findEnumerableProperties() {
        return isPlain() && (storedElements == null || !shape.hasIndexProperties())
                ? shape.getEnumerableProperties()
                : null;
    }

    /**
     * Freeze this object: SetIntegrityLevel(O, frozen) ES2024 7.3.16, exactly what {@code Object.freeze} does.
     * <p>
     * Setting the object's flags alone would leave every property descriptor writable and configurable, so an object
     * frozen from Java would be in a state no script can produce: assignment failing, {@code Object.defineProperty}
     * succeeding, and {@code Object.isFrozen} saying no.
     *
     * @return true when the object is frozen; false with a pending {@code TypeError}, or with the exception a proxy
     *         trap threw
     */
    public boolean freeze() {
        return setIntegrityLevel(context, true);
    }

    /**
     * Get a property value by integer index.
     */
    public JSValue get(int index) {
        if (index < 0) {
            return get(String.valueOf(index));
        }
        return get(JSPropertyKey.fromIndex(index));
    }

    /**
     * Get a property value by property key.
     */
    public JSValue get(JSPropertyKey key) {
        return getWithReceiver(key, this, 0);
    }

    /**
     * Get a property with an explicit receiver for getter invocation. The receiver is used as 'this' when calling
     * property getters, allowing primitive receivers in strict mode.
     */
    public JSValue get(JSPropertyKey key, JSValue receiver) {
        return getWithReceiver(key, receiver, 0);
    }

    /**
     * Get a property value by string name.
     */
    public JSValue get(String propertyName) {
        return get(JSPropertyKey.fromString(propertyName));
    }

    /**
     * The tag this object would carry in {@code Object.prototype.toString}, without running script.
     * <p>
     * Mirrors ES2024 20.1.3.6 steps 4-16, except that {@code Symbol.toStringTag} is read as a data property rather than
     * through {@code Get}.
     *
     * @return the builtin tag, or the {@code Symbol.toStringTag} override when it is a string
     */
    private String getBuiltinTagForDiagnostics() {
        JSValue tag = findDataPropertyForDiagnostics(JSPropertyKey.SYMBOL_TO_STRING_TAG);
        if (tag instanceof JSString tagString && !tagString.value().isEmpty()) {
            return tagString.value();
        }
        if ((objectFlags & ARRAY_OBJECT) != 0 || this instanceof JSArray) {
            return JSArray.NAME;
        }
        if (this instanceof JSTypedArray typedArray) {
            // A typed array's Symbol.toStringTag lives on %TypedArray%.prototype as an accessor,
            // so the data-property read above cannot see it and the tag fell through to "Object".
            // getTypedArrayName() is the same name without running script. V8 has no class name for the views that can
            // change with a resizable buffer.
            return typedArray.canChangeLength() ? NAME : typedArray.getTypedArrayName();
        }
        if (this instanceof JSDataView) {
            return JSDataView.NAME;
        }
        if (this instanceof JSArguments) {
            return "Arguments";
        }
        if (this instanceof JSError) {
            return JSError.NAME;
        }
        if (this instanceof JSBooleanObject) {
            return JSBooleanObject.NAME;
        }
        if (this instanceof JSNumberObject) {
            return JSNumberObject.NAME;
        }
        if (this instanceof JSStringObject) {
            return JSStringObject.NAME;
        }
        if (this instanceof JSDate) {
            return JSDate.NAME;
        }
        if (this instanceof JSRegExp) {
            return JSRegExp.NAME;
        }
        return JSObject.NAME;
    }

    public JSStackTrace getCapturedStackTrace() {
        RareSlots slots = rareSlots;
        return slots != null ? slots.capturedStackTrace : null;
    }

    /**
     * For a computed read on a plain object, use a string or symbol directly to search its shape, and a number to
     * search its elements. Only a miss needs a property key for the prototype walk. Leave boxed primitives, subclasses
     * and keys that need coercion to ordinary lookup in the caller's context.
     */
    public final JSValue getComputedProperty(JSContext caller, JSValue key) {
        if (getClass() != JSObject.class || rareSlots != null || shape.hasIndexProperties()
                || !(key instanceof JSString || key instanceof JSSymbol)) {
            return getIndexedProperty(caller, key);
        }
        // Avoid caching missing keys in the shared empty shape.
        if (shape.getPropertyCount() != 0) {
            Object rawKey = key instanceof JSString string ? string.value() : key;
            int offset = shape.getPropertyOffsetByRawKey(rawKey);
            if (offset >= 0) {
                if ((shape.getFlagsAt(offset) & JSShape.ACCESSOR) == 0) {
                    JSValue value = propertyValues[offset];
                    return value != null ? value : JSUndefined.INSTANCE;
                }
                JSObject getter = getterAt(offset);
                JSValue value = getter == null ? JSUndefined.INSTANCE : callGetter(getter, this);
                // A native getter can return null. Treat it as a miss, just as getWithReceiver does.
                if (value != null) {
                    return value;
                }
            }
        }
        return mayBeIndex(key)
                ? getIndexedProperty(caller, key)
                : lookupPrototype(JSPropertyKey.fromValue(caller, key), this, 0, false);
    }

    /**
     * Name this object by its constructor, as V8 does in an error message, without running script.
     * <p>
     * V8 Object::NoSideEffectsToMaybeString takes the "#<Ctor>" branch only while the object's toString is still
     * Object.prototype.toString. Anything carrying its own — an Array, a Date, a RegExp — falls through to
     * NoSideEffectsToString and the "[object Tag]" shape. Reproducing that test is what makes {@code delete array[i]}
     * report "[object Array]" rather than "#<Array>", while a class instance still reports "#<Widget>".
     *
     * @return {@code #<Name>}, or null when the object's {@code toString} is not {@code Object.prototype.toString} or
     *         it has no named constructor among its data properties
     */
    public final String getConstructorDescriptionForDiagnostics() {
        if (usesOrdinaryObjectToString()) {
            // Get constructor name if available, without invoking accessors.
            JSValue constructor = findDataPropertyForDiagnostics(JSPropertyKey.CONSTRUCTOR);
            if (constructor instanceof JSFunction function) {
                // The name that the function was compiled with, whatever its name property is now. A function that got
                // its name from what it was assigned to has it in the property only.
                String name = function.getName();
                if ((name == null || name.isEmpty())
                        && function.findDataPropertyForDiagnostics(JSPropertyKey.NAME) instanceof JSString string) {
                    name = string.value();
                }
                if (name != null && !name.isEmpty()) {
                    return "#<" + name + ">";
                }
            }
        }
        return null;
    }

    /**
     * The name of what has constructed this object, found without running script as V8 does (JSReceiver::
     * GetConstructorName).
     *
     * @return the first {@code Symbol.toStringTag} or name of a {@code constructor} other than {@code Object} on the
     *         prototype chain, or else the kind of the object; this object's own {@code constructor} does not count
     */
    public final String getConstructorNameForDiagnostics() {
        JSObject current = this;
        for (int depth = 0; current != null && depth < MAX_PROTOTYPE_DEPTH; depth++) {
            if (current.getOwnDataPropertyForDiagnostics(JSPropertyKey.SYMBOL_TO_STRING_TAG) instanceof JSString tag) {
                return tag.value();
            }
            if (current != this && current
                    .getOwnDataPropertyForDiagnostics(JSPropertyKey.CONSTRUCTOR) instanceof JSFunction constructor) {
                String name = constructor.getName();
                if (name != null && !name.isEmpty() && !name.equals(JSObject.NAME)) {
                    return name;
                }
            }
            current = current.prototype;
        }
        return getBuiltinTagForDiagnostics();
    }

    /**
     * Get the constructor type internal slot.
     * <p>
     * For internal use only — not accessible from JavaScript.
     *
     * @return the constructor type, or {@code null} when this object is not a constructor
     */
    public JSConstructorType getConstructorType() {
        return constructorType;
    }

    /**
     * Get the context that owns this object.
     *
     * @return the owning context
     */
    public JSContext getContext() {
        return context;
    }

    /** The indices of the {@linkplain #storedElements} in ascending order, in an array that must not change. */
    public final int[] getElementIndices() {
        return storedElements == null ? NO_INDICES : storedElements.getIndices();
    }

    /** The rest of {@link #getComputedProperty} for a key that can be an index or that needs the ordinary lookup. */
    private JSValue getIndexedProperty(JSContext caller, JSValue key) {
        int index = storedElements == null && shape.hasIndexProperties() ? -1 : JSPropertyKey.toIndex(key);
        JSValue element = index < 0 ? null : findElement(index);
        return element != null ? element : get(JSPropertyKey.fromValue(caller, key));
    }

    /**
     * How to create the instances of a constructor.
     *
     * @return the plan of a function that has been {@code new.target}, or null
     */
    public final InstancePlan getInstancePlan() {
        RareSlots slots = rareSlots;
        return slots != null ? slots.instancePlan : null;
    }

    /** The shape of a plain object, which has all own properties of the object except for its elements, or null. */
    public final JSShape getNamedShape() {
        return isPlain() ? shape : null;
    }

    /**
     * The names of the enumerable properties of a plain object as an array that no script may see. The caller has made
     * sure that there is an order; see {@link #findEnumerableProperties}.
     */
    public final JSArray getNameList(JSContext caller) {
        return storedElements == null
                ? shape.getEnumerableProperties().getNameList(caller)
                : storedElements.getNameList(caller, shape);
    }

    /**
     * Build the object description used in a failed-assignment or failed-delete TypeError message.
     * <p>
     * Own data properties only. This runs while an error is already being constructed, so a {@code constructor} or
     * {@code name} getter must not execute re-entrantly at an already-failing moment — it could itself throw and
     * overwrite the exception being reported.
     *
     * @param forDelete
     *            true for a delete error, which uses a different message shape
     * @return a description built without running any script
     */
    public final String getObjectDescriptionForError(boolean forDelete) {
        // A function is named by its source text: `function 'src'` in an assignment error, bare in a delete error
        // (V8's "Cannot delete property 'prototype' of function f(){}").
        if (this instanceof JSFunction) {
            String source = toString();
            if (source.length() > MAX_SOURCE_LENGTH_IN_ERROR) {
                source = source.substring(0, 111) + "...<omitted>..." + source.substring(source.length() - 2);
            }
            return forDelete ? source : "function '" + source + "'";
        }

        // The error type chooses the wrapping, the object chooses what goes inside it:
        // delete errors read `<description>`, assignment errors `object '<description>'`.
        String prefix = forDelete ? "" : "object '";
        String suffix = forDelete ? "" : "'";

        String constructorDescription = getConstructorDescriptionForDiagnostics();
        if (constructorDescription != null) {
            return prefix + constructorDescription + suffix;
        }

        // Without a named constructor V8 also takes the tag: an iterator, whose prototype chain has no constructor
        // data property, is "[object Set Iterator]".
        return prefix + "[object " + getBuiltinTagForDiagnostics() + "]" + suffix;
    }

    /**
     * The names of the enumerable properties of a plain object, in an array that must not change. The caller has made
     * sure that there is an order; see {@link #findEnumerableProperties}.
     */
    public final JSValue[] getOrderedNames() {
        return storedElements == null ? shape.getEnumerableProperties().getNames() : storedElements.getNames(shape);
    }

    private List<JSPropertyKey> getOrderedOwnKeys(boolean enumerableOnly) {
        if (shape.getDeletedPropertyCount() == 0) {
            int propertyCount = shape.getPropertyCount();
            List<JSPropertyKey> fastPathKeys = null;
            if (storedElements != null) {
                int[] indices = storedElements.getIndices();
                fastPathKeys = new ArrayList<>(indices.length + propertyCount);
                for (int index : indices) {
                    fastPathKeys.add(JSPropertyKey.fromIndex(index));
                }
            }
            boolean fastPathEligible = true;
            for (int index = 0; index < propertyCount; index++) {
                JSPropertyKey propertyKey = shape.getPropertyKeyAt(index);
                if (propertyKey == null || propertyKey.isSymbol() || propertyKey.toArrayIndex() >= 0) {
                    fastPathEligible = false;
                    break;
                }
                if (enumerableOnly && (shape.getFlagsAt(index) & JSShape.ENUMERABLE) == 0) {
                    fastPathEligible = false;
                    break;
                }
                if (fastPathKeys == null) {
                    fastPathKeys = new ArrayList<>(propertyCount);
                }
                fastPathKeys.add(propertyKey);
            }
            if (fastPathEligible) {
                return fastPathKeys != null ? fastPathKeys : new ArrayList<>(0);
            }
        }

        List<JSPropertyKey> stringKeys = new ArrayList<>();
        List<JSPropertyKey> symbolKeys = new ArrayList<>();
        List<Map.Entry<Long, JSPropertyKey>> numericKeys = new ArrayList<>();
        Set<Long> seenNumericIndices = new HashSet<>();
        Set<JSPropertyKey> seenPropertyKeys = new HashSet<>();

        int propertyCount = shape.getPropertyCount();
        for (int i = 0; i < propertyCount; i++) {
            JSPropertyKey shapeKey = shape.getPropertyKeyAt(i);
            if (shapeKey == null) {
                continue; // deleted property
            }
            if (isPrivateSymbolKey(shapeKey)) {
                continue;
            }
            if (enumerableOnly && (shape.getFlagsAt(i) & JSShape.ENUMERABLE) == 0) {
                continue;
            }
            long index = shapeKey.toArrayIndex();
            if (index >= 0) {
                if (seenNumericIndices.add(index)) {
                    numericKeys.add(Map.entry(index, shapeKey));
                }
            } else if (shapeKey.isSymbol()) {
                if (seenPropertyKeys.add(shapeKey)) {
                    symbolKeys.add(shapeKey);
                }
            } else if (seenPropertyKeys.add(shapeKey)) {
                stringKeys.add(shapeKey);
            }
        }

        for (int index : getElementIndices()) {
            numericKeys.add(Map.entry((long) index, JSPropertyKey.fromIndex(index)));
        }
        if (shape.hasIndexProperties()) {
            numericKeys.sort(Comparator.comparingLong(Map.Entry::getKey));
        }

        List<JSPropertyKey> ordered = new ArrayList<>(numericKeys.size() + stringKeys.size() + symbolKeys.size());
        for (Map.Entry<Long, JSPropertyKey> entry : numericKeys) {
            ordered.add(entry.getValue());
        }
        ordered.addAll(stringKeys);
        ordered.addAll(symbolKeys);
        return ordered;
    }

    /**
     * Read an own data property for diagnostics, guaranteeing that no script runs.
     * <p>
     * Every other property accessor in the engine is virtual, so "does this read run user code?" depends on the
     * object's concrete class: {@link #getOwnPropertyDescriptor(JSPropertyKey)} and
     * {@link #getOwnPropertyDescriptorRaw(JSPropertyKey)} are both overridden by {@link JSProxy}, where the override
     * <em>is</em> the {@code getOwnPropertyDescriptor} trap. Formatting a message for a thrown Proxy therefore
     * re-entered guest code, at the one moment — an exception already in flight — when that code can displace the error
     * being reported, spoof the output, or throw again.
     * <p>
     * This method resolves to physical storage and nothing else. A {@link JSProxy} answers {@code null} rather than
     * consulting its handler; accessors answer {@code null} rather than running their getter.
     *
     * @param key
     *            the property key
     * @return the stored value, or {@code null} when the property is absent, is an accessor, or this object is a Proxy
     */
    public final JSValue getOwnDataPropertyForDiagnostics(JSPropertyKey key) {
        if (this instanceof JSProxy) {
            return null;
        }
        JSPropertyDescriptor descriptor = readOwnPropertyFromStorage(key);
        return descriptor != null && descriptor.isDataDescriptor() ? descriptor.getValue() : null;
    }

    /** What the {@linkplain #storedElements} have for an index, or null. No element has a negative one. */
    public final JSValue getOwnElement(int index) {
        return storedElements == null || index < 0 ? null : storedElements.get(index);
    }

    /**
     * A private element of this object itself, or null when it has none with the name: a proxy's traps, the prototypes
     * and the {@code [[GetOwnProperty]]} of an exotic object have no part in it.
     */
    public final JSPropertyDescriptor getOwnPrivatePropertyDescriptorDirect(JSPropertyKey key) {
        return readOwnPropertyFromStorage(key);
    }

    /**
     * Get the property descriptor for a property.
     * <p>
     * The returned descriptor is the caller's own: a plain object makes it from its storage for the call, and any other
     * object's is a defensive copy. {@link JSPropertyDescriptor} is mutable ({@code setValue}, {@code setWritable},
     * {@code mergeFrom}, ...), so handing out an instance an object keeps let any caller silently rewrite a property's
     * attributes — and made the result aliased for some properties but fresh for others, so callers could not tell
     * which they had.
     * <p>
     * Engine internals that only read the flags on a hot path use {@link #getOwnPropertyDescriptorRaw(JSPropertyKey)}
     * instead. That is the method exotic objects override; this one is the safe public view over it.
     * <p>
     * <strong>Final on purpose.</strong> The engine's own dispatch point moved to {@code getOwnPropertyDescriptorRaw},
     * so an override here would still compile and still be reachable through a direct call, but {@code Object.keys},
     * {@code Object.assign}, {@code for}-{@code in} and {@code in} would all bypass it. That is a behavioural break
     * with no compile-time signal. Overriding the raw method instead is the supported extension point; making this one
     * final turns the silent break into a compiler error that says so.
     *
     * @param key
     *            the property key
     * @return the descriptor, which the caller owns, or {@code null} when the property does not exist
     * @see #getOwnPropertyDescriptorRaw(JSPropertyKey)
     */
    public final JSPropertyDescriptor getOwnPropertyDescriptor(JSPropertyKey key) {
        JSPropertyDescriptor descriptor = getOwnPropertyDescriptorRaw(key);
        if (descriptor == null) {
            return null;
        }
        // A plain object's descriptor is made for the call from its storage, so it is the caller's already.
        return getClass() == JSObject.class ? descriptor : new JSPropertyDescriptor().copyFrom(descriptor);
    }

    /**
     * Get the object's own property descriptor, without a defensive copy.
     * <p>
     * For internal use only. The descriptor of a property in this object's own storage is made for the call from its
     * shape and its value, so changing it changes nothing; an exotic object's may be an instance it keeps. Exotic
     * objects override this method rather than {@link #getOwnPropertyDescriptor(JSPropertyKey)}.
     *
     * @param key
     *            the property key
     * @return the descriptor, or {@code null} when the property does not exist
     */
    protected JSPropertyDescriptor getOwnPropertyDescriptorRaw(JSPropertyKey key) {
        return readOwnPropertyFromStorage(key);
    }

    /**
     * Get all own property keys (not including prototype chain).
     */
    public List<JSPropertyKey> getOwnPropertyKeys() {
        return getOrderedOwnKeys(false);
    }

    /**
     * Get the offset of an own property in the shape, handling integer/string key equivalence. Returns -1 if the
     * property is not found. This avoids the redundant scans of getOwnShapeKey + getPropertyOffset by returning the
     * offset directly.
     */
    protected int getOwnPropertyOffset(JSPropertyKey key) {
        if (shape.getPropertyCount() == 0) {
            return -1;
        }
        int offset = shape.getPropertyOffset(key);
        if (offset >= 0) {
            return offset;
        }
        if (key.isSymbol()) {
            return -1;
        }
        if (key.isIndex()) {
            return shape.getPropertyOffsetByRawKey(key.toPropertyString());
        }
        int index = key.toIndex();
        if (index < 0) {
            return -1;
        }
        return shape.getPropertyOffsetByRawKey(index);
    }

    protected JSPropertyKey getOwnShapeKey(JSPropertyKey key) {
        if (shape.hasProperty(key)) {
            return key;
        }
        if (key.isSymbol()) {
            return null;
        }
        if (key.isIndex()) {
            String propertyName = key.toPropertyString();
            return shape.getPropertyOffsetByRawKey(propertyName) >= 0 ? JSPropertyKey.fromString(propertyName) : null;
        }
        int index = key.toIndex();
        if (index < 0) {
            return null;
        }
        return shape.getPropertyOffsetByRawKey(index) >= 0 ? JSPropertyKey.fromIndex(index) : null;
    }

    /** The shape of a plain object, if it has all own properties of the object, or null. */
    public final JSShape getPlainShape() {
        return storedElements == null && isPlain() ? shape : null;
    }

    /**
     * Get the [[PrimitiveValue]] internal slot. This is for internal use only - not accessible from JavaScript.
     */
    public JSValue getPrimitiveValue() {
        RareSlots slots = rareSlots;
        return slots != null ? slots.primitiveValue : null;
    }

    public JSObject getPrototype() {
        return prototype;
    }

    /** The getter of the accessor property at an offset, whose functions {@link #accessorFunctions} holds. */
    private JSObject getterAt(int offset) {
        return accessorFunctions[offset * 2];
    }

    /**
     * Get a property value with an explicit receiver for getter invocation. Used by Reflect.get and super property
     * access to pass a different receiver than the target. Accepts JSValue to support primitive receivers (per ES spec,
     * super property access should not box the receiver).
     */
    public JSValue getWithReceiver(JSPropertyKey key, JSValue receiver) {
        return getWithReceiver(key, receiver, 0);
    }

    /**
     * Internal get method with receiver tracking for prototype chain getter invocation. Protected to allow JSProxy to
     * override with proper trap handling.
     *
     * @param key
     *            the property key
     * @param receiver
     *            the receiver to pass to a getter
     * @param depth
     *            how many <em>exotic</em> prototype links have already been followed
     * @return the value, or {@code undefined} when the chain has no such property
     */
    protected JSValue getWithReceiver(JSPropertyKey key, JSValue receiver, int depth) {
        JSValue own = lookupOwnForGet(key, receiver);
        return own == null ? lookupPrototype(key, receiver, depth, false) : own;
    }

    /**
     * Check if object has a property by key (including prototype chain).
     * <p>
     * <strong>Final on purpose.</strong> The engine dispatches on {@link #has(JSPropertyKey, int)}, which carries the
     * prototype-chain depth across proxy and namespace hops. An override here would compile but be bypassed by every
     * internal {@code in} check — a behavioural break with no compile-time signal. Subclasses that intercept {@code in}
     * override the depth-carrying method instead.
     *
     * @param key
     *            the property key
     * @return true when this object or its prototype chain has the property
     * @see #has(JSPropertyKey, int)
     */
    public final boolean has(JSPropertyKey key) {
        return has(key, 0);
    }

    /**
     * Check if object has a property by key, tracking prototype chain depth.
     * <p>
     * This walk had no bound at all, while {@code getWithReceiver} was bounded: the same prototype graph was therefore
     * safe to read from and unsafe for {@code in}, and a cyclic chain — which the raw {@link #setPrototype(JSObject)}
     * embedder API can create — recursed until the Java stack was exhausted.
     * <p>
     * Subclasses that intercept {@code in} override this method rather than {@link #has(JSPropertyKey)}, so the depth
     * is carried across proxy and namespace hops.
     *
     * @param key
     *            the property key
     * @param depth
     *            how many prototype links have already been followed
     * @return true when this object or its prototype chain has the property
     */
    protected boolean has(JSPropertyKey key, int depth) {
        return hasOwnProperty(key) || lookupPrototype(key, this, depth, true) == JSBoolean.TRUE;
    }

    /**
     * Check if object has a property (including prototype chain).
     */
    public boolean has(String propertyName) {
        return has(JSPropertyKey.fromString(propertyName));
    }

    /**
     * The in operator can search ordinary shapes by string or symbol directly, as getComputedProperty does, and
     * elements by a number. No prefix of the chain is searched twice.
     */
    public final boolean hasComputedProperty(JSContext caller, JSValue key) {
        // Only the general lookup needs a property key. Continue there from the last ordinary miss.
        JSObject previous = null;
        if (key instanceof JSNumber) {
            int index = JSPropertyKey.toIndex(key);
            JSBoolean found = index < 0 ? null : testElement(index);
            if (found != null) {
                return found == JSBoolean.TRUE;
            }
        } else if (key instanceof JSString || key instanceof JSSymbol) {
            Object rawKey = key instanceof JSString string ? string.value() : key;
            JSObject current = this;
            // Bound the walk even on cycles installed through the host API.
            for (int depth = 0; depth < MAX_PROTOTYPE_DEPTH && current.getClass() == JSObject.class; depth++) {
                JSShape shape = current.shape;
                // Do not retain a missing name in the shared empty shape.
                if (shape.getPropertyCount() != 0 && shape.getPropertyOffsetByRawKey(rawKey) >= 0) {
                    return true;
                }
                if (current.mayBeIndex(key)) {
                    break;
                }
                previous = current;
                current = current.prototype;
                if (current == null) {
                    return false;
                }
            }
        }
        JSPropertyKey propertyKey = JSPropertyKey.fromValue(caller, key);
        if (caller.hasPendingException()) {
            return false;
        }
        return previous == null
                ? has(propertyKey)
                : previous.lookupPrototype(propertyKey, this, 0, true) == JSBoolean.TRUE;
    }

    /**
     * Identity hash, {@code final} for the reason given on {@link #equals(Object)}.
     *
     * @return the identity hash code
     */
    @Override
    public final int hashCode() {
        return System.identityHashCode(this);
    }

    /**
     * Whether an inline cache may remember where this object keeps a named property: whether every named property,
     * other than an array index, {@code length}, {@code caller} and {@code arguments}, is an ordinary data or accessor
     * property in its shape, found without running anything. A plain object answers true and every other class false,
     * unless it says otherwise; a class that does must be final, or a subclass with exotic properties would inherit the
     * answer.
     *
     * @return true when the inline caches may serve this object
     * @see JSPropertyCache
     */
    protected boolean hasOrdinaryNamedProperties() {
        return getClass() == JSObject.class;
    }

    /** Whether an object has an index as an own property. It must be a plain object or an array. */
    public final boolean hasOwnIndex(int index) {
        return hasPlainElement(index)
                || shape.hasIndexProperties() && getOwnPropertyOffset(JSPropertyKey.fromIndex(index)) >= 0;
    }

    /** Whether this object itself has a private element; see {@link #getOwnPrivatePropertyDescriptorDirect}. */
    public final boolean hasOwnPrivatePropertyDirect(JSPropertyKey key) {
        return getOwnPropertyOffset(key) >= 0;
    }

    /**
     * Check if object has an own property by key.
     */
    public boolean hasOwnProperty(JSPropertyKey key) {
        if (getOwnPropertyOffset(key) >= 0) {
            return true;
        }
        int index = storedElements == null ? -1 : key.toIndex();
        return index >= 0 && storedElements.contains(index);
    }

    /**
     * Check if object has an own property.
     */
    public boolean hasOwnProperty(String propertyName) {
        return hasOwnProperty(JSPropertyKey.fromString(propertyName));
    }

    /**
     * Check if a key has a property in the shape (handles integer/string key equivalence).
     */
    protected boolean hasOwnShapeProperty(JSPropertyKey key) {
        return getOwnPropertyOffset(key) >= 0;
    }

    /** Whether an object has an index as an own property, apart from those in its shape. */
    private boolean hasPlainElement(int index) {
        return this instanceof JSArray array
                ? array.hasElement(index)
                : storedElements != null && storedElements.contains(index);
    }

    private boolean hasPlainElement(JSPropertyKey key) {
        int index = key.toIndex();
        return index >= 0 && hasPlainElement(index);
    }

    /** Whether the object has elements that were all numbers so far, and keeps them unboxed. */
    public boolean hasUnboxedElements() {
        return storedElements != null && storedElements.isNumeric();
    }

    /** Whether something on the prototype chain can have an element, or runs script to find out. */
    boolean inheritsElements() {
        return haveElements(prototype);
    }

    /** Whether the elements of an object that has none so far would be elements of this one, too. */
    final boolean inheritsElementsFrom(JSObject other) {
        // A proxy has no link of its own, and asking for one runs a trap. Nothing reads it ahead.
        JSObject link = prototype;
        for (int depth = 0; link != null && link != other && !link.mayHaveIndexedProperties()
                && depth < MAX_PROTOTYPE_DEPTH; depth++) {
            link = link.prototype;
        }
        return link == other;
    }

    /** Give a new object its functions for an accessor property in its shape. */
    final void initializeAccessor(int offset, JSObject getter, JSObject setter) {
        setAccessorFunctionsAt(offset, getter, setter);
    }

    /** Installs a fresh prototype and its constructor backlink on a new function. */
    protected final void initializeConstructorPrototype(JSPropertyDescriptor.DataState attributes) {
        JSObject functionPrototype = new JSObject(context);
        functionPrototype.definePropertyInternal(JSPropertyKey.CONSTRUCTOR,
                JSPropertyDescriptor.dataDescriptor(this, JSPropertyDescriptor.DataState.ConfigurableWritable));
        definePropertyInternal(JSPropertyKey.PROTOTYPE,
                JSPropertyDescriptor.dataDescriptor(functionPrototype, attributes));
    }

    /** Give a new object an element for each of these values, which stay the caller's. */
    final void initializeElements(JSValue[] values) {
        if (values.length > 0) {
            JSValue[] copy = Arrays.copyOf(values, values.length, JSValue[].class);
            // A caller in Java can leave out an argument.
            for (int i = 0; i < copy.length; i++) {
                if (copy[i] == null) {
                    copy[i] = JSUndefined.INSTANCE;
                }
            }
            storedElements = new ElementStore(copy);
        }
    }

    /**
     * Initialize properties in bulk on a freshly created object with no existing properties. This avoids repeated
     * property definition and capacity checks. The keys, descriptors, and values arrays must all have the same length.
     */
    public void initializeProperties(JSPropertyKey[] keys, JSPropertyDescriptor[] descriptors, JSValue[] values) {
        JSShape newShape = context.getRootShape();
        for (int i = 0; i < keys.length; i++) {
            newShape = newShape.addProperty(keys[i], JSShape.flagsOf(descriptors[i]));
        }
        this.shape = newShape;
        this.propertyValues = values;
        for (int i = 0; i < keys.length; i++) {
            if (descriptors[i].isAccessorDescriptor()) {
                setAccessorFunctionsAt(i, descriptors[i].getGetter(), descriptors[i].getSetter());
            }
        }
    }

    /**
     * Give a new object its first properties with names. It takes over the values, one for each property in the shape.
     */
    final void initializeProperties(JSShape layout, JSValue[] values) {
        shape = layout;
        propertyValues = values;
    }

    /**
     * Whether this object's {@code [[Get]]}/{@code [[HasProperty]]} replaces the ordinary lookup for the given key,
     * rather than merely adding own storage to it.
     * <p>
     * Only such an object has to be dispatched to virtually when it turns up in someone else's prototype chain;
     * everything else is walked iteratively, so the chain length a program may build is bounded by memory rather than
     * by a Java stack frame per link. Gating that walk on {@code getClass() == JSObject.class} instead made arrays,
     * functions and every other ordinary built-in subclass recurse, so a thousand-link chain of arrays was a
     * {@code RangeError} while the same chain of plain objects was not.
     *
     * @param key
     *            the property being looked up
     * @return true when this object decides the whole operation itself
     */
    protected boolean interceptsPropertyLookup(JSPropertyKey key) {
        return false;
    }

    /**
     * Whether this object is an Array exotic object (QuickJS {@code class_id == JS_CLASS_ARRAY}).
     */
    public boolean isArrayObject() {
        return (objectFlags & ARRAY_OBJECT) != 0;
    }

    /**
     * Whether the VM has already transferred the realm prototype onto this bytecode constant object. For internal use
     * only - not accessible from JavaScript.
     * <p>
     * The bit lives on the object rather than in a per-VM {@code Set<JSObject>}, which nothing would prune: every array
     * literal, regexp literal and tagged-template object ever evaluated would stay reachable — along with everything it
     * transitively referenced — for the lifetime of the VM. On the object, the entry dies with the object.
     *
     * @return true when the prototype has already been transferred
     */
    public boolean isConstantPrototypeInitialized() {
        return (objectFlags & CONSTANT_PROTOTYPE_INITIALIZED) != 0;
    }

    /** Whether a complete descriptor is that of an element; see {@link #describeElement}. */
    final boolean isElement(JSPropertyDescriptor descriptor) {
        return descriptor.isDataDescriptor() && !descriptor.isAccessorDescriptor()
                && descriptor.isWritable() == ((objectFlags & FROZEN) == 0) && descriptor.isEnumerable()
                && descriptor.isConfigurable() == ((objectFlags & (SEALED | FROZEN)) == 0);
    }

    public boolean isExtensible() {
        return (objectFlags & NOT_EXTENSIBLE) == 0;
    }

    /**
     * Check if this object is frozen.
     */
    public boolean isFrozen() {
        return (objectFlags & FROZEN) != 0;
    }

    /**
     * Check if this object has the [IsHTMLDDA] internal slot set.
     */
    public boolean isHTMLDDA() {
        return (objectFlags & HTML_DDA) != 0;
    }

    /**
     * Whether a write is to the legacy {@code caller} or {@code arguments} property of a sloppy function, which V8
     * accepts and ignores: its {@code Function.prototype} setter does nothing for such a function. The specification's
     * setter is {@code %ThrowTypeError%}, which test262 checks by identity, so the accessor stays and the write is
     * intercepted here, as the read of the live value is in {@link JSBytecodeFunction#lookupOwnForGet}.
     */
    private boolean isIgnoredLegacyFunctionPropertyWrite(JSPropertyKey key, JSObject receiver, JSObject setter) {
        return setter == context.getThrowTypeErrorIntrinsic() && receiver instanceof JSFunction receiverFunction
                && isLegacyFunctionPropertyAccessible(receiverFunction)
                && (LEGACY_ARGUMENTS_KEY.equals(key) || LEGACY_CALLER_KEY.equals(key));
    }

    /**
     * Whether this object appears anywhere in the proposed prototype's own chain.
     * <p>
     * The walk is complete: a depth cutoff here is not a resource guard but a false negative, and a false negative
     * installs a real cycle. Stopping after 1,000 links let {@code Object.setPrototypeOf(a, chainOf1002LinksEndingAtA)}
     * succeed, leaving {@code a} in a circular prototype graph that every later property read had to defend against.
     * <p>
     * Termination without a cutoff comes from Floyd cycle detection instead. That is needed because the raw
     * {@link #setPrototype(JSObject)} embedder API can install a cycle that does not contain {@code this}; the
     * specification's walk would follow it forever. Meeting such a cycle proves {@code this} is not in the chain, so
     * the answer is false.
     *
     * @param prototype
     *            the proposed prototype; {@code null} is never circular
     * @return true when installing {@code prototype} would make this object its own ancestor
     */
    private boolean isInPrototypeChainOf(JSObject prototype) {
        JSObject slow = prototype;
        JSObject fast = prototype;
        while (fast != null) {
            if (fast == this) {
                return true;
            }
            // Step 8.c: if p is not an ordinary object, set done to true. A Proxy's prototype is
            // reached through its getPrototypeOf trap, which the specification does not run here.
            if (fast instanceof JSProxy) {
                return false;
            }
            fast = fast.getPrototype();
            if (fast == null) {
                return false;
            }
            if (fast == this) {
                return true;
            }
            if (fast instanceof JSProxy) {
                return false;
            }
            fast = fast.getPrototype();
            slow = slow.getPrototype();
            if (fast == slow) {
                // A pre-existing cycle that does not pass through this object.
                return false;
            }
        }
        return false;
    }

    /**
     * Whether an own property exists and is enumerable.
     * <p>
     * Enumeration paths — {@code Object.keys}/{@code values}/{@code entries}, {@code Object.assign},
     * {@code for}-{@code in} — need exactly this one bit per key. Asking for the descriptor to read it means a
     * defensive copy per key, which is pure overhead for a caller that lets the descriptor go out of scope immediately.
     * <p>
     * Final for the same reason as {@link #getOwnPropertyDescriptor(JSPropertyKey)}: exotic objects customise
     * {@link #getOwnPropertyDescriptorRaw(JSPropertyKey)}, and this is a view over it.
     *
     * @param key
     *            the property key
     * @return true when the property exists and is enumerable
     */
    public final boolean isOwnPropertyEnumerable(JSPropertyKey key) {
        if (getClass() == JSObject.class) {
            // A plain object answers from its shape, or has an element: no descriptor to build.
            int offset = getOwnPropertyOffset(key);
            if (offset >= 0) {
                return (shape.getFlagsAt(offset) & JSShape.ENUMERABLE) != 0;
            }
            if (storedElements == null) {
                return false;
            }
        }
        JSPropertyDescriptor descriptor = getOwnPropertyDescriptorRaw(key);
        return descriptor != null && descriptor.isEnumerable();
    }

    /** Whether the shape and the elements have all own properties of this object, and none has a meaning of its own. */
    private boolean isPlain() {
        return getClass() == JSObject.class && (rareSlots == null || rareSlots.primitiveValue == null);
    }

    /** Returns the enumerability of the first matching own or inherited property. */
    public final boolean isPropertyEnumerable(JSPropertyKey key) {
        JSPropertyDescriptor descriptor = getOwnPropertyDescriptorRaw(key);
        if (descriptor != null) {
            return descriptor.isEnumerable();
        }
        PrototypeWalk walk = new PrototypeWalk(context.getRunningContext());
        for (JSObject link = walk.next(this); link != null; link = walk.next(link)) {
            descriptor = link.getOwnPropertyDescriptorRaw(key);
            if (descriptor != null) {
                return descriptor.isEnumerable();
            }
        }
        return false;
    }

    /**
     * Check if this object is sealed.
     */
    public boolean isSealed() {
        return (objectFlags & SEALED) != 0;
    }

    /**
     * Whether the object still has one of its elements.
     *
     * @param indices
     *            what {@link #getElementIndices} returned before
     */
    public final boolean keepsElement(int[] indices, int position) {
        ElementStore own = storedElements;
        return own != null && (own.isListing(indices) || own.contains(indices[position]));
    }

    /** Whether an index that is not among the elements is certainly no property of this object or its prototypes. */
    private boolean lacksElement() {
        return storesElements() && !shape.hasIndexProperties() && !inheritsElements();
    }

    /** The names of the enumerable properties, with those of the elements first. */
    private JSValue[] listNames(EnumerableProperties properties) {
        JSValue[] names = properties.getNames();
        if (storedElements == null) {
            return names.clone();
        }
        JSValue[] indices = storedElements.getNames();
        if (names.length == 0) {
            return indices.clone();
        }
        JSValue[] all = Arrays.copyOf(indices, indices.length + names.length);
        System.arraycopy(names, 0, all, indices.length, names.length);
        return all;
    }

    /**
     * Own-property lookup for {@link #getWithReceiver(JSPropertyKey, JSValue, int)}, without the prototype walk.
     * <p>
     * Split out so the walk can run as a loop over ordinary prototypes rather than one Java frame per link, while the
     * two callers — this object and each ordinary prototype the loop reaches — share exactly one implementation of what
     * "own property" means.
     *
     * @param key
     *            the property key
     * @param receiver
     *            the receiver to pass to a getter
     * @return the value, or {@code null} when this object has no own property for the key
     */
    protected JSValue lookupOwnForGet(JSPropertyKey key, JSValue receiver) {
        if (storedElements != null) {
            int index = key.toIndex();
            JSValue element = index >= 0 ? storedElements.get(index) : null;
            if (element != null) {
                return element;
            }
        }
        if (rareSlots != null && rareSlots.primitiveValue instanceof JSString string) {
            long index = key.toArrayIndex();
            if (index >= 0 && index < string.length()) {
                return JSString.of(string.value().charAt((int) index));
            }
        }

        // Look in own properties
        int offset = getOwnPropertyOffset(key);
        if (offset >= 0) {
            if ((shape.getFlagsAt(offset) & JSShape.ACCESSOR) != 0) {
                JSObject getter = getterAt(offset);
                if (getter != null) {
                    return callGetter(getter, receiver);
                }
                // An accessor property without a getter reads as undefined.
                return JSUndefined.INSTANCE;
            }
            // Regular property with value. A null slot would be indistinguishable from the
            // "no own property" sentinel, so it reads as undefined.
            JSValue storedValue = propertyValues[offset];
            return storedValue == null ? JSUndefined.INSTANCE : storedValue;
        }

        return null;
    }

    /** Walk ordinary links iteratively and delegate only when an exotic object replaces the lookup. */
    private JSValue lookupPrototype(JSPropertyKey key, JSValue receiver, int depth, boolean presenceOnly) {
        JSObject current = prototype;
        JSObject tortoise = current;
        boolean advanceTortoise = false;
        while (current != null && !current.interceptsPropertyLookup(key)) {
            if (presenceOnly) {
                if (current.hasOwnProperty(key)) {
                    return JSBoolean.TRUE;
                }
            } else {
                JSValue value = current.lookupOwnForGet(key, receiver);
                if (value != null) {
                    return value;
                }
            }
            current = current.prototype;
            // Raw embedder prototypes can contain cycles. Ordinary JavaScript chains have no depth limit.
            if (advanceTortoise) {
                tortoise = tortoise.prototype;
            }
            advanceTortoise = !advanceTortoise;
            if (current != null && current == tortoise) {
                throw new JSRangeErrorException("Cyclic prototype chain");
            }
        }
        if (current == null) {
            return presenceOnly ? JSBoolean.FALSE : JSUndefined.INSTANCE;
        }
        if (depth >= MAX_PROTOTYPE_DEPTH) {
            throw new JSRangeErrorException("Maximum prototype chain depth exceeded");
        }
        return presenceOnly
                ? JSBoolean.valueOf(current.has(key, depth + 1))
                : current.getWithReceiver(key, receiver, depth + 1);
    }

    /**
     * Record that the realm prototype has been transferred onto this constant object. For internal use only - not
     * accessible from JavaScript.
     *
     * @return true when this call performed the transition, false when it was already set
     */
    public boolean markConstantPrototypeInitialized() {
        if ((objectFlags & CONSTANT_PROTOTYPE_INITIALIZED) != 0) {
            return false;
        }
        objectFlags |= CONSTANT_PROTOTYPE_INITIALIZED;
        return true;
    }

    /** Whether a key that is not in the shape under its name can be an index that this object has. */
    private boolean mayBeIndex(JSValue key) {
        return (storedElements != null || shape.hasIndexProperties()) && JSPropertyKey.toIndex(key) >= 0;
    }

    /**
     * Whether this object may have an own property whose key is an array index, as far as the array fast paths are
     * concerned (see {@link JSArray#hasFastElements()}). Every subclass that does not answer for itself answers true,
     * because exotic objects keep indexed properties outside the shape (string wrappers, typed arrays, arguments
     * objects) or run script to find them (proxies). An ordinary object has elements, or the index in its shape.
     *
     * @return false only when this object certainly has no indexed own property
     */
    boolean mayHaveIndexedProperties() {
        return storedElements != null || shape.hasIndexProperties() || getClass() != JSObject.class;
    }

    /** Move the functions of a property to a lower offset. The array can end before the values do. */
    private void moveAccessorFunctions(int from, int to) {
        if (from * 2 + 1 < accessorFunctions.length) {
            accessorFunctions[to * 2] = accessorFunctions[from * 2];
            accessorFunctions[to * 2 + 1] = accessorFunctions[from * 2 + 1];
        } else {
            clearAccessorFunctionsAt(to);
        }
    }

    /**
     * {@link #getOwnPropertyKeys()}, which subclasses override, as an array.
     */
    public JSPropertyKey[] ownPropertyKeys() {
        return getOwnPropertyKeys().toArray(new JSPropertyKey[0]);
    }

    /**
     * Prevent new properties from being added to this object. ES5.1 15.2.3.10
     */
    public void preventExtensions() {
        objectFlags |= NOT_EXTENSIBLE;
    }

    /**
     * Attempt to prevent extensions and report success. Ordinary objects always succeed.
     */
    public boolean preventExtensionsWithResult() {
        preventExtensions();
        return true;
    }

    private void putElement(int index, JSValue value) {
        if (storedElements == null) {
            storedElements = new ElementStore();
        }
        storedElements.put(index, value != null ? value : JSUndefined.INSTANCE);
    }

    private RareSlots rareSlots() {
        RareSlots slots = rareSlots;
        if (slots == null) {
            slots = new RareSlots();
            rareSlots = slots;
        }
        return slots;
    }

    /** Read an element in the ordinary way, without a property key if that is possible. */
    public final JSValue readElement(long index) {
        JSValue element = index >= 0 && index <= Integer.MAX_VALUE ? findElement((int) index) : null;
        return element != null ? element : get(JSPropertyKey.fromIndexString(index));
    }

    /**
     * Read an own property out of this object's physical storage, with no virtual dispatch.
     * <p>
     * Private on purpose: a {@code private} call cannot be overridden, so it is the only property read in the engine
     * that provably runs no script.
     *
     * @param key
     *            the property key
     * @return the stored descriptor, or {@code null} when the key is not in physical storage
     */
    private JSPropertyDescriptor readOwnPropertyFromStorage(JSPropertyKey key) {
        int offset = getOwnPropertyOffset(key);
        if (offset >= 0) {
            return descriptorAt(offset);
        }

        int index = storedElements == null ? -1 : key.toIndex();
        JSValue element = index >= 0 ? storedElements.get(index) : null;
        return element != null ? describeElement(element) : null;
    }

    /**
     * Drop every own property and the prototype link, ignoring configurability and extensibility.
     * <p>
     * Not a JavaScript operation and not reachable from script: this exists so {@link JSContext#close()} can release
     * the realm's global object, whose bindings are mostly non-configurable and so cannot be removed through
     * {@code delete}. An embedder that still holds the global object of a closed context holds an empty object rather
     * than the whole realm graph.
     */
    void releaseProperties() {
        shape = context.getRootShape();
        propertyValues = JSValue.NO_ARGS;
        accessorFunctions = null;
        storedElements = null;
        prototype = null;
    }

    /** Close the gap that a deleted property leaves in the accessor functions, which can end before the values do. */
    private void removeAccessorFunctionsAt(int offset) {
        int start = offset * 2;
        int moved = accessorFunctions.length - start - 2;
        if (moved >= 0) {
            System.arraycopy(accessorFunctions, start + 2, accessorFunctions, start, moved);
            accessorFunctions[start + moved] = null;
            accessorFunctions[start + moved + 1] = null;
        }
    }

    private void removeElement(int index) {
        storedElements.remove(index);
        if (storedElements.isEmpty()) {
            storedElements = null;
        }
    }

    /**
     * Remove the own property at an offset of the shape regardless of its attributes. With a shared shape, the later
     * values move down by one, as if the property had never been added. An object with a shape of its own keeps the
     * slot until enough properties have been removed to compact the shape (QuickJS: deleted &gt;= 8 and &gt;=
     * prop_count / 2).
     *
     * @param offset
     *            the offset of a live property
     */
    protected final void removeShapePropertyAt(int offset) {
        JSShape newShape = shape.withoutProperty(offset);
        if (newShape != null) {
            int last = newShape.getPropertyCount();
            JSValue[] values = propertyValues;
            for (int i = offset; i < last; i++) {
                values[i] = values[i + 1];
            }
            values[last] = null;
            if (accessorFunctions != null) {
                removeAccessorFunctionsAt(offset);
            }
            shape = newShape;
            return;
        }
        shape = shape.removeProperty(offset);
        // Set value to undefined (QuickJS does this)
        propertyValues[offset] = JSUndefined.INSTANCE;
        clearAccessorFunctionsAt(offset);
        if (shape.shouldCompact()) {
            compactProperties();
        }
    }

    /** Undo {@link #storeElement}. The value is null if there was no such element before. */
    public final void restoreElement(int index, JSValue value) {
        if (value != null) {
            putElement(index, value);
        } else {
            removeElement(index);
        }
    }

    /**
     * Seal this object: SetIntegrityLevel(O, sealed) ES2024 7.3.16, exactly what {@code Object.seal} does. Existing
     * properties stay writable.
     *
     * @return true when the object is sealed; false with a pending {@code TypeError}, or with the exception a proxy
     *         trap threw
     * @see #freeze()
     */
    public boolean seal() {
        return setIntegrityLevel(context, false);
    }

    /**
     * Set a property value by integer index.
     * <p>
     * This goes through the ordinary {@code [[Set]]} path. An earlier fast path wrote indices {@code >= 100} straight
     * into sparse backing storage, checking nothing — not {@code extensible}, not frozen or sealed, not an existing
     * descriptor's {@code writable}, not an accessor's setter, not the prototype chain. A frozen object could therefore
     * be given a new property and would then report {@code Object.isFrozen(o) === false} from JavaScript.
     * <p>
     * {@link JSArray#set(int, JSValue)} overrides this with a dense-storage fast path that does perform those checks,
     * so indexed writes to arrays are unaffected.
     *
     * @param index
     *            the array index
     * @param value
     *            the value to set
     */
    public void set(int index, JSValue value) {
        set(JSPropertyKey.fromIndex(index), value);
    }

    /**
     * Set a property value by property key.
     */
    public void set(JSPropertyKey key, JSValue value) {
        setInternal(key, value, this, true);
    }

    /**
     * Set a property value by string name.
     */
    public void set(String propertyName, JSValue value) {
        set(JSPropertyKey.fromString(propertyName), value);
    }

    private void setAccessorFunctionsAt(int offset, JSObject getter, JSObject setter) {
        int requiredLength = offset * 2 + 2;
        if (accessorFunctions == null) {
            accessorFunctions = new JSObject[Math.max(requiredLength, propertyValues.length * 2)];
        } else if (accessorFunctions.length < requiredLength) {
            accessorFunctions = Arrays.copyOf(accessorFunctions,
                    Math.max(requiredLength, accessorFunctions.length * 2));
        }
        accessorFunctions[offset * 2] = getter;
        accessorFunctions[offset * 2 + 1] = setter;
    }

    public void setCapturedStackTrace(JSStackTrace stackTrace) {
        rareSlots().capturedStackTrace = stackTrace;
    }

    /**
     * Set the constructor type internal slot. This is for internal use only - not accessible from JavaScript.
     */
    public void setConstructorType(JSConstructorType type) {
        constructorType = type;
    }

    /** [[Set]] for an element that this object has. */
    private boolean setElement(JSPropertyKey key, JSValue value, JSObject receiver, boolean throwOnFailure) {
        if ((objectFlags & FROZEN) != 0) {
            return failSet(key, throwOnFailure);
        }
        if (receiver != this) {
            return setOnReceiver(key, value, receiver, throwOnFailure);
        }
        putElement(key.toIndex(), value);
        if (this instanceof JSArguments arguments) {
            arguments.storeParameter(key, value);
        }
        return true;
    }

    /**
     * Set the [IsHTMLDDA] internal slot.
     */
    public void setHTMLDDA(boolean htmlDDA) {
        objectFlags = (byte) (htmlDDA ? objectFlags | HTML_DDA : objectFlags & ~HTML_DDA);
    }

    /**
     * Mark this object as an immutable prototype exotic object. Per ES2024 9.4.7, [[SetPrototypeOf]] always returns
     * false unless the new prototype is the same as the current one. Used for Object.prototype.
     */
    public void setImmutablePrototype() {
        objectFlags |= IMMUTABLE_PROTOTYPE;
    }

    public final void setInstancePlan(InstancePlan instancePlan) {
        rareSlots().instancePlan = instancePlan;
    }

    /**
     * SetIntegrityLevel(O, level) ES2024 7.3.16.
     *
     * @param context
     *            the context of the running code, whose realm a TypeError is created in; this object may belong to
     *            another realm
     * @param frozenLevel
     *            true for "frozen", false for "sealed"
     * @return true on success; false with a pending exception
     */
    public boolean setIntegrityLevel(JSContext context, boolean frozenLevel) {
        String operation = frozenLevel ? "freeze" : "seal";
        // Step 3: Let status be ? O.[[PreventExtensions]]().
        if (!preventExtensionsWithResult()) {
            if (!context.hasPendingException()) {
                context.throwTypeError(this instanceof JSProxy
                        ? "'preventExtensions' on proxy: trap returned falsish"
                        : "Cannot " + operation);
            }
            return false;
        }
        if (context.hasPendingException()) {
            return false;
        }
        // Step 5: Let keys be ? O.[[OwnPropertyKeys]](). The flags tell the attributes of the elements.
        List<JSPropertyKey> keys = isPlain() || this instanceof JSArray
                ? Stream.of(shape.getPropertyKeys()).filter(key -> !isPrivateSymbolKey(key)).toList()
                : getOwnPropertyKeys();
        if (context.hasPendingException()) {
            return false;
        }
        for (JSPropertyKey key : keys) {
            // Sealing defines { [[Configurable]]: false } outright; freezing reads each descriptor first, to leave an
            // accessor's [[Writable]] absent.
            JSPropertyDescriptor descriptor = new JSPropertyDescriptor();
            descriptor.setConfigurable(false);
            if (frozenLevel) {
                JSPropertyDescriptor currentDescriptor = getOwnPropertyDescriptor(key);
                if (context.hasPendingException()) {
                    return false;
                }
                if (currentDescriptor == null) {
                    continue;
                }
                if (!currentDescriptor.isAccessorDescriptor()) {
                    descriptor.setWritable(false);
                }
            }
            // DefinePropertyOrThrow(O, k, desc)
            if (!defineProperty(key, descriptor)) {
                if (!context.hasPendingException()) {
                    if (this instanceof JSTypedArray) {
                        context.throwTypeError("Cannot " + operation + " array buffer views with elements");
                    } else {
                        throwDefinePropertyFailure(context, key);
                    }
                }
                return false;
            }
            if (context.hasPendingException()) {
                return false;
            }
        }
        objectFlags |= frozenLevel ? SEALED | FROZEN : SEALED;
        return true;
    }

    private boolean setInternal(JSPropertyKey key, JSValue value, JSObject receiver, boolean throwOnFailure) {
        if (storedElements != null && !(this instanceof JSArray) && hasPlainElement(key)) {
            return setElement(key, value, receiver, throwOnFailure);
        }
        // Check if property already exists
        int offset = getOwnPropertyOffset(key);
        if (offset >= 0) {
            int flags = shape.getFlagsAt(offset);

            if ((flags & JSShape.ACCESSOR) != 0) {
                return callSetter(key, receiver, setterAt(offset), value, throwOnFailure);
            }

            if ((flags & JSShape.WRITABLE) == 0 || (objectFlags & FROZEN) != 0) {
                return failSet(key, throwOnFailure);
            }

            if (receiver != this) {
                return setOnReceiver(key, value, receiver, throwOnFailure);
            }

            propertyValues[offset] = value;
            shape.onValueReplaced();
            if (this instanceof JSArguments arguments) {
                arguments.storeParameter(key, value);
            }
            return true;
        }
        if (this instanceof JSStringObject string && string.isCharacterIndex(key)) {
            return failSet(key, throwOnFailure);
        }

        // Property doesn't exist on own object - walk prototype chain for setters/writability checks.
        // Per ES spec 9.1.9.1 OrdinarySet, if a prototype is an exotic object, delegate to its [[Set]].
        // Prototype chains are acyclic (setPrototypeChecked refuses a cycle), so the walk needs no visited set;
        // it allocated one, and boxed every prototype into it, on every store of a new property.
        JSObject ancestor = prototype;
        while (ancestor != null) {
            if (ancestor instanceof JSProxy proxy) {
                return proxy.set(key, value, receiver, throwOnFailure);
            }
            if (ancestor instanceof JSStringObject string && string.isCharacterIndex(key)) {
                return failSet(key, throwOnFailure);
            }
            if (ancestor instanceof JSModuleNamespace namespace) {
                return throwOnFailure && namespace.setWithReceiverAndException(key, value, receiver);
            }
            // TypedArray has exotic [[Set]] for canonical numeric index keys
            if (ancestor instanceof JSTypedArray typedArray) {
                boolean result = typedArray.setWithResult(key, value, (JSValue) receiver);
                if (!result && throwOnFailure && !context.hasPendingException()) {
                    return failSet(key, true);
                }
                return result;
            }
            int prototypeOffset = ancestor.getOwnPropertyOffset(key);
            if (prototypeOffset >= 0) {
                int prototypeFlags = ancestor.shape.getFlagsAt(prototypeOffset);
                if ((prototypeFlags & JSShape.ACCESSOR) != 0) {
                    return ancestor.callSetter(key, receiver, ancestor.setterAt(prototypeOffset), value,
                            throwOnFailure);
                }
                if ((prototypeFlags & JSShape.WRITABLE) == 0) {
                    return failSet(key, throwOnFailure);
                }
                break;
            }
            if (ancestor.mayHaveIndexedProperties() && ancestor.hasPlainElement(key)) {
                if ((ancestor.objectFlags & FROZEN) != 0) {
                    return failSet(key, throwOnFailure);
                }
                break;
            }
            ancestor = ancestor.prototype;
        }

        return setOnReceiver(key, value, receiver, throwOnFailure);
    }

    private boolean setOnReceiver(JSPropertyKey key, JSValue value, JSObject receiver, boolean throwOnFailure) {
        if (receiver instanceof JSModuleNamespace namespace) {
            return throwOnFailure && namespace.setWithReceiverAndException(key, value, namespace);
        }
        // A plain object storing a new property on itself: setInternal has already found no own property, so step 2c's
        // descriptor lookup can only answer "none". CreateDataProperty adds the property then.
        if (receiver == this && isPlain()) {
            if ((objectFlags & NOT_EXTENSIBLE) != 0) {
                return failAddProperty(key, throwOnFailure);
            }
            int index = key.toIndex();
            if (index >= 0) {
                putElement(index, value);
            } else {
                addOwnDataProperty(key, value, JSShape.DEFAULT_DATA);
            }
            return true;
        }

        // ES2024 OrdinarySetWithOwnDescriptor steps 2c-2e:
        // Use the virtual [[GetOwnPropertyDescriptor]] and [[DefineOwnProperty]]
        // methods on the receiver so that proxy traps are correctly invoked when
        // the receiver is a Proxy object.

        // Step 2c: Let existingDescriptor be ? Receiver.[[GetOwnPropertyDescriptor]](P).
        // Exception identity, not just presence: a pre-existing pending exception must not mask a
        // new one raised by the receiver's [[GetOwnPropertyDescriptor]] trap.
        JSValue exceptionBeforeLookup = context.getPendingException();
        JSPropertyDescriptor existingDescriptor = receiver.getOwnPropertyDescriptor(key);
        JSValue exceptionAfterLookup = context.getPendingException();
        if (exceptionAfterLookup != null && exceptionAfterLookup != exceptionBeforeLookup) {
            return false;
        }

        if (existingDescriptor != null) {
            // Step 2d.i: If IsAccessorDescriptor(existingDescriptor), return false.
            if (existingDescriptor.isAccessorDescriptor()) {
                return failSet(key, throwOnFailure);
            }
            // Step 2d.ii: If existingDescriptor.[[Writable]] is false, return false.
            if (!existingDescriptor.isWritable()) {
                return failSet(key, throwOnFailure);
            }
            // Step 2d.iii-iv: Let valueDesc be { [[Value]]: V }.
            // Return ? Receiver.[[DefineOwnProperty]](P, valueDesc).
            JSPropertyDescriptor valueDescriptor = new JSPropertyDescriptor();
            valueDescriptor.setValue(value);
            return receiver.defineProperty(key, valueDescriptor) || receiver.failDefine(key, throwOnFailure);
        }

        // Step 2e: CreateDataProperty(Receiver, P, V).
        // Read the flag rather than the virtual isExtensible(), which on a Proxy receiver would run an isExtensible
        // trap the specification does not call here. For an ordinary object the flag is authoritative; a proxy's own
        // flag stays clear, so its defineProperty trap does the extensibility check instead.
        if ((receiver.objectFlags & NOT_EXTENSIBLE) != 0) {
            return failAddProperty(key, throwOnFailure);
        }
        return receiver.createDataProperty(key, value) || receiver.failDefine(key, throwOnFailure);
    }

    /**
     * Set the [[PrimitiveValue]] internal slot. This is for internal use only - not accessible from JavaScript.
     */
    public void setPrimitiveValue(JSValue value) {
        rareSlots().primitiveValue = value;
    }

    /**
     * Directly set a private field value on this object, bypassing ordinary [[Set]] extensibility/frozen checks.
     * Private elements are internal slots and are not affected by Object.freeze()/Object.seal().
     */
    public void setPrivatePropertyDirect(JSPropertyKey key, JSValue value) {
        int offset = getOwnPropertyOffset(key);
        if (offset >= 0) {
            if ((shape.getFlagsAt(offset) & JSShape.ACCESSOR) == 0) {
                propertyValues[offset] = value;
            }
            return;
        }
        set(key, value);
    }

    public void setPrototype(JSObject prototype) {
        this.prototype = prototype;
    }

    /**
     * Set the prototype following ES spec invariants (QuickJS JS_SetPrototypeInternal). Checks: same prototype (no-op),
     * extensibility, and circular chain.
     *
     * @param prototype
     *            The new prototype (null for Object.prototype = null)
     * @return SetPrototypeResult indicating success or failure reason
     */
    public SetPrototypeResult setPrototypeChecked(JSObject prototype) {
        // Same prototype - no change needed
        if (this.prototype == prototype) {
            return SetPrototypeResult.SUCCESS;
        }

        // Immutable prototype exotic objects (e.g., Object.prototype) always reject
        if ((objectFlags & IMMUTABLE_PROTOTYPE) != 0) {
            return SetPrototypeResult.NOT_EXTENSIBLE;
        }

        // Non-extensible objects cannot have their prototype changed
        if ((objectFlags & NOT_EXTENSIBLE) != 0) {
            return SetPrototypeResult.NOT_EXTENSIBLE;
        }

        // Check for circular prototype chain
        // ES2024 10.1.2 OrdinarySetPrototypeOf step 8
        if (isInPrototypeChainOf(prototype)) {
            return SetPrototypeResult.CIRCULAR;
        }

        this.prototype = prototype;
        return SetPrototypeResult.SUCCESS;
    }

    /** The setter of the accessor property at an offset, whose functions {@link #accessorFunctions} holds. */
    private JSObject setterAt(int offset) {
        return accessorFunctions[offset * 2 + 1];
    }

    private boolean setWithPrimitiveReceiver(JSPropertyKey key, JSValue value, JSValue primitiveReceiver) {
        // Walk the prototype chain of this (the boxed object) looking for setters.
        // Per QuickJS JS_SetPropertyInternal: when this_obj is not an object,
        // traverse the prototype chain. If a Proxy is in the chain, delegate
        // to its set trap. If a setter is found, call it with the primitive receiver.
        // Otherwise return false (caller throws TypeError in strict mode).
        // Prototype chains are acyclic, so the walk needs no visited set.
        JSObject current = this;
        while (current != null) {
            // Proxy in the chain: delegate to its set trap with primitive receiver
            if (current instanceof JSProxy proxy) {
                return proxy.proxySetWithReceiver(key, value, primitiveReceiver);
            }
            int propertyOffset = current.getOwnPropertyOffset(key);
            if (propertyOffset >= 0) {
                int flags = current.shape.getFlagsAt(propertyOffset);
                if ((flags & JSShape.ACCESSOR) != 0) {
                    JSObject setter = current.setterAt(propertyOffset);
                    if (setter != null) {
                        // Exception identity, not just presence: testing only the flag reported
                        // success whenever an exception was already pending on entry, which
                        // swallowed the setter's own failure.
                        JSValue exceptionBefore = context == null ? null : context.getPendingException();
                        JSCall.call(context, setter, primitiveReceiver, value);
                        JSValue exceptionAfter = context == null ? null : context.getPendingException();
                        return exceptionAfter == null || exceptionAfter == exceptionBefore;
                    }
                    // Accessor without setter
                    return false;
                }
                // A data property, writable or not: a writable one would need to be defined on the receiver,
                // but receiver is not an object, so return false
                return false;
            }
            current = current.prototype;
        }
        // No property found in prototype chain - would need to define on receiver,
        // but receiver is not an object, so return false
        return false;
    }

    public boolean setWithReceiverAndException(JSPropertyKey key, JSValue value, JSObject receiver) {
        return setInternal(key, value, receiver, true);
    }

    public boolean setWithResult(JSPropertyKey key, JSValue value) {
        return setInternal(key, value, this, false);
    }

    public boolean setWithResult(JSPropertyKey key, JSValue value, JSObject receiver) {
        return setInternal(key, value, receiver, false);
    }

    /**
     * Set with result, accepting any JSValue as receiver. Per ES spec, [[Set]](P, V, Receiver) accepts any ECMAScript
     * language value as Receiver. When receiver is not an object, OrdinarySet returns false (cannot create properties
     * on non-objects). Subclasses (e.g. TypedArray) may override for spec-specific behavior.
     */
    public boolean setWithResult(JSPropertyKey key, JSValue value, JSValue receiver) {
        if (receiver instanceof JSObject objectReceiver) {
            return setWithResult(key, value, objectReceiver);
        }
        // Per QuickJS JS_SetPropertyInternal: when receiver (this_obj) is not an object,
        // traverse the prototype chain looking for setters. If a setter is found,
        // call it with the primitive receiver. Otherwise return false.
        return setWithPrimitiveReceiver(key, value, receiver);
    }

    /**
     * Give the own property at an offset a complete descriptor's attributes and value or functions.
     *
     * @param offset
     *            the offset of a live property
     * @param descriptor
     *            the descriptor, complete
     */
    private void storeAt(int offset, JSPropertyDescriptor descriptor) {
        int flags = JSShape.flagsOf(descriptor);
        shape = shape.changeFlags(offset, flags);
        if ((flags & JSShape.ACCESSOR) != 0) {
            propertyValues[offset] = JSUndefined.INSTANCE;
            setAccessorFunctionsAt(offset, descriptor.getGetter(), descriptor.getSetter());
        } else {
            clearAccessorFunctionsAt(offset);
            JSValue value = descriptor.getValue();
            propertyValues[offset] = value != null ? value : JSUndefined.INSTANCE;
        }
        shape.onValueReplaced();
    }

    /** Store an element that {@link #acceptsElement} has allowed. */
    public final void storeElement(int index, JSValue value) {
        putElement(index, value);
    }

    /**
     * Whether an index with default attributes belongs to the {@linkplain #storedElements} rather than to the shape.
     */
    private boolean storesElements() {
        return isPlain() || this instanceof JSArguments;
    }

    /**
     * Whether the {@code in} operator finds a string or a symbol, if that is certain without running script.
     *
     * @return null when the ordinary lookup has to find out
     */
    public final JSBoolean testComputedProperty(JSValue key) {
        if (!(key instanceof JSString || key instanceof JSSymbol)) {
            int index = JSPropertyKey.toIndex(key);
            return index < 0 ? null : testElement(index);
        }
        Object rawKey = key instanceof JSString string ? string.value() : key;
        JSObject current = this;
        for (int depth = 0; depth < MAX_PROTOTYPE_DEPTH && current.isPlain(); depth++) {
            // Do not retain a missing name in the shared empty shape.
            if (current.shape.getPropertyCount() != 0 && current.shape.getPropertyOffsetByRawKey(rawKey) >= 0) {
                return JSBoolean.TRUE;
            }
            if (current.mayBeIndex(key)) {
                // A plan can have a store into a prototype with elements still to make, as for testElement.
                return depth == 0 ? testElement(JSPropertyKey.toIndex(key)) : null;
            }
            current = current.prototype;
            if (current == null) {
                return JSBoolean.FALSE;
            }
        }
        return null;
    }

    /**
     * Whether the {@code in} operator finds an index, if that is certain without running script.
     *
     * @param index
     *            the index, which must not be negative
     * @return null when the ordinary lookup has to find out
     */
    public final JSBoolean testElement(int index) {
        if (hasPlainElement(index)) {
            return JSBoolean.TRUE;
        }
        if (this instanceof JSArray ? !shape.hasIndexProperties() && !inheritsElements() : lacksElement()) {
            return JSBoolean.FALSE;
        }
        return null;
    }

    /**
     * Throw the TypeError V8 throws when DefinePropertyOrThrow on this object fails without an exception of its own.
     * <p>
     * The message follows the actual reason: "object is not extensible" only for an addition to a non-extensible
     * object, and "Cannot redefine property" only for a redefinition of an existing property. One fixed message for
     * every failure would give an untrue reason for the other case.
     *
     * @param context
     *            the context of the running code, whose realm the TypeError is created in; this object may belong to
     *            another realm
     * @param key
     *            the property key whose [[DefineOwnProperty]] returned false
     * @return the pending exception
     */
    public JSValue throwDefinePropertyFailure(JSContext context, JSPropertyKey key) {
        String keyName = key.toPropertyString();
        if (this instanceof JSProxy) {
            return context
                    .throwTypeError("'defineProperty' on proxy: trap returned falsish for property '" + keyName + "'");
        }
        // Probe without reading the property: a module namespace's descriptor reads the binding, which throws in
        // its temporal dead zone.
        boolean ownProperty = hasOwnProperty(key);
        if (!ownProperty && this instanceof JSTypedArray && key.isIndex()) {
            return context.throwTypeError("Invalid typed array index");
        }
        // Defining a property that does not exist fails only on a non-extensible object.
        if (!ownProperty) {
            return context.throwTypeError("Cannot define property " + keyName + ", object is not extensible");
        }
        return context.throwTypeError("Cannot redefine property: " + keyName);
    }

    /**
     * Convert to a {@link Map} of own enumerable and non-enumerable string-keyed properties, in property order. A
     * property that is null has a null value, and one that has no form in Java, such as undefined, is left out. Nested
     * objects convert too, each object once, so cycles and deep nests are safe.
     *
     * @see JavaObjectConverter
     */
    @Override
    public Object toJavaObject() {
        return JavaObjectConverter.convert(this);
    }

    @Override
    public String toString() {
        return "[object Object]";
    }

    /** Store an element into a plain object. Return false, with nothing changed, if that takes more. */
    public final boolean tryStoreElement(int index, JSValue value) {
        if (!acceptsElement(index)) {
            return false;
        }
        putElement(index, value);
        return true;
    }

    @Override
    public JSValueType type() {
        return JSValueType.OBJECT;
    }

    /**
     * Whether this object's {@code toString} is the realm's intrinsic {@code Object.prototype.toString}, as V8 asks: a
     * function a script assigned to {@code Object.prototype.toString} is not it.
     * <p>
     * Read as a data property along the prototype chain, so no accessor or Proxy trap runs: this is called while an
     * error is already being constructed. Before the realm's intrinsics exist there is nothing to compare against, and
     * the constructor-name shape is the better default for an ordinary object.
     *
     * @return true when the object inherits the intrinsic {@code Object.prototype.toString}
     */
    private boolean usesOrdinaryObjectToString() {
        return context.isObjectToStringIntrinsic(findDataPropertyForDiagnostics(JSPropertyKey.TO_STRING));
    }

    /**
     * The weak-collection entries naming this object as their key.
     *
     * @param create
     *            true to create the table when absent
     * @return the table, or {@code null} when absent and {@code create} is false
     * @see JSWeakEntryTable
     */
    public final JSWeakEntryTable weakEntries(boolean create) {
        RareSlots slots = rareSlots;
        if (slots == null) {
            if (!create) {
                return null;
            }
            slots = rareSlots();
        }
        if (slots.weakEntryTable == null && create) {
            slots.weakEntryTable = new JSWeakEntryTable();
        }
        return slots.weakEntryTable;
    }

    /**
     * What a read gives for an element that a plain object keeps as a reference.
     *
     * @return the element, or null if there is none or the receiver is no plain object
     */
    public static JSValue getReferenceElement(JSValue receiver, int index) {
        if (!(receiver instanceof JSObject object) || index < 0) {
            return null;
        }
        ElementStore own = object.storedElements;
        return own != null && object.getClass() == JSObject.class ? own.getReference(index) : null;
    }

    /**
     * What a read gives for an element that a plain object keeps unboxed.
     *
     * @return the number, or a value for which {@link JSArray#isDenseNumber} is false
     */
    public static double getUnboxedElement(JSValue receiver, int index) {
        if (!(receiver instanceof JSObject object) || index < 0) {
            return JSArray.HOLE;
        }
        ElementStore own = object.storedElements;
        return own != null && object.getClass() == JSObject.class ? own.getNumber(index) : JSArray.HOLE;
    }

    /** Whether an object or something on its prototype chain can have an element, or runs script to find out. */
    static boolean haveElements(JSObject first) {
        // A proxy answers for its own links. An object that inherits from a cycle counts as one with elements.
        JSObject link = first;
        for (int depth = 0; link != null; depth++) {
            if (depth >= MAX_PROTOTYPE_DEPTH || link.mayHaveIndexedProperties()) {
                return true;
            }
            link = link.prototype;
        }
        return false;
    }

    protected static boolean isLegacyFunctionPropertyAccessible(JSFunction currentFunction) {
        if (currentFunction instanceof JSBytecodeFunction bytecodeFunction) {
            return !bytecodeFunction.isStrict() && bytecodeFunction.isConstructor() && !bytecodeFunction.isArrow()
                    && !bytecodeFunction.isAsync() && !bytecodeFunction.isGenerator();
        }
        return false;
    }

    /** Whether a key is a private name, which no list of an object's properties contains. */
    static boolean isPrivateSymbolKey(JSPropertyKey key) {
        if (key == null || !key.isSymbol()) {
            return false;
        }
        return key.asSymbol().isPrivateName();
    }

    /** Overwrite an element that a plain object keeps unboxed. Return false if that takes more. */
    public static boolean replaceElement(JSValue receiver, int index, double value) {
        if (!(receiver instanceof JSObject object) || index < 0) {
            return false;
        }
        ElementStore own = object.storedElements;
        return own != null && object.getClass() == JSObject.class && (object.objectFlags & FROZEN) == 0
                && own.replaceNumber(index, value);
    }

    /** The same for an element that is a reference. */
    public static boolean replaceElement(JSValue receiver, int index, JSValue value) {
        if (!(receiver instanceof JSObject object) || index < 0) {
            return false;
        }
        ElementStore own = object.storedElements;
        return own != null && object.getClass() == JSObject.class && (object.objectFlags & FROZEN) == 0
                && own.replaceReference(index, value);
    }

    /** ECMAScript SameValue, including NaN equality and distinct signed zeroes. */
    public static boolean sameValue(JSValue x, JSValue y) {
        if (x == y) {
            return true;
        }
        if (x == null || y == null) {
            return false;
        }

        // SameValue compares by ECMAScript type first (not Java class).
        JSValueType xType = x.type();
        JSValueType yType = y.type();
        if (xType != yType) {
            return false;
        }

        return switch (xType) {
            case UNDEFINED, NULL -> true;
            case NUMBER -> {
                if (!(x instanceof JSNumber xNumber) || !(y instanceof JSNumber yNumber)) {
                    yield false;
                }
                double xValue = xNumber.value();
                double yValue = yNumber.value();
                if (Double.isNaN(xValue) && Double.isNaN(yValue)) {
                    yield true;
                }
                yield Double.doubleToRawLongBits(xValue) == Double.doubleToRawLongBits(yValue);
            }
            case STRING ->
                (x instanceof JSString xString && y instanceof JSString yString) && xString.hasSameText(yString);
            case BOOLEAN -> (x instanceof JSBoolean xBoolean && y instanceof JSBoolean yBoolean)
                    && xBoolean.value() == yBoolean.value();
            case BIGINT -> (x instanceof JSBigInt xBigInt && y instanceof JSBigInt yBigInt)
                    && xBigInt.value().equals(yBigInt.value());
            // Symbol, Object, and Function types are same-value only by identity.
            case SYMBOL, OBJECT, FUNCTION -> false;
        };
    }

    /**
     * A named own property on a shared, immutable shape. The shape identifies the slot, never the value or the getter.
     * Neither lookup can run script. Array indices can have separate storage and are excluded.
     *
     * @hidden
     */
    public static final class OwnProperty {
        private final boolean accessor;
        private final int offset;
        private final JSShape shape;

        private OwnProperty(JSShape shape, int offset) {
            this.shape = shape;
            this.offset = offset;
            accessor = (shape.getFlagsAt(offset) & JSShape.ACCESSOR) != 0;
        }

        public JSObject getter(JSObject object) {
            return accessor && object.getClass() == JSObject.class && object.shape == shape
                    ? object.getterAt(offset)
                    : null;
        }

        public JSValue value(JSObject object) {
            return !accessor && object.getClass() == JSObject.class && object.shape == shape
                    ? object.propertyValues[offset]
                    : null;
        }

        public static OwnProperty find(JSContext context, JSObject object, JSPropertyKey key) {
            if (object.getClass() != JSObject.class || object.context != context || !object.shape.isShared()
                    || !key.isString() || key.toArrayIndex() >= 0) {
                return null;
            }
            int offset = object.shape.getPropertyOffset(key);
            return offset < 0 ? null : new OwnProperty(object.shape, offset);
        }
    }

    /**
     * The slots only a few objects use, held out of line so that every other object is a reference smaller for each:
     * the stack trace captured on an error object, the [[PrimitiveValue]] of a wrapper object, the plan for the
     * instances of a constructor, and the {@code WeakMap}/{@code WeakSet} entries naming the object as their key.
     *
     * @see JSWeakEntryTable
     */
    private static final class RareSlots {
        private JSStackTrace capturedStackTrace;
        private InstancePlan instancePlan;
        private JSValue primitiveValue;
        private JSWeakEntryTable weakEntryTable;
    }

    public enum SetPrototypeResult {
        CIRCULAR,
        NOT_EXTENSIBLE,
        SUCCESS
    }
}
