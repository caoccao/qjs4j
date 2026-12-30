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
package com.caoccao.qjs4j.vm.codegen;

import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VirtualMachine;

/**
 * The code of a function from the header of a loop on, as a JVM method that {@link FunctionCompiler} generates. V8 also
 * replaces the code of an activation while it runs a loop.
 */
public abstract class CompiledRegion {
    /**
     * Go on with an activation of the interpreter at the header of the loop.
     *
     * @param frame
     *            the frame, which has the position and the operands where the interpreter goes on afterwards
     * @param jumps
     *            the jumps back until the next poll
     * @return false if the variables do not have the form that the code expects. Nothing has run then.
     */
    public abstract boolean run(VirtualMachine virtualMachine, StackFrame frame, int jumps);
}
