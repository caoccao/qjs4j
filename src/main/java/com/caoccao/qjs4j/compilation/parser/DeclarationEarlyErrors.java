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

package com.caoccao.qjs4j.compilation.parser;

import com.caoccao.qjs4j.compilation.ast.*;
import com.caoccao.qjs4j.compilation.lexer.JSKeyword;
import com.caoccao.qjs4j.exceptions.JSSyntaxErrorException;

import java.util.*;

/** ECMAScript declaration-name and scope conflict checks for statements. */
record DeclarationEarlyErrors(ParserContext parserContext) {
    static void addLexicalName(Set<String> lexicalNames, Set<String> varNames, String name) {
        if (varNames.contains(name) || !lexicalNames.add(name)) {
            throw duplicate(name);
        }
    }

    void collectPatternBoundNames(Pattern pattern, Set<String> names) {
        List<String> boundNames = pattern.getBoundNames();
        if (parserContext.inClassStaticInit) {
            for (String name : boundNames) {
                if (JSKeyword.AWAIT.equals(name)) {
                    throw new JSSyntaxErrorException("Unexpected 'await' keyword");
                }
            }
        }
        names.addAll(boundNames);
    }

    void collectPatternBoundNamesAndCheckDuplicates(Pattern pattern, Set<String> names) {
        for (String name : pattern.getBoundNames()) {
            if (parserContext.inClassStaticInit && JSKeyword.AWAIT.equals(name)) {
                throw new JSSyntaxErrorException("Unexpected 'await' keyword");
            }
            if (!names.add(name)) {
                throw duplicate(name);
            }
        }
    }

    /**
     * The LexicallyDeclaredNames of a function body, static block or arrow body (ES2024 15.2.1): its top-level
     * {@code let}, {@code const}, {@code using} and {@code class} declarations. Function declarations at the top of a
     * function body are var-scoped, not lexical.
     *
     * @param statements
     *            the body's statements
     * @return the names
     * @throws JSSyntaxErrorException
     *             when a name is declared twice
     */
    static Set<String> collectFunctionBodyLexicalNames(List<Statement> statements) {
        Set<String> names = new HashSet<>();
        for (Statement statement : statements) {
            if (statement instanceof VariableDeclaration declaration && declaration.getKind() != VariableKind.VAR) {
                for (VariableDeclarator declarator : declaration.getDeclarations()) {
                    for (String name : declarator.getId().getBoundNames()) {
                        addUnique(names, name);
                    }
                }
            } else if (statement instanceof ClassDeclaration declaration) {
                addUnique(names, declaration.getId().getName());
            }
        }
        return names;
    }

    /**
     * Collect the names of the {@code var} declarations recorded since {@code varStart}: those of the statements read
     * since then, nested blocks included and nested functions excluded.
     */
    private void collectVarDeclaredNames(int varStart, Set<String> varNames) {
        HoistedDeclarationCollector hoisting = parserContext.hoisting;
        for (int index = varStart, varEnd = hoisting.varCount(); index < varEnd; index++) {
            collectPatternBoundNames(hoisting.varDeclarator(index).getId(), varNames);
        }
    }

    private static boolean hasLexicalDeclaration(List<Statement> statements, boolean includeFunctions) {
        for (Statement statement : statements) {
            if (statement instanceof ClassDeclaration || includeFunctions && statement instanceof FunctionDeclaration
                    || statement instanceof VariableDeclaration variable && variable.getKind() != VariableKind.VAR) {
                return true;
            }
        }
        return false;
    }

    /**
     * The early errors of a block (ES2024 14.2.1).
     *
     * @param statements
     *            the block's statements
     * @param varStart
     *            the {@link HoistedDeclarationCollector#varCount()} before the block was read
     */
    void validateBlockEarlyErrors(List<Statement> statements, int varStart) {
        // Without a direct lexical declaration there can be no lexical/var conflict.
        // Static initializers still need to inspect var patterns for a forbidden "await".
        if (!parserContext.inClassStaticInit && !hasLexicalDeclaration(statements, true)) {
            return;
        }
        BlockBindings bindings = new BlockBindings();
        for (Statement statement : statements) {
            bindings.collect(statement, false);
        }
        bindings.checkVarConflicts(varStart);
    }

    /**
     * The early errors of the names that a declaration binds.
     *
     * @param kind
     *            the declaration's kind
     * @param pattern
     *            the pattern or name of one of its bindings
     * @param lexicalNames
     *            the names of the bindings before it, to which those of a lexical declaration are added
     */
    void validateBoundNames(VariableKind kind, Pattern pattern, Set<String> lexicalNames) {
        for (String name : pattern.getBoundNames()) {
            if (parserContext.inClassStaticInit && JSKeyword.AWAIT.equals(name)) {
                throw new JSSyntaxErrorException("Unexpected 'await' keyword");
            }
            if (parserContext.strictMode && (JSKeyword.EVAL.equals(name) || JSKeyword.ARGUMENTS.equals(name))) {
                throw new JSSyntaxErrorException("Unexpected eval or arguments in strict mode");
            }
            if (kind != VariableKind.VAR) {
                if (JSKeyword.LET.equals(name)) {
                    throw new JSSyntaxErrorException("let is disallowed as a lexically bound name");
                }
                addUnique(lexicalNames, name);
            }
        }
    }

    /**
     * The early errors of a function body, class static block or arrow body (ES2024 15.2.1): no lexically declared name
     * twice, and none that is also var-declared — by a {@code var} anywhere in the body outside nested functions, or by
     * a top-level function declaration.
     * <p>
     * Checking only module and script top levels and blocks would accept {@code function f() { let x; var x; }} and let
     * the {@code var} silently win.
     *
     * @param statements
     *            the body's statements
     */
    Set<String> validateFunctionBodyEarlyErrors(List<Statement> statements) {
        Set<String> lexicalNames = collectFunctionBodyLexicalNames(statements);
        if (lexicalNames.isEmpty() && !parserContext.inClassStaticInit) {
            return lexicalNames;
        }
        Set<String> varNames = new HashSet<>();
        collectVarDeclaredNames(0, varNames);
        for (Statement statement : statements) {
            FunctionDeclaration functionDeclaration = statement.unwrapLabeledFunctionDeclaration();
            if (functionDeclaration != null) {
                varNames.add(functionDeclaration.getId().getName());
            }
        }
        checkConflicts(lexicalNames, varNames);
        return lexicalNames;
    }

    /**
     * The early errors of a {@code catch} clause (ES2024 14.15.1).
     *
     * @param catchParameter
     *            the parameter, or null
     * @param catchBody
     *            the clause body
     * @param varStart
     *            the {@link HoistedDeclarationCollector#varCount()} before the body was read
     */
    void validateCatchClauseEarlyErrors(Pattern catchParameter, BlockStatement catchBody, int varStart) {
        if (catchParameter == null || catchBody == null) {
            return;
        }
        Set<String> catchParameterNames = new HashSet<>();
        collectPatternBoundNames(catchParameter, catchParameterNames);

        Set<String> lexicalNames = new HashSet<>();
        for (Statement statement : catchBody.getBody()) {
            if (statement instanceof VariableDeclaration variableDeclaration
                    && variableDeclaration.getKind() != VariableKind.VAR) {
                for (VariableDeclarator declarator : variableDeclaration.getDeclarations()) {
                    collectPatternBoundNames(declarator.getId(), lexicalNames);
                }
            } else if (statement instanceof FunctionDeclaration functionDeclaration
                    && functionDeclaration.getId() != null) {
                lexicalNames.add(functionDeclaration.getId().getName());
            } else if (statement instanceof ClassDeclaration classDeclaration && classDeclaration.getId() != null) {
                lexicalNames.add(classDeclaration.getId().getName());
            }
        }

        checkConflicts(catchParameterNames, lexicalNames);

        // Annex B.3.4 lets a var in the catch block redeclare a simple catch parameter only. A destructuring
        // parameter's names conflict with any var of the block: `catch ([e]) { var e }` is a SyntaxError.
        if (!(catchParameter instanceof Identifier)) {
            Set<String> varNames = new HashSet<>();
            collectVarDeclaredNames(varStart, varNames);
            checkConflicts(catchParameterNames, varNames);
        }
    }

    /**
     * The early error of a loop whose head declares lexically: no {@code var} in the body may redeclare a head name.
     *
     * @param declaration
     *            the head declaration
     * @param varStart
     *            the {@link HoistedDeclarationCollector#varCount()} before the body was read
     */
    void validateForInOfDeclarationBodyEarlyErrors(VariableDeclaration declaration, int varStart) {
        if (declaration == null || declaration.getKind() == VariableKind.VAR) {
            return;
        }
        if (!parserContext.inClassStaticInit && parserContext.hoisting.varCount() == varStart) {
            return;
        }
        Set<String> boundNames = new HashSet<>();
        for (VariableDeclarator declarator : declaration.getDeclarations()) {
            collectPatternBoundNames(declarator.getId(), boundNames);
        }
        Set<String> varNames = new HashSet<>();
        collectVarDeclaredNames(varStart, varNames);
        checkConflicts(boundNames, varNames);
    }

    /**
     * The early errors of a script (ES2024 16.1.1).
     *
     * @param statements
     *            the script's statements
     * @param statementVarEnds
     *            for each statement, the {@link HoistedDeclarationCollector#varCount()} once it was read, or null when
     *            the script declares no {@code var}
     */
    void validateProgramEarlyErrors(List<Statement> statements, int[] statementVarEnds) {
        // Script-level functions are var-scoped. Without lexicals there can be no redeclaration conflict.
        if (!parserContext.inClassStaticInit && !hasLexicalDeclaration(statements, false)) {
            return;
        }
        Set<String> lexicalNames = new HashSet<>();
        Set<String> varNames = new HashSet<>();

        HoistedDeclarationCollector hoisting = parserContext.hoisting;
        int varIndex = 0;
        for (int statementIndex = 0; statementIndex < statements.size(); statementIndex++) {
            Statement statement = statements.get(statementIndex);
            if (statement instanceof VariableDeclaration variableDeclaration) {
                if (variableDeclaration.getKind() != VariableKind.VAR) {
                    for (VariableDeclarator declarator : variableDeclaration.getDeclarations()) {
                        Set<String> names = new HashSet<>();
                        collectPatternBoundNames(declarator.getId(), names);
                        for (String name : names) {
                            addLexicalName(lexicalNames, varNames, name);
                        }
                    }
                }
            } else if (statement instanceof ClassDeclaration classDeclaration && classDeclaration.getId() != null) {
                String className = classDeclaration.getId().getName();
                addLexicalName(lexicalNames, varNames, className);
            } else if (statement instanceof FunctionDeclaration functionDeclaration
                    && functionDeclaration.getId() != null) {
                varNames.add(functionDeclaration.getId().getName());
            }
            // The var declarations of the statement, its own included.
            if (statementVarEnds != null) {
                for (int varEnd = statementVarEnds[statementIndex]; varIndex < varEnd; varIndex++) {
                    collectPatternBoundNames(hoisting.varDeclarator(varIndex).getId(), varNames);
                }
            }
        }

        checkConflicts(lexicalNames, varNames);
    }

    /**
     * The early errors of a {@code switch} case block (ES2024 14.12.1).
     *
     * @param cases
     *            the clauses
     * @param varStart
     *            the {@link HoistedDeclarationCollector#varCount()} before the clauses were read
     */
    void validateSwitchCaseBlockEarlyErrors(List<SwitchStatement.SwitchCase> cases, int varStart) {
        if (cases == null || cases.isEmpty()) {
            return;
        }
        BlockBindings bindings = new BlockBindings();
        for (SwitchStatement.SwitchCase switchCase : cases) {
            if (switchCase != null) {
                for (Statement statement : switchCase.getConsequent()) {
                    bindings.collect(statement, true);
                }
            }
        }
        bindings.checkVarConflicts(varStart);
    }

    private final class BlockBindings {
        private final Set<String> lexicalNames = new HashSet<>();
        private final Set<String> simpleFunctionLexicalNames = new HashSet<>();
        void checkVarConflicts(int varStart) {
            Set<String> varNames = new HashSet<>();
            collectVarDeclaredNames(varStart, varNames);
            checkConflicts(lexicalNames, varNames);
        }

        void collect(Statement statement, boolean inSwitch) {
            if (statement instanceof VariableDeclaration variableDeclaration
                    && variableDeclaration.getKind() != VariableKind.VAR) {
                if (inSwitch && StatementParser.hasUsingInitializer(variableDeclaration)) {
                    throw new JSSyntaxErrorException(
                            "using declarations are not allowed directly in case/default clauses");
                }
                for (VariableDeclarator declarator : variableDeclaration.getDeclarations()) {
                    Pattern pattern = declarator.getId();
                    if (pattern.getBoundNames().size() <= 1) {
                        collectPatternBoundNamesAndCheckDuplicates(pattern, lexicalNames);
                        continue;
                    }
                    Set<String> names = new HashSet<>();
                    if (inSwitch) {
                        collectPatternBoundNamesAndCheckDuplicates(pattern, names);
                    } else {
                        collectPatternBoundNames(pattern, names);
                    }
                    for (String name : names) {
                        addUnique(lexicalNames, name);
                    }
                }
            } else if (statement instanceof FunctionDeclaration functionDeclaration
                    && functionDeclaration.getId() != null) {
                String name = functionDeclaration.getId().getName();
                boolean isSimpleFunction = functionDeclaration.isAnnexBSimpleDeclaration();
                if (lexicalNames.contains(name)) {
                    boolean duplicatedSimpleFunctionDeclaration = simpleFunctionLexicalNames.contains(name)
                            && isSimpleFunction;
                    if (!duplicatedSimpleFunctionDeclaration || parserContext.strictMode) {
                        throw duplicate(name);
                    }
                } else {
                    lexicalNames.add(name);
                }
                if (isSimpleFunction) {
                    simpleFunctionLexicalNames.add(name);
                }
            } else if (statement instanceof ClassDeclaration classDeclaration && classDeclaration.getId() != null) {
                String name = classDeclaration.getId().getName();
                if (lexicalNames.contains(name)) {
                    throw duplicate(name);
                }
                lexicalNames.add(name);
            }
        }
    }

    static JSSyntaxErrorException duplicate(String name) {
        return new JSSyntaxErrorException("Identifier '" + name + "' has already been declared");
    }

    private static void checkConflicts(Set<String> names, Set<String> other) {
        for (String name : names) {
            if (other.contains(name)) {
                throw duplicate(name);
            }
        }
    }

    private static void addUnique(Set<String> names, String name) {
        if (!names.add(name)) {
            throw duplicate(name);
        }
    }
}
