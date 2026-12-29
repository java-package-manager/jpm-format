---
"jpm-format": minor
---

`jpm format` removes redundant type arguments of calls (RedundantTypeArguments) and redundant casts (RedundantCast), and replaces explicit type arguments with the diamond (Convert2Diamond), by default. The rules no longer report what could change the code: type arguments without which a call's parameters would get other types or `new` would call another constructor, and casts that decide which overload a lambda is passed to
