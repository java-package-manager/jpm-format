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

- [ ] **More of IntelliJ's data flow**: values are followed through branches, calls, loops and `try` blocks, with simple
      arithmetic on integers and how two of them compare, and indexes with the length of an array, a list or a string. Not
      followed: fields after a call that may change them, what strings contain, how two numbers compare after one of them
      changed, `while` loops that count one too far, and the lengths of the arrays in an array once a loop or a call ran.
- [ ] **More of IntelliJ's inspections**: of those on by default for Java, `docs/inspections.md` lists what is there. Missing are
      among others those that shorten chains of calls on streams and optionals (`SimplifyStreamApiCallChains`,
      `SimplifyOptionalCallChains`) and `Java8ListReplaceAll`.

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
