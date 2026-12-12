---
"jpm-format": major
---

Markdown is formatted by oxfmt instead of Spotless's flexmark (breaking: Markdown output changes, and the `flexmark` step and its options are gone). jpm-format downloads oxfmt's standalone binary (0.82.0) for Linux, macOS and Windows (x64 and arm64) from its GitHub release, checks it against a pinned SHA-256 and keeps it in `~/.cache/jpm-format/tools/` (`JPM_FORMAT_TOOLS`); no Node, npm or JVM is needed. Code blocks and YAML front matter stay as written. When the binary cannot be had, Markdown is left as it is with one warning, and `jpm format check` reports no difference for it. The `oxfmt` step also formats JavaScript, TypeScript, CSS, HTML and GraphQL when a `"files"` entry names it.
