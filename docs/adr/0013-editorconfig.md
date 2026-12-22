# 0013. `.editorconfig` applies where the config says nothing

Status: accepted

## Context

Many projects state their indents and line width in an `.editorconfig` already. Repeating them in `jpm-format.jsonc` is
configuration nobody needs, and leaving them out had jpm-format format against the project's own style. shfmt could not be the
default for shell scripts for that reason (ADR 0009).

## Decision

- jpm-format reads the `.editorconfig` files from the project's root down, those of the folders of a file from the outermost to
  the innermost, up to one with `root = true`. It does not look above the project's root, so the output does not depend on
  where a project is checked out.
- They are the weakest source: any setting in `jpm-format.jsonc` for the same thing wins.
- What counts is `indent_style`, `indent_size`, `tab_width`, `max_line_length`, IntelliJ's `ij_continuation_indent_size`, and
  shfmt's `binary_next_line`, `switch_case_indent` and `space_redirects`. Line endings, the charset and the final newline are
  jpm-format's own business. A value that is not valid is ignored, as editors do.
- The files are part of the cache's key.
- `*.sh` and `*.bash` are formatted by shfmt by default.

## Consequences

- A project with an `.editorconfig` whose indent differs from jpm-format's defaults is formatted differently than before: the
  way it says.
