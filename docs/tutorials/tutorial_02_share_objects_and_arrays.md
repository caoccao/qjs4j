# Tutorial 02: Share Objects and Arrays

In this tutorial, we are going to learn the following.

* Build an order in Java and make it visible to a script.
* Read an item from Java after JavaScript updates the order.

## Preparation

We open a fresh context as in [Tutorial 01](tutorial_01_run_javascript.md) and add both snippets to its `try` block.

Our order now needs a customer and a list of drinks. We can create both in Java and let the script work with them directly.

## Give the Script an Order

* We put the order on the context’s global object so the script can refer to it by name.

```java
JSArray drinks = context.createJSArray(new JSString("tea"));
JSObject order = context.createJSObject();
order.set("customer", new JSString("Ada"));
order.set("drinks", drinks);
context.getGlobalObject().set("order", order);

System.out.println(context.eval("order.customer + ' ordered ' + order.drinks[0]"));
```

* The output is as follows.

```text
Ada ordered tea
```

## Add a Drink from JavaScript

* We append the following code to add a coffee and read it back from Java.

```java
context.eval("order.drinks.push('coffee');");
String secondDrink = drinks.get(1).asString().orElseThrow().value();
System.out.println("Drinks = " + drinks.getLength());
System.out.println("Second drink = " + secondDrink);
```

* The output is as follows.

```text
Drinks = 2
Second drink = coffee
```

`drinks` still refers to the array we put on the order. We use `asString()` because we know the script added a string, then `value()` gives us the Java `String`.

## Conclusion

We’ve passed an order into JavaScript and read a change through our original Java reference. Next we’ll call a JavaScript pricing function. [Tutorial 03: Call JavaScript Functions](tutorial_03_call_javascript_functions.md)

The source code for this tutorial is available in [Tutorial02ShareObjectsAndArrays.java](../../src/test/java/com/caoccao/qjs4j/tutorials/Tutorial02ShareObjectsAndArrays.java).
