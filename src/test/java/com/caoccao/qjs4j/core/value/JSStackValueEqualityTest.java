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

package com.caoccao.qjs4j.core.value;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The engine's operand-stack markers compare by value, as the records they were compare: equal markers have equal hash
 * codes.
 */
public class JSStackValueEqualityTest {
    @Test
    public void testCatchOffsetsCompareByOffsetAndKind() {
        JSCatchOffset handler = new JSCatchOffset(12, false);
        assertThat(handler).isEqualTo(new JSCatchOffset(12, false)).hasSameHashCodeAs(new JSCatchOffset(12, false));
        assertThat(handler).isNotEqualTo(new JSCatchOffset(12, true)).isNotEqualTo(new JSCatchOffset(13, false))
                .isNotEqualTo(JSCatchOffset.ITERATOR_CLOSE_MARKER).isNotEqualTo("12");
        assertThat(JSCatchOffset.ITERATOR_CLOSE_MARKER).isEqualTo(new JSCatchOffset(0, false, true))
                .hasSameHashCodeAs(new JSCatchOffset(0, false, true));
    }

    @Test
    public void testInternalValuesCompareByTheirValue() {
        JSInternalValue value = new JSInternalValue("state");
        assertThat(value).isEqualTo(new JSInternalValue("state")).hasSameHashCodeAs(new JSInternalValue("state"));
        assertThat(value).isNotEqualTo(new JSInternalValue("other")).isNotEqualTo("state");
        assertThat(value.toString()).isEqualTo("[Internal: String]");
    }
}
