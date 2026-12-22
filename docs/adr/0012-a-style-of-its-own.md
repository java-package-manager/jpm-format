# 0012. A style of its own is the default

Status: accepted

## Context

The IntelliJ style keeps the line breaks the code has. So two people's code looks different after formatting, a chain of
eight calls stays on one line of 200 columns, and a lambda keeps whatever shape it was typed in. Reviews then discuss what a
formatter is there to settle. IntelliJ's settings for this ("wrap if long", "chop down") wrap every part on its own terms and
make lambdas and long chains harder to read. Palantir Java Format and its fork open-java-format show that choosing all line
breaks works, but they cannot be built on: they need javac's internals and a second layout engine (ADR 0006).

## Decision

- `java.style` is `"jpm"` by default. It uses the layout engine of ADR 0006 for spacing and indents, and chooses the line
  breaks itself (`Breaks`), from the syntax tree and the width: how the code was broken before does not matter. The rules are
  in [docs/rules.md](../rules.md#the-jpm-style).
- `"intellij"` stays, unchanged, and parity with IntelliJ is still measured for it.
- There are no settings for single constructs, only the numbers: line width, indents, tabs and blank lines kept.
- The width is 120, blocks are 4 in and wrapped lines 8, as in the IntelliJ, Palantir and open-java-format styles, so that
  switching changes as little as possible.
- What a person wrote as a table or a list stays one: enum constants and the rows of an array keep their lines. A statement
  with a comment in the middle is left as written, as the comment belongs to a place in it.
- Strings and `//` comments past the width are split at a space (`LongText`); those already split are not joined, as a break in
  them can mean something. Modifiers are sorted (`ModifierOrder`). Javadoc's text is not touched beyond spacing.
- The layout runs until its output no longer changes, at most twice more, so that formatting twice gives what formatting once
  gives.
- More fixes that cannot change what the code does are applied without being named in `linter.quickFix`:
  `MissingOverrideAnnotation`, `FullyQualifiedNameCanBeImported` and `RedundantSuppression`.

## Consequences

- The next format after the update changes much of a project that used the default. `"java": { "style": "intellij" }` keeps the
  old output.
- IntelliJ's own formatter and jpm-format disagree on the default style; jpm-format's language server formats in the IDE.
