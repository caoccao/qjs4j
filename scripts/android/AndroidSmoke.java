import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSRuntime;
import com.caoccao.qjs4j.utils.ByteArrayAccess;

public final class AndroidSmoke {
    public static void main(String[] args) {
        checkByteArrayAccess();
        checkDesugaredLibrary();
        try (JSRuntime runtime = new JSRuntime(); JSContext context = runtime.createContext()) {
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
            check(context, "Array sort", "[3, 1, 2].sort().join(',') === '1,2,3'");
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
            check(context, "Unicode lexer and RegExp", """
                    const\u2003\u03A9 = /(?<word>\\p{Script=Greek}+)/u.exec('\u03A9').groups.word;
                    \u03A9 === '\u03A9';
                    """);
            check(context, "Intl.PluralRules", "new Intl.PluralRules('en').select(1) === 'one'");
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
                      return Atomics.add(data, 0, 1) === 41 && Atomics.load(data, 0) === 42;
                    })();
                    """);
        }
        System.out.println("Android ART smoke OK");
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
