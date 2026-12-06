# Performance

We measured 84 JavaScript operations in QuickJS, qjs4j and V8 through Javet on 6 December 2026.
All three engines ran the same benchmark script. The [test environment](#test-environment) lists
the engine versions, and [Reproducing](#reproducing) gives the command for the comparison.

## Summary

| Comparison | Geometric mean of time ratios | Range | Left side faster in |
|---|--:|--:|--:|
| qjs4j ÷ QuickJS | **2.14×** | 0.15× – 7.87× | 17 of 84 |
| qjs4j ÷ V8 | **34.0×** | 0.84× – 1,570× | 2 of 84 |
| QuickJS ÷ V8 | **15.9×** | 0.97× – 818× | 1 of 84 |

Each ratio divides the first engine's time by the second engine's time for the same operation.
The geometric mean gives all 84 operations equal weight. For example, qjs4j took
0.44× QuickJS's time to parse JSON and 2.75× its time for a loop iteration.

## Test environment

| Item | Value |
|---|---|
| Date | 2026-12-06 |
| Machine | MacBook Pro (Mac16,5), Apple M4 Max, 16 cores (12 performance, 4 efficiency), 64 GB memory |
| Operating system | macOS 27.2.1 (build 26B131), arm64 |
| Power | AC power, Low Power Mode off |
| System load | Shared desktop. The 1-minute load average sampled every 30 seconds ranged from 20.8 to 30.6 during the three-engine run. |

| Engine | Version | Configuration |
|---|---|---|
| qjs4j | 0.2.0, commit `9afd7ad2` | Default `JSRuntime` and `JSContext`. Amazon Corretto 17.0.16 (OpenJDK 64-Bit Server VM 17.0.16+8-LTS), `-Xmx2g -Xss8m`, default G1 garbage collector and tiered JIT compilation. |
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
| Loop iteration | `for (let i = 0; i < n; i++)` | 14.5 ns | 40.0 ns | 0.27 ns | 2.75× | 149× |
| Integer arithmetic | `(s + (i * 31 ^ i >> 3)) \| 0` | 18.8 ns | 77.5 ns | 0.29 ns | 4.11× | 270× |
| Floating-point arithmetic | `x = x * 0.999 + i * 0.001` | 22.9 ns | 60.6 ns | 1.45 ns | 2.65× | 41.8× |
| Math functions | `Math.floor(Math.sqrt(i))` | 34.7 ns | 124 ns | 0.60 ns | 3.56× | 205× |
| BigInt arithmetic | `b = (b * 3n + 1n) % 1000003n` | 21.0 ns | 166 ns | 5.15 ns | 7.87× | 32.2× |
| Number to string | `String(i)` | 56.0 ns | 216 ns | 11.2 ns | 3.86× | 19.2× |
| String to number | `parseInt('12345', 10)` | 56.4 ns | 123 ns | 4.80 ns | 2.17× | 25.5× |
| Number formatting | `x.toFixed(2)` | 81.7 ns | 294 ns | 43.7 ns | 3.60× | 6.73× |

### Functions

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Global variable read and write | `g = (g + i) \| 0` | 15.2 ns | 75.8 ns | 6.70 ns | 5.00× | 11.3× |
| Closure variable read and write | `c = (c + i) \| 0` | 15.2 ns | 45.8 ns | 6.75 ns | 3.01× | 6.78× |
| Function call | `add(s, i)` | 23.6 ns | 115 ns | 4.61 ns | 4.87× | 25.0× |
| Method call | `calc.add(i)` | 30.9 ns | 161 ns | 4.67 ns | 5.21× | 34.5× |
| Closure creation | `holder[k] = () => i` | 170 ns | 146 ns | 5.05 ns | 0.86× | 29.0× |
| Recursive calls, fib(20) | `fib(20) — 21,891 calls` | 362.93 µs | 2.27 ms | 46.57 µs | 6.26× | 48.8× |
| Function.prototype.call | `add.call(null, s, i)` | 34.1 ns | 145 ns | 7.88 ns | 4.26× | 18.4× |
| Rest parameters | `count(i, i, i)` | 111 ns | 247 ns | 0.31 ns | 2.22× | 806× |
| Spread arguments | `add(...pair)` | 309 ns | 372 ns | 7.83 ns | 1.20× | 47.5× |

### Objects

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Object literal creation | `{ x: i, y: i }` | 117 ns | 85.0 ns | 3.03 ns | 0.72× | 28.1× |
| Property read | `o.x — one shape` | 19.4 ns | 80.1 ns | 0.46 ns | 4.13× | 173× |
| Property read, four shapes | `o.x — four shapes` | 19.3 ns | 79.9 ns | 0.79 ns | 4.14× | 101× |
| Property write | `o.y = i` | 16.1 ns | 56.4 ns | 0.62 ns | 3.50× | 91.0× |
| Computed property read | `o[key]` | 31.9 ns | 104 ns | 5.87 ns | 3.26× | 17.7× |
| Property addition | `o = {}; o.a = i; o.b = i; o.c = i` | 168 ns | 146 ns | 3.55 ns | 0.87× | 41.2× |
| Property deletion | `delete o.a` | 134 ns | 150 ns | 81.6 ns | 1.12× | 1.84× |
| in operator | `key in o` | 31.8 ns | 100.0 ns | 6.88 ns | 3.14× | 14.5× |
| Getter | `o.value — get value()` | 33.2 ns | 146 ns | 6.06 ns | 4.42× | 24.2× |
| Inherited method call | `o.m() — 3 prototypes up` | 32.8 ns | 153 ns | 0.63 ns | 4.67× | 242× |
| Object destructuring | `const { x, y } = o` | 35.9 ns | 165 ns | 0.56 ns | 4.60× | 294× |
| Object spread | `{ ...o } — 4 properties` | 300 ns | 219 ns | 8.26 ns | 0.73× | 26.5× |
| Object.keys | `Object.keys(o) — 8 properties` | 510 ns | 159 ns | 5.46 ns | 0.31× | 29.2× |
| Object.fromEntries | `Object.fromEntries(entries) — 8 entries` | 732 ns | 530 ns | 279 ns | 0.72× | 1.90× |
| Proxy get trap | `proxy.x` | 53.5 ns | 175 ns | 12.2 ns | 3.27× | 14.4× |

### Arrays

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Array literal creation | `[i, i + 1, i + 2]` | 104 ns | 200 ns | 4.46 ns | 1.93× | 44.8× |
| Indexed read | `a[i & 1023]` | 18.9 ns | 72.8 ns | 0.34 ns | 3.86× | 214× |
| Indexed write | `a[i & 1023] = i` | 14.5 ns | 49.8 ns | 0.38 ns | 3.44× | 130× |
| push and pop | `a.push(i); a.pop()` | 50.0 ns | 147 ns | 4.83 ns | 2.93× | 30.4× |
| Append to a growing array | `a.push(i) — up to 1,024 elements` | 31.6 ns | 104 ns | 1.70 ns | 3.30× | 61.0× |
| for...of | `for (const v of a) — 1,000 elements` | 16.66 µs | 92.68 µs | 338 ns | 5.56× | 274× |
| forEach | `a.forEach(f) — 1,000 elements` | 23.12 µs | 92.52 µs | 6.73 µs | 4.00× | 13.7× |
| map | `a.map(f) — 1,000 elements` | 31.53 µs | 98.41 µs | 1.48 µs | 3.12× | 66.5× |
| filter | `a.filter(f) — 1,000 elements` | 28.75 µs | 96.02 µs | 1.05 µs | 3.34× | 91.5× |
| reduce | `a.reduce(f, 0) — 1,000 elements` | 20.00 µs | 65.82 µs | 291 ns | 3.29× | 226× |
| sort | `a.slice().sort((x, y) => x - y) — 1,000 numbers` | 176.37 µs | 704.23 µs | 59.21 µs | 3.99× | 11.9× |
| indexOf | `a.indexOf(999) — 1,000 elements` | 1.97 µs | 3.86 µs | 83.7 ns | 1.96× | 46.2× |
| Spread copy | `[...a] — 1,000 elements` | 9.68 µs | 11.50 µs | 79.0 ns | 1.19× | 146× |
| Array destructuring | `[x, y] = [y, x]` | 220 ns | 423 ns | 0.27 ns | 1.92× | 1,570× |

### Strings

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Concatenation | `s += 'ab' — up to 2 KB` | 61.2 ns | 102 ns | 2.14 ns | 1.67× | 47.6× |
| Template literal | `` `id-${i}-${k}` `` | 150 ns | 364 ns | 9.06 ns | 2.43× | 40.2× |
| charCodeAt | `s.charCodeAt(i & 1023)` | 30.0 ns | 99.0 ns | 0.93 ns | 3.30× | 107× |
| slice | `s.slice(k, k + 16)` | 76.7 ns | 195 ns | 2.46 ns | 2.55× | 79.3× |
| indexOf | `s.indexOf(needle, k) — 1,006 characters` | 850 ns | 412 ns | 270 ns | 0.49× | 1.53× |
| split and join | `line.split(',').join(';') — 8 fields` | 891 ns | 613 ns | 71.3 ns | 0.69× | 8.60× |
| toUpperCase | `s.toUpperCase() — 16 characters` | 103 ns | 170 ns | 25.2 ns | 1.65× | 6.75× |
| replace, string pattern | `s.replace('o', '0')` | 136 ns | 208 ns | 19.6 ns | 1.53× | 10.6× |
| Spread into characters | `[...s] — 16 characters` | 1.12 µs | 478 ns | 35.0 ns | 0.43× | 13.7× |

### Regular expressions

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| test | `/^[a-z]+\d+$/.test(id)` | 159 ns | 359 ns | 10.8 ns | 2.26× | 33.3× |
| exec with captures | `/(\d{4})-(\d{2})-(\d{2})/.exec(date)` | 367 ns | 509 ns | 35.2 ns | 1.39× | 14.5× |
| Global replace | `s.replace(/a/g, 'A') — 100 characters` | 900 ns | 2.30 µs | 94.0 ns | 2.55× | 24.4× |

### Classes

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Instance creation | `new Point(i, i)` | 139 ns | 253 ns | 3.24 ns | 1.82× | 77.9× |
| Subclass instance creation | `new Point3(i, i, i) — calls super()` | 230 ns | 587 ns | 3.68 ns | 2.55× | 160× |
| Method call | `p.sum()` | 40.8 ns | 167 ns | 0.56 ns | 4.10× | 300× |
| Private field | `++this.#count` | 36.4 ns | 184 ns | 0.76 ns | 5.05× | 242× |
| instanceof | `o instanceof Point` | 30.6 ns | 109 ns | 1.53 ns | 3.56× | 71.4× |

### Collections

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Map set and get | `m.set(k, i); m.get(j) — integer keys` | 62.5 ns | 231 ns | 6.82 ns | 3.70× | 33.9× |
| Map get, string keys | `m.get(key)` | 38.8 ns | 138 ns | 3.66 ns | 3.56× | 37.8× |
| Set add and has | `set.add(k); set.has(j)` | 61.8 ns | 215 ns | 7.03 ns | 3.47× | 30.5× |
| Map iteration | `for (const [k, v] of m) — 1,000 entries` | 217.11 µs | 353.36 µs | 5.39 µs | 1.63× | 65.6× |
| Set from an array | `new Set(a) — 1,000 elements` | 54.15 µs | 19.57 µs | 9.40 µs | 0.36× | 2.08× |
| Spread a Set | `[...set] — 1,000 values` | 14.23 µs | 10.70 µs | 783 ns | 0.75× | 13.7× |
| Map.groupBy | `Map.groupBy(a, f) — 1,000 elements` | 44.56 µs | 89.21 µs | 11.72 µs | 2.00× | 7.61× |

### Control flow

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Generator | `for (const v of gen()) — per value` | 28.9 ns | 212 ns | 8.41 ns | 7.35× | 25.2× |
| switch on strings | `switch (s) { case 'a': … }` | 53.0 ns | 189 ns | 1.09 ns | 3.57× | 173× |
| try/catch, no throw | `try { … } catch (e) { … }` | 16.7 ns | 75.0 ns | 0.27 ns | 4.50× | 277× |
| throw and catch an Error | `throw new Error('boom')` | 1.01 µs | 513 ns | 560 ns | 0.51× | 0.92× |

### JSON

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| JSON.stringify | `JSON.stringify(o) — 5 fields` | 1.39 µs | 743 ns | 73.2 ns | 0.53× | 10.1× |
| JSON.parse | `JSON.parse(s) — 73 characters` | 1.42 µs | 630 ns | 235 ns | 0.44× | 2.68× |

### Typed arrays

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Float64Array read and write | `f[k] = f[j] * 0.5 + i` | 36.3 ns | 124 ns | 0.55 ns | 3.41× | 224× |
| Uint8Array read and write | `u[k] = (u[j] + i) & 255` | 28.5 ns | 117 ns | 0.49 ns | 4.12× | 238× |

### Dates

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Date.now() | `Date.now()` | 23.1 ns | 71.4 ns | 23.9 ns | 3.09× | 2.99× |
| Date construction | `new Date(ms).getUTCDay()` | 134 ns | 153 ns | 43.2 ns | 1.14× | 3.54× |
| Date formatting | `new Date(ms).toISOString()` | 373 ns | 300 ns | 359 ns | 0.80× | 0.84× |

### Async

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| await a value | `await i` | 727 ns | 109 ns | 16.4 ns | 0.15× | 6.63× |
| Promise.then | `p = p.then(f) — per reaction` | 656 ns | 370 ns | 12.7 ns | 0.56× | 29.2× |

### Eval

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Indirect eval | `(0, eval)('1 + 2 * 3')` | 1.60 µs | 2.70 µs | 170 ns | 1.69× | 15.9× |

### Variation

How far the measurements of one operation lie apart, summarized over all 84 operations:

- **Within a run:** the spread of the five samples, (max − min) ÷ median.
- **Between runs:** the largest of the three per-run medians divided by the smallest, minus 1.

| Engine | Within a run, median | Between runs, median | Between runs, largest |
|---|--:|--:|---|
| QuickJS | 3.0% | 4.1% | 29.3% (Arrays / sort) |
| qjs4j | 2.0% | 3.4% | 38.0% (Eval / Indirect eval) |
| V8 (Javet) | 4.0% | 3.2% | 34.4% (Objects / Property read, four shapes) |

The median between-run spread was 3.2–4.1% across the engines. Individual operations varied
more. For qjs4j, the largest spread was 38.0% on indirect eval.

## Analysis

**Tight loops.** One loop iteration took 14.5 ns in QuickJS, 40.0 ns in qjs4j and 0.27 ns
in V8. A property read on objects of one shape took 19.4 ns, 80.1 ns and 0.46 ns,
respectively. Each timing includes the loop around the operation.

**Allocation.** Creating a closure took 170 ns in QuickJS, 146 ns in qjs4j and 5.05 ns
in V8. Creating an object literal took 117 ns, 85.0 ns and 3.03 ns, respectively.

**Built-ins.** Parsing a 73-character JSON string took 1.42 µs in QuickJS, 630 ns in qjs4j
and 235 ns in V8. Formatting a date as an ISO string took 373 ns in QuickJS,
300 ns in qjs4j and 359 ns in V8.

### qjs4j compared with QuickJS

qjs4j recorded a lower median than QuickJS on these 17 operations.

| Operation | qjs4j ÷ QuickJS |
|---|--:|
| await a value | 0.15× |
| Object.keys | 0.31× |
| Set from an array | 0.36× |
| Spread into characters | 0.43× |
| JSON.parse | 0.44× |
| Strings / indexOf | 0.49× |
| throw and catch an Error | 0.51× |
| JSON.stringify | 0.53× |
| Promise.then | 0.56× |
| split and join | 0.69× |
| Object.fromEntries | 0.72× |
| Object literal creation | 0.72× |
| Object spread | 0.73× |
| Spread a Set | 0.75× |
| Date formatting | 0.80× |
| Closure creation | 0.86× |
| Property addition | 0.87× |

### qjs4j and QuickJS compared with V8

Date formatting and throwing an error were the two operations with a lower median in qjs4j
than in V8. The table shows the six lowest qjs4j-to-V8 time ratios.

| Operation | qjs4j ÷ V8 |
|---|--:|
| Date formatting | 0.84× |
| throw and catch an Error | 0.92× |
| Strings / indexOf | 1.53× |
| Property deletion | 1.84× |
| Object.fromEntries | 1.90× |
| Set from an array | 2.08× |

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

On 6 December 2026 we ran all 84 operations once per JDK at `9afd7ad2`. Each
run started a fresh JVM with `-Xmx2g -Xss8m` and used the qjs4j command-line interpreter
with the same warm-up and five-sample defaults as the three-engine run.
All 84 checksums matched on all three JDKs. The ratios compare the per-operation medians
against the JDK 17 run from this series.

| JDK | qjs4j time relative to JDK 17, geometric mean | Operations faster than on JDK 17 |
|---|--:|--:|
| Corretto 17.0.16 | 1.00 | — |
| Corretto 21.0.9 | 1.06 | 30 of 84 |
| Corretto 25.0.1 | 1.03 | 36 of 84 |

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
