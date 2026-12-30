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

package com.caoccao.qjs4j.core;

import com.caoccao.qjs4j.builtins.buffer.AtomicsObject;

import java.util.Objects;

/**
 * Runtime configuration options.
 */
public class JSRuntimeOptions {
    /**
     * The stack budget a single activation is charged by the deprecated {@link #setMaxStackSize(long)}.
     *
     * @deprecated the limit is a call depth; use {@link #setMaxCallDepth(int)}
     */
    @Deprecated
    public static final long BYTES_PER_STACK_FRAME = 256;
    /**
     * Default work after which a hot loop or regular expression gets JVM bytecode of its own: about a millisecond of
     * running time. A function gets it after about 4,000 calls. Android cannot define JVM hidden classes, so it
     * defaults to interpretation.
     */
    public static final long DEFAULT_LOOP_COMPILATION_THRESHOLD = isAndroidRuntime() ? -1 : 250_000L;
    /**
     * Default maximum call depth: 10,000 nested activations, about what V8 reaches for plain recursion.
     * <p>
     * Each activation also occupies Java stack — about 0.9 KiB for a plain call — so reaching the limit needs a thread
     * of about 10 MiB. On a smaller stack the JVM runs out first, and that too is reported to the script as a catchable
     * {@code RangeError: Maximum call stack size exceeded}; run evaluations on a thread with a larger stack, or raise
     * {@code -Xss}, to get the full depth.
     */
    public static final int DEFAULT_MAX_CALL_DEPTH = 10_000;
    /**
     * Default ceiling on {@code ArrayBuffer}/{@code SharedArrayBuffer} data blocks: 64 MiB.
     */
    public static final long DEFAULT_MAX_DATA_BLOCK_BYTES = 64 * 1024 * 1024;
    /**
     * Default ceiling on data blocks, under the name that read as a heap limit.
     *
     * @deprecated use {@link #DEFAULT_MAX_DATA_BLOCK_BYTES}
     */
    @Deprecated
    public static final long DEFAULT_MAX_MEMORY_USAGE = DEFAULT_MAX_DATA_BLOCK_BYTES;
    /**
     * Default ceiling on the VM's operand stack: 65,536 slots shared by all active frames, which leaves room for the
     * default call depth with a few operands per frame.
     */
    public static final int DEFAULT_MAX_OPERAND_STACK_SIZE = 65_536;
    /**
     * The default call depth expressed as a deprecated stack budget.
     *
     * @deprecated use {@link #DEFAULT_MAX_CALL_DEPTH}
     */
    @Deprecated
    public static final long DEFAULT_MAX_STACK_SIZE = DEFAULT_MAX_CALL_DEPTH * BYTES_PER_STACK_FRAME;
    /**
     * Default budget of regular expression backtracking steps for a single match attempt.
     * <p>
     * The matcher is a backtracking engine, so a pattern such as {@code /(a+)+$/} takes time exponential in the input
     * length. Without a budget a 40-character input hangs the calling thread indefinitely, which is a single-request
     * denial of service for any embedder that lets guest scripts compile regular expressions. The budget is generous
     * enough that realistic patterns never reach it, and is raised or disabled with
     * {@link #setRegExpBacktrackLimit(long)}.
     */
    public static final long DEFAULT_REGEXP_BACKTRACK_LIMIT = 10_000_000L;
    /**
     * The {@link AtomicsObject} the embedder injected, or null.
     * <p>
     * Null is the ordinary case and means "one per runtime": every {@link JSRuntime} built from these options
     * constructs its own and closes it on shutdown. A non-null value is an agent cluster's shared object, which belongs
     * to whoever injected it and is never closed by a member runtime.
     * <p>
     * These options do not construct one eagerly and hand it to whichever runtime claims it first. That would make the
     * default case indistinguishable from injection: every runtime built from one options object would share a single
     * instance, so closing the first one would take {@code Atomics.waitAsync} away from the others while they were
     * still running.
     */
    protected AtomicsObject atomicsObject;
    /**
     * Whether the TC39 decorators proposal's syntax is accepted. See {@link #setDecoratorsEnabled(boolean)}.
     */
    protected boolean decoratorsEnabled;
    protected boolean javaInteropEnabled;
    protected boolean javaInteropPrivateAccessEnabled;
    protected long loopCompilationThreshold;
    protected int maxCallDepth;
    protected long maxDataBlockBytes;
    protected int maxOperandStackSize;
    protected IJSModuleLoader moduleLoader;
    /**
     * Whether an object that is not extensible refuses private elements too. See
     * {@link #setNonExtensibleAppliesToPrivate(boolean)}.
     */
    protected boolean nonExtensibleAppliesToPrivate;
    /**
     * Whether strict-mode calls in tail position replace the caller's frame (ES2015 proper tail calls). See
     * {@link #setProperTailCalls(boolean)}.
     */
    protected boolean properTailCalls;
    protected long regExpBacktrackLimit;
    protected boolean shadowRealmEnabled;
    protected boolean temporalEnabled;

    public JSRuntimeOptions() {
        decoratorsEnabled = false;
        javaInteropEnabled = false;
        loopCompilationThreshold = DEFAULT_LOOP_COMPILATION_THRESHOLD;
        maxCallDepth = DEFAULT_MAX_CALL_DEPTH;
        maxDataBlockBytes = DEFAULT_MAX_DATA_BLOCK_BYTES;
        maxOperandStackSize = DEFAULT_MAX_OPERAND_STACK_SIZE;
        moduleLoader = null;
        nonExtensibleAppliesToPrivate = false;
        properTailCalls = false;
        regExpBacktrackLimit = DEFAULT_REGEXP_BACKTRACK_LIMIT;
        shadowRealmEnabled = false;
        temporalEnabled = false;
    }

    /**
     * The shared {@link AtomicsObject} an agent cluster coordinates through, if one was injected.
     * <p>
     * A runtime does not read this after construction — it snapshots what it will use — so changing it later cannot
     * alter a runtime that already exists. Read a live runtime's instance from {@link JSRuntime#getAtomicsObject()}.
     *
     * @return the injected instance, or null when each runtime makes its own
     */
    public AtomicsObject getAtomicsObject() {
        return atomicsObject;
    }

    /**
     * The work after which a hot loop or regular expression gets JVM bytecode of its own.
     *
     * @return the number of operations, or a negative number when none does
     * @see #setLoopCompilationThreshold(long)
     */
    public long getLoopCompilationThreshold() {
        return loopCompilationThreshold;
    }

    /**
     * The maximum number of nested activations.
     *
     * @return the maximum call depth
     * @see #setMaxCallDepth(int)
     */
    public int getMaxCallDepth() {
        return maxCallDepth;
    }

    /**
     * The ceiling on {@code ArrayBuffer} and {@code SharedArrayBuffer} data blocks.
     *
     * @return the limit in bytes, or 0 for no limit
     * @see #setMaxDataBlockBytes(long)
     */
    public long getMaxDataBlockBytes() {
        return maxDataBlockBytes;
    }

    /**
     * The ceiling on {@code ArrayBuffer} and {@code SharedArrayBuffer} data blocks.
     *
     * @return the limit in bytes, or 0 for no limit
     * @deprecated the limit bounds data blocks, not memory; use {@link #getMaxDataBlockBytes()}
     */
    @Deprecated
    public long getMaxMemoryUsage() {
        return maxDataBlockBytes;
    }

    /**
     * The ceiling on the VM's operand stack, in slots shared by all active frames.
     *
     * @return the maximum operand stack size
     */
    public int getMaxOperandStackSize() {
        return maxOperandStackSize;
    }

    /**
     * The maximum call depth.
     *
     * @return the maximum number of nested activations
     * @deprecated use {@link #getMaxCallDepth()}
     */
    @Deprecated
    public int getMaxStackDepth() {
        return maxCallDepth;
    }

    /**
     * The maximum call depth expressed as a stack budget of {@link #BYTES_PER_STACK_FRAME} per activation.
     *
     * @return the budget in bytes
     * @deprecated use {@link #getMaxCallDepth()}
     */
    @Deprecated
    public long getMaxStackSize() {
        return maxCallDepth * BYTES_PER_STACK_FRAME;
    }

    /**
     * The host hook every module is located and read through.
     *
     * @return the loader, or null when no module can be loaded
     * @see #setModuleLoader(IJSModuleLoader)
     */
    public IJSModuleLoader getModuleLoader() {
        return moduleLoader;
    }

    /**
     * Get the regular expression backtracking budget for a single match attempt.
     *
     * @return the maximum number of backtracking steps, or 0 for no limit
     */
    public long getRegExpBacktrackLimit() {
        return regExpBacktrackLimit;
    }

    /**
     * Whether an {@link AtomicsObject} was supplied by the embedder rather than left to each runtime.
     *
     * @return true when an instance was injected
     */
    public boolean isAtomicsObjectInjected() {
        return atomicsObject != null;
    }

    /**
     * Whether the TC39 decorators proposal's syntax is accepted.
     *
     * @return true when {@code @decorator} and {@code accessor} class elements parse; false (the default) when they are
     *         syntax errors, as in V8
     */
    public boolean isDecoratorsEnabled() {
        return decoratorsEnabled;
    }

    public boolean isJavaInteropEnabled() {
        return javaInteropEnabled;
    }

    public boolean isJavaInteropPrivateAccessEnabled() {
        return javaInteropPrivateAccessEnabled;
    }

    /**
     * Whether an object that is not extensible refuses private elements too.
     *
     * @return true when adding a private element to such an object is a {@code TypeError}; false (the default) when the
     *         object gets it, as in V8
     */
    public boolean isNonExtensibleAppliesToPrivate() {
        return nonExtensibleAppliesToPrivate;
    }

    /**
     * Whether strict-mode calls in tail position replace the caller's frame.
     *
     * @return true when proper tail calls are compiled; false (the default) when every call keeps its caller's frame
     */
    public boolean isProperTailCalls() {
        return properTailCalls;
    }

    public boolean isShadowRealmEnabled() {
        return shadowRealmEnabled;
    }

    public boolean isTemporalEnabled() {
        return temporalEnabled;
    }

    /**
     * Share one {@link AtomicsObject} between the runtimes of an agent cluster.
     * <p>
     * The instance stays the caller's: no runtime built from these options will close it, and each of them only cancels
     * the waits it started itself. Without this, every runtime makes and owns its own, and
     * {@code Atomics.wait}/{@code notify} coordinate only within that runtime.
     * <p>
     * A runtime snapshots the instance when it is constructed, so setting this afterwards affects only runtimes created
     * later.
     *
     * @param atomicsObject
     *            the shared instance
     * @return this
     */
    public JSRuntimeOptions setAtomicsObject(AtomicsObject atomicsObject) {
        this.atomicsObject = Objects.requireNonNull(atomicsObject);
        return this;
    }

    /**
     * Accept the syntax of the TC39 decorators proposal: {@code @decorator} before a class or a class element, and
     * {@code accessor} fields. Off by default: V8 accepts neither, so {@code class A { accessor x }} is a
     * {@code SyntaxError} and {@code accessor} stays an ordinary element name. Decorators are parsed but not applied;
     * an {@code accessor} field is a getter and setter over a private slot. Test262's {@code decorators} tests turn
     * this on.
     *
     * @param decoratorsEnabled
     *            true to accept the proposal's syntax
     * @return this
     */
    public JSRuntimeOptions setDecoratorsEnabled(boolean decoratorsEnabled) {
        this.decoratorsEnabled = decoratorsEnabled;
        return this;
    }

    /**
     * Install {@code Java.type}, {@code Packages}, {@code java}, {@code javax}, and {@code importClass} in new
     * contexts. Public Java classes and their public members become accessible with the host application's permissions.
     * Disabled by default. Explicit host injection through {@link JSContext#setJavaGlobal(String, Object)} is also
     * available without installing these globals.
     *
     * @param javaInteropEnabled
     *            whether new contexts expose Java class lookup to scripts
     * @return this
     */
    public JSRuntimeOptions setJavaInteropEnabled(boolean javaInteropEnabled) {
        this.javaInteropEnabled = javaInteropEnabled;
        return this;
    }

    /**
     * Allow Java wrappers to expose declared non-public members, including inherited fields and methods. The bridge
     * attempts {@code setAccessible(true)}; Android hidden API and JVM module restrictions still apply. Final fields
     * remain read-only. Disabled by default; configure before creating a context or using its bridge.
     *
     * @param enabled
     *            whether Java reflection may attempt to open non-public members
     * @return this
     */
    public JSRuntimeOptions setJavaInteropPrivateAccessEnabled(boolean enabled) {
        javaInteropPrivateAccessEnabled = enabled;
        return this;
    }

    /**
     * Choose when a hot function, loop or regular expression gets JVM bytecode of its own.
     * <p>
     * The engine interprets all of them at first. If a function is called again and again, a loop keeps running, or a
     * pattern keeps matching, the engine generates a hidden class with its code, which HotSpot can compile to machine
     * code. The class goes away together with the function or the pattern. A script behaves the same with and without
     * generated code. Turn it off where a host cannot define classes at run time, such as in a GraalVM native image, or
     * does not want to.
     * <p>
     * Applies to contexts created afterwards.
     *
     * @param loopCompilationThreshold
     *            the operations that a loop runs, or about the characters that a pattern reads, before it gets its
     *            code: 0 generates it at the first opportunity, and a negative number never does. A simple loop over
     *            numbers is fast from the start and runs four times as many. A call of a function counts as 64
     * @return this
     */
    public JSRuntimeOptions setLoopCompilationThreshold(long loopCompilationThreshold) {
        this.loopCompilationThreshold = loopCompilationThreshold;
        return this;
    }

    /**
     * Set the maximum call depth.
     * <p>
     * A call nested deeper raises {@code RangeError: Maximum call stack size exceeded}, which guest code can catch. The
     * deprecated {@link #setMaxStackSize(long)} sets the same limit as a byte budget, charging 256 nominal bytes per
     * activation. See {@link #DEFAULT_MAX_CALL_DEPTH} for the Java stack a given depth needs.
     *
     * @param maxCallDepth
     *            the maximum number of nested activations, at least 1
     * @return this
     * @throws IllegalArgumentException
     *             when the depth is below 1, which would refuse every call, the top-level code included
     */
    public JSRuntimeOptions setMaxCallDepth(int maxCallDepth) {
        if (maxCallDepth < 1) {
            throw new IllegalArgumentException("maxCallDepth must be at least 1: " + maxCallDepth);
        }
        this.maxCallDepth = maxCallDepth;
        return this;
    }

    /**
     * Set the ceiling on {@code ArrayBuffer} and {@code SharedArrayBuffer} data blocks.
     * <p>
     * <strong>This bounds data blocks, not the heap.</strong> Every byte allocated for an {@code ArrayBuffer} or
     * {@code SharedArrayBuffer} — and so for every typed array and {@code DataView} over one — is counted; exceeding
     * the ceiling raises a catchable {@code RangeError} in guest code. Objects, arrays, strings and bytecode are
     * ordinary Java allocations bounded by {@code -Xmx}. See {@link JSMemoryAccounting} for the full contract, and read
     * the ceiling back through {@link JSRuntime#getMemoryAccounting()}.
     * <p>
     * The default ceiling is 64 MiB. Raise it or pass zero to use larger buffers; segmented storage supports the 64-bit
     * sandboxed V8 length limit (32 GiB - 1) and commits pages on first write. Accounting charges logical capacity,
     * including unmaterialized pages, so sparse allocation does not bypass the host policy.
     * <p>
     * A buffer that no script can reach any more counts until the JVM has collected it. If a new one would exceed the
     * ceiling, the engine therefore asks for a collection with {@link System#gc()} before it refuses the buffer. It
     * does not repeat a slow collection soon. {@code -XX:+DisableExplicitGC} turns the request off.
     * <p>
     * The limit is fixed when a {@link JSRuntime} is constructed; changing it on an options object afterwards has no
     * effect on runtimes already created from it.
     *
     * @param maxDataBlockBytes
     *            the limit in bytes; 0 or negative for no limit
     * @return this
     */
    public JSRuntimeOptions setMaxDataBlockBytes(long maxDataBlockBytes) {
        this.maxDataBlockBytes = Math.max(0L, maxDataBlockBytes);
        return this;
    }

    /**
     * Set the ceiling on {@code ArrayBuffer} and {@code SharedArrayBuffer} data blocks.
     *
     * @param maxMemoryUsage
     *            the limit in bytes; 0 or negative for no limit
     * @return this
     * @deprecated the name read as a heap limit, which this is not; use {@link #setMaxDataBlockBytes(long)}
     */
    @Deprecated
    public JSRuntimeOptions setMaxMemoryUsage(long maxMemoryUsage) {
        return setMaxDataBlockBytes(maxMemoryUsage);
    }

    /**
     * Set the ceiling on the VM's operand stack, in slots shared by all active frames. Functions with
     * {@linkplain #setLoopCompilationThreshold generated code} have their operands on the Java stack instead.
     * <p>
     * It sits beside {@link #setMaxCallDepth(int)}: deep recursion through calls with many operands on the stack can
     * reach this limit first, and either is reported to the script as
     * {@code RangeError: Maximum call stack size exceeded}. Applies to contexts created afterwards.
     *
     * @param maxOperandStackSize
     *            the maximum number of operand slots, at least 1
     * @return this
     * @throws IllegalArgumentException
     *             when the size is below 1
     */
    public JSRuntimeOptions setMaxOperandStackSize(int maxOperandStackSize) {
        if (maxOperandStackSize < 1) {
            throw new IllegalArgumentException("maxOperandStackSize must be at least 1: " + maxOperandStackSize);
        }
        this.maxOperandStackSize = maxOperandStackSize;
        return this;
    }

    /**
     * Set the maximum call depth as a stack budget of {@link #BYTES_PER_STACK_FRAME} per activation.
     *
     * @param maxStackSize
     *            the budget in bytes; values below one frame are treated as one frame
     * @return this
     * @deprecated use {@link #setMaxCallDepth(int)}
     */
    @Deprecated
    public JSRuntimeOptions setMaxStackSize(long maxStackSize) {
        long depth = maxStackSize / BYTES_PER_STACK_FRAME;
        this.maxCallDepth = (int) Math.max(1L, Math.min(Integer.MAX_VALUE, depth));
        return this;
    }

    /**
     * Install the host hook every module is located and read through.
     * <p>
     * <strong>Without one, no module can be loaded.</strong> Every static {@code import}, dynamic {@code import()} and
     * {@code ShadowRealm.prototype.importValue} then fails with {@code TypeError: Cannot find module}, so a default
     * runtime gives scripts no access to the file system. Use {@link JSFileSystemModuleLoader} to load modules from
     * disk — confined to a root directory when the scripts are not trusted — or implement {@link IJSModuleLoader} to
     * serve them from anywhere else.
     * <p>
     * Runtimes read the loader when they load a module, so changing it affects every runtime built from these options.
     *
     * @param moduleLoader
     *            the loader, or null to load no modules
     * @return this
     */
    public JSRuntimeOptions setModuleLoader(IJSModuleLoader moduleLoader) {
        this.moduleLoader = moduleLoader;
        return this;
    }

    /**
     * Choose whether {@code Object.preventExtensions}, {@code seal} and {@code freeze} also keep private fields,
     * methods and accessors from being added to an object, as the TC39 proposal "Non-extensible Applies to Private" has
     * it.
     * <p>
     * Off by default, as in V8 and QuickJS: private elements are not properties, so a class adds them to a frozen
     * object that its base class returns. Test262's {@code nonextensible-applies-to-private} tests require the
     * proposal. Either way an object keeps the private elements it has, and their values can change. The setting takes
     * effect immediately.
     *
     * @param nonExtensibleAppliesToPrivate
     *            true to throw a {@code TypeError} when a private element is added to an object that is not extensible
     * @return this
     */
    public JSRuntimeOptions setNonExtensibleAppliesToPrivate(boolean nonExtensibleAppliesToPrivate) {
        this.nonExtensibleAppliesToPrivate = nonExtensibleAppliesToPrivate;
        return this;
    }

    /**
     * Choose whether a strict-mode call in tail position replaces the caller's frame.
     * <p>
     * They are off by default, as in V8, which does not implement them: every call keeps its caller's frame, so a stack
     * trace lists each frame and deep strict recursion reaches {@code RangeError: Maximum call stack size exceeded}.
     * ES2015 specifies proper tail calls, QuickJS implements them and the Test262 {@code tail-call-optimization} tests
     * require them; with them on, strict recursion in tail position runs in constant stack, and a frame that returns
     * the result of a call is gone from {@code e.stack} ({@code return this.load(id)} in a class method drops the
     * method). Either way a call is not a tail call while a {@code finally} block, a {@code catch} handler, an iterator
     * close or a resource disposal is still to run. The setting applies to code compiled after it is changed.
     *
     * @param properTailCalls
     *            true to compile strict calls in tail position as proper tail calls; false to compile every call as an
     *            ordinary call, as V8 does
     * @return this
     */
    public JSRuntimeOptions setProperTailCalls(boolean properTailCalls) {
        this.properTailCalls = properTailCalls;
        return this;
    }

    /**
     * Set the regular expression backtracking budget for a single match attempt.
     * <p>
     * Exceeding the budget raises {@code RangeError: regular expression execution exceeded the
     * backtracking limit}, which JavaScript can catch.
     *
     * @param regExpBacktrackLimit
     *            the maximum number of backtracking steps; 0 or negative disables the limit and restores unbounded
     *            backtracking
     * @return this
     */
    public JSRuntimeOptions setRegExpBacktrackLimit(long regExpBacktrackLimit) {
        this.regExpBacktrackLimit = Math.max(0L, regExpBacktrackLimit);
        return this;
    }

    public JSRuntimeOptions setShadowRealmEnabled(boolean shadowRealmEnabled) {
        this.shadowRealmEnabled = shadowRealmEnabled;
        return this;
    }

    public JSRuntimeOptions setTemporalEnabled(boolean temporalEnabled) {
        this.temporalEnabled = temporalEnabled;
        return this;
    }

    private static boolean isAndroidRuntime() {
        String vmName = System.getProperty("java.vm.name", "");
        return vmName.contains("Dalvik") || vmName.contains("ART");
    }
}
