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

package com.caoccao.qjs4j.core.value;

/**
 * The class that a private method or accessor belongs to. V8 checks once for an object whether it has all of them, so
 * its errors name the class instead of the method.
 *
 * @param className
 *            the name of the class for the errors
 * @param isStatic
 *            whether the constructor has it instead of the instances
 */
public record PrivateMethodOwner(String className, boolean isStatic) {
}
