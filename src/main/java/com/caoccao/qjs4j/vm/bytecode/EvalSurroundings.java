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

package com.caoccao.qjs4j.vm.bytecode;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What direct eval code has to know when it is compiled of the code around its call, apart from the bindings it finds
 * by name when it runs. The locals named here are hidden ones, which the eval code captures as a function there would.
 *
 * @param scopeObjects
 *            the objects around the call that names are resolved on, innermost first
 * @param bindingLevels
 *            for a name whose nearest binding is inside a scope object, how many scope objects are around the binding:
 *            only those farther in are asked for the name; a name without a level is bound outside them all, or not at
 *            all
 * @param constantCaptures
 *            the names among the caller's captures that are constants
 * @param functionNameCaptures
 *            the names among the caller's captures that are a sloppy named function expression's own name
 * @param instanceInitializer
 *            the local with the function that {@code super()} calls to add the class's fields and private methods to
 *            the instance, or null when there is none
 */
public record EvalSurroundings(List<ScopeObject> scopeObjects, Map<String, Integer> bindingLevels,
        Set<String> constantCaptures, Set<String> functionNameCaptures, String instanceInitializer) {
    /** Nothing around the call that eval code has to know of. */
    public static final EvalSurroundings NONE = new EvalSurroundings(List.of(), Map.of(), Set.of(), Set.of(), null);

    /** Whether a name is a local that the eval code can capture. */
    public boolean hasLocal(String name) {
        if (name.equals(instanceInitializer)) {
            return true;
        }
        for (ScopeObject object : scopeObjects) {
            if (name.equals(object.binding())) {
                return true;
            }
        }
        return false;
    }

    /** These surroundings with other levels. */
    public EvalSurroundings withBindingLevels(Map<String, Integer> levels) {
        return new EvalSurroundings(scopeObjects, levels, constantCaptures, functionNameCaptures, instanceInitializer);
    }
}
