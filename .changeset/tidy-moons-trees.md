---
"jpm-format": minor
---

On by default, as warnings: `MissingSinceTag` for what a module exports, `MissingContract` for the same where JetBrains' annotations are on the class or module path, and `MissingSerialAnnotation` for Java 14 and newer; with `--all`, the first two look at code that is not exported, too
