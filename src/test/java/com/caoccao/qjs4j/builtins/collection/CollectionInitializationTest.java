package com.caoccao.qjs4j.builtins.collection;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

public class CollectionInitializationTest extends BaseJavetTest {
    @Test
    public void testAdderAndIteratorMethodsAreCapturedOnce() {
        assertStringWithJavet("""
                (() => {
                  const C = Map;
                  const adder = C.name.endsWith('Map') ? 'set' : 'add';
                  const key = {};
                  const log = [];
                  class Derived extends C {}
                  Object.defineProperty(Derived.prototype, adder, { get() {
                    log.push('adder');
                    return function (...args) {
                      log.push(this instanceof Derived ? 'receiver' : 'wrong');
                      return C.prototype[adder].apply(this, args);
                    };
                  } });
                  let count = 0;
                  const iterable = { [Symbol.iterator]() {
                    log.push('iterator');
                    return { get next() {
                      log.push('next getter');
                      return function () {
                        log.push('next');
                        return ++count > 1 ? { done: true }
                          : { done: false, value: adder === 'set' ? [key, 42] : key };
                      };
                    } };
                  } };
                  const collection = new Derived(iterable);
                  return [Object.getPrototypeOf(collection) === Derived.prototype,
                    collection.has(key), adder === 'set' ? collection.get(key) : 'set', log.join(',')].join('|');
                })()""", """
                (() => {
                  const C = Set;
                  const adder = C.name.endsWith('Map') ? 'set' : 'add';
                  const key = {};
                  const log = [];
                  class Derived extends C {}
                  Object.defineProperty(Derived.prototype, adder, { get() {
                    log.push('adder');
                    return function (...args) {
                      log.push(this instanceof Derived ? 'receiver' : 'wrong');
                      return C.prototype[adder].apply(this, args);
                    };
                  } });
                  let count = 0;
                  const iterable = { [Symbol.iterator]() {
                    log.push('iterator');
                    return { get next() {
                      log.push('next getter');
                      return function () {
                        log.push('next');
                        return ++count > 1 ? { done: true }
                          : { done: false, value: adder === 'set' ? [key, 42] : key };
                      };
                    } };
                  } };
                  const collection = new Derived(iterable);
                  return [Object.getPrototypeOf(collection) === Derived.prototype,
                    collection.has(key), adder === 'set' ? collection.get(key) : 'set', log.join(',')].join('|');
                })()""", """
                (() => {
                  const C = WeakMap;
                  const adder = C.name.endsWith('Map') ? 'set' : 'add';
                  const key = {};
                  const log = [];
                  class Derived extends C {}
                  Object.defineProperty(Derived.prototype, adder, { get() {
                    log.push('adder');
                    return function (...args) {
                      log.push(this instanceof Derived ? 'receiver' : 'wrong');
                      return C.prototype[adder].apply(this, args);
                    };
                  } });
                  let count = 0;
                  const iterable = { [Symbol.iterator]() {
                    log.push('iterator');
                    return { get next() {
                      log.push('next getter');
                      return function () {
                        log.push('next');
                        return ++count > 1 ? { done: true }
                          : { done: false, value: adder === 'set' ? [key, 42] : key };
                      };
                    } };
                  } };
                  const collection = new Derived(iterable);
                  return [Object.getPrototypeOf(collection) === Derived.prototype,
                    collection.has(key), adder === 'set' ? collection.get(key) : 'set', log.join(',')].join('|');
                })()""", """
                (() => {
                  const C = WeakSet;
                  const adder = C.name.endsWith('Map') ? 'set' : 'add';
                  const key = {};
                  const log = [];
                  class Derived extends C {}
                  Object.defineProperty(Derived.prototype, adder, { get() {
                    log.push('adder');
                    return function (...args) {
                      log.push(this instanceof Derived ? 'receiver' : 'wrong');
                      return C.prototype[adder].apply(this, args);
                    };
                  } });
                  let count = 0;
                  const iterable = { [Symbol.iterator]() {
                    log.push('iterator');
                    return { get next() {
                      log.push('next getter');
                      return function () {
                        log.push('next');
                        return ++count > 1 ? { done: true }
                          : { done: false, value: adder === 'set' ? [key, 42] : key };
                      };
                    } };
                  } };
                  const collection = new Derived(iterable);
                  return [Object.getPrototypeOf(collection) === Derived.prototype,
                    collection.has(key), adder === 'set' ? collection.get(key) : 'set', log.join(',')].join('|');
                })()""");
    }

    @Test
    public void testCapturedAdderAndArgumentCount() {
        assertStringWithJavet("""
                const log = [];
                class Table extends Map {}
                class Values extends Set {}
                function* items(type, name, value) {
                  type.prototype[name] = function (...args) {
                    log.push(name, args.length);
                    return type === Table ? Map.prototype.set.apply(this, args) : Set.prototype.add.apply(this, args);
                  };
                  yield value;
                }
                const table = new Table(items(Table, 'set', ['x', 1]));
                const values = new Values(items(Values, 'add', 2));
                log.push(table.get('x'), values.has(2));
                const nextTable = new Table([['y', 3]]);
                const nextValues = new Values([4]);
                log.push(nextTable.get('y'), nextValues.has(4));
                log.join()
                """);
    }

    @Test
    public void testEmptyInputSkipsAdderAndInvalidAdderSkipsIterator() {
        assertStringWithJavet("""
                (() => {
                  const C = Map;
                  const adder = C.name.endsWith('Map') ? 'set' : 'add';
                  const log = [];
                  class Derived extends C {}
                  Object.defineProperty(Derived.prototype, adder, { get() { log.push('adder'); return 0; } });
                  new Derived(); new Derived(undefined); new Derived(null);
                  const iterable = { get [Symbol.iterator]() { log.push('iterator'); return null; } };
                  try { new Derived(iterable); }
                  catch (e) { return e.name + '|' + log.join(','); }
                  return 'missing error';
                })()""", """
                (() => {
                  const C = Set;
                  const adder = C.name.endsWith('Map') ? 'set' : 'add';
                  const log = [];
                  class Derived extends C {}
                  Object.defineProperty(Derived.prototype, adder, { get() { log.push('adder'); return 0; } });
                  new Derived(); new Derived(undefined); new Derived(null);
                  const iterable = { get [Symbol.iterator]() { log.push('iterator'); return null; } };
                  try { new Derived(iterable); }
                  catch (e) { return e.name + '|' + log.join(','); }
                  return 'missing error';
                })()""", """
                (() => {
                  const C = WeakMap;
                  const adder = C.name.endsWith('Map') ? 'set' : 'add';
                  const log = [];
                  class Derived extends C {}
                  Object.defineProperty(Derived.prototype, adder, { get() { log.push('adder'); return 0; } });
                  new Derived(); new Derived(undefined); new Derived(null);
                  const iterable = { get [Symbol.iterator]() { log.push('iterator'); return null; } };
                  try { new Derived(iterable); }
                  catch (e) { return e.name + '|' + log.join(','); }
                  return 'missing error';
                })()""", """
                (() => {
                  const C = WeakSet;
                  const adder = C.name.endsWith('Map') ? 'set' : 'add';
                  const log = [];
                  class Derived extends C {}
                  Object.defineProperty(Derived.prototype, adder, { get() { log.push('adder'); return 0; } });
                  new Derived(); new Derived(undefined); new Derived(null);
                  const iterable = { get [Symbol.iterator]() { log.push('iterator'); return null; } };
                  try { new Derived(iterable); }
                  catch (e) { return e.name + '|' + log.join(','); }
                  return 'missing error';
                })()""");
    }

    @Test
    public void testIteratorClosePreservesAdderError() {
        assertStringWithJavet("""
                (() => {
                  const C = Map;
                  const adder = C.name.endsWith('Map') ? 'set' : 'add';
                  return [false, true].map(throwFromGetter => {
                    const log = [];
                    const marker = {};
                    class Derived extends C {}
                    Derived.prototype[adder] = function () { log.push('adder'); throw marker; };
                    const iterable = { [Symbol.iterator]() { return {
                      next() { return { value: adder === 'set' ? [{}, 1] : {}, done: false }; },
                      get return() {
                        log.push('return getter');
                        if (throwFromGetter) throw new Error('close getter');
                        return function () { log.push('return call'); throw new Error('close call'); };
                      }
                    }; } };
                    try { new Derived(iterable); }
                    catch (e) { return (e === marker) + '|' + log.join(','); }
                    return 'missing error';
                  }).join(';');
                })()""", """
                (() => {
                  const C = Set;
                  const adder = C.name.endsWith('Map') ? 'set' : 'add';
                  return [false, true].map(throwFromGetter => {
                    const log = [];
                    const marker = {};
                    class Derived extends C {}
                    Derived.prototype[adder] = function () { log.push('adder'); throw marker; };
                    const iterable = { [Symbol.iterator]() { return {
                      next() { return { value: adder === 'set' ? [{}, 1] : {}, done: false }; },
                      get return() {
                        log.push('return getter');
                        if (throwFromGetter) throw new Error('close getter');
                        return function () { log.push('return call'); throw new Error('close call'); };
                      }
                    }; } };
                    try { new Derived(iterable); }
                    catch (e) { return (e === marker) + '|' + log.join(','); }
                    return 'missing error';
                  }).join(';');
                })()""", """
                (() => {
                  const C = WeakMap;
                  const adder = C.name.endsWith('Map') ? 'set' : 'add';
                  return [false, true].map(throwFromGetter => {
                    const log = [];
                    const marker = {};
                    class Derived extends C {}
                    Derived.prototype[adder] = function () { log.push('adder'); throw marker; };
                    const iterable = { [Symbol.iterator]() { return {
                      next() { return { value: adder === 'set' ? [{}, 1] : {}, done: false }; },
                      get return() {
                        log.push('return getter');
                        if (throwFromGetter) throw new Error('close getter');
                        return function () { log.push('return call'); throw new Error('close call'); };
                      }
                    }; } };
                    try { new Derived(iterable); }
                    catch (e) { return (e === marker) + '|' + log.join(','); }
                    return 'missing error';
                  }).join(';');
                })()""", """
                (() => {
                  const C = WeakSet;
                  const adder = C.name.endsWith('Map') ? 'set' : 'add';
                  return [false, true].map(throwFromGetter => {
                    const log = [];
                    const marker = {};
                    class Derived extends C {}
                    Derived.prototype[adder] = function () { log.push('adder'); throw marker; };
                    const iterable = { [Symbol.iterator]() { return {
                      next() { return { value: adder === 'set' ? [{}, 1] : {}, done: false }; },
                      get return() {
                        log.push('return getter');
                        if (throwFromGetter) throw new Error('close getter');
                        return function () { log.push('return call'); throw new Error('close call'); };
                      }
                    }; } };
                    try { new Derived(iterable); }
                    catch (e) { return (e === marker) + '|' + log.join(','); }
                    return 'missing error';
                  }).join(';');
                })()""");
    }

    @Test
    public void testIteratorStepErrorsDoNotCloseIterator() {
        assertStringWithJavet("""
                (() => {
                  const C = Map;
                  return ['next', 'done', 'value'].map(stage => {
                    const log = [];
                    const marker = {};
                    const iterable = { [Symbol.iterator]() { return {
                      next() {
                        log.push('next');
                        if (stage === 'next') throw marker;
                        return {
                          get done() { log.push('done'); if (stage === 'done') throw marker; return false; },
                          get value() { log.push('value'); throw marker; }
                        };
                      },
                      return() { log.push('return'); return {}; }
                    }; } };
                    try { new C(iterable); }
                    catch (e) { return (e === marker) + '|' + log.join(','); }
                    return 'missing error';
                  }).join(';');
                })()""", """
                (() => {
                  const C = Set;
                  return ['next', 'done', 'value'].map(stage => {
                    const log = [];
                    const marker = {};
                    const iterable = { [Symbol.iterator]() { return {
                      next() {
                        log.push('next');
                        if (stage === 'next') throw marker;
                        return {
                          get done() { log.push('done'); if (stage === 'done') throw marker; return false; },
                          get value() { log.push('value'); throw marker; }
                        };
                      },
                      return() { log.push('return'); return {}; }
                    }; } };
                    try { new C(iterable); }
                    catch (e) { return (e === marker) + '|' + log.join(','); }
                    return 'missing error';
                  }).join(';');
                })()""", """
                (() => {
                  const C = WeakMap;
                  return ['next', 'done', 'value'].map(stage => {
                    const log = [];
                    const marker = {};
                    const iterable = { [Symbol.iterator]() { return {
                      next() {
                        log.push('next');
                        if (stage === 'next') throw marker;
                        return {
                          get done() { log.push('done'); if (stage === 'done') throw marker; return false; },
                          get value() { log.push('value'); throw marker; }
                        };
                      },
                      return() { log.push('return'); return {}; }
                    }; } };
                    try { new C(iterable); }
                    catch (e) { return (e === marker) + '|' + log.join(','); }
                    return 'missing error';
                  }).join(';');
                })()""", """
                (() => {
                  const C = WeakSet;
                  return ['next', 'done', 'value'].map(stage => {
                    const log = [];
                    const marker = {};
                    const iterable = { [Symbol.iterator]() { return {
                      next() {
                        log.push('next');
                        if (stage === 'next') throw marker;
                        return {
                          get done() { log.push('done'); if (stage === 'done') throw marker; return false; },
                          get value() { log.push('value'); throw marker; }
                        };
                      },
                      return() { log.push('return'); return {}; }
                    }; } };
                    try { new C(iterable); }
                    catch (e) { return (e === marker) + '|' + log.join(','); }
                    return 'missing error';
                  }).join(';');
                })()""");
    }

}
