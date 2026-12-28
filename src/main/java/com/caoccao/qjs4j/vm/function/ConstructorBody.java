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

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.vm.Interpreter;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.bytecode.BytecodeOperands;
import com.caoccao.qjs4j.vm.opcode.Opcode;
import com.caoccao.qjs4j.vm.opcode.OpcodeCodes;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * What the code of a constructor does when all it does is store values on the new object: parameters, which can have a
 * literal as their default, literals, empty arrays and objects, and fields it has stored before. Such code runs no
 * script and reads nothing but its arguments, so {@link InstancePlan} can create the finished object without an
 * activation. The code of the closures of one template is decoded once.
 */
final class ConstructorBody {
    /** The operand of a super call without arguments in the source, which passes on the arguments of the call. */
    static final int[] ALL_ARGUMENTS = {};
    /** DUP and PUT_ARG. */
    private static final int DEFAULT_STORE_BYTES = 1 + OpcodeCodes.SIZE_U16;
    /** DUP, UNDEFINED, STRICT_EQ, IF_FALSE and DROP. */
    private static final int DEFAULT_TEST_BYTES = 4 + OpcodeCodes.SIZE_I32;
    private static final int FUNCTION = Integer.MIN_VALUE + 1;
    /** Longer code is mostly more than stores. */
    private static final int MAX_CODE_BYTES = 1024;
    /** The most operands of a constructor. */
    static final int MAX_STACK = 16;
    private static final int NEW_TARGET = Integer.MIN_VALUE + 3;
    private static final int PARENT = Integer.MIN_VALUE + 2;
    /** The arguments of a super call as an array, and then the object it returns. */
    private static final int SUPER_ARRAY = Integer.MIN_VALUE + 4;
    private static final int SUPER_RESULT = Integer.MIN_VALUE + 5;
    private static final int THIS = Integer.MIN_VALUE;
    /** What the activation would take from the interrupt counter: its entry and each instruction with a handler. */
    final int charge;
    /** Literals, and a {@link Defaulted}, {@link Fresh} or {@link ParentField} for each value that takes more. */
    final Object[] operands;
    /** Whether the code reads the global {@code undefined}, whose name eval code can bind to something else. */
    final boolean readsUndefined;
    final List<Store> stores;
    /** The sources of the arguments of {@code super(...)}, or null for the constructor of a base class. */
    final int[] superArguments;

    private ConstructorBody(int charge, Object[] operands, boolean readsUndefined, List<Store> stores,
            int[] superArguments) {
        this.charge = charge;
        this.operands = operands;
        this.readsUndefined = readsUndefined;
        this.stores = stores;
        this.superArguments = superArguments;
    }

    /** Decode the code, or return null when it does anything else. */
    static ConstructorBody decode(JSBytecodeFunction function) {
        return function.getBytecode().getLength() > MAX_CODE_BYTES ? null : new Decoder(function).decode();
    }

    /**
     * Follows the operand stack through code whose only branches are parameter defaults. A stack item is a source as in
     * {@link Store}, or one of the constants above for {@code this} and the operands of a super call.
     */
    private static final class Decoder {
        /** The source each local holds, or this while it has none that the plan can use. */
        private final int[] bindings;
        /** Whether super() has returned in a derived constructor. */
        private boolean boundThis;
        private int charge;
        private final Bytecode code;
        private final boolean derived;
        private final FunctionCaches names;
        private final List<Object> operands = new ArrayList<>();
        private int pc;
        private boolean readsUndefined;
        private int sp;
        private final int[] stack = new int[MAX_STACK];
        private final List<Store> stores = new ArrayList<>();
        private int[] superArguments;

        Decoder(JSBytecodeFunction function) {
            code = function.getBytecode();
            names = function.getTemplate().caches;
            derived = function.isDerivedConstructor();
            bindings = new int[code.getLocalCount()];
            Arrays.fill(bindings, THIS);
            for (int i = 0; i < Math.min(StackFrame.positionalParameterCount(function), bindings.length); i++) {
                bindings[i] = i;
            }
            charge = 1 + code.getLength() / Interpreter.CODE_BYTES_PER_COUNT;
        }

        private boolean appendArgument(int source) {
            superArguments = Arrays.copyOf(superArguments, superArguments.length + 1);
            superArguments[superArguments.length - 1] = source;
            return true;
        }

        /**
         * Stack: parent args count -> this, or the result of APPLY instead. The constructor of a class without one has
         * an empty stack.
         */
        private boolean construct() {
            if (!derived || boundThis) {
                return false;
            }
            boundThis = true;
            if (sp == 0) {
                superArguments = ALL_ARGUMENTS;
            } else if (stack[--sp] != SUPER_RESULT
                    && !(operand(stack[sp]) instanceof JSNumber count && passArguments(1, (int) count.value()))) {
                return false;
            }
            sp = 0;
            return push(THIS);
        }

        ConstructorBody decode() {
            byte[] instructions = code.getInstructions();
            while (pc < instructions.length) {
                Opcode opcode = Opcode.decode(instructions[pc]);
                if (opcode == Opcode.RETURN_UNDEF
                        || opcode == Opcode.RETURN && sp > 0 && returnsInstance(stack[sp - 1])) {
                    return derived && !boundThis
                            ? null
                            : new ConstructorBody(charge, operands.toArray(), readsUndefined, stores, superArguments);
                }
                int operand = pc + 1;
                pc += opcode.getSize();
                if (pc > instructions.length || !decode(opcode, operand)) {
                    return null;
                }
            }
            return null;
        }

        private boolean decode(Opcode opcode, int operand) {
            return switch (opcode) {
                case GET_LOC, GET_LOC_CHECK ->
                    bindings[code.readU16(operand)] != THIS && push(bindings[code.readU16(operand)]);
                case PUT_LOC -> {
                    if (sp == 0 || !isValue(stack[--sp])) {
                        yield false;
                    }
                    bindings[code.readU16(operand)] = stack[sp];
                    yield true;
                }
                case SET_LOC_UNINITIALIZED -> {
                    bindings[code.readU16(operand)] = THIS;
                    yield true;
                }
                case GET_ARG -> handled() && parameter(code.readU16(operand));
                case PUSH_I32 -> literal(JSNumber.of(code.readI32(operand)));
                case PUSH_CONST -> {
                    JSValue constant = code.getConstants()[code.readI32(operand)];
                    yield (constant instanceof JSNumber || constant instanceof JSString || constant instanceof JSSymbol)
                            && literal(constant);
                }
                case UNDEFINED -> literal(JSUndefined.INSTANCE);
                case GET_VAR -> {
                    readsUndefined = true;
                    yield "undefined".equals(code.getAtom(code.readI32(operand))) && literal(JSUndefined.INSTANCE);
                }
                case NULL -> literal(JSNull.INSTANCE);
                case PUSH_FALSE, PUSH_TRUE -> literal(JSBoolean.valueOf(opcode == Opcode.PUSH_TRUE));
                case NEG -> handled() && sp > 0 && operand(stack[--sp]) instanceof JSNumber number
                        && literal(JSNumber.of(-number.value()));
                case INC -> sp > 0 && operand(stack[--sp]) instanceof JSNumber number
                        && literal(JSNumber.of(number.value() + 1));
                case ARRAY_FROM -> {
                    int count = code.readU16(operand);
                    yield handled() && (count == 0 ? literal(new Fresh(true)) : superArray(count));
                }
                // array index value -> array index
                case DEFINE_ARRAY_EL -> handled() && sp == 5 && stack[2] == SUPER_ARRAY && isValue(stack[--sp])
                        && operand(stack[3]) instanceof JSNumber index && index.value() == superArguments.length
                        && appendArgument(stack[sp]);
                // newTarget parent array -> object
                case APPLY -> {
                    if (sp != 3 || stack[2] != SUPER_ARRAY) {
                        yield false;
                    }
                    sp = 0;
                    yield handled() && push(SUPER_RESULT);
                }
                case OBJECT -> handled() && literal(new Fresh(false));
                case PUSH_THIS -> (!derived || boundThis) && push(THIS);
                case SPECIAL_OBJECT -> handled() && switch (code.readU8(operand)) {
                    case BytecodeOperands.SPECIAL_OBJECT_THIS_FUNCTION -> push(FUNCTION);
                    case BytecodeOperands.SPECIAL_OBJECT_NEW_TARGET -> push(NEW_TARGET);
                    default -> false;
                };
                case GET_SUPER -> handled() && sp > 0 && stack[--sp] == FUNCTION && push(PARENT);
                case INIT_CTOR -> handled() && construct();
                case DUP -> sp > 0 && push(stack[sp - 1]);
                case DROP -> --sp >= 0;
                case SWAP -> {
                    if (sp < 2) {
                        yield false;
                    }
                    int top = stack[sp - 1];
                    stack[sp - 1] = stack[sp - 2];
                    stack[sp - 2] = top;
                    yield true;
                }
                case GET_FIELD -> sp > 0 && stack[--sp] == THIS && field(names.getPropertyKey(code.readI32(operand)));
                // value this -> value
                case PUT_FIELD -> sp >= 2 && stack[--sp] == THIS
                        && store(Kind.ASSIGN, names.getPropertyKey(code.readI32(operand)), stack[sp - 1]);
                // this value -> this
                case DEFINE_FIELD ->
                    sp >= 2 && store(Kind.DEFINE, names.getPropertyKey(code.readI32(operand)), stack[--sp])
                            && stack[sp - 1] == THIS;
                // this name value -> this
                case DEFINE_PRIVATE_FIELD -> handled() && handled() && sp >= 3 && stack[sp - 3] == THIS
                        && operand(stack[sp - 2]) instanceof JSSymbol name && name.isPrivateName()
                        && store(Kind.DEFINE_PRIVATE, JSPropertyKey.fromSymbol(name), stack[sp - 1]) && (sp -= 2) > 0;
                // this value name -> value
                case PUT_PRIVATE_FIELD -> {
                    if (!handled() || !handled() || sp < 3 || stack[sp - 3] != THIS
                            || !(operand(stack[sp - 1]) instanceof JSSymbol name) || !name.isPrivateName()
                            || !store(Kind.ASSIGN_PRIVATE, JSPropertyKey.fromSymbol(name), stack[sp - 2])) {
                        yield false;
                    }
                    stack[sp - 3] = stack[sp - 2];
                    sp -= 2;
                    yield true;
                }
                default -> false;
            };
        }

        /** Read a field: what this constructor has stored last, or else what its parents have. */
        private boolean field(JSPropertyKey key) {
            for (int i = stores.size() - 1; i >= 0; i--) {
                Store store = stores.get(i);
                if (store.key.equals(key)) {
                    return push(store.source);
                }
            }
            return derived && literal(new ParentField(key));
        }

        /** The instruction runs in a handler, which costs one more poll. */
        private boolean handled() {
            charge++;
            return true;
        }

        private boolean isValue(int item) {
            return item >= 0 || item > SUPER_RESULT && !(operand(item) instanceof JSSymbol);
        }

        private boolean literal(Object value) {
            operands.add(value);
            return push(~(operands.size() - 1));
        }

        private Object operand(int item) {
            return item < 0 && item > SUPER_RESULT ? operands.get(~item) : null;
        }

        /** GET_ARG, and then for a parameter with a default the test for undefined and the default. */
        private boolean parameter(int index) {
            int end = pc + DEFAULT_TEST_BYTES;
            if (end >= code.getLength() || code.readOpcode(pc) != OpcodeCodes.DUP) {
                return push(index);
            }
            if (code.readOpcode(pc + 1) != OpcodeCodes.UNDEFINED || code.readOpcode(pc + 2) != OpcodeCodes.STRICT_EQ
                    || code.readOpcode(pc + 3) != OpcodeCodes.IF_FALSE
                    || code.readOpcode(end - 1) != OpcodeCodes.DROP) {
                return false;
            }
            int join = end - 1 + code.readI32(pc + 4);
            Opcode opcode = Opcode.decode(code.getInstructions()[end]);
            pc = end + opcode.getSize();
            // The value is stored by DUP and PUT_ARG and joins the path of an argument that is not undefined.
            if (pc + DEFAULT_STORE_BYTES != join || join > code.getLength() || !decode(opcode, end + 1)
                    || !(operand(stack[--sp]) instanceof JSValue value) || code.readOpcode(pc) != OpcodeCodes.DUP
                    || code.readOpcode(pc + 1) != Opcode.PUT_ARG.getCode() || code.readU16(pc + 2) != index) {
                return false;
            }
            pc = join;
            return handled() && literal(new Defaulted(index, value));
        }

        /** The values above the parent are the arguments of the super call. */
        private boolean passArguments(int first, int count) {
            if (sp - count != first || stack[first - 1] != PARENT) {
                return false;
            }
            superArguments = count == 0 ? new int[0] : Arrays.copyOfRange(stack, first, sp);
            return Arrays.stream(superArguments).allMatch(this::isValue);
        }

        private boolean push(int item) {
            if (sp == MAX_STACK) {
                return false;
            }
            stack[sp++] = item;
            return true;
        }

        private boolean returnsInstance(int item) {
            return item == THIS || operand(item) == JSUndefined.INSTANCE;
        }

        private boolean store(Kind kind, JSPropertyKey key, int source) {
            // Elements live outside the shape.
            return isValue(source) && key.toArrayIndex() < 0 && stores.add(new Store(kind, key, source));
        }

        /** A super call with more than three arguments collects them. Stack: parent args -> parent array. */
        private boolean superArray(int count) {
            if (superArguments != null || stack[0] != NEW_TARGET || !passArguments(2, count)) {
                return false;
            }
            sp = 2;
            return push(SUPER_ARRAY);
        }
    }

    /** A parameter with a default value, which must be a literal. */
    record Defaulted(int parameter, JSValue value) {
    }

    /** An empty array or object that each instance gets anew. */
    record Fresh(boolean array) {
    }

    enum Kind {
        ASSIGN,
        ASSIGN_PRIVATE,
        DEFINE,
        DEFINE_PRIVATE
    }

    /** A read of a field that a parent has stored and this constructor has not. */
    record ParentField(JSPropertyKey key) {
    }

    /**
     * A store on the new object.
     *
     * @param key
     *            the property key, for a private field the name in the class's code
     * @param source
     *            the index of a parameter, or the complement of the index of an operand
     */
    record Store(Kind kind, JSPropertyKey key, int source) {
    }
}
