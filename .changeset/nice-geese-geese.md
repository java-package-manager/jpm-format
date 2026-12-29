---
"jpm-format": minor
---

`jpm format` writes, completes and corrects `@Contract`: `MissingContract`'s fixes are applied without `linter.quickFix`. It names the complete annotation, such as `@Contract(value = "_ -> new", pure = true)`, also reports methods that are provably pure but have no other contract, and contracts that are wrong or say too little. `Contract` also reports `pure` methods that print, change a collection, or call a method of the same file that changes something. `Contract` also reports `-> fail` on methods that return after calling only what never throws, such as a constructor that sets fields. Methods that are `synchronized` or close resources no longer count as pure
