# Performance

We measured 84 JavaScript operations in QuickJS and V8 on 27 December 2026 and in qjs4j on 28
December. V8 ran through Javet. All three engines ran the same benchmark functions. The
[test environment](#test-environment) lists the engine versions. [Reproducing](#reproducing)
describes the standard benchmark and how its timing differs from the measurements here.

## Summary

| Comparison | Geometric mean of time ratios | Range | Left side faster in |
|---|--:|--:|--:|
| qjs4j ÷ QuickJS | **0.13×** | 0.001× – 0.69× | 84 of 84 |
| qjs4j ÷ V8 | **2.10×** | 0.06× – 29.3× | 17 of 84 |
| QuickJS ÷ V8 | **16.2×** | 0.99× – 827× | 1 of 84 |

Each ratio divides the first engine's time by the second engine's time for the same operation.
The geometric mean gives all 84 operations equal weight. For example, qjs4j took
0.35× QuickJS's time to parse JSON and 0.03× its time for a loop iteration.

## Test environment

| Item | Value |
|---|---|
| Date | 2026-12-27 for QuickJS and V8, 2026-12-28 for qjs4j |
| Machine | MacBook Pro (Mac16,5), Apple M4 Max, 16 cores (12 performance, 4 efficiency), 64 GB memory |
| Operating system | macOS 27.2.1 (build 26B131), arm64 |
| Power | AC power, Low Power Mode off |
| System load | Shared desktop. Other programs used between 3.7 and 7.9 of the 16 cores on average during the QuickJS and V8 rounds, and between 1.8 and 4.4 during the qjs4j rounds. |

| Engine | Version | Configuration |
|---|---|---|
| qjs4j | 0.3.0 development build (git `309f076f` with generated code for simple loops and typed arrays) | Default `JSRuntime` and `JSContext`. Amazon Corretto 17.0.16 (OpenJDK 64-Bit Server VM 17.0.16+8-LTS), `-Xmx2g -Xss8m`, default G1 garbage collector and tiered JIT compilation. |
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
| Loop iteration | `for (let i = 0; i < n; i++)` | 14.6 ns | 0.41 ns | 0.27 ns | 0.03× | 1.52× |
| Integer arithmetic | `(s + (i * 31 ^ i >> 3)) \| 0` | 19.4 ns | 0.43 ns | 0.29 ns | 0.02× | 1.48× |
| Floating-point arithmetic | `x = x * 0.999 + i * 0.001` | 23.3 ns | 1.50 ns | 1.46 ns | 0.06× | 1.03× |
| Math functions | `Math.floor(Math.sqrt(i))` | 34.8 ns | 4.95 ns | 0.61 ns | 0.14× | 8.17× |
| BigInt arithmetic | `b = (b * 3n + 1n) % 1000003n` | 21.3 ns | 9.13 ns | 5.14 ns | 0.43× | 1.77× |
| Number to string | `String(i)` | 56.9 ns | 8.53 ns | 11.2 ns | 0.15× | 0.76× |
| String to number | `parseInt('12345', 10)` | 59.4 ns | 11.9 ns | 4.83 ns | 0.20× | 2.47× |
| Number formatting | `x.toFixed(2)` | 83.3 ns | 24.9 ns | 43.6 ns | 0.30× | 0.57× |

### Functions

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Global variable read and write | `g = (g + i) \| 0` | 15.5 ns | 0.43 ns | 6.72 ns | 0.03× | 0.06× |
| Closure variable read and write | `c = (c + i) \| 0` | 15.3 ns | 0.42 ns | 6.75 ns | 0.03× | 0.06× |
| Function call | `add(s, i)` | 23.6 ns | 0.45 ns | 4.80 ns | 0.02× | 0.09× |
| Method call | `calc.add(i)` | 30.9 ns | 5.84 ns | 4.80 ns | 0.19× | 1.22× |
| Closure creation | `holder[k] = () => i` | 170 ns | 22.0 ns | 5.12 ns | 0.13× | 4.31× |
| Recursive calls, fib(20) | `fib(20) — 21,891 calls` | 365.94 µs | 204.24 µs | 42.07 µs | 0.56× | 4.85× |
| Function.prototype.call | `add.call(null, s, i)` | 34.1 ns | 6.12 ns | 7.75 ns | 0.18× | 0.79× |
| Rest parameters | `count(i, i, i)` | 111 ns | 0.65 ns | 0.31 ns | 0.006× | 2.07× |
| Spread arguments | `add(...pair)` | 309 ns | 4.37 ns | 7.97 ns | 0.01× | 0.55× |

### Objects

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Object literal creation | `{ x: i, y: i }` | 116 ns | 7.44 ns | 3.09 ns | 0.06× | 2.41× |
| Property read | `o.x — one shape` | 20.0 ns | 1.25 ns | 0.46 ns | 0.06× | 2.72× |
| Property read, four shapes | `o.x — four shapes` | 19.6 ns | 1.37 ns | 0.88 ns | 0.07× | 1.57× |
| Property write | `o.y = i` | 16.6 ns | 4.71 ns | 0.57 ns | 0.28× | 8.33× |
| Computed property read | `o[key]` | 32.2 ns | 8.29 ns | 5.16 ns | 0.26× | 1.61× |
| Property addition | `o = {}; o.a = i; o.b = i; o.c = i` | 170 ns | 7.73 ns | 3.53 ns | 0.05× | 2.19× |
| Property deletion | `delete o.a` | 136 ns | 7.08 ns | 81.3 ns | 0.05× | 0.09× |
| in operator | `key in o` | 32.2 ns | 12.1 ns | 3.79 ns | 0.37× | 3.18× |
| Getter | `o.value — get value()` | 33.5 ns | 12.3 ns | 6.06 ns | 0.37× | 2.02× |
| Inherited method call | `o.m() — 3 prototypes up` | 33.1 ns | 1.54 ns | 0.63 ns | 0.05× | 2.45× |
| Object destructuring | `const { x, y } = o` | 36.6 ns | 1.73 ns | 0.55 ns | 0.05× | 3.16× |
| Object spread | `{ ...o } — 4 properties` | 302 ns | 184 ns | 8.14 ns | 0.61× | 22.6× |
| Object.keys | `Object.keys(o) — 8 properties` | 505 ns | 111 ns | 5.46 ns | 0.22× | 20.4× |
| Object.fromEntries | `Object.fromEntries(entries) — 8 entries` | 740 ns | 224 ns | 272 ns | 0.30× | 0.82× |
| Proxy get trap | `proxy.x` | 53.0 ns | 15.2 ns | 11.0 ns | 0.29× | 1.38× |

### Arrays

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Array literal creation | `[i, i + 1, i + 2]` | 104 ns | 10.6 ns | 4.54 ns | 0.10× | 2.33× |
| Indexed read | `a[i & 1023]` | 18.2 ns | 0.91 ns | 0.35 ns | 0.05× | 2.58× |
| Indexed write | `a[i & 1023] = i` | 14.2 ns | 1.29 ns | 0.39 ns | 0.09× | 3.30× |
| push and pop | `a.push(i); a.pop()` | 49.5 ns | 6.01 ns | 4.80 ns | 0.12× | 1.25× |
| Append to a growing array | `a.push(i) — up to 1,024 elements` | 31.5 ns | 8.32 ns | 1.70 ns | 0.26× | 4.88× |
| for...of | `for (const v of a) — 1,000 elements` | 16.70 µs | 869 ns | 334 ns | 0.05× | 2.60× |
| forEach | `a.forEach(f) — 1,000 elements` | 23.27 µs | 9.24 µs | 6.82 µs | 0.40× | 1.36× |
| map | `a.map(f) — 1,000 elements` | 31.25 µs | 9.08 µs | 1.47 µs | 0.29× | 6.17× |
| filter | `a.filter(f) — 1,000 elements` | 28.46 µs | 12.39 µs | 1.04 µs | 0.44× | 11.9× |
| reduce | `a.reduce(f, 0) — 1,000 elements` | 20.20 µs | 8.60 µs | 293 ns | 0.43× | 29.3× |
| sort | `a.slice().sort((x, y) => x - y) — 1,000 numbers` | 175.13 µs | 85.53 µs | 63.68 µs | 0.49× | 1.34× |
| indexOf | `a.indexOf(999) — 1,000 elements` | 1.89 µs | 215 ns | 84.1 ns | 0.11× | 2.56× |
| Spread copy | `[...a] — 1,000 elements` | 9.56 µs | 744 ns | 77.6 ns | 0.08× | 9.59× |
| Array destructuring | `[x, y] = [y, x]` | 225 ns | 0.26 ns | 0.27 ns | 0.001× | 0.95× |

### Strings

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Concatenation | `s += 'ab' — up to 2 KB` | 64.7 ns | 14.7 ns | 2.15 ns | 0.23× | 6.83× |
| Template literal | `` `id-${i}-${k}` `` | 153 ns | 34.9 ns | 8.00 ns | 0.23× | 4.36× |
| charCodeAt | `s.charCodeAt(i & 1023)` | 29.7 ns | 3.17 ns | 0.97 ns | 0.11× | 3.27× |
| slice | `s.slice(k, k + 16)` | 77.5 ns | 10.1 ns | 2.50 ns | 0.13× | 4.04× |
| indexOf | `s.indexOf(needle, k) — 1,006 characters` | 850 ns | 337 ns | 262 ns | 0.40× | 1.28× |
| split and join | `line.split(',').join(';') — 8 fields` | 891 ns | 460 ns | 72.5 ns | 0.52× | 6.34× |
| toUpperCase | `s.toUpperCase() — 16 characters` | 107 ns | 22.4 ns | 24.7 ns | 0.21× | 0.90× |
| replace, string pattern | `s.replace('o', '0')` | 139 ns | 31.4 ns | 21.0 ns | 0.23× | 1.50× |
| Spread into characters | `[...s] — 16 characters` | 1.14 µs | 274 ns | 35.3 ns | 0.24× | 7.75× |

### RegExp

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| test | `/^[a-z]+\d+$/.test(id)` | 162 ns | 15.4 ns | 10.6 ns | 0.10× | 1.46× |
| exec with captures | `/(\d{4})-(\d{2})-(\d{2})/.exec(date)` | 366 ns | 54.7 ns | 35.5 ns | 0.15× | 1.54× |
| Global replace | `s.replace(/a/g, 'A') — 100 characters` | 925 ns | 423 ns | 94.4 ns | 0.46× | 4.48× |

### Classes

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Instance creation | `new Point(i, i)` | 142 ns | 6.94 ns | 3.25 ns | 0.05× | 2.14× |
| Subclass instance creation | `new Point3(i, i, i) — calls super()` | 230 ns | 7.25 ns | 3.64 ns | 0.03× | 1.99× |
| Method call | `p.sum()` | 41.2 ns | 1.93 ns | 0.56 ns | 0.05× | 3.42× |
| Private field | `++this.#count` | 36.8 ns | 6.75 ns | 0.77 ns | 0.18× | 8.83× |
| instanceof | `o instanceof Point` | 31.5 ns | 7.59 ns | 1.55 ns | 0.24× | 4.91× |

### Collections

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Map set and get | `m.set(k, i); m.get(j) — integer keys` | 63.0 ns | 19.2 ns | 6.82 ns | 0.31× | 2.82× |
| Map get, string keys | `m.get(key)` | 38.7 ns | 5.62 ns | 3.70 ns | 0.14× | 1.52× |
| Set add and has | `set.add(k); set.has(j)` | 61.1 ns | 17.5 ns | 7.07 ns | 0.29× | 2.47× |
| Map iteration | `for (const [k, v] of m) — 1,000 entries` | 218.68 µs | 5.00 µs | 5.39 µs | 0.02× | 0.93× |
| Set from an array | `new Set(a) — 1,000 elements` | 54.59 µs | 13.15 µs | 9.05 µs | 0.24× | 1.45× |
| Spread a Set | `[...set] — 1,000 values` | 14.51 µs | 4.32 µs | 800 ns | 0.30× | 5.40× |
| Map.groupBy | `Map.groupBy(a, f) — 1,000 elements` | 44.09 µs | 23.97 µs | 11.88 µs | 0.54× | 2.02× |

### Control flow

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Generator | `for (const v of gen()) — per value` | 28.7 ns | 6.26 ns | 8.33 ns | 0.22× | 0.75× |
| switch on strings | `switch (s) { case 'a': … }` | 51.9 ns | 7.90 ns | 1.09 ns | 0.15× | 7.26× |
| try/catch, no throw | `try { … } catch (e) { … }` | 16.5 ns | 0.41 ns | 0.27 ns | 0.03× | 1.53× |
| throw and catch an Error | `throw new Error('boom')` | 1.00 µs | 254 ns | 619 ns | 0.25× | 0.41× |

### JSON

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| JSON.stringify | `JSON.stringify(o) — 5 fields` | 1.40 µs | 473 ns | 76.0 ns | 0.34× | 6.22× |
| JSON.parse | `JSON.parse(s) — 73 characters` | 1.44 µs | 506 ns | 233 ns | 0.35× | 2.18× |

### Typed arrays

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Float64Array read and write | `f[k] = f[j] * 0.5 + i` | 36.6 ns | 2.02 ns | 0.55 ns | 0.06× | 3.67× |
| Uint8Array read and write | `u[k] = (u[j] + i) & 255` | 29.3 ns | 3.48 ns | 0.47 ns | 0.12× | 7.33× |

### Dates

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Date.now() | `Date.now()` | 23.3 ns | 16.0 ns | 23.5 ns | 0.69× | 0.68× |
| Date construction | `new Date(ms).getUTCDay()` | 139 ns | 6.74 ns | 43.4 ns | 0.05× | 0.16× |
| Date formatting | `new Date(ms).toISOString()` | 380 ns | 56.7 ns | 341 ns | 0.15× | 0.17× |

### Async

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| await a value | `await i` | 727 ns | 94.0 ns | 16.5 ns | 0.13× | 5.69× |
| Promise.then | `p = p.then(f) — per reaction` | 663 ns | 295 ns | 12.6 ns | 0.44× | 23.3× |

### Eval

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Indirect eval | `(0, eval)('1 + 2 * 3')` | 1.63 µs | 295 ns | 169 ns | 0.18× | 1.75× |

### Variation

For each operation we measured two kinds of variation.

- **Within a run** we divided the difference between the slowest and fastest samples by the median of the samples.
- **Between runs** we divided the largest round median by the smallest and subtracted one.

| Engine | Within a run, median | Between runs, median | Between runs, largest |
|---|--:|--:|---|
| QuickJS | 2.0% | 1.9% | 4.7% (Strings / toUpperCase) |
| qjs4j | 8.0% | 6.5% | 40.5% (Control flow / Generator) |
| V8 (Javet) | 3.0% | 2.5% | 18.5% (Collections / Spread a Set) |

For qjs4j, the widest spread was 40.5% for **Generator**. Eight of its nine round medians lie
between 5.79 ns and 6.68 ns, and the highest is 8.13 ns. HotSpot can compile the same loop
differently in fresh JVMs. The range for qjs4j covers nine rounds with changing batch sizes, and the
ranges for the other two engines cover three. Small differences in the tables may fall within normal
run-to-run variation.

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

**Tight loops.** One loop iteration took 14.6 ns in QuickJS, 0.41 ns in qjs4j and 0.27 ns in V8.
The measurements include the loop around each operation.

**String switches.** The loop cycled through eight strings. Four matched a literal case and
four selected the default. Each iteration, including the array read and addition, took
51.9 ns in QuickJS, 7.90 ns in qjs4j and 1.09 ns in V8. qjs4j took 0.15× QuickJS's time.

**Indexed reads.** The loop read `a[i & 1023]` from a 1,024-element array and added each value
to a running sum. It converted the sum to a signed 32-bit integer with `| 0` on each iteration.
An iteration took 18.2 ns in QuickJS, 0.91 ns in qjs4j and 0.35 ns in V8.
qjs4j took 0.05× QuickJS's time.

**Numeric array loops.** A counted loop can read elements from ordinary arrays and from typed
arrays, and store the results into variables or elements. The numbers stay in registers. Once the
loop has generated code, the class of a typed array and the way an ordinary array keeps its elements
decide which instructions come first, so an access creates no object for a number.

A typed array converts what a loop stores, and two typed arrays can share a buffer. If an iteration
reads an element that it has just stored, or if it stores into one view and then reads another view
of the same buffer, the interpreter runs the iteration. It also takes over at a hole, an index
outside of the array or a value of another type.

The read and write loop took 29.3 ns in QuickJS, 3.48 ns in qjs4j and 0.47 ns in V8 per iteration
with a `Uint8Array`. With a `Float64Array`, it took 36.6 ns, 2.02 ns and 0.55 ns, respectively.

**String slices.** The loop copies 16 characters from a position that changes on every iteration and
reads the last one: `const k = i & 511; s = (s + str.slice(k, k + 16).charCodeAt(15)) | 0`.
An iteration took 77.5 ns in QuickJS, 10.1 ns in qjs4j and 2.50 ns in V8.
qjs4j took 0.13× QuickJS's time.

**Mixed values in counted loops.** A loop body can mix numbers with strings and other values. qjs4j gives each value a
register and keeps numbers unboxed until a call or a property read needs a reference. A `const` or `let` declared in the
body becomes a name for a register.

Built-in functions that run no script on primitive operands, such as `slice`, `toUpperCase`, `parseInt` and `toFixed`,
read their operands from those registers. They need no argument array and no native call frame. Outside a counted loop,
a call with up to two arguments also skips the native call frame. If a value has an unexpected type or a property has a
getter, qjs4j drops the unfinished iteration and the interpreter runs it from the start. The dropped steps have changed
nothing, so nothing happens twice.

Converting a 16-character string to upper case and reading one character took 107 ns in QuickJS, 22.4 ns in qjs4j and 24.7 ns in V8.
Parsing five digits with `parseInt` took 59.4 ns, 11.9 ns and 4.83 ns, respectively.
Reading `o[key]` with one of eight string keys took 32.2 ns, 8.29 ns and 5.16 ns, respectively.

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

Reading `o[key]` with one of eight string keys took 32.2 ns in QuickJS, 8.29 ns in qjs4j and 5.16 ns
in V8. qjs4j took 0.26× QuickJS's time. The [appendix](#generated-loop-code) compares loops with and
without generated code.

The generated code keeps numbers as integers where the operations of the loop allow it. In
`s = (s + x) | 0`, the sum stays in an integer register as long as `x` is an integer. With a double
for every number, each iteration would have to wait for two conversions of the one before it. V8
selects the representation of a number in the same way. A number that comes from an array needs no
object, and a pattern such as `[a, b]` checks its array only once.

Generated code and steps are interchangeable after any iteration. If an iteration needs something
that neither covers, the interpreter runs it. Until HotSpot has compiled a new method, it runs only
the first iterations of each batch, and the steps run the others.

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
loops with `in` or `instanceof`. The callbacks of `map` or `forEach` and calls that need a frame of
their own have no generated code either.

**Properties in generated code.** By the time a loop gets its code, qjs4j knows which objects it has
met. Their class, their layout and the place of the property are constants in the code. A read is a
comparison and a load then, and four layouts take up to four comparisons. An object with another
layout goes to the property cache. V8 builds the same knowledge into optimized code.

No script runs within a batch, so what an object inherits stays the same. The code looks up an
inherited method once per batch. After that, it only checks that the next object has the same layout
and the same prototype. If the loop itself assigns a property of that name, each iteration looks it
up.

Whatever a batch does only once is outside of the loop: the code saves its registers, finds the
method and starts the iteration again. Inside of the loop, HotSpot would keep registers of the
processor free for the search in every iteration. For the same reason, the generated code decides
itself how to read an element, before it calls a method that all loops share. HotSpot records for
each method which way its branches go. In a shared method, one loop over numbers makes all other
loops carry the code that creates an object for a number.

**Regular expressions.** The loop calls `test` with the pattern `/^[a-z]+\d+$/` on eight short strings, five of
which match. A call took 162 ns in QuickJS, 15.4 ns in qjs4j and 10.6 ns in V8.
qjs4j took 0.10× QuickJS's time.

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

Matching a date with three capture groups and reading one of them took 366 ns in QuickJS, 54.7 ns in qjs4j and 35.5 ns in V8.
Replacing every `a` in a 100-character string took 925 ns, 423 ns and 94.4 ns, respectively.

**Element searches.** The loop calls `indexOf` on an array of 1,000 integers and finds one of the last two.
A call took 1.89 µs in QuickJS, 215 ns in qjs4j and 84.1 ns in V8.
qjs4j took 0.11× QuickJS's time.

`indexOf`, `lastIndexOf` and `includes` check once how the array stores its elements and what type the wanted
value has. Each combination has its own loop, which compares stored values directly and creates no objects. An array
that has only held numbers cannot contain a string, so qjs4j reports a string as missing without reading an element.
In a typed array, one comparison covers eight bytes, or eight elements of a `Uint8Array`.
Elements with a getter, frozen arrays, arrays that inherit indexed elements and typed arrays on a
`SharedArrayBuffer` need the generic algorithm, which reads one element at a time.

**Array creation.** The loop creates `[i, i + 1, i + 2]` and stores it in a 16-slot array.
An iteration took 104 ns in QuickJS, 10.6 ns in qjs4j and 4.54 ns in V8.
qjs4j took 0.10× QuickJS's time.

qjs4j evaluates the elements first and then creates the array from all of them in one step. The array gets storage of
exactly the right size, and an array of numbers stores them unboxed. This covers the leading elements of a literal, up
to 32. The elements after a hole or a spread are added one at a time, as are those from a call onwards when three or
more elements come before it. That way, a recursive call inside a literal does not reduce the depth a script can reach.

Rest parameters, `Object.entries` and the entries of a `Map` or an array also create their arrays in one step. In a hot
loop, the elements go from the registers straight into the storage of the array.

**Objects in hot loops.** The loop creates `{ a: i, b: i }`, deletes `a` and stores the object in a 16-slot array. An
iteration took 136 ns in QuickJS, 7.08 ns in qjs4j and 81.3 ns in V8. qjs4j took 0.05× QuickJS's time.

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
iteration first checks that all of its stores will succeed. It makes them together at its end. If a
check fails, the interpreter runs the iteration from the start, so nothing is stored twice. Adding a
property to an object that exists already or deleting one, and calling a setter, need the
interpreter. So do copies with `...` from another object.

We measured more loops separately. Each case ran alone in a fresh process, three times per engine, and the
table shows the median time of an iteration. The interpreter runs the last loop.

| Loop | QuickJS | qjs4j |
|---|--:|--:|
| `const o = { a: i, b: i }; delete o.a; h[k] = o` | 136 ns | 7.4 ns |
| `h[k] = { x: i, y: i }` | 117 ns | 7.5 ns |
| `const o = {}; o.a = i; o.b = i; o.c = i; h[k] = o` | 165 ns | 7.9 ns |
| `h[k] = [i, i + 1, i + 2]` | 101 ns | 11.2 ns |
| `h[k] = { id: i, pos: { x: i, y: 1 }, tags: ['a', 'b'] }` | 363 ns | 19.3 ns |
| `const p = { x: i, y: 2 }; p.x += 1; s += p.x * p.y` | 136 ns | 0.4 ns |
| `s += sum(make(i, 2))`, an object that one function returns and another takes | 150 ns | 0.5 ns |
| `rows[i & 7].n++` | 18.1 ns | 7.0 ns |
| `o.x = i; o.y += i & 1` | 21.3 ns | 7.2 ns |
| `a[k] = words[j]`, strings | 21.1 ns | 3.0 ns |
| `a.push({ id: i })`, up to 1,000 elements | 121 ns | 103 ns |
| `m.set(k, (m.get(k) \|\| 0) + 1)`, string keys | 62.5 ns | 14.3 ns |
| `u.add(words[i & 7])` | 35.4 ns | 3.6 ns |
| `h[k] = { ...o, d: i }`, three properties | 273 ns | 186 ns |

**Closures.** The loop creates `() => i` and stores the last 16 of these functions in an array. An
iteration took 170 ns in QuickJS, 22.0 ns in qjs4j and 5.12 ns in V8. qjs4j took 0.13× QuickJS's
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
| `h[k] = () => i` | 177 ns | 21.6 ns |
| `h[k] = () => 7`, which captures nothing | 122 ns | 19.2 ns |
| `h[k] = function () { return i; }` | 218 ns | 27.5 ns |
| `h[k] = async () => i` | 169 ns | 21.9 ns |
| `h[k] = make(i)` with `(k) => () => k` | 182 ns | 23.1 ns |
| `h[k] = o.on(i)`, a method that returns `() => this.x + k` | 217 ns | 22.0 ns |
| `h[k] = { get: () => v, set: (x) => { v = x; } }` | 463 ns | 42.1 ns |
| `const f = counter(); f(); s += f()` | 208 ns | 0.9 ns |
| `s += compose((x) => x + i, (x) => x * 2)(3)` | 542 ns | 1.1 ns |
| `s += a.map((x) => x + i)[2]`, three elements | 518 ns | 355 ns |
| `h[k] = { m() { return i; } }` | 280 ns | 211 ns |
| `h[k] = class { m() { return i; } }` | 633 ns | 318 ns |

**Deleted properties.** An object that loses a property gets the layout of an object that never had it. Such objects
share their layout, so reading their other properties is as fast as before. qjs4j remembers where each deletion led, and
the next object with the same layout gets there in one step. An object that keeps losing different properties is
probably a dictionary. It gets a layout of its own with a hash table. We measured these cases like the loops above.

| Operation | QuickJS | qjs4j |
|---|--:|--:|
| `s += o.c`, an object that has lost `a` | 19.6 ns | 1.3 ns |
| `delete o.a; o.a = i` | 88.0 ns | 58.0 ns |
| `delete o.z`, which `o` does not have | 25.8 ns | 46.0 ns |
| `d[k1] = i; delete d[k2]; s += d[k1]`, 500 string keys | 103 ns | 254 ns |
| `Object.keys(o)` after a deletion | 267 ns | 107 ns |
| `JSON.stringify(o)` after a deletion | 786 ns | 230 ns |

**Instance creation.** The loop creates `new Point(i, i)`, whose constructor stores two fields, and
keeps the last 16 instances. An iteration took 142 ns in QuickJS, 6.94 ns in qjs4j and 3.25 ns in
V8. Creating `new Point3(i, i, i)`, whose constructor calls `super(x, y)`, took 230 ns, 7.25 ns and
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
| A class with two fields | 138 ns | 7.1 ns |
| A subclass that calls `super(x, y)` | 224 ns | 7.7 ns |
| A third level of inheritance | 343 ns | 7.6 ns |
| A subclass without a constructor | 160 ns | 7.4 ns |
| Class fields, `a = 1; b = 2; c = null` | 206 ns | 6.4 ns |
| A private field | 149 ns | 7.4 ns |
| Parameter defaults, `x = 0, y = 0` | 151 ns | 8.9 ns |
| An empty array and an empty object | 236 ns | 16.8 ns |
| `function` with `new` | 139 ns | 7.3 ns |
| A sum, `this.sum = x + y` | 185 ns | 9.0 ns |
| A type check, a condition and a loop | 257 ns | 10.8 ns |
| A property that only some instances get | 142 ns | 9.1 ns |
| `h[k] = i & 1 ? new Point(i, 1) : null` | 82.4 ns | 5.4 ns |
| `s += new Point(i, 1).sum()` | 168 ns | 0.5 ns |
| `p = p.plus(d)`, which returns a new `Point` | 166 ns | 10.9 ns |
| `s += new Temp(i).f`, a getter | 175 ns | 172 ns |
| A subclass of `Error` | 1.22 µs | 682 ns |
| A subclass of `Map` | 187 ns | 210 ns |

**Numeric callbacks.** For a callback such as `v => (v & 1) === 0`, qjs4j decodes the arithmetic
and comparison once. On a long array, `filter` calls a new predicate normally for the first
256 numeric inputs so HotSpot can profile the interpreter. The function template records when
sampling finishes. On later traversals qjs4j can evaluate the predicate from the first element,
even if the script creates a new closure from the same function body.
Filtering 1,000 integers and retaining half took
28.46 µs in QuickJS, 12.39 µs in qjs4j and 1.04 µs in V8.

`reduce`, `reduceRight`, `forEach`, numeric sort comparators and the callbacks of `Map.groupBy`
and `Object.groupBy` also reuse this feedback. Each traversal has its own registers. A `forEach`
callback that updates a captured number reads and writes the current closure's binding. A getter
or conversion can therefore run the same code recursively. Before each evaluation the VM checks
the function, operands, stack space and interrupt budget. If a check fails it makes an ordinary call
for that element.

`map` profiles calls and result definitions together over its first 256 long traversals. For callbacks
that return an arithmetic result, the VM passes the last operation's value directly to the caller.
Grouping 1,000 numbers with `v => v & 7` took 44.09 µs in QuickJS, 23.97 µs in qjs4j and 11.88 µs in V8.

**Code from strings.** The loop calls `(0, eval)` with 16 short expressions in turn, such as `'3 + 2 * 4'`.
A call took 1.63 µs in QuickJS, 295 ns in qjs4j and 169 ns in V8.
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
| Indirect `eval`, one of 16 expressions | 1.67 µs | 251 ns |
| Indirect `eval`, a new expression each time | 1.72 µs | 911 ns |
| Indirect `eval`, a new 9-line function each time | 17.96 µs | 8.63 µs |
| Direct `eval` in a function, the same expression | 1.95 µs | 559 ns |
| Direct `eval` in a function, a new expression each time | 2.38 µs | 1.52 µs |
| `new Function('a', 'b', 'return a + b')` and a call | 3.67 µs | 323 ns |
| `new Function`, a new body each time, and a call | 3.69 µs | 1.48 µs |

**Conditional updates.** The `instanceof` loop alternates between subclass instances and
plain objects, incrementing a counter on a match. Each iteration took 31.5 ns in QuickJS, 7.59 ns in qjs4j and 1.55 ns in V8.
When a comparison controls a numeric update, qjs4j can read the fixed operand once per
batch and keep the counter and result in registers. This applies to strict equality,
numeric comparisons and `instanceof` on dense array elements. A proxy trap, custom
`Symbol.hasInstance` or observable conversion requires ordinary interpreter dispatch.

**Property reads.** The loop read `objects[i & 7].x` from eight objects with the same shape.
An iteration took 20.0 ns in QuickJS, 1.25 ns in qjs4j and 0.46 ns in V8.
With four different shapes, the loop read `objects[i & 3].x` and took
19.6 ns, 1.37 ns and 0.88 ns, respectively.
qjs4j took 0.06× QuickJS's time for the single shape and 0.07× for four shapes.

**Getters.** Reading `o.value` through a getter took 33.5 ns in QuickJS, 12.3 ns in qjs4j and 6.06 ns in V8.
The getter returns `this.v` from one of four objects selected by the loop index.

**Strings and numbers.** The loop calls `String(i)` on successive integers and adds each string's
length to a running total. An iteration took 56.9 ns in QuickJS, 8.53 ns in qjs4j and 11.2 ns in V8.
qjs4j took 0.15× QuickJS's time. The template literal with two integer substitutions took 153 ns, 34.9 ns and 8.00 ns,
respectively, and appending two characters to a string of up to 2 KB took 64.7 ns, 14.7 ns and 2.15 ns.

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
| `String(i)` | 55.9 ns | 8.5 ns |
| `String(i * 0.37)` | 182 ns | 32.1 ns |
| `i.toString(16)` | 56.8 ns | 15.1 ns |
| `'key' + i` | 82.6 ns | 18.6 ns |
| `i + 'px'` | 62.4 ns | 14.5 ns |
| `'id-' + i + '-' + (i & 7)` | 142 ns | 33.8 ns |
| `` `${a}:${b}` ``, two strings | 98.8 ns | 46.3 ns |
| `a + b`, two strings | 62.9 ns | 17.0 ns |
| `text += i + ','`, up to 256 numbers | 114 ns | 27.9 ns |
| `text += 'x'`, up to 100,000 characters | 82.3 ns | 15.3 ns |
| `map.get('k' + i)` | 101 ns | 14.8 ns |
| `object['k' + i]` | 92.7 ns | 22.5 ns |
| `a.join(',')`, 100 numbers with fractions | 17.43 µs | 4.27 µs |
| `JSON.stringify(a)`, 100 integers | 8.20 µs | 2.20 µs |
| `pad(i)`, a script function that returns a string | 93.3 ns | 5.8 ns |

**Number formatting.** Each iteration called `(i * 0.37).toFixed(2)` and added the length of the
resulting string to a running total. It took 83.3 ns in QuickJS, 24.9 ns in qjs4j and 43.6 ns in V8.
qjs4j took 0.30× QuickJS's time.

**Integer arithmetic.** Each iteration combined a multiplication, a signed right shift
and a bitwise XOR with a running sum. The loop took 19.4 ns in QuickJS, 0.43 ns in qjs4j and 0.29 ns in V8
per iteration.

**Math functions.** The loop added `Math.floor(Math.sqrt(i))` to a running sum. Each iteration
took 34.8 ns in QuickJS, 4.95 ns in qjs4j and 0.61 ns in V8. qjs4j took 0.14× QuickJS's time.

**BigInt arithmetic.** The loop multiplied a BigInt by three, added one and took the remainder
modulo 1,000,003. An iteration took 21.3 ns in QuickJS, 9.13 ns in qjs4j and 5.14 ns in V8.
For a counted loop that assigns an arithmetic or bitwise expression to a local variable,
qjs4j can keep signed 32-bit BigInts in primitive registers for up to 256 iterations.
If an intermediate result exceeds that range or a divisor is zero, the interpreter resumes
at the first unfinished iteration to perform exact arithmetic or raise the exception.

**Object.fromEntries.** Creating an object from eight key-value pairs took
740 ns in QuickJS, 224 ns in qjs4j and 272 ns in V8 per object.

**Object destructuring.** Binding `x` and `y` with `const { x, y } = objects[i & 7]` took
36.6 ns in QuickJS, 1.73 ns in qjs4j and 0.55 ns in V8 per object.

**Iteration.** The loop visits the 1,000 entries of a `Map` with `for (const [k, v] of m)` and adds the keys and the values.
A pass took 218.68 µs in QuickJS, 5.00 µs in qjs4j and 5.39 µs in V8. qjs4j took 0.02× QuickJS's time.
Iterating over the elements of an array with 1,000 numbers took 16.70 µs, 869 ns and 334 ns, respectively.

In a hot `for...of` loop over an array, a typed array, a `Map`, a `Set` or a string, qjs4j reads up
to 256 values ahead. It takes them straight from the storage of the collection, without a call of
`next` and without result objects. If the loop only calculates with the values, an array of numbers
gives them without an object for each one. The body runs on registers, where nothing can change the
collection, so these are the values that the iterator would have given. An entry of a `Map` is a key
and a value in two registers. The array around them exists only if the body uses it as a whole.

If an element is a hole or has a getter, or if an iteration needs something that the registers do not cover, the
interpreter takes over at that point and the next iterations run on registers again. An iterator that a script
implements needs a call for every value. For a loop over a generator, qjs4j can run the generator and the loop body
together. Each value then took 28.7 ns in QuickJS, 6.26 ns in qjs4j and 8.33 ns in V8, including the loop and the addition.

We measured more loops separately. Each case ran alone in a fresh process, three times per engine, and the
table shows the median time per value. Registers do not cover the last one, in which a built-in calls a script function
for every entry. A loop that has the JVM to itself can be faster than in the main comparison, where all 84 operations
share one.

| Loop | QuickJS | qjs4j |
|---|--:|--:|
| `for (const [k, v] of map)` | 294 ns | 5.8 ns |
| `for (const v of map.values())` | 15.3 ns | 5.8 ns |
| `for (const v of set)` | 15.7 ns | 5.7 ns |
| `for (const [i, v] of array.entries())` | 227 ns | 6.1 ns |
| `for (const [a, b] of pairs)`, an array of arrays | 136 ns | 4.5 ns |
| `for (const o of objects) s += o.v` | 18.7 ns | 3.1 ns |
| `for (const v of typed)`, a `Float64Array` | 15.2 ns | 5.2 ns |
| `for (const c of text) if (c === 'c') s++` | 40.8 ns | 5.9 ns |
| `for (const v of array) copy.push(v)` | 28.3 ns | 9.7 ns |
| `map.forEach((v, k) => …)` | 22.6 ns | 87.5 ns |

**Array patterns and spread.** Swapping two variables with `[x, y] = [y, x]` took 225 ns in QuickJS, 0.26 ns in qjs4j and 0.27 ns in V8.
qjs4j took 0.001× QuickJS's time.

The language defines an array pattern in terms of an iterator: the pattern creates one, calls `next` for each element
and closes it at the end. A script can only notice this after it has replaced the iteration methods of arrays or has
added a `return` method to their iterators. qjs4j checks that this has not happened, like the array iterator protector
of V8, and then reads the elements directly. In a hot loop, an array literal that is only taken apart is never created.
Its elements stay in registers, and a swap only moves values between them.

A spread of an ordinary array copies its storage under the same condition. `[...a]` with 1,000 numbers took
9.56 µs in QuickJS, 744 ns in qjs4j and 77.6 ns in V8. Spreading a `Set`, `Array.from` and the `Set` constructor take their
values in batches.

For a short array, qjs4j can read the elements into registers at the spread expression.
The loop checks the array's length and iterator even when earlier assignments supplied
every element. Reads at known indices can take the most recent value directly from its
register. A possible alias, a hole or an accessor can require ordinary iteration.
Updating a pair and calling `add(...pair)` took 309 ns in QuickJS, 4.37 ns in qjs4j and 7.97 ns in V8.

We measured these cases like the loops above. The first table shows the time per pattern, the second one the time per
element. The interpreter runs the patterns with a rest element and on a string.

| Pattern | QuickJS | qjs4j |
|---|--:|--:|
| `[x, y] = [y, x]` | 262 ns | 0.3 ns |
| `const [a, b] = pair` | 176 ns | 1.9 ns |
| `const [a = 1] = list` | 168 ns | 5.8 ns |
| `const [a, ...rest] = list` | 352 ns | 315 ns |
| `f(pair)` with `function f([a, b])` | 178 ns | 2.1 ns |
| `const [a, b] = text`, a string | 222 ns | 280 ns |

| Copy of 1,000 elements | QuickJS | qjs4j |
|---|--:|--:|
| `[...array]` | 9.6 ns | 0.8 ns |
| `[...set]` | 14.6 ns | 4.5 ns |
| `Array.from(set)` | 15.8 ns | 4.7 ns |

**Global and closure variables.** The loop runs `g = (g + i) | 0` on a global declared with `var`.
An iteration took 15.5 ns in QuickJS, 0.43 ns in qjs4j and 6.72 ns in V8.
qjs4j took 0.03× QuickJS's time. The same loop on a closure variable
took 15.3 ns, 0.42 ns and 6.75 ns, respectively.

A hot loop keeps the globals and closure variables that it assigns in registers, like its locals. qjs4j loads them
at the start of a batch of up to 256 iterations and stores them once at its end. No script runs in between, so none
can see an older value. This covers `var` and `let`, several variables in one loop, strings and other values, and
assignments behind a condition. A global declared with `var` is also a property of the global object. When a loop reads
a property that could be a global it assigns, qjs4j first checks that the object is not the global object. A constant,
a read-only global and one with a setter need the interpreter.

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
| `g += i`, a global `var` | 18.2 ns | 0.7 ns |
| `g += i`, a global `let` | 18.2 ns | 0.7 ns |
| `g++` | 11.2 ns | 0.7 ns |
| `g += i; count++`, two globals | 21.2 ns | 0.8 ns |
| `last = names[i & 7]`, a string in a global | 15.8 ns | 0.7 ns |
| `g += rows[i & 7].g` | 19.5 ns | 1.3 ns |
| `if (v > max) max = v`, a global | 18.6 ns | 0.8 ns |
| `c += i; k++`, two closure variables | 18.4 ns | 0.8 ns |
| `for (g = 0; g < n; g++)`, a global counter | 15.7 ns | 0.7 ns |
| `for (let i = 0; i < 1000; i++)` | 13.1 ns | 0.8 ns |
| `for (let i = 0; i < a.length; i++) s += a[i]` | 17.4 ns | 1.1 ns |
| `for (let i = 0; i < n; i += 2)` | 19.4 ns | 0.7 ns |
| `while (i < n)` | 17.2 ns | 0.7 ns |
| `g += twice(i)`, a script function | 28.1 ns | 0.8 ns |

**Functions that a loop calls.** The loop calls `count(i, i, i)`, which returns the length of its rest parameter.
An iteration took 111 ns in QuickJS, 0.65 ns in qjs4j and 0.31 ns in V8.
qjs4j took 0.006× QuickJS's time.

When a hot loop calls a script function, qjs4j makes the code of the function a part of the loop, as the optimizing
compilers of V8 do. The arguments are in registers already, so the call needs no frame. The array of a rest parameter,
an `arguments` object and an array that a function only returns to be taken apart are lists of registers. They become
objects only where something uses them as a whole. A condition on a constant argument is settled in advance, and a loop
over the arguments of a call only repeats its body.

This covers plain calls, methods, default parameters, patterns, spread arguments and functions that
call others. A closure can change the variables that it has captured. If the loop uses the same
variable, both share one register. Before each batch of up to 256 iterations, qjs4j checks that the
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
| `count(i, i, i)` with `(...v) => v.length` | 112 ns | 0.7 ns |
| `sum(i, 1, 2)` with `for (const v of values) t += v` | 299 ns | 0.5 ns |
| `sum(i, 1, 2)` with `t += arguments[j]` in a loop | 192 ns | 0.4 ns |
| `forward(i, 5, 50)` with `(...args) => clamp(...args)` | 489 ns | 0.3 ns |
| `add(i)` with `(a, b = 2) => a + b` | 37.9 ns | 0.4 ns |
| `clamp(i, 5, 50)`, two conditions | 32.2 ns | 0.2 ns |
| `twice(i)`, which calls another function twice | 73.2 ns | 5.2 ns |
| `tag(i)` with `(a) => 'id-' + a` | 92.3 ns | 15.6 ns |
| `dist(points[i & 7])` with `({ x, y }) => x + y` | 35.9 ns | 1.9 ns |
| `const [a, b] = order(i & 15, 7)`, which returns an array | 287 ns | 0.7 ns |
| `addOuter(i)` with `(v) => { outer += v; }` | 25.7 ns | 0.9 ns |
| `shape.scale(i, 2, 3)`, a method | 38.9 ns | 0.7 ns |
| `shapes[i & 7].scale(i, 2, 3)`, one of eight objects | 43.8 ns | 1.8 ns |
| `handlers[i & 3](i, 1)`, one of four closures | 33.4 ns | 2.2 ns |
| `store(i, i, i)`, which writes to an object | 140 ns | 1.4 ns |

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
Growing an array in groups of 1,024 took 31.5 ns in QuickJS, 8.32 ns in qjs4j and 1.70 ns in V8
per append. The [JVM measurements](#array-access-and-arithmetic-in-hot-loops) include the branch and
array allocation.

**Method calls.** The method `calc.add(i)` adds the loop counter to `this.total` and converts the sum
to a signed 32-bit integer. Each call took 30.9 ns in QuickJS, 5.84 ns in qjs4j and 4.80 ns in V8.
Calling a method inherited through three prototypes took 33.1 ns, 1.54 ns and 0.63 ns, respectively.

**Private fields.** Each call to `counter.increment()` reads, increments and writes `this.#count`.
The loop adds each result to a running sum and converts it to a signed 32-bit integer with `| 0`.
Once the loop is hot, qjs4j checks the method and private field at each batch boundary. It performs
up to 256 increments in order and writes the field back once per batch.
The loop took 36.8 ns in QuickJS, 6.75 ns in qjs4j and 0.77 ns in V8 per call.

**Function calls.** The interpreter reads the argument count once for an ordinary call or
method call. Separate handlers for zero through three arguments each have their own native
call site. This keeps argument loads at fixed offsets and gives C2 a separate type
profile for each argument count.

Computing `fib(20)` recursively took 365.94 µs in QuickJS, 204.24 µs in qjs4j
and 42.07 µs in V8. Each evaluation made 21,891 calls to `fib`. The loop calling
`add(s, i)` took 23.6 ns in QuickJS, 0.45 ns in qjs4j and 4.80 ns in V8 per iteration.
Calling the same function through `add.call(null, s, i)` took 34.1 ns in QuickJS, 6.12 ns in qjs4j and 7.75 ns in V8
in the main comparison.

**Exception handling.** In a `try` block, the loop added two integers and converted the sum to
a 32-bit integer. With no exception, an iteration took 16.5 ns in QuickJS, 0.41 ns in qjs4j and 0.27 ns in V8.
qjs4j took 0.03× QuickJS's time.

In a counted loop on registers, `try` adds no work of its own. A step that would throw stops the iteration before it
changes a local variable. The interpreter repeats the iteration, creates the exception and enters the `catch` or `finally` block.

Creating, throwing and catching an `Error` and reading its message length took
1.00 µs, 254 ns and 619 ns, respectively.

**Allocation.** Creating a closure took 170 ns in QuickJS, 22.0 ns in qjs4j and 5.12 ns in V8.
Creating an object literal took 116 ns, 7.44 ns and 3.09 ns, respectively.

**JSON parsing.** Parsing a 73-character JSON string took 1.44 µs in QuickJS, 506 ns in qjs4j and 233 ns in V8.

**Dates and other built-in constructors.** The loop constructs a Date from a millisecond timestamp
and adds its UTC weekday to a running sum. The entire iteration took 139 ns in QuickJS, 6.74 ns in
qjs4j and 43.4 ns in V8. Formatting the Date as an ISO string and reading one character took 380 ns,
56.7 ns and 341 ns, respectively.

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
| `h[k] = new Date(i)` | 90.0 ns | 9.5 ns |
| `s += new Date().getTime() > 5 ? 1 : 0` | 139 ns | 27.4 ns |
| `d.getUTCFullYear() * 12 + d.getUTCMonth()` of a new `Date` | 169 ns | 24.1 ns |
| `new Date(text).getTime() % 7`, one of four ISO strings | 222 ns | 127 ns |
| `h[k] = new Map()` | 125 ns | 12.0 ns |
| `const t = new Set(); t.add(i); h[k] = t` | 168 ns | 19.3 ns |
| `h[k] = new Array(8)` | 137 ns | 17.5 ns |
| `h[k] = new RegExp(p[i & 3], 'g')` | 513 ns | 29.4 ns |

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
An iteration took 23.3 ns in QuickJS, 16.0 ns in qjs4j and 23.5 ns in V8.

### qjs4j compared with QuickJS

**Date.now()** had the highest qjs4j-to-QuickJS time ratio.
qjs4j took 16.0 ns per operation, or 0.69× QuickJS's time of 23.3 ns.

qjs4j recorded a lower median than QuickJS on all 84 operations.

| Operation | qjs4j ÷ QuickJS |
|---|--:|
| Array destructuring | 0.001× |
| Rest parameters | 0.006× |
| Spread arguments | 0.01× |
| Function call | 0.02× |
| Integer arithmetic | 0.02× |
| Map iteration | 0.02× |
| try/catch, no throw | 0.03× |
| Closure variable read and write | 0.03× |
| Global variable read and write | 0.03× |
| Loop iteration | 0.03× |
| Subclass instance creation | 0.03× |
| Property addition | 0.05× |
| Inherited method call | 0.05× |
| Classes / Method call | 0.05× |
| Object destructuring | 0.05× |
| Date construction | 0.05× |
| Instance creation | 0.05× |
| Indexed read | 0.05× |
| Property deletion | 0.05× |
| for...of | 0.05× |
| Float64Array read and write | 0.06× |
| Property read | 0.06× |
| Object literal creation | 0.06× |
| Floating-point arithmetic | 0.06× |
| Property read, four shapes | 0.07× |
| Spread copy | 0.08× |
| Indexed write | 0.09× |
| test | 0.10× |
| Array literal creation | 0.10× |
| charCodeAt | 0.11× |
| Arrays / indexOf | 0.11× |
| Uint8Array read and write | 0.12× |
| push and pop | 0.12× |
| await a value | 0.13× |
| Closure creation | 0.13× |
| slice | 0.13× |
| Math functions | 0.14× |
| Map get, string keys | 0.14× |
| Date formatting | 0.15× |
| exec with captures | 0.15× |
| Number to string | 0.15× |
| switch on strings | 0.15× |
| Function.prototype.call | 0.18× |
| Indirect eval | 0.18× |
| Private field | 0.18× |
| Functions / Method call | 0.19× |
| String to number | 0.20× |
| toUpperCase | 0.21× |
| Generator | 0.22× |
| Object.keys | 0.22× |
| Concatenation | 0.23× |
| replace, string pattern | 0.23× |
| Template literal | 0.23× |
| Spread into characters | 0.24× |
| instanceof | 0.24× |
| Set from an array | 0.24× |
| throw and catch an Error | 0.25× |
| Computed property read | 0.26× |
| Append to a growing array | 0.26× |
| Property write | 0.28× |
| Set add and has | 0.29× |
| Proxy get trap | 0.29× |
| map | 0.29× |
| Spread a Set | 0.30× |
| Number formatting | 0.30× |
| Object.fromEntries | 0.30× |
| Map set and get | 0.31× |
| JSON.stringify | 0.34× |
| JSON.parse | 0.35× |
| Getter | 0.37× |
| in operator | 0.37× |
| Strings / indexOf | 0.40× |
| forEach | 0.40× |
| reduce | 0.43× |
| BigInt arithmetic | 0.43× |
| filter | 0.44× |
| Promise.then | 0.44× |
| Global replace | 0.46× |
| sort | 0.49× |
| split and join | 0.52× |
| Map.groupBy | 0.54× |
| Recursive calls, fib(20) | 0.56× |
| Object spread | 0.61× |
| Date.now() | 0.69× |

### qjs4j and QuickJS compared with V8

qjs4j recorded lower medians than V8 on the 17 operations below.
QuickJS recorded a lower median than V8 for `Date.now()`.

| Operation | qjs4j ÷ V8 |
|---|--:|
| Closure variable read and write | 0.06× |
| Global variable read and write | 0.06× |
| Property deletion | 0.09× |
| Function call | 0.09× |
| Date construction | 0.16× |
| Date formatting | 0.17× |
| throw and catch an Error | 0.41× |
| Spread arguments | 0.55× |
| Number formatting | 0.57× |
| Date.now() | 0.68× |
| Generator | 0.75× |
| Number to string | 0.76× |
| Function.prototype.call | 0.79× |
| Object.fromEntries | 0.82× |
| toUpperCase | 0.90× |
| Map iteration | 0.93× |
| Array destructuring | 0.95× |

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

One build ran 49 operations in two modes on 28 December 2026: with
`setLoopCompilationThreshold(-1)`, which generates no code, and with the default. These are the
operations of the suite in which generated code runs the loop. In the first mode, a loop runs in its
first form: in a loop of the engine or as a list of steps. That mode has no code for regular
expressions either.

The instruction columns give the JVM instructions that the engine executes per iteration on JDK 17.
The times are the medians of five rounds on JDK 17 with the [same procedure](#procedure), in which
the two modes took turns. The last three columns divide the time with generated code by the time
without it. On JDK 21 and 25, there were three rounds.

| Operation | Instructions, first form | Instructions, generated | Change | Time, first form | Time, generated | Ratio, JDK 17 | Ratio, JDK 21 | Ratio, JDK 25 |
|---|--:|--:|--:|--:|--:|--:|--:|--:|
| Array destructuring | 213 | 32 | −85% | 8.85 ns | 0.27 ns | 0.03 | 0.03 | 0.03 |
| Integer arithmetic | 256 | 37 | −86% | 8.10 ns | 0.44 ns | 0.05 | 0.05 | 0.05 |
| try/catch, no throw | 126 | 23 | −82% | 5.88 ns | 0.41 ns | 0.07 | 0.07 | 0.08 |
| Global variable read and write | 127 | 24 | −81% | 5.91 ns | 0.43 ns | 0.07 | 0.08 | 0.08 |
| Spread arguments | 1,099 | 485 | −56% | 54.3 ns | 4.36 ns | 0.08 | 0.08 | 0.08 |
| for...of | 277,606 | 47,788 | −83% | 10.31 µs | 922 ns | 0.09 | 0.08 | 0.08 |
| Function call | 62 | 24 | −61% | 5.65 ns | 0.47 ns | 0.09 | 0.08 | 0.08 |
| Closure variable read and write | 100 | 23 | −77% | 4.81 ns | 0.45 ns | 0.09 | 0.09 | 0.09 |
| Loop iteration | 60 | 23 | −62% | 4.60 ns | 0.45 ns | 0.10 | 0.09 | 0.09 |
| Float64Array read and write | 711 | 318 | −55% | 14.9 ns | 2.07 ns | 0.14 | 0.13 | 0.13 |
| Subclass instance creation | 818 | 238 | −71% | 50.9 ns | 7.23 ns | 0.14 | 0.13 | 0.13 |
| Instance creation | 754 | 229 | −70% | 45.5 ns | 6.86 ns | 0.15 | 0.13 | 0.15 |
| Object destructuring | 446 | 222 | −50% | 11.5 ns | 1.74 ns | 0.15 | 0.14 | 0.16 |
| Indexed read | 305 | 90 | −70% | 5.87 ns | 0.92 ns | 0.16 | 0.12 | 0.16 |
| Property deletion | 675 | 226 | −66% | 43.6 ns | 7.09 ns | 0.16 | 0.17 | 0.20 |
| Object literal creation | 689 | 230 | −67% | 43.5 ns | 7.41 ns | 0.17 | 0.17 | 0.21 |
| Property read | 338 | 136 | −60% | 7.60 ns | 1.26 ns | 0.17 | 0.16 | 0.18 |
| Classes / Method call | 436 | 259 | −41% | 11.2 ns | 1.94 ns | 0.17 | 0.16 | 0.16 |
| Property read, four shapes | 382 | 183 | −52% | 7.96 ns | 1.39 ns | 0.17 | 0.16 | 0.19 |
| Property addition | 704 | 235 | −67% | 44.7 ns | 7.81 ns | 0.18 | 0.17 | 0.21 |
| Rest parameters | 92 | 19 | −79% | 3.68 ns | 0.65 ns | 0.18 | 0.19 | 0.19 |
| Uint8Array read and write | 757 | 357 | −53% | 16.5 ns | 3.36 ns | 0.20 | 0.11 | 0.10 |
| Inherited method call | 294 | 195 | −34% | 7.86 ns | 1.55 ns | 0.20 | 0.19 | 0.17 |
| Map iteration | 344,282 | 124,950 | −64% | 22.33 µs | 5.06 µs | 0.23 | 0.21 | 0.22 |
| Array literal creation | 836 | 330 | −61% | 43.6 ns | 10.6 ns | 0.24 | 0.23 | 0.25 |
| switch on strings | 747 | 380 | −49% | 31.7 ns | 8.39 ns | 0.26 | 0.24 | 0.26 |
| test | 1,551 | 838 | −46% | 58.7 ns | 15.6 ns | 0.26 | 0.23 | 0.23 |
| slice | 610 | 336 | −45% | 35.4 ns | 10.2 ns | 0.29 | 0.36 | 0.34 |
| Date construction | 635 | 344 | −46% | 23.6 ns | 6.86 ns | 0.29 | 0.29 | 0.25 |
| Closure creation | 894 | 422 | −53% | 72.0 ns | 21.8 ns | 0.30 | 0.30 | 0.31 |
| Computed property read | 520 | 294 | −44% | 26.5 ns | 8.28 ns | 0.31 | 0.29 | 0.27 |
| Number to string | 368 | 131 | −64% | 26.9 ns | 8.46 ns | 0.31 | 0.33 | 0.31 |
| replace, string pattern | 1,062 | 764 | −28% | 87.5 ns | 31.8 ns | 0.36 | 0.36 | 0.37 |
| String to number | 978 | 654 | −33% | 32.2 ns | 12.0 ns | 0.38 | 0.38 | 0.38 |
| Concatenation | 534 | 195 | −63% | 36.9 ns | 14.7 ns | 0.40 | 0.39 | 0.39 |
| exec with captures | 2,614 | 1,556 | −40% | 129 ns | 53.5 ns | 0.43 | 0.42 | 0.40 |
| Floating-point arithmetic | 101 | 27 | −74% | 3.52 ns | 1.51 ns | 0.43 | 0.42 | 0.43 |
| toUpperCase | 1,178 | 882 | −25% | 51.2 ns | 21.9 ns | 0.44 | 0.33 | 0.39 |
| charCodeAt | 242 | 144 | −40% | 6.26 ns | 3.23 ns | 0.51 | 0.38 | 0.51 |
| Indexed write | 178 | 114 | −36% | 2.44 ns | 1.28 ns | 0.53 | 0.52 | 0.54 |
| Date formatting | 1,670 | 1,261 | −24% | 109 ns | 57.2 ns | 0.53 | 0.51 | 0.67 |
| Number formatting | 689 | 461 | −33% | 41.5 ns | 24.5 ns | 0.61 | 0.60 | 0.54 |
| Template literal | 853 | 368 | −57% | 52.0 ns | 34.6 ns | 0.66 | 0.45 | 0.39 |
| Map get, string keys | 411 | 243 | −41% | 8.23 ns | 5.56 ns | 0.68 | 0.62 | 0.65 |
| Property write | 779 | 182 | −77% | 6.04 ns | 4.73 ns | 0.79 | 0.76 | 0.78 |
| Append to a growing array | 406 | 384 | −5% | 10.1 ns | 8.07 ns | 0.80 | 0.76 | 0.78 |
| Functions / Method call | 126 | 186 | +48% | 7.02 ns | 5.83 ns | 0.83 | 0.71 | 0.73 |
| Math functions | 266 | 210 | −21% | 5.74 ns | 4.89 ns | 0.85 | 0.83 | 0.84 |
| Strings / indexOf | 580 | 368 | −37% | 344 ns | 334 ns | 0.97 | 0.98 | 1.01 |

The geometric mean of the time ratios is 0.24 on JDK 17, 0.22 on JDK 21 and 0.23 on JDK 25.

**JVM instructions.** We inserted a counter in front of each JVM instruction of the engine's classes
and of the classes that the engine generates. The numbers are the difference between two hot calls
with different numbers of iterations. They exclude the JDK, the driver and the counters. All 84
operations returned the same results in both modes. The loops of the other 35 operations run in
other parts of the engine. HotSpot removes many of the instructions that the table counts, so times
and counts differ. The method call that updates a field executes more instructions with generated
code and takes less time.

For an element of a `for...of` loop, the first form executes 278 instructions and the generated code
48, of which 33 are in the generated method. For `o[key]`, they are 520, 294 and 50. The others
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
| `s = (s + i) \| 0` | 6.0 / 6.0 | 14.6 / 14.7 | 23.1 / 32.6 | 41.7 / 44.3 |
| `s = (s + p[i & 7].x) \| 0` | 20.4 / 24.5 | 37.5 / 40.8 | 58.5 / 49.9 | 94.9 / 71.0 |
| `for (const v of array)` | 11.7 / 11.9 | 28.6 / 28.3 | 44.4 / 56.5 | 64.1 / 64.6 |
| `u[k] = (u[j] + i) & 255` | 31.9 / 36.6 | 60.5 / 62.3 | 95.3 / 70.9 | 191.7 / 80.7 |
| `s = (s + o[key]) \| 0` | 22.0 / 25.8 | 39.6 / 42.0 | 65.9 / 55.1 | 105.8 / 79.5 |
| `g = (g + i) \| 0`, a global | 16.2 / 16.0 | 26.9 / 28.3 | 34.8 / 32.8 | 52.5 / 42.2 |
| `t.slice(i & 7, 12)` | 24.8 / 29.5 | 46.2 / 50.4 | 79.7 / 70.3 | 150.9 / 109.1 |
| `h[k] = { x: i, y: i }` | 33.3 / 36.9 | 58.4 / 63.7 | 90.9 / 79.2 | 174.5 / 113.0 |
| `for (const [k, v] of map)` | 32.6 / 35.4 | 47.2 / 50.7 | 65.7 / 63.5 | 102.6 / 84.2 |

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

**Reductions.** When a callback combines a captured number and the current value
in one binary operation, it can read the binding, apply the operation and update the
binding directly. Both builds wrote the binding 64,000 times across 64 `forEach`
calls. The optimized loop avoided 63,995 calls to `Binary.execute` and performed the
same 63,995 calls to `Binary.apply`. The interpreter handled the remaining five updates.
On all three JDKs, C2 compiled `Counted.combine` and `NumericAccumulator.tryUpdate`
and inlined the operand evaluation and the binary update, respectively.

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

### Numeric callback execution

The table compares `9a4a1627` with `e5d3facf` on JDK 17 in a separate set of eight paired
runs using the [same procedure](#procedure). Times are medians per traversal. Each input
has 1,000 elements. The bytecode columns count JVM instructions executed across **64 traversals**.
All six workloads took less time in every pair.

| Operation | `9a4a1627` time | `e5d3facf` time | Time change | `9a4a1627` bytecodes | `e5d3facf` bytecodes | Bytecode change |
|---|--:|--:|--:|--:|--:|--:|
| forEach | 23.68 µs | 11.95 µs | -49.6% | 46,372,742 | 35,454,662 | -23.5% |
| map | 10.23 µs | 9.38 µs | -8.3% | 34,389,825 | 33,621,849 | -2.2% |
| filter | 32.03 µs | 13.50 µs | -57.9% | 46,878,971 | 34,464,556 | -26.5% |
| reduce | 19.25 µs | 9.44 µs | -51.0% | 39,014,661 | 29,791,261 | -23.6% |
| sort | 139.81 µs | 87.26 µs | -37.6% | 232,145,629 | 197,379,060 | -15.0% |
| Map.groupBy | 47.50 µs | 27.97 µs | -41.1% | 57,510,632 | 48,254,336 | -16.1% |

For the instruction counts, we instrumented copies of the compiled qjs4j classes with ASM.
Each original JVM instruction incremented a counter. We counted the sixth pass after five warm-up
passes, excluding the probes, driver and JDK classes. Both builds started each batch with the
same interrupt budget and finished with identical checksums and remaining budgets. Timing runs
used the original class files without probes.

For `filter`, the calls to `ArrayLikeElements.callElement` fell from 16,389 to 5. The difference
is exactly 256 ordinary calls per traversal. Both builds tested 64,000 values and retained 32,000.
The compiled size of `ArraySpecies.filterNumeric` was 205 bytes of JVM bytecode in the baseline
and 215 in `e5d3facf`. Avoiding the repeated calls reduced the total number of executed
instructions by 26.5%. In separate runs with `-XX:+LogCompilation`, HotSpot
compiled the loop at tier 4 (C2) on Corretto 17, 21 and 25.

For each of the other 78 operations we divided the time on `e5d3facf` by the baseline time
within each pair, then took the median of the eight ratios. The geometric mean of those
78 medians was 1.000. The instruction counts matched exactly for 77 operations. The
`Date.now()` run boxed one fewer timestamp, a difference of 31 instructions in 4,096 iterations.

Floating-point arithmetic had the widest spread in the callback comparison.
Its median paired time ratio was 1.255 in the full suite and 0.999 in ten additional pairs
running that loop alone with synchronous compilation (`-Xbatch`). Both builds executed
818,030 JVM instructions per 4,096 iterations.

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
