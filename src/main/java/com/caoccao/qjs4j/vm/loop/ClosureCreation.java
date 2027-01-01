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

package com.caoccao.qjs4j.vm.loop;

import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSFunction;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VarRef;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.function.FunctionTemplate;

import java.util.Arrays;
import java.util.BitSet;

/**
 * Creates a closure. All closures that one place in a loop creates have the same code, the same origin and the same
 * variables from outside of the loop. A batch makes one {@linkplain Model model} with all of that, which no script ever
 * sees. Each closure is a copy of the model that also has the variables of its iteration.
 */
public final class ClosureCreation extends Creation {
    /** Whether the last source is the {@code this} of an arrow function. */
    private final boolean bindsThis;
    /** All variables of the closure, including those it takes from the model. */
    private final int captureCount;
    /** The capture that each source belongs to, in increasing order of capture index. */
    private final int[] captures;
    /**
     * For each of these captures, where the closure in the source has the same variable, or -1 when the source is the
     * value of a variable that no closure has captured before.
     */
    private final int[] shared;

    /**
     * @param sources
     *            the registers of what each capture needs, and of {@code this} if the closure binds it
     * @param captureCount
     *            the length of the model's array of bindings, or zero when it has none
     */
    ClosureCreation(int[] sources, int captureCount, int[] captures, int[] shared, boolean bindsThis) {
        super(sources);
        this.captureCount = captureCount;
        this.captures = captures;
        this.shared = shared;
        this.bindsThis = bindsThis;
    }

    @Override
    public JSValue create(JSContext context, JSValue base, JSValue[] elements) {
        JSBytecodeFunction model = (JSBytecodeFunction) base;
        VarRef[] variables = model.getVarRefs();
        if (captures.length > 0) {
            variables = variables.clone();
            for (int i = 0; i < captures.length; i++) {
                JSValue source = elements[i];
                variables[captures[i]] = shared[i] < 0
                        ? new VarRef(source)
                        : ((JSBytecodeFunction) source).getVarRefs()[shared[i]];
            }
        }
        JSValue thisArg = bindsThis ? elements[elements.length - 1] : model.getCapturedThisArg();
        return model.copyClosure(variables, thisArg);
    }

    @Override
    ClosureCreation from(int[] sources) {
        return new ClosureCreation(sources, captureCount, captures, shared, bindsThis);
    }

    /** The register with the receiver, or a negative number for the receiver of the model. */
    public int receiverRegister() {
        return bindsThis ? sources()[captures.length] : ValueLoopGraph.UNASSIGNED;
    }

    /** The index of the variable in the source closure, or a negative number for a new variable. */
    public int sharedIndex(int source) {
        return shared[source];
    }

    /** The source of a capture, or a negative number for one that comes from the model. */
    public int sourceIndex(int capture) {
        return Arrays.binarySearch(captures, capture);
    }

    /** The number of variables to fill in, or zero when the model already has all of them. */
    public int variablesToFill() {
        return captures.length == 0 ? 0 : captureCount;
    }

    /**
     * Whether a plan can create closures of the code. A generator function makes another object with each closure. A
     * class or code that calls eval keeps more of the frame than its captures, and a function declaration can capture
     * itself.
     */
    static boolean canCreate(FunctionTemplate template) {
        return !template.generator && !template.getAnalysis().hasDirectEvalCall()
                && !template.getCreationScope().isInParameterList() && template.selfCaptureIndex < 0
                && (template.classPrivateSymbols == null || template.classPrivateSymbols.isEmpty());
    }

    /** Create an independent binding from a value on the JVM operand stack. */
    public static VarRef variable(JSValue value) {
        return new VarRef(value);
    }

    /**
     * The closure from which each iteration copies its own.
     *
     * @param code
     *            the constant of the code that creates the closure
     * @param name
     *            the name that the closure gets as it is created, or null
     * @param creator
     *            the inlined function that creates the closure, or null for the function with the loop
     * @param own
     *            the captures that are variables of an iteration
     */
    record Model(JSBytecodeFunction code, String name, InlinedFunction creator,
            BitSet own) implements ValueLoop.Origin {
        private VarRef find(int source, StackFrame frame, VarRef[] outer) {
            if (source >= 0) {
                return frame.getOrCreateLocalVarRef(source);
            }
            int index = -(source + 1);
            return outer != null && index < outer.length ? outer[index] : null;
        }

        @Override
        public JSValue load(ValueLoop.Input input, StackFrame frame, JSValue[] values) {
            VirtualMachine virtualMachine = frame.virtualMachine;
            JSContext context = virtualMachine.context;
            JSFunction outer = creator == null ? frame.getFunction() : creator.find(values);
            if (!(outer instanceof JSBytecodeFunction function) || function.isDirectEvalCode()
                    || function.isEvalDynamicScopeLookupEnabled() || function.getClassPrivateSymbolRemap() != null
                    || creator == null && frame.isDefiningPrivateNameClass() || function.getImportMetaFilename() == null
                    || function.getImportMetaFilename().isEmpty()) {
                return null;
            }
            int[] sources = code.getCaptureSourceInfos();
            VarRef[] variables = sources == null ? null : new VarRef[sources.length];
            for (int i = 0; variables != null && i < variables.length; i++) {
                if (!own.get(i)) {
                    variables[i] = find(sources[i], frame, creator == null ? frame.varRefs : function.getVarRefs());
                    if (variables[i] == null) {
                        return null;
                    }
                }
            }
            JSBytecodeFunction model = creator == null
                    ? code.createClosure(context, function, frame.getThisArg(), frame.getNewTarget(),
                            code.isArrow() ? frame.getDerivedThisRef() : null, JSValue.NO_ARGS, variables)
                    : code.createClosure(context, function, function.getCallReceiver(context, JSUndefined.INSTANCE),
                            function.getCallNewTarget(), null, JSValue.NO_ARGS, variables);
            if (name != null) {
                virtualMachine.setObjectName(model, new JSString(name));
            }
            return model;
        }

        @Override
        public int source() {
            return creator == null ? ValueLoopGraph.UNASSIGNED : creator.source();
        }
    }
}
