# 0017. A formatter from a branch is built with its own build

Status: accepted

## Context

`java.style` takes a Git repository, which jpm builds as a dependency. The formatters people want an unreleased version of, Palantir Java
Format and google-java-format, build with Gradle and Maven, and jpm builds neither.

## Decision

- For a `#<ref>` jpm-format fetches the commit itself. A repository with a `project.jsonc` still goes to jpm. In another, it looks for the
  module that has Palantir's or google-java-format's `Formatter` class, and runs the repository's Gradle or Maven, with its wrapper if
  there is one, for that module's jar and its runtime classpath. Tests are not run.
- Gradle gets an init script with one task that copies the jars; Maven has `dependency:copy-dependencies`. Neither changes the
  repository's files.
- The jars are kept by commit, outside the project, beside the native tools (ADR 0009). The build happens in a folder that is moved into
  place when it is done, so a build that failed leaves nothing.
- The commit of a branch is looked up once a day, and is part of the key of cached results. Without a connection the last one is used.
- The build runs on JDK 21: the Gradle of a repository often does not know the newest Java yet.
- `@<version>` stays with jpm. Releases of both formatters are on Maven Central.

## Rejected

- Building them in jpm: it would be a second way to have Gradle projects as dependencies, for one use.
- Generating a `project.jsonc` with `jpm import`: annotation processors and generated sources of Palantir's build do not survive it.
