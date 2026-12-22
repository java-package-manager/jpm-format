---
"jpm-format": minor
---

More nullability and contract checks. Nullability is a warning by default now, and also reports @NonNull where @NullMarked already says so, @Nullable on final fields that are never null, and JDK methods that may return null. New inspections OptionalGetWithoutIsPresent and NotNullFieldNotInitialized, and the rule MissingContract (off by default), which writes inferred contracts as @Contract. DataFlowIssue reports calls that always throw for a number, by the method's body or the JDK's documentation, changes to unmodifiable collections, elements of empty ones, empty Optionals and closed readers. ConstantValue reports comparisons of integers and boolean variables, UnsatisfiedRange follows values and knows @Positive and the like, Contract reports methods that break the contract they override, or their own pure or mutates, and ResultOfMethodCallIgnored reports ignored results of equals, hashCode, toString and compareTo
