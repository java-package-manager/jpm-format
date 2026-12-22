# 0005. Decisions in individual rules

Status: accepted

## Decision

- `UnusedPrivateMember`: a record's components appear as private fields; they are its API, not unused
  state.
- `UnnecessaryModifier`: local classes are not members.
- `Deprecation`: what it reports is a subset of javac's `deprecation` and `removal` warnings, so `RedundantSuppression`,
  which asks javac, never calls a suppression it needs redundant. It reads the two keys itself: as aliases they would
  each suppress both kinds, and turn `RedundantSuppression` off for them. Like javac, it reports overriding a deprecated
  method, abstract ones included. Unlike javac, it reports nothing in deprecated code, elements marked for removal
  included.
- `LicenseHeader`: in a file without a package, the other leading comments (such as a class's Javadoc)
  are kept.
- `JavadocLayout`: when IntelliJ (2026.3) changes the Javadoc of a top-level type that has a `@formatter:off`
  comment, it leaves the Javadoc between the two as it is, and formats it when it runs again. jpm-format formats
  it the first time: a file `jpm format` wrote must pass `jpm format --check`, so its output may not depend on
  whether the type's Javadoc was formatted already. This is 140 of the lines the parity check counts, in
  commons-lang3's `ObjectUtils`.
- `JavadocLayout`: a block tag with nothing after its name and a list on the next line (`@return`, then `<ul>`)
  takes the list up, and IntelliJ keeps the indentation of the lines after it; formatted again, it strips them,
  as for a list on the tag's line. jpm-format gives the second result the first time, so its output passes
  `--check`; 20 of the lines the parity check counts.
