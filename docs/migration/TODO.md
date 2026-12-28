# qjs4j TODO

This document tracks remaining features, known bugs, and planned enhancements for qjs4j.

**Last Updated**: 2026-12-28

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
- `Intl.ListFormat` has an `element` part for every element of a list, also for an empty one, as the specification has
  it. V8 loses the empty ones in `formatToParts`.
- `Intl.RelativeTimeFormat` has a name such as `yesterday` only for exactly that number, and rounds as
  `Intl.NumberFormat` does. V8 has the names for all numbers within 1% as well, and rounds halves to the even digit.
- `Intl.Locale.prototype.getTimeZones` has the current names of time zones, as `Intl.supportedValuesOf('timeZone')` and
  the specification have them, where V8 has older ones such as `Asia/Calcutta`. For the region `001`, V8 adds names that
  are no longer canonical, such as `SystemV/AST4`.
- `Intl.Locale.prototype.getTextInfo` has `undefined` as the direction of a language or script that CLDR has none for, as
  the specification has it, where V8 says `ltr`. It also knows that `Aran`, `Syre`, `Syrj` and `Syrn` are forms of
  scripts that are written from right to left.
- `Intl.Locale.prototype.getNumberingSystems` always has the numbering system of `Intl.NumberFormat`, as the
  specification has it. V8 says `latn` for a script that is unusual for the language, such as `fa-Latn`, and `arab` for
  `ar-Arab-EG`, and its `Intl.NumberFormat` does not agree.
- Withdrawn codes in locale identifiers are replaced with the data of CLDR, as the specification has it. V8 keeps `tw`
  and `bh`, and has `nsl` for `sgn-NO`, `jv` for `jaw`, `-u-va-posix` for the variant `posix` and nothing for the value
  `yes` of all keys.
- `Intl.DisplayNames` looks for the canonical form of a code: `us` is the United States, and `gregory` stays as it is in
  a locale without a name for it. V8 looks for the code as it is written, except for the code of a language. The names
  are complete, as in Node.js, where Chrome's copy of ICU has only the names of common languages and currencies.
  `Intl.supportedValuesOf('currency')` has all currencies with a name, as the specification has it.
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
- The symbol of the formatter that `Intl.NumberFormat.call(object)` leaves in an object belongs to the realm, as the
  specification has it. In V8, all realms share it.
- `resolvedOptions` of `Intl.PluralRules` has the fraction digits together with the significant ones when
  `roundingPriority` makes both matter. V8 leaves the fraction digits out, and it finds the category of a number of 2^63
  or more as if its integer part were zero.
- Dates of calendars such as `buddhist` before 1582 are in the Gregorian calendar, as in `Temporal`. V8 has them in the
  Julian calendar. The months of the Chinese and the Korean calendar begin on the day of the new moon as in `Temporal`,
  where the approximation of V8's `Intl.DateTimeFormat` is a day off now and then.
- `Intl.DateTimeFormat` has the eras of `Temporal` for years before the Hijra (`23 BH`) and before the Coptic era
  (`-34 AM`), where V8 has `-22 AH` and no era.
- `hour12` and `hourCycle` replace the `-u-hc-` of a locale completely, `hour12: true` is `h11` in Japanese, and formats of
  `Temporal` objects follow both options. V8 ignores them for `Temporal` objects, and `toLocaleTimeString` can have the
  hours of an earlier call.
- `Intl.DateTimeFormat` writes Hebrew numerals in Hebrew dates of the Hebrew calendar. The V8 of Chrome and Javet has no
  data for them and gives texts such as `57790927 12:00 AM`.
- The time zone data of the JDK decides when a time zone has summer time. For dates before 1970,
  `Date.prototype.toString` names the time that applied, where V8 names that of a similar year.
- The names of time zones are in Cyrillic letters in `sr-Cyrl-ME`, where V8 has Latin ones.
- `Intl.Locale.prototype.maximize` replaces `Zzzz` and `ZZ`. V8 misses that when the result is as long as the tag, as for
  `de-Zzzz-ZZ`.
- `resolvedOptions` of `Intl.DateTimeFormat` has the year of a Chinese or Korean date, and no fields for letters in the
  quoted texts of a pattern. V8 leaves the year out, and reports an `hour` for the `h` in such a text.
- `resolvedOptions` of `Intl.Collator` calls the usual collation of Chinese `default`, as the specification has it, where
  V8 says `pinyin` or `stroke`, and the `locale` has no `-u-co-` for a collation that comes from the options.
- `Intl.Collator` does not copy two errors that V8 makes after a common beginning of two texts: a number with digits of
  another script (`48٣`) counts as two numbers in most languages, and accents after ignored punctuation count. It also
  reads a mark that stands for two, U+0344, as both of them everywhere.
- `new ArrayBuffer(length, options)` converts the length before it reads the options, as the specification has it.
- `Atomics` rejects a `Float16Array`, and `Intl` rejects an invalid language tag wherever it is in a list. V8 looks at
  no more than it needs.
- `Array.prototype.sort` goes through all indices of an array-like, as the specification has it, however long that
  takes, and `toSorted` does so up to the greatest length of an array. V8 throws a `RangeError` for a length of 2^30
  or more.
- A `TypedArray` constructor reads the prototype of `new.target` before it looks at an iterable or an
  array-like, as the specification has it. V8 calls the iterator or reads the length first.
- The names of the variables in `with (o) { x = f() }` and `({ x } = y)` are looked up before the value is computed, a
  property key is converted once in `o[key]++`, and the base class is checked before the names of the members are
  computed, as the specification has it. V8 does all of these later or twice.
- `Atomics.isLockFree` answers `false` on a JDK without atomic access to byte arrays (JDK 25).
- The trigonometric functions, `Math.cbrt` and `Math.hypot` can differ from V8's results in the last digit, which the
  specification leaves open. `Math.pow` and `**` have the double nearest to the exact power, where V8 has what the C
  library of the platform returns.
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
