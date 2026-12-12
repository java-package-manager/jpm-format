---
"jpm-format": patch
---

`WeakerAccess` and `UnusedDeclaration` run in modular projects whose tests have no `module-info.java`: the tests are now attributed as part of the main module (`--patch-module`), as jpm compiles them, instead of failing to see the main sources and skipping both rules with "javac reported errors in the project's sources"
