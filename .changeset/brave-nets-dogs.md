---
"jpm-format": minor
---

New lint rules: the IntelliJ migrations (PatternVariableCanBeUsed, EnhancedSwitchMigration, ForCanBeForeach, Convert2Diamond, Convert2Lambda, Convert2MethodRef, TextBlockMigration), ResultOfMethodCallIgnored, DataFlowIssue and ConstantValue for certain null checks, UnusedParameter, UnusedAssignment, ClassCanBeRecord, AutoCloseableResource, MissingSerialAnnotation, MathClampMigration, NullnessAnnotations, DuplicateKey and JsonComment, and the project-wide WeakerAccess and UnusedDeclaration (off by default). WrongPackageStatement is an error. LocalCanBeFinal covers variables assigned once, RedundantSuppression more javac keys, unused suppressions of jpm-format's own rules are reported, OnDemandImport fixes static imports, and FullyQualifiedNameCanBeImported imports one of two types with the same name. The language server shows the findings of JSON, YAML, TOML and .properties files, and jpm-ignore works in them.
