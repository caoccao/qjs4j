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

package com.caoccao.qjs4j.core;

/** The argument layout a callback accepts after all operands have been evaluated. */
public enum CallingConvention {
    /** Ordinary callbacks receive their own argument array and a native call frame. */
    CALLBACK,
    /** A guarded call can consume the leading operands directly. */
    DIRECT,
    /** Forward the first argument as this and the remaining arguments to the receiver. */
    FORWARD,
    /** Ignore all supplied arguments. */
    NULLARY,
    /** A number can be passed and returned without boxing. */
    UNARY_NUMBER
}
