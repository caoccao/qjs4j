/*
 * Common JavaScript operations, timed the same way in QuickJS, V8 and qjs4j.
 *
 * Each benchmark is a function run(n) that performs one operation n times and returns a checksum.
 * The engine times it with Date.now(), so every engine runs the same code against the same clock
 * and no host call sits between two operations. For each benchmark:
 *   1. a verification run with a fixed count returns a checksum, which the runner compares across
 *      engines, so an engine that skipped work or computed something else is caught;
 *   2. the count is calibrated until one run takes about sampleMs;
 *   3. runs repeat for warmupMs, so V8 has tiered up and the JVM has compiled qjs4j's interpreter;
 *   4. samples timed runs follow, and the median time per operation is reported.
 * Before any of that, a pre-warm pass runs every benchmark for prewarmMs.
 *
 * Usage:
 *   qjs common-operations.js [--tsv] [--filter=text] [--prewarm-ms=50] [--warmup-ms=500]
 *                            [--sample-ms=100] [--samples=5]
 *   node common-operations.js [the same options]
 * A host that cannot pass arguments sets globalThis.benchmarkConfig to an object with the same
 * option names in camelCase before running this file, and reads globalThis.benchmarkResult (TSV:
 * group, name, code, median ns, min ns, max ns, checksum) once its promise jobs have run.
 */

var benchGlobal = 0;

(function (global) {
  'use strict';

  const benchmarks = [];

  function define(group, name, code, factory, isAsync) {
    benchmarks.push({ group, name, code, factory, isAsync: !!isAsync });
  }

  function range(length) {
    const array = [];
    for (let i = 0; i < length; i++) {
      array.push(i);
    }
    return array;
  }

  function text(length) {
    const alphabet = 'abcdefghijklmnopqrstuvwxyz ';
    let result = '';
    for (let i = 0; i < length; i++) {
      result += alphabet[(i * 7) % alphabet.length];
    }
    return result;
  }

  function add(a, b) {
    return a + b;
  }

  // ---- Numbers

  define('Numbers', 'Loop iteration', 'for (let i = 0; i < n; i++)', () => (n) => {
    let s = 0;
    for (let i = 0; i < n; i++) {
      s = (s + i) | 0;
    }
    return s;
  });

  define('Numbers', 'Integer arithmetic', '(s + (i * 31 ^ i >> 3)) | 0', () => (n) => {
    let s = 0;
    for (let i = 0; i < n; i++) {
      s = (s + ((i * 31) ^ (i >> 3))) | 0;
    }
    return s;
  });

  define('Numbers', 'Floating-point arithmetic', 'x = x * 0.999 + i * 0.001', () => (n) => {
    let x = 0.5;
    for (let i = 0; i < n; i++) {
      x = x * 0.999 + i * 0.001;
    }
    return Math.round(x * 1000);
  });

  define('Numbers', 'Math functions', 'Math.floor(Math.sqrt(i))', () => (n) => {
    let s = 0;
    for (let i = 0; i < n; i++) {
      s += Math.floor(Math.sqrt(i));
    }
    return s;
  });

  define('Numbers', 'BigInt arithmetic', 'b = (b * 3n + 1n) % 1000003n', () => (n) => {
    let b = 1n;
    for (let i = 0; i < n; i++) {
      b = (b * 3n + 1n) % 1000003n;
    }
    return Number(b);
  });

  define('Numbers', 'Number to string', 'String(i)', () => (n) => {
    let s = 0;
    for (let i = 0; i < n; i++) {
      s += String(i).length;
    }
    return s;
  });

  define('Numbers', 'String to number', "parseInt('12345', 10)", () => {
    const digits = range(16).map((i) => String(10000 + i * 3571));
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        s = (s + parseInt(digits[i & 15], 10)) | 0;
      }
      return s;
    };
  });

  define('Numbers', 'Number formatting', 'x.toFixed(2)', () => (n) => {
    let s = 0;
    for (let i = 0; i < n; i++) {
      s += (i * 0.37).toFixed(2).length;
    }
    return s;
  });

  // ---- Variables and functions

  define('Functions', 'Global variable read and write', 'g = (g + i) | 0', () => (n) => {
    benchGlobal = 0;
    for (let i = 0; i < n; i++) {
      benchGlobal = (benchGlobal + i) | 0;
    }
    return benchGlobal;
  });

  define('Functions', 'Closure variable read and write', 'c = (c + i) | 0', () => {
    let captured = 0;
    return (n) => {
      captured = 0;
      for (let i = 0; i < n; i++) {
        captured = (captured + i) | 0;
      }
      return captured;
    };
  });

  define('Functions', 'Function call', 'add(s, i)', () => (n) => {
    let s = 0;
    for (let i = 0; i < n; i++) {
      s = add(s, i) | 0;
    }
    return s;
  });

  define('Functions', 'Method call', 'calc.add(i)', () => {
    const calculator = {
      total: 0,
      add(value) {
        this.total = (this.total + value) | 0;
      },
    };
    return (n) => {
      calculator.total = 0;
      for (let i = 0; i < n; i++) {
        calculator.add(i);
      }
      return calculator.total;
    };
  });

  define('Functions', 'Closure creation', 'holder[k] = () => i', () => (n) => {
    const holder = new Array(16).fill(null);
    for (let i = 0; i < n; i++) {
      holder[i & 15] = () => i;
    }
    let s = 0;
    for (const f of holder) {
      s += f === null ? 0 : f();
    }
    return s;
  });

  define('Functions', 'Recursive calls, fib(20)', 'fib(20) — 21,891 calls', () => {
    function fib(k) {
      return k < 2 ? k : fib(k - 1) + fib(k - 2);
    }
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        s += fib(20);
      }
      return s;
    };
  });

  define('Functions', 'Function.prototype.call', 'add.call(null, s, i)', () => (n) => {
    let s = 0;
    for (let i = 0; i < n; i++) {
      s = add.call(null, s, i) | 0;
    }
    return s;
  });

  define('Functions', 'Rest parameters', 'count(i, i, i)', () => {
    function count(...values) {
      return values.length;
    }
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        s += count(i, i, i);
      }
      return s;
    };
  });

  define('Functions', 'Spread arguments', 'add(...pair)', () => (n) => {
    const pair = [0, 0];
    let s = 0;
    for (let i = 0; i < n; i++) {
      pair[0] = s;
      pair[1] = i;
      s = add(...pair) | 0;
    }
    return s;
  });

  // ---- Objects

  function points(count) {
    const result = [];
    for (let i = 0; i < count; i++) {
      result.push({ x: i, y: i * 2 });
    }
    return result;
  }

  define('Objects', 'Object literal creation', '{ x: i, y: i }', () => (n) => {
    const holder = new Array(16).fill(null);
    for (let i = 0; i < n; i++) {
      holder[i & 15] = { x: i, y: i };
    }
    let s = 0;
    for (const o of holder) {
      s += o === null ? 0 : o.x;
    }
    return s;
  });

  define('Objects', 'Property read', 'o.x — one shape', () => {
    const objects = points(8);
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        s = (s + objects[i & 7].x) | 0;
      }
      return s;
    };
  });

  define('Objects', 'Property read, four shapes', 'o.x — four shapes', () => {
    const objects = [{ x: 1 }, { a: 0, x: 2 }, { a: 0, b: 0, x: 3 }, { a: 0, b: 0, c: 0, x: 4 }];
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        s = (s + objects[i & 3].x) | 0;
      }
      return s;
    };
  });

  define('Objects', 'Property write', 'o.y = i', () => {
    const objects = points(8);
    return (n) => {
      for (let i = 0; i < n; i++) {
        objects[i & 7].y = i;
      }
      let s = 0;
      for (const o of objects) {
        s += o.y;
      }
      return s;
    };
  });

  define('Objects', 'Computed property read', 'o[key]', () => {
    const keys = ['a', 'b', 'c', 'd', 'e', 'f', 'g', 'h'];
    const object = { a: 1, b: 2, c: 3, d: 4, e: 5, f: 6, g: 7, h: 8 };
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        s = (s + object[keys[i & 7]]) | 0;
      }
      return s;
    };
  });

  define('Objects', 'Property addition', 'o = {}; o.a = i; o.b = i; o.c = i', () => (n) => {
    const holder = new Array(16).fill(null);
    for (let i = 0; i < n; i++) {
      const o = {};
      o.a = i;
      o.b = i;
      o.c = i;
      holder[i & 15] = o;
    }
    let s = 0;
    for (const o of holder) {
      s += o === null ? 0 : o.c;
    }
    return s;
  });

  define('Objects', 'Property deletion', 'delete o.a', () => (n) => {
    const holder = new Array(16).fill(null);
    for (let i = 0; i < n; i++) {
      const o = { a: i, b: i };
      delete o.a;
      holder[i & 15] = o;
    }
    let s = 0;
    for (const o of holder) {
      s += o === null ? 0 : o.b + ('a' in o ? 1 : 0);
    }
    return s;
  });

  define('Objects', 'in operator', 'key in o', () => {
    const keys = ['a', 'z', 'b', 'y', 'c', 'x', 'd', 'w'];
    const object = { a: 1, b: 2, c: 3, d: 4 };
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        if (keys[i & 7] in object) {
          s++;
        }
      }
      return s;
    };
  });

  define('Objects', 'Getter', 'o.value — get value()', () => {
    const objects = range(4).map((i) => ({
      v: i,
      get value() {
        return this.v;
      },
    }));
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        s = (s + objects[i & 3].value) | 0;
      }
      return s;
    };
  });

  define('Objects', 'Inherited method call', 'o.m() — 3 prototypes up', () => {
    const base = {
      m() {
        return this.k;
      },
    };
    const middle = Object.create(Object.create(base));
    const objects = range(4).map((i) => {
      const o = Object.create(middle);
      o.k = i;
      return o;
    });
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        s = (s + objects[i & 3].m()) | 0;
      }
      return s;
    };
  });

  define('Objects', 'Object destructuring', 'const { x, y } = o', () => {
    const objects = points(8);
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        const { x, y } = objects[i & 7];
        s = (s + x + y) | 0;
      }
      return s;
    };
  });

  define('Objects', 'Object spread', '{ ...o } — 4 properties', () => {
    const source = { a: 1, b: 2, c: 3, d: 4 };
    return (n) => {
      const holder = new Array(16).fill(null);
      for (let i = 0; i < n; i++) {
        holder[i & 15] = { ...source };
      }
      let s = 0;
      for (const o of holder) {
        s += o === null ? 0 : o.d;
      }
      return s;
    };
  });

  define('Objects', 'Object.keys', 'Object.keys(o) — 8 properties', () => {
    const object = { a: 1, b: 2, c: 3, d: 4, e: 5, f: 6, g: 7, h: 8 };
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        s += Object.keys(object).length;
      }
      return s;
    };
  });

  define('Objects', 'Object.fromEntries', 'Object.fromEntries(entries) — 8 entries', () => {
    const entries = range(8).map((i) => ['k' + i, i]);
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        s += Object.fromEntries(entries).k7;
      }
      return s;
    };
  });

  define('Objects', 'Proxy get trap', 'proxy.x', () => {
    const proxies = range(4).map(
      (i) =>
        new Proxy(
          { x: i },
          {
            get(target, key) {
              return target[key];
            },
          },
        ),
    );
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        s = (s + proxies[i & 3].x) | 0;
      }
      return s;
    };
  });

  // ---- Arrays

  define('Arrays', 'Array literal creation', '[i, i + 1, i + 2]', () => (n) => {
    const holder = new Array(16).fill(null);
    for (let i = 0; i < n; i++) {
      holder[i & 15] = [i, i + 1, i + 2];
    }
    let s = 0;
    for (const a of holder) {
      s += a === null ? 0 : a[2];
    }
    return s;
  });

  define('Arrays', 'Indexed read', 'a[i & 1023]', () => {
    const array = range(1024);
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        s = (s + array[i & 1023]) | 0;
      }
      return s;
    };
  });

  define('Arrays', 'Indexed write', 'a[i & 1023] = i', () => {
    const array = range(1024);
    return (n) => {
      for (let i = 0; i < n; i++) {
        array[i & 1023] = i;
      }
      return array[(n - 1) & 1023] + array[1023];
    };
  });

  define('Arrays', 'push and pop', 'a.push(i); a.pop()', () => {
    const stack = range(8);
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        stack.push(i);
        s = (s + stack.pop()) | 0;
      }
      return s;
    };
  });

  define('Arrays', 'Append to a growing array', 'a.push(i) — up to 1,024 elements', () => (n) => {
    let array = [];
    let s = 0;
    for (let i = 0; i < n; i++) {
      if ((i & 1023) === 0) {
        s += array.length;
        array = [];
      }
      array.push(i);
    }
    return s + array.length;
  });

  define('Arrays', 'for...of', 'for (const v of a) — 1,000 elements', () => {
    const array = range(1000);
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        for (const v of array) {
          s = (s + v) | 0;
        }
      }
      return s;
    };
  });

  define('Arrays', 'forEach', 'a.forEach(f) — 1,000 elements', () => {
    const array = range(1000);
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        array.forEach((v) => {
          s = (s + v) | 0;
        });
      }
      return s;
    };
  });

  define('Arrays', 'map', 'a.map(f) — 1,000 elements', () => {
    const array = range(1000);
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        s += array.map((v) => v * 2)[999];
      }
      return s;
    };
  });

  define('Arrays', 'filter', 'a.filter(f) — 1,000 elements', () => {
    const array = range(1000);
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        s += array.filter((v) => (v & 1) === 0).length;
      }
      return s;
    };
  });

  define('Arrays', 'reduce', 'a.reduce(f, 0) — 1,000 elements', () => {
    const array = range(1000);
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        s = (s + array.reduce((sum, v) => sum + v, 0)) | 0;
      }
      return s;
    };
  });

  define('Arrays', 'sort', 'a.slice().sort((x, y) => x - y) — 1,000 numbers', () => {
    // 7919 is coprime to 1000, so this is a permutation of 0..999.
    const array = range(1000).map((i) => (i * 7919) % 1000);
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        const sorted = array.slice().sort((x, y) => x - y);
        s += sorted[1] + sorted[998];
      }
      return s;
    };
  });

  define('Arrays', 'indexOf', 'a.indexOf(999) — 1,000 elements', () => {
    const array = range(1000);
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        s += array.indexOf(999 - (i & 1));
      }
      return s;
    };
  });

  define('Arrays', 'Spread copy', '[...a] — 1,000 elements', () => {
    const array = range(1000);
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        s += [...array].length;
      }
      return s;
    };
  });

  define('Arrays', 'Array destructuring', '[x, y] = [y, x]', () => (n) => {
    let x = 1;
    let y = 2;
    let s = 0;
    for (let i = 0; i < n; i++) {
      [x, y] = [y, x];
      s = (s + x) | 0;
    }
    return s;
  });

  // ---- Strings

  define('Strings', 'Concatenation', "s += 'ab' — up to 2 KB", () => (n) => {
    let str = '';
    let s = 0;
    for (let i = 0; i < n; i++) {
      if ((i & 1023) === 0) {
        s += str.length;
        str = '';
      }
      str += 'ab';
    }
    return s + str.length;
  });

  define('Strings', 'Template literal', '`id-${i}-${k}`', () => (n) => {
    let s = 0;
    for (let i = 0; i < n; i++) {
      s += `id-${i}-${i & 7}`.length;
    }
    return s;
  });

  define('Strings', 'charCodeAt', 's.charCodeAt(i & 1023)', () => {
    const str = text(1024);
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        s = (s + str.charCodeAt(i & 1023)) | 0;
      }
      return s;
    };
  });

  define('Strings', 'slice', 's.slice(k, k + 16)', () => {
    const str = text(1024);
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        const k = i & 511;
        s = (s + str.slice(k, k + 16).charCodeAt(15)) | 0;
      }
      return s;
    };
  });

  define('Strings', 'indexOf', 's.indexOf(needle, k) — 1,000 characters', () => {
    const str = text(1000) + 'needle';
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        // A varying start keeps the search inside the loop, where a JIT could otherwise hoist it.
        s += str.indexOf('needle', i & 7);
      }
      return s;
    };
  });

  define('Strings', 'split and join', "line.split(',').join(';') — 8 fields", () => {
    const line = 'alpha,beta,gamma,delta,epsilon,zeta,eta,theta';
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        s += line.split(',').join(';').length;
      }
      return s;
    };
  });

  define('Strings', 'toUpperCase', 's.toUpperCase() — 16 characters', () => {
    const words = range(8).map((i) => text(16 + i).slice(i));
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        s = (s + words[i & 7].toUpperCase().charCodeAt(3)) | 0;
      }
      return s;
    };
  });

  define('Strings', 'replace, string pattern', "s.replace('o', '0')", () => {
    const words = ['hello', 'world', 'foo', 'bar', 'over', 'into', 'onto', 'zoo'];
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        s = (s + words[i & 7].replace('o', '0').charCodeAt(1)) | 0;
      }
      return s;
    };
  });

  define('Strings', 'Spread into characters', '[...s] — 16 characters', () => {
    const words = range(8).map((i) => text(16 + i).slice(i));
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        s += [...words[i & 7]].length;
      }
      return s;
    };
  });

  // ---- Regular expressions

  define('RegExp', 'test', '/^[a-z]+\\d+$/.test(id)', () => {
    const pattern = /^[a-z]+\d+$/;
    const ids = ['abc123', 'xyz9', 'nope', 'q1', 'hello42', 'A12', 'zz00', 'id-7'];
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        if (pattern.test(ids[i & 7])) {
          s++;
        }
      }
      return s;
    };
  });

  define('RegExp', 'exec with captures', '/(\\d{4})-(\\d{2})-(\\d{2})/.exec(date)', () => {
    const pattern = /(\d{4})-(\d{2})-(\d{2})/;
    const dates = range(8).map((i) => `on 202${i}-0${i + 1}-1${i}`);
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        s = (s + pattern.exec(dates[i & 7])[2].charCodeAt(1)) | 0;
      }
      return s;
    };
  });

  define('RegExp', 'Global replace', "s.replace(/a/g, 'A') — 100 characters", () => {
    const str = text(100);
    const pattern = /a/g;
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        s += str.replace(pattern, 'A').charCodeAt(0);
      }
      return s;
    };
  });

  // ---- Classes

  class Point {
    constructor(x, y) {
      this.x = x;
      this.y = y;
    }

    sum() {
      return this.x + this.y;
    }
  }

  class Point3 extends Point {
    constructor(x, y, z) {
      super(x, y);
      this.z = z;
    }
  }

  class Counter {
    #count = 0;

    increment() {
      return ++this.#count;
    }
  }

  define('Classes', 'Instance creation', 'new Point(i, i)', () => (n) => {
    const holder = new Array(16).fill(null);
    for (let i = 0; i < n; i++) {
      holder[i & 15] = new Point(i, i);
    }
    let s = 0;
    for (const p of holder) {
      s += p === null ? 0 : p.y;
    }
    return s;
  });

  define('Classes', 'Subclass instance creation', 'new Point3(i, i, i) — calls super()', () => (n) => {
    const holder = new Array(16).fill(null);
    for (let i = 0; i < n; i++) {
      holder[i & 15] = new Point3(i, i, i);
    }
    let s = 0;
    for (const p of holder) {
      s += p === null ? 0 : p.z;
    }
    return s;
  });

  define('Classes', 'Method call', 'p.sum()', () => {
    const instances = range(8).map((i) => new Point(i, i + 1));
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        s = (s + instances[i & 7].sum()) | 0;
      }
      return s;
    };
  });

  define('Classes', 'Private field', '++this.#count', () => (n) => {
    const counter = new Counter();
    let s = 0;
    for (let i = 0; i < n; i++) {
      s = (s + counter.increment()) | 0;
    }
    return s;
  });

  define('Classes', 'instanceof', 'o instanceof Point', () => {
    const objects = range(8).map((i) => ((i & 1) === 0 ? new Point3(i, i, i) : { x: i, y: i }));
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        if (objects[i & 7] instanceof Point) {
          s++;
        }
      }
      return s;
    };
  });

  // ---- Collections

  define('Collections', 'Map set and get', 'm.set(k, i); m.get(j) — integer keys', () => (n) => {
    const map = new Map();
    for (let k = 0; k < 1024; k++) {
      map.set(k, k);
    }
    let s = 0;
    for (let i = 0; i < n; i++) {
      map.set(i & 1023, i);
      s = (s + map.get((i * 7) & 1023)) | 0;
    }
    return s;
  });

  define('Collections', 'Map get, string keys', 'm.get(key)', () => {
    const keys = range(64).map((i) => 'key' + i);
    const map = new Map(keys.map((key, i) => [key, i]));
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        s = (s + map.get(keys[i & 63])) | 0;
      }
      return s;
    };
  });

  define('Collections', 'Set add and has', 'set.add(k); set.has(j)', () => (n) => {
    const set = new Set();
    for (let k = 0; k < 1024; k += 2) {
      set.add(k);
    }
    let s = 0;
    for (let i = 0; i < n; i++) {
      set.add(i & 1023);
      if (set.has((i * 5) & 2047)) {
        s++;
      }
    }
    return s;
  });

  define('Collections', 'Map iteration', 'for (const [k, v] of m) — 1,000 entries', () => {
    const map = new Map(range(1000).map((i) => [i, i]));
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        for (const [k, v] of map) {
          s = (s + k + v) | 0;
        }
      }
      return s;
    };
  });

  define('Collections', 'Set from an array', 'new Set(a) — 1,000 elements', () => {
    const array = range(1000);
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        s += new Set(array).size;
      }
      return s;
    };
  });

  define('Collections', 'Spread a Set', '[...set] — 1,000 values', () => {
    const set = new Set(range(1000));
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        s += [...set].length;
      }
      return s;
    };
  });

  define('Collections', 'Map.groupBy', 'Map.groupBy(a, f) — 1,000 elements', () => {
    const array = range(1000);
    const key = (v) => v & 7;
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        s += Map.groupBy(array, key).get(3).length;
      }
      return s;
    };
  });

  // ---- Iteration and control flow

  define('Control flow', 'Generator', 'for (const v of gen()) — per value', () => {
    function* sequence(count) {
      for (let i = 0; i < count; i++) {
        yield i;
      }
    }
    return (n) => {
      let s = 0;
      for (const v of sequence(n)) {
        s = (s + v) | 0;
      }
      return s;
    };
  });

  define('Control flow', 'switch on strings', "switch (s) { case 'a': … }", () => {
    const words = ['red', 'green', 'blue', 'cyan', 'magenta', 'yellow', 'black', 'white'];
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        switch (words[i & 7]) {
          case 'red':
            s += 1;
            break;
          case 'green':
            s += 2;
            break;
          case 'blue':
            s += 3;
            break;
          case 'black':
            s += 4;
            break;
          default:
            s += 5;
        }
      }
      return s;
    };
  });

  define('Control flow', 'try/catch, no throw', 'try { … } catch (e) { … }', () => (n) => {
    let s = 0;
    for (let i = 0; i < n; i++) {
      try {
        s = (s + i) | 0;
      } catch (e) {
        s = -1;
      }
    }
    return s;
  });

  define('Control flow', 'throw and catch an Error', "throw new Error('boom')", () => (n) => {
    let s = 0;
    for (let i = 0; i < n; i++) {
      try {
        throw new Error('boom');
      } catch (e) {
        s += e.message.length;
      }
    }
    return s;
  });

  // ---- JSON

  const record = { id: 42, name: 'widget', tags: ['a', 'b', 'c'], price: 12.5, active: true };
  const recordJson = JSON.stringify(record);

  define('JSON', 'JSON.stringify', 'JSON.stringify(o) — 5 fields', () => (n) => {
    let s = 0;
    for (let i = 0; i < n; i++) {
      s += JSON.stringify(record).length;
    }
    return s;
  });

  define('JSON', 'JSON.parse', 'JSON.parse(s) — 70 characters', () => (n) => {
    let s = 0;
    for (let i = 0; i < n; i++) {
      s += JSON.parse(recordJson).id;
    }
    return s;
  });

  // ---- Typed arrays

  define('Typed arrays', 'Float64Array read and write', 'f[k] = f[j] * 0.5 + i', () => (n) => {
    const array = new Float64Array(1024);
    for (let i = 0; i < n; i++) {
      array[i & 1023] = array[(i + 1) & 1023] * 0.5 + i;
    }
    return Math.round(array[(n - 1) & 1023] + array[1023]);
  });

  define('Typed arrays', 'Uint8Array read and write', 'u[k] = (u[j] + i) & 255', () => (n) => {
    const array = new Uint8Array(1024);
    for (let i = 0; i < n; i++) {
      array[i & 1023] = (array[(i + 1) & 1023] + i) & 255;
    }
    return array[(n - 1) & 1023] + array[1023];
  });

  // ---- Dates

  define('Dates', 'Date.now()', 'Date.now()', () => (n) => {
    let t = 0;
    for (let i = 0; i < n; i++) {
      t = Date.now();
    }
    return t > 0 ? n : -1;
  });

  define('Dates', 'Date construction', 'new Date(ms).getUTCDay()', () => (n) => {
    let s = 0;
    for (let i = 0; i < n; i++) {
      s += new Date(i * 86400000).getUTCDay();
    }
    return s;
  });

  define('Dates', 'Date formatting', 'new Date(ms).toISOString()', () => (n) => {
    let s = 0;
    for (let i = 0; i < n; i++) {
      s = (s + new Date(i * 3600000).toISOString().charCodeAt(12)) | 0;
    }
    return s;
  });

  // ---- Async

  define(
    'Async',
    'await a value',
    'await i',
    () => async (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        s = (s + (await i)) | 0;
      }
      return s;
    },
    true,
  );

  define(
    'Async',
    'Promise.then',
    'p = p.then(f) — per reaction',
    () => {
      const increment = (v) => (v + 1) | 0;
      return async (n) => {
        let s = 0;
        for (let done = 0; done < n; ) {
          const batch = Math.min(1000, n - done);
          let promise = Promise.resolve(s);
          for (let k = 0; k < batch; k++) {
            promise = promise.then(increment);
          }
          s = await promise;
          done += batch;
        }
        return s;
      };
    },
    true,
  );

  // ---- Eval

  define('Eval', 'Indirect eval', "(0, eval)('1 + 2 * 3')", () => {
    const sources = range(16).map((i) => `${i} + 2 * ${i + 1}`);
    const indirectEval = eval;
    return (n) => {
      let s = 0;
      for (let i = 0; i < n; i++) {
        s += indirectEval(sources[i & 15]);
      }
      return s;
    };
  });

  // ---- Harness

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
