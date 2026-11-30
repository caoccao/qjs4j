/*
 * Copyright (c) 2025-2026. caoccao.com Sam Cao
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

package com.caoccao.qjs4j.builtins.iterator;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.promise.JSPromise;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The microtask on which each async generator request settles. Every script counts microtasks with a ticker that
 * re-enqueues itself, and logs each event with the tick it happened on, so a result that settles one job early or late
 * changes the output.
 */
public class AsyncGeneratorMicrotaskOrderTest extends BaseJavetTest {
    @Test
    void independentDelegationsInterleave() {
        assertStringWithJavet(
                """
                        (async () => {
                          const results = [];
                          const run = async (name, scenario) => {
                            const out = [];
                            let tick = 0, running = true;
                            (function step() { if (running) { tick++; Promise.resolve().then(step); } })();
                            await scenario((s) => out.push(s + '@' + tick));
                            running = false;
                            results.push(name + ': ' + out.join(', '));
                          };
                          await run('two', async (log) => {
                            async function* inner(t) { yield t + 1; yield t + 2; }
                            async function* g(t) { yield* inner(t); }
                            const a = g('a'), b = g('b');
                            const pending = [];
                            for (let k = 0; k < 2; k++) {
                              pending.push(a.next().then((r) => log('a ' + r.value)), b.next().then((r) => log('b ' + r.value)));
                            }
                            await Promise.all(pending);
                          });
                          await run('delegationAgainstPlainYield', async (log) => {
                            async function* inner() { yield 'i1'; yield 'i2'; }
                            async function* d() { yield* inner(); }
                            async function* p() { yield 'p1'; yield 'p2'; }
                            const a = d(), b = p();
                            await Promise.all([a.next(), b.next(), a.next(), b.next()].map((x) => x.then((r) => log(r.value))));
                          });
                          await run('mixed', async (log) => {
                            async function* inner() { yield 'i1'; }
                            async function* g() { yield 'g1'; yield* inner(); yield 'g2'; }
                            const it = g();
                            for (let k = 0; k < 4; k++) {
                              const r = await it.next();
                              log(r.value + ' ' + r.done);
                            }
                          });
                          await run('nested', async (log) => {
                            async function* a() { yield 1; yield 2; }
                            async function* b() { yield* a(); }
                            async function* c() { yield* b(); }
                            const it = c();
                            for (let k = 0; k < 3; k++) {
                              const r = await it.next();
                              log(r.value + ' ' + r.done);
                            }
                          });
                          return results.join(' / ');
                        })()""");
    }

    @Test
    void queuedRequestsSettleInTheJobThatFinishesTheirPredecessor() {
        assertStringWithJavet(
                """
                        (async () => {
                          const results = [];
                          const run = async (name, scenario) => {
                            const out = [];
                            let tick = 0, running = true;
                            (function step() { if (running) { tick++; Promise.resolve().then(step); } })();
                            await scenario((s) => out.push(s + '@' + tick));
                            running = false;
                            results.push(name + ': ' + out.join(', '));
                          };
                          await run('plain', async (log) => {
                            async function* g() { yield 1; yield 2; }
                            const it = g();
                            await Promise.all([
                              it.next().then((r) => log('n1 ' + r.value)),
                              it.next().then((r) => log('n2 ' + r.value)),
                              it.next().then((r) => log('n3 ' + r.done)),
                            ]);
                          });
                          await run('delegated', async (log) => {
                            async function* inner() { yield 1; yield 2; }
                            async function* g() { yield* inner(); }
                            const it = g();
                            await Promise.all([
                              it.next().then((r) => log('q1 ' + r.value)),
                              it.next().then((r) => log('q2 ' + r.value)),
                              it.next().then((r) => log('q3 ' + r.done)),
                            ]);
                          });
                          await run('returnBetweenYields', async (log) => {
                            async function* g() { try { yield 1; yield 2; } finally { log('fin'); } }
                            const it = g();
                            await Promise.all([
                              it.next().then((r) => log('n ' + r.value)),
                              it.return(Promise.resolve(3)).then((r) => log('ret ' + r.value + ' ' + r.done)),
                              it.next().then((r) => log('after ' + r.done)),
                              it.throw('late').catch((e) => log('thr ' + e)),
                            ]);
                          });
                          await run('delegatedMixed', async (log) => {
                            const inner = {
                              [Symbol.asyncIterator]() { return this; }, i: 0,
                              next(v) { log('next ' + v); return Promise.resolve({ done: ++this.i > 3, value: 'v' + this.i }); },
                              return(v) { log('return ' + v); return Promise.resolve({ done: true, value: 'r' + v }); },
                            };
                            async function* g() { yield* inner; }
                            const it = g();
                            await Promise.all([
                              it.next(1).then((r) => log('n1 ' + r.value)),
                              it.next(2).then((r) => log('n2 ' + r.value)),
                              it.return(3).then((r) => log('ret ' + r.value + ' ' + r.done)),
                              it.next(4).then((r) => log('n4 ' + r.done)),
                            ]);
                          });
                          await run('behindAwait', async (log) => {
                            async function* g() { await null; await null; yield 1; }
                            const it = g();
                            await Promise.all([
                              it.next().then((r) => log('n1 ' + r.value)),
                              it.next().then((r) => log('n2 ' + r.done)),
                            ]);
                          });
                          return results.join(' / ');
                        })()""");
    }

    @Test
    public void requestPromisesAreResolvedThroughTheResultsThen() {
        // AsyncGeneratorCompleteStep resolves the request's promise with the iterator result, so a `then` the result
        // inherits decides it: for a yield, a return, a request on a completed generator and one drained after it.
        assertStringWithJavet(
                """
                        (async () => {
                          const g = (async function* () { yield 1; })();
                          const g2 = (async function* () { yield 1; })();
                          await g2.next();
                          Object.defineProperty(Object.prototype, 'then', { configurable: true,
                            get() {
                              if (Object.hasOwn(this, 'done')) return resolve => resolve(this.value === undefined ? 'u' : this.value);
                            } });
                          try {
                            const queued = [g.next(), g.next(), g.next()];
                            return [...(await Promise.all(queued)), await g.return(5), await g2.return(6), await g2.next(),
                              await (async function* () { return 9; })().next()].join();
                          } finally { delete Object.prototype.then; }
                        })()""");
    }

    @Test
    public void requestsAGetterMakesAreQueuedBehindTheRequestBeingSettled() {
        // A request made while a settlement reads `then` is queued: at a yield the generator is still executing, and
        // after it completes it is draining its queue. V8 instead settles such a request inside the getter, before the
        // one being settled; the specification and these assertions keep queue order.
        context.eval("""
                var log = [];
                var g = (async function* () { log.push('body'); yield 1; })();
                var once = true;
                Object.defineProperty(Object.prototype, 'then', { configurable: true,
                  get() {
                    if (once && Object.hasOwn(this, 'done')) {
                      once = false;
                      log.push('getter ' + this.value);
                      g.next().then(r => log.push('inner ' + r.done));
                      g.return(4).then(r => log.push('return ' + r.value));
                    }
                    return undefined;
                  } });
                g.next().then(r => log.push('outer ' + r.value));
                g.next().then(r => log.push('outerB ' + r.done));""");
        context.processMicrotasks();
        context.eval("delete Object.prototype.then");
        assertThat(context.eval("log.join()").toString())
                .isEqualTo("body,getter 1,outer 1,outerB true,inner true,return 4");
    }

    @Test
    void requestsOnUnstartedOrCompletedGeneratorsSettleWithoutRunningTheBody() {
        assertStringWithJavet("""
                (async () => {
                  const results = [];
                  const run = async (name, scenario) => {
                    const out = [];
                    let tick = 0, running = true;
                    (function step() { if (running) { tick++; Promise.resolve().then(step); } })();
                    await scenario((s) => out.push(s + '@' + tick));
                    running = false;
                    results.push(name + ': ' + out.join(', '));
                  };
                  const values = {
                    plain: () => 5,
                    resolved: () => Promise.resolve(5),
                    pending: () => new Promise((resolve) => Promise.resolve().then(() => resolve(5))),
                    thenable: (log) => ({ then(resolve) { log('then'); resolve(5); } }),
                    rejected: () => Promise.reject('R'),
                  };
                  for (const [kind, make] of Object.entries(values)) {
                    await run('start-' + kind, async (log) => {
                      async function* g() { log('body'); }
                      const it = g();
                      try {
                        const r = await it.return(make(log));
                        log('ret ' + r.value + ' ' + r.done);
                      } catch (e) {
                        log('rej ' + e);
                      }
                      await it.next().then((r) => log('next ' + r.done));
                    });
                    await run('completed-' + kind, async (log) => {
                      async function* g() {}
                      const it = g();
                      await it.next();
                      try {
                        const r = await it.return(make(log));
                        log('ret ' + r.value + ' ' + r.done);
                      } catch (e) {
                        log('rej ' + e);
                      }
                    });
                    await run('queuedBehindReturn-' + kind, async (log) => {
                      async function* g() { log('body'); }
                      const it = g();
                      await Promise.all([
                        it.return(make(log)).then((r) => log('ret ' + r.value), (e) => log('rej ' + e)),
                        it.next().then((r) => log('next ' + r.done)),
                        it.throw('T').catch((e) => log('thr ' + e)),
                        it.return(6).then((r) => log('ret2 ' + r.value)),
                      ]);
                    });
                  }
                  await run('throwAtStart', async (log) => {
                    async function* g() { log('body'); }
                    const it = g();
                    await Promise.all([
                      it.throw('T').catch((e) => log('thr ' + e)),
                      it.next().then((r) => log('next ' + r.done)),
                    ]);
                  });
                  await run('afterCompletion', async (log) => {
                    async function* g() { yield 1; }
                    const it = g();
                    await it.next();
                    await it.next();
                    await Promise.all([
                      it.next().then((r) => log('next ' + r.done)),
                      it.throw('T').catch((e) => log('thr ' + e)),
                      it.next().then((r) => log('next2 ' + r.done)),
                    ]);
                  });
                  await run('constructorGetterThrows', async (log) => {
                    async function* g() {}
                    const it = g();
                    const p = Promise.resolve(7);
                    Object.defineProperty(p, 'constructor', { get() { log('constructor'); throw 'ctor'; } });
                    await Promise.all([
                      it.return(p).catch((e) => log('rej ' + e)),
                      it.next().then((r) => log('next ' + r.done)),
                    ]);
                  });
                  return results.join(' / ');
                })()""");
    }

    @Test
    void returnAtAYieldAwaitsItsValueBeforeFinallyRuns() {
        assertStringWithJavet("""
                (async () => {
                  const results = [];
                  const run = async (name, scenario) => {
                    const out = [];
                    let tick = 0, running = true;
                    (function step() { if (running) { tick++; Promise.resolve().then(step); } })();
                    await scenario((s) => out.push(s + '@' + tick));
                    running = false;
                    results.push(name + ': ' + out.join(', '));
                  };
                  const values = {
                    plain: () => 5,
                    resolved: () => Promise.resolve(5),
                    pending: () => new Promise((resolve) => Promise.resolve().then(() => resolve(5))),
                    thenable: (log) => ({ then(resolve) { log('then'); resolve(5); } }),
                    rejected: () => Promise.reject('R'),
                  };
                  for (const [kind, make] of Object.entries(values)) {
                    await run('finally-' + kind, async (log) => {
                      async function* g() { try { yield 1; } finally { log('fin'); } }
                      const it = g();
                      await it.next();
                      try {
                        const r = await it.return(make(log));
                        log('ret ' + r.value + ' ' + r.done);
                      } catch (e) {
                        log('rej ' + e);
                      }
                    });
                  }
                  await run('rejectionIsThrownAtTheYield', async (log) => {
                    async function* g() { try { yield 1; } catch (e) { log('caught ' + e); yield 2; } }
                    const it = g();
                    await it.next();
                    const r = await it.return(Promise.reject('S'));
                    log('ret ' + r.value + ' ' + r.done);
                  });
                  await run('constructorGetterThrowsAtTheYield', async (log) => {
                    async function* g() { try { yield 1; } catch (e) { log('caught ' + e); } }
                    const it = g();
                    await it.next();
                    const p = Promise.resolve(7);
                    Object.defineProperty(p, 'constructor', { get() { throw 'ctor'; } });
                    const r = await it.return(p);
                    log('ret ' + r.value + ' ' + r.done);
                  });
                  await run('finallyAwaits', async (log) => {
                    async function* g() { try { yield 1; } finally { await null; log('fin'); } }
                    const it = g();
                    await it.next();
                    const r = await it.return(5);
                    log('ret ' + r.value + ' ' + r.done);
                  });
                  await run('finallyYields', async (log) => {
                    async function* g() { try { yield 1; } finally { yield 'f'; log('fin'); } }
                    const it = g();
                    await it.next();
                    const r1 = await it.return(5);
                    log('ret ' + r1.value + ' ' + r1.done);
                    const r2 = await it.next();
                    log('next ' + r2.value + ' ' + r2.done);
                  });
                  await run('throwAtTheYield', async (log) => {
                    async function* g() { try { yield 1; } catch (e) { log('caught ' + e); } }
                    const it = g();
                    await it.next();
                    const r = await it.throw('x');
                    log('thr ' + r.value + ' ' + r.done);
                  });
                  return results.join(' / ');
                })()""");
    }

    @Test
    void syncIteratorWrapperReadsDoneBeforeValueAndClosesOnRejection() {
        assertStringWithJavet("""
                (async () => {
                  const log = [];
                  const sync = {
                    [Symbol.iterator]() { return this; }, i: 0,
                    next() {
                      const i = ++this.i;
                      return {
                        get done() { log.push('done'); return i > 2; },
                        get value() { log.push('value'); return i === 2 ? Promise.reject('R') : i; },
                      };
                    },
                    return() { log.push('return'); return {}; },
                  };
                  try {
                    for await (const x of sync) log.push('x' + x);
                  } catch (e) {
                    log.push('caught ' + e);
                  }
                  return log.join(', ');
                })()""", """
                (async () => {
                  const log = [];
                  const sync = {
                    [Symbol.iterator]() { return this; }, i: 0,
                    next() {
                      const i = ++this.i;
                      return {
                        get done() { log.push('done ' + i); return i > 2; },
                        get value() { log.push('value ' + i); return i; },
                      };
                    },
                  };
                  const values = await Array.fromAsync(sync);
                  log.push(JSON.stringify(values));
                  return log.join(', ');
                })()""", """
                (async () => {
                  const log = [];
                  const sync = {
                    [Symbol.iterator]() { return this; },
                    next() { return { done: false, value: 1 }; },
                    throw(v) { log.push('throw ' + v); return { done: false, value: Promise.reject('TR') }; },
                    return() { log.push('return'); return {}; },
                  };
                  async function* g() { yield* sync; }
                  const it = g();
                  await it.next();
                  try { await it.throw('E'); } catch (e) { log.push('thr ' + e); }
                  return log.join(', ');
                })()""", """
                (async () => {
                  const log = [];
                  const sync = {
                    [Symbol.iterator]() { return this; },
                    next() { return { done: false, value: 1 }; },
                    return(v) { log.push('return ' + v); return { done: true, value: Promise.reject('RR') }; },
                  };
                  async function* g() { try { yield* sync; } finally { log.push('fin'); } }
                  const it = g();
                  await it.next();
                  try { await it.return('V'); } catch (e) { log.push('ret ' + e); }
                  return log.join(', ');
                })()""",
                """
                        (async () => {
                          const log = [];
                          const make = (returnMethod) => ({
                            [Symbol.iterator]() { return this; },
                            next() { return { done: false, value: 1 }; },
                            return: returnMethod,
                          });
                          const cases = {
                            returnThrows: make(() => { throw 'C'; }),
                            returnGivesPrimitive: make(() => 5),
                            returnRejectsValue: make(() => {
                              const value = Promise.reject('V');
                              value.catch(() => {});
                              return { done: true, value };
                            }),
                          };
                          for (const [name, sync] of Object.entries(cases)) {
                            async function* g() { yield* sync; }
                            const it = g();
                            await it.next();
                            try { await it.throw('E'); } catch (e) { log.push(name + ' throw ' + (typeof e === 'object' ? e.name : e)); }
                            const it2 = g();
                            await it2.next();
                            try { await it2.return('E'); } catch (e) { log.push(name + ' return ' + (typeof e === 'object' ? e.name : e)); }
                          }
                          return log.join(', ');
                        })()""");
    }

    @Test
    void syncIteratorWrapperRejectsWhenThrowOrReturnCannotBeCalled() {
        assertStringWithJavet(
                """
                        (async () => {
                          const log = [];
                          const cases = {
                            noThrowNoReturn: { [Symbol.iterator]() { return this; }, next() { return { done: false, value: 1 }; } },
                            throwNotCallable: {
                              [Symbol.iterator]() { return this; }, next() { return { done: false, value: 1 }; }, throw: 5,
                            },
                            throwGetterThrows: {
                              [Symbol.iterator]() { return this; }, next() { return { done: false, value: 1 }; },
                              get throw() { throw 'G'; },
                            },
                            returnNotCallable: {
                              [Symbol.iterator]() { return this; }, next() { return { done: false, value: 1 }; }, return: 5,
                            },
                            returnGetterThrows: {
                              [Symbol.iterator]() { return this; }, next() { return { done: false, value: 1 }; },
                              get return() { throw 'H'; },
                            },
                          };
                          for (const [name, sync] of Object.entries(cases)) {
                            async function* g() { yield* sync; }
                            for (const method of ['throw', 'return']) {
                              const it = g();
                              await it.next();
                              try {
                                const r = await it[method]('E');
                                log.push(name + ' ' + method + ' -> ' + r.value + ' ' + r.done);
                              } catch (e) {
                                log.push(name + ' ' + method + ' !> ' + (typeof e === 'object' ? e.name : e));
                              }
                            }
                          }
                          return log.join(', ');
                        })()""");
    }

    @Test
    void thenIsReadOnceAndDelegatedValuesAreNotAwaited() {
        assertStringWithJavet("""
                (async () => {
                  const log = [];
                  async function* g() {
                    yield { get then() { log.push('then yielded'); } };
                    return { get then() { log.push('then returned'); } };
                  }
                  const it = g();
                  await it.next();
                  await it.next();
                  return log.join(', ');
                })()""", """
                (async () => {
                  const inner = {
                    [Symbol.asyncIterator]() { return this; },
                    next() { return Promise.resolve({ done: false, value: 1 }); },
                    return() { return Promise.resolve({ done: true, value: Promise.resolve('p') }); },
                  };
                  async function* g() { yield* inner; }
                  const it = g();
                  await it.next();
                  const r = await it.return('x');
                  return 'done value is a promise: ' + (r.value instanceof Promise);
                })()""", """
                (async () => {
                  const inner = {
                    [Symbol.asyncIterator]() { return this; }, i: 0,
                    next() { return Promise.resolve({ done: ++this.i > 1, value: Promise.resolve('q') }); },
                  };
                  async function* g() { const v = yield* inner; return v; }
                  const it = g();
                  const r1 = await it.next();
                  const r2 = await it.next();
                  return 'step: ' + (r1.value instanceof Promise) + ', return: ' + (r2.value instanceof Promise);
                })()""", """
                (async () => {
                  const log = [];
                  const inner = {
                    [Symbol.asyncIterator]() { return this; }, i: 0,
                    next() {
                      const done = ++this.i > 2;
                      return Promise.resolve({ done, value: { get then() { log.push('then ' + done); } } });
                    },
                  };
                  async function* g() { yield* inner; }
                  const it = g();
                  await it.next();
                  await it.next();
                  await it.next();
                  return log.join(', ');
                })()""");
    }

    @Test
    void yieldsAwaitsAndReturnsSettleOnV8Ticks() {
        assertStringWithJavet(
                """
                        (async () => {
                          const results = [];
                          const run = async (name, scenario) => {
                            const out = [];
                            let tick = 0, running = true;
                            (function step() { if (running) { tick++; Promise.resolve().then(step); } })();
                            await scenario((s) => out.push(s + '@' + tick));
                            running = false;
                            results.push(name + ': ' + out.join(', '));
                          };
                          await run('yieldPromise', async (log) => {
                            async function* g() { yield Promise.resolve(1); }
                            await g().next().then((r) => log('n1 ' + r.value));
                          });
                          await run('awaitThenYield', async (log) => {
                            async function* g() { await null; yield 1; }
                            await g().next().then((r) => log('n1 ' + r.value));
                          });
                          await run('return', async (log) => {
                            async function* g() { return 5; }
                            await g().next().then((r) => log('n1 ' + r.value + ' ' + r.done));
                          });
                          await run('returnPromise', async (log) => {
                            async function* g() { return Promise.resolve(5); }
                            await g().next().then((r) => log('n1 ' + r.value + ' ' + r.done));
                          });
                          await run('throw', async (log) => {
                            async function* g() { throw 'E'; }
                            await g().next().catch((e) => log('rejected ' + e));
                          });
                          await run('throwAfterAwait', async (log) => {
                            async function* g() { await null; throw 'E'; }
                            const it = g();
                            await Promise.all([
                              it.next().catch((e) => log('rejected ' + e)),
                              it.next().then((r) => log('next ' + r.done)),
                            ]);
                          });
                          await run('returnAwaitsBeforeFinally', async (log) => {
                            async function* g() { try { return Promise.resolve(1); } finally { log('fin'); } }
                            await g().next().then((r) => log('n1 ' + r.value + ' ' + r.done));
                          });
                          await run('returnRejectionIsCaught', async (log) => {
                            async function* g() {
                              try { return Promise.reject('x'); } catch (e) { log('caught ' + e); yield 'c'; } finally { log('fin'); }
                            }
                            const it = g();
                            await it.next().then((r) => log('n1 ' + r.value));
                            await it.next().then((r) => log('n2 ' + r.done));
                          });
                          await run('returnInFinallyAwaits', async (log) => {
                            async function* g() { try { yield 1; } finally { return Promise.resolve('f'); } }
                            const it = g();
                            await it.next();
                            await it.return('X').then((r) => log('ret ' + r.value + ' ' + r.done));
                          });
                          await run('rejectedAwait', async (log) => {
                            async function* g() { try { await Promise.reject('A'); } catch (e) { log('caught ' + e); } yield 1; }
                            await g().next().then((r) => log('n1 ' + r.value));
                          });
                          return results.join(' / ');
                        })()""");
    }

    @Test
    void yieldStarForwardsReturn() {
        assertStringWithJavet(
                """
                        (async () => {
                          const results = [];
                          const run = async (name, scenario) => {
                            const out = [];
                            let tick = 0, running = true;
                            (function step() { if (running) { tick++; Promise.resolve().then(step); } })();
                            await scenario((s) => out.push(s + '@' + tick));
                            running = false;
                            results.push(name + ': ' + out.join(', '));
                          };
                          const mkAsync = (log, opts = {}) => ({
                            [Symbol.asyncIterator]() { return this; }, i: 0,
                            next(v) { log('next ' + v); return Promise.resolve({ done: ++this.i > 2, value: 'v' + this.i }); },
                            ...(opts.noReturn ? {} : {
                              return(v) {
                                log('return ' + v);
                                return opts.result ? opts.result : Promise.resolve({ done: true, value: 'r' + v });
                              },
                            }),
                          });
                          const mkSync = (log, opts = {}) => ({
                            [Symbol.iterator]() { return this; }, i: 0,
                            next(v) { log('next ' + v); return { done: ++this.i > 2, value: 'v' + this.i }; },
                            ...(opts.noReturn ? {} : { return(v) { log('return ' + v); return { done: true, value: 'r' + v }; } }),
                          });
                          const step = async (log, it, method, arg) => {
                            try {
                              const r = await it[method](arg);
                              log(method + ' -> ' + String(r.value) + ' ' + r.done);
                            } catch (e) {
                              log(method + ' !> ' + (e && e.name || e));
                            }
                          };
                          await run('asyncGenerator', async (log) => {
                            async function* inner() { try { yield 1; } finally { log('inner finally'); } }
                            async function* g() { yield* inner(); }
                            const it = g();
                            await step(log, it, 'next');
                            await step(log, it, 'return', 9);
                          });
                          await run('async', async (log) => {
                            async function* g() { yield* mkAsync(log); }
                            const it = g();
                            await step(log, it, 'next');
                            await step(log, it, 'return', 'X');
                            await step(log, it, 'next');
                          });
                          await run('asyncPromiseArgument', async (log) => {
                            async function* g() { yield* mkAsync(log); }
                            const it = g();
                            await step(log, it, 'next');
                            await step(log, it, 'return', Promise.resolve('P'));
                          });
                          await run('asyncNoMethod', async (log) => {
                            async function* g() { try { yield* mkAsync(log, { noReturn: true }); } finally { log('fin'); } }
                            const it = g();
                            await step(log, it, 'next');
                            await step(log, it, 'return', Promise.resolve('X'));
                          });
                          await run('asyncNotDone', async (log) => {
                            async function* g() { yield* mkAsync(log, { result: Promise.resolve({ done: false, value: 'still' }) }); }
                            const it = g();
                            await step(log, it, 'next');
                            await step(log, it, 'return', 'X');
                            await step(log, it, 'next');
                          });
                          await run('asyncPrimitiveResult', async (log) => {
                            async function* g() { yield* mkAsync(log, { result: Promise.resolve(5) }); }
                            const it = g();
                            await step(log, it, 'next');
                            await step(log, it, 'return', 'X');
                          });
                          await run('sync', async (log) => {
                            async function* g() { yield* mkSync(log); }
                            const it = g();
                            await step(log, it, 'next');
                            await step(log, it, 'return', 'X');
                          });
                          await run('syncNoMethod', async (log) => {
                            async function* g() { yield* mkSync(log, { noReturn: true }); }
                            const it = g();
                            await step(log, it, 'next');
                            await step(log, it, 'return', Promise.resolve('P'));
                          });
                          await run('returnInsideFinally', async (log) => {
                            async function* g() { try { yield* mkAsync(log); } finally { log('fin'); } }
                            const it = g();
                            await step(log, it, 'next');
                            await step(log, it, 'return', 'X');
                          });
                          return results.join(' / ');
                        })()""");
    }

    @Test
    void yieldStarForwardsThrow() {
        assertStringWithJavet(
                """
                        (async () => {
                          const results = [];
                          const run = async (name, scenario) => {
                            const out = [];
                            let tick = 0, running = true;
                            (function step() { if (running) { tick++; Promise.resolve().then(step); } })();
                            await scenario((s) => out.push(s + '@' + tick));
                            running = false;
                            results.push(name + ': ' + out.join(', '));
                          };
                          const mkAsync = (log, opts = {}) => ({
                            [Symbol.asyncIterator]() { return this; }, i: 0,
                            next(v) { log('next ' + v); return Promise.resolve({ done: ++this.i > 2, value: 'v' + this.i }); },
                            ...(opts.noReturn ? {} : {
                              return(v) { log('return ' + v); return opts.closeResult ? opts.closeResult : Promise.resolve({ done: true }); },
                            }),
                            ...(opts.noThrow ? {} : {
                              throw(v) { log('throw ' + v); return Promise.resolve({ done: opts.throwDone, value: 't' + v }); },
                            }),
                          });
                          const mkSync = (log, opts = {}) => ({
                            [Symbol.iterator]() { return this; }, i: 0,
                            next(v) { log('next ' + v); return { done: ++this.i > 2, value: 'v' + this.i }; },
                            return(v) { log('return ' + v); return { done: true }; },
                            ...(opts.noThrow ? {} : { throw(v) { log('throw ' + v); return { done: opts.throwDone, value: 't' + v }; } }),
                          });
                          const step = async (log, it, method, arg) => {
                            try {
                              const r = await it[method](arg);
                              log(method + ' -> ' + String(r.value) + ' ' + r.done);
                            } catch (e) {
                              log(method + ' !> ' + (e && e.name || e));
                            }
                          };
                          await run('asyncGenerator', async (log) => {
                            async function* inner() { try { yield 1; } catch (e) { log('inner caught ' + e); yield 2; } }
                            async function* g() { yield* inner(); }
                            const it = g();
                            await step(log, it, 'next');
                            await step(log, it, 'throw', 'x');
                          });
                          await run('asyncDone', async (log) => {
                            async function* g() { const r = yield* mkAsync(log, { throwDone: true }); log('result ' + r); yield 'after'; }
                            const it = g();
                            await step(log, it, 'next');
                            await step(log, it, 'throw', 'E');
                          });
                          await run('asyncNotDone', async (log) => {
                            async function* g() { yield* mkAsync(log); }
                            const it = g();
                            await step(log, it, 'next');
                            await step(log, it, 'throw', 'E');
                            await step(log, it, 'next');
                          });
                          await run('asyncNoMethod', async (log) => {
                            async function* g() { try { yield* mkAsync(log, { noThrow: true }); } catch (e) { log('caught ' + e.name); } }
                            const it = g();
                            await step(log, it, 'next');
                            await step(log, it, 'throw', 'E');
                          });
                          await run('asyncNoMethods', async (log) => {
                            async function* g() { yield* mkAsync(log, { noThrow: true, noReturn: true }); }
                            const it = g();
                            await step(log, it, 'next');
                            await step(log, it, 'throw', 'E');
                          });
                          await run('asyncNoMethodCloseGivesPrimitive', async (log) => {
                            async function* g() { yield* mkAsync(log, { noThrow: true, closeResult: Promise.resolve(5) }); }
                            const it = g();
                            await step(log, it, 'next');
                            await step(log, it, 'throw', 'E');
                          });
                          await run('sync', async (log) => {
                            async function* g() { yield* mkSync(log); }
                            const it = g();
                            await step(log, it, 'next');
                            await step(log, it, 'throw', 'E');
                          });
                          await run('syncDone', async (log) => {
                            async function* g() { const r = yield* mkSync(log, { throwDone: true }); log('result ' + r); }
                            const it = g();
                            await step(log, it, 'next');
                            await step(log, it, 'throw', 'E');
                          });
                          await run('syncNoMethod', async (log) => {
                            async function* g() { try { yield* mkSync(log, { noThrow: true }); } catch (e) { log('caught ' + e.name); } }
                            const it = g();
                            await step(log, it, 'next');
                            await step(log, it, 'throw', 'E');
                          });
                          return results.join(' / ');
                        })()""");
    }

    @Test
    void yieldStarSendsARejectedReturnValueToThrow() {
        // AsyncGeneratorYield ends in AsyncGeneratorUnwrapYieldResumption, so a return value that rejects reaches the
        // yield* loop as a throw completion: the delegate's throw() receives it, and without one the delegate is
        // closed and a TypeError is thrown. V8 15.8 passes the reason to next() instead, so this is not compared with
        // V8.
        JSValue value = resetContext()
                .eval("""
                        (async () => {
                          const log = [];
                          const make = (withThrow) => ({
                            [Symbol.asyncIterator]() { return this; },
                            next(v) { log.push('next ' + v); return Promise.resolve({ done: false, value: 'v' }); },
                            ...(withThrow ? {
                              throw(v) { log.push('throw ' + v); return Promise.resolve({ done: true, value: 't' + v }); },
                            } : {}),
                            return(v) { log.push('return ' + v); return Promise.resolve({ done: true, value: 'r' + v }); },
                          });
                          for (const withThrow of [true, false]) {
                            async function* g() {
                              try { log.push('result ' + (yield* make(withThrow))); } catch (e) { log.push('caught ' + e.name); }
                            }
                            const it = g();
                            await it.next();
                            const r = await it.return(Promise.reject('R'));
                            log.push('ret ' + r.value + ' ' + r.done);
                          }
                          return log.join(', ');
                        })()""");
        assertThat(value).isInstanceOf(JSPromise.class);
        JSPromise promise = (JSPromise) value;
        assertThat(awaitPromise(promise)).isTrue();
        assertThat(promise.getResult().toString()).isEqualTo("next undefined, throw R, result tR, ret undefined true, "
                + "next undefined, return undefined, caught TypeError, ret undefined true");
    }

    @Test
    void yieldStarSettlesEachStepOnV8Ticks() {
        assertStringWithJavet(
                """
                        (async () => {
                          const results = [];
                          const run = async (name, scenario) => {
                            const out = [];
                            let tick = 0, running = true;
                            (function step() { if (running) { tick++; Promise.resolve().then(step); } })();
                            await scenario((s) => out.push(s + '@' + tick));
                            running = false;
                            results.push(name + ': ' + out.join(', '));
                          };
                          const drain = async (log, it, count) => {
                            for (let k = 0; k < count; k++) {
                              const r = await it.next(k);
                              log('got ' + r.value + ' ' + r.done);
                            }
                          };
                          await run('asyncPlainResults', async (log) => {
                            const inner = {
                              [Symbol.asyncIterator]() { return this; }, i: 0,
                              next(v) { log('inner next ' + v); return { done: ++this.i > 2, value: this.i }; },
                            };
                            async function* g() { const r = yield* inner; log('star done ' + r); }
                            await drain(log, g(), 3);
                          });
                          await run('asyncPromiseResults', async (log) => {
                            const inner = {
                              [Symbol.asyncIterator]() { return this; }, i: 0,
                              next(v) { log('inner next ' + v); return Promise.resolve({ done: ++this.i > 2, value: this.i }); },
                            };
                            async function* g() { yield* inner; }
                            await drain(log, g(), 3);
                          });
                          await run('asyncGenerator', async (log) => {
                            async function* inner() { const a = yield 1; log('sent ' + a); yield 2; }
                            async function* g() { yield* inner(); }
                            await drain(log, g(), 3);
                          });
                          await run('thenableResults', async (log) => {
                            const inner = {
                              [Symbol.asyncIterator]() { return this; }, i: 0,
                              next() {
                                log('next');
                                const done = ++this.i > 1;
                                return { then(resolve) { log('then'); resolve({ done, value: 'T' }); } };
                              },
                            };
                            async function* g() { yield* inner; }
                            await drain(log, g(), 2);
                          });
                          await run('sync', async (log) => {
                            const inner = {
                              [Symbol.iterator]() { return this; }, i: 0,
                              next(v) { log('next ' + v); return { done: ++this.i > 2, value: 'v' + this.i }; },
                            };
                            async function* g() { const r = yield* inner; log('result ' + r); }
                            await drain(log, g(), 3);
                          });
                          await run('syncPromiseValues', async (log) => {
                            async function* g() { yield* [1, Promise.resolve(2)]; }
                            await drain(log, g(), 3);
                          });
                          await run('rejectedNext', async (log) => {
                            const inner = { [Symbol.asyncIterator]() { return this; }, next() { return Promise.reject('R'); } };
                            async function* g() { try { yield* inner; } catch (e) { log('caught ' + e); } yield 'z'; }
                            await drain(log, g(), 2);
                          });
                          await run('primitiveResult', async (log) => {
                            const inner = { [Symbol.asyncIterator]() { return this; }, next() { return Promise.resolve(5); } };
                            async function* g() { yield* inner; }
                            await g().next().catch((e) => log('rejected ' + e.name));
                          });
                          await run('notIterable', async (log) => {
                            async function* g() { yield* 5; }
                            await g().next().catch((e) => log('rejected ' + e.name));
                          });
                          return results.join(' / ');
                        })()""");
    }
}
