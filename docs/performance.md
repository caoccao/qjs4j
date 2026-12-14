# Performance

We measured 84 JavaScript operations in QuickJS, qjs4j and V8 through Javet on 13 December 2026.
All three engines ran the same benchmark script. The [test environment](#test-environment) lists
the engine versions, and [Reproducing](#reproducing) gives the commands for both JVM configurations.

## Summary

| Comparison | Geometric mean of time ratios | Range | Left side faster in |
|---|--:|--:|--:|
| qjs4j ÷ QuickJS | **1.85×** | 0.14× – 4.31× | 18 of 84 |
| qjs4j ÷ V8 | **29.6×** | 0.67× – 1,317× | 2 of 84 |
| QuickJS ÷ V8 | **16.0×** | 0.98× – 837× | 1 of 84 |

Each ratio divides the first engine's time by the second engine's time for the same operation.
The geometric mean gives all 84 operations equal weight. For example, qjs4j took
0.46× QuickJS's time to parse JSON and 2.70× its time for a loop iteration.

## Test environment

| Item | Value |
|---|---|
| Date | 2026-12-13 |
| Machine | MacBook Pro (Mac16,5), Apple M4 Max, 16 cores (12 performance, 4 efficiency), 64 GB memory |
| Operating system | macOS 27.2.1 (build 26B131), arm64 |
| Power | AC power, Low Power Mode off |
| System load | Shared desktop. The 1-minute load average sampled every 30 seconds ranged from 4.5 to 22.6 during the measurements with a fresh JVM per round. |

| Engine | Version | Configuration |
|---|---|---|
| qjs4j | 0.3.0 development build from `44873382` with local changes | Default `JSRuntime` and `JSContext`. Amazon Corretto 17.0.16 (OpenJDK 64-Bit Server VM 17.0.16+8-LTS), `-Xmx2g -Xss8m`, default G1 garbage collector and tiered JIT compilation. |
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
| Loop iteration | `for (let i = 0; i < n; i++)` | 14.5 ns | 39.1 ns | 0.27 ns | 2.70× | 147× |
| Integer arithmetic | `(s + (i * 31 ^ i >> 3)) \| 0` | 19.2 ns | 74.4 ns | 0.29 ns | 3.88× | 256× |
| Floating-point arithmetic | `x = x * 0.999 + i * 0.001` | 22.9 ns | 54.4 ns | 1.40 ns | 2.38× | 38.9× |
| Math functions | `Math.floor(Math.sqrt(i))` | 34.7 ns | 118 ns | 0.59 ns | 3.41× | 202× |
| BigInt arithmetic | `b = (b * 3n + 1n) % 1000003n` | 21.2 ns | 91.6 ns | 5.09 ns | 4.31× | 18.0× |
| Number to string | `String(i)` | 55.6 ns | 206 ns | 10.9 ns | 3.71× | 18.9× |
| String to number | `parseInt('12345', 10)` | 58.7 ns | 120 ns | 4.73 ns | 2.04× | 25.3× |
| Number formatting | `x.toFixed(2)` | 83.3 ns | 282 ns | 44.5 ns | 3.38× | 6.33× |

### Functions

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Global variable read and write | `g = (g + i) \| 0` | 15.3 ns | 56.1 ns | 6.63 ns | 3.67× | 8.46× |
| Closure variable read and write | `c = (c + i) \| 0` | 15.5 ns | 46.7 ns | 6.69 ns | 3.02× | 6.99× |
| Function call | `add(s, i)` | 23.5 ns | 100.0 ns | 4.33 ns | 4.25× | 23.1× |
| Method call | `calc.add(i)` | 30.9 ns | 82.4 ns | 4.37 ns | 2.67× | 18.8× |
| Closure creation | `holder[k] = () => i` | 173 ns | 133 ns | 5.12 ns | 0.77× | 25.9× |
| Recursive calls, fib(20) | `fib(20) — 21,891 calls` | 367.27 µs | 262.34 µs | 44.04 µs | 0.71× | 5.96× |
| Function.prototype.call | `add.call(null, s, i)` | 34.1 ns | 130 ns | 7.65 ns | 3.82× | 17.0× |
| Rest parameters | `count(i, i, i)` | 113 ns | 166 ns | 0.31 ns | 1.47× | 537× |
| Spread arguments | `add(...pair)` | 306 ns | 317 ns | 7.83 ns | 1.04× | 40.6× |

### Objects

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Object literal creation | `{ x: i, y: i }` | 114 ns | 84.2 ns | 3.02 ns | 0.74× | 27.9× |
| Property read | `o.x — one shape` | 19.8 ns | 77.5 ns | 0.45 ns | 3.92× | 171× |
| Property read, four shapes | `o.x — four shapes` | 19.8 ns | 77.5 ns | 0.87 ns | 3.91× | 88.7× |
| Property write | `o.y = i` | 16.4 ns | 55.2 ns | 0.55 ns | 3.36× | 101× |
| Computed property read | `o[key]` | 32.2 ns | 98.0 ns | 5.75 ns | 3.05× | 17.0× |
| Property addition | `o = {}; o.a = i; o.b = i; o.c = i` | 175 ns | 146 ns | 3.67 ns | 0.84× | 39.9× |
| Property deletion | `delete o.a` | 137 ns | 148 ns | 80.0 ns | 1.07× | 1.85× |
| in operator | `key in o` | 31.5 ns | 98.0 ns | 6.67 ns | 3.11× | 14.7× |
| Getter | `o.value — get value()` | 33.2 ns | 139 ns | 6.06 ns | 4.20× | 22.9× |
| Inherited method call | `o.m() — 3 prototypes up` | 33.5 ns | 123 ns | 0.62 ns | 3.68× | 198× |
| Object destructuring | `const { x, y } = o` | 35.3 ns | 124 ns | 0.54 ns | 3.50× | 230× |
| Object spread | `{ ...o } — 4 properties` | 303 ns | 210 ns | 8.33 ns | 0.69× | 25.2× |
| Object.keys | `Object.keys(o) — 8 properties` | 495 ns | 155 ns | 5.64 ns | 0.31× | 27.4× |
| Object.fromEntries | `Object.fromEntries(entries) — 8 entries` | 721 ns | 458 ns | 273 ns | 0.64× | 1.68× |
| Proxy get trap | `proxy.x` | 52.3 ns | 151 ns | 12.0 ns | 2.90× | 12.6× |

### Arrays

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Array literal creation | `[i, i + 1, i + 2]` | 102 ns | 194 ns | 4.46 ns | 1.90× | 43.4× |
| Indexed read | `a[i & 1023]` | 17.8 ns | 67.0 ns | 0.34 ns | 3.77× | 195× |
| Indexed write | `a[i & 1023] = i` | 14.0 ns | 46.5 ns | 0.37 ns | 3.32× | 125× |
| push and pop | `a.push(i); a.pop()` | 48.5 ns | 143 ns | 4.63 ns | 2.94× | 30.8× |
| Append to a growing array | `a.push(i) — up to 1,024 elements` | 30.6 ns | 99.0 ns | 1.70 ns | 3.24× | 58.1× |
| for...of | `for (const v of a) — 1,000 elements` | 16.41 µs | 46.09 µs | 332 ns | 2.81× | 139× |
| forEach | `a.forEach(f) — 1,000 elements` | 23.34 µs | 66.31 µs | 6.69 µs | 2.84× | 9.91× |
| map | `a.map(f) — 1,000 elements` | 30.91 µs | 78.26 µs | 1.45 µs | 2.53× | 53.8× |
| filter | `a.filter(f) — 1,000 elements` | 28.75 µs | 77.28 µs | 1.03 µs | 2.69× | 75.0× |
| reduce | `a.reduce(f, 0) — 1,000 elements` | 20.20 µs | 47.17 µs | 286 ns | 2.34× | 165× |
| sort | `a.slice().sort((x, y) => x - y) — 1,000 numbers` | 176.26 µs | 500.00 µs | 58.76 µs | 2.84× | 8.51× |
| indexOf | `a.indexOf(999) — 1,000 elements` | 1.92 µs | 3.75 µs | 84.1 ns | 1.95× | 44.6× |
| Spread copy | `[...a] — 1,000 elements` | 9.49 µs | 10.10 µs | 76.5 ns | 1.06× | 132× |
| Array destructuring | `[x, y] = [y, x]` | 219 ns | 344 ns | 0.26 ns | 1.57× | 1,317× |

### Strings

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Concatenation | `s += 'ab' — up to 2 KB` | 63.6 ns | 100.0 ns | 2.15 ns | 1.57× | 46.6× |
| Template literal | `` `id-${i}-${k}` `` | 150 ns | 337 ns | 8.93 ns | 2.25× | 37.8× |
| charCodeAt | `s.charCodeAt(i & 1023)` | 29.6 ns | 93.4 ns | 0.92 ns | 3.15× | 102× |
| slice | `s.slice(k, k + 16)` | 76.5 ns | 186 ns | 2.41 ns | 2.43× | 76.9× |
| indexOf | `s.indexOf(needle, k) — 1,006 characters` | 833 ns | 425 ns | 262 ns | 0.51× | 1.62× |
| split and join | `line.split(',').join(';') — 8 fields` | 872 ns | 550 ns | 70.0 ns | 0.63× | 7.86× |
| toUpperCase | `s.toUpperCase() — 16 characters` | 105 ns | 167 ns | 25.0 ns | 1.59× | 6.67× |
| replace, string pattern | `s.replace('o', '0')` | 135 ns | 206 ns | 19.8 ns | 1.53× | 10.4× |
| Spread into characters | `[...s] — 16 characters` | 1.12 µs | 429 ns | 34.6 ns | 0.38× | 12.4× |

### RegExp

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| test | `/^[a-z]+\d+$/.test(id)` | 158 ns | 344 ns | 10.7 ns | 2.17× | 32.3× |
| exec with captures | `/(\d{4})-(\d{2})-(\d{2})/.exec(date)` | 359 ns | 504 ns | 34.1 ns | 1.41× | 14.8× |
| Global replace | `s.replace(/a/g, 'A') — 100 characters` | 891 ns | 2.20 µs | 92.7 ns | 2.47× | 23.8× |

### Classes

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Instance creation | `new Point(i, i)` | 140 ns | 212 ns | 3.19 ns | 1.52× | 66.5× |
| Subclass instance creation | `new Point3(i, i, i) — calls super()` | 225 ns | 561 ns | 3.59 ns | 2.49× | 156× |
| Method call | `p.sum()` | 39.6 ns | 125 ns | 0.55 ns | 3.15× | 226× |
| Private field | `++this.#count` | 36.4 ns | 136 ns | 0.73 ns | 3.73× | 187× |
| instanceof | `o instanceof Point` | 30.6 ns | 104 ns | 1.48 ns | 3.40× | 70.2× |

### Collections

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Map set and get | `m.set(k, i); m.get(j) — integer keys` | 61.8 ns | 223 ns | 6.68 ns | 3.60× | 33.3× |
| Map get, string keys | `m.get(key)` | 38.4 ns | 134 ns | 3.66 ns | 3.49× | 36.6× |
| Set add and has | `set.add(k); set.has(j)` | 60.6 ns | 214 ns | 7.03 ns | 3.54× | 30.5× |
| Map iteration | `for (const [k, v] of m) — 1,000 entries` | 212.45 µs | 275.00 µs | 5.36 µs | 1.29× | 51.3× |
| Set from an array | `new Set(a) — 1,000 elements` | 54.46 µs | 18.56 µs | 9.00 µs | 0.34× | 2.06× |
| Spread a Set | `[...set] — 1,000 values` | 14.07 µs | 11.61 µs | 889 ns | 0.83× | 13.1× |
| Map.groupBy | `Map.groupBy(a, f) — 1,000 elements` | 43.67 µs | 62.38 µs | 11.40 µs | 1.43× | 5.47× |

### Control flow

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Generator | `for (const v of gen()) — per value` | 28.3 ns | 109 ns | 8.16 ns | 3.86× | 13.4× |
| switch on strings | `switch (s) { case 'a': … }` | 51.0 ns | 174 ns | 1.12 ns | 3.41× | 155× |
| try/catch, no throw | `try { … } catch (e) { … }` | 16.2 ns | 33.1 ns | 0.26 ns | 2.04× | 127× |
| throw and catch an Error | `throw new Error('boom')` | 991 ns | 408 ns | 611 ns | 0.41× | 0.67× |

### JSON

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| JSON.stringify | `JSON.stringify(o) — 5 fields` | 1.37 µs | 682 ns | 72.1 ns | 0.50× | 9.46× |
| JSON.parse | `JSON.parse(s) — 73 characters` | 1.40 µs | 644 ns | 227 ns | 0.46× | 2.84× |

### Typed arrays

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Float64Array read and write | `f[k] = f[j] * 0.5 + i` | 35.6 ns | 127 ns | 0.54 ns | 3.57× | 234× |
| Uint8Array read and write | `u[k] = (u[j] + i) & 255` | 28.8 ns | 122 ns | 0.47 ns | 4.24× | 258× |

### Dates

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Date.now() | `Date.now()` | 23.1 ns | 70.0 ns | 23.5 ns | 3.03× | 2.98× |
| Date construction | `new Date(ms).getUTCDay()` | 136 ns | 157 ns | 42.1 ns | 1.15× | 3.72× |
| Date formatting | `new Date(ms).toISOString()` | 368 ns | 316 ns | 341 ns | 0.86× | 0.92× |

### Async

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| await a value | `await i` | 714 ns | 102 ns | 16.1 ns | 0.14× | 6.32× |
| Promise.then | `p = p.then(f) — per reaction` | 656 ns | 351 ns | 12.5 ns | 0.54× | 28.1× |

### Eval

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Indirect eval | `(0, eval)('1 + 2 * 3')` | 1.58 µs | 2.87 µs | 168 ns | 1.82× | 17.1× |

### Variation

How far the measurements of one operation lie apart, summarized over all 84 operations:

- **Within a run:** the spread of the five samples, (max − min) ÷ median.
- **Between runs:** the largest of the three per-run medians divided by the smallest, minus 1.

| Engine | Within a run, median | Between runs, median | Between runs, largest |
|---|--:|--:|---|
| QuickJS | 2.0% | 2.1% | 24.6% (Objects / Property addition) |
| qjs4j | 2.0% | 6.5% | 27.1% (Dates / Date formatting) |
| V8 (Javet) | 3.0% | 3.2% | 36.5% (Collections / Spread a Set) |

The median between-run spread ranged from 2.1% to 6.5% across the engines. For qjs4j,
date formatting had the largest spread at 27.1%. The three rounds took 331 ns, 260 ns and
316 ns per iteration. The table reports the median of 316 ns.

We also ran the same comparison with one JVM for all three rounds. Each ratio below is
the geometric mean across all 84 operations. The last column shows qjs4j's median spread
between rounds.

| JVM lifetime | qjs4j ÷ QuickJS | qjs4j ÷ V8 | QuickJS ÷ V8 | qjs4j spread |
|---|--:|--:|--:|--:|
| One round | 1.85× | 29.6× | 16.0× | 6.5% |
| Three rounds | 1.89× | 30.2× | 16.0× | 3.8% |

Each round creates a new JavaScript runtime. When the JVM stays open, HotSpot can reuse
compiled code and execution profiles from earlier rounds. The main tables use separate JVMs
so each round starts with its own compilation profile. The one-minute load average ranged from
4.4 to 23.2 in the shared JVM run. System load and JVM lifetime both varied between the two
comparisons.

## Analysis

**Tight loops.** One loop iteration took 14.5 ns in QuickJS, 39.1 ns in qjs4j and 0.27 ns in V8.
A property read on objects of one shape took 19.8 ns, 77.5 ns and 0.45 ns, respectively.
Each timing includes the loop around the operation.

**BigInt arithmetic.** The loop multiplied a BigInt by three, added one and took the remainder
modulo 1,000,003. An iteration took 21.2 ns in QuickJS, 91.6 ns in qjs4j and 5.09 ns in V8.
At 4.31×, this was the largest qjs4j-to-QuickJS time ratio in the suite.

**Object destructuring.** Binding `x` and `y` with `const { x, y } = objects[i & 7]` took
35.3 ns in QuickJS, 124 ns in qjs4j and 0.54 ns in V8 per object.

**Iteration.** Reading one value from a generator in a `for...of` loop took
28.3 ns in QuickJS, 109 ns in qjs4j and 8.16 ns in V8. Iterating over an array of 1,000 elements
took 16.41 µs in QuickJS, 46.09 µs in qjs4j and 332 ns in V8 for the whole array.

**Method calls.** Calling `calc.add(i)` took 30.9 ns in QuickJS, 82.4 ns in qjs4j and 4.37 ns in V8.
Calling a method inherited through three prototypes took 33.5 ns, 123 ns and 0.62 ns, respectively.

**Private fields.** Each call to `counter.increment()` reads, increments and writes `this.#count`.
The loop took 36.4 ns in QuickJS, 136 ns in qjs4j and 0.73 ns in V8 per call.

**Function calls.** Computing `fib(20)` recursively took 367.27 µs in QuickJS, 262.34 µs in qjs4j
and 44.04 µs in V8. Each evaluation made 21,891 calls to `fib`. The loop calling
`add(s, i)` took 23.5 ns in QuickJS, 100.0 ns in qjs4j and 4.33 ns in V8 per iteration.

**Exception handling.** In a `try` block, the loop added two integers and converted the sum to
a 32-bit integer. With no exception, an iteration took 16.2 ns in QuickJS, 33.1 ns in qjs4j and 0.26 ns in V8.
Creating, throwing and catching an `Error` and reading its message length took
991 ns, 408 ns and 611 ns, respectively.

**Allocation.** Creating a closure took 173 ns in QuickJS, 133 ns in qjs4j and 5.12 ns in V8.
Creating an object literal took 114 ns, 84.2 ns and 3.02 ns, respectively.

**Built-ins.** Parsing a 73-character JSON string took 1.40 µs in QuickJS, 644 ns in qjs4j and 227 ns in V8.
Formatting a date as an ISO string took 368 ns, 316 ns and 341 ns, respectively.

### qjs4j compared with QuickJS

qjs4j recorded a lower median than QuickJS on these 18 operations.

| Operation | qjs4j ÷ QuickJS |
|---|--:|
| await a value | 0.14× |
| Object.keys | 0.31× |
| Set from an array | 0.34× |
| Spread into characters | 0.38× |
| throw and catch an Error | 0.41× |
| JSON.parse | 0.46× |
| JSON.stringify | 0.50× |
| Strings / indexOf | 0.51× |
| Promise.then | 0.54× |
| split and join | 0.63× |
| Object.fromEntries | 0.64× |
| Object spread | 0.69× |
| Recursive calls, fib(20) | 0.71× |
| Object literal creation | 0.74× |
| Closure creation | 0.77× |
| Spread a Set | 0.83× |
| Property addition | 0.84× |
| Date formatting | 0.86× |

### qjs4j and QuickJS compared with V8

qjs4j recorded lower medians than V8 for date formatting and for throwing and catching an
error. QuickJS recorded a lower median than V8 for `Date.now()`. The table shows the six
lowest qjs4j-to-V8 time ratios.

| Operation | qjs4j ÷ V8 |
|---|--:|
| throw and catch an Error | 0.67× |
| Date formatting | 0.92× |
| Strings / indexOf | 1.62× |
| Object.fromEntries | 1.68× |
| Property deletion | 1.85× |
| Set from an array | 2.06× |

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

On 13 December 2026 we ran all 84 operations once per JDK on the same build.
Each run started a fresh JVM with `-Xmx2g -Xss8m` and used the qjs4j command-line interpreter
with the same warm-up and five-sample defaults as the three-engine run.
All 84 checksums matched on all three JDKs. The ratios compare the per-operation medians
against the JDK 17 run from this series. The one-minute load average at startup was
23.2 for JDK 17, 69.5 for JDK 21 and 30.5 for JDK 25. With one run per JDK, we cannot separate
the effects of the JDK and the workload on the machine.

| JDK | qjs4j time relative to JDK 17, geometric mean | Operations faster than on JDK 17 |
|---|--:|--:|
| Corretto 17.0.16 | 1.00 | — |
| Corretto 21.0.9 | 1.10 | 15 of 84 |
| Corretto 25.0.1 | 0.97 | 43 of 84 |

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
