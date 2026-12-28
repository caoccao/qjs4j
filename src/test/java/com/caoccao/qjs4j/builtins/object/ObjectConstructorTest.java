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

package com.caoccao.qjs4j.builtins.object;

import com.caoccao.qjs4j.BaseJavetTest;
import com.caoccao.qjs4j.core.*;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for Object constructor static methods.
 */
public class ObjectConstructorTest extends BaseJavetTest {
    @Test
    public void testAssign() {
        JSObject target = new JSObject(context);
        target.set("a", new JSNumber(1));

        JSObject source1 = new JSObject(context);
        source1.set("b", new JSNumber(2));

        JSObject source2 = new JSObject(context);
        source2.set("c", new JSNumber(3));
        source2.set("a", new JSNumber(10)); // Override target.a

        // Normal case
        var assign = builtin(ObjectConstructor::assign);
        assertThat(assign.call(target, source1, source2)).isSameAs(target);
        assertNumberValue(target.get("a"), 10.0);
        assertNumberValue(target.get("b"), 2.0);
        assertNumberValue(target.get("c"), 3.0);

        // Edge case: null/undefined sources (should be ignored)
        JSObject target2 = new JSObject(context);
        target2.set("x", new JSNumber(1));
        assertThat(assign.call(target2, JSNull.INSTANCE, JSUndefined.INSTANCE)).isSameAs(target2);
        assertNumberValue(target2.get("x"), 1.0);

        // Edge case: no arguments
        assertPendingTypeError(assign.call());

        // Edge case: non-object target
        assertPendingTypeError(assign.call(JSNull.INSTANCE));

        assertStringWithJavet("var target = {a: 1}; Object.assign(target, {b: 2}, {c: 3}); JSON.stringify(target)");
    }

    @Test
    public void testBuiltInFunctions() {
        assertStringWithJavet("""
                JSON.stringify(Object.getOwnPropertyNames(globalThis)
                    .sort()
                    .filter(name => !['AsyncDisposableStack', 'DisposableStack', 'WebAssembly'].includes(name))
                    .filter(name => typeof globalThis[name] === 'function')
                    .map(name => [name, globalThis[name].length]));""");
    }

    @Test
    public void testBuiltInObjects() {
        assertStringWithJavet("""
                JSON.stringify(Object.getOwnPropertyNames(globalThis)
                    .sort()
                    .filter(name => !['AsyncDisposableStack', 'DisposableStack', 'WebAssembly'].includes(name)));""");
    }

    @Test
    public void testCreate() {
        JSObject prototype = new JSObject(context);
        prototype.set("x", new JSNumber(100));

        // Normal case: create object with prototype
        var createMethod = builtin(ObjectConstructor::create);
        JSValue result = createMethod.call(prototype);
        assertThat(result).isInstanceOfSatisfying(JSObject.class,
                object -> assertThat(object.getPrototype()).isSameAs(prototype));

        // Edge case: create with null prototype
        result = createMethod.call(JSNull.INSTANCE);
        assertThat(result).isInstanceOfSatisfying(JSObject.class, object -> assertThat(object.getPrototype()).isNull());

        // Edge case: no arguments
        assertPendingTypeError(createMethod.call());

        // Edge case: invalid prototype
        assertPendingTypeError(createMethod.call("not valid"));

        context.eval("var proto = {x: 10}");
        result = context.eval("var newObj = Object.create(proto); newObj.x");
        assertThat(result).isNotNull();
        assertThat(result.toJavaObject()).isEqualTo(10.0);

        assertBooleanWithJavet("Object.create(null).prototype === null",
                "Object.getPrototypeOf(Object.create(null)) === null", "Object.create({}).prototype === {}.prototype",
                "Object.create({a:1}).prototype === {b:2}.prototype");

        assertErrorWithJavet("Object.create()", "Object.create(123)", "Object.create(undefined)");
    }

    @Test
    public void testDefineProperties() {
        assertStringWithJavet("""
                var obj = {};
                Object.defineProperties(obj, {
                  x: {value: 1, writable: true, enumerable: true},
                  y: {value: 2, writable: false, enumerable: true}
                });
                JSON.stringify({x: obj.x, y: obj.y})""");
    }

    @Test
    public void testDefineProperty() {
        assertIntegerWithJavet("var obj = {}; Object.defineProperty(obj, 'x', {value: 42, writable: true}); obj.x",
                "var obj2 = {}; Object.defineProperty(obj2, 'y', {value: 100}); obj2.y");
    }

    @Test
    public void testEntries() {
        JSObject object = numberedProperties("a", "b");

        // Normal case
        var entriesMethod = builtin(ObjectConstructor::entries);
        assertThat(entriesMethod.call(object)).isInstanceOfSatisfying(JSArray.class, entries -> {
            assertThat(entries.getLength()).isEqualTo(2);
            // Check first entry
            assertThat(entries.get(0)).isInstanceOfSatisfying(JSArray.class, firstPair -> {
                assertThat(firstPair.getLength()).isEqualTo(2);
                assertThat(firstPair.get(0).asString().isPresent()).isTrue();
                assertThat(firstPair.get(1).asNumber().isPresent()).isTrue();
            });
        });

        // Edge case: empty object
        JSObject emptyObject = new JSObject(context);
        assertThat(entriesMethod.call(emptyObject)).isInstanceOfSatisfying(JSArray.class,
                entries -> assertThat(entries.getLength()).isEqualTo(0));

        // Edge case: no arguments
        assertPendingTypeError(entriesMethod.call());

        assertStringWithJavet("""
                var obj = {a: 1, b: 2, c: 3};
                JSON.stringify(Object.entries(obj))""");
    }

    @Test
    public void testFreeze() {
        JSObject object = new JSObject(context);
        object.set("a", new JSNumber(1));

        // Normal case
        var freezeMethod = builtin(ObjectConstructor::freeze);
        assertThat(freezeMethod.call(object)).isSameAs(object);
        assertThat(object.isFrozen()).isTrue();

        // Edge case: no arguments
        assertPendingTypeError(freezeMethod.call());

        // Normal case: freeze primitive (returns primitive)
        BuiltinAssertions freeze = builtin(ObjectPrototype::freeze);
        freeze.expectString("string", "string");

        // Edge case: freeze number primitive
        freeze.expectNumber(42.0, 42);

        // Edge case: freeze boolean primitive
        freeze.expectValue(JSBoolean.TRUE, JSBoolean.TRUE);

        // Edge case: freeze null (returns null)
        freeze.expectValue(JSNull.INSTANCE, JSNull.INSTANCE);

        // Edge case: freeze undefined (returns undefined)
        freeze.expectValue(JSUndefined.INSTANCE, JSUndefined.INSTANCE);

        assertBooleanWithJavet(
                // Test Object.isFrozen returns true after freeze
                "var obj = {a: 1}; Object.freeze(obj); Object.isFrozen(obj)",
                // Test Object.isFrozen returns false before freeze
                "var obj = {a: 1}; !Object.isFrozen(obj)",
                // Test freeze on empty object
                "var obj = {}; Object.freeze(obj); Object.isFrozen(obj)",
                // Test freeze returns same object
                "var obj = {a: 1}; Object.freeze(obj) === obj",
                // Test freeze on nested object (shallow freeze)
                "var obj = {a: {b: 1}}; Object.freeze(obj); obj.a.b = 999; obj.a.b === 999",
                // Test freeze on object with getter/setter
                """
                        var obj = {_a: 1}; Object.defineProperty(obj, 'a', {get: function() {return this._a;}});
                        Object.freeze(obj);
                        Object.isFrozen(obj)""",
                // Test isExtensible returns false after freeze
                "var obj = {a: 1}; Object.freeze(obj); !Object.isExtensible(obj)",
                // Test isSealed returns true after freeze
                "var obj = {a: 1}; Object.freeze(obj); Object.isSealed(obj)",
                // Test freeze on already frozen object
                """
                        var obj = {a: 1}; Object.freeze(obj);
                        Object.freeze(obj);
                        Object.isFrozen(obj)""",
                // Test freeze prevents adding properties
                """
                        var obj = {a: 1}; Object.freeze(obj);
                        obj.b = 2;
                        obj.b === undefined""",
                // Test freeze prevents deleting properties
                """
                        var obj = {a: 1}; Object.freeze(obj);
                        delete obj.a;
                        obj.a === 1""",
                // Test freeze prevents modifying properties
                """
                        var obj = {a: 1}; Object.freeze(obj);
                        obj.a = 999;
                        obj.a === 1""",
                // Test freeze on array
                """
                        var arr = [1, 2, 3]; Object.freeze(arr);
                        arr.push(4);
                        arr.length === 3""",
                // Test freeze on array prevents modification
                """
                        var arr = [1, 2, 3]; Object.freeze(arr);
                        arr[0] = 999;
                        arr[0] === 1""",
                // Test freeze prevents adding to nested object but parent is frozen
                """
                        var obj = {a: {b: 1}}; Object.freeze(obj);
                        obj.c = 2;
                        obj.c === undefined""",
                // Test freeze on object with symbols
                """
                        var sym = Symbol('test'); var obj = {}; obj[sym] = 1;
                        Object.freeze(obj);
                        obj[sym] = 999;
                        obj[sym] === 1""",
                // Test freeze on object with non-enumerable properties
                """
                        var obj = {}; Object.defineProperty(obj, 'a', {value: 1, enumerable: false});
                        Object.freeze(obj);
                        obj.a = 999;
                        obj.a === 1""",
                // Test freeze on function
                """
                        var func = function() {}; Object.freeze(func);
                        func.newProp = 1;
                        func.newProp === undefined""",
                // Test writable is false after freeze
                """
                        var obj = {a: 1};
                        Object.freeze(obj);
                        var desc = Object.getOwnPropertyDescriptor(obj, 'a');
                        desc.writable === false""",
                // Test configurable is false after freeze
                """
                        var obj = {a: 1};
                        Object.freeze(obj);
                        var desc = Object.getOwnPropertyDescriptor(obj, 'a');
                        desc.configurable === false""",
                // Test enumerable is unchanged after freeze
                """
                        var obj = {a: 1};
                        Object.freeze(obj);
                        var desc = Object.getOwnPropertyDescriptor(obj, 'a');
                        desc.enumerable === true""",
                // Test accessor property configurable is false after freeze
                """
                        var obj = {};
                        Object.defineProperty(obj, 'x', {
                            get: function() { return 1; },
                            configurable: true,
                            enumerable: true
                        });
                        Object.freeze(obj);
                        var desc = Object.getOwnPropertyDescriptor(obj, 'x');
                        desc.configurable === false""",
                // Test accessor property does not have writable after freeze
                """
                        var obj = {};
                        Object.defineProperty(obj, 'x', {
                            get: function() { return 1; },
                            configurable: true
                        });
                        Object.freeze(obj);
                        var desc = Object.getOwnPropertyDescriptor(obj, 'x');
                        desc.writable === undefined""",
                // Test accessor property getter is preserved after freeze
                """
                        var obj = {};
                        Object.defineProperty(obj, 'x', {
                            get: function() { return 42; },
                            configurable: true
                        });
                        Object.freeze(obj);
                        obj.x === 42""",
                // Test non-enumerable property remains non-enumerable after freeze
                """
                        var obj = {};
                        Object.defineProperty(obj, 'a', {value: 1, enumerable: false, writable: true, configurable: true});
                        Object.freeze(obj);
                        var desc = Object.getOwnPropertyDescriptor(obj, 'a');
                        desc.enumerable === false && desc.writable === false && desc.configurable === false""",
                // Test multiple properties all become non-writable and non-configurable
                """
                        var obj = {a: 1, b: 2, c: 3};
                        Object.freeze(obj);
                        var descA = Object.getOwnPropertyDescriptor(obj, 'a');
                        var descB = Object.getOwnPropertyDescriptor(obj, 'b');
                        var descC = Object.getOwnPropertyDescriptor(obj, 'c');
                        descA.writable === false && descB.writable === false && descC.writable === false &&
                        descA.configurable === false && descB.configurable === false && descC.configurable === false""");
    }

    @Test
    public void testFromEntries() {
        // Test using eval to create proper arrays with prototypes
        context.eval("var entries = [['a', 1], ['b', 2]]");
        JSValue entries = context.getGlobalObject().get("entries");

        // For now, just test that fromEntries doesn't crash
        var fromEntriesMethod = builtin(ObjectConstructor::fromEntries);
        assertThat(fromEntriesMethod.call(entries)).isInstanceOfSatisfying(JSObject.class, object -> {
            assertNumberValue(object.get("a"), 1.0);
            assertNumberValue(object.get("b"), 2.0);
        });

        // Edge case: empty array
        context.eval("var emptyEntries = []");
        JSValue emptyEntries = context.getGlobalObject().get("emptyEntries");
        assertThat(fromEntriesMethod.call(emptyEntries)).isInstanceOfSatisfying(JSObject.class,
                object -> assertThat(object.getOwnPropertyKeys().size()).isEqualTo(0));

        // Edge case: no arguments
        assertPendingTypeError(fromEntriesMethod.call());

        // Edge case: non-iterable argument
        assertPendingTypeError(fromEntriesMethod.call(42));

        // Test with string keys and various value types - use manual creation
        JSArray mixedEntries = new JSArray(context);
        JSArray mixedEntry1 = new JSArray(context, new JSString("key1"), new JSString("value1"));
        mixedEntries.push(mixedEntry1);

        JSArray mixedEntry2 = new JSArray(context, new JSString("key2"), JSBoolean.TRUE);
        mixedEntries.push(mixedEntry2);

        // Set prototype for the arrays
        assertThat(context.getGlobalObject().get("Array")).isInstanceOfSatisfying(JSObject.class, arrayObject -> {
            assertThat(arrayObject.get("prototype")).isInstanceOfSatisfying(JSObject.class, arrayPrototype -> {
                mixedEntries.setPrototype(arrayPrototype);
                mixedEntry1.setPrototype(arrayPrototype);
                mixedEntry2.setPrototype(arrayPrototype);
            });
        });

        assertThat(fromEntriesMethod.call(mixedEntries)).isInstanceOfSatisfying(JSObject.class, object -> {
            assertStringValue(object.get("key1"), "value1");
            assertThat(object.get("key2")).isEqualTo(JSBoolean.TRUE);
        });
    }

    @Test
    public void testFromEntriesReadsEachElementInOrder() {
        assertStringWithJavet("""
                (() => {
                  const log = [];
                  const accessor = ['old', 1];
                  Object.defineProperty(accessor, 0, {
                    get() { log.push('key'); this[1] = 2; return 'a'; }
                  });
                  const hole = ['b', ,];
                  Object.setPrototypeOf(hole, { get 1() { log.push('inherited'); return 3; } });
                  const proxy = new Proxy(['c', 4], {
                    get(target, key) { log.push(typeof key, key); return target[key]; }
                  });
                  const result = Object.fromEntries([['x', 1], accessor, hole, proxy, ['x', 5]]);
                  return JSON.stringify([result, log]);
                })()""");
    }

    @Test
    public void testGetOwnPropertyDescriptor() {
        JSObject object = new JSObject(context);
        object.set("testProp", new JSString("testValue"));

        // Normal case: existing property
        var getOwnPropertyDescriptor = builtin(ObjectConstructor::getOwnPropertyDescriptor);
        assertThat(getOwnPropertyDescriptor.call(object, "testProp")).isInstanceOfSatisfying(JSObject.class,
                descriptor -> {
                    assertStringValue(descriptor.get("value"), "testValue");
                    assertThat(descriptor.get("writable").asBoolean().map(JSBoolean::isBooleanTrue).orElseThrow())
                            .isTrue();
                    assertThat(descriptor.get("enumerable").asBoolean().map(JSBoolean::isBooleanTrue).orElseThrow())
                            .isTrue();
                    assertThat(descriptor.get("configurable").asBoolean().map(JSBoolean::isBooleanTrue).orElseThrow())
                            .isTrue();
                });

        // Normal case: non-existing property
        assertThat(getOwnPropertyDescriptor.call(object, "nonexistent").isUndefined()).isTrue();

        // Edge case: insufficient arguments
        assertThat(getOwnPropertyDescriptor.call(object).isUndefined()).isTrue();

        // Edge case: primitive (ToObject wraps it, then property lookup returns undefined)
        assertThat(getOwnPropertyDescriptor.call("not object", "prop").isUndefined()).isTrue();
    }

    @Test
    public void testGetOwnPropertyDescriptors() {
        assertIntegerWithJavet("""
                var obj = {a: 1, b: 2};
                var descs = Object.getOwnPropertyDescriptors(obj);
                descs.a.value + descs.b.value""");
    }

    @Test
    public void testGetOwnPropertyNames() {
        JSObject object = new JSObject(context);
        object.set("prop1", new JSString("value1"));
        object.set("prop2", new JSString("value2"));

        // Normal case: object with properties
        var getOwnPropertyNames = builtin(ObjectConstructor::getOwnPropertyNames);
        assertThat(getOwnPropertyNames.call(object)).isInstanceOfSatisfying(JSArray.class, names -> {
            assertThat(names.getLength()).isEqualTo(2);
            // Note: order may vary, so check both are present
            String name0 = names.get(0).asString().map(JSString::value).orElseThrow();
            String name1 = names.get(1).asString().map(JSString::value).orElseThrow();
            assertThat((name0.equals("prop1") && name1.equals("prop2"))
                    || (name0.equals("prop2") && name1.equals("prop1"))).isTrue();
        });

        // Normal case: empty object
        JSObject emptyObject = new JSObject(context);
        assertThat(getOwnPropertyNames.call(emptyObject)).isInstanceOfSatisfying(JSArray.class,
                names -> assertThat(names.getLength()).isEqualTo(0));

        // Edge case: no arguments
        assertPendingTypeError(getOwnPropertyNames.call());

        // Edge case: non-object primitive (should ToObject - strings have own properties)
        assertThat(getOwnPropertyNames.call("ab")).isInstanceOf(JSArray.class);

        assertObjectWithJavet("var obj = {first: 'John', last: 'Doe'}; Object.getOwnPropertyNames(obj)",
                "Object.getOwnPropertyNames([])", "Object.getOwnPropertyNames(['a','b'])",
                "Object.getOwnPropertyNames([null, undefined, 1])",
                "var a = [1,2]; a['x'] = 'x'; Object.getOwnPropertyNames(a)");

        assertErrorWithJavet("Object.getOwnPropertyNames(undefined)", "Object.getOwnPropertyNames()");

        assertStringWithJavet("JSON.stringify(Object.getOwnPropertyNames(Object).sort())");
    }

    @Test
    public void testGetOwnPropertySymbols() {
        JSObject object = new JSObject(context);
        JSSymbol symbol1 = new JSSymbol("sym1");
        JSSymbol symbol2 = new JSSymbol("sym2");
        object.set(JSPropertyKey.fromSymbol(symbol1), new JSString("value1"));
        object.set(JSPropertyKey.fromSymbol(symbol2), new JSString("value2"));

        // Normal case: object with symbol properties
        var getOwnPropertySymbols = builtin(ObjectConstructor::getOwnPropertySymbols);
        assertThat(getOwnPropertySymbols.call(object)).isInstanceOfSatisfying(JSArray.class,
                symbols -> assertThat(symbols.getLength()).isEqualTo(2));

        // Normal case: object with no symbol properties
        JSObject regularObject = new JSObject(context);
        regularObject.set("prop", new JSString("value"));
        assertThat(getOwnPropertySymbols.call(regularObject)).isInstanceOfSatisfying(JSArray.class,
                symbols -> assertThat(symbols.getLength()).isEqualTo(0));

        // Edge case: no arguments (should throw TypeError per spec)
        assertPendingTypeError(getOwnPropertySymbols.call());

        // Edge case: non-object primitive (should ToObject, then return empty symbol array)
        assertThat(getOwnPropertySymbols.call("not object")).isInstanceOfSatisfying(JSArray.class,
                symbols -> assertThat(symbols.getLength()).isEqualTo(0));
    }

    @Test
    public void testGetPrototypeOf() {
        JSObject prototype = new JSObject(context);
        JSObject object = new JSObject(context);
        object.setPrototype(prototype);

        // Normal case
        var getPrototypeOf = builtin(ObjectConstructor::getPrototypeOf);
        assertThat(getPrototypeOf.call(object)).isSameAs(prototype);

        // Edge case: null prototype
        JSObject objectWithNullPrototype = new JSObject(context);
        objectWithNullPrototype.setPrototype(null);
        assertThat(getPrototypeOf.call(objectWithNullPrototype).isNull()).isTrue();

        // Edge case: no arguments
        assertPendingTypeError(getPrototypeOf.call());

        // Edge case: non-object primitive (should ToObject per spec)
        assertThat(getPrototypeOf.call("test")).isInstanceOf(JSObject.class);

        assertBooleanWithJavet("""
                var proto = {x: 10}; var newObj = Object.create(proto);
                Object.getPrototypeOf(newObj) === proto""", """
                class A {};
                var a = new A();
                Object.getPrototypeOf(a) === A.prototype""", """
                class A {};
                var a = new A();
                typeof Object.getPrototypeOf(a) === 'Function'""");
    }

    @Test
    public void testHasOwn() {
        JSObject object = new JSObject(context);
        object.set("existingProp", new JSString("value"));

        // Normal case: existing property
        BuiltinAssertions hasOwn = builtin(ObjectConstructor::hasOwn);
        hasOwn.expectValue(JSBoolean.TRUE, object, "existingProp");

        // Normal case: non-existing property
        hasOwn.expectValue(JSBoolean.FALSE, object, "nonexistent");

        // Edge case: insufficient arguments (should return false, not throw)
        hasOwn.expectValue(JSBoolean.FALSE, object);

        // Edge case: no arguments
        assertPendingTypeError(callFunction(ObjectConstructor::hasOwn));

        // Edge case: non-object primitive (should ToObject per spec)
        hasOwn.expectValue(JSBoolean.TRUE, "test", "length");
    }

    @Test
    public void testHasOwnProperty() {
        JSObject object = numberedProperties("a", "b");

        // Normal case: property exists
        BuiltinAssertions hasOwnProperty = builtin(ObjectConstructor::hasOwnProperty, object);
        hasOwnProperty.expectValue(JSBoolean.TRUE, "a");

        // Property doesn't exist
        hasOwnProperty.expectValue(JSBoolean.FALSE, "z");

        // Edge case: no arguments
        hasOwnProperty.expectValue(JSBoolean.FALSE);

        // Edge case: called on non-object
        assertPendingTypeError(callBuiltin(ObjectConstructor::hasOwnProperty, "not object", "a"));
    }

    @Test
    public void testIs() {
        assertBooleanWithJavet("Object.is(42, 42)", "Object.is('hello', 'hello')", "Object.is(true, true)",
                "Object.is(null, null)", "Object.is(undefined, undefined)", "Object.is(1, 1)", "Object.is(1, 2)",
                "Object.is(NaN, NaN)", "Object.is(0, -0)", "Object.is(0, 0)", "var obj = {}; Object.is(obj, obj)",
                "Object.is({}, {})");
    }

    @Test
    public void testIsExtensible() {
        assertBooleanWithJavet("var obj = {}; Object.isExtensible(obj)",
                "var obj2 = {}; Object.preventExtensions(obj2); Object.isExtensible(obj2)",
                "var obj3 = {}; Object.seal(obj3); Object.isExtensible(obj3)",
                "var obj4 = {}; Object.freeze(obj4); Object.isExtensible(obj4)");
    }

    @Test
    public void testIsFrozen() {
        JSObject object = new JSObject(context);
        object.set("a", new JSNumber(1));

        // Normal case: not frozen
        var isFrozen = builtin(ObjectConstructor::isFrozen);
        assertThat(isFrozen.call(object)).isSameAs(JSBoolean.FALSE);

        // After freezing via ObjectConstructor.freeze (which sets property descriptors)
        callFunction(ObjectConstructor::freeze, object);
        assertThat(isFrozen.call(object)).isSameAs(JSBoolean.TRUE);

        // Edge case: no arguments
        assertPendingTypeError(isFrozen.call());
    }

    @Test
    public void testIsSealed() {
        JSObject object = new JSObject(context);
        object.set("a", new JSNumber(1));

        // Normal case: not sealed
        var isSealed = builtin(ObjectConstructor::isSealed);
        assertThat(isSealed.call(object)).isSameAs(JSBoolean.FALSE);

        // After sealing via ObjectConstructor.seal (which sets property descriptors)
        callFunction(ObjectConstructor::seal, object);
        assertThat(isSealed.call(object)).isSameAs(JSBoolean.TRUE);

        // Edge case: no arguments
        assertPendingTypeError(isSealed.call());
    }

    @Test
    public void testKeys() {
        JSObject object = numberedProperties("a", "b", "c");

        // Normal case
        var keysMethod = builtin(ObjectConstructor::keys);
        assertThat(keysMethod.call(object)).isInstanceOfSatisfying(JSArray.class,
                keys -> assertThat(keys.getLength()).isEqualTo(3));

        // Edge case: empty object
        JSObject emptyObject = new JSObject(context);
        assertThat(keysMethod.call(emptyObject)).isInstanceOfSatisfying(JSArray.class,
                keys -> assertThat(keys.getLength()).isEqualTo(0));

        // Edge case: no arguments
        assertPendingTypeError(keysMethod.call());

        // Edge case: non-object
        assertPendingTypeError(keysMethod.call(JSNull.INSTANCE));

        JSObject negativeKey = context.createJSObject();
        negativeKey.set(JSPropertyKey.fromIndex(-1), JSBoolean.TRUE);
        JSArray keys = (JSArray) keysMethod.call(negativeKey);
        assertThat(keys.get(0)).isEqualTo(new JSString("-1"));

        assertStringWithJavet("var obj = {a: 1, b: 2, c: 3}; JSON.stringify(Object.keys(obj))");
    }

    @Test
    public void testPreventExtensions() {
        JSObject object = new JSObject(context);

        // Normal case: prevent extensions on object
        var preventExtensions = builtin(ObjectConstructor::preventExtensions);
        assertThat(preventExtensions.call(object)).isSameAs(object);

        // Edge case: no arguments
        assertPendingTypeError(preventExtensions.call());

        // Edge case: non-object (should return as-is)
        JSValue primitive = new JSString("string");
        assertThat(preventExtensions.call(primitive)).isSameAs(primitive);
    }

    @Test
    public void testSeal() {
        JSObject object = new JSObject(context);
        object.set("a", new JSNumber(1));

        // Normal case
        var sealMethod = builtin(ObjectConstructor::seal);
        assertThat(sealMethod.call(object)).isSameAs(object);
        assertThat(object.isSealed()).isTrue();

        // Edge case: no arguments
        assertPendingTypeError(sealMethod.call());

        // Test seal behavior with Javet comparison
        assertBooleanWithJavet(
                // Test seal prevents adding properties
                """
                        var obj = {a: 1}; Object.seal(obj);
                        obj.b = 2;
                        obj.b === undefined""",
                // Test seal prevents deleting properties
                """
                        var obj = {a: 1}; Object.seal(obj);
                        delete obj.a;
                        obj.a === 1""",
                // Test seal allows modifying properties (difference from freeze)
                """
                        var obj = {a: 1}; Object.seal(obj);
                        obj.a = 999;
                        obj.a === 999""",
                // Test configurable is false after seal
                """
                        var obj = {a: 1}; Object.seal(obj);
                        var desc = Object.getOwnPropertyDescriptor(obj, 'a');
                        desc.configurable === false""",
                // Test writable is still true after seal (difference from freeze)
                """
                        var obj = {a: 1}; Object.seal(obj);
                        var desc = Object.getOwnPropertyDescriptor(obj, 'a');
                        desc.writable === true""",
                // Test isSealed returns true after seal
                """
                        var obj = {a: 1}; Object.seal(obj);
                        Object.isSealed(obj)""",
                // Test isExtensible returns false after seal
                """
                        var obj = {a: 1}; Object.seal(obj);
                        !Object.isExtensible(obj)""",
                // Test isFrozen returns false after seal (seal is not freeze)
                """
                        var obj = {a: 1}; Object.seal(obj);
                        !Object.isFrozen(obj)""");
    }

    @Test
    public void testSetPrototypeOf() {
        JSObject object = new JSObject(context);
        JSObject newPrototype = new JSObject(context);
        newPrototype.set("y", new JSNumber(200));

        // Normal case
        var setPrototypeOf = builtin(ObjectConstructor::setPrototypeOf);
        assertThat(setPrototypeOf.call(object, newPrototype)).isSameAs(object);
        assertThat(object.getPrototype()).isSameAs(newPrototype);

        // Edge case: set to null
        assertThat(setPrototypeOf.call(object, JSNull.INSTANCE)).isSameAs(object);
        assertThat(object.getPrototype()).isNull();

        // Edge case: missing arguments
        assertPendingTypeError(setPrototypeOf.call(object));

        // Edge case: non-object primitive target (should return as-is per spec)
        JSValue primitiveTarget = new JSString("not object");
        assertThat(setPrototypeOf.call(primitiveTarget, newPrototype)).isSameAs(primitiveTarget);

        // Edge case: invalid prototype
        assertPendingTypeError(setPrototypeOf.call(object, "invalid"));
    }

    @Test
    public void testValues() {
        JSObject object = numberedProperties("a", "b", "c");

        // Normal case
        var valuesMethod = builtin(ObjectConstructor::values);
        assertThat(valuesMethod.call(object)).isInstanceOfSatisfying(JSArray.class,
                values -> assertThat(values.getLength()).isEqualTo(3));

        // Edge case: empty object
        JSObject emptyObject = new JSObject(context);
        assertThat(valuesMethod.call(emptyObject)).isInstanceOfSatisfying(JSArray.class,
                values -> assertThat(values.getLength()).isEqualTo(0));

        // Edge case: no arguments
        assertPendingTypeError(valuesMethod.call());

        assertStringWithJavet("var obj = {a: 1, b: 2, c: 3}; JSON.stringify(Object.values(obj))");
    }
}
