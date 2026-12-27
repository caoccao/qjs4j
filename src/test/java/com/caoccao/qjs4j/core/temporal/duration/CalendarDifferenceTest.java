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

/** Differences between dates in years, months, weeks and days, and sums with as many units as there can be. */
public class CalendarDifferenceTest extends BaseJavetTest {
    @Test
    public void testExactDifferencesStay() {
        // V8 rounds a unit up that is zero below a larger unit: P1Y1M, P7M1W.
        assertThat(resetContext()
                .eval("""
                        [
                          Temporal.PlainDate.from('2020-01-01').until('2021-01-01', { largestUnit: 'year', smallestUnit: 'month', roundingMode: 'halfExpand' }), Temporal.PlainDate.from('2012-11-29').until('2013-06-29', { largestUnit: 'year', smallestUnit: 'week', roundingMode: 'halfCeil' }),
                          Temporal.PlainYearMonth.from('2008-01').since('1990-12', { largestUnit: 'year', smallestUnit: 'month', roundingMode: 'halfCeil', roundingIncrement: 12 }), Temporal.Duration.from({ years: -100000 }).round({ smallestUnit: 'months', relativeTo: '2020-01-31' }),
                        ].join();""")
                .toString()).isEqualTo("P1Y,P7M,P17Y,-P100000Y");
    }

    @Test
    public void testHugeSums() {
        assertStringWithJavet(
                """
                        const lines = [];
                        for (const calendar of ['iso8601', 'gregory', 'hebrew', 'islamic-civil', 'islamic-umalqura', 'persian', 'coptic', 'roc', 'chinese', 'dangi']) {
                          const date = Temporal.PlainDate.from('2020-01-31').withCalendar(calendar), yearMonth = date.toPlainYearMonth(), relativeTo = date;
                          for (const duration of [{ months: 3000000 }, { months: -3000001 }, { months: 12000000 }, { months: 4294967295 }, { years: 270000 }, { years: 300001 }, { years: 998000 }, { years: 999000 }, { years: -1000000 }, { years: 1100000 }, { years: 4294967295 }, { years: -271000, months: -13 }, { weeks: 13000000 }, { years: 1, months: 3000000, days: -5 }]) {
                            for (const attempt of [() => date.add(duration), () => date.subtract(duration, { overflow: 'reject' }), () => yearMonth.add({ years: duration.years, months: duration.months ?? 0 }), () => Temporal.Duration.from(duration).total({ unit: 'days', relativeTo })]) {
                              try { lines.push(`${calendar} ${JSON.stringify(duration)}: ${attempt()}`); } catch (error) { lines.push(`${calendar} ${JSON.stringify(duration)}: ${error}`); }
                            }
                          }
                        }
                        lines.join('\\n');""");
    }

    @Test
    public void testOverTheWholeRange() {
        assertStringWithJavet(
                """
                        const lines = [];
                        for (const calendar of ['iso8601', 'gregory', 'hebrew', 'islamic-civil', 'islamic-umalqura', 'persian', 'indian', 'coptic', 'ethiopic', 'ethioaa', 'japanese', 'roc', 'buddhist', 'islamic-tbla', 'chinese', 'dangi']) {
                          const first = Temporal.PlainDate.from('-271821-04-19').withCalendar(calendar), last = Temporal.PlainDate.from('+275760-09-13').withCalendar(calendar), middle = Temporal.PlainDate.from('2020-02-29').withCalendar(calendar);
                          // V8 needs minutes to count the months of a calendar with leap months.
                          for (const largestUnit of ['year', 'week', ...['chinese', 'dangi'].includes(calendar) ? [] : ['month']]) {
                            lines.push(`${calendar} ${largestUnit}: ${[first.until(last, { largestUnit }), last.until(first, { largestUnit }), first.since(middle, { largestUnit }), middle.since(first, { largestUnit }), middle.until(last, { largestUnit }), last.until(middle, { largestUnit })]}`);
                          }
                        }
                        lines.join('\\n');""");
    }

    @Test
    public void testYearMonths() {
        assertStringWithJavet(
                """
                        const lines = [], pairs = [['1994-09-15', '2005-01-31'], ['1946-09-30', '1949-03-28'], ['2014-04-30', '2015-04-30'], ['2017-06-24', '2020-05-01'], ['1990-11-29', '2027-05-02'], ['2010-05-28', '2011-11-30'], ['2004-06-29', '2010-04-30']];
                        for (const calendar of ['iso8601', 'gregory', 'hebrew', 'islamic-civil', 'persian', 'indian', 'coptic', 'ethioaa', 'chinese', 'dangi']) {
                          for (const pair of pairs) {
                            const [first, second] = pair.map((text) => Temporal.PlainDate.from(text).withCalendar(calendar).toPlainYearMonth());
                            for (const options of [{}, { largestUnit: 'month' }, { smallestUnit: 'year', roundingMode: 'halfExpand' }, { smallestUnit: 'year', roundingMode: 'halfTrunc', roundingIncrement: 4 }, { smallestUnit: 'year', roundingMode: 'floor' }, { smallestUnit: 'month', largestUnit: 'month', roundingMode: 'ceil', roundingIncrement: 5 }, { smallestUnit: 'month', largestUnit: 'month', roundingMode: 'halfEven', roundingIncrement: 12 }]) {
                              lines.push(`${calendar} ${pair} ${JSON.stringify(options)}: ${first.until(second, options)} ${second.until(first, options)} ${first.since(second, options)}`);
                            }
                          }
                        }
                        for (const [year, month] of [[-271821, 4], [-271821, 5], [275760, 9]]) {
                          for (const smallestUnit of ['month', 'year']) {
                            try { lines.push(String(new Temporal.PlainYearMonth(year, month).until('2020-01', { smallestUnit }))); } catch (error) { lines.push(String(error)); }
                          }
                        }
                        lines.join('\\n');""");
    }
}
