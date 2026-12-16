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

import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.property.GlobalVariableCache;
import com.caoccao.qjs4j.core.property.JSPropertyCache;
import com.caoccao.qjs4j.core.value.JSCatchOffset;
import com.caoccao.qjs4j.core.value.JSInternalValue;
import com.caoccao.qjs4j.core.value.JSStackValue;

/**
 * Execution caches shared by a function template and its closures. Names are indexed by atom and stack markers by
 * instruction position. Each array is allocated only when its first instruction executes.
 */
public final class FunctionCaches {
    private final Bytecode bytecode;
    private JSPropertyCache[] defineFieldCaches;
    private JSPropertyCache[] getFieldCaches;
    private GlobalVariableCache[] globalVariableCaches;
    private JSPropertyKey[] propertyKeyCache;
    private JSPropertyCache[] putFieldCaches;
    private JSStackValue[] siteMarkers;

    FunctionCaches(Bytecode bytecode) {
        this.bytecode = bytecode;
    }

    /** Keep each opcode's hit profile separate for C2. Only first use of a name takes this shared path. */
    private JSPropertyCache createFieldCache(JSPropertyCache[] caches, int atomIndex,
            JSPropertyCache.Operation operation) {
        JSPropertyCache cache = new JSPropertyCache(getPropertyKey(atomIndex), operation);
        caches[atomIndex] = cache;
        return cache;
    }

    /** A speculative read must leave a cold cache untouched until normal dispatch reaches the instruction. */
    JSPropertyCache findFieldReadCache(int atomIndex) {
        JSPropertyCache[] caches = getFieldCaches;
        return caches != null && atomIndex >= 0 && atomIndex < caches.length ? caches[atomIndex] : null;
    }

    JSPropertyCache findFieldWriteCache(int atomIndex) {
        JSPropertyCache[] caches = putFieldCaches;
        return caches != null && atomIndex >= 0 && atomIndex < caches.length ? caches[atomIndex] : null;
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
        int operand = bytecode.readI32(pc + 1);
        int target = pc + OpcodeCodes.SIZE_I32 + (operand & ~BytecodeOperands.CATCH_FINALLY_FLAG);
        JSCatchOffset marker = new JSCatchOffset(target, (operand & BytecodeOperands.CATCH_FINALLY_FLAG) != 0);
        markers[pc] = marker;
        return marker;
    }

    /**
     * The inline cache of a {@code DEFINE_FIELD} name.
     *
     * @param atomIndex
     *            the atom index of the name
     * @return the cache
     */
    JSPropertyCache getFieldDefinitionCache(int atomIndex) {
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
    JSPropertyCache getFieldWriteCache(int atomIndex) {
        if (putFieldCaches == null) {
            putFieldCaches = new JSPropertyCache[bytecode.getAtoms().length];
        }
        JSPropertyCache cache = putFieldCaches[atomIndex];
        return cache != null ? cache : createFieldCache(putFieldCaches, atomIndex, JSPropertyCache.Operation.PUT);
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

    /**
     * Get a cached JSPropertyKey for the given atom index. Avoids allocating a new JSPropertyKey on every
     * GET_FIELD/PUT_FIELD opcode.
     */
    JSPropertyKey getPropertyKey(int atomIndex) {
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
    JSInternalValue getReturnAddressMarker(int pc, int returnAddress) {
        JSStackValue[] markers = siteMarkers();
        if (markers[pc] instanceof JSInternalValue existing) {
            return existing;
        }
        JSInternalValue marker = new JSInternalValue(returnAddress);
        markers[pc] = marker;
        return marker;
    }

    private JSStackValue[] siteMarkers() {
        if (siteMarkers == null) {
            siteMarkers = new JSStackValue[bytecode.getLength()];
        }
        return siteMarkers;
    }

}
