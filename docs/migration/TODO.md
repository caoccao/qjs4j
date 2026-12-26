# qjs4j TODO

This document tracks remaining features, known bugs, and planned enhancements for qjs4j.

**Last Updated**: 2026-10-10

## Not Yet Implemented

No pending medium-priority built-in object gaps are currently tracked.

---

## Opcode Migration Status

**Summary**: High, medium, and low-priority opcode migration is complete.

### High Priority Opcodes (Core Functionality)
- Completed on 2026-02-10.

### Medium Priority Opcodes (Enhanced Functionality)
- Completed on 2026-02-10.

### Low Priority Opcodes (Optimizations)
- Completed on 2026-02-10 (includes SHORT_OPCODES 179-244, `DEC_LOC`/`INC_LOC`/`ADD_LOC`, `NOP`, and `GET_ARRAY_EL3`).

**Reference**: [OPCODE_IMPLEMENTATION_STATUS.md](OPCODE_IMPLEMENTATION_STATUS.md)

---

## Test Coverage Gaps

### Tests Needing Implementation
From [TEST262_PLAN.md](TEST262_PLAN.md) (the Test262 runner itself is integrated: `test262*` Gradle
tasks, a pinned suite revision and time zone, and the CI `test262` job):
- Async iteration integration tests (for-await-of with various iterables)
- Break/continue in nested for-await-of loops
- Error handling in async iteration

From [ASYNC_AWAIT_ENHANCEMENTS.md](archive/ASYNC_AWAIT_ENHANCEMENTS.md):
- Destructuring patterns in for-of loops (`for (const {x, y} of items)`)
- Full promise awaiting in async loops

---

## Documentation TODOs

- [ ] Document JavaScript-Java value conversion patterns
- [ ] Add troubleshooting guide for common issues
- [ ] Create performance benchmarking guide

---

## Known Divergences from V8

Open after the 2026-10 code review; each was checked against V8 and is either deferred or a
deliberate limit.

- An async generator's `return()` at a `yield` can run its `finally` one microtask early.
- `Intl`: `ListFormat`, and with it `DurationFormat`, joins lists as in English, except in Spanish,
  German, Japanese, Chinese and French; component date patterns follow CLDR skeletons on JDK 19+
  and the date styles on JDK 17/18; the JDK's CLDR version, which dates use, differs from V8's ICU
  data.
- `Intl.NumberFormat` does not copy errors of V8: the pattern of a country's own currency for other
  currencies (`US$1,234.50` in `en-DE`), `5%` for 5 `percent-per-hour`, ranges with the digits
  of the locale in spite of `numberingSystem: 'latn'`, and a `TypeError` for a number with more than
  999,999 digits before or after the decimal point.
- Strings that are calendars or time zones of `Temporal` follow the grammar of the specification. V8
  accepts `T03:04Z` and rejects `0304+01:00`.
- `Array.prototype.sort` and `toSorted` go through all indices of an array-like, as the specification
  has it, however long that takes. V8 throws a `RangeError` for a length of 2^30 or more.
- A `TypedArray` constructor reads the prototype of `new.target` before it looks at an iterable or an
  array-like, as the specification has it. V8 calls the iterator or reads the length first.
- `Math` functions other than `sinh`, `cosh` and `tanh` can differ from V8's correctly rounded
  results in the last digit, which the specification leaves open.
- `Function.prototype.caller`/`arguments` keep the specification's `%ThrowTypeError%` accessors
  (test262 checks their identity), where V8 15 uses its own accessor functions.
- `console` string quoting/layout differs from V8's.
- V8 names what is not callable or iterable by the position in the source at which the script has failed. qjs4j follows
  its rules, with two exceptions. For a `yield*` inside a larger expression, V8 also prints the rest of that expression:
  `yield* (intermediate value).y is not iterable` for `(yield* x).y`. And where V8 leaves out a read of a variable
  because it has just read it, as in `[a] = (o, o)`, it finds a name that qjs4j does not.
- Many texts of errors for a receiver or an argument of the wrong type differ from V8's, such as `this is not a Date
  object.` for `Date.prototype.getDate.call({})`. The error types are the same.
- An `await using` disposer that throws without awaiting is called once, as DisposeResources
  specifies. When a null `await using` resource is still to be awaited and a `using` resource
  follows in disposal order, V8 15.9 calls the throwing disposer a second time and throws a
  `SuppressedError` of its error suppressing itself; its `AsyncDisposableStack` calls it once.

---

## Known Divergences from the Specification

- A `for…in` loop over an object that inherits from a proxy leaves out the keys behind the first proxy of the prototype
  chain, unless the object is a proxy itself. The specification includes them; V8 does the same as qjs4j.

---

## Implementation Recommendations

### Phase 4: Advanced Features
1. Advanced Intl APIs (Segmenter, DisplayNames, full option coverage)
- AsyncDisposableStack and explicit resource management are implemented (including `using` / `await using` scope disposal semantics).

### Phase 5: Optimizations
1. Performance profiling and optimization
2. Test262 conformance improvements

---

## References

- [FEATURES.md](FEATURES.md) - Complete feature implementation status
- [MIGRATION_STATUS.md](MIGRATION_STATUS.md) - Migration progress from QuickJS C
- [OPCODE_IMPLEMENTATION_STATUS.md](OPCODE_IMPLEMENTATION_STATUS.md) - Bytecode instruction coverage
- [TESTING_NOTES.md](archive/TESTING_NOTES.md) - Known test issues
- [TEST262_PLAN.md](TEST262_PLAN.md) - ECMAScript conformance test runner plan
- [ASYNC_AWAIT_ENHANCEMENTS.md](archive/ASYNC_AWAIT_ENHANCEMENTS.md) - Async/await implementation details
- [PRIVATE_FIELDS_IMPLEMENTATION.md](archive/PRIVATE_FIELDS_IMPLEMENTATION.md) - Class features status
- [ASYNC_DISPOSABLE_STACK_PLAN.md](archive/ASYNC_DISPOSABLE_STACK_PLAN.md) - Planned ES2024 feature
