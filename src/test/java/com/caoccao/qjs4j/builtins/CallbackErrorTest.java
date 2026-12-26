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
package com.caoccao.qjs4j.builtins;

import com.caoccao.qjs4j.BaseJavetTest;

import org.junit.jupiter.api.Test;

/** The errors of built-ins for an argument, a receiver or a species that they cannot call or construct. */
public class CallbackErrorTest extends BaseJavetTest {
    @Test
    public void testCallbacks() {
        assertStringWithJavet(
                """
                        const calls = [
                            ...['every', 'some', 'filter', 'find', 'findIndex', 'findLast', 'findLastIndex', 'forEach', 'map', 'reduce', 'reduceRight', 'flatMap', 'sort', 'toSorted']
                                .flatMap(name => [value => [1, 2][name](value), value => new Uint8Array(2)[name]?.(value).length]),
                            value => new Map([[1, 1]]).forEach(value), value => new Set([1]).forEach(value), value => Object.groupBy([1], value),
                            value => Map.groupBy([1], value), value => new Map().getOrInsertComputed(1, value),
                            value => new WeakMap().getOrInsertComputed({}, value), value => Array.from([1], value), value => Uint8Array.from([1], value),
                            value => Reflect.apply(value, null, []), value => Function.prototype.call.call(value),
                            value => Function.prototype.apply.call(value), value => new FinalizationRegistry(value), value => new Promise(value)];
                        [{}, [], 1, 'text', null, true, Symbol('value'), 1n, new Proxy({}, {})].flatMap(value => calls.map(call => {
                            try { return String(call(value)); } catch (e) { return `${e.name}: ${e.message}`; }
                        })).join('\\n')""");
    }

    @Test
    public void testLengthThatCannotBeSet() {
        assertStringWithJavet(
                """
                        const targets = [
                            () => Object.freeze({ length: 0 }), () => Object.freeze([]), () => ({ get length() { return 0; } }), () => new Uint8Array(1),
                            () => new Proxy({}, { set: () => false }), () => ({ set length(value) { throw new Error(`length ${value}`); } }), () => ({})];
                        const uses = [array => array.concat(), array => array.slice(), array => array.splice(0), array => array.filter(x => false)];
                        const messages = [];
                        for (const create of targets) {
                            for (const use of uses) {
                                const array = [];
                                array.constructor = { [Symbol.species]: function() { return create(); } };
                                try { messages.push(String(use(array).length)); } catch (e) { messages.push(`${e.name}: ${e.message}`); }
                            }
                            try { messages.push(String(Array.of.call(function() { return create(); }).length)); } catch (e) { messages.push(e.message); }
                        }
                        messages.join('\\n')""");
    }

    @Test
    public void testMethodsThatAreNotCallable() {
        assertStringWithJavet(
                """
                        const calls = [
                            value => [{ toLocaleString: value }].toLocaleString(), value => Object.prototype.toLocaleString.call({ toString: value }),
                            value => Date.prototype.toJSON.call({ toISOString: value }), value => 'a'.replace({ [Symbol.replace]: value }, ''),
                            value => 'a'.split({ [Symbol.split]: value }), value => 'a'.matchAll({ [Symbol.matchAll]: value }),
                            value => Promise.prototype.catch.call({ then: value }), value => Promise.prototype.finally.call({ then: value }),
                            value => new Set([1]).union({ size: 1, has: value, keys: value }), value => new Set([1]).union({ size: 1, has() { }, keys: value }),
                            value => new Set([1]).union({ size: 1, has() { }, keys: () => ({ next: value }) })];
                        [{}, 1, 'text'].flatMap(value => calls.map(call => {
                            try { return String(call(value)); } catch (e) { return `${e.name}: ${e.message}`; }
                        })).join('\\n')""");
    }

    @Test
    public void testPromiseConstructors() {
        assertStringWithJavet(
                """
                        const calls = [
                            value => Promise.resolve.call(value), value => Promise.reject.call(value), value => Promise.try.call(value, () => 1),
                            value => Promise.withResolvers.call(value), value => Promise.all.call(value, []), value => Promise.race.call(value, []),
                            value => Promise.any.call(value, []), value => Promise.allSettled.call(value, [])];
                        [
                            undefined, 1, 'text', {}, () => 1, function() { }, function(executor) { executor(1, 2); }, function(executor) { executor(() => 1, 2); },
                            function(executor) { executor(() => 1, () => 1); executor(() => 1, () => 1); }
                        ].flatMap(value => calls.map(call => {
                            try { return typeof call(value); } catch (e) { return `${e.name}: ${e.message}`; }
                        })).join('\\n')""",
                """
                        const constructor = {};
                        const promise = Object.defineProperty(Promise.resolve(1), 'constructor', { value: constructor });
                        String(Promise.resolve.call(constructor, promise) === promise)""",
                """
                        const intrinsic = Promise;
                        const promise = Promise.resolve(1);
                        promise.constructor = undefined;
                        globalThis.Promise = undefined;
                        try { String(promise.then(() => 2) instanceof intrinsic); } finally { globalThis.Promise = intrinsic; }""");
    }

    @Test
    public void testPromiseTryWithoutFunction() {
        assertStringWithJavet(
                """
                        Promise.allSettled([Promise.try(), Promise.try(1), Promise.try({}), Promise.try('text'), Promise.try(null)])
                            .then(results => results.map(result => `${result.status} ${result.reason}`).join('\\n'))""");
    }

    @Test
    public void testReflectConstructChecksNewTargetFirst() {
        assertStringWithJavet(
                """
                        const log = [];
                        const values = { get length() { log.push('length'); return 0; } };
                        for (const newTarget of [1, () => 1, Array]) {
                            try { log.push(String(Reflect.construct(Array, values, newTarget).length)); } catch (e) { log.push(e.message); }
                        }
                        log.join('\\n')""");
    }

    @Test
    public void testSpecies() {
        assertStringWithJavet(
                """
                        const holders = [
                            () => [[1], a => a.map(x => x)], () => [[1], a => a.concat()], () => [new Uint8Array(4), a => a.map(x => x)],
                            () => [new Uint8Array(4), a => a.filter(x => true)], () => [new Uint8Array(4), a => a.slice()],
                            () => [new Uint8Array(4), a => a.subarray()], () => [new ArrayBuffer(4), a => a.slice()],
                            () => [new SharedArrayBuffer(4), a => a.slice()], () => [/a/, a => 'a'.split(a)], () => [Promise.resolve(), a => a.then()]];
                        const constructors = [
                            1, { [Symbol.species]: 1 }, { [Symbol.species]: {} }, { [Symbol.species]: () => 1 }, { [Symbol.species]: null },
                            { [Symbol.species]: function() { return {}; } }, { [Symbol.species]: function() { return new Uint8Array(1); } },
                            { [Symbol.species]: function() { return new ArrayBuffer(1); } }, { [Symbol.species]: function() { return new SharedArrayBuffer(1); } }];
                        constructors.flatMap(constructor => holders.map(create => {
                            const [object, use] = create();
                            object.constructor = constructor;
                            try { return Object.prototype.toString.call(use(object)); } catch (e) { return `${e.name}: ${e.message}`; }
                        })).join('\\n')""");
    }

    @Test
    public void testSpeciesThatHasElements() {
        assertStringWithJavet(
                """
                        class Fixed extends Array {
                            constructor(...values) { super(...values); Object.defineProperty(this, 0, { value: 'fixed' }); }
                        }
                        class Filled extends Array { constructor() { super('a', 'b', 'c'); } }
                        class Holes extends Array { constructor() { super(5); } }
                        class Getter extends Array { get 0() { return 'getter'; } }
                        class Setter extends Array { set 1(value) { throw new Error('setter'); } }
                        const uses = [
                            array => array.concat([1, 2]), array => array.concat(), array => array.concat([1, , 3], 4), array => array.slice(),
                            array => array.map(x => x), array => array.filter(() => true), array => array.flat(), array => array.splice(0)];
                        const results = [];
                        for (const constructor of [Fixed, Filled, Holes, Getter, Setter]) {
                            for (const use of uses) {
                                const array = Object.assign([7, 8], { constructor });
                                try { results.push(JSON.stringify(use(array))); } catch (e) { results.push(`${e.name}: ${e.message}`); }
                            }
                        }
                        results.join('\\n')""");
    }
}
