# Performance

This document compares the execution speed of qjs4j with two reference engines on 79 common
JavaScript operations:

- **QuickJS**, the C engine that qjs4j ports to Java. Both are bytecode interpreters with no JIT
  compiler of their own.
- **V8** through [Javet](https://github.com/caoccao/Javet), the engine of Chrome and Node.js,
  which compiles hot code to machine code.

Every number below was measured on **2 December 2026** on the machine described in
[Test environment](#test-environment). Numbers from other machines, operating systems or versions
will differ. Run the same benchmark yourself as described in [Reproducing](#reproducing).

## Summary

| Comparison | Geometric mean of time ratios | Range | Left side faster in |
|---|--:|--:|--:|
| qjs4j ÷ QuickJS | **3.45×** | 0.22× – 9.89× | 9 of 79 |
| qjs4j ÷ V8 | **57.6×** | 0.95× – 1,867× | 1 of 79 |
| QuickJS ÷ V8 | **16.7×** | 0.98× – 810× | 1 of 79 |

A ratio is one engine's time divided by the other's, so 3.45× means qjs4j takes about three and a
half times as long as QuickJS.

- **Simple operations** take qjs4j **4–9× as long as QuickJS**. These are arithmetic, variable
  and property access, function and method calls, and element access. A bare `for` loop
  iteration costs 98.0 ns against QuickJS's 14.4 ns. Every per-element benchmark includes one, so
  that cost is part of every small operation below.
- **Allocation-heavy operations are close to QuickJS.** Creating closures, objects, arrays and
  class instances takes 1.1–3.1× QuickJS's time, even with the loop overhead included.
- **qjs4j is faster than QuickJS in 9 operations**, and in all of them the work happens inside a
  built-in: `JSON.parse` and `JSON.stringify` (0.54×), `Object.keys` (0.50×), string `indexOf`
  (0.61×), `split`/`join` (0.78×), throwing an `Error` (0.66×), `await` (0.22×), `Promise.then`
  (0.70×) and `Date` formatting (0.88×).
- **V8 is one to three orders of magnitude faster in tight loops**, because its optimizing
  compilers turn them into a few machine instructions. Where the work happens in V8's runtime
  rather than in compiled code, qjs4j is within 0.95–3.2× of V8: faster at `Date` formatting,
  17% slower throwing an `Error`, and within 1.9–3.2× at string search, `delete` and `JSON.parse`.
- **qjs4j takes 3% less time than in the previous revision of this document**, which measured
  commit `08cf55d3`. The interpreter, call frames, object shapes and variable lookup were
  redesigned in between; [Interpreter redesign](#interpreter-redesign) shows the effect.

## Test environment

| Item | Value |
|---|---|
| Date | 2026-12-02 |
| Machine | MacBook Pro (Mac16,5), Apple M4 Max, 16 cores (12 performance, 4 efficiency), 64 GB memory |
| Operating system | macOS 27.2.1 (build 26B131), arm64 |
| Power | AC power, Low Power Mode off |
| System load | Interactive desktop with other applications running. The 1-minute load average was between 10 and 19; every benchmark runs on a single thread. |

| Engine | Version | Configuration |
|---|---|---|
| qjs4j | 0.2.0, commit `fd05fc47` with the interpreter redesign | Default `JSRuntime` and `JSContext`. Amazon Corretto 17.0.16 (OpenJDK 64-Bit Server VM 17.0.16+8-LTS), `-Xmx2g -Xss8m`, default G1 garbage collector and tiered JIT compilation. |
| QuickJS | 2025-09-13 (git `f1139494`) | `qjs` built with the source tree's Makefile (clang, `-O2`, no LTO), run as a child process. |
| V8 | 15.8.62.52 | Javet 6.0.4, i18n build, default V8 flags: Ignition interpreter with the Sparkplug, Maglev and TurboFan compilers. Runs in the same JVM as qjs4j, never at the same time. |

The working tree was commit `fd05fc47` with the [interpreter redesign](#interpreter-redesign)
applied: the change this revision of the document was measured for.

## Method

### Harness

A single script, [`common-operations.js`](../src/test/resources/performance/common-operations.js),
defines every benchmark and times it. All three engines run the same file:

- Each benchmark is a function `run(n)` that performs one operation `n` times in a loop and
  returns a checksum computed from the results.
- The script times itself with `Date.now()`, so all three engines use the same clock and no host
  call sits between two operations. qjs4j has no `performance.now()`. At 100 ms per sample, the
  1 ms resolution limits the error to about 1%.

### Procedure

For every engine:

1. **Pre-warm.** Every benchmark runs for 50 ms before any of them is measured.
2. **Verify.** Each benchmark runs once with `n = 64`. The runner compares the checksum from every
   engine and every run, and refuses to report if any differ. An engine that skipped work or
   computed a different result is caught this way.
3. **Calibrate.** `n` grows until one run takes at least 20 ms. It is then scaled so that a run
   takes about 100 ms.
4. **Warm up.** Runs repeat for 500 ms, then `n` is calibrated again. By then V8 has tiered up to
   optimized code and HotSpot has compiled qjs4j's interpreter.
5. **Measure.** Five timed runs follow; the run reports the median time per operation.

The whole procedure ran **three times**, interleaved (QuickJS, qjs4j, V8, then again), so a change
in machine load affects every engine alike. Each run started a new QuickJS process, a new qjs4j
`JSRuntime` and a new V8 runtime. The tables report the median of the three per-run medians.

### Keeping the comparison fair

- **Inputs change with the loop counter.** Most benchmarks index into a small array of fixtures
  with `i & 7` or `i & 1023`, so a JIT compiler cannot hoist the operation out of the loop as
  loop-invariant.
- **Results escape.** Results feed the checksum, and allocated objects are stored in a 16-slot
  array, so optimizations cannot remove the work. Where V8 still removes an allocation, for
  example in `[x, y] = [y, x]`, that is V8 legitimately optimizing that code. The time shown is
  what the code costs in V8, not what the operation costs in general.
- **Engines run alone.** QuickJS runs in its own process, and qjs4j and V8 run one after the
  other in a JVM that does nothing else.

### Reading the tables

- Times are per operation; lower is better.
- Rows whose code says "1,000 elements", "1,000 characters" or "1,000 entries" report time per
  call of the whole operation. `fib(20)` reports time per call of `fib(20)`.
- Every other row reports time per loop iteration, which includes the loop's own cost. That cost
  is shown in the **Loop iteration** row.
- **qjs4j ÷ QuickJS** and **qjs4j ÷ V8** divide qjs4j's time by the other engine's. Below 1.00×,
  qjs4j is faster.

## Results

### Numbers

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Loop iteration | `for (let i = 0; i < n; i++)` | 14.4 ns | 98.0 ns | 0.26 ns | 6.83× | 377× |
| Integer arithmetic | `(s + (i * 31 ^ i >> 3)) \| 0` | 18.9 ns | 136 ns | 0.30 ns | 7.19× | 448× |
| Floating-point arithmetic | `x = x * 0.999 + i * 0.001` | 22.7 ns | 102 ns | 1.33 ns | 4.49× | 77.0× |
| Math functions | `Math.floor(Math.sqrt(i))` | 34.1 ns | 189 ns | 0.57 ns | 5.56× | 334× |
| BigInt arithmetic | `b = (b * 3n + 1n) % 1000003n` | 20.8 ns | 206 ns | 4.87 ns | 9.89× | 42.3× |
| Number to string | `String(i)` | 55.5 ns | 270 ns | 11.0 ns | 4.85× | 24.4× |
| String to number | `parseInt('12345', 10)` | 57.5 ns | 200 ns | 4.53 ns | 3.48× | 44.1× |
| Number formatting | `x.toFixed(2)` | 82.5 ns | 344 ns | 42.8 ns | 4.17× | 8.05× |

### Functions

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Global variable read and write | `g = (g + i) \| 0` | 15.0 ns | 132 ns | 6.50 ns | 8.82× | 20.4× |
| Closure variable read and write | `c = (c + i) \| 0` | 15.1 ns | 110 ns | 6.53 ns | 7.26× | 16.9× |
| Function call | `add(s, i)` | 23.4 ns | 200 ns | 4.37 ns | 8.57× | 45.7× |
| Method call | `calc.add(i)` | 30.3 ns | 248 ns | 4.68 ns | 8.17× | 52.8× |
| Closure creation | `holder[k] = () => i` | 169 ns | 192 ns | 5.10 ns | 1.14× | 37.6× |
| Recursive calls, fib(20) | `fib(20) — 21,891 calls` | 365.94 µs | 3.16 ms | 44.86 µs | 8.63× | 70.4× |
| Function.prototype.call | `add.call(null, s, i)` | 33.7 ns | 243 ns | 7.58 ns | 7.19× | 32.0× |
| Rest parameters | `count(i, i, i)` | 107 ns | 278 ns | 0.30 ns | 2.59× | 935× |
| Spread arguments | `add(...pair)` | 306 ns | 561 ns | 7.84 ns | 1.83× | 71.6× |

### Objects

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Object literal creation | `{ x: i, y: i }` | 116 ns | 144 ns | 3.05 ns | 1.24× | 47.1× |
| Property read | `o.x — one shape` | 19.4 ns | 156 ns | 0.46 ns | 8.05× | 343× |
| Property read, four shapes | `o.x — four shapes` | 19.1 ns | 169 ns | 0.82 ns | 8.84× | 206× |
| Property write | `o.y = i` | 16.2 ns | 115 ns | 0.53 ns | 7.12× | 216× |
| Computed property read | `o[key]` | 31.5 ns | 174 ns | 5.75 ns | 5.53× | 30.3× |
| Property addition | `o = {}; o.a = i; o.b = i; o.c = i` | 166 ns | 217 ns | 3.56 ns | 1.30× | 60.8× |
| Property deletion | `delete o.a` | 134 ns | 215 ns | 79.2 ns | 1.61× | 2.71× |
| in operator | `key in o` | 31.2 ns | 164 ns | 6.55 ns | 5.24× | 25.0× |
| Getter | `o.value — get value()` | 32.5 ns | 253 ns | 5.98 ns | 7.77× | 42.2× |
| Inherited method call | `o.m() — 3 prototypes up` | 32.8 ns | 268 ns | 0.61 ns | 8.16× | 442× |
| Object destructuring | `const { x, y } = o` | 35.2 ns | 272 ns | 0.53 ns | 7.74× | 513× |
| Object spread | `{ ...o } — 4 properties` | 293 ns | 297 ns | 8.12 ns | 1.01× | 36.6× |
| Object.keys | `Object.keys(o) — 8 properties` | 483 ns | 243 ns | 5.16 ns | 0.50× | 47.1× |
| Proxy get trap | `proxy.x` | 52.0 ns | 270 ns | 12.1 ns | 5.19× | 22.2× |

### Arrays

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Array literal creation | `[i, i + 1, i + 2]` | 101 ns | 268 ns | 4.46 ns | 2.65× | 60.1× |
| Indexed read | `a[i & 1023]` | 17.6 ns | 142 ns | 0.35 ns | 8.07× | 410× |
| Indexed write | `a[i & 1023] = i` | 13.9 ns | 105 ns | 0.36 ns | 7.56× | 288× |
| push and pop | `a.push(i); a.pop()` | 47.5 ns | 237 ns | 4.42 ns | 5.00× | 53.8× |
| Append to a growing array | `a.push(i) — up to 1,024 elements` | 30.0 ns | 167 ns | 1.69 ns | 5.55× | 98.6× |
| for...of | `for (const v of a) — 1,000 elements` | 16.25 µs | 114.94 µs | 331 ns | 7.07× | 347× |
| forEach | `a.forEach(f) — 1,000 elements` | 23.13 µs | 120.05 µs | 6.48 µs | 5.19× | 18.5× |
| map | `a.map(f) — 1,000 elements` | 30.29 µs | 125.00 µs | 1.48 µs | 4.13× | 84.4× |
| filter | `a.filter(f) — 1,000 elements` | 28.46 µs | 129.49 µs | 1.04 µs | 4.55× | 125× |
| reduce | `a.reduce(f, 0) — 1,000 elements` | 20.00 µs | 79.15 µs | 285 ns | 3.96× | 278× |
| sort | `a.slice().sort((x, y) => x - y) — 1,000 numbers` | 175.13 µs | 723.40 µs | 58.65 µs | 4.13× | 12.3× |
| indexOf | `a.indexOf(999) — 1,000 elements` | 1.80 µs | 3.57 µs | 82.5 ns | 1.99× | 43.3× |
| Spread copy | `[...a] — 1,000 elements` | 9.40 µs | 58.17 µs | 74.7 ns | 6.19× | 779× |
| Array destructuring | `[x, y] = [y, x]` | 213 ns | 490 ns | 0.26 ns | 2.31× | 1,867× |

### Strings

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Concatenation | `s += 'ab' — up to 2 KB` | 60.6 ns | 156 ns | 2.17 ns | 2.57× | 72.0× |
| Template literal | `` `id-${i}-${k}` `` | 149 ns | 433 ns | 8.93 ns | 2.91× | 48.5× |
| charCodeAt | `s.charCodeAt(i & 1023)` | 29.1 ns | 183 ns | 0.94 ns | 6.29× | 194× |
| slice | `s.slice(k, k + 16)` | 74.7 ns | 299 ns | 2.42 ns | 4.00× | 123× |
| indexOf | `s.indexOf(needle, k) — 1,000 characters` | 783 ns | 475 ns | 258 ns | 0.61× | 1.85× |
| split and join | `line.split(',').join(';') — 8 fields` | 859 ns | 668 ns | 71.4 ns | 0.78× | 9.36× |
| toUpperCase | `s.toUpperCase() — 16 characters` | 101 ns | 270 ns | 25.0 ns | 2.67× | 10.8× |
| replace, string pattern | `s.replace('o', '0')` | 134 ns | 334 ns | 20.4 ns | 2.49× | 16.4× |

### Regular expressions

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| test | `/^[a-z]+\d+$/.test(id)` | 156 ns | 463 ns | 10.6 ns | 2.96× | 43.8× |
| exec with captures | `/(\d{4})-(\d{2})-(\d{2})/.exec(date)` | 348 ns | 672 ns | 34.8 ns | 1.93× | 19.3× |
| Global replace | `s.replace(/a/g, 'A') — 100 characters` | 916 ns | 2.64 µs | 92.5 ns | 2.88× | 28.5× |

### Classes

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Instance creation | `new Point(i, i)` | 139 ns | 306 ns | 3.37 ns | 2.20× | 90.9× |
| Subclass instance creation | `new Point3(i, i, i) — calls super()` | 220 ns | 686 ns | 3.64 ns | 3.11× | 188× |
| Method call | `p.sum()` | 39.5 ns | 285 ns | 0.55 ns | 7.21× | 521× |
| Private field | `++this.#count` | 37.0 ns | 262 ns | 0.71 ns | 7.10× | 370× |
| instanceof | `o instanceof Point` | 30.3 ns | 173 ns | 1.48 ns | 5.70× | 117× |

### Collections

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Map set and get | `m.set(k, i); m.get(j) — integer keys` | 61.8 ns | 366 ns | 6.68 ns | 5.92× | 54.8× |
| Map get, string keys | `m.get(key)` | 37.9 ns | 217 ns | 3.49 ns | 5.72× | 62.0× |
| Set add and has | `set.add(k); set.has(j)` | 60.6 ns | 322 ns | 6.98 ns | 5.31× | 46.1× |
| Map iteration | `for (const [k, v] of m) — 1,000 entries` | 210.08 µs | 399.19 µs | 5.25 µs | 1.90× | 76.0× |

### Control flow

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Generator | `for (const v of gen()) — per value` | 28.3 ns | 258 ns | 8.24 ns | 9.09× | 31.3× |
| switch on strings | `switch (s) { case 'a': … }` | 52.0 ns | 273 ns | 1.05 ns | 5.25× | 260× |
| try/catch, no throw | `try { … } catch (e) { … }` | 15.8 ns | 126 ns | 0.25 ns | 7.97× | 495× |
| throw and catch an Error | `throw new Error('boom')` | 983 ns | 648 ns | 555 ns | 0.66× | 1.17× |

### JSON

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| JSON.stringify | `JSON.stringify(o) — 5 fields` | 1.34 µs | 728 ns | 71.8 ns | 0.54× | 10.1× |
| JSON.parse | `JSON.parse(s) — 70 characters` | 1.38 µs | 750 ns | 231 ns | 0.54× | 3.24× |

### Typed arrays

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Float64Array read and write | `f[k] = f[j] * 0.5 + i` | 35.5 ns | 188 ns | 0.54 ns | 5.29× | 345× |
| Uint8Array read and write | `u[k] = (u[j] + i) & 255` | 28.2 ns | 191 ns | 0.47 ns | 6.79× | 403× |

### Dates

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Date.now() | `Date.now()` | 22.9 ns | 124 ns | 23.4 ns | 5.41× | 5.29× |
| Date construction | `new Date(ms).getUTCDay()` | 138 ns | 206 ns | 42.1 ns | 1.50× | 4.90× |
| Date formatting | `new Date(ms).toISOString()` | 367 ns | 322 ns | 337 ns | 0.88× | 0.95× |

### Async

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| await a value | `await i` | 721 ns | 156 ns | 15.9 ns | 0.22× | 9.82× |
| Promise.then | `p = p.then(f) — per reaction` | 643 ns | 450 ns | 12.5 ns | 0.70× | 36.0× |

### Eval

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Indirect eval | `(0, eval)('1 + 2 * 3')` | 1.58 µs | 2.90 µs | 165 ns | 1.84× | 17.6× |

### Variation

How far the measurements of one operation lie apart, summarized over all 79 operations:

- **Within a run:** the spread of the five samples, (max − min) ÷ median.
- **Between runs:** the largest of the three per-run medians divided by the smallest, minus 1.

| Engine | Within a run, median | Between runs, median | Between runs, largest |
|---|--:|--:|---|
| QuickJS | 2.0% | 2.0% | 12.7% (Objects / Inherited method call) |
| qjs4j | 2.0% | 1.6% | 17.1% (Arrays / map) |
| V8 (Javet) | 3.0% | 2.8% | 14.2% (Functions / Method call) |

The typical operation is reproducible to within 2–4%. Ratios between about 0.9× and 1.1× should
be read as parity, not as a win.

## Analysis

### qjs4j compared with QuickJS

**Instruction dispatch sets the floor.** qjs4j takes 98.0 ns per iteration of a loop that QuickJS
runs in 14.4 ns. Operations that compile to a few simple bytecode instructions inherit that ratio
and land between 4× and 9×. These include arithmetic, local, closure and global variables,
property reads and writes, calls, element access, `for...of` and generators. This is the largest
gap between the two engines. qjs4j's compiler emits 17 instructions for one iteration of that
loop, so each costs qjs4j about 6 ns. Three costs make up most of it: the indirect jump of the
interpreter's `switch`, a newly allocated `JSNumber` for every number outside a small cache, and
the G1 collector's write barrier on every store into the operand stack. Because it is a
per-instruction cost, lowering it would move most rows of the tables at once.

**Allocation is cheap on the JVM.** Closure creation (1.14×), object literals (1.24×), property
addition (1.30×), `delete` (1.61×), instance creation (2.20×) and array destructuring (2.31×) are
much closer to QuickJS than the loop they run in. A JVM allocates by bumping a pointer in a
thread-local buffer and reclaims short-lived objects in a young-generation collection. QuickJS
calls `malloc` and frees each object by reference counting. Once the loop overhead is subtracted,
creating a closure costs qjs4j about 94 ns against QuickJS's 155 ns. Objects built the same way
also share their shape, as in QuickJS, so an object literal or a class instance takes shapes its
realm has already made rather than building its own.

**Built-ins written in Java are compiled by HotSpot.** In all 9 operations where qjs4j is faster
than QuickJS, the work happens inside a built-in, not in interpreted bytecode:

| Operation | qjs4j ÷ QuickJS |
|---|--:|
| `await` | 0.22× |
| `Object.keys` | 0.50× |
| `JSON.parse`, `JSON.stringify` | 0.54× |
| string `indexOf` | 0.61× |
| throwing an `Error` | 0.66× |
| `Promise.then` | 0.70× |
| `split`/`join` | 0.78× |
| `Date` formatting | 0.88× |

These built-ins are Java methods that HotSpot's C2 compiler optimizes like any other Java code,
so dispatch cost does not slow them.

### qjs4j and QuickJS compared with V8

V8 compiles hot functions to machine code, so its numbers measure something different from the
two interpreters.

**Sub-nanosecond rows** mean that V8's optimizing compiler reduced the loop body to a few
instructions. Examples are loops, arithmetic, property access, method calls, private fields,
`try`/`catch` without a throw, and typed arrays. In some rows it also removed an allocation
entirely: a destructuring swap costs 0.26 ns and a rest-parameter call 0.30 ns. Those rows show
what V8 does with hot, type-stable code. They are not the cost of the operation in cold code,
which V8 runs in its Ignition interpreter.

**Rows where V8's work happens in its runtime** are close to qjs4j, and one favours it:

| Operation | qjs4j ÷ V8 |
|---|--:|
| `Date` formatting | 0.95× |
| throwing an `Error` | 1.17× |
| string `indexOf` | 1.85× |
| `delete` | 2.71× |
| `JSON.parse` | 3.24× |

The same is true of `Date.now()`, where the clock dominates. QuickJS and V8 are at par on it.

### What this means for an embedder

On these measurements:
- A script spending its time in tight loops of arithmetic, property access and calls runs about
  4–9× slower in qjs4j than in QuickJS, and two to three orders of magnitude slower than in
  optimized V8.
- A script that mostly orchestrates built-ins, such as JSON processing, string handling,
  promises and object utilities, runs in qjs4j at QuickJS's speed or faster.
- In return for the gap, qjs4j runs on any JVM from JDK 17 on, with no native library, and keeps
  the JVM's memory safety. Its host interop is ordinary Java calls, not JNI.

## Interpreter redesign

The previous revision of this document measured commit `08cf55d3`. Since then the interpreter
has been redesigned:

- **Switch dispatch.** The interpreter switches on each instruction byte and runs the opcodes most
  code executes inline, keeping the program counter, the operand stack depth and the operand stack
  in local variables. Before, every instruction was a call through a handler object.
- **One frame per call.** A call allocates one frame object rather than a frame and an execution
  context, and a call from one bytecode function to another goes straight to the VM. A call needs
  877 bytes of Java stack instead of 1,469, measured as the recursion depth an 8 MiB thread
  reaches, so a thread recurses about 1.6 times as deep.
- **Shared shapes.** Objects built the same way share one shape, as in QuickJS.
- **Inline caches.** Named property reads, assignments and object literal definitions, and global
  variable reads and writes, are cached per name a function uses; global `let`, `const` and
  `class` bindings are slots. Only the context that first records into a cache records into it.

The effect was measured apart from the three-engine run above: qjs4j alone, the build of
`fd05fc47` against the redesign, six runs of each, alternating which build ran first, on the same
machine and JDK 17.
Each category's figure is the geometric mean of its operations' time ratios:

| Category | Time relative to before |
|---|--:|
| Numbers | 0.91 |
| Functions | 0.95 |
| Objects | 0.97 |
| Arrays | 0.97 |
| Strings | 1.02 |
| Regular expressions | 1.01 |
| Classes | 0.96 |
| Collections | 1.03 |
| Control flow | 0.97 |
| JSON | 1.00 |
| Typed arrays | 0.94 |
| Dates | 0.94 |
| Async | 0.92 |
| Eval | 1.05 |
| **All 79 operations** | **0.97** |

The redesign is faster in 47 of the 79 operations. The largest gains are property addition
(0.72), rest parameters (0.81), `Math` functions (0.81), loop iteration (0.81), floating-point
arithmetic (0.82) and object literals (0.82). Twelve operations are more than 5% slower, and none
more than 10%: `switch` on strings, `split`/`join`, `Map` gets with string keys and spread
arguments the most. The three-engine runs point the same way, but the machine moved too: between
the two revisions of this document, qjs4j's column moved by 0.964 while QuickJS's and V8's moved by
0.980 and 0.972.

## JDK version

qjs4j's columns above were measured on JDK 17, the project's baseline. The same benchmark on newer
long-term-support JDKs gave the following. Each is a single run compared with the three-run JDK 17
result:

| JDK | qjs4j time relative to JDK 17, geometric mean | Operations faster than on JDK 17 |
|---|--:|--:|
| Corretto 17.0.16 | 1.00 | — |
| Corretto 21.0.9 | 0.92 | 71 of 79 |
| Corretto 25.0.1 | 1.00 | 42 of 79 |

JDK 21 was faster almost across the board, with `switch` on strings, indexed writes and string
`replace` about 20% faster. JDK 25 matched JDK 17 overall but moved individual operations both
ways: `filter`, `map` and `reduce` were 16–20% faster, while a property read over four shapes took
1.78 times as long, property writes 1.34 times, and global variables, `JSON.stringify` and `Date`
formatting about 1.14 times. A single run of a whole suite can land in a slower or faster JIT
compilation of the interpreter loop, so treat these as indications, not rankings. Measure the JDK
if a specific workload matters.

## Reproducing

The runner is a Gradle task. It needs `../quickjs/qjs` for the QuickJS column and skips it, with a
message, when the binary is missing:

```bash
# Build QuickJS next to this repository (once)
make -C ../quickjs qjs

# The published configuration: three interleaved runs
./gradlew commonOperationsBenchmark --args="--runs=3"

# One run of one category, on JDK 25, qjs4j and V8 only
./gradlew -PtestJavaVersion=25 commonOperationsBenchmark --args="--engines=qjs4j,v8 --filter=Arrays"
```

The task writes its report, laid out like the tables above with the environment filled in, to
`build/reports/performance/common-operations.md` and prints it. It fails if the engines compute
different checksums. Options are passed with `--args`:

| Option | Default | Meaning |
|---|---|---|
| `--engines=` | `quickjs,qjs4j,v8` | Engines to run, in this order |
| `--runs=` | `1` | Interleaved runs per engine; each operation reports the median of the run medians |
| `--quickjs=` | `../quickjs/qjs` | The QuickJS binary |
| `--output=` | `build/reports/performance/common-operations.md` | Where the report goes |
| `--filter=` | none | Only benchmarks whose category or name contains this text |
| `--prewarm-ms=` | `50` | Pre-warm time per benchmark |
| `--warmup-ms=` | `500` | Warm-up time per benchmark |
| `--sample-ms=` | `100` | Target duration of one timed run |
| `--samples=` | `5` | Timed runs per benchmark |

The harness also runs on its own, with the same options:

```bash
../quickjs/qjs src/test/resources/performance/common-operations.js
node src/test/resources/performance/common-operations.js --filter=JSON
```

The JVM settings come from the task: the test JDK (`-PtestJavaVersion`, 17 by default),
`-Xmx2g -Xss8m`, and no coverage agent. To compare with this document, run on a quiet machine on
AC power. Check the variation table in the report before you read differences under about 10%.

## Limitations

- **These are microbenchmarks.** Each isolates one operation in a hot loop. A real application
  mixes them and also pays for parsing and compiling, memory use and garbage-collection pauses.
  None of those is measured here, except `eval` compiling a small expression.
- **Only steady state is measured.** Every number is taken after warm-up. A freshly started JVM
  runs qjs4j's interpreter in HotSpot's own bytecode interpreter until the JIT compiles it, and
  V8 starts every function in Ignition. Short-lived scripts see neither engine at the speeds
  above.
- **One machine.** The results come from one ARM64 Mac. Other processors, operating systems,
  JDKs and compiler flags for QuickJS will shift the numbers, and can shift some ratios.
- **The V8 column is V8 alone.** No host call happens inside a timed loop, so the cost of
  crossing between Java and V8 through Javet is not included. That cost matters for scripts that
  call into Java often.
