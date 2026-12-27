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
package com.caoccao.qjs4j.core.proxy;

import com.caoccao.qjs4j.BaseJavetTest;

import org.junit.jupiter.api.Test;

/** What a proxy may say about the properties of its target, and in which order it looks at the target. */
public class ProxyInvariantTest extends BaseJavetTest {
    @Test
    public void testDefinitions() {
        assertStringWithJavet(
                """
                        function getter() { }
                        const targets = [
                            {}, Object.defineProperty({}, 'x', { value: 1 }), Object.defineProperty({}, 'x', { value: 1, writable: true }),
                            { x: 1 }, Object.defineProperty({}, 'x', { get: getter }), Object.preventExtensions({}), Object.preventExtensions({ x: 1 })];
                        const descriptors = [
                            {}, { value: 1 }, { value: 2 }, { configurable: true }, { configurable: false }, { value: 1, writable: false, configurable: false },
                            { writable: false }, { enumerable: true }, { get: getter }, { get: getter, configurable: false }, { get() { }, configurable: true }];
                        targets.flatMap(target => descriptors.map(descriptor => {
                            try {
                                return Reflect.defineProperty(new Proxy(target, { defineProperty: () => true }), 'x', descriptor);
                            } catch (e) {
                                return `${e.name}: ${e.message}`;
                            }
                        })).join('\\n')""");
    }

    @Test
    public void testOrderOfSteps() {
        assertStringWithJavet(
                """
                        const log = [];
                        const target = new Proxy({ x: 1 }, new Proxy({}, {
                            get: (handler, trap) => (...values) => { log.push(trap); return Reflect[trap](...values); }
                        }));
                        const describe = report => Object.getOwnPropertyDescriptor(new Proxy(target, { getOwnPropertyDescriptor: () => report }), 'x');
                        describe(undefined);
                        log.push('/');
                        describe({ configurable: true });
                        log.push('/');
                        Reflect.ownKeys(new Proxy(target, { ownKeys: () => ['x'] }));
                        log.join()""");
    }

    @Test
    public void testOwnKeys() {
        assertStringWithJavet(
                """
                        const results = [
                            [], ['x'], ['y'], ['x', 'y'], ['x', 'x'], ['x', Symbol.iterator], [1], [null], [undefined], [{}], [() => 1], 'x', 1, undefined, null, {},
                            { length: 1 }, { length: 1, 0: 'x' }, { length: -1 }, { length: 2 ** 32 }, { length: Symbol('length') },
                            { get length() { throw new Error('length'); } }, { length: 1, get 0() { throw new Error('element'); } }, new Set(['x'])];
                        const targets = [{}, { x: 1 }, Object.freeze({ x: 1 }), Object.preventExtensions({ x: 1 }), Object.preventExtensions({})];
                        targets.flatMap(target => results.map(result => {
                            try {
                                return Reflect.ownKeys(new Proxy(target, { ownKeys: () => result })).map(String).join();
                            } catch (e) {
                                return `${e.name}: ${e.message}`;
                            }
                        })).join('\\n')""");
    }

    @Test
    public void testReportedDescriptors() {
        assertStringWithJavet(
                """
                        function getter() { }
                        const targets = [
                            {}, Object.defineProperty({}, 'x', { value: 1 }), Object.defineProperty({}, 'x', { value: 1, writable: true }),
                            { x: 1 }, Object.defineProperty({}, 'x', { get: getter }), Object.preventExtensions({}), Object.preventExtensions({ x: 1 })];
                        const reports = [
                            undefined, null, 1, {}, { value: 1 }, { value: 2 }, { configurable: true }, { value: 1, configurable: true },
                            { value: 1, writable: true }, { value: 1, writable: true, enumerable: true, configurable: true }, { writable: false },
                            { enumerable: true }, { get: getter }, { get: getter, configurable: true }, { get: 1 }, { get() { }, value: 1 }];
                        targets.flatMap(target => reports.map(report => {
                            try {
                                const descriptor = Object.getOwnPropertyDescriptor(new Proxy(target, { getOwnPropertyDescriptor: () => report }), 'x');
                                return `${JSON.stringify(descriptor)} ${Object.keys(descriptor ?? {})}`;
                            } catch (e) {
                                return `${e.name}: ${e.message}`;
                            }
                        })).join('\\n')""");
    }

}
