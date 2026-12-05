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

package com.caoccao.qjs4j.builtins.object;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.boxed.JSBigIntObject;
import com.caoccao.qjs4j.core.boxed.JSBooleanObject;
import com.caoccao.qjs4j.core.boxed.JSNumberObject;
import com.caoccao.qjs4j.core.boxed.JSStringObject;
import com.caoccao.qjs4j.core.boxed.JSSymbolObject;
import com.caoccao.qjs4j.core.function.JSCall;
import com.caoccao.qjs4j.core.property.PropertyDescriptor;
import com.caoccao.qjs4j.core.property.PropertyKey;
import com.caoccao.qjs4j.core.proxy.JSProxy;

import java.util.ArrayList;
import java.util.List;

/**
 * Implementation of Object constructor and static methods. Based on ES2020 Object specification.
 */
public final class ObjectConstructor {

    /**
     * Object.assign(target, ...sources) ES2024 19.1.2.1 Copies all enumerable own properties from one or more source
     * objects to a target object.
     */
    public static JSValue assign(JSContext context, JSValue thisArg, JSValue[] args) {
        if (args.length == 0) {
            return context.throwTypeError("Cannot convert undefined or null to object");
        }

        // Step 1: Let to be ToObject(target)
        JSValue targetValue = args[0];
        if (targetValue.isNullOrUndefined()) {
            return context.throwTypeError("Cannot convert undefined or null to object");
        }
        JSObject target = JSTypeConversions.toObject(context, targetValue);
        if (target == null) {
            return context.throwTypeError("Cannot convert undefined or null to object");
        }

        // Step 4: For each source
        for (int i = 1; i < args.length; i++) {
            JSValue source = args[i];
            if (source.isNullOrUndefined()) {
                continue;
            }

            // Step 4b: Let from be ToObject(nextSource)
            JSObject sourceObj = JSTypeConversions.toObject(context, source);
            if (sourceObj == null) {
                continue;
            }

            // Step 4b.ii: Let keys be from.[[OwnPropertyKeys]]()
            List<PropertyKey> keys = sourceObj.getOwnPropertyKeys();
            for (PropertyKey key : keys) {
                // Step 4c.i / 4c.iii: enumerable own property? Only that bit is needed.
                if (!sourceObj.isOwnPropertyEnumerable(key)) {
                    continue;
                }

                // Step 4c.iii.1: Let propValue be Get(from, nextKey)
                JSValue propValue = sourceObj.get(key);
                if (context.hasPendingException()) {
                    return JSUndefined.INSTANCE;
                }

                // Step 4c.iii.3: Perform ? Set(to, nextKey, propValue, true)
                boolean setSuccess = target.setWithResult(key, propValue);
                if (context.hasPendingException()) {
                    return JSUndefined.INSTANCE;
                }
                if (!setSuccess) {
                    return context.throwTypeError("Cannot assign to read only property '" + key.toPropertyString()
                            + "' of object '#<Object>'");
                }
            }
        }

        return target;
    }

    /**
     * Object(value) ES2020 19.1.1.1 When called as a function, creates a wrapper object for the given value. - For
     * null/undefined, returns a new empty object - For primitives (number, string, boolean, symbol, bigint), returns a
     * wrapper object - For objects, returns the object itself
     */
    public static JSValue call(JSContext context, JSValue thisArg, JSValue[] args) {
        JSValue newTarget = context.getConstructorNewTarget();
        if (newTarget != null) {
            // The active function is the realm's %Object%, not whatever the global binding holds now.
            JSValue objectConstructor = context.getIntrinsicGlobal(JSObject.NAME);
            if (newTarget != objectConstructor) {
                JSObject newObject = new JSObject(context);
                if (newTarget instanceof JSObject newTargetObject) {
                    if (!context.transferPrototypeFromConstructor(newObject, newTargetObject)) {
                        if (context.hasPendingException()) {
                            return JSUndefined.INSTANCE;
                        }
                        context.transferPrototype(newObject, JSObject.NAME);
                    }
                } else {
                    context.transferPrototype(newObject, JSObject.NAME);
                }
                return newObject;
            }
        }

        // If no argument or undefined/null, return new empty object
        if (args.length == 0 || args[0].isNullOrUndefined()) {
            return context.createJSObject();
        }

        JSValue value = args[0];

        // If already an object, return it as-is
        if (value instanceof JSObject) {
            return value;
        }

        // Get global object for accessing constructor prototypes
        JSObject global = context.getGlobalObject();

        // Wrap primitive values in their respective object wrappers
        if (value instanceof JSNumber num) {
            JSNumberObject jsNumberObject = new JSNumberObject(context, num);
            context.transferPrototype(jsNumberObject, JSNumberObject.NAME);
            return jsNumberObject;
        }

        if (value instanceof JSString str) {
            JSStringObject jsStringObject = new JSStringObject(context, str);
            context.transferPrototype(jsStringObject, JSString.NAME);
            return jsStringObject;
        }

        if (value instanceof JSBoolean bool) {
            JSBooleanObject jsBooleanObject = new JSBooleanObject(context, bool);
            context.transferPrototype(jsBooleanObject, JSBoolean.NAME);
            return jsBooleanObject;
        }

        if (value instanceof JSSymbol jsSymbol) {
            JSSymbolObject jsSymbolObject = new JSSymbolObject(context, jsSymbol);
            context.transferPrototype(jsSymbolObject, JSSymbol.NAME);
            return jsSymbolObject;
        }

        if (value instanceof JSBigInt bigInt) {
            JSBigIntObject jsBigIntObject = new JSBigIntObject(context, bigInt);
            context.transferPrototype(jsBigIntObject, JSBigInt.NAME);
            return jsBigIntObject;
        }

        // For any other value, return new empty object
        return context.createJSObject();
    }

    /**
     * Object.create(proto, propertiesObject) ES2020 19.1.2.2 Creates a new object with the specified prototype object.
     */
    public static JSValue create(JSContext context, JSValue thisArg, JSValue[] args) {
        if (args.length == 0) {
            return context.throwTypeError("Object prototype may only be an Object or null: undefined");
        }
        JSValue firstArg = args[0];
        JSObject proto = null;
        if (!firstArg.isNull()) {
            if (firstArg instanceof JSObject jsObject) {
                proto = jsObject;
            } else {
                return context.throwTypeError("Object prototype may only be an Object or null: "
                        + JSTypeConversions.toJavaString(context, firstArg));
            }
        }
        // Create new object
        JSObject newObj = new JSObject(context);
        newObj.setPrototype(proto);
        // null prototype is allowed - object stays with null prototype

        // Handle propertiesObject parameter (args[1]) if present
        // ES2024 19.1.2.2 step 3: ObjectDefineProperties(obj, Properties)
        if (args.length > 1 && !(args[1] instanceof JSUndefined)) {
            JSObject propsObj = JSTypeConversions.toObject(context, args[1]);
            if (propsObj == null) {
                return context.throwTypeError("Cannot convert undefined or null to object");
            }

            return defineProperties(context, newObj, propsObj, true);
        }

        return newObj;
    }

    private static JSValue defineProperties(JSContext context, JSObject target, JSObject properties,
            boolean freshObject) {
        for (PropertyKey key : properties.getOwnPropertyKeys()) {
            PropertyDescriptor own = properties.getOwnPropertyDescriptor(key);
            if (own == null || !own.isEnumerable()) {
                continue;
            }
            JSValue value = properties.get(key);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            if (!(value instanceof JSObject descriptorObject)) {
                return context.throwTypeError("Property descriptor must be an object");
            }
            PropertyDescriptor descriptor = toPropertyDescriptor(context, descriptorObject);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            if (!target.defineProperty(key, descriptor) && !freshObject) {
                if (!context.hasPendingException()) {
                    target.throwDefinePropertyFailure(context, key);
                }
                return JSUndefined.INSTANCE;
            }
        }
        return target;
    }

    /**
     * Object.defineProperties(obj, props) ES5.1 15.2.3.7 Defines new or modifies existing properties directly on an
     * object, returning the object.
     */
    public static JSValue defineProperties(JSContext context, JSValue thisArg, JSValue[] args) {
        if (args.length < 2) {
            return context.throwTypeError("Object.defineProperties requires 2 arguments");
        }

        if (!(args[0] instanceof JSObject obj)) {
            return context.throwTypeError("Object.defineProperties called on non-object");
        }

        // Step 2: Let props be ? ToObject(Properties)
        JSValue propsArg = args[1];
        if (propsArg.isNullOrUndefined()) {
            return context.throwTypeError("Cannot convert undefined or null to object");
        }
        JSObject props;
        if (propsArg instanceof JSObject propsObj) {
            props = propsObj;
        } else {
            props = JSTypeConversions.toObject(context, propsArg);
            if (props == null) {
                return context.throwTypeError("Cannot convert to object");
            }
        }

        return defineProperties(context, obj, props, false);
    }

    /**
     * Object.entries(obj) ES2024 20.1.2.5 / EnumerableOwnProperties (7.3.25) Returns an array of a given object's own
     * enumerable string-keyed [key, value] pairs.
     */
    public static JSValue entries(JSContext context, JSValue thisArg, JSValue[] args) {
        return enumerableOwnProperties(context, args, EnumerableKind.ENTRY);
    }

    private static JSValue enumerableOwnProperties(JSContext context, JSValue[] args, EnumerableKind kind) {
        JSValue target = JSValue.argumentOrUndefined(args, 0);
        JSObject obj = objectArgument(context, target);
        if (obj == null) {
            return objectArgumentError(context, target);
        }

        boolean ordinaryObject = obj.getClass() == JSObject.class;
        JSValue[] fastResult = null;
        if (kind == EnumerableKind.VALUE) {
            fastResult = obj.enumerableStringPropertyValuesFastPath();
        } else if (kind == EnumerableKind.KEY && ordinaryObject) {
            fastResult = obj.enumerableStringKeyValuesFastPath();
        }
        if (fastResult != null) {
            return context.createJSArray(fastResult, ordinaryObject);
        }

        List<PropertyKey> propertyKeys = obj.getOwnPropertyKeys();
        boolean pairs = kind == EnumerableKind.ENTRY;
        if (!pairs && context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        JSArray entries = pairs ? context.createJSArray() : null;
        List<JSValue> values = pairs ? null : new ArrayList<>();
        for (PropertyKey key : propertyKeys) {
            if (key.isSymbol()) {
                continue;
            }
            boolean enumerable = obj.isOwnPropertyEnumerable(key);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            if (enumerable) {
                JSValue value = kind == EnumerableKind.KEY ? new JSString(key.toPropertyString()) : obj.get(key);
                if (context.hasPendingException()) {
                    return JSUndefined.INSTANCE;
                }
                if (entries != null) {
                    JSArray entry = context.createJSArray(2);
                    entry.set(0, new JSString(key.toPropertyString()));
                    entry.set(1, value);
                    entries.push(entry);
                } else {
                    values.add(value);
                }
            }
        }
        return entries != null ? entries : context.createJSArray(values.toArray(JSValue.NO_ARGS), true);
    }

    /**
     * Object.freeze(obj) ES2024 20.1.2.6 / SetIntegrityLevel (7.3.16) with level "frozen". Following QuickJS
     * js_object_seal() implementation with freeze_flag=1.
     */
    public static JSValue freeze(JSContext context, JSValue thisArg, JSValue[] args) {
        return ObjectIntegrity.FREEZE.apply(context, args);
    }

    /**
     * Object.fromEntries(iterable) ES2024 20.1.2.8 / AddEntriesFromIterable (7.4.38) Creates an object from an iterable
     * of key-value pairs.
     */
    public static JSValue fromEntries(JSContext context, JSValue thisArg, JSValue[] args) {
        if (args.length == 0) {
            return context.throwTypeError("Object.fromEntries requires an iterable argument");
        }

        JSValue iterable = args[0];
        if (iterable.isNullOrUndefined()) {
            return context.throwTypeError("Object.fromEntries requires an iterable argument");
        }

        return ObjectEntries.collect(context, iterable, null);
    }

    /**
     * Object.getOwnPropertyDescriptor(obj, prop) ES2015 19.1.2.6 Returns a property descriptor for an own property of
     * an object.
     */
    public static JSValue getOwnPropertyDescriptor(JSContext context, JSValue thisArg, JSValue[] args) {
        return withObjectArgument(context, args, ObjectConstructor::ownDescriptor);
    }

    /**
     * Object.getOwnPropertyDescriptors(obj) ES2017 19.1.2.7 Returns all own property descriptors of an object.
     */
    public static JSValue getOwnPropertyDescriptors(JSContext context, JSValue thisArg, JSValue[] args) {
        return withObjectArgument(context, args, ObjectConstructor::ownDescriptors);
    }

    /**
     * Object.getOwnPropertyNames(obj) ES2015 19.1.2.8 Returns an array of all own property names (including
     * non-enumerable).
     */
    public static JSValue getOwnPropertyNames(JSContext context, JSValue thisArg, JSValue[] args) {
        return ownPropertyKeys(context, args, false);
    }

    /**
     * Object.getOwnPropertySymbols(obj) ES2015 19.1.2.9 Returns an array of all own symbol properties.
     */
    public static JSValue getOwnPropertySymbols(JSContext context, JSValue thisArg, JSValue[] args) {
        return ownPropertyKeys(context, args, true);
    }

    /**
     * Object.getPrototypeOf(obj) ES2020 19.1.2.9 Returns the prototype of the specified object.
     */
    public static JSValue getPrototypeOf(JSContext context, JSValue thisArg, JSValue[] args) {
        return withObjectArgument(context, args, (ctx, object, arguments) -> prototypeOf(object));
    }

    /**
     * Object.groupBy(items, callbackFn) ES2024 20.1.2.11 Groups array elements by a key returned from the callback
     * function.
     */
    public static JSValue groupBy(JSContext context, JSValue thisArg, JSValue[] args) {
        if (args.length < 2) {
            return context.throwTypeError("Object.groupBy requires 2 arguments");
        }

        JSValue items = args[0];
        if (items.isNullOrUndefined()) {
            return context.throwTypeError("Cannot read properties of "
                    + (items instanceof JSNull ? "null" : "undefined") + " (reading 'Symbol(Symbol.iterator)')");
        }

        if (!JSTypeChecking.isCallable(args[1])) {
            return context.throwTypeError("Second argument must be a function");
        }
        return ObjectEntries.collect(context, items, args[1]);
    }

    /**
     * Object.hasOwn(obj, prop) ES2022 20.1.2.10 Static method to check if an object has a property as its own property.
     */
    public static JSValue hasOwn(JSContext context, JSValue thisArg, JSValue[] args) {
        return withObjectArgument(context, args, ObjectConstructor::hasOwnKey);
    }

    private static JSValue hasOwnKey(JSContext context, JSObject obj, JSValue[] args) {
        if (args.length < 2) {
            return JSBoolean.FALSE;
        }

        // Step 2: Let P be ? ToPropertyKey(property) - supports symbols
        PropertyKey key = PropertyKey.fromValue(context, args[1]);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }

        return JSBoolean.valueOf(obj.hasOwnProperty(key));
    }

    /**
     * Object.hasOwnProperty(obj, prop) This is actually Object.prototype.hasOwnProperty, but we implement it here.
     */
    public static JSValue hasOwnProperty(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSObject obj)) {
            return context.throwTypeError("hasOwnProperty called on non-object");
        }

        if (args.length == 0) {
            return JSBoolean.FALSE;
        }

        JSString propName = JSTypeConversions.toString(context, args[0]);
        PropertyKey key = PropertyKey.fromString(propName.value());

        return JSBoolean.valueOf(obj.hasOwnProperty(key));
    }

    /**
     * Object.is(value1, value2) ES2015 19.1.2.10 Determines whether two values are the same value using SameValue
     * algorithm. Unlike ===, Object.is treats NaN as equal to NaN and +0 as different from -0.
     */
    public static JSValue is(JSContext context, JSValue thisArg, JSValue[] args) {
        return JSBoolean.valueOf(
                JSObject.sameValue(JSValue.argumentOrUndefined(args, 0), JSValue.argumentOrUndefined(args, 1)));
    }

    /**
     * Object.isExtensible(obj) ES5.1 15.2.3.13 Determines if an object is extensible (whether new properties can be
     * added to it).
     */
    public static JSValue isExtensible(JSContext context, JSValue thisArg, JSValue[] args) {
        JSValue arg = JSValue.argumentOrUndefined(args, 0);

        // Non-objects are not extensible
        if (!(arg instanceof JSObject obj)) {
            return JSBoolean.FALSE;
        }

        return JSBoolean.valueOf(obj.isExtensible());
    }

    /**
     * Object.isFrozen(obj) ES2020 19.1.2.12
     */
    public static JSValue isFrozen(JSContext context, JSValue thisArg, JSValue[] args) {
        return ObjectIntegrity.IS_FROZEN.apply(context, args);
    }

    /**
     * Object.isSealed(obj) ES2020 19.1.2.13
     */
    public static JSValue isSealed(JSContext context, JSValue thisArg, JSValue[] args) {
        return ObjectIntegrity.IS_SEALED.apply(context, args);
    }

    /**
     * Object.keys(obj) ES2020 19.1.2.16 Returns an array of a given object's own enumerable property names.
     */
    public static JSValue keys(JSContext context, JSValue thisArg, JSValue[] args) {
        return enumerableOwnProperties(context, args, EnumerableKind.KEY);
    }

    static JSObject objectArgument(JSContext context, JSValue target) {
        if (target instanceof JSObject object) {
            return object;
        }
        JSObject boxed = JSTypeConversions.toObject(context, target);
        return context.hasPendingException() ? null : boxed;
    }

    private static JSValue objectArgumentError(JSContext context, JSValue target) {
        return target.isNullOrUndefined()
                ? context.throwTypeError("Cannot convert undefined or null to object")
                : JSUndefined.INSTANCE;
    }

    private static JSValue ownDescriptor(JSContext context, JSObject obj, JSValue[] args) {
        JSValue propertyArg = JSValue.argumentOrUndefined(args, 1);
        PropertyKey key = PropertyKey.fromValue(context, propertyArg);
        PropertyDescriptor desc = obj.getOwnPropertyDescriptor(key);

        if (desc == null) {
            return JSUndefined.INSTANCE;
        }

        return desc.toDescriptorObject(context);
    }

    private static JSValue ownDescriptors(JSContext context, JSObject obj, JSValue[] args) {
        JSObject result = context.createJSObject();
        List<PropertyKey> keys = obj.getOwnPropertyKeys();

        for (PropertyKey key : keys) {
            PropertyDescriptor desc = obj.getOwnPropertyDescriptor(key);
            if (desc != null) {
                result.set(key, desc.toDescriptorObject(context));
            }
        }

        return result;
    }

    private static JSValue ownPropertyKeys(JSContext context, JSValue[] args, boolean symbols) {
        JSValue target = JSValue.argumentOrUndefined(args, 0);
        JSObject obj = objectArgument(context, target);
        if (obj == null) {
            return objectArgumentError(context, target);
        }

        JSArray result = context.createJSArray();
        List<PropertyKey> keys = obj.getOwnPropertyKeys();
        for (PropertyKey key : keys) {
            if (key.isSymbol() == symbols) {
                result.push(symbols ? key.asSymbol() : new JSString(key.toPropertyString()));
            }
        }
        return result;
    }

    /**
     * Object.preventExtensions(obj) ES5.1 15.2.3.10 Prevents new properties from ever being added to an object.
     */
    public static JSValue preventExtensions(JSContext context, JSValue thisArg, JSValue[] args) {
        return ObjectIntegrity.PREVENT_EXTENSIONS.apply(context, args);
    }

    static JSValue prototypeOf(JSObject obj) {
        JSObject prototype = obj.getPrototype();
        return prototype != null ? prototype : JSNull.INSTANCE;
    }

    /**
     * Object.seal(obj) ES2020 19.1.2.17 Seals an object. Following QuickJS js_object_seal() implementation with
     * freeze_flag=0.
     */
    public static JSValue seal(JSContext context, JSValue thisArg, JSValue[] args) {
        return ObjectIntegrity.SEAL.apply(context, args);
    }

    static JSValue setPrototype(JSContext context, JSObject obj, JSObject proto, JSValue successValue) {
        // Proxies have their own setPrototype logic with trap handling
        if (obj instanceof JSProxy) {
            obj.setPrototype(proto);
            return successValue;
        }

        // Following QuickJS: Object.setPrototypeOf uses throw_flag=TRUE
        JSObject.SetPrototypeResult result = obj.setPrototypeChecked(proto);
        if (result != JSObject.SetPrototypeResult.SUCCESS) {
            String msg = result == JSObject.SetPrototypeResult.NOT_EXTENSIBLE
                    ? JSCall.describeValue(obj) + " is not extensible"
                    : "circular prototype chain";
            return context.throwTypeError(msg);
        }

        return successValue;
    }

    /**
     * Object.setPrototypeOf(obj, prototype) ES2020 19.1.2.18 Sets the prototype of a specified object.
     */
    public static JSValue setPrototypeOf(JSContext context, JSValue thisArg, JSValue[] args) {
        if (args.length < 2) {
            return context.throwTypeError("Object.setPrototypeOf requires 2 arguments");
        }

        // ES2024 step 1: RequireObjectCoercible(O) - throw for null/undefined
        JSValue objValue = args[0];
        if (objValue.isNullOrUndefined()) {
            return context.throwTypeError("Object.setPrototypeOf called on non-object");
        }

        JSValue protoValue = args[1];
        // Step 2: If proto is not Object and not null, throw TypeError
        if (!(protoValue instanceof JSObject) && !(protoValue instanceof JSNull)) {
            return context.throwTypeError("Object prototype may only be an Object or null");
        }

        // Step 3: If O is not Object, return O (primitives)
        if (!(objValue instanceof JSObject obj)) {
            return objValue;
        }

        return setPrototype(context, obj, protoValue instanceof JSObject prototype ? prototype : null, obj);
    }

    /**
     * ToPropertyDescriptor(Obj) ES2024 6.2.6.5 / QuickJS js_obj_to_desc Converts a descriptor object to a
     * PropertyDescriptor, using HasProperty + Get.
     */
    static PropertyDescriptor toPropertyDescriptor(JSContext context, JSObject descObj) {
        return PropertyDescriptor.fromDescriptorObject(context, descObj, true);
    }

    /**
     * Object.values(obj) ES2020 19.1.2.21 Returns an array of a given object's own enumerable property values.
     */
    public static JSValue values(JSContext context, JSValue thisArg, JSValue[] args) {
        return enumerableOwnProperties(context, args, EnumerableKind.VALUE);
    }

    private static JSValue withObjectArgument(JSContext context, JSValue[] args, ObjectOperation operation) {
        JSValue target = JSValue.argumentOrUndefined(args, 0);
        JSObject object = objectArgument(context, target);
        return object == null ? objectArgumentError(context, target) : operation.apply(context, object, args);
    }

    private enum EnumerableKind {
        ENTRY,
        KEY,
        VALUE
    }

    @FunctionalInterface
    private interface ObjectOperation {
        JSValue apply(JSContext context, JSObject object, JSValue[] args);
    }
}
