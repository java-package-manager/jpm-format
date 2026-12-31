package dev.jpm.format.inspections;

import com.sun.source.tree.ArrayAccessTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.BlockTree;
import com.sun.source.tree.ConditionalExpressionTree;
import com.sun.source.tree.EnhancedForLoopTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.ForLoopTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.IfTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.StatementTree;
import com.sun.source.tree.ThrowTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.TypeCastTree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreeScanner;
import dev.jpm.format.Project;
import dev.jpm.format.api.Fix;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Inspections of code that a shorter expression or one library call does as well. Those that change an expression ask javac
 * whether the shorter one has the same type.
 */
final class Shorthands {
    private static final String COMPARATOR = "java.util.Comparator";
    private static final String OPTIONAL = "java.util.Optional";

    private Shorthands() {
    }

    static List<Inspection> all() {
        return List.of(
                new SimplifiableBooleanExpression(),
                new ExcessiveRangeCheck(),
                new RedundantLengthCheck(),
                new ExcessiveLambdaUsage(),
                new ThrowableSupplierOnlyThrowException(),
                new RedundantUnmodifiable(),
                new RedundantComparatorComparing(),
                new RedundantFileCreation(),
                new RedundantJavaTimeOperations(),
                new BigDecimalLegacyMethod(),
                new UseHashCodeMethodInspection(),
                new Java8MapForEach(),
                new ExplicitArrayFilling(),
                new MappingBeforeCount(),
                new UsingRandomNextDoubleForRandomInteger(),
                new StringConcatenationInsideStringBufferAppend(),
                new AnonymousHasLambdaAlternative(),
                new ObjectsEqualsCanBeSimplified(),
                new ReplaceNullCheck(),
                new ListRemoveInLoop(),
                new IfStatementMissingBreakInLoop(),
                new SlowListContainsAll()
        );
    }

    /**
     * Collects expressions with what can stand for them, and reports those that javac confirms.
     */
    private abstract static class Found extends Inspection.Visitor {
        private final List<Migrations.Change> found = new ArrayList<>();

        Found(Scan s) {
            super(s);
        }

        void replace(ExpressionTree e, String to, Tree report, String message, String fix) {
            TypeMirror type = s.type(e);
            if (type == null) return;
            if (s.hasComment(e)) s.report(report, message);
            else found.add(new Migrations.Change(e, to, type.toString(), report, message, fix));
        }

        /**
         * {@code text}, an operation, as it can be written where the node being visited is now.
         */
        String placed(String text) {
            Tree at = getCurrentPath().getLeaf();
            boolean alone = switch (parent()) {
                case MethodInvocationTree m -> m.getArguments().stream().anyMatch(a -> a == at);
                case NewClassTree n -> n.getArguments().stream().anyMatch(a -> a == at);
                case VariableTree _, ReturnTree _, AssignmentTree _, ParenthesizedTree _ -> true;
                case null, default -> false;
            };
            return alone ? text : "(" + text + ")";
        }

        void report() {
            run();
            if (found.isEmpty()) return;
            for (Migrations.Change c : Migrations.confirmed(s, found)) Migrations.report(s, c);
        }
    }

    /**
     * The value of a lambda without parameters whose body is one expression, or null.
     */
    private static ExpressionTree supplied(ExpressionTree e) {
        return Scan.strip(e) instanceof LambdaExpressionTree l
                && l.getParameters().isEmpty()
                && l.getBody() instanceof ExpressionTree b
                ? Scan.strip(b)
                : null;
    }

    /**
     * True if {@code e} is a literal or names a constant.
     */
    private static boolean constant(Scan s, ExpressionTree e) {
        e = Scan.strip(e);
        return e instanceof LiteralTree
                || (e instanceof IdentifierTree || e instanceof MemberSelectTree)
                        && s.element(e) instanceof VariableElement v
                        && v.getConstantValue() != null;
    }

    /**
     * {@code m} with {@code arguments} for its own, calling {@code name} instead.
     */
    private static String call(Scan s, MethodInvocationTree m, String name, String arguments) {
        ExpressionTree on = Scan.receiver(m);
        return (on == null ? "" : s.text(on) + ".") + name + "(" + arguments + ")";
    }

    static final class SimplifiableBooleanExpression extends Inspection {
        SimplifiableBooleanExpression() {
            super(
                    "SimplifiableBooleanExpression",
                    "complexity",
                    Types.REQUIRED,
                    "`!(a ^ b)`, which is `a == b`, and `a && b || !a`, which is `!a || b`. The fix rewrites it."
            );
        }

        @Override
        protected void run(Scan s) {
            new Found(s) {
                @Override
                public Void visitUnary(UnaryTree u, Void v) {
                    if (u.getKind() == Tree.Kind.LOGICAL_COMPLEMENT
                            && Scan.strip(u.getExpression()) instanceof BinaryTree b
                            && b.getKind() == Tree.Kind.XOR
                            && s.primitive(b.getLeftOperand()) == TypeKind.BOOLEAN
                            && s.primitive(b.getRightOperand()) == TypeKind.BOOLEAN)
                        replace(
                                u,
                                placed(
                                        Expressions.operand(s, b.getLeftOperand()) + " == "
                                                + Expressions.operand(s, b.getRightOperand())
                                ),
                                u,
                                "'!(a ^ b)' is 'a == b'",
                                "Compare with '=='"
                        );
                    return super.visitUnary(u, v);
                }

                @Override
                public Void visitBinary(BinaryTree b, Void v) {
                    if (b.getKind() == Tree.Kind.CONDITIONAL_OR
                            && !either(b, b.getLeftOperand(), b.getRightOperand()))
                        either(b, b.getRightOperand(), b.getLeftOperand());
                    return super.visitBinary(b, v);
                }

                private boolean either(BinaryTree b, ExpressionTree both, ExpressionTree not) {
                    if (!(Scan.strip(both) instanceof BinaryTree and)
                            || and.getKind() != Tree.Kind.CONDITIONAL_AND
                            || !(Scan.strip(not) instanceof UnaryTree u)
                            || u.getKind() != Tree.Kind.LOGICAL_COMPLEMENT
                            || !Scan.pure(u.getExpression())
                            || !Scan.same(u.getExpression(), and.getLeftOperand()))
                        return false;
                    String rest = s.text(and.getRightOperand());
                    replace(
                            b,
                            s.text(u) + " || " + rest,
                            b,
                            "'" + s.text(and.getLeftOperand()) + "' is true where '" + s.text(u) + "' is not",
                            "Remove the condition"
                    );
                    return true;
                }
            }.report();
        }
    }

    static final class ExcessiveRangeCheck extends Inspection {
        ExcessiveRangeCheck() {
            super(
                    "ExcessiveRangeCheck",
                    "complexity",
                    Types.REQUIRED,
                    "Two comparisons of a whole number that leave one value: `x > 2 && x < 4` is `x == 3`, and"
                            + " `x < 3 || x > 3` is `x != 3`. The fix rewrites it."
            );
        }

        @Override
        protected void run(Scan s) {
            new Found(s) {
                @Override
                public Void visitBinary(BinaryTree b, Void v) {
                    boolean and = b.getKind() == Tree.Kind.CONDITIONAL_AND;
                    if (and || b.getKind() == Tree.Kind.CONDITIONAL_OR) check(b, and);
                    return super.visitBinary(b, v);
                }

                private void check(BinaryTree b, boolean and) {
                    Bound l = bound(b.getLeftOperand(), !and), r = bound(b.getRightOperand(), !and);
                    if (l == null || r == null || l.lower == r.lower || !Scan.same(l.of, r.of)) return;
                    if (l.value != r.value) return;
                    String to = s.text(l.of) + (and ? " == " : " != ") + l.value;
                    replace(b, to, b, "This is '" + to + "'", "Use one comparison");
                }

                /**
                 * What {@code e} compares, and the smallest or greatest value it lets through; {@code not} if it is the
                 * opposite that counts. Null if it compares no whole number with a literal.
                 */
                private Bound bound(ExpressionTree e, boolean not) {
                    if (!(Scan.strip(e) instanceof BinaryTree b)) return null;
                    Long right = Scan.integer(b.getRightOperand()), left = Scan.integer(b.getLeftOperand());
                    Long literal = right != null ? right : left;
                    if (literal == null || right != null && left != null) return null;
                    ExpressionTree of = Scan.strip(right != null ? b.getLeftOperand() : b.getRightOperand());
                    long n = literal;
                    TypeKind kind = s.primitive(of);
                    if (!Scan.pure(of)
                            || Math.abs(n) >= Integer.MAX_VALUE
                            || kind != TypeKind.INT && kind != TypeKind.LONG && kind != TypeKind.SHORT
                                    && kind != TypeKind.BYTE)
                        return null;
                    boolean lower, strict;
                    switch (b.getKind()) {
                        case GREATER_THAN -> {
                            lower = true;
                            strict = true;
                        }
                        case GREATER_THAN_EQUAL -> {
                            lower = true;
                            strict = false;
                        }
                        case LESS_THAN -> {
                            lower = false;
                            strict = true;
                        }
                        case LESS_THAN_EQUAL -> {
                            lower = false;
                            strict = false;
                        }
                        default -> {
                            return null;
                        }
                    }
                    if (right == null) lower = !lower;
                    if (not) {
                        lower = !lower;
                        strict = !strict;
                    }
                    return new Bound(of, lower, !strict ? n : lower ? n + 1 : n - 1);
                }

                record Bound(ExpressionTree of, boolean lower, long value) {
                }
            }.report();
        }
    }

    static final class RedundantLengthCheck extends Inspection {
        RedundantLengthCheck() {
            super(
                    "RedundantLengthCheck",
                    "complexity",
                    Types.REQUIRED,
                    "`if (a.length > 0)` around nothing but `for (T x : a)`: the loop does nothing for an empty array. "
                            + "The"
                            + " fix removes the check."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions(".length")) return;
            new Visitor(s) {
                @Override
                public Void visitIf(IfTree t, Void v) {
                    List<? extends StatementTree> body = Scan.statements(t.getThenStatement());
                    if (t.getElseStatement() == null
                            && body.size() == 1
                            && body.getFirst() instanceof EnhancedForLoopTree f
                            && Scan.strip(t.getCondition()) instanceof BinaryTree b
                            && (b.getKind() == Tree.Kind.GREATER_THAN || b.getKind() == Tree.Kind.NOT_EQUAL_TO)
                            && Long.valueOf(0).equals(Scan.integer(b.getRightOperand()))
                            && Scan.strip(b.getLeftOperand()) instanceof MemberSelectTree n
                            && n.getIdentifier().contentEquals("length")
                            && s.isArray(n.getExpression())
                            && Scan.pure(n.getExpression())
                            && Scan.same(n.getExpression(), f.getExpression()))
                        s.report(
                                t.getCondition(),
                                "The loop does nothing for an empty array: no check is needed",
                                s.hasComment(t) ? null : s.replace("Remove the check", t, s.text(f))
                        );
                    return super.visitIf(t, v);
                }
            }.run();
        }
    }

    static final class ExcessiveLambdaUsage extends Inspection {
        ExcessiveLambdaUsage() {
            super(
                    "ExcessiveLambdaUsage",
                    "complexity",
                    Types.REQUIRED,
                    "A lambda that returns a constant, given to a method that has a twin for a value:"
                            + " `o.orElseGet(() -> \"\")` is `o.orElse(\"\")`. Also `Objects.requireNonNullElseGet()` "
                            + "and"
                            + " `Objects.requireNonNull()`. The fix passes the value."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("->")) return;
            new Found(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (NewerJava.calls(s, m, OPTIONAL, "orElseGet", 1)) check(m, "orElse");
                    else if (NewerJava.calls(s, m, "java.util.Objects", "requireNonNullElseGet", 2))
                        check(m, "requireNonNullElse");
                    else if (NewerJava.calls(s, m, "java.util.Objects", "requireNonNull", 2))
                        check(m, "requireNonNull");
                    return super.visitMethodInvocation(m, v);
                }

                private void check(MethodInvocationTree m, String name) {
                    ExpressionTree last = m.getArguments().getLast(), value = supplied(last);
                    if (value == null || Scan.isNull(value) || !constant(s, value)) return;
                    String first = m.getArguments().size() == 1 ? "" : s.text(m.getArguments().getFirst()) + ", ";
                    replace(
                            m,
                            call(s, m, name, first + s.text(value)),
                            last,
                            "A constant needs no lambda: '" + name + "()' takes the value",
                            "Pass the value"
                    );
                }
            }.report();
        }
    }

    static final class ThrowableSupplierOnlyThrowException extends Inspection {
        ThrowableSupplierOnlyThrowException() {
            super(
                    "ThrowableSupplierOnlyThrowException",
                    "correctness",
                    Types.REQUIRED,
                    "`o.orElseThrow(() -> { throw new X(); })`: the lambda should return the exception. The fix makes "
                            + "it"
                            + " `() -> new X()`."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("orElseThrow")) return;
            new Found(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (Scan.calls(m, "orElseThrow", 1)
                            && String.valueOf(s.type(Scan.receiver(m))).startsWith(OPTIONAL)
                            && Scan.strip(m.getArguments().getFirst()) instanceof LambdaExpressionTree l
                            && l.getBody() instanceof BlockTree b
                            && b.getStatements().size() == 1
                            && b.getStatements().getFirst() instanceof ThrowTree t)
                        replace(
                                m,
                                call(s, m, "orElseThrow", "() -> " + s.text(t.getExpression())),
                                l,
                                "The supplier should return the exception, not throw it",
                                "Return the exception"
                        );
                    return super.visitMethodInvocation(m, v);
                }
            }.report();
        }
    }

    static final class RedundantUnmodifiable extends Inspection {
        private static final Set<String> WRAPPERS = Set.of(
                "unmodifiableList",
                "unmodifiableSet",
                "unmodifiableMap",
                "unmodifiableSortedSet",
                "unmodifiableSortedMap",
                "unmodifiableNavigableSet",
                "unmodifiableNavigableMap"
        );
        private static final Set<String> FACTORIES = Set.of("java.util.List", "java.util.Set", "java.util.Map");

        RedundantUnmodifiable() {
            super(
                    "RedundantUnmodifiable",
                    "complexity",
                    Types.REQUIRED,
                    "`Collections.unmodifiableList()` and the like around what cannot be modified anyway: `List.of()`,"
                            + " `List.copyOf()`, `Collections.emptyList()`, `Collections.singletonList()`, another such"
                            + " wrapper, or `stream.toList()`. The fix removes the wrapper."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("unmodifiable")) return;
            new Found(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (WRAPPERS.contains(Scan.name(m))
                            && NewerJava.calls(s, m, "java.util.Collections", Scan.name(m), 1)
                            && Scan.strip(m.getArguments().getFirst()) instanceof MethodInvocationTree a
                            && fixed(a))
                        replace(
                                m,
                                s.text(a),
                                m,
                                "The result of '" + Scan.name(a) + "()' cannot be modified anyway",
                                "Remove '" + Scan.name(m) + "()'"
                        );
                    return super.visitMethodInvocation(m, v);
                }

                private boolean fixed(MethodInvocationTree a) {
                    if (!(s.element(a) instanceof ExecutableElement e)
                            || !(e.getEnclosingElement() instanceof TypeElement t))
                        return false;
                    String in = t.getQualifiedName().toString(), name = Scan.name(a);
                    if (FACTORIES.contains(in)) return Set.of("of", "copyOf", "ofEntries").contains(name);
                    if (in.equals("java.util.stream.Stream")) return name.equals("toList");
                    return in.equals("java.util.Collections")
                            && (name.startsWith("empty")
                                    || name.startsWith("singleton")
                                    || name.startsWith("unmodifiable"));
                }
            }.report();
        }
    }

    static final class RedundantComparatorComparing extends Inspection {
        RedundantComparatorComparing() {
            super(
                    "RedundantComparatorComparing",
                    "complexity",
                    Types.REQUIRED,
                    "Comparators that a shorter call makes: `c.thenComparing(Comparator.comparing(f))` is"
                            + " `c.thenComparing(f)`, `Comparator.comparing(Map.Entry::getKey)` is"
                            + " `Map.Entry.comparingByKey()`, and `Collections.max(l, Comparator.reverseOrder())` is"
                            + " `Collections.min(l)`. The fix rewrites it."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("omparing", "reverseOrder")) return;
            new Found(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (NewerJava.calls(s, m, COMPARATOR, "thenComparing", 1)) then(m);
                    else if (NewerJava.calls(s, m, COMPARATOR, "comparing", 1)) entry(m);
                    else if (NewerJava.calls(s, m, "java.util.Collections", "max", 2)) opposite(m, "min");
                    else if (NewerJava.calls(s, m, "java.util.Collections", "min", 2)) opposite(m, "max");
                    return super.visitMethodInvocation(m, v);
                }

                private void then(MethodInvocationTree m) {
                    if (!(Scan.strip(m.getArguments().getFirst()) instanceof MethodInvocationTree c)) return;
                    String name = Scan.name(c);
                    if (!Set.of("comparing", "comparingInt", "comparingLong", "comparingDouble").contains(name)
                            || !NewerJava.calls(s, c, COMPARATOR, name, c.getArguments().size()))
                        return;
                    String to = "thenC" + name.substring(1);
                    String args = String.join(", ", c.getArguments().stream().map(s::text).toList());
                    replace(m, call(s, m, to, args), c, "'" + to + "()' takes the function itself",
                            "Pass the function");
                }

                private void entry(MethodInvocationTree m) {
                    if (!(Scan.strip(m.getArguments().getFirst()) instanceof MemberReferenceTree r)
                            || !(s.element(r.getQualifierExpression()) instanceof TypeElement t)
                            || !t.getQualifiedName().contentEquals("java.util.Map.Entry"))
                        return;
                    String to = r.getName().contentEquals("getKey")
                            ? "comparingByKey()"
                            : r.getName().contentEquals("getValue") ? "comparingByValue()" : null;
                    if (to == null) return;
                    String owner = s.text(r.getQualifierExpression());
                    if (owner.indexOf('<') >= 0) owner = owner.substring(0, owner.indexOf('<'));
                    to = owner + "." + to;
                    replace(m, to, m, "This is '" + to + "'", "Use '" + to + "'");
                }

                private void opposite(MethodInvocationTree m, String name) {
                    if (NewerJava.calls(s, Scan.strip(m.getArguments().get(1)), COMPARATOR, "reverseOrder", 0))
                        replace(
                                m,
                                call(s, m, name, s.text(m.getArguments().getFirst())),
                                m,
                                "In reverse order this is '" + name + "()'",
                                "Use '" + name + "()'"
                        );
                }
            }.report();
        }
    }

    static final class RedundantFileCreation extends Inspection {
        private static final Set<String> TAKE_A_PATH = Set.of(
                "java.io.FileInputStream",
                "java.io.FileOutputStream",
                "java.io.FileReader",
                "java.io.FileWriter",
                "java.io.PrintStream",
                "java.io.PrintWriter",
                "java.util.Formatter"
        );

        RedundantFileCreation() {
            super(
                    "RedundantFileCreation",
                    "complexity",
                    Types.REQUIRED,
                    "`new FileInputStream(new File(\"a\"))`, and the same for the other streams, readers and writers "
                            + "that"
                            + " take a path themselves. The fix passes the path."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("File(")) return;
            new Found(s) {
                @Override
                public Void visitNewClass(NewClassTree n, Void v) {
                    if (n.getClassBody() == null
                            && !n.getArguments().isEmpty()
                            && TAKE_A_PATH.contains(String.valueOf(s.type(n)))
                            && Scan.strip(n.getArguments().getFirst()) instanceof NewClassTree f
                            && f.getClassBody() == null
                            && f.getArguments().size() == 1
                            && s.is(f, "java.io.File")
                            && s.is(f.getArguments().getFirst(), "java.lang.String")) {
                        ExpressionTree first = n.getArguments().getFirst();
                        String src = s.source();
                        replace(
                                n,
                                src.substring(s.start(n), s.start(first)) + s.text(f.getArguments().getFirst())
                                        + src.substring(s.end(first), s.end(n)),
                                f,
                                "The constructor takes the path itself",
                                "Pass the path"
                        );
                    }
                    return super.visitNewClass(n, v);
                }
            }.report();
        }
    }

    static final class RedundantJavaTimeOperations extends Inspection {
        private static final Set<String> TYPES = Set.of(
                "java.time.LocalDate", "java.time.LocalTime", "java.time.LocalDateTime", "java.time.Instant"
        );

        RedundantJavaTimeOperations() {
            super(
                    "RedundantJavaTimeOperations",
                    "complexity",
                    Types.REQUIRED,
                    "`a.compareTo(b) > 0` on a `LocalDate`, `LocalTime`, `LocalDateTime` or `Instant`, which is"
                            + " `a.isAfter(b)`, and the same for the other comparisons with 0. The fix rewrites it."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("compareTo")) return;
            new Found(s) {
                @Override
                public Void visitBinary(BinaryTree b, Void v) {
                    String is = switch (b.getKind()) {
                        case GREATER_THAN -> "isAfter";
                        case LESS_THAN -> "isBefore";
                        case GREATER_THAN_EQUAL -> "!isBefore";
                        case LESS_THAN_EQUAL -> "!isAfter";
                        case EQUAL_TO -> "equals";
                        case NOT_EQUAL_TO -> "!equals";
                        default -> null;
                    };
                    if (is != null
                            && Long.valueOf(0).equals(Scan.integer(b.getRightOperand()))
                            && Scan.strip(b.getLeftOperand()) instanceof MethodInvocationTree m
                            && Scan.calls(m, "compareTo", 1)
                            && Scan.receiver(m) != null) {
                        String type = String.valueOf(s.type(Scan.receiver(m)));
                        if (TYPES.contains(type) && s.is(m.getArguments().getFirst(), type)) {
                            boolean not = is.startsWith("!");
                            String name = not ? is.substring(1) : is;
                            replace(
                                    b,
                                    (not ? "!" : "") + call(s, m, name, s.text(m.getArguments().getFirst())),
                                    b,
                                    "This is '" + (not ? "!" : "") + "a." + name + "(b)'",
                                    "Use '" + name + "()'"
                            );
                        }
                    }
                    return super.visitBinary(b, v);
                }
            }.report();
        }
    }

    static final class BigDecimalLegacyMethod extends Inspection {
        BigDecimalLegacyMethod() {
            super(
                    "BigDecimalLegacyMethod",
                    "style",
                    Types.REQUIRED,
                    "`BigDecimal.divide()` and `setScale()` with a number for the rounding mode, such as"
                            + " `BigDecimal.ROUND_UP`. The fix passes the `RoundingMode`."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("ROUND_")) return;
            new Found(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    int n = m.getArguments().size();
                    if (n >= 2
                            && (NewerJava.calls(s, m, "java.math.BigDecimal", "setScale", 2)
                                    || NewerJava.calls(s, m, "java.math.BigDecimal", "divide", n))) {
                        ExpressionTree mode = Scan.strip(m.getArguments().getLast());
                        if (s.element(mode) instanceof VariableElement f
                                && f.getSimpleName().toString().startsWith("ROUND_")
                                && f.getEnclosingElement() instanceof TypeElement t
                                && t.getQualifiedName().contentEquals("java.math.BigDecimal")) {
                            String to = NewerJava.named(s, "java.math.RoundingMode") + "."
                                    + f.getSimpleName().toString().substring("ROUND_".length());
                            replace(
                                    m,
                                    s.source().substring(s.start(m), s.start(m.getArguments().getLast())) + to
                                            + s.source().substring(s.end(m.getArguments().getLast()), s.end(m)),
                                    mode,
                                    "The rounding mode is a number: use 'RoundingMode'",
                                    "Use 'RoundingMode'"
                            );
                        }
                    }
                    return super.visitMethodInvocation(m, v);
                }
            }.report();
        }
    }

    static final class UseHashCodeMethodInspection extends Inspection {
        UseHashCodeMethodInspection() {
            super(
                    "UseHashCodeMethodInspection",
                    "complexity",
                    Types.REQUIRED,
                    "`(int) (x ^ (x >>> 32))`, which is `Long.hashCode(x)`. The fix rewrites it."
            );
        }

        @Override
        public int since() {
            return 8;
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions(">>>")) return;
            new Found(s) {
                @Override
                public Void visitTypeCast(TypeCastTree c, Void v) {
                    if (s.primitive(c) == TypeKind.INT
                            && Scan.strip(c.getExpression()) instanceof BinaryTree x
                            && x.getKind() == Tree.Kind.XOR
                            && !check(c, x.getLeftOperand(), x.getRightOperand()))
                        check(c, x.getRightOperand(), x.getLeftOperand());
                    return super.visitTypeCast(c, v);
                }

                private boolean check(TypeCastTree c, ExpressionTree of, ExpressionTree shifted) {
                    if (s.primitive(of) != TypeKind.LONG
                            || !Scan.pure(of)
                            || !(Scan.strip(shifted) instanceof BinaryTree b)
                            || b.getKind() != Tree.Kind.UNSIGNED_RIGHT_SHIFT
                            || !Long.valueOf(32).equals(Scan.integer(b.getRightOperand()))
                            || !Scan.same(b.getLeftOperand(), of))
                        return false;
                    String to = "Long.hashCode(" + s.text(Scan.strip(of)) + ")";
                    replace(c, to, c, "This is '" + to + "'", "Use 'Long.hashCode()'");
                    return true;
                }
            }.report();
        }
    }

    static final class Java8MapForEach extends Inspection {
        Java8MapForEach() {
            super(
                    "Java8MapForEach",
                    "style",
                    Types.REQUIRED,
                    "`map.entrySet().forEach(e -> ...)` where the lambda only takes the key and the value from the "
                            + "entry:"
                            + " `map.forEach((key, value) -> ...)` has them at once. The fix rewrites it."
            );
        }

        @Override
        public int since() {
            return 8;
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("entrySet()")) return;
            new Found(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (Scan.calls(m, "forEach", 1)
                            && Scan.receiver(m) != null
                            && Scan.strip(Scan.receiver(m)) instanceof MethodInvocationTree set
                            && NewerJava.calls(s, set, "java.util.Map", "entrySet", 0)
                            && Scan.strip(m.getArguments().getFirst()) instanceof LambdaExpressionTree l
                            && l.getParameters().size() == 1)
                        check(m, Scan.receiver(set), l);
                    return super.visitMethodInvocation(m, v);
                }

                private void check(MethodInvocationTree m, ExpressionTree map, LambdaExpressionTree l) {
                    String entry = l.getParameters().getFirst().getName().toString();
                    List<MethodInvocationTree> parts = new ArrayList<>();
                    int[] uses = {0};
                    new TreeScanner<Void, Void>() {
                        @Override
                        public Void visitMethodInvocation(MethodInvocationTree c, Void v) {
                            if ((Scan.calls(c, "getKey", 0) || Scan.calls(c, "getValue", 0))
                                    && Scan.receiver(c) instanceof IdentifierTree i
                                    && i.getName().contentEquals(entry))
                                parts.add(c);
                            return super.visitMethodInvocation(c, v);
                        }

                        @Override
                        public Void visitIdentifier(IdentifierTree i, Void v) {
                            if (i.getName().contentEquals(entry)) uses[0]++;
                            return null;
                        }
                    }.scan(l.getBody(), null);
                    if (parts.isEmpty() || uses[0] != parts.size()) return;
                    String[] names = !used("key") && !used("value")
                            ? new String[]{"key", "value"}
                            : !used("k") && !used("v") ? new String[]{"k", "v"} : null;
                    if (names == null) return;
                    StringBuilder body = new StringBuilder();
                    int at = s.start(l.getBody());
                    for (MethodInvocationTree c : parts) {
                        body.append(s.source(), at, s.start(c)).append(names[Scan.name(c).equals("getKey") ? 0 : 1]);
                        at = s.end(c);
                    }
                    body.append(s.source(), at, s.end(l.getBody()));
                    replace(
                            m,
                            s.text(map) + ".forEach((" + names[0] + ", " + names[1] + ") -> " + body + ")",
                            m,
                            "'Map.forEach()' takes the key and the value",
                            "Use 'Map.forEach()'"
                    );
                }

                private boolean used(String name) {
                    return Pattern.compile("(?<![\\w.])" + name + "\\b(?!\\s*\\()").matcher(s.source()).find();
                }
            }.report();
        }
    }

    static final class ExplicitArrayFilling extends Inspection {
        private static final Map<TypeKind, String> NARROW = Map.of(
                TypeKind.BYTE, "(byte) ", TypeKind.SHORT, "(short) ", TypeKind.CHAR, "(char) "
        );

        ExplicitArrayFilling() {
            super(
                    "ExplicitArrayFilling",
                    "complexity",
                    Types.REQUIRED,
                    "`for (int i = 0; i < a.length; i++) a[i] = v;` with the same literal, constant or local variable "
                            + "each"
                            + " time, which is `Arrays.fill(a, v)`. The fix rewrites it."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("] = ")) return;
            new Visitor(s) {
                @Override
                public Void visitForLoop(ForLoopTree f, Void v) {
                    List<? extends StatementTree> body = Scan.statements(f.getStatement());
                    if (body.size() == 1
                            && Scan.expression(body.getFirst()) instanceof AssignmentTree a
                            && Scan.strip(a.getVariable()) instanceof ArrayAccessTree to
                            && same(a.getExpression()))
                        check(f, to, a.getExpression());
                    return super.visitForLoop(f, v);
                }

                private boolean same(ExpressionTree value) {
                    return Scan.integer(value) != null
                            || constant(s, value)
                            || Scan.strip(value) instanceof IdentifierTree i
                                    && s.element(i) instanceof VariableElement x
                                    && x.getKind() != ElementKind.FIELD;
                }

                private void check(ForLoopTree f, ArrayAccessTree to, ExpressionTree value) {
                    if (f.getInitializer().size() != 1
                            || f.getUpdate().size() != 1
                            || !(f.getInitializer().getFirst() instanceof VariableTree i)
                            || !Long.valueOf(0).equals(Scan.integer(i.getInitializer()))
                            || Loops.step(s, f.getUpdate().getFirst(), s.element(i)) != 1
                            || !index(to.getIndex(), i)
                            || !(Scan.strip(f.getCondition()) instanceof BinaryTree c)
                            || c.getKind() != Tree.Kind.LESS_THAN
                            || !index(c.getLeftOperand(), i)
                            || !(Scan.strip(c.getRightOperand()) instanceof MemberSelectTree n)
                            || !n.getIdentifier().contentEquals("length")
                            || !Scan.same(n.getExpression(), to.getExpression())
                            || !Scan.pure(to.getExpression())
                            || Migrations.mentions(to.getExpression(), i.getName().toString())
                            || Migrations.mentions(value, i.getName().toString())
                            || !(s.type(to.getExpression()) instanceof ArrayType array)
                            || s.type(value) == null)
                        return;
                    String cast = s.type(value).getKind() == array.getComponentType().getKind()
                            ? ""
                            : NARROW.getOrDefault(array.getComponentType().getKind(), "");
                    s.report(
                            f,
                            "The loop fills an array: 'Arrays.fill()' does so at once",
                            s.hasComment(f)
                                    ? null
                                    : s.replace(
                                            "Use Arrays.fill()",
                                            f,
                                            NewerJava.named(s, "java.util.Arrays") + ".fill("
                                                    + s.text(to.getExpression()) + ", " + cast + s.text(value) + ");"
                                    )
                    );
                }

                private boolean index(ExpressionTree e, VariableTree i) {
                    return Scan.strip(e) instanceof IdentifierTree x && x.getName().equals(i.getName());
                }
            }.run();
        }
    }

    static final class MappingBeforeCount extends Inspection {
        private static final Set<String> MAPPINGS = Set.of(
                "map",
                "mapToInt",
                "mapToLong",
                "mapToDouble",
                "mapToObj",
                "boxed",
                "asLongStream",
                "asDoubleStream"
        );

        MappingBeforeCount() {
            super(
                    "MappingBeforeCount",
                    "performance",
                    Types.REQUIRED,
                    "`stream.map(f).count()`: a mapping changes no count, and `count()` may leave it out. The fix "
                            + "removes"
                            + " it."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("count()")) return;
            new Found(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (Scan.calls(m, "count", 0)
                            && Scan.receiver(m) != null
                            && Scan.strip(Scan.receiver(m)) instanceof MethodInvocationTree map
                            && MAPPINGS.contains(Scan.name(map))
                            && Scan.receiver(map) != null
                            && s.isA(Scan.receiver(map), "java.util.stream.BaseStream")
                            && map.getArguments()
                                    .stream()
                                    .noneMatch(a -> Scan.strip(a) instanceof LambdaExpressionTree l
                                            && l.getBody() instanceof BlockTree))
                        replace(
                                m,
                                s.text(Scan.receiver(map)) + ".count()",
                                m,
                                "'" + Scan.name(map) + "()' does not change the count",
                                "Remove '" + Scan.name(map) + "()'"
                        );
                    return super.visitMethodInvocation(m, v);
                }
            }.report();
        }
    }

    static final class UsingRandomNextDoubleForRandomInteger extends Inspection {
        UsingRandomNextDoubleForRandomInteger() {
            super(
                    "UsingRandomNextDoubleForRandomInteger",
                    "performance",
                    Types.REQUIRED,
                    "`(int) (random.nextDouble() * n)`: `random.nextInt(n)` is faster and spreads the numbers evenly. "
                            + "The"
                            + " fix rewrites it when `n` is an `int`."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("nextDouble()")) return;
            new Visitor(s) {
                @Override
                public Void visitTypeCast(TypeCastTree c, Void v) {
                    if (s.primitive(c) == TypeKind.INT
                            && Scan.strip(c.getExpression()) instanceof BinaryTree b
                            && b.getKind() == Tree.Kind.MULTIPLY
                            && !check(c, b.getLeftOperand(), b.getRightOperand()))
                        check(c, b.getRightOperand(), b.getLeftOperand());
                    return super.visitTypeCast(c, v);
                }

                private boolean check(TypeCastTree c, ExpressionTree random, ExpressionTree n) {
                    if (!(Scan.strip(random) instanceof MethodInvocationTree m)
                            || !NewerJava.calls(s, m, "java.util.Random", "nextDouble", 0))
                        return false;
                    s.report(
                            c,
                            "'nextInt()' gives a random whole number at once",
                            s.primitive(n) != TypeKind.INT || s.hasComment(c)
                                    ? null
                                    : s.replace("Use 'nextInt()'", c, call(s, m, "nextInt", s.text(Scan.strip(n))))
                    );
                    return true;
                }
            }.run();
        }
    }

    static final class StringConcatenationInsideStringBufferAppend extends Inspection {
        StringConcatenationInsideStringBufferAppend() {
            super(
                    "StringConcatenationInsideStringBufferAppend",
                    "performance",
                    Types.REQUIRED,
                    "`builder.append(\"a\" + b)`, which makes a string only to copy it:"
                            + " `builder.append(\"a\").append(b)` does not. Constants are left alone, as the compiler "
                            + "joins"
                            + " them. The fix rewrites it."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions(".append(")) return;
            new Found(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (Scan.calls(m, "append", 1)
                            && Scan.receiver(m) != null
                            && (s.is(Scan.receiver(m), "java.lang.StringBuilder")
                                    || s.is(Scan.receiver(m), "java.lang.StringBuffer"))
                            && Scan.strip(m.getArguments().getFirst()) instanceof BinaryTree b
                            && b.getKind() == Tree.Kind.PLUS
                            && s.is(b, "java.lang.String"))
                        check(m, b);
                    return super.visitMethodInvocation(m, v);
                }

                private void check(MethodInvocationTree m, BinaryTree b) {
                    List<ExpressionTree> parts = new ArrayList<>();
                    parts(b, parts);
                    if (parts.stream().allMatch(p -> constant(s, p))) return;
                    for (ExpressionTree p : parts)
                        if (Scan.isNull(p) || s.type(p) == null || s.isArray(p)) return;
                    ExpressionTree on = Scan.receiver(m);
                    while (Scan.strip(on) instanceof MethodInvocationTree c && Scan.receiver(c) != null)
                        on = Scan.receiver(c);
                    if (Scan.strip(on) instanceof IdentifierTree i && Migrations.mentions(b, i.getName().toString()))
                        return;
                    StringBuilder to = new StringBuilder(s.text(Scan.receiver(m)));
                    for (ExpressionTree p : parts) to.append(".append(").append(s.text(Scan.strip(p))).append(')');
                    replace(
                            m,
                            to.toString(),
                            b,
                            "The builder can take the parts of this string one after another",
                            "Append each part"
                    );
                }

                /**
                 * What {@code e} joins, in order: a sum of numbers at its start is one part.
                 */
                private void parts(ExpressionTree e, List<ExpressionTree> out) {
                    if (Scan.strip(e) instanceof BinaryTree b
                            && b.getKind() == Tree.Kind.PLUS
                            && s.is(b, "java.lang.String")) {
                        parts(b.getLeftOperand(), out);
                        parts(b.getRightOperand(), out);
                    } else {
                        out.add(e);
                    }
                }
            }.report();
        }
    }

    static final class AnonymousHasLambdaAlternative extends Inspection {
        AnonymousHasLambdaAlternative() {
            super(
                    "AnonymousHasLambdaAlternative",
                    "style",
                    Types.REQUIRED,
                    "An anonymous `ThreadLocal` that only has an `initialValue()`, which is "
                            + "`ThreadLocal.withInitial(() -> ...)`,"
                            + " and an anonymous `Thread` that only has a `run()`, which is `new Thread(() -> ...)`. "
                            + "The fix"
                            + " rewrites it."
            );
        }

        @Override
        public int since() {
            return 8;
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("initialValue", "run()")) return;
            new Visitor(s) {
                @Override
                public Void visitNewClass(NewClassTree n, Void v) {
                    if (n.getClassBody() != null && n.getArguments().isEmpty() && n.getEnclosingExpression() == null) {
                        List<MethodTree> own = new ArrayList<>();
                        boolean other = false;
                        for (Tree m : n.getClassBody().getMembers()) {
                            if (m instanceof MethodTree x && !x.getName().contentEquals("<init>")) own.add(x);
                            else if (!(m instanceof MethodTree)) other = true;
                        }
                        if (!other && own.size() == 1) check(n, own.getFirst());
                    }
                    return super.visitNewClass(n, v);
                }

                private void check(NewClassTree n, MethodTree m) {
                    if (!m.getParameters().isEmpty() || m.getBody() == null || selfish(m.getBody())) return;
                    String to;
                    if (s.is(n.getIdentifier(), "java.lang.Thread") && m.getName().contentEquals("run"))
                        to = "new Thread(() -> " + s.text(m.getBody()) + ")";
                    else if (String.valueOf(s.type(n.getIdentifier())).startsWith("java.lang.ThreadLocal<")
                            && m.getName().contentEquals("initialValue"))
                        to = "ThreadLocal.withInitial(() -> "
                                + (m.getBody().getStatements().size() == 1
                                        && m.getBody().getStatements().getFirst() instanceof ReturnTree r
                                        ? s.text(r.getExpression())
                                        : s.text(m.getBody()))
                                + ")";
                    else return;
                    Fix fix = s.replace("Use a lambda", n, to);
                    String changed = fix.apply(s.source());
                    Project.Checked c = s.check(changed);
                    if (c != null && !c.errors() && s.flows(changed))
                        s.report(n.getIdentifier(), "A lambda can take the place of this class",
                                s.hasComment(n) ? null : fix);
                }

                /**
                 * True if {@code body} uses the object itself, or calls a method that may be its own.
                 */
                private boolean selfish(BlockTree body) {
                    boolean[] found = {false};
                    new TreeScanner<Void, Void>() {
                        @Override
                        public Void visitIdentifier(IdentifierTree i, Void v) {
                            Element e = s.element(i);
                            found[0] |= i.getName().contentEquals("this")
                                    || i.getName().contentEquals("super")
                                    || e != null
                                            && e.getEnclosingElement() instanceof TypeElement t
                                            && (t.getQualifiedName().contentEquals("java.lang.Thread")
                                                    || t.getQualifiedName().contentEquals("java.lang.ThreadLocal")
                                                    || t.getQualifiedName().contentEquals("java.lang.Object"));
                            return null;
                        }
                    }.scan(body, null);
                    return found[0];
                }
            }.run();
        }
    }

    static final class ObjectsEqualsCanBeSimplified extends Inspection {
        ObjectsEqualsCanBeSimplified() {
            super(
                    "ObjectsEqualsCanBeSimplified",
                    "complexity",
                    Types.REQUIRED,
                    "`Objects.equals(a, b)` where `a` cannot be `null`: a constant, which has its own `equals()`, or "
                            + "two whole"
                            + " numbers or booleans, which `==` compares. The fix rewrites it."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("Objects")) return;
            new Found(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (NewerJava.calls(s, m, "java.util.Objects", "equals", 2)) {
                        ExpressionTree a = m.getArguments().getFirst(), b = m.getArguments().getLast();
                        TypeKind kind = s.primitive(a);
                        if (kind != null
                                && kind == s.primitive(b)
                                && kind != TypeKind.FLOAT
                                && kind != TypeKind.DOUBLE)
                            replace(
                                    m,
                                    placed(Expressions.operand(s, a) + " == " + Expressions.operand(s, b)),
                                    m,
                                    "'==' compares primitive values",
                                    "Compare with '=='"
                            );
                        else if (constant(s, a) && s.is(a, "java.lang.String"))
                            replace(
                                    m,
                                    Expressions.operand(s, a) + ".equals(" + s.text(b) + ")",
                                    m,
                                    "The constant is not null: call its 'equals()'",
                                    "Call 'equals()'"
                            );
                    }
                    return super.visitMethodInvocation(m, v);
                }
            }.report();
        }
    }

    static final class ReplaceNullCheck extends Inspection {
        ReplaceNullCheck() {
            super(
                    "ReplaceNullCheck",
                    "style",
                    Types.REQUIRED,
                    "`x == null ? \"none\" : x`, which is `Objects.requireNonNullElse(x, \"none\")`. As in IntelliJ, "
                            + "only"
                            + " reported where that is shorter, and only for a constant, which is not `null`. The fix "
                            + "rewrites it."
            );
        }

        @Override
        public int since() {
            return 9;
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("null")) return;
            new Found(s) {
                @Override
                public Void visitConditionalExpression(ConditionalExpressionTree c, Void v) {
                    if (Scan.strip(c.getCondition()) instanceof BinaryTree b
                            && (b.getKind() == Tree.Kind.EQUAL_TO || b.getKind() == Tree.Kind.NOT_EQUAL_TO)
                            && Scan.isNull(b.getRightOperand())) {
                        boolean isNull = b.getKind() == Tree.Kind.EQUAL_TO;
                        ExpressionTree x = b.getLeftOperand();
                        ExpressionTree same = isNull ? c.getFalseExpression() : c.getTrueExpression();
                        ExpressionTree other = isNull ? c.getTrueExpression() : c.getFalseExpression();
                        String to = NewerJava.named(s, "java.util.Objects") + ".requireNonNullElse("
                                + s.text(Scan.strip(x)) + ", " + s.text(Scan.strip(other)) + ")";
                        if (Scan.pure(x)
                                && Scan.same(x, same)
                                && !Scan.isNull(other)
                                && constant(s, other)
                                && to.length() < s.end(c) - s.start(c))
                            replace(c, to, c, "'Objects.requireNonNullElse()' does this", "Use 'requireNonNullElse()'");
                    }
                    return super.visitConditionalExpression(c, v);
                }
            }.report();
        }
    }

    /**
     * The variable that {@code f} counts up by one from its initial value while it is less than something, or null.
     */
    private static VariableTree counter(Scan s, ForLoopTree f) {
        return f.getInitializer().size() == 1
                && f.getUpdate().size() == 1
                && f.getInitializer().getFirst() instanceof VariableTree i
                && i.getInitializer() != null
                && Loops.step(s, f.getUpdate().getFirst(), s.element(i)) == 1
                && Scan.strip(f.getCondition()) instanceof BinaryTree c
                && c.getKind() == Tree.Kind.LESS_THAN
                && Scan.strip(c.getLeftOperand()) instanceof IdentifierTree x
                && x.getName().equals(i.getName())
                ? i
                : null;
    }

    static final class ListRemoveInLoop extends Inspection {
        ListRemoveInLoop() {
            super(
                    "ListRemoveInLoop",
                    "performance",
                    Types.REQUIRED,
                    "`for (int i = from; i < to; i++) list.remove(from);`, which moves the rest of the list each time:"
                            + " `list.subList(from, to).clear()` does so once. The fix rewrites it, with a check that "
                            + "there is"
                            + " something to remove."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions(".remove(")) return;
            new Visitor(s) {
                @Override
                public Void visitForLoop(ForLoopTree f, Void v) {
                    VariableTree i = counter(s, f);
                    List<? extends StatementTree> body = Scan.statements(f.getStatement());
                    if (i != null
                            && body.size() == 1
                            && Scan.expression(body.getFirst()) instanceof MethodInvocationTree m
                            && NewerJava.calls(s, m, "java.util.List", "remove", 1)
                            && s.primitive(m.getArguments().getFirst()) == TypeKind.INT
                            && Scan.pure(i.getInitializer())
                            && Scan.same(i.getInitializer(), m.getArguments().getFirst())
                            && Scan.strip(f.getCondition()) instanceof BinaryTree c
                            && Scan.pure(c.getRightOperand())
                            && Scan.pure(Scan.receiver(m))) {
                        String from = s.text(i.getInitializer()), to = s.text(c.getRightOperand());
                        String on = s.text(Scan.receiver(m));
                        s.report(
                                f,
                                "The loop removes a range: 'subList().clear()' does so at once",
                                s.hasComment(f)
                                        ? null
                                        : s.replace(
                                                "Use 'subList().clear()'",
                                                f,
                                                "if (" + to + " > " + from + ") " + on + ".subList(" + from + ", " + to
                                                        + ").clear();"
                                        )
                        );
                    }
                    return super.visitForLoop(f, v);
                }
            }.run();
        }
    }

    static final class IfStatementMissingBreakInLoop extends Inspection {
        IfStatementMissingBreakInLoop() {
            super(
                    "IfStatementMissingBreakInLoop",
                    "performance",
                    Types.REQUIRED,
                    "`for (T x : all) if (x.equals(y)) found = true;`: nothing changes after the first match, so a "
                            + "`break`"
                            + " can follow. The fix adds it."
            );
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitForLoop(ForLoopTree f, Void v) {
                    if (counter(s, f) != null
                            && Scan.strip(f.getCondition()) instanceof BinaryTree c
                            && Scan.pure(c.getRightOperand()))
                        check(f.getStatement());
                    return super.visitForLoop(f, v);
                }

                @Override
                public Void visitEnhancedForLoop(EnhancedForLoopTree f, Void v) {
                    if (s.isArray(f.getExpression()) || s.isA(f.getExpression(), "java.util.Collection"))
                        check(f.getStatement());
                    return super.visitEnhancedForLoop(f, v);
                }

                private void check(StatementTree loop) {
                    List<? extends StatementTree> body = Scan.statements(loop);
                    if (body.size() != 1
                            || !(body.getFirst() instanceof IfTree t)
                            || t.getElseStatement() != null
                            || !quiet(t.getCondition()))
                        return;
                    List<? extends StatementTree> then = Scan.statements(t.getThenStatement());
                    if (then.size() != 1
                            || !(Scan.expression(then.getFirst()) instanceof AssignmentTree a)
                            || !(Scan.strip(a.getVariable()) instanceof IdentifierTree x)
                            || !(s.element(x) instanceof VariableElement e)
                            || e.getKind() == ElementKind.FIELD
                            || !constant(s, a.getExpression())
                            || Migrations.mentions(t.getCondition(), x.getName().toString()))
                        return;
                    String set = s.text(then.getFirst());
                    s.report(
                            t.getCondition(),
                            "Nothing changes after the first match: the loop can end there",
                            s.hasComment(t.getThenStatement())
                                    ? null
                                    : s.replace("Add 'break'", t.getThenStatement(), "{ " + set + " break; }")
                    );
                }

                /**
                 * True if evaluating {@code e} changes nothing: it calls nothing but {@code equals()} and the like.
                 */
                private boolean quiet(ExpressionTree e) {
                    e = Scan.strip(e);
                    return switch (e) {
                        case MethodInvocationTree m -> Set.of("equals", "equalsIgnoreCase", "isEmpty", "startsWith",
                                        "endsWith")
                                .contains(Scan.name(m))
                                && (Scan.receiver(m) == null || quiet(Scan.receiver(m)))
                                && m.getArguments().stream().allMatch(this::quiet);
                        case BinaryTree b -> quiet(b.getLeftOperand()) && quiet(b.getRightOperand());
                        case UnaryTree u when u.getKind() == Tree.Kind.LOGICAL_COMPLEMENT -> quiet(u.getExpression());
                        default -> Scan.pure(e);
                    };
                }
            }.run();
        }
    }

    static final class SlowListContainsAll extends Inspection {
        SlowListContainsAll() {
            super(
                    "SlowListContainsAll",
                    "performance",
                    Types.REQUIRED,
                    "`list.containsAll(other)`, which goes through the list for each element of the other: a `HashSet` "
                            + "of it"
                            + " does not. Lists written out in place and constants are left alone. The fix makes the "
                            + "set."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("containsAll")) return;
            new Found(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (NewerJava.calls(s, m, "java.util.List", "containsAll", 1)
                            && !small(Scan.receiver(m))
                            && !small(m.getArguments().getFirst()))
                        replace(
                                m,
                                "new " + NewerJava.named(s, "java.util.HashSet") + "<>(" + s.text(Scan.receiver(m))
                                        + ").containsAll(" + s.text(m.getArguments().getFirst()) + ")",
                                m,
                                "This goes through the list for each element: a 'HashSet' does not",
                                "Use a 'HashSet'"
                        );
                    return super.visitMethodInvocation(m, v);
                }

                private boolean small(ExpressionTree e) {
                    return s.element(Scan.strip(e)) instanceof VariableElement x
                            && x.getModifiers().containsAll(Set.of(Modifier.STATIC, Modifier.FINAL))
                            || Scan.callsStatic(Scan.strip(e), "List", "of")
                            || Scan.callsStatic(Scan.strip(e), "Set", "of")
                            || Scan.callsStatic(Scan.strip(e), "Arrays", "asList");
                }
            }.report();
        }
    }
}
