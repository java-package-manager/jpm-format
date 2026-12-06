---
"jpm-format": minor
---

jpm 0.24.0 and newer build jpm-format natively when they install or update it (`"native": true`), so `jpm format`, `jpm format check`, `--stdin` and `jpm check` start a native binary instead of a JVM; `JPM_NATIVE_EXTENSIONS=0` turns it off. Custom rules, another `java.style`, `jpm format test` and Spotless's steps still run on a JVM, whose classpath the binary asks jpm for once. Installing jpm-format now needs jpm 0.24.0.
