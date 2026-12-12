---
"jpm-format": patch
---

`UnusedDeclaration` and `WeakerAccess` leave alone the methods and fields JUnit finds by name: the factories of `@MethodSource` and `@FieldSource` (with or without a value, and as `Type#name`), the conditions of `@EnabledIf` and `@DisabledIf`, and JUnit 3's `test...` methods of a `TestCase`
