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

package com.caoccao.qjs4j.core.global;

import com.caoccao.qjs4j.core.JSNumber;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

public class GlobalLexicalScopeTest {
    @Test
    public void testRegisteringAConstPreservesTheExistingCellAndValue() {
        GlobalLexicalScope scope = new GlobalLexicalScope();
        scope.writeBinding("seeded", JSNumber.of(1));
        GlobalLexicalScope.Binding binding = scope.getBinding("seeded");
        scope.declareScriptGlobals(Set.of("seeded"), Set.of("seeded"), Set.of());
        assertThat(scope.getBinding("seeded")).isSameAs(binding);
        assertThat(binding.assign(JSNumber.of(2))).isFalse();
        assertThat(binding.getInitializedValue()).isEqualTo(JSNumber.of(1));
    }
}
