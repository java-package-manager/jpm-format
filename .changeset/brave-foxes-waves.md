---
"jpm-format": minor
---

jpm 0.25.0 and newer build jpm-format natively when they install or update it (`"native": true`), so `jpm format`, `jpm format check`, `--stdin` and `jpm check` start a native binary instead of a JVM; `JPM_NATIVE_EXTENSIONS=0` turns it off. Custom rules, another `java.style`, `jpm format test` and Spotless's steps still run on a JVM, with the classpath and `java` jpm passes the binary (`JPM_EXTENSION_CLASSPATH`, `JPM_EXTENSION_JAVA`). Installing jpm-format now needs jpm 0.25.0.
