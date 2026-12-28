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

package com.caoccao.qjs4j.core.temporal.duration;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Durations with more microseconds or nanoseconds than fit into 64 bits. */
public class LargeDurationTest extends BaseJavetTest {
    @Test
    public void testArithmetic() {
        assertStringWithJavet(
                """
                        const large = new Temporal.Duration(0, 0, 0, 0, 0, 0, 0, 0, 1e19), nanoseconds = Temporal.Duration.from({ nanoseconds: 1e22 }), first = new Temporal.PlainDateTime(-271821, 4, 20), last = new Temporal.PlainDateTime(275760, 9, 13), maximum = 864n * 10n ** 19n;
                        const values = [
                          () => large.negated(), () => nanoseconds.negated().abs(), () => large.with({ hours: 1 }), () => large.add({ microseconds: 5e18 }), () => nanoseconds.subtract({ nanoseconds: 1e21 }), () => nanoseconds.round({ largestUnit: 'nanoseconds' }), () => nanoseconds.round({ largestUnit: 'microseconds' }), () => large.round('hour'),
                          () => new Temporal.Instant(-maximum).until(new Temporal.Instant(maximum), { largestUnit: 'nanoseconds' }), () => new Temporal.Instant(maximum).until(new Temporal.Instant(-maximum), { largestUnit: 'nanoseconds' }), () => first.until(last, { largestUnit: 'nanoseconds' }), () => first.since(last, { largestUnit: 'microseconds' }),
                          () => Temporal.Duration.from('PT9007199254740991.999999999S').round({ largestUnit: 'nanoseconds' }), () => Temporal.Duration.from('PT9007199254740991.999999999S').round({ largestUnit: 'milliseconds' }), () => new Temporal.Duration(-(2 ** 63)), () => Temporal.Duration.from({ weeks: -(2 ** 63) }), () => new Temporal.Duration(0, 0, 0, 0, 0, 0, 0, 0, 0, 1e30)];
                        values.map((value) => {
                          try {
                            const duration = value();
                            return [duration.hours, duration.seconds, duration.milliseconds, duration.microseconds, duration.nanoseconds, duration.sign, duration, Object.getOwnPropertyNames(duration).length].join();
                          } catch (error) { return String(error); }
                        }).join('\\n');""");
    }

    @Test
    public void testFormats() {
        assertStringWithJavet(
                """
                        const large = new Temporal.Duration(0, 0, 0, 0, 0, 0, 0, 0, 1e19, 1e22);
                        [
                          large.toString({ smallestUnit: 'microsecond' }), large.toString({ fractionalSecondDigits: 2 }), large.total('hours'), large.total('nanoseconds'), Temporal.Duration.compare(large, { seconds: 2e13 }), Temporal.Duration.compare(large, { seconds: 2e13, nanoseconds: 1 }),
                          new Temporal.PlainTime().add({ nanoseconds: 1e22 }), new Temporal.PlainDateTime(1970, 1, 1).add({ nanoseconds: 1e21 }), new Temporal.Instant(0n).subtract({ nanoseconds: -9223372036854775808 }), new Intl.DurationFormat('en').format(large), new Intl.DurationFormat('en').format({ microseconds: 1e19 }),
                          Object.is(new Temporal.Duration().negated().nanoseconds, 0), Object.is(new Temporal.Duration(-0, 0, 0, 0, 0, 0, 0, 0, -0, -0).microseconds, 0)].join('\\n');""");
    }

    @Test
    public void testFormatsExactly() {
        // V8 formats at most 2^63 nanoseconds.
        assertThat(resetContext()
                .eval("""
                        new Intl.DurationFormat('en', { style: 'digital' }).format({ milliseconds: 4503599627370497000, microseconds: 4.503599627370495e21 });""")
                .toString()).isEqualTo("0:00:9007199254740991.975424");
    }

    @Test
    public void testRoundingInRepeatedHours() {
        assertStringWithJavet(
                """
                        ['2020-11-01T01:20-08:00', '2020-11-01T01:20-07:00', '2020-11-01T01:50-07:00', '2020-11-01T01:59:59.9-07:00', '2020-11-01T01:59:59.9-08:00', '2020-03-08T01:59:59.9-08:00'].flatMap((text) => ['hour', 'minute', 'second', 'day'].map((unit) => `${text} ${unit}: ${Temporal.ZonedDateTime.from(`${text}[America/Los_Angeles]`).round(unit)}`)).join('\\n');""");
    }

    @Test
    public void testRoundingOfDaysThatStartTwice() {
        // The clocks went back from 00:01 to 23:01, so the last hour of the day comes after the first midnight.
        assertStringWithJavet(
                """
                        ['2006-10-29T02:30Z', '2006-10-29T02:31Z', '2006-10-29T03:29Z', '2006-10-29T03:30Z', '2006-10-28T02:30Z'].flatMap((text) => ['day', 'hour', 'minute'].flatMap((smallestUnit) => ['ceil', 'floor', 'halfExpand'].map((roundingMode) => {
                          const dateTime = Temporal.Instant.from(text).toZonedDateTimeISO('America/St_Johns');
                          try { return `${dateTime} ${dateTime.round({ smallestUnit, roundingMode })}`; } catch (error) { return `${dateTime} ${error}`; }
                        }))).join('\\n');""");
    }

    @Test
    public void testRoundingPastTheMaximum() {
        assertStringWithJavet(
                """
                        const maximum = Temporal.Duration.from('PT9007199254740991.999999999S');
                        [maximum, maximum.negated()].flatMap((duration) => ['second', 'minute', 'hour', 'day'].flatMap((smallestUnit) => ['expand', 'trunc', 'halfExpand'].map((roundingMode) => {
                          try { return String(duration.round({ largestUnit: 'day', smallestUnit, roundingMode })); } catch (error) { return String(error); }
                        }))).join('\\n');""");
    }

    @Test
    public void testStringsWithLargeNumbers() {
        assertErrorWithJavet("Temporal.Duration.from('PT9223372036854775807S')",
                "Temporal.Duration.from('PT9223372036854775808S')", "Temporal.Duration.from('-P9223372036854775808D')",
                "Temporal.Duration.from('PT9223372036854775808.5S')",
                "Temporal.Duration.from('PT18446744073709551616H')", "Temporal.Duration.from('P9223372036854775808W')",
                "Temporal.Duration.from('P4294967296Y')",
                "Temporal.Duration.from('PT99999999999999999999999999999999999999M')");
        // V8 reads this number of seconds as -1.
        assertEvalText("""
                (() => {
                  try {
                    return Temporal.Duration.from("PT18446744073709551615S");
                  } catch (error) {
                    return error;
                  }
                })()""", "RangeError: Temporal error: Duration was not valid.");
    }
}
