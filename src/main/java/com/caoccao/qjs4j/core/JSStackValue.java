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

/**
 * Base class of the values the VM stores on its operand stack: JavaScript values ({@link JSValue}) and internal markers
 * ({@link JSCatchOffset}, {@link JSInternalValue}).
 * <p>
 * The roots of the value hierarchy are classes, not interfaces, because the operand stack, locals, arguments and
 * property values are arrays of them. From JDK 21 on, C2 does not trust a declared interface type, so every store into
 * an interface-typed array needs a run-time type check that speculates on the stored class and deoptimizes when a new
 * class arrives. With a class as the element type, a store needs no check.
 */
public abstract sealed class JSStackValue permits JSValue, JSCatchOffset, JSInternalValue {
}
