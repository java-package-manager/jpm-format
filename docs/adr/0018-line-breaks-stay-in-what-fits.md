# 0018. Line breaks stay in what fits, too

Status: accepted; amends [0014](0014-sensible-line-breaks-stay.md)

## Context

Since ADR 0014 what does not fit on a line keeps its line breaks, but what fits was still joined, apart from chains. So a condition with
one check per line, a short `? :` over three lines or a `return` below its `if` were put on one line, though the person who wrote them
had a reason not to. The `"intellij"` style, which ADR 0012 removed, kept them.

## Decision

- Line breaks between the parts of a statement or declaration stay, whether it fits on a line or not: between arguments, parameters,
  operators, `? :`, calls of a chain, array elements, the parts of a `for`, resources, clauses of a header, and after `->`. The
  place of a break is still jpm-format's: an operator starts the line it is on, and a `)` follows ADR 0014.
- Breaks in other places are joined, as between modifiers or after the `(` of a condition.
- The statement after an `if`, `else` or loop stays on the line it is on.
- The parts of a `for` and the resources of a `try` line up under the first, also where jpm-format breaks them.
- Parameters do not line up under their `(`: a declaration with a line break in its parameters has them 8 in, with the `)` on its own.
- A break after `=` does not stay: it moved whole values down and hid what is wrong with a long line. The value starts after the `=` if
  its first part fits, and is broken inside: a `new` or single call gets its arguments on the next line and the `)` on its own.
- Nor does one before a `when` whose guard fits after its label.
- A lambda with a block still moves up to its call.

## Consequences

- The same code typed in two ways looks different after formatting, also when it is short.
- A line break that is no longer needed, as after shortening a name, stays until somebody removes it.
- The fixes that `jpm format` applies come before the layout: a line they make short enough is not broken for what they remove.
- A break that jpm-format adds as a line is too long replaces the next one the code has: labels and parameters flow on after it, rather
  than leave a short line. What follows a `)` that starts a line stays after it, if it fits.
- On 1,858 files of the JDK, the diff of formatting them is 3% smaller than before.
