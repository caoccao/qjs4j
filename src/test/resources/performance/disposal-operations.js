/*
 * Explicit resource management operations, timed with the harness of common-operations.js.
 *
 * QuickJS has no `using`, so these are not among the operations that compare QuickJS, V8 and
 * qjs4j. docs/performance.md compares two builds of qjs4j with them, running this file through
 * each build's command-line interpreter:
 *   java -cp <classes> com.caoccao.qjs4j.cli.QuickJSInterpreter disposal-operations.js --tsv
 * Node runs it too. The harness below the benchmarks is common-operations.js's, unchanged, with
 * the same options and the same TSV output.
 *
 * Usage:
 *   node disposal-operations.js [--tsv] [--filter=text] [--prewarm-ms=50] [--warmup-ms=500]
 *                               [--sample-ms=100] [--samples=5]
 */

(function (global) {
  'use strict';

  const benchmarks = [];

  function define(group, name, code, factory, isAsync) {
    benchmarks.push({ group, name, code, factory, isAsync: !!isAsync });
  }

  // ---- Explicit resource management

  let disposed = 0;
  const resource = { [Symbol.dispose]() { disposed++; } };
  const asyncResource = { [Symbol.asyncDispose]() { disposed++; } };

  define('Using', 'using, one resource', '{ using r = resource; … }', () => (n) => {
    disposed = 0;
    let s = 0;
    for (let i = 0; i < n; i++) {
      using r = resource;
      s = (s + i) | 0;
    }
    return s + disposed;
  });

  define('Using', 'using, two resources', '{ using a = r1, b = r2; … }', () => (n) => {
    disposed = 0;
    let s = 0;
    for (let i = 0; i < n; i++) {
      using a = resource, b = resource;
      s = (s + i) | 0;
    }
    return s + disposed;
  });

  define('Using', 'using null', '{ using r = null; … }', () => (n) => {
    let s = 0;
    for (let i = 0; i < n; i++) {
      using r = null;
      s = (s + i) | 0;
    }
    return s;
  });

  define('Using', 'using in a function that returns', 'function f(i) { using r = …; return i; }', () => {
    function f(i) {
      using r = resource;
      return i;
    }
    return (n) => {
      disposed = 0;
      let s = 0;
      for (let i = 0; i < n; i++) {
        s = (s + f(i)) | 0;
      }
      return s + disposed;
    };
  });

  define('Using', 'using, block left by a throw', 'try { using r = …; throw e; } catch {}', () => (n) => {
    disposed = 0;
    const error = new Error('x');
    let s = 0;
    for (let i = 0; i < n; i++) {
      try {
        using r = resource;
        throw error;
      } catch (e) {
        s = (s + i) | 0;
      }
    }
    return s + disposed;
  });

  define('Using', 'for (using x of a)', 'for (using x of a) — 100 resources', () => {
    const array = [];
    for (let i = 0; i < 100; i++) {
      array.push(resource);
    }
    return (n) => {
      disposed = 0;
      let s = 0;
      for (let i = 0; i < n; i++) {
        for (using x of array) {
          s = (s + 1) | 0;
        }
      }
      return s + disposed;
    };
  });

  define('Using', 'using in an async function', 'async: { using r = resource; … }', () => async (n) => {
    disposed = 0;
    let s = 0;
    for (let i = 0; i < n; i++) {
      using r = resource;
      s = (s + i) | 0;
    }
    return s + disposed;
  }, true);

  define('Using', 'await using', 'async: { await using r = asyncResource; … }', () => async (n) => {
    disposed = 0;
    let s = 0;
    for (let i = 0; i < n; i++) {
      await using r = asyncResource;
      s = (s + i) | 0;
    }
    return s + disposed;
  }, true);

  define('Using', 'DisposableStack API', 'const st = new DisposableStack(); st.use(r); st.dispose()', () => (n) => {
    disposed = 0;
    for (let i = 0; i < n; i++) {
      const stack = new DisposableStack();
      stack.use(resource);
      stack.dispose();
    }
    return disposed;
  });


  function readConfig() {
    const config = {
      filter: '',
      prewarmMs: 50,
      samples: 5,
      sampleMs: 100,
      tsv: false,
      verifyCount: 64,
      warmupMs: 500,
    };
    const hostConfig = global.benchmarkConfig;
    if (hostConfig && typeof hostConfig === 'object') {
      Object.assign(config, hostConfig);
    }
    let args = [];
    if (typeof global.scriptArgs !== 'undefined') {
      args = Array.from(global.scriptArgs).slice(1);
    } else if (typeof global.process !== 'undefined' && global.process.argv) {
      args = global.process.argv.slice(2);
    }
    for (const arg of args) {
      const match = /^--([a-z-]+)(?:=(.*))?$/.exec(arg);
      if (match === null) {
        throw new Error('Unknown argument ' + arg);
      }
      const key = match[1].replace(/-([a-z])/g, (_, c) => c.toUpperCase());
      if (!(key in config)) {
        throw new Error('Unknown option --' + match[1]);
      }
      const value = match[2];
      if (typeof config[key] === 'boolean') {
        config[key] = value !== 'false';
      } else if (typeof config[key] === 'number') {
        config[key] = Number(value);
      } else {
        config[key] = value;
      }
    }
    return config;
  }

  async function timeRun(benchmark, run, n) {
    const start = Date.now();
    let result = run(n);
    if (benchmark.isAsync) {
      result = await result;
    }
    return { elapsed: Date.now() - start, result };
  }

  async function calibrate(benchmark, run, minimumMs) {
    let n = 1;
    for (;;) {
      const { elapsed } = await timeRun(benchmark, run, n);
      if (elapsed >= minimumMs) {
        return { n, elapsed };
      }
      n *= elapsed < 2 ? 10 : 2;
    }
  }

  function countFor(n, elapsed, targetMs) {
    return Math.max(1, Math.round((n * targetMs) / Math.max(elapsed, 1)));
  }

  async function prewarm(benchmark, config) {
    const run = benchmark.factory();
    const { n, elapsed } = await calibrate(benchmark, run, Math.min(10, config.prewarmMs));
    const count = countFor(n, elapsed, Math.min(10, config.prewarmMs));
    const start = Date.now();
    while (Date.now() - start < config.prewarmMs) {
      await timeRun(benchmark, run, count);
    }
  }

  async function measure(benchmark, config) {
    const run = benchmark.factory();
    const verification = await timeRun(benchmark, run, config.verifyCount);
    let { n, elapsed } = await calibrate(benchmark, run, Math.min(20, config.sampleMs));
    n = countFor(n, elapsed, config.sampleMs);
    const warmupStart = Date.now();
    let last = await timeRun(benchmark, run, n);
    while (Date.now() - warmupStart < config.warmupMs) {
      last = await timeRun(benchmark, run, n);
    }
    n = countFor(n, last.elapsed, config.sampleMs);
    const times = [];
    for (let i = 0; i < config.samples; i++) {
      const sample = await timeRun(benchmark, run, n);
      times.push((sample.elapsed * 1e6) / n);
    }
    times.sort((a, b) => a - b);
    return {
      group: benchmark.group,
      name: benchmark.name,
      code: benchmark.code,
      medianNs: times[times.length >> 1],
      minNs: times[0],
      maxNs: times[times.length - 1],
      checksum: String(verification.result),
    };
  }

  function formatNs(ns) {
    if (ns >= 1e6) {
      return (ns / 1e6).toFixed(2) + ' ms';
    }
    if (ns >= 1e3) {
      return (ns / 1e3).toFixed(2) + ' us';
    }
    return ns.toFixed(ns >= 100 ? 0 : ns >= 10 ? 1 : 2) + ' ns';
  }

  function print(line) {
    if (typeof global.console !== 'undefined' && typeof global.console.log === 'function') {
      global.console.log(line);
    } else if (typeof global.print === 'function') {
      global.print(line);
    }
  }

  async function main() {
    const config = readConfig();
    const selected = benchmarks.filter(
      (b) => config.filter === '' || (b.group + ' ' + b.name).toLowerCase().includes(config.filter.toLowerCase()),
    );
    if (config.prewarmMs > 0) {
      for (const benchmark of selected) {
        await prewarm(benchmark, config);
      }
    }
    const results = [];
    for (const benchmark of selected) {
      const result = await measure(benchmark, config);
      results.push(result);
      if (!config.tsv && global.benchmarkConfig === undefined) {
        print((result.group + ' / ' + result.name).padEnd(56) + formatNs(result.medianNs).padStart(12));
      }
    }
    const tsv = results
      .map((r) => [r.group, r.name, r.code, r.medianNs, r.minNs, r.maxNs, r.checksum].join('\t'))
      .join('\n');
    global.benchmarkResult = tsv;
    if (config.tsv) {
      print(tsv);
    }
  }

  main().catch((e) => {
    global.benchmarkError = String((e && e.stack) || e);
    print(global.benchmarkError);
  });
})(globalThis);
