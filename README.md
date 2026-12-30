# jpm-format

`jpm format` for [jpm](https://github.com/java-package-manager/jpm): one tool that formats and lints Java,
with an opinionated style that needs no configuration, and your own rules.

```sh
jpm add format        # or github:java-package-manager/jpm-format; needs jpm 0.35.0 or newer
jpm format            # format every file and apply every safe fix
jpm format check      # change nothing; report problems and exit 1 if any is an error (for CI)
```

Without a jpm project, or in one that does not declare it, `jpm x format` (or `jpmx format`, jpm 0.36 or newer) runs it;
`jpm add -g format` keeps it installed for that.

It is a jpm extension, `java-package-manager/jpm-format`: the `"extension"` block of its `project.jsonc` declares
its commands, their options and arguments, and what each runs (a class of jpm-format, with jpm's ADR 0023
manifest), so jpm checks and completes every call before it starts. It works like Spotless: `jpm format` is
`spotlessApply`, `jpm format check` is `spotlessCheck`.

It runs as a native binary (`"native": true`, jpm's ADR 0024), so that no call waits for a JVM to start. `jpm add`,
`jpm install` and `jpm update` download the one its release has for Linux, macOS (both x64 and arm64) and Windows (x64).
On another platform, or for a branch or a commit, they run native-image once, which takes a minute or so and a few GB
of memory, with a GraalVM or Mandrel 25 that jpm has, or installs when there is none. The javac inside the binary reads the class files of projects on Java 25 and older; for a project on a newer
Java, the binary runs the command on a JVM of that Java (`jpm java home <java>`). A build that fails leaves
jpm-format on the JVM with one warning, and `JPM_NATIVE_EXTENSIONS=0` turns native builds off (for CI without a
cache, say). Custom rules, another `java.style`, `jpm format test` and Spotless's steps still need a JVM, which
the binary hands that work to, with the classpath and `java` jpm passes it (see [How it works](#how-it-works)).

## Commands

| Command                                            |                                                                                                                        |
| -------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------- |
| `jpm format [paths…]`                              | Formats every file and applies every safe fix, such as removing unused imports. Lint findings that remain are printed. |
| `jpm format check [paths…]`                        | Changes nothing. Reports formatting differences and lint findings together and exits 1 if any is an error.             |
| `jpm lint [paths…]`, `jpm format --check [paths…]` | The same as `jpm format check`.                                                                                        |
| `jpm format --stdin <path>`                        | Formats standard input as if it were `<path>` and prints the result (for editor integrations).                         |
| `jpm format lsp`                                   | Runs the language server over stdio.                                                                                   |
| `jpm format test [--update]`                       | Runs the rule tests in `rules/test/` (see [Testing rules](#testing-rules)).                                            |
| `jpm format rules`                                 | Lists every rule, its category and level.                                                                              |

Options: `--reporter pretty|json|sarif|github`, `--debug` (runs every formatter twice and reports any whose
output changes), `--all` (with `--check`: runs every lint rule, also those that are off, at a warning; without it:
applies the fixes of every rule that is on, as if all were in `linter.quickFix`; rules that are off stay off and
formatters keep their settings), `--lines <a>:<b>` (only what touches these lines of the one file given, or of
`--stdin`; may be repeated), `--changed` (only what touches the lines changed since the last commit in git) and `--since <ref>`
(since the branch left `<ref>`, such as `origin/main`), `--no-cache`, `--threads <n>`; `jpm format` also takes `--stdin <file>` and `--version`.

`jpm check` runs the check `format` (as `jpm format check` does) with jpm's other checks.

Exit codes: 0 when clean, 1 for errors (`check`; warnings are only reported) or files that do not parse, 2 for a bad config or option.

Safe fixes are only ones that cannot change behaviour, and they are applied by formatters. Riskier findings
are reported, with their fix offered in the editor and in the JSON and SARIF reports, and applied by
`jpm format` only for the rules named in `linter.quickFix` (see [Configuration](#configuration)).

## Formatting style

jpm-format's own style, made to be read: the same code always looks the same, however it was typed, and there is nothing to
configure but its width and indents.

```java
List<String> names = users.stream()
        .filter(User::active)
        .map(User::name)
        .toList();

executor.submit(task, () -> {
    work();
});

boolean allowed = user.isAdmin()
        || user.isOwner(document) && !document.isLocked()
        || document.isPublic();

log.info(
        "Imported {} of {} users from {} in {}",
        imported, total, source, elapsed
);
```

What fits in 120 columns stays on one line. A longer chain gets one call per line, a lambda stays on the line of its call, and
parameters and arguments that do not fit get a line each, with the `)` on its own. Long strings and comments are split, modifiers are sorted, and
there is one blank line at most. [docs/rules.md](docs/rules.md#the-jpm-style) has the whole style, and
[ADR 0012](docs/adr/0012-a-style-of-its-own.md) why it is the default.

`"java": {"style": "open-java-format"}` runs that formatter instead, as it is, and so do `"palantir"`, `"google-java-format"` and `"eclipse"`. How jpm-format compares with
open-java-format in output and speed is in [docs/benchmark.md](docs/benchmark.md).

Imports are sorted in every style: all other imports, then `javax.*` and `java.*`, then static imports, with a
blank line between groups and each pattern's imports sorted alphabetically.

## Configuration

Opinionated defaults; nearly everything can be overridden. The shape follows Biome, with Prettier's option
names. It lives in `jpm-format.jsonc` at the project root; a `jpm-format.jsonc` in a folder below it (such as a
module of a workspace) applies to the files under that folder, over the root's. `project.jsonc` configures no
formatter. Most projects need no config file: indents and line widths come from the project's `.editorconfig` files where
`jpm-format.jsonc` does not set them ([ADR 0013](docs/adr/0013-editorconfig.md)).

Files git ignores are not formatted or checked: jpm-format reads the `.gitignore` files from the repository's root
down (and `.git/info/exclude`) by git's rules, so the `build/` folders of a multi-module build are skipped while a
`!src/main/**/build/` keeps a package named `build`. git does not need to be installed.

```jsonc
{
  "$schema": "https://github.com/java-package-manager/jpm-format/releases/latest/download/jpm-format.schema.json",
  "extends": ["config/format.jsonc"],          // shared configs, merged in order, then this one
  "ignore": ["src/generated/**"],              // besides what .gitignore ignores; .cache, dist, build, target, .git … always are
  "java": {
    "enabled": true,
    "style": "jpm",                            // or "open-java-format[@<version>]", "palantir[@<version>]", "google-java-format[@<version>]",
                                               // "eclipse[@<version>]" (with "eclipseConfig": "<profile>.xml")
                                               // a jar's URL ("…/f.jar#sha256=…") or "github:author/formatter[@<version>|#<branch>]"
    "lineWidth": 120,                          // 20 to 1000
    "indentWidth": 4,                          // 1 to 16
    "continuationIndentWidth": 8,              // wrapped lines; twice indentWidth by default
    "arrayIndentWidth": 4,                     // the elements of an array initializer; indentWidth by default
    "maxBlankLines": 1,                        // blank lines kept in a row, 1 to 10
    "useTabs": false,
    "licenseHeader": "Copyright $YEAR Acme"    // without /* */; or { "file": "LICENSE_HEADER" }
  },
  "imports": {
    "removeUnused": true,                      // unused, redundant and duplicate imports
    "sort": true,                              // alphabetical, in groups
    "groups": ["*", ["javax.*", "java.*"], "static *"],
    "wildcardThreshold": 0                     // N > 0: N imports from one package become a wildcard
  },
  "linter": {
    "enabled": true,
    "recommended": true,
    "rules": {
      "correctness": { "UnusedPrivateMember": "error" },
      "style": { "MissingOverrideAnnotation": "off" },
      "custom": { "MyRule": { "level": "warn", "options": { "max": 3 } } }
    },
    "quickFix": { "style": ["SequencedCollectionMethodCanBeUsed"] }   // rules whose fixes `jpm format` applies
  },
  "overrides": [
    { "include": ["test/**"], "linter": { "rules": { "correctness": { "UnusedLocalVariable": "off" } } } }
  ]
}
```

Each rule is `off`, `warn` or `error`, or `{ "level": …, "options": { … } }`. Rules are grouped by category,
and naming an unknown rule or the wrong category is an error. `quickFix` names rules by category in the same
way; `jpm format` applies the fixes of their findings, then formats the file again and lints it, so that a fix's
code is laid out like the rest. A rule must be on to have findings to fix, a suppressed finding is not fixed, and a
formatter such as `UnusedImport` always applies its changes, so naming it changes nothing. The fixes of
`TrailingComma` (a trailing comma in a JSON file), `UnnecessaryFullyQualifiedName`, `FullyQualifiedNameCanBeImported`,
`MissingOverrideAnnotation`, `RedundantSuppression`, `RedundantTypeArguments`,
`Convert2Diamond`, `RedundantCast`, `UnnecessarySemicolon` and `MissingContract` are
applied without being named, since they cannot change what the file means; turn the rule off to keep what they
remove. `MissingContract` only adds annotations that way: it reports an `@Contract` that is there and wrong, but leaves it.
`--check` applies no fixes; it reports the findings. `wildcardThreshold` is off by default because
merging imports into a wildcard can make names ambiguous; the rule `OnDemandImport` (off by default) reports
wildcard imports instead, and cannot be on together with `wildcardThreshold`.

`"$schema"` names the settings' JSON Schema, `jpm-format.schema.json`, which every release carries: editors that read
it (VS Code, IntelliJ IDEA, Zed and others) complete and check the keys, the rules of each category and their levels.
jpm-format declares it as the schema of `jpm-format.jsonc`, so with jpm 0.26.0 or newer, editors that ask jpm (the
[jpm plugin](https://github.com/java-package-manager/jpm-intellij) for IntelliJ IDEA) use it without the `"$schema"`
line.

## Rules

| Rule                                 | Category    | Kind                    |                                                                                                      |
| ------------------------------------ | ----------- | ----------------------- | ---------------------------------------------------------------------------------------------------- |
| `JavaFormat`                         | format      | formatter               | Layout: indentation, line breaks and spacing                                                         |
| `ModifierOrder`                      | format      | formatter               | `public static final`, in the order the language specification lists them                            |
| `EmptyBodies`                        | format      | formatter               | Empty bodies on two lines                                                                            |
| `MemberBlankLines`                   | format      | formatter               | A blank line around methods, classes and initializers                                                |
| `KeepBlankLines`                     | format      | formatter               | Blank lines kept, up to `maxBlankLines`                                                              |
| `JavadocLayout`                      | format      | formatter               | Javadoc: the order and columns of tags, blank lines, paragraphs and spaces                           |
| `LineCommentSpacing`                 | format      | formatter               | `//comment` keeps its text right after the slashes                                                   |
| `ImportOrder`                        | format      | formatter               | Import groups and order                                                                              |
| `LicenseHeader`                      | format      | formatter               | Header from `java.licenseHeader`                                                                     |
| `UnusedImport`                       | style       | formatter               | Unused, redundant and duplicate imports                                                              |
| `UnnecessaryModifier`                | style       | formatter               | Modifiers the language implies, such as `public` on interface methods                                |
| `MissingOverrideAnnotation`          | style       | lint, needs types       | Overriding methods without `@Override`                                                               |
| `NonJavadocComment`                  | style       | lint, off by default    | `//` and `/* */` comments other than `TODO` and `FIXME`                                              |
| `TodoComment`                        | style       | lint, warn              | `TODO` and `FIXME` comments                                                                          |
| `BareJavadocUrl`                     | style       | lint, warn              | URLs in Javadoc that are not in `<a href>`                                                           |
| `SequencedCollectionMethodCanBeUsed` | style       | lint, needs types, warn | `get`, `remove` and `add` by index at either end instead of Java 21's `getFirst()`, `removeLast()` … |
| `MathClampMigration`                 | style       | lint, needs types, warn | `Math.max(lo, Math.min(v, hi))` and the like instead of Java 21's `Math.clamp(v, lo, hi)`            |
| `WeakerAccess`                       | style       | lint, types, off        | Members whose uses are all in their class or package, project-wide                                   |
| `NullnessAnnotations`                | style       | lint, warn              | Nullness annotations of another library than the project's (JSpecify by default)                     |
| `DeprecatedWithoutJavadoc`           | style       | lint, warn              | `@Deprecated` without a `@deprecated` Javadoc tag, and the other way round                           |
| `MissingSinceTag`                    | style       | lint                    | Exported Javadoc without `@since`                                                                    |
| `ClassCanBeRecord`                   | style       | lint, warn              | Final classes that only hold data and can be records                                                 |
| `MissingSerialAnnotation`            | style       | lint                    | Serialization members without `@Serial`                                                              |
| `Nullability`                        | correctness | lint, needs types, warn | Values that may be `null` where `null` fails or is not allowed, and needless nullness annotations    |
| `MissingContract`                    | style       | lint, types             | Methods whose body shows a contract that `@Contract` could tell their callers                        |
| `StringEquality`                     | correctness | lint, needs types       | Strings compared with `==`                                                                           |
| `UnusedLocalVariable`                | correctness | lint                    | Unused local variables                                                                               |
| `UnusedParameter`                    | correctness | lint                    | Unused parameters of private methods and constructors                                                |
| `AutoCloseableResource`              | correctness | lint, needs types       | `AutoCloseable`s created and never closed                                                            |
| `DuplicateKey`                       | correctness | lint, warn              | Keys a JSON, YAML, TOML or `.properties` file has twice (an error in TOML)                           |
| `JsonComment`                        | correctness | lint, error             | Comments in `.json` files that are not JSONC by convention                                           |
| `UnusedPrivateMember`                | correctness | lint                    | Unused private fields and methods                                                                    |
| `UnusedDeclaration`                  | correctness | lint, types             | Members that are not private and that nothing in the project uses                                    |
| `EqualsAndHashcode`                  | correctness | lint, warn              | Classes that override one of `equals(Object)` and `hashCode()` but not the other                     |
| `PointlessBooleanExpression`         | complexity  | lint                    | `x == true`, `x && true` …                                                                           |
| `EmptyCatchBlock`                    | suspicious  | lint                    | Catch blocks that hide the exception                                                                 |
| `Deprecation`                        | suspicious  | lint, needs types, warn | Uses and overrides of deprecated classes, methods, constructors and fields                           |
| `ObsoleteApiUsage`                   | suspicious  | lint, needs types, warn | Uses of classes, methods, constructors and fields marked `@Obsolete`                                 |
| `SameReturnValue`                    | suspicious  | lint, warn              | Methods whose returns all return the same literal                                                    |
| `UnusedAssignment`                   | suspicious  | lint                    | Values assigned to a local variable and never read                                                   |
| 274 inspections                      | all         | lint                    | IntelliJ's Java inspections, and some more: [docs/inspections.md](docs/inspections.md)               |

Details are in [docs/rules.md](docs/rules.md). Rule names match IntelliJ's inspection names, so existing
`@SuppressWarnings` and `//noinspection` suppressions carry over.

**Type-aware rules** use javac's attribution against the project's classpath, from `JPM_CLASSPATH` or
jpm over its protocol (`jpm api`, jpm 0.12.0 or newer, with jpm's client `dev.jpm:jpm-api`). Outside a jpm
project, with an older jpm, or when jpm cannot load the project, they are skipped with a warning that says
why; formatting and the other rules still run. javac attributes each module with the `"javacArgs"` jpm reports for it
(jpm 0.32.0 or newer) that change what resolves: `--add-exports`, `--add-reads`,
`--add-modules`, `--limit-modules` and `--enable-preview`; the others (`-Werror`, lint and annotation processing) are
left out.

## Suppressions

```java
// jpm-ignore lint/correctness/UnusedLocalVariable: kept for the debugger
int probe = compute();
```

- `// jpm-ignore lint/<category>/<rule>: <reason>` covers the next line (and the whole statement or
  declaration that starts there, so reformatting cannot move code out of it), and comments between. `jpm-ignore-all` covers the
  file, `jpm-ignore-start` … `jpm-ignore-end` a range. The target can also be `lint/<category>` or `lint`.
  A reason is required.
- `@SuppressWarnings("RuleName")` on a class, method, field or variable, and `//noinspection RuleName`
  before a statement, as in IntelliJ. Aliases work too: `@SuppressWarnings("unused")`.
- `// jpm-ignore format` keeps the next element as written. `// @formatter:off` and `// @formatter:on`,
  as used by IntelliJ and Eclipse, are honoured too.
- Unused `jpm-ignore` comments are reported (`suppressions/UnusedSuppression`), so they do not pile up, and so
  are `@SuppressWarnings` keys and `//noinspection` names of rules only jpm-format has (such as `BareJavadocUrl`).
  Those javac and IntelliJ read too are not; `complexity/RedundantSuppression` judges javac's.

## Custom rules

Write rules in Java, one file per rule, in a `rules/` folder at the project root. jpm-format compiles them
into `.cache/format/rules/` and runs them with the built-in ones.

```java
// rules/NoSystemOut.java
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.util.TreeScanner;
import dev.jpm.format.api.*;

public class NoSystemOut implements Lint {
    public String id() { return "NoSystemOut"; }

    public void check(Context ctx) {
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitMemberSelect(MemberSelectTree t, Void v) {
                if (t.toString().equals("System.out")) ctx.report(t, "Use a logger");
                return super.visitMemberSelect(t, v);
            }
        }.scan(ctx.tree(), null);
    }
}
```

The API (`dev.jpm.format.api`) is two interfaces:

- **`Lint`** has one method, `check`. It reports problems and never changes code.
- **`Formatter`** extends `Lint` and adds `format`, which returns new source. Its `check` comes built in:
  it passes if formatting returns the input unchanged, and otherwise reports where the output differs. So
  every formatter is also a linter for `--check`. Anything applied automatically is a formatter.

Rules see javac's syntax tree (`ctx.tree()`), the same one the formatter uses, and type information
(`ctx.types()`) when the classpath is known. Only the file's own code has its types from the start; for the body of a
method in another file, ask `TypeInfo.attributed(method)`. Only an `id` is required; `category` (default `custom`),
`severity` (`warn` for lints, `error` for formatters), `docs`, `aliases` and `typeAware` are optional.

**Order.** Formatters run in a fixed order, each on the previous one's output. A plain rule file is added
at the end; to place a formatter, make the file a `RuleSet`:

```java
public class MyRules implements RuleSet {
    public void register(Rules rules) {
        rules.addBefore("JavaFormat", new MyFormatter()); // also add(rule) and addAfter(id, rule)
    }
}
```

Naming a rule that does not exist is an error. Formatting must be idempotent; `--debug` checks it.

**Sharing rules.** A rule set can come in as a normal jpm dependency, for example from a Git repo, so one
set is shared across projects like ESLint plugins: list the `RuleSet` class in
`src/assets/META-INF/services/dev.jpm.format.api.RuleSet`.

**Where rules run.** Custom rules are loaded into the JVM jpm-format runs on. The rule API does not depend
on where rules run: the native binary (see [How it works](#how-it-works)) hands a command in a project with custom
rules to a JVM, so projects without them never pay that cost.

### Testing rules

`jpm format test` runs every `rules/test/**/Name.java` and compares the result with snapshots next to it:
`Name.expected.java` (what `jpm format` makes of it) and `Name.findings` (what `--check` reports, one
`line:col category/Rule message` per line). Missing snapshots are written on the first run; `--update`
rewrites them. Commit them, and formatting cannot change by accident. From JUnit, use `RuleTester`:

```java
RuleTester t = RuleTester.of(new NoSystemOut());
t.assertFindings("class A { void f() { System.out.println(); } }", "1:22 custom/NoSystemOut Use a logger");
t.assertFormats(input, expected); // also checks idempotence
```

## Editor support

With jpm 0.35 or newer, let your editor start `jpm lsp`: jpm's language server serves `project.jsonc` itself and runs
jpm-format's for the other files, in every project that declares jpm-format as an extension.
`jpm format lsp` is jpm-format's server alone.

Changes of `jpm-format.jsonc`, the files it `extends` and `.editorconfig` count right away, also before they are saved and
when they are made outside the editor. Settings that are not valid leave the last valid ones in place.

It is a language server for VS Code, Zed, Neovim and others, for every file `jpm format` formats:
Java and the [other file types](#other-file-types) (Properties, JSON, XML, Markdown, YAML, TOML and those `"files"`
gives steps). It gives diagnostics as you type, document formatting, quick fixes for each finding, and "Format and
apply safe fixes"; formatting a selection works in Java files. A file that is not formatted is one diagnostic on the
lines formatting would change, with the formatted lines as its quick fix. Other files are left alone. While you
type, a file is checked once you pause (150 ms) rather than on every keystroke, and requests the editor has
cancelled are skipped. The [project-wide rules](docs/rules.md#weakeraccess) follow a moment later:
they run in the background and see the unsaved changes of all open files. "Format and apply safe fixes" formats the file only when you pick it, in editors that
resolve code actions (IntelliJ, VS Code). In
`project.jsonc` it shows jpm's own warnings and errors (what `jpm check` reports for the manifest, its
dependencies, license and paths) at the line they are about, when the file is opened and saved, as
jpm-intellij does.

## CI

`jpm format check` in CI. `--reporter github` gives pull-request annotations and is picked automatically
in GitHub Actions; `--reporter sarif` feeds code scanning; `--reporter json` is for scripts. Results are
cached in `.cache/format/`, keyed by file content, config, tool version and build (a local build of the same version starts afresh) and, for type-aware rules, the
classpath, so unchanged files are skipped. The project-wide rules keep there what they know of each file, for as long as
neither it nor a declaration it depends on changes. Restore that folder between CI runs to keep the speed-up. With
[setup-jpm](https://github.com/java-package-manager/setup-jpm) 1.1 or newer that is one input:

```yaml
      - uses: java-package-manager/setup-jpm@v1
        with:
          format-cache: true
      - run: jpm format check
```

### Only what you changed

`jpm format --changed` formats only what touches the lines you changed since the last commit, so a project can start using
jpm-format without one commit that reformats everything. As a Git pre-commit hook (`.git/hooks/pre-commit`):

```sh
#!/bin/sh
exec jpm format --check --changed
```

and in CI, for a pull request: `jpm format check --since origin/main`. A coding agent that edits files can run
`jpm format <file>` after each edit; in Claude Code's `.claude/settings.json`:

```json
{
  "hooks": {
    "PostToolUse": [
      {
        "matcher": "Edit|Write",
        "hooks": [{ "type": "command", "command": "jq -r .tool_input.file_path | xargs -d '\\n' jpm format" }]
      }
    ]
  }
}
```

## Other file types

`.properties`, JSON and XML files are formatted out of the box, by jpm-format's own formatters (nothing is
downloaded), so that files stay the way they were meant:

| Files                                                   | Formatting                                                                                                            | What stays as written                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                    |
| ------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| `*.properties`                                          | `key=value` without spaces around `=` or `:`, no leading whitespace; values and continuation lines as written         | blank lines are kept (up to `maxBlankLines`)                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                             |
| `*.json`, `*.jsonc`                                     | indent 2; `"a": 1`, `[1, 2]`; a line one indent in from the line its object or array opens on; comments stay          | line breaks are kept, except that an object or array that makes a line end past `lineWidth` (120) gets every value on a line of its own; a space inside braces on one line (`{"a": 1}` becomes `{ "a": 1 }`), none inside brackets (`[ "a" ]` becomes `["a"]`); an opening bracket ends its line exactly when its closing bracket starts one; a line break between a key and its object or array moves to before the key; an object that opens and closes on the lines of its first and last values but breaks between two entries gets every entry on a line of its own |
| `*.xml`, `*.xsd`, `*.xsl`, `*.xslt`, `*.wsdl`, `*.fxml` | indent 4; one child element per line; attributes one space apart, those on lines of their own lined up with the first | text, CDATA and `xml:space="preserve"` content are never changed, and long lines are not wrapped                                                                                                                                                                                                                                                                                                                                                                                                                                                                         |

A file that does not parse is left as it is.

Markdown (`*.md`, `*.markdown`), YAML (`*.yml`, `*.yaml`) and TOML (`*.toml`) are formatted out of the box by
[oxfmt](https://oxc.rs/docs/guide/usage/formatter/) (0.82.0): jpm-format downloads oxfmt's standalone binary for your
platform (Linux, macOS and Windows, x64 and arm64) from its GitHub release the first time such a file needs it, checks it against the SHA-256 pinned in jpm-format,
and keeps it in `~/.cache/jpm-format/tools/` (`$XDG_CACHE_HOME/jpm-format/tools/`, or the folder
`JPM_FORMAT_TOOLS` names) for every project. No Node or npm is needed, and no JVM. oxfmt runs with
`"embeddedLanguageFormatting": "off"`, so fenced code blocks and YAML front matter stay exactly as written; prose
keeps its line breaks (`"proseWrap": "preserve"`), lists get `-`, emphasis `_` and strong `**`, and tables are
aligned. YAML and TOML get oxfmt's (Prettier's) style: indent 2, strings in double quotes unless that needs escapes,
`[a, b]` without inner spaces, a flow collection or TOML array that fits in 100 columns on one line and one that does
not with a value per line (and a trailing comma in TOML), and a final newline; the `yaml` and `toml` sections set its
`tabWidth`, `printWidth` and `useTabs`. oxfmt parses YAML strictly: a file a lenient parser such as SnakeYAML accepts
may still be a syntax error, such as a flow collection whose closing `]` is no further in than its key. Line endings
are kept. Nothing of the project's own oxfmt or Prettier config is read unless the step names it (below).

When the binary cannot be had (no network on the first run, a platform without a binary, a download whose checksum
does not match), `jpm format` warns once and leaves Markdown, YAML and TOML files as they are, and `jpm format check` reports no
difference for them; nothing fails. To use oxfmt offline, copy its binary to
`<tools folder>/oxfmt/0.82.0-<platform>/oxfmt` (`.exe` on Windows; the platform is `linux-x64`, `macos-arm64`,
...) on a machine that has it.

Shell scripts (`*.sh`, `*.bash`) are formatted by [shfmt](https://github.com/mvdan/sh) (3.15.0) out of the box. jpm-format gets shfmt in the same way (for Linux and macOS on x64 and arm64, and Windows on x64), kept as
`<tools folder>/shfmt/3.15.0-<platform>/shfmt`. The indent is 2 unless `"shell"`, `"default"` or an `.editorconfig` sets another; the
dialect comes from the script's `#!` line, and is Bash without one.

Dockerfiles (`Dockerfile`, `Containerfile`, either with a suffix such as `Dockerfile.jvm`, `*.dockerfile`) are formatted by
[dockerfmt](https://github.com/reteps/dockerfmt) (1.0.0) out of the box, with the shell commands in them; the bodies of
heredocs stay as written, and so do templates of Dockerfiles (`Dockerfile.j2`, `Dockerfile.tmpl`). The indent is 4 unless
`"dockerfile"`, `"default"` or an `.editorconfig` sets another. There is no dockerfmt for Windows: Dockerfiles stay as they are there.

These run where a `"files"` entry asks for them, not by default, each from a native binary jpm-format downloads in the same way:

| Step          | Formats                                                                                                                | Runs on Windows |
| ------------- | ---------------------------------------------------------------------------------------------------------------------- | --------------- |
| `biome`       | JavaScript, TypeScript, JSX, JSON, CSS and GraphQL, with [Biome](https://biomejs.dev/formatter/) (2.6.12, about 80 MB) | yes             |
| `buf`         | Protobuf, with [buf](https://buf.build/docs/format/) (1.76.0, about 50 MB)                                             | yes             |
| `clangFormat` | C, C++ and Objective-C, with [clang-format](https://clang.llvm.org/docs/ClangFormat.html) (23.1.8)                     | yes             |
| `gofumpt`     | Go, with [gofumpt](https://github.com/mvdan/gofumpt) (0.12.0), a stricter gofmt                                        | x64             |
| `ruff`        | Python as Black does, with [ruff](https://docs.astral.sh/ruff/formatter/) (0.17.8)                                     | yes             |
| `sqruff`      | SQL, with [sqruff](https://github.com/quarylabs/sqruff) (0.44.0)                                                       | x64             |

`sqruff` changes only the layout, and leaves a file alone, with a syntax error, when any of it does not parse in its
`"dialect"`. Do not turn it on for migrations that have run: Flyway and Liquibase compare their checksums, which formatting
changes.

Kotlin (`*.kt`, `*.kts`), Groovy (`*.groovy`) and Cucumber's `*.feature` files are formatted out of the box too, by jars jpm
downloads the first time (needs jpm 0.15.0 or newer) and a JVM that starts only when there is such a file:

- Kotlin by [ktfmt](https://github.com/facebook/ktfmt) in Kotlin's own style (`--kotlinlang-style`): indent 4 and lines of up to
  100 characters, unless `"kotlin"`, `"default"` or an `.editorconfig` sets another.
- Groovy by [Groovy-Eclipse](https://github.com/groovy/groovy-eclipse), with an indent of 4 spaces and lines of up to 120
  characters unless `"groovy"`, `"default"` or an `.editorconfig` sets another. Gradle's `*.gradle` files stay as they are unless a
  `"files"` entry names them.
- `*.feature` by Spotless's `gherkinUtils` step.

When the jars cannot be had, these files stay as they are, with one warning, as for the native formatters. A `"files"` entry that includes a file replaces its default, and `"steps": []` turns it
off.

oxfmt also formats JavaScript, TypeScript, JSX, CSS, SCSS, Less, HTML, Vue, GraphQL and more, but only where a
`"files"` entry asks for it: in a Java project those files are often vendored, minified or formatted by the front
end's own tools ([ADR 0009](docs/adr/0009-native-formatters.md)).

```jsonc
"files": [
  { "include": ["frontend/src/**/*.ts", "frontend/src/**/*.css"], "steps": ["oxfmt"] },
  { "include": ["**/*.md"], "steps": [{ "step": "oxfmt", "options": { "proseWrap": "always", "printWidth": 120 } }] }
]
```

### Prettier and ESLint

For a front end that uses them already, the `prettier` and `eslint` steps run what the project installed with npm, with its
versions, plugins, config and ignore files:

```jsonc
"files": [
  { "include": ["frontend/src/**/*.ts", "frontend/src/**/*.vue"], "steps": ["prettier", "eslint"] },
  { "include": ["frontend/src/**/*.css"], "steps": ["prettier"] }
]
```

They come from the `node_modules` nearest to a file, up to the project's root, and need `node` on `PATH`; jpm-format installs
neither. `eslint` applies ESLint's fixes and reports the problems that are left, errors as errors and warnings as warnings. ESLint
looks for its config from the folder of that `node_modules`. Without Node or `node_modules`, the files stay as they are, with a
warning. The results are not cached, since they depend on more than the files
([ADR 0016](docs/adr/0016-prettier-and-eslint-from-npm.md)).

### Settings per file type

Each file type has its own defaults. `"default"` sets what applies to every type that does not set it itself, and
a section named after a type sets that type's settings, and its own options:

```jsonc
{
  "default": { "indentWidth": 4 },                       // every type without an indentWidth of its own
  "java": { "indentWidth": 2, "useTabs": true },         // Java files only
  "json": { "indentWidth": 2, "style": "compact" },      // "keep" (default), "compact" or "pretty"
  "properties": { "wrap": true, "encoding": "ISO-8859-1" }
}
```

| Section      | Settings (default)                                                                                                                                                                                                                                                                                                                                                                                      |
| ------------ | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `default`    | `lineWidth`, `indentWidth`, `continuationIndentWidth`, `maxBlankLines`, `useTabs`: each type takes those it has                                                                                                                                                                                                                                                                                         |
| `java`       | `enabled`, `style`, `eclipseConfig`, `lineWidth`, `indentWidth` (4), `continuationIndentWidth`, `arrayIndentWidth`, `maxBlankLines`, `useTabs`, `licenseHeader` (see [Configuration](#configuration))                                                                                                                                                                                                   |
| `json`       | `style`: `"keep"` keeps line breaks, but puts every value of an object or array that makes a line end past `lineWidth` on a line of its own (the outermost first); `"compact"` puts an object or array that fits in `lineWidth` on one line (`{ "a": 1 }`, `[1, 2]`) and the rest one value per line; `"pretty"` puts every value on a line of its own. `indentWidth` (2), `maxBlankLines`, `lineWidth` |
| `xml`        | `indentWidth` (4), `maxBlankLines`                                                                                                                                                                                                                                                                                                                                                                      |
| `yaml`       | oxfmt's `tabWidth` (`indentWidth`), `printWidth` (`lineWidth`) and `useTabs`; oxfmt's defaults (2, 100) when not set                                                                                                                                                                                                                                                                                    |
| `toml`       | as `yaml`                                                                                                                                                                                                                                                                                                                                                                                               |
| `shell`      | `indentWidth` (2), `useTabs`, and shfmt's options: `binaryNextLine` (`&&` and `\|` start a continued line), `caseIndent` (the patterns of a `case` are indented), `spaceRedirects` (`> file`), all off                                                                                                                                                                                                  |
| `dockerfile` | `indentWidth` (4), `useTabs`, and `spaceRedirects` (`> file`), off                                                                                                                                                                                                                                                                                                                                      |
| `kotlin`     | `indentWidth` and `lineWidth`; those of ktfmt's Kotlin style (4, 100) when not set                                                                                                                                                                                                                                                                                                                      |
| `groovy`     | `indentWidth` (4), `lineWidth` (120), `useTabs`                                                                                                                                                                                                                                                                                                                                                         |
| `properties` | `wrap`: values longer than `lineWidth` go on over `\` continuation lines, `indentWidth` (4) in; `encoding`: `"ISO-8859-1"` writes characters outside ASCII as Unicode escapes, `"UTF-8"` writes those escapes as the characters; `maxBlankLines`, `lineWidth`                                                                                                                                           |

A `"files"` entry (below) that includes a file replaces these defaults, and one with `"steps": []` turns them off;
the built-in steps are `properties`, `json`, `xml`, `yaml` and `toml` (these two run oxfmt), `shell` (shfmt), `dockerfile` (dockerfmt), `kotlin` (ktfmt) and `groovy` (Groovy-Eclipse), which take the options
above (`indent` for `indentWidth`):

```jsonc
"files": [
  { "include": ["src/main/resources/legacy/**"], "steps": [] },
  { "include": ["**/*.json"], "steps": [{ "step": "json", "indent": 4 }] }
]
```

## Spotless compatibility

The common Spotless steps are built in: import order (`ImportOrder`), removing unused imports
(`UnusedImport`) and license headers (`LicenseHeader`, with `$YEAR`).

Files other than Java get Spotless's own steps, listed in `"files"` (in the root config only): each entry
names the files it applies to and the steps that format them, in order. jpm provides Spotless's jars and the
formatters the steps download (needs jpm 0.15.0 or newer), and `jpm format --check` reports a file the steps
would change.

```jsonc
"files": [
  { "include": ["**/*.kt", "**/*.kts"], "steps": ["ktfmt", "trimTrailingWhitespace", "endWithNewline"] },
  { "include": ["**/*.scala"], "steps": [{ "step": "scalafmt", "version": "3.8.3", "config": ".scalafmt.conf" }] },
  { "include": ["**/*.json"], "steps": [{ "step": "jsonSimple", "indent": 2 }] },
  { "include": ["**/*.md"], "steps": ["trimTrailingWhitespace", "endWithNewline"] }
]
```

| Step                                       | Formats                                                                                                                                    | Options                                                                                                                                                                                                                             |
| ------------------------------------------ | ------------------------------------------------------------------------------------------------------------------------------------------ | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `kotlin`                                   | Kotlin, with ktfmt in Kotlin's own style (by default)                                                                                      | `indent` (4), `lineWidth` (100)                                                                                                                                                                                                     |
| `groovy`                                   | Groovy, with Groovy-Eclipse (by default)                                                                                                   | `indent` (4), `lineWidth` (120), `useTabs`                                                                                                                                                                                          |
| `prettier`                                 | what the project's own Prettier formats ([Prettier and ESLint](#prettier-and-eslint))                                                      |                                                                                                                                                                                                                                     |
| `eslint`                                   | JavaScript, TypeScript and more, with the project's own ESLint                                                                             |                                                                                                                                                                                                                                     |
| `ktfmt[@<version>]`                        | Kotlin, with ktfmt in its default (Meta) style                                                                                             |                                                                                                                                                                                                                                     |
| `ktlint[@<version>]`                       | Kotlin, with ktlint                                                                                                                        |                                                                                                                                                                                                                                     |
| `scalafmt[@<version>]`                     | Scala, with scalafmt                                                                                                                       | `config`: a `.scalafmt.conf`                                                                                                                                                                                                        |
| `jacksonJson`, `jsonSimple`                | JSON                                                                                                                                       | `jsonSimple`: `indent` (default 4)                                                                                                                                                                                                  |
| `jacksonYaml`                              | YAML                                                                                                                                       |                                                                                                                                                                                                                                     |
| `dbeaverSql`                               | SQL, with DBeaver's formatter                                                                                                              | `config`: a DBeaver properties file                                                                                                                                                                                                 |
| `oxfmt`                                    | Markdown (by default), JavaScript, TypeScript, CSS, HTML, GraphQL, Vue, with oxfmt's native binary ([Other file types](#other-file-types)) | `options`: [oxfmt options](https://oxc.rs/docs/guide/usage/formatter/config-file-reference.html) on top of jpm-format's `{"embeddedLanguageFormatting": "off"}`; or `config`: an oxfmt config file (`.oxfmtrc.json`) to use instead |
| `biome`                                    | JavaScript, TypeScript, JSX, JSON, CSS, GraphQL, with Biome's native binary                                                                | `options`: what a [`biome.json`](https://biomejs.dev/reference/configuration/) would have, such as `{ "formatter": { "indentStyle": "space" } }`; or `config`: a `biome.json` to use instead                                        |
| `buf`                                      | Protobuf, with buf's native binary                                                                                                         |                                                                                                                                                                                                                                     |
| `clangFormat`                              | C, C++, Objective-C, with clang-format's native binary                                                                                     | `style` (default `"LLVM"`): a style by its name; or `config`: a `.clang-format` file                                                                                                                                                |
| `gofumpt`                                  | Go, with gofumpt's native binary                                                                                                           |                                                                                                                                                                                                                                     |
| `ruff`                                     | Python, with ruff's native binary                                                                                                          | `config`: a `pyproject.toml` or `ruff.toml`                                                                                                                                                                                         |
| `sqruff`                                   | SQL, with sqruff's native binary                                                                                                           | `dialect` (default `"ansi"`), `lineWidth` (120), `indent` (4); or `config`: a `.sqruff` file                                                                                                                                        |
| `gherkinUtils[@<version>]`                 | Cucumber `.feature` files                                                                                                                  | `indent` (default 2)                                                                                                                                                                                                                |
| `sortPom[@<version>]`                      | `pom.xml`, with SortPom                                                                                                                    | SortPom's options by their names in Spotless (`nrOfIndentSpace`, `expandEmptyElements`, `predefinedSortOrder`, `sortOrderFile`, `sortDependencies`, `sortPlugins`, `sortProperties`, ...)                                           |
| `trimTrailingWhitespace`, `endWithNewline` | any text                                                                                                                                   |                                                                                                                                                                                                                                     |
| `indent`                                   | any text                                                                                                                                   | `type`: `"space"` (default) or `"tab"`, `width` (default 4)                                                                                                                                                                         |
| `greclipse[@<version>]`                    | Groovy and Gradle, with Groovy-Eclipse                                                                                                     | `config`: an Eclipse formatter preferences file                                                                                                                                                                                     |
| `removeSemicolons`                         | Groovy                                                                                                                                     |                                                                                                                                                                                                                                     |
| `properties`, `json`, `xml`                | jpm-format's own, on by default ([Other file types](#other-file-types))                                                                    | `maxBlankLines`; `json`, `xml`: `indent`                                                                                                                                                                                            |

A step takes its formatter's version after `@` (or as `"version"`), else Spotless's default. Globs starting with
`**/` match at the project root too. Java files are always formatted by jpm-format itself.

## How it works

- One parser for everything: javac's. It parses every Java version exactly as the compiler does, and the same
  tree serves the formatter, the linter and type attribution.
- The layout engine (`Layout`, with `Tokens` and `Syntax`) rewrites only the whitespace between javac's tokens; `Breaks` chooses
  the line breaks.
- The other styles (`"open-java-format"`, `"palantir"`, `"google-java-format"`, `"eclipse"`, a jar or a Git repository) run the formatter
  itself, which jpm downloads, in a class loader of its own.
- Built-in rules are compiled into jpm-format. Files are processed in parallel.
- The built-in styles run on any JDK with javac, in the JVM jpm starts. Palantir Java Format and google-java-format
  need javac's internal packages, so with another `java.style` jpm-format exports them itself on JDK 21–23, and
  on newer JDKs starts a second JVM with `--add-exports` (with class data sharing, so later starts are fast).
- Newer JDKs changed javac's internal tree in a way Palantir Java Format cannot read yet. With another
  `java.style`, when jpm starts jpm-format on such a JDK, it moves the run to JDK 21 (`jpm java home 21`, which installs it if needed);
  `JPM_FORMAT_JAVA_HOME` picks the JDK instead.
- jpm 0.25.0 and newer build jpm-format natively when they install it and start that binary; `jpm build --native`
  builds the same binary into `dist/jpm-format`. It has javac inside it, which reads the platform classes
  (`java.base` and the rest) from a JDK on disk: `JPM_JAVA_HOME` or `JAVA_HOME` when it is JDK 25, else
  `jpm java home 25`. What loads jars at run time runs on a JVM: custom rules, another `java.style` and
  `jpm format test` move the whole command there, and Spotless's steps (Kotlin, Groovy, Gherkin, `"files"`) run in one
  JVM the binary starts only when a file needs them. That JVM is `JPM_FORMAT_CLASSPATH` (on the JDK above) if set,
  else the classpath and `java` jpm passes every extension it starts (`JPM_EXTENSION_CLASSPATH`,
  `JPM_EXTENSION_JAVA`, jpm 0.25.0 and newer), else `jpm-format-<version>-bundle.jar` next to the binary
  (`jpm build --bundle --native` writes both) on the JDK above
  ([ADR 0008](docs/adr/0008-native-jpm-extension.md)). The output is the same as on the JVM.
- Native formatters (oxfmt for Markdown, YAML and TOML, shfmt for shell scripts and, where asked for, buf for Protobuf) are binaries jpm-format downloads from the tool's release, pinned by
  version and SHA-256 and cached outside the project; oxfmt formats copies of the files in a temporary folder,
  many in one run ([ADR 0009](docs/adr/0009-native-formatters.md)).

## Status

Before 1.0, nothing is stable. What is still to come is in [ROADMAP.md](ROADMAP.md).

## Developing

Installing jpm-format needs jpm 0.35.0 or newer, which knows the `"lsp"` of its `"extension"` block (versions
before stop at it as an unknown field); building it in any project needs jpm 0.14.0 or newer. The layout engine is built on javac's internal syntax tree, which
`"javacArgs"` opens with `--add-exports`, and javac refuses that together with `--release`. jpm 0.14.0 builds an
extension with the JDK its own `"java"` names (25 here), so it compiles without `--release` whatever the project's
`"java"`; older versions build it with the project's JDK, and stop with `"javacArgs" has --add-exports ...` when
that is not 25 (`jpm jvm exec 25 jpm format` works around it). Installing jpm-format builds it from
source, so this applies there too.

```sh
jpm test
jpm build
jpm start -- --check            # jpm-format on itself, on its runtime classpath
```

`JPM_FORMAT_RELAUNCH=1` forces the second-JVM path, to test it on a JDK before 24.

## License

MIT, see [LICENSE](LICENSE).
