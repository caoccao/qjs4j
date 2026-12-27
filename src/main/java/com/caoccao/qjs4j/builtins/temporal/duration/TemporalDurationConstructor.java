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

package com.caoccao.qjs4j.builtins.temporal.duration;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.temporal.TemporalDuration;
import com.caoccao.qjs4j.core.temporal.TemporalError;
import com.caoccao.qjs4j.core.temporal.TemporalUtils;
import com.caoccao.qjs4j.core.temporal.duration.TemporalDurationConversion;

import java.time.*;

/**
 * Implementation of Temporal.Duration constructor and static methods.
 */
public final class TemporalDurationConstructor {
    private TemporalDurationConstructor() {
    }

    /**
     * Temporal.Duration.compare(one, two)
     */
    public static JSValue compare(JSContext context, JSValue thisArg, JSValue[] args) {
        JSValue oneArg = JSValue.argumentOrUndefined(args, 0);
        JSValue twoArg = JSValue.argumentOrUndefined(args, 1);
        JSValue optionsArg = JSValue.argumentOrUndefined(args, 2);

        TemporalDuration firstRecord = TemporalDurationConversion.toDuration(context, oneArg);
        if (firstRecord == null) {
            return JSUndefined.INSTANCE;
        }
        TemporalDuration secondRecord = TemporalDurationConversion.toDuration(context, twoArg);
        if (secondRecord == null) {
            return JSUndefined.INSTANCE;
        }
        JSValue relativeToValue = TemporalRelativeTo.read(context, optionsArg);
        TemporalRelativeTo relativeToReference = TemporalRelativeTo.parseRelativeToValue(context, relativeToValue);
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }

        if (firstRecord.equals(secondRecord)) {
            return JSNumber.of(0);
        }

        boolean firstHasCalendarUnits = firstRecord.hasCalendarUnits();
        boolean secondHasCalendarUnits = secondRecord.hasCalendarUnits();
        if ((firstHasCalendarUnits || secondHasCalendarUnits) && relativeToReference == null) {
            return TemporalError.STARTING_POINT_REQUIRED.undefined(context);
        }

        Integer comparison = relativeToReference == null
                ? Integer.valueOf(firstRecord.dayTimeNanoseconds().compareTo(secondRecord.dayTimeNanoseconds()))
                : relativeToReference.durations(context).compare(firstRecord, secondRecord);
        return comparison == null ? JSUndefined.INSTANCE : JSNumber.of(comparison);
    }

    /**
     * Temporal.Duration(years?, months?, weeks?, days?, hours?, minutes?, seconds?, milliseconds?, microseconds?,
     * nanoseconds?)
     */
    public static JSValue construct(JSContext context, JSValue thisArg, JSValue[] args) {
        if (!TemporalUtils.requireNewTarget(context, "Duration")) {
            return JSUndefined.INSTANCE;
        }

        TemporalDuration record = TemporalDurationConversion.fromArguments(context, args);
        if (record == null) {
            return JSUndefined.INSTANCE;
        }

        JSObject resolvedPrototype = TemporalUtils.resolveTemporalPrototype(context, "Duration");
        if (context.hasPendingException()) {
            return JSUndefined.INSTANCE;
        }
        return JSTemporalDuration.create(context, record, resolvedPrototype);
    }

    /**
     * Temporal.Duration.from(item)
     */
    public static JSValue from(JSContext context, JSValue thisArg, JSValue[] args) {
        JSValue item = JSValue.argumentOrUndefined(args, 0);
        return toTemporalDuration(context, item);
    }

    /**
     * ToTemporalDuration abstract operation.
     */
    public static JSValue toTemporalDuration(JSContext context, JSValue item) {
        TemporalDuration record = TemporalDurationConversion.toDuration(context, item);
        return record == null ? JSUndefined.INSTANCE : JSTemporalDuration.create(context, record);
    }
}
