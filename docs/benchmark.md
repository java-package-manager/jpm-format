# jpm-format and open-java-format

[open-java-format](https://openjavaformat.dev) (OJF) is a fork of Palantir Java Format with one style and no settings. This
compares its version 21.2.0 with jpm-format as of the change that made the `jpm` style the default ([ADR 0012](adr/0012-a-style-of-its-own.md)).

The code is 1986 files from the sources jars of `commons-lang3:3.17.0`, `commons-text:1.12.0`, `junit-jupiter-api:5.11.4`, `adventure-api:5.2.0`, `spring-core:7.1.0`, `jackson-databind:2.23.0` on Maven Central,
448,008 lines.

## Speed

Formatting only (jpm-format's linter off), no cache, on Linux with 20 threads, the median of three runs on a fresh copy. CPU is user
and system time of all threads, memory the most the process had resident.

|                             | Wall   | CPU    | Memory  |
| --------------------------- | ------ | ------ | ------- |
| **1986 files**              |        |        |         |
| jpm-format, native          | 1.90 s | 10.1 s | 768 MB  |
| OJF, native                 | 4.98 s | 36.4 s | 1048 MB |
| jpm-format, JVM             | 3.26 s | 53.3 s | 2063 MB |
| OJF, JVM                    | 3.95 s | 66.5 s | 2337 MB |
| **One file of 1,400 lines** |        |        |         |
| jpm-format, native          | 0.02 s | 0.02 s | 26 MB   |
| OJF, native                 | 0.05 s | 0.05 s | 72 MB   |
| jpm-format, JVM             | 0.34 s | 1.11 s | 141 MB  |
| OJF, JVM                    | 0.46 s | 1.43 s | 172 MB  |

jpm-format also keeps a cache, which OJF does not: files that did not change are skipped the next time.

## Formatting

Comments and imports aside, 1.2 % of 192,704 lines of code differ between the two styles, and 1535 of the 1986 files have the same code. What differs:

- a chain of calls gets a line per call once its last call starts past column 80, where OJF decides by how complex its parts are;
- jpm-format puts a format string's values together on the line after it;
- jpm-format splits `//` comments past the width, and split strings, too, when this was measured. Outside Javadoc and imports it leaves 26 lines longer than 120
  columns (names, URLs and comments that cannot be broken), OJF 3;
- jpm-format sorts imports into groups and does not re-wrap Javadoc.

Formatting jpm-format's output again changes no file, and only the order of modifiers differs from the tokens of the input.

## Everything else

|                  | jpm-format                                                              | OJF                      |
| ---------------- | ----------------------------------------------------------------------- | ------------------------ |
| Linter           | more than 200 rules, 181 of them IntelliJ's inspections; custom rules   | none                     |
| Other styles     | other formatters, OJF among them                                        | none                     |
| Settings         | width, indents, tabs, blank lines; `.editorconfig`                      | none                     |
| Other file types | JSON, XML, `.properties`, Markdown, YAML, TOML, shell, Gherkin and more | none                     |
| Part of a file   | `--lines`, `--changed`, `--since`                                       | `--lines`, `--offset`    |
| Editors          | language server                                                         | plugins                  |
| Build tools      | jpm                                                                     | Gradle, Maven and others |
| Installed with   | jpm                                                                     | Homebrew, apt, Scoop     |
