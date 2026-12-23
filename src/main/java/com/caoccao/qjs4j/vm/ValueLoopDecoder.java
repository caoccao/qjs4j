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

import com.caoccao.qjs4j.core.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.TreeMap;

/**
 * Interpret a loop body once, in the order of its bytecode, on registers instead of values. A store to a local only
 * renames a register. A jump records the state it leaves with, and the instruction it leads to continues with what all
 * the paths there have in common, as V8's Maglev builds its graph.
 * <p>
 * A capture or a global that the body assigns gets a register as a local does. No script runs in between that could
 * read or change the variable, so the loop loads it once per batch and stores its last value. The global object shows a
 * global as a property. A read that could find an assigned one there keeps away from that object.
 * <p>
 * An array literal is a list of registers until something needs the object, and so is an entry that a {@code for...of}
 * loop gets from an iterator. An array pattern reads the elements without an iterator. A swap of two variables only
 * moves values between registers then, as it does in V8 after escape analysis.
 * <p>
 * A {@code try} block needs no work of its own. Every step is pure, and one that would throw fails its guard instead,
 * so no path of the plan leads to a handler. An instruction the plan does not cover ends its path in the same way: the
 * interpreter runs the iterations that get there.
 */
final class ValueLoopDecoder {
    private static final int MAX_ARGUMENTS = 2;
    /** Every way into a finally block decodes it again. Nested ones could multiply without a limit. */
    private static final int MAX_FINALLY_OPERATIONS = 256;
    /** Jumps to follow from one instruction. An empty endless loop leads back to itself. */
    private static final int MAX_HOPS = 16;
    private static final int UNASSIGNED = ValueLoopGraph.UNASSIGNED;

    /** The registers of the captures and globals that a path of the plan assigns. */
    private final BitSet assigned = new BitSet();
    /** Whether the body assigns a global, which can be a property of an object it reads. */
    private boolean assignsGlobal;
    /** The register that holds each variable at this point. A binding in its temporal dead zone has none. */
    private int[] bindings;
    /** Counts the straight runs of instructions. Only a guard in the same run is certain to be needed. */
    private int block;
    private int blockCount;
    /** Where an iteration begins. */
    private final int body;
    private final FunctionCaches caches;
    private int callCount;
    /** Whether every iteration that the plan completes comes through here. */
    private boolean certain = true;
    /** Whether every such iteration enters the finally block that is being decoded, or true outside of one. */
    private boolean certainEntry = true;
    private final Bytecode code;
    /** The most that any path to this point owes the interrupt counter. */
    private int cost;
    /** Whether the loop test and the step are not part of the body. */
    private final boolean counted;
    /** What the operand stack holds besides registers. A negative stack slot names one. */
    private final ArrayList<Object> deferred = new ArrayList<>();
    private final int end;
    /** Locals the body declares. Each iteration starts them again, so none is read before it is assigned. */
    private final BitSet fresh = new BitSet();
    private final ValueLoopGraph graph;
    private final ArrayList<Guard> guards = new ArrayList<>();
    /** The locals, then the captures and globals that the body assigns. The first registers belong to them. */
    private final ArrayList<ValueLoop.Variable> homes = new ArrayList<>();
    private final int locals;
    private TreeMap<Integer, ValueLoopGraph.Merge> merges = new TreeMap<>();
    private int pc;
    /** Whether a path leads to this point. The code after a jump waits for the next merge. */
    private boolean reachable = true;
    private int sp;
    private int space = 2;
    private int[] stack;
    /** What the loop iterates, or null when it is not a {@code for...of} loop. */
    private final Values values;

    /**
     * @param loop
     *            the loop test and step, or null when both belong to the body
     * @param values
     *            what the loop iterates, or null when it is not a {@code for...of} loop
     */
    private ValueLoopDecoder(Bytecode code, NumericLoopDecoder.Header loop, Values values, int body, int end,
            FunctionCaches caches, ValueLoop.Doubts doubts) {
        this.code = code;
        this.values = values;
        this.caches = caches;
        doubts.observe(caches);
        this.body = body;
        this.end = end;
        counted = loop != null;
        pc = body;
        locals = code.getLocalCount();
        for (int i = 0; i < locals; i++) {
            homes.add(new ValueLoop.Variable(ValueLoop.Source.LOCAL, i));
        }
        findAssignments(doubts);
        graph = new ValueLoopGraph(loop, values != null, homes, doubts);
        // No instruction pushes more than two values for each of its bytes. An increment pushes its literal above the
        // operand.
        stack = new int[2 * (end - pc) + 2];
        bindings = new int[homes.size()];
        Arrays.setAll(bindings, i -> i);
    }

    /**
     * Stack: left right -> result. The addition is a concatenation if one of its operands is always a string. It can be
     * one if it has been one before, and then leaves the choice to the operands.
     */
    private boolean add(int site) {
        if (sp < 2) {
            return false;
        }
        boolean concatenation = isText(stack[sp - 1]) || isText(stack[sp - 2]);
        if (!concatenation && !caches.hasConcatenation(site)) {
            return arithmetic(ValueLoop.ADD);
        }
        if (!hasValues(2)) {
            return false;
        }
        int right = stack[sp - 1];
        int left = stack[sp - 2];
        // Arithmetic and the loop counter are unboxed. Only the other operand needs a reference then.
        boolean prepend = graph.get(left).unboxed;
        if (prepend && graph.get(right).unboxed) {
            return arithmetic(ValueLoop.ADD);
        }
        cost++;
        sp -= 2;
        ValueLoopGraph.Operation sum = emitCall(prepend ? right : left,
                concatenation ? ValueLoopGraph.Kind.STRING : ValueLoopGraph.Kind.ANY, prepend ? left : right);
        sum.intrinsic = prepend ? Addition.PREPEND : Addition.APPEND;
        return true;
    }

    /** Stack: left right -> result. An operand that is not a number fails its guard as the loop runs. */
    private boolean arithmetic(int op) {
        if (sp < 2) {
            return false;
        }
        int right = operand(stack[--sp]);
        int left = operand(stack[--sp]);
        if (left == UNASSIGNED || right == UNASSIGNED) {
            return false;
        }
        if (op == ValueLoop.OR && graph.get(right).literal instanceof JSNumber number && number.value() == 0) {
            op = ValueLoop.INT32;
            right = left;
        }
        emit(op, left, right, ValueLoopGraph.Kind.NUMBER);
        return true;
    }

    /**
     * Stack: value -> empty, or value -> value. The store tests the variable, which nothing need have read. It does so
     * again where paths have met, because one of them can have left out the test.
     */
    private boolean assign(ValueLoop.Source source, int index, boolean pop) {
        int home = home(source, index);
        if (home == UNASSIGNED || !hasValues(1)) {
            return false;
        }
        input(source, index, home);
        assigned.set(home);
        bindings[home] = stack[sp - 1];
        sp -= pop ? 1 : 0;
        return true;
    }

    /** Stack: condition -> empty. Both paths know the outcome, so a copy of the condition is a constant on each. */
    private boolean branch(boolean whenTrue, int target) {
        if (sp == 0) {
            return false;
        }
        int top = stack[--sp];
        Condition condition;
        if (top >= 0) {
            JSValue literal = graph.get(top).literal;
            if (literal != null) {
                if (Interpreter.truthy(literal) == whenTrue) {
                    jump(target);
                }
                return true;
            }
            condition = new Condition(BranchingValueLoop.TRUTHY, top, top, true);
        } else if (deferred.get(~top) instanceof Condition pending) {
            condition = pending;
        } else {
            return false;
        }
        for (int i = 0; i < sp; i++) {
            if (stack[i] != top) {
                materialize(i);
            }
        }
        int[] fallThrough = Arrays.copyOf(stack, sp);
        if (top < 0) {
            for (int i = 0; i < sp; i++) {
                if (stack[i] == top) {
                    stack[i] = graph.literal(JSBoolean.valueOf(whenTrue));
                    fallThrough[i] = graph.literal(JSBoolean.valueOf(!whenTrue));
                }
            }
        }
        ValueLoopGraph.Operation branch = new ValueLoopGraph.Operation(condition.test, condition.left, condition.right,
                UNASSIGNED, block, cost);
        branch.expected = condition.expected == whenTrue;
        branch.edge = edge(target, true, top, whenTrue);
        graph.add(branch);
        System.arraycopy(fallThrough, 0, stack, 0, sp);
        block = ++blockCount;
        certain = false;
        graph.beginBlock();
        return true;
    }

    /** Stack: left right -> condition. The branch that follows usually consumes it without a value in between. */
    private boolean compare(int test, int left, int right, boolean expected) {
        return left != UNASSIGNED && right != UNASSIGNED && defer(new Condition(test, left, right, expected));
    }

    /** Replace an array literal by the array, because something needs the object. */
    private boolean createArray(int slot) {
        int item = stack[slot];
        if (!(deferred.get(~item) instanceof Literal literal) || literal.elements.length == 0
                || literal.elements.length > ArrayOperation.MAX_ELEMENTS) {
            return false;
        }
        int[] elements = literal.elements;
        ValueLoopGraph.Operation creation = emitCall(elements[0], ValueLoopGraph.Kind.OTHER,
                Arrays.copyOfRange(elements, 1, elements.length));
        creation.intrinsic = ArrayOperation.CREATE;
        int array = stack[--sp];
        for (int i = 0; i < sp; i++) {
            // Every copy is the same object.
            stack[i] = stack[i] == item ? array : stack[i];
        }
        return true;
    }

    private ValueLoop decode() {
        decodeUntil(end);
        if (reachable) {
            jump(end);
        }
        return graph.link(caches, assigned, fresh, space, callCount);
    }

    /** Stack: callee receiver argument... -> result. */
    private boolean decodeCall(int count) {
        int base = sp - count - 2;
        if (count > MAX_ARGUMENTS || base < 0 || !hasValues(count + 1)) {
            return false;
        }
        int receiver = stack[base + 1];
        int target = stack[base];
        Method method = null;
        if (target < 0) {
            if (!(deferred.get(~target) instanceof Method pending)) {
                return false;
            }
            method = pending;
        }
        // A plain call has an undefined receiver. The plan relies on it: only a method can depend on its receiver.
        if (method != null ? method.receiver != receiver : graph.get(receiver).literal != JSUndefined.INSTANCE) {
            return false;
        }
        cost++;
        int[] arguments = Arrays.copyOfRange(stack, base + 2, sp);
        sp = base;
        ValueLoopGraph.Operation call = emitCall(receiver, ValueLoopGraph.Kind.ANY, arguments);
        call.atom = method != null ? method.atom : UNASSIGNED;
        call.callee = method != null ? UNASSIGNED : target;
        return true;
    }

    /**
     * Stack: return address -> return address. Decode a finally block in place, once for each instruction that enters
     * it. The paths that enter it from different places never meet inside, so each keeps what it knows.
     *
     * @return the pc of the instruction that ends the block, or -1 when the plan does not cover it
     */
    private int decodeFinally(int start) {
        // Compiled code only enters a block further on, so this cannot recurse into the same one.
        int stop = start < pc ? -1 : findReturn(start);
        if (stop < 0 || graph.size() > MAX_FINALLY_OPERATIONS) {
            return -1;
        }
        TreeMap<Integer, ValueLoopGraph.Merge> outerMerges = merges;
        boolean outerEntry = certainEntry;
        merges = new TreeMap<>();
        certainEntry = certain;
        pc = start;
        decodeUntil(stop);
        // A break or a continue inside the block leads out of it with the return address still on the stack.
        for (ValueLoopGraph.Merge merge : merges.values()) {
            merge.edges.forEach(ValueLoopGraph.Edge::leave);
        }
        merges = outerMerges;
        certainEntry = outerEntry;
        return stop;
    }

    /**
     * Handlers run most calls, indexed reads, divisions and uncached names. Each of them owes one interrupt count.
     *
     * @return whether the plan covers the instruction. The interpreter runs the iterations that reach any other.
     */
    private boolean decodeInstruction(Opcode op, int operand) {
        switch (op) {
            case SET_LOC_UNINITIALIZED -> {
                int local = code.readU16(operand);
                // A slot the body has already used belongs to an outer binding.
                if (local >= locals || graph.isHeaderLocal(local)
                        || !fresh.get(local) && (bindings[local] != local || graph.isInput(local))) {
                    return false;
                }
                fresh.set(local);
                bindings[local] = UNASSIGNED;
                return true;
            }
            case GET_LOC, GET_LOC_CHECK -> {
                int local = code.readU16(operand);
                return isReadable(local) && push(bindings[local] == local ? input(local) : bindings[local]);
            }
            case GET_LOC8 -> {
                cost++;
                int local = code.readU8(operand);
                return isReadable(local) && push(bindings[local] == local ? input(local) : bindings[local]);
            }
            case PUT_LOC, PUT_LOC_CHECK, SET_LOC, SET_LOC_CHECK -> {
                int local = code.readU16(operand);
                if (local >= locals || graph.isHeaderLocal(local) || !hasValues(1)) {
                    return false;
                }
                if (op == Opcode.PUT_LOC_CHECK || op == Opcode.SET_LOC_CHECK) {
                    if (!isReadable(local)) {
                        return false;
                    }
                    if (bindings[local] == local
                            || !fresh.get(local) && graph.isDoubtful(ValueLoop.Source.LOCAL, local)) {
                        // The store tests the binding even where nothing reads it, or where only some paths have.
                        input(local);
                    }
                }
                bindings[local] = stack[sp - 1];
                if (op == Opcode.PUT_LOC || op == Opcode.PUT_LOC_CHECK) {
                    sp--;
                }
                return true;
            }
            case GET_VAR_REF, GET_VAR_REF_CHECK -> {
                return push(read(ValueLoop.Source.CAPTURE, code.readU16(operand)));
            }
            case PUT_VAR_REF, PUT_VAR_REF_CHECK -> {
                return assign(ValueLoop.Source.CAPTURE, code.readU16(operand), true);
            }
            case SET_VAR_REF -> {
                cost++;
                return assign(ValueLoop.Source.CAPTURE, code.readU16(operand), false);
            }
            case GET_VAR, GET_VAR_UNDEF -> {
                return push(read(ValueLoop.Source.GLOBAL, code.readI32(operand)));
            }
            case PUT_VAR -> {
                cost++;
                return assign(ValueLoop.Source.GLOBAL, code.readI32(operand), true);
            }
            case MAKE_VAR_REF -> {
                return defer(new Reference(code.readI32(operand)));
            }
            case GET_REF_VALUE -> {
                return sp > 0 && stack[sp - 1] < 0 && deferred.get(~stack[sp - 1]) instanceof Reference reference
                        && push(read(ValueLoop.Source.GLOBAL, reference.atom));
            }
            case PUT_REF_VALUE -> {
                // Stack: reference value -> empty.
                return hasValues(1) && isReference(1)
                        && assign(ValueLoop.Source.GLOBAL, ((Reference) deferred.get(~stack[sp - 2])).atom, true)
                        && --sp >= 0;
            }
            case INSERT3, PERM4 -> {
                // Stack: reference value -> value reference value, or reference old new -> old reference new.
                boolean insert = op == Opcode.INSERT3;
                cost++;
                if (!hasValues(insert ? 1 : 2) || !isReference(insert ? 1 : 2)) {
                    return false;
                }
                int value = stack[--sp];
                int result = insert ? value : stack[--sp];
                int reference = stack[--sp];
                push(result);
                push(reference);
                return push(value);
            }
            case RETURN, RETURN_UNDEF -> {
                leave(true);
                return true;
            }
            case ROT3L -> {
                // Stack: value reference -> reference value. The reference of a global takes two slots.
                cost++;
                if (!isReference(0)) {
                    return false;
                }
                int reference = stack[--sp];
                if (!hasValues(1)) {
                    return false;
                }
                int value = stack[--sp];
                return push(reference) && push(value);
            }
            case PUSH_I8 -> {
                cost++;
                return push(graph.literal(JSNumber.of(code.getInstructions()[operand])));
            }
            case PUSH_I32 -> {
                return push(graph.literal(JSNumber.of(code.readI32(operand))));
            }
            case PUSH_CONST -> {
                JSValue constant = code.getConstants()[code.readI32(operand)];
                return (constant instanceof JSNumber || constant instanceof JSString) && push(graph.literal(constant));
            }
            case UNDEFINED -> {
                return push(graph.literal(JSUndefined.INSTANCE));
            }
            case NULL -> {
                return push(graph.literal(JSNull.INSTANCE));
            }
            case PUSH_FALSE, PUSH_TRUE -> {
                return push(graph.literal(JSBoolean.valueOf(op == Opcode.PUSH_TRUE)));
            }
            case ADD -> {
                return add(operand - 1);
            }
            case SUB -> {
                return arithmetic(ValueLoop.SUB);
            }
            case MUL -> {
                return arithmetic(ValueLoop.MUL);
            }
            case DIV, MOD -> {
                cost++;
                return arithmetic(op == Opcode.DIV ? ValueLoop.DIV : ValueLoop.MOD);
            }
            case AND -> {
                return arithmetic(ValueLoop.AND);
            }
            case OR -> {
                return arithmetic(ValueLoop.OR);
            }
            case XOR -> {
                return arithmetic(ValueLoop.XOR);
            }
            case SHL -> {
                return arithmetic(ValueLoop.SHL);
            }
            case SAR -> {
                return arithmetic(ValueLoop.SAR);
            }
            case NEG -> {
                cost++;
                return push(graph.literal(JSNumber.of(-1))) && arithmetic(ValueLoop.MUL);
            }
            case INC_LOC, DEC_LOC -> {
                int local = code.readU8(operand);
                if (graph.isHeaderLocal(local) || !isReadable(local)) {
                    return false;
                }
                push(bindings[local] == local ? input(local) : bindings[local]);
                push(graph.literal(JSNumber.of(op == Opcode.INC_LOC ? 1 : -1)));
                reserveStack();
                if (!arithmetic(ValueLoop.ADD)) {
                    return false;
                }
                bindings[local] = stack[--sp];
                return true;
            }
            case POST_INC, POST_DEC -> {
                // Stack: value -> number number+1. The first is what the expression evaluates to.
                if (!hasValues(1)) {
                    return false;
                }
                int number = number(stack[sp - 1]);
                if (number == UNASSIGNED) {
                    return false;
                }
                cost += op == Opcode.POST_DEC ? 1 : 0;
                stack[sp - 1] = number;
                push(number);
                return push(graph.literal(JSNumber.of(op == Opcode.POST_INC ? 1 : -1))) && arithmetic(ValueLoop.ADD);
            }
            case INC, DEC -> {
                return push(graph.literal(JSNumber.of(op == Opcode.INC ? 1 : -1))) && arithmetic(ValueLoop.ADD);
            }
            case LT, LTE, GT, GTE -> {
                if (!hasValues(2)) {
                    return false;
                }
                int right = number(stack[--sp]);
                int left = number(stack[--sp]);
                int test = op == Opcode.LT || op == Opcode.GT ? BranchingValueLoop.LESS : BranchingValueLoop.LESS_EQUAL;
                return op == Opcode.LT || op == Opcode.LTE
                        ? compare(test, left, right, true)
                        : compare(test, right, left, true);
            }
            case STRICT_EQ, STRICT_NEQ -> {
                if (!hasValues(2)) {
                    return false;
                }
                int right = stack[--sp];
                int left = stack[--sp];
                return compare(BranchingValueLoop.SAME, left, right, op == Opcode.STRICT_EQ);
            }
            case EQ, NEQ -> {
                cost++;
                return hasValues(2) && decodeLooseEquality(op == Opcode.EQ);
            }
            case IS_UNDEFINED -> {
                if (!hasValues(1)) {
                    return false;
                }
                cost++;
                return compare(BranchingValueLoop.SAME, stack[--sp], graph.literal(JSUndefined.INSTANCE), true);
            }
            case IS_UNDEFINED_OR_NULL -> {
                if (!hasValues(1)) {
                    return false;
                }
                cost++;
                int value = stack[--sp];
                return compare(BranchingValueLoop.NULLISH, value, value, true);
            }
            case TYPEOF -> {
                if (!hasValues(1)) {
                    return false;
                }
                cost++;
                emit(BranchingValueLoop.TYPEOF, stack[--sp], UNASSIGNED, ValueLoopGraph.Kind.STRING);
                return true;
            }
            case LNOT -> {
                if (sp == 0) {
                    return false;
                }
                int value = stack[--sp];
                if (value >= 0) {
                    return compare(BranchingValueLoop.TRUTHY, value, value, false);
                }
                return deferred.get(~value) instanceof Condition condition
                        && compare(condition.test, condition.left, condition.right, !condition.expected);
            }
            case IF_FALSE, IF_TRUE -> {
                return branch(op == Opcode.IF_TRUE, pc + code.readI32(operand));
            }
            case GOTO -> {
                jump(pc + code.readI32(operand));
                return true;
            }
            case CATCH -> {
                cost++;
                return defer(Marker.HANDLER);
            }
            case NIP_CATCH -> {
                // Stack: handler value... result -> result.
                if (!hasValues(1)) {
                    return false;
                }
                cost++;
                int result = stack[--sp];
                while (sp > 0 && stack[sp - 1] >= 0) {
                    sp--;
                }
                if (sp == 0 || deferred.get(~stack[sp - 1]) != Marker.HANDLER) {
                    return false;
                }
                stack[sp - 1] = result;
                return true;
            }
            case GOSUB -> {
                // Two handlers enter and leave the subroutine that a finally block is.
                cost += 2;
                defer(Marker.RETURN);
                reserveStack();
                int address = pc;
                if (decodeFinally(pc + code.readI32(operand)) < 0) {
                    return false;
                }
                pc = address;
                return !reachable || sp > 0 && stack[sp - 1] < 0 && deferred.get(~stack[--sp]) == Marker.RETURN;
            }
            case GET_FIELD -> {
                if (!hasValues(1)) {
                    return false;
                }
                int atom = code.readI32(operand);
                int receiver = stack[--sp];
                if ("length".equals(code.getAtom(atom))) {
                    cost++;
                    emit(ValueLoop.LENGTH, receiver, UNASSIGNED, ValueLoopGraph.Kind.ANY);
                    return true;
                }
                ValueLoopGraph.Operation read = emit(ValueLoop.FIELD, receiver, UNASSIGNED, ValueLoopGraph.Kind.ANY);
                read.atom = atom;
                return !namesAssignedGlobal(atom) || excludeGlobalObject(read, atom);
            }
            case GET_FIELD2 -> {
                // SWAP leaves the method below its receiver. Look it up at the call. No step can change it before then.
                if (!hasValues(1) || pc >= end || code.readOpcode(pc++) != OpcodeCodes.SWAP
                        || namesAssignedGlobal(code.readI32(operand))) {
                    return false;
                }
                int receiver = stack[--sp];
                return defer(new Method(receiver, code.readI32(operand))) && push(receiver);
            }
            case GET_ARRAY_EL -> {
                if (!hasValues(2)) {
                    return false;
                }
                cost++;
                int key = stack[--sp];
                int receiver = stack[--sp];
                boolean indexed = graph.get(key).unboxed;
                ValueLoopGraph.Operation read = emit(indexed ? ValueLoop.ELEMENT : ValueLoop.COMPUTED, receiver, key,
                        ValueLoopGraph.Kind.ANY);
                return indexed || !assignsGlobal || excludeGlobalObject(read, UNASSIGNED);
            }
            case TO_PROPKEY -> {
                // A template literal converts a value before it concatenates it, which only matters for an object.
                cost++;
                return hasValues(1) && isConcatenated();
            }
            case CALL, CALL_METHOD -> {
                return decodeCall(code.readU16(operand));
            }
            case ARRAY_FROM -> {
                int count = code.readU16(operand);
                cost++;
                if (!hasValues(count)) {
                    return false;
                }
                sp -= count;
                return defer(new Literal(Arrays.copyOfRange(stack, sp, sp + count)));
            }
            case FOR_OF_START -> {
                return startPattern();
            }
            case FOR_OF_NEXT -> {
                return operand - 1 == body && values != null ? takeNext() : takeItem(code.readU8(operand));
            }
            case ITERATOR_CLOSE -> {
                if (values != null && !hasPattern()) {
                    // The loop closes its own iterator before a return, or before it goes on with an outer loop.
                    leave(true);
                    return true;
                }
                // Stack: iterator next close -> empty. An array iterator has no method to call here. A pattern without
                // a step has not found out whether its source is an array.
                sp -= NumericLoop.Iteration.RECORD_SIZE;
                return isPattern(sp) && deferred.get(~stack[sp]) instanceof Pattern pattern
                        && (pattern.literal != null || pattern.index > 0);
            }
            case DUP -> {
                return sp > 0 && isCopyable(stack[sp - 1]) && push(stack[sp - 1]);
            }
            case DROP -> {
                return sp > 0 && (isCopyable(stack[sp - 1]) || deferred.get(~stack[sp - 1]) == Marker.DONE)
                        && --sp >= 0;
            }
            default -> {
                return false;
            }
        }
    }

    /** Stack: left right -> condition. Values of different types convert, except that null equals undefined. */
    private boolean decodeLooseEquality(boolean expected) {
        int right = stack[--sp];
        int left = stack[--sp];
        if (isNullish(right)) {
            return compare(BranchingValueLoop.UNDETECTABLE, left, left, expected);
        }
        if (isNullish(left)) {
            return compare(BranchingValueLoop.UNDETECTABLE, right, right, expected);
        }
        return (graph.get(left).unboxed || graph.get(right).unboxed)
                && compare(BranchingValueLoop.EQUAL, number(left), number(right), expected);
    }

    /** Decode until every path has reached an instruction or left the plan. */
    private void decodeUntil(int stop) {
        while (true) {
            ValueLoopGraph.Merge merge = merges.get(pc);
            if (merge != null) {
                if (reachable) {
                    jump(pc);
                }
                merges.remove(pc);
                enter(merge);
                continue;
            }
            if (!reachable) {
                Integer next = merges.higherKey(pc);
                if (next == null || next > stop) {
                    return;
                }
                pc = next;
                continue;
            }
            if (pc == stop) {
                return;
            }
            int operand = pc + 1;
            Opcode op = Opcode.decode(code.getInstructions()[pc]);
            pc += op.getSize();
            if (pc > end || !decodeInstruction(op, operand)) {
                leave(false);
            }
            reserveStack();
        }
    }

    private boolean defer(Object item) {
        deferred.add(item);
        return push(~(deferred.size() - 1));
    }

    /**
     * Record that a path leads from here to an instruction. Follow it as far as the outcome is certain, so a chain of
     * conditions needs no merge where one path only passes through a test that it has already settled.
     *
     * @param conditional
     *            whether the path depends on a test
     * @param known
     *            a stack slot whose truth the path knows, although not its value
     * @param truth
     *            whether that slot is true
     */
    private ValueLoopGraph.Edge edge(int target, boolean conditional, int known, boolean truth) {
        int depth = sp;
        for (int hops = 0; target >= 0 && target < end; hops++) {
            if (target == body && !counted) {
                // An iteration ends where the next one begins with the loop test.
                target = end;
                break;
            }
            Opcode op = Opcode.decode(code.getInstructions()[target]);
            int next = target + op.getSize();
            if (hops == MAX_HOPS || next > end) {
                break;
            }
            if (op == Opcode.GOTO) {
                target = next + code.readI32(target + 1);
                continue;
            }
            if (depth == 0 || stack[depth - 1] < 0) {
                break;
            }
            if (op == Opcode.DROP) {
                depth--;
                target = next;
                continue;
            }
            JSValue literal = graph.get(stack[depth - 1]).literal;
            if (op != Opcode.IF_FALSE && op != Opcode.IF_TRUE || literal == null && stack[depth - 1] != known) {
                break;
            }
            boolean value = literal == null ? truth : Interpreter.truthy(literal);
            depth--;
            target = value == (op == Opcode.IF_TRUE) ? next + code.readI32(target + 1) : next;
        }
        ValueLoopGraph.Merge merge = null;
        if (target == end) {
            merge = depth == 0 ? graph.end() : null;
        } else if (target >= pc && target < end) {
            merge = merges.computeIfAbsent(target, key -> graph.merge());
        }
        ValueLoopGraph.Edge edge = new ValueLoopGraph.Edge(merge, target > end || target < body, conditional,
                Arrays.copyOf(stack, depth), bindings.clone(), block, cost);
        if (merge != null) {
            merge.edges.add(edge);
        }
        return edge;
    }

    /** Push the result of a new operation. */
    private ValueLoopGraph.Operation emit(int op, int left, int right, ValueLoopGraph.Kind kind) {
        int output = graph.add(new ValueLoopGraph.Register(kind, null, block));
        push(output);
        return graph.add(new ValueLoopGraph.Operation(op, left, right, output, block, cost));
    }

    private ValueLoopGraph.Operation emitCall(int receiver, ValueLoopGraph.Kind kind, int... arguments) {
        ValueLoopGraph.Operation call = emit(ValueLoop.CALL, receiver, UNASSIGNED, kind);
        call.arguments = arguments;
        call.site = callCount++;
        return call;
    }

    /** Continue with what the paths to an instruction have in common, and a register for each value that differs. */
    private void enter(ValueLoopGraph.Merge merge) {
        ValueLoopGraph.Edge first = merge.edges.get(0);
        block = merge.edges.size() > 1 || first.conditional ? ++blockCount : first.block;
        certain = certainEntry && merges.isEmpty() && graph.end().edges.isEmpty();
        guards.clear();
        sp = first.stack.length;
        System.arraycopy(first.stack, 0, stack, 0, sp);
        bindings = first.bindings.clone();
        cost = first.cost;
        for (ValueLoopGraph.Edge edge : merge.edges) {
            cost = Math.max(cost, edge.cost);
            merge.exit |= edge.stack.length != sp;
        }
        if (merge.edges.size() > 1 && !merge.exit) {
            joinStack(merge);
            joinBindings(merge);
        }
        reachable = !merge.exit;
        if (reachable) {
            ValueLoopGraph.Operation label = new ValueLoopGraph.Operation(ValueLoopGraph.Operation.LABEL, UNASSIGNED,
                    UNASSIGNED, UNASSIGNED, block, cost);
            label.merge = merge;
            graph.add(label);
        }
        graph.beginBlock();
    }

    /**
     * Send the iterations that read a property of the global object to the interpreter, because the plan holds the
     * current value of an assigned global in a register.
     *
     * @param atom
     *            the name of the property, or -1 for a read that only finds own properties
     */
    private boolean excludeGlobalObject(ValueLoopGraph.Operation read, int atom) {
        if (graph.isDoubtful(ValueLoop.Source.GLOBAL_OBJECT, atom)) {
            return false;
        }
        read.excluded = graph.input(ValueLoop.Source.GLOBAL_OBJECT, atom, UNASSIGNED, true);
        return true;
    }

    /**
     * Give each capture and global that the body assigns a register of its own before the first path splits. One that
     * has rejected an assignment gets none, and the plan leaves the paths that assign it to the interpreter.
     */
    private void findAssignments(ValueLoop.Doubts doubts) {
        for (int target = pc; target < end;) {
            Opcode op = Opcode.decode(code.getInstructions()[target]);
            ValueLoop.Variable variable = switch (op) {
                case PUT_VAR_REF, PUT_VAR_REF_CHECK, SET_VAR_REF ->
                    new ValueLoop.Variable(ValueLoop.Source.CAPTURE, code.readU16(target + 1));
                case MAKE_VAR_REF, PUT_VAR -> new ValueLoop.Variable(ValueLoop.Source.GLOBAL, code.readI32(target + 1));
                default -> null;
            };
            if (variable != null && !homes.contains(variable) && !doubts.isRejecting(variable)) {
                homes.add(variable);
                assignsGlobal |= variable.source() == ValueLoop.Source.GLOBAL;
            }
            target += op.getSize();
        }
    }

    /** The end of the finally block that starts at an instruction, past the ones nested in it. */
    private int findReturn(int start) {
        BitSet nested = new BitSet();
        int depth = 0;
        for (int target = start; target > 0 && target < end;) {
            depth += nested.get(target) ? 1 : 0;
            Opcode op = Opcode.decode(code.getInstructions()[target]);
            int next = target + op.getSize();
            if (op == Opcode.RET && depth-- == 0) {
                return target;
            }
            if (op == Opcode.GOSUB && next + code.readI32(target + 1) > target) {
                nested.set(next + code.readI32(target + 1));
            }
            target = next;
        }
        return -1;
    }

    /** Whether the stack holds the record of an array pattern. */
    private boolean hasPattern() {
        for (int slot = 0; slot <= sp - NumericLoop.Iteration.RECORD_SIZE; slot++) {
            if (isPattern(slot)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the top of the stack holds registers. A condition or an array literal becomes one where something needs
     * its value.
     */
    private boolean hasValues(int count) {
        if (sp < count) {
            return false;
        }
        for (int i = sp - count; i < sp; i++) {
            materialize(i);
            if (stack[i] < 0 && !createArray(i)) {
                return false;
            }
        }
        return true;
    }

    /** The register that belongs to a variable, or -1 for a capture or a global that the body only reads. */
    private int home(ValueLoop.Source source, int index) {
        for (int i = locals; i < homes.size(); i++) {
            if (homes.get(i).source() == source && homes.get(i).index() == index) {
                return i;
            }
        }
        return UNASSIGNED;
    }

    /** The register of a local as the iteration finds it. */
    private int input(int local) {
        return input(ValueLoop.Source.LOCAL, local, local);
    }

    /** The register of a value from outside of the body. A doubtful one need only exist on the paths that read it. */
    private int input(ValueLoop.Source source, int index, int local) {
        boolean required = certain || !graph.isDoubtful(source, index);
        int register = graph.input(source, index, local, required);
        if (!required && guards.stream().noneMatch(guard -> guard.source == register && guard.output == register)) {
            graph.add(new ValueLoopGraph.Operation(BranchingValueLoop.REQUIRE, register, UNASSIGNED, UNASSIGNED, block,
                    cost));
            guards.add(new Guard(register, register));
        }
        return register;
    }

    /** Whether the next instructions concatenate the top of the stack with a string. */
    private boolean isConcatenated() {
        int next = pc;
        boolean text = sp > 1 && isText(stack[sp - 2]);
        if (next < end && code.readOpcode(next) == OpcodeCodes.PUSH_CONST) {
            text = code.getConstants()[code.readI32(next + 1)] instanceof JSString;
            next += OpcodeCodes.SIZE_I32;
        }
        return text && next < end && code.readOpcode(next) == OpcodeCodes.ADD;
    }

    /** Whether a stack slot holds something that can be there twice, or not at all. */
    private boolean isCopyable(int slot) {
        return slot >= 0 || deferred.get(~slot) instanceof Condition || deferred.get(~slot) instanceof Literal;
    }

    private boolean isNullish(int register) {
        JSValue literal = graph.get(register).literal;
        return literal == JSUndefined.INSTANCE || literal == JSNull.INSTANCE;
    }

    /** Whether the record of an array pattern starts at a stack slot. */
    private boolean isPattern(int slot) {
        return slot >= 0 && stack[slot] < 0 && deferred.get(~stack[slot]) instanceof Pattern && stack[slot + 1] < 0
                && deferred.get(~stack[slot + 1]) == Marker.RECORD && stack[slot + 2] < 0
                && deferred.get(~stack[slot + 2]) == Marker.RECORD;
    }

    /** Whether a local has a value here. A slot that belongs to an inner scope has none outside of it. */
    private boolean isReadable(int local) {
        return local < locals && bindings[local] != UNASSIGNED && !(fresh.get(local) && bindings[local] == local);
    }

    /** Whether a slot below the top of the stack holds the reference of a global. */
    private boolean isReference(int depth) {
        return sp > depth && stack[sp - 1 - depth] < 0 && deferred.get(~stack[sp - 1 - depth]) instanceof Reference;
    }

    /** Whether a stack slot holds a string on every path to this point. */
    private boolean isText(int slot) {
        return slot >= 0 && graph.get(slot).kind == ValueLoopGraph.Kind.STRING;
    }

    /** The register for a value that arrives by several paths, each with a register of its own. */
    private int join(ValueLoopGraph.Merge merge, int home, int[] sources) {
        boolean unboxed = true;
        boolean numeric = true;
        boolean other = true;
        boolean text = true;
        for (int source : sources) {
            ValueLoopGraph.Register register = graph.get(source);
            unboxed &= register.unboxed;
            numeric &= register.isNumeric();
            other &= register.isNeverNumber();
            text &= register.kind == ValueLoopGraph.Kind.STRING;
        }
        ValueLoopGraph.Kind kind = unboxed
                ? ValueLoopGraph.Kind.NUMBER
                : numeric
                        ? ValueLoopGraph.Kind.EXPECTED
                        : text
                                ? ValueLoopGraph.Kind.STRING
                                : other ? ValueLoopGraph.Kind.OTHER : ValueLoopGraph.Kind.ANY;
        int register = graph.add(new ValueLoopGraph.Register(kind, null, UNASSIGNED));
        merge.phis.add(new ValueLoopGraph.Phi(register, home, sources));
        return register;
    }

    private void joinBindings(ValueLoopGraph.Merge merge) {
        for (int home = 0; home < bindings.length; home++) {
            int[] sources = sources(merge, false, home);
            if (sources != null) {
                // A path that has not entered the scope of a binding leaves it with the slot's old value.
                boolean outside = contains(sources, UNASSIGNED) || fresh.get(home) && contains(sources, home);
                bindings[home] = outside ? UNASSIGNED : join(merge, home, sources);
            }
        }
    }

    private void joinStack(ValueLoopGraph.Merge merge) {
        for (int slot = 0; slot < sp; slot++) {
            int[] sources = sources(merge, true, slot);
            if (sources == null) {
                continue;
            }
            for (int source : sources) {
                if (source < 0) {
                    // Paths that hold different handlers, methods or array literals have no common state.
                    merge.exit = true;
                    return;
                }
            }
            stack[slot] = join(merge, UNASSIGNED, sources);
        }
    }

    private void jump(int target) {
        for (int i = 0; i < sp; i++) {
            materialize(i);
        }
        ValueLoopGraph.Operation jump = new ValueLoopGraph.Operation(BranchingValueLoop.JUMP, UNASSIGNED, UNASSIGNED,
                UNASSIGNED, block, cost);
        jump.edge = edge(target, false, UNASSIGNED, false);
        graph.add(jump);
        reachable = false;
    }

    /**
     * End this path at an instruction the plan does not cover.
     *
     * @param ends
     *            whether the path leaves the loop there
     */
    private void leave(boolean ends) {
        graph.discardBlock();
        ValueLoopGraph.Operation exit = new ValueLoopGraph.Operation(BranchingValueLoop.JUMP, UNASSIGNED, UNASSIGNED,
                UNASSIGNED, block, cost);
        exit.edge = new ValueLoopGraph.Edge(null, ends, false, new int[0], bindings, block, cost);
        graph.add(exit);
        reachable = false;
    }

    private void materialize(int slot) {
        if (stack[slot] < 0 && deferred.get(~stack[slot]) instanceof Condition condition) {
            int output = store(condition, ValueLoopGraph.Kind.OTHER);
            int pending = stack[slot];
            for (int i = 0; i < sp; i++) {
                stack[i] = stack[i] == pending ? output : stack[i];
            }
        }
    }

    /** Whether a property with this name can be a global that the body assigns, as in {@code globalThis.x}. */
    private boolean namesAssignedGlobal(int atom) {
        if (!assignsGlobal) {
            return false;
        }
        String name = code.getAtom(atom);
        for (ValueLoop.Variable variable : homes.subList(locals, homes.size())) {
            if (variable.source() == ValueLoop.Source.GLOBAL && name.equals(code.getAtom(variable.index()))) {
                return true;
            }
        }
        return false;
    }

    /**
     * The register that holds the number an operand stands for. A guard belongs where every path that runs it needs the
     * number, so a value from an earlier run of instructions gets a guard of its own here.
     *
     * @return the register, or -1 for a value that needs a conversion, such as 'a' or undefined
     */
    private int number(int operand) {
        ValueLoopGraph.Register register = graph.get(operand);
        if (register.isNumberAt(block)) {
            graph.requireNumber(register);
            return operand;
        }
        if (register.isNeverNumber()) {
            return UNASSIGNED;
        }
        for (Guard guard : guards) {
            if (guard.source == operand && guard.output != operand) {
                return guard.output;
            }
        }
        int output = graph.add(new ValueLoopGraph.Register(ValueLoopGraph.Kind.NUMBER, null, block));
        graph.add(new ValueLoopGraph.Operation(BranchingValueLoop.UNBOX, operand, UNASSIGNED, output, block, cost));
        guards.add(new Guard(operand, output));
        return output;
    }

    /** The number an operand of arithmetic stands for. A condition counts as zero or one, by way of a handler. */
    private int operand(int slot) {
        if (slot >= 0) {
            return number(slot);
        }
        if (!(deferred.get(~slot) instanceof Condition condition)) {
            return UNASSIGNED;
        }
        cost++;
        return store(condition, ValueLoopGraph.Kind.NUMBER);
    }

    private boolean push(int slot) {
        stack[sp++] = slot;
        return true;
    }

    /** The register that holds a capture or a global at this point. */
    private int read(ValueLoop.Source source, int index) {
        int home = home(source, index);
        return home == UNASSIGNED || bindings[home] == home ? input(source, index, home) : bindings[home];
    }

    /** Note the depth of the operand stack, where the reference of a global takes two slots. */
    private void reserveStack() {
        int depth = sp;
        for (int i = 0; i < sp; i++) {
            depth += stack[i] < 0 && deferred.get(~stack[i]) instanceof Reference ? 1 : 0;
        }
        space = Math.max(space, depth);
    }

    /**
     * Stack: array -> iterator next close. Nothing can tell that there is no iterator as long as iterating an array
     * runs no script, which a batch checks once.
     */
    private boolean startPattern() {
        cost++;
        if (sp == 0) {
            return false;
        }
        int source = stack[--sp];
        Literal literal = null;
        if (source < 0) {
            if (!(deferred.get(~source) instanceof Literal pending)) {
                return false;
            }
            literal = pending;
        }
        graph.input(ValueLoop.Source.ARRAY_ITERATION, 0, UNASSIGNED, true);
        return defer(new Pattern(source, literal, 0)) && defer(Marker.RECORD) && defer(Marker.RECORD);
    }

    /** Compute a condition as a value: a boolean, or the number it converts to. */
    private int store(Condition condition, ValueLoopGraph.Kind kind) {
        int output = graph.add(new ValueLoopGraph.Register(kind, null, block));
        ValueLoopGraph.Operation test = graph.add(new ValueLoopGraph.Operation(BranchingValueLoop.TEST, condition.left,
                condition.right, output, block, cost));
        test.site = condition.test;
        test.expected = condition.expected;
        test.unboxed = kind == ValueLoopGraph.Kind.NUMBER;
        return output;
    }

    /** Stack: iterator next close [operands] -> iterator next close [operands] value done, for an array pattern. */
    private boolean takeItem(int depth) {
        int slot = sp - depth - NumericLoop.Iteration.RECORD_SIZE;
        if (!isPattern(slot)) {
            return false;
        }
        Pattern pattern = (Pattern) deferred.get(~stack[slot]);
        int index = pattern.index;
        defer(new Pattern(pattern.source, pattern.literal, index + 1));
        stack[slot] = stack[--sp];
        if (pattern.literal != null) {
            int[] elements = pattern.literal.elements;
            push(index < elements.length ? elements[index] : graph.literal(JSUndefined.INSTANCE));
        } else {
            emitCall(pattern.source, ValueLoopGraph.Kind.ANY,
                    graph.literal(JSNumber.of(index))).intrinsic = ArrayOperation.ITEM;
        }
        return defer(Marker.DONE);
    }

    /** Stack: empty -> value done, above the iterator of the loop. An iteration only starts when there is a value. */
    private boolean takeNext() {
        cost++;
        emit(GeneralValueLoop.NEXT, UNASSIGNED, UNASSIGNED, ValueLoopGraph.Kind.ANY);
        if (values == Values.PAIRS) {
            emit(GeneralValueLoop.NEXT_SECOND, UNASSIGNED, UNASSIGNED, ValueLoopGraph.Kind.ANY);
            sp -= 2;
            defer(new Literal(new int[]{stack[sp], stack[sp + 1]}));
        }
        return push(graph.literal(JSBoolean.FALSE));
    }

    private static boolean contains(int[] sources, int register) {
        for (int source : sources) {
            if (source == register) {
                return true;
            }
        }
        return false;
    }

    /**
     * Decode a counted loop that no numeric plan covers, and decode it again each time another variable has proved
     * doubtful.
     *
     * @param end
     *            where the loop step begins
     * @param doubts
     *            the variables that have stopped an earlier plan. A path that reads one loads it for itself.
     * @return null when no iteration could complete
     */
    static ValueLoop decode(Bytecode code, NumericLoopDecoder.Header loop, int end, FunctionCaches caches,
            ValueLoop.Doubts doubts) {
        return new ValueLoopDecoder(code, loop, null, loop.body(), end, caches, doubts).decode();
    }

    /**
     * Decode a loop with a test or a step of another form. Both become steps of the plan.
     *
     * @param header
     *            where an iteration begins
     * @param end
     *            the last jump back to the header
     * @return null when no iteration could complete
     */
    static GeneralValueLoop decodeGeneral(Bytecode code, int header, int end, FunctionCaches caches,
            ValueLoop.Doubts doubts) {
        return (GeneralValueLoop) new ValueLoopDecoder(code, null, null, header, end, caches, doubts).decode();
    }

    /**
     * Decode a {@code for...of} loop over a built-in collection.
     *
     * @param header
     *            the step of the iterator
     * @param end
     *            the last jump back to the header
     * @param pairs
     *            whether the iterator gives entries
     * @return null when no iteration could complete
     */
    static GeneralValueLoop decodeIteration(Bytecode code, int header, int end, FunctionCaches caches,
            ValueLoop.Doubts doubts, boolean pairs) {
        return (GeneralValueLoop) new ValueLoopDecoder(code, null, pairs ? Values.PAIRS : Values.SINGLE, header, end,
                caches, doubts).decode();
    }

    /** What each path leaves in a stack slot or a local, or null when all of them agree. */
    private static int[] sources(ValueLoopGraph.Merge merge, boolean onStack, int index) {
        int[] sources = new int[merge.edges.size()];
        boolean same = true;
        for (int i = 0; i < sources.length; i++) {
            ValueLoopGraph.Edge edge = merge.edges.get(i);
            sources[i] = onStack ? edge.stack[index] : edge.bindings[index];
            same &= sources[i] == sources[0];
        }
        return same ? null : sources;
    }

    /** A test whose result nothing has asked for as a value. Its registers never change, so it can wait. */
    private record Condition(int test, int left, int right, boolean expected) {
    }

    /** A guard that later instructions of the same path can share, and the register that has passed it. */
    private record Guard(int source, int output) {
    }

    /** An array literal, or an entry, whose elements are in registers. The array itself does not exist yet. */
    private record Literal(int[] elements) {
    }

    private enum Marker {
        /** Whether a pattern has run out of values, which it only drops. */
        DONE,
        HANDLER,
        /** The rest of the iterator record of a pattern. */
        RECORD,
        RETURN
    }

    /** A method load, which the matching call completes. */
    private record Method(int receiver, int atom) {
    }

    /**
     * What an array pattern takes apart.
     *
     * @param source
     *            the register that holds the array
     * @param literal
     *            the literal in place of an array, or null
     * @param index
     *            the element that the next step reads
     */
    private record Pattern(int source, Literal literal, int index) {
    }

    /** The target of an assignment to a global. */
    private record Reference(int atom) {
    }

    /** What an iterator gives. */
    private enum Values {
        /** An array of two for each entry. */
        PAIRS,
        SINGLE
    }

}
