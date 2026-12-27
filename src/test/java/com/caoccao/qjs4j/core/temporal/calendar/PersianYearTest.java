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

/** Compares years of the Persian calendar, and leap years of the Umm al-Qura calendar, with V8's. */
public class PersianYearTest extends BaseJavetTest {
    @Test
    public void testConversions() {
        assertStringWithJavet(
                """
                        const lines = [];
                        for (const text of ['-271821-04-19', '-271821-04-20', '-100000-03-20', '-022980-01-03', '0000-03-20', '0622-03-19', '0622-03-20', '1799-03-21', '2021-03-21', '2124-03-20', '2982-03-21', '3622-03-20', '+052020-01-27', '+275760-09-13']) {
                          const date = Temporal.PlainDate.from(text).withCalendar('persian');
                          for (const attempt of [() => [date.year, date.month, date.day, date.dayOfYear, date.daysInMonth, date.inLeapYear], () => date.add({ months: 600000 }), () => date.subtract({ months: 300001 }), () => date.with({ month: 12, day: 30 }), () => date.with({ month: 12, day: 30 }, { overflow: 'reject' })]) {
                            try { lines.push(`${text}: ${attempt()}`); } catch (error) { lines.push(`${text}: ${error}`); }
                          }
                        }
                        lines.join('\\n');""");
    }

    @Test
    public void testLeapYears() {
        assertStringWithJavet(
                """
                        const lines = [];
                        for (const [calendar, first, last] of [['persian', -272000, -271900], ['persian', -200, 200], ['persian', 1170, 3010], ['persian', 275000, 275138], ['islamic-umalqura', 1290, 1610]]) {
                          let years = '';
                          for (let year = first; year <= last; year++) {
                            const date = Temporal.PlainDate.from({ calendar, year, month: 1, day: 1 });
                            if (date.inLeapYear) { years += ` ${year} ${date.withCalendar('iso8601')} ${date.daysInYear}`; }
                          }
                          lines.push(calendar + years);
                        }
                        lines.join('\\n');""");
    }

    @Test
    public void testMonthDays() {
        assertStringWithJavet(
                """
                        ['persian', 'islamic-umalqura', 'chinese', 'dangi'].flatMap((calendar) => ['M01', 'M03L', 'M06', 'M08L', 'M12'].flatMap((monthCode) => ['constrain', 'reject'].map((overflow) => [1, 29, 30, 31].map((day) => {
                          try { return Temporal.PlainMonthDay.from({ calendar, monthCode, day }, { overflow }); } catch (error) { return error; }
                        }).join()))).join('\\n');""");
    }
}
