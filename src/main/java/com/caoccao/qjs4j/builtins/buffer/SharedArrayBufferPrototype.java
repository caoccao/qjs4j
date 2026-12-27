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

package com.caoccao.qjs4j.builtins.buffer;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.exceptions.JSRangeErrorException;
import com.caoccao.qjs4j.exceptions.JSTypeErrorException;
import com.caoccao.qjs4j.core.error.BuiltinErrors;

/**
 * SharedArrayBuffer.prototype methods implementation. Based on ES2024 SharedArrayBuffer specification.
 */
public final class SharedArrayBufferPrototype {

    /**
     * get SharedArrayBuffer.prototype.byteLength ES2017 24.2.4.1 Returns the byte length of the SharedArrayBuffer.
     */
    public static JSValue getByteLength(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSSharedArrayBuffer buffer)) {
            return BuiltinErrors.incompatibleReceiver(context, "get SharedArrayBuffer.prototype.byteLength", thisArg);
        }

        return JSNumber.of(buffer.getByteLength());
    }

    /**
     * get SharedArrayBuffer.prototype.growable Returns whether this SharedArrayBuffer is growable.
     */
    public static JSValue getGrowable(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSSharedArrayBuffer buffer)) {
            return BuiltinErrors.incompatibleReceiver(context, "get SharedArrayBuffer.prototype.growable", thisArg);
        }

        return JSBoolean.valueOf(buffer.isGrowable());
    }

    /**
     * get SharedArrayBuffer.prototype.maxByteLength Returns the maximum byte length.
     */
    public static JSValue getMaxByteLength(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSSharedArrayBuffer buffer)) {
            return BuiltinErrors.incompatibleReceiver(context, "get SharedArrayBuffer.prototype.maxByteLength",
                    thisArg);
        }

        return JSNumber.of(buffer.getMaxByteLength());
    }

    /**
     * get SharedArrayBuffer.prototype[@@toStringTag] ES2017 24.2.4.2 Returns "SharedArrayBuffer".
     */
    public static JSValue getToStringTag(JSContext context, JSValue thisArg, JSValue[] args) {
        return new JSString(JSSharedArrayBuffer.NAME);
    }

    /**
     * SharedArrayBuffer.prototype.grow(newByteLength) Grows a growable SharedArrayBuffer to the specified new length.
     */
    public static JSValue grow(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSSharedArrayBuffer buffer)) {
            return BuiltinErrors.incompatibleReceiver(context, "SharedArrayBuffer.prototype.grow", thisArg);
        }
        if (!buffer.isGrowable()) {
            return BuiltinErrors.incompatibleReceiver(context, "SharedArrayBuffer.prototype.grow", thisArg);
        }

        long newByteLength = JSTypeConversions.toIndexOrNegative(context, JSValue.argumentOrUndefined(args, 0));
        if (context.hasPendingException()) {
            return context.getPendingException();
        }
        if (newByteLength < buffer.getByteLength() || newByteLength > buffer.getMaxByteLength()) {
            return context.throwRangeError("SharedArrayBuffer.prototype.grow: Invalid length parameter");
        }

        try {
            buffer.grow(newByteLength);
            return JSUndefined.INSTANCE;
        } catch (JSTypeErrorException e) {
            return context.throwTypeError(e.getMessage());
        } catch (JSRangeErrorException e) {
            return context.throwRangeError(e.getMessage());
        }
    }

    /**
     * SharedArrayBuffer.prototype.slice(start, end) ES2024 25.2.4.3 Returns a new SharedArrayBuffer with a copy of
     * bytes from start to end.
     */
    public static JSValue slice(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSSharedArrayBuffer buffer)) {
            return BuiltinErrors.incompatibleReceiver(context, "SharedArrayBuffer.prototype.slice", thisArg);
        }

        return ArrayBufferPrototype.sliceBuffer(context, buffer, args);
    }
}
