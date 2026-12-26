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
package com.caoccao.qjs4j.core.module;

import com.caoccao.qjs4j.compilation.lexer.JSKeyword;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.vm.VarRef;

import java.util.Set;

/** A JSON, text or bytes module: its default export is what the engine makes of the payload. */
final class SyntheticModule extends ModuleRecord {
    /** The kind of module, as the errors name it. */
    final String kind;
    private final VarRef value;

    SyntheticModule(JSContext context, String specifier, String kind, JSValue value) {
        super(context, specifier);
        this.kind = kind;
        this.value = new VarRef(value);
    }

    @Override
    void collectExportedNames(Set<String> names, Set<ModuleRecord> visited) {
        names.add(JSKeyword.DEFAULT);
    }

    @Override
    VarRef getVariable(String name) {
        return value;
    }

    @Override
    ResolvedBinding resolveExport(String name, Set<ResolvedBinding> resolveSet) {
        return JSKeyword.DEFAULT.equals(name) ? new ResolvedBinding(this, name) : null;
    }
}
