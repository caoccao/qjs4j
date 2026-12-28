# qjs4j

[![Build and Test](https://github.com/caoccao/qjs4j/workflows/Build/badge.svg)](https://github.com/caoccao/qjs4j/actions) [![Maven Central](https://img.shields.io/maven-central/v/com.caoccao.qjs4j/qjs4j)](https://central.sonatype.com/artifact/com.caoccao.qjs4j/qjs4j) [![License](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](https://opensource.org/licenses/Apache-2.0)

qjs4j is a native Java implementation of QuickJS - a complete reimplementation of the QuickJS
JavaScript engine in pure Java, with zero external dependencies.

### Features Beyond QuickJS

qjs4j includes features not present in the original QuickJS:

- **Float16Array**: IEEE 754 half-precision (16-bit) floating point typed array support
- **ES2024 Features**: Promise.withResolvers, Object.groupBy, Map.groupBy
- **ShadowRealm (runtime-gated)**: Proposal feature support for test262 compatibility, enabled via `JSRuntimeOptions.setShadowRealmEnabled(true)`
- **Module System**: ES6 modules with dynamic `import()`. Modules are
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

## Documentation

- **[Tutorials](docs/tutorials/README.md)**: Learn to embed JavaScript in Java, from a first expression to a checkout built with ES modules
- **[Features](docs/migration/FEATURES.md)**: Complete list of implemented JavaScript features

## Installation

### Gradle (Kotlin DSL)

```kotlin
dependencies {
    implementation("com.caoccao.qjs4j:qjs4j:0.2.0")
}
```

### Gradle (Groovy DSL)

```groovy
dependencies {
    implementation 'com.caoccao.qjs4j:qjs4j:0.2.0'
}
```

### Maven

```xml
<dependency>
    <groupId>com.caoccao.qjs4j</groupId>
    <artifactId>qjs4j</artifactId>
    <version>0.2.0</version>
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
    JSValue object = context.eval("({ name: 'qjs4j', version: '1.0' })");
    if (object instanceof JSObject jsObject) {
        JSValue name = jsObject.get("name");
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
- **vm** runs the bytecode: the interpreter, its frames and its operand stack. Its subpackages contain the bytecode and opcode handlers, the caches that closures share, and the faster execution of hot loops, up to generated JVM bytecode.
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

Apache License 2.0 - see the [LICENSE](LICENSE) file for details. The data from Unicode and ICU has licenses of its own: [LICENSE-UNICODE](LICENSE-UNICODE) and [LICENSE-ICU](LICENSE-ICU).
