# Performance

We measured 84 JavaScript operations in QuickJS, qjs4j and V8 through Javet on 6 December 2026.
All three engines ran the same benchmark script. The [test environment](#test-environment) lists
the engine versions, and [Reproducing](#reproducing) gives the command for the comparison.

## Summary

| Comparison | Geometric mean of time ratios | Range | Left side faster in |
|---|--:|--:|--:|
| qjs4j ÷ QuickJS | **2.13×** | 0.15× – 6.35× | 17 of 84 |
| qjs4j ÷ V8 | **33.7×** | 0.86× – 1,556× | 1 of 84 |
| QuickJS ÷ V8 | **15.8×** | 0.99× – 801× | 1 of 84 |

Each ratio divides the first engine's time by the second engine's time for the same operation.
The geometric mean gives all 84 operations equal weight. For example, qjs4j took
0.42× QuickJS's time to parse JSON and 2.95× its time for a loop iteration.

## Test environment

| Item | Value |
|---|---|
| Date | 2026-12-06 |
| Machine | MacBook Pro (Mac16,5), Apple M4 Max, 16 cores (12 performance, 4 efficiency), 64 GB memory |
| Operating system | macOS 27.2.1 (build 26B131), arm64 |
| Power | AC power, Low Power Mode off |
| System load | Shared desktop. The 1-minute load average sampled every 30 seconds ranged from 5.4 to 33.2 during the three-engine run. |

| Engine | Version | Configuration |
|---|---|---|
| qjs4j | 0.2.0, working tree based on `975280f9` | Default `JSRuntime` and `JSContext`. Amazon Corretto 17.0.16 (OpenJDK 64-Bit Server VM 17.0.16+8-LTS), `-Xmx2g -Xss8m`, default G1 garbage collector and tiered JIT compilation. |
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

The whole procedure ran **three times**, in the same interleaved order (QuickJS, qjs4j, V8) to spread
changes in host load across the engines. Each run started a new QuickJS process, a new qjs4j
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
| Loop iteration | `for (let i = 0; i < n; i++)` | 14.5 ns | 42.9 ns | 0.27 ns | 2.95× | 157× |
| Integer arithmetic | `(s + (i * 31 ^ i >> 3)) \| 0` | 19.3 ns | 85.8 ns | 0.29 ns | 4.44× | 296× |
| Floating-point arithmetic | `x = x * 0.999 + i * 0.001` | 23.1 ns | 63.7 ns | 1.47 ns | 2.75× | 43.3× |
| Math functions | `Math.floor(Math.sqrt(i))` | 35.2 ns | 130 ns | 0.61 ns | 3.69× | 212× |
| BigInt arithmetic | `b = (b * 3n + 1n) % 1000003n` | 21.3 ns | 100 ns | 5.34 ns | 4.71× | 18.7× |
| Number to string | `String(i)` | 56.1 ns | 221 ns | 11.2 ns | 3.93× | 19.7× |
| String to number | `parseInt('12345', 10)` | 58.2 ns | 120 ns | 4.80 ns | 2.06× | 25.0× |
| Number formatting | `x.toFixed(2)` | 81.7 ns | 288 ns | 43.9 ns | 3.53× | 6.56× |

### Functions

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Global variable read and write | `g = (g + i) \| 0` | 15.3 ns | 81.6 ns | 6.75 ns | 5.33× | 12.1× |
| Closure variable read and write | `c = (c + i) \| 0` | 15.3 ns | 46.6 ns | 6.82 ns | 3.05× | 6.84× |
| Function call | `add(s, i)` | 23.8 ns | 116 ns | 4.85 ns | 4.89× | 24.0× |
| Method call | `calc.add(i)` | 30.6 ns | 157 ns | 4.83 ns | 5.15× | 32.6× |
| Closure creation | `holder[k] = () => i` | 171 ns | 133 ns | 5.18 ns | 0.78× | 25.7× |
| Recursive calls, fib(20) | `fib(20) — 21,891 calls` | 366.30 µs | 2.33 ms | 43.31 µs | 6.35× | 53.7× |
| Function.prototype.call | `add.call(null, s, i)` | 34.3 ns | 142 ns | 7.76 ns | 4.13× | 18.3× |
| Rest parameters | `count(i, i, i)` | 108 ns | 250 ns | 0.31 ns | 2.31× | 802× |
| Spread arguments | `add(...pair)` | 309 ns | 375 ns | 7.90 ns | 1.21× | 47.4× |

### Objects

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Object literal creation | `{ x: i, y: i }` | 115 ns | 84.9 ns | 3.09 ns | 0.74× | 27.5× |
| Property read | `o.x — one shape` | 19.6 ns | 76.7 ns | 0.46 ns | 3.91× | 167× |
| Property read, four shapes | `o.x — four shapes` | 19.6 ns | 81.1 ns | 0.75 ns | 4.14× | 109× |
| Property write | `o.y = i` | 16.5 ns | 60.0 ns | 0.55 ns | 3.63× | 108× |
| Computed property read | `o[key]` | 31.9 ns | 105 ns | 5.82 ns | 3.29× | 18.0× |
| Property addition | `o = {}; o.a = i; o.b = i; o.c = i` | 170 ns | 145 ns | 3.56 ns | 0.85× | 40.7× |
| Property deletion | `delete o.a` | 133 ns | 147 ns | 82.5 ns | 1.11× | 1.78× |
| in operator | `key in o` | 32.2 ns | 96.9 ns | 6.62 ns | 3.01× | 14.6× |
| Getter | `o.value — get value()` | 33.2 ns | 141 ns | 6.19 ns | 4.24× | 22.7× |
| Inherited method call | `o.m() — 3 prototypes up` | 33.1 ns | 153 ns | 0.62 ns | 4.62× | 245× |
| Object destructuring | `const { x, y } = o` | 35.5 ns | 167 ns | 0.55 ns | 4.71× | 306× |
| Object spread | `{ ...o } — 4 properties` | 297 ns | 223 ns | 8.40 ns | 0.75× | 26.5× |
| Object.keys | `Object.keys(o) — 8 properties` | 485 ns | 161 ns | 5.38 ns | 0.33× | 29.9× |
| Object.fromEntries | `Object.fromEntries(entries) — 8 entries` | 728 ns | 500 ns | 279 ns | 0.69× | 1.79× |
| Proxy get trap | `proxy.x` | 52.5 ns | 180 ns | 12.0 ns | 3.43× | 15.0× |

### Arrays

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Array literal creation | `[i, i + 1, i + 2]` | 102 ns | 202 ns | 4.55 ns | 1.98× | 44.4× |
| Indexed read | `a[i & 1023]` | 18.7 ns | 68.6 ns | 0.35 ns | 3.66× | 196× |
| Indexed write | `a[i & 1023] = i` | 14.1 ns | 45.3 ns | 0.36 ns | 3.20× | 125× |
| push and pop | `a.push(i); a.pop()` | 48.5 ns | 142 ns | 4.84 ns | 2.93× | 29.3× |
| Append to a growing array | `a.push(i) — up to 1,024 elements` | 30.6 ns | 122 ns | 1.73 ns | 3.99× | 70.6× |
| for...of | `for (const v of a) — 1,000 elements` | 16.54 µs | 85.91 µs | 338 ns | 5.20× | 254× |
| forEach | `a.forEach(f) — 1,000 elements` | 23.27 µs | 90.91 µs | 6.95 µs | 3.91× | 13.1× |
| map | `a.map(f) — 1,000 elements` | 30.90 µs | 94.92 µs | 1.51 µs | 3.07× | 62.7× |
| filter | `a.filter(f) — 1,000 elements` | 28.61 µs | 96.53 µs | 1.07 µs | 3.37× | 90.5× |
| reduce | `a.reduce(f, 0) — 1,000 elements` | 20.40 µs | 65.67 µs | 292 ns | 3.22× | 225× |
| sort | `a.slice().sort((x, y) => x - y) — 1,000 numbers` | 178.57 µs | 705.04 µs | 58.06 µs | 3.95× | 12.1× |
| indexOf | `a.indexOf(999) — 1,000 elements` | 2.01 µs | 3.71 µs | 85.0 ns | 1.85× | 43.7× |
| Spread copy | `[...a] — 1,000 elements` | 9.69 µs | 12.00 µs | 78.0 ns | 1.24× | 154× |
| Array destructuring | `[x, y] = [y, x]` | 217 ns | 421 ns | 0.27 ns | 1.94× | 1,556× |

### Strings

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Concatenation | `s += 'ab' — up to 2 KB` | 62.2 ns | 122 ns | 2.17 ns | 1.97× | 56.5× |
| Template literal | `` `id-${i}-${k}` `` | 152 ns | 361 ns | 8.93 ns | 2.37× | 40.4× |
| charCodeAt | `s.charCodeAt(i & 1023)` | 30.0 ns | 100.0 ns | 0.98 ns | 3.33× | 102× |
| slice | `s.slice(k, k + 16)` | 78.0 ns | 196 ns | 2.55 ns | 2.51× | 76.7× |
| indexOf | `s.indexOf(needle, k) — 1,006 characters` | 859 ns | 432 ns | 272 ns | 0.50× | 1.59× |
| split and join | `line.split(',').join(';') — 8 fields` | 875 ns | 661 ns | 73.2 ns | 0.76× | 9.03× |
| toUpperCase | `s.toUpperCase() — 16 characters` | 104 ns | 181 ns | 25.5 ns | 1.74× | 7.12× |
| replace, string pattern | `s.replace('o', '0')` | 139 ns | 233 ns | 20.0 ns | 1.68× | 11.6× |
| Spread into characters | `[...s] — 16 characters` | 1.12 µs | 468 ns | 35.3 ns | 0.42× | 13.2× |

### Regular expressions

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| test | `/^[a-z]+\d+$/.test(id)` | 158 ns | 357 ns | 10.9 ns | 2.25× | 32.8× |
| exec with captures | `/(\d{4})-(\d{2})-(\d{2})/.exec(date)` | 360 ns | 525 ns | 35.5 ns | 1.46× | 14.8× |
| Global replace | `s.replace(/a/g, 'A') — 100 characters` | 909 ns | 2.25 µs | 97.0 ns | 2.48× | 23.2× |

### Classes

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Instance creation | `new Point(i, i)` | 143 ns | 243 ns | 3.28 ns | 1.70× | 74.3× |
| Subclass instance creation | `new Point3(i, i, i) — calls super()` | 231 ns | 615 ns | 3.71 ns | 2.66× | 166× |
| Method call | `p.sum()` | 40.8 ns | 168 ns | 0.58 ns | 4.12× | 290× |
| Private field | `++this.#count` | 37.0 ns | 189 ns | 0.87 ns | 5.12× | 216× |
| instanceof | `o instanceof Point` | 31.6 ns | 105 ns | 1.53 ns | 3.33× | 68.6× |

### Collections

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Map set and get | `m.set(k, i); m.get(j) — integer keys` | 62.5 ns | 228 ns | 6.72 ns | 3.65× | 33.9× |
| Map get, string keys | `m.get(key)` | 38.7 ns | 133 ns | 3.76 ns | 3.44× | 35.5× |
| Set add and has | `set.add(k); set.has(j)` | 62.0 ns | 215 ns | 7.07 ns | 3.46× | 30.4× |
| Map iteration | `for (const [k, v] of m) — 1,000 entries` | 212.45 µs | 337.75 µs | 5.50 µs | 1.59× | 61.5× |
| Set from an array | `new Set(a) — 1,000 elements` | 54.45 µs | 18.03 µs | 9.31 µs | 0.33× | 1.94× |
| Spread a Set | `[...set] — 1,000 values` | 14.35 µs | 11.04 µs | 900 ns | 0.77× | 12.3× |
| Map.groupBy | `Map.groupBy(a, f) — 1,000 elements` | 43.74 µs | 85.91 µs | 11.48 µs | 1.96× | 7.49× |

### Control flow

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Generator | `for (const v of gen()) — per value` | 28.6 ns | 157 ns | 8.33 ns | 5.47× | 18.8× |
| switch on strings | `switch (s) { case 'a': … }` | 51.5 ns | 210 ns | 1.07 ns | 4.08× | 196× |
| try/catch, no throw | `try { … } catch (e) { … }` | 16.4 ns | 72.8 ns | 0.27 ns | 4.43× | 270× |
| throw and catch an Error | `throw new Error('boom')` | 1.01 µs | 775 ns | 581 ns | 0.77× | 1.33× |

### JSON

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| JSON.stringify | `JSON.stringify(o) — 5 fields` | 1.39 µs | 668 ns | 75.0 ns | 0.48× | 8.91× |
| JSON.parse | `JSON.parse(s) — 73 characters` | 1.45 µs | 606 ns | 227 ns | 0.42× | 2.66× |

### Typed arrays

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Float64Array read and write | `f[k] = f[j] * 0.5 + i` | 37.5 ns | 120 ns | 0.56 ns | 3.20× | 216× |
| Uint8Array read and write | `u[k] = (u[j] + i) & 255` | 28.7 ns | 110 ns | 0.48 ns | 3.83× | 229× |

### Dates

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Date.now() | `Date.now()` | 23.4 ns | 68.9 ns | 23.6 ns | 2.95× | 2.92× |
| Date construction | `new Date(ms).getUTCDay()` | 136 ns | 155 ns | 43.3 ns | 1.14× | 3.57× |
| Date formatting | `new Date(ms).toISOString()` | 367 ns | 297 ns | 346 ns | 0.81× | 0.86× |

### Async

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| await a value | `await i` | 725 ns | 108 ns | 16.4 ns | 0.15× | 6.57× |
| Promise.then | `p = p.then(f) — per reaction` | 657 ns | 366 ns | 12.6 ns | 0.56× | 29.0× |

### Eval

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Indirect eval | `(0, eval)('1 + 2 * 3')` | 1.59 µs | 2.69 µs | 170 ns | 1.69× | 15.8× |

### Variation

How far the measurements of one operation lie apart, summarized over all 84 operations:

- **Within a run:** the spread of the five samples, (max − min) ÷ median.
- **Between runs:** the largest of the three per-run medians divided by the smallest, minus 1.

| Engine | Within a run, median | Between runs, median | Between runs, largest |
|---|--:|--:|---|
| QuickJS | 2.0% | 2.1% | 48.1% (Collections / Set from an array) |
| qjs4j | 2.0% | 6.7% | 90.1% (Objects / Object.keys) |
| V8 (Javet) | 3.0% | 3.6% | 534.1% (Classes / Private field) |

The median between-run spread ranged from 2.1% to 6.7% across the engines.
For qjs4j, the largest spread was 90.1% (Objects / Object.keys).

## Analysis

**Tight loops.** One loop iteration took 14.5 ns in QuickJS, 42.9 ns in qjs4j and 0.27 ns in V8.
A property read on objects of one shape took 19.6 ns, 76.7 ns and 0.46 ns, respectively.
Each timing includes the loop around the operation.

**Allocation.** Creating a closure took 171 ns in QuickJS, 133 ns in qjs4j and 5.18 ns in V8.
Creating an object literal took 115 ns, 84.9 ns and 3.09 ns, respectively.

**Built-ins.** Parsing a 73-character JSON string took 1.45 µs in QuickJS, 606 ns in qjs4j and 227 ns in V8.
Formatting a date as an ISO string took 367 ns, 297 ns and 346 ns, respectively.

### qjs4j compared with QuickJS

qjs4j recorded a lower median than QuickJS on these 17 operations.

| Operation | qjs4j ÷ QuickJS |
|---|--:|
| await a value | 0.15× |
| Object.keys | 0.33× |
| Set from an array | 0.33× |
| Spread into characters | 0.42× |
| JSON.parse | 0.42× |
| JSON.stringify | 0.48× |
| Strings / indexOf | 0.50× |
| Promise.then | 0.56× |
| Object.fromEntries | 0.69× |
| Object literal creation | 0.74× |
| Object spread | 0.75× |
| split and join | 0.76× |
| Spread a Set | 0.77× |
| throw and catch an Error | 0.77× |
| Closure creation | 0.78× |
| Date formatting | 0.81× |
| Property addition | 0.85× |

### qjs4j and QuickJS compared with V8

qjs4j recorded a lower median than V8 on 1 of the 84 operations. QuickJS did so on 1.
The table shows the six lowest qjs4j-to-V8 time ratios.

| Operation | qjs4j ÷ V8 |
|---|--:|
| Date formatting | 0.86× |
| throw and catch an Error | 1.33× |
| Strings / indexOf | 1.59× |
| Property deletion | 1.78× |
| Object.fromEntries | 1.79× |
| Set from an array | 1.94× |

## Reproducing

To reproduce the published run, use the revisions and JDK listed in the
[test environment](#test-environment). Build the QuickJS executable in a sibling checkout so
the Gradle task can include all three engines.

```bash
make -C ../quickjs qjs
./gradlew commonOperationsBenchmark --args="--runs=3"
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

On 6 December 2026 we ran all 84 operations once per JDK on the working tree
listed in the test environment. Each
run started a fresh JVM with `-Xmx2g -Xss8m` and used the qjs4j command-line interpreter
with the same warm-up and five-sample defaults as the three-engine run.
All 84 checksums matched on all three JDKs. The ratios compare the per-operation medians
against the JDK 17 run from this series.

| JDK | qjs4j time relative to JDK 17, geometric mean | Operations faster than on JDK 17 |
|---|--:|--:|
| Corretto 17.0.16 | 1.00 | — |
| Corretto 21.0.9 | 1.03 | 30 of 84 |
| Corretto 25.0.1 | 0.99 | 44 of 84 |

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
