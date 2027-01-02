# 0014. Sensible line breaks stay

Status: accepted; amends [0012](0012-a-style-of-its-own.md); what fits on a line is amended by
[0018](0018-line-breaks-stay-in-what-fits.md)

## Context

The `jpm` style chose every line break from the syntax tree and the width, and never looked at those the code had. On service-io (405 Java
files, 1,207 lines past 120 columns) that made a diff of 9,889 added and 3,457 removed lines. What made the code harder to read, with
the lines each kind added there on balance, before and after this decision (a line can count twice):

| What                                                                                      | Before | After |
| ----------------------------------------------------------------------------------------- | ------ | ----- |
| A line for each argument, parameter or component, however short: `null,` `null,` `0,` `1` | 6,871  | 1,460 |
| A line with nothing but closing brackets, one per nested call                             | 1,284  | 343   |
| A line that ends at an opening parenthesis                                                | 1,173  | 445   |
| A line per call of a chain that fits, because its last dot was past column 80             | 868    | 258   |

Also: names and URLs that were grouped by meaning (`new Plugin("Bolt", "Bolt-1.2.37.jar",`, the URL, the hash) lost their groups; a block after
a one-line `if` or a call went one indent deeper, and with it everything in it; and a chain after a lambda, `}).toList()`, was
taken apart from its first dot on.

## Decision

- What fits on a line is still joined, spacing, indents and blank lines are still jpm-format's, and there are still no settings for single
  constructs, except the indent of an array's elements (`java.arrayIndentWidth`), which many projects have at 8.
- What does not fit keeps the breaks the code has between its parts (arguments, parameters, operators, `? :`, calls of a chain, after `=`
  and `->`), as long as the lines fit. A line that does not is broken once more, and what is left over joins the next line.
- Code without breaks gets as few as it needs: arguments fill the lines from the call on, with the `)` right after the last. If the
  first argument starts a line, because the code has it so or because it does not fit, the `)` always gets its own, however it was typed.
  Parameters and record components start on a line of their own, as few and as even as possible, with the `)` on its own, which keeps them
  apart from the body.
- A chain that the code has on several lines stays on them, also when it would fit on one: that is how a long expression is told
  apart from a short one. One that fits and has no breaks is no longer broken past column 80.
- A lambda, class or `switch` that is the only argument with a block still moves up to the line of its call.

## Consequences

- The same code typed in two ways can look different after formatting, where it does not fit on a line. That was the point of 0012;
  diffs people have to read, and lists they grouped, count for more.
- service-io's diff is 3,756 added and 1,722 removed lines. Nearly all of that is lines past 120 columns; the text apart from whitespace is
  the same as before.
- The layout is stable: formatting twice gives what formatting once gives, which `JpmStyleTest` checks at many widths.
