package com.caoccao.qjs4j.compilation.compiler;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

class ClassEvaluationTest extends BaseJavetTest {
    @Test
    void classExpressionsWithComputedFieldsLeaveOnlyTheClassOnTheStack() {
        assertStringWithJavet(
                """
                        (()=>{const a=[];a.push(class{['k']=1;static ['s']=2;get ['g'](){return 3}});const C=a[0];
                        return JSON.stringify([a.length,Object.keys(new C()),Object.keys(C),new C().g,[1,class{['k']=1},2].length,
                        (class{static ['s']=1}).s+1,String(class{['k']=1}).length>0])})()
                        """,
                """
                        (()=>{const keyed=[];for(let k=0;k<2;k++)keyed.push(class{[`k${k}`]=k;static [`s${k}`]=k});
                        return JSON.stringify(keyed.map(C=>[Object.keys(new C()),Object.keys(C)]))})()
                        """);
    }

    @Test
    void onlyBaseConstructionReadsNewTargetPrototype() {
        assertStringWithJavet("""
                const events = [];
                function Target() {}
                const target = new Proxy(Target, {
                  get(t, key) { events.push(key); return t[key]; }
                });
                class Base { constructor() { events.push(new.target === target); } }
                class Mid extends Base {}
                class Derived extends Mid {
                  constructor() { events.push('before'); super(); events.push('after'); }
                }
                const value = Reflect.construct(Derived, [], target);
                events.push(Object.getPrototypeOf(value) === Target.prototype);
                events.join()
                """, """
                const target = new Proxy(function() {}, { get() { throw new Error('unexpected lookup'); } });
                class Derived extends Object { constructor() { return { ok: 'returned' }; } }
                Reflect.construct(Derived, [], target).ok
                """);
    }

    @Test
    void reevaluatedClassesKeepTheirOwnPrivateMethods() {
        assertStringWithJavet("""
                (()=>{const classes=[];for(let i=0;i<3;i++){class C {#x=i;#m(){return this.#x}
                get #g(){return this.#m()+10} set #s(v){this.#x=v} read(){this.#s=this.#g;return this.#m()}
                method(){return this.#m}};classes.push(C)}
                const out=classes.map(C=>new C().read());
                out.push(new classes[0]().method()===new classes[1]().method());
                return JSON.stringify(out)})()
                """, """
                (()=>{const classes=[];for(let i=0;i<3;i++){const C=class {#x=i;#m(){return this.#x}
                get #g(){return this.#m()+10} set #s(v){this.#x=v} read(){this.#s=this.#g;return this.#m()}
                method(){return this.#m}};classes.push(C)}
                const out=classes.map(C=>new C().read());
                out.push(new classes[0]().method()===new classes[1]().method());
                return JSON.stringify(out)})()
                """, """
                (()=>{const classes=[];for(let i=0;i<3;i++){const C=class C {#x=i;#m(){return this.#x}
                get #g(){return this.#m()+10} set #s(v){this.#x=v} read(){this.#s=this.#g;return this.#m()}
                method(){return this.#m}};classes.push(C)}
                const out=classes.map(C=>new C().read());
                out.push(new classes[0]().method()===new classes[1]().method());
                return JSON.stringify(out)})()
                """,

                """
                        (()=>{const subs=[];for(let k=0;k<2;k++){class B{#b=k;#bm(){return this.#b}readBase(){return this.#bm()}}
                        class S extends B{#s=k+100;#sm(){return this.#s}readSub(){return this.#sm()+this.readBase()}}subs.push(S)}
                        return JSON.stringify(subs.map(S=>new S().readSub()))})()
                        """,
                """
                        (()=>{const classes=[];let i=0;while(i++<2)classes.push(class{#x=i;#m(){return this.#x}
                        static make(){return new this()}read(){return this.#m()}});
                        return JSON.stringify([classes[0].make().read(),classes[1].make().read()])})()
                        """,
                """
                        (()=>{const out=[];for(const k of [1,2]){const C=class{#m(){return k}static{out.push(new this().read())}read(){return this.#m()}};out.push(new C().read())}
                        return JSON.stringify(out)})()
                        """,
                """
                        (()=>{const classes=[];let i=0;while(i++<2){try{(class{#x=i;#m(){return this.#x}read(){return this.#m()}
                        static{classes.push(this);throw 0}})}catch{}}
                        return JSON.stringify(classes.map(C=>new C().read()))})()
                        """);
    }

    @Test
    void superConstructsBeforeBindingThisAndPropagatesFailures() {
        assertStringWithJavet("""
                const events = [];
                class Base {
                  constructor(n) { events.push(n); if (n === 1) throw 'first'; }
                }
                class Derived extends Base {
                  field = events.push('field');
                  constructor() {
                    try { super(1); } catch (e) { events.push(e); }
                    super(2);
                    try { super(3); } catch (e) { events.push(e.name); }
                  }
                }
                new Derived();
                events.join()
                """, """
                const events = [];
                class Derived extends null {
                  constructor() {
                    try { super(events.push('arg')); } catch (e) { events.push(e.message); }
                    return {};
                  }
                }
                new Derived();
                events.join()
                """);
    }

    @Test
    void superForwardsArgumentsAndNewTargetThroughNestedCalls() {
        assertStringWithJavet("""
                const events = [];
                const parent = new Proxy(class {}, {
                  construct(t, args, target) {
                    events.push(target === Child, args.length, ...args);
                    return { tag: 'replacement' };
                  }
                });
                class Child extends parent {
                  #n = 7;
                  constructor(x) {
                    events.push('prefix', super(x, undefined, x + 3) === this, this.tag, this.#n);
                  }
                }
                new Child(1);
                events.join()
                """, """
                class Base { constructor(x) { this.value = x; this.target = new.target; } }
                class Derived extends Base {
                  constructor() {
                    const run = x => super(x);
                    const result = run(7);
                    this.same = result === this && this.target === Derived;
                  }
                }
                const d = new Derived();
                [d.value, d.same].join()
                """, """
                class List extends Array {
                  constructor(x) { super(1, x, 3); }
                }
                class Derived extends List { constructor() { super(...[2]); } }
                const list = new Derived();
                [list instanceof Derived, Array.isArray(list), list.length, ...list].join()
                """);
    }

    @Test
    public void testComputedKeysAndHeritageHaveTheFunctionAroundTheClass() {
        // Class bodies are strict, but this, super, arguments and new.target are those of the code around the class.
        assertStringWithJavet(
                """
                        (function () {
                          class C {
                            [this.k + 1]() { return 1; }
                            get [this.k + 2]() { return 2; }
                            static [this.k + 3]() { return 3; }
                            [this.k + 4] = 4;
                            static [this.k + 5] = 5;
                            [(() => this.k + 6)()]() { return 6; }
                            [class { static [this.k] = 'nested'; }[this.k]]() { return 7; }
                          }
                          return JSON.stringify([Object.getOwnPropertyNames(C.prototype), Object.getOwnPropertyNames(C), new C()]);
                        }).call({ k: 'key' })""",
                """
                        (function () {
                          class C extends this.mix(this.Base) {}
                          return [Object.getPrototypeOf(C).name, new C().value, new C() instanceof this.Base].join();
                        }).call({ Base: class { value = 1; }, mix(base) { return class Mixed extends base {}; } })""",
                """
                        var key = 'global';
                        var Base = class {};
                        class C extends (this === undefined ? Base : this.Base) { [this === undefined ? key : this.key]() {} }
                        Object.getOwnPropertyNames(C.prototype).join() + (Object.getPrototypeOf(C) === Base);""",
                """
                        const object = {
                          __proto__: { key: 'inherited', mix() { return class Mixed {}; } },
                          method() {
                            class C extends super.mix() { [super.key]() {} }
                            return Object.getPrototypeOf(C).name + Object.getOwnPropertyNames(C.prototype).join();
                          }
                        };
                        object.method();""", """
                        function F(a) {
                          class C { [arguments[0]]() {} [(() => arguments.length)()]() {} [new.target === F]() {} }
                          this.names = Object.getOwnPropertyNames(C.prototype).join();
                        }
                        const receiver = {};
                        F.call(receiver, 'x', 'y');
                        receiver.names + new F('z').names;""", """
                        (function (a = class { [this.k]() {} }) {
                          return Object.getOwnPropertyNames(a.prototype).join();
                        }).call({ k: 'default' })""", """
                        (function () {
                          class C { [this.added = 'k']() {} }
                          return this.added + Object.getOwnPropertyNames(C.prototype).join();
                        }).call({})""");
    }

    @Test
    public void testComputedKeysAreStrictWithTheSloppyReceiver() {
        // The function around the class makes an object of a primitive receiver and the global object of none.
        assertStringWithJavet("""
                (function () {
                  let receiver;
                  class C { [receiver = this]() {} }
                  return typeof receiver + (receiver === this);
                }).call(5)""", """
                (function () {
                  let receiver;
                  class C { [receiver = this]() {} }
                  return String(receiver === globalThis);
                })()""", """
                (function () {
                  class C { [(function () { return typeof this; })()]() {} }
                  return Object.getOwnPropertyNames(C.prototype).join();
                }).call({})""", """
                (function () {
                  try { class C { [undeclared = 5]() {} } } catch (e) { return e.name + typeof undeclared; }
                })()""");
    }

    @Test
    public void testDirectEvalInComputedKeysAndHeritage() {
        assertStringWithJavet("""
                (function () {
                  let local = 'local';
                  class C { [eval('this.k')]() {} [eval('local')]() {} [eval('arguments[0]')]() {} }
                  return Object.getOwnPropertyNames(C.prototype).join();
                }).call({ k: 'key' }, 'argument')""", """
                (function () {
                  let count = 1;
                  class C extends eval('count++; this.Base') { [eval('count++; var hidden = 1; "k"')]() {} }
                  return [count, typeof hidden, Object.getPrototypeOf(C) === this.Base].join();
                }).call({ Base: class {} })""", """
                (function () {
                  try { class C { [eval('C')]() {} } } catch (e) { return e.name + ': ' + e.message; }
                })()""");
    }

    @Test
    public void testFieldNames() {
        assertStringWithJavet(
                """
                        class A {
                          f = function () {}; g = () => 1; h = class {}; i = class Named {}; 'j k' = function () {}; 5 = () => 2;
                          ['c' + 1] = () => 3; static s = () => 4; static name = 'own'; static length = 9;
                        }
                        const a = new A();
                        [a.f, a.g, a.h, a.i, a['j k'], a[5], a.c1, A.s].map((f) => f.name).join() + A.name + A.length
                        """,
                """
                        class A { '7' = 'seven'; b = 1; '0' = 'zero'; 'a-b' = 2; __proto__ = 3; get = 4; static = 5; b = 6; }
                        const log = [];
                        for (let i = 0; i < 4; i++) {
                          const a = new A();
                          log.push(JSON.stringify(a), a[7], Object.getOwnPropertyNames(a), Object.getPrototypeOf(a) === A.prototype);
                        }
                        log.join()
                        """);
    }

    @Test
    public void testFieldValuesStayAsTheyAre() {
        // Only a function written in the class takes the name of the field. A field is not a method either.
        assertStringWithJavet(
                """
                        const nameless = (() => function () {})();
                        const o = { __proto__: { get v() { return 'parent'; } }, m() { return super.v; } };
                        class A {
                          f = nameless; g = parseInt; ['h'] = Math.max; 5 = Math.min; m = o.m; ['m2'] = o.m; v = 'instance';
                          static s = parseFloat; static ['t'] = isNaN; static 6 = o.m;
                        }
                        new A();
                        const literal = { ['a']: nameless, 'b': isFinite, 7: Math.abs, c: Math.ceil, ['d']: o.m, v: 'literal' };
                        [JSON.stringify(nameless.name), parseInt.name, Math.max.name, Math.min.name, parseFloat.name, isNaN.name,
                          isFinite.name, Math.abs.name, Math.ceil.name, o.m(), literal.d(), new A().m2()].join()
                        """,
                """
                        const log = [];
                        class Open { constructor() { return new Proxy({}, {
                          defineProperty(target, key, descriptor) {
                            log.push('trap ' + key + JSON.stringify(descriptor));
                            return Reflect.defineProperty(target, key, descriptor);
                          },
                        }); } }
                        class Traps extends Open { x = 1; y; }
                        class Setter { set x(v) { log.push('setter'); } }
                        class Defines extends Setter { x = 1; z = this.x; }
                        class Late extends Setter { constructor() { super(); return Object.freeze(this); } }
                        class Refused extends Late { x = 1; }
                        for (let i = 0; i < 3; i++) {
                          log.push(JSON.stringify(new Traps()), JSON.stringify(new Defines()));
                          try { new Refused(); } catch (e) { log.push(e.name); }
                        }
                        log.join()
                        """);
    }
}
