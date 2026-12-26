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
package com.caoccao.qjs4j.core;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

public class JSNativeFunctionTest extends BaseJavetTest {
    @Test
    public void testCallFromANativeConstructor() {
        // Object, Function and Intl.NumberFormat read new.target when they are called as well as when they construct.
        assertStringWithJavet("""
                const log = [];
                const iterator = { next: Object.bind(null, { done: true }) };
                log.push(new Set({ [Symbol.iterator]: Object.bind(null, iterator) }).size);
                class Numbers extends Map { }
                Numbers.prototype.set = Object;
                log.push(new Numbers([[1, 2]]).size, new Numbers() instanceof Numbers);
                new Error({ toString: (0, eval).bind(null, `
                  globalThis.made = [Object(1) instanceof Number, Function('') instanceof Function,
                    Intl.NumberFormat() instanceof Intl.NumberFormat, Array(2).length];
                  'evaluated'`) });
                log.push(...made);
                log.join()
                """, """
                class Target {
                  constructor() {
                    this.made = [Function('') instanceof Function, Intl.NumberFormat() instanceof Intl.NumberFormat,
                      Object(1) instanceof Number, new.target === Target];
                  }
                }
                const Bound = new Proxy(Target, {}).bind(null);
                [new Bound().made, Reflect.construct(Bound, []).made].join()
                """);
    }

    @Test
    public void testCallOfAConstructorThatRequiresNew() {
        assertStringWithJavet(
                """
                        const log = [];
                        const attempt = (f) => { try { f(); log.push('no error'); } catch (e) { log.push(e.name + ': ' + e.message); } };
                        class Adder extends Map { }
                        for (const f of [WeakRef, Map, Set, WeakMap, WeakSet, Promise, Proxy, ArrayBuffer, DataView, Uint8Array,
                          FinalizationRegistry, Iterator]) {
                          attempt(() => f());
                          attempt(() => new Set({ [Symbol.iterator]: f }));
                          attempt(() => new Map({ get [Symbol.iterator]() { return f.bind(null); } }));
                          attempt(() => new WeakSet(Object.defineProperty({}, Symbol.iterator, { get: f })));
                          attempt(() => new Error({ toString: new Proxy(f, {}) }));
                          attempt(() => new Date({ [Symbol.toPrimitive]: Reflect.apply.bind(null, f, undefined, []) }));
                          Adder.prototype.set = f;
                          attempt(() => new Adder([[1, 2]]));
                        }
                        log.join()
                        """);
    }

    @Test
    public void testCallOfAnotherRealm() {
        try (JSContext other = context.getRuntime().createContext()) {
            for (String name : new String[]{"Map", "Number", "Object", "Promise", "TypeError", "WeakRef"}) {
                context.getGlobalObject().set(JSPropertyKey.fromString("Foreign" + name), other.eval(name));
            }
            context.eval(
                    """
                            globalThis.log = [];
                            const note = (e) => log.push((e instanceof ForeignTypeError ? 'foreign ' : 'own ') + e.message);
                            const attempt = (f) => { try { f(); log.push('no error'); } catch (e) { note(e); } };
                            new Promise(ForeignWeakRef).catch(note);
                            new ForeignPromise(WeakRef).catch(note);
                            attempt(() => ForeignWeakRef());
                            attempt(() => new Set({ [Symbol.iterator]: ForeignMap }));
                            attempt(() => new ForeignMap({ [Symbol.iterator]: Map }));
                            const own = { [Symbol.iterator]: Object.bind(null, { next: () => ({ done: true }) }) };
                            const foreign = { [Symbol.iterator]: ForeignObject.bind(null, { next: () => ({ done: true }) }) };
                            for (const iterable of [own, foreign]) log.push(new Map(iterable).size, new ForeignMap(iterable).size);
                            """);
            context.processMicrotasks();
            other.processMicrotasks();
            assertThat(context.eval("log.join('|')").toString()).isEqualTo("foreign Constructor WeakRef requires 'new'"
                    + "|foreign Constructor Map requires 'new'|own Constructor Map requires 'new'|0|0|0|0"
                    + "|foreign Constructor WeakRef requires 'new'|own Constructor WeakRef requires 'new'");
        }
    }

    @Test
    public void testConstructionKeepsNewTarget() {
        assertStringWithJavet(
                """
                        class Target { }
                        const natives = [[Object, []], [Function, ['']], [Map, []], [Error, [{ toString: String }]],
                          [Promise, [String]], [Intl.NumberFormat, []], [Iterator, []], [Array, [{ [Symbol.iterator]: Object }]]];
                        natives.map(([f, args]) => Reflect.construct(f, args, Target) instanceof Target).join()
                        """);
    }

    @Test
    public void testTemporalConstructorCalledFromANativeConstructor() {
        try (JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setTemporalEnabled(true));
                JSContext temporalContext = runtime.createContext()) {
            assertThat(temporalContext
                    .eval("""
                            const log = [];
                            for (const f of [Temporal.PlainDate, Temporal.PlainTime, Temporal.Instant, Temporal.Duration]) {
                              try { new Error({ toString: f.bind(null, 2020, 1, 1) }); log.push('no error'); } catch (e) { log.push(e.name); }
                            }
                            log.push(new Temporal.PlainDate(2020, 1, 1).toString());
                            log.join()
                            """)
                    .toString()).isEqualTo("TypeError,TypeError,TypeError,TypeError,2020-01-01");
        }
    }
}
