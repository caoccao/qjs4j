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

package com.caoccao.qjs4j.vm;

import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.property.GlobalVariableCache;
import com.caoccao.qjs4j.core.property.JSPropertyCache;
import com.caoccao.qjs4j.core.value.JSCatchOffset;
import com.caoccao.qjs4j.core.value.JSInternalValue;
import com.caoccao.qjs4j.core.value.JSStackValue;
import com.caoccao.qjs4j.utils.ByteArrayAccess;

import java.util.Map;

/**
 * Represents compiled bytecode for a function.
 */
public final class Bytecode {
    private static final byte DIRECT_EVAL_ABSENT = 1;
    private static final byte DIRECT_EVAL_PRESENT = 2;
    private static final byte DIRECT_EVAL_UNKNOWN = 0;
    private static final int[] EMPTY_SOURCE_POSITIONS = new int[0];
    /** {@link #getDirectEvalScope(int)}'s answer where nothing was recorded, built on first use. */
    private DirectEvalScope allLocalsScope;
    private final String[] atomPool;
    /**
     * How each call instruction names its callee, by program counter; null when the function makes no named call.
     */
    private Map<Integer, String> callDescriptions;
    private final JSValue[] constantPool;
    /**
     * What a closure of this code sees of the locals of the frame that creates it: those in scope where it is created.
     * Null unless the code calls eval directly or is created by eval code.
     */
    private DirectEvalScope creationScope;
    /** The inline cache of each {@code DEFINE_FIELD} name, by atom index; built on first use. */
    private JSPropertyCache[] defineFieldCaches;
    /**
     * {@link #hasDirectEvalCall()}'s answer: {@link #DIRECT_EVAL_UNKNOWN} until it is first asked.
     */
    private byte directEvalCallState;
    /**
     * What each direct eval call can see of the function's locals, by the program counter of its {@code EVAL} or
     * {@code APPLY_EVAL} instruction; null when the function makes no such call.
     */
    private Map<Integer, DirectEvalScope> directEvalScopes;
    /** The inline cache of each {@code GET_FIELD} and {@code GET_FIELD2} name, by atom index; built on first use. */
    private JSPropertyCache[] getFieldCaches;
    /**
     * The inline cache of each name the code looks up in the global scope, by atom index; built on first use. Every
     * instruction naming the same atom shares the cache, because a free name resolves the same way anywhere in a
     * function the cache answers for.
     */
    private GlobalVariableCache[] globalVariableCaches;
    private final byte[] instructions;
    private final int localCount;
    private final String[] localVarNames;
    private JSPropertyKey[] propertyKeyCache;
    /** The inline cache of each {@code PUT_FIELD} name, by atom index; built on first use. */
    private JSPropertyCache[] putFieldCaches;
    /**
     * The stack marker each {@code CATCH} or {@code GOSUB} instruction pushes, by program counter, built on first use.
     * A marker depends only on its instruction and is immutable, so entering a {@code try} or a {@code finally} block
     * allocates nothing after the first time.
     */
    private JSStackValue[] siteMarkers;
    private int[] sourcePositions;
    /**
     * Whether this is the code of a class's static block or static field initializer, which the VM gives the class as
     * home object when it is first called with it as receiver.
     */
    private boolean staticInitializer;
    /** {@link #getVarRefOperandLimit()}'s answer, or -1 until it is first asked. */
    private int varRefOperandLimit = -1;

    public Bytecode(byte[] instructions, JSValue[] constantPool, String[] atomPool, int localCount) {
        this(instructions, constantPool, atomPool, localCount, null);
    }

    public Bytecode(byte[] instructions, JSValue[] constantPool, String[] atomPool, int localCount,
            String[] localVarNames) {
        this.instructions = instructions;
        this.constantPool = constantPool;
        this.atomPool = atomPool;
        this.localCount = localCount;
        this.localVarNames = localVarNames;
        this.sourcePositions = EMPTY_SOURCE_POSITIONS;
    }

    private int computeVarRefOperandLimit() {
        int limit = 0;
        for (int pc = 0; pc < instructions.length;) {
            Opcode op = Opcode.decode(instructions[pc]);
            int index = switch (op) {
                case GET_VAR_REF, PUT_VAR_REF, SET_VAR_REF, GET_VAR_REF_CHECK, PUT_VAR_REF_CHECK,
                        PUT_VAR_REF_CHECK_INIT ->
                    readU16(pc + 1);
                case GET_VAR_REF0, PUT_VAR_REF0, SET_VAR_REF0 -> 0;
                case GET_VAR_REF1, PUT_VAR_REF1, SET_VAR_REF1 -> 1;
                case GET_VAR_REF2, PUT_VAR_REF2, SET_VAR_REF2 -> 2;
                case GET_VAR_REF3, PUT_VAR_REF3, SET_VAR_REF3 -> 3;
                case MAKE_VAR_REF_REF -> readU16(pc + 5);
                default -> -1;
            };
            limit = Math.max(limit, index + 1);
            pc += op.getSize();
        }
        // A closure's capture of one of this code's closure variables is the variable's index, encoded below zero.
        for (JSValue constant : constantPool) {
            if (constant instanceof JSBytecodeFunction function && function.getCaptureSourceInfos() != null) {
                for (int info : function.getCaptureSourceInfos()) {
                    if (info < 0) {
                        limit = Math.max(limit, -info);
                    }
                }
            }
        }
        varRefOperandLimit = limit;
        return limit;
    }

    public String getAtom(int index) {
        return atomPool[index];
    }

    public String[] getAtoms() {
        return atomPool;
    }

    /**
     * Get a cached JSPropertyKey for the given atom index. Avoids allocating a new JSPropertyKey on every
     * GET_FIELD/PUT_FIELD opcode.
     */
    public JSPropertyKey getCachedPropertyKey(int atomIndex) {
        if (propertyKeyCache == null) {
            propertyKeyCache = new JSPropertyKey[atomPool.length];
        }
        JSPropertyKey key = propertyKeyCache[atomIndex];
        if (key == null) {
            key = JSPropertyKey.fromString(atomPool[atomIndex]);
            propertyKeyCache[atomIndex] = key;
        }
        return key;
    }

    /**
     * How the call instruction at a program counter names its callee, as V8 does in {@code x is not a function}.
     *
     * @param pc
     *            the program counter of a call instruction
     * @return the name, or null when the callee is to be described by its value
     */
    public String getCallDescription(int pc) {
        return callDescriptions == null ? null : callDescriptions.get(pc);
    }

    /**
     * The table behind {@link #getCallDescription(int)}, shared by copies of this bytecode.
     *
     * @return the table, or null
     */
    public Map<Integer, String> getCallDescriptions() {
        return callDescriptions;
    }

    /**
     * The {@link JSCatchOffset} the {@code CATCH} instruction at {@code pc} pushes, created once per instruction.
     *
     * @param pc
     *            the instruction's program counter
     * @return the shared marker
     */
    JSCatchOffset getCatchOffsetMarker(int pc) {
        JSStackValue[] markers = siteMarkers();
        if (markers[pc] instanceof JSCatchOffset existing) {
            return existing;
        }
        int operand = readI32(pc + 1);
        int target = pc + OpcodeCodes.SIZE_I32 + (operand & ~BytecodeOperands.CATCH_FINALLY_FLAG);
        JSCatchOffset marker = new JSCatchOffset(target, (operand & BytecodeOperands.CATCH_FINALLY_FLAG) != 0);
        markers[pc] = marker;
        return marker;
    }

    public JSValue[] getConstants() {
        return constantPool;
    }

    /**
     * What a closure of this code sees of the locals of the frame that creates it.
     *
     * @return the bindings in scope where it is created, or null unless the code calls eval directly, is created by
     *         eval code, or is created by the parameter list of a function that might call eval
     */
    public DirectEvalScope getCreationScope() {
        return creationScope;
    }

    /**
     * The inline cache of a {@code DEFINE_FIELD} name.
     *
     * @param atomIndex
     *            the atom index of the name
     * @return the cache
     */
    public JSPropertyCache getDefineFieldCache(int atomIndex) {
        if (defineFieldCaches == null) {
            defineFieldCaches = new JSPropertyCache[atomPool.length];
        }
        JSPropertyCache cache = defineFieldCaches[atomIndex];
        if (cache == null) {
            cache = new JSPropertyCache(getCachedPropertyKey(atomIndex), JSPropertyCache.Operation.DEFINE);
            defineFieldCaches[atomIndex] = cache;
        }
        return cache;
    }

    /**
     * What a direct eval can see of this function's locals from a program counter.
     *
     * @param pc
     *            the program counter of an {@code EVAL} or {@code APPLY_EVAL} instruction
     * @return the scope recorded there; for any other instruction, every local, none of them constant
     */
    public DirectEvalScope getDirectEvalScope(int pc) {
        DirectEvalScope scope = directEvalScopes == null ? null : directEvalScopes.get(pc);
        if (scope == null) {
            if (allLocalsScope == null) {
                allLocalsScope = DirectEvalScope.allLocals(localCount);
            }
            scope = allLocalsScope;
        }
        return scope;
    }

    /**
     * The table behind {@link #getDirectEvalScope(int)}, shared by copies of this bytecode.
     *
     * @return the table, or null
     */
    public Map<Integer, DirectEvalScope> getDirectEvalScopes() {
        return directEvalScopes;
    }

    /**
     * The inline cache of a {@code GET_FIELD} or {@code GET_FIELD2} name.
     *
     * @param atomIndex
     *            the atom index of the name
     * @return the cache
     */
    public JSPropertyCache getGetFieldCache(int atomIndex) {
        if (getFieldCaches == null) {
            getFieldCaches = new JSPropertyCache[atomPool.length];
        }
        JSPropertyCache cache = getFieldCaches[atomIndex];
        if (cache == null) {
            cache = new JSPropertyCache(getCachedPropertyKey(atomIndex), JSPropertyCache.Operation.GET);
            getFieldCaches[atomIndex] = cache;
        }
        return cache;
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
            globalVariableCaches = new GlobalVariableCache[atomPool.length];
        }
        GlobalVariableCache cache = globalVariableCaches[atomIndex];
        if (cache == null) {
            cache = new GlobalVariableCache(atomPool[atomIndex]);
            globalVariableCaches[atomIndex] = cache;
        }
        return cache;
    }

    public byte[] getInstructions() {
        return instructions;
    }

    public int getLength() {
        return instructions.length;
    }

    public int getLocalCount() {
        return localCount;
    }

    public String[] getLocalVarNames() {
        return localVarNames;
    }

    /**
     * The inline cache of a {@code PUT_FIELD} name.
     *
     * @param atomIndex
     *            the atom index of the name
     * @return the cache
     */
    public JSPropertyCache getPutFieldCache(int atomIndex) {
        if (putFieldCaches == null) {
            putFieldCaches = new JSPropertyCache[atomPool.length];
        }
        JSPropertyCache cache = putFieldCaches[atomIndex];
        if (cache == null) {
            cache = new JSPropertyCache(getCachedPropertyKey(atomIndex), JSPropertyCache.Operation.PUT);
            putFieldCaches[atomIndex] = cache;
        }
        return cache;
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
    JSInternalValue getReturnAddressMarker(int pc, int returnAddress) {
        JSStackValue[] markers = siteMarkers();
        if (markers[pc] instanceof JSInternalValue existing) {
            return existing;
        }
        JSInternalValue marker = new JSInternalValue(returnAddress);
        markers[pc] = marker;
        return marker;
    }

    /**
     * The source position of the instruction at a program counter: QuickJS's {@code find_line_num}.
     *
     * @param pc
     *            the program counter
     * @return {line, column}, both 1-based, or null when the function recorded no position at or before it
     */
    public int[] getSourcePosition(int pc) {
        int low = 0;
        int high = sourcePositions.length / 3 - 1;
        int found = -1;
        while (low <= high) {
            int middle = (low + high) >>> 1;
            if (sourcePositions[middle * 3] <= pc) {
                found = middle;
                low = middle + 1;
            } else {
                high = middle - 1;
            }
        }
        if (found < 0) {
            return null;
        }
        return new int[]{sourcePositions[found * 3 + 1], sourcePositions[found * 3 + 2]};
    }

    /**
     * The (pc, line, column) triples behind {@link #getSourcePosition(int)}.
     *
     * @return the table, in ascending pc order
     */
    public int[] getSourcePositions() {
        return sourcePositions;
    }

    /**
     * One more than the largest closure variable index the code reads or writes by an instruction, or captures for a
     * closure it creates: no index from this one up is used. Computed by one pass over the instructions on first use.
     * <p>
     * A frame's closure variable instructions reach a local {@code CLOSE_LOC} closed only by an index past the frame's
     * own closure variables (see {@link StackFrame#getVarRef(int)}), which compiled code never uses; this tells the
     * frame whether such an instruction exists.
     *
     * @return the limit, 0 when the code uses no closure variable
     */
    public int getVarRefOperandLimit() {
        int limit = varRefOperandLimit;
        return limit >= 0 ? limit : computeVarRefOperandLimit();
    }

    /**
     * Whether this function's own code contains a direct {@code eval} call ({@code EVAL} or {@code APPLY_EVAL}).
     * Computed by one pass over the instructions on first use and then kept, because every closure created from the
     * function asks: scanning the whole body per closure creation made creating a closure cost time in proportion to
     * its body.
     *
     * @return true when the code calls eval directly
     */
    public boolean hasDirectEvalCall() {
        byte state = directEvalCallState;
        if (state == DIRECT_EVAL_UNKNOWN) {
            state = DIRECT_EVAL_ABSENT;
            for (int pc = 0; pc < instructions.length;) {
                Opcode op = Opcode.decode(instructions[pc]);
                if (op == Opcode.EVAL || op == Opcode.APPLY_EVAL) {
                    state = DIRECT_EVAL_PRESENT;
                    break;
                }
                pc += op.getSize();
            }
            directEvalCallState = state;
        }
        return state == DIRECT_EVAL_PRESENT;
    }

    /**
     * Whether a closure of this code is created by the parameter list of a function whose body has a variable
     * environment of its own and might call eval, which can declare a var there that takes a parameter, or the
     * function's own name, over from the body but not from this closure.
     *
     * @return true when the closure captures the creating frame's locals apart from the body's functions
     */
    public boolean isCreatedByParameterList() {
        DirectEvalScope scope = creationScope;
        return scope != null && scope.isInParameterList();
    }

    /**
     * Whether this is the code of a class's static block or static field initializer.
     *
     * @return true for a static initializer
     */
    public boolean isStaticInitializer() {
        return staticInitializer;
    }

    /**
     * Mark this as the code of a class's static block or static field initializer.
     */
    public void markStaticInitializer() {
        staticInitializer = true;
    }

    /** Decode a four-byte atom-pool index and resolve the name at that operand. */
    String readAtom(int offset) {
        return getAtom(readU32(offset));
    }

    /**
     * Read a following GET_FIELD only if its cache already knows the answer. Leave cache creation, recording and any
     * read that can run script to normal dispatch at the field instruction.
     */
    JSValue readCachedField(JSContext context, int pc, JSValue receiver) {
        if (pc >= instructions.length - OpcodeCodes.SIZE_I32 || instructions[pc] != OpcodeCodes.GET_FIELD) {
            return null;
        }
        JSPropertyCache[] caches = getFieldCaches;
        if (caches == null) {
            return null;
        }
        int atom = readI32(pc + 1);
        JSPropertyCache cache = atom >= 0 && atom < caches.length ? caches[atom] : null;
        return cache == null ? null : cache.get(context, receiver);
    }

    public int readI32(int offset) {
        return readU32(offset);
    }

    public int readOpcode(int offset) {
        return instructions[offset] & 0xFF;
    }

    public int readU16(int offset) {
        return ByteArrayAccess.read16(instructions, offset);
    }

    public int readU32(int offset) {
        return ByteArrayAccess.read32(instructions, offset);
    }

    public int readU8(int offset) {
        return instructions[offset] & 0xFF;
    }

    public void setCallDescriptions(Map<Integer, String> callDescriptions) {
        this.callDescriptions = callDescriptions;
    }

    public void setCreationScope(DirectEvalScope creationScope) {
        this.creationScope = creationScope;
    }

    public void setDirectEvalScopes(Map<Integer, DirectEvalScope> directEvalScopes) {
        this.directEvalScopes = directEvalScopes;
    }

    public void setSourcePositions(int[] sourcePositions) {
        this.sourcePositions = sourcePositions;
    }

    private JSStackValue[] siteMarkers() {
        if (siteMarkers == null) {
            siteMarkers = new JSStackValue[instructions.length];
        }
        return siteMarkers;
    }

}
