# Performance

We measured 84 JavaScript operations in QuickJS, qjs4j and V8 through Javet on 6 December 2026.
All three engines ran the same benchmark script. The [test environment](#test-environment) lists
the engine versions, and [Reproducing](#reproducing) gives the command for the comparison.

## Summary

| Comparison | Geometric mean of time ratios | Range | Left side faster in |
|---|--:|--:|--:|
| qjs4j ÷ QuickJS | **2.16×** | 0.16× – 6.06× | 17 of 84 |
| qjs4j ÷ V8 | **34.7×** | 0.87× – 1,555× | 2 of 84 |
| QuickJS ÷ V8 | **16.1×** | 0.97× – 842× | 1 of 84 |

Each ratio divides the first engine's time by the second engine's time for the same operation.
The geometric mean gives all 84 operations equal weight. For example, qjs4j took
0.43× QuickJS's time to parse JSON and 2.83× its time for a loop iteration.

## Test environment

| Item | Value |
|---|---|
| Date | 2026-12-06 |
| Machine | MacBook Pro (Mac16,5), Apple M4 Max, 16 cores (12 performance, 4 efficiency), 64 GB memory |
| Operating system | macOS 27.2.1 (build 26B131), arm64 |
| Power | AC power, Low Power Mode off |
| System load | Shared desktop. The 1-minute load average sampled every 30 seconds ranged from 3.7 to 22.7 during the three-engine run. |

| Engine | Version | Configuration |
|---|---|---|
| qjs4j | 0.2.0, commit `05b46357` | Default `JSRuntime` and `JSContext`. Amazon Corretto 17.0.16 (OpenJDK 64-Bit Server VM 17.0.16+8-LTS), `-Xmx2g -Xss8m`, default G1 garbage collector and tiered JIT compilation. |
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
| Loop iteration | `for (let i = 0; i < n; i++)` | 14.4 ns | 40.8 ns | 0.26 ns | 2.83× | 158× |
| Integer arithmetic | `(s + (i * 31 ^ i >> 3)) \| 0` | 18.9 ns | 90.6 ns | 0.30 ns | 4.79× | 298× |
| Floating-point arithmetic | `x = x * 0.999 + i * 0.001` | 22.7 ns | 59.2 ns | 1.31 ns | 2.61× | 45.1× |
| Math functions | `Math.floor(Math.sqrt(i))` | 34.1 ns | 115 ns | 0.57 ns | 3.37× | 201× |
| BigInt arithmetic | `b = (b * 3n + 1n) % 1000003n` | 20.8 ns | 104 ns | 4.85 ns | 4.99× | 21.4× |
| Number to string | `String(i)` | 55.8 ns | 218 ns | 11.0 ns | 3.91× | 19.8× |
| String to number | `parseInt('12345', 10)` | 57.6 ns | 127 ns | 4.58 ns | 2.21× | 27.8× |
| Number formatting | `x.toFixed(2)` | 81.6 ns | 288 ns | 44.2 ns | 3.52× | 6.51× |

### Functions

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Global variable read and write | `g = (g + i) \| 0` | 15.2 ns | 71.4 ns | 6.44 ns | 4.71× | 11.1× |
| Closure variable read and write | `c = (c + i) \| 0` | 15.1 ns | 42.5 ns | 6.56 ns | 2.80× | 6.47× |
| Function call | `add(s, i)` | 23.3 ns | 121 ns | 4.37 ns | 5.19× | 27.7× |
| Method call | `calc.add(i)` | 30.3 ns | 155 ns | 4.37 ns | 5.11× | 35.4× |
| Closure creation | `holder[k] = () => i` | 167 ns | 146 ns | 5.02 ns | 0.88× | 29.2× |
| Recursive calls, fib(20) | `fib(20) — 21,891 calls` | 362.32 µs | 2.20 ms | 44.13 µs | 6.06× | 49.8× |
| Function.prototype.call | `add.call(null, s, i)` | 33.6 ns | 149 ns | 7.54 ns | 4.44× | 19.8× |
| Rest parameters | `count(i, i, i)` | 108 ns | 241 ns | 0.30 ns | 2.23× | 812× |
| Spread arguments | `add(...pair)` | 302 ns | 369 ns | 7.75 ns | 1.22× | 47.7× |

### Objects

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Object literal creation | `{ x: i, y: i }` | 115 ns | 81.6 ns | 3.08 ns | 0.71× | 26.5× |
| Property read | `o.x — one shape` | 19.4 ns | 91.9 ns | 0.45 ns | 4.74× | 202× |
| Property read, four shapes | `o.x — four shapes` | 19.1 ns | 90.9 ns | 0.75 ns | 4.75× | 121× |
| Property write | `o.y = i` | 15.9 ns | 55.9 ns | 0.52 ns | 3.51× | 107× |
| Computed property read | `o[key]` | 31.5 ns | 109 ns | 5.59 ns | 3.47× | 19.6× |
| Property addition | `o = {}; o.a = i; o.b = i; o.c = i` | 167 ns | 147 ns | 3.53 ns | 0.88× | 41.5× |
| Property deletion | `delete o.a` | 133 ns | 144 ns | 80.6 ns | 1.08× | 1.78× |
| in operator | `key in o` | 30.9 ns | 109 ns | 6.43 ns | 3.52× | 16.9× |
| Getter | `o.value — get value()` | 33.1 ns | 156 ns | 6.09 ns | 4.73× | 25.7× |
| Inherited method call | `o.m() — 3 prototypes up` | 32.5 ns | 168 ns | 0.61 ns | 5.18× | 278× |
| Object destructuring | `const { x, y } = o` | 35.1 ns | 189 ns | 0.53 ns | 5.37× | 357× |
| Object spread | `{ ...o } — 4 properties` | 296 ns | 212 ns | 8.00 ns | 0.72× | 26.6× |
| Object.keys | `Object.keys(o) — 8 properties` | 480 ns | 158 ns | 5.18 ns | 0.33× | 30.4× |
| Object.fromEntries | `Object.fromEntries(entries) — 8 entries` | 703 ns | 525 ns | 270 ns | 0.75× | 1.94× |
| Proxy get trap | `proxy.x` | 51.5 ns | 179 ns | 11.8 ns | 3.47× | 15.1× |

### Arrays

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Array literal creation | `[i, i + 1, i + 2]` | 102 ns | 188 ns | 4.42 ns | 1.84× | 42.4× |
| Indexed read | `a[i & 1023]` | 18.3 ns | 78.3 ns | 0.34 ns | 4.28× | 233× |
| Indexed write | `a[i & 1023] = i` | 14.0 ns | 46.4 ns | 0.36 ns | 3.31× | 128× |
| push and pop | `a.push(i); a.pop()` | 47.9 ns | 151 ns | 4.42 ns | 3.16× | 34.3× |
| Append to a growing array | `a.push(i) — up to 1,024 elements` | 30.3 ns | 98.9 ns | 1.69 ns | 3.27× | 58.6× |
| for...of | `for (const v of a) — 1,000 elements` | 16.32 µs | 81.67 µs | 332 ns | 5.00× | 246× |
| forEach | `a.forEach(f) — 1,000 elements` | 23.03 µs | 90.01 µs | 6.48 µs | 3.91× | 13.9× |
| map | `a.map(f) — 1,000 elements` | 30.31 µs | 94.56 µs | 1.46 µs | 3.12× | 64.6× |
| filter | `a.filter(f) — 1,000 elements` | 28.33 µs | 95.01 µs | 1.04 µs | 3.35× | 91.4× |
| reduce | `a.reduce(f, 0) — 1,000 elements` | 19.80 µs | 63.68 µs | 289 ns | 3.22× | 220× |
| sort | `a.slice().sort((x, y) => x - y) — 1,000 numbers` | 175.13 µs | 691.78 µs | 58.07 µs | 3.95× | 11.9× |
| indexOf | `a.indexOf(999) — 1,000 elements` | 1.82 µs | 3.73 µs | 82.5 ns | 2.05× | 45.3× |
| Spread copy | `[...a] — 1,000 elements` | 9.34 µs | 11.50 µs | 79.2 ns | 1.23× | 145× |
| Array destructuring | `[x, y] = [y, x]` | 217 ns | 400 ns | 0.26 ns | 1.85× | 1,555× |

### Strings

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Concatenation | `s += 'ab' — up to 2 KB` | 60.6 ns | 104 ns | 2.15 ns | 1.72× | 48.4× |
| Template literal | `` `id-${i}-${k}` `` | 147 ns | 371 ns | 8.76 ns | 2.52× | 42.4× |
| charCodeAt | `s.charCodeAt(i & 1023)` | 29.0 ns | 106 ns | 0.92 ns | 3.65× | 115× |
| slice | `s.slice(k, k + 16)` | 75.0 ns | 194 ns | 2.43 ns | 2.59× | 80.0× |
| indexOf | `s.indexOf(needle, k) — 1,006 characters` | 800 ns | 417 ns | 257 ns | 0.52× | 1.62× |
| split and join | `line.split(',').join(';') — 8 fields` | 866 ns | 594 ns | 70.5 ns | 0.69× | 8.42× |
| toUpperCase | `s.toUpperCase() — 16 characters` | 103 ns | 175 ns | 24.8 ns | 1.70× | 7.07× |
| replace, string pattern | `s.replace('o', '0')` | 136 ns | 218 ns | 19.6 ns | 1.61× | 11.1× |
| Spread into characters | `[...s] — 16 characters` | 1.10 µs | 455 ns | 34.6 ns | 0.41× | 13.1× |

### Regular expressions

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| test | `/^[a-z]+\d+$/.test(id)` | 157 ns | 366 ns | 10.6 ns | 2.34× | 34.5× |
| exec with captures | `/(\d{4})-(\d{2})-(\d{2})/.exec(date)` | 350 ns | 515 ns | 35.1 ns | 1.47× | 14.7× |
| Global replace | `s.replace(/a/g, 'A') — 100 characters` | 900 ns | 2.24 µs | 92.5 ns | 2.49× | 24.3× |

### Classes

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Instance creation | `new Point(i, i)` | 138 ns | 246 ns | 3.22 ns | 1.78× | 76.4× |
| Subclass instance creation | `new Point3(i, i, i) — calls super()` | 223 ns | 611 ns | 3.61 ns | 2.74× | 169× |
| Method call | `p.sum()` | 40.8 ns | 177 ns | 0.55 ns | 4.34× | 322× |
| Private field | `++this.#count` | 37.1 ns | 178 ns | 0.71 ns | 4.81× | 252× |
| instanceof | `o instanceof Point` | 30.6 ns | 120 ns | 1.50 ns | 3.92× | 80.2× |

### Collections

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Map set and get | `m.set(k, i); m.get(j) — integer keys` | 61.9 ns | 236 ns | 6.62 ns | 3.82× | 35.7× |
| Map get, string keys | `m.get(key)` | 38.0 ns | 141 ns | 3.70 ns | 3.71× | 38.2× |
| Set add and has | `set.add(k); set.has(j)` | 60.0 ns | 223 ns | 6.75 ns | 3.72× | 33.1× |
| Map iteration | `for (const [k, v] of m) — 1,000 entries` | 212.31 µs | 334.46 µs | 5.27 µs | 1.58× | 63.4× |
| Set from an array | `new Set(a) — 1,000 elements` | 55.00 µs | 19.98 µs | 9.00 µs | 0.36× | 2.22× |
| Spread a Set | `[...set] — 1,000 values` | 14.14 µs | 10.67 µs | 739 ns | 0.75× | 14.4× |
| Map.groupBy | `Map.groupBy(a, f) — 1,000 elements` | 43.31 µs | 84.18 µs | 11.50 µs | 1.94× | 7.32× |

### Control flow

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Generator | `for (const v of gen()) — per value` | 28.1 ns | 152 ns | 8.17 ns | 5.41× | 18.6× |
| switch on strings | `switch (s) { case 'a': … }` | 52.0 ns | 175 ns | 1.02 ns | 3.36× | 172× |
| try/catch, no throw | `try { … } catch (e) { … }` | 16.0 ns | 70.7 ns | 0.26 ns | 4.42× | 268× |
| throw and catch an Error | `throw new Error('boom')` | 999 ns | 512 ns | 551 ns | 0.51× | 0.93× |

### JSON

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| JSON.stringify | `JSON.stringify(o) — 5 fields` | 1.36 µs | 679 ns | 75.8 ns | 0.50× | 8.96× |
| JSON.parse | `JSON.parse(s) — 73 characters` | 1.41 µs | 606 ns | 224 ns | 0.43× | 2.71× |

### Typed arrays

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Float64Array read and write | `f[k] = f[j] * 0.5 + i` | 35.7 ns | 120 ns | 0.54 ns | 3.36× | 220× |
| Uint8Array read and write | `u[k] = (u[j] + i) & 255` | 28.2 ns | 113 ns | 0.47 ns | 3.99× | 238× |

### Dates

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Date.now() | `Date.now()` | 22.9 ns | 83.0 ns | 23.5 ns | 3.63× | 3.53× |
| Date construction | `new Date(ms).getUTCDay()` | 135 ns | 148 ns | 41.7 ns | 1.10× | 3.57× |
| Date formatting | `new Date(ms).toISOString()` | 364 ns | 294 ns | 339 ns | 0.81× | 0.87× |

### Async

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| await a value | `await i` | 712 ns | 111 ns | 16.7 ns | 0.16× | 6.67× |
| Promise.then | `p = p.then(f) — per reaction` | 650 ns | 388 ns | 12.5 ns | 0.60× | 31.1× |

### Eval

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Indirect eval | `(0, eval)('1 + 2 * 3')` | 1.58 µs | 2.75 µs | 165 ns | 1.74× | 16.6× |

### Variation

How far the measurements of one operation lie apart, summarized over all 84 operations:

- **Within a run:** the spread of the five samples, (max − min) ÷ median.
- **Between runs:** the largest of the three per-run medians divided by the smallest, minus 1.

| Engine | Within a run, median | Between runs, median | Between runs, largest |
|---|--:|--:|---|
| QuickJS | 2.0% | 1.9% | 13.7% (Arrays / indexOf) |
| qjs4j | 2.0% | 5.1% | 40.1% (Functions / Rest parameters) |
| V8 (Javet) | 2.0% | 2.0% | 16.8% (Arrays / Spread copy) |

The median between-run spread ranged from 1.9% to 5.1% across the engines.
For qjs4j, the largest spread was 40.1% (Functions / Rest parameters).

## Analysis

**Tight loops.** One loop iteration took 14.4 ns in QuickJS, 40.8 ns in qjs4j and 0.26 ns in V8.
A property read on objects of one shape took 19.4 ns, 91.9 ns and 0.45 ns, respectively.
Each timing includes the loop around the operation.

**Allocation.** Creating a closure took 167 ns in QuickJS, 146 ns in qjs4j and 5.02 ns in V8.
Creating an object literal took 115 ns, 81.6 ns and 3.08 ns, respectively.

**Built-ins.** Parsing a 73-character JSON string took 1.41 µs in QuickJS, 606 ns in qjs4j and 224 ns in V8.
Formatting a date as an ISO string took 364 ns, 294 ns and 339 ns, respectively.

### qjs4j compared with QuickJS

qjs4j recorded a lower median than QuickJS on these 17 operations.

| Operation | qjs4j ÷ QuickJS |
|---|--:|
| await a value | 0.16× |
| Object.keys | 0.33× |
| Set from an array | 0.36× |
| Spread into characters | 0.41× |
| JSON.parse | 0.43× |
| JSON.stringify | 0.50× |
| throw and catch an Error | 0.51× |
| Strings / indexOf | 0.52× |
| Promise.then | 0.60× |
| split and join | 0.69× |
| Object literal creation | 0.71× |
| Object spread | 0.72× |
| Object.fromEntries | 0.75× |
| Spread a Set | 0.75× |
| Date formatting | 0.81× |
| Closure creation | 0.88× |
| Property addition | 0.88× |

### qjs4j and QuickJS compared with V8

qjs4j recorded a lower median than V8 on 2 of the 84 operations. QuickJS did so on 1.
The table shows the six lowest qjs4j-to-V8 time ratios.

| Operation | qjs4j ÷ V8 |
|---|--:|
| Date formatting | 0.87× |
| throw and catch an Error | 0.93× |
| Strings / indexOf | 1.62× |
| Property deletion | 1.78× |
| Object.fromEntries | 1.94× |
| Set from an array | 2.22× |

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

On 6 December 2026 we ran all 84 operations once per JDK at `05b46357`. Each
run started a fresh JVM with `-Xmx2g -Xss8m` and used the qjs4j command-line interpreter
with the same warm-up and five-sample defaults as the three-engine run.
All 84 checksums matched on all three JDKs. The ratios compare the per-operation medians
against the JDK 17 run from this series.

| JDK | qjs4j time relative to JDK 17, geometric mean | Operations faster than on JDK 17 |
|---|--:|--:|
| Corretto 17.0.16 | 1.00 | — |
| Corretto 21.0.9 | 1.07 | 15 of 84 |
| Corretto 25.0.1 | 0.93 | 65 of 84 |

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
