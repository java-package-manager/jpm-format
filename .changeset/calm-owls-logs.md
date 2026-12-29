---
"jpm-format": patch
---

`LoggingPlaceholderCountMatchesArgumentCount` no longer counts a last argument such as `failure.cause()` when its type is not known, since it may be the exception
