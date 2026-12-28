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

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.JSRuntime;
import com.caoccao.qjs4j.core.JSRuntimeOptions;
import org.junit.jupiter.api.Test;

/** The built-in objects have their properties in V8's order and with V8's attributes. */
public class IntrinsicPropertyOrderTest extends BaseJavetTest {
    @Override
    protected JSRuntime createRuntime() {
        return new JSRuntime(new JSRuntimeOptions().setTemporalEnabled(true));
    }

    @Test
    public void testAsyncFunctionConstructorIsNotWritable() {
        assertErrorWithJavet("'use strict'; Object.getPrototypeOf(async () => {}).constructor = 1");
        assertStringWithJavet(
                """
                        [async () => {}, function* () {}, async function* () {}].map(f => {
                          const prototype = Object.getPrototypeOf(f);
                          const { writable, enumerable, configurable } = Object.getOwnPropertyDescriptor(prototype, 'constructor');
                          try { prototype.constructor = 1; } catch (e) { return e.name; }
                          return [writable, enumerable, configurable, typeof prototype.constructor].join();
                        }).join(' ')""");
    }

    @Test
    public void testPropertiesOfAllIntrinsics() {
        // Every object that a script can reach without calling anything, and prototypes that need a call.
        assertStringWithJavet(
                """
                        (() => {
                          // What only one of the engines has. qjs4j has QuickJS's Set.groupBy and proposals of its own.
                          const omitted = new Set(['WebAssembly', 'v8BreakIterator', 'profile', 'profileEnd', 'timeStamp', 'context', 'allKeyed',
                            'allSettledKeyed', 'transferToImmutable', 'immutable', 'calendar', 'referenceISODay', 'referenceISOYear']);
                          const names = new Map();
                          const objects = [];
                          const add = (value, name) => {
                            if ((typeof value === 'object' && value !== null || typeof value === 'function') && !names.has(value)) {
                              names.set(value, name);
                              objects.push(value);
                            }
                          };
                          add(Object.prototype, 'Object.prototype');
                          add(Object.getPrototypeOf(async () => {}), 'AsyncFunction.prototype');
                          add(Object.getPrototypeOf(function* () {}), 'GeneratorFunction.prototype');
                          add(Object.getPrototypeOf(async function* () {}), 'AsyncGeneratorFunction.prototype');
                          add(Object.getPrototypeOf(Int8Array), 'TypedArray');
                          add(Object.getPrototypeOf([].values()), 'ArrayIteratorPrototype');
                          add(Object.getPrototypeOf(new Map().entries()), 'MapIteratorPrototype');
                          add(Object.getPrototypeOf(new Set().entries()), 'SetIteratorPrototype');
                          add(Object.getPrototypeOf(''[Symbol.iterator]()), 'StringIteratorPrototype');
                          add(Object.getPrototypeOf(''.matchAll(/x/g)), 'RegExpStringIteratorPrototype');
                          add(Object.getPrototypeOf([].values().map(x => x)), 'IteratorHelperPrototype');
                          add(Object.getPrototypeOf(Iterator.from({ next() {} })), 'WrapForValidIteratorPrototype');
                          add(Object.getPrototypeOf(new Intl.Segmenter().segment('a')), 'SegmentsPrototype');
                          add(new Error('x', { cause: 1 }), 'error');
                          add(new AggregateError([], 'x', { cause: 1 }), 'aggregateError');
                          add(new SuppressedError(1, 2, 'x'), 'suppressedError');
                          try { null.x; } catch (e) { add(e, 'thrown error'); }
                          add(globalThis, 'globalThis');
                          const lines = [];
                          for (const object of objects) {
                            const name = names.get(object);
                            const keys = Reflect.ownKeys(object).filter(key => !omitted.has(key) && !(object === Set && key === 'groupBy')
                              && !(object === globalThis && key === Symbol.toStringTag));
                            lines.push(name + ': ' + keys.map(key => {
                              const { writable, enumerable, configurable, value, get, set } = Object.getOwnPropertyDescriptor(object, key);
                              const child = name === 'globalThis' ? String(key) : name + '.' + String(key);
                              add(value, child);
                              // caller and arguments have %ThrowTypeError% in the specification, and functions of their own in V8.
                              if (object !== Function.prototype) add(get, child + ' getter');
                              // The specification has no setters for the results of the last match, which V8 has.
                              const accessor = get ? object === RegExp ? 'g' : set ? 'gs' : 'g' : '';
                              return String(key) + '/' + (writable ? 'w' : '') + (enumerable ? 'e' : '') + (configurable ? 'c' : '') + accessor;
                            }).join(' '));
                          }
                          return lines.join('\\n');
                        })()""");
    }
}
