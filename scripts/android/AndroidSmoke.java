import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSNativeFunction;
import com.caoccao.qjs4j.core.JSRuntime;
import com.caoccao.qjs4j.core.JSRuntimeOptions;
import com.caoccao.qjs4j.core.JSValue;
import com.caoccao.qjs4j.core.console.ConsoleFormatter;
import com.caoccao.qjs4j.utils.ByteArrayAccess;

public final class AndroidSmoke {
    public static void main(String[] args) {
        try {
            phase("byte-array access", AndroidSmoke::checkByteArrayAccess);
            phase("desugared Java library", AndroidSmoke::checkDesugaredLibrary);
            phase("buffer reservation recovery", AndroidSmoke::checkBufferReservations);
            runEngineSmoke();
            System.out.println("Android ART smoke OK");
        } catch (Throwable failure) {
            System.err.println("Android ART smoke failed: " + failure);
            failure.printStackTrace(System.err);
            throw failure;
        }
    }

    private static void runEngineSmoke() {
        String vmName = System.getProperty("java.vm.name", "");
        if ((vmName.contains("Dalvik") || vmName.contains("ART"))
                && new JSRuntimeOptions().getLoopCompilationThreshold() >= 0) {
            throw new AssertionError("JVM hidden-class loop compilation must be disabled on Android ART");
        }
        JSRuntimeOptions options = new JSRuntimeOptions().setLoopCompilationThreshold(-1);
        try (JSRuntime runtime = new JSRuntime(options); JSContext context = runtime.createContext()) {
            phase("Android 10 runtime APIs", () -> checkAndroid10RuntimeApis(context));
            JSNativeFunction host = new JSNativeFunction(context, "hostIdentity", 1, (ctx, receiver, args) -> args[0]);
            if (!host.belongsToHost() || ((JSNativeFunction) context.eval("Math.abs")).belongsToHost()) {
                throw new AssertionError("Incorrect host callback classification");
            }
            context.getGlobalObject().set("hostIdentity", host);
            check(context, "hot function with native callbacks", """
                    (() => {
                      function magnitude(n) { return hostIdentity(Math.abs(n)); }
                      let sum = 0;
                      for (let i = 0; i < 8192; i++) sum += magnitude(-i);
                      return sum === 33550336;
                    })();
                    """);
            StringBuilder output = new StringBuilder();
            context.setJavaGlobal("output", output);
            context.setJavaGlobal("Builder", StringBuilder.class);
            context.setJavaGlobal("Integer", Integer.class);
            check(context, "Java class and instance injection, constructors and methods", """
                    (() => {
                      const builder = new Builder('ART');
                      output.append(builder.toString()).append(Integer.parseInt('42'));
                      return typeof Java === 'undefined' && output.toString() === 'ART42';
                    })();
                    """);
            if (!"ART42".equals(output.toString())) {
                throw new AssertionError("JavaScript did not update the injected Java instance");
            }
            context.setJavaGlobal("javaNumbers", new int[]{10, 20});
            check(context, "in operator across ordinary and Java array prototypes", """
                    (() => {
                      const token = Symbol('key');
                      const proto = {get value() { throw new Error('unexpected getter'); }, [token]: undefined};
                      const obj = Object.create(proto);
                      if (!('value' in obj) || !(token in obj) || Symbol('key') in obj) return false;
                      Object.setPrototypeOf(obj, javaNumbers);
                      return !('value' in obj) && '1' in obj && !('2' in obj) && javaNumbers[1] === 20;
                    })();
                    """);
            check(context, "instanceof cache and injected Java classes", """
                    (() => {
                      function matches(value, type) { return value instanceof type; }
                      function Item() {}
                      const item = new Item();
                      for (let i = 0; i < 32; i++) if (!matches(item, Item)) return false;
                      Item.prototype = {};
                      return !matches(item, Item) && matches(output, Builder)
                        && !matches(item, Builder) && matches(new Item(), Item);
                    })();
                    """);
            check(context, "forEach accumulator across arrays and typed arrays", """
                    (() => {
                      let total = 0;
                      const add = value => { total += value; };
                      const values = new Array(512).fill(1);
                      Object.defineProperty(values, 300, {get() {
                        new Int32Array(512).fill(2).forEach(add);
                        return 1;
                      }});
                      values.forEach(add);
                      return total === 512 + 512 * 2;
                    })();
                    """);
            check(context, "dense numeric filter and for-of", """
                    (() => {
                      const values = [];
                      for (let i = 0; i < 2048; i++) values.push(i);
                      const odds = values.filter(x => (x & 1) !== 0);
                      let total = 0;
                      for (const x of odds) total = (total + x) | 0;
                      return odds.length === 1024 && total === 1048576;
                    })();
                    """);
            check(context, "charCodeAt loop and method replacement", """
                    (() => {
                      function sum(text, n) {
                        let total = 0;
                        for (let i = 0; i < n; i++) total = (total + text.charCodeAt(i & 1)) | 0;
                        return total;
                      }
                      const text = String.fromCodePoint(0x1F600);
                      const expected = 512 * (0xD83D + 0xDE00);
                      if (sum(text, 1024) !== expected) return false;
                      const original = String.prototype.charCodeAt;
                      try {
                        String.prototype.charCodeAt = i => i + 1;
                        if (sum(text, 1024) !== 1536) return false;
                      } finally {
                        String.prototype.charCodeAt = original;
                      }
                      return sum(text, 1024) === expected;
                    })();
                    """);
            check(context, "loop bindings after early exits", """
                    (() => {
                      const readers = [];
                      outer: for (let pass = 0; pass < 4; pass++) {
                        for (let value = pass * 10; ; value++) {
                          readers.push(() => value);
                          if (pass % 2) continue outer;
                          break;
                        }
                      }
                      return readers.map(read => read()).join(',') === '0,10,20,30';
                    })();
                    """);
            check(context, "interpreted nested loops and property enumeration", """
                    (() => {
                      const own = {a: 1, b: 2, c: 4};
                      const inherited = Object.create({d: 8});
                      inherited.a = 1;
                      let total = 0;
                      for (let i = 0; i < 1024; i++) {
                        for (const row of [own, inherited]) {
                          for (const key in row) {
                            if (key === 'b') continue;
                            if (key === 'c') break;
                            total += row[key];
                          }
                        }
                      }
                      return total === 10240;
                    })();
                    """);
            check(context, "numeric loop switches direct call targets", """
                    (() => {
                      function run(f, n) {
                        let total = 0;
                        for (let i = 0; i < n; i++) total = f(total, i) | 0;
                        return total;
                      }
                      const add = (x, y) => x + y;
                      const sub = (x, y) => x - y;
                      let calls = 0;
                      return run(add, 1024) === 523776 && run(sub, 1024) === -523776
                        && run((x, y) => { calls++; return x + y; }, 1024) === 523776
                        && calls === 1024 && run(add, 1024) === 523776;
                    })();
                    """);
            check(context, "decoded numeric loops, bindings and recursion", """
                    (() => {
                      function sum(rows, n) {
                        let total = 0;
                        for (let i = 0; i < n; i++) {
                          const {value} = rows[i & 1];
                          total = (total + value) | 0;
                        }
                        return total;
                      }
                      const rows = [{value: 2}, {value: 5}];
                      for (let i = 0; i < 4; i++) if (sum(rows, 256) !== 896) return false;
                      let reads = 0;
                      Object.defineProperty(rows[0], 'value', {get() { reads++; return 7; }});
                      function fib(n) { return n < 2 ? n : fib(n - 1) + fib(n - 2); }
                      return sum(rows, 256) === 1536 && reads === 128 && fib(10) === 55;
                    })();
                    """);
            check(context, "Uint8Array masked offsets and view bounds", """
                    (() => {
                      const bytes = new Uint8Array([11, 255, 128, 0, 1, 22]);
                      const view = bytes.subarray(1, 5);
                      const copy = new Uint8Array(4);
                      for (let i = 0; i < 4; i++) copy[i] = view[(i - 1) & 3];
                      view[1] = 257;
                      view[4] = 99;
                      return copy.join() === '1,255,128,0' && view[4] === undefined
                        && bytes.join() === '11,255,1,0,1,22';
                    })();
                    """);
            check(context, "dense writes, indexed fields and string indexing", """
                    (() => {
                      const rows = [];
                      for (let i = 0; i < 16; i++) rows[i] = {value: Math.sqrt(Math.abs(-i * i))};
                      let total = 0;
                      for (let i = 0; i < 64; i++) total = (total + rows[i & 15].value) & 255;
                      const {value} = rows[1];
                      const text = 'A' + String.fromCodePoint(0x1F600);
                      return total === 224 && text.charAt(0) === 'A' && text.charCodeAt(value) === 0xD83D
                        && text.codePointAt(value) === 0x1F600 && text.codePointAt(3) === undefined;
                    })();
                    """);
            check(context, "interpreter local loads, bitwise literals and loop jumps", """
                    (function () {
                      function combine(a, b, c) { return a + b + c; }
                      let total = 0;
                      for (let i = 0; i < 1000; i++) {
                        total += combine(i, 2, 3) & 255;
                      }
                      let remaining = 10;
                      while (remaining > 0) { remaining--; }
                      return total === 125876 && remaining === 0
                        && (4294967297 | 0) === 1 && (-1 & 255) === 255
                        && (7n & 3n) === 3n && ('7' | 0) === 7;
                    })();
                    """);
            check(context, "interpreter property and global caches", """
                    var androidSmokeGlobal = 0;
                    (function () {
                      const object = {value: 0, read() { return this.value; }};
                      for (let i = 0; i < 100; i++) {
                        object.value = i;
                        androidSmokeGlobal += object.read();
                      }
                      return androidSmokeGlobal === 4950 && object.value === 99;
                    })();
                    """);
            check(context, "cached global updates and accessor replacement", """
                    globalThis.androidSmokeTotal = 0;
                    (() => {
                      function add(n) { androidSmokeTotal += n; }
                      for (let i = 0; i < 100; i++) add(i);
                      if (androidSmokeTotal !== 4950) return false;
                      let written;
                      Object.defineProperty(globalThis, 'androidSmokeTotal', {
                        configurable: true, get() { return 40; }, set(v) { written = v; }
                      });
                      add(2);
                      delete globalThis.androidSmokeTotal;
                      return written === 42;
                    })();
                    """);
            check(context, "dense array push and read-only length", """
                    (() => {
                      const values = [];
                      for (let i = 0; i < 1024; i++) values.push(i);
                      if (values.push('end') !== 1025 || values[1023] !== 1023 || values[1024] !== 'end') return false;
                      Object.defineProperty(values, 'length', {writable: false});
                      try { values.push(0); } catch (e) {
                        return e instanceof TypeError && values.length === 1025 && !(1025 in values);
                      }
                      return false;
                    })();
                    """);
            check(context, "indexed getters, private fields and typed array calls", """
                    (() => {
                      class Counter {
                        #value = 0;
                        get value() { return this.#value; }
                        add(n) { this.#value += Math.abs(n); }
                      }
                      const counters = [new Counter(), new Counter()];
                      const values = new Int16Array([-2, 3]);
                      for (let i = 0; i < 100; i++) {
                        Counter.prototype.add.call(counters[i & 1], values[i & 1]);
                      }
                      return counters[0].value === 100 && counters[1].value === 150;
                    })();
                    """);
            check(context, "Date.now aliases, argument evaluation and method replacement", """
                    (() => {
                      const now = Date.now;
                      const clock = {now};
                      function read() { return clock.now(); }
                      let calls = 0;
                      const first = read();
                      const second = now(++calls);
                      const third = now.call(null, ++calls);
                      clock.now = () => 42;
                      return [first, second, third].every(t => Number.isInteger(t) && t > 0)
                        && calls === 2 && read() === 42;
                    })();
                    """);
            check(context, "fixed decimal rounding", """
                    (2.675).toFixed(2) === '2.67' && (0.125).toFixed(2) === '0.13'
                      && (1e-22).toFixed(22) === '0.0000000000000000000001';
                    """);
            check(context, "correctly rounded exponential functions", """
                    Math.pow(2, 1.5) === 2.8284271247461903
                      && Math.log2(2 ** 29) === 29
                      && Math.abs(Math.exp(1) - Math.E) < Number.EPSILON
                      && Math.cosh(1) === 1.5430806348152437;
                    """);
            check(context, "JSON parsing and stringify round trip", """
                    (() => {
                      const input = '{"items":[1,2,3],"ok":true}';
                      if (JSON.stringify(JSON.parse(input)) !== input) return false;
                      try { JSON.parse('{'); } catch (error) { return error instanceof SyntaxError; }
                    })();
                    """);
            check(context, "proxy and bound function call chain", """
                    (() => {
                      const target = {value: 40, add(amount) { return this.value + amount; }};
                      let callable = target.add.bind(target);
                      for (let i = 0; i < 12; i++) callable = new Proxy(callable, {});
                      return callable(2) === 42;
                    })();
                    """);
            check(context, "failed call reports callable name", """
                    (() => {
                      const named = {call: null};
                      try { named.call(); } catch (error) {
                        return error instanceof TypeError && error.message === 'named.call is not a function';
                      }
                    })();
                    """);
            check(context, "Array sort", "[3, 1, 2].sort().join(',') === '1,2,3'");
            check(context, "numeric sort and reduction callbacks", """
                    (() => {
                      const values = Array.from({length: 512}, (_, i) => (i * 37) & 511);
                      const typed = new Int32Array(values);
                      values.sort((a, b) => a - b);
                      typed.sort((a, b) => b - a);
                      return values.every((v, i) => v === i && typed[i] === 511 - i)
                        && values.reduce((sum, v) => sum + v, 0) === 130816
                        && typed.reduceRight((sum, v) => sum - v, 0) === -130816;
                    })();
                    """);
            check(context, "sort callbacks retain comparison arguments", """
                    (() => {
                      const saved = [];
                      function compare(a, b) {
                        saved.push({args: arguments, a, b});
                        return a - b;
                      }
                      const values = [10, 2, undefined, 1].sort(compare);
                      const typed = new Int32Array([3, -1, 2]).sort(compare);
                      return values.join() === '1,2,10,' && typed.join() === '-1,2,3'
                        && saved.length > 1 && saved.every(({args, a, b}) =>
                          args[0] === a && args[1] === b && a !== undefined && b !== undefined);
                    })();
                    """);
            check(context, "object copying and field updates", """
                    (() => {
                      const source = {x: 0, y: 2};
                      for (let i = 0; i < 1024; i++) {
                        const copy = {...source};
                        copy.x += copy.y;
                        Object.assign(source, copy);
                      }
                      return source.x === 2048 && Object.keys(source).join() === 'x,y';
                    })();
                    """);
            check(context, "Object.fromEntries dense and inherited values", """
                    (() => {
                      const entry = ['old', 1];
                      Object.defineProperty(entry, 0, {get() { this[1] = 2; return 'a'; }});
                      const hole = ['b', ,];
                      Object.setPrototypeOf(hole, {get 1() { return 3; }});
                      const result = Object.fromEntries([['a', 0], entry, hole]);
                      return result.a === 2 && result.b === 3;
                    })();
                    """);
            check(context, "decimal conversion at the safe integer boundary", """
                    String(Number.MAX_SAFE_INTEGER) === '9007199254740991'
                      && String(Number.MIN_SAFE_INTEGER) === '-9007199254740991'
                      && String(1000000000000000128) === '1000000000000000100'
                      && String(-0) === '0' && (-0).toExponential() === '0e+0';
                    """);
            check(context, "numeric calls and literal chains", """
                    (() => {
                      function divide(x, y) { return x / y; }
                      function mask(x, y) { return (x + y) & 255; }
                      function mix(x, y) { return x ^ (y << 3); }
                      function big(x) { return (x + 1n) * 3n / 2n % 5n; }
                      return Object.is(divide(0, -2), -0) && divide('9', 2) === 4.5
                        && mask(2147483647, 2) === 1 && mix(5, 3) === 29
                        && big(2147483647n) === 2n;
                    })();
                    """);
            check(context, "function argument and parameter binding boundaries", """
                    (() => {
                      function simple(a) { var local; return local === undefined && arguments[1] === 'extra'; }
                      function rest(a, ...values) { var local; return local === undefined && values.join(',') === '2,3'; }
                      function destructure({value}, [other]) { return value + other; }
                      function defaults(a = 2, b = a + 1) { return a + b; }
                      return simple(1, 'extra') && rest(1, 2, 3)
                        && destructure({value: 4}, [5]) === 9 && defaults() === 5;
                    })();
                    """);
            check(context, "counted generator resume across the int32 boundary", """
                    (() => {
                      function* range(i, end) { for (; i < end; i++) yield i; return i; }
                      function resume(it) { return it.next(42); }
                      const it = range(2147483646, 2147483649);
                      const a = it.next(), b = resume(it), c = it.next(), last = it.next();
                      return !a.done && a.value === 2147483646 && !b.done && b.value === 2147483647
                        && !c.done && c.value === 2147483648 && last.done && last.value === 2147483649;
                    })();
                    """);
            check(context, "delegated generator resume and return", """
                    (() => {
                      function* values() { yield* [1, 2]; return 3; }
                      const iterator = values();
                      return iterator.next().value === 1 && iterator.next().value === 2
                        && iterator.next().value === 3 && iterator.next().done;
                    })();
                    """);
            check(context, "for-of closes delegated generators on break", """
                    (() => {
                      let closed = false;
                      function* inner() { try { yield 1; yield 2; } finally { closed = true; } }
                      function* outer() { yield* inner(); }
                      for (const value of outer()) {
                        if (value !== 1) return false;
                        break;
                      }
                      return closed;
                    })();
                    """);
            check(context, "repeated error stack capture", """
                    (() => {
                      function capture(message) { return new Error(message).stack; }
                      for (let i = 0; i < 3; i++) {
                        const stack = capture('trace' + i);
                        if (!stack.startsWith('Error: trace' + i + '\\n') || !stack.includes('at capture (')) return false;
                      }
                      return true;
                    })();
                    """);
            check(context, "private updates and destructuring in numeric try blocks", """
                    (() => {
                      class Counter { #value = 0; next() { return ++this.#value; } }
                      const counter = new Counter();
                      let sum = 0;
                      for (let i = 0; i < 10; i++) {
                        const {value} = {value: counter.next()};
                        try { sum = sum + value; } catch (e) { return false; }
                      }
                      return sum === 55;
                    })();
                    """);
            check(context, "generator result properties and isolation", """
                    (() => {
                      function* values() { yield 1; yield 2; return 3; }
                      const iterator = values();
                      const first = iterator.next();
                      const second = iterator.next();
                      const descriptor = Object.getOwnPropertyDescriptor(first, 'value');
                      if (Object.keys(first).join(',') !== 'value,done'
                          || Object.getPrototypeOf(first) !== Object.prototype
                          || !descriptor.writable || !descriptor.enumerable || !descriptor.configurable) return false;
                      first.value = 99;
                      delete first.done;
                      const last = iterator.next();
                      return first !== second && second.value === 2 && second.done === false
                        && last.value === 3 && last.done === true && iterator.next().done === true;
                    })();
                    """);
            context.eval("""
                    var androidSmokeAsyncGeneratorOK = false;
                    (async () => {
                      async function* values() { yield 1; yield 2; return 3; }
                      const iterator = values();
                      const first = await iterator.next();
                      const second = await iterator.next();
                      first.value = 99;
                      delete first.done;
                      const last = await iterator.next();
                      androidSmokeAsyncGeneratorOK = first !== second
                        && second.value === 2 && second.done === false
                        && last.value === 3 && last.done === true && (await iterator.next()).done === true;
                    })();
                    """);
            context.processMicrotasks();
            check(context, "async generator result isolation", "androidSmokeAsyncGeneratorOK === true");
            context.eval("""
                    var androidSmokeAwaitOrder = [];
                    var androidSmokeAwaitTotal = 0;
                    (async () => {
                      androidSmokeAwaitOrder.push('start');
                      for (let i = 0; i < 512; i++) {
                        androidSmokeAwaitTotal += await i;
                        androidSmokeAwaitTotal += await Promise.resolve(1);
                      }
                      androidSmokeAwaitOrder.push('done');
                    })();
                    androidSmokeAwaitOrder.push('caller');
                    Promise.resolve().then(() => androidSmokeAwaitOrder.push('queued'));
                    """);
            context.processMicrotasks();
            check(context, "primitive and fulfilled awaits preserve microtask ordering", """
                    androidSmokeAwaitTotal === 131328
                      && androidSmokeAwaitOrder.join(',') === 'start,caller,queued,done';
                    """);
            check(context, "array changes and copies without JVM code generation", """
                    (() => {
                      for (let i = 0; i < 128; i++) {
                        const values = [3, 1, 2];
                        const sorted = values.toSorted((a, b) => a - b);
                        if (values.join() !== '3,1,2' || sorted.join() !== '1,2,3') return false;
                        if (values.splice(1, 1, 4, 5).join() !== '1') return false;
                        if (values.shift() !== 3 || values.unshift(6) !== 4 || values.pop() !== 2) return false;
                        values.reverse().fill(7, 1);
                        if (values.join() !== '5,7,7' || values.slice(1).join() !== '7,7') return false;
                        values.sort((a, b) => b - a);
                        if (values.join() !== '7,7,5') return false;
                      }
                      return true;
                    })();
                    """);
            check(context, "string ranges, lengths and captured loop bindings", """
                    (() => {
                      const closures = [];
                      let total = 0;
                      for (let i = 0; i < 512; i++) {
                        const text = 'prefix-' + i + '-suffix';
                        const digits = text.slice(7, -7);
                        if (digits !== String(i) || text.substring(7, 7 + digits.length) !== digits
                            || text.substr(7, digits.length) !== digits) return false;
                        total += ('[' + digits + ']').length;
                        closures.push(() => i);
                      }
                      return total === 2450 && closures.every((get, index) => get() === index);
                    })();
                    """);
            check(context, "native array stores and instanceof cache invalidation", """
                    (() => {
                      function Item() {}
                      const item = new Item();
                      const values = [];
                      for (let i = 0; i < 1024; i++) values.push(i + 0.5);
                      if (values.length !== 1024 || values[1023] !== 1023.5) return false;
                      values.push('tail');
                      if (values[1024] !== 'tail' || values[0] !== 0.5) return false;
                      if (!values.slice(0, 64).every(value => !(value instanceof Item))) return false;
                      if (![item, item].every(value => value instanceof Item)) return false;
                      Item.prototype = {};
                      return [item, item].every(value => !(value instanceof Item))
                        && [new Item()].every(value => value instanceof Item);
                    })();
                    """);
            check(context, "JSON dense reads and property guards", """
                    (() => {
                      const object = {first: 1, text: 'plain', nested: [1, true, null]};
                      for (let i = 0; i < 128; i++) {
                        if (JSON.stringify(object) !== '{"first":1,"text":"plain","nested":[1,true,null]}') return false;
                      }
                      const changed = {first: 1, get next() { this.last = 9; return 2; }, last: 3};
                      if (JSON.stringify(changed) !== '{"first":1,"next":2,"last":9}') return false;
                      const values = [1, 2, 3];
                      Object.defineProperty(values, 0, {get() { values[1] = 8; return 1; }});
                      return JSON.stringify(values) === '[1,8,3]';
                    })();
                    """);
            check(context, "interpreted array and typed array callbacks", """
                    (() => {
                      const values = Array.from({length: 1024}, (_, i) => i);
                      const increment = x => x + 1;
                      const sum = (a, b) => a + b;
                      return values.map(increment).reduce(sum, 0) === 524800
                        && new Uint16Array(values).map(increment).reduce(sum, 0) === 524800;
                    })();
                    """);
            context.eval("""
                    var androidSmokeChainResult;
                    (() => {
                      const increment = x => x + 1;
                      let chain = Promise.resolve(0);
                      for (let i = 0; i < 1024; i++) chain = chain.then(increment);
                      chain.then(value => { androidSmokeChainResult = value; });
                    })();
                    """);
            context.processMicrotasks();
            check(context, "interpreted Promise chain", "androidSmokeChainResult === 1024");
            check(context, "Android-safe Math.fma and random-number paths", """
                    (() => {
                      let state = 24681357;
                      for (let i = 0; i < 128; i++) {
                        const sample = Math.random();
                        if (!(sample >= 0 && sample < 1)) return false;
                        state = Math.imul(state, 1664525) + 1013904223 | 0;
                      }
                      return Number.isFinite(Math.exp(0.25)) && Math.abs(Math.log(Math.E) - 1) < 1e-14
                        && Math.pow(1.25, 3) === 1.953125 && state !== 0;
                    })();
                    """);
            check(context, "BigInt compact arithmetic and overflow promotion", """
                    (() => {
                      let value = 2147483647n;
                      value++;
                      if (value !== 2147483648n || --value !== 2147483647n) return false;
                      return 2147483647n + 1n === 2147483648n
                        && -2147483648n - 1n === -2147483649n
                        && -2147483648n / -1n === 2147483648n
                        && -2147483648n * -2147483648n === 4611686018427387904n
                        && 2n ** 32n === 4294967296n
                        && (1n << 32n) === 4294967296n
                        && (-2147483648n >> 32n) === -1n
                        && ~2147483647n === -2147483648n
                        && (7n ^ 3n) === 4n && (4n | 3n) === 7n
                        && String(2147483647n + 1n) === '2147483648';
                    })();
                    """);
            check(context, "BigInt arithmetic errors", """
                    (() => {
                      let errors = 0;
                      try { 1n / 0n; } catch (e) { if (e instanceof RangeError) errors++; }
                      try { 1n % 0n; } catch (e) { if (e instanceof RangeError) errors++; }
                      try { 2n ** -1n; } catch (e) { if (e instanceof RangeError) errors++; }
                      try { 1n + 1; } catch (e) { if (e instanceof TypeError) errors++; }
                      return errors === 4;
                    })();
                    """);
            check(context, "RegExp literal detection without captures", """
                    /abc/.test('xabc') && !/abc/.test('ab') && /^abc$/.test('abc');
                    """);
            check(context, "hot RegExp captures", """
                    (() => {
                      const pattern = /^([a-z]+)([0-9]+)$/;
                      const input = 'a'.repeat(1024) + '42';
                      for (let i = 0; i < 512; i++) {
                        const match = pattern.exec(input);
                        if (!match || match[1].length !== 1024 || match[2] !== '42') return false;
                      }
                      return !pattern.test('invalid');
                    })();
                    """);
            check(context, "RegExp string methods and custom exec", """
                    (() => {
                      const text = 'a1b2', digits = /(\\d)/g;
                      if (text.replace(digits, '[$1]') !== 'a[1]b[2]' || text.split(digits).join() !== 'a,1,b,2,') return false;
                      if (text.search(digits) !== 1 || Array.from(text.matchAll(digits), m => m[1]).join() !== '1,2') return false;
                      digits.exec = () => null;
                      return text.search(digits) === -1 && text.replace(digits, '-') === text;
                    })();
                    """);
            check(context, "Unicode lexer and RegExp", """
                    const\u2003\u03A9 = /(?<word>\\p{Script=Greek}+)/u.exec('\u03A9').groups.word;
                    \u03A9 === '\u03A9';
                    """);
            check(context, "Intl.PluralRules", "new Intl.PluralRules('en').select(1) === 'one'");
            check(context, "Intl.Segmenter word dictionary", """
                    Array.from(new Intl.Segmenter('zh', {granularity: 'word'}).segment('\u4e2d\u56fd'),
                      part => part.segment).join('|') === '\u4e2d\u56fd';
                    """);
            check(context, "CLDR collation and date range parts", """
                    (() => {
                      const collator = new Intl.Collator('sv');
                      const dates = new Intl.DateTimeFormat('en-US', {
                        year: 'numeric', month: 'short', day: 'numeric', timeZone: 'UTC'
                      });
                      const parts = dates.formatRangeToParts(Date.UTC(2026, 0, 1), Date.UTC(2027, 1, 2));
                      return collator.compare('z', '\u00e5') < 0 &&
                        parts.some(p => p.source === 'endRange' && p.type === 'year' && p.value === '2027');
                    })();
                    """);
            check(context, "Intl currency grouping and range parts", """
                    (() => {
                      const usd = new Intl.NumberFormat('en-US', {style: 'currency', currency: 'USD'});
                      return usd.format(1234.5) === '$1,234.50' &&
                        usd.formatRangeToParts(1, 2).some(p => p.source === 'endRange' && p.value === '2');
                    })();
                    """);
            phase("ES module evaluation", () -> context.eval("""
                    export function answer() { return 42; }
                    globalThis.moduleAnswer = answer();
                    """, "smoke.mjs", true));
            check(context, "ES module result", "globalThis.moduleAnswer === 42");
            check(context, "template and direct eval", """
                    (function () {
                      let value = 42;
                      return `${eval('value')}` === '42';
                    })();
                    """);
            check(context, "eval identity and with closure", """
                    (function () {
                      var value = 'outer';
                      var object = {value: 'inner'};
                      with (object) {
                        return eval('() => value')() === 'inner';
                      }
                    })();
                    """);
            check(context, "Atomics", """
                    (() => {
                      const data = new Int32Array(new SharedArrayBuffer(4));
                      Atomics.store(data, 0, 41);
                      Atomics.pause();
                      return Atomics.add(data, 0, 1) === 41 && Atomics.load(data, 0) === 42;
                    })();
                    """);
        }
        try (JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setTemporalEnabled(true));
             JSContext context = runtime.createContext()) {
            check(context, "Temporal exact integer conversions", """
                    Temporal.Duration.from('PT1H').total('seconds') === 3600 &&
                      new Temporal.Instant(-1n).toZonedDateTimeISO('UTC').year === 1969;
                    """);
        }
        try (JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setJavaInteropEnabled(true));
             JSContext context = runtime.createContext()) {
            check(context, "Java.type class lookup and overloaded method calls", """
                    const ArrayList = Java.type('java.util.ArrayList');
                    const list = new ArrayList();
                    list.add('second');
                    list.add(0, 'first');
                    list.size() === 2 && list.get(0) === 'first' && list.get(1) === 'second';
                    """);
        }
    }

    private static void phase(String name, Runnable check) {
        System.out.println("BEGIN: " + name);
        check.run();
        System.out.println("END: " + name);
    }

    private static void checkAndroid10RuntimeApis(JSContext context) {
        check(context, "fractional radix conversion", "(10.5).toString(2) === '1010.1'");
        JSValue[] arguments = {context.eval("'value'"), context.eval("42")};
        if (!"value 42".equals(new ConsoleFormatter(context).formatArguments(arguments))) {
            throw new AssertionError("Console argument formatting failed");
        }
        Object object = context.eval("({ answer: 42 })").toJavaObject();
        Object array = context.eval("[1, 2, 3]").toJavaObject();
        if (!(object instanceof java.util.Map<?, ?> values) || !Double.valueOf(42).equals(values.get("answer"))
                || !(array instanceof java.util.List<?> list) || !list.equals(java.util.List.of(1, 2, 3))) {
            throw new AssertionError("JavaScript object conversion failed on the Android 10 API path");
        }

        context.clearMicrotaskFailures();
        context.setMicrotaskFailureCallback(null);
        context.recordMicrotaskFailure(new IllegalStateException("Android 10 logging probe"));
        if (context.getMicrotaskFailures().size() != 1) {
            throw new AssertionError("Microtask failure logging failed on the Android 10 API path");
        }
        context.clearMicrotaskFailures();
        System.out.println("PASS: Android 10 runtime APIs");
    }

    private static void checkBufferReservations() {
        try (JSRuntime runtime = new JSRuntime(new JSRuntimeOptions().setMaxDataBlockBytes(1024))) {
            var accounting = runtime.getMemoryAccounting();
            // Clear without enqueueing, so recovery must scan the outstanding reservations.
            var cleared = accounting.reserve(runtime, 512);
            var live = accounting.reserve(runtime, 512);
            cleared.clear();
            if (accounting.reserve(runtime, 512) == null || live.bytes() != 512
                    || accounting.getReservedBytes() != 1024 || accounting.reserve(runtime, 1) != null) {
                throw new AssertionError("Incorrect buffer accounting after collection");
            }
        }
    }

    private static void checkByteArrayAccess() {
        byte[] bytes = new byte[5];
        ByteArrayAccess.write32(bytes, 1, 0x89ABCDEF);
        if (ByteArrayAccess.read32(bytes, 1) != 0x89ABCDEF
                || bytes[1] != (byte) 0xEF || bytes[4] != (byte) 0x89) {
            throw new AssertionError("Little-endian 32-bit write or unaligned read failed");
        }
        ByteArrayAccess.write16(bytes, 1, 0x89AB);
        if (ByteArrayAccess.read16(bytes, 1) != 0x89AB
                || bytes[1] != (byte) 0xAB || bytes[2] != (byte) 0x89) {
            throw new AssertionError("Little-endian 16-bit write or unaligned read failed");
        }
        byte[] expectedBytes = bytes.clone();
        try {
            ByteArrayAccess.write32(bytes, 2, 0);
            throw new AssertionError("Out-of-range write succeeded");
        } catch (IndexOutOfBoundsException expected) {
            if (!java.util.Arrays.equals(bytes, expectedBytes)) {
                throw new AssertionError("Out-of-range write changed the array", expected);
            }
        }
        byte[] wide = new byte[9];
        ByteArrayAccess.write64(wide, 1, 0x89ABCDEF01234567L);
        if (ByteArrayAccess.read64(wide, 1) != 0x89ABCDEF01234567L
                || wide[1] != 0x67 || wide[8] != (byte) 0x89) {
            throw new AssertionError("Little-endian 64-bit write or unaligned read failed");
        }
        System.out.println("PASS: unaligned byte-array access");
    }

    private static void checkDesugaredLibrary() {
        java.util.List<String> values = new java.util.ArrayList<>(java.util.List.of("first", "second"));
        if (!values.stream().toList().equals(values)) {
            throw new AssertionError("Stream.toList lost elements");
        }
        if (!java.util.Arrays.equals(values.toArray(String[]::new), new String[]{"first", "second"})) {
            throw new AssertionError("Collection.toArray(IntFunction) lost elements");
        }
        if (!java.util.Map.copyOf(java.util.Map.of("key", "value")).get("key").equals("value")) {
            throw new AssertionError("Map.copyOf lost entries");
        }
        if (!java.time.LocalDate.of(2024, 2, 28).plusDays(1).toString().equals("2024-02-29")) {
            throw new AssertionError("java.time date arithmetic failed");
        }
        System.out.println("PASS: desugared Java library APIs");
    }

    private static void check(JSContext context, String name, String script) {
        try {
            String result = context.eval(script).toString();
            if (!"true".equals(result)) {
                throw new AssertionError("Expected true, got " + result);
            }
            System.out.println("PASS: " + name);
        } catch (RuntimeException | Error e) {
            throw new AssertionError("Failed: " + name, e);
        }
    }
}
