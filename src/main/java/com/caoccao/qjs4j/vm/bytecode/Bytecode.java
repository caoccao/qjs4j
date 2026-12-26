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

package com.caoccao.qjs4j.vm.bytecode;

import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.utils.ByteArrayAccess;

/**
 * The encoded instructions of a function, their operand pools and local slots. The compiler supplies the tables indexed
 * by instruction position. Closures can share this representation across executions and realms.
 */
public final class Bytecode {
    private final String[] atomPool;
    private final JSValue[] constantPool;
    private final byte[] instructions;
    private final BytecodeMetadata metadata;

    public Bytecode(byte[] instructions, JSValue[] constantPool, String[] atomPool, BytecodeMetadata metadata) {
        this.instructions = instructions;
        this.constantPool = constantPool;
        this.atomPool = atomPool;
        this.metadata = metadata;
    }

    public Bytecode(byte[] instructions, JSValue[] constantPool, String[] atomPool, int localCount) {
        this(instructions, constantPool, atomPool, localCount, null);
    }

    public Bytecode(byte[] instructions, JSValue[] constantPool, String[] atomPool, int localCount,
            String[] localVarNames) {
        this(instructions, constantPool, atomPool, new BytecodeMetadata(localCount, localVarNames));
    }

    public String getAtom(int index) {
        return atomPool[index];
    }

    public String[] getAtoms() {
        return atomPool;
    }

    public JSValue[] getConstants() {
        return constantPool;
    }

    public byte[] getInstructions() {
        return instructions;
    }

    public int getLength() {
        return instructions.length;
    }

    public int getLocalCount() {
        return metadata.getLocalCount();
    }

    public String[] getLocalVarNames() {
        return metadata.getLocalVarNames();
    }

    public BytecodeMetadata getMetadata() {
        return metadata;
    }

    public String readAtom(int offset) {
        return getAtom(readU32(offset));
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

    /** A new constant pool leaves instruction offsets and all associated tables intact. */
    public Bytecode withConstants(JSValue[] constants) {
        return new Bytecode(instructions, constants, atomPool, metadata);
    }
}
