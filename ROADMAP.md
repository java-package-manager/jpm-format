# Roadmap

What jpm-format does not do yet. jpm's own plan is in its
[ROADMAP.md](https://github.com/java-package-manager/jpm/blob/main/ROADMAP.md).

## Formatting

- [ ] **A `#branch` of Palantir or google-java-format** as `formatter.style`; they build with Gradle and Maven,
      not jpm.

## Other file types

The goal: every file type that is common in a Java project is formatted by `jpm format` out of the box, chosen
by its extension, with no `"files"` entry needed; `"files"` still overrides the defaults. Out of the box today:
`.properties`, JSON and XML (jpm-format's own formatters), Markdown, YAML and TOML (oxfmt), shell scripts (shfmt) and Dockerfiles (dockerfmt; these are
native binaries jpm-format downloads, [ADR 0009](docs/adr/0009-native-formatters.md)) and Gherkin (Spotless); listed by hand in `"files"`: oxfmt
for JavaScript, TypeScript, CSS, HTML and GraphQL, Biome for most of the same, buf for Protobuf, ruff for Python, gofumpt for Go,
clang-format for C and C++, sqruff for SQL, and the Spotless steps that run on a JVM: Kotlin, Scala, JSON,
YAML, SQL, Gherkin, Groovy, `pom.xml` sorting and plain text.

- [ ] **Kotlin and Groovy by default**: `ktfmt` and `greclipse` work in `"files"`, on a JVM. Neither has a native formatter to
      run without one. SQL, Protobuf and web files are not formatted by default on purpose
      ([ADR 0009](docs/adr/0009-native-formatters.md)).
- [ ] **Prettier and ESLint** with their plugins, for projects that already use them; these need npm.

## Lint

Each rule only reports what is certain, with a fix where one is mechanical.

- [ ] **More of IntelliJ's inspections**: of those on by default for Java, `docs/inspections.md` lists what is there. Inspections
      about chains of calls and older ways to write something only know the common forms, not all that IntelliJ does.

## Running

- [ ] **A parallel garbage collector in the native binary**: it collects rarely now
      ([ADR 0015](docs/adr/0015-what-a-full-run-waits-for.md)), but still on one thread. Only Oracle GraalVM has G1, on Linux, and `"nativeArgs"` are the
      same for every native-image, so jpm needs arguments that only apply where they are supported.
- [ ] **A faster project load**: with everything cached jpm takes 4 s for a project of 57 modules, most of a run in which no file
      changed. It resolves the project twice, once for `project/load` and once for `project/classpaths`.
- [ ] **Fewer checks by javac**: `FullyQualifiedNameCanBeImported` and `RedundantTypeArguments` attribute a file again for what they are
      about to report, which takes minutes on a large project with many qualified names whose dependencies are missing.
