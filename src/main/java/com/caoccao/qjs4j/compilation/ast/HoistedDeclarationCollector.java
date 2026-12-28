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
 * Builds each variable scope's {@link HoistedDeclarations}.
 * <p>
 * The parser drives it while it reads the statements, so nothing walks them again to find their declarations;
 * {@link #collect(List, boolean)} drives it in the same order over statements built without the parser, so both arrive
 * at the same declarations.
 * <p>
 * A variable scope is a function body, an arrow function's block body, a class static block or a program. Its
 * {@code var} declarators are appended in source order as they are read, so the declarators of any block are the ones
 * appended between its opening and closing brace: the early errors that compare a block's lexical names with the
 * {@code var} names inside it read that range instead of descending into the block.
 * <p>
 * Annex B block-level function candidates are decided as their enclosing constructs close. A candidate's name gets a
 * {@code var} binding as long as replacing the candidate by {@code var F} would not clash with a lexical declaration:
 * each enclosing block or {@code switch} drops the candidates nested deeper in it whose name it declares with
 * {@code let}, {@code const}, {@code using}, {@code class} or an async or generator function, a lexical loop head or
 * destructuring {@code catch} parameter drops those inside it that it binds, and the scope's top-level lexical
 * declarations apply the last test. An enclosing plain function clashes too, but it is a candidate of the same name
 * itself and is dropped whenever the deeper one is, so the names that get a binding do not depend on it; which
 * declarations assign that binding is the compiler's decision. The names a construct declares are only read when a
 * candidate is inside it, so code without block-level functions pays for none of this, and a strict scope records no
 * candidates at all.
 */
public final class HoistedDeclarationCollector {
    private VarScope scope;

    private void collectLoopBody(Statement body, ASTNode head) {
        int mark = mark();
        collectStatement(body);
        exitLoop(mark, head);
    }

    private void collectStatement(Statement statement) {
        if (statement instanceof VariableDeclaration declaration) {
            declareVariables(declaration);
        } else if (statement instanceof BlockStatement block) {
            int mark = enterBlock();
            collectStatementList(block.getBody());
            exitBlock(mark, block.getBody());
        } else if (statement instanceof IfStatement conditional) {
            collectStatement(conditional.getConsequent());
            declareBranch(conditional.getConsequent());
            collectStatement(conditional.getAlternate());
            declareBranch(conditional.getAlternate());
        } else if (statement instanceof ForLoop loop) {
            if (loop.getHead() instanceof VariableDeclaration declaration) {
                declareVariables(declaration);
            }
            collectLoopBody(loop.getBody(), loop.getHead());
        } else if (statement instanceof WhileLoop loop) {
            collectLoopBody(loop.getBody(), null);
        } else if (statement instanceof LabeledStatement labeled) {
            collectStatement(labeled.getBody());
        } else if (statement instanceof SwitchStatement selection) {
            int mark = enterSwitch();
            for (SwitchStatement.SwitchCase switchCase : selection.getCases()) {
                collectStatementList(switchCase.getConsequent());
            }
            exitSwitch(mark, selection.getCases());
        } else if (statement instanceof TryStatement guarded) {
            collectStatement(guarded.getBlock());
            TryStatement.CatchClause handler = guarded.getHandler();
            if (handler != null) {
                int mark = mark();
                collectStatement(handler.getBody());
                exitCatch(mark, handler.getParameter());
            }
            collectStatement(guarded.getFinalizer());
        } else if (statement instanceof WithStatement with) {
            collectStatement(with.getBody());
        }
    }

    private void collectStatementList(List<Statement> statements) {
        if (statements != null) {
            for (Statement statement : statements) {
                collectStatement(statement);
                declareListItem(statement);
            }
        }
    }

    /**
     * Record an {@code if} branch once it has been read. A function declared as the whole branch is nested one level
     * deeper, as if the branch were a block.
     *
     * @param branch
     *            the branch, or null
     */
    public void declareBranch(Statement branch) {
        if (branch instanceof FunctionDeclaration function) {
            declareCandidate(function, scope.depth + 1);
        }
    }

    private void declareCandidate(FunctionDeclaration function, int depth) {
        if (scope.strict || !function.isAnnexBSimpleDeclaration()) {
            return;
        }
        if (scope.candidates == null) {
            scope.candidates = new ArrayList<>();
        }
        scope.candidates.add(new Candidate(function.getId().getName(), depth));
    }

    /**
     * Record a statement of a statement list once it has been read: a block's, a {@code case} clause's or a variable
     * scope's top level. A function declared there, possibly behind labels, is an Annex B candidate unless it sits at
     * the top level, where it is var-scoped already.
     *
     * @param statement
     *            the statement
     */
    public void declareListItem(Statement statement) {
        if (scope.depth > 0 && (statement instanceof FunctionDeclaration || statement instanceof LabeledStatement)) {
            FunctionDeclaration function = statement.unwrapLabeledFunctionDeclaration();
            if (function != null) {
                declareCandidate(function, scope.depth);
            }
        }
    }

    /**
     * Record a {@code var}, {@code let}, {@code const} or {@code using} declaration. Only {@code var} hoists.
     *
     * @param declaration
     *            the declaration
     */
    public void declareVariables(VariableDeclaration declaration) {
        if (declaration.getKind() == VariableKind.VAR) {
            scope.varDeclarators.addAll(declaration.getDeclarations());
        }
    }

    private void dropCandidates(int mark, Set<String> names) {
        List<Candidate> candidates = scope.candidates;
        for (int index = mark; index < candidates.size(); index++) {
            Candidate candidate = candidates.get(index);
            if (names.contains(candidate.name)) {
                candidate.hoisted = false;
            }
        }
    }

    private void dropNestedCandidates(int mark, Set<String> names) {
        if (names != null) {
            List<Candidate> candidates = scope.candidates;
            for (int index = mark; index < candidates.size(); index++) {
                Candidate candidate = candidates.get(index);
                if (candidate.depth > scope.depth && names.contains(candidate.name)) {
                    candidate.hoisted = false;
                }
            }
        }
    }

    /**
     * Open a block.
     *
     * @return the mark to pass to {@link #exitBlock(int, List)}
     */
    public int enterBlock() {
        scope.depth++;
        return mark();
    }

    /**
     * Open a {@code switch} case block.
     *
     * @return the mark to pass to {@link #exitSwitch(int, List)}
     */
    public int enterSwitch() {
        return enterBlock();
    }

    /**
     * Open a function body, arrow block body, class static block or program.
     *
     * @param strict
     *            true when the scope is strict mode code
     */
    public void enterVarScope(boolean strict) {
        scope = new VarScope(scope, strict);
    }

    /**
     * Close a block: the candidates nested deeper in it do not survive the names it declares lexically.
     *
     * @param mark
     *            the mark {@link #enterBlock()} returned
     * @param statements
     *            the block's statements
     */
    public void exitBlock(int mark, List<Statement> statements) {
        if (hasNestedCandidate(mark)) {
            Set<String> names = null;
            for (Statement statement : statements) {
                names = collectLexicallyDeclaredName(statement, names);
            }
            dropNestedCandidates(mark, names);
        }
        scope.depth--;
    }

    /**
     * Close a {@code catch} clause. A destructuring parameter's names are lexical in the clause body; a simple one is
     * exempt (Annex B, VariableStatements in catch blocks).
     *
     * @param mark
     *            the {@link #mark()} before the clause body was read
     * @param parameter
     *            the parameter, or null
     */
    public void exitCatch(int mark, Pattern parameter) {
        if (parameter != null && !(parameter instanceof Identifier) && hasCandidateSince(mark)) {
            dropCandidates(mark, new HashSet<>(parameter.getBoundNames()));
        }
    }

    /**
     * Close a loop body. A {@code let}, {@code const} or {@code using} head is lexical in the body.
     *
     * @param mark
     *            the {@link #mark()} before the body was read
     * @param head
     *            the declaration or target before {@code in}, {@code of} or the first {@code ;}, or null
     */
    public void exitLoop(int mark, ASTNode head) {
        if (head instanceof VariableDeclaration declaration && declaration.getKind() != VariableKind.VAR
                && hasCandidateSince(mark)) {
            Set<String> names = new HashSet<>();
            declaration.collectBoundNames(names);
            dropCandidates(mark, names);
        }
    }

    /**
     * Close a {@code switch} case block: like a block whose statements are those of all its clauses.
     *
     * @param mark
     *            the mark {@link #enterSwitch()} returned
     * @param cases
     *            the clauses
     */
    public void exitSwitch(int mark, List<SwitchStatement.SwitchCase> cases) {
        if (hasNestedCandidate(mark)) {
            Set<String> names = null;
            for (SwitchStatement.SwitchCase switchCase : cases) {
                for (Statement statement : switchCase.getConsequent()) {
                    names = collectLexicallyDeclaredName(statement, names);
                }
            }
            dropNestedCandidates(mark, names);
        }
        scope.depth--;
    }

    /**
     * Close the innermost variable scope. A candidate still alive is dropped when the scope's top level declares its
     * name with {@code let}, {@code const}, {@code using} or {@code class}, wherever in the top level that declaration
     * is.
     *
     * @param statements
     *            the scope's top-level statements
     * @return its hoisted declarations
     */
    public HoistedDeclarations exitVarScope(List<Statement> statements) {
        VarScope closing = scope;
        scope = closing.parent;
        Set<String> annexBFunctionNames = Set.of();
        if (closing.candidates != null) {
            Set<String> lexicalNames = null;
            for (Statement statement : statements) {
                // Top-level functions are var-scoped.
                if (!(statement instanceof FunctionDeclaration)) {
                    lexicalNames = collectLexicallyDeclaredName(statement, lexicalNames);
                }
            }
            Set<String> names = null;
            for (Candidate candidate : closing.candidates) {
                if (candidate.hoisted && (lexicalNames == null || !lexicalNames.contains(candidate.name))) {
                    if (names == null) {
                        names = new LinkedHashSet<>();
                    }
                    names.add(candidate.name);
                }
            }
            if (names != null) {
                annexBFunctionNames = names;
            }
        }
        if (closing.varDeclarators.isEmpty() && annexBFunctionNames.isEmpty()) {
            return HoistedDeclarations.EMPTY;
        }
        return new HoistedDeclarations(closing.varDeclarators, annexBFunctionNames);
    }

    private boolean hasCandidateSince(int mark) {
        return scope.candidates != null && scope.candidates.size() > mark;
    }

    private boolean hasNestedCandidate(int mark) {
        List<Candidate> candidates = scope.candidates;
        if (candidates != null) {
            for (int index = mark; index < candidates.size(); index++) {
                Candidate candidate = candidates.get(index);
                if (candidate.hoisted && candidate.depth > scope.depth) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * The position to pass to the {@code exit} method of a construct opened here.
     *
     * @return the number of candidates recorded so far in the scope
     */
    public int mark() {
        return scope.candidates == null ? 0 : scope.candidates.size();
    }

    /**
     * The number of {@code var} declarators recorded so far in the innermost scope: those recorded while a construct
     * was read are the ones from the count before it to the count after it.
     *
     * @return the count
     */
    public int varCount() {
        return scope.varDeclarators.size();
    }

    /**
     * A {@code var} declarator recorded in the innermost scope.
     *
     * @param index
     *            its position in source order, below {@link #varCount()}
     * @return the declarator
     */
    public VariableDeclarator varDeclarator(int index) {
        return scope.varDeclarators.get(index);
    }

    /**
     * Derive the declarations of a variable scope from its top-level statements, as the parser would have recorded them
     * while reading the statements.
     *
     * @param statements
     *            the scope's top-level statements; null declares nothing
     * @param strict
     *            true for strict mode code, which has no Annex B block-level functions
     * @return the declarations
     */
    public static HoistedDeclarations collect(List<Statement> statements, boolean strict) {
        HoistedDeclarationCollector collector = new HoistedDeclarationCollector();
        collector.enterVarScope(strict);
        collector.collectStatementList(statements);
        return collector.exitVarScope(statements);
    }

    /**
     * Add the names a statement of a statement list declares lexically there that can stop a candidate: those it
     * declares with {@code let}, {@code const}, {@code using} or {@code class}, or as an async or generator function. A
     * plain function, which cannot be labelled otherwise, is a candidate itself.
     *
     * @return the names so far, or null while there are none
     */
    private static Set<String> collectLexicallyDeclaredName(Statement statement, Set<String> names) {
        String name;
        if (statement instanceof VariableDeclaration declaration) {
            if (declaration.getKind() == VariableKind.VAR) {
                return names;
            }
            if (names == null) {
                names = new HashSet<>();
            }
            declaration.collectBoundNames(names);
            return names;
        } else if (statement instanceof ClassDeclaration declaration) {
            name = declaration.getId().getName();
        } else if (statement instanceof FunctionDeclaration function && !function.isAnnexBSimpleDeclaration()) {
            name = function.getId().getName();
        } else {
            return names;
        }
        if (names == null) {
            names = new HashSet<>();
        }
        names.add(name);
        return names;
    }

    private static final class Candidate {
        /** The block nesting it was declared at: equal to a closing block's for a function directly in that block. */
        private final int depth;
        private boolean hoisted;
        private final String name;

        private Candidate(String name, int depth) {
            this.name = name;
            this.depth = depth;
            hoisted = true;
        }
    }

    private static final class VarScope {
        private List<Candidate> candidates;
        /** Blocks and case blocks open in the scope. */
        private int depth;
        private final VarScope parent;
        private final boolean strict;
        private final List<VariableDeclarator> varDeclarators = new ArrayList<>();

        private VarScope(VarScope parent, boolean strict) {
            this.parent = parent;
            this.strict = strict;
        }
    }
}
