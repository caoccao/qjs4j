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

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Parameter access shared by ordinary and arrow functions. */
public interface FunctionNode {
    FunctionParams getFunctionParams();

    /** Every name that the parameter list binds, those of patterns and of the rest parameter included. */
    default Set<String> getParameterNames() {
        Set<String> paramNames = new HashSet<>();
        getFunctionParams().forEachBoundName(paramNames::add);
        return paramNames;
    }

    default List<Pattern> getParams() {
        return getFunctionParams().params();
    }

    default RestParameter getRestParameter() {
        return getFunctionParams().restParameter();
    }
}
