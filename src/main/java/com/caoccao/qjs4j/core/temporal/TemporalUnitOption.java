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

package com.caoccao.qjs4j.core.temporal;

import com.caoccao.qjs4j.core.JSContext;

/**
 * The value of an option that is a unit.
 *
 * @param unit
 *            the unit, or null for {@code auto} and without a value
 * @param auto
 *            whether the value is {@code auto}
 */
public record TemporalUnitOption(TemporalUnit unit, boolean auto) {
    /** {@code auto}. */
    private static final TemporalUnitOption AUTO = new TemporalUnitOption(null, true);
    /** An option without a value. */
    public static final TemporalUnitOption UNSET = new TemporalUnitOption(null, false);

    /** Whether the option has no value. */
    public boolean isUnset() {
        return this == UNSET;
    }

    /** The unit, or another one for {@code auto} and without a value. */
    public TemporalUnit orElse(TemporalUnit fallback) {
        return unit == null ? fallback : unit;
    }

    /**
     * Whether the unit is one that a time has (ValidateTemporalUnitValue).
     *
     * @param context
     *            the context
     * @param dayAllowed
     *            whether the unit can also be a day
     * @return whether it is one or there is no value; otherwise a RangeError is pending
     */
    public boolean requireTimeUnit(JSContext context, boolean dayAllowed) {
        if (auto) {
            TemporalError.AUTO_UNIT.raise(context);
        } else if (unit != null && unit.isDateUnit() && !(dayAllowed && unit == TemporalUnit.DAY)) {
            TemporalError.UNIT_GROUP.raise(context);
        }
        return !context.hasPendingException();
    }

    /**
     * The option for its value.
     *
     * @param name
     *            the value: a unit in the singular or in the plural, or {@code auto}
     * @return the option, or null for another value
     */
    static TemporalUnitOption of(String name) {
        if ("auto".equals(name)) {
            return AUTO;
        }
        return TemporalUnit.fromString(name).map(unit -> new TemporalUnitOption(unit, false)).orElse(null);
    }
}
