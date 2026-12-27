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
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.exceptions.JSException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Errors that the traps of proxies and getters throw while the engine reads variables or calls built-ins. */
public class ThrowingTrapTest extends BaseJavetTest {
    @Test
    public void testBuiltins() {
        assertStringWithJavet(
                """
                        const log = [], other = { get a() { log.push('a'); } }, trap = new Proxy(function () { throw new RangeError('trap'); }, {}), handler = { get next() { log.push('next'); }, get return() { log.push('return'); } };
                        const attempts = [
                          () => Object.assign({}, new Proxy({}, { ownKeys() { throw 'keys'; } }), other), () => Object.assign({}, new Proxy({ b: 1 }, { getOwnPropertyDescriptor() { throw 'descriptor'; } }), other), () => Object.getOwnPropertyDescriptors(new Proxy({ b: 1, c: 2 }, { getOwnPropertyDescriptor(o, key) { log.push(key); throw 'descriptor'; } })),
                          () => new AggregateError(new Proxy([], { get(o, key) { log.push(String(key)); return o[key]; } }), 'text', new Proxy({}, { has() { throw 'has'; } })), () => new Error('text', new Proxy({}, { has() { throw 'has'; } })),
                          () => { const promise = Promise.all(new Proxy({}, { get: trap })); promise.catch(() => { }); return promise instanceof Promise; }, () => Iterator.prototype.take.call(handler, new Proxy({}, { get: trap })), () => new Proxy({}, { get: trap }).x, () => 'x' in new Proxy({}, { has: trap }),
                          () => new Proxy(Object.freeze({ n: NaN }), { get: () => NaN }).n, () => new Proxy(Object.freeze({ n: 0 }), { get: () => -0 }).n];
                        attempts.map((attempt) => {
                          log.length = 0;
                          try { return `${attempt()} ${log}`; } catch (error) { return `threw ${error} ${log}`; }
                        }).join('\\n');""");
    }

    @Test
    public void testFunctionNameInPattern() {
        // An assignment to the name of a function expression has no effect, but unlike a hole, it takes a value.
        assertIntegerWithJavet(
                """
                        const log = [];
                        (function f() { [f, , f] = { [Symbol.iterator]: () => ({ next: () => ({ done: false, get value() { log.push('value'); } }), return() { return {}; } }) }; })();
                        log.length;""");
    }

    @Test
    public void testGlobalVariables() {
        assertStringWithJavet(
                """
                        Object.defineProperty(globalThis, 'accessor', { get() { throw 'getter'; }, set() { throw 'setter'; }, configurable: true });
                        const results = [], attempt = (action) => { try { results.push(String(action())); } catch (error) { results.push(`threw ${error}`); } };
                        for (const action of [() => accessor, () => typeof accessor, () => accessor(), () => new accessor(), () => accessor`text`, () => accessor.x, () => { accessor += 1; }, () => { accessor++; }, () => { accessor ??= 1; }, () => { accessor = 1; }, () => eval('accessor()')]) { attempt(action); }
                        Object.setPrototypeOf(globalThis, new Proxy({}, { get(o, key) { throw key; }, has(o, key) { return key !== 'nothing'; } }));
                        for (const action of [() => missing, () => typeof missing, () => missing(), () => { missing += 1; }, () => { missing++; }, () => nothing, () => typeof nothing]) { attempt(action); }
                        Object.setPrototypeOf(Object.getPrototypeOf(globalThis), null);
                        results.join('\\n');""");
    }

    @Test
    public void testHostGetsTheErrors() {
        for (String code : new String[]{"new Proxy({}, { ownKeys() { throw new RangeError('trap'); } })",
                "new Proxy({ a: 1 }, { get() { throw new RangeError('trap'); } })",
                "({ get a() { throw new RangeError('trap'); } })"}) {
            JSValue value = resetContext().eval(code);
            assertThatThrownBy(value::toJavaObject).isInstanceOf(JSException.class).hasMessageContaining("trap");
            assertThat(context.hasPendingException()).isFalse();
        }
    }

    @Test
    public void testTargetsThatAreProxies() {
        assertStringWithJavet(
                """
                        const results = [], names = ['isExtensible', 'getPrototypeOf', 'getOwnPropertyDescriptor', 'ownKeys'];
                        const actions = [(o) => Object.isExtensible(o), (o) => Object.preventExtensions(o), (o) => Object.getPrototypeOf(o), (o) => Object.setPrototypeOf(o, null), (o) => Object.keys(o), (o) => Object.getOwnPropertyDescriptor(o, 'a'), (o) => o.a, (o) => { o.a = 1; }, (o) => 'a' in o, (o) => delete o.a, (o) => Object.defineProperty(o, 'a', { value: 1 })];
                        const traps = { isExtensible: () => false, preventExtensions: () => true, getPrototypeOf: () => null, setPrototypeOf: () => true, ownKeys: () => ['a'], getOwnPropertyDescriptor: () => ({ value: 1, configurable: true }), get: () => 1, set: () => true, has: () => false, deleteProperty: () => true, defineProperty: () => true };
                        for (const name of names) {
                          for (const base of [{ a: 1 }, Object.freeze({ a: 1 })]) {
                            for (const action of actions) {
                              try { results.push(String(action(new Proxy(new Proxy(base, { [name]() { throw name; } }), traps)))); } catch (error) { results.push(`threw ${error}`); }
                            }
                          }
                        }
                        results.join('\\n');""");
    }

    @Test
    public void testVariablesOfWithStatements() {
        assertStringWithJavet(
                """
                        const results = [], actions = '() => x; () => x(); () => typeof x; () => delete x; () => { x += results.push("side"); }; () => { x++; }; () => { x ??= 1; }; () => { x &&= 1; }; () => { x = 1; }; () => { ({ a: x } = { a: 1 }); }; () => { [x = 1] = []; }; () => { for (x of [1]); }; () => { "use strict"; x = 1; }';
                        for (const trap of ['has', 'get', 'set', 'deleteProperty']) {
                          let count = 0;
                          // V8 does not ask for a variable again before it reads it, which the specification has.
                          for (const limit of trap === 'has' ? [1] : [1, 2]) {
                            const scope = new Proxy({ x: 1 }, { [trap](o, key, ...rest) { if (key === 'x' && ++count >= limit) { throw `${trap} ${key}`; } return Reflect[trap](o, key, ...rest); } });
                            for (const action of actions.split(/; (?=\\()/)) {
                              count = 0;
                              try { results.push(String(Function('scope', 'results', `with (scope) { return (${action})(); }`)(scope, results))); } catch (error) { results.push(`threw ${error}`); }
                            }
                          }
                        }
                        results.join('\\n');""");
    }
}
