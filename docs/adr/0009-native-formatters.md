# 0009. Native formatters jpm-format downloads itself; oxfmt formats Markdown

Status: accepted

## Context

Spotless's `flexmark` step formatted Markdown by default. Its output was poor (it reflowed lists and tables in
ways no one writes by hand), it needed a JVM worker in the native binary, and jpm-format kept settings of its own
on top of it to make it usable: YAML front matter, code-block indents, trailing blank lines and running it until it
stopped changing the file. The formatters that are good at Markdown and at web files (oxfmt, Biome, dprint) are
native programs, published per platform, and their npm packages need Node, which a Java project should not need.

## Decision

- A native formatter is a `NativeTools.Tool`: its name, one pinned version, the URL of its release files and, for
  each platform (`linux`, `macos`, `windows` on `x64` and `arm64`), the file's name, the SHA-256 of that file and
  the binary's path inside it (`.tar.gz` or `.zip`, unpacked by jpm-format with the JDK). Adding a tool is adding
  one such constant and a step that runs it.
- The binaries come from the tool's own GitHub release, never from npm. The one exception is clang-format, below. The
  SHA-256 is pinned in the code, taken from the release (GitHub lists a digest for every file) and checked against the
  files themselves when the version is raised. Updating a tool is a change to jpm-format, with a changeset, like any other formatter change.
- A file is downloaded into a temporary folder next to its place in the cache, its SHA-256 checked, and only then
  is the binary moved into place (an atomic rename). A binary in the cache is therefore always one that came from
  a checked file, and a download that two runs make at once is harmless.
- The cache is outside the project and shared by every project and version of jpm-format: `JPM_FORMAT_TOOLS` if set,
  else `jpm-format/tools/<tool>/<version>-<platform>/` in `XDG_CACHE_HOME` or `~/.cache` (where jpm-format already
  keeps its class data sharing archives). Filling that folder by hand is how a machine without network gets a tool.
- A tool that cannot be had (no binary for the platform, no network, an HTTP error, a checksum that does not match)
  never fails the run: the step is skipped, the file is left as it is, and the run warns once per tool. In
  `--check` that file has no difference to report, so a missing tool never shows as unformatted files. A result
  with a skipped step is not cached (`Engine.Result.partial`), so the file is checked again once the tool is there.
  A failure is remembered for ten minutes, so one run does not try the download once per file, and a language
  server tries again later.
- The binary is run as a child process. oxfmt's standalone binary has no standard-input mode (its
  `--stdin-filepath` needs the npm package), so the text is written to a file of the same name in a temporary
  folder, formatted there in place with `--config` (a config jpm-format writes, or the step's `"config"` file) and
  `--ignore-path` (an empty file, so no `.gitignore` or `.prettierignore` around it applies), and read back. Files with the same settings are formatted up to
  128 in one run, each in a folder of its own; if that run fails, as for a file oxfmt cannot parse, each is run alone, so
  the error is that file's. On 400 Markdown files this halves the time (0.5 s to 0.26 s). No
  `.editorconfig` or `.oxfmtrc.json` of the project is read unless the step names it, so the output depends only on
  jpm-format's config. A file the tool cannot parse is a syntax error at the position the tool names, and is left as
  it is.
- oxfmt is the first tool, pinned at 0.82.0. On Linux it is the static musl build, which runs on glibc and musl
  systems alike. It replaces `flexmark` as the default for `*.md` and `*.markdown`; the `flexmark` step and its
  settings are gone. jpm-format sets `"embeddedLanguageFormatting": "off"`, so fenced code and YAML front matter stay
  exactly as written; every other option is oxfmt's default (`proseWrap: "preserve"` keeps line breaks in prose).
  The step's `"options"` go on top.
- oxfmt is not the default for JavaScript, TypeScript, CSS, HTML or GraphQL. In a Java project those files are often
  vendored or generated (`*.min.js`, a copy of Bootstrap, templates in `src/main/resources`), or already formatted by
  the front end's own Prettier, Biome or ESLint setup; formatting them unasked would rewrite files the project does not
  own. A `"files"` entry with the `oxfmt` step turns it on for them.
- oxfmt is also the default for YAML and TOML, replacing jpm-format's own formatters for them, which only touched
  files simple enough to be sure of (no multi-line flow collections, no tabs) and kept everything else as written.
  On 453 YAML and TOML files from real projects oxfmt's output parses to the same data, and is what standalone oxfmt
  writes, except that jpm-format keeps line endings. The `yaml` and `toml` steps and config sections stay, as oxfmt
  with their settings mapped to its options (`indentWidth` to `tabWidth`, `lineWidth` to `printWidth`, `useTabs`);
  `maxBlankLines` is gone, since oxfmt keeps at most one. oxfmt cannot format XML, and jpm-format's JSON formatter
  keeps line breaks where oxfmt (Prettier) joins short arrays and adds trailing commas to JSONC, which jpm-format's
  own `TrailingComma` rule removes; so XML, JSON, JSONC and `.properties` stay on jpm-format's own formatters.
- shfmt is the second tool, pinned at 3.15.0, the `shell` step. Its release files
  are the binaries themselves, so an asset whose binary has the file's own name is not unpacked. It reads standard
  input, so nothing is written beside the script. The indent is always passed, which also stops shfmt from reading an
  `.editorconfig`: 2, as in jpm-format's other files, rather than shfmt's tabs. It is the default for
  `*.sh` and `*.bash` since jpm-format reads the project's `.editorconfig` itself (ADR 0013).
- buf, pinned at 1.76.0, is the `buf` step for Protobuf. It is not a default: its binary is about 50 MB, and a Java
  project's `.proto` files are often copies of someone else's.
- dockerfmt, pinned at 1.0.0, is the `dockerfile` step, and the default for Dockerfiles: a project writes those itself, and
  the binary is 5 MB. The step also goes by a file's name (`Dockerfile.jvm`), and leaves out the suffixes templates have,
  which dockerfmt would take for Dockerfiles. There is no build of it for Windows, where those files stay as they are.
- biome (2.6.12), ruff (0.17.8), gofumpt (0.12.0), clang-format (23.1.8) and sqruff (0.44.0) are steps that a `"files"` entry
  turns on. JavaScript and CSS are no default for the reason above; Python, Go and C in a Java project come with a
  toolchain and settings of their own. SQL is no default because most of it is migrations: formatting one that has run
  changes the checksum Flyway or Liquibase recorded for it, and the next start fails.
- These six read standard input. Each runs in an empty temporary folder with its settings passed, so it finds no config of
  the project unless the step's `"config"` names one. A program the system cannot start counts as a tool that cannot be had.
- clang-format comes from the wheels of the `clang-format` project on PyPI, zip files of 2 MB with a SHA-256 on PyPI: LLVM's
  own releases have it only inside archives of the whole toolchain. Its Linux builds need glibc.
- For these six the SHA-256s were computed from the files when they were pinned. Those of ruff and clang-format also match
  what the project publishes beside them, and Biome's binaries are the ones in its npm packages.
- gofmt and black have no native binaries of their own: gofumpt's output is valid gofmt output, and ruff formats as Black does.
- Kotlin and Groovy have none either: ktfmt, ktlint and Groovy-Eclipse are jars, so they stay Spotless's steps on a JVM. They are
  defaults all the same: a Kotlin file in a jpm project is the project's own code, and only a project that has one starts a JVM for
  it. The steps `kotlin` and `groovy` are ktfmt in Kotlin's own style and Groovy-Eclipse with spaces: ktfmt's default is
  Meta's style and Groovy-Eclipse's indents with tabs, which nobody expects unasked. `ktfmt` and `greclipse` stay as they were.
  `*.gradle` is no default, since a jpm project has such files only for another build.
- The jars of these defaults, and of `gherkinUtils`, count as a tool that cannot be had when jpm cannot download them: a warning, not
  an error, and no second try for ten minutes. A step a `"files"` entry names still fails the run.

## Why

- Pinning by SHA-256 makes the download as safe as a dependency in `project.lock`: what runs is what was reviewed,
  whatever the release page serves later.
- One version per jpm-format release, rather than a version in the config, keeps the output the same on every machine
  for one jpm-format version, and keeps the checksums in the code.
- Markdown no longer needs a JVM: the native binary formats it with no worker, and a project of Java and Markdown
  never starts one.
- Rejected:
  - Keeping `flexmark` beside oxfmt: its output is the reason for the change, and its settings were the largest part
    of the Spotless code jpm-format maintained.
  - oxfmt's or Biome's npm packages: they need Node and npm, which jpm projects do not have. (A project that does have them can run its
    own Prettier and ESLint, [ADR 0016](0016-prettier-and-eslint-from-npm.md).)
  - dprint's Wasm plugins on a Wasm runtime in Java: one binary for every platform, but a runtime to write or depend
    on, and jpm-format has no dependencies besides the JDK and jpm's API.
  - Letting jpm download the tools: jpm has no notion of a tool per platform yet, and the tool is a detail of one
    formatter step.
  - Failing the run when a tool cannot be had: a formatter that cannot run must not block a commit or a CI job that
    has no network; the warning says why the file was left alone.
