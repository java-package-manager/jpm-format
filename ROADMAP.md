# Roadmap

What jpm-format does not do yet. jpm's own plan is in its
[ROADMAP.md](https://github.com/java-package-manager/jpm/blob/main/ROADMAP.md).

## Lint

Each rule only reports what is certain, with a fix where one is mechanical.

- [ ] **More of IntelliJ's inspections**: of those on by default for Java, `docs/inspections.md` lists what is there. Inspections
      about chains of calls and older ways to write something only know the common forms, not all that IntelliJ does.

## Running

- [ ] **Fewer checks by javac**: `FullyQualifiedNameCanBeImported` and `RedundantTypeArguments` attribute a file again for what they are
      about to report, which takes minutes on a large project with many qualified names whose dependencies are missing.
