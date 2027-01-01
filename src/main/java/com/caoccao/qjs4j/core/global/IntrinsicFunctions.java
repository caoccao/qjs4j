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

import com.caoccao.qjs4j.builtins.array.ArrayChange;
import com.caoccao.qjs4j.builtins.array.ArrayConstructor;
import com.caoccao.qjs4j.builtins.array.ArrayPrototype;
import com.caoccao.qjs4j.builtins.array.DenseCopies;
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
import com.caoccao.qjs4j.builtins.object.OwnProperties;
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
import com.caoccao.qjs4j.core.function.NumberFunction;
import com.caoccao.qjs4j.core.global.BuiltinFunctionList.Method;
import com.caoccao.qjs4j.core.intl.IntlCollatorBuiltins;
import com.caoccao.qjs4j.core.intl.IntlDateTimeFormatBuiltins;
import com.caoccao.qjs4j.core.intl.IntlDisplayNamesBuiltins;
import com.caoccao.qjs4j.core.intl.IntlDurationFormatBuiltins;
import com.caoccao.qjs4j.core.intl.IntlListFormatBuiltins;
import com.caoccao.qjs4j.core.intl.IntlLocaleBuiltins;
import com.caoccao.qjs4j.core.intl.IntlNumberFormatBuiltins;
import com.caoccao.qjs4j.core.intl.IntlPluralRulesBuiltins;
import com.caoccao.qjs4j.core.intl.IntlRelativeTimeFormatBuiltins;
import com.caoccao.qjs4j.core.intl.IntlSegmenterBuiltins;
import com.caoccao.qjs4j.core.proxy.JSReflectObject;
import com.caoccao.qjs4j.core.iterator.CollectionType;
import com.caoccao.qjs4j.core.iterator.IteratorKind;
import com.caoccao.qjs4j.vm.loop.BuiltinCode;
import com.caoccao.qjs4j.core.ElementSearch;
import com.caoccao.qjs4j.core.JSNativeCallback;

import java.util.function.Consumer;

/**
 * Ordered native property definitions shared across realms. Symbol aliases are installed separately. The functions that
 * V8 has implemented in C++ are transparent, which decides how errors name what they call.
 */
enum IntrinsicFunctions {
    ARRAY_BUFFER_PROTOTYPE(properties -> {
        properties.getter("byteLength", ArrayBufferPrototype::getByteLength);
        properties.method(Method.SLICE, ArrayBufferPrototype::slice);
        properties.getter("maxByteLength", ArrayBufferPrototype::getMaxByteLength);
        properties.getter("resizable", ArrayBufferPrototype::getResizable);
        properties.method("resize", 1, ArrayBufferPrototype::resize);
        properties.method("transfer", 0, ArrayBufferPrototype::transfer);
        properties.method("transferToFixedLength", 0, ArrayBufferPrototype::transferToFixedLength);
        properties.method("transferToImmutable", 0, ArrayBufferPrototype::transferToImmutable);
        properties.getter("detached", ArrayBufferPrototype::getDetached);
        properties.getter("immutable", ArrayBufferPrototype::getImmutable);
        properties.transparent();
    }),
    ARRAY_CONSTRUCTOR(properties -> {
        properties.method("isArray", 1, new JSNativeCallback.Query(ArrayConstructor::isArray,
                ArrayConstructor::findArray, JSNativeCallback.Contract.PURE));
        properties.method(Method.FROM, ArrayConstructor.FROM);
        properties.method("fromAsync", 1, ArrayConstructor::fromAsync);
        properties.method("of", 0, ArrayConstructor::of);
    }),
    ARRAY_PROTOTYPE(properties -> {
        properties.scanning(Method.AT, ArrayPrototype::at, ArrayPrototype::findElement);
        properties.method("concat", 1, ArrayPrototype::concat);
        properties.method(Method.COPY_WITHIN, ArrayPrototype::copyWithin);
        properties.method(Method.FILL, ArrayChange.FILL);
        properties.traversing(Method.FIND, ArrayPrototype::find, BuiltinCode.Kind.FIND, CollectionType.ARRAY);
        properties.traversing(Method.FIND_INDEX, ArrayPrototype::findIndex, BuiltinCode.Kind.FIND_INDEX,
                CollectionType.ARRAY);
        properties.traversing(Method.FIND_LAST, ArrayPrototype::findLast, BuiltinCode.Kind.FIND_LAST,
                CollectionType.ARRAY);
        properties.traversing(Method.FIND_LAST_INDEX, ArrayPrototype::findLastIndex, BuiltinCode.Kind.FIND_LAST_INDEX,
                CollectionType.ARRAY);
        properties.scanning(Method.LAST_INDEX_OF, ArrayPrototype::lastIndexOf,
                ArrayPrototype.answer(ElementSearch.LAST_INDEX_OF));
        properties.method("pop", 0, ArrayChange.POP);
        properties.method("push", 1, ArrayPrototype.PUSH);
        properties.method(Method.REVERSE, ArrayChange.REVERSE);
        properties.method("shift", 0, ArrayChange.SHIFT);
        properties.method("unshift", 1, ArrayChange.UNSHIFT);
        properties.scanning(Method.SLICE, ArrayPrototype::slice, DenseCopies::slice);
        properties.traversing(Method.SORT, ArrayPrototype::sort, BuiltinCode.Kind.SORT, CollectionType.ARRAY);
        properties.method("splice", 2, ArrayChange.SPLICE);
        properties.scanning(Method.INCLUDES, ArrayPrototype::includes, ArrayPrototype.answer(ElementSearch.INCLUDES));
        properties.scanning(Method.INDEX_OF, ArrayPrototype::indexOf, ArrayPrototype.answer(ElementSearch.INDEX_OF));
        properties.method(Method.JOIN, ArrayPrototype::join);
        properties.iterating("keys", ArrayPrototype::keys, CollectionType.ARRAY, IteratorKind.KEYS);
        properties.iterating("entries", ArrayPrototype::entries, CollectionType.ARRAY, IteratorKind.ENTRIES);
        properties.iterating("values", ArrayPrototype::values, CollectionType.ARRAY, IteratorKind.VALUES);
        properties.traversing(Method.FOR_EACH, ArrayPrototype::forEach, BuiltinCode.Kind.FOR_EACH,
                CollectionType.ARRAY);
        properties.traversing(Method.FILTER, ArrayPrototype::filter, BuiltinCode.Kind.FILTER, CollectionType.ARRAY);
        properties.method("flat", 0, new JSNativeCallback.Query(ArrayPrototype::flat, DenseCopies::flat,
                JSNativeCallback.Contract.TRAVERSING));
        properties.traversing(Method.FLAT_MAP, ArrayPrototype::flatMap, BuiltinCode.Kind.FLAT_MAP,
                CollectionType.ARRAY);
        properties.traversing(Method.MAP, ArrayPrototype::map, BuiltinCode.Kind.MAP, CollectionType.ARRAY);
        properties.traversing(Method.EVERY, ArrayPrototype::every, BuiltinCode.Kind.EVERY, CollectionType.ARRAY);
        properties.traversing(Method.SOME, ArrayPrototype::some, BuiltinCode.Kind.SOME, CollectionType.ARRAY);
        properties.traversing(Method.REDUCE, ArrayPrototype::reduce, BuiltinCode.Kind.REDUCE, CollectionType.ARRAY);
        properties.traversing(Method.REDUCE_RIGHT, ArrayPrototype::reduceRight, BuiltinCode.Kind.REDUCE_RIGHT,
                CollectionType.ARRAY);
        properties.scanning(Method.TO_REVERSED, ArrayPrototype::toReversed, DenseCopies::toReversed);
        properties.traversing(Method.TO_SORTED, ArrayPrototype::toSorted, BuiltinCode.Kind.TO_SORTED,
                CollectionType.ARRAY);
        properties.method("toSpliced", 2, ArrayPrototype::toSpliced);
        properties.scanning("with", 2, ArrayPrototype::with, DenseCopies::with);
        properties.method(Method.TO_LOCALE_STRING, ArrayPrototype::toLocaleString);
        properties.method("toString", 0, ArrayPrototype::toString);
        properties.transparent("concat", "fill", "pop", "push");
    }),
    BIG_INT_PROTOTYPE(properties -> {
        properties.method(Method.TO_LOCALE_STRING, BigIntPrototype::toLocaleString);
        properties.method("toString", 0, BigIntPrototype::toString);
        properties.method(Method.VALUE_OF, BigIntPrototype::valueOf);
        properties.transparent();
    }),
    COLLATOR_PROTOTYPE(properties -> {
        properties.method(Method.RESOLVED_OPTIONS, IntlCollatorBuiltins::resolvedOptions);
        properties.getter("compare", IntlCollatorBuiltins::getCompare);
        properties.transparent();
    }),
    DATA_VIEW_PROTOTYPE(properties -> {
        properties.getter("buffer", DataViewPrototype::getBuffer);
        properties.getter("byteLength", DataViewPrototype::getByteLength);
        properties.getter("byteOffset", DataViewPrototype::getByteOffset);
        properties.method("getInt8", 1, DataViewPrototype.GET_INT8);
        properties.method("setInt8", 2, DataViewPrototype.SET_INT8);
        properties.method("getUint8", 1, DataViewPrototype.GET_UINT8);
        properties.method("setUint8", 2, DataViewPrototype.SET_UINT8);
        properties.method("getInt16", 1, DataViewPrototype.GET_INT16);
        properties.method("setInt16", 2, DataViewPrototype.SET_INT16);
        properties.method("getUint16", 1, DataViewPrototype.GET_UINT16);
        properties.method("setUint16", 2, DataViewPrototype.SET_UINT16);
        properties.method("getInt32", 1, DataViewPrototype.GET_INT32);
        properties.method("setInt32", 2, DataViewPrototype.SET_INT32);
        properties.method("getUint32", 1, DataViewPrototype.GET_UINT32);
        properties.method("setUint32", 2, DataViewPrototype.SET_UINT32);
        properties.method("getFloat16", 1, DataViewPrototype.GET_FLOAT16);
        properties.method("setFloat16", 2, DataViewPrototype.SET_FLOAT16);
        properties.method("getFloat32", 1, DataViewPrototype.GET_FLOAT32);
        properties.method("setFloat32", 2, DataViewPrototype.SET_FLOAT32);
        properties.method("getFloat64", 1, DataViewPrototype.GET_FLOAT64);
        properties.method("setFloat64", 2, DataViewPrototype.SET_FLOAT64);
        properties.method("getBigInt64", 1, DataViewPrototype.GET_BIGINT64);
        properties.method("setBigInt64", 2, DataViewPrototype.SET_BIGINT64);
        properties.method("getBigUint64", 1, DataViewPrototype.GET_BIGUINT64);
        properties.method("setBigUint64", 2, DataViewPrototype.SET_BIGUINT64);
    }),
    DATE_CONSTRUCTOR(properties -> {
        properties.method("now", 0, DateConstructor.NOW);
        properties.method("parse", 1, DateConstructor::parse);
        properties.method("UTC", 7, DateConstructor::UTC);
        properties.transparent();
    }),
    DATE_PROTOTYPE(properties -> {
        properties.pure(JSDate.class, "toString", 0, DatePrototype::toString);
        properties.pure(JSDate.class, "toDateString", 0, DatePrototype::toDateString);
        properties.pure(JSDate.class, "toTimeString", 0, DatePrototype::toTimeString);
        properties.pure(JSDate.class, "toISOString", 0, DatePrototype::toISOString);
        properties.pure(JSDate.class, "toUTCString", 0, DatePrototype::toUTCString);
        properties.alias("toGMTString", "toUTCString");
        properties.method("getDate", 0, DatePrototype.Component.DATE);
        properties.method("setDate", 1, DatePrototype::setDate);
        properties.method("getDay", 0, DatePrototype.Component.DAY);
        properties.method("getFullYear", 0, DatePrototype.Component.FULL_YEAR);
        properties.method("setFullYear", 3, DatePrototype::setFullYear);
        properties.method("getHours", 0, DatePrototype.Component.HOURS);
        properties.method("setHours", 4, DatePrototype::setHours);
        properties.method("getMilliseconds", 0, DatePrototype.Component.MILLISECONDS);
        properties.method("setMilliseconds", 1, DatePrototype::setMilliseconds);
        properties.method("getMinutes", 0, DatePrototype.Component.MINUTES);
        properties.method("setMinutes", 3, DatePrototype::setMinutes);
        properties.method("getMonth", 0, DatePrototype.Component.MONTH);
        properties.method("setMonth", 2, DatePrototype::setMonth);
        properties.method("getSeconds", 0, DatePrototype.Component.SECONDS);
        properties.method("setSeconds", 2, DatePrototype::setSeconds);
        properties.method("getTime", 0, DatePrototype.Component.TIME);
        properties.method("setTime", 1, DatePrototype::setTime);
        properties.method("getTimezoneOffset", 0, DatePrototype.Component.TIMEZONE_OFFSET);
        properties.method("getUTCDate", 0, DatePrototype.Component.UTC_DATE);
        properties.method("setUTCDate", 1, DatePrototype::setUTCDate);
        properties.method("getUTCDay", 0, DatePrototype.Component.UTC_DAY);
        properties.method("getUTCFullYear", 0, DatePrototype.Component.UTC_FULL_YEAR);
        properties.method("setUTCFullYear", 3, DatePrototype::setUTCFullYear);
        properties.method("getUTCHours", 0, DatePrototype.Component.UTC_HOURS);
        properties.method("setUTCHours", 4, DatePrototype::setUTCHours);
        properties.method("getUTCMilliseconds", 0, DatePrototype.Component.UTC_MILLISECONDS);
        properties.method("setUTCMilliseconds", 1, DatePrototype::setUTCMilliseconds);
        properties.method("getUTCMinutes", 0, DatePrototype.Component.UTC_MINUTES);
        properties.method("setUTCMinutes", 3, DatePrototype::setUTCMinutes);
        properties.method("getUTCMonth", 0, DatePrototype.Component.UTC_MONTH);
        properties.method("setUTCMonth", 2, DatePrototype::setUTCMonth);
        properties.method("getUTCSeconds", 0, DatePrototype.Component.UTC_SECONDS);
        properties.method("setUTCSeconds", 2, DatePrototype::setUTCSeconds);
        properties.method(Method.VALUE_OF, DatePrototype.Component.TIME);
        properties.pure(JSDate.class, "getYear", 0, DatePrototype::getYear);
        properties.method("setYear", 1, DatePrototype::setYear);
        properties.method("toJSON", 1, DatePrototype::toJSON);
        properties.method(Method.TO_LOCALE_STRING, DatePrototype::toLocaleString);
        properties.method("toLocaleDateString", 0, DatePrototype::toLocaleDateString);
        properties.method("toLocaleTimeString", 0, DatePrototype::toLocaleTimeString);
        properties.transparent();
    }),
    DATE_TIME_FORMAT_PROTOTYPE(properties -> {
        properties.method(Method.RESOLVED_OPTIONS, IntlDateTimeFormatBuiltins::resolvedOptions);
        properties.method("formatToParts", 1, IntlDateTimeFormatBuiltins::formatToParts);
        properties.getter("format", IntlDateTimeFormatBuiltins::getFormat);
        properties.method(Method.FORMAT_RANGE, IntlDateTimeFormatBuiltins::formatRange);
        properties.method(Method.FORMAT_RANGE_TO_PARTS, IntlDateTimeFormatBuiltins::formatRangeToParts);
        properties.transparent();
    }),
    DISPLAY_NAMES_PROTOTYPE(properties -> {
        properties.method(Method.RESOLVED_OPTIONS, IntlDisplayNamesBuiltins::resolvedOptions);
        properties.method("of", 1, IntlDisplayNamesBuiltins::of);
        properties.transparent();
    }),
    DURATION_FORMAT_PROTOTYPE(properties -> {
        properties.method(Method.RESOLVED_OPTIONS, IntlDurationFormatBuiltins::resolvedOptions);
        properties.method("format", 1, IntlDurationFormatBuiltins::format);
        properties.method("formatToParts", 1, IntlDurationFormatBuiltins::formatToParts);
        properties.transparent();
    }),
    FUNCTION_PROTOTYPE(properties -> {
        properties.method("apply", 2, FunctionPrototype.APPLY);
        properties.method("bind", 1, FunctionPrototype.BIND);
        properties.method("call", 1, FunctionPrototype.CALL);
        properties.method("toString", 0, FunctionPrototype::toString);
        properties.transparent();
    }),
    GENERATOR_PROTOTYPE(properties -> {
        properties.method("next", 1, GeneratorPrototype::next);
        properties.method("return", 1, GeneratorPrototype::return_);
        properties.method("throw", 1, GeneratorPrototype::throw_);
    }),
    GLOBAL_NUMBER_FUNCTIONS(properties -> {
        properties.numeric(Method.IS_FINITE, GlobalFunction::isFinite, NumberFunction.test(Double::isFinite));
        properties.numeric(Method.IS_NA_N, GlobalFunction::isNaN, NumberFunction.test(Double::isNaN));
    }),
    GLOBAL_PARSE_FUNCTIONS(properties -> {
        properties.pure(JSValue.class, "parseFloat", 1, GlobalFunction::parseFloat);
        properties.pure(JSValue.class, "parseInt", 2, GlobalFunction::parseInt);
    }),
    GLOBAL_URI_FUNCTIONS(properties -> {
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
        properties.method(Method.FROM, IteratorPrototype::from);
        properties.method("concat", 0, IteratorPrototype::concat);
        properties.method("zip", 1, IteratorPrototype::zip);
        properties.method("zipKeyed", 1, IteratorPrototype::zipKeyed);
    }),
    ITERATOR_PROTOTYPE(properties -> {
        properties.method(Method.REDUCE, IteratorPrototype::reduce);
        properties.method("toArray", 0, IteratorPrototype::toArray);
        properties.method(Method.FOR_EACH, IteratorPrototype::forEach);
        properties.method(Method.SOME, IteratorPrototype::some);
        properties.method(Method.EVERY, IteratorPrototype::every);
        properties.method(Method.FIND, IteratorPrototype::find);
        properties.method(Method.MAP, IteratorPrototype::map);
        properties.method(Method.FILTER, IteratorPrototype::filter);
        properties.method("take", 1, IteratorPrototype::take);
        properties.method("drop", 1, IteratorPrototype::drop);
        properties.method(Method.FLAT_MAP, IteratorPrototype::flatMap);
        properties.method("join", 1, IteratorPrototype::join);
        properties.method("includes", 1, IteratorPrototype::includes);
    }),
    LIST_FORMAT_PROTOTYPE(properties -> {
        properties.method(Method.RESOLVED_OPTIONS, IntlListFormatBuiltins::resolvedOptions);
        properties.method("format", 1, IntlListFormatBuiltins::format);
        properties.method("formatToParts", 1, IntlListFormatBuiltins::formatToParts);
    }),
    LOCALE_PROTOTYPE(properties -> {
        properties.method("toString", 0, IntlLocaleBuiltins::toString);
        properties.method("maximize", 0, IntlLocaleBuiltins::maximize);
        properties.method("minimize", 0, IntlLocaleBuiltins::minimize);
        properties.getter("language", IntlLocaleBuiltins::getLanguage);
        properties.getter("script", IntlLocaleBuiltins::getScript);
        properties.getter("region", IntlLocaleBuiltins::getRegion);
        properties.getter("variants", IntlLocaleBuiltins::getVariants);
        properties.getter("baseName", IntlLocaleBuiltins::getBaseName);
        properties.getter("calendar", IntlLocaleBuiltins::getCalendar);
        properties.getter("caseFirst", IntlLocaleBuiltins::getCaseFirst);
        properties.getter("collation", IntlLocaleBuiltins::getCollation);
        properties.getter("firstDayOfWeek", IntlLocaleBuiltins::getFirstDayOfWeek);
        properties.getter("hourCycle", IntlLocaleBuiltins::getHourCycle);
        properties.getter("numeric", IntlLocaleBuiltins::getNumeric);
        properties.getter("numberingSystem", IntlLocaleBuiltins::getNumberingSystem);
        properties.method("getCalendars", 0, IntlLocaleBuiltins::getCalendars);
        properties.method("getCollations", 0, IntlLocaleBuiltins::getCollations);
        properties.method("getHourCycles", 0, IntlLocaleBuiltins::getHourCycles);
        properties.method("getNumberingSystems", 0, IntlLocaleBuiltins::getNumberingSystems);
        properties.method("getTimeZones", 0, IntlLocaleBuiltins::getTimeZones);
        properties.method("getTextInfo", 0, IntlLocaleBuiltins::getTextInfo);
        properties.method("getWeekInfo", 0, IntlLocaleBuiltins::getWeekInfo);
        properties.transparent();
    }),
    MAP_PROTOTYPE(properties -> {
        properties.method("get", 1, MapPrototype.GET);
        properties.method("set", 2, MapPrototype.SET);
        properties.method("has", 1, MapPrototype.HAS);
        properties.method(Method.DELETE, MapPrototype::delete);
        properties.method(Method.CLEAR, MapPrototype::clear);
        properties.iterating("entries", MapPrototype::entries, CollectionType.MAP, IteratorKind.ENTRIES);
        properties.traversing(Method.FOR_EACH, MapPrototype::forEach, BuiltinCode.Kind.FOR_EACH, CollectionType.MAP);
        properties.iterating("keys", MapPrototype::keys, CollectionType.MAP, IteratorKind.KEYS);
        properties.getter("size", MapPrototype::getSize);
        properties.iterating("values", MapPrototype::values, CollectionType.MAP, IteratorKind.VALUES);
        properties.method(Method.GET_OR_INSERT, MapPrototype::getOrInsert);
        properties.method(Method.GET_OR_INSERT_COMPUTED, MapPrototype::getOrInsertComputed);
    }),
    MATH(properties -> {
        properties.method("abs", 1, MathObject.Unary.ABS);
        properties.method("acos", 1, MathObject.Unary.ACOS);
        properties.method("acosh", 1, MathObject.Unary.ACOSH);
        properties.method("asin", 1, MathObject.Unary.ASIN);
        properties.method("asinh", 1, MathObject.Unary.ASINH);
        properties.method("atan", 1, MathObject.Unary.ATAN);
        properties.method("atanh", 1, MathObject.Unary.ATANH);
        properties.method("atan2", 2, MathObject.ATAN2);
        properties.method("ceil", 1, MathObject.Unary.CEIL);
        properties.method("cbrt", 1, MathObject.Unary.CBRT);
        properties.method("expm1", 1, MathObject.Unary.EXPM1);
        properties.method("clz32", 1, MathObject.CLZ32);
        properties.method("cos", 1, MathObject.Unary.COS);
        properties.method("cosh", 1, MathObject.Unary.COSH);
        properties.method("exp", 1, MathObject.Unary.EXP);
        properties.method("floor", 1, MathObject.Unary.FLOOR);
        properties.method("f16round", 1, MathObject.Unary.F16ROUND);
        properties.method("fround", 1, MathObject.Unary.FROUND);
        properties.method("hypot", 2, MathObject.HYPOT);
        properties.method("imul", 2, MathObject.IMUL);
        properties.method("log", 1, MathObject.Unary.LOG);
        properties.method("log1p", 1, MathObject.Unary.LOG1P);
        properties.method("log2", 1, MathObject.Unary.LOG2);
        properties.method("log10", 1, MathObject.Unary.LOG10);
        properties.method("max", 2, MathObject.MAX);
        properties.method("min", 2, MathObject.MIN);
        properties.method("pow", 2, MathObject.POW);
        properties.method("random", 0, MathObject.RANDOM);
        properties.method(Method.ROUND, MathObject.Unary.ROUND);
        properties.method("sign", 1, MathObject.Unary.SIGN);
        properties.method("sin", 1, MathObject.Unary.SIN);
        properties.method("sinh", 1, MathObject.Unary.SINH);
        properties.method("sqrt", 1, MathObject.Unary.SQRT);
        properties.method("sumPrecise", 1, MathObject::sumPrecise);
        properties.method("tan", 1, MathObject.Unary.TAN);
        properties.method("tanh", 1, MathObject.Unary.TANH);
        properties.method("trunc", 1, MathObject.Unary.TRUNC);
        properties.transparent("sumPrecise");
    }),
    NUMBER_CONSTRUCTOR(properties -> {
        properties.numeric(Method.IS_FINITE, NumberPrototype::isFinite, NumberFunction.test(Double::isFinite));
        properties.numeric("isInteger", 1, NumberPrototype::isInteger, NumberFunction.test(NumberPrototype::isInteger));
        properties.numeric(Method.IS_NA_N, NumberPrototype::isNaN, NumberFunction.test(Double::isNaN));
        properties.numeric("isSafeInteger", 1, NumberPrototype::isSafeInteger,
                NumberFunction.test(NumberPrototype::isSafeInteger));
    }),
    NUMBER_FORMAT_PROTOTYPE(properties -> {
        properties.method(Method.RESOLVED_OPTIONS, IntlNumberFormatBuiltins::resolvedOptions);
        properties.method("formatToParts", 1, IntlNumberFormatBuiltins::formatToParts);
        properties.getter("format", IntlNumberFormatBuiltins::getFormat);
        properties.method(Method.FORMAT_RANGE, IntlNumberFormatBuiltins::formatRange);
        properties.method(Method.FORMAT_RANGE_TO_PARTS, IntlNumberFormatBuiltins::formatRangeToParts);
        properties.transparent();
    }),
    NUMBER_PROTOTYPE(properties -> {
        properties.pure(JSNumber.class, "toExponential", 1, NumberPrototype::toExponential);
        properties.pure(JSNumber.class, "toFixed", 1, NumberPrototype::toFixed);
        properties.pure(JSNumber.class, "toPrecision", 1, NumberPrototype::toPrecision);
        properties.pure(JSNumber.class, "toString", 1, NumberPrototype::toString);
        properties.method(Method.VALUE_OF, NumberPrototype::valueOf);
        properties.method(Method.TO_LOCALE_STRING, NumberPrototype::toLocaleString);
        properties.transparent("toExponential", "toFixed", "toLocaleString", "toPrecision");
    }),
    OBJECT_CONSTRUCTOR(properties -> {
        properties.method("assign", 2, ObjectConstructor::assign);
        properties.method(Method.GET_OWN_PROPERTY_DESCRIPTOR, ObjectConstructor::getOwnPropertyDescriptor);
        properties.method("getOwnPropertyDescriptors", 1, ObjectConstructor::getOwnPropertyDescriptors);
        properties.method("getOwnPropertyNames", 1, ObjectConstructor::getOwnPropertyNames);
        properties.method("getOwnPropertySymbols", 1, ObjectConstructor::getOwnPropertySymbols);
        properties.method("hasOwn", 2, new JSNativeCallback.Query(ObjectConstructor::hasOwn,
                (context, receiver, arity, first, second) -> ObjectPrototype.findOwnProperty(context, first, second),
                JSNativeCallback.Contract.PURE));
        properties.method("is", 2, ObjectConstructor::is);
        properties.method(Method.PREVENT_EXTENSIONS, ObjectConstructor::preventExtensions);
        properties.method("seal", 1, ObjectConstructor::seal);
        properties.method("create", 2, ObjectConstructor::create);
        properties.method("defineProperties", 2, ObjectConstructor::defineProperties);
        properties.method(Method.DEFINE_PROPERTY, ObjectPrototype::defineProperty);
        properties.method("freeze", 1, ObjectConstructor::freeze);
        properties.method(Method.GET_PROTOTYPE_OF, ObjectConstructor::getPrototypeOf);
        properties.method(Method.SET_PROTOTYPE_OF, ObjectConstructor::setPrototypeOf);
        properties.method(Method.IS_EXTENSIBLE, ObjectConstructor::isExtensible);
        properties.method("isFrozen", 1, ObjectConstructor::isFrozen);
        properties.method("isSealed", 1, ObjectConstructor::isSealed);
        properties.method("keys", 1, OwnProperties.KEYS);
        properties.method("entries", 1, OwnProperties.ENTRIES);
        properties.method("fromEntries", 1, ObjectConstructor::fromEntries);
        properties.method("values", 1, OwnProperties.VALUES);
        properties.method("groupBy", 2, ObjectConstructor::groupBy);
        properties.transparent("defineProperties", "defineProperty", "freeze", "getOwnPropertyDescriptors",
                "getOwnPropertySymbols", "isFrozen", "isSealed", "seal");
    }),
    OBJECT_PROTOTYPE(properties -> {
        properties.method("__defineGetter__", 2, ObjectPrototype::__defineGetter__);
        properties.method("__defineSetter__", 2, ObjectPrototype::__defineSetter__);
        properties.method("hasOwnProperty", 1, new JSNativeCallback.Query(ObjectPrototype::hasOwnProperty,
                (context, receiver, arity, first, second) -> ObjectPrototype.findOwnProperty(context, receiver, first),
                JSNativeCallback.Contract.PURE));
        properties.method("__lookupGetter__", 1, ObjectPrototype::__lookupGetter__);
        properties.method("__lookupSetter__", 1, ObjectPrototype::__lookupSetter__);
        properties.method("isPrototypeOf", 1, ObjectPrototype::isPrototypeOf);
        properties.method("propertyIsEnumerable", 1, ObjectPrototype::propertyIsEnumerable);
        properties.method("toString", 0, ObjectPrototype::toString);
        properties.method(Method.VALUE_OF, ObjectPrototype::valueOf);
        properties.transparent("__defineGetter__", "__defineSetter__", "__lookupGetter__", "__lookupSetter__",
                "propertyIsEnumerable");
    }),
    OBJECT_PROTOTYPE_AFTER_PROTO(properties -> {
        properties.method(Method.TO_LOCALE_STRING, ObjectPrototype::toLocaleString);
    }),
    PLURAL_RULES_PROTOTYPE(properties -> {
        properties.method(Method.RESOLVED_OPTIONS, IntlPluralRulesBuiltins::resolvedOptions);
        properties.method("select", 1, IntlPluralRulesBuiltins::select);
        properties.method("selectRange", 2, IntlPluralRulesBuiltins::selectRange);
        properties.transparent();
    }),
    PROMISE_CONSTRUCTOR(properties -> {
        properties.method("all", 1, PromiseConstructor::all);
        properties.method("allKeyed", 1, PromiseConstructor::allKeyed);
        properties.method("allSettled", 1, PromiseConstructor::allSettled);
        properties.method("allSettledKeyed", 1, PromiseConstructor::allSettledKeyed);
        properties.method("any", 1, PromiseConstructor::any);
        properties.method("race", 1, PromiseConstructor::race);
        properties.method("resolve", 1, PromiseConstructor::resolve);
        properties.method("reject", 1, PromiseConstructor::reject);
        properties.method("withResolvers", 0, PromiseConstructor::withResolvers);
        properties.method("try", 1, PromiseConstructor::try_);
    }),
    PROMISE_PROTOTYPE(properties -> {
        properties.method("then", 2, PromisePrototype.Chaining.THEN);
        properties.method("catch", 1, PromisePrototype.Chaining.CATCH);
        properties.method("finally", 1, PromisePrototype::finally_);
    }),
    REFLECT(properties -> {
        properties.method(Method.DEFINE_PROPERTY, JSReflectObject::defineProperty);
        properties.method("deleteProperty", 2, JSReflectObject::deleteProperty);
        properties.method("apply", 3, JSReflectObject::apply);
        properties.method("construct", 2, JSReflectObject::construct);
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
        properties.method("exec", 1, RegExpPrototype.Search.EXEC);
        properties.getter("dotAll", RegExpPrototype::getDotAll);
        properties.getter("flags", RegExpPrototype::getFlags);
        properties.getter("global", RegExpPrototype::getGlobal);
        properties.getter("hasIndices", RegExpPrototype::getHasIndices);
        properties.getter("ignoreCase", RegExpPrototype::getIgnoreCase);
        properties.getter("multiline", RegExpPrototype::getMultiline);
        properties.getter("source", RegExpPrototype::getSource);
        properties.getter("sticky", RegExpPrototype::getSticky);
        properties.getter("unicode", RegExpPrototype::getUnicode);
        properties.getter("unicodeSets", RegExpPrototype::getUnicodeSets);
        properties.method("compile", 2, RegExpPrototype::compile);
        properties.method("toString", 0, RegExpPrototype::toString);
        properties.method("test", 1, RegExpPrototype.Search.TEST);
        properties.transparent("toString");
    }),
    RELATIVE_TIME_FORMAT_PROTOTYPE(properties -> {
        properties.method(Method.RESOLVED_OPTIONS, IntlRelativeTimeFormatBuiltins::resolvedOptions);
        properties.method("format", 2, IntlRelativeTimeFormatBuiltins::format);
        properties.method("formatToParts", 2, IntlRelativeTimeFormatBuiltins::formatToParts);
        properties.transparent();
    }),
    SEGMENTER_PROTOTYPE(properties -> {
        properties.method(Method.RESOLVED_OPTIONS, IntlSegmenterBuiltins::resolvedOptions);
        properties.method("segment", 1, IntlSegmenterBuiltins::segment);
        properties.transparent();
    }),
    SET_PROTOTYPE(properties -> {
        properties.method("has", 1, SetPrototype.HAS);
        properties.method(Method.ADD, SetPrototype.ADD);
        properties.method(Method.DELETE, SetPrototype::delete);
        properties.method("difference", 1, SetPrototype::difference);
        properties.method(Method.CLEAR, SetPrototype::clear);
        properties.iterating("entries", SetPrototype::entries, CollectionType.SET, IteratorKind.ENTRIES);
        properties.traversing(Method.FOR_EACH, SetPrototype::forEach, BuiltinCode.Kind.FOR_EACH, CollectionType.SET);
        properties.method("intersection", 1, SetPrototype::intersection);
        properties.method("isSubsetOf", 1, SetPrototype::isSubsetOf);
        properties.method("isSupersetOf", 1, SetPrototype::isSupersetOf);
        properties.method("isDisjointFrom", 1, SetPrototype::isDisjointFrom);
        properties.getter("size", SetPrototype::getSize);
        properties.method("symmetricDifference", 1, SetPrototype::symmetricDifference);
        properties.method("union", 1, SetPrototype::union);
        properties.iterating("values", SetPrototype::values, CollectionType.SET, IteratorKind.VALUES);
        properties.alias("keys", "values");
    }),
    SHARED_ARRAY_BUFFER_PROTOTYPE(properties -> {
        properties.getter("byteLength", SharedArrayBufferPrototype::getByteLength);
        properties.method(Method.SLICE, SharedArrayBufferPrototype::slice);
        properties.getter("maxByteLength", SharedArrayBufferPrototype::getMaxByteLength);
        properties.getter("growable", SharedArrayBufferPrototype::getGrowable);
        properties.method("grow", 1, SharedArrayBufferPrototype::grow);
        properties.transparent();
    }),
    STRING_CONSTRUCTOR(properties -> {
        properties.method("fromCharCode", 1, StringConstructor.Conversion.CODE_UNIT);
        properties.method("fromCodePoint", 1, StringConstructor::fromCodePoint);
        properties.method("raw", 1, StringConstructor::raw);
        properties.transparent("fromCodePoint", "raw");
    }),
    STRING_PROTOTYPE(properties -> {
        properties.method("anchor", 1, StringPrototype::anchor);
        properties.method(Method.AT, StringPrototype.CharacterAt.AT);
        properties.method("big", 0, StringPrototype::big);
        properties.method("blink", 0, StringPrototype::blink);
        properties.method("bold", 0, StringPrototype::bold);
        properties.method("charAt", 1, StringPrototype.CharacterAt.CHARACTER);
        properties.method("charCodeAt", 1, StringPrototype.CharacterAt.CODE_UNIT);
        properties.method("codePointAt", 1, StringPrototype.CharacterAt.CODE_POINT);
        properties.method("concat", 1, StringPrototype::concat);
        properties.pure(JSString.class, "endsWith", 1, StringPrototype::endsWith);
        properties.method("fontcolor", 1, StringPrototype::fontcolor);
        properties.method("fontsize", 1, StringPrototype::fontsize);
        properties.method("fixed", 0, StringPrototype::fixed);
        properties.pure(JSString.class, Method.INCLUDES, StringPrototype::includes);
        properties.pure(JSString.class, Method.INDEX_OF, StringPrototype::indexOf);
        properties.pure(JSString.class, "isWellFormed", 0, StringPrototype::isWellFormed);
        properties.method("italics", 0, StringPrototype::italics);
        properties.pure(JSString.class, Method.LAST_INDEX_OF, StringPrototype::lastIndexOf);
        properties.method("link", 1, StringPrototype::link);
        properties.pure(JSString.class, "localeCompare", 1, StringPrototype::localeCompare);
        properties.method("match", 1, StringPrototype.Matching.MATCH);
        properties.method("matchAll", 1, StringPrototype.Matching.MATCH_ALL);
        properties.pure(JSString.class, "normalize", 0, StringPrototype::normalize);
        properties.pure(JSString.class, "padEnd", 1, StringPrototype::padEnd);
        properties.pure(JSString.class, "padStart", 1, StringPrototype::padStart);
        properties.pure(JSString.class, "repeat", 1, StringPrototype::repeat);
        properties.method("replace", 2, StringPrototype.Matching.REPLACE);
        properties.method("replaceAll", 2, StringPrototype.Matching.REPLACE_ALL);
        properties.method("search", 1, StringPrototype.Matching.SEARCH);
        properties.method(Method.SLICE, StringPrototype.Range.SLICE);
        properties.method("small", 0, StringPrototype::small);
        properties.method("split", 2, StringPrototype.Matching.SPLIT);
        properties.method("strike", 0, StringPrototype::strike);
        properties.method("sub", 0, StringPrototype::sub);
        properties.method("substr", 2, StringPrototype.Range.SUBSTR);
        properties.method("substring", 2, StringPrototype.Range.SUBSTRING);
        properties.method("sup", 0, StringPrototype::sup);
        properties.pure(JSString.class, "startsWith", 1, StringPrototype::startsWith);
        properties.method("toString", 0, StringPrototype::toString);
        properties.pure(JSString.class, "toWellFormed", 0, StringPrototype::toWellFormed);
        properties.pure(JSString.class, "trim", 0, StringPrototype::trim);
        properties.pure(JSString.class, "trimStart", 0, StringPrototype::trimStart);
        properties.alias("trimLeft", "trimStart");
        properties.pure(JSString.class, "trimEnd", 0, StringPrototype::trimEnd);
        properties.alias("trimRight", "trimEnd");
        properties.method("toLocaleLowerCase", 0, StringPrototype::toLocaleLowerCase);
        properties.method("toLocaleUpperCase", 0, StringPrototype::toLocaleUpperCase);
        properties.pure(JSString.class, "toLowerCase", 0, StringPrototype::toLowerCase);
        properties.pure(JSString.class, "toUpperCase", 0, StringPrototype::toUpperCase);
        properties.method(Method.VALUE_OF, StringPrototype::valueOf);
        properties.transparent("lastIndexOf", "localeCompare", "toUpperCase", "normalize", "toLocaleUpperCase");
    }),
    TYPED_ARRAY_PROTOTYPE(properties -> {
        properties.getter("buffer", TypedArrayPrototype::getBuffer);
        properties.getter("byteLength", TypedArrayPrototype::getByteLength);
        properties.getter("byteOffset", TypedArrayPrototype::getByteOffset);
        properties.getter("length", TypedArrayPrototype::getLength);
        properties.iterating("entries", TypedArrayPrototype::entries, CollectionType.TYPED_ARRAY, IteratorKind.ENTRIES);
        properties.iterating("keys", TypedArrayPrototype::keys, CollectionType.TYPED_ARRAY, IteratorKind.KEYS);
        properties.iterating("values", TypedArrayPrototype::values, CollectionType.TYPED_ARRAY, IteratorKind.VALUES);
        properties.method(Method.AT, TypedArrayPrototype::at);
        properties.method(Method.COPY_WITHIN, TypedArrayPrototype::copyWithin);
        properties.traversing(Method.EVERY, TypedArrayPrototype::every, BuiltinCode.Kind.EVERY,
                CollectionType.TYPED_ARRAY);
        properties.method(Method.FILL, TypedArrayPrototype::fill);
        properties.method(Method.FILTER, TypedArrayPrototype::filter);
        properties.traversing(Method.FIND, TypedArrayPrototype::find, BuiltinCode.Kind.FIND,
                CollectionType.TYPED_ARRAY);
        properties.traversing(Method.FIND_INDEX, TypedArrayPrototype::findIndex, BuiltinCode.Kind.FIND_INDEX,
                CollectionType.TYPED_ARRAY);
        properties.traversing(Method.FIND_LAST, TypedArrayPrototype::findLast, BuiltinCode.Kind.FIND_LAST,
                CollectionType.TYPED_ARRAY);
        properties.traversing(Method.FIND_LAST_INDEX, TypedArrayPrototype::findLastIndex,
                BuiltinCode.Kind.FIND_LAST_INDEX, CollectionType.TYPED_ARRAY);
        properties.traversing(Method.FOR_EACH, TypedArrayPrototype::forEach, BuiltinCode.Kind.FOR_EACH,
                CollectionType.TYPED_ARRAY);
        properties.method(Method.INCLUDES, TypedArrayPrototype::includes);
        properties.method(Method.INDEX_OF, TypedArrayPrototype::indexOf);
        properties.method(Method.JOIN, TypedArrayPrototype::join);
        properties.method(Method.LAST_INDEX_OF, TypedArrayPrototype::lastIndexOf);
        properties.method(Method.MAP, TypedArrayPrototype::map);
        properties.method(Method.REVERSE, TypedArrayPrototype::reverse);
        properties.traversing(Method.REDUCE, TypedArrayPrototype::reduce, BuiltinCode.Kind.REDUCE,
                CollectionType.TYPED_ARRAY);
        properties.traversing(Method.REDUCE_RIGHT, TypedArrayPrototype::reduceRight, BuiltinCode.Kind.REDUCE_RIGHT,
                CollectionType.TYPED_ARRAY);
        properties.method("set", 1, TypedArrayPrototype::set);
        properties.method(Method.SLICE, TypedArrayPrototype::slice);
        properties.traversing(Method.SOME, TypedArrayPrototype::some, BuiltinCode.Kind.SOME,
                CollectionType.TYPED_ARRAY);
        properties.method(Method.SORT, TypedArrayPrototype::sort);
        properties.method("subarray", 2, TypedArrayPrototype::subarray);
        properties.method(Method.TO_REVERSED, TypedArrayPrototype::toReversed);
        properties.method(Method.TO_SORTED, TypedArrayPrototype::toSorted);
        properties.method("with", 2, TypedArrayPrototype::with);
        properties.method(Method.TO_LOCALE_STRING, TypedArrayPrototype::toLocaleString);
        properties.transparent("copyWithin", "fill", "includes", "indexOf", "lastIndexOf", "reverse");
    }),
    UINT8_ARRAY_PROTOTYPE(properties -> {
        properties.method("toBase64", 0, Uint8ArrayBase64Hex::toBase64);
        properties.method("setFromBase64", 1, Uint8ArrayBase64Hex::setFromBase64);
        properties.method("toHex", 0, Uint8ArrayBase64Hex::toHex);
        properties.method("setFromHex", 1, Uint8ArrayBase64Hex::setFromHex);
        properties.transparent();
    }),
    WEAK_MAP_PROTOTYPE(properties -> {
        properties.method(Method.DELETE, WeakMapPrototype::delete);
        properties.method("get", 1, WeakMapPrototype::get);
        properties.method("set", 2, WeakMapPrototype::set);
        properties.method("has", 1, WeakMapPrototype::has);
        properties.method(Method.GET_OR_INSERT, WeakMapPrototype::getOrInsert);
        properties.method(Method.GET_OR_INSERT_COMPUTED, WeakMapPrototype::getOrInsertComputed);
    }),
    WEAK_SET_PROTOTYPE(properties -> {
        properties.method(Method.DELETE, WeakSetPrototype::delete);
        properties.method("has", 1, WeakSetPrototype::has);
        properties.method(Method.ADD, WeakSetPrototype::add);
    });

    private final BuiltinFunctionList functions;

    IntrinsicFunctions(Consumer<BuiltinFunctionList.Builder> definitions) {
        this.functions = new BuiltinFunctionList(definitions);
    }

    void install(JSObject target) {
        functions.install(target);
    }
}
