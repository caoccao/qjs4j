# Release Notes

## 0.3.0

### Java API changes

- **New:** `JSRuntimeOptions.setLoopCompilationThreshold(long)` sets how much work a function, a loop or a regular expression does before it gets JVM bytecode of its own. Pass a negative number where classes cannot be defined at run time, for example in a GraalVM native image.
- **New:** `JSRuntimeOptions.setNonExtensibleAppliesToPrivate(boolean)` turns on the TC39 proposal "Non-extensible Applies to Private". It is off by default.
- **Changed:** Getters, setters and targets of bound functions can be any callable object, such as a proxy of a function. `JSPropertyDescriptor.getGetter()` and `getSetter()` and `JSBoundFunction.getTarget()` return `JSObject` instead of `JSFunction`.
- **Changed:** `JSPromise.addReaction(PromiseReaction)` replaces `addReactions(...)`, and `core.promise.HandlerReaction` replaces `JSPromise.ReactionRecord`. `JSPromise.observe(...)` still takes two functions, either of which can be `null`.
- **Changed:** `JSPropertyDescriptor.readDefinition(...)` takes only the context and the object that describes the property.
- **Changed:** `TemporalDuration.microseconds()`, `nanoseconds()` and `toComponents()` use `double`, because a duration can have more of them than fit into a `long`.
- **Changed:** `toJavaObject()` throws a `JSException` when a getter or a proxy trap of the object throws. The map of an object has its `null` properties, and none that are `undefined` or have a symbol as the key.
- **Changed:** `JSIntlDateTimeFormat` is created with a `DateFormatSettings`, which `getSettings()` returns in place of getters such as `getCalendar()`. Its parts are of the type `DatePart` in `core.intl.date`.
- **Changed:** `JSIntlListFormat.formatToParts(List<String>)` replaces `getPatterns()` and `JSIntlDurationFormat.formatListToParts(...)`.
- **Moved:** Most types of `com.caoccao.qjs4j.vm` are now in child packages, for example `vm.bytecode.Bytecode` and `vm.opcode.Opcode`. They are engine internals.
- **Moved:** The packages `regexp` and `unicode` are now `utils.regexp` and `utils.unicode`.
- **Renamed:** Abbreviated names are spelled out, for example `VariableDeclarator.getInit()` is now `getInitializer()`, `JSBytecodeFunction.getClosureVars()` is `getClosureVariables()` and `IsoDateTime.toEpochNs(...)` is `toEpochNanoseconds(...)`. `FunctionParams` is now `FunctionParameters`, and the methods that return it are named `getFunctionParameters()`.
- **Renamed:** `JSGenerator.returnMethod(...)` and `throwMethod(...)` are now `return_(...)` and `throw_(...)`, as in `JSAsyncGenerator`.
- **Moved:** The static methods of `JSIntlObject` that belong to one Intl type are in the class of that type, for example `IntlNumberFormatBuiltins.formatRange(...)`.
- **Removed:** `JSContext.moduleLinker()`, `JSContext.importBindingInstaller()` and the types behind them. To import a module from Java, use `JSContext.loadDynamicImportModule(specifier, referrerFilename)`.
- **Removed:** The overloads of `loadDynamicImportModule` and `loadDynamicImportModuleDeferred` that take a `JSPromise` and its `ResolveState`.
- **Removed:** The `JSContext` methods for the engine's evaluation of `eval` code, such as `pushEvalOverlay(...)` and `evalDirectInternal(...)`.
- **Removed:** The getters of `JSIntlPluralRules` for numbers of digits.
- **Removed:** The static methods of `DataViewPrototype` that read and store numbers, and `getTime(...)`, `getTimezoneOffset(...)` and `valueOf(...)` of `DatePrototype`. Constants such as `DataViewPrototype.GET_INT8` and `DatePrototype.Component.TIME` take their place.
- **Removed:** `RegExpStringIteratorPrototype` and `RegExpBytecode.canSearchLiteral(...)`. The iterators of `matchAll` are of type `JSIterator`.
- **Removed:** `JSIntlSegmenter.createBreakIterator()`. `utils.unicode.segmentation.TextSegmenter` finds the boundaries.
- **Removed:** The protected field `JSObject.sparseProperties`. Use the methods of `JSObject` to read and store elements.
- **Removed:** `JSTypedArray.getObjectTag()`, in favor of `getTypedArrayName()`.
- **Removed:** `JSTypedArrayKind.writeNumber(...)`, in favor of `JSTypedArray.setElement(...)`.
- **Removed:** The static methods of `JSIntlDurationFormat` for numbers with English units, such as `formatWithUnit(...)`. `JSIntlNumberFormat` formats numbers with units in all languages.
- **Removed:** The methods of `JSBytecodeFunction` that described the names visible in a parameter list, such as `getParameterScopeFunctionName()` and `hasArgumentsParameterBinding()`. They were engine internals.
- **Removed:** `JSPropertyDescriptor.fromDescriptorObject(...)`, in favor of `readDefinition(...)`, `createForConstruct(...)` of `JSArrayBuffer` and `JSSharedArrayBuffer`, in favor of `create(...)`, and `JSContext.transferPrototypeFromConstructor(...)`, in favor of `getPrototypeFromConstructor(...)`.

## 0.2.0

### Embedding JavaScript

- Embedded scripts load modules through the host's `JSRuntimeOptions.setModuleLoader(...)` hook. To allow file imports within one directory, pass `new JSFileSystemModuleLoader(root)`. Without a loader, embedded scripts have no file-system module access. [Module loading tutorial](tutorials/tutorial_07_load_es_modules.md)
- `JSException.getSourceLocation()` reports the line, column, and start and end offsets when available, including syntax errors in nested evals and imported modules. `JSCompilerException.getAst()` identifies the offending syntax node when available.
- A host can interrupt a running script from another thread with `JSRuntime.requestInterrupt()`. Interrupts and execution deadlines propagate to the host as `JSTerminationException`, including during promise callbacks, async functions, and resource disposal. Hosts can inspect microtask failures with `JSContext.getMicrotaskFailures()` or register a callback.
- Closing a context releases its global object and host callbacks. Closing it again is safe. Calling `eval()` on a closed context fails before the script runs.
- Decorator syntax and proper tail calls are off by default. `setDecoratorsEnabled(true)` enables parsing decorator syntax only. `setProperTailCalls(true)` enables proper tail calls in strict code.
- Array buffers and their views support byte offsets beyond 2 GiB. Configure the runtime's buffer memory budget with `setMaxDataBlockBytes(long)` and the RegExp backtracking limit with `setRegExpBacktrackLimit(long)`. Exceeding a string length or RegExp backtracking limit raises a catchable `RangeError`.

### Java API compatibility

Recompile applications when upgrading from 0.1.1. Public embedding types retain their package names.

| Affected API | Upgrade guidance |
|---|---|
| Property keys, property descriptors, and promise rejection events | Update Java references from `PropertyKey`, `PropertyDescriptor`, and `PromiseRejectEvent` to `JSPropertyKey`, `JSPropertyDescriptor`, and `JSPromiseRejectEvent`. |
| ArrayBuffer, TypedArray, and DataView lengths and offsets | Use `long` for lengths, offsets, and indices. `IJSArrayBuffer.getBuffer()` returns `JSByteBuffer`. [Large buffer migration guide](migration/LARGE_BUFFERS.md) |
| `JSValue` | The value interface is now a sealed abstract class. Recompile clients that call methods through `JSValue`. |
| `JSClass`, `JSClassBuilder`, `JSValue.isClass()`, and `JSValue.asClass()` | Define a JavaScript class or expose a Java constructor with `JSNativeFunction` and a prototype object. [Host class example](../src/test/java/com/caoccao/qjs4j/examples/HostClassMigrationTest.java) |
| `JSContext.registerModule()`, `getModule()`, and `loadModule()` | Supply module source through `IJSModuleLoader` and use `context.eval(source, filename, true)` to evaluate an entry module. |
| `JSRuntime.getAtoms()`, atom-indexed strings and property keys | Use `new JSString(text)` and `JSPropertyKey.fromString(text)`. The atom table and index accessors have been removed. |
| Type checks and comparisons | Replace `isFalsy(value)` with `!JSTypeChecking.isTruthy(value)`. Use `JSTypeConversions.lessThanResult(...)` for relational comparisons. |
| Custom `JSObject` subclasses | Override `getOwnPropertyDescriptorRaw` and `has(key, depth)` to customize property lookup. The public descriptor getter returns a copy. |
| Disposal from Java | Call `dispose(context)` or `disposeAsync(context)` with the context as the only argument. |
| Date offsets | Use `JSDate.getTimezoneOffsetMinutes(long)` to retain fractional minutes for historical time zones. |

### JavaScript behavior

- Direct `eval` and closures created by it see the caller's lexical bindings at the call site. Reads before a declaration raise `ReferenceError`. Block functions, default parameters, `catch` bindings, and class static blocks now follow JavaScript's scoping and hoisting rules in more cases.
- Modules with top-level `await` or `await using` can suspend until a later promise settles. If module evaluation is still pending when `JSContext.eval()` returns, its result is the completion promise.
- Spread, collection constructors, and built-ins such as `Array.from` honor custom iterators and their `next` methods. Object spread and rest create own data properties even when a prototype defines a setter. Indexed array writes honor inherited setters, and prototype cycles are rejected at any depth.
- `using` in an async function performs synchronous disposal. `await using` awaits asynchronous disposal, and remaining resources are disposed even when an earlier disposer fails. Errors thrown by a getter or proxy trap in another realm reach the calling script.
- JavaScript can catch errors from invalid buffer ranges, revoked proxies, and access before initialization. Formatting an error for display no longer invokes user getters or proxy traps. RegExp literals still work when a script replaces the global `RegExp` binding.

### Command line

The interpreter accepts `--module`, `--eval`, and `--help`. Scripts can read their command-line arguments through `scriptArgs`. An uncaught error prints a stack trace and sets a nonzero exit status.

## 0.1.1

Initial release of qjs4j — a native Java implementation of QuickJS (JDK 17+, zero runtime dependencies).

### Core Language

- Primitive types: String, Number, Boolean, null, undefined, Symbol, BigInt
- Objects, Arrays, Functions (regular, arrow, rest/default parameters)
- All operators including optional chaining (`?.`), nullish coalescing (`??`), logical assignment (`&&=`, `||=`, `??=`)
- Control flow: if/else, switch, for, while, do-while, for-in, for-of, labels
- Destructuring, spread operator, template literals (including tagged templates)
- ES6 classes with inheritance, static members, getters/setters, private fields, static blocks, public fields

### Built-in Objects

- Object, Array, String, Number, Boolean, Date, Math, JSON, RegExp
- Map, Set, WeakMap, WeakSet
- ArrayBuffer, DataView, TypedArrays (Int8 through Float64), Float16Array
- SharedArrayBuffer, Atomics
- Error hierarchy: Error, TypeError, RangeError, SyntaxError, ReferenceError, URIError
- Intl: DateTimeFormat, NumberFormat, Collator, PluralRules, RelativeTimeFormat, ListFormat, Locale
- Proxy, Reflect

### Async Infrastructure

- Promises with all static methods (all, race, allSettled, any, resolve, reject, withResolvers)
- async/await, async generators, for-await-of
- Microtask queue with re-entrancy protection
- Iterator and async iterator protocols with helper methods

### ES6 Module System

- Named/default/namespace imports and exports, re-exports
- Dynamic `import()`, circular dependency handling, module caching

### ES2020–ES2024

- BigInt, optional chaining, nullish coalescing (ES2020)
- String.prototype.replaceAll, Promise.any, WeakRef, FinalizationRegistry (ES2021)
- Array/String.prototype.at, Object.hasOwn (ES2022)
- Array findLast/findLastIndex, toReversed/toSorted/toSpliced/with (ES2023)
- Promise.withResolvers, Object.groupBy, Map.groupBy, ArrayBuffer.detach, `using`/`await using` with DisposableStack (ES2024)
- ShadowRealm (TC39 proposal, opt-in via JSRuntimeOptions)
- Iterator helpers: drop, filter, flatMap, map, take, every, find, forEach, some, reduce, toArray
- Iterator.from, Iterator.concat

### RegExp

- Flags: g, i, m, s, u, y, d, v
- Named capture groups, match indices, Unicode property escapes, lookbehind assertions

### Tooling

- CLI REPL via `QuickJSInterpreter`
- Test262 ECMAScript conformance runner
