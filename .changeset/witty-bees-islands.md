---
"jpm-format": minor
---

Shell scripts (`*.sh`, `*.bash`) are formatted out of the box by shfmt 3.15.0, which jpm-format downloads and checks as it does oxfmt; the `shell` section and step have its settings, and `"files": [{ "include": ["**/*.sh"], "steps": [] }]` turns it off
