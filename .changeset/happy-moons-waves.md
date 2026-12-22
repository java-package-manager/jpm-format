---
"jpm-format": minor
---

ConstantValue, DataFlowIssue, Nullability and inferred contracts follow variables through loops and try blocks, simple arithmetic on integers (n + 1, n % 4, i++, the length of arrays, strings and collections) and how two integers compare, and know that equals is false for null. Nullability no longer reports what is only null on a path that may not exist, in methods with very many paths
