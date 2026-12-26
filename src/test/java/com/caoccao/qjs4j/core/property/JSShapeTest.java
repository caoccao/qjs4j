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
import com.caoccao.qjs4j.ReclamationCheck;
import com.caoccao.qjs4j.core.JSPropertyKey;
import org.junit.jupiter.api.Test;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Shared shapes: objects built the same way share one, also after a deletion, and an object that reconfigures, keeps
 * adding or keeps deleting properties moves to a shape of its own.
 */
public class JSShapeTest extends BaseJavetTest {
    @Test
    public void testAttributeChangeGivesTheObjectItsOwnShape() {
        JSShape root = JSShape.createRoot();
        JSShape shared = root.addProperty(key("a"), JSShape.DEFAULT_DATA);
        assertThat(shared.changeFlags(0, JSShape.DEFAULT_DATA)).isSameAs(shared);
        JSShape owned = shared.changeFlags(0, JSShape.ENUMERABLE);
        assertThat(owned).isNotSameAs(shared);
        assertThat(owned.isShared()).isFalse();
        assertThat(owned.getFlagsAt(0)).isEqualTo(JSShape.ENUMERABLE);
        assertThat(shared.getFlagsAt(0)).isEqualTo(JSShape.DEFAULT_DATA);
        int version = owned.getVersion();
        assertThat(owned.changeFlags(0, JSShape.WRITABLE)).isSameAs(owned);
        assertThat(owned.getVersion()).isGreaterThan(version);
    }

    @Test
    public void testCompactionKeepsTheLiveProperties() {
        JSShape shape = JSShape.createRoot().addProperty(key("a"), JSShape.DEFAULT_DATA);
        shape = shape.addProperty(key("b"), JSShape.DEFAULT_DATA).addProperty(key("c"), JSShape.ENUMERABLE);
        JSShape owned = shape.removeProperty(1);
        assertThat(owned.isShared()).isFalse();
        assertThat(shape.getPropertyOffset(key("b"))).isEqualTo(1);
        int version = owned.getVersion();
        owned.compact();
        assertThat(owned.getVersion()).isGreaterThan(version);
        assertThat(owned.getPropertyCount()).isEqualTo(2);
        assertThat(owned.getPropertyOffset(key("c"))).isEqualTo(1);
        assertThat(owned.getFlagsAt(1)).isEqualTo(JSShape.ENUMERABLE);
        // Nothing left to compact: the shape stays as it is.
        version = owned.getVersion();
        owned.compact();
        assertThat(owned.getVersion()).isEqualTo(version);
        assertThat(owned.toString()).isEqualTo("JSShape{properties=[a, c], total=2, deleted=0, shared=false}");
    }

    @Test
    public void testDeletionLeadsToTheShapeWithoutTheProperty() {
        JSShape root = JSShape.createRoot();
        JSShape ab = root.addProperty(key("a"), JSShape.DEFAULT_DATA).addProperty(key("b"), JSShape.ACCESSOR);
        JSShape abc = ab.addProperty(key("c"), JSShape.ENUMERABLE);
        // Without the last property the object has the shape that it had before.
        assertThat(abc.withoutProperty(2)).isSameAs(ab);
        assertThat(root.addProperty(key("a"), JSShape.DEFAULT_DATA).withoutProperty(0)).isSameAs(root);
        JSShape bc = abc.withoutProperty(0);
        assertThat(bc.isShared()).isTrue();
        assertThat(bc.getPropertyKeys()).extracting(JSPropertyKey::asString).containsExactly("b", "c");
        assertThat(bc.getFlagsAt(0)).isEqualTo(JSShape.ACCESSOR);
        assertThat(bc.getFlagsAt(1)).isEqualTo(JSShape.ENUMERABLE);
        assertThat(abc.withoutProperty(0)).isSameAs(bc);
        // An object that never had the property has the same shape.
        assertThat(root.addProperty(key("b"), JSShape.ACCESSOR).addProperty(key("c"), JSShape.ENUMERABLE)).isSameAs(bc);
        // The property comes back at the end, and removing it again closes the circle.
        assertThat(bc.addProperty(key("a"), JSShape.DEFAULT_DATA).withoutProperty(2)).isSameAs(bc);
        assertThat(abc.toString()).isEqualTo("JSShape{properties=[a, b, c], total=3, deleted=0, shared=true}");
        assertThat(abc.changeFlags(0, 0).withoutProperty(0)).isNull();
    }

    @Test
    public void testDeletionsDoNotGrowTheTreeWithoutBound() {
        // A window of names that moves on never comes back to a shape.
        JSShape shape = JSShape.createRoot();
        for (int i = 0; i < 9; i++) {
            shape = shape.addProperty(key("k" + i), JSShape.DEFAULT_DATA);
        }
        int deletions = 0;
        for (JSShape next = shape.withoutProperty(0); next != null; next = shape.withoutProperty(0)) {
            shape = next.addProperty(key("k" + (9 + deletions++)), JSShape.DEFAULT_DATA);
        }
        assertThat(deletions).isEqualTo(JSShape.MAX_READDED_PROPERTY_COUNT / 9);
        assertThat(shape.isShared()).isTrue();
        // The last property costs nothing.
        assertThat(shape.withoutProperty(8)).isNotNull();
        assertThat(shape.removeProperty(0).isShared()).isFalse();
    }

    @Test
    public void testDictionary() {
        assertStringWithJavet("""
                const d = {}, live = new Map();
                let check = 0;
                for (let i = 0; i < 6000; i++) {
                  const k = 'key' + ((i * 7919) % 1000), size = i < 3000 ? 700 : 5;
                  d[k] = i;
                  live.delete(k) ? 0 : 0;
                  live.set(k, i);
                  while (live.size > size) {
                    const [old] = live.keys();
                    live.delete(old);
                    if (!delete d[old] || old in d) check++;
                  }
                  if (d['key' + (i % 1000)] !== live.get('key' + (i % 1000))) check++;
                }
                const same = Object.entries(d).sort().join() === [...live].sort().join();
                [check, same, Object.keys(d).length, JSON.stringify(d)].join(' ')
                """,
                """
                        // Names whose hash codes are the same, and symbols.
                        const d = {}, names = [], symbols = [];
                        for (let i = 0; i < 64; i++) names.push([...i.toString(2).padStart(6, '0')].map((b) => b === '1' ? 'Aa' : 'BB').join(''));
                        for (let i = 0; i < 20; i++) symbols.push(Symbol(i));
                        [...names, ...symbols].forEach((k, i) => { d[k] = i; });
                        const out = [];
                        names.forEach((k, i) => { if (i % 3) out.push(delete d[k], k in d); });
                        symbols.forEach((k, i) => { if (i % 2) out.push(delete d[k], d[k]); });
                        names.forEach((k) => out.push(d[k]));
                        symbols.forEach((k) => out.push(d[k]));
                        [out, Object.keys(d), Object.getOwnPropertySymbols(d).length].join(' ')
                        """);
    }

    @Test
    public void testLiveShapeKeepsItsPathFromTheRoot() throws InterruptedException {
        // Only the {x, y} shape refers to the {x} shape it was added to, and that keeps the transition through it.
        JSShape root = JSShape.createRoot();
        JSShape xy = root.addProperty(key("x"), JSShape.DEFAULT_DATA).addProperty(key("y"), JSShape.DEFAULT_DATA);
        WeakReference<JSShape> x = new WeakReference<>(root.addProperty(key("x"), JSShape.DEFAULT_DATA));
        assertThat(ReclamationCheck.isReclaimed(x)).as("the {x} shape under a live {x, y} shape").isFalse();
        assertThat(root.addProperty(key("x"), JSShape.DEFAULT_DATA).addProperty(key("y"), JSShape.DEFAULT_DATA))
                .isSameAs(xy);
    }

    @Test
    public void testNewPropertiesReplaceWhatIsThere() {
        assertStringWithJavet(
                """
                        const out = [Object.fromEntries([['a', 1], ['b', 2], ['a', 3], ['1', 4], ['__proto__', 5], [Symbol.iterator, 6]])];
                        out.push({ get a() { return 1; }, b: 2, ...{ b: 3, a: 4 } }, { ...{ a: 1 }, get a() { return 2; } });
                        out.push(JSON.parse('{ "a": 1, "b": { "a": 2, "0": 3 }, "a": [4], "__proto__": 5 }'));
                        const { a, ...rest } = { a: 1, get b() { return 2; }, 3: 4 };
                        out.push(rest, Object.assign({ get c() { return 1; }, d: 1 }, { d: 2 }));
                        out.map((o) => Reflect.ownKeys(o).map((k) => String(k) + JSON.stringify(Object.getOwnPropertyDescriptor(o, k)))).join(' | ')
                        """,
                """
                        const names = [(a, b) => 1, function f(a) {}, class C {}, async () => 1, function* g(a, b, c) {}, { m() {} }.m, (() => {}).bind(null)];
                        names.map((f) => Object.getOwnPropertyNames(f).map((k) => {
                          const d = Object.getOwnPropertyDescriptor(f, k);
                          return [k, k === 'prototype' ? '' : d.value, d.writable, d.enumerable, d.configurable];
                        })).join(' | ')
                        """,
                """
                        const log = [];
                        for (const o of [Object.freeze({ a: 1 }), Object.preventExtensions({ a: 1 }), Object.seal({ a: 1 })]) {
                          for (const k of ['a', 'b']) {
                            log.push(Reflect.defineProperty(o, k, { value: 2, writable: true, enumerable: true, configurable: true }), o[k]);
                            log.push(Reflect.set({ __proto__: null }, k, 3, o), o[k], Reflect.set(o, k, 4), o[k]);
                          }
                        }
                        log.join()
                        """);
    }

    @Test
    public void testObjectsBuiltAlikeShareShapes() {
        JSShape root = JSShape.createRoot();
        JSShape first = root.addProperty(key("x"), JSShape.DEFAULT_DATA).addProperty(key("y"), JSShape.DEFAULT_DATA);
        JSShape second = root.addProperty(key("x"), JSShape.DEFAULT_DATA).addProperty(key("y"), JSShape.DEFAULT_DATA);
        assertThat(second).isSameAs(first);
        assertThat(first.isShared()).isTrue();
        assertThat(first.getVersion()).isZero();
        // Another key, or the same key with other attributes, is another transition.
        JSShape other = root.addProperty(key("x"), JSShape.ENUMERABLE);
        assertThat(other).isNotSameAs(root.addProperty(key("x"), JSShape.DEFAULT_DATA));
        assertThat(root.addProperty(key("x"), JSShape.ENUMERABLE)).isSameAs(other);
        assertThat(root.addProperty(key("z"), JSShape.DEFAULT_DATA))
                .isSameAs(root.addProperty(key("z"), JSShape.DEFAULT_DATA));
        assertThat(first.toString()).isEqualTo("JSShape{properties=[x, y], total=2, deleted=0, shared=true}");
    }

    @Test
    public void testShapeAttributesThroughScript() {
        assertStringWithJavet("""
                (() => {
                  const make = () => ({ a: 1, b: 2 });
                  const plain = make();
                  const reconfigured = make();
                  Object.defineProperty(reconfigured, 'a', { enumerable: false });
                  const deleted = make();
                  delete deleted.a;
                  deleted.a = 3;
                  return [Object.keys(plain), Object.keys(reconfigured), Object.keys(deleted)].join(' | ');
                })()""");
    }

    @Test
    public void testSharedTreeStopsGrowing() {
        JSShape root = JSShape.createRoot();
        // Held, so that the children the root refers to weakly stay alive.
        List<JSShape> children = new ArrayList<>();
        for (int i = 0; i <= JSShape.MAX_TRANSITIONS; i++) {
            JSShape child = root.addProperty(key("k" + i), JSShape.DEFAULT_DATA);
            assertThat(child.isShared()).isTrue();
            children.add(child);
        }
        // The root records its first transition and as many more as it may: the next property is the object's own.
        JSShape beyond = root.addProperty(key("beyond"), JSShape.DEFAULT_DATA);
        assertThat(beyond.isShared()).isFalse();
        assertThat(beyond.getPropertyOffset(key("beyond"))).isZero();

        JSShape wide = root.addProperty(key("k0"), JSShape.DEFAULT_DATA);
        for (int i = 1; i < JSShape.MAX_SHARED_PROPERTY_COUNT; i++) {
            wide = wide.addProperty(key("p" + i), JSShape.DEFAULT_DATA);
        }
        assertThat(wide.isShared()).isTrue();
        assertThat(wide.getPropertyOffset(key("p40"))).isEqualTo(40);
        JSShape dictionary = wide.addProperty(key("last"), JSShape.DEFAULT_DATA);
        assertThat(dictionary.isShared()).isFalse();
        assertThat(dictionary.getPropertyCount()).isEqualTo(JSShape.MAX_SHARED_PROPERTY_COUNT + 1);
        // An owned shape grows in place.
        assertThat(dictionary.addProperty(key("more"), JSShape.DEFAULT_DATA)).isSameAs(dictionary);
        assertThat(dictionary.getPropertyOffset(key("more"))).isEqualTo(JSShape.MAX_SHARED_PROPERTY_COUNT + 1);
        assertThat(children).hasSize(JSShape.MAX_TRANSITIONS + 1);
    }

    @Test
    public void testValuesFollowTheirProperties() {
        assertStringWithJavet(
                """
                        const out = [];
                        const make = () => ({ a: 1, get b() { return this.c + 'b'; }, c: 3, set d(v) { this.a = v; }, e: 5, [Symbol.iterator]: 6 });
                        for (const first of ['a', 'b', 'c', 'd', 'e', Symbol.iterator]) {
                          for (const second of ['a', 'b', 'c', 'd', 'e', 'none']) {
                            const o = make();
                            out.push(delete o[first], delete o[second], first in o, second in o);
                            o.d = 7;
                            o.b = 8;
                            out.push(Object.entries(o), o[Symbol.iterator], Object.getOwnPropertyNames(o));
                            o[first] = 'back';
                            out.push(JSON.stringify(o), Object.keys({ ...o }));
                          }
                        }
                        out.join(' ')
                        """,
                """
                        // A class instance, a function, an array, a map and a sealed object.
                        class P { constructor() { this.x = 1; this.y = 2; this.z = 3; } get sum() { return this.x + this.y + this.z; } }
                        const p = new P(), f = Object.assign(function f(a, b) {}, { u: 1, v: 2 }), a = Object.assign([1, 2, 3], { u: 1, v: 2 }), m = Object.assign(new Map(), { u: 1, v: 2 }), s = Object.seal({ x: 1 });
                        const out = [delete p.x, p.sum, Object.keys(p), delete p.z, delete p.y, Object.keys(p), p.sum];
                        for (const o of [f, a, m]) out.push(delete o.u, o.u, o.v, Object.keys(o), delete o.v, Object.keys(o));
                        out.push(delete f.name, f.name, f.length, delete a[1], 1 in a, a.length, Reflect.deleteProperty(s, 'x'), s.x);
                        for (const k of ['length', 'x']) { try { (() => { 'use strict'; delete (k === 'x' ? s : a)[k]; })(); } catch (e) { out.push(e.message); } }
                        out.join(' ')
                        """,
                """
                        // Another getter under a name that comes back, through a read site that has seen the first one.
                        const read = (o) => o.g;
                        const o = { x: 1, get g() { return 'first'; } }, out = [];
                        for (let i = 0; i < 100; i++) read(o);
                        delete o.g;
                        out.push(read(o));
                        Object.defineProperty(o, 'g', { get() { return 'second'; }, enumerable: true, configurable: true });
                        out.push(read(o));
                        delete o.g;
                        o.g = 3;
                        out.push(read(o), Object.keys(o));
                        out.join()
                        """);
    }

    private static JSPropertyKey key(String name) {
        return JSPropertyKey.fromString(name);
    }
}
