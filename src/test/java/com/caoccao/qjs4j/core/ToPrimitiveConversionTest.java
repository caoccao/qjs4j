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

package com.caoccao.qjs4j.core;

import com.caoccao.qjs4j.BaseJavetTest;
import org.junit.jupiter.api.Test;

/**
 * ToPrimitive and OrdinaryToPrimitive: a conversion method is any callable, a callable proxy included, and a failed
 * conversion is reported in V8's words.
 */
public class ToPrimitiveConversionTest extends BaseJavetTest {
    @Test
    public void testACallableProxyIsAConversionMethod() {
        assertStringWithJavet("""
                var p = new Proxy(function () { return 42; }, {});
                [+({ valueOf: p }), `${{ toString: new Proxy(function () { return 's'; }, {}) }}`,
                 ({ [Symbol.toPrimitive]: p }) == 42,
                 Date.prototype[Symbol.toPrimitive].call({ valueOf: p }, 'number')].join()""");
    }

    @Test
    public void testAFailedConversionReportsV8Messages() {
        assertErrorWithJavet("+({ [Symbol.toPrimitive]: 5 })", "+({ [Symbol.toPrimitive]() { return {}; } })",
                "+({ valueOf() { return {}; }, toString() { return {}; } })", "`${Object.create(null)}`",
                "Date.prototype[Symbol.toPrimitive].call(Object.create(null), 'string')");
        assertStringWithJavet("String(+({ [Symbol.toPrimitive]: null, valueOf() { return 3; } }))");
    }
}
