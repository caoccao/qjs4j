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
import com.caoccao.qjs4j.compilation.lexer.*;
import com.caoccao.qjs4j.exceptions.JSSyntaxErrorException;
import com.caoccao.qjs4j.unicode.UnicodeStringUtils;

import java.util.*;

/** Parses module declarations and records their imported bindings and exported names. */
final class ModuleDeclarationParser extends GrammarProduction {
    private String defaultExportClassName;
    /** The statement {@code export default class X {}} became, and {@code X}; null without one. */
    private Statement defaultExportClassStatement;
    private final List<ModuleExport> exports = new ArrayList<>();
    private final List<ExportSpecifier> exportSpecifiers = new ArrayList<>();
    private final Set<String> importedBindingNames = new HashSet<>();

    private final Set<String> moduleExportedNames = new HashSet<>();
    private final Set<String> moduleLexicalNames = new HashSet<>();
    private final List<String> pendingExportBindings = new ArrayList<>();

    ModuleDeclarationParser(ParserContext parserContext) {
        super(parserContext);
    }

    /** Import declarations only parse in a module. */
    private void addImportedBindingName(String name) {
        addModuleLexicalName(name);
        importedBindingNames.add(name);
    }

    private void addModuleExportedName(String name) {
        if (parserContext.moduleMode && !moduleExportedNames.add(name)) {
            throw new JSSyntaxErrorException("Duplicate export of '" + name + "'");
        }
    }

    void addModuleLexicalName(String name) {
        if (parserContext.moduleMode && parserContext.functionNesting == 0 && !moduleLexicalNames.add(name)) {
            throw DeclarationEarlyErrors.duplicate(name);
        }
    }

    private void expectContextualKeyword(TokenType type, String keyword) {
        if (!tokens.match(type)) {
            // An escaped spelling is read as a plain identifier, so it is the escape that V8 reports.
            if (tokens.current().escaped() && keyword.equals(tokens.current().value())) {
                throw new JSSyntaxErrorException("'" + keyword + "' must not contain escaped characters");
            }
            throw tokens.unexpectedToken();
        }
        tokens.advance();
    }

    List<ModuleExport> getExports() {
        return exports;
    }

    private Statement parseDefaultExport(SourceLocation location) {
        tokens.requireUnescapedToken("Unexpected token IDENTIFIER");
        addModuleExportedName("default");
        tokens.advance();

        int start = tokens.current().offset();
        if (tokens.match(TokenType.CLASS)) {
            // export default class { ... } — infer name "default" per spec
            ClassExpression classExpr = parserContext.classes().parseClassExpression();
            String className = classExpr.getId() != null ? classExpr.getId().getName() : null;
            recordExport(className != null ? ModuleExport.Kind.CLASS : ModuleExport.Kind.VALUE, true,
                    className != null ? List.of(className) : List.of(), location, start, -1);
            if (className == null) {
                classExpr = new ClassExpression(new Identifier(JSKeyword.DEFAULT, classExpr.getLocation()),
                        classExpr.getSuperClass(), classExpr.getBody(), classExpr.getLocation());
            }
            ExpressionStatement statement = new ExpressionStatement(classExpr, location);
            // Named class in export default creates a lexical binding
            if (className != null) {
                addModuleLexicalName(className);
                defaultExportClassStatement = statement;
                defaultExportClassName = className;
            }
            return statement;
        }
        boolean async = tokens.match(TokenType.ASYNC) && tokens.nextOnSameLine(TokenType.FUNCTION);
        if (async || tokens.match(TokenType.FUNCTION)) {
            FunctionDeclaration declaration = async
                    ? parserContext.functions.parseExportDefaultAsyncFunctionDeclaration()
                    : parserContext.functions.parseExportDefaultFunctionDeclaration(false);
            Identifier id = declaration.getId();
            boolean anonymous = JSKeyword.DEFAULT.equals(id.getName());
            recordExport(ModuleExport.Kind.FUNCTION, true, anonymous ? List.of() : List.of(id.getName()), location,
                    start, anonymous ? id.getLocation().offset() : -1);
            return declaration;
        }
        // export default <expression>;
        Expression expr = parserContext.expressions.parseAssignmentExpression();
        recordExport(ModuleExport.Kind.VALUE, true, List.of(), location, start, -1);
        parserContext.consumeSemicolon();
        return new ExpressionStatement(expr, location);
    }

    Statement parseExportDeclaration() {
        SourceLocation location = tokens.getLocation();
        tokens.expect(TokenType.EXPORT);

        if (tokens.match(TokenType.DEFAULT)) {
            return parseDefaultExport(location);
        }

        // export * from 'module';
        // export * as name from 'module';
        // export * as "string" from 'module';
        if (tokens.consumeIf(TokenType.MUL)) {
            if (tokens.match(TokenType.AS)) {
                tokens.requireUnescapedToken("Unexpected token IDENTIFIER");
                tokens.advance();
                // export name can be identifier or string literal
                String exportedName = parseModuleExportName();
                addModuleExportedName(exportedName);
            }
            expectContextualKeyword(TokenType.FROM, "from");
            parseSourceAndAttributes();
            parserContext.consumeSemicolon();
            return new BlockStatement(List.of(), location);
        }
        if (tokens.match(TokenType.LBRACE)) {
            parseExportNamedSpecifiers();
            parserContext.consumeSemicolon();
            return new BlockStatement(List.of(), location);
        }

        // export var/let/const/function/class ...
        int start = tokens.current().offset();
        ModuleExport.Kind kind;
        Statement declaration;
        if (tokens.match(TokenType.VAR) || tokens.match(TokenType.LET) || tokens.match(TokenType.CONST)) {
            kind = ModuleExport.Kind.VARIABLES;
            declaration = parserContext.statements.parseVariableDeclaration();
        } else if (tokens.match(TokenType.FUNCTION)) {
            kind = ModuleExport.Kind.FUNCTION;
            declaration = parserContext.functions.parseFunctionDeclaration(false, false);
        } else if (tokens.match(TokenType.ASYNC) && tokens.nextOnSameLine(TokenType.FUNCTION)) {
            kind = ModuleExport.Kind.FUNCTION;
            declaration = parserContext.statements.parseAsyncDeclaration();
        } else if (tokens.match(TokenType.CLASS)) {
            kind = ModuleExport.Kind.CLASS;
            declaration = parserContext.classes().parseClassDeclaration();
        } else {
            throw new JSSyntaxErrorException("Unexpected export syntax");
        }
        List<String> names = getDeclaredNames(declaration);
        names.forEach(this::addModuleExportedName);
        recordExport(kind, false, names, location, start, -1);
        return declaration;
    }

    /**
     * Parse export { specifiers } and optional 'from' clause. Handles string export/import names per ES2024
     * ModuleExportName.
     */
    private void parseExportNamedSpecifiers() {
        tokens.advance(); // consume '{'
        boolean hasStringLocalName = false;
        exportSpecifiers.clear();
        while (!tokens.match(TokenType.RBRACE)) {
            if (tokens.consumeIf(TokenType.COMMA)) {
                continue;
            }
            // The local name in export { local as exported }
            boolean localIsString = tokens.match(TokenType.STRING);
            if (localIsString) {
                hasStringLocalName = true;
            }
            String localName = parseModuleExportName();
            String exportedName = localName;
            if (tokens.identifier(JSKeyword.AS)) {
                throw tokens.unexpectedToken();
            }
            if (tokens.match(TokenType.AS)) {
                tokens.requireUnescapedToken("Unexpected token IDENTIFIER");
                tokens.advance();
                // The exported name can also be identifier or string
                exportedName = parseModuleExportName();
            }
            exportSpecifiers.add(new ExportSpecifier(localName, exportedName));
            tokens.consumeIf(TokenType.COMMA);
        }
        tokens.expect(TokenType.RBRACE);
        boolean hasFrom = false;
        if (tokens.match(TokenType.FROM)) {
            tokens.requireUnescapedToken("Unexpected token IDENTIFIER");
            hasFrom = true;
            tokens.advance();
            parseSourceAndAttributes();
        } else if (hasStringLocalName) {
            // String local names require a 'from' clause per spec
            throw new JSSyntaxErrorException("Expected 'from' but got '" + tokens.current().value() + "'");
        }
        // Register exported names and track local bindings
        for (ExportSpecifier spec : exportSpecifiers) {
            addModuleExportedName(spec.exportedName());
            if (!hasFrom) {
                // Without 'from', the local names must be bound locally
                pendingExportBindings.add(spec.localName());
            }
        }
    }

    private void parseImportBindings() {
        if (tokens.consumeIf(TokenType.MUL)) {
            expectContextualKeyword(TokenType.AS, "as");
            String name = parserContext.parseBindingIdentifierName();
            addImportedBindingName(name);
        } else if (tokens.match(TokenType.LBRACE)) {
            parseNamedImportSpecifiers();
        } else {
            throw new JSSyntaxErrorException("Unsupported import declaration");
        }
    }

    Statement parseImportDeclarationStatement() {
        if (!parserContext.moduleMode || parserContext.functionNesting != 0) {
            throw new JSSyntaxErrorException("Cannot use import statement outside a module");
        }

        tokens.expect(TokenType.IMPORT);

        // Side-effect-only import: import 'module';
        if (tokens.consumeIf(TokenType.STRING)) {
            parseWithClause();
            parserContext.consumeSemicolon();
            return null;
        }

        // In a deferred namespace import the rest of the clause has ordinary namespace syntax.
        if (tokens.identifier("defer") && tokens.nextIs(TokenType.MUL)) {
            tokens.advance();
        }
        if (tokens.match(TokenType.IDENTIFIER)) {
            String name = parserContext.parseBindingIdentifierName();
            addImportedBindingName(name);
            if (tokens.consumeIf(TokenType.COMMA)) {
                parseImportBindings();
            }
        } else {
            parseImportBindings();
        }
        expectContextualKeyword(TokenType.FROM, "from");
        parseSourceAndAttributes();
        parserContext.consumeSemicolon();
        return null;
    }

    private String parseModuleExportName() {
        TokenType type = tokens.current().type();
        if (type == TokenType.STRING) {
            String name = tokens.current().value();
            // ES2024: ModuleExportName string must not contain unpaired surrogates
            if (UnicodeStringUtils.hasUnpairedSurrogate(name)) {
                throw new JSSyntaxErrorException("Invalid module export name: unpaired surrogate");
            }
            tokens.advance();
            return name;
        }
        // Any IdentifierName including reserved keywords is allowed as
        // import/export specifier names (ES2024 ModuleExportName).
        if (type.isIdentifierName()) {
            String name = tokens.consumeValue();
            return name;
        }
        throw tokens.unexpectedToken();
    }

    private void parseNamedImportSpecifiers() {
        tokens.expect(TokenType.LBRACE);
        if (!tokens.match(TokenType.RBRACE)) {
            while (true) {
                String importName = parseModuleExportName();
                String localName;
                if (tokens.match(TokenType.AS) && !tokens.current().escaped()) {
                    tokens.advance();
                    localName = parserContext.parseBindingIdentifierName();
                } else {
                    localName = importName;
                }
                // In strict mode (modules are always strict), eval/arguments are forbidden
                if (parserContext.strictMode
                        && (JSKeyword.EVAL.equals(localName) || JSKeyword.ARGUMENTS.equals(localName))) {
                    throw new JSSyntaxErrorException("Unexpected eval or arguments in strict mode");
                }
                addImportedBindingName(localName);
                if (!tokens.match(TokenType.COMMA)) {
                    break;
                }
                tokens.advance();
                if (tokens.match(TokenType.RBRACE)) {
                    break;
                }
            }
        }
        tokens.expect(TokenType.RBRACE);
    }

    private void parseSourceAndAttributes() {
        tokens.expect(TokenType.STRING);
        parseWithClause();
    }

    private void parseWithClause() {
        if (tokens.identifier("with")) {
            tokens.advance(); // consume 'with'
            tokens.expect(TokenType.LBRACE);
            Set<String> attributeKeys = new HashSet<>();
            while (!tokens.match(TokenType.RBRACE) && !tokens.match(TokenType.EOF)) {
                // Parse key: either identifier or string
                String key;
                if (tokens.match(TokenType.STRING)) {
                    key = tokens.current().value();
                    tokens.advance();
                } else if (tokens.current().type().isIdentifierName()) {
                    // AttributeKey is IdentifierName, not IdentifierReference, so a reserved word
                    // is a valid key: `import x from './m.js' with {if: ''}` parses.
                    key = tokens.current().value();
                    tokens.advance();
                } else {
                    throw new JSSyntaxErrorException("identifier expected");
                }
                if (!attributeKeys.add(key)) {
                    throw new JSSyntaxErrorException("Duplicate attribute key '" + key + "'");
                }
                tokens.expect(TokenType.COLON);
                tokens.expect(TokenType.STRING);
                if (!tokens.match(TokenType.COMMA)) {
                    break;
                }
                tokens.advance();
            }
            tokens.expect(TokenType.RBRACE);
        }
    }

    /** Record an export whose last token has just been read. */
    private void recordExport(ModuleExport.Kind kind, boolean defaultExport, List<String> names,
            SourceLocation location, int start, int nameOffset) {
        exports.add(new ModuleExport(kind, defaultExport, names, location.offset(), start, tokens.previousEnd(),
                nameOffset));
    }

    /**
     * Validate module-level early errors per ES2024 16.2.1.1. In modules, top-level function declarations are lexical
     * (not var-hoisted), so duplicate function names are errors. Also checks for lex/var conflicts, including the
     * {@code var} declarations nested in blocks and the imported bindings, duplicate lexical declarations, and
     * unresolvable export bindings, which may name a nested {@code var}.
     *
     * @param body
     *            the module's statements
     * @param statementVarEnds
     *            for each statement, the {@link HoistedDeclarationCollector#varCount()} once it was read, or null when
     *            the module declares no {@code var}
     */
    void validateModuleEarlyErrors(List<Statement> body, int[] statementVarEnds) {
        Set<String> lexicalNames = new HashSet<>();
        Set<String> varNames = new HashSet<>();
        HoistedDeclarationCollector hoisting = parserContext.hoisting;
        int varIndex = 0;
        for (int statementIndex = 0; statementIndex < body.size(); statementIndex++) {
            Statement stmt = body.get(statementIndex);
            if (stmt instanceof VariableDeclaration declaration) {
                if (declaration.getKind() != VariableKind.VAR) {
                    for (VariableDeclarator declarator : declaration.getDeclarations()) {
                        for (String name : declarator.getId().getBoundNames()) {
                            DeclarationEarlyErrors.addLexicalName(lexicalNames, varNames, name);
                        }
                    }
                }
            } else if (stmt instanceof FunctionDeclaration declaration && declaration.getId() != null) {
                DeclarationEarlyErrors.addLexicalName(lexicalNames, varNames, declaration.getId().getName());
            } else if (stmt instanceof ClassDeclaration declaration && declaration.getId() != null) {
                DeclarationEarlyErrors.addLexicalName(lexicalNames, varNames, declaration.getId().getName());
            } else if (stmt == defaultExportClassStatement) {
                DeclarationEarlyErrors.addLexicalName(lexicalNames, varNames, defaultExportClassName);
            }
            // The var declarations of the statement, its own included.
            if (statementVarEnds != null) {
                for (int varEnd = statementVarEnds[statementIndex]; varIndex < varEnd; varIndex++) {
                    for (String name : hoisting.varDeclarator(varIndex).getId().getBoundNames()) {
                        // Imports are hoisted, so a var conflicts with one wherever the import is.
                        if (lexicalNames.contains(name) || importedBindingNames.contains(name)) {
                            throw DeclarationEarlyErrors.duplicate(name);
                        }
                        varNames.add(name);
                    }
                }
            }
        }

        // ES2024 16.2.1.1: For each name in ExportedBindings,
        // it must be in the module's BoundNames.
        for (String exportBinding : pendingExportBindings) {
            if (!moduleLexicalNames.contains(exportBinding) && !lexicalNames.contains(exportBinding)
                    && !varNames.contains(exportBinding)) {
                throw new JSSyntaxErrorException("Export '" + exportBinding + "' is not defined in module");
            }
        }
    }

    private static List<String> getDeclaredNames(Statement declaration) {
        List<String> names = new ArrayList<>();
        if (declaration instanceof VariableDeclaration variables) {
            variables.collectBoundNames(names);
        } else if (declaration instanceof FunctionDeclaration function) {
            names.add(function.getId().getName());
        } else if (declaration instanceof ClassDeclaration classDeclaration) {
            names.add(classDeclaration.getId().getName());
        }
        return names;
    }

    private record ExportSpecifier(String localName, String exportedName) {
    }
}
