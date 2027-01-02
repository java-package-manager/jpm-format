# 0012. A style of its own

Status: accepted; which line breaks stay is amended by [0014](0014-sensible-line-breaks-stay.md), and
the comparison with IntelliJ is back ([0019](0019-compared-with-intellij.md))

## Context

jpm-format followed IntelliJ's default code style (ADR 0006), which keeps the line breaks the code has. So two people's code looks different after formatting, a chain of
eight calls stays on one line of 200 columns, and a lambda keeps whatever shape it was typed in. Reviews then discuss what a
formatter is there to settle. IntelliJ's settings for this ("wrap if long", "chop down") wrap every part on its own terms and
make lambdas and long chains harder to read. Palantir Java Format and its fork open-java-format show that choosing all line
breaks works, but they cannot be built on: they need javac's internals and a second layout engine (ADR 0006).

## Decision

- `java.style` is `"jpm"` by default. It uses the layout engine of ADR 0006 for spacing and indents, and chooses the line
  breaks itself (`Breaks`), from the syntax tree and the width: how the code was broken before does not matter. The rules are
  in [docs/rules.md](../rules.md#the-jpm-style).
- The `"intellij"` style is gone, with the check that counted the lines that differ from IntelliJ's formatter. IntelliJ's was only
  chosen as it read better than Palantir's and Google's. Two styles in one engine meant that every change had to work for both, and
  that the engine kept rules only IntelliJ needs.
- Nothing is done because IntelliJ does it. What the engine still had of that is gone where code reads better without: parameters
  lined up under their parenthesis, lambda bodies two indents further in, comments after annotations moved to the next line.
- Three rules that went with the `"intellij"` style are back, as they read better in this one too: `EmptyBodies`,
  `KeepBlankLines` and `LineCommentSpacing`. Each can be turned off by itself.
- Parameters, record components and arguments that do not fit get a line each, with the `)` on its own, rather than sharing the
  next line: a list is read from top to bottom, and adding to it changes one line. Only the values of a format string share one,
  while it ends within 75% of the line width: a few short values read as one phrase, many do not.
- There are no settings for single constructs, only the numbers: line width, indents, tabs and blank lines kept.
- The width is 120, blocks are 4 in and wrapped lines 8, as in the Palantir and open-java-format styles, so that
  switching changes as little as possible.
- What a person wrote as a table or a list stays one: enum constants and the rows of an array keep their lines. A statement
  with a comment in the middle is left as written, as the comment belongs to a place in it.
- `//` comments past the width are split at a space (`LongText`). Strings are not, however long they are: splitting them left short
  pieces in strings that somebody had already split, and a string in one piece can be searched for. Modifiers are sorted (`ModifierOrder`). Javadoc's lines are not wrapped anew, but its tags are sorted
  and lined up, and its paragraphs separated by `<p>`, which HTML needs (`JavadocLayout`).
- The layout runs until its output no longer changes, at most twice more, so that formatting twice gives what formatting once
  gives.
- More fixes that cannot change what the code does are applied without being named in `linter.quickFix`:
  `MissingOverrideAnnotation`, `FullyQualifiedNameCanBeImported`, `RedundantSuppression`, `RedundantTypeArguments`,
  `Convert2Diamond` and `RedundantCast`.
- `MissingContract` is applied, too: it adds an `@Contract` where there is none. One that is there is only reported if it is wrong or
  says too little, and never changed unless asked: formatting would undo what a person corrected, or hide that the body is
  what is wrong.
- `MissingUnmodifiable` is applied in the same way. It looks at every method that is not private and cannot be overridden, not
  only at those a module exports: `@Unmodifiable` is part of the type a caller works with, also within a module. A method that can
  be overridden is left alone, as nothing binds the override to what this body returns.

## Consequences

- The next format after the update changes much of a project that used the default. There is no way back but an older
  version.
- IDEs' own formatters disagree with jpm-format; its language server formats in the IDE.
