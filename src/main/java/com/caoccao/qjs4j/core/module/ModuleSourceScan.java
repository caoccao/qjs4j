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

import com.caoccao.qjs4j.compilation.ast.SourceLocation;
import com.caoccao.qjs4j.compilation.ast.Statement;
import com.caoccao.qjs4j.compilation.lexer.*;
import com.caoccao.qjs4j.compilation.parser.Parser;
import com.caoccao.qjs4j.core.JSContext;

import java.util.*;

/**
 * Lexical analysis shared by module normalization, export rewriting and linking. Each scan belongs to one source
 * string.
 */
public final class ModuleSourceScan {
    /** Keywords whose parenthesized header is followed by a statement rather than ending an expression. */
    private static final Set<String> CONTROL_HEADER_KEYWORDS = Set.of("for", "if", "while", "with");
    /** Keywords after which a slash starts a regular expression literal rather than a division. */
    private static final Set<String> KEYWORDS_BEFORE_EXPRESSION = Set.of("await", "case", "default", "delete", "do",
            "else", "in", "instanceof", "new", "of", "return", "throw", "typeof", "void", "yield");
    private final JSContext context;
    private ModuleDeclarationScan declarations;
    private final String sourceCode;
    private boolean tokenized;
    private List<Token> tokens;

    public ModuleSourceScan(JSContext context, String sourceCode) {
        this.context = context;
        this.sourceCode = sourceCode;
    }

    /**
     * The offset just past an anonymous default-export class that begins at {@code start}. It is parsed as a
     * declaration, which any statement can follow without a semicolon.
     *
     * @param start
     *            the offset of the keyword {@code class}
     * @param boundary
     *            the offset of the next top-level declaration, or the end of the source
     * @return the end offset, or -1 when the text does not parse
     */
    private int defaultExportClassEnd(int start, int boundary) {
        String name = " x";
        int nameStart = start + JSKeyword.CLASS.length();
        try {
            Statement declaration = new Parser(
                    new Lexer(JSKeyword.CLASS + name + sourceCode.substring(nameStart, boundary)), true).parse()
                    .getBody().get(0);
            return start + declaration.getLocation().endOffset() - name.length();
        } catch (RuntimeException notParsable) {
            context.clearPendingException();
            return -1;
        }
    }

    /**
     * The offset just past a default-export expression that begins at {@code start}.
     *
     * @param start
     *            the offset of the expression's first token
     * @param boundary
     *            the offset of the next top-level declaration, or the end of the source
     * @return the end offset, or -1 when the text does not parse
     */
    private int defaultExportExpressionEnd(int start, int boundary) {
        String expressionText = sourceCode.substring(start, Math.max(start, boundary));
        List<Statement> statements;
        try {
            // The assignment target puts what follows in expression position — without it a leading
            // `{` opens a block rather than an object literal — and costs a known two characters.
            statements = new Parser(new Lexer("x=" + expressionText), true).parse().getBody();
        } catch (RuntimeException notParsable) {
            context.clearPendingException();
            return -1;
        }
        int end = statements.size() > 1 && statements.get(1) != null
                ? statements.get(1).getLocation().offset() - "x=".length()
                : expressionText.length();
        end = Math.max(0, Math.min(end, expressionText.length()));
        // Walk back over what is not the expression: the terminating semicolon, whitespace, and
        // comments, which masking turns into whitespace. Trimming only whitespace drew a trailing
        // `// comment` into the expression and produced `let X = (0, e;\n// comment);`.
        String maskedExpressionText = maskModuleComments(expressionText);
        while (end > 0 && Character.isWhitespace(maskedExpressionText.charAt(end - 1))) {
            end--;
        }
        if (end > 0 && maskedExpressionText.charAt(end - 1) == ';') {
            end--;
            while (end > 0 && Character.isWhitespace(maskedExpressionText.charAt(end - 1))) {
                end--;
            }
        }
        return end == 0 ? -1 : start + end;
    }

    /**
     * Where each {@code export default <expression>} in a module really ends, decided by the parser.
     * <p>
     * Counting brackets, braces and parentheses and taking lines while they are unbalanced cannot answer this. Balanced
     * delimiters do not mark the end of an AssignmentExpression: {@code export default 1 +} is balanced and incomplete,
     * so such a transform would emit {@code let X = (0, 1 +);} and a valid module would fail to parse at a position in
     * generated text. It would also count delimiters inside regular-expression literals, which it has no way to
     * recognise, so {@code export default /\(/;} would swallow the statement after it.
     * <p>
     * Where an expression ends is a grammar question — operators, conditionals, member and call continuations, template
     * substitutions, comments and automatic semicolon insertion all bear on it — and the parser is the only thing here
     * that knows the grammar. The expression is parsed in expression position (an assignment target is prefixed, so an
     * opening brace is an object literal rather than a block) and bounded at the next top-level declaration, so nothing
     * after it can be drawn in. An anonymous class is a value too, which gets its name as one.
     *
     * @return the extents, by the zero-based line index of the {@code export} keyword; empty when the source cannot be
     *         scanned
     */
    public Map<Integer, DefaultExportExtent> defaultExportExtents() {
        if (sourceCode == null || !sourceCode.contains("export")) {
            return Map.of();
        }
        List<Token> tokens = tokens();
        if (tokens == null) {
            return Map.of();
        }
        Map<Integer, DefaultExportExtent> extents = new HashMap<>();
        for (int index = nextModuleDeclaration(tokens, 0); index >= 0; index = nextModuleDeclaration(tokens,
                index + 1)) {
            Token token = tokens.get(index);
            if (token.type() != TokenType.EXPORT || index + 2 >= tokens.size()
                    || tokens.get(index + 1).type() != TokenType.DEFAULT) {
                continue;
            }
            Token firstExpressionToken = tokens.get(index + 2);
            boolean anonymousClass = firstExpressionToken.type() == TokenType.CLASS && index + 3 < tokens.size()
                    && (tokens.get(index + 3).type() == TokenType.LBRACE
                            || tokens.get(index + 3).type() == TokenType.EXTENDS);
            if (firstExpressionToken.type() == TokenType.FUNCTION
                    || firstExpressionToken.type() == TokenType.CLASS && !anonymousClass
                    || (firstExpressionToken.type() == TokenType.ASYNC && index + 3 < tokens.size()
                            && tokens.get(index + 3).type() == TokenType.FUNCTION)) {
                // A default-exported declaration ends at its body, which the transformer finds by
                // matching braces — that much a delimiter count really can do.
                continue;
            }
            int expressionStart = firstExpressionToken.offset();
            int nextDeclaration = nextModuleDeclaration(tokens, index + 1);
            int boundary = nextDeclaration >= 0 ? tokens.get(nextDeclaration).offset() : sourceCode.length();
            int expressionEnd = anonymousClass
                    ? defaultExportClassEnd(expressionStart, boundary)
                    : defaultExportExpressionEnd(expressionStart, boundary);
            if (expressionEnd < 0) {
                continue;
            }
            int lineEnd = sourceCode.indexOf('\n', expressionEnd);
            if (lineEnd < 0) {
                lineEnd = sourceCode.length();
            }
            String trailingText = sourceCode.substring(expressionEnd, lineEnd).strip();
            if (trailingText.startsWith(";")) {
                trailingText = trailingText.substring(1).strip();
            }
            extents.put(lineIndexOfOffset(sourceCode, token.offset()),
                    new DefaultExportExtent(sourceCode.substring(expressionStart, expressionEnd),
                            lineIndexOfOffset(sourceCode, expressionEnd), trailingText));
        }
        return extents;
    }

    /**
     * A prefix for this module's generated bindings that the module's own source does not use.
     * <p>
     * The transformer declares its bookkeeping bindings in the module's own scope, before EvalRunner hides their
     * runtime metadata. {@code __qjs4jDefaultExport$0} is a legal identifier, so a module that happened to declare it
     * had its value replaced by the transformer's — silently, and only for that one name. Choosing a prefix the source
     * does not contain keeps the generated names out of the author's way whatever the author writes.
     * <p>
     * Whether the source uses the prefix is asked of the identifiers the lexer produces, not of the source text. An
     * identifier may be written with Unicode escapes — {@code __qjs4jDefault
     * Export$0} is the identifier {@code __qjs4jDefaultExport$0} — and a substring search does not see through those,
     * so a module that legally declared the name under an escape was rejected with a syntax error in generated source.
     * The decoded name is the one that has to be avoided, because the decoded name is what the binding is called.
     * <p>
     * After compilation, generated local/capture metadata is renamed to non-JavaScript names by EvalRunner. The exports
     * namespace lives in a private module-environment binding that direct eval does not inherit. This prefix still
     * prevents collisions while parsing the generated source.
     *
     * @return a prefix no identifier in the source begins with
     */
    public String generatedModuleNamePrefix() {
        String prefix = "__qjs4j";
        if (sourceCode == null || (!sourceCode.contains("qjs4j") && !sourceCode.contains("\\u"))) {
            // Neither the text nor an escape in it can decode to a name starting with the prefix.
            return prefix;
        }
        // Null when the source does not tokenise, in which case the text search is all there is —
        // and the compiler is about to reject the source anyway.
        Set<String> identifierNames = moduleIdentifierNames();
        for (int salt = -1; salt < Integer.MAX_VALUE; salt++) {
            String candidate = salt < 0 ? prefix : prefix + salt + "_";
            boolean taken = identifierNames == null
                    ? sourceCode.contains(candidate)
                    : identifierNames.stream().anyMatch(name -> name.startsWith(candidate));
            if (!taken) {
                return candidate;
            }
        }
        return prefix;
    }

    /** Whether a line feed separates two consecutive tokens of {@link #sourceCode}. */
    private boolean lineFeedBetween(Token before, Token after) {
        int lineFeed = sourceCode.indexOf('\n', before.endOffset());
        return lineFeed >= 0 && lineFeed < after.offset();
    }

    /**
     * The zero-based indices of the lines that begin a top-level module declaration.
     * <p>
     * Membership in this set is decided by the lexer, so text that merely looks like a declaration is not one.
     * String-matching {@code import }/{@code export } at the start of a masked line would not do:
     * {@link #maskModuleComments(String)} blanks comments but leaves string and template contents verbatim, so a
     * multi-line template containing a line that reads {@code export const fake = 1;} would produce an export.
     *
     * @return the line indices, or {@code null} when the source cannot be tokenised
     */
    public Set<Integer> moduleDeclarationLineIndices() {
        ModuleDeclarationScan scan = scanTopLevelModuleDeclarations();
        if (scan == null) {
            return null;
        }
        Set<Integer> lineIndices = new HashSet<>();
        int lineIndex = 0;
        int offset = 0;
        for (int declarationOffset : scan.declarationOffsets()) {
            while (offset < declarationOffset && offset < sourceCode.length()) {
                if (sourceCode.charAt(offset) == '\n') {
                    lineIndex++;
                }
                offset++;
            }
            lineIndices.add(lineIndex);
        }
        return lineIndices;
    }

    /**
     * Every identifier name a module's source contains, decoded.
     *
     * @return the names, or null when the source does not tokenise
     */
    Set<String> moduleIdentifierNames() {
        List<Token> tokens = tokens();
        if (tokens == null) {
            return null;
        }
        Set<String> identifierNames = new HashSet<>();
        for (Token token : tokens) {
            if (token.type() == TokenType.IDENTIFIER) {
                identifierNames.add(token.value());
            }
        }
        return identifierNames;
    }

    /**
     * Find the top-level {@code import} and {@code export} declarations in module source, by tokenising it.
     * <p>
     * The transformer downstream is line-oriented: it classifies a line by string-matching
     * {@code import }/{@code export } at its start. That is only sound if a declaration really does start a line, and
     * the engine's own lexer is the only thing that knows whether a given {@code export} is a declaration or three
     * letters inside a template, and whether a {@code /} opens a regular expression or divides. Neither question can be
     * answered by {@link #maskModuleComments(String)}, a hand-written character scanner with no notion of regular
     * expressions at all: {@code /"/; export const v = 20;} would desynchronise its quote state for the rest of the
     * line, and {@code const t = 1; export const v = 15;} would not be recognised as an export at all because the
     * keyword is not first on its line.
     * <p>
     * This does not make module handling a parser: the declaration's <em>contents</em> are still read textually
     * afterwards. What it fixes is which text that is.
     *
     * @return the scan, or {@code null} when the source cannot be tokenised, in which case callers fall back to the
     *         regular expressions
     */
    public ModuleDeclarationScan scanTopLevelModuleDeclarations() {
        if (declarations != null) {
            return declarations;
        }
        if (sourceCode == null || (!sourceCode.contains("import") && !sourceCode.contains("export"))) {
            declarations = new ModuleDeclarationScan(false, false, List.of(), List.of());
            return declarations;
        }
        List<Token> tokens = tokens();
        if (tokens == null) {
            return null;
        }

        boolean hasImportDeclaration = false;
        boolean hasExportDeclaration = false;
        TreeSet<Integer> lineBreakOffsets = new TreeSet<>();
        List<Integer> declarationOffsets = new ArrayList<>();
        for (int index = nextModuleDeclaration(tokens, 0); index >= 0; index = nextModuleDeclaration(tokens,
                index + 1)) {
            Token token = tokens.get(index);
            hasImportDeclaration |= token.type() == TokenType.IMPORT;
            hasExportDeclaration |= token.type() == TokenType.EXPORT;
            declarationOffsets.add(token.offset());

            // A declaration that shares its line with earlier code needs a break in front of it. The transformer's
            // lines end at a line feed, so that is what decides it: a token line also ends at a CR, U+2028 or U+2029,
            // which can be inside a comment between the two tokens.
            if (index > 0 && !lineFeedBetween(tokens.get(index - 1), token)) {
                lineBreakOffsets.add(token.offset());
            }
            // And one behind it, when its end is identifiable and code follows on the same line.
            int endIndex = findModuleDeclarationEnd(tokens, index);
            if (endIndex >= 0 && endIndex + 1 < tokens.size()
                    && !lineFeedBetween(tokens.get(endIndex), tokens.get(endIndex + 1))) {
                lineBreakOffsets.add(tokens.get(endIndex + 1).offset());
            }
        }
        declarations = new ModuleDeclarationScan(hasImportDeclaration, hasExportDeclaration,
                List.copyOf(lineBreakOffsets), List.copyOf(declarationOffsets));
        return declarations;
    }

    List<Token> tokens() {
        if (!tokenized) {
            tokenized = true;
            tokens = tokenize(context, sourceCode);
        }
        return tokens;
    }

    /**
     * The index of the last token of a module declaration whose extent is identifiable without parsing.
     * <p>
     * That is every {@code import} form, and the {@code export} forms that end at a module specifier or at the closing
     * brace of an export clause. {@code export default …} and {@code export <declaration>} are not included: their
     * extent is a declaration body, which is the parser's job, and the transformer's existing multi-line lookahead
     * already handles them.
     *
     * @param tokens
     *            the token list
     * @param start
     *            the index of the {@code import} or {@code export} token
     * @return the index of the declaration's last token, or -1 when it is not identifiable
     */
    static int findModuleDeclarationEnd(List<Token> tokens, int start) {
        boolean isExport = tokens.get(start).type() == TokenType.EXPORT;
        int depth = 0;
        int clauseEnd = -1;
        for (int index = start + 1; index < tokens.size(); index++) {
            Token token = tokens.get(index);
            switch (token.type()) {
                case LBRACE, LPAREN, LBRACKET -> depth++;
                case RBRACE, RPAREN, RBRACKET -> {
                    depth = Math.max(0, depth - 1);
                    if (depth == 0 && token.type() == TokenType.RBRACE && clauseEnd < 0) {
                        // The closing brace of an import/export clause: `{ a, b }`.
                        clauseEnd = index;
                    }
                }
                default -> {
                }
            }
            if (depth != 0) {
                continue;
            }
            if (token.type() == TokenType.STRING && isModuleSpecifierPosition(tokens, start, index)) {
                // The module specifier. Anything after it is a with-clause or a semicolon.
                return skipModuleDeclarationTail(tokens, index);
            }
            if (isExport && clauseEnd == index) {
                // `export { a, b };` with no `from`: the clause closes the declaration unless a
                // `from` follows, which the STRING branch above then picks up.
                if (index + 1 < tokens.size() && tokens.get(index + 1).type() == TokenType.FROM) {
                    continue;
                }
                return skipModuleDeclarationTail(tokens, index);
            }
            if (token.type() == TokenType.SEMICOLON) {
                return index;
            }
            if (isExport && clauseEnd < 0 && index == start + 1 && token.type() != TokenType.MUL
                    && token.type() != TokenType.LBRACE) {
                // `export default …` or `export <declaration>`: not identifiable here.
                return -1;
            }
        }
        return -1;
    }

    /**
     * Whether a character continues a word: a Java identifier part other than U+FEFF, which Java ignores inside an
     * identifier and ECMAScript reads as white space: {@code return}, U+FEFF and {@code /x/} are a keyword and a
     * regular expression.
     */
    static boolean isIdentifierPart(char ch) {
        return ch != '\uFEFF' && Character.isJavaIdentifierPart(ch);
    }

    /** Whether a character is one of ECMAScript's four line terminators. */
    static boolean isLineTerminator(char ch) {
        return ch == '\n' || ch == '\r' || ch == '\u2028' || ch == '\u2029';
    }

    /**
     * Whether a string token is the module specifier of a declaration rather than a module export name.
     * <p>
     * A specifier follows {@code from}, or the {@code import} keyword itself in {@code import 'spec'}. Treating any
     * top-level string as the specifier broke {@code export * as "All" from './m.js'}, whose export name is also a
     * top-level string (ES2022 arbitrary module namespace names).
     *
     * @param tokens
     *            the token list
     * @param start
     *            the index of the {@code import} or {@code export} token
     * @param index
     *            the index of the string token
     * @return true when the string is the module specifier
     */
    static boolean isModuleSpecifierPosition(List<Token> tokens, int start, int index) {
        if (index == start + 1) {
            return tokens.get(start).type() == TokenType.IMPORT;
        }
        return tokens.get(index - 1).type() == TokenType.FROM;
    }

    /**
     * The zero-based index of the line an offset falls on.
     *
     * @param sourceCode
     *            the source
     * @param offset
     *            the offset
     * @return the line index
     */
    static int lineIndexOfOffset(String sourceCode, int offset) {
        int lineIndex = 0;
        for (int index = 0; index < offset && index < sourceCode.length(); index++) {
            if (sourceCode.charAt(index) == '\n') {
                lineIndex++;
            }
        }
        return lineIndex;
    }

    /**
     * The source with every comment and every template literal's text replaced by spaces, line breaks kept: what the
     * line-anchored import and export patterns are matched against. Offsets are unchanged, so a match can be mapped
     * back to the source.
     * <p>
     * Template text is masked as well as comments, so that a line of a template that reads like an import declaration,
     * such as a code generator's output or a CLI's help text, is not loaded as one. A substitution inside a template is
     * code, and is scanned like the rest of the module.
     *
     * @param sourceCode
     *            the module source
     * @return the masked source, the same string when nothing needed masking
     */
    public static String maskModuleComments(String sourceCode) {
        if (sourceCode == null || sourceCode.isEmpty()) {
            return "";
        }
        CommentMask mask = new CommentMask(sourceCode);
        mask.maskCode(0, false);
        return mask.masked == null ? sourceCode : new String(mask.masked);
    }

    /**
     * The span one token occupies in the source it was read from: from its first character to just past its last, its
     * quotes and escapes included, so {@code \u0061s} spans six characters although its value is two.
     *
     * @param tokens
     *            the token list
     * @param index
     *            the index of the token
     * @return the token's location
     */
    public static SourceLocation moduleTokenLocation(List<Token> tokens, int index) {
        Token token = tokens.get(index);
        return new SourceLocation(token.line(), token.column(), token.offset(), token.endOffset());
    }

    /**
     * The span one token occupies in the source it was read from.
     *
     * @param tokens
     *            the token list
     * @param index
     *            the index of the token
     * @param sourceCode
     *            unused: a token records its own end
     * @return the token's location
     * @deprecated use {@link #moduleTokenLocation(List, int)}
     */
    @Deprecated
    public static SourceLocation moduleTokenLocation(List<Token> tokens, int index, String sourceCode) {
        return moduleTokenLocation(tokens, index);
    }

    public static int nextModuleDeclaration(List<Token> tokens, int start) {
        int depth = 0;
        for (int index = start; index < tokens.size(); index++) {
            switch (tokens.get(index).type()) {
                case LPAREN, LBRACKET, LBRACE -> depth++;
                case RPAREN, RBRACKET, RBRACE -> depth = Math.max(0, depth - 1);
                case EXPORT -> {
                    if (depth == 0) {
                        return index;
                    }
                }
                case IMPORT -> {
                    if (depth == 0 && index + 1 < tokens.size()) {
                        TokenType next = tokens.get(index + 1).type();
                        if (next != TokenType.LPAREN && next != TokenType.DOT) {
                            return index;
                        }
                    }
                }
                default -> {
                }
            }
        }
        return -1;
    }

    /**
     * Consume an optional {@code with}/{@code assert} attributes clause and an optional semicolon.
     *
     * @param tokens
     *            the token list
     * @param index
     *            the index of the last token consumed so far
     * @return the index of the declaration's last token
     */
    public static int skipModuleDeclarationTail(List<Token> tokens, int index) {
        int end = index;
        int next = end + 1;
        if (next < tokens.size()
                && ("with".equals(tokens.get(next).value()) || "assert".equals(tokens.get(next).value()))
                && next + 1 < tokens.size() && tokens.get(next + 1).type() == TokenType.LBRACE) {
            int depth = 0;
            for (int scan = next + 1; scan < tokens.size(); scan++) {
                if (tokens.get(scan).type() == TokenType.LBRACE) {
                    depth++;
                } else if (tokens.get(scan).type() == TokenType.RBRACE) {
                    depth--;
                    if (depth == 0) {
                        end = scan;
                        break;
                    }
                }
            }
            next = end + 1;
        }
        if (next < tokens.size() && tokens.get(next).type() == TokenType.SEMICOLON) {
            end = next;
        }
        return end;
    }

    public static List<Token> tokenize(JSContext context, String sourceCode) {
        try {
            Lexer lexer = new Lexer(sourceCode);
            // Reserve space for a short declaration without scaling the initial allocation to a whole file.
            List<Token> result = new ArrayList<>(Math.min(64, sourceCode.length() / 4));
            for (Token token = lexer.nextToken(); token != null
                    && token.type() != TokenType.EOF; token = lexer.nextToken()) {
                result.add(token);
            }
            return result;
        } catch (RuntimeException invalidSource) {
            // The compiler supplies the syntax error. Callers fall back to their textual scan.
            context.clearPendingException();
            return null;
        }
    }

    /**
     * The scanner behind {@link #maskModuleComments(String)}: code, with its strings, comments and templates, where a
     * template substitution is code again.
     */
    private static final class CommentMask {
        private final int length;
        private char[] masked;
        private final String source;

        private CommentMask(String source) {
            this.source = source;
            this.length = source.length();
        }

        private void mask(int from, int to) {
            if (masked == null) {
                masked = source.toCharArray();
            }
            for (int i = from; i < to; i++) {
                if (!isLineTerminator(masked[i])) {
                    masked[i] = ' ';
                }
            }
        }

        /**
         * Scan code from {@code start}; inside a template substitution, stop at its closing brace.
         * <p>
         * A regular expression literal is skipped with its contents kept, so a quote or backtick inside one does not
         * open a string or a template. Whether a slash starts one follows the code before it, as in the lexer: it does
         * after an operator, an opening bracket or a keyword such as {@code return}, and is division after a value. A
         * closing bracket is a value only when it ends an expression: the {@code )} of an {@code if}, {@code while},
         * {@code for} or {@code with} header and the {@code }} of a block are followed by a statement, which a regular
         * expression can start, so each opening bracket records which kind it is.
         *
         * @return the index of the closing brace, or the length when the code runs to the end
         */
        private int maskCode(int start, boolean substitution) {
            BitSet parenthesisIsControlHeader = new BitSet();
            int parenthesisDepth = 0;
            BitSet braceIsBlock = new BitSet();
            int braceDepth = 0;
            boolean regexAllowed = true;
            boolean controlKeyword = false;
            boolean arrow = false;
            String word = null;
            char previous = 0;
            for (int i = start; i < length; i++) {
                char ch = source.charAt(i);
                String currentWord = null;
                boolean currentControlKeyword = false;
                if (ch == '\'' || ch == '"') {
                    i = ModuleSourceText.skipQuotedText(source, i);
                    regexAllowed = false;
                } else if (ch == '`') {
                    i = maskTemplate(i);
                    regexAllowed = false;
                } else if (ch == '{') {
                    boolean block;
                    if (word != null) {
                        // `class A {`, `else {`, `try {`; but `return {` and `typeof {` start an object literal.
                        block = !KEYWORDS_BEFORE_EXPRESSION.contains(word) || "do".equals(word) || "else".equals(word);
                    } else if (previous == 0) {
                        block = !substitution;
                    } else if (previous == ':') {
                        // A label or a `case` in a block; a property value in an object literal.
                        block = braceDepth == 0 ? !substitution : braceIsBlock.get(braceDepth - 1);
                    } else {
                        block = arrow || previous == ';' || previous == '{' || previous == '}' || previous == ')';
                    }
                    braceIsBlock.set(braceDepth++, block);
                    regexAllowed = true;
                } else if (ch == '}') {
                    if (braceDepth == 0 && substitution) {
                        return i;
                    }
                    regexAllowed = braceDepth == 0 || braceIsBlock.get(--braceDepth);
                } else if (ch == '(') {
                    parenthesisIsControlHeader.set(parenthesisDepth++, controlKeyword);
                    regexAllowed = true;
                } else if (ch == ')') {
                    regexAllowed = parenthesisDepth > 0 && parenthesisIsControlHeader.get(--parenthesisDepth);
                } else if (ch == '/' && i + 1 < length && source.charAt(i + 1) == '/') {
                    int end = i + 2;
                    while (end < length && !isLineTerminator(source.charAt(end))) {
                        end++;
                    }
                    mask(i, end);
                    i = end - 1;
                    continue;
                } else if (ch == '/' && i + 1 < length && source.charAt(i + 1) == '*') {
                    int close = source.indexOf("*/", i + 2);
                    int end = close < 0 ? length : close + 2;
                    mask(i, end);
                    i = end - 1;
                    continue;
                } else if (ch == '/') {
                    int end = regexAllowed ? regexLiteralEnd(i) : -1;
                    if (end > 0) {
                        i = end - 1;
                    }
                    regexAllowed = end < 0;
                } else if (Character.isWhitespace(ch) || ch == '\u00A0' || ch == '\uFEFF') {
                    continue;
                } else if (Character.isJavaIdentifierPart(ch)) {
                    int end = i + 1;
                    while (end < length && isIdentifierPart(source.charAt(end))) {
                        end++;
                    }
                    currentWord = source.substring(i, end);
                    boolean propertyName = previous == '.';
                    regexAllowed = !propertyName && KEYWORDS_BEFORE_EXPRESSION.contains(currentWord);
                    currentControlKeyword = !propertyName && (CONTROL_HEADER_KEYWORDS.contains(currentWord)
                            || (controlKeyword && "await".equals(currentWord)));
                    i = end - 1;
                } else {
                    regexAllowed = ch != ']';
                }
                arrow = ch == '>' && previous == '=';
                controlKeyword = currentControlKeyword;
                word = currentWord;
                previous = ch;
            }
            return length;
        }

        /**
         * Mask a template's text from its opening backtick at {@code start}, scanning its substitutions as code.
         *
         * @return the index of the closing backtick, or the length when the template is unterminated
         */
        private int maskTemplate(int start) {
            int i = start + 1;
            while (i < length) {
                char ch = source.charAt(i);
                if (ch == '`') {
                    return i;
                }
                if (ch == '\\') {
                    mask(i, Math.min(i + 2, length));
                    i += 2;
                } else if (ch == '$' && i + 1 < length && source.charAt(i + 1) == '{') {
                    i = maskCode(i + 2, true) + 1;
                } else {
                    mask(i, i + 1);
                    i++;
                }
            }
            return length;
        }

        /**
         * The end of the regular expression literal whose opening slash is at {@code start}, past its flags; -1 when no
         * closing slash follows on the same line, so the slash is not one.
         */
        private int regexLiteralEnd(int start) {
            boolean inClass = false;
            for (int i = start + 1; i < length; i++) {
                char ch = source.charAt(i);
                if (isLineTerminator(ch)) {
                    return -1;
                }
                if (ch == '\\') {
                    i++;
                } else if (ch == '[') {
                    inClass = true;
                } else if (ch == ']') {
                    inClass = false;
                } else if (ch == '/' && !inClass) {
                    int end = i + 1;
                    while (end < length && isIdentifierPart(source.charAt(end))) {
                        end++;
                    }
                    return end;
                }
            }
            return -1;
        }
    }

    /**
     * Where one {@code export default <expression>} ends, and what follows it on its last line.
     *
     * @param expression
     *            the expression's text, exactly as written
     * @param endLineIndex
     *            the zero-based index of the line the expression ends on
     * @param trailingText
     *            the code that followed it on that line, without the terminating semicolon; empty when nothing did
     */
    public record DefaultExportExtent(String expression, int endLineIndex, String trailingText) {
    }

    /**
     * What a token scan found out about a source's top-level module declarations.
     *
     * @param hasImportDeclaration
     *            whether a static {@code import} declaration is present
     * @param hasExportDeclaration
     *            whether an {@code export} declaration is present
     * @param lineBreakOffsets
     *            offsets at which a line break must be inserted so that every declaration occupies whole lines,
     *            ascending and distinct
     */
    public record ModuleDeclarationScan(boolean hasImportDeclaration, boolean hasExportDeclaration,
            List<Integer> lineBreakOffsets, List<Integer> declarationOffsets) {
    }
}
