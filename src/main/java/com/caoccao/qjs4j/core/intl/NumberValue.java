/*
 * Copyright (c) 2026-2027. caoccao.com Sam Cao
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

package com.caoccao.qjs4j.core.intl;

import com.caoccao.qjs4j.builtins.number.NumberPrototype;
import com.caoccao.qjs4j.utils.DtoaConverter;

import java.math.BigDecimal;
import java.math.BigInteger;

/**
 * A number to format: an exact decimal number of any size, an infinity or NaN.
 *
 * @param magnitude
 *            the number without its sign, or null for an infinity and NaN
 * @param negative
 *            whether the number is negative, including negative zero
 * @param infinite
 *            whether the number is an infinity
 */
public record NumberValue(BigDecimal magnitude, boolean negative, boolean infinite) {
    private static final NumberValue NAN = new NumberValue(null, false, false);

    boolean isNaN() {
        return magnitude == null && !infinite;
    }

    boolean isZero() {
        return magnitude != null && magnitude.signum() == 0;
    }

    public static NumberValue of(BigDecimal value, boolean negative) {
        return new NumberValue(value.abs(), negative, false);
    }

    public static NumberValue of(BigInteger value) {
        return of(new BigDecimal(value), value.signum() < 0);
    }

    public static NumberValue of(double value) {
        if (Double.isNaN(value)) {
            return NAN;
        }
        boolean negative = Double.doubleToRawLongBits(value) < 0;
        if (Double.isInfinite(value)) {
            return new NumberValue(null, negative, true);
        }
        // A cast is a faster way to the digits of an integer than its shortest decimal text, where both are the same.
        long integer = (long) value;
        boolean exact = integer == value && Math.abs(value) <= NumberPrototype.MAX_SAFE_INTEGER;
        return of(exact ? BigDecimal.valueOf(integer) : new BigDecimal(DtoaConverter.convert(value)), negative);
    }
}
