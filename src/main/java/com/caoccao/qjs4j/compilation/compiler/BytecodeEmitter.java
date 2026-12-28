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

package com.caoccao.qjs4j.compilation.compiler;

import com.caoccao.qjs4j.compilation.ast.SourceLocation;
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.utils.ByteArrayAccess;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.bytecode.BytecodeMetadata;
import com.caoccao.qjs4j.vm.bytecode.BytecodeOperands;
import com.caoccao.qjs4j.vm.bytecode.CallSites;
import com.caoccao.qjs4j.vm.bytecode.DirectEvalScope;
import com.caoccao.qjs4j.vm.bytecode.EvalSurroundings;
import com.caoccao.qjs4j.vm.opcode.Opcode;

import java.io.ByteArrayOutputStream;
import java.util.*;
import java.util.function.BooleanSupplier;

/**
 * Emits bytecode instructions. Handles encoding of opcodes, operands, and manages constant/atom pools.
 */
public final class BytecodeEmitter {
    private static final int INITIAL_CALL_SITES = 8;
    private static final int INITIAL_CODE_CAPACITY = 256;
    private final Map<String, Integer> atomIndexCache;
    private final List<String> atomPool;
    /** The conditions of the call sites that have one, by the index of the site. */
    private TreeMap<Integer, BooleanSupplier> callSiteConditions;
    private int callSiteCount;
    private CallSites.Kind[] callSiteKinds;
    private String[] callSiteNames;
    /** The positions of the instructions that {@link #emitCallSite(CallSite)} has named, in ascending order. */
    private int[] callSiteOffsets;
    /**
     * The scopes open where each closure whose creation records them is created, innermost first. A function is created
     * at one place in its enclosing code. They are read when the code is built.
     */
    private List<ClosureScopeChain> closureScopeChains;
    /**
     * Growable code buffer, written and patched in place.
     * <p>
     * Not a {@link ByteArrayOutputStream}, which offers no way to overwrite an already-written byte: every
     * {@link #patchJump(int, int)} and {@link #markCatchAsFinally(int)} would have to copy the whole buffer out, edit
     * it, reset the stream and copy it back. Compiling a function with <em>J</em> jumps over <em>N</em> bytes of code
     * would cost O(J&middot;N) in raw array copying, and every {@code if}, loop, {@code &&}, {@code ||}, {@code ?:},
     * {@code try} and {@code switch} emits at least one patch.
     */
    private byte[] code;
    private int codeSize;
    private final Map<JSValue, Integer> constantIndexCache;
    private final List<JSValue> constantPool;
    /**
     * The scopes open at each direct eval call, innermost first, by the call instruction's position. They are read when
     * the code is built, once every one of them holds all its declarations.
     */
    private Map<Integer, DirectEvalScopeChain> directEvalScopeChains;
    /** See {@link #setLookupSite(CallSite)}. */
    private CallSite lookupSite;
    /**
     * QuickJS's {@code pc2line} table, as flattened (pc, line, column) triples in ascending pc order: the source
     * position of the instructions from each pc up to the next entry's.
     */
    private int[] sourcePositions;
    private int sourcePositionsSize;

    public BytecodeEmitter() {
        this.code = new byte[INITIAL_CODE_CAPACITY];
        this.codeSize = 0;
        this.constantPool = new ArrayList<>();
        this.constantIndexCache = new HashMap<>();
        this.atomPool = new ArrayList<>();
        this.atomIndexCache = new HashMap<>();
        this.sourcePositions = new int[3 * 16];
        this.sourcePositionsSize = 0;
    }

    /** Jump over the alternate path, then bind its incoming branch to the next instruction. */
    int beginAlternate(int incoming) {
        int end = emitJump(Opcode.GOTO);
        patchJumpToHere(incoming);
        return end;
    }

    /**
     * Build the final Bytecode object.
     */
    public Bytecode build(int localCount) {
        return build(localCount, null);
    }

    /**
     * Build the final Bytecode object with local variable name information.
     */
    public Bytecode build(int localCount, String[] localVarNames) {
        removeUnusedCallSites();
        byte[] instructions = Arrays.copyOf(code, codeSize);
        JSValue[] constants = constantPool.toArray(JSValue.NO_ARGS);
        String[] atoms = atomPool.toArray(new String[0]);

        Map<Integer, DirectEvalScope> directEvalScopes = null;
        if (directEvalScopeChains != null) {
            directEvalScopes = new HashMap<>();
            for (var entry : directEvalScopeChains.entrySet()) {
                DirectEvalScopeChain chain = entry.getValue();
                directEvalScopes.put(entry.getKey(),
                        ScopeManager.resolveDirectEvalScope(chain.openScopes(), chain.surroundings()));
            }
        }
        if (closureScopeChains != null) {
            for (ClosureScopeChain chain : closureScopeChains) {
                chain.function().getTemplate().setCreationScope(
                        ScopeManager.resolveDirectEvalScope(chain.openScopes(), EvalSurroundings.NONE));
            }
        }
        BytecodeMetadata metadata = new BytecodeMetadata(localCount, localVarNames,
                Arrays.copyOf(sourcePositions, sourcePositionsSize),
                callSiteCount == 0
                        ? null
                        : new CallSites(Arrays.copyOf(callSiteOffsets, callSiteCount),
                                Arrays.copyOf(callSiteNames, callSiteCount),
                                Arrays.copyOf(callSiteKinds, callSiteCount)),
                directEvalScopes);
        return new Bytecode(instructions, constants, atoms, metadata);
    }

    /**
     * Use QuickJS's short local load for the key in base[local & mask].field. Match from the start of the receiver so
     * only a straight-line expression is shortened. Its only position-dependent metadata is the source map.
     */
    void compactIndexedFieldRead(int start) {
        int local = start + Opcode.GET_LOC.getSize();
        int mask = local + Opcode.GET_LOC.getSize();
        int and = mask + Opcode.PUSH_I32.getSize();
        if (codeSize != and + 2 || code[local] != Opcode.GET_LOC.getCode() || code[local + 2] != 0
                || code[mask] != Opcode.PUSH_I32.getCode() || Opcode.decode(code[and]) != Opcode.AND
                || code[and + 1] != Opcode.GET_ARRAY_EL.getCode()) {
            return;
        }
        Opcode base = Opcode.decode(code[start]);
        if (base != Opcode.GET_LOC && base != Opcode.GET_LOC_CHECK && base != Opcode.GET_VAR_REF
                && base != Opcode.GET_VAR_REF_CHECK) {
            return;
        }
        compactOperand(local, Opcode.GET_LOC8);
    }

    /** Use QuickJS's signed byte literal for short offsets in a complete (local +/- offset) & mask key. */
    void compactOffsetIndex(int local) {
        int offset = local + Opcode.GET_LOC.getSize();
        int operator = offset + Opcode.PUSH_I32.getSize();
        int mask = operator + 1;
        int and = mask + Opcode.PUSH_I32.getSize();
        if (codeSize == and + 1 && code[local] == Opcode.GET_LOC.getCode() && code[offset] == Opcode.PUSH_I32.getCode()
                && (Opcode.decode(code[operator]) == Opcode.ADD || Opcode.decode(code[operator]) == Opcode.SUB)
                && code[mask] == Opcode.PUSH_I32.getCode() && Opcode.decode(code[and]) == Opcode.AND
                && ByteArrayAccess.read32(code, offset + 1) == code[offset + 1]) {
            compactOperand(offset, Opcode.PUSH_I8);
        }
    }

    /** Only straight-line sequences with no jump targets or metadata other than source positions can be shortened. */
    private void compactOperand(int pc, Opcode compact) {
        int next = pc + Opcode.decode(code[pc]).getSize();
        int removed = next - (pc + compact.getSize());
        code[pc] = (byte) compact.getCode();
        System.arraycopy(code, next, code, next - removed, codeSize - next);
        codeSize -= removed;
        for (int i = sourcePositionsSize - 3; i >= 0 && sourcePositions[i] >= next; i -= 3) {
            sourcePositions[i] -= removed;
        }
    }

    /**
     * Get the current bytecode offset.
     */
    public int currentOffset() {
        return codeSize;
    }

    /** Define the array element and advance the index for the next literal or spread element. */
    void emitArrayElement() {
        emitOpcode(Opcode.DEFINE_ARRAY_EL);
        emitOpcode(Opcode.INC);
    }

    /**
     * Emit an atom (interned string) reference. Returns the atom index.
     */
    public int emitAtom(String string) {
        // Cached the same way emitConstant is. A linear atomPool.indexOf(string) per emitted atom
        // cost O(A^2) for A distinct atoms in a function.
        Integer cached = atomIndexCache.get(string);
        int index;
        if (cached != null) {
            index = cached;
        } else {
            index = atomPool.size();
            atomPool.add(string);
            atomIndexCache.put(string, index);
        }
        emitU32(index);
        return index;
    }

    /**
     * Name what the instruction emitted next calls or iterates, for the error when that fails.
     *
     * @param site
     *            the name, or null to describe the value instead
     */
    void emitCallSite(CallSite site) {
        if (site == null) {
            return;
        }
        if (site.condition() != null) {
            if (callSiteConditions == null) {
                callSiteConditions = new TreeMap<>();
            }
            callSiteConditions.put(callSiteCount, site.condition());
        }
        emitCallSite(site.name(), site.kind());
    }

    /**
     * Name what the instruction emitted next calls or iterates.
     *
     * @param name
     *            the name
     * @param kind
     *            what the instruction does with it
     */
    void emitCallSite(String name, CallSites.Kind kind) {
        if (callSiteOffsets == null) {
            callSiteOffsets = new int[INITIAL_CALL_SITES];
            callSiteNames = new String[INITIAL_CALL_SITES];
            callSiteKinds = new CallSites.Kind[INITIAL_CALL_SITES];
        } else if (callSiteCount == callSiteOffsets.length) {
            int capacity = callSiteCount * 2;
            callSiteOffsets = Arrays.copyOf(callSiteOffsets, capacity);
            callSiteNames = Arrays.copyOf(callSiteNames, capacity);
            callSiteKinds = Arrays.copyOf(callSiteKinds, capacity);
        }
        callSiteOffsets[callSiteCount] = codeSize;
        callSiteNames[callSiteCount] = name;
        callSiteKinds[callSiteCount++] = kind;
    }

    /**
     * Record the scopes open where a closure of {@code function} is created, which decide the bindings of this code
     * that the closure can see when it looks names up in this code's frame.
     *
     * @param scopeManager
     *            the function's scopes
     * @param function
     *            the function template
     */
    void emitClosureScope(ScopeManager scopeManager, JSBytecodeFunction function) {
        if (closureScopeChains == null) {
            closureScopeChains = new ArrayList<>();
        }
        closureScopeChains.add(new ClosureScopeChain(function, scopeManager.openScopes()));
    }

    /**
     * Add a constant to the constant pool and emit its index. Returns the constant index.
     */
    public int emitConstant(JSValue value) {
        Integer cached = constantIndexCache.get(value);
        if (cached != null) {
            emitU32(cached);
            return cached;
        }

        int index = constantPool.size();
        constantPool.add(value);
        constantIndexCache.put(value, index);
        emitU32(index);
        return index;
    }

    void emitConstAssignmentError(String name) {
        emitOpcode(Opcode.DROP);
        emitThrowError(name, BytecodeOperands.THROW_ERROR_ASSIGN_TO_CONSTANT);
    }

    /**
     * Record the scopes open at the direct eval call emitted next, which decide the caller bindings it can see.
     *
     * @param scopeManager
     *            the function's scopes
     * @param surroundings
     *            what else the eval code has to know of the code around the call
     */
    void emitDirectEvalScope(ScopeManager scopeManager, EvalSurroundings surroundings) {
        if (directEvalScopeChains == null) {
            directEvalScopeChains = new HashMap<>();
        }
        directEvalScopeChains.put(codeSize, new DirectEvalScopeChain(scopeManager.openScopes(), surroundings));
    }

    void emitDrops(int count) {
        for (int i = 0; i < count; i++) {
            emitOpcode(Opcode.DROP);
        }
    }

    public void emitGetLocal(int localIndex) {
        emitIntOperand(Opcode.GET_LOC, localIndex);
    }

    void emitGoto(int target) {
        emitOpcode(Opcode.GOTO);
        emitU32(target - (currentOffset() + 4));
    }

    /**
     * Emit a signed 32-bit integer value.
     */
    public void emitI32(int value) {
        emitU32(value);
    }

    /** Emit an instruction whose only operand is an integer of the width specified by the opcode table. */
    public void emitIntOperand(Opcode opcode, int value) {
        switch (opcode.getSize()) {
            case 2 -> emitOpcodeU8(opcode, value);
            case 3 -> emitOpcodeU16(opcode, value);
            case 5 -> emitOpcodeU32(opcode, value);
            default -> throw new IllegalArgumentException("Expected a single integer operand for " + opcode);
        }
    }

    /**
     * Reserve space for a jump offset and return the position to patch later.
     */
    public int emitJump(Opcode jumpOpcode) {
        emitOpcode(jumpOpcode);
        int jumpPosition = currentOffset();
        emitU32(0xFFFFFFFF); // Placeholder
        return jumpPosition;
    }

    /** Stack on entry is empty or already contains the evaluated call argument in a local. */
    void emitLocalMethodCall(int receiverLocal, String method, int argumentLocal) {
        emitGetLocal(receiverLocal);
        emitOpcodeAtom(Opcode.GET_FIELD2, method);
        emitOpcode(Opcode.SWAP);
        if (argumentLocal >= 0) {
            emitGetLocal(argumentLocal);
        }
        emitIntOperand(Opcode.CALL, argumentLocal >= 0 ? 1 : 0);
    }

    /**
     * Emit a single opcode.
     */
    public void emitOpcode(Opcode opcode) {
        if (lookupSite != null) {
            emitCallSite(lookupSite);
        }
        int code = opcode.getCode();
        if (code <= 0xFF) {
            write(code);
        } else {
            // Extended opcode encoding:
            // - prefix 0x00 (INVALID opcode slot)
            // - second byte stores opcode - 256
            // The VM decoder maps this pair back to the original Opcode enum entry.
            write(0);
            write(code - 0x100);
        }
    }

    /**
     * Emit an opcode with an atom operand.
     */
    public void emitOpcodeAtom(Opcode opcode, String atom) {
        emitOpcode(opcode);
        emitAtom(atom);
    }

    /**
     * Emit an opcode with a constant operand.
     */
    public void emitOpcodeConstant(Opcode opcode, JSValue constant) {
        emitOpcode(opcode);
        emitConstant(constant);
    }

    /**
     * Emit an opcode with a u16 operand.
     */
    public void emitOpcodeU16(Opcode opcode, int value) {
        emitOpcode(opcode);
        if (opcode.getSize() == 5) {
            emitU32(value);
        } else {
            emitU16(value);
        }
    }

    /**
     * Emit an opcode with a u32 operand.
     */
    public void emitOpcodeU32(Opcode opcode, int value) {
        emitOpcode(opcode);
        emitU32(value);
    }

    /**
     * Emit an opcode with a u8 operand.
     */
    public void emitOpcodeU8(Opcode opcode, int value) {
        emitOpcode(opcode);
        emitU8(value);
    }

    public void emitPushConstant(JSValue value) {
        emitOpcodeConstant(Opcode.PUSH_CONST, value);
    }

    public void emitPutLocal(int localIndex) {
        emitIntOperand(Opcode.PUT_LOC, localIndex);
    }

    /** Reject null and undefined while leaving the original value on the stack. */
    void emitRequireObjectCoercible(CallSite site) {
        emitOpcode(Opcode.DUP);
        emitCallSite(site);
        emitOpcode(Opcode.TO_OBJECT);
        emitOpcode(Opcode.DROP);
    }

    /**
     * Record the source position of the instructions emitted from here on, for stack traces.
     * <p>
     * The recorded positions are what map a program counter back to the source; without them every frame of a stack
     * trace would report line 1. A position recorded at the current offset replaces one already recorded there, and one
     * equal to the position in effect is not recorded again, so the table stays as small as the code allows.
     *
     * @param location
     *            the source position, or null to keep the one in effect
     */
    public void emitSourcePosition(SourceLocation location) {
        if (location == null) {
            return;
        }
        if (sourcePositionsSize > 0 && sourcePositions[sourcePositionsSize - 3] == codeSize) {
            sourcePositionsSize -= 3;
        }
        if (sourcePositionsSize > 0 && sourcePositions[sourcePositionsSize - 2] == location.line()
                && sourcePositions[sourcePositionsSize - 1] == location.column()) {
            return;
        }
        if (sourcePositionsSize + 3 > sourcePositions.length) {
            sourcePositions = Arrays.copyOf(sourcePositions, sourcePositions.length * 2);
        }
        sourcePositions[sourcePositionsSize++] = codeSize;
        sourcePositions[sourcePositionsSize++] = location.line();
        sourcePositions[sourcePositionsSize++] = location.column();
    }

    /** Push the prototype of the home object for a super property access. */
    void emitSuperBase() {
        emitIntOperand(Opcode.SPECIAL_OBJECT, BytecodeOperands.SPECIAL_OBJECT_HOME_OBJECT);
        emitOpcode(Opcode.GET_SUPER);
    }

    void emitThrowError(String message, int errorKind) {
        emitOpcodeAtom(Opcode.THROW_ERROR, message);
        emitU8(errorKind);
    }

    /**
     * Emit an unsigned 16-bit value (little-endian, see {@link ByteArrayAccess}).
     */
    public void emitU16(int value) {
        ensureCodeCapacity(2);
        ByteArrayAccess.write16(code, codeSize, value);
        codeSize += 2;
    }

    /**
     * Emit a 32-bit value (little-endian, see {@link ByteArrayAccess}).
     */
    public void emitU32(int value) {
        ensureCodeCapacity(4);
        ByteArrayAccess.write32(code, codeSize, value);
        codeSize += 4;
    }

    /**
     * Emit an unsigned 8-bit value.
     */
    public void emitU8(int value) {
        write(value);
    }

    /** Store undefined in a local without leaving a value on the operand stack. */
    void emitUndefinedLocal(int localIndex) {
        emitOpcode(Opcode.UNDEFINED);
        emitPutLocal(localIndex);
    }

    /**
     * Grow the buffer when it has no room for more bytes.
     *
     * @param count
     *            the number of bytes that will be appended
     */
    private void ensureCodeCapacity(int count) {
        if (count > code.length - codeSize) {
            code = Arrays.copyOf(code, Math.max(Math.addExact(codeSize, count), code.length * 2));
        }
    }

    /**
     * Get the atom pool.
     */
    public List<String> getAtomPool() {
        return atomPool;
    }

    /**
     * Get the current bytecode as array.
     */
    public byte[] getCode() {
        return Arrays.copyOf(code, codeSize);
    }

    /**
     * Get code size in bytes.
     */
    public int getCodeSize() {
        return codeSize;
    }

    /**
     * Get the constant pool.
     */
    public List<JSValue> getConstantPool() {
        return constantPool;
    }

    /**
     * Mark an already patched CATCH jump offset as a finally handler by setting bit 31 of the I32 offset. The VM uses
     * this flag to distinguish try-catch from try-finally handlers during generator return unwinding.
     */
    public void markCatchAsFinally(int offset) {
        ByteArrayAccess.write32(code, offset, ByteArrayAccess.read32(code, offset) | Integer.MIN_VALUE);
    }

    /**
     * Patch an already emitted jump instruction with the target offset.
     */
    public void patchJump(int offset, int target) {
        int jumpDistance = target - (offset + 4);

        ByteArrayAccess.write32(code, offset, jumpDistance);
    }

    void patchJumps(Iterable<Integer> offsets, int target) {
        for (int offset : offsets) {
            patchJump(offset, target);
        }
    }

    void patchJumpToHere(int operandOffset) {
        patchJump(operandOffset, currentOffset());
    }

    /** Remove the call sites whose condition is not met now that the function has been compiled. */
    private void removeUnusedCallSites() {
        if (callSiteConditions == null) {
            return;
        }
        for (Map.Entry<Integer, BooleanSupplier> entry : callSiteConditions.descendingMap().entrySet()) {
            if (!entry.getValue().getAsBoolean()) {
                int index = entry.getKey();
                int following = --callSiteCount - index;
                System.arraycopy(callSiteOffsets, index + 1, callSiteOffsets, index, following);
                System.arraycopy(callSiteNames, index + 1, callSiteNames, index, following);
                System.arraycopy(callSiteKinds, index + 1, callSiteKinds, index, following);
            }
        }
        callSiteConditions = null;
    }

    /**
     * Give a site to the instructions emitted from here on, which look up a variable: one inside {@code with} takes
     * several of them, and a getter or a proxy's trap that one calls can fail.
     *
     * @param site
     *            the site, or null to end that
     */
    void setLookupSite(CallSite site) {
        lookupSite = site;
    }

    private void write(int value) {
        ensureCodeCapacity(1);
        code[codeSize++] = (byte) value;
    }

    /** The scopes open, innermost first, where a closure of a function is created. */
    private record ClosureScopeChain(JSBytecodeFunction function, List<CompilerScope> openScopes) {
    }

    /** The scopes open at a direct eval call, innermost first, and what is around the function's own. */
    private record DirectEvalScopeChain(List<CompilerScope> openScopes, EvalSurroundings surroundings) {
    }
}
