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

package com.caoccao.qjs4j.utils.regexp;

import com.caoccao.qjs4j.utils.jvm.JvmClass;
import com.caoccao.qjs4j.utils.jvm.JvmCode;

import java.lang.invoke.MethodHandles;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Turns the program of a hot pattern into JVM bytecode. {@link RegExpMatcher} spends most of its time on reading an
 * instruction, finding its operation and looking up the characters that it accepts. In the generated code an
 * instruction is a few comparisons with constants, and a jump is a jump. HotSpot compiles it with a profile of its own
 * for each pattern. V8 generates machine code for its patterns for the same reasons ({@code src/regexp}).
 * <p>
 * There are two forms. A linear program matches one instruction after another, and only its runs can be tried again
 * with fewer characters. Its positions, captures and choices are local variables, so a match creates nothing but its
 * result. Any other program keeps its state and its choices in a {@link RegExpMatcher}, and calls its methods for
 * everything but matching characters.
 * <p>
 * Both forms find the same matches as the matcher, and charge the same steps to the budgets.
 */
final class RegExpProgramCompiler {
    private static final JvmClass.Member ADVANCES = JvmClass.Member.method(RegExpMatcher.class, "advances",
            boolean.class, int.class, int.class);
    private static final JvmClass.Member AT = JvmClass.Member.method(RegExpMatcher.class, "at", int.class, int.class);
    private static final JvmClass.Member BACK_REFERENCE = JvmClass.Member.method(RegExpMatcher.class,
            "matchBackReference", int.class, int.class, int.class, boolean.class, boolean.class);
    private static final JvmClass.Member BACKTRACK = JvmClass.Member.method(RegExpMatcher.class, "backtrack", int.class,
            int.class);
    private static final JvmClass.Member CHAR_AT = JvmClass.Member.method(String.class, "charAt", char.class,
            int.class);
    private static final JvmClass.Member CHAR_COUNT = JvmClass.Member.staticMethod(Character.class, "charCount",
            int.class, int.class);
    private static final JvmClass.Member CHECK_LIMIT = JvmClass.Member.staticMethod(RegExpMatcher.class,
            "checkBacktrackLimit", void.class, long.class, long.class);
    private static final JvmClass.Member CHOOSE = JvmClass.Member.method(RegExpMatcher.class, "choose", void.class,
            int.class, int.class, int.class);
    private static final JvmClass.Member CLEAR = JvmClass.Member.method(RegExpMatcher.class, "clear", void.class,
            int.class, int.class);
    private static final JvmClass.Member CONTAINS = JvmClass.Member.method(RegExpCharacterSet.class, "contains",
            boolean.class, int.class);
    private static final JvmClass.Member COUNT_DOWN = JvmClass.Member.method(RegExpMatcher.class, "countDown",
            int.class, int.class);
    private static final JvmClass.Member CREATE_MATCHER = JvmClass.Member.staticMethod(RegExpMatcher.class, "create",
            RegExpMatcher.class, RegExpProgram.class, CompiledRegExpProgram.class, String.class, long.class,
            Runnable.class);
    private static final JvmClass.Member CREATE_OFFSETS = JvmClass.Member.method(RegExpMatcher.class, "createOffsets",
            int[].class);
    private static final JvmClass.Member ENDS_LINE = JvmClass.Member.staticMethod(RegExpMatcher.class, "endsLine",
            boolean.class, String.class, int.class);
    private static final JvmClass.Member FIND = JvmClass.Member.method(CompiledRegExpProgram.class, "find", int[].class,
            String.class, int.class, long.class, Runnable.class);
    private static final JvmClass.Member FINISH_RUN = JvmClass.Member.method(RegExpMatcher.class, "finishRun",
            void.class, int.class, int.class, int.class, boolean.class);
    private static final JvmClass.Member INDEX_OF = JvmClass.Member.method(String.class, "indexOf", int.class,
            int.class, int.class);
    private static final JvmClass.Member IS_ASCII = JvmClass.Member.staticMethod(RegExpCharacterSet.class, "isAscii",
            boolean.class, int.class, long.class, long.class);
    private static final JvmClass.Member IS_BOUNDARY = JvmClass.Member.staticMethod(RegExpMatcher.class, "isBoundary",
            boolean.class, String.class, int.class, boolean.class);
    private static final JvmClass.Member IS_INSIDE_PAIR = JvmClass.Member.method(RegExpMatcher.class, "isInsidePair",
            boolean.class, int.class);
    private static final JvmClass.Member LENGTH = JvmClass.Member.method(String.class, "length", int.class);
    private static final JvmClass.Member LOOKAROUND = JvmClass.Member.method(RegExpMatcher.class, "matchLookaround",
            boolean.class, int.class, int.class, boolean.class);
    private static final JvmClass.Member MATCH = JvmClass.Member.method(CompiledRegExpProgram.class, "match",
            boolean.class, RegExpMatcher.class, String.class, int.class, int.class, int.class);
    /** HotSpot does not compile a method with more bytes than this. */
    private static final int MAX_CODE_SIZE = 8000;
    /** The runs of a linear program that can give characters back. Each one has variables of its own. */
    private static final int MAX_LINEAR_CHOICES = 8;
    /** The most ints of a program. The code of a longer one would hardly ever be short enough. */
    private static final int MAX_PROGRAM_SIZE = MAX_CODE_SIZE / 2;
    /** The most ranges of a set that are compared one by one. For others, the characters are bits of a constant. */
    private static final int MAX_RANGES = 2;
    private static final JvmClass.Member MIN = JvmClass.Member.staticMethod(Math.class, "min", int.class, int.class,
            int.class);
    private static final String NAME = RegExpProgramCompiler.class.getPackageName().replace('.', '/')
            + "/GeneratedRegExp";
    private static final JvmClass.Member POLL = JvmClass.Member.method(RegExpMatcher.class, "poll", void.class,
            int.class);
    private static final JvmClass.Member POLL_COUNTDOWN = JvmClass.Member.staticMethod(RegExpMatcher.class, "poll",
            long.class, Runnable.class, long.class, int.class);
    private static final JvmClass.Member POSITION = JvmClass.Member.field(RegExpMatcher.class, "position", int.class);
    private static final JvmClass.Member PREVIOUS = JvmClass.Member.method(RegExpMatcher.class, "previous", int.class,
            int.class);
    private static final JvmClass.Member RESET = JvmClass.Member.method(RegExpMatcher.class, "reset", void.class);
    private static final JvmClass.Member SCAN = JvmClass.Member.method(RegExpMatcher.class, "scan", int.class,
            RegExpCharacterSet.class, int.class, int.class, boolean.class);
    private static final JvmClass.Member SKIP = JvmClass.Member.method(RegExpMatcher.class, "skip", int.class,
            int.class, int.class, int.class);
    private static final JvmClass.Member STARTS_LINE = JvmClass.Member.staticMethod(RegExpMatcher.class, "startsLine",
            boolean.class, String.class, int.class);
    private static final JvmClass.Member STORE = JvmClass.Member.method(RegExpMatcher.class, "store", void.class,
            int.class, int.class);
    private static final int UNBOUNDED = Integer.MAX_VALUE;
    private static final int UNUSED = -1;

    /** The characters behind {@link #position} that have been matched already. */
    private int advance;
    /** The characters behind {@link #position} that the subject is known to have. */
    private int available;
    /** The slot of the limit of the search. */
    private int backtrackLimit;
    private int character;
    private JvmCode code;
    /** What is left before the next poll in a linear program, or -1 if the matcher has it. */
    private int countdown = UNUSED;
    private int input;
    /** Where the jumps of a program lead that is not linear, by the instruction, or null. */
    private JvmCode.Label[] labels;
    private int length;
    /** The end of what a run can match. */
    private int limit;
    private int matcher;
    /** The end of a run. */
    private int next;
    private int position;
    private int probe;
    private final RegExpProgram program;
    /** What the atomic runs of a linear program have skipped since its last choice, or -1 if it has no such run. */
    private int skipped = UNUSED;
    private int start;
    /** The backtracking steps of a linear program. */
    private int steps;
    private final JvmClass type = new JvmClass(NAME, CompiledRegExpProgram.class);

    private RegExpProgramCompiler(RegExpProgram program) {
        this.program = program;
    }

    /** Give a place a number, unless it has one. */
    private void addEntry(List<Integer> entries, int target) {
        addLabel(target);
        if (!entries.contains(target)) {
            entries.add(target);
        }
    }

    private void addLabel(int target) {
        if (labels[target] == null) {
            labels[target] = new JvmCode.Label();
        }
    }

    /** Move the position past the characters that have been matched. */
    private void advance() {
        if (advance != 0) {
            code.increment(position, advance);
            available -= advance;
            advance = 0;
        }
    }

    /**
     * Charge some steps and the ones that the atomic runs since the last choice have made unnecessary, and check the
     * limit.
     */
    private void charge(int retries) {
        code.load(long.class, steps);
        if (skipped != UNUSED) {
            code.load(int.class, skipped).emit(JvmCode.I2L).emit(JvmCode.LADD);
        }
        if (retries > 0) {
            code.push((long) retries).emit(JvmCode.LADD);
        }
        code.store(long.class, steps);
        code.load(long.class, backtrackLimit).load(long.class, steps).invoke(CHECK_LIMIT);
    }

    /** Let the jumps to a label lead here, where nothing is known about the characters that follow. */
    private void enter(JvmCode.Label label) {
        code.bind(label);
        advance = 0;
        available = 0;
    }

    /**
     * Find the places where a path can go on after a failure or where a lookaround starts, and those that jumps lead
     * to.
     *
     * @return the places that need a number. The start of the program has the first one.
     */
    private List<Integer> findEntries() {
        int[] instructions = program.code();
        labels = new JvmCode.Label[instructions.length];
        List<Integer> entries = new ArrayList<>();
        addEntry(entries, 0);
        for (int pc = 0; pc < instructions.length; pc += RegExpProgram.length(instructions[pc])) {
            int following = pc + RegExpProgram.length(instructions[pc]);
            switch (instructions[pc]) {
                case RegExpProgram.GOTO -> addLabel(instructions[pc + 1]);
                case RegExpProgram.LOOP -> addLabel(instructions[pc + 2]);
                case RegExpProgram.LOOKAROUND -> {
                    addLabel(instructions[pc + 2]);
                    addEntry(entries, following);
                }
                case RegExpProgram.RUN -> {
                    if (isRetried(pc)) {
                        addEntry(entries, following);
                    }
                }
                case RegExpProgram.SPLIT -> {
                    addLabel(instructions[pc + 1]);
                    addEntry(entries, instructions[pc + 2]);
                }
                default -> {
                    // The others neither jump nor can be tried again.
                }
            }
        }
        return entries;
    }

    /** Add the search for the first match with a linear program. */
    private void findLinear() {
        JvmCode.Label attempt = new JvmCode.Label();
        JvmCode.Label none = new JvmCode.Label();
        int[] instructions = program.code();
        // Everything that a jump can lead past needs a value in front of the first label.
        startSearch();
        steps = newLocal(long.class);
        countdown = code.addLocal(long.class);
        code.push((long) RegExpEngine.INTERRUPT_POLL_INTERVAL).store(long.class, countdown);
        position = newLocal(int.class);
        if (hasAtomicRun()) {
            skipped = newLocal(int.class);
        }
        int[] captures = new int[program.captureCount() * 2];
        Arrays.fill(captures, UNUSED);
        List<Choice> choices = new ArrayList<>();
        for (int pc = 0; instructions[pc] != RegExpProgram.MATCH; pc += RegExpProgram.length(instructions[pc])) {
            if (instructions[pc] == RegExpProgram.SAVE && captures[instructions[pc + 1]] == UNUSED) {
                captures[instructions[pc + 1]] = newLocal(int.class);
            } else if (instructions[pc] == RegExpProgram.RUN && isRetried(pc)) {
                choices.add(new Choice(newLocal(int.class), newLocal(int.class),
                        skipped == UNUSED ? UNUSED : newLocal(int.class), new JvmCode.Label(), new JvmCode.Label()));
            }
        }
        startAttempt(attempt, none);
        code.load(int.class, start).store(int.class, position);
        if (skipped != UNUSED) {
            code.push(0).store(int.class, skipped);
        }
        JvmCode.Label failed = new JvmCode.Label();
        JvmCode.Label failure = failed;
        int used = 0;
        for (int pc = 0; instructions[pc] != RegExpProgram.MATCH; pc += RegExpProgram.length(instructions[pc])) {
            if (instructions[pc] == RegExpProgram.SAVE) {
                pushPosition().store(int.class, captures[instructions[pc + 1]]);
            } else if (instructions[pc] != RegExpProgram.RUN) {
                matchSimple(pc, failure);
            } else if (isRetried(pc)) {
                Choice choice = choices.get(used++);
                matchRun(pc, failure, choice);
                failure = choice.failure;
            } else {
                matchRun(pc, failure, null);
            }
        }
        returnOffsets(captures);
        for (int i = choices.size() - 1; i >= 0; i--) {
            if (choices.get(i).failure.isUsed()) {
                retry(choices.get(i), i == 0 ? failed : choices.get(i - 1).failure);
            }
        }
        if (failed.isUsed()) {
            enter(failed);
            if (skipped != UNUSED) {
                charge(0);
            }
            startNext(attempt, none);
        }
        finishSearch(none);
    }

    /** Add the search for the first match with a program that keeps its state in a matcher. */
    private void findWithMatcher() {
        JvmCode.Label attempt = new JvmCode.Label();
        JvmCode.Label none = new JvmCode.Label();
        JvmCode.Label failure = new JvmCode.Label();
        startSearch();
        matcher = code.addLocal(RegExpMatcher.class);
        code.push(program, RegExpProgram.class).load(CompiledRegExpProgram.class, 0).load(String.class, input);
        code.load(long.class, backtrackLimit).load(Runnable.class, probe).invoke(CREATE_MATCHER);
        code.store(RegExpMatcher.class, matcher);
        if (program.unicode()) {
            // A search that would start inside a character starts at it.
            JvmCode.Label outside = new JvmCode.Label();
            code.load(RegExpMatcher.class, matcher).load(int.class, start).invoke(IS_INSIDE_PAIR);
            code.jump(JvmCode.IFEQ, outside);
            code.increment(start, -1);
            code.bind(outside);
        }
        startAttempt(attempt, none);
        code.load(RegExpMatcher.class, matcher).invoke(RESET);
        code.load(CompiledRegExpProgram.class, 0).load(RegExpMatcher.class, matcher).load(String.class, input).push(0)
                .load(int.class, start).push(0).invoke(MATCH);
        code.jump(JvmCode.IFEQ, failure);
        code.load(RegExpMatcher.class, matcher).invoke(CREATE_OFFSETS).emit(JvmCode.ARETURN);
        enter(failure);
        startNext(attempt, none);
        finishSearch(none);
    }

    /** Charge the work on the operand stack, and ask the host from time to time whether to go on. */
    private void finishPoll() {
        if (countdown == UNUSED) {
            code.invoke(POLL);
        } else {
            code.invoke(POLL_COUNTDOWN).store(long.class, countdown);
        }
    }

    private void finishSearch(JvmCode.Label none) {
        if (none.isUsed()) {
            code.bind(none);
            code.emit(JvmCode.ACONST_NULL).emit(JvmCode.ARETURN);
        }
        type.addMethod(0, FIND.name(), FIND.descriptor(), code);
    }

    private CompiledRegExpProgram generate() throws IllegalAccessException {
        if (isLinear()) {
            findLinear();
        } else {
            match();
            if (code.size() > MAX_CODE_SIZE) {
                return null;
            }
            findWithMatcher();
        }
        return code.size() > MAX_CODE_SIZE ? null : type.define(MethodHandles.lookup(), CompiledRegExpProgram.class);
    }

    private boolean hasAtomicRun() {
        int[] instructions = program.code();
        for (int pc = 0; pc < instructions.length; pc += RegExpProgram.length(instructions[pc])) {
            if (instructions[pc] == RegExpProgram.RUN && instructions[pc + 4] != 0) {
                return true;
            }
        }
        return false;
    }

    /** Whether each instruction follows the one before it, so that the position and the captures can be variables. */
    private boolean isLinear() {
        if (program.unicode()) {
            return false;
        }
        int choices = 0;
        int[] instructions = program.code();
        for (int pc = 0;; pc += RegExpProgram.length(instructions[pc])) {
            switch (instructions[pc]) {
                case RegExpProgram.MATCH -> {
                    return choices <= MAX_LINEAR_CHOICES;
                }
                case RegExpProgram.RUN -> choices += isRetried(pc) ? 1 : 0;
                case RegExpProgram.SAVE -> {
                    if (instructions[pc + 1] >= program.captureCount() * 2) {
                        return false;
                    }
                }
                case RegExpProgram.CHAR, RegExpProgram.EITHER, RegExpProgram.LINE_END, RegExpProgram.LINE_END_MULTILINE,
                        RegExpProgram.LINE_START, RegExpProgram.LINE_START_MULTILINE, RegExpProgram.PAIR,
                        RegExpProgram.SET, RegExpProgram.WORD_BOUNDARY -> {
                    // These need the position only.
                }
                default -> {
                    return false;
                }
            }
        }
    }

    /** Whether a run can give characters back. */
    private boolean isRetried(int pc) {
        int[] instructions = program.code();
        return instructions[pc + 4] == 0 && instructions[pc + 2] != instructions[pc + 3];
    }

    /** Go on at an instruction. Return whether the one that follows is reached that way. */
    private boolean jump(int target, int following) {
        if (target != following) {
            code.jump(JvmCode.GOTO, labels[target]);
        }
        return target == following;
    }

    /**
     * Jump if the character is in one of some ascending ranges, or if it is outside all of them.
     */
    private void jumpByRanges(int[] ranges, boolean member, JvmCode.Label target) {
        JvmCode.Label other = new JvmCode.Label();
        JvmCode.Label inside = member ? target : other;
        JvmCode.Label outside = member ? other : target;
        for (int i = 0; i < ranges.length; i += 2) {
            boolean last = i + 2 == ranges.length && !member;
            boolean single = ranges[i] == ranges[i + 1];
            if (!single) {
                code.load(int.class, character).push(ranges[i]).jump(JvmCode.IF_ICMPLT, outside);
            }
            code.load(int.class, character).push(ranges[i + 1]);
            // The last comparison falls through to the characters that do not jump.
            if (last) {
                code.jump(single ? JvmCode.IF_ICMPNE : JvmCode.IF_ICMPGT, outside);
            } else {
                code.jump(single ? JvmCode.IF_ICMPEQ : JvmCode.IF_ICMPLE, inside);
            }
        }
        if (other.isUsed()) {
            code.bind(other);
        }
    }

    /** Jump if the character is in a set, or if it is not. */
    private void jumpBySet(RegExpCharacterSet set, boolean member, JvmCode.Label target) {
        if (!set.containsNonAsciiAlike()) {
            code.push(set, RegExpCharacterSet.class).load(int.class, character).invoke(CONTAINS);
            code.jump(member ? JvmCode.IFNE : JvmCode.IFEQ, target);
            return;
        }
        // A set with all other characters is the complement of one that only has ASCII characters.
        boolean complement = set.contains(RegExpCharacterSet.ASCII_SIZE);
        long low = complement ? ~set.ascii(0) : set.ascii(0);
        long high = complement ? ~set.ascii(1) : set.ascii(1);
        boolean inside = member != complement;
        if ((low | high) == 0) {
            if (!inside) {
                // The verifier takes what follows for reachable.
                code.push(0).jump(JvmCode.IFEQ, target);
            }
            return;
        }
        int[] ranges = rangesOf(low, high);
        if (ranges.length <= 2 * MAX_RANGES) {
            jumpByRanges(ranges, inside, target);
            return;
        }
        code.load(int.class, character).push(low).push(high).invoke(IS_ASCII);
        code.jump(inside ? JvmCode.IFNE : JvmCode.IFEQ, target);
    }

    /**
     * Add the method that matches at one position, for a program that is not linear. The choices on the stack of the
     * matcher have the numbers of the places to go on at.
     */
    private void match() {
        code = new JvmCode(type);
        code.addLocal(CompiledRegExpProgram.class);
        matcher = code.addLocal(RegExpMatcher.class);
        input = code.addLocal(String.class);
        int entry = code.addLocal(int.class);
        position = code.addLocal(int.class);
        int base = code.addLocal(int.class);
        length = code.addLocal(int.class);
        code.load(String.class, input).invoke(LENGTH).store(int.class, length);
        character = newLocal(int.class);
        next = newLocal(int.class);
        limit = newLocal(int.class);
        int last = newLocal(int.class);
        int[] instructions = program.code();
        List<Integer> entries = findEntries();
        JvmCode.Label failure = new JvmCode.Label();
        JvmCode.Label resume = new JvmCode.Label();
        JvmCode.Label none = new JvmCode.Label();
        JvmCode.Label[] targets = entries.stream().map(pc -> labels[pc]).toArray(JvmCode.Label[]::new);
        code.bind(resume);
        code.load(int.class, entry).tableSwitch(targets, none);
        boolean reached = false;
        for (int pc = 0; pc < instructions.length; pc += RegExpProgram.length(instructions[pc])) {
            if (labels[pc] != null) {
                if (reached) {
                    advance();
                }
                enter(labels[pc]);
                reached = true;
            }
            if (!reached) {
                continue;
            }
            reached = matchOperation(pc, entries, last, failure);
        }
        code.bind(failure);
        code.load(RegExpMatcher.class, matcher).load(int.class, base).invoke(BACKTRACK).store(int.class, entry);
        code.load(RegExpMatcher.class, matcher).get(POSITION).store(int.class, position);
        code.jump(JvmCode.GOTO, resume);
        code.bind(none);
        code.push(0).emit(JvmCode.IRETURN);
        type.addMethod(0, MATCH.name(), MATCH.descriptor(), code);
    }

    /** Match a character that can be a surrogate pair. */
    private void matchCodePoint(int pc, JvmCode.Label failure) {
        int[] instructions = program.code();
        code.load(int.class, position).load(int.class, length).jump(JvmCode.IF_ICMPGE, failure);
        code.load(RegExpMatcher.class, matcher).load(int.class, position).invoke(AT).store(int.class, character);
        switch (instructions[pc]) {
            case RegExpProgram.CHAR ->
                code.load(int.class, character).push(instructions[pc + 1]).jump(JvmCode.IF_ICMPNE, failure);
            case RegExpProgram.EITHER -> {
                JvmCode.Label found = new JvmCode.Label();
                code.load(int.class, character).push(instructions[pc + 1]).jump(JvmCode.IF_ICMPEQ, found);
                code.load(int.class, character).push(instructions[pc + 2]).jump(JvmCode.IF_ICMPNE, failure);
                code.bind(found);
            }
            default -> jumpBySet(program.sets()[instructions[pc + 1]], false, failure);
        }
        code.load(int.class, position).load(int.class, character).invoke(CHAR_COUNT).emit(JvmCode.IADD);
        code.store(int.class, position);
        available = 0;
    }

    /**
     * Add an instruction of a program that is not linear.
     *
     * @param entries
     *            the places with a number
     * @param last
     *            a variable for the end of the characters that a run has to keep
     * @return whether the next instruction follows, unless a jump leads there
     */
    private boolean matchOperation(int pc, List<Integer> entries, int last, JvmCode.Label failure) {
        int[] instructions = program.code();
        int operation = instructions[pc];
        int first = operation == RegExpProgram.FAIL || operation == RegExpProgram.MATCH ? 0 : instructions[pc + 1];
        int following = pc + RegExpProgram.length(operation);
        if (operation == RegExpProgram.SAVE) {
            code.load(RegExpMatcher.class, matcher).push(first);
            pushPosition().invoke(STORE);
            return true;
        }
        if (widthOf(pc) > 0) {
            matchSimple(pc, failure);
            return true;
        }
        advance();
        switch (operation) {
            case RegExpProgram.RUN -> {
                RegExpCharacterSet set = program.sets()[first];
                int minimum = instructions[pc + 2];
                if (program.unicode()) {
                    scanCodePoints(set, position, instructions[pc + 3], true);
                } else {
                    scan(set, position, instructions[pc + 3], true);
                }
                pollRun(position);
                if (program.unicode()) {
                    code.load(RegExpMatcher.class, matcher).load(int.class, position).push(minimum)
                            .load(int.class, next).invoke(SKIP).store(int.class, last);
                    code.load(int.class, last).load(int.class, next).jump(JvmCode.IF_ICMPGT, failure);
                } else {
                    // The minimum can be too large to add before this check.
                    pushWork(position).push(minimum).jump(JvmCode.IF_ICMPLT, failure);
                    code.load(int.class, position).push(minimum).emit(JvmCode.IADD).store(int.class, last);
                }
                code.load(int.class, next).store(int.class, position);
                if (instructions[pc + 4] != 0 || isRetried(pc)) {
                    code.load(RegExpMatcher.class, matcher).push(Math.max(0, entries.indexOf(following)))
                            .load(int.class, last).load(int.class, next).push(instructions[pc + 4]).invoke(FINISH_RUN);
                }
                available = 0;
            }
            // The ones that match a single code unit have been dealt with.
            case RegExpProgram.CHAR, RegExpProgram.EITHER, RegExpProgram.SET -> matchCodePoint(pc, failure);
            case RegExpProgram.SPLIT -> {
                code.load(RegExpMatcher.class, matcher).push(entries.indexOf(instructions[pc + 2]))
                        .load(int.class, position).load(int.class, position).invoke(CHOOSE);
                return jump(first, following);
            }
            case RegExpProgram.GOTO -> {
                return jump(first, following);
            }
            case RegExpProgram.BACK_REFERENCE -> {
                code.load(RegExpMatcher.class, matcher).push(first).load(int.class, position).push(instructions[pc + 2])
                        .push(instructions[pc + 3]).invoke(BACK_REFERENCE).store(int.class, next);
                code.load(int.class, next).jump(JvmCode.IFLT, failure);
                code.load(int.class, next).store(int.class, position);
                available = 0;
            }
            case RegExpProgram.LOOKAROUND -> {
                code.load(RegExpMatcher.class, matcher).push(entries.indexOf(following)).load(int.class, position)
                        .push(first).invoke(LOOKAROUND);
                code.jump(JvmCode.IFEQ, failure);
                jump(instructions[pc + 2], UNUSED);
                return false;
            }
            case RegExpProgram.CLEAR ->
                code.load(RegExpMatcher.class, matcher).push(first).push(instructions[pc + 2]).invoke(CLEAR);
            case RegExpProgram.STORE ->
                code.load(RegExpMatcher.class, matcher).push(first).push(instructions[pc + 2]).invoke(STORE);
            case RegExpProgram.LOOP -> {
                code.load(RegExpMatcher.class, matcher).push(first).invoke(COUNT_DOWN);
                code.jump(JvmCode.IFNE, labels[instructions[pc + 2]]);
            }
            case RegExpProgram.CHECK_ADVANCE -> {
                code.load(RegExpMatcher.class, matcher).push(first).load(int.class, position).invoke(ADVANCES);
                code.jump(JvmCode.IFEQ, failure);
            }
            case RegExpProgram.PREVIOUS -> {
                code.load(int.class, position).jump(JvmCode.IFLE, failure);
                code.load(RegExpMatcher.class, matcher).load(int.class, position).invoke(PREVIOUS).store(int.class,
                        position);
                available = 0;
            }
            case RegExpProgram.MATCH -> {
                code.push(1).emit(JvmCode.IRETURN);
                return false;
            }
            case RegExpProgram.FAIL -> {
                code.jump(JvmCode.GOTO, failure);
                return false;
            }
            default -> matchSimple(pc, failure);
        }
        return true;
    }

    /**
     * Match a run of a linear program.
     *
     * @param choice
     *            the variables of a run that can give characters back, or null
     */
    private void matchRun(int pc, JvmCode.Label failure, Choice choice) {
        int[] instructions = program.code();
        int minimum = instructions[pc + 2];
        advance();
        scan(program.sets()[instructions[pc + 1]], position, instructions[pc + 3], true);
        pollRun(position);
        if (minimum > 0) {
            pushWork(position).push(minimum).jump(JvmCode.IF_ICMPLT, failure);
        }
        if (choice == null) {
            if (instructions[pc + 4] != 0) {
                code.load(int.class, skipped);
                pushWork(position).push(minimum).emit(JvmCode.ISUB).emit(JvmCode.IADD).store(int.class, skipped);
            }
            code.load(int.class, next).store(int.class, position);
            available = 0;
            return;
        }
        code.load(int.class, position).push(minimum).emit(JvmCode.IADD).store(int.class, choice.minimum);
        code.load(int.class, next).store(int.class, choice.end);
        if (skipped != UNUSED) {
            // A run without anything to give back is not a choice.
            JvmCode.Label complete = new JvmCode.Label();
            code.load(int.class, next).load(int.class, choice.minimum).jump(JvmCode.IF_ICMPEQ, complete);
            code.load(int.class, skipped).store(int.class, choice.before);
            code.push(0).store(int.class, skipped);
            code.bind(complete);
        }
        code.load(int.class, next).store(int.class, position);
        enter(choice.resume);
    }

    /** Match code units, or check a condition that only depends on the position. */
    private void matchSimple(int pc, JvmCode.Label failure) {
        int[] instructions = program.code();
        int operation = instructions[pc];
        int width = widthOf(pc);
        if (width > 0) {
            requireCharacters(pc, failure);
            if (operation == RegExpProgram.SET && program.sets()[instructions[pc + 1]].isAny()) {
                advance++;
                return;
            }
            readCharacter(advance);
            switch (operation) {
                case RegExpProgram.CHAR ->
                    code.load(int.class, character).push(instructions[pc + 1]).jump(JvmCode.IF_ICMPNE, failure);
                case RegExpProgram.EITHER -> {
                    int first = instructions[pc + 1];
                    int second = instructions[pc + 2];
                    jumpByRanges(new int[]{first, first, second, second}, false, failure);
                }
                case RegExpProgram.PAIR -> {
                    code.load(int.class, character).push(instructions[pc + 1]).jump(JvmCode.IF_ICMPNE, failure);
                    readCharacter(advance + 1);
                    code.load(int.class, character).push(instructions[pc + 2]).jump(JvmCode.IF_ICMPNE, failure);
                }
                default -> jumpBySet(program.sets()[instructions[pc + 1]], false, failure);
            }
            advance += width;
            return;
        }
        switch (operation) {
            case RegExpProgram.LINE_START -> pushPosition().jump(JvmCode.IFNE, failure);
            case RegExpProgram.LINE_END -> pushPosition().load(int.class, length).jump(JvmCode.IF_ICMPNE, failure);
            case RegExpProgram.LINE_START_MULTILINE, RegExpProgram.LINE_END_MULTILINE -> {
                code.load(String.class, input);
                pushPosition().invoke(operation == RegExpProgram.LINE_END_MULTILINE ? ENDS_LINE : STARTS_LINE);
                code.jump(JvmCode.IFEQ, failure);
            }
            case RegExpProgram.WORD_BOUNDARY -> {
                code.load(String.class, input);
                pushPosition().push(instructions[pc + 2]).invoke(IS_BOUNDARY);
                code.jump(instructions[pc + 1] == 0 ? JvmCode.IFEQ : JvmCode.IFNE, failure);
            }
            default -> throw new AssertionError(operation);
        }
    }

    private int newLocal(Class<?> type) {
        int slot = code.addLocal(type);
        if (type == long.class) {
            code.push(0L).store(type, slot);
        } else {
            code.push(0).store(type, slot);
        }
        return slot;
    }

    /** Charge the characters from a position to the end of a run; see {@link RegExpMatcher#poll}. */
    private void pollRun(int from) {
        startPoll();
        pushWork(from);
        finishPoll();
    }

    private void pollStep() {
        startPoll();
        code.push(1);
        finishPoll();
    }

    /** Push the position behind the characters that have been matched. */
    private JvmCode pushPosition() {
        code.load(int.class, position);
        return advance == 0 ? code : code.push(advance).emit(JvmCode.IADD);
    }

    /** Push the distance from a position to the end of the run. */
    private JvmCode pushWork(int from) {
        return code.load(int.class, next).load(int.class, from).emit(JvmCode.ISUB);
    }

    private void readCharacter(int distance) {
        code.load(String.class, input).load(int.class, position);
        if (distance != 0) {
            code.push(distance).emit(JvmCode.IADD);
        }
        code.invoke(CHAR_AT).store(int.class, character);
    }

    /** Fail unless the subject has the characters that this instruction and the ones after it need in any case. */
    private void requireCharacters(int pc, JvmCode.Label failure) {
        int[] instructions = program.code();
        if (advance + widthOf(pc) <= available) {
            return;
        }
        int needed = advance;
        // The end of the program is a FAIL.
        for (int index = pc; widthOf(index) > 0 || instructions[index] == RegExpProgram.SAVE;) {
            needed += widthOf(index);
            index += RegExpProgram.length(instructions[index]);
            if (labels != null && labels[index] != null) {
                break;
            }
        }
        available = needed;
        code.load(int.class, length).load(int.class, position).emit(JvmCode.ISUB).push(available);
        code.jump(JvmCode.IF_ICMPLT, failure);
    }

    /**
     * Take the last character back from a run, and match what follows it again.
     *
     * @param failure
     *            where to go on if the run has nothing left to give back
     */
    private void retry(Choice choice, JvmCode.Label failure) {
        // The matcher charges in the same order; see RegExpMatcher.backtrack.
        JvmCode.Label exhausted = new JvmCode.Label();
        enter(choice.failure);
        code.load(int.class, choice.end).load(int.class, choice.minimum).jump(JvmCode.IF_ICMPEQ, exhausted);
        charge(1);
        pollStep();
        code.increment(choice.end, -1).load(int.class, choice.end).store(int.class, position);
        if (skipped != UNUSED) {
            // After its last character, the runs in front of this one are the ones since the last choice.
            JvmCode.Label more = new JvmCode.Label();
            code.push(0).store(int.class, skipped);
            code.load(int.class, position).load(int.class, choice.minimum).jump(JvmCode.IF_ICMPNE, more);
            code.load(int.class, choice.before).store(int.class, skipped);
            code.bind(more);
        }
        code.jump(JvmCode.GOTO, choice.resume);
        code.bind(exhausted);
        if (skipped != UNUSED) {
            charge(0);
            code.push(0).store(int.class, skipped);
        }
        code.jump(JvmCode.GOTO, failure);
    }

    /** Return the start and the end of each capture. One that the program does not save took no part in the match. */
    private void returnOffsets(int[] captures) {
        code.array(int.class, captures.length);
        for (int i = 0; i < captures.length; i++) {
            code.emit(JvmCode.DUP).push(i);
            if (captures[i] == UNUSED) {
                code.push(-1);
            } else {
                code.load(int.class, captures[i]);
            }
            code.emit(JvmCode.IASTORE);
        }
        code.emit(JvmCode.ARETURN);
    }

    /**
     * Find the end of the longest sequence of code units that are all in a set, or all outside it, and leave it in
     * {@link #next}.
     */
    private void scan(RegExpCharacterSet set, int from, int maximum, boolean member) {
        JvmCode.Label again = new JvmCode.Label();
        JvmCode.Label end = new JvmCode.Label();
        int bound = length;
        if (maximum != UNBOUNDED) {
            code.load(int.class, from).push(maximum).load(int.class, length).load(int.class, from).emit(JvmCode.ISUB)
                    .invoke(MIN).emit(JvmCode.IADD).store(int.class, limit);
            bound = limit;
        }
        if (set.isAny() && member) {
            code.load(int.class, bound).store(int.class, next);
            return;
        }
        code.load(int.class, from).store(int.class, next);
        code.bind(again);
        code.load(int.class, next).load(int.class, bound).jump(JvmCode.IF_ICMPGE, end);
        code.load(String.class, input).load(int.class, next).invoke(CHAR_AT).store(int.class, character);
        jumpBySet(set, !member, end);
        code.increment(next, 1).jump(JvmCode.GOTO, again);
        code.bind(end);
    }

    private void scanCodePoints(RegExpCharacterSet set, int from, int maximum, boolean member) {
        code.load(RegExpMatcher.class, matcher).push(set, RegExpCharacterSet.class).load(int.class, from).push(maximum)
                .push(member ? 1 : 0).invoke(SCAN).store(int.class, next);
    }

    /** Start an attempt to match, after the characters that no match starts with. */
    private void startAttempt(JvmCode.Label attempt, JvmCode.Label none) {
        if (program.anchored()) {
            code.load(int.class, start).jump(JvmCode.IFGT, none);
        }
        code.bind(attempt);
        RegExpCharacterSet first = program.first();
        if (first != null && !program.sticky() && !program.anchored()) {
            int single = singleOf(first);
            if (program.unicode()) {
                scanCodePoints(first, start, UNBOUNDED, false);
            } else if (single >= 0) {
                JvmCode.Label found = new JvmCode.Label();
                code.load(String.class, input).push(single).load(int.class, start).invoke(INDEX_OF).store(int.class,
                        next);
                code.load(int.class, next).jump(JvmCode.IFGE, found);
                code.load(int.class, length).store(int.class, next);
                code.bind(found);
            } else {
                scan(first, start, UNBOUNDED, false);
            }
            pollRun(start);
            code.load(int.class, next).store(int.class, start);
        }
        pollStep();
    }

    /** Go on with the next position at which a match can start. */
    private void startNext(JvmCode.Label attempt, JvmCode.Label none) {
        if (program.sticky() || program.anchored()) {
            code.jump(JvmCode.GOTO, none);
            return;
        }
        RegExpCharacterSet run = program.leadingRun();
        if (run != null) {
            if (program.unicode()) {
                scanCodePoints(run, start, UNBOUNDED, true);
            } else {
                scan(run, start, UNBOUNDED, true);
            }
            code.load(int.class, next).store(int.class, start);
        }
        code.load(int.class, start).load(int.class, length).jump(JvmCode.IF_ICMPGE, none);
        if (program.unicode()) {
            code.load(RegExpMatcher.class, matcher).load(int.class, start).push(1).load(int.class, length).invoke(SKIP)
                    .store(int.class, start);
        } else {
            code.increment(start, 1);
        }
        code.jump(JvmCode.GOTO, attempt);
    }

    private void startPoll() {
        if (countdown == UNUSED) {
            code.load(RegExpMatcher.class, matcher);
        } else {
            code.load(Runnable.class, probe).load(long.class, countdown);
        }
    }

    /** Start the method that searches for a match. */
    private void startSearch() {
        code = new JvmCode(type);
        code.addLocal(CompiledRegExpProgram.class);
        input = code.addLocal(String.class);
        start = code.addLocal(int.class);
        backtrackLimit = code.addLocal(long.class);
        probe = code.addLocal(Runnable.class);
        length = code.addLocal(int.class);
        code.load(String.class, input).invoke(LENGTH).store(int.class, length);
        character = newLocal(int.class);
        next = newLocal(int.class);
        limit = newLocal(int.class);
    }

    /** The code units that an instruction matches, or 0 if it can match a surrogate pair or matches none. */
    private int widthOf(int pc) {
        int[] instructions = program.code();
        boolean unicode = program.unicode();
        return switch (instructions[pc]) {
            case RegExpProgram.CHAR -> unicode && !isUnit(instructions[pc + 1]) ? 0 : 1;
            case RegExpProgram.EITHER ->
                unicode && !(isUnit(instructions[pc + 1]) && isUnit(instructions[pc + 2])) ? 0 : 1;
            case RegExpProgram.PAIR -> 2;
            case RegExpProgram.SET -> unicode ? 0 : 1;
            default -> 0;
        };
    }

    static CompiledRegExpProgram compile(RegExpProgram program) throws IllegalAccessException {
        return program.code().length > MAX_PROGRAM_SIZE ? null : new RegExpProgramCompiler(program).generate();
    }

    /** Whether a character is one code unit that is no part of a surrogate pair. */
    private static boolean isUnit(int character) {
        return character <= Character.MAX_VALUE && !Character.isSurrogate((char) character);
    }

    /** The inclusive ranges of the ASCII characters whose bits are set. */
    private static int[] rangesOf(long low, long high) {
        int[] ranges = new int[RegExpCharacterSet.ASCII_SIZE + 1];
        int count = 0;
        for (int character = 0; character < RegExpCharacterSet.ASCII_SIZE; character++) {
            if (!RegExpCharacterSet.isAscii(character, low, high)) {
                continue;
            }
            if (count > 0 && ranges[count - 1] == character - 1) {
                ranges[count - 1] = character;
            } else {
                ranges[count++] = character;
                ranges[count++] = character;
            }
        }
        return Arrays.copyOf(ranges, count);
    }

    /** The only character of a set, or -1. */
    private static int singleOf(RegExpCharacterSet set) {
        if (!set.containsNonAsciiAlike() || set.contains(RegExpCharacterSet.ASCII_SIZE)) {
            return -1;
        }
        int[] ranges = rangesOf(set.ascii(0), set.ascii(1));
        return ranges.length == 2 && ranges[0] == ranges[1] ? ranges[0] : -1;
    }

    /**
     * The variables of a run in a linear program that can give characters back.
     *
     * @param end
     *            the end of the run
     * @param minimum
     *            the end of the characters that it has to keep
     * @param before
     *            what the atomic runs before it have skipped, or -1 if the program has none
     * @param failure
     *            where the instructions after the run go when they fail
     * @param resume
     *            where these instructions start
     */
    private record Choice(int end, int minimum, int before, JvmCode.Label failure, JvmCode.Label resume) {
    }
}
