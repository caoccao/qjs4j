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

package com.caoccao.qjs4j.core.intl.date;

import java.time.format.FormatStyle;

/**
 * What a script asks a date format for.
 *
 * @param calendar
 *            the calendar as ECMA-402 names it
 * @param numberingSystem
 *            the numbering system
 * @param timeZone
 *            the time zone
 * @param hourCycle
 *            the hour cycle, also if only the format for a Temporal object has hours
 * @param localeHourCycle
 *            the hour cycle that an extension of the locale asks for, or null if there is none or an option replaces it
 * @param dateStyle
 *            the style of the date, or null
 * @param timeStyle
 *            the style of the time, or null
 * @param skeleton
 *            the fields without a style, or null
 * @param components
 *            the letters that the fields can have in a skeleton that the script asks for, without the default fields
 * @param zoned
 *            whether the format is for the time zone of a Temporal.ZonedDateTime
 */
public record DateFormatSettings(String calendar, String numberingSystem, String timeZone, String hourCycle,
        String localeHourCycle, FormatStyle dateStyle, FormatStyle timeStyle, String skeleton, String components,
        boolean zoned) {
    /** Whether the script asks for any field but an era or the name of the time zone. */
    boolean hasFields() {
        return components.chars().anyMatch(letter -> "EyMdBhmsS".indexOf(letter) >= 0);
    }

    /** Whether the format for a number has hours. */
    public boolean hasHours() {
        return timeStyle != null
                || skeleton != null && skeleton.chars().anyMatch(letter -> "hHkK".indexOf(letter) >= 0);
    }

    /** Whether the script asks for a style. */
    public boolean hasStyle() {
        return dateStyle != null || timeStyle != null;
    }
}
