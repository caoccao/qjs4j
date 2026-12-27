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

package com.caoccao.qjs4j.core.temporal.calendar;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/**
 * Strings in ISO 8601 format as calendar arguments, and the annotations in brackets at their end, which all strings of
 * Temporal can have. Compared with V8, except where V8 does not follow the grammar of the specification.
 */
public class CalendarStringTest extends BaseJavetTest {
    @Test
    public void testAnnotationsInOtherStrings() {
        assertStringWithJavet(
                """
                        const annotations = [
                          '[UTC]', '[UTC][u-ca=gregory]', '[u-ca=gregory][UTC]', '[foo=bar][UTC]', '[UTC][foo=bar]', '[1foo=bar]', '[-foo=bar]', '[_foo=bar]',
                          '[f1-o=bar]', '[foo=a_b]', '[foo=a.b]', '[foo=b=c]', '[Eu rope]', '[/Europe]', '[1a]', '[a1]', '[!!UTC]', '[ab~c]', '[Etc/GMT+1]'
                        ];
                        const from = (type, text) => annotations.map((annotation) => {
                          try { return String(Temporal[type].from(text + annotation)); } catch (error) { return error.name; }
                        });
                        [
                          from('PlainDate', '2020-01-02'), from('PlainDateTime', '2020-01-02T03:04'), from('PlainTime', '03:04'),
                          from('PlainYearMonth', '2020-01'), from('PlainMonthDay', '01-02'), from('Instant', '2020-01-02T03:04Z')
                        ].join('\\n');""");
    }

    @Test
    public void testAnnotationsOfCalendarStrings() {
        assertStringWithJavet(
                """
                        const annotations = [
                          '', '[UTC]', '[anything]', '[!UTC]', '[u-ca=gregory]', '[UTC][u-ca=gregory]', '[!u-ca=gregory]', '[u-ca=GREGORY]', '[foo=bar][u-ca=roc]',
                          '[u-ca=roc][foo=bar]', '[u-ca=gregory][u-ca=roc]', '[u-ca=roc][u-ca=xyz]', '[u-ca=xyz][u-ca=roc]', '[u-ca=islamicc]', '[foo=bar]', '[_f-1=B1r]',
                          '[+01:00]', '[+0130]', '[-08]', '[Etc/GMT+1]', '[u-ca]', '[.]', '[._-]', '[_a/.b]',
                          '[]', '[!]', '[', '[UTC', '[u-ca=gregory', '[u-ca=gregory]x', '[u-ca=gregory] ', 'u-ca=gregory]', '[u-ca=]', '[=gregory]', '[u-ca=xyz]',
                          '[u-ca=gregorian]', '[!foo=bar]', '[Foo=bar]', '[U-CA=gregory]', '[1foo=bar]', '[-foo=bar]', '[foo=a_b]', '[foo=b=c]', '[u-ca=greg ory]',
                          '[u-ca=gregory][UTC]', '[UTC][UTC]', '[u-ca=gregory][!u-ca=roc]', '[!u-ca=gregory][u-ca=roc]', '[!!UTC]', '[[UTC]]', '[Eu rope]', '[/Europe]',
                          '[1a]', '[-]', '[+01:00:00]', '[+25:00]', '[+01:60]', '[\\u221201:00]', '[caf\\u00e9]'
                        ];
                        const date = new Temporal.PlainDate(2020, 1, 2);
                        const calendars = (text) => annotations.map((annotation) => {
                          try { return date.withCalendar(text + annotation).calendarId; } catch (error) { return error.name; }
                        });
                        [
                          calendars('2020-01-02'), calendars('2020-01-02T03:04'), calendars('2020-01-02T03:04Z'), calendars('2020-01-02T03:04+01:00'),
                          calendars('03:04'), calendars('T0304')
                        ].join('\\n');""");
    }

    @Test
    public void testCalendarOfPropertyBags() {
        assertStringWithJavet(
                """
                        const calendars = ['2020-01-02T03:04Z[u-ca=gregory]', '2020-01-02[anything]', '2020-01-02[1a]', '2020-01-02[!foo=bar]', '2020-01[u-ca=gregory]', 'gregorian'];
                        calendars.flatMap((calendar) => [
                          () => Temporal.PlainDate.from({ year: 2020, month: 1, day: 2, calendar }),
                          () => Temporal.PlainDateTime.from({ year: 2020, month: 1, day: 2, calendar }),
                          () => Temporal.PlainYearMonth.from({ year: 2020, month: 1, calendar }),
                          () => Temporal.PlainMonthDay.from({ year: 2020, month: 1, day: 2, calendar }),
                          () => Temporal.ZonedDateTime.from({ year: 2020, month: 1, day: 2, timeZone: 'UTC', calendar }),
                          () => new Temporal.PlainDateTime(2020, 1, 2).withCalendar(calendar),
                          () => new Temporal.ZonedDateTime(0n, 'UTC').withCalendar(calendar)
                        ]).map((run) => { try { return run().calendarId; } catch (error) { return error.name; } }).join();""");
    }

    @Test
    public void testErrorMessage() {
        assertEvalThrows("new Temporal.PlainDate(2020, 1, 2).withCalendar('2020-01-02[!foo=bar]')",
                "Temporal error: Invalid calendar string");
        assertEvalThrows("new Temporal.PlainDate(2020, 1, 2).withCalendar('2020-01-02[u-ca=gregory')",
                "Temporal error: Invalid calendar string");
    }

    @Test
    public void testFormatsOfCalendarStrings() {
        assertStringWithJavet(
                """
                        const date = new Temporal.PlainDate(2020, 1, 2);
                        [
                          '2020-01-02', '20200102', '+002020-01-02', '-000001-01-02', '-000000-01-02', '2020-02-30', '2020-13-01', '2020-1-2',
                          '2020-01-02T03:04Z', '2020-01-02t03:04z', '2020-01-02 03:04Z', '2020-01-02T03Z', '2020-01-02T03:04:05.123456789Z', '2020-01-02T03:04Z01:00',
                          '2020-01-02Z', '2020-01-02+01:00', '2020-01-02T', '2020-01-02T24:00Z', '2020-01-02T23:59:60Z', '2020-01-02T03:04:05,5Z', '2020-01-02T03:04.5Z',
                          '2020-01-02T03:04+01', '2020-01-02T03:04-0130', '2020-01-02T03:04+01:00:30', '2020-01-02T03:04\\u221201:00', ' 2020-01-02', '2020-01-02 ',
                          '-999999-01-01', '+999999-12-31T00:00Z', '-271821-03', '+275760-10', '2020-01', '202001', '+002020-01', '+002020-00', '+002020-13', '-000000-01', '2020-00', '2020-1', '2020-01Z',
                          '2020-01T03:04', '01-02', '0102', '--01-02', '--0102', '02-29', '02-30', '01-32', '01-02Z', '01-02T03:04', '-01-02', '1-2',
                          '03:04', '0304', '03', '030405', '03:04:05.5', 'T03', 'T1130', '1130', '24:00', 'T24', '03:04-08', '03:04+01:00', 'T2020-01', '2020-13', 'T',
                          '', '[u-ca=gregory]', 'iso8601', 'ISO8601', 'Gregory', 'gregorian', 'islamic', 'iso', '\\u0130so8601', '\\u0660\\u0661-\\u0660\\u0662'
                        ].map((text) => { try { return date.withCalendar(text).calendarId; } catch (error) { return error.name; } }).join();""");
    }

    @Test
    public void testMonthsAndDaysOnlyHaveTheIsoCalendar() {
        assertStringWithJavet(
                """
                        const date = new Temporal.PlainDate(2020, 1, 2);
                        ['2020-01', '202001', '01-02', '0102', '--01-02'].flatMap((text) => [
                          '[u-ca=iso8601]', '[!u-ca=ISO8601]', '[UTC][u-ca=iso8601]', '[u-ca=iso8601][u-ca=gregory]', '[u-ca=gregory]', '[u-ca=gregory][u-ca=iso8601]', '[u-ca=xyz]'
                        ].map((annotation) => { try { return date.withCalendar(text + annotation).calendarId; } catch (error) { return error.name; } })).join();""");
    }

    @Test
    public void testWhatV8ReadsAgainstTheSpecification() {
        // V8 looks one character too far after a hyphen, a slash and the first character of a value, ignores that a
        // time
        // cannot be in UTC, and takes a time with an offset for a date when its digits start like one.
        assertEvalString(
                """
                        const date = new Temporal.PlainDate(2020, 1, 2);
                        [
                          '2020-01-02[u-ca=gregory][foo=1]', '2020-01-02[u-ca=gregory][foo=a-b]', '2020-01-02[u-ca=gregory][foo=ab-c]', '2020-01-02[u-ca=gregory][u-caa=x]',
                          '2020-0102', '202001-02', '0622+1730',
                          '2020-01-02[foo=ab--cd]', '2020-01-02[foo=ab-]', '2020-01-02[foo=-ab]', '2020-01-02[foo=_b]', '2020-01-02[foo=\\u00e9]',
                          '2020-01-02[Europe/]', '2020-01-02[Europe//Paris]', '2020-01-02[Europe/1a]', '2020-01-02[UTC ]', '2020-01[UTC]x', '01-02[UTC]x',
                          '03:04Z', 'T03:04Z', '03:04Z[u-ca=gregory]'
                        ].map((text) => { try { return date.withCalendar(text).calendarId; } catch (error) { return error.name; } }).join();""",
                "gregory,gregory,gregory,gregory,iso8601,iso8601,iso8601" + ",RangeError".repeat(14));
        assertEvalThrows("Temporal.PlainTime.from('03:04[caf\\u00e9]')",
                "Temporal error: Invalid IANA time zone character after '/'.");
    }
}
