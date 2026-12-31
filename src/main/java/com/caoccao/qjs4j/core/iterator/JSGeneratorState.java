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

package com.caoccao.qjs4j.core.iterator;

import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.value.JSStackValue;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.YieldResult;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Represents the execution state of a generator function. Based on QuickJS JSAsyncFunctionState and JSGeneratorData
 * structures.
 * <p>
 * Generators can be suspended at yield points and resumed later. This class stores all the necessary state to resume
 * execution: - Program counter (where to resume) - Value stack (operands) - Local variables - Generator state
 * (SUSPENDED_START, SUSPENDED_YIELD, EXECUTING, COMPLETED)
 */
public final class JSGeneratorState {
    private static final JSStackValue[] NO_VALUES = new JSStackValue[0];
    private final JSValue[] args;
    private boolean awaitSuspended;
    private final JSBytecodeFunction function;
    // Execution state preserved across yields. Full preservation (program counter, operand stack,
    // locals) is implemented — see saveSuspendedExecutionState / getSuspendedProgramCounter, which
    // VirtualMachine.createExecutionContext restores from.
    private boolean isCompleted;
    private YieldResult lastYieldResult;
    private JSValue lastYieldValue;
    private ResumeKind pendingResumeKind;
    private JSValue pendingResumeValue;
    private boolean resumedFromAwait;
    private final List<ResumeRecord> resumeRecords;
    private JSValue returnCompletionValue;
    private State state;
    private StackFrame suspendedFrame;
    private int suspendedProgramCounter;
    private JSStackValue[] suspendedStackValues;
    private final JSValue thisArg;

    public JSGeneratorState(JSBytecodeFunction function, JSValue thisArg, JSValue[] args) {
        this.function = function;
        this.thisArg = thisArg;
        this.args = args;
        this.state = State.SUSPENDED_START;
        this.isCompleted = false;
        this.resumeRecords = new ArrayList<>();
        this.pendingResumeValue = null;
        this.pendingResumeKind = null;
        this.returnCompletionValue = JSUndefined.INSTANCE;
        this.awaitSuspended = false;
        this.suspendedFrame = null;
        this.suspendedStackValues = null;
        this.suspendedProgramCounter = 0;
    }

    public void clearSuspendedExecutionState() {
        this.resumedFromAwait = false;
        this.suspendedFrame = null;
        this.suspendedProgramCounter = 0;
        this.suspendedStackValues = null;
    }

    public ResumeRecord consumePendingResumeRecord() {
        if (pendingResumeKind == null) {
            return null;
        }
        ResumeRecord resumeRecord = new ResumeRecord(pendingResumeKind, pendingResumeValue);
        pendingResumeKind = null;
        pendingResumeValue = null;
        if (resumedFromAwait) {
            // The VM has restored the operands. Many awaits can follow without replacing this snapshot.
            suspendedStackValues = null;
        }
        return resumeRecord;
    }

    public JSValue[] getArgs() {
        return args;
    }

    public JSBytecodeFunction getFunction() {
        return function;
    }

    /** Materialize the record for an ordinary yield only if a caller requests it. */
    public YieldResult getLastYieldResult() {
        if (lastYieldValue != null) {
            lastYieldResult = new YieldResult(YieldResult.Type.YIELD, lastYieldValue);
            lastYieldValue = null;
        }
        return lastYieldResult;
    }

    public YieldResult.Type getLastYieldType() {
        if (lastYieldValue != null) {
            return YieldResult.Type.YIELD;
        }
        return lastYieldResult == null ? null : lastYieldResult.type();
    }

    public List<ResumeRecord> getResumeRecords() {
        return Collections.unmodifiableList(resumeRecords);
    }

    /**
     * The value of the return completion this generator was carrying the last time it suspended.
     * <p>
     * {@code generator.return(v)} unwinds through the generator's {@code finally} blocks; when one of them yields or
     * awaits, the generator suspends mid-return and must still return {@code v} once that block completes.
     *
     * @return the value being returned
     */
    public JSValue getReturnCompletionValue() {
        return returnCompletionValue;
    }

    public State getState() {
        return state;
    }

    public StackFrame getSuspendedFrame() {
        return suspendedFrame;
    }

    public int getSuspendedProgramCounter() {
        return suspendedProgramCounter;
    }

    public JSStackValue[] getSuspendedStackValues() {
        return suspendedStackValues;
    }

    public JSValue getThisArg() {
        return thisArg;
    }

    public boolean hasPendingResumeRecord() {
        return pendingResumeKind != null;
    }

    public boolean hasSuspendedExecutionState() {
        return suspendedFrame != null && suspendedStackValues != null;
    }

    public boolean isAwaitSuspended() {
        return awaitSuspended;
    }

    public boolean isCompleted() {
        return isCompleted;
    }

    /** Whether an await reaction has taken over this activation from its synchronous caller. */
    public boolean isResumedFromAwait() {
        return resumedFromAwait;
    }

    public void recordResume(ResumeKind kind, JSValue value) {
        resumeRecords.add(new ResumeRecord(kind, value));
    }

    public void resumeAwait(boolean rejected, JSValue value) {
        resumedFromAwait = true;
        setPendingResumeRecord(rejected ? ResumeKind.THROW : ResumeKind.NEXT, value);
    }

    public void saveSuspendedExecutionState(StackFrame frame, int programCounter, JSStackValue[] stackValues) {
        this.suspendedFrame = frame;
        this.suspendedProgramCounter = programCounter;
        this.suspendedStackValues = stackValues;
    }

    public void setAwaitSuspended(boolean awaitSuspended) {
        this.awaitSuspended = awaitSuspended;
    }

    public void setCompleted(boolean completed) {
        this.isCompleted = completed;
        if (completed) {
            this.state = State.COMPLETED;
            clearSuspendedExecutionState();
            pendingResumeKind = null;
            pendingResumeValue = null;
            awaitSuspended = false;
            setLastYieldResult(null);
        }
    }

    public void setLastYieldResult(YieldResult lastYieldResult) {
        this.lastYieldResult = lastYieldResult;
        lastYieldValue = null;
    }

    public void setLastYieldValue(JSValue value) {
        lastYieldResult = null;
        lastYieldValue = value;
    }

    public void setPendingResumeRecord(ResumeKind kind, JSValue value) {
        this.pendingResumeKind = kind;
        this.pendingResumeValue = value;
    }

    public void setReturnCompletionValue(JSValue returnCompletionValue) {
        this.returnCompletionValue = returnCompletionValue;
    }

    public void setState(State state) {
        this.state = state;
    }

    /**
     * Have the function begin in a frame that exists already, as the code of a module does, rather than in one of its
     * own.
     */
    public void suspendAtStart(StackFrame frame) {
        saveSuspendedExecutionState(frame, 0, NO_VALUES);
        setLastYieldResult(new YieldResult(YieldResult.Type.INITIAL_YIELD, JSUndefined.INSTANCE));
    }

    public enum ResumeKind {
        NEXT,
        RETURN,
        THROW
    }

    public record ResumeRecord(ResumeKind kind, JSValue value) {
    }

    /**
     * Generator state constants matching QuickJS JS_GENERATOR_STATE_*
     */
    public enum State {
        /** Execution finished */
        COMPLETED,
        /** Currently executing */
        EXECUTING,
        /** Created but not yet executed (before OP_initial_yield) */
        SUSPENDED_START,
        /** Suspended at a yield point */
        SUSPENDED_YIELD
    }
}
