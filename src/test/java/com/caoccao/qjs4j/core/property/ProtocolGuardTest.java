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
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.JSRegExp;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** What tells whether the properties that a protocol reads from an object are the ones of the realm. */
public class ProtocolGuardTest extends BaseJavetTest {
    @Test
    public void testChanges() {
        JSObject holder = (JSObject) context
                .eval("var holder = { run() {}, other: 1, get size() { return 2; } }, run = holder.run; holder");
        ProtocolGuard guard = new ProtocolGuard(holder, JSPropertyKey.fromString("run"),
                JSPropertyKey.fromString("size"));
        assertThat(guard.isIntact()).isTrue();
        for (String change : new String[]{"holder.run = () => 1", "Object.assign(holder, { run: 5 })",
                "Reflect.set(holder, 'run', undefined)", "Object.defineProperty(holder, 'run', { value: 1 })",
                "Object.defineProperty(holder, 'run', { get: () => run, configurable: true })", "delete holder.run"}) {
            context.eval(change);
            assertThat(guard.isIntact()).as(change).isFalse();
            assertThat(guard.isIntact()).as(change).isFalse();
            context.eval("Object.defineProperty(holder, 'run', "
                    + "{ value: run, writable: true, enumerable: true, configurable: true })");
            assertThat(guard.isIntact()).as(change).isTrue();
        }
        for (String change : new String[]{"holder.other = 2", "holder.added = 1", "delete holder.other",
                "Object.defineProperty(holder, 'run', { enumerable: false })", "Object.freeze(holder)"}) {
            context.eval(change);
            assertThat(guard.isIntact()).as(change).isTrue();
        }
    }

    /** The getter of the realm can also be the value of a data property. */
    @Test
    public void testKindOfProperty() {
        JSObject holder = (JSObject) context.eval("var holder = { get size() { return 2; } }; holder");
        ProtocolGuard guard = new ProtocolGuard(holder, JSPropertyKey.fromString("size"));
        context.eval("var getter = Object.getOwnPropertyDescriptor(holder, 'size').get;");
        context.eval("Object.defineProperty(holder, 'size', { value: getter });");
        assertThat(guard.isIntact()).isFalse();
        context.eval("Object.defineProperty(holder, 'size', { get: () => 2 });");
        assertThat(guard.isIntact()).isFalse();
        context.eval("Object.defineProperty(holder, 'size', { get: getter });");
        assertThat(guard.isIntact()).isTrue();
    }

    @Test
    public void testRegularExpressions() {
        JSRegExp regexp = (JSRegExp) context.eval("var regexp = /a/g; regexp");
        assertThat(context.hasIntrinsicRegExpProtocol(regexp)).isTrue();
        for (String source : new String[]{"new (class extends RegExp {})('a')", "Object.assign(/a/, { b: 1 })",
                "Object.freeze(/a/)", "Object.setPrototypeOf(/a/, {})", "Object.assign(/a/, { lastIndex: '1' })"}) {
            assertThat(context.hasIntrinsicRegExpProtocol((JSRegExp) context.eval(source))).as(source).isFalse();
        }
        for (String name : new String[]{"exec", "constructor"}) {
            context.eval("var value = RegExp.prototype." + name + "; RegExp.prototype." + name + " = 1;");
            assertThat(context.hasIntrinsicRegExpProtocol(regexp)).as(name).isFalse();
            context.eval("RegExp.prototype." + name + " = value;");
            assertThat(context.hasIntrinsicRegExpProtocol(regexp)).as(name).isTrue();
        }
        context.eval("Object.defineProperty(RegExp, Symbol.species, { value: 1 });");
        assertThat(context.hasIntrinsicRegExpProtocol(regexp)).isFalse();
    }

    /** Loops keep assigning to an object that has a guard, and other code sees each value. */
    @Test
    public void testStoresInLoops() {
        assertStringWithJavet("""
                const log = [];
                for (let i = 0; i < 3000; i++) {
                  RegExp.prototype.count = (RegExp.prototype.count | 0) + 1;
                  if (i % 1000 === 0) log.push(/a/.count);
                }
                delete RegExp.prototype.count;
                log.join()""", """
                const exec = RegExp.prototype.exec, texts = ['a,b', 'c', 'd,e,f'];
                let s = 0;
                for (let i = 0; i < 4000; i++) {
                  if (i === 3000) RegExp.prototype.exec = () => null;
                  if (i === 3500) RegExp.prototype.exec = exec;
                  s += texts[i % 3].split(/,/).length;
                }
                String(s)""", """
                const exec = RegExp.prototype.exec, target = [{}, RegExp.prototype], texts = ['a,b', 'c', 'd,e,f'];
                let s = 0;
                for (let i = 0; i < 4000; i++) {
                  target[i > 3000 && i < 3500 ? 1 : 0].exec = i & 1 ? exec : null;
                  s += texts[i % 3].search(/,/) + (i & 1 ? 1 : 0);
                }
                String(s)""", """
                const exec = RegExp.prototype.exec, prototype = RegExp.prototype, log = ['a,b'.split(/,/).length];
                for (let i = 0; i < 5000; i++) { prototype.exec = i === 4999 ? () => null : exec; }
                log.push('a,b'.split(/,/).length);
                for (let i = 0; i < 5000; i++) { prototype.exec = i === 4999 ? exec : null; }
                log.push('a,b'.split(/,/).length);
                const store = (object, value) => { object.exec = value; };
                for (let i = 0; i < 20000; i++) { store(i === 19999 ? prototype : {}, () => null); }
                log.push('a,b'.split(/,/).length);
                log.join()""");
    }
}
