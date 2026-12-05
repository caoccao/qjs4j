# Tutorial 07: Load ES Modules

In this tutorial, we are going to learn the following.

* Export a pricing rule and import it from a checkout module.
* Load the modules from a directory chosen by Java and read the finished receipt.

## Preparation

We create `src/test/resources/tutorials` in our Java project and save the two modules below in that directory. We run the Java example with our project root as its working directory.

## Export the Pricing Rule

* We put the calculation in `pricing.mjs` so other scripts can import it by name.

```js
export function subtotal(unitPrice, cups) {
  return unitPrice * cups;
}
```

## Import the Rule in the Checkout

* We save `checkout.mjs` beside `pricing.mjs`. Java will supply the `order` object. We publish the completed receipt on `globalThis` so Java can read it.

```js
import { subtotal } from './pricing.mjs';

const total = subtotal(order.unitPrice, order.cups);
globalThis.receipt = order.drink + ': ' + total + ' cents';
```

## Run the Checkout from Java

* We give the runtime a file-system loader rooted at the directory containing the two modules. Then we place our order in the context and evaluate the entry module.

```java
Path root = Path.of("src", "test", "resources", "tutorials").toAbsolutePath();
Path entry = root.resolve("checkout.mjs");
JSRuntimeOptions options = new JSRuntimeOptions().setModuleLoader(new JSFileSystemModuleLoader(root));
try (JSRuntime runtime = new JSRuntime(options); JSContext context = runtime.createContext()) {
    JSObject order = context.createJSObject();
    order.set("drink", new JSString("tea"));
    order.set("unitPrice", JSNumber.of(225));
    order.set("cups", JSNumber.of(3));
    context.getGlobalObject().set("order", order);

    context.eval(Files.readString(entry), entry.toString(), true);
    System.out.println(context.getGlobalObject().get("receipt"));
}
```

* The output is as follows.

```text
tea: 675 cents
```

The `true` argument selects module mode. Passing the entry file’s path gives qjs4j a base for `./pricing.mjs`. The loader checks that the imported file’s real path is inside `root`.

## Conclusion

We’ve built a checkout in which Java supplies the order and chooses the module directory. JavaScript imports the pricing rule, calculates the total, and hands the receipt back to Java.

The complete example is available in [Tutorial07LoadESModules.java](../../src/test/java/com/caoccao/qjs4j/tutorials/Tutorial07LoadESModules.java), [checkout.mjs](../../src/test/resources/tutorials/checkout.mjs), and [pricing.mjs](../../src/test/resources/tutorials/pricing.mjs).
