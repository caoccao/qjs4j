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

package com.caoccao.qjs4j.vm.bytecode;

/**
 * An object whose properties are variables of the code in a scope.
 *
 * @param binding
 *            the name of the local that holds the object, which source text cannot name
 * @param kind
 *            what the object is
 */
public record ScopeObject(String binding, Kind kind) {
    /** The prefix of {@link #binding()}, in front of the number of scope objects around the one it names. */
    public static final String LOCAL_PREFIX = "#scope_object_";

    public enum Kind {
        /**
         * The variables that sloppy eval code declares in the parameter list of a function whose body has a variable
         * scope of its own.
         */
        PARAMETER_VARIABLES,
        /** The variables that sloppy eval code declares in a function. */
        VARIABLES,
        /** The object of a {@code with} statement, which a call by name gets as its receiver. */
        WITH
    }
}
