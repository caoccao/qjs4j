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

package com.caoccao.qjs4j.builtins.array;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.error.BuiltinErrors;
import com.caoccao.qjs4j.utils.AsciiHex;

import java.util.Arrays;
import java.util.Set;

/**
 * Implements Uint8Array base64 and hex encoding/decoding methods.
 * <p>
 * Static methods: fromBase64, fromHex Prototype methods: toBase64, toHex, setFromBase64, setFromHex
 */
public final class Uint8ArrayBase64Hex {
    private static final Set<String> ALPHABETS = Set.of("base64", "base64url");
    private static final String BASE64_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    private static final int[] BASE64_DECODE = new int[128];
    private static final String BASE64URL_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
    private static final int[] BASE64URL_DECODE = new int[128];
    private static final String EXTRA_BITS = "The base64 input terminates with non-zero padding bits.";
    private static final String INCOMPLETE_CHUNK = "The base64 input terminates with a single character, excluding padding (=).";
    private static final Set<String> LAST_CHUNK_HANDLING = Set.of("loose", "strict", "stop-before-partial");

    static {
        Arrays.fill(BASE64_DECODE, -1);
        Arrays.fill(BASE64URL_DECODE, -1);
        for (int i = 0; i < BASE64_CHARS.length(); i++) {
            BASE64_DECODE[BASE64_CHARS.charAt(i)] = i;
        }
        for (int i = 0; i < BASE64URL_CHARS.length(); i++) {
            BASE64URL_DECODE[BASE64URL_CHARS.charAt(i)] = i;
        }
    }

    private Uint8ArrayBase64Hex() {
    }

    private static int base64CharValue(char character, int[] decodeTable) {
        if (character >= 128) {
            return -1;
        }
        return decodeTable[character];
    }

    private static JSValue decodeBase64(JSContext context, String input, JSValue options, JSUint8Array target) {
        String alphabet = getStringOption(context, options, "alphabet", "base64", ALPHABETS);
        if (alphabet == null) {
            return context.getPendingException();
        }
        String lastChunkHandling = getStringOption(context, options, "lastChunkHandling", "loose", LAST_CHUNK_HANDLING);
        if (lastChunkHandling == null || context.hasPendingException()) {
            return context.getPendingException();
        }
        // Option getters can detach or resize the target buffer.
        if (target != null && target.isOutOfBounds()) {
            return BuiltinErrors.invalidView(context, "Uint8Array.prototype.setFromBase64");
        }
        int[] decodeTable = "base64url".equals(alphabet) ? BASE64URL_DECODE : BASE64_DECODE;
        int limit = target == null ? Integer.MAX_VALUE : (int) Math.min(target.getLength(), Integer.MAX_VALUE);
        return finishDecode(context, fromBase64Core(input, decodeTable, lastChunkHandling, limit), target);
    }

    private static JSValue finishDecode(JSContext context, DecodeResult result, JSUint8Array target) {
        if (target == null) {
            if (result.error != null) {
                return context.throwSyntaxError(result.error);
            }
            JSUint8Array array = context.createJSUint8Array(result.bytes.length);
            array.getBuffer().getBuffer().duplicate().put(result.bytes);
            return array;
        }
        // The setters must write the valid prefix before reporting a syntax error.
        for (int i = 0; i < result.bytes.length; i++) {
            target.setElement(i, result.bytes[i] & 0xFF);
        }
        if (result.error != null) {
            return context.throwSyntaxError(result.error);
        }
        JSObject counts = context.createJSObject();
        counts.createDataProperty(JSPropertyKey.fromString("read"), JSNumber.of(result.read));
        counts.createDataProperty(JSPropertyKey.fromString("written"), JSNumber.of(result.bytes.length));
        return counts;
    }

    /**
     * Uint8Array.fromBase64(string [, options])
     */
    public static JSValue fromBase64(JSContext context, JSValue thisArg, JSValue[] args) {
        if (args.length < 1 || !(args[0] instanceof JSString inputString)) {
            return context.throwTypeError("input argument must be a string");
        }

        return decodeBase64(context, inputString.value(), JSValue.argumentOrUndefined(args, 1), null);
    }

    /**
     * Core base64 decoding algorithm (FromBase64 in the spec). Returns a DecodeResult with read position, decoded
     * bytes, and optional error message. The error is returned separately to allow callers to write partial data before
     * throwing.
     *
     * @param input
     *            the base64 string
     * @param decodeTable
     *            the decode lookup table for the chosen alphabet
     * @param lastChunkHandling
     *            the lastChunkHandling option
     * @param maxLength
     *            maximum number of bytes to decode (Integer.MAX_VALUE for unlimited)
     * @return a DecodeResult with read, bytes, and optional error
     */
    private static DecodeResult fromBase64Core(String input, int[] decodeTable, String lastChunkHandling,
            int maxLength) {
        if (maxLength == 0) {
            return new DecodeResult(0, new byte[0], null);
        }

        int initialCapacity = maxLength == Integer.MAX_VALUE ? ((input.length() / 4 + 1) * 3) : maxLength;
        byte[] output = new byte[initialCapacity];
        int outputIndex = 0;
        int chunkBuffer = 0;
        int chunkLength = 0;
        int read = 0;
        int index = 0;
        int length = input.length();

        while (index < length) {
            char character = input.charAt(index);
            index++;

            if (isAsciiWhitespace(character)) {
                continue;
            }

            if (character == '=') {
                // Padding encountered
                if (chunkLength < 2) {
                    return DecodeResult.invalidBase64(read, output, outputIndex);
                }

                index = skipAsciiWhitespace(input, index);

                if (chunkLength == 2) {
                    // Need second '='
                    if (index >= length) {
                        // Single '=' at end with 2 data chars - partial padding
                        if ("stop-before-partial".equals(lastChunkHandling)) {
                            return new DecodeResult(read, output, outputIndex, null);
                        }
                        return "strict".equals(lastChunkHandling)
                                ? new DecodeResult(read, output, outputIndex, INCOMPLETE_CHUNK)
                                : DecodeResult.invalidBase64(read, output, outputIndex);
                    }
                    if (input.charAt(index) != '=') {
                        return DecodeResult.invalidBase64(read, output, outputIndex);
                    }
                    index++;
                    index = skipAsciiWhitespace(input, index);
                }

                // After padding: no more non-whitespace chars allowed
                if (index < length) {
                    return DecodeResult.invalidBase64(read, output, outputIndex);
                }

                // Check if all decoded bytes from padded chunk would fit within maxLength.
                // Same all-or-nothing semantics as complete chunks: if not all bytes fit,
                // don't consume the padded chunk at all.
                int paddedByteCount = (chunkLength == 2) ? 1 : 2;
                if (outputIndex + paddedByteCount > maxLength) {
                    return new DecodeResult(read, output, outputIndex, null);
                }

                // Decode the padded chunk
                if (chunkLength == 2) {
                    // 2 data chars + == → 1 byte
                    if ("strict".equals(lastChunkHandling) && (chunkBuffer & 0xF) != 0) {
                        return new DecodeResult(read, output, outputIndex, EXTRA_BITS);
                    }
                    output[outputIndex++] = (byte) ((chunkBuffer >> 4) & 0xFF);
                } else {
                    // 3 data chars + = → 2 bytes
                    if ("strict".equals(lastChunkHandling) && (chunkBuffer & 0x3) != 0) {
                        return new DecodeResult(read, output, outputIndex, EXTRA_BITS);
                    }
                    output[outputIndex++] = (byte) ((chunkBuffer >> 10) & 0xFF);
                    output[outputIndex++] = (byte) ((chunkBuffer >> 2) & 0xFF);
                }
                return new DecodeResult(length, output, outputIndex, null);
            }

            // Regular base64 character
            int charValue = base64CharValue(character, decodeTable);
            if (charValue == -1) {
                return DecodeResult.invalidBase64(read, output, outputIndex);
            }

            chunkBuffer = (chunkBuffer << 6) | charValue;
            chunkLength++;

            if (chunkLength == 4) {
                // Decode complete chunk → 3 bytes
                int byte1 = (chunkBuffer >> 16) & 0xFF;
                int byte2 = (chunkBuffer >> 8) & 0xFF;
                int byte3 = chunkBuffer & 0xFF;

                if (outputIndex + 3 > maxLength) {
                    // Can't fit all 3 bytes, stop before this chunk
                    return new DecodeResult(read, output, outputIndex, null);
                }

                output[outputIndex++] = (byte) byte1;
                output[outputIndex++] = (byte) byte2;
                output[outputIndex++] = (byte) byte3;
                chunkBuffer = 0;
                chunkLength = 0;
                read = index;

                if (outputIndex >= maxLength) {
                    return new DecodeResult(read, output, outputIndex, null);
                }
            }
        }

        // End of input - handle remaining partial chunk
        if (chunkLength > 0) {
            if (chunkLength == 1) {
                // Single char is always invalid (not enough data for even 1 byte)
                if ("stop-before-partial".equals(lastChunkHandling)) {
                    return new DecodeResult(read, output, outputIndex, null);
                }
                return new DecodeResult(read, output, outputIndex, INCOMPLETE_CHUNK);
            }

            if ("stop-before-partial".equals(lastChunkHandling)) {
                return new DecodeResult(read, output, outputIndex, null);
            }

            if ("strict".equals(lastChunkHandling)) {
                return new DecodeResult(read, output, outputIndex, INCOMPLETE_CHUNK);
            }

            // "loose" mode: decode partial chunk
            if (chunkLength == 2) {
                if (outputIndex < maxLength) {
                    output[outputIndex++] = (byte) ((chunkBuffer >> 4) & 0xFF);
                }
            } else if (chunkLength == 3) {
                if (outputIndex + 2 <= maxLength) {
                    output[outputIndex++] = (byte) ((chunkBuffer >> 10) & 0xFF);
                    output[outputIndex++] = (byte) ((chunkBuffer >> 2) & 0xFF);
                } else if (outputIndex + 1 <= maxLength) {
                    output[outputIndex++] = (byte) ((chunkBuffer >> 10) & 0xFF);
                }
            }
            read = length;
        } else {
            read = length;
        }

        return new DecodeResult(read, output, outputIndex, null);
    }

    /**
     * Uint8Array.fromHex(string)
     */
    public static JSValue fromHex(JSContext context, JSValue thisArg, JSValue[] args) {
        if (args.length < 1 || !(args[0] instanceof JSString inputString)) {
            return context.throwTypeError("input argument must be a string");
        }

        return finishDecode(context, fromHexCore(inputString.value(), Integer.MAX_VALUE), null);
    }

    /**
     * Core hex decoding algorithm (FromHex in the spec). Returns a DecodeResult with read position, decoded bytes, and
     * optional error message.
     *
     * @param input
     *            the hex string
     * @param maxLength
     *            maximum number of bytes to decode
     * @return a DecodeResult with read, bytes, and optional error
     */
    private static DecodeResult fromHexCore(String input, int maxLength) {
        int length = input.length();

        if (length % 2 != 0) {
            return new DecodeResult(0, new byte[0], "Input string must contain hex characters in even length");
        }

        byte[] output = new byte[Math.min(length / 2, maxLength)];
        for (int written = 0; written < output.length; written++) {
            int index = written * 2;
            int high = AsciiHex.value(input.charAt(index));
            int low = AsciiHex.value(input.charAt(index + 1));
            if (high == -1 || low == -1) {
                return new DecodeResult(index, output, written,
                        "Input string must contain hex characters in even length");
            }
            output[written] = (byte) ((high << 4) | low);
        }
        return new DecodeResult(output.length * 2, output, null);
    }

    /**
     * Parse the "omitPadding" option from the options argument.
     */
    private static boolean getOmitPaddingOption(JSContext context, JSValue options) {
        if (JSTypeChecking.isUndefinedOrMissing(options)) {
            return false;
        }
        if (!(options instanceof JSObject optionsObject)) {
            context.throwTypeError("invalid_argument");
            return false;
        }
        JSValue omitPaddingValue = optionsObject.get(JSPropertyKey.fromString("omitPadding"));
        if (context.hasPendingException()) {
            return false;
        }
        return JSTypeConversions.toBoolean(omitPaddingValue).isBooleanTrue();
    }

    private static String getStringOption(JSContext context, JSValue options, String key, String fallback,
            Set<String> allowed) {
        if (JSTypeChecking.isUndefinedOrMissing(options)) {
            return fallback;
        }
        if (!(options instanceof JSObject optionsObject)) {
            return context.rejectTypeError("invalid_argument");
        }
        JSValue raw = optionsObject.get(JSPropertyKey.fromString(key));
        if (context.hasPendingException()) {
            return null;
        }
        if (raw instanceof JSUndefined) {
            return fallback;
        }
        if (!(raw instanceof JSString string)) {
            return context.rejectTypeError("invalid option " + JSCall.describeValue(raw));
        }
        String value = string.value();
        if (!allowed.contains(value)) {
            return context.rejectTypeError("invalid option " + value);
        }
        return value;
    }

    private static boolean isAsciiWhitespace(char character) {
        return character == ' ' || character == '\t' || character == '\n' || character == '\f' || character == '\r';
    }

    /** The error of a method that writes: V8 tells other typed arrays from values that are none. */
    private static JSValue notUint8Array(JSContext context, JSValue receiver, String method) {
        if (!(receiver instanceof JSTypedArray typedArray)) {
            return context.throwTypeError("this is not a typed array.");
        }
        return typedArray.isOutOfBounds()
                ? BuiltinErrors.invalidView(context, method)
                : BuiltinErrors.incompatibleReceiver(context, method, receiver);
    }

    /**
     * Uint8Array.prototype.setFromBase64(string [, options])
     */
    public static JSValue setFromBase64(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSUint8Array uint8Array)) {
            return notUint8Array(context, thisArg, "Uint8Array.prototype.setFromBase64");
        }
        if (uint8Array.isOutOfBounds()) {
            return BuiltinErrors.invalidView(context, "Uint8Array.prototype.setFromBase64");
        }

        if (args.length < 1 || !(args[0] instanceof JSString inputString)) {
            return context.throwTypeError("input argument must be a string");
        }

        return decodeBase64(context, inputString.value(), JSValue.argumentOrUndefined(args, 1), uint8Array);
    }

    /**
     * Uint8Array.prototype.setFromHex(string)
     */
    public static JSValue setFromHex(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSUint8Array uint8Array)) {
            return notUint8Array(context, thisArg, "Uint8Array.prototype.setFromHex");
        }
        if (uint8Array.isOutOfBounds()) {
            return BuiltinErrors.invalidView(context, "Uint8Array.prototype.setFromHex");
        }

        if (args.length < 1 || !(args[0] instanceof JSString inputString)) {
            return context.throwTypeError("input argument must be a string");
        }

        return finishDecode(context,
                fromHexCore(inputString.value(), (int) Math.min(uint8Array.getLength(), Integer.MAX_VALUE)),
                uint8Array);
    }

    /**
     * Skip ASCII whitespace starting from position index. Returns the index of the first non-whitespace character, or
     * length if end of string.
     */
    private static int skipAsciiWhitespace(String input, int index) {
        while (index < input.length() && isAsciiWhitespace(input.charAt(index))) {
            index++;
        }
        return index;
    }

    /**
     * Uint8Array.prototype.toBase64([options])
     */
    public static JSValue toBase64(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSUint8Array uint8Array)) {
            return BuiltinErrors.incompatibleReceiver(context, "Uint8Array.prototype.toBase64", thisArg);
        }

        JSValue options = JSValue.argumentOrUndefined(args, 0);

        String alphabet = getStringOption(context, options, "alphabet", "base64", ALPHABETS);
        if (alphabet == null) {
            return context.getPendingException();
        }
        if (context.hasPendingException()) {
            return context.getPendingException();
        }

        boolean omitPadding = getOmitPaddingOption(context, options);
        if (context.hasPendingException()) {
            return context.getPendingException();
        }

        // Check for detached buffer AFTER reading options (per spec)
        if (uint8Array.isOutOfBounds()) {
            return BuiltinErrors.invalidView(context, "Uint8Array.prototype.toBase64");
        }

        String chars = "base64url".equals(alphabet) ? BASE64URL_CHARS : BASE64_CHARS;
        long sourceLength = uint8Array.getLength();
        if (((sourceLength + 2) / 3 * 4 - (omitPadding ? (3 - sourceLength % 3) % 3 : 0)) > JSString.MAX_LENGTH) {
            return context.throwRangeError("Invalid string length");
        }
        int length = (int) sourceLength;
        StringBuilder builder = new StringBuilder();

        int i = 0;
        while (i + 2 < length) {
            int byte1 = (int) uint8Array.getElement(i) & 0xFF;
            int byte2 = (int) uint8Array.getElement(i + 1) & 0xFF;
            int byte3 = (int) uint8Array.getElement(i + 2) & 0xFF;
            builder.append(chars.charAt(byte1 >> 2));
            builder.append(chars.charAt(((byte1 & 0x3) << 4) | (byte2 >> 4)));
            builder.append(chars.charAt(((byte2 & 0xF) << 2) | (byte3 >> 6)));
            builder.append(chars.charAt(byte3 & 0x3F));
            i += 3;
        }

        int remaining = length - i;
        if (remaining == 1) {
            int byte1 = (int) uint8Array.getElement(i) & 0xFF;
            builder.append(chars.charAt(byte1 >> 2));
            builder.append(chars.charAt((byte1 & 0x3) << 4));
            if (!omitPadding) {
                builder.append("==");
            }
        } else if (remaining == 2) {
            int byte1 = (int) uint8Array.getElement(i) & 0xFF;
            int byte2 = (int) uint8Array.getElement(i + 1) & 0xFF;
            builder.append(chars.charAt(byte1 >> 2));
            builder.append(chars.charAt(((byte1 & 0x3) << 4) | (byte2 >> 4)));
            builder.append(chars.charAt((byte2 & 0xF) << 2));
            if (!omitPadding) {
                builder.append('=');
            }
        }

        return new JSString(builder.toString());
    }

    /**
     * Uint8Array.prototype.toHex()
     */
    public static JSValue toHex(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!(thisArg instanceof JSUint8Array uint8Array)) {
            return BuiltinErrors.incompatibleReceiver(context, "Uint8Array.prototype.toHex", thisArg);
        }
        if (uint8Array.isOutOfBounds()) {
            return BuiltinErrors.invalidView(context, "Uint8Array.prototype.toHex");
        }

        long sourceLength = uint8Array.getLength();
        if (sourceLength > JSString.MAX_LENGTH / 2L) {
            return context.throwRangeError("Invalid string length");
        }
        int length = (int) sourceLength;
        StringBuilder builder = new StringBuilder(length * 2);
        for (int i = 0; i < length; i++) {
            int byteValue = (int) uint8Array.getElement(i) & 0xFF;
            builder.append(Character.forDigit((byteValue >> 4) & 0xF, 16));
            builder.append(Character.forDigit(byteValue & 0xF, 16));
        }
        return new JSString(builder.toString());
    }

    /**
     * Result of base64/hex decoding. The error field is non-null when a SyntaxError should be thrown. Bytes may still
     * contain valid partial data even when error is set.
     */
    private record DecodeResult(int read, byte[] bytes, String error) {
        private DecodeResult(int read, byte[] output, int written, String error) {
            this(read, written == output.length ? output : Arrays.copyOf(output, written), error);
        }

        private static DecodeResult invalidBase64(int read, byte[] output, int written) {
            return new DecodeResult(read, output, written,
                    "Found a character that cannot be part of a valid base64 string.");
        }
    }
}
