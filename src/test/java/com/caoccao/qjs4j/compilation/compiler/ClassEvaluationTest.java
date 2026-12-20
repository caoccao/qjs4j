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
}
