---
"jpm-format": patch
---

Files other than Java (YAML, TOML, Markdown, properties, XML, ...) get one finding per block of lines formatting would change, each with its own fix, instead of one finding over everything from the first changed line to the last, so the language server shows each of them
