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
package com.caoccao.qjs4j.vm.loop;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSNativeFunction;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSRuntime;
import com.caoccao.qjs4j.core.JSRuntimeOptions;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.exceptions.JSTerminationException;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Loops with awaits, calls of {@code then} and runs of jobs with the same handler. Compile at the first opportunity.
 */
public class PromiseLoopTest extends BaseJavetTest {
    @Override
    protected JSRuntime createRuntime() {
        return new JSRuntime(new JSRuntimeOptions().setLoopCompilationThreshold(0));
    }

    private CallbackLoop getLoop(String handler, CallbackLoop.Form form) {
        var template = ((JSBytecodeFunction) context.eval(handler)).getTemplate();
        return template.caches.getCallbackLoop(form, false, false, false, template);
    }

    /** An object can turn up among primitives even when the result is discarded. Its then getter runs exactly once. */
    @Test
    public void testAwaitFallback() {
        assertStringWithJavet("""
                (async () => {
                  const log = [], inputs = Array(5000).fill(1);
                  async function read(a) {
                    let sum = 0;
                    for (let i = 0; i < 5000; i++) sum = (sum + (await a[i])) | 0;
                    return sum;
                  }
                  log.push(await read(inputs));
                  inputs[2711] = { get then() {
                    log.push('get');
                    return resolve => { inputs[2712] = 21; resolve(13); };
                  }};
                  inputs[4001] = Promise.resolve(7);
                  log.push(await read(inputs));
                  return log.join();
                })()""", """
                (async () => {
                  const log = [], values = Array(5000).fill(false);
                  values[3071] = { get then() { log.push('get'); throw 'stop'; } };
                  let i = 0;
                  try { for (; i < 5000; i++) await values[i]; }
                  catch (e) { log.push(i, e); }
                  finally { log.push(await 'end'); }
                  return log.join();
                })()""", """
                (async () => {
                  const values = [0, -0, NaN, true, 'x', null, undefined, Symbol(), 1n];
                  for (const x of values) {
                    if (!Object.is(x, await x)) return 'changed';
                  }
                  return 'same';
                })()""", """
                (async () => {
                  const log = [], p = Promise.resolve(7);
                  await 0;
                  Object.defineProperty(p, 'constructor', { get() {
                    Promise.resolve().then(() => log.push('before promise'));
                    return Promise;
                  }});
                  log.push(await p);
                  const o = { get then() {
                    Promise.resolve().then(() => log.push('before object'));
                    return 0;
                  }};
                  log.push((await o) === o);
                  try { await Promise.reject('rejected'); }
                  catch (e) { log.push(e, await Promise.resolve('ok')); }
                  return log.join();
                })()""");
    }

    @Test
    public void testAwaitInterrupt() {
        context.getGlobalObject().set("stop", new JSNativeFunction(context, "stop", 0, (child, thisArg, args) -> {
            child.getRuntime().requestInterrupt();
            return JSUndefined.INSTANCE;
        }));
        try {
            assertThatThrownBy(() -> context.eval("""
                    var completed = false;
                    (async () => { await 0; stop(); await 1; completed = true; })()"""))
                    .isInstanceOf(JSTerminationException.class);
        } finally {
            context.getRuntime().clearInterrupt();
        }
        assertThat(context.getMicrotaskQueue().isProcessing()).isFalse();
        assertThat(context.eval("completed").toString()).isEqualTo("false");
    }

    /** A job can start another async function, or add work in front of its own next continuation. */
    @Test
    public void testAwaitOrder() {
        assertStringWithJavet("""
                (async () => {
                  const log = [];
                  async function run(n, start) {
                    let sum = 0;
                    for (let i = 0; i < n; i++) {
                      if (i >= start) sum += await (i & 7);
                    }
                    log.push(sum);
                  }
                  await run(5000, 0);
                  const later = run(5000, 4000);
                  log.push('caller');
                  await later;
                  return log.join();
                })()""", """
                (async () => {
                  const log = [];
                  await 0;
                  const other = (async () => {
                    for (let i = 0; i < 6; i++) { log.push('a' + i); await null; }
                  })();
                  for (let i = 0; i < 6; i++) { log.push('b' + i); await undefined; }
                  await other;
                  for (let i = 0; i < 300; i++) {
                    Promise.resolve().then(() => log.push('job' + i));
                    log.push(await i);
                  }
                  return log.join();
                })()""");
    }

    @Test
    public void testAwaitPlan() {
        assertStringWithJavet("""
                async function run(n) {
                  let sum = 0;
                  for (let i = 0; i < n; i++) sum = (sum ^ (await (i * 3))) + (await 1);
                  return String(sum);
                }
                run(10000)""");
        ValueLoop plan = LoopPlans.find((JSBytecodeFunction) context.eval("run"));
        assertThat(plan).isNotNull();
        assertThat(plan.compiled).isNotNull();
    }

    /** A handler can change what the promises of the next iterations and jobs inherit. */
    @Test
    public void testChangedPrototype() {
        assertStringWithJavet("""
                (async () => {
                  const log = [], { constructor } = Promise.prototype;
                  function Other(executor) { log.push('other'); return new constructor(executor); }
                  Other[Symbol.species] = Other;
                  for (let round = 0; round < 3; round++) {
                    let promise = Promise.resolve(0);
                    for (let i = 0; i < 300; i++) {
                      if (i === 270) Promise.prototype.constructor = Other;
                      promise = promise.then((v) => v + 1);
                      if (i === 280) Promise.prototype.constructor = constructor;
                    }
                    log.push(await promise);
                  }
                  return log.join();
                })()""", """
                (async () => {
                  const log = [], { constructor } = Promise.prototype;
                  function Other(executor) { log.push('other'); return new constructor(executor); }
                  Other[Symbol.species] = Other;
                  const chain = (last) => {
                    const promises = [Promise.resolve(0)];
                    for (let i = 0; i < 300; i++) {
                      Promise.prototype.constructor = i === last ? Other : constructor;
                      promises.push(promises[i].then((v) => v + 1));
                    }
                    Promise.prototype.constructor = constructor;
                    return promises[300];
                  };
                  for (let round = 0; round < 4; round++) log.push(await chain(200 + 30 * round));
                  return log.join();
                })()""",
                """
                        (async () => {
                          const log = [], species = Object.getOwnPropertyDescriptor(Promise, Symbol.species);
                          let calls = 0;
                          const handler = (v) => {
                            if (++calls === 150) {
                              Object.defineProperty(Promise, Symbol.species, { get() { log.push('species'); return this; }, configurable: true });
                            }
                            return v + 1;
                          };
                          let promise = Promise.resolve(0);
                          for (let i = 0; i < 300; i++) promise = promise.then(handler);
                          log.push(await promise);
                          for (let i = 0; i < 3; i++) promise = promise.then(handler);
                          Object.defineProperty(Promise, Symbol.species, species);
                          log.push(await promise);
                          return log.join();
                        })()""",
                """
                        (async () => {
                          const log = [], prototype = Promise.prototype, { constructor } = prototype;
                          const chain = async () => {
                            let promise = Promise.resolve(0);
                            for (let i = 0; i < 40; i++) promise = promise.then((v) => v + 1);
                            log.push(await promise);
                          };
                          await chain();
                          delete prototype.constructor;
                          prototype.extra = 1;
                          prototype.constructor = function (executor) { log.push('new'); return new constructor(executor); };
                          await chain();
                          delete prototype.extra;
                          prototype.constructor = constructor;
                          await chain();
                          return log.join();
                        })()""");
    }

    /** {@code catch} calls the method {@code then} of its receiver, whoever has defined that. */
    @Test
    public void testChangedThen() {
        assertStringWithJavet(
                """
                        (async () => {
                          const log = [], { then } = Promise.prototype;
                          const chain = (last) => {
                            let promise = Promise.reject(0);
                            for (let i = 0; i < 300; i++) {
                              promise = promise.catch((v) => { throw v + 1; });
                              if (i === last) promise.then = function (...all) { log.push(all.length); return then.apply(this, all); };
                            }
                            return promise;
                          };
                          for (let round = 0; round < 3; round++) await chain(250).catch((v) => log.push(v));
                          Promise.prototype.then = function (...all) { log.push('p' + all.length); return then.apply(this, all); };
                          const promise = chain(-1);
                          Promise.prototype.then = then;
                          await promise.catch((v) => log.push(v));
                          return log.join();
                        })()""",
                """
                        (async () => {
                          const log = [], prototype = Promise.prototype, { then } = prototype;
                          let calls = 0;
                          const counted = function (...all) { calls++; return then.apply(this, all); };
                          const repeatThen = () => {
                            const promise = Promise.resolve(1), handler = (v) => v;
                            for (let i = 0; i < 1000; i++) { prototype.then = i % 100 === 99 ? counted : then; promise.then(handler); }
                            prototype.then = then;
                          };
                          const repeatCatch = () => {
                            const promise = Promise.resolve(1), handler = (v) => v;
                            for (let i = 0; i < 1000; i++) { prototype.then = i % 100 === 99 ? counted : then; promise.catch(handler); }
                            prototype.then = then;
                          };
                          for (let round = 0; round < 3; round++) { repeatThen(); log.push(calls); repeatCatch(); log.push(calls); }
                          return log.join();
                        })()""",
                """
                        (async () => {
                          const log = [], { then } = Promise.prototype;
                          let promise = Promise.resolve(0), calls = 0;
                          const handler = (v) => {
                            if (++calls === 100) Object.prototype.then = function (resolve) { log.push('object'); resolve(calls); };
                            if (calls === 103) delete Object.prototype.then;
                            return calls % 2 ? { v: calls } : v;
                          };
                          for (let i = 0; i < 300; i++) promise = promise.then(handler);
                          log.push(JSON.stringify(await promise));
                          return log.join();
                        })()""");
    }

    /** Closures of the same code can differ in what they have as {@code this} and in the realm of their caller. */
    @Test
    public void testClosures() {
        assertStringWithJavet(
                """
                        (async () => {
                          const log = [];
                          function Box(x) { this.x = x; this.add = (v) => v + this.x; this.plain = (v) => v + 1; }
                          class Base { get by() { return 5; } }
                          class Heir extends Base { constructor(y) { super(); this.y = y; } get add() { return (v) => v + super.by * this.y; } method(v) { return this === undefined ? v + 1 : v; } }
                          for (let round = 0; round < 3; round++) {
                            let promise = Promise.resolve(0);
                            for (let i = 0; i < 60; i++) promise = promise.then(new Box(i).add);
                            log.push(await promise);
                            for (let i = 0; i < 60; i++) promise = promise.then(new Box(i).plain);
                            log.push(await promise);
                            for (let i = 0; i < 60; i++) promise = promise.then(new Heir(i).add);
                            log.push(await promise);
                            for (let i = 0; i < 60; i++) promise = promise.then(new Heir(i).method);
                            log.push(await promise);
                            for (let i = 0; i < 60; i++) promise = promise.then(function (v) { return arguments.length + typeof this + v; }).then((v) => v.length);
                            log.push(await promise);
                            for (let i = 0; i < 60; i++) promise = promise.then((i & 1 ? (v) => v + 2 : (v) => v * 2 % 1000));
                            log.push(await promise);
                            const same = (v) => v + 1, other = (v) => v + 1;
                            for (let i = 0; i < 60; i++) promise = promise.then(i > 30 ? same : other);
                            log.push(await promise);
                          }
                          return log.join();
                        })()""");
    }

    @Test
    public void testHandlers() {
        assertStringWithJavet(
                """
                        (async () => {
                          const log = [];
                          let sum = 0;
                          const add = (v) => { sum = (sum + v) | 0; return v + 1; }, half = (v) => v / 2, name = (v) => 'n' + v;
                          for (let round = 0; round < 3; round++) {
                            let promise = Promise.resolve(round);
                            for (let i = 0; i < 300; i++) promise = promise.then(add);
                            log.push(await promise, sum);
                            for (let i = 0; i < 300; i++) promise = promise.then(i % 2 ? add : half);
                            log.push(await promise, sum);
                            for (let i = 0; i < 100; i++) promise = promise.then((v) => ({ v, round })).then(({ v }) => v + 1);
                            log.push(await promise);
                            for (let i = 0; i < 100; i++) promise = promise.then((v) => v + i);
                            log.push(await promise);
                            for (let i = 0; i < 100; i++) promise = promise.then(function (v) { return typeof this + arguments.length + v; }).then((v) => v.length);
                            log.push(await promise);
                            for (let i = 0; i < 100; i++) promise = promise.then(name).then(Boolean).then(Number).then();
                            log.push(await promise);
                          }
                          return log.join();
                        })()""",
                """
                        (async () => {
                          const log = [];
                          let calls = 0;
                          const fail = (v) => { if (++calls % 40 === 0) throw new Error('e' + calls); return v + 1; };
                          const repair = (e) => { log.push(typeof e === 'object' ? e.message : e); return calls; };
                          for (let round = 0; round < 3; round++) {
                            let promise = Promise.resolve(0);
                            for (let i = 0; i < 100; i++) promise = promise.then(fail);
                            log.push(await promise.catch(repair));
                            promise = Promise.resolve(0);
                            for (let i = 0; i < 100; i++) promise = promise.then(fail, repair);
                            log.push(await promise);
                            for (let i = 0; i < 100; i++) promise = promise.then(fail).catch(repair).finally(() => { calls++; });
                            log.push(await promise);
                          }
                          return log.join();
                        })()""");
    }

    /** The host can stop a chain that never ends. The interrupt ends the job that is next, and with it the chain. */
    @Test
    public void testInterrupt() {
        context.getGlobalObject().set("stop", new JSNativeFunction(context, "stop", 0, (child, thisArg, args) -> {
            child.getRuntime().requestInterrupt();
            return JSUndefined.INSTANCE;
        }));
        context.eval("""
                var calls, settled = Promise.resolve(), quick = (v) => v;
                var alone = () => { settled.then(alone); if (++calls === 5000) stop(); };
                var among = () => { settled.then(among).then(quick).then(quick); if (++calls === 5000) stop(); };""");
        for (String handler : new String[]{"alone", "among"}) {
            assertThatThrownBy(() -> context.eval("calls = 0; " + handler + "();"))
                    .isInstanceOf(JSTerminationException.class);
            context.getRuntime().clearInterrupt();
            assertThat(context.getMicrotaskQueue().isProcessing()).isFalse();
            context.getVirtualMachine().setExecutionDeadline(System.currentTimeMillis() + 20000);
            assertThat(context.eval("1 + 1").toString()).as(handler).isEqualTo("2");
            context.getVirtualMachine().setExecutionDeadline(0);
            assertThat(((JSNumber) context.eval("calls")).value()).isBetween(5000.0, 5000.0 + (1 << 17));
        }
        assertStringWithJavet("""
                (async () => {
                  let promise = Promise.resolve(0);
                  for (let i = 0; i < 3000; i++) promise = promise.then((v) => v + 1);
                  return String(await promise);
                })()""");
    }

    /** Chains take turns, and a job that a handler adds comes after those that wait already. */
    @Test
    public void testOrder() {
        assertStringWithJavet("""
                (async () => {
                  const log = [];
                  const write = (v) => { log.push(v); return v + 3; };
                  let chains = [0, 1, 2].map((v) => Promise.resolve(v));
                  for (let i = 0; i < 60; i++) chains = chains.map((promise) => promise.then(write));
                  for (let i = 0; i < 60; i++) chains[i % 3] = chains[i % 3].then(write);
                  log.push(await Promise.all(chains));
                  return log.join();
                })()""",
                """
                        (async () => {
                          const log = [], settled = Promise.resolve('s');
                          let calls = 0;
                          const write = (v) => {
                            log.push(v);
                            if (++calls % 25 === 0) settled.then(write);
                            if (calls % 60 === 0) settled.then((w) => { log.push('late' + w); }).then(() => { log.push('later'); });
                          };
                          for (let i = 0; i < 200; i++) settled.then(write);
                          await null;
                          log.push('between');
                          for (let i = 0; i < 20; i++) await null;
                          return log.join('');
                        })()""",
                """
                        (async () => {
                          const log = [];
                          let resolve;
                          const pending = new Promise((r) => { resolve = r; }), values = [];
                          for (let i = 0; i < 100; i++) values.push(pending.then((v) => { log.push(v + i); return i; }));
                          resolve(7);
                          resolve(8);
                          log.push(await Promise.all(values), await Promise.race(values), await Promise.any(values));
                          return log.join();
                        })()""");
    }

    @Test
    public void testPlans() {
        context.eval("""
                var increment = (v) => (v + 1) | 0, results = [];
                const chain = (length, next) => {
                  let promise = Promise.resolve(0);
                  for (let i = 0; i < length; i++) promise = next(promise);
                  promise.then((v) => { results.push(v); });
                };
                for (let round = 0; round < 3; round++) chain(1000, (promise) => promise.then(increment));""");
        assertThat(context.eval("results.join()").toString()).isEqualTo("1000,1000,1000");
        CallbackLoop loop = getLoop("increment", CallbackLoop.Form.JOBS);
        assertThat(loop.plan).isNotNull();
        assertThat(loop.plan.compiled).as("the handler is a part of the generated code").isNotNull();
        // Closures of the same code share a loop unless they have captured something.
        context.eval(
                """
                        var closures = [];
                        const create = () => { const closure = (v) => (v + 2) | 0; closures.push(closure); return closure; };
                        const capture = (by) => { const closure = (v) => (v + by) | 0; closures.push(closure); return closure; };
                        chain(1000, (promise) => promise.then(create()));""");
        context.eval("chain(1000, (promise) => promise.then(capture(3)))");
        assertThat(context.eval("results.slice(3).join()").toString()).isEqualTo("2000,3000");
        assertThat(getLoop("closures[0]", CallbackLoop.Form.CLOSURE_JOBS).plan).isNotNull();
        assertThat(getLoop("closures[1000]", CallbackLoop.Form.CLOSURE_JOBS).plan).isNull();
    }

    @Test
    public void testResults() {
        assertStringWithJavet(
                """
                        (async () => {
                          const log = [];
                          const results = [1, 'a', null, undefined, true, 5n, Symbol.iterator, [1, 2], { a: 1 }, { then: 5 }, () => 1, new Map(),
                            { then(resolve) { log.push('thenable'); resolve('t'); } }, Promise.resolve('p'), Promise.reject('r'),
                            { get then() { log.push('getter'); return undefined; } }, Object.create({ then(resolve, reject) { reject('i'); } }),
                            { get then() { throw 'thrown'; } }, new Proxy({}, { get(target, key) { log.push(String(key)); return undefined; } })];
                          for (const result of results) {
                            let calls = 0;
                            const handler = (v) => ++calls === 50 ? result : calls;
                            let promise = Promise.resolve(0);
                            for (let i = 0; i < 60; i++) promise = promise.then(handler, (e) => { log.push('failed ' + e); return calls; });
                            log.push(await promise);
                            calls = 0;
                            promise = Promise.resolve(0);
                            for (let i = 0; i < 50; i++) promise = promise.then(handler);
                            const last = await promise.catch((e) => 'caught ' + e);
                            log.push(last === result ? 'same' : typeof last + String(last));
                          }
                          return log.join();
                        })()""",
                """
                        (async () => {
                          let self, calls = 0;
                          const handler = (v) => ++calls === 40 ? self : v;
                          let promise = Promise.resolve(0);
                          for (let i = 0; i < 40; i++) promise = promise.then(handler);
                          self = promise;
                          return promise.catch((e) => e.name + ': ' + e.message);
                        })()""");
    }

    /** The promise of a subclass settles by way of the functions that its constructor has passed on. */
    @Test
    public void testSubclass() {
        assertStringWithJavet(
                """
                        (async () => {
                          const log = [];
                          class Loud extends Promise {
                            constructor(executor) {
                              super((resolve, reject) => executor((v) => { log.push('resolve ' + v); resolve(v); }, (e) => { log.push('reject ' + e); reject(e); }));
                            }
                          }
                          let promise = Loud.resolve(0);
                          for (let i = 0; i < 12; i++) promise = promise.then((v) => { if (v === 5) throw 'five'; return v + 1; }, (e) => 10);
                          log.push(await promise, promise instanceof Loud, promise.catch() instanceof Loud, promise.finally(() => 1) instanceof Loud);
                          return log.join();
                        })()""",
                """
                        (async () => {
                          const log = [];
                          class Strict extends Promise {
                            constructor(executor) {
                              super((resolve, reject) => executor((v) => { log.push('resolve'); throw 'refused ' + v; }, (e) => { log.push('reject'); reject(e); }));
                            }
                          }
                          const promise = Promise.resolve(1);
                          promise.constructor = { [Symbol.species]: Strict };
                          const strict = promise.then((v) => v + 1);
                          strict.constructor = Promise;
                          log.push(await strict.then(null, (e) => 'caught ' + e));
                          return log.join();
                        })()""",
                """
                        (async () => {
                          class Plain extends Promise { static get [Symbol.species]() { return Promise; } }
                          let promise = Plain.resolve(0);
                          const kinds = [];
                          for (let i = 0; i < 40; i++) { promise = promise.then((v) => v + 1); kinds.push(promise.constructor === Promise); }
                          return kinds.indexOf(false) + ':' + await promise;
                        })()""");
    }
}
