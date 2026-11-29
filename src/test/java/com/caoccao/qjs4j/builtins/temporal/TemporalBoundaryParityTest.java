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

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/**
 * Temporal at the edges of its tables and ranges: the Persian calendar, the first year of the Chinese calendar's table,
 * an offset that picks one of two wall-clock instants in a repeated hour, and the last representable day. Compared with
 * V8.
 */
public class TemporalBoundaryParityTest extends BaseJavetTest {
    @Test
    public void testCalendarTables() {
        assertStringWithJavet("""
                [Temporal.PlainDate.from('2024-03-20').withCalendar('persian').toString(),
                  Temporal.PlainDate.from({ calendar: 'persian', year: 1403, month: 12, day: 30 }).toString(),
                  Temporal.PlainDate.from('1899-03-01').withCalendar('chinese').toString(),
                  Temporal.PlainDate.from({ calendar: 'chinese', year: 1899, month: 2, day: 1 }).toString(),
                  ...['1899-12-31', '1900-01-01', '1900-01-30', '1900-01-31']
                    .map(date => Temporal.PlainDate.from(date).withCalendar('chinese').toString())].join()""");
    }

    @Test
    public void testCalendarUnitsRelativeToARepeatedHour() {
        // Adding days lands in the repeated hour. Where the reference offset is the earlier one, it and the
        // "compatible" disambiguation pick the same instant. (Where it is the later one, qjs4j keeps it and V8 does
        // not; test262 intl402/Temporal/Duration/compare/relativeto-sub-minute-offset.js relies on the offset.)
        assertStringWithJavet(
                """
                        [Temporal.Duration.from({ days: 1 }).total({ unit: 'hours', relativeTo: '2024-10-26T02:30:00+02:00[Europe/Berlin]' }),
                          Temporal.Duration.from({ days: -1 }).total({ unit: 'hours', relativeTo: '2024-10-28T02:30:00+01:00[Europe/Berlin]' }),
                          Temporal.Duration.from({ weeks: 1 }).total({ unit: 'hours', relativeTo: '2024-10-20T02:30:00+02:00[Europe/Berlin]' }),
                          Temporal.Duration.compare({ days: 1 }, { hours: 24 }, { relativeTo: '2024-10-26T02:30:00+02:00[Europe/Berlin]' })].join()""");
    }

    @Test
    public void testOffsetsAndRanges() {
        assertStringWithJavet(
                """
                        var fields = { timeZone: 'Europe/Berlin', year: 2024, month: 10, day: 27, hour: 2, minute: 30 };
                        var earlier = Temporal.ZonedDateTime.from({ ...fields, offset: '+02:00' }, { offset: 'prefer' });
                        var later = Temporal.ZonedDateTime.from({ ...fields, offset: '+01:00' }, { offset: 'prefer' });
                        var r = [earlier.toString(), later.toString(), String(later.epochNanoseconds - earlier.epochNanoseconds)];
                        try { new Temporal.ZonedDateTime(8640000000000000000000n, 'UTC').hoursInDay; } catch (e) { r.push(e.name); }
                        r.push(new Temporal.ZonedDateTime(-8640000000000000000000n, 'UTC').hoursInDay);
                        try { Temporal.PlainDateTime.from(Temporal.PlainDateTime.prototype); } catch (e) { r.push(e.name); }
                        r.join()""");
    }
}
