# Contributing to jpm-format

jpm-format is the `jpm format` extension: a formatter and linter. [AGENTS.md](AGENTS.md) has the same facts
for AI agents; what is still to come is in [ROADMAP.md](ROADMAP.md), and jpm's own plan in its
[ROADMAP.md](https://github.com/java-package-manager/jpm/blob/main/ROADMAP.md).

## Build, test, run

It needs jpm 0.7.1 or newer and a JDK 25.

```sh
jpm test
jpm build
jpm start -- --check                          # jpm-format checks its own sources, as CI does, comments included
jpm start -- <files>                          # format files with this checkout
JPM_FORMAT_LIVE=1 jpm test --tag live         # the tests that download real tools (oxfmt, shfmt, buf), which `jpm test` skips
```

Tests never use the network: native tools (`NativeTools`, [ADR 0009](docs/adr/0009-native-formatters.md)) are tested
against release files the tests make, served from a `file:` URL or the JDK's HTTP server. The few tests that
download a real tool are tagged `live` and run only with `JPM_FORMAT_LIVE=1`.

**Native tools** are pinned in their step's class (`Oxfmt.TOOL`, `Shfmt.TOOL`, `Buf.TOOL`): to raise a version, take each platform's file
name and SHA-256 from the tool's GitHub release (`gh release view <tag> -R <repo> --json assets`), check them
against the downloaded files (`sha256sum`), and run the live tests and the self-check, which formats this repository's
Markdown.

**The native binary** (`NativeImage`, `SpotlessWorker`): jpm builds it with a GraalVM of jpm-format's `"java"` (25),
so the javac inside it reads the class files of projects on Java 25 and older; for a newer project the binary runs
the command on a JVM of that Java. CI builds it with Oracle GraalVM 25 and its G1 on Linux
([ADR 0015](docs/adr/0015-what-a-full-run-waits-for.md)), elsewhere with the GraalVM jpm installs. When several GraalVMs 25 are installed, the
`Native` line of `jpm build --native` names the one it took.

```sh
jpm java install mandrel-25
jpm build --bundle --native                   # dist/jpm-format and the bundle its JVM fallbacks run
dist/jpm-format --check                       # the self-check, natively
```

`nativeArgs` in `project.jsonc` and `src/assets/META-INF/native-image/` hold what the image needs: javac, its
message bundles, the reflection it does, and the `jrt:` file system it reads a JDK's platform classes through.
After adding reflection or resource loading, run `jpm start --trace -- --check` and keep what it records for
jpm-format and javac.

jpm 0.25.0 and newer build the same binary, with the same `nativeArgs`, when they install jpm-format (`"native": true`,
[ADR 0008](docs/adr/0008-native-jpm-extension.md)). To try a branch that way, push it to a bare repository and point
jpm at it: `JPM_GIT_BASE_GITHUB=file:///path/to/repos/` and, in a scratch project, the extension
`"github:java-package-manager/jpm-format": "#<branch>"`; `jpm install` builds it, `jpm -v format check` names the
binary it runs, and `JPM_NATIVE_EXTENSIONS=0` runs the JVM instead, to compare.

The style is in `src/dev/jpm/format/style/` ([ADR 0012](docs/adr/0012-a-style-of-its-own.md)). Its cases in `test/assets/jpm/layout` are
unformatted code (`.input`) and what becomes of it (`.output`); `LayoutTest` runs them. After a change to the style,
`UPDATE_DOCS=1 jpm test` writes the outputs anew: read their diff, and format a few real projects with both versions.

**The comparison with IntelliJ** ([ADR 0019](docs/adr/0019-compared-with-intellij.md)) formats real projects from Maven Central
(`checks/parity/corpus.txt`) with jpm-format, then the result with IntelliJ IDEA's command-line formatter, and counts the lines IntelliJ
changes. The count in `checks/parity/baseline.txt` may only go down, unless an ADR says why it goes up.

```sh
jpm build --bundle                                        # the jar the comparison runs
java checks/Parity.java --idea <IntelliJ home> --show 10  # the count, and the 10 files that differ most
java checks/Parity.java --idea <IntelliJ home> --update   # store a lower count
```

The IntelliJ home is the folder with `bin/format.sh` (or `IDEA_HOME`). It uses a config folder of its own, not that of your IDE.

## Rules for the code

- No `//` or `/* */` comments in the code
  ([docs/adr/0001](docs/adr/0001-decisions-live-in-adrs.md)); decisions go into [docs/adr](docs/adr).
- The jpm-format sources are formatted by jpm-format (`jpm start -- --check` passes).
- No stability before 1.0.

## Workflow and releases

- One local branch per change; tests and the self-check pass before it is merged into `main`; `main` is
  pushed once.
- CI runs the full check on every commit to `main` and on every pull request (a pull request's branch is not
  checked a second time as a push).
- Releases are made with [jpm-changeset](https://github.com/java-package-manager/jpm-changeset), and only with
  it: never change `"version"` in `project.jsonc` by hand, and never create a tag. A release is a tag, which
  `jpm add github:java-package-manager/jpm-format` resolves.
- Every change comes with a changeset in `.changeset/`, committed with it; `jpm check` (CI) fails without one.

  ```sh
  jpm changeset add --patch -m "Keep blank lines in switch blocks."   # a fix; --minor for a feature
  jpm changeset add --minor -m "..."                                  # below 1.0.0, --major raises the minor version
  jpm changeset add --empty -m "..."                                  # a change that needs no release (CI, docs)
  jpm changeset status                                                # what is pending, and the version it gives
  ```

- On `main`, CI ([changeset-action](https://github.com/java-package-manager/changeset-action)) keeps a
  "Version packages" pull request with the bumped version and `CHANGELOG.md`. Merging it releases: CI tags the
  commit with the version (`jpm changeset publish`), pushes the tag and creates a GitHub release with the
  changelog entry, the native binary of each platform and their `SHA256SUMS`. Nothing is published to a Maven
  repository.
- Prereleases: `jpm changeset pre enter beta` (committed with its `.changeset/pre.json`) makes the version pull
  request release `0.4.0-beta.0`, `0.4.0-beta.1`, …; `jpm changeset pre exit` makes the next one stable.
