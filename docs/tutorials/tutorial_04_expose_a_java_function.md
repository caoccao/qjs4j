# Tutorial 04: Expose a Java Function

In this tutorial, we are going to learn the following.

* Expose a Java price list through a JavaScript function.
* Report an unknown drink to the calling script.

## Preparation

We open a fresh context as in [Tutorial 01](tutorial_01_run_javascript.md) and add both snippets to its `try` block.

Our café keeps its prices in Java. A native function lets the checkout script ask for one price at a time.

## Register the Price Lookup

* We wrap our Java lookup in a `JSNativeFunction` and publish it under the name `priceOf`.

```java
Map<String, Integer> prices = Map.of("tea", 225, "coffee", 300);
JSNativeFunction priceOf = new JSNativeFunction(context, "priceOf", 1, (childContext, receiver, arguments) -> {
    if (arguments.length == 0 || !(arguments[0] instanceof JSString drink)) {
        return ctx.throwTypeError("Expected a drink name");
    }
    Integer price = prices.get(drink.value());
    if (price == null) {
        return childContext.throwRangeError("Unknown drink: " + drink.value());
    }
    return JSNumber.of(price);
});
context.getGlobalObject().set("priceOf", priceOf);
System.out.println("Tea and coffee = " + context.eval("priceOf('tea') + priceOf('coffee')"));
```

* The output is as follows.

```text
Tea and coffee = 525
```

The `1` sets the function’s JavaScript `length` property. The script can still call it with any number of arguments, so we check for a drink name before looking up the price.

## Order a Drink Outside the Menu

* We append a script that catches the `RangeError` raised by our callback.

```java
System.out.println(context.eval("""
        try {
          priceOf('cocoa');
        } catch (error) {
          error.name + ': ' + error.message;
        }
        """));
```

* The output is as follows.

```text
RangeError: Unknown drink: cocoa
```

Returning `childContext.throwRangeError(...)` from the callback raises the error in the calling script. The `catch` block can read its name and message.

## Conclusion

We’ve exposed our Java price list to a script and handled an unknown drink in JavaScript. Next we’ll catch a script error in Java. [Tutorial 05: Handle Script Errors](tutorial_05_handle_script_errors.md)

The source code for this tutorial is available in [Tutorial04ExposeAJavaFunction.java](../../src/test/java/com/caoccao/qjs4j/tutorials/Tutorial04ExposeAJavaFunction.java).
