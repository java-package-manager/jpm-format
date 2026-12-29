---
"jpm-format": minor
---

`SimplifyStreamApiCallChains` also reports `List.of(a, b).stream()`, which is `Stream.of(a, b)`, and its fix keeps explicit type arguments
