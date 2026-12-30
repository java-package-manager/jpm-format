# Roadmap

What jpm-format does not do yet. jpm's own plan is in its
[ROADMAP.md](https://github.com/java-package-manager/jpm/blob/main/ROADMAP.md).

## Lint

Each rule only reports what is certain, with a fix where one is mechanical.

- [ ] **The rest of IntelliJ's inspections**: `docs/inspections.md` lists what is there. Of those on by default for Java, these are
      not: `AnonymousHasLambdaAlternative`, `IfStatementMissingBreakInLoop`, `ListRemoveInLoop`, `MismatchedJavadocCode`,
      `ObjectsEqualsCanBeSimplified`, `ReplaceNullCheck`, `SlowListContainsAll`, `SuspiciousInvocationHandlerImplementation` and
      `WriteOnlyObject`, and a few that need more than one file or a framework. Inspections about chains of calls and older ways to
      write something only know the common forms, not all that IntelliJ does.
