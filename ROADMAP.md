# Roadmap

What jpm-format does not do yet. jpm's own plan is in its
[ROADMAP.md](https://github.com/java-package-manager/jpm/blob/main/ROADMAP.md).

## Formatting

Parity is measured against IntelliJ's own formatter on real projects (`checks/Parity.java`, see
[CONTRIBUTING.md](CONTRIBUTING.md)); rules go in `src/dev/jpm/format/intellij/`.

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
`.properties`, JSON, XML, YAML and TOML (jpm-format's own formatters), Markdown and Gherkin (Spotless); listed by hand in `"files"`, the Spotless steps that run
on a JVM: Kotlin, Scala, JSON, YAML, SQL, Markdown, Gherkin, Groovy, `pom.xml` sorting and plain text.

- [ ] **oxfmt first, for Markdown**: its own Rust engine formats Markdown (and JavaScript, TypeScript, CSS, YAML,
  TOML, HTML, GraphQL), and its standalone binary needs no Node for those. Once jpm can download it (below), it
  replaces `flexmark` as the Markdown default, and with it the Flexmark settings jpm-format maintains (front matter,
  code-block indents, trailing blank lines, running until stable). To check: YAML front matter, and
  `"embeddedLanguageFormatting": "off"` so code blocks are left alone.
- [ ] **Native formatters, downloaded by jpm**: a binary per platform, pinned by version and SHA-256, with no npm
  or Node needed. Candidates:
  - [Biome](https://biomejs.dev/internals/language-support): one binary for JavaScript, TypeScript, JSX, JSON,
    JSONC, CSS and GraphQL; HTML, Vue, Svelte and Astro still experimental.
  - [oxfmt](https://oxc.rs/docs/guide/usage/formatter/language-support.html): Prettier-compatible, JavaScript and
    TypeScript in its own engine, other languages through a bundled Prettier (to check: whether that needs Node).
  - shfmt, clang-format, buf, gofmt, black, as Spotless has them.

  Which of Biome and oxfmt is the default for which language is open. Another way, to check: dprint's Wasm
  plugins (TOML, Markdown, Dockerfile, CSS, HTML, YAML) on a Wasm runtime in Java, which needs no binary per
  platform.

- [ ] **Defaults by file type**:

  |               Files               |  Where they come from in a Java project   |                           Candidate                           |
  |-----------------------------------|-------------------------------------------|---------------------------------------------------------------|
  | XML                               | `pom.xml`, Spring, logback, Android, JAXB | done (jpm-format's own); `sortPom` for `pom.xml` in `"files"` |
  | `.properties`                     | Spring, i18n bundles, `gradle.properties` | done (jpm-format's own)                                       |
  | YAML                              | Spring, CI, Kubernetes, OpenAPI           | done (jpm-format's own; flow collections as written)          |
  | JSON, JSONC                       | config, test data, `project.jsonc`        | done (jpm-format's own, line breaks kept)                     |
  | Markdown                          | `README.md`, docs                         | done (`flexmark`, by default)                                 |
  | Groovy, Gradle                    | `build.gradle`, Spock tests               | `greclipse` in `"files"` (today)                              |
  | Kotlin, `.kts`                    | Kotlin code, `build.gradle.kts`           | `ktfmt` (today)                                               |
  | TOML                              | `libs.versions.toml`                      | done (jpm-format's own)                                       |
  | SQL                               | Flyway and Liquibase migrations           | `dbeaverSql` (today)                                          |
  | HTML, CSS, JavaScript, TypeScript | web front ends, Thymeleaf templates       | Biome or oxfmt                                                |
  | Shell                             | `mvnw`, `gradlew`, scripts                | shfmt                                                         |
  | Dockerfile                        | containers                                | dprint                                                        |
  | Protobuf, gRPC                    | `.proto`                                  | buf or clang-format                                           |
  | GraphQL                           | schemas                                   | Biome                                                         |
  | Gherkin                           | Cucumber `.feature`                       | done (`gherkinUtils`, by default)                             |

- [ ] **Prettier and ESLint** with their plugins, for projects that already use them; these need npm.

## Lint

- [ ] IntelliJ's default inspections for null checks and data flow.
- [ ] **Consistent nullness annotations**: warn about nullness annotations other than the preferred ones (JSpecify's
  by default, configurable), such as `javax.annotation`, SpotBugs, FindBugs, Checker Framework or JetBrains
  annotations, and about mixing several in one project.

### Rules to add

Each only reports what is certain, with a fix where one is mechanical.

- [ ] **RedundantSuppression for more keys**: javac's other lint categories (`"rawtypes"`, `"deprecation"`,
  `"removal"`, `"cast"`, `"fallthrough"`, `"serial"`) the way `"unchecked"` is judged now; `"rawtypes"` waits until
  it is clear how far IntelliJ's own use of the key goes beyond javac's. Also jpm-format's own rule ids in
  `@SuppressWarnings` and `//noinspection` that suppress nothing, as `UnusedSuppression` does for `jpm-ignore`.
- [ ] **LocalCanBeFinal for variables assigned once**: a variable declared without an initializer and definitely
  assigned once (`int x; if (c) x = 1; else x = 2;`), which needs javac's definite-assignment analysis.
- [ ] **UnusedParameter**: a parameter of a private or static method, or of a constructor, never read; the fix
  removes it from the method and from its calls in the file.
- [ ] **UnusedAssignment**: a value assigned to a local variable that is never read before the next assignment or
  the end of its scope.
- [ ] **PatternVariableCanBeUsed**: `if (o instanceof String) { String s = (String) o; ... }` becomes
  `if (o instanceof String s)`.
- [ ] **EnhancedSwitch**: a `switch` statement whose cases all assign one variable or all return, as a `switch`
  expression with `->` cases.
- [ ] **ForCanBeForeach**: an indexed `for` over an array or `List` that only reads the element at the index.
- [ ] **Convert2Diamond**, **Convert2Lambda**, **Convert2MethodRef**: explicit type arguments the diamond infers,
  an anonymous class of a functional interface, a lambda that only calls one method with its parameters.
- [ ] **ClassCanBeRecord**: a final class whose fields are all private and final and set from the constructor's
  parameters, with only accessors, `equals`, `hashCode` and `toString`.
- [ ] **TextBlockCanBeUsed**: a concatenation of three or more string literals ending in `\n`.
- [ ] **EqualsAndHashcode**: a class that overrides one of `equals` and `hashCode` but not the other.
- [ ] **ResultOfMethodCallIgnored**: the result of a method whose only effect is its result, such as
  `String.trim()`, `BigDecimal.add()` or `Stream.map()`, thrown away.
- [ ] **AutoCloseableResource**: an `AutoCloseable` created in a method and neither closed, returned nor stored.
- [ ] **Apply FullyQualifiedNameCanBeImported to jpm-format's own code**: it reports about 100 names (most in
  `ExternalFormatter`, `CustomRules` and `checks/Parity.java`); apply its fix there, or turn it off for them.
- [ ] **OnDemandImport for static imports**: a fix that replaces `import static a.B.*;` with the static members the
  file uses, checked by javac as the non-static fix is; today static ones are reported without a fix.
- [ ] **FullyQualifiedNameCanBeImported when two types share a simple name**: import one of them (the one used
  most) and keep the other qualified, as IntelliJ does; today both stay qualified.
- [ ] **MissingSerialAnnotation**: `serialVersionUID`, `writeObject`, `readObject` and the other serialization
  members without `@Serial` (Java 14 and newer).
- [ ] **DeprecatedWithoutJavadoc**: `@Deprecated` without a `@deprecated` Javadoc tag that says what to use
  instead, and the other way round (javac's `dep-ann`).
- [ ] **Project-wide rules**: members whose access can be weaker, and public members used nowhere, need every file
  of the module at once.
- [ ] **JSON, YAML, `.properties` and TOML**: duplicate keys; comments in `.json` files (an error, as trailing
  commas are, except in files that are JSONC by convention such as `tsconfig.json` and `.vscode/*.json`).
- [ ] **Findings of other file types in the language server**, which shows only Java's today, and `jpm-ignore`
  comments in JSONC, YAML, TOML and `.properties`.

## Running

- [ ] **A readable `jpm format rules`**: its columns are indented unevenly and the list is hard to read; line the
  columns up and add color (category, level, off rules dimmed).

- [ ] **Prebuilt native binaries**: jpm 0.25.0 builds jpm-format natively when it installs it (ADR 0008), which
  takes a minute and a few GB of memory on every machine, once per version. A release job could build it with
  Mandrel 21 on Linux, macOS and Windows (x64 and arm64) and attach the binaries and `SHA256SUMS` to the tag's GitHub
  release; jpm would need to download such a binary, check it as `jpm upgrade` does for jpm, and fall back to
  building it.
