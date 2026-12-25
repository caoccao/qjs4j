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

package com.caoccao.qjs4j.compilation.compiler;

import com.caoccao.qjs4j.vm.bytecode.ScopeObject;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;

/** The objects around the code being compiled that can have its variables, those of enclosing functions included. */
final class ScopeObjectManager {
    private final Deque<ScopeObject> objects = new ArrayDeque<>();

    /**
     * The objects, innermost first. There are as many as {@link ScopeManager#withLevel} says.
     *
     * @return the objects, to read
     */
    Collection<ScopeObject> getObjects() {
        return objects;
    }

    /** Start with the objects around the code that a function, or eval code, is part of. */
    void inherit(Collection<ScopeObject> outerObjects) {
        objects.addAll(outerObjects);
    }

    void pop() {
        objects.pop();
    }

    void push(ScopeObject object) {
        objects.push(object);
    }
}
