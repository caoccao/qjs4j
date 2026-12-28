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
package com.caoccao.qjs4j.vm.function;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.ReclamationCheck;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.exceptions.JSException;
import com.caoccao.qjs4j.exceptions.JSTerminationException;
import com.caoccao.qjs4j.vm.VirtualMachine;

import org.junit.jupiter.api.Test;

import java.lang.ref.WeakReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class InstancePlanTest extends BaseJavetTest {
    /** Ask for the plan directly, so that running the constructor cannot hide a plan that never links. */
    private JSObject construct(String name, JSValue... arguments) {
        JSBytecodeFunction constructor = (JSBytecodeFunction) context.eval(name);
        JSObject instance = null;
        for (int i = 0; i < 3 && instance == null; i++) {
            instance = InstancePlan.tryConstruct(context.getVirtualMachine(), constructor, constructor, arguments, 0,
                    arguments.length);
        }
        return instance;
    }

    private String describe(JSObject instance) {
        context.getGlobalObject().set(JSPropertyKey.fromString("instance"), instance);
        return context
                .eval("""
                        Reflect.ownKeys(instance).map((key) => {
                          const d = Object.getOwnPropertyDescriptor(instance, key);
                          return key + '=' + JSON.stringify(d.value) + (d.writable && d.enumerable && d.configurable ? '' : '!');
                        }).join(' ')
                        """)
                .toString();
    }

    @Test
    public void testArgumentsReachEveryLevel() {
        context.eval("""
                class Base { constructor(x, y) { this.x = x; this.y = y; } }
                class Middle extends Base { constructor(a, b, c) { super(b, a); this.c = c; } }
                class Passing extends Middle {}
                class Leaf extends Passing { constructor(p, q) { super(q, 'two', p, 4); this.x = 'leaf'; this.p = p; } }
                """);
        JSObject leaf = construct("Leaf", JSNumber.of(1), JSNumber.of(2), JSNumber.of(3));
        assertThat(describe(leaf)).isEqualTo("x=\"leaf\" y=2 c=1 p=1");
        assertThat(context.eval("Object.getPrototypeOf(instance) === Leaf.prototype").toString()).isEqualTo("true");
        // A missing argument is undefined, at whatever level it is missing.
        assertThat(describe(construct("Leaf"))).isEqualTo("x=\"leaf\" y=undefined c=undefined p=undefined");
        assertThat(describe(construct("Passing", JSNumber.of(1)))).isEqualTo("x=undefined y=1 c=undefined");
    }

    @Test
    public void testArgumentsStayOnTheOperandStack() {
        assertStringWithJavet("""
                class Pair { constructor(a, b) { this.a = a; this.b = b; } }
                const seen = [];
                for (let i = 0; i < 6; i++) {
                  const nested = [i, new Pair(new Pair(i, new Pair()), i + 1), new Pair(...[i, 2, 3]), i];
                  seen.push(JSON.stringify(nested));
                }
                seen.join()
                """);
    }

    @Test
    public void testChangesBetweenInstances() {
        assertStringWithJavet("""
                class A { constructor(x) { this.x = x; } }
                class B extends A { constructor(x, y) { super(x); this.y = y; } }
                const log = [];
                const describe = (o) => Object.entries(o).join('/') + (Object.getPrototypeOf(o) === B.prototype);
                const make = () => { for (let i = 0; i < 5; i++) log.push(describe(new B(i, -i))); };
                make();
                Object.defineProperty(A.prototype, 'x', { set(v) { log.push('set ' + v); }, configurable: true });
                make();
                delete A.prototype.x;
                make();
                Object.defineProperty(Object.prototype, 'y', { value: 1, writable: false, configurable: true });
                try { new B(1, 2); } catch (e) { log.push(e.name); }
                delete Object.prototype.y;
                make();
                Object.setPrototypeOf(B, class { constructor(x) { this.other = x; } });
                make();
                Object.setPrototypeOf(B, Array);
                log.push(Array.isArray(new B(3, 4)), new B(3, 4).length);
                Object.setPrototypeOf(B, A);
                Object.setPrototypeOf(B.prototype, null);
                make();
                Object.setPrototypeOf(B.prototype, new Proxy({}, {
                  set(target, key, value, receiver) {
                    log.push('trap ' + key);
                    return Reflect.set(target, key, value, receiver);
                  },
                }));
                log.push(Object.keys(new B(1, 2)).length);
                log.join('|')
                """, """
                function F(x) { this.x = x; }
                const log = [], old = F.prototype;
                for (let i = 0; i < 12; i++) {
                  if (i === 4) F.prototype = { get tag() { return 'new'; } };
                  if (i === 8) F.prototype = 7;
                  const f = new F(i);
                  log.push(f.x, f.tag, Object.getPrototypeOf(f) === old, Object.getPrototypeOf(f) === Object.prototype);
                }
                log.join()
                """, """
                class A { constructor(v) { this.v = v; } }
                const log = [];
                for (let i = 0; i < 40; i++) {
                  // The prototype gets a new shape before every instance, and the name of a field now and then.
                  A.prototype['m' + i] = i;
                  if (i % 10 === 9) A.prototype.v = 'inherited';
                  log.push(new A(i).v, Object.keys(new A(i)).length);
                }
                log.join()
                """);
    }

    @Test
    public void testClassesOfOneSourceKeepApart() {
        assertStringWithJavet(
                """
                        const make = (tag) => {
                          class Base { #secret; constructor(v) { this.#secret = v; this.tag = tag; } static read(o) { return o.#secret; } }
                          return class extends Base { kind = 'fixed'; };
                        };
                        const classes = [make('one'), make('two')], log = [];
                        for (let i = 0; i < 8; i++) {
                          const [One, Two] = classes, a = new One(i), b = new Two(-i);
                          log.push(One.read(a), Two.read(b), a.tag, b.tag, a.kind, a instanceof One, a instanceof Two);
                          try { One.read(b); log.push('leaked'); } catch (e) { log.push(e.name); }
                        }
                        log.join()
                        """);
    }

    @Test
    public void testCodeThatRunsMoreThanStores() {
        for (String type : new String[]{"(class { constructor(x) { this.x = x.y; } })",
                "(class { constructor(x) { this.x = x + 1; } })", "(class { constructor(x) { f(this); } })",
                "(class { constructor(x) { if (x) this.x = x; } })", "(class { constructor(...x) { this.x = x; } })",
                "(class { constructor() { this.x = arguments; } })", "(class { constructor(x) { return x; } })",
                "(class { constructor(x) { this.x = () => this; } })", "(class { constructor(x) { this.x = this; } })",
                "(class { constructor(x) { this.x = this.y; } })", "(class { constructor(x) { this[x] = x; } })",
                "(class { constructor([x]) { this.x = x; } })", "(class { constructor(x = {}) { this.x = x; } })",
                "(class { x = class {}; })", "(class { constructor(x) { this.a = this.b = {}; } })",
                "(class { constructor(x) { this.x = new.target; } })", "(class { constructor(x) { eval('0'); } })",
                "(class extends Object { constructor(x) { super(x); this.x = x; } })"}) {
            assertThat(construct(type, JSNumber.of(1))).as(type).isNull();
        }
        // A parameter that is only written does no harm.
        assertThat(construct("var Writes = class { constructor(x) { x = 1; } }; Writes", JSNumber.of(1))).isNotNull();
    }

    @Test
    public void testCrossRealmConstructor() {
        try (JSContext other = context.getRuntime().createContext()) {
            other.eval("class A { constructor(x) { this.x = x; } } class B extends A {}");
            JSBytecodeFunction foreign = (JSBytecodeFunction) other.eval("B");
            context.getGlobalObject().set(JSPropertyKey.fromString("B"), foreign);
            // A plan belongs to the realm of its constructor, in whichever realm it is linked first.
            for (int i = 0; i < 4; i++) {
                JSObject own = (JSObject) other.eval("new B('value')");
                JSObject from = (JSObject) context.eval("new B('value')");
                assertThat(own.getPrototype()).isSameAs(from.getPrototype())
                        .isSameAs(foreign.get(JSPropertyKey.PROTOTYPE));
                assertThat(own.get("x")).hasToString("value");
                assertThat(from.get("x")).hasToString("value");
            }
            VirtualMachine virtualMachine = context.getVirtualMachine();
            assertThat(InstancePlan.tryConstruct(virtualMachine, foreign, foreign, JSValue.NO_ARGS, 0, 0)).isNull();
        }
    }

    @Test
    public void testDefaults() {
        context.eval("""
                class Base { constructor(x = 'x', y, z = undefined) { this.x = x; this.y = y; this.z = z; } }
                class Leaf extends Base { constructor(a = 1, b) { super(b, a, b); this.a = a; } }
                class Fixed extends Base { constructor() { super(undefined, null, 0); } }
                """);
        assertThat(describe(construct("Base"))).isEqualTo("x=\"x\" y=undefined z=undefined");
        assertThat(describe(construct("Leaf"))).isEqualTo("x=\"x\" y=1 z=undefined a=1");
        assertThat(describe(construct("Leaf", JSUndefined.INSTANCE, JSNull.INSTANCE)))
                .isEqualTo("x=null y=1 z=null a=1");
        assertThat(describe(construct("Fixed", JSNumber.of(5)))).isEqualTo("x=\"x\" y=null z=0");
        assertStringWithJavet(
                """
                        class P { constructor(x = 0, y = 'y', { length } = 'abc') { this.x = x; this.y = y; this.n = length; } }
                        class Q { constructor(x = 0, y = x) { this.x = x; this.y = y; } }
                        class R { constructor(x = 0, y = true) { x = y; this.x = x; const old = this.x; this.x = 5; this.y = old; } }
                        const log = [];
                        for (let i = 0; i < 5; i++) {
                          for (const C of [P, Q, R]) {
                            log.push(new C(), new C(undefined, i), new C(null), new C(i, undefined), new C(NaN, ''));
                          }
                        }
                        JSON.stringify(log) + R.length + Q.length
                        """);
    }

    @Test
    public void testDepthAndInterrupts() {
        context.eval("""
                class A { constructor(x) { this.x = x; } }
                class B extends A { constructor(x) { super(x); this.y = x; } }
                """);
        assertThat(construct("B", JSNumber.of(1))).isNotNull();
        VirtualMachine virtualMachine = context.getVirtualMachine();
        JSBytecodeFunction constructor = (JSBytecodeFunction) context.eval("B");
        int saved = virtualMachine.interruptCounter;
        try {
            virtualMachine.interruptCounter = 1000;
            assertThat(InstancePlan.tryConstruct(virtualMachine, constructor, constructor, JSValue.NO_ARGS, 0, 0))
                    .isNotNull();
            int charge = 1000 - virtualMachine.interruptCounter;
            assertThat(charge).isPositive();
            // The host must be polled within the constructors, so they have to run.
            virtualMachine.interruptCounter = charge;
            assertThat(InstancePlan.tryConstruct(virtualMachine, constructor, constructor, JSValue.NO_ARGS, 0, 0))
                    .isNull();
            assertThat(virtualMachine.interruptCounter).isEqualTo(charge);
        } finally {
            virtualMachine.interruptCounter = saved;
        }
        // The function and one activation for each constructor.
        context.setMaxCallDepth(4);
        assertThat(context.eval("(() => new B(7).y)()").toString()).isEqualTo("7");
        context.setMaxCallDepth(3);
        assertThatThrownBy(() -> context.eval("(() => new B(7).y)()")).isInstanceOf(JSException.class)
                .hasMessageContaining("Maximum call stack size exceeded");
        context.setMaxCallDepth(10_000);
        virtualMachine.setExecutionDeadline(System.currentTimeMillis() + 50);
        assertThatThrownBy(() -> context.eval("for (;;) new B(1);")).isInstanceOf(JSTerminationException.class);
    }

    @Test
    public void testEveryValueCanBeStored() {
        context.eval(
                """
                        const text = 'text';
                        class Kinds {
                          a = 1; b = 'two'; c; d = null; e = -1; f = []; g = {}; h = true; i = false; j = -0;
                          #hidden = 5;
                          constructor(k) {
                            this.k = k; this.l = 1e9; this.m = this.k; this.a = 2; this.#hidden = k;
                            const { b } = { b: 1 };
                          }
                        }
                        class Stored {
                          #n;
                          constructor(k) { this.f = []; this.g = {}; this.l = 1.5; this.m = this.o = k; this.p = this.l; this.#n = k; }
                          static read(o) { return o.#n; }
                        }
                        """);
        // Destructuring runs script, so only the second class has a plan.
        assertThat(construct("Kinds", JSNumber.of(3))).isNull();
        JSObject stored = construct("Stored", JSNumber.of(3));
        assertThat(describe(stored)).isEqualTo("f=[] g={} l=1.5 o=3 m=3 p=1.5");
        assertThat(context.eval("Stored.read(instance)").toString()).isEqualTo("3");
        assertThat(construct("Stored").get("f")).isNotSameAs(stored.get("f"));
        assertStringWithJavet("""
                class Kinds {
                  a = 1; b = 'two'; c; d = null; e = -1; f = []; g = {}; h = true; i = false; j = -0; k = 'k';
                  constructor(k) { this.k = k; this.a = 2; }
                }
                const log = [];
                for (let i = 0; i < 4; i++) {
                  const o = new Kinds(i);
                  o.f.push(i);
                  o.g.v = i;
                  o.later = i;
                  log.push(JSON.stringify(o), Object.is(o.j, -0), delete o.b, Object.keys(o).join(''));
                }
                log.join()
                """);
    }

    @Test
    public void testFormerParentsAreReleased() throws InterruptedException {
        JSObject child = (JSObject) context.eval("""
                globalThis.Parent = class { constructor(x) { this.x = x; } };
                class Child extends Parent { constructor(x) { super(x); } }
                for (let i = 0; i < 5; i++) new Child(i);
                Child
                """);
        WeakReference<JSValue> parent = new WeakReference<>(context.eval("Parent"));
        context.eval("""
                Object.setPrototypeOf(Child, Object);
                Object.setPrototypeOf(Child.prototype, Object.prototype);
                delete globalThis.Parent;
                for (let i = 0; i < 5; i++) new Child(i, i, i, i);
                """);
        assertThat(child.getInstancePlan()).isNotNull();
        assertThat(ReclamationCheck.isReclaimed(parent)).as("the plan kept the former parent alive").isTrue();
    }

    @Test
    public void testGlobalUndefined() {
        context.eval("class A { constructor(x, y = undefined) { this.x = undefined; this.y = y; } }");
        assertThat(describe(construct("A", JSNumber.of(1)))).isEqualTo("x=undefined y=undefined");
        assertStringWithJavet("""
                (() => {
                  const log = [], eval2 = eval;
                  function shadowed(undefined) { return class { constructor() { this.x = undefined; } }; }
                  function evaluated(code) { eval(code); return class { constructor() { this.x = undefined; } }; }
                  const classes = [shadowed(1), evaluated('var other = 2'),
                    eval2('(class { constructor() { this.x = undefined; } })')];
                  for (let i = 0; i < 4; i++) log.push(classes.map((C) => String(new C().x)).join());
                  return log.join('|');
                })()
                """);
    }

    @Test
    public void testManyFields() {
        // Past the size of a shared shape an object owns its shape, so instances cannot be created with one.
        assertStringWithJavet("""
                const make = (n) => new Function('v', Array.from({ length: n }, (_, i) => `this.f${i} = v;`).join(' '));
                [1, 5, 63, 64, 65, 90].map((n) => {
                  const C = make(n);
                  let last;
                  for (let i = 0; i < 5; i++) last = new C(i);
                  last.f0 = 'changed';
                  last.more = 1;
                  return Object.keys(last).length + last.f0 + last['f' + (n - 1)] + new C(9).f0;
                }).join()
                """);
    }

    @Test
    public void testNewTargetDecidesThePrototype() {
        assertStringWithJavet("""
                class A { constructor(x) { this.x = x; } }
                class B extends A { constructor(x) { super(x); this.y = x; } }
                class Other {}
                function Plain() {}
                const log = [], name = (o) => Object.getPrototypeOf(o).constructor.name;
                for (let i = 0; i < 6; i++) {
                  for (const target of [A, B, Other, Plain, Array, new Proxy(B, {}), A.bind(null)]) {
                    for (const C of [A, B]) {
                      const o = Reflect.construct(C, [i], target);
                      log.push(name(o) + Object.keys(o));
                    }
                  }
                }
                log.join()
                """);
    }

    @Test
    public void testPlanOfAParentUnderAComplexConstructor() {
        // The outermost constructor runs. Its super call still gets the parent's fields from a plan.
        assertStringWithJavet("""
                const log = [];
                class A { constructor(x) { this.x = x; } }
                class B extends A { constructor(x) { super(x); this.y = 1; } }
                class C extends B { constructor(x) { super(x + 1); this.init(); } init() { this.z = this.x * 2; } }
                class D extends C { constructor(x) { super(x); this.w = x; } }
                for (let i = 0; i < 8; i++) {
                  if (i === 5) Object.defineProperty(B.prototype, 'x', { set(v) { log.push('set' + v); } });
                  for (const K of [D, C, B]) {
                    const o = new K(i);
                    log.push(K.name + JSON.stringify(o), o instanceof K, Object.getPrototypeOf(o) === K.prototype);
                  }
                }
                log.join()
                """);
    }
}
