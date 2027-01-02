# jpm-format

## 0.27.1

### Patch Changes

- Files outside the source folders of a named module, such as folders that only other modules of the workspace compile, no longer stop the run with "bad value for --patch-module option"

## 0.27.0

### Minor Changes

- Report an `equals(Object)` or `hashCode()` that changes something (`ImpureEqualsOrHashCode`), and write `pure = true` into the contracts of those that do not

## 0.26.0

### Minor Changes

- Keep line breaks between arguments, operators, `? :`, the parts of a `for` and resources, and before the statement after an `if`, also where it would all fit on one line
- Adopt what open-java-format lays out better: arguments that fit together on the next line go there, all start below the call if the first is broken itself, a lambda stays whole if its call fits on a line of its own, and `.stream()` stays with what it streams
- Start a value after its `=` and break inside it, a `new` or single call with its arguments on the next line, instead of moving all of it below
- Do not leave a short last argument on a line of its own, move a chain that starts better there to the next line, drop line breaks after `->` and before a call that do not help, start a line after a `? :` on several lines, keep the keys of `Map.of` with their values, and keep the only component of a record on its line
- Add `MissingUnmodifiable`: methods that always return a collection or map which cannot be modified get JetBrains' `@Unmodifiable` or `@UnmodifiableView`, if these are on the class or module path

### Patch Changes

- Break a long `case` whose guard ends with a record pattern inside that pattern's parentheses
- `RedundantTypeArguments` also finds type arguments for which javac infers `? extends Object` instead of `?`
- Keep `when` on the line of its `case` if the guard fits there, and a space between `when` and `(`
- Start a line with the only call after one with arguments if it fits there, instead of breaking its arguments
- Keep a `switch` on the line of its `if`, `else` or loop if its first line fits there
- Keep the keys of `Map.of` with their values also if those do not fit on the line, and leave no short line before an argument that is broken inside
- Keep `a && switch (b) {` on one line if it fits, instead of breaking before every operator because of the lines of the `switch`
- Never split strings, also if they end past the line width
- Keep the interfaces of a record after its `)` if they fit within the line width, and else fill the lines with them, instead of giving each a line past 75% of the width
- Do not leave short lines among parameters and `case` labels, and keep what follows a `)` that starts a line after it
- Keep the only call of a chain after its start if its own line does not make it fit, put the values of a `? :` in another further in than those of the outer one, and write no space after the type arguments of a method reference
- Start a line after an argument that is a chain or a call on several lines, so that what follows does not read as a part of it
- Start interfaces on a second line in the column of `implements`, `extends` or `permits`, wrap the labels of a `case` before its `->` ends past the line width, and in Javadoc put a space before `</pre>` and the text of a longer comment on the line after `/**` and its `*/` on its own
- Measure what follows a text block from the line it starts on, so a call after it that fits is not split
- Put `@Override`, `@Deprecated` and `@Contract` in this order
- In a `case X:` that starts with a block, line up what follows the block with its `}`
- Indent an `else` block after a body without braces as its `if`, and line up the types of a `catch` after an empty block
- Move a Javadoc description after an empty line up to its tag, instead of writing a `<p>` that moved on the next run
- Move a call with a lambda to the next line as a whole if its line is too long, instead of the lambda alone
- Fix a crash of `InnerClassReferencedViaSubclass` in files that use types which cannot be found
- Apply the quick fixes before lines are broken, so that a line they shorten is not left broken
- Keep `).key(key)` after a `)` that starts a line, a `try` or loop on the line of its `if`, and a line for each of a long chain of `? :`; formatting a chain after such a `)` twice no longer changes it
- Report arguments of `List.of`, `Set.of`, `Map.of`, `Map.entry`, `ofEntries` and `copyOf` that may be `null`, also among varargs, and name the argument that is always `null`

## 0.25.0

### Minor Changes

- `java.style` takes a branch, tag or commit of a repository that builds with Gradle or Maven, such as `"github:google/google-java-format#master"`
- `SimplifyStreamApiCallChains` also reports `List.of(a, b).stream()`, which is `Stream.of(a, b)`, and its fix keeps explicit type arguments
- Remove `--all`: to try a rule that is off, turn it on in `linter.rules`, and to apply the fixes of a rule, name it in `linter.quickFix`. Scripts that pass `--all` now fail with "Unknown option"
- Deprecation ends its message with the reason the @deprecated Javadoc tag gives, such as what to use instead: from the project's sources, a library's sources jar if jpm has it, and the JDK's src.zip
- Add the lint rule ObsoleteApiUsage: uses of classes, methods, constructors and fields that are marked @Obsolete, such as with JetBrains' @ApiStatus.Obsolete in Paper's API
- Format Kotlin (`*.kt`, `*.kts`, with ktfmt in Kotlin's own style) and Groovy (`*.groovy`, with Groovy-Eclipse) by default, with the sections `kotlin` and `groovy` for their settings. A `"files"` entry with `"steps": []` turns that off
- `jpm format` writes missing `@Contract` annotations: `MissingContract`'s fix is applied without `linter.quickFix`, but one that is there is never changed, only reported, with a fix to apply by hand. It names the complete annotation, such as `@Contract(value = "_ -> new", pure = true)`, also reports methods that are provably pure but have no other contract, and contracts that are wrong or say too little. `Contract` also reports `pure` methods that print, change a collection, or call a method of the same file that changes something. `Contract` also reports `-> fail` on methods that return after calling only what never throws, such as a constructor that sets fields. Methods that are `synchronized` or close resources no longer count as pure
- Add 39 inspections about threads, memory and speed, such as CheckThenActOnConcurrentMap, SafeLock, ClosedResourceReturned and QuadraticListAccess. AutoCloseableResource also reports what Files, Arena and Executors open and nothing closes, and StringConcatenationArgumentToLogCall messages built with String.format.
- 43 more of IntelliJ's inspections, such as `EndlessStream`, `NegativeIntConstantInLongContext`, `DefaultAnnotationParam`, `ExplicitArrayFilling` and `StringConcatenationInsideStringBufferAppend`
- Add the steps `prettier` and `eslint`, which run the Prettier and ESLint a project installed with npm, with their plugins and config; `eslint` also reports what it cannot fix
- The jpm style keeps the line breaks between arguments, parameters, operators and calls of a chain while the lines fit, and breaks no more than it needs otherwise: arguments and parameters share lines instead of getting one each, and a chain that fits is not broken. A `)` gets a line of its own whenever the first argument starts one, and `java.arrayIndentWidth` (default `indentWidth`) sets the indent of the elements of an array initializer
- `jpm format` removes redundant type arguments of calls (RedundantTypeArguments) and redundant casts (RedundantCast), and replaces explicit type arguments with the diamond (Convert2Diamond), by default. The rules no longer report what could change the code: type arguments without which a call's parameters would get other types or `new` would call another constructor, and casts that decide which overload a lambda is passed to

### Patch Changes

- RedundantSuppression no longer fails with a ConcurrentModificationException in some files
- `jpm format` on a JVM of its own ends that JVM when it is told to end, so format on save leaves none behind
- `RedundantCast` reports and removes casts of `null`: where it is assigned or returned, and where it is passed and no other overload fits, as in `has((String) null, player)` if the other `has` takes no player
- `Nullability` no longer reports what `Objects.requireNonNull` and other methods with a contract return when their argument is a call's result, as in `Objects.requireNonNull(services.load(Service.class))`
- The Linux binaries collect garbage on several threads: a check of 370 files takes 8.6 s instead of 12.3 s on 4 cores
- `LoggingPlaceholderCountMatchesArgumentCount` no longer counts a last argument such as `failure.cause()` when its type is not known, since it may be the exception
- `DataFlowIssue` no longer says that `Objects.requireNonNullElse(a, b)` always fails when nothing is known of its arguments: it only fails if both are null
- `Nullability` knows from the class files of libraries and the JDK which of their constants are never `null`, such as `Locale.US`. So it no longer reports `audience.getOrDefault(Identity.LOCALE, Locale.US)`, whose `@Contract` says `_, !null -> !null`
- Files with compile errors, such as those of a missing dependency, are checked faster: javac no longer looks at them again for fixes it cannot confirm
- Deprecation no longer reports methods that implement a deprecated abstract method: a class has to implement it, so the warning could only be suppressed
- `SizeReplaceableByIsEmpty` only reports collections, maps and strings: `hologram.size() == 0` on a class of your own may have no `isEmpty()`, or one that means something else
- Formatting a whole project is about three times as fast: the project is loaded from jpm's cache when project.lock is up to date, and the native binary collects garbage less often

## 0.24.0

### Minor Changes

- 14 more of IntelliJ's inspections. Ten find redundant code, nearly all with a fix: calls that change nothing on strings, streams and collections (`StringOperationCanBeSimplified`, `RedundantStreamOptionalCall`, `RedundantCollectionOperation`), arrays created for variable arguments, type arguments the compiler infers, boxing and unboxing it does itself, exceptions nothing throws (`RedundantThrows`), inner classes that can be static and fields that can be local variables. `BigDecimalEquals` and `WaitNotInLoop` find likely bugs. `ArrayEquality` and `SubtractionInCompareTo` are off by default, as in IntelliJ

## 0.23.0

### Minor Changes

- 25 more of IntelliJ's inspections that find bugs: arrays and string builders that are filled but never read (`MismatchedArrayReadWrite`, `MismatchedStringBuilderQueryUpdate`), keys written twice (`OverwrittenKey`), loops that never end, date and message patterns the JDK rejects, broken double-checked locking, links in Javadoc to what does not exist (`JavadocReference`) and others, listed in docs/inspections.md. They are on by default, as warnings

## 0.22.0

### Minor Changes

- Releases have native binaries for Linux, macOS and Windows, so that installing and updating jpm-format downloads one instead of building it for minutes
- Javadoc gets one form: descriptions of @param and of @throws tags line up, tags are sorted with no blank lines between them, @exception becomes @throws, empty lines between paragraphs become <p>, and links have a space after each comma
- Add `SimplifyStreamApiCallChains`, `SimplifyOptionalCallChains` and `Java8ListReplaceAll`
- Format Dockerfiles by default with dockerfmt, and add the steps `biome`, `ruff`, `gofumpt`, `clangFormat` and `sqruff` for `"files"`, all native binaries
- The rules EmptyBodies, KeepBlankLines and LineCommentSpacing are back: empty bodies take two lines, blank lines at the start and the end of a block stay, and //comments keep their spacing
- Report parameters that always get the same value (`SameParameterValue`), results no call uses (`UnusedReturnValue`) and methods that do nothing (`EmptyMethod`), judged over the whole project
- Parameters, record components and arguments that do not fit get a line each, with the closing parenthesis on its own line. The values of a format string and the interfaces of a record share a line up to 75% of the line width, and new int[]{1, 2} has no space before its brace
- Follow more with `DataFlowIssue` and `ConstantValue`: what strings are after `equals`, `isEmpty` and `switch`, how two numbers compare after `i++`, the fields that a called method leaves alone, `while` loops that go one too far, and the lengths of the arrays in an array after loops and calls
- Suggest what newer Java versions have with nine more of IntelliJ's inspections, among them `TryFinallyCanBeTryWithResources`, `Java8MapApi`, `ReadWriteStringCanBeUsed` and `DeconstructionCanBeUsed`, and be quiet about it in modules compiled for an older Java

## 0.21.1

### Patch Changes

- The language server follows changes of `jpm-format.jsonc`, the files it extends and `.editorconfig` right away: before they are saved, and when something other than the editor changes them

## 0.21.0

### Minor Changes

- `jpm lsp`, jpm's own language server, runs jpm-format's: editors need only that one. Installing jpm-format needs jpm 0.35 or newer now

## 0.20.0

### Minor Changes

- `java.licenseHeader` is only the text: jpm-format makes it a comment, on one line if it fits and otherwise wrapped between `/*` and `*/`, and keeps the year of headers in another form. A header that is written as a comment is now an error: remove its `/*`, `*/` or `//`
- UnusedDeclaration is on by default, as a warning, and it and WeakerAccess leave alone what a module exports or opens
- jpm lint reports formatting differences and lint findings, as jpm format --check does
- On by default, as warnings: `MissingSinceTag` for what a module exports, `MissingContract` for the same where JetBrains' annotations are on the class or module path, and `MissingSerialAnnotation` for Java 14 and newer; with `--all`, the first two look at code that is not exported, too

### Patch Changes

- Rules that need types see every module of the JDK in the tests of a project with a module-info.java, as jpm compiles them; before, one such use silenced the project-wide rules everywhere

## 0.19.0

### Minor Changes

- --lines, --changed and --since format and check only what touches some lines: those given, those changed since the last commit, or those changed since the branch left another
- New inspections of IntelliJ's: MagicConstant, for numbers written out where one of some constants is asked for, PatternNotApplicable and PatternOverriddenByNonAnnotatedMethod, for JetBrains' @Pattern on something that is no String or missing on an overriding method. NullableProblems also reports a List<@Nullable T> where a List<T> without null is asked for
- DataFlowIssue reports indexes of arrays, lists and strings that are certainly out of bounds, such as a[a.length], list.get(list.size()) and a[i] in a loop that runs while i <= a.length
- ConstantValue, DataFlowIssue, Nullability and inferred contracts follow variables through loops and try blocks, simple arithmetic on integers (n + 1, n % 4, i++, the length of arrays, strings and collections) and how two integers compare, and know that equals is false for null. Nullability no longer reports what is only null on a path that may not exist, in methods with very many paths
- RedundantSuppression also judges "rawtypes": it is redundant where javac reports no raw type and none is written, as IntelliJ, which reads the same key, also reports those in casts
- The fixes of MissingOverrideAnnotation, FullyQualifiedNameCanBeImported and RedundantSuppression are applied without being named in linter.quickFix
- The project's .editorconfig files set indents and line widths where jpm-format.jsonc does not, and shell scripts (*.sh, *.bash) are formatted with shfmt by default
- New inspections: ReplaceAllNonRegex, Java8ListSort, SuspiciousToArrayCall, StringBufferReplaceableByString and RedundantCast; java.style can be open-java-format
- New inspection of IntelliJ's: MismatchedCollectionQueryUpdate, for collections and maps that are filled but never read, or read but never filled
- The language server runs the project-wide rules WeakerAccess and UnusedDeclaration in the background, with the unsaved changes of all open files, and what they learn about each file is cached: later runs only attribute the files that changed and those that use a changed declaration
- A `buf` step for `"files"` formats Protobuf files with buf 1.76.0, which jpm-format downloads and checks as it does oxfmt
- More nullability and contract checks. Nullability is a warning by default now, and also reports @NonNull where @NullMarked already says so, @Nullable on final fields that are never null, and JDK methods that may return null. New inspections OptionalGetWithoutIsPresent and NotNullFieldNotInitialized, and the rule MissingContract (off by default), which writes inferred contracts as @Contract. DataFlowIssue reports calls that always throw for a number, by the method's body or the JDK's documentation, changes to unmodifiable collections, elements of empty ones, empty Optionals and closed readers. ConstantValue reports comparisons of integers and boolean variables, UnsatisfiedRange follows values and knows @Positive and the like, Contract reports methods that break the contract they override, or their own pure or mutates, and ResultOfMethodCallIgnored reports ignored results of equals, hashCode, toString and compareTo
- The new default java.style, "jpm", chooses every line break itself so that code reads well and always looks the same: one call per line in long chains, lambdas on the line of their call, arguments together or one per line, long strings and comments split, modifiers in the usual order. It replaces the "intellij" style, which is gone, with its rules EmptyBodies, KeepBlankLines and LineCommentSpacing
- New step `shell`: shfmt 3.15.0 for shell scripts, which jpm-format downloads and checks as it does oxfmt, where `"files": [{ "include": ["**/*.sh"], "steps": ["shell"] }]` asks for it; the `shell` section has its settings
- Seven more of IntelliJ's inspections: EqualsBetweenInconvertibleTypes, SuspiciousMethodCalls, ArrayObjectsEquals, NewStringBufferWithCharArgument, NullArgumentToVariableArgMethod, ReflectionForUnavailableAnnotation and ThreadWithDefaultRunMethod

### Patch Changes

- IndexOfReplaceableByContains no longer reports indexOf of a character held in an int, and a named file that jpm-format has no formatter for is left alone instead of being an error
- Convert2Diamond no longer asks javac about new expressions whose diamond cannot infer the same type, such as var names = new ArrayList<String>()
- Markdown, YAML, TOML and other files oxfmt formats go through one run of oxfmt together, which halves the time on projects with many of them
- FieldMayBeFinal no longer reports private fields of a nested class that code around it assigns
- WeakerAccess no longer reports a field whose access other fields of the same declaration need, as in public int a, b, and UnusedDeclaration offers no fix that would delete all of them
- A change to a file checks far fewer other files again: a name only counts for types of the file's own package and of those it imports or qualifies
- `jpm format` removes unnecessary semicolons (UnnecessarySemicolon) without linter.quickFix, and the rule no longer reports semicolons in the arguments of enum constants and annotations
- Results kept between runs no longer go out of date when another source file changes: a file is checked again when a declaration or method body its findings depend on does
- Checking with types is about twice as fast, and the language server answers an edit in about a sixth of the time: javac attributes only the files being checked, not every file they use. An error in another file no longer hides findings that javac confirms, such as FullyQualifiedNameCanBeImported
- Checking with types is faster, by about a third on a large project: contracts are worked out once per method, and names that cannot be shortened are not tried
- Faster and with less memory: the native binary starts in 10 ms instead of 120 ms, as it no longer reads all of itself on every start, formatting takes about a third less CPU, and files checked together share one parser
- The cache and the language server notice when class files in a classpath folder, such as another module's classes, or jars change
- Files with a loop over an unnamed variable, as in for (String _ : list), no longer make the check run forever
- Fewer leftovers of IntelliJ's layout: a comment after an annotation stays on its line, wrapped parameters next to a comment are one continuation indent in, statements after a block in a case line up with the others, and a comment in an array is indented like its elements

## 0.18.0

### Minor Changes

- New lint rule TodoComment, a warning by default: reports TODO and FIXME comments; NonJavadocComment now ignores them, and a `jpm-ignore` or `//noinspection` comment also covers the comments between it and the code it suppresses
- New lint rule MissingSinceTag (off by default): reports Javadoc without an @since tag
- Nullability and method contracts: the rule Nullability (off by default) reports values that may be null where they must not be; the inspections Contract, NullableProblems, UnsatisfiedRange and PatternValidation report breaches of @Contract, nullability annotations, @Range and @Pattern; DataFlowIssue, ConstantValue and ResultOfMethodCallIgnored follow branches and calls, with contracts read from annotations or inferred from method bodies
- Add the lint rule Deprecation: uses and overrides of deprecated classes, methods, constructors and fields (a warning by default).

## 0.17.4

### Patch Changes

- Type-aware rules attribute each module with the `"javacArgs"` jpm reports for it (jpm 0.32.0 or newer) that change what resolves (`--add-exports`, `--add-reads`, `--add-modules`, `--limit-modules`, `--enable-preview`), so code that needs them is no longer skipped
- A named module (module-info.java) is attributed with jpm's split of its classpath into module path and class path, as jpm compiles it, instead of every jar on the module path: two jars that are not modules and share a package no longer stop the type-aware rules

## 0.17.3

### Patch Changes

- `WeakerAccess` and `UnusedDeclaration` run in modular projects whose tests have no `module-info.java`: the tests are now attributed as part of the main module (`--patch-module`), as jpm compiles them, instead of failing to see the main sources and skipping both rules with "javac reported errors in the project's sources"
- `UnusedDeclaration` and `WeakerAccess` leave alone the methods and fields JUnit finds by name: the factories of `@MethodSource` and `@FieldSource` (with or without a value, and as `Type#name`), the conditions of `@EnabledIf` and `@DisabledIf`, and JUnit 3's `test...` methods of a `TestCase`

## 0.17.2

### Patch Changes

- The language server keeps up with typing: it checks a file once you pause instead of on every keystroke, skips requests the editor cancelled, and formats the whole file for "Format and apply safe fixes" only when that action is picked (or once per change, in editors that cannot resolve code actions) instead of on every code-action request, which took over a second in large files and made IntelliJ wait up to 10 seconds

## 0.17.1

### Patch Changes

- Files other than Java (YAML, TOML, Markdown, properties, XML, ...) get one finding per block of lines formatting would change, each with its own fix, instead of one finding over everything from the first changed line to the last, so the language server shows each of them

## 0.17.0

### Minor Changes

- New lint rules: the IntelliJ migrations (PatternVariableCanBeUsed, EnhancedSwitchMigration, ForCanBeForeach, Convert2Diamond, Convert2Lambda, Convert2MethodRef, TextBlockMigration), ResultOfMethodCallIgnored, DataFlowIssue and ConstantValue for certain null checks, UnusedParameter, UnusedAssignment, ClassCanBeRecord, AutoCloseableResource, MissingSerialAnnotation, MathClampMigration, NullnessAnnotations, DuplicateKey and JsonComment, and the project-wide WeakerAccess and UnusedDeclaration (off by default). WrongPackageStatement is an error. LocalCanBeFinal covers variables assigned once, RedundantSuppression more javac keys, unused suppressions of jpm-format's own rules are reported, OnDemandImport fixes static imports, and FullyQualifiedNameCanBeImported imports one of two types with the same name. jpm-ignore comments work in JSON, YAML, TOML and .properties files.
- The language server handles every file jpm-format formats, not only Java: diagnostics, formatting and quick fixes for Properties, JSON, XML, Markdown, YAML, TOML and files with steps. A file that is not formatted is reported on the lines that change instead of the whole file.

## 0.16.0

### Major Changes

- YAML and TOML are formatted by oxfmt instead of jpm-format's own formatters, which only touched files simple enough to be sure of: output changes (double quotes, [a, b], short flow collections joined, long TOML arrays one value per line with a trailing comma, a final newline), and oxfmt reports YAML a lenient parser accepts but the spec does not, such as a closing ] no further in than its key, as a syntax error. The yaml and toml sections take indentWidth, lineWidth and useTabs (oxfmt's tabWidth, printWidth, useTabs); maxBlankLines is gone. XML, JSON and .properties keep jpm-format's own formatters
- Markdown is formatted by oxfmt instead of Spotless's flexmark (breaking: Markdown output changes, and the `flexmark` step and its options are gone). jpm-format downloads oxfmt's standalone binary (0.82.0) for Linux, macOS and Windows (x64 and arm64) from its GitHub release, checks it against a pinned SHA-256 and keeps it in `~/.cache/jpm-format/tools/` (`JPM_FORMAT_TOOLS`); no Node, npm or JVM is needed. Code blocks and YAML front matter stay as written. When the binary cannot be had, Markdown is left as it is with one warning, and `jpm format check` reports no difference for it. The `oxfmt` step also formats JavaScript, TypeScript, CSS, HTML and GraphQL when a `"files"` entry names it.

### Minor Changes

- jpm-format runs on Java 25: jpm builds its native binary with a GraalVM 25, whose javac reads the class files of projects on Java 25 and older. Built on 21, it could not read a Java 25 project's classes, found no types and missed findings, such as a missing @Override, that a JVM run reports. For a project on a newer Java still, the binary runs the command on a JVM of that Java. When javac cannot read a class file on the classpath, jpm-format now warns once that type-aware rules may miss findings instead of saying nothing
- New lint rules EqualsAndHashcode and DeprecatedWithoutJavadoc; jpm format rules lines up its columns and colors categories, levels and rules that are off

### Patch Changes

- Type-aware checks are faster: UnnecessaryFullyQualifiedName and FullyQualifiedNameCanBeImported share javac's check of a file instead of each starting its own (jpm format check on jpm's sources: 34 s to 25 s).
- XML is formatted in linear time: minified XML on one line was quadratic (a column was found by searching back to the last line break for every element); the output is the same
- Native binary: UnusedImport and UnnecessaryModifier report the same findings as on the JVM (one per unused import or redundant modifier) instead of a generic "Code should be removed by the formatter".
- jpm format check diffs a formatter's output faster: the line diff compares line numbers instead of cutting two strings out of the file per cell of its table.
- java.style "eclipse": files are no longer formatted wrongly or reported as crashed at random when several threads run. Eclipse's formatter is not thread-safe, so jpm-format now gives it one file at a time. A crash's message names the formatter's own error instead of InvocationTargetException.
- JSON is formatted in linear time: a minified file on one line took seconds (10 s for 465 KB) because the column of every token was found by searching back to the last line break; now 0.2 s, with the same output
- Modules with a module-info.java: the rules that check whether a fully qualified name can be shortened now see all of the module's source folders, such as generated sources. Before, every check failed when a file used a generated class, and the rules reported nothing.
- Type-aware checks of small projects use every thread: files are attributed in chunks of 32 to 512, so that every thread gets one (jpm format check on jpm's sources: 25 s to 13 s).
- MemberBlankLines finds a member's Javadoc in linear time: it scanned the whole file's comments once per member, so a class with 20,000 members took over 10 minutes; formatting Java takes about a quarter less CPU.
- One bad file no longer stops the whole run with exit code 2: a file that is not UTF-8 is a syntax/ParseError finding, and a step in "files" that fails on a file, such as ktlint reporting violations it cannot fix, gives style/SpotlessSteps findings at the lines it names.

## 0.15.0

### Minor Changes

- New lint rule RedundantSuppression (needs types): a @SuppressWarnings("unchecked") where javac reports no unchecked warning, with a fix that removes it
- New lint rule OnDemandImport (off by default): a wildcard import, with a fix that replaces it with the single-type imports the file needs; it cannot be on together with imports.wildcardThreshold
- New lint rule UnnecessaryFullyQualifiedName (needs types): a package-qualified type name where the simple name means the same type; jpm format shortens it by default
- New lint rule LocalCanBeFinal (off by default): a local variable or parameter that is never assigned again can be final, with a fix that adds it (offered, applied with linter.quickFix)
- --all: with --check, runs every lint rule, also those that are off; without it, applies the fixes of every rule that is on
- New lint rule FullyQualifiedNameCanBeImported (needs types): a package-qualified type name that an import would shorten without changing any other name, with a fix that adds the import (offered)
- New lint rule TrailingComma: a trailing comma in a JSON file is a warning in .jsonc and an error in .json, and jpm format removes it by default

### Patch Changes

- JSON: a trailing comma before ] no longer gets a space after it

## 0.14.0

### Minor Changes

- New lint rule SequencedCollectionMethodCanBeUsed, a warning by default and type-aware: reports `get`, `remove` and `add` by index at either end of a list (`list.get(0)`, `list.remove(list.size() - 1)`, `list.add(0, x)` …), with fixes to Java 21's `getFirst()`, `getLast()`, `removeFirst()`, `removeLast()`, `addFirst(x)` and `addLast(x)`
- `linter.quickFix` names lint rules whose fixes `jpm format` applies, such as `{ "style": ["MissingOverrideAnnotation"] }`; the file is formatted and linted again after the fixes
- New lint rule SameReturnValue, a warning by default: reports a method whose two or more `return` statements all return the same literal
- New lint rule BareJavadocUrl, a warning by default: reports http and https URLs in Javadoc that are not wrapped in `<a href>`; its fix wraps them (offered, not applied)

### Patch Changes

- JSON: a line break between a key and its object or array value moves to before the key, so `"style":` followed by `{ … }` on the next line no longer leaves the key dangling
- JSON: an object that opens and closes on the lines of its first and last values but has a line break between two entries gets every entry, and its braces, on lines of their own

## 0.13.0

### Minor Changes

- A JSON Schema of jpm-format.jsonc, jpm-format.schema.json, comes with every release (https://github.com/java-package-manager/jpm-format/releases/latest/download/jpm-format.schema.json): with "$schema" pointing to it, editors complete and check the settings, among them every built-in rule in its category and its levels
- Declares `jpm-format.schema.json` as the schema of `jpm-format.jsonc` (jpm ADR 0026), so editors that ask jpm 0.26.0 or newer use it without a `"$schema"` line. Needs jpm 0.26.0.

## 0.12.0

### Minor Changes

- jpm 0.25.0 and newer build jpm-format natively when they install or update it (`"native": true`), so `jpm format`, `jpm format check`, `--stdin` and `jpm check` start a native binary instead of a JVM; `JPM_NATIVE_EXTENSIONS=0` turns it off. Custom rules, another `java.style`, `jpm format test` and Spotless's steps still run on a JVM, with the classpath and `java` jpm passes the binary (`JPM_EXTENSION_CLASSPATH`, `JPM_EXTENSION_JAVA`). Installing jpm-format now needs jpm 0.25.0.

### Patch Changes

- `complexity/UnnecessarySemicolon` no longer flags the semicolons of imports in a `module-info.java`.

## 0.11.0

### Minor Changes

- Declare the commands in jpm's new extension manifest (ADR 0023): the id java-package-manager/jpm-format, a `run` for every command, their options and arguments, and the new `jpm format check` (the same as `jpm format --check`). Needs jpm 0.23.0 or newer.

## 0.10.0

### Minor Changes

- warnings no longer fail `jpm format --check`; only errors do

## 0.9.1

### Patch Changes

- IntelliJ style: an `else` after a statement without braces goes on its own line (`if (a) b(); else c();` becomes two lines), and so does the body of a `for` without braces that spans several lines (`for (...) for (...) { ... }`), as IntelliJ writes them
- IntelliJ style: a label that is the body of an `if`, `else` or loop stays on its line (`if (a) label:foo();`), an empty `switch` and an empty labeled block are written on two lines, and an `else` after a statement without braces of its own goes on its own line also when that statement ends with `}`

## 0.9.0

### Minor Changes

- `jpm build --native` builds a working native binary: javac runs inside it and reads the platform classes from a JDK 21 on disk (`JPM_JAVA_HOME`, `JAVA_HOME` or `jpm java home 21`). Custom rules, another `java.style` and `jpm format test` run on a JVM from the bundle jar next to the binary (or `JPM_FORMAT_CLASSPATH`), and Spotless's steps (Markdown, Gherkin, `"files"`) in one JVM the binary starts only when a file needs them. Its output is the same as on the JVM.

### Patch Changes

- JSON: always a space inside braces on one line (`{"a": 1}` becomes `{ "a": 1 }`) and never inside brackets (`[ "a" ]` becomes `["a"]`), as IntelliJ writes them; both used to stay as written. An object or array whose first value is on a later line than its opening bracket now gets its closing bracket on a line of its own, and one whose closing bracket is on a line of its own gets its first value on one

## 0.8.1

### Patch Changes

- jpm-format's own `project.jsonc` holds no extension settings, so jpm versions that refuse settings in `"extensions"` can build it.

## 0.8.0

### Minor Changes

- The format config is read only from `jpm-format.jsonc` (at the project root, and in folders below it for the files there); `"extensions": { "format": … }` in `project.jsonc` is no longer read, and `extends` targets are plain configs. Move an existing `extensions.format` section into `jpm-format.jsonc`.

### Patch Changes

- The results cache in `.cache/format/` is also keyed by jpm-format's own code, so a build of jpm-format with the same version as another (a local build, a branch) no longer reuses its results. jpm-format's own `project.jsonc` is formatted by the new JSON line-width rule.
- JSON and JSONC: in the default `"keep"` style, an object or array that makes a line end past `lineWidth` (120) gets every value on a line of its own and its closing bracket too, the outermost first, as IntelliJ's "chop down if long" does; lines within the width keep their breaks.

## 0.7.3

### Patch Changes

- Formatting fixes found on a real project: imports put `javax.*` before `java.*`, as IntelliJ's default import layout does (a group's imports follow the order of its patterns); a switch rule's `{` stays after its `->`, and a record pattern past `java.lineWidth` wraps after its `(` with its `)` on a line of its own, its components wrapping if still too long; empty `case` blocks and empty record bodies after a multi-line header are split into `{` and `}`, and an empty enum keeps `{}`, as IntelliJ does.

## 0.7.2

### Patch Changes

- The IntelliJ style moves a `//` comment after a method's or constructor's annotations to a line of its own where IntelliJ does: always after the last annotation when the modifiers are only annotations (one indent further in without a Javadoc comment), and after any other annotation of a method when the line would end past `java.lineWidth`. On Paper, the lines that differ from IntelliJ go from 238 to 106.
- Type-aware rules attribute the files of a module together, in up to 512 files per javac task, instead of each file on its own; javac stops after attribution, so a crash in its flow analysis no longer drops a file's types. On a project of 1,664 files, `jpm format --check` takes 7.6 s instead of 292 s, and 1.6 GB of heap instead of 8 GB. LoggingPlaceholderCountMatchesArgumentCount counts a multi-catch parameter as an exception, and IntegerMultiplicationImplicitCastToLong no longer reports the distance of a shift.
- The IntelliJ style lays out blocks in a `case` group as IntelliJ does: a block that is the group's first statement joins the label's line (`case 1: {`), its contents one indent in from the label, and a block on a line of its own and the statements from a block on are at the label's indent. The parity corpus goes from 1,180 to 619 differing lines.
- The IntelliJ style wraps record components that would end past `java.lineWidth`, as IntelliJ's "wrap if long" does: before the first component whose line ends past the width, lined up with the first component. On Paper, the lines that differ from IntelliJ go from 301 to 238.

## 0.7.1

### Patch Changes

- UnusedImport keeps imports used only in the parameter types of a Javadoc reference ({@link #m(Map)}) or in Markdown doc comments (/// [File])
- IntelliJ style: inside a call whose chain continues on the next line, nested calls, lambda bodies and the closing parenthesis are one continuation indent further in, as IntelliJ has them

## 0.7.0

### Minor Changes

- New `flexmark` (Markdown) and `gherkinUtils` (Cucumber `.feature`, option `indent`) steps for `"files"`
- `flexmark` takes `emulationProfile`, `extensions`, `pegdownExtensions` and `formatterOptions`; a failing step reports the cause instead of `InvocationTargetException`
- Files that `.gitignore` ignores (read by git's rules, from the repository's root down, and `.git/info/exclude`) are not formatted or checked, so the `build/` folders of the modules of a multi-module build are skipped
- New `greclipse` step for `"files"`: Groovy and Gradle files with Groovy-Eclipse, `config` for Eclipse preferences
- New `sortPom` step for `"files"`: sorts `pom.xml` with SortPom, with SortPom's options by their names in Spotless
- Markdown (`flexmark`) and Cucumber `.feature` files (`gherkinUtils`) are formatted by default; Flexmark keeps YAML front matter and the indentation of code blocks, ends a file with one line break, and runs until its output no longer changes

### Patch Changes

- IntelliJ style: empty lambda and anonymous class bodies go on two lines, as other empty bodies
- Javadoc block tags are put in IntelliJ's order (`@param`, `@return`, `@throws`, other tags, `@see`, `@since`, `@deprecated`), and `@exception` becomes `@throws`
- IntelliJ style: the `?` and `:` lines of a nested conditional expression are no longer aligned with its condition; they are one continuation in, as in IntelliJ
- IntelliJ style: a space after an annotation before type parameters and varargs is kept; Javadoc lists in block tags and a wrapped `{@link}` parameter list are laid out as in IntelliJ, and an empty block tag takes the next line up
- Javadoc: blank lines between the description and the first block tag become one, as in IntelliJ
- IntelliJ style: a known type-use `@Nullable` stays before the type, `module` after an annotation is not indented, `if (b) ((T) x).m()` keeps its space, `String @Nullable []` keeps its space, whitespace-only text block lines keep their whitespace, and lambda bodies in wrapped chains and anonymous class bodies are indented as in IntelliJ
- Javadoc lines lose their indentation as in IntelliJ: not inside `<pre>`, and inside lists and tables they keep it less the smallest one
- IntelliJ style: the blank lines between imports follow the import layout (`ImportBlankLines`), a first method's Javadoc after a comment gets a blank line before it, and blank lines at the end of a file are kept up to `maxBlankLines`
- IntelliJ style: the spaces after a block comment on a line stay as written, unless an operator IntelliJ always spaces follows
- IntelliJ style: no blank line is added between members when one is already between them, among the comments before the next one (not when that one has a Javadoc)
- IntelliJ style: `non-sealed` no longer becomes `non - sealed`, which did not parse and left the file unformatted
- A line starting with `@` inside a Javadoc `<pre>` (such as `@Override` in an example) is no longer taken for a block tag
- IntelliJ style: parameters line up after a comment on the line of their `(`, as in IntelliJ
- Javadoc: only that of declarations IntelliJ formats is formatted (not that of local or anonymous classes' members, initializers or local variables), an indented `@` line is a block tag, `<pre class="...">` counts as `<pre>`, and a line without a space after its `*` gets one
- IntelliJ style: when a call's arguments wrap, the arguments on the line of its `(` are indented as IntelliJ does: their continuation lines and text blocks one continuation further when a later argument starts a line, the calls and lambda bodies they open also when the `)` is on a line of its own
- A line break between the modifiers, keyword or type and name of a class, method or variable is joined (`record` and its name on two lines), and the lines of such a header are no longer continuation lines

## 0.6.0

### Minor Changes

- YAML files are formatted out of the box, as IntelliJ indents them (2 per level, sequences under a key one level in, one space after key: and -); flow collections stay as written, and a file whose structure is not plain enough to be sure of is left alone.
- "formatter" is gone from the config: Java's settings (style, lineWidth, licenseHeader …) go in "java", and those for every file type in "default". A config with "formatter" says so.
- The IntelliJ style now runs on jpm-format's own layout engine instead of the Palantir fork. It is closer to IntelliJ: it moves an if, loop or switch-rule body that would end past lineWidth to the next line, lines up multi-line case labels, indents continuation lines from the nearest enclosing part that starts a line, and moves text blocks to the continuation indent. Expect some reformatting on the first run. Range formatting in the language server formats only the lines it touches.
- TOML files (Gradle's libs.versions.toml) are formatted out of the box, as IntelliJ does: key = value, { a = 1 } inline tables, multi-line arrays indented.
- Other file types out of the box: .properties, JSON/JSONC and XML files are formatted by default, by jpm-format's own formatters in IntelliJ's default style (blank lines in .properties and line breaks in JSON kept; XML text never changed). A "files" entry with "steps": [] turns them off.
- Settings per file type are written "default": { ... } for every type without its own, and "java": { ... }, "json": { ... } (and xml, yaml, toml, properties) for one type; each type keeps its own defaults (JSON and YAML 2, the others 4) unless one of them sets it.
- JSON has styles (keep, compact, pretty); .properties can wrap long values and enforce an encoding (ISO-8859-1 with Unicode escapes, or UTF-8).
- The Palantir Java Format fork is gone (ADR 0006): "palantir" now runs Palantir Java Format 2.103.0 from its own jar, so formatter.lineWidth and the indentation settings no longer apply to it, and jpm-format no longer depends on Guava, Functional Java and Jackson.

### Patch Changes

- The IntelliJ style's own layout engine (ADR 0006), built next to the Palantir fork and measured against IntelliJ: 905 lines differ on the parity corpus, against 980 with the fork.
- Javadoc with <pre> after its tags is formatted like any other (aligned @param descriptions, a blank line before the tags), as IntelliJ does; it was left as it was.
- The default IntelliJ style starts on any JDK, without a second JVM: only Palantir Java Format and google-java-format need javac's internals exported and JDK 21, so only a formatter.style other than "intellij" asks for them.

## 0.5.0

### Minor Changes

- `"files"` runs Spotless's steps on files other than Java, such as ktfmt or ktlint for Kotlin, scalafmt, JSON, YAML, SQL and the generic text steps, with jpm providing the jars; `jpm format --check` reports a file the steps would change
- `formatter.style: "eclipse[@<version>]"` formats with Eclipse's JDT formatter through Spotless's Eclipse step, with the profile in `formatter.eclipseConfig`
- `formatter.style` takes `palantir@<version>` and `google-java-format[@<version>]`: jpm (0.15.0 or newer) downloads that formatter release, and jpm-format runs it in a class loader of its own
- The language server shows jpm's warnings and errors in project.jsonc, from `jpm check` over jpm's protocol, when the file is opened and saved
- `formatter.style` takes a formatter that is not on a Maven repository: the URL of a jar (with `#sha256=` to pin it), or a Git repository that jpm builds (`github:author/formatter[@<version>|#<branch>]`), holding Palantir's or google-java-format's `Formatter` or a jpm-format rule set with formatters

### Patch Changes

- jpm-format runs from its bundle jar on JDK 24 and newer: the relaunched JVM starts the bundle again instead of looking for Main on the bundle's launcher classpath
- JavadocLayout removes blank lines between block tags, as IntelliJ does ("Blank lines: after parameter descriptions" and "after return tag" are off by default)
- `--check` reports a formatter that fails (RuleCrash) instead of passing the file
- JavadocLayout writes one space after `@return`, as IntelliJ does

## 0.4.0

### Minor Changes

- New lint rule NonJavadocComment, off by default: reports `//` and `/* */` comments and leaves Javadoc, suppression comments and comment markers in literals alone; its fix removes the comment (offered, not applied)

### Patch Changes

- IOStreamConstructor leaves a stream of a FileDescriptor (`new FileOutputStream(FileDescriptor.out)`) alone: `Files` cannot open one

## 0.3.1

### Patch Changes

- The second JVM that jpm-format starts no longer prints class data sharing warnings and errors (from JDK 25, an error on every run)
