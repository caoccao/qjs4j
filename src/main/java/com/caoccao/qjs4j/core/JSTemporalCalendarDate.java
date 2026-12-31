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

import com.caoccao.qjs4j.core.temporal.IsoDate;
import com.caoccao.qjs4j.core.temporal.calendar.IsoCalendarDate;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalCalendarId;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalEraYear;

/** Shared ISO reference date and calendar slots of PlainDate, PlainYearMonth, and PlainMonthDay. */
public abstract sealed class JSTemporalCalendarDate extends JSObject implements JSTemporalDateValue
        permits JSTemporalPlainDate, JSTemporalPlainMonthDay, JSTemporalPlainYearMonth {
    private final TemporalCalendarId calendarId;
    private final IsoDate isoDate;

    JSTemporalCalendarDate(JSContext context, IsoDate isoDate, TemporalCalendarId calendarId) {
        super(context);
        this.isoDate = isoDate;
        this.calendarId = calendarId;
    }

    public final TemporalCalendarId getCalendarId() {
        return calendarId;
    }

    public final IsoDate getIsoDate() {
        return isoDate;
    }

    @Override
    protected final boolean hasOrdinaryNamedProperties() {
        return true;
    }

    public boolean sameDate(JSTemporalCalendarDate other) {
        return getIsoDate().compareTo(other.getIsoDate()) == 0 && getCalendarId() == other.getCalendarId();
    }

    public final IsoCalendarDate toIsoCalendarDate() {
        return isoDate.toIsoCalendarDate(calendarId);
    }

    public final TemporalEraYear toTemporalEraYear() {
        return isoDate.toTemporalEraYear(calendarId);
    }
}
