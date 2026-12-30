# 0005. Decisions in individual rules

Status: accepted

## Decision

- `UnusedPrivateMember`: a record's components appear as private fields; they are its API, not unused
  state.
- `UnnecessaryModifier`: local classes are not members.
- `Deprecation`: what it reports is a subset of javac's `deprecation` and `removal` warnings, so `RedundantSuppression`,
  which asks javac, never calls a suppression it needs redundant. It reads the two keys itself: as aliases they would
  each suppress both kinds, and turn `RedundantSuppression` off for them. Like javac, it reports overriding a deprecated
  method. Unlike javac, it does not if that method is abstract: a class has to implement it, so all its author could do
  is suppress the warning. It also reports nothing in deprecated code, elements marked for removal included.
- `ObsoleteApiUsage`: an annotation counts by its simple name, so that no library is preferred. Overriding an obsolete method is
  not reported, unlike a deprecated one that has a body: an interface may leave no choice, and the author of the override does not call it.
- `LicenseHeader`: in a file without a package, the other leading comments (such as a class's Javadoc)
  are kept.
- `TodoComment`: the marker is matched as IntelliJ's default TODO patterns match it (`\btodo\b.*` and `\bfixme\b.*`,
  in any case), so both show the same comments, except that `$` counts as part of a word and that code, references and
  parameter names in Javadoc do not count. `NonJavadocComment` ignores the same comments even when `TodoComment` is off:
  its fix would delete a note about unfinished work.
- `MissingSinceTag`: a member is reported although its class has `@since`: the tag says when the member was added,
  which may be later. As in the other Javadoc rules, access does not matter. The Javadoc before `package` counts
  only in `package-info.java`; elsewhere it is usually a license header.
- Method contracts (`Contract`, `DataFlowIssue`, `ConstantValue`, `ResultOfMethodCallIgnored`, `Nullability`): a
  method's own `@Contract`, or that of a method it overrides, wins; then a table for the JDK; then what its body shows.
  Only methods that cannot be overridden are inferred: an override may do anything.
- The numbers for which a method throws (`if (i <= 0) throw …`) are no clauses, as `@Contract` cannot say them. They come
  from the body alone: an annotation such as `@Positive` is no proof that anything checks it. Methods that end the program
  or run forever for some numbers, such as `if (code != 0) System.exit(code)`, do not count: that is what they are called for.
- Contracts are inferred callees first, each method once. Methods that call each other in a circle count as unknown to each
  other, so that the answers do not depend on which is asked for first. Inference follows fewer paths than the rules do, as
  it runs for every method that is called; on jpm's code the limits changed no finding.
- What the JDK's methods throw for and may return is a table (`Library`, `Trait`), as their bodies are not looked into. It has
  what their documentation promises. `Map.get`, `peek` and `poll` may return null too, but most code that does not check them
  is right for reasons the analysis cannot see (a stack that is never empty there), so they are opt-in.
- That a collection is empty is forgotten as soon as anything runs that may change any collection; that it is unmodifiable, or
  that a reader is closed, stays true.
- `DataFlowIssue` reports an index that is out of bounds on every path to it, or in the last round of a loop. The latter is
  certain only in this sense: whenever the loop gets that far, it fails. So it is reported for a `for` loop that counts up in
  steps of one to a constant, a length or a variable that the loop does not change, if no path leads through the round with the
  greatest number, and the body has no `return`, `throw`, `break` out of it or call that is known to fail. That another call
  may throw before cannot be seen and does not count. A `while` loop is not looked at.
- The length of an array or a string never changes, so what is known of it lasts as long as the value; that of a list or a
  `StringBuilder` is forgotten as soon as anything runs that may change any list, as with empty collections. In a loop up to
  the size of a list, only calls that cannot change it are allowed: those that only read, `print`, and adding to another
  collection that the method made itself. `new ArrayList<>(n)` is empty: `n` is no size.
- Lengths make no condition constant: `ConstantValue` reports `a.length < 0`, but not `a.length > 1` after `int[] a = {1}`, nor
  `i < a.length` where it was checked before. These are settings or harmless, and the paths they rule out are followed all the same.
- `ConstantValue` does not report comparisons of two constants or constant booleans (`if (DEBUG)`): these are settings.
- `NotNullFieldNotInitialized` reports only fields that nothing a constructor runs can have assigned, not those assigned on
  some of its paths.
- `ResultOfMethodCallIgnored` takes `equals`, `hashCode`, `toString` and `compareTo` for methods that only read, whatever
  their body does. The data flow does not: a `hashCode` that caches its result does change a field.
- `ConstantValue` and `DataFlowIssue` report what holds on every path. They do not take a nullness annotation for a
  fact: checking a `@NotNull` parameter for null is a guard, not a mistake. Passing or returning a certain `null` where
  an annotation forbids it is reported.
- `Nullability` reports what may be null on some path, so it is a warning: beyond null checks, comparisons of integers
  and conditions that are written the same, it cannot see that two conditions exclude each other. Where nothing is known of a value, it says nothing: an unannotated argument does not make the
  result of `getOrDefault(key, value)` nullable, nor does a comparison with a variable that may be null. If a type
  inherits a method as both `@Nullable` and `@NotNull`, which of them javac picks is chance, so neither counts.
- IntelliJ's `NotNullParameterReceivesNull` has no rule of its own: it marks the parameter that some call passes `null` to, in
  the editor only. `DataFlowIssue` reports the call, as IntelliJ does outside the editor.
- `MagicConstant` compares by value: javac folds constants, so a variable of the project's own with the value of an allowed
  constant is fine, and so is a number that a compiled `@MagicConstant` lists. What the JDK's parameters take is a table; methods
  that return such constants are not in it.
- A `List<@Nullable T>` that goes where a `List<T>` is asked for is reported by `NullableProblems`, as in IntelliJ, and only if
  something says that the `T` there is not null: an annotation, or `@NullMarked` and the like. Type variables may stand for a
  nullable type, so they do not count.
- Loops are followed round by round until a round starts with nothing new. A counter that grew is then taken to grow to the next
  constant that the loop compares something with, or without end, and after six rounds everything the loop assigns counts as unknown.
- `Nullability` does not report a variable that is `null` after a loop only if the loop never ran (`String last = null; for (…)
  last = s; last.trim()`): most code rules that out before, where the analysis cannot see it. If some round may leave it
  `null`, as when it looks for something, it is reported. Nor does it report what is only `null` on a path once a method has so many
  paths that they were joined: it is no longer known then which values go together.
- A `catch` starts with what the variables were before the `try` and after each assignment in it, as any code may throw.
- `equals` returns false for `null`, also where a class of the project overrides it: its documentation asks for that.
- `EqualsBetweenInconvertibleTypes` and `SuspiciousMethodCalls` report only what is never equal by the types: two classes of
  which neither extends the other, or a final class and an interface it does not implement. Types with a common supertype
  that defines `equals` (two kinds of `List`) may be equal. What `assertFalse` is given is a test of just that, and left alone.
- Left out of IntelliJ's list on purpose, as they are often not mistakes: `IterableUsedAsVararg` (`List.of(list)`),
  `ThreadLocalSetWithNull` (`remove()` brings the initial value back) and arrays passed to varargs in
  `NullArgumentToVariableArgMethod` (`printf(format, array)`).
- `RedundantSuppression` judges `"rawtypes"` more carefully than javac does: IntelliJ's `RawUseOfParameterizedType` reads the
  same key and also reports raw types in casts, so any raw type that is written in the declaration keeps the suppression.
- `Void` is never non-null by default (`@NullMarked` and the like): `null` is its only value.
- A call that always fails by its contract is not reported in a `try` with a `catch`, in an assertion that expects an
  exception or in a test that is annotated with the one it expects (`@Test(expected = …)`): there the failure is the point.
- `MismatchedCollectionQueryUpdate` lists the methods that only read or only change a collection; any other use rules the
  variable out. A field that only keeps objects from being garbage collected looks the same as one that was forgotten. It is
  reported, as in IntelliJ, except in files that import `java.lang.ref`. Serializers may read and write private
  fields without a trace in the file, so an instance field counts only if nothing in its class hints at that, and one
  that is never filled only if it is `final` or assigned. Blocking queues are left out: `put` and `take` wait.
- `CheckThenActOnConcurrentMap`, `NonAtomicUpdateOfAtomic` and the like report only fields: a local variable is usually seen by one
  thread. Code counts as locked if anything around it is `synchronized`, or its method calls `lock()`: which lock it is,
  they do not ask.
- `WaitNotifyNotInSynchronizedContext` reports only `public` methods. Others may ask their callers to
  hold the lock.
- "In a loop", for the rules about speed, is code that runs in each round: not what a loop evaluates once, nor what leaves
  it with `return`, `throw` or `break`. Lambdas that a stream or collection calls for each element count as loops.
- `DynamicRegexReplaceableByCompiledPattern` is off by default. What it reports is true, but most loops are short: on jpm's code it
  had 55 findings, in code that reads a manifest once.
- `FieldAccessedSynchronizedAndUnsynchronized`, `ThreadLocalNotStaticFinal` and `ThreadLocalSetWithoutRemove` are off by default, as one
  thread may be the only one to write, and values may be kept on purpose. `MapReplaceableByEnumMap` and
  `SetReplaceableByEnumSet` are off, too: the order changes and `null` is no longer allowed.
- Left out, as they cannot be certain: caches that only grow, `contains` on a list that may be long, arrays and collections handed out
  by a getter, exceptions as control flow, and `String.format` in a loop.
