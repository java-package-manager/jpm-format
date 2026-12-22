# Roadmap

What jpm-format does not do yet. jpm's own plan is in its
[ROADMAP.md](https://github.com/java-package-manager/jpm/blob/main/ROADMAP.md).

## Formatting

Parity is measured against IntelliJ's own formatter on real projects (`checks/Parity.java`, see
[CONTRIBUTING.md](CONTRIBUTING.md)); rules go in `src/dev/jpm/format/intellij/`.

- [ ] **Rare shapes that still differ** (about 10 lines in Paper), besides the blank lines of text blocks, which IntelliJ fills
      with spaces and jpm-format leaves empty on purpose: the labels of a `case` that would
      end past the line width wrap in IntelliJ; an empty line at the start of a Javadoc description is sometimes
      removed; `{@snippet lang="java" :` gets spaces around its `=`; a `for`'s second update on a line of its own is one
      continuation indent in.
- [ ] **IntelliJ's code style options.**
- [ ] **A `#branch` of Palantir or google-java-format** as `formatter.style`; they build with Gradle and Maven,
      not jpm.

## Other file types

The goal: every file type that is common in a Java project is formatted by `jpm format` out of the box, chosen
by its extension, with no `"files"` entry needed; `"files"` still overrides the defaults. Out of the box today:
`.properties`, JSON and XML (jpm-format's own formatters), Markdown, YAML and TOML (oxfmt) and shell scripts (shfmt; both are
native binaries jpm-format downloads, [ADR 0009](docs/adr/0009-native-formatters.md)) and Gherkin (Spotless); listed by hand in `"files"`: oxfmt
for JavaScript, TypeScript, CSS, HTML and GraphQL, buf for Protobuf, and the Spotless steps that run on a JVM: Kotlin, Scala, JSON,
YAML, SQL, Gherkin, Groovy, `pom.xml` sorting and plain text.

- [ ] **More native formatters** (`NativeTools`, as oxfmt): a binary per platform, pinned by version and SHA-256.
      Candidates:
  - [Biome](https://biomejs.dev/internals/language-support): one binary for JavaScript, TypeScript, JSX, JSON,
    JSONC, CSS and GraphQL; HTML, Vue, Svelte and Astro still experimental.
  - clang-format, gofmt, black, as Spotless has them.

  Another way, to check: dprint's Wasm plugins (TOML, Markdown, Dockerfile, CSS, HTML, YAML) on a Wasm runtime in
  Java, which needs no binary per platform.

- [ ] **Defaults by file type**:

  | Files                             | Where they come from in a Java project | Candidate                                         |
  | --------------------------------- | -------------------------------------- | ------------------------------------------------- |
  | Groovy, Gradle                    | `build.gradle`, Spock tests            | `greclipse` in `"files"` (today)                  |
  | Kotlin, `.kts`                    | Kotlin code, `build.gradle.kts`        | `ktfmt` (today)                                   |
  | SQL                               | Flyway and Liquibase migrations        | `dbeaverSql` (today)                              |
  | HTML, CSS, JavaScript, TypeScript | web front ends, Thymeleaf templates    | oxfmt in `"files"` (today); by default, to decide |
  | Dockerfile                        | containers                             | dprint                                            |
  | Protobuf, gRPC                    | `.proto`                               | `buf` in `"files"` (today)                        |
  | GraphQL                           | schemas                                | oxfmt in `"files"` (today)                        |

- [ ] **Prettier and ESLint** with their plugins, for projects that already use them; these need npm.

## Lint

Each rule only reports what is certain, with a fix where one is mechanical.

- [ ] **More of IntelliJ's data flow**: values are followed through branches, calls, loops and `try` blocks, with simple
      arithmetic on integers and how two of them compare. Not followed: fields after a call that may change them, what
      strings contain, indexes compared with the length of an array, and how two numbers compare after one of them changed.
- [ ] **More of IntelliJ's inspections**: of those on by default for Java, `docs/inspections.md` lists what is there.

## Running

- [ ] **A parallel garbage collector in the native binary**: with types, much of its time goes to native-image's serial collector.
      On jpm's 336 files `jpm format check` takes 12 s with it and 5 s with `--gc=G1`, for 1 GB more memory. Only Oracle
      GraalVM has G1, on Linux, and `"nativeArgs"` are the same for every native-image, so jpm needs arguments that only apply
      where they are supported.
- [ ] **Prebuilt native binaries**: jpm 0.25.0 builds jpm-format natively when it installs it (ADR 0008), which
      takes a minute and a few GB of memory on every machine, once per version. A release job could build it with
      Mandrel 25 on Linux, macOS and Windows (x64 and arm64) and attach the binaries and `SHA256SUMS` to the tag's GitHub
      release; jpm would need to download such a binary, check it as `jpm upgrade` does for jpm, and fall back to
      building it.
