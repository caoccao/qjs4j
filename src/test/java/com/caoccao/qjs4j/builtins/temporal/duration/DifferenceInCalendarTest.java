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

package com.caoccao.qjs4j.builtins.temporal.duration;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/**
 * Differences between times in calendars whose months are not those of the ISO calendar, and across changes of the
 * offset. Compared with V8.
 */
public class DifferenceInCalendarTest extends BaseJavetTest {
    @Test
    public void testChangesOfTheOffset() {
        assertStringWithJavet(
                """
                        const times = ['2024-03-30T02:45', '2024-03-31T03:15', '2024-03-31T03:30', '2024-03-31T23:45', '2024-10-26T02:30', '2024-10-27T02:30', '2024-10-27T01:00', '2024-11-03T01:30'];
                        ['Europe/Berlin', 'America/New_York', 'Australia/Lord_Howe'].map((zone) => times.flatMap((first) => times.map((second) =>
                          Temporal.ZonedDateTime.from(first + '[' + zone + ']').until(second + '[' + zone + ']', { largestUnit: 'months' }).toString())).join()).join('\\n');""",
                """
                        const from = Temporal.ZonedDateTime.from('2024-10-26T02:30[Europe/Berlin]');
                        ['ceil', 'floor', 'trunc', 'expand', 'halfExpand', 'halfEven'].map((roundingMode) => [['days', 'hours', 6], ['weeks', 'hours', 1], ['hours', 'hours', 6], ['days', 'minutes', 30], ['months', 'hours', 12]].map(([largestUnit, smallestUnit, roundingIncrement]) =>
                          ['2024-10-27T02:31[Europe/Berlin]', '2024-10-29T11:17[Europe/Berlin]', '2024-10-20T23:59[Europe/Berlin]'].map((to) =>
                            from.until(to, { largestUnit, smallestUnit, roundingIncrement, roundingMode }).toString()).join()).join()).join('\\n');""");
    }

    @Test
    public void testDayWithoutTheTimeOfTheStart() {
        // Rounding the time of the last day goes beyond this day, because Samoa skipped the one before.
        assertStringWithJavet(
                """
                        Temporal.ZonedDateTime.from('2024-10-26T23:45[Pacific/Apia]')
                          .until('2011-12-31T23:45[Pacific/Apia]', { largestUnit: 'months', smallestUnit: 'minutes', roundingIncrement: 2 }).toString();""");
    }

    @Test
    public void testMonthsOfDifferentLengths() {
        assertStringWithJavet(
                """
                        [
                          ['2019-12-31T10:00', '2025-03-01T03:15', 'months', 'months', 1, 'halfExpand'], ['2019-12-31T10:00', '2025-03-01T03:15', 'years', 'months', 1, 'ceil'], ['2024-10-31T00:00', '2018-02-17T12:00', 'days', 'days', 1, 'halfEven'],
                          ['2024-01-31T10:00', '2024-02-29T09:00', 'months', 'days', 1, 'halfExpand'], ['2024-01-31T10:00', '2024-02-29T11:00', 'months', 'weeks', 1, 'halfExpand'], ['2024-05-31T00:00', '2024-02-29T00:01', 'months', 'months', 2, 'expand']
                        ].flatMap(([first, second, largestUnit, smallestUnit, roundingIncrement, roundingMode]) => ['iso8601', 'buddhist', 'hebrew', 'persian'].flatMap((calendar) => ['', '[America/New_York]'].map((zone) => {
                          const type = zone === '' ? Temporal.PlainDateTime : Temporal.ZonedDateTime;
                          return type.from(first + zone).withCalendar(calendar).until(type.from(second + zone).withCalendar(calendar), { largestUnit, smallestUnit, roundingIncrement, roundingMode }).toString();
                        }))).join();""");
    }

    @Test
    public void testTimesInCalendars() {
        assertStringWithJavet(
                """
                        ['iso8601', 'hebrew', 'chinese', 'persian', 'coptic', 'islamic-civil', 'indian'].map((calendar) =>
                          [['2024-01-31T10:00', '2024-05-05T03:00'], ['2024-05-05T03:00', '2022-02-28T23:30'], ['2020-02-29T00:00', '2021-03-29T12:00'], ['2019-12-31T23:59', '2024-02-29T00:01']].flatMap(([first, second]) =>
                            [['years', 'nanoseconds'], ['months', 'hours'], ['years', 'days'], ['weeks', 'hours'], ['months', 'months'], ['days', 'minutes']].flatMap(([largestUnit, smallestUnit]) => [
                              Temporal.PlainDateTime.from(first).withCalendar(calendar).until(Temporal.PlainDateTime.from(second).withCalendar(calendar), { largestUnit, smallestUnit }).toString(),
                              Temporal.ZonedDateTime.from(first + '[UTC]').withCalendar(calendar).since(Temporal.ZonedDateTime.from(second + '[UTC]').withCalendar(calendar), { largestUnit, smallestUnit }).toString()
                            ])).join()).join('\\n');""");
    }
}
