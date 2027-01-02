# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project Overview

qjs4j is a **native Java implementation of QuickJS** — a complete reimplementation of the QuickJS JavaScript engine in pure Java (JDK 17+, zero runtime dependencies). This is NOT a wrapper or binding to C code, but a faithful translation of the QuickJS C implementation into Java.

The project implements ES2024 features with full QuickJS specification compliance, including modern JavaScript features like async/await, for-of/for-await-of loops, promises, modules, generators, proxies, and typed arrays.

## Common Commands

### Required After Every Change

Always run `./gradlew spotlessApply` after making changes, before final validation and before reporting the work complete. If you make further edits, run it again. Then run `./gradlew spotlessCheck` and the checks appropriate to the change. On Windows, use `./gradlew.bat` instead of `./gradlew`. This Gradle project uses the task names `spotlessApply` and `spotlessCheck` (the equivalents of Maven's `spotless:apply` and `spotless:check`).

### Memory Limit for Testing

Tests, conformance runs, benchmarks, fuzzing and any other measurement must never use more than **4 GB of memory in
total**. The limit covers all processes together, including Gradle itself, not each JVM. Never exceed it to save time.

- Run Gradle with one worker and a small heap. `--max-workers=1` also limits the tests to one JVM. Without it,
  `./gradlew test` starts several, each with a heap of up to 2 GB: as many as three quarters of the cores on macOS.
- Do not run all unit tests in one go: even a single test JVM grows past 3.7 GB. Run them one part after another, each
  in its own Gradle run: `builtins`, `compilation`, `core`, `vm`, `utils` with `test262`, and then everything else.
  Split `core` as well, because it reaches 3.3 GB: the classes `core.JSA*` to `core.JSI*`, the other `core.JS*` classes,
  and the rest of the package.

  ```bash
  ./gradlew --no-daemon --max-workers=1 -Dorg.gradle.jvmargs=-Xmx512m test --tests 'com.caoccao.qjs4j.vm.*'
  ```

- Run one test, benchmark or script at a time. Do not run suites, JVMs or engines side by side, and do not leave one
  running in the background while starting another. This also applies to subagents.
- Start every JVM outside Gradle with an explicit `-Xmx`, and count the native memory of a JVM on top of its heap.
- Watch the memory of the whole process tree during a run, and stop the run before it reaches the limit.

### Build & Test
```bash
./gradlew build                   # Build
./gradlew test                    # All tests (excludes @Tag("performance"))
./gradlew clean test              # Clean + test
./gradlew compileJava             # Compile only (fast check)
./gradlew compileTestJava         # Compile tests
./gradlew spotlessApply           # Format Java with Eclipse JDT and sort members
./gradlew spotlessCheck           # Verify Java formatting (also part of build/check)
```

### Running a Single Test
```bash
./gradlew test --tests "com.caoccao.qjs4j.core.JSContextLifecycleTest"                 # Specific class
./gradlew test --tests "com.caoccao.qjs4j.core.JSContextLifecycleTest.testCloseIsIdempotent"  # Specific method
./gradlew test --tests "*AsyncTest"                                            # Pattern match
```

### Performance & Conformance Testing
```bash
./gradlew slowRegressionTest      # Slow functional regressions: @Tag("performance") minus @Tag("benchmark")
./gradlew performanceTest         # The above *plus* the JMH benchmarks — every @Tag("performance") case
./gradlew commonOperationsBenchmark  # QuickJS / qjs4j / V8 comparison published in docs/performance.md
./gradlew test262Quick            # Quick Test262 subset
./gradlew test262                 # Full Test262 suite (requires ../test262, -Xmx2g)
./gradlew test262LongRunning      # RegExp / URI / staging-Date selection excluded from the quick subset
./gradlew test262Language         # Language tests only
```

`performance` covers two different kinds of case. `slowRegressionTest` is the correctness half —
the end-to-end Octane v7 regression for issue 7 and the Temporal hot-path assertions, which pass or
fail and are worth running anywhere. It is a standalone task: `check` and `build` do not run it.
CI invokes it in a separate step after `build`, preventing overlap with coverage report generation.
When requested in the same Gradle invocation, it must run after the unit tests and coverage tasks.
It uses one test JVM without JaCoCo instrumentation to limit the memory used by the Octane workload.
The other half is the JMH benchmarks, tagged `benchmark`, which report a number that only means
something on a quiet machine: `performanceTest` runs both and takes about ninety seconds, almost
all of it JMH.

Every `test262*` task pins the two things a conformance count depends on, so the commands above
mean the same thing on every machine:

- **Suite revision.** `test262-revision.txt` holds the revision `../test262` must be at. The runner
  refuses to start against any other one; against a checkout whose revision it cannot read — an
  export without its Git metadata, for instance — because a count for a suite nothing can identify
  is not a count for the pinned suite; against a checkout at the pinned revision that has been
  edited since, because discovery walks the working tree rather than the commit, so one untracked
  `.js` file changes the total and one edited harness file changes thousands of outcomes; and
  against no pin at all, so the one file that defines what reproducible means here cannot turn the
  check off by going missing. Cleanliness is the one premise that asks `git` rather than reading a
  file, and not being able to ask is refused like any other premise that cannot be established.
  Pass `-Ptest262AllowAnyRevision=true` to run against upstream tip, an archive, or a checkout with
  local edits, deliberately.
- **Time zone.** The tasks run in `UTC`. The suite reads the host's zone, and the pinned harness
  rejects the identifier `Etc/UTC` that many Linux hosts use — so without this the same code gave
  different answers on different machines.

Every run prints both before it discovers anything, so a pass count copied out of a log or a CI
artifact carries its own provenance:

```text
Test262 revision: 5c8206929d81b2d3d727ca6aac56c18358c8d790 (pinned)
Test262 time zone: UTC
```

## Architecture Overview

### Package Structure

```
com.caoccao.qjs4j/
├── compilation/           ← Frontend pipeline
│   ├── ast/               Records implementing sealed interfaces (Expression, Statement, etc.)
│   ├── compiler/          Compiler (entry), BytecodeCompiler, CompilerContext, BytecodeEmitter
│   ├── lexer/             Lexer, Token, TokenType
│   └── parser/            Parser, ParserContext, Expression*Parser, StatementParser
├── core/                  ← Public Java API: runtimes, contexts, values, functions and property descriptors
│   ├── runtime/           Built-in value allocation
│   ├── global/            Built-in installation and global lexical bindings
│   ├── realm/             Realm intrinsics
│   ├── eval/              Evaluation, and the variables around a direct eval
│   ├── module/            Module records, loading, linking, evaluation and namespaces
│   └── promise/           Reactions of promises, each of which is also the job that it leads to
├── vm/                    ← VirtualMachine, Interpreter, CallFrame, StackFrame, CallStack, VarRef
│   ├── bytecode/          Bytecode, its metadata and operands, direct eval scopes
│   ├── opcode/            Opcode, OpcodeCodes and the handlers of the opcodes (*Opcodes)
│   ├── function/          FunctionTemplate, FunctionCaches, InstancePlan: what closures and instances share
│   ├── numeric/           Loops, callbacks and recursion that run on unboxed numbers. LoopPromotion takes a hot loop to loop/
│   ├── loop/              Register plans of hot loops (ValueLoop and its decoder), inlined functions, new objects.
│   │                      LoopNest: one plan for a loop with all loops inside, which only generated code runs.
│   │                      BuiltinCode: what `find`, `map`, `sort` and the like are in the plan of a loop that calls
│   │                      them.
│   │                      CollectionStep: loops over maps, sets, strings and `entries()`, which need no iterator.
│   │                      CallbackLoop: the loops of built-ins that take a callback, such as `reduce`, and runs of
│   │                      promise jobs with the same handler
│   └── codegen/           JVM bytecode generated for register plans (LoopCompiler) and hot functions (FunctionCompiler)
├── builtins/              ← Constructor + Prototype pairs (ArrayConstructor/ArrayPrototype, etc.)
├── exceptions/            ← JSCompilerException, JSSyntaxErrorException, JSTypeErrorException,
│                            JSRangeErrorException, JSVirtualMachineException, JSErrorException
├── utils/                 ← ByteArrayAccess (bytecode operands), DtoaConverter, Float16, StringEscapes, …
│   ├── jvm/               Writer of JVM class files (JvmClass, JvmCode) for the code that the engine generates
│   ├── regexp/            RegExp engine, with JVM bytecode for hot patterns (RegExpProgramCompiler)
│   └── unicode/           Unicode data and normalization
│       └── segmentation/  Graphemes, words and sentences with ICU's rules and dictionaries (data in src/main/resources)
└── cli/                   ← QuickJSInterpreter (main class), REPL
```

### Key File Paths

| Component | Path |
|-----------|------|
| Compiler entry | `src/main/java/com/caoccao/qjs4j/compilation/compiler/Compiler.java` |
| Lexer | `src/main/java/com/caoccao/qjs4j/compilation/lexer/Lexer.java` |
| Parser | `src/main/java/com/caoccao/qjs4j/compilation/parser/Parser.java` |
| BytecodeCompiler | `src/main/java/com/caoccao/qjs4j/compilation/compiler/BytecodeCompiler.java` |
| BytecodeEmitter | `src/main/java/com/caoccao/qjs4j/compilation/compiler/BytecodeEmitter.java` |
| VirtualMachine | `src/main/java/com/caoccao/qjs4j/vm/VirtualMachine.java` |
| Interpreter | `src/main/java/com/caoccao/qjs4j/vm/Interpreter.java` |
| Opcode | `src/main/java/com/caoccao/qjs4j/vm/opcode/Opcode.java` |
| JSContext | `src/main/java/com/caoccao/qjs4j/core/JSContext.java` |
| JSRuntime | `src/main/java/com/caoccao/qjs4j/core/JSRuntime.java` |
| JSGlobalObject | `src/main/java/com/caoccao/qjs4j/core/JSGlobalObject.java` |

### Core Architecture Principles

1. **QuickJS Fidelity**: Follows QuickJS's design decisions closely — the bytecode instruction set with QuickJS's opcode numbers, a stack-based VM with switch dispatch, shapes shared by objects built the same way, and a microtask queue for promises. Unlike QuickJS, property keys are not interned.

2. **Pure Java**: Zero native dependencies. All JavaScript semantics implemented in Java: IEEE 754 arithmetic, BigInt, SameValueZero equality, complete iterator/async iterator protocols.

3. **Modern JavaScript**: Full ES2015-ES2024 support — async/await, for-of/for-await-of, ES6 modules with dynamic import(), generators, Proxy/Reflect, typed arrays.

### Key Components

#### JSContext & JSRuntime
- **JSRuntime**: Shared runtime environment (global symbol registry, module cache, job queue)
- **JSContext**: Independent execution context with its own global object, call stack, and exception state
- Multiple contexts can share a runtime (isolated globals, shared resources)
- Implements AutoCloseable for proper resource cleanup

`JSContext` itself holds only realm identity — runtime, global object, call stack, `this`,
`new.target`, pending exception, strict mode, lifecycle, microtask entry points — and delegates
other responsibilities to collaborators in the corresponding core packages. The `context.createJSXxx(...)`,
`context.throwXxx(...)` and `context.eval(...)` entry points delegate to those collaborators.
Buffer factories and view lengths/offsets use `long`; see `docs/migration/LARGE_BUFFERS.md`
for the Java API migration from contiguous `ByteBuffer` storage.

| Collaborator | Owns |
|---|---|
| `JSValueFactory` | the ~60 `createJSXxx` allocators, with prototypes attached |
| `JSErrorReporter` | the `throwXxx` family and stack-trace capture (QuickJS `JS_ThrowError2`) |
| `RealmIntrinsics` | cached/hidden prototypes, iterator prototypes, `%ThrowTypeError%`, `getPrototypeFromConstructor`, `getFunctionRealm` |
| `GlobalLexicalScope` | global `let`/`const` bindings and the declaration tables (QuickJS `global_var_obj`) |
| `CompilationCache` | the code compiled from a source that is evaluated again, for scripts, evals and the `Function` constructors |
| `RegExpCompilationCache` | the compiled patterns that `RegExp` objects with the same source and flags share |
| `RegExpLegacyStatics` | `RegExp.input` / `.lastMatch` / `.$1`–`.$9` |
| `EvalRunner` | the eval pipeline (QuickJS `JS_EvalInternal`); `EvalActivation` runs it phase by phase, and `ModuleActivation` hands a module to the loader |
| `ModuleLoader` | module cache, specifier resolution, JSON/text/bytes payloads, dynamic import; `ModuleLinker` and `ModuleEvaluator` do the phases after loading |

Collaborators hold a `JSContext` reference and are built in dependency order in the constructor.

#### Modules (core/module/)

As in QuickJS, a module is compiled once, to one function, and nothing rewrites its source. The parser records its
import and export declarations (`ModuleEntries`). A graph goes through loading, linking and evaluation (ES2024
16.2.1.5), each phase for all of its modules before the next one starts.

- **SourceTextModule**: A module with source text. The variables of its top level are locals of the function's frame.
  Other modules have those it exports as `VarRef`s, which the importing function captures like variables around it
- **Steps**: The function runs in three steps, each ended by `INITIAL_YIELD`: create the variables, instantiate the
  functions, evaluate the statements. The first two belong to linking, so in a cycle a module can call functions of one
  that has not been evaluated yet
- **ModuleEvaluator**: Evaluation order, cycles and top-level await, with the names of the specification's operations
- **PendingEvaluation** (core/): What the code of a module with a top-level await belongs to, with the jobs and functions
  that it leaves. When the host ends one of them, the next import loads the module anew, or one that waits for it
- **JSImportNamespaceObject**, **JSDeferredModuleNamespace**: Namespaces, whose properties read the variables

#### Virtual Machine (vm/)

The package itself has what runs an activation: the VM, the interpreter, frames and the operand stack. Its child
packages hold the bytecode, the opcode handlers and the faster ways to run a function or a loop. All of them are engine
internals. A type or member is `public` only where another package uses it, which does not make it part of the Java API.

- **VirtualMachine**: Runs a bytecode function's activation (`execute`), with the generator, tail-call and exception bookkeeping around it
- **Interpreter**: The dispatch loop — a `switch` on the instruction byte that runs the opcodes most code executes inline on local `pc`/`sp`/stack state, and hands every other opcode, or an operand an inline case leaves alone, to the opcode's handler. `OpcodeCodes` holds the opcode codes the `switch` uses
- **Opcode**: Enumeration of the bytecode instruction set; each constant's handler implements the opcode in full
- **CallFrame**: What every activation shows to the outside: function, `this`, caller and program counter. `VirtualMachine.currentFrame` is up to date whenever code runs that can look at it
- **StackFrame**: The frame of the interpreter and its activation state in one object (QuickJS `JSStackFrame`): locals, arguments, captures, program counter and operand stack depth. **CompiledFrame** is the light one of generated code, which only creates it when something can ask for it
- **FunctionCompiler** (vm/codegen/): Turns the bytecode of a hot function into one JVM method, like V8's Sparkplug does with machine code. It keeps no operand stack: each value is in JVM variables in a form that it knows, such as an unboxed number. Where an assumption fails, the interpreter goes on in the middle of the function (`FunctionRuntime.resume`), and **FunctionProfile** has the code generated again. **CompiledRegion** is the same for a loop that the interpreter is in. A loop that has a register plan leaves its code for that from time to time
- **CallStack**: Value stack for operand manipulation
- **Bytecode** holds the encoded instructions and operand pools. **BytecodeMetadata** describes local slots, source positions, call names and direct eval scopes.
- **BytecodeAnalysis** scans instructions and nested captures for direct eval and closure variable usage.
- **FunctionTemplate** has everything that the closures of a function share, like V8's SharedFunctionInfo: the bytecode and its analysis, the name and the flags that the compiler sets, the creation scope and **FunctionCaches**. A closure (`JSBytecodeFunction`) adds its captures, its `this` and its own properties. Independent functions can execute the same bytecode with separate name caches and stack markers.
- Critical opcodes: `RETURN_ASYNC` (async return), `FOR_OF_START/NEXT` (sync iteration), `FOR_AWAIT_OF_START/NEXT` (async iteration), `CALL`, `NEW`, `GET_FIELD`, `SET_FIELD`

#### Shapes and inline caches (core/)
- **JSShape**: An object's property keys and attributes; values live in the object. Shapes are shared through a per-realm transition tree (`JSContext.getRootShape()`), an object that deletes a property gets the shape of one built without it, and an object moves to a shape of its own when it reconfigures a property, keeps deleting properties or grows large. An owned shape's `getVersion()` advances on each change
- **ElementStore** (core/property/): The properties of a plain object or an `arguments` object whose keys are array indices, apart from the named ones in the shape, as V8 keeps elements apart from properties. An index with other attributes than the usual ones is a key of the shape. An array has dense storage of its own, and a store for the elements far behind it. Freezing and sealing leave elements where they are: the object's flags tell their attributes. `JSObject.findElement` reads an element, and a missing one as undefined, as long as nothing on the prototype chain can have elements
- **JSPropertyCache**: Cache of a named property read, assignment or object literal definition, shared by the instructions of a code that use the name, keyed by receiver shape and the prototypes' shapes; it holds the prototypes weakly, and backs off rather than giving up after misses. Only the realm that first records into a cache records into it
- **GlobalVariableCache**: Cache of a global name, shared by the instructions of a code that name it: a global lexical binding's slot, or a global object property's offset. Only the realm that first records into a cache records into it
- **InstancePlan** (vm/function/): Creates the instances of a class without running its constructors when all of them, up to the base class, only store values. `ConstructorBody` decodes what one constructor's code stores, and `InstanceLayout` holds the final shape and the prototype chain that makes each assignment a plain addition. The plan belongs to the function that is `new.target`, as V8's initial map does; when a check fails, the constructors run. A hot loop on registers inlines the constructors instead, with `this` as a list of registers (`ValueLoopDecoder`)

#### Compiler (compilation/)
- **Parser**: Recursive descent parser producing AST
- **Lexer**: Tokenizer for JavaScript source
- **BytecodeCompiler**: AST → bytecode transformation
- **BytecodeEmitter**: Bytecode generation and jump patching
- Compiler tracks context (async function, strict mode, loop depth) to emit appropriate opcodes
- Delegate pattern splits logic: `ExpressionCompiler`, `StatementCompiler`, `FunctionCompiler`, `ClassExpressionCompiler`, `PatternCompiler`, etc.

#### Built-ins (builtins/)
Each built-in object has a Constructor + Prototype pair (e.g., `ArrayConstructor`/`ArrayPrototype`), following ES2024 specification.

- **ArrayChange**: `pop`, `splice` and the other methods that change an array, as callbacks of the kind
  `JSNativeCallback.Change`. A register plan runs them ahead and takes them back with its `UndoLog` when it gives up an
  iteration, so each one needs an exact undo. **DenseCopies** has the methods that only copy, such as `slice`

#### Regular expressions (utils/regexp/)
- **RegExpCompiler**: Pattern → bytecode of QuickJS's libregexp. **RegExpProgramDecoder** turns that into a `RegExpProgram` when the pattern first runs
- **RegExpMatcher**: Interprets a program, with the backtracking stack and the budgets of one search
- **RegExpProgramCompiler**: Turns the program of a hot pattern into JVM bytecode (`CompiledRegExpProgram`). The code finds the same matches as the matcher and charges the same steps and polls, so a change to one of the two needs the same change in the other. `RegExpProgramCompilerTest` compares them
- **RegExpMatching** (builtins/regexp/): `split`, `match`, `matchAll`, `replace` and `search` without the protocol of the specification, as long as **ProtocolGuard** (core/property/) finds `RegExp.prototype` unchanged. Any store into a watched object advances the version of its shape. `RegExpStringOperations` has the algorithms of the specification for all other cases
- `test`, `exec` and these methods are `JSNativeCallback.Recording` functions: their only effect is the realm's record of the last match (`RegExpLegacyStatics`), so a register plan can run them ahead and put the record back when it gives up an iteration

#### Type System
- **JSValue**: Abstract sealed class with eight subclasses, one per language type — `JSUndefined`, `JSNull`, `JSBoolean`, `JSNumber`, `JSString`, `JSSymbol`, `JSBigInt` and `JSObject` (objects, arrays, functions, typed arrays). It and `JSStackValue`, the operand-stack root, are classes rather than interfaces: from JDK 21 on, C2 does not trust a declared interface type, so storing into an interface-typed value array costs a speculative type check that deoptimizes the interpreter loop
- **JSFunction**: Abstract sealed subclass of `JSObject` — `JSBytecodeFunction` (compiled code, including async functions and generators), `JSNativeFunction` (Java bindings), `JSBoundFunction`

#### Exception Hierarchy
```
RuntimeException
├── JSException              (wraps JS error values thrown from eval)
├── JSErrorException         (base for spec-defined JS errors)
│   ├── JSSyntaxErrorException
│   ├── JSTypeErrorException
│   └── JSRangeErrorException
├── JSCompilerException      (compilation/parse errors)
└── JSVirtualMachineException (VM execution errors)
```

## Testing Guidelines

Keep each JavaScript test case as a complete script in a Java string literal, text block, or `.js` fixture so a reviewer can copy it into Node.js and run it. Pass the full script to evaluation and assertion helpers. Do not extract repeated JavaScript into Java helpers, shared fragments, or formatting templates, even when `jscpd` reports duplication.

Group scripts that use the same assertion in an ordinary `@Test`. For example, `assertStringWithJavet("'a'.toUpperCase()", "'ABC'.toLowerCase()")` checks each script independently. Use the matching varargs assertion for other result types. Avoid `@ValueSource(strings = ...)` for these cases.

### Test Stack
JDK 17+. JUnit 6 (6.0.1) + AssertJ + Javet (V8 parity comparison) + JSON-unit-assertj.

### Test Base Classes

**`BaseJavetTest`** (preferred) — runs code in both V8/Javet and qjs4j, auto-tests strict mode:
```java
public class MyFeatureTest extends BaseJavetTest {
    @Test void testFeature() {
        assertStringWithJavet("'hello'.toUpperCase()");
    }
}
```
Methods: `assertStringWithJavet()`, `assertIntegerWithJavet()`, `assertBooleanWithJavet()`, `assertDoubleWithJavet()`, `assertErrorWithJavet()`, `assertUndefinedWithJavet()`, `assertObjectWithJavet()`, `assertBigIntegerWithJavet()`, `assertLongWithJavet()`. Set `moduleMode = true` for ES module tests.

**`BaseTest`** — for internal assertions not needing V8 parity:
```java
try (JSRuntime runtime = new JSRuntime(); JSContext context = runtime.createContext()) {
    JSValue result = context.eval("2 + 2");
    assertThat(result.toString()).isEqualTo("4");
}
```
Provides `assertError()`, `assertSyntaxError()`, `assertTypeError()`, `awaitPromise()`.

For async code, always call `context.processMicrotasks()` to settle promises.

### Test Organization
| Area | Location |
|------|----------|
| Compiler/AST | `src/test/java/com/caoccao/qjs4j/compilation/ast/` |
| Lexer | `src/test/java/com/caoccao/qjs4j/compilation/lexer/` |
| Built-ins | `src/test/java/com/caoccao/qjs4j/builtins/` |
| Core/runtime | `src/test/java/com/caoccao/qjs4j/core/` |
| VM, with the child packages of `vm` | `src/test/java/com/caoccao/qjs4j/vm/` |
| RegExp | `src/test/java/com/caoccao/qjs4j/utils/regexp/` |
| Test262 | `src/test/java/com/caoccao/qjs4j/test262/` |

## Migration from QuickJS C

### Reference material

- QuickJS reference source: `../quickjs` (especially `quickjs.c` and `quickjs-opcode.h`).
- Test262 conformance suite: `../test262`.
- Migration work is tracked in `docs/migration/` (`TODO.md`, `FEATURES.md`, `MIGRATION_STATUS.md`).
- Goal: preserve QuickJS semantics while staying consistent with existing qjs4j architecture.

### Core rule: follow QuickJS

1. Confirm behavior from QuickJS source.
2. Validate with `../quickjs/qjs` or `../quickjs/qjs -m` when useful.
3. Port semantics, not just syntax.
4. If qjs4j diverges from QuickJS, prefer fixing qjs4j.
5. Do not introduce new opcodes unless explicitly required; use the existing set in `Opcode`.

### Translation notes

When porting QuickJS C code to Java:

1. **Opcode Mapping**: qjs4j opcodes have QuickJS's numbers (`quickjs-opcode.h`); `Opcode.java` defines the same 244, ten of them reserved and never emitted (see `docs/migration/opcode.md`).
2. **Stack Signatures**: Preserve the stack effect `(nargs, npop, npush)` from QuickJS.
3. **Type Conversion**: `JSValue*` → `JSValue`, `JSAtom` (int) → `JSPropertyKey` for property keys, `String` elsewhere, C unions → sealed classes / `instanceof`.
4. **Error Handling**: C return codes (`-1`) → throw `JSException` or `JSVirtualMachineException`. QuickJS `JS_ThrowXxx()` → set `pendingException` in context.
5. **Memory Management**: Java GC replaces manual memory. `JS_FreeValue()`/`JS_DupValue()` not needed.

## Important Implementation Details

- **Primitive receivers**: a named property read on a primitive starts at the realm's intrinsic prototype (`%String.prototype%`, …) with the primitive itself as the receiver, so no wrapper is allocated; other operations that need an object box the primitive through `toObject()`.
- **Strict Mode Tracking**: Each function has a `strict` flag set by the compiler; the VM saves/restores it on function entry/exit.
- **Exception Propagation**: Exceptions stored in `context.pendingException`, checked after each opcode. Catch handlers clear the exception and jump.
- **Microtask Queue**: `processMicrotasks()` drains the queue until it is empty. A nested call returns immediately and drains nothing — the outer drain still owns the queue (`isProcessing()` distinguishes the two). The host interrupt and execution deadline are polled during the drain so a microtask that re-enqueues itself cannot loop forever. A failure escaping a microtask is recorded via `JSContext.recordMicrotaskFailure`.

## Code Style

- **License header**: Apache 2.0 (`Copyright (c) 2025-2027. caoccao.com Sam Cao`) on `src/main/` files.
- **Java 17+ features**: Use records, sealed classes, pattern matching where appropriate.
- **4-space indentation**, no tabs. Prefer `final` classes where the project does.
- **Spotless**: Always follow the required formatting and validation steps above after making changes. Eclipse JDT uses `config/eclipse-java-formatter.properties` and sorts members as `SF,SI,F,I,C,M,SM,T`, including fields. Eclipse requires the initializer category `I`; omitting it makes the formatter silently revert to its default order. Keep dependent field initialization in constructors or static initialization blocks so sorting declarations cannot change initialization behavior.
- **Enum documentation**: Attach descriptions to constants with Javadoc rather than trailing line comments. JDT member sorting can leave trailing comments behind when it moves enum constants.
- **AST nodes**: Final classes extending the sealed abstract bases (`Expression`, `Statement`, …), each with a `SourceLocation` — see `Identifier.java`, `ForOfStatement.java`.
- **QuickJS alignment**: When in doubt, follow QuickJS's approach (check `quickjs.c`).
- **Null safety**: Use explicit null checks, avoid returning null (return `JSUndefined.INSTANCE` or throw).
- **Stack shapes**: Document `Stack: ...` in compiler/VM code.
- **Comments describe the code as it is.** Say what the code guarantees and why the non-obvious alternative is wrong; put the account of how it used to be wrong in the commit message, where `git blame` finds it.
- **Failure convention for native functions**: signal a script error by returning `context.throwXxx(...)` (it sets the pending exception and returns the error value); callers check `context.hasPendingException()`. Throw `JSException` only where the call stack has no other way out, and never turn a non-JavaScript exception into a script error (see `JSContext.takeRejectionReason`).

## Documentation References

- `docs/migration/TODO.md` — Pending work items
- `docs/migration/FEATURES.md` — Complete feature matrix
- `docs/migration/MIGRATION_STATUS.md` — Overall migration progress
- `docs/migration/OPCODE_IMPLEMENTATION_STATUS.md` — Bytecode instruction coverage
- `docs/migration/TEST262_PLAN.md` — Test262 runner design (a plan, not results). Conformance
  results are not checked in; run `./gradlew test262` or see the CI `test262-quick-log` artifact.

## Main Entry Point

`com.caoccao.qjs4j.cli.QuickJSInterpreter` (configured as mainClass in `build.gradle.kts`).
