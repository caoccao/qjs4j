import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSRuntime;

public final class AndroidSmoke {
    public static void main(String[] args) {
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
