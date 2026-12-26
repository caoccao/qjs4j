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

package com.caoccao.qjs4j.core.temporal.iso;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/** Strings with only a month, which cannot have a time, unlike complete dates. Compared with V8. */
public class MonthAndDayStringTest extends BaseJavetTest {
    @Test
    public void testDays() {
        assertStringWithJavet(
                """
                        ['01-02', '0102', '--01-02', '01-02[UTC]', '01-02[u-ca=iso8601]', '01-02T03:04', '0102T03', '--01-02T03:04+01:00', '01-02Z', '01-02+01:00', '01-02 03:04', '2020-01-02T03:04', '2020-01-02T03:04+01:00[UTC]', '2020-01-02T03:04Z', '02-29', '02-30']
                          .map((text) => { try { return Temporal.PlainMonthDay.from(text).toString(); } catch (error) { return error.name; } }).join();""");
    }

    @Test
    public void testMonths() {
        assertStringWithJavet(
                """
                        ['2020-01', '202001', '+002020-01', '2020-01[UTC]', '2020-01[u-ca=iso8601]', '2020-01T03:04', '202001T03', '2020-01T03:04+01:00', '2020-01T03:04[UTC]', '2020-01Z', '2020-01+01:00', '2020-01 03:04', '2020-01-02T03:04', '2020-01-02T03:04+01:00[UTC]', '2020-01-02T03:04Z', '2020-13', '2020-02-30']
                          .map((text) => { try { return Temporal.PlainYearMonth.from(text).toString(); } catch (error) { return error.name; } }).join();""");
    }
}
