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

package com.caoccao.qjs4j.compilation.lexer;

/**
 * Constants for JavaScript keywords and special identifiers.
 */
public final class JSKeyword {
    // Special identifiers with language-level significance
    public static final String ARGUMENTS = "arguments";
    // Contextual keywords
    public static final String AS = "as";
    public static final String ASYNC = "async";
    public static final String AWAIT = "await";
    // Reserved words (ES2024 12.7.2)
    public static final String BREAK = "break";
    public static final String CASE = "case";
    public static final String CATCH = "catch";
    public static final String CLASS = "class";
    public static final String CONST = "const";
    public static final String CONSTRUCTOR = "constructor";
    public static final String CONTINUE = "continue";
    public static final String DEBUGGER = "debugger";
    public static final String DEFAULT = "default";
    public static final String DELETE = "delete";
    public static final String DO = "do";
    public static final String ELSE = "else";
    public static final String ENUM = "enum";
    public static final String EVAL = "eval";
    public static final String EXPORT = "export";
    public static final String EXTENDS = "extends";
    public static final String FALSE = "false";
    public static final String FINALLY = "finally";
    public static final String FOR = "for";
    public static final String FROM = "from";
    public static final String FUNCTION = "function";
    public static final String GET = "get";
    public static final String IF = "if";
    // Strict mode reserved words
    public static final String IMPLEMENTS = "implements";
    public static final String IMPORT = "import";
    public static final String IN = "in";
    public static final String INSTANCEOF = "instanceof";
    public static final String INTERFACE = "interface";
    public static final String LET = "let";
    public static final String NEW = "new";
    public static final String NULL = "null";
    public static final String OF = "of";
    public static final String PACKAGE = "package";
    public static final String PRIVATE = "private";
    public static final String PROTECTED = "protected";
    public static final String PROTOTYPE = "prototype";
    public static final String PUBLIC = "public";
    public static final String RETURN = "return";
    public static final String SET = "set";
    public static final String STATIC = "static";
    public static final String SUPER = "super";
    public static final String SWITCH = "switch";
    public static final String TARGET = "target";
    public static final String THIS = "this";
    public static final String THROW = "throw";
    public static final String TRUE = "true";
    public static final String TRY = "try";
    public static final String TYPEOF = "typeof";
    public static final String UNDEFINED = "undefined";
    // Directive
    public static final String USE_STRICT = "use strict";
    public static final String USING = "using";
    public static final String VAR = "var";
    public static final String VOID = "void";
    public static final String WHILE = "while";
    public static final String WITH = "with";
    public static final String YIELD = "yield";

    private JSKeyword() {
    }
}
