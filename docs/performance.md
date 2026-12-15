# Performance

We measured 84 JavaScript operations in QuickJS, qjs4j and V8 through Javet on 15 December 2026.
All three engines ran the same benchmark script. The [test environment](#test-environment) lists
the engine versions, and [Reproducing](#reproducing) gives the commands for both JVM configurations.

## Summary

| Comparison | Geometric mean of time ratios | Range | Left side faster in |
|---|--:|--:|--:|
| qjs4j ÷ QuickJS | **1.63×** | 0.13× – 3.61× | 19 of 84 |
| qjs4j ÷ V8 | **25.8×** | 0.65× – 1,202× | 2 of 84 |
| QuickJS ÷ V8 | **15.8×** | 0.99× – 801× | 1 of 84 |

Each ratio divides the first engine's time by the second engine's time for the same operation.
The geometric mean gives all 84 operations equal weight. For example, qjs4j took
0.46× QuickJS's time to parse JSON and 2.34× its time for a loop iteration.

## Test environment

| Item | Value |
|---|---|
| Date | 2026-12-15 |
| Machine | MacBook Pro (Mac16,5), Apple M4 Max, 16 cores (12 performance, 4 efficiency), 64 GB memory |
| Operating system | macOS 27.2.1 (build 26B131), arm64 |
| Power | AC power, Low Power Mode off |
| System load | Shared desktop. The 1-minute load average sampled every 30 seconds ranged from 20.1 to 44.8 during the measurements with a fresh JVM per round. |

| Engine | Version | Configuration |
|---|---|---|
| qjs4j | 0.3.0 development build from `57379b39` with local changes | Default `JSRuntime` and `JSContext`. Amazon Corretto 17.0.16 (OpenJDK 64-Bit Server VM 17.0.16+8-LTS), `-Xmx2g -Xss8m`, default G1 garbage collector and tiered JIT compilation. |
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
   engine and every run. All 84 verification checksums agreed across all nine engine runs.
3. **Calibrate.** `n` grows until one run takes at least 20 ms. It is then scaled so that a run
   takes about 100 ms.
4. **Warm up.** Runs repeat for 500 ms to give V8 and HotSpot time to compile hot code, then the
   harness calibrates `n` again.
5. **Measure.** Five timed runs follow; the run reports the median time per operation.

The whole procedure ran **three times** in the same order (QuickJS, qjs4j, V8). Each round
started a fresh QuickJS process and a fresh JVM for qjs4j and V8. The tables report the
median of the three per-round medians. We also [compared the two JVM configurations](#variation)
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
| Loop iteration | `for (let i = 0; i < n; i++)` | 14.8 ns | 34.8 ns | 0.27 ns | 2.34× | 127× |
| Integer arithmetic | `(s + (i * 31 ^ i >> 3)) \| 0` | 19.6 ns | 59.8 ns | 0.29 ns | 3.06× | 206× |
| Floating-point arithmetic | `x = x * 0.999 + i * 0.001` | 23.4 ns | 43.6 ns | 1.46 ns | 1.87× | 29.8× |
| Math functions | `Math.floor(Math.sqrt(i))` | 34.7 ns | 120 ns | 0.61 ns | 3.45× | 196× |
| BigInt arithmetic | `b = (b * 3n + 1n) % 1000003n` | 21.7 ns | 49.0 ns | 5.28 ns | 2.26× | 9.27× |
| Number to string | `String(i)` | 56.1 ns | 90.0 ns | 11.3 ns | 1.60× | 7.99× |
| String to number | `parseInt('12345', 10)` | 58.8 ns | 111 ns | 4.87 ns | 1.89× | 22.8× |
| Number formatting | `x.toFixed(2)` | 84.1 ns | 133 ns | 43.2 ns | 1.58× | 3.08× |

### Functions

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Global variable read and write | `g = (g + i) \| 0` | 15.5 ns | 50.9 ns | 6.82 ns | 3.29× | 7.46× |
| Closure variable read and write | `c = (c + i) \| 0` | 15.6 ns | 38.0 ns | 6.88 ns | 2.43× | 5.52× |
| Function call | `add(s, i)` | 24.0 ns | 63.1 ns | 4.83 ns | 2.63× | 13.1× |
| Method call | `calc.add(i)` | 30.9 ns | 74.7 ns | 4.83 ns | 2.41× | 15.5× |
| Closure creation | `holder[k] = () => i` | 175 ns | 169 ns | 5.20 ns | 0.97× | 32.5× |
| Recursive calls, fib(20) | `fib(20) — 21,891 calls` | 370.79 µs | 277.93 µs | 46.51 µs | 0.75× | 5.98× |
| Function.prototype.call | `add.call(null, s, i)` | 35.2 ns | 82.5 ns | 7.76 ns | 2.35× | 10.6× |
| Rest parameters | `count(i, i, i)` | 109 ns | 158 ns | 0.32 ns | 1.45× | 495× |
| Spread arguments | `add(...pair)` | 309 ns | 299 ns | 8.00 ns | 0.97× | 37.3× |

### Objects

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Object literal creation | `{ x: i, y: i }` | 116 ns | 79.8 ns | 3.10 ns | 0.69× | 25.7× |
| Property read | `o.x — one shape` | 20.2 ns | 72.8 ns | 0.49 ns | 3.61× | 150× |
| Property read, four shapes | `o.x — four shapes` | 19.6 ns | 67.2 ns | 0.79 ns | 3.43× | 84.6× |
| Property write | `o.y = i` | 16.5 ns | 56.9 ns | 0.56 ns | 3.44× | 102× |
| Computed property read | `o[key]` | 32.5 ns | 94.0 ns | 5.88 ns | 2.89× | 16.0× |
| Property addition | `o = {}; o.a = i; o.b = i; o.c = i` | 170 ns | 139 ns | 3.61 ns | 0.82× | 38.4× |
| Property deletion | `delete o.a` | 138 ns | 147 ns | 83.2 ns | 1.07× | 1.77× |
| in operator | `key in o` | 32.5 ns | 92.5 ns | 6.60 ns | 2.85× | 14.0× |
| Getter | `o.value — get value()` | 33.7 ns | 100.0 ns | 6.23 ns | 2.96× | 16.0× |
| Inherited method call | `o.m() — 3 prototypes up` | 40.7 ns | 105 ns | 0.64 ns | 2.58× | 166× |
| Object destructuring | `const { x, y } = o` | 37.5 ns | 110 ns | 0.54 ns | 2.93× | 202× |
| Object spread | `{ ...o } — 4 properties` | 301 ns | 212 ns | 8.27 ns | 0.71× | 25.7× |
| Object.keys | `Object.keys(o) — 8 properties` | 486 ns | 159 ns | 5.35 ns | 0.33× | 29.8× |
| Object.fromEntries | `Object.fromEntries(entries) — 8 entries` | 732 ns | 341 ns | 276 ns | 0.47× | 1.24× |
| Proxy get trap | `proxy.x` | 54.1 ns | 148 ns | 12.1 ns | 2.74× | 12.2× |

### Arrays

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Array literal creation | `[i, i + 1, i + 2]` | 102 ns | 175 ns | 4.55 ns | 1.71× | 38.5× |
| Indexed read | `a[i & 1023]` | 18.5 ns | 60.0 ns | 0.36 ns | 3.23× | 169× |
| Indexed write | `a[i & 1023] = i` | 14.4 ns | 43.3 ns | 0.38 ns | 3.01× | 113× |
| push and pop | `a.push(i); a.pop()` | 50.0 ns | 128 ns | 4.83 ns | 2.57× | 26.6× |
| Append to a growing array | `a.push(i) — up to 1,024 elements` | 31.2 ns | 95.0 ns | 1.75 ns | 3.04× | 54.3× |
| for...of | `for (const v of a) — 1,000 elements` | 16.71 µs | 38.36 µs | 335 ns | 2.30× | 115× |
| forEach | `a.forEach(f) — 1,000 elements` | 23.35 µs | 60.59 µs | 6.88 µs | 2.59× | 8.80× |
| map | `a.map(f) — 1,000 elements` | 31.19 µs | 72.52 µs | 1.48 µs | 2.32× | 48.8× |
| filter | `a.filter(f) — 1,000 elements` | 28.75 µs | 75.04 µs | 1.05 µs | 2.61× | 71.4× |
| reduce | `a.reduce(f, 0) — 1,000 elements` | 20.42 µs | 44.61 µs | 293 ns | 2.19× | 152× |
| sort | `a.slice().sort((x, y) => x - y) — 1,000 numbers` | 179.21 µs | 500.00 µs | 60.00 µs | 2.79× | 8.33× |
| indexOf | `a.indexOf(999) — 1,000 elements` | 1.92 µs | 3.75 µs | 84.1 ns | 1.96× | 44.6× |
| Spread copy | `[...a] — 1,000 elements` | 9.60 µs | 10.50 µs | 80.9 ns | 1.09× | 130× |
| Array destructuring | `[x, y] = [y, x]` | 219 ns | 328 ns | 0.27 ns | 1.50× | 1,202× |

### Strings

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Concatenation | `s += 'ab' — up to 2 KB` | 63.0 ns | 93.1 ns | 2.21 ns | 1.48× | 42.1× |
| Template literal | `` `id-${i}-${k}` `` | 152 ns | 175 ns | 9.10 ns | 1.15× | 19.2× |
| charCodeAt | `s.charCodeAt(i & 1023)` | 29.7 ns | 86.6 ns | 1.03 ns | 2.92× | 84.1× |
| slice | `s.slice(k, k + 16)` | 77.5 ns | 167 ns | 2.57 ns | 2.16× | 64.9× |
| indexOf | `s.indexOf(needle, k) — 1,006 characters` | 858 ns | 438 ns | 272 ns | 0.51× | 1.61× |
| split and join | `line.split(',').join(';') — 8 fields` | 884 ns | 567 ns | 73.5 ns | 0.64× | 7.71× |
| toUpperCase | `s.toUpperCase() — 16 characters` | 107 ns | 162 ns | 26.0 ns | 1.52× | 6.25× |
| replace, string pattern | `s.replace('o', '0')` | 137 ns | 208 ns | 20.4 ns | 1.52× | 10.2× |
| Spread into characters | `[...s] — 16 characters` | 1.10 µs | 436 ns | 35.5 ns | 0.40× | 12.3× |

### RegExp

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| test | `/^[a-z]+\d+$/.test(id)` | 160 ns | 347 ns | 10.8 ns | 2.17× | 32.1× |
| exec with captures | `/(\d{4})-(\d{2})-(\d{2})/.exec(date)` | 367 ns | 525 ns | 36.6 ns | 1.43× | 14.3× |
| Global replace | `s.replace(/a/g, 'A') — 100 characters` | 900 ns | 2.27 µs | 96.0 ns | 2.53× | 23.7× |

### Classes

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Instance creation | `new Point(i, i)` | 142 ns | 206 ns | 3.57 ns | 1.45× | 57.8× |
| Subclass instance creation | `new Point3(i, i, i) — calls super()` | 227 ns | 525 ns | 3.76 ns | 2.31× | 139× |
| Method call | `p.sum()` | 41.6 ns | 111 ns | 0.57 ns | 2.67× | 195× |
| Private field | `++this.#count` | 37.9 ns | 127 ns | 0.77 ns | 3.36× | 166× |
| instanceof | `o instanceof Point` | 31.2 ns | 99.0 ns | 1.56 ns | 3.17× | 63.4× |

### Collections

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Map set and get | `m.set(k, i); m.get(j) — integer keys` | 63.8 ns | 208 ns | 6.81 ns | 3.27× | 30.6× |
| Map get, string keys | `m.get(key)` | 39.2 ns | 123 ns | 3.75 ns | 3.13× | 32.7× |
| Set add and has | `set.add(k); set.has(j)` | 61.8 ns | 198 ns | 7.40 ns | 3.20× | 26.7× |
| Map iteration | `for (const [k, v] of m) — 1,000 entries` | 214.44 µs | 266.49 µs | 5.54 µs | 1.24× | 48.1× |
| Set from an array | `new Set(a) — 1,000 elements` | 54.99 µs | 17.38 µs | 11.62 µs | 0.32× | 1.50× |
| Spread a Set | `[...set] — 1,000 values` | 14.81 µs | 11.62 µs | 924 ns | 0.78× | 12.6× |
| Map.groupBy | `Map.groupBy(a, f) — 1,000 elements` | 44.56 µs | 69.96 µs | 11.50 µs | 1.57× | 6.08× |

### Control flow

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Generator | `for (const v of gen()) — per value` | 28.7 ns | 61.8 ns | 8.41 ns | 2.15× | 7.35× |
| switch on strings | `switch (s) { case 'a': … }` | 52.5 ns | 159 ns | 1.08 ns | 3.03× | 147× |
| try/catch, no throw | `try { … } catch (e) { … }` | 16.5 ns | 30.9 ns | 0.27 ns | 1.87× | 114× |
| throw and catch an Error | `throw new Error('boom')` | 1.02 µs | 407 ns | 624 ns | 0.40× | 0.65× |

### JSON

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| JSON.stringify | `JSON.stringify(o) — 5 fields` | 1.39 µs | 665 ns | 75.0 ns | 0.48× | 8.87× |
| JSON.parse | `JSON.parse(s) — 73 characters` | 1.41 µs | 644 ns | 233 ns | 0.46× | 2.76× |

### Typed arrays

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Float64Array read and write | `f[k] = f[j] * 0.5 + i` | 37.4 ns | 104 ns | 0.56 ns | 2.79× | 187× |
| Uint8Array read and write | `u[k] = (u[j] + i) & 255` | 29.6 ns | 94.3 ns | 0.49 ns | 3.19× | 193× |

### Dates

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Date.now() | `Date.now()` | 23.8 ns | 68.2 ns | 24.0 ns | 2.86× | 2.84× |
| Date construction | `new Date(ms).getUTCDay()` | 139 ns | 146 ns | 43.6 ns | 1.05× | 3.33× |
| Date formatting | `new Date(ms).toISOString()` | 380 ns | 294 ns | 353 ns | 0.77× | 0.83× |

### Async

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| await a value | `await i` | 731 ns | 92.5 ns | 17.0 ns | 0.13× | 5.45× |
| Promise.then | `p = p.then(f) — per reaction` | 650 ns | 350 ns | 13.4 ns | 0.54× | 26.1× |

### Eval

| Operation | Code | QuickJS | qjs4j | V8 (Javet) | qjs4j ÷ QuickJS | qjs4j ÷ V8 |
|---|---|--:|--:|--:|--:|--:|
| Indirect eval | `(0, eval)('1 + 2 * 3')` | 1.61 µs | 2.83 µs | 173 ns | 1.76× | 16.3× |

### Variation

How far the measurements of one operation lie apart, summarized over all 84 operations:

- **Within a run:** the spread of the five samples, (max − min) ÷ median.
- **Between runs:** the largest of the three per-run medians divided by the smallest, minus 1.

| Engine | Within a run, median | Between runs, median | Between runs, largest |
|---|--:|--:|---|
| QuickJS | 3.0% | 5.7% | 63.2% (Collections / Map get, string keys) |
| qjs4j | 2.0% | 10.0% | 71.6% (Numbers / Integer arithmetic) |
| V8 (Javet) | 3.0% | 3.3% | 57.1% (Classes / Subclass instance creation) |

The median between-run spread ranged from 3.3% to 10.0% across the engines. For qjs4j,
the widest spread was 71.6% for **Integer arithmetic**. Its round medians ranged from
51.51 ns to 88.37 ns, with a median of 59.84 ns across the three rounds.

V8 varied most on **Subclass instance creation**. Its three round medians were 3.76 ns, 3.76 ns and 5.90 ns.
The table reports the median of 3.76 ns.

We compared the three fresh-JVM rounds with three rounds in a single JVM.
Each ratio below is the geometric mean across all 84 operations. The last column shows
qjs4j's median spread between rounds.

| JVM lifetime | qjs4j ÷ QuickJS | qjs4j ÷ V8 | QuickJS ÷ V8 | qjs4j spread |
|---|--:|--:|--:|--:|
| One round | 1.63× | 25.8× | 15.8× | 10.0% |
| Three rounds | 1.71× | 27.1× | 15.8× | 7.2% |

Each round creates a new JavaScript runtime. When the JVM stays open, HotSpot can reuse
compiled code and execution profiles from earlier rounds. The main tables use separate JVMs
so each round starts with its own compilation profile. The one-minute load average ranged from
23.0 to 41.4 in the shared JVM run. QuickJS ran in a separate process in both configurations.
Its median spread between rounds was 5.7% in the main comparison and 5.0% in the shared JVM
comparison. The two sets of runs also differed in system load, so we cannot attribute
the differences in timing to JVM lifetime alone.

## Analysis

**Tight loops.** One loop iteration took 14.8 ns in QuickJS, 34.8 ns in qjs4j and 0.27 ns in V8.
The measurements include the loop around each operation.

**Property reads.** The loop read `objects[i & 7].x` from eight objects with the same shape.
An iteration took 20.2 ns in QuickJS, 72.8 ns in qjs4j and 0.49 ns in V8.
With four different shapes, the loop read `objects[i & 3].x` and took
19.6 ns, 67.2 ns and 0.79 ns, respectively.
The four-shape read took 3.43× as long in qjs4j as in QuickJS.

**Getters.** Reading `o.value` through a getter took 33.7 ns in QuickJS, 100.0 ns in qjs4j and 6.23 ns in V8.
The getter returns `this.v` from one of four objects selected by the loop index.

**Number to string.** The loop calls `String(i)` on successive integers and adds each string's
length to a running total. An iteration took 56.1 ns in QuickJS, 90.0 ns in qjs4j and 11.3 ns in V8.
The template literal with two integer substitutions took 152 ns, 175 ns and 9.10 ns, respectively.

**Number formatting.** Each iteration called `(i * 0.37).toFixed(2)` and added the length of the
resulting string to a running total. It took 84.1 ns in QuickJS, 133 ns in qjs4j and 43.2 ns in V8.
qjs4j took 1.58× QuickJS's time.

**Integer arithmetic.** Each iteration combined a multiplication, a signed right shift
and a bitwise XOR with a running sum. The loop took 19.6 ns in QuickJS, 59.8 ns in qjs4j and 0.29 ns in V8
per iteration.

**BigInt arithmetic.** The loop multiplied a BigInt by three, added one and took the remainder
modulo 1,000,003. An iteration took 21.7 ns in QuickJS, 49.0 ns in qjs4j and 5.28 ns in V8.

**Object.fromEntries.** Creating an object from eight key-value pairs took
732 ns in QuickJS, 341 ns in qjs4j and 276 ns in V8 per object.

**Object destructuring.** Binding `x` and `y` with `const { x, y } = objects[i & 7]` took
37.5 ns in QuickJS, 110 ns in qjs4j and 0.54 ns in V8 per object.

**Iteration.** A `for...of` loop summed consecutive integers from a generator.
Each yielded value took 28.7 ns in QuickJS, 61.8 ns in qjs4j and 8.41 ns in V8, including the loop and the addition.
Iterating over all 1,000 elements of an array took 16.71 µs, 38.36 µs and 335 ns, respectively.

**Method calls.** Calling `calc.add(i)` took 30.9 ns in QuickJS, 74.7 ns in qjs4j and 4.83 ns in V8.
Calling a method inherited through three prototypes took 40.7 ns, 105 ns and 0.64 ns, respectively.

**Private fields.** Each call to `counter.increment()` reads, increments and writes `this.#count`.
The loop took 37.9 ns in QuickJS, 127 ns in qjs4j and 0.77 ns in V8 per call.

**Function calls.** Computing `fib(20)` recursively took 370.79 µs in QuickJS, 277.93 µs in qjs4j
and 46.51 µs in V8. Each evaluation made 21,891 calls to `fib`. The loop calling
`add(s, i)` took 24.0 ns in QuickJS, 63.1 ns in qjs4j and 4.83 ns in V8 per iteration.
In the shared JVM, the same loop took 79.2 ns per iteration in qjs4j.
Calling the same function through `add.call(null, s, i)` took 35.2 ns in QuickJS, 82.5 ns in qjs4j and 7.76 ns in V8
in the main comparison.

**Exception handling.** In a `try` block, the loop added two integers and converted the sum to
a 32-bit integer. With no exception, an iteration took 16.5 ns in QuickJS, 30.9 ns in qjs4j and 0.27 ns in V8.
Creating, throwing and catching an `Error` and reading its message length took
1.02 µs, 407 ns and 624 ns, respectively.

**Allocation.** Creating a closure took 175 ns in QuickJS, 169 ns in qjs4j and 5.20 ns in V8.
Creating an object literal took 116 ns, 79.8 ns and 3.10 ns, respectively.

**Built-ins.** Parsing a 73-character JSON string took 1.41 µs in QuickJS, 644 ns in qjs4j and 233 ns in V8.
Formatting a date as an ISO string took 380 ns, 294 ns and 353 ns, respectively.

### qjs4j compared with QuickJS

Reading `o.x` from objects of a single shape had the highest qjs4j-to-QuickJS time ratio.
qjs4j took 72.8 ns per operation, or 3.61× QuickJS's time of 20.2 ns.

qjs4j recorded a lower median than QuickJS on these 19 operations.

| Operation | qjs4j ÷ QuickJS |
|---|--:|
| await a value | 0.13× |
| Set from an array | 0.32× |
| Object.keys | 0.33× |
| Spread into characters | 0.40× |
| throw and catch an Error | 0.40× |
| JSON.parse | 0.46× |
| Object.fromEntries | 0.47× |
| JSON.stringify | 0.48× |
| Strings / indexOf | 0.51× |
| Promise.then | 0.54× |
| split and join | 0.64× |
| Object literal creation | 0.69× |
| Object spread | 0.71× |
| Recursive calls, fib(20) | 0.75× |
| Date formatting | 0.77× |
| Spread a Set | 0.78× |
| Property addition | 0.82× |
| Closure creation | 0.97× |
| Spread arguments | 0.97× |

### qjs4j and QuickJS compared with V8

qjs4j recorded lower medians than V8 for date formatting and for throwing and catching an
error. QuickJS recorded a lower median than V8 for `Date.now()`. The table shows the six
lowest qjs4j-to-V8 time ratios.

| Operation | qjs4j ÷ V8 |
|---|--:|
| throw and catch an Error | 0.65× |
| Date formatting | 0.83× |
| Object.fromEntries | 1.24× |
| Set from an array | 1.50× |
| Strings / indexOf | 1.61× |
| Property deletion | 1.77× |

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

On 15 December 2026 we ran all 84 operations once per JDK on the same build.
Each run started a fresh JVM with `-Xmx2g -Xss8m` and used the qjs4j command-line interpreter
with the same warm-up and five-sample defaults as the three-engine run.
All 84 checksums matched on all three JDKs. The ratios compare the per-operation medians
against the JDK 17 run from this series. The one-minute load average at startup was
34.8 for JDK 17, 29.5 for JDK 21 and 22.1 for JDK 25. With one run per JDK, we cannot separate
the effects of the JDK and the workload on the machine.

| JDK | qjs4j time relative to JDK 17, geometric mean | Operations faster than on JDK 17 |
|---|--:|--:|
| Corretto 17.0.16 | 1.00 | — |
| Corretto 21.0.9 | 1.10 | 12 of 84 |
| Corretto 25.0.1 | 1.09 | 15 of 84 |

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
