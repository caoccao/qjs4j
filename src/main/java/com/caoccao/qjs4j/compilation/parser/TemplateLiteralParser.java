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

import com.caoccao.qjs4j.utils.StringEscapes;
import com.caoccao.qjs4j.compilation.ast.*;
import com.caoccao.qjs4j.compilation.lexer.Lexer;
import com.caoccao.qjs4j.compilation.lexer.LexerTemplateScanner;
import com.caoccao.qjs4j.compilation.lexer.TokenType;
import com.caoccao.qjs4j.exceptions.JSSyntaxErrorException;

import java.util.ArrayList;
import java.util.List;

/** Parses template segments and their embedded expressions at the original source locations. */
final class TemplateLiteralParser extends GrammarProduction {
    TemplateLiteralParser(ParserContext context) {
        super(context);
    }

    Expression parseTemplateExpression(String template, SourceLocation substitutionLocation, int start, int end) {
        Lexer expressionLexer = Lexer.forTemplateSubstitution(template, substitutionLocation, start, end);
        if (expressionLexer.getSource().codePoints().allMatch(Character::isWhitespace)) {
            throw new JSSyntaxErrorException("Empty template expression");
        }

        // The substitution is part of the enclosing code, parsed by the enclosing parse: it is strict where that is,
        // even through a directive, and sees the private names of the classes around it. Only the grammar parameter
        // of the context it sits in does not carry over: a substitution is Expression[+In], even in a for-in head.
        expressionLexer.setModuleMode(parserContext.moduleMode);
        expressionLexer.setStrictMode(parserContext.strictMode);
        TokenCursor.TokenPosition enclosing = tokens.beginSubstitution(expressionLexer);
        boolean savedInOperatorAllowed = parserContext.inOperatorAllowed;
        parserContext.inOperatorAllowed = true;
        try {
            Expression expression = parserContext.expressions.parseExpression();
            if (!tokens.match(TokenType.EOF)) {
                // More code follows the substitution's expression: V8 expected its closing brace there.
                throw new JSSyntaxErrorException("Missing } in template expression");
            }
            return expression;
        } finally {
            parserContext.inOperatorAllowed = savedInOperatorAllowed;
            tokens.restoreTokenPosition(enclosing);
        }
    }

    TemplateLiteral parseTemplateLiteral(boolean tagged) {
        SourceLocation location = tokens.getLocation();
        String templateStr = tokens.consumeValue();

        List<String> quasis = new ArrayList<>();
        List<String> rawQuasis = new ArrayList<>();
        List<Expression> expressions = new ArrayList<>();

        // The template's text starts after the opening backtick.
        SourceLocation textLocation = new SourceLocation(location.line(), location.column() + 1, location.offset() + 1);
        int textIndex = 0;
        int start = 0;
        while (true) {
            int delimiter = LexerTemplateScanner.nextDelimiter(templateStr, start);
            String rawQuasi = normalizeTemplateLineTerminators(templateStr.substring(start, delimiter));
            rawQuasis.add(rawQuasi);
            String cooked = StringEscapes.template(rawQuasi);
            if (cooked == null && !tagged) {
                throw new JSSyntaxErrorException("Malformed escape sequence in template literal");
            }
            quasis.add(cooked);
            if (delimiter == templateStr.length()) {
                break;
            }
            int expressionStart = delimiter + 2;
            int end = LexerTemplateScanner.expressionEnd(templateStr, expressionStart);
            // Locations are found walking forward from the last substitution, so a template is scanned once.
            textLocation = Lexer.locationAfter(templateStr, textIndex, expressionStart, textLocation);
            textIndex = expressionStart;
            expressions.add(parseTemplateExpression(templateStr, textLocation, expressionStart, end));
            start = end + 1;
        }
        return new TemplateLiteral(quasis, rawQuasis, expressions, location);
    }

    private static String normalizeTemplateLineTerminators(String str) {
        if (str.indexOf('\r') < 0) {
            return str;
        }
        StringBuilder normalized = new StringBuilder(str.length());
        for (int i = 0; i < str.length(); i++) {
            char c = str.charAt(i);
            if (c == '\r') {
                if (i + 1 < str.length() && str.charAt(i + 1) == '\n') {
                    i++;
                }
                normalized.append('\n');
            } else {
                normalized.append(c);
            }
        }
        return normalized.toString();
    }
}
