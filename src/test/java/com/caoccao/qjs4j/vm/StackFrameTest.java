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

package com.caoccao.qjs4j.vm;

import com.caoccao.qjs4j.BaseTest;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.opcode.Opcode;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A frame for a function call: its own copies of a bytecode function's arguments and locals, or a native function's
 * arguments as they are.
 */
public class StackFrameTest extends BaseTest {
    @Test
    public void testFrameUsesFunctionValueCaptures() {
        Bytecode bytecode = new Bytecode(new byte[]{(byte) Opcode.RETURN_UNDEF.getCode()}, JSValue.NO_ARGS,
                new String[0], 0);
        JSValue[] captures = {JSNumber.of(1)};
        JSBytecodeFunction function = new JSBytecodeFunction(context, bytecode, "f", 0, captures, null, false, false,
                false, false, true, "function f() { [bytecode] }");
        StackFrame frame = new StackFrame(function, JSUndefined.INSTANCE, JSValue.NO_ARGS, 0, null,
                JSUndefined.INSTANCE, 0);
        assertThat(frame.getVarRef(0)).isSameAs(captures[0]);
        JSValue updated = JSNumber.of(2);
        frame.setVarRef(0, updated);
        assertThat(captures[0]).isSameAs(updated);
        assertThat(frame.getVarRef(1)).isSameAs(JSUndefined.INSTANCE);
        assertThat(frame.caches).isSameAs(function.getTemplate().getCaches());
    }

    @Test
    public void testNativeFunctionFrameAdoptsItsArguments() {
        JSNativeFunction function = new JSNativeFunction(context, "native", 0,
                (context, thisArg, args) -> JSUndefined.INSTANCE);
        JSValue[] args = {JSNumber.of(1), JSNumber.of(2)};
        StackFrame frame = new StackFrame(function, JSUndefined.INSTANCE, args, args.length, null, JSUndefined.INSTANCE,
                0);
        assertThat(frame.getArguments()).isSameAs(args);
        assertThat(frame.getLocals()).isSameAs(args);
        assertThat(frame.bytecode).isNull();
        assertThat(frame.caches).isNull();
        assertThat(frame.getVarRef(0)).isSameAs(JSUndefined.INSTANCE);
        assertThat(frame.instructions).isNull();
        assertThat(frame.getFrameDepth()).isEqualTo(1);
    }
}
