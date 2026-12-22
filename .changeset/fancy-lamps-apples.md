---
"jpm-format": minor
---

New inspections of IntelliJ's: MagicConstant, for numbers written out where one of some constants is asked for, PatternNotApplicable and PatternOverriddenByNonAnnotatedMethod, for JetBrains' @Pattern on something that is no String or missing on an overriding method. NullableProblems also reports a List<@Nullable T> where a List<T> without null is asked for
