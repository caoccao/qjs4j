# Performance

We measured 84 JavaScript operations in QuickJS, qjs4j and V8 through Javet on 12 December 2026.
All three engines ran the same benchmark script. The [test environment](#test-environment) lists
the engine versions, and [Reproducing](#reproducing) gives the commands for both JVM configurations.

## Summary

| Comparison | Geometric mean of time ratios | Range | Left side faster in |
|---|--:|--:|--:|
| qjs4j ÷ QuickJS | **2.10×** | 0.15× – 5.75× | 17 of 84 |
| qjs4j ÷ V8 | **33.5×** | 0.81× – 1,528× | 2 of 84 |
| QuickJS ÷ V8 | **15.9×** | 1.01× – 824× | 0 of 84 |

Each ratio divides the first engine's time by the second engine's time for the same operation.
The geometric mean gives all 84 operations equal weight. For example, qjs4j took
0.46× QuickJS's time to parse JSON and 2.85× its time for a loop iteration.

## Test environment

| Item | Value |
|---|---|
| Date | 2026-12-12 |
| Machine | MacBook Pro (Mac16,5), Apple M4 Max, 16 cores (12 performance, 4 efficiency), 64 GB memory |
| Operating system | macOS 27.2.1 (build 26B131), arm64 |
| Power | AC power, Low Power Mode off |
| System load | Shared desktop. The 1-minute load average sampled every 30 seconds ranged from 5.1 to 35.1 during the measurements with a fresh JVM per round. |

| Engine | Version | Configuration |
|---|---|---|
| qjs4j | 0.3.0 development build from `87426aaf` with local changes | Default `JSRuntime` and `JSContext`. Amazon Corretto 17.0.16 (OpenJDK 64-Bit Server VM 17.0.16+8-LTS), `-Xmx2g -Xss8m`, default G1 garbage collector and tiered JIT compilation. |
| QuickJS | 2025-09-13 (git `f1139494`) | `qjs` built with the source tree's Makefile (clang, `-O2`, no LTO), run as a child process. |
| V8 | 15.8.62.52 | Javet 6.0.4, i18n build, default V8 flags: Ignition interpreter with the Sparkplug, Maglev and TurboFan compilers. Runs in the same JVM as qjs4j, never at the same time. |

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
   engine and every run. All 84 verification checksums agreed across the nine engine runs.
3. **Calibrate.** `n` grows until one run takes at least 20 ms. It is then scaled so that a run
   takes about 100 ms.
4. **Warm up.** Runs repeat for 500 ms to give V8 and HotSpot time to compile hot code, then the
   harness calibrates `n` again.
5. **Measure.** Five timed runs follow; the run reports the median time per operation.

The whole procedure ran **three times** in the same order (QuickJS, qjs4j, V8). Each round
started a fresh QuickJS process and a fresh JVM for qjs4j and V8. The tables report the
median of the three per-round medians. We also [compared the two JVM configurations](#variation)
by running all three rounds in one JVM.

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
| Loop iteration | `for (let i = 0; i < n; i++)` | 14.4 ns | 41.0 ns | 0.26 ns | 2.85× | 156× |
| Integer arithmetic | `(s + (i * 31 ^ i >> 3)) \| 0` | 18.9 ns | 80.2 ns | 0.31 ns | 4.24× | 256× |
| Floating-point arithmetic | `x = x * 0.999 + i * 0.001` | 22.7 ns | 62.4 ns | 1.34 ns | 2.75× | 46.7× |
| Math functions | `Math.floor(Math.sqrt(i))` | 34.8 ns | 127 ns | 0.58 ns | 3.66× | 219× |
| BigInt arithmetic | `b = (b * 3n + 1n) % 1000003n` | 21.0 ns | 97.0 ns | 5.10 ns | 4.61× | 19.0× |
| Number to string | `String(i)` | 55.1 ns | 212 ns | 11.0 ns | 3.85× | 19.3× |
| String to number | `parseInt('12345', 10)` | 57.8 ns | 121 ns | 4.69 ns | 2.10× | 25.8× |
| Number formatting | `x.toFixed(2)` | 80.8 ns | 285 ns | 44.5 ns | 3.52× | 6.39× |

### Functions

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Global variable read and write | `g = (g + i) \| 0` | 15.2 ns | 58.8 ns | 6.55 ns | 3.88× | 8.98× |
| Closure variable read and write | `c = (c + i) \| 0` | 15.2 ns | 45.9 ns | 6.61 ns | 3.03× | 6.94× |
| Function call | `add(s, i)` | 23.3 ns | 107 ns | 4.37 ns | 4.60× | 24.5× |
| Method call | `calc.add(i)` | 30.3 ns | 153 ns | 4.37 ns | 5.05× | 35.0× |
| Closure creation | `holder[k] = () => i` | 182 ns | 140 ns | 5.10 ns | 0.77× | 27.5× |
| Recursive calls, fib(20) | `fib(20) — 21,891 calls` | 365.94 µs | 2.10 ms | 45.00 µs | 5.75× | 46.8× |
| Function.prototype.call | `add.call(null, s, i)` | 35.2 ns | 136 ns | 7.65 ns | 3.88× | 17.8× |
| Rest parameters | `count(i, i, i)` | 110 ns | 169 ns | 0.30 ns | 1.53× | 557× |
| Spread arguments | `add(...pair)` | 306 ns | 334 ns | 7.96 ns | 1.09× | 41.9× |

### Objects

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Object literal creation | `{ x: i, y: i }` | 115 ns | 84.1 ns | 3.05 ns | 0.73× | 27.6× |
| Property read | `o.x — one shape` | 19.4 ns | 81.4 ns | 0.48 ns | 4.20× | 168× |
| Property read, four shapes | `o.x — four shapes` | 19.2 ns | 82.5 ns | 0.81 ns | 4.30× | 101× |
| Property write | `o.y = i` | 16.2 ns | 58.8 ns | 0.55 ns | 3.62× | 106× |
| Computed property read | `o[key]` | 31.8 ns | 102 ns | 5.81 ns | 3.20× | 17.5× |
| Property addition | `o = {}; o.a = i; o.b = i; o.c = i` | 166 ns | 143 ns | 3.51 ns | 0.86× | 40.7× |
| Property deletion | `delete o.a` | 135 ns | 155 ns | 81.6 ns | 1.15× | 1.90× |
| in operator | `key in o` | 32.2 ns | 103 ns | 6.75 ns | 3.20× | 15.3× |
| Getter | `o.value — get value()` | 32.8 ns | 143 ns | 5.98 ns | 4.36× | 23.9× |
| Inherited method call | `o.m() — 3 prototypes up` | 33.2 ns | 155 ns | 0.63 ns | 4.67× | 247× |
| Object destructuring | `const { x, y } = o` | 36.2 ns | 170 ns | 0.55 ns | 4.70× | 312× |
| Object spread | `{ ...o } — 4 properties` | 299 ns | 217 ns | 8.21 ns | 0.72× | 26.4× |
| Object.keys | `Object.keys(o) — 8 properties` | 500 ns | 162 ns | 5.46 ns | 0.33× | 29.8× |
| Object.fromEntries | `Object.fromEntries(entries) — 8 entries` | 721 ns | 483 ns | 272 ns | 0.67× | 1.77× |
| Proxy get trap | `proxy.x` | 54.1 ns | 161 ns | 12.0 ns | 2.98× | 13.4× |

### Arrays

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Array literal creation | `[i, i + 1, i + 2]` | 102 ns | 196 ns | 4.50 ns | 1.92× | 43.6× |
| Indexed read | `a[i & 1023]` | 18.1 ns | 73.2 ns | 0.34 ns | 4.04× | 213× |
| Indexed write | `a[i & 1023] = i` | 14.1 ns | 48.3 ns | 0.38 ns | 3.41× | 127× |
| push and pop | `a.push(i); a.pop()` | 48.0 ns | 145 ns | 4.46 ns | 3.03× | 32.7× |
| Append to a growing array | `a.push(i) — up to 1,024 elements` | 30.0 ns | 122 ns | 1.70 ns | 4.07× | 72.0× |
| for...of | `for (const v of a) — 1,000 elements` | 16.49 µs | 75.99 µs | 334 ns | 4.61× | 228× |
| forEach | `a.forEach(f) — 1,000 elements` | 23.27 µs | 85.02 µs | 6.56 µs | 3.65× | 13.0× |
| map | `a.map(f) — 1,000 elements` | 30.62 µs | 90.00 µs | 1.48 µs | 2.94× | 60.6× |
| filter | `a.filter(f) — 1,000 elements` | 28.46 µs | 88.24 µs | 1.02 µs | 3.10× | 86.5× |
| reduce | `a.reduce(f, 0) — 1,000 elements` | 20.00 µs | 59.39 µs | 294 ns | 2.97× | 202× |
| sort | `a.slice().sort((x, y) => x - y) — 1,000 numbers` | 175.35 µs | 662.25 µs | 58.17 µs | 3.78× | 11.4× |
| indexOf | `a.indexOf(999) — 1,000 elements` | 1.80 µs | 3.68 µs | 82.5 ns | 2.05× | 44.6× |
| Spread copy | `[...a] — 1,000 elements` | 9.60 µs | 10.67 µs | 75.8 ns | 1.11× | 141× |
| Array destructuring | `[x, y] = [y, x]` | 218 ns | 404 ns | 0.26 ns | 1.86× | 1,528× |

### Strings

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Concatenation | `s += 'ab' — up to 2 KB` | 61.2 ns | 116 ns | 2.18 ns | 1.90× | 53.3× |
| Template literal | `` `id-${i}-${k}` `` | 150 ns | 366 ns | 9.01 ns | 2.44× | 40.6× |
| charCodeAt | `s.charCodeAt(i & 1023)` | 29.0 ns | 102 ns | 0.95 ns | 3.51× | 107× |
| slice | `s.slice(k, k + 16)` | 76.5 ns | 208 ns | 2.47 ns | 2.72× | 84.2× |
| indexOf | `s.indexOf(needle, k) — 1,006 characters` | 806 ns | 420 ns | 264 ns | 0.52× | 1.59× |
| split and join | `line.split(',').join(';') — 8 fields` | 875 ns | 581 ns | 71.8 ns | 0.66× | 8.09× |
| toUpperCase | `s.toUpperCase() — 16 characters` | 104 ns | 178 ns | 25.4 ns | 1.72× | 7.02× |
| replace, string pattern | `s.replace('o', '0')` | 136 ns | 229 ns | 20.0 ns | 1.68× | 11.5× |
| Spread into characters | `[...s] — 16 characters` | 1.11 µs | 450 ns | 35.0 ns | 0.40× | 12.8× |

### RegExp

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| test | `/^[a-z]+\d+$/.test(id)` | 159 ns | 371 ns | 10.9 ns | 2.33× | 34.1× |
| exec with captures | `/(\d{4})-(\d{2})-(\d{2})/.exec(date)` | 358 ns | 520 ns | 35.4 ns | 1.45× | 14.7× |
| Global replace | `s.replace(/a/g, 'A') — 100 characters` | 897 ns | 2.25 µs | 95.0 ns | 2.51× | 23.7× |

### Classes

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Instance creation | `new Point(i, i)` | 140 ns | 255 ns | 3.42 ns | 1.82× | 74.5× |
| Subclass instance creation | `new Point3(i, i, i) — calls super()` | 223 ns | 616 ns | 3.67 ns | 2.76× | 168× |
| Method call | `p.sum()` | 39.6 ns | 169 ns | 0.56 ns | 4.27× | 300× |
| Private field | `++this.#count` | 36.8 ns | 191 ns | 0.76 ns | 5.20× | 250× |
| instanceof | `o instanceof Point` | 30.9 ns | 116 ns | 1.51 ns | 3.76× | 76.7× |

### Collections

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Map set and get | `m.set(k, i); m.get(j) — integer keys` | 61.3 ns | 235 ns | 6.86 ns | 3.84× | 34.3× |
| Map get, string keys | `m.get(key)` | 38.4 ns | 138 ns | 3.64 ns | 3.59× | 37.8× |
| Set add and has | `set.add(k); set.has(j)` | 60.6 ns | 221 ns | 6.93 ns | 3.64× | 31.9× |
| Map iteration | `for (const [k, v] of m) — 1,000 entries` | 212.18 µs | 334.44 µs | 5.37 µs | 1.58× | 62.3× |
| Set from an array | `new Set(a) — 1,000 elements` | 54.67 µs | 20.61 µs | 9.03 µs | 0.38× | 2.28× |
| Spread a Set | `[...set] — 1,000 values` | 14.25 µs | 11.11 µs | 931 ns | 0.78× | 11.9× |
| Map.groupBy | `Map.groupBy(a, f) — 1,000 elements` | 43.74 µs | 78.29 µs | 11.50 µs | 1.79× | 6.81× |

### Control flow

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Generator | `for (const v of gen()) — per value` | 28.7 ns | 155 ns | 8.25 ns | 5.38× | 18.7× |
| switch on strings | `switch (s) { case 'a': … }` | 51.5 ns | 210 ns | 1.02 ns | 4.09× | 206× |
| try/catch, no throw | `try { … } catch (e) { … }` | 16.5 ns | 80.0 ns | 0.26 ns | 4.84× | 302× |
| throw and catch an Error | `throw new Error('boom')` | 1.01 µs | 502 ns | 619 ns | 0.50× | 0.81× |

### JSON

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| JSON.stringify | `JSON.stringify(o) — 5 fields` | 1.37 µs | 670 ns | 77.3 ns | 0.49× | 8.68× |
| JSON.parse | `JSON.parse(s) — 73 characters` | 1.41 µs | 657 ns | 222 ns | 0.46× | 2.96× |

### Typed arrays

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Float64Array read and write | `f[k] = f[j] * 0.5 + i` | 37.0 ns | 124 ns | 0.55 ns | 3.35× | 225× |
| Uint8Array read and write | `u[k] = (u[j] + i) & 255` | 29.0 ns | 119 ns | 0.47 ns | 4.09× | 251× |

### Dates

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Date.now() | `Date.now()` | 23.4 ns | 75.9 ns | 23.2 ns | 3.25× | 3.28× |
| Date construction | `new Date(ms).getUTCDay()` | 135 ns | 158 ns | 42.5 ns | 1.17× | 3.73× |
| Date formatting | `new Date(ms).toISOString()` | 368 ns | 300 ns | 337 ns | 0.82× | 0.89× |

### Async

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| await a value | `await i` | 721 ns | 106 ns | 16.5 ns | 0.15× | 6.41× |
| Promise.then | `p = p.then(f) — per reaction` | 650 ns | 368 ns | 11.8 ns | 0.57× | 31.2× |

### Eval

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Indirect eval | `(0, eval)('1 + 2 * 3')` | 1.57 µs | 2.82 µs | 166 ns | 1.80× | 17.0× |

### Variation

How far the measurements of one operation lie apart, summarized over all 84 operations:

- **Within a run:** the spread of the five samples, (max − min) ÷ median.
- **Between runs:** the largest of the three per-run medians divided by the smallest, minus 1.

| Engine | Within a run, median | Between runs, median | Between runs, largest |
|---|--:|--:|---|
| QuickJS | 2.0% | 3.0% | 35.0% (Arrays / Spread copy) |
| qjs4j | 2.0% | 8.4% | 48.8% (RegExp / exec with captures) |
| V8 (Javet) | 3.1% | 2.2% | 557.2% (Classes / Private field) |

The median between-run spread ranged from 2.2% to 8.4% across the engines. Individual
operations varied more. V8's slowest private field measurement took over six times as long
as its fastest. Small timing differences can fall within the variation across runs.

We also ran the same comparison with one JVM for all three rounds. Each ratio below is
the geometric mean across all 84 operations. The last column shows qjs4j's median spread
between rounds.

| JVM lifetime | qjs4j ÷ QuickJS | qjs4j ÷ V8 | QuickJS ÷ V8 | qjs4j spread |
|---|--:|--:|--:|--:|
| One round | 2.10× | 33.5× | 15.9× | 8.4% |
| Three rounds | 2.43× | 39.0× | 16.0× | 17.8% |

Each round creates a new JavaScript runtime. When the JVM stays open, HotSpot can reuse
compiled code and execution profiles from earlier rounds. The main tables use separate JVMs
so each round starts with its own compilation profile.

## Analysis

**Tight loops.** One loop iteration took 14.4 ns in QuickJS, 41.0 ns in qjs4j and 0.26 ns in V8.
A property read on objects of one shape took 19.4 ns, 81.4 ns and 0.48 ns, respectively.
Each timing includes the loop around the operation.

**Iteration.** Reading one value from a generator in a `for...of` loop took
28.7 ns in QuickJS, 155 ns in qjs4j and 8.25 ns in V8. Iterating over an array of 1,000 elements
took 16.49 µs in QuickJS, 75.99 µs in qjs4j and 334 ns in V8 for the whole array.

**Allocation.** Creating a closure took 182 ns in QuickJS, 140 ns in qjs4j and 5.10 ns in V8.
Creating an object literal took 115 ns, 84.1 ns and 3.05 ns, respectively.

**Built-ins.** Parsing a 73-character JSON string took 1.41 µs in QuickJS, 657 ns in qjs4j and 222 ns in V8.
Formatting a date as an ISO string took 368 ns, 300 ns and 337 ns, respectively.

### qjs4j compared with QuickJS

qjs4j recorded a lower median than QuickJS on these 17 operations.

| Operation | qjs4j ÷ QuickJS |
|---|--:|
| await a value | 0.15× |
| Object.keys | 0.33× |
| Set from an array | 0.38× |
| Spread into characters | 0.40× |
| JSON.parse | 0.46× |
| JSON.stringify | 0.49× |
| throw and catch an Error | 0.50× |
| Strings / indexOf | 0.52× |
| Promise.then | 0.57× |
| split and join | 0.66× |
| Object.fromEntries | 0.67× |
| Object spread | 0.72× |
| Object literal creation | 0.73× |
| Closure creation | 0.77× |
| Spread a Set | 0.78× |
| Date formatting | 0.82× |
| Property addition | 0.86× |

### qjs4j and QuickJS compared with V8

qjs4j recorded a lower median than V8 on two operations, throwing and catching an error
and formatting a date. V8 recorded a lower median than QuickJS on all 84 operations.
The table shows the six lowest qjs4j-to-V8 time ratios.

| Operation | qjs4j ÷ V8 |
|---|--:|
| throw and catch an Error | 0.81× |
| Date formatting | 0.89× |
| Strings / indexOf | 1.59× |
| Object.fromEntries | 1.77× |
| Property deletion | 1.90× |
| Set from an array | 2.28× |

## Reproducing

To repeat the main comparison, use the revisions and JDK listed in the
[test environment](#test-environment). Build the QuickJS executable in a sibling checkout.
Start a separate benchmark process for each round.

```bash
make -C ../quickjs qjs
for round in 1 2 3; do
    ./gradlew commonOperationsBenchmark --args="--runs=1 --output=build/reports/performance/round-${round}.md"
done
```

For each operation and engine, take the median of the three times before dividing the engine
times. We used the runner's unrounded results, so computing ratios from the displayed times
can give slightly different values.

To repeat the comparison that keeps the same JVM for all three rounds, run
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

The JDK comparison uses the same revision as the three-engine results. The before-and-after
measurements come from the original runs on the named commits. A ratio below 1 means the
later build took less time.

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

On 12 December 2026 we ran all 84 operations once per JDK on the same build.
Each run started a fresh JVM with `-Xmx2g -Xss8m` and used the qjs4j command-line interpreter
with the same warm-up and five-sample defaults as the three-engine run.
All 84 checksums matched on all three JDKs. The ratios compare the per-operation medians
against the JDK 17 run from this series.

| JDK | qjs4j time relative to JDK 17, geometric mean | Operations faster than on JDK 17 |
|---|--:|--:|
| Corretto 17.0.16 | 1.00 | — |
| Corretto 21.0.9 | 1.04 | 18 of 84 |
| Corretto 25.0.1 | 0.98 | 53 of 84 |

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
