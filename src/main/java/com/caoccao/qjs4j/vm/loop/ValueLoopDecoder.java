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

import com.caoccao.qjs4j.builtins.array.ArrayConstructor;
import com.caoccao.qjs4j.builtins.array.ArrayPrototype;
import com.caoccao.qjs4j.builtins.number.MathObject;
import com.caoccao.qjs4j.builtins.object.FunctionPrototype;
import com.caoccao.qjs4j.core.*;
import com.caoccao.qjs4j.core.function.NumberFunction;
import com.caoccao.qjs4j.core.function.NumberMethod;
import com.caoccao.qjs4j.core.function.NumberStore;
import com.caoccao.qjs4j.core.function.RandomNumbers;
import com.caoccao.qjs4j.core.iterator.CollectionIteration;
import com.caoccao.qjs4j.core.iterator.CollectionType;
import com.caoccao.qjs4j.core.iterator.IteratorKind;
import com.caoccao.qjs4j.core.property.CopyLayout;
import com.caoccao.qjs4j.core.property.GlobalVariableCache;
import com.caoccao.qjs4j.core.property.InstanceLayout;
import com.caoccao.qjs4j.core.property.IterationGuard;
import com.caoccao.qjs4j.core.property.JSPropertyCache;
import com.caoccao.qjs4j.core.property.JSShape;
import com.caoccao.qjs4j.vm.Interpreter;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VarRef;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.bytecode.BytecodeOperands;
import com.caoccao.qjs4j.vm.function.FunctionCaches;
import com.caoccao.qjs4j.vm.function.FunctionTemplate;
import com.caoccao.qjs4j.vm.numeric.NumericLoop;
import com.caoccao.qjs4j.vm.numeric.NumericLoopDecoder;
import com.caoccao.qjs4j.vm.opcode.Opcode;
import com.caoccao.qjs4j.vm.opcode.OpcodeCodes;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.IntPredicate;
import java.util.stream.IntStream;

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
 * An object that the loop creates is a list of registers, too, each with a name. Assigning or deleting one of its
 * properties makes another list. The object comes into being where something needs it, such as a store into an array,
 * with the properties that it has by then. An object that never leaves the iteration is not created at all. V8 gets
 * there by escape analysis.
 * <p>
 * An object literal can also copy the properties of other objects. These objects are parts of the list then, next to
 * the properties. What the literal has under a name that a copy can bring along is only known once the object exists. A
 * rest pattern makes such a literal, too, together with a list of the names that it leaves out.
 * <p>
 * The instance of a class begins as a list without properties, which the inlined code of the constructors fills. It
 * remains one in the methods that the loop calls on it. A batch checks once that the class still has the prototype and
 * the parent for which the plan was made.
 * <p>
 * A closure that the loop creates is a list, too, of the variables that it captures. Those that the iteration declares
 * become {@link Cell cells}, which the closures and the code around them share. A call of such a closure reads and
 * assigns its cells. Where paths meet, and at the header of a loop inside, an assigned cell gets a register like any
 * other variable, and the closures go on with it. A path that changes a variable of a closure that exists as an object
 * is left to the interpreter.
 * <p>
 * A property that the loop assigns on an object that stays the same is a variable like the others. The plan loads it
 * once for a batch, keeps it in a register and stores it at the end. That needs an object with one name only. If
 * another name in the plan could mean the same object, a batch or an iteration checks that it does not. If it does, the
 * property has no register.
 * <p>
 * A store into any other object waits for the end of the iteration, after its last guard. The steps in between still
 * find what was there before. So a read that a waiting store can change either takes the stored value from its register
 * or ends the path. What a batch reads only once, such as a method, must not have a name that the loop assigns. The
 * method of an object that stays the same can, if each batch finds that the loop assigns other objects.
 * <p>
 * A loop of an inlined function can make any number of stores, and none of its iterations is the last one for certain.
 * If a plan has such stores, all of its stores take place at once, and an {@link UndoLog} can take them back. The steps
 * after a store find what it has changed then. A loop whose iterations store into an object and then read one that
 * could be the same gets such a plan, too, as soon as it does badly without. An array that exists since the interpreter
 * could last take over gets its elements at once in any plan, because nobody else knows of it. So it is with a built-in
 * method that changes an array, such as {@code pop}. Its result is there right away.
 * <p>
 * A built-in function that only computes something from numbers is an operation on their registers. A call of a script
 * function continues in the code of the function, whose parameters are names for the registers of the arguments. The
 * values that the variables of the loop have at the time tell what it calls. The array of a rest parameter is another
 * list of registers. A condition on constants is settled here, and with it a loop over arguments, which only repeats
 * its body.
 * <p>
 * A built-in method that only reads a number from its receiver, or stores one there, is a step without a call, too.
 * Such are those of a {@code DataView}, which can have its bytes in common with a typed array, and the getters of a
 * date.
 * <p>
 * A built-in function that calls one of the script for each element of a collection goes on in {@link BuiltinCode code}
 * of its own, and from there in the function. One that only passes a call on is not in the plan at all, like
 * {@code call}, {@code apply} and a bound function. The latter need not exist either: one that the loop creates is a
 * list of the function and what it is bound to.
 * <p>
 * A loop inside of the loop is a part of the plan of a {@link LoopNest}. Its header is a merge into which the jumps
 * back lead as well, with a register for each variable that the loop assigns. The steps of the iterator of a
 * {@code for...of} loop over an array are a test and a read, and those of a {@code for...in} loop go through the names
 * that its object has at the start. For any other built-in collection there is no iterator either, but only the
 * position that it would have by then; see {@link CollectionStep}.
 * <p>
 * A {@code try} block needs no work of its own. No step throws. One that would fails its guard instead, so no path of
 * the plan leads to a handler. An instruction the plan does not cover ends its path in the same way: the interpreter
 * runs the iterations that get there.
 */
public final class ValueLoopDecoder {
    /** Stands for the condition that the objects in {@link #fieldNames} are other ones. */
    private static final ValueLoop.Variable APART = new ValueLoop.Variable(ValueLoop.Source.PROPERTIES, 0);
    /** The globals that no script can change. */
    private static final Set<String> CONSTANTS = Set.of("Infinity", "NaN", "undefined");
    /** The functions that call another one with the arguments that they get. */
    private static final JSNativeCallback[] FORWARDS = {FunctionPrototype.APPLY, FunctionPrototype.CALL};
    /** In place of what a variable holds: it depends on the path, and the plan does not know any more. */
    private static final int LOST = ~1;
    private static final int MAX_ARGUMENTS = 2;
    /** Captures and globals that only inlined functions assign. Each of them takes another attempt to decode. */
    private static final int MAX_ASSIGNED_BY_CALLS = 8;
    /** The code of an inlined function in bytes, and of all of them together, as in V8. */
    private static final int MAX_CALLEE_BYTES = 460;
    private static final int MAX_CALLEE_BYTES_IN_TOTAL = 920;
    /** The elements of an array and the properties of an object that the plan creates. */
    private static final int MAX_CREATED = 32;
    /** Inlined calls that are inside of one another. */
    private static final int MAX_DEPTH = 6;
    /** Properties that have a register. Each of them takes another attempt to decode. */
    private static final int MAX_FIELDS = 8;
    /** Jumps to follow from one instruction. An empty endless loop leads back to itself. */
    private static final int MAX_HOPS = 16;
    /** Things that an attempt to decode a nest of loops can find out for the next one. */
    private static final int MAX_LESSONS = 32;
    /**
     * Every way into a finally block and every call of a function decodes the code again. Nested ones could multiply
     * without a limit.
     */
    private static final int MAX_OPERATIONS = 256;
    /** Jumps back to repeat the body of a loop in an inlined function. */
    private static final int MAX_REPEATS = 32;
    private static final BitSet NONE = new BitSet();
    private static final int UNASSIGNED = ValueLoopGraph.UNASSIGNED;

    /** The loops around this point, the innermost one at the end. */
    private final ArrayList<ActiveLoop> activeLoops = new ArrayList<>();
    /** The registers of the captures, globals and properties that a path of the plan assigns. */
    private final BitSet assigned = new BitSet();
    /** The names of the globals that the plan assigns, each of which can be a property of an object it reads. */
    private final Set<String> assignedGlobals = new HashSet<>();
    /** Whether the body assigns the counter or the limit of a counted loop. */
    private boolean assignsHeader;
    /**
     * What holds each variable at this point: a register, an array literal, or nothing for a binding in its temporal
     * dead zone. The variables of the loop come first. The locals and the arguments of an inlined call follow them.
     */
    private int[] bindings;
    /** Counts the straight runs of instructions. Only a guard in the same run is certain to be needed. */
    private int block;
    private int blockCount;
    /** Where an iteration begins, or -1 in an inlined function. */
    private int body;
    private FunctionCaches caches;
    /** The inlined call that is being decoded, or null in the function with the loop. */
    private Call call;
    private int callCount;
    private int calleeBytes;
    /** Whether every iteration that the plan completes comes through here. */
    private boolean certain = true;
    /** Whether every such iteration enters the finally block that is being decoded, or true outside of one. */
    private boolean certainEntry = true;
    /** Whether the body creates objects or stores into them, which takes a {@link GeneralValueLoop}. */
    private boolean changesObjects;
    private Bytecode code;
    /** Whether the plan assigns a property under a name that a batch looks up only once. */
    private boolean conflicts;
    /** The most that any path to this point owes the interrupt counter. */
    private int cost;
    /** Whether the loop test and the step are not part of the body. */
    private final boolean counted;
    /** The closures that the plan has created as objects, by the register of the function. */
    private final HashMap<Integer, Integer> created = new HashMap<>();
    /** The locals that each iteration declares again. */
    private final BitSet declared = new BitSet();
    /** What the operand stack holds besides registers. A negative stack slot names one. */
    private final ArrayList<Object> deferred = new ArrayList<>();
    private final ValueLoop.Doubts doubts;
    private int end;
    /** The header of the loop that the code has just come to, or -1. */
    private int entered = UNASSIGNED;
    /** The names of properties that a {@code for...in} loop has given, by their register. */
    private final HashMap<Integer, Name> enumerated = new HashMap<>();
    /** The properties that get no register, because the plan needs them where they are. */
    private final Set<ValueLoop.Variable> excludedFields;
    /** Whether the plan only assumes that some value is a number, which the function that takes it does not need. */
    private boolean expectsNumbers;
    /** The names that the plan has, besides the first one, for objects whose property has a register. */
    private final ArrayList<FieldName> fieldNames = new ArrayList<>();
    /** Whether another property can still get a register. */
    private final boolean findsFields;
    /** Where the code that is being decoded begins: the loop body, a finally block or an inlined function. */
    private int first;
    /** The binding of the first local of the code that is being decoded. */
    private int firstLocal;
    private final StackFrame frame;
    /** Locals the body declares. Each iteration starts them again, so none is read before it is assigned. */
    private final BitSet fresh = new BitSet();
    private final ArrayList<InlinedFunction> functions = new ArrayList<>();
    /** Whether the plan can create objects and store into them. */
    private final boolean general;
    /** The generator of the random numbers that the plan draws, or null. */
    private RandomNumbers generator;
    /** The names of the globals that the body uses, with their atoms. */
    private final HashMap<String, Integer> globals = new HashMap<>();
    private final ValueLoopGraph graph;
    private final ArrayList<Guard> guards = new ArrayList<>();
    /**
     * The locals, then the captures, the globals and the properties that the body assigns. The first registers belong
     * to them.
     */
    private final ArrayList<ValueLoop.Variable> homes = new ArrayList<>();
    /** The literals that stand for those of the paths to the current merge. */
    private final HashMap<List<Integer>, Integer> joined = new HashMap<>();
    /** What the closures and the variables of the first path to the current merge have become. */
    private HashMap<Integer, Integer> joinedClosures;
    /** What earlier attempts have found out about the loops inside, or null if the plan cannot contain any. */
    private final Lessons lessons;
    /** The registers with a property that the iteration has read, and where it has found it. */
    private final HashMap<Integer, Loaded> loaded = new HashMap<>();
    private int locals;
    /** Whether the stores do not wait for the end of the iteration, so that every step finds what they have changed. */
    private final boolean logs;
    /** The names that a batch can look up once for all of its iterations, except for {@link #methods}. */
    private final Set<String> looked = new HashSet<>();
    /** The headers of the loops in the code that is being decoded, each with the end of its last jump back. */
    private TreeMap<Integer, Integer> loops;
    /** The registers that only hold objects which this iteration has created. */
    private final BitSet made = new BitSet();
    private TreeMap<Integer, ValueLoopGraph.Merge> merges = new TreeMap<>();
    private final ArrayList<InlinedFunction.Method> methods = new ArrayList<>();
    /** The next value of the iterator, or null when the loop is not a {@code for...of} loop. */
    private final JSIterator.Ahead next;
    /** What the objects had that the plan has created, by the register of the object. */
    private final HashMap<Integer, ObjectLiteral> objects = new HashMap<>();
    /** The locals of the function with the loop. */
    private final int ownLocals;
    private int pc;
    private final HashMap<JSPropertyKey, PrivateField> privateFields = new HashMap<>();
    /** Whether a path leads to this point. The code after a jump waits for the next merge. */
    private boolean reachable = true;
    private int repeats;
    /** What the registers would hold now, as far as it is known. It tells which functions the loop calls. */
    private JSValue[] samples = new JSValue[64];
    /** The conditions so far whose outcome was certain. */
    private int settled;
    private int settledBeforeRepeat;
    /** The captures that inlined functions use. */
    private final ArrayList<InlinedFunction.Shared> shared = new ArrayList<>();
    /** The captures that were in use at the start of the current run of operations. */
    private int sharedBefore;
    private int sp;
    private int space = 2;
    private int[] stack;
    /** The property names that the plan assigns, except for private ones, with the registers of the objects. */
    private final HashMap<String, Set<Integer>> stored = new HashMap<>();
    /** The stores of this path that wait for the end of the iteration. */
    private ValueLoopGraph.Stores stores = ValueLoopGraph.Stores.NONE;
    private final boolean storesValues;
    /**
     * The first property that the body assigns, or variable that an inlined function does, although the plan has no
     * register of its own for it or takes it for one that stays the same, or null.
     */
    private Assignment unassigned;
    /**
     * The registers that only hold arrays which exist since the interpreter could last take over. If an iteration
     * fails, nobody ever sees them. So they can change at once.
     */
    private final BitSet unshared = new BitSet();
    /** What the loop iterates, or null when it is not a {@code for...of} loop. */
    private final Values values;
    /** For each path to the current merge, what the variables of its closures have become. */
    private final ArrayList<Map<Integer, Integer>> variables = new ArrayList<>();
    /** The locals that the body assigns. */
    private final BitSet written = new BitSet();

    /**
     * @param loop
     *            the loop test and step, or null when both belong to the body
     * @param values
     *            what the loop iterates, or null when it is not a {@code for...of} loop
     * @param next
     *            the next value of the iterator, or null
     * @param assignments
     *            the properties and the variables of inlined functions that the plan assigns, as far as earlier
     *            attempts have found any
     * @param excludedFields
     *            the properties that cannot have a register, as far as earlier attempts have found any
     * @param storesValues
     *            whether the plan may assign properties, or leaves the paths that do to the interpreter
     * @param general
     *            whether the plan may create objects and store into them
     * @param lessons
     *            what earlier attempts have found out about the loops inside, or null if the plan cannot contain any
     */
    private ValueLoopDecoder(StackFrame frame, NumericLoopDecoder.Header loop, Values values, JSIterator.Ahead next,
            int body, int end, ValueLoop.Doubts doubts, List<Assignment> assignments,
            Set<ValueLoop.Variable> excludedFields, boolean storesValues, boolean general, Lessons lessons) {
        this.frame = frame;
        this.lessons = lessons;
        this.doubts = doubts;
        this.excludedFields = excludedFields;
        findsFields = assignments.stream().filter(Assignment::isField).count() < MAX_FIELDS;
        this.values = values;
        this.next = next;
        this.storesValues = storesValues;
        this.general = general;
        code = frame.bytecode;
        caches = frame.caches;
        this.body = body;
        this.end = end;
        counted = loop != null;
        first = pc = body;
        locals = ownLocals = code.getLocalCount();
        for (int i = 0; i < locals; i++) {
            homes.add(new ValueLoop.Variable(ValueLoop.Source.LOCAL, i));
        }
        findAssignments(doubts);
        loops = LoopCode.findLoops(code, body, end, counted ? UNASSIGNED : body);
        if (lessons != null) {
            fresh.or(findScopedLocals(body, end));
            fresh.andNot(declared);
        }
        HashSet<ValueLoop.Variable> others = new HashSet<>();
        for (Assignment assignment : assignments) {
            ValueLoop.Variable variable = assignment.variable;
            if (!assignment.number) {
                others.add(variable);
            }
            if (variable.source() == ValueLoop.Source.LOCAL) {
                written.set(variable.index());
            } else {
                homes.add(variable);
            }
            if (variable.source() == ValueLoop.Source.GLOBAL) {
                assignedGlobals.add(variable.owner() instanceof String name ? name : code.getAtom(variable.index()));
            }
        }
        graph = new ValueLoopGraph(loop, general, values != null, homes, others, doubts);
        graph.logs = logs = lessons != null && lessons.facts.contains(Lesson.STORES);
        // The first number would stand for an unassigned binding.
        deferred.add(null);
        deferred.add(Marker.LOST);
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

    /**
     * Stack: array index iterable -> array index, for a spread, or array index value -> array index. The array is a
     * literal that is still growing.
     */
    private boolean append(boolean spread) {
        if (!spread && !hasElements(1)) {
            return false;
        }
        if (!spread && sp > 2 && stack[sp - 3] >= 0 && unshared.get(stack[sp - 3])) {
            return hasValues(1)
                    && appendAtOnce(stack[sp - 3], stack[--sp], call != null && call.function.createsArray());
        }
        if (spread && sp > 2 && stack[sp - 3] >= 0 && unshared.get(stack[sp - 3])) {
            return appendAll(false);
        }
        if (sp < 3 || !isLiteral(stack[sp - 3]) || stack[sp - 2] < 0
                || !(graph.get(stack[sp - 2]).literal instanceof JSNumber index)) {
            return false;
        }
        int[] elements = ((Literal) deferred.get(~stack[sp - 3])).elements;
        if (index.value() != elements.length) {
            return false;
        }
        if (spread && !isShort(stack[sp - 1])) {
            return appendAll(elements.length == 0);
        }
        int[] added;
        if (spread) {
            int source = stack[sp - 1];
            if (isLiteral(source)) {
                // The iterator method of an arguments object is the same as that of an array.
                added = elements(source);
            } else if (source >= 0 && sample(source) instanceof JSArray array && array.getLength() <= MAX_CREATED) {
                added = unpack(source, (int) array.getLength());
                if (added == null) {
                    return false;
                }
            } else {
                return false;
            }
            requireArrayIteration();
        } else {
            added = new int[]{stack[sp - 1]};
        }
        // Spreading a virtual array twice can double the register list at each successive literal.
        if (added.length > MAX_OPERATIONS - elements.length) {
            return false;
        }
        int[] all = Arrays.copyOf(elements, elements.length + added.length);
        System.arraycopy(added, 0, all, elements.length, added.length);
        int position = spread ? graph.literal(JSNumber.of(all.length)) : stack[sp - 2];
        sp -= 3;
        return defer(new Literal(all, false)) && push(position);
    }

    /**
     * Stack: array index iterable -> array index. The array gets everything that a collection has.
     *
     * @param empty
     *            whether the array is a literal without elements, and becomes a copy then
     */
    private boolean appendAll(boolean empty) {
        CollectionIterator iterator = findIterator(sp - 1);
        if (iterator == null) {
            return false;
        }
        if (empty) {
            sp -= 3;
            if (!collect(iterator, UNASSIGNED)) {
                return false;
            }
        } else {
            if (!general) {
                return needGeneralPlan();
            }
            if (stack[sp - 3] < 0 && (!create(sp - 3) || !unshared.get(stack[sp - 3])) || !separate(stack[sp - 3])) {
                return false;
            }
            sp -= 2;
            int array = stack[sp - 1];
            emitCall(array, ValueLoopGraph.Kind.OTHER, iterator.source).intrinsic = new CollectionStep.Append(
                    iterator.iteration.type(), iterator.iteration.kind(), iterator.implicit);
            sp--;
        }
        emit(ValueLoop.LENGTH, stack[sp - 1], UNASSIGNED, ValueLoopGraph.Kind.NUMBER);
        return true;
    }

    /**
     * Append an element to an array that the interpreter does not know of if it takes over.
     *
     * @param hidden
     *            whether nothing reads the array until its length is published
     */
    private boolean appendAtOnce(int array, int value, boolean hidden) {
        if (!separate(array)) {
            return false;
        }
        store(GeneralValueLoop.APPEND, array, UNASSIGNED, value).intrinsic = hidden
                ? ArrayOperation.PUBLISH_RESULT
                : null;
        JSValue element = sample(value);
        if (sample(array) instanceof JSArray sample && element != null && sample.getLength() == 0) {
            // Later steps find out what the array holds.
            sample.push(element);
        }
        return true;
    }

    /** Stack: left right -> result. An operand that is not a number fails its guard as the loop runs. */
    private boolean arithmetic(int opcode) {
        if (sp < 2) {
            return false;
        }
        int right = operand(stack[--sp]);
        int left = operand(stack[--sp]);
        if (left == UNASSIGNED || right == UNASSIGNED) {
            return false;
        }
        if (graph.get(left).literal instanceof JSNumber leftNumber
                && graph.get(right).literal instanceof JSNumber rightNumber) {
            return push(graph.literal(JSNumber.of(ValueLoop.compute(opcode, leftNumber.value(), rightNumber.value()))));
        }
        if (opcode == ValueLoop.OR && graph.get(right).literal instanceof JSNumber number && number.value() == 0) {
            opcode = ValueLoop.INT32;
            right = left;
        }
        emit(opcode, left, right, ValueLoopGraph.Kind.NUMBER);
        return true;
    }

    /**
     * Stack: value -> empty, or value -> value. The store tests the variable, which nothing need have read. It does so
     * again where paths have met, because one of them can have left out the test.
     */
    private boolean assign(ValueLoop.Source source, int index, boolean pop) {
        if (source == ValueLoop.Source.CAPTURE && ownsCapture(index)) {
            return hasValues(1) && assignCell(findCell(index), stack[sp - 1]) && (sp -= pop ? 1 : 0) >= 0;
        }
        Outer outer = resolve(source, index);
        if (outer == null || !hasValues(1)) {
            return false;
        }
        int home = home(outer.variable);
        if (home == UNASSIGNED) {
            if (call != null && unassigned == null && !graph.isRejecting(outer.variable)) {
                unassigned = new Assignment(outer.variable, mayBeNumber(find(outer.variable, outer.origin)));
            }
            return false;
        }
        if (isHeaderLocal(home)) {
            return false;
        }
        input(outer.variable, home, outer.origin);
        if (home >= ownLocals) {
            assigned.set(home);
        }
        bindings[home] = stack[sp - 1];
        sp -= pop ? 1 : 0;
        return true;
    }

    /** Assign a variable that a closure has captured. One of a closure that exists stays as it is. */
    private boolean assignCell(int cell, int value) {
        if (cell == UNASSIGNED || ((Cell) deferred.get(~cell)).closure != UNASSIGNED || names(value, cell)) {
            return false;
        }
        deferred.add(new Cell(value, UNASSIGNED, UNASSIGNED));
        replaceAll(cell, ~(deferred.size() - 1));
        return true;
    }

    /** Start a straight run of operations, which {@link #leave} can drop. */
    private void beginBlock() {
        graph.beginBlock();
        sharedBefore = shared.size();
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
                settled++;
                if (Interpreter.truthy(literal) == whenTrue) {
                    jump(target);
                }
                return true;
            }
            condition = new Condition(BranchingValueLoop.TRUTHY, top, top, true);
        } else if (deferred.get(~top) instanceof Condition pending) {
            condition = pending;
        } else if (isVirtual(top)) {
            // An object is truthy.
            settled++;
            if (whenTrue) {
                jump(target);
            }
            return true;
        } else {
            return false;
        }
        if (call != null && target >= first && target < pc && findActiveLoop(target) == null) {
            // The test is at the end of a loop. The next attempt has a plan with it.
            learn(new Lesson(call.target.getTemplate(), target, null));
        }
        for (int i = 0; i < sp; i++) {
            // What a loop is about to get exists only on the path that goes on with it.
            if (stack[i] != top && !isPending(stack[i])) {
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
        beginBlock();
        return true;
    }

    /** Stack: callee receiver argument... -> result. The plan does without the bound function that it calls. */
    private boolean callBound(int base, int count) {
        if (!hasElements(count)) {
            return false;
        }
        int[] values = elements(stack[base]);
        int[] arguments = Arrays.copyOfRange(stack, base + 2, sp);
        sp = base;
        for (int value : values) {
            push(value);
        }
        for (int argument : arguments) {
            push(argument);
        }
        return decodeCall(values.length - 2 + count);
    }

    /**
     * Whether an iteration can store into something here. A loop of an inlined function needs a log for that, because
     * the interpreter can have to repeat all of it.
     */
    private boolean canStore() {
        if (logs || commits()) {
            return true;
        }
        // The next attempt has a log for the stores.
        learn(Lesson.STORES);
        return false;
    }

    /**
     * The variable that a closure captures from the locals of the code that creates it, or -1. A binding without a
     * value has no register yet.
     */
    private int capture(int local) {
        int value = readLocal(local);
        if (value == UNASSIGNED || call != null && call.mapsArguments && local < call.parameters) {
            return UNASSIGNED;
        }
        int binding = firstLocal + local;
        if (!isCell(bindings[binding])) {
            deferred.add(new Cell(value, UNASSIGNED, UNASSIGNED));
            bindings[binding] = ~(deferred.size() - 1);
        }
        return bindings[binding];
    }

    /** Whether a path to the end of an iteration gives a variable of the loop test another value. */
    private boolean changesHeader(ValueLoopGraph.Edge edge) {
        for (int i = 0; i < ownLocals; i++) {
            if (graph.isHeaderLocal(i) && edge.bindings[i] != i) {
                return true;
            }
        }
        return false;
    }

    /** Finish the loops that end before a position in the code that is being decoded. */
    private void closeLoops(int position) {
        while (!activeLoops.isEmpty()) {
            ActiveLoop loop = activeLoops.get(activeLoops.size() - 1);
            if (loop.call != call || position < loop.end) {
                return;
            }
            // The loop is still there for the objects that the ways back to its header create.
            for (ValueLoopGraph.Edge edge : loop.loop.merge.edges.subList(1, loop.loop.merge.edges.size())) {
                if (!connect(loop, edge)) {
                    edge.leave();
                    loop.loop.leaves = true;
                }
            }
            activeLoops.remove(activeLoops.size() - 1);
        }
    }

    /**
     * Stack: empty -> array. Create an array with everything that a collection has.
     *
     * @param constructor
     *            the register of the constructor to create it with, or -1 for that of the realm
     */
    private boolean collect(CollectionIterator iterator, int constructor) {
        if (!general) {
            return needGeneralPlan();
        }
        int[] arguments = constructor == UNASSIGNED ? new int[0] : new int[]{constructor};
        ValueLoopGraph.Operation call = emitCall(iterator.source, ValueLoopGraph.Kind.OTHER, arguments);
        call.intrinsic = new CollectionStep.Collect(iterator.iteration.type(), iterator.iteration.kind(),
                iterator.implicit);
        int array = stack[sp - 1];
        made.set(array);
        unshared.set(array);
        JSValue known = sample(iterator.source);
        JSValue first = constructor == UNASSIGNED ? JSUndefined.INSTANCE : sample(constructor);
        setSample(array,
                known == null || first == null
                        ? null
                        : call.intrinsic.evaluate(frame.virtualMachine.context, known, arguments.length, first,
                                JSUndefined.INSTANCE));
        return true;
    }

    /** Stack: empty -> array, with the arguments of the inlined call from one on. */
    private boolean collectArguments(int start, boolean object) {
        int[] elements = start >= call.argumentCount
                ? new int[0]
                : Arrays.copyOfRange(bindings, call.firstArgument + start, call.firstArgument + call.argumentCount);
        return !contains(elements, UNASSIGNED) && defer(new Literal(elements, object));
    }

    /** Whether the interpreter can take over at the header of each loop around this point. */
    private boolean commits() {
        return activeLoops.stream().allMatch(loop -> loop.loop.commits);
    }

    /** Stack: left right -> condition. The branch that follows usually consumes it without a value in between. */
    private boolean compare(int test, int left, int right, boolean expected) {
        if (left == UNASSIGNED || right == UNASSIGNED) {
            return false;
        }
        Boolean outcome = settle(test, left, right);
        return outcome == null
                ? defer(new Condition(test, left, right, expected))
                : push(graph.literal(JSBoolean.valueOf(outcome == expected)));
    }

    /** Stack: left right -> condition, for two strings. */
    private boolean compareTexts(Opcode opcode) {
        boolean swaps = opcode == Opcode.GT || opcode == Opcode.GTE;
        int right = stack[--sp];
        int left = stack[--sp];
        cost++;
        emitCall(swaps ? right : left, ValueLoopGraph.Kind.OTHER, swaps ? left : right).intrinsic = opcode == Opcode.LT
                || opcode == Opcode.GT ? TextOrder.LESS : TextOrder.LESS_EQUAL;
        int result = stack[--sp];
        return compare(BranchingValueLoop.TRUTHY, result, result, true);
    }

    /**
     * Give the variables of a loop what a jump back leaves in them.
     *
     * @return false when the next iteration would find something that the plan does not expect there
     */
    private boolean connect(ActiveLoop loop, ValueLoopGraph.Edge edge) {
        edge.arguments = loop.loop.parameters.clone();
        if (edge.stack.length != loop.stack.length) {
            return false;
        }
        for (int i = 0; i < edge.bindings.length; i++) {
            if (isCell(edge.bindings[i]) && !isCell(loop.loop.bindings[i])
                    && !isShared(edge.stack, edge.bindings, i, loop.skipped)) {
                // Only closures that end with the iteration have captured the variable.
                edge.bindings[i] = getValue(edge.bindings[i]);
            }
        }
        for (int i = 0; i < edge.arguments.length; i++) {
            int binding = loop.changing[i];
            if (binding < 0) {
                int slot = ~binding;
                Object item = edge.stack[slot] < 0 ? deferred.get(~edge.stack[slot]) : null;
                int index = item instanceof Cursor cursor
                        ? cursor.index
                        : item instanceof Traversal traversal
                                ? traversal.index
                                : item instanceof Enumerator enumerator ? enumerator.index : UNASSIGNED;
                if (index < 0) {
                    return false;
                }
                edge.arguments[i] = index;
                continue;
            }
            boolean cell = isCell(loop.loop.bindings[binding]);
            if (cell && (!isCell(edge.bindings[binding])
                    || ((Cell) deferred.get(~edge.bindings[binding])).closure != UNASSIGNED)) {
                return false;
            }
            int value = cell ? getValue(edge.bindings[binding]) : edge.bindings[binding];
            if (isVirtual(value)) {
                if (!createOnPath(edge, value)) {
                    return false;
                }
                value = cell ? getValue(edge.bindings[binding]) : edge.bindings[binding];
            }
            if (value < 0) {
                return false;
            }
            edge.arguments[i] = value;
        }
        HashMap<Integer, Integer> cells = new HashMap<>();
        for (int binding : loop.changing) {
            if (binding >= 0 && isCell(loop.loop.bindings[binding])) {
                cells.put(edge.bindings[binding], loop.loop.bindings[binding]);
            }
        }
        for (int i = 0; i < edge.stack.length; i++) {
            if (!isSame(edge.stack[i], loop.stack[i], cells) && !loop.changes(~i)) {
                return false;
            }
        }
        boolean same = true;
        for (int i = 0; i < edge.bindings.length; i++) {
            if (!isSame(edge.bindings[i], loop.loop.bindings[i], cells) && !loop.changes(i) && !loop.skipped.get(i)) {
                if (!isClosure(getValue(edge.bindings[i]))) {
                    // A function that the loop calls assigns the variable, or something in the loop needs the object.
                    learn(new Lesson(code, loop.loop.header, variableAt(i)));
                }
                same = false;
            }
        }
        return same;
    }

    /**
     * What a constructor creates that returns a value, or -1. An object replaces the new one. An iteration in which the
     * value can be one or the other needs the interpreter.
     */
    private int constructed(int value) {
        int instance = bindings[call.receiver()];
        if (value == instance || isVirtual(value)) {
            return value;
        }
        if (value < 0) {
            return UNASSIGNED;
        }
        ValueLoopGraph.Register result = graph.get(value);
        if (result.literal instanceof JSObject) {
            // The strings of a tagged template are a constant.
            return value;
        }
        boolean primitive = result.literal != null || result.isPrimitive();
        return result.literal == JSUndefined.INSTANCE || primitive && !call.target.isDerivedConstructor()
                ? instance
                : UNASSIGNED;
    }

    /** Give an object literal the properties of another one. */
    private boolean copyLiteral(int target, ObjectLiteral source, JSShape excluded) {
        for (int i = 0; i < source.keys.length; i++) {
            if (isPrivate(source.keys[i]) || excluded != null && excluded.hasProperty(source.keys[i])) {
                continue;
            }
            push(source.values[i]);
            boolean defined = define(target, source.keys[i], sp - 1);
            sp--;
            if (!defined) {
                return false;
            }
        }
        return true;
    }

    /**
     * Stack: what the mask says. Let an object that does not exist yet have the properties of another one.
     *
     * @param mask
     *            where the operands are; see {@link BytecodeOperands#copyDataPropertiesMask}
     */
    private boolean copyProperties(int mask) {
        int target = sp - 1 - (mask & BytecodeOperands.COPY_DATA_PROPERTIES_TARGET_MASK);
        int source = sp - 1 - ((mask >> BytecodeOperands.COPY_DATA_PROPERTIES_SOURCE_SHIFT)
                & BytecodeOperands.COPY_DATA_PROPERTIES_OFFSET_MASK);
        int names = sp - 1 - ((mask >> BytecodeOperands.COPY_DATA_PROPERTIES_EXCLUDED_SHIFT)
                & BytecodeOperands.COPY_DATA_PROPERTIES_OFFSET_MASK);
        if (Math.min(target, Math.min(source, names)) < 0 || !isObjectLiteral(stack[target])) {
            return false;
        }
        JSShape excluded = null;
        if (isObjectLiteral(stack[names])) {
            excluded = shapeOf((ObjectLiteral) deferred.get(~stack[names]));
            if (excluded == null || excluded.hasIndexProperties()) {
                return false;
            }
        } else if (stack[names] < 0 || graph.get(stack[names]).literal != JSNull.INSTANCE) {
            return false;
        }
        materialize(source);
        if (isObjectLiteral(stack[source])) {
            ObjectLiteral copied = (ObjectLiteral) deferred.get(~stack[source]);
            if (!copied.hasCopies()) {
                return copyLiteral(target, copied, excluded);
            }
            if (!create(source)) {
                return false;
            }
        }
        int register = stack[source];
        if (register < 0) {
            return false;
        }
        if (graph.get(register).unboxed || CopyLayout.isEmpty(graph.get(register).literal)) {
            return true;
        }
        JSValue sample = sample(register);
        ObjectLiteral literal = (ObjectLiteral) deferred.get(~stack[target]);
        int count = literal.keys.length;
        if (sample == null || !CopyLayout.isCopyable(sample) || count == MAX_CREATED || excluded != null && count > 0
                || literal.hasElements()) {
            // With another kind of value, the path would hardly ever get further than this.
            return false;
        }
        if (!general) {
            return needGeneralPlan();
        }
        if (!settleValues(register)) {
            return false;
        }
        // The object comes later, if at all. Only the interpreter can run a getter at this point.
        emitCall(register, ValueLoopGraph.Kind.OTHER).intrinsic = CopyCreation.SourceCheck.INSTANCE;
        sp--;
        int[] values = Arrays.copyOf(literal.values, count + 1);
        values[count] = register;
        deferred.add(new ObjectLiteral(Arrays.copyOf(literal.keys, count + 1), values, literal.prototype,
                count == 0 ? excluded : literal.excluded));
        replaceAll(stack[target], ~(deferred.size() - 1));
        return true;
    }

    /** Replace a literal by the array or the object, because something needs it. */
    private boolean create(int slot) {
        if (isClosure(stack[slot])) {
            return createClosure(slot);
        }
        if (!isVirtual(stack[slot])) {
            return false;
        }
        while (true) {
            int[] elements = elements(stack[slot]);
            int nested = 0;
            while (nested < elements.length && elements[nested] >= 0) {
                nested++;
            }
            if (nested == elements.length) {
                break;
            }
            // What the literal contains comes first. That makes the literal another one.
            push(elements[nested]);
            boolean exists = create(sp - 1);
            sp--;
            if (!exists) {
                return false;
            }
        }
        int item = stack[slot];
        int[] elements = elements(item);
        boolean bound = isBoundFunction(item);
        ObjectLiteral object = deferred.get(~item) instanceof ObjectLiteral literal ? literal : null;
        if (object == null && (!bound && ((Literal) deferred.get(~item)).arguments || elements.length > MAX_CREATED)) {
            return false;
        }
        if (!general) {
            if (bound || object != null || elements.length == 0 || elements.length > ArrayOperation.MAX_ELEMENTS) {
                return needGeneralPlan();
            }
            emitCall(elements[0], ValueLoopGraph.Kind.OTHER,
                    Arrays.copyOfRange(elements, 1, elements.length)).intrinsic = ArrayOperation.CREATE;
        } else {
            Creation creation = bound
                    ? new BoundCreation(elements)
                    : object == null ? LiteralCreation.ofArray(elements) : createLayout(object);
            if (creation == null) {
                return false;
            }
            ValueLoopGraph.Operation operation = emit(GeneralValueLoop.CREATE,
                    object == null ? UNASSIGNED : object.prototype, UNASSIGNED, ValueLoopGraph.Kind.OTHER);
            operation.arguments = elements;
            operation.creation = creation;
            sampleCreation(object == null ? UNASSIGNED : object.prototype, elements, creation);
            made.set(stack[sp - 1]);
            if (object != null) {
                objects.put(stack[sp - 1], object);
            } else if (creation instanceof LiteralCreation) {
                unshared.set(stack[sp - 1]);
            }
        }
        replaceAll(item, stack[--sp]);
        return true;
    }

    /**
     * Replace a closure by the function object. What its variables hold comes first, since an object cannot go into a
     * variable that exists already.
     */
    private boolean createClosure(int slot) {
        if (!general) {
            return needGeneralPlan();
        }
        int count = ((Closure) deferred.get(~stack[slot])).cells.length;
        int[] sources = new int[count + 1];
        int[] captures = new int[count];
        int[] places = new int[count];
        int found = 0;
        for (int i = 0; i < count; i++) {
            int cell = ((Closure) deferred.get(~stack[slot])).cells[i];
            if (cell == UNASSIGNED) {
                continue;
            }
            if (outlivesIteration(cell)) {
                return false;
            }
            int value = ((Cell) deferred.get(~cell)).value;
            if (value < 0) {
                push(value);
                boolean exists = create(sp - 1);
                sp--;
                if (!exists) {
                    return false;
                }
            }
        }
        Closure closure = (Closure) deferred.get(~stack[slot]);
        for (int i = 0; i < count; i++) {
            if (closure.cells[i] != UNASSIGNED) {
                Cell cell = (Cell) deferred.get(~closure.cells[i]);
                if (cell.closure == Cell.LOST) {
                    return false;
                }
                captures[found] = i;
                places[found] = cell.closure == UNASSIGNED ? UNASSIGNED : cell.capture;
                sources[found++] = cell.closure == UNASSIGNED ? cell.value : cell.closure;
            }
        }
        boolean bindsThis = closure.receiver != UNASSIGNED;
        if (bindsThis) {
            sources[found] = closure.receiver;
        }
        ValueLoopGraph.Operation operation = emit(GeneralValueLoop.CREATE, closure.model, UNASSIGNED,
                ValueLoopGraph.Kind.OTHER);
        operation.arguments = Arrays.copyOf(sources, found + (bindsThis ? 1 : 0));
        operation.creation = new ClosureCreation(operation.arguments, count, Arrays.copyOf(captures, found),
                Arrays.copyOf(places, found), bindsThis);
        int function = stack[--sp];
        for (int i = 0; i < count; i++) {
            int cell = ((Closure) deferred.get(~stack[slot])).cells[i];
            if (cell != UNASSIGNED && ((Cell) deferred.get(~cell)).closure == UNASSIGNED) {
                deferred.add(new Cell(((Cell) deferred.get(~cell)).value, function, i));
                replaceAll(cell, ~(deferred.size() - 1));
            }
        }
        created.put(function, stack[slot]);
        setSample(function, getModel(closure));
        replaceAll(stack[slot], function);
        return true;
    }

    /**
     * Create the objects that copy the properties of others, before a store that does not wait for the end of the
     * iteration can change what they copy.
     */
    private boolean createCopies() {
        while (true) {
            int copy = findCopy(stack, sp);
            copy = copy == UNASSIGNED ? findCopy(bindings, bindings.length) : copy;
            if (copy == UNASSIGNED) {
                return true;
            }
            if (!createHeld(copy)) {
                return false;
            }
        }
    }

    /**
     * Let each path to a merge create its object, right before it leaves, where one list of registers cannot stand for
     * all of them. That is so if only some of the paths have a new object, if the objects have other properties, or if
     * another variable means the same object on one of the paths only. A closure stays as it is, because its variables
     * can change until something needs the function.
     */
    private void createDifferent(ValueLoopGraph.Merge merge) {
        int depth = merge.edges.get(0).stack.length;
        for (boolean changed = true; changed;) {
            changed = false;
            for (int slot = 0; slot < depth + merge.edges.get(0).bindings.length; slot++) {
                int[] sources = sources(merge, slot < depth, slot < depth ? slot : slot - depth);
                if (sources == null || Arrays.stream(sources).noneMatch(this::isVirtual)
                        || Arrays.stream(sources)
                                .anyMatch(source -> source < 0 && !isVirtual(source) || isClosure(source))
                        || slot >= depth && !isRead(slot - depth, sources) || isJoinable(merge, sources)) {
                    continue;
                }
                for (int i = 0; i < sources.length; i++) {
                    if (isVirtual(sources[i]) && !createOnPath(merge.edges.get(i), sources[i])) {
                        return;
                    }
                }
                changed = true;
            }
        }
    }

    /** Create the object of a literal wherever the plan has it. */
    private boolean createHeld(int literal) {
        push(literal);
        boolean exists = create(sp - 1);
        sp--;
        return exists;
    }

    /**
     * Create the object on top of the stack if a copy can have given it a property that the plan does not know.
     *
     * @return false when the plan cannot create it
     */
    private boolean createIfHidden(JSPropertyKey key) {
        return sp == 0 || !isObjectLiteral(stack[sp - 1])
                || ((ObjectLiteral) deferred.get(~stack[sp - 1])).find(key) != ObjectLiteral.HIDDEN || create(sp - 1);
    }

    /** How to create the object of a literal, or null when no layout can be shared for it. */
    private Creation createLayout(ObjectLiteral literal) {
        JSContext context = frame.virtualMachine.context;
        if (literal.prototype == ObjectLiteral.NO_PROTOTYPE) {
            return null;
        }
        if (literal.hasCopies()) {
            return new CopyCreation(context.getRootShape(), literal.keys, literal.excluded, literal.values);
        }
        InstanceLayout.Builder builder = new InstanceLayout.Builder(context, prototypeOf(literal));
        for (JSPropertyKey key : literal.keys) {
            // An assignment has made sure that it adds a property.
            if (key.toIndex() < 0 && (isPrivate(key) ? builder.definePrivate(key) : builder.define(key)) < 0) {
                return null;
            }
        }
        if (literal.hasElements()) {
            return new ElementsCreation(context.getRootShape(), builder.build(),
                    Arrays.stream(literal.keys).mapToInt(JSPropertyKey::toIndex).toArray(), literal.values);
        }
        return literal.prototype == UNASSIGNED
                ? LiteralCreation.ofObject(context, builder.build(), literal.values)
                : new InstanceCreation(context.getRootShape(), builder.build(), literal.values);
    }

    /** Create the object of a literal at the end of a path that has been decoded before. */
    private boolean createOnPath(ValueLoopGraph.Edge edge, int literal) {
        int[] outerStack = stack;
        int[] outerBindings = bindings;
        int outerDepth = sp;
        int outerBlock = block;
        int outerCost = cost;
        stack = Arrays.copyOf(edge.stack, edge.stack.length + 1);
        sp = edge.stack.length;
        bindings = edge.bindings;
        block = edge.block;
        cost = edge.cost;
        int size = graph.size();
        push(literal);
        boolean exists = create(sp - 1);
        graph.moveBefore(edge, size);
        System.arraycopy(stack, 0, edge.stack, 0, edge.stack.length);
        stack = outerStack;
        sp = outerDepth;
        bindings = outerBindings;
        block = outerBlock;
        cost = outerCost;
        return exists;
    }

    private ValueLoop decode(ValueLoop.Doubts doubts) {
        decodeUntil(end);
        if (reachable) {
            jump(end);
        }
        closeLoops(Integer.MAX_VALUE);
        if (!Collections.disjoint(looked, stored.keySet()) || !separateMethods()) {
            conflicts = true;
            return null;
        }
        if (graph.end().edges.stream().anyMatch(this::changesHeader)) {
            // A closure of the iteration has assigned the variable.
            assignsHeader = true;
            return null;
        }
        LinkedHashSet<FunctionCaches> observed = new LinkedHashSet<>();
        observed.add(caches);
        for (InlinedFunction function : functions) {
            observed.add(function.key.template().caches);
        }
        doubts.observe(List.copyOf(observed));
        for (ValueLoop.Input input : graph.inputs) {
            int source = input.origin() == null ? UNASSIGNED : input.origin().source();
            if (source >= 0 && source < ownLocals && unassigned == null
                    && graph.end().edges.stream().anyMatch(edge -> edge.bindings[source] != source)) {
                // An inlined function replaces a function or an object that the loop uses for its calls.
                unassigned = new Assignment(homes.get(source), true);
            }
        }
        if (!separateHolders()) {
            return null;
        }
        if (!fieldNames.isEmpty()) {
            graph.input(APART, UNASSIGNED, true,
                    new ObjectField.Apart(fieldNames.stream().mapToInt(FieldName::holder).toArray(),
                            fieldNames.stream().mapToInt(FieldName::other).toArray(),
                            fieldNames.stream().map(FieldName::cache).toArray(JSPropertyCache[]::new)),
                    true);
        }
        if (!shared.isEmpty()) {
            int[] own = graph.inputs.stream().map(ValueLoop.Input::variable)
                    .filter(variable -> variable.source() == ValueLoop.Source.CAPTURE && variable.owner() == null)
                    .mapToInt(ValueLoop.Variable::index).toArray();
            graph.input(new ValueLoop.Variable(ValueLoop.Source.CLOSURES, 0), UNASSIGNED, true,
                    new InlinedFunction.Closures(shared.toArray(InlinedFunction.Shared[]::new), own, declared), true);
        }
        ValueLoop plan = graph.link(assigned, fresh, space, callCount);
        if (plan != null) {
            plan.expectsNumbers = expectsNumbers;
        }
        if (plan instanceof LoopNest nest) {
            nest.keepSamples(samples);
        }
        return plan;
    }

    /**
     * Stack: this callee array -> result. The elements of the array are the arguments.
     */
    private boolean decodeApply() {
        if (sp < 3 || stack[sp - 1] >= 0 || !(deferred.get(~stack[sp - 1]) instanceof Literal literal)
                || literal.arguments) {
            return false;
        }
        int callee = stack[sp - 2];
        sp -= 2;
        Lookup method = findLoad(callee);
        if (method != null && method.receiver == stack[sp - 1] && graph.removeUnread(callee)) {
            // The call looks the method up itself.
            deferred.add(method);
            callee = ~(deferred.size() - 1);
        }
        stack[sp] = stack[sp - 1];
        stack[sp - 1] = callee;
        sp++;
        for (int argument : literal.elements) {
            push(argument);
        }
        return decodeCall(literal.elements.length);
    }

    /** Stack: callee constructor collection -> array. */
    private boolean decodeArrayFrom(Lookup method, int base) {
        CollectionIterator iterator = findIterator(base + 2);
        if (iterator == null || !findsMethod(method, ArrayConstructor.FROM)) {
            return false;
        }
        int constructor = stack[base + 1];
        sp = base;
        return collect(iterator, constructor);
    }

    /**
     * Stack: callee function argument... -> function. The bound function only consists of what it has kept until
     * something needs the object.
     */
    private boolean decodeBind(Lookup method, int base, int count) {
        if (!hasElements(count)) {
            return false;
        }
        int function = stack[base + 1];
        if (!isClosure(function)) {
            Lookup load = findLoad(function);
            if (load != null && isStable(load.receiver) && sample(load.receiver) instanceof JSObject) {
                // As in list.map(o.f.bind(o)), it is a method of an object that stays the same.
                function = inputMethod(new InlinedFunction.Method(load.receiver, load.atom, caches));
            }
            // A getter could compute the name and the length, which the new function takes over. The plan has a sample
            // of that, so it must not run one either.
            if (!isStable(function) || !(sample(function) instanceof JSBytecodeFunction target)
                    || !JSBoundFunction.canBind(target)) {
                return false;
            }
            Bindable condition = new Bindable(function);
            input(new ValueLoop.Variable(ValueLoop.Source.BUILTIN, 0, condition), UNASSIGNED, condition);
        }
        if (!findsMethod(method, FunctionPrototype.BIND)) {
            return false;
        }
        int[] values = new int[Math.max(count, 1) + 1];
        values[0] = function;
        values[1] = graph.literal(JSUndefined.INSTANCE);
        System.arraycopy(stack, base + 2, values, 1, count);
        sp = base;
        return defer(new BoundFunction(values));
    }

    /**
     * Stack: callee receiver argument... -> result. Call what a bound function calls, with the values that it has kept.
     *
     * @param method
     *            the method that the call looks up, or null when a register holds the function
     */
    private boolean decodeBound(JSBoundFunction function, Lookup method, int base, int count) {
        if (!hasElements(count)) {
            return false;
        }
        int bound = function.getBoundArgumentCount();
        boolean fixed = isFixed(method, stack[base]);
        int callee = stack[base];
        if (method != null) {
            callee = fixed
                    ? inputMethod(new InlinedFunction.Method(method.receiver, method.atom, caches))
                    : readField(method.receiver, method.atom);
            if (callee == UNASSIGNED) {
                return false;
            }
            sp -= fixed ? 0 : 1;
        }
        int[] arguments = Arrays.copyOfRange(stack, base + 2, sp);
        sp = base;
        for (int i = InlinedFunction.BoundPart.TARGET; i < bound; i++) {
            InlinedFunction.BoundPart part = new InlinedFunction.BoundPart(i, bound);
            if (fixed) {
                push(input(
                        new ValueLoop.Variable(ValueLoop.Source.BOUND, i,
                                method == null ? graph.variableOf(callee) : new InlinedFunction.Bound(callee, part)),
                        UNASSIGNED, new InlinedFunction.Bound(callee, part)));
            } else {
                emitCall(callee, ValueLoopGraph.Kind.ANY).intrinsic = part;
                setSample(stack[sp - 1], part.find(function));
            }
        }
        for (int argument : arguments) {
            push(argument);
        }
        return decodeCall(bound + count);
    }

    /**
     * Stack: callee receiver argument... -> result. Continue in the code that stands for a built-in, which calls the
     * callback in a loop.
     */
    private boolean decodeBuiltin(BuiltinCode builtin, Lookup method, int base, int count) {
        if (lessons == null) {
            // Only the plan of a nest has loops inside.
            doubts.noteInnerLoop();
            return false;
        }
        if (method == null || count == 0 || stack[base + 1] < 0
                || !(sample(stack[base + 1]) instanceof JSObject object)) {
            return false;
        }
        if (builtin.sorts()) {
            int callback = stack[base + 2];
            if (!isClosure(callback) && (callback < 0 || !(sample(callback) instanceof JSBytecodeFunction))
                    || !(object instanceof JSArray array) || array.getLength() > SortStep.MAX_LENGTH) {
                // The built-in does without the function, or it has another way to sort such an array.
                return false;
            }
        }
        boolean holes = builtin.skipsHoles() && object instanceof JSArray array && !array.isPacked();
        return decodeInlined(
                lessons.getFunction(frame.virtualMachine.context, new Site(code, pc, builtin, count, holes)), builtin,
                method, UNASSIGNED, null, base, count);
    }

    /** Stack: callee receiver argument... -> result. */
    private boolean decodeCall(int count) {
        int base = sp - count - 2;
        if (base < 0) {
            return false;
        }
        if (isBoundFunction(stack[base])) {
            return callBound(base, count);
        }
        if (stack[base] < 0 && deferred.get(~stack[base]) instanceof JSNativeCallback.Pure step) {
            return decodeStep(step, base, count);
        }
        Lookup method = stack[base] < 0 && deferred.get(~stack[base]) instanceof Lookup pending ? pending : null;
        if (method != null) {
            if (method.receiver != stack[base + 1]
                    // The store can come after the look-up, as in o.f(o.f = g).
                    || (logs
                            ? stored.containsKey(code.getAtom(method.atom))
                            : stores.values().containsKey(caches.getPropertyKey(method.atom)))) {
                return false;
            }
            method = findMethod(method, base);
            if (method == null && isBoundFunction(stack[base])) {
                return callBound(base, count);
            }
            if (method == null && stack[base] < 0 && !isClosure(stack[base])) {
                return false;
            }
        }
        int target = stack[base];
        int closure = isClosure(target) ? target : created.getOrDefault(target, UNASSIGNED);
        if (closure != UNASSIGNED) {
            JSBytecodeFunction function = getModel((Closure) deferred.get(~closure));
            return decodeInlined(function, null, null, closure, null, base, count);
        }
        // A method of an object that does not exist yet is a built-in one here, which needs the object.
        int holder = method == null ? UNASSIGNED : holderOf(method);
        JSValue callee = method == null
                ? target >= 0 ? sample(target) : null
                : holder >= 0 ? sampleField(holder, method.atom) : null;
        if (callee instanceof JSBoundFunction function) {
            return decodeBound(function, method, base, count);
        }
        if (method != null && callee instanceof JSNativeFunction function) {
            for (JSNativeCallback forward : FORWARDS) {
                if (function.canCallDirect(frame.virtualMachine.context, forward)) {
                    return decodeForward(forward, method, base, count);
                }
            }
            if (function.canCallDirect(frame.virtualMachine.context, FunctionPrototype.BIND)) {
                return decodeBind(method, base, count);
            }
        }
        if (method != null && count == 0 && callee instanceof JSNativeFunction function
                && (isIterated() || isCollected(base))) {
            CollectionIteration iteration = function.getIteration(frame.virtualMachine.context);
            if (iteration != null) {
                return decodeIteration(function.getCallback(), iteration, method, base);
            }
        }
        if (method != null && count == 1 && callee instanceof JSNativeFunction function
                && function.canCallDirect(frame.virtualMachine.context, ArrayConstructor.FROM)) {
            return decodeArrayFrom(method, base);
        }
        if (callee instanceof JSBytecodeFunction function) {
            return decodeInlined(function, null, method, UNASSIGNED, null, base, count);
        }
        if (isVirtual(stack[base + 1])) {
            // A built-in method needs the object.
            if (method == null || !create(base + 1)) {
                return false;
            }
            method = new Lookup(stack[base + 1], method.atom);
            callee = sampleField(method.receiver, method.atom);
        }
        BuiltinCode builtin = callee instanceof JSNativeFunction function
                ? function.getCode(frame.virtualMachine.context)
                : null;
        if (builtin != null) {
            return decodeBuiltin(builtin, method, base, count);
        }
        int receiver = stack[base + 1];
        if (receiver < 0 || target < 0 && method == null) {
            return false;
        }
        if (!hasValues(count + 1)) {
            return false;
        }
        cost++;
        int[] arguments = Arrays.copyOfRange(stack, base + 2, sp);
        JSNativeCallback.Contract contract = JSNativeCallback.Contract.PURE;
        JSNativeCallback.Direct direct = callee instanceof JSNativeFunction function
                ? function.getDirectCallback(frame.virtualMachine.context)
                : null;
        if (direct instanceof JSNativeCallback.Pure pure
                && (decodeNumberFunction(pure, method != null ? method : findLoad(target), base, arguments)
                        || method != null && decodeNumberMethod(pure, method, base, arguments))) {
            return true;
        }
        if (method != null && direct != null && direct.numberStore() != null) {
            return decodeNumberStore(direct, method, base, arguments);
        }
        // A plain call has an undefined receiver. The steps rely on it: only a method can depend on its receiver.
        if (method == null && graph.get(receiver).literal != JSUndefined.INSTANCE) {
            return false;
        }
        if (lessons != null && direct == null && callee instanceof JSNativeFunction) {
            // A loop around the call is not worth a plan that never gets to its end.
            return false;
        }
        if (count > MAX_ARGUMENTS || direct instanceof JSNativeCallback.Pure pure
                && pure.contract() == JSNativeCallback.Contract.DRAWING) {
            // Only the step of a number function draws random numbers.
            return false;
        }
        if (direct instanceof JSNativeCallback.Change change) {
            return method != null && decodeChange(change, method, base, arguments);
        }
        if (method != null) {
            looked.add(code.getAtom(method.atom));
            if (direct instanceof JSNativeCallback.Write write) {
                return putItem(method, write, base, arguments);
            }
            if (direct instanceof JSNativeCallback.Pure pure) {
                contract = pure.contract();
            }
            if (contract == JSNativeCallback.Contract.SCANNING) {
                if (!separate(receiver)) {
                    return false;
                }
            } else if (contract == JSNativeCallback.Contract.LISTING) {
                if (arguments.length > 0 && !separate(arguments[0])) {
                    return false;
                }
            } else if (contract == JSNativeCallback.Contract.TRAVERSING) {
                if (!stores.elements().isEmpty()) {
                    return needLog();
                }
            } else if (contract == JSNativeCallback.Contract.READING) {
                if (arguments.length == 0 || !settleValues(arguments[0])) {
                    return false;
                }
            } else if (contract != JSNativeCallback.Contract.PURE) {
                if (!general) {
                    return needGeneralPlan();
                }
                if (contract == JSNativeCallback.Contract.LINKING && !commits()) {
                    return false;
                }
                // The function can look these up in the prototype. A store there would come too late, because it waits
                // for the end of the iteration. The plan has none into the regular expression or the promise itself.
                looked.addAll(contract == JSNativeCallback.Contract.RECORDING
                        ? List.of(JSPropertyKey.CONSTRUCTOR.asString(), JSPropertyKey.EXEC.asString())
                        : List.of(JSPropertyKey.CONSTRUCTOR.asString(), JSPropertyKey.THEN.asString()));
            }
        }
        sp = base;
        ValueLoopGraph.Operation call = emitCall(receiver,
                contract == JSNativeCallback.Contract.LINKING ? ValueLoopGraph.Kind.OTHER : ValueLoopGraph.Kind.ANY,
                arguments);
        call.expected = stores.items();
        call.atom = method != null ? method.atom : UNASSIGNED;
        call.callee = method != null ? UNASSIGNED : target;
        call.contract = contract;
        int result = stack[sp - 1];
        if (direct instanceof JSNativeCallback.Pure pure && sample(receiver) != null) {
            JSValue first = arguments.length > 0 ? sample(arguments[0]) : JSUndefined.INSTANCE;
            JSValue second = arguments.length > 1 ? sample(arguments[1]) : JSUndefined.INSTANCE;
            setSample(result, pure.sample(frame.virtualMachine.context, sample(receiver), first, second));
        }
        if (contract == JSNativeCallback.Contract.LINKING) {
            graph.get(result).uniform = true;
            store(GeneralValueLoop.LINK, receiver, result);
        }
        return true;
    }

    /**
     * Stack: callee receiver argument... -> result. Change an array at once, as a built-in method does.
     *
     * @param method
     *            the method that the call looks up, or null for a step of a built-in
     */
    private boolean decodeChange(JSNativeCallback.Change change, Lookup method, int base, int[] arguments) {
        int receiver = stack[base + 1];
        boolean hidden = unshared.get(receiver);
        if (!hidden && !logs) {
            learn(Lesson.STORES);
            return false;
        }
        if (method != null) {
            looked.add(code.getAtom(method.atom));
            if (!findsMethod(method, change)) {
                return false;
            }
        }
        if (!separate(receiver)) {
            return false;
        }
        sp = base;
        prepareChange();
        ValueLoopGraph.Operation call = emitCall(receiver, ValueLoopGraph.Kind.ANY, arguments);
        call.intrinsic = change;
        if (!hidden) {
            call.contract = JSNativeCallback.Contract.CHANGING;
        }
        int result = stack[sp - 1];
        if (method != null && sample(receiver) instanceof JSArray known) {
            // The same change of a copy shows what the array and the result are like from here on.
            JSContext context = frame.virtualMachine.context;
            JSArray copy = known.copyRange(context, 0, Math.min(known.getLength(), MAX_CREATED + 1));
            if (copy != null) {
                JSValue[] values = {JSUndefined.INSTANCE, JSUndefined.INSTANCE};
                for (int i = 0; i < arguments.length; i++) {
                    JSValue value = sample(arguments[i]);
                    values[i] = value == null ? values[i] : value;
                }
                setSample(result, change.evaluate(context, copy, arguments.length, values[0], values[1]));
                if (hidden) {
                    setSample(receiver, copy);
                }
            }
        }
        if (!change.returnsReceiver()) {
            return true;
        }
        sp--;
        return push(receiver);
    }

    /** Stack: empty -> function. The instruction that names the function belongs to its creation. */
    private boolean decodeClosure(int constant) {
        if (!(code.getConstants()[constant] instanceof JSBytecodeFunction function)
                || !ClosureCreation.canCreate(function.getTemplate()) || call != null && call.function.dynamic) {
            return false;
        }
        if (!general) {
            return needGeneralPlan();
        }
        int receiver = UNASSIGNED;
        if (function.isArrow() && function.getTemplate().getAnalysis().usesReceiver() && call != null
                && call.hasReceiver) {
            // In a constructor, it would capture new.target and the variable that super() initializes as well.
            receiver = call.construction == null ? readThis() : UNASSIGNED;
            if (receiver == UNASSIGNED || receiver < 0 && (!push(receiver) || !create(sp - 1))) {
                return false;
            }
            // From here on, the captured variables with the same object have the register, too.
            receiver = receiver < 0 ? stack[--sp] : receiver;
        }
        int[] sources = function.getCaptureSourceInfos();
        int[] cells = new int[sources == null ? 0 : sources.length];
        BitSet own = new BitSet();
        for (int i = 0; i < cells.length; i++) {
            int source = sources[i];
            cells[i] = UNASSIGNED;
            if (source >= 0 ? call != null || declared.get(source) : ownsCapture(-(source + 1))) {
                cells[i] = source >= 0 ? capture(source) : findCell(-(source + 1));
                if (cells[i] == UNASSIGNED) {
                    return false;
                }
                own.set(i);
            }
        }
        String name = null;
        if (pc < end && code.readOpcode(pc) == Opcode.SET_NAME.getCode()) {
            cost++;
            name = code.getAtom(code.readI32(pc + 1));
            pc += Opcode.SET_NAME.getSize();
        }
        ClosureCreation.Model origin = new ClosureCreation.Model(function, name, call == null ? null : call.function,
                own);
        int model = input(
                new ValueLoop.Variable(ValueLoop.Source.CLOSURE, constant, call == null ? null : call.function.key),
                UNASSIGNED, origin);
        return sample(model) instanceof JSBytecodeFunction
                && defer(new Closure(deferred.size(), model, cells, receiver));
    }

    /**
     * Stack: constructor argument... -> object. The code of a script function becomes a part of the plan. A built-in
     * constructor is one step.
     */
    private boolean decodeConstruct(int count) {
        cost++;
        int base = sp - count - 1;
        if (base < 0 || stack[base] < 0) {
            return false;
        }
        int constructor = stack[base];
        if (sample(constructor) instanceof JSBytecodeFunction) {
            if (!isStable(constructor)) {
                return false;
            }
            looked.add("prototype");
            ValueLoop.Origin origin = new InlinedFunction.InstancePrototype(constructor);
            int prototype = input(new ValueLoop.Variable(ValueLoop.Source.PROTOTYPE, 0, origin), UNASSIGNED, origin);
            return sample(prototype) instanceof JSObject
                    && decodeConstructor(new Construction(constructor, prototype), base, count);
        }
        JSNativeCallback.Pure creator = sample(constructor) instanceof JSNativeFunction function
                ? function.getPureConstructor(frame.virtualMachine.context)
                : null;
        if (creator == null || count > MAX_ARGUMENTS || !hasValues(count)) {
            return false;
        }
        int[] arguments = Arrays.copyOfRange(stack, base + 1, sp);
        JSValue[] values = new JSValue[MAX_ARGUMENTS];
        for (int i = 0; i < values.length; i++) {
            values[i] = i < count ? sample(arguments[i]) : JSUndefined.INSTANCE;
        }
        JSValue instance = Arrays.asList(values).contains(null)
                ? null
                : creator.evaluate(frame.virtualMachine.context, JSUndefined.INSTANCE, count, values[0], values[1]);
        if (instance == null && Arrays.stream(arguments)
                .allMatch(argument -> graph.get(argument).literal != null || made.get(argument))) {
            // Every iteration has such arguments, which need the ordinary construction.
            return false;
        }
        sp = base;
        emitCall(constructor, ValueLoopGraph.Kind.OTHER, arguments).intrinsic = new NativeConstruction(creator);
        graph.get(stack[base]).uniform = true;
        setSample(stack[base], instance);
        if (instance instanceof JSArray) {
            made.set(stack[base]);
            unshared.set(stack[base]);
        }
        return true;
    }

    /** Stack: constructor argument... -> object. Continue in the code of a constructor that stays the same. */
    private boolean decodeConstructor(Construction construction, int base, int count) {
        if (!(sample(stack[base]) instanceof JSBytecodeFunction function)) {
            return false;
        }
        int instance = UNASSIGNED;
        if (!function.isDerivedConstructor()) {
            deferred.add(new ObjectLiteral(new JSPropertyKey[0], new int[0], construction.prototype, null));
            instance = ~(deferred.size() - 1);
        }
        push(UNASSIGNED);
        System.arraycopy(stack, base + 1, stack, base + 2, count);
        stack[base + 1] = instance;
        return decodeInlined(function, null, null, UNASSIGNED, construction, base, count);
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
        if (stop < 0 || graph.size() > MAX_OPERATIONS) {
            return -1;
        }
        Region outer = region();
        merges = new TreeMap<>();
        certainEntry = certain;
        first = pc = start;
        decodeUntil(stop);
        // A break or a continue inside the block leads out of it with the return address still on the stack.
        for (ValueLoopGraph.Merge merge : merges.values()) {
            merge.edges.forEach(ValueLoopGraph.Edge::leave);
        }
        restore(outer);
        return stop;
    }

    /**
     * Stack: callee function argument... -> result. Go on with the function that {@code call} or {@code apply} calls.
     * The first argument is what that one has as {@code this}.
     */
    private boolean decodeForward(JSNativeCallback forward, Lookup method, int base, int count) {
        if (!hasElements(count) || !findsMethod(method, forward)) {
            return false;
        }
        int function = stack[base + 1];
        int receiver = count > 0 ? stack[base + 2] : graph.literal(JSUndefined.INSTANCE);
        int[] arguments = new int[0];
        if (count > 1) {
            arguments = forward == FunctionPrototype.APPLY
                    ? spread(stack[base + 3])
                    : Arrays.copyOfRange(stack, base + 3, sp);
        }
        if (arguments == null) {
            return false;
        }
        if (isLiteral(receiver) && ((Literal) deferred.get(~receiver)).arguments
                && sliceArguments(function, receiver, arguments, base)) {
            return true;
        }
        sp = base;
        push(function);
        push(receiver);
        for (int argument : arguments) {
            push(argument);
        }
        return decodeCall(arguments.length);
    }

    /**
     * Stack: callee receiver argument... -> result. Continue in the code of the function that a call has found last. A
     * variable or a method of an object that stays the same leads to one function for a whole batch. Any other callee
     * needs a check in each iteration.
     *
     * @param builtin
     *            the built-in that the function stands for, or null
     * @param method
     *            the method that the call looks up, or null when a register holds the function already
     * @param closure
     *            the closure that the call runs, if this iteration has made it, or -1. The model stands for it then.
     * @param construction
     *            the object that a constructor creates, or null for a call. The receiver is the new object, or -1 as
     *            long as {@code super()} has not given one.
     */
    private boolean decodeInlined(JSBytecodeFunction function, BuiltinCode builtin, Lookup method, int closure,
            Construction construction, int base, int count) {
        boolean constructs = construction != null;
        FunctionTemplate template = function.getTemplate();
        Bytecode callee = template.bytecode;
        int depth = call == null ? 1 : call.nesting + 1;
        // The code of a built-in is short, and there would be a call without it.
        int bytes = builtin != null ? 0 : callee.getLength();
        if (bytes > MAX_CALLEE_BYTES || calleeBytes + bytes > MAX_CALLEE_BYTES_IN_TOTAL || depth > MAX_DEPTH
                || graph.size() > MAX_OPERATIONS || isRunning(template) || template.getAnalysis().hasDirectEvalCall()
                || !InlinedFunction.canInline(function, constructs, frame.virtualMachine.context)) {
            return false;
        }
        if (!hasElements(count)) {
            return false;
        }
        cost += constructs ? 0 : 1;
        calleeBytes += bytes;
        Closure own = closure == UNASSIGNED ? null : (Closure) deferred.get(~closure);
        int receiver = stack[base + 1];
        int target = own == null ? stack[base] : own.model;
        boolean stable = own != null || isFixed(method, target);
        boolean exists = receiver >= 0;
        if (!exists && !constructs && !function.isArrow() && !isObjectLiteral(receiver)) {
            return false;
        }
        // The function alone decides about the receiver of a plain call and of an arrow function.
        boolean bound = !constructs && (function.isArrow() || exists
                && (function.isStrict() ? graph.get(receiver).literal == JSUndefined.INSTANCE : isNullish(receiver)));
        // Sloppy code sees the wrapper object of a primitive.
        boolean sloppy = !bound && exists && !function.isStrict();
        if (sloppy && !(sample(receiver) instanceof JSObject)) {
            return false;
        }
        if (stable && method != null) {
            target = inputMethod(new InlinedFunction.Method(method.receiver, method.atom, caches));
        } else if (method != null) {
            target = readField(method.receiver, method.atom);
            if (target == UNASSIGNED) {
                return false;
            }
            sp--;
        }
        if (!stable) {
            int first = method != null && function.getCaptureSourceInfos() != null && isInherited(method)
                    ? inputFirstMethod(method, function)
                    : UNASSIGNED;
            if (first == UNASSIGNED) {
                emitCheck(target, builtin != null ? builtin : template);
                target = stack[--sp];
            } else {
                emitCall(target, ValueLoopGraph.Kind.OTHER, first).intrinsic = InlinedFunction.Same.FUNCTION;
                sp--;
                target = first;
                stable = true;
            }
        }
        if (sloppy && !(stable && method != null && isStable(method.receiver))) {
            emitCheck(receiver, null);
            receiver = stack[--sp];
        }
        InlinedFunction inlined = find(template, builtin, target, constructs, !stable, depth);
        input(new ValueLoop.Variable(ValueLoop.Source.FUNCTION, 0, inlined.key), UNASSIGNED, inlined);
        int created = builtin == null ? UNASSIGNED : prepare(builtin, receiver, stack[base + 2]);

        Region outer = region();
        boolean outerCertain = certain;
        int size = bindings.length;
        int parameters = StackFrame.positionalParameterCount(function);
        if (bound) {
            receiver = own != null ? own.receiver : UNASSIGNED;
        }
        call = new Call(call, inlined, function, target, own, construction, constructs || receiver != UNASSIGNED, depth,
                base, size, size + callee.getLocalCount(), count, parameters, graph.merge());
        code = callee;
        caches = template.caches;
        merges = new TreeMap<>();
        certainEntry = certain;
        body = UNASSIGNED;
        end = callee.getLength();
        firstLocal = size;
        locals = callee.getLocalCount();
        loops = LoopCode.findLoops(callee, 0, end, UNASSIGNED);
        entered = UNASSIGNED;
        settledBeforeRepeat = settled;
        bindings = Arrays.copyOf(bindings, size + locals + count + 3);
        bindings[call.closure()] = closure;
        bindings[call.receiver()] = receiver;
        bindings[call.initialized()] = graph
                .literal(JSBoolean.valueOf(!constructs || !function.isDerivedConstructor()));
        int missing = graph.literal(JSUndefined.INSTANCE);
        for (int i = 0; i < locals; i++) {
            bindings[size + i] = i < Math.min(count, parameters) ? stack[base + 2 + i] : missing;
        }
        System.arraycopy(stack, base + 2, bindings, size + locals, count);
        if (created != UNASSIGNED) {
            bindings[size + BuiltinCode.RESULT] = created;
        }
        if (function.getSelfLocalIndex() >= 0 && function.getSelfLocalIndex() < locals) {
            bindings[size + function.getSelfLocalIndex()] = own == null ? target : closure;
        }
        sp = base;
        first = pc = 0;
        decodeUntil(end);
        closeLoops(Integer.MAX_VALUE);
        ValueLoopGraph.Merge result = call.result;
        restore(outer);
        if (reachable) {
            bindings = Arrays.copyOf(bindings, size);
        } else if (!result.edges.isEmpty()) {
            enter(result);
            certain &= outerCertain;
        }
        return true;
    }

    /**
     * Handlers run most calls, indexed reads, divisions and uncached names. Each of them owes one interrupt count.
     *
     * @return whether the plan covers the instruction. The interpreter runs the iterations that reach any other.
     */
    private boolean decodeInstruction(Opcode opcode, int operand) {
        switch (opcode) {
            case CLOSE_LOC -> {
                // The closures keep the variable. The local goes on as another one with the same value.
                int local = code.readU16(operand);
                detach(local);
                if (call == null) {
                    // The step of the loop or a break can leave a closure with the variable of the next iteration.
                    graph.input(new ValueLoop.Variable(ValueLoop.Source.UNSHARED, local), UNASSIGNED, true, null, true);
                }
                return true;
            }
            case FCLOSURE -> {
                cost++;
                return decodeClosure(code.readI32(operand));
            }
            case SET_LOC_UNINITIALIZED -> {
                int local = code.readU16(operand);
                if (call != null) {
                    // The scope starts with another variable than the one that a closure may have captured before.
                    detach(local);
                    return writeLocal(local, UNASSIGNED);
                }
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
                return pushKnown(readLocal(code.readU16(operand)));
            }
            case GET_LOC8 -> {
                cost++;
                return pushKnown(readLocal(code.readU8(operand)));
            }
            case PUT_LOC, PUT_LOC_CHECK, SET_LOC, SET_LOC_CHECK -> {
                int local = code.readU16(operand);
                boolean checks = opcode == Opcode.PUT_LOC_CHECK || opcode == Opcode.SET_LOC_CHECK;
                if (sp > 0) {
                    materialize(sp - 1);
                }
                // A variable from outside of the body needs the object itself. Any other local can keep the literal.
                boolean literal = sp > 0 && isVirtual(stack[sp - 1]) && (call != null || fresh.get(local));
                if (!literal && !hasValues(1) || checks && !testLocal(local) || !writeLocal(local, stack[sp - 1])) {
                    return false;
                }
                sp -= opcode == Opcode.PUT_LOC || opcode == Opcode.PUT_LOC_CHECK ? 1 : 0;
                return true;
            }
            case GET_ARG -> {
                cost++;
                return pushKnown(readArgument(code.readU16(operand)));
            }
            case PUT_ARG -> {
                cost++;
                return hasElements(1) && writeArgument(code.readU16(operand), stack[--sp]);
            }
            case REST -> {
                cost++;
                return call != null && collectArguments(code.readU16(operand), false);
            }
            case AWAIT -> {
                // Stack: value -> value. A plan with deferred effects could still have a promise reaction to link.
                // Keep the operand in its register and guard the turn at the point of the await, even for a constant.
                if (general || call != null || !hasValues(1)) {
                    return false;
                }
                cost++;
                emitCall(graph.literal(JSUndefined.INSTANCE), ValueLoopGraph.Kind.OTHER,
                        stack[sp - 1]).intrinsic = InlinedFunction.Await.PRIMITIVE;
                sp--;
                return true;
            }
            case SPECIAL_OBJECT -> {
                cost++;
                if (code.readU8(operand) == BytecodeOperands.SPECIAL_OBJECT_NULL_PROTOTYPE) {
                    return defer(new ObjectLiteral(new JSPropertyKey[0], new int[0], ObjectLiteral.NO_PROTOTYPE, null));
                }
                return call != null && decodeSpecialObject(code.readU8(operand));
            }
            case PUSH_THIS -> {
                return pushKnown(readThis());
            }
            case GET_VAR_REF, GET_VAR_REF_CHECK -> {
                return pushKnown(read(ValueLoop.Source.CAPTURE, code.readU16(operand)));
            }
            case PUT_VAR_REF, PUT_VAR_REF_CHECK -> {
                return assign(ValueLoop.Source.CAPTURE, code.readU16(operand), true);
            }
            case SET_VAR_REF -> {
                cost++;
                return assign(ValueLoop.Source.CAPTURE, code.readU16(operand), false);
            }
            case GET_VAR, GET_VAR_UNDEF -> {
                return pushKnown(read(ValueLoop.Source.GLOBAL, code.readI32(operand)));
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
                        && pushKnown(read(ValueLoop.Source.GLOBAL, reference.atom));
            }
            case PUT_REF_VALUE -> {
                // Stack: reference value -> empty.
                return hasValues(1) && isReference(1)
                        && assign(ValueLoop.Source.GLOBAL, ((Reference) deferred.get(~stack[sp - 2])).atom, true)
                        && --sp >= 0;
            }
            case INSERT3, PERM4 -> {
                // Stack: reference value -> value reference value, or reference old new -> old reference new.
                boolean insert = opcode == Opcode.INSERT3;
                cost++;
                if (!insert && sp > 3 && !isReference(2)) {
                    // Stack: array index old new -> old array index new.
                    return rotate(sp - 4, sp - 2);
                }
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
                if (call == null) {
                    leave(true);
                    return true;
                }
                if (opcode == Opcode.RETURN ? sp <= call.depth : !push(graph.literal(JSUndefined.INSTANCE))) {
                    return false;
                }
                if (call.function.createsArray()) {
                    emitCall(stack[sp - 1], ValueLoopGraph.Kind.OTHER).intrinsic = ArrayOperation.PUBLISH_RESULT;
                    sp--;
                }
                return returnValue();
            }
            case SWAP -> {
                if (sp < 2 || !isMovable(stack[sp - 1]) || !isMovable(stack[sp - 2])) {
                    return false;
                }
                int value = stack[sp - 1];
                stack[sp - 1] = stack[sp - 2];
                stack[sp - 2] = value;
                return true;
            }
            case ROT3L -> {
                // Stack: value reference -> reference value. The reference of a global takes two slots.
                cost++;
                if (!isReference(0)) {
                    // Stack: object old new -> old new object.
                    return sp > 2 && rotate(sp - 3, sp - 2) && rotate(sp - 2, sp - 1);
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
                JSNativeCallback.Pure step = BuiltinCode.findStep(constant);
                if (step != null) {
                    return defer(step);
                }
                if (constant instanceof JSSymbol name) {
                    cost++;
                    return isBound(name) && defer(new PrivateName(JSPropertyKey.fromSymbol(name)));
                }
                // An array is the first argument of a tagged template, which is the same one each time.
                return (constant instanceof JSArray || constant instanceof JSNumber || constant instanceof JSString)
                        && push(graph.literal(constant));
            }
            case REGEXP -> {
                cost++;
                RegExpCreation creation = new RegExpCreation((JSRegExp) code.getConstants()[code.readI32(operand)]);
                emitCall(graph.literal(JSUndefined.INSTANCE), ValueLoopGraph.Kind.OTHER).intrinsic = creation;
                graph.get(stack[sp - 1]).uniform = true;
                setSample(stack[sp - 1], creation.call(frame.virtualMachine.context, JSUndefined.INSTANCE));
                return true;
            }
            case UNDEFINED -> {
                return push(graph.literal(JSUndefined.INSTANCE));
            }
            case NULL -> {
                return push(graph.literal(JSNull.INSTANCE));
            }
            case PUSH_FALSE, PUSH_TRUE -> {
                return push(graph.literal(JSBoolean.valueOf(opcode == Opcode.PUSH_TRUE)));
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
                return arithmetic(opcode == Opcode.DIV ? ValueLoop.DIV : ValueLoop.MOD);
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
            case SHR -> {
                cost++;
                return arithmetic(ValueLoop.SHR);
            }
            case POW -> {
                cost++;
                if (sp < 2) {
                    return false;
                }
                int exponent = operand(stack[--sp]);
                int power = operand(stack[--sp]);
                return power != UNASSIGNED && exponent != UNASSIGNED && evaluate(MathObject.POW, power, exponent);
            }
            case NEG -> {
                cost++;
                return push(graph.literal(JSNumber.of(-1))) && arithmetic(ValueLoop.MUL);
            }
            case NOT -> {
                cost++;
                return push(graph.literal(JSNumber.of(-1))) && arithmetic(ValueLoop.XOR);
            }
            case PLUS -> {
                cost++;
                if (!hasValues(1)) {
                    return false;
                }
                if (sample(stack[sp - 1]) instanceof JSString text && !graph.get(stack[sp - 1]).unboxed) {
                    emitCall(stack[--sp], ValueLoopGraph.Kind.NUMBER).intrinsic = InlinedFunction.TO_NUMBER;
                    setSample(stack[sp - 1], JSNumber.of(JSTypeConversions.toUnboxedNumber(text)));
                    return true;
                }
                return pushKnown(number(stack[--sp]));
            }
            case INC_LOC, DEC_LOC -> {
                int local = code.readU8(operand);
                if (!pushKnown(readLocal(local))) {
                    return false;
                }
                push(graph.literal(JSNumber.of(opcode == Opcode.INC_LOC ? 1 : -1)));
                reserveStack();
                return arithmetic(ValueLoop.ADD) && writeLocal(local, stack[--sp]);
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
                cost += opcode == Opcode.POST_DEC ? 1 : 0;
                stack[sp - 1] = number;
                push(number);
                return push(graph.literal(JSNumber.of(opcode == Opcode.POST_INC ? 1 : -1)))
                        && arithmetic(ValueLoop.ADD);
            }
            case INC, DEC -> {
                return push(graph.literal(JSNumber.of(opcode == Opcode.INC ? 1 : -1))) && arithmetic(ValueLoop.ADD);
            }
            case LT, LTE, GT, GTE -> {
                if (!hasValues(2)) {
                    return false;
                }
                if (sample(stack[sp - 1]) instanceof JSString && sample(stack[sp - 2]) instanceof JSString) {
                    return compareTexts(opcode);
                }
                int right = number(stack[--sp]);
                int left = number(stack[--sp]);
                int test = opcode == Opcode.LT || opcode == Opcode.GT
                        ? BranchingValueLoop.LESS
                        : BranchingValueLoop.LESS_EQUAL;
                return opcode == Opcode.LT || opcode == Opcode.LTE
                        ? compare(test, left, right, true)
                        : compare(test, right, left, true);
            }
            case STRICT_EQ, STRICT_NEQ -> {
                if (sp > 1 && isDifferent(stack[sp - 1], stack[sp - 2])) {
                    sp -= 2;
                    return push(graph.literal(JSBoolean.valueOf(opcode == Opcode.STRICT_NEQ)));
                }
                if (!hasValues(2)) {
                    return false;
                }
                int right = stack[--sp];
                int left = stack[--sp];
                return compare(BranchingValueLoop.SAME, left, right, opcode == Opcode.STRICT_EQ);
            }
            case EQ, NEQ -> {
                cost++;
                return hasValues(2) && decodeLooseEquality(opcode == Opcode.EQ);
            }
            case IS_UNDEFINED -> {
                if (sp > 0 && isVirtual(stack[sp - 1])) {
                    cost++;
                    stack[sp - 1] = graph.literal(JSBoolean.FALSE);
                    return true;
                }
                if (!hasValues(1)) {
                    return false;
                }
                cost++;
                return compare(BranchingValueLoop.SAME, stack[--sp], graph.literal(JSUndefined.INSTANCE), true);
            }
            case IS_UNDEFINED_OR_NULL -> {
                if (sp > 0 && stack[sp - 1] < 0 && deferred.get(~stack[sp - 1]) instanceof Name name) {
                    // A for...in loop ends with undefined in place of a name.
                    cost++;
                    sp--;
                    return compare(BranchingValueLoop.LESS, name.index, name.count, false);
                }
                if (sp > 0 && isVirtual(stack[sp - 1])) {
                    cost++;
                    stack[sp - 1] = graph.literal(JSBoolean.FALSE);
                    return true;
                }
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
                return branch(opcode == Opcode.IF_TRUE, pc + code.readI32(operand));
            }
            case GOTO -> {
                jump(pc + code.readI32(operand));
                return true;
            }
            case CATCH -> {
                cost++;
                return defer(new Handler(operand - 1));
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
                if (sp == 0 || !(deferred.get(~stack[sp - 1]) instanceof Handler)) {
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
                int atom = code.readI32(operand);
                if (sp > 0 && isLiteral(stack[sp - 1]) && "length".equals(code.getAtom(atom))) {
                    cost++;
                    return push(graph.literal(JSNumber.of(((Literal) deferred.get(~stack[--sp])).elements.length)));
                }
                if (!createIfHidden(caches.getPropertyKey(atom))) {
                    return false;
                }
                int property = findProperty(caches.getPropertyKey(atom));
                if (property != UNASSIGNED) {
                    stack[sp - 1] = property;
                    return true;
                }
                if (isInstance(sp - 1)) {
                    return readInherited(stack[--sp], atom);
                }
                if (!hasValues(1)) {
                    return false;
                }
                int receiver = stack[--sp];
                if ("length".equals(code.getAtom(atom))) {
                    cost++;
                    if (!separate(receiver)) {
                        return false;
                    }
                    emit(ValueLoop.LENGTH, receiver, UNASSIGNED, ValueLoopGraph.Kind.NUMBER);
                    return true;
                }
                return readField(receiver, atom) != UNASSIGNED;
            }
            case GET_FIELD2 -> {
                int atom = code.readI32(operand);
                if (!createIfHidden(caches.getPropertyKey(atom))) {
                    return false;
                }
                if (pc >= end || code.readOpcode(pc) != OpcodeCodes.SWAP) {
                    // Stack: object -> object value. An assignment reads the property first, and an optional call tests
                    // it.
                    int property = findProperty(caches.getPropertyKey(atom));
                    if (property != UNASSIGNED) {
                        return push(property);
                    }
                    if (isInstance(sp - 1)) {
                        return readInherited(stack[sp - 1], atom);
                    }
                    return hasValues(1) && !"length".equals(code.getAtom(atom))
                            && readField(stack[sp - 1], atom) != UNASSIGNED;
                }
                // Look the method up at the call, which ends the path if a store under the name has come before it.
                ObjectLiteral literal = sp > 0 && isObjectLiteral(stack[sp - 1])
                        ? (ObjectLiteral) deferred.get(~stack[sp - 1])
                        : null;
                boolean owns = literal != null && literal.find(caches.getPropertyKey(atom)) >= 0;
                return (literal != null || isForwarding(atom) || hasValues(1))
                        && (owns || !assignedGlobals.contains(code.getAtom(atom)))
                        && defer(new Lookup(stack[sp - 1], atom));
            }
            case PUT_FIELD -> {
                return storeValue(code.readI32(operand));
            }
            case DEFINE_FIELD -> {
                // Stack: object value -> object.
                if (sp < 2 || !isObjectLiteral(stack[sp - 2])
                        || !define(sp - 2, caches.getPropertyKey(code.readI32(operand)), sp - 1)) {
                    return false;
                }
                sp--;
                return true;
            }
            case DEFINE_PRIVATE_FIELD -> {
                // Stack: object name value -> object. An object gets a private field only once.
                cost++;
                if (sp < 3 || !isObjectLiteral(stack[sp - 3]) || stack[sp - 2] >= 0
                        || !(deferred.get(~stack[sp - 2]) instanceof PrivateName name)
                        || ((ObjectLiteral) deferred.get(~stack[sp - 3])).find(name.key) >= 0
                        || !define(sp - 3, name.key, sp - 1)) {
                    return false;
                }
                sp -= 2;
                return true;
            }
            case GET_PRIVATE_FIELD -> {
                // Stack: object name -> value.
                cost++;
                if (sp < 2 || stack[--sp] >= 0 || !(deferred.get(~stack[sp]) instanceof PrivateName name)) {
                    return false;
                }
                return readPrivate(stack[--sp], name.key);
            }
            case PUT_PRIVATE_FIELD -> {
                // Stack: object value name -> value.
                cost++;
                if (sp < 3 || stack[--sp] >= 0 || !(deferred.get(~stack[sp]) instanceof PrivateName name)) {
                    return false;
                }
                if (!isObjectLiteral(stack[sp - 2])) {
                    return hasValues(2) && storeField(stack[sp - 2], name.key, UNASSIGNED, stack[sp - 1])
                            && (stack[sp - 2] = stack[sp - 1]) >= 0 && --sp >= 0;
                }
                if (((ObjectLiteral) deferred.get(~stack[sp - 2])).find(name.key) < 0
                        || !define(sp - 2, name.key, sp - 1)) {
                    return false;
                }
                stack[sp - 2] = stack[sp - 1];
                sp--;
                return true;
            }
            case OBJECT -> {
                cost++;
                return defer(new ObjectLiteral(new JSPropertyKey[0], new int[0], UNASSIGNED, null));
            }
            case COPY_DATA_PROPERTIES -> {
                cost++;
                return copyProperties(code.readI32(operand));
            }
            case DELETE -> {
                cost++;
                return delete();
            }
            case IN -> {
                // Stack: key object -> boolean.
                if (!hasValues(2)) {
                    return false;
                }
                cost++;
                return testProperty();
            }
            case PUT_ARRAY_EL -> {
                cost++;
                return hasValues(3) && storeElement();
            }
            case GET_ARRAY_EL3 -> {
                // Stack: array index -> array index value.
                if (!hasValues(2)) {
                    return false;
                }
                cost++;
                return readElement(stack[sp - 2], stack[sp - 1]);
            }
            case GET_ARRAY_EL -> {
                if (sp > 1 && isLiteral(stack[sp - 2])) {
                    int element = findElement((Literal) deferred.get(~stack[sp - 2]), stack[sp - 1]);
                    if (element != UNASSIGNED) {
                        cost++;
                        sp -= 2;
                        return push(element);
                    }
                }
                if (sp > 1 && isObjectLiteral(stack[sp - 2]) && stack[sp - 1] >= 0
                        && graph.get(stack[sp - 1]).literal instanceof JSNumber number) {
                    ObjectLiteral literal = (ObjectLiteral) deferred.get(~stack[sp - 2]);
                    int index = JSPropertyKey.toIndex(number);
                    int element = index < 0 ? UNASSIGNED : literal.find(JSPropertyKey.fromIndex(index));
                    if (element >= 0) {
                        cost++;
                        sp -= 2;
                        return push(literal.values[element]);
                    }
                }
                if (!hasValues(2)) {
                    return false;
                }
                cost++;
                int key = stack[--sp];
                return readElement(stack[--sp], key);
            }
            case TO_PROPKEY -> {
                // A template literal converts a value before it concatenates it, which only matters for an object.
                cost++;
                return hasValues(1) && isConcatenated();
            }
            case CALL, CALL_METHOD -> {
                return decodeCall(code.readU16(operand));
            }
            case CALL_CONSTRUCTOR -> {
                return decodeConstruct(code.readU16(operand));
            }
            case GET_SUPER -> {
                // Stack: function -> parent.
                cost++;
                if (call == null || call.construction == null || sp == 0 || stack[sp - 1] != call.callee) {
                    return false;
                }
                sp--;
                return push(inputParent());
            }
            case INIT_CTOR -> {
                cost++;
                return decodeSuper();
            }
            case APPLY -> {
                cost++;
                return code.readU16(operand) == 0 && decodeApply();
            }
            case ARRAY_FROM -> {
                int count = code.readU16(operand);
                cost++;
                if (!hasElements(count)) {
                    return false;
                }
                sp -= count;
                return defer(new Literal(Arrays.copyOfRange(stack, sp, sp + count), false));
            }
            case APPEND, DEFINE_ARRAY_EL -> {
                cost++;
                return append(opcode == Opcode.APPEND);
            }
            case TO_OBJECT -> {
                cost++;
                if (sp > 0 && isObjectLiteral(stack[sp - 1])) {
                    return true;
                }
                if (!hasValues(1) || graph.get(stack[sp - 1]).isPrimitive()) {
                    return false;
                }
                emitCheck(stack[--sp], null);
                return true;
            }
            case FOR_IN_START -> {
                return startEnumeration();
            }
            case FOR_IN_NEXT -> {
                return takeName();
            }
            case FOR_OF_START -> {
                return startPattern();
            }
            case FOR_OF_NEXT -> {
                return operand - 1 == body && values != null ? takeNext() : takeItem(code.readU8(operand));
            }
            case ITERATOR_CLOSE -> {
                if (call == null && values != null && !hasPattern()) {
                    // The loop closes its own iterator before a return, or before it goes on with an outer loop.
                    leave(true);
                    return true;
                }
                // Stack: iterator next close -> empty. An array iterator has no method to call here. A pattern without
                // a step has not found out whether its source is an array.
                sp -= NumericLoop.Iteration.RECORD_SIZE;
                return isPattern(sp) && (!(deferred.get(~stack[sp]) instanceof Pattern pattern)
                        || isLiteral(pattern.source) || pattern.index != 0);
            }
            case DUP -> {
                return sp > 0 && isCopyable(stack[sp - 1]) && push(stack[sp - 1]);
            }
            case DROP -> {
                return sp > 0 && (isCopyable(stack[sp - 1]) || deferred.get(~stack[sp - 1]) == Marker.DONE
                        || deferred.get(~stack[sp - 1]) instanceof Enumerator) && --sp >= 0;
            }
            default -> {
                return false;
            }
        }
    }

    /**
     * Stack: callee collection -> iterator. The next instruction iterates the iterator, and the plan does without it.
     */
    private boolean decodeIteration(JSNativeCallback callback, CollectionIteration iteration, Lookup method, int base) {
        boolean loops = code.readOpcode(pc) == Opcode.FOR_OF_START.getCode();
        if (!hasValues(1) || !findsMethod(method, callback)) {
            return false;
        }
        int source = stack[base + 1];
        sp = base;
        return loops
                ? startTraversal(iteration, source, false)
                : defer(new CollectionIterator(iteration, source, false));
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

    /**
     * Stack: callee receiver argument... -> result. Compute a built-in function of numbers in the plan itself, like an
     * operator. Each batch makes sure once that the call still finds this function, and checks for an interrupt once
     * instead of for each call.
     *
     * @return false, with the stack as it is, when the plan has to call the function
     */
    private boolean decodeNumberFunction(JSNativeCallback.Pure callback, Lookup method, int base, int[] arguments) {
        NumberFunction function = callback.numberFunction();
        if (function == null || !function.accepts(arguments.length) || !isFixed(method, stack[base])) {
            return false;
        }
        ValueLoop.Variable variable = new ValueLoop.Variable(ValueLoop.Source.BUILTIN, 0,
                new InlinedFunction.Builtin.Name(graph.variableOf(method == null ? stack[base] : method.receiver),
                        method == null ? null : code.getAtom(method.atom)));
        if (graph.isDoubtful(variable)) {
            // The loop has met other functions here. A step that calls them finds one for each batch.
            return false;
        }
        if (function.operation() instanceof RandomNumbers) {
            if (!general) {
                return needGeneralPlan();
            }
            if (generator != null && generator != function.operation()) {
                return false;
            }
            generator = (RandomNumbers) function.operation();
        }
        int[] operands = function.folds() ? arguments : Arrays.copyOf(arguments, function.form().arity);
        for (int operand : operands) {
            if (!expectsNumber(callback, operand)) {
                return false;
            }
        }
        expectsNumbers |= callback instanceof JSNativeCallback.Primitive
                && Arrays.stream(operands).anyMatch(operand -> !graph.get(operand).unboxed);
        int target = method == null
                ? stack[base]
                : inputMethod(new InlinedFunction.Method(method.receiver, method.atom, caches));
        input(variable, UNASSIGNED, new InlinedFunction.Builtin(target, callback));
        sp = base;
        return evaluate(callback, operands);
    }

    /** Stack: callee receiver argument... -> number. Read a number from the receiver without a call. */
    private boolean decodeNumberMethod(JSNativeCallback.Pure callback, Lookup method, int base, int[] arguments) {
        NumberMethod read = callback.numberMethod();
        if (read == null || arguments.length < read.arity()
                || read.arity() > 0 && !expectsNumber(callback, arguments[0])) {
            return false;
        }
        Boolean option = decodeOption(read.arity(), arguments, read.truthy() != null);
        if (option == null || callback.contract() == JSNativeCallback.Contract.SCANNING && !separate(method.receiver)
                || !findsMethod(method, callback)) {
            return false;
        }
        int[] operands = Arrays.copyOf(arguments, read.arity());
        for (int i = 0; i < operands.length; i++) {
            operands[i] = number(operands[i]);
        }
        sp = base;
        ValueLoopGraph.Operation call = emitCall(method.receiver, ValueLoopGraph.Kind.NUMBER, operands);
        call.intrinsic = read.select(option);
        JSValue receiver = sample(method.receiver);
        JSValue operand = operands.length == 0 ? JSUndefined.INSTANCE : sample(operands[0]);
        if (receiver != null && operand != null) {
            setSample(stack[sp - 1], call.intrinsic.evaluate(frame.virtualMachine.context, receiver, operands.length,
                    operand, JSUndefined.INSTANCE));
        }
        return true;
    }

    /** Stack: callee receiver place number option... -> undefined. Store a number in the receiver without a call. */
    private boolean decodeNumberStore(JSNativeCallback.Direct callback, Lookup method, int base, int[] arguments) {
        if (!general) {
            return needGeneralPlan();
        }
        if (arguments.length < 2 || !mayBeNumber(sample(arguments[0])) || !mayBeNumber(sample(arguments[1]))
                || !canStore()) {
            return false;
        }
        NumberStore store = callback.numberStore();
        int place = number(arguments[0]);
        int number = number(arguments[1]);
        Boolean option = decodeOption(2, arguments, store.truthy() != null);
        if (place == UNASSIGNED || number == UNASSIGNED || option == null || !findsMethod(method, callback)) {
            return false;
        }
        store(GeneralValueLoop.PUT_ELEMENT, method.receiver, place, number).intrinsic = store.select(option);
        if (!logs) {
            // Elements of other views can have some of the bytes.
            stores = stores.withElement(method.receiver, UNASSIGNED, UNASSIGNED);
        }
        sp = base;
        return push(graph.literal(JSUndefined.INSTANCE));
    }

    /**
     * Whether an argument that only turns something on is truthy. The plan relies on the answer that it has now, so an
     * iteration with another one needs the interpreter.
     *
     * @param matters
     *            whether the function looks at the argument
     * @return null when the plan cannot tell
     */
    private Boolean decodeOption(int index, int[] arguments, boolean matters) {
        if (!matters || arguments.length <= index) {
            return false;
        }
        int option = arguments[index];
        JSValue known = sample(option);
        if (known == null || graph.get(option).unboxed && graph.get(option).literal == null) {
            return null;
        }
        boolean truthy = Interpreter.truthy(known);
        if (graph.get(option).literal == null) {
            emitCall(option, ValueLoopGraph.Kind.OTHER).intrinsic = truthy
                    ? InlinedFunction.ValueCheck.TRUTHY
                    : InlinedFunction.ValueCheck.FALSY;
            sp--;
        }
        return truthy;
    }

    /** Stack: empty -> object. What a function finds out about its own call. */
    private boolean decodeSpecialObject(int type) {
        JSBytecodeFunction function = call.target;
        return switch (type) {
            case BytecodeOperands.SPECIAL_OBJECT_ARGUMENTS, BytecodeOperands.SPECIAL_OBJECT_MAPPED_ARGUMENTS -> {
                // The elements of a mapped object change with the parameters.
                call.mapsArguments = !function.isStrict() && !function.hasParameterExpressions();
                yield !function.isArrow() && collectArguments(0, true);
            }
            case BytecodeOperands.SPECIAL_OBJECT_NEW_TARGET -> !function.isArrow() && push(
                    call.construction == null ? graph.literal(JSUndefined.INSTANCE) : call.construction.constructor);
            case BytecodeOperands.SPECIAL_OBJECT_THIS_FUNCTION -> call.construction != null && push(call.callee);
            default -> false;
        };
    }

    /** Stack: step receiver argument... -> result. Do what the code of a built-in cannot do with instructions. */
    private boolean decodeStep(JSNativeCallback.Pure step, int base, int count) {
        if (!hasValues(count + 1)) {
            return false;
        }
        int receiver = stack[base + 1];
        int[] arguments = Arrays.copyOfRange(stack, base + 2, sp);
        cost++;
        if (step instanceof JSNativeCallback.Change change) {
            return decodeChange(change, null, base, arguments);
        }
        if (step == SortStep.COPY && !separate(receiver)) {
            return false;
        }
        sp = base;
        emitCall(receiver, ValueLoopGraph.Kind.OTHER, arguments).intrinsic = step;
        if (step == SortStep.COPY) {
            int copy = stack[sp - 1];
            made.set(copy);
            unshared.set(copy);
            setSample(copy, step.call(frame.virtualMachine.context, sample(receiver)));
        }
        return true;
    }

    /**
     * Stack: parent argument... count -> object, or empty -> object where a class without a constructor passes all
     * arguments on.
     */
    private boolean decodeSuper() {
        Call derived = call;
        // Where paths have met, only some of them can have called it before.
        if (derived == null || derived.construction == null || bindings[derived.initialized()] < 0
                || graph.get(bindings[derived.initialized()]).literal != JSBoolean.FALSE) {
            return false;
        }
        int count = derived.argumentCount;
        if (sp == derived.depth) {
            push(inputParent());
            for (int i = 0; i < count; i++) {
                push(bindings[derived.firstArgument + i]);
            }
        } else if (stack[sp - 1] >= 0 && graph.get(stack[sp - 1]).literal instanceof JSNumber number) {
            count = (int) number.value();
            sp--;
        } else {
            return false;
        }
        int base = sp - count - 1;
        if (base < derived.depth || stack[base] < 0 || !isStable(stack[base])
                || !decodeConstructor(derived.construction, base, count)) {
            return false;
        }
        if (reachable) {
            bindings[derived.receiver()] = stack[sp - 1];
            bindings[derived.initialized()] = graph.literal(JSBoolean.TRUE);
        }
        return true;
    }

    /** Decode until every path has reached an instruction or left the plan. */
    private void decodeUntil(int stop) {
        while (true) {
            closeLoops(pc);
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
            if (pc != entered && loops.containsKey(pc)) {
                entered = pc;
                if (!enterLoop()) {
                    leave(false);
                    continue;
                }
            }
            int operand = pc + 1;
            Opcode opcode = Opcode.decode(code.getInstructions()[pc]);
            pc += opcode.getSize();
            if (pc > end || !decodeInstruction(opcode, operand)) {
                leave(false);
            }
            reserveStack();
        }
    }

    private boolean defer(Object item) {
        deferred.add(item);
        return push(~(deferred.size() - 1));
    }

    /** Give an object literal a property, or replace the value of one. */
    private boolean define(int object, JSPropertyKey key, int value) {
        materialize(value);
        int slot = stack[value];
        ObjectLiteral literal = (ObjectLiteral) deferred.get(~stack[object]);
        // Lists of registers cannot contain one another.
        if (slot < 0 && !isVirtual(slot) || names(slot, stack[object])) {
            return false;
        }
        if (key.toArrayIndex() >= 0 && (key.toIndex() < 0 || literal.hasCopies() || literal.prototype != UNASSIGNED)) {
            // A copy can bring elements along.
            return false;
        }
        if (literal.hasCopies() && isPrivate(key)) {
            return false;
        }
        int index = literal.find(key);
        JSPropertyKey[] keys = literal.keys;
        int[] values;
        if (index >= 0) {
            values = literal.values.clone();
        } else {
            index = keys.length;
            if (index == MAX_CREATED) {
                return false;
            }
            keys = Arrays.copyOf(keys, index + 1);
            keys[index] = key;
            values = Arrays.copyOf(literal.values, index + 1);
        }
        values[index] = slot;
        deferred.add(new ObjectLiteral(keys, values, literal.prototype, literal.excluded));
        replaceAll(stack[object], ~(deferred.size() - 1));
        return true;
    }

    /** Stack: object key -> true. Only an object that does not exist yet can lose a property here. */
    private boolean delete() {
        if (sp < 2 || !isObjectLiteral(stack[sp - 2]) || stack[sp - 1] < 0
                || !(graph.get(stack[sp - 1]).literal instanceof JSString name)) {
            return false;
        }
        int object = stack[sp - 2];
        ObjectLiteral literal = (ObjectLiteral) deferred.get(~object);
        if (literal.hasCopies()) {
            return false;
        }
        int index = literal.find(JSPropertyKey.fromString(name.value()));
        if (index >= 0) {
            JSPropertyKey[] keys = new JSPropertyKey[literal.keys.length - 1];
            int[] values = new int[keys.length];
            for (int i = 0; i < keys.length; i++) {
                keys[i] = literal.keys[i < index ? i : i + 1];
                values[i] = literal.values[i < index ? i : i + 1];
            }
            deferred.add(new ObjectLiteral(keys, values, literal.prototype, null));
            replaceAll(object, ~(deferred.size() - 1));
        }
        sp -= 2;
        return push(graph.literal(JSBoolean.TRUE));
    }

    /** What the interpreter needs on its operand stack to go on here, or null if the plan does not know it. */
    private LoopNest.StackItem[] describeStack() {
        ArrayList<LoopNest.StackItem> items = new ArrayList<>();
        for (int i = 0; i < sp; i++) {
            Object item = stack[i] < 0 ? deferred.get(~stack[i]) : null;
            if (stack[i] >= 0) {
                items.add(new LoopNest.StackValue(stack[i], false));
            } else if (item instanceof Handler handler) {
                items.add(new LoopNest.Handler(handler.position));
            } else if (item instanceof Enumerator enumerator && enumerator.index >= 0) {
                items.add(new LoopNest.NamePosition(enumerator.object, enumerator.names, enumerator.index));
            } else if (item instanceof Traversal traversal && isPattern(i)) {
                items.add(new LoopNest.CollectionPosition(traversal.iteration, traversal.source, traversal.index));
                i += NumericLoop.Iteration.RECORD_SIZE - 1;
            } else if (isPattern(i)) {
                boolean literal = item instanceof Pattern;
                int array = literal ? ((Pattern) item).source : ((Cursor) item).array;
                int index = literal ? ((Pattern) item).index : ((Cursor) item).index;
                if (array < 0 || index < 0) {
                    return null;
                }
                items.add(new LoopNest.ArrayPosition(array, literal ? graph.literal(JSNumber.of(index)) : index));
                i += NumericLoop.Iteration.RECORD_SIZE - 1;
            } else {
                return null;
            }
        }
        return items.toArray(LoopNest.StackItem[]::new);
    }

    /** Let a local go on without the closures that have captured it. */
    private void detach(int local) {
        int binding = firstLocal + local;
        bindings[binding] = getValue(bindings[binding]);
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
            if (lessons != null && loops.containsKey(target)) {
                break;
            }
            Opcode opcode = Opcode.decode(code.getInstructions()[target]);
            int next = target + opcode.getSize();
            if (hops == MAX_HOPS || next > end) {
                break;
            }
            if (opcode == Opcode.GOTO) {
                int destination = next + code.readI32(target + 1);
                if (call != null && destination < pc) {
                    // The paths through the body of a loop meet at the jump that repeats it.
                    break;
                }
                target = destination;
                continue;
            }
            if (depth == 0 || stack[depth - 1] < 0) {
                break;
            }
            if (opcode == Opcode.DROP) {
                depth--;
                target = next;
                continue;
            }
            JSValue literal = graph.get(stack[depth - 1]).literal;
            if (opcode != Opcode.IF_FALSE && opcode != Opcode.IF_TRUE || literal == null && stack[depth - 1] != known) {
                break;
            }
            boolean value = literal == null ? truth : Interpreter.truthy(literal);
            depth--;
            target = value == (opcode == Opcode.IF_TRUE) ? next + code.readI32(target + 1) : next;
        }
        ValueLoopGraph.Merge merge = null;
        ActiveLoop loop = findActiveLoop(target);
        if (loop != null) {
            merge = loop.loop.merge;
        } else if (target == end) {
            merge = depth == 0 && call == null && !leavesCells() ? graph.end() : null;
        } else if (target >= pc && target < end) {
            merge = merges.computeIfAbsent(target, key -> graph.merge());
        }
        boolean ends = call == null && (target > end || target < body);
        ValueLoopGraph.Edge edge = new ValueLoopGraph.Edge(merge, ends, conditional, Arrays.copyOf(stack, depth),
                bindings.clone(), stores, block, cost);
        if (merge != null) {
            merge.edges.add(edge);
        }
        return edge;
    }

    /**
     * What a literal or a closure consists of. A pattern has its source and a cell its value. Anything else has no
     * elements.
     */
    private int[] elements(int slot) {
        Object item = slot < UNASSIGNED ? deferred.get(~slot) : null;
        if (item instanceof Closure closure) {
            return closure.cells;
        }
        if (item instanceof BoundFunction function) {
            return function.values;
        }
        if (item instanceof Cell cell) {
            return new int[]{cell.value};
        }
        return item instanceof ObjectLiteral object
                ? object.values
                : item instanceof Literal literal
                        ? literal.elements
                        : item instanceof Pattern pattern ? new int[]{pattern.source} : new int[0];
    }

    /** Push the result of a new operation. */
    private ValueLoopGraph.Operation emit(int opcode, int left, int right, ValueLoopGraph.Kind kind) {
        int output = graph.add(new ValueLoopGraph.Register(kind, null, block));
        push(output);
        ValueLoopGraph.Operation operation = new ValueLoopGraph.Operation(opcode, left, right, output, block, cost);
        operation.caches = caches;
        operation.expected = opcode == ValueLoop.ELEMENT && caches.skipsHoles();
        return graph.add(operation);
    }

    private ValueLoopGraph.Operation emitCall(int receiver, ValueLoopGraph.Kind kind, int... arguments) {
        ValueLoopGraph.Operation call = emit(ValueLoop.CALL, receiver, UNASSIGNED, kind);
        call.arguments = arguments;
        call.site = callCount++;
        return call;
    }

    /**
     * Push a value that has passed a check.
     *
     * @param code
     *            the {@link FunctionCheck#code() code} that the value has as a function, or null when it only needs to
     *            be an object
     */
    private void emitCheck(int value, Object code) {
        emitCall(value, ValueLoopGraph.Kind.OTHER).intrinsic = code == null
                ? InlinedFunction.ValueCheck.OBJECT
                : new FunctionCheck(code);
        setSample(stack[sp - 1], sample(value));
    }

    /**
     * Leave the iterations in which a store into one array can change what a read from another one gives.
     *
     * @param apart
     *            whether the indices are known to differ, so that both can be the same array
     */
    private void emitDistinct(int array, int other, boolean apart) {
        ValueLoopGraph.Operation operation = new ValueLoopGraph.Operation(GeneralValueLoop.DISTINCT, array, other,
                UNASSIGNED, block, cost);
        operation.expected = apart;
        graph.add(operation);
    }

    /** Continue with what the paths to an instruction have in common, and a register for each value that differs. */
    private void enter(ValueLoopGraph.Merge merge) {
        ValueLoopGraph.Edge first = merge.edges.get(0);
        block = merge.edges.size() > 1 || first.conditional ? ++blockCount : first.block;
        certain = certainEntry && merges.isEmpty() && graph.end().edges.isEmpty()
                && (call == null || call.result.edges.isEmpty());
        guards.clear();
        sp = first.stack.length;
        System.arraycopy(first.stack, 0, stack, 0, sp);
        bindings = first.bindings.clone();
        cost = first.cost;
        stores = first.stores;
        for (ValueLoopGraph.Edge edge : merge.edges) {
            stores = stores.merge(edge.stores);
            cost = Math.max(cost, edge.cost);
            merge.exit |= edge.stack.length != sp;
        }
        if (merge.edges.size() > 1 && !merge.exit) {
            createDifferent(merge);
            joined.clear();
            joinVariables(merge);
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
        beginBlock();
    }

    /**
     * Come to the header of a loop inside of the loop, or of one in an inlined function. Every variable that the loop
     * assigns gets a register that each way to the header gives a value. The others keep what they have.
     *
     * @return false when the plan cannot contain the loop
     */
    private boolean enterLoop() {
        boolean commits = call == null;
        if (lessons == null) {
            if (commits || isEndless()) {
                doubts.noteInnerLoop();
            }
            // The iterations that do not repeat the loop can have a plan nevertheless.
            return true;
        }
        if (!commits && !isEndless()) {
            return true;
        }
        int last = loops.get(pc);
        BitSet skipped = new BitSet();
        findScopedLocals(pc, last).stream().forEach(local -> skipped.set(firstLocal + local));
        BitSet changing = findChanging(last);
        changing.andNot(skipped);
        for (int i = 0; i < bindings.length; i++) {
            if (isCell(bindings[i]) && !isShared(Arrays.copyOf(stack, sp), bindings, i, skipped)) {
                // The closures that have captured the variable have come to their end.
                bindings[i] = getValue(bindings[i]);
            }
        }
        if (!settleState(commits, changing, skipped)) {
            return false;
        }
        int[] outerBindings = bindings.clone();
        ArrayList<Integer> places = new ArrayList<>();
        ArrayList<Integer> parameters = new ArrayList<>();
        ArrayList<Integer> arguments = new ArrayList<>();
        for (int i = changing.nextSetBit(0); i >= 0; i = changing.nextSetBit(i + 1)) {
            boolean cell = isCell(bindings[i]);
            int value = cell ? getValue(bindings[i]) : i >= homes.size() ? bindings[i] : findValue(i);
            if (value < 0) {
                if (commits && (bindings[i] == UNASSIGNED || isReadLater(i))) {
                    return false;
                }
                skipped.set(i);
                continue;
            }
            JSValue sample = sample(value);
            boolean number = graph.get(value).isNumeric() && mayBeNumber(sample);
            places.add(i);
            arguments.add(value);
            parameters.add(graph.add(new ValueLoopGraph.Register(
                    number ? ValueLoopGraph.Kind.EXPECTED : ValueLoopGraph.Kind.ANY, null, UNASSIGNED)));
            setSample(parameters.get(parameters.size() - 1), sample);
        }
        for (int i = 0; i < places.size(); i++) {
            int binding = bindings[places.get(i)];
            if (isCell(binding)) {
                // The closures that share the variable go through the loop with it.
                deferred.add(new Cell(parameters.get(i), UNASSIGNED, UNASSIGNED));
                replaceAll(binding, ~(deferred.size() - 1));
            } else {
                bindings[places.get(i)] = parameters.get(i);
            }
        }
        for (int i = 0; commits && i < bindings.length; i++) {
            if (bindings[i] == LOST && !skipped.get(i)) {
                if (isReadLater(i)) {
                    return false;
                }
                skipped.set(i);
            }
        }
        int[] outerStack = Arrays.copyOf(stack, sp);
        int opcode = code.readOpcode(pc);
        int cursor = opcode == Opcode.FOR_IN_NEXT.getCode()
                ? sp - 1
                : opcode == OpcodeCodes.FOR_OF_NEXT ? sp - NumericLoop.Iteration.RECORD_SIZE : UNASSIGNED;
        if (cursor >= 0) {
            int index = graph.add(new ValueLoopGraph.Register(ValueLoopGraph.Kind.NUMBER, null, UNASSIGNED));
            Object item = stack[cursor] < 0 ? deferred.get(~stack[cursor]) : null;
            if (item instanceof Pattern pattern && pattern.index >= 0) {
                JSValue known = sample(pattern.source);
                if (known != null && !ArrayOperation.hasIntrinsicIteration(frame.virtualMachine.context, known)) {
                    return false;
                }
                if (!made.get(pattern.source)) {
                    // Nothing that the loop does can change what the array inherits.
                    emitCall(pattern.source, ValueLoopGraph.Kind.OTHER).intrinsic = ArrayOperation.CHECK;
                    sp--;
                }
                arguments.add(graph.literal(JSNumber.of(pattern.index)));
                deferred.add(new Cursor(pattern.source, index));
            } else if (item instanceof Traversal traversal) {
                arguments.add(traversal.index);
                deferred.add(new Traversal(traversal.iteration, traversal.source, index));
            } else if (item instanceof Enumerator enumerator) {
                arguments.add(enumerator.index);
                deferred.add(new Enumerator(enumerator.object, enumerator.names, index));
            } else {
                return false;
            }
            setSample(index, JSNumber.of(0));
            stack[cursor] = ~(deferred.size() - 1);
            places.add(~cursor);
            parameters.add(index);
        }
        LoopNest.StackItem[] items = commits ? describeStack() : new LoopNest.StackItem[0];
        if (items == null) {
            return false;
        }
        ValueLoopGraph.InnerLoop loop = new ValueLoopGraph.InnerLoop(pc,
                parameters.stream().mapToInt(Integer::intValue).toArray(), bindings.clone(), items, skipped, commits);
        int site = graph.add(loop);
        ValueLoopGraph.Operation jump = new ValueLoopGraph.Operation(BranchingValueLoop.JUMP, UNASSIGNED, UNASSIGNED,
                UNASSIGNED, block, cost);
        jump.edge = new ValueLoopGraph.Edge(loop.merge, false, false, outerStack, outerBindings, stores, block, cost);
        jump.edge.arguments = arguments.stream().mapToInt(Integer::intValue).toArray();
        loop.merge.edges.add(jump.edge);
        graph.add(jump);
        block = ++blockCount;
        cost = 0;
        guards.clear();
        if (commits) {
            // The objects can change from here on, and the closures share what the loop assigns.
            stores = ValueLoopGraph.Stores.NONE;
            objects.clear();
            created.clear();
            unshared.clear();
        }
        ValueLoopGraph.Operation label = new ValueLoopGraph.Operation(ValueLoopGraph.Operation.LABEL, UNASSIGNED,
                UNASSIGNED, UNASSIGNED, block, cost);
        label.merge = loop.merge;
        graph.add(label);
        graph.add(new ValueLoopGraph.Operation(LoopNest.HEADER, UNASSIGNED, UNASSIGNED, UNASSIGNED, block,
                cost)).site = site;
        beginBlock();
        activeLoops.add(new ActiveLoop(loop, call, last, places.stream().mapToInt(Integer::intValue).toArray(),
                Arrays.copyOf(stack, sp), skipped));
        return true;
    }

    /**
     * Stack: empty -> result. Compute the number function of a callback.
     *
     * @param operands
     *            as many as the function has, or more if it folds
     */
    private boolean evaluate(JSNativeCallback.Pure callback, int... operands) {
        NumberFunction function = callback.numberFunction();
        for (int i = 0; i < operands.length; i++) {
            operands[i] = number(operands[i]);
        }
        if (operands.length == 0) {
            // The step has no operands and names a constant instead.
            int none = graph.literal(JSNumber.of(0));
            emit(ValueLoop.EVALUATE, none, none, ValueLoopGraph.Kind.NUMBER).intrinsic = callback;
            return true;
        }
        int result = operands[0];
        int next = 1;
        do {
            int second = function.form().arity == 1 ? result : operands[next++];
            if (graph.get(result).literal instanceof JSNumber first
                    && graph.get(second).literal instanceof JSNumber other) {
                result = graph.literal(function.box(function.compute(first.value(), other.value())));
            } else {
                emit(ValueLoop.EVALUATE, result, second, ValueLoopGraph.Kind.NUMBER).intrinsic = callback;
                result = stack[--sp];
            }
        } while (next < operands.length);
        // The step gives one or zero as the result of a test, and most readers of that branch.
        return function.form() == NumberFunction.Form.TEST && graph.get(result).literal == null
                ? compare(BranchingValueLoop.NONZERO, result, result, true)
                : push(result);
    }

    /**
     * Send the iterations that read a property of the global object to the interpreter, because the plan holds the
     * current value of an assigned global in a register.
     *
     * @param atom
     *            the name of the property, or -1 for a read that only finds own properties
     */
    private boolean excludeGlobalObject(ValueLoopGraph.Operation read, int atom) {
        ValueLoop.Variable variable = new ValueLoop.Variable(ValueLoop.Source.GLOBAL_OBJECT, atom,
                call == null ? null : call.function.key);
        if (graph.isDoubtful(variable)) {
            return false;
        }
        read.excluded = inputGlobalObject(variable);
        return true;
    }

    /**
     * Whether an argument of a function is a number, as far as the plan can tell. The callback itself takes any other
     * primitive value.
     */
    private boolean expectsNumber(JSNativeCallback.Pure callback, int argument) {
        ValueLoopGraph.Register register = graph.get(argument);
        JSValue known = sample(argument);
        if (register.unboxed) {
            return true;
        }
        if (register.isNeverNumber() || known != null && !(known instanceof JSNumber)) {
            return false;
        }
        if (!(callback instanceof JSNativeCallback.Primitive)) {
            return true;
        }
        // Scripts often test and convert values that are not numbers.
        return !graph.isCautious() && (known != null || !callback.numberFunction().isForAnyValue());
    }

    /** The function for a call. Two calls of the same one have the same captures. */
    private InlinedFunction find(FunctionTemplate template, BuiltinCode builtin, int register, boolean constructs,
            boolean dynamic, int depth) {
        int number = 0;
        for (InlinedFunction function : functions) {
            if (function.isSame(template, register, constructs, dynamic, depth)) {
                return function;
            }
            number += function.key.template() == template ? 1 : 0;
        }
        InlinedFunction function = new InlinedFunction(new InlinedFunction.Key(template, number), builtin, register,
                constructs, dynamic, depth);
        functions.add(function);
        return function;
    }

    /** What a variable holds now, or null. */
    private JSValue find(ValueLoop.Variable variable, ValueLoop.Origin origin) {
        if (samples.length < graph.countRegisters()) {
            samples = Arrays.copyOf(samples, 2 * graph.countRegisters());
        }
        return new ValueLoop.Input(variable, UNASSIGNED, false, false, true, false, origin).find(frame, samples);
    }

    /** The loop around this point that begins at an instruction, or null. */
    private ActiveLoop findActiveLoop(int header) {
        for (int i = activeLoops.size() - 1; i >= 0; i--) {
            ActiveLoop loop = activeLoops.get(i);
            if (loop.call == call && loop.loop.header == header) {
                return loop;
            }
        }
        return null;
    }

    /**
     * Give each capture and global that the body assigns a register of its own before the first path splits. One that
     * has rejected an assignment gets none, and the plan leaves the paths that assign it to the interpreter. Note which
     * locals and globals the body uses.
     */
    private void findAssignments(ValueLoop.Doubts doubts) {
        for (int target = pc; target < end;) {
            Opcode opcode = Opcode.decode(code.getInstructions()[target]);
            ValueLoop.Variable variable = null;
            switch (opcode) {
                case PUT_VAR_REF, PUT_VAR_REF_CHECK, SET_VAR_REF ->
                    variable = new ValueLoop.Variable(ValueLoop.Source.CAPTURE, code.readU16(target + 1));
                case GET_VAR, GET_VAR_UNDEF, MAKE_VAR_REF, PUT_VAR -> {
                    int atom = code.readI32(target + 1);
                    globals.put(code.getAtom(atom), atom);
                    variable = opcode == Opcode.GET_VAR || opcode == Opcode.GET_VAR_UNDEF
                            ? null
                            : new ValueLoop.Variable(ValueLoop.Source.GLOBAL, atom);
                }
                case CLOSE_LOC, SET_LOC_UNINITIALIZED -> declared.set(code.readU16(target + 1));
                case PUT_LOC, PUT_LOC_CHECK, SET_LOC, SET_LOC_CHECK -> written.set(code.readU16(target + 1));
                case DEC_LOC, INC_LOC -> written.set(code.readU8(target + 1));
                default -> {
                    // Nothing else assigns a variable in a plan.
                }
            }
            if (variable != null && !homes.contains(variable) && !doubts.isRejecting(variable)) {
                homes.add(variable);
                if (variable.source() == ValueLoop.Source.GLOBAL) {
                    assignedGlobals.add(code.getAtom(variable.index()));
                }
            }
            target += opcode.getSize();
        }
    }

    /** The variable of the iteration that the closure being called has as a capture, or -1 when paths differ. */
    private int findCell(int capture) {
        int closure = bindings[call.closure()];
        if (closure >= 0) {
            closure = created.getOrDefault(closure, UNASSIGNED);
        }
        return closure == UNASSIGNED ? UNASSIGNED : ((Closure) deferred.get(~closure)).cells[capture];
    }

    /** The variables that the loop at this point assigns, as far as its code and earlier attempts tell. */
    private BitSet findChanging(int last) {
        BitSet changing = new BitSet();
        lessons.of(code).findAssignedLocals(pc, last).stream().forEach(local -> changing.set(firstLocal + local));
        if (call != null) {
            lessons.of(code).findAssignedArguments(pc, last).stream().forEach(argument -> {
                if (argument < call.argumentCount) {
                    changing.set(call.firstArgument + argument);
                }
                if (argument < call.parameters) {
                    changing.set(firstLocal + argument);
                }
            });
        }
        // Few variables of other functions and properties have a register, and most of them because of a loop.
        changing.set(ownLocals, homes.size());
        for (int i = 0; i < bindings.length; i++) {
            if (lessons.facts.contains(new Lesson(code, pc, variableAt(i)))) {
                changing.set(i);
            }
        }
        return changing;
    }

    /** A literal in some slots, or in what they hold, that copies the properties of another object, or -1. */
    private int findCopy(int[] slots, int count) {
        for (int i = 0; i < count; i++) {
            if (slots[i] < UNASSIGNED) {
                int copy = isObjectLiteral(slots[i]) && ((ObjectLiteral) deferred.get(~slots[i])).hasCopies()
                        ? slots[i]
                        : findCopy(elements(slots[i]), elements(slots[i]).length);
                if (copy != UNASSIGNED) {
                    return copy;
                }
            }
        }
        return UNASSIGNED;
    }

    /**
     * The register of an element of an array literal at a constant index, or -1. An index that the literal does not
     * have can lead to a property of the prototype.
     */
    private int findElement(Literal literal, int key) {
        return key >= 0 && graph.get(key).literal instanceof JSNumber number && number.value() >= 0
                && number.value() < literal.elements.length && number.value() == (int) number.value()
                        ? literal.elements[(int) number.value()]
                        : UNASSIGNED;
    }

    /** The property of an object as a variable, if the object stays the same for a batch, or null. */
    private Outer findField(int object, JSPropertyKey key) {
        if (object < 0 || !isStable(object)) {
            return null;
        }
        for (ValueLoop.Input input : graph.inputs) {
            if (input.register() == object) {
                return new Outer(new ValueLoop.Variable(ValueLoop.Source.PROPERTY, 0,
                        new ObjectField.Name(input.variable(), key)), new ObjectField(object, key));
            }
        }
        return null;
    }

    /** The register with the object of a property that has a register, or -1 if the plan has not loaded it so far. */
    private int findHolder(ObjectField.Name field) {
        for (ValueLoop.Input input : graph.inputs) {
            if (input.variable().equals(field.object())) {
                return input.register();
            }
        }
        return UNASSIGNED;
    }

    /**
     * What iterates the collection in a stack slot, or null if the plan cannot do that. A method can have returned the
     * iterator.
     */
    private CollectionIterator findIterator(int slot) {
        if (stack[slot] < 0 && deferred.get(~stack[slot]) instanceof CollectionIterator iterator) {
            return separate(iterator.source) && isSettled(iterator.iteration.type())
                    ? requireIteration(iterator)
                    : null;
        }
        materialize(slot);
        if (stack[slot] < 0 && !create(slot)) {
            return null;
        }
        CollectionType type = CollectionType.of(sample(stack[slot]));
        return type != null && separate(stack[slot]) && isSettled(type)
                ? requireIteration(new CollectionIterator(CollectionIteration.of(type), stack[slot], true))
                : null;
    }

    /**
     * What the slots of all paths to a merge have become, now that {@link #joinVariables} has joined the variables.
     *
     * @return the slot, or -1 if they are not the same thing
     */
    private int findJoined(int[] sources) {
        return isJoined(sources) ? replace(sources[0], joinedClosures) : UNASSIGNED;
    }

    /** The property from which the code that is being decoded has read what a register holds, or null. */
    private Lookup findLoad(int register) {
        Loaded load = loaded.get(register);
        return load != null && load.code == code ? load.lookup : null;
    }

    /**
     * Find out what a method call runs whose receiver is an object that the plan creates.
     *
     * @return the method, or null when the callee on the stack has become the function that is the property of the
     *         object
     */
    private Lookup findMethod(Lookup method, int base) {
        ObjectLiteral object = isObjectLiteral(method.receiver)
                ? (ObjectLiteral) deferred.get(~method.receiver)
                : objects.get(method.receiver);
        if (object == null) {
            return method;
        }
        int index = object.find(caches.getPropertyKey(method.atom));
        if (index >= 0 && logs && method.receiver >= 0) {
            return method;
        }
        if (index >= 0) {
            int value = object.values[index];
            if (isClosure(value) || isBoundFunction(value)
                    || value >= 0 && sample(value) instanceof JSBytecodeFunction) {
                stack[base] = value;
                return null;
            }
            return method;
        }
        return object.prototype != UNASSIGNED
                && sampleField(object.prototype, method.atom) instanceof JSBytecodeFunction
                        ? new Lookup(object.prototype, method.atom)
                        : method;
    }

    /**
     * What holds a property of the object literal on top of the stack, or -1 when there is no such literal or the
     * property comes from its prototype.
     */
    private int findProperty(JSPropertyKey key) {
        if (sp == 0 || !isObjectLiteral(stack[sp - 1])) {
            return UNASSIGNED;
        }
        ObjectLiteral literal = (ObjectLiteral) deferred.get(~stack[sp - 1]);
        int index = literal.find(key);
        return index >= 0
                ? literal.values[index]
                : inheritsNothing(literal, key) ? graph.literal(JSUndefined.INSTANCE) : UNASSIGNED;
    }

    /** The end of the finally block that starts at an instruction, past the ones nested in it. */
    private int findReturn(int start) {
        BitSet nested = new BitSet();
        int depth = 0;
        for (int target = start; target > 0 && target < end;) {
            depth += nested.get(target) ? 1 : 0;
            Opcode opcode = Opcode.decode(code.getInstructions()[target]);
            int next = target + opcode.getSize();
            if (opcode == Opcode.RET && depth-- == 0) {
                return target;
            }
            if (opcode == Opcode.GOSUB && next + code.readI32(target + 1) > target) {
                nested.set(next + code.readI32(target + 1));
            }
            target = next;
        }
        return -1;
    }

    /**
     * The locals that every run of a part of the code starts again. That leaves out the ones that others can read at
     * any time: the variables that a module exports, and the parameters, which the arguments object shows if the caller
     * of the function has passed them.
     */
    private BitSet findScopedLocals(int start, int end) {
        BitSet scoped = lessons.of(code).findScopedLocals(start, end);
        if (call == null) {
            if (frame.getFunction() instanceof JSBytecodeFunction function) {
                scoped.clear(0, StackFrame.positionalParameterCount(function));
            }
            BitSet redeclared = lessons.of(code).findDeclaredLocals(start, end);
            for (int local = scoped.nextSetBit(0); local >= 0; local = scoped.nextSetBit(local + 1)) {
                // A closure that has captured a variable of an earlier scope keeps that one.
                if (frame.isCaptured(local) && !redeclared.get(local)) {
                    scoped.clear(local);
                }
            }
        }
        return scoped;
    }

    /** Make sure that a call finds a built-in function whose part the plan takes. */
    private boolean findsMethod(Lookup method, JSNativeCallback callback) {
        int holder = holderOf(method);
        if (holder < 0) {
            return false;
        }
        if (isStable(holder)) {
            ValueLoop.Variable variable = new ValueLoop.Variable(ValueLoop.Source.BUILTIN, 0,
                    new InlinedFunction.Builtin.Name(graph.variableOf(holder), code.getAtom(method.atom)));
            if (graph.isDoubtful(variable)) {
                return false;
            }
            int target = inputMethod(new InlinedFunction.Method(holder, method.atom, caches));
            input(variable, UNASSIGNED, new InlinedFunction.Builtin(target, callback));
            return true;
        }
        int target = readField(holder, method.atom);
        if (target == UNASSIGNED) {
            return false;
        }
        emitCheck(target, callback);
        sp -= 2;
        return true;
    }

    /** The register with the value of a variable of the function with the loop, or -1. */
    private int findValue(int home) {
        if (home < ownLocals && bindings[home] == home) {
            return fresh.get(home) ? UNASSIGNED : input(home);
        }
        return isKnown(bindings[home]) ? bindings[home] : UNASSIGNED;
    }

    /** A function like the one that the closure is going to be. */
    private JSBytecodeFunction getModel(Closure closure) {
        return (JSBytecodeFunction) sample(closure.model);
    }

    /** What a binding holds, also when a closure shares the variable. */
    private int getValue(int binding) {
        return isCell(binding) ? ((Cell) deferred.get(~binding)).value : binding;
    }

    /** Whether the top of the stack holds what a literal can contain: registers and other literals. */
    private boolean hasElements(int count) {
        if (sp < count) {
            return false;
        }
        for (int i = sp - count; i < sp; i++) {
            materialize(i);
            if (stack[i] < 0 && !isVirtual(stack[i])) {
                return false;
            }
        }
        return true;
    }

    /** Whether a property has a register. */
    private boolean hasFields() {
        return homes.stream().anyMatch(variable -> variable.owner() instanceof ObjectField.Name);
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
     * Whether the top of the stack holds registers. A condition or a literal becomes one where something needs its
     * value.
     */
    private boolean hasValues(int count) {
        if (sp < count) {
            return false;
        }
        for (int i = sp - count; i < sp; i++) {
            materialize(i);
            if (stack[i] < 0 && !create(i)) {
                return false;
            }
        }
        return true;
    }

    /**
     * The register of the object that has a method, or -1 if there is none. A new closure inherits what the one
     * inherits from which it is made.
     */
    private int holderOf(Lookup method) {
        return isClosure(method.receiver)
                ? ((Closure) deferred.get(~method.receiver)).model
                : Math.max(method.receiver, UNASSIGNED);
    }

    /** The register that belongs to a variable, or -1 for a capture or a global that the plan only reads. */
    private int home(ValueLoop.Variable variable) {
        if (variable.source() == ValueLoop.Source.LOCAL) {
            return variable.index();
        }
        int home = homes.subList(ownLocals, homes.size()).indexOf(variable);
        return home < 0 ? UNASSIGNED : ownLocals + home;
    }

    /** The register of the next larger integer. */
    private int increment(int index) {
        emit(ValueLoop.ADD, index, graph.literal(JSNumber.of(1)), ValueLoopGraph.Kind.NUMBER);
        return stack[--sp];
    }

    /**
     * Whether a new object inherits no property of a name. The assignment of one adds a property then, and reading it
     * gives undefined. Each batch checks that the prototype still has the layout that it has now.
     */
    private boolean inheritsNothing(ObjectLiteral literal, JSPropertyKey key) {
        InstanceLayout.Builder builder = new InstanceLayout.Builder(frame.virtualMachine.context, prototypeOf(literal));
        if (key.toArrayIndex() >= 0 || !builder.inheritsNothing(key)) {
            return false;
        }
        Prototype condition = new Prototype(builder.build(), literal.prototype);
        if (literal.prototype == UNASSIGNED) {
            graph.input(new ValueLoop.Variable(ValueLoop.Source.OBJECT_PROTOTYPE, 0), UNASSIGNED, true, condition,
                    true);
        } else {
            input(new ValueLoop.Variable(ValueLoop.Source.OBJECT_PROTOTYPE, 1 + literal.prototype), UNASSIGNED,
                    condition);
        }
        return true;
    }

    /** The register of a local as the iteration finds it. */
    private int input(int local) {
        return input(new ValueLoop.Variable(ValueLoop.Source.LOCAL, local), local, null);
    }

    /**
     * The register of a value from outside of the body. One that is doubtful, or that belongs to an inlined function,
     * need only exist on the paths that read it.
     *
     * @param home
     *            the register that belongs to the variable, or -1
     */
    private int input(ValueLoop.Variable variable, int home, ValueLoop.Origin origin) {
        boolean required = certain || origin == null && !graph.isDoubtful(variable);
        JSValue known = find(variable, origin);
        // The loop itself finds out about its own variables, because the plan does not start without them.
        int register = graph.input(variable, home, required, origin, origin == null || mayBeNumber(known));
        setSample(register, known);
        if (!required && guards.stream().noneMatch(guard -> guard.source == register && guard.output == register)) {
            graph.add(new ValueLoopGraph.Operation(BranchingValueLoop.REQUIRE, register, UNASSIGNED, UNASSIGNED, block,
                    cost));
            guards.add(new Guard(register, register));
        }
        return register;
    }

    /**
     * The register of what a call finds as a method of the object that a variable has at the start of a batch. The
     * variable can change, such as p in {@code p = p.next()}. Its captures are only known if the method stays the same.
     *
     * @return the register, or -1 when no such variable leads to the function
     */
    private int inputFirstMethod(Lookup method, JSBytecodeFunction function) {
        if (method.receiver >= homes.size()) {
            return UNASSIGNED;
        }
        looked.add(code.getAtom(method.atom));
        ValueLoop.Origin origin = new InlinedFunction.FirstMethod(method.receiver, method.atom, caches);
        int first = input(new ValueLoop.Variable(ValueLoop.Source.METHOD, 0, origin), UNASSIGNED, origin);
        return sample(first) == function ? first : UNASSIGNED;
    }

    private int inputGlobalObject(ValueLoop.Variable variable) {
        return graph.input(variable, UNASSIGNED, true, call == null ? null : new InlinedFunction.GlobalObject(caches),
                true);
    }

    /** The register of what a call finds as a method of an object that stays the same. */
    private int inputMethod(InlinedFunction.Method method) {
        int index = methods.indexOf(method);
        if (index < 0) {
            index = methods.size();
            methods.add(method);
        }
        return input(new ValueLoop.Variable(ValueLoop.Source.METHOD, index, code.getAtom(method.atom())), UNASSIGNED,
                method);
    }

    /** The register of the constructor that {@code super()} of the current one runs. */
    private int inputParent() {
        ValueLoop.Origin origin = new InlinedFunction.Parent(call.callee);
        return input(new ValueLoop.Variable(ValueLoop.Source.PROTOTYPE, 0, origin), UNASSIGNED, origin);
    }

    /** Whether a private name is that of one evaluation of a class. The code of its methods has names of its own. */
    private boolean isBound(JSSymbol name) {
        JSFunction function = call == null ? frame.getFunction() : call.target;
        IdentityHashMap<JSSymbol, JSSymbol> names = function instanceof JSBytecodeFunction code
                ? code.getClassPrivateSymbolRemap()
                : null;
        return name.isPrivateName() && names != null && !names.containsKey(name);
    }

    /** Whether a stack slot holds a bound function that does not exist yet. */
    private boolean isBoundFunction(int slot) {
        return slot < UNASSIGNED && deferred.get(~slot) instanceof BoundFunction;
    }

    private boolean isCell(int binding) {
        return binding < UNASSIGNED && deferred.get(~binding) instanceof Cell;
    }

    /** Whether a stack slot holds a function that does not exist yet. */
    private boolean isClosure(int slot) {
        return slot < UNASSIGNED && deferred.get(~slot) instanceof Closure;
    }

    /** Whether the next instruction passes the result of the present call to {@code Array.from}. */
    private boolean isCollected(int base) {
        Object callee = base > 1 && stack[base - 2] < 0 ? deferred.get(~stack[base - 2]) : null;
        return callee instanceof Lookup method && holderOf(method) >= 0 && pc < end
                && code.readOpcode(pc) == Opcode.CALL_METHOD.getCode() && code.readU16(pc + 1) == 1
                && sampleField(holderOf(method), method.atom) instanceof JSNativeFunction function
                && function.canCallDirect(frame.virtualMachine.context, ArrayConstructor.FROM);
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
        return slot >= 0 || deferred.get(~slot) instanceof Condition || isVirtual(slot) || isPending(slot);
    }

    /** Whether one of two slots holds an object that does not exist yet, and the other one cannot be the same. */
    private boolean isDifferent(int first, int second) {
        int other = isVirtual(first) ? second : first;
        return isVirtual(first) != isVirtual(second) && other >= 0
                && (graph.get(other).literal != null || graph.get(other).isPrimitive());
    }

    /**
     * Whether the loop at this point of an inlined function has to be a loop of the plan. Any other one repeats its
     * body as long as its test has a certain outcome.
     */
    private boolean isEndless() {
        int opcode = code.readOpcode(pc);
        return lessons != null && lessons.facts.contains(new Lesson(call.target.getTemplate(), pc, null))
                || opcode == Opcode.FOR_IN_NEXT.getCode()
                || opcode == OpcodeCodes.FOR_OF_NEXT && isPattern(sp - NumericLoop.Iteration.RECORD_SIZE)
                        && !(deferred.get(~stack[sp - NumericLoop.Iteration.RECORD_SIZE]) instanceof Pattern pattern
                                && isLiteral(pattern.source));
    }

    /**
     * Whether a call finds the same function for a whole batch.
     *
     * @param method
     *            the method that it calls, or null for a call of the function in a register
     */
    private boolean isFixed(Lookup method, int function) {
        return method == null
                ? isStable(function)
                : isStable(method.receiver) && sample(method.receiver) instanceof JSObject;
    }

    /**
     * Whether the plan does without a method of the closure on top of the stack, and so without the function itself.
     */
    private boolean isForwarding(int atom) {
        return sp > 0 && isClosure(stack[sp - 1])
                && sampleField(((Closure) deferred.get(~stack[sp - 1])).model,
                        atom) instanceof JSNativeFunction function
                && (function.getCallback() == FunctionPrototype.BIND
                        || Arrays.asList(FORWARDS).contains(function.getCallback()));
    }

    /** Whether a local that the body is about to assign belongs to the loop test, which then has to be in the body. */
    private boolean isHeaderLocal(int local) {
        boolean header = graph.isHeaderLocal(local);
        assignsHeader |= header;
        return header;
    }

    /** Whether a method comes from a prototype. An object with a method of its own can have a closure of its own. */
    private boolean isInherited(Lookup method) {
        return sample(method.receiver) instanceof JSObject object
                && !object.hasOwnProperty(caches.getPropertyKey(method.atom));
    }

    /** Whether a stack slot holds the instance of a class that does not exist yet. */
    private boolean isInstance(int slot) {
        return slot >= 0 && isObjectLiteral(stack[slot])
                && ((ObjectLiteral) deferred.get(~stack[slot])).prototype != UNASSIGNED;
    }

    /** Whether the next instruction iterates the top of the stack. */
    private boolean isIterated() {
        return pc < end && (code.readOpcode(pc) == Opcode.FOR_OF_START.getCode()
                || code.readOpcode(pc) == Opcode.APPEND.getCode());
    }

    /** Whether a list of registers can stand for the literals of all paths to a merge. */
    private boolean isJoinable(ValueLoopGraph.Merge merge, int[] sources) {
        Object first = sources[0] < 0 ? deferred.get(~sources[0]) : null;
        long count = countNames(merge, sources);
        for (int i = 0; i < sources.length; i++) {
            ValueLoopGraph.Edge edge = merge.edges.get(i);
            int source = sources[i];
            if (!isVirtual(source) || isClosure(source)
                    || Arrays.stream(elements(source)).anyMatch(element -> element < 0)
                    || !(first instanceof ObjectLiteral object
                            ? isObjectLiteral(source) && object.isSimilar((ObjectLiteral) deferred.get(~source))
                            : isLiteral(source) && !((Literal) deferred.get(~source)).arguments
                                    && elements(source).length == elements(sources[0]).length)
                    || IntStream.concat(Arrays.stream(edge.bindings), Arrays.stream(edge.stack))
                            .filter(other -> names(other, source)).count() != count) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether the paths to a merge can go on with one variable in place of the one that each of them has in a binding.
     */
    private boolean isJoinableVariable(ValueLoopGraph.Merge merge, int binding, int[] sources) {
        boolean shared = false;
        for (int path = 0; path < sources.length; path++) {
            if (!isCell(sources[path]) || ((Cell) deferred.get(~sources[path])).closure != UNASSIGNED
                    || variables.get(path).containsKey(sources[path])) {
                return false;
            }
            shared |= isShared(merge.edges.get(path), binding);
        }
        int[] values = Arrays.stream(sources).map(this::getValue).toArray();
        if (!shared || Arrays.stream(values).allMatch(value -> value == values[0])) {
            return shared;
        }
        return Arrays.stream(values).allMatch(value -> value >= 0)
                ? binding >= homes.size() || !fresh.get(binding) || !contains(values, binding)
                : isJoined(values);
    }

    /** Whether the slots of two paths are the same closure or variable after a merge. */
    private boolean isJoined(int slot, int path, int other, int otherPath) {
        if (slot >= UNASSIGNED || other >= UNASSIGNED) {
            return slot == other;
        }
        int first = variables.get(path).getOrDefault(slot, UNASSIGNED);
        int second = variables.get(otherPath).getOrDefault(other, UNASSIGNED);
        if (first != UNASSIGNED || second != UNASSIGNED) {
            return first == second;
        }
        if (slot != other && isCell(slot) && isCell(other)) {
            Cell cell = (Cell) deferred.get(~slot);
            Cell before = (Cell) deferred.get(~other);
            // One that no function object has yet can still change, together with the binding that belongs to it.
            return cell.closure != UNASSIGNED && cell.closure == before.closure && cell.capture == before.capture
                    && isJoined(cell.value, path, before.value, otherPath);
        }
        if (!isClosure(slot) || !isClosure(other)) {
            return slot == other;
        }
        Closure closure = (Closure) deferred.get(~slot);
        Closure before = (Closure) deferred.get(~other);
        boolean same = closure.identity == before.identity;
        for (int i = 0; same && i < closure.cells.length; i++) {
            same = isJoined(closure.cells[i], path, before.cells[i], otherPath);
        }
        return same;
    }

    /**
     * Whether the slots of all paths to a merge are the same closure, or a variable that {@link #joinVariables} joins.
     */
    private boolean isJoined(int[] sources) {
        return (isClosure(sources[0]) || variables.get(0).containsKey(sources[0]))
                && IntStream.range(1, sources.length).allMatch(i -> isJoined(sources[i], i, sources[0], 0));
    }

    /** Whether a stack slot holds an array that does not exist yet. */
    private boolean isLiteral(int slot) {
        return slot < 0 && deferred.get(~slot) instanceof Literal;
    }

    /** Whether a stack slot holds something that can go to another one. The record of a pattern stays in place. */
    private boolean isMovable(int slot) {
        return isCopyable(slot) || deferred.get(~slot) instanceof Lookup || deferred.get(~slot) instanceof PrivateName;
    }

    private boolean isNullish(int register) {
        JSValue literal = graph.get(register).literal;
        return literal == JSUndefined.INSTANCE || literal == JSNull.INSTANCE;
    }

    private boolean isObjectLiteral(int slot) {
        return slot < 0 && deferred.get(~slot) instanceof ObjectLiteral;
    }

    /** Whether the record of an array pattern starts at a stack slot. */
    private boolean isPattern(int slot) {
        return slot >= 0 && stack[slot] < 0
                && (deferred.get(~stack[slot]) instanceof Pattern || deferred.get(~stack[slot]) instanceof Cursor
                        || deferred.get(~stack[slot]) instanceof Traversal)
                && stack[slot + 1] < 0 && deferred.get(~stack[slot + 1]) == Marker.RECORD && stack[slot + 2] < 0
                && deferred.get(~stack[slot + 2]) == Marker.RECORD;
    }

    /** Whether a stack slot holds what a loop is about to get. Nothing has read it yet. */
    private boolean isPending(int slot) {
        return slot < UNASSIGNED && (deferred.get(~slot) instanceof Entry || deferred.get(~slot) instanceof Item
                || deferred.get(~slot) instanceof Name);
    }

    /**
     * Whether the code after a merge can read a variable that the paths leave with different values. A variable of
     * another scope can still have the value that it had there.
     */
    private boolean isRead(int binding, int[] sources) {
        if (binding < homes.size() && fresh.get(binding) && contains(sources, binding)) {
            return false;
        }
        for (ActiveLoop loop : activeLoops) {
            if (loop.changes(binding)) {
                return true;
            }
        }
        int local = binding - firstLocal;
        if (local < 0 || local >= locals) {
            return true;
        }
        int start = pc;
        for (int target = start; target < end;) {
            Opcode opcode = Opcode.decode(code.getInstructions()[target]);
            int next = target + opcode.getSize();
            switch (opcode) {
                case FCLOSURE -> {
                    return true;
                }
                case GET_LOC, GET_LOC_CHECK -> {
                    if (code.readU16(target + 1) == local) {
                        return true;
                    }
                }
                case DEC_LOC, GET_LOC8, INC_LOC -> {
                    if (code.readU8(target + 1) == local) {
                        return true;
                    }
                }
                case GOTO, IF_FALSE, IF_TRUE -> {
                    int destination = next + code.readI32(target + 1);
                    if (destination < start && (call != null || lessons != null && destination > body)) {
                        // A loop repeats what comes before.
                        start = Math.max(0, destination);
                        next = start;
                    }
                }
                default -> {
                    // Nothing else reads a local.
                }
            }
            target = next;
        }
        return false;
    }

    /** Whether a local has a value here. A slot that belongs to an inner scope has none outside of it. */
    private boolean isReadable(int local) {
        return local < locals && isKnown(bindings[firstLocal + local])
                && (call != null || !fresh.get(local) || bindings[local] != local);
    }

    /**
     * Whether something that follows the header of an inner loop can read a variable before it is declared again. That
     * includes what comes before the header in the loops around it.
     */
    private boolean isReadLater(int variable) {
        LoopCode instructions = lessons.of(code);
        return variable >= ownLocals || instructions.isReadLater(pc, end, variable)
                || activeLoops.stream().anyMatch(loop -> instructions.isReadLater(loop.loop.header, pc, variable));
    }

    /** Whether a slot below the top of the stack holds the reference of a global. */
    private boolean isReference(int depth) {
        return sp > depth && stack[sp - 1 - depth] < 0 && deferred.get(~stack[sp - 1 - depth]) instanceof Reference;
    }

    /** Whether the code of a function is being decoded. Recursion has no end that the plan could see. */
    private boolean isRunning(FunctionTemplate template) {
        for (Call active = call; active != null; active = active.caller) {
            if (active.target.getTemplate() == template) {
                return true;
            }
        }
        return frame.caches == template.caches;
    }

    /**
     * Whether a slot has the same meaning after an iteration of a loop as before it.
     *
     * @param cells
     *            the variables that the iteration has assigned, with what they are at the header. A closure that shares
     *            one of them is still the same.
     */
    private boolean isSame(int slot, int before, Map<Integer, Integer> cells) {
        if (slot == before || slot < UNASSIGNED && cells.getOrDefault(slot, UNASSIGNED) == before) {
            return true;
        }
        if (isCell(slot) && isCell(before)) {
            Cell cell = (Cell) deferred.get(~slot);
            Cell other = (Cell) deferred.get(~before);
            return cell.closure == other.closure && cell.capture == other.capture
                    && isSame(cell.value, other.value, cells);
        }
        if (!isClosure(slot) || !isClosure(before)) {
            return false;
        }
        Closure closure = (Closure) deferred.get(~slot);
        Closure other = (Closure) deferred.get(~before);
        boolean same = closure.identity == other.identity;
        for (int i = 0; same && i < closure.cells.length; i++) {
            same = isSame(closure.cells[i], other.cells[i], cells);
        }
        return same;
    }

    /** Whether no store into a map or a set waits that the iteration of a collection has to find. */
    private boolean isSettled(CollectionType type) {
        return !type.isKeyed() || !stores.items() || needLog();
    }

    /**
     * Whether a function that the following code can find shares the variable of a binding.
     *
     * @param stack
     *            the operand stack at that point
     * @param bindings
     *            what holds each variable at that point
     * @param skipped
     *            the bindings that the code does not read
     */
    private boolean isShared(int[] stack, int[] bindings, int binding, BitSet skipped) {
        int cell = bindings[binding];
        if (((Cell) deferred.get(~cell)).closure != UNASSIGNED
                || Arrays.stream(stack).anyMatch(slot -> names(slot, cell))) {
            return true;
        }
        for (int i = 0; i < bindings.length; i++) {
            if (i != binding && !skipped.get(i) && names(bindings[i], cell)) {
                return true;
            }
        }
        return false;
    }

    private boolean isShared(ValueLoopGraph.Edge edge, int binding) {
        return isShared(edge.stack, edge.bindings, binding, NONE);
    }

    /** Whether the elements of an array get a register each when a literal takes them over. */
    private boolean isShort(int source) {
        return isLiteral(source)
                || source >= 0 && sample(source) instanceof JSArray array && array.getLength() <= MAX_CREATED;
    }

    /** Whether a register holds a variable from outside that the plan takes for one that no iteration assigns. */
    private boolean isStable(int register) {
        return register < ownLocals
                ? !written.get(register) && !declared.get(register)
                : register >= homes.size() && graph.isInput(register);
    }

    /** Whether a stack slot holds a string on every path to this point. */
    private boolean isText(int slot) {
        return slot >= 0 && graph.get(slot).kind == ValueLoopGraph.Kind.STRING;
    }

    /** Whether a stack slot holds an array, an object or a function that does not exist yet. */
    private boolean isVirtual(int slot) {
        return isLiteral(slot) || isObjectLiteral(slot) || isClosure(slot) || isBoundFunction(slot);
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
            // Another reader of the source may have had it checked already.
            numeric &= register.isNumeric() || register.number && !register.isNeverNumber();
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
        made.set(register, Arrays.stream(sources).allMatch(made::get));
        unshared.set(register, Arrays.stream(sources).allMatch(unshared::get));
        setSample(register, sample(sources[0]));
        return register;
    }

    private void joinBindings(ValueLoopGraph.Merge merge) {
        for (int i = 0; i < bindings.length; i++) {
            int[] sources = sources(merge, false, i);
            if (sources != null) {
                int home = i < homes.size() ? i : UNASSIGNED;
                int same = findJoined(sources);
                if (same != UNASSIGNED) {
                    bindings[i] = same;
                    continue;
                }
                if (Arrays.stream(sources).anyMatch(this::isCell)) {
                    int cell = joinCells(merge, i, home, sources);
                    bindings[i] = cell == UNASSIGNED && home != UNASSIGNED ? LOST : cell;
                    continue;
                }
                // A path that has not entered the scope of a binding leaves it with the slot's old value. A literal has
                // no register in common with anything else.
                if (Arrays.stream(sources).allMatch(this::isVirtual)) {
                    int literal = joinLiterals(merge, sources);
                    bindings[i] = literal == UNASSIGNED && home != UNASSIGNED ? LOST : literal;
                    continue;
                }
                boolean unknown = Arrays.stream(sources).anyMatch(source -> source < 0)
                        || home != UNASSIGNED && fresh.get(home) && contains(sources, home);
                bindings[i] = unknown ? home == UNASSIGNED ? UNASSIGNED : LOST : join(merge, home, sources);
            }
        }
    }

    /**
     * A variable that not all paths have captured in the same closures. Its value can still be read. Which closures
     * share the variable depends on the path, so nothing assigns or captures it from here on. A closure that all paths
     * know goes on with the variable that it has: a path can only have closed the variable at the end of its scope.
     */
    private int joinCells(ValueLoopGraph.Merge merge, int binding, int home, int[] sources) {
        int[] values = Arrays.stream(sources).map(this::getValue).toArray();
        int value = values[0];
        if (Arrays.stream(values).anyMatch(other -> other != values[0])) {
            boolean unknown = Arrays.stream(values).anyMatch(other -> other < 0)
                    || home != UNASSIGNED && fresh.get(home) && contains(values, home);
            value = unknown ? UNASSIGNED : join(merge, home, values);
        }
        if (value == UNASSIGNED) {
            return UNASSIGNED;
        }
        if (IntStream.range(0, sources.length)
                .noneMatch(i -> isCell(sources[i]) && isShared(merge.edges.get(i), binding))) {
            // The closures have come to their end.
            return value;
        }
        deferred.add(new Cell(value, Cell.LOST, UNASSIGNED));
        return ~(deferred.size() - 1);
    }

    /**
     * A literal in place of one from each path. They need elements or properties of the same number and names. Several
     * names can mean the literal, such as a variable and {@code this} of the method that the loop calls on it, if they
     * mean the same one on each path.
     *
     * @return what the paths have in common, or -1 when they have no common state
     */
    private int joinLiterals(ValueLoopGraph.Merge merge, int[] sources) {
        List<Integer> key = Arrays.stream(sources).boxed().toList();
        Integer known = joined.get(key);
        if (known != null) {
            return known;
        }
        if (!isJoinable(merge, sources)) {
            return UNASSIGNED;
        }
        int[] values = new int[elements(sources[0]).length];
        for (int i = 0; i < values.length; i++) {
            int element = i;
            int[] registers = Arrays.stream(sources).map(source -> elements(source)[element]).toArray();
            values[i] = Arrays.stream(registers).allMatch(register -> register == registers[0])
                    ? registers[0]
                    : join(merge, UNASSIGNED, registers);
        }
        deferred.add(deferred.get(~sources[0]) instanceof ObjectLiteral object
                ? new ObjectLiteral(object.keys, values, object.prototype, object.excluded)
                : new Literal(values, false));
        int literal = ~(deferred.size() - 1);
        joined.put(key, literal);
        return literal;
    }

    /** Several paths out of a loop only close its iterator, wherever they left it. */
    private boolean joinPatterns(int slot, int[] sources) {
        Object first = sources[0] < 0 ? deferred.get(~sources[0]) : null;
        if (first instanceof Cursor || first instanceof Enumerator || first instanceof Traversal) {
            Object ended = withoutNext(first);
            for (int source : sources) {
                if (source >= 0 || !ended.equals(withoutNext(deferred.get(~source)))) {
                    return false;
                }
            }
            deferred.add(ended);
            stack[slot] = ~(deferred.size() - 1);
            return true;
        }
        for (int source : sources) {
            if (source >= 0 || !(deferred.get(~source) instanceof Pattern pattern) || !isLiteral(pattern.source)) {
                return false;
            }
        }
        deferred.add(new Pattern(((Pattern) deferred.get(~sources[0])).source, UNASSIGNED));
        stack[slot] = ~(deferred.size() - 1);
        return true;
    }

    private void joinStack(ValueLoopGraph.Merge merge) {
        for (int slot = 0; slot < sp; slot++) {
            int[] sources = sources(merge, true, slot);
            if (sources == null) {
                continue;
            }
            if (Arrays.stream(sources).allMatch(source -> source >= 0)) {
                stack[slot] = join(merge, UNASSIGNED, sources);
                continue;
            }
            int same = findJoined(sources);
            int literal = same != UNASSIGNED ? same : joinLiterals(merge, sources);
            if (literal != UNASSIGNED) {
                stack[slot] = literal;
            } else if (!joinPatterns(slot, sources)) {
                // Paths that hold different handlers or methods have no common state.
                merge.exit = true;
                return;
            }
        }
    }

    /**
     * Let the closures go on that all paths to a merge know, if some of the paths have assigned a variable of theirs.
     * The variable gets a register for its value, and the closures share it like before. It can hold such a closure
     * itself.
     */
    private void joinVariables(ValueLoopGraph.Merge merge) {
        variables.clear();
        merge.edges.forEach(edge -> variables.add(new HashMap<>()));
        LinkedHashMap<Integer, Integer> cells = new LinkedHashMap<>();
        for (boolean changed = true; changed;) {
            // Whether two paths have the same closure can depend on a variable that comes later.
            changed = false;
            for (int i = 0; i < bindings.length; i++) {
                int[] sources = sources(merge, false, i);
                if (sources != null && !isJoined(sources) && isJoinableVariable(merge, i, sources)) {
                    // What the variable holds follows once all of them are known.
                    deferred.add(Marker.LOST);
                    int cell = ~(deferred.size() - 1);
                    cells.put(cell, i);
                    for (int path = 0; path < sources.length; path++) {
                        variables.get(path).put(sources[path], cell);
                    }
                    changed = true;
                }
            }
        }
        joinedClosures = new HashMap<>(variables.get(0));
        cells.forEach((cell, binding) -> {
            int[] values = Arrays.stream(sources(merge, false, binding)).map(this::getValue).toArray();
            int value = Arrays.stream(values).allMatch(other -> other == values[0])
                    ? values[0]
                    : values[0] < 0
                            ? replace(values[0], joinedClosures)
                            : join(merge, binding < homes.size() ? binding : UNASSIGNED, values);
            deferred.set(~cell, new Cell(value, UNASSIGNED, UNASSIGNED));
        });
    }

    private void jump(int target) {
        if (findActiveLoop(target) == null && repeats(target)) {
            return;
        }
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
     * The register of what an element reads as after a store, or -1. An array and a plain object give back the value. A
     * typed array converts it.
     */
    private int keepValue(int array, int value) {
        JSValue sample = sample(array);
        if (!(sample instanceof JSTypedArray typed)) {
            emitCall(array, ValueLoopGraph.Kind.OTHER).intrinsic = sample != null && sample.getClass() == JSObject.class
                    ? new InlinedFunction.ClassCheck(JSObject.class)
                    : InlinedFunction.ValueCheck.ARRAY;
            sp--;
            return value;
        }
        NumberFunction conversion = typed.getKind().conversion;
        int number = conversion == null ? UNASSIGNED : number(value);
        if (number == UNASSIGNED) {
            needLog();
            return UNASSIGNED;
        }
        emitCall(array, ValueLoopGraph.Kind.OTHER).intrinsic = new InlinedFunction.ClassCheck(typed.getClass());
        sp--;
        if (conversion == NumberFunction.CONVERSION) {
            return number;
        }
        evaluate(new InlinedFunction.Conversion(conversion), number);
        return stack[--sp];
    }

    /** Remember something for the next attempt to decode the plan. */
    private void learn(Lesson lesson) {
        if (lessons == null) {
            doubts.noteInnerLoop();
        } else if (lessons.facts.add(lesson)) {
            lessons.news = true;
        }
    }

    /**
     * End this path at an instruction the plan does not cover.
     *
     * @param ends
     *            whether the path leaves the loop there
     */
    private void leave(boolean ends) {
        graph.discardBlock();
        // A variable cannot have its name from a function that only the dropped operations load.
        shared.subList(sharedBefore, shared.size()).clear();
        ValueLoopGraph.Operation exit = new ValueLoopGraph.Operation(BranchingValueLoop.JUMP, UNASSIGNED, UNASSIGNED,
                UNASSIGNED, block, cost);
        exit.edge = new ValueLoopGraph.Edge(null, ends, false, new int[0], bindings, stores, block, cost);
        graph.add(exit);
        for (ActiveLoop loop : activeLoops) {
            loop.loop.leaves |= !ends;
        }
        reachable = false;
    }

    /** Whether a variable that the next iteration goes on with still belongs to a closure of this one. */
    private boolean leavesCells() {
        for (int i = 0; i < homes.size(); i++) {
            if (isCell(bindings[i]) && !fresh.get(i)) {
                return true;
            }
        }
        return false;
    }

    private void materialize(int slot) {
        int pending = stack[slot];
        int output;
        if (pending < 0 && deferred.get(~pending) instanceof Condition condition) {
            output = store(condition, ValueLoopGraph.Kind.OTHER);
        } else if (isPending(pending)) {
            readPending(deferred.get(~pending));
            output = stack[--sp];
        } else {
            return;
        }
        for (int i = 0; i < sp; i++) {
            stack[i] = stack[i] == pending ? output : stack[i];
        }
    }

    /** Whether a slot holds a literal, or something that contains it. */
    private boolean names(int slot, int literal) {
        return names(slot, literal, new HashSet<>());
    }

    /**
     * @param visited
     *            what cannot contain the literal. Two literals can share a part, so there can be many ways to each one.
     */
    private boolean names(int slot, int literal, Set<Integer> visited) {
        if (slot == literal || slot >= UNASSIGNED || !visited.add(slot)) {
            return slot == literal;
        }
        return Arrays.stream(elements(slot)).anyMatch(element -> names(element, literal, visited));
    }

    /** End this path. The next attempt has a plan that goes on here. */
    private boolean needGeneralPlan() {
        changesObjects = true;
        return false;
    }

    /**
     * End this path at a read that can depend on a store of the iteration. If every iteration gets here, or if that
     * keeps the loop from having a plan that does well, the next one has a log. The store has taken place then before
     * the read.
     *
     * @return false
     */
    private boolean needLog() {
        if (lessons != null && (certain || doubts.needsLog() || !commits())) {
            learn(Lesson.STORES);
        } else {
            doubts.noteMissingLog(certain);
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

    /**
     * Whether a loop around this point has a variable in all of its iterations. A function that exists shares the
     * variable from then on, which the header of the loop cannot say.
     */
    private boolean outlivesIteration(int cell) {
        for (int i = 0; i < bindings.length; i++) {
            if (bindings[i] == cell) {
                int binding = i;
                return activeLoops.stream()
                        .anyMatch(loop -> binding < loop.loop.bindings.length && !loop.skipped.get(binding));
            }
        }
        return false;
    }

    /** Whether a capture of the closure being called is a variable of this iteration. */
    private boolean ownsCapture(int capture) {
        return call != null && call.closure != null && capture < call.closure.cells.length
                && call.closure.cells[capture] != UNASSIGNED;
    }

    /**
     * Make sure that a built-in finds what its code expects. It does so before it looks at the elements, of which there
     * need not be any.
     *
     * @return the register of the new array that it fills, or -1 if it does not create one
     */
    private int prepare(BuiltinCode builtin, int receiver, int callback) {
        emitCall(receiver, ValueLoopGraph.Kind.OTHER).intrinsic = switch (builtin.type()) {
            case MAP -> InlinedFunction.ValueCheck.MAP;
            case SET -> InlinedFunction.ValueCheck.SET;
            case TYPED_ARRAY -> InlinedFunction.ValueCheck.TYPED_ARRAY;
            default -> InlinedFunction.ValueCheck.ARRAY;
        };
        sp--;
        if (callback >= 0) {
            emitCall(callback, ValueLoopGraph.Kind.OTHER).intrinsic = InlinedFunction.ValueCheck.FUNCTION;
            sp--;
        }
        if (!builtin.createsArray()) {
            return UNASSIGNED;
        }
        int capacity = graph.literal(JSNumber.of(0));
        if (builtin.kind() == BuiltinCode.Kind.MAP) {
            emit(ValueLoop.LENGTH, receiver, UNASSIGNED, ValueLoopGraph.Kind.NUMBER);
            capacity = stack[--sp];
        }
        emitCall(receiver, ValueLoopGraph.Kind.OTHER, capacity).intrinsic = ArrayOperation.CREATE_RESULT;
        int result = stack[--sp];
        made.set(result);
        unshared.set(result);
        setSample(result, frame.virtualMachine.context.createJSArray());
        return result;
    }

    /**
     * Prepare the operand stack for a store that takes place at once. A loop has got its element before that. An array
     * pattern that has come to the end of a collection stays there, even if the collection gets more elements. So the
     * interpreter goes on unless the last value has been one of them.
     */
    private void prepareChange() {
        for (int i = 0; i < sp; i++) {
            if (isPending(stack[i])) {
                materialize(i);
            } else if (i <= sp - NumericLoop.Iteration.RECORD_SIZE && isPattern(i)) {
                Object item = deferred.get(~stack[i]);
                int source = graph.literal(JSUndefined.INSTANCE);
                int index = 0;
                if (item instanceof Pattern pattern) {
                    source = isLiteral(pattern.source) ? source : pattern.source;
                    index = isLiteral(pattern.source) ? 0 : pattern.index;
                } else if (item instanceof Traversal traversal && traversal.index >= 0
                        && graph.get(traversal.index).literal instanceof JSNumber number) {
                    index = (int) number.value();
                }
                if (index > 0) {
                    emitCall(source, ValueLoopGraph.Kind.OTHER,
                            graph.literal(JSNumber.of(index - 1))).intrinsic = ArrayOperation.CHECK_ITEM;
                    sp--;
                }
            }
        }
    }

    /** What reads and stores a private field for all steps that name it. */
    private PrivateField privateField(JSPropertyKey name) {
        return privateFields.computeIfAbsent(name, key -> new PrivateField(key.asSymbol()));
    }

    /** What a new object inherits from now. */
    private JSObject prototypeOf(ObjectLiteral literal) {
        return literal.prototype == UNASSIGNED
                ? frame.virtualMachine.context.getObjectPrototype()
                : (JSObject) sample(literal.prototype);
    }

    private boolean push(int slot) {
        if (sp == stack.length) {
            stack = Arrays.copyOf(stack, 2 * sp + 1);
        }
        stack[sp++] = slot;
        return true;
    }

    /** Push a register or an array literal, unless there is none. */
    private boolean pushKnown(int slot) {
        return slot != UNASSIGNED && push(slot);
    }

    /** Stack: empty -> length. What stands for the length of an array only matters if something uses it. */
    private boolean pushLength(int array, boolean discards) {
        if (discards) {
            return push(graph.literal(JSUndefined.INSTANCE));
        }
        emit(ValueLoop.LENGTH, array, UNASSIGNED, ValueLoopGraph.Kind.NUMBER);
        return true;
    }

    /**
     * Stack: callee receiver argument... -> result. A built-in method stores into its receiver, which is what it
     * returns, except that an array returns its new length.
     */
    private boolean putItem(Lookup method, JSNativeCallback.Write write, int base, int[] arguments) {
        if (!general) {
            return needGeneralPlan();
        }
        if (!write.keyed() && arguments.length != 1) {
            return false;
        }
        boolean hidden = unshared.get(method.receiver) && !write.keyed();
        // The result is the length. The next instruction usually drops it.
        boolean discards = write.keyed() || pc < end && code.readOpcode(pc) == OpcodeCodes.DROP;
        if (!discards && !hidden && !logs) {
            learn(Lesson.STORES);
            return false;
        }
        if (hidden) {
            sp = base;
            return findsMethod(method, write) && appendAtOnce(method.receiver, arguments[0], false)
                    && pushLength(method.receiver, discards);
        }
        if (!canStore()) {
            return false;
        }
        ValueLoopGraph.Operation store = store(GeneralValueLoop.PUT_ITEM, method.receiver, UNASSIGNED, arguments);
        store.atom = method.atom;
        store.site = graph.add(write);
        if (!logs) {
            stores = write.keyed() ? stores.withItem() : stores.withElement(method.receiver, UNASSIGNED, UNASSIGNED);
        }
        sp = base;
        return write.keyed() ? push(method.receiver) : pushLength(method.receiver, discards);
    }

    /** What holds a capture or a global at this point, or -1. */
    private int read(ValueLoop.Source source, int index) {
        if (source == ValueLoop.Source.CAPTURE && ownsCapture(index)) {
            return getValue(findCell(index));
        }
        Outer outer = resolve(source, index);
        if (outer == null) {
            return UNASSIGNED;
        }
        if (source == ValueLoop.Source.GLOBAL && CONSTANTS.contains(code.getAtom(index))) {
            // The batch still makes sure that the name means the global.
            int register = input(outer.variable, UNASSIGNED, outer.origin);
            return sample(register) == null ? register : graph.literal(sample(register));
        }
        int home = home(outer.variable);
        if (home == UNASSIGNED || bindings[home] == home) {
            return input(outer.variable, home, outer.origin);
        }
        if (outer.origin != null) {
            // One of the paths that have met here can have left out the test.
            input(outer.variable, home, outer.origin);
        }
        return isKnown(bindings[home]) ? bindings[home] : UNASSIGNED;
    }

    /** What holds an argument of the inlined call. One that the caller has not passed is undefined. */
    private int readArgument(int index) {
        if (call == null) {
            return UNASSIGNED;
        }
        return index < call.argumentCount ? bindings[call.firstArgument + index] : graph.literal(JSUndefined.INSTANCE);
    }

    /** What an object that the plan has created has under a name, as long as no store changes it, or -1. */
    private int readCreated(int object, JSPropertyKey key) {
        // A store that has taken place can have changed the object by way of any name.
        ObjectLiteral literal = logs ? null : objects.get(object);
        int index = literal == null ? UNASSIGNED : literal.find(key);
        return index < 0 ? UNASSIGNED : literal.values[index];
    }

    /** Stack: empty -> value. A key that is not a number can be the name of a property. */
    private boolean readElement(int receiver, int key) {
        Name name = enumerated.get(key);
        if (name != null && name.object == receiver && stores.values().isEmpty()
                && !(sample(receiver) instanceof JSObject object && object.getElementIndices().length > 0)) {
            return separateFields(receiver, null, null) && readNamed(name);
        }
        if (caches.skipsHoles()) {
            // The code of a built-in only has indices, and the read has to find an element.
            key = number(key);
            if (key == UNASSIGNED) {
                return false;
            }
        }
        boolean indexed = caches.skipsHoles() || graph.get(key).unboxed;
        if (!indexed && stores.values().isEmpty() && !(sample(key) instanceof JSNumber)) {
            if (!separateFields(receiver, null, null)) {
                return false;
            }
        } else if (!indexed && (!stores.values().isEmpty() || hasFields())) {
            // Make sure that the key does not name a property that waits for its value.
            key = sample(key) instanceof JSNumber ? number(key) : UNASSIGNED;
            if (key == UNASSIGNED) {
                return needLog();
            }
            indexed = true;
        }
        // Walk back to the last store that could have supplied this element. A different register can
        // still hold the same key. Only distinct numeric constants prove that the indices differ.
        List<ValueLoopGraph.Stores.Store> elements = stores.elements();
        for (int i = elements.size() - 1; i >= 0; i--) {
            ValueLoopGraph.Stores.Store store = elements.get(i);
            if (store.key() >= 0 && graph.get(store.key()).literal instanceof JSNumber written
                    && graph.get(key).literal instanceof JSNumber read && written.value() != read.value()) {
                if (store.receiver() != receiver) {
                    // Another index of another view can still mean the same bytes.
                    emitDistinct(receiver, store.receiver(), true);
                }
                continue;
            }
            if (store.receiver() == receiver && store.key() == key) {
                return pushKnown(keepValue(receiver, store.value()));
            }
            if (!separate(receiver)) {
                return false;
            }
            break;
        }
        ValueLoopGraph.Operation read = emit(indexed ? ValueLoop.ELEMENT : ValueLoop.COMPUTED, receiver, key,
                ValueLoopGraph.Kind.ANY);
        sampleElement(receiver, key);
        return indexed || assignedGlobals.isEmpty() || excludeGlobalObject(read, UNASSIGNED);
    }

    /** Stack: empty -> value. Get what a loop goes on with from a collection. An entry is a list of two registers. */
    private void readEntry(Traversal traversal, boolean tested) {
        CollectionType type = traversal.iteration.type();
        IteratorKind kind = traversal.iteration.kind();
        int source = traversal.source;
        if (type == CollectionType.STRING) {
            readStep(CollectionStep.CHARACTER, source, traversal.index);
            return;
        }
        int key = traversal.index;
        if (type.isKeyed() && (kind != IteratorKind.VALUES || type == CollectionType.SET)) {
            readStep(CollectionStep.KEY, source);
            key = stack[--sp];
        } else if (kind == IteratorKind.KEYS && !tested) {
            // The steps that read something find out by themselves if there is nothing.
            emitCall(source, ValueLoopGraph.Kind.NUMBER, key).intrinsic = CollectionStep.INDEX;
            key = stack[--sp];
        }
        // A set has each value as its key, too.
        int value = key;
        if (kind != IteratorKind.KEYS && type != CollectionType.SET) {
            if (type == CollectionType.MAP) {
                readStep(CollectionStep.VALUE, source);
            } else {
                emit(ValueLoop.ELEMENT, source, traversal.index, ValueLoopGraph.Kind.ANY);
                sampleElement(source, traversal.index);
            }
            value = stack[--sp];
        }
        if (kind == IteratorKind.ENTRIES) {
            defer(new Literal(new int[]{key, value}, false));
        } else {
            push(kind == IteratorKind.KEYS ? key : value);
        }
    }

    /**
     * Stack: empty -> value.
     *
     * @return the register of the value, or -1 when the plan cannot read the field
     */
    private int readField(int receiver, int atom) {
        JSPropertyKey key = caches.getPropertyKey(atom);
        int field = readFieldVariable(receiver, key);
        if (field != UNASSIGNED) {
            push(field);
            return field;
        }
        ValueLoopGraph.Stores.Store store = stores.values().get(key);
        if (store != null) {
            if (store.receiver() != receiver) {
                // The property of another object can be the same one, also by inheritance.
                needLog();
                return UNASSIGNED;
            }
            push(store.value());
            return store.value();
        }
        int known = readCreated(receiver, key);
        if (known != UNASSIGNED) {
            push(known);
            return known;
        }
        if (!separateFields(receiver, key, caches.getFieldReadCache(atom))) {
            return UNASSIGNED;
        }
        ValueLoopGraph.Operation read = emit(ValueLoop.FIELD, receiver, UNASSIGNED, ValueLoopGraph.Kind.ANY);
        read.atom = atom;
        int register = stack[sp - 1];
        loaded.put(register, new Loaded(new Lookup(receiver, atom), code));
        setSample(register, sampleField(receiver, atom));
        // The property can be a global that the plan assigns, as in globalThis.x.
        return !assignedGlobals.contains(code.getAtom(atom)) || excludeGlobalObject(read, atom) ? register : UNASSIGNED;
    }

    /**
     * The register that has a property of an object now, because the plan assigns it and the object stays the same, or
     * -1.
     */
    private int readFieldVariable(int object, JSPropertyKey key) {
        Outer field = findField(object, key);
        int home = field == null ? UNASSIGNED : home(field.variable);
        if (home == UNASSIGNED) {
            return UNASSIGNED;
        }
        input(field.variable, home, field.origin);
        return isKnown(bindings[home]) ? bindings[home] : UNASSIGNED;
    }

    /** Stack: empty -> value. What an instance has from its class under a name. A getter needs the interpreter. */
    private boolean readInherited(int instance, int atom) {
        int prototype = ((ObjectLiteral) deferred.get(~instance)).prototype;
        return sampleField(prototype, atom) != null && readField(prototype, atom) != UNASSIGNED;
    }

    /** What holds a local at this point, or -1. */
    private int readLocal(int local) {
        if (!isReadable(local)) {
            return UNASSIGNED;
        }
        int slot = getValue(bindings[firstLocal + local]);
        return call == null && slot == local ? input(local) : slot;
    }

    /** Stack: empty -> value. The property of an object under a name that a {@code for...in} loop over it has given. */
    private boolean readNamed(Name name) {
        ValueLoopGraph.Operation read = emitCall(name.object, ValueLoopGraph.Kind.ANY, name.index);
        read.intrinsic = Enumeration.VALUE;
        JSValue object = sample(name.object);
        setSample(stack[sp - 1],
                object == null ? null : Enumeration.VALUE.evaluate(frame.virtualMachine.context, object, 1, 0, 0));
        return assignedGlobals.isEmpty() || excludeGlobalObject(read, UNASSIGNED);
    }

    /** Stack: empty -> value. Get the element or the name that a loop goes on with. */
    private void readPending(Object pending) {
        if (pending instanceof Entry entry) {
            readEntry(entry.traversal, entry.tested);
            return;
        }
        if (pending instanceof Item item) {
            emit(ValueLoop.ELEMENT, item.array, item.index, ValueLoopGraph.Kind.ANY);
            sampleElement(item.array, item.index);
            return;
        }
        Name name = (Name) pending;
        emit(ValueLoop.ELEMENT, name.names, name.index, ValueLoopGraph.Kind.STRING);
        sampleElement(name.names, name.index);
        enumerated.put(stack[sp - 1], name);
    }

    /** Stack: empty -> value. */
    private boolean readPrivate(int object, JSPropertyKey key) {
        if (isObjectLiteral(object)) {
            ObjectLiteral literal = (ObjectLiteral) deferred.get(~object);
            int index = literal.find(key);
            return index >= 0 && push(literal.values[index]);
        }
        if (object < 0) {
            return false;
        }
        int field = readFieldVariable(object, key);
        if (field != UNASSIGNED) {
            return push(field);
        }
        ValueLoopGraph.Stores.Store store = stores.values().get(key);
        if (store != null) {
            return store.receiver() == object ? push(store.value()) : needLog();
        }
        int known = readCreated(object, key);
        if (known != UNASSIGNED) {
            return push(known);
        }
        if (!separateFields(object, key, null)) {
            return false;
        }
        PrivateField read = privateField(key);
        emitCall(object, ValueLoopGraph.Kind.ANY).intrinsic = read;
        JSValue holder = sample(object);
        setSample(stack[sp - 1], holder == null
                ? null
                : read.evaluate(frame.virtualMachine.context, holder, 0, JSUndefined.INSTANCE, JSUndefined.INSTANCE));
        return true;
    }

    /** Stack: empty -> value. */
    private void readStep(CollectionStep step, int source, int... arguments) {
        emitCall(source, ValueLoopGraph.Kind.ANY, arguments).intrinsic = step;
        JSValue known = sample(source);
        setSample(stack[sp - 1],
                known == null ? null : step.evaluate(frame.virtualMachine.context, known, arguments.length, 0, 0));
    }

    /** The register of {@code this}, or -1. */
    private int readThis() {
        if (call != null && call.hasReceiver) {
            return bindings[call.receiver()];
        }
        if (call != null && !call.target.isArrow() && call.target.isStrict()) {
            return graph.literal(JSUndefined.INSTANCE);
        }
        // Everything else depends on the function alone: an arrow function has captured it.
        if (call == null) {
            return input(new ValueLoop.Variable(ValueLoop.Source.THIS, 0), UNASSIGNED, null);
        }
        return call.function.dynamic
                ? UNASSIGNED
                : input(new ValueLoop.Variable(ValueLoop.Source.THIS, 0, call.function.key), UNASSIGNED,
                        new InlinedFunction.Receiver(call.function));
    }

    private Region region() {
        return new Region(call, code, caches, merges, certainEntry, first, body, end, firstLocal, locals, loops,
                entered, settledBeforeRepeat, pc);
    }

    /**
     * Go back to the start of a loop in an inlined function, whose body then follows once more. That needs a loop test
     * with a certain outcome, as the arguments of a call and constants have. Another loop could run any number of
     * times.
     */
    private boolean repeats(int target) {
        if (call == null || target < first || target >= pc) {
            return false;
        }
        if (settled == settledBeforeRepeat || repeats == MAX_REPEATS || graph.size() > MAX_OPERATIONS) {
            // The next attempt has a plan with this loop.
            learn(new Lesson(call.target.getTemplate(), target, null));
            return false;
        }
        repeats++;
        settledBeforeRepeat = settled;
        pc = target;
        return true;
    }

    /**
     * What a slot holds after a literal has become an object or another literal. Anything that contains it becomes a
     * new one, because other paths still know the old one.
     *
     * @param replaced
     *            the replacements so far, which keep what is the same object the same
     */
    private int replace(int slot, HashMap<Integer, Integer> replaced) {
        if (slot >= UNASSIGNED) {
            return slot;
        }
        Integer known = replaced.get(slot);
        if (known != null) {
            return known;
        }
        int result = slot;
        Object item = deferred.get(~slot);
        int[] own = elements(slot);
        int[] elements = Arrays.stream(own).map(element -> replace(element, replaced)).toArray();
        if (!Arrays.equals(elements, own)) {
            deferred.add(item instanceof ObjectLiteral object
                    ? new ObjectLiteral(object.keys, elements, object.prototype, object.excluded)
                    : item instanceof Pattern pattern
                            ? new Pattern(elements[0], pattern.index)
                            : item instanceof Closure closure
                                    ? new Closure(closure.identity, closure.model, elements, closure.receiver)
                                    : item instanceof Cell cell
                                            ? new Cell(elements[0], cell.closure, cell.capture)
                                            : item instanceof BoundFunction
                                                    ? new BoundFunction(elements)
                                                    : new Literal(elements, ((Literal) item).arguments));
            result = ~(deferred.size() - 1);
        }
        replaced.put(slot, result);
        return result;
    }

    /** Let every name of a literal mean what it has become. An element of another literal is one, too. */
    private void replaceAll(int literal, int result) {
        HashMap<Integer, Integer> replaced = new HashMap<>();
        replaced.put(literal, result);
        for (int i = 0; i < sp; i++) {
            stack[i] = replace(stack[i], replaced);
        }
        for (int i = 0; i < bindings.length; i++) {
            bindings[i] = replace(bindings[i], replaced);
        }
    }

    /** The plan only starts while iterating an array runs no script. */
    private void requireArrayIteration() {
        looked.add("next");
        graph.input(new ValueLoop.Variable(ValueLoop.Source.ARRAY_ITERATION, 0), UNASSIGNED, true, null, true);
    }

    /** Have each batch check that iterating a collection runs no script. */
    private CollectionIterator requireIteration(CollectionIterator iterator) {
        looked.add("next");
        IterationCondition condition = new IterationCondition(iterator.iteration.type(), !iterator.implicit);
        graph.input(new ValueLoop.Variable(ValueLoop.Source.ARRAY_ITERATION, 1, condition), UNASSIGNED, true, condition,
                true);
        return iterator;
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
     * The variable that a capture or a global of the code means, under the name that the plan has for it. A closure can
     * have captured a local of the function with the loop, or the same variable as another closure.
     *
     * @return null when the function has no such capture, or when it changes from one iteration to the next
     */
    private Outer resolve(ValueLoop.Source source, int index) {
        if (call == null) {
            return new Outer(new ValueLoop.Variable(source, index), null);
        }
        if (source == ValueLoop.Source.GLOBAL) {
            String name = code.getAtom(index);
            Integer atom = globals.get(name);
            GlobalVariableCache cache = atom != null
                    ? frame.caches.getGlobalVariableCache(atom)
                    : caches.getGlobalVariableCache(index);
            if (cache.get(frame.virtualMachine.context) == null) {
                // The instructions that name the global need not have run in this function.
                cache.record(frame.virtualMachine.context);
            }
            return atom != null
                    ? new Outer(new ValueLoop.Variable(source, atom), null)
                    : new Outer(new ValueLoop.Variable(source, 0, name), new InlinedFunction.Global(cache));
        }
        InlinedFunction.Capture capture = new InlinedFunction.Capture(call.function, index);
        for (InlinedFunction.Shared known : shared) {
            if (known.capture().equals(capture)) {
                return new Outer(known.variable(), known.origin());
            }
        }
        VarRef varRef = call.function.dynamic ? null : capture.find(samples);
        if (varRef == null) {
            return null;
        }
        Outer outer = resolve(varRef);
        if (outer == null) {
            outer = new Outer(new ValueLoop.Variable(source, index, call.function.key), capture);
        }
        shared.add(new InlinedFunction.Shared(capture, outer.variable, outer.origin));
        return outer;
    }

    /** The variable that a capture shares with the function that has the loop or with another capture, or null. */
    private Outer resolve(VarRef varRef) {
        int local = InlinedFunction.Closures.findLocal(varRef, frame, declared);
        if (local >= 0) {
            return new Outer(new ValueLoop.Variable(ValueLoop.Source.LOCAL, local), null);
        }
        for (int i = 0; i < frame.varRefs.length; i++) {
            if (frame.varRefs[i] != null && varRef.isSameBinding(frame.varRefs[i])) {
                return new Outer(new ValueLoop.Variable(ValueLoop.Source.CAPTURE, i), null);
            }
        }
        for (InlinedFunction.Shared known : shared) {
            VarRef other = known.capture().find(samples);
            if (other != null && varRef.isSameBinding(other)) {
                return new Outer(known.variable(), known.origin());
            }
        }
        return null;
    }

    /** Go on with the code around a finally block or a call. */
    private void restore(Region region) {
        call = region.call;
        code = region.code;
        caches = region.caches;
        merges = region.merges;
        certainEntry = region.certainEntry;
        first = region.first;
        body = region.body;
        end = region.end;
        firstLocal = region.firstLocal;
        locals = region.locals;
        loops = region.loops;
        entered = region.entered;
        settledBeforeRepeat = region.settledBeforeRepeat;
        pc = region.pc;
    }

    /**
     * Stack: the operands of the caller, operand... result -> the operands of the caller, result. The last instruction
     * goes on after the call, unless another path has returned before.
     */
    private boolean returnValue() {
        int result = call.construction == null ? stack[sp - 1] : constructed(stack[sp - 1]);
        if (result == UNASSIGNED || !isMovable(result)) {
            return false;
        }
        stack[call.depth] = result;
        sp = call.depth + 1;
        if (pc == end && call.result.edges.isEmpty()) {
            return true;
        }
        for (int i = 0; i < sp; i++) {
            materialize(i);
        }
        ValueLoopGraph.Operation jump = new ValueLoopGraph.Operation(BranchingValueLoop.JUMP, UNASSIGNED, UNASSIGNED,
                UNASSIGNED, block, cost);
        jump.edge = new ValueLoopGraph.Edge(call.result, false, false, Arrays.copyOf(stack, sp),
                Arrays.copyOf(bindings, call.bindings), stores, block, cost);
        call.result.edges.add(jump.edge);
        graph.add(jump);
        reachable = false;
        return true;
    }

    /** Move the top of a part of the stack below the rest of it. */
    private boolean rotate(int from, int to) {
        int top = stack[to];
        for (int i = from; i <= to; i++) {
            if (!isMovable(stack[i])) {
                return false;
            }
        }
        System.arraycopy(stack, from, stack, from + 1, to - from);
        stack[from] = top;
        return true;
    }

    /** What a register would hold now, or null. */
    private JSValue sample(int register) {
        JSValue literal = graph.get(register).literal;
        return literal != null ? literal : register < samples.length ? samples[register] : null;
    }

    /** Let the object that a step creates have a sample, from which later reads and calls learn what it inherits. */
    private void sampleCreation(int prototype, int[] elements, Creation creation) {
        JSValue[] values = new JSValue[elements.length];
        for (int i = 0; i < values.length; i++) {
            JSValue value = sample(elements[i]);
            values[i] = value != null ? value : graph.get(elements[i]).unboxed ? JSNumber.of(0) : JSUndefined.INSTANCE;
        }
        setSample(stack[sp - 1], creation.create(frame.virtualMachine.context,
                prototype == UNASSIGNED ? null : sample(prototype), values));
    }

    /** Any element is as good as the one that the iteration reads. */
    private void sampleElement(int receiver, int key) {
        JSValue object = sample(receiver);
        // The next plan is for elements that need not exist, if this one keeps meeting one.
        graph.get(stack[sp - 1]).prefersNumber = !graph.isCautious() && (object instanceof JSTypedArray typed
                ? !typed.hasBigIntElements()
                : object instanceof JSObject holder && holder.hasUnboxedElements());
        expectsNumbers |= graph.get(stack[sp - 1]).prefersNumber;
        JSValue index = sample(key);
        JSValue element = object == null || index == null ? null : ValueLoop.computed(object, index);
        setSample(stack[sp - 1], element != null || object == null ? element : ValueLoop.element(object, 0));
    }

    /**
     * The value that a read of a data property finds now, or null. The property cache learns about the receiver if it
     * does not know it, because the steps depend on the cache.
     */
    private JSValue sampleField(int receiver, int atom) {
        JSValue known = sample(receiver);
        if (known == null) {
            return null;
        }
        JSContext context = frame.virtualMachine.context;
        JSPropertyCache cache = caches.getFieldReadCache(atom);
        JSValue value = cache.get(context, known);
        return value != null ? value : cache.recordGet(context, known);
    }

    /**
     * Make sure that a read of an array does not depend on a store that waits for the end of the iteration. Iterations
     * in which the array is one that gets an element need the interpreter.
     */
    private boolean separate(int array) {
        int[] others = stores.elements().stream().mapToInt(ValueLoopGraph.Stores.Store::receiver).distinct().toArray();
        if (contains(others, array)) {
            return needLog();
        }
        for (int other : others) {
            emitDistinct(array, other, false);
        }
        return true;
    }

    /**
     * Make sure that a step does not use an object in place of one whose property has a register. Its name in the plan
     * is another one. An object that stays the same takes one check for a batch, and any other one a check for each
     * iteration.
     *
     * @param key
     *            the name of the property that the step uses, or null for all of them
     * @param cache
     *            the cache with which the step reads the property, and which can find it in a prototype, or null
     * @return false when the property has to go without a register, or when the path ends here
     */
    private boolean separateFields(int object, JSPropertyKey key, JSPropertyCache cache) {
        for (int home = ownLocals; home < homes.size(); home++) {
            if (!(homes.get(home).owner() instanceof ObjectField.Name field)
                    || key != null && !key.equals(field.key())) {
                continue;
            }
            int holder = findHolder(field);
            if (holder == UNASSIGNED || holder == object || sample(holder) == sample(object)
                    || graph.isDoubtful(APART)) {
                excludedFields.add(homes.get(home));
                return false;
            }
            boolean stable = made.get(object) || isStable(object);
            if (!stable && !general) {
                return needGeneralPlan();
            }
            if (!stable) {
                emitDistinct(object, holder, false);
            }
            fieldNames.add(new FieldName(holder, made.get(object) || !stable ? UNASSIGNED : object, cache));
        }
        return true;
    }

    /**
     * Make sure that no two registers have the same property of one object, which can have two names in the loop.
     *
     * @return false when they do now
     */
    private boolean separateHolders() {
        for (int i = ownLocals; i < homes.size(); i++) {
            for (int j = ownLocals; j < i; j++) {
                if (homes.get(i).owner() instanceof ObjectField.Name first
                        && homes.get(j).owner() instanceof ObjectField.Name second
                        && first.key().equals(second.key())) {
                    int holder = findHolder(first);
                    int other = findHolder(second);
                    if (holder == UNASSIGNED || other == UNASSIGNED) {
                        continue;
                    }
                    if (sample(holder) == sample(other) || graph.isDoubtful(APART)) {
                        excludedFields.add(homes.get(i));
                        return false;
                    }
                    fieldNames.add(new FieldName(holder, other, null));
                }
            }
        }
        return true;
    }

    /**
     * Make sure that the methods that a batch finds once do not depend on a property that the loop assigns, although
     * the names are the same, as in {@code stats.max = Math.max(stats.max, x)}.
     */
    private boolean separateMethods() {
        for (InlinedFunction.Method method : methods) {
            String name = method.caches().getPropertyKey(method.atom()).asString();
            for (int object : stored.getOrDefault(name, Set.of())) {
                if (!isStable(object) || sample(object) == sample(method.receiver()) || graph.isDoubtful(APART)) {
                    return false;
                }
                fieldNames.add(
                        new FieldName(object, method.receiver(), method.caches().getFieldReadCache(method.atom())));
            }
        }
        return true;
    }

    private void setSample(int register, JSValue value) {
        if (register >= samples.length) {
            samples = Arrays.copyOf(samples, 2 * register);
        }
        samples[register] = value;
    }

    /** The outcome of a test that is the same in every iteration, or null. */
    private Boolean settle(int test, int left, int right) {
        ValueLoopGraph.Register first = graph.get(left);
        ValueLoopGraph.Register second = graph.get(right);
        JSValue firstLiteral = first.literal;
        JSValue secondLiteral = second.literal;
        if (firstLiteral == null || secondLiteral == null) {
            boolean differs = switch (test) {
                case BranchingValueLoop.NULLISH, BranchingValueLoop.UNDETECTABLE -> first.isPrimitive();
                case BranchingValueLoop.SAME ->
                    first.isPrimitive() && isNullish(right) || second.isPrimitive() && isNullish(left);
                default -> false;
            };
            return differs ? Boolean.FALSE : null;
        }
        return switch (test) {
            case BranchingValueLoop.EQUAL, BranchingValueLoop.SAME ->
                Interpreter.strictEquals(firstLiteral, secondLiteral);
            case BranchingValueLoop.LESS -> ((JSNumber) firstLiteral).value() < ((JSNumber) secondLiteral).value();
            case BranchingValueLoop.LESS_EQUAL ->
                ((JSNumber) firstLiteral).value() <= ((JSNumber) secondLiteral).value();
            case BranchingValueLoop.NULLISH, BranchingValueLoop.UNDETECTABLE -> isNullish(left);
            case BranchingValueLoop.TRUTHY -> Interpreter.truthy(firstLiteral);
            default -> null;
        };
    }

    /**
     * Prepare the operand stack and the variables for the header of a loop. What the plan has not computed or created
     * so far has to exist, unless the loop leaves it alone and belongs to an inlined function.
     *
     * @return false when some of it cannot
     */
    private boolean settleState(boolean commits, BitSet changing, BitSet skipped) {
        for (int i = 0; i < sp; i++) {
            materialize(i);
            if (commits && isVirtual(stack[i]) && !create(i)) {
                return false;
            }
            // The loop itself needs an array to go through.
            boolean needed = commits
                    || i == sp - NumericLoop.Iteration.RECORD_SIZE && code.readOpcode(pc) == OpcodeCodes.FOR_OF_NEXT;
            if (needed && stack[i] < 0 && deferred.get(~stack[i]) instanceof Pattern pattern
                    && isVirtual(pattern.source) && !createHeld(pattern.source)) {
                return false;
            }
        }
        for (int i = 0; i < bindings.length; i++) {
            if (skipped.get(i) || !commits && !changing.get(i)) {
                continue;
            }
            int value = isCell(bindings[i]) ? getValue(bindings[i]) : bindings[i];
            if (isVirtual(value) && !createHeld(value)) {
                return false;
            }
        }
        for (int i = 0; i < bindings.length; i++) {
            if (!skipped.get(i) && isCell(bindings[i])
                    && (commits || changing.get(i) && ((Cell) deferred.get(~bindings[i])).closure != UNASSIGNED)) {
                // The functions that share the variable exist already, or have to when the interpreter takes over.
                return false;
            }
        }
        return true;
    }

    /**
     * Make sure that a read of all values of an object does not depend on a store that waits for the end of the
     * iteration, or on a global that the plan holds in a register. Iterations in which it does need the interpreter.
     */
    private boolean settleValues(int object) {
        if (!separateFields(object, null, null)) {
            return false;
        }
        if (!separate(object)) {
            return false;
        }
        if (stores.objects().isEmpty() && assignedGlobals.isEmpty()) {
            return true;
        }
        if (!general) {
            return needGeneralPlan();
        }
        if (stores.objects().contains(object)) {
            return needLog();
        }
        for (int other : stores.objects()) {
            emitDistinct(object, other, false);
        }
        if (assignedGlobals.isEmpty()) {
            return true;
        }
        ValueLoop.Variable variable = new ValueLoop.Variable(ValueLoop.Source.GLOBAL_OBJECT, UNASSIGNED,
                call == null ? null : call.function.key);
        if (graph.isDoubtful(variable)) {
            return false;
        }
        emitDistinct(object, inputGlobalObject(variable), false);
        return true;
    }

    /** A shape with the names of an object literal, or null when shapes cannot be shared for it. */
    private JSShape shapeOf(ObjectLiteral literal) {
        JSShape shape = frame.virtualMachine.context.getRootShape();
        for (JSPropertyKey key : literal.keys) {
            shape = shape.addProperty(key, JSShape.DEFAULT_DATA);
        }
        return shape.isShared() ? shape : null;
    }

    /**
     * Stack: callee function argument... -> array. The array that {@code Array.prototype.slice.call(arguments, 1)}
     * creates is another list of registers.
     *
     * @param function
     *            what the call passes the arguments object to
     * @return false when it is another function, or when the plan does not know the indices
     */
    private boolean sliceArguments(int function, int receiver, int[] arguments, int base) {
        if (function < 0 || !(sample(function) instanceof JSNativeFunction slice)
                || !slice.canCallDirect(frame.virtualMachine.context, ArrayPrototype.SLICE)) {
            return false;
        }
        int[] elements = elements(receiver);
        int[] range = {0, elements.length};
        for (int i = 0; i < Math.min(arguments.length, range.length); i++) {
            if (arguments[i] < 0 || !(graph.get(arguments[i]).literal instanceof JSNumber number)
                    || number.value() != (int) number.value()) {
                return false;
            }
            int index = (int) number.value();
            range[i] = index < 0 ? Math.max(elements.length + index, 0) : Math.min(index, elements.length);
        }
        sp = base;
        cost++;
        emitCheck(function, ArrayPrototype.SLICE);
        sp--;
        return defer(new Literal(Arrays.copyOfRange(elements, range[0], Math.max(range[0], range[1])), false));
    }

    /**
     * What a call gets as its arguments from an array, or null when the plan does not know how many there are.
     *
     * @param array
     *            a stack slot, which can also hold null or undefined for a call without arguments
     */
    private int[] spread(int array) {
        if (isLiteral(array)) {
            return elements(array);
        }
        if (array < 0) {
            return null;
        }
        if (isNullish(array)) {
            return new int[0];
        }
        return sample(array) instanceof JSArray sample && sample.getLength() <= MAX_CREATED
                ? unpack(array, (int) sample.getLength())
                : null;
    }

    /**
     * Stack: object -> enumerator. A loop goes through the names that an ordinary object has at the start. A plan can
     * only add elements, and takes nothing away.
     */
    private boolean startEnumeration() {
        cost++;
        if (lessons == null) {
            doubts.noteInnerLoop();
        }
        if (lessons == null || !hasValues(1)) {
            return false;
        }
        int object = stack[--sp];
        if (!separate(object)) {
            return false;
        }
        JSValue known = sample(object);
        JSValue list = known == null ? null : Enumeration.NAMES.evaluate(frame.virtualMachine.context, known, 0, 0, 0);
        if (list == null) {
            return false;
        }
        emitCall(object, ValueLoopGraph.Kind.OTHER).intrinsic = Enumeration.NAMES;
        int names = stack[--sp];
        setSample(names, list);
        return defer(new Enumerator(object, names, graph.literal(JSNumber.of(0))));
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
        if (isPending(stack[sp - 1])) {
            materialize(sp - 1);
        }
        if (stack[sp - 1] < 0 && deferred.get(~stack[sp - 1]) instanceof Traversal) {
            return defer(Marker.RECORD) && defer(Marker.RECORD);
        }
        int source = stack[--sp];
        CollectionType type = source < 0 ? null : CollectionType.of(sample(source));
        if (type != null && type != CollectionType.ARRAY) {
            return startTraversal(CollectionIteration.of(type), source, true) && defer(Marker.RECORD)
                    && defer(Marker.RECORD);
        }
        if (source < 0 && !isLiteral(source)) {
            return false;
        }
        requireArrayIteration();
        return defer(new Pattern(source, 0)) && defer(Marker.RECORD) && defer(Marker.RECORD);
    }

    /**
     * Stack: collection -> iterator. A batch checks once that iterating such a collection runs no script.
     *
     * @param implicit
     *            whether the loop looks for the iterator itself, or a method has returned it
     */
    private boolean startTraversal(CollectionIteration iteration, int source, boolean implicit) {
        CollectionStep.Start start = new CollectionStep.Start(iteration.type(), implicit);
        JSContext context = frame.virtualMachine.context;
        JSValue known = sample(source);
        JSValue started = known == null
                ? null
                : start.evaluate(context, known, 0, JSUndefined.INSTANCE, JSUndefined.INSTANCE);
        if (started == null) {
            return false;
        }
        requireIteration(new CollectionIterator(iteration, source, implicit));
        emitCall(source, ValueLoopGraph.Kind.OTHER).intrinsic = start;
        setSample(stack[sp - 1], started);
        return defer(new Traversal(iteration, stack[--sp], graph.literal(JSNumber.of(0))));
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

    /** Store into an object that exists, at the end of the iteration or at once. */
    private ValueLoopGraph.Operation store(int opcode, int receiver, int key, int... arguments) {
        if (logs || opcode == GeneralValueLoop.APPEND) {
            prepareChange();
        }
        ValueLoopGraph.Operation store = new ValueLoopGraph.Operation(opcode, receiver, key, UNASSIGNED, block, cost);
        store.arguments = arguments;
        store.caches = caches;
        return graph.add(store);
    }

    /** Stack: array index value -> value. */
    private boolean storeElement() {
        if (!general) {
            return needGeneralPlan();
        }
        int name = stack[sp - 2];
        if (isText(name) || !graph.get(name).unboxed && sample(name) instanceof JSString) {
            return storeNamed();
        }
        if (!canStore()) {
            return false;
        }
        int value = stack[sp - 1];
        int key = number(stack[sp - 2]);
        int array = stack[sp - 3];
        if (key == UNASSIGNED || logs && !createCopies()) {
            // A plain object can be the source of a copy that the plan has not made yet.
            return false;
        }
        store(GeneralValueLoop.PUT_ELEMENT, array, key, value);
        if (!logs) {
            stores = stores.withElement(array, stack[sp - 2], value);
        }
        sp -= 3;
        return push(value);
    }

    /**
     * Assign a property that an object has already.
     *
     * @param atom
     *            the name in the code that is being decoded, or -1 for a private one
     */
    private boolean storeField(int object, JSPropertyKey key, int atom, int value) {
        Outer field = findField(object, key);
        if (field != null) {
            int home = home(field.variable);
            if (home != UNASSIGNED) {
                input(field.variable, home, field.origin);
                assigned.set(home);
                bindings[home] = value;
                return true;
            }
            if (findsFields && !excludedFields.contains(field.variable) && !graph.isRejecting(field.variable)
                    && ObjectField.isReplaceable(frame.virtualMachine.context, sample(object), key)) {
                if (unassigned == null) {
                    unassigned = new Assignment(field.variable, mayBeNumber(sample(value)));
                }
                return false;
            }
        }
        if (!separateFields(object, key, null)) {
            return false;
        }
        if (!general) {
            return needGeneralPlan();
        }
        if (!canStore() || made.get(object) && !(logs && !isPrivate(key)
                ? ((JSObject) sample(object)).hasOwnProperty(key)
                : ((JSObject) sample(object)).hasOwnPrivatePropertyDirect(key))) {
            // A store only replaces what a property holds.
            return false;
        }
        if (logs && !createCopies()) {
            return false;
        }
        ValueLoopGraph.Operation store = store(GeneralValueLoop.PUT_VALUE, object, UNASSIGNED, value);
        store.atom = atom;
        store.intrinsic = atom == UNASSIGNED ? privateField(key) : null;
        if (!logs) {
            stores = stores.withValue(key, object, value);
        }
        return true;
    }

    /**
     * Stack: object name value -> value. No later step can tell if it reads the same property. So the store cannot
     * wait, and takes a log.
     */
    private boolean storeNamed() {
        if (lessons == null) {
            doubts.noteMissingLog(certain);
            return false;
        }
        if (!logs) {
            learn(Lesson.STORES);
            return false;
        }
        int value = stack[sp - 1];
        int object = stack[sp - 3];
        if (!separateFields(object, null, null) || !createCopies()) {
            return false;
        }
        store(GeneralValueLoop.PUT_COMPUTED, object, stack[sp - 2], value);
        sp -= 3;
        return push(value);
    }

    /** Stack: value object -> value. */
    private boolean storeValue(int atom) {
        String name = code.getAtom(atom);
        if (sp > 1 && isObjectLiteral(stack[sp - 1])) {
            // The name of an inherited property could belong to a setter.
            ObjectLiteral literal = (ObjectLiteral) deferred.get(~stack[sp - 1]);
            JSPropertyKey key = caches.getPropertyKey(atom);
            if (literal.find(key) < 0 && !inheritsNothing(literal, key) || !define(sp - 1, key, sp - 2)) {
                return false;
            }
            sp--;
            return true;
        }
        if (!storesValues || !hasValues(2)) {
            return false;
        }
        int object = stack[sp - 1];
        if (!storeField(object, caches.getPropertyKey(atom), atom, stack[sp - 2])) {
            return false;
        }
        sp--;
        stored.computeIfAbsent(name, key -> new HashSet<>()).add(object);
        return true;
    }

    /** Stack: iterator next close [operands] -> iterator next close [operands] value done, for a loop over an array. */
    private boolean takeElement(int slot, Cursor cursor) {
        if (cursor.index < 0 || !separate(cursor.array)) {
            return false;
        }
        cost++;
        // The array can grow while the loop goes through it.
        emit(ValueLoop.LENGTH, cursor.array, UNASSIGNED, ValueLoopGraph.Kind.NUMBER);
        int length = stack[--sp];
        deferred.add(new Cursor(cursor.array, increment(cursor.index)));
        stack[slot] = ~(deferred.size() - 1);
        return defer(new Item(cursor.array, cursor.index))
                && compare(BranchingValueLoop.LESS, cursor.index, length, false);
    }

    /** Stack: iterator next close [operands] -> iterator next close [operands] value done, for another collection. */
    private boolean takeEntry(int slot, Traversal traversal) {
        cost++;
        CollectionType type = traversal.iteration.type();
        int source = traversal.source;
        int index = traversal.index;
        int next;
        if (index < 0) {
            return false;
        }
        // A loop tests if there is something left before it takes the value. A pattern only takes the value.
        boolean tested = pc < end && code.readOpcode(pc) == OpcodeCodes.IF_TRUE;
        if (type.isKeyed()) {
            for (int i = 0; i < sp; i++) {
                if (stack[i] < 0 && deferred.get(~stack[i]) instanceof Entry entry
                        && entry.traversal.source == source) {
                    // The cursor moves on.
                    materialize(i);
                }
            }
            if (stores.items()) {
                return needLog();
            }
            emitCall(source, ValueLoopGraph.Kind.NUMBER, index).intrinsic = CollectionStep.ADVANCE;
            int found = stack[--sp];
            CollectionStep.ADVANCE.evaluate(frame.virtualMachine.context, sample(source), 1, 0, 0);
            next = increment(index);
            deferred.add(traversal.at(next));
            stack[slot] = ~(deferred.size() - 1);
            return defer(new Entry(traversal, tested)) && compare(BranchingValueLoop.NONZERO, found, found, false);
        }
        if (!separate(source)) {
            return false;
        }
        if (type == CollectionType.TYPED_ARRAY) {
            emitCall(source, ValueLoopGraph.Kind.NUMBER).intrinsic = CollectionStep.TYPED_LENGTH;
        } else {
            // An array can grow while the loop goes through it.
            emit(ValueLoop.LENGTH, source, UNASSIGNED, ValueLoopGraph.Kind.NUMBER);
        }
        int length = stack[--sp];
        if (type == CollectionType.STRING) {
            emitCall(source, ValueLoopGraph.Kind.NUMBER, index).intrinsic = CollectionStep.NEXT_POSITION;
            next = stack[--sp];
        } else {
            next = increment(index);
        }
        deferred.add(traversal.at(next));
        stack[slot] = ~(deferred.size() - 1);
        return defer(new Entry(traversal, tested)) && compare(BranchingValueLoop.LESS, index, length, false);
    }

    /** Stack: iterator next close [operands] -> iterator next close [operands] value done, for an array pattern. */
    private boolean takeItem(int depth) {
        int slot = sp - depth - NumericLoop.Iteration.RECORD_SIZE;
        if (!isPattern(slot)) {
            return false;
        }
        if (deferred.get(~stack[slot]) instanceof Cursor cursor) {
            return takeElement(slot, cursor);
        }
        if (deferred.get(~stack[slot]) instanceof Traversal traversal) {
            return takeEntry(slot, traversal);
        }
        Pattern pattern = (Pattern) deferred.get(~stack[slot]);
        int index = pattern.index;
        if (index == UNASSIGNED) {
            return false;
        }
        defer(new Pattern(pattern.source, index + 1));
        stack[slot] = stack[--sp];
        if (isLiteral(pattern.source)) {
            int[] elements = elements(pattern.source);
            boolean done = index >= elements.length;
            push(done ? graph.literal(JSUndefined.INSTANCE) : elements[index]);
            return push(graph.literal(JSBoolean.valueOf(done)));
        }
        int key = graph.literal(JSNumber.of(index));
        if (!separate(pattern.source)) {
            return false;
        }
        emitCall(pattern.source, ValueLoopGraph.Kind.ANY, key).intrinsic = ArrayOperation.ITEM;
        sampleElement(pattern.source, key);
        return defer(Marker.DONE);
    }

    /** Stack: enumerator -> enumerator name, where undefined takes the place of a name at the end. */
    private boolean takeName() {
        cost++;
        if (sp == 0 || stack[sp - 1] >= 0 || !(deferred.get(~stack[sp - 1]) instanceof Enumerator enumerator)
                || enumerator.index < 0) {
            return false;
        }
        emit(ValueLoop.LENGTH, enumerator.names, UNASSIGNED, ValueLoopGraph.Kind.NUMBER);
        int count = stack[--sp];
        deferred.add(new Enumerator(enumerator.object, enumerator.names, increment(enumerator.index)));
        stack[sp - 1] = ~(deferred.size() - 1);
        return defer(new Name(enumerator.object, enumerator.names, enumerator.index, count));
    }

    /** Stack: empty -> value done, above the iterator of the loop. An iteration only starts when there is a value. */
    private boolean takeNext() {
        cost++;
        looked.add("next");
        emit(GeneralValueLoop.NEXT, UNASSIGNED, UNASSIGNED, ValueLoopGraph.Kind.ANY);
        setSample(stack[sp - 1], next.count() == 0 ? null : next.values()[0]);
        if (values == Values.PAIRS) {
            emit(GeneralValueLoop.NEXT_SECOND, UNASSIGNED, UNASSIGNED, ValueLoopGraph.Kind.ANY);
            setSample(stack[sp - 1], next.count() == 0 ? null : next.seconds()[0]);
            sp -= 2;
            defer(new Literal(new int[]{stack[sp], stack[sp + 1]}, false));
        }
        return push(graph.literal(JSBoolean.FALSE));
    }

    /**
     * Whether a store finds an initialized binding. It tests one from outside of the body even where nothing reads it,
     * or where only some paths have.
     */
    private boolean testLocal(int local) {
        if (!isReadable(local)) {
            return false;
        }
        if (call == null && (bindings[local] == local
                || !fresh.get(local) && graph.isDoubtful(new ValueLoop.Variable(ValueLoop.Source.LOCAL, local)))) {
            input(local);
        }
        return true;
    }

    /**
     * Stack: key object -> boolean. A store into a property only replaces its value, and one of an element can add it.
     */
    private boolean testProperty() {
        int object = stack[--sp];
        int key = stack[--sp];
        if (!separate(object)) {
            return false;
        }
        emitCall(object, ValueLoopGraph.Kind.ANY, key).intrinsic = PropertyTest.IN;
        JSValue known = sample(object);
        JSValue name = sample(key);
        setSample(stack[sp - 1],
                known == null || name == null
                        ? null
                        : PropertyTest.IN.evaluate(frame.virtualMachine.context, known, 1, name, JSUndefined.INSTANCE));
        return true;
    }

    /**
     * Read a short array into registers at the spread, before later operands can change it. A guard checks the observed
     * length and iterator even when every read forwards a store. A pending append could change the length that the
     * guard sees, so accept only overwrites at known indices.
     */
    private int[] unpack(int source, int length) {
        if (graph.size() + length + 1 > MAX_OPERATIONS) {
            return null;
        }
        for (ValueLoopGraph.Stores.Store store : stores.elements()) {
            if (store.key() < 0 || !(graph.get(store.key()).literal instanceof JSNumber key) || key.value() >= length) {
                needLog();
                return null;
            }
        }
        int expected = graph.literal(JSNumber.of(length));
        emitCall(source, ValueLoopGraph.Kind.OTHER, expected).intrinsic = ArrayOperation.CHECK_LENGTH;
        sp--;
        int[] registers = new int[length];
        for (int i = 0; i < length; i++) {
            if (!readElement(source, graph.literal(JSNumber.of(i)))) {
                return null;
            }
            registers[i] = stack[--sp];
        }
        return registers;
    }

    /** A name for what a binding holds, by which the attempts to decode a nest know it. */
    private ValueLoop.Variable variableAt(int binding) {
        return binding < homes.size()
                ? homes.get(binding)
                : new ValueLoop.Variable(ValueLoop.Source.LOCAL, ownLocals + binding - homes.size());
    }

    /** Change an argument, which is not the parameter. A missing one stays undefined. */
    private boolean writeArgument(int index, int slot) {
        if (call == null) {
            return false;
        }
        if (index < call.argumentCount) {
            bindings[call.firstArgument + index] = slot;
            return index >= call.parameters || writeLocal(index, slot);
        }
        return true;
    }

    private boolean writeLocal(int local, int slot) {
        boolean fixed = call == null
                ? isHeaderLocal(local)
                // The elements of the arguments object would change, too.
                : call.mapsArguments && local < call.parameters;
        if (local >= locals || fixed) {
            return false;
        }
        if (isCell(bindings[firstLocal + local])) {
            return assignCell(bindings[firstLocal + local], slot);
        }
        bindings[firstLocal + local] = slot;
        return true;
    }

    private static boolean contains(int[] sources, int register) {
        for (int source : sources) {
            if (source == register) {
                return true;
            }
        }
        return false;
    }

    /** The stack slots and variables that hold these literals of the paths to a merge. */
    private static long countNames(ValueLoopGraph.Merge merge, int[] sources) {
        ValueLoopGraph.Edge first = merge.edges.get(0);
        IntPredicate onStack = slot -> IntStream.range(0, sources.length)
                .allMatch(i -> merge.edges.get(i).stack[slot] == sources[i]);
        IntPredicate inBindings = slot -> IntStream.range(0, sources.length)
                .allMatch(i -> merge.edges.get(i).bindings[slot] == sources[i]);
        return IntStream.range(0, first.stack.length).filter(onStack).count()
                + IntStream.range(0, first.bindings.length).filter(inBindings).count();
    }

    /**
     * Decode a counted loop, and decode it again each time another variable has proved doubtful.
     *
     * @param end
     *            where the loop step begins
     * @param doubts
     *            the variables that have stopped an earlier plan. A path that reads one loads it for itself.
     * @return null when no iteration could complete
     */
    public static ValueLoop decode(StackFrame frame, NumericLoopDecoder.Header loop, int end, ValueLoop.Doubts doubts) {
        return decode(frame, loop, null, null, loop.body(), end, doubts, false);
    }

    private static ValueLoop decode(StackFrame frame, NumericLoopDecoder.Header loop, Values values,
            JSIterator.Ahead next, int body, int end, ValueLoop.Doubts doubts, boolean general) {
        return decode(frame, loop, values, next, body, end, doubts, general, null);
    }

    private static ValueLoop decode(StackFrame frame, NumericLoopDecoder.Header loop, Values values,
            JSIterator.Ahead next, int body, int end, ValueLoop.Doubts doubts, boolean general, Lessons lessons) {
        ArrayList<Assignment> assignments = new ArrayList<>();
        HashSet<ValueLoop.Variable> excludedFields = new HashSet<>();
        boolean complete = general;
        boolean storesValues = true;
        while (true) {
            ValueLoopDecoder decoder = new ValueLoopDecoder(frame, loop, values, next, body, end, doubts, assignments,
                    excludedFields, storesValues, general, lessons);
            ValueLoop plan = decoder.decode(doubts);
            if (lessons != null && lessons.news && lessons.facts.size() < MAX_LESSONS) {
                lessons.news = false;
                continue;
            }
            if (assignments.removeIf(assignment -> excludedFields.contains(assignment.variable))) {
                continue;
            }
            if (decoder.unassigned != null && decoder.unassigned.isField()) {
                assignments.add(decoder.unassigned);
                continue;
            }
            if (decoder.conflicts) {
                storesValues = false;
                continue;
            }
            if (general && loop != null && (plan == null || decoder.assignsHeader)) {
                ValueLoop other = decodeGeneral(frame, body - NumericLoopDecoder.HEADER_SIZE, end + OpcodeCodes.SIZE_U8,
                        doubts);
                return other != null ? other : plan;
            }
            if (decoder.changesObjects && !complete) {
                complete = true;
                ValueLoop other = decode(frame, loop, values, next, body, end, doubts, true);
                if (other != null) {
                    return other;
                }
            }
            if (decoder.unassigned == null || assignments.stream().filter(assignment -> !assignment.isField())
                    .count() == MAX_ASSIGNED_BY_CALLS) {
                return plan;
            }
            assignments.add(decoder.unassigned);
        }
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
    public static GeneralValueLoop decodeGeneral(StackFrame frame, int header, int end, ValueLoop.Doubts doubts) {
        return (GeneralValueLoop) decode(frame, null, null, null, header, end, doubts, true);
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
     * @param next
     *            the next value, if there is one
     * @return null when no iteration could complete
     */
    public static GeneralValueLoop decodeIteration(StackFrame frame, int header, int end, ValueLoop.Doubts doubts,
            boolean pairs, JSIterator.Ahead next) {
        return (GeneralValueLoop) decode(frame, null, pairs ? Values.PAIRS : Values.SINGLE, next, header, end, doubts,
                true);
    }

    /**
     * Decode a loop with other loops inside, whose steps become a part of the plan.
     *
     * @param header
     *            where an iteration begins
     * @param end
     *            the last jump back to the header
     * @param pairs
     *            whether the iterator of a {@code for...of} loop gives entries
     * @param next
     *            the next value of the iterator, if there is one, or null for another loop
     * @return null when there is no loop inside, or when the plan could not contain it
     */
    public static LoopNest decodeNest(StackFrame frame, int header, int end, ValueLoop.Doubts doubts, boolean pairs,
            JSIterator.Ahead next) {
        if (frame.virtualMachine.loopCompilationThreshold == Long.MAX_VALUE) {
            // Only generated code runs such a plan.
            return null;
        }
        Values values = next == null ? null : pairs ? Values.PAIRS : Values.SINGLE;
        return decode(frame, null, values, next, header, end, doubts, true, new Lessons()) instanceof LoopNest nest
                ? nest
                : null;
    }

    /** Whether the plan knows what a variable holds. */
    private static boolean isKnown(int binding) {
        return binding != UNASSIGNED && binding != LOST;
    }

    private static boolean isPrivate(JSPropertyKey key) {
        return key.isSymbol() && key.asSymbol().isPrivateName();
    }

    private static boolean mayBeNumber(JSValue value) {
        return value == null || value instanceof JSNumber;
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

    /** The iterator or the enumerator of a loop after its last step, or anything else as it is. */
    private static Object withoutNext(Object item) {
        if (item instanceof Traversal traversal) {
            return traversal.at(UNASSIGNED);
        }
        if (item instanceof Cursor cursor) {
            return new Cursor(cursor.array, UNASSIGNED);
        }
        return item instanceof Enumerator enumerator
                ? new Enumerator(enumerator.object, enumerator.names, UNASSIGNED)
                : item;
    }

    /**
     * A loop inside of the loop whose code is being decoded.
     *
     * @param call
     *            the call that the loop belongs to, or null
     * @param end
     *            the end of the last jump back to the header
     * @param changing
     *            for each parameter of the loop, the binding that has it, or the complement of a stack slot
     * @param stack
     *            the operand stack at the header
     * @param skipped
     *            the bindings that have no value at the header
     */
    private record ActiveLoop(ValueLoopGraph.InnerLoop loop, Call call, int end, int[] changing, int[] stack,
            BitSet skipped) {
        /** Whether an iteration can give a binding, or the complement of a stack slot, another value. */
        boolean changes(int place) {
            return contains(changing, place);
        }
    }

    /**
     * What a decoded plan has found out for the next one about a variable that inlined functions assign.
     *
     * @param number
     *            whether the variable can hold a number, as far as anyone can tell now
     */
    private record Assignment(ValueLoop.Variable variable, boolean number) {
        boolean isField() {
            return variable.source() == ValueLoop.Source.PROPERTY;
        }
    }

    /**
     * The condition that binding a function runs no script.
     *
     * @param function
     *            the register of the function
     */
    private record Bindable(int function) implements ValueLoop.Origin {
        @Override
        public JSValue load(ValueLoop.Input input, StackFrame frame, JSValue[] values) {
            return values[function] instanceof JSBytecodeFunction target && JSBoundFunction.canBind(target)
                    ? JSUndefined.INSTANCE
                    : null;
        }

        @Override
        public int source() {
            return function;
        }
    }

    /**
     * A bound function that does not exist yet.
     *
     * @param values
     *            the function that it calls, what that has as {@code this}, and the arguments in front of those of the
     *            call
     */
    private record BoundFunction(int[] values) {
    }

    /** An inlined call. The fields of the decoder describe its code while the call is the innermost one. */
    private static final class Call {
        final int argumentCount;
        /** The number of bindings that belong to the callers. */
        final int bindings;
        /** The register of the function. */
        final int callee;
        final Call caller;
        /**
         * The closure of this iteration that the call runs, as it was at the start of the call, or null. The binding
         * after the arguments holds what has become of it.
         */
        final Closure closure;
        /** What the call creates, or null. */
        final Construction construction;
        /** The depth of the operand stack without the operands of the call. */
        final int depth;
        /** The binding of the first argument. */
        final int firstArgument;
        final InlinedFunction function;
        /**
         * Whether the call decides what {@code this} is, and not the function alone. A binding holds it, or -1 when it
         * is not known.
         */
        final boolean hasReceiver;
        /** Whether there is an arguments object whose elements are the parameters. */
        boolean mapsArguments;
        final int nesting;
        /** The parameters that have a local with their number. */
        final int parameters;
        /** Where the paths that return meet. */
        final ValueLoopGraph.Merge result;
        /** The function that the call would run now. */
        final JSBytecodeFunction target;

        Call(Call caller, InlinedFunction function, JSBytecodeFunction target, int callee, Closure closure,
                Construction construction, boolean hasReceiver, int nesting, int depth, int bindings, int firstArgument,
                int argumentCount, int parameters, ValueLoopGraph.Merge result) {
            this.caller = caller;
            this.closure = closure;
            this.function = function;
            this.target = target;
            this.callee = callee;
            this.construction = construction;
            this.hasReceiver = hasReceiver;
            this.nesting = nesting;
            this.depth = depth;
            this.bindings = bindings;
            this.firstArgument = firstArgument;
            this.argumentCount = argumentCount;
            this.parameters = parameters;
            this.result = result;
        }

        /** The binding of the closure that the call runs. */
        int closure() {
            return firstArgument + argumentCount;
        }

        /** The binding that tells whether {@code this} exists. A derived constructor starts without one. */
        int initialized() {
            return firstArgument + argumentCount + 2;
        }

        /** The binding of {@code this}. */
        int receiver() {
            return firstArgument + argumentCount + 1;
        }
    }

    /**
     * A variable of the iteration that a closure has captured.
     *
     * @param value
     *            what the variable holds
     * @param closure
     *            the register of a function object that has the variable, which nothing assigns any more, or -1 as long
     *            as no such object exists
     * @param capture
     *            the capture of that function that is the variable
     */
    private record Cell(int value, int closure, int capture) {
        /** In place of a closure: some paths have captured the variable in other closures than the rest. */
        static final int LOST = -2;
    }

    /**
     * A function of the iteration that does not exist as an object yet.
     *
     * @param identity
     *            tells it apart from every other function, also from those with the same code and equal variables
     * @param model
     *            the register of the closure from which {@link ClosureCreation} makes this one
     * @param cells
     *            for each capture, the {@link Cell}, or -1 for a variable from outside of the iteration
     * @param receiver
     *            the {@code this} of an arrow function that differs from one iteration to the next, or -1
     */
    private record Closure(int identity, int model, int[] cells, int receiver) {
    }

    /**
     * An iterator of a built-in collection that nothing has stepped yet, and which the plan does without.
     *
     * @param source
     *            the register with the collection
     * @param implicit
     *            whether what iterates the collection looks for the iterator itself, or a method has returned it
     */
    private record CollectionIterator(CollectionIteration iteration, int source, boolean implicit) {
    }

    /** A test whose result nothing has asked for as a value. Its registers never change, so it can wait. */
    private record Condition(int test, int left, int right, boolean expected) {
    }

    /**
     * What {@code new} creates.
     *
     * @param constructor
     *            the register of the constructor, which is {@code new.target}
     * @param prototype
     *            the register of its prototype property
     */
    private record Construction(int constructor, int prototype) {
    }

    /**
     * The iterator of a loop over an array.
     *
     * @param array
     *            the register that holds the array
     * @param index
     *            the register with the index of the next element, or -1 when there is no next step
     */
    private record Cursor(int array, int index) {
    }

    /**
     * What a loop goes on with if a collection has something left.
     *
     * @param tested
     *            whether it only does so then
     */
    private record Entry(Traversal traversal, boolean tested) {
    }

    /**
     * The enumerator of a {@code for...in} loop.
     *
     * @param object
     *            the register that holds the object
     * @param names
     *            the register with a list of its names
     * @param index
     *            the register with the index of the next name, or -1 when there is no next step
     */
    private record Enumerator(int object, int names, int index) {
    }

    /**
     * An object that the plan uses under the same property name as one that it assigns this property of.
     *
     * @param holder
     *            the register of the object that the loop assigns
     * @param other
     *            the register of the object if it stays the same for a batch, or -1
     * @param cache
     *            the cache for reads of the property, which can find it in a prototype, or null
     */
    private record FieldName(int holder, int other, JSPropertyCache cache) {
    }

    /** A guard that later instructions of the same path can share, and the register that has passed it. */
    private record Guard(int source, int output) {
    }

    /** What a {@code try} block has on the stack, and the instruction that has put it there. */
    private record Handler(int position) {
    }

    /** An element that a loop goes on with if there is one. */
    private record Item(int array, int index) {
    }

    /**
     * The condition that iterating a collection runs no script.
     *
     * @param explicit
     *            whether a loop iterates an iterator that a method has returned
     */
    private record IterationCondition(CollectionType type, boolean explicit) implements ValueLoop.Origin {
        @Override
        public JSValue load(ValueLoop.Input input, StackFrame frame, JSValue[] values) {
            IterationGuard guard = frame.virtualMachine.context.getIterationGuard(type);
            return guard != null && (explicit ? guard.isIntactForIterators() : guard.isIntact())
                    ? JSUndefined.INSTANCE
                    : null;
        }
    }

    /**
     * Something about a loop inside that an attempt to decode the plan has found out too late.
     *
     * @param code
     *            the function that the loop belongs to
     * @param variable
     *            a variable that the loop changes, or null if it is not one that repeats its body a certain number of
     *            times
     */
    private record Lesson(Object code, int header, ValueLoop.Variable variable) {
        /** The stores cannot wait for the end of the iteration. */
        static final Lesson STORES = new Lesson(UndoLog.class, 0, null);
    }

    /** What the attempts to decode a nest of loops have found out. */
    private static final class Lessons {
        private final HashMap<Site, JSBytecodeFunction> builtins = new HashMap<>();
        private final IdentityHashMap<Bytecode, LoopCode> codes = new IdentityHashMap<>();
        final Set<Lesson> facts = new HashSet<>();
        /** Whether the last attempt has found out something new. */
        boolean news;

        /** The function that stands for the built-in of a call. Every attempt has the same one. */
        JSBytecodeFunction getFunction(JSContext context, Site site) {
            return builtins.computeIfAbsent(site, key -> key.builtin.createFunction(context, key.count, key.holes));
        }

        LoopCode of(Bytecode code) {
            return codes.computeIfAbsent(code, LoopCode::new);
        }
    }

    /**
     * An array literal, an entry, or the array of a rest parameter, whose elements are in registers. The array itself
     * does not exist yet.
     *
     * @param arguments
     *            whether this is an arguments object, which the plan never creates
     */
    private record Literal(int[] elements, boolean arguments) {
    }

    /** A property that the code of a function has read. Its number for the name means nothing to another function. */
    private record Loaded(Lookup lookup, Bytecode code) {
    }

    /** A method load, which the matching call completes. */
    private record Lookup(int receiver, int atom) {
    }

    private enum Marker {
        /** Whether a pattern has run out of values, which it only drops. */
        DONE,
        /** In place of what a variable holds; see {@link ValueLoopDecoder#LOST}. */
        LOST,
        /** The rest of the iterator record of a pattern. */
        RECORD,
        RETURN
    }

    /**
     * The name of a property that a {@code for...in} loop goes on with if there is one.
     *
     * @param count
     *            the register with the number of names
     */
    private record Name(int object, int names, int index, int count) {
    }

    /**
     * An object that does not exist yet. All of its properties have the attributes that an assignment gives them, and
     * its private fields those that their definition does.
     *
     * @param keys
     *            the property names in order, none of them an array index. A private name is one of them. There is null
     *            in place of a name where the object copies the properties of another one, whose register is the value.
     *            Later names and copies replace what earlier ones have defined.
     * @param prototype
     *            the register of the prototype that the instances of a class have, or -1 for an object literal
     * @param excluded
     *            a shape with the names that the copy at the beginning leaves out, or null
     */
    private record ObjectLiteral(JSPropertyKey[] keys, int[] values, int prototype, JSShape excluded) {
        /** In place of an index: a copy can have brought the property along. */
        static final int HIDDEN = -2;
        /** In place of a prototype: the object is a list of names, which no script sees. */
        static final int NO_PROTOTYPE = -2;

        /** The index of the definition of a property that counts, -1 if there is none, or {@link #HIDDEN}. */
        int find(JSPropertyKey key) {
            for (int i = keys.length - 1; i >= 0; i--) {
                if (keys[i] == null ? !isPrivate(key) : keys[i].equals(key)) {
                    return keys[i] == null ? HIDDEN : i;
                }
            }
            return UNASSIGNED;
        }

        boolean hasCopies() {
            return Arrays.asList(keys).contains(null);
        }

        /** Whether a key is an index. */
        boolean hasElements() {
            return Arrays.stream(keys).anyMatch(key -> key != null && key.toIndex() >= 0);
        }

        /** Whether the other object has the same layout. */
        boolean isSimilar(ObjectLiteral other) {
            return prototype == other.prototype && excluded == other.excluded && Arrays.equals(keys, other.keys);
        }
    }

    /**
     * A variable from outside of the code that is being decoded.
     *
     * @param origin
     *            what loads it, or null when the function with the loop has it
     */
    private record Outer(ValueLoop.Variable variable, ValueLoop.Origin origin) {
    }

    /**
     * What an array pattern takes apart.
     *
     * @param source
     *            the register that holds the array, or the array literal. A store between two steps can turn the
     *            literal into an array.
     * @param index
     *            the element that the next step reads, or -1 when there is no next step
     */
    private record Pattern(int source, int index) {
    }

    /** The name in an access to a private field. */
    private record PrivateName(JSPropertyKey key) {
    }

    /**
     * The condition that the prototype of new objects has the layout for which the plan was made.
     *
     * @param register
     *            the register of the prototype, or -1 for that of a literal
     */
    private record Prototype(InstanceLayout layout, int register) implements ValueLoop.Origin {
        @Override
        public JSValue load(ValueLoop.Input input, StackFrame frame, JSValue[] values) {
            JSValue prototype = register < 0 ? frame.virtualMachine.context.getObjectPrototype() : values[register];
            return prototype instanceof JSObject object && layout.matches(object) ? JSUndefined.INSTANCE : null;
        }

        @Override
        public int source() {
            return register;
        }
    }

    /** The target of an assignment to a global. */
    private record Reference(int atom) {
    }

    /** What the fields of the decoder say about the code around the block or the call that is being decoded. */
    private record Region(Call call, Bytecode code, FunctionCaches caches,
            TreeMap<Integer, ValueLoopGraph.Merge> merges, boolean certainEntry, int first, int body, int end,
            int firstLocal, int locals, TreeMap<Integer, Integer> loops, int entered, int settledBeforeRepeat, int pc) {
    }

    /**
     * A call that finds a built-in. An instruction can call several, and with any number of arguments.
     *
     * @param code
     *            the code with the instruction
     */
    private record Site(Object code, int position, BuiltinCode builtin, int count, boolean holes) {
    }

    /**
     * The iterator of a loop over another collection than an array, or over the indices or the entries of an array.
     *
     * @param source
     *            the register with what {@link CollectionStep.Start} gives for the collection
     * @param index
     *            the register with the number of values so far, or with the position in a string
     */
    private record Traversal(CollectionIteration iteration, int source, int index) {
        Traversal at(int index) {
            return new Traversal(iteration, source, index);
        }
    }

    /** What an iterator gives. */
    private enum Values {
        /** An array of two for each entry. */
        PAIRS,
        SINGLE
    }

}
