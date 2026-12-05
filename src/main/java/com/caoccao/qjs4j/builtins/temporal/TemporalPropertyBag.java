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

package com.caoccao.qjs4j.builtins.temporal;

import com.caoccao.qjs4j.builtins.temporal.plain.TemporalPartialDate;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.temporal.TemporalError;
import com.caoccao.qjs4j.core.temporal.TemporalUtils;
import com.caoccao.qjs4j.core.temporal.calendar.IsoMonth;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalCalendarId;

/**
 * Reads Temporal fields in the order requested by the caller. After an abrupt completion, later getters are skipped.
 */
public class TemporalPropertyBag {
    protected final JSContext context;
    private final JSObject fields;
    private boolean hasTimeField;

    public TemporalPropertyBag(JSContext context, JSObject fields) {
        this.context = context;
        this.fields = fields;
    }

    public TemporalCalendarId calendar() {
        JSValue calendar = valueByKey(JSPropertyKey.CALENDAR);
        return context.hasPendingException() ? null : TemporalCalendarId.createFromCalendarValue(context, calendar);
    }

    public boolean hasDefinedByKey(JSPropertyKey name) {
        JSValue field = valueByKey(name);
        return field != null && !(field instanceof JSUndefined);
    }

    public boolean hasTimeField() {
        return hasTimeField;
    }

    public Integer integer(String name) {
        return integerByKey(JSPropertyKey.fromString(name));
    }

    public Integer integerByKey(JSPropertyKey name) {
        return context.hasPendingException() ? null : TemporalUtils.getOptionalIntegerFieldByKey(context, fields, name);
    }

    public Integer integral(String name) {
        return integralByKey(JSPropertyKey.fromString(name));
    }

    public Integer integralByKey(JSPropertyKey name) {
        if (context.hasPendingException()) {
            return null;
        }
        JSValue value = fields.get(name);
        if (context.hasPendingException() || JSTypeChecking.isUndefinedOrMissing(value)) {
            return null;
        }
        long result = TemporalUtils.toLongIfIntegral(context, value);
        return context.hasPendingException() ? null : (int) result;
    }

    public int integralOrZeroByKey(JSPropertyKey name) {
        Integer value = integralByKey(name);
        return value == null ? 0 : value;
    }

    public IsoMonth monthCode() {
        if (context.hasPendingException()) {
            return null;
        }
        JSValue value = fields.get(JSPropertyKey.MONTH_CODE);
        return context.hasPendingException() ? null : IsoMonth.fromField(context, value);
    }

    public String offset() {
        JSValue value = valueByKey(JSPropertyKey.OFFSET);
        if (context.hasPendingException() || JSTypeChecking.isUndefinedOrMissing(value)) {
            return null;
        }
        if (value instanceof JSString string) {
            return string.value();
        }
        if (value instanceof JSObject) {
            return JSTypeConversions.toJavaString(context, value);
        }
        return context.rejectTypeError("Temporal error: Offset must be string.");
    }

    public Integer positiveDateField(String name) {
        Integer value = integer(name);
        if (value != null && value < 1) {
            return TemporalError.INVALID_ISO_DATE.reject(context);
        }
        return value;
    }

    public TemporalPartialDate readYearAndEra(TemporalCalendarId calendar, Integer day, Integer month,
            String monthCode) {
        Integer year = integerByKey(JSPropertyKey.YEAR);
        String era = calendar.hasEra() ? stringByKey(JSPropertyKey.ERA) : null;
        Integer eraYear = calendar.hasEra() ? integerByKey(JSPropertyKey.ERA_YEAR) : null;
        return new TemporalPartialDate(day, month, monthCode, year, era, eraYear);
    }

    public Integer resolvedYear(TemporalCalendarId calendar, String missingEraMessage) {
        Integer year = integerByKey(JSPropertyKey.YEAR);
        return context.hasPendingException()
                ? null
                : TemporalUtils.resolveEraYear(context, fields, calendar, year, missingEraMessage);
    }

    public String string(String name) {
        return stringByKey(JSPropertyKey.fromString(name));
    }

    public String stringByKey(JSPropertyKey name) {
        return context.hasPendingException() ? null : TemporalUtils.getStringOptionByKey(context, fields, name, null);
    }

    public int time(String name, int fallback) {
        return timeByKey(JSPropertyKey.fromString(name), fallback);
    }

    public int timeByKey(JSPropertyKey name, int fallback) {
        Integer value = integerByKey(name);
        if (value == null) {
            return fallback;
        }
        hasTimeField = true;
        return value;
    }

    public JSValue value(String name) {
        return valueByKey(JSPropertyKey.fromString(name));
    }

    public JSValue valueByKey(JSPropertyKey name) {
        return context.hasPendingException() ? null : fields.get(name);
    }
}
