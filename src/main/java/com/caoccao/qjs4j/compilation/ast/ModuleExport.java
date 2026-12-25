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

package com.caoccao.qjs4j.compilation.ast;

import java.util.List;

/**
 * An {@code export} that has what it exports with it: a declaration, or a value for the default export.
 *
 * @param kind
 *            what is exported
 * @param defaultExport
 *            whether it is the default export
 * @param names
 *            the names it declares; empty for a value and for an anonymous function
 * @param offset
 *            the offset of the keyword {@code export}
 * @param start
 *            the offset of the declaration or value
 * @param end
 *            the offset just past the declaration or value. That of variables includes a semicolon.
 * @param nameOffset
 *            the offset at which an anonymous function would have its name, or -1
 */
public record ModuleExport(Kind kind, boolean defaultExport, List<String> names, int offset, int start, int end,
        int nameOffset) {
    public enum Kind {
        /** A class with a name. One without a name is a value. */
        CLASS,
        FUNCTION,
        VALUE,
        VARIABLES
    }
}
