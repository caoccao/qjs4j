package com.caoccao.qjs4j.vm.opcode;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/** The errors of iterations over values that are not iterable, and what they name. */
public class IterationErrorTest extends BaseJavetTest {
    @Test
    public void testArrayPatterns() {
        assertStringWithJavet(
                """
                        const proxy = new Proxy(function() { }, { apply: 1 });
                        const values = [
                            undefined, null, 1, {}, { [Symbol.iterator]: 1 }, { [Symbol.iterator]: proxy }, { [Symbol.iterator]() { return { next: 1 }; } },
                            { [Symbol.iterator]() { return { next: proxy }; } }, { [Symbol.iterator]() { return 1; } }, new Proxy({}, { get: proxy })];
                        const holder = { get value() { return current; }, call: () => current };
                        let current;
                        const patterns = [
                            () => { const [a] = current; }, () => { const [a] = holder.value; }, () => { const [a] = holder.call(); }, () => { const [a] = (current); },
                            () => { const call = () => current, [a] = call(); }, () => { const call = () => holder, [a] = call().value; }, () => { const [a] = new Object(1); },
                            () => { let a; [a] = current; }, () => { let a; [a] = holder.call(); }, () => { const [[a]] = [current]; }, () => { const [[a] = current] = []; },
                            () => { const [[a] = holder.call()] = []; }, () => { const { a: [b] } = { a: current }; }, () => { const { a: [b] = current } = {}; },
                            () => { let b; ({ a: [b] } = { a: current }); }, () => (([a]) => a)(current), () => (([a] = current) => a)(), () => (([a] = holder.call()) => a)(),
                            () => { try { holder.missing(); } catch ([a]) { } }, () => { try { throw current; } catch ([a]) { } }];
                        values.flatMap(value => {
                            current = value;
                            return patterns.map(pattern => { try { return String(pattern()); } catch (e) { return `${e.name}: ${e.message}`; } });
                        }).join('\\n')""");
    }

    @Test
    public void testAwaitedIterations() {
        assertStringWithJavet(
                """
                        const proxy = new Proxy(function() { }, { apply: 1 });
                        const values = [
                            undefined, null, 1, {}, { [Symbol.iterator]: 1 }, { [Symbol.iterator]: proxy }, { [Symbol.iterator]() { return { next: 1 }; } },
                            { [Symbol.iterator]() { return { next: proxy }; } }, { [Symbol.iterator]() { return 1; } }, new Proxy({}, { get: proxy })];
                        const asyncIterables = [{ [Symbol.asyncIterator]: 1 }, { [Symbol.asyncIterator]: proxy }, { [Symbol.asyncIterator]() { return { next: 1 }; } }];
                        const holder = { call: value => value, value: 1 };
                        const loops = [
                            async value => { for await (const a of value) { } }, async value => { for await (const a of holder.call(value)) { } },
                            async value => { for await (const a of (holder.other = value)) { } }, async value => { for await (const [a] of [value]) { } },
                            async value => { for await (const { a } of [value]) { } }, async value => { for await (const a of holder?.call(value)) { } },
                            async value => { for (const a of await value) { } }, async value => { const [a] = await value; }, async value => { (await value)(); }];
                        Promise.all([...values, ...asyncIterables].flatMap(value => loops.map(
                            loop => loop(value).then(String, e => `${e.name}: ${e.message}`)))).then(lines => lines.join('\\n'))""");
    }

    @Test
    public void testDelegation() {
        assertStringWithJavet(
                """
                        const proxy = new Proxy(function() { }, { apply: 1 });
                        const values = [
                            undefined, null, 1, {}, { [Symbol.iterator]: 1 }, { [Symbol.iterator]: proxy }, { [Symbol.iterator]() { return { next: 1 }; } },
                            { [Symbol.iterator]() { return { next: proxy }; } }, { [Symbol.iterator]() { return 1; } }, new Proxy({}, { get: proxy })];
                        const holder = { call: () => current };
                        let current;
                        const generators = [
                            function* () { yield* current; }, function* () { yield* holder.call(); }, function* () { const a = yield* holder.call(); 1; 2; },
                            function* () { if (current !== 2) { yield* holder.call(); 1; } else { 2; } 3; }, function* () { try { yield* holder.call(); 1; } finally { 2; } 3; },
                            function* () { try { throw 1; } catch { yield* holder.call(); } finally { 2; } }, function* () { for (; ;) { yield* holder.call(); 1; } },
                            function* () { for (const a of yield* holder.call()); }, function* () { do { yield* holder.call(); } while (1); function f() { } },
                            function* () { switch (1) { case 0: 0; case 1: yield* holder.call(); 1; case 2: 2; default: 3; } 4; }, function* () { label: { yield* holder.call(); 1; } let a; },
                            function* () { return yield* holder?.call(); }];
                        values.flatMap(value => {
                            current = value;
                            return generators.map(generator => { try { return String(generator().next().done); } catch (e) { return `${e.name}: ${e.message}`; } });
                        }).join('\\n')""",
                """
                        const proxy = new Proxy(function() { }, { apply: 1 });
                        const values = [
                            undefined, null, 1, {}, { [Symbol.iterator]: 1 }, { [Symbol.iterator]: proxy }, { [Symbol.iterator]() { return { next: 1 }; } },
                            { [Symbol.iterator]() { return { next: proxy }; } }, { [Symbol.iterator]() { return 1; } }, new Proxy({}, { get: proxy })];
                        const holder = { call: value => value };
                        const generators = [
                            async function* (value) { yield* value; }, async function* (value) { yield* holder.call(value); }, async function* (value) { yield* holder.call(value); 1; 2; }];
                        Promise.all([...values, { [Symbol.asyncIterator]() { return { next: 1 }; } }].flatMap(value => generators.map(
                            generator => generator(value).next().then(String, e => `${e.name}: ${e.message}`)))).then(lines => lines.join('\\n'))""");
    }

    @Test
    public void testFailuresInIterables() {
        assertStringWithJavet(
                """
                        const proxy = new Proxy(function() { }, { apply: 1 });
                        const o = { value: 1, get read() { return proxy(); } }, broken = Object.defineProperty({}, 'read', { get: proxy }), conversion = { valueOf: proxy };
                        const iterations = [
                            () => [...proxy()], () => [...o.value()], () => [...broken.read], () => [...broken.read.x], () => [...-conversion], () => [...conversion + 1],
                            () => [...conversion + 1 + 2], () => { for (const a of proxy()); }, () => { for (const a of broken.read); }, () => { for (const a of o.value()); },
                            () => { for (const a of new o.value()); }, () => { const [a] = proxy(); }, () => { const [a] = o.value(); }, () => { const [a] = broken.read; },
                            () => { let a; [a] = proxy(); }, () => [...[...proxy()]], () => [...(1, proxy())], () => [...proxy() + 1 + 2], () => Math.max(...proxy()),
                            () => broken.read(), () => broken.read.x(), () => broken['read'](), () => { broken.read++; }, () => { proxy().x++; }, () => ({ ...proxy() }),
                            () => ({ ...broken }), () => { const { read } = broken; }, () => { const { ...rest } = broken; }, () => { const { read: { x } } = broken; }];
                        iterations.map(iterate => { try { return String(iterate()); } catch (e) { return `${e.name}: ${e.message}`; } }).join('\\n')""");
    }

    @Test
    public void testHotLoops() {
        // The compiled plan of a loop reports what the interpreter does. V8's own messages change with optimization.
        assertEvalJavaValue(
                """
                        const iterables = Array.from({ length: 3000 }, () => [1, 2]);
                        const last = [undefined, 1, {}, { [Symbol.iterator]: 1 }, { [Symbol.iterator]() { return { next: 1 }; } }];
                        const loops = [
                            values => { let sum = 0; for (const value of values) for (const a of value) sum += a; }, values => { let sum = 0; for (const value of values) sum += [...value].length; },
                            values => { let sum = 0; for (let i = 0; i < values.length; i++) { const [a, b] = values[i]; sum += a + b; } },
                            values => { let sum = 0; for (let i = 0; i < values.length; i++) sum += Math.max(...values[i]); },
                            values => { let sum = 0; for (const [a] of values) sum += a; }, values => { let sum = 0; for (let i = 0; i < values.length; i++) sum += values[i].map(a => a).length; }];
                        const run = (loop, values) => { try { return String(loop(values)); } catch (e) { return `${e.name}: ${e.message}`; } };
                        const cold = last.flatMap(value => loops.map(loop => run(loop, [value])));
                        const hot = last.flatMap(value => loops.map(loop => run(loop, [...iterables, value])));
                        cold.every(message => message.startsWith('TypeError: ')) && cold.join() === hot.join()""",
                true);
    }

    @Test
    public void testLoops() {
        assertStringWithJavet(
                """
                        const proxy = new Proxy(function() { }, { apply: 1 });
                        const values = [
                            undefined, null, 1, {}, { [Symbol.iterator]: 1 }, { [Symbol.iterator]: proxy }, { [Symbol.iterator]() { return { next: 1 }; } },
                            { [Symbol.iterator]() { return { next: proxy }; } }, { [Symbol.iterator]() { return 1; } }, new Proxy({}, { get: proxy })];
                        const holder = { get value() { return current; }, call: () => current };
                        let current;
                        const loops = [
                            () => { for (const a of current); }, () => { for (const a of holder.value); }, () => { for (const a of holder.call()); }, () => { for (const a of holder?.value); },
                            () => { for (const a of holder?.call()); }, () => { for (const a of (0, current)); }, () => { for (const a of current || holder.call()); },
                            () => { for (const a of current ? 1 : 2); }, () => { for (const a of { a: holder.call() }); }, () => { for (const a of holder.other = current); },
                            () => { for (const [a] of [current]); }, () => { for (const [a] of current); }, () => { for (const { a } of [current]); }, () => { for (const { } of [current]); },
                            () => { let a; for ([a] of [current]); }, () => { let a; for ({ a } of [current]); }, () => { for (const { a: [b] } of [{ a: current }]); }];
                        values.flatMap(value => {
                            current = value;
                            return loops.map(loop => { try { return String(loop()); } catch (e) { return `${e.name}: ${e.message}`; } });
                        }).join('\\n')""");
    }

    @Test
    public void testSpreads() {
        assertStringWithJavet(
                """
                        const proxy = new Proxy(function() { }, { apply: 1 });
                        const values = [
                            undefined, null, 1, {}, { [Symbol.iterator]: 1 }, { [Symbol.iterator]: proxy }, { [Symbol.iterator]() { return { next: 1 }; } },
                            { [Symbol.iterator]() { return { next: proxy }; } }, { [Symbol.iterator]() { return 1; } }, new Proxy({}, { get: proxy })];
                        const holder = { get value() { return current; }, call: () => current };
                        let current;
                        const spreads = [
                            () => [...current], () => [1, ...holder.value, 2], () => [...holder.call()], () => [...holder.call().x()], () => [...holder?.value], () => [...current ? 1 : 2],
                            () => [...`${1}`, ...current], () => Math.max(...current), () => Math.max(1, ...holder.call()), () => Math.max(...current, 1), () => Math.max(...holder.call(), 1),
                            () => new Date(...current), () => new Date(...current, 1), () => new class extends Object { constructor() { super(...current); } },
                            () => holder.missing(...current), () => eval(...current), () => Math.max(1, 2, 3, 4, 5, 6, 7, 8, 9, ...current)];
                        values.flatMap(value => {
                            current = value;
                            return spreads.map(spread => { try { return typeof spread(); } catch (e) { return `${e.name}: ${e.message}`; } });
                        }).join('\\n')""");
    }
}
