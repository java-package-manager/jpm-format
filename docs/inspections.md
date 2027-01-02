# IntelliJ inspections

IntelliJ IDEA's Java inspections that are on by default, and a few that are not, reimplemented on javac's syntax
tree: 318 of them.
Each id is IntelliJ's short name, so `@SuppressWarnings("<id>")` and `//noinspection <id>` written for
IntelliJ suppress it here too, as `// jpm-ignore lint/<category>/<id>: <reason>` does. They run with
`linter.recommended` (the default) and are configured like the other rules, under
`linter.rules.<category>.<id>` (see [rules.md](rules.md)). Those marked **off by default** run when that sets a
severity.

Those marked **not in IntelliJ** are jpm-format's own, mostly about threads, memory and speed.

Some use types: they are more precise when jpm-format runs in a jpm project whose dependencies are
installed, and those marked **needs types** run only then.

Unused assignments and declarations have rules of jpm-format's own (`UnusedAssignment`,
`UnusedDeclaration` and others, see [rules.md](rules.md)).

Those that suggest what a newer Java has say since which version. They are quiet in a module that jpm compiles for
an older one.

Not reimplemented: IntelliJ-specific ones (injected languages, IntelliJ's own APIs).

## correctness

Code that is wrong: it does not do what it says, or always fails.

### InfiniteLoopStatement

A `while (true)`, `for (;;)` or `do ... while (true)` loop that nothing leaves: no `break` to it, `return`, `throw`, `System.exit` or `fail(...)`, so it can only end with an exception.

### InfiniteRecursion

A method whose first statement calls the method itself, so it can only end with a `StackOverflowError`. Without types, only calls that pass the parameters on unchanged are reported.

### SerialVersionUIDNotStaticFinal

A `serialVersionUID` field that is not `static final` (or not `long`), which serialization ignores.

### EqualsWhichDoesntCheckParameterClass

An `equals(Object)` that never checks the class of its argument (with `instanceof`, `getClass()` or a cast in a `try`), so it can throw `ClassCastException`.

### ImpureEqualsOrHashCode

An `equals(Object)` or `hashCode()` that does more than compute its result: it assigns a field or an array element of this or the other object, or a static one, changes a collection in one, or prints to `System.out` or `System.err`, itself or in a method of the same file that it calls and that cannot be overridden. Collections call both at any time and as often as they like. A private field that only keeps a result (`if (hash == 0) hash = …`) may be assigned. If an `@Contract` says that the method is pure, `Contract` reports it instead. **Needs types.** **Not in IntelliJ.**

### IteratorHasNextCallsIteratorNext

A `hasNext()` that calls `next()` on the same iterator, which moves it on.

### ComparatorMethodParameterNotUsed

A `compare(a, b)` that does not use one of its parameters, so it cannot be a valid ordering.

### WrongPackageStatement

An error by default: a `package` declaration that does not match the folder the file is in, which javac and build tools reject or misplace.

### PackageInfoWithoutPackage

A `package-info.java` without a `package` declaration, so its Javadoc and annotations apply to nothing.

### ComparisonToNaN

A comparison with `Double.NaN` or `Float.NaN`, which is always false (`!=`: always true); use `isNaN()`.

### DivideByZero

Division or remainder by the integer literal zero, `x / 0` or `x %= 0`, which throws `ArithmeticException`.

### ShiftOutOfRange

A shift by a constant outside 0 to 31 for an `int` (0 to 63 for a `long`), which Java takes modulo 32 (64). Without types, shifts of `int` literals and shifts by 64 or more are reported.

### NumericOverflow

A constant expression of integer literals that overflows its type, `24 * 60 * 60 * 1000 * 1000`; an `L` on one literal makes it `long`.

### IncompatibleMask

`(x & a) == b` where `b` has bits that `a` lacks, or `(x | a) == b` where `a` has bits `b` lacks: always false (`!=`: always true).

### ComparatorResultComparison

The result of `compare()` or `compareTo()` compared with `1` or `-1`; only its sign is specified. The fix compares with `0`.

### MathRandomCastToInt

`(int) Math.random()`, which is always 0: the cast comes before any multiplication.

### NewObjectEquality

`x == new T(...)`, which is always false: a new object is never identical to an existing one.

### CollectionAddedToSelf

A collection added to itself, `list.add(list)` or `map.put(map, v)`, which makes `hashCode()` and `toString()` recurse forever.

### ThrowableNotThrown

An exception created and thrown away, `new IllegalStateException("...");` without `throw`. Without types, classes named `...Exception`, `...Error` or `Throwable` are taken as exceptions.

### SystemRunFinalizersOnExit

A call to `System.runFinalizersOnExit()` or `Runtime.runFinalizersOnExit()`, which is unsafe and removed since Java 11.

### ThreadRun

`thread.run()`, which runs the thread's code on the calling thread; `start()` runs it on the new one. Without types, only `new Thread(...).run()` is recognized.

### SynchronizeOnNonFinalField

`synchronized (field)` on a field that is not `final`: when it changes, threads lock different objects.

### SynchronizationOnGetClass

`synchronized (getClass())`, which locks a different object in each subclass; lock `T.class`.

### NonAtomicOperationOnVolatileField

`v++`, `v += x` or `v = v + x` on a `volatile` field outside `synchronized`: the read and the write are separate, so updates from other threads can be lost.

### OptionalAssignedToNull

`null` assigned to a variable of type `Optional`, or returned from a method that returns one; use `Optional.empty()`.

### NumberEquality

Two boxed numbers (`Integer`, `Long`, `BigDecimal` ...) compared with `==` or `!=`, which compares identity; use `equals()`. **Needs types.**

### ArrayEquals

`a.equals(b)` on an array, which compares identity; use `Arrays.equals(a, b)`. The fix rewrites it. **Needs types.**

### ArrayHashCode

`a.hashCode()` on an array, which hashes its identity; use `Arrays.hashCode(a)`. **Needs types.**

### ImplicitArrayToString

An array converted to text by concatenation, `print`/`println`, `append` or `String.valueOf`, which gives `[I@1b6d3586`; use `Arrays.toString()`. **Needs types.**

### BigDecimalMethodWithoutRoundingCalled

`BigDecimal.divide(x)` or `setScale(n)` without a rounding mode, which throws `ArithmeticException` when the result does not fit. **Needs types.**

### EqualsBetweenInconvertibleTypes

`a.equals(b)` or `Objects.equals(a, b)` where no object can be of both types, such as a `Long` and an `int`, so that they are never equal. Not reported: types with a common supertype that defines `equals`, such as two kinds of `List`, and the argument of `assertFalse`. **Needs types.**

### SuspiciousMethodCalls

A call such as `list.contains(o)` or `map.get(key)` with an object that cannot be in the collection, as its type and that of the elements or keys exclude each other: `longs.contains(1)` for a `List<Long>`. These methods take any `Object`, so that it compiles. The argument of `assertFalse` is not reported. **Needs types.**

### ArrayObjectsEquals

`Objects.equals(a, b)` on arrays, which compares identity, and `Arrays.equals` and `Arrays.hashCode` on arrays of arrays, which do so for the inner ones. The fix calls the method that looks at the elements. **Needs types.**

### NewStringBufferWithCharArgument

`new StringBuilder('(')` or `new StringBuffer(c)` with a `char`, which is taken as the initial capacity and not as text. The fix passes a string. **Needs types.**

### ReflectionForUnavailableAnnotation

`isAnnotationPresent(X.class)`, `getAnnotation(X.class)` and the like for an annotation without `@Retention(RetentionPolicy.RUNTIME)`, which reflection never finds. **Needs types.**

### SuspiciousIntegerDivAssignment

`x *= a / b` with integers: the division drops the fraction before it is multiplied, so that `x *= 3 / 2` changes nothing. Not reported for constants that divide evenly and for `a * b / c`, which multiplies first. The fix divides as `double`. **Needs types.**

### StringEqualsCharSequence

`string.equals(sequence)` with a `CharSequence`, which is false for every one that is not a `String`, whatever it contains. The fix calls `contentEquals`, which compares the characters. A `StringBuilder` is reported by `EqualsBetweenInconvertibleTypes`. **Needs types.**

### EqualsOnSuspiciousObject

`a.equals(b)` on a `StringBuilder`, `StringBuffer` or a class of `java.util.concurrent.atomic`. These do not override `equals`, so that it is only true for the same object. The fix compares the contents where it is known how. The argument of `assertFalse` is not reported. **Needs types.**

### InvalidComparatorMethodReference

`Integer::max`, `Math::min` or `Integer::sum` used as a `Comparator`: it fits, as it makes an `int` of two, but does not say which one is greater. **Needs types.**

### SuspiciousReturnByteInputStream

A `byte` returned from an `InputStream`'s `read()`, which has to return 0 to 255: bytes from 128 on become negative, and 255 becomes -1, the end of the stream. The fix adds `& 0xFF`. **Needs types.**

### NullThrown

`throw null`, which throws a `NullPointerException` that says nothing.

### CovariantEquals

`equals(Person other)` in a class without `equals(Object)`: collections and `Objects.equals()` do not call it.

### ClassExplicitlyAnnotation

A class or an interface that extends an annotation interface, which does not make it an annotation. Subclasses of an `AnnotationLiteral` are meant to. **Needs types.**

### EscapedSpace

The escape `\s` anywhere but at the end of a line in a text block, or in a row of them: it is a space, and not the `\\s` of a regular expression.

### NegativeIntConstantInLongContext

A hexadecimal `int` constant that is negative where a `long` is needed: `x & 0xFFFFFFFF` leaves the `long` `x` as it is, as the constant is -1. `0xFFFFFFFFL` is the lower 32 bits. **Needs types.**

### StringTokenizerDelimiter

A character twice in the delimiters of a `StringTokenizer`: it splits at each of the characters, not at the whole string. **Needs types.**

### UseOfIndexZeroInJDBCResultSet

Column 0 of a `ResultSet` or parameter 0 of a `PreparedStatement`: they count from 1. **Needs types.**

### ScheduledThreadPoolExecutorWithZeroCoreThreads

A `ScheduledThreadPoolExecutor` with no core threads, which may have no thread to run its tasks. **Needs types.**

### ExternalizableWithoutPublicNoArgConstructor

An `Externalizable` class without a public constructor that takes no arguments: reading one fails with an `InvalidClassException`. One with a `writeReplace()` is not read itself. **Needs types.**

### SerializableRecordContainsIgnoredMembers

`readObject()`, `writeObject()`, `serialPersistentFields` and the like in a serializable record: serialization ignores them there. **Needs types.**

### EndlessStream

`Stream.iterate(0, i -> i + 1).toList()`: a stream without an end, from `iterate()` or `generate()`, given to an operation that needs all of it. It lacks a `limit()` or `takeWhile()`. **Needs types.**

### SuspiciousTernaryOperatorInVarargsCall

`String.format("%s", all ? array : "none")`: with an array in only one branch, the array is passed as one argument, not as the arguments. **Needs types.**

### SuspiciousArrayCast

A cast of an array to one of a more specific type, `(Long[]) numbers`, which fails unless the array was made as one. The results of calls are left alone, as are generic arrays. **Needs types.**

### StaticInitializerReferencesSubClass

A class that creates an object of its own subclass while it is initialized: `static final Parent NONE = new Child();`. Two threads that need one class each wait for each other forever. Private subclasses, which others cannot need first, are left alone. **Needs types.**

### MismatchedJavadocCode

Javadoc that says `@return true` where the method returns nothing, a number or a string, or `@return null` where it returns a primitive value. **Needs types.**

### SuspiciousInvocationHandlerImplementation

An `InvocationHandler` that never looks at which method was called: `hashCode()`, `equals()` and `toString()` of the proxy come to it too. One that only throws is meant to. **Needs types.**

### SubtractionInCompareTo

`return a - b;` in `compareTo()` or a `Comparator`: the difference of a large and a negative number overflows, and `(int) (a - b)` drops the digits that tell the two apart. Lengths, sizes, indexes, characters and other numbers that cannot be that large are not reported. The fix uses `Integer.compare(a, b)` or the same for `Long`, `Double` or `Float`. **Needs types.** **Off by default.**

### OverwrittenKey

A key, element or index that is written twice in a row of `map.put(...)`, `set.add(...)` or `array[i] = ...` statements, so that the first value is lost, or given twice to `Map.of`, `Map.ofEntries` or `Set.of`, which throw then. Usually a copied line that was not changed. **Needs types.**

### SuspiciousListRemoveInLoop

`list.remove(i)` in a loop that counts `i` up: the next element takes the removed one's place and is skipped. Not reported if the loop ends after it, changes `i` itself or adds to the list. `removeIf`, an iterator or counting down work. **Needs types.**

### SuspiciousSystemArraycopy

`System.arraycopy` that always throws: with something that is no array, between arrays of different primitive types or whose elements exclude each other, or of more elements than an array created with a known length has. Unlike IntelliJ, copying within an array is not reported: it works, also where the ranges overlap. **Needs types.**

### SuspiciousArrayMethodCall

`Arrays.fill` and `Arrays.binarySearch` with a value that the array cannot have, such as an `int` for a `String[]`, and `Arrays.equals` and `Arrays.mismatch` of arrays whose elements are never equal. These methods take any object, so that it compiles. **Needs types.**

### SortedCollectionWithNonComparableKeys

A `TreeSet`, `TreeMap`, `PriorityQueue` or another sorted collection created without a comparator for elements that are not `Comparable`: adding one throws a `ClassCastException`. Collections of `Object` and of type variables are not reported. **Needs types.**

### LoopConditionNotUpdatedInsideLoop

A loop that never ends once it starts: its condition only reads local variables and constants, the loop changes none of these, and nothing else leaves it. Unlike IntelliJ, loops with a `break`, `return` or `throw` are not reported. **Needs types.**

### OverflowingLoopIndex

A loop that counts away from its bound, `for (int i = n; i > 0; i++)`: it either runs not at all or until the index overflows. Not reported if something else changes the index or the bound, or leaves the loop. **Needs types.**

### UnreachableCatch

A `catch` of a checked exception that the clauses before it leave nothing for: `catch (IOException e)` after `catch (FileNotFoundException e)` where the `try` throws no other `IOException`. The fix removes it. **Needs types.**

### ThrowableSupplierOnlyThrowException

`o.orElseThrow(() -> { throw new X(); })`: the lambda should return the exception. The fix makes it `() -> new X()`. **Needs types.**

### DoubleCheckedLocking

Double-checked locking, `if (f == null) synchronized (lock) { if (f == null) f = ...; }`, on a field that is not `volatile`: another thread may see the object before what its constructor wrote. The fix makes the field `volatile`.

### SynchronizeOnValueBasedClass

`synchronized` on an `Integer`, `Optional`, `LocalDate` or another value-based class of the JDK. Equal values may be one object or several, so that it may lock too much or nothing, and future Java versions throw an exception. **Needs types.**

### AtomicFieldUpdaterIssues

`AtomicIntegerFieldUpdater.newUpdater` and those of `AtomicLongFieldUpdater` and `AtomicReferenceFieldUpdater` for a field that does not exist, is `static` or not `volatile`, has another type, or is private in another class: they throw an exception. **Needs types.**

### SynchronizedOnLiteralObject

`synchronized` on a string literal, or a variable declared with one. Equal literals are one object in the whole JVM, so unrelated code may hold the same lock. Use `new Object()`. **Needs types.**

### WaitCalledOnCondition

`condition.wait()` on a `java.util.concurrent.locks.Condition`, which is a mistyped `await()`: it is about the object's monitor, not the lock, and throws `IllegalMonitorStateException`. **Needs types.**

### NotifyCalledOnCondition

`condition.notify()` on a `java.util.concurrent.locks.Condition`, which is a mistyped `signal()`: it is about the object's monitor, not the lock, and throws `IllegalMonitorStateException`. **Needs types.**

### WaitNotifyNotInSynchronizedContext

`wait()`, `notify()` or `notifyAll()` in a `public` method that is not `synchronized` and has no `synchronized` block around it, which throws `IllegalMonitorStateException`. Unlike IntelliJ, other methods are not reported: they may be called with the lock held. **Needs types.**

### UnsafeParallelStreamUpdate

An `ArrayList`, `HashMap`, `StringBuilder` or the like that a lambda of a parallel stream changes, `parallelStream().forEach(list::add)`: several threads do so at once, which loses elements or fails. Use `collect` or `toList()`. **Needs types.** **Not in IntelliJ.**

### SharedThreadLocalRandom

`ThreadLocalRandom.current()` kept in a field: only the thread that called it is seeded, and others may all get the same numbers. Call `current()` where a number is needed. **Needs types.**

### WhileLoopSpinsOnField

`while (!done);`, with nothing or only `Thread.onSpinWait()` or `Thread.yield()` in the loop, on a field that is not `volatile`: the JVM may read it once and then loop forever. **Needs types.**

### MapModifiedInCompute

A `HashMap` or `ConcurrentHashMap` that is changed by the function given to its own `computeIfAbsent`, `compute` or `merge`, also by calling the method again, as in a recursive method with a cache. A `HashMap` throws a `ConcurrentModificationException`; a `ConcurrentHashMap` throws or never returns. **Needs types.** **Not in IntelliJ.**

### ClosedResourceReturned

What a `try` returns, or keeps in a field, although it closes it: the resource itself, a stream made from it, `try (var lines = Files.lines(p)) { return lines.filter(f); }`, or a `MemorySegment` of its `Arena`. Whoever uses it gets an exception. **Needs types.** **Not in IntelliJ.**

### MalformedFormatString

A format string (`String.format`, `printf`, `formatted`) with an unknown conversion, or with more or fewer specifiers than arguments.

### UnpredictableBigDecimalConstructorCall

`new BigDecimal(0.1)` with a `double` literal, which is the binary approximation (0.1000000000000000055...); `new BigDecimal("0.1")` is exact. The fix uses the string.

### MismatchedStringCase

`s.toUpperCase().equals("abc")` and the like: a string in one case compared with a literal that has letters of the other case, which never matches.

### IncorrectDateTimeFormat

A pattern for `DateTimeFormatter.ofPattern` or `DateTimeFormatterBuilder.appendPattern` that the JDK rejects: unknown or too many letters, reserved characters, brackets that do not match.

### IncorrectMessageFormat

A `MessageFormat` pattern that the JDK rejects, or with a single `'`, after which nothing is replaced (`''` is an apostrophe), and a call of `MessageFormat.format` whose placeholders do not match its arguments.

### UnsupportedChronoFieldUnitCall

`get`, `getLong`, `with`, `plus`, `minus` or `until` of a `java.time` class with a `ChronoField` or `ChronoUnit` it does not have, such as the year of a `LocalTime`, or `get` with a field that only `getLong` can read: they throw an exception. **Needs types.**

### LoggingPlaceholderCountMatchesArgumentCount

An SLF4J or Log4j 2 call whose message has a different number of `{}` placeholders than it has arguments (a last exception argument does not count, nor does a last call or field whose type is not known, as it may be one). Without types, loggers are recognized by the names `log` and `logger`.

### JavadocReference

A `{@link ...}`, `{@value ...}`, `@see` or `@throws` in Javadoc, or a `[link]` in Markdown Javadoc, to a class or member that does not exist or is not imported. **Needs types.**

### DataFlowIssue

Code that throws `NullPointerException` or breaks a nullness annotation whenever it runs: a local variable or parameter dereferenced where a test has just found it `null` (`if (x == null) { x.f(); }`, `x == null && x.f()`, `x != null || x.f()`), before anything assigns it. With types, also `null` passed to a parameter, or returned from a method, that is annotated as non-null (`@NonNull`, `@NotNull`, `@Nonnull` of any library) or is not `@Nullable` where a default such as JSpecify's `@NullMarked` applies; values are then followed through branches, loops, fields and calls, so that what is `null` on every path is found too, as are calls that always fail by the callee's contract: an `@Contract`, or what the body of a method that cannot be overridden shows: `null -> fail`, or numbers for which it throws (`resolve(0)`, if it starts with `if (i <= 0) throw …`), alone or compared with each other. The same for the JDK: `"x".repeat(-1)`, `List.of(null)`, changing `List.of(…)` or the result of `toList()`, `get()` of an `Optional` and `getFirst()` of a collection that is empty here, and reading from what was closed. Also an index that is certainly out of bounds, of an array, a list or a string: `a[a.length]`, `list.get(list.size())`, `List.of(a, b).get(2)`, or `a[i]` in the last round of `for (int i = 0; i <= a.length; i++)` or a `while` loop that counts like that, if nothing in it ends it before. Also suppressed by `ConstantConditions`, its old name.

### OptionalGetWithoutIsPresent

`get()` of an `Optional` (or `getAsInt()` and the like) that no `isPresent()` or `isEmpty()` on the way there checked, so it may throw. `orElseThrow()` says so and is not reported, nor is `get()` on the parameter of a lambda, as in `filter(o -> o.isPresent()).map(o -> o.get())`. **Needs types.**

### Contract

An `@Contract` (JetBrains' or Spring's) that cannot be right, or that the method breaks. The first: a syntax error, another number of constraints than the method has parameters, a constraint or result the types do not have (`null` for an `int`, `true` for a `String`), `this` for a static method, or `pure` for one that returns nothing. The second: a `return` that is reached with arguments a clause is about and does not do what it says, such as `return null` under `_ -> !null`. Paths that call a method which may throw because of these arguments are not reported. A method also has to keep the contract of the one it overrides: its body, a `@Nullable` on its result, and an `@Contract` of its own that says otherwise are reported. So is a method that is `pure`, or says what it `mutates`, and assigns a field or an array element it may not change, itself or in a method of the same file that it calls, adds to or removes from a collection it may not change, or, if it is `pure`, prints to `System.out` or `System.err`; a private field that only keeps a result (`if (hash == 0) hash = …`) may. **Needs types.**

### NullableProblems

Nullness annotations, of any library, that contradict each other or their type: a nullable and a non-null one on the same declaration, one on a primitive type, a method that is `@Nullable` and overrides one that never returns `null`, and a parameter that may not be `null` where the overridden method's is `@Nullable`. Defaults such as `@NullMarked` count. Also a `List<@Nullable T>` that is passed, returned or assigned where a `List<T>` without `null` is asked for, and other types with arguments. **Needs types.**

### UnsatisfiedRange

A number outside the range that JetBrains' `@Range`, AndroidX's `@IntRange` or an annotation such as `@Positive` and `@NonNegative` allows: passed to a parameter, returned from a method, or assigned to a field or variable. It is a constant, or limited by the conditions on the way there (`if (n < 0) setSize(n)`). Also a parameter whose annotation allows a number for which the method always throws. Annotations of Bean Validation, which are checked at run time, do not count. **Needs types.**

### MagicConstant

A number or string written out where one of some constants is asked for: `calendar.get(2)` for `calendar.get(Calendar.MONTH)`, or one that is none of them (`Pattern.compile(regex, 1024)`). Which they are is known for parameters of the JDK, such as those of `Calendar`, `Pattern`, `java.sql` and Swing, and elsewhere from JetBrains' `@MagicConstant`. `0` and `-1` are fine where constants are combined. The fix writes the constant, if its class is imported. **Needs types.**

### PatternValidation

A constant string that does not match the regular expression that JetBrains' `@Pattern` asks for, on the parameter, method, field or variable it goes to or on an annotation of it (`@Identifier`, or one of the project's own), or that is no regular expression where `@RegExp` asks for one. **Needs types.**

### PatternNotApplicable

JetBrains' `@Pattern`, or an annotation that has one, on something that is no `String`: nothing checks it there. **Needs types.**

### PatternOverriddenByNonAnnotatedMethod

A method without JetBrains' `@Pattern` that overrides one with it: what it returns is not checked against the pattern, neither here nor when it runs. **Needs types.**

### NotNullFieldNotInitialized

A field that is non-null, by an annotation or a default such as `@NullMarked`, and that a constructor leaves `null`: neither its initializer, an initializer block, the constructor nor a method these call assigns it. Not reported: static fields; fields with another annotation, which a framework may set (`@Inject`, `@Mock`); those that a method assigns which is called from outside, as it overrides one (`onEnable()`) or has an annotation (`@BeforeEach`); and constructors that pass `this` on. **Needs types.**

## suspicious

Code that is probably wrong, or easily misread.

### EmptyStatementBody

An `if`, loop or `switch` whose body is empty: `;` or `{}` with no comment in it.

### EmptySynchronizedStatement

A `synchronized` block with nothing in it.

### ReturnFromFinallyBlock

A `return` inside a `finally` block, which discards any exception thrown in the `try`.

### ThrowFromFinallyBlock

A `throw` inside a `finally` block, not caught there, which replaces any exception thrown in the `try`.

### ContinueOrBreakFromFinallyBlock

A `break` or `continue` that leaves a `finally` block, which discards any exception thrown in the `try`.

### FinallyBlockCannotCompleteNormally

A `finally` block that always ends in a `return`, `throw`, `break` or `continue`, so the `try` never completes as written.

### LoopStatementsThatDontLoop

A loop whose body always ends in a `break`, `return` or `throw` and never `continue`s, so it runs at most once.

### AssignmentUsedAsCondition

An assignment as the condition of an `if`, loop or `?:`, `if (a = b)`, usually a mistyped `==`.

### AssignmentToCatchBlockParameter

An assignment to the parameter of a `catch`, which hides the exception that was caught.

### DuplicateCondition

A condition that appears twice in an `if` ... `else if` chain, or twice in a chain of `&&` or `||`; the second time it decides nothing.

### TextLabelInSwitchStatement

A label among the statements of a `switch` case, `case 1: foo: ...`, usually a mistyped `case`.

### SuspiciousIndentAfterControlStatement

A statement indented as if it were in the body of the `if` or loop before it, which has no braces: only the first statement is the body.

### OctalLiteral

An integer literal with a leading zero, `010`, which is octal (8), often by mistake.

### MethodNameSameAsClassName

A method named like its class, which looks like a constructor but has a return type.

### NonFinalFieldInEnum

A field of an enum that is not `final`: enum constants are shared, so their state should not change.

### NonSerializableWithSerialVersionUIDField

A `serialVersionUID` in a class that is not `Serializable`, where it means nothing. Without types, only classes that extend and implement nothing are reported.

### FinalizeNotProtected

A `public` `finalize()` method, which lets any code call it; it should be `protected`.

### ConfusingMainMethod

A method named `main` that is not `public static void main(String[])` in a class, so it is not the program's entry point.

### CloneableImplementsClone

A class that implements `Cloneable` without overriding `clone()`.

### UnaryPlus

A unary `+`, which does nothing to a number and often hides a mistyped `+=` or `++`.

### SillyAssignment

A variable assigned to itself, `x = x`, often a missing `this.` in `this.x = x`.

### ExpressionComparedToItself

An expression compared with itself, `a == a` or `a < a`, which is constant. With types, `x != x` on a `double` or `float` (the NaN test) is not reported.

### EqualsWithItself

`a.equals(a)`, `a.compareTo(a)` or `Objects.equals(a, a)`: an object compared with itself.

### AssertWithSideEffects

An `assert` whose condition assigns or increments something, which only happens when assertions are enabled.

### ClassGetClass

`T.class.getClass()`, which is `Class.class`, not `T.class`.

### NoExplicitFinalizeCalls

A call to `finalize()`, which only the garbage collector should make (`super.finalize()` inside `finalize()` is fine).

### SynchronizationOnLocalVariableOrMethodParameter

`synchronized` on a local variable that holds a new object, or on a method parameter, which other threads are unlikely to lock.

### IntegerDivisionInFloatingPointContext

An integer division whose result is used as a `float` or `double`, `double d = a / b`, which drops the fraction before it is converted. **Needs types.**

### IntegerMultiplicationImplicitCastToLong

An `int` multiplication (or left shift) whose result is used as a `long`, `long ms = days * 86400000`, which overflows before it is widened. **Needs types.**

### MathRoundingWithIntArgument

`Math.round()`, `ceil()`, `floor()` or `rint()` of an integer, which is already whole: probably an integer division that should not be one. **Needs types.**

### ComparisonOfShortAndChar

A `short` compared with a `char` with `==` or `!=`, which can differ for values above `Short.MAX_VALUE`. **Needs types.**

### LossyConversionCompoundAssignment

A compound assignment that narrows silently, `int i; i += 1.5;`: the result is cast back to the variable's type. **Needs types.**

### NullArgumentToVariableArgMethod

`null` as the only argument for a varargs parameter: the method gets `null` instead of an array with one `null`. Cast it to the type that is meant. Not reported: a parameter such as `char...`, where only the array can be `null`, and reflection (`getMethod(name, null)`), where `null` stands for none. **Needs types.**

### ThreadWithDefaultRunMethod

`new Thread()` without a `Runnable` and without overriding `run()`, which does nothing when it is started. **Needs types.**

### CopyConstructorMissesField

A copy constructor, `Point(Point other)`, that does nothing with some of the class's fields. Not reported: `static` and `transient` fields and `final` ones with an initializer, those that start as a literal such as `null` or `0`, as caches do, and constructors that keep the other object, pass it on or call other methods of theirs. **Needs types.**

### SuspiciousNameCombination

A variable or parameter whose name says that it is horizontal (`x`, `width`, `left`, `right`) given one that is vertical (`y`, `height`, `top`, `bottom`), or the other way round: `int y = x`. Arguments are only checked with types, for methods that take one of each. Not reported: values that are swapped, and arguments that the same code also passes the right way round, as for a chart that can be turned.

### PrimitiveArrayArgumentToVariableArgMethod

A primitive array given to a method that takes any number of objects, `Arrays.asList(ints)` or `String.format("%s", ints)`: it is one argument, not one for each element. The fix casts it to `Object`, which says so. Calls by reflection are not reported. **Needs types.**

### WriteOnlyObject

A local `AtomicInteger`, `AtomicReference`, `LongAdder`, `BitSet`, `StringJoiner` or the like that is changed and never read. **Needs types.**

### ArrayEquality

`a == b` on two arrays, which is true only for the same array; `Arrays.equals(a, b)` compares what is in them. Not reported in `equals()`, where it is a shortcut. The fix calls `Arrays.equals()`. **Needs types.** **Off by default.**

### BigDecimalEquals

`a.equals(b)` on two `BigDecimal`s, which is false for `2.0` and `2.00`: it compares the scale too. Not reported in `equals()`, which has to agree with `hashCode()`. The fix uses `compareTo()`. **Needs types.**

### MismatchedStringBuilderQueryUpdate

A local variable or `private` field with a `StringBuilder`, `StringBuffer` or `StringJoiner` that is written to but never read, or read although nothing is ever written to it. One that goes anywhere else, as it is passed on, returned or assigned, is not reported. **Needs types.**

### MismatchedArrayReadWrite

A local variable or `private` field with an array whose elements are written but never read, or read although nothing is ever written to them. One of zeros that is copied or compared as a whole is fine. An array that goes anywhere else, as it is passed on, returned or assigned, is not reported. **Needs types.**

### WaitNotInLoop

`wait()` outside a loop. A thread may wake up without a `notify()`, or after another one has already taken what it waited for, so the condition must be checked again: `while (queue.isEmpty()) queue.wait();`. With a timeout, returning early is expected. **Needs types.**

### SafeLock

`lock.lock()` whose `unlock()` is in the same method but not in a `finally`, with calls between them: an exception leaves it locked forever. A lock that another method unlocks, or that a `catch` unlocks, is not reported. **Needs types.**

### AwaitNotInLoop

`Condition.await()` outside a loop. As with `wait()`, a thread may wake up without a signal, so what it waits for must be checked again: `while (queue.isEmpty()) notEmpty.await();`. With a timeout, returning early is expected. **Needs types.**

### FieldAccessedSynchronizedAndUnsynchronized

A private field that is assigned in a `synchronized` block or method, and used without one in a method that is not private: it may see an old value. `final` and `volatile` fields, constructors, lambdas and methods that use a `Lock` are left alone. **Needs types.** **Off by default.**

### AccessToNonThreadSafeStaticFieldFromInstance

A static `SimpleDateFormat`, `DecimalFormat`, `Calendar`, `Matcher`, `MessageDigest`, `Cipher` or the like used without a lock: they keep state while they work, so two threads get each other's results. Use `DateTimeFormatter`, a `ThreadLocal` or a new object. Reported at the first such use of a field. **Needs types.**

### CheckThenActOnConcurrentMap

A `ConcurrentMap` in a field that is read and then changed in a second step: `if (!map.containsKey(k)) map.put(k, v)`, the same with `map.get(k) == null`, or `map.put(k, map.get(k) + 1)`. Another thread may change it in between, and one of the two values is lost. `putIfAbsent`, `computeIfAbsent`, `compute` and `merge` do both at once. Code that holds a lock is not reported. **Needs types.** **Not in IntelliJ.**

### NonAtomicUpdateOfAtomic

`count.set(count.get() + 1)` on an `AtomicInteger`, `AtomicReference` or the like in a field, and `if (!done.get()) { done.set(true); ... }`: another thread may change it between the two calls. `incrementAndGet`, `updateAndGet` and `compareAndSet` do both at once. Code that holds a lock is not reported. **Needs types.** **Not in IntelliJ.**

### IterationOverSynchronizedCollection

A loop over, or a stream of, a field declared with `Collections.synchronizedList(...)` or the like, outside `synchronized`: only single calls are locked, so an update from another thread makes it fail with a `ConcurrentModificationException`. **Needs types.** **Not in IntelliJ.**

### VolatileArrayField

An element assigned through a `volatile` array field, `flags[i] = true`: only the field is volatile, not its elements, so other threads may never see it. Use an `AtomicIntegerArray` or `AtomicReferenceArray`. Unlike IntelliJ, a field whose elements are not assigned is not reported, nor is code that holds a lock. **Needs types.**

### SwallowedInterruptedException

A `catch` of `InterruptedException` that at most logs it and goes on: the thread no longer knows that it should stop. Call `Thread.currentThread().interrupt()` or throw. A `catch` that does anything else is not reported. Empty ones are for `EmptyCatchBlock`, and parameters named `ignored` or `expected` are left alone. **Not in IntelliJ.**

### ThreadLocalNotStaticFinal

A `ThreadLocal` in a field that is not `static final`: each object has its own, and threads keep the values of all of them. **Needs types.** **Off by default.**

### GlobalArenaAllocationInLoop

`Arena.global().allocate(...)` in a loop: the global arena never frees its memory, so each round leaks. Use `try (Arena arena = Arena.ofConfined())`. **Needs types.** **Not in IntelliJ.**

### ThreadLocalSetWithoutRemove

`set()` of a private `ThreadLocal` that nothing calls `remove()` on: the threads of a pool keep the value, and with it its class loader, for as long as they live. **Needs types.** **Not in IntelliJ.** **Off by default.**

### EagerDefaultWithSideEffect

A default that changes something, although it may not be needed: `user.orElse(create())` calls `create()` also when there is a user. The same with `map.getOrDefault(key, create())` and `Objects.requireNonNullElse(x, create())`. Reported if the method of the project that is called assigns a field, or if it is one of `Files` that writes. Use `orElseGet`, `computeIfAbsent` or `requireNonNullElseGet`. **Needs types.** **Not in IntelliJ.**

### ReplaceAllDot

`replaceAll(".", ...)`, `split(".")` and the like: the argument is a regular expression, in which `.` matches any character and `|` matches the empty string.

### TrailingWhitespacesInTextBlock

Spaces at the end of a line in a text block, which the compiler strips; `\s` or `\040` keeps one.

### ReplaceOnLiteralHasNoEffect

`"text".replace("x", ...)` on a literal that does not contain what it replaces, which returns the literal unchanged.

### SuspiciousDateFormat

A date pattern with `YYYY` (week-based year) next to month and day, or `DD` (day of year) next to a month: almost always meant as `yyyy` and `dd`.

### LoggerInitializedWithForeignClass

A logger created with another class, `LoggerFactory.getLogger(Other.class)`, usually copied from another file: its messages are logged under the wrong name.

### ResultOfMethodCallIgnored

A call whose only effect is its result, thrown away: a method of an immutable class of the JDK (`String`, `BigDecimal`, `BigInteger`, the `java.time` types) that returns something, such as `s.trim()` or `total.add(x)`; a method of a stream that returns a stream, such as `stream.map(f)`, which does nothing until a terminal operation runs; and `Optional`'s `map`, `filter`, `orElse` and the like; `equals`, `hashCode`, `toString` and `compareTo` of any class, which by their contract only read. Also a method whose result must be used by `@CheckReturnValue` (of any library, on it, its class or its package, unless `@CanIgnoreReturnValue` is nearer), one that is `@Contract(pure = true)`, and one that cannot be overridden and whose body only computes its result; not those that fail by their contract, which are called to check an argument. **Needs types.**

### MismatchedCollectionQueryUpdate

A local variable or `private` field with a collection or map of the JDK that is filled but never read, or read although nothing is ever put into it. An update whose result is used (`if (seen.add(x))`) reads too. Not reported: collections that go anywhere else, as they are passed on, returned, assigned, compared or used as `list::add`; those that something else made; blocking queues; fields that other code may use by reflection, as they or their class have an annotation, or the class is a record, `Serializable` or looks like data for a serializer; and collections that are only filled in files that use weak references. Another field that only keeps objects from being garbage collected is reported: suppress it there. **Needs types.**

### SuspiciousToArrayCall

`toArray()` with an array the elements do not fit in, such as `strings.toArray(new Integer[0])`, which throws an `ArrayStoreException`, and `(String[]) strings.toArray()`, which throws a `ClassCastException`, as the array is an `Object[]`. **Needs types.**

### ConstantValue

A condition whose outcome is known. A null check of a local variable or parameter: the variable was dereferenced by an earlier statement of the same block, which would have thrown had it been `null`, and nothing assigned it since (`x.f(); if (x != null)`); or it is never assigned after an initializer that cannot be `null` (`new`, a string or array literal, a string concatenation). With types, values are followed through branches, loops, fields and calls, by the contracts of the methods called; nullness annotations alone are not taken as proof, since a check may be there for callers that ignore them. Then also comparisons of integers (`n > 5` after `if (n < 3)`, `b > a` after `if (a < b)`, `list.size() < 0`, `i > n` after `if (i < n) i++;`), questions about strings (`s.equals("a")` where it was asked before or `s` is a constant), and boolean variables, but not those of two constants, which may be settings. Reported only. Also suppressed by `ConstantConditions`.

## complexity

Code that does nothing, or more than it needs to.

### UnnecessaryReturn

A `return;` as the last thing a `void` method, constructor or lambda does. The fix deletes it.

### UnnecessaryContinue

A `continue` as the last thing a loop's body does. The fix deletes it.

### UnnecessaryBreak

A `break` as the last statement of a `case ->` block, which never falls through. The fix deletes it.

### UnusedLabel

A label that no `break` or `continue` names. The fix removes the label.

### UnnecessaryLabelOnBreakStatement

`break label;` where the label names the loop or `switch` the `break` would leave anyway. The fix removes the label.

### UnnecessaryLabelOnContinueStatement

`continue label;` where the label names the innermost loop. The fix removes the label.

### EmptyFinallyBlock

A `finally` block with nothing in it.

### EmptyTryBlock

A `try` block with nothing in it and no resources.

### CaughtExceptionImmediatelyRethrown

The last `catch` of a `try` that only rethrows what it caught, `catch (E e) { throw e; }`, which changes nothing.

### TrivialIf

`if (c) return true; else return false;` (or `return false` after the `if`), and the same with an assignment, which is `return c;`. The fix rewrites it.

### IfStatementWithIdenticalBranches

An `if` whose `then` and `else` branches are the same code.

### DuplicateBranchesInSwitch

Two branches of a `switch` with the same code, which can be merged into one with both labels (not pattern labels, which cannot be merged).

### RedundantLabeledSwitchRuleCodeBlock

A `case ->` block with a single statement, `case 1 -> { f(); }` or `case 1 -> { yield x; }`, which can be the statement or expression alone. The fix unwraps it.

### UnnecessaryLocalVariable

A local variable that is returned or thrown right after it is declared, `T x = e; return x;`. The fix returns the expression.

### TryWithIdenticalCatches

Two `catch` blocks with the same code, which can be one multi-catch, `catch (A | B e)`. **Since Java 7.**

### RedundantExplicitClose

A `close()` at the end of a `try`-with-resources block on one of its resources, which the `try` closes anyway. The fix deletes it.

### UnnecessarySemicolon

A `;` that ends nothing: between members or imports, after a class, a lone `;` statement in a block, or after the last resource of a `try`. The fix deletes it, and `jpm format` applies it.

### ExtendsObject

`class A extends Object`, which every class does anyway. The fix removes it.

### TypeParameterExtendsObject

A type parameter or wildcard bounded by `Object`, `<T extends Object>`, which every type is. The fix removes the bound.

### FinalPrivateMethod

`final` on a `private` method, which cannot be overridden anyway. The fix removes it.

### FinalStaticMethod

`final` on a `static` method, which cannot be overridden anyway. The fix removes it.

### FinalMethodInFinalClass

`final` on a method of a `final` class, or of an enum or record, which cannot be subclassed. The fix removes it.

### EmptyInitializer

An empty initializer block, `{}` or `static {}`, in a class. The fix deletes it.

### RedundantMethodOverride

An `@Override` method that only calls the method it overrides with the same arguments, `return super.f(a);`, and changes nothing else: not its visibility, return type or exceptions. **Needs types.**

### RedundantRecordConstructor

A record's compact constructor with nothing in it, or a canonical constructor that only assigns each component to its field, which the record does anyway.

### DuplicateThrows

An exception listed twice in a method's `throws` clause.

### SimplifiableConditionalExpression

A `?:` with a `boolean` literal branch: `c ? true : false` is `c`, `c ? false : true` is `!c`, `c ? x : false` is `c && x`, `c ? true : x` is `c || x`. The fix rewrites it.

### ConstantConditionalExpression

A `?:` whose condition is a `boolean` literal, `true ? a : b`. The fix keeps the branch it picks.

### ConditionalExpressionWithIdenticalBranches

A `?:` whose two branches are the same expression, `c ? x : x`. The fix keeps one.

### DoubleNegation

A negation of a negation, `!!x` or `!(a != b)`. The fix removes both.

### UnnecessaryUnaryMinus

A unary minus that another operator could absorb: `-(-x)`, `a + -b` (`a - b`), `a - -b` (`a + b`), `a += -b` (`a -= b`).

### PointlessArithmeticExpression

Arithmetic that does nothing: `x * 1`, `x / 1`, `x - 0`, `x + 0`, or is always zero, `x * 0`. `x + 0` is reported only when types show it is not a `String` concatenation.

### PointlessBitwiseExpression

Bitwise operations that do nothing, `x | 0`, `x ^ 0`, `x & -1`, `x << 0`, or are always zero, `x & 0`.

### PointlessNullCheck

A null check next to an `instanceof` of the same value, `x != null && x instanceof T`: `instanceof` is false for `null` anyway. The fix removes the null check.

### OptionalOfNullableMisuse

`Optional.ofNullable(null)`, which is `Optional.empty()`, or `Optional.ofNullable` of a literal or new object, which is never null: `Optional.of`.

### DefaultAnnotationParam

An annotation's element set to the value it has anyway: `@Test(timeout = 0)`. The fix removes it. **Needs types.**

### StringOperationCanBeSimplified

Calls that make the string they already have: `name.toString()`, `new String(name)`, `name.substring(0)`, the end in `name.substring(2, name.length())`, and `builder.toString().substring(1, 3)`, which the builder can do itself. A `new String(...)` that is compared with `==` or kept in a `static final` field is meant to be another object. The fix removes the call. **Needs types.**

### RedundantStreamOptionalCall

Steps of a `Stream` or `Optional` that change nothing: `map(x -> x)`, `filter(x -> true)`, `sorted()` before `count()`, `anyMatch()` or `collect(Collectors.toSet())`, and `distinct()` twice, on the stream of a `Set` or before what does not count duplicates. The fix removes the step. **Needs types.** **Since Java 8.**

### RedundantCollectionOperation

Roundabout ways to use a collection: `c.containsAll(List.of(x))` (`c.contains(x)`), `map.keySet().contains(k)` (`map.containsKey(k)`), `map.values().isEmpty()` (`map.isEmpty()`), and a question that the call answers itself: `if (c.contains(x)) c.remove(x);`, `if (!set.contains(x)) set.add(x);`. The fix rewrites it. **Needs types.**

### RedundantArrayCreation

An array created only to be passed as variable arguments, which the call does itself: `Arrays.asList(new String[]{"a", "b"})`. The fix passes the elements. **Needs types.**

### RedundantTypeArguments

Type arguments of a call that the compiler infers: `Arrays.<String>asList("a")`. javac confirms that the call's parameters and result keep their types without them. The fix removes them, and `jpm format` applies it without `linter.quickFix`. **Needs types.**

### UnnecessaryBoxing

`Integer.valueOf(n)` and the like where the compiler boxes the value itself: assigned, returned or passed to what takes an object. Calls that choose an overload are not reported. The fix removes the call. **Needs types.**

### UnnecessaryUnboxing

`x.intValue()` on an `Integer`, and the like, where the compiler unboxes the value itself: assigned to a primitive, in arithmetic, as a condition. Calls that choose an overload, and those in a comparison that would compare objects without them, are not reported. The fix removes the call. **Needs types.**

### SimplifiableBooleanExpression

`!(a ^ b)`, which is `a == b`, and `a && b || !a`, which is `!a || b`. The fix rewrites it. **Needs types.**

### ExcessiveRangeCheck

Two comparisons of a whole number that leave one value: `x > 2 && x < 4` is `x == 3`, and `x < 3 || x > 3` is `x != 3`. The fix rewrites it. **Needs types.**

### RedundantLengthCheck

`if (a.length > 0)` around nothing but `for (T x : a)`: the loop does nothing for an empty array. The fix removes the check. **Needs types.**

### ExcessiveLambdaUsage

A lambda that returns a constant, given to a method that has a twin for a value: `o.orElseGet(() -> "")` is `o.orElse("")`. Also `Objects.requireNonNullElseGet()` and `Objects.requireNonNull()`. The fix passes the value. **Needs types.**

### RedundantUnmodifiable

`Collections.unmodifiableList()` and the like around what cannot be modified anyway: `List.of()`, `List.copyOf()`, `Collections.emptyList()`, `Collections.singletonList()`, another such wrapper, or `stream.toList()`. The fix removes the wrapper. **Needs types.**

### RedundantComparatorComparing

Comparators that a shorter call makes: `c.thenComparing(Comparator.comparing(f))` is `c.thenComparing(f)`, `Comparator.comparing(Map.Entry::getKey)` is `Map.Entry.comparingByKey()`, and `Collections.max(l, Comparator.reverseOrder())` is `Collections.min(l)`. The fix rewrites it. **Needs types.**

### RedundantFileCreation

`new FileInputStream(new File("a"))`, and the same for the other streams, readers and writers that take a path themselves. The fix passes the path. **Needs types.**

### RedundantJavaTimeOperations

`a.compareTo(b) > 0` on a `LocalDate`, `LocalTime`, `LocalDateTime` or `Instant`, which is `a.isAfter(b)`, and the same for the other comparisons with 0. The fix rewrites it. **Needs types.**

### UseHashCodeMethodInspection

`(int) (x ^ (x >>> 32))`, which is `Long.hashCode(x)`. The fix rewrites it. **Needs types.** **Since Java 8.**

### ExplicitArrayFilling

`for (int i = 0; i < a.length; i++) a[i] = v;` with the same literal, constant or local variable each time, which is `Arrays.fill(a, v)`. The fix rewrites it. **Needs types.**

### ObjectsEqualsCanBeSimplified

`Objects.equals(a, b)` where `a` cannot be `null`: a constant, which has its own `equals()`, or two whole numbers or booleans, which `==` compares. The fix rewrites it. **Needs types.**

### RedundantThrows

A checked exception in a `throws` clause that nothing in the method throws. Only for methods and constructors that nothing outside the package uses and nothing overrides: private ones, those of private classes, and package-private ones that are static or final. The fix removes it from a method that only its file uses, if nothing there catches it. **Needs types.**

### FieldCanBeLocal

A private field that every method assigns before it reads it, so that it never keeps a value from one call to the next and can be a local variable. Fields with an annotation, those of a class with one, `volatile` and `transient` ones, and those that lambdas or inner classes use are left alone. The fix moves a field that one method uses. **Needs types.**

### UnnecessaryToStringCall

`x.toString()` where the conversion happens anyway: in a string concatenation, `append()`, `print()`/`println()` or `String.valueOf()`. The fix removes the call.

### UnnecessaryCallToStringValueOf

`String.valueOf(x)` where the conversion happens anyway: in a string concatenation, `append()` or `print()`/`println()` (not for `char[]`). The fix removes the call. **Needs types.**

### RedundantCast

A cast to the type the expression has already: `(String) name` for a `String name`, and one of `null` that no other overload takes, confirmed by javac: `(String) null`. Casts that choose an overload, a type argument or the type of a lambda are not reported. The fix removes it, and `jpm format` applies it without `linter.quickFix`. **Needs types.**

### SameParameterValue

A parameter that every call in the project passes the same literal or `static final` field, so it could be a constant. Reported from two calls on, for methods that are not `public`. **Project-wide**, as [`UnusedDeclaration`](rules.md#unuseddeclaration): it skips the methods that rule skips, and those a method reference names. **Needs types.**

### UnusedReturnValue

A method whose result no call in the project uses, so it could be `void`. Methods that return an object of their own class, for chains of calls, are left alone. **Project-wide**, as [`UnusedDeclaration`](rules.md#unuseddeclaration), whose exceptions it shares. **Needs types.**

### EmptyMethod

A method that does nothing: an empty one that is called, overrides nothing and that nothing overrides, an empty one that overrides an empty one, or one that only calls the method it overrides with the same arguments. A comment in the body says why and counts as code; methods that a method reference names are meant to do nothing. **Project-wide**, as [`UnusedDeclaration`](rules.md#unuseddeclaration), whose exceptions it shares. **Needs types.**

## performance

Code that does needless work.

### InstantiatingObjectToGetClassObject

`new T().getClass()`, which creates an object only to get `T.class`. The fix uses the class literal.

### BusyWait

`Thread.sleep()` in a loop, which waits by polling; a lock, condition or blocking queue waits for the event.

### MappingBeforeCount

`stream.map(f).count()`: a mapping changes no count, and `count()` may leave it out. The fix removes it. **Needs types.**

### UsingRandomNextDoubleForRandomInteger

`(int) (random.nextDouble() * n)`: `random.nextInt(n)` is faster and spreads the numbers evenly. The fix rewrites it when `n` is an `int`. **Needs types.**

### StringConcatenationInsideStringBufferAppend

`builder.append("a" + b)`, which makes a string only to copy it: `builder.append("a").append(b)` does not. Constants are left alone, as the compiler joins them. The fix rewrites it. **Needs types.**

### ListRemoveInLoop

`for (int i = from; i < to; i++) list.remove(from);`, which moves the rest of the list each time: `list.subList(from, to).clear()` does so once. The fix rewrites it, with a check that there is something to remove. **Needs types.**

### IfStatementMissingBreakInLoop

`for (T x : all) if (x.equals(y)) found = true;`: nothing changes after the first match, so a `break` can follow. The fix adds it. **Needs types.**

### SlowListContainsAll

`list.containsAll(other)`, which goes through the list for each element of the other: a `HashSet` of it does not. Lists written out in place and constants are left alone. The fix makes the set. **Needs types.**

### InnerClassMayBeStatic

An inner class that does not use the object it is created in, which each of its objects still refers to and keeps in memory. Classes with an annotation, such as JUnit's `@Nested`, are left alone. The fix makes a class that only its file uses `static`. **Needs types.**

### SleepWhileHoldingLock

`Thread.sleep()` in a `synchronized` block or method: every other thread that needs the lock waits too. `wait(millis)` releases it.

### DynamicRegexReplaceableByCompiledPattern

`matches`, `replaceAll`, `replaceFirst` or `split` of a `String`, or `Pattern.compile` or `Pattern.matches`, with a constant regular expression in a loop or in a lambda that a stream calls for each element: it is compiled each time. Keep a `Pattern` in a constant. Not reported: `split` by a single character, which needs none. Unlike IntelliJ, code that is not in a loop is not reported. **Needs types.** **Off by default.**

### KeySetIterationMayUseEntrySet

`for (K key : map.keySet())` whose body calls `map.get(key)`: `map.entrySet()` has both, without looking each key up. Not reported if the body changes the map, or calls `get` only under a condition. **Needs types.**

### UrlHashCode

`equals()` or `hashCode()` of a `java.net.URL`, or a hash map or set created with `URL`s as its keys or elements, which calls them: they ask the DNS for the address of the host, and take two hosts at one address for equal. Use `URI`. **Needs types.**

### ObjectCreatedPerCall

An object that is meant to be kept, created for a single call or in a loop: `new Random().nextInt()` (`ThreadLocalRandom.current()`), `new SecureRandom()`, `new ObjectMapper().readValue(...)` and `new Gson().toJson(...)`, which look at each class again, and `HttpClient.newHttpClient().send(...)`, which starts threads and shares no connections. Not reported in `main`, initializers and tests. **Needs types.** **Not in IntelliJ.**

### UnbufferedIo

`read()` or `write(b)` of a single byte in a loop, on a local file stream without a buffer: each one is a call to the operating system. Wrap it in a `BufferedInputStream` or `BufferedOutputStream`, or read many bytes at once. **Needs types.** **Not in IntelliJ.**

### EnumValuesInLoop

`Color.values()[i]` or `Color.values().length` of an enum in a loop: `values()` copies the array each time. Keep it in a variable or constant. **Needs types.** **Not in IntelliJ.**

### QuadraticListAccess

`list.get(i)` of a `LinkedList` in a loop, which walks there from the end of the list each time, and `while (!list.isEmpty()) list.remove(0)` or `removeFirst()` on an `ArrayList`, which moves all other elements each time. The time grows with the square of the size: use an iterator or an `ArrayDeque`. **Needs types.** **Not in IntelliJ.**

### BlockingCallInEventHandler

A call that waits in a Bukkit `@EventHandler`: `Thread.sleep()`, `join()` or `get()` of a `CompletableFuture`, `HttpClient.send()`, `URL.openStream()` or a JDBC statement. Handlers run on the server's main thread, so everybody waits. Handlers of events named `Async...` and methods that ask `isDone()` are not reported. **Needs types.** **Not in IntelliJ.**

### SlowAbstractSetRemoveAll

`set.removeAll(list)`: if the set is not larger than the list, `AbstractSet` calls `list.contains()` for each element of the set, which searches the whole list. `list.forEach(set::remove)` always asks the set. The fix rewrites a statement. **Needs types.**

### UseBulkOperation

`for (T x : from) to.add(x);` or `from.forEach(to::add)`, which is `to.addAll(from)`: it makes room for all elements at once. The fix rewrites it. **Needs types.**

### ManualArrayToCollectionCopy

`for (T x : array) list.add(x);`, which is `Collections.addAll(list, array)`. Arrays of primitives, whose elements are boxed, are not reported. The fix rewrites it in files that import `Collections`. **Needs types.**

### ManualArrayCopy

`for (int i = 0; i < from.length; i++) to[i] = from[i];`, which is `System.arraycopy(from, 0, to, 0, from.length)`. The fix rewrites it. **Needs types.**

### ReplaceInefficientStreamCount

`count()` where less does: `list.stream().count()` is `list.size()`, `stream.filter(p).count() > 0` is `anyMatch(p)`, which stops at the first match, and `== 0` is `noneMatch(p)`. Also `stream.toList().size()` and `collect(Collectors.toList()).size()`, which fill a list only to count it. The fix rewrites the first in a comparison. **Needs types.**

### WrapperTypeMayBePrimitive

A local `Integer`, `Long` or the like that is only given primitive values and only used in arithmetic, comparisons with primitives, conditions and `return`, `Long sum = 0L; for (...) sum += x;`: each new value may be a new object. The fix makes it primitive. **Needs types.**

### MapReplaceableByEnumMap

`new HashMap<>()` whose keys are the constants of an enum: `EnumMap` keeps them in an array, in their order, but takes no `null`. **Needs types.** **Off by default.**

### SetReplaceableByEnumSet

`new HashSet<>()` whose elements are the constants of an enum: `EnumSet` keeps them in an array, in their order, but takes no `null`. **Needs types.** **Off by default.**

### StringEqualsEmptyString

`s.equals("")`, which is `s.isEmpty()`. The fix rewrites it.

### ArraysAsListWithZeroOrOneArgument

`Arrays.asList()` with no argument, which is `Collections.emptyList()`, or with one element (not an array), which is `Collections.singletonList(x)`.

### StringBufferReplaceableByStringBuilder

A local `StringBuffer` that never leaves its method, which needs none of `StringBuffer`'s locking: `StringBuilder` does the same. The fix changes the type.

### RedundantStringFormatCall

`String.format("text")` with no arguments and no format specifiers, which is the text itself. The fix uses the literal.

### StringConcatenationInLoops

A `String` built with `+=` (or `s = s + ...`) in a loop, which copies it each time; a `StringBuilder` does not.

### CharsetObjectCanBeUsed

A standard charset named by a string, `getBytes("UTF-8")`, where `StandardCharsets.UTF_8` can be passed: no lookup, and no `UnsupportedEncodingException`. The fix uses the constant.

### UnnecessaryTemporaryOnConversionToString

`new Integer(x).toString()` or `Integer.valueOf(x).toString()`, which creates an object only to convert it: `Integer.toString(x)`. The fix rewrites it.

### UnnecessaryTemporaryOnConversionFromString

`Integer.valueOf(s).intValue()` or `new Integer(s).intValue()` on a `String`, which is `Integer.parseInt(s)`. Without types, only string literals are recognized. The fix rewrites it.

### BooleanConstructor

`new Boolean(x)`, deprecated for removal: `Boolean.valueOf(x)` returns the shared instances. The fix rewrites it.

### CachedNumberConstructorCall

`new Integer(x)` and the like for `Long`, `Short`, `Byte` and `Character`, deprecated for removal: `valueOf` uses the cache. The fix rewrites it.

### ToArrayCallWithZeroLengthArrayArgument

`c.toArray(new T[c.size()])`, which is slower than `c.toArray(new T[0])` and not safe if `c` changes meanwhile. The fix passes an empty array.

### IOStreamConstructor

`new FileInputStream(...)` or `new FileOutputStream(...)`, which have a finalizer; `Files.newInputStream()` and `Files.newOutputStream()` do not. A stream of a `FileDescriptor` (`FileDescriptor.out`), which `Files` cannot open, is left alone.

### StringConcatenationArgumentToLogCall

A `trace`, `debug` or `info` message built by concatenation, `log.debug("x = " + x)`, which builds the string even when the level is off; `log.debug("x = {}", x)` does not. The same with `String.format` and `formatted`.

### ReplaceAllNonRegex

`s.replaceAll("a, b", "c")` with a pattern that has nothing special to regular expressions: `s.replace("a, b", "c")` does the same without compiling one. The fix rewrites it. **Needs types.**

### StringBufferReplaceableByString

`new StringBuilder().append(a).append(b).toString()` in one expression, which is `a + b`: javac makes faster code of that. The fix rewrites it. **Needs types.**

## style

Code that says what it does in a roundabout way.

### ConditionalBreakInInfiniteLoop

`while (true) { if (c) break; ... }`: the `if` can be the loop's condition, `while (!c)`.

### ForLoopReplaceableByWhile

A `for` loop with a condition but neither initializer nor update, `for (; c; )`, which is a `while` loop. The fix rewrites it.

### SwitchStatementWithTooFewBranches

A `switch` statement with fewer than two `case` labels, which reads better as an `if`.

### DefaultNotLastCaseInSwitch

A `default` that is not the last branch of its `switch`.

### CodeBlock2Expr

A lambda whose block body is a single `return x;` or expression statement, which can be the expression alone: `x -> { return f(x); }` is `x -> f(x)`. The fix rewrites it.

### CStyleArrayDeclaration

Array brackets after the name, `int a[]` or `int f()[]`, instead of after the type, `int[] a`. The fix moves them.

### LongLiteralsEndingWithLowercaseL

A `long` literal ending in a lowercase `l`, which looks like `1`. The fix makes it `L`.

### ProtectedMemberInFinalClass

A `protected` field or method in a `final` class that extends nothing, which no subclass can use: it is package-private in effect.

### NewClassNamingConvention

A class, interface, enum, record or annotation whose name is not UpperCamelCase (`[A-Z][A-Za-z\d]*`).

### FieldMayBeFinal

A `private` field that is never assigned after it is initialized: in its declaration, or once at the top of every constructor (static fields: in a static initializer). It can be `final`.

### OptionalUsedAsFieldOrParameterType

A field or method parameter of type `Optional`, which is meant for return values only.

### ManualMinMaxCalculation

`a > b ? a : b` and the like, which is `Math.max(a, b)` or `Math.min(a, b)`.

### TrivialStringConcatenation

Concatenation with the empty string to convert a value, `"" + x`; `String.valueOf(x)` says so.

### RedundantClassCall

`T.class.isInstance(x)` and `T.class.cast(x)` on a class literal, which are `x instanceof T` and `(T) x`. The fix rewrites them.

### ThrowablePrintStackTrace

`e.printStackTrace()`, which writes to standard error instead of a log.

### ThrowablePrintedToSystemOut

An exception printed with `System.out.println(e)` or `System.err.println(e)`, which loses its stack trace. Without types, only `catch` parameters are recognized.

### AccessStaticViaInstance

A static field or method used through an instance, `obj.staticMethod()`, which reads as if it depended on `obj`. The fix uses the class. **Needs types.**

### StaticMethodReferencedViaSubclass

`Child.create()` for a static method that `Parent` declares. The fix names the class that has it. **Needs types.**

### StaticFieldReferencedViaSubclass

`Child.MAX` for a static field that `Parent` declares. The fix names the class that has it. **Needs types.**

### InnerClassReferencedViaSubclass

`Child.Entry` for a nested class that `Parent` declares. The fix names the class that has it. **Needs types.**

### BigDecimalLegacyMethod

`BigDecimal.divide()` and `setScale()` with a number for the rounding mode, such as `BigDecimal.ROUND_UP`. The fix passes the `RoundingMode`. **Needs types.**

### Java8MapForEach

`map.entrySet().forEach(e -> ...)` where the lambda only takes the key and the value from the entry: `map.forEach((key, value) -> ...)` has them at once. The fix rewrites it. **Needs types.** **Since Java 8.**

### AnonymousHasLambdaAlternative

An anonymous `ThreadLocal` that only has an `initialValue()`, which is `ThreadLocal.withInitial(() -> ...)`, and an anonymous `Thread` that only has a `run()`, which is `new Thread(() -> ...)`. The fix rewrites it. **Needs types.** **Since Java 8.**

### ReplaceNullCheck

`x == null ? "none" : x`, which is `Objects.requireNonNullElse(x, "none")`. As in IntelliJ, only reported where that is shorter, and only for a constant, which is not `null`. The fix rewrites it. **Needs types.** **Since Java 9.**

### SizeReplaceableByIsEmpty

`x.size() == 0` or `x.length() > 0` and the like, which `x.isEmpty()` says directly. With types, any collection, map or string; without, `size()` of a variable that the file declares as a collection or map of the JDK. The fix rewrites it.

### IndexOfReplaceableByContains

`s.indexOf(x) != -1`, `>= 0`, `== -1` or `< 0`, which is `s.contains(x)` or its negation, for a string or list argument (not a `char`). Without types, calls with a string literal argument. The fix rewrites it.

### UnnecessaryStringEscape

An escape that is not needed: `\'` in a string, `\"` in a `char` literal or in a text block (unless it breaks up `"""`). The fix removes the backslash.

### UnnecessaryUnicodeEscape

A `\uXXXX` escape for a printable ASCII character in a literal, `\u0041` for `A`. The fix writes the character.

### SystemGetProperty

`System.getProperty()` of a property the library gives directly: `line.separator` is `System.lineSeparator()`, `file.separator` and `path.separator` are `File.separator` and `File.pathSeparator`. The fix uses them.

### PatternVariableCanBeUsed

`if (o instanceof String) { String s = (String) o; ... }`, where `s` can be a pattern variable: `if (o instanceof String s)`. Only when `o` is a name that the `if` never assigns, the cast is to the same type as the test, and no other variable in the method has the name. The fix moves the name into the test and deletes the declaration. **Since Java 16.**

### EnhancedSwitchMigration

A `switch` statement with `case ...:` labels whose cases all return a value, or all assign one variable and `break`, and that has a `default`: it can be a `switch` expression with `->` cases, `return switch (x) { case A -> 1; default -> 2; };`. Cases that only `throw` are kept as they are; cases that fall through, have more statements, patterns or guards, and switches with comments are left alone. The fix rewrites it. **Since Java 14.**

### ForCanBeForeach

`for (int i = 0; i < a.length; i++)` whose body only reads `a[i]` (or, with types, a `List`'s `list.get(i)`), never assigns `i`, `a` or an element of `a`, and does not use `i` otherwise: an enhanced `for`, `for (T x : a)`. The fix rewrites the loop.

### Convert2Diamond

`new ArrayList<String>()` where the diamond, `new ArrayList<>()`, infers the same type arguments. With types, javac confirms it for any `new` with type arguments, and that it calls the same constructor; without, only a variable's initializer that names the variable's own type with the same arguments, with a fix if nothing is passed to the constructor. The fix replaces the arguments with `<>`, and `jpm format` applies it without `linter.quickFix`. **Since Java 7.**

### Convert2Lambda

An anonymous class of a functional interface whose only member is the method it implements, and whose body does not use `this`, `super` or the members of the class it would no longer be in: a lambda. javac confirms that the lambda has the same type and that a call it is passed to calls the same method. The fix rewrites it. **Needs types.** **Since Java 8.**

### Convert2MethodRef

A lambda that only calls one method or constructor with its parameters, in order: a method reference, `x -> foo(x)` as `this::foo`, `s -> s.trim()` as `String::trim`, `() -> new A()` as `A::new`. Only when the receiver is `this`, `super`, a type or a local variable, so that nothing is evaluated earlier than before, and javac confirms that the reference has the lambda's type. The fix rewrites it. **Needs types.** **Since Java 8.**

### TextBlockMigration

A concatenation of three or more string literals, each but the last ending in `\n`, with no other line break: a text block reads better. The fix writes the text block, escaping what needs it, such as trailing spaces as `\s`. **Since Java 15.**

### UseCompareMethod

`a < b ? -1 : a > b ? 1 : 0`, in any order, for two integers or characters: `Integer.compare(a, b)`, or `Long.compare(a, b)`. Not for `float` and `double`, where `NaN` makes a difference. The fix rewrites it. **Needs types.** **Since Java 7.**

### TryFinallyCanBeTryWithResources

`X x = open(); try { ... } finally { x.close(); }`, which is `try (X x = open()) { ... }`: that also keeps the exception of the body if `close()` throws another. Reported if the declaration is right before the `try`, `x` is not used after it, the `finally` does nothing else and there is no `catch`, which would then also catch what `open()` throws. The fix rewrites it. **Needs types.** **Since Java 7.**

### Java8MapApi

`map.containsKey(k) ? map.get(k) : other`, which is `map.getOrDefault(k, other)` if `other` is a name or a literal; and `V v = map.get(k); if (v == null) { v = new V(); map.put(k, v); }`, which is `V v = map.computeIfAbsent(k, x -> new V())`. `if (!map.containsKey(k)) map.put(k, v)` is not reported: `putIfAbsent` also replaces a `null`. The fix rewrites it. **Needs types.** **Since Java 8.**

### Java8CollectionRemoveIf

A loop over a collection's iterator that only removes the elements a condition holds for: `collection.removeIf(x -> condition)`. The fix rewrites it. **Needs types.** **Since Java 8.**

### Java8ListReplaceAll

`for (int i = 0; i < list.size(); i++) list.set(i, f(list.get(i)));`, which is `list.replaceAll(x -> f(x))`, if the index and the list are used for nothing else. The fix rewrites it. **Needs types.** **Since Java 8.**

### SimplifyStreamApiCallChains

Calls on a stream that a shorter chain does: `list.stream().forEach(f)` (`list.forEach(f)`), `filter(p).findFirst().isPresent()` (`anyMatch(p)`), `!s.anyMatch(p)` (`s.noneMatch(p)`), `collect(Collectors.counting())` (`count()`), `list.stream().toArray()` (`list.toArray()`), `Arrays.asList(a, b).stream()` and `List.of(a, b).stream()` (`Stream.of(a, b)`, which unlike `List.of` also takes `null`). The fix rewrites it. **Needs types.** **Since Java 8.**

### SimplifyOptionalCallChains

Calls on an `Optional` that a shorter one does: `!o.isPresent()` (`o.isEmpty()`), `!o.isEmpty()` (`o.isPresent()`) and `o.orElseGet(() -> null)` (`o.orElse(null)`). The fix rewrites it. **Needs types.** **Since Java 11.**

### ComparatorCombinators

A comparator `(a, b) -> a.f().compareTo(b.f())`, which is `Comparator.comparing(T::f)`, or `(a, b) -> Integer.compare(a.f(), b.f())`, which is `Comparator.comparingInt(T::f)` (and the same for `Long` and `Double`). The fix rewrites it. **Needs types.** **Since Java 8.**

### Java9CollectionFactory

`Collections.unmodifiableList(Arrays.asList(1, 2))`, which is `List.of(1, 2)`, and `Collections.unmodifiableSet(new HashSet<>(Arrays.asList(1, 2)))`, which is `Set.of(1, 2)`. Only for literals, constants and enum constants, since `List.of` and `Set.of` take no `null`, and for a set only if they differ, since `Set.of` throws for duplicates. The fix rewrites it. **Needs types.** **Since Java 9.**

### StringRepeatCanBeUsed

`for (int i = 0; i < n; i++) builder.append(" ");`, which is `builder.append(" ".repeat(n))`. The fix rewrites it, with `Math.max(0, n)` if `n` may be negative: `repeat` throws then. **Needs types.** **Since Java 11.**

### ReadWriteStringCanBeUsed

`new String(Files.readAllBytes(path), charset)`, which is `Files.readString(path, charset)`, and `Files.write(path, text.getBytes(charset))`, which is `Files.writeString(path, text, charset)`; without the charset if it is `UTF_8`. Unlike the longer ones, they throw if the file or the text is not valid in that charset. The fix rewrites it. **Needs types.** **Since Java 11.**

### DeconstructionCanBeUsed

`if (o instanceof Point p) { int x = p.x(); int y = p.y(); ... }` for a record, whose components can be variables of a record pattern: `if (o instanceof Point(int x, int y))`. Only if the block starts with a variable for each component and `p` is used for nothing else. The fix rewrites it. **Needs types.** **Since Java 21.**

### MisorderedAssertEqualsArguments

`assertEquals(actual, CONSTANT)` with the constant second: JUnit takes the expected value first, so failure messages come out backwards. TestNG, which takes it second, is recognized by its imports.

### SimplifiableAssertion

An assertion a more specific one says better: `assertTrue(a.equals(b))` is `assertEquals`, `assertTrue(!x)` is `assertFalse(x)`, `assertTrue(x == null)` is `assertNull(x)`, `assertEquals(true, x)` is `assertTrue(x)`. The fix rewrites it.

### Java8ListSort

`Collections.sort(list, comparator)`, which is `list.sort(comparator)`, and `Collections.sort(list)`, which is `list.sort(null)`. The fix rewrites it. **Needs types.** **Since Java 8.**

### DanglingJavadoc

A Javadoc comment (`/** ... */`) that documents nothing: not right before a class, member, initializer, package or module declaration (other comments may come between). Javadoc ignores it; a block comment `/* ... */` says what is meant.

### JavadocDeclaration

A Javadoc tag that does not match its declaration: `@param` for a parameter or type parameter that does not exist, a duplicate `@param`, or `@return` on a `void` method or constructor.

### CommentedOutCode

Two or more lines of comments that are Java code: statements, members or a class that compile. Version control keeps old code; a comment should say why.
