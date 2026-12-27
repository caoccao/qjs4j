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

package com.caoccao.qjs4j.core.temporal.iso;

import com.caoccao.qjs4j.core.temporal.IsoDate;
import com.caoccao.qjs4j.core.temporal.IsoTime;
import com.caoccao.qjs4j.core.temporal.calendar.TemporalCalendarId;

/**
 * What a string has that a Temporal method gets as a date, a time or both.
 *
 * @param date
 *            the date, which exists but can be outside the range of Temporal, or null
 * @param time
 *            the time, or null without one
 * @param offset
 *            the offset, {@link IsoOffset#ZULU} for a {@code Z}, or null without one
 * @param timeZoneId
 *            the identifier of the time zone in brackets as the string has it, or null without one
 * @param calendar
 *            the calendar, ISO 8601 when the string names none
 */
public record IsoString(IsoDate date, IsoTime time, IsoOffset offset, String timeZoneId, TemporalCalendarId calendar) {
    /**
     * The time, or midnight without one.
     *
     * @return the time
     */
    public IsoTime timeOrMidnight() {
        return time == null ? IsoTime.MIDNIGHT : time;
    }
}
