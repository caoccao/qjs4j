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

import java.util.Collections;
import java.util.List;

/**
 * Represents a block statement.
 */
public final class BlockStatement extends Statement {
    private final List<Statement> body;
    private boolean hasUseStrictDirective;
    private HoistedDeclarations hoistedDeclarations;
    /** Whether the hoisted declarations were given rather than derived from the statements. */
    private final boolean hoistedDeclarationsGiven;

    /**
     * A block, or a function body whose hoisted declarations are derived from its statements on first use.
     */
    public BlockStatement(List<Statement> body, SourceLocation location) {
        this(body, location, null);
    }

    /**
     * A function body.
     *
     * @param body
     *            the statements, which the block keeps a read-only view of: build a new block to change them
     * @param hoistedDeclarations
     *            the declarations the body hoists to the function's variable scope, or null to derive them from the
     *            statements on first use
     */
    public BlockStatement(List<Statement> body, SourceLocation location, HoistedDeclarations hoistedDeclarations) {
        super(location);
        this.body = body == null ? null : Collections.unmodifiableList(body);
        this.hoistedDeclarations = hoistedDeclarations;
        hoistedDeclarationsGiven = hoistedDeclarations != null;
    }

    @Override
    boolean containsSuspension(SyntaxQuery kind) {
        return kind.in(body);
    }

    /**
     * The block's statements, read-only: to change them, build a new block from a changed list.
     */
    public List<Statement> getBody() {
        return body;
    }

    /**
     * The declarations this block hoists to the enclosing function's variable scope as a function body: as the parser
     * recorded them, or derived from the statements and the {@code "use strict"} directive on first use for a block
     * built without them. Derived for a body that is strict only through the code around it, they list the Annex B
     * functions it would hoist in sloppy mode, which the compiler ignores in strict code.
     */
    public HoistedDeclarations getHoistedDeclarations() {
        if (hoistedDeclarations == null) {
            hoistedDeclarations = HoistedDeclarationCollector.collect(body, hasUseStrictDirective);
        }
        return hoistedDeclarations;
    }

    public boolean hasUseStrictDirective() {
        return hasUseStrictDirective;
    }

    /**
     * Record whether the block starts with a {@code "use strict"} directive. Hoisted declarations derived from the
     * statements are derived again, under the new strictness, when they are next asked for.
     */
    public void setHasUseStrictDirective(boolean hasUseStrictDirective) {
        this.hasUseStrictDirective = hasUseStrictDirective;
        if (!hoistedDeclarationsGiven) {
            hoistedDeclarations = null;
        }
    }

}
