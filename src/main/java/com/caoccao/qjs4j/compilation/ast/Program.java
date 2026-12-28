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

package com.caoccao.qjs4j.compilation.ast;

import java.util.*;

/**
 * Represents a complete program (script or module).
 */
public final class Program extends ASTNode {
    private final List<Statement> body;
    private final int[] directEvalCallOffsets;
    private GlobalDeclarations globalDeclarations;
    private HoistedDeclarations hoistedDeclarations;
    private final boolean isModule;
    private final ModuleEntries moduleEntries;
    private final boolean strict;

    /**
     * A program whose direct eval calls are unknown, so every function in it may contain one, and whose hoisted
     * declarations are derived from its statements on first use.
     */
    public Program(List<Statement> body, boolean isModule, boolean strict, SourceLocation location) {
        this(body, isModule, strict, location, null, null);
    }

    /**
     * A program whose hoisted declarations are derived from its statements on first use.
     *
     * @param directEvalCallOffsets
     *            the sorted offsets of the program's direct eval calls, or null when they are unknown
     */
    public Program(List<Statement> body, boolean isModule, boolean strict, SourceLocation location,
            int[] directEvalCallOffsets) {
        this(body, isModule, strict, location, directEvalCallOffsets, null);
    }

    /**
     * @param body
     *            the statements, which the program keeps a read-only view of: build a new program to change them
     * @param strict
     *            whether the program is strict mode code; a module always is
     * @param directEvalCallOffsets
     *            the sorted offsets of the program's direct eval calls, or null when they are unknown
     * @param hoistedDeclarations
     *            the declarations the program hoists to its variable scope, or null to derive them from the statements
     *            on first use
     */
    public Program(List<Statement> body, boolean isModule, boolean strict, SourceLocation location,
            int[] directEvalCallOffsets, HoistedDeclarations hoistedDeclarations) {
        this(body, isModule, strict, location, directEvalCallOffsets, hoistedDeclarations, ModuleEntries.NONE);
    }

    /**
     * @param moduleEntries
     *            what a module imports and exports
     * @see #Program(List, boolean, boolean, SourceLocation, int[], HoistedDeclarations)
     */
    public Program(List<Statement> body, boolean isModule, boolean strict, SourceLocation location,
            int[] directEvalCallOffsets, HoistedDeclarations hoistedDeclarations, ModuleEntries moduleEntries) {
        super(location);
        this.moduleEntries = moduleEntries;
        this.body = body == null ? null : Collections.unmodifiableList(body);
        this.isModule = isModule;
        this.strict = strict || isModule;
        this.globalDeclarations = null;
        this.directEvalCallOffsets = directEvalCallOffsets;
        this.hoistedDeclarations = hoistedDeclarations;
    }

    @Override
    boolean containsSuspension(SyntaxQuery kind) {
        return kind.in(body);
    }

    /**
     * The program's statements, read-only: to change them, build a new program from a changed list.
     */
    public List<Statement> getBody() {
        return body;
    }

    /**
     * The sorted source offsets of the program's direct eval calls — calls, not optional, whose callee is the
     * identifier {@code eval} — as the parser found them, each at its name, or at its opening parenthesis when the name
     * is in parentheses, including those inside template substitutions; null when the program was not built by the
     * parser and they are unknown.
     */
    public int[] getDirectEvalCallOffsets() {
        return directEvalCallOffsets;
    }

    public GlobalDeclarations getGlobalDeclarations() {
        if (globalDeclarations == null) {
            Set<String> lexicalDeclarations = new HashSet<>();
            Set<String> constDeclarations = new HashSet<>();
            Set<String> functionDeclarations = new LinkedHashSet<>();
            List<Statement> statements = body == null ? List.of() : body;
            // The top-level function declarations, possibly labelled, from last to first.
            List<Statement> functionStatements = new ArrayList<>();

            for (int statementIndex = statements.size() - 1; statementIndex >= 0; statementIndex--) {
                Statement statement = statements.get(statementIndex);
                if (statement instanceof VariableDeclaration variableDeclaration) {
                    if (variableDeclaration.getKind() != VariableKind.VAR) {
                        boolean isConstDeclaration = variableDeclaration.getKind() == VariableKind.CONST;
                        for (VariableDeclarator variableDeclarator : variableDeclaration.getDeclarations()) {
                            List<String> boundNames = variableDeclarator.getId().getBoundNames();
                            lexicalDeclarations.addAll(boundNames);
                            if (isConstDeclaration) {
                                constDeclarations.addAll(boundNames);
                            }
                        }
                    }
                } else if (statement instanceof ClassDeclaration classDeclaration) {
                    if (classDeclaration.getId() != null) {
                        lexicalDeclarations.add(classDeclaration.getId().getName());
                    }
                } else if (statement instanceof FunctionDeclaration || statement instanceof LabeledStatement) {
                    FunctionDeclaration functionDeclaration = statement.unwrapLabeledFunctionDeclaration();
                    if (functionDeclaration != null && functionDeclaration.getId() != null) {
                        functionDeclarations.add(functionDeclaration.getId().getName());
                        functionStatements.add(statement);
                    }
                }
            }

            // The var-scoped names in the order their bindings are created in, V8's: the var and function
            // declarations in source order, then the Annex B functions no other declaration names.
            Set<String> varDeclarations = new LinkedHashSet<>();
            HoistedDeclarations declarations = getHoistedDeclarations();
            List<VariableDeclarator> varDeclarators = declarations.varDeclarators();
            int varIndex = 0;
            for (int functionIndex = functionStatements.size() - 1; functionIndex >= 0; functionIndex--) {
                Statement statement = functionStatements.get(functionIndex);
                int offset = offsetOf(statement);
                while (varIndex < varDeclarators.size() && offsetOf(varDeclarators.get(varIndex)) < offset) {
                    varDeclarators.get(varIndex++).collectBoundNames(varDeclarations);
                }
                varDeclarations.add(statement.unwrapLabeledFunctionDeclaration().getId().getName());
            }
            while (varIndex < varDeclarators.size()) {
                varDeclarators.get(varIndex++).collectBoundNames(varDeclarations);
            }
            Set<String> annexBFunctionDeclarations = new LinkedHashSet<>();
            if (!strict) {
                for (String name : declarations.annexBFunctionNames()) {
                    if (varDeclarations.add(name)) {
                        annexBFunctionDeclarations.add(name);
                    }
                }
            }

            globalDeclarations = new GlobalDeclarations(readOnly(varDeclarations), readOnly(lexicalDeclarations),
                    readOnly(constDeclarations), readOnly(functionDeclarations), readOnly(annexBFunctionDeclarations));
        }
        return globalDeclarations;
    }

    /**
     * The declarations the program hoists to its variable scope: as the parser recorded them, or derived from the
     * statements on first use for a program built without one.
     */
    public HoistedDeclarations getHoistedDeclarations() {
        if (hoistedDeclarations == null) {
            hoistedDeclarations = HoistedDeclarationCollector.collect(body, strict);
        }
        return hoistedDeclarations;
    }

    /** What a module imports and exports; nothing for a script. */
    public ModuleEntries getModuleEntries() {
        return moduleEntries;
    }

    public boolean isModule() {
        return isModule;
    }

    public boolean isStrict() {
        return strict;
    }

    private static int offsetOf(ASTNode node) {
        SourceLocation location = node.getLocation();
        return location == null ? 0 : location.offset();
    }

    /** A read-only set in the same order, without the sets behind it when there are no names. */
    private static Set<String> readOnly(Set<String> names) {
        return names.isEmpty() ? Set.of() : Collections.unmodifiableSet(names);
    }

    /**
     * The names a script, or eval code, declares at its top level.
     *
     * @param varDeclarations
     *            the names of its var-scoped declarations, in the order their bindings are created in: its {@code var}
     *            and function declarations, then its Annex B block-level functions
     * @param lexicalDeclarations
     *            the names of its top-level {@code let}, {@code const}, {@code using} and {@code class} declarations
     * @param constDeclarations
     *            the {@code const} ones among them
     * @param functionDeclarations
     *            the names of its top-level function declarations
     * @param annexBFunctionDeclarations
     *            the names in {@code varDeclarations} that only Annex B block-level functions declare, which eval code
     *            skips rather than rejects when a binding of the caller's stands in their way
     */
    public record GlobalDeclarations(Set<String> varDeclarations, Set<String> lexicalDeclarations,
            Set<String> constDeclarations, Set<String> functionDeclarations, Set<String> annexBFunctionDeclarations) {
        /** Names declared without Annex B block-level functions. */
        public GlobalDeclarations(Set<String> varDeclarations, Set<String> lexicalDeclarations,
                Set<String> constDeclarations, Set<String> functionDeclarations) {
            this(varDeclarations, lexicalDeclarations, constDeclarations, functionDeclarations, Set.of());
        }
    }

}
