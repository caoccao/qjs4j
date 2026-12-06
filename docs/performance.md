# Performance

We measured 84 JavaScript operations in QuickJS, qjs4j and V8 through Javet on 6 December 2026.
All three engines ran the same benchmark script. The [test environment](#test-environment) lists
the engine versions, and [Reproducing](#reproducing) gives the command for the comparison.

## Summary

| Comparison | Geometric mean of time ratios | Range | Left side faster in |
|---|--:|--:|--:|
| qjs4j ÷ QuickJS | **2.13×** | 0.15× – 7.06× | 17 of 84 |
| qjs4j ÷ V8 | **34.0×** | 0.87× – 1,543× | 2 of 84 |
| QuickJS ÷ V8 | **16.0×** | 0.97× – 817× | 1 of 84 |

Each ratio divides the first engine's time by the second engine's time for the same operation.
The geometric mean gives all 84 operations equal weight. For example, qjs4j took
0.44× QuickJS's time to parse JSON and 2.78× its time for a loop iteration.

## Test environment

| Item | Value |
|---|---|
| Date | 2026-12-06 |
| Machine | MacBook Pro (Mac16,5), Apple M4 Max, 16 cores (12 performance, 4 efficiency), 64 GB memory |
| Operating system | macOS 27.2.1 (build 26B131), arm64 |
| Power | AC power, Low Power Mode off |
| System load | Shared desktop. The 1-minute load average sampled every 30 seconds ranged from 6.7 to 25.7 during the three-engine run. |

| Engine | Version | Configuration |
|---|---|---|
| qjs4j | 0.2.0, working tree based on `e66ad8d3` | Default `JSRuntime` and `JSContext`. Amazon Corretto 17.0.16 (OpenJDK 64-Bit Server VM 17.0.16+8-LTS), `-Xmx2g -Xss8m`, default G1 garbage collector and tiered JIT compilation. |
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
| Loop iteration | `for (let i = 0; i < n; i++)` | 14.5 ns | 40.4 ns | 0.27 ns | 2.78× | 151× |
| Integer arithmetic | `(s + (i * 31 ^ i >> 3)) \| 0` | 19.1 ns | 80.6 ns | 0.29 ns | 4.22× | 279× |
| Floating-point arithmetic | `x = x * 0.999 + i * 0.001` | 23.3 ns | 58.1 ns | 1.45 ns | 2.50× | 40.0× |
| Math functions | `Math.floor(Math.sqrt(i))` | 34.4 ns | 121 ns | 0.61 ns | 3.52× | 200× |
| BigInt arithmetic | `b = (b * 3n + 1n) % 1000003n` | 21.2 ns | 103 ns | 5.44 ns | 4.84× | 18.9× |
| Number to string | `String(i)` | 56.1 ns | 221 ns | 11.1 ns | 3.94× | 19.9× |
| String to number | `parseInt('12345', 10)` | 58.1 ns | 120 ns | 4.83 ns | 2.07× | 24.9× |
| Number formatting | `x.toFixed(2)` | 83.3 ns | 291 ns | 45.0 ns | 3.49× | 6.47× |

### Functions

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Global variable read and write | `g = (g + i) \| 0` | 15.1 ns | 73.2 ns | 6.75 ns | 4.83× | 10.8× |
| Closure variable read and write | `c = (c + i) \| 0` | 15.3 ns | 43.7 ns | 6.76 ns | 2.86× | 6.47× |
| Function call | `add(s, i)` | 23.5 ns | 115 ns | 4.80 ns | 4.89× | 24.0× |
| Method call | `calc.add(i)` | 30.3 ns | 157 ns | 4.80 ns | 5.17× | 32.7× |
| Closure creation | `holder[k] = () => i` | 168 ns | 150 ns | 5.10 ns | 0.89× | 29.4× |
| Recursive calls, fib(20) | `fib(20) — 21,891 calls` | 365.31 µs | 2.24 ms | 45.45 µs | 6.14× | 49.4× |
| Function.prototype.call | `add.call(null, s, i)` | 34.1 ns | 145 ns | 7.73 ns | 4.26× | 18.8× |
| Rest parameters | `count(i, i, i)` | 113 ns | 248 ns | 0.31 ns | 2.20× | 793× |
| Spread arguments | `add(...pair)` | 308 ns | 387 ns | 8.00 ns | 1.26× | 48.4× |

### Objects

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Object literal creation | `{ x: i, y: i }` | 116 ns | 85.8 ns | 3.07 ns | 0.74× | 27.9× |
| Property read | `o.x — one shape` | 19.4 ns | 80.8 ns | 0.46 ns | 4.17× | 176× |
| Property read, four shapes | `o.x — four shapes` | 19.6 ns | 82.5 ns | 0.83 ns | 4.21× | 99.5× |
| Property write | `o.y = i` | 16.4 ns | 58.2 ns | 0.53 ns | 3.56× | 109× |
| Computed property read | `o[key]` | 31.9 ns | 102 ns | 5.76 ns | 3.20× | 17.7× |
| Property addition | `o = {}; o.a = i; o.b = i; o.c = i` | 168 ns | 142 ns | 3.51 ns | 0.84× | 40.3× |
| Property deletion | `delete o.a` | 133 ns | 148 ns | 80.0 ns | 1.11× | 1.86× |
| in operator | `key in o` | 31.8 ns | 98.0 ns | 6.48 ns | 3.08× | 15.1× |
| Getter | `o.value — get value()` | 32.8 ns | 150 ns | 6.06 ns | 4.57× | 24.7× |
| Inherited method call | `o.m() — 3 prototypes up` | 32.8 ns | 161 ns | 0.62 ns | 4.90× | 261× |
| Object destructuring | `const { x, y } = o` | 35.4 ns | 165 ns | 0.53 ns | 4.67× | 311× |
| Object spread | `{ ...o } — 4 properties` | 300 ns | 219 ns | 8.36 ns | 0.73× | 26.2× |
| Object.keys | `Object.keys(o) — 8 properties` | 485 ns | 160 ns | 5.17 ns | 0.33× | 30.9× |
| Object.fromEntries | `Object.fromEntries(entries) — 8 entries` | 714 ns | 555 ns | 278 ns | 0.78× | 2.00× |
| Proxy get trap | `proxy.x` | 52.5 ns | 178 ns | 12.0 ns | 3.38× | 14.8× |

### Arrays

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Array literal creation | `[i, i + 1, i + 2]` | 103 ns | 196 ns | 4.50 ns | 1.90× | 43.5× |
| Indexed read | `a[i & 1023]` | 17.8 ns | 71.8 ns | 0.34 ns | 4.04× | 209× |
| Indexed write | `a[i & 1023] = i` | 13.9 ns | 48.5 ns | 0.37 ns | 3.48× | 133× |
| push and pop | `a.push(i); a.pop()` | 48.9 ns | 146 ns | 4.80 ns | 2.99× | 30.5× |
| Append to a growing array | `a.push(i) — up to 1,024 elements` | 30.9 ns | 104 ns | 1.73 ns | 3.36× | 60.0× |
| for...of | `for (const v of a) — 1,000 elements` | 16.49 µs | 89.09 µs | 335 ns | 5.40× | 266× |
| forEach | `a.forEach(f) — 1,000 elements` | 23.13 µs | 90.91 µs | 6.76 µs | 3.93× | 13.4× |
| map | `a.map(f) — 1,000 elements` | 30.94 µs | 95.28 µs | 1.47 µs | 3.08× | 65.0× |
| filter | `a.filter(f) — 1,000 elements` | 28.15 µs | 96.53 µs | 1.03 µs | 3.43× | 93.8× |
| reduce | `a.reduce(f, 0) — 1,000 elements` | 20.00 µs | 63.73 µs | 281 ns | 3.19× | 227× |
| sort | `a.slice().sort((x, y) => x - y) — 1,000 numbers` | 175.22 µs | 684.93 µs | 58.65 µs | 3.91× | 11.7× |
| indexOf | `a.indexOf(999) — 1,000 elements` | 1.85 µs | 3.70 µs | 83.3 ns | 1.99× | 44.4× |
| Spread copy | `[...a] — 1,000 elements` | 9.69 µs | 11.52 µs | 78.3 ns | 1.19× | 147× |
| Array destructuring | `[x, y] = [y, x]` | 221 ns | 417 ns | 0.27 ns | 1.89× | 1,543× |

### Strings

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Concatenation | `s += 'ab' — up to 2 KB` | 62.4 ns | 107 ns | 2.17 ns | 1.72× | 49.4× |
| Template literal | `` `id-${i}-${k}` `` | 152 ns | 366 ns | 9.00 ns | 2.42× | 40.7× |
| charCodeAt | `s.charCodeAt(i & 1023)` | 29.4 ns | 98.8 ns | 0.93 ns | 3.36× | 107× |
| slice | `s.slice(k, k + 16)` | 76.7 ns | 191 ns | 2.45 ns | 2.49× | 78.0× |
| indexOf | `s.indexOf(needle, k) — 1,006 characters` | 850 ns | 433 ns | 262 ns | 0.51× | 1.65× |
| split and join | `line.split(',').join(';') — 8 fields` | 882 ns | 606 ns | 71.4 ns | 0.69× | 8.49× |
| toUpperCase | `s.toUpperCase() — 16 characters` | 106 ns | 174 ns | 25.2 ns | 1.64× | 6.90× |
| replace, string pattern | `s.replace('o', '0')` | 137 ns | 217 ns | 20.4 ns | 1.57× | 10.6× |
| Spread into characters | `[...s] — 16 characters` | 1.10 µs | 470 ns | 35.4 ns | 0.43× | 13.3× |

### Regular expressions

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| test | `/^[a-z]+\d+$/.test(id)` | 159 ns | 355 ns | 10.4 ns | 2.23× | 34.0× |
| exec with captures | `/(\d{4})-(\d{2})-(\d{2})/.exec(date)` | 360 ns | 519 ns | 35.7 ns | 1.44× | 14.6× |
| Global replace | `s.replace(/a/g, 'A') — 100 characters` | 909 ns | 2.24 µs | 93.6 ns | 2.47× | 24.0× |

### Classes

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Instance creation | `new Point(i, i)` | 144 ns | 244 ns | 3.23 ns | 1.69× | 75.4× |
| Subclass instance creation | `new Point3(i, i, i) — calls super()` | 230 ns | 603 ns | 3.64 ns | 2.63× | 166× |
| Method call | `p.sum()` | 40.8 ns | 172 ns | 0.56 ns | 4.20× | 308× |
| Private field | `++this.#count` | 37.2 ns | 187 ns | 0.76 ns | 5.04× | 248× |
| instanceof | `o instanceof Point` | 30.9 ns | 110 ns | 1.50 ns | 3.57× | 73.7× |

### Collections

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Map set and get | `m.set(k, i); m.get(j) — integer keys` | 62.5 ns | 232 ns | 6.75 ns | 3.71× | 34.3× |
| Map get, string keys | `m.get(key)` | 38.7 ns | 137 ns | 3.57 ns | 3.55× | 38.5× |
| Set add and has | `set.add(k); set.has(j)` | 60.6 ns | 217 ns | 6.86 ns | 3.57× | 31.6× |
| Map iteration | `for (const [k, v] of m) — 1,000 entries` | 212.63 µs | 349.65 µs | 5.34 µs | 1.64× | 65.4× |
| Set from an array | `new Set(a) — 1,000 elements` | 54.47 µs | 20.20 µs | 8.87 µs | 0.37× | 2.28× |
| Spread a Set | `[...set] — 1,000 values` | 14.25 µs | 10.78 µs | 827 ns | 0.76× | 13.0× |
| Map.groupBy | `Map.groupBy(a, f) — 1,000 elements` | 43.65 µs | 95.88 µs | 11.60 µs | 2.20× | 8.27× |

### Control flow

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Generator | `for (const v of gen()) — per value` | 28.6 ns | 202 ns | 8.24 ns | 7.06× | 24.5× |
| switch on strings | `switch (s) { case 'a': … }` | 52.0 ns | 183 ns | 1.02 ns | 3.52× | 179× |
| try/catch, no throw | `try { … } catch (e) { … }` | 16.3 ns | 73.9 ns | 0.26 ns | 4.53× | 279× |
| throw and catch an Error | `throw new Error('boom')` | 1.02 µs | 512 ns | 564 ns | 0.50× | 0.91× |

### JSON

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| JSON.stringify | `JSON.stringify(o) — 5 fields` | 1.39 µs | 668 ns | 72.5 ns | 0.48× | 9.22× |
| JSON.parse | `JSON.parse(s) — 73 characters` | 1.43 µs | 631 ns | 231 ns | 0.44× | 2.73× |

### Typed arrays

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Float64Array read and write | `f[k] = f[j] * 0.5 + i` | 36.7 ns | 125 ns | 0.56 ns | 3.40× | 225× |
| Uint8Array read and write | `u[k] = (u[j] + i) & 255` | 29.1 ns | 119 ns | 0.48 ns | 4.08× | 250× |

### Dates

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Date.now() | `Date.now()` | 23.1 ns | 69.3 ns | 23.8 ns | 3.00× | 2.92× |
| Date construction | `new Date(ms).getUTCDay()` | 136 ns | 153 ns | 42.9 ns | 1.13× | 3.58× |
| Date formatting | `new Date(ms).toISOString()` | 371 ns | 300 ns | 343 ns | 0.81× | 0.87× |

### Async

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| await a value | `await i` | 732 ns | 109 ns | 16.1 ns | 0.15× | 6.79× |
| Promise.then | `p = p.then(f) — per reaction` | 650 ns | 355 ns | 12.1 ns | 0.55× | 29.4× |

### Eval

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Indirect eval | `(0, eval)('1 + 2 * 3')` | 1.61 µs | 2.67 µs | 169 ns | 1.66× | 15.8× |

### Variation

How far the measurements of one operation lie apart, summarized over all 84 operations:

- **Within a run:** the spread of the five samples, (max − min) ÷ median.
- **Between runs:** the largest of the three per-run medians divided by the smallest, minus 1.

| Engine | Within a run, median | Between runs, median | Between runs, largest |
|---|--:|--:|---|
| QuickJS | 2.0% | 1.9% | 5.9% (Arrays / Array literal creation) |
| qjs4j | 2.0% | 2.8% | 27.1% (Objects / Property write) |
| V8 (Javet) | 2.0% | 1.6% | 17.7% (Numbers / BigInt arithmetic) |

The median between-run spread ranged from 1.6% to 2.8% across the engines.
For qjs4j, the largest spread was 27.1% (Objects / Property write).

## Analysis

**Tight loops.** One loop iteration took 14.5 ns in QuickJS, 40.4 ns in qjs4j and 0.27 ns in V8.
A property read on objects of one shape took 19.4 ns, 80.8 ns and 0.46 ns, respectively.
Each timing includes the loop around the operation.

**Allocation.** Creating a closure took 168 ns in QuickJS, 150 ns in qjs4j and 5.10 ns in V8.
Creating an object literal took 116 ns, 85.8 ns and 3.07 ns, respectively.

**Built-ins.** Parsing a 73-character JSON string took 1.43 µs in QuickJS, 631 ns in qjs4j and 231 ns in V8.
Formatting a date as an ISO string took 371 ns, 300 ns and 343 ns, respectively.

### qjs4j compared with QuickJS

qjs4j recorded a lower median than QuickJS on these 17 operations.

| Operation | qjs4j ÷ QuickJS |
|---|--:|
| await a value | 0.15× |
| Object.keys | 0.33× |
| Set from an array | 0.37× |
| Spread into characters | 0.43× |
| JSON.parse | 0.44× |
| JSON.stringify | 0.48× |
| throw and catch an Error | 0.50× |
| Strings / indexOf | 0.51× |
| Promise.then | 0.55× |
| split and join | 0.69× |
| Object spread | 0.73× |
| Object literal creation | 0.74× |
| Spread a Set | 0.76× |
| Object.fromEntries | 0.78× |
| Date formatting | 0.81× |
| Property addition | 0.84× |
| Closure creation | 0.89× |

### qjs4j and QuickJS compared with V8

qjs4j recorded a lower median than V8 on 2 of the 84 operations. QuickJS did so on 1.
The table shows the six lowest qjs4j-to-V8 time ratios.

| Operation | qjs4j ÷ V8 |
|---|--:|
| Date formatting | 0.87× |
| throw and catch an Error | 0.91× |
| Strings / indexOf | 1.65× |
| Property deletion | 1.86× |
| Object.fromEntries | 2.00× |
| Set from an array | 2.28× |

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
| Corretto 21.0.9 | 1.05 | 19 of 84 |
| Corretto 25.0.1 | 0.93 | 68 of 84 |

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
