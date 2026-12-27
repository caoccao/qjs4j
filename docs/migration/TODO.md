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
- The strings of `Temporal` follow the grammar of the specification. V8 accepts `T03:04Z` as a time zone, `P1D1D`,
  the calendar `islamic` and annotations such as `[foo=a-]`, and rejects `0304+01:00` and `[foo=b]`. Its durations of
  more than 2^63 days or seconds turn negative.
- The fields of a `Temporal.Duration` are rounded to the nearest number, as the specification has it, where V8 keeps
  digits that a number does not have.
- `Intl.DurationFormat` formats all durations exactly, where V8 stops at 2^63 nanoseconds.
- Rounding a `Temporal.Duration` or a difference leaves a unit at zero if nothing remains for it, as the specification
  has it. V8 rounds such a unit up when there is a larger one: exactly one year becomes `P1Y1M` with `halfExpand`.
- An empty string as the `era` of a date is an error, as the specification has it. V8 ignores it.
- Without `new`, `Intl.NumberFormat` and `Intl.DateTimeFormat` never return the object they are called on, and
  `resolvedOptions` and `format` do not look for a formatter in it (the normative optional parts of ECMA-402).
- The names of eras in dates are English, except in the formats that the JDK has. Dates in other calendars than the
  Gregorian lack the era that V8 adds to the year (`9/24/1420 AH`), and the Hebrew and the Chinese one the order and the
  form of the year (`23 Tevet 5760`). V8 also counts years before 1582 of calendars such as `buddhist` in the Julian
  calendar.
- `Intl.Collator` and `localeCompare` sort punctuation in the order of the JDK: `-1` comes after `1`, and in V8 before it.
- `new ArrayBuffer(length, options)` converts the length before it reads the options, as the specification has it.
- `Atomics` rejects a `Float16Array`, and `Intl` rejects an invalid language tag wherever it is in a list. V8 looks at
  no more than it needs.
- `Array.prototype.sort` and `toSorted` go through all indices of an array-like, as the specification
  has it, however long that takes. V8 throws a `RangeError` for a length of 2^30 or more.
- A `TypedArray` constructor reads the prototype of `new.target` before it looks at an iterable or an
  array-like, as the specification has it. V8 calls the iterator or reads the length first.
- The names of the variables in `with (o) { x = f() }` and `({ x } = y)` are looked up before the value is computed, a
  property key is converted once in `o[key]++`, and the base class is checked before the names of the members are
  computed, as the specification has it. V8 does all of these later or twice.
- `Atomics.isLockFree` answers `false` on a JDK without atomic access to byte arrays (JDK 25).
- `Math` functions other than `sinh`, `cosh` and `tanh` can differ from V8's correctly rounded
  results in the last digit, which the specification leaves open.
- `Function.prototype.caller`/`arguments` keep the specification's `%ThrowTypeError%` accessors
  (test262 checks their identity), where V8 15 uses its own accessor functions.
- `console` string quoting/layout differs from V8's.
- Error texts are V8's where both engines report the same error. They can still differ for syntax errors, whose text
  depends on what the parser expected next. V8 replaces the error of a misplaced declaration after a label in a `try`
  block by `Missing catch or finally after try`.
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
