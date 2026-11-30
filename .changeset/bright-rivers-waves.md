---
"jpm-format": minor
---

`jpm build --native` builds a working native binary: javac runs inside it and reads the platform classes from a JDK 21 on disk (`JPM_JAVA_HOME`, `JAVA_HOME` or `jpm java home 21`). Custom rules, another `java.style` and `jpm format test` run on a JVM from the bundle jar next to the binary (or `JPM_FORMAT_CLASSPATH`), and Spotless's steps (Markdown, Gherkin, `"files"`) in one JVM the binary starts only when a file needs them. Its output is the same as on the JVM.
