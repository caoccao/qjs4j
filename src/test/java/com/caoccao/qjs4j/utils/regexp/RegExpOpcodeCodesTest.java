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

package com.caoccao.qjs4j.utils.regexp;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The RegExp matcher switches on {@link RegExpOpcodeCodes}, so each constant must be the code of the opcode it is named
 * after.
 */
public class RegExpOpcodeCodesTest {
    @Test
    public void testEachCodeIsItsOpcodes() throws IllegalAccessException {
        List<Field> fields = Arrays.stream(RegExpOpcodeCodes.class.getDeclaredFields())
                .filter(field -> Modifier.isStatic(field.getModifiers()) && field.getType() == int.class).toList();
        assertThat(fields).hasSizeGreaterThan(40);
        for (Field field : fields) {
            assertThat(field.getInt(null)).as(field.getName())
                    .isEqualTo(RegExpOpcode.valueOf(field.getName()).getCode());
        }
    }
}
