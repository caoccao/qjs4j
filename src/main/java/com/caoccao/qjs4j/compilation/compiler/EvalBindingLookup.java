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

import com.caoccao.qjs4j.vm.bytecode.EvalSurroundings;

import java.util.Map;

/**
 * The bindings around direct eval code, as far as they are known when it is compiled. The hidden locals it uses are
 * captured as from an enclosing function; {@code EvalRunner} finds them by name in the eval's caller. Any other name is
 * looked up when the code runs, and only the number of scope objects around its binding is known.
 */
final class EvalBindingLookup implements CaptureResolver.BindingLookup {
    private final EvalSurroundings surroundings;

    EvalBindingLookup(EvalSurroundings surroundings) {
        this.surroundings = surroundings;
    }

    @Override
    public void collectBindingLevels(Map<String, Integer> levels) {
        surroundings.bindingLevels().forEach(levels::putIfAbsent);
    }

    @Override
    public CaptureResolver.CaptureSource findBinding(String name) {
        // The slot depends on the caller.
        return surroundings.hasLocal(name)
                ? new CaptureResolver.CaptureSource(CaptureResolver.CaptureSourceType.LOCAL, -1, false, false, false)
                : null;
    }

    @Override
    public int findBindingWithLevel(String name) {
        return surroundings.bindingLevels().getOrDefault(name, -1);
    }
}
