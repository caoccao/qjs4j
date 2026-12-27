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

package com.caoccao.qjs4j.core.buffer;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.exceptions.JSException;

/** Constructor lengths captured before the observable newTarget prototype lookup. */
public record ArrayBufferLengths(long length, long maxLength) {

    /**
     * Convert the arguments of {@code ArrayBuffer} or {@code SharedArrayBuffer}.
     *
     * @param context
     *            the context of the running code
     * @param args
     *            the length and the options
     * @return the lengths
     * @throws JSException
     *             if a conversion fails, or a length is out of range
     */
    public static ArrayBufferLengths of(JSContext context, JSValue[] args) {
        long length = JSTypeConversions.toIndexOrNegative(context, JSValue.argumentOrUndefined(args, 0));
        throwPending(context);
        if (length < 0) {
            throw new JSException(context.throwRangeError("Invalid array buffer length"));
        }
        JSValue maximum = maxLengthOption(context, args);
        if (maximum instanceof JSUndefined) {
            return new ArrayBufferLengths(length, -1);
        }
        long maxLength = JSTypeConversions.toIndexOrNegative(context, maximum);
        throwPending(context);
        if (maxLength < length) {
            throw new JSException(context.throwRangeError("Invalid array buffer max length"));
        }
        return new ArrayBufferLengths(length, maxLength);
    }

    /** The maximum length, once the length itself has been converted without an error. */
    private static JSValue maxLengthOption(JSContext context, JSValue[] args) {
        throwPending(context);
        if (args.length < 2 || !(args[1] instanceof JSObject options)) {
            return JSUndefined.INSTANCE;
        }
        JSValue maximum = options.get(JSPropertyKey.fromString("maxByteLength"));
        throwPending(context);
        return maximum;
    }

    private static void throwPending(JSContext context) {
        if (context.hasPendingException()) {
            throw new JSException(context.getPendingException());
        }
    }

    public JSArrayBuffer allocate(JSContext context) {
        checkLimit(context);
        return new JSArrayBuffer(context, length, maxLength);
    }

    public JSSharedArrayBuffer allocateShared(JSContext context) {
        checkLimit(context);
        return maxLength < 0
                ? new JSSharedArrayBuffer(context, length)
                : new JSSharedArrayBuffer(context, length, maxLength);
    }

    private void checkLimit(JSContext context) {
        if (length > JSArrayBuffer.MAX_DATA_BLOCK_BYTE_LENGTH) {
            throw new JSException(context.throwRangeError("Invalid array buffer length"));
        }
        if (maxLength > JSArrayBuffer.MAX_DATA_BLOCK_BYTE_LENGTH) {
            throw new JSException(context.throwRangeError("Invalid array buffer max length"));
        }
    }
}
