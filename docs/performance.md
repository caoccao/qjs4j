# Performance

This document compares the execution speed of qjs4j with two reference engines on 79 common
JavaScript operations:

- **QuickJS**, the C engine that qjs4j ports to Java. Both are bytecode interpreters with no JIT
  compiler of their own.
- **V8** through [Javet](https://github.com/caoccao/Javet), the engine of Chrome and Node.js,
  which compiles hot code to machine code.

Every number below was measured on **1 December 2026** on the machine described in
[Test environment](#test-environment). Numbers from other machines, operating systems or versions
will differ. Run the same benchmark yourself as described in [Reproducing](#reproducing).

## Summary

| Comparison | Geometric mean of time ratios | Range | Left side faster in |
|---|--:|--:|--:|
| qjs4j ÷ QuickJS | **3.50×** | 0.24× – 10.8× | 10 of 79 |
| qjs4j ÷ V8 | **58.1×** | 1.07× – 1,712× | 0 of 79 |
| QuickJS ÷ V8 | **16.6×** | 0.97× – 821× | 1 of 79 |

A ratio is one engine's time divided by the other's, so 3.50× means qjs4j takes three and a half
times as long as QuickJS.

- **Simple operations** take qjs4j **5–11× as long as QuickJS**. These are arithmetic, variable
  and property access, function and method calls, and element access. A bare `for` loop
  iteration costs 104 ns against QuickJS's 14.6 ns. Every per-element benchmark includes one, so
  that cost is part of every small operation below.
- **Allocation-heavy operations are close to QuickJS.** Creating closures, objects, arrays and
  class instances takes 1.1–3.2× QuickJS's time, even with the loop overhead included.
- **qjs4j is faster than QuickJS in 10 operations whose work happens inside a built-in.** These
  are `JSON.parse` and `JSON.stringify` (0.53×), `Object.keys` (0.45×), string `indexOf` (0.61×),
  `split`/`join` (0.68×), throwing an `Error` (0.75×), `await` (0.24×) and `Promise.then` (0.73×).
  The remaining two are `Date` formatting and object spread, which are at par.
- **V8 is one to three orders of magnitude faster in tight loops**, because its optimizing
  compilers turn them into a few machine instructions. Where the work happens in V8's runtime
  rather than in compiled code, qjs4j is within 1.1–3.3× of V8. This applies to `Date`
  formatting, exceptions, string search, `delete` and `JSON.parse`.

## Test environment

| Item | Value |
|---|---|
| Date | 2026-12-01, 12:34–12:48 CET |
| Machine | MacBook Pro (Mac16,5), Apple M4 Max, 16 cores (12 performance, 4 efficiency), 64 GB memory |
| Operating system | macOS 27.2.1 (build 26B131), arm64 |
| Power | AC power, Low Power Mode off |
| System load | Interactive desktop with other applications running. The 1-minute load average was between 6 and 21; every benchmark runs on a single thread. |

| Engine | Version | Configuration |
|---|---|---|
| qjs4j | 0.2.0, commit `08cf55d3` | Default `JSRuntime` and `JSContext`. Amazon Corretto 17.0.16 (OpenJDK 64-Bit Server VM 17.0.16+8-LTS), `-Xmx2g -Xss8m`, default G1 garbage collector and tiered JIT compilation. |
| QuickJS | 2025-09-13 (git `f1139494`) | `qjs` built with the source tree's Makefile (clang, `-O2`, no LTO), run as a child process. |
| V8 | 15.8.62.52 | Javet 6.0.4, i18n build, default V8 flags: Ignition interpreter with the Sparkplug, Maglev and TurboFan compilers. Runs in the same JVM as qjs4j, never at the same time. |

The working tree was commit `08cf55d3` plus the benchmark harness and runner that this document
introduced. Neither touches the engine.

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
| Loop iteration | `for (let i = 0; i < n; i++)` | 14.6 ns | 104 ns | 0.27 ns | 7.09× | 384× |
| Integer arithmetic | `(s + (i * 31 ^ i >> 3)) \| 0` | 19.3 ns | 153 ns | 0.29 ns | 7.91× | 525× |
| Floating-point arithmetic | `x = x * 0.999 + i * 0.001` | 23.5 ns | 121 ns | 1.45 ns | 5.15× | 83.6× |
| Math functions | `Math.floor(Math.sqrt(i))` | 34.7 ns | 223 ns | 0.60 ns | 6.42× | 372× |
| BigInt arithmetic | `b = (b * 3n + 1n) % 1000003n` | 21.5 ns | 198 ns | 5.20 ns | 9.23× | 38.1× |
| Number to string | `String(i)` | 56.7 ns | 282 ns | 11.2 ns | 4.97× | 25.1× |
| String to number | `parseInt('12345', 10)` | 58.7 ns | 198 ns | 4.80 ns | 3.37× | 41.1× |
| Number formatting | `x.toFixed(2)` | 83.3 ns | 352 ns | 44.8 ns | 4.22× | 7.85× |

### Functions

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Global variable read and write | `g = (g + i) \| 0` | 15.3 ns | 166 ns | 6.75 ns | 10.8× | 24.6× |
| Closure variable read and write | `c = (c + i) \| 0` | 15.5 ns | 117 ns | 6.81 ns | 7.57× | 17.2× |
| Function call | `add(s, i)` | 23.8 ns | 217 ns | 4.85 ns | 9.12× | 44.7× |
| Method call | `calc.add(i)` | 30.9 ns | 270 ns | 4.85 ns | 8.71× | 55.6× |
| Closure creation | `holder[k] = () => i` | 170 ns | 194 ns | 5.12 ns | 1.14× | 37.8× |
| Recursive calls, fib(20) | `fib(20) — 21,891 calls` | 366.30 µs | 3.40 ms | 44.17 µs | 9.28× | 77.0× |
| Function.prototype.call | `add.call(null, s, i)` | 34.1 ns | 248 ns | 7.73 ns | 7.27× | 32.0× |
| Rest parameters | `count(i, i, i)` | 112 ns | 331 ns | 0.32 ns | 2.96× | 1,050× |
| Spread arguments | `add(...pair)` | 312 ns | 541 ns | 8.16 ns | 1.73× | 66.3× |

### Objects

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Object literal creation | `{ x: i, y: i }` | 117 ns | 172 ns | 3.06 ns | 1.47× | 56.2× |
| Property read | `o.x — one shape` | 19.8 ns | 157 ns | 0.49 ns | 7.91× | 321× |
| Property read, four shapes | `o.x — four shapes` | 19.6 ns | 157 ns | 0.75 ns | 8.01× | 209× |
| Property write | `o.y = i` | 16.4 ns | 115 ns | 0.56 ns | 7.01× | 205× |
| Computed property read | `o[key]` | 31.8 ns | 172 ns | 5.92 ns | 5.40× | 29.0× |
| Property addition | `o = {}; o.a = i; o.b = i; o.c = i` | 171 ns | 281 ns | 3.57 ns | 1.64× | 78.5× |
| Property deletion | `delete o.a` | 136 ns | 237 ns | 82.5 ns | 1.75× | 2.88× |
| in operator | `key in o` | 31.9 ns | 155 ns | 6.75 ns | 4.87× | 23.0× |
| Getter | `o.value — get value()` | 33.4 ns | 239 ns | 6.21 ns | 7.15× | 38.4× |
| Inherited method call | `o.m() — 3 prototypes up` | 32.8 ns | 278 ns | 0.63 ns | 8.46× | 443× |
| Object destructuring | `const { x, y } = o` | 35.7 ns | 257 ns | 0.54 ns | 7.21× | 477× |
| Object spread | `{ ...o } — 4 properties` | 303 ns | 290 ns | 8.11 ns | 0.96× | 35.8× |
| Object.keys | `Object.keys(o) — 8 properties` | 500 ns | 227 ns | 5.41 ns | 0.45× | 42.0× |
| Proxy get trap | `proxy.x` | 52.5 ns | 255 ns | 12.0 ns | 4.85× | 21.2× |

### Arrays

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Array literal creation | `[i, i + 1, i + 2]` | 104 ns | 300 ns | 4.51 ns | 2.89× | 66.6× |
| Indexed read | `a[i & 1023]` | 17.8 ns | 145 ns | 0.35 ns | 8.12× | 415× |
| Indexed write | `a[i & 1023] = i` | 14.1 ns | 101 ns | 0.38 ns | 7.14× | 267× |
| push and pop | `a.push(i); a.pop()` | 48.5 ns | 255 ns | 4.85 ns | 5.26× | 52.6× |
| Append to a growing array | `a.push(i) — up to 1,024 elements` | 30.6 ns | 173 ns | 1.72 ns | 5.66× | 101× |
| for...of | `for (const v of a) — 1,000 elements` | 16.37 µs | 123.74 µs | 339 ns | 7.56× | 365× |
| forEach | `a.forEach(f) — 1,000 elements` | 23.27 µs | 121.10 µs | 6.88 µs | 5.20× | 17.6× |
| map | `a.map(f) — 1,000 elements` | 30.89 µs | 128.79 µs | 1.50 µs | 4.17× | 85.9× |
| filter | `a.filter(f) — 1,000 elements` | 28.59 µs | 133.06 µs | 1.06 µs | 4.65× | 125× |
| reduce | `a.reduce(f, 0) — 1,000 elements` | 20.21 µs | 79.18 µs | 296 ns | 3.92× | 267× |
| sort | `a.slice().sort((x, y) => x - y) — 1,000 numbers` | 176.88 µs | 833.33 µs | 59.96 µs | 4.71× | 13.9× |
| indexOf | `a.indexOf(999) — 1,000 elements` | 1.88 µs | 3.84 µs | 84.9 ns | 2.04× | 45.2× |
| Spread copy | `[...a] — 1,000 elements` | 9.50 µs | 56.92 µs | 77.3 ns | 5.99× | 737× |
| Array destructuring | `[x, y] = [y, x]` | 223 ns | 466 ns | 0.27 ns | 2.09× | 1,712× |

### Strings

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Concatenation | `s += 'ab' — up to 2 KB` | 63.6 ns | 162 ns | 2.20 ns | 2.55× | 73.9× |
| Template literal | `` `id-${i}-${k}` `` | 151 ns | 454 ns | 9.09 ns | 3.00× | 50.0× |
| charCodeAt | `s.charCodeAt(i & 1023)` | 29.3 ns | 179 ns | 0.97 ns | 6.12× | 185× |
| slice | `s.slice(k, k + 16)` | 75.9 ns | 294 ns | 2.47 ns | 3.87× | 119× |
| indexOf | `s.indexOf(needle, k) — 1,000 characters` | 833 ns | 504 ns | 268 ns | 0.61× | 1.88× |
| split and join | `line.split(',').join(';') — 8 fields` | 897 ns | 606 ns | 72.7 ns | 0.68× | 8.34× |
| toUpperCase | `s.toUpperCase() — 16 characters` | 103 ns | 270 ns | 25.5 ns | 2.61× | 10.6× |
| replace, string pattern | `s.replace('o', '0')` | 139 ns | 319 ns | 20.0 ns | 2.29× | 15.9× |

### Regular expressions

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| test | `/^[a-z]+\d+$/.test(id)` | 162 ns | 446 ns | 10.8 ns | 2.76× | 41.2× |
| exec with captures | `/(\d{4})-(\d{2})-(\d{2})/.exec(date)` | 367 ns | 637 ns | 35.4 ns | 1.73× | 18.0× |
| Global replace | `s.replace(/a/g, 'A') — 100 characters` | 921 ns | 2.83 µs | 94.3 ns | 3.08× | 30.0× |

### Classes

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Instance creation | `new Point(i, i)` | 141 ns | 359 ns | 3.27 ns | 2.54× | 110× |
| Subclass instance creation | `new Point3(i, i, i) — calls super()` | 227 ns | 725 ns | 3.68 ns | 3.19× | 197× |
| Method call | `p.sum()` | 40.0 ns | 306 ns | 0.57 ns | 7.65× | 538× |
| Private field | `++this.#count` | 36.6 ns | 290 ns | 0.77 ns | 7.93× | 380× |
| instanceof | `o instanceof Point` | 30.6 ns | 161 ns | 1.51 ns | 5.25× | 106× |

### Collections

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Map set and get | `m.set(k, i); m.get(j) — integer keys` | 62.5 ns | 387 ns | 6.93 ns | 6.20× | 55.9× |
| Map get, string keys | `m.get(key)` | 38.4 ns | 202 ns | 3.64 ns | 5.27× | 55.5× |
| Set add and has | `set.add(k); set.has(j)` | 61.2 ns | 309 ns | 7.00 ns | 5.05× | 44.2× |
| Map iteration | `for (const [k, v] of m) — 1,000 entries` | 216.74 µs | 386.97 µs | 5.48 µs | 1.79× | 70.7× |

### Control flow

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Generator | `for (const v of gen()) — per value` | 28.5 ns | 273 ns | 8.32 ns | 9.59× | 32.8× |
| switch on strings | `switch (s) { case 'a': … }` | 51.5 ns | 252 ns | 1.09 ns | 4.90× | 231× |
| try/catch, no throw | `try { … } catch (e) { … }` | 16.2 ns | 125 ns | 0.27 ns | 7.68× | 463× |
| throw and catch an Error | `throw new Error('boom')` | 1.00 µs | 752 ns | 560 ns | 0.75× | 1.34× |

### JSON

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| JSON.stringify | `JSON.stringify(o) — 5 fields` | 1.39 µs | 740 ns | 75.9 ns | 0.53× | 9.74× |
| JSON.parse | `JSON.parse(s) — 70 characters` | 1.41 µs | 752 ns | 233 ns | 0.53× | 3.23× |

### Typed arrays

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Float64Array read and write | `f[k] = f[j] * 0.5 + i` | 36.6 ns | 196 ns | 0.55 ns | 5.36× | 355× |
| Uint8Array read and write | `u[k] = (u[j] + i) & 255` | 29.0 ns | 202 ns | 0.49 ns | 6.96× | 417× |

### Dates

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Date.now() | `Date.now()` | 23.3 ns | 135 ns | 23.9 ns | 5.79× | 5.64× |
| Date construction | `new Date(ms).getUTCDay()` | 138 ns | 213 ns | 42.5 ns | 1.54× | 5.00× |
| Date formatting | `new Date(ms).toISOString()` | 375 ns | 370 ns | 347 ns | 0.99× | 1.07× |

### Async

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| await a value | `await i` | 732 ns | 178 ns | 17.0 ns | 0.24× | 10.5× |
| Promise.then | `p = p.then(f) — per reaction` | 662 ns | 485 ns | 12.2 ns | 0.73× | 39.6× |

### Eval

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Indirect eval | `(0, eval)('1 + 2 * 3')` | 1.64 µs | 2.90 µs | 169 ns | 1.77× | 17.2× |

### Variation

How far the measurements of one operation lie apart, summarized over all 79 operations:

- **Within a run:** the spread of the five samples, (max − min) ÷ median.
- **Between runs:** the largest of the three per-run medians divided by the smallest, minus 1.

| Engine | Within a run, median | Between runs, median | Between runs, largest |
|---|--:|--:|---|
| QuickJS | 2.0% | 1.8% | 13.5% (Arrays / indexOf) |
| qjs4j | 2.0% | 2.3% | 26.6% (Control flow / throw and catch an Error) |
| V8 (Javet) | 3.0% | 2.3% | 19.6% (Functions / Method call) |

The typical operation is reproducible to within about 2%. Ratios between about 0.9× and 1.1×
should be read as parity, not as a win.

## Analysis

### qjs4j compared with QuickJS

**Instruction dispatch sets the floor.** qjs4j takes 104 ns per iteration of a loop that QuickJS
runs in 14.6 ns. Operations that compile to a few simple bytecode instructions inherit that ratio
and land between 5× and 11×. These include arithmetic, local, closure and global variables,
property reads and writes, calls, element access, `for...of` and generators. This is the largest
gap between the two engines. Because it is a per-instruction cost, lowering it would move most
rows of the tables at once.

**Allocation is cheap on the JVM.** Closure creation (1.14×), object literals (1.47×), property
addition (1.64×), `delete` (1.75×), array destructuring (2.09×) and instance creation (2.54×) are
much closer to QuickJS than the loop they run in. A JVM allocates by bumping a pointer in a
thread-local buffer and reclaims short-lived objects in a young-generation collection. QuickJS
calls `malloc` and frees each object by reference counting. Once the loop overhead is subtracted,
creating a closure costs qjs4j about 90 ns against QuickJS's 155 ns.

**Built-ins written in Java are compiled by HotSpot.** In the 10 operations where qjs4j is faster
than QuickJS, the work happens inside a built-in, not in interpreted bytecode:

| Operation | qjs4j ÷ QuickJS |
|---|--:|
| `await` | 0.24× |
| `Object.keys` | 0.45× |
| `JSON.parse`, `JSON.stringify` | 0.53× |
| string `indexOf` | 0.61× |
| `split`/`join` | 0.68× |
| `Promise.then` | 0.73× |
| throwing an `Error` | 0.75× |
| object spread, `Date` formatting | at par |

These built-ins are Java methods that HotSpot's C2 compiler optimizes like any other Java code,
so dispatch cost does not slow them.

### qjs4j and QuickJS compared with V8

V8 compiles hot functions to machine code, so its numbers measure something different from the
two interpreters.

**Sub-nanosecond rows** mean that V8's optimizing compiler reduced the loop body to a few
instructions. Examples are loops, arithmetic, property access, method calls, private fields,
`try`/`catch` without a throw, and typed arrays. In some rows it also removed an allocation entirely: a destructuring swap
costs 0.27 ns and a rest-parameter call 0.32 ns. Those rows show what V8 does with hot,
type-stable code. They are not the cost of the operation in cold code, which V8 runs in its
Ignition interpreter.

**Rows where V8's work happens in its runtime** are close to qjs4j:

| Operation | qjs4j ÷ V8 |
|---|--:|
| `Date` formatting | 1.07× |
| throwing an `Error` | 1.34× |
| string `indexOf` | 1.88× |
| `delete` | 2.88× |
| `JSON.parse` | 3.23× |

The same is true of `Date.now()`, where the clock dominates. QuickJS and V8 are at par on it.

### What this means for an embedder

On these measurements:
- A script spending its time in tight loops of arithmetic, property access and calls runs about
  5–10× slower in qjs4j than in QuickJS, and two to three orders of magnitude slower than in
  optimized V8.
- A script that mostly orchestrates built-ins, such as JSON processing, string handling,
  promises and object utilities, runs in qjs4j at QuickJS's speed or faster.
- In return for the gap, qjs4j runs on any JVM from JDK 17 on, with no native library, and keeps
  the JVM's memory safety. Its host interop is ordinary Java calls, not JNI.

## JDK version

qjs4j's columns above were measured on JDK 17, the project's baseline. The same benchmark on newer
long-term-support JDKs gave the following. Each is a single run compared with the three-run JDK 17
result:

| JDK | qjs4j time relative to JDK 17, geometric mean | Operations faster than on JDK 17 |
|---|--:|--:|
| Corretto 17.0.16 | 1.00 | — |
| Corretto 21.0.9 | 1.02 | 23 of 79 |
| Corretto 25.0.1 | 0.98 | 50 of 79 |

The overall differences are about the size of the run-to-run variation. On JDK 25 individual
operations move by up to 20% in either direction: `map` and `filter` are 14–18% faster, and
generators are 20% slower on both newer JDKs. Choose the JDK for other reasons. Measure it if a
specific workload matters.

## Reproducing

The runner is a Gradle task. It needs `../quickjs/qjs` for the QuickJS column and skips it, with a
message, when the binary is missing:

```bash
# Build QuickJS next to this repository (once)
make -C ../quickjs qjs

# The published configuration: three interleaved runs, about 14 minutes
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
