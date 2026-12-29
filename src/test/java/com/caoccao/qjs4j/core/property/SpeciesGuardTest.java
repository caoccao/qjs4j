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
import com.caoccao.qjs4j.core.JSArray;
import com.caoccao.qjs4j.core.JSPromise;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Methods that create another object of the kind of their receiver, and the shortcut when that is an intrinsic one. */
public class SpeciesGuardTest extends BaseJavetTest {
    private boolean isIntrinsic(String source) {
        return context.eval(source) instanceof JSArray array
                ? context.hasIntrinsicSpecies(array)
                : context.hasIntrinsicSpecies((JSPromise) context.eval(source));
    }

    @Test
    public void testArrays() {
        assertStringWithJavet(
                """
                        (() => {
                          const log = [], { constructor } = Array.prototype, species = Object.getOwnPropertyDescriptor(Array, Symbol.species);
                          const kind = (array) => log.push(array.constructor === Array, array instanceof Array, array.length);
                          class Mine extends Array { }
                          kind(new Mine(1, 2, 3).map((v) => v));
                          const own = [1, 2, 3];
                          own.constructor = { [Symbol.species]: Mine };
                          log.push(own.slice() instanceof Mine, own.filter(Boolean) instanceof Mine, [].concat(own) instanceof Mine);
                          own.constructor = undefined;
                          kind(own.slice(1));
                          Array.prototype.constructor = Mine;
                          log.push([1, 2].map((v) => v) instanceof Mine, [1, 2].splice(0, 1) instanceof Mine);
                          Array.prototype.constructor = constructor;
                          Object.defineProperty(Array, Symbol.species, { get() { log.push('read'); return Mine; }, configurable: true });
                          log.push([1, 2].flat() instanceof Mine);
                          Object.defineProperty(Array, Symbol.species, species);
                          kind([1, 2].flatMap((v) => [v, v]));
                          Object.setPrototypeOf(own, Mine.prototype);
                          delete own.constructor;
                          log.push(own.slice() instanceof Mine);
                          return log.join();
                        })()""");
    }

    @Test
    public void testGuard() {
        assertThat(isIntrinsic("[1]")).isTrue();
        assertThat(isIntrinsic("Promise.resolve(1)")).isTrue();
        assertThat(isIntrinsic("Object.assign([1], { extra: 1 })")).isTrue();
        assertThat(isIntrinsic("Object.assign([1], { constructor: Array })")).isFalse();
        assertThat(isIntrinsic("Object.assign(Promise.resolve(1), { constructor: Promise })")).isFalse();
        assertThat(isIntrinsic("Object.setPrototypeOf([1], null)")).isFalse();
        assertThat(isIntrinsic("new (class extends Promise { })(() => { })")).isFalse();
        // The property can move, and come back with the same value or with another one.
        context.eval("var original = Promise; delete Promise.prototype.constructor;");
        assertThat(isIntrinsic("Promise.resolve(1)")).isFalse();
        context.eval("Promise.prototype.extra = 1; Promise.prototype.constructor = original;");
        assertThat(isIntrinsic("Promise.resolve(1)")).isTrue();
        context.eval("Promise.prototype.constructor = Array;");
        assertThat(isIntrinsic("Promise.resolve(1)")).isFalse();
        context.eval("Promise.prototype.constructor = original;");
        assertThat(isIntrinsic("Promise.resolve(1)")).isTrue();
        context.eval(
                "Object.defineProperty(Promise.prototype, 'constructor', { get() { return original; }, configurable: true });");
        assertThat(isIntrinsic("Promise.resolve(1)")).isFalse();
        context.eval(
                "Object.defineProperty(Promise.prototype, 'constructor', { value: original, configurable: true });");
        assertThat(isIntrinsic("Promise.resolve(1)")).isTrue();
        context.eval("var species = Object.getOwnPropertyDescriptor(Array, Symbol.species);"
                + "Object.defineProperty(Array, Symbol.species, { get() { return Array; }, configurable: true });");
        assertThat(isIntrinsic("[1]")).isFalse();
        context.eval("Object.defineProperty(Array, Symbol.species, { value: Array, configurable: true });");
        assertThat(isIntrinsic("[1]")).isFalse();
        context.eval("Object.defineProperty(Array, Symbol.species, species);");
        assertThat(isIntrinsic("[1]")).isTrue();
    }

    /** Promises, and functions that return them, adopt the state of others in the same job as in V8. */
    @Test
    public void testPromises() {
        assertStringWithJavet(
                """
                        (async () => {
                          const log = [], { then, constructor } = Promise.prototype;
                          const mark = (name) => () => { log.push(name); };
                          const ticks = (async () => { for (let i = 0; i < 12; i++) { log.push(i); await null; } })();
                          const inner = Promise.resolve(1), own = Promise.resolve(2);
                          new Promise((resolve) => resolve(inner)).then(mark('adopted'));
                          (async () => inner)().then(mark('async'));
                          own.then = function (resolve) { log.push('own then'); resolve(3); };
                          new Promise((resolve) => resolve(own)).then(mark('own'));
                          const late = Promise.resolve(4);
                          new Promise((resolve) => resolve(late)).then(mark('late'));
                          late.constructor = { get [Symbol.species]() { log.push('species'); return Promise; } };
                          await ticks;
                          Promise.prototype.then = function (...all) { log.push('then'); return then.apply(this, all); };
                          new Promise((resolve) => resolve(inner));
                          Promise.prototype.then = then;
                          log.push(await Promise.reject(5).finally(mark('finally')).catch((e) => e));
                          log.push(await Promise.all([1, inner, new Promise((r) => r(own))]), await Promise.allSettled([Promise.reject(6)]).then((r) => r[0].reason));
                          const { promise, resolve, reject } = Promise.withResolvers();
                          resolve(7); reject(8); resolve(9);
                          log.push(await promise, await Promise.try((v) => v, 10), Promise.resolve(inner) === inner);
                          return log.join();
                        })()""");
    }
}
