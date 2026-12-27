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

/** Compares the errors about private fields, methods and accessors with V8's. */
public class PrivateElementErrorTest extends BaseJavetTest {
    @Test
    public void testAnonymousClasses() {
        assertStringWithJavet(
                """
                        const lines = [];
                        const classes = [class { #p() { } static run(v) { v.#p; } }, class { static #p() { } static run(v) { v.#p; } }, [class { get #p() { } static run(v) { v.#p = 1; } }][0], class { #p; static run(v) { v.#p; } }];
                        for (const type of classes) {
                          for (const value of [undefined, 1, {}, new type(), type]) {
                            try { type.run(value); lines.push('none'); } catch (error) { lines.push(String(error)); }
                          }
                        }
                        lines.join('\\n');""");
    }

    @Test
    public void testFields() {
        assertStringWithJavet(
                """
                        class K {
                          #p = 1;
                          static #s = 1;
                          static runs = [
                            (v) => v.#p, (v) => { v.#p = 1; }, (v) => { v.#p += 1; }, (v) => { v.#p++; }, (v) => v.#p(), (v) => v?.#p, (v) => #p in v, (v) => { v.#p ??= 1; }, (v) => { [v.#p] = [1]; }, (v) => { ({ a: v.#p } = { a: 1 }); }, (v) => { for (v.#p of [1]); }, (v) => v.x.#p, (v) => new v.#p(), (v) => [...v.#p],
                            (v) => v.#s, (v) => { v.#s = 1; }, (v) => { v.#s++; }, (v) => v.#s(), (v) => #s in v];
                        }
                        const values = [undefined, null, 1, 's', 1n, Symbol(), {}, () => { }, new K(), K, new Proxy(new K(), {}), Object.create(new K())];
                        values.flatMap((value) => K.runs.map((run) => {
                          try { return String(run(value)); } catch (error) { return String(error); }
                        })).join('\\n');""");
    }

    @Test
    public void testMethodsAndAccessors() {
        assertStringWithJavet(
                """
                        class K {
                          #m() { return 1; }
                          get #g() { return 1; }
                          set #s(v) { }
                          get #a() { return 1; }
                          set #a(v) { }
                          static runs = [
                            (v) => v.#m(), (v) => typeof v.#m, (v) => { v.#m = 1; }, (v) => { v.#m += 1; }, (v) => { v.#m++; }, (v) => #m in v, (v) => v?.#m(), (v) => { v.#m ??= 1; }, (v) => { [v.#m] = [1]; }, (v) => v.#g, (v) => { v.#g = 1; }, (v) => { v.#g += 1; }, (v) => { v.#g--; }, (v) => #g in v,
                            (v) => v.#s, (v) => { v.#s = 1; }, (v) => { v.#s += 1; }, (v) => { v.#s++; }, (v) => v.#s(), (v) => v.#a, (v) => { v.#a = 1; }, (v) => { v.#a++; }, (v) => v.x.#m()];
                        }
                        const values = [undefined, null, 1, 's', 1n, Symbol(), {}, () => { }, new K(), K, new Proxy(new K(), {}), Object.create(new K())];
                        values.flatMap((value) => K.runs.map((run) => {
                          try { return String(run(value)); } catch (error) { return String(error); }
                        })).join('\\n');""");
    }

    @Test
    public void testRepeatedInitialization() {
        assertStringWithJavet(
                """
                        class Base { constructor(value) { return value; } }
                        const classes = [class A extends Base { #p = 1; }, class B extends Base { #p() { } }, class C extends Base { get #p() { } }, class D extends Base { set #p(v) { } }, class E extends Base { #q = 1; #p() { } }, class extends Base { #p() { } }, class F extends Base { #p() { } constructor(value) { super(value); } }];
                        classes.map((type) => {
                          const value = {};
                          new type(value);
                          try { return String(new type(value)); } catch (error) { return String(error); }
                        }).join('\\n');""");
    }

    @Test
    public void testStaticMethodsAndAccessors() {
        assertStringWithJavet(
                """
                        class K {
                          static #m() { return 1; }
                          static get #g() { return 1; }
                          static set #s(v) { }
                          static runs = [(v) => v.#m(), (v) => { v.#m = 1; }, (v) => { v.#m++; }, (v) => #m in v, (v) => v?.#m(), (v) => v.#g, (v) => { v.#g = 1; }, (v) => v.#s, (v) => { v.#s = 1; }, (v) => { v.#s += 1; }];
                        }
                        const values = [undefined, null, 1, 's', 1n, Symbol(), {}, () => { }, new K(), K, new Proxy(K, {}), Object.create(K), class L extends K { }];
                        values.flatMap((value) => K.runs.map((run) => {
                          try { return String(run(value)); } catch (error) { return String(error); }
                        })).join('\\n');""");
    }

    @Test
    public void testStaticPrototype() {
        assertStringWithJavet(
                """
                        const definitions = [
                          () => class { static ['prototype'] = 1; }, () => class { static ['prototype']() { } }, () => class { static get ['prototype']() { } }, () => class { static ['proto' + 'type'] = 1; }, () => class { ['prototype'] = 1; }, () => class { prototype = 1; }];
                        definitions.map((define) => {
                          try { return Object.getOwnPropertyNames(new (define())()).join(); } catch (error) { return String(error); }
                        }).join('\\n');""");
    }
}
