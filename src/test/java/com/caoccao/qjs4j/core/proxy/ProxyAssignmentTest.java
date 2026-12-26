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

/** Assignments that a proxy, or an object that inherits from one, refuses in strict code: the error has the reason. */
public class ProxyAssignmentTest extends BaseJavetTest {
    @Test
    public void testInheritedProxies() {
        assertStringWithJavet(
                """
                        'use strict';
                        const objects = [
                            Object.create(new Proxy({}, { set: () => false })), Object.create(new Proxy(Object.freeze({ x: 1 }), {})),
                            Object.create(new Proxy({ get x() { return 1; } }, {})), Object.freeze(Object.create(new Proxy({}, {}))),
                            Object.create(new Proxy({}, {})), new Proxy(Object.create(new Proxy({}, { set: () => false })), {})];
                        objects.map(object => {
                            try { object.x = 2; return String(object.x); } catch (e) { return `${e.name}: ${e.message}`; }
                        }).join('\\n')""",
                """
                        const object = Object.create(new Proxy({}, { set: () => false }));
                        object.x = 2;
                        String(object.x)""");
    }

    @Test
    public void testRefusedByTarget() {
        assertStringWithJavet(
                """
                        'use strict';
                        const assignments = [
                            [Object.freeze({ x: 1 }), 'x'], [Object.freeze({}), 'x'], [Object.preventExtensions([1]), 4], [Object.freeze([1]), 0],
                            [Object.freeze([1]), 'length'], [new String('ab'), 0], [new String('ab'), 'length'], [function named() { }, 'name'],
                            [class Named { }, 'prototype'], [Object.create(Object.freeze({ x: 1 })), 'x'], [{ get x() { return 1; } }, 'x'],
                            [Object.create({ get x() { return 1; } }), 'x'], [new Uint8Array(1), 'length'], [new Uint8Array(1), 3],
                            [new Proxy(Object.freeze({ x: 1 }), {}), 'x'], [new Proxy({}, { set: () => false }), 'x'],
                            [new Proxy({}, { defineProperty: () => false }), 'x'], [{}, 'x']];
                        assignments.map(([target, key]) => {
                            const proxy = new Proxy(target, {});
                            try { proxy[key] = 2; return 'assigned'; } catch (e) { return `${e.name}: ${e.message}`; }
                        }).join('\\n')""");
    }

    @Test
    public void testSetterMissingOnPrototype() {
        assertStringWithJavet(
                """
                        'use strict';
                        class Base { get x() { return 1; } static get y() { return 1; } }
                        class Derived extends Base { }
                        const assignments = [
                            () => { new Base().x = 1; }, () => { new Derived().x = 1; }, () => { Derived.y = 1; }, () => { new (class extends Map { })().size = 1; }];
                        assignments.map(assign => { try { assign(); } catch (e) { return e.message; } }).join('\\n')""");
    }

}
