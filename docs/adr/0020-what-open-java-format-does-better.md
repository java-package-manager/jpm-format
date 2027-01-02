# 0020. What open-java-format does better

Status: accepted; amends [0014](0014-sensible-line-breaks-stay.md) and [0019](0019-compared-with-intellij.md)

## Context

service-io (422 Java files) was formatted with open-java-format and with the `jpm` style, both from the same code, and the line breaks compared:
those that only jpm-format added, as the ones the code already has stay by decision. Apart from where the `)` goes there were 214.

## Decision

Adopted, as it shows better what belongs together:

- Arguments without line breaks that do not fit after the call, but together on the next line, go there. They filled the lines before, which left the last
  ones alone: `Expect.that(failed,` and the message below. Values after a `=` already did this.
- If the first argument is broken itself and another starts a line after it, all start below the call, also if the code had it otherwise. Before, the first hung from the end of the call's
  line, and its parts were further in than the arguments after it.
- The last call of a chain starts a line if it stays whole there, instead of a break inside its parentheses. Not if another call has arguments, too.
- `.stream()` stays on the line of what it streams.

Not adopted:

- A line per argument, and joining the line breaks the code has: ADR 0014 and 0018 measured what that costs.
- The `)` right after the last argument or parameter, where the first starts a line: it sets a declaration apart from its body.
- A break after `=` before breaking the value: ADR 0018.

The same comparison on worlds (114 Java files) showed mistakes that service-io does not have, which are fixed, too. They were at odds with
ADR 0018 rather than with open-java-format, which has some of them itself:

- What follows a `)` that starts a line stays there, as in `).key(key)`, also after a `new`, and when the `)` closes nested calls. If not all of it
  fits, each call gets a line.
- A `try`, loop or `synchronized` with a block stays on the line of its `if` or `else`, where the code has it.
- A chain of `? :` that does not fit has a line for each, instead of filling the last.

## Consequences

- Calls that took two lines with filled arguments take three, the last with the `)`.
- IntelliJ changes 588 lines instead of 610, as what follows a broken first argument no longer hangs in another column. New among them are calls
  in the parentheses of a condition, whose arguments IntelliJ puts in the column of the `&&` before them: a difference that ADR 0019
  lists as intended.
