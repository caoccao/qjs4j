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
package com.caoccao.qjs4j.core.temporal;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.math.BigInteger;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Compares what the methods of Temporal reject, and with which errors, with V8. */
public class TemporalErrorTest extends BaseJavetTest {
    @Test
    public void testConstructors() {
        assertStringWithJavet(
                """
                        const lines = [];
                        for (const [name, args] of Object.entries({
                          Duration: [1, 1, 1, 1, 1, 1, 1, 1, 1, 1], Instant: [0n], PlainDate: [2020, 1, 2, 'iso8601'], PlainDateTime: [2020, 1, 2, 3, 4, 5, 6, 7, 8, 'iso8601'],
                          PlainMonthDay: [1, 2, 'iso8601', 1972], PlainTime: [3, 4, 5, 6, 7, 8], PlainYearMonth: [2020, 1, 'iso8601', 1], ZonedDateTime: [0n, 'UTC', 'iso8601'],
                        })) {
                          for (let i = 0; i < args.length; i++) {
                            for (const value of [undefined, null, NaN, Infinity, -1, 1.5, 60, 1e10, 'x', '', 1n, 2n ** 127n, Symbol(), {}, true, 'gregory', '2020-01-02']) {
                              try { lines.push(`${name} ${i}: ${new Temporal[name](...args.slice(0, i), value, ...args.slice(i + 1))}`); }
                              catch (error) { lines.push(`${name} ${i}: ${error}`); }
                            }
                          }
                          try { Temporal[name](...args); } catch (error) { lines.push(String(error)); }
                        }
                        lines.join('\\n');""");
    }

    @Test
    public void testDurations() {
        assertStringWithJavet(
                """
                        const lines = [];
                        for (const value of [
                          '', 'P', 'PT', 'P1', '1D', 'X', 'PX', 'P1X', 'P1DX', 'P1D1Y', 'P1W1M', 'PT1S1M', 'P1H', 'PT1D', 'P1YT', 'P1.5D', 'PT1.5H1M', 'PT1.S', 'PT.5S', 'PT1.1234567890S', 'PT1.5', 'P-1D', ' P1D', 'P1D ', '--P1D', '\\u2212P1D',
                          'P4294967295Y', 'P4294967296Y', 'P104249991374D', 'P104249991375D', 'PT9007199254740991S', 'PT9007199254740992S', 'PT99999999999999999999H', 'PT1.123456789H', '-p1y2m3w4dt5h6m7,5s',
                          undefined, null, 1, Symbol(), {}, [], { year: 1 }, { years: 1.5 }, { days: NaN }, { hours: 'x' }, { hours: '5' }, { minutes: 1e20 }, { nanoseconds: 1e30 }, { years: 1, days: -1 }, { weeks: 4294967296 }, { months: Symbol() }, new Temporal.PlainDate(2020, 1, 2),
                        ]) {
                          for (const attempt of [() => Temporal.Duration.from(value), () => new Temporal.Duration(1).with(value), () => new Temporal.PlainDate(2020, 1, 31).add(value), () => new Temporal.Instant(0n).subtract(value), () => new Temporal.PlainYearMonth(2020, 1).add(value), () => new Temporal.Duration(0, 0, 0, 1).add(value), () => Temporal.Duration.compare('P1D', value)]) {
                            try { lines.push(String(attempt())); } catch (error) { lines.push(String(error)); }
                          }
                        }
                        lines.join('\\n');""");
    }

    @Test
    public void testExactLongBounds() {
        BigInteger min = BigInteger.valueOf(Long.MIN_VALUE);
        BigInteger max = BigInteger.valueOf(Long.MAX_VALUE);
        assertThat(TemporalUtils.longValueExact(min)).isEqualTo(Long.MIN_VALUE);
        assertThat(TemporalUtils.longValueExact(max)).isEqualTo(Long.MAX_VALUE);
        assertThatThrownBy(() -> TemporalUtils.longValueExact(min.subtract(BigInteger.ONE)))
                .isInstanceOf(ArithmeticException.class);
        assertThatThrownBy(() -> TemporalUtils.longValueExact(max.add(BigInteger.ONE)))
                .isInstanceOf(ArithmeticException.class);
    }

    @Test
    public void testFields() {
        assertStringWithJavet(
                """
                        const lines = [];
                        const base = { year: 2020, month: 2, day: 3, hour: 4, minute: 5, timeZone: 'UTC' };
                        const changes = [
                          {}, { year: undefined }, { month: undefined }, { day: undefined }, { timeZone: undefined }, { year: undefined, month: undefined, day: undefined, hour: undefined, minute: undefined }, { day: 0 }, { month: 0 }, { month: 13 }, { day: 31 }, { month: 300 }, { day: 1e10 }, { year: 1e10 }, { year: 300000 }, { year: NaN }, { month: Infinity }, { day: 'x' }, { day: Symbol() },
                          { monthCode: 'M02' }, { monthCode: 'M03' }, { month: undefined, monthCode: 'M13' }, { month: undefined, monthCode: 'M05L' }, { month: undefined, monthCode: 'M00' }, { month: undefined, monthCode: 'm01' }, { monthCode: 1 }, { hour: 24 }, { hour: -1 }, { minute: NaN }, { second: 60 },
                          { calendar: 'x' }, { calendar: '' }, { calendar: 1 }, { calendar: {} }, { calendar: 'gregory' }, { calendar: 'gregory', era: 'ce' }, { calendar: 'gregory', eraYear: 1 }, { calendar: 'gregory', era: 'x', eraYear: 1 }, { calendar: 'gregory', era: 'bce', eraYear: 1 }, { calendar: 'gregory', year: undefined }, { calendar: 'gregory', month: undefined }, { calendar: 'gregory', month: 13 }, { calendar: 'gregory', day: 31 },
                          { calendar: 'hebrew', month: undefined, monthCode: 'M05L' }, { calendar: 'hebrew', month: undefined, monthCode: 'M06L' }, { calendar: 'hebrew', month: 2, monthCode: 'M03' }, { offset: '+01:00' }, { offset: '+00:00' }, { offset: 'x' }, { offset: '' }, { offset: 1 }, { timeZone: 'x' }, { timeZone: 1 }, { timeZone: '+24:00' }, { timeZone: '2020-01-02' },
                        ];
                        for (const change of changes) {
                          for (const overflow of ['constrain', 'reject']) {
                            for (const name of ['PlainDate', 'PlainDateTime', 'PlainMonthDay', 'PlainTime', 'PlainYearMonth', 'ZonedDateTime']) {
                              try { lines.push(`${name}: ${Temporal[name].from({ ...base, ...change }, { overflow })}`); } catch (error) { lines.push(`${name}: ${error}`); }
                              const { timeZone, calendar, ...partial } = change;
                              try { lines.push(`${name}: ${Temporal[name].from({ ...base, calendar }).with(partial, { overflow })}`); } catch (error) { lines.push(`${name}: ${error}`); }
                            }
                          }
                        }
                        lines.join('\\n');""");
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    public void testHugeDurations() {
        // V8 rejects them before it goes through the months.
        assertStringWithJavet(
                """
                        const lines = [];
                        for (const calendar of ['iso8601', 'gregory', 'hebrew', 'chinese', 'coptic', 'islamic-civil', 'japanese']) {
                          const date = new Temporal.PlainDate(2020, 1, 31, calendar);
                          for (const duration of ['P4294967295M', '-P4294967295M', 'P4294967295Y', 'P4294967295W', 'P104249991374D', 'P14000000M', '-P1000000Y']) {
                            for (const attempt of [() => date.add(duration), () => date.toPlainDateTime().add(duration), () => date.toZonedDateTime('UTC').add(duration), () => date.toPlainYearMonth().add(duration)]) {
                              try { lines.push(`${calendar} ${duration}: ${attempt()}`); } catch (error) { lines.push(`${calendar} ${duration}: ${error.name}`); }
                            }
                          }
                        }
                        lines.join('\\n');""");
    }

    @Test
    public void testLimits() {
        assertStringWithJavet(
                """
                        const last = new Temporal.PlainDate(275760, 9, 13), first = new Temporal.PlainDate(-271821, 4, 19), max = 864n * 10n ** 19n;
                        [
                          () => last.add('P1D'), () => first.subtract('P1D'), () => first.toPlainDateTime(), () => first.toPlainDateTime('00:00:01'), () => first.toZonedDateTime('UTC'), () => last.toZonedDateTime('-01:00'), () => last.toPlainYearMonth(), () => first.toPlainYearMonth().add('P1M'), () => last.with({ day: 30 }),
                          () => new Temporal.Instant(max + 1n), () => new Temporal.Instant(max).add('PT0.000000001S'), () => new Temporal.Instant(max).round('hour'), () => Temporal.Instant.fromEpochMilliseconds(8.64e15 + 1), () => Temporal.Instant.from('+275760-09-13T00:00:00.000000001Z'),
                          () => new Temporal.ZonedDateTime(max, 'UTC').add('P1D'), () => new Temporal.ZonedDateTime(max, '+01:00').startOfDay(), () => new Temporal.ZonedDateTime(max, 'UTC').hoursInDay, () => new Temporal.ZonedDateTime(-max, 'UTC').subtract('PT1S'),
                          () => Temporal.PlainYearMonth.from('+275760-10'), () => Temporal.PlainYearMonth.from('-271821-04'), () => Temporal.PlainDate.from('+275760-09-14'), () => Temporal.PlainDateTime.from('-271821-04-19T00:00'), () => new Temporal.PlainYearMonth(275760, 9).add('P1M'),
                          () => first.withCalendar('hebrew').toPlainYearMonth().year, () => Temporal.PlainYearMonth.from({ year: 275471, month: 6, calendar: 'coptic' }).monthCode, () => new Temporal.Duration(0, 0, 0, 104249991374).add('P104249991374D'),
                        ].map((attempt) => { try { return String(attempt()); } catch (error) { return String(error); } }).join('\\n');""");
    }

    @Test
    public void testOptions() {
        assertStringWithJavet(
                """
                        const lines = [];
                        const zoned = new Temporal.ZonedDateTime(1582979696987654321n, 'Europe/Paris');
                        const values = { Duration: new Temporal.Duration(1, 2, 0, 4, 5, 6, 7, 8, 9, 10), Instant: zoned.toInstant(), PlainDate: zoned.toPlainDate(), PlainDateTime: zoned.toPlainDateTime(), PlainTime: zoned.toPlainTime(), PlainYearMonth: zoned.toPlainDate().toPlainYearMonth(), ZonedDateTime: zoned };
                        const options = [
                          undefined, null, 1, 'x', 'hour', 'days', Symbol(), {}, { smallestUnit: 'hour' }, { smallestUnit: 'day' }, { smallestUnit: 'week' }, { smallestUnit: 'auto' }, { smallestUnit: 'x' }, { smallestUnit: 'minute', roundingIncrement: 7 }, { smallestUnit: 'minute', roundingIncrement: 60 }, { smallestUnit: 'second', roundingIncrement: 0 }, { smallestUnit: 'second', roundingIncrement: NaN },
                          { smallestUnit: 'second', roundingMode: 'x' }, { largestUnit: 'x' }, { largestUnit: 'auto' }, { largestUnit: 'second', smallestUnit: 'hour' }, { largestUnit: 'hour' }, { largestUnit: 'year' }, { largestUnit: 'year', relativeTo: 'x' }, { largestUnit: 'year', relativeTo: 1 }, { largestUnit: 'year', relativeTo: {} }, { largestUnit: 'year', relativeTo: '2020-01-02' }, { smallestUnit: 'month', roundingIncrement: 2, relativeTo: '2020-01-02' },
                          { fractionalSecondDigits: 10 }, { fractionalSecondDigits: 'x' }, { fractionalSecondDigits: 'auto' }, { calendarName: 'x' }, { offset: 'x' }, { timeZoneName: 'x' }, { timeZone: 'x' }, { unit: 'x' }, { unit: 'hours' }, { unit: 'months' }, { direction: 'x' }, { direction: 'next' },
                        ];
                        for (const [name, value] of Object.entries(values)) {
                          for (const option of options) {
                            for (const attempt of [() => value.round(option), () => value.toString(option), () => value.until(value, option), () => value.since(value, option), () => value.total(option), () => value.getTimeZoneTransition(option)]) {
                              try { lines.push(`${name}: ${attempt()}`); } catch (error) { if (!String(error).endsWith('is not a function')) lines.push(`${name}: ${error}`); }
                            }
                          }
                        }
                        for (const option of [null, 1, 'x', { overflow: 'x' }, { disambiguation: 'x' }, { offset: 'x' }, { disambiguation: 'reject' }, { offset: 'use' }, { offset: 'ignore' }, { offset: 'prefer' }]) {
                          for (const attempt of [() => Temporal.ZonedDateTime.from('2020-03-29T02:30+01:00[Europe/Paris]', option), () => Temporal.ZonedDateTime.from('2020-07-29T02:30+01:00[Europe/Paris]', option), () => Temporal.PlainDate.from('2020-01-02', option), () => zoned.with({ hour: 1 }, option), () => new Temporal.PlainDateTime(2020, 3, 29, 2, 30).toZonedDateTime('Europe/Paris', option), () => zoned.add('P1M', option)]) {
                            try { lines.push(String(attempt())); } catch (error) { lines.push(String(error)); }
                          }
                        }
                        lines.join('\\n');""");
    }

    @Test
    public void testStrings() {
        assertStringWithJavet(
                """
                        const lines = [];
                        for (const text of [
                          '', 'x', '2020', '2020-01', '202001', '2020-1-02', '2020-01-2', '2020-13-01', '2020-00-01', '2020-02-30', '2020-01-00', '202x-01-02', '2020-0x-01', '+2020-01-02', '-000000-01-01', '01-02', '--01-02', '-01-02', '02-31', '13-01', '2020-01-02 ', '2020-01-02x', '\\u22122020-01-02',
                          '2020-01-02T', '2020-01-02T1', '2020-01-02T24', '2020-01-02T01:60', '2020-01-02T01:02:61', '2020-01-02T01:02:60', '2020-01-02T01:0203', '2020-01-02T01:02:03.', '2020-01-02T01:02:03,5', '2020-01-02T01.5', '2020-01-02 01', 'T01:02', '01:02', '0102', '1330', 'T1330', '202012',
                          '2020-01-02Z', '2020-01-02T01:02Z', '2020-01-02T01:02+01', '2020-01-02T01:02+1', '2020-01-02T01:02+24', '2020-01-02T01:02+01:60', '2020-01-02T01:02+01:00:00', '2020-01-02T01:02+0100:00', '2020-01-02T01:02+01:00:00.1234567891', '2020-01-02T01:02+',
                          '2020-01-02[UTC]', '2020-01-02T01:02[Europe/Paris]', '2020-01-02T01:02+01:00[Europe/Paris]', '2020-01-02T01:02+02:00[Europe/Paris]', '2020-01-02T01:02Z[Europe/Paris]', '2020-01-02T01:02[Foo/Bar]', '2020-01-02T01:02[+01:00:00]', '2020-01-02T01:02[+1]', '2020-01-02[]', '2020-01-02[', '2020-01-02[UTC', '2020-01-02[!', '2020-01-02[1]', '2020-01-02[Europe//Paris]', '2020-01-02[UTC][UTC]', '2020-01-02[UTC]x',
                          '2020-01-02[u-ca=iso8601]', '2020-01-02[u-ca=gregory]', '2020-01-02[u-ca=xyz]', '2020-01-02[u-ca=]', '2020-01-02[U-CA=iso8601]', '2020-01-02[!foo=bar]', '2020-01-02[foo=bar]', '2020-01-02[fo o=bar]', '2020-01-02[u-ca=iso8601][!u-ca=gregory]', '2020-01-02[u-ca=iso8601][u-ca=gregory]', '2020-01[u-ca=gregory]', '01-02[u-ca=gregory]', '01:02[u-ca=gregory]',
                          '+275760-09-13', '+275760-09-14', '-271821-04-19', '-271821-04-18', '+275760-09', '-271821-04', '+999999-01-01',
                        ]) {
                          for (const attempt of [
                            () => Temporal.PlainDate.from(text), () => Temporal.PlainDateTime.from(text), () => Temporal.PlainTime.from(text), () => Temporal.PlainYearMonth.from(text), () => Temporal.PlainMonthDay.from(text), () => Temporal.ZonedDateTime.from(text), () => Temporal.Instant.from(text),
                            () => new Temporal.Duration(1).total({ unit: 'days', relativeTo: text }), () => new Temporal.PlainDate(2020, 1, 2, text), () => new Temporal.ZonedDateTime(0n, text), () => Temporal.PlainDate.from('2020-01-02').withCalendar(text).calendarId,
                          ]) {
                            try { lines.push(`${text}: ${attempt()}`); } catch (error) { lines.push(`${text}: ${error}`); }
                          }
                        }
                        lines.join('\\n');""");
    }

    @Test
    public void testStringsV8ReadsDifferently() {
        // V8 mistakes the first for a year and a month, and reads the others in spite of the grammar.
        assertThat(resetContext()
                .eval("""
                        [
                          () => Temporal.PlainTime.from('2020-0102'),
                          () => Temporal.PlainDate.from('2020-01-02').withCalendar('2020-0102').calendarId,
                          () => new Temporal.Duration(1).total({ unit: 'days', relativeTo: '2020-01-02T01:02:03.1234567890' }),
                          () => Temporal.PlainDate.from('2020-01-02').withCalendar('T01:02Z'),
                        ].map((attempt) => { try { return String(attempt()); } catch (error) { return String(error); } }).join('\\n');""")
                .toString()).isEqualTo("""
                        20:20:00
                        iso8601
                        RangeError: Temporal error: Fractional time exceeds nine digits.
                        RangeError: Temporal error: Invalid calendar string""");
    }
}
