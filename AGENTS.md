# AGENTS.md

Facts for AI agents working on jpm-format. Reasons are in [CONTRIBUTING.md](CONTRIBUTING.md) and
[docs/adr](docs/adr).

## Commands

| What                                                                                               | Command                                                                                       |
| -------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------- |
| Tests                                                                                              | `jpm test`                                                                                    |
| Tests that download real tools (oxfmt)                                                             | `JPM_FORMAT_LIVE=1 jpm test --tag live`                                                       |
| Build                                                                                              | `jpm build`                                                                                   |
| Self-check (formatting and lint of jpm-format's own code, among them: no `//` or `/* */` comments) | `jpm start -- --check`                                                                        |
| Format files                                                                                       | `jpm start -- <files>`                                                                        |
| Changeset (every change has one; `--minor`, `--major` or `--empty` instead of `--patch`)           | `jpm changeset add --patch -m "<summary>"`                                                    |
| jpm's checks (among them: every change has a changeset), then the tests                            | `jpm check`                                                                                   |
| Lines IntelliJ changes in jpm-format's output (may only go down, ADR 0019)                         | `jpm build --bundle && java checks/Parity.java --idea <IntelliJ home> [--show 10] [--update]` |

## Where things live

- `project.jsonc`'s `"extension"` block (jpm's ADR 0023 manifest): the id `java-package-manager/jpm-format`, every
  command (`format`, `format check`, `lint`, `format lsp`, `format test`, `format rules`) with the `run` jpm starts
  (`java:dev.jpm.format.Main` and the arguments that pick the subcommand), its options and arguments, and the check
  `format`. jpm passes a command only what it declares there: a new option goes there, into `Main.HELP` and into
  `README.md`. `"native": true` there makes jpm build `Main` natively on install (ADR 0008); its `nativeArgs`
  and the metadata in `src/assets/META-INF/native-image/` serve that build and `jpm build --native` alike.
- `src/dev/jpm/format/Main.java`: the command line. `Engine.java`: the formatting pipeline. `Lsp.java`: the
  language server.
- `src/dev/jpm/format/Project.java`: attribution with javac (ADR 0010). `ProjectRules.java`: what the project-wide rules
  need from each file; `ProjectIndex.java`: keeps it between runs (ADR 0011).
- `src/dev/jpm/format/LibrarySources.java`: the Javadoc of libraries and the JDK, from their sources.
- `src/dev/jpm/format/SpotlessSteps.java`: the steps of files other than Java and their defaults by extension.
  `NativeTools.java`: native formatters downloaded from their releases, pinned by SHA-256 and cached in
  `~/.cache/jpm-format/tools/` (ADR 0009); `Oxfmt.java`: the `oxfmt` step, Markdown's default. `Shfmt.java`: the `shell` step; `Dockerfmt.java`: the
  `dockerfile` step; `Buf.java`, `Biome.java`, `Ruff.java`, `Gofumpt.java`, `ClangFormat.java` and `Sqruff.java`: steps that are not defaults.
  `NodeTools.java`: `prettier` and `eslint` from the project's npm (ADR 0016). `GitBuild.java`: other styles from a branch (ADR 0017).
  `EditorConfig.java`: the project's `.editorconfig` files (ADR 0013). `Lines.java`: `--lines`, `--changed` and `--since`. Tests never download:
  those that do are tagged `live` and need `JPM_FORMAT_LIVE=1`.
- `src/dev/jpm/format/style/`: the `jpm` style (ADR 0012, ADR 0014). `Layout`, with `Tokens` and `Syntax`: spacing and indents; `Breaks`: the line
  breaks; `LongText`: long `//` comments; the rules before and after them are in `JpmStyle`. `src/dev/jpm/format/rules/`:
  lint rules. `src/dev/jpm/format/inspections/`: IntelliJ's default inspections, one nested class each, named by
  IntelliJ's short name, or by a name of their own if IntelliJ has none (`own()`); each has a case in `InspectionsTest` or
  `SafetyInspectionsTest` and its summary generates `docs/inspections.md`
  (`UPDATE_DOCS=1 jpm test`). Those of `ProjectWide` run in `ProjectRules`, and `ProjectWideTest` has their cases. `src/dev/jpm/format/api/`: the rule API for custom rules.
- `test/assets/jpm`: unformatted code and its output, which `JpmStyleTest` and `LayoutTest` run; `UPDATE_DOCS=1 jpm test` writes the
  outputs of `layout/` anew. Read their diff.
- `jpm-format.schema.json`: the JSON Schema of `jpm-format.jsonc`, attached to every release. A new key goes into
  `Config` (or `SpotlessSteps`), the schema and `README.md`; `SchemaTest` checks them against each other, and
  `UPDATE_DOCS=1 jpm test` regenerates the schema's rules from the rule registry.
- `ROADMAP.md`: what is not done yet; remove an item once it is done.

## Rules that must not be broken

- No `//` or `/* */` comments in the code (Javadoc is fine).
- `jpm start -- --check` passes.
- Do not push, tag, or file issues without being asked.
- Releases and prereleases are made only by jpm-changeset (CI's release job, `jpm changeset version` and
  `publish`): never change `"version"` in `project.jsonc`, edit `CHANGELOG.md` or create a tag by hand.

## Done means

`jpm check` and the self-check (which includes the comment lint) pass; a changeset in `.changeset/` describes the change;
`README.md` or `docs/rules.md` describe user-facing changes; the commit message says what changed and why.
