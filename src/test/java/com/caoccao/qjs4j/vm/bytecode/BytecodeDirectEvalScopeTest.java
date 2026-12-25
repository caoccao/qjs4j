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

package com.caoccao.qjs4j.vm.bytecode;

import com.caoccao.qjs4j.BaseTest;
import org.junit.jupiter.api.Test;

import java.util.BitSet;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What a direct eval sees of a function's locals is recorded by the compiler per call, and per function for the code
 * creating it; code with no such record exposes every local, none of them constant.
 */
public class BytecodeDirectEvalScopeTest extends BaseTest {
    @Test
    public void testRecordedScopesAndTheFallback() {
        BitSet constantLocalIndexes = new BitSet();
        constantLocalIndexes.set(2);
        BitSet lexicalLocalIndexes = new BitSet();
        lexicalLocalIndexes.set(2);
        BitSet outerLocalIndexes = new BitSet();
        outerLocalIndexes.set(0);
        DirectEvalScope recorded = new DirectEvalScope(new int[]{0, 2}, constantLocalIndexes, lexicalLocalIndexes,
                outerLocalIndexes, null, true, EvalSurroundings.NONE);
        assertThat(new BytecodeMetadata(3, null).hasDirectEvalScopes()).isFalse();
        BytecodeMetadata metadata = new BytecodeMetadata(3, null, new int[0], null, Map.of(4, recorded));
        assertThat(metadata.hasDirectEvalScopes()).isTrue();
        DirectEvalScope fallback = metadata.getDirectEvalScope(0);
        assertThat(fallback.getLocalIndexes()).containsExactly(0, 1, 2);
        assertThat(fallback.isConstant(2)).isFalse();
        assertThat(fallback.isLexical(2)).isFalse();
        assertThat(fallback.isOuter(0)).isFalse();
        assertThat(fallback.isInParameterList()).isFalse();
        assertThat(metadata.getDirectEvalScope(7)).isSameAs(fallback);

        assertThat(metadata.getDirectEvalScope(4)).isSameAs(recorded);
        assertThat(recorded.getLocalIndexes()).containsExactly(0, 2);
        assertThat(recorded.isConstant(0)).isFalse();
        assertThat(recorded.isConstant(2)).isTrue();
        assertThat(recorded.isLexical(0)).isFalse();
        assertThat(recorded.isLexical(2)).isTrue();
        assertThat(recorded.isOuter(0)).isTrue();
        assertThat(recorded.isOuter(2)).isFalse();
        assertThat(recorded.isInParameterList()).isTrue();
        assertThat(metadata.getDirectEvalScope(5)).isSameAs(fallback);

        assertThat(DirectEvalScope.NONE.getLocalIndexes()).isEmpty();
    }
}
