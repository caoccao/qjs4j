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

package com.caoccao.qjs4j.utils.jvm;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Checks the members that generated code uses. A misspelled one would only fail when its instruction runs. */
public final class JvmMembers {
    private JvmMembers() {
    }

    /**
     * Check that the members in the static fields of a compiler exist, and that its classes can use them.
     *
     * @return the names of the fields
     */
    public static List<String> assertMembers(Class<?> compiler) throws ReflectiveOperationException {
        List<String> checked = new ArrayList<>();
        for (Field field : compiler.getDeclaredFields()) {
            if (field.getType() != JvmClass.Member.class) {
                continue;
            }
            field.setAccessible(true);
            JvmClass.Member member = (JvmClass.Member) field.get(null);
            Class<?> type;
            int modifiers;
            if (member.isConstructor()) {
                Constructor<?> constructor = member.owner().getDeclaredConstructor(member.parameters());
                type = void.class;
                modifiers = constructor.getModifiers();
            } else if (member.parameters() == null) {
                Field target = member.owner().getDeclaredField(member.name());
                type = target.getType();
                modifiers = target.getModifiers();
            } else {
                Method target = member.owner().getDeclaredMethod(member.name(), member.parameters());
                type = target.getReturnType();
                modifiers = target.getModifiers();
            }
            assertThat(type).as(field.getName()).isEqualTo(member.type());
            assertThat(Modifier.isStatic(modifiers)).as(field.getName()).isEqualTo(member.isStatic());
            assertThat(Modifier.isPrivate(modifiers)).as(field.getName()).isFalse();
            assertThat(member.owner().getPackage() == compiler.getPackage()
                    || Modifier.isPublic(member.owner().getModifiers()) && Modifier.isPublic(modifiers))
                    .as(field.getName()).isTrue();
            checked.add(field.getName());
        }
        return checked;
    }
}
