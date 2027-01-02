# Rules

Every rule's id is the name used in config (`linter.rules.<category>.<id>`), in
`// jpm-ignore lint/<category>/<id>: <reason>`, in `@SuppressWarnings("<id>")` and in `//noinspection <id>`.
Formatters are applied by `jpm format`; their findings in `--check` are differences from the formatted
text. Lint rules only report.

## format

### JavaFormat

The layout of the code: indentation, line breaks, spacing. `java.style` picks it:

- `"jpm"`, the default: the style below (ADR 0012, ADR 0014, ADR 0018);
- another formatter, see [Other formatters](#other-formatters).

#### The jpm style

A line break shows the structure of what it breaks. Lines are up to `java.lineWidth` (120), blocks 4 in and wrapped lines 8.

- **Line breaks stay** where they are between the parts of a statement or a declaration, also when it would fit on a line: between
  arguments, parameters, operators, `? :`, the calls of a chain, the parts of a `for` and the resources of a `try`, and after
  `->`. Others are joined. A line that does not fit gets as few more as it needs, the outermost first.
- **Chains** of calls stay on the lines they have. One without line breaks that does not fit gets one
  call per line, unless only one of its calls has arguments. A single call after a short start, as in `getLogger().warn(…)`, keeps its place
  if a line of its own does not make it fit. One after a call with arguments, as in `Effect.of(…).map(…)`, starts a line if all of it fits there. A `.stream()` stays with what it streams, and a fluent logger's `log.atInfo()` together.
- **Lambdas**, anonymous classes, switches and text blocks stay on the line of their call, with only their body below it.
- **`->`**: a line break after it goes if the body does not fit on the next line either, if it is a `switch`, or if the line goes on after the lambda.
- **Arguments** that do not fit go on the next line together, if they fit there and have no line breaks, with the `)` on a line of its own; else they fill the lines from
  the call on, and the `)` follows the last. If the first starts a line, the `)` always gets its own. If the first is broken itself and another
  starts a line after it, all of them start below the call, and the last call of a chain, if only it has arguments, moves to a line of its own if it fits there as a whole. What follows a `)` that starts a line stays
  after it if all of it fits, else each call gets a line. One that is a chain with line breaks
  starts a line if its first line fits only there. The keys of a `Map.of` stay with their values, which are broken inside if they do not fit, and nothing follows a `? :`, a chain or a call on several lines, unless it ends in a line that starts with its `)` or `}`. The values of a format string go together on the line after it if they
  fit there.
- **Parameters** and record components that do not fit start on a line of their own, as few and as even lines as possible, and the
  `)` after them gets its own. Those already grouped or listed one per line stay so.
- **Values** start on the line of the `=`, also when the code has them on the next, and are broken inside if they do not fit. Only one
  whose first part does not fit there, as a long string, goes on the next line. A `new` or a call that is not part of a chain gets
  its arguments on the next line, if they fit there, and the `)` on its own.
- **`&&` and `||`** without line breaks break before every operator of a condition, unless it ends in a `switch` whose first line fits, **`+`** only where the line is full, with a label and its value
  kept together, and **`? :`** before both. One in the last value of another stays in line with it if its condition and first value fit on the
  line of the `:`; else its values are further in. A chain of three or more that does not fit has a line for each.
- **Strings** are never split, also if they end past the width. `//` comments on a line of their own are, at a space.
- **A lambda with a block** stays on the line of its call, also with short arguments after it. If that line is too long, the call moves to the
  next one as a whole, if it is not the first argument: `g("…",⏎ h((a, b) -> {`.
- **Headers**: `extends` stays while it fits, `implements` and `permits` go on a line of their own when the header does not fit. In a
  record the components break first, and `implements` stays after the `)`; interfaces that do not fit there
  fill the lines as those of a class do. An only component stays on its line if several interfaces follow, or one that does not fit after its `)`. Those that go on a second line start in the column
  of the keyword.
- **`when`** stays on the line of its `case` if the guard fits there, also when the code has it on the next line; else it starts one.
  If the guard ends with a record pattern that is all that does not fit, only the components go on the next line: `case A a when b instanceof C(⏎…⏎) -> {`.
- **`for` and `try`**: the parts of a `for` and the resources of a `try` that start a line, or do not fit on one, line up under the first.
  If the first resource starts a line, they are 8 in and the `)` gets its own line.
- `if (x) return;` stays on one line, and so does a `return;` on the line after its `if (x)`. A `switch` follows its `if (x)`, `else` or loop
  if its first line fits there, and so does a `try`, loop or `synchronized` with a block that the code has there. In a `case X:` that starts with a block, what follows the block is in the column of its `}`. Empty bodies take two lines (`EmptyBodies`), and one blank line in a
  row is kept at most (`java.maxBlankLines`), also at the start and the end of a block (`KeepBlankLines`).
- Enum constants and the rows of an array keep their lines, and a statement with a comment in the middle stays as written.
- Modifiers are in the usual order (`ModifierOrder`).

`java.lineWidth`, `java.indentWidth`, `java.continuationIndentWidth`, `java.arrayIndentWidth`, `java.useTabs` and `java.maxBlankLines` change its
numbers, as an `.editorconfig` does; nothing else can be configured. `// @formatter:off` keeps a part as it is.

`java.lineWidth` is 20 to 1000, `java.indentWidth` 1 to 16, `java.continuationIndentWidth` 1 to 32 (twice `indentWidth` by
default), `java.arrayIndentWidth`, for the elements of an array initializer, 1 to 32 (`indentWidth` by default) and `java.maxBlankLines` 1 to 10. A text block moves as a whole, which keeps its value; tabs in its indentation become
spaces. `java.enabled: false` turns the whole formatter off.

#### Other formatters

`java.style` can also name another formatter: `"open-java-format[@<version>]"`
([open-java-format](https://openjavaformat.dev), its latest release without a version), `"palantir[@<version>]"` (Palantir Java Format, 2.103.0 without a
version: the release jpm-format's own fork of it came from, before ADR 0006 removed the fork),
`"google-java-format[@<version>]"` (its latest release without a version), in any version syntax jpm reads, or
`"eclipse[@<version>]"`: Eclipse's JDT formatter, through Spotless's Eclipse step (Spotless 4.12.0, the Eclipse
version Spotless picks without one), with the profile exported from Eclipse in `java.eclipseConfig`. jpm
downloads it (`dependencies/resolve`, so it needs jpm 0.15.0 or newer), and it runs in a class loader of its own
with its own defaults: `lineWidth`, the indentation settings, `useTabs` and the rest of the `jpm` style do not apply. The
import rules, `LicenseHeader` and the linter still do.

It can also name a formatter that is not on a Maven repository: the URL of a jar (`https://`, or `file:`), with
`#sha256=<hex>` after it to pin what is downloaded (kept in `.cache/format/formatters/`), or a Git repository
that jpm builds, `"github:author/formatter[@<version>|#<branch>]"` (also `gitlab:` and `codeberg:`; its newest
tag without either; needs jpm 0.15.0 or newer, with the project's `dir`).

After `#` can also be a tag or a full commit, and the repository need not be a jpm project. Palantir Java Format, google-java-format
and their forks build with Gradle or Maven, and jpm-format builds them so: `"github:google/google-java-format#master"`. That
needs `git` and the repository's wrapper (`gradlew`, `mvnw`) or `gradle` or `mvn` on `PATH`, runs on JDK 21 (`JPM_FORMAT_JAVA_HOME`
names another) and takes minutes, once per commit; the jars are kept in `~/.cache/jpm-format/formatters/`. A branch is looked up
once a day, so the output can change with it: name a commit to pin it. Building runs the repository's code, so only name one you
trust ([ADR 0017](adr/0017-formatters-from-a-branch.md)).

The jar is either a build of Palantir
Java Format or google-java-format (their `Formatter` class, with their defaults), or a jpm-format rule set: a
`RuleSet` listed in `META-INF/services/dev.jpm.format.api.RuleSet` whose `Formatter` rules then run in place of
the layout engine, in the order they register, each on the previous one's output.

### ModifierOrder

Modifiers in the order the Java Language Specification lists them: `public static final`, not `final static public`.
Annotations between them stay where they are, except that `@Override`, `@Deprecated` and `@Contract` come in
this order.

### EmptyBodies

An empty body is written `{` and `}` on two lines, the closing brace under the first line of the declaration or statement (of the
`if` or `try` for `else`, `catch` and `finally`). Applies to methods, classes, records, interfaces, initializers, lambdas,
anonymous classes, `switch` and its cases, and the blocks of all statements. Array initializers and empty enums keep `{}`.

### MemberBlankLines

One blank line around methods, nested classes and initializer blocks; none required between fields, after the class header or
before its end. The blank line goes before the member's comments; when it has a Javadoc, right before the Javadoc, also when the
member is the class's first, and for top-level types.

### KeepBlankLines

Blank lines the code already had stay, up to `java.maxBlankLines` (1 by default, 1 to 10), also at the start and the end of a
block and between arguments on lines of their own. An empty body has none.

### JavadocLayout

Javadoc keeps its text and its line breaks, and gets one form:

```java
/**
 * Adds two numbers, like {@link Math#addExact(int, int)}.
 * <p>
 * A paragraph of its own.
 *
 * @param a     the first
 * @param total the sum so far, which
 *              goes on here
 * @return the sum
 * @throws ArithmeticException if it is too large
 * @since 1.0
 */
```

- The descriptions of the `@param` tags start in one column, after the longest name, and so do those of the `@throws` tags. A
  description on the line after its tag moves up to it.
- Tags are sorted: `@param`, `@return`, `@throws`, all others, `@see`, `@since`, `@deprecated`; those of one kind keep their order.
  `@exception` becomes `@throws`.
- One blank line comes before the first tag, in Markdown comments (`///`) too, and none between tags.
- An empty line between two paragraphs becomes `<p>`.
- The parameter types in `{@link}`, `{@linkplain}` and `@see` have a space after each comma.
- Lines lose their extra indentation; from a list or a table on they keep it to each other.

A `<pre>` and a `{@snippet}` stay as they are, `/** Text. */` stays on one line, the text of a longer one starts on the line after `/**` and its `*/` has a line of its own, Markdown comments are otherwise left as written,
and so are comments without a `*` at the start of every line.

Only the Javadoc of the package, the module, top-level types and the fields, methods and classes of the classes among them is
formatted, not that of local or anonymous classes' members, initializers or local variables.

### LineCommentSpacing

`//TODO` keeps the text right after the slashes, and the space before a comment that ends a line of code stays as written
(`int x;  // why`), with four spaces for a tab. When the rule is off, `//` is followed by a space and a comment that ends a line
comes after one.

### ImportBlankLines

The blank lines between imports, from `imports.groups`: none between imports of one group, one between imports of different groups, in the order they are written
(`ImportOrder` sorts them). Imports with a comment on a line between them are left alone.

### ImportOrder

Sorts imports into `imports.groups` (default: all other imports, then `javax.*` and `java.*`, then static
imports), a blank line between groups; within a group, the imports of each
pattern in the pattern's order, each alphabetical. A pattern is `*`, a prefix like `java.*`,
or an exact name; prefix with `static ` for static imports; the most specific pattern wins. Duplicates are
dropped. With `imports.wildcardThreshold` > 0, that many imports from one package become `package.*`.
Imports with comments between them are left alone. Off with `imports.sort: false`.

### LicenseHeader

Puts the text `java.licenseHeader` (or that in `{ "file": "…" }`) at the top of every file, replacing the comments before
the `package` line, like Spotless. The text is written without `/*`, `*/` or `//`: jpm-format makes it a comment. One line
that fits into `lineWidth` stays on one line:

```java
/* Copyright 2026 Acme */
```

Longer text is wrapped at `lineWidth`, and goes between `/*` and `*/` on lines of their own, as does text with line breaks,
which are kept:

```java
/*
Copyright 2026 Acme

Licensed under the MIT License.
*/
```

`$YEAR` is the current year, but a year or range already in a header with the same text is kept, also when that is
laid out differently. In a file without a package, other leading comments such as a class's Javadoc are
kept after the header. Only runs when a header is configured.

## style

### UnusedImport

Removes unused imports, redundant ones (`java.lang.*` and the file's own package) and duplicates. Names used
only in Javadoc (`{@link}`, `{@linkplain}`, `{@value}`, `@see`, `@throws`, including the parameter types of
`{@link #m(Map)}`) or in Markdown doc comments (`/// [File]`) count as used. Wildcard imports are removed only
when redundant or duplicated. Off with `imports.removeUnused: false`.

### UnnecessaryModifier

Removes modifiers the language implies: `public` and `abstract` on interface methods, `public static final` on
interface fields, `public static` on types in interfaces, `static` on nested interfaces, enums and records,
`final` on records, `private` on enum constructors. Removing them never changes behaviour.

### MissingOverrideAnnotation

_Needs types._ A method that overrides or implements a supertype's method but has no `@Override`. The fix
adds it (offered, not applied).

### NonJavadocComment

Off by default. A `//` or `/* */` comment, for projects that keep decisions in documents and explanations in
Javadoc. Javadoc, suppression comments (`jpm-ignore`, `noinspection`) and comment markers inside strings,
character literals and text blocks are left alone, and so are comments with a `TODO` or `FIXME`, always: they are
[TodoComment](#todocomment)'s, even when that rule is off. The fix removes the comment, a comment on a line of its own
with its line and a trailing one with the space before it; it is offered, not applied. Turn it on with
`"linter": { "rules": { "style": { "NonJavadocComment": "error" } } }`, and leave out vendored code with
`ignore` or `overrides`.

### TodoComment

A warning by default. A `TODO` or `FIXME` in a `//`, `/* */` or Javadoc comment of a Java file; the message has the
text from the marker to the end of its line. As in IntelliJ's default TODO patterns, the marker is a whole word in any
case, anywhere in the comment: `// todo: x`, `//FIXME(ann) x` and `// a todo list` are reported, `TODO_LIST`, `todos`
and `$todo` are not. Each line with a marker is one finding, at its first marker. String literals and text blocks are
not comments. In Javadoc (and `///` comments), `{@code}`, `{@literal}`, `{@link}`, `{@linkplain}`, `{@value}`,
`{@snippet}`, `<code>`, `<pre>`, backticks, HTML tags and the names after `@param` and `@see` are left alone, and so
are suppression comments (`jpm-ignore`, `noinspection`) everywhere. Reported only. Keep one with
`// jpm-ignore lint/style/TodoComment: <reason>` or `//noinspection TodoComment` on the line before it, or turn the
rule off with `"linter": { "rules": { "style": { "TodoComment": "off" } } }`.

### BareJavadocUrl

A warning by default. An `http` or `https` URL in Javadoc that is not a link, which Javadoc shows as plain
text. URLs inside an HTML tag (such as `<a href="…">`), between `<a>` and `</a>`, in `{@code}` and
`{@literal}`, and in `<code>` and `<pre>` are left alone, as are punctuation after the URL and a closing
parenthesis it did not open. The fix wraps the URL in `<a href="…">…</a>`; it is offered, not applied.

### SequencedCollectionMethodCanBeUsed

_Needs types._ A warning by default. A `java.util.List` used by index where Java 21's sequenced-collection
methods say it directly:

| Call                           | Becomes         |
| ------------------------------ | --------------- |
| `list.get(0)`                  | `getFirst()`    |
| `list.get(list.size() - 1)`    | `getLast()`     |
| `list.remove(0)`               | `removeFirst()` |
| `list.remove(list.size() - 1)` | `removeLast()`  |
| `list.add(0, x)`               | `addFirst(x)`   |
| `list.add(list.size(), x)`     | `addLast(x)`    |

Only the overloads that take an index count, so `remove(Object)` is left alone, and so is `list.add(x)`, which
already adds at the end. jpm-format does not know which Java release a project targets, so turn the rule off
for code that targets a release before Java 21:
`"linter": { "rules": { "style": { "SequencedCollectionMethodCanBeUsed": "off" } } }`. For the `Last` methods,
the list before `.size()` must be the same expression, as written, as the one before the call. The fix is
offered, and applied only if the rule is in `linter.quickFix`: on an empty list the new `get` and `remove`
methods throw `NoSuchElementException`, not `IndexOutOfBoundsException`.

### MathClampMigration

_Needs types._ A warning by default. A value bounded with `Math.max` and `Math.min` where Java 21's `Math.clamp`
says it directly: `Math.max(lo, Math.min(v, hi))` and `Math.min(hi, Math.max(v, lo))`, with the arguments of
either call in any order, become `Math.clamp(v, lo, hi)`. Both calls must be written `Math.max` and `Math.min`,
and the three operands must have the same primitive type (`int`, counting `byte`, `short` and `char`, `long`,
`float` or `double`), so that `clamp` returns what the calls did. Of the inner call's two operands, the bound is
a constant if one of them is, and the second otherwise. Two constant bounds with `lo > hi` are left alone. Like
`SequencedCollectionMethodCanBeUsed`, turn it off for code that targets a release before Java 21.

The fix is offered, and applied only if the rule is in `linter.quickFix`: `Math.clamp` throws
`IllegalArgumentException` when `lo > hi`, where the two calls returned a bound. It is not offered when it would
change the order in which two operands that call methods or have side effects run.

### DeprecatedWithoutJavadoc

A warning by default. A class, method or field with `@Deprecated` whose Javadoc has no `@deprecated` tag saying
what to use instead, and one with a `@deprecated` tag but without `@Deprecated` (javac's `dep-ann`), which
compilers and IDEs then do not warn about. The fix for the second adds `@Deprecated`; it is offered, and applied
only if the rule is in `linter.quickFix`.

### MissingSinceTag

A warning by default, for what a module exports. Javadoc without an `@since` block tag, which says in which version
something was added.

- Where: what other modules can use, that is the `public` and `protected` declarations in the packages that the
  `module-info.java` exports to everyone. Tests are left alone. In code without a `module-info.java` the rule reports nothing,
  unless the config turns it on (`"linter": { "rules": { "style": { "MissingSinceTag": "warn" } } }`): then everything counts
  there.
- Counted: the Javadoc of types, methods, constructors, fields and enum constants, of a module, and of the package in
  `package-info.java`. A member is reported also when its class has the tag.
- Left alone: declarations without Javadoc, methods with `@Override`, Javadoc that is only `{@inheritDoc}`, record
  components (`@param` documents them), a comment before `package` in any other file (Javadoc does not read it), and
  Markdown doc comments (`///`).
- An `@since` within a sentence or in an inline tag such as `{@code}` or `{@snippet}` is not a tag.

There is no fix, as the version is not known.

### ClassCanBeRecord

A final class that only holds data, which a record says in fewer lines. A warning by default. Only a top-level or
static class that extends nothing and is not `Serializable` (records serialize differently), whose instance fields
are all private and final, set by its one constructor from parameters of the same names and types, in order, with
`this.x = x;` and nothing else. It must declare `equals` and `hashCode` itself, since a record's own would compare
what the class's identity compared before, and its other members may only be accessors (`x()`, `getX()` or `isX()`
returning a field), `toString` and static members. Annotations on the class, its fields or its constructor keep it a
class, since frameworks may read them. The fix rewrites the class as a record, deleting the fields, the constructor
and the `x()` accessors the record has itself, and keeping the rest; it is not offered when a comment would be lost.

### MissingSerialAnnotation

A member of a serializable class that serialization calls by its name, without `@java.io.Serial`:
`serialVersionUID`, `serialPersistentFields`, `writeObject`, `readObject`, `readObjectNoData`, `writeReplace` and
`readResolve`, with the signatures serialization looks for. The annotation lets javac check them. A warning
by default, except in modules for a Java version before 14, which has no `@Serial`. A class is serializable if, with types,
it is a `Serializable`; without, if it names `Serializable` or `Externalizable` after `implements`. Enums and
records are left alone. The fix adds `@Serial` and its import.

### NullnessAnnotations

A warning by default. A nullness annotation from another library than the one the project uses: JSpecify
(`org.jspecify.annotations`) unless the option `preferred` names another. The libraries, by the name `preferred`
takes: `jspecify`, `jetbrains` (`org.jetbrains.annotations`), `jsr305` (`javax.annotation`), `jakarta`
(`jakarta.annotation`), `spotbugs` (`edu.umd.cs.findbugs.annotations`, FindBugs' package too), `checker` (the
Checker Framework's `org.checkerframework.checker.nullness.qual`), `android` (`androidx.annotation`),
`android-support` (`android.support.annotation`), `eclipse` (`org.eclipse.jdt.annotation`) and `spring`
(`org.springframework.lang`). Lombok's `@NonNull`, which generates a check, and Bean Validation's `@NotNull` are
not nullness annotations here. With `"preferred": "any"`, no library is preferred, and an annotation from a second
library in a file that uses one already is reported instead:

```jsonc
"linter": { "rules": { "style": { "NullnessAnnotations": { "level": "warn", "options": { "preferred": "jetbrains" } } } } }
```

Annotations are found by the file's imports and qualified names, so no types are needed. The fix moves every
annotation of that library in the file to the preferred one (`@NotNull` becomes JSpecify's `@NonNull`) and
replaces its imports. It is offered only when each of them is the library's nullable or non-null annotation,
imported by name, and stands on a simple type: on an array (`@Nullable String[]`) or a qualified type, a type-use
annotation such as JSpecify's says something else than a declaration annotation such as `javax.annotation`'s. The
preferred library must be on the classpath for the result to compile.

### Nullability

_Needs types._ A warning by default. A value that may be `null` where `null` fails or is not allowed: dereferenced or unboxed,
or passed, returned or assigned where an annotation forbids it. What is `null` on every path is reported by
[DataFlowIssue](inspections.md#dataflowissue) instead.

It also reports nullness annotations that are needless, with a fix that removes them:

- `@NonNull` where a default such as `@NullMarked` says so already, on declarations, type arguments, bounds and array
  elements. On a type variable (`@NonNull T`), a local variable or the parameter of `equals` it does say something, and
  Lombok's `@NonNull` generates a check: these are not reported.
- `@Nullable` on a final field that is never `null`: its initializer, or every assignment in the constructors and
  initializer blocks, is certain to be an object, by what it is (`new`, a literal) or by the annotations and contract of the
  method or parameter it comes from. Fields of records are not reported.

A value may be `null` if an annotation says so, if a check of it (`if (x == null) log();`) lets it through, or if a contract
says so. Values are followed through assignments, branches, loops, `switch`, `try`, lambdas and calls.

- **Annotations** of every library [NullnessAnnotations](#nullnessannotations) knows, on declarations and on types: the
  elements of an array (`@Nullable String[]`) and type arguments (`list.get(0)` of a `List<@Nullable String>`). JSR 305's
  nicknames and `when` count, and `@UnknownNullability` and the like turn checks off.
- **Defaults**: JSpecify's `@NullMarked` and `@NullUnmarked`, JetBrains' `@NotNullByDefault`, JSR 305's
  `@ParametersAreNonnullByDefault` and every `@TypeQualifierDefault`, Eclipse's `@NonNullByDefault`, Spring's `@NonNullApi`
  and `@NonNullFields`, on a method, class, package or module; the nearest one counts. The parameter of `equals` has none.
- **Contracts**: JetBrains' and Spring's `@Contract`, also of an overridden method, those of JDK methods such as
  `Objects.requireNonNull`, and for methods without one that cannot be overridden (static, private or final methods and those of
  final classes) and whose source is in the project, what their body shows: `null -> fail`, `null -> true`, `_ -> !null`,
  `!null -> param1`. After `if (isBlank(s)) return;`, `s` is not `null`. The assertions of test and validation libraries, such
  as `assertNotNull` and `checkArgument`, are known by their names.
- **Collections without nulls**: `of`, `copyOf` and `ofEntries` of `List`, `Set` and `Map`, and `Map.entry`, throw for `null`, so
  an argument that may be `null` is reported, and is not `null` after the call.
- **Constants of libraries and the JDK**: a `static final` field that its class file shows to be set to an object, such as a new
  one, a lambda, or the result of a static method that always returns one, is not `null`: so is `Locale.US`.
- **The JDK**: `System.getProperty` (but not of the properties every JVM has), `getenv` and `console`, `File.listFiles`, `list`,
  `getParent` and `getParentFile`, `BufferedReader.readLine`, `getResource` and `getResourceAsStream` may return `null`. So may
  `Map.get`, and `peek` and `poll` of a queue, but there code often knows better, so they count only with the option `lookups`:

```jsonc
"linter": { "rules": { "correctness": { "Nullability": { "level": "warn", "options": { "lookups": true } } } } }
```

Then `containsKey(key)`, `!queue.isEmpty()` or a null check on the way rules it out.

A variable that is `null` before a loop is reported after it if some round may leave it `null` (`for (String s : all) if (s.isEmpty())
found = s; found.trim();`), but not if it can only be `null` because the loop never ran.

Not reported, as not enough is known: fields after a call that may change them. Two conditions that are written the same are
taken to have the same outcome, and two integers that were compared (`if (a < b)`) are remembered. Type arguments that do not fit
each other (`List<@Nullable String>` for a `List<String>`) are reported by
[NullableProblems](inspections.md#nullableproblems). Non-null fields that no constructor initializes
are reported by [NotNullFieldNotInitialized](inspections.md#notnullfieldnotinitialized).

### MissingContract

_Needs types._ A warning by default, for what a module exports. A method whose body shows a contract that its callers cannot see
if they do not have the source: the finding names the complete annotation, and the fix writes it as JetBrains' `@Contract` and
imports it. `jpm format` applies the fix without `linter.quickFix`; turn the rule off to write contracts by hand. It has the clauses, `pure = true`, or both: `@Contract("_ -> new")`, `@Contract(pure = true)` or
`@Contract(value = "null -> true; !null -> false", pure = true)`.

- Where: only if `org.jetbrains.annotations.Contract` is on the class or module path. By default, the `public` and `protected`
  methods in the packages that the `module-info.java` exports to everyone, but not tests. In code without a `module-info.java`
  the rule reports nothing, unless the config turns it on: then all that are not private count there.
- Counted: methods and constructors that cannot be overridden, and every `equals(Object)` and `hashCode()`. One whose body only throws an `UnsupportedOperationException` is
  still to be written, and left alone.
- `jpm format` never changes an `@Contract` that is there: it may say what a person knows better. What follows is reported, with
  a fix that is offered, and applied only if the rule is in `linter.quickFix`.
- An `@Contract` that is there can be completed if the body shows all it says and more. One with a clause that the body does not
  show stays, except that `pure = true` is added. One with `mutates` or `pure = false` is left as it is.
- An `@Contract` that is certainly wrong is reported in every method, also one that is not exported; the fix corrects it, or
  removes it if nothing is left of it: a clause the body breaks or that does not fit the parameters or the result, and `pure = true` on a method that
  changes something. Where the body does not show what the other clauses say, only
  [Contract](inspections.md#contract) reports it, as it does for methods that can be overridden.
- Pure: a method that returns something and whose body provably only computes it, so a getter is, too. It assigns nothing but
  its own variables, throws nothing, does not synchronize or read `volatile` fields, and calls only methods that are pure.
- `equals(Object)` and `hashCode()` should be pure, so they get `pure = true` without that proof, also if they can be
  overridden, unless the body changes something, throws, or calls a method and ignores its result. What it changes is
  reported by [ImpureEqualsOrHashCode](inspections.md#impureequalsorhashcode).
- What nullness annotations say already is left out. The numbers for which a method throws cannot be written as a contract.

### MissingUnmodifiable

_Needs types._ A warning by default. A method that always returns a `Collection` or `Map` which cannot be modified, but does not
say so. The fix writes JetBrains' `@Unmodifiable` before the type and imports it, or `@UnmodifiableView` if the result shows the
changes of another collection, as that of `Collections.unmodifiableList(field)` does. `jpm format` applies it without
`linter.quickFix`; turn the rule off to write them by hand.

```java
public @Unmodifiable List<String> names() { return List.copyOf(names); }
public @UnmodifiableView Map<String, Bank> banks() { return Collections.unmodifiableMap(banks); }
```

- Where: only if `org.jetbrains.annotations.Unmodifiable` and `UnmodifiableView` are on the class or module path, for all
  methods that are not `private`, whether or not a module exports them.
- Counted: methods that cannot be overridden (`static` or `final`, or in a `final` class, record or enum), since an override may return any
  collection. A `default` method that returns `List.of()` is therefore left alone.
- Unmodifiable: `of`, `copyOf` and `ofEntries` of `List`, `Set` and `Map`, `Stream.toList()`, the collectors `toUnmodifiableList`,
  `toUnmodifiableSet` and `toUnmodifiableMap`, `collectingAndThen` with `List::copyOf` and the like, `empty…`, `singleton…` and
  `nCopies` of `Collections`, and `unmodifiable…` around one of these or around a new collection that the method keeps to itself.
- Every `return` has to be one, also through `? :`, `switch`, local variables, `private` or `final` fields that are only ever
  assigned such collections, `subList`, `reversed`, `keySet`, `values` and `entrySet`, and calls of methods that are
  annotated or whose body shows it. `null` does not count against it. If some are views, the method returns a view.
- An annotation that is there is never changed.

### LocalCanBeFinal

A local variable or parameter that is never assigned after it is initialized, so it can be `final`. Off by default,
as is IntelliJ's inspection of the same name; turn it on with
`"linter": { "rules": { "style": { "LocalCanBeFinal": "warn" } } }`. It counts parameters of methods and constructors with
a body, local variables declared with an initializer (one per declaration: `int a = 1, b = 2;` is left alone),
for-each variables and the parameter of a catch that catches one type. Resources, multi-catch parameters and
pattern variables are already final; lambda parameters are left alone. It only reports what cannot be assigned:
any assignment, compound assignment, `++` or `--` of the variable's name anywhere in its scope (the whole `switch`
for a variable declared in a case) keeps it, even where the name means something else. A variable declared without
an initializer and assigned once on every path (`int x; if (c) x = 1; else x = 2;`) is reported too, with types:
javac's flow analysis decides, as the file is analyzed again with such variables `final` and those it reports an
error for are dropped. The fix adds `final` (after the declaration's annotations); it is offered, and
applied only if the rule is in `linter.quickFix`.

### UnnecessaryFullyQualifiedName

_Needs types._ A type named by its package where its simple name already means the same type, such as
`java.util.List` with `java.util.List` imported, or `java.lang.String`. A warning by default. javac decides: the
file is compiled again with the names shortened, and a name is reported only if the short one resolves to the same
type and the file still compiles. So a name stays qualified where a nested or inherited class, a type parameter or
a variable has the simple name, where it is not imported, and where two on-demand imports would make it ambiguous.
Imports, the package declaration and Javadoc are left alone; in `java.util.Map.Entry` only `java.util.Map` is
looked at. The fix shortens the name, and `jpm format` applies it without `linter.quickFix`, since it cannot change
what the code means; turn the rule off to keep qualified names.

### FullyQualifiedNameCanBeImported

_Needs types._ A type named by its package that is not imported, where an import would let its simple name mean
it. A warning by default. javac decides, as for `UnnecessaryFullyQualifiedName`: the file is compiled again with the
imports added and the names shortened, and a name is reported only if the short one resolves to the same type and
the file still compiles. Left alone: names `UnnecessaryFullyQualifiedName` reports, types in `java.lang` or the
file's own package, and a simple name that already means another type in the file or appears in its Javadoc, since
the import would change what it means there. Of several such types with one simple name (`java.util.Date` and
`java.sql.Date`), the one named most often is imported (the first of those named equally often) and the others stay
qualified. The fix adds the import and shortens the name; it is offered, and applied only if the rule is in
`linter.quickFix`.

### OnDemandImport

An on-demand (`*`) import such as `import java.util.*;`. Off by default, as is IntelliJ's inspection of the same
name; turn it on with `"linter": { "rules": { "style": { "OnDemandImport": "warn" } } }`. Static ones are reported
too. With types, the fix of a non-static one replaces it with a single-type import for each type of the package
(or class) the file names, in code and in Javadoc (where a name that no longer resolves would break a link), and that
of a static one with a single-static import for each member the file names by its simple name; either removes the
import if the file names nothing from it. It is offered only if javac compiles the file with the replacement and
every name means the same as before, and applied only if the rule is in `linter.quickFix`.
`imports.wildcardThreshold` makes such imports, so turning both on is a config error.

### WeakerAccess

_Needs types; off by default; project-wide._ A method or field whose access can be weaker: every use is in its own
top-level class, so it can be `private`, or every use is in its own package and it is `public` or `protected`, so
it can be package-private. A use is a call, a read or write, or a method reference, anywhere in the project's
modules, tests included; a use inside the member itself does not count.

It is off by default because access that is wider than needed does no harm by itself; turn it on with
`"linter": { "rules": { "style": { "WeakerAccess": "warn" } } }`. Left alone, so that it only reports what is
certain: `public` and `protected` members that a module exports or opens (its `module-info.java` names their
package, and their classes can be seen from outside), as other projects may use them; constructors; members of interfaces, annotations, local and anonymous classes; methods that override
another or that another overrides or implements through a subclass; abstract and native methods; `main`;
serialization members; record accessors; and members that have, or whose classes have, an annotation other
than `@Override`, `@Deprecated`, `@SuppressWarnings` and `@SafeVarargs` (frameworks find those by reflection).
Reflection and service files are not followed. A change to `private` is checked with javac in its file. The fix
changes the modifier; it is offered, never applied by `jpm format`.

Project-wide rules run after the files, over every Java file of the project's modules at once (the files given
on the command line only choose where findings are reported). The first run attributes the whole project with javac;
what it learns about each file is kept in `.cache/format/`, so later runs only attribute the files that changed and
those that use a declaration that did. If javac reports an error in any of the project's files, they report nothing
and say so, since a use may not resolve. Fields declared together (`public int a, b;`) have one access, so it is only
reported if all of them can have the weaker one. The language server runs them in the background for the open files,
with the unsaved changes of every open file.

### TrailingComma

A comma after the last value of an object or array in a JSON file. JSONC parsers accept it, so in `.jsonc` files
it is a warning by default; JSON does not, so in `.json` files it is an error at any level other than `off`. It
runs on the JSON files jpm-format formats. The fix removes the comma, and `jpm format` applies it without
`linter.quickFix`, since it cannot change what the file means; to keep trailing commas, turn the rule off:
`"linter": { "rules": { "style": { "TrailingComma": "off" } } }`.

Files that are JSONC by convention count as `.jsonc`: those in `.vscode/`, `tsconfig*.json` and `jsconfig*.json`,
`.devcontainer/devcontainer.json`, `.devcontainer.json`, `.eslintrc.json`, `.babelrc.json` and `turbo.json`.

The rules for files that are not Java (`TrailingComma`, `DuplicateKey`, `JsonComment`) run wherever those files are
checked, the language server included. `jpm-ignore` comments suppress them: `//` and `/* */` in JSONC, and
lines starting with `#` in YAML, TOML and `.properties` (or `!` there), such as
`# jpm-ignore lint/correctness/DuplicateKey: <reason>`.

## correctness

### DuplicateKey

A warning by default. A key that a JSON object, a YAML mapping, a TOML table or a `.properties` file has twice:
readers keep one of the values, often the last, and the other is lost without a word. TOML forbids it, so in
`.toml` files it is an error at any level other than `off`. It runs on the files jpm-format formats, and reports
only what it is certain of: a YAML file is read up to the first thing that is not a plain key, a sequence item, a
block scalar or a comment (such as a complex key, a flow mapping over several lines or a tab in an indent), the
merge key `<<` may repeat, and in TOML a table that both a dotted key and a table header define is left alone.

### JsonComment

An error by default. A `//` or `/* */` comment in a `.json` file: JSON does not allow comments, and strict parsers
reject the file. Files that are JSONC by convention (see `TrailingComma`) may have them, as may `.jsonc` files.

### StringEquality

_Needs types._ Two strings compared with `==` or `!=`, which compares identity, not content. Comparisons
with `null` are fine. The fix, `a.equals(b)`, is offered, not applied: it throws if `a` is null.

### UnusedLocalVariable

A local variable never used after its declaration (`UnusedParameter` reports parameters). Names starting with
`ignored` or `unused`, and `_`, are skipped. Reported only, since removing the variable could drop side effects of
its initializer. Also suppressed by `unused`.

### UnusedParameter

A parameter of a private method or constructor that its body never uses. Only private ones, since every call of
them is in the file. The fix removes the parameter, its `@param` tag and the argument from every call; it is
offered only when that certainly means the same: every argument it removes is free of side effects (a name, a
literal, a field), no method reference names the method, and javac (with types) compiles the file with the change,
or (without types) no other method or constructor of the class has the name. Names starting with `ignored` or
`unused`, `_`, varargs, annotated parameters, `@Override` methods and the private methods of serialization are
skipped. Also suppressed by `unused`.

### AutoCloseableResource

_Needs types._ An `AutoCloseable` created with `new` into a local variable and never closed. Only what is certain:
every use of the variable is a call on it, none is `close()`, and none returns something that could hold it, so the
object is neither closed, returned, stored nor passed on. Classes whose `close()` does nothing (in-memory streams,
readers and writers and the streams of `java.util.stream`) are left alone, and so are wrappers of a closeable not
created with them, such as `new BufferedReader(new InputStreamReader(System.in))`. A try-with-resources closes it.

The same goes for what the JDK's methods open: `Files.lines`, `list`, `walk`, `find` and the `new...` ones,
`FileChannel.open`, `Arena.ofConfined` and `ofShared`, and the thread pools of `Executors` that keep their threads, which
`shutdown()` ends too. Files and streams of files are also reported if nothing keeps them, as in `Files.list(folder).toList()` or
`new FileInputStream(file).readAllBytes()`. Also suppressed by `resource`.

### UnusedPrivateMember

A private field or method that nothing in the file refers to. Annotated members (frameworks may use them),
serialization members (`serialVersionUID`, `readObject` …), record components and files that import Lombok
are skipped. Also suppressed by `unused`.

### UnusedDeclaration

_Needs types; project-wide._ A warning by default. A method or field that is not private and that nothing in the
project uses (`UnusedPrivateMember` reports private ones; uses inside the member itself, such as recursion, do
not count). It skips the same members as [`WeakerAccess`](#weakeraccess), among them the API that a module exports, and
runs as it does. The API of a library without a `module-info.java` cannot be told from the rest: suppress what only other
projects use with `@SuppressWarnings("unused")`, or turn the rule off. The fix deletes the member with its Javadoc; it is offered
for methods, and for fields whose initializer is a literal or a name, never applied by `jpm format`. Also
suppressed by `unused`.

### EqualsAndHashcode

A warning by default. A class, enum or record that overrides one of `equals(Object)` and `hashCode()` but not
the other: equal objects may then have different hash codes, and `HashMap` and `HashSet` lose them. Reported only.

## complexity

### PointlessBooleanExpression

A comparison with a boolean literal that can be simpler: `x == true` is `x`, `x != true` and `x == false`
are `!x`, `x && true` and `x || false` are `x`. The fix is offered, not applied: with a `Boolean`, the
simpler form has a different static type.

### RedundantSuppression

_Needs types._ A warning by default. A key of javac's lint categories in a `@SuppressWarnings` that suppresses
nothing: `"unchecked"`, `"deprecation"`, `"removal"`, `"cast"`, `"fallthrough"`, `"serial"` and `"rawtypes"`. javac decides: for
each key, the file is compiled again with every use of the key turned off and only that category on (`-Xlint:cast`,
say), and a suppression is reported when javac then reports no warning anywhere in the class, method, field or
variable it annotates. A warning inside nested suppressions keeps all of them, so removing every suppression
reported adds no warning. Nothing in a file is reported for a key when that is not certain: javac reports an error in
it, a `@SuppressWarnings` value is not a string literal (such as a constant), or another rule of the run reads the key
itself. `"rawtypes"` is IntelliJ's key too, and IntelliJ reports raw types that javac does not, such as those in casts:
it is kept wherever the declaration names a generic type without type arguments. IntelliJ's inspection names are left alone; a compiler other than javac (such as Eclipse's) may warn where javac does not. The fix
removes the key, or the annotation, with its line, if it is its only key; it is offered, and applied only if the rule
is in `linter.quickFix`.

## suspicious

### EmptyCatchBlock

A catch block with nothing in it hides the exception. A comment in the block, or a parameter named
`ignored`, `ignore`, `expected` or `_`, marks it as deliberate. Reported only.

### UnusedAssignment

A value assigned to a local variable that is never read: the variable is assigned again before any read, or the
block that declares it ends. It is followed only through the statements of that block, one after another; a
statement that names the variable anywhere else, in a nested block, a loop or a condition, counts as a read. That is
certain, since nothing outside the block sees the variable and lambdas cannot capture one that is assigned again.
An initializer the variable loses before it is read is reported too. The fix deletes the assignment, or the
initializer, when its value has no side effects. Also suppressed by `unused`.

### Deprecation

_Needs types._ A warning by default. A use of a class, method, constructor or field that is deprecated, by
`@Deprecated` or by a `@deprecated` Javadoc tag, in the project, its dependencies or the JDK. The message has the
annotation's `since`, says "marked for removal" for `forRemoval = true`, and ends with the first paragraph of the
`@deprecated` Javadoc tag, which mostly says what to use instead. For a library that needs its sources jar, which jpm-format
does not download: it is read if jpm has it, as it does once an IDE has loaded the project. The JDK's comes from its
`src.zip`. As in javac, a call of a deprecated
superclass constructor that is not written (`class B extends A {}`) is a use, and so is overriding a deprecated method
that has a body, unless the overriding method is deprecated too; a class that overrides it again further down is not
reported.

Not reported: uses in the outermost class that declares the element, in imports, in a class, method or field that is
itself deprecated, and the enum constant a `case` names. javac does warn about elements marked for removal in deprecated
code; this rule does not. It also warns about implementing a deprecated abstract method; this rule does not, as a class
has to implement it and could only suppress the warning. What does not resolve is not reported, and neither are packages, modules and
the element names in an annotation (`n` in `@Ann(n = 1)`).

`@SuppressWarnings("deprecation")` suppresses it for elements that are not marked for removal, and
`@SuppressWarnings("removal")` for those that are, as in javac; `"Deprecation"`, the rule's name and IntelliJ's, suppresses
both, and is the name for `//noinspection`. Every finding is one of javac's warnings too, so `RedundantSuppression` keeps
a suppression this rule needs. Reported only.

### ObsoleteApiUsage

_Needs types._ A warning by default. A use of a class, method, constructor or field that is marked `@Obsolete`, such as
with JetBrains' `@ApiStatus.Obsolete`, which Paper's API has: there is something better, but it is not deprecated yet. Any
annotation of that name counts. The message has the annotation's `since`.

What counts as a use is what counts for [Deprecation](#deprecation), except that overriding an obsolete method is none. Not
reported: uses in the outermost class that declares the element, in imports, and in a class, method or field that is
itself obsolete or deprecated. What is deprecated too is left to `Deprecation`. Reported only.

### SameReturnValue

A warning by default. A method with two or more `return` statements that all return the same literal, such as
`true`, `-1`, `"x"` or `null`: its branches decide nothing about the result, which is either a bug or a value no
caller needs. A method that is a single `return` of a constant, as overrides and defaults are, is left alone,
and so are methods returning `Void` (a visitor's `return null`) and returns of anything but a literal. Returns in lambdas and in nested and local classes count for
them, not for the method around them. Reported only.

## suppressions

### UnusedSuppression

A `jpm-ignore` comment that suppresses nothing, or a `@SuppressWarnings` key or `//noinspection` name of a rule only
jpm-format has (a custom rule, or a built-in one whose name is not also an IntelliJ inspection's, such as
`BareJavadocUrl` or `NonJavadocComment`) that suppresses nothing. Only reported when the rules it names ran. Names
javac and IntelliJ read too are left alone, since they may warn where jpm-format does not.

### InvalidSuppression

A `jpm-ignore` comment without a reason, with an unknown target, or a `jpm-ignore-start` without its
`jpm-ignore-end`. It suppresses nothing.

## Always on

- `syntax/ParseError`: the file does not parse; nothing else runs on it, and it is left unchanged. A file that is not UTF-8 is a parse error too.
- `style/SpotlessSteps`: a file the steps in `"files"` would change, or one a step failed on, such as ktlint reporting what it cannot fix; the file is left unchanged and the other files are still checked.
- `internal/NotIdempotent` (`--debug`): formatting a formatter's output again changes it.
- `internal/RuleCrash`: a rule threw, or a formatter produced code that does not parse (its change is dropped).
