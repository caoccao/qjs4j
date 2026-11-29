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

package com.caoccao.qjs4j.compilation.parser;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/**
 * A template literal's substitution is parsed on its own but belongs to the enclosing function: the function's
 * {@code arguments} binding is the one a substitution reads, through any arrow functions, and the early errors of a
 * class field initializer or static block apply inside it. Compared with V8.
 */
public class TemplateSubstitutionScopeTest extends BaseJavetTest {
    @Test
    public void testArgumentsInAClassElementSubstitution() {
        assertStringWithJavet("""
                var errors = [];
                for (var source of [
                  'class A { x = `${arguments}`; }',
                  'class A { static { `${arguments}`; } }',
                  'class A { x = () => `${arguments}`; }'
                ]) {
                  try { eval(source); errors.push('no error'); } catch (e) { errors.push(e.name + ': ' + e.message); }
                }
                class B { x = `${function () { return arguments.length; }(1, 2)}`; }
                errors.push(new B().x);
                errors.join(' | ')""");
    }

    @Test
    public void testArgumentsInASubstitution() {
        assertStringWithJavet(
                """
                        function arrow(a) { return () => `${arguments[0]}`; }
                        function direct() { return `${arguments[0]}`; }
                        function nested(a) { return () => `x${`y${arguments[0]}`}`; }
                        function arrowInSubstitution(a) { return () => `${(() => arguments[1])()}`; }
                        function ownFunction(a) { return `${function () { return arguments.length; }(1, 2, 3)}:${arguments.length}`; }
                        function evaluated(a) { return () => `${eval('arguments[0]')}`; }
                        [arrow(42)(), direct(43), nested(44)(), arrowInSubstitution(1, 45)(), ownFunction(7), evaluated(46)()].join()""");
    }
}
