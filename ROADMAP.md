# Roadmap

What jpm-format does not do yet. jpm's own plan is in its
[ROADMAP.md](https://github.com/java-package-manager/jpm/blob/main/ROADMAP.md).

- [ ] improve check performance with type information
      running format --check in [CharacterPlugin.java](../characters/plugin/src/net/thenextlvl/character/plugin/CharacterPlugin.java) takes around 8 seconds cold
      the LSP can't keep up like that in any scenario
- [ ] compare against https://openjavaformat.dev/ (i prefer its opinionated style over the unopinionated intellij style)

## Formatting

Parity is measured against IntelliJ's own formatter on real projects (`checks/Parity.java`, see
[CONTRIBUTING.md](CONTRIBUTING.md)); rules go in `src/dev/jpm/format/intellij/`.

- [ ] "Unnecessary semicolon ';'" should automatically remove them
- [ ] **Differences found in Paper** (92 lines in Paper's own 3,096 files, `paper-api` and `paper-server/src/main`):
  - `};` after an anonymous class or enum body becomes `}`, a blank line and `;`: about 10 lines;
  - indents, spacing and Javadoc shapes: about 80 lines.
- [ ] **Differences found in Fidorial**: IntelliJ puts the blank lines of a text block at the block's indent (the
      string is the same); it indents a nested annotation after `values =` at column 0; it re-indents call arguments
      aligned after their `(` one continuation in.
- [ ] **Annotations and comments IntelliJ treats differently**: `@Deprecated /* c */ int f;` keeps the field on the
      annotation's line in IntelliJ (jpm-format breaks after the comment); a parameter after `@A // c` lines up with the
      first parameter (jpm-format puts it one continuation further in); a field without modifiers after a Javadoc
      comment and `@A // c` is one continuation indent in, in IntelliJ.
- [ ] **IntelliJ's code style options.**
- [ ] **A `#branch` of Palantir or google-java-format** as `formatter.style`; they build with Gradle and Maven,
      not jpm.

## Other file types

The goal: every file type that is common in a Java project is formatted by `jpm format` out of the box, chosen
by its extension, with no `"files"` entry needed; `"files"` still overrides the defaults. Out of the box today:
`.properties`, JSON and XML (jpm-format's own formatters), Markdown, YAML and TOML (oxfmt, a native binary jpm-format
downloads, [ADR 0009](docs/adr/0009-native-formatters.md)) and Gherkin (Spotless); listed by hand in `"files"`: oxfmt
for JavaScript, TypeScript, CSS, HTML and GraphQL, and the Spotless steps that run on a JVM: Kotlin, Scala, JSON,
YAML, SQL, Gherkin, Groovy, `pom.xml` sorting and plain text.

- [ ] **More native formatters** (`NativeTools`, as oxfmt): a binary per platform, pinned by version and SHA-256.
      Candidates:
  - [Biome](https://biomejs.dev/internals/language-support): one binary for JavaScript, TypeScript, JSX, JSON,
    JSONC, CSS and GraphQL; HTML, Vue, Svelte and Astro still experimental.
  - shfmt, clang-format, buf, gofmt, black, as Spotless has them.

  Another way, to check: dprint's Wasm plugins (TOML, Markdown, Dockerfile, CSS, HTML, YAML) on a Wasm runtime in
  Java, which needs no binary per platform.

- [ ] **One oxfmt run for many files**: today each file is one run of the binary on a copy
      in a temporary folder (a few milliseconds each), as the standalone binary has no standard-input mode; formatting
      a folder of copies at once would save the starts for projects with many Markdown or web files.

- [ ] **Defaults by file type**:

  | Files                             | Where they come from in a Java project | Candidate                                         |
  | --------------------------------- | -------------------------------------- | ------------------------------------------------- |
  | Groovy, Gradle                    | `build.gradle`, Spock tests            | `greclipse` in `"files"` (today)                  |
  | Kotlin, `.kts`                    | Kotlin code, `build.gradle.kts`        | `ktfmt` (today)                                   |
  | SQL                               | Flyway and Liquibase migrations        | `dbeaverSql` (today)                              |
  | HTML, CSS, JavaScript, TypeScript | web front ends, Thymeleaf templates    | oxfmt in `"files"` (today); by default, to decide |
  | Shell                             | `mvnw`, `gradlew`, scripts             | shfmt                                             |
  | Dockerfile                        | containers                             | dprint                                            |
  | Protobuf, gRPC                    | `.proto`                               | buf or clang-format                               |
  | GraphQL                           | schemas                                | oxfmt in `"files"` (today)                        |

- [ ] **Prettier and ESLint** with their plugins, for projects that already use them; these need npm.

## Lint

Each rule only reports what is certain, with a fix where one is mechanical.

- [ ] **RedundantSuppression for `"rawtypes"`**, once it is clear how far IntelliJ's own use of the key goes beyond
      javac's.
- [ ] **More of IntelliJ's data flow**: null and boolean values are followed through branches and calls. Not followed:
      variables assigned in loops and `try` blocks, fields after a call that may change them, arithmetic, two numbers compared
      with each other, and strings.
- [ ] **More of IntelliJ's annotation inspections**: `NotNullParameterReceivesNull`,
      `MagicConstant`, `PatternNotApplicable` and `PatternOverriddenByNonAnnotatedMethod`; and a `List<@Nullable T>`
      passed as a `List<T>`.
- [ ] **Project-wide rules in the language server**, and a cache for them: `WeakerAccess` and `UnusedDeclaration`
      attribute the whole project on every run.
- [ ] parity with IntelliJ's inspections

## Running

- [ ] **Prebuilt native binaries**: jpm 0.25.0 builds jpm-format natively when it installs it (ADR 0008), which
      takes a minute and a few GB of memory on every machine, once per version. A release job could build it with
      Mandrel 25 on Linux, macOS and Windows (x64 and arm64) and attach the binaries and `SHA256SUMS` to the tag's GitHub
      release; jpm would need to download such a binary, check it as `jpm upgrade` does for jpm, and fall back to
      building it.
