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
 * Represents a static initialization block.
 */
public final class StaticBlock extends ClassElement {
    private final List<Statement> body;
    private HoistedDeclarations hoistedDeclarations;

    /**
     * A static block whose hoisted declarations are derived from its statements on first use.
     */
    public StaticBlock(List<Statement> body) {
        this(body, null);
    }

    /**
     * @param body
     *            the statements, which the block keeps a read-only view of: build a new block to change them
     * @param hoistedDeclarations
     *            the declarations the block hoists to its own variable scope, or null to derive them from the
     *            statements on first use
     */
    public StaticBlock(List<Statement> body, HoistedDeclarations hoistedDeclarations) {
        super(body != null
                ? body.stream().filter(statement -> statement != null).map(Statement::getLocation).findFirst()
                        .orElse(SourceLocation.UNKNOWN)
                : SourceLocation.UNKNOWN);
        this.body = body == null ? null : Collections.unmodifiableList(body);
        this.hoistedDeclarations = hoistedDeclarations;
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
     * The {@code var} declarations the block hoists to its own variable scope: as the parser recorded them, or derived
     * from the statements on first use for a block built without them. Class code is strict, so there are no Annex B
     * functions.
     */
    public HoistedDeclarations getHoistedDeclarations() {
        if (hoistedDeclarations == null) {
            hoistedDeclarations = HoistedDeclarationCollector.collect(body, true);
        }
        return hoistedDeclarations;
    }
}
