# Release Notes

## 0.3.0

### Embedding JavaScript

- After the host clears an interrupt, the next `JSContext.eval()` can use the full configured call depth again, even if the interrupted script was deep in recursion. If a host callback handles termination of a nested evaluation, the outer script resumes in its original strict mode.
- A loop that keeps running gets JVM bytecode of its own, which HotSpot compiles to machine code. `JSRuntimeOptions.setLoopCompilationThreshold(long)` sets how much work a loop does before that. Pass a negative number if the host cannot define classes at run time, for example in a GraalVM native image.
- Most types of the `com.caoccao.qjs4j.vm` package are now in child packages, for example `vm.bytecode.Bytecode` and `vm.opcode.Opcode`. They are engine internals. If an application imports them, update its imports.

### JavaScript behavior

- Calling `function g(a) { var x; return x; }` as `g(1, 'extra')` now returns `undefined`. Extra arguments remain available through `arguments` and rest parameters.
- With `setProperTailCalls(true)`, a function called in tail position resolves globals in its own realm. Non-strict callees also use their own realm when boxing `this`. Arrow functions called in tail position retain their captured `new.target`.
- In non-strict code, a computed class key or an `extends` expression now has the `this` and `super` of the code around the class. Before, `this` was `undefined` there. These expressions now follow strict mode in generators and async functions too.
- Computed class keys are evaluated in the order of the class elements. Before, the keys of all methods came first. A computed method key can use the private names of its class.
- Async arrow functions in class fields can use `await`, for example `class C { load = async () => await fetchData(); }`. Before, this was a syntax error.
- In class static blocks, `arguments` is a syntax error and `new.target` is `undefined`, also in arrow functions and direct `eval`. A direct `eval` in a static block or a field initializer sees all variables around the class.
- `#x in object` is true only if the object itself has the private element. Before, it also searched the prototypes and called a proxy's `has` trap.
- Adding a private method or accessor to a proxy no longer calls its `getPrototypeOf` trap, and works if the proxy is revoked. `super` in a private method always starts at the prototype of its class.
- `typeof name` in a `with` statement looks the name up on the object, so `with ({ a: 'x' }) typeof a` gives `"string"`. A variable declared inside the `with` statement now takes precedence over a property of the same name. Class fields and static blocks see the object too.
- Every form of assignment in a `with` statement now goes to the object if it has the name: logical assignments, destructuring, loop variables and `var` declarations too, and also if the name is a constant outside. Direct `eval` in a `with` statement reads, writes and deletes the properties of the object itself. Before, it worked on a copy.
- A closure created in a `with` statement in a loop keeps the object of its own iteration.
- `for (var x of list)` and `for (var x in object)` inside a block, such as an `if` or `try` block or another loop, now assign the variable of the function. Before, they assigned a separate variable, and `x` was `undefined` after the block.
- A variable that non-strict `eval` code declares in a function is now seen by the closures in that function. One declared by `eval` in a default parameter value no longer becomes a global variable. Constants and the names of function expressions cannot be changed by `eval` code in a nested function, and `eval('delete x')` returns `false` for a variable of the function.
- `delete` removes a variable that `eval` declared under the name of the function or, in a function with default, rest or destructured parameters, under the name of a parameter. It returns `true`, and the name is the function or the parameter again. Before, it returned `false`.
- `eval` in a function that the host or a promise calls, such as a `then` callback, now declares its variables in that function. Before, `eval('var x = 1')` there created a global variable and could not assign the variables of the function. `eval` code that an indirect `eval` runs now declares global variables.
- `eval` code in a nested function finds the nearest variable of a name. Before, a variable that `eval` had declared in a function farther out could hide it.
- Assigning to the name of the running function expression in `eval` code no longer changes a global `let` variable of the same name. In strict code, `eval` no longer throws when a constant or class name around it is also a global `var`.
- `eval` code that uses `globalThis.x` now reads, assigns and deletes the global variable, also when the function that calls `eval` has a variable `x`. Before, it was the function's own variable, which `Object.keys(globalThis)` listed too, and `delete globalThis.x` had no lasting effect.
- In `with (globalThis)`, an assignment in a function that uses `eval` now goes to the global variable, also when the function has a variable of the same name.
- `delete x` in a function removes a variable that `eval` declared there, also when the script has a global variable `x`. Before, it returned `false`.
- `eval` code that uses a private name such as `#x` always finds the one of the nearest class. Before, it could find the `#x` of a class farther out.
- `eval` code in a block of a script now finds variables that are still `undefined`. Before, `{ let x; eval('x = 5'); }` created a global variable.
- `eval` code in a function can declare functions named `NaN`, `Infinity` or `undefined`, and finds a function expression that has such a name.
- In the default parameter values of a function expression, `eval` cannot declare a variable that has the name of the function. As in V8 15, `(function f(a = eval('var f')) {})()` throws a `SyntaxError`.
- `let f = 1; eval('{ function f() {} }')` no longer throws a `SyntaxError`. The function is only visible in its block.
- An `eval` function that a `with` statement's object provides now gets the object as `this`.
- An anonymous class gets its name before its static fields and blocks run in every place that names it, for example `const { A = class { static id = this.name; } } = {}`. This includes default values, class fields, computed keys and `export default (class {})`. A class inside the `extends` expression or a key of another class no longer gets the name of that class.
- `class A extends undefined {}` throws a `TypeError`.
- A shorthand property with an initializer, as in `{ a = 1 }`, is a syntax error everywhere except in a destructuring pattern, for example in `f([{ a = 1 }])`. So are `class {}` as a statement, a pattern after `...` in an object pattern, and a literal on the left of a compound assignment, as in `[a] += 1`.
- Classes and functions can be named `async`, `of`, `as` or `from`, and `let` can declare variables with these names.
- Exported functions can have destructured parameters, and there can be comments and line breaks between the keywords of an export. Before, modules with code such as `export function f({ a }) { return a; }` were rejected with a syntax error. `String()` of an anonymous `export default function () {}` returns its source text. Before, it showed an internal name.
- A comma without an argument, as in `f(,)`, is a syntax error. The `in` operator is allowed inside brackets in the head of a `for` loop, as in `for (let x = f('a' in object); ;)`. Before, this was a syntax error.
- `super()` in an arrow function, in direct `eval` or in a default parameter value now adds the fields and private methods of the class to the instance.
- Field initializers no longer see the parameters and variables of the constructor. In `const a = 1; class C { x = a; constructor(a) {} }`, `x` is always `1`.
- `yield` can be followed directly by a template literal.
- Assigning to a character of a `String` object, such as `new String('abc')[0] = 'x'`, is ignored in non-strict code and throws a `TypeError` in strict code. This also applies to objects that inherit from a `String` object.
- `Reflect.ownKeys()` no longer lists internal symbols for a class with computed field names. For a `String` object it lists the character indices, and `Object.keys()` no longer lists them twice after the object is sealed or frozen.
- A class can add private fields, methods and accessors to an object that is not extensible, for example a frozen object that its base class returns, as in V8. `JSRuntimeOptions.setNonExtensibleAppliesToPrivate(true)` makes this a `TypeError`, as the TC39 proposal "Non-extensible Applies to Private" has it.
- `Reflect.ownKeys()` and similar functions no longer list the private names of an array, and freezing an array no longer makes its private fields read-only.
- `Date.prototype.toString()` and `toTimeString()` always print the full time zone name, for example `(Central European Standard Time)`. Before, scripts without a file name got the abbreviation.
- A caller that catches a `RangeError` at the maximum call depth retains its own strict mode. A write to a read-only property still throws `TypeError` in a strict caller and is ignored in a non-strict caller.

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
