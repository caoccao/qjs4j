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

import com.caoccao.qjs4j.BaseTest;
import org.junit.jupiter.api.Test;

class ParserIssue15Test extends BaseTest {
    @Test
    void functionExpressionsAcceptContextualKeywordNames() {
        assertEvalNumber("(function from(e) { return e; })(1)", 1);
        assertEvalNumber("(function of() { return 2; })()", 2);
        assertEvalNumber("(function as() { return 3; })()", 3);
        assertEvalNumber("(function async() { return 4; })()", 4);
    }

    @Test
    void inOperatorIsAllowedInsideForHeadNestedFunctionsAndClasses() {
        assertEvalJavaValue("""
                var f;
                for (f = function () { return 'a' in {a: 1}; }; ;) break;
                f();
                """, true);
        assertEvalJavaValue("""
                for (!function () { 'a' in {a: 1}; }(); false;);
                true;
                """, true);
        assertEvalJavaValue("""
                for (var g = function (p = 'a' in {a: 1}) {}; ;) break;
                true;
                """, true);
        assertEvalJavaValue("""
                for (var C = class { x = 'a' in {a: 1}; }; ;) break;
                true;
                """, true);
        assertEvalJavaValue("""
                for (var C = class { static { 'a' in {a: 1}; } }; ;) break;
                true;
                """, true);
        assertEvalJavaValue("""
                for (var f = function () {}; f in {f: 1}; ) break;
                true;
                """, true);
        assertEvalJavaValue("""
                for (var f = x => x in {a: 1}) { break; }
                true;
                """, true);
        assertEvalThrows("for (var f = x => x in {}; false;) {}", "Unexpected token ';'");
    }

    @Test
    void nonDecimalNumbersLargerThanLongMaxValueRemainNumbers() {
        double twoToThe63 = Math.scalb(1.0, 63);
        assertEvalNumber("""
                0x8000000000000000
                """, twoToThe63);
        assertEvalNumber("""
                0b1000000000000000000000000000000000000000000000000000000000000000
                """, twoToThe63);
        assertEvalNumber("""
                0o1000000000000000000000
                """, twoToThe63);
    }
}
