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

import com.caoccao.qjs4j.core.JSBigInt;
import com.caoccao.qjs4j.core.JSBytecodeFunction;
import com.caoccao.qjs4j.core.JSSymbol;
import com.caoccao.qjs4j.utils.JavaStack;
import com.caoccao.qjs4j.vm.Interpreter;
import com.caoccao.qjs4j.vm.StackFrame;
import com.caoccao.qjs4j.vm.VirtualMachine;
import com.caoccao.qjs4j.vm.bytecode.Bytecode;
import com.caoccao.qjs4j.vm.function.FunctionCaches;
import com.caoccao.qjs4j.vm.function.FunctionTemplate;
import com.caoccao.qjs4j.vm.loop.LoopCode;
import com.caoccao.qjs4j.vm.loop.PrivateField;
import com.caoccao.qjs4j.vm.opcode.Opcode;

import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

/**
 * What the executions of a function have shown, as far as its generated code depends on it: how hot it is, and which
 * instructions work on something else than numbers. It decides when to generate the code, and when to do it again.
 */
public final class FunctionProfile {
    /**
     * The exits because of a wrong assumption after which the code is generated again for the first time. Each time
     * takes as many more.
     */
    private static final int MAX_ASSUMPTIONS = 3;
    private static final int MAX_COMPILATIONS = 24;
    /**
     * The attempts after which the code makes no more assumptions about numbers. An exit leaves the rest of a call to
     * the interpreter, so each attempt can end at the next one of many instructions.
     */
    private static final int MAX_COMPILATIONS_WITH_ASSUMPTIONS = 6;
    /** The most jumps back that the code of a loop makes before a plan gets another chance. */
    private static final int MAX_PAUSE = 1 << 16;
    /** The exits at instructions that generated code cannot do after which it has to show that it is of use. */
    private static final int MAX_USELESS = 200;
    /** The time from one such exit to the next that is worth it. */
    private static final long MIN_USEFUL_NANOS = 10_000;
    /** The runs after which HotSpot has probably compiled the code of a loop, first with C1 and then with C2. */
    private static final int RUNS_BEFORE_C1 = 200;
    private static final int RUNS_BEFORE_C2 = 700;
    /** The jumps back of a run as long as the JVM interprets the code. */
    private static final int WARM_UP_JUMPS = 16;

    /** The exits because of a wrong assumption since the code has been generated. */
    private int assumptions;
    private final Bytecode bytecode;
    private final FunctionCaches caches;
    /** Whether the JVM still interprets the code of the loop that runs. */
    private boolean cold;
    private int compilations;
    private FunctionFacts facts;
    /** When the first of the {@link #useless} exits was. */
    private long firstUseless;
    /** The instructions that do not only work on numbers, or on integers. */
    private final BitSet general = new BitSet();
    /** The variables that a loop can have in another form than the code assumes, with the header of the loop. */
    private final Set<Long> generalInputs = new HashSet<>();
    /** The jumps back that the code of a loop has made in this run, and those that are left. */
    private int jumps;
    private int jumpsLeft;
    /** The loops that generated code only reaches through the interpreter, with the state there. */
    private final Map<Integer, FunctionState> loops = new HashMap<>();
    /** Those of the {@link #general} instructions that the code still makes assumptions about. */
    private final BitSet outdated = new BitSet();
    /** The jumps back after which a plan gets another chance. */
    private int pause = Interpreter.BACKWARD_JUMPS_PER_POLL;
    /** Whether the last run has ended at the header of a loop, to give a plan a chance. */
    private boolean paused;
    private final Map<JSSymbol, PrivateField> privateFields = new IdentityHashMap<>();
    private CompiledRegion region;
    private int runs;
    private boolean unsupported;
    private int useless;

    public FunctionProfile(Bytecode bytecode, FunctionCaches caches) {
        this.bytecode = bytecode;
        this.caches = caches;
    }

    /** Note what the interpreter has at a loop that the code only reaches through the interpreter. */
    void addLoop(int header, FunctionState state) {
        loops.put(header, state);
    }

    private boolean canCompile(VirtualMachine virtualMachine, JSBytecodeFunction function) {
        if (unsupported || virtualMachine.codeRealm == null
                || virtualMachine.loopCompilationThreshold == Long.MAX_VALUE) {
            return false;
        }
        if (compilations >= MAX_COMPILATIONS || !getFacts().supported
                || facts.usesVariables && function.getVarRefs() == null) {
            unsupported = true;
            return false;
        }
        return function.canRunCompiled(virtualMachine.context);
    }

    /** Generate the code of a function that is hot. Return null if there is none. */
    public CompiledFunction compile(VirtualMachine virtualMachine, JSBytecodeFunction function) {
        if (!canCompile(virtualMachine, function)) {
            return null;
        }
        compilations++;
        FunctionTemplate template = function.getTemplate();
        try {
            JavaStack.reserve();
            template.compiled = FunctionCompiler.compile(function, this);
            unsupported = template.compiled == null;
        } catch (IllegalAccessException | RuntimeException | Error e) {
            fail(virtualMachine, e);
        }
        return template.compiled;
    }

    /** The jumps back that an activation makes before its first poll. A loop with a good plan goes there soon. */
    int countFirstJumps() {
        jumpsLeft = pause;
        return caches.getFirstPoll();
    }

    private void discard(FunctionTemplate template) {
        assumptions = 0;
        outdated.clear();
        caches.coolDown();
        template.compiled = null;
        region = null;
    }

    /** It is never worth an error if there is no code. The interpreter does the same. */
    private void fail(VirtualMachine virtualMachine, Throwable failure) {
        // Tests have to notice a mistake in the compiler and code that the JVM rejects.
        assert failure instanceof StackOverflowError : failure;
        if (failure instanceof StackOverflowError) {
            // There can be more room the next time.
            caches.coolDown();
            return;
        }
        unsupported = true;
        if (!(failure instanceof AssertionError || failure instanceof LinkageError
                || failure instanceof RuntimeException)) {
            // The host cannot define classes at run time.
            virtualMachine.loopCompilationThreshold = Long.MAX_VALUE;
        }
    }

    /** Note that a loop can have something else in a variable than its code expects. */
    void generalizeInput(int header, int input) {
        generalInputs.add(inputOf(header, input));
        region = null;
    }

    FunctionFacts getFacts() {
        if (facts == null) {
            facts = new FunctionFacts(bytecode);
        }
        return facts;
    }

    Map<Integer, FunctionState> getLoops() {
        return loops;
    }

    /** What the code knows about the objects with a private field. */
    PrivateField getPrivateField(JSSymbol name) {
        return privateFields.computeIfAbsent(name, PrivateField::new);
    }

    /** Whether the loops of the function run in generated code, or will soon. */
    public boolean hasCode(VirtualMachine virtualMachine) {
        return region != null || !unsupported && virtualMachine.codeRealm != null
                && virtualMachine.loopCompilationThreshold != Long.MAX_VALUE && compilations < MAX_COMPILATIONS;
    }

    boolean isGeneral(int pc) {
        return general.get(pc);
    }

    boolean isGeneralInput(int header, int input) {
        return generalInputs.contains(inputOf(header, input));
    }

    /** Whether the last run of {@link #runRegion} has ended only to give a plan a chance. */
    public boolean isPaused() {
        return paused;
    }

    /** Whether the arguments object of a function shares the parameters. */
    boolean mapsArguments(JSBytecodeFunction function) {
        return !function.isStrict() && !function.isArrow() && !function.hasParameterExpressions();
    }

    /** Note that the interpreter has had to take over at an instruction. */
    void noteExit(StackFrame frame) {
        FunctionTemplate template = ((JSBytecodeFunction) frame.getFunction()).getTemplate();
        int pc = frame.pc;
        if (general.get(pc) && !outdated.get(pc)) {
            // The code makes no assumption there, but it cannot do what the instruction does.
            if (useless++ == 0) {
                firstUseless = System.nanoTime();
            } else if (useless >= MAX_USELESS) {
                useless = 0;
                if (System.nanoTime() - firstUseless < MAX_USELESS * MIN_USEFUL_NANOS) {
                    unsupported = true;
                    discard(template);
                }
            }
            return;
        }
        general.set(pc);
        outdated.set(pc);
        // The other operators work on BigInts as well then, because a script cannot mix them with numbers.
        boolean bigInts = computesWithBigInts(frame);
        if (bigInts && !LoopCode.findLoops(bytecode, 0, bytecode.getLength(), -1).isEmpty()) {
            // The interpreter has a plan for such loops, and combines the operators in a chain.
            unsupported = true;
        }
        if (bigInts || ++assumptions >= MAX_ASSUMPTIONS * compilations) {
            if (bigInts || compilations >= MAX_COMPILATIONS_WITH_ASSUMPTIONS) {
                general.set(0, bytecode.getLength());
            }
            discard(template);
        }
    }

    /** Note that a plan does well. It gets more chances then. */
    public void notePlan() {
        pause = Interpreter.BACKWARD_JUMPS_PER_POLL;
    }

    /** Poll after some jumps back. Return those until the next poll, or 0 to let the interpreter try a plan. */
    int poll(VirtualMachine virtualMachine) {
        virtualMachine.chargeExecutionInterrupt(Interpreter.BACKWARD_JUMPS_PER_POLL);
        jumps += Interpreter.BACKWARD_JUMPS_PER_POLL;
        jumpsLeft -= Interpreter.BACKWARD_JUMPS_PER_POLL;
        if (jumpsLeft > 0) {
            return Interpreter.BACKWARD_JUMPS_PER_POLL;
        }
        paused = true;
        pause = Math.min(2 * pause, MAX_PAUSE);
        if (!cold) {
            caches.pollSoon();
        }
        return 0;
    }

    /**
     * Run a loop from its header on.
     *
     * @return false if nothing has run. Otherwise the frame has the position where the interpreter goes on.
     */
    public boolean runRegion(StackFrame frame) {
        VirtualMachine virtualMachine = frame.virtualMachine;
        paused = false;
        if (region == null) {
            JSBytecodeFunction function = (JSBytecodeFunction) frame.getFunction();
            if (!canCompile(virtualMachine, function) || frame.getDerivedThisRef() != null) {
                return false;
            }
            compilations++;
            runs = virtualMachine.loopCompilationThreshold == 0 ? RUNS_BEFORE_C2 : 0;
            try {
                JavaStack.reserve();
                region = FunctionCompiler.compile(frame, this);
                unsupported = region == null;
            } catch (IllegalAccessException | RuntimeException | Error e) {
                fail(virtualMachine, e);
            }
            if (region == null) {
                return false;
            }
        }
        frame.refundJumps();
        jumps = 0;
        cold = runs < RUNS_BEFORE_C1;
        jumpsLeft = runs < RUNS_BEFORE_C2 ? 0 : pause;
        boolean started;
        frame.inGeneratedCode = true;
        try {
            started = region.run(virtualMachine, frame, cold ? WARM_UP_JUMPS : Interpreter.BACKWARD_JUMPS_PER_POLL);
        } catch (StackOverflowError e) {
            // The code has no handler around the call, so this ends the activation.
            virtualMachine.captureStackOverflow(frame, e);
            return true;
        } finally {
            frame.inGeneratedCode = false;
        }
        if (!started) {
            // Either a variable has something else than the code expects, or it does not know the loop yet.
            region = null;
            return false;
        }
        if (runs < RUNS_BEFORE_C2) {
            runs++;
            pause = Interpreter.BACKWARD_JUMPS_PER_POLL;
        }
        // The interpreter does better than the JVM does with code that it has not compiled.
        paused &= !cold;
        cold = false;
        caches.countJumps(jumps);
        return true;
    }

    /** Whether the instruction at which a frame is computes with a BigInt. */
    private static boolean computesWithBigInts(StackFrame frame) {
        return switch (Opcode.decode(frame.bytecode.getInstructions()[frame.pc])) {
            case ADD, AND, DIV, GT, GTE, LT, LTE, MOD, MUL, OR, SAR, SHL, SUB, XOR ->
                frame.peek(0) instanceof JSBigInt && frame.peek(1) instanceof JSBigInt;
            case DEC, INC, NEG, NOT, POST_DEC, POST_INC -> frame.peek(0) instanceof JSBigInt;
            default -> false;
        };
    }

    private static long inputOf(int header, int input) {
        return (long) header << Integer.SIZE | input;
    }
}
