package com.caoccao.qjs4j.builtins;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/**
 * What the error names when a built-in calls something that is not callable: the call of the built-in, or the value.
 */
public class BuiltinCallErrorTest extends BaseJavetTest {
    @Test
    public void testConversionMethods() {
        assertStringWithJavet(
                """
                        const value = { [Symbol.toPrimitive]: 1 };
                        const calls = [
                            () => value + 1, () => -value, () => `${value}`, () => value in {}, () => ({})[value], () => { ({})[value] = 1; }, () => ({ [value]: 1 }), () => value < 1, () => value == 1,
                            () => parseInt(value), () => parseInt('1', value), () => parseFloat(value), () => isNaN(value), () => encodeURI(value), () => escape(value), () => Number(value),
                            () => String(value), () => BigInt(value), () => Symbol(value), () => new Date(value), () => new Date(0).setHours(value), () => Date.UTC(value), () => (1).toFixed(value),
                            () => (1).toString(value), () => 'a'.at(value), () => 'a'.lastIndexOf(value), () => 'a'.indexOf(value), () => 'a'.normalize(value), () => [1].at(value), () => [1].fill(1, value),
                            () => [1].indexOf(1, value), () => [1].includes(1, value), () => [1].lastIndexOf(1, value), () => new Uint8Array(1).fill(value), () => new Uint8Array(value), () => new ArrayBuffer(value),
                            () => Reflect.has({}, value), () => Reflect.get({}, value), () => Reflect.set({}, value, 1), () => Reflect.deleteProperty({}, value), () => Object.hasOwn({}, value),
                            () => ({}).hasOwnProperty(value), () => Object.defineProperty({}, value, {}), () => new Error(value), () => new AggregateError([], value), () => JSON.parse(value),
                            () => new DataView(new ArrayBuffer(8)).setBigInt64(0, value), () => new DataView(new ArrayBuffer(8)).setInt8(0, value), () => /a/[Symbol.split]('a', value),
                            () => Math.max(value), () => new Intl.NumberFormat('en').format(value)];
                        calls.map(call => { try { return String(call()); } catch (e) { return `${e.name}: ${e.message}`; } }).join('\\n')""");
    }

    @Test
    public void testFailedCalls() {
        assertStringWithJavet(
                """
                        const proxy = new Proxy(function() { }, { apply: 1, construct: 1 });
                        const value = { valueOf: proxy, toString: proxy }, object = new Proxy({}, { get: proxy, has: proxy, ownKeys: proxy, getOwnPropertyDescriptor: proxy, isExtensible: proxy, getPrototypeOf: proxy });
                        const calls = [
                            () => encodeURI(value), () => parseFloat(value), () => BigInt(value), () => BigInt.asIntN(value, 1n), () => Symbol.for(value), () => Date.parse(value), () => new Date(0).setDate(value),
                            () => (1).toFixed(value), () => (1).toString(value), () => 'a'.normalize(value), () => 'a'.at(value), () => 'a'.toUpperCase.call(value), () => 'a'.toLowerCase.call(value),
                            () => String.raw(object), () => String.fromCodePoint(value), () => String.fromCharCode(value), () => [1].fill(1, value), () => [1].at(value), () => [].concat(object), () => [].map.call(object, () => 1),
                            () => [].push.call(object), () => [].shift.call(object), () => Object.keys(object), () => Object.freeze(object), () => Object.isFrozen(object), () => Object.entries(object),
                            () => Object.defineProperty({}, 'a', object), () => Object.create({}, object), () => ({}).propertyIsEnumerable(value), () => ({}).hasOwnProperty(value), () => ({}).__lookupGetter__(value),
                            () => Reflect.ownKeys(object), () => Reflect.has(object, 'a'), () => Reflect.set({}, value, 1), () => new Error(value), () => Error(value), () => new AggregateError(value), () => Error.prototype.toString.call(object),
                            () => new Map(object), () => new Set([1]).union(object), () => JSON.stringify(object), () => JSON.stringify({ a: 1 }, object), () => new Intl.NumberFormat(object), () => new Intl.NumberFormat('en').format(value),
                            () => new Intl.Collator('en').compare(value, 'a'), () => Intl.getCanonicalLocales(object), () => new Uint8Array(1).fill(value), () => new Uint8Array(1).at(value), () => new Uint8Array(1).indexOf(1, value),
                            () => new ArrayBuffer(8).slice(value), () => new ArrayBuffer(8).transfer(value), () => new DataView(new ArrayBuffer(8), value), () => new DataView(new ArrayBuffer(8)).getInt8(value),
                            () => (function() { }).bind.call(object), () => new DisposableStack().use(object), () => Function(value), () => new Function(value), () => eval(value)];
                        calls.map(call => { try { return String(call()); } catch (e) { return `${e.name}: ${e.message}`; } }).join('\\n')""");
    }

    @Test
    public void testNativeIterators() {
        assertStringWithJavet(
                """
                        const proxy = new Proxy(function() { }, { apply: 1 });
                        const iterator = { __proto__: Iterator.prototype, next: 1 }, failing = { __proto__: Iterator.prototype, next: proxy };
                        [iterator, failing].flatMap(source => [
                            () => [...source], () => [...source.map(a => a)], () => { for (const a of source.filter(a => a)); }, () => { const [a] = source.take(1); }, () => source.toArray(), () => new Set(source),
                            () => Array.from(source), () => { for (const a of source); }].map(
                                iterate => { try { return String(iterate()); } catch (e) { return `${e.name}: ${e.message}`; } })).join('\\n')""");
    }
}
