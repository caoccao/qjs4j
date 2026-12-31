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

package com.caoccao.qjs4j.core;

import com.caoccao.qjs4j.core.iterator.JSGeneratorState;
import com.caoccao.qjs4j.core.iterator.JSIteratorHelper;
import com.caoccao.qjs4j.core.value.JSStackValue;
import com.caoccao.qjs4j.exceptions.JSVirtualMachineException;
import com.caoccao.qjs4j.vm.YieldResult;
import com.caoccao.qjs4j.vm.numeric.YieldLoop;

/**
 * Represents a JavaScript Generator object. Based on QuickJS JS_CLASS_GENERATOR and JSGeneratorData.
 * <p>
 * Supports two modes: - Bytecode generators: created by function* declarations/expressions, execution managed by
 * GeneratorState and the VM - Iterator function generators: simplified mode using an IteratorFunction callback
 * <p>
 * Prototype methods (next, return, throw) are defined on Generator.prototype in JSGlobalObject, not on each instance.
 */
public final class JSGenerator extends JSObject {
    public static final String NAME = "Generator";
    private final JSContext context;
    private boolean done;
    private final JSGeneratorState generatorState;
    private final JSIterator.IteratorFunction iteratorFunction;
    private JSValue returnValue = JSUndefined.INSTANCE;
    private State state;

    /**
     * Create a generator backed by bytecode execution. Used by JSBytecodeFunction.call() for function* generators.
     */
    public JSGenerator(JSContext context, JSGeneratorState generatorState) {
        super(context);
        this.context = context;
        this.generatorState = generatorState;
        this.iteratorFunction = null;
        this.state = State.SUSPENDED_START;
    }

    /**
     * Create a generator with the given iteration logic. Used for manually created generators (fromArray,
     * fromIteratorFunction).
     */
    public JSGenerator(JSContext context, JSIterator.IteratorFunction iteratorFunction) {
        super(context);
        this.context = context;
        this.generatorState = null;
        this.iteratorFunction = iteratorFunction;
        this.state = State.SUSPENDED_START;
    }

    public JSObject completeReturnWithoutResume(JSValue value) {
        JSValue returnValue = value != null ? value : JSUndefined.INSTANCE;
        state = State.COMPLETED;
        done = true;
        if (generatorState != null) {
            generatorState.setCompleted(true);
        }
        return context.createIteratorResult(returnValue, true);
    }

    /**
     * Get the current state of the generator.
     */
    public State getState() {
        return state;
    }

    @Override
    protected boolean hasOrdinaryNamedProperties() {
        return true;
    }

    private boolean isDelegating() {
        return generatorState != null && generatorState.getLastYieldType() == YieldResult.Type.YIELD_STAR;
    }

    /**
     * Generator.prototype.next(value) Based on QuickJS js_generator_next with GEN_MAGIC_NEXT.
     */
    public JSObject next(JSValue value) {
        JSValue result = resumeNext(value);
        return state == State.SUSPENDED_YIELD ? suspendedResult(result) : context.createIteratorResult(result, true);
    }

    private JSValue nextBytecode(JSValue value) {
        if (generatorState.isCompleted()) {
            state = State.COMPLETED;
            return JSUndefined.INSTANCE;
        }

        try {
            JSValue yieldValue = context.getVirtualMachine().executeGeneratorNext(generatorState, value);
            if (generatorState.isAwaitSuspended()) {
                state = State.SUSPENDED_YIELD;
                return JSUndefined.INSTANCE;
            }
            if (generatorState.isCompleted()) {
                state = State.COMPLETED;
                return yieldValue;
            }
            state = State.SUSPENDED_YIELD;
            return yieldValue;
        } catch (RuntimeException e) {
            state = State.COMPLETED;
            generatorState.setCompleted(true);
            recordExecutionError(e);
            throw e;
        }
    }

    private JSValue nextIterator() {
        if (done) {
            state = State.COMPLETED;
            return returnValue;
        }

        JSIterator.IteratorResult result = iteratorFunction.next();

        if (result.done) {
            done = true;
            state = State.COMPLETED;
            returnValue = result.value;
        } else {
            state = State.SUSPENDED_YIELD;
        }
        return result.value == null ? JSUndefined.INSTANCE : result.value;
    }

    /** A suspended numeric loop for the intrinsic synchronous iterator step, or null for ordinary resumption. */
    public YieldLoop prepareYieldLoop() {
        return state == State.SUSPENDED_YIELD && generatorState != null ? YieldLoop.prepare(generatorState) : null;
    }

    private void recordExecutionError(RuntimeException exception) {
        if (context.hasPendingException()) {
            return;
        }
        if (exception instanceof JSVirtualMachineException virtualMachineException
                && virtualMachineException.getJsValue() != null) {
            context.setPendingException(virtualMachineException.getJsValue());
        } else {
            context.throwError(exception.getMessage() == null ? "Generator execution failed" : exception.getMessage());
        }
    }

    private JSObject resumeAbrupt(JSGeneratorState.ResumeKind kind, JSValue value) {
        if (state == State.EXECUTING) {
            context.throwTypeError("Generator is already running");
            return context.createIteratorResult(JSUndefined.INSTANCE, true);
        }
        boolean throwing = kind == JSGeneratorState.ResumeKind.THROW;
        if (state == State.COMPLETED || state == State.SUSPENDED_START || generatorState == null) {
            if (throwing) {
                context.setPendingException(value);
            }
            return completeReturnWithoutResume(throwing ? JSUndefined.INSTANCE : value);
        }

        // Resume through finally blocks and yield* delegates before completing.
        state = State.EXECUTING;
        if (!generatorState.hasSuspendedExecutionState()) {
            generatorState.recordResume(kind, value);
        } else if (!generatorState.hasPendingResumeRecord()) {
            generatorState.setPendingResumeRecord(kind, value);
        }
        try {
            JSValue result = context.getVirtualMachine().executeGenerator(generatorState);
            if (generatorState.isCompleted()) {
                return completeReturnWithoutResume(result);
            }
            state = State.SUSPENDED_YIELD;
            return suspendedResult(result);
        } catch (RuntimeException e) {
            state = State.COMPLETED;
            generatorState.setCompleted(true);
            if (!throwing) {
                throw e;
            }
            if (!context.hasPendingException() && !(e instanceof JSVirtualMachineException)) {
                context.setPendingException(value);
            } else {
                recordExecutionError(e);
            }
            return context.createIteratorResult(JSUndefined.INSTANCE, true);
        }
    }

    private JSValue resumeNext(JSValue value) {
        if (state == State.EXECUTING) {
            context.throwTypeError("Generator is already running");
            return JSUndefined.INSTANCE;
        }

        if (state == State.COMPLETED) {
            return JSUndefined.INSTANCE;
        }

        state = State.EXECUTING;

        if (generatorState != null) {
            return nextBytecode(value);
        } else {
            return nextIterator();
        }
    }

    /**
     * Generator.prototype.return(value) Based on QuickJS js_generator_next with GEN_MAGIC_RETURN.
     */
    public JSObject return_(JSValue value) {
        return resumeAbrupt(JSGeneratorState.ResumeKind.RETURN, value == null ? JSUndefined.INSTANCE : value);
    }

    /**
     * Step the intrinsic next for a synchronous iterator consumer. As in QuickJS JS_IteratorNext, only yield* can
     * return an observable result object. Its done and value properties must be read after resuming the generator.
     *
     * @return the yielded value, or {@link JSIteratorHelper#ITERATOR_DONE} on completion or a pending exception
     */
    public JSStackValue step() {
        JSValue value = resumeNext(JSUndefined.INSTANCE);
        if (state != State.SUSPENDED_YIELD || context.hasPendingException()) {
            return JSIteratorHelper.ITERATOR_DONE;
        }
        if (value instanceof JSObject result && isDelegating()) {
            return JSIteratorHelper.stepValue(context, result);
        }
        return value;
    }

    private JSObject suspendedResult(JSValue value) {
        if (value instanceof JSObject iteratorResult && isDelegating()) {
            return iteratorResult;
        }
        return context.createIteratorResult(value, false);
    }

    /**
     * Generator.prototype.throw(exception) Based on QuickJS js_generator_next with GEN_MAGIC_THROW.
     */
    public JSObject throw_(JSValue exception) {
        return resumeAbrupt(JSGeneratorState.ResumeKind.THROW, exception);
    }

    @Override
    public String toString() {
        return "[object Generator]";
    }

    /**
     * Helper to create a generator from an array.
     */
    public static JSGenerator fromArray(JSContext context, JSArray array) {
        return new JSGenerator(context, JSIterator.arrayValues(context, array));
    }

    /**
     * Helper to create a simple generator from an iterator function.
     */
    public static JSGenerator fromIteratorFunction(JSContext context, JSIterator.IteratorFunction iteratorFunction) {
        return new JSGenerator(context, iteratorFunction);
    }

    /**
     * Generator state matching QuickJS JSGeneratorStateEnum.
     */
    public enum State {
        /** Finished execution */
        COMPLETED,
        /** Currently running */
        EXECUTING,
        /** Created but not yet started */
        SUSPENDED_START,
        /** Suspended at a yield expression */
        SUSPENDED_YIELD
    }
}
