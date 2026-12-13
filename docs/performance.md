# Performance

We measured 84 JavaScript operations in QuickJS, qjs4j and V8 through Javet on 13 December 2026.
All three engines ran the same benchmark script. The [test environment](#test-environment) lists
the engine versions, and [Reproducing](#reproducing) gives the commands for both JVM configurations.

## Summary

| Comparison | Geometric mean of time ratios | Range | Left side faster in |
|---|--:|--:|--:|
| qjs4j ÷ QuickJS | **1.98×** | 0.15× – 5.49× | 17 of 84 |
| qjs4j ÷ V8 | **31.3×** | 0.86× – 1,359× | 2 of 84 |
| QuickJS ÷ V8 | **15.8×** | 0.98× – 804× | 1 of 84 |

Each ratio divides the first engine's time by the second engine's time for the same operation.
The geometric mean gives all 84 operations equal weight. For example, qjs4j took
0.43× QuickJS's time to parse JSON and 3.05× its time for a loop iteration.

## Test environment

| Item | Value |
|---|---|
| Date | 2026-12-13 |
| Machine | MacBook Pro (Mac16,5), Apple M4 Max, 16 cores (12 performance, 4 efficiency), 64 GB memory |
| Operating system | macOS 27.2.1 (build 26B131), arm64 |
| Power | AC power, Low Power Mode off |
| System load | Shared desktop. The 1-minute load average sampled every 30 seconds ranged from 4.4 to 44.4 during the measurements with a fresh JVM per round. |

| Engine | Version | Configuration |
|---|---|---|
| qjs4j | 0.3.0 development build from `7fec23bc` with local changes | Default `JSRuntime` and `JSContext`. Amazon Corretto 17.0.16 (OpenJDK 64-Bit Server VM 17.0.16+8-LTS), `-Xmx2g -Xss8m`, default G1 garbage collector and tiered JIT compilation. |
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
| Loop iteration | `for (let i = 0; i < n; i++)` | 14.4 ns | 43.9 ns | 0.27 ns | 3.05× | 163× |
| Integer arithmetic | `(s + (i * 31 ^ i >> 3)) \| 0` | 18.9 ns | 78.3 ns | 0.29 ns | 4.13× | 267× |
| Floating-point arithmetic | `x = x * 0.999 + i * 0.001` | 23.1 ns | 61.2 ns | 1.45 ns | 2.65× | 42.2× |
| Math functions | `Math.floor(Math.sqrt(i))` | 34.4 ns | 129 ns | 0.60 ns | 3.74× | 214× |
| BigInt arithmetic | `b = (b * 3n + 1n) % 1000003n` | 20.8 ns | 98.5 ns | 5.36 ns | 4.73× | 18.4× |
| Number to string | `String(i)` | 55.5 ns | 206 ns | 11.0 ns | 3.72× | 18.7× |
| String to number | `parseInt('12345', 10)` | 57.5 ns | 114 ns | 4.75 ns | 1.98× | 24.0× |
| Number formatting | `x.toFixed(2)` | 81.6 ns | 282 ns | 44.4 ns | 3.45× | 6.34× |

### Functions

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Global variable read and write | `g = (g + i) \| 0` | 15.1 ns | 62.5 ns | 6.70 ns | 4.12× | 9.33× |
| Closure variable read and write | `c = (c + i) \| 0` | 15.3 ns | 48.0 ns | 6.76 ns | 3.13× | 7.10× |
| Function call | `add(s, i)` | 23.1 ns | 108 ns | 4.37 ns | 4.68× | 24.8× |
| Method call | `calc.add(i)` | 30.6 ns | 92.7 ns | 4.44 ns | 3.03× | 20.9× |
| Closure creation | `holder[k] = () => i` | 169 ns | 142 ns | 5.12 ns | 0.84× | 27.8× |
| Recursive calls, fib(20) | `fib(20) — 21,891 calls` | 366.30 µs | 1.57 ms | 45.62 µs | 4.29× | 34.4× |
| Function.prototype.call | `add.call(null, s, i)` | 33.7 ns | 133 ns | 7.80 ns | 3.93× | 17.0× |
| Rest parameters | `count(i, i, i)` | 108 ns | 167 ns | 0.35 ns | 1.55× | 482× |
| Spread arguments | `add(...pair)` | 303 ns | 318 ns | 8.22 ns | 1.05× | 38.7× |

### Objects

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Object literal creation | `{ x: i, y: i }` | 115 ns | 95.4 ns | 3.00 ns | 0.83× | 31.8× |
| Property read | `o.x — one shape` | 19.8 ns | 77.5 ns | 0.45 ns | 3.92× | 170× |
| Property read, four shapes | `o.x — four shapes` | 19.4 ns | 80.0 ns | 0.81 ns | 4.13× | 99.0× |
| Property write | `o.y = i` | 16.4 ns | 57.2 ns | 0.54 ns | 3.49× | 106× |
| Computed property read | `o[key]` | 32.2 ns | 104 ns | 5.76 ns | 3.23× | 18.0× |
| Property addition | `o = {}; o.a = i; o.b = i; o.c = i` | 168 ns | 150 ns | 3.56 ns | 0.89× | 42.1× |
| Property deletion | `delete o.a` | 133 ns | 158 ns | 83.3 ns | 1.18× | 1.89× |
| in operator | `key in o` | 31.9 ns | 95.9 ns | 6.76 ns | 3.01× | 14.2× |
| Getter | `o.value — get value()` | 33.2 ns | 140 ns | 6.31 ns | 4.22× | 22.2× |
| Inherited method call | `o.m() — 3 prototypes up` | 33.2 ns | 120 ns | 0.63 ns | 3.62× | 191× |
| Object destructuring | `const { x, y } = o` | 35.7 ns | 196 ns | 0.56 ns | 5.49× | 352× |
| Object spread | `{ ...o } — 4 properties` | 297 ns | 230 ns | 8.06 ns | 0.78× | 28.6× |
| Object.keys | `Object.keys(o) — 8 properties` | 490 ns | 157 ns | 5.33 ns | 0.32× | 29.4× |
| Object.fromEntries | `Object.fromEntries(entries) — 8 entries` | 735 ns | 492 ns | 272 ns | 0.67× | 1.81× |
| Proxy get trap | `proxy.x` | 52.5 ns | 156 ns | 12.1 ns | 2.97× | 12.9× |

### Arrays

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Array literal creation | `[i, i + 1, i + 2]` | 102 ns | 212 ns | 4.55 ns | 2.08× | 46.6× |
| Indexed read | `a[i & 1023]` | 17.6 ns | 68.9 ns | 0.35 ns | 3.92× | 197× |
| Indexed write | `a[i & 1023] = i` | 14.0 ns | 52.2 ns | 0.38 ns | 3.73× | 136× |
| push and pop | `a.push(i); a.pop()` | 48.5 ns | 141 ns | 4.80 ns | 2.91× | 29.4× |
| Append to a growing array | `a.push(i) — up to 1,024 elements` | 30.3 ns | 108 ns | 1.72 ns | 3.56× | 62.8× |
| for...of | `for (const v of a) — 1,000 elements` | 16.41 µs | 47.04 µs | 332 ns | 2.87× | 142× |
| forEach | `a.forEach(f) — 1,000 elements` | 23.13 µs | 66.98 µs | 6.76 µs | 2.90× | 9.91× |
| map | `a.map(f) — 1,000 elements` | 30.63 µs | 80.00 µs | 1.46 µs | 2.61× | 54.6× |
| filter | `a.filter(f) — 1,000 elements` | 28.18 µs | 77.53 µs | 1.06 µs | 2.75× | 73.1× |
| reduce | `a.reduce(f, 0) — 1,000 elements` | 20.16 µs | 48.46 µs | 290 ns | 2.40× | 167× |
| sort | `a.slice().sort((x, y) => x - y) — 1,000 numbers` | 176.78 µs | 543.48 µs | 58.19 µs | 3.07× | 9.34× |
| indexOf | `a.indexOf(999) — 1,000 elements` | 1.89 µs | 3.64 µs | 84.9 ns | 1.93× | 42.8× |
| Spread copy | `[...a] — 1,000 elements` | 9.56 µs | 10.18 µs | 82.3 ns | 1.07× | 124× |
| Array destructuring | `[x, y] = [y, x]` | 219 ns | 370 ns | 0.27 ns | 1.69× | 1,359× |

### Strings

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Concatenation | `s += 'ab' — up to 2 KB` | 62.3 ns | 107 ns | 2.18 ns | 1.71× | 48.9× |
| Template literal | `` `id-${i}-${k}` `` | 150 ns | 338 ns | 8.92 ns | 2.25× | 37.8× |
| charCodeAt | `s.charCodeAt(i & 1023)` | 29.3 ns | 93.5 ns | 0.96 ns | 3.19× | 97.7× |
| slice | `s.slice(k, k + 16)` | 75.9 ns | 186 ns | 2.47 ns | 2.44× | 75.0× |
| indexOf | `s.indexOf(needle, k) — 1,006 characters` | 841 ns | 420 ns | 267 ns | 0.50× | 1.58× |
| split and join | `line.split(',').join(';') — 8 fields` | 866 ns | 569 ns | 72.0 ns | 0.66× | 7.90× |
| toUpperCase | `s.toUpperCase() — 16 characters` | 104 ns | 171 ns | 25.9 ns | 1.64× | 6.63× |
| replace, string pattern | `s.replace('o', '0')` | 135 ns | 221 ns | 20.4 ns | 1.64× | 10.9× |
| Spread into characters | `[...s] — 16 characters` | 1.11 µs | 442 ns | 35.3 ns | 0.40× | 12.5× |

### RegExp

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| test | `/^[a-z]+\d+$/.test(id)` | 158 ns | 347 ns | 10.7 ns | 2.20× | 32.4× |
| exec with captures | `/(\d{4})-(\d{2})-(\d{2})/.exec(date)` | 363 ns | 510 ns | 35.6 ns | 1.40× | 14.3× |
| Global replace | `s.replace(/a/g, 'A') — 100 characters` | 910 ns | 2.21 µs | 95.9 ns | 2.42× | 23.0× |

### Classes

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Instance creation | `new Point(i, i)` | 141 ns | 217 ns | 3.22 ns | 1.53× | 67.2× |
| Subclass instance creation | `new Point3(i, i, i) — calls super()` | 223 ns | 569 ns | 3.65 ns | 2.55× | 156× |
| Method call | `p.sum()` | 39.6 ns | 139 ns | 0.56 ns | 3.51× | 248× |
| Private field | `++this.#count` | 36.7 ns | 141 ns | 0.76 ns | 3.83× | 186× |
| instanceof | `o instanceof Point` | 31.2 ns | 106 ns | 1.56 ns | 3.39× | 67.8× |

### Collections

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Map set and get | `m.set(k, i); m.get(j) — integer keys` | 61.8 ns | 227 ns | 6.88 ns | 3.67× | 32.9× |
| Map get, string keys | `m.get(key)` | 38.4 ns | 131 ns | 3.67 ns | 3.42× | 35.7× |
| Set add and has | `set.add(k); set.has(j)` | 60.6 ns | 206 ns | 7.18 ns | 3.40× | 28.7× |
| Map iteration | `for (const [k, v] of m) — 1,000 entries` | 214.14 µs | 278.93 µs | 5.49 µs | 1.30× | 50.8× |
| Set from an array | `new Set(a) — 1,000 elements` | 54.05 µs | 19.36 µs | 9.31 µs | 0.36× | 2.08× |
| Spread a Set | `[...set] — 1,000 values` | 14.37 µs | 11.27 µs | 802 ns | 0.78× | 14.1× |
| Map.groupBy | `Map.groupBy(a, f) — 1,000 elements` | 43.31 µs | 61.88 µs | 11.71 µs | 1.43× | 5.28× |

### Control flow

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Generator | `for (const v of gen()) — per value` | 28.3 ns | 122 ns | 8.33 ns | 4.31× | 14.7× |
| switch on strings | `switch (s) { case 'a': … }` | 51.0 ns | 178 ns | 1.07 ns | 3.48× | 166× |
| try/catch, no throw | `try { … } catch (e) { … }` | 16.1 ns | 80.8 ns | 0.26 ns | 5.02× | 305× |
| throw and catch an Error | `throw new Error('boom')` | 1000 ns | 551 ns | 606 ns | 0.55× | 0.91× |

### JSON

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| JSON.stringify | `JSON.stringify(o) — 5 fields` | 1.36 µs | 652 ns | 72.8 ns | 0.48× | 8.96× |
| JSON.parse | `JSON.parse(s) — 73 characters` | 1.41 µs | 612 ns | 227 ns | 0.43× | 2.69× |

### Typed arrays

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Float64Array read and write | `f[k] = f[j] * 0.5 + i` | 36.2 ns | 134 ns | 0.55 ns | 3.69× | 243× |
| Uint8Array read and write | `u[k] = (u[j] + i) & 255` | 28.8 ns | 117 ns | 0.49 ns | 4.06× | 237× |

### Dates

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Date.now() | `Date.now()` | 23.1 ns | 69.3 ns | 23.6 ns | 3.00× | 2.94× |
| Date construction | `new Date(ms).getUTCDay()` | 137 ns | 152 ns | 43.3 ns | 1.11× | 3.50× |
| Date formatting | `new Date(ms).toISOString()` | 371 ns | 297 ns | 344 ns | 0.80× | 0.86× |

### Async

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| await a value | `await i` | 725 ns | 107 ns | 16.4 ns | 0.15× | 6.49× |
| Promise.then | `p = p.then(f) — per reaction` | 650 ns | 347 ns | 11.9 ns | 0.53× | 29.2× |

### Eval

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Indirect eval | `(0, eval)('1 + 2 * 3')` | 1.61 µs | 2.81 µs | 170 ns | 1.75× | 16.5× |

### Variation

How far the measurements of one operation lie apart, summarized over all 84 operations:

- **Within a run:** the spread of the five samples, (max − min) ÷ median.
- **Between runs:** the largest of the three per-run medians divided by the smallest, minus 1.

| Engine | Within a run, median | Between runs, median | Between runs, largest |
|---|--:|--:|---|
| QuickJS | 2.5% | 2.4% | 8.0% (Arrays / Array destructuring) |
| qjs4j | 2.0% | 11.3% | 36.3% (Numbers / Number to string) |
| V8 (Javet) | 3.0% | 6.2% | 1384.8% (Arrays / for...of) |

The median between-run spread ranged from 2.4% to 11.3% across the engines. For qjs4j,
the largest spread was 36.3% for `String(i)`. Small timing differences can fall within this variation.

The largest spread overall came from V8 iterating over an array with `for...of`. The three rounds
took 328 ns, 332 ns and 4.87 µs per array. The table reports the median of 332 ns.

We also ran the same comparison with one JVM for all three rounds. Each ratio below is
the geometric mean across all 84 operations. The last column shows qjs4j's median spread
between rounds.

| JVM lifetime | qjs4j ÷ QuickJS | qjs4j ÷ V8 | QuickJS ÷ V8 | qjs4j spread |
|---|--:|--:|--:|--:|
| One round | 1.98× | 31.3× | 15.8× | 11.3% |
| Three rounds | 2.09× | 33.1× | 15.9× | 10.7% |

Each round creates a new JavaScript runtime. When the JVM stays open, HotSpot can reuse
compiled code and execution profiles from earlier rounds. The main tables use separate JVMs
so each round starts with its own compilation profile. The one-minute load average ranged from
5.1 to 40.6 in the shared JVM run. System load and JVM lifetime both varied between the two
comparisons.

## Analysis

**Tight loops.** One loop iteration took 14.4 ns in QuickJS, 43.9 ns in qjs4j and 0.27 ns in V8.
A property read on objects of one shape took 19.8 ns, 77.5 ns and 0.45 ns, respectively.
Each timing includes the loop around the operation.

**Iteration.** Reading one value from a generator in a `for...of` loop took
28.3 ns in QuickJS, 122 ns in qjs4j and 8.33 ns in V8. Iterating over an array of 1,000 elements
took 16.41 µs in QuickJS, 47.04 µs in qjs4j and 332 ns in V8 for the whole array.

**Method calls.** Calling `calc.add(i)` took 30.6 ns in QuickJS, 92.7 ns in qjs4j and 4.44 ns in V8.
Calling a method inherited through three prototypes took 33.2 ns, 120 ns and 0.63 ns, respectively.

**Private fields.** Each call to `counter.increment()` reads, increments and writes `this.#count`.
The loop took 36.7 ns in QuickJS, 141 ns in qjs4j and 0.76 ns in V8 per call.

**Function calls.** Computing `fib(20)` recursively took 366.30 µs in QuickJS, 1.57 ms in qjs4j
and 45.62 µs in V8. Each evaluation made 21,891 calls to `fib`.

**Allocation.** Creating a closure took 169 ns in QuickJS, 142 ns in qjs4j and 5.12 ns in V8.
Creating an object literal took 115 ns, 95.4 ns and 3.00 ns, respectively.

**Built-ins.** Parsing a 73-character JSON string took 1.41 µs in QuickJS, 612 ns in qjs4j and 227 ns in V8.
Formatting a date as an ISO string took 371 ns, 297 ns and 344 ns, respectively.

### qjs4j compared with QuickJS

qjs4j recorded a lower median than QuickJS on these 17 operations.

| Operation | qjs4j ÷ QuickJS |
|---|--:|
| await a value | 0.15× |
| Object.keys | 0.32× |
| Set from an array | 0.36× |
| Spread into characters | 0.40× |
| JSON.parse | 0.43× |
| JSON.stringify | 0.48× |
| Strings / indexOf | 0.50× |
| Promise.then | 0.53× |
| throw and catch an Error | 0.55× |
| split and join | 0.66× |
| Object.fromEntries | 0.67× |
| Object spread | 0.78× |
| Spread a Set | 0.78× |
| Date formatting | 0.80× |
| Object literal creation | 0.83× |
| Closure creation | 0.84× |
| Property addition | 0.89× |

### qjs4j and QuickJS compared with V8

qjs4j recorded lower medians than V8 when formatting a date and when throwing and catching
an error. QuickJS recorded a lower median than V8 on `Date.now()`. The table shows the six
lowest qjs4j-to-V8 time ratios.

| Operation | qjs4j ÷ V8 |
|---|--:|
| Date formatting | 0.86× |
| throw and catch an Error | 0.91× |
| Strings / indexOf | 1.58× |
| Object.fromEntries | 1.81× |
| Property deletion | 1.89× |
| Set from an array | 2.08× |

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
against the JDK 17 run from this series.

| JDK | qjs4j time relative to JDK 17, geometric mean | Operations faster than on JDK 17 |
|---|--:|--:|
| Corretto 17.0.16 | 1.00 | — |
| Corretto 21.0.9 | 1.10 | 13 of 84 |
| Corretto 25.0.1 | 1.04 | 24 of 84 |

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
