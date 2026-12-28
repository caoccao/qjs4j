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
 * Unit tests for FunctionPrototype methods.
 */
public class FunctionPrototypeTest extends BaseJavetTest {

    private JSFunction sumFunction() {
        return new JSNativeFunction(context, "sum", 2, (childContext, thisArg, args) -> {
            double sum = 0;
            for (JSValue arg : args) {
                if (arg instanceof JSNumber number) {
                    sum += number.value();
                }
            }
            return new JSNumber(sum);
        });
    }

    @Test
    public void testApply() {
        JSFunction testFunction = sumFunction();

        // Normal case: apply with array of arguments
        JSArray argsArray = nativeArray(1, 2, 3);

        BuiltinAssertions apply = builtin(FunctionPrototype::apply, testFunction);
        apply.expectNumber(6.0, JSUndefined.INSTANCE, // thisArg
                argsArray);

        // Normal case: apply with custom thisArg
        JSObject customThis = new JSObject(context);
        apply.expectNumber(6.0, customThis, argsArray);

        // Normal case: apply with no arguments array
        apply.expectNumber(0.0, JSUndefined.INSTANCE);

        // Normal case: apply with null/undefined arguments array
        apply.expectNumber(0.0, JSUndefined.INSTANCE, JSNull.INSTANCE);

        // Normal case: apply with array-like object
        JSObject arrayLikeObject = new JSObject(context);
        arrayLikeObject.set("0", new JSNumber(4));
        arrayLikeObject.set("1", new JSNumber(5));
        arrayLikeObject.set("2", new JSNumber(6));
        arrayLikeObject.set("length", new JSNumber(3));
        apply.expectNumber(15.0, JSUndefined.INSTANCE, arrayLikeObject);

        // Edge case: apply with non-array arguments
        var applyMethod = nativeMethod(FunctionPrototype::apply);
        assertTypeError(applyMethod.call(testFunction, JSUndefined.INSTANCE, "not an array"));
        assertThat(context.getPendingException()).isNotNull();

        // Edge case: called on non-function
        assertTypeError(applyMethod.call("not a function"));
        assertThat(context.getPendingException()).isNotNull();
    }

    @Test
    public void testBind() {
        // Create a test function that returns this.value + sum of arguments
        JSFunction testFunction = new JSNativeFunction(context, "addToThis", 2, (childContext, thisArg, args) -> {
            double sum = 0;
            if (thisArg instanceof JSObject object && object.get("value") instanceof JSNumber number) {
                sum += number.value();
            }
            for (JSValue arg : args) {
                if (arg instanceof JSNumber number) {
                    sum += number.value();
                }
            }
            return new JSNumber(sum);
        });

        // Normal case: bind with thisArg
        JSObject boundThis = new JSObject(context);
        boundThis.set("value", new JSNumber(10));

        var bindMethod = builtin(FunctionPrototype::bind, testFunction);
        JSValue result = bindMethod.call(boundThis, 1, 2);
        JSBoundFunction boundFunction = result.asBoundFunction().orElseThrow();

        // Call the bound function
        assertNumberValue(boundFunction.call(context, JSUndefined.INSTANCE, nativeArguments(3)), 16.0); // 10
        // +
        // 1
        // +
        // 2
        // +
        // 3

        // Normal case: bind with no pre-bound arguments
        result = bindMethod.call(boundThis);
        boundFunction = result.asBoundFunction().orElseThrow();

        assertNumberValue(boundFunction.call(context, JSUndefined.INSTANCE, nativeArguments(5)), 15.0); // 10
        // +
        // 5

        // Edge case: called on non-function
        result = callBuiltin(FunctionPrototype::bind, "not a function");
        assertTypeError(result);
        assertThat(context.getPendingException()).isNotNull();
    }

    @Test
    public void testCall() {
        JSFunction testFunction = sumFunction();

        // Normal case: call with arguments
        BuiltinAssertions call = builtin(FunctionPrototype::call, testFunction);
        call.expectNumber(6.0, JSUndefined.INSTANCE, // thisArg
                1, 2, 3);

        // Normal case: call with custom thisArg
        JSObject customThis = new JSObject(context);
        call.expectNumber(5.0, customThis, 5);

        // Normal case: call with no arguments
        call.expectNumber(0.0, JSUndefined.INSTANCE);

        // Normal case: call with no thisArg and no arguments
        call.expectNumber(0.0);

        // Edge case: called on non-function
        assertTypeError(callBuiltin(FunctionPrototype::call, "not a function"));
        assertThat(context.getPendingException()).isNotNull();
    }

    @Test
    public void testCallerAndArgumentsAccessOnNonStrictFunction() {
        // Non-strict function accessing .caller and .arguments should not throw (returns undefined per QuickJS)
        assertBooleanWithJavet("(function f() { f.caller; return true; })()",
                "(function f() { f.arguments; return true; })()");

        // Strict function .caller and .arguments access should throw TypeError
        assertErrorWithJavet("(() => {}).caller", "(() => {}).arguments", "(function() { 'use strict'; }).caller",
                "(function() { 'use strict'; }).arguments");

        // A running sloppy function reports its caller, skipping eval code, and its arguments; a strict caller, the
        // script itself and a function that is not running report null. The functions come from the Function
        // constructor so that they are sloppy in the strict run too.
        assertStringWithJavet(
                """
                        var lib = new Function(`
                          function callee() {
                            var c = callee.caller;
                            return [c === null ? 'null' : c.name, callee.arguments.length, callee.arguments[0]].join(':');
                          }
                          function usesArguments(a) { var own = arguments; return [usesArguments.arguments[0], own.length].join(':'); }
                          function caller() { return callee(1, 2); }
                          function viaEval() { return eval('callee(3)'); }
                          function strictCaller() { 'use strict'; return callee(4); }
                          return { callee, usesArguments, caller, viaEval, strictCaller };
                        `)();
                        [lib.caller(), lib.viaEval(), lib.strictCaller(), lib.callee(5), lib.usesArguments(6, 7),
                          String(lib.callee.caller), String(lib.callee.arguments)].join(' | ')""");
    }

    @Test
    public void testCallerBehindNativeFunctions() {
        // The built-ins that V8 has implemented in C++ leave no frame there, so the script behind them is the caller.
        assertStringWithJavet(
                """
                        new Function(`
                          var caller;
                          function callback() { var c = callback.caller; caller = c === null ? 'null' : c.name; return 1; }
                          function run(call) { try { call(callback); } catch (e) { } return caller; }
                          return [
                            function parse(f) { JSON.parse('1', f); }, function stringify(f) { JSON.stringify(1, f); },
                            function construct(f) { Reflect.construct(f, []); }, function promise(f) { new Promise(f); },
                            function map(f) { [1].map(f); }, function boundMap(f) { [].map.bind([1])(f); },
                            function appliedMap(f) { Reflect.apply([].map, [1], [f]); },
                            function calledMap(f) { [].map.call([1], f); }, function proxiedMap(f) { new Proxy([].map, {}).call([1], f); },
                            function typed(f) { new Uint8Array({ length: { valueOf: f } }); }, function date(f) { new Date({ valueOf: f }); },
                            function error(f) { new Error({ toString: f }); }, function call(f) { f.call(); }, function direct(f) { f(); }
                          ].map(run).join();
                        `)()""");
    }

    @Test
    public void testCallerIsASloppyFunctionArrowOrMethod() {
        // A sloppy function, arrow, method or accessor is reported as the caller, as in V8; a strict one is not.
        assertStringWithJavet("""
                new Function(`
                  function callee() { var c = callee.caller; return c === null ? 'null' : (c.name || 'anon'); }
                  var arrowCaller = () => { var r = callee(); return r; };
                  function strictCaller() { 'use strict'; var r = callee(); return r; }
                  class K { m() { var r = callee(); return r; } }
                  var obj = { method() { var r = callee(); return r; }, get g() { var r = callee(); return r; } };
                  return [arrowCaller(), strictCaller(), new K().m(), obj.method(), obj.g].join();
                `)()""");
        // A generator or async function is not reported (test262 staging/sm/Function/function-caller-restrictions.js),
        // where V8 reports it.
        context.eval("""
                var results = [];
                var lib = new Function(`
                  function callee() { return String(callee.caller); }
                  function* generatorCaller() { var r = callee(); yield r; }
                  async function asyncCaller() { results.push(callee()); }
                  results.push(generatorCaller().next().value);
                  asyncCaller();
                `);
                lib();""");
        context.processMicrotasks();
        assertThat(context.eval("results.join()").toString()).isEqualTo("null,null");
    }

    @Test
    public void testCallerIsTheFunctionTheHostCalled() throws Exception {
        String code = """
                function look() { return String(look.caller && look.caller.name); }
                function outer() { return look(); }""";
        v8Runtime.getExecutor(code).executeVoid();
        String expected = v8Runtime.getGlobalObject().invokeString("outer");
        context.eval(code);
        JSFunction outer = (JSFunction) context.getGlobalObject().get("outer");
        assertThat(outer.call(context, JSUndefined.INSTANCE).toString()).isEqualTo(expected).isEqualTo("outer");
    }

    @Test
    public void testCallerOfAFunctionCalledByAJobIsNull() {
        assertStringWithJavet("""
                var callee = new Function('return String(arguments.callee.caller)');
                Promise.resolve().then(callee)""");
    }

    @Test
    public void testCallerOfAFunctionTheHostCallsIsNull() {
        JSFunction look = (JSFunction) context.eval("(function look() { return String(look.caller); })");
        assertThat(look.call(context, JSUndefined.INSTANCE).toString()).isEqualTo("null");
    }

    @Test
    public void testCallerThroughANativeFunction() {
        // A native function is the caller's boundary, [1].map(f) included, but the built-ins that only forward a call
        // — call, apply, Reflect.apply, an indirect eval — are not; as in V8.
        assertStringWithJavet("""
                function look() { return look.caller ? look.caller.name : 'null'; }
                function nativeCaller() { return [1].map(look)[0]; }
                function direct() { return look(); }
                function viaApply() { return Reflect.apply(look, undefined, []); }
                function viaCall() { return look.call(); }
                function viaFunctionApply() { return look.apply(); }
                function viaBind() { return look.bind()(); }
                function viaGetter() { const o = { get x() { return look(); } }; return o.x; }
                function viaEval() { return eval('look()'); }
                function viaIndirect() { return (0, eval)('look()'); }
                function viaArrow() { return (() => look())(); }
                function viaNested() { return [1].map(() => look())[0]; }
                function viaSort() { let r; [2, 1].sort(() => { r = look(); return 0; }); return r; }
                [nativeCaller(), direct(), viaApply(), viaCall(), viaFunctionApply(), viaBind(), viaGetter(), viaEval(),
                  viaIndirect(), viaArrow(), viaNested(), viaSort(), [1].map(look)[0]].join()""");
    }

    @Test
    public void testFunctionCall() {
        assertStringWithJavet("""
                const a = {};
                a.x = function f(a, b) {
                  if (a === b) {
                    // Handle +/-0 vs. -/+0
                    return a !== 0 || 1 / a === 1 / b;
                  }
                  // Handle NaN vs. NaN
                  return a !== a && b !== b;
                };
                a.f = a.x;
                JSON.stringify(a.f(2,3), a.f('a','b'), a.f(null, undefined));""");
        assertIntegerWithJavet("""
                function f1(a, b) {
                    return a + b;
                }
                f1(2, 3);""", """
                function f2(a, b) {
                    return a - b;
                }
                f2(5, 7);""");
    }

    @Test
    public void testFunctionConstructor() {
        // Normal case: function with parameters and body
        var functionConstructor = builtin(FunctionConstructor::call);
        JSValue result = functionConstructor.call("a", "b", "return a + b;");
        assertThat(result).isInstanceOfSatisfying(JSFunction.class, function -> {
            JSValue callResult = function.call(context, JSUndefined.INSTANCE, nativeArguments(2, 3));
            assertNumberValue(callResult, 5.0);
        });

        // Normal case: function with only body (no parameters)
        result = functionConstructor.call("return 42;");
        assertThat(result).isInstanceOfSatisfying(JSFunction.class, function -> {
            JSValue callResult = function.call(context, JSUndefined.INSTANCE);
            assertNumberValue(callResult, 42.0);
        });

        // Normal case: function with empty body
        result = functionConstructor.call();
        assertThat(result).isInstanceOfSatisfying(JSFunction.class, function -> {
            JSValue callResult = function.call(context, JSUndefined.INSTANCE);
            assertThat(callResult).isEqualTo(JSUndefined.INSTANCE);
        });

        // Normal case: function with multiple parameters
        result = functionConstructor.call("x", "y", "z", "return x * y + z;");
        assertThat(result).isInstanceOfSatisfying(JSFunction.class, function -> {
            JSValue callResult = function.call(context, JSUndefined.INSTANCE, nativeArguments(3, 4, 5));
            assertNumberValue(callResult, 17.0);
        });

        // Edge case: syntax error in function body
        result = functionConstructor.call("a", "return a +"); // Incomplete expression
        assertPendingSyntaxError(result);
    }

    @Test
    public void testFunctionConstructorWithJavet() {
        assertIntegerWithJavet(
                // Test basic function creation with parameters and body
                "new Function('a', 'b', 'return a + b;')(2, 3)", "new Function('x', 'y', 'return x * y;')(4, 5)",
                // Test function with single parameter
                "new Function('n', 'return n * 2;')(21)",
                // Test function with multiple statements in body
                "new Function('x', 'var y = x * 2; return y + 1;')(5)",
                // Test function that uses this context
                "var obj = {value: 10}; new Function('return this.value;').call(obj)",
                // Test function with closure
                "(function() { var x = 5; var f = new Function('y', 'return y * 2;'); return f(x); })()",
                // Test function length property (number of parameters)
                "new Function('a', 'b', 'c', 'return a + b + c;').length", "new Function('return 1;').length",
                "new Function('x', 'return x;').length",
                // Test function with only body (no parameters)
                "new Function('return 42;')()");
        assertDoubleWithJavet("new Function('return Math.PI * 2;')()");

        assertObjectWithJavet(
                // Test function with empty body
                "new Function()()");

        assertStringWithJavet("new Function('name', 'return \"Hello, \" + name;')('World')",
                "new Function('a', 'b', 'return a + b;')('foo', 'bar')",
                // Test function name property
                "new Function('x', 'return x;').name");

        assertBooleanWithJavet(
                // Test boolean return
                "new Function('x', 'return x > 5;')(10)", "new Function('a', 'b', 'return a === b;')(5, 5)");
    }

    @Test
    public void testFunctionEdgeCasesWithJavet() {
        assertIntegerWithJavet("""
                (() => {
                  function sum(a, b, c) {
                    return a + b + c;
                  }
                  return sum.apply(null, { 0: 1, 1: 2, 2: 3, length: 3 });
                })()""", """
                (() => {
                  function sum(a, b, c) {
                    return a + b + c;
                  }
                  const args = (function() { return arguments; })(1, 2, 3);
                  return sum.apply(null, args);
                })()""");

        assertBooleanWithJavet("""
                (() => {
                  function C(a, b) {
                    this.sum = a + b;
                  }
                  const Bound = C.bind({ sum: -1 }, 2);
                  const instance = new Bound(5);
                  return instance.sum === 7 && instance instanceof C && instance instanceof Bound;
                })()""", """
                (() => {
                  const methods = ['call', 'apply', 'bind', 'toString'];
                  const methodsOk = methods.every((name) => {
                    const d = Object.getOwnPropertyDescriptor(Function.prototype, name);
                    return d.writable === true && d.enumerable === false && d.configurable === true;
                  });
                  const constructorDesc = Object.getOwnPropertyDescriptor(Function, 'prototype');
                  return methodsOk
                    && constructorDesc.writable === false
                    && constructorDesc.enumerable === false
                    && constructorDesc.configurable === false;
                })()""");

        assertErrorWithJavet("new Function(Symbol('x'))");

        JSValue nonConstructorBoundFunction = context.eval("(() => 1).bind(null)");
        assertThat(JSTypeChecking.isConstructor(nonConstructorBoundFunction)).isFalse();
    }

    @Test
    public void testGetLength() {
        // Normal case: function with length
        JSFunction testFunction = new JSNativeFunction(context, "test", 3,
                (childContext, thisArg, args) -> JSUndefined.INSTANCE);
        var getLength = nativeMethod(FunctionPrototype::getLength);
        assertNumberValue(getLength.call(testFunction), 3.0);

        // Normal case: function with zero length
        JSFunction zeroFunction = new JSNativeFunction(context, "zero", 0,
                (childContext, thisArg, args) -> JSUndefined.INSTANCE);
        assertNumberValue(getLength.call(zeroFunction), 0.0);

        // Edge case: called on non-function
        assertTypeError(getLength.call("not a function"));
        assertThat(context.getPendingException()).isNotNull();
    }

    @Test
    public void testGetName() {
        // Normal case: function with name
        JSFunction testFunction = new JSNativeFunction(context, "myFunction", 1,
                (childContext, thisArg, args) -> JSUndefined.INSTANCE);
        var getName = nativeMethod(FunctionPrototype::getName);
        assertStringValue(getName.call(testFunction), "myFunction");

        // Normal case: function without name
        JSFunction anonymousFunction = new JSNativeFunction(context, "", 1,
                (childContext, thisArg, args) -> JSUndefined.INSTANCE);
        assertStringValue(getName.call(anonymousFunction), "");

        // Edge case: called on non-function
        assertTypeError(getName.call("not a function"));
        assertThat(context.getPendingException()).isNotNull();
    }

    @Test
    public void testPrototype() {
        assertObjectWithJavet("Object.getOwnPropertyNames(Function.prototype).sort()");
    }

    @Test
    public void testPrototypeArguments() {
        // Test that 'arguments' property exists
        assertBooleanWithJavet("'arguments' in Function.prototype");

        assertStringWithJavet(
                // Test that accessing 'arguments' throws TypeError
                "try { Function.prototype.arguments; 'no error' } catch (e) { `${e.name}: ${e.message}` }",
                // Test that setting 'arguments' throws TypeError
                "try { Function.prototype.arguments = 'test'; 'no error' } catch (e) { `${e.name}: ${e.message}` }",
                // Test property descriptor
                "JSON.stringify(Object.getOwnPropertyDescriptor(Function.prototype, 'arguments'))");
    }

    @Test
    public void testPrototypeCaller() {
        // Test that 'caller' property exists
        assertBooleanWithJavet("'caller' in Function.prototype");

        // Test that accessing 'caller' throws TypeError
        assertStringWithJavet("try { Function.prototype.caller; 'no error' } catch (e) { `${e.name}: ${e.message}` }",
                // Test that setting 'caller' throws TypeError
                "try { Function.prototype.caller = 'test'; 'no error' } catch (e) { `${e.name}: ${e.message}` }");

        // Test property descriptor
        assertObjectWithJavet("Object.getOwnPropertyDescriptor(Function.prototype, 'caller')");
    }

    @Test
    public void testPrototypeLength() {
        // Test that 'length' property value is 0
        assertIntegerWithJavet("Function.prototype.length");

        // Test property descriptor
        assertStringWithJavet("JSON.stringify(Object.getOwnPropertyDescriptor(Function.prototype, 'length'))");

        assertBooleanWithJavet(
                // Test that length is not enumerable
                "Object.keys(Function.prototype).includes('length')",
                // Test that length is configurable
                "Object.getOwnPropertyDescriptor(Function.prototype, 'length').configurable");

        assertIntegerWithJavet("Function.prototype.length = 5; Function.prototype.length");

        // Test that length is not writable
        assertBooleanWithJavet("Object.getOwnPropertyDescriptor(Function.prototype, 'length').writable");
    }

    @Test
    public void testPrototypeName() {
        assertStringWithJavet(
                // Test that 'name' property value is empty string
                "Function.prototype.name", "Function.prototype.name = 'test';");

        // Test property descriptor
        assertObjectWithJavet("Object.getOwnPropertyDescriptor(Function.prototype, 'name')");

        assertBooleanWithJavet(
                // Test that name is not enumerable
                "Object.keys(Function.prototype).includes('name')",
                // Test that name is configurable
                "Object.getOwnPropertyDescriptor(Function.prototype, 'name').configurable");
    }

    @Test
    public void testToString() {
        // Normal case: function with name (QuickJS format)
        JSFunction testFunction = new JSNativeFunction(context, "testFunction", 1,
                (childContext, thisArg, args) -> JSUndefined.INSTANCE);
        var toString_ = nativeMethod(FunctionPrototype::toString_);
        assertStringValue(toString_.call(testFunction), "function testFunction() { [native code] }");

        // Normal case: function without name
        JSFunction anonymousFunction = new JSNativeFunction(context, "", 1,
                (childContext, thisArg, args) -> JSUndefined.INSTANCE);
        assertStringValue(toString_.call(anonymousFunction), "function () { [native code] }");

        // Edge case: called on non-function
        assertTypeError(toString_.call("not a function"));
        assertThat(context.getPendingException()).isNotNull();
        context.clearPendingException(); // Clear the exception before next test

        assertStringWithJavet("""
                function f1() {
                    return 1; // Test
                }
                String(f1);""", """
                function f2() {
                    return 1; // Test
                }
                f2.toString();""");
    }
}
