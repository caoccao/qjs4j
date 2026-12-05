# Tutorial 05: Handle Script Errors

In this tutorial, we are going to learn the following.

* Catch a JavaScript exception at the Java evaluation boundary.
* Correct the input and use the same context again.

## Preparation

We open a fresh context as in [Tutorial 01](tutorial_01_run_javascript.md) and add both snippets to its `try` block.

An order with zero cups should never reach the till. We’ll let JavaScript enforce the rule and let Java decide what to do when an order fails.

## Reject an Invalid Quantity

* We define the rule in JavaScript and try to place an empty order from Java.

```java
context.eval("""
        function totalFor(cups) {
          if (!Number.isInteger(cups) || cups < 1) {
            throw new RangeError('Expected a positive whole number of cups');
          }
          return cups * 225;
        }
        """);
try {
    context.eval("totalFor(0)");
} catch (JSException error) {
    System.out.println("Order declined: " + error.getErrorValue());
}
```

* The output is as follows.

```text
Order declined: RangeError: Expected a positive whole number of cups
```

When an exception escapes the script, `eval()` throws `JSException` in Java. `getErrorValue()` gives us the original JavaScript value, which in this case is a `RangeError`.

## Correct the Order

* We append a second call with a valid quantity.

```java
System.out.println("Corrected total = " + context.eval("totalFor(3)"));
```

* The output is as follows.

```text
Corrected total = 675
```

The first call failed, but `totalFor` is still defined in our context. We can submit the corrected quantity without initializing the menu again.

## Conclusion

We’ve caught a script error in Java and used the same context for a corrected order. Next we’ll collect a result that arrives later. [Tutorial 06: Settle a Promise](tutorial_06_settle_a_promise.md)

The source code for this tutorial is available in [Tutorial05HandleScriptErrors.java](../../src/test/java/com/caoccao/qjs4j/tutorials/Tutorial05HandleScriptErrors.java).
