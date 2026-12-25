/*
 * Copyright (c) 2025-2026. caoccao.com Sam Cao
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
package com.caoccao.qjs4j.core;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/**
 * Text that a script passes to be parsed can only have ASCII digits and letters in numbers, dates and identifiers.
 * Compared with V8.
 */
public class NonAsciiDigitsTest extends BaseJavetTest {
    @Test
    public void testIntl() {
        assertStringWithJavet(
                """
                        const tries = [
                          () => new Intl.Locale('en', { region: 'U\\uFF33' }), () => new Intl.Locale('en', { region: '41\\uFF19' }),
                          () => new Intl.Locale('en', { region: 'U\\u017F' }), () => new Intl.Locale('en', { variants: '\\u0661994' }),
                          () => new Intl.Locale('en', { variants: 'fonip\\uFF41' }), () => new Intl.Locale('es-41\\uFF19'),
                          () => new Intl.Locale('sl-\\uFF11994'), () => new Intl.Locale('en-u-c\\uFF11-abc'), () => new Intl.Locale('en-\\uFF55-ca-abc'),
                          () => new Intl.Locale('en', { region: '419', variants: '1994-fonipa' }), () => new Intl.NumberFormat('en').format('0x1\\uFF13'),
                          () => new Intl.NumberFormat('ar-EG').format(13)
                        ];
                        tries.map((run) => { try { return String(run()); } catch (error) { return error.name; } }).join();""");
    }

    @Test
    public void testJson() {
        assertStringWithJavet(
                """
                        const texts = [
                          '1\\uFF13', '\\uFF13', '-\\uFF13', '1\\u0663', '0\\uFF13', '1.\\uFF13', '1.5\\uFF13', '1e\\uFF13', '1e5\\uFF13', '[1\\uFF13]', '{"a":1\\uFF13}',
                          '1\\u0967 ', '"\\\\u004\\uFF13"', '"\\uFF13"', '13', '-1.5e+3'
                        ];
                        const parse = (read) => (text) => { try { return JSON.stringify(read(text)); } catch (error) { return error.name; } };
                        [
                          ...texts.map(parse(JSON.parse)), ...texts.map(parse((text) => JSON.parse(text, (key, value) => value))),
                          ...texts.map(parse((text) => JSON.rawJSON(text).rawJSON))
                        ].join();""");
    }

    @Test
    public void testKeysInTheErrorForACircularStructure() {
        assertErrorWithJavet("const a = {}; a['\\uFF13'] = a; JSON.stringify(a);",
                "const a = []; a[3] = a; JSON.stringify(a);");
    }

    @Test
    public void testNumbers() {
        assertStringWithJavet(
                """
                        const digits = ['\\uFF13', '\\u0663', '\\u0967', '\\uD835\\uDFDB'];
                        digits.flatMap((digit) => [
                          Number('0x' + digit), Number('0b1' + digit), Number('0o' + digit + '1'), +('0X1' + digit), Number('1' + digit), Number(digit),
                          Number('1.' + digit), Number('1e' + digit), parseInt('1' + digit), parseInt(digit), parseInt('1' + digit, 16),
                          parseFloat('1.5' + digit), parseFloat(digit), Math.max('0x' + digit, 1), '0x' + digit == 3, 3n == '0x' + digit
                        ]).concat(Number('0x\\uFF46'), Number('0x1F'), Number('0xfffffffffffffffffff'), Number('0b11'), Number('0o17')).join();""",
                """
                        ['\\uFF13', '0x\\uFF13', '1\\u0663', '0b\\uFF11', '13'].map((text) => {
                          try { return BigInt(text); } catch (error) { return error.name; }
                        }).join();""",
                """
                        const list = [5, 6, 7, 8];
                        list['\\uFF13'] = 9;
                        list.length + Object.keys(list).join() + JSON.stringify({ '\\uFF11': 1, 2: 2, a: 3 }, ['\\uFF11', 2]);""");
    }

    @Test
    public void testTemporal() {
        assertStringWithJavet(
                """
                        const { PlainDate, PlainMonthDay, PlainYearMonth, ZonedDateTime, Duration } = Temporal;
                        const zoned = (fields) => ZonedDateTime.from({ year: 2020, month: 1, day: 1, timeZone: 'UTC', ...fields });
                        const tries = [
                          () => PlainDate.from({ year: 2020, monthCode: 'M0\\uFF11', day: 1 }), () => PlainYearMonth.from({ year: 2020, monthCode: 'M\\u06601' }),
                          () => PlainMonthDay.from({ monthCode: 'M0\\uFF11', day: 1 }), () => PlainDate.from({ year: 2020, monthCode: 'M12', day: 1 }),
                          () => PlainDate.from('202\\uFF10-01-02'), () => PlainDate.from('2020-01-02[u-c\\uFF41=iso8601]'),
                          () => zoned({ timeZone: '+0\\uFF11:30' }), () => zoned({ timeZone: '+013\\u0660' }), () => zoned({ timeZone: '\\uFF11' }),
                          () => zoned({ timeZone: '+01:30' }), () => zoned({ timeZone: '-0130' }), () => zoned({ offset: '+00:0\\uFF10' }),
                          () => new ZonedDateTime(0n, '+0\\uFF11:30'), () => new ZonedDateTime(0n, 'Asia/To\\u212Ayo'),
                          () => new ZonedDateTime(0n, 'ASIA/tokyo').timeZoneId, () => zoned({ timeZone: 'Asia/To\\u212Ayo' }),
                          () => new Duration(0, 0, 0, 40).round({ largestUnit: 'months', relativeTo: { year: 2020, monthCode: 'M0\\uFF11', day: 1 } }),
                          () => new Duration(0, 0, 0, 40).round({ largestUnit: 'months', relativeTo: { year: 2020, monthCode: 'M01', day: 1 } })
                        ];
                        tries.map((run) => { try { return String(run()); } catch (error) { return error.name; } }).join();""");
    }
}
