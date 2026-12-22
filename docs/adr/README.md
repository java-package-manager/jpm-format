# Architecture decision records

Why jpm-format's code is the way it is, where that is not obvious from the code. jpm-format's own sources
have no comments (see [0001](0001-decisions-live-in-adrs.md)).

| ADR                                                          | Decision                                                                        |
| ------------------------------------------------------------ | ------------------------------------------------------------------------------- |
| [0001](0001-decisions-live-in-adrs.md)                       | Decisions live in ADRs; the forked layout engine keeps its comments             |
| [0002](0002-formatting-pipeline.md)                          | The layout engine first, then IntelliJ's rules                                  |
| [0003](0003-running-on-a-supported-jdk.md)                   | Running on a JDK the layout engine can read                                     |
| [0004](0004-configuration-suppressions-cache.md)             | Configuration, suppressions and the cache                                       |
| [0005](0005-rules.md)                                        | Decisions in individual rules                                                   |
| [0006](0006-intellij-style-without-palantir.md)              | The IntelliJ style gets its own layout engine; Palantir leaves the codebase     |
| [0007](0007-formatted-code-as-intellij-broken-code-fixed.md) | Formatted code stays as IntelliJ has it; broken formatting may be fixed further |
| [0008](0008-native-jpm-extension.md)                         | Running as a native jpm extension; jpm passes it its JVM classpath              |
| [0009](0009-native-formatters.md)                            | Native formatters jpm-format downloads itself; oxfmt formats Markdown           |
| [0010](0010-only-the-files-asked-for-are-attributed.md)      | Only the files asked for are attributed, not every file they use                |
| [0011](0011-what-project-wide-rules-keep.md)                 | What project-wide rules keep between runs, and when it still holds              |
| [0012](0012-a-style-of-its-own.md)                           | A style of its own is the default                                               |
| [0013](0013-editorconfig.md)                                 | `.editorconfig` applies where the config says nothing                           |
