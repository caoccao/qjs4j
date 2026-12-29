# Performance

We measured 84 JavaScript operations in QuickJS and V8 on 27 December 2026 and in qjs4j on 29
December. V8 ran through Javet. All three engines ran the same benchmark functions. The
[test environment](#test-environment) lists the engine versions. [Reproducing](#reproducing)
describes the standard benchmark and how its timing differs from the measurements here.

## Summary

| Comparison | Geometric mean of time ratios | Range | Left side faster in |
|---|--:|--:|--:|
| qjs4j ÷ QuickJS | **0.08×** | < 0.001× – 0.69× | 84 of 84 |
| qjs4j ÷ V8 | **1.34×** | 0.05× – 7.95× | 23 of 84 |
| QuickJS ÷ V8 | **16.2×** | 0.99× – 827× | 1 of 84 |

Each ratio divides the first engine's time by the second engine's time for the same operation.
The geometric mean gives all 84 operations equal weight. For example, qjs4j took
0.33× QuickJS's time to parse JSON and 0.02× its time for a loop iteration.

## Test environment

| Item | Value |
|---|---|
| Date | 2026-12-27 for QuickJS and V8, 2026-12-29 for qjs4j |
| Machine | MacBook Pro (Mac16,5), Apple M4 Max, 16 cores (12 performance, 4 efficiency), 64 GB memory |
| Operating system | macOS 27.2.1 (build 26B131), arm64 |
| Power | AC power, Low Power Mode off |
| System load | Shared desktop. Other programs used between 3.7 and 7.9 of the 16 cores on average during the QuickJS and V8 rounds, and between 2.9 and 4.8 during the qjs4j rounds. |

| Engine | Version | Configuration |
|---|---|---|
| qjs4j | 0.3.0 development build (git `eff88e44` with the changes that the [appendix](#copies-updated-properties-and-calls-of-built-in-functions) compares with it) | Default `JSRuntime` and `JSContext`. Amazon Corretto 17.0.16 (OpenJDK 64-Bit Server VM 17.0.16+8-LTS), `-Xmx2g -Xss8m`, default G1 garbage collector and tiered JIT compilation. |
| QuickJS | 2025-09-13 (git `f1139494`) | `qjs` built with the source tree's Makefile (clang, `-O2`, no LTO), run as a child process. |
| V8 | 15.9.128.65 | Javet 6.0.5, i18n build, default V8 flags. V8 used the Ignition interpreter and the Sparkplug, Maglev and TurboFan compilers. |

## Method

### Harness

A single script, [`common-operations.js`](../src/test/resources/performance/common-operations.js),
defines all 84 benchmark functions for the three engines.

- Each benchmark is a function `run(n)` that performs one operation `n` times in a loop and
  returns a checksum computed from the results.
- QuickJS and V8 used the script’s `Date.now()` timer. qjs4j used a Java driver that timed
  each batch with `System.nanoTime()`, including the function call and any pending microtasks.

### Procedure

1. **Pre-warm.** QuickJS and V8 ran each benchmark for 50 ms. qjs4j ran five batches per
   operation, targeting 3.1 to 8.1 ms each.
2. **Verify.** Each benchmark ran with `n = 64`. All 84 checksums agreed across the three engines.
3. **Calibrate.** QuickJS and V8 increased `n` until a run took at least 20 ms, then scaled it to
   target 100 ms. qjs4j used earlier timings to choose iteration counts for batches of 2.5 to 6.4 ms.
   Operations that run faster than in those timings have shorter batches. The batch size
   changed from round to round, because HotSpot's decisions depend on what has run when it compiles a method.
4. **Warm up.** QuickJS and V8 ran for 500 ms and recalibrated. qjs4j ran five passes in shuffled
   order, with five batches per operation in each pass. It discarded the first pass and the
   first batch of each remaining pass.
5. **Measure.** Each round reports the median of 16 timed batches for qjs4j and five timed
   samples each for QuickJS and V8.

We report the median of nine rounds for qjs4j and of three rounds each for QuickJS and V8. The order
of the operations and the sizes of the batches changed from one qjs4j round to the next.

Each round ran in a fresh process: `qjs` for QuickJS, and a JVM of its own for qjs4j and for V8
through Javet. We repeated some rounds during which other programs were especially busy. The
[test environment](#test-environment) gives the load during the rounds that we used.

The smaller tables in the [analysis](#analysis) come from separate runs, with three fresh processes for each
case and engine. If the time of a case was unusual, we measured it again and used the second result.

### Keeping the comparison fair

- **Inputs change with the loop counter.** Most benchmarks index into a small array of fixtures
  with `i & 7` or `i & 1023`, so a JIT compiler cannot hoist the operation out of the loop as
  loop-invariant.
- **Results escape.** Results feed the checksum, and allocated objects are stored in a 16-slot
  array, so optimizations cannot remove the work. Where V8 still removes an allocation, for
  example in `[x, y] = [y, x]`, that is V8 legitimately optimizing that code. The time shown is
  what the code costs in V8, not what the operation costs in general.
- **Engines run alone.** We ran one engine at a time.

### Reading the tables

- Lower times per operation are better.
- Rows that process a collection or search a string report the time for one complete call on
  the indicated input. `fib(20)` reports time per call of `fib(20)`.
- Every other row reports time per loop iteration, which includes the loop's own cost. That cost
  is shown in the **Loop iteration** row.
- **qjs4j ÷ QuickJS** and **qjs4j ÷ V8** divide qjs4j's time by the other engine's. Below 1.00×,
  qjs4j is faster.

## Results

### Numbers

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Loop iteration | `for (let i = 0; i < n; i++)` | 14.6 ns | 0.34 ns | 0.27 ns | 0.02× | 1.26× |
| Integer arithmetic | `(s + (i * 31 ^ i >> 3)) \| 0` | 19.4 ns | 0.33 ns | 0.29 ns | 0.02× | 1.15× |
| Floating-point arithmetic | `x = x * 0.999 + i * 0.001` | 23.3 ns | 1.42 ns | 1.46 ns | 0.06× | 0.98× |
| Math functions | `Math.floor(Math.sqrt(i))` | 34.8 ns | 4.82 ns | 0.61 ns | 0.14× | 7.95× |
| BigInt arithmetic | `b = (b * 3n + 1n) % 1000003n` | 21.3 ns | 9.19 ns | 5.14 ns | 0.43× | 1.79× |
| Number to string | `String(i)` | 56.9 ns | 8.23 ns | 11.2 ns | 0.14× | 0.73× |
| String to number | `parseInt('12345', 10)` | 59.4 ns | 10.8 ns | 4.83 ns | 0.18× | 2.23× |
| Number formatting | `x.toFixed(2)` | 83.3 ns | 18.2 ns | 43.6 ns | 0.22× | 0.42× |

### Functions

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Global variable read and write | `g = (g + i) \| 0` | 15.5 ns | 0.35 ns | 6.72 ns | 0.02× | 0.05× |
| Closure variable read and write | `c = (c + i) \| 0` | 15.3 ns | 0.34 ns | 6.75 ns | 0.02× | 0.05× |
| Function call | `add(s, i)` | 23.6 ns | 0.35 ns | 4.80 ns | 0.01× | 0.07× |
| Method call | `calc.add(i)` | 30.9 ns | 0.36 ns | 4.80 ns | 0.01× | 0.08× |
| Closure creation | `holder[k] = () => i` | 170 ns | 20.3 ns | 5.12 ns | 0.12× | 3.97× |
| Recursive calls, fib(20) | `fib(20) — 21,891 calls` | 365.94 µs | 204.26 µs | 42.07 µs | 0.56× | 4.86× |
| Function.prototype.call | `add.call(null, s, i)` | 34.1 ns | 6.14 ns | 7.75 ns | 0.18× | 0.79× |
| Rest parameters | `count(i, i, i)` | 111 ns | 0.05 ns | 0.31 ns | < 0.001× | 0.14× |
| Spread arguments | `add(...pair)` | 309 ns | 0.85 ns | 7.97 ns | 0.003× | 0.11× |

### Objects

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Object literal creation | `{ x: i, y: i }` | 116 ns | 7.13 ns | 3.09 ns | 0.06× | 2.31× |
| Property read | `o.x — one shape` | 20.0 ns | 1.12 ns | 0.46 ns | 0.06× | 2.43× |
| Property read, four shapes | `o.x — four shapes` | 19.6 ns | 1.18 ns | 0.88 ns | 0.06× | 1.35× |
| Property write | `o.y = i` | 16.6 ns | 4.19 ns | 0.57 ns | 0.25× | 7.40× |
| Computed property read | `o[key]` | 32.2 ns | 7.96 ns | 5.16 ns | 0.25× | 1.54× |
| Property addition | `o = {}; o.a = i; o.b = i; o.c = i` | 170 ns | 7.37 ns | 3.53 ns | 0.04× | 2.09× |
| Property deletion | `delete o.a` | 136 ns | 6.89 ns | 81.3 ns | 0.05× | 0.08× |
| in operator | `key in o` | 32.2 ns | 12.0 ns | 3.79 ns | 0.37× | 3.16× |
| Getter | `o.value — get value()` | 33.5 ns | 12.1 ns | 6.06 ns | 0.36× | 2.00× |
| Inherited method call | `o.m() — 3 prototypes up` | 33.1 ns | 1.31 ns | 0.63 ns | 0.04× | 2.07× |
| Object destructuring | `const { x, y } = o` | 36.6 ns | 1.58 ns | 0.55 ns | 0.04× | 2.89× |
| Object spread | `{ ...o } — 4 properties` | 302 ns | 7.64 ns | 8.14 ns | 0.03× | 0.94× |
| Object.keys | `Object.keys(o) — 8 properties` | 505 ns | 8.89 ns | 5.46 ns | 0.02× | 1.63× |
| Object.fromEntries | `Object.fromEntries(entries) — 8 entries` | 740 ns | 241 ns | 272 ns | 0.33× | 0.89× |
| Proxy get trap | `proxy.x` | 53.0 ns | 12.2 ns | 11.0 ns | 0.23× | 1.11× |

### Arrays

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Array literal creation | `[i, i + 1, i + 2]` | 104 ns | 9.67 ns | 4.54 ns | 0.09× | 2.13× |
| Indexed read | `a[i & 1023]` | 18.2 ns | 0.57 ns | 0.35 ns | 0.03× | 1.59× |
| Indexed write | `a[i & 1023] = i` | 14.2 ns | 0.62 ns | 0.39 ns | 0.04× | 1.58× |
| push and pop | `a.push(i); a.pop()` | 49.5 ns | 5.92 ns | 4.80 ns | 0.12× | 1.23× |
| Append to a growing array | `a.push(i) — up to 1,024 elements` | 31.5 ns | 8.36 ns | 1.70 ns | 0.27× | 4.90× |
| for...of | `for (const v of a) — 1,000 elements` | 16.70 µs | 895 ns | 334 ns | 0.05× | 2.68× |
| forEach | `a.forEach(f) — 1,000 elements` | 23.27 µs | 593 ns | 6.82 µs | 0.03× | 0.09× |
| map | `a.map(f) — 1,000 elements` | 31.25 µs | 1.66 µs | 1.47 µs | 0.05× | 1.13× |
| filter | `a.filter(f) — 1,000 elements` | 28.46 µs | 1.99 µs | 1.04 µs | 0.07× | 1.91× |
| reduce | `a.reduce(f, 0) — 1,000 elements` | 20.20 µs | 583 ns | 293 ns | 0.03× | 1.99× |
| sort | `a.slice().sort((x, y) => x - y) — 1,000 numbers` | 175.13 µs | 82.99 µs | 63.68 µs | 0.47× | 1.30× |
| indexOf | `a.indexOf(999) — 1,000 elements` | 1.89 µs | 216 ns | 84.1 ns | 0.11× | 2.57× |
| Spread copy | `[...a] — 1,000 elements` | 9.56 µs | 477 ns | 77.6 ns | 0.05× | 6.14× |
| Array destructuring | `[x, y] = [y, x]` | 225 ns | 0.09 ns | 0.27 ns | < 0.001× | 0.32× |

### Strings

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Concatenation | `s += 'ab' — up to 2 KB` | 64.7 ns | 14.8 ns | 2.15 ns | 0.23× | 6.88× |
| Template literal | `` `id-${i}-${k}` `` | 153 ns | 34.9 ns | 8.00 ns | 0.23× | 4.36× |
| charCodeAt | `s.charCodeAt(i & 1023)` | 29.7 ns | 2.98 ns | 0.97 ns | 0.10× | 3.07× |
| slice | `s.slice(k, k + 16)` | 77.5 ns | 9.77 ns | 2.50 ns | 0.13× | 3.91× |
| indexOf | `s.indexOf(needle, k) — 1,006 characters` | 850 ns | 338 ns | 262 ns | 0.40× | 1.29× |
| split and join | `line.split(',').join(';') — 8 fields` | 891 ns | 365 ns | 72.5 ns | 0.41× | 5.03× |
| toUpperCase | `s.toUpperCase() — 16 characters` | 107 ns | 19.9 ns | 24.7 ns | 0.19× | 0.80× |
| replace, string pattern | `s.replace('o', '0')` | 139 ns | 29.7 ns | 21.0 ns | 0.21× | 1.42× |
| Spread into characters | `[...s] — 16 characters` | 1.14 µs | 241 ns | 35.3 ns | 0.21× | 6.81× |

### RegExp

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| test | `/^[a-z]+\d+$/.test(id)` | 162 ns | 14.8 ns | 10.6 ns | 0.09× | 1.40× |
| exec with captures | `/(\d{4})-(\d{2})-(\d{2})/.exec(date)` | 366 ns | 50.5 ns | 35.5 ns | 0.14× | 1.42× |
| Global replace | `s.replace(/a/g, 'A') — 100 characters` | 925 ns | 415 ns | 94.4 ns | 0.45× | 4.40× |

### Classes

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Instance creation | `new Point(i, i)` | 142 ns | 6.65 ns | 3.25 ns | 0.05× | 2.05× |
| Subclass instance creation | `new Point3(i, i, i) — calls super()` | 230 ns | 6.84 ns | 3.64 ns | 0.03× | 1.88× |
| Method call | `p.sum()` | 41.2 ns | 1.72 ns | 0.56 ns | 0.04× | 3.05× |
| Private field | `++this.#count` | 36.8 ns | 0.33 ns | 0.77 ns | 0.009× | 0.43× |
| instanceof | `o instanceof Point` | 31.5 ns | 7.42 ns | 1.55 ns | 0.24× | 4.80× |

### Collections

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Map set and get | `m.set(k, i); m.get(j) — integer keys` | 63.0 ns | 18.7 ns | 6.82 ns | 0.30× | 2.74× |
| Map get, string keys | `m.get(key)` | 38.7 ns | 5.37 ns | 3.70 ns | 0.14× | 1.45× |
| Set add and has | `set.add(k); set.has(j)` | 61.1 ns | 15.1 ns | 7.07 ns | 0.25× | 2.13× |
| Map iteration | `for (const [k, v] of m) — 1,000 entries` | 218.68 µs | 5.12 µs | 5.39 µs | 0.02× | 0.95× |
| Set from an array | `new Set(a) — 1,000 elements` | 54.59 µs | 13.20 µs | 9.05 µs | 0.24× | 1.46× |
| Spread a Set | `[...set] — 1,000 values` | 14.51 µs | 4.38 µs | 800 ns | 0.30× | 5.48× |
| Map.groupBy | `Map.groupBy(a, f) — 1,000 elements` | 44.09 µs | 14.72 µs | 11.88 µs | 0.33× | 1.24× |

### Control flow

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Generator | `for (const v of gen()) — per value` | 28.7 ns | 6.29 ns | 8.33 ns | 0.22× | 0.75× |
| switch on strings | `switch (s) { case 'a': … }` | 51.9 ns | 4.13 ns | 1.09 ns | 0.08× | 3.79× |
| try/catch, no throw | `try { … } catch (e) { … }` | 16.5 ns | 0.34 ns | 0.27 ns | 0.02× | 1.26× |
| throw and catch an Error | `throw new Error('boom')` | 1.00 µs | 248 ns | 619 ns | 0.25× | 0.40× |

### JSON

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| JSON.stringify | `JSON.stringify(o) — 5 fields` | 1.40 µs | 420 ns | 76.0 ns | 0.30× | 5.53× |
| JSON.parse | `JSON.parse(s) — 73 characters` | 1.44 µs | 471 ns | 233 ns | 0.33× | 2.02× |

### Typed arrays

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Float64Array read and write | `f[k] = f[j] * 0.5 + i` | 36.6 ns | 1.01 ns | 0.55 ns | 0.03× | 1.84× |
| Uint8Array read and write | `u[k] = (u[j] + i) & 255` | 29.3 ns | 1.07 ns | 0.47 ns | 0.04× | 2.26× |

### Dates

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Date.now() | `Date.now()` | 23.3 ns | 16.1 ns | 23.5 ns | 0.69× | 0.69× |
| Date construction | `new Date(ms).getUTCDay()` | 139 ns | 6.62 ns | 43.4 ns | 0.05× | 0.15× |
| Date formatting | `new Date(ms).toISOString()` | 380 ns | 56.8 ns | 341 ns | 0.15× | 0.17× |

### Async

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| await a value | `await i` | 727 ns | 82.6 ns | 16.5 ns | 0.11× | 5.00× |
| Promise.then | `p = p.then(f) — per reaction` | 663 ns | 25.2 ns | 12.6 ns | 0.04× | 2.00× |

### Eval

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Indirect eval | `(0, eval)('1 + 2 * 3')` | 1.63 µs | 290 ns | 169 ns | 0.18× | 1.72× |

### Variation

For each operation we measured two kinds of variation.

- **Within a run** we divided the difference between the slowest and fastest samples by the median of the samples.
- **Between runs** we divided the largest round median by the smallest and subtracted one.

| Engine | Within a run, median | Between runs, median | Between runs, largest |
|---|--:|--:|---|
| QuickJS | 2.0% | 1.9% | 4.7% (Strings / toUpperCase) |
| qjs4j | 8.6% | 4.9% | 41.0% (Strings / split and join) |
| V8 (Javet) | 3.0% | 2.5% | 18.5% (Collections / Spread a Set) |

For qjs4j, the widest spread was 41.0% for **split and join**. Eight of its nine round medians lie
between 328 ns and 388 ns, and the highest is 463 ns. HotSpot can compile the same loop differently
in fresh JVMs. The range for qjs4j covers nine rounds with changing batch sizes, and the ranges for
the other two engines cover three. Small differences in the tables may fall within normal run-to-run
variation.

V8 varied most on **Spread a Set**. Its three round medians were 737 ns, 800 ns and 873 ns. The
table reports the median of 800 ns.

### JVM lifetime

In a separate comparison on 15 December 2026, we ran qjs4j at `744a1ec1` with a fresh JVM
for each round and with a single JVM for all three rounds. Each ratio below is the geometric
mean across all 84 operations. The last column shows qjs4j's median spread between rounds.

| JVM lifetime | qjs4j ÷ QuickJS | qjs4j ÷ V8 | QuickJS ÷ V8 | qjs4j spread |
|---|--:|--:|--:|--:|
| One round | 1.63× | 25.8× | 15.8× | 10.0% |
| Three rounds | 1.71× | 27.1× | 15.8× | 7.2% |

Each round creates a new JavaScript runtime. When the JVM stays open, HotSpot can reuse
compiled code and execution profiles from earlier rounds. The main tables use separate JVMs
so each round starts with its own compilation profile. The one-minute load average ranged from
23.0 to 41.4 in the shared JVM run. QuickJS ran in a separate process in both configurations.
Its median spread between rounds was 5.7% with a fresh JVM and 5.0% in the shared JVM
comparison. The two sets of runs also differed in system load, so we cannot attribute
the differences in timing to JVM lifetime alone. For example, on `744a1ec1` the loop calling
`add(s, i)` took 63.1 ns per iteration with a fresh JVM and 79.2 ns with a shared JVM.

## Analysis

**Tight loops.** One loop iteration took 14.6 ns in QuickJS, 0.34 ns in qjs4j and 0.27 ns in V8.
The measurements include the loop around each operation.

**String switches.** The loop cycled through eight strings. Four matched a literal case and four
selected the default. A comparison reads the characters of both strings from a `final` field, so
HotSpot can read those of a literal once for the whole loop. If a string still consists of the parts
of a long concatenation, qjs4j compares the lengths first. Each iteration, including the array read
and addition, took 51.9 ns in QuickJS, 4.13 ns in qjs4j and 1.09 ns in V8. qjs4j took 0.08×
QuickJS's time.

**Indexed reads.** The loop read `a[i & 1023]` from a 1,024-element array and added each value
to a running sum. It converted the sum to a signed 32-bit integer with `| 0` on each iteration.
An iteration took 18.2 ns in QuickJS, 0.57 ns in qjs4j and 0.35 ns in V8.
qjs4j took 0.03× QuickJS's time.

**Numeric array loops.** A counted loop can read elements from ordinary arrays and from typed
arrays, and store the results into variables or elements. The numbers stay in registers. Once the
loop has generated code, the class of a typed array and the way an ordinary array keeps its elements
decide which instructions come first, so an access creates no object for a number.

A typed array converts what a loop stores, and two typed arrays can share a buffer. If an iteration
reads an element that it has just stored, or if it stores into one view and then reads another view
of the same buffer, the interpreter runs the iteration. It also takes over at a hole, an index
outside of the array or a value of another type.

The read and write loop took 29.3 ns in QuickJS, 1.07 ns in qjs4j and 0.47 ns in V8 per iteration
with a `Uint8Array`. With a `Float64Array`, it took 36.6 ns, 1.01 ns and 0.55 ns, respectively.

**String slices.** The loop copies 16 characters from a position that changes on every iteration and
reads the last one: `const k = i & 511; s = (s + str.slice(k, k + 16).charCodeAt(15)) | 0`.
An iteration took 77.5 ns in QuickJS, 9.77 ns in qjs4j and 2.50 ns in V8.
qjs4j took 0.13× QuickJS's time.

**Mixed values in counted loops.** A loop body can mix numbers with strings and other values. qjs4j gives each value a
register and keeps numbers unboxed until a call or a property read needs a reference. A `const` or `let` declared in the
body becomes a name for a register.

Built-in functions that run no script on primitive operands, such as `slice`, `toUpperCase`, `parseInt` and `toFixed`,
read their operands from those registers. They need no argument array and no native call frame. Outside a counted loop,
a call with up to two arguments also skips the native call frame. If a value has an unexpected type or a property has a
getter, qjs4j drops the unfinished iteration and the interpreter runs it from the start. The dropped steps have changed
nothing, so nothing happens twice.

Converting a 16-character string to upper case and reading one character took 107 ns in QuickJS, 19.9 ns in qjs4j and 24.7 ns in V8.
Parsing five digits with `parseInt` took 59.4 ns, 10.8 ns and 4.83 ns, respectively.
Reading `o[key]` with one of eight string keys took 32.2 ns, 7.96 ns and 5.16 ns, respectively.

**Conditions in counted loops.** A body can also contain `if`, `switch`, `?:`, `&&`, `||`, `??`, `?.` and `continue`.
Each condition tests one or two registers and selects the next step. Where two paths meet, each of them has already put
its value into the register that the rest of the body reads, so a condition causes no operand stack traffic.

A path can need more than the registers provide, for example when it throws or breaks out of the
loop. The interpreter then runs that iteration from the start, and the loop continues on registers
with the next one. If this happens more often than about once in 32 iterations, the interpreter runs
most of the loop.

**Generated code for hot loops.** A loop on registers is a list of steps at first, such as reading
an element or adding two registers. The engine goes through the list in every iteration. That costs
3 to 5 ns for each step, most of it for finding out what the step does and where its operands are.
After about a millisecond of work, qjs4j turns the steps into JVM bytecode. The loop becomes one
method, in which a register is a local variable and a jump is a jump. HotSpot compiles it to machine
code with a profile that no other loop shares. V8 goes from bytecode to machine code for the same
reasons.

Reading `o[key]` with one of eight string keys took 32.2 ns in QuickJS, 7.96 ns in qjs4j and 5.16 ns
in V8. qjs4j took 0.25× QuickJS's time. The [appendix](#generated-loop-code) compares loops with and
without generated code.

The generated code keeps numbers as integers where the operations of the loop allow it. In
`s = (s + x) | 0`, the sum stays in an integer register as long as `x` is an integer. With a double
for every number, each iteration would have to wait for two conversions of the one before it. V8
selects the representation of a number in the same way. A number that comes from an array needs no
object, and a pattern such as `[a, b]` checks its array only once.

A sum without `| 0` can outgrow 32 bits. Within a batch, it cannot leave the range in which a double
holds every integer, if it starts far enough from the end of that range and only integers of 32 bits
are added. A 64-bit integer has exactly the same value then, and the processor adds integers faster
than doubles. The code checks for each number that it reads from an array whether it is such an
integer. If too many are not, qjs4j generates the code again with doubles.

Generated code and steps are interchangeable after any iteration. If an iteration needs something
that neither covers, the interpreter runs it. Until HotSpot has compiled a new method, it runs only
the first iterations of each batch, and the steps run the others.

A loop runs in batches. Before each one, the code loads the registers and checks what must not
change. Afterwards it stores the results, and the host can interrupt the script. That takes about
25 ns, as long as some 75 iterations of the shortest loop. A batch has 256 iterations at first and
1,024 once the generated code has run for a while.

The class of a loop takes about 5 KB. It goes away together with the function that contains the
loop. A host can change the amount of work before a loop gets its code, or turn the translation off,
with `JSRuntimeOptions.setLoopCompilationThreshold(long)`. That may be necessary where classes
cannot be defined at run time. The setting also applies to the code of regular expressions.

**From one form to the next.** The simplest loops need no list of steps to begin with. Counted loops
over numbers, array elements, properties or calls of small functions, and `for...of` loops over
numbers start in loops that are part of the engine. Each of those knows one form of loop well and is
ready at once. After two or three milliseconds of work, qjs4j gives such a loop registers and
generated code, too. V8 moves a function from one compiler to the next in the same way.

The first form stays. It runs most of each batch until HotSpot has compiled the new method, and
later the iterations that the generated code leaves over. A loop that registers do not cover never
leaves it. Those are, for example, loops over BigInts, loops that call a getter or a proxy trap, and
loops with `in` or `instanceof`. Calls that need a frame of their own have no generated code either.

**Loops in functions that run often.** The interpreter looks for a faster form of a loop at every
256th jump back, and each call of a function starts to count anew. A function with a loop of 100
iterations would therefore never get there, however often a script calls it. V8 keeps a budget for
each function across its calls. In qjs4j, the regular check for interrupts of the host also notes
which function is running, as a sampling profiler does. The next call of that function tries a
faster form after two iterations. If the loop does well in it, all later calls start that way. A
longer loop without generated code gets to its 256th jump by itself and keeps its start. The same
applies to loops that call functions or update objects. A call that adds up an array of 128 numbers
takes 814 ns that way. The [appendix](#promises-and-short-loops) compares loops of different
lengths.

**Properties in generated code.** By the time a loop gets its code, qjs4j knows which objects it has
met. Their class, their layout and the place of the property are constants in the code. A read is a
comparison and a load then, and four layouts take up to four comparisons. An object with another
layout goes to the property cache. V8 builds the same knowledge into optimized code.

No script runs within a batch, so what an object inherits stays the same. The code looks up an
inherited method once per batch. After that, it only checks that the next object has the same layout
and the same prototype. If the loop itself assigns a property of that name, each iteration looks it
up.

The same applies to built-in functions that run no script on primitive operands, such as `toFixed`,
`parseInt` or `slice`. By the time a loop gets its code, qjs4j knows which one it calls. The code
compares the function once more and calls it directly. If all of these calls went through one method
of the engine, HotSpot could not tell which function comes next, and would neither make it a part of
the loop nor avoid the array for its arguments.

Whatever a batch does only once is outside of the loop: the code saves its registers, finds the
method and starts the iteration again. Inside of the loop, HotSpot would keep registers of the
processor free for the search in every iteration. For the same reason, the generated code decides
itself how to read an element, before it calls a method that all loops share. HotSpot records for
each method which way its branches go. In a shared method, one loop over numbers makes all other
loops carry the code that creates an object for a number.

**Regular expressions.** The loop calls `test` with the pattern `/^[a-z]+\d+$/` on eight short strings, five of
which match. A call took 162 ns in QuickJS, 14.8 ns in qjs4j and 10.6 ns in V8.
qjs4j took 0.09× QuickJS's time.

qjs4j decodes the bytecode of a pattern when the pattern first runs. A greedy loop over one character, such as
`[a-z]+` or `.*`, becomes a single scan with one backtracking entry at most. If the rest of the pattern cannot
start with a character of the scan, giving characters back is pointless and qjs4j does not try. In the pattern
above, no character that `[a-z]+` gives back is a digit. A search also skips positions where no match can start,
and tries a pattern that begins with `^` only once.

After about a millisecond of work, a pattern gets JVM bytecode of its own. Until then, the matcher reads one
instruction of the pattern after another, finds its operation and looks up the characters that it accepts. In the
generated code an instruction is a few comparisons with constants, and HotSpot compiles the code with a profile that no
other pattern shares. V8 compiles a pattern to machine code for the same reasons.

The code has one of two forms. If the instructions of a pattern follow one another, as in `/(\d{4})-(\d{2})-(\d{2})/`,
its positions, its captures and what is left for another try are local variables. A match then creates nothing but its
result. A pattern with alternatives, lazy repetitions, lookarounds, back references or the flag `u` keeps its captures
and a backtracking stack in an object. The [appendix](#regular-expression-execution) compares patterns of both kinds with
and without generated code.

`test` and `exec` leave a record of the last match, where `RegExp.$1` finds it. Without the flags `g` and `y`, they
change nothing else. A loop on registers can therefore call them ahead. It keeps the record of the last complete
iteration and puts it back if the interpreter has to repeat one.

A match produces offsets into the subject. `test`, `search`, `split`, `replace` and a global `match` use the offsets
directly. The result array of `exec` and the values of `RegExp.$1` to `RegExp.$9` are built only when a script asks
for them. Objects with the same source and flags share the compiled pattern, so a literal in a function that runs
many times is compiled once.

Matching a date with three capture groups and reading one of them took 366 ns in QuickJS, 50.5 ns in qjs4j and 35.5 ns in V8.
Replacing every `a` in a 100-character string took 925 ns, 415 ns and 94.4 ns, respectively.

**Element searches.** The loop calls `indexOf` on an array of 1,000 integers and finds one of the last two.
A call took 1.89 µs in QuickJS, 216 ns in qjs4j and 84.1 ns in V8.
qjs4j took 0.11× QuickJS's time.

`indexOf`, `lastIndexOf` and `includes` check once how the array stores its elements and what type the wanted
value has. Each combination has its own loop, which compares stored values directly and creates no objects. An array
that has only held numbers cannot contain a string, so qjs4j reports a string as missing without reading an element.
In a typed array, one comparison covers eight bytes, or eight elements of a `Uint8Array`.
Elements with a getter, frozen arrays, arrays that inherit indexed elements and typed arrays on a
`SharedArrayBuffer` need the generic algorithm, which reads one element at a time.

**Array creation.** The loop creates `[i, i + 1, i + 2]` and stores it in a 16-slot array.
An iteration took 104 ns in QuickJS, 9.67 ns in qjs4j and 4.54 ns in V8.
qjs4j took 0.09× QuickJS's time.

qjs4j evaluates the elements first and then creates the array from all of them in one step. The array gets storage of
exactly the right size, and an array of numbers stores them unboxed. This covers the leading elements of a literal, up
to 32. The elements after a hole or a spread are added one at a time, as are those from a call onwards when three or
more elements come before it. That way, a recursive call inside a literal does not reduce the depth a script can reach.

Rest parameters, `Object.entries` and the entries of a `Map` or an array also create their arrays in one step. In a hot
loop, the elements go from the registers straight into the storage of the array.

**Objects in hot loops.** The loop creates `{ a: i, b: i }`, deletes `a` and stores the object in a 16-slot array. An
iteration took 136 ns in QuickJS, 6.89 ns in qjs4j and 81.3 ns in V8. qjs4j took 0.05× QuickJS's time.

In a hot loop, a new object is a list of registers with names until something needs the object
itself. To assign or delete one of its properties only changes the list. Where the object leaves the
iteration, for example into an array, qjs4j creates it once, with its final layout and storage of
exactly the right size. An object that stays in its iteration is never created. V8 does the same by
escape analysis. This covers object and array literals, properties that are added one at a time,
instances of classes, and objects that a function takes or returns. Where two paths meet and only
one of them has created an object, or the two objects differ in their properties, each path creates
its own object just before.

A loop can also store into objects that exist already. This covers the elements of an array, the
values of properties that an object has, `push`, and `set` and `add` of a `Map` or a `Set`. Each
iteration first checks that all of its stores will succeed. It makes them together at its end. Only
a property of one object that the loop updates again and again gets a register of its own. If a
check fails, the interpreter runs the iteration from the start, so nothing is stored twice. Adding a
property to an object that exists already or deleting one, and calling a setter, need the
interpreter.

We measured more loops separately. Each case ran alone in a fresh process, three times per engine,
and the table shows the median time of an iteration.

| Loop | QuickJS | qjs4j |
|---|--:|--:|
| `const o = { a: i, b: i }; delete o.a; h[k] = o` | 133 ns | 6.7 ns |
| `h[k] = { x: i, y: i }` | 114 ns | 6.9 ns |
| `const o = {}; o.a = i; o.b = i; o.c = i; h[k] = o` | 168 ns | 7.5 ns |
| `h[k] = [i, i + 1, i + 2]` | 104 ns | 9.8 ns |
| `h[k] = { id: i, pos: { x: i, y: 1 }, tags: ['a', 'b'] }` | 362 ns | 18.3 ns |
| `const p = { x: i, y: 2 }; p.x += 1; s += p.x * p.y` | 133 ns | 0.3 ns |
| `s += sum(make(i, 2))`, an object that one function returns and another takes | 147 ns | 0.3 ns |
| `rows[i & 7].n++` | 17.6 ns | 4.2 ns |
| `o.x = i; o.y += i & 1` | 20.6 ns | 0.3 ns |
| `a[k] = words[j]`, strings | 20.5 ns | 2.3 ns |
| `a.push({ id: i })`, up to 1,000 elements | 120 ns | 103 ns |
| `m.set(k, (m.get(k) \|\| 0) + 1)`, string keys | 61.1 ns | 15.4 ns |
| `u.add(words[i & 7])` | 34.5 ns | 3.6 ns |
| `h[k] = { ...o, d: i }`, three properties | 259 ns | 8.6 ns |

**Closures.** The loop creates `() => i` and stores the last 16 of these functions in an array. An
iteration took 170 ns in QuickJS, 20.3 ns in qjs4j and 5.12 ns in V8. qjs4j took 0.12× QuickJS's
time.

What all closures of a function have in common, such as its code, name and number of parameters,
exists once. A closure has only its captured variables, its `this` and its own properties. V8
divides functions in the same way. An arrow function that captures one number takes about 210 bytes,
which includes the variable and the number.

In a hot loop, a closure is a list of registers until something needs the function itself. The
registers hold the variables of the iteration that it captures. A call of such a closure continues
in its code, and reads or assigns those registers. A counter that a loop creates, calls and drops is
therefore never created. V8 gets the same effect by inlining and escape analysis. Where a closure
leaves the iteration, for example into an array, qjs4j copies a model of it. The model has
everything that is the same in each iteration, so only the variables of the iteration are left to
add.

Each iteration has variables of its own, as the language requires, and closures that capture the
same variable share it. If an iteration changes a variable after a function that captures it has
gone into an array or an object, the interpreter runs that iteration. The interpreter also creates
classes, methods of object literals, generator functions, functions that call `eval`, closures in
the methods of a class with private names, and arrow functions in a constructor that use `this`.

We measured more loops separately. Each case ran alone in a fresh process, three times
per engine, and the table shows the median time of an iteration. The interpreter runs the last three
loops. The [appendix](#closure-creation) has more measurements.

| Loop | QuickJS | qjs4j |
|---|--:|--:|
| `h[k] = () => i` | 169 ns | 19.7 ns |
| `h[k] = () => 7`, which captures nothing | 118 ns | 15.7 ns |
| `h[k] = function () { return i; }` | 210 ns | 24.1 ns |
| `h[k] = async () => i` | 166 ns | 19.6 ns |
| `h[k] = make(i)` with `(k) => () => k` | 182 ns | 19.6 ns |
| `h[k] = o.on(i)`, a method that returns `() => this.x + k` | 213 ns | 20.4 ns |
| `h[k] = { get: () => v, set: (x) => { v = x; } }` | 457 ns | 40.9 ns |
| `const f = counter(); f(); s += f()` | 204 ns | 0.1 ns |
| `s += compose((x) => x + i, (x) => x * 2)(3)` | 543 ns | 0.5 ns |
| `s += a.map((x) => x + i)[2]`, three elements | 520 ns | 242 ns |
| `h[k] = { m() { return i; } }` | 269 ns | 197 ns |
| `h[k] = class { m() { return i; } }` | 606 ns | 320 ns |

**Deleted properties.** An object that loses a property gets the layout of an object that never had it. Such objects
share their layout, so reading their other properties is as fast as before. qjs4j remembers where each deletion led, and
the next object with the same layout gets there in one step. An object that keeps losing different properties is
probably a dictionary. It gets a layout of its own with a hash table. We measured these cases like the loops above.

| Operation | QuickJS | qjs4j |
|---|--:|--:|
| `s += o.c`, an object that has lost `a` | 19.5 ns | 1.1 ns |
| `delete o.a; o.a = i` | 87.4 ns | 54.2 ns |
| `delete o.z`, which `o` does not have | 25.0 ns | 44.4 ns |
| `d[k1] = i; delete d[k2]; s += d[k1]`, 500 string keys | 101 ns | 261 ns |
| `Object.keys(o)` after a deletion | 266 ns | 7.0 ns |
| `JSON.stringify(o)` after a deletion | 775 ns | 182 ns |

**Copies and lists of properties.** The loop stores `{ ...o }` in a 16-slot array, where `o` has
four properties. A copy took 302 ns in QuickJS, 7.64 ns in qjs4j and 8.14 ns in V8. qjs4j took 0.03×
QuickJS's time. `Object.keys` of an object with eight properties took 505 ns in QuickJS, 8.89 ns in
qjs4j and 5.46 ns in V8.

The layout of an object has the names and the attributes of its properties, and objects that are
built in the same way share it. It is therefore the place to remember what a copy or a list needs. A
layout keeps the list of its enumerable properties in the order in which a script sees them. For the
layout of a target, it also keeps the layout that the target has after the copy, and the place of
each value. V8 has both in its maps, as the enum cache and as side-step transitions. The first copy
and the first list of a layout do without them, because many layouts never see a second one.

A copy then takes over a layout and copies an array of references. If `o` is an ordinary object,
`{ ...o }` has the same layout as `o`, so a loop that has met one of them knows the other one, too.
An object with more than 64 properties has a layout of its own, and so has each of its copies. Rest
patterns, `Object.assign`, `Object.values`, `Object.entries`, `for...in` and `JSON.stringify` use
the lists as well. If a getter, a proxy or an array index is involved, qjs4j goes through the
properties one by one, as the specification does. The same applies to `Object.assign` if the target
inherits a setter or a read-only property with one of the names.

In a hot loop, a literal with copies is a list of names, values and sources until something needs
the object. The object then starts with all of its properties and with storage of the right size, so
`{ ...state, count: state.count + 1 }` creates one object and one array. The layouts that the loop
has met are constants in its code. For up to twelve properties, the code moves each value without a
loop or a call. `Object.keys`, `Object.values` and `Object.entries` are steps of such a loop, too.
Stores into other objects wait for the end of an iteration. A copy therefore checks that none of
them changes its source, and leaves the iteration to the interpreter otherwise.

We measured other uses separately. Each case ran alone in a fresh process, three times per engine,
and the table shows the median time of an iteration. The interpreter runs the loops with a computed
name, `Object.assign`, `for...in` and `JSON.stringify`.

| Code | QuickJS | qjs4j | V8 |
|---|--:|--:|--:|
| `state = { ...state, count: state.count + 1 }`, four properties | 309 ns | 10.8 ns | 6.1 ns |
| `h[k] = { ...a, ...b, d: i }`, two properties each | 372 ns | 9.3 ns | 22.0 ns |
| `const { a, ...rest } = o; h[k] = rest`, four properties | 348 ns | 7.2 ns | 35.6 ns |
| `h[k] = { ...list[i & 3], d: i }`, four layouts | 230 ns | 11.0 ns | 9.4 ns |
| `list.map((o) => ({ ...o, seen: true }))`, per element | 303 ns | 12.3 ns | 6.2 ns |
| `h[k] = { ...o, [name]: i }`, four properties | 357 ns | 158 ns | 85.9 ns |
| `h[k] = Object.assign({}, o)`, four properties | 303 ns | 96.5 ns | 11.4 ns |
| `Object.values(o).length`, eight properties | 505 ns | 23.8 ns | 59.6 ns |
| `Object.entries(o).length`, eight properties | 1.70 µs | 90.9 ns | 209 ns |
| `for (const k in o) s = (s + o[k]) \| 0`, four properties | 313 ns | 349 ns | 4.4 ns |
| `JSON.stringify(o)`, four numbers | 898 ns | 213 ns | 43.9 ns |

The next table shows how the time depends on the number of properties, first for qjs4j and then for
V8. The conditions are the same.

| Operation | 4 | 16 | 64 | 100 | 1,000 |
|---|--:|--:|--:|--:|--:|
| `{ ...o }` | 7.8 ns / 8.4 ns | 12.3 ns / 16.7 ns | 15.2 ns / 50.3 ns | 55.3 ns / 83.0 ns | 382 ns / 115.0 µs |
| `Object.keys(o)` | 11.9 ns / 4.7 ns | 12.7 ns / 7.4 ns | 15.6 ns / 20.3 ns | 17.4 ns / 30.3 ns | 100 ns / 11.5 µs |
| `Object.assign({}, o)` | 98.1 ns / 11.4 ns | 121 ns / 114 ns | 110 ns / 1.05 µs | 140 ns / 1.67 µs | 468 ns / 129.0 µs |
| `const { key0, ...rest } = o` | 7.4 ns / 35.2 ns | 38.4 ns / 170 ns | 108 ns / 922 ns | 326 ns / 1.66 µs | 3.37 µs / 117.0 µs |

V8 keeps a large object in a dictionary, which has no layout to share or to remember anything. That
happens earlier if a script adds the properties one by one under computed names. A copy of such an
object with 100 properties took 55.9 ns in qjs4j and 1.50 µs in V8, and its list of names 18.5 ns
and 867 ns.

**Instance creation.** The loop creates `new Point(i, i)`, whose constructor stores two fields, and
keeps the last 16 instances. An iteration took 142 ns in QuickJS, 6.65 ns in qjs4j and 3.25 ns in
V8. Creating `new Point3(i, i, i)`, whose constructor calls `super(x, y)`, took 230 ns, 6.84 ns and
3.64 ns, respectively. qjs4j took 0.05× QuickJS's time for the class and 0.03× for the subclass.

In a hot loop, the code of a constructor becomes a part of the loop, as does the code of the
constructors that it reaches through `super`. The new object is a list of registers, which the
constructor fills. A method that the loop calls on the object continues with these registers. The
object comes into being once, with its final layout and storage of exactly the right size, and only
if something needs the object itself. V8 gets the same effect by inlining and escape analysis. A
constructor can compute, branch, loop, call functions, read `new.target` and return another object.
Class fields, private fields and parameter defaults are covered as well.

Before each batch, qjs4j checks that the classes still inherit from each other and that the
prototype chain has the same properties as before. The interpreter runs the iterations in which a
constructor throws, reaches a setter or a read-only property of its class, or creates an arrow
function that uses `this`. It also creates subclasses of built-in constructors such as `Error` and
`Map`.

Outside of hot loops, qjs4j decodes a constructor that only stores values once, together with its
parents, and records which argument or literal each property gets. It then creates an instance in
one step as well. Other constructors need ordinary calls there, and so do the first two instances of
a class.

We measured more constructors separately. Each case ran alone in a fresh process,
three times per engine, and the table shows the median time of an iteration. The interpreter runs the
last three loops. The [appendix](#object-construction) has more measurements.

| Constructor or loop | QuickJS | qjs4j |
|---|--:|--:|
| A class with two fields | 139 ns | 6.7 ns |
| A subclass that calls `super(x, y)` | 220 ns | 7.1 ns |
| A third level of inheritance | 337 ns | 7.4 ns |
| A subclass without a constructor | 160 ns | 6.9 ns |
| Class fields, `a = 1; b = 2; c = null` | 203 ns | 5.8 ns |
| A private field | 146 ns | 6.5 ns |
| Parameter defaults, `x = 0, y = 0` | 150 ns | 6.8 ns |
| An empty array and an empty object | 235 ns | 15.2 ns |
| `function` with `new` | 136 ns | 6.9 ns |
| A sum, `this.sum = x + y` | 184 ns | 9.1 ns |
| A type check, a condition and a loop | 251 ns | 8.9 ns |
| A property that only some instances get | 138 ns | 8.5 ns |
| `h[k] = i & 1 ? new Point(i, 1) : null` | 82.0 ns | 5.5 ns |
| `s += new Point(i, 1).sum()` | 165 ns | 0.4 ns |
| `p = p.plus(d)`, which returns a new `Point` | 163 ns | 9.7 ns |
| `s += new Temp(i).f`, a getter | 171 ns | 170 ns |
| A subclass of `Error` | 1.17 µs | 642 ns |
| A subclass of `Map` | 185 ns | 199 ns |

**Callbacks of built-in functions.** The loop of `reduce` is part of the engine, and its callback is
a function of the script. An ordinary call for each element takes 60 to 80 ns, much more than most
callbacks need for their work. After some 13,000 calls of a short callback, qjs4j therefore
describes the loop of the built-in in bytecode, as if a script had written it, and makes the code of
the callback a part of it. The loop then runs on registers and gets generated code like the other
loops. V8's optimizing compiler inlines a callback into the loop of a built-in in the same way.

Adding up 1,000 numbers with `reduce` took 20.20 µs in QuickJS, 583 ns in qjs4j and 293 ns in V8.
Adding them to a captured variable with `forEach` took 23.27 µs, 593 ns and 6.82 µs, and doubling
them with `map` 31.25 µs, 1.66 µs and 1.47 µs. Filtering them and retaining half took 28.46 µs in
QuickJS, 1.99 µs in qjs4j and 1.04 µs in V8. Grouping them with `Map.groupBy` and `v => v & 7` took
44.09 µs in QuickJS, 14.72 µs in qjs4j and 11.88 µs in V8.

This covers `forEach`, `map`, `filter`, `reduce`, `reduceRight`, `some`, `every` and the `find`
methods of arrays and typed arrays, `forEach` of maps and sets, `Map.groupBy` and `Array.from` with
a function. The callback can use its index, the array, `this`, rest parameters and captured
variables. The section on functions that a loop calls describes what else it can do. An array with
two elements is long enough.

The loop in the engine stays. It handles an element that the registers do not cover, for example a
hole, an element with a getter or one for which the callback throws. Nothing of that iteration has
happened yet, so the ordinary call repeats nothing. After it, the generated code goes on with the
next element. A callback that keeps needing the engine gets ordinary calls again.

`map` and `filter` collect up to 1,024 results before they put them into the new array. A script
could notice that only if it had supplied the array. With a constructor of its own, each result is
stored at once.

A sort calls its comparator in an order that depends on the results, so it has no such loop. For a
comparator that ends with a subtraction, such as `(a, b) => a - b`, qjs4j computes the operands and
compares them without a call.

We measured more callbacks separately. Each case ran alone in a fresh process, three times per
engine, and the table shows the median time per element.

| Callback | QuickJS | qjs4j |
|---|--:|--:|
| `objects.map((o) => o.v)` | 31.5 ns | 2.6 ns |
| `objects.filter((o) => o.v > 500)` | 29.2 ns | 5.1 ns |
| `array.map((v) => ({ v }))` | 120 ns | 9.7 ns |
| `words.map((w) => w + '!')` | 63.2 ns | 26.7 ns |
| `array.reduce((a, v) => (v > a ? v : a), 0)` | 21.9 ns | 0.7 ns |
| `array.reduce((a, v, i) => a + v * i, 0)` | 22.4 ns | 0.9 ns |
| `array.findIndex((v) => v === 990)` | 11.8 ns | 0.7 ns |
| `objects.every((o) => o.v >= 0)` | 21.7 ns | 1.9 ns |
| `typed.map((v) => v * 2)`, a `Float64Array` | 20.5 ns | 1.7 ns |
| `Array.from(set, (v) => v * 2)` | 26.6 ns | 8.1 ns |
| `map.forEach((v, k) => …)` | 21.9 ns | 5.6 ns |
| `four.map((v) => v + 1)`, an array with four elements | 137 ns | 64.7 ns |

**Promises.** The loop calls `p = p.then(f)` 1,000 times. The jobs that follow call `f`, which adds
one, and settle one promise after the other. The call of `then` and its job together took 663 ns in
QuickJS, 25.2 ns in qjs4j and 12.6 ns in V8. qjs4j took 0.04× QuickJS's time.

According to the specification, `then` reads `constructor` and `Symbol.species` to find a
constructor, and calls it with a function that receives two others. If all of them are the realm's
own, no script can tell whether that happens. qjs4j then creates only the promise. Before it does
so, it checks that the two properties are still the original ones, which takes a few comparisons. V8
has a flag for the same purpose, and a change of one of the properties clears it. `slice`, `map` and
the other methods that create an array make the same check.

`then` creates two objects. One is the new promise. The other holds the handlers and waits for the
old promise, and it is also the job that calls one of them later. Jobs that are added while other
jobs run, which is nearly all of them, go to a queue that needs no lock.

In a loop with generated code, `then` is a step like the creation of an object. The step creates the
promise. The old promise learns of it at the end of the iteration, when nothing can fail any more.

A chain leads to many jobs in a row that call the same function. After eight of them, qjs4j treats
the queue as the source of a loop and makes the handler a part of its code, as it does with the
callback of `reduce`. Closures of the same code can share such a loop if they have captured no
variables. If a handler throws, or returns a promise or another object with a method `then`, an
ordinary call handles that job.

The table shows other ways to use promises. Each case ran alone in a fresh process, three times per
engine. The times are medians per handler, or per element or `await` where noted.

| Code | QuickJS | qjs4j | V8 |
|---|--:|--:|--:|
| `p = p.then(f).then(g)`, two handlers in turn | 654 ns | 52.9 ns | 12.2 ns |
| `p = p.then((v) => (v + i) \| 0)`, a new closure each time | 812 ns | 103 ns | 15.6 ns |
| `p = p.then((v) => ({ n: v.n + 1 }))` | 883 ns | 60.1 ns | 19.8 ns |
| `settled.then(f)`, where `f` adds to a captured variable | 661 ns | 23.9 ns | 15.4 ns |
| `p = p.then(f).catch(g)`, where `f` throws | 655 ns | 262 ns | 62.5 ns |
| `new Promise((resolve) => resolve(i)).then(f)` | 1.25 µs | 391 ns | 28.1 ns |
| `await Promise.all(eight)`, per element | 1.51 µs | 156 ns | 45.4 ns |
| `await i`, a number | 738 ns | 70.5 ns | 16.6 ns |
| `await g(i)`, an async function | 786 ns | 149 ns | 13.3 ns |

**Code from strings.** The loop calls `(0, eval)` with 16 short expressions in turn, such as `'3 + 2 * 4'`.
A call took 1.63 µs in QuickJS, 290 ns in qjs4j and 169 ns in V8.
qjs4j took 0.18× QuickJS's time.

When a source comes back, qjs4j keeps its compiled code, as V8 does, so this loop parses and compiles each
expression only twice. This covers scripts that the host evaluates, direct and indirect `eval`, and the `Function`
constructors. Every evaluation runs a function of its own on the shared code, so no evaluation sees the objects of
another. A context keeps up to 128 sources with 131,072 characters in total and drops those not used lately. The code
of a direct `eval` belongs to its place in the calling function. Code with a tagged template is compiled each time,
because each evaluation needs a new strings array.

QuickJS compiles the source on every call. When a source is new, qjs4j parses it once, to find the names it declares
and to compile it. We measured these cases separately. Each case ran alone in a fresh process, three
times per engine, and the table shows the median.

| Code | QuickJS | qjs4j |
|---|--:|--:|
| Indirect `eval`, one of 16 expressions | 1.59 µs | 248 ns |
| Indirect `eval`, a new expression each time | 1.65 µs | 866 ns |
| Indirect `eval`, a new 9-line function each time | 17.53 µs | 8.94 µs |
| Direct `eval` in a function, the same expression | 1.89 µs | 563 ns |
| Direct `eval` in a function, a new expression each time | 2.28 µs | 1.50 µs |
| `new Function('a', 'b', 'return a + b')` and a call | 3.61 µs | 316 ns |
| `new Function`, a new body each time, and a call | 3.53 µs | 1.53 µs |

**Conditional updates.** The `instanceof` loop alternates between subclass instances and
plain objects, incrementing a counter on a match. Each iteration took 31.5 ns in QuickJS, 7.42 ns in qjs4j and 1.55 ns in V8.
When a comparison controls a numeric update, qjs4j can read the fixed operand once per
batch and keep the counter and result in registers. This applies to strict equality,
numeric comparisons and `instanceof` on dense array elements. A proxy trap, custom
`Symbol.hasInstance` or observable conversion requires ordinary interpreter dispatch.

**Property reads.** The loop read `objects[i & 7].x` from eight objects with the same shape.
An iteration took 20.0 ns in QuickJS, 1.12 ns in qjs4j and 0.46 ns in V8.
With four different shapes, the loop read `objects[i & 3].x` and took
19.6 ns, 1.18 ns and 0.88 ns, respectively.
qjs4j took 0.06× QuickJS's time for the single shape and 0.06× for four shapes.

**Getters.** Reading `o.value` through a getter took 33.5 ns in QuickJS, 12.1 ns in qjs4j and 6.06 ns in V8.
The getter returns `this.v` from one of four objects selected by the loop index.

**Strings and numbers.** The loop calls `String(i)` on successive integers and adds each string's
length to a running total. An iteration took 56.9 ns in QuickJS, 8.23 ns in qjs4j and 11.2 ns in V8.
qjs4j took 0.14× QuickJS's time. The template literal with two integer substitutions took 153 ns, 34.9 ns and 8.00 ns,
respectively, and appending two characters to a string of up to 2 KB took 64.7 ns, 14.8 ns and 2.15 ns.

In a hot loop, concatenations, template literals and calls of `String`, `Number` and `Boolean` run on registers.
A loop counter or the result of arithmetic stays unboxed, and its digits go straight into the string. Whether `+` adds
or concatenates depends on its operands. The interpreter records which additions have joined strings, so the plan of a
loop starts with the right operation, as in V8. An object converts with its own methods, which needs the interpreter.

A number with a fraction prints as the shortest decimal that reads back as the same number. qjs4j finds it with three
128-bit multiplications, using the Schubfach algorithm. The integers from 0 to 1,023 share their strings.

We measured more cases separately. Each case ran alone in a fresh process, three times per engine, and
the table shows the median time of an iteration.

| Code | QuickJS | qjs4j |
|---|--:|--:|
| `String(i)` | 53.4 ns | 8.2 ns |
| `String(i * 0.37)` | 177 ns | 32.7 ns |
| `i.toString(16)` | 55.0 ns | 12.3 ns |
| `'key' + i` | 81.7 ns | 20.2 ns |
| `i + 'px'` | 60.5 ns | 14.5 ns |
| `'id-' + i + '-' + (i & 7)` | 140 ns | 35.1 ns |
| `` `${a}:${b}` ``, two strings | 93.7 ns | 41.4 ns |
| `a + b`, two strings | 59.8 ns | 21.5 ns |
| `text += i + ','`, up to 256 numbers | 111 ns | 27.4 ns |
| `text += 'x'`, up to 100,000 characters | 80.8 ns | 14.6 ns |
| `map.get('k' + i)` | 99.6 ns | 13.3 ns |
| `object['k' + i]` | 90.5 ns | 19.1 ns |
| `a.join(',')`, 100 numbers with fractions | 17.05 µs | 3.83 µs |
| `JSON.stringify(a)`, 100 integers | 7.98 µs | 2.04 µs |
| `pad(i)`, a script function that returns a string | 90.9 ns | 5.8 ns |

**Number formatting.** Each iteration called `(i * 0.37).toFixed(2)` and added the length of the
resulting string to a running total. It took 83.3 ns in QuickJS, 18.2 ns in qjs4j and 43.6 ns in V8.
qjs4j took 0.22× QuickJS's time.

The number of digits is known in advance, so qjs4j writes them into an array of the right length
from the end, two at a time. Leading zeros are digits like the others.

**Integer arithmetic.** Each iteration combined a multiplication, a signed right shift
and a bitwise XOR with a running sum. The loop took 19.4 ns in QuickJS, 0.33 ns in qjs4j and 0.29 ns in V8
per iteration.

**Math functions.** The loop added `Math.floor(Math.sqrt(i))` to a running sum. Each iteration
took 34.8 ns in QuickJS, 4.82 ns in qjs4j and 0.61 ns in V8. qjs4j took 0.14× QuickJS's time.

**BigInt arithmetic.** The loop multiplied a BigInt by three, added one and took the remainder
modulo 1,000,003. An iteration took 21.3 ns in QuickJS, 9.19 ns in qjs4j and 5.14 ns in V8.
For a counted loop that assigns an arithmetic or bitwise expression to a local variable,
qjs4j can keep signed 32-bit BigInts in primitive registers for up to 256 iterations.
If an intermediate result exceeds that range or a divisor is zero, the interpreter resumes
at the first unfinished iteration to perform exact arithmetic or raise the exception.

**Object.fromEntries.** Creating an object from eight key-value pairs took
740 ns in QuickJS, 241 ns in qjs4j and 272 ns in V8 per object.

**Object destructuring.** Binding `x` and `y` with `const { x, y } = objects[i & 7]` took
36.6 ns in QuickJS, 1.58 ns in qjs4j and 0.55 ns in V8 per object.

**Iteration.** The loop visits the 1,000 entries of a `Map` with `for (const [k, v] of m)` and adds the keys and the values.
A pass took 218.68 µs in QuickJS, 5.12 µs in qjs4j and 5.39 µs in V8. qjs4j took 0.02× QuickJS's time.
Iterating over the elements of an array with 1,000 numbers took 16.70 µs, 895 ns and 334 ns, respectively.

In a hot `for...of` loop over an array, a typed array, a `Map`, a `Set` or a string, qjs4j reads up
to 256 values ahead. It takes them straight from the storage of the collection, without a call of
`next` and without result objects. If the loop only calculates with the values, an array of numbers
gives them without an object for each one. The body runs on registers, where nothing can change the
collection, so these are the values that the iterator would have given. An entry of a `Map` is a key
and a value in two registers. The array around them exists only if the body uses it as a whole.

If an element is a hole or has a getter, or if an iteration needs something that the registers do not cover, the
interpreter takes over at that point and the next iterations run on registers again. An iterator that a script
implements needs a call for every value. For a loop over a generator, qjs4j can run the generator and the loop body
together. Each value then took 28.7 ns in QuickJS, 6.29 ns in qjs4j and 8.33 ns in V8, including the loop and the addition.

We measured more loops separately. Each case ran alone in a fresh process, three times per engine, and the
table shows the median time per value. A loop that has the JVM to itself can be faster than in the main comparison, where all 84 operations
share one.

| Loop | QuickJS | qjs4j |
|---|--:|--:|
| `for (const [k, v] of map)` | 244 ns | 5.7 ns |
| `for (const v of map.values())` | 14.9 ns | 5.8 ns |
| `for (const v of set)` | 14.9 ns | 5.5 ns |
| `for (const [i, v] of array.entries())` | 228 ns | 5.9 ns |
| `for (const [a, b] of pairs)`, an array of arrays | 138 ns | 4.3 ns |
| `for (const o of objects) s += o.v` | 18.4 ns | 4.4 ns |
| `for (const v of typed)`, a `Float64Array` | 14.8 ns | 5.2 ns |
| `for (const c of text) if (c === 'c') s++` | 40.4 ns | 4.3 ns |
| `for (const v of array) copy.push(v)` | 27.6 ns | 10.1 ns |

**Array patterns and spread.** Swapping two variables with `[x, y] = [y, x]` took 225 ns in QuickJS, 0.09 ns in qjs4j and 0.27 ns in V8.
qjs4j took less than 0.001× QuickJS's time.

The language defines an array pattern in terms of an iterator: the pattern creates one, calls `next` for each element
and closes it at the end. A script can only notice this after it has replaced the iteration methods of arrays or has
added a `return` method to their iterators. qjs4j checks that this has not happened, like the array iterator protector
of V8, and then reads the elements directly. In a hot loop, an array literal that is only taken apart is never created.
Its elements stay in registers, and a swap only moves values between them.

A spread of an ordinary array copies its storage under the same condition. `[...a]` with 1,000
numbers took 9.56 µs in QuickJS, 477 ns in qjs4j and 77.6 ns in V8. Spreading a `Set` or a string,
`Array.from` and the `Set` constructor take their values in batches, and a batch goes into the new
array as a block, too.

For a short array, qjs4j can read the elements into registers at the spread expression.
The loop checks the array's length and iterator even when earlier assignments supplied
every element. Reads at known indices can take the most recent value directly from its
register. A possible alias, a hole or an accessor can require ordinary iteration.
Updating a pair and calling `add(...pair)` took 309 ns in QuickJS, 0.85 ns in qjs4j and 7.97 ns in V8.

We measured these cases like the loops above. The first table shows the time per pattern, the second one the time per
element. The interpreter runs the patterns with a rest element and on a string.

| Pattern | QuickJS | qjs4j |
|---|--:|--:|
| `[x, y] = [y, x]` | 256 ns | 0.1 ns |
| `const [a, b] = pair` | 180 ns | 1.8 ns |
| `const [a = 1] = list` | 172 ns | 5.5 ns |
| `const [a, ...rest] = list` | 366 ns | 332 ns |
| `f(pair)` with `function f([a, b])` | 179 ns | 1.9 ns |
| `const [a, b] = text`, a string | 223 ns | 267 ns |

| Copy of 1,000 elements | QuickJS | qjs4j |
|---|--:|--:|
| `[...array]` | 9.7 ns | 0.6 ns |
| `[...set]` | 14.8 ns | 4.6 ns |
| `Array.from(set)` | 15.8 ns | 5.0 ns |

**Global and closure variables.** The loop runs `g = (g + i) | 0` on a global declared with `var`.
An iteration took 15.5 ns in QuickJS, 0.35 ns in qjs4j and 6.72 ns in V8.
qjs4j took 0.02× QuickJS's time. The same loop on a closure variable
took 15.3 ns, 0.34 ns and 6.75 ns, respectively.

A hot loop keeps the globals and closure variables that it assigns in registers, like its locals.
qjs4j loads them at the start of a batch of iterations and stores them once at its end. No script
runs in between, so none can see an older value. This covers `var` and `let`, several variables in
one loop, strings and other values, and assignments behind a condition. A global declared with `var`
is also a property of the global object. When a loop reads a property that could be a global it
assigns, qjs4j first checks that the object is not the global object. A constant, a read-only global
and one with a setter need the interpreter.

**Loop forms.** The fastest loops have the form `for (let i = 0; i < n; i++)` with a local variable as their limit.
Loops with another test or step also run on registers, for example `i < a.length`, `i += 2`, `while` or a global
counter. The test and the step are then operations like those of the body. qjs4j reads a value that cannot change
within a batch, such as the length of an array, only once. V8's optimizing compilers do the same.

A `for...of` loop over a built-in collection runs on registers too, as the section on iteration describes. The
interpreter runs `do`…`while` and a loop that contains another loop. Whether it runs other loops depends on what their
bodies do, as the other sections describe.

We measured more loops separately. Each case ran alone in a fresh process, three times per engine, and
the table shows the median time of an iteration.

| Loop | QuickJS | qjs4j |
|---|--:|--:|
| `g += i`, a global `var` | 18.3 ns | 0.3 ns |
| `g += i`, a global `let` | 18.3 ns | 0.3 ns |
| `g++` | 11.3 ns | < 0.1 ns |
| `g += i; count++`, two globals | 21.2 ns | 0.3 ns |
| `last = names[i & 7]`, a string in a global | 15.7 ns | 0.5 ns |
| `g += rows[i & 7].g` | 19.2 ns | 1.2 ns |
| `if (v > max) max = v`, a global | 18.4 ns | 0.6 ns |
| `c += i; k++`, two closure variables | 18.4 ns | 0.3 ns |
| `for (g = 0; g < n; g++)`, a global counter | 15.5 ns | 0.3 ns |
| `for (let i = 0; i < 1000; i++)` | 12.9 ns | 0.4 ns |
| `for (let i = 0; i < a.length; i++) s += a[i]` | 17.0 ns | 0.7 ns |
| `for (let i = 0; i < n; i += 2)` | 19.4 ns | 0.3 ns |
| `while (i < n)` | 17.0 ns | 0.3 ns |
| `g += twice(i)`, a script function | 27.9 ns | 0.3 ns |

**Functions that a loop calls.** The loop calls `count(i, i, i)`, which returns the length of its rest parameter.
An iteration took 111 ns in QuickJS, 0.05 ns in qjs4j and 0.31 ns in V8.
qjs4j took less than 0.001× QuickJS's time.

When a hot loop calls a script function, qjs4j makes the code of the function a part of the loop, as
the optimizing compilers of V8 do. The arguments are in registers already, so the call needs no
frame. The array of a rest parameter, an `arguments` object and an array that a function only
returns to be taken apart are lists of registers. They become objects only where something uses them
as a whole. A condition on a constant argument is settled in advance, and a loop over the arguments
of a call only repeats its body. The loop with `count(i, i, i)` only adds a constant then. HotSpot
does the work of several iterations at once there, so the time says little about a call. The same is
true of the other times below 0.1 ns in the tables of this analysis.

This covers plain calls, methods, default parameters, patterns, spread arguments and functions that
call others. A closure can change the variables that it has captured. If the loop uses the same
variable, both share one register. Before each batch of iterations, qjs4j checks that the
loop still calls functions with the same code and that their closures share the same variables as
before. When each iteration can call another function, as in `handlers[i & 3](i, 1)`, the iteration
checks the function itself. The functions need the same code then, and may not use variables that
they have captured. A method that all of the objects inherit may do that, because it is the same
function for each of them.

Some calls need a frame of their own: those that throw or call the same function again, and calls of
a function with more than 460 bytes of bytecode. If a loop has not been able to use its registers
for a while, for example because it calls a new callback, qjs4j prepares it again for what it calls
by then.

We measured more calls separately. Each case ran alone in a fresh process, three times per engine, and
the table shows the median time of an iteration.

| Call | QuickJS | qjs4j |
|---|--:|--:|
| `count(i, i, i)` with `(...v) => v.length` | 109 ns | < 0.1 ns |
| `sum(i, 1, 2)` with `for (const v of values) t += v` | 292 ns | 0.4 ns |
| `sum(i, 1, 2)` with `t += arguments[j]` in a loop | 192 ns | 0.3 ns |
| `forward(i, 5, 50)` with `(...args) => clamp(...args)` | 489 ns | 0.4 ns |
| `add(i)` with `(a, b = 2) => a + b` | 37.6 ns | 0.3 ns |
| `clamp(i, 5, 50)`, two conditions | 32.2 ns | 0.3 ns |
| `twice(i)`, which calls another function twice | 72.8 ns | 4.9 ns |
| `tag(i)` with `(a) => 'id-' + a` | 90.7 ns | 9.2 ns |
| `dist(points[i & 7])` with `({ x, y }) => x + y` | 35.1 ns | 1.6 ns |
| `const [a, b] = order(i & 15, 7)`, which returns an array | 275 ns | 0.6 ns |
| `addOuter(i)` with `(v) => { outer += v; }` | 24.9 ns | 0.3 ns |
| `shape.scale(i, 2, 3)`, a method | 38.0 ns | 0.5 ns |
| `shapes[i & 7].scale(i, 2, 3)`, one of eight objects | 43.1 ns | 1.4 ns |
| `handlers[i & 3](i, 1)`, one of four closures | 30.8 ns | 1.9 ns |
| `store(i, i, i)`, which writes to an object | 119 ns | 0.1 ns |

**Calls in counted loops.** For the calls that remain, qjs4j can decode the operand locations once and read the current
values on each iteration. This works for user-defined functions, constructors and native callbacks.
A getter or callback can change the next call target. If a value needs ordinary dispatch, execution
resumes at the first unexecuted instruction so earlier calls are never repeated.

For numeric expressions, qjs4j can inline a JavaScript function whose bytecode uses only supported
arithmetic. A native callback can also supply a guarded implementation for specific operand types.
The VM checks the current function and receiver at each batch boundary. It can forward a written
value only when the writer identifies the matching reader.

**Occasional branches.** A loop that writes to a collection can take an infrequent branch,
for example to replace a full array. The interpreter executes that iteration. If the previous batch
completed 256 iterations or the current one completed at least 32, the VM tries
the optimized loop again at the next backward jump. It checks the receiver and method
again because the branch can change either. Frequent misses leave the interpreter in control.
Growing an array in groups of 1,024 took 31.5 ns in QuickJS, 8.36 ns in qjs4j and 1.70 ns in V8
per append. The [JVM measurements](#array-access-and-arithmetic-in-hot-loops) include the branch and
array allocation.

**Method calls.** The method `calc.add(i)` adds the loop counter to `this.total` and converts the sum
to a signed 32-bit integer. Each call took 30.9 ns in QuickJS, 0.36 ns in qjs4j and 4.80 ns in V8.
Calling a method inherited through three prototypes took 33.1 ns, 1.31 ns and 0.63 ns, respectively.

**Properties that a loop updates.** Each call to `counter.increment()` reads, increments and writes
`this.#count`. The loop adds each result to a running sum and converts it to a signed 32-bit integer
with `| 0`. A call took 36.8 ns in QuickJS, 0.33 ns in qjs4j and 0.77 ns in V8. qjs4j took 0.009×
QuickJS's time.

If a loop assigns a property of an object that stays the same, a hot loop treats the property as a
variable. It loads the value into a register at the start of a batch of iterations and stores it
once at the end. No script runs in between, so none can tell whether the object has had all values
or only the last one. Compilers call this scalar promotion. The number needs no object of its own,
and the garbage collector has nothing to do for a store that does not take place. This works for
public and for private names, in loops, in the methods that they call and in the callbacks of
`forEach` and similar functions.

Two names can stand for the same object. If a loop reads or assigns a property of the same name on
another object, a batch checks once that the two differ. If the other object changes from one
iteration to the next, each iteration checks it. If they turn out to be the same, the object keeps
its property and the loop stores each value. If the property has a setter or is read-only, the
interpreter runs the loop.

A loop that goes from object to object stores each value. `objects[i & 7].y = i` took 16.6 ns in
QuickJS, 4.19 ns in qjs4j and 0.57 ns in V8. qjs4j creates an object for each number there, and V8
stores small integers without one.

We measured more loops separately. Each case ran alone in a fresh process, three times per engine,
and the table shows the median time of an iteration or element.

| Loop | QuickJS | qjs4j | V8 |
|---|--:|--:|--:|
| `s = (s + counter.increment()) \| 0`, a private field | 38.1 ns | 0.4 ns | 0.8 ns |
| `s = (s + meter.add(i & 3)) \| 0`, two private fields | 61.3 ns | 0.4 ns | 0.9 ns |
| `o.x += i & 7` | 16.3 ns | 0.3 ns | 0.7 ns |
| `o.y = i` | 12.2 ns | 0.1 ns | 0.3 ns |
| `for (const v of list) { stats.count++; stats.sum += v; … }` | 29.3 ns | 1.4 ns | 0.8 ns |
| `list.forEach((v) => { stats.count++; stats.sum += v; })` | 27.9 ns | 0.7 ns | 1.0 ns |
| `o.x += 1; s = (s + p.x) \| 0`, two objects | 21.8 ns | 0.1 ns | 0.7 ns |
| `s = (s + counters[i & 7].increment()) \| 0` | 43.0 ns | 5.5 ns | 0.7 ns |
| `list[i & 7].y++` | 17.5 ns | 4.6 ns | 0.6 ns |

**Function calls.** The interpreter reads the argument count once for an ordinary call or
method call. Separate handlers for zero through three arguments each have their own native
call site. This keeps argument loads at fixed offsets and gives C2 a separate type
profile for each argument count.

Computing `fib(20)` recursively took 365.94 µs in QuickJS, 204.26 µs in qjs4j
and 42.07 µs in V8. Each evaluation made 21,891 calls to `fib`. The loop calling
`add(s, i)` took 23.6 ns in QuickJS, 0.35 ns in qjs4j and 4.80 ns in V8 per iteration.
Calling the same function through `add.call(null, s, i)` took 34.1 ns in QuickJS, 6.14 ns in qjs4j and 7.75 ns in V8
in the main comparison.

**Exception handling.** In a `try` block, the loop added two integers and converted the sum to
a 32-bit integer. With no exception, an iteration took 16.5 ns in QuickJS, 0.34 ns in qjs4j and 0.27 ns in V8.
qjs4j took 0.02× QuickJS's time.

In a counted loop on registers, `try` adds no work of its own. A step that would throw stops the iteration before it
changes a local variable. The interpreter repeats the iteration, creates the exception and enters the `catch` or `finally` block.

Creating, throwing and catching an `Error` and reading its message length took
1.00 µs, 248 ns and 619 ns, respectively.

**Allocation.** Creating a closure took 170 ns in QuickJS, 20.3 ns in qjs4j and 5.12 ns in V8.
Creating an object literal took 116 ns, 7.13 ns and 3.09 ns, respectively.

**JSON parsing.** Parsing a 73-character JSON string took 1.44 µs in QuickJS, 471 ns in qjs4j and 233 ns in V8.

**Dates and other built-in constructors.** The loop constructs a Date from a millisecond timestamp
and adds its UTC weekday to a running sum. The entire iteration took 139 ns in QuickJS, 6.62 ns in
qjs4j and 43.4 ns in V8. Formatting the Date as an ISO string and reading one character took 380 ns,
56.8 ns and 341 ns, respectively.

A constructor such as `Date` does no more than create an object, if its arguments convert without
running script. A hot loop on registers can then call it directly. The call needs no argument array,
no frame and no lookup of the prototype, which no script can replace for a built-in constructor.
This covers `Date`, `RegExp`, `Array`, `Number`, `String` and `Boolean` with numbers, strings and
other primitive arguments, and `Map`, `Set`, `WeakMap` and `WeakSet` without elements. The getters
of a Date and most of its conversions to a string read the Date alone, so the loop calls them in the
same way. The interpreter uses the direct form as well.

The table was measured like the one for instances.

| Loop | QuickJS | qjs4j |
|---|--:|--:|
| `h[k] = new Date(i)` | 85.9 ns | 6.4 ns |
| `s += new Date().getTime() > 5 ? 1 : 0` | 133 ns | 25.2 ns |
| `d.getUTCFullYear() * 12 + d.getUTCMonth()` of a new `Date` | 165 ns | 19.1 ns |
| `new Date(text).getTime() % 7`, one of four ISO strings | 219 ns | 113 ns |
| `h[k] = new Map()` | 120 ns | 10.1 ns |
| `const t = new Set(); t.add(i); h[k] = t` | 168 ns | 18.1 ns |
| `h[k] = new Array(8)` | 133 ns | 16.4 ns |
| `h[k] = new RegExp(p[i & 3], 'g')` | 502 ns | 29.3 ns |

A Date stores its timestamp separately from its named properties. The same inline cache that
serves ordinary objects can locate a Date method by checking the receiver’s shape and prototype
chain. It reads the current value at that location. An accessor requires the general lookup.

For a single field, qjs4j computes the weekday from the epoch day, the clock fields from the time
within a day, and the calendar fields from the year and day of year. Local getters apply the time
zone offset in seconds before extracting the field. Formatters and setters can request the full
breakdown in one call. The appendix has [paired measurements](#date-field-access) of the field
access.

**Clock reads.** The loop assigns `Date.now()` to a local variable on every iteration.
Once the loop is hot, qjs4j checks the global binding and the built-in method once per batch
of up to 256 iterations. Each call checks for interruption and reads the system clock.
An iteration took 23.3 ns in QuickJS, 16.1 ns in qjs4j and 23.5 ns in V8.

### qjs4j compared with QuickJS

**Date.now()** had the highest qjs4j-to-QuickJS time ratio.
qjs4j took 16.1 ns per operation, or 0.69× QuickJS's time of 23.3 ns.

qjs4j recorded a lower median than QuickJS on all 84 operations.

| Operation | qjs4j ÷ QuickJS |
|---|--:|
| Array destructuring | < 0.001× |
| Rest parameters | < 0.001× |
| Spread arguments | 0.003× |
| Private field | 0.009× |
| Functions / Method call | 0.01× |
| Function call | 0.01× |
| Integer arithmetic | 0.02× |
| Object.keys | 0.02× |
| try/catch, no throw | 0.02× |
| Global variable read and write | 0.02× |
| Closure variable read and write | 0.02× |
| Loop iteration | 0.02× |
| Map iteration | 0.02× |
| Object spread | 0.03× |
| forEach | 0.03× |
| Float64Array read and write | 0.03× |
| reduce | 0.03× |
| Subclass instance creation | 0.03× |
| Indexed read | 0.03× |
| Uint8Array read and write | 0.04× |
| Promise.then | 0.04× |
| Inherited method call | 0.04× |
| Classes / Method call | 0.04× |
| Object destructuring | 0.04× |
| Indexed write | 0.04× |
| Property addition | 0.04× |
| Instance creation | 0.05× |
| Date construction | 0.05× |
| Spread copy | 0.05× |
| Property deletion | 0.05× |
| map | 0.05× |
| for...of | 0.05× |
| Property read | 0.06× |
| Property read, four shapes | 0.06× |
| Floating-point arithmetic | 0.06× |
| Object literal creation | 0.06× |
| filter | 0.07× |
| switch on strings | 0.08× |
| test | 0.09× |
| Array literal creation | 0.09× |
| charCodeAt | 0.10× |
| await a value | 0.11× |
| Arrays / indexOf | 0.11× |
| Closure creation | 0.12× |
| push and pop | 0.12× |
| slice | 0.13× |
| exec with captures | 0.14× |
| Map get, string keys | 0.14× |
| Math functions | 0.14× |
| Number to string | 0.14× |
| Date formatting | 0.15× |
| Indirect eval | 0.18× |
| Function.prototype.call | 0.18× |
| String to number | 0.18× |
| toUpperCase | 0.19× |
| Spread into characters | 0.21× |
| replace, string pattern | 0.21× |
| Generator | 0.22× |
| Number formatting | 0.22× |
| Template literal | 0.23× |
| Concatenation | 0.23× |
| Proxy get trap | 0.23× |
| instanceof | 0.24× |
| Set from an array | 0.24× |
| Set add and has | 0.25× |
| Computed property read | 0.25× |
| throw and catch an Error | 0.25× |
| Property write | 0.25× |
| Append to a growing array | 0.27× |
| Map set and get | 0.30× |
| JSON.stringify | 0.30× |
| Spread a Set | 0.30× |
| Object.fromEntries | 0.33× |
| JSON.parse | 0.33× |
| Map.groupBy | 0.33× |
| Getter | 0.36× |
| in operator | 0.37× |
| Strings / indexOf | 0.40× |
| split and join | 0.41× |
| BigInt arithmetic | 0.43× |
| Global replace | 0.45× |
| sort | 0.47× |
| Recursive calls, fib(20) | 0.56× |
| Date.now() | 0.69× |

### qjs4j and QuickJS compared with V8

qjs4j recorded lower medians than V8 on the 23 operations below.
QuickJS recorded a lower median than V8 for `Date.now()`.

| Operation | qjs4j ÷ V8 |
|---|--:|
| Closure variable read and write | 0.05× |
| Global variable read and write | 0.05× |
| Function call | 0.07× |
| Functions / Method call | 0.08× |
| Property deletion | 0.08× |
| forEach | 0.09× |
| Spread arguments | 0.11× |
| Rest parameters | 0.14× |
| Date construction | 0.15× |
| Date formatting | 0.17× |
| Array destructuring | 0.32× |
| throw and catch an Error | 0.40× |
| Number formatting | 0.42× |
| Private field | 0.43× |
| Date.now() | 0.69× |
| Number to string | 0.73× |
| Generator | 0.75× |
| Function.prototype.call | 0.79× |
| toUpperCase | 0.80× |
| Object.fromEntries | 0.89× |
| Object spread | 0.94× |
| Map iteration | 0.95× |
| Floating-point arithmetic | 0.98× |

## Reproducing

To run the standard benchmark, use the revisions and JDK listed in the
[test environment](#test-environment). Build the QuickJS executable in a sibling checkout.
Start a separate benchmark process for each round. The standard task uses the script timer
for all engines. The qjs4j measurements above used the separate Java driver described in
[Procedure](#procedure), so the commands below differ in timing and sampling for qjs4j.

```bash
make -C ../quickjs qjs
for round in 1 2 3; do
    ./gradlew --no-daemon --max-workers=1 -Dorg.gradle.jvmargs=-Xmx512m commonOperationsBenchmark \
        --args="--runs=1 --output=build/reports/performance/round-${round}.md"
done
for round in 4 5 6 7 8 9; do
    ./gradlew --no-daemon --max-workers=1 -Dorg.gradle.jvmargs=-Xmx512m commonOperationsBenchmark \
        --args="--engines=qjs4j --runs=1 --output=build/reports/performance/round-${round}.md"
done
```

For each operation, divide the median time for one engine by the median time for the other.
We used unrounded times, so ratios computed from the displayed times may differ slightly.

To reproduce the JVM lifetime comparison, use `744a1ec1` and repeat the first loop above.
For the single-JVM measurement, run
`./gradlew commonOperationsBenchmark --args="--runs=3"`.

By default, the task prints the report and writes it to
`build/reports/performance/common-operations.md`. It fails if engines compute different checksums.
The following options are available through `--args`.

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

The task uses the test JDK (17 by default), a 2 GB heap limit and an 8 MB thread stack.
For comparable measurements, run on AC power and check the variation between runs before
interpreting small differences.

## Limitations

- **These are microbenchmarks.** Each isolates one operation in a hot loop. A real application
  mixes them and also pays for parsing and compiling, memory use and garbage-collection pauses.
  The tables measure none of those. [Code from strings](#analysis) covers compiling short sources.
- **The comparison tables measure steady state only.** Every number in them is taken after
  warm-up. A freshly started JVM runs qjs4j's interpreter in HotSpot's own bytecode interpreter
  until the JIT compiles it, and V8 starts every function in Ignition. Short-lived scripts see
  neither engine at the speeds above. For qjs4j startup timings, see the
  [first-round measurements](#time-to-first-result).
- **One machine.** The results come from one ARM64 Mac. Other processors, operating systems,
  JDKs and compiler flags for QuickJS will shift the numbers, and can shift some ratios.
- **The V8 column is V8 alone.** No host call happens inside a timed loop, so the cost of
  crossing between Java and V8 through Javet is not included. That cost matters for scripts that
  call into Java often.

## Appendix: qjs4j measurements

The comparisons below use the builds and measurement procedures specified in each section.
A time ratio below 1 means the second build took less time.

### Generated loop code

One build ran 58 operations in two modes on 29 December 2026: with
`setLoopCompilationThreshold(-1)`, which generates no code, and with the default. These are the
operations of the suite in which generated code runs the loop. In the first mode, a loop runs in its
first form: in a loop of the engine or as a list of steps. The loops around the callbacks of `map`
and similar functions are lists of steps there. That mode has no code for regular expressions
either.

The instruction columns give the JVM instructions that the engine executes per iteration on JDK 17.
The times are the medians of five rounds on JDK 17 with the [same procedure](#procedure), in which
the two modes took turns. The last three columns divide the time with generated code by the time
without it. On JDK 21 and 25, there were three rounds.

| Operation | Instructions, first form | Instructions, generated | Change | Time, first form | Time, generated | Ratio, JDK 17 | Ratio, JDK 21 | Ratio, JDK 25 |
|---|--:|--:|--:|--:|--:|--:|--:|--:|
| Array destructuring | 213 | 27 | −87% | 8.90 ns | 0.09 ns | 0.01 | 0.01 | 0.01 |
| Rest parameters | 93 | 17 | −81% | 3.83 ns | 0.04 ns | 0.01 | 0.01 | 0.01 |
| Spread arguments | 1,050 | 463 | −56% | 49.2 ns | 0.85 ns | 0.02 | 0.02 | 0.02 |
| Private field | 157 | 27 | −83% | 9.90 ns | 0.33 ns | 0.03 | 0.04 | 0.04 |
| Integer arithmetic | 257 | 34 | −87% | 8.11 ns | 0.33 ns | 0.04 | 0.04 | 0.04 |
| forEach | 272,517 | 75,930 | −72% | 11.37 µs | 603 ns | 0.05 | 0.05 | 0.05 |
| Function call | 62 | 20 | −67% | 5.57 ns | 0.30 ns | 0.05 | 0.06 | 0.06 |
| try/catch, no throw | 127 | 20 | −84% | 6.07 ns | 0.34 ns | 0.06 | 0.06 | 0.06 |
| Global variable read and write | 128 | 20 | −84% | 6.07 ns | 0.34 ns | 0.06 | 0.06 | 0.06 |
| Functions / Method call | 130 | 21 | −84% | 6.18 ns | 0.36 ns | 0.06 | 0.06 | 0.06 |
| map | 604,400 | 176,865 | −71% | 27.54 µs | 1.66 µs | 0.06 | 0.06 | 0.06 |
| reduce | 236,573 | 71,959 | −70% | 9.21 µs | 592 ns | 0.06 | 0.06 | 0.07 |
| Uint8Array read and write | 757 | 311 | −59% | 16.6 ns | 1.08 ns | 0.07 | 0.06 | 0.06 |
| Float64Array read and write | 711 | 291 | −59% | 14.7 ns | 1.01 ns | 0.07 | 0.05 | 0.05 |
| Closure variable read and write | 101 | 20 | −80% | 4.84 ns | 0.34 ns | 0.07 | 0.07 | 0.07 |
| filter | 551,724 | 151,418 | −73% | 28.37 µs | 2.00 µs | 0.07 | 0.07 | 0.07 |
| Loop iteration | 61 | 20 | −67% | 4.49 ns | 0.34 ns | 0.08 | 0.08 | 0.07 |
| for...of | 277,797 | 48,251 | −83% | 10.43 µs | 892 ns | 0.08 | 0.09 | 0.08 |
| Indexed read | 306 | 77 | −75% | 5.87 ns | 0.56 ns | 0.10 | 0.08 | 0.10 |
| switch on strings | 692 | 324 | −53% | 31.2 ns | 4.24 ns | 0.13 | 0.13 | 0.10 |
| Object destructuring | 446 | 219 | −51% | 11.6 ns | 1.57 ns | 0.14 | 0.14 | 0.13 |
| Property read | 338 | 133 | −61% | 7.57 ns | 1.12 ns | 0.15 | 0.15 | 0.14 |
| Property read, four shapes | 382 | 180 | −53% | 7.96 ns | 1.18 ns | 0.15 | 0.15 | 0.15 |
| Classes / Method call | 436 | 254 | −42% | 10.9 ns | 1.72 ns | 0.16 | 0.16 | 0.12 |
| Inherited method call | 294 | 189 | −36% | 8.01 ns | 1.31 ns | 0.16 | 0.17 | 0.15 |
| Object spread | 883 | 338 | −62% | 45.6 ns | 7.65 ns | 0.17 | 0.17 | 0.15 |
| Property deletion | 639 | 191 | −70% | 37.3 ns | 6.82 ns | 0.18 | 0.19 | 0.18 |
| Instance creation | 646 | 186 | −71% | 36.8 ns | 6.61 ns | 0.18 | 0.18 | 0.18 |
| Subclass instance creation | 661 | 190 | −71% | 37.6 ns | 7.08 ns | 0.18 | 0.18 | 0.18 |
| Object literal creation | 653 | 195 | −70% | 36.4 ns | 6.79 ns | 0.19 | 0.20 | 0.19 |
| Property addition | 667 | 199 | −70% | 37.8 ns | 7.36 ns | 0.20 | 0.20 | 0.20 |
| Map iteration | 353,552 | 125,482 | −65% | 25.81 µs | 5.06 µs | 0.20 | 0.19 | 0.21 |
| Promise.then | 1,840 | 859 | −53% | 113 ns | 25.7 ns | 0.23 | 0.23 | 0.21 |
| Array literal creation | 815 | 315 | −61% | 40.0 ns | 9.73 ns | 0.24 | 0.24 | 0.26 |
| Indexed write | 179 | 93 | −48% | 2.45 ns | 0.61 ns | 0.25 | 0.25 | 0.26 |
| Date construction | 635 | 339 | −47% | 24.0 ns | 6.58 ns | 0.27 | 0.27 | 0.24 |
| slice | 607 | 327 | −46% | 36.5 ns | 10.1 ns | 0.28 | 0.37 | 0.33 |
| test | 1,487 | 814 | −45% | 51.4 ns | 14.7 ns | 0.28 | 0.29 | 0.28 |
| Computed property read | 521 | 290 | −44% | 27.2 ns | 8.00 ns | 0.29 | 0.27 | 0.26 |
| Number to string | 366 | 124 | −66% | 27.3 ns | 8.22 ns | 0.30 | 0.30 | 0.31 |
| replace, string pattern | 1,050 | 695 | −34% | 89.7 ns | 29.7 ns | 0.33 | 0.34 | 0.33 |
| Object.keys | 509 | 318 | −38% | 26.9 ns | 8.87 ns | 0.34 | 0.37 | 0.36 |
| String to number | 978 | 599 | −39% | 31.5 ns | 10.8 ns | 0.34 | 0.33 | 0.33 |
| Closure creation | 834 | 384 | −54% | 58.9 ns | 21.0 ns | 0.35 | 0.37 | 0.33 |
| Map.groupBy | 971,671 | 575,323 | −41% | 40.70 µs | 14.70 µs | 0.36 | 0.41 | 0.41 |
| toUpperCase | 1,176 | 812 | −31% | 53.7 ns | 19.9 ns | 0.37 | 0.32 | 0.41 |
| Number formatting | 897 | 574 | −36% | 48.1 ns | 18.1 ns | 0.39 | 0.42 | 0.39 |
| Floating-point arithmetic | 102 | 24 | −76% | 3.55 ns | 1.37 ns | 0.39 | 0.39 | 0.39 |
| Concatenation | 534 | 192 | −64% | 36.6 ns | 14.8 ns | 0.41 | 0.38 | 0.39 |
| exec with captures | 2,581 | 1,516 | −41% | 121 ns | 51.1 ns | 0.42 | 0.44 | 0.39 |
| charCodeAt | 242 | 140 | −42% | 6.30 ns | 3.02 ns | 0.48 | 0.36 | 0.46 |
| Date formatting | 1,667 | 1,189 | −29% | 109 ns | 56.8 ns | 0.52 | 0.50 | 0.62 |
| Template literal | 844 | 355 | −58% | 53.2 ns | 33.8 ns | 0.64 | 0.47 | 0.42 |
| Map get, string keys | 411 | 239 | −42% | 7.94 ns | 5.33 ns | 0.65 | 0.65 | 0.62 |
| Math functions | 266 | 206 | −23% | 5.80 ns | 3.90 ns | 0.67 | 0.83 | 0.79 |
| Property write | 783 | 150 | −81% | 5.99 ns | 4.20 ns | 0.70 | 0.54 | 0.56 |
| Append to a growing array | 406 | 345 | −15% | 10.1 ns | 8.26 ns | 0.82 | 0.78 | 0.78 |
| Strings / indexOf | 581 | 318 | −45% | 342 ns | 336 ns | 0.98 | 1.03 | 0.98 |

The geometric mean of the time ratios is 0.16 on JDK 17, 0.16 on JDK 21 and 0.16 on JDK 25.

**JVM instructions.** We inserted a counter in front of each JVM instruction of the engine's classes
and of the classes that the engine generates. The numbers are the difference between two hot calls
with different numbers of iterations. They exclude the JDK, the driver and the counters. All 84
operations returned the same results in both modes. The loops of the other 26 operations run in
other parts of the engine. HotSpot removes many of the instructions that the table counts, so times
and counts differ.

For an element of a `for...of` loop, the first form executes 278 instructions and the generated code
48, of which 33 are in the generated method. For `o[key]`, they are 521, 290 and 50. The others
belong to methods that both forms call, above all the lookup of the name in the layout of the
object.

**HotSpot.** C2 compiles the generated method separately. Its bytecode is always larger than the 325
bytes up to which HotSpot inlines a hot method. In a program with a single hot loop, C2 would
otherwise compile the method as a part of its caller, and `o[key]` then took twice as long. Methods
of more than 8,000 bytes would stay in the interpreter of the JVM. If a loop needs one, qjs4j first
leaves out the constants for the layouts of objects. If the method is still too large, the loop
keeps its first form.

The loop test reads the limit from memory in every iteration. If a body calls a method that C2 does
not inline, C2 has to assume that the limit can change. That keeps it from splitting the loop into
parts for the first, the middle and the last iterations. The split speeds up arithmetic, but it
slowed `o[key]` down from 8.5 to 18.9 ns.

**Branch profiles.** HotSpot counts for each method which way its branches go, and leaves out what
has never run. We compared two versions of the generated code for `const { x, y } = objects[i & 7]`.
In the first one, a method that all loops share reads the element. The second one decides itself how
the array keeps its elements and then calls a method for that kind of storage. Alone, both took 1.8
ns. After other loops in the same JVM had read arrays of numbers, the first one took 11 ns, and the
second one still took 1.8 ns. The shared method can create an object for a number. C2 had compiled
that call into the loop, kept the variables of the loop on the stack because of it, and loaded them
again in every iteration.

**Warm-up.** The table shows how many milliseconds a fresh JVM needs to complete a number of
iterations in calls of 10,000, without and with generated code. Each value is the median of nine
processes on JDK 17. The first loop that gets generated code costs up to 10 ms, because the JVM has
to load the classes that prepare it and runs them in its interpreter. Later ones take about 0.6 ms
each.

| Loop | 100,000 | 300,000 | 1,000,000 | 3,000,000 |
|---|--:|--:|--:|--:|
| `s = (s + i) \| 0` | 5.1 / 5.1 | 13.4 / 13.3 | 21.0 / 29.6 | 41.6 / 31.6 |
| `s = (s + p[i & 7].x) \| 0` | 19.9 / 23.8 | 36.5 / 38.4 | 52.7 / 41.5 | 90.1 / 44.8 |
| `for (const v of array)` | 10.7 / 10.7 | 26.9 / 26.8 | 43.2 / 55.3 | 62.6 / 61.4 |
| `u[k] = (u[j] + i) & 255` | 30.8 / 34.6 | 59.5 / 58.4 | 85.2 / 61.4 | 128.9 / 64.9 |
| `s = (s + o[key]) \| 0` | 21.6 / 24.4 | 37.8 / 38.4 | 66.7 / 44.4 | 108.8 / 57.3 |
| `g = (g + i) \| 0`, a global | 15.5 / 15.2 | 25.4 / 27.7 | 33.7 / 30.6 | 51.1 / 32.5 |
| `t.slice(i & 7, 12)` | 23.8 / 27.8 | 44.7 / 45.5 | 78.2 / 55.5 | 148.5 / 78.7 |
| `h[k] = { x: i, y: i }` | 30.9 / 33.5 | 57.4 / 58.8 | 87.5 / 68.4 | 160.0 / 96.2 |
| `for (const [k, v] of map)` | 32.4 / 35.7 | 47.1 / 50.5 | 65.7 / 64.1 | 102.2 / 84.3 |

### Object construction

We compared `c418de5b` and `3f75ccff` on 24 December with loops of the tables [above](#analysis).
`c418de5b` runs all of them in the interpreter. The instruction columns give the JVM instructions
that the engine executes per iteration, counted as in the section on
[generated loop code](#generated-loop-code). The times are medians of five fresh processes on JDK
17.

| Loop | Instructions, `c418de5b` | Instructions, `3f75ccff` | Change | Time, `c418de5b` | Time, `3f75ccff` | Ratio |
|---|--:|--:|--:|--:|--:|--:|
| `s += new Date(i * 86400000).getUTCDay()` | 2,072 | 342 | −83% | 96.0 ns | 8.7 ns | 0.091 |
| `h[k] = new Date(i)` | 1,634 | 441 | −73% | 65.6 ns | 9.5 ns | 0.145 |
| `new Date(ms).toISOString().charCodeAt(12)` | 3,498 | 1,177 | −66% | 208 ns | 74.4 ns | 0.358 |
| `h[k] = new Map()` | 1,747 | 389 | −78% | 73.5 ns | 12.7 ns | 0.173 |
| `h[k] = new Point(i, i)` | 1,522 | 296 | −81% | 71.3 ns | 7.4 ns | 0.104 |
| `h[k] = new Point3(i, i, i)` | 1,646 | 305 | −81% | 78.5 ns | 7.8 ns | 0.099 |
| Three levels of inheritance | 1,782 | 314 | −82% | 82.5 ns | 8.0 ns | 0.097 |
| A private field | 1,363 | 289 | −79% | 67.1 ns | 7.1 ns | 0.106 |
| A type check, a condition and a loop | 6,502 | 466 | −93% | 409 ns | 11.2 ns | 0.027 |
| A property that only some instances get | 2,725 | 346 | −87% | 164 ns | 9.3 ns | 0.057 |
| `s += new Point(i, 1).sum()` | 2,327 | 31 | −99% | 112 ns | 0.6 ns | 0.005 |
| `p = p.plus(d)` | 3,105 | 737 | −76% | 170 ns | 27.6 ns | 0.163 |
| `s += new Temp(i).f`, a getter | 3,401 | 3,402 | 0% | 186 ns | 182 ns | 0.978 |
| A subclass of `Error` | 10,873 | 10,873 | 0% | 729 ns | 719 ns | 0.986 |

In the main benchmark, which runs all 84 operations in one JVM, date construction took 0.081 of the
time of `c418de5b` on JDK 17, date formatting 0.27, and the creation of an instance and of a
subclass instance 0.11 each, in eight rounds. In five rounds each, these ratios were 0.088, 0.26,
0.10 and 0.096 on JDK 21, and 0.086, 0.33, 0.096 and 0.097 on JDK 25. The geometric mean of the
other 80 time ratios was 0.995 on JDK 17, 1.001 on JDK 21 and 0.998 on JDK 25. The largest of them
was 1.41 for `slice` on JDK 21. HotSpot compiles that loop in one of several ways in a fresh JVM. It
took between 11 and 21 ns there, and three more rounds gave a ratio of 0.80.

The other 80 operations execute 1.000 of the instructions, and 82 of the 84 charge the same number
of interpreter steps to the interrupt budget. The two that create instances charge 3 instead of 9
and 6 instead of 19 per iteration.

**JVM instructions.** For `new Date(i * 86400000).getUTCDay()`, `c418de5b` executes 2,072
instructions per iteration. The loop that moves operands between the stack and the locals accounts
for 628 of them, and the methods of the Date and of its factory for 163. The others look up the
constructor, the prototype and the method, pass the arguments in an array, set `new.target` and call
through the handlers of the interpreter. `3f75ccff` executes 342, of which 125 belong to the Date
and 58 to the generated method of the loop.

For `new Point(i, 1).sum()`, 31 instructions are left of 2,327. The plan of this loop contains
neither a call nor an object: the constructor and the method have become an addition. For
`h[k] = new Point(i, i)`, `3f75ccff` executes 296 instead of 1,522 instructions. The object literal
`{ x: i, y: i }` takes 297.

To inspect the direct form of the constructor, run

```bash
javap -J-Xmx128m -c -p -classpath build/classes/java/main 'com.caoccao.qjs4j.core.JSDate$Construction'
```

The method `evaluate` with two `double` parameters takes the time value unboxed. For one argument,
it calls `JSDate.timeClip` and `JSContext.createJSDate` and allocates nothing else. The plan holds
the constructor in the field of a record, and the generated code loads that record from a
`static final` field. C2 therefore knows the target of each call in the chain and can inline it.

An iteration of the date loop allocates 57 instead of 152 bytes, which is the Date itself. An
instance with two fields takes about 97 bytes in both builds, with its storage and the number in it.

**Warm-up.** The table shows how many milliseconds a fresh JVM needs to complete a number of
iterations in calls of 10,000, with `c418de5b` and with `3f75ccff`. Each value is the median of
seven processes on JDK 17. Loading the classes that decode and run a loop on registers takes 5 to 6
ms, which shows in the first 10,000 iterations of the two loops with `Point`.

| Loop | 10,000 | 30,000 | 100,000 | 300,000 | 1,000,000 |
|---|--:|--:|--:|--:|--:|
| `s += new Date(i * 86400000).getUTCDay()` | 29.0 / 28.7 | 38.4 / 38.0 | 61.4 / 48.6 | 104.9 / 69.8 | 186.3 / 97.0 |
| `h[k] = new Point(i, i)` | 20.8 / 26.9 | 41.1 / 36.1 | 74.6 / 48.1 | 117.0 / 85.7 | 174.3 / 112.7 |
| A type check, a condition and a loop | 51.6 / 41.3 | 124.6 / 53.5 | 264.0 / 81.0 | 372.9 / 136.3 | 716.2 / 218.6 |
| `p = p.plus(d)` | 35.8 / 40.6 | 60.1 / 54.5 | 124.6 / 94.4 | 220.3 / 143.7 | 381.8 / 196.2 |
| A subclass of `Error` | 59.9 / 60.8 | 119.7 / 106.6 | 227.7 / 218.6 | 386.8 / 375.7 | 888.2 / 877.6 |

### Closure creation

We compared `387be58e` and `c418de5b` on 24 December with the loops of the table [above](#analysis).
`387be58e` runs all of them in the interpreter. The instruction columns give the JVM instructions
that the engine executes per iteration, counted as in the section on
[generated loop code](#generated-loop-code). The times are medians of five fresh processes on JDK
17.

| Loop | Instructions, `387be58e` | Instructions, `c418de5b` | Change | Time, `387be58e` | Time, `c418de5b` | Ratio |
|---|--:|--:|--:|--:|--:|--:|
| `h[k] = () => i` | 2,285 | 469 | −79% | 160 ns | 21.9 ns | 0.137 |
| `h[k] = () => 7` | 2,172 | 382 | −82% | 143 ns | 19.4 ns | 0.136 |
| `h[k] = function () { return i; }` | 2,747 | 562 | −80% | 169 ns | 27.9 ns | 0.165 |
| `h[k] = async () => i` | 1,985 | 470 | −76% | 140 ns | 22.1 ns | 0.158 |
| `h[k] = make(i)` | 3,122 | 472 | −85% | 205 ns | 24.1 ns | 0.117 |
| `h[k] = o.on(i)` | 3,332 | 481 | −86% | 212 ns | 22.6 ns | 0.107 |
| `h[k] = { get: () => v, set: (x) => { v = x; } }` | 8,770 | 814 | −91% | 406 ns | 41.4 ns | 0.102 |
| `const f = counter(); f(); s += f()` | 5,144 | 34 | −99% | 369 ns | 0.9 ns | 0.002 |
| `s += compose((x) => x + i, (x) => x * 2)(3)` | 9,237 | 66 | −99% | 647 ns | 1.2 ns | 0.002 |
| `s += a.map((x) => x + i)[2]` | 11,425 | 10,601 | −7% | 546 ns | 404 ns | 0.739 |
| `h[k] = { m() { return i; } }` | 5,771 | 4,940 | −14% | 281 ns | 213 ns | 0.759 |
| `h[k] = class { m() { return i; } }` | 12,168 | 9,996 | −18% | 468 ns | 353 ns | 0.754 |

In the main benchmark, which runs all 84 operations in one JVM, closure creation took 0.20 of the
time of `387be58e` on JDK 17, in eight rounds, and 0.21 on JDK 21 and 0.20 on JDK 25, in five rounds
each. The geometric mean of the other 83 time ratios on JDK 17 was 0.997. They execute 0.998 of the
instructions, and all 84 operations charge the same number of interpreter steps to the interrupt
budget.

**JVM instructions.** For `h[k] = () => i`, `387be58e` executes 2,279 instructions per iteration in
the main benchmark. The dispatch loop of the interpreter accounts for 284 of them, and the creation
of the function for about 1,400. That includes copying the fields of the function, adding its
properties one at a time and looking for a `prototype` property on the prototype chain. `c418de5b`
executes 469. The generated method of the loop has 58, and creating the function with its variable
takes about 230. The others store the number and the function in the array and advance the loop.

The class `JSBytecodeFunction` has 36 fields of its own in `387be58e` and 16 in `c418de5b`. On a
64-bit JVM with compressed references, an object takes 168 and 104 bytes, respectively. An iteration
allocates 225 instead of 327 bytes for `() => i`, and 226 instead of 511 bytes when a called
function creates the closure. These figures include the array of captured variables, the variable
and the boxed number.

To inspect the creation of a closure, run

```bash
javap -J-Xmx128m -c -p -classpath build/classes/java/main com.caoccao.qjs4j.core.JSBytecodeFunction
```

The constructor that `copyClosure` calls allocates one array with `anewarray` and passes it to the
superclass together with a layout that all functions of the realm share. No method in this path
looks up or adds a property.

**Warm-up.** The table shows how many milliseconds a fresh JVM needs to complete a number of
iterations in calls of 10,000, with `387be58e` and with `c418de5b`. Each value is the median of
seven processes on JDK 17.

| Loop | 10,000 | 30,000 | 100,000 | 300,000 | 1,000,000 |
|---|--:|--:|--:|--:|--:|
| `h[k] = () => i` | 19.1 / 20.4 | 31.6 / 28.8 | 64.4 / 40.5 | 105.3 / 66.3 | 206.6 / 98.4 |
| `const f = counter(); f(); s += f()` | 31.6 / 18.5 | 65.7 / 22.9 | 172.2 / 32.5 | 266.6 / 43.2 | 521.1 / 72.0 |
| `s += a.map((x) => x + i)[2]` | 47.8 / 45.3 | 87.3 / 81.0 | 192.7 / 175.7 | 324.4 / 270.8 | 647.2 / 572.4 |
| `h[k] = { m() { return i; } }` | 27.9 / 27.0 | 49.1 / 46.1 | 100.9 / 93.0 | 164.2 / 139.5 | 351.7 / 290.4 |

### Regular expression execution

One build ran 14 loops in two modes on 27 December: with `setLoopCompilationThreshold(-1)`, which generates code for
neither loops nor patterns, and with the default. Most loops call their function on eight short lines of text in turn.
The times are medians of three fresh processes for each case, with JDK 17 for qjs4j. The last column divides the time
with generated code by the time without it.

| Task | Code | QuickJS | qjs4j, no generated code | qjs4j | V8 | Ratio |
|---|---|--:|--:|--:|--:|--:|
| Letters, then digits | `/^[a-z]+\d+$/.test(id)` | 160 ns | 57.5 ns | 15.7 ns | 10.5 ns | 0.27 |
| Date with captures | `/(\d{4})-(\d{2})-(\d{2})/.exec(date)` | 367 ns | 105 ns | 60.0 ns | 36.2 ns | 0.57 |
| Name and value | `/(\w+)\s*=\s*(.*)/.exec(line)` | 855 ns | 310 ns | 137 ns | 168 ns | 0.44 |
| Address in a text | `/[\w.]+@[\w.]+\.\w+/.test(line)` | 567 ns | 152 ns | 51.8 ns | 33.4 ns | 0.34 |
| One of four words | `/\b(?:foo\|bar\|dolor\|users)\b/.test(line)` | 345 ns | 100 ns | 68.8 ns | 12.4 ns | 0.69 |
| Ignoring case | `/select\|update/i.test(line)` | 322 ns | 98.2 ns | 67.6 ns | 10.0 ns | 0.69 |
| Repeated group | `/^(?:[a-z]+\.)*[a-z]+$/.test(host)` | 227 ns | 88.2 ns | 49.0 ns | 15.3 ns | 0.56 |
| Back reference | `/<(\w+)[^>]*>(.*?)<\/\1>/.exec(line)` | 231 ns | 80.7 ns | 30.1 ns | 13.4 ns | 0.37 |
| Lookarounds | `/(?<=\$)\d+(?=\.)/.exec(line)` | 264 ns | 110 ns | 63.8 ns | 18.1 ns | 0.58 |
| Unicode letters | `/\p{L}{4,}/u.exec(line)` | 242 ns | 108 ns | 47.2 ns | 37.2 ns | 0.44 |
| 14 tokens of a text | `/\s*(?:(\d+)\|([a-z]\w*)\|(.))/y.exec(text)` | 3.81 µs | 3.93 µs | 3.32 µs | 359 ns | 0.84 |
| All words | `line.match(/\w+/g)` | 2.03 µs | 537 ns | 490 ns | 72.5 ns | 0.91 |
| Split | `line.split(/\s*,\s*/)` | 3.13 µs | 1.28 µs | 1.16 µs | 6.68 ns | 0.91 |
| Replace all | `line.replace(/\d+/g, '#')` | 422 ns | 425 ns | 384 ns | 32.4 ns | 0.90 |

The geometric mean of the ratios is 0.57. Without the first two rows, it is 0.60 on JDK 17, 0.55 on JDK 21 and 0.56
on JDK 25. The last four tasks spend most of their time outside the matcher: on the strings and arrays that they create,
and on reading the flags and other properties of the regular expression as the specification asks for. V8 keeps the
results of recent calls of `split` in a cache.

**JVM instructions.** We inserted a counter in front of each JVM instruction of the engine's classes and of the classes
that the engine generates. The numbers are the instructions per iteration in a hot call, without those of the JDK, the
driver and the counters. Both modes charge the same number of steps to the interrupt budget.

| Operation | No generated code | Generated code | Change |
|---|--:|--:|--:|
| test | 1,551 | 844 | −46% |
| exec with captures | 2,614 | 1,562 | −40% |

Finding the match is a part of these numbers. It takes 417 instructions in the matcher and 187 in generated code for
`test`, and 769 and 304 for `exec`. The rest of the difference comes from the loop, whose steps get generated code, too.

**Generated bytecode.** The code for `/^[a-z]+\d+$/` has 270 bytes. This is the loop for `[a-z]+`:

```
  71: iload         8
  73: iload         6
  75: if_icmpge     107
  78: aload         1
  80: iload         8
  82: invokevirtual String.charAt
  85: istore        7
  87: iload         7
  89: bipush        97
  91: if_icmplt     107
  94: iload         7
  96: bipush        122
  98: if_icmpgt     107
 101: iinc          8, 1
 104: goto          71
```

Each character takes 15 instructions. The matcher executes 31 for it, because it calls a method of the character set,
which finds the bit of the character in an array.

**Budgets.** The generated code charges the same backtracking steps as the matcher and asks the host at the same points
whether to go on. A pattern therefore exceeds the backtracking limit at the same step in both. Code of more than 8,000
bytes would stay in the interpreter of the JVM, so a pattern that needs more keeps the matcher.

**Warm-up.** The table shows how many milliseconds a fresh JVM needs to complete a number of iterations in calls of
10,000, without and with generated code. Each value is the median of five processes on JDK 17. Until HotSpot has compiled
new code, it runs one of four matches, and the matcher runs the others.

| Loop | 100,000 | 300,000 | 1,000,000 | 3,000,000 |
|---|--:|--:|--:|--:|
| `/^[a-z]+\d+$/.test(id)` | 78.0 / 78.2 | 121.6 / 117.1 | 191.6 / 144.5 | 347.3 / 216.1 |
| `/(\d{4})-(\d{2})-(\d{2})/.exec(date)` | 61.9 / 67.3 | 103.7 / 109.6 | 223.4 / 198.8 | 488.4 / 383.6 |
| `/\b(?:foo\|bar\|dolor\|users)\b/.test(line)` | 55.3 / 60.3 | 95.4 / 99.6 | 191.1 / 170.1 | 440.4 / 351.9 |
| `/<(\w+)[^>]*>(.*?)<\/\1>/.exec(line)` | 54.4 / 58.0 | 99.4 / 96.0 | 173.1 / 133.2 | 386.0 / 232.3 |

### Array access and arithmetic in hot loops

A separate comparison used eight pairs of `ad1fe82f` and `626e2895` on JDK 17.
Append and spread took less time in every pair. Times are medians per iteration.
The instruction columns cover a complete batch of the indicated size. Each `forEach`
iteration visits 1,000 elements. We calculated changes before rounding the times.

| Operation | Baseline | `626e2895` | Time change | Batch size | Baseline JVM instructions | `626e2895` JVM instructions | Change |
|---|--:|--:|--:|--:|--:|--:|--:|
| Append to a growing array | 25.89 ns | 10.47 ns | −59.6% | 4,096 | 2,685,336 | 1,896,343 | −29.4% |
| Spread arguments | 274.23 ns | 49.69 ns | −81.9% | 1,536 | 7,704,823 | 2,374,609 | −69.2% |
| push and pop | 5.97 ns | 5.97 ns | −0.1% | 4,096 | 1,345,294 | 1,310,734 | −2.6% |
| Floating-point arithmetic | 4.54 ns | 3.58 ns | −21.2% | 4,096 | 818,030 | 591,995 | −27.6% |
| forEach | 11.58 µs | 9.38 µs | −19.0% | 64 | 35,454,662 | 31,937,113 | −9.9% |

We instrumented separate copies of the qjs4j class files with ASM. Each original JVM
instruction incremented a counter. We counted the sixth pass after five warm-up passes,
excluding the probes, the driver and JDK classes. Timings and HotSpot compilation logs
used uninstrumented classes. The counts measure work expressed in JVM bytecode.
C2 can combine or eliminate instructions when it generates machine code.

**Append.** Both builds appended 4,096 values, checked for interruption at every native
call and returned 4,096. Calls to `CallOpcodes.handleCall1` fell from 1,024 to 259.
The first 256 iterations ran in the interpreter. At each of the three subsequent array
replacements, one interpreted iteration sufficed to resume the loop on registers.

**Spread.** Both builds performed 3,072 indexed writes in 1,536 iterations and returned
1,178,880. Calls to `IteratorOpcodes.handleAppend`, `CallOpcodes.handleApply` and
`JSCall.argumentsFromArrayLike` fell from 1,536 each to 256 each. In the remaining
1,280 iterations the plan checked the source array and passed its values directly to
the inlined function. Allocated bytes per iteration fell from 519.7 to 10.9 on JDK 17.

**Reversible calls.** The VM checks that the reader is the inverse of the writer before
entering the loop. It can then forward the argument to the reader. Both builds returned
8,386,560 and made 8,192 interrupt checks. A stop between the two calls still exposes
the first write. Separating this loop from ordinary writes removed 34,560 instructions
in the batch, including checks for a branch and for a reader on every iteration.

**HotSpot.** In the JDK 17 disassembly (`javap -c -p`), a failed guard in the baseline
`NumericLoop$MethodCalls.executeWrites` jumps to the end of the batch (`goto 403`).
At offset 143, the optimized loop can invoke `StackFrame.pollAfter`. It publishes only
the locals for completed iterations and schedules a poll after one backward jump. The frame tracks
the unused part of the interval so the next batch can return it to the interrupt budget.
For spread, `ArrayOperation.checkOrRead` calls `inheritsValues` and compares the
array length with the expected length using `lcmp`. Neither check requires an iterator.

Compilation logs (`-XX:+LogCompilation`) on Corretto 17, 21 and 25 show C2 compiling
`executeWrites` (344 bytes) and `executeInverse` (256 bytes) separately. The baseline
combined both in a 432-byte method. C2 inlined the write and interrupt check on the
hot path and the iterator guard for spread. Inlining of the occasional call to
`pollAfter` varied by JDK and compilation.

**Numeric operands.** In a pure expression, two independent computations can supply
the operands of the final operation directly. The loop preserves evaluation order and
rounding. Both builds called `Binary.apply` 11,520 times in the floating-point batch.
In the optimized loop, the two intermediate results stay on the JVM operand stack
instead of going through the array of registers.

We also measured these five operations alone in six fresh JVM pairs per JDK.
Append and spread took less time in every pair. Times are medians per iteration.

| JDK | Append, baseline | Append, `626e2895` | Spread, baseline | Spread, `626e2895` |
|---|--:|--:|--:|--:|
| 21 | 27.38 ns | 11.44 ns | 286.40 ns | 57.53 ns |
| 25 | 25.32 ns | 11.34 ns | 297.27 ns | 49.62 ns |

On JDK 25 the median paired ratio for push followed by pop was 1.064 in the six
pairs. In eight more pairs with a different pre-warm order per pair and the longer
procedure described below, it was 1.027. The corresponding ratios were
0.516 for floating-point arithmetic and 0.873 for `forEach`.

**Other workloads.** We measured six more loops in six additional pairs of JVMs on
JDK 17. Each JVM ran 14 shuffled passes of 65,536 iterations per case. We discarded
the first six passes and report the median times per iteration.

| Loop | `ad1fe82f` | `626e2895` |
|---|--:|--:|
| Set an entry in a Map, clearing it every 512 iterations | 55.82 ns | 25.76 ns |
| Add to a Set, clearing it every 1,024 iterations | 98.98 ns | 87.69 ns |
| Call a three-parameter function with a spread array | 335.05 ns | 63.79 ns |
| Read three array elements after writing them | 193.00 ns | 58.12 ns |
| Copy an array with spread and read two elements | 183.99 ns | 53.07 ns |
| Pass a spread array between two other arguments | 392.75 ns | 58.42 ns |

For the other 79 operations in the main suite, the geometric mean of the median
paired time ratios was 1.0024. Instruction counts matched exactly for 70 operations.
The other nine executed three extra instructions per batch to select a numeric loop or
account for an early interrupt poll. The increase was under 0.004% in each case.

We retested the 13 cases where the ratio of medians or the median paired ratio
exceeded 1.03, or `626e2895` took longer in at least seven pairs. Across
eight more pairs with the same pre-warm, the geometric mean of the median paired
ratios was 1.009. The individual ratios ranged from 0.991 to 1.062.

**Compilation and warm-up.** The table compares median paired time ratios on JDK 17.
The full suite and the 22-operation subset used default tiered compilation. The subset
used the same order and batch sizes as the first eight pairs with synchronous compilation.
Ten pairs used `-Xbatch` on those 22 operations with a fixed pre-warm order. Eight further
pairs ran ten operations with a different pre-warm order per pair. Those JVMs ran
14 shuffled passes, discarded the first six and kept the last four batches per case
in each remaining pass. A dash means the run did not include that operation.

| Operation | Full suite | 22 operations | `-Xbatch` | `-Xbatch`, shuffled warm-up |
|---|--:|--:|--:|--:|
| Floating-point arithmetic | 0.809 | 0.521 | 0.440 | 0.729 |
| Property read | 1.021 | 1.058 | 0.980 | — |
| Property read, four shapes | 1.024 | 1.053 | 0.979 | — |
| Object destructuring | 0.966 | 1.036 | 1.153 | 1.005 |
| Array literal creation | 1.001 | 0.984 | 0.998 | 1.000 |
| push and pop | 0.994 | 0.992 | 1.002 | 1.001 |
| forEach | 0.809 | 0.801 | 0.749 | 0.785 |
| Promise.then | 1.031 | 1.010 | 1.008 | 0.997 |

Object destructuring took longer in all ten fixed-order synchronous pairs. The
difference narrowed to 0.5% in the shuffled runs and reversed in the full suite.
The two property reads took about 5% longer in the 22-operation tiered runs.
In the 13-operation retest with the full pre-warm, their paired ratios were 1.001
and 1.000. These results depend on the workload and compilation settings. The
aggregate does not establish a speedup for every operation.

### Date field access

This comparison used eight pairs of `e5d3facf` and `ad1fe82f` on JDK 17 with the [same procedure](#procedure).
Times are medians per iteration. Instruction counts cover a full batch of the indicated size.
Construction took less time in all eight pairs and formatting in seven.

| Operation | `e5d3facf` | `ad1fe82f` | Time change | Batch size | `e5d3facf` instructions | `ad1fe82f` instructions | Change |
|---|--:|--:|--:|--:|--:|--:|--:|
| Date construction | 122.97 ns | 96.14 ns | −21.8% | 3,862 | 10,883,067 | 8,062,801 | −25.9% |
| Date formatting | 237.50 ns | 210.76 ns | −11.3% | 1,896 | 7,368,137 | 6,653,535 | −9.7% |

We counted the sixth pass after five warm-up passes. ASM inserted a counter before each
original JVM instruction in a copy of the qjs4j classes. The counts exclude the probes, the
driver and JDK code. Timing and JIT diagnostics used uninstrumented classes in separate runs.

In the construction batch, both builds created 3,862 Date objects, called `getUTCDay` 3,862
times and checked for interrupts at every native call. Both returned a weekday sum of 11,587.
With a warm property cache, calls to `PropertyOpcodes.handleGetField2` fell from 3,862 to zero.
Each cache hit also avoids the handler’s interrupt counter decrement. The formatting loop still
requested all fields 1,896 times.

The JDK 17 disassembly (`javap -c -p`) shows how the field read works. In the baseline,
`DatePrototype.getDateField` spans 76 bytes. It creates a nine-element array with
`newarray double`, calls `JSDate.getDateFields` and reads the selected element with `daload`.
The 47-byte method in `ad1fe82f` calls `JSDate.getDateField`, whose `tableswitch`
routes weekday reads directly to floor division and weekday arithmetic.

HotSpot compilation logs show C2 inlining this path on Corretto 17, 21 and 25. Bytecode counts
measure work at the JVM instruction level. C2 can eliminate allocations and combine instructions.
Both JDK 17 builds allocated about 150 bytes per construction iteration after warm-up.

We also measured the 17 local, UTC and legacy field getters on 1,024 existing dates. Each
of six fresh JVM pairs ran 14 shuffled passes of 65,536 reads per getter. We discarded the
first six passes. Every getter had a lower median, with reductions ranging from 8.9% for
`getYear` to 28.1% for `getUTCMinutes`.

For the other 82 operations in that comparison, the method entry and instruction counts
matched exactly. The geometric mean of their median paired time ratios was 0.9998. We
retested seven cases where the ratio of medians or the median of paired ratios exceeded 1.03,
or `ad1fe82f` took longer in at least seven pairs. Across eight more pairs with
the same pre-warm, their median paired ratios ranged from 0.977 to 1.039. In ten further
pairs with synchronous compilation (`-Xbatch`), the range was 0.991 to 1.014.

### Callbacks of built-in functions

The table compares two builds. `04eb11ff` calls a callback for each element, or evaluates it step by
step if it only calculates. The other build is `4507a7e8`. It makes the callback a part of the loop,
as the [analysis](#analysis) describes, and it compares strings faster. On JDK 17, the two took
turns in nine rounds with the [same procedure](#procedure), and in three rounds on JDK 21 and 25.
The instruction columns give the JVM instructions that the engine executes per iteration once a loop
has generated code. The last three columns divide the time of the second build by that of the first.
The table shows the 24 operations that took less than 0.9 of their time on JDK 17.

| Operation | Instructions, `04eb11ff` | Instructions, `4507a7e8` | Change | Time, `04eb11ff` | Time, `4507a7e8` | Ratio, JDK 17 | Ratio, JDK 21 | Ratio, JDK 25 |
|---|--:|--:|--:|--:|--:|--:|--:|--:|
| forEach | 505,155 | 75,908 | −85% | 9.51 µs | 617 ns | 0.06 | 0.06 | 0.06 |
| reduce | 471,648 | 71,937 | −85% | 8.87 µs | 598 ns | 0.07 | 0.05 | 0.06 |
| Rest parameters | 19 | 17 | −8% | 0.66 ns | 0.05 ns | 0.08 | 0.08 | 0.08 |
| filter | 544,694 | 151,804 | −72% | 12.64 µs | 2.05 µs | 0.16 | 0.15 | 0.16 |
| map | 531,539 | 177,251 | −67% | 9.32 µs | 1.71 µs | 0.18 | 0.16 | 0.16 |
| Uint8Array read and write | 357 | 311 | −13% | 3.57 ns | 1.13 ns | 0.31 | 0.55 | 0.64 |
| Array destructuring | 32 | 27 | −15% | 0.24 ns | 0.08 ns | 0.35 | 0.35 | 0.36 |
| Indexed write | 114 | 93 | −18% | 1.32 ns | 0.63 ns | 0.48 | 0.48 | 0.48 |
| Float64Array read and write | 318 | 291 | −9% | 2.02 ns | 1.04 ns | 0.52 | 0.40 | 0.41 |
| switch on strings | 380 | 324 | −15% | 8.48 ns | 4.41 ns | 0.53 | 0.56 | 0.69 |
| Map.groupBy | 761,030 | 575,300 | −24% | 25.90 µs | 15.35 µs | 0.61 | 0.64 | 0.64 |
| Indexed read | 90 | 77 | −15% | 0.93 ns | 0.59 ns | 0.63 | 0.62 | 0.61 |
| Functions / Method call | 186 | 163 | −12% | 5.99 ns | 4.51 ns | 0.75 | 0.88 | 0.87 |
| Integer arithmetic | 37 | 34 | −8% | 0.44 ns | 0.34 ns | 0.78 | 0.76 | 0.76 |
| Function call | 24 | 20 | −15% | 0.46 ns | 0.36 ns | 0.79 | 0.77 | 0.75 |
| Global variable read and write | 24 | 20 | −15% | 0.44 ns | 0.35 ns | 0.81 | 0.79 | 0.79 |
| Closure variable read and write | 23 | 20 | −13% | 0.43 ns | 0.35 ns | 0.82 | 0.80 | 0.79 |
| try/catch, no throw | 23 | 20 | −12% | 0.42 ns | 0.35 ns | 0.83 | 0.83 | 0.80 |
| Loop iteration | 23 | 20 | −12% | 0.42 ns | 0.35 ns | 0.83 | 0.82 | 0.80 |
| Inherited method call | 195 | 189 | −3% | 1.59 ns | 1.35 ns | 0.86 | 0.88 | 0.87 |
| Property read, four shapes | 183 | 180 | −2% | 1.39 ns | 1.27 ns | 0.88 | 0.95 | 0.90 |
| Classes / Method call | 259 | 254 | −2% | 1.99 ns | 1.76 ns | 0.89 | 0.92 | 0.90 |
| Property read | 136 | 133 | −2% | 1.28 ns | 1.15 ns | 0.90 | 0.89 | 0.91 |
| Proxy get trap | 526 | 456 | −13% | 13.8 ns | 12.3 ns | 0.90 | 0.81 | 0.84 |

For the other 60 operations, the geometric mean of the ratios on JDK 17 is 0.979. The highest one is
1.04 for Date formatting, 58.3 ns against 59.7 ns. Over all 84 operations, the mean is 0.79 on JDK
17, 0.78 on JDK 21 and 0.78 on JDK 25.

**JVM instructions.** We counted them as for the [generated loop code](#generated-loop-code). All 84
operations returned the same results in both builds. For each element of `reduce`, `04eb11ff`
executes 472 JVM instructions, and `4507a7e8` 72, of which 30 are in the generated method. That
method reads the number, checks that it is an integer, adds it to a 64-bit register and counts. The
others belong to the read of the element. HotSpot compiles them into the same loop.

**Integers.** We measured the loop of `reduce` in plain Java, too, over an array of 1,000 doubles
that all hold integers. Adding them as doubles took 504 ns. Converting each one to an integer,
checking the conversion and adding a `long` took 295 ns. An addition of doubles takes several
cycles, and each one has to wait for the one before it. The conversions of different elements do not
depend on each other, so the processor overlaps them.

**Loops that store.** The generated code also keeps the counter of a loop that stores into arrays or
objects as an integer, like that of any other counted loop. An index then needs no conversion and no
check for a fraction. Where the counter becomes an object, for example in `{ x: i, y: i }`, the
position of that step matters. At the start of an iteration, it made the creation of such an object
take 8.4 ns. At the end of the one before, it takes 7.5 ns.

**Length of a batch.** Loading the registers, checking the conditions and storing the results takes
about 25 ns, however short the loop is. With batches of 1,024 instead of 256 iterations, an
iteration of the shortest loop took 0.35 ns instead of 0.42 ns. A batch also ends the exact range of
a sum. With at most 256 additions of 32-bit numbers in an iteration, 1,024 iterations add at most 2
to the power of 49. If the sum has not passed 2 to the power of 51 before, it stays far below 2 to
the power of 53, up to which a double holds every integer. The host can still interrupt a script as
early as before, because every iteration counts.

**String comparisons.** The text of a string is in a volatile field, because the parts of a long
concatenation are put together only when something needs the text. On ARM, the processor has to
finish a volatile read before it starts any later one, and C2 cannot move the read out of a loop.
`4507a7e8` has the text of all other strings in a `final` field as well. A comparison such as
`letters[i & 7] === 'c'` went from 2.7 to 1.8 ns in a loop of its own, one with words of different
lengths from 2.0 to 1.2 ns, and one of equal strings with 37 characters from 5.2 to 3.3 ns. A string
takes 32 bytes in both builds.

**Short arrays.** The table shows the nanoseconds that a call takes on an array of numbers, first
for `04eb11ff` and then for `4507a7e8`. They include the surrounding loop, the creation of the
callback and the new array of `map`. Each value is the median of three processes.

| Method | 1 element | 2 | 4 | 8 | 32 | 256 |
|---|--:|--:|--:|--:|--:|--:|
| `reduce` | 186 / 189 | 222 / 171 | 295 / 176 | 458 / 199 | 2,193 / 196 | 10,585 / 277 |
| `map` | 250 / 243 | 321 / 270 | 425 / 249 | 671 / 247 | 2,206 / 268 | 16,167 / 597 |

**Warm-up.** The table shows how many milliseconds a fresh JVM needs for a number of traversals of
1,000 elements, first for `04eb11ff` and then for `4507a7e8`. Each value is the median of nine
processes on JDK 17.

| Callback | 10 | 100 | 1,000 | 5,000 |
|---|--:|--:|--:|--:|
| `numbers.reduce((a, v) => a + v, 0)` | 4 / 6 | 11 / 23 | 32 / 30 | 85 / 39 |
| `numbers.filter((v) => v % 3 === 0)` | 8 / 8 | 51 / 30 | 175 / 42 | 510 / 60 |
| `objects.map((o) => o.v * 2)` | 7 / 8 | 44 / 30 | 176 / 43 | 523 / 64 |
| `words.forEach((w) => { s = (s + w.length) \| 0; })` | 8 / 7 | 43 / 27 | 202 / 33 | 548 / 41 |

### Promises and short loops

The tables compare two builds. `4507a7e8` runs the whole protocol of the specification for each
`then`, and starts to count the jumps of a loop anew in each call. The other build is `eff88e44`. On
JDK 17, the two took turns in nine rounds with the [same procedure](#procedure), and in three rounds
on JDK 21 and 25.

Per reaction, `Promise.then` went from 292 ns to 25.5 ns. The ratio is 0.09 on JDK 17, 0.09 on JDK
21 and 0.08 on JDK 25. For the other 83 operations, the geometric mean of the ratios is 0.995, 1.004
and 1.001. The highest one on JDK 17 is 1.03 for JSON.stringify, 486 ns against 486 ns. The times
are medians of all rounds, and the ratio is the median of the ratios of the rounds, so the two can
differ slightly. In the three rounds on JDK 21 and 25, the highest ratios were 1.24 for number
formatting and 1.19 for `Object.fromEntries`. Both builds run these two operations at different
speeds from process to process. After eight more rounds for the first one and twenty for the second,
the medians were 25.1 ns against 24.5 ns and 237 ns against 233 ns. All 84 operations returned the
same results in both builds.

**JVM instructions.** We counted them as for the [generated loop code](#generated-loop-code). For a
reaction of the chain, `4507a7e8` executes 5,670 JVM instructions, and `eff88e44` 859, of which 131
are in the two generated methods. The table shows where they are.

| Part of the work | `4507a7e8` | `eff88e44` |
|---|--:|--:|
| Call of `then` | 4,606 | 495 |
| Job: call of the handler, settling the promise | 1,153 | 362 |

The split comes from two scripts, one with a first promise that never settles, so that no job runs.
Their sum differs slightly from the count of the benchmark. In `4507a7e8`, a call of `then` creates
three functions, each with the properties `length` and `name`, and the classes for objects and their
layouts account for 1,570 of its instructions. In `eff88e44`, the check that `constructor`,
`Symbol.species` and `then` are the original ones takes about 160, and the generated method 54. In
`4507a7e8`, most instructions of a job belong to the frame of the handler and to the interpreter. In
`eff88e44`, the generated method executes 75 for the handler, and the rest take the job from the
queue, settle its promise and add the next job.

**Other uses of promises.** The columns on the right give the memory that the engine allocates. The
conditions are those of the table in the [analysis](#analysis).

| Code | Time, `4507a7e8` | Time, `eff88e44` | Ratio | Memory, `4507a7e8` | Memory, `eff88e44` |
|---|--:|--:|--:|--:|--:|
| `p = p.then(f)` | 284 ns | 25.4 ns | 0.09 | 1,091 B | 128 B |
| `p = p.then(f).then(g)`, two handlers in turn | 276 ns | 52.9 ns | 0.19 | 1,049 B | 289 B |
| `p = p.then((v) => (v + i) \| 0)`, a new closure each time | 332 ns | 103 ns | 0.31 | 1,249 B | 513 B |
| `p = p.then((v) => ({ n: v.n + 1 }))` | 387 ns | 60.1 ns | 0.16 | 1,278 B | 329 B |
| `settled.then(f)`, where `f` adds to a captured variable | 319 ns | 23.9 ns | 0.07 | 1,032 B | 105 B |
| `p = p.then(f).catch(g)`, where `f` throws | 485 ns | 262 ns | 0.54 | 1,162 B | 393 B |
| `new Promise((resolve) => resolve(i)).then(f)` | 562 ns | 391 ns | 0.70 | 2,002 B | 990 B |
| `await Promise.all(eight)`, per element | 360 ns | 156 ns | 0.43 | 2,075 B | 649 B |
| `await i`, a number | 82.0 ns | 70.5 ns | 0.86 | 167 B | 128 B |
| `await g(i)`, an async function | 191 ns | 149 ns | 0.78 | 509 B | 477 B |

**Length of a loop.** A function contains the loop, and a script calls it again and again. The table
shows the nanoseconds per iteration for different numbers of iterations, first for `4507a7e8` and
then for `eff88e44`. They include the call, which is why short loops cost more per iteration. Each
value is the median of three processes.

| Loop | 2 | 4 | 8 | 16 | 32 | 64 | 128 | 250 | 1,000 |
|---|--:|--:|--:|--:|--:|--:|--:|--:|--:|
| `for (let i = 0; i < a.length; i++) s = (s + a[i]) \| 0` | 353.7 / 323.0 | 212.3 / 203.5 | 141.4 / 122.5 | 97.4 / 48.8 | 92.7 / 21.9 | 83.2 / 12.2 | 66.4 / 6.36 | 77.2 / 3.19 | 18.5 / 1.18 |
| `for (const o of a) s = (s + o.v + o.w.length) \| 0` | 413.3 / 395.6 | 257.6 / 255.1 | 166.6 / 164.7 | 128.6 / 55.6 | 110.6 / 29.7 | 89.3 / 16.1 | 102.4 / 9.24 | 98.9 / 6.12 | 25.4 / 4.66 |

**Warm-up.** The table shows how many milliseconds a fresh engine needs for a number of reactions in
chains of 1,000. Each value is the median of nine processes on JDK 17.

| Build | 1,000 | 10,000 | 100,000 | 1,000,000 |
|---|--:|--:|--:|--:|
| `4507a7e8` | 49 | 66 | 158 | 455 |
| `eff88e44` | 45 | 54 | 83 | 152 |

### Copies, updated properties and calls of built-in functions

The tables of this section compare two builds. The first is `eff88e44`, and the other one is the
build of this document. On JDK 17, the two took turns in nine rounds with the
[same procedure](#procedure), and in three rounds on JDK 21 and 25. The table has the operations
whose times differ, and the last three columns have the ratios on each JDK.

| Operation | `eff88e44` | This build | JDK 17 | JDK 21 | JDK 25 |
|---|--:|--:|--:|--:|--:|
| Object spread | 179 ns | 7.64 ns | 0.04 | 0.04 | 0.04 |
| Object.keys | 113 ns | 8.89 ns | 0.08 | 0.08 | 0.08 |
| Private field | 6.68 ns | 0.33 ns | 0.05 | 0.06 | 0.06 |
| Functions / Method call | 4.42 ns | 0.36 ns | 0.08 | 0.08 | 0.09 |
| Spread arguments | 4.18 ns | 0.85 ns | 0.20 | 0.20 | 0.21 |
| Spread copy | 750 ns | 477 ns | 0.63 | 0.91 | 0.89 |
| Spread into characters | 264 ns | 241 ns | 0.93 | 0.79 | 0.86 |
| Number formatting | 23.7 ns | 18.2 ns | 0.77 | 0.91 | 0.97 |
| String to number | 11.6 ns | 10.8 ns | 0.93 | 0.94 | 0.92 |
| replace, string pattern | 31.5 ns | 29.7 ns | 0.94 | 0.93 | 0.93 |
| JSON.stringify | 492 ns | 420 ns | 0.83 | 0.91 | 0.89 |

For the other 73 operations, the geometric mean of the ratios is 0.989 on JDK 17, 0.946 on JDK 21
and 0.962 on JDK 25. The highest one on JDK 17 is 1.26 for Math functions, 3.85 ns against 4.82 ns.
The times are medians of all rounds, and the ratio is the median of the ratios of the rounds, so the
two can differ slightly. The Math functions and `try/catch` without a throw run at one of two
speeds, depending on the process, although both builds generate the same bytecode for these loops.
In sixteen more rounds of the former, the median of the ratios was 1.00. In twelve more rounds,
`toUpperCase` took 20.4 ns against 22.2 ns on JDK 17, 19.7 ns against 21.0 ns on JDK 21, and 18.3 ns
against 16.9 ns on JDK 25. On JDK 21 and 25, a few operations ran at the lower of two speeds in most
of the three rounds of `eff88e44`, such as the `Float64Array` loop, `toUpperCase` and `switch` on
strings. That lowers the two means. All 84 operations returned the same results in both builds.

#### Copies of objects

`eff88e44` goes through the properties of the source, looks up each of them there and adds it to the
copy.

**JVM instructions.** We counted them as for the [generated loop code](#generated-loop-code). For
the copy, `eff88e44` executes 3,978 JVM instructions per iteration, and this build 338, of which 79
are in the generated method. For `Object.keys`, they are 2,630, 318 and 43.

For the copy, `eff88e44` spends more than 2,200 of its instructions on names and attributes. It
looks up each name in the layouts of both objects, which takes about 1,000, creates and reads a
descriptor for each property, which takes about 900, and compares the names. The interpreter needs
another 800. This build looks up no name. The generated method checks that `o` still has a layout
which the loop has met, reads the four values, creates the object with its final layout and stores
it in the array. For `Object.keys`, `eff88e44` creates a string object for each of the eight names
in every call, and this build copies the list that the layout keeps.

**Other uses.** The columns on the right give the memory that the engine allocates. The conditions
are those of the table in the [analysis](#analysis).

| Code | Time, `eff88e44` | Time, this build | Ratio | Memory, `eff88e44` | Memory, this build |
|---|--:|--:|--:|--:|--:|
| `h[k] = { ...o }`, four properties | 174 ns | 7.9 ns | 0.05 | 310 B | 80 B |
| `Object.keys(o).length`, eight properties | 115 ns | 11.7 ns | 0.10 | 471 B | 144 B |
| `h[k] = { ...o }`, 100 properties | 2.50 µs | 55.9 ns | 0.02 | 8,576 B | 1,512 B |
| `state = { ...state, count: state.count + 1 }`, four properties | 219 ns | 10.8 ns | 0.05 | 333 B | 104 B |
| `h[k] = { ...a, ...b, d: i }`, two properties each | 210 ns | 9.3 ns | 0.04 | 351 B | 104 B |
| `const { a, ...rest } = o; h[k] = rest`, four properties | 324 ns | 7.2 ns | 0.02 | 621 B | 80 B |
| `h[k] = { ...list[i & 3], d: i }`, four layouts | 150 ns | 11.0 ns | 0.07 | 248 B | 104 B |
| `list.map((o) => ({ ...o, seen: true }))`, per element | 196 ns | 12.3 ns | 0.06 | 608 B | 98 B |
| `h[k] = { ...o, [name]: i }`, four properties | 217 ns | 158 ns | 0.73 | 472 B | 264 B |
| `h[k] = Object.assign({}, o)`, four properties | 179 ns | 96.5 ns | 0.54 | 207 B | 127 B |
| `Object.values(o).length`, eight properties | 120 ns | 23.8 ns | 0.20 | 295 B | 224 B |
| `Object.entries(o).length`, eight properties | 334 ns | 90.9 ns | 0.27 | 1,501 B | 1,184 B |
| `for (const k in o) s = (s + o[k]) \| 0`, four properties | 648 ns | 349 ns | 0.54 | 1,663 B | 252 B |
| `JSON.stringify(o)`, four numbers | 272 ns | 213 ns | 0.78 | 519 B | 415 B |

**Number of properties.** The table shows the times for `eff88e44` first and then for this build.

| Operation | 4 | 16 | 64 | 100 | 1,000 |
|---|--:|--:|--:|--:|--:|
| `{ ...o }` | 162 ns / 7.8 ns | 396 ns / 12.3 ns | 1.16 µs / 15.2 ns | 2.51 µs / 55.3 ns | 38.0 µs / 382 ns |
| `Object.keys(o)` | 103 ns / 11.9 ns | 142 ns / 12.7 ns | 277 ns / 15.6 ns | 397 ns / 17.4 ns | 3.51 µs / 100 ns |
| `Object.assign({}, o)` | 193 ns / 98.1 ns | 427 ns / 121 ns | 1.62 µs / 110 ns | 3.20 µs / 140 ns | 31.9 µs / 468 ns |
| `const { key0, ...rest } = o` | 323 ns / 7.4 ns | 585 ns / 38.4 ns | 1.40 µs / 108 ns | 2.78 µs / 326 ns | 35.8 µs / 3.37 µs |

**Warm-up.** The table shows how many milliseconds a fresh engine needs for a number of copies
`{ ...o }` in calls of 1,000 iterations. Each value is the median of nine processes on JDK 17.

| Build | 1,000 | 10,000 | 100,000 | 1,000,000 |
|---|--:|--:|--:|--:|
| `eff88e44` | 39 | 49 | 106 | 265 |
| This build | 43 | 50 | 76 | 108 |

#### Properties that a loop updates

`eff88e44` stores each value of a property at the end of its iteration. It has a loop of its own for
methods with the exact form `return ++this.#x`.

**JVM instructions.** For the private field, `eff88e44` executes 157 JVM instructions per iteration,
and this build 27, of which 25 are in the generated method. For `calc.add(i)`, they are 164, 21 and
19.

The table shows where the instructions of `calc.add(i)` are.

| Part of the work | `eff88e44` | This build |
|---|--:|--:|
| Generated method | 57 | 19 |
| Checks of the layout, reading and replacing the value | 81 | 0 |
| Creation of the object for the number | 22 | 0 |
| Per batch | 2 | 2 |

For the private field, the 25 instructions of the generated method are the complete loop. It
contains no call, no read or write of the object and no creation of an object. This is its JVM
bytecode, with names for the local variables:

```text
iload count;  aload batch;  getfield limit;  if_icmpge end
aload virtualMachine;  getfield interruptCounter;  istore poll
iload field;  i2l;  lconst_1;  ladd;  l2i;  istore field
iload s;  i2l;  iload field;  i2l;  ladd;  lstore t;  lload t;  l2i;  istore s
iinc i 1;  iinc count 1;  goto start
```

The code before the loop reads the field into a register, and the code after it writes the last
value back. The benchmark keeps the counter in a local variable. If a script keeps it in a global
`const` instead, `eff88e44` runs the loop in the interpreter and executes 1,621 instructions per
iteration. In this build, they are 27 in both cases.

**Other loops.** The columns on the right give the memory that the engine allocates per iteration.

| Loop | Time, `eff88e44` | Time, this build | Ratio | Memory, `eff88e44` | Memory, this build |
|---|--:|--:|--:|--:|--:|
| `s = (s + counter.increment()) \| 0`, a private field | 6.5 ns | 0.4 ns | 0.057 | 2 B | 0 B |
| `s = (s + meter.add(i & 3)) \| 0`, two private fields | 234 ns | 0.4 ns | 0.002 | 275 B | 0 B |
| `o.x += i & 7` | 5.4 ns | 0.3 ns | 0.057 | 24 B | 0 B |
| `o.y = i` | 3.3 ns | 0.1 ns | 0.017 | 24 B | 0 B |
| `for (const v of list) { stats.count++; stats.sum += v; … }` | 9.2 ns | 1.4 ns | 0.151 | 58 B | 10 B |
| `list.forEach((v) => { stats.count++; stats.sum += v; })` | 9.0 ns | 0.7 ns | 0.081 | 49 B | 1 B |
| `o.x += 1; s = (s + p.x) \| 0`, two objects | 58.6 ns | 0.1 ns | 0.002 | 71 B | 0 B |
| `s = (s + counters[i & 7].increment()) \| 0` | 85.2 ns | 5.5 ns | 0.065 | 89 B | 24 B |
| `list[i & 7].y++` | 5.0 ns | 4.6 ns | 0.913 | 24 B | 24 B |

In both builds, the last loop takes about 4.2 ns in one process and 5.0 ns in another. Its times are
medians of twenty processes.

**Length of a loop.** A function contains the loop with `counter.increment()`, and a script calls it
again and again. The table shows the time per iteration, including the call.

| Build | 20 iterations | 100 iterations | 1,000 iterations |
|---|--:|--:|--:|
| `eff88e44` | 67.6 ns | 65.8 ns | 26.2 ns |
| This build | 19.7 ns | 4.5 ns | 0.8 ns |

In `eff88e44`, a function whose loop has about 1,000 iterations lost its early start again and
again. This build keeps it. HotSpot then sees the first iterations of a loop, too, and compiles the
branches that only they take. That is why `clamp(i, 5, 50)` in the [analysis](#analysis) takes 0.3
ns, and 0.04 ns in `eff88e44`, where the interpreter always runs those iterations. With the bounds
500 and 900, both builds take 0.35 ns.

**Warm-up.** The table shows how many milliseconds a fresh engine needs for a number of calls of
`counter.increment()`, with 1,000 iterations per call of the function with the loop. Each value is
the median of nine processes on JDK 17.

| Build | 1,000 | 10,000 | 100,000 | 1,000,000 |
|---|--:|--:|--:|--:|
| `eff88e44` | 39 | 44 | 79 | 154 |
| This build | 46 | 48 | 64 | 75 |

#### Calls of built-in functions

In `eff88e44`, one method of the engine calls all functions that work on primitive values and run no
script. HotSpot makes such a function a part of the loop only as long as the method has called no
more than two of them. The generated code of this build calls the function itself. Two changes are
independent of loops: `toFixed` writes its digits straight into an array, and a spread puts strings
into the new array as a block. Each case ran alone in a fresh process, three times per build.

| Code | `eff88e44` | This build | Ratio |
|---|--:|--:|--:|
| `(i * 0.37).toFixed(2).length` | 21.9 ns | 18.5 ns | 0.84 |
| `((i & 1023) / 1024).toFixed(6).length` | 20.8 ns | 18.8 ns | 0.90 |
| `parseInt(numbers[i & 7], 10)` | 10.1 ns | 8.8 ns | 0.87 |
| `i.toString(16).length` | 15.6 ns | 12.5 ns | 0.80 |
| `numbers[i & 7].padStart(8, '0').length` | 46.3 ns | 48.0 ns | 1.04 |
| `names[i & 7].toUpperCase().charCodeAt(1)` | 14.4 ns | 13.7 ns | 0.95 |
| `names[i & 7].indexOf('ta')` | 5.6 ns | 5.1 ns | 0.91 |
| `names[i & 7].startsWith('ga')` | 3.9 ns | 3.3 ns | 0.85 |
| `slice`, `lastIndexOf`, `toFixed` and `parseInt` in one iteration | 39.7 ns | 32.9 ns | 0.83 |
| `[...names[i & 7]].length` | 224 ns | 191 ns | 0.85 |

### Iteration in built-ins

We compared `1f048d10` (before) with `34a08eff` (after) on JDK 17. Each build ran the
common-operations benchmark six times, alternating which build ran first. The table shows
the ten operations that exercised the changed iterator paths.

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

### `using` declarations

We compared `34a08eff` (before) with `977ad3c5` (after) on JDK 17. Each build ran the
disposal benchmark six times in alternating order. The `await using` row uses twenty runs
per build with eleven samples each. The measured ranges for that row overlapped at
515–594 ns before and 525–575 ns after. [Disposal benchmark](../src/test/resources/performance/disposal-operations.js)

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

### JDK version

On 15 December 2026 we ran all 84 operations once per JDK on `744a1ec1`.
Each run started a fresh JVM with `-Xmx2g -Xss8m` and used the qjs4j command-line interpreter
with the same warm-up and five-sample defaults as the three-engine run.
All 84 checksums matched on all three JDKs. The ratios compare the per-operation medians
against the JDK 17 run from this series. The one-minute load average at startup was
34.8 for JDK 17, 29.5 for JDK 21 and 22.1 for JDK 25. With one run per JDK, we cannot separate
the effects of the JDK and the workload on the machine.

| JDK | qjs4j time relative to JDK 17, geometric mean | Operations faster than on JDK 17 |
|---|--:|--:|
| Corretto 17.0.16 | 1.00 | — |
| Corretto 21.0.9 | 1.10 | 12 of 84 |
| Corretto 25.0.1 | 1.09 | 15 of 84 |

To repeat the JDK comparison, run `./gradlew compileJava` and use each JDK's `java` executable
with the following arguments.

```bash
java -Xmx2g -Xss8m -cp build/classes/java/main com.caoccao.qjs4j.cli.QuickJSInterpreter \
  src/test/resources/performance/common-operations.js --tsv
```

### Warm-up, steady state and memory

On 3 December 2026 we compared `977ad3c5` (before) with `b55e2a6c` (after).

#### Time to first result

Each build ran five times per JDK, alternating the order. Every run started a fresh JVM
with `-Xmx2g -Xss8m`. Each cell gives the median time in milliseconds before and after
the change. “All rounds” includes the first round. [Warm-up workloads](../src/test/resources/performance/warm-up.js)

| Workload | JDK 17, first round | JDK 17, all rounds | JDK 21, first round | JDK 21, all rounds | JDK 25, first round | JDK 25, all rounds |
|---|--:|--:|--:|--:|--:|--:|
| Recursive `fib(25)`, 30 rounds | 91 → 70 | 1,074 → 929 | 166 → 66 | 1,084 → 986 | 160 → 67 | 1,133 → 937 |
| `for...in` over 1,000 keys, 100 times a round, 30 rounds | 76 → 76 | 583 → 532 | 87 → 79 | 1,022 → 504 | 85 → 69 | 819 → 500 |
| Throw and catch an `Error`, 50,000 times a round, 30 rounds | 69 → 61 | 632 → 632 | 85 → 68 | 927 → 733 | 85 → 61 | 890 → 584 |
| A method call, 1,000,000 times a round, 12 rounds | 385 → 261 | 2,524 → 2,459 | 922 → 253 | 3,093 → 2,475 | 766 → 215 | 3,162 → 2,115 |
| `new` of a class and a method call, 300,000 times a round, 12 rounds | 262 → 278 | 1,361 → 1,143 | 363 → 244 | 1,417 → 1,114 | 367 → 221 | 1,777 → 1,207 |

#### Steady state

We compared warmed-up times for the same 84 operations on each JDK, alternating which build
ran first. The ratios are geometric means across operations. The counts show how many
operations changed by more than 3% in either direction. [Common operations](../src/test/resources/performance/common-operations.js)

| JDK | Time relative to before, geometric mean | Faster by more than 3% | Slower by more than 3% |
|---|--:|--:|--:|
| Corretto 17.0.16 | 0.85 | 70 of 84 | 4 |
| Corretto 21.0.9 | 0.88 | 67 of 84 | 4 |
| Corretto 25.0.1 | 0.82 | 76 of 84 | 4 |

#### Memory

On JDK 17 we measured the heap retained after a full collection. The context row gives the
size of one live context. The object and collection rows report bytes per item, measured
with 200,000 items of each kind.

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

### Interpreter dispatch on HotSpot

On 5 December 2026 we compared `7df8cadd` (before) with `49f2defe` (after) on Corretto
17.0.16, 21.0.9 and 25.0.1. The two benchmark JARs differed only in `Interpreter.class`.
The 84-operation benchmark ran in three fresh JVMs per build and JDK, with
`--prewarm-ms=30 --warmup-ms=250 --sample-ms=55 --samples=5`. All verification checksums
matched. The warm-up benchmark ran in six fresh JVMs per build and JDK. For each workload
we summed its round times. Both percentage columns use geometric means of after/before
ratios, with equal weight per operation or workload.

| Corretto JDK | Integer arithmetic, before → after (ns/op) | Time across 84 operations | Faster by >3% | Slower by >3% | Time across 5 warm-up workloads |
|---|---:|---:|---:|---:|---:|
| 17 | 110.7 → 105.0 | -8.0% | 57 | 9 | -8.8% |
| 21 | 111.8 → 90.6 | -14.7% | 69 | 1 | -9.0% |
| 25 | 104.1 → 95.0 | -8.6% | 67 | 0 | -3.0% |

On JDK 17, BigInt arithmetic went from 141.1 to 176.4 ns per operation in the full suite.
In isolation with longer warm-up and sampling it went from 166.9 to 127.4 ns across four
fresh JVMs per build. [Original measurement and reproduction commands](https://github.com/caoccao/qjs4j/blob/49f2defe8ed91bb83c7eda6bbb4ecacda1f2007e/docs/performance.md#comparing-two-builds)
