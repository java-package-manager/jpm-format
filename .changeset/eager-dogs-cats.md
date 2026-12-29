---
"jpm-format": patch
---

`DataFlowIssue` no longer says that `Objects.requireNonNullElse(a, b)` always fails when nothing is known of its arguments: it only fails if both are null
