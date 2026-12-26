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
package com.caoccao.qjs4j.compilation.compiler;

import java.util.Map;
import java.util.Set;

/**
 * The imports of a module, which its code captures as a function captures the variables around it. The variables belong
 * to the modules they come from, and linking gives them to the module's function. An importing module cannot assign to
 * them.
 */
final class ImportBindingLookup implements CaptureResolver.BindingLookup {
    private final Set<String> names;

    ImportBindingLookup(Set<String> names) {
        this.names = names;
    }

    @Override
    public void collectBindingLevels(Map<String, Integer> levels) {
        // No scope object can be around a module.
    }

    @Override
    public CaptureResolver.CaptureSource findBinding(String name) {
        // Linking finds the variable by its name.
        return names.contains(name)
                ? new CaptureResolver.CaptureSource(CaptureResolver.CaptureSourceType.LOCAL, -1, true, false, true)
                : null;
    }

    @Override
    public int findBindingWithLevel(String name) {
        return names.contains(name) ? 0 : -1;
    }
}
