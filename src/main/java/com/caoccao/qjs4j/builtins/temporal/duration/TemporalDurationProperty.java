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

import com.caoccao.qjs4j.builtins.temporal.TemporalReceiver;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.temporal.TemporalDuration;
import com.caoccao.qjs4j.core.temporal.TemporalUnit;

import java.util.List;
import java.util.function.ToDoubleFunction;

/** Duration component accessors. */
public enum TemporalDurationProperty implements JSNativeCallback {
    DAYS(TemporalUnit.DAY, TemporalDuration::days),
    HOURS(TemporalUnit.HOUR, TemporalDuration::hours),
    MICROSECONDS(TemporalUnit.MICROSECOND, TemporalDuration::microseconds),
    MILLISECONDS(TemporalUnit.MILLISECOND, TemporalDuration::milliseconds),
    MINUTES(TemporalUnit.MINUTE, TemporalDuration::minutes),
    MONTHS(TemporalUnit.MONTH, TemporalDuration::months),
    NANOSECONDS(TemporalUnit.NANOSECOND, TemporalDuration::nanoseconds),
    SECONDS(TemporalUnit.SECOND, TemporalDuration::seconds),
    WEEKS(TemporalUnit.WEEK, TemporalDuration::weeks),
    YEARS(TemporalUnit.YEAR, TemporalDuration::years);

    public static final List<TemporalDurationProperty> COMPONENTS = List.of(YEARS, MONTHS, WEEKS, DAYS, HOURS, MINUTES,
            SECONDS, MILLISECONDS, MICROSECONDS, NANOSECONDS);
    private final ToDoubleFunction<TemporalDuration> component;
    private final JSPropertyKey key;

    TemporalDurationProperty(TemporalUnit unit, ToDoubleFunction<TemporalDuration> component) {
        key = unit.durationProperty();
        this.component = component;
    }

    @Override
    public JSValue call(JSContext context, JSValue receiver, JSValue... args) {
        JSTemporalDuration duration = TemporalReceiver.DURATION.require(context, receiver, propertyName());
        return duration == null ? JSUndefined.INSTANCE : JSNumber.of(component.applyAsDouble(duration.getDuration()));
    }

    public String propertyName() {
        return key.asString();
    }
}
