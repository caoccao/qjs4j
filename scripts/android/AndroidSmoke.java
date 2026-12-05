import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSRuntime;
import com.caoccao.qjs4j.utils.ByteArrayAccess;

public final class AndroidSmoke {
    public static void main(String[] args) {
        checkByteArrayAccess();
        try (JSRuntime runtime = new JSRuntime(); JSContext context = runtime.createContext()) {
            check(context, "Array sort", "[3, 1, 2].sort().join(',') === '1,2,3'");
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
