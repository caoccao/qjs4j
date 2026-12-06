# Performance

This document compares the execution speed of qjs4j with two reference engines on 84 common
JavaScript operations:

- **QuickJS**, the C engine that qjs4j ports to Java. Both are bytecode interpreters with no JIT
  compiler of their own.
- **V8** through [Javet](https://github.com/caoccao/Javet), the engine of Chrome and Node.js,
  which compiles hot code to machine code.

The three-engine comparison was measured on **2 December 2026** on the machine described in
[Test environment](#test-environment). The same machine ran the [warm-up and memory comparison](#warm-up-jit-behaviour-and-memory)
on 3 December and the [interpreter dispatch comparison](#interpreter-dispatch-on-hotspot) on 5 December.
Run the same benchmark yourself as described in [Reproducing](#reproducing).

## Summary

| Comparison | Geometric mean of time ratios | Range | Left side faster in |
|---|--:|--:|--:|
| qjs4j ÷ QuickJS | **2.90×** | 0.19× – 8.86× | 14 of 84 |
| qjs4j ÷ V8 | **46.5×** | 0.87× – 1,648× | 1 of 84 |
| QuickJS ÷ V8 | **16.0×** | 0.98× – 824× | 1 of 84 |

A ratio is one engine's time divided by the other's, so 2.90× means qjs4j takes about three times
as long as QuickJS.

- **Simple operations** take qjs4j **4–9× as long as QuickJS**. These are arithmetic, variable
  and property access, function and method calls, and element access. A bare `for` loop
  iteration costs 78.3 ns against QuickJS's 14.7 ns. Every per-element benchmark includes one, so
  that cost is part of every small operation below.
- **Allocation-heavy operations are close to QuickJS.** Creating closures, objects, arrays and
  class instances takes 1.0–2.9× QuickJS's time, even with the loop overhead included.
- **qjs4j is faster than QuickJS in 14 operations**, and in all of them the work happens in Java
  rather than in a sequence of interpreted instructions: inside a built-in such as `JSON.parse`,
  `Object.keys` or the `Set` constructor, or inside a single instruction such as a spread.
  The largest margins are `await` (0.19×), `Object.keys` (0.45×), spreading a string into
  characters (0.48×), and `JSON.parse` and `JSON.stringify` (0.53×).
- **V8 is one to three orders of magnitude faster in tight loops**, because its optimizing
  compilers turn them into a few machine instructions. Where the work happens in V8's runtime
  rather than in compiled code, qjs4j is within 0.87–3.3× of V8: faster at `Date` formatting,
  10% slower throwing an `Error`, and within 1.8–3.3× at string search, `Object.fromEntries`,
  `delete` and `JSON.parse`.
- **Spread and the built-ins that consume an iterable got faster in this revision.** Copying a
  1,000-element array with `[...a]` takes a quarter of its previous time, 1.37× QuickJS's where it
  was 6.19×; building a `Set` from an array or spreading one takes about a third.
  [Iteration in built-ins](#iteration-in-built-ins) shows the change and its effect.
- **`using` declarations got faster as well**, now that they work through the engine rather than
  a `DisposableStack` that a script can replace. A block with one `using` resource takes 0.89 of
  its previous time, and a `using` in an async function 0.69; `await using` takes about the same.
  QuickJS has no `using`, so these are not among the 84 operations;
  [`using` declarations](#using-declarations) shows the change and its effect.
- **qjs4j starts faster and runs faster after the fixes of code review 04.** On JDK 21 and 25 the
  first round of five common workloads takes 0.56 and 0.53 of its previous time, and a million
  method calls in a fresh JVM about a quarter; the 84 operations take 0.85, 0.88 and 0.82 of their
  previous time on JDK 17, 21 and 25, and a live context keeps 356 KB instead of 649 KB.
  `sort` with a comparator, now V8's TimSort, is the one operation that reads slower on one JDK.
  [Warm-up, JIT behaviour and memory](#warm-up-jit-behaviour-and-memory) shows the change and its
  effect.

## Test environment

| Item | Value |
|---|---|
| Date | 2026-12-02 |
| Machine | MacBook Pro (Mac16,5), Apple M4 Max, 16 cores (12 performance, 4 efficiency), 64 GB memory |
| Operating system | macOS 27.2.1 (build 26B131), arm64 |
| Power | AC power, Low Power Mode off |
| System load | Interactive desktop with other applications running. The 1-minute load average was between 9 and 30; every benchmark runs on a single thread. |

| Engine | Version | Configuration |
|---|---|---|
| qjs4j | 0.2.0, commit `34a08eff` | Default `JSRuntime` and `JSContext`. Amazon Corretto 17.0.16 (OpenJDK 64-Bit Server VM 17.0.16+8-LTS), `-Xmx2g -Xss8m`, default G1 garbage collector and tiered JIT compilation. |
| QuickJS | 2025-09-13 (git `f1139494`) | `qjs` built with the source tree's Makefile (clang, `-O2`, no LTO), run as a child process. |
| V8 | 15.8.62.52 | Javet 6.0.4, i18n build, default V8 flags: Ignition interpreter with the Sparkplug, Maglev and TurboFan compilers. Runs in the same JVM as qjs4j, never at the same time. |

The tables were measured on the code of commit `34a08eff`, which made the
[iteration change](#iteration-in-built-ins). The [`using` declarations](#using-declarations)
section measures a change on top of it, which compiles one of the 84 operations differently,
`throw and catch an Error`.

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
| Loop iteration | `for (let i = 0; i < n; i++)` | 14.7 ns | 78.3 ns | 0.27 ns | 5.33× | 290× |
| Integer arithmetic | `(s + (i * 31 ^ i >> 3)) \| 0` | 19.4 ns | 121 ns | 0.28 ns | 6.26× | 428× |
| Floating-point arithmetic | `x = x * 0.999 + i * 0.001` | 23.5 ns | 89.3 ns | 1.45 ns | 3.80× | 61.6× |
| Math functions | `Math.floor(Math.sqrt(i))` | 35.1 ns | 164 ns | 0.61 ns | 4.66× | 270× |
| BigInt arithmetic | `b = (b * 3n + 1n) % 1000003n` | 21.4 ns | 190 ns | 5.20 ns | 8.86× | 36.6× |
| Number to string | `String(i)` | 56.1 ns | 275 ns | 11.3 ns | 4.90× | 24.4× |
| String to number | `parseInt('12345', 10)` | 60.0 ns | 196 ns | 4.83 ns | 3.26× | 40.5× |
| Number formatting | `x.toFixed(2)` | 84.1 ns | 325 ns | 45.0 ns | 3.86× | 7.23× |

### Functions

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Global variable read and write | `g = (g + i) \| 0` | 15.8 ns | 113 ns | 6.82 ns | 7.18× | 16.6× |
| Closure variable read and write | `c = (c + i) \| 0` | 15.6 ns | 110 ns | 6.82 ns | 7.06× | 16.2× |
| Function call | `add(s, i)` | 23.9 ns | 198 ns | 4.67 ns | 8.29× | 42.4× |
| Method call | `calc.add(i)` | 30.9 ns | 243 ns | 4.67 ns | 7.84× | 51.9× |
| Closure creation | `holder[k] = () => i` | 173 ns | 176 ns | 5.20 ns | 1.01× | 33.8× |
| Recursive calls, fib(20) | `fib(20) — 21,891 calls` | 371.32 µs | 3.23 ms | 46.57 µs | 8.71× | 69.4× |
| Function.prototype.call | `add.call(null, s, i)` | 34.4 ns | 238 ns | 7.84 ns | 6.92× | 30.4× |
| Rest parameters | `count(i, i, i)` | 110 ns | 262 ns | 0.32 ns | 2.38× | 818× |
| Spread arguments | `add(...pair)` | 309 ns | 446 ns | 8.18 ns | 1.44× | 54.5× |

### Objects

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Object literal creation | `{ x: i, y: i }` | 119 ns | 127 ns | 3.10 ns | 1.07× | 41.1× |
| Property read | `o.x — one shape` | 19.7 ns | 155 ns | 0.49 ns | 7.83× | 316× |
| Property read, four shapes | `o.x — four shapes` | 19.6 ns | 164 ns | 0.84 ns | 8.37× | 195× |
| Property write | `o.y = i` | 16.5 ns | 115 ns | 0.56 ns | 6.97× | 206× |
| Computed property read | `o[key]` | 32.2 ns | 173 ns | 5.81 ns | 5.38× | 29.8× |
| Property addition | `o = {}; o.a = i; o.b = i; o.c = i` | 173 ns | 187 ns | 3.57 ns | 1.08× | 52.5× |
| Property deletion | `delete o.a` | 139 ns | 194 ns | 82.4 ns | 1.40× | 2.35× |
| in operator | `key in o` | 32.7 ns | 161 ns | 6.75 ns | 4.92× | 23.8× |
| Getter | `o.value — get value()` | 33.7 ns | 245 ns | 6.12 ns | 7.26× | 40.0× |
| Inherited method call | `o.m() — 3 prototypes up` | 33.1 ns | 255 ns | 0.64 ns | 7.70× | 400× |
| Object destructuring | `const { x, y } = o` | 36.2 ns | 268 ns | 0.54 ns | 7.38× | 495× |
| Object spread | `{ ...o } — 4 properties` | 309 ns | 285 ns | 8.42 ns | 0.92× | 33.8× |
| Object.keys | `Object.keys(o) — 8 properties` | 495 ns | 223 ns | 5.57 ns | 0.45× | 40.0× |
| Object.fromEntries | `Object.fromEntries(entries) — 8 entries` | 727 ns | 600 ns | 277 ns | 0.83× | 2.16× |
| Proxy get trap | `proxy.x` | 52.5 ns | 267 ns | 12.1 ns | 5.08× | 22.0× |

### Arrays

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Array literal creation | `[i, i + 1, i + 2]` | 104 ns | 233 ns | 4.55 ns | 2.24× | 51.3× |
| Indexed read | `a[i & 1023]` | 18.3 ns | 142 ns | 0.35 ns | 7.76× | 402× |
| Indexed write | `a[i & 1023] = i` | 14.4 ns | 107 ns | 0.37 ns | 7.42× | 287× |
| push and pop | `a.push(i); a.pop()` | 49.3 ns | 230 ns | 4.80 ns | 4.65× | 47.8× |
| Append to a growing array | `a.push(i) — up to 1,024 elements` | 31.2 ns | 145 ns | 1.72 ns | 4.64× | 84.3× |
| for...of | `for (const v of a) — 1,000 elements` | 16.58 µs | 103.97 µs | 342 ns | 6.27× | 304× |
| forEach | `a.forEach(f) — 1,000 elements` | 23.12 µs | 109.48 µs | 6.88 µs | 4.74× | 15.9× |
| map | `a.map(f) — 1,000 elements` | 31.25 µs | 128.70 µs | 1.49 µs | 4.12× | 86.5× |
| filter | `a.filter(f) — 1,000 elements` | 29.09 µs | 126.26 µs | 1.07 µs | 4.34× | 118× |
| reduce | `a.reduce(f, 0) — 1,000 elements` | 20.42 µs | 78.36 µs | 302 ns | 3.84× | 259× |
| sort | `a.slice().sort((x, y) => x - y) — 1,000 numbers` | 177.62 µs | 750.00 µs | 58.79 µs | 4.22× | 12.8× |
| indexOf | `a.indexOf(999) — 1,000 elements` | 1.98 µs | 3.60 µs | 85.0 ns | 1.82× | 42.4× |
| Spread copy | `[...a] — 1,000 elements` | 9.69 µs | 13.26 µs | 77.3 ns | 1.37× | 172× |
| Array destructuring | `[x, y] = [y, x]` | 221 ns | 441 ns | 0.27 ns | 2.00× | 1,648× |

### Strings

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Concatenation | `s += 'ab' — up to 2 KB` | 64.0 ns | 134 ns | 2.18 ns | 2.10× | 61.6× |
| Template literal | `` `id-${i}-${k}` `` | 153 ns | 438 ns | 8.97 ns | 2.85× | 48.8× |
| charCodeAt | `s.charCodeAt(i & 1023)` | 30.3 ns | 177 ns | 0.98 ns | 5.84× | 180× |
| slice | `s.slice(k, k + 16)` | 77.5 ns | 287 ns | 2.46 ns | 3.71× | 117× |
| indexOf | `s.indexOf(needle, k) — 1,000 characters` | 858 ns | 500 ns | 272 ns | 0.58× | 1.84× |
| split and join | `line.split(',').join(';') — 8 fields` | 900 ns | 688 ns | 73.5 ns | 0.76× | 9.36× |
| toUpperCase | `s.toUpperCase() — 16 characters` | 107 ns | 257 ns | 25.8 ns | 2.40× | 9.99× |
| replace, string pattern | `s.replace('o', '0')` | 139 ns | 322 ns | 20.4 ns | 2.32× | 15.8× |
| Spread into characters | `[...s] — 16 characters` | 1.12 µs | 539 ns | 35.7 ns | 0.48× | 15.1× |

### Regular expressions

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| test | `/^[a-z]+\d+$/.test(id)` | 159 ns | 464 ns | 10.8 ns | 2.91× | 42.9× |
| exec with captures | `/(\d{4})-(\d{2})-(\d{2})/.exec(date)` | 373 ns | 682 ns | 35.5 ns | 1.83× | 19.2× |
| Global replace | `s.replace(/a/g, 'A') — 100 characters` | 933 ns | 2.80 µs | 93.4 ns | 3.01× | 30.0× |

### Classes

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Instance creation | `new Point(i, i)` | 146 ns | 296 ns | 3.24 ns | 2.02× | 91.3× |
| Subclass instance creation | `new Point3(i, i, i) — calls super()` | 234 ns | 670 ns | 3.68 ns | 2.87× | 182× |
| Method call | `p.sum()` | 40.8 ns | 273 ns | 0.59 ns | 6.70× | 467× |
| Private field | `++this.#count` | 36.7 ns | 233 ns | 0.77 ns | 6.33× | 301× |
| instanceof | `o instanceof Point` | 31.5 ns | 169 ns | 1.54 ns | 5.35× | 110× |

### Collections

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Map set and get | `m.set(k, i); m.get(j) — integer keys` | 63.1 ns | 350 ns | 6.79 ns | 5.54× | 51.5× |
| Map get, string keys | `m.get(key)` | 39.1 ns | 210 ns | 3.57 ns | 5.38× | 58.9× |
| Set add and has | `set.add(k); set.has(j)` | 62.4 ns | 306 ns | 7.18 ns | 4.90× | 42.6× |
| Map iteration | `for (const [k, v] of m) — 1,000 entries` | 218.61 µs | 357.14 µs | 5.43 µs | 1.63× | 65.7× |
| Set from an array | `new Set(a) — 1,000 elements` | 55.01 µs | 38.74 µs | 9.18 µs | 0.70× | 4.22× |
| Spread a Set | `[...set] — 1,000 values` | 14.49 µs | 12.24 µs | 767 ns | 0.84× | 16.0× |
| Map.groupBy | `Map.groupBy(a, f) — 1,000 elements` | 43.73 µs | 123.74 µs | 11.61 µs | 2.83× | 10.7× |

### Control flow

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Generator | `for (const v of gen()) — per value` | 28.7 ns | 245 ns | 8.25 ns | 8.51× | 29.6× |
| switch on strings | `switch (s) { case 'a': … }` | 52.5 ns | 262 ns | 1.07 ns | 5.00× | 245× |
| try/catch, no throw | `try { … } catch (e) { … }` | 16.4 ns | 107 ns | 0.27 ns | 6.53× | 393× |
| throw and catch an Error | `throw new Error('boom')` | 1.03 µs | 621 ns | 566 ns | 0.60× | 1.10× |

### JSON

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| JSON.stringify | `JSON.stringify(o) — 5 fields` | 1.39 µs | 743 ns | 72.8 ns | 0.53× | 10.2× |
| JSON.parse | `JSON.parse(s) — 70 characters` | 1.43 µs | 765 ns | 234 ns | 0.53× | 3.28× |

### Typed arrays

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Float64Array read and write | `f[k] = f[j] * 0.5 + i` | 36.8 ns | 173 ns | 0.55 ns | 4.71× | 314× |
| Uint8Array read and write | `u[k] = (u[j] + i) & 255` | 29.0 ns | 173 ns | 0.49 ns | 5.97× | 351× |

### Dates

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Date.now() | `Date.now()` | 23.5 ns | 109 ns | 24.0 ns | 4.63× | 4.54× |
| Date construction | `new Date(ms).getUTCDay()` | 139 ns | 191 ns | 42.9 ns | 1.38× | 4.46× |
| Date formatting | `new Date(ms).toISOString()` | 379 ns | 300 ns | 344 ns | 0.79× | 0.87× |

### Async

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| await a value | `await i` | 760 ns | 142 ns | 16.7 ns | 0.19× | 8.46× |
| Promise.then | `p = p.then(f) — per reaction` | 658 ns | 441 ns | 12.5 ns | 0.67× | 35.4× |

### Eval

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Indirect eval | `(0, eval)('1 + 2 * 3')` | 1.61 µs | 2.97 µs | 168 ns | 1.85× | 17.6× |

### Variation

How far the measurements of one operation lie apart, summarized over all 84 operations:

- **Within a run:** the spread of the five samples, (max − min) ÷ median.
- **Between runs:** the largest of the three per-run medians divided by the smallest, minus 1.

| Engine | Within a run, median | Between runs, median | Between runs, largest |
|---|--:|--:|---|
| QuickJS | 2.9% | 2.7% | 9.2% (Strings / Concatenation) |
| qjs4j | 2.0% | 2.0% | 27.6% (Numbers / Number to string) |
| V8 (Javet) | 3.1% | 2.7% | 17.7% (Strings / charCodeAt) |

The typical operation is reproducible to within 2–3%. Ratios between about 0.9× and 1.1× should
be read as parity, not as a win.

## Analysis

### qjs4j compared with QuickJS

**Instruction dispatch sets the floor.** qjs4j takes 78.3 ns per iteration of a loop that QuickJS
runs in 14.7 ns. Operations that compile to a few simple bytecode instructions inherit that ratio
and land between 4× and 9×. These include arithmetic, local, closure and global variables,
property reads and writes, calls, element access, `for...of` and generators. This is the largest
gap between the two engines. qjs4j's compiler emits 17 instructions for one iteration of that
loop, so each costs qjs4j about 5 ns. Three costs make up most of it: the indirect jump of the
interpreter's `switch`, a newly allocated `JSNumber` for every number outside a small cache, and
the G1 collector's write barrier on every store into the operand stack. Because it is a
per-instruction cost, lowering it would move most rows of the tables at once.

**Allocation is cheap on the JVM.** Closure creation (1.01×), object literals (1.07×), property
addition (1.08×), `delete` (1.40×), array destructuring (2.00×) and instance creation (2.02×) are
much closer to QuickJS than the loop they run in. A JVM allocates by bumping a pointer in a
thread-local buffer and reclaims short-lived objects in a young-generation collection. QuickJS
calls `malloc` and frees each object by reference counting. Once the loop overhead is subtracted,
creating a closure costs qjs4j about 98 ns against QuickJS's 158 ns. Objects built the same way
also share their shape, as in QuickJS, so an object literal or a class instance takes shapes its
realm has already made rather than building its own.

**Work done in Java is compiled by HotSpot.** In all 14 operations where qjs4j is faster than
QuickJS, the work happens in Java, not in interpreted bytecode:

| Operation | qjs4j ÷ QuickJS |
|---|--:|
| `await` | 0.19× |
| `Object.keys` | 0.45× |
| spreading a string into characters | 0.48× |
| `JSON.parse`, `JSON.stringify` | 0.53× |
| string `indexOf` | 0.58× |
| throwing an `Error` | 0.60× |
| `Promise.then` | 0.67× |
| `new Set(array)` | 0.70× |
| `split`/`join` | 0.76× |
| `Date` formatting | 0.79× |
| `Object.fromEntries` | 0.83× |
| spreading a `Set` | 0.84× |
| object spread | 0.92× |

Most are built-ins: Java methods that HotSpot's C2 compiler optimizes like any other Java code,
so dispatch cost does not slow them. The three spreads are one instruction each that runs its
whole loop in Java: `{ ...o }` copies properties, and `[...s]` and `[...set]` step the engine's
string and `Set` iterators. Spreading an array is not among them, at 1.37×: when an array's
iterator is the intrinsic one, QuickJS copies its elements in one loop, where qjs4j still steps
the iterator once per element.

### qjs4j and QuickJS compared with V8

V8 compiles hot functions to machine code, so its numbers measure something different from the
two interpreters.

**Sub-nanosecond rows** mean that V8's optimizing compiler reduced the loop body to a few
instructions. Examples are loops, arithmetic, property access, method calls, private fields,
`try`/`catch` without a throw, and typed arrays. In some rows it also removed an allocation
entirely: a destructuring swap costs 0.27 ns and a rest-parameter call 0.32 ns. Those rows show
what V8 does with hot, type-stable code. They are not the cost of the operation in cold code,
which V8 runs in its Ignition interpreter.

**Rows where V8's work happens in its runtime** are close to qjs4j, and one favours it:

| Operation | qjs4j ÷ V8 |
|---|--:|
| `Date` formatting | 0.87× |
| throwing an `Error` | 1.10× |
| string `indexOf` | 1.84× |
| `Object.fromEntries` | 2.16× |
| `delete` | 2.35× |
| `JSON.parse` | 3.28× |

The same is true of `Date.now()`, where the clock dominates. QuickJS and V8 are at par on it.

### What this means for an embedder

On these measurements:
- A script spending its time in tight loops of arithmetic, property access and calls runs about
  4–9× slower in qjs4j than in QuickJS, and two to three orders of magnitude slower than in
  optimized V8.
- A script that mostly orchestrates built-ins, such as JSON processing, string handling,
  promises, object utilities and building collections, runs in qjs4j at QuickJS's speed or
  faster.
- In return for the gap, qjs4j runs on any JVM from JDK 17 on, with no native library, and keeps
  the JVM's memory safety. Its host interop is ordinary Java calls, not JNI.

## Iteration in built-ins

The previous revision of this document measured the interpreter redesign, since committed as
`0bed83d8`. This revision measures commit `34a08eff`, which changed how spread and the built-ins
iterate, on top of `1f048d10`, which consolidated compiler paths, literal parsing and runtime
built-ins:

- **One iterator record.** Spread, `Array.from`, `Map.groupBy`, `Object.groupBy`,
  `Object.fromEntries`, `Math.sumPrecise`, the `Promise` combinators, `TypedArray.from`, the typed
  array constructors, `AggregateError`, and the `Map`, `Set`, `WeakMap` and `WeakSet`
  constructors open an iterable the same way. They read its `Symbol.iterator` method once, a
  string's from `String.prototype`, then the iterator's `next` once, and call that `next` for
  every step. Before, spread and most of these built-ins iterated a string without reading its
  method and stepped an engine iterator without reading its `next`, so replacing either had no
  effect, and spread and six of the built-ins read `next` again on every step.
- **Intrinsic steps run in Java.** When that `next` is the intrinsic one of an Array, Map, Set or
  String iterator, a step runs the iterator directly, without the `{ value, done }` object a call
  would build and the two property reads that unpack it. A generator whose `next` is the intrinsic
  one is resumed directly.
- **Dense arrays.** The array iterator reads an array's length and a plain element straight from
  its dense storage, and spread appends straight to the dense storage of the array it builds.

The effect was measured apart from the three-engine run above: qjs4j alone, the build of
`1f048d10` against the change, six runs of each, alternating which build ran first, on the same
machine and JDK 17. These are the operations whose code the change touched; `for...of`, the
destructuring swap and the `[k, v]` of each `Map` entry run the array iterator:

| Operation | Before | After | Time relative to before |
|---|--:|--:|--:|
| Spread copy, `[...a]` — 1,000 elements | 62.19 µs | 14.30 µs | 0.23 |
| Set from an array, `new Set(a)` — 1,000 elements | 123.99 µs | 39.35 µs | 0.32 |
| Spread a Set, `[...set]` — 1,000 values | 42.73 µs | 13.81 µs | 0.32 |
| Spread into characters, `[...s]` — 16 characters | 1.16 µs | 574 ns | 0.49 |
| `Object.fromEntries(entries)` — 8 entries | 1.01 µs | 603 ns | 0.59 |
| `Map.groupBy(a, f)` — 1,000 elements | 174.11 µs | 129.83 µs | 0.75 |
| Spread arguments, `add(...pair)` | 572 ns | 454 ns | 0.79 |
| `for (const v of a)` — 1,000 elements | 110.17 µs | 103.97 µs | 0.94 |
| Map iteration, `for (const [k, v] of m)` — 1,000 entries | 367.58 µs | 347.73 µs | 0.95 |
| Array destructuring, `[x, y] = [y, x]` | 452 ns | 448 ns | 0.99 |

The compiler did not change, so every benchmark runs the same bytecode before and after. The other
74 operations run no code the change touched. Their ratios lie between 0.89 and 1.13 in both
directions, with a geometric mean of 1.02 over the medians and 0.99 over the fastest runs: the
variation of this machine under load. The four that read more than 10% slower, `Date.now()`,
`Float64Array` access, `try`/`catch` and `forEach`, were measured again on their own, eight runs
of each build, and came out at 0.97–1.00. Over all 84 operations the change takes 0.95 of the
time before it.

Across the 79 operations both revisions of this document measured, qjs4j's column is 0.93 of the
previous one, and 0.95 without the five rows above that iterate. QuickJS's and V8's columns,
whose engines did not change, moved by 1.03: the machine was slightly slower this time.

## `using` declarations

A `using` or `await using` declaration used to be compiled into script calls: the scope's code
read the global `DisposableStack`, or `AsyncDisposableStack` in an async function, constructed
one, and called its `use`, then `dispose`, or `disposeAsync` and an `await`. Replacing any of
those changed what every declaration did, which V8 does not allow. The declarations now work
through the engine itself:

- **An internal capability.** `SPECIAL_OBJECT` creates the scope's dispose capability directly,
  with no global lookup and no constructor call. Its `use`, `dispose` and `disposeAsync` methods
  live on a prototype no script can reach, and the inline cache serves reads of them, where it
  never served a stack's.
- **A hint for each resource.** A `using` declaration in an async function disposes without
  awaiting, where it went through an `AsyncDisposableStack` and an `await`. A scope with
  `await using` takes one job for each result the specification awaits, where the stack's
  promise added a second, and resolves each value through the intrinsic `Promise` before it
  awaits it, as V8 does.

QuickJS has no `using`, so these operations are not among the 84 above. They are defined in
`src/test/resources/performance/disposal-operations.js`, with the same harness, and were timed in
qjs4j alone: each build's command-line interpreter ran the file, the build of `34a08eff` against
the change, six runs of each, alternating which build ran first, on the same machine and JDK 17.
[Comparing two builds](#comparing-two-builds) gives the commands. `resource` is an object whose
`[Symbol.dispose]()` adds to a counter, so each time includes the loop and that call:

| Operation | Before | After | Time relative to before |
|---|--:|--:|--:|
| `using` in an async function, `{ using r = resource; … }` | 484 ns | 332 ns | 0.69 |
| `using null`, `{ using r = null; … }` | 309 ns | 247 ns | 0.80 |
| `for (using x of a)` — 100 resources | 37.91 µs | 31.72 µs | 0.84 |
| `using` in a function that returns, `function f(i) { using r = …; return i; }` | 478 ns | 408 ns | 0.85 |
| `using`, two resources, `{ using a = r1, b = r2; … }` | 574 ns | 492 ns | 0.86 |
| `using`, one resource, `{ using r = resource; … }` | 415 ns | 369 ns | 0.89 |
| `using`, block left by a throw, `try { using r = …; throw e; } catch {}` | 463 ns | 414 ns | 0.90 |
| `DisposableStack` API, `s = new DisposableStack(); s.use(r); s.dispose()` | 327 ns | 325 ns | 0.99 |
| `await using`, `{ await using r = asyncResource; … }` | 537 ns | 549 ns | 1.02 |

Over the eight `using` operations the change takes 0.85 of the time it did. The runs of
`await using` vary more than the others, so its row is from twenty runs of each build with eleven
samples each, in two batches of ten: 1.02 on medians and on the fastest runs, with the two
builds' runs overlapping, 515–594 ns before and 525–575 ns after. In the six runs of the table
it took 0.93. Resolving each awaited value through `Promise` reads the promise's `constructor`
once more than the code before did, which is what V8 does and takes back what the capability
saves there. The `DisposableStack` methods now share the resource records and the disposal code
of the declarations; their row is within this machine's variation.

Most of what remains is calls. The disposer call itself, which V8 makes too, costs about 200 ns
here, and registering a resource and disposing the scope are calls into Java, two for a scope
with one `using` resource.

Of the 84 operations, the change compiles one differently: in `throw and catch an Error`, a
`throw` statement outside any `using` scope no longer saves its value in a local and installs a
handler to dispose resources before throwing it. A `return`, `break` or `continue` that leaves a
`try` block with a `catch` clause now removes that block's handler first, which none of the 84
operations does inside its timed loop. Eight runs of each build over them, in two batches of four,
take 1.01 of the time before on medians, 1.00 and 1.02 for the two batches, with every operation
between 0.94 and 1.06; `throw and catch an Error` takes 0.94.

The change also records which realm's code is running whenever that changes, so that an error
from a getter or a proxy trap of another realm reaches the code that read the property: a call
into the interpreter compares the realm it runs with the recorded one, and a call of another
realm's native function or a drain of a context's jobs records its realm. Four runs against an
earlier state of the change that did not record it take 1.01 on medians and 1.00 on the fastest
runs, within this machine's variation: in the same runs, loops that run none of the code involved
moved by up to 7%.

## JDK version

qjs4j's columns above were measured on JDK 17, the project's baseline. The same benchmark on newer
long-term-support JDKs gave the following. Each is a single run compared with the three-run JDK 17
result:

| JDK | qjs4j time relative to JDK 17, geometric mean | Operations faster than on JDK 17 |
|---|--:|--:|
| Corretto 17.0.16 | 1.00 | — |
| Corretto 21.0.9 | 0.97 | 47 of 84 |
| Corretto 25.0.1 | 0.95 | 56 of 84 |

Both newer JDKs were slightly faster overall and moved individual operations both ways. On JDK 21,
array `indexOf`, indexed writes, computed property reads, property reads over four shapes and
`switch` on strings were 16–18% faster, while global variables and throwing an `Error` took 1.25
times as long. On JDK 25, array `indexOf` was 23% faster and `map`, `reduce`, `fib(20)` and
indexed reads 16–19% faster, while property addition, loop iteration and floating-point arithmetic
took 1.20–1.24 times as long. A single run of a whole suite can land in a slower or faster JIT
compilation of the interpreter loop, so treat these as indications, not rankings. Measure the JDK
if a specific workload matters.

## Warm-up, JIT behaviour and memory

The comparison tables above measure steady state, after HotSpot has compiled the interpreter. This
section measures what they leave out: how long the first rounds of work take in a freshly started
JVM on JDK 17, 21 and 25, the JIT behaviour behind that, and the heap that a context and small
objects keep. It compares qjs4j with itself: the build of `977ad3c5` (**before**) against the code
with the fixes of code review 04 (**after**), on the machine in [Test
environment](#test-environment) on 3 December 2026, with the 1-minute load average between 8 and 30.

### Time to first result

[`warm-up.js`](../src/test/resources/performance/warm-up.js) runs five workloads, each as a series
of rounds, in one fresh JVM (`-Xmx2g -Xss8m`) and prints the time of every round. Each build ran it
five times on each JDK, alternating which build ran first. The table gives the median over the runs
of the first round, and of the sum of all rounds, in milliseconds:

| Workload | JDK 17, first round | JDK 17, all rounds | JDK 21, first round | JDK 21, all rounds | JDK 25, first round | JDK 25, all rounds |
|---|--:|--:|--:|--:|--:|--:|
| Recursive `fib(25)`, 30 rounds | 91 → 70 | 1,074 → 929 | 166 → 66 | 1,084 → 986 | 160 → 67 | 1,133 → 937 |
| `for...in` over 1,000 keys, 100 times a round, 30 rounds | 76 → 76 | 583 → 532 | 87 → 79 | 1,022 → 504 | 85 → 69 | 819 → 500 |
| Throw and catch an `Error`, 50,000 times a round, 30 rounds | 69 → 61 | 632 → 632 | 85 → 68 | 927 → 733 | 85 → 61 | 890 → 584 |
| A method call, 1,000,000 times a round, 12 rounds | 385 → 261 | 2,524 → 2,459 | 922 → 253 | 3,093 → 2,475 | 766 → 215 | 3,162 → 2,115 |
| `new` of a class and a method call, 300,000 times a round, 12 rounds | 262 → 278 | 1,361 → 1,143 | 363 → 244 | 1,417 → 1,114 | 367 → 221 | 1,777 → 1,207 |

The first round of a workload is what a short-lived script sees. It takes 0.87 of its previous time
on JDK 17, 0.56 on JDK 21 and 0.53 on JDK 25 (geometric means over the five workloads), and all
rounds together take 0.92, 0.74 and 0.68. The newer the JDK, the larger the gain, because most of it
is the end of a deoptimization cycle that only JDK 21 and later go through, described below. A
million method calls in the first round take 0.27–0.28 of their previous time on JDK 21 and 25. On
JDK 17 the first round of `new` and a method call took 1.06 of its previous time (0.98 in an earlier
five-run measurement), and its first five rounds 0.83.

### What changed underneath

- **No type checks that throw compiled code away.** The operand stack and the local variables are
  arrays of `JSStackValue` and `JSValue`, which were interfaces and are now abstract classes. From
  JDK 21 on, C2 no longer trusts a declared interface type, so every store into those arrays carried
  a speculative type check, and the first store of a value class the check had not seen discarded
  the compiled interpreter loop, which then had to be compiled again. Over five workloads on JDK 21
  that happened 76 times before and does not happen now (80 times and none on JDK 25; JDK 17 had
  none). `InterpreterDeoptimizationTest`, part of `./gradlew slowRegressionTest`, fails if it comes
  back.
- **A smaller dispatch method.** `Interpreter.run` is 2,570 bytecode bytes instead of 4,005: cases
  that differ only in a constant share one body, and paths that rarely run are separate methods.
  Over the workloads above, C2 spends about 850 ms instead of about 1,230 ms compiling on JDK 21,
  the code it produces is 59 KB instead of 74 KB, and the loop is deoptimized 4–6 times instead of
  10–14.
- **Less bytecode to run.** The compiler no longer emits a return temporary, a loop's per-iteration
  copy of its bindings or a `SET_LOC` + `DROP` pair where nothing needs them, and `i++` as a
  statement is one instruction. The 84 benchmarks compile to 17,005 bytes instead of 19,111 (5,547
  instructions instead of 6,404), and the Octane test suite to 156,961 instead of 163,836. A
  counting loop runs 14 instructions per iteration instead of 19.

### Steady state

The 84 operations of [Results](#results), run as in [Comparing two builds](#comparing-two-builds):
two runs of each build on each JDK, alternating which ran first. The ratio is the time after divided
by the time before; below 1.00 the operation got faster:

| JDK | Time relative to before, geometric mean | Faster by more than 3% | Slower by more than 3% |
|---|--:|--:|--:|
| Corretto 17.0.16 | 0.85 | 70 of 84 | 4 |
| Corretto 21.0.9 | 0.88 | 67 of 84 | 4 |
| Corretto 25.0.1 | 0.82 | 76 of 84 | 4 |

- **The largest gains are in the operations the interpreter runs inline.** On JDK 17, building a
  `Set` from an array takes 0.55 of its previous time, a closure variable read and write 0.61, an
  indexed write 0.69, a property write 0.71, a property read over four shapes 0.72, and `in` and an
  indexed read 0.73. The loop iteration that every per-element benchmark includes takes 0.72 of its
  previous time on JDK 21 and 0.65 on JDK 25, so every small operation above gains from it.
- **`sort` with a comparator takes 1.04 of its previous time on JDK 17, 1.01 on JDK 21 and 1.19 on
  JDK 25 in these runs.** The sort is now V8's TimSort, so the comparator is called in V8's order
  and `n - 1` times on sorted or reversed input, where the previous merge sort called it 1.86
  million times to sort 200,000 sorted numbers. On the benchmark's input, a permutation in short
  descending runs, it makes 8,536 calls against 8,405. Measured alone, six runs of each build, the
  same benchmark takes 0.96 of its previous time on JDK 17 and JDK 25, and 0.98 on JDK 21 by the
  fastest runs: the JDK 25 difference appears only after the other 83 operations have run in the
  same JVM.
- **The other operations that read slower** are `Map` iteration, `indexOf` and rest parameters on
  JDK 17 (1.04–1.06), typed-array element access, rest parameters and `Date` formatting on JDK 21
  (1.04–1.06), and spreading an array or a `Set` on JDK 25 (1.09–1.11). None of them is slower on
  all three JDKs, and spread is 0.86–0.92 of its previous time on JDK 17 and 21. Rest parameters
  measured alone, five runs of each build on JDK 17, took 0.93 of their previous time.

### Memory

Heap retained after a full collection, measured from a Java embedding on JDK 17 with 200,000 items
of each kind:

| Item | Before | After |
|---|--:|--:|
| A live context with nothing in it | 649 KB | 356 KB |
| `{}` | 74 B | 58 B |
| `{x, y, z}` / an instance of a class with two fields | 130 B / 130 B | 114 B / 115 B |
| An object given 8 property names of its own | 1,382 B | 981 B |
| `JSON.parse` of an object with 8 such names | 1,327 B | 926 B |
| `[]` | 211 B | 115 B |
| `[i, i, i]` | 211 B | 195 B |
| A `Map` entry with a number key | 125 B | 85 B |
| A `Set` entry with a string | 181 B | 141 B |

- A context keeps less because a shape builds the hash index of its property names only once it has
  been searched several times. Most shapes are intermediate ones, made while an object is being
  built, and are searched once or never.
- Every object is 16 bytes smaller: its boolean states share one byte, and three slots that few
  objects use (a captured stack trace, a wrapper's primitive value, the entries of weak collections
  that use it as a key) live in a side object made when one of them is first set.
- An empty array allocates no storage until its first element.
- `Map` and `Set` keep each entry in one node of their own hash table, with no wrapper object for
  the key, and a lookup allocates nothing.

## Interpreter dispatch on HotSpot

On 5 December 2026 we compared the dispatch redesign with `7df8cadd` on an Apple M4 Max.
The two JARs differ only in `Interpreter.class`. The bytecode for `Interpreter.run` shrank from
2,577 to 2,301 bytes. With `-XX:+PrintCompilation`, HotSpot reported level 4 (C2) for ordinary
entry and on-stack replacement on JDK 17, 21 and 25 in both builds. OpenJDK’s default
huge-method cutoff is 8,000 bytecode bytes. [HotSpot compiler settings](https://github.com/openjdk/jdk17u/blob/master/src/hotspot/share/compiler/compiler_globals.hpp) · [Compilation eligibility](https://github.com/openjdk/jdk17u/blob/master/src/hotspot/share/compiler/compilationPolicy.cpp)

The loop consumes consecutive local loads in one dispatch. A local increment or decrement can
consume the following jump, and a numeric mask such as `x & 255` can consume the integer literal
and the bitwise operation together. Named property and global accesses share a separate cache path.
[Research on combining interpreter instructions](https://doi.org/10.1145/1286821.1286828)

| Corretto JDK | Integer arithmetic, before → after (ns/op) | Time across 84 operations | Faster by >3% | Slower by >3% | Time across 5 warm-up workloads |
|---|---:|---:|---:|---:|---:|
| 17 | 110.7 → 105.0 | -8.0% | 57 | 9 | -8.8% |
| 21 | 111.8 → 90.6 | -14.7% | 69 | 1 | -9.0% |
| 25 | 104.1 → 95.0 | -8.6% | 67 | 0 | -3.0% |

All 84 verification checksums matched. Times across operations are geometric means of after/before
ratios, with equal weight per operation. Each operation uses its median time across three fresh
JVMs per build. We alternated which build ran first and ran one JVM at a time on a shared desktop.
We used Corretto 17.0.16, 21.0.9 and 25.0.1 with `-Xmx2g -Xss8m`. The common-operations harness
used `--tsv --prewarm-ms=30 --warmup-ms=250 --sample-ms=55 --samples=5`. Warm-up timings use
the same calculation over total round times for each workload in six fresh JVMs per build.
[Benchmark harness and comparison commands](#comparing-two-builds)

BigInt arithmetic on JDK 17 varied with the workload. It took 141.1 → 176.4 ns/op in the full suite.
Run in isolation with `--filter=BigInt arithmetic`, 150 ms of prewarm, 1.5 s of warm-up and nine
150 ms samples, it took 166.9 → 127.4 ns/op across four fresh JVMs per build.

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

### Comparing two builds

[`using` declarations](#using-declarations) compares two builds of qjs4j rather than three
engines. Each build's command-line interpreter runs the harness file, which prints its TSV with
`--tsv`. To repeat that comparison against `34a08eff`, with JDK 17's `java` on the path:

```bash
# The build to compare against, in a worktree next to this repository
git worktree add ../qjs4j-34a08eff 34a08eff
(cd ../qjs4j-34a08eff && ./gradlew compileJava)
./gradlew compileJava

# Six runs of each build, alternating which runs first
mkdir -p build/disposal
order="before after"
for run in 1 2 3 4 5 6; do
  for build in $order; do
    if [ "$build" = before ]; then classes=../qjs4j-34a08eff/build/classes/java/main
    else classes=build/classes/java/main; fi
    java -Xmx2g -Xss8m -cp "$classes" com.caoccao.qjs4j.cli.QuickJSInterpreter \
      src/test/resources/performance/disposal-operations.js --tsv > "build/disposal/$build-$run.tsv"
  done
  order=$(echo $order | awk '{ print $2, $1 }')
done
```

Each operation's time is the median over the runs of the run's median, the fourth TSV column. This
prints it for each build, by category and name, with the ratio of the medians and of the fastest
runs:

```bash
python3 - build/disposal/*.tsv <<'EOF'
import collections, statistics, sys
times = collections.defaultdict(list)
for path in sys.argv[1:]:
    build = path.rsplit('/', 1)[-1].split('-')[0]
    for line in open(path):
        fields = line.split('\t')
        times[fields[0] + ' / ' + fields[1], build].append(float(fields[3]))
for name in dict.fromkeys(name for name, _ in times):
    before, after = times[name, 'before'], times[name, 'after']
    print(f'{name}\t{statistics.median(before):.0f} ns\t{statistics.median(after):.0f} ns'
          f'\t{statistics.median(after) / statistics.median(before):.2f}\t{min(after) / min(before):.2f}')
EOF
```

The `await using` row is from ten runs of each build with `--filter='await using' --samples=11`
added, in a directory of its own. The comparison over the 84 operations runs
`src/test/resources/performance/common-operations.js` the same way, four runs of each build.

### Warm-up

[Warm-up, JIT behaviour and memory](#warm-up-jit-behaviour-and-memory) runs
[`warm-up.js`](../src/test/resources/performance/warm-up.js) once per JVM, so that every run
starts cold. With the build to compare against in a worktree as in
[Comparing two builds](#comparing-two-builds), here `977ad3c5`, and the JDK to measure on the
path:

```bash
mkdir -p build/warm-up
order="before after"
for run in 1 2 3 4 5; do
  for build in $order; do
    if [ "$build" = before ]; then classes=../qjs4j-977ad3c5/build/classes/java/main
    else classes=build/classes/java/main; fi
    java -Xmx2g -Xss8m -cp "$classes" com.caoccao.qjs4j.cli.QuickJSInterpreter \
      src/test/resources/performance/warm-up.js > "build/warm-up/$build-$run.txt"
  done
  order=$(echo $order | awk '{ print $2, $1 }')
done
```

This prints, for each workload and build, the median over the runs of the first round and of the
sum of all rounds:

```bash
python3 - build/warm-up/*.txt <<'EOF'
import collections, statistics, sys
first, total = collections.defaultdict(list), collections.defaultdict(list)
for path in sys.argv[1:]:
    build = path.rsplit('/', 1)[-1].split('-')[0]
    for line in open(path):
        name, rounds = line.rstrip('\n').split('\t')
        times = [int(t) for t in rounds.split()]
        first[name, build].append(times[0])
        total[name, build].append(sum(times))
for name in dict.fromkeys(name for name, _ in first):
    print(f"{name}\t{statistics.median(first[name, 'before']):.0f} -> "
          f"{statistics.median(first[name, 'after']):.0f} ms\t"
          f"{statistics.median(total[name, 'before']):.0f} -> "
          f"{statistics.median(total[name, 'after']):.0f} ms")
EOF
```

The steady-state comparison in the same section runs
`src/test/resources/performance/common-operations.js` as in
[Comparing two builds](#comparing-two-builds): four runs of each build on JDK 17, two on JDK 21
and two on JDK 25.

## Limitations

- **These are microbenchmarks.** Each isolates one operation in a hot loop. A real application
  mixes them and also pays for parsing and compiling, memory use and garbage-collection pauses.
  None of those is measured here, except `eval` compiling a small expression.
- **The comparison tables measure steady state only.** Every number in them is taken after
  warm-up. A freshly started JVM runs qjs4j's interpreter in HotSpot's own bytecode interpreter
  until the JIT compiles it, and V8 starts every function in Ignition. Short-lived scripts see
  neither engine at the speeds above.
  [Warm-up, JIT behaviour and memory](#warm-up-jit-behaviour-and-memory) measures the first
  rounds of five workloads, for qjs4j alone.
- **One machine.** The results come from one ARM64 Mac. Other processors, operating systems,
  JDKs and compiler flags for QuickJS will shift the numbers, and can shift some ratios.
- **The V8 column is V8 alone.** No host call happens inside a timed loop, so the cost of
  crossing between Java and V8 through Javet is not included. That cost matters for scripts that
  call into Java often.
