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
import com.caoccao.qjs4j.core.JSBoolean;
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSRuntime;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import org.junit.jupiter.api.Test;

import java.lang.ref.WeakReference;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The inline caches of named property reads, assignments and object literal definitions: each answer has to stay what
 * the general lookup gives as the objects and their prototypes change.
 */
public class JSPropertyCacheTest extends BaseJavetTest {
    @Test
    public void testAMegamorphicCacheStepsAsideThenRelearns() {
        // Twelve layouts at one site: once it has replaced twice the entries it holds, the cache stops recording and
        // leaves the lookups to the general path, then starts over, so a site whose shapes settle is cached again.
        JSPropertyKey key = JSPropertyKey.fromString("x");
        JSPropertyCache readCache = new JSPropertyCache(key, JSPropertyCache.Operation.GET);
        JSPropertyCache writeCache = new JSPropertyCache(key, JSPropertyCache.Operation.PUT);
        JSPropertyCache defineCache = new JSPropertyCache(key, JSPropertyCache.Operation.DEFINE);
        JSObject[] objects = new JSObject[12];
        JSObject[] prefixes = new JSObject[12];
        for (int i = 0; i < objects.length; i++) {
            objects[i] = (JSObject) context.eval("({ p" + i + ": 0, x: " + i + " })");
            prefixes[i] = (JSObject) context.eval("({ q" + i + ": 0 })");
        }
        for (int i = 0; i < objects.length; i++) {
            assertThat(readCache.recordGet(context, objects[i]).toJavaObject()).isEqualTo((double) i);
            assertThat(writeCache.recordPut(context, objects[i], JSNumber.of(i))).isTrue();
            assertThat(defineCache.define(context, prefixes[i], JSNumber.of(i))).isTrue();
        }
        // Megamorphic: no entry is consulted, and a lookup finds the property without recording it.
        assertThat(readCache.get(context, objects[11])).isNull();
        assertThat(readCache.recordGet(context, objects[11]).toJavaObject()).isEqualTo(11.0);
        assertThat(readCache.get(context, objects[11])).isNull();
        assertThat(writeCache.put(objects[11], JSNumber.of(1))).isFalse();
        assertThat(writeCache.recordPut(context, objects[11], JSNumber.of(111))).isTrue();
        assertThat(objects[11].get(key).toJavaObject()).isEqualTo(111.0);
        assertThat(writeCache.put(objects[11], JSNumber.of(1))).isFalse();
        JSObject fresh = (JSObject) context.eval("({ q11: 0 })");
        assertThat(defineCache.define(context, fresh, JSNumber.of(1))).isTrue();
        assertThat(fresh.get(key).toJavaObject()).isEqualTo(1.0);
        // Within the retry interval the cache starts over and records the shape the site meets now.
        boolean readHit = false;
        boolean writeHit = false;
        for (int i = 0; i < 2048 && !(readHit && writeHit); i++) {
            readHit = readCache.get(context, objects[3]) != null;
            if (!readHit) {
                assertThat(readCache.recordGet(context, objects[3]).toJavaObject()).isEqualTo(3.0);
            }
            writeHit = writeCache.put(objects[4], JSNumber.of(i));
            if (!writeHit) {
                assertThat(writeCache.recordPut(context, objects[4], JSNumber.of(i))).isTrue();
            }
        }
        assertThat(readHit).isTrue();
        assertThat(writeHit).isTrue();
        assertStringWithJavet("""
                var objects = [];
                for (var i = 0; i < 12; i++) { var o = {}; o['p' + i] = i; o.x = i; o.y = -i; objects.push(o); }
                function read(o) { return o.x + o.y * 2; }
                function write(o, v) { o.x = v; }
                var sum = 0;
                for (var round = 0; round < 300; round++) {
                  for (var j = 0; j < objects.length; j++) { write(objects[j], round + j); sum += read(objects[j]); }
                }
                for (var round = 0; round < 3000; round++) sum += read(objects[5]);
                String(sum)""");
    }

    @Test
    public void testAnotherRealmDoesNotRecord() {
        // The realm that records first owns the cache: another realm finds nothing it can use, and records nothing.
        JSPropertyKey key = JSPropertyKey.fromString("value");
        JSPropertyCache readCache = new JSPropertyCache(key, JSPropertyCache.Operation.GET);
        JSPropertyCache writeCache = new JSPropertyCache(key, JSPropertyCache.Operation.PUT);
        JSPropertyCache defineCache = new JSPropertyCache(key, JSPropertyCache.Operation.DEFINE);
        JSObject own = (JSObject) context.eval("({ value: 1 })");
        assertThat(readCache.recordGet(context, own).toJavaObject()).isEqualTo(1.0);
        assertThat(writeCache.recordPut(context, own, JSNumber.of(2))).isTrue();
        assertThat(defineCache.define(context, context.createJSObject(), JSNumber.of(3))).isTrue();
        try (JSRuntime otherRuntime = new JSRuntime(); JSContext other = otherRuntime.createContext()) {
            JSObject foreign = (JSObject) other.eval("({ value: 'other' })");
            assertThat(readCache.get(other, foreign)).isNull();
            assertThat(readCache.recordGet(other, foreign)).isNull();
            assertThat(writeCache.put(foreign, JSNumber.of(4))).isFalse();
            assertThat(writeCache.recordPut(other, foreign, JSNumber.of(4))).isFalse();
            assertThat(defineCache.define(other, other.createJSObject(), JSNumber.of(5))).isFalse();
            assertThat(foreign.get(key).toJavaObject()).isEqualTo("other");
        }
        assertThat(readCache.get(context, own).toJavaObject()).isEqualTo(2.0);
    }

    @Test
    public void testAssignmentCacheFollowsPrototypeChanges() {
        assertStringWithJavet("""
                (() => {
                  const base = {};
                  const make = () => Object.create(base);
                  const assign = (o, v) => { o.value = v; return o; };
                  const before = assign(make(), 1).value;
                  Object.defineProperty(base, 'value', { set(v) { this.seen = v; }, configurable: true });
                  const viaSetter = assign(make(), 2);
                  delete base.value;
                  Object.defineProperty(base, 'value', { value: 0, writable: false, configurable: true });
                  let readOnly;
                  try {
                    readOnly = String(assign(make(), 3).value);
                  } catch (e) {
                    readOnly = e.name;
                  }
                  return [before, viaSetter.seen, Object.hasOwn(viaSetter, 'value'), readOnly].join();
                })()""", """
                (() => {
                  const assign = (o, v) => { o.x = v; return o; };
                  const frozen = Object.freeze({ x: 1 });
                  const sealed = Object.preventExtensions({});
                  const results = [assign({ x: 0 }, 5).x];
                  for (const target of [frozen, sealed]) {
                    try {
                      results.push(String(assign(target, 9).x));
                    } catch (e) {
                      results.push(e.name);
                    }
                  }
                  return results.join();
                })()""");
    }

    /**
     * Objects of almost all built-in classes have ordinary properties, so a cache works for them, too. The others find
     * their properties in ways of their own.
     */
    @Test
    public void testBuiltinClasses() {
        for (String source : new String[]{"new Error('x')", "new AggregateError([])", "new ArrayBuffer(1)",
                "(function* () { })()", "(async function* () { })()", "(() => { }).bind(null)",
                "new DataView(new ArrayBuffer(1))", "new WeakMap()", "new WeakSet()", "new WeakRef({})", "[].values()",
                "new Map().keys()", "''[Symbol.iterator]()", "'a'.matchAll(/a/g)", "Object(1n)", "Object(Symbol())",
                "new FinalizationRegistry(() => { })", "new SharedArrayBuffer(1)", "new Intl.NumberFormat()",
                "Temporal.PlainDate.from('2026-12-31')", "Temporal.Duration.from('P1D')", "new DisposableStack()"}) {
            assertThat(JSObject.PROPERTY_LAYOUT.ordinary((JSObject) context.eval(source))).as(source).isTrue();
        }
        for (String source : new String[]{"new Proxy({}, {})", "(function () { return arguments; })(1)",
                "new Uint8Array(1)", "[1].values().map((x) => x).next()"}) {
            assertThat(JSObject.PROPERTY_LAYOUT.ordinary((JSObject) context.eval(source))).as(source).isFalse();
        }
        assertStringWithJavet(
                """
                        const make = [() => new Error('x'), () => new TypeError('y'), () => new ArrayBuffer(8), () => (function* () { })(),
                          () => (async function* () { })(), () => (function () { }).bind(null), () => new DataView(new ArrayBuffer(8)),
                          () => new WeakMap(), () => new WeakSet(), () => new WeakRef({}), () => [].values(), () => new Map().keys(),
                          () => new Set().values(), () => ''[Symbol.iterator](), () => 'a'.matchAll(/a/g), () => Object(1n),
                          () => Object(Symbol()), () => new Intl.NumberFormat(), () => new SharedArrayBuffer(8)];
                        const run = (list) => {
                          let log = '';
                          for (const f of list) {
                            const o = f(), other = f(), parent = Object.getPrototypeOf(o);
                            const read = (x) => x.extra, own = (x) => x.own, assign = (x, v) => { x.own = v; };
                            let s = '';
                            for (let i = 0; i < 40; i++) {
                              if (i === 10) parent.extra = 'p';
                              if (i === 15) o.extra = 'o';
                              if (i === 20) delete o.extra;
                              if (i === 25) Object.defineProperty(o, 'extra', { get() { return 'g'; }, configurable: true });
                              if (i === 30) delete parent.extra;
                              if (i === 35) Object.freeze(other);
                              try { assign(o, i); assign(other, i * 2); } catch (e) { s += e.name; }
                              s += String(read(o))[0] + String(read(other))[0] + own(o) + own(other);
                            }
                            log += s + (o.constructor === other.constructor) + o.toString().length + ';';
                          }
                          return log;
                        };
                        run(make)
                        """,
                """
                        const errors = [new Error('a'), new RangeError('bb'), new TypeError('ccc')];
                        const run = (n) => {
                          let s = 0;
                          for (let i = 0; i < n; i++) s += errors[i % 3].message.length + errors[i % 3].name.length;
                          errors[1].message = 'longer';
                          errors[2].name = 'N';
                          return s;
                        };
                        [run(3000), run(3000)].join()
                        """,
                """
                        const run = (n) => {
                          function* count() { let i = 0; for (;;) i += yield i; }
                          const g = count(), keys = [{}, {}], map = new WeakMap([[keys[0], 1], [keys[1], 5]]);
                          let s = 0;
                          g.next();
                          for (let i = 0; i < n; i++) s += g.next(1).value + map.get(keys[i & 1]) + (map.has(keys) ? 100 : 0);
                          return s;
                        };
                        [run(300), run(3000)].join()
                        """);
    }

    @Test
    public void testCachedFieldChanges() {
        assertStringWithJavet("""
                (() => {
                  const rows = [{x: 1}, {a: 0, x: 2}, {a: 0, b: 0, x: 3}, {a: 0, b: 0, c: 0, x: 4}];
                  function read(i) { return rows[i].x; }
                  const log = [];
                  for (let i = 0; i < 12; ++i) log.push(read(i % 4));
                  rows[1].x = 20;
                  log.push(read(1));
                  rows[2] = {a: 1, b: 2, x: 30};
                  log.push(read(2));
                  delete rows[0].x;
                  log.push(String(read(0)));
                  Object.defineProperty(rows[3], 'x', {get() { log.push('getter'); return this.c + 40; }});
                  log.push(read(3));
                  rows[2] = new Proxy(rows[2], {get(o, key) { log.push(key); return o[key] + 1; }});
                  log.push(read(2));
                  return log.join();
                })()
                """);
    }

    @Test
    public void testCacheDoesNotKeepAPrototypeAlive() throws InterruptedException {
        // The read recorded the prototype it inherited the property from; once nothing else refers to it, it goes.
        context.eval("function readTag(o) { return o.tag; }");
        JSObject prototype = (JSObject) context.eval("({ tag: 'inherited' })");
        WeakReference<JSObject> reference = new WeakReference<>(prototype);
        context.getGlobalObject().set("temporaryPrototype", prototype);
        assertThat(context.eval("readTag(Object.create(temporaryPrototype))").toJavaObject()).isEqualTo("inherited");
        context.eval("delete globalThis.temporaryPrototype");
        prototype = null;
        // A call as deep as the one the prototype was an argument of, which reuses the operand stack slots it held.
        assertThat(context.eval("readTag({ tag: 'own' }, 0, 0, 0)").toJavaObject()).isEqualTo("own");
        assertThat(ReclamationCheck.isReclaimed(reference)).as("the cache kept the prototype alive").isTrue();
        // The entry whose prototype went matches nothing, and the read records the new chain.
        assertThat(context.eval("readTag(Object.create({ tag: 'again' }))").toJavaObject()).isEqualTo("again");
    }

    @Test
    public void testCacheServesOnlyItsOperation() {
        // What a read recorded proves only that the property can be read: a cache for reads never assigns it.
        JSObject fixed = (JSObject) context.eval("Object.defineProperty({}, 'value', { value: 1, enumerable: true })");
        JSPropertyKey key = JSPropertyKey.fromString("value");
        JSPropertyCache readCache = new JSPropertyCache(key, JSPropertyCache.Operation.GET);
        assertThat(readCache.recordGet(context, fixed).toJavaObject()).isEqualTo(1.0);
        assertThat(readCache.get(context, fixed).toJavaObject()).isEqualTo(1.0);
        assertThat(readCache.put(fixed, JSNumber.of(2))).isFalse();
        assertThat(readCache.recordPut(context, fixed, JSNumber.of(2))).isFalse();
        assertThat(readCache.define(context, context.createJSObject(), JSNumber.of(2))).isFalse();
        assertThat(fixed.get(key).toJavaObject()).isEqualTo(1.0);

        JSObject open = (JSObject) context.eval("({ value: 1 })");
        JSPropertyCache writeCache = new JSPropertyCache(key, JSPropertyCache.Operation.PUT);
        assertThat(writeCache.recordPut(context, open, JSNumber.of(2))).isTrue();
        assertThat(writeCache.put(open, JSNumber.of(3))).isTrue();
        assertThat(writeCache.get(context, open)).isNull();
        assertThat(writeCache.recordGet(context, open)).isNull();
        assertThat(open.get(key).toJavaObject()).isEqualTo(3.0);

        JSPropertyCache defineCache = new JSPropertyCache(key, JSPropertyCache.Operation.DEFINE);
        assertThat(defineCache.define(context, context.createJSObject(), JSNumber.of(4))).isTrue();
        assertThat(defineCache.put(open, JSNumber.of(4))).isFalse();
        assertThat(defineCache.get(context, open)).isNull();
    }

    @Test
    public void testDateReadCache() {
        JSPropertyCache cache = new JSPropertyCache(JSPropertyKey.fromString("getTime"), JSPropertyCache.Operation.GET);
        JSObject first = context.createJSDate(0);
        JSObject second = context.createJSDate(1);
        JSValue method = first.get("getTime");
        assertThat(cache.recordGet(context, first)).isSameAs(method);
        assertThat(cache.get(context, second)).isSameAs(method);
        second.set("getTime", JSBoolean.FALSE);
        assertThat(cache.get(context, second)).isNull();
        assertThat(cache.get(context, first)).isSameAs(method);
        first.setPrototype(context.createJSObject());
        assertThat(cache.get(context, first)).isNull();
    }

    @Test
    public void testDefinitionOnObjectsTheCacheLeavesAlone() {
        // A class field is defined on whatever the constructor returns: an array, or an object that stopped growing.
        assertStringWithJavet("""
                (() => {
                  class Fielded extends Array { tag = 'field'; }
                  const list = new Fielded();
                  class Closed {
                    constructor() { return Object.preventExtensions({}); }
                  }
                  class Late extends Closed { tag = 'late'; }
                  let late;
                  try {
                    new Late();
                    late = 'defined';
                  } catch (e) {
                    late = e.name;
                  }
                  return list.tag + ' ' + Array.isArray(list) + ' ' + late;
                })()""", """
                (() => {
                  const make = (v) => ({ a: v, b: v + 1, a2: v + 2 });
                  const objects = [make(1), make(2), { ...make(3), a: 9 }];
                  return objects.map((o) => Object.keys(o).join('') + o.a).join(' ');
                })()""");
    }

    @Test
    public void testKeyedCollectionReadCache() {
        JSPropertyCache methods = new JSPropertyCache(JSPropertyKey.HAS, JSPropertyCache.Operation.GET);
        JSPropertyCache size = new JSPropertyCache(JSPropertyKey.fromString("size"), JSPropertyCache.Operation.GET);
        JSObject[] receivers = {context.createJSMap(), context.createJSSet()};
        for (JSObject receiver : receivers) {
            assertThat(methods.recordGet(context, receiver)).isSameAs(receiver.get("has"));
            // The inherited size getter must read the live collection.
            assertThat(size.recordGet(context, receiver)).isNull();
        }
        for (JSObject receiver : receivers) {
            assertThat(methods.get(context, receiver)).isSameAs(receiver.get("has"));
            receiver.set("has", JSBoolean.FALSE);
            assertThat(methods.get(context, receiver)).isNull();
            assertThat(methods.recordGet(context, receiver)).isSameAs(JSBoolean.FALSE);
        }
    }

    /** What a compiler gets to know about the receivers stops to hold when they change. */
    @Test
    public void testLayouts() {
        JSPropertyKey key = JSPropertyKey.fromString("x");
        JSPropertyCache reads = new JSPropertyCache(key, JSPropertyCache.Operation.GET);
        assertThat(reads.getLayouts()).isEmpty();
        JSObject own = (JSObject) context.eval("({ a: 0, x: 1 })");
        JSObject heir = (JSObject) context.eval("const base = { x: 2 }; Object.create(base)");
        JSObject wide = (JSObject) context
                .eval("const wide = { x: 3 }; for (let i = 0; i < 100; i++) wide['p' + i] = i; wide");
        for (JSValue receiver : new JSValue[]{own, heir, wide, new JSString("text")}) {
            reads.recordGet(context, receiver);
        }
        List<CachedLayout> layouts = reads.getLayouts();
        assertThat(layouts).extracting(CachedLayout::inherited).containsExactly(false, true, false);
        CachedLayout first = layouts.get(0);
        assertThat(first.version()).isEqualTo(CachedLayout.FIXED);
        assertThat(CachedLayout.read(own, first.type(), first.shape(), first.version(), first.offset()))
                .hasToString("1");
        assertThat(CachedLayout.read(heir, first.type(), first.shape(), first.version(), first.offset())).isNull();
        assertThat(CachedLayout.replaces(own, first.shape(), first.version(), null)).isTrue();
        assertThat(CachedLayout.replaces(own, first.shape(), first.version(), own)).isFalse();
        CachedLayout second = layouts.get(1);
        JSObject prototype = heir.getPrototype();
        assertThat(CachedLayout.inherits(heir, second.type(), second.shape(), second.version(), prototype)).isTrue();
        assertThat(CachedLayout.inherits(heir, second.type(), second.shape(), second.version(), null)).isFalse();
        assertThat(CachedLayout.inherits(heir, second.type(), second.shape(), second.version(), own)).isFalse();
        // An object with so many properties has a shape of its own, which changes in place.
        CachedLayout third = layouts.get(2);
        assertThat(third.version()).isNotEqualTo(CachedLayout.FIXED);
        assertThat(CachedLayout.matches(wide, third.type(), third.shape(), third.version())).isTrue();
        context.eval("delete wide.p5");
        assertThat(CachedLayout.matches(wide, third.type(), third.shape(), third.version())).isFalse();
        assertThat(CachedLayout.replaces(wide, third.shape(), third.version(), null)).isFalse();
        // An assignment that adds the property is no layout.
        JSPropertyCache writes = new JSPropertyCache(key, JSPropertyCache.Operation.PUT);
        assertThat(writes.recordPut(context, (JSObject) context.eval("({ b: 0 })"), JSNumber.of(1))).isTrue();
        assertThat(writes.getLayouts()).isEmpty();
        assertThat(writes.recordPut(context, own, JSNumber.of(1))).isTrue();
        assertThat(writes.getLayouts()).hasSize(1);
    }

    @Test
    public void testMissesAtOneInstructionDoNotDisableAnother() {
        // Two reads of one name share its cache. The first meets only getters, whose misses use up the cache's budget
        // before the second runs at all; the second, which meets plain objects, is cached all the same: past the
        // budget the cache still tries one lookup in so many, and one that records starts the count again.
        context.eval("""
                function read(withGetter, plain) {
                  return withGetter !== null ? withGetter.value : plain.value;
                }
                for (let i = 0; i < 40; i++) {
                  read({ get value() { return 1; } }, null);
                }
                for (let i = 0; i < 200; i++) {
                  read(null, { value: 2 });
                }""");
        JSBytecodeFunction read = (JSBytecodeFunction) context.eval("read");
        int atom = Arrays.asList(read.getBytecode().getAtoms()).indexOf("value");
        JSPropertyCache cache = read.getTemplate().getCaches().getFieldReadCache(atom);
        JSObject plain = (JSObject) context.eval("({ value: 3 })");
        assertThat(cache.get(context, plain).toJavaObject()).isEqualTo(3.0);
    }

    /** A cache remembers that there is no property, until one appears on an object or on what it inherits from. */
    @Test
    public void testMissingProperties() {
        JSPropertyCache cache = new JSPropertyCache(JSPropertyKey.fromString("late"), JSPropertyCache.Operation.GET);
        context.eval("var parent = { a: 1 }, child = Object.create(parent), orphan = Object.create(null)");
        JSObject child = (JSObject) context.eval("child");
        JSObject orphan = (JSObject) context.eval("orphan");
        assertThat(cache.get(context, child)).isNull();
        assertThat(cache.recordGet(context, child)).isSameAs(JSUndefined.INSTANCE);
        assertThat(cache.get(context, child)).isSameAs(JSUndefined.INSTANCE);
        assertThat(cache.get(context, orphan)).isNull();
        assertThat(cache.recordGet(context, orphan)).isSameAs(JSUndefined.INSTANCE);
        assertThat(cache.get(context, orphan)).isSameAs(JSUndefined.INSTANCE);
        context.eval("parent.late = 5; Object.setPrototypeOf(orphan, parent)");
        assertThat(cache.get(context, child)).isNull();
        assertThat(cache.recordGet(context, child).toJavaObject()).isEqualTo(5.0);
        assertThat(cache.get(context, child).toJavaObject()).isEqualTo(5.0);
        assertThat(cache.get(context, orphan).toJavaObject()).isEqualTo(5.0);
        context.eval("delete parent.late; Object.prototype.late = 6");
        assertThat(cache.get(context, child)).isNull();
        assertThat(cache.recordGet(context, child).toJavaObject()).isEqualTo(6.0);
        context.eval("delete Object.prototype.late");
        // All objects have the layouts again for which the cache knows that there is no such property.
        assertThat(cache.get(context, child)).isSameAs(JSUndefined.INSTANCE);
        assertStringWithJavet("""
                const list = [{ a: { b: 1 } }, {}, { a: null }, Object.create({ a: { b: 5 } }), Object.create(null)];
                const run = (n) => { let s = 0; for (let i = 0; i < n; i++) s += list[i % 5].a?.b ?? 100; return s; };
                const first = [run(3000), run(3000)];
                Object.prototype.a = { b: 7 };
                const second = run(3000);
                delete Object.prototype.a;
                Object.setPrototypeOf(list[4], { a: { b: 9 } });
                list[1].a = { b: 11 };
                [first, second, run(3000)].join()
                """,
                """
                        const run = (o, n) => { let s = 0; for (let i = 0; i < n; i++) s += o.flag === undefined ? 1 : 100; return s; };
                        const proxy = Object.create(new Proxy({}, { get: (target, key) => key === 'flag' ? 1 : undefined }));
                        const getter = { get flag() { return undefined; } };
                        class Options { read(n) { return run(this, n); } }
                        const options = new Options(), first = options.read(3000);
                        Options.prototype.flag = true;
                        [run({}, 3000), run(proxy, 3000), run(getter, 3000), first, options.read(3000), run(run, 3000), run([], 3000)].join()
                        """);
    }

    @Test
    public void testPrimitiveAndObjectReadCache() {
        JSPropertyCache cache = new JSPropertyCache(JSPropertyKey.TO_STRING, JSPropertyCache.Operation.GET);
        JSValue[] receivers = {JSString.of('a'), JSNumber.of(1), JSBoolean.TRUE, context.createJSObject()};
        JSValue[] methods = {context.eval("String.prototype.toString"), context.eval("Number.prototype.toString"),
                context.eval("Boolean.prototype.toString"), context.eval("Object.prototype.toString")};
        for (int i = 0; i < receivers.length; i++) {
            assertThat(cache.recordGet(context, receivers[i])).isSameAs(methods[i]);
        }
        try (JSRuntime runtime = new JSRuntime(); JSContext other = runtime.createContext()) {
            assertThat(cache.get(other, JSNumber.of(1))).isNull();
            assertThat(cache.recordGet(other, JSNumber.of(1))).isNull();
        }
        for (int i = 0; i < receivers.length; i++) {
            assertThat(cache.get(context, receivers[i])).isSameAs(methods[i]);
        }
    }

    @Test
    public void testReadCacheFollowsPrototypeChanges() {
        assertIntegerWithJavet("""
                (() => {
                  function Base() {}
                  Base.prototype.m = 1;
                  const o = new Base();
                  const read = (x) => x.m;
                  const first = read(o);
                  Base.prototype.n = 2;
                  const second = read(o);
                  Base.prototype.m = 10;
                  const third = read(o);
                  Object.setPrototypeOf(o, { m: 100 });
                  return first + second + third + read(o);
                })()""");
        assertStringWithJavet("""
                (() => {
                  const read = (x) => x.describe();
                  String.prototype.describe = function () { return 'string ' + this.length; };
                  Number.prototype.describe = function () { return 'number ' + this; };
                  Boolean.prototype.describe = function () { return 'boolean ' + this; };
                  const results = ['abc', 42, true].map(read);
                  delete String.prototype.describe;
                  delete Number.prototype.describe;
                  delete Boolean.prototype.describe;
                  return results.join();
                })()""", """
                (() => {
                  const read = (x) => x.value;
                  const proxy = new Proxy({}, { get: () => 'trap' });
                  const getter = { get value() { return 'getter'; } };
                  const results = [];
                  for (let i = 0; i < 20; i++) {
                    results.push(read(i % 2 ? proxy : getter));
                  }
                  results.push(read({ value: 'plain' }));
                  return results.slice(-3).join();
                })()""");
    }

    /** Typed arrays have ordinary properties, unless the name is that of a number. */
    @Test
    public void testTypedArrays() {
        assertStringWithJavet(
                """
                        const bytes = new Uint8Array([1, 2, 3]);
                        bytes.label = 5;
                        Uint8Array.prototype.Infinity = 9;
                        Uint8Array.prototype.extra = 4;
                        const run = (n) => {
                          let s = 0;
                          for (let i = 0; i < n; i++) {
                            s += bytes.label + bytes.extra + bytes.BYTES_PER_ELEMENT + bytes.indexOf(2);
                            s += (bytes.Infinity === undefined ? 1 : 1000) + (bytes.NaN === undefined ? 1 : 1000) + (bytes.none === undefined ? 1 : 1000);
                          }
                          return s;
                        };
                        const first = [run(300), run(3000)];
                        bytes.label = 6;
                        Uint8Array.prototype.indexOf = () => 50;
                        const second = run(3000);
                        delete Uint8Array.prototype.indexOf;
                        delete Uint8Array.prototype.Infinity;
                        delete Uint8Array.prototype.extra;
                        [first, second, run(300)].join()
                        """);
    }
}
