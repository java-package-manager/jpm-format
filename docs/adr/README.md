# Architecture decision records

Why jpm-format's code is the way it is, where that is not obvious from the code. jpm-format's own sources
have no comments (see [0001](0001-decisions-live-in-adrs.md)).

| ADR                                                          | Decision                                                                  |
| ------------------------------------------------------------ | ------------------------------------------------------------------------- |
| [0001](0001-decisions-live-in-adrs.md)                       | Decisions live in ADRs; the forked layout engine keeps its comments       |
| [0002](0002-formatting-pipeline.md)                          | The layout engine first, then the other rules                             |
| [0003](0003-running-on-a-supported-jdk.md)                   | Running on a JDK the layout engine can read                               |
| [0004](0004-configuration-suppressions-cache.md)             | Configuration, suppressions and the cache                                 |
| [0005](0005-rules.md)                                        | Decisions in individual rules                                             |
| [0006](0006-intellij-style-without-palantir.md)              | A layout engine instead of a Palantir fork (its IntelliJ style: see 0012) |
| [0007](0007-formatted-code-as-intellij-broken-code-fixed.md) | Superseded by 0012                                                        |
| [0008](0008-native-jpm-extension.md)                         | Running as a native jpm extension; jpm passes it its JVM classpath        |
| [0009](0009-native-formatters.md)                            | Native formatters jpm-format downloads itself; oxfmt formats Markdown     |
| [0010](0010-only-the-files-asked-for-are-attributed.md)      | Only the files asked for are attributed, not every file they use          |
| [0011](0011-what-project-wide-rules-keep.md)                 | What project-wide rules keep between runs, and when it still holds        |
| [0012](0012-a-style-of-its-own.md)                           | A style of its own, and the only built-in one                             |
| [0013](0013-editorconfig.md)                                 | `.editorconfig` applies where the config says nothing                     |
| [0014](0014-sensible-line-breaks-stay.md)                    | Sensible line breaks stay: what 0012 made worse                           |
| [0015](0015-what-a-full-run-waits-for.md)                    | What a full run waits for: the project load and the collector             |
| [0016](0016-prettier-and-eslint-from-npm.md)                 | Prettier and ESLint are the project's own, from npm                       |
| [0017](0017-formatters-from-a-branch.md)                     | A formatter from a branch is built with its own build                     |
| [0018](0018-line-breaks-stay-in-what-fits.md)                | Line breaks stay in what fits on a line, too                              |
| [0019](0019-compared-with-intellij.md)                       | Compared with IntelliJ again, and what differs on purpose                 |
| [0020](0020-what-open-java-format-does-better.md)            | What open-java-format does better, and what it does not                   |
