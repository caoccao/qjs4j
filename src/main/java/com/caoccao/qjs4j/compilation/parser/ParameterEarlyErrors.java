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
import com.caoccao.qjs4j.compilation.lexer.JSKeyword;
import com.caoccao.qjs4j.exceptions.JSSyntaxErrorException;

import java.util.*;

final class ParameterEarlyErrors {
    private ParameterEarlyErrors() {
    }

    /**
     * Check the names of the parameters after a directive in the body has made the code strict. As in V8, a name that
     * is short for a property is left out, and so is {@code eval} or {@code arguments} with a default value: the error
     * is then that such parameters do not allow the directive.
     */
    private static void checkNamesForDirective(FunctionParameters functionParameters) {
        List<Pattern> parameters = functionParameters.parameters();
        List<Expression> defaults = functionParameters.defaults();
        for (int i = 0; i < parameters.size(); i++) {
            boolean hasDefault = defaults != null && i < defaults.size() && defaults.get(i) != null;
            checkNamesForDirective(parameters.get(i), hasDefault);
        }
        if (functionParameters.restParameter() != null) {
            checkNamesForDirective(functionParameters.restParameter().getArgument(), false);
        }
    }

    private static void checkNamesForDirective(Pattern pattern, boolean hasDefault) {
        if (pattern instanceof Identifier identifier) {
            String name = identifier.getName();
            if (!hasDefault || !JSKeyword.EVAL.equals(name) && !JSKeyword.ARGUMENTS.equals(name)) {
                checkStrictBindingName(name);
            }
        } else if (pattern instanceof AssignmentPattern assignment) {
            checkNamesForDirective(assignment.getLeft(), true);
        } else if (pattern instanceof RestElement rest) {
            checkNamesForDirective(rest.getArgument(), false);
        } else if (pattern instanceof ArrayPattern array) {
            for (Pattern element : array.getElements()) {
                checkNamesForDirective(element, false);
            }
        } else if (pattern instanceof ObjectPattern object) {
            for (ObjectPatternProperty property : object.getProperties()) {
                if (!property.isShorthand()) {
                    checkNamesForDirective(property.getValue(), false);
                }
            }
            checkNamesForDirective(object.getRestElement(), false);
        }
    }

    private static void checkStrictBindingName(String name) {
        if (JSKeyword.EVAL.equals(name) || JSKeyword.ARGUMENTS.equals(name)) {
            throw new JSSyntaxErrorException("Unexpected eval or arguments in strict mode");
        }
        if (ParserContext.isStrictReservedIdentifierName(name)) {
            throw new JSSyntaxErrorException("Unexpected strict mode reserved word");
        }
    }

    static void rejectDuplicates(FunctionParameters parameters) {
        Set<String> names = new HashSet<>();
        parameters.forEachBoundName(name -> requireNewName(names, name));
    }

    private static void requireNewName(Set<String> names, String name) {
        if (!names.add(name)) {
            throw new JSSyntaxErrorException("Duplicate parameter name not allowed in this context");
        }
    }

    static void validateArrow(ParserContext parserContext, FunctionParameters functionParameters, ASTNode body) {
        // ES2024 15.3.1: the parameters contain neither a YieldExpression nor an AwaitExpression.
        if (functionParameters.contains(ASTNode::containsYield)) {
            throw new JSSyntaxErrorException("Yield expression not allowed in formal parameter");
        }
        if (functionParameters.contains(ASTNode::containsAwait)) {
            throw new JSSyntaxErrorException("Illegal await-expression in formal parameters of async function");
        }
        boolean bodyHasUseStrict = body instanceof BlockStatement blockBody && blockBody.hasUseStrictDirective();
        if (parserContext.strictMode) {
            functionParameters.forEachBoundName(ParameterEarlyErrors::checkStrictBindingName);
        }
        rejectDuplicates(functionParameters);
        if (bodyHasUseStrict && !parserContext.strictMode) {
            // The directive reserves names that were not reserved when the parameters were read.
            checkNamesForDirective(functionParameters);
        }
        if (bodyHasUseStrict && functionParameters.hasNonSimpleParameters()) {
            throw new JSSyntaxErrorException(
                    "Illegal 'use strict' directive in function with non-simple parameter list");
        }
    }

    static void validateFormalsBodyDuplicate(FunctionParameters parameters, Set<String> lexicalNames) {
        if (lexicalNames.isEmpty()) {
            return;
        }
        Set<String> parameterNames = new HashSet<>();
        parameters.forEachBoundName(parameterNames::add);
        // Every lexical declaration counts — class and using as well as let and const — and the message is
        // V8's.
        for (String declaredName : lexicalNames) {
            if (parameterNames.contains(declaredName)) {
                throw DeclarationEarlyErrors.duplicate(declaredName);
            }
        }
    }

    static void validateStrict(ParserContext parserContext, FunctionParameters parameters, Identifier name) {
        if (name != null) {
            checkStrictBindingName(name.getName());
        }
        parameters.forEachBoundName(ParameterEarlyErrors::checkStrictBindingName);
        rejectDuplicates(parameters);
    }
}
