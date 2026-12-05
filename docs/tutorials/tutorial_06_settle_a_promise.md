# Tutorial 06: Settle a Promise

In this tutorial, we are going to learn the following.

* Return a pending promise to Java.
* Resolve it from Java and run its queued reaction.

## Preparation

We open a fresh context as in [Tutorial 01](tutorial_01_run_javascript.md) and add both snippets to its `try` block.

Our checkout can take an order before the final price arrives. A promise lets the script prepare a receipt and lets Java supply the price later.

## Wait for a Price

* We save the resolver in the context and return the promise produced by `then()` to Java.

```java
JSPromise receipt = context.eval("""
        const ticket = Promise.withResolvers();
        ticket.promise.then(cents => 'Paid ' + cents + ' cents');
        """).asPromise().orElseThrow();
System.out.println("Before payment = " + receipt.getState());
```

* The output is as follows.

```text
Before payment = PENDING
```

A top-level `eval()` processes queued microtasks before returning. The receipt is still pending because we haven’t supplied the price.

## Deliver the Price from Java

* We append the following code to call the resolver and run the receipt handler.

```java
JSFunction resolve = context.eval("ticket.resolve").asFunction().orElseThrow();
resolve.call(context, JSUndefined.INSTANCE, JSNumber.of(450));
System.out.println("Before processing jobs = " + receipt.getState());
context.processMicrotasks();
System.out.println("After processing jobs = " + receipt.getState());
System.out.println(receipt.getResult());
```

* The output is as follows.

```text
Before processing jobs = PENDING
After processing jobs = FULFILLED
Paid 450 cents
```

Calling the resolver settles `ticket.promise` and queues the `then()` handler. Our Java code holds the promise returned by `then()`. It receives the receipt string when `processMicrotasks()` runs the handler.

## Conclusion

We’ve completed a pending payment from Java and read the value produced by a promise reaction. Next we’ll load our pricing rule from a module. [Tutorial 07: Load ES Modules](tutorial_07_load_es_modules.md)

The source code for this tutorial is available in [Tutorial06SettleAPromise.java](../../src/test/java/com/caoccao/qjs4j/tutorials/Tutorial06SettleAPromise.java).
