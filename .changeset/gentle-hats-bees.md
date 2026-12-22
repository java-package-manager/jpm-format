---
"jpm-format": minor
---

Nullability and method contracts: the rule Nullability (off by default) reports values that may be null where they must not be; the inspections Contract, NullableProblems, UnsatisfiedRange and PatternValidation report breaches of @Contract, nullability annotations, @Range and @Pattern; DataFlowIssue, ConstantValue and ResultOfMethodCallIgnored follow branches and calls, with contracts read from annotations or inferred from method bodies
