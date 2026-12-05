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

package com.caoccao.qjs4j.core.realm;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.JSArguments;
import com.caoccao.qjs4j.core.JSArray;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSFunction;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.JSPropertyKey;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Values the engine creates take their prototype from the realm's intrinsics ({@code %Array.prototype%},
 * {@code %TypeError.prototype%}, ...), never from whatever the global binding holds when they are created. Each script
 * replaces one global and checks a value the engine makes afterwards, compared with V8.
 */
public class IntrinsicPrototypeTest extends BaseJavetTest {
    @Test
    public void testArraysTheEngineCreatesKeepArrayPrototype() {
        assertStringWithJavet("""
                var RealArray = Array;
                Array = function FakeArray() {};
                [Object.getPrototypeOf([1, 2, 3]) === RealArray.prototype, typeof [1, 2, 3].push,
                  (function (...rest) { return typeof rest.map; })(1, 2), typeof 'a,b'.split(',').map,
                  typeof Object.keys({ a: 1 }).map, typeof [...'ab'].map, (s => typeof s.map)`a${1}b`,
                  typeof JSON.parse('[1]').map, typeof /a/.exec('a').map, typeof RealArray.from('ab').map,
                  typeof Object.groupBy([1], () => 'k').k.map, typeof [1, 2].slice().map].join()""");
    }

    @Test
    public void testErrorsTheEngineThrowsKeepTheirPrototypes() {
        assertStringWithJavet("""
                var Real = { Error, TypeError, RangeError, SyntaxError, ReferenceError };
                TypeError = function () {}; RangeError = function () {}; SyntaxError = function () {};
                ReferenceError = function () {}; Error = 42;
                var results = [];
                try { null.x; } catch (e) { results.push(e instanceof Real.TypeError, e instanceof Real.Error); }
                try { new Array(-1); } catch (e) { results.push(e instanceof Real.RangeError); }
                try { JSON.parse('{'); } catch (e) { results.push(e instanceof Real.SyntaxError); }
                try { missingVariable; } catch (e) { results.push(e instanceof Real.ReferenceError, e.name); }
                results.join()""");
    }

    @Test
    public void testFunctionsAndObjectsKeepTheirPrototypes() {
        assertStringWithJavet("""
                var RealObject = Object, RealFunction = Function;
                Object = function FakeObject() {};
                Function = function FakeFunction() {};
                [RealObject.getPrototypeOf(function () {}) === RealFunction.prototype, typeof (() => 1).call,
                  (function () { return RealObject.getPrototypeOf(arguments) === RealObject.prototype; })(),
                  RealObject.getPrototypeOf({}) === RealObject.prototype, typeof (function* () {})().next,
                  RealObject.getPrototypeOf(new RealObject()) === RealObject.prototype].join()""");
    }

    @Test
    public void testPrimitiveWrappersKeepTheirPrototypes() {
        assertStringWithJavet("""
                var Real = { String, Number, Boolean, Symbol, BigInt };
                String = function () {}; Number = undefined; Boolean = null; Symbol = 1; BigInt = {};
                ['abc'.toUpperCase(), (5).toFixed(1), true.toString(), Real.Symbol('x').toString(), (5n).toString(),
                  Object.getPrototypeOf(Object('abc')) === Real.String.prototype,
                  Object.getPrototypeOf(Object(5)) === Real.Number.prototype,
                  Object.getPrototypeOf(Object(true)) === Real.Boolean.prototype,
                  Object.getPrototypeOf(Object(5n)) === Real.BigInt.prototype].join()""");
    }

    @Test
    public void testTemporalAndIntlObjectsKeepTheirPrototypes() {
        assertStringWithJavet("""
                var Real = { PlainDate: Temporal.PlainDate, PlainDateTime: Temporal.PlainDateTime, Temporal,
                  NumberFormat: Intl.NumberFormat };
                Temporal.PlainDate = function () {};
                Temporal.PlainDateTime = function () {};
                var date = Real.PlainDate.from('2026-11-29');
                var dateTime = Real.PlainDateTime.from('2026-11-29T10:00');
                function NoPrototype() {}
                NoPrototype.prototype = 1;
                var format = Reflect.construct(Real.NumberFormat, [], NoPrototype);
                Intl.NumberFormat = function () {};
                var format2 = Reflect.construct(Real.NumberFormat, [], NoPrototype);
                [Object.getPrototypeOf(date) === Real.PlainDate.prototype, date.add({ days: 1 }).toString(),
                  Object.getPrototypeOf(date.toPlainDateTime()) === Real.PlainDateTime.prototype,
                  Real.PlainDateTime.from(dateTime).toString(),
                  Object.getPrototypeOf(format) === Real.NumberFormat.prototype,
                  Object.getPrototypeOf(format2) === Real.NumberFormat.prototype].join()""");
    }

    @Test
    public void testTheArgumentsIteratorIsTheIntrinsicValuesFunction() {
        assertStringWithJavet("""
                var values = Array.prototype.values;
                Array.prototype[Symbol.iterator] = function () {};
                Array.prototype.values = function () {};
                var RealSymbol = Symbol;
                Symbol = undefined;
                var args = (function () { return arguments; })(1, 2);
                var strictArgs = (function () { 'use strict'; return arguments; })(3);
                [args[RealSymbol.iterator] === values, strictArgs[RealSymbol.iterator] === values].join()""");
    }

    @Test
    public void testTheRealmTableBeforeInitializationAndAfterClose() {
        // Before the realm is initialized there is nothing to snapshot, so the live global object answers.
        RealmIntrinsics uninitialized = new RealmIntrinsics(context);
        assertThat(uninitialized.getIntrinsicGlobal(JSArray.NAME))
                .isSameAs(context.getGlobalObject().get(JSArray.NAME));
        assertThat(uninitialized.getIntrinsicGlobal("NoSuchGlobal")).isNull();
        assertThat(uninitialized.getArrayPrototypeValues()).isNull();
        // After initialization the snapshot answers, including namespace members.
        assertThat(context.getIntrinsicGlobal("JSON.parse")).isInstanceOf(JSFunction.class);
        assertThat(context.getIntrinsicPrototypeByName("Intl.Collator")).isNotNull();
        assertThat(context.getIntrinsicGlobal("NoSuchGlobal")).isNull();
        // An arguments object made after the realm is released has no @@iterator to take.
        JSContext closed = context.getRuntime().createContext();
        closed.close();
        JSArguments arguments = new JSArguments(closed, JSValue.NO_ARGS, true, null, null);
        assertThat(arguments.hasOwnProperty(JSPropertyKey.SYMBOL_ITERATOR)).isFalse();
    }

    @Test
    public void testTypedArraysBuffersAndCollectionsKeepTheirPrototypes() {
        assertStringWithJavet("""
                var Real = { Uint8Array, Float64Array, ArrayBuffer, Map, Promise, RegExp, Date, Iterator };
                Uint8Array = Float64Array = ArrayBuffer = Map = Promise = RegExp = Date = Iterator = function () {};
                var gp = Object.getPrototypeOf;
                [gp(new Real.Uint8Array(4).subarray(1)) === Real.Uint8Array.prototype,
                  gp(new Real.Float64Array(2).map(x => x)) === Real.Float64Array.prototype,
                  gp(new Real.Uint8Array(2).filter(() => true)) === Real.Uint8Array.prototype,
                  gp(new Real.ArrayBuffer(4).slice(1)) === Real.ArrayBuffer.prototype,
                  gp(new Real.Uint8Array(4).buffer) === Real.ArrayBuffer.prototype,
                  gp(Real.Map.groupBy([1], x => x)) === Real.Map.prototype,
                  gp((async function () {})()) === Real.Promise.prototype, gp(/a/) === Real.RegExp.prototype,
                  typeof new Real.Date(0).getTime, typeof [1].values().map(x => x).next,
                  Real.Iterator.from({ next() { return { done: true }; } }) instanceof Real.Iterator].join()""");
        assertErrorWithJavet("""
                var RealIterator = Iterator;
                Iterator = function () {};
                new RealIterator()""");
    }
}
