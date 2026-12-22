---
"jpm-format": patch
---

Faster and with less memory: the native binary starts in 10 ms instead of 120 ms, as it no longer reads all of itself on every start, formatting takes about a third less CPU, and files checked together share one parser
