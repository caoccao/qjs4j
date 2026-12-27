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
package com.caoccao.qjs4j.core.temporal.timezone;

import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.temporal.TemporalOptions;

/**
 * How the fields of a time in a time zone become an instant.
 *
 * @param disambiguation
 *            how a local time that the time zone skips or repeats is resolved
 * @param offset
 *            what an offset means that the time zone does not have
 * @param overflow
 *            what happens to fields that are out of range
 */
public record TemporalZonedDateTimeOptions(String disambiguation, String offset, String overflow) {
    /** The values without options. */
    public static final TemporalZonedDateTimeOptions DEFAULT_FROM = new TemporalZonedDateTimeOptions("compatible",
            "reject", "constrain");
    /** The values for a time that keeps its offset where the time zone still has it. */
    public static final TemporalZonedDateTimeOptions KEEP_OFFSET = new TemporalZonedDateTimeOptions("compatible",
            "prefer", "constrain");

    /**
     * Read the options.
     *
     * @param context
     *            the context
     * @param options
     *            the options argument
     * @param defaultOffset
     *            the value of {@code offset} without the option
     * @param method
     *            the name of the method for the errors
     * @return the options, or null after an error
     */
    public static TemporalZonedDateTimeOptions read(JSContext context, JSValue options, String defaultOffset,
            String method) {
        String disambiguation = TemporalOptions.disambiguation(context, options, method);
        if (disambiguation == null) {
            return null;
        }
        String offset = TemporalOptions.offset(context, options, defaultOffset, method);
        String overflow = offset == null ? null : TemporalOptions.overflow(context, options, method);
        return overflow == null ? null : new TemporalZonedDateTimeOptions(disambiguation, offset, overflow);
    }
}
