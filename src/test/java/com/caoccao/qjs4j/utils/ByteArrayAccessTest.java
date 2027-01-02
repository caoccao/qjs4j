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

package com.caoccao.qjs4j.utils;

import com.caoccao.qjs4j.compilation.compiler.BytecodeEmitter;
import com.caoccao.qjs4j.vm.opcode.Opcode;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class ByteArrayAccessTest {
    @Test
    public void testLongWriteChecksBothHalvesBeforeWriting() {
        byte[] bytes = new byte[9];
        ByteArrayAccess.write64(bytes, 1, 0xFEDCBA9876543210L);
        assertThatThrownBy(() -> ByteArrayAccess.write64(bytes, 2, 0)).isInstanceOf(IndexOutOfBoundsException.class);
        assertThat(ByteArrayAccess.read64(bytes, 1)).isEqualTo(0xFEDCBA9876543210L);
    }

    @Test
    public void testOperandsAreLittleEndianAtAnyOffset() {
        byte[] bytes = new byte[7];
        ByteArrayAccess.write32(bytes, 1, 0x01020304);
        ByteArrayAccess.write16(bytes, 5, 0xFFFE);
        assertThat(bytes).containsExactly(0, 4, 3, 2, 1, 0xFE - 256, 0xFF - 256);
        assertThat(ByteArrayAccess.read32(bytes, 1)).isEqualTo(0x01020304);
        assertThat(ByteArrayAccess.read16(bytes, 5)).isEqualTo(0xFFFE);
        ByteArrayAccess.write32(bytes, 3, -2);
        assertThat(ByteArrayAccess.read32(bytes, 3)).isEqualTo(-2);
        assertThat(ByteArrayAccess.read16(bytes, 3)).isEqualTo(0xFFFE);
    }

    @Test
    public void testVmAndRegExpBytecodeShareTheOrder() {
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitOpcode(Opcode.PUSH_I32);
        emitter.emitU32(0x01020304);
        byte[] code = emitter.build(0).getInstructions();
        assertThat(code[1]).isEqualTo((byte) 4);
        assertThat(code[4]).isEqualTo((byte) 1);
        DynamicBuffer buffer = new DynamicBuffer();
        buffer.appendU32(0x01020304);
        assertThat(buffer.toByteArray()).containsExactly(4, 3, 2, 1);
    }
}
