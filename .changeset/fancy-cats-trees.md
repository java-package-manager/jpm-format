---
"jpm-format": patch
---

`Nullability` knows from the class files of libraries and the JDK which of their constants are never `null`, such as `Locale.US`. So it no longer reports `audience.getOrDefault(Identity.LOCALE, Locale.US)`, whose `@Contract` says `_, !null -> !null`
