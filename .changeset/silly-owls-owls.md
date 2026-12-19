---
"jpm-format": patch
---

A named module (module-info.java) is attributed with jpm's split of its classpath into module path and class path, as jpm compiles it, instead of every jar on the module path: two jars that are not modules and share a package no longer stop the type-aware rules
