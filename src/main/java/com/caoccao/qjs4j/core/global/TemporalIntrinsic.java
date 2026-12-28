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

package com.caoccao.qjs4j.core.global;

import com.caoccao.qjs4j.builtins.temporal.TemporalReceiver;
import com.caoccao.qjs4j.builtins.temporal.duration.TemporalDurationConstructor;
import com.caoccao.qjs4j.builtins.temporal.duration.TemporalDurationProperty;
import com.caoccao.qjs4j.builtins.temporal.duration.TemporalDurationPrototype;
import com.caoccao.qjs4j.builtins.temporal.instant.TemporalInstantConstructor;
import com.caoccao.qjs4j.builtins.temporal.instant.TemporalInstantPrototype;
import com.caoccao.qjs4j.builtins.temporal.plain.*;
import com.caoccao.qjs4j.builtins.temporal.zoned.TemporalZonedDateTimeConstructor;
import com.caoccao.qjs4j.builtins.temporal.zoned.TemporalZonedDateTimePrototype;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSNativeCallback;
import com.caoccao.qjs4j.core.JSNativeFunction;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSTemporalDateValue;
import com.caoccao.qjs4j.core.JSTemporalTimeValue;
import com.caoccao.qjs4j.core.global.BuiltinFunctionList.Method;

import java.util.function.Consumer;

/** The constructor and prototype properties installed for each Temporal type, in observable property order. */
enum TemporalIntrinsic {
    DURATION("Duration", 0, TemporalDurationConstructor::construct, constructor -> {
        constructor.method(Method.FROM, TemporalDurationConstructor::from);
        constructor.method(Method.COMPARE, TemporalDurationConstructor::compare);
    }, prototype -> {
        for (TemporalDurationProperty property : TemporalDurationProperty.COMPONENTS) {
            prototype.getter(property.propertyName(), property);
        }
        prototype.getter("sign", TemporalDurationPrototype::sign);
        prototype.getter("blank", TemporalDurationPrototype::blank);
        prototype.method(Method.WITH, TemporalDurationPrototype::with);
        prototype.method("negated", 0, TemporalDurationPrototype::negated);
        prototype.method("abs", 0, TemporalDurationPrototype::abs);
        prototype.method(Method.ADD, TemporalDurationPrototype::add);
        prototype.method(Method.SUBTRACT, TemporalDurationPrototype::subtract);
        prototype.method(Method.ROUND, TemporalDurationPrototype::round);
        prototype.method("total", 1, TemporalDurationPrototype::total);
        prototype.method("toString", 0, TemporalDurationPrototype::toStringMethod);
        prototype.method("toJSON", 0, TemporalDurationPrototype::toJSON);
        prototype.method(Method.TO_LOCALE_STRING, TemporalDurationPrototype::toLocaleString);
        prototype.method(Method.VALUE_OF, TemporalDurationPrototype::valueOf);
        prototype.order("years", "months", "weeks", "days", "hours", "minutes", "seconds", "milliseconds",
                "microseconds", "nanoseconds", "sign", "blank", "with", "negated", "abs", "add", "subtract", "round",
                "total", "toLocaleString", "toString", "toJSON", "valueOf");
    }),
    INSTANT("Instant", 1, TemporalInstantConstructor::construct, constructor -> {
        constructor.method(Method.FROM, TemporalInstantConstructor::from);
        constructor.method("fromEpochMilliseconds", 1, TemporalInstantConstructor::fromEpochMilliseconds);
        constructor.method("fromEpochNanoseconds", 1, TemporalInstantConstructor::fromEpochNanoseconds);
        constructor.method(Method.COMPARE, TemporalInstantConstructor::compare);
    }, prototype -> {
        prototype.getter("epochMilliseconds", TemporalInstantPrototype::epochMilliseconds);
        prototype.getter("epochNanoseconds", TemporalInstantPrototype::epochNanoseconds);
        prototype.method(Method.ADD, TemporalInstantPrototype::add);
        prototype.method(Method.SUBTRACT, TemporalInstantPrototype::subtract);
        prototype.method(Method.UNTIL, TemporalInstantPrototype::until);
        prototype.method(Method.SINCE, TemporalInstantPrototype::since);
        prototype.method(Method.ROUND, TemporalInstantPrototype::round);
        prototype.method(Method.EQUALS, TemporalInstantPrototype::equals);
        prototype.method("toString", 0, TemporalInstantPrototype::toStringMethod);
        prototype.method("toJSON", 0, TemporalInstantPrototype::toJSON);
        prototype.method(Method.TO_LOCALE_STRING, TemporalInstantPrototype::toLocaleString);
        prototype.method(Method.VALUE_OF, TemporalInstantPrototype::valueOf);
        prototype.method("toZonedDateTimeISO", 1, TemporalInstantPrototype::toZonedDateTimeISO);
        prototype.order("epochMilliseconds", "epochNanoseconds", "add", "subtract", "until", "since", "round", "equals",
                "toLocaleString", "toString", "toJSON", "valueOf", "toZonedDateTimeISO");
    }),
    PLAIN_DATE("PlainDate", 3, TemporalPlainDateConstructor::construct, constructor -> {
        constructor.method(Method.FROM, TemporalPlainDateConstructor::from);
        constructor.method(Method.COMPARE, TemporalPlainDateConstructor::compare);
    }, prototype -> {
        defineDateGetters(prototype, TemporalReceiver.PLAIN_DATE, TemporalDateProperty.values());
        prototype.getter("daysInWeek", TemporalPlainDatePrototype::daysInWeek);
        prototype.method(Method.ADD, TemporalPlainDatePrototype::add);
        prototype.method(Method.EQUALS, TemporalPlainDatePrototype::equals);
        prototype.method(Method.SINCE, TemporalPlainDatePrototype::since);
        prototype.method(Method.SUBTRACT, TemporalPlainDatePrototype::subtract);
        prototype.method("toJSON", 0, TemporalPlainDatePrototype::toJSON);
        prototype.method(Method.TO_LOCALE_STRING, TemporalPlainDatePrototype::toLocaleString);
        prototype.method(Method.TO_PLAIN_DATE_TIME, TemporalPlainDatePrototype::toPlainDateTime);
        prototype.method("toPlainMonthDay", 0, TemporalPlainDatePrototype::toPlainMonthDay);
        prototype.method("toPlainYearMonth", 0, TemporalPlainDatePrototype::toPlainYearMonth);
        prototype.method("toString", 0, TemporalPlainDatePrototype::toStringMethod);
        prototype.method(Method.TO_ZONED_DATE_TIME, TemporalPlainDatePrototype::toZonedDateTime);
        prototype.method(Method.UNTIL, TemporalPlainDatePrototype::until);
        prototype.method(Method.VALUE_OF, TemporalPlainDatePrototype::valueOf);
        prototype.method(Method.WITH, TemporalPlainDatePrototype::with);
        prototype.method(Method.WITH_CALENDAR, TemporalPlainDatePrototype::withCalendar);
        prototype.order("era", "eraYear", "calendarId", "year", "month", "monthCode", "day", "dayOfWeek", "dayOfYear",
                "weekOfYear", "yearOfWeek", "daysInWeek", "daysInMonth", "daysInYear", "monthsInYear", "inLeapYear",
                "toPlainYearMonth", "toPlainMonthDay", "add", "subtract", "with", "withCalendar", "until", "since",
                "equals", "toPlainDateTime", "toZonedDateTime", "toString", "toLocaleString", "toJSON", "valueOf");
    }),
    PLAIN_DATE_TIME("PlainDateTime", 3, TemporalPlainDateTimeConstructor::construct, constructor -> {
        constructor.method(Method.FROM, TemporalPlainDateTimeConstructor::from);
        constructor.method(Method.COMPARE, TemporalPlainDateTimeConstructor::compare);
    }, prototype -> {
        defineDateGetters(prototype, TemporalReceiver.PLAIN_DATE_TIME, TemporalDateProperty.values());
        defineTimeGetters(prototype, TemporalReceiver.PLAIN_DATE_TIME);
        prototype.getter("daysInWeek", TemporalPlainDateTimePrototype::daysInWeek);
        prototype.method(Method.ADD, TemporalPlainDateTimePrototype::add);
        prototype.method(Method.EQUALS, TemporalPlainDateTimePrototype::equals);
        prototype.method(Method.ROUND, TemporalPlainDateTimePrototype::round);
        prototype.method(Method.SINCE, TemporalPlainDateTimePrototype::since);
        prototype.method(Method.SUBTRACT, TemporalPlainDateTimePrototype::subtract);
        prototype.method("toJSON", 0, TemporalPlainDateTimePrototype::toJSON);
        prototype.method(Method.TO_LOCALE_STRING, TemporalPlainDateTimePrototype::toLocaleString);
        prototype.method("toPlainDate", 0, TemporalPlainDateTimePrototype::toPlainDate);
        prototype.method(Method.TO_PLAIN_TIME, TemporalPlainDateTimePrototype::toPlainTime);
        prototype.method("toString", 0, TemporalPlainDateTimePrototype::toStringMethod);
        prototype.method(Method.TO_ZONED_DATE_TIME, TemporalPlainDateTimePrototype::toZonedDateTime);
        prototype.method(Method.UNTIL, TemporalPlainDateTimePrototype::until);
        prototype.method(Method.VALUE_OF, TemporalPlainDateTimePrototype::valueOf);
        prototype.method(Method.WITH, TemporalPlainDateTimePrototype::with);
        prototype.method(Method.WITH_CALENDAR, TemporalPlainDateTimePrototype::withCalendar);
        prototype.method(Method.WITH_PLAIN_TIME, TemporalPlainDateTimePrototype::withPlainTime);
        prototype.order("calendarId", "era", "eraYear", "year", "month", "monthCode", "day", "hour", "minute", "second",
                "millisecond", "microsecond", "nanosecond", "dayOfWeek", "dayOfYear", "weekOfYear", "yearOfWeek",
                "daysInWeek", "daysInMonth", "daysInYear", "monthsInYear", "inLeapYear", "with", "withCalendar",
                "withPlainTime", "add", "subtract", "until", "since", "round", "equals", "toLocaleString", "toJSON",
                "toString", "valueOf", "toZonedDateTime", "toPlainDate", "toPlainTime");
    }),
    PLAIN_MONTH_DAY("PlainMonthDay", 2, TemporalPlainMonthDayConstructor::construct, constructor -> {
        constructor.method(Method.FROM, TemporalPlainMonthDayConstructor::from);
    }, prototype -> {
        defineDateGetters(prototype, TemporalReceiver.PLAIN_MONTH_DAY, TemporalDateProperty.DAY,
                TemporalDateProperty.MONTH_CODE);
        prototype.getter("referenceISOYear", TemporalPlainMonthDayPrototype::referenceISOYear);
        prototype.method(Method.EQUALS, TemporalPlainMonthDayPrototype::equals);
        prototype.method("toJSON", 0, TemporalPlainMonthDayPrototype::toJSON);
        prototype.method(Method.TO_LOCALE_STRING, TemporalPlainMonthDayPrototype::toLocaleString);
        prototype.method("toPlainDate", 1, TemporalPlainMonthDayPrototype::toPlainDate);
        prototype.method("toString", 0, TemporalPlainMonthDayPrototype::toStringMethod);
        prototype.method(Method.VALUE_OF, TemporalPlainMonthDayPrototype::valueOf);
        prototype.method(Method.WITH, TemporalPlainMonthDayPrototype::with);
        prototype.order("calendarId", "monthCode", "day", "with", "equals", "toLocaleString", "toString", "toJSON",
                "valueOf", "toPlainDate");
    }),
    PLAIN_TIME("PlainTime", 0, TemporalPlainTimeConstructor::construct, constructor -> {
        constructor.method(Method.FROM, TemporalPlainTimeConstructor::from);
        constructor.method(Method.COMPARE, TemporalPlainTimeConstructor::compare);
    }, prototype -> {
        defineTimeGetters(prototype, TemporalReceiver.PLAIN_TIME);
        prototype.method(Method.ADD, TemporalPlainTimePrototype::add);
        prototype.method(Method.EQUALS, TemporalPlainTimePrototype::equals);
        prototype.method(Method.ROUND, TemporalPlainTimePrototype::round);
        prototype.method(Method.SINCE, TemporalPlainTimePrototype::since);
        prototype.method(Method.SUBTRACT, TemporalPlainTimePrototype::subtract);
        prototype.method("toJSON", 0, TemporalPlainTimePrototype::toJSON);
        prototype.method(Method.TO_LOCALE_STRING, TemporalPlainTimePrototype::toLocaleString);
        prototype.method("toString", 0, TemporalPlainTimePrototype::toStringMethod);
        prototype.method(Method.UNTIL, TemporalPlainTimePrototype::until);
        prototype.method(Method.VALUE_OF, TemporalPlainTimePrototype::valueOf);
        prototype.method(Method.WITH, TemporalPlainTimePrototype::with);
        prototype.order("hour", "minute", "second", "millisecond", "microsecond", "nanosecond", "add", "subtract",
                "with", "until", "since", "round", "equals", "toLocaleString", "toString", "toJSON", "valueOf");
    }),
    PLAIN_YEAR_MONTH("PlainYearMonth", 2, TemporalPlainYearMonthConstructor::construct, constructor -> {
        constructor.method(Method.FROM, TemporalPlainYearMonthConstructor::from);
        constructor.method(Method.COMPARE, TemporalPlainYearMonthConstructor::compare);
    }, prototype -> {
        defineDateGetters(prototype, TemporalReceiver.PLAIN_YEAR_MONTH, TemporalDateProperty.DAYS_IN_MONTH,
                TemporalDateProperty.DAYS_IN_YEAR, TemporalDateProperty.ERA, TemporalDateProperty.ERA_YEAR,
                TemporalDateProperty.IN_LEAP_YEAR, TemporalDateProperty.MONTH, TemporalDateProperty.MONTH_CODE,
                TemporalDateProperty.MONTHS_IN_YEAR, TemporalDateProperty.YEAR);
        prototype.getter("referenceISODay", TemporalPlainYearMonthPrototype::referenceISODay);
        prototype.method(Method.ADD, TemporalPlainYearMonthPrototype::add);
        prototype.method(Method.EQUALS, TemporalPlainYearMonthPrototype::equals);
        prototype.method(Method.SINCE, TemporalPlainYearMonthPrototype::since);
        prototype.method(Method.SUBTRACT, TemporalPlainYearMonthPrototype::subtract);
        prototype.method("toJSON", 0, TemporalPlainYearMonthPrototype::toJSON);
        prototype.method(Method.TO_LOCALE_STRING, TemporalPlainYearMonthPrototype::toLocaleString);
        prototype.method("toPlainDate", 1, TemporalPlainYearMonthPrototype::toPlainDate);
        prototype.method("toString", 0, TemporalPlainYearMonthPrototype::toStringMethod);
        prototype.method(Method.UNTIL, TemporalPlainYearMonthPrototype::until);
        prototype.method(Method.VALUE_OF, TemporalPlainYearMonthPrototype::valueOf);
        prototype.method(Method.WITH, TemporalPlainYearMonthPrototype::with);
        prototype.order("calendarId", "era", "eraYear", "year", "month", "monthCode", "daysInYear", "daysInMonth",
                "monthsInYear", "inLeapYear", "with", "add", "subtract", "until", "since", "equals", "toLocaleString",
                "toString", "toJSON", "valueOf", "toPlainDate");
    }),
    ZONED_DATE_TIME("ZonedDateTime", 2, TemporalZonedDateTimeConstructor::construct, constructor -> {
        constructor.method(Method.FROM, TemporalZonedDateTimeConstructor::from);
        constructor.method(Method.COMPARE, TemporalZonedDateTimeConstructor::compare);
    }, prototype -> {
        defineDateGetters(prototype, TemporalReceiver.ZONED_DATE_TIME, TemporalDateProperty.values());
        defineTimeGetters(prototype, TemporalReceiver.ZONED_DATE_TIME);
        prototype.getter("calendar", TemporalZonedDateTimePrototype::calendar);
        prototype.getter("daysInWeek", TemporalZonedDateTimePrototype::daysInWeek);
        prototype.getter("epochMilliseconds", TemporalZonedDateTimePrototype::epochMilliseconds);
        prototype.getter("epochNanoseconds", TemporalZonedDateTimePrototype::epochNanoseconds);
        prototype.getter("hoursInDay", TemporalZonedDateTimePrototype::hoursInDay);
        prototype.getter("offset", TemporalZonedDateTimePrototype::offset);
        prototype.getter("offsetNanoseconds", TemporalZonedDateTimePrototype::offsetNanoseconds);
        prototype.getter("timeZoneId", TemporalZonedDateTimePrototype::timeZoneId);
        prototype.method(Method.ADD, TemporalZonedDateTimePrototype::add);
        prototype.method(Method.EQUALS, TemporalZonedDateTimePrototype::equals);
        prototype.method("getTimeZoneTransition", 1, TemporalZonedDateTimePrototype::getTimeZoneTransition);
        prototype.method(Method.ROUND, TemporalZonedDateTimePrototype::round);
        prototype.method(Method.SINCE, TemporalZonedDateTimePrototype::since);
        prototype.method("startOfDay", 0, TemporalZonedDateTimePrototype::startOfDay);
        prototype.method(Method.SUBTRACT, TemporalZonedDateTimePrototype::subtract);
        prototype.method("toInstant", 0, TemporalZonedDateTimePrototype::toInstant);
        prototype.method("toJSON", 0, TemporalZonedDateTimePrototype::toJSON);
        prototype.method(Method.TO_LOCALE_STRING, TemporalZonedDateTimePrototype::toLocaleString);
        prototype.method("toPlainDate", 0, TemporalZonedDateTimePrototype::toPlainDate);
        prototype.method(Method.TO_PLAIN_DATE_TIME, TemporalZonedDateTimePrototype::toPlainDateTime);
        prototype.method(Method.TO_PLAIN_TIME, TemporalZonedDateTimePrototype::toPlainTime);
        prototype.method("toString", 0, TemporalZonedDateTimePrototype::toStringMethod);
        prototype.method(Method.UNTIL, TemporalZonedDateTimePrototype::until);
        prototype.method(Method.VALUE_OF, TemporalZonedDateTimePrototype::valueOf);
        prototype.method(Method.WITH, TemporalZonedDateTimePrototype::with);
        prototype.method(Method.WITH_CALENDAR, TemporalZonedDateTimePrototype::withCalendar);
        prototype.method(Method.WITH_PLAIN_TIME, TemporalZonedDateTimePrototype::withPlainTime);
        prototype.method("withTimeZone", 1, TemporalZonedDateTimePrototype::withTimeZone);
        prototype.order("timeZoneId", "calendarId", "era", "eraYear", "year", "month", "monthCode", "day", "hour",
                "minute", "second", "millisecond", "microsecond", "nanosecond", "epochMilliseconds", "epochNanoseconds",
                "dayOfWeek", "dayOfYear", "weekOfYear", "yearOfWeek", "hoursInDay", "daysInWeek", "daysInMonth",
                "daysInYear", "monthsInYear", "inLeapYear", "offsetNanoseconds", "offset", "with", "withCalendar",
                "withPlainTime", "withTimeZone", "add", "subtract", "until", "since", "round", "equals",
                "toLocaleString", "toString", "toJSON", "valueOf", "startOfDay", "getTimeZoneTransition", "toInstant",
                "toPlainDate", "toPlainTime", "toPlainDateTime");
    });

    private final JSNativeCallback construct;
    private final BuiltinFunctionList constructorMethods;
    private final String constructorName;
    private final int length;
    private final BuiltinFunctionList prototypeFunctions;

    TemporalIntrinsic(String name, int length, JSNativeCallback construct,
            Consumer<BuiltinFunctionList.Builder> constructorMethods,
            Consumer<BuiltinFunctionList.Builder> prototypeFunctions) {
        this.constructorName = name;
        this.length = length;
        this.construct = construct;
        this.constructorMethods = new BuiltinFunctionList(
                constructorMethods.andThen(BuiltinFunctionList.Builder::transparent));
        this.prototypeFunctions = new BuiltinFunctionList(
                prototypeFunctions.andThen(BuiltinFunctionList.Builder::transparent));
    }

    void install(JSObject temporal) {
        JSContext context = temporal.getContext();
        JSObject prototype = context.createJSObject();
        JSNativeFunction constructor = new JSNativeFunction(context, constructorName, length, construct, true, false);
        constructor.markSelfConstructing();
        constructor.markCallerTransparent();
        GlobalObjectInitializer.linkConstructor(constructor, prototype);
        constructorMethods.install(constructor);
        prototypeFunctions.install(prototype);
        GlobalObjectInitializer.defineToStringTag(prototype, "Temporal." + constructorName);
        GlobalObjectInitializer.defineBuiltin(temporal, constructorName, constructor);
    }

    private static <T extends JSObject & JSTemporalDateValue> void defineDateGetters(
            BuiltinFunctionList.Builder getters, TemporalReceiver<T> receiver, TemporalDateProperty... properties) {
        getters.getter("calendarId", (context, self, args) -> TemporalDateProperty.calendarId(context, self, receiver));
        for (TemporalDateProperty property : properties) {
            getters.getter(property.propertyName(), (context, self, args) -> property.read(context, self, receiver));
        }
    }

    private static <T extends JSObject & JSTemporalTimeValue> void defineTimeGetters(
            BuiltinFunctionList.Builder getters, TemporalReceiver<T> receiver) {
        for (TemporalTimeProperty property : TemporalTimeProperty.values()) {
            getters.getter(property.propertyName(), (context, self, args) -> property.read(context, self, receiver));
        }
    }
}
