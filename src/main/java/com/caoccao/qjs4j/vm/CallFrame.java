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

import com.caoccao.qjs4j.core.JSFunction;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;

/**
 * What the call stack knows about a running function, whoever runs it: the function, its receiver, its caller and the
 * instruction that it has got to. Error messages, stack traces and the legacy accessors of functions need no more.
 */
public abstract sealed class CallFrame permits CompiledFrame, StackFrame {
    /** The frame below, or null for the first one and while the frame is not running. */
    CallFrame caller;
    final int frameDepth;
    final JSFunction function;
    private final JSValue newTarget;
    /** The program counter of the instruction this frame is executing, or executed last. */
    public int pc;
    /**
     * The value of {@code this}, or null where only {@link StackFrame#getDerivedThisRef()} can tell: before
     * {@code super()} has returned in a derived constructor, and in the arrow functions and eval code that started
     * inside one before that.
     */
    public JSValue thisArg;

    CallFrame(JSFunction function, JSValue thisArg, JSValue newTarget, CallFrame caller, int frameDepth) {
        this.function = function;
        this.thisArg = thisArg;
        this.newTarget = newTarget;
        this.caller = caller;
        this.frameDepth = frameDepth;
    }

    /**
     * What the legacy {@code arguments} accessor of the function shows: the arguments of the call, with the present
     * values of the parameters that no closure has captured.
     */
    public abstract JSValue[] copyLegacyArguments();

    /** The code of the function, or null for a native call. */
    public abstract Bytecode getBytecode();

    /**
     * The frame below on the call stack: that of the code that called this frame's function or resumed its generator.
     *
     * @return the frame, or null for the first one and for a frame that is not running
     */
    public final CallFrame getCaller() {
        return caller;
    }

    public final int getFrameDepth() {
        return frameDepth;
    }

    public final JSFunction getFunction() {
        return function;
    }

    public final JSValue getNewTarget() {
        return newTarget;
    }

    public final int getProgramCounter() {
        return pc;
    }

    /** The value of {@code this}, or undefined where a derived constructor has none yet. */
    public final JSValue getThisArg() {
        return thisArg != null ? thisArg : JSUndefined.INSTANCE;
    }

    /**
     * Whether a native function called this frame's function. That one has no caller for the legacy {@code caller}
     * accessor then.
     */
    public abstract boolean isEnteredThroughNative();

    static int depthAbove(CallFrame caller) {
        return caller == null ? 1 : caller.frameDepth + 1;
    }

    static int depthOf(CallFrame frame) {
        return frame == null ? 0 : frame.frameDepth;
    }
}
