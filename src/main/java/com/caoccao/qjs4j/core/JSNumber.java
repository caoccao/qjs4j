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

package com.caoccao.qjs4j.core;

import com.caoccao.qjs4j.utils.DtoaConverter;

/**
 * Represents a JavaScript number value (IEEE 754 double-precision).
 */
public final class JSNumber extends JSValue {
    /**
     * Shared instances of the integers {@link #CACHE_LOW} to {@link #CACHE_HIGH}, which include the time zone offsets
     * in minutes that the Date APIs return.
     */
    private static final JSNumber[] CACHE;

    private static final int CACHE_HIGH = 2048;

    private static final int CACHE_LOW = -2048;

    public static final String NAME = "number";

    static {
        CACHE = new JSNumber[CACHE_HIGH - CACHE_LOW + 1];
        for (int i = CACHE_LOW; i <= CACHE_HIGH; i++) {
            CACHE[i - CACHE_LOW] = new JSNumber(i);
        }
    }

    private final double value;

    public JSNumber(double value) {
        this.value = value;
    }

    @Override
    public boolean equals(Object object) {
        return object instanceof JSNumber other && Double.compare(value, other.value) == 0;
    }

    @Override
    public int hashCode() {
        return Double.hashCode(value);
    }

    @Override
    public Object toJavaObject() {
        return value;
    }

    @Override
    public String toString() {
        return DtoaConverter.convert(value);
    }

    @Override
    public JSValueType type() {
        return JSValueType.NUMBER;
    }

    public double value() {
        return value;
    }

    /**
     * Returns a JSNumber for the given double value. Uses a cache for small integer values to reduce allocation.
     */
    public static JSNumber of(double value) {
        int intVal = (int) value;
        if (intVal == value && intVal >= CACHE_LOW && intVal <= CACHE_HIGH) {
            // Exclude -0.0 which must remain distinct from +0.0
            if (intVal == 0 && Double.doubleToRawLongBits(value) != 0L) {
                return new JSNumber(value);
            }
            return CACHE[intVal - CACHE_LOW];
        }
        return new JSNumber(value);
    }

    /**
     * Returns a JSNumber for the given int value. Uses a cache for small integer values to reduce allocation.
     */
    public static JSNumber of(int value) {
        if (value >= CACHE_LOW && value <= CACHE_HIGH) {
            return CACHE[value - CACHE_LOW];
        }
        return new JSNumber(value);
    }

    /**
     * Returns a JSNumber for the given long value. Uses a cache for small integer values to reduce allocation.
     */
    public static JSNumber of(long value) {
        if (value >= CACHE_LOW && value <= CACHE_HIGH) {
            return CACHE[(int) value - CACHE_LOW];
        }
        return new JSNumber(value);
    }
}
