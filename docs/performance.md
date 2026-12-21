# Performance

We measured 84 JavaScript operations in QuickJS, qjs4j and V8 through Javet on 15 and 21 December 2026.
All three engines ran the same benchmark script. The [test environment](#test-environment) lists
the engine versions, and [Reproducing](#reproducing) gives the commands for both JVM configurations.

## Summary

| Comparison | Geometric mean of time ratios | Range | Left side faster in |
|---|--:|--:|--:|
| qjs4j ÷ QuickJS | **0.63×** | 0.12× – 2.06× | 56 of 84 |
| qjs4j ÷ V8 | **9.93×** | 0.43× – 1,221× | 6 of 84 |
| QuickJS ÷ V8 | **15.8×** | 0.99× – 801× | 1 of 84 |

Each ratio divides the first engine's time by the second engine's time for the same operation.
The geometric mean gives all 84 operations equal weight. For example, qjs4j took
0.40× QuickJS's time to parse JSON and 0.33× its time for a loop iteration.

## Test environment

| Item | Value |
|---|---|
| Dates | 2026-12-15 for QuickJS and V8, 2026-12-21 for qjs4j |
| Machine | MacBook Pro (Mac16,5), Apple M4 Max, 16 cores (12 performance, 4 efficiency), 64 GB memory |
| Operating system | macOS 27.2.1 (build 26B131), arm64 |
| Power | AC power, Low Power Mode off |
| System load | Shared desktop. The one-minute load average ranged from 20.1 to 44.8 during the QuickJS and V8 rounds. It ranged from 18.7 to 26.6 during the paired qjs4j runs. |

| Engine | Version | Configuration |
|---|---|---|
| qjs4j | 0.3.0 development build from `2391266d` with local changes | Default `JSRuntime` and `JSContext`. Amazon Corretto 17.0.16 (OpenJDK 64-Bit Server VM 17.0.16+8-LTS), `-Xmx2g -Xss8m`, default G1 garbage collector and tiered JIT compilation. |
| QuickJS | 2025-09-13 (git `f1139494`) | `qjs` built with the source tree's Makefile (clang, `-O2`, no LTO), run as a child process. |
| V8 | 15.8.62.52 | Javet 6.0.4, i18n build, default V8 flags. V8 used the Ignition interpreter and the Sparkplug, Maglev and TurboFan compilers. |

## Method

### Harness

A single script, [`common-operations.js`](../src/test/resources/performance/common-operations.js),
defines all 84 benchmark functions for the three engines.

- Each benchmark is a function `run(n)` that performs one operation `n` times in a loop and
  returns a checksum computed from the results.
- QuickJS and V8 used the script’s `Date.now()` timer. qjs4j used a Java driver that timed
  each batch with `System.nanoTime()`, including the function call and any pending microtasks.

### Procedure

1. **Pre-warm.** QuickJS and V8 ran each benchmark for 50 ms. qjs4j ran five batches targeting 5 ms each.
2. **Verify.** Each benchmark ran with `n = 64`. All 84 checksums agreed across all 14 engine runs.
3. **Calibrate.** QuickJS and V8 increased `n` until a run took at least 20 ms, then scaled it to
   target 100 ms. qjs4j used earlier timings to select a fixed iteration count targeting 4 ms.
4. **Warm up.** QuickJS and V8 ran for 500 ms and recalibrated. qjs4j ran five passes in shuffled
   order, with five batches per operation in each pass. It discarded the first pass and the
   first batch of each remaining pass.
5. **Measure.** Each round reports the median of 16 timed batches for qjs4j and five timed
   samples each for QuickJS and V8.

We report the median of eight qjs4j rounds from 21 December and three rounds each for
QuickJS and V8 from 15 December.
Each qjs4j round was paired with a separate run of the baseline build. The builds ran one
at a time, alternating which ran first. We repeated a pair if other processes used more than
12.75 CPU cores in at least a third of the two-second checks. The one-minute load average
also reflects work before each round.

Each QuickJS round used a fresh process, and each qjs4j round started in a fresh JVM.
In the earlier rounds, we ran V8 through Javet in the same JVM after measuring qjs4j
at `744a1ec1`.

### Keeping the comparison fair

- **Inputs change with the loop counter.** Most benchmarks index into a small array of fixtures
  with `i & 7` or `i & 1023`, so a JIT compiler cannot hoist the operation out of the loop as
  loop-invariant.
- **Results escape.** Results feed the checksum, and allocated objects are stored in a 16-slot
  array, so optimizations cannot remove the work. Where V8 still removes an allocation, for
  example in `[x, y] = [y, x]`, that is V8 legitimately optimizing that code. The time shown is
  what the code costs in V8, not what the operation costs in general.
- **Engines run alone.** We ran one engine at a time. QuickJS ran in its own process.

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
| Loop iteration | `for (let i = 0; i < n; i++)` | 14.8 ns | 4.87 ns | 0.27 ns | 0.33× | 17.9× |
| Integer arithmetic | `(s + (i * 31 ^ i >> 3)) \| 0` | 19.6 ns | 7.52 ns | 0.29 ns | 0.38× | 25.9× |
| Floating-point arithmetic | `x = x * 0.999 + i * 0.001` | 23.4 ns | 5.20 ns | 1.46 ns | 0.22× | 3.55× |
| Math functions | `Math.floor(Math.sqrt(i))` | 34.7 ns | 5.82 ns | 0.61 ns | 0.17× | 9.50× |
| BigInt arithmetic | `b = (b * 3n + 1n) % 1000003n` | 21.7 ns | 43.1 ns | 5.28 ns | 1.99× | 8.16× |
| Number to string | `String(i)` | 56.1 ns | 72.4 ns | 11.3 ns | 1.29× | 6.43× |
| String to number | `parseInt('12345', 10)` | 58.8 ns | 86.0 ns | 4.87 ns | 1.46× | 17.7× |
| Number formatting | `x.toFixed(2)` | 84.1 ns | 96.9 ns | 43.2 ns | 1.15× | 2.24× |

### Functions

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Global variable read and write | `g = (g + i) \| 0` | 15.5 ns | 22.6 ns | 6.82 ns | 1.46× | 3.31× |
| Closure variable read and write | `c = (c + i) \| 0` | 15.6 ns | 4.92 ns | 6.88 ns | 0.31× | 0.71× |
| Function call | `add(s, i)` | 24.0 ns | 5.80 ns | 4.83 ns | 0.24× | 1.20× |
| Method call | `calc.add(i)` | 30.9 ns | 6.89 ns | 4.83 ns | 0.22× | 1.43× |
| Closure creation | `holder[k] = () => i` | 175 ns | 131 ns | 5.20 ns | 0.75× | 25.2× |
| Recursive calls, fib(20) | `fib(20) — 21,891 calls` | 370.79 µs | 211.67 µs | 46.51 µs | 0.57× | 4.55× |
| Function.prototype.call | `add.call(null, s, i)` | 35.2 ns | 6.11 ns | 7.76 ns | 0.17× | 0.79× |
| Rest parameters | `count(i, i, i)` | 109 ns | 145 ns | 0.32 ns | 1.33× | 453× |
| Spread arguments | `add(...pair)` | 309 ns | 291 ns | 8.00 ns | 0.94× | 36.3× |

### Objects

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Object literal creation | `{ x: i, y: i }` | 116 ns | 72.8 ns | 3.10 ns | 0.62× | 23.4× |
| Property read | `o.x — one shape` | 20.2 ns | 10.8 ns | 0.49 ns | 0.53× | 22.1× |
| Property read, four shapes | `o.x — four shapes` | 19.6 ns | 11.1 ns | 0.79 ns | 0.56× | 13.9× |
| Property write | `o.y = i` | 16.5 ns | 9.61 ns | 0.56 ns | 0.58× | 17.3× |
| Computed property read | `o[key]` | 32.5 ns | 62.4 ns | 5.88 ns | 1.92× | 10.6× |
| Property addition | `o = {}; o.a = i; o.b = i; o.c = i` | 170 ns | 138 ns | 3.61 ns | 0.81× | 38.2× |
| Property deletion | `delete o.a` | 138 ns | 138 ns | 83.2 ns | 1.00× | 1.66× |
| in operator | `key in o` | 32.5 ns | 17.5 ns | 6.60 ns | 0.54× | 2.65× |
| Getter | `o.value — get value()` | 33.7 ns | 14.8 ns | 6.23 ns | 0.44× | 2.38× |
| Inherited method call | `o.m() — 3 prototypes up` | 40.7 ns | 9.36 ns | 0.64 ns | 0.23× | 14.7× |
| Object destructuring | `const { x, y } = o` | 37.5 ns | 16.0 ns | 0.54 ns | 0.43× | 29.3× |
| Object spread | `{ ...o } — 4 properties` | 301 ns | 207 ns | 8.27 ns | 0.69× | 25.1× |
| Object.keys | `Object.keys(o) — 8 properties` | 486 ns | 117 ns | 5.35 ns | 0.24× | 21.9× |
| Object.fromEntries | `Object.fromEntries(entries) — 8 entries` | 732 ns | 304 ns | 276 ns | 0.42× | 1.10× |
| Proxy get trap | `proxy.x` | 54.1 ns | 18.2 ns | 12.1 ns | 0.34× | 1.50× |

### Arrays

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Array literal creation | `[i, i + 1, i + 2]` | 102 ns | 163 ns | 4.55 ns | 1.60× | 35.9× |
| Indexed read | `a[i & 1023]` | 18.5 ns | 9.34 ns | 0.36 ns | 0.50× | 26.3× |
| Indexed write | `a[i & 1023] = i` | 14.4 ns | 5.37 ns | 0.38 ns | 0.37× | 14.0× |
| push and pop | `a.push(i); a.pop()` | 50.0 ns | 5.90 ns | 4.83 ns | 0.12× | 1.22× |
| Append to a growing array | `a.push(i) — up to 1,024 elements` | 31.2 ns | 26.2 ns | 1.75 ns | 0.84× | 15.0× |
| for...of | `for (const v of a) — 1,000 elements` | 16.71 µs | 10.40 µs | 335 ns | 0.62× | 31.1× |
| forEach | `a.forEach(f) — 1,000 elements` | 23.35 µs | 23.59 µs | 6.88 µs | 1.01× | 3.43× |
| map | `a.map(f) — 1,000 elements` | 31.19 µs | 10.35 µs | 1.48 µs | 0.33× | 6.97× |
| filter | `a.filter(f) — 1,000 elements` | 28.75 µs | 26.55 µs | 1.05 µs | 0.92× | 25.2× |
| reduce | `a.reduce(f, 0) — 1,000 elements` | 20.42 µs | 18.91 µs | 293 ns | 0.93× | 64.5× |
| sort | `a.slice().sort((x, y) => x - y) — 1,000 numbers` | 179.21 µs | 125.35 µs | 60.00 µs | 0.70× | 2.09× |
| indexOf | `a.indexOf(999) — 1,000 elements` | 1.92 µs | 3.50 µs | 84.1 ns | 1.83× | 41.6× |
| Spread copy | `[...a] — 1,000 elements` | 9.60 µs | 8.17 µs | 80.9 ns | 0.85× | 101× |
| Array destructuring | `[x, y] = [y, x]` | 219 ns | 334 ns | 0.27 ns | 1.52× | 1,221× |

### Strings

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Concatenation | `s += 'ab' — up to 2 KB` | 63.0 ns | 71.8 ns | 2.21 ns | 1.14× | 32.5× |
| Template literal | `` `id-${i}-${k}` `` | 152 ns | 141 ns | 9.10 ns | 0.93× | 15.5× |
| charCodeAt | `s.charCodeAt(i & 1023)` | 29.7 ns | 6.32 ns | 1.03 ns | 0.21× | 6.13× |
| slice | `s.slice(k, k + 16)` | 77.5 ns | 156 ns | 2.57 ns | 2.01× | 60.5× |
| indexOf | `s.indexOf(needle, k) — 1,006 characters` | 858 ns | 404 ns | 272 ns | 0.47× | 1.49× |
| split and join | `line.split(',').join(';') — 8 fields` | 884 ns | 531 ns | 73.5 ns | 0.60× | 7.22× |
| toUpperCase | `s.toUpperCase() — 16 characters` | 107 ns | 132 ns | 26.0 ns | 1.23× | 5.06× |
| replace, string pattern | `s.replace('o', '0')` | 137 ns | 158 ns | 20.4 ns | 1.15× | 7.74× |
| Spread into characters | `[...s] — 16 characters` | 1.10 µs | 390 ns | 35.5 ns | 0.35× | 11.0× |

### RegExp

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| test | `/^[a-z]+\d+$/.test(id)` | 160 ns | 314 ns | 10.8 ns | 1.96× | 29.1× |
| exec with captures | `/(\d{4})-(\d{2})-(\d{2})/.exec(date)` | 367 ns | 445 ns | 36.6 ns | 1.21× | 12.1× |
| Global replace | `s.replace(/a/g, 'A') — 100 characters` | 900 ns | 476 ns | 96.0 ns | 0.53× | 4.95× |

### Classes

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Instance creation | `new Point(i, i)` | 142 ns | 201 ns | 3.57 ns | 1.42× | 56.4× |
| Subclass instance creation | `new Point3(i, i, i) — calls super()` | 227 ns | 362 ns | 3.76 ns | 1.59× | 96.1× |
| Method call | `p.sum()` | 41.6 ns | 12.5 ns | 0.57 ns | 0.30× | 22.0× |
| Private field | `++this.#count` | 37.9 ns | 6.63 ns | 0.77 ns | 0.17× | 8.65× |
| instanceof | `o instanceof Point` | 31.2 ns | 59.0 ns | 1.56 ns | 1.89× | 37.8× |

### Collections

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Map set and get | `m.set(k, i); m.get(j) — integer keys` | 63.8 ns | 18.7 ns | 6.81 ns | 0.29× | 2.74× |
| Map get, string keys | `m.get(key)` | 39.2 ns | 8.05 ns | 3.75 ns | 0.21× | 2.15× |
| Set add and has | `set.add(k); set.has(j)` | 61.8 ns | 13.8 ns | 7.40 ns | 0.22× | 1.87× |
| Map iteration | `for (const [k, v] of m) — 1,000 entries` | 214.44 µs | 278.65 µs | 5.54 µs | 1.30× | 50.3× |
| Set from an array | `new Set(a) — 1,000 elements` | 54.99 µs | 17.16 µs | 11.62 µs | 0.31× | 1.48× |
| Spread a Set | `[...set] — 1,000 values` | 14.81 µs | 9.35 µs | 924 ns | 0.63× | 10.1× |
| Map.groupBy | `Map.groupBy(a, f) — 1,000 elements` | 44.56 µs | 58.22 µs | 11.50 µs | 1.31× | 5.06× |

### Control flow

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Generator | `for (const v of gen()) — per value` | 28.7 ns | 5.85 ns | 8.41 ns | 0.20× | 0.70× |
| switch on strings | `switch (s) { case 'a': … }` | 52.5 ns | 69.8 ns | 1.08 ns | 1.33× | 64.6× |
| try/catch, no throw | `try { … } catch (e) { … }` | 16.5 ns | 26.7 ns | 0.27 ns | 1.62× | 98.2× |
| throw and catch an Error | `throw new Error('boom')` | 1.02 µs | 269 ns | 624 ns | 0.26× | 0.43× |

### JSON

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| JSON.stringify | `JSON.stringify(o) — 5 fields` | 1.39 µs | 656 ns | 75.0 ns | 0.47× | 8.75× |
| JSON.parse | `JSON.parse(s) — 73 characters` | 1.41 µs | 568 ns | 233 ns | 0.40× | 2.44× |

### Typed arrays

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Float64Array read and write | `f[k] = f[j] * 0.5 + i` | 37.4 ns | 66.9 ns | 0.56 ns | 1.79× | 120× |
| Uint8Array read and write | `u[k] = (u[j] + i) & 255` | 29.6 ns | 61.1 ns | 0.49 ns | 2.06× | 125× |

### Dates

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Date.now() | `Date.now()` | 23.8 ns | 16.3 ns | 24.0 ns | 0.69× | 0.68× |
| Date construction | `new Date(ms).getUTCDay()` | 139 ns | 124 ns | 43.6 ns | 0.89× | 2.84× |
| Date formatting | `new Date(ms).toISOString()` | 380 ns | 256 ns | 353 ns | 0.67× | 0.73× |

### Async

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| await a value | `await i` | 731 ns | 90.2 ns | 17.0 ns | 0.12× | 5.32× |
| Promise.then | `p = p.then(f) — per reaction` | 650 ns | 353 ns | 13.4 ns | 0.54× | 26.4× |

### Eval

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Indirect eval | `(0, eval)('1 + 2 * 3')` | 1.61 µs | 2.56 µs | 173 ns | 1.59× | 14.8× |

### Variation

For each operation we measured two kinds of variation.

- **Within a run** we divided the difference between the slowest and fastest samples by the median of the samples.
- **Between runs** we divided the largest round median by the smallest and subtracted one.

| Engine | Within a run, median | Between runs, median | Between runs, largest |
|---|--:|--:|---|
| QuickJS | 3.0% | 5.7% | 63.2% (Collections / Map get, string keys) |
| qjs4j | 11.4% | 8.5% | 175.7% (Numbers / Floating-point arithmetic) |
| V8 (Javet) | 3.0% | 3.3% | 57.1% (Classes / Subclass instance creation) |

The median between-run spread ranged from 3.3% to 8.5% across the engines. For qjs4j,
the widest spread was 175.7% for **Floating-point arithmetic**. Its round medians ranged from
3.95 ns to 10.89 ns, with a median of 5.20 ns across all eight rounds.
The engines ran under different system loads, and the range for qjs4j covers five more rounds.
Small differences in the tables may fall within normal run-to-run variation.

V8 varied most on **Subclass instance creation**. Its three round medians were 3.76 ns, 3.76 ns and 5.90 ns.
The table reports the median of 3.76 ns.

### JVM lifetime

In a separate comparison on 15 December, we ran qjs4j at `744a1ec1` with a fresh JVM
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

**Tight loops.** One loop iteration took 14.8 ns in QuickJS, 4.87 ns in qjs4j and 0.27 ns in V8.
The measurements include the loop around each operation.

**String switches.** The loop cycled through eight strings. Four matched a literal case and
four selected the default. Each iteration, including the array read and addition, took
52.5 ns in QuickJS, 69.8 ns in qjs4j and 1.08 ns in V8. qjs4j took 1.33× QuickJS's time.

**Indexed reads.** The loop read `a[i & 1023]` from a 1,024-element array and added each value
to a running sum. It converted the sum to a signed 32-bit integer with `| 0` on each iteration.
An iteration took 18.5 ns in QuickJS, 9.34 ns in qjs4j and 0.36 ns in V8.
qjs4j took 0.50× QuickJS's time.

**Property reads.** The loop read `objects[i & 7].x` from eight objects with the same shape.
An iteration took 20.2 ns in QuickJS, 10.8 ns in qjs4j and 0.49 ns in V8.
With four different shapes, the loop read `objects[i & 3].x` and took
19.6 ns, 11.1 ns and 0.79 ns, respectively.
qjs4j took 0.53× QuickJS's time for the single shape and 0.56× for four shapes.

**Getters.** Reading `o.value` through a getter took 33.7 ns in QuickJS, 14.8 ns in qjs4j and 6.23 ns in V8.
The getter returns `this.v` from one of four objects selected by the loop index.

**Number to string.** The loop calls `String(i)` on successive integers and adds each string's
length to a running total. An iteration took 56.1 ns in QuickJS, 72.4 ns in qjs4j and 11.3 ns in V8.
The template literal with two integer substitutions took 152 ns, 141 ns and 9.10 ns, respectively.

**Number formatting.** Each iteration called `(i * 0.37).toFixed(2)` and added the length of the
resulting string to a running total. It took 84.1 ns in QuickJS, 96.9 ns in qjs4j and 43.2 ns in V8.
qjs4j took 1.15× QuickJS's time.

**Integer arithmetic.** Each iteration combined a multiplication, a signed right shift
and a bitwise XOR with a running sum. The loop took 19.6 ns in QuickJS, 7.52 ns in qjs4j and 0.29 ns in V8
per iteration.

**Math functions.** The loop added `Math.floor(Math.sqrt(i))` to a running sum. Each iteration
took 34.7 ns in QuickJS, 5.82 ns in qjs4j and 0.61 ns in V8. qjs4j took 0.17× QuickJS's time.

**BigInt arithmetic.** The loop multiplied a BigInt by three, added one and took the remainder
modulo 1,000,003. An iteration took 21.7 ns in QuickJS, 43.1 ns in qjs4j and 5.28 ns in V8. With signed 32-bit
operands, qjs4j can keep intermediate results in primitive registers. It switches to
arbitrary-precision arithmetic when a result exceeds that range.

**Object.fromEntries.** Creating an object from eight key-value pairs took
732 ns in QuickJS, 304 ns in qjs4j and 276 ns in V8 per object.

**Object destructuring.** Binding `x` and `y` with `const { x, y } = objects[i & 7]` took
37.5 ns in QuickJS, 16.0 ns in qjs4j and 0.54 ns in V8 per object.

**Iteration.** A `for...of` loop summed consecutive integers from a generator.
Each yielded value took 28.7 ns in QuickJS, 5.85 ns in qjs4j and 8.41 ns in V8, including the loop and the addition.
Iterating over all 1,000 elements of an array took 16.71 µs, 10.40 µs and 335 ns, respectively.

**Closure variables.** Each iteration added the loop index to a captured variable and converted
the sum to a signed 32-bit integer. It took 15.6 ns in QuickJS, 4.92 ns in qjs4j and 6.88 ns in V8.
For a pure arithmetic loop, qjs4j can keep the sum in a register and write it back once per
batch. A loop that can call other code writes the value back on each iteration.

**Calls in counted loops.** qjs4j can decode the operand locations once and read the current
values on each iteration. This works for user-defined functions, constructors and native callbacks.
A getter or callback can change the next call target. If a value needs ordinary dispatch, execution
resumes at the first unexecuted instruction so earlier calls are never repeated.

For numeric expressions, qjs4j can inline a JavaScript function whose bytecode uses only supported
arithmetic. A native callback can also supply a guarded implementation for specific operand types.
The VM checks the current function and receiver at each batch boundary. It can forward a written
value only when the writer identifies the matching reader.

**Method calls.** The method `calc.add(i)` adds the loop counter to `this.total` and converts the sum
to a signed 32-bit integer. Each call took 30.9 ns in QuickJS, 6.89 ns in qjs4j and 4.83 ns in V8.
Calling a method inherited through three prototypes took 40.7 ns, 9.36 ns and 0.64 ns, respectively.

**Private fields.** Each call to `counter.increment()` reads, increments and writes `this.#count`.
The loop adds each result to a running sum and converts it to a signed 32-bit integer with `| 0`.
Once the loop is hot, qjs4j checks the method and private field at each batch boundary. It performs
up to 256 increments in order and writes the field back once per batch.
The loop took 37.9 ns in QuickJS, 6.63 ns in qjs4j and 0.77 ns in V8 per call.

**Function calls.** The interpreter reads the argument count once for an ordinary call or
method call. Separate handlers for zero through three arguments each have their own native
call site. This keeps argument loads at fixed offsets and gives C2 a separate type
profile for each argument count.

Computing `fib(20)` recursively took 370.79 µs in QuickJS, 211.67 µs in qjs4j
and 46.51 µs in V8. Each evaluation made 21,891 calls to `fib`. The loop calling
`add(s, i)` took 24.0 ns in QuickJS, 5.80 ns in qjs4j and 4.83 ns in V8 per iteration.
Calling the same function through `add.call(null, s, i)` took 35.2 ns in QuickJS, 6.11 ns in qjs4j and 7.76 ns in V8
in the main comparison.

**Exception handling.** In a `try` block, the loop added two integers and converted the sum to
a 32-bit integer. With no exception, an iteration took 16.5 ns in QuickJS, 26.7 ns in qjs4j and 0.27 ns in V8.
Creating, throwing and catching an `Error` and reading its message length took
1.02 µs, 269 ns and 624 ns, respectively.

**Allocation.** Creating a closure took 175 ns in QuickJS, 131 ns in qjs4j and 5.20 ns in V8.
Creating an object literal took 116 ns, 72.8 ns and 3.10 ns, respectively.

**Built-ins.** Parsing a 73-character JSON string took 1.41 µs in QuickJS, 568 ns in qjs4j and 233 ns in V8.
Formatting a date as an ISO string took 380 ns, 256 ns and 353 ns, respectively.

**Clock reads.** The loop assigns `Date.now()` to a local variable on every iteration.
Once the loop is hot, qjs4j checks the global binding and the built-in method once per batch
of up to 256 iterations. Each call checks for interruption and reads the system clock.
An iteration took 23.8 ns in QuickJS, 16.3 ns in qjs4j and 24.0 ns in V8.

### qjs4j compared with QuickJS

**Uint8Array read and write** had the highest qjs4j-to-QuickJS time ratio.
qjs4j took 61.1 ns per operation, or 2.06× QuickJS's time of 29.6 ns.

qjs4j recorded a lower median than QuickJS on these 56 operations.

| Operation | qjs4j ÷ QuickJS |
|---|--:|
| push and pop | 0.12× |
| await a value | 0.12× |
| Math functions | 0.17× |
| Function.prototype.call | 0.17× |
| Private field | 0.17× |
| Generator | 0.20× |
| Map get, string keys | 0.21× |
| charCodeAt | 0.21× |
| Floating-point arithmetic | 0.22× |
| Functions / Method call | 0.22× |
| Set add and has | 0.22× |
| Inherited method call | 0.23× |
| Object.keys | 0.24× |
| Function call | 0.24× |
| throw and catch an Error | 0.26× |
| Map set and get | 0.29× |
| Classes / Method call | 0.30× |
| Set from an array | 0.31× |
| Closure variable read and write | 0.31× |
| Loop iteration | 0.33× |
| map | 0.33× |
| Proxy get trap | 0.34× |
| Spread into characters | 0.35× |
| Indexed write | 0.37× |
| Integer arithmetic | 0.38× |
| JSON.parse | 0.40× |
| Object.fromEntries | 0.42× |
| Object destructuring | 0.43× |
| Getter | 0.44× |
| Strings / indexOf | 0.47× |
| JSON.stringify | 0.47× |
| Indexed read | 0.50× |
| Global replace | 0.53× |
| Property read | 0.53× |
| in operator | 0.54× |
| Promise.then | 0.54× |
| Property read, four shapes | 0.56× |
| Recursive calls, fib(20) | 0.57× |
| Property write | 0.58× |
| split and join | 0.60× |
| for...of | 0.62× |
| Object literal creation | 0.62× |
| Spread a Set | 0.63× |
| Date formatting | 0.67× |
| Date.now() | 0.69× |
| Object spread | 0.69× |
| sort | 0.70× |
| Closure creation | 0.75× |
| Property addition | 0.81× |
| Append to a growing array | 0.84× |
| Spread copy | 0.85× |
| Date construction | 0.89× |
| filter | 0.92× |
| reduce | 0.93× |
| Template literal | 0.93× |
| Spread arguments | 0.94× |

### qjs4j and QuickJS compared with V8

qjs4j recorded lower medians than V8 for generator iteration, reading and writing a closure variable, `Function.prototype.call`, `Date.now()`, date formatting and throwing and catching an error.
QuickJS recorded a lower median than V8 for `Date.now()`.
The table shows the six lowest qjs4j-to-V8 time ratios.

| Operation | qjs4j ÷ V8 |
|---|--:|
| throw and catch an Error | 0.43× |
| Date.now() | 0.68× |
| Generator | 0.70× |
| Closure variable read and write | 0.71× |
| Date formatting | 0.73× |
| Function.prototype.call | 0.79× |

## Reproducing

To run the standard benchmark, use the revisions and JDK listed in the
[test environment](#test-environment). Build the QuickJS executable in a sibling checkout.
Start a separate benchmark process for each round. The standard task uses the script timer
for all engines. The qjs4j measurements above used the separate Java driver described in
[Procedure](#procedure), so the commands below differ in timing and sampling for qjs4j.

```bash
make -C ../quickjs qjs
for round in 1 2 3; do
    ./gradlew commonOperationsBenchmark --args="--runs=1 --output=build/reports/performance/round-${round}.md"
done
for round in 4 5 6 7 8; do
    ./gradlew commonOperationsBenchmark --args="--engines=qjs4j --runs=1 --output=build/reports/performance/round-${round}.md"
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
  None of those is measured here, except `eval` compiling a small expression.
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

The before-and-after measurements come from the original runs on the named commits.
A ratio below 1 means the later build took less time.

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
