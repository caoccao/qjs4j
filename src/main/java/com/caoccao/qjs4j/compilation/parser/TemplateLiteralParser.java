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
    TemplateLiteralParser(ParserContext parserContext) {
        super(parserContext);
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
                throw new JSSyntaxErrorException(StringEscapes.describeInvalidEscape(rawQuasi));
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

    private static String normalizeTemplateLineTerminators(String string) {
        if (string.indexOf('\r') < 0) {
            return string;
        }
        StringBuilder normalized = new StringBuilder(string.length());
        for (int i = 0; i < string.length(); i++) {
            char character = string.charAt(i);
            if (character == '\r') {
                if (i + 1 < string.length() && string.charAt(i + 1) == '\n') {
                    i++;
                }
                normalized.append('\n');
            } else {
                normalized.append(character);
            }
        }
        return normalized.toString();
    }
}
