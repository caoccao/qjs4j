# QuickJS to Java Migration Status

The port of QuickJS to Java is complete: every QuickJS subsystem has a Java counterpart, and the engine targets
ES2024. This page says where each kind of status information lives, so that none of it has to be repeated here and go
stale.

| Question | Where the answer is |
|---|---|
| Which language features and built-ins exist | [`FEATURES.md`](FEATURES.md) |
| What is still open, and where qjs4j deliberately differs from QuickJS or V8 | [`TODO.md`](TODO.md) |
| How each opcode is implemented and which are reserved | [`OPCODE_IMPLEMENTATION_STATUS.md`](OPCODE_IMPLEMENTATION_STATUS.md), [`opcode.md`](opcode.md) |
| How conformance is measured | [`TEST262_PLAN.md`](TEST262_PLAN.md); results are not checked in — run `./gradlew test262` or see the CI `test262-quick-log` artifact |
| How the engine compares with QuickJS and V8 in speed | [`../performance.md`](../performance.md) |
| How the port was done, phase by phase | [`archive/MIGRATION_PHASES.md`](archive/MIGRATION_PHASES.md) (history; some class names in it no longer exist) |

## Beyond QuickJS

Some features QuickJS does not have are implemented, and three of them are off unless the embedder enables them:

| Feature | Enabled by |
|---|---|
| `ShadowRealm` | `JSRuntimeOptions.setShadowRealmEnabled(true)` |
| `Temporal` | `JSRuntimeOptions.setTemporalEnabled(true)` |
| Decorators and `accessor` class members | `JSRuntimeOptions.setDecoratorsEnabled(true)` |

Explicit resource management (`using`, `await using`, `DisposableStack`), `Intl`, iterator helpers and the other
features listed in [`FEATURES.md`](FEATURES.md) are always on.

## Where the Java design departs from the C one

The architecture follows QuickJS: the same opcode numbers, a stack-based interpreter dispatching with a `switch`,
shapes shared by objects built the same way, and a microtask queue for promises. The departures are listed in
[`../../CLAUDE.md`](../../CLAUDE.md) under "Core Architecture Principles" and "Translation notes"; the main ones are
property keys that are not interned (`JSPropertyKey` in place of `JSAtom`), the garbage collector in place of reference
counting, and `JSContext` delegating to package-private collaborators where `quickjs.c` uses file sections.
