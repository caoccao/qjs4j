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

package com.caoccao.qjs4j.builtins.number;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.exceptions.JSErrorException;

import java.math.BigDecimal;
import java.math.BigInteger;

/**
 * Implementation of BigInt constructor and static methods. Based on ES2020 BigInt specification.
 */
public final class BigIntConstructor {
    /**
     * BigInt.asIntN(bits, bigint) ES2020 20.2.2.1 Wraps a BigInt value to a signed integer of the given bit width.
     */
    public static JSValue asIntN(JSContext context, JSValue thisArg, JSValue[] args) {
        return truncate(context, args, true);
    }

    /**
     * BigInt.asUintN(bits, bigint) ES2020 20.2.2.2 Wraps a BigInt value to an unsigned integer of the given bit width.
     */
    public static JSValue asUintN(JSContext context, JSValue thisArg, JSValue[] args) {
        return truncate(context, args, false);
    }

    /**
     * BigInt(value) ES2020 20.2.1 Creates a new BigInt value from a number or string. Note: BigInt cannot be called
     * with new operator in ES2020.
     */
    public static JSValue call(JSContext context, JSValue thisArg, JSValue[] args) {
        JSValue arg = JSValue.argumentOrUndefined(args, 0);

        // Step 2: Let prim be ? ToPrimitive(value, number).
        if (!JSTypeConversions.isPrimitive(arg)) {
            arg = JSTypeConversions.toPrimitive(context, arg, JSTypeConversions.PreferredType.NUMBER);
            if (context.hasPendingException()) {
                return context.getPendingException();
            }
        }

        // Step 3: Return the value from ToBigInt(prim) conversion table.
        if (arg instanceof JSBigInt bigInt) {
            return bigInt;
        } else if (arg instanceof JSNumber number) {
            double value = number.value();
            // Check if value is an integer
            if (value != Math.floor(value) || Double.isInfinite(value) || Double.isNaN(value)) {
                return context.throwRangeError(
                        "The number " + number + " cannot be converted to a BigInt because it is not an integer");
            }
            // Use BigDecimal for exact conversion to handle values outside long range
            BigInteger bigIntValue = new BigDecimal(value).toBigInteger();
            return new JSBigInt(bigIntValue);
        } else if (arg instanceof JSString string) {
            String stringValue = string.value().trim();
            JSBigInt parsed = JSTypeConversions.stringToBigInt(stringValue);
            if (parsed == null) {
                return context.throwSyntaxError("Cannot convert " + stringValue + " to a BigInt");
            }
            return parsed;
        } else if (arg instanceof JSBoolean booleanValue) {
            return new JSBigInt(booleanValue.value() ? 1L : 0L);
        } else if (arg instanceof JSSymbol symbol) {
            return context.throwTypeError("Cannot convert " + symbol.toJavaObject() + " to a BigInt");
        } else if (arg instanceof JSUndefined) {
            return context.throwTypeError("Cannot convert undefined to a BigInt");
        } else if (arg instanceof JSNull) {
            return context.throwTypeError("Cannot convert null to a BigInt");
        } else {
            return context.throwTypeError("Cannot convert value to BigInt");
        }
    }

    private static JSValue truncate(JSContext context, JSValue[] args, boolean signed) {
        JSValue bitsArg = JSValue.argumentOrUndefined(args, 0);
        JSValue bigIntArg = JSValue.argumentOrUndefined(args, 1);
        try {
            double bitCount = bitsArg instanceof JSUndefined ? 0 : JSTypeConversions.toInteger(context, bitsArg);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            if (bitCount < 0 || bitCount > NumberPrototype.MAX_SAFE_INTEGER) {
                return context.throwRangeError("Invalid value " + JSCall.describeValue(JSNumber.of(bitCount))
                        + ": not (convertible to) a safe integer");
            }
            long bits = (long) bitCount;
            JSBigInt bigInt = JSTypeConversions.toBigInt(context, bigIntArg);
            if (context.hasPendingException()) {
                return JSUndefined.INSTANCE;
            }
            return wrap(bits, bigInt, signed);
        } catch (JSErrorException e) {
            return context.throwError(e);
        }
    }

    private static JSBigInt wrap(long width, JSBigInt bigInt, boolean signed) {
        if (width == 0) {
            return new JSBigInt(BigInteger.ZERO);
        }
        BigInteger value = bigInt.value();
        if (width > Integer.MAX_VALUE
                && (signed ? value.bitLength() < width : value.signum() >= 0 && value.bitLength() <= width)) {
            return bigInt;
        }
        int bits = (int) width;
        BigInteger modulus = BigInteger.ONE.shiftLeft(bits);
        BigInteger result = value.mod(modulus);
        if (signed && result.testBit(bits - 1)) {
            result = result.subtract(modulus);
        }
        return new JSBigInt(result);
    }
}
