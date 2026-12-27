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

package com.caoccao.qjs4j.builtins.collection;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.error.BuiltinErrors;

/**
 * Implementation of Map.prototype methods. Based on ES2020 Map specification.
 */
public final class MapPrototype {
    // Only the original getter can read back the assigned value directly from a matching write.
    public static final JSNativeCallback GET = new JSNativeCallback.Read(MapPrototype::get, JSMap.class,
            (target, key) -> ((JSMap) target).mapGet(key), false);
    public static final JSNativeCallback HAS = new JSNativeCallback.Read(MapPrototype::has, JSMap.class,
            (target, key) -> JSBoolean.valueOf(((JSMap) target).mapHas(key)), true);
    public static final JSNativeCallback SET = new JSNativeCallback.Write(MapPrototype::set, JSMap.class, 2,
            JSNativeCallback.Effect.ASSIGN, (context, target, key, value) -> {
                ((JSMap) target).mapSet(key, value);
                return target;
            }, target -> GET);

    /**
     * Map.prototype.clear() ES2020 23.1.3.1 Removes all elements from the Map.
     */
    public static JSValue clear(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSMap map)) {
            return BuiltinErrors.incompatibleReceiver(context, "Map.prototype.clear", thisArg);
        }

        map.mapClear();
        return JSUndefined.INSTANCE;
    }

    /**
     * Map.prototype.delete(key) ES2020 23.1.3.3 Removes the element with the specified key. Returns true if an element
     * existed and was removed.
     */
    public static JSValue delete(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSMap map)) {
            return BuiltinErrors.incompatibleReceiver(context, "Map.prototype.delete", thisArg);
        }

        JSValue key = JSValue.argumentOrUndefined(args, 0);
        return JSBoolean.valueOf(map.mapDelete(key));
    }

    /**
     * Map.prototype.entries() ES2020 23.1.3.4 Returns an iterator over [key, value] pairs.
     */
    public static JSValue entries(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSMap map)) {
            return BuiltinErrors.incompatibleReceiver(context, "Map.prototype.entries", thisArg);
        }

        return JSIterator.mapEntriesIterator(context, map);
    }

    /**
     * Map.prototype.forEach(callbackFn, thisArg) ES2020 23.1.3.4 Executes a provided function once per each key/value
     * pair in the Map, in insertion order. Note: The map can be modified while traversing it. Newly added entries
     * during iteration will be visited (matching QuickJS behavior).
     */
    public static JSValue forEach(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSMap map)) {
            return BuiltinErrors.incompatibleReceiver(context, "Map.prototype.forEach", thisArg);
        }

        return map.forEach(context, args);
    }

    /**
     * Map.prototype.get(key) ES2020 23.1.3.5 Returns the value associated with the key, or undefined if none exists.
     */
    public static JSValue get(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSMap map)) {
            return BuiltinErrors.incompatibleReceiver(context, "Map.prototype.get", thisArg);
        }

        JSValue key = JSValue.argumentOrUndefined(args, 0);
        return map.mapGet(key);
    }

    /**
     * Map.prototype.getOrInsert(key, defaultValue) QuickJS extension.
     */
    public static JSValue getOrInsert(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSMap map)) {
            return BuiltinErrors.incompatibleReceiver(context, "Map.prototype.getOrInsert", thisArg);
        }
        JSValue key = JSValue.argumentOrUndefined(args, 0);
        if (map.mapHas(key)) {
            return map.mapGet(key);
        }
        JSValue value = JSValue.argumentOrUndefined(args, 1);
        map.mapSet(key, value);
        return value;
    }

    /**
     * Map.prototype.getOrInsertComputed(key, callback) QuickJS extension.
     */
    public static JSValue getOrInsertComputed(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSMap map)) {
            return BuiltinErrors.incompatibleReceiver(context, "Map.prototype.getOrInsertComputed", thisArg);
        }
        if (args.length < 2 || !JSTypeChecking.isCallable(args[1])) {
            return context.throwTypeError("Map.prototype.getOrInsertComputed is not a function");
        }
        JSValue callback = args[1];
        JSValue key = JSValue.argumentOrUndefined(args, 0);
        // CanonicalizeKeyedCollectionKey: -0 → +0
        if (key instanceof JSNumber number && number.value() == 0.0) {
            key = JSNumber.of(0.0);
        }
        if (map.mapHas(key)) {
            return map.mapGet(key);
        }

        JSValue value = JSCall.call(context, callback, JSUndefined.INSTANCE, key);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        // Updating a key inserted by the callback must preserve its insertion position.
        map.mapSet(key, value);
        return value;
    }

    /**
     * get Map.prototype.size ES2020 23.1.3.10 Returns the number of entries in the Map.
     */
    public static JSValue getSize(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSMap map)) {
            return BuiltinErrors.incompatibleReceiver(context, "get Map.prototype.size", thisArg);
        }

        return JSNumber.of(map.size());
    }

    public static JSValue getToStringTag(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSMap)) {
            return BuiltinErrors.incompatibleReceiver(context, "get Map.prototype[Symbol.toStringTag]", thisArg);
        }
        return new JSString(JSMap.NAME);
    }

    /**
     * Map.prototype.has(key) ES2020 23.1.3.6 Returns a boolean indicating whether an element with the specified key
     * exists.
     */
    public static JSValue has(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSMap map)) {
            return BuiltinErrors.incompatibleReceiver(context, "Map.prototype.has", thisArg);
        }

        JSValue key = JSValue.argumentOrUndefined(args, 0);
        return JSBoolean.valueOf(map.mapHas(key));
    }

    /**
     * Map.prototype.keys() ES2020 23.1.3.7 Returns an iterator over keys.
     */
    public static JSValue keys(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSMap map)) {
            return BuiltinErrors.incompatibleReceiver(context, "Map.prototype.keys", thisArg);
        }

        return JSIterator.mapKeysIterator(context, map);
    }

    /**
     * Map.prototype.set(key, value) ES2020 23.1.3.9 Sets the value for the key in the Map object. Returns the Map
     * object.
     */
    public static JSValue set(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSMap map)) {
            return BuiltinErrors.incompatibleReceiver(context, "Map.prototype.set", thisArg);
        }

        JSValue key = JSValue.argumentOrUndefined(args, 0);
        JSValue value = JSValue.argumentOrUndefined(args, 1);

        map.mapSet(key, value);
        return map; // Return the Map object for chaining
    }

    /**
     * Map.prototype.values() ES2020 23.1.3.11 Returns an iterator over values.
     */
    public static JSValue values(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSMap map)) {
            return BuiltinErrors.incompatibleReceiver(context, "Map.prototype.values", thisArg);
        }

        return JSIterator.mapValuesIterator(context, map);
    }
}
