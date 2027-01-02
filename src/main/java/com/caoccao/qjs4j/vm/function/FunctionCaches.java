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

package com.caoccao.qjs4j.vm.function;

import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSObject;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.property.GlobalVariableCache;
import com.caoccao.qjs4j.core.property.InstanceOfCache;
import com.caoccao.qjs4j.core.property.JSPropertyCache;
import com.caoccao.qjs4j.core.value.JSCatchOffset;
import com.caoccao.qjs4j.core.value.JSInternalValue;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.bytecode.BytecodeOperands;
import com.caoccao.qjs4j.vm.Interpreter;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.codegen.CompiledFunction;
import com.caoccao.qjs4j.vm.codegen.FunctionProfile;
import com.caoccao.qjs4j.vm.loop.CallbackLoop;
import com.caoccao.qjs4j.vm.loop.CallLoop;
import com.caoccao.qjs4j.vm.loop.GeneralValueLoop;
import com.caoccao.qjs4j.vm.loop.LoopCode;
import com.caoccao.qjs4j.vm.loop.ValueLoop;
import com.caoccao.qjs4j.vm.numeric.NumericCallback;
import com.caoccao.qjs4j.vm.numeric.NumericLoop;
import com.caoccao.qjs4j.vm.numeric.NumericLoopDecoder;
import com.caoccao.qjs4j.vm.numeric.NumericRecursion;
import com.caoccao.qjs4j.vm.numeric.YieldLoop;
import com.caoccao.qjs4j.vm.opcode.OpcodeCodes;

import java.util.BitSet;

/**
 * Execution caches shared by a function template and its closures. Names are indexed by atom. Stack markers, object
 * bindings and decoded sequences are indexed by instruction position. Each array is allocated only when its first
 * instruction executes.
 */
public final class FunctionCaches {
    private static final int CLIMB_INTERVAL = 256;
    /** The backward jumps after which an activation polls that expects to go on in a plan. */
    private static final int EARLY_JUMPS = 2;
    /**
     * The jumps of the interpreter that a loop in a plan of its own counts as. A plan for the loop around it saves what
     * it takes to start and to leave the inner one, and that does not depend on how long the inner one runs.
     */
    private static final int JUMPS_PER_LOOP = 4;
    /**
     * The jumps until the next poll if a function has several loops and no plan has run. A loop with others inside
     * often makes the same number of jumps in each iteration. If that number divided this one, every poll would find
     * the same loop, and the one with a plan for all of them would never have its turn. So this is a prime number.
     */
    private static final int JUMPS_WITHOUT_PLAN = 251;
    /**
     * How often the end of a loop lets the loop around it look for a plan, as long as that finds none. After that, it
     * does so once in {@link #CLIMB_INTERVAL} times.
     */
    private static final int MAX_CLIMBS = 32;
    /** More than any loop needs to be worth a plan. */
    private static final int MAX_INNER_JUMPS = 1 << 24;
    private static final int MAX_LOOP_BALANCE = 8;
    /** DUP, GET_FIELD name, PUT_LOC local. */
    public static final int OBJECT_BINDING_SIZE = 1 + OpcodeCodes.SIZE_I32 + OpcodeCodes.SIZE_U16;
    /**
     * The operations that an activation in the interpreter stands for when a function has to show that it is worth
     * generated code. That code takes some milliseconds until it is any faster, because the JVM interprets it at first.
     */
    private static final int OPERATIONS_PER_ACTIVATION = 64;
    /** The same for an interval of a loop that has no plan. */
    private static final int OPERATIONS_PER_POLL = 16 * Interpreter.BACKWARD_JUMPS_PER_POLL;
    /** The iterations that take the interpreter longer than a plan with everything around it. */
    private static final int WORTHWHILE_ITERATIONS = 8;
    private final Bytecode bytecode;
    /** The loops of built-ins that call a function with this code, or null. */
    private CallbackLoop callbackLoops;
    /** Whether the interpreter polls for the loop around one that has ended. */
    private boolean climbing;
    /** How often the end of a loop still lets the loop around it look for a plan. */
    private int climbs = MAX_CLIMBS;
    private int concatenationCount;
    /** The additions that have concatenated strings, by instruction position, or null before the first one. */
    private BitSet concatenations;
    /** A {@link ConstructorBody}, FALSE for code that has none, or null before the first construction. */
    private Object constructorBody;
    private JSPropertyCache[] defineFieldCaches;
    /** The backward jumps before the first poll of an activation. */
    private int firstPoll = Interpreter.BACKWARD_JUMPS_PER_POLL;
    /** The operations that the activations and the loops without a plan stand for until there is generated code. */
    private long functionWork;
    /** The sampled loops whose only plan is a {@link GeneralValueLoop}. A function has few of them. */
    private GeneralLoop generalLoops;
    private JSPropertyCache[] getFieldCaches;
    private GlobalVariableCache[] globalVariableCaches;
    /** What the loops that have ended in their plans since a loop around them last asked count as. */
    private int innerJumps;
    /** Positive as long as the plans of the loops do well. */
    private int loopBalance;
    /** Whether the plan of a loop has done well in the last interval. */
    private boolean loopProgress;
    private long loopWork;
    /** The jumps between two polls without a plan, or 0 before the first one. */
    private int pollWithoutPlan;
    private FunctionProfile profile;
    private JSPropertyKey[] propertyKeyCache;
    private JSPropertyCache[] putFieldCaches;
    private Object[] siteData;
    /** See {@link #skipsHoles}. */
    private boolean skipsHoles;
    /** The ends of loops since {@link #climbs} has run out. */
    private int unclimbed;

    FunctionCaches(Bytecode bytecode) {
        this.bytecode = bytecode;
    }

    /** Whether a loop around one that has ended is likely to have a plan for both. */
    public boolean canClimb() {
        return climbs > 0;
    }

    /**
     * Whether the interpreter should poll at the next jump, because a loop has ended in its plan. That jump belongs to
     * the loop around it if there is one. V8 also goes on to optimize an outer loop once the inner one is hot.
     */
    public boolean climb() {
        innerJumps = Math.min(innerJumps + JUMPS_PER_LOOP, MAX_INNER_JUMPS);
        if (climbs > 0) {
            climbs--;
        } else if (++unclimbed < CLIMB_INTERVAL) {
            return false;
        }
        unclimbed = 0;
        climbing = true;
        return true;
    }

    /** Let the function run in the interpreter for a while before it gets its code again. */
    public void coolDown() {
        functionWork /= 2;
        loopWork /= 2;
    }

    /** Count an activation in the interpreter. Return the code that runs this one, or null. */
    public CompiledFunction countActivation(VirtualMachine virtualMachine, JSBytecodeFunction function) {
        functionWork += OPERATIONS_PER_ACTIVATION;
        if (functionWork < virtualMachine.loopCompilationThreshold) {
            return null;
        }
        return getProfile().compile(virtualMachine, function);
    }

    /** The number of additions that have concatenated strings. A plan decoded with fewer can assume too much. */
    public int countConcatenations() {
        return concatenationCount;
    }

    /** Count jumps back that generated code has made in place of the interpreter. */
    public void countJumps(int jumps) {
        innerJumps = Math.min(innerJumps + jumps, MAX_INNER_JUMPS);
    }

    /** Keep each opcode's hit profile separate for C2. Only first use of a name takes this shared path. */
    private JSPropertyCache createFieldCache(JSPropertyCache[] caches, int atomIndex,
            JSPropertyCache.Operation operation) {
        JSPropertyCache cache = new JSPropertyCache(getPropertyKey(atomIndex), operation);
        caches[atomIndex] = cache;
        return cache;
    }

    private JSPropertyCache.Bindings decodeObjectBindings(int start, JSObject source) {
        byte[] code = bytecode.getInstructions();
        int end = start;
        while (end <= code.length - OBJECT_BINDING_SIZE && code[end] == OpcodeCodes.DUP
                && code[end + 1] == OpcodeCodes.GET_FIELD
                && code[end + 1 + OpcodeCodes.SIZE_I32] == OpcodeCodes.PUT_LOC) {
            end += OBJECT_BINDING_SIZE;
        }
        if (end == start) {
            return null;
        }
        int count = (end - start) / OBJECT_BINDING_SIZE;
        JSPropertyCache[] fields = new JSPropertyCache[count];
        int[] locals = new int[count];
        for (int i = 0; i < count; i++, start += OBJECT_BINDING_SIZE) {
            fields[i] = getFieldReadCache(bytecode.readI32(start + 2));
            locals[i] = bytecode.readU16(start + 2 + OpcodeCodes.SIZE_I32);
        }
        return new JSPropertyCache.Bindings(source, fields, locals);
    }

    private YieldLoop.Plan decodeYieldLoop(int resume) {
        YieldLoop.Plan plan = YieldLoop.Plan.decode(bytecode, resume);
        if (plan != null) {
            siteData()[resume - 1] = plan;
        }
        return plan;
    }

    /** A failed numeric guard can be temporary. Avoid trying the same plan at every poll in a non-numeric loop. */
    public void deferLoop(int jump) {
        if (siteData != null && siteData[jump] instanceof LoopFeedback feedback) {
            feedback.missed = true;
            feedback.skip = LoopFeedback.RETRY_SAMPLES;
        }
    }

    /** A speculative read must leave a cold cache untouched until normal dispatch reaches the instruction. */
    public JSPropertyCache findFieldReadCache(int atomIndex) {
        JSPropertyCache[] caches = getFieldCaches;
        return caches != null && atomIndex >= 0 && atomIndex < caches.length ? caches[atomIndex] : null;
    }

    public JSPropertyCache findFieldWriteCache(int atomIndex) {
        JSPropertyCache[] caches = putFieldCaches;
        return caches != null && atomIndex >= 0 && atomIndex < caches.length ? caches[atomIndex] : null;
    }

    private GeneralLoop findGeneralLoop(int jump) {
        GeneralLoop loop = generalLoops;
        while (loop != null && loop.jump != jump) {
            loop = loop.next;
        }
        return loop;
    }

    public JSPropertyCache.Bindings findObjectBindings(int pc) {
        return siteData != null && siteData[pc] instanceof JSPropertyCache.Bindings bindings ? bindings : null;
    }

    /**
     * The loop of a built-in that calls a function with this code.
     *
     * @param template
     *            the template that has these caches
     */
    public CallbackLoop getCallbackLoop(CallbackLoop.Form form, boolean reverse, boolean hasReceiver, boolean numeric,
            FunctionTemplate template) {
        for (CallbackLoop loop = callbackLoops; loop != null; loop = loop.next) {
            if (loop.isLike(form, reverse, hasReceiver, numeric)) {
                return loop;
            }
        }
        callbackLoops = new CallbackLoop(form, reverse, hasReceiver, numeric, template, callbackLoops);
        return callbackLoops;
    }

    /**
     * Only decode the general path when unboxed execution is unavailable or a guard has failed. Return null for an
     * interval that the interpreter runs alone, so that it need not leave its loop.
     */
    public CallLoop getCallLoop(int header, int jump) {
        if (siteData == null || !(siteData[jump] instanceof LoopFeedback feedback)) {
            return null;
        }
        if (feedback.plan != null && !feedback.missed) {
            return null;
        }
        if (!feedback.decodedCalls) {
            feedback.calls = CallLoop.decode(bytecode, header, jump, this, new ValueLoop.Doubts());
            feedback.decodedCalls = true;
        }
        return feedback.calls == null || feedback.calls.waits(this) ? null : feedback.calls;
    }

    /**
     * The {@link JSCatchOffset} the {@code CATCH} instruction at {@code pc} pushes, created once per instruction.
     *
     * @param pc
     *            the instruction's program counter
     * @return the shared marker
     */
    public JSCatchOffset getCatchOffsetMarker(int pc) {
        Object[] sites = siteData();
        if (sites[pc] instanceof JSCatchOffset existing) {
            return existing;
        }
        int operand = bytecode.readI32(pc + 1);
        int target = pc + OpcodeCodes.SIZE_I32 + (operand & ~BytecodeOperands.CATCH_FINALLY_FLAG);
        JSCatchOffset marker = new JSCatchOffset(target, (operand & BytecodeOperands.CATCH_FINALLY_FLAG) != 0);
        sites[pc] = marker;
        return marker;
    }

    /**
     * The decoded code of a constructor.
     *
     * @param function
     *            any function with this code
     * @return the decoded code, or null when it does more than store values
     */
    ConstructorBody getConstructorBody(JSBytecodeFunction function) {
        if (constructorBody == null) {
            ConstructorBody body = ConstructorBody.decode(function);
            constructorBody = body == null ? Boolean.FALSE : body;
        }
        return constructorBody instanceof ConstructorBody body ? body : null;
    }

    /**
     * The inline cache of a {@code DEFINE_FIELD} name.
     *
     * @param atomIndex
     *            the atom index of the name
     * @return the cache
     */
    public JSPropertyCache getFieldDefinitionCache(int atomIndex) {
        if (defineFieldCaches == null) {
            defineFieldCaches = new JSPropertyCache[bytecode.getAtoms().length];
        }
        JSPropertyCache cache = defineFieldCaches[atomIndex];
        return cache != null ? cache : createFieldCache(defineFieldCaches, atomIndex, JSPropertyCache.Operation.DEFINE);
    }

    /**
     * The inline cache of a {@code GET_FIELD} or {@code GET_FIELD2} name.
     *
     * @param atomIndex
     *            the atom index of the name
     * @return the cache
     */
    public JSPropertyCache getFieldReadCache(int atomIndex) {
        if (getFieldCaches == null) {
            getFieldCaches = new JSPropertyCache[bytecode.getAtoms().length];
        }
        JSPropertyCache cache = getFieldCaches[atomIndex];
        return cache != null ? cache : createFieldCache(getFieldCaches, atomIndex, JSPropertyCache.Operation.GET);
    }

    /**
     * The inline cache of a {@code PUT_FIELD} name.
     *
     * @param atomIndex
     *            the atom index of the name
     * @return the cache
     */
    public JSPropertyCache getFieldWriteCache(int atomIndex) {
        if (putFieldCaches == null) {
            putFieldCaches = new JSPropertyCache[bytecode.getAtoms().length];
        }
        JSPropertyCache cache = putFieldCaches[atomIndex];
        return cache != null ? cache : createFieldCache(putFieldCaches, atomIndex, JSPropertyCache.Operation.PUT);
    }

    /**
     * The backward jumps that an activation makes before its first poll, at which a loop can go on in its plan. If the
     * plans have done well lately, that is soon. Every activation asks. The methods that start one are so large that C2
     * reacts to each line in them, so this has to be no more than a field.
     */
    public int getFirstPoll() {
        return firstPoll;
    }

    /**
     * The inline cache of a name the code looks up in the global scope.
     *
     * @param atomIndex
     *            the atom index of the name
     * @return the cache
     */
    public GlobalVariableCache getGlobalVariableCache(int atomIndex) {
        if (globalVariableCaches == null) {
            globalVariableCaches = new GlobalVariableCache[bytecode.getAtoms().length];
        }
        GlobalVariableCache cache = globalVariableCaches[atomIndex];
        if (cache == null) {
            cache = new GlobalVariableCache(bytecode.getAtom(atomIndex));
            globalVariableCaches[atomIndex] = cache;
        }
        return cache;
    }

    /** Each instanceof instruction remembers its own constructor layout. */
    public InstanceOfCache getInstanceOfCache(int pc, JSContext context) {
        Object[] sites = siteData();
        if (sites[pc] instanceof InstanceOfCache cache) {
            return cache;
        }
        InstanceOfCache cache = new InstanceOfCache(context);
        sites[pc] = cache;
        return cache;
    }

    /** A final RETURN has no other site data. Remember unsupported bodies as well as successful decodes. */
    public NumericCallback.Plan getNumericCallback() {
        if (!NumericLoopDecoder.isCallbackCandidate(bytecode)) {
            return null;
        }
        int pc = bytecode.getLength() - 1;
        Object[] sites = siteData();
        if (sites[pc] == null) {
            NumericCallback.Plan plan = NumericLoopDecoder.decodeCallback(bytecode);
            sites[pc] = plan == null ? Boolean.FALSE : plan;
            return plan;
        }
        return sites[pc] instanceof NumericCallback.Plan plan ? plan : null;
    }

    /** The recursive evaluator has already matched a leading GET_LOC, so its slot is free for the decoded arms. */
    public NumericRecursion getNumericRecursion() {
        Object[] sites = siteData();
        if (sites[0] instanceof NumericRecursion plan) {
            return plan;
        }
        NumericRecursion plan = new NumericRecursion(bytecode);
        sites[0] = plan;
        return plan;
    }

    /** The named bindings after TO_OBJECT and DROP, or null if the pattern starts with other instructions. */
    public JSPropertyCache.Bindings getObjectBindings(int pc, JSObject source) {
        Object[] sites = siteData;
        if (sites != null && sites[pc] instanceof JSPropertyCache.Bindings bindings) {
            return bindings;
        }
        JSPropertyCache.Bindings bindings = decodeObjectBindings(pc + 2, source);
        if (bindings != null) {
            siteData()[pc] = bindings;
        }
        return bindings;
    }

    /** The backward jumps before the next poll after one that has run no plan. */
    public int getPollWithoutPlan() {
        if (pollWithoutPlan == 0) {
            pollWithoutPlan = LoopCode.findLoops(bytecode, 0, bytecode.getLength(), -1).size() > 1
                    ? JUMPS_WITHOUT_PLAN
                    : Interpreter.BACKWARD_JUMPS_PER_POLL;
        }
        return pollWithoutPlan;
    }

    /** What the generated code of the function depends on. */
    public FunctionProfile getProfile() {
        if (profile == null) {
            profile = new FunctionProfile(bytecode, this);
        }
        return profile;
    }

    /**
     * Get a cached JSPropertyKey for the given atom index. Avoids allocating a new JSPropertyKey on every
     * GET_FIELD/PUT_FIELD opcode.
     */
    public JSPropertyKey getPropertyKey(int atomIndex) {
        if (propertyKeyCache == null) {
            propertyKeyCache = new JSPropertyKey[bytecode.getAtoms().length];
        }
        JSPropertyKey key = propertyKeyCache[atomIndex];
        if (key == null) {
            key = JSPropertyKey.fromString(bytecode.getAtom(atomIndex));
            propertyKeyCache[atomIndex] = key;
        }
        return key;
    }

    /**
     * The return-address marker the {@code GOSUB} instruction at {@code pc} pushes, created once per instruction.
     *
     * @param pc
     *            the instruction's program counter
     * @param returnAddress
     *            the program counter its {@code RET} returns to
     * @return the shared marker
     */
    public JSInternalValue getReturnAddressMarker(int pc, int returnAddress) {
        Object[] sites = siteData();
        if (sites[pc] instanceof JSInternalValue existing) {
            return existing;
        }
        JSInternalValue marker = new JSInternalValue(returnAddress);
        sites[pc] = marker;
        return marker;
    }

    /** The YIELD instruction owns the decoded back edge. Its continuation can be a separate cache site. */
    public YieldLoop.Plan getYieldLoop(int resume) {
        Object[] sites = siteData;
        if (sites != null && resume > 0 && resume <= sites.length && sites[resume - 1] instanceof YieldLoop.Plan plan) {
            return plan;
        }
        return decodeYieldLoop(resume);
    }

    /** Whether generated code runs the loops of the function, or will soon. */
    public boolean hasCode(VirtualMachine virtualMachine) {
        return profile != null
                ? profile.hasCode(virtualMachine)
                : virtualMachine.codeRealm != null && virtualMachine.loopCompilationThreshold != Long.MAX_VALUE;
    }

    /** Whether the addition at an instruction position has concatenated strings. */
    public boolean hasConcatenation(int pc) {
        return concatenations != null && concatenations.get(pc);
    }

    /** Whether the interpreter polls for the loop around one that has ended. */
    public boolean isClimbing() {
        return climbing;
    }

    /** Note that a loop with others inside runs in a plan, or is going to. It is worth letting it have its turn. */
    public void keepClimbing() {
        climbs = MAX_CLIMBS;
    }

    /** Note that the code {@linkplain #skipsHoles leaves out holes}. */
    public void markSkipsHoles() {
        skipsHoles = true;
    }

    /**
     * Note how far a plan has gone, which tells whether the next activation should start one soon. That is good for
     * generated code and for loops that are shorter than a poll interval. A longer loop in another plan gains little
     * from it. It gets no early start, because the short batches that come with it can lead HotSpot to compile parts of
     * the plan on their own, which C2 does not inline any more.
     *
     * @param count
     *            the number of iterations, or a negative number if there is no plan or it did not apply
     * @param generated
     *            whether the plan has generated code
     */
    public void observeLoop(int count, boolean generated) {
        if (count == 0 && loopProgress || count < -1) {
            // The loop has ended where an interval did, which says nothing about the plan, or the plan has told
            // already.
            loopProgress = false;
            return;
        }
        loopProgress = count >= WORTHWHILE_ITERATIONS;
        if (loopProgress && profile != null) {
            profile.notePlan();
        }
        if (count >= Interpreter.BACKWARD_JUMPS_PER_POLL && !generated) {
            loopBalance = -MAX_LOOP_BALANCE;
        } else if (count >= WORTHWHILE_ITERATIONS) {
            loopBalance = Math.min(loopBalance + 2, MAX_LOOP_BALANCE);
        } else {
            loopBalance = Math.max(loopBalance - 1, -MAX_LOOP_BALANCE);
        }
        firstPoll = loopBalance > 0 ? EARLY_JUMPS : Interpreter.BACKWARD_JUMPS_PER_POLL;
    }

    /** Note that a loop has no numeric plan. If its calls run in another one, that plan tells how it does. */
    public void observeMissingPlan(int jump) {
        if (siteData == null || !(siteData[jump] instanceof LoopFeedback feedback) || feedback.calls == null
                || feedback.calls.values == null) {
            observeLoop(-1, false);
        }
    }

    /** Have the next activation or continuation poll early, because generated code leaves a loop to a plan. */
    public void pollSoon() {
        firstPoll = EARLY_JUMPS;
    }

    /** Remember that an addition concatenates strings, as V8 collects feedback for its compilers. */
    public void recordConcatenation(int pc) {
        if (concatenations == null) {
            concatenations = new BitSet(pc + 1);
        }
        if (!concatenations.get(pc)) {
            concatenations.set(pc);
            concatenationCount++;
        }
    }

    /**
     * Go on with a loop that no plan runs in the generated code of its function.
     *
     * @return false if there is none. Otherwise the frame has the position where the interpreter goes on.
     */
    public boolean runRegion(StackFrame frame) {
        if (loopWork < frame.virtualMachine.loopCompilationThreshold) {
            loopWork += OPERATIONS_PER_POLL;
            return false;
        }
        return getProfile().runRegion(frame);
    }

    /**
     * Two samples at the same backward jump qualify the loop for decoding. A null plan remembers unsupported bytecode.
     * Closures share decoded operations and the last linked numeric plan, never the active frame's operands.
     */
    public NumericLoop sampleLoop(int header, int jump) {
        // A jump's target is fixed in the template. Once a site qualifies, later polls can reuse that decision.
        Object[] sites = siteData;
        Object entry = sites == null ? null : sites[jump];
        if (entry instanceof LoopFeedback feedback) {
            if (feedback.skip > 0) {
                feedback.skip--;
                return null;
            }
            feedback.missed = false;
            return feedback.plan;
        }
        if (entry == null) {
            GeneralLoop loop = findGeneralLoop(jump);
            if (loop != null) {
                return loop.sample(this, header);
            }
            if (NumericLoopDecoder.isCandidate(bytecode, header, jump)
                    && NumericLoopDecoder.isCountedOrForOf(bytecode, header, jump)) {
                siteData()[jump] = LoopFeedback.WARM;
            } else if (NumericLoopDecoder.isGeneralCandidate(bytecode, header, jump)) {
                generalLoops = new GeneralLoop(jump, generalLoops);
            }
            return null;
        }
        NumericLoop plan = NumericLoopDecoder.decode(bytecode, header, jump, this);
        LoopFeedback feedback = new LoopFeedback(plan);
        sites[jump] = feedback;
        if (LoopFeedback.CALL_PROFILE_SAMPLES > 0 && (plan instanceof NumericLoop.DirectCall
                || plan instanceof NumericLoop.MethodCalls methods && methods.keys != null)) {
            feedback.skip = LoopFeedback.CALL_PROFILE_SAMPLES - 1;
            return null;
        }
        return plan;
    }

    private Object[] siteData() {
        if (siteData == null) {
            siteData = new Object[bytecode.getLength()];
        }
        return siteData;
    }

    /**
     * Whether the code stands for a built-in that only visits the elements that an array has. Its instructions do not
     * look for a hole, and neither for the end of an array that a callback has made shorter. So a read has to find an
     * element, or a plan leaves the rest to the built-in itself.
     */
    public boolean skipsHoles() {
        return skipsHoles;
    }

    /** Whether the interpreter has polled for the loop around one that has ended. The next loop asks for itself. */
    public boolean takeClimb() {
        boolean climbed = climbing;
        climbing = false;
        return climbed;
    }

    /** What the loops that have ended in their plans since the last call count as. */
    public int takeInnerJumps() {
        int jumps = innerJumps;
        innerJumps = 0;
        return jumps;
    }

    /**
     * Have the next activation poll early. A function whose loops are always shorter than a poll interval would never
     * get to a plan otherwise. The VM asks for this now and then for the function that is running, which is likely to
     * be a hot one. A function with long loops gets to a poll without it, and one whose plans do not help has to be
     * found running several times.
     */
    public void tryEarlyPoll() {
        if (loopBalance <= -MAX_LOOP_BALANCE / 2) {
            loopBalance++;
        } else {
            // Enough for the two polls that it takes to decode a plan.
            loopBalance = Math.max(loopBalance, 2);
            firstPoll = EARLY_JUMPS;
        }
    }

    /** A sampled loop of any form. Unlike site data, it takes no space for the rest of the function's code. */
    private static final class GeneralLoop {
        private final int jump;
        private final GeneralLoop next;
        private NumericLoop plan;

        GeneralLoop(int jump, GeneralLoop next) {
            this.jump = jump;
            this.next = next;
        }

        /** Create the plan at the second sample. It decodes the body as it runs for the first time. */
        NumericLoop sample(FunctionCaches caches, int header) {
            if (plan == null) {
                plan = caches.bytecode.readOpcode(header) == OpcodeCodes.FOR_OF_NEXT
                        ? NumericLoop.Iteration.of(caches.bytecode, header, jump)
                        : NumericLoop.General.of(caches.bytecode, header, jump);
            }
            return plan;
        }
    }

    private static final class LoopFeedback {
        // On JDK 21, let C2 profile ordinary calls and keyed collection dispatch before batching them.
        // Count polls only during initial profiling. No per-call or steady-state checks are needed.
        static final int CALL_PROFILE_SAMPLES = Runtime.version().feature() == 21 ? 512 : 0;
        static final int RETRY_SAMPLES = 8;
        static final Object WARM = new Object();
        CallLoop calls;
        boolean decodedCalls;
        boolean missed;
        final NumericLoop plan;
        int skip;

        LoopFeedback(NumericLoop plan) {
            this.plan = plan;
        }
    }

}
