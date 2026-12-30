# Roadmap

What jpm-format does not do yet. jpm's own plan is in its
[ROADMAP.md](https://github.com/java-package-manager/jpm/blob/main/ROADMAP.md).

## Formatting

- [ ] **A `#branch` of Palantir or google-java-format** as `formatter.style`; they build with Gradle and Maven,
      not jpm.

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
