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

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.*;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/**
 * Unit tests for Date constructor and Date.prototype methods.
 */
public class DateConstructorTest extends BaseJavetTest {

    private void assertLocalDateField(JSNativeCallback getter, double minimum, double maximum,
            JSValue invalidReceiver) {
        JSDate date = new JSDate(context, 1750000000000L);
        assertThat(callBuiltin(getter, date)).isInstanceOfSatisfying(JSNumber.class,
                number -> assertThat(number.value()).isBetween(minimum, maximum));
        assertPendingTypeError(callBuiltin(getter, invalidReceiver));
    }

    @Test
    public void testDateCalledWithNew() {
        // new Date() creates a Date object
        assertEvalType("new Date()", JSDate.class);

        // Verify it has Date.prototype methods
        assertEvalType("new Date().getTime()", JSNumber.class);
    }

    @Test
    public void testDateCalledWithoutNew() {
        // Date() without new returns a string representing current date/time
        JSValue result = context.eval("Date()");
        assertThat(result).isInstanceOf(JSString.class);

        // The string should contain typical date components
        String dateString = ((JSString) result).value();
        assertThat(dateString).isNotEmpty();
        // RFC 1123 format typically contains day name and month
        assertThat(dateString).matches(".*\\d{4}.*"); // Contains year
    }

    @Test
    public void testDateFunctionVsConstructorBehavior() {
        // Test the key difference: function call vs constructor call

        // Function call: returns string, ignores arguments
        assertStringWithJavet("typeof Date();",
                // Constructor call: returns object
                "typeof new Date();");
    }

    @Test
    public void testDateInstanceMethods() {
        // Skip on Windows due to timezone format differences
        assumeFalse(isWindows(), "Skipping on Windows - timezone format differences with V8");

        // Date instance should have prototype methods
        assertStringWithJavet("var d = new Date(1750000000000); JSON.stringify([d.getTime(),d.toString()]);");
    }

    @Test
    public void testDateIsConstructor() {
        // Date should be recognized as a constructor
        assertBooleanWithJavet("Date.prototype.constructor === Date;");
    }

    @Test
    public void testDateLengthProperty() {
        // Date.length should be 7 (max number of arguments)
        assertIntegerWithJavet("Date.length;");
    }

    @Test
    public void testDatePrototype() {
        // Date.prototype should exist and be an object
        assertEvalType("Date.prototype", JSObject.class);

        // Date.prototype.constructor should be Date
        JSValue constructor = context.eval("Date.prototype.constructor");
        JSValue dateConstructor = context.eval("Date");
        assertThat(constructor).isSameAs(dateConstructor);
    }

    @Test
    public void testDateStaticMethods() {
        // Date.now() should work
        assertStringWithJavet("typeof Date.now;",
                // Date.parse() should work
                "typeof Date.parse;",
                // Date.UTC() should work
                "typeof Date.UTC;");
    }

    @Test
    public void testDateTypeIsFunction() {
        // typeof Date should be "function"
        assertStringWithJavet("typeof Date;");
    }

    @Test
    public void testDateWithArgumentsAsConstructor() {
        // new Date(2025, 0, 1) creates a Date object with specified date
        JSValue result = context.eval("new Date(1750000000000)"); // Specific timestamp
        assertThat(result).isInstanceOf(JSDate.class);

        JSDate date = (JSDate) result;
        assertThat(date.getTimeValue()).isEqualTo(1750000000000L);
    }

    @Test
    public void testDateWithArgumentsAsFunction() {
        // Date(2025, 0, 1) without new still returns current date string (ignores args)
        assertEvalType("Date(2025, 0, 1)", JSString.class);
    }

    @Test
    public void testGetDate() {
        assertLocalDateField(DatePrototype.Component.DATE, 1.0, 31.0, new JSNumber(123));
    }

    @Test
    public void testGetDay() {
        assertLocalDateField(DatePrototype.Component.DAY, 0.0, 6.0, JSNull.INSTANCE);
    }

    @Test
    public void testGetFullYear() {
        // Normal case: 2025-06-15
        JSDate date = new JSDate(context, 1750000000000L); // Approximately 2025-06-15

        var getFullYear = nativeMethod(DatePrototype.Component.FULL_YEAR);
        JSValue result = getFullYear.call(date);
        // We don't assert exact year as it depends on timezone
        assertThat(result).isInstanceOf(JSNumber.class);

        // Edge case: called on non-Date
        assertPendingTypeError(getFullYear.call(new JSObject(context)));
    }

    @Test
    public void testGetHours() {
        assertLocalDateField(DatePrototype.Component.HOURS, 0.0, 23.0, new JSArray(context));
    }

    @Test
    public void testGetMilliseconds() {
        JSDate date = new JSDate(context, 1750000000123L); // 123 milliseconds

        var getMilliseconds = nativeMethod(DatePrototype.Component.MILLISECONDS);
        assertThat(getMilliseconds.call(date)).isInstanceOfSatisfying(JSNumber.class, jsNumber -> {
            assertThat(jsNumber.value()).isBetween(0.0, 999.0);
        });

        // Edge case: called on non-Date
        assertPendingTypeError(getMilliseconds.call(new JSObject(context)));
    }

    @Test
    public void testGetMinutes() {
        assertLocalDateField(DatePrototype.Component.MINUTES, 0.0, 59.0, new JSString("not date"));
    }

    @Test
    public void testGetMonth() {
        assertLocalDateField(DatePrototype.Component.MONTH, 0.0, 11.0, JSUndefined.INSTANCE);
    }

    @Test
    public void testGetSeconds() {
        assertLocalDateField(DatePrototype.Component.SECONDS, 0.0, 59.0, JSBoolean.TRUE);
    }

    @Test
    public void testGetTime() {
        // Normal case
        long timestamp = System.currentTimeMillis();
        JSDate date = new JSDate(context, timestamp);

        var getTime = nativeMethod(DatePrototype.Component.TIME);
        assertNumberValue(getTime.call(date), timestamp);

        // Edge case: called on non-Date
        assertPendingTypeError(getTime.call("not date"));
    }

    @Test
    public void testGetUTCDate() {
        // Known timestamp: 2025-01-01T00:00:00.000Z
        JSDate date = new JSDate(context, 1735689600000L);

        var getUTCDate = nativeMethod(DatePrototype.Component.UTC_DATE);
        assertNumberValue(getUTCDate.call(date), 1.0);

        // Edge case: called on non-Date
        assertPendingTypeError(getUTCDate.call(42));
    }

    @Test
    public void testGetUTCFullYear() {
        // Known timestamp: 2025-01-01T00:00:00.000Z = 1735689600000
        JSDate date = new JSDate(context, 1735689600000L);

        var getUTCFullYear = nativeMethod(DatePrototype.Component.UTC_FULL_YEAR);
        assertNumberValue(getUTCFullYear.call(date), 2025.0);

        // Edge case: called on non-Date
        assertPendingTypeError(getUTCFullYear.call("not date"));
    }

    @Test
    public void testGetUTCHours() {
        // Known timestamp: 2025-01-01T00:00:00.000Z
        JSDate date = new JSDate(context, 1735689600000L);

        var getUTCHours = nativeMethod(DatePrototype.Component.UTC_HOURS);
        assertNumberValue(getUTCHours.call(date), 0.0);

        // Edge case: called on non-Date
        assertPendingTypeError(getUTCHours.call(JSNull.INSTANCE));
    }

    @Test
    public void testGetUTCMonth() {
        // Known timestamp: 2025-01-01T00:00:00.000Z
        JSDate date = new JSDate(context, 1735689600000L);

        var getUTCMonth = nativeMethod(DatePrototype.Component.UTC_MONTH);
        assertNumberValue(getUTCMonth.call(date), 0.0); // January
        // =
        // 0

        // Edge case: called on non-Date
        assertPendingTypeError(getUTCMonth.call(JSUndefined.INSTANCE));
    }

    @Test
    public void testNow() {
        // Normal case
        long before = System.currentTimeMillis();
        JSValue result = callFunction(DateConstructor::now);
        long after = System.currentTimeMillis();

        assertThat(result).isInstanceOfSatisfying(JSNumber.class, jsNumber -> {
            assertThat(jsNumber.value()).isBetween((double) before, (double) after);
        });
    }

    @Test
    public void testParse() {
        // Normal case: ISO 8601 format
        var parse = builtin(DateConstructor::parse);
        assertThat(parse.call("2025-01-01T00:00:00.000Z")).isInstanceOfSatisfying(JSNumber.class, jsNumber -> {
            assertThat(jsNumber.value()).isGreaterThan(0.0);
        });

        // Edge case: no arguments
        assertThat(parse.call()).isInstanceOfSatisfying(JSNumber.class, jsNumber -> {
            assertThat(jsNumber.value()).isNaN();
        });

        // Edge case: invalid date string
        assertThat(parse.call("not a date")).isInstanceOfSatisfying(JSNumber.class, jsNumber -> {
            assertThat(jsNumber.value()).isNaN();
        });
    }

    @Test
    public void testToISOString() {
        // Known timestamp: 2025-01-01T00:00:00.000Z
        JSDate date = new JSDate(context, 1735689600000L);

        var toISOString = nativeMethod(DatePrototype::toISOString);
        assertThat(toISOString.call(date)).isInstanceOfSatisfying(JSString.class, jsString -> {
            String isoString = jsString.value();
            assertThat(isoString).contains("2025-01-01");
            assertThat(isoString).endsWith("Z");
        });

        // Edge case: called on non-Date
        assertPendingTypeError(toISOString.call(new JSArray(context)));
    }

    @Test
    public void testToJSON() {
        // Known timestamp: 2025-01-01T00:00:00.000Z
        JSDate date = context.createJSDate(1735689600000L);

        var toJSON = nativeMethod(DatePrototype::toJSON);
        assertThat(toJSON.call(date)).isInstanceOfSatisfying(JSString.class, jsString -> {
            assertThat(jsString.value()).contains("2025-01-01");
        });

        // Edge case: called on non-Date
        assertPendingTypeError(toJSON.call(JSBoolean.FALSE));
    }

    @Test
    public void testTypeof() {
        assertStringWithJavet("typeof Date;");
        assertIntegerWithJavet("Date.length;");
    }

    @Test
    public void testUTC() {
        // Normal case: Date.UTC(2025, 0, 1, 0, 0, 0)
        var utc = builtin(DateConstructor::UTC);
        JSValue result = utc.call(2025, 0, // January
                1, 0, 0, 0);
        assertThat(result).isInstanceOfSatisfying(JSNumber.class, jsNumber -> {
            assertThat(jsNumber.value()).isGreaterThan(0.0);
        });

        // Edge case: only year
        result = utc.call(2025);
        assertThat(result).isInstanceOf(JSNumber.class);

        // Edge case: year and month
        result = utc.call(2025, 5); // June
        assertThat(result).isInstanceOf(JSNumber.class);

        // Edge case: no arguments (should return NaN)
        result = utc.call();
        assertThat(result).isInstanceOfSatisfying(JSNumber.class, jsNumber -> {
            assertThat(jsNumber.value()).isNaN();
        });

        // Edge case: overflow fields should normalize instead of returning NaN.
        result = utc.call(2025, 12, 32);
        assertThat(result).isInstanceOf(JSNumber.class);
        assertDoubleWithJavet("Date.UTC(2025, 12, 32);");
    }

    @Test
    public void testValueOf() {
        long timestamp = 1735689600000L;
        JSDate date = new JSDate(context, timestamp);

        var valueOf = nativeMethod(DatePrototype.Component.TIME);
        assertNumberValue(valueOf.call(date), timestamp);

        // Edge case: called on non-Date
        assertPendingTypeError(valueOf.call(new JSObject(context)));
    }
}
