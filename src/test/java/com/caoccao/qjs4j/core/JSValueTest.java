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

package com.caoccao.qjs4j.core;

import com.caoccao.qjs4j.BaseTest;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;

import static org.assertj.core.api.Assertions.assertThat;

public class JSValueTest extends BaseTest {
    @Test
    public void testPrimitivesOfOtherValues() {
        for (String source : new String[]{"undefined", "null", "({ valueOf() { return 1; } })", "[1]", "x => x"}) {
            JSValue value = context.eval(source);
            assertThat(value.asBigIntWithDownCast()).as(source).isEmpty();
            assertThat(value.asBooleanWithDownCast()).as(source).isEmpty();
            assertThat(value.asNumberWithDownCast()).as(source).isEmpty();
            assertThat(value.asStringWithDownCast()).as(source).isEmpty();
            assertThat(value.asSymbolWithDownCast()).as(source).isEmpty();
        }
        assertThat(context.eval("'1'").asNumberWithDownCast()).isEmpty();
        assertThat(context.eval("Object('1')").asNumberWithDownCast()).isEmpty();
        assertThat(context.eval("1").asStringWithDownCast()).isEmpty();
        assertThat(context.eval("Object(1)").asBigIntWithDownCast()).isEmpty();
    }

    @Test
    public void testPrimitivesOfWrapperObjects() {
        for (String source : new String[]{"12n", "Object(12n)"}) {
            assertThat(context.eval(source).asBigIntWithDownCast().orElseThrow().value()).as(source)
                    .isEqualTo(BigInteger.valueOf(12));
        }
        for (String source : new String[]{"true", "new Boolean(true)"}) {
            assertThat(context.eval(source).asBooleanWithDownCast().orElseThrow().value()).as(source).isTrue();
        }
        for (String source : new String[]{"1.5", "new Number(1.5)"}) {
            assertThat(context.eval(source).asNumberWithDownCast().orElseThrow().value()).as(source).isEqualTo(1.5);
        }
        for (String source : new String[]{"'abc'", "new String('abc')"}) {
            assertThat(context.eval(source).asStringWithDownCast().orElseThrow().value()).as(source).isEqualTo("abc");
        }
        for (String source : new String[]{"Symbol('abc')", "Object(Symbol('abc'))"}) {
            assertThat(context.eval(source).asSymbolWithDownCast().orElseThrow().getDescription()).as(source)
                    .isEqualTo("abc");
        }
    }
}
