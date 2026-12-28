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

package com.caoccao.qjs4j.compilation.ast;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

public class DefaultParameterTest extends BaseJavetTest {

    @Test
    public void testArrowBothParametersDefault() {
        assertIntegerWithJavet("var f = (x = 10, y = 20) => x + y; f();");
    }

    @Test
    void testArrowDefaultArgument() {
        assertIntegerWithJavet("var f = (x = 42) => x; f(10);", "var f = (x = 42) => x; f();",
                "var f = (x = 42) => x; f(undefined);");
    }

    @Test
    public void testArrowDefaultExpression() {
        assertIntegerWithJavet("var f = (x = 2 * 3 + 1) => x; f();");
    }

    @Test
    public void testArrowDefaultLazyEvaluation() {
        assertIntegerWithJavet("""
                var count = 0;
                var counter = () => { count++; return count; };
                var f = (x = counter()) => x;
                f(99);
                count;""");
    }

    @Test
    public void testArrowDefaultNotTriggeredByNull() {
        assertBooleanWithJavet("var f = (x = 42) => x === null; f(null);");
    }

    @Test
    public void testArrowDefaultWithBlockBody() {
        assertIntegerWithJavet("var f = (x = 42) => { return x; }; f();");
    }

    @Test
    public void testArrowDefaultWithFunctionCall() {
        assertIntegerWithJavet("""
                var count = 0;
                var counter = () => { count++; return count; };
                var f = (x = counter()) => x;
                f();""");
    }

    @Test
    public void testArrowFunctionLength() {
        assertIntegerWithJavet("var f = (x, y = 10) => x + y; f.length;");
    }

    @Test
    void testArrowSecondDefaultArgument() {
        assertIntegerWithJavet("var f = (x, y = 100) => x + y; f(1, 200);", "var f = (x, y = 100) => x + y; f(1);");
    }

    @Test
    public void testBodyVarsAreBoundApartFromTheParameters() {
        // A function whose parameter list is not simple binds its body's vars in a scope of their own: a closure
        // created in the parameter list keeps seeing the parameter, a body var named like it starts with its value,
        // and an eval in a parameter default sees the parameters only.
        assertStringWithJavet("""
                (function (a, b = () => a) { var a = 2; return [a, b()].join(); })(1)""", """
                (function (a, b = () => eval('a')) { var a = 2; return [a, b()].join(); })(1)""", """
                (function (a, b = () => eval('a = 5'), c = () => a) { var a = 2; b(); return [a, c()].join(); })(1)""",
                """
                        (function (a, b = () => eval('typeof x')) { var x = 2; return b(); })(1)""", """
                        (function (a, b = function () { return eval('a'); }) { var a = 2; return String(b()); })(1)""",
                """
                        (function (a, b = () => eval('a')) { a = 3; var a; return [a, b()].join(); })(1)""", """
                        (function (a = 1, b = () => eval('a')) { var a = 2; return [b(), a].join(); })()""", """
                        (function ({x}, f = () => x) { var x = 2; return [x, f()].join(); })({x: 1})""", """
                        (function ([a = 1], f = () => a) { var a = 2; return [a, f()].join(); })([])""", """
                        (function (a = 1, f = () => a) { function a() {} return [typeof a, typeof f()].join(); })()""",
                """
                        (function (a, f = () => a) { var a = 2; { function a() {} } return [typeof a, f()].join(); })(1)""",
                """
                        (function (a, b = (eval('var c = 3'), () => c)) { var c = 4; return [c, b()].join(); })(1)""",
                """
                        (function (f = () => typeof g) { function g() {} return f(); })()""", """
                        (function (x, ...r) { var r; return String(r.length); })(1, 2, 3)""",
                """
                        (function (a = 1, f = () => a) { var a; function a() {} return [typeof a, typeof f()].join(); })()""",
                """
                        (function (a = 1) { { function f() {} } return typeof f; })()""", """
                        (function (a = 1) { var f; { function f() {} } return typeof f; })()""");
    }

    @Test
    void testDeclarationDefaultArgument() {
        assertIntegerWithJavet("function f(x = 42) { return x; } f(0);", "function f(x = 42) { return x; } f(10);",
                "function f(x = 42) { return x; } f();", "function f(x = 42) { return x; } f(undefined);");
    }

    @Test
    void testDeclarationMultipleDefaults() {
        assertIntegerWithJavet("function f(x = 10, y = 20) { return x + y; } f();",
                "function f(x = 10, y = 20) { return x + y; } f(5, 15);",
                "function f(x = 10, y = 20) { return x + y; } f(5);");
    }

    @Test
    void testDeclarationSecondDefaultArgument() {
        assertIntegerWithJavet("function f(x, y = 100) { return y; } f(1);",
                "function f(x, y = 100) { return y; } f(1, 200);");
    }

    @Test
    public void testDefaultAfterRestThrows() {
        assertErrorWithJavet("function f(...rest, x = 42) { return x; }");
    }

    @Test
    public void testDefaultParameterArgumentsLengthWithValue() {
        assertIntegerWithJavet("""
                function f(x = 42) { return arguments.length; }
                f(10);""");
    }

    @Test
    public void testDefaultParameterDoesNotAffectArgumentsLength() {
        assertIntegerWithJavet("""
                function f(x = 42) { return arguments.length; }
                f();""");
    }

    @Test
    void testDefaultWithTrailingComma() {
        assertIntegerWithJavet("function f(x = 42,) { return x; } f();", "function f(x = 42,) { return x; } f(10);");
    }

    @Test
    public void testEvalInTheBodyDeclaresVarsOfTheBody() {
        // The eval's var is a new binding of the body, which shadows a parameter of the same name from then on and
        // which
        // a closure created in the parameter list does not see.
        assertStringWithJavet("""
                (function (a = 1) { eval('var a = 2'); return String(a); })()""", """
                (function (a = 1) { eval('var a'); return String(a); })()""", """
                (function (a = 1, g = () => a) { eval('var a = 2'); return [a, g()].join(); })()""", """
                (function (a = 1, p = () => a) { a = 4; eval('var a'); return [a, p()].join(); })()""", """
                (function ({x}) { eval('var x'); return String(x); })({x: 1})""", """
                (function (a = 1, g = () => typeof z) { eval('var z = 9'); return [z, g()].join(); })()""", """
                var g;
                (function (a = 1, f = () => typeof z) { g = f; eval('var z = 9'); })();
                g()""", """
                (function (a = 1) { var b = 5; return String(eval('a + b')); })()""", """
                (function (a = eval('var z = 1; z'), f = () => typeof z) { return [a, f()].join(); })()""",
                """
                        (function () { try { (function (a = eval('(')) {})(); return 'no error'; } catch (e) { return e.name; } })()""");
    }

    @Test
    void testExpressionDefaultArgument() {
        assertIntegerWithJavet("var f = function(x = 42) { return x; }; f(10);",
                "var f = function(x = 42) { return x; }; f();");
    }

    @Test
    public void testFunctionDeclarationDefaultBoolean() {
        assertBooleanWithJavet("function f(x = true) { return x; } f();");
    }

    @Test
    public void testFunctionDeclarationDefaultCalledEachTime() {
        assertIntegerWithJavet("""
                var count = 0;
                function counter() { count++; return count; }
                function f(x = counter()) { return x; }
                f(); f(); f();
                count;""");
    }

    @Test
    public void testFunctionDeclarationDefaultExpression() {
        assertIntegerWithJavet("function f(x = 2 + 3) { return x; } f();");
    }

    @Test
    public void testFunctionDeclarationDefaultFunctionCall() {
        assertIntegerWithJavet("""
                var count = 0;
                function counter() { count++; return count; }
                function f(x = counter()) { return x; }
                f();""");
    }

    @Test
    public void testFunctionDeclarationDefaultLazyEvaluation() {
        assertIntegerWithJavet("""
                var count = 0;
                function counter() { count++; return count; }
                function f(x = counter()) { return x; }
                f(99);
                count;""");
    }

    @Test
    public void testFunctionDeclarationDefaultNotTriggeredByEmptyString() {
        assertStringWithJavet("function f(x = 'default') { return x; } f('');");
    }

    @Test
    public void testFunctionDeclarationDefaultNotTriggeredByFalse() {
        assertBooleanWithJavet("function f(x = true) { return x; } f(false);");
    }

    @Test
    public void testFunctionDeclarationDefaultNotTriggeredByNaN() {
        assertBooleanWithJavet("function f(x = 42) { return typeof x === 'number' && isNaN(x); } f(NaN);");
    }

    @Test
    public void testFunctionDeclarationDefaultNotTriggeredByNull() {
        assertBooleanWithJavet("function f(x = 42) { return x === null; } f(null);");
    }

    @Test
    public void testFunctionDeclarationDefaultReferencesEarlierParameter() {
        assertIntegerWithJavet("function f(x, y = x * 2) { return y; } f(5);");
    }

    @Test
    public void testFunctionDeclarationDefaultString() {
        assertStringWithJavet("function f(x = 'hello') { return x; } f();");
    }

    @Test
    public void testFunctionDeclarationDefaultUsedInBody() {
        assertIntegerWithJavet("""
                function f(x = 10) {
                    var y = x + 5;
                    return y;
                }
                f();""");
    }

    @Test
    public void testFunctionDeclarationDefaultWithArrayLiteral() {
        assertIntegerWithJavet("function f(x = [1, 2, 3]) { return x[1]; } f();");
    }

    @Test
    public void testFunctionDeclarationDefaultWithClosureCapture() {
        assertIntegerWithJavet("""
                var val = 42;
                function f(x = val) { return x; }
                f();""");
    }

    @Test
    public void testFunctionDeclarationDefaultWithCommaOperator() {
        assertIntegerWithJavet("function f(x = (1, 2, 3)) { return x; } f();");
    }

    @Test
    public void testFunctionDeclarationDefaultWithObjectLiteral() {
        assertIntegerWithJavet("function f(x = {a: 42}) { return x.a; } f();");
    }

    @Test
    public void testFunctionDeclarationDefaultWithTernary() {
        assertIntegerWithJavet("function f(x = true ? 42 : 0) { return x; } f();");
    }

    @Test
    public void testFunctionExpressionLength() {
        assertIntegerWithJavet("var f = function(x = 1, y = 2, z) { return z; }; f.length;");
    }

    @Test
    public void testFunctionExpressionMultipleDefaults() {
        assertIntegerWithJavet("var f = function(x = 10, y = 20) { return x + y; }; f();");
    }

    @Test
    public void testFunctionExpressionNamedWithDefault() {
        assertIntegerWithJavet("var f = function foo(x = 42) { return x; }; f();");
    }

    @Test
    void testFunctionLength() {
        assertIntegerWithJavet("function f(x = 1, y = 2) {} f.length;", "function f(a, b = 10, c) {} f.length;",
                "function f(x, y) {} f.length;", "function f(x = 42) {} f.length;",
                "function f(x, y = 10) {} f.length;");
    }

    @Test
    public void testMethodDefaultParameter() {
        assertIntegerWithJavet("""
                var obj = {
                    add(x, y = 10) { return x + y; }
                };
                obj.add(5);""");
    }

    @Test
    public void testMethodDefaultParameterNotUsed() {
        assertIntegerWithJavet("""
                var obj = {
                    add(x, y = 10) { return x + y; }
                };
                obj.add(5, 20);""");
    }

    @Test
    void testMixedDefaultArguments() {
        assertIntegerWithJavet("function f(a, b = 10, c = 20) { return a + b + c; } f(1);",
                "function f(a, b = 10, c = 20) { return a + b + c; } f(1, 2);");
    }

    @Test
    public void testMultipleCallsCounterDefault() {
        assertStringWithJavet("""
                var count = 0;
                function counter() { return ++count; }
                function f(x = counter()) { return x; }
                '' + f() + ',' + f() + ',' + f(99);""");
    }

    @Test
    public void testMultipleCallsSameDefault() {
        assertStringWithJavet("""
                function f(x = 0) { return x; }
                '' + f() + ',' + f(1) + ',' + f() + ',' + f(2);""");
    }
}
