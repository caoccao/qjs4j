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

/**
 * Represents a JavaScript property descriptor. Based on ECMAScript specification and QuickJS implementation.
 * <p>
 * A property can be either: - Data descriptor: has value and writable - Accessor descriptor: has getter and/or setter
 * <p>
 * Both types can have enumerable and configurable attributes.
 * <p>
 * A descriptor can be partial, so every field has a presence bit in {@link #flags} besides its value: a {@code HAS_}
 * bit says the field is specified, and for the three boolean attributes a second bit holds the value. A specified
 * getter or setter of {@code null} is an explicit {@code undefined}. The bits replaced four {@code Optional} fields and
 * a {@code JSUndefined} sentinel for "no getter": every descriptor allocated up to four {@code Optional} objects, and
 * the engine allocates one or more descriptors per property it defines.
 */
public final class JSPropertyDescriptor {
    private static final int CONFIGURABLE = 1 << 1;
    private static final int ENUMERABLE = 1 << 3;
    private static final int HAS_CONFIGURABLE = 1;
    private static final int HAS_ENUMERABLE = 1 << 2;
    private static final int HAS_GETTER = 1 << 7;
    private static final int HAS_SETTER = 1 << 8;
    private static final int HAS_VALUE = 1 << 6;
    private static final int HAS_WRITABLE = 1 << 4;
    private static final String TO_STRING_PREFIX = "JSPropertyDescriptor{";
    private static final int WRITABLE = 1 << 5;
    private int flags;
    private JSObject getter;
    private JSObject setter;
    private JSValue value;

    public JSPropertyDescriptor() {
        this.flags = 0;
        this.getter = null;
        this.setter = null;
        this.value = null;
    }

    /** Whether a partial descriptor can describe a data property with these fixed attributes. */
    public boolean acceptsDataAttributes(DataState state) {
        return !isAccessorDescriptor() && (!hasConfigurable() || isConfigurable() == state.isConfigurable())
                && (!hasEnumerable() || isEnumerable() == state.isEnumerable())
                && (!hasWritable() || isWritable() == state.isWritable());
    }

    /**
     * Complete this descriptor with default values for accessor.
     */
    public void completeAsAccessor() {
        flags |= HAS_GETTER | HAS_SETTER;
        completeAttributes();
    }

    /**
     * Complete this descriptor with default values. Used when defining a new property.
     */
    public void completeAsData() {
        if (!hasValue()) {
            setValue(JSUndefined.INSTANCE);
        }
        flags |= HAS_WRITABLE;
        completeAttributes();
    }

    /**
     * Unspecified boolean attributes default to false, which is what their clear value bits already say.
     */
    private void completeAttributes() {
        flags |= HAS_ENUMERABLE | HAS_CONFIGURABLE;
    }

    /**
     * Create a shallow copy from another descriptor, preserving only explicitly specified attributes.
     */
    public JSPropertyDescriptor copyFrom(JSPropertyDescriptor source) {
        if (source.hasValue()) {
            setValue(source.getValue());
        }
        if (source.hasWritable()) {
            setWritable(source.isWritable());
        }
        if (source.hasEnumerable()) {
            setEnumerable(source.isEnumerable());
        }
        if (source.hasConfigurable()) {
            setConfigurable(source.isConfigurable());
        }
        if (source.hasGetter()) {
            setGetter(source.getGetter());
        }
        if (source.hasSetter()) {
            setSetter(source.getSetter());
        }
        return this;
    }

    /**
     * The getter: a function or another callable object, such as a proxy of a function, or null when it is unspecified
     * or explicitly undefined ({@link #hasGetter()} tells which).
     */
    public JSObject getGetter() {
        return getter;
    }

    /**
     * The setter: a function or another callable object, such as a proxy of a function, or null when it is unspecified
     * or explicitly undefined ({@link #hasSetter()} tells which).
     */
    public JSObject getSetter() {
        return setter;
    }

    public JSValue getValue() {
        return value;
    }

    public boolean hasConfigurable() {
        return (flags & HAS_CONFIGURABLE) != 0;
    }

    public boolean hasEnumerable() {
        return (flags & HAS_ENUMERABLE) != 0;
    }

    public boolean hasGetter() {
        return (flags & HAS_GETTER) != 0;
    }

    public boolean hasSetter() {
        return (flags & HAS_SETTER) != 0;
    }

    public boolean hasValue() {
        return (flags & HAS_VALUE) != 0;
    }

    public boolean hasWritable() {
        return (flags & HAS_WRITABLE) != 0;
    }

    /**
     * Check if this is an accessor descriptor. An accessor descriptor has getter or setter attributes.
     */
    public boolean isAccessorDescriptor() {
        return (flags & (HAS_GETTER | HAS_SETTER)) != 0;
    }

    public boolean isConfigurable() {
        return (flags & CONFIGURABLE) != 0;
    }

    /**
     * Check if this is a data descriptor. A data descriptor has value or writable attributes.
     */
    public boolean isDataDescriptor() {
        return (flags & (HAS_VALUE | HAS_WRITABLE)) != 0;
    }

    /**
     * Check if descriptor is empty (no attributes set).
     */
    public boolean isEmpty() {
        return (flags & (HAS_VALUE | HAS_WRITABLE | HAS_ENUMERABLE | HAS_CONFIGURABLE | HAS_GETTER | HAS_SETTER)) == 0;
    }

    public boolean isEnumerable() {
        return (flags & ENUMERABLE) != 0;
    }

    /**
     * Check if this is a generic descriptor. A generic descriptor has neither data nor accessor attributes.
     */
    public boolean isGenericDescriptor() {
        return !isDataDescriptor() && !isAccessorDescriptor();
    }

    public boolean isWritable() {
        return (flags & WRITABLE) != 0;
    }

    /**
     * Merge attributes from another descriptor into this one. Only attributes explicitly specified in the other
     * descriptor are updated. Unspecified attributes in the other descriptor are left unchanged. Handles data↔accessor
     * descriptor type conversion by clearing the old type-specific attributes when switching types.
     */
    public void mergeFrom(JSPropertyDescriptor other) {
        // Handle data → accessor conversion: clear data attributes
        if ((other.hasGetter() || other.hasSetter()) && isDataDescriptor()) {
            flags &= ~(HAS_VALUE | HAS_WRITABLE | WRITABLE);
            value = null;
        }
        // Handle accessor → data conversion: clear accessor attributes
        if ((other.hasValue() || other.hasWritable()) && isAccessorDescriptor()) {
            flags &= ~(HAS_GETTER | HAS_SETTER);
            getter = null;
            setter = null;
        }
        if (other.hasValue()) {
            setValue(other.getValue());
        }
        if (other.hasWritable()) {
            setWritable(other.isWritable());
        }
        if (other.hasEnumerable()) {
            setEnumerable(other.isEnumerable());
        }
        if (other.hasConfigurable()) {
            setConfigurable(other.isConfigurable());
        }
        if (other.hasGetter()) {
            setGetter(other.getGetter());
        }
        if (other.hasSetter()) {
            setSetter(other.getSetter());
        }
    }

    public void setConfigurable(boolean configurable) {
        flags = setAttribute(flags, HAS_CONFIGURABLE, CONFIGURABLE, configurable);
    }

    public void setEnumerable(boolean enumerable) {
        flags = setAttribute(flags, HAS_ENUMERABLE, ENUMERABLE, enumerable);
    }

    /**
     * Specify the getter.
     *
     * @param getter
     *            the getter, which has to be callable, or null for an explicit {@code undefined}
     */
    public void setGetter(JSObject getter) {
        flags |= HAS_GETTER;
        this.getter = getter;
    }

    /**
     * Specify the setter.
     *
     * @param setter
     *            the setter, which has to be callable, or null for an explicit {@code undefined}
     */
    public void setSetter(JSObject setter) {
        flags |= HAS_SETTER;
        this.setter = setter;
    }

    /**
     * Specify the value.
     *
     * @param value
     *            the value; null leaves the value unspecified
     */
    public void setValue(JSValue value) {
        this.value = value;
        flags = value != null ? flags | HAS_VALUE : flags & ~HAS_VALUE;
    }

    public void setWritable(boolean writable) {
        flags = setAttribute(flags, HAS_WRITABLE, WRITABLE, writable);
    }

    public JSObject toDescriptorObject(JSContext context) {
        JSObject descriptorObject = context.createJSObject();

        if (isDataDescriptor()) {
            descriptorObject.createDataProperty(JSPropertyKey.VALUE,
                    getValue() != null ? getValue() : JSUndefined.INSTANCE);
            descriptorObject.createDataProperty(JSPropertyKey.WRITABLE, JSBoolean.valueOf(isWritable()));
        } else if (isAccessorDescriptor()) {
            descriptorObject.createDataProperty(JSPropertyKey.GET,
                    getGetter() != null ? getGetter() : JSUndefined.INSTANCE);
            descriptorObject.createDataProperty(JSPropertyKey.SET,
                    getSetter() != null ? getSetter() : JSUndefined.INSTANCE);
        }

        writeAttributes(descriptorObject, false);
        return descriptorObject;
    }

    /** FromPropertyDescriptor keeps absent fields absent in the descriptor passed to a proxy trap. */
    public JSObject toPartialDescriptorObject(JSContext context) {
        JSObject result = context.createJSObject();
        if (hasValue()) {
            result.createDataProperty(JSPropertyKey.VALUE, getValue());
        }
        if (hasWritable()) {
            result.createDataProperty(JSPropertyKey.WRITABLE, JSBoolean.valueOf(isWritable()));
        }
        if (hasGetter()) {
            result.createDataProperty(JSPropertyKey.GET, getGetter());
        }
        if (hasSetter()) {
            result.createDataProperty(JSPropertyKey.SET, getSetter());
        }
        writeAttributes(result, true);
        return result;
    }

    @Override
    public String toString() {
        StringBuilder builder = new StringBuilder(TO_STRING_PREFIX);
        if (hasValue()) {
            builder.append("value=").append(getValue()).append(", ");
        }
        if (hasWritable()) {
            builder.append("writable=").append(isWritable()).append(", ");
        }
        if (hasEnumerable()) {
            builder.append("enumerable=").append(isEnumerable()).append(", ");
        }
        if (hasConfigurable()) {
            builder.append("configurable=").append(isConfigurable()).append(", ");
        }
        if (hasGetter()) {
            builder.append("get=").append(getter != null ? "function" : "undefined").append(", ");
        }
        if (hasSetter()) {
            builder.append("set=").append(setter != null ? "function" : "undefined").append(", ");
        }
        if (builder.length() > TO_STRING_PREFIX.length()) {
            // Remove the trailing ", ".
            builder.setLength(builder.length() - 2);
        }
        builder.append("}");
        return builder.toString();
    }

    private void writeAttributes(JSObject object, boolean partial) {
        if (!partial || hasEnumerable()) {
            object.createDataProperty(JSPropertyKey.ENUMERABLE, JSBoolean.valueOf(isEnumerable()));
        }
        if (!partial || hasConfigurable()) {
            object.createDataProperty(JSPropertyKey.CONFIGURABLE, JSBoolean.valueOf(isConfigurable()));
        }
    }

    /**
     * Create an accessor descriptor.
     */
    public static JSPropertyDescriptor accessorDescriptor(JSObject getter, JSObject setter, AccessorState state) {
        JSPropertyDescriptor descriptor = new JSPropertyDescriptor();
        if (getter != null) {
            descriptor.setGetter(getter);
        }
        if (setter != null) {
            descriptor.setSetter(setter);
        }
        descriptor.setEnumerable(state.isEnumerable());
        descriptor.setConfigurable(state.isConfigurable());
        return descriptor;
    }

    /**
     * Create a data descriptor.
     */
    public static JSPropertyDescriptor dataDescriptor(JSValue value, DataState state) {
        JSPropertyDescriptor descriptor = new JSPropertyDescriptor();
        descriptor.setValue(value);
        descriptor.setWritable(state.isWritable());
        descriptor.setEnumerable(state.isEnumerable());
        descriptor.setConfigurable(state.isConfigurable());
        return descriptor;
    }

    /**
     * Create a default data descriptor (writable, enumerable, configurable).
     */
    public static JSPropertyDescriptor defaultData(JSValue value) {
        return dataDescriptor(value, DataState.All);
    }

    /** ToPropertyDescriptor's step for a getter or setter, which may be any callable object. */
    private static JSObject readAccessor(JSContext context, JSValue value, String kind) {
        if (value instanceof JSUndefined) {
            return null;
        }
        return value instanceof JSObject function && JSTypeChecking.isCallable(function)
                ? function
                : context.rejectTypeError(kind + " must be a function: " + JSCall.describeValue(value));
    }

    /**
     * ToPropertyDescriptor (ES2024 6.2.6.5).
     *
     * @param context
     *            the context of the running code
     * @param descriptorObject
     *            the object that describes the property
     * @return the descriptor, or null with an exception pending
     */
    public static JSPropertyDescriptor readDefinition(JSContext context, JSObject descriptorObject) {
        JSPropertyDescriptor descriptor = new JSPropertyDescriptor();
        JSValue enumerable = readField(context, descriptorObject, JSPropertyKey.ENUMERABLE);
        if (enumerable != null) {
            descriptor.setEnumerable(JSTypeChecking.isTruthy(enumerable));
        }
        JSValue configurable = readField(context, descriptorObject, JSPropertyKey.CONFIGURABLE);
        if (configurable != null) {
            descriptor.setConfigurable(JSTypeChecking.isTruthy(configurable));
        }
        descriptor.setValue(readField(context, descriptorObject, JSPropertyKey.VALUE));
        JSValue writable = readField(context, descriptorObject, JSPropertyKey.WRITABLE);
        if (writable != null) {
            descriptor.setWritable(JSTypeChecking.isTruthy(writable));
        }
        JSValue getter = readField(context, descriptorObject, JSPropertyKey.GET);
        if (getter != null) {
            descriptor.setGetter(readAccessor(context, getter, "Getter"));
        }
        JSValue setter = readField(context, descriptorObject, JSPropertyKey.SET);
        if (setter != null) {
            descriptor.setSetter(readAccessor(context, setter, "Setter"));
        }
        if (context.hasPendingException()) {
            return null;
        }
        if (descriptor.isAccessorDescriptor() && descriptor.isDataDescriptor()) {
            return context.rejectTypeError("Invalid property descriptor. Cannot both specify accessors and a value or "
                    + "writable attribute, " + JSCall.describeValue(descriptorObject));
        }
        return descriptor;
    }

    /**
     * Read a field of an object that describes a property, unless an earlier step failed.
     *
     * @return the value, or null when the object has no such field or an exception is pending
     */
    private static JSValue readField(JSContext context, JSObject descriptorObject, JSPropertyKey key) {
        if (context.hasPendingException() || !descriptorObject.has(key) || context.hasPendingException()) {
            return null;
        }
        JSValue value = descriptorObject.get(key);
        return context.hasPendingException() ? null : value;
    }

    private static int setAttribute(int flags, int presentBit, int valueBit, boolean value) {
        return value ? flags | presentBit | valueBit : (flags | presentBit) & ~valueBit;
    }

    public enum AccessorState {
        All(true, true),
        Configurable(false, true),
        Enumerable(true, false),
        None(false, false);

        private final boolean configurable;
        private final boolean enumerable;

        AccessorState(boolean enumerable, boolean configurable) {
            this.enumerable = enumerable;
            this.configurable = configurable;
        }

        public boolean isConfigurable() {
            return configurable;
        }

        public boolean isEnumerable() {
            return enumerable;
        }
    }

    public enum DataState {
        All(true, true, true),
        Configurable(false, false, true),
        ConfigurableWritable(true, false, true),
        Enumerable(false, true, false),
        EnumerableConfigurable(false, true, true),
        EnumerableWritable(true, true, false),
        None(false, false, false),
        Writable(true, false, false);

        private final boolean configurable;
        private final boolean enumerable;
        private final boolean writable;

        DataState(boolean writable, boolean enumerable, boolean configurable) {
            this.writable = writable;
            this.enumerable = enumerable;
            this.configurable = configurable;
        }

        public boolean isConfigurable() {
            return configurable;
        }

        public boolean isEnumerable() {
            return enumerable;
        }

        public boolean isWritable() {
            return writable;
        }

    }
}
