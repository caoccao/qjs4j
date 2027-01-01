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

package com.caoccao.qjs4j.vm.loop;

import com.caoccao.qjs4j.core.JSNativeCallback;
import com.caoccao.qjs4j.core.JSNumber;
import com.caoccao.qjs4j.core.JSPropertyKey;
import com.caoccao.qjs4j.core.JSString;
import com.caoccao.qjs4j.core.JSUndefined;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.function.NumberStore;
import com.caoccao.qjs4j.core.property.JSPropertyCache;
import com.caoccao.qjs4j.vm.Interpreter;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.function.FunctionCaches;
import com.caoccao.qjs4j.vm.numeric.NumericLoopDecoder;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntConsumer;

/**
 * The data flow of one iteration, from which {@link #link} makes the steps of a {@link ValueLoop}. The first registers
 * are the variables as the iteration finds them: the locals, then the captures and globals that the body assigns. Every
 * other register is written once on each path, so a failed iteration never loses the value it started from.
 * <p>
 * Jumps only go forward. Where paths meet, a register of the {@link Merge} stands for the values that differ between
 * them, and each path moves its own value there. The end of the body is a merge as well. Its registers are the
 * variables, so the moves into it commit the iteration.
 * <p>
 * What reads a register decides whether it keeps an unboxed number, a reference or both.
 * <p>
 * A store into an object is an operation that only checks whether the store will take place. Each path into the end
 * makes its stores right after its last guard. Until then it replaces no variable that one of them reads.
 * <p>
 * A loop inside of the body has a merge at its header, into which the jumps back lead as well; see {@link InnerLoop}.
 */
final class ValueLoopGraph {
    private static final int MAX_COST = (VirtualMachine.INTERRUPT_CHECK_INTERVAL - 1)
            / Interpreter.BACKWARD_JUMPS_PER_POLL;
    static final int UNASSIGNED = -1;

    /** What the steps that create an object need. */
    private final ArrayList<Creation> creations = new ArrayList<>();
    /** Variables that have stopped a plan of this loop before. */
    private final ValueLoop.Doubts doubts;
    private final Merge end = new Merge();
    /** Whether the plan is a {@link GeneralValueLoop}. */
    private final boolean general;
    /** The variable that each of the first registers holds. */
    private final List<ValueLoop.Variable> homes;
    /** The loops inside of the body, in the order of their headers. */
    private final ArrayList<InnerLoop> innerLoops = new ArrayList<>();
    final ArrayList<ValueLoop.Input> inputs = new ArrayList<>();
    private int inputsBefore;
    /** Whether each iteration takes a value from an iterator. */
    private final boolean iterates;
    /** Whether the stores of a nest do not wait for the end of the iteration. */
    boolean logs;
    /** The test and the step of a counted loop, or null when the operations include both. */
    private final NumericLoopDecoder.Header loop;
    private final ArrayList<Merge> merges = new ArrayList<>();
    /** Registers for which the current block is the first to need a number. */
    private final ArrayList<Register> numbers = new ArrayList<>();
    private final ArrayList<Operation> operations = new ArrayList<>();
    private int operationsBefore;
    private final ArrayList<Register> registers = new ArrayList<>();
    /** Whether an operation has an effect that the end of the iteration has to make, or to confirm. */
    private boolean stores;
    /** The stores of built-in functions that the loop calls. */
    private final ArrayList<JSNativeCallback.Write> writes = new ArrayList<>();

    /**
     * @param others
     *            the variables with a home that do not hold a number now
     */
    ValueLoopGraph(NumericLoopDecoder.Header loop, boolean general, boolean iterates, List<ValueLoop.Variable> homes,
            Set<ValueLoop.Variable> others, ValueLoop.Doubts doubts) {
        this.doubts = doubts;
        this.loop = loop;
        this.general = general;
        this.iterates = iterates;
        this.homes = homes;
        merges.add(end);
        for (int i = 0; i < homes.size(); i++) {
            add(isHeaderLocal(i)
                    ? new Register(Kind.NUMBER, null, 0)
                    : variable(homes.get(i), !others.contains(homes.get(i))));
        }
        if (loop == null) {
            return;
        }
        input(new ValueLoop.Variable(ValueLoop.Source.LOCAL, loop.counter()), loop.counter(), true, null, true);
        input(new ValueLoop.Variable(ValueLoop.Source.LOCAL, loop.limit()), loop.limit(), true, null, true);
        get(loop.counter()).number = true;
        get(loop.limit()).number = true;
    }

    /** The number of a loop inside of the body, which the operation at its header has as its site. */
    int add(InnerLoop loop) {
        merges.add(loop.merge);
        innerLoops.add(loop);
        return innerLoops.size() - 1;
    }

    /** The number of a store by a built-in function, which its operation has as its site. */
    int add(JSNativeCallback.Write write) {
        writes.add(write);
        return writes.size() - 1;
    }

    Operation add(Operation operation) {
        operations.add(operation);
        return operation;
    }

    int add(Register register) {
        registers.add(register);
        return registers.size() - 1;
    }

    /** Start a straight run of operations, which {@link #discardBlock} can drop. */
    void beginBlock() {
        inputsBefore = inputs.size();
        operationsBefore = operations.size();
        numbers.clear();
    }

    /**
     * Let operations write the registers of a merge themselves, which saves the move. A value with no other reader can
     * go straight to a merged register, because nothing reads that one before the paths meet. The operation must belong
     * to the block that the path leaves from. One that ran earlier would also write on the way to another path, after
     * or instead of the value of that path.
     */
    private void coalesce() {
        int[] uses = new int[registers.size()];
        Operation[] writers = new Operation[registers.size()];
        boolean collects = false;
        for (Operation operation : operations) {
            operation.operands(register -> uses[register]++);
            collects |= operation.intrinsic instanceof CollectionStep.Collect;
            if (operation.output != UNASSIGNED) {
                writers[operation.output] = operation;
            }
        }
        for (Merge merge : merges) {
            for (Edge edge : merge.edges) {
                for (Move move : edge.moves) {
                    uses[move.source]++;
                }
            }
        }
        for (InnerLoop loop : innerLoops) {
            for (int register : loop.kept) {
                uses[register]++;
            }
        }
        if (collects) {
            projectCollections(uses);
        }
        for (Merge merge : merges) {
            for (Edge edge : merge.edges) {
                if (merge != end && merge.loop == null) {
                    edge.moves.removeIf(move -> {
                        Operation writer = writers[move.source];
                        if (writer == null || writer.block != edge.block || uses[move.source] != 1 || move.unbox) {
                            return false;
                        }
                        writer.output = move.target;
                        return true;
                    });
                }
            }
        }
        for (int i = 0; i < operations.size(); i++) {
            Operation operation = operations.get(i);
            if (operation.opcode == BranchingValueLoop.JUMP && operation.edge.merge != null
                    && (operation.edge.merge == end || operation.edge.merge.loop != null)) {
                int stored = placeStores(operation.edge, i);
                i += stored < 0 ? 0 : 1;
                while (commitEarly(operation.edge, i, stored)) {
                    // Each store that needs no move can free the variable that another one waits for.
                }
            }
        }
    }

    /**
     * Let an operation in front of an unconditional end write its variable. Nothing after it can fail, so the iteration
     * is certain to complete, and nothing after it reads the value the variable started with.
     *
     * @param stored
     *            where the path makes its stores into objects, or -1 when it does so at its end or has none
     */
    private boolean commitEarly(Edge edge, int jump, int stored) {
        for (Move move : edge.moves) {
            int index = jump - 1;
            boolean free = !move.unbox;
            while (free && index >= 0 && operations.get(index).block == edge.block
                    && operations.get(index).output != move.source) {
                Operation later = operations.get(index--);
                // The interpreter does not need the variables of a loop in an inlined function.
                free = (!later.canFail() || !commits(edge.merge)) && !later.reads(move.target);
            }
            if (!free || index < 0 || operations.get(index).block != edge.block || move.source < homes.size()) {
                continue;
            }
            for (Move other : edge.moves) {
                free &= other == move || other.source != move.target && !other.unbox;
            }
            // What comes before a loop can have readers inside of it.
            free &= edge.merge == end || !isReadElsewhere(move.source, edge);
            if (index < stored || stored < 0) {
                // The stores take place after this operation, whichever of them comes first.
                free &= operations.stream().noneMatch(store -> store.isStore() && store.reads(move.target));
            }
            if (free) {
                int source = move.source;
                operations.get(index).output = move.target;
                for (int i = index + 1; i < jump; i++) {
                    operations.get(i).replace(source, move.target);
                }
                edge.moves.remove(move);
                for (Move other : edge.moves) {
                    if (other.source == source) {
                        other.source = move.target;
                    }
                }
                return true;
            }
        }
        return false;
    }

    /** Whether the paths into a merge put the variables into their own registers and make their stores. */
    private boolean commits(Merge merge) {
        return merge == end || merge != null && merge.loop != null && merge.loop.commits;
    }

    /** Give the merges of the loops inside of the body their registers, now that all ways into them are known. */
    private void connectLoops() {
        for (InnerLoop loop : innerLoops) {
            for (int i = 0; i < loop.parameters.length; i++) {
                int[] sources = new int[loop.merge.edges.size()];
                for (int j = 0; j < sources.length; j++) {
                    sources[j] = loop.merge.edges.get(j).arguments[i];
                }
                loop.merge.phis.add(new Phi(loop.parameters[i], UNASSIGNED, sources));
            }
        }
        while (!innerLoops.isEmpty() && removeParameter()) {
            // Paths that differ only in this register can have the same value now.
        }
    }

    int countRegisters() {
        return registers.size();
    }

    /**
     * Forget the operations of a block that no iteration completes. A value that only such a block needs must not stop
     * the others, like the error constructor of a check that never fails.
     */
    void discardBlock() {
        inputs.subList(inputsBefore, inputs.size()).clear();
        operations.subList(operationsBefore, operations.size()).clear();
        for (Register register : numbers) {
            register.number = false;
        }
    }

    /** Emit the moves of a path. They act at once, so none may read a register that an earlier one has replaced. */
    private void emitMoves(Edge edge, int cost, ArrayList<ValueLoop.Step> steps) {
        for (Move move : edge.moves) {
            if (move.unbox) {
                // The guard comes before any store. A failure must leave the variables as the iteration found them.
                int number = add(new Register(Kind.NUMBER, null, edge.block));
                steps.add(ValueLoop.Step.move(BranchingValueLoop.UNBOX, move.source, number, cost));
                move.number = number;
            } else {
                move.number = move.source;
            }
        }
        if (stores(edge) && !edge.stored) {
            steps.add(ValueLoop.Step.move(GeneralValueLoop.COMMIT, 0, 0, cost));
        }
        ArrayList<Move> pending = new ArrayList<>(edge.moves);
        while (!pending.isEmpty()) {
            Move next = null;
            for (Move move : pending) {
                boolean free = true;
                for (Move other : pending) {
                    free &= other == move || other.source != move.target && other.number != move.target;
                }
                if (free) {
                    next = move;
                    break;
                }
            }
            if (next == null) {
                // Variables trade values. Save the one the first move replaces.
                Move first = pending.get(0);
                Register target = get(first.target);
                int saved = add(new Register(Kind.EXPECTED, null, edge.block));
                emitCopy(first.target, first.target, saved, target.number, target.value, cost, steps);
                for (Move other : pending) {
                    other.source = other.source == first.target ? saved : other.source;
                    other.number = other.number == first.target ? saved : other.number;
                }
                continue;
            }
            pending.remove(next);
            Register target = get(next.target);
            emitCopy(next.number, next.source, next.target, target.number, target.value, cost, steps);
        }
    }

    /** Box the result of arithmetic in a step of its own, and only where something needs the reference. */
    private void emitOperation(Operation operation, BitSet carried, int undefined, ArrayList<ValueLoop.Step> steps) {
        if (operation.opcode == GeneralValueLoop.DISTINCT) {
            steps.add(operation.branch(operation.expected, 0));
            return;
        }
        if (operation.opcode == GeneralValueLoop.COMMIT) {
            steps.add(ValueLoop.Step.move(operation.opcode, 0, 0, operation.cost));
            return;
        }
        if (operation.opcode == LoopNest.HEADER) {
            steps.add(new ValueLoop.Step(operation.opcode, 0, 0, 0, 0, UNASSIGNED, 0, operation.site, false, false,
                    false, false, false, null, null, operation.cost));
            return;
        }
        if (operation.isStore() || operation.opcode == GeneralValueLoop.APPEND) {
            steps.add(emitStore(operation, undefined));
            return;
        }
        Register result = get(operation.result);
        if (operation.opcode == GeneralValueLoop.CREATE) {
            steps.add(new ValueLoop.Step(operation.opcode, operation.left, 0, 0, operation.output, UNASSIGNED, 0,
                    creations.size(), false, operation.unboxed, false, false, true, null, null, operation.cost));
            creations.add(operation.creation.from(operation.arguments));
            return;
        }
        if (operation.takesNext() && !result.number && !result.value) {
            return;
        }
        int right = operation.right;
        int second = undefined;
        int arity = 0;
        boolean stable = false;
        if (operation.opcode == ValueLoop.CALL) {
            arity = operation.arguments.length;
            right = arity > 0 ? operation.arguments[0] : undefined;
            second = arity > 1 ? operation.arguments[1] : undefined;
            // Every number reaches the same method through the realm's prototype.
            stable = operation.intrinsic != null || (operation.callee == UNASSIGNED
                    ? isStable(operation.left, carried) || get(operation.left).unboxed || get(operation.left).uniform
                    : isStable(operation.callee, carried));
        }
        if (operation.excluded != UNASSIGNED && operation.opcode != ValueLoop.ELEMENT) {
            steps.add(ValueLoop.Step.jump(BranchingValueLoop.SAME, operation.left, operation.excluded, false,
                    steps.size() + 2, operation.cost));
            steps.add(ValueLoop.Step.jump(BranchingValueLoop.EXIT, 0, 0, false, 0, operation.cost));
        }
        steps.add(new ValueLoop.Step(operation.opcode, operation.left, right, second, operation.output,
                operation.callee, arity, operation.site, stable, operation.unboxed, operation.expected,
                result.number || result.unboxed, result.value && !result.unboxed,
                operation.atom == UNASSIGNED ? null : operation.caches.getFieldReadCache(operation.atom),
                operation.intrinsic, operation.cost, operation.contract));
        if (result.unboxed && result.value) {
            steps.add(ValueLoop.Step.move(ValueLoop.BOX, operation.output, operation.output, operation.cost));
        }
    }

    private ValueLoop.Step[] emitSteps(BitSet carried, int undefined) {
        ArrayList<ValueLoop.Step> steps = new ArrayList<>();
        ArrayList<Integer> jumps = new ArrayList<>();
        ArrayList<Merge> targets = new ArrayList<>();
        for (int i = 0; i < operations.size(); i++) {
            Operation operation = operations.get(i);
            Edge edge = operation.edge;
            if (operation.opcode == Operation.LABEL) {
                operation.merge.position = steps.size();
            } else if (operation.opcode == BranchingValueLoop.REQUIRE) {
                steps.add(operation.branch(false, 0));
            } else if (edge == null) {
                emitOperation(operation, carried, undefined, steps);
            } else if (operation.opcode == BranchingValueLoop.JUMP) {
                if (edge.exits()) {
                    steps.add(ValueLoop.Step.jump(BranchingValueLoop.EXIT, 0, 0, edge.ends, 0, operation.cost));
                    continue;
                }
                emitMoves(edge, operation.cost, steps);
                if (!isNext(i, edge)) {
                    jumps.add(steps.size());
                    targets.add(edge.merge);
                    steps.add(ValueLoop.Step.jump(BranchingValueLoop.JUMP, 0, 0, false, 0, operation.cost));
                }
            } else if (edge.moves.isEmpty() && !edge.exits() && !stores(edge)) {
                // A branch over a plain jump is the opposite branch to where the jump leads.
                Edge jump = i + 1 < operations.size() && operations.get(i + 1).opcode == BranchingValueLoop.JUMP
                        && isNext(i + 1, edge) ? operations.get(i + 1).edge : null;
                boolean invert = jump != null && jump.moves.isEmpty() && !jump.exits() && !stores(jump);
                jumps.add(steps.size());
                targets.add(invert ? jump.merge : edge.merge);
                steps.add(operation.branch(operation.expected != invert, 0));
                if (invert) {
                    i++;
                }
            } else {
                // The branch skips the work of the path it does not take.
                int branch = steps.size();
                steps.add(null);
                if (edge.exits()) {
                    steps.add(ValueLoop.Step.jump(BranchingValueLoop.EXIT, 0, 0, edge.ends, 0, operation.cost));
                } else {
                    emitMoves(edge, operation.cost, steps);
                    jumps.add(steps.size());
                    targets.add(edge.merge);
                    steps.add(ValueLoop.Step.jump(BranchingValueLoop.JUMP, 0, 0, false, 0, operation.cost));
                }
                steps.set(branch, operation.branch(!operation.expected, steps.size()));
            }
        }
        end.position = steps.size();
        for (int i = 0; i < jumps.size(); i++) {
            int jump = jumps.get(i);
            steps.set(jump, steps.get(jump).to(targets.get(i).position));
        }
        return steps.toArray(ValueLoop.Step[]::new);
    }

    /** The step that checks a store and has the end of the iteration make it, or that makes it at once. */
    private ValueLoop.Step emitStore(Operation store, int undefined) {
        int[] arguments = store.arguments;
        int first = arguments.length > 0 ? arguments[0] : undefined;
        int second = arguments.length > 1 ? arguments[1] : undefined;
        if (store.right != UNASSIGNED) {
            // The index of an element, or the object to link.
            second = first;
            first = store.right;
        }
        JSPropertyCache field = switch (store.opcode) {
            case GeneralValueLoop.PUT_ITEM -> store.caches.getFieldReadCache(store.atom);
            // A private name has no cache.
            case GeneralValueLoop.PUT_VALUE ->
                store.atom == UNASSIGNED ? null : store.caches.getFieldWriteCache(store.atom);
            default -> null;
        };
        return new ValueLoop.Step(store.opcode, store.left, first, second, 0, UNASSIGNED, arguments.length, store.site,
                false, store.unboxed, false, false, false, field, store.intrinsic, store.cost);
    }

    Merge end() {
        return end;
    }

    /** The input that loads a variable, or null. */
    private ValueLoop.Input find(ValueLoop.Variable variable) {
        for (ValueLoop.Input input : inputs) {
            if (input.variable().equals(variable)) {
                return input;
            }
        }
        return null;
    }

    /**
     * The variables that some path replaces, each a merged register of the end. Drop those the body itself declares.
     */
    private BitSet findCarried(BitSet fresh) {
        BitSet carried = new BitSet();
        for (int home = 0; home < homes.size(); home++) {
            if (fresh.get(home)) {
                continue;
            }
            int[] sources = new int[end.edges.size()];
            for (int i = 0; i < sources.length; i++) {
                sources[i] = end.edges.get(i).bindings[home];
                if (sources[i] != home) {
                    carried.set(home);
                }
            }
            if (carried.get(home)) {
                end.phis.add(new Phi(home, home, sources));
            }
        }
        return carried;
    }

    /**
     * Find the merged registers that are numbers by construction, because all paths leave one there. That is only known
     * when all jumps back to the header of a loop are.
     */
    private void findNumbers() {
        if (innerLoops.isEmpty()) {
            return;
        }
        for (Merge merge : merges) {
            for (Phi phi : merge.phis) {
                Register register = get(phi.register);
                register.unboxed |= register.kind == Kind.EXPECTED;
            }
        }
        for (boolean changed = true; changed;) {
            changed = false;
            for (Merge merge : merges) {
                for (Phi phi : merge.phis) {
                    Register register = get(phi.register);
                    if (register.unboxed && !Arrays.stream(phi.sources).allMatch(source -> get(source).unboxed)) {
                        register.unboxed = false;
                        changed = true;
                    }
                }
            }
        }
    }

    Register get(int register) {
        return registers.get(register);
    }

    /**
     * One register for each variable from outside, however often the body reads it. One with a home has that register.
     *
     * @param number
     *            whether to expect a number until the loop has shown otherwise
     */
    int input(ValueLoop.Variable variable, int register, boolean required, ValueLoop.Origin origin, boolean number) {
        for (int i = 0; i < inputs.size(); i++) {
            ValueLoop.Input input = inputs.get(i);
            if (input.variable().equals(variable)) {
                if (required && !input.required()) {
                    inputs.set(i, new ValueLoop.Input(variable, input.register(), false, false, true, false, origin));
                }
                return input.register();
            }
        }
        int target = register != UNASSIGNED ? register : add(variable(variable, number));
        inputs.add(new ValueLoop.Input(variable, target, false, false, required, false, origin));
        return target;
    }

    /** Whether not to count on the types that values have now. */
    boolean isCautious() {
        return doubts.isCautious();
    }

    boolean isDoubtful(ValueLoop.Variable variable) {
        return doubts.isDoubtful(variable);
    }

    boolean isHeaderLocal(int local) {
        return loop != null && (local == loop.counter() || local == loop.limit());
    }

    boolean isInput(int register) {
        for (ValueLoop.Input input : inputs) {
            if (input.register() == register) {
                return true;
            }
        }
        return false;
    }

    /** Whether a path leads to what follows an operation anyway. */
    private boolean isNext(int index, Edge edge) {
        return index + 1 < operations.size() ? operations.get(index + 1).merge == edge.merge : edge.merge == end;
    }

    /** Whether something outside of the block that a path comes from reads a register. */
    private boolean isReadElsewhere(int register, Edge edge) {
        for (Operation operation : operations) {
            if (operation.block != edge.block && operation.reads(register)) {
                return true;
            }
        }
        for (Merge merge : merges) {
            for (Edge other : merge.edges) {
                if (other != edge && other.moves.stream().anyMatch(move -> move.source == register)) {
                    return true;
                }
            }
        }
        return innerLoops.stream().anyMatch(loop -> loop.keeps(register));
    }

    /** Whether a variable has rejected an assignment. */
    boolean isRejecting(ValueLoop.Variable variable) {
        return doubts.isRejecting(variable);
    }

    private boolean isRequired(int register) {
        for (ValueLoop.Input input : inputs) {
            if (input.register() == register) {
                return input.required();
            }
        }
        return false;
    }

    /** Whether a register keeps one value for a whole batch. */
    private boolean isStable(int register, BitSet carried) {
        return get(register).literal != null
                || isInput(register) && !carried.get(register) && (loop == null || register != loop.counter());
    }

    /** Whether a store of the plan can change what an operation reads from an object. */
    private boolean isStored(Operation read) {
        if (!read.readsObject()) {
            return false;
        }
        JSPropertyKey name = read.opcode == ValueLoop.FIELD ? read.caches.getPropertyKey(read.atom) : null;
        for (Operation store : operations) {
            boolean stored = switch (store.opcode) {
                case ValueLoop.CALL -> name == null && store.intrinsic instanceof JSNativeCallback.Change;
                case GeneralValueLoop.PUT_COMPUTED -> true;
                case GeneralValueLoop.PUT_ELEMENT, GeneralValueLoop.PUT_ITEM -> name == null;
                case GeneralValueLoop.PUT_VALUE -> store.atom != UNASSIGNED && (read.opcode == ValueLoop.COMPUTED
                        || name != null && name.equals(store.caches.getPropertyKey(store.atom)));
                default -> false;
            };
            if (stored) {
                return true;
            }
        }
        return false;
    }

    /**
     * Load a variable that a path leaves alone, because another one replaces it. One that belongs to an inlined
     * function need not exist: only the paths that call the function can tell the difference.
     */
    private void keep(int home) {
        ValueLoop.Variable variable = homes.get(home);
        input(variable, home, variable.owner() == null, variable.owner() == null ? null : find(variable).origin(),
                true);
    }

    /**
     * @param assigned
     *            the captures and globals that some path assigns, if only what they hold already
     * @param fresh
     *            the locals that belong to the body
     * @return null when no iteration could complete
     */
    ValueLoop link(BitSet assigned, BitSet fresh, int space, int calls) {
        if (end.edges.isEmpty()) {
            return null;
        }
        connectLoops();
        findNumbers();
        BitSet carried = findCarried(fresh);
        for (ValueLoop.Input input : inputs) {
            int source = input.origin() == null ? UNASSIGNED : input.origin().source();
            if (source != UNASSIGNED) {
                if (carried.get(source)) {
                    // The loop replaces the function that it calls.
                    return null;
                }
                get(source).value = true;
            }
        }
        for (Operation operation : operations) {
            operation.markOperands(this);
        }
        propagateForms();
        // The other readers have settled which registers hold numbers. Tests, keys and stores that work in either form
        // follow them.
        for (Operation operation : operations) {
            operation.settleTest(this);
            operation.settleKey(this);
            operation.settleValues(this);
        }
        propagateForms();
        settleUnread();
        propagateForms();
        for (InnerLoop loop : innerLoops) {
            loop.keepRegisters(this, carried);
        }
        propagateForms();
        for (Merge merge : merges) {
            for (int i = 0; i < merge.edges.size(); i++) {
                merge.edges.get(i).makeMoves(this, merge, i);
            }
        }
        if (innerLoops.stream().anyMatch(InnerLoop::isLeft)) {
            return null;
        }
        boolean completes = false;
        for (Edge edge : end.edges) {
            completes |= !edge.exits();
        }
        if (!completes) {
            return null;
        }
        // A path need not test a value without which the plan does not start.
        operations.removeIf(operation -> operation.opcode == BranchingValueLoop.REQUIRE && isRequired(operation.left));
        stores = operations.stream()
                .anyMatch(operation -> operation.isStore() || operation.contract == JSNativeCallback.Contract.CHANGING
                        || operation.contract == JSNativeCallback.Contract.RECORDING);
        coalesce();
        ArrayList<Operation> invariants = takeInvariants(carried);
        ArrayList<ValueLoop.Output> outputs = new ArrayList<>();
        for (int home = carried.nextSetBit(0); home >= 0; home = carried.nextSetBit(home + 1)) {
            ValueLoop.Variable variable = homes.get(home);
            outputs.add(variable.owner() == null
                    ? ValueLoop.Output.of(variable, home, get(home).number)
                    : new InlinedFunction.Output(variable, home, get(home).number, find(variable).origin()));
        }
        inputs.replaceAll(input -> {
            Register register = get(input.register());
            // A reference shows the paths, and the end of the batch, that the plan could load the value.
            return new ValueLoop.Input(input.variable(), input.register(), register.number,
                    register.value || !input.required() || input.origin() != null, input.required(),
                    assigned.get(input.register()), input.origin());
        });
        int undefined = literal(JSUndefined.INSTANCE);
        ArrayList<ValueLoop.Step> prologue = new ArrayList<>();
        for (Operation operation : invariants) {
            emitOperation(operation, carried, undefined, prologue);
        }
        ValueLoop.Step[] steps = emitSteps(carried, undefined);
        double[] numbers = new double[registers.size()];
        JSValue[] literals = new JSValue[numbers.length];
        for (int i = 0; i < numbers.length; i++) {
            literals[i] = get(i).literal;
            if (literals[i] instanceof JSNumber number) {
                numbers[i] = number.value();
            }
        }
        int cost = 0;
        for (Merge merge : merges) {
            if (merge == end || merge.loop != null) {
                for (Edge edge : merge.edges) {
                    cost = Math.max(cost, edge.cost);
                }
            }
        }
        // A batch never owes more than the counter can hold.
        cost = Math.min(cost, MAX_COST);
        ValueLoop.Input[] loads = inputs.toArray(ValueLoop.Input[]::new);
        ValueLoop.Output[] results = outputs.toArray(ValueLoop.Output[]::new);
        boolean counterValue = loop != null && get(loop.counter()).value;
        if (!innerLoops.isEmpty() || logs) {
            return new LoopNest(space, cost, calls, numbers, literals, loads, prologue.toArray(ValueLoop.Step[]::new),
                    steps, results, iterates, creations.toArray(Creation[]::new),
                    writes.toArray(JSNativeCallback.Write[]::new),
                    innerLoops.stream().map(inner -> inner.toLoop(this, carried, fresh)).toArray(LoopNest.Loop[]::new),
                    logs);
        }
        if (general) {
            return new GeneralValueLoop(loop, space, cost, calls, counterValue, numbers, literals, loads,
                    prologue.toArray(ValueLoop.Step[]::new), steps, results, iterates,
                    creations.toArray(Creation[]::new), writes.toArray(JSNativeCallback.Write[]::new));
        }
        int straight = steps.length;
        while (straight > 0 && ValueLoop.Move.of(steps[straight - 1]) != null) {
            straight--;
        }
        for (int i = 0; i < straight; i++) {
            if (steps[i].opcode() > ValueLoop.XOR || steps[i].callsFunction()) {
                return new BranchingValueLoop(loop, space, cost, calls, counterValue, numbers, literals, loads, steps,
                        results);
            }
        }
        ValueLoop.Move[] moves = Arrays.stream(steps, straight, steps.length).map(ValueLoop.Move::of)
                .toArray(ValueLoop.Move[]::new);
        return new ValueLoop(loop, space, cost, calls, counterValue, numbers, literals, loads,
                Arrays.copyOf(steps, straight), moves, results);
    }

    /** The register of a constant. Equal constants share one, so paths that agree on a value need no merge for it. */
    int literal(JSValue value) {
        for (int i = homes.size(); i < registers.size(); i++) {
            JSValue literal = get(i).literal;
            if (literal == value || literal instanceof JSNumber literalNumber && value instanceof JSNumber valueNumber
                    && Double.doubleToRawLongBits(literalNumber.value()) == Double
                            .doubleToRawLongBits(valueNumber.value())) {
                return i;
            }
        }
        Kind kind = value instanceof JSNumber ? Kind.NUMBER : value instanceof JSString ? Kind.STRING : Kind.OTHER;
        return add(new Register(kind, value, 0));
    }

    Merge merge() {
        Merge merge = new Merge();
        merges.add(merge);
        return merge;
    }

    /**
     * Move the last operations in front of the jump that starts a path.
     *
     * @param first
     *            the first of the operations to move
     */
    void moveBefore(Edge edge, int first) {
        List<Operation> last = operations.subList(first, operations.size());
        ArrayList<Operation> moved = new ArrayList<>(last);
        last.clear();
        int position = 0;
        while (operations.get(position).edge != edge) {
            position++;
        }
        operations.addAll(position, moved);
    }

    /**
     * Have a path into the end make its stores right after the last of them and the last operation that can fail.
     *
     * @return the position of the new operation, or -1 when the path leaves the plan, has a guard at its very end or
     *         has nothing to store
     */
    private int placeStores(Edge edge, int jump) {
        if (!stores(edge) || edge.exits() || edge.moves.stream().anyMatch(move -> move.unbox)) {
            return UNASSIGNED;
        }
        int position = jump;
        while (position > 0) {
            Operation before = operations.get(position - 1);
            if (before.block != edge.block || before.opcode == Operation.LABEL || before.canFail()
                    || before.isStore()) {
                break;
            }
            position--;
        }
        operations.add(position,
                new Operation(GeneralValueLoop.COMMIT, UNASSIGNED, UNASSIGNED, UNASSIGNED, edge.block, edge.cost));
        edge.stored = true;
        return position;
    }

    /**
     * Eliminate a temporary array when all of its uses are reads in the same straight run of operations. The use counts
     * include moves to other paths and values kept to resume the interpreter. Stop at any call or store, even through a
     * different register, since it could change the source after the copy.
     */
    private void projectCollections(int[] uses) {
        for (int i = 0; i < operations.size(); i++) {
            Operation writer = operations.get(i);
            if (!(writer.intrinsic instanceof CollectionStep.Collect collect)) {
                continue;
            }
            int array = writer.output;
            int remaining = uses[array];
            boolean elements = false;
            int end = i + 1;
            while (remaining > 0 && end < operations.size()) {
                Operation read = operations.get(end);
                if (!read.isRepeatable()) {
                    break;
                }
                if (read.left == array && (read.opcode == ValueLoop.LENGTH
                        || read.opcode == ValueLoop.ELEMENT && collect.copiesElements())) {
                    elements |= read.opcode == ValueLoop.ELEMENT;
                    remaining--;
                }
                end++;
            }
            if (remaining != 0) {
                continue;
            }
            writer.intrinsic = new CollectionStep.Projection(collect, elements);
            if (!elements) {
                registers.set(array, new Register(Kind.NUMBER, null, writer.block));
                for (int j = i + 1; j < end; j++) {
                    Operation read = operations.get(j);
                    if (read.left == array) {
                        read.opcode = BranchingValueLoop.MOVE;
                    }
                }
            }
        }
    }

    /**
     * What a path moves into a merged register must have the form its readers want. The source can itself be a merged
     * register or the starting value of a local, so repeat until nothing changes.
     */
    private void propagateForms() {
        for (boolean changed = true; changed;) {
            changed = false;
            for (Merge merge : merges) {
                for (Phi phi : merge.phis) {
                    Register target = get(phi.register);
                    for (int i = 0; i < phi.sources.length; i++) {
                        Register source = get(phi.sources[i]);
                        boolean guarded = source.isNumberAt(merge.edges.get(i).block);
                        if (target.number && guarded && !source.number) {
                            source.number = true;
                            changed = true;
                        }
                        if ((target.value || target.number && !guarded) && !source.value) {
                            source.value = true;
                            changed = true;
                        }
                    }
                }
            }
        }
    }

    /** Do without a register of a merge that always has the same value. Return false when there is none. */
    private boolean removeParameter() {
        for (Merge merge : merges) {
            for (Phi phi : merge.phis) {
                int value = UNASSIGNED;
                boolean same = true;
                for (int source : phi.sources) {
                    same &= source == phi.register || value == UNASSIGNED || source == value;
                    value = source == phi.register ? value : source;
                }
                if (same) {
                    merge.phis.remove(phi);
                    replaceAll(phi.register, value);
                    return true;
                }
            }
        }
        return false;
    }

    /** Take back the operation that gives a register its value, unless another one reads it. */
    boolean removeUnread(int register) {
        if (operations.stream().anyMatch(operation -> operation.reads(register))) {
            return false;
        }
        for (int i = operations.size() - 1; i >= operationsBefore; i--) {
            if (operations.get(i).output == register) {
                operations.remove(i);
                return true;
            }
        }
        return false;
    }

    /** Read another register instead of one that has the same value. */
    private void replaceAll(int from, int to) {
        operations.forEach(operation -> operation.replace(from, to));
        for (Merge merge : merges) {
            for (Phi phi : merge.phis) {
                replace(phi.sources, from, to);
            }
            for (Edge edge : merge.edges) {
                replace(edge.bindings, from, to);
            }
        }
        for (InnerLoop loop : innerLoops) {
            replace(loop.bindings, from, to);
            for (int i = 0; i < loop.stack.length; i++) {
                loop.stack[i] = loop.stack[i].replace(from, to);
            }
        }
    }

    /** Ask for the number of a register at its definition. */
    void requireNumber(Register register) {
        if (!register.number) {
            register.number = true;
            numbers.add(register);
        }
    }

    /** Let the variables that nothing reads keep the form that their operations produce or check for. */
    private void settleUnread() {
        for (Merge merge : merges) {
            for (int i = 0; (merge == end || merge.loop != null) && i < merge.phis.size(); i++) {
                Phi phi = merge.phis.get(i);
                Register local = get(phi.register);
                if (local.number || local.value) {
                    continue;
                }
                boolean number = true;
                for (int j = 0; j < phi.sources.length; j++) {
                    Register source = get(phi.sources[j]);
                    // The counter of a loop is a number in any case.
                    number &= source.unboxed || isHeaderLocal(phi.sources[j]) || merge.loop != null && source == local
                            || source.number && !source.value && source.isNumberAt(merge.edges.get(j).block);
                }
                local.number = number;
                local.value = !number;
            }
        }
    }

    int size() {
        return operations.size();
    }

    /** Whether a path makes or confirms the effects of the iteration before it ends. */
    private boolean stores(Edge edge) {
        return stores && commits(edge.merge);
    }

    /**
     * Take out the operations that give the same result in every iteration, which a batch runs once before the first
     * one. The length of an array that a loop test reads is one, unless the body stores elements. Only the operations
     * before the first condition run in every iteration.
     * <p>
     * Only a {@link GeneralValueLoop} does this. The others need no step for the loop test.
     */
    private ArrayList<Operation> takeInvariants(BitSet carried) {
        ArrayList<Operation> invariants = new ArrayList<>();
        if (!general) {
            return invariants;
        }
        BitSet constant = new BitSet();
        for (int i = 0; i < registers.size(); i++) {
            constant.set(i, isStable(i, carried) && (get(i).literal != null || isRequired(i)));
        }
        for (Operation operation : operations) {
            // An operation that writes a merged register stands for the move into it.
            if (operation.block == 0 && operation.isRepeatable() && !isStored(operation)
                    && operation.output == operation.result && constant.get(operation.left)
                    && constant.get(operation.right != UNASSIGNED ? operation.right : operation.left)) {
                invariants.add(operation);
                constant.set(operation.output);
            }
        }
        operations.removeAll(invariants);
        return invariants;
    }

    /** The register of a variable. Without a block of its own, it gets a number guard where the number is needed. */
    private Register variable(ValueLoop.Variable variable, boolean number) {
        return !number || doubts.isDoubtful(variable)
                ? new Register(Kind.ANY, null, UNASSIGNED)
                : new Register(Kind.EXPECTED, null, 0);
    }

    /** The variable that an input loads into a register. */
    ValueLoop.Variable variableOf(int register) {
        for (ValueLoop.Input input : inputs) {
            if (input.register() == register) {
                return input.variable();
            }
        }
        return null;
    }

    private static void emitCopy(int number, int value, int target, boolean asNumber, boolean asValue, int cost,
            ArrayList<ValueLoop.Step> steps) {
        if (asNumber) {
            steps.add(ValueLoop.Step.move(BranchingValueLoop.MOVE, number, target, cost));
        }
        if (asValue) {
            steps.add(ValueLoop.Step.move(BranchingValueLoop.COPY, value, target, cost));
        }
    }

    private static void replace(int[] registers, int from, int to) {
        for (int i = 0; i < registers.length; i++) {
            registers[i] = registers[i] == from ? to : registers[i];
        }
    }

    /** One way into a merge, or out of the plan when there is no merge. */
    static final class Edge {
        /** What the path gives to the {@link InnerLoop#parameters} of the loop that it leads into, or null. */
        int[] arguments;
        final int[] bindings;
        final int block;
        /** Whether the path branches off, rather than continue what its block starts. */
        final boolean conditional;
        final int cost;
        /** Whether the path leaves the loop. */
        final boolean ends;
        private boolean exit;
        final Merge merge;
        private final ArrayList<Move> moves = new ArrayList<>();
        final int[] stack;
        /** Whether an operation in front of the jump makes the stores. */
        private boolean stored;
        /** The stores that wait for the end of the iteration. */
        final Stores stores;

        Edge(Merge merge, boolean ends, boolean conditional, int[] stack, int[] bindings, Stores stores, int block,
                int cost) {
            this.merge = merge;
            this.ends = ends;
            this.conditional = conditional;
            this.stack = stack;
            this.bindings = bindings;
            this.stores = stores;
            this.block = block;
            this.cost = cost;
        }

        /** Whether an iteration that takes this path has to run in the interpreter. */
        private boolean exits() {
            return exit || merge == null || merge.exit;
        }

        /** Leave the iterations that take this path to the interpreter. */
        void leave() {
            exit = true;
        }

        private void makeMoves(ValueLoopGraph graph, Merge merge, int index) {
            for (Phi phi : merge.phis) {
                int source = phi.sources[index];
                Register target = graph.get(phi.register);
                if (!target.number && !target.value) {
                    continue;
                }
                if (source == phi.home) {
                    // The path keeps what the variable held before the iteration, without a test of its own.
                    graph.keep(source);
                }
                Register from = graph.get(source);
                boolean unbox = target.number && !from.number;
                // Another path left a number where this one leaves something else, such as null.
                exit |= unbox && from.isNeverNumber();
                if (source != phi.register) {
                    moves.add(new Move(source, phi.register, unbox));
                }
            }
        }
    }

    /**
     * A loop inside of the body, or one of a function that the plan contains. Its test is part of the steps. An
     * iteration of the plan goes through the header any number of times.
     * <p>
     * In the function with the plan, each pass through the header is like the start of an iteration: the paths that
     * lead there commit what they have done, and the interpreter can take over there. A function that the plan contains
     * has no frame, so the interpreter has to repeat all of a pass that comes to a loop in one. If such a loop stores
     * into objects, the plan has a log to take that back.
     */
    static final class InnerLoop {
        /** What holds each variable at the header. */
        final int[] bindings;
        /** Whether the paths to the header commit what they have done. */
        final boolean commits;
        /** The header in the code of its function. */
        final int header;
        /** The registers that the interpreter needs to take over at the header. */
        private int[] kept = new int[0];
        /** Whether an iteration can come to an instruction that the plan does not cover. */
        boolean leaves;
        /** The first way leads into the loop. The others are the jumps back. */
        final Merge merge = new Merge();
        /** The registers that every way to the header gives a value. */
        final int[] parameters;
        /** The locals that the interpreter can do without, because an iteration declares them again. */
        private final BitSet skipped;
        /** What the operand stack has at the header, from the stack of the plan on. */
        final LoopNest.StackItem[] stack;

        InnerLoop(int header, int[] parameters, int[] bindings, LoopNest.StackItem[] stack, BitSet skipped,
                boolean commits) {
            this.header = header;
            this.parameters = parameters;
            this.bindings = bindings;
            this.stack = stack;
            this.skipped = skipped;
            this.commits = commits;
            merge.loop = this;
        }

        /** Whether no iteration can complete, and some need the interpreter. */
        private boolean isLeft() {
            return leaves && merge.edges.stream().skip(1).allMatch(Edge::exits);
        }

        /** Find the registers that the interpreter needs, and give those that nothing else reads a form. */
        private void keepRegisters(ValueLoopGraph graph, BitSet carried) {
            if (!commits) {
                return;
            }
            BitSet registers = new BitSet();
            for (int home = 0; home < graph.homes.size(); home++) {
                if (restores(home, carried) && bindings[home] >= 0) {
                    registers.set(bindings[home]);
                    if (bindings[home] == home) {
                        // Up to here, the first iteration of a batch has what the frame holds.
                        graph.keep(home);
                    }
                }
            }
            for (LoopNest.StackItem item : stack) {
                for (int register : item.registers()) {
                    registers.set(register);
                }
            }
            kept = registers.stream().toArray();
            for (int index : kept) {
                Register register = graph.get(index);
                if (!register.number && !register.value) {
                    register.number = register.unboxed;
                    register.value = !register.unboxed;
                }
            }
        }

        private boolean keeps(int register) {
            for (int other : kept) {
                if (other == register) {
                    return true;
                }
            }
            return false;
        }

        /** Whether the frame may have another value of a variable than the plan has at the header. */
        private boolean restores(int home, BitSet carried) {
            return !skipped.get(home) && (bindings[home] != home || carried.get(home));
        }

        /**
         * @param fresh
         *            the locals that each iteration of the outermost loop declares again
         */
        private LoopNest.Loop toLoop(ValueLoopGraph graph, BitSet carried, BitSet fresh) {
            ArrayList<ValueLoop.Output> outputs = new ArrayList<>();
            for (int home = 0; commits && home < graph.homes.size(); home++) {
                int register = bindings[home];
                if (!restores(home, carried)) {
                    continue;
                }
                ValueLoop.Variable variable = graph.homes.get(home);
                if (register < 0) {
                    outputs.add(new LoopNest.Unassigned(variable, home));
                    continue;
                }
                boolean number = !graph.get(register).value;
                outputs.add(variable.owner() != null
                        ? new LoopNest.OuterOutput(variable, register, number, home, graph.find(variable).origin())
                        : variable.source() != ValueLoop.Source.LOCAL
                                ? ValueLoop.Output.of(variable, register, number)
                                : new LoopNest.Output(variable, register, number, fresh.get(home)));
            }
            LoopNest.StackItem[] items = new LoopNest.StackItem[stack.length];
            for (int i = 0; i < items.length; i++) {
                items[i] = stack[i].settle(register -> !graph.get(register).value);
            }
            return new LoopNest.Loop(header, commits, merge.phis.stream().mapToInt(Phi::register).toArray(),
                    outputs.toArray(ValueLoop.Output[]::new), items);
        }
    }

    enum Kind {
        /** Anything, a number among others. */
        ANY,
        /** Probably a number, as every local, capture or global that takes part in arithmetic. */
        EXPECTED,
        /** A number by construction rather than by a guard. */
        NUMBER,
        /** Never a number, such as the result of a comparison. */
        OTHER,
        /** Always a string. */
        STRING
    }

    /** A point that several paths reach. */
    static final class Merge {
        final ArrayList<Edge> edges = new ArrayList<>();
        /** Whether the paths leave states that no plan can combine. */
        boolean exit;
        /** The loop that begins here, or null. */
        InnerLoop loop;
        final ArrayList<Phi> phis = new ArrayList<>();
        private int position;
    }

    private static final class Move {
        /** The register that holds the number, which differs from the source once a guard has unboxed it. */
        private int number;
        private int source;
        private final int target;
        private final boolean unbox;

        Move(int source, int target, boolean unbox) {
            this.source = source;
            this.target = target;
            this.unbox = unbox;
        }
    }

    static final class Operation {
        /** The position of a merge among the operations. */
        static final int LABEL = -1;

        int[] arguments;
        int atom = UNASSIGNED;
        private final int block;
        /** The caches of the function that the operation belongs to. */
        FunctionCaches caches;
        int callee = UNASSIGNED;
        /** What the plan does for a call. */
        JSNativeCallback.Contract contract = JSNativeCallback.Contract.PURE;
        private final int cost;
        /** What the operation creates, or null. */
        Creation creation;
        /** Where a jump or a branch leads. */
        Edge edge;
        /** The object that a read must not have as its receiver, or -1. */
        int excluded = UNASSIGNED;
        /** The outcome of the test for which a branch is taken, or that a stored result calls true. */
        boolean expected;
        /** What a call without a function object runs. */
        JSNativeCallback.Pure intrinsic;
        private int left;
        Merge merge;
        private int opcode;
        /** Where the result goes, which can be a merged register that takes the place of {@link #result}. */
        private int output;
        /** The register that knows which forms of the result its readers need. */
        private final int result;
        private int right;
        int site;
        /** Whether a call takes its arguments, or a stored test gives its result, as numbers. */
        boolean unboxed;

        Operation(int opcode, int left, int right, int output, int block, int cost) {
            this.opcode = opcode;
            this.left = left;
            this.right = right;
            this.output = output;
            result = output;
            this.block = block;
            this.cost = cost;
        }

        private ValueLoop.Step branch(boolean expected, int target) {
            return ValueLoop.Step.jump(opcode, left, right, expected, target, cost);
        }

        /** Whether the step can leave the iteration to the interpreter. Arithmetic reads operands with a guard. */
        private boolean canFail() {
            return switch (opcode) {
                case ValueLoop.CALL, ValueLoop.COMPUTED, ValueLoop.ELEMENT, ValueLoop.FIELD, ValueLoop.LENGTH,
                        BranchingValueLoop.REQUIRE, BranchingValueLoop.UNBOX, GeneralValueLoop.APPEND,
                        GeneralValueLoop.CREATE, GeneralValueLoop.DISTINCT, GeneralValueLoop.NEXT,
                        GeneralValueLoop.NEXT_SECOND, GeneralValueLoop.PUT_COMPUTED, GeneralValueLoop.PUT_ELEMENT,
                        GeneralValueLoop.PUT_ITEM, GeneralValueLoop.PUT_VALUE ->
                    true;
                default -> isSettledLater();
            };
        }

        private boolean hasOperands() {
            return opcode != LABEL && opcode != BranchingValueLoop.JUMP && opcode != GeneralValueLoop.COMMIT
                    && opcode != LoopNest.HEADER && !takesNext();
        }

        /**
         * Whether the operation is one step that only reads its operands and the objects they refer to. A function
         * without operands gives something else each time.
         */
        private boolean isRepeatable() {
            return opcode >= 0 && opcode <= ValueLoop.XOR && opcode != ValueLoop.CALL && excluded == UNASSIGNED
                    && (opcode != ValueLoop.EVALUATE || intrinsic.numberFunction().form().arity > 0);
        }

        /** Whether the operation is a test that accepts numbers and references alike. */
        private boolean isSettledLater() {
            int test = opcode == BranchingValueLoop.TEST ? site : opcode;
            return test == BranchingValueLoop.SAME || test == BranchingValueLoop.TRUTHY;
        }

        /** Whether the operation is a store into an object that has to be certain when the iteration ends. */
        private boolean isStore() {
            return opcode == GeneralValueLoop.LINK || opcode == GeneralValueLoop.PUT_COMPUTED
                    || opcode == GeneralValueLoop.PUT_ELEMENT || opcode == GeneralValueLoop.PUT_ITEM
                    || opcode == GeneralValueLoop.PUT_VALUE;
        }

        /** Take all arguments as numbers if that is possible and all of them are, and as references otherwise. */
        private void markArguments(ValueLoopGraph graph, boolean numbers) {
            unboxed = numbers && arguments.length > 0;
            for (int argument : arguments) {
                unboxed &= graph.get(argument).unboxed;
            }
            for (int argument : arguments) {
                graph.get(argument).number |= unboxed;
                graph.get(argument).value |= !unboxed;
            }
        }

        private void markOperands(ValueLoopGraph graph) {
            if (!hasOperands() || opcode == BranchingValueLoop.REQUIRE || isSettledLater()) {
                return;
            }
            Register first = left == UNASSIGNED ? null : graph.get(left);
            if (excluded != UNASSIGNED) {
                graph.get(excluded).value = true;
            }
            switch (opcode) {
                case ValueLoop.CALL -> {
                    first.value = true;
                    if (callee != UNASSIGNED) {
                        graph.get(callee).value = true;
                    }
                    markArguments(graph, contract != JSNativeCallback.Contract.CHANGING);
                }
                case GeneralValueLoop.CREATE -> {
                    // The arguments follow the other readers.
                    if (first != null) {
                        first.value = true;
                    }
                }
                case GeneralValueLoop.DISTINCT, GeneralValueLoop.LINK -> {
                    first.value = true;
                    graph.get(right).value = true;
                }
                case GeneralValueLoop.PUT_COMPUTED -> {
                    first.value = true;
                    graph.get(right).value = true;
                    graph.get(arguments[0]).value = true;
                }
                case GeneralValueLoop.PUT_ELEMENT -> {
                    first.value = true;
                    graph.get(right).number = true;
                }
                case GeneralValueLoop.PUT_ITEM -> {
                    first.value = true;
                    markArguments(graph, graph.writes.get(site).store() instanceof JSNativeCallback.NumericStore);
                }
                case GeneralValueLoop.APPEND, GeneralValueLoop.PUT_VALUE -> first.value = true;
                case ValueLoop.FIELD, ValueLoop.LENGTH, BranchingValueLoop.NULLISH, BranchingValueLoop.TYPEOF,
                        BranchingValueLoop.UNBOX, BranchingValueLoop.UNDETECTABLE ->
                    first.value = true;
                case ValueLoop.COMPUTED -> first.value = true;
                case ValueLoop.ELEMENT -> {
                    first.value = true;
                    graph.get(right).number = true;
                }
                case BranchingValueLoop.TEST -> markTest(graph, first);
                default -> {
                    first.number = true;
                    graph.get(right).number = true;
                }
            }
        }

        private void markTest(ValueLoopGraph graph, Register first) {
            boolean number = site != BranchingValueLoop.NULLISH && site != BranchingValueLoop.UNDETECTABLE;
            first.number |= number;
            first.value |= !number;
            graph.get(right).number |= number;
        }

        private void operands(IntConsumer consumer) {
            if (!hasOperands()) {
                return;
            }
            if (left != UNASSIGNED) {
                consumer.accept(left);
            }
            if (right != UNASSIGNED) {
                consumer.accept(right);
            }
            if (callee != UNASSIGNED) {
                consumer.accept(callee);
            }
            if (arguments != null) {
                for (int argument : arguments) {
                    consumer.accept(argument);
                }
            }
        }

        private boolean reads(int register) {
            boolean[] found = new boolean[1];
            operands(operand -> found[0] |= operand == register);
            return found[0];
        }

        /** Whether the result depends on what an object has, rather than on the operands alone. */
        private boolean readsObject() {
            return opcode == ValueLoop.COMPUTED || opcode == ValueLoop.ELEMENT || opcode == ValueLoop.FIELD
                    || opcode == ValueLoop.LENGTH;
        }

        private void replace(int from, int to) {
            left = left == from ? to : left;
            right = right == from ? to : right;
            callee = callee == from ? to : callee;
            excluded = excluded == from ? to : excluded;
            if (arguments != null) {
                arguments = Arrays.stream(arguments).map(argument -> argument == from ? to : argument).toArray();
            }
        }

        /**
         * Read an element by an unboxed number where the key exists in that form anyway, and by a reference otherwise.
         */
        private void settleKey(ValueLoopGraph graph) {
            if (opcode == ValueLoop.COMPUTED) {
                Register key = graph.get(right);
                key.value |= !key.number;
                opcode = key.number ? ValueLoop.ELEMENT : opcode;
            }
        }

        /** Compare unboxed numbers where both operands exist in that form anyway, and references otherwise. */
        private void settleTest(ValueLoopGraph graph) {
            if (!isSettledLater()) {
                return;
            }
            Register first = graph.get(left);
            Register second = graph.get(right);
            boolean number = first.isBetterAsNumber() && second.isBetterAsNumber();
            first.number |= number;
            first.value |= !number;
            second.number |= number;
            second.value |= !number;
            if (number) {
                int test = (opcode == BranchingValueLoop.TEST ? site : opcode) == BranchingValueLoop.SAME
                        ? BranchingValueLoop.EQUAL
                        : BranchingValueLoop.NONZERO;
                if (opcode == BranchingValueLoop.TEST) {
                    site = test;
                } else {
                    opcode = test;
                }
            }
        }

        /**
         * Store or collect unboxed numbers where all of the values exist in that form anyway, and references otherwise.
         */
        private void settleValues(ValueLoopGraph graph) {
            if (opcode == GeneralValueLoop.APPEND || opcode == GeneralValueLoop.PUT_ELEMENT
                    || opcode == GeneralValueLoop.PUT_VALUE || opcode == GeneralValueLoop.CREATE) {
                boolean numbers = opcode != GeneralValueLoop.CREATE || creation.takesNumbers();
                for (int argument : arguments) {
                    numbers &= graph.get(argument).isBetterAsNumber() || intrinsic instanceof NumberStore;
                }
                unboxed = numbers && arguments.length > 0;
                for (int argument : arguments) {
                    graph.get(argument).number |= unboxed;
                    graph.get(argument).value |= !unboxed;
                }
            }
        }

        /** Whether the operation gives a value of the iterator. */
        private boolean takesNext() {
            return opcode == GeneralValueLoop.NEXT || opcode == GeneralValueLoop.NEXT_SECOND;
        }
    }

    /** A register that takes its value from the path an iteration came by, and the variable it stands for, or -1. */
    record Phi(int register, int home, int[] sources) {
    }

    static final class Register {
        /** The straight run of operations that computes the register. A merged value belongs to none. */
        private final int block;
        final Kind kind;
        final JSValue literal;
        /** Whether something reads the unboxed number. */
        boolean number;
        /**
         * Whether the value comes from an array that keeps its numbers unboxed. It takes an object to give the register
         * a reference.
         */
        boolean prefersNumber;
        /** Whether the register is a number by construction rather than by a guard. */
        boolean unboxed;
        /** Whether all objects that the register ever holds have the same shape and the same prototype. */
        boolean uniform;
        /** Whether something reads the reference. */
        boolean value;

        Register(Kind kind, JSValue literal, int block) {
            this.kind = kind;
            this.literal = literal;
            this.block = block;
            unboxed = kind == Kind.NUMBER;
        }

        /** Whether a reader that takes either form should take the number. */
        boolean isBetterAsNumber() {
            return unboxed || number || prefersNumber && !value;
        }

        boolean isNeverNumber() {
            return kind == Kind.OTHER || kind == Kind.STRING;
        }

        /**
         * Whether a reader in a block can have the number from the start. A guard where the value is computed would
         * also fail iterations that take another path, on which it need not be a number.
         */
        boolean isNumberAt(int reader) {
            return isNumeric() || kind == Kind.ANY && (number || block == reader);
        }

        boolean isNumeric() {
            return kind == Kind.NUMBER || kind == Kind.EXPECTED;
        }

        /** Whether the register can only hold a number or a string. */
        boolean isPrimitive() {
            return kind == Kind.NUMBER || kind == Kind.STRING;
        }
    }

    /**
     * What the stores of a path will change. Until the end of the iteration, a step reads the state before them.
     *
     * @param elements
     *            the stores into the elements of arrays, the last one at the end
     * @param values
     *            the last store under each property name, which can be private
     * @param objects
     *            the registers of all objects that get a new value for a property
     * @param items
     *            whether a map or a set gets an entry
     */
    record Stores(List<Store> elements, Map<JSPropertyKey, Store> values, Set<Integer> objects, boolean items) {
        static final Stores NONE = new Stores(List.of(), Map.of(), Set.of(), false);

        /** The stores that one of two paths makes. Nothing is known then about the last one. */
        Stores merge(Stores other) {
            if (equals(other)) {
                return this;
            }
            ArrayList<Store> elements = new ArrayList<>(this.elements);
            elements.addAll(other.elements);
            elements.replaceAll(store -> new Store(store.receiver, UNASSIGNED, UNASSIGNED));
            HashMap<JSPropertyKey, Store> values = new HashMap<>(this.values);
            other.values.forEach((name, store) -> values.merge(name, store,
                    (first, second) -> first.equals(second) ? first : Store.UNKNOWN));
            values.replaceAll(
                    (name, store) -> store.equals(this.values.get(name)) && store.equals(other.values.get(name))
                            ? store
                            : Store.UNKNOWN);
            HashSet<Integer> objects = new HashSet<>(this.objects);
            objects.addAll(other.objects);
            return new Stores(List.copyOf(elements), Map.copyOf(values), Set.copyOf(objects), items || other.items);
        }

        /** With a store into an array. An append has no key, because it also changes the length. */
        Stores withElement(int array, int key, int value) {
            ArrayList<Store> elements = new ArrayList<>(this.elements);
            elements.add(new Store(array, key, value));
            return new Stores(List.copyOf(elements), values, objects, items);
        }

        Stores withItem() {
            return new Stores(elements, values, objects, true);
        }

        Stores withValue(JSPropertyKey name, int object, int value) {
            HashMap<JSPropertyKey, Store> values = new HashMap<>(this.values);
            values.put(name, new Store(object, UNASSIGNED, value));
            HashSet<Integer> objects = new HashSet<>(this.objects);
            objects.add(object);
            return new Stores(elements, Map.copyOf(values), Set.copyOf(objects), items);
        }

        /** A store, with the registers of its operands, or -1 for one that differs from path to path. */
        record Store(int receiver, int key, int value) {
            static final Store UNKNOWN = new Store(UNASSIGNED, UNASSIGNED, UNASSIGNED);
        }
    }
}
