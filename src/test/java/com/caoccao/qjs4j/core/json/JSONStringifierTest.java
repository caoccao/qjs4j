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
package com.caoccao.qjs4j.core.json;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.exceptions.JSTerminationException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import static org.assertj.core.api.Assertions.*;

@Timeout(120)
public class JSONStringifierTest extends BaseJavetTest {
    @Test
    public void testArrayProperties() {
        assertStringWithJavet("""
                const values = [0, -0, NaN, Infinity, -Infinity, 1e-7, 1e-6, -0.02, 1.2, 1.000001, 2 ** 53, 1e22];
                const record = { a: [], b: values, c: [true, null, 'x'], d: values, e: 42 };
                JSON.stringify(record) + '|' + JSON.stringify(values)
                """, """
                const child = [1, 2, 3];
                const parent = { a: child, b: child, c: 1 };
                const before = JSON.stringify(parent);
                Object.setPrototypeOf(child, { get toJSON() {
                    delete parent.c;
                    return function(key) { return key + this[1]; };
                } });
                before + '|' + JSON.stringify(parent)
                """, """
                const items = [1, 2, , 4];
                const record = { a: [], items, next: 'old', end: true };
                Object.setPrototypeOf(items, { get 2() {
                    items.length = 3;
                    record.next = 'new';
                    record.extra = 1;
                    return 9;
                } });
                JSON.stringify(record)
                """, """
                const items = ['first', { toJSON(key) {
                    items.push('ignored');
                    Object.defineProperty(record, 'tail', { get() { return 'updated'; } });
                    return key;
                } }, undefined, Symbol()];
                const record = { items, tail: 0 };
                JSON.stringify(record)
                """, """
                const record = { a: [1, 2, 3], b: [4, 5] };
                JSON.stringify(record, (key, value) => key === '1' ? 42 : value) + '|' +
                    JSON.stringify(record, ['b'], 2)
                """);
    }

    @Test
    public void testArrayPropertyCycles() {
        assertErrorWithJavet("""
                const record = { values: [true, null] };
                record.values.push(record);
                JSON.stringify(record)
                """, """
                const array = [];
                array.push({ get first() { array[0] = 1; return { back: array }; } });
                JSON.stringify(array)
                """, """
                const record = { values: [1, 2] };
                record.values.push(record.values);
                let root = record;
                for (let i = 0; i < 20; i++) root = { child: root };
                JSON.stringify(root)
                """);
        // Clearing the contents does not remove an ancestor from the serialization stack.
        assertThat(resetContext().eval("""
                const items = [];
                items.push({ get child() { items.length = 0; return { back: items }; } });
                let result;
                try { result = JSON.stringify(items); } catch (e) { result = e.name; }
                result
                """).toString()).isEqualTo("TypeError");
    }

    @Test
    public void testChangesDuringEnumeration() {
        assertStringWithJavet("""
                const calls = [];
                const object = { id: 1, name: 'before', first: { toJSON(key) {
                    calls.push(key);
                    delete object.next;
                    object.added = 42;
                    object.last = 'changed';
                    return 1;
                } }, next: 2, last: 3 };
                Object.setPrototypeOf(object, { get next() { calls.push('inherited'); return 4; } });
                JSON.stringify(object) + '|' + calls.join()
                """, """
                const data = { a: 1, b: undefined, c: null, d: Symbol(), e: false };
                JSON.stringify([data, { a: 1, b: undefined }, { a: 1, b: {}, c: 2 }])
                """, """
                const object = { first: 1 };
                for (let i = 0; i < 80; i++) object['k' + i] = i;
                let calls = 0;
                const result = JSON.stringify(object, function(key, value) {
                    if (key === 'first') {
                        Object.defineProperty(this, 'k4', { get() { calls++; return 'new'; } });
                        for (let i = 5; i < 55; i++) delete this['k' + i];
                        this.extra = 'later';
                    }
                    return value;
                });
                result + '|' + calls
                """, """
                const array = [{ toJSON(key) {
                    delete array[1];
                    Object.defineProperty(array, 2, { get() { return 'accessor'; } });
                    array.push('outside');
                    return key;
                } }, 1, 2, undefined, Symbol()];
                Object.setPrototypeOf(array, { get 1() { return 'prototype'; }, push: Array.prototype.push });
                JSON.stringify(array)
                """);
    }

    @Test
    public void testCircularStructure() {
        assertErrorWithJavet("""
                const object = {};
                object.self = object;
                JSON.stringify(object)""", """
                const array = [];
                array[3] = [array];
                JSON.stringify(array)""", """
                const object = {};
                object.a = { b: { c: object } };
                JSON.stringify({ outer: [object] })""", """
                const object = {};
                object.a = { b: { c: { d: object } } };
                JSON.stringify(object)""", """
                const object = {};
                let nested = object;
                for (let i = 0; i < 1000; i++) { nested = { nested }; }
                object.last = [nested];
                JSON.stringify(nested)""", """
                const object = {};
                object[''] = { 1: { '01': object } };
                JSON.stringify(object)""", """
                const object = {};
                object.a = 1;
                JSON.stringify(object, (key, value) => key === 'a' ? [object] : value, 2)""");
    }

    @Test
    public void testConstructorsInACircularStructure() {
        assertErrorWithJavet("""
                class Node { }
                const node = new Node();
                node.next = new Map();
                node.next.back = node;
                JSON.stringify(node)""", """
                const object = Object.create(null);
                object.self = object;
                JSON.stringify(object)""", """
                class Items extends Array { }
                const items = new Items();
                items[0] = { items };
                JSON.stringify(items)""", """
                const object = { constructor: class Own { }, [Symbol.toStringTag]: 'Tag' };
                object.self = object;
                JSON.stringify(object)""", """
                const error = new RangeError('x');
                error.bytes = Object.assign(new Uint8Array(1), { error });
                JSON.stringify(error)""",
                """
                        const object = Object.create(Object.defineProperty({}, 'constructor', { get() { throw new Error('called'); } }));
                        object.self = new Proxy({ object }, {});
                        JSON.stringify(object)""");
    }

    @Test
    public void testInterruptAcrossSurrogatePairs() {
        var vm = context.getVirtualMachine();
        int saved = vm.interruptCounter;
        var json = context.getJSGlobalObject().getJSONObject();
        JSValue[] args = {new JSString("😀".repeat(8192))};
        try {
            vm.interruptCounter = 1;
            context.getRuntime().requestInterrupt();
            assertThatThrownBy(() -> json.stringify(JSUndefined.INSTANCE, args))
                    .isInstanceOf(JSTerminationException.class);
        } finally {
            context.getRuntime().clearInterrupt();
            vm.interruptCounter = saved;
        }
    }

    @Test
    public void testLengthOfProxiedArrays() {
        assertStringWithJavet(
                """
                        const lengths = [0, 2, -1, NaN, '1', 2 ** 32, 1e40, Infinity, { valueOf: () => 1 }, Symbol('length')];
                        lengths.map(length => {
                            const proxy = new Proxy([], { get: (target, key) => key === 'length' ? length : key === 'toJSON' ? undefined : key });
                            try { return JSON.stringify([proxy]); } catch (e) { return `${e.name}: ${e.message}`; }
                        }).join('\\n')""");
    }

    @Test
    public void testNestedDeeperThanTheStack() {
        assertStringWithJavet("""
                let nested = [];
                for (let i = 0; i < 200000; i++) { nested = [nested]; }
                const text = JSON.stringify(nested);
                [text.length, text.lastIndexOf('['), text.indexOf(']')].join()""", """
                let nested = {};
                for (let i = 0; i < 200000; i++) { nested = { nested }; }
                JSON.stringify([nested]).length + ''""",
                """
                        let nested = 'inside';
                        for (let i = 0; i < 100000; i++) { nested = i % 2 ? [i, nested, null] : { before: i, nested, after: undefined }; }
                        const text = JSON.stringify(nested);
                        text.length + text.slice(0, 60) + text.slice(-20) + (JSON.stringify(JSON.parse(text)) === text)""");
    }

    @Test
    public void testNestingThatNeverEnds() {
        assertStringWithJavet("""
                const object = { toJSON() { return [object]; } };
                let result;
                try { JSON.stringify(object); } catch (e) { result = e.name + ': ' + e.message; }
                result""",
                """
                        let result;
                        try { JSON.stringify({}, (key, value) => ({ value })); } catch (e) { result = e.name + ': ' + e.message; }
                        result""",
                """
                        class Node { get next() { return new Node(); } toJSON() { return { next: this.next }; } }
                        let result;
                        try { JSON.stringify(new Node()); } catch (e) { result = e.name + ': ' + e.message; }
                        result""", """
                        const create = () => ({ get child() { return create(); } });
                        let result;
                        try { JSON.stringify(create()); } catch (e) { result = e.name + ': ' + e.message; }
                        result""", """
                        let nested = [];
                        for (let i = 0; i < 20000; i++) { nested = new Proxy([nested], {}); }
                        let result;
                        try { JSON.stringify(nested); } catch (e) { result = e.name + ': ' + e.message; }
                        result""", """
                        let nested = [];
                        for (let i = 0; i < 20000; i++) { nested = [nested]; }
                        let result;
                        try { JSON.stringify(nested, null, 1); } catch (e) { result = e.name + ': ' + e.message; }
                        result""");
    }

    @Test
    public void testQuotedStrings() {
        assertStringWithJavet("JSON.stringify(['', 'a', '\"', '\\\\', 'a\"b', '\\n', 'a\\tb\\u0001'])",
                "JSON.stringify(['\\ud83d\\ude00', 'a\\ud83d\\ude00b', '\\ud83d', '\\ude00a', '\\ude00\\ud83d', 'a\\ud83d'])",
                "JSON.stringify({ '\\ud83d\\ude00z': 1, 'k\"': 2, '': 3 })",
                "[15, 16, 17, 1023, 1024, 5000].map(n => JSON.stringify('x'.repeat(n) + '\"\\ud83d\\ude00' + 'é'.repeat(n))).join()",
                "JSON.stringify('\\ud83d\\ude00'.repeat(3000) + '\\ud83d').length + ''");
    }

    @Test
    public void testRepeatedLayouts() {
        assertStringWithJavet("""
                const make = i => ({ a: i, 11: i + 1, [Symbol()]: 3, 2: i - 1, 'a"b': 'x', b: [i, null] });
                const values = Array.from({ length: 10 }, (_, i) => make(i));
                const text = JSON.stringify(values);
                values[0].a = 100;
                values[0].b[1] = 'updated';
                text + '|' + JSON.stringify(values[0])
                """, """
                const parent = {};
                const obj = Object.assign(Object.create(parent), { x: 1 });
                const results = [JSON.stringify(obj), JSON.stringify(obj)];
                Object.defineProperty(parent, 'toJSON', { get() { return key => key + ':custom'; } });
                results.push(JSON.stringify({ obj }));
                results.join('|')
                """);
    }

    @Test
    public void testSharedObjectIsNotCircular() {
        assertStringWithJavet("""
                const shared = { a: [1] };
                let nested = shared;
                for (let i = 0; i < 40; i++) { nested = [shared, nested, shared.a]; }
                JSON.stringify([shared, { shared }, nested])""");
    }

    @Test
    public void testToJSONOfFunctions() {
        assertStringWithJavet(
                """
                        class Named { static toJSON(key) { return `${key}:${this.name}`; } }
                        const callable = Object.assign(() => 1, { toJSON() { return [1, 2]; } });
                        const proxy = new Proxy(() => 1, { get: (target, key) => key === 'toJSON' ? () => 'proxy' : target[key] });
                        [
                            JSON.stringify(callable), JSON.stringify({ Named, callable, proxy, plain: () => 1 }), JSON.stringify([Named, () => 1]),
                            JSON.stringify(Object.assign(() => 1, { toJSON: () => () => 1 }))
                        ].join('\\n')""");
    }

    @Test
    public void testWhatHappensInWhichOrder() {
        assertStringWithJavet(
                """
                        const log = [];
                        const handler = { get(target, key, receiver) { log.push('get ' + String(key)); return Reflect.get(target, key, receiver); }, ownKeys(target) { log.push('keys'); return Reflect.ownKeys(target); }, getOwnPropertyDescriptor(target, key) { log.push('own ' + String(key)); return Reflect.getOwnPropertyDescriptor(target, key); } };
                        const value = new Proxy({ a: new Proxy([1, new Proxy({ b: 2 }, handler)], handler), c: 3 }, handler);
                        log.push(JSON.stringify(value, function(key, item) { log.push('replace ' + key + Array.isArray(this)); return item; }, ' '));
                        log.join()""",
                """
                        const { proxy, revoke } = Proxy.revocable([], {});
                        const log = [];
                        try { JSON.stringify([{ get a() { revoke(); return 1; } }, proxy]); } catch (e) { log.push(e.name); }
                        try { JSON.stringify([1, { get b() { throw new Error('b'); } }]); } catch (e) { log.push(e.message); }
                        log.join()""");
        assertThat(context.eval("JSON.stringify({ a: [] }, null, 'gap-is-cut-off')").toString())
                .isEqualTo("{\ngap-is-cut\"a\": []\n}");
    }
}
