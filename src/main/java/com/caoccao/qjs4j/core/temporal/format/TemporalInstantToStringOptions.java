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

package com.caoccao.qjs4j.core.temporal.format;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.temporal.TemporalTimeZone;
import com.caoccao.qjs4j.core.temporal.TemporalUnit;
import com.caoccao.qjs4j.core.temporal.rounding.TemporalRoundingMode;

public record TemporalInstantToStringOptions(TemporalFractionalSecondDigitsOption fractionalSecondDigitsOption,
        TemporalRoundingMode roundingMode, TemporalUnit smallestUnit,
        String timeZoneId) implements TemporalTimePrecision {
    public static final TemporalInstantToStringOptions DEFAULT = new TemporalInstantToStringOptions(
            TemporalFractionalSecondDigitsOption.autoOption(), TemporalRoundingMode.TRUNC, null, null);

    public static TemporalInstantToStringOptions read(JSContext context, JSValue optionsArg) {
        return TemporalTimeStringOptions.readOptions(context, optionsArg, "Temporal error: Options must be an object.",
                DEFAULT, TemporalInstantToStringOptions::readFields);
    }

    private static TemporalInstantToStringOptions readFields(JSContext context, JSObject optionsObject) {
        TemporalFractionalSecondDigitsOption fractionalSecondDigitsOption = TemporalFractionalSecondDigitsOption
                .read(context, optionsObject);
        if (fractionalSecondDigitsOption == null) {
            return null;
        }
        TemporalTimeStringOptions options = TemporalTimeStringOptions.read(context, optionsObject);
        if (options == null) {
            return null;
        }
        JSValue timeZoneValue = optionsObject.get(JSPropertyKey.TIME_ZONE);
        if (context.hasPendingException()) {
            return null;
        }

        TemporalPlainTimeToStringSettings time = options.resolve(context, fractionalSecondDigitsOption,
                TemporalUnit.MINUTE, "Temporal error: Invalid smallest unit.");
        if (time == null) {
            return null;
        }
        String timeZoneId = null;
        if (!JSTypeChecking.isUndefinedOrMissing(timeZoneValue)) {
            timeZoneId = TemporalTimeZone.toTimeZoneIdentifier(context, timeZoneValue);
            if (timeZoneId == null) {
                return null;
            }
        }

        return new TemporalInstantToStringOptions(fractionalSecondDigitsOption, time.roundingMode(),
                time.smallestUnit(), timeZoneId);
    }

    @Override
    public boolean autoFractionalSecondDigits() {
        return smallestUnit == null && fractionalSecondDigitsOption.auto();
    }

    @Override
    public int fractionalSecondDigits() {
        return smallestUnit == null
                ? fractionalSecondDigitsOption.digits()
                : smallestUnit.getStringFractionalSecondDigits();
    }

    @Override
    public long roundingIncrementNanoseconds() {
        return smallestUnit == null
                ? fractionalSecondDigitsOption.roundingIncrementNanoseconds()
                : smallestUnit.getStringRoundingIncrementNanoseconds();
    }
}
