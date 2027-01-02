# Performance

We measured 84 JavaScript operations in QuickJS and V8 on 27 December 2026 and in qjs4j on
2 January 2027. V8 ran through Javet. All three engines ran the same benchmark functions. The
[test environment](#test-environment) lists the engine versions. [Reproducing](#reproducing)
describes the standard benchmark and how its timing differs from the measurements here.

## Summary

| Comparison | Geometric mean of time ratios | Range | Left side faster in |
|---|--:|--:|--:|
| qjs4j ÷ QuickJS | **0.05×** | < 0.001× – 0.57× | 84 of 84 |
| qjs4j ÷ V8 | **0.77×** | 0.004× – 3.06× | 31 of 84 |
| QuickJS ÷ V8 | **16.2×** | 0.99× – 827× | 1 of 84 |

Each ratio divides the first engine's time by the second engine's time for the same operation.
The geometric mean gives all 84 operations equal weight. For example, qjs4j took
0.30× QuickJS's time to parse JSON and 0.02× its time for a loop iteration.

## Test environment

| Item | Value |
|---|---|
| Date | 2026-12-27 for QuickJS and V8, 2027-01-02 for qjs4j |
| Machine | MacBook Pro (Mac16,5), Apple M4 Max, 16 cores (12 performance, 4 efficiency), 64 GB memory |
| Operating system | macOS 27.2.1 (build 26B131), arm64 |
| Power | AC power, Low Power Mode off |
| System load | Other programs used an average of 3.7–7.9 cores per round for QuickJS and V8. During the qjs4j rounds they used 3.3–3.8 on JDK 17, 3.7–6.0 on JDK 21 and 4.1–7.1 on JDK 25. |

| Engine | Version | Configuration |
|---|---|---|
| qjs4j | 0.3.0 development build of 2 January 2027 | Default `JSRuntime` and `JSContext`. Amazon Corretto 17.0.16 (OpenJDK 64-Bit Server VM 17.0.16+8-LTS), `-Xmx2g -Xss8m`, default G1 garbage collector and tiered JIT compilation. |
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

Each round ran in a fresh process. QuickJS used `qjs`, and qjs4j and V8 through Javet each used a separate JVM.
The [test environment](#test-environment) lists the system load during the measured rounds.

We ran the [further measurements](#further-measurements) separately from 24 December 2026 to 2 January 2027.
Each case ran alone in a fresh process. The tables show medians of three runs per engine, except for
the three additional `JSON.stringify` cases, which used nine qjs4j runs each.

### Keeping the comparison fair

- **Inputs change with the loop counter.** Most benchmarks index into a small array of fixtures
  with `i & 7` or `i & 1023`, so a JIT compiler cannot hoist the operation out of the loop as
  loop-invariant.
- **Results feed a checksum.** The object allocation tests retain results in a 16-slot array.
  The template literal and the array, string and Set spreads use only the result’s length. The
  string `slice` test reads one code unit with `charCodeAt`. Compilers can eliminate intermediate
  allocations. [Retained copies](#array-patterns-and-copies) are measured separately.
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
| Loop iteration | `for (let i = 0; i < n; i++)` | 14.6 ns | 0.35 ns | 0.27 ns | 0.02× | 1.29× |
| Integer arithmetic | `(s + (i * 31 ^ i >> 3)) \| 0` | 19.4 ns | 0.34 ns | 0.29 ns | 0.02× | 1.17× |
| Floating-point arithmetic | `x = x * 0.999 + i * 0.001` | 23.3 ns | 1.43 ns | 1.46 ns | 0.06× | 0.98× |
| Math functions | `Math.floor(Math.sqrt(i))` | 34.8 ns | 0.67 ns | 0.61 ns | 0.02× | 1.10× |
| BigInt arithmetic | `b = (b * 3n + 1n) % 1000003n` | 21.3 ns | 9.20 ns | 5.14 ns | 0.43× | 1.79× |
| Number to string | `String(i)` | 56.9 ns | 8.19 ns | 11.2 ns | 0.14× | 0.73× |
| String to number | `parseInt('12345', 10)` | 59.4 ns | 10.6 ns | 4.83 ns | 0.18× | 2.19× |
| Number formatting | `x.toFixed(2)` | 83.3 ns | 18.2 ns | 43.6 ns | 0.22× | 0.42× |

### Functions

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Global variable read and write | `g = (g + i) \| 0` | 15.5 ns | 0.35 ns | 6.72 ns | 0.02× | 0.05× |
| Closure variable read and write | `c = (c + i) \| 0` | 15.3 ns | 0.35 ns | 6.75 ns | 0.02× | 0.05× |
| Function call | `add(s, i)` | 23.6 ns | 0.35 ns | 4.80 ns | 0.02× | 0.07× |
| Method call | `calc.add(i)` | 30.9 ns | 0.37 ns | 4.80 ns | 0.01× | 0.08× |
| Closure creation | `holder[k] = () => i` | 170 ns | 13.8 ns | 5.12 ns | 0.08× | 2.69× |
| Recursive calls, fib(20) | `fib(20) — 21,891 calls` | 365.94 µs | 114.67 µs | 42.07 µs | 0.31× | 2.73× |
| Function.prototype.call | `add.call(null, s, i)` | 34.1 ns | 0.33 ns | 7.75 ns | 0.010× | 0.04× |
| Rest parameters | `count(i, i, i)` | 111 ns | 0.05 ns | 0.31 ns | < 0.001× | 0.17× |
| Spread arguments | `add(...pair)` | 309 ns | 0.85 ns | 7.97 ns | 0.003× | 0.11× |

### Objects

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Object literal creation | `{ x: i, y: i }` | 116 ns | 7.07 ns | 3.09 ns | 0.06× | 2.29× |
| Property read | `o.x — one shape` | 20.0 ns | 1.12 ns | 0.46 ns | 0.06× | 2.43× |
| Property read, four shapes | `o.x — four shapes` | 19.6 ns | 1.19 ns | 0.88 ns | 0.06× | 1.36× |
| Property write | `objects[i & 7].y = i` | 16.6 ns | 0.36 ns | 0.57 ns | 0.02× | 0.64× |
| Computed property read | `o[key]` | 32.2 ns | 8.29 ns | 5.16 ns | 0.26× | 1.61× |
| Property addition | `o = {}; o.a = i; o.b = i; o.c = i` | 170 ns | 7.25 ns | 3.53 ns | 0.04× | 2.06× |
| Property deletion | `delete o.a` | 136 ns | 6.74 ns | 81.3 ns | 0.05× | 0.08× |
| in operator | `key in o` | 32.2 ns | 10.2 ns | 3.79 ns | 0.32× | 2.70× |
| Getter | `o.value — get value()` | 33.5 ns | 11.6 ns | 6.06 ns | 0.35× | 1.91× |
| Inherited method call | `o.m() — 3 prototypes up` | 33.1 ns | 1.31 ns | 0.63 ns | 0.04× | 2.08× |
| Object destructuring | `const { x, y } = o` | 36.6 ns | 1.59 ns | 0.55 ns | 0.04× | 2.91× |
| Object spread | `{ ...o } — 4 properties` | 302 ns | 7.70 ns | 8.14 ns | 0.03× | 0.95× |
| Object.keys | `Object.keys(o) — 8 properties` | 505 ns | 9.06 ns | 5.46 ns | 0.02× | 1.66× |
| Object.fromEntries | `Object.fromEntries(entries) — 8 entries` | 740 ns | 168 ns | 272 ns | 0.23× | 0.62× |
| Proxy get trap | `proxy.x` | 53.0 ns | 11.9 ns | 11.0 ns | 0.23× | 1.08× |

### Arrays

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Array literal creation | `[i, i + 1, i + 2]` | 104 ns | 9.71 ns | 4.54 ns | 0.09× | 2.14× |
| Indexed read | `a[i & 1023]` | 18.2 ns | 0.57 ns | 0.35 ns | 0.03× | 1.62× |
| Indexed write | `a[i & 1023] = i` | 14.2 ns | 0.61 ns | 0.39 ns | 0.04× | 1.58× |
| push and pop | `a.push(i); a.pop()` | 49.5 ns | 5.20 ns | 4.80 ns | 0.11× | 1.08× |
| Append to a growing array | `a.push(i) — up to 1,024 elements` | 31.5 ns | 5.09 ns | 1.70 ns | 0.16× | 2.98× |
| for...of | `for (const v of a) — 1,000 elements` | 16.70 µs | 355 ns | 334 ns | 0.02× | 1.06× |
| forEach | `a.forEach(f) — 1,000 elements` | 23.27 µs | 598 ns | 6.82 µs | 0.03× | 0.09× |
| map | `a.map(f) — 1,000 elements` | 31.25 µs | 1.65 µs | 1.47 µs | 0.05× | 1.12× |
| filter | `a.filter(f) — 1,000 elements` | 28.46 µs | 2.03 µs | 1.04 µs | 0.07× | 1.95× |
| reduce | `a.reduce(f, 0) — 1,000 elements` | 20.20 µs | 596 ns | 293 ns | 0.03× | 2.03× |
| sort | `a.slice().sort((x, y) => x - y) — 1,000 numbers` | 175.13 µs | 83.63 µs | 63.68 µs | 0.48× | 1.31× |
| indexOf | `a.indexOf(999) — 1,000 elements` | 1.89 µs | 145 ns | 84.1 ns | 0.08× | 1.73× |
| Spread copy | `[...a].length — 1,000 elements` | 9.56 µs | 0.57 ns | 77.6 ns | < 0.001× | 0.007× |
| Array destructuring | `[x, y] = [y, x]` | 225 ns | 0.09 ns | 0.27 ns | < 0.001× | 0.35× |

### Strings

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Concatenation | `s += 'ab' — up to 2 KB` | 64.7 ns | 0.56 ns | 2.15 ns | 0.009× | 0.26× |
| Template literal | `` `id-${i}-${i & 7}`.length `` | 153 ns | 1.05 ns | 8.00 ns | 0.007× | 0.13× |
| charCodeAt | `s.charCodeAt(i & 1023)` | 29.7 ns | 2.94 ns | 0.97 ns | 0.10× | 3.03× |
| slice | `s.slice(k, k + 16)` | 77.5 ns | 3.33 ns | 2.50 ns | 0.04× | 1.33× |
| indexOf | `s.indexOf(needle, k) — 1,006 characters` | 850 ns | 342 ns | 262 ns | 0.40× | 1.30× |
| split and join | `line.split(',').join(';') — 8 fields` | 891 ns | 106 ns | 72.5 ns | 0.12× | 1.46× |
| toUpperCase | `s.toUpperCase() — 16 characters` | 107 ns | 19.6 ns | 24.7 ns | 0.18× | 0.79× |
| replace, string pattern | `s.replace('o', '0')` | 139 ns | 25.5 ns | 21.0 ns | 0.18× | 1.22× |
| Spread into characters | `[...s].length — 16 characters` | 1.14 µs | 3.21 ns | 35.3 ns | 0.003× | 0.09× |

### RegExp

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| test | `/^[a-z]+\d+$/.test(id)` | 162 ns | 14.4 ns | 10.6 ns | 0.09× | 1.36× |
| exec with captures | `/(\d{4})-(\d{2})-(\d{2})/.exec(date)` | 366 ns | 53.9 ns | 35.5 ns | 0.15× | 1.52× |
| Global replace | `s.replace(/a/g, 'A') — 100 characters` | 925 ns | 126 ns | 94.4 ns | 0.14× | 1.33× |

### Classes

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Instance creation | `new Point(i, i)` | 142 ns | 6.70 ns | 3.25 ns | 0.05× | 2.06× |
| Subclass instance creation | `new Point3(i, i, i) — calls super()` | 230 ns | 7.05 ns | 3.64 ns | 0.03× | 1.94× |
| Method call | `p.sum()` | 41.2 ns | 1.72 ns | 0.56 ns | 0.04× | 3.06× |
| Private field | `++this.#count` | 36.8 ns | 0.34 ns | 0.77 ns | 0.009× | 0.45× |
| instanceof | `o instanceof Point` | 31.5 ns | 3.60 ns | 1.55 ns | 0.11× | 2.33× |

### Collections

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Map set and get | `m.set(k, i); m.get(j) — integer keys` | 63.0 ns | 18.6 ns | 6.82 ns | 0.29× | 2.73× |
| Map get, string keys | `m.get(key)` | 38.7 ns | 5.36 ns | 3.70 ns | 0.14× | 1.45× |
| Set add and has | `set.add(k); set.has(j)` | 61.1 ns | 14.7 ns | 7.07 ns | 0.24× | 2.08× |
| Map iteration | `for (const [k, v] of m) — 1,000 entries` | 218.68 µs | 4.43 µs | 5.39 µs | 0.02× | 0.82× |
| Set from an array | `new Set(a) — 1,000 elements` | 54.59 µs | 12.89 µs | 9.05 µs | 0.24× | 1.42× |
| Spread a Set | `[...set].length — 1,000 values` | 14.51 µs | 3.24 ns | 800 ns | < 0.001× | 0.004× |
| Map.groupBy | `Map.groupBy(a, f) — 1,000 elements` | 44.09 µs | 14.98 µs | 11.88 µs | 0.34× | 1.26× |

### Control flow

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Generator | `for (const v of gen()) — per value` | 28.7 ns | 5.05 ns | 8.33 ns | 0.18× | 0.61× |
| switch on strings | `switch (s) { case 'a': … }` | 51.9 ns | 2.82 ns | 1.09 ns | 0.05× | 2.59× |
| try/catch, no throw | `try { … } catch (e) { … }` | 16.5 ns | 0.35 ns | 0.27 ns | 0.02× | 1.29× |
| throw and catch an Error | `throw new Error('boom')` | 1.00 µs | 98.6 ns | 619 ns | 0.10× | 0.16× |

### JSON

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| JSON.stringify | `JSON.stringify(o) — 5 fields` | 1.40 µs | 202 ns | 76.0 ns | 0.14× | 2.66× |
| JSON.parse | `JSON.parse(s) — 73 characters` | 1.44 µs | 436 ns | 233 ns | 0.30× | 1.87× |

### Typed arrays

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Float64Array read and write | `f[k] = f[j] * 0.5 + i` | 36.6 ns | 0.86 ns | 0.55 ns | 0.02× | 1.56× |
| Uint8Array read and write | `u[k] = (u[j] + i) & 255` | 29.3 ns | 1.08 ns | 0.47 ns | 0.04× | 2.27× |

### Dates

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Date.now() | `Date.now()` | 23.3 ns | 13.2 ns | 23.5 ns | 0.57× | 0.56× |
| Date construction | `new Date(ms).getUTCDay()` | 139 ns | 6.43 ns | 43.4 ns | 0.05× | 0.15× |
| Date formatting | `new Date(ms).toISOString()` | 380 ns | 57.7 ns | 341 ns | 0.15× | 0.17× |

### Async

The `await i` loop runs with no competing microtasks.

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| await a value | `await i` | 727 ns | 2.05 ns | 16.5 ns | 0.003× | 0.12× |
| Promise.then | `p = p.then(f) — per reaction` | 663 ns | 25.8 ns | 12.6 ns | 0.04× | 2.04× |

### Eval

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Indirect eval | `(0, eval)('1 + 2 * 3')` | 1.63 µs | 165 ns | 169 ns | 0.10× | 0.98× |

### Lowest and highest ratios

| Lowest | qjs4j ÷ V8 | Highest | qjs4j ÷ V8 |
|---|--:|---|--:|
| Spread a Set | 0.004× | Classes / Method call | 3.06× |
| Spread copy | 0.007× | charCodeAt | 3.03× |
| Function.prototype.call | 0.04× | Append to a growing array | 2.98× |
| Closure variable read and write | 0.05× | Object destructuring | 2.91× |
| Global variable read and write | 0.05× | Map set and get | 2.73× |
| Function call | 0.07× | Recursive calls, fib(20) | 2.73× |
| Functions / Method call | 0.08× | in operator | 2.70× |
| Property deletion | 0.08× | Closure creation | 2.69× |
| forEach | 0.09× | JSON.stringify | 2.66× |
| Spread into characters | 0.09× | switch on strings | 2.59× |
| Spread arguments | 0.11× | Property read | 2.43× |
| await a value | 0.12× | instanceof | 2.33× |

### Variation

For each operation we measured two kinds of variation.

- **Within a run** we divided the difference between the slowest and fastest samples by the median of the samples.
- **Between runs** we divided the largest round median by the smallest and subtracted one.

| Engine | Within a run, median | Between runs, median | Between runs, largest |
|---|--:|--:|---|
| QuickJS | 2.0% | 1.9% | 4.7% (Strings / toUpperCase) |
| qjs4j | 8.0% | 6.0% | 145.6% (Numbers / String to number) |
| V8 (Javet) | 3.0% | 2.5% | 18.5% (Collections / Spread a Set) |

Map iteration took 2.07 µs in one qjs4j round and 4.40–4.77 µs in eight. String to number took
25.7 ns in one round and 10.5–11.0 ns in eight.

## Further measurements

Each table shows the time of an iteration, unless noted otherwise.

### Functions of numbers

The loops add up the results. `k` is a small integer that changes in every iteration, and `x` is another number.

| Code | QuickJS | qjs4j | V8 |
|---|--:|--:|--:|
| `Math.sqrt(x * x + y * y)` | 39.3 ns | 0.73 ns | 0.64 ns |
| `Math.round(x * 100) / 100` | 36.6 ns | 0.93 ns | 0.82 ns |
| `Math.max(i & 255, 100)` | 24.7 ns | 0.34 ns | 0.70 ns |
| `Math.max(0, Math.min(255, x))` | 37.4 ns | 0.46 ns | 0.67 ns |
| `table[Math.floor(k / 2)]` | 28.6 ns | 1.38 ns | 1.13 ns |
| `k ** 2` | 26.0 ns | 0.68 ns | 0.70 ns |
| `Math.pow(k, 1.5)` | 35.5 ns | 6.01 ns | 5.13 ns |
| `Math.log(k)` | 26.1 ns | 2.74 ns | 2.81 ns |
| `Math.exp(x)` | 29.2 ns | 3.63 ns | 3.17 ns |
| `h = Math.imul(h ^ k, 16777619) >>> 0` | 33.1 ns | 1.16 ns | 1.04 ns |
| `Math.sin(k)` | 29.8 ns | 3.76 ns | 4.52 ns |
| `Math.random()` | 20.6 ns | 0.94 ns | 3.54 ns |
| `Math.floor(Math.random() * 6) + 1` | 39.4 ns | 0.95 ns | 3.42 ns |
| `if (x * x + y * y < 1)`, two random numbers | 53.6 ns | 1.75 ns | 8.79 ns |
| Shuffling an array with `Math.random()`, per element | 62.5 ns | 8.30 ns | 3.78 ns |
| `if (Number.isInteger(x))`, numbers | 33.6 ns | 0.79 ns | 0.44 ns |
| `if (Number.isInteger(x))`, values of several types | 28.7 ns | 1.99 ns | 0.50 ns |
| `if (!isNaN(x))` | 27.0 ns | 0.79 ns | 0.47 ns |
| `stats.min = Math.min(stats.min, x); stats.max = …` | 54.8 ns | 1.07 ns | 0.61 ns |
| `list.reduce((m, x) => Math.max(m, x), 0)`, per element | 30.4 ns | 0.77 ns | 0.46 ns |

### Strings and numbers

The loops add up the lengths of the strings, or read the value of the property or entry.

| Code | QuickJS | qjs4j |
|---|--:|--:|
| `String(i)` | 53.4 ns | 8.2 ns |
| `String(i * 0.37)` | 177 ns | 32.7 ns |
| `i.toString(16)` | 55.0 ns | 12.3 ns |
| `'key' + i` | 81.7 ns | 0.54 ns |
| `i + 'px'` | 60.5 ns | 0.54 ns |
| `'id-' + i + '-' + (i & 7)` | 140 ns | 1.06 ns |
| `` `${a}:${b}` ``, two strings | 93.7 ns | 1.54 ns |
| `a + b`, two strings | 59.8 ns | 22.3 ns |
| `text += i + ','`, up to 256 numbers | 111 ns | 27.4 ns |
| `text += 'x'`, up to 100,000 characters | 80.4 ns | 0.86 ns |
| `map.get('k' + i)` | 99.6 ns | 13.3 ns |
| `object['k' + i]` | 90.5 ns | 19.1 ns |
| `a.join(',')`, 100 numbers with fractions | 17.05 µs | 3.83 µs |
| `JSON.stringify(a)`, 100 integers | 7.98 µs | 688 ns |
| `pad(i)`, a script function that returns a string | 90.9 ns | 5.12 ns |

### Objects and arrays

`h` is an array with 16 slots, and `k` is `i & 15`.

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
| `a.push({ id: i })`, up to 1,000 elements | 120 ns | 15.0 ns |
| `m.set(k, (m.get(k) \|\| 0) + 1)`, string keys | 61.1 ns | 15.4 ns |
| `u.add(words[i & 7])` | 34.5 ns | 3.6 ns |
| `h[k] = { ...o, d: i }`, three properties | 259 ns | 8.6 ns |
| `a[i] = i * 2`, `a = new Array(1000)`, per element | 17.6 ns | 5.0 ns |

### Deleted properties

`d` is an object with string keys that gets and loses one property in every iteration.

| Operation | QuickJS | qjs4j |
|---|--:|--:|
| `s += o.c`, an object that has lost `a` | 19.5 ns | 1.1 ns |
| `delete o.a; o.a = i` | 87.4 ns | 54.2 ns |
| `delete o.z`, which `o` does not have | 25.0 ns | 44.4 ns |
| `d[k1] = i; delete d[k2]; s += d[k1]`, 500 string keys | 101 ns | 261 ns |
| `Object.keys(o)` after a deletion | 266 ns | 7.0 ns |
| `JSON.stringify(o)` after a deletion | 775 ns | 69.7 ns |

### Integer keys and missing elements

`o` is an object with integer keys: 64 of them in the first two rows, and three where the table
gives no other number. `h` is an array with eight slots, and `a` is an array with holes.

| Code | QuickJS | qjs4j | V8 |
|---|--:|--:|--:|
| `s += o[i & 63]` | 20.6 ns | 0.7 ns | 0.5 ns |
| `o[i & 63] = i` | 18.9 ns | 0.6 ns | 0.5 ns |
| `count[k] = (count[k] \|\| 0) + 1`, 64 keys | 35.2 ns | 6.8 ns | 3.5 ns |
| `memo[x] ?? (memo[x] = x * x)`, 64 keys | 31.5 ns | 3.8 ns | 1.2 ns |
| `s += o[k * 1000]`, 64 keys | 24.0 ns | 1.6 ns | 6.1 ns |
| `if ((i & 7) in o) s++` | 26.9 ns | 1.1 ns | 0.5 ns |
| `queue[t++] = x; s += queue[h]; delete queue[h++]` | 100 ns | 39.9 ns | 109 ns |
| `h[k] = { 0: i, 1: 2 }` | 119 ns | 20.3 ns | 4.8 ns |
| `h[k] = { ...o, 3: i }` | 272 ns | 38.6 ns | 64.5 ns |
| `const { a, ...rest } = o; s += rest[1]` | 299 ns | 14.5 ns | 242 ns |
| `for (const k of Object.keys(o)) s += o[k]` | 571 ns | 37.0 ns | 43.0 ns |
| `JSON.stringify(o)` | 883 ns | 58.5 ns | 172 ns |
| `if (a[i & 7] === undefined) s++` | 32.8 ns | 2.5 ns | 0.6 ns |
| `for (const x of a)`, five elements, per element | 53.5 ns | 3.6 ns | 0.4 ns |
| `a.forEach(f)`, five elements, per element | 59.8 ns | 1.4 ns | 1.3 ns |
| `const [x, y = 4] = a` | 187 ns | 5.8 ns | 0.7 ns |
| `if ((i % 5) in a) s++` | 26.9 ns | 1.1 ns | 0.7 ns |
| `a[k * 1000]`, an array with two elements | 38.1 ns | 1.4 ns | 7.1 ns |
| `s += a[i & 3]`, a frozen array without holes | 21.5 ns | 0.6 ns | 2.8 ns |

### Arguments objects

The loops call a function with three arguments, which uses its `arguments`.

| Code | QuickJS | qjs4j | V8 |
|---|--:|--:|--:|
| `Array.prototype.slice.call(arguments, 1)` | 451 ns | 0.1 ns | 10.0 ns |
| `[...arguments]` | 537 ns | 0.1 ns | 152 ns |
| `for (const x of arguments)` | 372 ns | 0.4 ns | 89.8 ns |
| `Array.from(arguments)` | 600 ns | 68.1 ns | 188 ns |
| `Array.prototype.join.call(arguments, ',')` | 398 ns | 94.6 ns | 82.0 ns |

### Copies and lists of properties

The second table shows the time for different numbers of properties, first in qjs4j and then in V8.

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
| `for (const k in o) s = (s + o[k]) \| 0`, four properties | 313 ns | 7.1 ns | 4.4 ns |
| `JSON.stringify(o)`, four numbers | 898 ns | 99.0 ns | 43.9 ns |

| Operation | 4 | 16 | 64 | 100 | 1,000 |
|---|--:|--:|--:|--:|--:|
| `{ ...o }` | 7.8 ns / 8.4 ns | 12.3 ns / 16.7 ns | 15.2 ns / 50.3 ns | 55.3 ns / 83.0 ns | 382 ns / 115.0 µs |
| `Object.keys(o)` | 11.9 ns / 4.7 ns | 12.7 ns / 7.4 ns | 15.6 ns / 20.3 ns | 17.4 ns / 30.3 ns | 100 ns / 11.5 µs |
| `Object.assign({}, o)` | 98.1 ns / 11.4 ns | 121 ns / 114 ns | 110 ns / 1.05 µs | 140 ns / 1.67 µs | 468 ns / 129.0 µs |
| `const { key0, ...rest } = o` | 7.4 ns / 35.2 ns | 38.4 ns / 170 ns | 108 ns / 922 ns | 326 ns / 1.66 µs | 3.37 µs / 117.0 µs |

### Updated properties

The loops update a property of one object, or of one of eight objects in the last two rows.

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

### Instances

The loops create an instance and store it in `h`, unless the table shows something else.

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

### Closures

The loops create the functions and store or call them.

| Loop | QuickJS | qjs4j |
|---|--:|--:|
| `h[k] = () => i` | 169 ns | 14.1 ns |
| `h[k] = () => 7`, which captures nothing | 118 ns | 11.4 ns |
| `h[k] = function () { return i; }` | 210 ns | 19.0 ns |
| `h[k] = async () => i` | 166 ns | 14.2 ns |
| `h[k] = make(i)` with `(k) => () => k` | 182 ns | 14.2 ns |
| `h[k] = o.on(i)`, a method that returns `() => this.x + k` | 213 ns | 14.5 ns |
| `h[k] = { get: () => v, set: (x) => { v = x; } }` | 457 ns | 28.3 ns |
| `const f = counter(); f(); s += f()` | 204 ns | 0.1 ns |
| `s += compose((x) => x + i, (x) => x * 2)(3)` | 543 ns | 0.5 ns |
| `s += a.map((x) => x + i)[2]`, three elements | 520 ns | 30.8 ns |
| `h[k] = { m() { return i; } }` | 269 ns | 110.9 ns |
| `h[k] = class { m() { return i; } }` | 606 ns | 314.5 ns |

### Calls of script functions

The loops add up the results of the calls.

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

### Functions that call each other

Most of these functions are recursive, or a call can reach several functions.

| Program | QuickJS | qjs4j | V8 |
|---|--:|--:|--:|
| `fib(10)`, per call | 17.1 ns | 6.4 ns | 2.1 ns |
| `ack(2, 14)`, the Ackermann function, per call | 16.5 ns | 7.1 ns | 2.4 ns |
| `hanoi(6, 'a', 'b', 'c')`, per call | 23.6 ns | 6.6 ns | 2.6 ns |
| `gcd(a, b)`, recursive, per result | 94.8 ns | 43.2 ns | 10.3 ns |
| `functions[i & 3](i)`, four different functions | 36.8 ns | 11.6 ns | 4.2 ns |
| `list[i & 15]()`, 16 closures of the same function | 24.0 ns | 5.4 ns | 0.8 ns |
| `counters[i & 3]()`, closures that count | 27.8 ns | 10.5 ns | 1.6 ns |
| `instructions[code[i & 7]](machine)`, five instructions | 39.3 ns | 9.5 ns | 3.4 ns |
| The value of an expression tree with five nodes | 228 ns | 113 ns | 46.9 ns |
| The sum of a tree with four nodes, recursive with `for...of` | 642 ns | 58.6 ns | 13.2 ns |
| All permutations of four values, recursive, per call | 555 ns | 35.8 ns | 4.4 ns |
| Quicksort of 64 numbers, per number | 278 ns | 38.1 ns | 13.2 ns |
| Merge sort of 64 numbers with `slice` and `push`, per number | 1.23 µs | 378 ns | 56.6 ns |
| A binary heap with 32 numbers, `push` and `pop` | 2.25 µs | 73.4 ns | 9.0 ns |
| The tokens of 24 characters | 4.44 µs | 1.03 µs | 152 ns |
| `deepEqual(a, b)`, nested objects with an array | 2.17 µs | 529 ns | 145 ns |
| `deepClone(o)`, a nested object with an array | 1.34 µs | 468 ns | 54.7 ns |
| `pipe(f, g, h)(x)`, by way of `reduce` | 253 ns | 157 ns | 14.6 ns |
| An LRU cache in a `Map`, `put` and `get` | 517 ns | 215 ns | 46.9 ns |
| `for (const f of listeners) f(x)`, a `Set` with two functions | 190 ns | 69.6 ns | 8.5 ns |

### Callbacks of built-in functions

The arrays, sets and maps have 1,000 elements. The times are per element.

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

### Loops

The loops add up numbers, unless the table shows something else.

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
| `for (let i = 0; i < 1000; i++)` | 12.9 ns | 0.3 ns |
| `for (let i = 0; i < a.length; i++) s += a[i]` | 17.0 ns | 0.4 ns |
| `for (let i = 0; i < n; i += 2)` | 19.4 ns | 0.3 ns |
| `while (i < n)` | 17.0 ns | 0.3 ns |
| `g += twice(i)`, a script function | 27.9 ns | 0.3 ns |

### Loops inside loops

The code is the innermost loop, which starts again in each iteration of the loop around it. The times are per iteration
of the innermost loop, unless the table shows something else.

| Loop | QuickJS | qjs4j | V8 |
|---|--:|--:|--:|
| `for (let j = 0; j < 4; j++) s = (s + a[j]) \| 0` | 23.5 ns | 1.1 ns | 0.3 ns |
| `for (let j = 0; j < a.length; j++) s = (s + a[j]) \| 0`, 16 elements | 21.2 ns | 0.5 ns | 0.3 ns |
| `for (const row of rows) for (const v of row) s = (s + v) \| 0`, five elements each | 46.1 ns | 0.9 ns | 0.6 ns |
| `for (const { x, y } of points) s += x * y`, ten objects | 38.0 ns | 1.1 ns | 1.0 ns |
| `for (const [k, v] of pairs) s += v`, three arrays | 192 ns | 1.7 ns | 0.8 ns |
| `while (x > 0) { s += x & 1; x >>= 1; }`, ten bits | 16.4 ns | 0.4 ns | 0.3 ns |
| `for (let p = list; p; p = p.next) s = (s + p.v) \| 0`, eight nodes | 18.3 ns | 2.9 ns | 0.7 ns |
| `for (let k = 0; k < 16; k++) s += a[i][k] * b[k][j]`, a matrix multiplication | 30.8 ns | 1.8 ns | 1.1 ns |
| `if (a[j] > a[j + 1]) …`, a bubble sort of 32 numbers | 52.2 ns | 3.0 ns | 0.6 ns |
| `for (let j = i * i; j < 1000; j += i) sieve[j] = 1`, a `Uint8Array` | 17.4 ns | 2.3 ns | 0.5 ns |
| `h = (h * 31 + w.charCodeAt(j)) \| 0`, words of four or five letters | 49.1 ns | 3.8 ns | 0.8 ns |
| `if (text[j] === ' ') …`, 25 characters | 63.8 ns | 2.2 ns | 0.8 ns |
| Binary search in 1,000 numbers, per search | 357 ns | 12.7 ns | 9.5 ns |
| `s += gcd(i & 1023, 360)`, a function with a loop, per call | 93.9 ns | 10.1 ns | 3.3 ns |
| `if (isPrime(i & 2047)) c++`, a function with a loop, per call | 142 ns | 4.5 ns | 4.4 ns |

### Calls through built-in functions

Most of these built-in functions call one that belongs to the script. The loops add up the results. `k` is a small
integer that changes in every iteration, and `h` is an array with 16 slots.

| Code | QuickJS | qjs4j | V8 |
|---|--:|--:|--:|
| `list.find((x) => x.id === k)`, four objects | 252 ns | 3.0 ns | 2.0 ns |
| `list.findIndex((x) => x === k)`, four numbers | 243 ns | 2.0 ns | 1.9 ns |
| `if (list.some((x) => x === k)) c++`, four numbers | 273 ns | 3.5 ns | 2.0 ns |
| `if (list.every((x) => x > k)) c++`, four numbers | 261 ns | 3.2 ns | 2.1 ns |
| `list.forEach((x) => { s += x; })`, four numbers | 283 ns | 3.8 ns | 6.1 ns |
| `list.reduce((a, x) => a + x, k)`, four numbers | 226 ns | 3.7 ns | 1.3 ns |
| `h[k] = list.map((x) => x + i)`, four numbers | 619 ns | 52.0 ns | 32.2 ns |
| `h[k] = list.filter((x) => x > k)`, four numbers | 531 ns | 45.3 ns | 8.8 ns |
| `users.filter(…).map(…).reduce(…)`, three objects | 1.08 µs | 82.7 ns | 52.7 ns |
| `rows.forEach((row) => { row.forEach((x) => { t += x * i; }); })`, five numbers | 895 ns | 12.7 ns | 5.1 ns |
| `list.forEach((x) => { out.push(x + i); })`, per element | 94.8 ns | 19.0 ns | 2.4 ns |
| `f.call(o, k, 2)` | 43.0 ns | 0.7 ns | 0.3 ns |
| `f.apply(null, arguments)` | 217 ns | 0.4 ns | 3.3 ns |
| `g(k)`, where `g = f.bind({ a: 1 })` | 35.8 ns | 0.7 ns | 0.3 ns |
| `f.bind({ a: 1 }, k)()` | 316 ns | 0.4 ns | 0.3 ns |
| `partial(f, k, 2)(3)`, where `partial = (f, ...rest) => f.bind(null, ...rest)` | 665 ns | 0.4 ns | 0.3 ns |
| `list.map(o.f.bind(o))`, four numbers | 677 ns | 52.2 ns | 21.5 ns |
| `h[k] = f.bind({ v: i })` | 285 ns | 49.5 ns | 4.8 ns |
| `Base.call(this, x)` in a constructor, per instance | 165 ns | 6.7 ns | 20.5 ns |
| `Math.min(...list)`, four numbers | 440 ns | 6.1 ns | 1.1 ns |
| `list.includes(k)`, six numbers | 49.2 ns | 11.5 ns | 3.5 ns |
| `list.at(-1 - k)` | 33.7 ns | 3.5 ns | 0.5 ns |
| `Array.isArray(list[k])` | 28.8 ns | 2.0 ns | 0.7 ns |
| `o.hasOwnProperty(names[k])` | 36.0 ns | 7.8 ns | 4.3 ns |

### Sorting

The times are per sort with its copy, or per element where noted.

| Code | QuickJS | qjs4j | V8 |
|---|--:|--:|--:|
| `[3, x, 2, 5, 1].sort((a, b) => a - b)` | 450 ns | 79.3 ns | 8.79 ns |
| `list.slice().sort((a, b) => a.k - b.k)`, 8 objects | 1.12 µs | 102 ns | 26.4 ns |
| The same with 15 objects | 1.85 µs | 188 ns | 54.7 ns |
| `[...list].sort((a, b) => a.x - b.x \|\| b.y - a.y)`, 8 objects | 1.26 µs | 106 ns | 29.3 ns |
| `list.slice().sort(byName)`, 6 objects, by a string | 1.12 µs | 120 ns | 129 ns |
| The median of 5 numbers, from a sorted copy | 807 ns | 84.7 ns | 24.4 ns |
| `list.toSorted((a, b) => a - b)`, 4 numbers | 387 ns | 42.4 ns | 46.9 ns |
| `Object.entries(counts).sort((a, b) => b[1] - a[1])`, 4 entries | 1.28 µs | 121 ns | 172 ns |
| `list.sort((a, b) => a.k - b.k)`, 10 objects, one of them changed | 738 ns | 98.7 ns | 31.2 ns |
| `[...words].sort((a, b) => a.localeCompare(b))`, 5 words | 1.86 µs | 230 ns | 29.3 ns |
| 1,000 objects by a number, per element | 243 ns | 191 ns | 62.5 ns |
| 1,000 objects by a string, per element | 426 ns | 230 ns | 113 ns |
| 1,000 numbers, per element | 183 ns | 96.9 ns | 62.5 ns |

### Changes and copies of arrays

The times are per iteration, or as noted.

| Code | QuickJS | qjs4j | V8 |
|---|--:|--:|--:|
| `queue.push(queue.shift())`, 4 numbers | 53.5 ns | 20.6 ns | 6.84 ns |
| A stack of up to 11 numbers, per number | 59.8 ns | 22.5 ns | 1.59 ns |
| `pool.pop() ?? { x: 0 }`, and `pool.push(o)` later | 72.6 ns | 22.6 ns | 1.77 ns |
| Breadth-first search with `queue.shift()`, per node | 320 ns | 53.1 ns | 14.6 ns |
| `new Array(8).fill(x)` | 432 ns | 23.5 ns | 33.2 ns |
| `list.reverse()`, 6 numbers | 32.5 ns | 10.8 ns | 5.37 ns |
| `list.splice(k, 1)` and `list.push(x)`, 6 numbers | 252 ns | 45.8 ns | 18.1 ns |
| `list.unshift(x)` and `list.pop()`, 5 numbers | 74.5 ns | 22.7 ns | 12.7 ns |
| `list.slice(1, 4)` | 316 ns | 18.5 ns | 11.2 ns |
| `[[1, 2], [3], [4, 5]].flat()` | 497 ns | 52.8 ns | 28.3 ns |
| `list.toReversed()`, 6 numbers | 117 ns | 20.5 ns | 11.7 ns |
| `list.with(k, x)`, 6 numbers | 136 ns | 19.6 ns | 11.7 ns |

### Values that can be missing

| Code | QuickJS | qjs4j | V8 |
|---|--:|--:|--:|
| `list[k].a?.b ?? 0`, objects with and without the property | 32.1 ns | 1.9 ns | 1.3 ns |
| `list[k] ?? 9`, also past the end of the array | 29.3 ns | 1.7 ns | 0.8 ns |
| `f(k)`, where `f = (a, b = 2, { c = 3 } = {}) => a + b + c` | 146 ns | 0.3 ns | 0.3 ns |
| `count[w] = (count[w] \|\| 0) + 1`, three words | 45.6 ns | 18.7 ns | 9.8 ns |

### Reads after stores

An iteration stores into an array or an object, and then reads one that could be the same.

| Loop | QuickJS | qjs4j | V8 |
|---|--:|--:|--:|
| `a[i & 7] = i; s = (s + a[(i + 3) & 7]) \| 0` | 28.7 ns | 5.5 ns | 0.7 ns |
| `t = a[j]; a[j] = a[k]; a[k] = t; s = (s + a[0]) \| 0` | 52.1 ns | 9.4 ns | 1.4 ns |
| `f[i] += i; s += f[i] & 1`, a `Float64Array` | 46.1 ns | 0.8 ns | 0.6 ns |
| Inserting a number into a heap of up to 200, per number | 144 ns | 51.4 ns | 4.2 ns |
| `p.x = i & 15; s = (s + q.x) \| 0`, two of eight objects | 40.3 ns | 7.2 ns | 1.0 ns |
| `from.money--; to.money++; from.count++; to.count++`, two of eight objects | 48.5 ns | 40.3 ns | 1.9 ns |
| `p.v = (p.v + 1) & 255; p = p.next; s = (s + p.v) \| 0` | 31.2 ns | 6.8 ns | 1.5 ns |
| An n-body simulation with five bodies, per pair of bodies | 258 ns | 66.1 ns | 4.5 ns |

### Iteration

The collections have 1,000 elements. The times are per value.

| Loop | QuickJS | qjs4j |
|---|--:|--:|
| `for (const [k, v] of map)` | 244 ns | 5.7 ns |
| `for (const v of map.values())` | 14.9 ns | 5.7 ns |
| `for (const v of set)` | 14.9 ns | 5.5 ns |
| `for (const [i, v] of array.entries())` | 228 ns | 5.8 ns |
| `for (const [a, b] of pairs)`, an array of arrays | 138 ns | 2.0 ns |
| `for (const o of objects) s += o.v` | 18.4 ns | 0.9 ns |
| `for (const v of typed)`, a `Float64Array` | 14.8 ns | 5.8 ns |
| `for (const c of text) if (c === 'c') s++` | 40.4 ns | 4.4 ns |
| `for (const v of array) copy.push(v)` | 27.6 ns | 8.8 ns |

### Loops over small collections

Each of these loops is inside another one. The times are per iteration of the outer loop.

| Loop or expression | QuickJS | qjs4j | V8 |
|---|--:|--:|--:|
| `for (const [k, v] of map) s += k * v`, three entries | 913 ns | 10.7 ns | 7.1 ns |
| `for (const v of map.values()) s += v`, three entries | 191 ns | 9.3 ns | 3.9 ns |
| `for (const v of set) s += v`, four values | 200 ns | 11.3 ns | 4.0 ns |
| `for (const [i, v] of array.entries()) s += i * v`, three elements | 858 ns | 3.9 ns | 4.3 ns |
| `for (const i of array.keys()) s += i`, three elements | 195 ns | 2.0 ns | 1.0 ns |
| `for (const v of typed) s += v`, a `Float64Array` with four numbers | 210 ns | 10.4 ns | 4.6 ns |
| `for (const c of text) if (c === 'l') s++`, 11 characters | 597 ns | 31.3 ns | 24.4 ns |
| `map.forEach((v, k) => { s += k * v; })`, three entries | 230 ns | 5.8 ns | 14.6 ns |
| `set.forEach((v) => { s += v; })`, four values | 249 ns | 5.1 ns | 16.6 ns |
| `findKey(map, x)`, a function with such a loop, three entries | 724 ns | 3.6 ns | 5.9 ns |
| `for (const [k, set] of graph) for (const v of set) s += k * v`, three sets | 1.39 µs | 51.3 ns | 13.7 ns |
| `[...set].length`, four values | 400 ns | 1.7 ns | 7.8 ns |
| `[...a, ...b].length`, two sets with five values | 598 ns | 65.2 ns | 15.1 ns |
| `Array.from(map.keys()).length`, three entries | 428 ns | 1.5 ns | 9.0 ns |
| A Caesar cipher over 11 characters, `for (const c of text) out += …` | 1.83 µs | 417 ns | 125 ns |

### Numbers of views, dates and texts

`view` is a `DataView`, and `d` is one of several dates. `k` and `j` change in every iteration.

| Code | QuickJS | qjs4j | V8 |
|---|--:|--:|--:|
| `view.getUint16(k, true)` | 30.5 ns | 1.1 ns | 0.4 ns |
| `view.getFloat64(k)` | 27.7 ns | 1.1 ns | 0.7 ns |
| `view.setInt32(k, i)` | 27.0 ns | 1.1 ns | 0.3 ns |
| `view.setInt32(k, i); s += view.getInt32(j)` | 48.6 ns | 10.5 ns | 0.6 ns |
| A class that reads one, two and four bytes in turn, per value | 212 ns | 101 ns | 30.3 ns |
| `d.getHours() * 60 + d.getMinutes()` | 269 ns | 4.2 ns | 5.4 ns |
| `d.getFullYear() * 12 + d.getMonth()` | 269 ns | 12.5 ns | 5.4 ns |
| `if (d.getTime() > limit) s++` | 37.9 ns | 1.4 ns | 0.8 ns |
| `+text`, one to four digits | 57.4 ns | 3.6 ns | 2.0 ns |
| `+text`, with a fraction | 68.3 ns | 5.4 ns | 16.1 ns |

### Array patterns and copies

Times are per pattern.

| Pattern | QuickJS | qjs4j |
|---|--:|--:|
| `[x, y] = [y, x]` | 256 ns | 0.1 ns |
| `const [a, b] = pair` | 180 ns | 1.8 ns |
| `const [a = 1] = list` | 172 ns | 5.5 ns |
| `const [a, ...rest] = list` | 366 ns | 332 ns |
| `f(pair)` with `function f([a, b])` | 179 ns | 1.9 ns |
| `const [a, b] = text`, a string | 218 ns | 5.1 ns |

Each copy of 1,000 values goes into a 16-slot array. Times are per copy.

| Retained copy | QuickJS | qjs4j | V8 |
|---|--:|--:|--:|
| `h[i & 15] = [...array]` | 9.71 µs | 372 ns | 84.2 ns |
| `h[i & 15] = [...set]` | 14.29 µs | 2.67 µs | 792 ns |
| `h[i & 15] = Array.from(set)` | 15.43 µs | 2.65 µs | 938 ns |

### Promises

The times are per handler, or per element or `await` where noted.

| Code | QuickJS | qjs4j | V8 |
|---|--:|--:|--:|
| `p = p.then(f).then(g)`, two handlers in turn | 654 ns | 52.9 ns | 12.2 ns |
| `p = p.then((v) => (v + i) \| 0)`, a new closure each time | 812 ns | 103 ns | 15.6 ns |
| `p = p.then((v) => ({ n: v.n + 1 }))` | 883 ns | 60.1 ns | 19.8 ns |
| `settled.then(f)`, where `f` adds to a captured variable | 661 ns | 23.9 ns | 15.4 ns |
| `p = p.then(f).catch(g)`, where `f` throws | 655 ns | 262 ns | 62.5 ns |
| `new Promise((resolve) => resolve(i)).then(f)` | 1.25 µs | 391 ns | 28.1 ns |
| `await Promise.all(eight)`, per element | 1.51 µs | 186 ns | 45.4 ns |
| `await i`, a number | 738 ns | 2.3 ns | 16.6 ns |
| `await g(i)`, an async function | 786 ns | 143 ns | 13.3 ns |

### Regular expressions

Most loops go through eight short lines of text.

| Task | Code | QuickJS | qjs4j | V8 |
|---|---|--:|--:|--:|
| Letters, then digits | `/^[a-z]+\d+$/.test(id)` | 157 ns | 11.3 ns | 10.3 ns |
| Date with captures | `/(\d{4})-(\d{2})-(\d{2})/.exec(date)` | 372 ns | 51.3 ns | 38.1 ns |
| Name and value | `/(\w+)\s*=\s*(.*)/.exec(line)` | 845 ns | 129 ns | 164 ns |
| Address in a text | `/[\w.]+@[\w.]+\.\w+/.test(line)` | 566 ns | 45.8 ns | 32.2 ns |
| One of four words | `/\b(?:foo\|bar\|dolor\|users)\b/.test(line)` | 340 ns | 69.3 ns | 12.2 ns |
| Ignoring case | `/select\|update/i.test(line)` | 318 ns | 61.9 ns | 10.3 ns |
| Repeated group | `/^(?:[a-z]+\.)*[a-z]+$/.test(host)` | 228 ns | 36.5 ns | 15.6 ns |
| Back reference | `/<(\w+)[^>]*>(.*?)<\/\1>/.exec(line)` | 231 ns | 25.4 ns | 12.7 ns |
| Lookarounds | `/(?<=\$)\d+(?=\.)/.exec(line)` | 259 ns | 57.7 ns | 18.1 ns |
| Unicode letters | `/\p{L}{4,}/u.exec(line)` | 232 ns | 53.3 ns | 36.1 ns |
| 14 tokens of a text | `/\s*(?:(\d+)\|([a-z]\w*)\|(.))/y.exec(text)` | 3.66 µs | 1.13 µs | 344 ns |
| All words | `line.match(/\w+/g)` | 1.85 µs | 30.3 ns | 70.3 ns |
| Split | `line.split(/\s*,\s*/)` | 3.07 µs | 34.8 ns | 6.59 ns |
| Replace all | `line.replace(/\d+/g, '#')` | 415 ns | 55.5 ns | 31.2 ns |

The loops below go through 1,024 different texts, more than V8 keeps results for.

| Code | QuickJS | qjs4j | V8 |
|---|--:|--:|--:|
| `line.split(/\s*,\s*/)`, four parts | 3.37 µs | 91.1 ns | 66.4 ns |
| `text.split(/\s+/)`, five words | 3.40 µs | 112 ns | 76.2 ns |
| `text.split(/ /, 2)` | 1.67 µs | 53.0 ns | 48.8 ns |
| `text.split(' ')`, five words | 484 ns | 64.3 ns | 121 ns |
| `text.match(/\w+/g)`, five words | 1.65 µs | 140 ns | 60.5 ns |
| `text.match(/fox(\d+)/)` | 505 ns | 43.4 ns | 25.4 ns |
| `for (const m of text.matchAll(/(\w)(\w*)/g))`, five matches | 3.14 µs | 338 ns | 203 ns |
| `while ((m = r.exec(text)) !== null)`, five matches | 1.15 µs | 214 ns | 97.7 ns |
| `text.replace(/\s+/g, '-')` | 503 ns | 115 ns | 76.2 ns |
| `line.replace(/(\w+) , (\w+)/, '$2=$1')` | 394 ns | 76.0 ns | 164 ns |
| `text.replace(/([a-z])(\w*)/g, (m, a, b) => b + a)` | 4.07 µs | 336 ns | 438 ns |
| `text.search(/fox/)` | 366 ns | 21.6 ns | 16.6 ns |

### Code from strings

The times are per evaluation, or per function and call.

| Code | QuickJS | qjs4j |
|---|--:|--:|
| Indirect `eval`, one of 16 expressions | 1.59 µs | 248 ns |
| Indirect `eval`, a new expression each time | 1.65 µs | 866 ns |
| Indirect `eval`, a new 9-line function each time | 17.53 µs | 8.94 µs |
| Direct `eval` in a function, the same expression | 1.89 µs | 563 ns |
| Direct `eval` in a function, a new expression each time | 2.28 µs | 1.50 µs |
| `new Function('a', 'b', 'return a + b')` and a call | 3.61 µs | 316 ns |
| `new Function`, a new body each time, and a call | 3.53 µs | 1.53 µs |

### Dates and other constructors

`h` is an array with 16 slots, and `d` is a new `Date`.

| Loop | QuickJS | qjs4j |
|---|--:|--:|
| `h[k] = new Date(i)` | 85.9 ns | 6.4 ns |
| `s += new Date().getTime() > 5 ? 1 : 0` | 133 ns | 25.2 ns |
| `d.getUTCFullYear() * 12 + d.getUTCMonth()` of a new `Date` | 158 ns | 16.0 ns |
| `new Date(text).getTime() % 7`, one of four ISO strings | 219 ns | 113 ns |
| `h[k] = new Map()` | 120 ns | 10.1 ns |
| `const t = new Set(); t.add(i); h[k] = t` | 168 ns | 18.1 ns |
| `h[k] = new Array(8)` | 133 ns | 16.4 ns |
| `h[k] = new RegExp(p[i & 3], 'g')` | 502 ns | 29.3 ns |

## qjs4j on the JVM

### JDK version

The table compares the medians of all 84 operations with those on JDK 17, in nine rounds on each
JDK.

| JDK | Time relative to JDK 17, geometric mean | Operations faster than on JDK 17 |
|---|--:|--:|
| Corretto 17.0.16 | 1.00 | — |
| Corretto 21.0.9 | 1.01 | 26 of 84 |
| Corretto 25.0.1 | 1.00 | 34 of 84 |

### Generated code

qjs4j generates JVM bytecode for hot functions, loops and regular expressions. A host can turn that off with
`JSRuntimeOptions.setLoopCompilationThreshold(-1)`. The table compares both settings for the
80 operations that use generated code. Off and On show JDK 17 times from separate measurements.
The geometric means of the paired median ratios are 0.19, 0.18 and 0.18 on JDK 17, 21 and 25.

| Operation | Off | On | Ratio, JDK 17 | Ratio, JDK 21 | Ratio, JDK 25 |
|---|--:|--:|--:|--:|--:|
| Array destructuring | 9.48 ns | 0.09 ns | 0.01 | 0.01 | 0.01 |
| Rest parameters | 3.85 ns | 0.05 ns | 0.01 | 0.01 | 0.01 |
| Spread arguments | 48.2 ns | 0.86 ns | 0.02 | 0.02 | 0.02 |
| Concatenation | 34.4 ns | 0.73 ns | 0.02 | 0.02 | 0.02 |
| Template literal | 53.2 ns | 1.35 ns | 0.03 | 0.03 | 0.03 |
| for...of | 10.88 µs | 358 ns | 0.03 | 0.03 | 0.03 |
| Private field | 9.91 ns | 0.34 ns | 0.03 | 0.04 | 0.04 |
| Integer arithmetic | 8.30 ns | 0.33 ns | 0.04 | 0.04 | 0.04 |
| forEach | 12.22 µs | 601 ns | 0.05 | 0.05 | 0.05 |
| Spread copy | 19.3 ns | 0.99 ns | 0.05 | 0.06 | 0.05 |
| Function.prototype.call | 6.27 ns | 0.33 ns | 0.05 | 0.06 | 0.05 |
| Functions / Method call | 6.30 ns | 0.38 ns | 0.06 | 0.06 | 0.05 |
| try/catch, no throw | 6.15 ns | 0.35 ns | 0.06 | 0.06 | 0.06 |
| Global variable read and write | 6.21 ns | 0.35 ns | 0.06 | 0.06 | 0.06 |
| Float64Array read and write | 15.2 ns | 0.87 ns | 0.06 | 0.05 | 0.05 |
| reduce | 10.19 µs | 593 ns | 0.06 | 0.07 | 0.07 |
| map | 27.68 µs | 1.65 µs | 0.06 | 0.06 | 0.06 |
| Function call | 5.86 ns | 0.35 ns | 0.06 | 0.05 | 0.05 |
| Property write | 7.56 ns | 0.49 ns | 0.06 | 0.08 | 0.08 |
| Uint8Array read and write | 16.7 ns | 1.07 ns | 0.06 | 0.06 | 0.06 |
| Closure variable read and write | 4.90 ns | 0.35 ns | 0.07 | 0.07 | 0.07 |
| Loop iteration | 4.90 ns | 0.35 ns | 0.07 | 0.07 | 0.07 |
| filter | 28.00 µs | 2.01 µs | 0.07 | 0.07 | 0.07 |
| switch on strings | 31.3 ns | 2.80 ns | 0.09 | 0.09 | 0.10 |
| Indexed read | 5.99 ns | 0.57 ns | 0.10 | 0.09 | 0.08 |
| slice | 36.6 ns | 3.56 ns | 0.10 | 0.09 | 0.10 |
| Math functions | 5.85 ns | 0.66 ns | 0.12 | 0.11 | 0.12 |
| Spread into characters | 25.9 ns | 3.35 ns | 0.13 | 0.12 | 0.10 |
| Object destructuring | 11.2 ns | 1.60 ns | 0.14 | 0.12 | 0.12 |
| Property read | 7.75 ns | 1.12 ns | 0.15 | 0.14 | 0.15 |
| Spread a Set | 27.8 ns | 4.00 ns | 0.15 | 0.11 | 0.10 |
| Property read, four shapes | 8.03 ns | 1.19 ns | 0.15 | 0.13 | 0.13 |
| Classes / Method call | 11.2 ns | 1.73 ns | 0.16 | 0.15 | 0.12 |
| Inherited method call | 8.05 ns | 1.31 ns | 0.16 | 0.16 | 0.13 |
| Object spread | 45.1 ns | 7.61 ns | 0.17 | 0.16 | 0.15 |
| Map iteration | 25.44 µs | 4.40 µs | 0.17 | 0.19 | 0.11 |
| Instance creation | 36.2 ns | 6.58 ns | 0.18 | 0.18 | 0.17 |
| Subclass instance creation | 36.6 ns | 6.84 ns | 0.18 | 0.18 | 0.19 |
| Property deletion | 35.6 ns | 6.63 ns | 0.19 | 0.19 | 0.18 |
| Object literal creation | 36.5 ns | 7.10 ns | 0.19 | 0.19 | 0.19 |
| Property addition | 36.2 ns | 7.15 ns | 0.20 | 0.20 | 0.20 |
| await a value | 10.1 ns | 2.03 ns | 0.20 | 0.10 | 0.13 |
| Promise.then | 112 ns | 25.6 ns | 0.23 | 0.24 | 0.22 |
| Array literal creation | 38.9 ns | 9.65 ns | 0.25 | 0.24 | 0.25 |
| Indexed write | 2.48 ns | 0.63 ns | 0.26 | 0.25 | 0.24 |
| test | 52.7 ns | 14.3 ns | 0.27 | 0.35 | 0.30 |
| Date construction | 24.1 ns | 6.52 ns | 0.27 | 0.26 | 0.24 |
| Number to string | 28.0 ns | 8.27 ns | 0.29 | 0.31 | 0.31 |
| Computed property read | 27.5 ns | 7.99 ns | 0.30 | 0.27 | 0.26 |
| replace, string pattern | 79.0 ns | 25.1 ns | 0.31 | 0.32 | 0.34 |
| String to number | 33.3 ns | 10.7 ns | 0.32 | 0.30 | 0.34 |
| Object.keys | 27.2 ns | 8.86 ns | 0.33 | 0.30 | 0.34 |
| Number formatting | 49.4 ns | 17.5 ns | 0.36 | 0.38 | 0.37 |
| Closure creation | 38.3 ns | 14.6 ns | 0.38 | 0.45 | 0.28 |
| Map.groupBy | 40.45 µs | 15.12 µs | 0.38 | 0.42 | 0.42 |
| toUpperCase | 51.9 ns | 19.9 ns | 0.38 | 0.31 | 0.30 |
| Floating-point arithmetic | 3.62 ns | 1.42 ns | 0.39 | 0.40 | 0.40 |
| exec with captures | 126 ns | 52.4 ns | 0.42 | 0.46 | 0.42 |
| split and join | 231 ns | 106 ns | 0.45 | 0.54 | 0.57 |
| charCodeAt | 6.40 ns | 3.00 ns | 0.47 | 0.36 | 0.47 |
| Date formatting | 112 ns | 57.2 ns | 0.51 | 0.50 | 0.62 |
| throw and catch an Error | 222 ns | 119 ns | 0.54 | 0.55 | 0.50 |
| Indirect eval | 300 ns | 175 ns | 0.54 | 0.54 | 0.53 |
| Recursive calls, fib(20) | 208.69 µs | 116.90 µs | 0.56 | 0.51 | 0.54 |
| Map get, string keys | 8.46 ns | 5.45 ns | 0.64 | 0.55 | 0.57 |
| Append to a growing array | 7.44 ns | 5.39 ns | 0.73 | 0.79 | 0.77 |
| JSON.stringify | 266 ns | 199 ns | 0.74 | 0.72 | 0.95 |
| Proxy get trap | 16.3 ns | 11.8 ns | 0.75 | 0.74 | 0.77 |
| Global replace | 167 ns | 126 ns | 0.75 | 0.76 | 1.10 |
| Object.fromEntries | 234 ns | 194 ns | 0.76 | 0.65 | 0.75 |
| Date.now() | 16.8 ns | 13.2 ns | 0.78 | 0.80 | 0.76 |
| Generator | 6.32 ns | 5.18 ns | 0.89 | 0.81 | 0.80 |
| Arrays / indexOf | 162 ns | 149 ns | 0.89 | 0.93 | 0.93 |
| instanceof | 2.66 ns | 2.39 ns | 0.90 | 0.82 | 0.95 |
| JSON.parse | 477 ns | 439 ns | 0.91 | 0.88 | 0.84 |
| Getter | 12.3 ns | 11.6 ns | 0.93 | 0.84 | 0.91 |
| sort | 84.16 µs | 81.44 µs | 0.95 | 0.98 | 0.93 |
| Strings / indexOf | 349 ns | 352 ns | 0.97 | 0.96 | 1.01 |
| Set from an array | 13.26 µs | 13.03 µs | 0.98 | 0.99 | 0.98 |
| in operator | 10.3 ns | 10.1 ns | 0.98 | 0.96 | 0.97 |

### Warm-up

The table shows how many milliseconds a fresh JVM needs for a number of iterations in calls of
10,000, without and with generated code. Each value is the median of nine processes on JDK 17.

| Loop | 100,000 | 300,000 | 1,000,000 | 3,000,000 |
|---|--:|--:|--:|--:|
| `s = (s + i) \| 0` | 5.3 / 5.2 | 13.3 / 13.2 | 20.9 / 31.1 | 41.2 / 33.1 |
| `s = (s + p[i & 7].x) \| 0` | 22.2 / 26.5 | 39.1 / 41.8 | 55.0 / 55.3 | 94.4 / 58.9 |
| `for (const v of array)` | 10.7 / 10.7 | 26.5 / 26.5 | 56.5 / 70.8 | 111.7 / 78.5 |
| `u[k] = (u[j] + i) & 255` | 35.4 / 39.5 | 65.8 / 64.2 | 93.0 / 78.3 | 140.0 / 81.9 |
| `s = (s + o[key]) \| 0` | 22.3 / 27.3 | 39.3 / 41.7 | 58.8 / 58.7 | 102.1 / 71.7 |
| `g = (g + i) \| 0`, a global | 18.1 / 17.7 | 28.7 / 31.1 | 37.7 / 41.0 | 55.5 / 43.0 |
| `t.slice(i & 7, 12)` | 26.4 / 32.1 | 48.1 / 49.8 | 81.3 / 65.5 | 154.1 / 69.0 |
| `h[k] = { x: i, y: i }` | 35.7 / 39.8 | 63.6 / 65.9 | 95.2 / 88.9 | 169.0 / 117.0 |
| `for (const [k, v] of map)` | 43.3 / 40.6 | 67.6 / 57.2 | 84.5 / 70.5 | 129.7 / 91.4 |
| `for (const k in o) s = (s + o[k]) \| 0`, four properties | 83.0 / 59.4 | 116.2 / 75.2 | 199.6 / 105.5 | 416.0 / 180.4 |
| A matrix multiplication, per innermost step | 96.9 / 62.3 | 151.3 / 72.6 | 241.5 / 86.6 | 474.9 / 111.2 |

### Time to first result

The table shows the time of the first round of a workload and of all its rounds in a fresh JVM, in
milliseconds. Each value is the median of five runs on 31 December 2026.
[Warm-up workloads](../src/test/resources/performance/warm-up.js)

| Workload | JDK 17, first round | JDK 17, all rounds | JDK 21, first round | JDK 21, all rounds | JDK 25, first round | JDK 25, all rounds |
|---|--:|--:|--:|--:|--:|--:|
| Recursive `fib(25)`, 30 rounds | 29 | 114 | 29 | 106 | 29 | 109 |
| `for...in` over 1,000 keys, 100 times a round, 30 rounds | 55 | 138 | 56 | 134 | 55 | 139 |
| Throw and catch an `Error`, 50,000 times a round, 30 rounds | 73 | 367 | 72 | 380 | 70 | 368 |
| A method call, 1,000,000 times a round, 12 rounds | 28 | 37 | 26 | 35 | 33 | 44 |
| `new` of a class and a method call, 300,000 times a round, 12 rounds | 11 | 49 | 10 | 49 | 16 | 60 |

### Memory

The table shows the heap that is left after a full collection on JDK 17, measured on 29 December
2026 with 200,000 items of each kind.

| Item | Size |
|---|--:|
| A context with nothing in it | 339 KB |
| `{}` | 59 B |
| `{x, y, z}` | 99 B |
| An instance of a class with two fields | 92 B |
| An object with 8 property names of its own | 956 B |
| `JSON.parse` of an object with 8 such names | 958 B |
| `[]` | 91 B |
| `[i, i, i]` | 132 B |
| `() => i` | 195 B |
| A string, `'name-' + i` | 83 B |
| A `Map` entry with a number key | 81 B |
| A `Set` entry with a string | 136 B |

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
  The tables measure none of those. [Code from strings](#code-from-strings) covers compiling short sources.
- **The comparison tables measure steady state only.** Every number in them is taken after
  warm-up. A freshly started JVM runs qjs4j's interpreter in HotSpot's own bytecode interpreter
  until the JIT compiles it, and V8 starts every function in Ignition. Short-lived scripts see
  neither engine at the speeds above. For qjs4j, see
  [time to first result](#time-to-first-result).
- **One machine.** The results come from one ARM64 Mac. Other processors, operating systems,
  JDKs and compiler flags for QuickJS will shift the numbers, and can shift some ratios.
- **The V8 column is V8 alone.** No host call happens inside a timed loop, so the cost of
  crossing between Java and V8 through Javet is not included. That cost matters for scripts that
  call into Java often.
