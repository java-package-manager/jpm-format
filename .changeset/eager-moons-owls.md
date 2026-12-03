---
"jpm-format": patch
---

IntelliJ style: an `else` after a statement without braces goes on its own line (`if (a) b(); else c();` becomes two lines), and so does the body of a `for` without braces that spans several lines (`for (...) for (...) { ... }`), as IntelliJ writes them
