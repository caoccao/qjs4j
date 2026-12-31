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
package com.caoccao.qjs4j.vm.codegen;

import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.function.NumberFunction;
import com.caoccao.qjs4j.core.function.NumberMethod;
import com.caoccao.qjs4j.core.function.NumberStore;
import com.caoccao.qjs4j.core.property.CachedLayout;
import com.caoccao.qjs4j.core.property.GlobalVariableCache;
import com.caoccao.qjs4j.core.property.JSPropertyCache;
import com.caoccao.qjs4j.core.property.JSShape;
import com.caoccao.qjs4j.core.value.JSCatchOffset;
import com.caoccao.qjs4j.core.value.JSInternalValue;
import com.caoccao.qjs4j.core.value.JSStackValue;
import com.caoccao.qjs4j.utils.jvm.JvmClass;
import com.caoccao.qjs4j.utils.jvm.JvmCode;
import com.caoccao.qjs4j.vm.CallFrame;
import com.caoccao.qjs4j.vm.Interpreter;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VarRef;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.bytecode.BytecodeOperands;
import com.caoccao.qjs4j.vm.codegen.FunctionState.Addresses;
import com.caoccao.qjs4j.vm.codegen.FunctionState.Elements;
import com.caoccao.qjs4j.vm.codegen.FunctionState.Form;
import com.caoccao.qjs4j.vm.codegen.FunctionState.Item;
import com.caoccao.qjs4j.vm.function.FunctionTemplate;
import com.caoccao.qjs4j.vm.loop.BranchingValueLoop;
import com.caoccao.qjs4j.vm.loop.PrivateField;
import com.caoccao.qjs4j.vm.loop.ValueLoop;
import com.caoccao.qjs4j.vm.opcode.IteratorOpcodes;
import com.caoccao.qjs4j.vm.opcode.Opcode;
import com.caoccao.qjs4j.vm.opcode.OpcodeHandler;

import java.lang.invoke.MethodHandles;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Turns the bytecode of a function into JVM bytecode, one instruction after another, as the baseline compilers of V8
 * do. Unlike the plan of a loop, the code does whatever the function does. It calls other functions, creates objects
 * and throws, and the interpreter can take over at each instruction, because the state there is the same.
 * <p>
 * The locals and the operands are local variables of the JVM method, and numbers among them need no objects. The
 * compiler follows the {@linkplain FunctionState form} of each value. It assumes that arithmetic works on numbers and
 * that integers stay integers, unless the {@link FunctionProfile} says otherwise for the instruction. Where that turns
 * out to be wrong, the interpreter goes on, and the profile learns. HotSpot does all other optimization, and a function
 * that calls few others gets their code as a part of its own.
 * <p>
 * The code can also start at the header of a loop that the interpreter runs. It then works on the frame of the
 * interpreter, which goes on where the code ends.
 */
final class FunctionCompiler {
    private static final JvmClass.Member ACCEPTS_NUMBER = JvmClass.Member.method(NumberStore.class, "accepts",
            boolean.class, JSValue.class, double.class);
    private static final JvmClass.Member APPLY = JvmClass.Member.method(CompiledFunction.class, "apply", JSValue.class,
            VirtualMachine.class, CallFrame.class, JSValue.class, JSValue.class, JSValue[].class, int.class);
    private static final JvmClass.Member ARGUMENT = JvmClass.Member.staticMethod(CompiledFunction.class, "argument",
            JSValue.class, JSValue[].class, int.class, int.class);
    /** The homes of the arguments of the call, which nothing changes, start here and go down. */
    private static final int ARGUMENT_HOME = -3;
    private static final JvmClass.Member BOOLEAN_OF = JvmClass.Member.staticMethod(JSBoolean.class, "valueOf",
            JSBoolean.class, boolean.class);
    private static final JvmClass.Member CALL = JvmClass.Member.method(CompiledFunction.class, "call", JSValue.class,
            VirtualMachine.class, CallFrame.class, JSValue.class, JSValue.class, int.class, JSValue.class, double.class,
            JSValue.class, double.class, JSValue.class, double.class, JSValue.class, double.class);
    private static final JvmClass.Member CAPTURES = JvmClass.Member.field(StackFrame.class, "varRefs", VarRef[].class);
    private static final JvmClass.Member CLOSE_LOCAL = JvmClass.Member.method(StackFrame.class, "closeLocal",
            void.class, int.class);
    private static final JvmClass.Member COMPARE = JvmClass.Member.staticMethod(FunctionRuntime.class, "compare",
            boolean.class, double.class, double.class, int.class);
    private static final JvmClass.Member DETACH_LOCAL = JvmClass.Member.method(StackFrame.class, "detachLocalVarRef",
            void.class, int.class);
    private static final JvmClass.Member FIND = JvmClass.Member.staticMethod(CompiledFunction.class, "find",
            CompiledFunction.class, JSValue.class, VirtualMachine.class);
    private static final JvmClass.Member GET_ARGUMENT = JvmClass.Member.method(StackFrame.class, "getArgument",
            JSValue.class, int.class);
    private static final JvmClass.Member GET_CAPTURES = JvmClass.Member.method(JSBytecodeFunction.class, "getVarRefs",
            VarRef[].class);
    private static final JvmClass.Member GET_VARIABLE = JvmClass.Member.method(VarRef.class, "get", JSValue.class);
    private static final JvmClass.Member INT32 = JvmClass.Member.staticMethod(Interpreter.class, "int32", int.class,
            double.class);
    private static final JvmClass.Member IS_NULLISH = JvmClass.Member.staticMethod(JSTypeChecking.class, "isNullish",
            boolean.class, JSValue.class);
    private static final JvmClass.Member IS_SAME_TEXT = JvmClass.Member.staticMethod(JSString.class, "isSameText",
            boolean.class, JSValue.class, JSString.class);
    private static final JvmClass.Member IS_UNDETECTABLE = JvmClass.Member.staticMethod(BranchingValueLoop.class,
            "isUndetectable", boolean.class, JSValue.class);
    private static final int KINDS = Kind.values().length;
    private static final JvmClass.Member LOCALS = JvmClass.Member.field(StackFrame.class, "locals", JSValue[].class);
    /** The arguments of a built-in function with which the code calls it itself. */
    private static final int MAX_BUILTIN_ARGUMENTS = 4;
    /** HotSpot does not compile a method with more bytes than this. */
    private static final int MAX_CODE_SIZE = 8000;
    /** The layouts that the code compares a receiver with before it asks the cache. */
    private static final int MAX_LAYOUTS = 2;
    /** The rounds after which the forms of all values have to be known. */
    private static final int MAX_ROUNDS = 40;
    /** More operands than any instruction sequence here has at a time. */
    private static final int MAX_STACK = 26;
    private static final String NAME = FunctionCompiler.class.getPackageName().replace('.', '/') + "/Generated";
    private static final JvmClass.Member NUMBER = JvmClass.Member.field(VirtualMachine.class, "number", double.class);
    private static final JvmClass.Member NUMBER_OF = JvmClass.Member.staticMethod(JSNumber.class, "of", JSNumber.class,
            double.class);
    private static final JvmClass.Member NUMBER_OF_INTEGER = JvmClass.Member.staticMethod(JSNumber.class, "of",
            JSNumber.class, int.class);
    private static final JvmClass.Member PC = JvmClass.Member.field(CallFrame.class, "pc", int.class);
    private static final JvmClass.Member PENDING_EXCEPTION = JvmClass.Member.field(VirtualMachine.class,
            "pendingException", JSValue.class);
    private static final int PUBLIC = 1;
    private static final JvmClass.Member READ_LAYOUT = JvmClass.Member.staticMethod(CachedLayout.class, "read",
            JSValue.class, JSValue.class, Class.class, JSShape.class, int.class, int.class);
    private static final JvmClass.Member REMAINDER = JvmClass.Member.staticMethod(LoopCompiler.class, "remainder",
            double.class, double.class, double.class);
    private static final JvmClass.Member RUN = JvmClass.Member.method(CompiledRegion.class, "run", boolean.class,
            VirtualMachine.class, StackFrame.class, int.class);
    /** The home of a value that is gone after a few instructions. */
    private static final int SCRATCH_HOME = -10;
    private static final JvmClass.Member SET_VARIABLE = JvmClass.Member.method(VarRef.class, "set", void.class,
            JSValue.class);
    private static final JvmClass.Member THIS_ARGUMENT = JvmClass.Member.method(CallFrame.class, "getThisArg",
            JSValue.class);
    private static final int THIS_HOME = -2;
    private static final JvmClass.Member TO_NUMBER = JvmClass.Member.staticMethod(JSArray.class, "toDenseNumber",
            double.class, JSValue.class);
    private static final int UNASSIGNED = -1;
    private static final JvmClass.Member UNSIGNED = JvmClass.Member.staticMethod(Integer.class, "toUnsignedLong",
            long.class, int.class);

    /** The slot with the arguments of a function that takes them in an array. */
    private int arguments;
    private final Bytecode bytecode;
    /** The slot with the code of the function that a call reaches. */
    private int callable;
    private int callee;
    private int caller;
    /** Whether this round has found out something that the code so far does not know about. */
    private boolean changed;
    private JvmCode code;
    /** Whether {@code new} can call the code. */
    private final boolean constructs;
    /** The realm of the function. */
    private final JSContext context;
    private int count;
    /** The ends of the code where the interpreter takes over, by the locals and the reason. */
    private final Map<List<Object>, JvmCode.Label> endings = new HashMap<>();
    /** What is known at each place that a jump leads to. */
    private final FunctionState[] entries;
    private final FunctionFacts facts;
    /** The slots that have a value from the start on. */
    private BitSet fixed;
    /** The slot for the frame, which is null until something needs one. */
    private int frame;
    private final JSBytecodeFunction function;
    private final BitSet headers = new BitSet();
    /** The slot with the jumps back that are left until the next poll. */
    private int jumps;
    /** Whether the code keeps the variables that closures share itself. Otherwise they are in a {@link StackFrame}. */
    private final boolean keepsVariables;
    private final JvmCode.Label[] labels;
    /** The slot with the locals of {@link #stackFrame}. */
    private int locals;
    /** Whether the arguments object shares the parameters. */
    private final boolean mapsArguments;
    /** Whether the code needs a frame, counts as an activation and uses captured variables. */
    private boolean needsFrame = true;
    private boolean needsVariables = true;
    private int next;
    /** Code that belongs behind the rest, because it hardly ever runs. */
    private final ArrayList<Runnable> outside = new ArrayList<>();
    /** The parameters whose arguments are the first values of the first locals. */
    private final int parameters;
    /** The position of the present instruction. */
    private int pc;
    /** The slot with the position at which the interpreter takes over. */
    private int position;
    private final FunctionProfile profile;
    private int receiver;
    /** The ways of exceptions by the handler and the values there. */
    private final Map<List<Object>, Route> routes = new HashMap<>();
    /** Whether the present instruction runs something that can use up the Java stack. */
    private boolean runsOther;
    /** A frame that shows what the variables hold, for the code that goes on with loops of the interpreter, or null. */
    private final StackFrame sample;
    private final BitSet shared;
    /** The present instruction. */
    private Site site;
    /** The variables of the values by their home and their kind. */
    private final Map<Integer, Integer> slots = new HashMap<>();
    private int stackFrame;
    /** What the code starts with. That is a place it goes through in any case if it {@link #startsAnywhere}. */
    private final int start;
    /** Whether that code starts at any loop. Otherwise it only knows the one that the frame is at. */
    private final boolean startsAnywhere;
    private FunctionState state;
    private final FunctionTemplate template;
    private JvmClass type;
    private boolean usedFrame;
    private boolean usedVariables;
    /** Whether the variables that other code can see make a {@link StackFrame} necessary from the start. */
    private final boolean usesStackFrame;
    /** The slot with the variables that the function has captured. */
    private int variables;
    private int virtualMachine;
    private final boolean wide;

    private FunctionCompiler(JSBytecodeFunction function, FunctionProfile profile, StackFrame sample, int start) {
        this.function = function;
        this.profile = profile;
        this.sample = sample;
        this.start = start;
        startsAnywhere = sample != null && start == 0;
        template = function.getTemplate();
        context = function.getHomeContext();
        bytecode = template.bytecode;
        facts = profile.getFacts();
        entries = new FunctionState[bytecode.getLength() + 1];
        labels = new JvmCode.Label[entries.length];
        parameters = Math.min(StackFrame.positionalParameterCount(function), bytecode.getLocalCount());
        shared = (BitSet) facts.shared.clone();
        mapsArguments = facts.argumentsObjects > 0 && profile.mapsArguments(function);
        if (mapsArguments) {
            shared.set(0, parameters);
        }
        wide = sample == null
                && (facts.argumentsObjects > 0 || facts.usesRest || parameters > CompiledFunction.DIRECT_ARGUMENTS
                        || facts.arguments > CompiledFunction.DIRECT_ARGUMENTS);
        keepsVariables = sample == null && !facts.makesReferences && facts.argumentsObjects <= 1
                && Arrays.stream(bytecode.getConstants())
                        .allMatch(constant -> !(constant instanceof JSBytecodeFunction code)
                                || OpcodeHandler.createsClosureAlone(function, code));
        usesStackFrame = sample != null
                || !keepsVariables && (!shared.isEmpty() || facts.argumentsObjects > 0 || facts.usesRest);
        constructs = sample == null && template.constructor && !facts.usesNewTarget && !function.isDerivedConstructor();
        for (int position = 0; position < bytecode.getLength();) {
            Opcode opcode = opcodeAt(position);
            int target = facts.targetOf(opcode, position);
            if (target >= 0 && target <= position) {
                headers.set(target);
            }
            position += opcode.getSize();
        }
    }

    /**
     * Read or store a number of the receiver without a call, as {@code DataView.prototype.getInt32} does. The
     * interpreter takes over if it is another function, or if this one has to throw.
     */
    private boolean accessNumber(int argumentCount, JSNativeCallback.Direct callback) {
        NumberMethod read = callback instanceof JSNativeCallback.Pure pure ? pure.numberMethod() : null;
        NumberStore write = callback.numberStore();
        int operands = read != null ? read.arity() : 2;
        if (read == null && write == null || argumentCount < operands || profile.isGeneral(pc)) {
            return false;
        }
        for (int i = 0; i < operands; i++) {
            Item operand = state.peek(argumentCount - 1 - i);
            if (operand.form() == Form.BOOLEAN || operand.form() == Form.CONSTANT && !isNumeric(operand)) {
                return false;
            }
        }
        boolean matters = argumentCount > operands && (read != null ? read.truthy() : write.truthy()) != null;
        Item option = matters ? state.peek(argumentCount - 1 - operands) : Item.constant(JSUndefined.INSTANCE);
        pushBuiltinCheck(toReference(argumentCount + 1), callback).jump(JvmCode.IFEQ, exit());
        Item self = toReference(argumentCount);
        Item[] numbers = new Item[operands];
        for (int i = 0; i < operands; i++) {
            numbers[i] = toNumber(argumentCount - 1 - i);
        }
        int home = state.findHome();
        int result = read != null ? slot(Kind.NUMBER, home) : UNASSIGNED;
        if (option.form() == Form.CONSTANT) {
            accessNumber(read, write, Interpreter.truthy((JSValue) option.detail()), self, numbers, result);
        } else {
            JvmCode.Label truthy = new JvmCode.Label();
            JvmCode.Label end = new JvmCode.Label();
            jumpIf(option, true, truthy);
            accessNumber(read, write, false, self, numbers, result);
            code.jump(JvmCode.GOTO, end);
            code.bind(truthy);
            accessNumber(read, write, true, self, numbers, result);
            code.bind(end);
        }
        boolean integer = read != null && read.bits() < Integer.SIZE;
        if (read != null) {
            code.load(double.class, result);
            LoopCompiler.jumpIfNumber(code, false, exit());
            if (integer) {
                code.load(double.class, result).emit(JvmCode.D2I).store(int.class, slot(Kind.INTEGER, home));
            }
        }
        drop(argumentCount + 2);
        state.push(read == null
                ? Item.constant(JSUndefined.INSTANCE)
                : Item.of(integer ? Form.INTEGER : Form.NUMBER, home));
        return true;
    }

    private void accessNumber(NumberMethod read, NumberStore write, boolean option, Item self, Item[] numbers,
            int result) {
        if (read != null) {
            code.push(read.select(option).operation(), NumberMethod.Operation.class);
            pushReference(self);
            pushNumber(numbers.length == 0 ? Item.constant(JSNumber.of(0)) : numbers[0])
                    .invoke(LoopCompiler.COMPUTE_METHOD).store(double.class, result);
            return;
        }
        NumberStore store = write.select(option);
        code.push(store, NumberStore.class);
        pushReference(self);
        pushNumber(numbers[0]).invoke(ACCEPTS_NUMBER).jump(JvmCode.IFEQ, exit());
        code.push(store, NumberStore.class);
        pushReference(self);
        pushNumber(numbers[0]);
        pushNumber(numbers[1]).invoke(LoopCompiler.STORE_NUMBER);
    }

    /** Read or store a private field. */
    private void accessPrivateField(Item name, Item object, Item value) {
        PrivateField field = profile.getPrivateField((JSSymbol) name.detail());
        int home = state.findHome();
        int slot = slot(Kind.REFERENCE, home);
        JvmCode.Label other = new JvmCode.Label();
        Runnable access = () -> {
            code.load(VirtualMachine.class, virtualMachine);
            pushFrame();
            pushReference(object);
            pushReference(name);
            if (value == null) {
                code.push(JSUndefined.INSTANCE, JSValue.class).push(0);
            } else {
                pushReference(value).push(1);
            }
            runtime(JSValue.class, "accessPrivateField", VirtualMachine.class, CallFrame.class, JSValue.class,
                    JSValue.class, JSValue.class, boolean.class);
            checkReturned();
            code.store(JSValue.class, slot);
        };
        if (value == null) {
            code.load(VirtualMachine.class, virtualMachine).push(field, PrivateField.class);
            pushReference(object);
            runtime(JSValue.class, "getPrivateField", VirtualMachine.class, PrivateField.class, JSValue.class)
                    .store(JSValue.class, slot);
            code.load(JSValue.class, slot).jump(JvmCode.IFNULL, other);
            detour(other, access);
            drop(1);
            state.push(Item.of(Form.REFERENCE, home));
            return;
        }
        code.push(field, PrivateField.class);
        pushReference(object);
        pushReference(value);
        runtime(boolean.class, "putPrivateField", PrivateField.class, JSValue.class, JSValue.class).jump(JvmCode.IFEQ,
                other);
        detour(other, access);
        drop(2);
        state.push(value);
    }

    private void add() {
        Item left = state.peek(1);
        Item right = state.peek(0);
        boolean numeric = isNumeric(left) && isNumeric(right);
        if (!numeric && (profile.isGeneral(pc) || template.caches.hasConcatenation(pc)
                || left.detail() instanceof JSString || right.detail() instanceof JSString)) {
            code.load(VirtualMachine.class, virtualMachine);
            pushPair(left);
            pushPair(right);
            runtime(JSValue.class, "add", VirtualMachine.class, JSValue.class, double.class, JSValue.class,
                    double.class);
            keepResult(2, () -> execute(left, right));
            return;
        }
        if (isInteger(left) && isInteger(right)) {
            boolean wraps = isMasked(next);
            if (wraps || !profile.isGeneral(pc)) {
                pushInteger(left);
                pushInteger(right);
                int slot = keepInteger(2, JvmCode.IADD);
                if (!wraps) {
                    checkSum(left, right, slot, false);
                }
                return;
            }
        }
        calculate(JvmCode.DADD);
    }

    /**
     * Add a constant to the top operand.
     *
     * @param operands
     *            1 if the sum replaces the operand, or 0 if it goes on top
     */
    private void addConstant(int amount, int operands) {
        Item item = toNumber(0);
        if (isInteger(item) && !profile.isGeneral(pc)) {
            pushInteger(item).push(amount);
            checkSum(item, Item.constant(JSNumber.of(amount)), keepInteger(operands, JvmCode.IADD), false);
        } else {
            pushNumber(item).push((double) amount);
            keepNumber(operands, JvmCode.DADD);
        }
    }

    private void addSlots(BitSet result, Item item) {
        Kind[] kinds = switch (item.form()) {
            case ANY -> new Kind[]{Kind.REFERENCE, Kind.NUMBER};
            case INTEGER, BOOLEAN -> new Kind[]{Kind.INTEGER};
            case ADDRESS -> item.addresses().size() > 1 ? new Kind[]{Kind.INTEGER} : new Kind[0];
            case NUMBER -> new Kind[]{Kind.NUMBER};
            case REFERENCE -> new Kind[]{Kind.REFERENCE};
            case ITERATOR -> new Kind[]{Kind.INTERNAL, Kind.INTEGER};
            case INTERNAL -> new Kind[]{Kind.INTERNAL};
            case NEXT -> item.detail() == null ? new Kind[]{Kind.INTERNAL} : new Kind[0];
            default -> new Kind[0];
        };
        for (Kind kind : kinds) {
            result.set(slot(kind, item.home()));
        }
        if (item.detail() instanceof Elements elements) {
            elements.items().forEach(element -> addSlots(result, element));
        }
    }

    private int allocate(Class<?> type) {
        return code.addLocal(type);
    }

    /** Give a local the value of the top operand, which stays. */
    private void assign(int local) {
        if (shared.get(local)) {
            if (keepsVariables) {
                code.load(VarRef.class, slot(Kind.VARIABLE, local));
                pushReference(state.peek(0)).invoke(SET_VARIABLE);
            } else {
                code.load(JSValue[].class, locals).push(local);
                pushReference(state.peek(0)).emit(JvmCode.AASTORE);
            }
            return;
        }
        release(local);
        Item value = state.peek(0);
        if (local < parameters) {
            state.arguments = false;
        }
        if (value.form() == Form.CONSTANT) {
            state.locals[local] = value.at(local);
            return;
        }
        if (value.home() != local) {
            convert(value, Item.of(value.form(), local));
        }
        state.locals[local] = new Item(value.form(), local, null, value.hole());
    }

    /** Compute with two numbers. */
    private void calculate(int operation) {
        Item left = toNumber(1);
        Item right = toNumber(0);
        pushNumber(left);
        pushNumber(right);
        keepNumber(2, operation);
    }

    /**
     * Do something with two operands that need not be numbers.
     *
     * @param order
     *            the method that finds a number for two strings or BigInts, which the operation compares with 0 in
     *            place of the operands, or null for arithmetic
     */
    private void calculateGenerally(Runnable operation, Form form, String order) {
        Item left = state.peek(1);
        Item right = state.peek(0);
        JvmCode.Label other = new JvmCode.Label();
        JvmCode.Label done = new JvmCode.Label();
        JvmCode.Label ready = new JvmCode.Label();
        int home = state.findHome();
        int x = slot(Kind.NUMBER, home);
        int y = slot(Kind.NUMBER, state.findHome(home + 1));
        pushPair(left);
        runtime(double.class, "numberOf", JSValue.class, double.class).store(double.class, x);
        pushPair(right);
        runtime(double.class, "numberOf", JSValue.class, double.class).store(double.class, y);
        code.load(double.class, x);
        LoopCompiler.jumpIfNumber(code, false, other);
        code.load(double.class, y);
        LoopCompiler.jumpIfNumber(code, false, other);
        if (order != null) {
            code.bind(ready);
        }
        code.load(double.class, x).load(double.class, y);
        operation.run();
        int reference = slot(Kind.REFERENCE, home);
        if (form == Form.BOOLEAN) {
            code.store(int.class, slot(Kind.INTEGER, home));
        } else {
            code.store(double.class, x).emit(JvmCode.ACONST_NULL).store(JSValue.class, reference);
        }
        code.bind(done);
        int opcode = bytecode.readOpcode(pc);
        outside(() -> {
            code.bind(other);
            pushPair(left);
            pushPair(right);
            if (order != null) {
                runtime(double.class, order, JSValue.class, double.class, JSValue.class, double.class)
                        .store(double.class, x);
                code.push(0.0).store(double.class, y);
                code.load(double.class, x);
                LoopCompiler.jumpIfNumber(code, true, ready);
            } else {
                code.push(opcode);
                runtime(JSValue.class, "calculateBigInts", JSValue.class, double.class, JSValue.class, double.class,
                        int.class).store(JSValue.class, reference);
                code.load(JSValue.class, reference).jump(JvmCode.IFNONNULL, done);
            }
            execute(left, right);
            if (form == Form.BOOLEAN) {
                runtime(boolean.class, "isTrue", JSValue.class).store(int.class, slot(Kind.INTEGER, home));
            } else {
                code.store(JSValue.class, reference);
            }
            code.jump(JvmCode.GOTO, done);
        });
        drop(2);
        state.push(Item.of(form == Form.BOOLEAN ? Form.BOOLEAN : Form.ANY, home));
    }

    private void call(int argumentCount) {
        Item target = state.peek(argumentCount + 1);
        Item self = state.peek(argumentCount);
        if (target.sample() instanceof JSNativeFunction builtin && callBuiltin(argumentCount, builtin)) {
            return;
        }
        callAny(argumentCount, target, self);
        keepReturned(argumentCount + 2);
    }

    /** Call whatever the operands say, and leave what that returns on the operand stack of the JVM. */
    private void callAny(int argumentCount, Item target, Item self) {
        runsOther = true;
        pushReference(target).load(VirtualMachine.class, virtualMachine).invoke(FIND);
        code.emit(JvmCode.DUP).store(CompiledFunction.class, callable).jump(JvmCode.IFNULL, exit());
        code.load(CompiledFunction.class, callable).load(VirtualMachine.class, virtualMachine);
        pushFrame();
        pushReference(target);
        pushReference(self);
        if (argumentCount <= CompiledFunction.DIRECT_ARGUMENTS) {
            code.push(argumentCount);
            for (int i = 0; i < CompiledFunction.DIRECT_ARGUMENTS; i++) {
                pushPair(i < argumentCount ? state.peek(argumentCount - 1 - i) : Item.constant(JSUndefined.INSTANCE));
            }
            code.invoke(CALL);
        } else {
            pushOperands(argumentCount);
            code.push(argumentCount).invoke(APPLY);
        }
    }

    /**
     * Call a built-in function that the code has reached so far.
     *
     * @return false if there is no better way than for any other function
     */
    private boolean callBuiltin(int argumentCount, JSNativeFunction builtin) {
        JSNativeCallback callback = builtin.getCallback();
        if (builtin.requiresNew() || builtin.belongsToHost() || builtin.getRealmContext() != context
                || argumentCount > MAX_BUILTIN_ARGUMENTS
                || builtin.getCallingConvention() == CallingConvention.FORWARD) {
            return false;
        }
        if (callback instanceof JSNativeCallback.Pure pure && pure.numberFunction() != null
                && compute(argumentCount, callback, pure.numberFunction())) {
            return true;
        }
        if (callback instanceof JSNativeCallback.Direct method && accessNumber(argumentCount, method)) {
            return true;
        }
        Item target = toReference(argumentCount + 1);
        Item self = toReference(argumentCount);
        Item[] operands = Arrays.copyOfRange(state.stack, state.depth - argumentCount, state.depth);
        int home = state.findHome();
        int value = slot(Kind.REFERENCE, home);
        JvmCode.Label other = new JvmCode.Label();
        pushBuiltinCheck(target, callback).jump(JvmCode.IFEQ, other);
        boolean direct = callback instanceof JSNativeCallback.Direct && argumentCount <= 2;
        boolean pure = direct && callback instanceof JSNativeCallback.Pure known
                && known.contract() != JSNativeCallback.Contract.LINKING;
        code.load(VirtualMachine.class, virtualMachine);
        if (direct) {
            boolean numeric = pure && argumentCount > 0
                    && Arrays.stream(operands).allMatch(FunctionCompiler::isNumeric);
            if (!pure) {
                pushFrame();
            }
            code.push(callback, pure ? JSNativeCallback.Pure.class : JSNativeCallback.Direct.class);
            pushReference(self).push(argumentCount);
            for (int i = 0; i < 2; i++) {
                if (numeric) {
                    pushNumber(i < argumentCount ? operands[i] : Item.constant(JSNumber.of(0)));
                } else {
                    pushReference(i < argumentCount ? operands[i] : Item.constant(JSUndefined.INSTANCE));
                }
            }
            runsOther = true;
            if (pure) {
                Class<?> operand = numeric ? double.class : JSValue.class;
                runtime(JSValue.class, "evaluate", VirtualMachine.class, JSNativeCallback.Pure.class, JSValue.class,
                        int.class, operand, operand);
            } else {
                runtime(JSValue.class, "callDirect", VirtualMachine.class, CallFrame.class,
                        JSNativeCallback.Direct.class, JSValue.class, int.class, JSValue.class, JSValue.class);
            }
            code.store(JSValue.class, value).load(JSValue.class, value).jump(JvmCode.IFNULL, other);
        } else {
            pushFrame();
            code.push(callback, JSNativeCallback.class);
            pushReference(target);
            pushReference(self);
            pushOperands(argumentCount);
            runtime(JSValue.class, "callNative", VirtualMachine.class, CallFrame.class, JSNativeCallback.class,
                    JSValue.class, JSValue.class, JSValue[].class).store(JSValue.class, value);
        }
        if (!pure) {
            code.load(JSValue.class, value).push(CompiledFunction.THROWN, JSValue.class).jump(JvmCode.IF_ACMPEQ,
                    thrown());
        }
        detour(other, () -> {
            callAny(argumentCount, target, self);
            checkReturned();
            code.load(VirtualMachine.class, virtualMachine).get(NUMBER);
            runtime(JSValue.class, "box", JSValue.class, double.class).store(JSValue.class, value);
        });
        drop(argumentCount + 2);
        state.push(Item.of(Form.REFERENCE, home));
        return true;
    }

    /** Leave if a local has no value yet. */
    private void checkInitialized(int local) {
        if (shared.get(local)) {
            pushShared(local).push(VirtualMachine.UNINITIALIZED_MARKER, JSValue.class).jump(JvmCode.IF_ACMPEQ, exit());
            return;
        }
        checkInitialized(state.locals[local]);
    }

    private void checkInitialized(Item item) {
        if (item.hole()) {
            pushReference(item).push(VirtualMachine.UNINITIALIZED_MARKER, JSValue.class).jump(JvmCode.IF_ACMPEQ,
                    exit());
            if (item.form() != Form.CONSTANT) {
                state.refine(item, new Item(item.form(), item.home(), item.detail(), false));
            }
        }
    }

    /** Leave if a key needs a conversion that can run code of the script. */
    private void checkKey(Item key) {
        if (key.generalForm() == Form.REFERENCE || key.form() == Form.ANY) {
            pushPair(key);
            runtime(boolean.class, "isKey", JSValue.class, double.class).jump(JvmCode.IFEQ, exit());
        }
    }

    /** Go to the handler if the reference on the operand stack of the JVM says that a call has thrown. */
    private void checkReturned() {
        int slot = slot(Kind.REFERENCE, SCRATCH_HOME);
        code.store(JSValue.class, slot).load(JSValue.class, slot).push(CompiledFunction.THROWN, JSValue.class)
                .jump(JvmCode.IF_ACMPEQ, thrown());
        code.load(JSValue.class, slot);
    }

    /** Leave if an integer sum has not been one. A constant cannot make it wrap around in both directions. */
    private void checkSum(Item left, Item right, int sum, boolean difference) {
        code.load(int.class, sum);
        pushInteger(left);
        if (right.detail() instanceof JSNumber constant) {
            code.jump(constant.value() >= 0 != difference ? JvmCode.IF_ICMPLT : JvmCode.IF_ICMPGT, exit());
            return;
        }
        // The operands have the same sign, or different ones for a difference, and the result has another one.
        code.emit(JvmCode.IXOR);
        if (difference) {
            pushInteger(left);
            pushInteger(right).emit(JvmCode.IXOR);
        } else {
            code.load(int.class, sum);
            pushInteger(right).emit(JvmCode.IXOR);
        }
        code.emit(JvmCode.IAND).jump(JvmCode.IFLT, exit());
    }

    /** Remove the record of an iterator from below other operands. Return false if the interpreter has to do that. */
    private boolean closeIterator() {
        int marker = findMarker(state);
        if (marker < 2 || !((JSCatchOffset) state.stack[marker].detail()).isIteratorCloseMarker()) {
            return false;
        }
        Item iterator = state.stack[marker - 2];
        Item method = state.stack[marker - 1];
        Item end = state.stack[marker];
        JvmCode.Label general = new JvmCode.Label();
        if (iterator.form() == Form.ELEMENTS) {
            if (method.detail() != IteratorOpcodes.ITERATOR_DONE) {
                // Only a script that has changed how arrays iterate can notice this. It gets it from the interpreter.
                code.load(VirtualMachine.class, virtualMachine);
                runtime(boolean.class, "hasNothingToClose", VirtualMachine.class).jump(JvmCode.IFEQ, exit());
            }
            removeIterator(marker);
            return true;
        }
        loadInternal(method);
        code.jump(JvmCode.IFNONNULL, general);
        code.load(VirtualMachine.class, virtualMachine);
        runtime(boolean.class, "hasNothingToClose", VirtualMachine.class).jump(JvmCode.IFEQ, general);
        JvmCode.Label done = new JvmCode.Label();
        code.bind(done);
        outside(() -> {
            code.bind(general);
            loadInternal(method);
            code.push(IteratorOpcodes.ITERATOR_DONE, JSStackValue.class).jump(JvmCode.IF_ACMPEQ, done);
            pushOnFrame(iterator, method, end);
            // If closing it throws, nobody closes it again.
            code.push(IteratorOpcodes.ITERATOR_DONE, JSStackValue.class).store(JSStackValue.class,
                    slot(Kind.INTERNAL, method.home()));
            code.load(StackFrame.class, stackFrame);
            runtime(boolean.class, "execute", StackFrame.class).jump(JvmCode.IFEQ, thrown());
            code.jump(JvmCode.GOTO, done);
        });
        removeIterator(marker);
        return true;
    }

    /** Compare two operands with a relational operator. */
    private void compare(Opcode opcode) {
        if (profile.isGeneral(pc)) {
            calculateGenerally(() -> code.push(opcode.getCode()).invoke(COMPARE), Form.BOOLEAN, "order");
            return;
        }
        Item left = toNumber(1);
        Item right = toNumber(0);
        drop(2);
        boolean integers = isInteger(left) && isInteger(right);
        test((expected, target) -> {
            boolean less = opcode == Opcode.LT || opcode == Opcode.LTE;
            boolean strict = opcode == Opcode.LT || opcode == Opcode.GT;
            if (integers) {
                pushInteger(left);
                pushInteger(right).jump(less == expected
                        ? strict == expected ? JvmCode.IF_ICMPLT : JvmCode.IF_ICMPLE
                        : strict == expected ? JvmCode.IF_ICMPGT : JvmCode.IF_ICMPGE, target);
                return;
            }
            // Every comparison with NaN is false.
            pushNumber(left);
            pushNumber(right).emit(less ? JvmCode.DCMPG : JvmCode.DCMPL)
                    .jump(less == expected
                            ? strict == expected ? JvmCode.IFLT : JvmCode.IFLE
                            : strict == expected ? JvmCode.IFGT : JvmCode.IFGE, target);
        });
    }

    /** Compute a function of numbers instead of calling it. The interpreter takes over if it is another function. */
    private boolean compute(int argumentCount, JSNativeCallback callback, NumberFunction function) {
        NumberFunction.Form form = function.form();
        int operands = function.folds() ? argumentCount : form.arity;
        if (!function.accepts(argumentCount) || operands < form.arity || profile.isGeneral(pc)) {
            return false;
        }
        boolean integers = function.integers() != null;
        for (int i = 0; i < operands; i++) {
            Item operand = state.peek(argumentCount - 1 - i);
            if (operand.form() == Form.BOOLEAN || operand.form() == Form.CONSTANT && !isNumeric(operand)) {
                return false;
            }
            integers &= isInteger(operand);
        }
        pushBuiltinCheck(toReference(argumentCount + 1), callback).jump(JvmCode.IFEQ, exit());
        Item[] numbers = new Item[operands];
        for (int i = 0; i < operands; i++) {
            numbers[i] = toNumber(argumentCount - 1 - i);
        }
        NumberFunction operation = integers ? function.integers() : function;
        form = operation.form();
        int home = state.findHome();
        Class<?> result = form == NumberFunction.Form.TEST ? int.class : form.result;
        int slot = slot(result == int.class ? Kind.INTEGER : Kind.NUMBER, home);
        Class<?>[] types = new Class<?>[form.arity];
        Arrays.fill(types, form.operand);
        JvmClass.Member method = JvmClass.Member.method(form.type, form.method, form.result, types);
        for (int i = 0; i < Math.max(operands - 1, 1); i++) {
            code.push(operation.operation(), form.type);
            for (int j = 0; j < form.arity; j++) {
                if (i > 0 && j == 0) {
                    code.load(result, slot);
                } else if (form.operand == int.class) {
                    pushInt32(numbers[i + j]);
                } else {
                    pushNumber(numbers[i + j]);
                }
            }
            code.invoke(method).store(result, slot);
        }
        drop(argumentCount + 2);
        state.push(Item.of(
                form == NumberFunction.Form.TEST ? Form.BOOLEAN : result == int.class ? Form.INTEGER : Form.NUMBER,
                home));
        return true;
    }

    /** Create an instance. */
    private void construct(int argumentCount) {
        Item[] operands = Arrays.copyOfRange(state.stack, state.depth - argumentCount - 1, state.depth);
        int home = state.findHome();
        int instance = slot(Kind.REFERENCE, home);
        JvmCode.Label other = new JvmCode.Label();
        code.load(VirtualMachine.class, virtualMachine);
        pushFrame();
        pushReference(operands[0]);
        pushOperands(argumentCount);
        runtime(JSValue.class, "construct", VirtualMachine.class, CallFrame.class, JSValue.class, JSValue[].class)
                .store(JSValue.class, instance);
        code.load(JSValue.class, instance).jump(JvmCode.IFNULL, other);
        code.load(JSValue.class, instance).push(CompiledFunction.THROWN, JSValue.class).jump(JvmCode.IF_ACMPEQ,
                thrown());
        detour(other, () -> execute(operands).store(JSValue.class, instance));
        drop(argumentCount + 1);
        state.push(Item.of(Form.REFERENCE, home));
    }

    /** Copy a value into the variables of another home, in another form if necessary. */
    private void convert(Item from, Item to) {
        switch (to.form()) {
            case INTEGER, BOOLEAN -> pushInteger(from).store(int.class, slot(Kind.INTEGER, to.home()));
            case ADDRESS -> {
                pushAddress(from);
                code.store(int.class, slot(Kind.INTEGER, to.home()));
            }
            case NUMBER -> pushNumber(from).store(double.class, slot(Kind.NUMBER, to.home()));
            case REFERENCE -> pushReference(from).store(JSValue.class, slot(Kind.REFERENCE, to.home()));
            case ANY -> {
                pushPair(from);
                code.store(double.class, slot(Kind.NUMBER, to.home())).store(JSValue.class,
                        slot(Kind.REFERENCE, to.home()));
            }
            case ITERATOR -> {
                loadInternal(from);
                code.store(JSStackValue.class, slot(Kind.INTERNAL, to.home()));
                code.load(int.class, slot(Kind.INTEGER, from.home())).store(int.class, slot(Kind.INTEGER, to.home()));
            }
            case NEXT, INTERNAL -> {
                loadInternal(from);
                code.store(JSStackValue.class, slot(Kind.INTERNAL, to.home()));
            }
            default -> throw new AssertionError(to.form());
        }
    }

    /** Create the arrays that the code has done without. */
    private void createArrays() {
        BitSet created = new BitSet();
        for (int i = 0; i < state.depth; i++) {
            Item item = state.stack[i];
            if (item.detail() instanceof Elements elements && !created.get(item.home())) {
                created.set(item.home());
                code.load(VirtualMachine.class, virtualMachine).array(JSValue.class, elements.items().size());
                for (int j = 0; j < elements.items().size(); j++) {
                    code.emit(JvmCode.DUP).push(j);
                    pushReference(elements.items().get(j)).emit(JvmCode.AASTORE);
                }
                runtime(JSValue.class, "createArray", VirtualMachine.class, JSValue[].class).store(JSValue.class,
                        slot(Kind.REFERENCE, item.home()));
            }
        }
    }

    /** Create a closure with the variables that it captures. */
    private void createClosure(JSBytecodeFunction closure) {
        code.load(VirtualMachine.class, virtualMachine).load(JSValue.class, callee).load(JSValue.class, receiver)
                .load(int.class, count).push(closure, JSBytecodeFunction.class);
        int[] sources = closure.getCaptureSourceInfos();
        if (sources == null) {
            code.emit(JvmCode.ACONST_NULL);
        } else {
            code.array(VarRef.class, sources.length);
            for (int i = 0; i < sources.length; i++) {
                code.emit(JvmCode.DUP).push(i);
                if (sources[i] >= 0) {
                    code.load(VarRef.class, slot(Kind.VARIABLE, sources[i]));
                } else {
                    pushCapture(-(sources[i] + 1));
                }
                code.emit(JvmCode.AASTORE);
            }
        }
        runtime(JSValue.class, "createClosure", VirtualMachine.class, JSValue.class, JSValue.class, int.class,
                JSBytecodeFunction.class, VarRef[].class);
        keepReference();
    }

    /**
     * The state in which the code starts.
     *
     * @param loops
     *            whether it goes on with the loop that the frame is at, and not with the function
     */
    private FunctionState createState(boolean loops) {
        FunctionState result = new FunctionState(bytecode.getLocalCount());
        for (int i = 0; i < result.locals.length; i++) {
            if (shared.get(i)) {
                result.locals[i] = Item.of(Form.SHARED, i);
            } else if (sample != null && (i < parameters || loops)) {
                result.locals[i] = isLive(loops ? sample.pc : 0, i) ? describe(sample.locals[i], i) : Item.UNUSED;
            } else if (i == template.selfLocalIndex) {
                result.locals[i] = Item.of(Form.REFERENCE, i);
            } else if (i < parameters) {
                result.locals[i] = Item.of(wide ? Form.REFERENCE : Form.ANY, i);
            } else {
                result.locals[i] = Item.constant(JSUndefined.INSTANCE).at(i);
            }
        }
        result.arguments = usesStackFrame;
        result.frame = usesStackFrame;
        if (loops) {
            JSStackValue[] stack = sample.stack();
            for (int i = sample.frameStackBase; i < sample.sp; i++) {
                int home = result.locals.length + result.depth;
                result.push(describeOperand(stack, i, home));
            }
        }
        return result;
    }

    /** Declare the parameters that hold the first arguments. They are the first values of the first locals, too. */
    private void declareArguments() {
        for (int i = 0; i < CompiledFunction.DIRECT_ARGUMENTS; i++) {
            int reference = code.addParameter(JSValue.class);
            int number = code.addParameter(double.class);
            define(ARGUMENT_HOME - i, Kind.REFERENCE, reference);
            define(ARGUMENT_HOME - i, Kind.NUMBER, number);
            if (i < parameters) {
                define(i, Kind.REFERENCE, reference);
                define(i, Kind.NUMBER, number);
            }
        }
    }

    /** Say that a slot has the values of a home. */
    private void define(int home, Kind kind, int slot) {
        slots.put(home * KINDS + kind.ordinal(), slot);
    }

    /** The form that a value of the interpreter is likely to have the next time as well. */
    private Item describe(JSValue value, int home) {
        return Item.of(!(value instanceof JSNumber number)
                ? Form.REFERENCE
                : ValueLoop.isInt32(number.value()) ? Form.INTEGER : Form.NUMBER, home);
    }

    private Item describeOperand(JSStackValue[] stack, int index, int home) {
        JSStackValue value = stack[index];
        if (value instanceof JSCatchOffset marker) {
            return new Item(Form.MARKER, home, marker, false);
        }
        if (index + 2 < sample.sp && stack[index + 2] instanceof JSCatchOffset marker
                && marker.isIteratorCloseMarker()) {
            return Item.of(Form.ITERATOR, home);
        }
        if (index + 1 < sample.sp && stack[index + 1] instanceof JSCatchOffset marker
                && marker.isIteratorCloseMarker()) {
            return Item.of(Form.NEXT, home);
        }
        if (value instanceof JSInternalValue internal) {
            return internal.value() instanceof Integer address
                    ? new Item(Form.ADDRESS, home, new Addresses(facts.returnsLike(address)), false)
                    : Item.of(Form.INTERNAL, home);
        }
        return describe((JSValue) value, home);
    }

    /** Generate code outside that a label leads to, and that comes back here. */
    private void detour(JvmCode.Label label, Runnable body) {
        JvmCode.Label done = new JvmCode.Label();
        code.bind(done);
        outside(() -> {
            code.bind(label);
            body.run();
            code.jump(JvmCode.GOTO, done);
        });
    }

    private void drop(int operands) {
        state.depth -= operands;
    }

    /**
     * The label of an edge to another place. If the values there have other forms, it leads to code that converts them
     * first.
     */
    private JvmCode.Label edge(int target) {
        FunctionState from = state.copy();
        List<Item[]> moves = flow(from, target);
        if (moves.isEmpty()) {
            return labelOf(target);
        }
        JvmCode.Label label = new JvmCode.Label();
        outside(() -> {
            code.bind(label);
            state = from;
            moveAll(moves);
            code.jump(JvmCode.GOTO, labelOf(target));
        });
        return label;
    }

    /** Generate the code that takes over the state of the interpreter, or that of a call. */
    private void enter() {
        if (sample != null) {
            code.load(StackFrame.class, stackFrame).get(LOCALS).store(JSValue[].class, locals);
            code.load(StackFrame.class, stackFrame).invoke(THIS_ARGUMENT).store(JSValue.class, receiver);
            if (needsVariables) {
                code.load(StackFrame.class, stackFrame).get(CAPTURES).store(VarRef[].class, variables);
            }
            enterLoops();
            return;
        }
        if (needsFrame || !headers.isEmpty()) {
            JvmCode.Label entered = new JvmCode.Label();
            code.load(VirtualMachine.class, virtualMachine).load(CallFrame.class, caller)
                    .push(1 + bytecode.getLength() / Interpreter.CODE_BYTES_PER_COUNT);
            runtime(boolean.class, "enter", VirtualMachine.class, CallFrame.class, int.class).jump(JvmCode.IFNE,
                    entered);
            code.push(CompiledFunction.THROWN, JSValue.class).emit(JvmCode.ARETURN);
            code.bind(entered);
        }
        if (template.arrow ? usesReceiver() : !template.strict && (needsFrame || usesReceiver())) {
            code.load(VirtualMachine.class, virtualMachine).load(JSValue.class, callee).load(JSValue.class, receiver);
            runtime(JSValue.class, "bindReceiver", VirtualMachine.class, JSValue.class, JSValue.class)
                    .store(JSValue.class, receiver);
        }
        if (needsVariables) {
            code.load(JSValue.class, callee).cast(JSBytecodeFunction.class).invoke(GET_CAPTURES).store(VarRef[].class,
                    variables);
        }
        if (usesStackFrame) {
            code.load(VirtualMachine.class, virtualMachine).load(CallFrame.class, caller).load(JSValue.class, callee)
                    .load(JSValue.class, receiver);
            if (wide) {
                code.load(JSValue[].class, arguments);
            } else {
                code.load(int.class, count);
                for (int i = 0; i < CompiledFunction.DIRECT_ARGUMENTS; i++) {
                    pushPair(Item.of(Form.ANY, ARGUMENT_HOME - i));
                }
                runtime(JSValue[].class, "collect", int.class, JSValue.class, double.class, JSValue.class, double.class,
                        JSValue.class, double.class, JSValue.class, double.class);
            }
            code.load(int.class, count);
            runtime(StackFrame.class, "enterFrame", VirtualMachine.class, CallFrame.class, JSValue.class, JSValue.class,
                    JSValue[].class, int.class).store(StackFrame.class, stackFrame);
            code.load(StackFrame.class, stackFrame).get(LOCALS).store(JSValue[].class, locals);
        } else if (needsFrame) {
            code.emit(JvmCode.ACONST_NULL).store(CallFrame.class, frame);
        }
        for (int i = shared.nextSetBit(0); i >= 0 && keepsVariables; i = shared.nextSetBit(i + 1)) {
            if (i == template.selfLocalIndex) {
                code.load(JSValue.class, callee);
            } else if (i >= parameters) {
                code.push(JSUndefined.INSTANCE, JSValue.class);
            } else if (wide) {
                pushArgument(i);
            } else {
                pushReference(Item.of(Form.ANY, ARGUMENT_HOME - i));
            }
            runtime(VarRef.class, "createVariable", JSValue.class).store(VarRef.class, slot(Kind.VARIABLE, i));
        }
        for (int i = 0; i < parameters && wide; i++) {
            if (!shared.get(i)) {
                pushArgument(i).store(JSValue.class, slot(Kind.REFERENCE, i));
            }
        }
        int self = template.selfLocalIndex;
        if (self >= 0 && !shared.get(self)) {
            code.load(JSValue.class, callee).store(JSValue.class, slot(Kind.REFERENCE, self));
        }
        if (!headers.isEmpty()) {
            code.push(profile, FunctionProfile.class);
            runtime(int.class, "countFirstJumps", FunctionProfile.class).store(int.class, jumps);
        }
    }

    /** Generate the way to each loop that the code can go on with. */
    private void enterLoops() {
        int[] places = startsAnywhere ? headers.stream().toArray() : new int[]{start};
        JvmCode.Label other = new JvmCode.Label();
        for (int place : places) {
            JvmCode.Label label = new JvmCode.Label();
            code.load(StackFrame.class, stackFrame).get(PC).push(place).jump(JvmCode.IF_ICMPEQ, label);
            outside.add(() -> {
                code.bind(label);
                if (entries[place] == null) {
                    // The code does not get there.
                    code.push(0).emit(JvmCode.IRETURN);
                    return;
                }
                state = entries[place].copy();
                pc = place;
                takeOver(other);
                code.jump(JvmCode.GOTO, labelOf(place));
            });
        }
        code.jump(JvmCode.GOTO, other);
        outside.add(() -> {
            code.bind(other);
            code.push(0).emit(JvmCode.IRETURN);
        });
    }

    /** Let the handler of the present instruction do its work, and push the only reference that it leaves. */
    private JvmCode execute(Item... operands) {
        executeAll(operands);
        code.load(StackFrame.class, stackFrame);
        return runtime(JSValue.class, "pop", StackFrame.class);
    }

    /** Let the handler of the present instruction do its work. */
    private void executeAll(Item... operands) {
        pushOnFrame(operands);
        code.load(StackFrame.class, stackFrame);
        runtime(boolean.class, "execute", StackFrame.class).jump(JvmCode.IFEQ, thrown());
    }

    /** Let the handler of the present instruction do its work, whatever number of operands it takes and leaves. */
    private void executeOpcode(int operands, int results) {
        Item[] items = Arrays.copyOfRange(state.stack, state.depth - operands, state.depth);
        executeAll(items);
        drop(operands);
        int depth = state.depth;
        for (int i = 0; i < results; i++) {
            state.push(Item.of(Form.REFERENCE, state.findHome()));
        }
        for (int i = results - 1; i >= 0; i--) {
            code.load(StackFrame.class, stackFrame);
            runtime(JSValue.class, "pop", StackFrame.class).store(JSValue.class,
                    slot(Kind.REFERENCE, state.stack[depth + i].home()));
        }
    }

    /** Where the interpreter takes over because the present instruction does not work as expected. */
    private JvmCode.Label exit() {
        if (site.exit == null) {
            JvmCode.Label label = new JvmCode.Label();
            site.exit = label;
            outside(() -> {
                code.bind(label, findSlots(site.before));
                leaveAt(true);
            });
        }
        return site.exit;
    }

    /** The way that an exception of the present instruction takes. Instructions with the same way share it. */
    private Route findRoute() {
        if (site.thrown == null) {
            FunctionState from = site.before.copy();
            int marker = findMarker(from);
            JSCatchOffset handler = marker < 0 ? null : (JSCatchOffset) from.stack[marker].detail();
            if (handler == null ? sample != null : handler.isIteratorCloseMarker()) {
                // This depends on the position of the instruction.
                site.thrown = new Route(findSlots(from));
                generate(site.thrown);
                return site.thrown;
            }
            for (int i = 0; i < from.locals.length; i++) {
                if (handler == null || from.locals[i].form() != Form.SHARED && !isLive(handler.offset(), i)) {
                    from.locals[i] = Item.UNUSED;
                }
            }
            from.depth = marker + 1;
            List<Object> key = List.of(marker, List.of(from.locals), List.of(Arrays.copyOf(from.stack, from.depth)),
                    from.arguments, from.frame);
            site.thrown = routes.get(key);
            if (site.thrown == null) {
                site.thrown = new Route(findSlots(from));
                routes.put(key, site.thrown);
                generate(site.thrown);
            }
        }
        return site.thrown;
    }

    /** The slots that have a value at a place with a state, whatever way leads there. */
    private BitSet findSlots(FunctionState state) {
        BitSet result = (BitSet) fixed.clone();
        for (Item item : state.locals) {
            addSlots(result, item);
        }
        for (int i = 0; i < state.depth; i++) {
            addSlots(result, state.stack[i]);
        }
        return result;
    }

    /** Take a way to another place into account. Return what has to change for it. */
    private List<Item[]> flow(FunctionState from, int target) {
        FunctionState to = entries[target];
        FunctionState arriving = settle(from, target);
        if (to == null) {
            entries[target] = to = arriving;
            changed = true;
        } else if (to.join(arriving)) {
            changed = true;
        }
        if (sample != null && headers.get(target)) {
            changed |= generalize(to, target);
        }
        List<Item[]> moves = new ArrayList<>();
        for (int i = 0; i < from.depth; i++) {
            addMove(moves, from.stack[i], to.stack[i]);
        }
        for (int i = 0; i < from.locals.length; i++) {
            addMove(moves, from.locals[i], to.locals[i]);
        }
        return moves;
    }

    /** Take into account what the interpreter has had in some variables at a loop. Return whether that is new. */
    private boolean generalize(FunctionState entry, int target) {
        boolean changes = false;
        for (int i = 0; i < entry.locals.length; i++) {
            Item item = entry.locals[i];
            if (item.form() != Form.SHARED && item.form() != Form.UNUSED && profile.isGeneralInput(target, i)) {
                entry.locals[i] = item.join(new Item(Form.REFERENCE, i, null, true));
                changes |= !entry.locals[i].equals(item);
            }
        }
        for (int i = 0; i < entry.depth; i++) {
            Item item = entry.stack[i];
            if (item.isValue() && profile.isGeneralInput(target, item.home())) {
                entry.stack[i] = item.join(new Item(Form.REFERENCE, item.home(), null, true));
                changes |= !entry.stack[i].equals(item);
            }
        }
        return changes;
    }

    /** The code of the function, or null if there is none that HotSpot would compile. */
    private <T> T generate(Class<T> superclass) throws IllegalAccessException {
        FunctionState initial = createState(sample != null && !startsAnywhere);
        int round = 0;
        do {
            if (++round > MAX_ROUNDS) {
                return null;
            }
            if (!changed && round > 1) {
                // Leave out what the code turns out to do without.
                needsFrame = usedFrame;
                needsVariables = usedVariables;
            }
            changed = false;
            generateRound(superclass, initial.copy());
            if (!changed && startsAnywhere && entries[sample.pc] == null) {
                // The interpreter has got there in a way that the code does not know.
                profile.addLoop(sample.pc, createState(true));
                changed = true;
            }
            if (code.size() > 3 * MAX_CODE_SIZE) {
                return null;
            }
        } while (changed || needsFrame != usedFrame || needsVariables != usedVariables);
        if (code.size() > MAX_CODE_SIZE) {
            return null;
        }
        JvmClass.Member method = sample != null ? RUN : wide ? APPLY : CALL;
        type.addMethod(PUBLIC, method.name(), method.descriptor(), code);
        if (constructs) {
            JvmCode answer = new JvmCode(type);
            answer.addLocal(superclass);
            type.addMethod(PUBLIC, "canConstruct", "()Z", answer.push(1).emit(JvmCode.IRETURN));
        }
        return type.define(MethodHandles.lookup(), superclass);
    }

    private void generate(Route route) {
        outside(() -> {
            code.bind(route.label, route.needed);
            route();
            // An overflow here leaves the function. It would come back to this place otherwise.
            runsOther = false;
        });
    }

    private void generateRound(Class<?> superclass, FunctionState initial) {
        type = new JvmClass(NAME, superclass);
        code = new JvmCode(type, MAX_STACK);
        slots.clear();
        outside.clear();
        endings.clear();
        routes.clear();
        Arrays.fill(labels, null);
        usedFrame = false;
        usedVariables = false;
        code.addParameter(superclass);
        virtualMachine = code.addParameter(VirtualMachine.class);
        if (sample != null) {
            stackFrame = code.addParameter(StackFrame.class);
            jumps = code.addParameter(int.class);
            receiver = allocate(JSValue.class);
            locals = allocate(JSValue[].class);
            variables = allocate(VarRef[].class);
        } else {
            caller = code.addParameter(CallFrame.class);
            callee = code.addParameter(JSValue.class);
            receiver = code.addParameter(JSValue.class);
            if (wide) {
                arguments = code.addParameter(JSValue[].class);
                count = code.addParameter(int.class);
            } else {
                count = code.addParameter(int.class);
                declareArguments();
            }
            stackFrame = allocate(StackFrame.class);
            jumps = headers.isEmpty() ? UNASSIGNED : allocate(int.class);
            frame = needsFrame && !usesStackFrame ? allocate(CallFrame.class) : UNASSIGNED;
            locals = usesStackFrame ? allocate(JSValue[].class) : UNASSIGNED;
            variables = needsVariables ? allocate(VarRef[].class) : UNASSIGNED;
        }
        define(THIS_HOME, Kind.REFERENCE, receiver);
        position = allocate(int.class);
        callable = allocate(CompiledFunction.class);
        state = initial;
        pc = start;
        next = start;
        site = new Site(start, initial.copy());
        JvmCode.Label entered = null;
        enter();
        if (sample != null) {
            fixed = code.getAssigned();
            flow(state, start);
            if (startsAnywhere) {
                profile.getLoops().forEach((place, entry) -> flow(entry.copy(), place));
            }
        } else {
            fixed = code.getAssigned();
            entered = code.here();
            go(start);
        }
        state = null;
        for (pc = 0; pc < bytecode.getLength(); pc = next) {
            if (facts.leaders.get(pc) || pc == start) {
                if (state != null) {
                    moveAll(flow(state, pc));
                }
                FunctionState entry = entries[pc];
                state = entry == null ? null : entry.copy();
                if (state != null) {
                    code.bind(labelOf(pc), findSlots(state));
                }
            }
            Opcode opcode = opcodeAt(pc);
            next = pc + opcode.getSize();
            if (state == null) {
                // Nothing leads here, or something that comes later does. Then there is another round.
                continue;
            }
            site = new Site(pc, state.copy());
            if (headers.get(pc)) {
                poll();
            }
            runsOther = false;
            JvmCode.Label begin = code.here();
            if (instruction(opcode)) {
                guard(begin);
            } else {
                leaveAt(true);
            }
            if (!code.isReachable()) {
                state = null;
            }
        }
        if (entries[pc] != null) {
            // Behind a call that never returns, code can go on where there is none. The interpreter reports that.
            state = entries[pc].copy();
            site = new Site(pc, state.copy());
            code.bind(labelOf(pc), findSlots(state));
            leaveAt(false);
        }
        for (int i = 0; i < outside.size(); i++) {
            outside.get(i).run();
        }
        if (sample == null && needsFrame) {
            guardAll(entered);
        }
    }

    /**
     * Read an element.
     *
     * @param operands
     *            how many operands the element replaces, from none to the object and the key
     */
    private void getElement(int operands) {
        Item object = toReference(1);
        Item key = state.peek(0);
        code.load(VirtualMachine.class, virtualMachine);
        pushReference(object);
        if (isInteger(key)) {
            pushInteger(key);
            runtime(JSValue.class, "getElement", VirtualMachine.class, JSValue.class, int.class);
        } else {
            pushPair(key);
            runtime(JSValue.class, "getElement", VirtualMachine.class, JSValue.class, JSValue.class, double.class);
        }
        keepResult(operands, () -> {
            code.load(VirtualMachine.class, virtualMachine);
            pushFrame();
            pushReference(object);
            pushReference(key);
            runtime(JSValue.class, "getElementSlowly", VirtualMachine.class, CallFrame.class, JSValue.class,
                    JSValue.class);
            checkReturned();
        });
    }

    /** Read a property by its name. */
    private void getField(boolean keepsReceiver) {
        int atom = bytecode.readI32(pc + 1);
        Item object = toReference(0);
        int home = state.findHome();
        if ("length".equals(bytecode.getAtom(atom)) && !profile.isGeneral(pc)) {
            int length = slot(Kind.INTEGER, home);
            pushReference(object);
            runtime(int.class, "lengthOf", JSValue.class).store(int.class, length);
            code.load(int.class, length).jump(JvmCode.IFLT, exit());
            drop(keepsReceiver ? 0 : 1);
            state.push(Item.of(Form.INTEGER, home));
            return;
        }
        JSPropertyCache cache = template.caches.getFieldReadCache(atom);
        int value = slot(Kind.REFERENCE, home);
        JvmCode.Label found = new JvmCode.Label();
        JvmCode.Label other = new JvmCode.Label();
        int layouts = 0;
        for (CachedLayout layout : cache.getLayouts()) {
            if (!layout.inherited() && ++layouts <= MAX_LAYOUTS) {
                pushReference(object).push(layout.type(), Class.class).push(layout.shape(), JSShape.class)
                        .push(layout.version()).push(layout.offset()).invoke(READ_LAYOUT).store(JSValue.class, value);
                code.load(JSValue.class, value).jump(JvmCode.IFNONNULL, found);
            }
        }
        code.load(VirtualMachine.class, virtualMachine).push(cache, JSPropertyCache.class);
        pushReference(object);
        runtime(JSValue.class, "getCached", VirtualMachine.class, JSPropertyCache.class, JSValue.class)
                .store(JSValue.class, value);
        code.load(JSValue.class, value).jump(JvmCode.IFNULL, other);
        if (found.isUsed()) {
            code.bind(found);
        }
        detour(other, () -> {
            code.load(VirtualMachine.class, virtualMachine);
            pushFrame();
            code.push(cache, JSPropertyCache.class);
            pushReference(object);
            runtime(JSValue.class, "getFieldSlowly", VirtualMachine.class, CallFrame.class, JSPropertyCache.class,
                    JSValue.class);
            checkReturned();
            code.store(JSValue.class, value);
        });
        JSValue sample = object.sample() == null || context == null ? null : cache.get(context, object.sample());
        drop(keepsReceiver ? 0 : 1);
        state.push(Item.of(Form.REFERENCE, home).like(sample != null ? sample : cache.findInherited()));
    }

    /** Give the frame on the operand stack of the JVM some operands, and take it away. */
    private void giveOperands(List<Item> operands) {
        for (int i = 0; i < operands.size(); i++) {
            Item item = operands.get(i);
            Class<?> type = JSStackValue.class;
            if (item.form() == Form.ITERATOR || item.form() == Form.ELEMENTS) {
                pushIterator(item, operands.get(i + 1));
            } else if (isNumeric(item)) {
                type = pushUnboxed(item);
            } else {
                pushOperand(item);
            }
            runtime(StackFrame.class, "push", StackFrame.class, type);
        }
        code.emit(JvmCode.POP);
    }

    /** Go to another place. */
    private void go(int target) {
        moveAll(flow(state, target));
        code.jump(JvmCode.GOTO, labelOf(target));
    }

    /** Leave a {@code finally} block. */
    private void goBack() {
        Item address = state.pop();
        int[] places = address.addresses().stream().mapToInt(Integer::intValue).toArray();
        for (int i = 0; i < places.length - 1; i++) {
            pushAddress(address);
            code.push(places[i]).jump(JvmCode.IF_ICMPEQ, edge(places[i]));
        }
        go(places[places.length - 1]);
    }

    /**
     * Send an overflow of the stack to the handler that the function has around the present instruction, if it runs
     * something that can end like that.
     */
    private void guard(JvmCode.Label begin) {
        if (!runsOther || findMarker(site.before) < 0) {
            return;
        }
        runsOther = false;
        Route route = findRoute();
        if (route.overflow == null) {
            route.overflow = new JvmCode.Label();
            outside(() -> {
                code.bindHandler(route.overflow, route.needed);
                takeOverflow(true);
                code.jump(JvmCode.GOTO, route.label);
                // If there is no room for that either, the exception leaves the function.
                runsOther = false;
            });
        }
        code.guard(begin, code.here(), route.overflow, StackOverflowError.class);
    }

    /** Report an overflow of the stack in any other call as an exception that leaves the function. */
    private void guardAll(JvmCode.Label begin) {
        JvmCode.Label handler = new JvmCode.Label();
        code.guard(begin, code.here(), handler, StackOverflowError.class);
        code.bindHandler(handler, fixed);
        takeOverflow(false);
        leave();
        code.push(CompiledFunction.THROWN, JSValue.class).emit(JvmCode.ARETURN);
    }

    private void insert(int operands) {
        Item top = state.peek(0);
        state.push(top);
        for (int i = 0; i < operands; i++) {
            state.set(i, state.peek(i + 1));
        }
        state.set(operands, top);
    }

    /** Generate one instruction. Return false if the interpreter has to take over here. */
    private boolean instruction(Opcode opcode) {
        switch (opcode) {
            case NOP -> {
            }
            case UNDEFINED -> state.push(Item.constant(JSUndefined.INSTANCE));
            case NULL -> state.push(Item.constant(JSNull.INSTANCE));
            case PUSH_TRUE -> state.push(Item.constant(JSBoolean.TRUE));
            case PUSH_FALSE -> state.push(Item.constant(JSBoolean.FALSE));
            case PUSH_I32 -> state.push(Item.constant(JSNumber.of(bytecode.readI32(pc + 1))));
            case PUSH_I8 -> state.push(Item.constant(JSNumber.of(bytecode.getInstructions()[pc + 1])));
            case PUSH_ATOM_VALUE -> state.push(Item.constant(new JSString(bytecode.getAtom(bytecode.readI32(pc + 1)))));
            case PUSH_CONST -> {
                JSValue constant = bytecode.getConstants()[bytecode.readI32(pc + 1)];
                if (constant instanceof JSNumber || constant instanceof JSString) {
                    state.push(Item.constant(constant));
                } else if (constant instanceof JSSymbol name) {
                    IdentityHashMap<JSSymbol, JSSymbol> names = function.getClassPrivateSymbolRemap();
                    if (names != null && names.containsKey(name)) {
                        return false;
                    }
                    state.push(Item.constant(name));
                } else {
                    executeOpcode(0, 1);
                }
            }
            case PUSH_THIS -> state.push(Item.of(Form.REFERENCE, THIS_HOME));
            case DROP -> drop(1);
            case DUP -> state.push(state.peek(0));
            case DUP1 -> state.push(state.peek(1));
            case DUP2 -> {
                state.push(state.peek(1));
                state.push(state.peek(1));
            }
            case DUP3 -> {
                state.push(state.peek(2));
                state.push(state.peek(2));
                state.push(state.peek(2));
            }
            case NIP -> remove(1);
            case NIP1 -> remove(2);
            case INSERT2 -> insert(2);
            case INSERT3 -> insert(3);
            case INSERT4 -> insert(4);
            case PERM3 -> rotate(1, 2, true);
            case PERM4 -> rotate(1, 3, true);
            case PERM5 -> rotate(1, 4, true);
            case ROT3L -> rotate(0, 3, false);
            case ROT3R -> rotate(0, 3, true);
            case ROT4L -> rotate(0, 4, false);
            case ROT5L -> rotate(0, 5, false);
            case SWAP -> rotate(0, 2, true);
            case SWAP2 -> {
                rotate(0, 4, true);
                rotate(0, 4, true);
            }
            case GET_LOC -> state.push(readLocal(bytecode.readU16(pc + 1)));
            case GET_LOC8 -> state.push(readLocal(bytecode.readU8(pc + 1)));
            case GET_LOC_CHECK, GET_LOC_CHECKTHIS -> state.push(readInitialized(bytecode.readU16(pc + 1)));
            case PUT_LOC, PUT_LOC_CHECK_INIT -> {
                assign(bytecode.readU16(pc + 1));
                drop(1);
            }
            case SET_LOC -> assign(bytecode.readU16(pc + 1));
            case PUT_LOC_CHECK -> {
                checkInitialized(bytecode.readU16(pc + 1));
                assign(bytecode.readU16(pc + 1));
                drop(1);
            }
            case SET_LOC_CHECK -> {
                checkInitialized(bytecode.readU16(pc + 1));
                assign(bytecode.readU16(pc + 1));
            }
            case SET_LOC_UNINITIALIZED -> {
                int local = bytecode.readU16(pc + 1);
                if (shared.get(local)) {
                    if (keepsVariables) {
                        code.push(VirtualMachine.UNINITIALIZED_MARKER, JSValue.class);
                        runtime(VarRef.class, "createVariable", JSValue.class).store(VarRef.class,
                                slot(Kind.VARIABLE, local));
                        return true;
                    }
                    code.load(StackFrame.class, stackFrame).push(local).invoke(DETACH_LOCAL);
                }
                state.push(Item.constant(VirtualMachine.UNINITIALIZED_MARKER));
                assign(local);
                drop(1);
            }
            case CLOSE_LOC -> {
                int local = bytecode.readU16(pc + 1);
                if (shared.get(local) && keepsVariables) {
                    code.load(VarRef.class, slot(Kind.VARIABLE, local));
                    runtime(VarRef.class, "replaceVariable", VarRef.class).store(VarRef.class,
                            slot(Kind.VARIABLE, local));
                } else if (shared.get(local)) {
                    code.load(StackFrame.class, stackFrame).push(local).invoke(CLOSE_LOCAL);
                }
            }
            case INC_LOC, DEC_LOC -> {
                int local = bytecode.readU8(pc + 1);
                state.push(readLocal(local));
                addConstant(opcode == Opcode.INC_LOC ? 1 : -1, 1);
                assign(local);
                drop(1);
            }
            case GET_ARG -> {
                int argument = bytecode.readU16(pc + 1);
                if (sample == null && !wide) {
                    state.push(argument < CompiledFunction.DIRECT_ARGUMENTS
                            ? Item.of(Form.ANY, ARGUMENT_HOME - argument)
                            : Item.constant(JSUndefined.INSTANCE));
                } else {
                    pushArgument(argument);
                    keepReference();
                }
            }
            case GET_VAR_REF, GET_VAR_REF_CHECK -> {
                pushCapture(bytecode.readU16(pc + 1)).invoke(GET_VARIABLE);
                keepReference();
                state.set(0, new Item(Form.REFERENCE, state.peek(0).home(), null, true));
                if (opcode == Opcode.GET_VAR_REF_CHECK) {
                    checkInitialized(state.peek(0));
                }
            }
            case PUT_VAR_REF, PUT_VAR_REF_CHECK, SET_VAR_REF -> {
                int index = bytecode.readU16(pc + 1);
                if (opcode == Opcode.PUT_VAR_REF_CHECK) {
                    pushCapture(index).invoke(GET_VARIABLE).push(VirtualMachine.UNINITIALIZED_MARKER, JSValue.class)
                            .jump(JvmCode.IF_ACMPEQ, exit());
                }
                pushCapture(index);
                pushReference(state.peek(0)).invoke(SET_VARIABLE);
                if (opcode != Opcode.SET_VAR_REF) {
                    drop(1);
                }
            }
            case GET_VAR, GET_VAR_UNDEF -> {
                GlobalVariableCache cache = template.caches.getGlobalVariableCache(bytecode.readI32(pc + 1));
                code.load(VirtualMachine.class, virtualMachine).push(cache, GlobalVariableCache.class);
                runtime(JSValue.class, "getGlobal", VirtualMachine.class, GlobalVariableCache.class);
                keepFound(this::execute);
                state.set(0, state.peek(0).like(context == null ? null : cache.get(context)));
            }
            case ADD -> add();
            case SUB -> subtract();
            case MUL -> {
                if (profile.isGeneral(pc)) {
                    calculateGenerally(() -> code.emit(JvmCode.DMUL), Form.ANY, null);
                } else {
                    multiply();
                }
            }
            case DIV -> {
                if (profile.isGeneral(pc)) {
                    calculateGenerally(() -> code.emit(JvmCode.DDIV), Form.ANY, null);
                } else {
                    calculate(JvmCode.DDIV);
                }
            }
            case MOD -> remainder();
            case AND, OR, XOR, SHL, SAR, SHR -> shift(opcode);
            case NOT -> {
                if (profile.isGeneral(pc)) {
                    executeOpcode(1, 1);
                } else {
                    pushInt32(toNumber(0)).push(-1);
                    keepInteger(1, JvmCode.IXOR);
                }
            }
            case NEG -> {
                if (profile.isGeneral(pc)) {
                    executeOpcode(1, 1);
                } else if (state.peek(0).detail() instanceof JSNumber constant) {
                    drop(1);
                    state.push(Item.constant(JSNumber.of(-constant.value())));
                } else {
                    pushNumber(toNumber(0));
                    keepNumber(1, JvmCode.DNEG);
                }
            }
            case PLUS -> {
                if (profile.isGeneral(pc)) {
                    executeOpcode(1, 1);
                } else {
                    toNumber(0);
                }
            }
            case INC, DEC -> {
                if (profile.isGeneral(pc) && !isNumeric(state.peek(0))) {
                    executeOpcode(1, 1);
                } else {
                    addConstant(opcode == Opcode.INC ? 1 : -1, 1);
                }
            }
            case POST_INC, POST_DEC -> {
                if (profile.isGeneral(pc) && !isNumeric(state.peek(0))) {
                    executeOpcode(1, 2);
                } else {
                    addConstant(opcode == Opcode.POST_INC ? 1 : -1, 0);
                }
            }
            case LT, LTE, GT, GTE -> compare(opcode);
            case STRICT_EQ, STRICT_NEQ -> strictEquals(opcode == Opcode.STRICT_EQ);
            case EQ, NEQ -> looseEquals(opcode == Opcode.EQ);
            case LNOT -> {
                Item item = state.pop();
                test((expected, target) -> jumpIf(item, !expected, target));
            }
            case IF_TRUE, IF_FALSE -> {
                Item item = state.pop();
                boolean expected = opcode == Opcode.IF_TRUE;
                if (item.form() == Form.CONSTANT) {
                    if (Interpreter.truthy((JSValue) item.detail()) == expected) {
                        go(facts.targetOf(opcode, pc));
                    }
                } else {
                    jumpIf(item, expected, edge(facts.targetOf(opcode, pc)));
                }
            }
            case GOTO -> go(facts.targetOf(opcode, pc));
            case IS_UNDEFINED -> isConstant(JSUndefined.INSTANCE);
            case IS_NULL -> isConstant(JSNull.INSTANCE);
            case IS_UNDEFINED_OR_NULL -> {
                Item item = state.pop();
                test((expected, target) -> {
                    pushReference(item).invoke(IS_NULLISH).jump(expected ? JvmCode.IFNE : JvmCode.IFEQ, target);
                });
            }
            case TYPEOF -> {
                pushReference(state.pop());
                runtime(JSValue.class, "typeOf", JSValue.class);
                keepReference();
            }
            case GET_FIELD, GET_FIELD2 -> getField(opcode == Opcode.GET_FIELD2);
            case GET_LENGTH -> {
                return false;
            }
            case PUT_FIELD -> putField();
            case DEFINE_FIELD -> {
                Item object = state.peek(1);
                Item value = toReference(0);
                JvmCode.Label other = new JvmCode.Label();
                code.load(VirtualMachine.class, virtualMachine)
                        .push(template.caches.getFieldDefinitionCache(bytecode.readI32(pc + 1)), JSPropertyCache.class);
                pushReference(object);
                pushReference(value);
                runtime(boolean.class, "defineCached", VirtualMachine.class, JSPropertyCache.class, JSValue.class,
                        JSValue.class).jump(JvmCode.IFEQ, other);
                detour(other, () -> execute(object, value).emit(JvmCode.POP));
                drop(1);
            }
            case GET_ARRAY_EL -> getElement(2);
            case GET_ARRAY_EL2 -> getElement(1);
            case GET_ARRAY_EL3 -> {
                if (profile.isGeneral(pc)) {
                    executeOpcode(2, 3);
                } else {
                    checkKey(state.peek(0));
                    getElement(0);
                }
            }
            case PUT_ARRAY_EL -> putElement();
            case OBJECT -> {
                code.load(VirtualMachine.class, virtualMachine);
                runtime(JSValue.class, "createObject", VirtualMachine.class);
                keepReference();
            }
            case ARRAY_FROM -> {
                int elements = bytecode.readU16(pc + 1);
                if (isPattern(next)) {
                    pushElements(elements);
                    return true;
                }
                code.load(VirtualMachine.class, virtualMachine);
                pushOperands(elements);
                runtime(JSValue.class, "createArray", VirtualMachine.class, JSValue[].class);
                drop(elements);
                keepReference();
            }
            case CALL, CALL_METHOD -> call(bytecode.readU16(pc + 1));
            case CALL_CONSTRUCTOR -> construct(bytecode.readU16(pc + 1));
            case RETURN -> {
                Item item = state.pop();
                if (sample != null) {
                    leaveAt(false);
                } else {
                    leave();
                    returnValue(item);
                }
            }
            case RETURN_UNDEF -> {
                if (sample != null) {
                    leaveAt(false);
                } else {
                    leave();
                    returnValue(Item.constant(JSUndefined.INSTANCE));
                }
            }
            case THROW -> {
                code.load(VirtualMachine.class, virtualMachine);
                pushReference(state.pop()).put(PENDING_EXCEPTION).jump(JvmCode.GOTO, thrown());
            }
            case THROW_ERROR -> {
                executeAll();
                code.jump(JvmCode.GOTO, thrown());
            }
            case TO_OBJECT -> {
                Item value = toReference(0);
                JvmCode.Label other = new JvmCode.Label();
                pushReference(value).instanceOf(JSObject.class).jump(JvmCode.IFEQ, other);
                Item object = Item.of(Form.REFERENCE, state.findHome());
                pushReference(value).store(JSValue.class, slot(Kind.REFERENCE, object.home()));
                detour(other, () -> execute(value).store(JSValue.class, slot(Kind.REFERENCE, object.home())));
                state.set(0, object);
            }
            case CATCH ->
                state.push(new Item(Form.MARKER, state.findHome(), template.caches.getCatchOffsetMarker(pc), false));
            case NIP_CATCH -> {
                Item value = state.pop();
                state.depth = findMarker(state);
                if (state.depth < 0) {
                    return false;
                }
                state.push(value);
            }
            case GOSUB -> {
                // The interpreter can come to a loop in the block from places that this code does not reach.
                Set<Integer> places = sample == null ? Set.of(next) : facts.returnsLike(next);
                Item address = new Item(Form.ADDRESS, state.findHome(), new Addresses(places), false);
                if (places.size() > 1) {
                    code.push(next).store(int.class, slot(Kind.INTEGER, address.home()));
                }
                state.push(address);
                go(facts.targetOf(opcode, pc));
            }
            case RET -> goBack();
            case FOR_OF_START -> startIteration();
            case FOR_OF_NEXT -> iterate(state.depth - 1 - bytecode.readU8(pc + 1));
            case ITERATOR_CLOSE -> {
                return closeIterator();
            }
            case FOR_IN_START -> {
                executeAll(state.pop());
                Item item = Item.of(Form.INTERNAL, state.findHome());
                code.load(StackFrame.class, stackFrame);
                runtime(JSStackValue.class, "popInternal", StackFrame.class).store(JSStackValue.class,
                        slot(Kind.INTERNAL, item.home()));
                state.push(item);
            }
            case FOR_IN_NEXT -> {
                code.load(VirtualMachine.class, virtualMachine);
                pushFrame();
                loadInternal(state.peek(0));
                runtime(JSValue.class, "nextName", VirtualMachine.class, CallFrame.class, JSStackValue.class);
                keepReturned(0);
            }
            case FCLOSURE -> {
                if (keepsVariables
                        && bytecode.getConstants()[bytecode.readI32(pc + 1)] instanceof JSBytecodeFunction closure) {
                    createClosure(closure);
                } else {
                    executeOpcode(0, 1);
                }
            }
            case SPECIAL_OBJECT -> {
                int kind = bytecode.readU8(pc + 1);
                if (!isPlainObject(kind)) {
                    return false;
                }
                if (keepsVariables && (kind == BytecodeOperands.SPECIAL_OBJECT_ARGUMENTS
                        || kind == BytecodeOperands.SPECIAL_OBJECT_MAPPED_ARGUMENTS)) {
                    code.load(VirtualMachine.class, virtualMachine).load(JSValue.class, callee).load(JSValue[].class,
                            arguments);
                    if (mapsArguments) {
                        code.array(VarRef.class, parameters);
                        for (int i = 0; i < parameters; i++) {
                            code.emit(JvmCode.DUP).push(i).load(VarRef.class, slot(Kind.VARIABLE, i))
                                    .emit(JvmCode.AASTORE);
                        }
                    } else {
                        code.emit(JvmCode.ACONST_NULL);
                    }
                    runtime(JSValue.class, "createArguments", VirtualMachine.class, JSValue.class, JSValue[].class,
                            VarRef[].class);
                    keepReference();
                } else {
                    executeOpcode(0, 1);
                }
            }
            case REST -> {
                if (keepsVariables) {
                    code.load(VirtualMachine.class, virtualMachine).load(JSValue[].class, arguments)
                            .push(bytecode.readU16(pc + 1));
                    runtime(JSValue.class, "createRest", VirtualMachine.class, JSValue[].class, int.class);
                    keepReference();
                } else {
                    executeOpcode(0, 1);
                }
            }
            case REGEXP, PUSH_BIGINT_I32, DELETE_VAR -> executeOpcode(0, 1);
            case GET_PRIVATE_FIELD -> {
                Item name = state.pop();
                accessPrivateField(name, toReference(0), null);
            }
            case PUT_PRIVATE_FIELD -> {
                Item name = state.pop();
                accessPrivateField(name, toReference(1), state.peek(0));
            }
            case COPY_DATA_PROPERTIES -> {
                // The operand tells how deep the three objects are. All operands stay.
                int mask = bytecode.readU8(pc + 1);
                int operands = 1 + Math.max(mask & 3, Math.max(mask >> 2 & 7, mask >> 5 & 7));
                executeAll(Arrays.copyOfRange(state.stack, state.depth - operands, state.depth));
                code.load(StackFrame.class, stackFrame);
                runtime(void.class, "clearOperands", StackFrame.class);
            }
            case APPEND, APPLY, DEFINE_ARRAY_EL, DEFINE_METHOD, DEFINE_METHOD_COMPUTED, DEFINE_PRIVATE_FIELD, DELETE,
                    GET_SUPER, GET_SUPER_VALUE, IN, INSTANCEOF, POW, PRIVATE_IN, PUT_SUPER_VALUE, SET_HOME_OBJECT,
                    SET_NAME, SET_NAME_COMPUTED, SET_PROTO, TO_PROPKEY ->
                executeOpcode(opcode.getPopCount(), opcode.getPushCount());
            default -> {
                return false;
            }
        }
        return true;
    }

    private void isConstant(JSValue constant) {
        Item item = state.pop();
        test((expected, target) -> {
            pushReference(item).push(constant, JSValue.class).jump(expected ? JvmCode.IF_ACMPEQ : JvmCode.IF_ACMPNE,
                    target);
        });
    }

    /** Whether anybody can read a local from an instruction on. The legacy accessors show the parameters. */
    private boolean isLive(int position, int local) {
        return local < parameters && showsArguments() || facts.isLive(position, local);
    }

    /** Whether the code goes on with a conversion of the top operand to a 32-bit integer. */
    private boolean isMasked(int position) {
        if (position >= bytecode.getLength() || facts.leaders.get(position) || opcodeAt(position) != Opcode.PUSH_I32) {
            return false;
        }
        int operator = position + Opcode.PUSH_I32.getSize();
        return operator < bytecode.getLength() && !facts.leaders.get(operator) && switch (opcodeAt(operator)) {
            case AND, OR, SAR, SHL, SHR, XOR -> true;
            default -> false;
        };
    }

    /**
     * Whether an array literal only passes its elements on to an array pattern, as in {@code [a, b] = [b, a]}. Nobody
     * can jump into or out of the code for that.
     */
    private boolean isPattern(int position) {
        boolean copied = opcodeAt(position) == Opcode.DUP;
        int current = copied ? position + 1 : position;
        if (opcodeAt(current) != Opcode.FOR_OF_START || profile.isGeneral(current) || facts.leaders.get(position)) {
            return false;
        }
        int nested = 0;
        while (current < bytecode.getLength()) {
            Opcode opcode = opcodeAt(current);
            if (facts.leaders.get(current) || opcode == Opcode.RETURN || opcode == Opcode.CATCH) {
                return false;
            }
            current += opcode.getSize();
            if (opcode == Opcode.FOR_OF_START) {
                nested++;
            } else if (opcode == Opcode.ITERATOR_CLOSE && --nested == 0) {
                return !copied || opcodeAt(current) == Opcode.DROP && !facts.leaders.get(current);
            }
        }
        return false;
    }

    /** Take the next value of an iterator, and tell whether it has one. */
    private void iterate(int marker) {
        Item iterator = state.stack[marker - 2];
        Item method = state.stack[marker - 1];
        if (iterator.detail() instanceof Elements elements) {
            int position = elements.index();
            boolean ends = position >= elements.items().size();
            Object rest = new Elements(elements.items(), Math.min(position, elements.items().size()) + 1);
            state.stack[marker - 2] = new Item(Form.ELEMENTS, iterator.home(), rest, false);
            if (ends) {
                state.stack[marker - 1] = new Item(Form.NEXT, Item.NOWHERE, IteratorOpcodes.ITERATOR_DONE, false);
            }
            state.push(ends ? Item.constant(JSUndefined.INSTANCE) : elements.items().get(position));
            state.push(Item.constant(JSBoolean.valueOf(ends)));
            return;
        }
        if (iterator.form() != Form.ITERATOR) {
            throw new AssertionError(iterator);
        }
        int index = slot(Kind.INTEGER, iterator.home());
        int nextMethod = slot(Kind.INTERNAL, method.home());
        int home = state.findHome();
        int flag = state.findHome(home + 1);
        int reference = slot(Kind.REFERENCE, home);
        int number = slot(Kind.NUMBER, home);
        int done = slot(Kind.INTEGER, flag);
        JvmCode.Label general = new JvmCode.Label();
        JvmCode.Label end = new JvmCode.Label();
        JvmCode.Label stepped = new JvmCode.Label();
        JvmCode.Label finished = new JvmCode.Label();
        code.load(JSStackValue.class, nextMethod).jump(JvmCode.IFNONNULL, general);
        code.load(VirtualMachine.class, virtualMachine);
        loadInternal(iterator);
        code.load(int.class, index);
        runtime(JSValue.class, "nextElement", VirtualMachine.class, JSStackValue.class, int.class).store(JSValue.class,
                reference);
        code.load(VirtualMachine.class, virtualMachine).get(NUMBER).store(double.class, number);
        code.load(JSValue.class, reference).push(CompiledFunction.DONE, JSValue.class).jump(JvmCode.IF_ACMPEQ, end);
        code.load(JSValue.class, reference).push(CompiledFunction.MISSING, JSValue.class).jump(JvmCode.IF_ACMPEQ,
                exit());
        code.increment(index, 1);
        code.bind(stepped);
        code.push(0).store(int.class, done);
        code.bind(finished);
        outside(() -> {
            code.bind(general);
            code.load(VirtualMachine.class, virtualMachine);
            pushFrame();
            loadInternal(iterator);
            code.load(JSStackValue.class, nextMethod);
            runtime(JSValue.class, "step", VirtualMachine.class, CallFrame.class, JSStackValue.class,
                    JSStackValue.class).store(JSValue.class, reference);
            code.push(0.0).store(double.class, number);
            code.load(JSValue.class, reference).push(CompiledFunction.DONE, JSValue.class).jump(JvmCode.IF_ACMPEQ, end);
            code.load(JSValue.class, reference).push(CompiledFunction.THROWN, JSValue.class).jump(JvmCode.IF_ACMPNE,
                    stepped);
            // An iterator that has thrown is not closed.
            code.push(IteratorOpcodes.ITERATOR_DONE, JSStackValue.class).store(JSStackValue.class, nextMethod)
                    .jump(JvmCode.GOTO, thrown());
            code.bind(end);
            code.push(IteratorOpcodes.ITERATOR_DONE, JSStackValue.class).store(JSStackValue.class, nextMethod);
            code.push(JSUndefined.INSTANCE, JSValue.class).store(JSValue.class, reference);
            code.push(1).store(int.class, done).jump(JvmCode.GOTO, finished);
        });
        state.push(Item.of(Form.ANY, home));
        state.push(Item.of(Form.BOOLEAN, flag));
    }

    /** Jump if a value is truthy, or if it is not. */
    private void jumpIf(Item item, boolean expected, JvmCode.Label target) {
        switch (item.generalForm()) {
            case INTEGER, BOOLEAN -> pushInteger(item);
            default -> {
                pushPair(item);
                runtime(boolean.class, "truthy", JSValue.class, double.class);
            }
        }
        code.jump(expected ? JvmCode.IFNE : JvmCode.IFEQ, target);
    }

    /** Keep a reference that can be null, which calls for another way to find it. */
    private void keepFound(Runnable search) {
        int home = state.findHome();
        int slot = slot(Kind.REFERENCE, home);
        JvmCode.Label other = new JvmCode.Label();
        code.store(JSValue.class, slot).load(JSValue.class, slot).jump(JvmCode.IFNULL, other);
        detour(other, () -> {
            search.run();
            code.store(JSValue.class, slot);
        });
        state.push(Item.of(Form.REFERENCE, home));
    }

    /**
     * Keep the integer that an operation of the JVM gives. Return its slot. The value has a home that none of the
     * operands has, so they are still there.
     *
     * @param operands
     *            how many operands the instruction takes
     */
    private int keepInteger(int operands, int operation) {
        int home = state.findHome();
        int slot = slot(Kind.INTEGER, home);
        code.emit(operation).store(int.class, slot);
        drop(operands);
        state.push(Item.of(Form.INTEGER, home));
        return slot;
    }

    private void keepNumber(int operands, int operation) {
        int home = state.findHome();
        code.emit(operation).store(double.class, slot(Kind.NUMBER, home));
        drop(operands);
        state.push(Item.of(Form.NUMBER, home));
    }

    private void keepReference() {
        int home = state.findHome();
        code.store(JSValue.class, slot(Kind.REFERENCE, home));
        state.push(Item.of(Form.REFERENCE, home));
    }

    /**
     * Keep what a method of the runtime has returned, unless that is {@link CompiledFunction#MISSING}.
     *
     * @param operands
     *            how many operands the instruction takes
     * @param search
     *            generates the code that finds the value then, and leaves a reference
     */
    private void keepResult(int operands, Runnable search) {
        int home = state.findHome();
        int slot = slot(Kind.REFERENCE, home);
        code.store(JSValue.class, slot).load(VirtualMachine.class, virtualMachine).get(NUMBER).store(double.class,
                slot(Kind.NUMBER, home));
        JvmCode.Label other = new JvmCode.Label();
        code.load(JSValue.class, slot).push(CompiledFunction.MISSING, JSValue.class).jump(JvmCode.IF_ACMPEQ, other);
        detour(other, () -> {
            search.run();
            code.store(JSValue.class, slot);
        });
        drop(operands);
        state.push(Item.of(Form.ANY, home));
    }

    /** Keep what a call has returned, unless it has thrown. */
    private void keepReturned(int operands) {
        int home = state.findHome();
        int slot = slot(Kind.REFERENCE, home);
        code.store(JSValue.class, slot).load(VirtualMachine.class, virtualMachine).get(NUMBER).store(double.class,
                slot(Kind.NUMBER, home));
        code.load(JSValue.class, slot).push(CompiledFunction.THROWN, JSValue.class).jump(JvmCode.IF_ACMPEQ, thrown());
        drop(operands);
        state.push(Item.of(Form.ANY, home));
    }

    private JvmCode.Label labelOf(int position) {
        if (labels[position] == null) {
            labels[position] = new JvmCode.Label();
        }
        return labels[position];
    }

    /** End the activation before the code returns. */
    private void leave() {
        if (usesStackFrame) {
            code.load(StackFrame.class, stackFrame);
            runtime(void.class, "leave", StackFrame.class);
        }
    }

    /**
     * Let the interpreter go on at the present instruction.
     *
     * @param failure
     *            whether that is because the instruction does not work as expected
     */
    private void leaveAt(boolean failure) {
        FunctionState from = site.before;
        // Some of these may never be read again. More exits have the same end with them than without.
        List<Item> locals = Arrays.stream(from.locals)
                .map(item -> item.form() == Form.SHARED && !keepsVariables ? Item.UNUSED : item).toList();
        List<Item> operands = List.of(Arrays.copyOf(from.stack, from.depth));
        code.push(pc).store(int.class, position).jump(JvmCode.GOTO,
                endings.computeIfAbsent(List.of(locals, operands, from.arguments, failure), key -> {
                    JvmCode.Label label = new JvmCode.Label();
                    outside(() -> leaveWith(label, locals, operands, failure));
                    return label;
                }));
    }

    /** Give the frame its locals and leave. */
    private void leaveWith(JvmCode.Label label, List<Item> locals, boolean failure) {
        BitSet needed = (BitSet) fixed.clone();
        locals.forEach(item -> addSlots(needed, item));
        needed.set(stackFrame);
        code.bind(label, needed);
        code.load(StackFrame.class, stackFrame);
        for (int i = 0; i < locals.size(); i++) {
            Item item = locals.get(i);
            // A new frame has undefined variables.
            boolean known = !usesStackFrame && i >= parameters && item.isConstant(JSUndefined.INSTANCE);
            if (item.form() == Form.UNUSED || known) {
                continue;
            }
            code.push(i);
            if (item.form() == Form.SHARED) {
                code.load(VarRef.class, slot(Kind.VARIABLE, i));
                runtime(StackFrame.class, "adoptVariable", StackFrame.class, int.class, VarRef.class);
            } else {
                Class<?> type = isNumeric(item) ? pushUnboxed(item) : JSValue.class;
                if (type == JSValue.class) {
                    pushReference(item);
                }
                runtime(StackFrame.class, "setLocal", StackFrame.class, int.class, type);
            }
        }
        code.push(failure ? 1 : 0);
        if (sample != null) {
            runtime(void.class, "leaveRegion", StackFrame.class, boolean.class).push(1).emit(JvmCode.IRETURN);
        } else {
            runtime(JSValue.class, "resume", StackFrame.class, boolean.class).emit(JvmCode.ARETURN);
        }
    }

    /**
     * Give the frame its operands and the position, and go on with the locals. All of this is most of what an exit
     * does, and it is the same for many of them. HotSpot does not compile a method that is too long.
     */
    private void leaveWith(JvmCode.Label label, List<Item> locals, List<Item> operands, boolean failure) {
        BitSet needed = (BitSet) fixed.clone();
        locals.forEach(item -> addSlots(needed, item));
        operands.forEach(item -> addSlots(needed, item));
        needed.set(position);
        code.bind(label, needed);
        createArrays();
        if (usesStackFrame || notesArguments()) {
            // Some of the ways here may not have created a frame.
            state.frame = false;
            pushStackFrame().emit(JvmCode.DUP).load(int.class, position).put(PC);
        } else {
            usedFrame = true;
            runsOther = true;
            code.load(CallFrame.class, frame).load(VirtualMachine.class, virtualMachine).load(CallFrame.class, caller)
                    .load(JSValue.class, callee).load(JSValue.class, receiver).load(int.class, count)
                    .load(int.class, position);
            runtime(StackFrame.class, "stackFrame", CallFrame.class, VirtualMachine.class, CallFrame.class,
                    JSValue.class, JSValue.class, int.class, int.class).emit(JvmCode.DUP)
                    .store(StackFrame.class, stackFrame);
        }
        giveOperands(operands);
        code.jump(JvmCode.GOTO, endings.computeIfAbsent(List.of(locals, failure), key -> {
            JvmCode.Label end = new JvmCode.Label();
            outside(() -> leaveWith(end, locals, failure));
            return end;
        }));
    }

    private void loadInternal(Item item) {
        code.load(JSStackValue.class, slot(Kind.INTERNAL, item.home()));
    }

    private void looseEquals(boolean equal) {
        Item left = state.peek(1);
        Item right = state.peek(0);
        if (isNullish(left) || isNullish(right)) {
            Item other = isNullish(left) ? right : left;
            drop(2);
            test((expected, target) -> pushReference(other).invoke(IS_UNDETECTABLE)
                    .jump(expected == equal ? JvmCode.IFNE : JvmCode.IFEQ, target));
        } else if (isNumeric(left) && isNumeric(right)) {
            strictEquals(equal);
        } else {
            calculateGenerally(
                    () -> runtime(boolean.class, equal ? "isEqual" : "isDifferent", double.class, double.class),
                    Form.BOOLEAN, "match");
        }
    }

    /** Make several moves that have to look like one. */
    private void moveAll(List<Item[]> moves) {
        // An operand can be in the home that another one goes to. Get such operands out of the way first.
        int free = state.locals.length + 2 * state.stack.length;
        for (int i = 0; i < moves.size(); i++) {
            Item from = moves.get(i)[0];
            boolean overwritten = false;
            for (int j = 0; j < i && !overwritten; j++) {
                Item to = moves.get(j)[1];
                overwritten = from.home() == to.home() && from.home() >= 0;
            }
            if (overwritten && from.form() != Form.CONSTANT) {
                Item parked = from.at(free++);
                convert(from, parked);
                moves.get(i)[0] = parked;
            }
        }
        for (Item[] move : moves) {
            convert(move[0], move[1]);
        }
    }

    private void multiply() {
        Item left = state.peek(1);
        Item right = state.peek(0);
        if (isInteger(left) && isInteger(right) && right.detail() instanceof JSNumber constant && constant.value() > 0
                && !profile.isGeneral(pc)) {
            // The product cannot be a negative zero.
            int home = state.findHome();
            int product = slot(Kind.INTEGER, home);
            int wideProduct = slot(Kind.LONG, home);
            pushInteger(left).emit(JvmCode.I2L);
            pushInteger(right).emit(JvmCode.I2L).emit(JvmCode.LMUL).store(long.class, wideProduct);
            code.load(long.class, wideProduct).emit(JvmCode.L2I).store(int.class, product);
            code.load(long.class, wideProduct).load(int.class, product).emit(JvmCode.I2L).emit(JvmCode.LCMP)
                    .jump(JvmCode.IFNE, exit());
            drop(2);
            state.push(Item.of(Form.INTEGER, home));
            return;
        }
        calculate(JvmCode.DMUL);
    }

    /** Whether the frame still has to get the arguments, for those who can ask it for them. */
    private boolean notesArguments() {
        return !state.arguments && (showsArguments() || facts.arguments > 0);
    }

    private Opcode opcodeAt(int position) {
        return Opcode.decode(bytecode.getInstructions()[position]);
    }

    /** Generate code behind the rest that still belongs to the present instruction. */
    private void outside(Runnable body) {
        Site origin = site;
        int following = next;
        outside.add(() -> {
            site = origin;
            pc = origin.pc;
            next = following;
            state = origin.before.copy();
            runsOther = false;
            JvmCode.Label begin = code.here();
            body.run();
            guard(begin);
        });
    }

    /** Count the jumps back at the header of a loop. */
    private void poll() {
        JvmCode.Label due = new JvmCode.Label();
        code.increment(jumps, -1).load(int.class, jumps).jump(JvmCode.IFLE, due);
        detour(due, () -> {
            code.load(VirtualMachine.class, virtualMachine).push(profile, FunctionProfile.class);
            runtime(int.class, "poll", VirtualMachine.class, FunctionProfile.class).store(int.class, jumps);
            JvmCode.Label stays = new JvmCode.Label();
            code.load(int.class, jumps).jump(JvmCode.IFGT, stays);
            leaveAt(false);
            code.bind(stays);
        });
    }

    private void pushAddress(Item item) {
        if (item.addresses().size() == 1) {
            code.push(item.addresses().iterator().next());
        } else {
            code.load(int.class, slot(Kind.INTEGER, item.home()));
        }
    }

    private JvmCode pushArgument(int index) {
        if (sample != null) {
            return code.load(StackFrame.class, stackFrame).push(index).invoke(GET_ARGUMENT);
        }
        return code.load(JSValue[].class, arguments).load(int.class, count).push(index).invoke(ARGUMENT);
    }

    private JvmCode pushBuiltinCheck(Item target, JSNativeCallback callback) {
        code.load(VirtualMachine.class, virtualMachine);
        pushReference(target).push(callback, JSNativeCallback.class);
        return runtime(boolean.class, "calls", VirtualMachine.class, JSValue.class, JSNativeCallback.class);
    }

    private JvmCode pushCapture(int index) {
        usedVariables = true;
        return code.load(VarRef[].class, variables).push(index).emit(JvmCode.AALOAD);
    }

    /** Keep the elements of an array that nobody needs. Locals can change before the pattern takes them. */
    private void pushElements(int count) {
        List<Item> elements = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            Item element = state.peek(count - 1 - i);
            if (element.form() != Form.CONSTANT && element.home() >= 0 && element.home() < state.locals.length) {
                Item copy = element.at(state.findHome());
                convert(element, copy);
                state.set(count - 1 - i, copy);
                element = copy;
            }
            elements.add(element);
        }
        int home = state.findHome();
        drop(count);
        state.push(new Item(Form.ARRAY, home, new Elements(List.copyOf(elements), 0), false));
    }

    /** Push the frame of the activation, which knows the present instruction. */
    private void pushFrame() {
        runsOther = true;
        if (usesStackFrame) {
            code.load(StackFrame.class, stackFrame).push(pc).put(PC);
            for (int i = 0; i < parameters && !state.arguments && showsArguments(); i++) {
                if (!shared.get(i)) {
                    code.load(StackFrame.class, stackFrame).push(i);
                    pushReference(state.locals[i]);
                    runtime(StackFrame.class, "setLocal", StackFrame.class, int.class, JSValue.class).emit(JvmCode.POP);
                }
            }
            state.arguments = true;
            code.load(StackFrame.class, stackFrame);
            return;
        }
        usedFrame = true;
        if (state.frame) {
            code.load(CallFrame.class, frame).push(pc).put(PC);
        } else {
            code.load(CallFrame.class, frame).load(VirtualMachine.class, virtualMachine).load(CallFrame.class, caller)
                    .load(JSValue.class, callee).load(JSValue.class, receiver).load(int.class, count).push(pc);
            runtime(CallFrame.class, "frame", CallFrame.class, VirtualMachine.class, CallFrame.class, JSValue.class,
                    JSValue.class, int.class, int.class).store(CallFrame.class, frame);
            state.frame = true;
        }
        if (notesArguments()) {
            code.load(CallFrame.class, frame);
            if (wide) {
                code.load(JSValue[].class, arguments);
                runtime(JSValue[].class, "copyArguments", JSValue[].class);
                for (int i = 0; i < parameters; i++) {
                    if (!shared.get(i)) {
                        code.push(i);
                        pushReference(state.locals[i]);
                        runtime(JSValue[].class, "withArgument", JSValue[].class, int.class, JSValue.class);
                    }
                }
                runtime(void.class, "noteArguments", CallFrame.class, JSValue[].class);
                code.load(CallFrame.class, frame);
                state.arguments = true;
                return;
            }
            code.load(int.class, count);
            for (int i = 0; i < CompiledFunction.DIRECT_ARGUMENTS; i++) {
                Item parameter = i < parameters && !shared.get(i) ? state.locals[i] : Item.UNUSED;
                pushPair(parameter.form() == Form.UNUSED ? Item.of(Form.ANY, ARGUMENT_HOME - i) : parameter);
            }
            runtime(void.class, "noteArguments", CallFrame.class, int.class, JSValue.class, double.class, JSValue.class,
                    double.class, JSValue.class, double.class, JSValue.class, double.class);
            state.arguments = true;
        }
        code.load(CallFrame.class, frame);
    }

    /** Convert a number to a 32-bit integer as the bitwise operators do. */
    private JvmCode pushInt32(Item item) {
        return isInteger(item) ? pushInteger(item) : pushNumber(item).invoke(INT32);
    }

    /** Push a value that is a 32-bit integer. */
    private JvmCode pushInteger(Item item) {
        if (item.detail() instanceof JSNumber constant) {
            return code.push((int) constant.value());
        }
        if (item.detail() instanceof JSBoolean constant) {
            return code.push(constant.value() ? 1 : 0);
        }
        return code.load(int.class, slot(Kind.INTEGER, item.home()));
    }

    /** Push what the interpreter has on its operand stack for an iterator. */
    private void pushIterator(Item iterator, Item method) {
        code.load(VirtualMachine.class, virtualMachine);
        pushPosition(iterator);
        pushNext(method);
        runtime(JSStackValue.class, "toIterator", VirtualMachine.class, JSStackValue.class, int.class,
                JSStackValue.class);
    }

    /** Push the method that steps an iterator, or null for an array that needs none. */
    private void pushNext(Item method) {
        if (method.detail() == IteratorOpcodes.ITERATOR_DONE) {
            code.push(IteratorOpcodes.ITERATOR_DONE, JSStackValue.class);
        } else if (method.detail() != null) {
            code.emit(JvmCode.ACONST_NULL);
        } else {
            loadInternal(method);
        }
    }

    private JvmCode pushNumber(Item item) {
        if (item.detail() instanceof JSNumber constant) {
            return code.push(constant.value());
        }
        return isInteger(item)
                ? pushInteger(item).emit(JvmCode.I2D)
                : code.load(double.class, slot(Kind.NUMBER, item.home()));
    }

    /** Give the frame of the interpreter some operands. */
    private void pushOnFrame(Item... operands) {
        pushStackFrame();
        giveOperands(Arrays.asList(operands));
    }

    /** Push what the interpreter has on its operand stack for an operand. */
    private void pushOperand(Item item) {
        switch (item.form()) {
            case MARKER -> code.push(item.detail(), JSStackValue.class);
            case INTERNAL -> loadInternal(item);
            case NEXT -> {
                code.load(VirtualMachine.class, virtualMachine);
                pushNext(item);
                runtime(JSStackValue.class, "toNext", VirtualMachine.class, JSStackValue.class);
            }
            case ADDRESS -> {
                pushAddress(item);
                runtime(JSStackValue.class, "toReturnAddress", int.class);
            }
            default -> pushReference(item);
        }
    }

    /** Push an array with the top operands. */
    private void pushOperands(int operands) {
        code.array(JSValue.class, operands);
        for (int i = 0; i < operands; i++) {
            code.emit(JvmCode.DUP).push(i);
            pushReference(state.peek(operands - 1 - i)).emit(JvmCode.AASTORE);
        }
    }

    /** Push a value as a reference and a number. */
    private void pushPair(Item item) {
        switch (item.generalForm()) {
            case INTEGER, NUMBER -> {
                code.emit(JvmCode.ACONST_NULL);
                pushNumber(item);
            }
            case ANY -> code.load(JSValue.class, slot(Kind.REFERENCE, item.home())).load(double.class,
                    slot(Kind.NUMBER, item.home()));
            default -> pushReference(item).push(0.0);
        }
    }

    /** Push an iterator, or an array and the index of its next element. */
    private void pushPosition(Item iterator) {
        if (iterator.detail() instanceof Elements elements) {
            code.load(JSValue.class, slot(Kind.REFERENCE, iterator.home())).push(elements.index());
        } else {
            loadInternal(iterator);
            code.load(int.class, slot(Kind.INTEGER, iterator.home()));
        }
    }

    /** Push a value as an object. */
    private JvmCode pushReference(Item item) {
        if (item.form() == Form.CONSTANT) {
            return code.push(item.detail(), JSValue.class);
        }
        return switch (item.form()) {
            case ARRAY -> code.load(JSValue.class, slot(Kind.REFERENCE, item.home()));
            case INTEGER -> pushInteger(item).invoke(NUMBER_OF_INTEGER);
            case NUMBER -> pushNumber(item).invoke(NUMBER_OF);
            case BOOLEAN -> pushInteger(item).invoke(BOOLEAN_OF);
            case REFERENCE -> code.load(JSValue.class, slot(Kind.REFERENCE, item.home()));
            case ANY -> {
                pushPair(item);
                yield runtime(JSValue.class, "box", JSValue.class, double.class);
            }
            default -> throw new AssertionError(item);
        };
    }

    /** Push the value of a local that closures share. */
    private JvmCode pushShared(int local) {
        return keepsVariables
                ? code.load(VarRef.class, slot(Kind.VARIABLE, local)).invoke(GET_VARIABLE)
                : code.load(JSValue[].class, locals).push(local).emit(JvmCode.AALOAD);
    }

    /** Push the frame of the activation as the interpreter needs it, which knows the present instruction. */
    private JvmCode pushStackFrame() {
        if (usesStackFrame) {
            pushFrame();
            return code;
        }
        pushFrame();
        code.load(VirtualMachine.class, virtualMachine).load(CallFrame.class, caller).load(JSValue.class, callee)
                .load(JSValue.class, receiver);
        runtime(StackFrame.class, "stackFrame", CallFrame.class, VirtualMachine.class, CallFrame.class, JSValue.class,
                JSValue.class).store(StackFrame.class, stackFrame);
        return code.load(StackFrame.class, stackFrame).store(CallFrame.class, frame).load(StackFrame.class, stackFrame);
    }

    /** Push a number in the shortest way. Return its type. */
    private Class<?> pushUnboxed(Item item) {
        if (isInteger(item)) {
            pushInteger(item);
            return int.class;
        }
        pushNumber(item);
        return double.class;
    }

    /** Store an element. The value stays. */
    private void putElement() {
        Item object = toReference(2);
        Item key = state.peek(1);
        Item value = state.peek(0);
        JvmCode.Label other = new JvmCode.Label();
        pushReference(object);
        if (isInteger(key)) {
            pushInteger(key);
            pushPair(value);
            runtime(boolean.class, "putElement", JSValue.class, int.class, JSValue.class, double.class);
        } else {
            pushPair(key);
            pushPair(value);
            runtime(boolean.class, "putElement", JSValue.class, JSValue.class, double.class, JSValue.class,
                    double.class);
        }
        code.jump(JvmCode.IFEQ, other);
        detour(other, () -> {
            code.load(VirtualMachine.class, virtualMachine);
            pushFrame();
            pushReference(object);
            pushReference(key);
            pushReference(value);
            runtime(boolean.class, "putElementSlowly", VirtualMachine.class, CallFrame.class, JSValue.class,
                    JSValue.class, JSValue.class).jump(JvmCode.IFEQ, thrown());
        });
        drop(3);
        state.push(value);
    }

    /** Store a property by its name. The value stays. */
    private void putField() {
        Item object = state.peek(0);
        Item value = state.peek(1);
        JSPropertyCache cache = template.caches.getFieldWriteCache(bytecode.readI32(pc + 1));
        Item boxed = value;
        if (value.form() != Form.REFERENCE && value.form() != Form.CONSTANT) {
            boxed = Item.of(Form.REFERENCE, state.findHome());
            pushReference(value).store(JSValue.class, slot(Kind.REFERENCE, boxed.home()));
        }
        Item stored = boxed;
        JvmCode.Label other = new JvmCode.Label();
        code.push(cache, JSPropertyCache.class);
        pushReference(object);
        pushReference(stored);
        runtime(boolean.class, "putCached", JSPropertyCache.class, JSValue.class, JSValue.class).jump(JvmCode.IFEQ,
                other);
        detour(other, () -> {
            code.load(VirtualMachine.class, virtualMachine);
            pushFrame();
            code.push(cache, JSPropertyCache.class);
            pushReference(object);
            pushReference(stored);
            runtime(boolean.class, "putFieldSlowly", VirtualMachine.class, CallFrame.class, JSPropertyCache.class,
                    JSValue.class, JSValue.class).jump(JvmCode.IFEQ, thrown());
        });
        drop(1);
    }

    private Item readInitialized(int local) {
        checkInitialized(local);
        return readLocal(local);
    }

    private Item readLocal(int local) {
        if (!shared.get(local)) {
            return state.locals[local];
        }
        int home = state.findHome();
        pushShared(local).store(JSValue.class, slot(Kind.REFERENCE, home));
        return Item.of(Form.REFERENCE, home);
    }

    /** Give the operands that a local shares its home with another one, before the local changes. */
    private void release(int local) {
        int home = state.findHome();
        for (int i = 0; i < state.depth; i++) {
            Item item = state.stack[i];
            if (item.home() == local && item.form() != Form.CONSTANT) {
                convert(item, item.at(home));
                state.stack[i] = item.at(home);
            }
        }
    }

    private void remainder() {
        if (profile.isGeneral(pc)) {
            calculateGenerally(() -> code.invoke(REMAINDER), Form.ANY, null);
            return;
        }
        Item left = toNumber(1);
        Item right = toNumber(0);
        if (isInteger(left) && right.detail() instanceof JSNumber constant && isInteger(right)
                && constant.value() > 0) {
            // The remainder of a negative number can be a negative zero.
            pushInteger(left).jump(JvmCode.IFLT, exit());
            pushInteger(left);
            pushInteger(right);
            keepInteger(2, JvmCode.IREM);
            return;
        }
        int home = state.findHome();
        pushNumber(left);
        pushNumber(right).invoke(REMAINDER).store(double.class, slot(Kind.NUMBER, home));
        drop(2);
        state.push(Item.of(Form.NUMBER, home));
    }

    /** Remove an operand below others. */
    private void remove(int offset) {
        for (int i = offset; i > 0; i--) {
            state.set(i, state.peek(i - 1));
        }
        drop(1);
    }

    private void removeIterator(int marker) {
        for (int i = marker + 1; i < state.depth; i++) {
            state.stack[i - 3] = state.stack[i];
        }
        drop(3);
    }

    /** Return a value to the caller. */
    private void returnValue(Item item) {
        switch (item.generalForm()) {
            case INTEGER, NUMBER -> {
                code.load(VirtualMachine.class, virtualMachine);
                pushNumber(item).put(NUMBER).emit(JvmCode.ACONST_NULL);
            }
            case ANY ->
                code.load(VirtualMachine.class, virtualMachine).load(double.class, slot(Kind.NUMBER, item.home()))
                        .put(NUMBER).load(JSValue.class, slot(Kind.REFERENCE, item.home()));
            default -> pushReference(item);
        }
        code.emit(JvmCode.ARETURN);
    }

    /** Move some operands around, the first one of them below or above the others. */
    private void rotate(int offset, int operands, boolean down) {
        int bottom = offset + operands - 1;
        if (down) {
            Item top = state.peek(offset);
            for (int i = offset; i < bottom; i++) {
                state.set(i, state.peek(i + 1));
            }
            state.set(bottom, top);
        } else {
            Item last = state.peek(bottom);
            for (int i = bottom; i > offset; i--) {
                state.set(i, state.peek(i - 1));
            }
            state.set(offset, last);
        }
    }

    /** Send an exception to the handler that the instruction has, or to the caller. */
    private void route() {
        for (int marker = findMarker(state); marker >= 0; marker = findMarker(state)) {
            JSCatchOffset offset = (JSCatchOffset) state.stack[marker].detail();
            if (!offset.isIteratorCloseMarker()) {
                state.depth = marker;
                code.load(VirtualMachine.class, virtualMachine);
                runtime(JSValue.class, "takeException", VirtualMachine.class);
                keepReference();
                go(offset.offset());
                return;
            }
            Item iterator = state.stack[marker - 2];
            createArrays();
            code.load(VirtualMachine.class, virtualMachine);
            pushFrame();
            pushPosition(iterator);
            pushNext(state.stack[marker - 1]);
            runtime(void.class, "closeAfterThrow", VirtualMachine.class, CallFrame.class, JSStackValue.class, int.class,
                    JSStackValue.class);
            state.depth = marker - 2;
        }
        if (sample != null) {
            // The interpreter ends the activation.
            code.load(StackFrame.class, stackFrame).push(pc).put(PC).push(1).emit(JvmCode.IRETURN);
            return;
        }
        leave();
        code.push(CompiledFunction.THROWN, JSValue.class).emit(JvmCode.ARETURN);
    }

    private JvmCode runtime(Class<?> result, String name, Class<?>... parameters) {
        return code.invoke(JvmClass.Member.staticMethod(FunctionRuntime.class, name, result, parameters));
    }

    /** The state as another place expects it: each value in the home that belongs to it. */
    private FunctionState settle(FunctionState from, int target) {
        FunctionState result = from.copy();
        for (int i = 0; i < result.locals.length; i++) {
            if (!shared.get(i) && !isLive(target, i)) {
                result.locals[i] = Item.UNUSED;
            }
        }
        for (int i = 0; i < result.depth; i++) {
            result.stack[i] = result.stack[i].at(result.locals.length + i);
        }
        return result;
    }

    private void shift(Opcode opcode) {
        if (profile.isGeneral(pc)) {
            executeOpcode(2, 1);
            return;
        }
        Item left = toNumber(1);
        Item right = toNumber(0);
        pushInt32(left);
        pushInt32(right);
        if (opcode != Opcode.SHR) {
            keepInteger(2, switch (opcode) {
                case AND -> JvmCode.IAND;
                case OR -> JvmCode.IOR;
                case XOR -> JvmCode.IXOR;
                case SHL -> JvmCode.ISHL;
                default -> JvmCode.ISHR;
            });
            return;
        }
        if (right.detail() instanceof JSNumber constant && (Interpreter.int32(constant.value()) & 31) != 0) {
            // The result fits into 31 bits.
            keepInteger(2, JvmCode.IUSHR);
            return;
        }
        code.emit(JvmCode.IUSHR).invoke(UNSIGNED);
        keepNumber(2, JvmCode.L2D);
    }

    /** Whether somebody else can see the arguments of the running function. */
    private boolean showsArguments() {
        return !template.strict && !template.arrow;
    }

    /** The variable of a kind for a home. */
    private int slot(Kind kind, int home) {
        return slots.computeIfAbsent(home * KINDS + kind.ordinal(), key -> allocate(kind.type));
    }

    /** Start to iterate a value. An array needs no iterator unless a script has changed how arrays iterate. */
    private void startIteration() {
        if (state.peek(0).form() == Form.ARRAY) {
            code.load(VirtualMachine.class, virtualMachine);
            runtime(boolean.class, "hasNothingToClose", VirtualMachine.class).jump(JvmCode.IFEQ, exit());
            Item array = state.pop();
            state.push(new Item(Form.ELEMENTS, array.home(), array.detail(), false));
            state.push(new Item(Form.NEXT, Item.NOWHERE, Form.ARRAY, false));
            state.push(new Item(Form.MARKER, Item.NOWHERE, JSCatchOffset.ITERATOR_CLOSE_MARKER, false));
            return;
        }
        Item iterable = toReference(0);
        Item iterator = Item.of(Form.ITERATOR, state.findHome());
        Item method = Item.of(Form.NEXT, state.findHome(iterator.home() + 1));
        int source = slot(Kind.INTERNAL, iterator.home());
        int index = slot(Kind.INTEGER, iterator.home());
        int nextMethod = slot(Kind.INTERNAL, method.home());
        JvmCode.Label general = new JvmCode.Label();
        code.load(VirtualMachine.class, virtualMachine);
        pushReference(iterable);
        runtime(boolean.class, "iteratesDirectly", VirtualMachine.class, JSValue.class).jump(JvmCode.IFEQ, general);
        pushReference(iterable).store(JSStackValue.class, source);
        code.push(0).store(int.class, index);
        code.emit(JvmCode.ACONST_NULL).store(JSStackValue.class, nextMethod);
        detour(general, () -> {
            executeAll(iterable);
            code.load(StackFrame.class, stackFrame);
            runtime(JSStackValue.class, "popInternal", StackFrame.class).emit(JvmCode.POP);
            code.load(StackFrame.class, stackFrame);
            runtime(JSStackValue.class, "popInternal", StackFrame.class).store(JSStackValue.class, nextMethod);
            code.load(StackFrame.class, stackFrame);
            runtime(JSStackValue.class, "popInternal", StackFrame.class).store(JSStackValue.class, source);
            code.push(0).store(int.class, index);
        });
        drop(1);
        state.push(iterator);
        state.push(method);
        state.push(new Item(Form.MARKER, state.findHome(), JSCatchOffset.ITERATOR_CLOSE_MARKER, false));
    }

    private void strictEquals(boolean equal) {
        Item left = state.peek(1);
        Item right = state.peek(0);
        drop(2);
        Item constant = isIdentified(right) ? right : isIdentified(left) ? left : null;
        Item other = constant == right ? left : right;
        if (constant != null && (other.form() == Form.REFERENCE || other.form() == Form.ANY)) {
            test((expected, target) -> {
                code.load(JSValue.class, slot(Kind.REFERENCE, other.home()));
                if (constant.detail() instanceof JSString text) {
                    code.push(text, JSString.class).invoke(IS_SAME_TEXT)
                            .jump(expected == equal ? JvmCode.IFNE : JvmCode.IFEQ, target);
                } else {
                    code.push(constant.detail(), JSValue.class)
                            .jump(expected == equal ? JvmCode.IF_ACMPEQ : JvmCode.IF_ACMPNE, target);
                }
            });
        } else if (isInteger(left) && isInteger(right)) {
            test((expected, target) -> {
                pushInteger(left);
                pushInteger(right).jump(expected == equal ? JvmCode.IF_ICMPEQ : JvmCode.IF_ICMPNE, target);
            });
        } else if (isNumeric(left) && isNumeric(right)) {
            test((expected, target) -> {
                pushNumber(left);
                pushNumber(right).emit(JvmCode.DCMPL).jump(expected == equal ? JvmCode.IFEQ : JvmCode.IFNE, target);
            });
        } else {
            test((expected, target) -> {
                pushPair(left);
                pushPair(right);
                runtime(boolean.class, "strictEquals", JSValue.class, double.class, JSValue.class, double.class)
                        .jump(expected == equal ? JvmCode.IFNE : JvmCode.IFEQ, target);
            });
        }
    }

    private void subtract() {
        if (profile.isGeneral(pc) && !(isNumeric(state.peek(0)) && isNumeric(state.peek(1)))) {
            calculateGenerally(() -> code.emit(JvmCode.DSUB), Form.ANY, null);
            return;
        }
        Item left = toNumber(1);
        Item right = toNumber(0);
        boolean wraps = isMasked(next);
        if (isInteger(left) && isInteger(right) && (wraps || !profile.isGeneral(pc))) {
            pushInteger(left);
            pushInteger(right);
            int slot = keepInteger(2, JvmCode.ISUB);
            if (!wraps) {
                checkSum(left, right, slot, true);
            }
            return;
        }
        calculate(JvmCode.DSUB);
    }

    /** Take the reference on the operand stack of the JVM over into the variable of an item. */
    private void takeOver(Item item, int input, JvmCode.Label other) {
        int reference = slot(Kind.REFERENCE, item.form() == Form.CONSTANT ? SCRATCH_HOME : item.home());
        code.store(JSValue.class, reference);
        if (item.form() == Form.CONSTANT) {
            code.load(JSValue.class, reference).push(item.detail(), JSValue.class);
        } else if (item.form().isNumeric()) {
            code.load(JSValue.class, reference).push(JSNumber.of(item.form() == Form.INTEGER ? 0 : 0.5), JSValue.class);
        } else if (item.form() == Form.BOOLEAN) {
            code.load(JSValue.class, reference).push(JSBoolean.TRUE, JSValue.class);
        } else if (!item.hole()) {
            code.load(JSValue.class, reference).emit(JvmCode.ACONST_NULL);
        }
        if (item.form() == Form.CONSTANT || item.form() == Form.BOOLEAN || item.form().isNumeric() || !item.hole()) {
            code.push(item.form() == Form.CONSTANT ? 1 : 0).push(profile, FunctionProfile.class).push(pc).push(input);
            runtime(boolean.class, "accepts", JSValue.class, JSValue.class, boolean.class, FunctionProfile.class,
                    int.class, int.class).jump(JvmCode.IFEQ, other);
        }
        switch (item.form()) {
            case INTEGER, NUMBER -> {
                code.load(JSValue.class, reference).invoke(TO_NUMBER);
                if (item.form() == Form.INTEGER) {
                    code.emit(JvmCode.D2I).store(int.class, slot(Kind.INTEGER, item.home()));
                } else {
                    code.store(double.class, slot(Kind.NUMBER, item.home()));
                }
            }
            case BOOLEAN -> {
                code.load(JSValue.class, reference);
                runtime(boolean.class, "isTrue", JSValue.class).store(int.class, slot(Kind.INTEGER, item.home()));
            }
            case ANY -> code.push(0.0).store(double.class, slot(Kind.NUMBER, item.home()));
            default -> {
                // The reference is all.
            }
        }
    }

    /** Load the values that a loop starts with. Give up if one of them is not what the code expects. */
    private void takeOver(JvmCode.Label other) {
        for (int i = 0; i < state.locals.length; i++) {
            Item item = state.locals[i];
            if (item.form() != Form.SHARED && item.form() != Form.UNUSED) {
                code.load(JSValue[].class, locals).push(i).emit(JvmCode.AALOAD);
                takeOver(item, i, other);
            }
        }
        for (int i = 0; i < state.depth; i++) {
            Item item = state.stack[i];
            code.load(StackFrame.class, stackFrame).push(i);
            runtime(JSStackValue.class, "readOperand", StackFrame.class, int.class);
            switch (item.form()) {
                case MARKER -> code.push(item.detail(), JSStackValue.class).jump(JvmCode.IF_ACMPNE, other);
                case ADDRESS -> runtime(int.class, "toAddress", JSStackValue.class).store(int.class,
                        slot(Kind.INTEGER, item.home()));
                case INTERNAL, NEXT -> code.store(JSStackValue.class, slot(Kind.INTERNAL, item.home()));
                case ITERATOR -> code.store(JSStackValue.class, slot(Kind.INTERNAL, item.home())).push(0)
                        .store(int.class, slot(Kind.INTEGER, item.home()));
                default -> {
                    code.cast(JSValue.class);
                    takeOver(item, item.home(), other);
                }
            }
        }
        code.load(StackFrame.class, stackFrame);
        runtime(void.class, "clearOperands", StackFrame.class);
    }

    /** Turn the overflow on the operand stack of the JVM into an exception of the script. */
    private void takeOverflow(boolean handled) {
        int overflow = allocate(Throwable.class);
        code.store(Throwable.class, overflow).load(VirtualMachine.class, virtualMachine);
        if (usesStackFrame) {
            code.load(StackFrame.class, stackFrame);
        } else {
            // The frame knows which call it was.
            usedFrame = true;
            code.load(CallFrame.class, frame).load(VirtualMachine.class, virtualMachine).load(CallFrame.class, caller)
                    .load(JSValue.class, callee).load(JSValue.class, receiver).load(int.class, count);
            runtime(CallFrame.class, "frame", CallFrame.class, VirtualMachine.class, CallFrame.class, JSValue.class,
                    JSValue.class, int.class);
        }
        code.load(Throwable.class, overflow).push(handled ? 1 : 0);
        runtime(void.class, "takeOverflow", VirtualMachine.class, CallFrame.class, Throwable.class, boolean.class);
    }

    /** Use the outcome of a test, which is a jump if the next instruction is one. */
    private void test(Test test) {
        int position = next;
        boolean expected = true;
        while (!facts.leaders.get(position) && opcodeAt(position) == Opcode.LNOT) {
            expected = !expected;
            position++;
        }
        if (!facts.leaders.get(position)
                && (opcodeAt(position) == Opcode.IF_TRUE || opcodeAt(position) == Opcode.IF_FALSE)) {
            Opcode branch = opcodeAt(position);
            next = position + branch.getSize();
            test.jump((branch == Opcode.IF_TRUE) == expected, edge(facts.targetOf(branch, position)));
            return;
        }
        int home = state.findHome();
        int slot = slot(Kind.INTEGER, home);
        JvmCode.Label holds = new JvmCode.Label();
        JvmCode.Label done = new JvmCode.Label();
        test.jump(true, holds);
        code.push(0).store(int.class, slot).jump(JvmCode.GOTO, done);
        code.bind(holds);
        code.push(1).store(int.class, slot);
        code.bind(done);
        state.push(Item.of(Form.BOOLEAN, home));
    }

    /** Where the present instruction goes when it has thrown. */
    private JvmCode.Label thrown() {
        return findRoute().label;
    }

    /** Make sure that an operand is a number. The interpreter takes over if it is something else. */
    private Item toNumber(int offset) {
        Item item = state.peek(offset);
        if (isNumeric(item)) {
            return item;
        }
        int home = item.home() >= 0 && item.form() != Form.CONSTANT ? item.home() : state.findHome();
        int slot = slot(Kind.NUMBER, home);
        pushPair(item);
        runtime(double.class, "numberOf", JSValue.class, double.class).store(double.class, slot);
        code.load(double.class, slot);
        LoopCompiler.jumpIfNumber(code, false, exit());
        Item number = Item.of(Form.NUMBER, home);
        if (home == item.home()) {
            state.refine(item, number);
        } else {
            state.set(offset, number);
        }
        return number;
    }

    /** Make sure that an operand has an object to refer to, so that several uses share it. */
    private Item toReference(int offset) {
        Item item = state.peek(offset);
        if (item.form() == Form.REFERENCE || item.form() == Form.CONSTANT) {
            return item;
        }
        int home = state.findHome();
        pushReference(item).store(JSValue.class, slot(Kind.REFERENCE, home));
        Item reference = Item.of(Form.REFERENCE, home);
        state.set(offset, reference);
        return reference;
    }

    private boolean usesReceiver() {
        return facts.usesReceiver || usesStackFrame;
    }

    private static void addMove(List<Item[]> moves, Item from, Item to) {
        boolean stays = switch (to.form()) {
            case CONSTANT, MARKER, SHARED, UNUSED -> true;
            case ADDRESS -> to.addresses().size() == 1 || from.home() == to.home() && from.addresses().size() > 1;
            default -> from.form() == to.form() && from.home() == to.home();
        };
        if (!stays) {
            moves.add(new Item[]{from, to});
        }
    }

    /**
     * Generate the code of a function.
     *
     * @return null if HotSpot would not compile it
     */
    static CompiledFunction compile(JSBytecodeFunction function, FunctionProfile profile)
            throws IllegalAccessException {
        FunctionCompiler compiler = new FunctionCompiler(function, profile, null, 0);
        return compiler.wide
                ? compiler.generate(CompiledFunction.Wide.class)
                : compiler.generate(CompiledFunction.class);
    }

    /**
     * Generate the code that goes on with the loops of a function where the interpreter is.
     *
     * @param frame
     *            the frame, at the header of a loop
     * @return null if HotSpot would not compile it
     */
    static CompiledRegion compile(StackFrame frame, FunctionProfile profile) throws IllegalAccessException {
        JSBytecodeFunction function = (JSBytecodeFunction) frame.getFunction();
        CompiledRegion region = new FunctionCompiler(function, profile, frame, 0).generate(CompiledRegion.class);
        // The code from one loop on can be a small part of a large function.
        return region != null
                ? region
                : new FunctionCompiler(function, profile, frame, frame.pc).generate(CompiledRegion.class);
    }

    /** The topmost marker of a handler or an iterator, or -1. */
    private static int findMarker(FunctionState state) {
        int index = state.depth - 1;
        while (index >= 0 && state.stack[index].form() != Form.MARKER) {
            index--;
        }
        return index;
    }

    /** Whether the reference of a value tells if it is the same as this constant. */
    private static boolean isIdentified(Item item) {
        return item.form() == Form.CONSTANT && (item.detail() instanceof JSBoolean || item.detail() instanceof JSNull
                || item.detail() instanceof JSString || item.detail() instanceof JSUndefined);
    }

    private static boolean isInteger(Item item) {
        return item.generalForm() == Form.INTEGER;
    }

    private static boolean isNullish(Item item) {
        return item.isConstant(JSUndefined.INSTANCE) || item.isConstant(JSNull.INSTANCE);
    }

    private static boolean isNumeric(Item item) {
        return item.generalForm().isNumeric();
    }

    /** Whether a special object depends on nothing that generated code does without. */
    private static boolean isPlainObject(int type) {
        return switch (type) {
            case BytecodeOperands.SPECIAL_OBJECT_ARGUMENTS, BytecodeOperands.SPECIAL_OBJECT_MAPPED_ARGUMENTS,
                    BytecodeOperands.SPECIAL_OBJECT_NEW_TARGET, BytecodeOperands.SPECIAL_OBJECT_HOME_OBJECT,
                    BytecodeOperands.SPECIAL_OBJECT_NULL_PROTOTYPE, BytecodeOperands.SPECIAL_OBJECT_IMPORT_META ->
                true;
            default -> false;
        };
    }

    /** What a variable of the generated code can hold. */
    private enum Kind {
        INTEGER(int.class),
        INTERNAL(JSStackValue.class),
        LONG(long.class),
        NUMBER(double.class),
        REFERENCE(JSValue.class),
        VARIABLE(VarRef.class);

        final Class<?> type;

        Kind(Class<?> type) {
            this.type = type;
        }
    }

    /** The way of an exception to its handler, or out of the function. */
    private static final class Route {
        final JvmCode.Label label = new JvmCode.Label();
        /** The slots that have a value on this way. */
        final BitSet needed;
        /** The handler for an overflow of the stack, which goes on at the label, or null if there is none yet. */
        JvmCode.Label overflow;

        Route(BitSet needed) {
            this.needed = needed;
        }
    }

    /** An instruction, with what the code outside that belongs to it has in common. */
    private static final class Site {
        /** The state before the instruction, which the interpreter can go on with. */
        final FunctionState before;
        /** Where the interpreter takes over, or null as long as nothing asks for it. */
        JvmCode.Label exit;
        final int pc;
        /** Where the instruction goes when it has thrown, or null as long as nothing asks for it. */
        Route thrown;

        Site(int pc, FunctionState before) {
            this.pc = pc;
            this.before = before;
        }
    }

    /** Generates a jump that depends on the outcome of a test. Otherwise the code goes on behind it. */
    @FunctionalInterface
    private interface Test {
        void jump(boolean expected, JvmCode.Label target);
    }
}
