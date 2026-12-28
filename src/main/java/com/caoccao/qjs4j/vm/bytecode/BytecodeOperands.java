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

/**
 * The operand values the compiler emits and the interpreter decodes, named once for both sides. The numbers follow
 * QuickJS ({@code OP_SPECIAL_OBJECT_*}, {@code JS_THROW_*}) where QuickJS has them.
 */
public final class BytecodeOperands {
    /**
     * {@code CATCH} operand bit marking a {@code finally} handler; the remaining bits are the handler offset.
     */
    public static final int CATCH_FINALLY_FLAG = 0x80000000;
    /**
     * {@code COPY_DATA_PROPERTIES} mask: the excluded-keys list's offset from the stack top, in bits 5-7.
     */
    public static final int COPY_DATA_PROPERTIES_EXCLUDED_SHIFT = 5;
    /**
     * Width mask of the source and excluded-keys fields of a {@code COPY_DATA_PROPERTIES} mask.
     */
    public static final int COPY_DATA_PROPERTIES_OFFSET_MASK = 7;
    /**
     * {@code COPY_DATA_PROPERTIES} mask: the source's offset from the stack top, in bits 2-4.
     */
    public static final int COPY_DATA_PROPERTIES_SOURCE_SHIFT = 2;
    /**
     * {@code COPY_DATA_PROPERTIES} mask: bits 0-1 hold the target's offset from the stack top.
     */
    public static final int COPY_DATA_PROPERTIES_TARGET_MASK = 3;
    /**
     * {@code DEFINE_CLASS} and {@code DEFINE_CLASS_COMPUTED} flag: the class has an {@code extends} clause.
     */
    public static final int DEFINE_CLASS_HAS_HERITAGE = 1;
    /**
     * {@code DEFINE_METHOD_COMPUTED} flag: a function keeps the name and the home object it has.
     */
    public static final int DEFINE_KEEPS_FUNCTION = 16;
    /**
     * {@code DEFINE_METHOD_COMPUTED} flag: a private method or accessor that an instance gets after another one of the
     * same class. Whether the object accepts private elements is decided once, for the first: a proxy's trap runs then,
     * and nothing that runs script comes between them.
     */
    public static final int DEFINE_NEXT_PRIVATE_METHOD = 32;
    /**
     * {@code DEFINE_METHOD_COMPUTED} flags: an enumerable property that holds a value rather than a method.
     */
    public static final int DEFINE_VALUE = 4 | DEFINE_KEEPS_FUNCTION;
    /**
     * {@code EVAL} and {@code APPLY_EVAL} flag: the call is in a class field initializer or a static block.
     */
    public static final int EVAL_FLAG_CLASS_FIELD_INITIALIZER = 2;
    /**
     * {@code EVAL} and {@code APPLY_EVAL} flag: the receiver is between the function and the arguments, as a with
     * statement's object can be the one that has {@code eval}.
     */
    public static final int EVAL_FLAG_RECEIVER = 4;
    /**
     * {@code EVAL} flag: the call is in tail position.
     */
    public static final int EVAL_FLAG_TAIL_CALL = 1;
    /**
     * {@code SPECIAL_OBJECT}: the unmapped {@code arguments} object.
     */
    public static final int SPECIAL_OBJECT_ARGUMENTS = 0;
    /**
     * {@code SPECIAL_OBJECT}: a new dispose capability, for a scope with {@code using} declarations.
     */
    public static final int SPECIAL_OBJECT_DISPOSE_CAPABILITY = 8;
    /**
     * {@code SPECIAL_OBJECT}: the variables that sloppy eval code declares in the running function, as an object to
     * resolve names on.
     */
    public static final int SPECIAL_OBJECT_EVAL_VARIABLES = 11;
    /**
     * {@code SPECIAL_OBJECT}: the current function's home object.
     */
    public static final int SPECIAL_OBJECT_HOME_OBJECT = 4;
    /**
     * {@code SPECIAL_OBJECT}: {@code import.meta}.
     */
    public static final int SPECIAL_OBJECT_IMPORT_META = 6;
    /**
     * {@code SPECIAL_OBJECT}: the mapped {@code arguments} object of a sloppy function with simple parameters.
     */
    public static final int SPECIAL_OBJECT_MAPPED_ARGUMENTS = 1;
    /**
     * {@code SPECIAL_OBJECT}: {@code new.target}.
     */
    public static final int SPECIAL_OBJECT_NEW_TARGET = 3;
    /** A null-prototype object for the key set used by object rest. */
    public static final int SPECIAL_OBJECT_NULL_PROTOTYPE = 7;
    /**
     * {@code SPECIAL_OBJECT}: the variables among {@link #SPECIAL_OBJECT_EVAL_VARIABLES} that eval code in the
     * parameter list declares, for a function whose body has variables of its own.
     */
    public static final int SPECIAL_OBJECT_PARAMETER_EVAL_VARIABLES = 12;
    /**
     * {@code SPECIAL_OBJECT}: {@code undefined}. The frame's code goes on in strict mode, up to
     * {@link #SPECIAL_OBJECT_STRICT_CODE_END} or a handler of the frame that takes an exception: a class definition in
     * sloppy code.
     */
    public static final int SPECIAL_OBJECT_STRICT_CODE = 9;
    /**
     * {@code SPECIAL_OBJECT}: {@code undefined}. The end of {@link #SPECIAL_OBJECT_STRICT_CODE}.
     */
    public static final int SPECIAL_OBJECT_STRICT_CODE_END = 10;
    /**
     * {@code SPECIAL_OBJECT}: the running function itself.
     */
    public static final int SPECIAL_OBJECT_THIS_FUNCTION = 2;
    /**
     * {@code SPECIAL_OBJECT}: the variable object of a sloppy direct eval.
     */
    public static final int SPECIAL_OBJECT_VAR_OBJECT = 5;

    /**
     * {@code THROW_ERROR}: {@code TypeError: Assignment to constant variable.} (QuickJS {@code JS_THROW_VAR_RO}).
     */
    public static final int THROW_ERROR_ASSIGN_TO_CONSTANT = 0;
    /**
     * {@code THROW_ERROR}: {@code ReferenceError} for {@code delete super.x} (QuickJS
     * {@code JS_THROW_ERROR_DELETE_SUPER}).
     */
    public static final int THROW_ERROR_DELETE_SUPER = 3;
    /**
     * {@code THROW_ERROR}: an iterator with no {@code throw} method (QuickJS {@code JS_THROW_ERROR_ITERATOR_THROW}).
     */
    public static final int THROW_ERROR_ITERATOR_THROW = 4;
    /**
     * {@code THROW_ERROR}: {@code SyntaxError: redeclaration of 'name'} (QuickJS {@code JS_THROW_VAR_REDECL}).
     */
    public static final int THROW_ERROR_REDECLARATION = 1;
    /**
     * {@code THROW_ERROR}: a {@code ReferenceError} whose message is the atom operand, used for invalid assignment
     * targets and unresolvable names (QuickJS {@code JS_THROW_ERROR_INVALID_LVALUE}).
     */
    public static final int THROW_ERROR_REFERENCE = 5;
    /**
     * {@code THROW_ERROR}: {@code ReferenceError: name is not initialized} (QuickJS
     * {@code JS_THROW_VAR_UNINITIALIZED}).
     */
    public static final int THROW_ERROR_UNINITIALIZED = 2;

    private BytecodeOperands() {
    }

    /**
     * Build a {@code COPY_DATA_PROPERTIES} mask from the three operands' offsets below the stack top.
     *
     * @param targetOffset
     *            the target object's offset, 0-3
     * @param sourceOffset
     *            the source object's offset, 0-7
     * @param excludedOffset
     *            the excluded-keys list's offset, 0-7
     * @return the mask
     */
    public static int copyDataPropertiesMask(int targetOffset, int sourceOffset, int excludedOffset) {
        return targetOffset | sourceOffset << COPY_DATA_PROPERTIES_SOURCE_SHIFT
                | excludedOffset << COPY_DATA_PROPERTIES_EXCLUDED_SHIFT;
    }
}
