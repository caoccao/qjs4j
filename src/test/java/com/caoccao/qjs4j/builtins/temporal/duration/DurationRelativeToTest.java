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
 * The option {@code relativeTo} of durations: what it can be, and that its calendar and its time zone decide how long
 * years, months and days are. Compared with V8.
 */
public class DurationRelativeToTest extends BaseJavetTest {
    @Test
    public void testAnnotations() {
        assertStringWithJavet(
                """
                        const dates = [
                          '2020-01-31', '2020-01-31T03:04', '2020-01-31T03:04:60', '2020-01-31T03:04Z', '2020-01-31T03:04+01:00', '2020-01-31T03:04+01:00:30', '2020-01-31+01:00',
                          '2020-02-30', '2020-01', '-000000-01-01', '-271821-04-19', '-271821-04-18', '+275760-09-14', ''
                        ];
                        const annotations = [
                          '', '[u-ca=gregory]', '[!u-ca=iso8601]', '[u-ca=hebrew]', '[u-ca=xyz]', '[foo=bar]', '[!foo=bar]', '[UTC]', '[UTC][u-ca=hebrew]', '[+01:00]', '[+01]',
                          '[Europe/Paris][foo=bar]', '[Etc/GMT+1]', '[u-ca=gregory][UTC]', '[Bad/Zone]', '[1a]', '[UTC'
                        ];
                        dates.map((date) => annotations.map((annotation) => {
                          try { return new Temporal.Duration(0, 1, 0, 3).total({ unit: 'days', relativeTo: date + annotation }); } catch (error) { return error.name; }
                        }).join()).join('\\n');""");
    }

    @Test
    public void testCalendarsOfDates() {
        assertStringWithJavet(
                """
                        const calendars = ['iso8601', 'gregory', 'japanese', 'hebrew', 'chinese', 'persian', 'indian', 'coptic', 'islamic-civil', 'islamic-umalqura'];
                        const durations = [{ months: 1 }, { years: 1 }, { years: 2, months: 3, days: 40 }, { months: -5, days: -3 }, { days: 400, hours: 30 }];
                        calendars.map((calendar) => ['2024-01-31', '2024-03-01'].flatMap((text) => {
                          const relativeTo = Temporal.PlainDate.from(text).withCalendar(calendar);
                          return durations.map((fields) => {
                            const duration = Temporal.Duration.from(fields);
                            return [
                              duration.total({ unit: 'days', relativeTo }), duration.total({ unit: 'months', relativeTo }), duration.total({ unit: 'years', relativeTo }), duration.total({ unit: 'hours', relativeTo }),
                              duration.round({ largestUnit: 'years', relativeTo }), duration.round({ largestUnit: 'months', relativeTo }), duration.round({ largestUnit: 'days', relativeTo }),
                              Temporal.Duration.compare(duration, { days: 30 }, { relativeTo }), Temporal.Duration.compare(duration, { months: 13 }, { relativeTo })
                            ].join();
                          });
                        }).join(';')).join('\\n');""");
    }

    @Test
    public void testCalendarsOfInstants() {
        assertStringWithJavet(
                """
                        ['iso8601', 'hebrew', 'chinese', 'persian', 'islamic-civil'].map((calendar) => ['2024-03-30T02:30', '2024-10-26T02:30', '2024-01-31T00:00'].flatMap((text) => {
                          const relativeTo = Temporal.ZonedDateTime.from(text + '[Europe/Berlin]').withCalendar(calendar);
                          return [{ days: 1 }, { months: 1, hours: 25 }, { years: -1, days: -20 }, { hours: 2000 }].map((fields) => {
                            const duration = Temporal.Duration.from(fields);
                            return [
                              duration.total({ unit: 'hours', relativeTo }), duration.total({ unit: 'days', relativeTo }), duration.total({ unit: 'months', relativeTo }),
                              duration.round({ largestUnit: 'years', relativeTo }), duration.round({ largestUnit: 'months', smallestUnit: 'hours', roundingIncrement: 6, relativeTo }),
                              duration.round({ largestUnit: 'days', relativeTo })
                            ].join();
                          });
                        }).join(';')).join('\\n');""");
    }

    @Test
    public void testDaysOfOtherLengths() {
        assertStringWithJavet(
                """
                        const compare = (first, second, relativeTo) => Temporal.Duration.compare(first, second, { relativeTo });
                        [
                          compare({ days: 1 }, { hours: 24 }, '2024-10-26T12:00[Europe/Berlin]'), compare({ days: 1 }, { hours: 24 }, '2024-03-30T12:00[Europe/Berlin]'), compare({ days: 1 }, { hours: 24 }, '2024-10-26'),
                          compare({ hours: 24 }, { minutes: 1440 }, '2024-10-26T12:00[Europe/Berlin]'), compare({ months: 1 }, { days: 31 }, '2024-10-01T00:00[Europe/Berlin]'),
                          Temporal.Duration.from({ hours: 5 }).round({ largestUnit: 'days', smallestUnit: 'days', roundingMode: 'ceil', relativeTo: '2024-10-27T02:30+01:00[Europe/Berlin]' }),
                          Temporal.Duration.from({ hours: 6 }).total({ unit: 'days', relativeTo: '2024-10-27T02:30+01:00[Europe/Berlin]' }), Temporal.Duration.from({ hours: 6 }).total({ unit: 'days', relativeTo: '2024-10-27T02:30+02:00[Europe/Berlin]' }),
                          Temporal.Duration.from({ hours: 24, minutes: 50 }).round({ largestUnit: 'days', smallestUnit: 'hours', relativeTo: '2024-10-26T12:00[Europe/Berlin]' }),
                          Temporal.Duration.from({ hours: 23, minutes: 50 }).round({ largestUnit: 'days', smallestUnit: 'hours', relativeTo: '2024-03-30T12:00[Europe/Berlin]' })
                        ].join();""");
    }

    @Test
    public void testExactDurationsStay() {
        // V8 adds a unit when it rounds a duration that already is a whole number of larger units.
        assertEvalString(
                """
                        [
                          Temporal.Duration.from({ months: 7 }).round({ largestUnit: 'months', smallestUnit: 'weeks', relativeTo: '2023-01-28' }),
                          Temporal.Duration.from({ years: 2 }).round({ largestUnit: 'years', smallestUnit: 'months', roundingMode: 'expand', relativeTo: '2024-06-28[u-ca=hebrew]' }),
                          Temporal.Duration.from({ months: -19 }).round({ largestUnit: 'years', smallestUnit: 'days', relativeTo: '1999-12-15T03:04[Europe/Berlin]' })
                        ].join();""",
                "P7M,P2Y,-P1Y7M");
    }

    @Test
    public void testObjects() {
        assertStringWithJavet(
                """
                        [
                          { year: 2024, month: 1, day: 31 }, { year: 5784, monthCode: 'M05L', day: 30, calendar: 'hebrew' }, { year: 5785, monthCode: 'M05L', day: 30, calendar: 'hebrew' },
                          { era: 'reiwa', eraYear: 6, month: 2, day: 31, calendar: 'japanese' }, { year: 1403, month: 12, day: 30, calendar: 'persian', timeZone: 'Europe/Berlin' },
                          { year: 2024, month: 3, day: 30, hour: 2, minute: 30, timeZone: 'Europe/Berlin' }, { year: 2024, month: 3, day: 30, timeZone: 'Europe/Berlin', offset: '+01:00' },
                          { year: 2024, month: 3, day: 30, timeZone: 'Europe/Berlin', offset: '+05:00' }, { year: 2024, month: 13, day: 1 }, { year: 2024, day: 1 }, { month: 1, day: 1 }, {},
                          { year: 2024, monthCode: 'M13', day: 1 }, { year: 2024, month: 1, day: 1, calendar: '2020-01-02T03:04Z[u-ca=gregory]' }, 5, null, true, Symbol.iterator, () => {}
                        ].map((relativeTo) => {
                          try { return Temporal.Duration.from({ months: 1, days: 2 }).round({ largestUnit: 'days', relativeTo }).toString(); } catch (error) { return error.name; }
                        }).join();""");
    }

    @Test
    public void testRange() {
        assertStringWithJavet(
                """
                              const last = new Temporal.ZonedDateTime(86400_0000_0000_000_000_000n, 'UTC');
                              [
                                () => new Temporal.Duration().round({ largestUnit: 'days', smallestUnit: 'minutes', relativeTo: last }), () => new Temporal.Duration().round({ largestUnit: 'hours', relativeTo: last }),
                                () => new Temporal.Duration(0, 0, 0, 0, -1).round({ largestUnit: 'days', relativeTo: last }), () => new Temporal.Duration(0, 0, 0, 0, 1).round({ largestUnit: 'days', relativeTo: last }),
                                () => new Temporal.Duration(0, 1).total({ unit: 'days', relativeTo: '-271821-04-19' }), () => new Temporal.Duration(0, 1).total({ unit: 'days', relativeTo: '+275760-09-01' }),
                                () => new Temporal.Duration(600000).round({ largestUnit: 'years', relativeTo: '2020-01-01' }), () => new Temporal.Duration().total({ unit: 'days', relativeTo: '-271821-04-19' }),
                        () => Temporal.Duration.compare({ days: 1 }, { days: 2 }, { relativeTo: '-271821-04-18' }), () => Temporal.Duration.compare({ days: 1 }, { days: 2 }, { relativeTo: '-271821-04-19' }), () => last.until(last, { largestUnit: 'days', smallestUnit: 'minutes' }),
                                () => new Temporal.Duration(1000).round({ largestUnit: 'nanoseconds', relativeTo: '2020-01-01' })
                              ].map((run) => { try { return String(run()); } catch (error) { return error.name; } }).join();""");
    }

    @Test
    public void testRoundingToLargerUnits() {
        assertStringWithJavet(
                """
                        [
                          [{ weeks: 7, hours: 41 }, 'years', 'days', 1, 'halfExpand', '2023-10-31[u-ca=islamic-umalqura]'], [{ weeks: -3, days: -179, hours: -21 }, 'months', 'days', 1, 'halfExpand', '2024-03-31'],
                          [{ days: 6, hours: 23 }, 'months', 'days', 1, 'halfExpand', '2024-03-31'], [{ days: 6, hours: 23 }, 'weeks', 'days', 1, 'halfExpand', '2024-03-31'], [{ days: 30, hours: 23 }, 'months', 'hours', 6, 'ceil', '2024-01-01'],
                          [{ months: 11, days: 30, hours: 20 }, 'years', 'days', 1, 'halfExpand', '2024-01-01'], [{ months: 11, days: 30, hours: 20 }, 'months', 'days', 1, 'halfExpand', '2024-01-01[u-ca=hebrew]'],
                          [{ months: 20, hours: 1 }, 'months', 'months', 2, 'expand', '2020-02-28[u-ca=ethiopic]'], [{ years: 4 }, 'weeks', 'weeks', 2, 'halfEven', '2022-03-30[America/New_York][u-ca=dangi]'],
                          [{ months: 11, days: 197, hours: 13 }, 'weeks', 'days', 1, 'halfExpand', '2030-02-15'], [{ years: -1, hours: -39 }, 'weeks', 'days', 1, 'halfExpand', '1999-08-01[u-ca=chinese]'],
                          [{ days: 27, hours: 1 }, 'months', 'weeks', 1, 'ceil', '2023-02-01'], [{ days: 24 }, 'months', 'weeks', 1, 'floor', '2024-01-01'], [{ days: 24 }, 'years', 'weeks', 2, 'halfExpand', '2024-01-01[UTC]'],
                          [{ days: 45, hours: 5 }, 'years', 'weeks', 1, 'trunc', '2024-01-31[u-ca=persian]'], [{ days: 366 }, 'years', 'months', 3, 'ceil', '2024-01-31'],
                          [{ months: 1 }, 'years', 'weeks', 1, 'ceil', '2020-05-31'], [{ weeks: -7 }, 'years', 'weeks', 1, 'halfExpand', '2030-06-28'], [{ weeks: 8 }, 'months', 'weeks', 1, 'halfExpand', '2023-12-02[u-ca=hebrew]']
                        ].map(([fields, largestUnit, smallestUnit, roundingIncrement, roundingMode, relativeTo]) => {
                          try { return Temporal.Duration.from(fields).round({ largestUnit, smallestUnit, roundingIncrement, roundingMode, relativeTo }).toString(); } catch (error) { return error.name; }
                        }).join();""",
                """
                        ['years', 'months', 'weeks', 'days', 'hours'].map((unit) => ['2024-01-31', '2024-01-31[u-ca=hebrew]', '2024-01-31T10:00[Europe/Berlin]', '2020-05-31[u-ca=japanese]'].map((relativeTo) =>
                          [{ months: 13, hours: 15 }, { days: 29 }, { months: 1 }, { months: 13, days: 20 }, { days: -400 }, { weeks: 9, hours: 1 }].map((fields) => Temporal.Duration.from(fields).total({ unit, relativeTo })).join()).join(';')).join('|');""");
    }

    @Test
    public void testSkippedDay() {
        // Samoa had no December 30 in 2011. V8 fails with an internal error.
        assertEvalString(
                """
                        const start = Temporal.ZonedDateTime.from('2011-12-31T01:30[Pacific/Apia]');
                        [
                          Temporal.ZonedDateTime.from('2024-04-07T01:30[Pacific/Apia]').until(start, { largestUnit: 'years', smallestUnit: 'days' }),
                          Temporal.ZonedDateTime.from('2011-12-29T01:30[Pacific/Apia]').until(start, { largestUnit: 'days', smallestUnit: 'days' }),
                          Temporal.Duration.from({ days: 2 }).total({ unit: 'hours', relativeTo: '2011-12-29T01:30[Pacific/Apia]' })
                        ].join();""",
                "-P12Y3M7D,P2D,24");
    }
}
