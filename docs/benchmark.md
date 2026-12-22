# jpm-format and open-java-format

[open-java-format](https://openjavaformat.dev) (OJF) is a fork of Palantir Java Format with one style and no settings. This
compares its version 21.2.0 with jpm-format as of the change that made the `jpm` style the default ([ADR 0012](adr/0012-a-style-of-its-own.md)).

The code is that of `checks/parity/corpus.txt`: 1986 files from Maven Central (Spring, Jackson, Commons Lang, JUnit and others),
448,008 lines.

## Speed

Formatting only (jpm-format's linter off), no cache, on Linux with 20 threads, the median of three runs on a fresh copy. CPU is user
and system time of all threads, memory the most the process had resident.

|                             | Wall   | CPU    | Memory  |
| --------------------------- | ------ | ------ | ------- |
| **1986 files**              |        |        |         |
| jpm-format, native          | 1.85 s | 12.0 s | 593 MB  |
| OJF, native                 | 4.89 s | 36.2 s | 1096 MB |
| jpm-format, JVM             | 3.26 s | 57.3 s | 1726 MB |
| OJF, JVM                    | 3.79 s | 67.9 s | 2447 MB |
| **One file of 1,400 lines** |        |        |         |
| jpm-format, native          | 0.13 s | 0.13 s | 125 MB  |
| OJF, native                 | 0.04 s | 0.04 s | 103 MB  |
| jpm-format, JVM             | 0.33 s | 1.07 s | 147 MB  |
| OJF, JVM                    | 0.44 s | 1.40 s | 176 MB  |

jpm-format also keeps a cache, which OJF does not: files that did not change are skipped the next time.

## Formatting

Comments and imports aside, 1.2 % of 192,704 lines of code differ between the two styles, and 1534 of the 1986 files have the same code. What differs:

- a chain of calls gets a line per call once its last call starts past column 80, where OJF decides by how complex its parts are;
- jpm-format puts a format string's values together on the line after it;
- jpm-format splits strings and `//` comments past the width. Outside Javadoc and imports it leaves 26 lines longer than 120
  columns (names, URLs and comments that cannot be broken), OJF 3;
- jpm-format sorts imports in IntelliJ's groups and does not re-wrap Javadoc.

Formatting jpm-format's output again changes no file, and only the order of modifiers differs from the tokens of the input.

## Everything else

|                  | jpm-format                                                              | OJF                      |
| ---------------- | ----------------------------------------------------------------------- | ------------------------ |
| Linter           | more than 200 rules, 180 of them IntelliJ's inspections; custom rules   | none                     |
| Other styles     | IntelliJ, and other formatters                                          | none                     |
| Settings         | width, indents, tabs, blank lines; `.editorconfig`                      | none                     |
| Other file types | JSON, XML, `.properties`, Markdown, YAML, TOML, shell, Gherkin and more | none                     |
| Part of a file   | `--lines`, `--changed`, `--since`                                       | `--lines`, `--offset`    |
| Editors          | language server                                                         | plugins                  |
| Build tools      | jpm                                                                     | Gradle, Maven and others |
| Installed with   | jpm                                                                     | Homebrew, apt, Scoop     |
