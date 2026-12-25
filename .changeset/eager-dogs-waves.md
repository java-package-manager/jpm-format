---
"jpm-format": minor
---

14 more of IntelliJ's inspections. Ten find redundant code, nearly all with a fix: calls that change nothing on strings, streams and collections (`StringOperationCanBeSimplified`, `RedundantStreamOptionalCall`, `RedundantCollectionOperation`), arrays created for variable arguments, type arguments the compiler infers, boxing and unboxing it does itself, exceptions nothing throws (`RedundantThrows`), inner classes that can be static and fields that can be local variables. `BigDecimalEquals` and `WaitNotInLoop` find likely bugs. `ArrayEquality` and `SubtractionInCompareTo` are off by default, as in IntelliJ
