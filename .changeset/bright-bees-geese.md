---
"jpm-format": patch
---

`Nullability` no longer reports what `Objects.requireNonNull` and other methods with a contract return when their argument is a call's result, as in `Objects.requireNonNull(services.load(Service.class))`
