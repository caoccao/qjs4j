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

package com.caoccao.qjs4j.compilation.parser;

import com.caoccao.qjs4j.compilation.ast.*;
import com.caoccao.qjs4j.compilation.lexer.*;
import com.caoccao.qjs4j.exceptions.JSSyntaxErrorException;
import com.caoccao.qjs4j.utils.unicode.UnicodeStringUtils;

import java.util.*;

/** Parses module declarations and records their imported bindings and exported names. */
final class ModuleDeclarationParser extends GrammarProduction {
    private final Set<String> exportedNames = new HashSet<>();
    private final List<ModuleEntries.Export> exports = new ArrayList<>();
    private boolean hasExportDeclaration;
    private final Map<String, ModuleEntries.Import> imports = new LinkedHashMap<>();
    private final Set<String> moduleLexicalNames = new HashSet<>();
    private final List<ModuleEntries.Request> requests = new ArrayList<>();

    ModuleDeclarationParser(ParserContext parserContext) {
        super(parserContext);
    }

    private void addExport(String exportedName, String localName, ModuleEntries.Request request, String importedName,
            SourceLocation location) {
        if (exportedName != null && !exportedNames.add(exportedName)) {
            throw new JSSyntaxErrorException("Duplicate export of '" + exportedName + "'");
        }
        exports.add(new ModuleEntries.Export(exportedName, localName, request, importedName, location));
    }

    /**
     * Add an import whose module the declaration names after it.
     *
     * @param importedName
     *            the name in the module, or null for its namespace
     */
    private void addImport(List<ModuleEntries.Import> declared, String importedName, String localName,
            SourceLocation location) {
        if (JSKeyword.EVAL.equals(localName) || JSKeyword.ARGUMENTS.equals(localName)) {
            throw new JSSyntaxErrorException("Unexpected eval or arguments in strict mode");
        }
        // Import declarations only parse in a module.
        addModuleLexicalName(localName);
        declared.add(new ModuleEntries.Import(null, importedName, localName, location));
    }

    private void addLocalExport(String exportedName, String localName) {
        addExport(exportedName, localName, null, null, null);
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

    /**
     * What the module imports and exports. An export of an imported binding is an export of the module it comes from
     * (ES2024 16.2.1.7.1 ParseModule step 10).
     */
    ModuleEntries getEntries() {
        exports.replaceAll(export -> {
            ModuleEntries.Import imported = export.localName() == null ? null : imports.get(export.localName());
            return imported == null
                    ? export
                    : new ModuleEntries.Export(export.exportedName(), null, imported.request(), imported.importedName(),
                            imported.location());
        });
        return new ModuleEntries(List.copyOf(requests), List.copyOf(imports.values()), List.copyOf(exports),
                hasExportDeclaration);
    }

    private SourceLocation getTokenLocation() {
        return tokens.getLocation().withEndOffset(tokens.current().endOffset());
    }

    /**
     * Parse the declaration or the value of a default export. A binding named {@code default}, which source text cannot
     * name, holds what has no name of its own.
     */
    private Statement parseDefaultExport(SourceLocation location) {
        tokens.requireUnescapedToken("Keyword must not contain escaped characters");
        tokens.advance();
        if (tokens.match(TokenType.CLASS) && tokens.next().type().isIdentifierCandidate()) {
            ClassDeclaration declaration = parserContext.classes().parseClassDeclaration();
            addLocalExport(JSKeyword.DEFAULT, declaration.getId().getName());
            return declaration;
        }
        boolean async = tokens.match(TokenType.ASYNC) && tokens.nextOnSameLine(TokenType.FUNCTION);
        if (async || tokens.match(TokenType.FUNCTION)) {
            FunctionDeclaration declaration = parserContext.functions.parseExportDefaultFunctionDeclaration(async);
            addLocalExport(JSKeyword.DEFAULT, declaration.getId().getName());
            return declaration;
        }
        boolean classDeclaration = tokens.match(TokenType.CLASS);
        Expression value = classDeclaration
                ? parserContext.classes().parseClassExpression()
                : parserContext.expressions.parseAssignmentExpression();
        addLocalExport(JSKeyword.DEFAULT, JSKeyword.DEFAULT);
        if (!classDeclaration) {
            parserContext.consumeSemicolon();
        }
        return new VariableDeclaration(
                List.of(new VariableDeclarator(new Identifier(JSKeyword.DEFAULT, location), value)), VariableKind.CONST,
                location);
    }

    Statement parseExportDeclaration() {
        SourceLocation location = tokens.getLocation();
        tokens.expect(TokenType.EXPORT);
        hasExportDeclaration = true;

        if (tokens.match(TokenType.DEFAULT)) {
            return parseDefaultExport(location);
        }

        // export * from 'module';
        // export * as name from 'module';
        // export * as "string" from 'module';
        if (tokens.consumeIf(TokenType.MUL)) {
            String exportedName = null;
            if (tokens.match(TokenType.AS)) {
                tokens.requireUnescapedToken("Keyword must not contain escaped characters");
                tokens.advance();
                // export name can be identifier or string literal
                exportedName = parseModuleExportName();
            }
            expectContextualKeyword(TokenType.FROM, "from");
            addExport(exportedName, null, parseSourceAndAttributes(false), null, null);
            parserContext.consumeSemicolon();
            return null;
        }
        if (tokens.match(TokenType.LBRACE)) {
            parseExportNamedSpecifiers();
            parserContext.consumeSemicolon();
            return null;
        }

        // export var/let/const/function/class ...
        Statement declaration;
        if (tokens.match(TokenType.VAR) || tokens.match(TokenType.LET) || tokens.match(TokenType.CONST)) {
            declaration = parserContext.statements.parseVariableDeclaration();
        } else if (tokens.match(TokenType.FUNCTION)) {
            declaration = parserContext.functions.parseFunctionDeclaration(false, false);
        } else if (tokens.match(TokenType.ASYNC) && tokens.nextOnSameLine(TokenType.FUNCTION)) {
            declaration = parserContext.statements.parseAsyncDeclaration();
        } else if (tokens.match(TokenType.CLASS)) {
            declaration = parserContext.classes().parseClassDeclaration();
        } else {
            throw new JSSyntaxErrorException("Unexpected token 'export'");
        }
        getDeclaredNames(declaration).forEach(name -> addLocalExport(name, name));
        return declaration;
    }

    /**
     * Parse export { specifiers } and optional 'from' clause. Handles string export/import names per ES2024
     * ModuleExportName.
     */
    private void parseExportNamedSpecifiers() {
        tokens.advance(); // consume '{'
        // What a local name cannot be. It can be the name in another module.
        boolean hasReservedWord = false;
        boolean hasString = false;
        List<ExportSpecifier> specifiers = new ArrayList<>();
        while (!tokens.match(TokenType.RBRACE)) {
            // The local name in export { local as exported }
            hasReservedWord |= !tokens.current().type().isIdentifierCandidate();
            hasString |= tokens.match(TokenType.STRING);
            SourceLocation location = getTokenLocation();
            String localName = parseModuleExportName();
            String exportedName = localName;
            if (tokens.identifier(JSKeyword.AS)) {
                throw tokens.unexpectedToken();
            }
            if (tokens.match(TokenType.AS)) {
                tokens.requireUnescapedToken("Keyword must not contain escaped characters");
                tokens.advance();
                // The exported name can also be identifier or string
                exportedName = parseModuleExportName();
            }
            specifiers.add(new ExportSpecifier(localName, exportedName, location));
            if (!tokens.consumeIf(TokenType.COMMA)) {
                break;
            }
        }
        tokens.expect(TokenType.RBRACE);
        ModuleEntries.Request request = null;
        if (tokens.match(TokenType.FROM)) {
            tokens.requireUnescapedToken("Keyword must not contain escaped characters");
            tokens.advance();
            request = parseSourceAndAttributes(false);
        } else if (hasString) {
            throw new JSSyntaxErrorException("String literal module export names must be followed by a 'from' clause");
        } else if (hasReservedWord) {
            throw new JSSyntaxErrorException("Unexpected reserved word");
        }
        for (ExportSpecifier specifier : specifiers) {
            if (request == null) {
                addLocalExport(specifier.exportedName(), specifier.localName());
            } else {
                addExport(specifier.exportedName(), null, request, specifier.localName(), specifier.location());
            }
        }
    }

    private void parseImportBindings(List<ModuleEntries.Import> declared) {
        SourceLocation location = getTokenLocation();
        if (tokens.consumeIf(TokenType.MUL)) {
            expectContextualKeyword(TokenType.AS, "as");
            addImport(declared, null, parserContext.parseBindingIdentifierName(), location);
        } else if (tokens.match(TokenType.LBRACE)) {
            parseNamedImportSpecifiers(declared);
        } else {
            throw tokens.unexpectedToken();
        }
    }

    Statement parseImportDeclarationStatement() {
        if (!parserContext.moduleMode || parserContext.functionNesting != 0) {
            throw new JSSyntaxErrorException("Cannot use import statement outside a module");
        }

        tokens.expect(TokenType.IMPORT);

        // Side-effect-only import: import 'module';
        if (tokens.match(TokenType.STRING)) {
            parseSourceAndAttributes(false);
            parserContext.consumeSemicolon();
            return null;
        }

        // In a deferred namespace import the rest of the clause has ordinary namespace syntax.
        boolean deferred = tokens.identifier("defer") && tokens.nextIs(TokenType.MUL);
        if (deferred) {
            tokens.advance();
        }
        List<ModuleEntries.Import> declared = new ArrayList<>();
        if (tokens.current().type().isIdentifierCandidate()) {
            SourceLocation location = getTokenLocation();
            addImport(declared, JSKeyword.DEFAULT, parserContext.parseBindingIdentifierName(), location);
            if (tokens.consumeIf(TokenType.COMMA)) {
                parseImportBindings(declared);
            }
        } else {
            parseImportBindings(declared);
        }
        expectContextualKeyword(TokenType.FROM, "from");
        ModuleEntries.Request request = parseSourceAndAttributes(deferred);
        for (ModuleEntries.Import binding : declared) {
            imports.put(binding.localName(),
                    new ModuleEntries.Import(request, binding.importedName(), binding.localName(), binding.location()));
        }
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

    private void parseNamedImportSpecifiers(List<ModuleEntries.Import> declared) {
        tokens.expect(TokenType.LBRACE);
        if (!tokens.match(TokenType.RBRACE)) {
            while (true) {
                SourceLocation location = getTokenLocation();
                if (tokens.nextIs(TokenType.AS) && !tokens.next().escaped()) {
                    String importedName = parseModuleExportName();
                    tokens.advance();
                    addImport(declared, importedName, parserContext.parseBindingIdentifierName(), location);
                } else if (tokens.current().type().isIdentifierCandidate()) {
                    String name = parserContext.parseBindingIdentifierName();
                    addImport(declared, name, name, location);
                } else if (tokens.match(TokenType.STRING) || tokens.current().type().isIdentifierName()) {
                    // A name that cannot be a variable's must be renamed.
                    throw new JSSyntaxErrorException("Unexpected reserved word");
                } else {
                    throw tokens.unexpectedToken();
                }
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

    /**
     * Parse the module that a declaration names, with its attributes.
     *
     * @param deferred
     *            whether the declaration is an {@code import defer}
     */
    private ModuleEntries.Request parseSourceAndAttributes(boolean deferred) {
        SourceLocation location = getTokenLocation();
        String specifier = tokens.expect(TokenType.STRING).value();
        ModuleEntries.Request request = new ModuleEntries.Request(specifier, parseWithClause(), deferred, location);
        requests.add(request);
        return request;
    }

    private Map<String, String> parseWithClause() {
        if (!tokens.identifier("with")) {
            return Map.of();
        }
        tokens.advance(); // consume 'with'
        tokens.expect(TokenType.LBRACE);
        Map<String, String> attributes = new LinkedHashMap<>();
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
            if (attributes.containsKey(key)) {
                throw new JSSyntaxErrorException("Duplicate attribute key '" + key + "'");
            }
            tokens.expect(TokenType.COLON);
            attributes.put(key, tokens.expect(TokenType.STRING).value());
            if (!tokens.match(TokenType.COMMA)) {
                break;
            }
            tokens.advance();
        }
        tokens.expect(TokenType.RBRACE);
        return Collections.unmodifiableMap(attributes);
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
        Set<String> lexicalNames = new HashSet<>(imports.keySet());
        Set<String> varNames = new HashSet<>();
        HoistedDeclarationCollector hoisting = parserContext.hoisting;
        int varIndex = 0;
        for (int statementIndex = 0; statementIndex < body.size(); statementIndex++) {
            Statement statement = body.get(statementIndex);
            if (statement instanceof VariableDeclaration declaration) {
                if (declaration.getKind() != VariableKind.VAR) {
                    for (VariableDeclarator declarator : declaration.getDeclarations()) {
                        for (String name : declarator.getId().getBoundNames()) {
                            DeclarationEarlyErrors.addLexicalName(lexicalNames, varNames, name);
                        }
                    }
                }
            } else if (statement instanceof FunctionDeclaration declaration && declaration.getId() != null) {
                DeclarationEarlyErrors.addLexicalName(lexicalNames, varNames, declaration.getId().getName());
            } else if (statement instanceof ClassDeclaration declaration && declaration.getId() != null) {
                DeclarationEarlyErrors.addLexicalName(lexicalNames, varNames, declaration.getId().getName());
            }
            // The var declarations of the statement, its own included.
            if (statementVarEnds != null) {
                for (int varEnd = statementVarEnds[statementIndex]; varIndex < varEnd; varIndex++) {
                    for (String name : hoisting.varDeclarator(varIndex).getId().getBoundNames()) {
                        // Imports are hoisted, so a var conflicts with one wherever the import is.
                        if (lexicalNames.contains(name)) {
                            throw DeclarationEarlyErrors.duplicate(name);
                        }
                        varNames.add(name);
                    }
                }
            }
        }

        // ES2024 16.2.1.1: For each name in ExportedBindings,
        // it must be in the module's BoundNames.
        for (ModuleEntries.Export export : exports) {
            String localName = export.localName();
            if (localName != null && !moduleLexicalNames.contains(localName) && !lexicalNames.contains(localName)
                    && !varNames.contains(localName)) {
                throw new JSSyntaxErrorException("Export '" + localName + "' is not defined in module");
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

    private record ExportSpecifier(String localName, String exportedName, SourceLocation location) {
    }
}
