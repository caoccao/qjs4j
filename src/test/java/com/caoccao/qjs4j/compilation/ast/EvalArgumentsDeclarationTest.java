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

/**
 * Test cases for EvalDeclarationInstantiation checks and generator initial execution.
 * <p>
 * An eval in the parameter list of a function whose parameter list is not simple may not declare {@code var arguments}:
 * the parameters' environment already binds the name (Test262 language/eval-code/direct/*-declare-arguments.js). In the
 * body, the eval's var is a new binding of the body's variable environment.
 * <p>
 * Generator functions must evaluate parameter defaults during the function call (up to INITIAL_YIELD), not deferred to
 * .next().
 */
public class EvalArgumentsDeclarationTest extends BaseJavetTest {
    @Test
    public void testAsyncGeneratorDefaultParameterEvaluatedDuringCall() {
        // Async generator: default parameter side-effects happen during function call
        assertIntegerWithJavet("""
                var x = 0;
                async function* g(p = (x = 42)) { yield p; }
                g();
                x""");
    }

    @Test
    public void testEvalVarArgumentsInBodyIsABindingOfTheBody() {
        // The eval in the body declares a var of the body, which starts undefined; with a simple parameter list the
        // body's variable environment is the parameters', where the arguments object already is.
        assertStringWithJavet("""
                (function(p = 1) { eval('var arguments'); return typeof arguments; })()""", """
                (function(a, b = a) { eval('var arguments'); return typeof arguments; })(1)""", """
                (function({x}) { eval('var arguments'); return typeof arguments; })({x: 1})""", """
                (function(...rest) { eval('var arguments'); return typeof arguments; })()""", """
                (function f(p = 1) { eval('var arguments'); return typeof arguments; })()""", """
                (function*(p = 1) { eval('var arguments'); yield typeof arguments; })().next().value""", """
                (function(a = 1, b = 2) { eval('var arguments = 3'); return String(arguments); })()""", """
                (function(a) { eval('var arguments'); return typeof arguments; })(1)""", """
                ((p = 1) => { eval('var arguments'); return typeof arguments; })()""");
    }

    @Test
    public void testEvalVarArgumentsInParameterListThrows() {
        assertErrorWithJavet("(function(p = eval('var arguments')) {})()",
                "(function*(p = eval('var arguments')) {})()", "(function(a, b = eval('var arguments = 1')) {})(1)");
    }

    @Test
    public void testGeneratorDefaultParameterEvaluatedDuringCall() {
        // Default parameter side-effects should happen during the function call, not during .next()
        assertIntegerWithJavet("""
                var x = 0;
                function* g(p = (x = 42)) { yield p; }
                g();
                x""");
    }

    @Test
    public void testGeneratorDefaultParameterOverriddenByArgument() {
        // Explicit argument overrides default parameter
        assertIntegerWithJavet("""
                function* g(x = 99) { yield x; }
                g(7).next().value""");
    }

    @Test
    public void testGeneratorDefaultParameterThrowsDuringCall() {
        // If default parameter evaluation throws, error propagates from the function call
        assertBooleanWithJavet("""
                var threw = false;
                try {
                    (function*(x = (() => { throw 1; })()) { yield x; })();
                } catch(e) {
                    threw = true;
                }
                threw""");
    }

    @Test
    public void testGeneratorDefaultParameterValueAvailableInBody() {
        // Default parameter value is available when yielded
        assertIntegerWithJavet("""
                function* g(x = 99) { yield x; }
                g().next().value""");
    }

    @Test
    public void testGeneratorMultipleDefaultParameters() {
        // Multiple default parameters in generator
        assertIntegerWithJavet("""
                function* g(a = 10, b = 20) { yield a + b; }
                g().next().value""");
    }
}
