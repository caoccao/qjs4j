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
package com.caoccao.qjs4j.core.property;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.JSRuntime;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Assignments and deletions that an object refuses are reported, whatever makes it refuse them. */
public class FailedPropertyOperationTest extends BaseJavetTest {
    @Test
    public void testAssignments() {
        assertStringWithJavet(
                """
                        const attempts = [
                          () => { 'use strict'; const a = Object.defineProperty([], 'length', { writable: false }); a[3] = 1; }, () => Object.assign(Object.defineProperty([], 'length', { writable: false }), { 3: 1 }), () => { 'use strict'; const a = Object.defineProperty([], 'length', { writable: false }); a[4] = 1; },
                          () => { const a = Object.defineProperty([], 'length', { writable: false }); a[3] = 1; return a.length; }, () => Reflect.set(Object.defineProperty([], 'length', { writable: false }), 3, 1), () => { 'use strict'; const o = Object.setPrototypeOf(new Proxy({}, { defineProperty: () => false }), {}); o.x = 1; },
                          () => { 'use strict'; const o = Object.create(new Uint8Array(1)); o[0] = 1; return Object.keys(o); }, () => Object.getOwnPropertyDescriptor(Iterator.prototype, 'constructor').set.call(Object.freeze({ constructor: 1 }), 2), () => Object.getOwnPropertyDescriptor(Iterator.prototype, Symbol.toStringTag).set.call(Object.freeze({ [Symbol.toStringTag]: 1 }), 2)];
                        Object.prototype[3] = 'inherited';
                        try {
                          attempts.map((attempt) => { try { return String(attempt()); } catch (error) { return String(error); } }).join('\\n');
                        } finally {
                          delete Object.prototype[3];
                        }""");
    }

    @Test
    public void testDeletionsInAnotherRealm() {
        try (JSRuntime runtime = new JSRuntime();
                JSContext first = runtime.createContext();
                JSContext second = runtime.createContext()) {
            for (String source : new String[]{"Object.defineProperty({ length: 1 }, '0', { value: 1 })",
                    "Object.freeze([1])", "new Uint8Array(1)", "Object.setPrototypeOf(new String('a'), {})"}) {
                first.getGlobalObject().set(JSPropertyKey.fromString("foreign"), second.eval(source));
                assertThat(first
                        .eval("""
                                try { Array.prototype.pop.call(new Proxy(foreign, { get: (target, key) => key === 'length' ? 1 : target[key], set: () => true })); 'none' } catch (error) { `${error instanceof TypeError} ${error.message}` }""")
                        .toString()).as(source).startsWith("true Cannot delete property '0' of ");
                assertThat(second.hasPendingException()).as(source).isFalse();
            }
        }
    }
}
