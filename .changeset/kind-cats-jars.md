---
"jpm-format": patch
---

java.style "eclipse": files are no longer formatted wrongly or reported as crashed at random when several threads run. Eclipse's formatter is not thread-safe, so jpm-format now gives it one file at a time. A crash's message names the formatter's own error instead of InvocationTargetException.
