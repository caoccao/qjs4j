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

package com.caoccao.qjs4j.core.temporal.duration;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSTemporalDuration;
import com.caoccao.qjs4j.core.JSTypeConversions;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.temporal.TemporalDuration;
import com.caoccao.qjs4j.core.temporal.TemporalError;
import com.caoccao.qjs4j.core.temporal.TemporalUnit;
import com.caoccao.qjs4j.core.temporal.iso.IsoStringParser;

/** Converts what a script passes as a duration: a Temporal.Duration, a string, or an object with some of the fields. */
public final class TemporalDurationConversion {
    /**
     * The number of units, except microseconds and nanoseconds, from which on V8 does not look at the whole duration.
     */
    private static final double MAXIMUM = 0x1p63;

    private TemporalDurationConversion() {
    }

    private static TemporalDuration checked(JSContext context, TemporalDuration duration) {
        return duration.isValid() && duration.isInRange() ? duration : TemporalError.INVALID_DURATION.reject(context);
    }

    /**
     * Read the fields that an object has (ToTemporalPartialDurationRecord).
     *
     * @param context
     *            the context
     * @param value
     *            the object
     * @return the fields, each null when the object does not have it, or null after an error
     */
    private static Double[] fields(JSContext context, JSValue value) {
        if (!(value instanceof JSObject object)) {
            return TemporalError.DURATION_REQUIRED.reject(context);
        }
        Double[] fields = new Double[TemporalUnit.DURATION_PROPERTY_ORDER.size()];
        boolean any = false;
        for (TemporalUnit unit : TemporalUnit.DURATION_PROPERTY_ORDER) {
            JSValue field = object.get(unit.durationProperty());
            if (context.hasPendingException()) {
                return null;
            }
            if (field == null || field instanceof JSUndefined) {
                continue;
            }
            Double integer = toIntegral(context, field);
            if (integer == null) {
                return null;
            }
            if (isTooLarge(integer, unit.rank())) {
                return TemporalError.DURATION_FIELD_OUT_OF_RANGE.reject(context);
            }
            fields[unit.rank()] = integer;
            any = true;
        }
        return any ? fields : TemporalError.DURATION_FIELDS_MISSING.reject(context);
    }

    /**
     * The arguments of the constructor, from the years to the nanoseconds.
     *
     * @param context
     *            the context
     * @param arguments
     *            the arguments
     * @return the duration, or null after an error
     */
    public static TemporalDuration fromArguments(JSContext context, JSValue[] arguments) {
        double[] fields = new double[TemporalUnit.DURATION_PROPERTY_ORDER.size()];
        for (int i = 0; i < Math.min(arguments.length, fields.length); i++) {
            if (arguments[i] instanceof JSUndefined) {
                continue;
            }
            Double integer = toIntegral(context, arguments[i]);
            if (integer == null) {
                return null;
            }
            if (isTooLarge(integer, i)) {
                return TemporalError.INTEGER_OUT_OF_RANGE.reject(context);
            }
            fields[i] = integer;
        }
        return checked(context, TemporalDuration.fromComponents(fields));
    }

    private static boolean isTooLarge(double value, int rank) {
        return rank < TemporalUnit.MICROSECOND.rank() && (value >= MAXIMUM || value < -MAXIMUM);
    }

    /**
     * ToTemporalDuration.
     *
     * @param context
     *            the context
     * @param value
     *            the value
     * @return the duration, or null after an error
     */
    public static TemporalDuration toDuration(JSContext context, JSValue value) {
        if (value instanceof JSTemporalDuration duration) {
            return duration.getDuration();
        }
        if (value instanceof JSString text) {
            TemporalDuration duration = IsoStringParser.parseDuration(context, text.value());
            return duration == null ? null : checked(context, duration);
        }
        if (!(value instanceof JSObject)) {
            return TemporalError.DURATION_ARGUMENT.reject(context);
        }
        return with(context, TemporalDuration.ZERO, value);
    }

    private static Double toIntegral(JSContext context, JSValue value) {
        double number = JSTypeConversions.toDouble(context, value);
        if (context.hasPendingException()) {
            return null;
        }
        return Double.isFinite(number) && number == Math.rint(number)
                ? (Double) number
                : TemporalError.EXPECTED_FINITE_INTEGER.reject(context);
    }

    /**
     * Replace fields of a duration.
     *
     * @param context
     *            the context
     * @param duration
     *            the duration
     * @param value
     *            the object with the new values
     * @return the duration with the new values, or null after an error
     */
    public static TemporalDuration with(JSContext context, TemporalDuration duration, JSValue value) {
        Double[] fields = fields(context, value);
        if (fields == null) {
            return null;
        }
        double[] components = duration.toComponents();
        for (int i = 0; i < fields.length; i++) {
            if (fields[i] != null) {
                components[i] = fields[i];
            }
        }
        return checked(context, TemporalDuration.fromComponents(components));
    }
}
