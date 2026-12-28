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

import com.caoccao.qjs4j.core.json.JSONParser;
import com.caoccao.qjs4j.core.json.JSONStringifier;
import com.caoccao.qjs4j.exceptions.JSException;
import com.caoccao.qjs4j.exceptions.JSVirtualMachineException;

import java.util.*;

/**
 * Implementation of JavaScript JSON object. Based on ES2024 JSON specification and QuickJS implementation.
 */
public final class JSONObject {
    private final JSContext context;

    /**
     * Internal marker for rawJSON objects using weak-key tracking. This avoids exposing marker properties while
     * allowing GC cleanup.
     */
    private final Map<JSObject, Boolean> rawJSONObjects = new WeakHashMap<>();

    public JSONObject(JSContext context) {
        this.context = Objects.requireNonNull(context, "context");
    }

    private void convertJSException(JSException exception) {
        if (exception.getErrorValue() != null) {
            context.setPendingException(exception.getErrorValue());
        } else if (!context.hasPendingException()) {
            context.throwError(exception.getMessage() != null ? exception.getMessage() : "Unhandled exception");
        }
    }

    /**
     * JSON.isRawJSON(O) ES2024 proposal: json-parse-with-source Checks if O has [[IsRawJSON]] internal slot.
     */
    public JSValue isRawJSON(JSValue thisArg, JSValue[] args) {
        if (args.length == 0) {
            return JSBoolean.FALSE;
        }
        JSValue value = args[0];
        if (!(value instanceof JSObject object)) {
            return JSBoolean.FALSE;
        }
        return JSBoolean.valueOf(isRawJSONObject(object));
    }

    /**
     * Check if an object was created by JSON.rawJSON
     */
    public boolean isRawJSONObject(JSObject object) {
        // To ask a weak map for its size while it is empty is cheaper than a lookup.
        return !rawJSONObjects.isEmpty() && rawJSONObjects.containsKey(object);
    }

    /**
     * JSON.parse(text[, reviver]) ES2024 25.5.1 Parses JSON text with optional reviver function support. Supports
     * json-parse-with-source (context.source).
     */
    public JSValue parse(JSValue thisArg, JSValue[] args) {
        try {
            return parseText(args);
        } catch (JSVirtualMachineException e) {
            context.restoreVMException(e);
        } catch (JSException e) {
            convertJSException(e);
        }
        return JSUndefined.INSTANCE;
    }

    private JSValue parseText(JSValue[] args) {
        JSString textString = JSTypeConversions.toString(context, JSValue.argumentOrUndefined(args, 0));
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        String text = textString.value();

        JSValue reviver = args.length > 1 && JSTypeChecking.isCallable(args[1]) ? args[1] : null;
        try {
            return new JSONParser(context, text, reviver).parse();
        } catch (JSONParser.JSONParseException e) {
            return context.throwSyntaxError(e.getMessage());
        }
    }

    /**
     * JSON.rawJSON(text) ES2024 proposal: json-parse-with-source Creates a frozen null-prototype object with
     * [[IsRawJSON]] internal slot.
     */
    public JSValue rawJSON(JSValue thisArg, JSValue[] args) {
        // Step 1: Let jsonString be ? ToString(text)
        JSString jsonString;
        try {
            jsonString = JSTypeConversions.toString(context, JSValue.argumentOrUndefined(args, 0));
        } catch (JSVirtualMachineException e) {
            context.restoreVMException(e);
            return JSUndefined.INSTANCE;
        }
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }

        // Steps 2 and 3: a single JSON value that is no object or array, without whitespace around it
        try {
            new JSONParser(context, jsonString.value(), null).checkRawValue();
        } catch (JSONParser.JSONParseException e) {
            return context.throwSyntaxError(e.getMessage());
        }

        // Step 5: Let object be OrdinaryObjectCreate(null, internalSlotsList)
        JSObject object = context.createJSObject();
        object.setPrototype(null);

        // Step 6 + Step 7 effective state:
        // Define rawJSON as enumerable but non-writable/non-configurable so the
        // object satisfies frozen integrity checks after freeze() marks it non-extensible.
        object.defineProperty(JSPropertyKey.fromString("rawJSON"), jsonString,
                JSPropertyDescriptor.DataState.Enumerable);

        // Mark as rawJSON object using Java-level tracking (not visible to JS)
        rawJSONObjects.put(object, Boolean.TRUE);

        // Step 7: Perform SetIntegrityLevel(object, frozen)
        object.freeze();

        // Step 8: Return object
        return object;
    }

    /**
     * JSON.stringify(value[, replacer[, space]]) ES2024 25.5.2 Based on QuickJS JS_JSONStringify.
     */
    public JSValue stringify(JSValue thisArg, JSValue[] args) {
        try {
            return args.length == 0 ? JSUndefined.INSTANCE : new JSONStringifier(context, this).stringify(args);
        } catch (JSVirtualMachineException e) {
            context.restoreVMException(e);
        } catch (JSException e) {
            convertJSException(e);
        }
        return JSUndefined.INSTANCE;
    }

    public static long arrayLength(JSContext context, JSObject array) {
        JSValue value = array.get(JSPropertyKey.LENGTH);
        return context.hasPendingException() ? 0 : JSTypeConversions.toLength(context, value);
    }

    /**
     * Get enumerable own string property names from an object. Uses getOwnPropertyKeys() which goes through proxy
     * ownKeys trap, then filters by enumerability using isOwnPropertyEnumerable() which goes through proxy
     * getOwnPropertyDescriptor trap. This follows ES2024 EnumerableOwnPropertyNames.
     */
    public static List<String> getEnumerableStringKeys(JSContext context, JSObject object) {
        List<String> names = new ArrayList<>();
        for (JSPropertyKey key : JSONStringifier.enumerableKeys(context, object)) {
            names.add(key.toPropertyString());
        }
        return names;
    }

}
