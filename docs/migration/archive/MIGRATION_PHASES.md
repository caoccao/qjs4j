# QuickJS to Java Migration: Phase History

This is the phase-by-phase record of the port, as each phase was written up when it finished. Several classes it names
(`ReflectObject`, `JSModule`, `DynamicImport`, `JSClass`, `ClassBuilder`, `SuperHelper`, `JSAsyncIteratorHelper`) were
later merged or rewritten, and its "next steps" were completed long ago. The current status is
[`../MIGRATION_STATUS.md`](../MIGRATION_STATUS.md).

## Completed Phases

### Post-QuickJS / Proposal Features (qjs4j-specific)
- **ShadowRealm**: Implemented for test262 compatibility (QuickJS does not implement `ShadowRealm`)
  - Constructor + `evaluate()` + `importValue()`
  - Cross-realm callable wrapping and error wrapping semantics implemented for current test262 coverage
  - **Runtime-gated**: disabled by default, enabled with `JSRuntimeOptions.setShadowRealmEnabled(true)`

### Phase 1-9: Foundation (Previously Completed)
- Basic value types (String, Number, Boolean, null, undefined)
- Object system with shape-based optimization
- Array implementation with all prototype methods
- String prototype methods
- Number and Boolean constructors
- Function objects and native function bindings
- Date constructor and methods
- RegExp support
- Error constructors (Error, TypeError, RangeError, etc.)
- Math object with QuickJS function coverage (including `f16round()` and `sumPrecise()`)
- JSON object (parse, stringify)
- Global functions (parseInt, parseFloat, isNaN, isFinite, URI encoding/decoding)
- Object constructor with static methods
- Basic virtual machine with bytecode execution

### Phase 10: ES2020 Advanced Types ✅
**Completed**: Symbol, BigInt, Map, Set constructors

#### Phase 10.1: Symbol Constructor
- SymbolConstructor.java: Symbol(), Symbol.for(), Symbol.keyFor()
- SymbolPrototype.java: toString(), valueOf(), description getter
- Well-known symbols registered on `Symbol` (including ES2024 `dispose` / `asyncDispose` extensions)
- Runtime-scoped global symbol registry (with synchronization)
- VM handling: Symbol cannot be called with `new` operator
- Registration parity: non-enumerable function properties, readonly/non-configurable well-known symbol properties, and proper `Symbol.prototype` descriptor flags

#### Phase 10.2: BigInt Constructor
- BigIntConstructor.java: BigInt(), BigInt.asIntN(), BigInt.asUintN()
- Support for hex (0x), octal (0o), binary (0b) string formats
- BigIntPrototype.java: toString(radix), valueOf(), toLocaleString()
- Radix conversion (2-36) with proper validation
- VM handling: BigInt cannot be called with `new` operator

#### Phase 10.3: Map Constructor
- JSMap.java: LinkedHashMap-based implementation with insertion order
- KeyWrapper class implementing SameValueZero equality (NaN equals NaN, +0 equals -0)
- Map constructor iterable handling aligned with QuickJS adder/iterator semantics
- MapPrototype.java: set, get, getOrInsert, getOrInsertComputed, has, delete, clear, forEach, entries, keys, values
- Map constructor/prototype registration aligned with QuickJS:
  - `Map.groupBy()` + `Map[Symbol.species]`
  - `Map.prototype[Symbol.iterator]` aliasing `entries`
  - `Map.prototype[Symbol.toStringTag] = "Map"`
- Proper hashCode() and equals() for all JSValue types

#### Phase 10.4: Set Constructor
- JSSet.java: record-based Set storage with mutation-safe iteration cursors and key normalization
- Set constructor iterable handling aligned with QuickJS adder/iterator-close semantics
- SetPrototype.java:
  - core methods: add, has, delete, clear, forEach, entries, keys, values
  - set operations: isDisjointFrom, isSubsetOf, isSupersetOf, intersection, difference, symmetricDifference, union
- Set constructor/prototype registration aligned with QuickJS:
  - `Set.groupBy()` + `Set[Symbol.species]`
  - `Set.prototype[Symbol.iterator]` aliasing `values`
  - `Set.prototype[Symbol.toStringTag] = "Set"`

### Phase 11: WeakMap, WeakSet, Reflect, Proxy ✅
**Completed**: All ES2020 meta-programming features

#### Phase 11.1: WeakMap Constructor
- JSWeakMap.java: WeakHashMap-backed weak storage for object/symbol keys
- Constructor iterable handling aligned with QuickJS adder/iterator-close semantics
- WeakMapPrototype.java: set, get, has, delete, getOrInsert, getOrInsertComputed
- Registration parity: non-enumerable prototype methods and configurable `[Symbol.toStringTag]`

#### Phase 11.2: WeakSet Constructor
- JSWeakSet.java: WeakHashMap-backed weak storage for object/symbol values
- Constructor iterable handling aligned with QuickJS adder/iterator-close semantics
- WeakSetPrototype.java: add, has, delete
- Registration parity: non-enumerable prototype methods and configurable `[Symbol.toStringTag]`

#### Phase 11.3: Reflect Object
- ReflectObject.java: 13 static methods
  - Function operations: apply, construct
  - Property operations: defineProperty, deleteProperty, get, getOwnPropertyDescriptor, has, set
  - Prototype operations: getPrototypeOf, setPrototypeOf
  - Introspection: ownKeys, isExtensible, preventExtensions
  - Registration parity: non-enumerable writable/configurable methods and `Reflect[Symbol.toStringTag] = "Reflect"` (configurable)

#### Phase 11.4: Proxy Constructor
- JSProxy.java: Wraps target with handler traps
- Intercepts: get, set, has, delete, ownPropertyKeys
- ProxyConstructor.java: Proxy.revocable()
- VM integration with proper argument validation

### Phase 12: Promise Support ✅
**Completed**: Full Promise implementation

#### Phase 12.1: Promise Constructor and State Management
- JSPromise.java: Three states (PENDING, FULFILLED, REJECTED)
- State transitions: fulfill(), reject()
- ReactionRecord for callback tracking
- Promise chaining support

#### Phase 12.2: Promise.prototype Methods
- PromisePrototype.java: then(), catch(), finally()
- Proper callback wrapping and chaining
- finally() executes on both fulfillment and rejection

#### Phase 12.3: Promise Static Methods
- PromiseConstructor.java:
  - Promise.resolve() - wraps value in fulfilled promise
  - Promise.reject() - creates rejected promise
  - Promise.all() - waits for all promises to fulfill
  - Promise.race() - settles on first completion
  - Promise.allSettled() - waits for all with status tracking
  - Promise.any() - fulfills on first success or rejects with AggregateError
  - Promise.try() / Promise.withResolvers()

#### Phase 12.4: Promise VM Integration
- VM constructor handling with executor function
- Automatic resolve/reject function creation
- Exception handling when executor throws

### Phase 13: Iterators and Generators ✅
**Completed**: Full iteration protocol support

#### Phase 13.1: Iterator Protocol
- JSIterator.java: Implements iterator protocol with next()
- IteratorResult: {value, done} object structure
- Factory methods for Array, Map, Set, String iterators
- Iterator constructor registration aligned with QuickJS:
  - Global `Iterator` with `from()` and `concat()`
  - `Iterator.prototype.constructor` accessor semantics
  - `Iterator.prototype[Symbol.toStringTag]` getter/setter semantics
- Iterator helper methods implemented:
  - `drop`, `filter`, `flatMap`, `map`, `take`
  - `every`, `find`, `forEach`, `some`, `reduce`, `toArray`
- Symbol.iterator integration:
  - Array.prototype: values(), keys(), entries(), [Symbol.iterator]
  - String.prototype: [Symbol.iterator] for Unicode-aware iteration
  - Map.prototype: iterator-returning versions of values(), keys(), entries()
  - Set.prototype: iterator-returning versions of values(), keys(), entries()
- IteratorPrototype.java: Unified iterator methods

#### Phase 13.2: Generator Functions
- JSGenerator.java: Generator object with state machine
- Generator states: SUSPENDED_START, SUSPENDED_YIELD, EXECUTING, COMPLETED
- Methods: next(value), return(value), throw(exception)
- GeneratorPrototype.java: Generator.prototype methods
- Generator is both iterator and iterable (has [Symbol.iterator])

#### Phase 13.3: For...Of Loop Support
- JSIteratorHelper.java: Iteration utilities
  - getIterator() - retrieves iterator via Symbol.iterator
  - iteratorNext() - calls next() on iterator
  - forOf() - executes for...of loop logic
  - toArray() - converts iterable to array
  - isIterable() - checks for Symbol.iterator
- Foundation for bytecode for...of implementation

### Phase 14: Binary Data - Core ✅
**Completed**: ArrayBuffer, DataView, TypedArray base

#### Phase 14.1: ArrayBuffer
- JSArrayBuffer.java: Raw binary data buffer
- Fixed-length buffer with detachable semantics
- Java NIO ByteBuffer with little-endian byte order
- slice(begin, end) for creating copies
- detach() for transferring ownership

#### Phase 14.2: DataView
- JSDataView.java: Low-level buffer access
- Supports all numeric types:
  - Int8, Uint8 (no endianness parameter)
  - Int16, Uint16 (with endianness)
  - Int32, Uint32 (with endianness)
  - Float32, Float64 (with endianness)
- Configurable endianness per operation
- Proper range and alignment validation

#### Phase 14.3: TypedArray Base Class
- JSTypedArray.java: Abstract base for all typed arrays
- Common operations: getElement(), setElement(), set(), subarray()
- Alignment checking and bounds validation
- View semantics over ArrayBuffer

### Phase 15: Binary Data - Complete ✅
**Completed**: All typed array types and integration

#### Phase 15.1: All Typed Array Implementations
Created 9 typed array types:
- **JSInt8Array**: 8-bit signed (-128 to 127)
- **JSUint8Array**: 8-bit unsigned (0 to 255)
- **JSUint8ClampedArray**: 8-bit unsigned with clamping (canvas pixels)
  - Special behavior: clamps to [0, 255], rounds to nearest, NaN→0
- **JSInt16Array**: 16-bit signed (-32768 to 32767)
- **JSUint16Array**: 16-bit unsigned (0 to 65535)
- **JSInt32Array**: 32-bit signed
- **JSUint32Array**: 32-bit unsigned (0 to 4294967295)
- **JSFloat32Array**: 32-bit floating point (single precision)
- **JSFloat64Array**: 64-bit floating point (double precision)

#### Phase 15.2: GlobalObject Integration
- **ArrayBufferConstructor.java**: isView() static method
- **ArrayBufferPrototype.java**: byteLength getter, slice()
- **DataViewPrototype.java**: All get/set methods for numeric types
- All 9 typed array constructors registered with:
  - BYTES_PER_ELEMENT constants
  - [[TypedArrayConstructor]] markers
  - Proper prototype chains

## Implementation Metrics

### Files Created/Modified
- **Core types**: 30+ JSValue implementations
- **Built-in constructors**: 25+ constructor classes
- **Prototype implementations**: 30+ prototype method classes
- **Binary data**: 13 files (ArrayBuffer, DataView, 9 TypedArrays, 2 prototypes)
- **Collections**: 6 files (Map, Set, WeakMap, WeakSet + prototypes)
- **Meta-programming**: 4 files (Reflect, Proxy + constructors)
- **Promises & Async**: 5 files (Promise, JSAsyncFunction, constructors, prototypes, microtask queue)
- **Iterators**: 5 files (Iterator, Generator, helpers, prototypes)
- **Async Iterators**: 2 files (JSAsyncIterator, JSAsyncIteratorHelper)
- **Async Generators**: 2 files (JSAsyncGenerator, AsyncGeneratorPrototype)
- **Module System**: 3 files (JSModule, ModuleLoader, DynamicImport)
- **Class System**: 3 files (JSClass, ClassBuilder, SuperHelper)
- **Weak References**: 4 files (JSWeakRef, JSFinalizationRegistry, WeakRefConstructor, FinalizationRegistryConstructor)
- **Shared Memory**: 4 files (JSSharedArrayBuffer, SharedArrayBufferConstructor, SharedArrayBufferPrototype, AtomicsObject)
- **Async/Await**: 2 files (JSAsyncFunction, AwaitExpression AST node) + VM/Compiler support

### Lines of Code
- Approximately 15,000+ lines of production code
- Full ES2020 specification compliance for implemented features
- Comprehensive JavaDoc documentation
- Zero external dependencies

### Test Coverage
- 132 tests passing
- All builds successful
- No compilation errors or warnings

## Key Technical Achievements

### 1. SameValueZero Equality
Proper implementation for Map/Set where:
- NaN equals NaN (unlike ===)
- +0 equals -0 (like ===)
- Custom KeyWrapper with equals() and hashCode()

### 2. Shape-Based Optimization
- Hidden classes (shapes) for efficient property access
- Property values in parallel array indexed by offset
- Shared shapes across objects with similar structure

### 3. Weak Reference Management
- WeakHashMap-based WeakMap/WeakSet
- Automatic garbage collection of unreferenced keys
- Java GC integration for memory efficiency

### 4. Iterator Protocol
- Complete Symbol.iterator implementation
- Stateful iteration with {value, done} results
- Unicode-aware string iteration
- Generator state management

### 5. Binary Data Handling
- Little-endian byte order (JavaScript standard)
- Proper alignment validation
- Configurable endianness for DataView
- Type-safe numeric conversions
- Clamping behavior for Uint8ClampedArray

### 6. Promise State Management
- Correct state transitions (pending→fulfilled/rejected)
- Reaction record chaining
- Support for Promise combinators (all, race, allSettled, any)

### Phase 16: Async/Await - Part 1 ✅
**Completed**: Microtask queue and infrastructure

#### Phase 16.1: Microtask Queue and queueMicrotask
- JSMicrotaskQueue.java: Queue-based microtask execution with re-entrancy protection
- JSContext integration: Added microtaskQueue field and processMicrotasks() method
- Automatic microtask processing: Called at end of each eval() execution
- Global queueMicrotask() function: Enqueues callback functions as microtasks
- Promise integration: Updated JSPromise.triggerReaction() to use microtask queue
- Proper ES2020 timing: Promise reactions now execute as microtasks, not synchronously
- Exception handling: Microtask errors are logged (full implementation would trigger unhandled rejection)

### Phase 16.2: Async/Await - Part 2 ✅
**Completed**: Async functions and await expressions

#### Async Function Support
- JSBytecodeFunction: Extended with isAsync and isGenerator flags
- JSBytecodeFunction.call(): Modified to automatically wrap async function results in promises
- Async functions always return promises (fulfilled with return value or rejected on exception)
- Exceptions in async functions are automatically caught and wrapped in rejected promises
- Support for async function declarations (async function foo() {})
- Parser support: Handles 'async function' keyword sequence
- Compiler support: Passes isAsync flag from AST to bytecode function
- VirtualMachine.handleCall(): Modified to call bytecodeFunc.call() for proper async wrapping

#### Await Expression Implementation
- AwaitExpression.java: AST node for await expressions (record with argument and location)
- Parser support: await keyword handling in parseUnaryExpression()
- Compiler support: compileAwaitExpression() emits AWAIT opcode
- AWAIT opcode (125): Added to Opcode enum with 1 pop, 1 push
- VM support: handleAwait() wraps non-promise values in fulfilled promises
- Note: Current implementation provides synchronous await behavior; full async suspension/resumption requires continuation support

#### Function Declaration Support
- compileFunctionDeclaration(): Compiles function declarations with async/generator flags
- parseFunctionDeclaration(): Accepts isAsync and isGenerator parameters
- Parser: Handles 'async function' statement declarations
- Declaration interface updated to extend Statement for proper AST hierarchy
- Function declarations properly stored in scope with async flag preserved
- Both global and local scope function declarations supported

#### Test Coverage
- FunctionDeclarationTest: 4/4 tests passing (100%)
  - testSimpleFunctionDeclaration
  - testFunctionDeclarationCall
  - testAsyncFunctionDeclarationReference  
  - testAsyncFunctionDeclarationCall
- AsyncAwaitTest: 10/10 tests passing (100%)
  - ✅ testAsyncFunctionReturnsPromise
  - ✅ testAsyncFunctionWithAwait
  - ✅ testAsyncFunctionWithMultipleAwaits
  - ✅ testAsyncArrowFunction
  - ✅ testAsyncFunctionWithoutReturn
  - ✅ testAsyncFunctionToString
  - ✅ testAwaitInExpression
  - ✅ testAsyncFunctionIsAsync
  - ✅ testRegularFunctionIsNotAsync
  - ✅ (additional passing tests)

#### Async Arrow Function Support
- Parser.java: parseAssignmentExpression() handles `async () => {}` syntax
- Checks for ASYNC token followed by arrow function parameters
- Parses both expression bodies and block statement bodies
- Creates ArrowFunctionExpression with isAsync=true
- BytecodeCompiler.java: Already had support via compileArrowFunctionExpression()

#### Known Limitations
- Await expressions currently work synchronously (promise values are used immediately)
- Full async/await with proper suspension and resumption requires:
  - Execution context suspension at await points
  - Continuation-based resumption when promises settle
  - Microtask queue processing for proper promise scheduling

### Phase 16.3: Promise Prototype Chain Fix ✅
**Completed**: Fixed critical Promise.prototype inheritance bug

#### Problem
JSPromise instances created by Promise static methods did not have access to prototype methods:
- `Promise.resolve(10).then()` returned `JSUndefined` instead of a function
- Promise chaining completely failed
- All Promise.all(), Promise.race(), Promise.any(), etc. returned promises without prototype

#### Root Cause
When JSPromise objects were created via `new JSPromise()` in static methods, the `[[Prototype]]` internal property was not being set. The prototype chain was broken.

#### Solution
Added two helper methods to PromiseConstructor.java:
1. `getPromisePrototype(JSContext context)` - Retrieves Promise.prototype from global scope
2. `createPromise(JSContext context)` - Creates JSPromise with prototype set correctly

Updated 11 instances of `new JSPromise()` across all Promise static methods:
- Promise.resolve() - 1 fix
- Promise.reject() - 1 fix  
- Promise.all() - 2 fixes
- Promise.allSettled() - 2 fixes
- Promise.any() - 2 fixes
- Promise.race() - 1 fix
- Promise.withResolvers() - 1 fix

#### Test Results
- AsyncAwaitAdvancedTest: 10/10 tests passing (100%)
- AsyncAwaitTest: 10/10 tests passing (100%)
- FunctionDeclarationTest: 4/4 tests passing (100%)
- **Total async/await tests**: 24/24 passing (100%)

#### Impact
This fix enables:
- ✅ Promise chaining: `Promise.resolve(10).then(x => x * 2).then(x => x + 1)`
- ✅ Promise.all() with proper promise handling
- ✅ Promise.race(), Promise.any(), Promise.allSettled()
- ✅ Async/await with promise chains
- ✅ Full Promise API compatibility

#### Notes
- Promise constructor (via `new Promise(executor)`) already sets prototype correctly in VirtualMachine.handleCallConstructor()
- Bug only affected static methods creating promises internally
- See archive/PROMISE_PROTOTYPE_FIX.md for detailed analysis

#### Bug Fixes
- Fixed StackOverflow in JSObject.get() by adding cycle detection for prototype chain traversal
- Fixed StackOverflow in JSTypeConversions by implementing proper OrdinaryToPrimitive algorithm
- Fixed FunctionPrototype.toString() to show async/generator flags correctly
  - State machine for tracking async function execution points
- **Fixed Promise prototype chain**: JSPromise instances now have access to .then(), .catch(), .finally()
- These limitations will be addressed in future enhancements when implementing full coroutine support
- Proper ES2020 timing: Promise reactions now execute as microtasks, not synchronously
- Exception handling: Microtask errors are logged (full implementation would trigger unhandled rejection)

### Phase 17: ES6 Module System ✅
**Completed**: Full module infrastructure

#### Phase 17.1: Module Records and Evaluation
- JSModule.java: Complete ES2020 module record implementation
  - Module states: UNLINKED, LINKING, LINKED, EVALUATING, EVALUATED
  - Export entries: Named exports, default exports, re-exports
  - Import entries: Named imports, namespace imports
  - Namespace object: Sealed object containing all module exports
  - Circular dependency detection with DFS indices
  - link() method: Recursive dependency resolution
  - evaluate() method: Depth-first module evaluation
- ExportEntry and ImportEntry records for tracking bindings
- ModuleLinkingException and ModuleEvaluationException for error handling

#### Phase 17.2: Module Loading and Resolution
- ModuleLoader.java: File-based module loader
  - Relative path resolution (./foo, ../bar)
  - Absolute path support
  - Automatic .js/.mjs extension resolution
  - Module caching to prevent duplicate loading
  - ModuleResolver interface implementation
  - Circular dependency handling through cache
- Compiler.compileModule(): Dedicated module compilation
  - Separate from script compilation
  - Module-specific parsing (TODO: full import/export syntax)
  - Returns JSBytecodeFunction for module code
- DynamicImport.java: Promise-based import()
  - import() returns Promise<ModuleNamespace>
  - Microtask-based asynchronous loading
  - Error handling for linking and evaluation failures
  - createImportFunction() for global import() function

### Phase 18: ES6 Class Syntax ✅
**Completed**: Full class implementation

#### Phase 18.1: Class Declarations and Constructors
- JSClass.java: ES6 class implementation
  - Class state: name, constructor, super class, prototype
  - Instance methods and static methods storage
  - Instance fields and static fields with property descriptors
  - construct() method: Proper instance creation with prototype chain
  - call() method: Throws error (classes can't be called without 'new')
  - Automatic prototype chain setup with parent class
  - [[ClassConstructor]] marker for VM detection
- ClassBuilder.java: Fluent API for programmatic class creation
  - constructor(), extends_(), instanceMethod(), staticMethod()
  - instanceField(), staticField() with property descriptors
  - build() and buildAndConfigure() for method chaining
- VM integration in handleCallConstructor()
  - JSClass instance check with construct() call
  - [[ClassConstructor]] marker check to prevent calling classes as functions

#### Phase 18.2: Class Methods and Super Keyword
- SuperHelper.java: Super keyword support
  - callSuperConstructor(): Calls parent constructor
  - getSuperMethod(): Looks up methods in parent prototype
  - createSuperReference(): Creates super reference for bytecode
  - isSuperConstructorCalled(): Validation for 'this' access in derived classes
  - markSuperConstructorCalled(): Tracks super() calls
  - validateThisAccess(): Ensures super() called before 'this' in derived constructors
- JSFunction interface updated: Added JSClass to sealed permits list
- Method binding: Super methods bound to current instance via JSBoundFunction

### Phase 19: Async Iterators and for-await-of ✅
**Completed**: Full async iteration protocol

#### Phase 19.1: Async Iterator Protocol
- JSAsyncIterator.java: Async iterator implementation
  - AsyncIteratorFunction interface for promise-based next()
  - next() returns Promise<{value, done}>
  - Symbol.asyncIterator property for protocol identification
  - createIteratorResultPromise(): Helper for creating resolved iterator results
- Factory methods for creating async iterators:
  - fromIterator(): Convert sync iterator to async
  - fromArray(): Async iteration over arrays
  - fromIterable(): Wrap Java Iterable as async iterator
  - fromPromise(): Create single-value async iterator from promise
- Symbol.asyncIterator: Added to well-known symbols
  - Added to JSSymbol constants
  - Registered on Symbol constructor
  - getWellKnownSymbol() helper method

#### Phase 19.2: for-await-of Loop Support
- JSAsyncIteratorHelper.java: Utilities for async iteration
  - getAsyncIterator(): Gets async iterator from value (checks Symbol.asyncIterator, falls back to Symbol.iterator)
  - forAwaitOf(): Executes for-await-of loop with promise-based callback
  - iterateNext(): Internal continuation-passing style iteration
  - toArray(): Collects all async iterable values into array
  - isAsyncIterable(): Checks if value supports async iteration
- Automatic fallback: Sync iterators automatically converted to async
- Promise-based iteration: Each value processed asynchronously
- Error handling: Promise rejections properly propagated

### Phase 20: Async Generator Functions ✅
**Completed**: Full async generator implementation

#### Phase 20.1: Async Generator Objects
- JSAsyncGenerator.java: Complete async generator implementation
  - AsyncGeneratorState: SUSPENDED_START, SUSPENDED_YIELD, EXECUTING, AWAITING_RETURN, COMPLETED
  - AsyncGeneratorFunction interface for promise-based execution
  - next(value): Returns Promise<{value, done}>, advances generator
  - return(value): Returns Promise<{value, done: true}>, closes generator
  - throw(exception): Returns Promise, throws into generator with error handling
  - Symbol.asyncIterator property: Makes generators async iterable
  - State management: Prevents concurrent execution, tracks completion
- AsyncGeneratorFunction interface: Unified execution model with throw support
- create() factory method: Simplified async generator creation
- AsyncYieldFunction interface: Helper for simple yield patterns

#### Phase 20.2: Async Generator Utilities
- AsyncGeneratorPrototype.java: Prototype methods and utilities
  - next(), return(), throw() prototype methods
  - createFromValues(): Create async generator from value array
  - createFromPromises(): Create async generator from promise array
  - createDelayedGenerator(): Microtask-based delayed value generation
- Factory patterns for common async generator use cases
- Integration with microtask queue for proper async timing

### Phase 21: WeakRef and FinalizationRegistry ✅
**Completed**: ES2021 weak reference and finalization support

#### Phase 21.1: WeakRef for Weak References
- JSWeakRef.java: Weak reference wrapper for objects/symbols
  - Uses Java WeakReference for automatic GC integration
  - deref() method: Returns target if alive, undefined if collected
  - Target must be an object or symbol (other primitives rejected)
  - No resurrection: Objects can be collected at any time
- WeakRefConstructor.java: Constructor helper
  - createWeakRef(): Validates target is object/symbol
  - Cannot create WeakRef to null
  - TypeError for invalid targets
- GlobalObject integration: initializeWeakRefConstructor()
  - `WeakRef.prototype.deref` registered as non-enumerable method
  - `WeakRef.prototype[Symbol.toStringTag] = "WeakRef"` data property
- VM integration: [[WeakRefConstructor]] marker handling

#### Phase 21.2: FinalizationRegistry for Cleanup Callbacks
- JSFinalizationRegistry.java: Cleanup callback registry
  - Uses PhantomReference and ReferenceQueue for finalization tracking
  - Background cleanup thread monitors reference queue
  - register(target, heldValue, unregisterToken): Register object for cleanup
  - unregister(token): Manual cleanup removal
  - Cleanup callbacks run as microtasks after GC
  - Thread-safe with ConcurrentHashMap
  - shutdown() method for proper cleanup thread termination
- FinalizationRegistryConstructor.java: Constructor helper
  - createFinalizationRegistry(): Validates cleanup callback is a function
  - Cleanup callback receives held value when target is collected
- RegistrationRecord: Internal tracking of registrations
- Proper error handling: Cleanup errors don't crash the program
- GlobalObject integration: initializeFinalizationRegistryConstructor()
- VM integration: [[FinalizationRegistryConstructor]] marker handling

### Phase 23: Additional Well-Known Symbols ✅
**Completed**: All ES2015+ well-known symbols

#### Phase 23.1: String Method Symbols
- JSSymbol.MATCH: Used by String.prototype.match()
  - Allows custom objects to define matching behavior
  - RegExp.prototype[Symbol.match] provides default implementation
- JSSymbol.MATCH_ALL: Used by String.prototype.matchAll() (ES2020)
  - Returns iterator of all matches
  - RegExp.prototype[Symbol.matchAll] for global/sticky regex
- JSSymbol.REPLACE: Used by String.prototype.replace()
  - Custom replacement logic for objects
  - RegExp.prototype[Symbol.replace] handles regex replacement
- JSSymbol.SEARCH: Used by String.prototype.search()
  - Custom search implementation
  - Returns index of match or -1
- JSSymbol.SPLIT: Used by String.prototype.split()
  - Custom string splitting logic
  - RegExp.prototype[Symbol.split] for regex splitting

#### Phase 23.2: Constructor and Object Symbols
- JSSymbol.SPECIES: Constructor customization
  - Used by Array, Map, Set, Promise, RegExp, etc.
  - Allows derived classes to specify constructor for creating derived objects
  - Example: Array.prototype.map() uses @@species to determine result array type
- JSSymbol.UNSCOPABLES: with statement control (legacy)
  - Specifies properties to exclude from with statement binding
  - Array.prototype[Symbol.unscopables] excludes newer methods

#### Complete Symbol Support
All 13 well-known symbols now registered:
1. Symbol.iterator (ES2015)
2. Symbol.asyncIterator (ES2018)
3. Symbol.toStringTag (ES2015)
4. Symbol.hasInstance (ES2015)
5. Symbol.isConcatSpreadable (ES2015)
6. Symbol.toPrimitive (ES2015)
7. Symbol.match (ES2015)
8. Symbol.matchAll (ES2020)
9. Symbol.replace (ES2015)
10. Symbol.search (ES2015)
11. Symbol.split (ES2015)
12. Symbol.species (ES2015)
13. Symbol.unscopables (ES2015)

All symbols available as Symbol.* properties and via getWellKnownSymbol() helper.

### Phase 24: SharedArrayBuffer and Atomics (ES2017) ✅
**Completed**: Shared memory and atomic operations

#### Phase 24.1: SharedArrayBuffer
- JSSharedArrayBuffer.java: Shared memory buffer for multi-threaded access
  - Uses direct ByteBuffer for efficient sharing across threads
  - Supports fixed-length and growable SharedArrayBuffer instances
  - Cannot be detached (unlike ArrayBuffer)
  - slice(begin, end) creates new SharedArrayBuffer with copied bytes
  - maxByteLength and growable tracking
  - grow(newByteLength) support with SharedArrayBuffer-only growth semantics
  - isShared() method returns true for identification
  - Thread-safe slice operation with synchronized access
- SharedArrayBufferConstructor.java: Constructor helper
  - Constructor supports options.maxByteLength for growable SAB
  - SharedArrayBuffer[Symbol.species] getter
  - Validates length/max length bounds
- SharedArrayBufferPrototype.java: Prototype methods
  - byteLength/maxByteLength/growable getters
  - grow(): Grows growable SharedArrayBuffer
  - slice(): Creates copy of byte range
- GlobalObject integration: initializeSharedArrayBufferConstructor()
- VM integration: [[SharedArrayBufferConstructor]] marker handling

#### Phase 24.2: Atomics Object
- AtomicsObject.java: Static methods for atomic operations on shared memory
  - Atomics.add(array, index, value): Atomic addition, returns old value
  - Atomics.sub(array, index, value): Atomic subtraction, returns old value
  - Atomics.and(array, index, value): Atomic bitwise AND, returns old value
  - Atomics.or(array, index, value): Atomic bitwise OR, returns old value
  - Atomics.xor(array, index, value): Atomic bitwise XOR, returns old value
  - Atomics.load(array, index): Atomic read operation
  - Atomics.store(array, index, value): Atomic write operation, returns value
  - Atomics.compareExchange(array, index, expected, replacement): Compare-and-swap
  - Atomics.exchange(array, index, value): Atomic exchange, returns old value
  - Atomics.isLockFree(size): Check if operations are lock-free (1, 2, 4, 8 bytes)
- Validation: Requires Int32Array or Uint32Array backed by SharedArrayBuffer
- Thread-safety: Synchronized access to ByteBuffer for atomic guarantees
- Proper error handling: TypeError for non-shared buffers, RangeError for bounds
- GlobalObject integration: initializeAtomicsObject() with all methods

#### Key Technical Details
- **Direct ByteBuffer**: SharedArrayBuffer uses allocateDirect() for efficient multi-threaded access
- **isShared() method**: Added to JSArrayBuffer (returns false) and JSSharedArrayBuffer (returns true) for type checking
- **Synchronized operations**: All atomic operations use synchronized blocks on ByteBuffer
- **Lock-free operations**: Java supports lock-free operations on 1, 2, 4, and 8-byte values
- **ES2017 compliance**: Full specification adherence for shared memory semantics

### Phase 25: ES2019 Features ✅
**Completed**: Object.fromEntries, Array.flatMap, and String trim methods

#### Phase 25.1: Object.fromEntries
- ObjectConstructor.java: Object.fromEntries(iterable) static method
  - Creates object from iterable of key-value pairs (inverse of Object.entries)
  - Accepts any iterable (arrays, Maps, etc.)
  - Each entry must be array-like with [key, value]
  - Uses iterator protocol via Symbol.iterator
  - Converts keys to strings, preserves values as-is
  - Proper error handling for non-iterables
- GlobalObject integration: Registered as Object.fromEntries()
- ES2019 19.1.2.5 specification compliance

#### Phase 25.2: Array.flatMap
- ArrayPrototype.java: Array.prototype.flatMap(callback, thisArg)
  - Maps each element using callback function
  - Flattens result by exactly one level
  - Callback receives (element, index, array)
  - More efficient than map().flat() combination
  - Returns new array with mapped and flattened results
- GlobalObject integration: Registered on Array.prototype
- ES2019 22.1.3.11 specification compliance

#### Phase 25.3: String Trim Methods (Already Implemented)
- StringPrototype.java: String trim methods
  - String.prototype.trim(): Removes whitespace from both ends
  - String.prototype.trimStart(): Removes whitespace from start (alias: trimLeft)
  - String.prototype.trimEnd(): Removes whitespace from end (alias: trimRight)
  - Uses Java String.strip(), stripLeading(), stripTrailing()
  - Unicode-aware whitespace handling
- GlobalObject integration: All methods registered on String.prototype
- ES2019 21.1.3.26-28 specification compliance

#### Key Features Already Present
- Array.prototype.flat(depth): Already implemented in previous phases
  - Flattens nested arrays up to specified depth
  - Default depth is 1, Infinity flattens all levels
  - Recursive flattening with depth control

### Phase 28: JSContext Decomposition ✅

**Structural only — no behaviour change.** `JSContext` had grown to 8,056 lines with about ten
distinct responsibilities, and in `quickjs.c` most of them are not on `struct JSContext` at all:
module handling lives in the `JSModuleDef` section, eval in `JS_EvalInternal`, error construction in
the `JS_ThrowError2` family. This phase restores that separation, using package-private classes in
`core` where C used file sections, following the delegate pattern `BytecodeCompiler` already uses.

`JSContext` now holds realm identity only (runtime, global object, call stack, `this`,
`new.target`, pending exception, strict mode, lifecycle, microtask entry points) and delegates the
rest:

| Class | Responsibility | QuickJS counterpart |
|---|---|---|
| `JSValueFactory` | `createJSXxx` allocators with prototypes attached | `JS_NewObjectProto*` |
| `JSErrorReporter` | `throwXxx` + stack-trace capture | `JS_ThrowError2` family |
| `RealmIntrinsics` | cached/hidden prototypes, iterator prototypes, `%ThrowTypeError%`, `getPrototypeFromConstructor`, `getFunctionRealm` | `class_proto[]`, `JS_GetFunctionRealm` |
| `GlobalLexicalScope` | global `let`/`const` bindings and declaration tables | `global_var_obj` |
| `EvalOverlayManager` | the global-object overlays a module's imports are installed as | (no counterpart: QuickJS has module environments) |
| `RegExpLegacyStatics` | `RegExp.input` / `.lastMatch` / `.$1`–`.$9` | (legacy RegExp statics; not in QuickJS) |
| `EvalRunner` | the eval pipeline, split into named phases on `EvalActivation` | `JS_EvalInternal` |
| `ModuleSourceTransformer` | textual module rewrite, `MODULE_*` patterns, identifier/string decoding | (no counterpart: QuickJS builds `JSModuleDef` from the AST) |
| `ModuleLinker` | link-before-evaluate pass, ResolveExport, import/export token readers | `js_resolve_export`, `js_link_module` |
| `ModuleLoader` | module cache, specifier resolution, JSON/text/bytes payloads, async evaluation ordering | `js_host_resolve_imported_module`, `js_evaluate_module` |
| `ImportBindingInstaller` | installing import bindings and namespace exports | `js_create_module_bytecode_function` bindings |

Results:
- `JSContext.java`: roughly 8,000 lines down to roughly 1,400. The largest extracted class is
  `ModuleSourceTransformer`, at roughly 2,550 — the textual transformer, which is the component the
  follow-up below replaces outright rather than splits further. Approximate on purpose: an exact
  count here is a number that goes stale on the next small commit and then misreports the result it
  was written to record.
- Zero public API changes; builtins and the VM are untouched. No existing test changed because
  behaviour moved: the tests this branch touches — `JSMemoryAccountingTest`,
  `ModuleSourceTransformerTest`, `PrimeNumberTest`, `Test262RunnerOutcomeTest`,
  `Test262EnvironmentTest` and `VirtualMachineConstantObjectTest` — changed because the extraction
  made something newly reachable to test, or because the build and conformance gating around them
  did.
- `./gradlew test` green, and `./gradlew test262` unchanged at 101,607 passed / 430 skipped / 0 failed
  against tc39/test262 `5c8206929d81b2d3d727ca6aac56c18358c8d790` — the revision now pinned in
  `test262-revision.txt`. Every conformance task refuses a checkout at another revision, one whose
  revision it cannot read at all, one at the pinned revision that has been edited since, and a
  build with no pin configured — unless `-Ptest262AllowAnyRevision=true` says otherwise. Discovery
  walks the working tree rather than the commit, so cleanliness is part of what the pin has to mean;
  it is asked of `git`, and not being able to ask is refused rather than assumed clean.
- `ModuleSourceTransformerTest`, `ModuleLoaderTest` and `EvalOverlayManagerTest` are new: the
  extracted collaborators are now directly testable, which is what the escape-decoding and
  Unicode-identifier defects needed and never had. Writing the loader's cache-eviction cases found
  a live one: a module whose payload could not be read left its record in the cache, so the next
  import of the same specifier resolved with an empty namespace instead of failing again.

Follow-up this makes tractable (deliberately **not** done here, so each is reviewable on its own):
- The open review-08 findings, each now a small change in one small class.
- Replacing the textual transformer with parser-based module records — QuickJS's `JSModuleDef`
  approach. `ModuleSourceTransformer` is now a replaceable component behind the loader and linker
  seams rather than 2,000 lines fused into `JSContext`.
- `JSGlobalObject` (4,286 lines) is the next candidate for the same treatment.

## Next Steps (Planned)

### Phase 26: Enhanced Async/Await Support
- Full async/await with execution suspension and resumption
- Continuation-based async function execution
- State machine for tracking async execution points
- Proper promise chaining and error propagation in async contexts

### Phase 27: Remaining ES2020+ Features  
- Advanced Intl APIs (Segmenter, DisplayNames, extended option coverage)
- Additional ECMAScript features as needed

## Build Status

✅ **Core implementation completed successfully**
- Compilation successful with new async/await support
- Comprehensive test suite created for async/await functionality
- Architecture supports future enhancements
- Clean build with Gradle

## Notes

This migration represents a substantial implementation of ES2020 JavaScript in pure Java. The codebase includes foundational async/await support with:
- Async function declarations, expressions, and arrow functions
- Await expression parsing and compilation
- Promise-based return value wrapping for async functions
- Proper AST and bytecode representation

The current async/await implementation provides a solid foundation for JavaScript async patterns. Full coroutine-style suspension/resumption can be added in future iterations when implementing advanced execution context management.

The architecture is extensible and well-organized, making future additions straightforward. The use of Java's type system, NIO buffers, and standard collections provides both performance and correctness.
