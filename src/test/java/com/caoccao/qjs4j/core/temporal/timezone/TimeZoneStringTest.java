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

package com.caoccao.qjs4j.core.temporal.timezone;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/**
 * The time zone argument of Temporal's methods: an identifier, a string in ISO 8601 format that has a time zone, or an
 * object with one. Compared with V8, except where V8 does not follow the grammar of the specification.
 */
public class TimeZoneStringTest extends BaseJavetTest {
    @Test
    public void testDifferencesFromV8() {
        // V8 accepts a Z after a time without a date and more than nine decimals, and rejects a time without a T and
        // colons that
        // has an offset. A name of letters, digits and signs is a name, even if it looks like a time.
        assertEvalString(
                """
                        ['T03:04Z', '03:04Z', '2020-01-02T03:04:05.1234567890Z', '0304+01', '1130+01:00', 'T0304+0100', 'T03Z'].map((timeZone) => {
                          try { return Temporal.PlainDate.from('2020-06-01').toZonedDateTime(timeZone).timeZoneId; } catch (error) { return error.name; }
                        }).join('|');""",
                "RangeError|RangeError|RangeError|+01:00|+01:00|RangeError|RangeError");
    }

    @Test
    public void testDurationRelativeTo() {
        assertStringWithJavet(
                """
                        [
                          'UTC', 'utc', 'europe/PARIS', 'Etc/GMT+1', 'etc/gmt-14', 'Asia/Calcutta', '+01', '-0130', '+01:30', '-00:00', '+23:59',
                          '2020-01-02T03:04Z[u-ca=gregory]', '2020-01-02T03:04Z', '2020-01-02t03:04z', '2020-01-02 03Z', '20200102T0304Z', '2020-01-02T03:04:60.5Z', '2020-01-02T03:04+01:00',
                          '2020-01-02T03:04-0130[u-ca=gregory]', '2020-01-02T03:04:05.123456789-00:00', '2020-01-02T03:04Z[Etc/GMT+1]', '2020-01-02T03:04[etc/gmt+1]', '2020-01-02T03:04+01:00:01[UTC]',
                          '2020-01-02[Europe/Paris]', '2020-01-02[Europe/Paris][u-ca=hebrew]', '2020-01-02T03:04Z[-01:30][u-ca=roc][foo=bar]', '2020-01-02T03:04Z[!UTC][!u-ca=iso8601]',
                          '2020-01-02T03:04Z[u-ca=foo]', '2020-01-02T03:04Z[u-ca=iso8601][u-ca=foo]', '+275761-01-01T00:00Z', '-300000-01-01[UTC]',
                          'T03:04+01:00', '03:04-01:00', 'T03:04[UTC]', '03:04:05.5[Europe/Paris]', '2020-01[UTC]', '202001[+01:00]', '2020-01[UTC][u-ca=iso8601]', '12-25[UTC]', '--12-25[-08]'
                        ].map((timeZone) => {
                          try { return new Temporal.Duration(0, 0, 0, 1).total({ unit: 'hours', relativeTo: { year: 2020, month: 3, day: 29, timeZone } }); } catch (error) { return error.name; }
                        }).join('|');""",
                """
                        [
                          '', ' UTC', 'UTC ', 'Z', 'z', 'UT', 'GMT+1', 'UTC+1', 'UTC+01:00', 'Etc/GMT-15', 'SystemV/EST5', 'Europe/', '/Paris', 'Foo/Bar', '[UTC]',
                          '+1', '+1:00', '+24:00', '+01:60', '+01:00:00', '+01:00:01', '+010000', '\\u221201:00',
                          '2020-01-02', '2020-01-02T03:04', '2020-01-02T03:04[u-ca=gregory]', '2020-01-02Z', '2020-01-02+01:00', '2020-01-02T03:04+01:00:00', '2020-01-02T03:04+01:00:01',
                          '2020-01-02T03:04\\u221201:00', '2020-01-02T03:04Z[Z]', '2020-01-02T03:04Z[GMT+1]', '2020-01-02T03:04Z[Foo/Bar]', '2020-01-02T03:04Z[+01:00:00]', '2020-01-02T03:04Z[]',
                          '2020-01-02T03:04Z[!foo=bar]', '2020-01-02T03:04Z[u-ca=iso8601][!u-ca=gregory]', '2020-01-02T03:04Z[u-ca=gregory][UTC]', '2020-01-02T03:04Z[UTC][UTC]', '2020-01-02T03:04ZZ',
                          '2020-01-02T03:04Z junk', '2020-02-30T03:04Z', '2020-13-01[UTC]', '2020-01-02T24:00Z', '-000000-01-02T03:04Z', 'T03:04', 'T25:00+01:00', '2020-01', '2020-01[UTC][u-ca=gregory]',
                          '12-25', '12-25[UTC][u-ca=gregory]', '02-30[UTC]', 'caf\\u00e9'
                        ].map((timeZone) => {
                          try { return new Temporal.Duration(0, 0, 0, 1).total({ unit: 'hours', relativeTo: { year: 2020, month: 3, day: 29, timeZone } }); } catch (error) { return error.name; }
                        }).join('|');""");
    }

    @Test
    public void testEquals() {
        assertStringWithJavet(
                """
                        [
                          ['UTC', 'Etc/UTC'], ['UTC', 'GMT'], ['UTC', '+00:00'], ['Asia/Calcutta', 'Asia/Kolkata'], ['Etc/GMT+1', '-01:00'], ['+01', '+01:00'], ['Europe/Paris', 'europe/paris'], ['Europe/Paris', 'Europe/Berlin']
                        ].map(([first, second]) => {
                          const start = Temporal.Instant.fromEpochMilliseconds(0).toZonedDateTimeISO(first);
                          const end = Temporal.Instant.fromEpochMilliseconds(0).toZonedDateTimeISO(second);
                          try { return [start.equals(end), start.until(end.add({ days: 3 }), { largestUnit: 'days' })].join(); } catch (error) { return start.equals(end) + error.name; }
                        }).join('|');""");
    }

    @Test
    public void testInstantToString() {
        assertStringWithJavet(
                """
                        [
                          'UTC', 'utc', 'europe/PARIS', 'Etc/GMT+1', 'etc/gmt-14', 'Asia/Calcutta', '+01', '-0130', '+01:30', '-00:00', '+23:59',
                          '2020-01-02T03:04Z[u-ca=gregory]', '2020-01-02T03:04Z', '2020-01-02t03:04z', '2020-01-02 03Z', '20200102T0304Z', '2020-01-02T03:04:60.5Z', '2020-01-02T03:04+01:00',
                          '2020-01-02T03:04-0130[u-ca=gregory]', '2020-01-02T03:04:05.123456789-00:00', '2020-01-02T03:04Z[Etc/GMT+1]', '2020-01-02T03:04[etc/gmt+1]', '2020-01-02T03:04+01:00:01[UTC]',
                          '2020-01-02[Europe/Paris]', '2020-01-02[Europe/Paris][u-ca=hebrew]', '2020-01-02T03:04Z[-01:30][u-ca=roc][foo=bar]', '2020-01-02T03:04Z[!UTC][!u-ca=iso8601]',
                          '2020-01-02T03:04Z[u-ca=foo]', '2020-01-02T03:04Z[u-ca=iso8601][u-ca=foo]', '+275761-01-01T00:00Z', '-300000-01-01[UTC]',
                          'T03:04+01:00', '03:04-01:00', 'T03:04[UTC]', '03:04:05.5[Europe/Paris]', '2020-01[UTC]', '202001[+01:00]', '2020-01[UTC][u-ca=iso8601]', '12-25[UTC]', '--12-25[-08]'
                        ].map((timeZone) => {
                          try { return Temporal.Instant.from('2020-06-01T00:00Z').toString({ timeZone }); } catch (error) { return error.name; }
                        }).join('|');""",
                """
                        [
                          '', ' UTC', 'UTC ', 'Z', 'z', 'UT', 'GMT+1', 'UTC+1', 'UTC+01:00', 'Etc/GMT-15', 'SystemV/EST5', 'Europe/', '/Paris', 'Foo/Bar', '[UTC]',
                          '+1', '+1:00', '+24:00', '+01:60', '+01:00:00', '+01:00:01', '+010000', '\\u221201:00',
                          '2020-01-02', '2020-01-02T03:04', '2020-01-02T03:04[u-ca=gregory]', '2020-01-02Z', '2020-01-02+01:00', '2020-01-02T03:04+01:00:00', '2020-01-02T03:04+01:00:01',
                          '2020-01-02T03:04\\u221201:00', '2020-01-02T03:04Z[Z]', '2020-01-02T03:04Z[GMT+1]', '2020-01-02T03:04Z[Foo/Bar]', '2020-01-02T03:04Z[+01:00:00]', '2020-01-02T03:04Z[]',
                          '2020-01-02T03:04Z[!foo=bar]', '2020-01-02T03:04Z[u-ca=iso8601][!u-ca=gregory]', '2020-01-02T03:04Z[u-ca=gregory][UTC]', '2020-01-02T03:04Z[UTC][UTC]', '2020-01-02T03:04ZZ',
                          '2020-01-02T03:04Z junk', '2020-02-30T03:04Z', '2020-13-01[UTC]', '2020-01-02T24:00Z', '-000000-01-02T03:04Z', 'T03:04', 'T25:00+01:00', '2020-01', '2020-01[UTC][u-ca=gregory]',
                          '12-25', '12-25[UTC][u-ca=gregory]', '02-30[UTC]', 'caf\\u00e9'
                        ].map((timeZone) => {
                          try { return Temporal.Instant.from('2020-06-01T00:00Z').toString({ timeZone }); } catch (error) { return error.name; }
                        }).join('|');""");
    }

    @Test
    public void testInstantToZonedDateTime() {
        assertStringWithJavet(
                """
                        [
                          'UTC', 'utc', 'europe/PARIS', 'Etc/GMT+1', 'etc/gmt-14', 'Asia/Calcutta', '+01', '-0130', '+01:30', '-00:00', '+23:59',
                          '2020-01-02T03:04Z[u-ca=gregory]', '2020-01-02T03:04Z', '2020-01-02t03:04z', '2020-01-02 03Z', '20200102T0304Z', '2020-01-02T03:04:60.5Z', '2020-01-02T03:04+01:00',
                          '2020-01-02T03:04-0130[u-ca=gregory]', '2020-01-02T03:04:05.123456789-00:00', '2020-01-02T03:04Z[Etc/GMT+1]', '2020-01-02T03:04[etc/gmt+1]', '2020-01-02T03:04+01:00:01[UTC]',
                          '2020-01-02[Europe/Paris]', '2020-01-02[Europe/Paris][u-ca=hebrew]', '2020-01-02T03:04Z[-01:30][u-ca=roc][foo=bar]', '2020-01-02T03:04Z[!UTC][!u-ca=iso8601]',
                          '2020-01-02T03:04Z[u-ca=foo]', '2020-01-02T03:04Z[u-ca=iso8601][u-ca=foo]', '+275761-01-01T00:00Z', '-300000-01-01[UTC]',
                          'T03:04+01:00', '03:04-01:00', 'T03:04[UTC]', '03:04:05.5[Europe/Paris]', '2020-01[UTC]', '202001[+01:00]', '2020-01[UTC][u-ca=iso8601]', '12-25[UTC]', '--12-25[-08]'
                        ].map((timeZone) => {
                          try { return Temporal.Instant.from('2020-06-01T00:00Z').toZonedDateTimeISO(timeZone).toString(); } catch (error) { return error.name; }
                        }).join('|');""",
                """
                        [
                          '', ' UTC', 'UTC ', 'Z', 'z', 'UT', 'GMT+1', 'UTC+1', 'UTC+01:00', 'Etc/GMT-15', 'SystemV/EST5', 'Europe/', '/Paris', 'Foo/Bar', '[UTC]',
                          '+1', '+1:00', '+24:00', '+01:60', '+01:00:00', '+01:00:01', '+010000', '\\u221201:00',
                          '2020-01-02', '2020-01-02T03:04', '2020-01-02T03:04[u-ca=gregory]', '2020-01-02Z', '2020-01-02+01:00', '2020-01-02T03:04+01:00:00', '2020-01-02T03:04+01:00:01',
                          '2020-01-02T03:04\\u221201:00', '2020-01-02T03:04Z[Z]', '2020-01-02T03:04Z[GMT+1]', '2020-01-02T03:04Z[Foo/Bar]', '2020-01-02T03:04Z[+01:00:00]', '2020-01-02T03:04Z[]',
                          '2020-01-02T03:04Z[!foo=bar]', '2020-01-02T03:04Z[u-ca=iso8601][!u-ca=gregory]', '2020-01-02T03:04Z[u-ca=gregory][UTC]', '2020-01-02T03:04Z[UTC][UTC]', '2020-01-02T03:04ZZ',
                          '2020-01-02T03:04Z junk', '2020-02-30T03:04Z', '2020-13-01[UTC]', '2020-01-02T24:00Z', '-000000-01-02T03:04Z', 'T03:04', 'T25:00+01:00', '2020-01', '2020-01[UTC][u-ca=gregory]',
                          '12-25', '12-25[UTC][u-ca=gregory]', '02-30[UTC]', 'caf\\u00e9'
                        ].map((timeZone) => {
                          try { return Temporal.Instant.from('2020-06-01T00:00Z').toZonedDateTimeISO(timeZone).toString(); } catch (error) { return error.name; }
                        }).join('|');""");
    }

    @Test
    public void testLargeOffsets() {
        // Offsets that are too large for a ZoneOffset of Java.
        assertStringWithJavet(
                """
                        ['+23:59', '-23:59', '+18:01'].flatMap((timeZone) => {
                          const start = Temporal.PlainDate.from('2020-01-31').toZonedDateTime(timeZone);
                          return [
                            start, start.startOfDay(), start.withPlainTime(), start.withPlainTime('12:00'), start.with({ hour: 5 }), start.add({ months: 1 }), start.round('day'), start.toInstant(),
                            start.hoursInDay, start.getTimeZoneTransition('next'), start.until(start.add({ months: 2, hours: 5 }), { largestUnit: 'years' }), start.withTimeZone('UTC')
                          ].map(String);
                        }).join('|');""");
    }

    @Test
    public void testNamesOfTimeZones() {
        assertStringWithJavet(
                """
                        [
                          'UTC', 'GMT', 'EST', 'MST', 'HST', 'EST5EDT', 'CET', 'WET', 'GMT0', 'GMT+0', 'GMT-0', 'Zulu', 'UCT', 'Universal', 'Greenwich', 'ROC', 'ROK', 'PRC', 'NZ', 'GB', 'GB-Eire', 'W-SU',
                          'US/Pacific', 'Etc/UCT', 'Etc/GMT0', 'Etc/GMT-0', 'America/Argentina/ComodRivadavia', 'America/Port-au-Prince', 'Antarctica/DumontDUrville', 'JST', 'PST', 'CST', 'IST', 'UT', 'GMT1'
                        ].flatMap((name) => [name, name.toLowerCase(), name.toUpperCase()]).map((name) => {
                          try { return new Temporal.ZonedDateTime(0n, name).toString(); } catch (error) { return error.name; }
                        }).join('|');""");
    }

    @Test
    public void testNow() {
        assertStringWithJavet(
                """
                        [
                          'UTC', 'utc', 'europe/PARIS', 'Etc/GMT+1', 'etc/gmt-14', 'Asia/Calcutta', '+01', '-0130', '+01:30', '-00:00', '+23:59',
                          '2020-01-02T03:04Z[u-ca=gregory]', '2020-01-02T03:04Z', '2020-01-02t03:04z', '2020-01-02 03Z', '20200102T0304Z', '2020-01-02T03:04:60.5Z', '2020-01-02T03:04+01:00',
                          '2020-01-02T03:04-0130[u-ca=gregory]', '2020-01-02T03:04:05.123456789-00:00', '2020-01-02T03:04Z[Etc/GMT+1]', '2020-01-02T03:04[etc/gmt+1]', '2020-01-02T03:04+01:00:01[UTC]',
                          '2020-01-02[Europe/Paris]', '2020-01-02[Europe/Paris][u-ca=hebrew]', '2020-01-02T03:04Z[-01:30][u-ca=roc][foo=bar]', '2020-01-02T03:04Z[!UTC][!u-ca=iso8601]',
                          '2020-01-02T03:04Z[u-ca=foo]', '2020-01-02T03:04Z[u-ca=iso8601][u-ca=foo]', '+275761-01-01T00:00Z', '-300000-01-01[UTC]',
                          'T03:04+01:00', '03:04-01:00', 'T03:04[UTC]', '03:04:05.5[Europe/Paris]', '2020-01[UTC]', '202001[+01:00]', '2020-01[UTC][u-ca=iso8601]', '12-25[UTC]', '--12-25[-08]'
                        ].map((timeZone) => {
                          try { return [Temporal.Now.zonedDateTimeISO(timeZone).timeZoneId, typeof Temporal.Now.plainDateISO(timeZone), typeof Temporal.Now.plainTimeISO(timeZone)].join(); } catch (error) { return error.name; }
                        }).join('|');""",
                """
                        [
                          '', ' UTC', 'UTC ', 'Z', 'z', 'UT', 'GMT+1', 'UTC+1', 'UTC+01:00', 'Etc/GMT-15', 'SystemV/EST5', 'Europe/', '/Paris', 'Foo/Bar', '[UTC]',
                          '+1', '+1:00', '+24:00', '+01:60', '+01:00:00', '+01:00:01', '+010000', '\\u221201:00',
                          '2020-01-02', '2020-01-02T03:04', '2020-01-02T03:04[u-ca=gregory]', '2020-01-02Z', '2020-01-02+01:00', '2020-01-02T03:04+01:00:00', '2020-01-02T03:04+01:00:01',
                          '2020-01-02T03:04\\u221201:00', '2020-01-02T03:04Z[Z]', '2020-01-02T03:04Z[GMT+1]', '2020-01-02T03:04Z[Foo/Bar]', '2020-01-02T03:04Z[+01:00:00]', '2020-01-02T03:04Z[]',
                          '2020-01-02T03:04Z[!foo=bar]', '2020-01-02T03:04Z[u-ca=iso8601][!u-ca=gregory]', '2020-01-02T03:04Z[u-ca=gregory][UTC]', '2020-01-02T03:04Z[UTC][UTC]', '2020-01-02T03:04ZZ',
                          '2020-01-02T03:04Z junk', '2020-02-30T03:04Z', '2020-13-01[UTC]', '2020-01-02T24:00Z', '-000000-01-02T03:04Z', 'T03:04', 'T25:00+01:00', '2020-01', '2020-01[UTC][u-ca=gregory]',
                          '12-25', '12-25[UTC][u-ca=gregory]', '02-30[UTC]', 'caf\\u00e9'
                        ].map((timeZone) => {
                          try { return [Temporal.Now.zonedDateTimeISO(timeZone).timeZoneId, typeof Temporal.Now.plainDateISO(timeZone), typeof Temporal.Now.plainTimeISO(timeZone)].join(); } catch (error) { return error.name; }
                        }).join('|');""");
    }

    @Test
    public void testOtherTypes() {
        assertStringWithJavet(
                """
                        [undefined, null, 1, 1n, true, {}, [], Symbol.iterator, () => 'UTC', new String('UTC')].flatMap((timeZone) => [
                          () => Temporal.PlainDate.from('2020-06-01').toZonedDateTime(timeZone), () => Temporal.PlainDate.from('2020-06-01').toZonedDateTime({ timeZone }),
                          () => Temporal.PlainDateTime.from('2020-06-01').toZonedDateTime(timeZone), () => Temporal.Instant.fromEpochMilliseconds(0).toZonedDateTimeISO(timeZone),
                          () => Temporal.ZonedDateTime.from('2020-06-01[UTC]').withTimeZone(timeZone), () => Temporal.ZonedDateTime.from({ year: 2020, month: 6, day: 1, timeZone }),
                          () => new Temporal.ZonedDateTime(0n, timeZone)
                        ].map((call) => { try { return String(call()); } catch (error) { return error.name; } })).join('|');""",
                """
                        [null, 1, {}].map((timeZone) => { try { return Temporal.Instant.from('2020-06-01T00:00Z').toString({ timeZone, smallestUnit: 'hour' }); } catch (error) { return error.name; } }).join('|');""");
    }

    @Test
    public void testPlainDateTimeToZonedDateTime() {
        assertStringWithJavet(
                """
                        [
                          'UTC', 'utc', 'europe/PARIS', 'Etc/GMT+1', 'etc/gmt-14', 'Asia/Calcutta', '+01', '-0130', '+01:30', '-00:00', '+23:59',
                          '2020-01-02T03:04Z[u-ca=gregory]', '2020-01-02T03:04Z', '2020-01-02t03:04z', '2020-01-02 03Z', '20200102T0304Z', '2020-01-02T03:04:60.5Z', '2020-01-02T03:04+01:00',
                          '2020-01-02T03:04-0130[u-ca=gregory]', '2020-01-02T03:04:05.123456789-00:00', '2020-01-02T03:04Z[Etc/GMT+1]', '2020-01-02T03:04[etc/gmt+1]', '2020-01-02T03:04+01:00:01[UTC]',
                          '2020-01-02[Europe/Paris]', '2020-01-02[Europe/Paris][u-ca=hebrew]', '2020-01-02T03:04Z[-01:30][u-ca=roc][foo=bar]', '2020-01-02T03:04Z[!UTC][!u-ca=iso8601]',
                          '2020-01-02T03:04Z[u-ca=foo]', '2020-01-02T03:04Z[u-ca=iso8601][u-ca=foo]', '+275761-01-01T00:00Z', '-300000-01-01[UTC]',
                          'T03:04+01:00', '03:04-01:00', 'T03:04[UTC]', '03:04:05.5[Europe/Paris]', '2020-01[UTC]', '202001[+01:00]', '2020-01[UTC][u-ca=iso8601]', '12-25[UTC]', '--12-25[-08]'
                        ].map((timeZone) => {
                          try { return Temporal.PlainDateTime.from('2020-06-01T12:00').toZonedDateTime(timeZone).toString(); } catch (error) { return error.name; }
                        }).join('|');""",
                """
                        [
                          '', ' UTC', 'UTC ', 'Z', 'z', 'UT', 'GMT+1', 'UTC+1', 'UTC+01:00', 'Etc/GMT-15', 'SystemV/EST5', 'Europe/', '/Paris', 'Foo/Bar', '[UTC]',
                          '+1', '+1:00', '+24:00', '+01:60', '+01:00:00', '+01:00:01', '+010000', '\\u221201:00',
                          '2020-01-02', '2020-01-02T03:04', '2020-01-02T03:04[u-ca=gregory]', '2020-01-02Z', '2020-01-02+01:00', '2020-01-02T03:04+01:00:00', '2020-01-02T03:04+01:00:01',
                          '2020-01-02T03:04\\u221201:00', '2020-01-02T03:04Z[Z]', '2020-01-02T03:04Z[GMT+1]', '2020-01-02T03:04Z[Foo/Bar]', '2020-01-02T03:04Z[+01:00:00]', '2020-01-02T03:04Z[]',
                          '2020-01-02T03:04Z[!foo=bar]', '2020-01-02T03:04Z[u-ca=iso8601][!u-ca=gregory]', '2020-01-02T03:04Z[u-ca=gregory][UTC]', '2020-01-02T03:04Z[UTC][UTC]', '2020-01-02T03:04ZZ',
                          '2020-01-02T03:04Z junk', '2020-02-30T03:04Z', '2020-13-01[UTC]', '2020-01-02T24:00Z', '-000000-01-02T03:04Z', 'T03:04', 'T25:00+01:00', '2020-01', '2020-01[UTC][u-ca=gregory]',
                          '12-25', '12-25[UTC][u-ca=gregory]', '02-30[UTC]', 'caf\\u00e9'
                        ].map((timeZone) => {
                          try { return Temporal.PlainDateTime.from('2020-06-01T12:00').toZonedDateTime(timeZone).toString(); } catch (error) { return error.name; }
                        }).join('|');""");
    }

    @Test
    public void testPlainDateToZonedDateTime() {
        assertStringWithJavet(
                """
                        [
                          'UTC', 'utc', 'europe/PARIS', 'Etc/GMT+1', 'etc/gmt-14', 'Asia/Calcutta', '+01', '-0130', '+01:30', '-00:00', '+23:59',
                          '2020-01-02T03:04Z[u-ca=gregory]', '2020-01-02T03:04Z', '2020-01-02t03:04z', '2020-01-02 03Z', '20200102T0304Z', '2020-01-02T03:04:60.5Z', '2020-01-02T03:04+01:00',
                          '2020-01-02T03:04-0130[u-ca=gregory]', '2020-01-02T03:04:05.123456789-00:00', '2020-01-02T03:04Z[Etc/GMT+1]', '2020-01-02T03:04[etc/gmt+1]', '2020-01-02T03:04+01:00:01[UTC]',
                          '2020-01-02[Europe/Paris]', '2020-01-02[Europe/Paris][u-ca=hebrew]', '2020-01-02T03:04Z[-01:30][u-ca=roc][foo=bar]', '2020-01-02T03:04Z[!UTC][!u-ca=iso8601]',
                          '2020-01-02T03:04Z[u-ca=foo]', '2020-01-02T03:04Z[u-ca=iso8601][u-ca=foo]', '+275761-01-01T00:00Z', '-300000-01-01[UTC]',
                          'T03:04+01:00', '03:04-01:00', 'T03:04[UTC]', '03:04:05.5[Europe/Paris]', '2020-01[UTC]', '202001[+01:00]', '2020-01[UTC][u-ca=iso8601]', '12-25[UTC]', '--12-25[-08]'
                        ].map((timeZone) => {
                          try { return [Temporal.PlainDate.from('2020-06-01').toZonedDateTime(timeZone), Temporal.PlainDate.from('2020-06-01').toZonedDateTime({ timeZone, plainTime: '12:00' })].join(); } catch (error) { return error.name; }
                        }).join('|');""",
                """
                        [
                          '', ' UTC', 'UTC ', 'Z', 'z', 'UT', 'GMT+1', 'UTC+1', 'UTC+01:00', 'Etc/GMT-15', 'SystemV/EST5', 'Europe/', '/Paris', 'Foo/Bar', '[UTC]',
                          '+1', '+1:00', '+24:00', '+01:60', '+01:00:00', '+01:00:01', '+010000', '\\u221201:00',
                          '2020-01-02', '2020-01-02T03:04', '2020-01-02T03:04[u-ca=gregory]', '2020-01-02Z', '2020-01-02+01:00', '2020-01-02T03:04+01:00:00', '2020-01-02T03:04+01:00:01',
                          '2020-01-02T03:04\\u221201:00', '2020-01-02T03:04Z[Z]', '2020-01-02T03:04Z[GMT+1]', '2020-01-02T03:04Z[Foo/Bar]', '2020-01-02T03:04Z[+01:00:00]', '2020-01-02T03:04Z[]',
                          '2020-01-02T03:04Z[!foo=bar]', '2020-01-02T03:04Z[u-ca=iso8601][!u-ca=gregory]', '2020-01-02T03:04Z[u-ca=gregory][UTC]', '2020-01-02T03:04Z[UTC][UTC]', '2020-01-02T03:04ZZ',
                          '2020-01-02T03:04Z junk', '2020-02-30T03:04Z', '2020-13-01[UTC]', '2020-01-02T24:00Z', '-000000-01-02T03:04Z', 'T03:04', 'T25:00+01:00', '2020-01', '2020-01[UTC][u-ca=gregory]',
                          '12-25', '12-25[UTC][u-ca=gregory]', '02-30[UTC]', 'caf\\u00e9'
                        ].map((timeZone) => {
                          try { return [Temporal.PlainDate.from('2020-06-01').toZonedDateTime(timeZone), Temporal.PlainDate.from('2020-06-01').toZonedDateTime({ timeZone, plainTime: '12:00' })].join(); } catch (error) { return error.name; }
                        }).join('|');""");
    }

    @Test
    public void testPropertyBag() {
        assertStringWithJavet(
                """
                        [
                          'UTC', 'utc', 'europe/PARIS', 'Etc/GMT+1', 'etc/gmt-14', 'Asia/Calcutta', '+01', '-0130', '+01:30', '-00:00', '+23:59',
                          '2020-01-02T03:04Z[u-ca=gregory]', '2020-01-02T03:04Z', '2020-01-02t03:04z', '2020-01-02 03Z', '20200102T0304Z', '2020-01-02T03:04:60.5Z', '2020-01-02T03:04+01:00',
                          '2020-01-02T03:04-0130[u-ca=gregory]', '2020-01-02T03:04:05.123456789-00:00', '2020-01-02T03:04Z[Etc/GMT+1]', '2020-01-02T03:04[etc/gmt+1]', '2020-01-02T03:04+01:00:01[UTC]',
                          '2020-01-02[Europe/Paris]', '2020-01-02[Europe/Paris][u-ca=hebrew]', '2020-01-02T03:04Z[-01:30][u-ca=roc][foo=bar]', '2020-01-02T03:04Z[!UTC][!u-ca=iso8601]',
                          '2020-01-02T03:04Z[u-ca=foo]', '2020-01-02T03:04Z[u-ca=iso8601][u-ca=foo]', '+275761-01-01T00:00Z', '-300000-01-01[UTC]',
                          'T03:04+01:00', '03:04-01:00', 'T03:04[UTC]', '03:04:05.5[Europe/Paris]', '2020-01[UTC]', '202001[+01:00]', '2020-01[UTC][u-ca=iso8601]', '12-25[UTC]', '--12-25[-08]'
                        ].map((timeZone) => {
                          try { return Temporal.ZonedDateTime.from({ year: 2020, month: 6, day: 1, timeZone }).toString(); } catch (error) { return error.name; }
                        }).join('|');""",
                """
                        [
                          '', ' UTC', 'UTC ', 'Z', 'z', 'UT', 'GMT+1', 'UTC+1', 'UTC+01:00', 'Etc/GMT-15', 'SystemV/EST5', 'Europe/', '/Paris', 'Foo/Bar', '[UTC]',
                          '+1', '+1:00', '+24:00', '+01:60', '+01:00:00', '+01:00:01', '+010000', '\\u221201:00',
                          '2020-01-02', '2020-01-02T03:04', '2020-01-02T03:04[u-ca=gregory]', '2020-01-02Z', '2020-01-02+01:00', '2020-01-02T03:04+01:00:00', '2020-01-02T03:04+01:00:01',
                          '2020-01-02T03:04\\u221201:00', '2020-01-02T03:04Z[Z]', '2020-01-02T03:04Z[GMT+1]', '2020-01-02T03:04Z[Foo/Bar]', '2020-01-02T03:04Z[+01:00:00]', '2020-01-02T03:04Z[]',
                          '2020-01-02T03:04Z[!foo=bar]', '2020-01-02T03:04Z[u-ca=iso8601][!u-ca=gregory]', '2020-01-02T03:04Z[u-ca=gregory][UTC]', '2020-01-02T03:04Z[UTC][UTC]', '2020-01-02T03:04ZZ',
                          '2020-01-02T03:04Z junk', '2020-02-30T03:04Z', '2020-13-01[UTC]', '2020-01-02T24:00Z', '-000000-01-02T03:04Z', 'T03:04', 'T25:00+01:00', '2020-01', '2020-01[UTC][u-ca=gregory]',
                          '12-25', '12-25[UTC][u-ca=gregory]', '02-30[UTC]', 'caf\\u00e9'
                        ].map((timeZone) => {
                          try { return Temporal.ZonedDateTime.from({ year: 2020, month: 6, day: 1, timeZone }).toString(); } catch (error) { return error.name; }
                        }).join('|');""");
    }

    @Test
    public void testUnicodeMinus() {
        // The grammar only has the hyphen.
        assertStringWithJavet(
                """
                        const attempt = (call) => { try { return String(call()); } catch (error) { return error.name; } };
                        ['-', '\\u2212'].flatMap((minus) => [
                          () => Temporal.ZonedDateTime.from({ year: 2020, month: 1, day: 1, offset: minus + '01:00', timeZone: '-01:00' }), () => Temporal.ZonedDateTime.from('2020-01-01[-01:00]').with({ offset: minus + '01:00' }),
                          () => Temporal.ZonedDateTime.from(`2020-01-01T00:00${minus}01:00[-01:00]`), () => Temporal.ZonedDateTime.from(`2020-01-01[${minus}01:00]`), () => Temporal.Instant.from(`2020-01-01T00:00${minus}01:00`),
                          () => Temporal.Duration.from(minus + 'P1D'), () => Temporal.PlainDate.from(minus + '002020-01-01')
                        ].map(attempt)).join('|');""");
    }

    @Test
    public void testWithTimeZone() {
        assertStringWithJavet(
                """
                        [
                          'UTC', 'utc', 'europe/PARIS', 'Etc/GMT+1', 'etc/gmt-14', 'Asia/Calcutta', '+01', '-0130', '+01:30', '-00:00', '+23:59',
                          '2020-01-02T03:04Z[u-ca=gregory]', '2020-01-02T03:04Z', '2020-01-02t03:04z', '2020-01-02 03Z', '20200102T0304Z', '2020-01-02T03:04:60.5Z', '2020-01-02T03:04+01:00',
                          '2020-01-02T03:04-0130[u-ca=gregory]', '2020-01-02T03:04:05.123456789-00:00', '2020-01-02T03:04Z[Etc/GMT+1]', '2020-01-02T03:04[etc/gmt+1]', '2020-01-02T03:04+01:00:01[UTC]',
                          '2020-01-02[Europe/Paris]', '2020-01-02[Europe/Paris][u-ca=hebrew]', '2020-01-02T03:04Z[-01:30][u-ca=roc][foo=bar]', '2020-01-02T03:04Z[!UTC][!u-ca=iso8601]',
                          '2020-01-02T03:04Z[u-ca=foo]', '2020-01-02T03:04Z[u-ca=iso8601][u-ca=foo]', '+275761-01-01T00:00Z', '-300000-01-01[UTC]',
                          'T03:04+01:00', '03:04-01:00', 'T03:04[UTC]', '03:04:05.5[Europe/Paris]', '2020-01[UTC]', '202001[+01:00]', '2020-01[UTC][u-ca=iso8601]', '12-25[UTC]', '--12-25[-08]'
                        ].map((timeZone) => {
                          try { return Temporal.ZonedDateTime.from('2020-06-01T00:00[UTC]').withTimeZone(timeZone).toString(); } catch (error) { return error.name; }
                        }).join('|');""",
                """
                        [
                          '', ' UTC', 'UTC ', 'Z', 'z', 'UT', 'GMT+1', 'UTC+1', 'UTC+01:00', 'Etc/GMT-15', 'SystemV/EST5', 'Europe/', '/Paris', 'Foo/Bar', '[UTC]',
                          '+1', '+1:00', '+24:00', '+01:60', '+01:00:00', '+01:00:01', '+010000', '\\u221201:00',
                          '2020-01-02', '2020-01-02T03:04', '2020-01-02T03:04[u-ca=gregory]', '2020-01-02Z', '2020-01-02+01:00', '2020-01-02T03:04+01:00:00', '2020-01-02T03:04+01:00:01',
                          '2020-01-02T03:04\\u221201:00', '2020-01-02T03:04Z[Z]', '2020-01-02T03:04Z[GMT+1]', '2020-01-02T03:04Z[Foo/Bar]', '2020-01-02T03:04Z[+01:00:00]', '2020-01-02T03:04Z[]',
                          '2020-01-02T03:04Z[!foo=bar]', '2020-01-02T03:04Z[u-ca=iso8601][!u-ca=gregory]', '2020-01-02T03:04Z[u-ca=gregory][UTC]', '2020-01-02T03:04Z[UTC][UTC]', '2020-01-02T03:04ZZ',
                          '2020-01-02T03:04Z junk', '2020-02-30T03:04Z', '2020-13-01[UTC]', '2020-01-02T24:00Z', '-000000-01-02T03:04Z', 'T03:04', 'T25:00+01:00', '2020-01', '2020-01[UTC][u-ca=gregory]',
                          '12-25', '12-25[UTC][u-ca=gregory]', '02-30[UTC]', 'caf\\u00e9'
                        ].map((timeZone) => {
                          try { return Temporal.ZonedDateTime.from('2020-06-01T00:00[UTC]').withTimeZone(timeZone).toString(); } catch (error) { return error.name; }
                        }).join('|');""");
    }

    @Test
    public void testZonedDateTimeConstructor() {
        // The constructor only takes identifiers.
        assertStringWithJavet(
                """
                        [
                          'UTC', 'utc', 'europe/PARIS', 'Etc/GMT+1', 'etc/gmt-14', 'Asia/Calcutta', '+01', '-0130', '+01:30', '-00:00', '+23:59',
                          '2020-01-02T03:04Z[u-ca=gregory]', '2020-01-02T03:04Z', '2020-01-02t03:04z', '2020-01-02 03Z', '20200102T0304Z', '2020-01-02T03:04:60.5Z', '2020-01-02T03:04+01:00',
                          '2020-01-02T03:04-0130[u-ca=gregory]', '2020-01-02T03:04:05.123456789-00:00', '2020-01-02T03:04Z[Etc/GMT+1]', '2020-01-02T03:04[etc/gmt+1]', '2020-01-02T03:04+01:00:01[UTC]',
                          '2020-01-02[Europe/Paris]', '2020-01-02[Europe/Paris][u-ca=hebrew]', '2020-01-02T03:04Z[-01:30][u-ca=roc][foo=bar]', '2020-01-02T03:04Z[!UTC][!u-ca=iso8601]',
                          '2020-01-02T03:04Z[u-ca=foo]', '2020-01-02T03:04Z[u-ca=iso8601][u-ca=foo]', '+275761-01-01T00:00Z', '-300000-01-01[UTC]',
                          'T03:04+01:00', '03:04-01:00', 'T03:04[UTC]', '03:04:05.5[Europe/Paris]', '2020-01[UTC]', '202001[+01:00]', '2020-01[UTC][u-ca=iso8601]', '12-25[UTC]', '--12-25[-08]'
                        ].map((timeZone) => {
                          try { return new Temporal.ZonedDateTime(0n, timeZone).toString(); } catch (error) { return error.name; }
                        }).join('|');""",
                """
                        [
                          '', ' UTC', 'UTC ', 'Z', 'z', 'UT', 'GMT+1', 'UTC+1', 'UTC+01:00', 'Etc/GMT-15', 'SystemV/EST5', 'Europe/', '/Paris', 'Foo/Bar', '[UTC]',
                          '+1', '+1:00', '+24:00', '+01:60', '+01:00:00', '+01:00:01', '+010000', '\\u221201:00',
                          '2020-01-02', '2020-01-02T03:04', '2020-01-02T03:04[u-ca=gregory]', '2020-01-02Z', '2020-01-02+01:00', '2020-01-02T03:04+01:00:00', '2020-01-02T03:04+01:00:01',
                          '2020-01-02T03:04\\u221201:00', '2020-01-02T03:04Z[Z]', '2020-01-02T03:04Z[GMT+1]', '2020-01-02T03:04Z[Foo/Bar]', '2020-01-02T03:04Z[+01:00:00]', '2020-01-02T03:04Z[]',
                          '2020-01-02T03:04Z[!foo=bar]', '2020-01-02T03:04Z[u-ca=iso8601][!u-ca=gregory]', '2020-01-02T03:04Z[u-ca=gregory][UTC]', '2020-01-02T03:04Z[UTC][UTC]', '2020-01-02T03:04ZZ',
                          '2020-01-02T03:04Z junk', '2020-02-30T03:04Z', '2020-13-01[UTC]', '2020-01-02T24:00Z', '-000000-01-02T03:04Z', 'T03:04', 'T25:00+01:00', '2020-01', '2020-01[UTC][u-ca=gregory]',
                          '12-25', '12-25[UTC][u-ca=gregory]', '02-30[UTC]', 'caf\\u00e9'
                        ].map((timeZone) => {
                          try { return new Temporal.ZonedDateTime(0n, timeZone).toString(); } catch (error) { return error.name; }
                        }).join('|');""");
    }

    @Test
    public void testZonedDateTimeObjects() {
        assertStringWithJavet(
                """
                        const timeZone = Temporal.ZonedDateTime.from('2020-06-01[Europe/Paris]');
                        [
                          () => Temporal.PlainDate.from('2020-06-01').toZonedDateTime(timeZone), () => Temporal.PlainDate.from('2020-06-01').toZonedDateTime({ timeZone, plainTime: '12:00' }),
                          () => Temporal.PlainDateTime.from('2020-06-01').toZonedDateTime(timeZone), () => Temporal.Instant.fromEpochMilliseconds(0).toZonedDateTimeISO(timeZone),
                          () => Temporal.Instant.fromEpochMilliseconds(0).toString({ timeZone }), () => Temporal.ZonedDateTime.from('2020-06-01[UTC]').withTimeZone(timeZone),
                          () => Temporal.ZonedDateTime.from({ year: 2020, month: 6, day: 1, timeZone }), () => Temporal.Now.zonedDateTimeISO(timeZone).timeZoneId, () => new Temporal.ZonedDateTime(0n, timeZone)
                        ].map((call) => { try { return String(call()); } catch (error) { return error.name; } }).join('|');""");
    }
}
