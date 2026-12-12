---
"jpm-format": major
---

YAML and TOML are formatted by oxfmt instead of jpm-format's own formatters, which only touched files simple enough to be sure of: output changes (double quotes, [a, b], short flow collections joined, long TOML arrays one value per line with a trailing comma, a final newline), and oxfmt reports YAML a lenient parser accepts but the spec does not, such as a closing ] no further in than its key, as a syntax error. The yaml and toml sections take indentWidth, lineWidth and useTabs (oxfmt's tabWidth, printWidth, useTabs); maxBlankLines is gone. XML, JSON and .properties keep jpm-format's own formatters
