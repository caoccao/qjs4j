# Release Notes

## 0.2.0

### Compiler Diagnostics

- `JSCompilerException` now carries the readonly offending AST node via `getAst()` when available, and `JSSyntaxErrorException` carries a readonly source location. Lexer, parser, and compiler locations are preserved on the internal JavaScript error value, so every `JSException` wrapper exposes the readonly line, column, start offset, and end offset via `getSourceLocation()` without exposing the AST, including across `JSContext.eval()`, nested evaluation, function construction, ShadowRealm evaluation, and module paths.

### Error Handling

- Errors raised by the engine — temporal dead zone, `ArrayBuffer`/`TypedArray`/`DataView` range errors, revoked-proxy and private-field type errors — are now catchable by the script's own `try`/`catch`.
- Engine-internal failures report a diagnosable message instead of `VM error: null`.
- Error messages match V8: `Cannot access 'x' before initialization`, `Cannot read properties of null (reading 'foo')`.
- Building an error message no longer runs user getters or proxy traps — including for a thrown `Proxy`, and including the stack the CLI prints.
- Exceptions thrown from a microtask are recorded instead of silently discarded.
- Host termination — an execution deadline or `JSRuntime.requestInterrupt()` — now escapes promise executors, `.then()` handlers, async functions, async generators and disposal, as `JSTerminationException`. Previously it could be demoted to a rejected promise and execution continued.

### Runtime Correctness

- Fixed the Octane v7 failures from [issue #7](https://github.com/caoccao/qjs4j/issues/7): abstract equality no longer coerces ordinary objects when comparing them with `null` or `undefined`, and RegExp literals and species operations keep using the realm intrinsics when the global `RegExp` binding is replaced.
- Object spread and rest create data properties, so a setter inherited from `Object.prototype` no longer intercepts `{...src}`.
- `Object.getOwnPropertyNames()` works on a Proxy wrapping a frozen or sealed array.
- `getOwnPropertyDescriptor()` returns a copy, so callers can no longer mutate an object's stored attributes.
- `break` and `continue` accept contextual-keyword labels such as `of`, `as` and `from`.
- Cyclic and very deep prototype chains raise `RangeError` instead of exhausting the stack.
- `Object.setPrototypeOf()` rejects a cycle at any chain depth, not only within the first 1,000 links.
- An indexed array write runs an inherited setter at any prototype depth.
- `'xx'.repeat(1e20)` raises a catchable `RangeError` instead of failing inside the engine.
- A sloppy-mode function declared in a block is not hoisted to the function or script when its top level declares the same name with `let`, `const` or `class`, wherever that declaration is. Only a `let` or `const` before the block used to count, so `{ function f() {} } return typeof f; let f;` returned `"function"` instead of throwing a `ReferenceError`.
- Nor is it hoisted past a `class`, async function or generator of the same name in an enclosing block or `switch`: `{ class f {} { function f() {} } } return f;` returned `undefined` instead of throwing a `ReferenceError`.
- A script's block-level functions become non-configurable global properties wherever they are nested, as in V8. Inside a loop, `try` statement or label they were configurable.
- A script creates its global properties in V8's order: its `var` and function declarations in source order, then its block-level functions. Function properties used to come last, and the others in no particular order.
- A direct `eval` in a function gives a block-level function no `var` binding when a binding of the caller's takes the name, and leaves that binding alone, as V8 does. `let f = 12; eval('{ function f() {} }'); f` threw a `SyntaxError`; an explicit `var f` still does.
- A direct `eval` sees the caller's bindings that are in scope at the call, and no others. A block's `let`, `const`, `class` or `catch` binding stayed visible after the block ended, and of two bindings of one name the one declared last was read: `{ let x = 1; } eval('typeof x')` gave `"number"`, `let x = 0; { let x = 1; } eval('x')` gave `1`, `{ let f = 1; } eval('var f = 2')` and `eval('{ function f() {} }')` threw a `SyntaxError`, and `{ const x = 1; } let x = 2; eval('x = 3')` threw a `TypeError`. The same holds for a function that calls `eval`, which sees the bindings in scope where it was created, for a function created by eval code, including one created later by a callback of that code run as a promise job, and for one created while an eval runs.
- A direct `eval` sees the bindings of the functions that enclose its caller lexically, not of the functions that called it, and a function called while an eval runs neither reads nor assigns the bindings that eval exposes, as in V8: `function outer() { let q = 1; return inner(); } function inner() { return (() => eval('typeof q'))(); }` gave `"number"`, and an `inner()` that assigned `q = 5` from `outer`'s eval changed `outer`'s `let q`.
- Reading or assigning a caller's `let`, `const` or `class` binding through a direct `eval` before its declaration throws V8's `ReferenceError`, compound and destructuring assignments included. A read returned an internal symbol, and an assignment went through, or threw a `TypeError` for a `const`.
- A direct `eval`'s `var` may not redeclare a destructured `catch` parameter, nor a `let`, `const` or `class` of an enclosing block, at the top of a script too, as in V8. A binding of the same name anywhere else in the function let it through, and at the top of a script nothing was checked. A simple `catch` parameter may still be redeclared (Annex B.3.4).
- A function whose parameter list is not simple binds its body's `var`s apart from its parameters, as V8 does: a closure in a default value sees the parameter, not a body `var` of the same name, and no other body `var` at all. `(function (a, f = () => a) { var a = 2; return f(); })(1)` returned `2`. An eval in the body may declare a `var` named like a parameter, `arguments` included, where it threw a `SyntaxError`, and so may an eval in a named function expression declare its name. From then on the body reads the `var` in place of a parameter or the name, and so do the functions the body created, before the eval too, while the functions of the parameter list keep the parameter. An eval in the parameter list still may not redeclare `arguments`, as Test262 requires.
- A named function expression's own name is immutable to every kind of write, as in V8: `g++`, a destructuring or `for (g of …)` target and a `with` statement's reference changed it, and a write from a strict function nested in a sloppy one passed silently instead of throwing a `TypeError`. Once a `var` of eval code has taken the name over, every write stores in that `var`, from the body or its functions: `(function g() { eval('var g = 2'); g = 5; return g; })()` returned `2`.
- An eval in the parameter list may declare the function's own name, which the parameter list and the body then read as that `var`: `(function g(a = eval('var g = 1')) { return g; })()` threw a `SyntaxError` and returns `1`, as the specification says. V8 14 agrees; V8 15.8 throws.
- A direct `eval`'s `var` or function named like a simple `catch` parameter around the call is a binding of the function's or script's variable environment and leaves the parameter alone (Annex B.3.4): `try { throw 1 } catch (e) { eval('function e() {}'); typeof e }` gave `"function"` instead of `"number"`, and after the `catch` block the binding was missing or held the parameter's value.
- A `var` or function that eval code's own direct `eval` declares belongs to the function or script the outer eval code is in: `eval("eval('var x = 2')"); x` threw a `ReferenceError`. A `let` of the code between still makes the `var` a `SyntaxError`.
- A function that eval code creates keeps reading and writing the caller's bindings after the eval returns, the binding of the loop iteration it was created in and the object of a `with` statement around the eval included: `var h = eval('() => a'); h()` threw a `ReferenceError`. While an eval runs, its code and a function an earlier eval created see each other's writes to those bindings. A function declaration's own name, which belongs to the code around it, can be assigned through `eval` too.
- A block's `let` or a `catch` parameter around a direct `eval` comes before a `var` an earlier eval declared: `eval('var y = 5'); { let y = 2; eval('y') }` gave `5`. A strict eval's own `var` named like a local of the caller starts out `undefined` instead of holding the local's value.
- An arrow function reads the `arguments` binding of the function it is in, as QuickJS does, so a write to it or a `var arguments` of eval code changes what every arrow there reads, and `(() => arguments)() === arguments`. Each arrow read an arguments object of its own, made when it was created. At the top of a module an arrow has no `arguments` either.
- A binding of a function between a nested function and a `with` statement comes before the statement's object: `with ({ x: 'with' }) { (function () { var x = 'inner'; return () => x; })()() }` gave `"with"`.
- A function declared in a block can call one declared after it in the same block in strict code too, and a `finally` block hoists its declarations: `'use strict'; { function f() { return g(); } function g() {} f() }` threw a `ReferenceError`, and so did calling, in a `finally` block, a function declared further down. In strict eval code, a function could not call one declared after it either.
- A function declaration behind a label at the top of a function body is hoisted like any other: `var r = typeof f; l: function f() {}` left `r` `"undefined"`. At the top of a script, such a declaration of a restricted name such as `undefined` fails before the script runs, with the `TypeError` Test262 requires, instead of running it.
- A sloppy-mode block-level function's `var` binding shadows the name of the function expression it is in, and the functions declared at the top of the body can capture it: `(function f() { if (false) { function f() {} } return typeof f; })()` returned `"function"`, and a sibling function reading the block-level function threw a `ReferenceError`.
- A class static block binds its `var` and function declarations, and its top-level `let`, `const` and `class` names, before its first statement runs, and a direct `eval` in the block sees them. `static { this.r = x; if (false) { var x; } }` read an outer `x`, a function declared in the block was `undefined` above its declaration, a closure created before a `let` saw an outer binding of the same name, and `eval('x')` threw a `ReferenceError`.
- A module may export a `var` declared in a nested block, and a `var` in a nested block may not redeclare a top-level lexical name or an imported binding. A named class expression such as `(class X {})` declares no module binding.
- A module whose top-level `await`, or `await using` disposal, waits for something that settles later, such as a timer, suspends until it settles, as in V8. A module run with `qjs4j -m -e`, and a module whose `await` does not begin a line, ran each top-level `await` by draining the job queue in place, and failed with an internal engine error when that left the promise pending. `JSContext.eval` returns such a module's completion as before when it settles during the eval, and otherwise the promise of its completion.
- A `"use strict"` directive in an arrow function's body makes the body strict mode code as the parser reads it: `() => { 'use strict'; return 010; }` and a `var yield` there were accepted.
- Spread, `Array.from`, `Map.groupBy`, `Object.groupBy`, `Object.fromEntries`, `Math.sumPrecise`, the `Promise` combinators, `TypedArray.from`, the typed array constructors, `AggregateError` and the `Map`, `Set`, `WeakMap` and `WeakSet` constructors iterate a string through `String.prototype[Symbol.iterator]` and step an engine iterator through the `next` read when it was opened, as V8 does. Replacing either used to have no effect: `[...'ab']` after `String.prototype[Symbol.iterator] = function* () { yield 'X'; }` gave `a,b` instead of `X`, and an array iterator whose own `next` reports done still spread its elements. Each also reads `next` once rather than on every step.
- Those built-ins report a value that is not iterable, a `next` that is not callable and an iterator result that is not an object with V8's messages, such as `number 5 is not iterable (cannot read property Symbol(Symbol.iterator))`. A `next` that is not callable fails when it is first called; `TypedArray.from` treated it as an empty iterator. `new AggregateError('😀')` keeps the emoji whole, and the typed array constructors read `Symbol.iterator` once.
- `Map.groupBy` closes the iterator when its callback throws. `Math.sumPrecise` no longer closes it when reading a step's `done` or `value` throws, and a `return()` that throws no longer replaces its `TypeError` for a value that is not a number.
- A `using` or `await using` declaration registers and disposes its resources through the engine, as V8 does. It looked `DisposableStack`, `AsyncDisposableStack` and `SuppressedError` up by their global names and called the stacks' `use`, `dispose` and `disposeAsync`, so replacing any of them changed what every declaration did.
- A `using` declaration in an async function reads only `Symbol.dispose` and disposes without awaiting: it preferred `Symbol.asyncDispose` and awaited the disposal. Leaving a block with `await using` declarations takes as many jobs as in V8, one for each result awaited and one for a null resource, where it took one more. An `await using` whose `Symbol.asyncDispose` is not callable throws a `TypeError` instead of falling back to `Symbol.dispose`. `using` and `await using` may share a module's top level, which was a `SyntaxError`.
- A resource is disposed when an error from a call leaves an arrow function, a class constructor or method, a class static block, a `finally` block or a module, as it was in a block or an ordinary function. Only a `throw` statement disposed it there. `throw undefined` from a block with resources throws `undefined` instead of completing the block normally.
- A declaration and a stack's `use` report a resource that is not an object or has no callable dispose method with V8's messages, such as `Symbol(Symbol.dispose) is not a function`, let an error from a `Symbol.dispose` getter through instead of replacing it, and accept a callable proxy as the method, as `adopt` and `defer` accept one as the callback. `DisposableStack.prototype.dispose` and `AsyncDisposableStack.prototype.disposeAsync` ignore their arguments: an error passed to either was thrown. `disposeAsync` awaits a resource's `Symbol.dispose` method once, as V8 does.
- `await using` and `AsyncDisposableStack.prototype.disposeAsync` await the promise the specification wraps a `Symbol.dispose` method's call in, so a getter on `Promise.prototype.constructor` that throws rejects the disposal, as in V8; they awaited `undefined`. `await using` also resolves each value it awaits through the intrinsic `Promise` before awaiting it, as V8 does, which reads a returned promise's `constructor` a second time.
- `adopt`, `defer`, `new Promise` and `Array.fromAsync` name a value that is not callable as V8 does in their `TypeError`: an error by its name and message, `Error: a is not a function` where it was `[object Error]`, and a proxy by its target's error text or constructor, `#<Object>` where it was `[object Object]`. These messages, and V8-style messages that name an object by its constructor, compare an object's `toString` with the original `Error.prototype.toString` and `Object.prototype.toString`, not with what a script assigned to them: after `Error.prototype.toString = Object.prototype.toString`, `{}` was named as an error with no name or message, and after a script replaced `Object.prototype.toString`, `{}` was still named `#<Object>` where V8 names it `[object Object]`.
- An error thrown by a getter of another realm's object reaches the code that reads the property, wherever it reads it: `foreign.x`, spread, `Object.assign`, `JSON.stringify`, a resource's `Symbol.dispose` getter, a proxy handler's getter for a trap, and the `then` or `constructor` getter of a value being awaited or resolved. The error was left pending in the other realm's context, so the read went on as if the getter had returned, a proxy fell through to its target, and an `await` or a disposal completed normally. A read that succeeds no longer takes an unrelated exception the other context held. The `TypeError` of a class constructor that a built-in or a promise job calls as a function reaches the caller too, where the call returned it as its result.
- An async function of another realm runs in its own realm, as a generator does: its global object, and the promise it returns, are its realm's. It ran against the caller's global object. A resource that `AsyncDisposableStack.prototype.use` of another realm registers is disposed through a promise of that realm.
- A `then` getter or proxy trap that throws when a disposer's result is awaited rejects that await, and disposal goes on to the remaining resources. The error escaped the disposal, so the remaining resources were not disposed, the scope's error was lost, and `AsyncDisposableStack.prototype.disposeAsync` threw instead of returning a rejected promise, or left it pending.
- A `return`, `break` or `continue` that leaves a `try` block removes the block's catch handler before anything outside the block runs, as QuickJS does. The handler stayed active, so the `catch` clause caught what came after the jump: an error from a disposer, from an iterator's `return()`, from a `finally` block outside the `try`, which then ran a second time, or from a later statement of the same function, such as `throw` after `break` out of the block.

### Resource Limits

- Catastrophic RegExp backtracking raises `RangeError` instead of hanging. Tunable via `JSRuntimeOptions.setRegExpBacktrackLimit(long)`.
- Oversized strings raise `RangeError` instead of `OutOfMemoryError`.
- `JSRuntime.requestInterrupt()` stops a runaway script from another thread.
- The RegExp backtracking stack has a memory ceiling of 64 MiB, matching V8, rather than a count of entries whose size the pattern chose.
- RegExp backtracking uses a fraction of the memory it did, so patterns over very large subjects — matching every code point in Unicode, for instance — no longer exhaust the budget.
- A pattern may declare at most 254 capture groups, matching QuickJS. Beyond that is a `SyntaxError`.

### Embedder API

- `JSObject.set(int, JSValue)` honours frozen, sealed and non-extensible objects at every index.
- Array creation, `toArray()` and `setLength()` raise `JSRangeErrorException` instead of Java runtime exceptions.
- `JSContext.close()` releases the realm — including the global object, declaration tables and host callbacks — and is idempotent; every `eval()` overload on a closed context fails fast, before running anything.
- `createJSArray()` rejects a length outside `[0, 2^32 - 1]` instead of building an array that reports it.
- `JSArrayBuffer.resize()`/`transfer()` raise `TypeError` for a detached or non-resizable buffer and `RangeError` for an invalid length, and their `@throws` declarations now match.
- Exotic `JSObject` subclasses override `getOwnPropertyDescriptorRaw` and `has(key, depth)`; the public views over them are `final`, so an out-of-date override is a compile error rather than a silent behaviour change.
- `JSRuntime` documents its threading contract: one context per thread.
- The decorators proposal's syntax — `@decorator` before a class or class element, and `accessor` fields — is off by default, as in V8, where it is a `SyntaxError` and `accessor` is an ordinary element name. `JSRuntimeOptions.setDecoratorsEnabled(true)` accepts it; Test262's `decorators` tests need it. Decorators are parsed but not applied.
- Proper tail calls are off by default, as in V8: every call keeps its caller's frame, so a strict function that returns a call still appears in `e.stack`, and deep strict recursion raises `RangeError`. `JSRuntimeOptions.setProperTailCalls(true)` restores ES2015 proper tail calls, which the Test262 `tail-call-optimization` tests require.
- A `Program` built as a module is strict mode code whatever its `strict` argument says, as the compiler always treated it.
- An internal engine invariant failure — an operand-stack underflow, an internal marker where a value belongs, malformed bytecode — is raised as the new `JSEngineInvariantException`, which is not a JavaScript completion: no promise or `catch` turns it into a script value, and the interpreter reports it as `JSTerminationException` with it as the cause.

### Removed and Changed Public APIs

#### Java package moves

Java clients using the following types need to update their imports and recompile.
Package names in the table are relative to `com.caoccao.qjs4j`.

| Types previously in `core` | New package |
|---|---|
| `JSFunction`, `JSBytecodeFunction`, `JSNativeFunction`, `JSBoundFunction`, `JSArguments`, `JSCall`, `JSNativeCallback`, `IJSConstructor`, `JSConstructorType` | `core.function` |
| `JSShape`, `PropertyKey`, `PropertyDescriptor` | `core.property` |
| `JSBigIntObject`, `JSBooleanObject`, `JSNumberObject`, `JSStringObject`, `JSSymbolObject` | `core.boxed` |
| `JSProxy`, `JSReflectObject` | `core.proxy` |
| `JSMicrotaskQueue`, `IJSMicrotaskFailureCallback` | `core.microtask` |
| `JSShadowRealm` | `core.realm` |
| `JSForInEnumerator` | `core.iterator` |
| `JSIntlObject` | `core.intl` |
| `JSTemporal*` value classes and interfaces | `core.temporal` |
| `JSKeyword` | `compilation.lexer` |

#### API replacements

0.2.0 is a breaking release for embedders that used the internally unused subsystems below; they were removed rather than deprecated. Code written against the replacements compiles against 0.1.1 as well, so it can be migrated before upgrading.

| Removed in 0.2.0 | Use instead |
|---|---|
| `JSClass`, `JSClassBuilder` (and `JSClassBuilder.BuilderWithClass`, `JSClass.PropertyDescriptor`), `JSValue.isClass()`, `JSValue.asClass()` | A native constructor with a prototype object: `new JSNativeFunction(context, "Widget", 1, callback, true, true)`, define `prototype` on it and `constructor` on the prototype, put instance methods on the prototype and static methods on the function. `examples/HostClassMigrationTest` shows the whole pattern. A class written in JavaScript and evaluated is the other option. |
| `AtomTable`, `JSRuntime.getAtoms()` | Nothing: strings are not interned. |
| `new JSString(String, int)`, `JSString.atomIndex()` | `new JSString(String)`. Two strings are equal when their values are. |
| `PropertyKey.fromAtom(String, int)`, `PropertyKey.getAtomIndex()`, `PropertyKey.isInterned()` | `PropertyKey.fromString(String)`. |
| `JSShape.copy()`, `JSShape.getDescriptors()` | `JSObject.getOwnPropertyDescriptor(PropertyKey)` for one property's attributes. |
| `JSTypeChecking.isFalsy`, `isSameType`, `requireNotNullish`, `requireNumber`, `requireString`; `JSTypeConversions.lessThan`, `toInt8`, `toUint8` | `!JSTypeChecking.isTruthy(value)`, `JSTypeChecking.typeof(value)`, `JSTypeConversions.lessThanResult`, `JSTypeConversions.toInt32` with a cast. |
| `DtoaConverter.convertInt`, `convertIntRadix`, `convertLong`, `convertLongRadix`; `CharacterClass.notDigit`, `notWhitespace`, `notWord`, `matchesIgnoreCase` | `JSTypeConversions.toString` on a `JSNumber`; the RegExp compiler builds its own classes. |
| `Bytecode.getDecodedOpcodes()`, `Bytecode.getOpcodeRebaseOffsets()`, `JSGeneratorState.getYieldCount()`, `incrementYieldCount()`, `WeakRefConstructor.construct` | Nothing: the interpreter decodes `Bytecode.getInstructions()` directly, and generators resume from their saved frame. |
| The `public static final` table arrays of `UnicodePropertyTables`, `JSIntlDurationFormat` and `TemporalConstants` (`LUNISOLAR_MONTH_LENGTHS_YEAR_1899`), and `TemporalConstants.BI_BILLION`, `SOLAR_DAY_NANOSECONDS` | The arrays are package-private: a public array could be modified by any caller. Use `TemporalConstants.BI_SECOND_NANOSECONDS` and `DAY_NANOSECONDS`. |
| `JSGeneratorState.isYieldStarReturnCompletion()`, `getYieldStarCompletionValue()`, `setYieldStarCompletion(JSValue, boolean)`, `clearYieldStarCompletion()` | Nothing: an async generator's `yield*` runs as a bytecode loop whose state is in the generator's own frame. |
| `Statement.getVarDeclarators()`, `Statement.containsVarArguments()` | `Program.getHoistedDeclarations()` and, for a function body or class static block, `BlockStatement.getHoistedDeclarations()` and `StaticBlock.getHoistedDeclarations()`: the parser records a scope's `var` declarators and Annex B block-level functions as it reads them, so a statement no longer collects them by walking its children. A node built without the parser derives them from its statements on first use, with `HoistedDeclarationCollector.collect(List, boolean)`. |
| Changing the lists returned by `Program.getBody()`, `BlockStatement.getBody()`, `StaticBlock.getBody()`, `SwitchStatement.getCases()`, `SwitchStatement.SwitchCase.getConsequent()` and `VariableDeclaration.getDeclarations()` | Build a new node from a changed list. The lists are read-only views, so a tree cannot drift from the declarations recorded for it. |
| `AnnexBFunctions` | `HoistedDeclarations.annexBFunctionNames()`, from the same methods. One rule now decides both the bindings a function body creates and the global properties a script declares, where `GLOBAL_COLLISIONS` and `HOISTING` disagreed. `Program.GlobalDeclarations.annexBFunctionDeclarations()` lists the global names only block-level functions declare. |
| `com.caoccao.qjs4j.cli.BytecodeCompilerTool` | Nothing yet. It could not write any script: `Bytecode` is not serializable, so every run failed after opening the output, which truncated an existing file. Nothing read its output either. A persisted bytecode format is future work. |
| `JSIteratorHelper.forOf`, `isIterable`, `iteratorNext`, `toArray(JSContext, JSValue)`, `toArray(JSContext, JSIterator)` | `JSIteratorHelper.getIterator(context, value)` and the record's `stepValue(context)` for one value at a time, or `JSIteratorHelper.iterableToList(context, value)` for all of them. The removed methods took a string's iterator and stepped an engine iterator or generator without the methods a script can replace. |
| `JSDisposableStack.dispose(JSContext, JSValue)`, `JSAsyncDisposableStack.disposeAsync(JSContext, JSValue)` | `dispose(JSContext)` and `disposeAsync(JSContext)`, which take no completion: `using` declarations no longer dispose through a stack. A scope's resources are a `JSDisposeCapability`'s, which its compiled code creates with `SPECIAL_OBJECT` and calls through a prototype no script can reach. |

`BytecodeCompiler` states its contract: functions, classes, regular expressions and tagged-template strings arrays are created in the realm of the context given with `setContext(JSContext)`, and its runtime's options apply. Without a context, a program that creates none of them compiles, and the first one that would is a `JSCompilerException` naming it — previously a `NullPointerException`, or for a regular expression a misleading `SyntaxError`.

Changed signatures:

- `JSContext.takeRejectionReason` takes a `RuntimeException` instead of an `Exception`, and rethrows one that is not a JavaScript completion.
- `VirtualMachine.executeGenerator` and `executeAsyncFunction` take only the `JSGeneratorState`.
- `JSIterator` is `final`: the `for...of` loop steps an engine iterator in Java without calling its `next`, which a subclass could not have overridden safely.
- `JSIteratorHelper.IteratorRecord.nextMethod()` is a `JSValue`, not a `JSFunction`: a callable proxy is a `next` method too. Call it through `JSCall.call`.
- `JSIteratorHelper.getIterator` returns the `IteratorRecord` rather than the iterator; `iterator()` is the iterator. It returns null, with no exception pending, for a value that has no callable `Symbol.iterator` method, which `JSIteratorHelper.throwNotIterable` reports as V8 does.
- `YieldResult`, the interpreter's record of a suspension, has the components `type`, `value`, `delegateIterator`, `delegateNextMethod` and `delegationProgramCounter`; `cachedNextMethod()` is `delegateNextMethod()`, and `nativeAsyncIterator()` and the constructors that took it are gone with the delegation they described.
- `JSAsyncGenerator.AsyncGeneratorState` has a `DRAINING_QUEUE` state: a completed generator settling the requests queued while it ran.
- `JSShape` describes shapes that objects share. `new JSShape()` is `JSShape.createRoot()`, and an object starts from its realm's `JSContext.getRootShape()`. `addProperty(PropertyKey, int)`, `changeFlags(int, int)` and `removeProperty(int)` take attribute flags (`JSShape.WRITABLE`, `ENUMERABLE`, `CONFIGURABLE`, `ACCESSOR`) and return the shape the object moves to; `getDescriptor` and `getDescriptorAt` are gone, as a shape no longer holds values. `getFlagsAt(int)` reads a property's attributes, and `JSObject.getOwnPropertyDescriptor(PropertyKey)` its descriptor.
- `Opcode.Handler.call` takes the `StackFrame`, which now holds the activation state the package-private `ExecutionContext` held.

Deprecated, still binary compatible:

- `JSDate.getTimezoneOffset(long)` returns whole minutes, as before; `getTimezoneOffsetMinutes(long)` returns the fraction an offset with seconds has, which `Date.prototype.getTimezoneOffset()` now returns as V8 does.
- `JSAsyncIterator.createAsyncFromSyncIteratorForClose(JSContext, JSObject)` is `createAsyncFromSyncIterator(JSContext, JSObject)`, whose wrapper also has `throw`.
- `ModuleSourceScan.moduleTokenLocation(List, int, String)` ignores the source: `moduleTokenLocation(List, int)` reads the token's own end.

### Performance

- Compiling large functions is no longer quadratic — an 8,000-branch function compiles 5x faster.
- The parser records each function's and program's `var` declarations and sloppy-mode block-level functions as it reads them, so neither its early-error checks nor the compiler walk the statements again to find them. Compiling is 2–3 % faster.
- Array, RegExp and tagged-template literals are no longer retained for the lifetime of the VM.
- The interpreter dispatches with a `switch` on each instruction byte and runs the opcodes most code executes inline, keeping the program counter, the operand stack depth and the operand stack in locals.
- Objects built the same way share a shape, as in QuickJS. Named property reads, assignments and object literal definitions go through inline caches of each name a function uses, keyed by shape; a cache that keeps missing backs off and tries again now and then, rather than giving up for good. Global variables are read and written through a cache of each name a function uses, with global `let`, `const` and `class` bindings as slots. Only the context that first records into a cache records into it, so contexts that share compiled code, even on other threads, never write each other's caches; closing a context clears the values of its global bindings, so compiled code kept after the context closes holds none of them.
- A call allocates one frame object rather than a frame and an execution context, and a call from one bytecode function to another goes straight to the VM. A call needs about 40 % less Java stack, so a given thread recurses about 1.6 times as deep.
- Together these take 3 % less time over the 79 operations of `./gradlew commonOperationsBenchmark` (geometric mean, JDK 17), and less in 47 of them: up to 28 % less for property addition, and 18–19 % less for rest parameters, `Math` functions, loops and floating-point arithmetic.
- Spread and the built-ins above step the engine's Array, Map, Set and String iterators, and generators, in Java when their `next` is the intrinsic one, without building a `{ value, done }` object and reading it back. The array iterator reads dense elements directly, and spread appends to dense storage. `[...a]` over 1,000 elements takes 0.23 of its previous time, `new Set(a)` and `[...set]` 0.32, spreading a string 0.49, `Object.fromEntries` 0.59 and `Map.groupBy` 0.75 (JDK 17); over the 84 operations of `./gradlew commonOperationsBenchmark` the change takes 0.95 of the time it did.
- A scope with `using` declarations creates its dispose capability with `SPECIAL_OBJECT` instead of looking up and constructing a `DisposableStack`, and reads its methods through the inline cache. A `using` in an async function no longer awaits. A block with one `using` resource takes 0.89 of its previous time and a `using` in an async function 0.69, and `await using` about the same, 1.02 (JDK 17); the 84 operations of `./gradlew commonOperationsBenchmark` take 1.01 of the time they did. `src/test/resources/performance/disposal-operations.js` holds the `using` operations, and [docs/performance.md](performance.md#comparing-two-builds) the commands that compare two builds with it. A run of null or undefined resources is kept as one record, so registering them takes no memory each.

### CLI

- `QuickJSInterpreter` gains `--module`, `--eval` and `--help`, exposes `scriptArgs`, and reports uncaught errors with a stack trace and a non-zero exit code.

### Build and Tooling

- A Gradle toolchain pins compilation to JDK 17. The Gradle 9.9.2 wrapper supports launching the build on JDK 17 through 27.
- Compiler lint is enforced with `-Werror`; Javadoc lint enabled; JaCoCo now verifies coverage rather than only reporting it.
- CI runs Test262 with a failure-preserving pipeline, and runs the test suite on JDK 17 and 21 rather than compiling for 17 in both.
- `./gradlew commonOperationsBenchmark` times 84 common JavaScript operations in QuickJS, qjs4j and V8 (Javet), and fails if the engines compute different results. [docs/performance.md](performance.md) publishes the comparison.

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
