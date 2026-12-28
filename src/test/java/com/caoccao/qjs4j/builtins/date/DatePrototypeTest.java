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

package com.caoccao.qjs4j.builtins.date;

import com.caoccao.javet.exceptions.JavetException;
import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/**
 * Unit tests for DatePrototype methods.
 */
public class DatePrototypeTest extends BaseJavetTest {

    @Test
    public void testDateConstructorFunctionVsToString() {
        // Date() function and date.toString() should use same format
        context.eval("var d = new Date();");

        // Get toString result
        JSValue toStringResult = context.eval("d.toString();");
        assertThat(toStringResult).isInstanceOf(JSString.class);

        // Both should match V8 format pattern
        String pattern = "^\\w{3} \\w{3} \\d{2} \\d{4} \\d{2}:\\d{2}:\\d{2} GMT[+-]\\d{4} \\([^()]{5,}\\)$";
        assertThat(((JSString) toStringResult).value()).matches(pattern);
    }

    @Test
    public void testDateConstructorYearNormalizationWithJavet() {
        assertIntegerWithJavet("new Date(99, 0, 1).getFullYear();", "new Date(Date.UTC(99, 0, 1)).getUTCFullYear();");
    }

    @Test
    public void testDateDescriptorsWithJavet() {
        assertStringWithJavet(
                "var d = Object.getOwnPropertyDescriptor(Date.prototype, 'getYear'); JSON.stringify([typeof d.value, d.enumerable, d.writable, d.configurable]);",
                "var d = Object.getOwnPropertyDescriptor(Date.prototype, 'setYear'); JSON.stringify([typeof d.value, d.enumerable, d.writable, d.configurable]);",
                "var d = Object.getOwnPropertyDescriptor(Date.prototype, 'toGMTString'); JSON.stringify([typeof d.value, d.enumerable, d.writable, d.configurable]);");
    }

    @Test
    public void testDateFunctionReturnsV8Format() {
        // Date() function (without new) should also return V8 format
        JSValue result = context.eval("Date()");
        assertThat(result).isInstanceOf(JSString.class);

        String string = ((JSString) result).value();

        // Should follow V8 format
        assertThat(string).matches(
                "^(Mon|Tue|Wed|Thu|Fri|Sat|Sun) (Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec) \\d{2} \\d{4} \\d{2}:\\d{2}:\\d{2} GMT[+-]\\d{4} \\([^()]{5,}\\)$");
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("dateGetters")
    void testDateGetter(String code, JSNativeCallback getter) {
        // Midnight UTC, January 1, 2024.
        assertIntegerWithJavet(code);
        assertPendingTypeError(callBuiltin(getter, "not a date"));
    }

    @Test
    public void testDateGettersAcrossBoundaries() {
        assertStringWithJavet("""
                (() => {
                  const d = new Date(0);
                  const fields = [];
                  for (const ms of [-8640000000000000, -62167219200000, Date.UTC(1900, 2, 1), -86400001,
                                    -86400000, -3600001, -60001, -1001, -1, 0, 1, Date.UTC(2000, 1, 29),
                                    Date.UTC(2100, 2, 1), 8640000000000000, NaN, 86399999]) {
                    d.setTime(ms);
                    fields.push(d.getUTCFullYear(), d.getUTCMonth(), d.getUTCDate(), d.getUTCDay(),
                                d.getUTCHours(), d.getUTCMinutes(), d.getUTCSeconds(), d.getUTCMilliseconds());
                  }
                  return fields.join();
                })()""", """
                (() => {
                  const fields = [];
                  for (const ms of [-86400001, -1, 0, Date.UTC(2024, 2, 31, 1), Date.UTC(2024, 9, 27, 1), NaN]) {
                    const d = new Date(ms);
                    fields.push(d.getYear(), d.getFullYear(), d.getMonth(), d.getDate(), d.getDay(),
                                d.getHours(), d.getMinutes(), d.getSeconds(), d.getMilliseconds());
                  }
                  return fields.join();
                })()""");
    }

    @Test
    public void testDateMethodLookupAfterPrototypeChanges() {
        assertStringWithJavet("""
                (() => {
                  class Clock extends Date {}
                  const read = d => d.getSeconds();
                  const d = new Clock(1234);
                  const results = [read(d)];
                  Clock.prototype.getSeconds = () => 42;
                  results.push(read(d));
                  let calls = 0;
                  Object.defineProperty(Clock.prototype, 'getSeconds', {
                    get() { calls++; return function () { return this.getTime(); }; }
                  });
                  results.push(read(d), read(d), calls);
                  return results.join();
                })()""");
    }

    @Test
    public void testDateToStringConsistency() {
        // Multiple calls should return consistent format
        JSDate date = new JSDate(context, 1704067200000L); // 2024-01-01 00:00:00 UTC

        var toStringMethod = builtin(DatePrototype::toStringMethod, date);
        JSValue result1 = toStringMethod.call();
        JSValue result2 = toStringMethod.call();

        assertThat(((JSString) result1).value()).isEqualTo(((JSString) result2).value());
    }

    @Test
    public void testDateToStringDifferentTimezones() {
        // The toString method uses local timezone
        // We can't hardcode the exact output, but we can verify the format
        JSDate date = new JSDate(context, 0); // Unix epoch

        JSValue result = callBuiltin(DatePrototype::toStringMethod, date);
        String string = ((JSString) result).value();

        // Should contain 1970 (epoch year)
        assertThat(string).contains("1970");

        // Should contain "Jan" (epoch month)
        assertThat(string).contains("Jan");

        // Should have GMT offset
        assertThat(string).contains("GMT");
    }

    @Test
    public void testDateToStringFormat() {
        // Test with specific timestamp: 2025-01-01 00:00:00 UTC
        JSDate date = new JSDate(context, 1735689600000L);

        JSValue result = callBuiltin(DatePrototype::toStringMethod, date);
        assertThat(result).isInstanceOf(JSString.class);

        String string = ((JSString) result).value();

        // V8 format: "EEE MMM dd yyyy HH:mm:ss 'GMT'Z (zzzz)"
        // Should contain:
        // - Day name (Mon, Tue, Wed, etc.)
        assertThat(string).matches("^(Mon|Tue|Wed|Thu|Fri|Sat|Sun) .*");

        // - Month name (Jan, Feb, Mar, etc.)
        assertThat(string).contains("Jan");

        // - Two-digit day (01 not 1)
        assertThat(string).contains(" 01 ");

        // - Four-digit year
        assertThat(string).contains("2025");

        // - "GMT" prefix
        assertThat(string).contains("GMT");

        // - Timezone offset (+xxxx or -xxxx)
        assertThat(string).matches(".*GMT[+-]\\d{4}.*");

        // - Full time zone name in parentheses
        assertThat(string).matches(".*\\([^()]{5,}\\)$");
    }

    @Test
    public void testDateToStringOnNonDate() {
        // Calling toString on non-Date should throw TypeError
        assertThat(callBuiltin(DatePrototype::toStringMethod, "not a date")).isInstanceOf(JSError.class);
        assertThat(context.hasPendingException()).isTrue();

        assertThat(context.getPendingException()).isInstanceOf(JSError.class);
    }

    @Test
    public void testDateToStringPrintsTheFullZoneNameWhateverTheCaller() throws JavetException {
        // Skip on Windows due to timezone format differences
        assumeFalse(isWindows(), "Skipping on Windows - timezone format differences with V8");

        String winter = v8Runtime.getExecutor("new Date(1735689600000).toString()").executeString();
        String summer = v8Runtime.getExecutor("new Date(1750000000000).toString()").executeString();
        // A script without a file name, a script with one, and a call from Java.
        for (String fileName : new String[]{"<eval>", FILE_NAME}) {
            assertThat(context.eval("new Date(1735689600000).toString()", fileName, false).toString())
                    .isEqualTo(winter);
            assertThat(context.eval("(() => new Date(1750000000000).toString())()", fileName, false).toString())
                    .isEqualTo(summer);
            assertThat(context.eval("new Date(1750000000000).toTimeString()", fileName, false).toString())
                    .isEqualTo(summer.substring(16));
        }
        assertThat(context.eval("String(new Date(1735689600000))").toString()).isEqualTo(winter);
        assertStringValue(callBuiltin(DatePrototype::toStringMethod, new JSDate(context, 1735689600000L)), winter);
        assertStringValue(callBuiltin(DatePrototype::toTimeString, new JSDate(context, 1750000000000L)),
                summer.substring(16));
    }

    @Test
    public void testDateToStringPrototypeMethod() {
        // Test via prototype method call
        context.eval("var d = new Date(1735689600000);");
        JSValue result = context.eval("d.toString();");

        assertThat(result).isInstanceOf(JSString.class);
        String string = ((JSString) result).value();

        // Should match V8 format pattern
        assertThat(string).matches("^\\w{3} \\w{3} \\d{2} \\d{4} \\d{2}:\\d{2}:\\d{2} GMT[+-]\\d{4} \\([^()]{5,}\\)$");
    }

    @Test
    public void testDateToStringVsRFC1123() {
        // This test documents the difference between V8 and RFC 1123 formats
        JSDate date = new JSDate(context, 1735689600000L);

        JSValue result = callBuiltin(DatePrototype::toStringMethod, date);
        String v8Format = ((JSString) result).value();

        // V8 format should NOT have a comma after day name
        assertThat(v8Format).doesNotMatch("^\\w{3}, .*");

        // V8 format should have "GMT" before offset
        assertThat(v8Format).contains("GMT");

        // V8 format should have the full time zone name in parentheses at the end
        assertThat(v8Format).matches(".*\\([^()]{5,}\\)$");
    }

    @Test
    public void testDateToStringWithJavet() {
        // Skip on Windows due to timezone format differences
        assumeFalse(isWindows(), "Skipping on Windows - timezone format differences with V8");

        // Compare with Javet (V8) to ensure format matches
        assertStringWithJavet("new Date(1735689600000).toString();");
    }

    @Test
    public void testDateToTimeStringNamesTheZone() {
        // The zone's name follows the offset, as in toString(), for a modern instant and one in the zone's local mean
        // time; compared with V8 in the machine's time zone.
        if (isWindows()) {
            // V8 uses the Windows display language for the zone name. Keep the time, offset and parentheses.
            assertStringWithJavet("new Date(1800, 0, 1).toTimeString().replace(/\\(.+\\)$/, '()')",
                    "new Date(2024, 6, 1, 12).toTimeString().replace(/\\(.+\\)$/, '()')");
        } else {
            assertStringWithJavet("new Date(1800, 0, 1).toTimeString()", "new Date(2024, 6, 1, 12).toTimeString()");
        }
        assertStringWithJavet(
                "String(new Date(2024, 0, 1).toTimeString() === new Date(2024, 0, 1).toString().slice(16))",
                "new Date(NaN).toTimeString()");
    }

    @Test
    public void testExtendedYearAndMillisecondPadding() {
        assertStringWithJavet("new Date('-000001-01-02T03:04:05.006Z').toISOString()",
                "new Date('+010000-01-02T03:04:05.060Z').toUTCString()",
                "new Date('0001-01-02T03:04:05.006Z').toUTCString()");
    }

    @Test
    public void testGetDay() {
        // Test with 2024-01-01 00:00:00 UTC
        JSDate date = new JSDate(context, 1704067200000L);

        var getDay = nativeMethod(DatePrototype.Component.DAY);
        assertThat(getDay.call(date)).isInstanceOfSatisfying(JSNumber.class, jsNumber -> {
            assertThat(jsNumber.value()).isBetween(0.0, 6.0);
        });

        // Edge case: called on non-Date
        assertPendingTypeError(getDay.call("not a date"));
    }

    @Test
    public void testGetHours() {
        // Test with 2024-01-01 00:00:00 UTC
        JSDate date = new JSDate(context, 1704067200000L);

        var getHours = nativeMethod(DatePrototype.Component.HOURS);
        assertThat(getHours.call(date)).isInstanceOfSatisfying(JSNumber.class, jsNumber -> {
            assertThat(jsNumber.value()).isBetween(0.0, 23.0);
        });

        // Edge case: called on non-Date
        assertPendingTypeError(getHours.call("not a date"));
    }

    @Test
    public void testGetTime() {
        // Test with a known timestamp: 2024-01-01 00:00:00 UTC (1704067200000L)
        assertDoubleWithJavet("new Date(1704067200000).getTime();");

        // Edge case: called on non-Date
        assertPendingTypeError(callBuiltin(DatePrototype::getTime, "not a date"));
    }

    @Test
    public void testGetYearWithJavet() {
        assertIntegerWithJavet("new Date(946684800000).getYear();");
        assertPendingTypeError(callFunction(DatePrototype::getYear));
    }

    @Test
    public void testSetYearWithJavet() {
        assertIntegerWithJavet("var d = new Date(0); d.setYear(5); d.getFullYear();");
        assertDoubleWithJavet("var d = new Date(0); d.setYear(NaN);", "var d = new Date(NaN); d.setYear(2020);");
    }

    @Test
    public void testToISOString() {
        // Test with 2024-01-01 00:00:00 UTC
        JSDate date = new JSDate(context, 1704067200000L);

        var toISOString = nativeMethod(DatePrototype::toISOString);
        assertThat(toISOString.call(date)).isInstanceOfSatisfying(JSString.class, jsString -> {
            assertThat(jsString.value()).startsWith("2024-01-01T00:00:00");
        });

        // Edge case: called on non-Date
        assertPendingTypeError(toISOString.call("not a date"));
    }

    @Test
    public void testToJSON() {
        // Test with 2024-01-01 00:00:00 UTC
        JSDate date = context.createJSDate(1704067200000L);

        var toJSON = nativeMethod(DatePrototype::toJSON);
        assertThat(toJSON.call(date)).isInstanceOfSatisfying(JSString.class, jsString -> {
            assertThat(jsString.value()).startsWith("2024-01-01T00:00:00");
        });

        // Edge case: called on non-Date
        assertPendingTypeError(toJSON.call("not a date"));
    }

    @Test
    public void testToJSONCallsTheMethodsOfTheDate() {
        assertStringWithJavet("""
                const date = new Date(0);
                date.toISOString = () => 'own';
                JSON.stringify([date, { date }])""", """
                class Day extends Date { toISOString() { return super.toISOString().slice(0, 10); } }
                JSON.stringify([new Day(0), new Day(0).toJSON()])""", """
                const early = new Date(0);
                early.valueOf = () => NaN;
                const primitive = new Date(0);
                primitive[Symbol.toPrimitive] = () => Infinity;
                JSON.stringify([early, primitive, new Date(NaN), new Date(0)])""", """
                const date = new Date(0);
                date.toISOString = 5;
                try { date.toJSON(); } catch (e) { e.name; }""");
    }

    @Test
    public void testToJSONInvalidDateWithJavet() {
        assertStringWithJavet("String(new Date(NaN).toJSON());");
    }

    @Test
    public void testToPrimitiveAndAliasWithJavet() {
        assertBooleanWithJavet("Date.prototype.toGMTString === Date.prototype.toUTCString;");
        assertStringWithJavet("typeof Date.prototype[Symbol.toPrimitive];",
                isWindows() ? "(new Date(0) + '').replace(/\\(.+\\)$/, '()')" : "new Date(0) + '';");
        assertIntegerWithJavet("+new Date(0);");
    }

    @Test
    public void testToString() {
        JSDate date = new JSDate(context, 1735689600000L);

        var toStringMethod = nativeMethod(DatePrototype::toStringMethod);
        assertThat(toStringMethod.call(date)).isInstanceOfSatisfying(JSString.class, jsString -> {
            assertThat(jsString.value()).isNotEmpty();
        });

        // Edge case: called on non-Date
        assertPendingTypeError(toStringMethod.call("not date"));

        // Skip Javet comparison on Windows due to timezone format differences
        assumeFalse(isWindows(), "Skipping on Windows - timezone format differences with V8");

        assertStringWithJavet("new Date(1735689600000).toString();");
    }

    @Test
    public void testToStringForNonFiniteJavaDates() {
        for (double value : new double[]{Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY, Double.NaN}) {
            assertStringValue(callBuiltin(DatePrototype::toStringMethod, new JSDate(context, value)), "Invalid Date");
        }
    }

    @Test
    public void testUTCGettersSettersWithJavet() {
        assertIntegerWithJavet("new Date(1704067200123).getUTCMinutes();", "new Date(1704067200123).getUTCSeconds();",
                "new Date(1704067200123).getUTCMilliseconds();", "var d = new Date(0); d.setUTCSeconds(61, 250);");
        assertDoubleWithJavet("var d = new Date(NaN); d.setUTCFullYear(2000);");
    }

    @Test
    public void testValueOf() {
        // Test with 2024-01-01 00:00:00 UTC
        assertDoubleWithJavet("new Date(1704067200000).valueOf();");

        // Edge case: called on non-Date
        assertPendingTypeError(callBuiltin(DatePrototype::valueOf, "not a date"));
    }

    private static Stream<Arguments> dateGetters() {
        return Stream.of(Arguments.of("new Date(1704067200000).getDate();", DatePrototype.Component.DATE),
                Arguments.of("new Date(1704067200000).getFullYear();", DatePrototype.Component.FULL_YEAR),
                Arguments.of("new Date(1704067200000).getMilliseconds();", DatePrototype.Component.MILLISECONDS),
                Arguments.of("new Date(1704067200000).getMinutes();", DatePrototype.Component.MINUTES),
                Arguments.of("new Date(1704067200000).getMonth();", DatePrototype.Component.MONTH),
                Arguments.of("new Date(1704067200000).getSeconds();", DatePrototype.Component.SECONDS),
                Arguments.of("new Date(1704067200000).getUTCDate();", DatePrototype.Component.UTC_DATE),
                Arguments.of("new Date(1704067200000).getUTCFullYear();", DatePrototype.Component.UTC_FULL_YEAR),
                Arguments.of("new Date(1704067200000).getUTCHours();", DatePrototype.Component.UTC_HOURS),
                Arguments.of("new Date(1704067200000).getUTCMonth();", DatePrototype.Component.UTC_MONTH));
    }
}
