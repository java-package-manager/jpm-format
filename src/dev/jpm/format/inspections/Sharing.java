package dev.jpm.format.inspections;

import com.sun.source.tree.ArrayAccessTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.BlockTree;
import com.sun.source.tree.CatchTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompoundAssignmentTree;
import com.sun.source.tree.DoWhileLoopTree;
import com.sun.source.tree.EnhancedForLoopTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.IfTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.StatementTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.tree.UnionTypeTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.tree.WhileLoopTree;
import com.sun.source.util.TreePath;
import dev.jpm.format.api.Severity;

import javax.lang.model.element.Element;
import javax.lang.model.element.Modifier;
import javax.lang.model.type.TypeMirror;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Inspections of state that several threads share, or that code changes while it is in use.
 */
final class Sharing {
    private static final String CONCURRENT_MAP = "java.util.concurrent.ConcurrentMap";

    private Sharing() {
    }

    static List<Inspection> all() {
        return List.of(
                new AccessToNonThreadSafeStaticFieldFromInstance(),
                new CheckThenActOnConcurrentMap(),
                new NonAtomicUpdateOfAtomic(),
                new IterationOverSynchronizedCollection(),
                new UnsafeParallelStreamUpdate(),
                new SharedThreadLocalRandom(),
                new VolatileArrayField(),
                new WhileLoopSpinsOnField(),
                new MapModifiedInCompute(),
                new SwallowedInterruptedException(),
                new ThreadLocalNotStaticFinal()
        );
    }

    static final class AccessToNonThreadSafeStaticFieldFromInstance extends Inspection {
        private static final List<String> UNSAFE = List.of(
                "java.text.DateFormat",
                "java.text.NumberFormat",
                "java.text.MessageFormat",
                "java.util.Calendar",
                "java.util.regex.Matcher",
                "java.security.MessageDigest",
                "java.security.Signature",
                "javax.crypto.Cipher",
                "javax.crypto.Mac",
                "javax.xml.parsers.DocumentBuilder"
        );

        AccessToNonThreadSafeStaticFieldFromInstance() {
            super(
                    "AccessToNonThreadSafeStaticFieldFromInstance",
                    "suspicious",
                    Types.REQUIRED,
                    "A static `SimpleDateFormat`, `DecimalFormat`, `Calendar`, `Matcher`, `MessageDigest`, `Cipher` or "
                            + "the like used without a lock: they keep state while they work, so two threads get each "
                            + "other's results. Use `DateTimeFormatter`, a `ThreadLocal` or a new object. Reported at "
                            + "the first such use of a field."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions(
                    "DateFormat",
                    "DecimalFormat",
                    "NumberFormat",
                    "MessageFormat",
                    "Calendar",
                    "Matcher",
                    "MessageDigest",
                    "Signature",
                    "Cipher",
                    "Mac",
                    "DocumentBuilder"
            ))
                return;
            Set<Element> seen = new HashSet<>();
            new Visitor(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    Element e = Scan.receiver(m) == null ? null : s.element(Scan.strip(Scan.receiver(m)));
                    if (Where.isField(e)
                            && e.getModifiers().contains(Modifier.STATIC)
                            && !seen.contains(e)
                            && UNSAFE.stream().anyMatch(t -> s.isA(e.asType(), t))
                            && runs(getCurrentPath())
                            && !Scan.name(m).equals("clone")
                            && !Where.locked(getCurrentPath())) {
                        seen.add(e);
                        s.report(
                                Scan.receiver(m),
                                "Static field '" + e.getSimpleName() + "' is a '" + Calls.shown(e.asType())
                                        + "', which is not thread-safe, and used here without a lock"
                        );
                    }
                    return super.visitMethodInvocation(m, v);
                }

                /**
                 * True if {@code path} is not in what runs once, when the class is loaded.
                 */
                private boolean runs(TreePath path) {
                    for (TreePath p = path; p != null; p = p.getParentPath()) {
                        if (p.getLeaf() instanceof MethodTree || p.getLeaf() instanceof LambdaExpressionTree)
                            return true;
                        if (p.getLeaf() instanceof ClassTree) return false;
                    }
                    return false;
                }
            }.run();
        }
    }

    static final class CheckThenActOnConcurrentMap extends Inspection {
        /**
         * That {@code map} has no value for {@code key}, or that it has one if not {@code absent}.
         */
        private record Test(ExpressionTree map, ExpressionTree key, boolean absent) {
        }

        CheckThenActOnConcurrentMap() {
            super(
                    "CheckThenActOnConcurrentMap",
                    "suspicious",
                    Types.REQUIRED,
                    "A `ConcurrentMap` in a field that is read and then changed in a second step: `if "
                            + "(!map.containsKey(k)) map.put(k, v)`, the same with `map.get(k) == null`, or "
                            + "`map.put(k, map.get(k) + 1)`. Another thread may change it in between, and one of the "
                            + "two values is lost. `putIfAbsent`, `computeIfAbsent`, `compute` and `merge` do both at "
                            + "once. Code that holds a lock is not reported."
            );
        }

        @Override
        public boolean own() {
            return true;
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("Concurrent")) return;
            Set<Tree> reported = new HashSet<>();
            new Visitor(s) {
                @Override
                public Void visitBlock(BlockTree b, Void v) {
                    List<? extends StatementTree> all = b.getStatements();
                    for (int k = 0; k + 1 < all.size(); k++) {
                        if (all.get(k) instanceof VariableTree x
                                && all.get(k + 1) instanceof IfTree i
                                && isNull(i.getCondition()) instanceof IdentifierTree n
                                && n.getName().equals(x.getName())
                                && Scan.strip(x.getInitializer()) instanceof MethodInvocationTree m
                                && Scan.calls(m, "get", 1))
                            check(
                                    x.getInitializer(),
                                    new Test(Scan.receiver(m), m.getArguments().getFirst(), true),
                                    i.getThenStatement()
                            );
                        if (all.get(k) instanceof IfTree i
                                && i.getElseStatement() == null
                                && Flow.jumps(i.getThenStatement())
                                && test(i.getCondition()) instanceof Test t
                                && !t.absent())
                            check(i.getCondition(), t, all.get(k + 1));
                    }
                    return super.visitBlock(b, v);
                }

                @Override
                public Void visitIf(IfTree i, Void v) {
                    Test t = test(i.getCondition());
                    if (t != null) check(i.getCondition(), t, t.absent() ? i.getThenStatement() : i.getElseStatement());
                    return super.visitIf(i, v);
                }

                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (Scan.calls(m, "put", 2) && Scan.receiver(m) != null) {
                        ExpressionTree map = Scan.receiver(m), key = m.getArguments().getFirst();
                        if (Flow.contains(m.getArguments().get(1), t -> reads(t, map, key))
                                && !reported.contains(m)
                                && isShared(map, key))
                            s.report(
                                    m,
                                    "'" + s.text(map)
                                            + "' may change between 'get()' and 'put()': use 'merge()' or 'compute()'"
                            );
                    }
                    return super.visitMethodInvocation(m, v);
                }

                private boolean reads(Tree t, ExpressionTree map, ExpressionTree key) {
                    return (Scan.calls(t, "get", 1) || Scan.calls(t, "getOrDefault", 2))
                            && t instanceof MethodInvocationTree m
                            && Scan.same(Scan.receiver(m), map)
                            && Scan.same(m.getArguments().getFirst(), key);
                }

                private void check(ExpressionTree at, Test test, StatementTree then) {
                    if (then == null || test.map() == null) return;
                    Tree[] put = {null};
                    if (!Flow.contains(then, t -> {
                        boolean is = Scan.calls(t, "put", 2)
                                && t instanceof MethodInvocationTree m
                                && Scan.same(Scan.receiver(m), test.map())
                                && Scan.same(m.getArguments().getFirst(), test.key());
                        if (is) put[0] = t;
                        return is;
                    })
                            || !isShared(test.map(), test.key()))
                        return;
                    reported.add(put[0]);
                    s.report(
                            Scan.strip(at),
                            "Another thread may put the key into '" + s.text(test.map())
                                    + "' between this check and 'put()': use 'computeIfAbsent()' or 'putIfAbsent()'"
                    );
                }

                private boolean isShared(ExpressionTree map, ExpressionTree key) {
                    return Scan.pure(key)
                            && Where.isField(s.element(Scan.strip(map)))
                            && Where.holds(s, getCurrentPath(), map, CONCURRENT_MAP)
                            && !Where.locked(getCurrentPath());
                }

                private Test test(ExpressionTree condition) {
                    ExpressionTree c = Scan.strip(condition);
                    boolean not = c instanceof UnaryTree u && u.getKind() == Tree.Kind.LOGICAL_COMPLEMENT;
                    if (not) c = Scan.strip(((UnaryTree) c).getExpression());
                    if (Scan.calls(c, "containsKey", 1) && c instanceof MethodInvocationTree m)
                        return new Test(Scan.receiver(m), m.getArguments().getFirst(), not);
                    if (!not && isNull(c) instanceof MethodInvocationTree m && Scan.calls(m, "get", 1))
                        return new Test(Scan.receiver(m), m.getArguments().getFirst(), true);
                    return null;
                }

                /**
                 * {@code x} of {@code x == null}, or null for another condition.
                 */
                private ExpressionTree isNull(ExpressionTree condition) {
                    return Scan.strip(condition) instanceof BinaryTree b
                            && b.getKind() == Tree.Kind.EQUAL_TO
                            && Scan.isNull(b.getRightOperand())
                            ? Scan.strip(b.getLeftOperand())
                            : null;
                }
            }.run();
        }
    }

    static final class NonAtomicUpdateOfAtomic extends Inspection {
        NonAtomicUpdateOfAtomic() {
            super(
                    "NonAtomicUpdateOfAtomic",
                    "suspicious",
                    Types.REQUIRED,
                    "`count.set(count.get() + 1)` on an `AtomicInteger`, `AtomicReference` or the like in a field, and "
                            + "`if (!done.get()) { done.set(true); ... }`: another thread may change it between the "
                            + "two calls. `incrementAndGet`, `updateAndGet` and `compareAndSet` do both at once. Code "
                            + "that holds a lock is not reported."
            );
        }

        @Override
        public boolean own() {
            return true;
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("Atomic")) return;
            new Visitor(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (Scan.calls(m, "set", 1)
                            && Scan.receiver(m) != null
                            && Flow.contains(m.getArguments().getFirst(), t -> reads(t, Scan.receiver(m)))
                            && isShared(Scan.receiver(m)))
                        report(m, Scan.receiver(m), "'updateAndGet()'");
                    return super.visitMethodInvocation(m, v);
                }

                @Override
                public Void visitIf(IfTree i, Void v) {
                    ExpressionTree c = Scan.strip(i.getCondition());
                    boolean not = c instanceof UnaryTree u && u.getKind() == Tree.Kind.LOGICAL_COMPLEMENT;
                    if (not) c = Scan.strip(((UnaryTree) c).getExpression());
                    List<? extends StatementTree> then = Scan.statements(i.getThenStatement());
                    if (Scan.calls(c, "get", 0)
                            && !then.isEmpty()
                            && Scan.expression(then.getFirst()) instanceof MethodInvocationTree set
                            && Scan.calls(set, "set", 1)
                            && Boolean.valueOf(not).equals(Scan.bool(set.getArguments().getFirst()))
                            && reads(c, Scan.receiver(set))
                            && isShared(Scan.receiver(set)))
                        report(c, Scan.receiver(set), "'compareAndSet()'");
                    return super.visitIf(i, v);
                }

                private void report(Tree at, ExpressionTree atomic, String instead) {
                    s.report(at, "'" + s.text(atomic) + "' may change between 'get()' and 'set()': use " + instead);
                }

                private boolean reads(Tree t, ExpressionTree atomic) {
                    return Scan.calls(t, "get", 0)
                            && t instanceof MethodInvocationTree m
                            && Scan.receiver(m) != null
                            && atomic != null
                            && Scan.same(Scan.receiver(m), atomic);
                }

                private boolean isShared(ExpressionTree atomic) {
                    TypeMirror t = s.type(atomic);
                    return t != null
                            && s.typeUtils().erasure(t).toString().startsWith("java.util.concurrent.atomic.Atomic")
                            && Where.isField(s.element(Scan.strip(atomic)))
                            && !Where.locked(getCurrentPath());
                }
            }.run();
        }
    }

    static final class IterationOverSynchronizedCollection extends Inspection {
        private static final Set<String> VIEWS = Set.of("entrySet", "keySet", "values");
        private static final Set<String> ITERATING = Set.of("iterator", "listIterator", "parallelStream", "stream");

        IterationOverSynchronizedCollection() {
            super(
                    "IterationOverSynchronizedCollection",
                    "suspicious",
                    Types.REQUIRED,
                    "A loop over, or a stream of, a field declared with `Collections.synchronizedList(...)` or the "
                            + "like, outside `synchronized`: only single calls are locked, so an update from another "
                            + "thread makes it fail with a `ConcurrentModificationException`."
            );
        }

        @Override
        public boolean own() {
            return true;
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions(
                    "synchronizedCollection",
                    "synchronizedList",
                    "synchronizedMap",
                    "synchronizedNavigable",
                    "synchronizedSet",
                    "synchronizedSorted"
            ))
                return;
            new Visitor(s) {
                @Override
                public Void visitEnhancedForLoop(EnhancedForLoopTree f, Void v) {
                    check(f.getExpression());
                    return super.visitEnhancedForLoop(f, v);
                }

                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (m.getArguments().isEmpty() && ITERATING.contains(Scan.name(m)) && Scan.receiver(m) != null)
                        check(Scan.receiver(m));
                    return super.visitMethodInvocation(m, v);
                }

                private void check(ExpressionTree e) {
                    ExpressionTree x = Scan.strip(e);
                    if (x instanceof MethodInvocationTree view
                            && VIEWS.contains(Scan.name(view))
                            && Scan.receiver(view) != null)
                        x = Scan.strip(Scan.receiver(view));
                    if (Where.isField(s.element(x))
                            && Where.origin(s, getCurrentPath(), x) instanceof MethodInvocationTree from
                            && Scan.name(from).startsWith("synchronized")
                            && Calls.in(Calls.method(s, from), "java.util.Collections")
                            && !Where.locked(getCurrentPath()))
                        s.report(e, "Iterating over '" + s.text(x) + "' without 'synchronized (" + s.text(x) + ")'");
                }
            }.run();
        }
    }

    static final class UnsafeParallelStreamUpdate extends Inspection {
        private static final Set<String> UNSAFE = Set.of(
                "ArrayDeque",
                "ArrayList",
                "HashMap",
                "HashSet",
                "LinkedHashMap",
                "LinkedHashSet",
                "LinkedList",
                "PriorityQueue",
                "StringBuilder",
                "TreeMap",
                "TreeSet"
        );
        private static final Set<String> UPDATES = Set.of(
                "add",
                "addAll",
                "addFirst",
                "addLast",
                "append",
                "clear",
                "computeIfAbsent",
                "computeIfPresent",
                "compute",
                "merge",
                "put",
                "putAll",
                "putIfAbsent",
                "remove"
        );

        UnsafeParallelStreamUpdate() {
            super(
                    "UnsafeParallelStreamUpdate",
                    "correctness",
                    Types.REQUIRED,
                    "An `ArrayList`, `HashMap`, `StringBuilder` or the like that a lambda of a parallel stream "
                            + "changes, `parallelStream().forEach(list::add)`: several threads do so at once, which "
                            + "loses elements or fails. Use `collect` or `toList()`."
            );
        }

        @Override
        public boolean own() {
            return true;
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("parallel")) return;
            new Visitor(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (m.getArguments().size() == 1
                            && Scan.receiver(m) != null
                            && s.isA(Scan.receiver(m), "java.util.stream.BaseStream")
                            && isParallel(Scan.receiver(m)))
                        check(Scan.strip(m.getArguments().getFirst()));
                    return super.visitMethodInvocation(m, v);
                }

                private boolean isParallel(ExpressionTree chain) {
                    boolean parallel = false;
                    for (ExpressionTree e = Scan.strip(chain);
                         e instanceof MethodInvocationTree m;
                         e = Scan.strip(Scan.receiver(m))) {
                        if (Scan.calls(m, "sequential", 0)) return false;
                        parallel |= Scan.calls(m, "parallelStream", 0) || Scan.calls(m, "parallel", 0);
                    }
                    return parallel;
                }

                private void check(ExpressionTree function) {
                    if (function instanceof MemberReferenceTree r
                            && UPDATES.contains(r.getName().toString())
                            && isUnsafe(r.getQualifierExpression(), function))
                        report(r, r.getQualifierExpression());
                    if (function instanceof LambdaExpressionTree l)
                        Flow.contains(l.getBody(), t -> {
                            if (!(t instanceof MethodInvocationTree m)
                                    || !UPDATES.contains(Scan.name(m))
                                    || Scan.receiver(m) == null
                                    || !isUnsafe(Scan.receiver(m), function))
                                return false;
                            report(m, Scan.receiver(m));
                            return true;
                        });
                }

                private boolean isUnsafe(ExpressionTree on, ExpressionTree function) {
                    VariableTree x = Where.declaration(s, getCurrentPath(), on);
                    return x != null
                            && Scan.strip(x.getInitializer()) instanceof ExpressionTree from
                            && from.getKind() == Tree.Kind.NEW_CLASS
                            && s.type(from) instanceof TypeMirror t
                            && s.typeUtils().asElement(t) instanceof Element e
                            && UNSAFE.contains(e.getSimpleName().toString())
                            && !Flow.contains(function, n -> n == x)
                            && !Flow.contains(
                                    function,
                                    n -> n.getKind() == Tree.Kind.SYNCHRONIZED || Scan.calls(n, "lock", 0)
                            );
                }

                private void report(Tree at, ExpressionTree on) {
                    s.report(
                            at,
                            "'" + s.text(on) + "' is not thread-safe, and the threads of a parallel stream change it"
                    );
                }
            }.run();
        }
    }

    static final class SharedThreadLocalRandom extends Inspection {
        SharedThreadLocalRandom() {
            super(
                    "SharedThreadLocalRandom",
                    "correctness",
                    Types.REQUIRED,
                    "`ThreadLocalRandom.current()` kept in a field: only the thread that called it is seeded, and "
                            + "others may all get the same numbers. Call `current()` where a number is needed."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("ThreadLocalRandom")) return;
            new Visitor(s) {
                @Override
                public Void visitVariable(VariableTree x, Void v) {
                    if (Where.isField(s.element(getCurrentPath()))) check(x.getInitializer());
                    return super.visitVariable(x, v);
                }

                @Override
                public Void visitAssignment(AssignmentTree a, Void v) {
                    if (Where.isField(s.element(Scan.strip(a.getVariable())))) check(a.getExpression());
                    return super.visitAssignment(a, v);
                }

                private void check(ExpressionTree e) {
                    if (Scan.callsStatic(Scan.strip(e), "ThreadLocalRandom", "current"))
                        s.report(
                                e,
                                "'ThreadLocalRandom.current()' is for the thread that calls it: do not keep it in a "
                                        + "field"
                        );
                }
            }.run();
        }
    }

    static final class VolatileArrayField extends Inspection {
        VolatileArrayField() {
            super(
                    "VolatileArrayField",
                    "suspicious",
                    Types.REQUIRED,
                    "An element assigned through a `volatile` array field, `flags[i] = true`: only the field is "
                            + "volatile, not its elements, so other threads may never see it. Use an "
                            + "`AtomicIntegerArray` or `AtomicReferenceArray`. Unlike IntelliJ, a field whose elements "
                            + "are not assigned is not reported, nor is code that holds a lock."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("volatile")) return;
            new Visitor(s) {
                @Override
                public Void visitAssignment(AssignmentTree a, Void v) {
                    check(a.getVariable());
                    return super.visitAssignment(a, v);
                }

                @Override
                public Void visitCompoundAssignment(CompoundAssignmentTree a, Void v) {
                    check(a.getVariable());
                    return super.visitCompoundAssignment(a, v);
                }

                @Override
                public Void visitUnary(UnaryTree u, Void v) {
                    switch (u.getKind()) {
                        case PREFIX_INCREMENT, PREFIX_DECREMENT, POSTFIX_INCREMENT, POSTFIX_DECREMENT -> check(
                                u.getExpression()
                        );
                        default -> {
                        }
                    }
                    return super.visitUnary(u, v);
                }

                private void check(ExpressionTree target) {
                    if (Scan.strip(target) instanceof ArrayAccessTree a
                            && s.element(Scan.strip(a.getExpression())) instanceof Element e
                            && Where.isField(e)
                            && e.getModifiers().contains(Modifier.VOLATILE)
                            && !Where.locked(getCurrentPath()))
                        s.report(
                                a,
                                "Only the field '" + e.getSimpleName() + "' is volatile, not the elements of its array"
                        );
                }
            }.run();
        }
    }

    static final class WhileLoopSpinsOnField extends Inspection {
        WhileLoopSpinsOnField() {
            super(
                    "WhileLoopSpinsOnField",
                    "correctness",
                    Types.REQUIRED,
                    "`while (!done);`, with nothing or only `Thread.onSpinWait()` or `Thread.yield()` in the loop, on "
                            + "a field that is not `volatile`: the JVM may read it once and then loop forever."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("while")) return;
            new Visitor(s) {
                @Override
                public Void visitWhileLoop(WhileLoopTree w, Void v) {
                    check(w.getCondition(), w.getStatement());
                    return super.visitWhileLoop(w, v);
                }

                @Override
                public Void visitDoWhileLoop(DoWhileLoopTree w, Void v) {
                    check(w.getCondition(), w.getStatement());
                    return super.visitDoWhileLoop(w, v);
                }

                private void check(ExpressionTree condition, StatementTree body) {
                    if (!Scan.statements(body).stream().allMatch(this::isIdle)) return;
                    Element field = field(condition);
                    if (field != null && !Where.locked(getCurrentPath()))
                        s.report(
                                Scan.strip(condition),
                                "The loop may never see a change of '" + field.getSimpleName()
                                        + "', which is not volatile"
                        );
                }

                private boolean isIdle(StatementTree t) {
                    return t.getKind() == Tree.Kind.EMPTY_STATEMENT
                            || Scan.callsStatic(Scan.expression(t), "Thread", "onSpinWait")
                            || Scan.callsStatic(Scan.expression(t), "Thread", "yield");
                }

                /**
                 * The plain field that {@code e} depends on, if it depends on nothing else, or null.
                 */
                private Element field(ExpressionTree e) {
                    return switch (Scan.strip(e)) {
                        case UnaryTree u when u.getKind() == Tree.Kind.LOGICAL_COMPLEMENT -> field(u.getExpression());
                        case BinaryTree b when Scan.strip(b.getRightOperand()) instanceof LiteralTree -> field(
                                b.getLeftOperand()
                        );
                        case IdentifierTree i -> plain(s.element(i));
                        case MemberSelectTree m when m.getExpression().toString().equals("this") -> plain(s.element(m));
                        default -> null;
                    };
                }

                private Element plain(Element e) {
                    return Where.isField(e)
                            && !e.getModifiers().contains(Modifier.VOLATILE)
                            && !e.getModifiers().contains(Modifier.FINAL)
                            ? e
                            : null;
                }
            }.run();
        }
    }

    static final class MapModifiedInCompute extends Inspection {
        private static final Set<String> COMPUTING = Set.of("compute", "computeIfAbsent", "computeIfPresent", "merge");
        private static final Set<String> CHANGES = Set.of(
                "clear",
                "compute",
                "computeIfAbsent",
                "computeIfPresent",
                "merge",
                "put",
                "putAll",
                "putIfAbsent",
                "remove"
        );

        MapModifiedInCompute() {
            super(
                    "MapModifiedInCompute",
                    "correctness",
                    Types.REQUIRED,
                    "A `HashMap` or `ConcurrentHashMap` that is changed by the function given to its own "
                            + "`computeIfAbsent`, `compute` or `merge`, also by calling the method again, as in a "
                            + "recursive method with a cache. A `HashMap` throws a `ConcurrentModificationException`; "
                            + "a `ConcurrentHashMap` throws or never returns."
            );
        }

        @Override
        public boolean own() {
            return true;
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions(".compute", ".merge(")) return;
            new Visitor(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (COMPUTING.contains(Scan.name(m))
                            && Scan.receiver(m) != null
                            && !m.getArguments().isEmpty()
                            && Scan.strip(m.getArguments().getLast()) instanceof LambdaExpressionTree l
                            && s.element(Scan.strip(Scan.receiver(m))) instanceof Element map
                            && (Where.isField(map) || Contents.isLocal(map))
                            && isHash(Scan.receiver(m)))
                        Flow.contains(l.getBody(), t -> check(t, map));
                    return super.visitMethodInvocation(m, v);
                }

                private boolean isHash(ExpressionTree on) {
                    return Where.holds(s, getCurrentPath(), on, "java.util.HashMap")
                            || Where.holds(s, getCurrentPath(), on, "java.util.concurrent.ConcurrentHashMap");
                }

                private boolean check(Tree t, Element map) {
                    if (!(t instanceof MethodInvocationTree m)) return false;
                    ExpressionTree on = Scan.receiver(m);
                    boolean change = CHANGES.contains(Scan.name(m))
                            && on != null
                            && map.equals(s.element(Scan.strip(on)));
                    if (!change && !(Where.isField(map) && isAgain(m, on))) return false;
                    s.report(
                            m,
                            change
                                    ? "'" + map.getSimpleName() + "' is changed while it computes a value"
                                    : "This calls the method again, which changes '" + map.getSimpleName()
                                            + "' while it computes a value"
                    );
                    return true;
                }

                private boolean isAgain(MethodInvocationTree m, ExpressionTree on) {
                    MethodTree in = Where.method(getCurrentPath());
                    return in != null
                            && Scan.name(m).contentEquals(in.getName())
                            && (on == null || on.toString().equals("this"))
                            && s.element(in) instanceof Element e
                            && e.equals(s.element(m));
                }
            }.run();
        }
    }

    static final class SwallowedInterruptedException extends Inspection {
        private static final Set<String> LOGS = Set.of(
                "debug",
                "error",
                "fine",
                "info",
                "log",
                "print",
                "println",
                "severe",
                "trace",
                "warn",
                "warning"
        );

        SwallowedInterruptedException() {
            super(
                    "SwallowedInterruptedException",
                    "suspicious",
                    Types.NONE,
                    "A `catch` of `InterruptedException` that at most logs it and goes on: the thread no longer knows "
                            + "that it should stop. Call `Thread.currentThread().interrupt()` or throw. A `catch` that "
                            + "does anything else is not reported. Empty ones are for `EmptyCatchBlock`, and "
                            + "parameters named `ignored` or `expected` are left alone."
            );
        }

        @Override
        public boolean own() {
            return true;
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("InterruptedException")) return;
            new Visitor(s) {
                @Override
                public Void visitCatch(CatchTree c, Void v) {
                    String name = c.getParameter().getName().toString();
                    if (isInterrupted(c.getParameter().getType())
                            && !c.getBlock().getStatements().isEmpty()
                            && !name.isEmpty()
                            && !name.startsWith("ignore")
                            && !name.equals("expected")
                            && c.getBlock().getStatements().stream().allMatch(this::isLogged)
                            && !interrupts())
                        s.report(
                                c.getParameter(),
                                "The interrupt is lost: call 'Thread.currentThread().interrupt()', throw or return"
                        );
                    return super.visitCatch(c, v);
                }

                private boolean isInterrupted(Tree type) {
                    return type instanceof UnionTypeTree u
                            ? u.getTypeAlternatives().stream().anyMatch(this::isInterrupted)
                            : Scan.simpleName(type).equals("InterruptedException");
                }

                private boolean isLogged(StatementTree t) {
                    return t.getKind() == Tree.Kind.CONTINUE
                            || t.getKind() == Tree.Kind.EMPTY_STATEMENT
                            || Scan.expression(t) instanceof MethodInvocationTree m
                                    && (LOGS.contains(Scan.name(m)) || Scan.name(m).equals("printStackTrace"));
                }

                private boolean interrupts() {
                    for (TreePath p = getCurrentPath(); p != null; p = p.getParentPath())
                        if (p.getLeaf() instanceof MethodTree || p.getLeaf() instanceof LambdaExpressionTree)
                            return Flow.contains(p.getLeaf(), t -> Scan.calls(t, "interrupt", 0));
                    return false;
                }
            }.run();
        }
    }

    static final class ThreadLocalNotStaticFinal extends Inspection {
        ThreadLocalNotStaticFinal() {
            super(
                    "ThreadLocalNotStaticFinal",
                    "suspicious",
                    Types.REQUIRED,
                    "A `ThreadLocal` in a field that is not `static final`: each object has its own, and threads keep "
                            + "the values of all of them."
            );
        }

        @Override
        public Severity severity() {
            return Severity.OFF;
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("ThreadLocal")) return;
            new Visitor(s) {
                @Override
                public Void visitVariable(VariableTree x, Void v) {
                    if (s.element(getCurrentPath()) instanceof Element e
                            && Where.isField(e)
                            && s.isA(e.asType(), "java.lang.ThreadLocal")
                            && !(e.getModifiers().contains(Modifier.STATIC)
                                    && e.getModifiers().contains(Modifier.FINAL)))
                        s.report(
                                Migrations.nameAt(s, x),
                                Migrations.nameAt(s, x) + x.getName().length(),
                                "'ThreadLocal' field '" + x.getName() + "' is not 'static final'",
                                null
                        );
                    return super.visitVariable(x, v);
                }
            }.run();
        }
    }
}
