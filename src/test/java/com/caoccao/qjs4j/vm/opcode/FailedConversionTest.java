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
package com.caoccao.qjs4j.vm.opcode;

import com.caoccao.qjs4j.BaseJavetTest;

import org.junit.jupiter.api.Test;

/** Errors of functions that an instruction calls on its own: a script can catch them where they happen. */
public class FailedConversionTest extends BaseJavetTest {
    @Test
    public void testAsyncIteration() {
        assertStringWithJavet(
                """
                        const fail = message => new Proxy(() => 1, { apply() { throw new Error(message); } });
                        const once = { next: () => ({ done: false }) };
                        const sources = [
                            { next: fail('next') }, { ...once, return: fail('return') }, { ...once, return: 1 }, { next: 1 }, { next: () => 1 },
                            { next: () => 'text' }, { next: () => ({ get done() { throw new Error('done'); } }) }];
                        const run = async iterator => {
                            const messages = [];
                            try {
                                for await (const value of { [Symbol.asyncIterator]: () => iterator }) break;
                                messages.push('left');
                            } catch (e) {
                                messages.push(e.message);
                            }
                            const delegate = async function*() { yield* { [Symbol.asyncIterator]: () => iterator }; };
                            try {
                                const generator = delegate();
                                await generator.next();
                                await generator.return(1);
                                messages.push('returned');
                            } catch (e) {
                                messages.push(e.message);
                            }
                            return messages.join();
                        };
                        Promise.all(sources.map(run)).then(messages => messages.join('\\n'))""",
                """
                        const iterables = [undefined, null, 1, {}, { [Symbol.asyncIterator]: 1 }, { [Symbol.iterator]: () => 1 }];
                        const run = async iterable => { try { for await (const value of iterable) ; } catch (e) { return e.message; } };
                        Promise.all(iterables.map(run)).then(messages => messages.join('\\n'))""");
    }

    @Test
    public void testComputedKeys() {
        assertStringWithJavet(
                """
                        const keys = [
                            { toString() { throw new Error('toString'); } }, { [Symbol.toPrimitive]: 1 }, { [Symbol.toPrimitive]: () => ({}) },
                            { toString: new Proxy(() => 1, { apply: 1 }) }];
                        const uses = [
                            key => ({ [key]: 1 }), key => ({ [key]() { } }), key => ({ get [key]() { return 1; } }), key => class { [key] = 1; },
                            key => class { static [key] = 1; }, key => class { [key]() { } }, key => class { static set [key](value) { } },
                            key => { const { [key]: value } = {}; }, key => `${key}`];
                        const messages = [];
                        for (const key of keys) {
                            for (const use of uses) {
                                try { use(key); messages.push('none'); } catch (e) { messages.push(e.message); }
                            }
                        }
                        messages.join('\\n')""");
    }

    @Test
    public void testCopiedProperties() {
        assertStringWithJavet(
                """
                        const sources = [
                            new Proxy({}, { ownKeys() { throw new Error('ownKeys'); } }), new Proxy({}, { ownKeys: 1 }), new Proxy({}, { ownKeys: () => [1] }),
                            new Proxy({ a: 1 }, { getOwnPropertyDescriptor() { throw new Error('descriptor'); } }),
                            new Proxy({ a: 1 }, { get() { throw new Error('get'); } })];
                        const messages = [];
                        for (const source of sources) {
                            try { ({ ...source }); messages.push('none'); } catch (e) { messages.push(e.message); }
                            try { const { ...rest } = source; messages.push('none'); } catch (e) { messages.push(e.message); }
                        }
                        messages.join('\\n')""");
    }

    @Test
    public void testDelegatedIteration() {
        assertStringWithJavet(
                """
                        const once = { next: () => ({ done: false }) };
                        const iterables = [
                            { [Symbol.iterator]: new Proxy(() => 1, { apply() { throw new Error('iterator'); } }) }, { [Symbol.iterator]: () => ({ next: () => 1 }) },
                            { [Symbol.iterator]: () => ({ ...once, return: 1, throw: 1 }) }, { [Symbol.iterator]: () => ({ ...once, return: () => 1, throw: () => 1 }) },
                            { [Symbol.iterator]: 1 }, {}, 1, undefined];
                        const messages = [];
                        for (const iterable of iterables) {
                            for (const method of ['return', 'throw']) {
                                const generator = (function*() { yield* iterable; })();
                                try { generator.next(); generator[method](1); messages.push('none'); } catch (e) { messages.push(e.message); }
                            }
                        }
                        messages.join('\\n')""");
    }

    @Test
    public void testKeyOfAssignmentToMissingObject() {
        assertStringWithJavet(
                """
                        const log = [];
                        const key = { toString() { log.push('key'); throw new Error('key'); } };
                        const value = () => { log.push('value'); return 1; };
                        const assignments = [
                            object => object[key] ||= value(), object => object[key] &&= value(), object => object[key] ??= value(),
                            object => object[key] += value(), object => object[key]++];
                        for (const object of [null, undefined, {}]) {
                            for (const assign of assignments) {
                                try { assign(object); } catch (e) { log.push(`${e.name}: ${e.message}`); }
                            }
                        }
                        log.join('\\n')""");
    }
}
