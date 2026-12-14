# Performance

We measured 84 JavaScript operations in QuickJS, qjs4j and V8 through Javet on 14 December 2026.
All three engines ran the same benchmark script. The [test environment](#test-environment) lists
the engine versions, and [Reproducing](#reproducing) gives the commands for both JVM configurations.

## Summary

| Comparison | Geometric mean of time ratios | Range | Left side faster in |
|---|--:|--:|--:|
| qjs4j ÷ QuickJS | **1.85×** | 0.15× – 4.61× | 18 of 84 |
| qjs4j ÷ V8 | **29.3×** | 0.65× – 1,306× | 2 of 84 |
| QuickJS ÷ V8 | **15.9×** | 0.99× – 824× | 1 of 84 |

Each ratio divides the first engine's time by the second engine's time for the same operation.
The geometric mean gives all 84 operations equal weight. For example, qjs4j took
0.45× QuickJS's time to parse JSON and 2.76× its time for a loop iteration.

## Test environment

| Item | Value |
|---|---|
| Date | 2026-12-14 |
| Machine | MacBook Pro (Mac16,5), Apple M4 Max, 16 cores (12 performance, 4 efficiency), 64 GB memory |
| Operating system | macOS 27.2.1 (build 26B131), arm64 |
| Power | AC power, Low Power Mode off |
| System load | Shared desktop. The 1-minute load average sampled every 30 seconds ranged from 5.4 to 64.9 during the measurements with a fresh JVM per round. |

| Engine | Version | Configuration |
|---|---|---|
| qjs4j | 0.3.0 development build from `e6aff9ca` with local changes | Default `JSRuntime` and `JSContext`. Amazon Corretto 17.0.16 (OpenJDK 64-Bit Server VM 17.0.16+8-LTS), `-Xmx2g -Xss8m`, default G1 garbage collector and tiered JIT compilation. |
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
   engine and every run. All 84 verification checksums agreed across all 21 engine runs.
3. **Calibrate.** `n` grows until one run takes at least 20 ms. It is then scaled so that a run
   takes about 100 ms.
4. **Warm up.** Runs repeat for 500 ms to give V8 and HotSpot time to compile hot code, then the
   harness calibrates `n` again.
5. **Measure.** Five timed runs follow; the run reports the median time per operation.

The whole procedure ran **seven times** in the same order (QuickJS, qjs4j, V8). Each round
started a fresh QuickJS process and a fresh JVM for qjs4j and V8. The tables report the
median of the seven per-round medians. We also [compared the two JVM configurations](#variation)
by running three additional rounds in one JVM.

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
| Loop iteration | `for (let i = 0; i < n; i++)` | 14.8 ns | 40.8 ns | 0.27 ns | 2.76× | 150× |
| Integer arithmetic | `(s + (i * 31 ^ i >> 3)) \| 0` | 19.4 ns | 89.2 ns | 0.29 ns | 4.61× | 311× |
| Floating-point arithmetic | `x = x * 0.999 + i * 0.001` | 23.7 ns | 68.2 ns | 1.46 ns | 2.87× | 46.5× |
| Math functions | `Math.floor(Math.sqrt(i))` | 35.3 ns | 134 ns | 0.61 ns | 3.78× | 218× |
| BigInt arithmetic | `b = (b * 3n + 1n) % 1000003n` | 21.6 ns | 56.3 ns | 5.25 ns | 2.60× | 10.7× |
| Number to string | `String(i)` | 56.1 ns | 211 ns | 11.2 ns | 3.76× | 18.8× |
| String to number | `parseInt('12345', 10)` | 59.8 ns | 118 ns | 4.85 ns | 1.98× | 24.4× |
| Number formatting | `x.toFixed(2)` | 84.1 ns | 285 ns | 44.1 ns | 3.39× | 6.47× |

### Functions

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Global variable read and write | `g = (g + i) \| 0` | 15.5 ns | 60.0 ns | 6.79 ns | 3.86× | 8.83× |
| Closure variable read and write | `c = (c + i) \| 0` | 15.6 ns | 44.2 ns | 6.82 ns | 2.83× | 6.48× |
| Function call | `add(s, i)` | 24.2 ns | 64.3 ns | 4.83 ns | 2.66× | 13.3× |
| Method call | `calc.add(i)` | 31.2 ns | 77.3 ns | 4.85 ns | 2.47× | 15.9× |
| Closure creation | `holder[k] = () => i` | 173 ns | 141 ns | 5.20 ns | 0.81× | 27.0× |
| Recursive calls, fib(20) | `fib(20) — 21,891 calls` | 375.00 µs | 262.76 µs | 46.51 µs | 0.70× | 5.65× |
| Function.prototype.call | `add.call(null, s, i)` | 35.0 ns | 130 ns | 7.91 ns | 3.71× | 16.4× |
| Rest parameters | `count(i, i, i)` | 112 ns | 161 ns | 0.32 ns | 1.44× | 500× |
| Spread arguments | `add(...pair)` | 312 ns | 323 ns | 8.08 ns | 1.03× | 40.0× |

### Objects

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Object literal creation | `{ x: i, y: i }` | 116 ns | 83.2 ns | 3.10 ns | 0.72× | 26.8× |
| Property read | `o.x — one shape` | 20.2 ns | 77.6 ns | 0.48 ns | 3.84× | 162× |
| Property read, four shapes | `o.x — four shapes` | 19.8 ns | 78.0 ns | 0.83 ns | 3.94× | 94.1× |
| Property write | `o.y = i` | 16.7 ns | 60.6 ns | 0.56 ns | 3.62× | 107× |
| Computed property read | `o[key]` | 32.4 ns | 101 ns | 5.94 ns | 3.10× | 17.0× |
| Property addition | `o = {}; o.a = i; o.b = i; o.c = i` | 169 ns | 150 ns | 3.59 ns | 0.89× | 41.8× |
| Property deletion | `delete o.a` | 137 ns | 164 ns | 82.5 ns | 1.20× | 1.98× |
| in operator | `key in o` | 32.8 ns | 95.6 ns | 6.75 ns | 2.91× | 14.2× |
| Getter | `o.value — get value()` | 33.6 ns | 141 ns | 6.24 ns | 4.19× | 22.5× |
| Inherited method call | `o.m() — 3 prototypes up` | 33.4 ns | 120 ns | 0.64 ns | 3.59× | 187× |
| Object destructuring | `const { x, y } = o` | 36.2 ns | 138 ns | 0.56 ns | 3.82× | 247× |
| Object spread | `{ ...o } — 4 properties` | 303 ns | 227 ns | 8.34 ns | 0.75× | 27.2× |
| Object.keys | `Object.keys(o) — 8 properties` | 500 ns | 162 ns | 5.58 ns | 0.32× | 29.1× |
| Object.fromEntries | `Object.fromEntries(entries) — 8 entries` | 732 ns | 483 ns | 276 ns | 0.66× | 1.75× |
| Proxy get trap | `proxy.x` | 53.0 ns | 165 ns | 12.1 ns | 3.11× | 13.6× |

### Arrays

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Array literal creation | `[i, i + 1, i + 2]` | 103 ns | 196 ns | 4.59 ns | 1.90× | 42.7× |
| Indexed read | `a[i & 1023]` | 18.5 ns | 74.2 ns | 0.36 ns | 4.00× | 205× |
| Indexed write | `a[i & 1023] = i` | 14.3 ns | 46.5 ns | 0.38 ns | 3.24× | 122× |
| push and pop | `a.push(i); a.pop()` | 49.3 ns | 146 ns | 4.87 ns | 2.95× | 29.9× |
| Append to a growing array | `a.push(i) — up to 1,024 elements` | 31.2 ns | 104 ns | 1.77 ns | 3.34× | 59.0× |
| for...of | `for (const v of a) — 1,000 elements` | 16.66 µs | 49.42 µs | 338 ns | 2.97× | 146× |
| forEach | `a.forEach(f) — 1,000 elements` | 23.54 µs | 68.89 µs | 6.88 µs | 2.93× | 10.0× |
| map | `a.map(f) — 1,000 elements` | 31.24 µs | 79.84 µs | 1.51 µs | 2.56× | 52.7× |
| filter | `a.filter(f) — 1,000 elements` | 29.03 µs | 79.05 µs | 1.07 µs | 2.72× | 73.7× |
| reduce | `a.reduce(f, 0) — 1,000 elements` | 20.42 µs | 49.00 µs | 294 ns | 2.40× | 167× |
| sort | `a.slice().sort((x, y) => x - y) — 1,000 numbers` | 178.76 µs | 532.61 µs | 59.24 µs | 2.98× | 8.99× |
| indexOf | `a.indexOf(999) — 1,000 elements` | 1.92 µs | 3.79 µs | 85.7 ns | 1.97× | 44.2× |
| Spread copy | `[...a] — 1,000 elements` | 9.65 µs | 10.51 µs | 84.1 ns | 1.09× | 125× |
| Array destructuring | `[x, y] = [y, x]` | 223 ns | 353 ns | 0.27 ns | 1.59× | 1,306× |

### Strings

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Concatenation | `s += 'ab' — up to 2 KB` | 64.9 ns | 92.9 ns | 2.21 ns | 1.43× | 42.0× |
| Template literal | `` `id-${i}-${k}` `` | 154 ns | 361 ns | 9.15 ns | 2.33× | 39.4× |
| charCodeAt | `s.charCodeAt(i & 1023)` | 30.0 ns | 94.0 ns | 0.97 ns | 3.14× | 97.0× |
| slice | `s.slice(k, k + 16)` | 77.2 ns | 198 ns | 2.52 ns | 2.56× | 78.4× |
| indexOf | `s.indexOf(needle, k) — 1,006 characters` | 850 ns | 424 ns | 273 ns | 0.50× | 1.55× |
| split and join | `line.split(',').join(';') — 8 fields` | 900 ns | 592 ns | 73.6 ns | 0.66× | 8.05× |
| toUpperCase | `s.toUpperCase() — 16 characters` | 105 ns | 170 ns | 25.5 ns | 1.62× | 6.69× |
| replace, string pattern | `s.replace('o', '0')` | 141 ns | 231 ns | 20.2 ns | 1.64× | 11.4× |
| Spread into characters | `[...s] — 16 characters` | 1.15 µs | 485 ns | 35.7 ns | 0.42× | 13.6× |

### RegExp

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| test | `/^[a-z]+\d+$/.test(id)` | 160 ns | 351 ns | 10.9 ns | 2.19× | 32.2× |
| exec with captures | `/(\d{4})-(\d{2})-(\d{2})/.exec(date)` | 366 ns | 536 ns | 36.2 ns | 1.46× | 14.8× |
| Global replace | `s.replace(/a/g, 'A') — 100 characters` | 921 ns | 2.31 µs | 95.0 ns | 2.51× | 24.3× |

### Classes

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Instance creation | `new Point(i, i)` | 143 ns | 213 ns | 3.28 ns | 1.48× | 64.8× |
| Subclass instance creation | `new Point3(i, i, i) — calls super()` | 232 ns | 550 ns | 3.71 ns | 2.37× | 148× |
| Method call | `p.sum()` | 41.2 ns | 121 ns | 0.58 ns | 2.94× | 211× |
| Private field | `++this.#count` | 37.6 ns | 135 ns | 0.77 ns | 3.59× | 176× |
| instanceof | `o instanceof Point` | 31.5 ns | 100 ns | 1.56 ns | 3.17× | 64.0× |

### Collections

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Map set and get | `m.set(k, i); m.get(j) — integer keys` | 63.1 ns | 235 ns | 6.89 ns | 3.73× | 34.1× |
| Map get, string keys | `m.get(key)` | 39.1 ns | 131 ns | 3.67 ns | 3.35× | 35.7× |
| Set add and has | `set.add(k); set.has(j)` | 61.9 ns | 217 ns | 7.18 ns | 3.50× | 30.2× |
| Map iteration | `for (const [k, v] of m) — 1,000 entries` | 216.45 µs | 280.56 µs | 5.48 µs | 1.30× | 51.2× |
| Set from an array | `new Set(a) — 1,000 elements` | 55.37 µs | 21.06 µs | 9.25 µs | 0.38× | 2.28× |
| Spread a Set | `[...set] — 1,000 values` | 14.65 µs | 12.12 µs | 855 ns | 0.83× | 14.2× |
| Map.groupBy | `Map.groupBy(a, f) — 1,000 elements` | 44.18 µs | 68.94 µs | 11.64 µs | 1.56× | 5.92× |

### Control flow

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Generator | `for (const v of gen()) — per value` | 29.0 ns | 122 ns | 8.41 ns | 4.21× | 14.5× |
| switch on strings | `switch (s) { case 'a': … }` | 52.5 ns | 179 ns | 1.08 ns | 3.42× | 166× |
| try/catch, no throw | `try { … } catch (e) { … }` | 16.6 ns | 34.1 ns | 0.27 ns | 2.05× | 124× |
| throw and catch an Error | `throw new Error('boom')` | 1.03 µs | 408 ns | 631 ns | 0.40× | 0.65× |

### JSON

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| JSON.stringify | `JSON.stringify(o) — 5 fields` | 1.39 µs | 689 ns | 75.0 ns | 0.49× | 9.18× |
| JSON.parse | `JSON.parse(s) — 73 characters` | 1.43 µs | 650 ns | 231 ns | 0.45× | 2.81× |

### Typed arrays

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Float64Array read and write | `f[k] = f[j] * 0.5 + i` | 37.3 ns | 120 ns | 0.56 ns | 3.21× | 214× |
| Uint8Array read and write | `u[k] = (u[j] + i) & 255` | 29.4 ns | 119 ns | 0.49 ns | 4.04× | 245× |

### Dates

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Date.now() | `Date.now()` | 23.6 ns | 70.2 ns | 23.8 ns | 2.98× | 2.96× |
| Date construction | `new Date(ms).getUTCDay()` | 139 ns | 153 ns | 43.8 ns | 1.10× | 3.50× |
| Date formatting | `new Date(ms).toISOString()` | 375 ns | 273 ns | 347 ns | 0.73× | 0.79× |

### Async

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| await a value | `await i` | 732 ns | 108 ns | 16.5 ns | 0.15× | 6.52× |
| Promise.then | `p = p.then(f) — per reaction` | 661 ns | 341 ns | 12.9 ns | 0.52× | 26.5× |

### Eval

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Indirect eval | `(0, eval)('1 + 2 * 3')` | 1.62 µs | 2.93 µs | 172 ns | 1.81× | 17.0× |

### Variation

How far the measurements of one operation lie apart, summarized over all 84 operations:

- **Within a run:** the spread of the five samples, (max − min) ÷ median.
- **Between runs:** the largest of the seven per-run medians divided by the smallest, minus 1.

| Engine | Within a run, median | Between runs, median | Between runs, largest |
|---|--:|--:|---|
| QuickJS | 3.0% | 22.1% | 78.0% (Objects / Object literal creation) |
| qjs4j | 3.0% | 36.4% | 145.5% (Objects / Object destructuring) |
| V8 (Javet) | 3.0% | 8.5% | 515.1% (Classes / Private field) |

The median between-run spread ranged from 8.5% to 36.4% across the engines. For qjs4j,
the widest spread was 145.5% for **Object destructuring**. Its round medians ranged from
119.5 ns to 293.3 ns, with a median of 138.0 ns across the seven rounds.

We compared the first three fresh-JVM rounds with three rounds in a single JVM.
Each ratio below is the geometric mean across all 84 operations. The last column shows
qjs4j's median spread between rounds.

| JVM lifetime | qjs4j ÷ QuickJS | qjs4j ÷ V8 | QuickJS ÷ V8 | qjs4j spread |
|---|--:|--:|--:|--:|
| One round | 1.89× | 29.7× | 15.7× | 19.5% |
| Three rounds | 1.95× | 30.8× | 15.8× | 6.1% |

Each round creates a new JavaScript runtime. When the JVM stays open, HotSpot can reuse
compiled code and execution profiles from earlier rounds. The main tables use separate JVMs
so each round starts with its own compilation profile. The one-minute load average ranged from
15.0 to 65.6 in the shared JVM run. System load and JVM lifetime both varied between the two
comparisons.

## Analysis

**Tight loops.** One loop iteration took 14.8 ns in QuickJS, 40.8 ns in qjs4j and 0.27 ns in V8.
A property read on objects of one shape took 20.2 ns, 77.6 ns and 0.48 ns, respectively.
Each timing includes the loop around the operation.

**Getters.** Reading `o.value` through a getter took 33.6 ns in QuickJS, 141 ns in qjs4j and 6.24 ns in V8.

**Integer arithmetic.** Each iteration combined a multiplication, a signed right shift
and a bitwise XOR with a running sum. The loop took 19.4 ns in QuickJS, 89.2 ns in qjs4j and 0.29 ns in V8
per iteration. Its ratio of 4.61× was the largest between qjs4j and QuickJS.

**BigInt arithmetic.** The loop multiplied a BigInt by three, added one and took the remainder
modulo 1,000,003. An iteration took 21.6 ns in QuickJS, 56.3 ns in qjs4j and 5.25 ns in V8.

**Object destructuring.** Binding `x` and `y` with `const { x, y } = objects[i & 7]` took
36.2 ns in QuickJS, 138 ns in qjs4j and 0.56 ns in V8 per object.

**Iteration.** Reading one value from a generator in a `for...of` loop took
29.0 ns in QuickJS, 122 ns in qjs4j and 8.41 ns in V8. Iterating over an array of 1,000 elements
took 16.66 µs in QuickJS, 49.42 µs in qjs4j and 338 ns in V8 for the whole array.

**Method calls.** Calling `calc.add(i)` took 31.2 ns in QuickJS, 77.3 ns in qjs4j and 4.85 ns in V8.
Calling a method inherited through three prototypes took 33.4 ns, 120 ns and 0.64 ns, respectively.

**Private fields.** Each call to `counter.increment()` reads, increments and writes `this.#count`.
The loop took 37.6 ns in QuickJS, 135 ns in qjs4j and 0.77 ns in V8 per call.

**Function calls.** Computing `fib(20)` recursively took 375.00 µs in QuickJS, 262.76 µs in qjs4j
and 46.51 µs in V8. Each evaluation made 21,891 calls to `fib`. The loop calling
`add(s, i)` took 24.2 ns in QuickJS, 64.3 ns in qjs4j and 4.83 ns in V8 per iteration.
In the shared JVM, the same loop took 72.1 ns per iteration in qjs4j.

**Exception handling.** In a `try` block, the loop added two integers and converted the sum to
a 32-bit integer. With no exception, an iteration took 16.6 ns in QuickJS, 34.1 ns in qjs4j and 0.27 ns in V8.
Creating, throwing and catching an `Error` and reading its message length took
1.03 µs, 408 ns and 631 ns, respectively.

**Allocation.** Creating a closure took 173 ns in QuickJS, 141 ns in qjs4j and 5.20 ns in V8.
Creating an object literal took 116 ns, 83.2 ns and 3.10 ns, respectively.

**Built-ins.** Parsing a 73-character JSON string took 1.43 µs in QuickJS, 650 ns in qjs4j and 231 ns in V8.
Formatting a date as an ISO string took 375 ns, 273 ns and 347 ns, respectively.

### qjs4j compared with QuickJS

qjs4j recorded a lower median than QuickJS on these 18 operations.

| Operation | qjs4j ÷ QuickJS |
|---|--:|
| await a value | 0.15× |
| Object.keys | 0.32× |
| Set from an array | 0.38× |
| throw and catch an Error | 0.40× |
| Spread into characters | 0.42× |
| JSON.parse | 0.45× |
| JSON.stringify | 0.49× |
| Strings / indexOf | 0.50× |
| Promise.then | 0.52× |
| Object.fromEntries | 0.66× |
| split and join | 0.66× |
| Recursive calls, fib(20) | 0.70× |
| Object literal creation | 0.72× |
| Date formatting | 0.73× |
| Object spread | 0.75× |
| Closure creation | 0.81× |
| Spread a Set | 0.83× |
| Property addition | 0.89× |

### qjs4j and QuickJS compared with V8

qjs4j recorded lower medians than V8 for date formatting and for throwing and catching an
error. QuickJS recorded a lower median than V8 for `Date.now()`. The table shows the six
lowest qjs4j-to-V8 time ratios.

| Operation | qjs4j ÷ V8 |
|---|--:|
| throw and catch an Error | 0.65× |
| Date formatting | 0.79× |
| Strings / indexOf | 1.55× |
| Object.fromEntries | 1.75× |
| Property deletion | 1.98× |
| Set from an array | 2.28× |

## Reproducing

To repeat the main comparison, use the revisions and JDK listed in the
[test environment](#test-environment). Build the QuickJS executable in a sibling checkout.
Start a separate benchmark process for each round.

```bash
make -C ../quickjs qjs
for round in 1 2 3 4 5 6 7; do
    ./gradlew commonOperationsBenchmark --args="--runs=1 --output=build/reports/performance/round-${round}.md"
done
```

For each operation and engine, take the median of the seven times before dividing the engine
times. We used the runner's unrounded results, so computing ratios from the displayed times
can give slightly different values.

To repeat the comparison that keeps the same JVM for three rounds, run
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

On 14 December 2026 we ran all 84 operations once per JDK on the same build.
Each run started a fresh JVM with `-Xmx2g -Xss8m` and used the qjs4j command-line interpreter
with the same warm-up and five-sample defaults as the three-engine run.
All 84 checksums matched on all three JDKs. The ratios compare the per-operation medians
against the JDK 17 run from this series. The one-minute load average at startup was
45.3 for JDK 17, 31.1 for JDK 21 and 24.6 for JDK 25. With one run per JDK, we cannot separate
the effects of the JDK and the workload on the machine.

| JDK | qjs4j time relative to JDK 17, geometric mean | Operations faster than on JDK 17 |
|---|--:|--:|
| Corretto 17.0.16 | 1.00 | — |
| Corretto 21.0.9 | 1.15 | 5 of 84 |
| Corretto 25.0.1 | 1.09 | 14 of 84 |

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
