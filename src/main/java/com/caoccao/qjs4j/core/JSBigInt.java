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

import java.math.BigInteger;
import java.util.Objects;

/**
 * Represents a JavaScript BigInt value. Signed 32-bit operands use primitive arithmetic with exact promotion to
 * BigInteger.
 */
public final class JSBigInt extends JSValue {
    private static final BigInteger INT32_MAX = BigInteger.valueOf(Integer.MAX_VALUE);
    private static final BigInteger INT32_MIN = BigInteger.valueOf(Integer.MIN_VALUE);
    public static final String NAME = "BigInt";

    /** The Java view, materialized on demand for values created by compact arithmetic. */
    private volatile BigInteger boxedValue;
    private final boolean small;
    private final int smallValue;

    public JSBigInt(BigInteger value) {
        boxedValue = value;
        // Comparing to one-word bounds avoids scanning the magnitude of large negative powers of two.
        small = value != null && value.compareTo(INT32_MIN) >= 0 && value.compareTo(INT32_MAX) <= 0;
        smallValue = small ? value.intValue() : 0;
    }

    private JSBigInt(int value) {
        small = true;
        smallValue = value;
    }

    public JSBigInt(long value) {
        small = fitsInInt32(value);
        smallValue = (int) value;
        if (!small) {
            boxedValue = BigInteger.valueOf(value);
        }
    }

    public JSBigInt(String value) {
        this(new BigInteger(value));
    }

    // Arithmetic operations
    public JSBigInt add(JSBigInt other) {
        if (small && other.small) {
            return promoteOnInt32Overflow((long) smallValue + other.smallValue);
        }
        return new JSBigInt(value().add(other.value()));
    }

    // Bitwise operations
    public JSBigInt and(JSBigInt other) {
        if (small && other.small) {
            return new JSBigInt(smallValue & other.smallValue);
        }
        return new JSBigInt(value().and(other.value()));
    }

    private synchronized BigInteger boxSmallValue() {
        if (boxedValue == null) {
            boxedValue = BigInteger.valueOf(smallValue);
        }
        return boxedValue;
    }

    public JSBigInt divide(JSBigInt other) {
        if (small && other.small) {
            // Integer.MIN_VALUE / -1 is 2147483648.
            return promoteOnInt32Overflow((long) smallValue / other.smallValue);
        }
        return new JSBigInt(value().divide(other.value()));
    }

    @Override
    public boolean equals(Object object) {
        if (!(object instanceof JSBigInt other)) {
            return false;
        }
        return small
                ? other.small && smallValue == other.smallValue
                : !other.small && Objects.equals(boxedValue, other.boxedValue);
    }

    @Override
    public int hashCode() {
        return small ? smallValue : Objects.hashCode(boxedValue);
    }

    /** Return the signed 32-bit value without materializing a BigInteger, or the fallback for a wider value. */
    public long int32ValueOr(long fallback) {
        return small ? smallValue : fallback;
    }

    public JSBigInt multiply(JSBigInt other) {
        if (small && other.small) {
            long product = (long) smallValue * other.smallValue;
            return promoteOnInt32Overflow(product);
        }
        return new JSBigInt(value().multiply(other.value()));
    }

    public JSBigInt not() {
        return small ? new JSBigInt(~smallValue) : new JSBigInt(value().not());
    }

    public JSBigInt or(JSBigInt other) {
        if (small && other.small) {
            return new JSBigInt(smallValue | other.smallValue);
        }
        return new JSBigInt(value().or(other.value()));
    }

    public JSBigInt power(JSBigInt exponent) {
        if (small && exponent.small && exponent.smallValue >= 0) {
            int power = exponent.smallValue;
            int bits = Long.SIZE - Long.numberOfLeadingZeros(Math.abs((long) smallValue));
            // Every intermediate exponent is a prefix of power. This bound keeps every product in a signed long.
            if ((long) bits * power < Long.SIZE) {
                long result = 1;
                for (int mask = Integer.highestOneBit(power); mask != 0; mask >>>= 1) {
                    result *= result;
                    if ((power & mask) != 0) {
                        result *= smallValue;
                    }
                }
                return promoteOnInt32Overflow(result);
            }
        }
        return new JSBigInt(value().pow(exponent.value().intValue()));
    }

    public JSBigInt remainder(JSBigInt other) {
        if (small && other.small) {
            return new JSBigInt(smallValue % other.smallValue);
        }
        return new JSBigInt(value().remainder(other.value()));
    }

    public JSBigInt shiftLeft(long bits) {
        if (small && bits >= 0 && bits <= Integer.SIZE) {
            return promoteOnInt32Overflow((long) smallValue << bits);
        }
        return new JSBigInt(value().shiftLeft((int) bits));
    }

    public JSBigInt shiftRight(long bits) {
        if (small && bits >= 0 && bits <= Integer.MAX_VALUE) {
            return new JSBigInt(smallValue >> Math.min(bits, Integer.SIZE - 1));
        }
        return new JSBigInt(value().shiftRight((int) bits));
    }

    public JSBigInt subtract(JSBigInt other) {
        if (small && other.small) {
            return promoteOnInt32Overflow((long) smallValue - other.smallValue);
        }
        return new JSBigInt(value().subtract(other.value()));
    }

    @Override
    public Object toJavaObject() {
        return value();
    }

    @Override
    public String toString() {
        return small ? Integer.toString(smallValue) : boxedValue.toString();
    }

    @Override
    public JSValueType type() {
        return JSValueType.BIGINT;
    }

    public BigInteger value() {
        BigInteger boxed = boxedValue;
        return boxed == null && small ? boxSmallValue() : boxed;
    }

    public JSBigInt xor(JSBigInt other) {
        if (small && other.small) {
            return new JSBigInt(smallValue ^ other.smallValue);
        }
        return new JSBigInt(value().xor(other.value()));
    }

    private static boolean fitsInInt32(long value) {
        return value >= Integer.MIN_VALUE && value <= Integer.MAX_VALUE;
    }

    /** Interpret all 64 bits as the magnitude of an unsigned integer. */
    public static JSBigInt fromUnsignedLong(long value) {
        return value >= 0 ? new JSBigInt(value) : new JSBigInt(BigInteger.valueOf(value & Long.MAX_VALUE).setBit(63));
    }

    /** Narrow only after checking both signed bounds. Overflow keeps the exact widened result. */
    private static JSBigInt promoteOnInt32Overflow(long result) {
        if (fitsInInt32(result)) {
            return new JSBigInt((int) result);
        }
        return new JSBigInt(BigInteger.valueOf(result));
    }
}
