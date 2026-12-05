# Tutorial 03: Call JavaScript Functions

In this tutorial, we are going to learn the following.

* Call a JavaScript function with arguments supplied by Java.
* Pass the receiver when a JavaScript method reads `this`.

## Preparation

We open a fresh context as in [Tutorial 01](tutorial_01_run_javascript.md) and add both snippets to its `try` block.

We can define a pricing rule once in JavaScript and call it for each order from Java.

## Call a Function

* We evaluate a function expression and call it with a unit price and a quantity.

```java
JSFunction subtotal = context.eval("(unitPrice, cups) => unitPrice * cups").asFunction().orElseThrow();
JSValue total = subtotal.call(context, JSUndefined.INSTANCE, JSNumber.of(225), JSNumber.of(2));
System.out.println("Two teas = " + total);
```

* The output is as follows.

```text
Two teas = 450
```

The second argument to `call()` supplies the receiver. Our arrow function uses only its two numeric arguments, so we pass `JSUndefined.INSTANCE` as the receiver.

## Call a Method on an Object

* We append a menu item whose method takes the unit price from `this`.

```java
JSObject tea = context.eval("""
        ({
          unitPrice: 225,
          subtotal(cups) { return this.unitPrice * cups; }
        })
        """).asObject().orElseThrow();
JSFunction priceTea = tea.get("subtotal").asFunction().orElseThrow();
System.out.println("Three teas = " + priceTea.call(context, tea, JSNumber.of(3)));
```

* The output is as follows.

```text
Three teas = 675
```

Reading `subtotal` gives us the function. Passing `tea` as its receiver makes `this.unitPrice` read the same property as a JavaScript call to `tea.subtotal(3)`.

## Conclusion

We’ve called JavaScript from Java with both a plain function and an object method. Next we’ll let JavaScript call a Java function. [Tutorial 04: Expose a Java Function](tutorial_04_expose_a_java_function.md)

The source code for this tutorial is available in [Tutorial03CallJavaScriptFunctions.java](../../src/test/java/com/caoccao/qjs4j/tutorials/Tutorial03CallJavaScriptFunctions.java).
