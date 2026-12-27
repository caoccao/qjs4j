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
package com.caoccao.qjs4j.core.temporal.calendar;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/** Compares years of the Chinese and the Korean calendar with V8's, in and outside the tables. */
public class LunisolarYearTest extends BaseJavetTest {
    @Test
    public void testConversions() {
        assertStringWithJavet(
                """
                        const lines = [];
                        for (const calendar of ['chinese', 'dangi']) {
                          for (const text of ['-271821-04-19', '-100000-06-06', '0000-12-31', '0001-01-01', '1700-02-28', '1899-02-09', '1899-02-10', '1900-01-30', '1900-01-31', '2017-06-24', '2099-12-31', '2100-01-01', '2100-12-31', '2102-02-17', '2103-02-06', '2103-02-07', '2150-05-05', '+275760-09-13']) {
                            const date = Temporal.PlainDate.from(text).withCalendar(calendar);
                            for (const attempt of [() => [date.year, date.month, date.monthCode, date.day, date.dayOfYear], () => date.add({ months: 13 }), () => date.subtract({ years: 1, months: 1 }), () => date.with({ day: 30 }), () => date.with({ day: 30 }, { overflow: 'reject' }), () => date.toZonedDateTime('UTC'), () => date.toPlainMonthDay()]) {
                              try { lines.push(`${calendar} ${text}: ${attempt()}`); } catch (error) { lines.push(`${calendar} ${text}: ${error}`); }
                            }
                          }
                        }
                        lines.join('\\n');""");
    }

    @Test
    public void testMonths() {
        assertStringWithJavet(
                """
                        const lines = [];
                        for (const calendar of ['chinese', 'dangi']) {
                          for (const [first, last] of [[-271820, -271800], [-5, 20], [1000, 1020], [1880, 2130], [9990, 10010], [275740, 275759]]) {
                            for (let year = first; year <= last; year++) {
                              const date = Temporal.PlainDate.from({ calendar, year, month: 1, day: 1 }), months = [];
                              for (let month = 1; month <= date.monthsInYear; month++) {
                                const other = date.with({ month });
                                months.push(other.daysInMonth - 29 + other.monthCode.slice(3));
                              }
                              lines.push(`${date} ${months.join('')} ${date.daysInYear} ${date.inLeapYear}`);
                            }
                          }
                        }
                        lines.join('\\n');""");
    }
}
