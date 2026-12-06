# Performance

We measured 84 JavaScript operations in QuickJS, qjs4j and V8 through Javet on 2 December 2026.
All three engines ran the same benchmark script. The [test environment](#test-environment) lists
the engine versions, and [Reproducing](#reproducing) gives the command for the comparison.

## Summary

| Comparison | Geometric mean of time ratios | Range | Left side faster in |
|---|--:|--:|--:|
| qjs4j ÷ QuickJS | **2.90×** | 0.19× – 8.86× | 14 of 84 |
| qjs4j ÷ V8 | **46.5×** | 0.87× – 1,648× | 1 of 84 |
| QuickJS ÷ V8 | **16.0×** | 0.98× – 824× | 1 of 84 |

Each ratio divides the first engine's time by the second engine's time for the same operation.
Across the 84 operations, qjs4j took 2.90× as long as QuickJS and 46.5× as long as V8 by
geometric mean. The range is wide. For example, qjs4j took 0.53× QuickJS's time to parse JSON
and 8.86× its time for BigInt arithmetic. Date formatting was the only operation for which
qjs4j recorded a lower median time than V8.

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
4. **Warm up.** Runs repeat for 500 ms to give V8 and HotSpot time to compile hot code, then the
   harness calibrates `n` again.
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

**Tight loops.** One loop iteration took 14.7 ns in QuickJS, 78.3 ns in qjs4j and 0.27 ns in
V8. QuickJS and qjs4j interpret JavaScript bytecode, while V8 can compile the whole loop to
machine code. The cost of the loop is included in each timing. For example, a property read on
objects of one shape took 19.7 ns, 155 ns and 0.49 ns respectively.

**Allocation.** Creating a closure took 173 ns in QuickJS and 176 ns in qjs4j, a difference
within the observed run-to-run variation. V8 took 5.20 ns. Creating an object literal showed a
similar pattern at 119 ns in QuickJS, 127 ns in qjs4j and 3.10 ns in V8.

**Built-ins.** The ordering depends on the operation. Parsing a 70-character JSON string took
1.43 µs in QuickJS, 765 ns in qjs4j and 234 ns in V8. Formatting a date as an ISO string took
379 ns in QuickJS, 300 ns in qjs4j and 344 ns in V8.

### qjs4j compared with QuickJS

qjs4j recorded a lower median than QuickJS on these 14 operations. Parsing and serializing
JSON had the same rounded ratio and share a row. Object spread was within the 10% parity range.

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

### qjs4j and QuickJS compared with V8

These six operations had the smallest time ratios between qjs4j and V8. Date formatting took
300 ns in qjs4j and 344 ns in V8. Throwing an error was near parity at 621 ns and 566 ns.

| Operation | qjs4j ÷ V8 |
|---|--:|
| `Date` formatting | 0.87× |
| throwing an `Error` | 1.10× |
| string `indexOf` | 1.84× |
| `Object.fromEntries` | 2.16× |
| `delete` | 2.35× |
| `JSON.parse` | 3.28× |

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

The following tables give the qjs4j timings by build and JDK on the same Apple M4 Max.
In the before-and-after tables, a time ratio below 1 means the later build took less time.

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

At `34a08eff`, we ran the same 84 operations on Corretto 17, 21 and 25. Each newer JDK had
one run, compared with the median of three runs on JDK 17.

| JDK | qjs4j time relative to JDK 17, geometric mean | Operations faster than on JDK 17 |
|---|--:|--:|
| Corretto 17.0.16 | 1.00 | — |
| Corretto 21.0.9 | 0.97 | 47 of 84 |
| Corretto 25.0.1 | 0.95 | 56 of 84 |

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
