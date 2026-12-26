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

import com.caoccao.qjs4j.utils.StringEscapes;
import com.caoccao.qjs4j.compilation.ast.*;
import com.caoccao.qjs4j.compilation.lexer.TokenType;
import com.caoccao.qjs4j.exceptions.JSSyntaxErrorException;

import java.util.ArrayList;
import java.util.List;

/** Parses template literals: their text, which the lexer returns in pieces, and the expressions in between. */
final class TemplateLiteralParser extends GrammarProduction {
    TemplateLiteralParser(ParserContext context) {
        super(context);
    }

    private Expression parseSubstitution() {
        // A substitution is Expression[+In], even in the head of a for loop.
        boolean savedInOperatorAllowed = parserContext.inOperatorAllowed;
        parserContext.inOperatorAllowed = true;
        Expression expression = parserContext.expressions.parseExpression();
        parserContext.inOperatorAllowed = savedInOperatorAllowed;
        if (!tokens.match(TokenType.RBRACE)) {
            throw new JSSyntaxErrorException("Missing } in template expression");
        }
        return expression;
    }

    TemplateLiteral parseTemplateLiteral(boolean tagged) {
        SourceLocation location = tokens.getLocation();
        List<String> quasis = new ArrayList<>();
        List<String> rawQuasis = new ArrayList<>();
        List<Expression> expressions = new ArrayList<>();
        while (true) {
            String rawQuasi = normalizeTemplateLineTerminators(tokens.current().value());
            rawQuasis.add(rawQuasi);
            String cooked = StringEscapes.template(rawQuasi);
            if (cooked == null && !tagged) {
                throw new JSSyntaxErrorException("Malformed escape sequence in template literal");
            }
            quasis.add(cooked);
            if (tokens.consumeIf(TokenType.TEMPLATE_TAIL)) {
                return new TemplateLiteral(quasis, rawQuasis, expressions, location);
            }
            tokens.advance();
            expressions.add(parseSubstitution());
            // Only now is it known that the brace ends the substitution, so that text follows it.
            tokens.continueTemplate();
        }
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
