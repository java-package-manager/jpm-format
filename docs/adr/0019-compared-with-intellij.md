# 0019. Compared with IntelliJ again

Status: accepted; amends [0012](0012-a-style-of-its-own.md)

## Context

ADR 0012 removed the check that counted the lines that differ from IntelliJ's formatter, with the `"intellij"` style. Since then every
change to the layout was judged by the code it was made for, and nobody saw what else moved. A formatter that picks line breaks is
never done, as Java has more shapes than rules. IntelliJ's formatter has seen most of them, so where the two disagree and no decision
says why, jpm-format is probably wrong.

## Decision

- `checks/Parity.java` is back. IntelliJ formats jpm-format's output, and the lines it changes are counted: IntelliJ keeps nearly all line
  breaks, so what it changes is indents, spaces and Javadoc, not which breaks jpm-format picked. The count may only go down.
- How many lines differ when both format the original code is only printed. Nearly all of those are decisions of ADR 0014 and 0018.
- It runs with two blank lines kept and arrays 8 in, as IntelliJ does: both are settings.
- A difference is either fixed or listed here or in another ADR.

These differences are on purpose:

- What ADR 0012, 0014 and 0018 decide: lines end at the width; an operator starts its line; parameters are 8 in with the `)` on its own;
  a `)` starts a line if the first argument does; a value starts after its `=`; a break after `->` stays; a comment after an
  annotation stays on its line; lambda bodies are one indent in.
- A line break inside a part that is itself on a continuation line goes one step further in: the `&&` in the parentheses of an `||`, or
  the arguments of a call after a `:`, with their `)`. IntelliJ has both in one column, which hides what belongs together.
- `/** Text. */` stays on one line. IntelliJ writes it on three.
- Blank lines in text blocks are empty. IntelliJ indents them, which leaves spaces at the end of the line.

- A block in the middle of a `case X:` group has the indent of the statements before it. IntelliJ puts it in the column of the `case`,
  to the left of them.

What the comparison found is fixed: what follows the block that a `case X:` group starts with, mostly a `break`, is in the column of its `}`; interfaces on a second line are in the column of `implements`, `extends` or `permits`; the labels
of a `case` count the `->` after them; in Javadoc `</pre>` has a space before it, text starts on the line after `/**` if there are
several, `*/` has a line of its own, and the parameter types of a `{@link` that ends its line have a space after each comma.

## Consequences

- A change to the layout that moves away from IntelliJ fails in CI. If that is wanted, this list and the baseline change with it.
- IntelliJ's builds differ in details, so CI uses the one the baseline was measured with.
