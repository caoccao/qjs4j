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

import com.caoccao.qjs4j.builtins.array.ArrayConstructor;
import com.caoccao.qjs4j.builtins.array.ArrayPrototype;
import com.caoccao.qjs4j.builtins.array.TypedArrayPrototype;
import com.caoccao.qjs4j.builtins.array.Uint8ArrayBase64Hex;
import com.caoccao.qjs4j.builtins.buffer.ArrayBufferPrototype;
import com.caoccao.qjs4j.builtins.buffer.DataViewPrototype;
import com.caoccao.qjs4j.builtins.buffer.SharedArrayBufferPrototype;
import com.caoccao.qjs4j.builtins.collection.MapPrototype;
import com.caoccao.qjs4j.builtins.collection.SetPrototype;
import com.caoccao.qjs4j.builtins.collection.WeakMapPrototype;
import com.caoccao.qjs4j.builtins.collection.WeakSetPrototype;
import com.caoccao.qjs4j.builtins.date.DateConstructor;
import com.caoccao.qjs4j.builtins.date.DatePrototype;
import com.caoccao.qjs4j.builtins.iterator.GeneratorPrototype;
import com.caoccao.qjs4j.builtins.iterator.IteratorPrototype;
import com.caoccao.qjs4j.builtins.number.BigIntPrototype;
import com.caoccao.qjs4j.builtins.number.MathObject;
import com.caoccao.qjs4j.builtins.number.NumberPrototype;
import com.caoccao.qjs4j.builtins.object.FunctionPrototype;
import com.caoccao.qjs4j.builtins.object.ObjectConstructor;
import com.caoccao.qjs4j.builtins.object.ObjectPrototype;
import com.caoccao.qjs4j.builtins.promise.PromiseConstructor;
import com.caoccao.qjs4j.builtins.promise.PromisePrototype;
import com.caoccao.qjs4j.builtins.regexp.RegExpPrototype;
import com.caoccao.qjs4j.builtins.text.StringConstructor;
import com.caoccao.qjs4j.builtins.text.StringPrototype;
import com.caoccao.qjs4j.core.JSDate;
import com.caoccao.qjs4j.core.JSGlobalObject.GlobalFunction;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.global.BuiltinFunctionList.Method;
import com.caoccao.qjs4j.core.intl.JSIntlObject;
import com.caoccao.qjs4j.core.proxy.JSReflectObject;

import java.util.function.Consumer;

/**
 * Ordered native property definitions shared across realms. Symbol aliases are installed separately. The functions that
 * V8 has implemented in C++ are transparent, which decides how errors name what they call.
 */
enum IntrinsicFunctions {
    ARRAY_BUFFER_PROTOTYPE(properties -> {
        properties.method("resize", 1, ArrayBufferPrototype::resize);
        properties.method(Method.SLICE, ArrayBufferPrototype::slice);
        properties.method("transfer", 0, ArrayBufferPrototype::transfer);
        properties.method("transferToFixedLength", 0, ArrayBufferPrototype::transferToFixedLength);
        properties.method("transferToImmutable", 0, ArrayBufferPrototype::transferToImmutable);
        properties.getter("byteLength", ArrayBufferPrototype::getByteLength);
        properties.getter("detached", ArrayBufferPrototype::getDetached);
        properties.getter("immutable", ArrayBufferPrototype::getImmutable);
        properties.getter("maxByteLength", ArrayBufferPrototype::getMaxByteLength);
        properties.getter("resizable", ArrayBufferPrototype::getResizable);
        properties.transparent();
    }),
    ARRAY_CONSTRUCTOR(properties -> {
        properties.method(Method.FROM, ArrayConstructor::from);
        properties.method("fromAsync", 1, ArrayConstructor::fromAsync);
        properties.method("isArray", 1, ArrayConstructor::isArray);
        properties.method("of", 0, ArrayConstructor::of);
    }),
    ARRAY_PROTOTYPE(properties -> {
        properties.method(Method.AT, ArrayPrototype::at);
        properties.method("concat", 1, ArrayPrototype::concat);
        properties.method(Method.COPY_WITHIN, ArrayPrototype::copyWithin);
        properties.method("entries", 0, IteratorPrototype::arrayEntries);
        properties.method(Method.EVERY, ArrayPrototype::every);
        properties.method(Method.FILL, ArrayPrototype::fill);
        properties.method(Method.FILTER, ArrayPrototype::filter);
        properties.method(Method.FIND, ArrayPrototype::find);
        properties.method(Method.FIND_INDEX, ArrayPrototype::findIndex);
        properties.method(Method.FIND_LAST, ArrayPrototype::findLast);
        properties.method(Method.FIND_LAST_INDEX, ArrayPrototype::findLastIndex);
        properties.method("flat", 0, ArrayPrototype::flat);
        properties.method(Method.FLAT_MAP, ArrayPrototype::flatMap);
        properties.method(Method.FOR_EACH, ArrayPrototype::forEach);
        properties.method(Method.INCLUDES, ArrayPrototype::includes);
        properties.method(Method.INDEX_OF, ArrayPrototype::indexOf);
        properties.method(Method.JOIN, ArrayPrototype::join);
        properties.method("keys", 0, IteratorPrototype::arrayKeys);
        properties.method(Method.LAST_INDEX_OF, ArrayPrototype::lastIndexOf);
        properties.method(Method.MAP, ArrayPrototype::map);
        properties.method("pop", 0, ArrayPrototype.POP);
        properties.method("push", 1, ArrayPrototype.PUSH);
        properties.method(Method.REDUCE, ArrayPrototype::reduce);
        properties.method(Method.REDUCE_RIGHT, ArrayPrototype::reduceRight);
        properties.method(Method.REVERSE, ArrayPrototype::reverse);
        properties.method("shift", 0, ArrayPrototype::shift);
        properties.method(Method.SLICE, ArrayPrototype::slice);
        properties.method(Method.SOME, ArrayPrototype::some);
        properties.method(Method.SORT, ArrayPrototype::sort);
        properties.method("splice", 2, ArrayPrototype::splice);
        properties.method(Method.TO_LOCALE_STRING, ArrayPrototype::toLocaleString);
        properties.method(Method.TO_REVERSED, ArrayPrototype::toReversed);
        properties.method(Method.TO_SORTED, ArrayPrototype::toSorted);
        properties.method("toSpliced", 2, ArrayPrototype::toSpliced);
        properties.method("toString", 0, ArrayPrototype::toString);
        properties.method("unshift", 1, ArrayPrototype::unshift);
        properties.transparent("concat", "fill", "pop", "push");
    }),
    BIG_INT_PROTOTYPE(properties -> {
        properties.method(Method.TO_LOCALE_STRING, BigIntPrototype::toLocaleString);
        properties.method("toString", 0, BigIntPrototype::toString);
        properties.method(Method.VALUE_OF, BigIntPrototype::valueOf);
        properties.transparent();
    }),
    COLLATOR_PROTOTYPE(properties -> {
        properties.getter("compare", JSIntlObject::collatorCompareGetter);
        properties.method(Method.RESOLVED_OPTIONS, JSIntlObject::collatorResolvedOptions);
        properties.transparent();
    }),
    DATA_VIEW_ACCESSORS(properties -> {
        properties.getter("buffer", DataViewPrototype::getBuffer);
        properties.getter("byteLength", DataViewPrototype::getByteLength);
        properties.getter("byteOffset", DataViewPrototype::getByteOffset);
    }),
    DATA_VIEW_METHODS(properties -> {
        properties.method("getInt8", 1, DataViewPrototype::getInt8);
        properties.method("setInt8", 2, DataViewPrototype::setInt8);
        properties.method("getUint8", 1, DataViewPrototype::getUint8);
        properties.method("setUint8", 2, DataViewPrototype::setUint8);
        properties.method("getInt16", 1, DataViewPrototype::getInt16);
        properties.method("setInt16", 2, DataViewPrototype::setInt16);
        properties.method("getUint16", 1, DataViewPrototype::getUint16);
        properties.method("setUint16", 2, DataViewPrototype::setUint16);
        properties.method("getInt32", 1, DataViewPrototype::getInt32);
        properties.method("setInt32", 2, DataViewPrototype::setInt32);
        properties.method("getUint32", 1, DataViewPrototype::getUint32);
        properties.method("setUint32", 2, DataViewPrototype::setUint32);
        properties.method("getBigInt64", 1, DataViewPrototype::getBigInt64);
        properties.method("setBigInt64", 2, DataViewPrototype::setBigInt64);
        properties.method("getBigUint64", 1, DataViewPrototype::getBigUint64);
        properties.method("setBigUint64", 2, DataViewPrototype::setBigUint64);
        properties.method("getFloat16", 1, DataViewPrototype::getFloat16);
        properties.method("setFloat16", 2, DataViewPrototype::setFloat16);
        properties.method("getFloat32", 1, DataViewPrototype::getFloat32);
        properties.method("setFloat32", 2, DataViewPrototype::setFloat32);
        properties.method("getFloat64", 1, DataViewPrototype::getFloat64);
        properties.method("setFloat64", 2, DataViewPrototype::setFloat64);
    }),
    DATE_CONSTRUCTOR(properties -> {
        properties.method("UTC", 7, DateConstructor::UTC);
        properties.method("now", 0, DateConstructor.NOW);
        properties.method("parse", 1, DateConstructor::parse);
        properties.transparent();
    }),
    DATE_PROTOTYPE(properties -> {
        properties.method("getDate", 0, DatePrototype.Component.DATE);
        properties.method("getDay", 0, DatePrototype.Component.DAY);
        properties.method("getFullYear", 0, DatePrototype.Component.FULL_YEAR);
        properties.method("getHours", 0, DatePrototype.Component.HOURS);
        properties.method("getMilliseconds", 0, DatePrototype.Component.MILLISECONDS);
        properties.method("getMinutes", 0, DatePrototype.Component.MINUTES);
        properties.method("getMonth", 0, DatePrototype.Component.MONTH);
        properties.method("getSeconds", 0, DatePrototype.Component.SECONDS);
        properties.pure(JSDate.class, "getTime", 0, DatePrototype::getTime);
        properties.pure(JSDate.class, "getTimezoneOffset", 0, DatePrototype::getTimezoneOffset);
        properties.method("getUTCDate", 0, DatePrototype.Component.UTC_DATE);
        properties.method("getUTCDay", 0, DatePrototype.Component.UTC_DAY);
        properties.method("getUTCFullYear", 0, DatePrototype.Component.UTC_FULL_YEAR);
        properties.method("getUTCHours", 0, DatePrototype.Component.UTC_HOURS);
        properties.method("getUTCMilliseconds", 0, DatePrototype.Component.UTC_MILLISECONDS);
        properties.method("getUTCMinutes", 0, DatePrototype.Component.UTC_MINUTES);
        properties.method("getUTCMonth", 0, DatePrototype.Component.UTC_MONTH);
        properties.method("getUTCSeconds", 0, DatePrototype.Component.UTC_SECONDS);
        properties.pure(JSDate.class, "getYear", 0, DatePrototype::getYear);
        properties.method("setDate", 1, DatePrototype::setDate);
        properties.method("setFullYear", 3, DatePrototype::setFullYear);
        properties.method("setHours", 4, DatePrototype::setHours);
        properties.method("setMilliseconds", 1, DatePrototype::setMilliseconds);
        properties.method("setMinutes", 3, DatePrototype::setMinutes);
        properties.method("setMonth", 2, DatePrototype::setMonth);
        properties.method("setSeconds", 2, DatePrototype::setSeconds);
        properties.method("setTime", 1, DatePrototype::setTime);
        properties.method("setUTCDate", 1, DatePrototype::setUTCDate);
        properties.method("setUTCFullYear", 3, DatePrototype::setUTCFullYear);
        properties.method("setUTCHours", 4, DatePrototype::setUTCHours);
        properties.method("setUTCMilliseconds", 1, DatePrototype::setUTCMilliseconds);
        properties.method("setUTCMinutes", 3, DatePrototype::setUTCMinutes);
        properties.method("setUTCMonth", 2, DatePrototype::setUTCMonth);
        properties.method("setUTCSeconds", 2, DatePrototype::setUTCSeconds);
        properties.method("setYear", 1, DatePrototype::setYear);
        properties.pure(JSDate.class, "toDateString", 0, DatePrototype::toDateString);
        properties.transparent();
    }),
    DATE_STRING_METHODS(properties -> {
        properties.pure(JSDate.class, "toISOString", 0, DatePrototype::toISOString);
        properties.method("toJSON", 1, DatePrototype::toJSON);
        properties.method("toLocaleDateString", 0, DatePrototype::toLocaleDateString);
        properties.method(Method.TO_LOCALE_STRING, DatePrototype::toLocaleString);
        properties.method("toLocaleTimeString", 0, DatePrototype::toLocaleTimeString);
        properties.pure(JSDate.class, "toString", 0, DatePrototype::toStringMethod);
        properties.pure(JSDate.class, "toTimeString", 0, DatePrototype::toTimeString);
        properties.transparent();
    }),
    DATE_TIME_FORMAT_PROTOTYPE(properties -> {
        properties.getter("format", JSIntlObject::dateTimeFormatFormatGetter);
        properties.method(Method.RESOLVED_OPTIONS, JSIntlObject::dateTimeFormatResolvedOptions);
        properties.method("formatToParts", 1, JSIntlObject::dateTimeFormatFormatToParts);
        properties.method(Method.FORMAT_RANGE, JSIntlObject::dateTimeFormatFormatRange);
        properties.method(Method.FORMAT_RANGE_TO_PARTS, JSIntlObject::dateTimeFormatFormatRangeToParts);
        properties.transparent();
    }),
    DISPLAY_NAMES_PROTOTYPE(properties -> {
        properties.method("of", 1, JSIntlObject::displayNamesOf);
        properties.method(Method.RESOLVED_OPTIONS, JSIntlObject::displayNamesResolvedOptions);
        properties.transparent();
    }),
    DURATION_FORMAT_PROTOTYPE(properties -> {
        properties.method("format", 1, JSIntlObject::durationFormatFormat);
        properties.method("formatToParts", 1, JSIntlObject::durationFormatFormatToParts);
        properties.method(Method.RESOLVED_OPTIONS, JSIntlObject::durationFormatResolvedOptions);
        properties.transparent();
    }),
    FUNCTION_PROTOTYPE(properties -> {
        properties.method("apply", 2, FunctionPrototype::apply);
        properties.method("bind", 1, FunctionPrototype::bind);
        properties.method("call", 1, FunctionPrototype.CALL);
        properties.method("toString", 0, FunctionPrototype::toString_);
        properties.transparent();
    }),
    GENERATOR_PROTOTYPE(properties -> {
        properties.method("next", 1, GeneratorPrototype::next);
        properties.method("return", 1, GeneratorPrototype::returnMethod);
        properties.method("throw", 1, GeneratorPrototype::throwMethod);
    }),
    GLOBAL_OBJECT(properties -> {
        properties.method(Method.IS_FINITE, GlobalFunction::isFinite);
        properties.method(Method.IS_NA_N, GlobalFunction::isNaN);
        properties.pure(JSValue.class, "parseFloat", 1, GlobalFunction::parseFloat);
        properties.pure(JSValue.class, "parseInt", 2, GlobalFunction::parseInt);
        properties.method("decodeURI", 1, GlobalFunction::decodeURI);
        properties.method("decodeURIComponent", 1, GlobalFunction::decodeURIComponent);
        properties.method("encodeURI", 1, GlobalFunction::encodeURI);
        properties.method("encodeURIComponent", 1, GlobalFunction::encodeURIComponent);
        properties.method("escape", 1, GlobalFunction::escape);
        properties.method("unescape", 1, GlobalFunction::unescape);
        properties.transparent("decodeURI", "decodeURIComponent", "encodeURI", "encodeURIComponent", "escape",
                "unescape");
    }),
    ITERATOR_CONSTRUCTOR(properties -> {
        properties.method("concat", 0, IteratorPrototype::concat);
        properties.method(Method.FROM, IteratorPrototype::from);
        properties.method("zip", 1, IteratorPrototype::zip);
        properties.method("zipKeyed", 1, IteratorPrototype::zipKeyed);
    }),
    ITERATOR_PROTOTYPE(properties -> {
        properties.method("drop", 1, IteratorPrototype::drop);
        properties.method(Method.EVERY, IteratorPrototype::every);
        properties.method(Method.FILTER, IteratorPrototype::filter);
        properties.method(Method.FIND, IteratorPrototype::find);
        properties.method(Method.FLAT_MAP, IteratorPrototype::flatMap);
        properties.method(Method.FOR_EACH, IteratorPrototype::forEach);
        properties.method(Method.MAP, IteratorPrototype::map);
        properties.method("next", 0, IteratorPrototype::next);
        properties.method(Method.REDUCE, IteratorPrototype::reduce);
        properties.method(Method.SOME, IteratorPrototype::some);
        properties.method("take", 1, IteratorPrototype::take);
        properties.method("toArray", 0, IteratorPrototype::toArray);
    }),
    LIST_FORMAT_PROTOTYPE(properties -> {
        properties.method("format", 1, JSIntlObject::listFormatFormat);
        properties.method("formatToParts", 1, JSIntlObject::listFormatFormatToParts);
        properties.method(Method.RESOLVED_OPTIONS, JSIntlObject::listFormatResolvedOptions);
    }),
    LOCALE_PROTOTYPE(properties -> {
        properties.method("toString", 0, JSIntlObject::localeToString);
        properties.getter("baseName", JSIntlObject::localeGetBaseName);
        properties.getter("calendar", JSIntlObject::localeGetCalendar);
        properties.getter("caseFirst", JSIntlObject::localeGetCaseFirst);
        properties.getter("collation", JSIntlObject::localeGetCollation);
        properties.getter("hourCycle", JSIntlObject::localeGetHourCycle);
        properties.getter("language", JSIntlObject::localeGetLanguage);
        properties.getter("numberingSystem", JSIntlObject::localeGetNumberingSystem);
        properties.getter("numeric", JSIntlObject::localeGetNumeric);
        properties.getter("script", JSIntlObject::localeGetScript);
        properties.getter("region", JSIntlObject::localeGetRegion);
        properties.getter("variants", JSIntlObject::localeGetVariants);
        properties.getter("firstDayOfWeek", JSIntlObject::localeGetFirstDayOfWeek);
        properties.method("maximize", 0, JSIntlObject::localeMaximize);
        properties.method("minimize", 0, JSIntlObject::localeMinimize);
        properties.method("getCalendars", 0, JSIntlObject::localeGetCalendars);
        properties.method("getCollations", 0, JSIntlObject::localeGetCollations);
        properties.method("getHourCycles", 0, JSIntlObject::localeGetHourCycles);
        properties.method("getNumberingSystems", 0, JSIntlObject::localeGetNumberingSystems);
        properties.method("getTextInfo", 0, JSIntlObject::localeGetTextInfo);
        properties.method("getTimeZones", 0, JSIntlObject::localeGetTimeZones);
        properties.method("getWeekInfo", 0, JSIntlObject::localeGetWeekInfo);
        properties.transparent();
    }),
    MAP_PROTOTYPE(properties -> {
        properties.method(Method.CLEAR, MapPrototype::clear);
        properties.method(Method.DELETE, MapPrototype::delete);
        properties.method(Method.FOR_EACH, MapPrototype::forEach);
        properties.method("get", 1, MapPrototype.GET);
        properties.method(Method.GET_OR_INSERT, MapPrototype::getOrInsert);
        properties.method(Method.GET_OR_INSERT_COMPUTED, MapPrototype::getOrInsertComputed);
        properties.method("has", 1, MapPrototype.HAS);
        properties.method("set", 2, MapPrototype.SET);
    }),
    MATH(properties -> {
        properties.method("abs", 1, MathObject.Unary.ABS);
        properties.method("acos", 1, MathObject.Unary.ACOS);
        properties.method("acosh", 1, MathObject::acosh);
        properties.method("asin", 1, MathObject.Unary.ASIN);
        properties.method("asinh", 1, MathObject::asinh);
        properties.method("atan", 1, MathObject.Unary.ATAN);
        properties.method("atanh", 1, MathObject::atanh);
        properties.method("atan2", 2, MathObject::atan2);
        properties.method("cbrt", 1, MathObject.Unary.CBRT);
        properties.method("ceil", 1, MathObject.Unary.CEIL);
        properties.method("clz32", 1, MathObject::clz32);
        properties.method("cos", 1, MathObject.Unary.COS);
        properties.method("cosh", 1, MathObject.Unary.COSH);
        properties.method("exp", 1, MathObject::exp);
        properties.method("expm1", 1, MathObject.Unary.EXPM1);
        properties.method("f16round", 1, MathObject::f16round);
        properties.method("floor", 1, MathObject.Unary.FLOOR);
        properties.method("fround", 1, MathObject::fround);
        properties.method("hypot", 2, MathObject::hypot);
        properties.method("imul", 2, MathObject::imul);
        properties.method("log", 1, MathObject.Unary.LOG);
        properties.method("log1p", 1, MathObject.Unary.LOG1P);
        properties.method("log10", 1, MathObject.Unary.LOG10);
        properties.method("log2", 1, MathObject::log2);
        properties.method("max", 2, MathObject::max);
        properties.method("min", 2, MathObject::min);
        properties.method("pow", 2, MathObject::pow);
        properties.method("random", 0, MathObject.RANDOM);
        properties.method(Method.ROUND, MathObject::round);
        properties.method("sign", 1, MathObject.Unary.SIGN);
        properties.method("sin", 1, MathObject.Unary.SIN);
        properties.method("sinh", 1, MathObject.Unary.SINH);
        properties.method("sqrt", 1, MathObject.Unary.SQRT);
        properties.method("sumPrecise", 1, MathObject::sumPrecise);
        properties.method("tan", 1, MathObject.Unary.TAN);
        properties.method("tanh", 1, MathObject.Unary.TANH);
        properties.method("trunc", 1, MathObject::trunc);
        properties.transparent("sumPrecise");
    }),
    NUMBER_CONSTRUCTOR(properties -> {
        properties.method(Method.IS_FINITE, NumberPrototype::isFinite);
        properties.method("isInteger", 1, NumberPrototype::isInteger);
        properties.method(Method.IS_NA_N, NumberPrototype::isNaN);
        properties.method("isSafeInteger", 1, NumberPrototype::isSafeInteger);
    }),
    NUMBER_FORMAT_PROTOTYPE(properties -> {
        properties.getter("format", JSIntlObject::numberFormatFormatGetter);
        properties.method(Method.FORMAT_RANGE, JSIntlObject::numberFormatFormatRange);
        properties.method(Method.FORMAT_RANGE_TO_PARTS, JSIntlObject::numberFormatFormatRangeToParts);
        properties.method("formatToParts", 1, JSIntlObject::numberFormatFormatToParts);
        properties.method(Method.RESOLVED_OPTIONS, JSIntlObject::numberFormatResolvedOptions);
        properties.transparent();
    }),
    NUMBER_PROTOTYPE(properties -> {
        properties.pure(JSNumber.class, "toExponential", 1, NumberPrototype::toExponential);
        properties.pure(JSNumber.class, "toFixed", 1, NumberPrototype::toFixed);
        properties.method(Method.TO_LOCALE_STRING, NumberPrototype::toLocaleString);
        properties.pure(JSNumber.class, "toPrecision", 1, NumberPrototype::toPrecision);
        properties.pure(JSNumber.class, "toString", 1, NumberPrototype::toString);
        properties.method(Method.VALUE_OF, NumberPrototype::valueOf);
        properties.transparent("toExponential", "toFixed", "toLocaleString", "toPrecision");
    }),
    OBJECT_CONSTRUCTOR(properties -> {
        properties.method("assign", 2, ObjectConstructor::assign);
        properties.method("create", 2, ObjectConstructor::create);
        properties.method("defineProperties", 2, ObjectConstructor::defineProperties);
        properties.method(Method.DEFINE_PROPERTY, ObjectPrototype::defineProperty);
        properties.method("entries", 1, ObjectConstructor::entries);
        properties.method("freeze", 1, ObjectConstructor::freeze);
        properties.method("fromEntries", 1, ObjectConstructor::fromEntries);
        properties.method(Method.GET_OWN_PROPERTY_DESCRIPTOR, ObjectConstructor::getOwnPropertyDescriptor);
        properties.method("getOwnPropertyDescriptors", 1, ObjectConstructor::getOwnPropertyDescriptors);
        properties.method("getOwnPropertyNames", 1, ObjectConstructor::getOwnPropertyNames);
        properties.method("getOwnPropertySymbols", 1, ObjectConstructor::getOwnPropertySymbols);
        properties.method(Method.GET_PROTOTYPE_OF, ObjectConstructor::getPrototypeOf);
        properties.method("groupBy", 2, ObjectConstructor::groupBy);
        properties.method("hasOwn", 2, ObjectConstructor::hasOwn);
        properties.method("is", 2, ObjectConstructor::is);
        properties.method(Method.IS_EXTENSIBLE, ObjectConstructor::isExtensible);
        properties.method("isFrozen", 1, ObjectConstructor::isFrozen);
        properties.method("isSealed", 1, ObjectConstructor::isSealed);
        properties.method("keys", 1, ObjectConstructor::keys);
        properties.method(Method.PREVENT_EXTENSIONS, ObjectConstructor::preventExtensions);
        properties.method("seal", 1, ObjectConstructor::seal);
        properties.method(Method.SET_PROTOTYPE_OF, ObjectConstructor::setPrototypeOf);
        properties.method("values", 1, ObjectConstructor::values);
        properties.transparent("defineProperties", "defineProperty", "freeze", "getOwnPropertyDescriptors",
                "getOwnPropertySymbols", "isFrozen", "isSealed", "seal");
    }),
    OBJECT_PROTOTYPE(properties -> {
        properties.method("__defineGetter__", 2, ObjectPrototype::__defineGetter__);
        properties.method("__defineSetter__", 2, ObjectPrototype::__defineSetter__);
        properties.method("__lookupGetter__", 1, ObjectPrototype::__lookupGetter__);
        properties.method("__lookupSetter__", 1, ObjectPrototype::__lookupSetter__);
        properties.method("hasOwnProperty", 1, ObjectPrototype::hasOwnProperty);
        properties.method("isPrototypeOf", 1, ObjectPrototype::isPrototypeOf);
        properties.method("propertyIsEnumerable", 1, ObjectPrototype::propertyIsEnumerable);
        properties.method(Method.TO_LOCALE_STRING, ObjectPrototype::toLocaleString);
        properties.method("toString", 0, ObjectPrototype::toString);
        properties.method(Method.VALUE_OF, ObjectPrototype::valueOf);
        properties.transparent("__defineGetter__", "__defineSetter__", "__lookupGetter__", "__lookupSetter__",
                "propertyIsEnumerable");
    }),
    PLURAL_RULES_PROTOTYPE(properties -> {
        properties.method("select", 1, JSIntlObject::pluralRulesSelect);
        properties.method("selectRange", 2, JSIntlObject::pluralRulesSelectRange);
        properties.method(Method.RESOLVED_OPTIONS, JSIntlObject::pluralRulesResolvedOptions);
        properties.transparent();
    }),
    PROMISE_CONSTRUCTOR(properties -> {
        properties.method("all", 1, PromiseConstructor::all);
        properties.method("allKeyed", 1, PromiseConstructor::allKeyed);
        properties.method("allSettled", 1, PromiseConstructor::allSettled);
        properties.method("allSettledKeyed", 1, PromiseConstructor::allSettledKeyed);
        properties.method("any", 1, PromiseConstructor::any);
        properties.method("race", 1, PromiseConstructor::race);
        properties.method("reject", 1, PromiseConstructor::reject);
        properties.method("resolve", 1, PromiseConstructor::resolve);
        properties.method("try", 1, PromiseConstructor::tryMethod);
        properties.method("withResolvers", 0, PromiseConstructor::withResolvers);
    }),
    PROMISE_PROTOTYPE(properties -> {
        properties.method("catch", 1, PromisePrototype::catchMethod);
        properties.method("finally", 1, PromisePrototype::finallyMethod);
        properties.method("then", 2, PromisePrototype::then);
    }),
    REFLECT(properties -> {
        properties.method("apply", 3, JSReflectObject::apply);
        properties.method("construct", 2, JSReflectObject::construct);
        properties.method(Method.DEFINE_PROPERTY, JSReflectObject::defineProperty);
        properties.method("deleteProperty", 2, JSReflectObject::deleteProperty);
        properties.method("get", 2, JSReflectObject::get);
        properties.method(Method.GET_OWN_PROPERTY_DESCRIPTOR, JSReflectObject::getOwnPropertyDescriptor);
        properties.method(Method.GET_PROTOTYPE_OF, JSReflectObject::getPrototypeOf);
        properties.method("has", 2, JSReflectObject::has);
        properties.method(Method.IS_EXTENSIBLE, JSReflectObject::isExtensible);
        properties.method("ownKeys", 1, JSReflectObject::ownKeys);
        properties.method(Method.PREVENT_EXTENSIONS, JSReflectObject::preventExtensions);
        properties.method("set", 3, JSReflectObject::set);
        properties.method(Method.SET_PROTOTYPE_OF, JSReflectObject::setPrototypeOf);
        properties.transparent("apply", "construct", "defineProperty", "ownKeys", "set");
    }),
    REGEXP_PROTOTYPE(properties -> {
        properties.getter("dotAll", RegExpPrototype::getDotAllAccessor);
        properties.getter("flags", RegExpPrototype::getFlagsAccessor);
        properties.getter("global", RegExpPrototype::getGlobalAccessor);
        properties.getter("hasIndices", RegExpPrototype::getHasIndicesAccessor);
        properties.getter("ignoreCase", RegExpPrototype::getIgnoreCaseAccessor);
        properties.getter("multiline", RegExpPrototype::getMultilineAccessor);
        properties.getter("source", RegExpPrototype::getSourceAccessor);
        properties.getter("sticky", RegExpPrototype::getStickyAccessor);
        properties.getter("unicode", RegExpPrototype::getUnicodeAccessor);
        properties.getter("unicodeSets", RegExpPrototype::getUnicodeSetsAccessor);
    }),
    RELATIVE_TIME_FORMAT_PROTOTYPE(properties -> {
        properties.method("format", 2, JSIntlObject::relativeTimeFormatFormat);
        properties.method("formatToParts", 2, JSIntlObject::relativeTimeFormatFormatToParts);
        properties.method(Method.RESOLVED_OPTIONS, JSIntlObject::relativeTimeFormatResolvedOptions);
        properties.transparent();
    }),
    SEGMENTER_PROTOTYPE(properties -> {
        properties.method("segment", 1, JSIntlObject::segmenterSegment);
        properties.method(Method.RESOLVED_OPTIONS, JSIntlObject::segmenterResolvedOptions);
        properties.transparent();
    }),
    SET_PROTOTYPE(properties -> {
        properties.method(Method.ADD, SetPrototype.ADD);
        properties.method(Method.CLEAR, SetPrototype::clear);
        properties.method(Method.DELETE, SetPrototype::delete);
        properties.method("difference", 1, SetPrototype::difference);
        properties.method("entries", 0, SetPrototype::entries);
        properties.method(Method.FOR_EACH, SetPrototype::forEach);
        properties.method("has", 1, SetPrototype.HAS);
        properties.method("intersection", 1, SetPrototype::intersection);
        properties.method("isDisjointFrom", 1, SetPrototype::isDisjointFrom);
        properties.method("isSubsetOf", 1, SetPrototype::isSubsetOf);
        properties.method("isSupersetOf", 1, SetPrototype::isSupersetOf);
        properties.method("symmetricDifference", 1, SetPrototype::symmetricDifference);
        properties.method("union", 1, SetPrototype::union);
    }),
    SHARED_ARRAY_BUFFER_PROTOTYPE(properties -> {
        properties.method("grow", 1, SharedArrayBufferPrototype::grow);
        properties.method(Method.SLICE, SharedArrayBufferPrototype::slice);
        properties.getter("byteLength", SharedArrayBufferPrototype::getByteLength);
        properties.getter("growable", SharedArrayBufferPrototype::getGrowable);
        properties.getter("maxByteLength", SharedArrayBufferPrototype::getMaxByteLength);
        properties.transparent();
    }),
    STRING_CONSTRUCTOR(properties -> {
        properties.method("fromCharCode", 1, StringConstructor.Conversion.CODE_UNIT);
        properties.method("fromCodePoint", 1, StringConstructor::fromCodePoint);
        properties.method("raw", 1, StringConstructor::raw);
        properties.transparent("fromCodePoint", "raw");
    }),
    STRING_PROTOTYPE(properties -> {
        properties.method(Method.AT, StringPrototype.CharacterAt.AT);
        properties.method("charAt", 1, StringPrototype.CharacterAt.CHARACTER);
        properties.method("charCodeAt", 1, StringPrototype.CharacterAt.CODE_UNIT);
        properties.method("codePointAt", 1, StringPrototype.CharacterAt.CODE_POINT);
        properties.method("concat", 1, StringPrototype::concat);
        properties.pure(JSString.class, "endsWith", 1, StringPrototype::endsWith);
        properties.pure(JSString.class, Method.INCLUDES, StringPrototype::includes);
        properties.pure(JSString.class, Method.INDEX_OF, StringPrototype::indexOf);
        properties.pure(JSString.class, Method.LAST_INDEX_OF, StringPrototype::lastIndexOf);
        properties.method("localeCompare", 1, StringPrototype::localeCompare);
        properties.method("match", 1, StringPrototype::match);
        properties.method("matchAll", 1, StringPrototype::matchAll);
        properties.pure(JSString.class, "padEnd", 1, StringPrototype::padEnd);
        properties.pure(JSString.class, "padStart", 1, StringPrototype::padStart);
        properties.pure(JSString.class, "repeat", 1, StringPrototype::repeat);
        properties.pure(JSString.class, "replace", 2, StringPrototype::replace);
        properties.pure(JSString.class, "replaceAll", 2, StringPrototype::replaceAll);
        properties.method("search", 1, StringPrototype::search);
        properties.method(Method.SLICE, StringPrototype.Range.SLICE);
        properties.method("split", 2, StringPrototype::split);
        properties.pure(JSString.class, "startsWith", 1, StringPrototype::startsWith);
        properties.method("substr", 2, StringPrototype.Range.SUBSTR);
        properties.method("substring", 2, StringPrototype.Range.SUBSTRING);
        properties.pure(JSString.class, "toLowerCase", 0, StringPrototype::toLowerCase);
        properties.method("toString", 0, StringPrototype::toString_);
        properties.pure(JSString.class, "toUpperCase", 0, StringPrototype::toUpperCase);
        properties.pure(JSString.class, "trim", 0, StringPrototype::trim);
        properties.transparent("lastIndexOf", "localeCompare", "toUpperCase");
    }),
    STRING_PROTOTYPE_AFTER_TRIM(properties -> {
        properties.method(Method.VALUE_OF, StringPrototype::valueOf);

    // Legacy HTML methods from Annex B.
        properties.method("anchor", 1, StringPrototype::anchor);
        properties.method("big", 0, StringPrototype::big);
        properties.method("blink", 0, StringPrototype::blink);
        properties.method("bold", 0, StringPrototype::bold);
        properties.method("fixed", 0, StringPrototype::fixed);
        properties.method("fontcolor", 1, StringPrototype::fontcolor);
        properties.method("fontsize", 1, StringPrototype::fontsize);
        properties.method("italics", 0, StringPrototype::italics);
        properties.method("link", 1, StringPrototype::link);
        properties.method("small", 0, StringPrototype::small);
        properties.method("strike", 0, StringPrototype::strike);
        properties.method("sub", 0, StringPrototype::sub);
        properties.method("sup", 0, StringPrototype::sup);
        properties.pure(JSString.class, "isWellFormed", 0, StringPrototype::isWellFormed);
        properties.pure(JSString.class, "normalize", 0, StringPrototype::normalize);
        properties.method("toLocaleLowerCase", 0, StringPrototype::toLocaleLowerCase);
        properties.method("toLocaleUpperCase", 0, StringPrototype::toLocaleUpperCase);
        properties.pure(JSString.class, "toWellFormed", 0, StringPrototype::toWellFormed);
        properties.transparent("normalize", "toLocaleUpperCase");
    }),
    TYPED_ARRAY_ACCESSORS(properties -> {
        properties.getter("buffer", TypedArrayPrototype::getBuffer);
        properties.getter("byteLength", TypedArrayPrototype::getByteLength);
        properties.getter("byteOffset", TypedArrayPrototype::getByteOffset);
        properties.getter("length", TypedArrayPrototype::getLength);
    }),
    TYPED_ARRAY_PROTOTYPE(properties -> {
        properties.method(Method.AT, TypedArrayPrototype::at);
        properties.method(Method.COPY_WITHIN, TypedArrayPrototype::copyWithin);
        properties.method("entries", 0, TypedArrayPrototype::entries);
        properties.method(Method.EVERY, TypedArrayPrototype::every);
        properties.method(Method.FILL, TypedArrayPrototype::fill);
        properties.method(Method.FILTER, TypedArrayPrototype::filter);
        properties.method(Method.FIND, TypedArrayPrototype::find);
        properties.method(Method.FIND_INDEX, TypedArrayPrototype::findIndex);
        properties.method(Method.FIND_LAST, TypedArrayPrototype::findLast);
        properties.method(Method.FIND_LAST_INDEX, TypedArrayPrototype::findLastIndex);
        properties.method(Method.FOR_EACH, TypedArrayPrototype::forEach);
        properties.method(Method.INCLUDES, TypedArrayPrototype::includes);
        properties.method(Method.INDEX_OF, TypedArrayPrototype::indexOf);
        properties.method(Method.JOIN, TypedArrayPrototype::join);
        properties.method("keys", 0, TypedArrayPrototype::keys);
        properties.method(Method.LAST_INDEX_OF, TypedArrayPrototype::lastIndexOf);
        properties.method(Method.MAP, TypedArrayPrototype::map);
        properties.method(Method.REDUCE, TypedArrayPrototype::reduce);
        properties.method(Method.REDUCE_RIGHT, TypedArrayPrototype::reduceRight);
        properties.method(Method.REVERSE, TypedArrayPrototype::reverse);
        properties.method("set", 1, TypedArrayPrototype::set);
        properties.method(Method.SLICE, TypedArrayPrototype::slice);
        properties.method(Method.SOME, TypedArrayPrototype::some);
        properties.method(Method.SORT, TypedArrayPrototype::sort);
        properties.method("subarray", 2, TypedArrayPrototype::subarray);
        properties.method(Method.TO_LOCALE_STRING, TypedArrayPrototype::toLocaleString);
        properties.method(Method.TO_REVERSED, TypedArrayPrototype::toReversed);
        properties.method(Method.TO_SORTED, TypedArrayPrototype::toSorted);
        properties.transparent("copyWithin", "fill", "includes", "indexOf", "lastIndexOf", "reverse");
    }),
    UINT8_ARRAY_PROTOTYPE(properties -> {
        properties.method("toBase64", 0, Uint8ArrayBase64Hex::toBase64);
        properties.method("toHex", 0, Uint8ArrayBase64Hex::toHex);
        properties.method("setFromBase64", 1, Uint8ArrayBase64Hex::setFromBase64);
        properties.method("setFromHex", 1, Uint8ArrayBase64Hex::setFromHex);
        properties.transparent();
    }),
    WEAK_MAP_PROTOTYPE(properties -> {
        properties.method("set", 2, WeakMapPrototype::set);
        properties.method("get", 1, WeakMapPrototype::get);
        properties.method(Method.GET_OR_INSERT, WeakMapPrototype::getOrInsert);
        properties.method(Method.GET_OR_INSERT_COMPUTED, WeakMapPrototype::getOrInsertComputed);
        properties.method("has", 1, WeakMapPrototype::has);
        properties.method(Method.DELETE, WeakMapPrototype::delete);
    }),
    WEAK_SET_PROTOTYPE(properties -> {
        properties.method(Method.ADD, WeakSetPrototype::add);
        properties.method("has", 1, WeakSetPrototype::has);
        properties.method(Method.DELETE, WeakSetPrototype::delete);
    });

    private final BuiltinFunctionList functions;

    IntrinsicFunctions(Consumer<BuiltinFunctionList.Builder> definitions) {
        this.functions = new BuiltinFunctionList(definitions);
    }

    void install(JSObject target) {
        functions.install(target);
    }
}
