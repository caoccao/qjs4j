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

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Holds function parameters: regular parameters, default values, and optional rest parameter.
 */
public record FunctionParameters(List<Pattern> parameters, List<Expression> defaults, RestParameter restParameter) {
    public int computeDefinedArgCount() {
        if (defaults == null) {
            return parameters.size();
        }
        int count = 0;
        for (int i = 0; i < parameters.size(); i++) {
            if (i < defaults.size() && defaults.get(i) != null) {
                break;
            }
            count++;
        }
        return count;
    }

    public boolean hasNonSimpleParameters() {
        if (restParameter != null) {
            return true;
        }
        if (defaults != null) {
            for (Expression defaultValue : defaults) {
                if (defaultValue != null) {
                    return true;
                }
            }
        }
        if (parameters != null) {
            for (Pattern parameter : parameters) {
                if (!(parameter instanceof Identifier)) {
                    return true;
                }
            }
        }
        return false;
    }

    public boolean bindsName(String name) {
        for (Pattern parameter : parameters) {
            if (parameter.getBoundNames().contains(name)) {
                return true;
            }
        }
        return restParameter != null && restParameter.getArgument().getBoundNames().contains(name);
    }

    /** Whether a pattern, a default value or the rest parameter has what the query asks for. */
    public boolean contains(Predicate<ASTNode> query) {
        for (Pattern parameter : parameters) {
            if (query.test(parameter)) {
                return true;
            }
        }
        if (defaults != null) {
            for (Expression value : defaults) {
                if (value != null && query.test(value)) {
                    return true;
                }
            }
        }
        return restParameter != null && query.test(restParameter);
    }

    /** Visit bound names in source order, including destructuring and rest parameters. */
    public void forEachBoundName(Consumer<String> visitor) {
        for (Pattern parameter : parameters) {
            parameter.getBoundNames().forEach(visitor);
        }
        if (restParameter != null) {
            restParameter.getArgument().getBoundNames().forEach(visitor);
        }
    }
}
