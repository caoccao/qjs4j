/*
 * Warm-up workloads: how long the first rounds of common work take in a freshly started JVM, before HotSpot has
 * compiled qjs4j's interpreter. Each series runs its function a number of rounds and prints one line, the series name
 * and the time of every round in milliseconds, separated by a tab:
 *
 *   method-call	405 210 208 ...
 *
 * Run it once per JVM: only the first run of a process measures warm-up. docs/performance.md, section "Warm-up, JIT
 * behaviour and memory", shows how its results were gathered and read.
 */
function series(name, fn, rounds) {
  var out = [];
  for (var r = 0; r < rounds; r++) { var t = Date.now(); fn(); out.push(Date.now() - t); }
  console.log(name + '\t' + out.join(' '));
}
series('fib(25)', function () { function fib(n) { return n < 2 ? n : fib(n - 1) + fib(n - 2); } return fib(25); }, 30);
series('for-in', function () { var o = {}; for (var i = 0; i < 1000; i++) o['k' + i] = i; var s = 0; for (var r = 0; r < 100; r++) for (var k in o) s += o[k]; return s; }, 30);
series('throw-catch', function () { var s = 0; for (var i = 0; i < 50000; i++) { try { throw new Error('x'); } catch (e) { s++; } } return s; }, 30);
series('method-call', function () { var o = { v: 0, inc: function (d) { this.v += d; return this.v; } }; for (var i = 0; i < 1000000; i++) { o.inc(1); } return o.v; }, 12);
series('class-new-method', function () { class P { constructor(x) { this.x = x; } get() { return this.x; } } var s = 0; for (var i = 0; i < 300000; i++) { s += new P(i).get(); } return s; }, 12);
