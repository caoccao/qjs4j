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

import com.caoccao.qjs4j.BaseTest;
import com.caoccao.qjs4j.compilation.ast.SourceLocation;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.bytecode.CallSites;
import com.caoccao.qjs4j.vm.opcode.Opcode;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link BytecodeEmitter} writes and patches its code buffer in place, so compiling a function with <em>J</em> jumps
 * over <em>N</em> bytes costs O(J + N), and finds a repeated atom or constant without scanning its pool. Operands are
 * little-endian.
 */
public class BytecodeEmitterTest extends BaseTest {

    @Test
    public void testAtomPoolDeduplicatesRepeatedAtoms() {
        BytecodeEmitter emitter = new BytecodeEmitter();
        assertThat(emitter.emitAtom("alpha")).isZero();
        assertThat(emitter.emitAtom("beta")).isEqualTo(1);
        assertThat(emitter.emitAtom("alpha")).isZero();
        assertThat(emitter.emitAtom("gamma")).isEqualTo(2);
        assertThat(emitter.emitAtom("beta")).isEqualTo(1);
        assertThat(emitter.getAtomPool()).containsExactly("alpha", "beta", "gamma");
    }

    @Test
    public void testBuildProducesExactlyTheEmittedBytes() {
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitU8(0x11);
        emitter.emitU16(0x2233);
        emitter.emitU32(0x44556677);
        assertThat(emitter.getCodeSize()).isEqualTo(7);

        Bytecode bytecode = emitter.build(0);
        assertThat(bytecode.getInstructions()).containsExactly((byte) 0x11, (byte) 0x33, (byte) 0x22, (byte) 0x77,
                (byte) 0x66, (byte) 0x55, (byte) 0x44);
    }

    @Test
    public void testBuiltCallSitesAreIndependentOfTheEmitter() {
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitCallSite(new CallSite("first", CallSites.Kind.CALL));
        Bytecode first = emitter.build(0);
        emitter.emitOpcode(Opcode.NULL);
        emitter.emitCallSite(null);
        emitter.emitOpcode(Opcode.NULL);
        for (int i = 2; i < 40; i++) {
            emitter.emitCallSite(new CallSite("site" + i, CallSites.Kind.ITERATION));
            emitter.emitOpcode(Opcode.NULL);
        }
        CallSites sites = emitter.build(0).getMetadata().getCallSites();
        assertThat(sites.getName(0)).isEqualTo("first");
        assertThat(sites.getKind(0)).isEqualTo(CallSites.Kind.CALL);
        assertThat(sites.describeNotFunction(0)).isEqualTo("first is not a function");
        assertThat(sites.getName(1)).isNull();
        assertThat(sites.getKind(1)).isNull();
        assertThat(sites.describeNotFunction(1)).isNull();
        assertThat(sites.getName(39)).isEqualTo("site39");
        assertThat(sites.describeNotFunction(39)).isEqualTo("site39 is not iterable");
        assertThat(first.getMetadata().getCallSites().getName(39)).isNull();
        assertThat(new Bytecode(new byte[0], new JSValue[0], new String[0], 0).getMetadata().getCallSites().getName(0))
                .isNull();
    }

    @Test
    public void testCompactIndexedFieldRead() {
        for (int local : new int[]{255, 256}) {
            BytecodeEmitter emitter = new BytecodeEmitter();
            emitter.emitGetLocal(0);
            emitter.emitGetLocal(local);
            emitter.emitSourcePosition(new SourceLocation(1, 10, 9));
            emitter.emitIntOperand(Opcode.PUSH_I32, 7);
            emitter.emitOpcode(Opcode.AND);
            emitter.emitSourcePosition(new SourceLocation(1, 5, 4));
            emitter.emitOpcode(Opcode.GET_ARRAY_EL);
            emitter.compactIndexedFieldRead(0);
            emitter.emitSourcePosition(new SourceLocation(1, 13, 12));
            emitter.emitOpcodeAtom(Opcode.GET_FIELD, "x");

            Bytecode bytecode = emitter.build(local + 1);
            Opcode load = local == 255 ? Opcode.GET_LOC8 : Opcode.GET_LOC;
            int key = Opcode.GET_LOC.getSize();
            int mask = key + load.getSize();
            int read = mask + Opcode.PUSH_I32.getSize() + Opcode.AND.getSize();
            assertThat(bytecode.readOpcode(key)).isEqualTo(load.getCode());
            assertThat(local == 255 ? bytecode.readU8(key + 1) : bytecode.readU16(key + 1)).isEqualTo(local);
            assertThat(bytecode.readI32(mask + 1)).isEqualTo(7);
            assertThat(bytecode.readOpcode(read)).isEqualTo(Opcode.GET_ARRAY_EL.getCode());
            assertThat(bytecode.getMetadata().getSourcePositions()).containsExactly(mask, 1, 10, read, 1, 5, read + 1,
                    1, 13);
        }
    }

    @Test
    public void testCompactOffsetIndex() {
        for (int value : new int[]{-129, -128, 127, 128}) {
            BytecodeEmitter emitter = new BytecodeEmitter();
            emitter.emitGetLocal(256);
            emitter.emitSourcePosition(new SourceLocation(1, 6, 5));
            emitter.emitIntOperand(Opcode.PUSH_I32, value);
            emitter.emitSourcePosition(new SourceLocation(1, 5, 4));
            emitter.emitOpcode(Opcode.SUB);
            emitter.emitSourcePosition(new SourceLocation(1, 13, 12));
            emitter.emitIntOperand(Opcode.PUSH_I32, 1023);
            emitter.emitOpcode(Opcode.AND);
            emitter.compactOffsetIndex(0);
            emitter.emitSourcePosition(new SourceLocation(1, 2, 1));
            emitter.emitOpcode(Opcode.GET_ARRAY_EL);

            Bytecode bytecode = emitter.build(257);
            Opcode push = value == (byte) value ? Opcode.PUSH_I8 : Opcode.PUSH_I32;
            int offset = Opcode.GET_LOC.getSize();
            int operator = offset + push.getSize();
            int mask = operator + Opcode.SUB.getSize();
            int read = mask + Opcode.PUSH_I32.getSize() + Opcode.AND.getSize();
            assertThat(bytecode.readU16(1)).isEqualTo(256);
            assertThat(bytecode.readOpcode(offset)).isEqualTo(push.getCode());
            assertThat(push == Opcode.PUSH_I8 ? (byte) bytecode.readU8(offset + 1) : bytecode.readI32(offset + 1))
                    .isEqualTo(value);
            assertThat(bytecode.readI32(mask + 1)).isEqualTo(1023);
            assertThat(bytecode.readOpcode(read)).isEqualTo(Opcode.GET_ARRAY_EL.getCode());
            assertThat(bytecode.getMetadata().getSourcePositions()).containsExactly(offset, 1, 6, operator, 1, 5, mask,
                    1, 13, read, 1, 2);
        }
    }

    @Test
    public void testConstantPoolDeduplicatesRepeatedConstants() {
        BytecodeEmitter emitter = new BytecodeEmitter();
        assertThat(emitter.emitConstant(new JSString("a"))).isZero();
        assertThat(emitter.emitConstant(JSNumber.of(1))).isEqualTo(1);
        assertThat(emitter.emitConstant(new JSString("a"))).isZero();
        assertThat(emitter.getConstantPool()).hasSize(2);
    }

    @Test
    public void testEmissionAcrossTheInitialBufferBoundaryIsCorrect() {
        // The buffer starts at 256 bytes and doubles. Emitting well past that must not lose or
        // duplicate a byte.
        BytecodeEmitter emitter = new BytecodeEmitter();
        int count = 5000;
        for (int index = 0; index < count; index++) {
            emitter.emitU8(index & 0xFF);
        }
        byte[] code = emitter.getCode();
        assertThat(code).hasSize(count);
        for (int index = 0; index < count; index++) {
            assertThat(code[index]).as("byte %d", index).isEqualTo((byte) (index & 0xFF));
        }
    }

    @Test
    public void testGetCodeReturnsACopyThatDoesNotAliasTheBuffer() {
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitU32(0);
        byte[] first = emitter.getCode();
        first[0] = (byte) 0xEE;
        assertThat(emitter.getCode()[0]).isZero();
    }

    @Test
    public void testLargeFunctionWithManyJumpsCompilesAndRunsCorrectly() {
        // Exercises many jump patches and many distinct atoms in a single function.
        // The last branch never matches, so `r` ends at -1, normalised to 1 by `r && 1 || 0`;
        // the result is then 1 + v0.p0 (0) + v399.p399 (399).
        int branchCount = 400;
        StringBuilder source = new StringBuilder("function big(x) {\n  let r = 0;\n");
        for (int index = 0; index < branchCount; index++) {
            source.append("  if (x === ").append(index).append(") { r += ").append(index)
                    .append("; } else { r -= 1; }\n");
            source.append("  for (let i").append(index).append(" = 0; i").append(index).append(" < 1; i").append(index)
                    .append("++) { r += 0; }\n");
            source.append("  r = r && 1 || 0;\n");
            source.append("  var v").append(index).append(" = { p").append(index).append(": ").append(index)
                    .append(" };\n");
        }
        // Reference the first and last object literal so the returned value proves every branch
        // body compiled and every per-branch atom resolved.
        source.append("  return r + v0.p0 + v").append(branchCount - 1).append(".p").append(branchCount - 1)
                .append(";\n}\n");
        context.eval(source.toString());
        assertEvalValue("big(0)", JSNumber.of(400));
        assertEvalValue("big(7)", JSNumber.of(400));
    }

    @Test
    public void testMarkCatchAsFinallySetsOnlyTheTopBit() {
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitU32(0x01020304);
        emitter.emitU32(0x0A0B0C0D);
        emitter.markCatchAsFinally(4);
        assertThat(emitter.getCode()).containsExactly((byte) 0x04, (byte) 0x03, (byte) 0x02, (byte) 0x01, (byte) 0x0D,
                (byte) 0x0C, (byte) 0x0B, (byte) 0x8A);
    }

    @Test
    public void testPatchJumpWithNegativeDistance() {
        BytecodeEmitter emitter = new BytecodeEmitter();
        int loopStart = emitter.currentOffset();
        emitter.emitU8(0x01);
        int jumpPosition = emitter.emitJump(Opcode.GOTO);
        emitter.patchJump(jumpPosition, loopStart);

        assertThat(ByteBuffer.wrap(emitter.getCode()).order(ByteOrder.LITTLE_ENDIAN).getInt(jumpPosition))
                .isEqualTo(loopStart - (jumpPosition + 4)).isNegative();
    }

    @Test
    public void testPatchJumpWritesTheRelativeDistanceInPlace() {
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitU8(0x01);
        int jumpPosition = emitter.emitJump(Opcode.GOTO);
        emitter.emitU8(0x02);
        int sizeBeforePatch = emitter.getCodeSize();

        emitter.patchJump(jumpPosition, emitter.currentOffset());

        assertThat(emitter.getCodeSize()).as("patching must not change the code size").isEqualTo(sizeBeforePatch);
        byte[] code = emitter.getCode();
        assertThat(ByteBuffer.wrap(code).order(ByteOrder.LITTLE_ENDIAN).getInt(jumpPosition))
                .isEqualTo(sizeBeforePatch - (jumpPosition + 4));
        assertThat(code[0]).as("bytes before the patch are untouched").isEqualTo((byte) 0x01);
        assertThat(code[sizeBeforePatch - 1]).as("bytes after the patch are untouched").isEqualTo((byte) 0x02);
    }

    @Test
    public void testSingleIntegerOperandUsesInstructionWidth() {
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitIntOperand(Opcode.SPECIAL_OBJECT, 0xAB);
        emitter.emitIntOperand(Opcode.CALL, 0xCAFE);
        emitter.emitIntOperand(Opcode.PUSH_I32, -2);
        assertThat(emitter.getCode()).containsExactly((byte) Opcode.SPECIAL_OBJECT.getCode(), (byte) 0xAB,
                (byte) Opcode.CALL.getCode(), (byte) 0xFE, (byte) 0xCA, (byte) Opcode.PUSH_I32.getCode(), (byte) 0xFE,
                (byte) 0xFF, (byte) 0xFF, (byte) 0xFF);
    }

    @Test
    public void testSourcePositionsMapProgramCountersToTheSource() {
        BytecodeEmitter emitter = new BytecodeEmitter();
        emitter.emitSourcePosition(null);
        emitter.emitSourcePosition(new SourceLocation(1, 1, 0));
        // A second position at the same offset replaces the first.
        emitter.emitSourcePosition(new SourceLocation(1, 5, 4));
        emitter.emitU8(0);
        // A position equal to the one in effect is not recorded again.
        emitter.emitSourcePosition(new SourceLocation(1, 5, 4));
        emitter.emitU8(0);
        emitter.emitSourcePosition(null);
        // More positions than the initial table holds.
        for (int line = 2; line <= 40; line++) {
            emitter.emitSourcePosition(new SourceLocation(line, 3, 0));
            emitter.emitU8(0);
        }
        Bytecode bytecode = emitter.build(0);
        int[] positions = bytecode.getMetadata().getSourcePositions();
        assertThat(positions.length).isEqualTo(3 * 40);
        assertThat(positions[0]).isZero();
        assertThat(positions[1]).isEqualTo(1);
        assertThat(positions[2]).isEqualTo(5);
        assertThat(bytecode.getMetadata().getSourcePosition(0)).containsExactly(1, 5);
        assertThat(bytecode.getMetadata().getSourcePosition(1)).as("between entries, the earlier one applies")
                .containsExactly(1, 5);
        assertThat(bytecode.getMetadata().getSourcePosition(2)).containsExactly(2, 3);
        assertThat(bytecode.getMetadata().getSourcePosition(1000)).containsExactly(40, 3);
        assertThat(new BytecodeEmitter().build(0).getMetadata().getSourcePosition(0)).as("no position recorded")
                .isNull();
    }

    @Test
    @Timeout(60)
    public void testVeryLargeFunctionCompilesInBoundedTime() {
        // 8000 branches is roughly 1.2 MB of source with ~32000 jump patches. With the quadratic
        // emitter this moved gigabytes through Arrays.copyOf; the bound here is generous enough
        // not to be timing-sensitive while still failing if quadratic behaviour returns.
        int branchCount = 8000;
        StringBuilder source = new StringBuilder("function big(x) {\n  let r = 0;\n");
        for (int index = 0; index < branchCount; index++) {
            source.append("  if (x === ").append(index).append(") { r += ").append(index)
                    .append("; } else { r -= 1; }\n");
            source.append("  for (let i").append(index).append(" = 0; i").append(index).append(" < 1; i").append(index)
                    .append("++) { r += 0; }\n");
            source.append("  r = r && 1 || 0;\n");
            source.append("  var v").append(index).append(" = { p").append(index).append(": ").append(index)
                    .append(" };\n");
        }
        // Reference the first and last object literal so the returned value proves every branch
        // body compiled and every per-branch atom resolved.
        source.append("  return r + v0.p0 + v").append(branchCount - 1).append(".p").append(branchCount - 1)
                .append(";\n}\n");
        context.eval(source.toString());
        assertEvalValue("big(1)", JSNumber.of(8000));
    }

}
