# Performance

We measured 84 JavaScript operations in QuickJS, qjs4j and V8 through Javet on 12 December 2026.
All three engines ran the same benchmark script. The [test environment](#test-environment) lists
the engine versions, and [Reproducing](#reproducing) gives the commands for both JVM configurations.

## Summary

| Comparison | Geometric mean of time ratios | Range | Left side faster in |
|---|--:|--:|--:|
| qjs4j ÷ QuickJS | **2.01×** | 0.18× – 5.08× | 17 of 84 |
| qjs4j ÷ V8 | **31.7×** | 0.80× – 1,450× | 2 of 84 |
| QuickJS ÷ V8 | **15.8×** | 0.95× – 835× | 1 of 84 |

Each ratio divides the first engine's time by the second engine's time for the same operation.
The geometric mean gives all 84 operations equal weight. For example, qjs4j took
0.48× QuickJS's time to parse JSON and 2.75× its time for a loop iteration.

## Test environment

| Item | Value |
|---|---|
| Date | 2026-12-12 |
| Machine | MacBook Pro (Mac16,5), Apple M4 Max, 16 cores (12 performance, 4 efficiency), 64 GB memory |
| Operating system | macOS 27.2.1 (build 26B131), arm64 |
| Power | AC power, Low Power Mode off |
| System load | Shared desktop. The 1-minute load average sampled every 30 seconds ranged from 4.6 to 43.0 during the measurements with a fresh JVM per round. |

| Engine | Version | Configuration |
|---|---|---|
| qjs4j | 0.3.0 development build from `dea0f054` with local changes | Default `JSRuntime` and `JSContext`. Amazon Corretto 17.0.16 (OpenJDK 64-Bit Server VM 17.0.16+8-LTS), `-Xmx2g -Xss8m`, default G1 garbage collector and tiered JIT compilation. |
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
| Loop iteration | `for (let i = 0; i < n; i++)` | 14.5 ns | 40.0 ns | 0.27 ns | 2.75× | 150× |
| Integer arithmetic | `(s + (i * 31 ^ i >> 3)) \| 0` | 19.3 ns | 72.1 ns | 0.30 ns | 3.73× | 238× |
| Floating-point arithmetic | `x = x * 0.999 + i * 0.001` | 23.2 ns | 53.4 ns | 1.48 ns | 2.30× | 36.0× |
| Math functions | `Math.floor(Math.sqrt(i))` | 34.7 ns | 116 ns | 0.61 ns | 3.34× | 189× |
| BigInt arithmetic | `b = (b * 3n + 1n) % 1000003n` | 21.5 ns | 88.4 ns | 5.28 ns | 4.12× | 16.7× |
| Number to string | `String(i)` | 56.1 ns | 208 ns | 11.2 ns | 3.71× | 18.7× |
| String to number | `parseInt('12345', 10)` | 58.8 ns | 118 ns | 4.87 ns | 2.00× | 24.1× |
| Number formatting | `x.toFixed(2)` | 82.4 ns | 283 ns | 44.3 ns | 3.44× | 6.39× |

### Functions

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Global variable read and write | `g = (g + i) \| 0` | 15.2 ns | 55.5 ns | 7.62 ns | 3.66× | 7.29× |
| Closure variable read and write | `c = (c + i) \| 0` | 15.3 ns | 42.9 ns | 6.82 ns | 2.79× | 6.29× |
| Function call | `add(s, i)` | 23.3 ns | 95.9 ns | 4.83 ns | 4.11× | 19.9× |
| Method call | `calc.add(i)` | 30.6 ns | 148 ns | 4.83 ns | 4.84× | 30.7× |
| Closure creation | `holder[k] = () => i` | 169 ns | 143 ns | 5.20 ns | 0.85× | 27.5× |
| Recursive calls, fib(20) | `fib(20) — 21,891 calls` | 363.64 µs | 1.60 ms | 45.02 µs | 4.41× | 35.6× |
| Function.prototype.call | `add.call(null, s, i)` | 33.7 ns | 126 ns | 7.75 ns | 3.74× | 16.3× |
| Rest parameters | `count(i, i, i)` | 109 ns | 162 ns | 0.31 ns | 1.49× | 516× |
| Spread arguments | `add(...pair)` | 303 ns | 334 ns | 7.95 ns | 1.10× | 42.0× |

### Objects

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Object literal creation | `{ x: i, y: i }` | 115 ns | 81.7 ns | 3.03 ns | 0.71× | 26.9× |
| Property read | `o.x — one shape` | 19.6 ns | 76.0 ns | 0.47 ns | 3.88× | 163× |
| Property read, four shapes | `o.x — four shapes` | 19.5 ns | 74.0 ns | 0.76 ns | 3.79× | 97.4× |
| Property write | `o.y = i` | 16.2 ns | 56.4 ns | 0.54 ns | 3.47× | 105× |
| Computed property read | `o[key]` | 31.9 ns | 102 ns | 5.81 ns | 3.20× | 17.6× |
| Property addition | `o = {}; o.a = i; o.b = i; o.c = i` | 167 ns | 142 ns | 3.64 ns | 0.85× | 38.9× |
| Property deletion | `delete o.a` | 134 ns | 146 ns | 80.8 ns | 1.09× | 1.80× |
| in operator | `key in o` | 31.9 ns | 91.7 ns | 6.68 ns | 2.88× | 13.7× |
| Getter | `o.value — get value()` | 33.2 ns | 133 ns | 6.12 ns | 4.00× | 21.7× |
| Inherited method call | `o.m() — 3 prototypes up` | 33.0 ns | 146 ns | 0.62 ns | 4.40× | 235× |
| Object destructuring | `const { x, y } = o` | 35.3 ns | 163 ns | 0.54 ns | 4.63× | 300× |
| Object spread | `{ ...o } — 4 properties` | 303 ns | 214 ns | 8.32 ns | 0.71× | 25.7× |
| Object.keys | `Object.keys(o) — 8 properties` | 488 ns | 153 ns | 5.28 ns | 0.31× | 29.0× |
| Object.fromEntries | `Object.fromEntries(entries) — 8 entries` | 714 ns | 539 ns | 276 ns | 0.75× | 1.95× |
| Proxy get trap | `proxy.x` | 52.5 ns | 148 ns | 12.0 ns | 2.83× | 12.4× |

### Arrays

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Array literal creation | `[i, i + 1, i + 2]` | 101 ns | 192 ns | 4.55 ns | 1.90× | 42.1× |
| Indexed read | `a[i & 1023]` | 17.5 ns | 70.3 ns | 0.34 ns | 4.02× | 204× |
| Indexed write | `a[i & 1023] = i` | 14.1 ns | 45.9 ns | 0.37 ns | 3.26× | 125× |
| push and pop | `a.push(i); a.pop()` | 48.0 ns | 137 ns | 4.85 ns | 2.86× | 28.3× |
| Append to a growing array | `a.push(i) — up to 1,024 elements` | 30.3 ns | 95.4 ns | 1.70 ns | 3.15× | 56.1× |
| for...of | `for (const v of a) — 1,000 elements` | 16.25 µs | 82.52 µs | 336 ns | 5.08× | 246× |
| forEach | `a.forEach(f) — 1,000 elements` | 23.03 µs | 83.33 µs | 6.89 µs | 3.62× | 12.1× |
| map | `a.map(f) — 1,000 elements` | 30.58 µs | 85.91 µs | 1.49 µs | 2.81× | 57.9× |
| filter | `a.filter(f) — 1,000 elements` | 28.33 µs | 84.96 µs | 1.03 µs | 3.00× | 82.4× |
| reduce | `a.reduce(f, 0) — 1,000 elements` | 20.00 µs | 56.35 µs | 289 ns | 2.82× | 195× |
| sort | `a.slice().sort((x, y) => x - y) — 1,000 numbers` | 175.13 µs | 615.85 µs | 57.50 µs | 3.52× | 10.7× |
| indexOf | `a.indexOf(999) — 1,000 elements` | 1.89 µs | 3.84 µs | 85.0 ns | 2.03× | 45.1× |
| Spread copy | `[...a] — 1,000 elements` | 9.39 µs | 11.47 µs | 76.7 ns | 1.22× | 149× |
| Array destructuring | `[x, y] = [y, x]` | 223 ns | 387 ns | 0.27 ns | 1.74× | 1,450× |

### Strings

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Concatenation | `s += 'ab' — up to 2 KB` | 62.4 ns | 101 ns | 2.19 ns | 1.62× | 46.2× |
| Template literal | `` `id-${i}-${k}` `` | 150 ns | 341 ns | 9.08 ns | 2.27× | 37.5× |
| charCodeAt | `s.charCodeAt(i & 1023)` | 29.7 ns | 88.4 ns | 0.99 ns | 2.98× | 89.5× |
| slice | `s.slice(k, k + 16)` | 76.7 ns | 191 ns | 2.50 ns | 2.49× | 76.5× |
| indexOf | `s.indexOf(needle, k) — 1,006 characters` | 850 ns | 412 ns | 275 ns | 0.49× | 1.50× |
| split and join | `line.split(',').join(';') — 8 fields` | 900 ns | 572 ns | 72.7 ns | 0.64× | 7.86× |
| toUpperCase | `s.toUpperCase() — 16 characters` | 104 ns | 163 ns | 25.7 ns | 1.57× | 6.35× |
| replace, string pattern | `s.replace('o', '0')` | 139 ns | 196 ns | 20.0 ns | 1.41× | 9.80× |
| Spread into characters | `[...s] — 16 characters` | 1.10 µs | 450 ns | 35.7 ns | 0.41× | 12.6× |

### RegExp

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| test | `/^[a-z]+\d+$/.test(id)` | 159 ns | 344 ns | 10.7 ns | 2.16× | 32.3× |
| exec with captures | `/(\d{4})-(\d{2})-(\d{2})/.exec(date)` | 361 ns | 505 ns | 36.0 ns | 1.40× | 14.0× |
| Global replace | `s.replace(/a/g, 'A') — 100 characters` | 916 ns | 2.25 µs | 94.4 ns | 2.46× | 23.8× |

### Classes

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Instance creation | `new Point(i, i)` | 141 ns | 248 ns | 3.26 ns | 1.76× | 75.8× |
| Subclass instance creation | `new Point3(i, i, i) — calls super()` | 223 ns | 638 ns | 3.67 ns | 2.86× | 174× |
| Method call | `p.sum()` | 40.4 ns | 170 ns | 0.56 ns | 4.21× | 306× |
| Private field | `++this.#count` | 36.6 ns | 178 ns | 0.77 ns | 4.87× | 232× |
| instanceof | `o instanceof Point` | 31.9 ns | 100 ns | 1.49 ns | 3.15× | 67.6× |

### Collections

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Map set and get | `m.set(k, i); m.get(j) — integer keys` | 62.5 ns | 217 ns | 6.86 ns | 3.47× | 31.6× |
| Map get, string keys | `m.get(key)` | 38.8 ns | 126 ns | 3.67 ns | 3.26× | 34.4× |
| Set add and has | `set.add(k); set.has(j)` | 61.8 ns | 200 ns | 7.18 ns | 3.24× | 27.9× |
| Map iteration | `for (const [k, v] of m) — 1,000 entries` | 218.82 µs | 324.59 µs | 5.50 µs | 1.48× | 59.1× |
| Set from an array | `new Set(a) — 1,000 elements` | 53.91 µs | 20.40 µs | 9.21 µs | 0.38× | 2.22× |
| Spread a Set | `[...set] — 1,000 values` | 14.35 µs | 10.82 µs | 820 ns | 0.75× | 13.2× |
| Map.groupBy | `Map.groupBy(a, f) — 1,000 elements` | 43.74 µs | 78.31 µs | 11.61 µs | 1.79× | 6.74× |

### Control flow

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Generator | `for (const v of gen()) — per value` | 28.5 ns | 130 ns | 8.41 ns | 4.57× | 15.5× |
| switch on strings | `switch (s) { case 'a': … }` | 50.8 ns | 164 ns | 1.07 ns | 3.23× | 153× |
| try/catch, no throw | `try { … } catch (e) { … }` | 16.4 ns | 76.5 ns | 0.27 ns | 4.66× | 286× |
| throw and catch an Error | `throw new Error('boom')` | 992 ns | 505 ns | 630 ns | 0.51× | 0.80× |

### JSON

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| JSON.stringify | `JSON.stringify(o) — 5 fields` | 1.36 µs | 692 ns | 74.4 ns | 0.51× | 9.29× |
| JSON.parse | `JSON.parse(s) — 73 characters` | 1.41 µs | 680 ns | 231 ns | 0.48× | 2.94× |

### Typed arrays

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Float64Array read and write | `f[k] = f[j] * 0.5 + i` | 36.1 ns | 131 ns | 0.56 ns | 3.64× | 236× |
| Uint8Array read and write | `u[k] = (u[j] + i) & 255` | 28.5 ns | 120 ns | 0.49 ns | 4.21× | 247× |

### Dates

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Date.now() | `Date.now()` | 22.9 ns | 81.0 ns | 24.0 ns | 3.54× | 3.38× |
| Date construction | `new Date(ms).getUTCDay()` | 136 ns | 166 ns | 42.9 ns | 1.22× | 3.86× |
| Date formatting | `new Date(ms).toISOString()` | 366 ns | 301 ns | 347 ns | 0.82× | 0.87× |

### Async

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| await a value | `await i` | 718 ns | 126 ns | 16.7 ns | 0.18× | 7.52× |
| Promise.then | `p = p.then(f) — per reaction` | 656 ns | 384 ns | 12.1 ns | 0.58× | 31.7× |

### Eval

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Indirect eval | `(0, eval)('1 + 2 * 3')` | 1.61 µs | 2.99 µs | 171 ns | 1.86× | 17.5× |

### Variation

How far the measurements of one operation lie apart, summarized over all 84 operations:

- **Within a run:** the spread of the five samples, (max − min) ÷ median.
- **Between runs:** the largest of the three per-run medians divided by the smallest, minus 1.

| Engine | Within a run, median | Between runs, median | Between runs, largest |
|---|--:|--:|---|
| QuickJS | 2.0% | 3.0% | 60.2% (Classes / Private field) |
| qjs4j | 2.1% | 13.1% | 143.8% (RegExp / exec with captures) |
| V8 (Javet) | 3.0% | 4.4% | 590.6% (Classes / Private field) |

The median between-run spread ranged from 3.0% to 13.1% across the engines. For qjs4j,
`RegExp.exec` with captures had the largest spread at 143.8%. Small timing differences
can fall within the variation across runs.

We also ran the same comparison with one JVM for all three rounds. Each ratio below is
the geometric mean across all 84 operations. The last column shows qjs4j's median spread
between rounds.

| JVM lifetime | qjs4j ÷ QuickJS | qjs4j ÷ V8 | QuickJS ÷ V8 | qjs4j spread |
|---|--:|--:|--:|--:|
| One round | 2.01× | 31.7× | 15.8× | 13.1% |
| Three rounds | 2.09× | 33.3× | 16.0× | 4.6% |

Each round creates a new JavaScript runtime. When the JVM stays open, HotSpot can reuse
compiled code and execution profiles from earlier rounds. The main tables use separate JVMs
so each round starts with its own compilation profile.

## Analysis

**Tight loops.** One loop iteration took 14.5 ns in QuickJS, 40.0 ns in qjs4j and 0.27 ns in V8.
A property read on objects of one shape took 19.6 ns, 76.0 ns and 0.47 ns, respectively.
Each timing includes the loop around the operation.

**Iteration.** Reading one value from a generator in a `for...of` loop took
28.5 ns in QuickJS, 130 ns in qjs4j and 8.41 ns in V8. Iterating over an array of 1,000 elements
took 16.25 µs in QuickJS, 82.52 µs in qjs4j and 336 ns in V8 for the whole array.

**Function calls.** Computing `fib(20)` recursively took 363.64 µs in QuickJS, 1.60 ms in qjs4j
and 45.02 µs in V8. Each evaluation made 21,891 calls to `fib`.

**Allocation.** Creating a closure took 169 ns in QuickJS, 143 ns in qjs4j and 5.20 ns in V8.
Creating an object literal took 115 ns, 81.7 ns and 3.03 ns, respectively.

**Built-ins.** Parsing a 73-character JSON string took 1.41 µs in QuickJS, 680 ns in qjs4j and 231 ns in V8.
Formatting a date as an ISO string took 366 ns, 301 ns and 347 ns, respectively.

### qjs4j compared with QuickJS

qjs4j recorded a lower median than QuickJS on these 17 operations.

| Operation | qjs4j ÷ QuickJS |
|---|--:|
| await a value | 0.18× |
| Object.keys | 0.31× |
| Set from an array | 0.38× |
| Spread into characters | 0.41× |
| JSON.parse | 0.48× |
| Strings / indexOf | 0.49× |
| JSON.stringify | 0.51× |
| throw and catch an Error | 0.51× |
| Promise.then | 0.58× |
| split and join | 0.64× |
| Object literal creation | 0.71× |
| Object spread | 0.71× |
| Object.fromEntries | 0.75× |
| Spread a Set | 0.75× |
| Date formatting | 0.82× |
| Closure creation | 0.85× |
| Property addition | 0.85× |

### qjs4j and QuickJS compared with V8

qjs4j recorded a lower median than V8 on two operations, throwing and catching an error
and formatting a date. QuickJS recorded a lower median than V8 on `Date.now()`.
The table shows the six lowest qjs4j-to-V8 time ratios.

| Operation | qjs4j ÷ V8 |
|---|--:|
| throw and catch an Error | 0.80× |
| Date formatting | 0.87× |
| Strings / indexOf | 1.50× |
| Property deletion | 1.80× |
| Object.fromEntries | 1.95× |
| Set from an array | 2.22× |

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
| Corretto 21.0.9 | 1.09 | 12 of 84 |
| Corretto 25.0.1 | 1.01 | 39 of 84 |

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
