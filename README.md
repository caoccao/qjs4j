# qjs4j

[![Build and Test](https://github.com/caoccao/qjs4j/workflows/Build/badge.svg)](https://github.com/caoccao/qjs4j/actions) [![Maven Central](https://img.shields.io/maven-central/v/com.caoccao.qjs4j/qjs4j)](https://central.sonatype.com/artifact/com.caoccao.qjs4j/qjs4j) [![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](https://opensource.org/licenses/Apache-2.0)

qjs4j is a native Java implementation of QuickJS - a complete reimplementation of the QuickJS
JavaScript engine in pure Java, with zero external dependencies.

**Verified on JDK 17, 21 and 25**; the artifact is compiled for JDK 17. The CI matrix runs the
engine on 17 and 21 across Linux, macOS and Windows — 25 is verified by running the suite with
`-PtestJavaVersion=25`, and adding it to the matrix is recommended, because JDK 25 withdrew the
atomic access modes from byte-array view `VarHandle`s that `Atomics` depends on and a matrix
stopping at 21 did not notice.

## Project Status

qjs4j targets ES2024. Conformance is measured, not claimed: the Test262 quick partition runs
**97,325 interpretations** (every file that is not `noStrict`, `module` or `raw` is executed twice,
once sloppy and once strict, as `INTERPRETING.md` requires) and the long-running partition a further
**4,282**, and the runner exits nonzero on any failure. Reproduce with
`./gradlew test262Quick test262LongRunning` against a `../test262` checkout.

The suite is not the whole specification, and the [known limitations](#known-limitations) below list
what is understood not to work. See the [detailed feature list](docs/migration/FEATURES.md) for
per-feature status.

### Features Beyond QuickJS

qjs4j includes features not present in the original QuickJS:

- **Float16Array**: IEEE 754 half-precision (16-bit) floating point typed array support
- **ES2024 Features**: Promise.withResolvers, Object.groupBy, Map.groupBy
- **ShadowRealm (runtime-gated)**: Proposal feature support for test262 compatibility, enabled via `JSRuntimeOptions.setShadowRealmEnabled(true)`
- **Module System**: ES6 modules with dynamic `import()` — see the limitation below. Modules are
  located and read only through the host hook `JSRuntimeOptions.setModuleLoader(IJSModuleLoader)`;
  a runtime without a loader loads no module, so scripts get no file-system access by default.
  `JSFileSystemModuleLoader` loads from disk, and `new JSFileSystemModuleLoader(root)` refuses
  anything whose real path is outside `root`. The command-line interpreter installs an unrestricted
  file-system loader.
- **Microtask Queue**: Full ES2020-compliant microtask infrastructure
- **Internationalization (Intl)**: `Collator`, `DateTimeFormat`, `DisplayNames`, `DurationFormat`,
  `ListFormat`, `Locale`, `NumberFormat`, `PluralRules`, `RelativeTimeFormat`, `Segmenter`
- **Temporal (runtime-gated)**: enabled via `JSRuntimeOptions.setTemporalEnabled(true)`
- **Top-level await**: `await` at module scope
- **Java interop (opt-in)**: Rhino-style `Packages` / `java` class access, `Java.type`, Java constructors,
  public methods and fields, and injection of existing Java objects.

### Known limitations

- **Module exports still use a textual transform.** The parser validates module syntax before
  normalization and rewriting. Imports live in persistent module environments, remain live after
  evaluation, and are inherited by closures. Generated bindings are hidden from direct eval.
  The loader rejects unsupported import attributes before running a body. These behaviors are
  covered by `JSModuleEnvironmentTest`; retaining import/export AST nodes remains an architectural
  simplification rather than a prerequisite for those fixes.
- **Resource limits bound data blocks, not the heap.**
  `JSRuntimeOptions.setMaxDataBlockBytes(long)` (formerly `setMaxMemoryUsage`, now deprecated)
  charges logical buffer capacity and refuses allocations beyond the budget with a catchable
  `RangeError`. The default budget is 64 MiB. Raising or disabling it permits segmented buffers
  above 2 GiB, up to the sandboxed 64-bit V8 limit of 32 GiB - 1. Large buffers commit pages on
  first write; their full logical capacity still counts against the budget. See
  [the large-buffer Java API migration](docs/migration/LARGE_BUFFERS.md).
  Objects, arrays, strings and bytecode are ordinary Java allocations bounded by `-Xmx`.
  `setMaxCallDepth(int)` bounds the interpreter's call depth — 10,000 frames by default, about V8's — not
  the JVM's own stack. Each frame also occupies Java stack (about 1.4 KiB for a plain call), so the full
  default depth needs a thread of about 16 MiB; on a smaller stack the JVM runs out first, which is also
  reported as a catchable `RangeError`. The command-line interpreter runs scripts on a 256 MiB thread.
- **Host APIs are not part of the engine.** `setTimeout`, `queueMicrotask`, `structuredClone`,
  `TextEncoder`, `URL` and the like are host functions, not ECMAScript, and an embedder provides the
  ones it wants. The command-line interpreter adds `queueMicrotask`, `setTimeout`, `setInterval`,
  `clearTimeout` and `clearInterval` with Node's ordering, and runs timers until none is left.
- **Strings use V8's 2<sup>29</sup> - 24 code-unit limit** (`JSString.MAX_LENGTH`, 536,870,888).
  Repetition, concatenation, joining and replacement preserve ropes. Operations that need flat
  characters still require sufficient Java heap; the length limit is not a total heap budget.
- **`WeakMap`/`WeakSet` are ephemeron-correct but not enumerable**, as the specification requires;
  a collection that dies while its keys live leaves entries to be pruned lazily.

See [ASYNC_AWAIT_ENHANCEMENTS.md](docs/migration/archive/ASYNC_AWAIT_ENHANCEMENTS.md) for async/await implementation details.

## Documentation

- **[Tutorials](docs/tutorials/README.md)**: Learn to embed JavaScript in Java, from a first expression to a checkout built with ES modules
- **[Features](docs/migration/FEATURES.md)**: Complete list of implemented JavaScript features
- **[Migration Status](docs/migration/MIGRATION_STATUS.md)**: Migration progress from QuickJS C to Java
- **[Async/Await](docs/migration/archive/ASYNC_AWAIT_ENHANCEMENTS.md)**: Async/await and iteration implementation

## Installation

The snippets below use **0.1.1**, the latest release on Maven Central. The version in
`build.gradle.kts` is the *next* version under development and is not published until it is tagged.

### Gradle (Kotlin DSL)

```kotlin
dependencies {
    implementation("com.caoccao.qjs4j:qjs4j:0.1.1")
}
```

### Gradle (Groovy DSL)

```groovy
dependencies {
    implementation 'com.caoccao.qjs4j:qjs4j:0.1.1'
}
```

### Maven

```xml
<dependency>
    <groupId>com.caoccao.qjs4j</groupId>
    <artifactId>qjs4j</artifactId>
    <version>0.1.1</version>
</dependency>
```

## Quick Start

```java
import com.caoccao.qjs4j.core.*;

// Create a JavaScript runtime and a context in it; closing them releases what they hold
try (JSRuntime runtime = new JSRuntime(); JSContext context = runtime.createContext()) {
    // Evaluate JavaScript code
    JSValue result = context.eval("2 + 2");
    System.out.println(result); // 4

    // Work with objects
    JSValue obj = context.eval("({ name: 'qjs4j', version: '1.0' })");
    if (obj instanceof JSObject jsObj) {
        JSValue name = jsObj.get("name");
        System.out.println(name); // qjs4j
    }

    // Use modern JavaScript features
    JSValue promise = context.eval("Promise.resolve(42)");
    // Process microtasks to settle promises
    context.processMicrotasks();
}
```

## Java interop

Enable Java class lookup for scripts, then inject application objects or classes as globals:

```java
JSRuntimeOptions options = new JSRuntimeOptions().setJavaInteropEnabled(true);
try (JSRuntime runtime = new JSRuntime(options); JSContext context = runtime.createContext()) {
    java.util.List<String> messages = new java.util.ArrayList<>();
    context.setJavaGlobal("messages", messages);
    context.setJavaGlobal("StringBuilder", StringBuilder.class);
    context.eval("""
            const ArrayList = Java.type('java.util.ArrayList');
            const values = new ArrayList();
            values.add('hello');
            const builder = new StringBuilder();
            builder.append(values.get(0));
            messages.add(builder.toString());
            """);
    System.out.println(messages); // [hello]
}
```

Scripts can also use `new Packages.java.util.ArrayList()`, `new java.util.ArrayList()`, or
`importClass(java.util.ArrayList)` followed by `new ArrayList()`. Public static and instance methods,
overloaded constructors, varargs, public fields, JavaBean properties, and live Java array indices are
supported. `StringBuilder.class` exposes its `java.lang.Class` object; `instanceof` checks Java type
relationships. `context.getJavaInterop().wrap(value)` and `.unwrap(value)` support explicit conversion
and preserve the identity of Java instances. Java method exceptions become catchable script errors
with the original exception in `error.javaException`; Java `Error`s propagate to the host.

Class lookup is disabled by default. `setJavaGlobal` also works without enabling it. Exposed Java
objects and classes run with the host application's permissions. This is a reflection bridge; Java
subclass generation and automatic conversion of script functions to Java interfaces are not provided.

To expose private/protected/package members, configure
`new JSRuntimeOptions().setJavaInteropEnabled(true).setJavaInteropPrivateAccessEnabled(true)` before
creating contexts. Scripts can then read and write non-final fields and call private methods and
constructors with the same syntax. Inherited private members are included; the most derived declaration
wins for an identical field name or method signature. Final fields remain read-only. This mode attempts
to preserve callable methods when a non-public field has the same name. It uses
`setAccessible(true)` and cannot override Android hidden API restrictions or JVM module restrictions;
reflection access failures become catchable script `TypeError`s. Method-local Java variables are not
available through reflection.

For **Android 10 (API 29)**, the bridge uses public reflection APIs available on that version. Use a
modern Android Gradle Plugin / D8 toolchain supporting Java 17 and enable
[core library desugaring](https://developer.android.com/studio/write/java8-support#library-desugaring)
with a compatible `desugar_jdk_libs` dependency: the engine also uses newer collection factories and
other Java library APIs. Preserve application classes and public members exposed to scripts in your
R8/ProGuard configuration. API 29 device execution has not been verified by the JVM tests.

## Building from source

```bash
./gradlew build
```

Java formatting is enforced by Spotless with Eclipse JDT. Run `./gradlew spotlessApply` to format sources and sort members, or `./gradlew spotlessCheck` to verify them without editing files. Both `build` and `check` include the formatting check. The formatter uses four-space indentation and the member order `SF,SI,F,I,C,M,SM,T`, with field sorting enabled; its settings are in `build.gradle.kts` and `config/eclipse-java-formatter.properties`.

The Gradle toolchain compiles and tests against JDK 17 wherever the build is launched from, so a
JDK 17 installation must be discoverable (Gradle will provision one if it is not). The Gradle 9.9.2
wrapper runs on JDK 17 through 27. Set `JAVA_HOME` to a supported JDK when launching the build.

Test JVM: `./gradlew test -PtestJavaVersion=21` runs the suite on JDK 21 instead of 17, and
`-PtestJavaVersion=25` on JDK 25. Running the engine — not just launching Gradle — on each release
matters, because their behaviour differs: JDK 25 withdrew the atomic access modes from byte-array
view `VarHandle`s, which `Atomics` depends on.

## Architecture

qjs4j is organized into modular packages:

- **core** contains the public Java API for runtimes, contexts, JavaScript values, native functions and property descriptors. Its subpackages group engine features such as module loading, script evaluation and global built-in initialization.
- **vm**: Virtual machine with bytecode execution and stack management
- **builtins** groups JavaScript constructors, prototypes, and their shared operations by family. For example, `builtins.array` contains the array and typed array operations, and `builtins.iterator` contains iterators and generators.
- **compiler**: Parser, lexer, bytecode compiler, and AST

Key technical features:
- Shape-based optimization with hidden classes
- Proper SameValueZero equality for Map/Set
- Complete iterator and async iterator protocols
- Full prototype-based inheritance
- Ephemeron-correct `WeakMap`/`WeakSet`: entries live on the key, so a value cannot keep its own
  key alive

## License

Apache License 2.0 - see [LICENSE](LICENSE) file for details.
