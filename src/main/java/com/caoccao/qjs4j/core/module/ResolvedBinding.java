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
package com.caoccao.qjs4j.core.module;

import com.caoccao.qjs4j.vm.VarRef;

/**
 * What a name that a module exports is: a variable, or the namespace of a module (ES2024 ResolvedBinding Record).
 *
 * @param module
 *            the module that has the variable
 * @param variable
 *            the name of the variable, or {@link #NAMESPACE} or {@link #DEFERRED_NAMESPACE}
 */
record ResolvedBinding(ModuleRecord module, String variable) {
    static final ResolvedBinding AMBIGUOUS = new ResolvedBinding(null, "");
    /** The namespace of the module that evaluates it when it is first used. No variable has such a name. */
    static final String DEFERRED_NAMESPACE = "*deferred namespace*";
    /** The namespace of the module. */
    static final String NAMESPACE = "*namespace*";

    VarRef getVariable() {
        return switch (variable) {
            case DEFERRED_NAMESPACE -> new VarRef(module.getDeferredNamespace());
            case NAMESPACE -> new VarRef(module.getNamespace());
            default -> module.getVariable(variable);
        };
    }
}
