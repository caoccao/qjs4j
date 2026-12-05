# Tutorial 01: Run JavaScript

In this tutorial, we are going to learn the following.

* Evaluate a JavaScript expression from Java.
* Keep an order open across two evaluations.

## Preparation

We start with a Java application that already includes qjs4j. We add these imports to the class that contains our `main` method.

```java
import com.caoccao.qjs4j.core.JSContext;
import com.caoccao.qjs4j.core.JSRuntime;
import com.caoccao.qjs4j.core.JSValue;
```

## Evaluate an Expression

A `JSRuntime` owns the engine resources. We create a `JSContext` in that runtime to hold our script’s variables and global object. Our café charges 225 cents for a cup of tea. Let’s calculate the price of two cups.

* We start with this code in our Java `main` method.

```java
try (JSRuntime runtime = new JSRuntime(); JSContext context = runtime.createContext()) {
    JSValue total = context.eval("225 * 2");
    System.out.println("Total in cents = " + total);
}
```

* The output is as follows.

```text
Total in cents = 450
```

`eval()` returns the value of the expression as a `JSValue`. Java prints its text representation when we add it to the label.

## Keep the Order Open

An order can change. We can give its quantity a name in JavaScript and refer to it when the customer adds another cup.

* We append the following code inside the same `try` block.

```java
context.eval("let cups = 2;");
JSValue newTotal = context.eval("cups += 1; cups * 225;");
System.out.println("Updated total in cents = " + newTotal);
```

* The output is as follows.

```text
Updated total in cents = 675
```

The second script sees `cups` from the first and returns the value of its last expression. When we leave the `try` block, Java closes the context and then the runtime.

## Conclusion

We’ve calculated an order total and kept its quantity between calls to `eval()`. Next we’ll share the order between Java and JavaScript. [Tutorial 02: Share Objects and Arrays](tutorial_02_share_objects_and_arrays.md)

The source code for this tutorial is available in [Tutorial01RunJavaScript.java](../../src/test/java/com/caoccao/qjs4j/tutorials/Tutorial01RunJavaScript.java).
