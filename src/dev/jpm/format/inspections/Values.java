package dev.jpm.format.inspections;

import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.BlockTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompoundAssignmentTree;
import com.sun.source.tree.ConditionalExpressionTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreeScanner;
import dev.jpm.format.api.Fix;
import dev.jpm.format.nullness.Constants;

import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Inspections of values that end up where they do not belong, or are compared with what they never equal.
 */
final class Values {
    private Values() {
    }

    static List<Inspection> all() {
        return List.of(
                new CopyConstructorMissesField(),
                new SuspiciousIntegerDivAssignment(),
                new SuspiciousNameCombination(),
                new StringEqualsCharSequence(),
                new EqualsOnSuspiciousObject(),
                new InvalidComparatorMethodReference(),
                new PrimitiveArrayArgumentToVariableArgMethod(),
                new SuspiciousReturnByteInputStream()
        );
    }

    static final class CopyConstructorMissesField extends Inspection {
        CopyConstructorMissesField() {
            super(
                    "CopyConstructorMissesField",
                    "suspicious",
                    Types.REQUIRED,
                    "A copy constructor, `Point(Point other)`, that does nothing with some of the class's fields. Not"
                            + " reported: `static` and `transient` fields and `final` ones with an initializer, those "
                            + "that"
                            + " start as a literal such as `null` or `0`, as caches do, and"
                            + " constructors that keep the other object, pass it on or call other methods of theirs."
            );
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitClass(ClassTree c, Void v) {
                    if (c.getKind() == Tree.Kind.CLASS)
                        for (Tree t : c.getMembers())
                            if (t instanceof MethodTree m && isCopy(c, m)) check(c, m);
                    return super.visitClass(c, v);
                }

                private boolean isCopy(ClassTree c, MethodTree m) {
                    if (!m.getName().contentEquals("<init>") || m.getParameters().size() != 1 || m.getBody() == null)
                        return false;
                    Element type = s.element(c);
                    return s.type(m.getParameters().getFirst()) instanceof DeclaredType d && d.asElement().equals(type);
                }

                private void check(ClassTree c, MethodTree m) {
                    Element other = s.element(m.getParameters().getFirst());
                    Set<String> names = new HashSet<>();
                    if (!onlyCopies(m, other, names)) return;
                    List<String> missed = new ArrayList<>();
                    for (Tree t : c.getMembers()) {
                        if (!(t instanceof VariableTree f)) continue;
                        Set<Modifier> flags = f.getModifiers().getFlags();
                        if (!flags.contains(Modifier.STATIC)
                                && !flags.contains(Modifier.TRANSIENT)
                                && !(flags.contains(Modifier.FINAL) && f.getInitializer() != null)
                                && !(f.getInitializer() != null
                                        && Scan.strip(f.getInitializer()) instanceof LiteralTree)
                                && !names.contains(f.getName().toString()))
                            missed.add("'" + f.getName() + "'");
                    }
                    if (missed.isEmpty()) return;
                    int from = s.source().indexOf(c.getSimpleName().toString(), afterModifiers(m));
                    s.report(
                            from,
                            from + c.getSimpleName().length(),
                            "Copy constructor does not copy field" + (missed.size() == 1 ? " " : "s ")
                                    + String.join(", ", missed),
                            null
                    );
                }

                private int afterModifiers(MethodTree m) {
                    return Math.max(s.start(m), s.end(m.getModifiers()));
                }

                /**
                 * True if the constructor only reads members of {@code other} and calls none of its own methods. The names it
                 * mentions are added to {@code names}.
                 */
                private boolean onlyCopies(MethodTree m, Element other, Set<String> names) {
                    boolean[] only = {true};
                    boolean[] reads = {false};
                    boolean[] passed = {false};
                    new TreeScanner<Void, Void>() {
                        @Override
                        public Void visitMemberSelect(MemberSelectTree t, Void v) {
                            names.add(t.getIdentifier().toString());
                            if (t.getExpression() instanceof IdentifierTree i && other.equals(s.element(i))) {
                                reads[0] = true;
                                return null;
                            }
                            return super.visitMemberSelect(t, v);
                        }

                        @Override
                        public Void visitIdentifier(IdentifierTree i, Void v) {
                            names.add(i.getName().toString());
                            if (other.equals(s.element(i)) || i.getName().contentEquals("this")) only[0] = false;
                            return null;
                        }

                        @Override
                        public Void visitAssignment(AssignmentTree a, Void v) {
                            own(a.getVariable());
                            return super.scan(a.getExpression(), v);
                        }

                        private void own(ExpressionTree target) {
                            if (target instanceof MemberSelectTree t
                                    && t.getExpression() instanceof IdentifierTree i
                                    && i.getName().contentEquals("this"))
                                names.add(t.getIdentifier().toString());
                            else scan(target, null);
                        }

                        @Override
                        public Void visitMethodInvocation(MethodInvocationTree t, Void v) {
                            ExpressionTree r = Scan.receiver(t);
                            if (Scan.name(t).equals("super") && r == null) {
                                for (ExpressionTree a : t.getArguments()) {
                                    if (Scan.strip(a) instanceof IdentifierTree i && other.equals(s.element(i)))
                                        passed[0] = true;
                                    else scan(a, v);
                                }
                                return null;
                            }
                            if (r instanceof MemberSelectTree x
                                    && x.getExpression() instanceof IdentifierTree i
                                    && i.getName().contentEquals("this")) {
                                names.add(x.getIdentifier().toString());
                                return scan(t.getArguments(), v);
                            }
                            if (r == null
                                    && s.element(t) instanceof Element e
                                    && !e.getModifiers().contains(Modifier.STATIC))
                                only[0] = false;
                            return super.visitMethodInvocation(t, v);
                        }
                    }.scan(m.getBody(), null);
                    return only[0] && (reads[0] || !passed[0]);
                }
            }.run();
        }
    }

    static final class SuspiciousIntegerDivAssignment extends Inspection {
        SuspiciousIntegerDivAssignment() {
            super(
                    "SuspiciousIntegerDivAssignment",
                    "correctness",
                    Types.REQUIRED,
                    "`x *= a / b` with integers: the division drops the fraction before it is multiplied, so that"
                            + " `x *= 3 / 2` changes nothing. Not reported for constants that divide evenly and"
                            + " for `a * b / c`, which multiplies first. The fix"
                            + " divides as `double`."
            );
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitCompoundAssignment(CompoundAssignmentTree a, Void v) {
                    if (a.getKind() == Tree.Kind.MULTIPLY_ASSIGNMENT
                            && Scan.strip(a.getExpression()) instanceof BinaryTree b
                            && b.getKind() == Tree.Kind.DIVIDE
                            && integral(b)
                            && Scan.strip(b.getLeftOperand()).getKind() != Tree.Kind.MULTIPLY) {
                        Object x = Constants.of(s.types(), b.getLeftOperand());
                        Object y = Constants.of(s.types(), b.getRightOperand());
                        boolean exact = x instanceof Long n && y instanceof Long d && d != 0 && n % d == 0;
                        if (!exact) {
                            s.report(
                                    b,
                                    "Integer division drops the fraction before the multiplication",
                                    Fix.insert("Divide as double", s.start(b), "(double) ")
                            );
                        }
                    }
                    return super.visitCompoundAssignment(a, v);
                }

                private boolean integral(BinaryTree b) {
                    TypeKind k = s.primitive(b);
                    return k == TypeKind.INT || k == TypeKind.LONG;
                }
            }.run();
        }
    }

    static final class SuspiciousNameCombination extends Inspection {
        private static final List<Set<String>> GROUPS = List.of(
                Set.of("x", "width", "left", "right"), Set.of("y", "height", "top", "bottom")
        );

        SuspiciousNameCombination() {
            super(
                    "SuspiciousNameCombination",
                    "suspicious",
                    Types.OPTIONAL,
                    "A variable or parameter whose name says that it is horizontal (`x`, `width`, `left`, `right`) "
                            + "given"
                            + " one that is vertical (`y`, `height`, `top`, `bottom`), or the other way round:"
                            + " `int y = x`. Arguments are only checked with types, for methods that take one of each."
                            + " Not reported: values that are swapped, and arguments that the same code also passes the"
                            + " right way round, as for a chart that can be turned."
            );
        }

        /**
         * The group that the words of {@code name} are in, or -1 if there is none or more than one.
         */
        private static int group(String name) {
            int found = -1;
            for (String word : name.split("(?<=[a-z0-9])(?=[A-Z])|[_\\d]+")) {
                for (int k = 0; k < GROUPS.size(); k++) {
                    if (!GROUPS.get(k).contains(word.toLowerCase(Locale.ROOT))) continue;
                    if (found >= 0 && found != k) return -1;
                    found = k;
                }
            }
            return found;
        }

        private static String name(ExpressionTree e) {
            return switch (Scan.strip(e)) {
                case IdentifierTree i -> i.getName().toString();
                case MemberSelectTree m -> m.getIdentifier().toString();
                default -> "";
            };
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitVariable(VariableTree t, Void v) {
                    if (t.getInitializer() != null) check(t.getName().toString(), t.getInitializer(), "assigned to");
                    return super.visitVariable(t, v);
                }

                @Override
                public Void visitAssignment(AssignmentTree a, Void v) {
                    if (!isSwap(a)) check(name(a.getVariable()), a.getExpression(), "assigned to");
                    return super.visitAssignment(a, v);
                }

                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    arguments(s.element(m), m.getArguments());
                    return super.visitMethodInvocation(m, v);
                }

                @Override
                public Void visitNewClass(NewClassTree n, Void v) {
                    arguments(s.element(n), n.getArguments());
                    return super.visitNewClass(n, v);
                }

                private void arguments(Element method, List<? extends ExpressionTree> args) {
                    if (!(method instanceof ExecutableElement e)
                            || Calls.in(e, "java.lang.Math")
                            || Calls.in(e, "java.lang.StrictMath"))
                        return;
                    for (TreePath p = getCurrentPath(); p != null; p = p.getParentPath())
                        if (p.getLeaf() instanceof MethodTree m && e.equals(s.element(m))) return;
                    Set<Integer> groups = new HashSet<>();
                    for (VariableElement p : e.getParameters()) groups.add(group(p.getSimpleName().toString()));
                    if (!groups.containsAll(Set.of(0, 1))) return;
                    long named = args.stream().filter(a -> group(name(a)) >= 0).count();
                    if (named < 2) return;
                    for (int k = 0; k < Math.min(e.getParameters().size(), args.size()); k++)
                        if (!isAlsoPassedRight(e, args.get(k)))
                            check(e.getParameters().get(k).getSimpleName().toString(), args.get(k), "passed as");
                }

                /**
                 * True if the code around passes {@code value} to a method of the same name where its name fits.
                 */
                private boolean isAlsoPassedRight(ExecutableElement method, ExpressionTree value) {
                    TreePath around = getCurrentPath();
                    while (around.getParentPath() != null
                            && !(around.getLeaf() instanceof MethodTree)
                            && !(around.getLeaf() instanceof ClassTree))
                        around = around.getParentPath();
                    return Flow.contains(around.getLeaf(), t -> switch (t) {
                        case MethodInvocationTree m -> fits(m, m.getArguments(), method, value);
                        case NewClassTree n -> fits(n, n.getArguments(), method, value);
                        default -> false;
                    });
                }

                private boolean fits(
                        Tree call,
                        List<? extends ExpressionTree> args,
                        ExecutableElement method,
                        ExpressionTree value
                ) {
                    if (args.stream().noneMatch(a -> Scan.same(a, value))
                            || !(s.element(call) instanceof ExecutableElement e)
                            || !e.getSimpleName().equals(method.getSimpleName())
                            || !e.getEnclosingElement().equals(method.getEnclosingElement()))
                        return false;
                    for (int k = 0; k < Math.min(e.getParameters().size(), args.size()); k++)
                        if (Scan.same(args.get(k), value)
                                && group(e.getParameters().get(k).getSimpleName().toString()) == group(name(value)))
                            return true;
                    return false;
                }

                /**
                 * True if a statement after {@code a} assigns the variable that it reads.
                 */
                private boolean isSwap(AssignmentTree a) {
                    TreePath statement = getCurrentPath().getParentPath();
                    if (!(statement.getParentPath().getLeaf() instanceof BlockTree b)) return false;
                    int at = b.getStatements().indexOf(statement.getLeaf());
                    String read = name(a.getExpression());
                    return b.getStatements().stream()
                            .skip(at + 1L)
                            .anyMatch(
                                    t -> Scan.expression(t) instanceof AssignmentTree x
                                            && name(x.getVariable()).equals(read)
                            );
                }

                private void check(String target, ExpressionTree value, String how) {
                    int to = group(target), from = group(name(value));
                    TypeMirror type = s.type(value);
                    if (to >= 0 && from >= 0 && to != from && (type == null || type.getKind().isPrimitive()))
                        s.report(value, "'" + name(value) + "' should probably not be " + how + " '" + target + "'");
                }
            }.run();
        }
    }

    static final class StringEqualsCharSequence extends Inspection {
        StringEqualsCharSequence() {
            super(
                    "StringEqualsCharSequence",
                    "correctness",
                    Types.REQUIRED,
                    "`string.equals(sequence)` with a `CharSequence`, which is false for every one that is not a"
                            + " `String`, whatever it contains. The fix calls `contentEquals`, which compares the"
                            + " characters. A `StringBuilder` is reported by `EqualsBetweenInconvertibleTypes`."
            );
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    ExpressionTree r = Scan.receiver(m);
                    if (Scan.calls(m, "equals", 1)
                            && r != null
                            && s.is(r, "java.lang.String")
                            && s.is(m.getArguments().getFirst(), "java.lang.CharSequence")) {
                        int name = s.end(m.getMethodSelect()) - "equals".length();
                        s.report(
                                m,
                                "'String.equals()' with a 'CharSequence', which is only true for a String",
                                Fix.replace("Use contentEquals()", name, name + "equals".length(), "contentEquals")
                        );
                    }
                    return super.visitMethodInvocation(m, v);
                }
            }.run();
        }
    }

    static final class EqualsOnSuspiciousObject extends Inspection {
        private static final Set<String> NUMBERS = Set.of("AtomicBoolean", "AtomicInteger", "AtomicLong");

        EqualsOnSuspiciousObject() {
            super(
                    "EqualsOnSuspiciousObject",
                    "correctness",
                    Types.REQUIRED,
                    "`a.equals(b)` on a `StringBuilder`, `StringBuffer` or a class of `java.util.concurrent.atomic`."
                            + " These do not override `equals`, so that it is only true for the same object. The fix"
                            + " compares the contents where it is known how. The argument of `assertFalse` is not"
                            + " reported."
            );
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    ExpressionTree r = Scan.receiver(m);
                    if (r != null
                            && Scan.calls(m, "equals", 1)
                            && Calls.in(Calls.method(s, m), "java.lang.Object")
                            && s.type(r) instanceof DeclaredType d
                            && d.asElement() instanceof TypeElement type
                            && !Calls.expectedFalse(getCurrentPath()))
                        check(m, r, type);
                    return super.visitMethodInvocation(m, v);
                }

                private void check(MethodInvocationTree m, ExpressionTree r, TypeElement type) {
                    String qualified = type.getQualifiedName().toString(), name = type.getSimpleName().toString();
                    boolean builder = qualified.equals("java.lang.StringBuilder")
                            || qualified.equals("java.lang.StringBuffer");
                    if (!builder && !qualified.startsWith("java.util.concurrent.atomic.")) return;
                    ExpressionTree arg = m.getArguments().getFirst();
                    TypeMirror given = s.type(arg);
                    if (given == null || Calls.neverEqual(s, s.type(r), given)) return;
                    String fixed = null;
                    if (s.is(arg, qualified)) {
                        String b = s.text(arg);
                        if (!(Scan.strip(arg) instanceof IdentifierTree)
                                && !(Scan.strip(arg) instanceof MemberSelectTree)
                                && !(Scan.strip(arg) instanceof MethodInvocationTree))
                            b = "(" + b + ")";
                        if (builder) fixed = s.text(r) + ".toString().equals(" + b + ".toString())";
                        else if (NUMBERS.contains(name)) fixed = s.text(r) + ".get() == " + b + ".get()";
                    }
                    if (fixed != null
                            && !builder
                            && parent() instanceof ExpressionTree p
                            && !(p instanceof ParenthesizedTree)
                            && !(p instanceof MethodInvocationTree))
                        fixed = "(" + fixed + ")";
                    s.report(
                            m,
                            "'" + name + "' does not override 'equals()': this is only true for the same object",
                            fixed == null ? null : s.replace("Compare the contents", m, fixed)
                    );
                }
            }.run();
        }
    }

    static final class InvalidComparatorMethodReference extends Inspection {
        private static final Set<String> TYPES = Set.of(
                "java.lang.Double",
                "java.lang.Float",
                "java.lang.Integer",
                "java.lang.Long",
                "java.lang.Math",
                "java.lang.StrictMath"
        );
        private static final Set<String> METHODS = Set.of("max", "min", "sum");

        InvalidComparatorMethodReference() {
            super(
                    "InvalidComparatorMethodReference",
                    "correctness",
                    Types.REQUIRED,
                    "`Integer::max`, `Math::min` or `Integer::sum` used as a `Comparator`: it fits, as it makes an "
                            + "`int`"
                            + " of two, but does not say which one is greater."
            );
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitMemberReference(MemberReferenceTree r, Void v) {
                    if (METHODS.contains(r.getName().toString())
                            && s.is(r, "java.util.Comparator")
                            && s.element(r) instanceof ExecutableElement e
                            && TYPES.stream().anyMatch(t -> Calls.in(e, t)))
                        s.report(r, "'" + s.text(r) + "' is not a comparison");
                    return super.visitMemberReference(r, v);
                }
            }.run();
        }
    }

    static final class PrimitiveArrayArgumentToVariableArgMethod extends Inspection {
        /**
         * Classes whose methods hand the arguments on to a method that may well take a primitive array.
         */
        private static final Set<String> REFLECTIVE = Set.of(
                "java.lang.invoke.MethodHandle",
                "java.lang.invoke.VarHandle",
                "java.lang.reflect.Constructor",
                "java.lang.reflect.Method"
        );

        PrimitiveArrayArgumentToVariableArgMethod() {
            super(
                    "PrimitiveArrayArgumentToVariableArgMethod",
                    "suspicious",
                    Types.REQUIRED,
                    "A primitive array given to a method that takes any number of objects, `Arrays.asList(ints)` or"
                            + " `String.format(\"%s\", ints)`: it is one argument, not one for each element. The fix "
                            + "casts"
                            + " it to `Object`, which says so. Calls by reflection are not reported."
            );
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    check(s.element(m), m.getArguments());
                    return super.visitMethodInvocation(m, v);
                }

                @Override
                public Void visitNewClass(NewClassTree n, Void v) {
                    check(s.element(n), n.getArguments());
                    return super.visitNewClass(n, v);
                }

                private void check(Element method, List<? extends ExpressionTree> args) {
                    if (!(method instanceof ExecutableElement e)
                            || !e.isVarArgs()
                            || args.size() != e.getParameters().size()
                            || !(s.type(args.getLast()) instanceof ArrayType given)
                            || !given.getComponentType().getKind().isPrimitive()
                            || !(e.getParameters().getLast().asType() instanceof ArrayType wanted)
                            || wanted.getComponentType().getKind() == TypeKind.ARRAY
                            || wanted.getComponentType().getKind().isPrimitive()
                            || REFLECTIVE.stream().anyMatch(t -> Calls.in(e, t)))
                        return;
                    boolean object = s.types().is(wanted.getComponentType(), "java.lang.Object");
                    s.report(
                            args.getLast(),
                            "The '" + Calls.shown(given) + "' is passed as one argument, not as its elements",
                            object ? Fix.insert("Cast it to Object", s.start(args.getLast()), "(Object) ") : null
                    );
                }
            }.run();
        }
    }

    static final class SuspiciousReturnByteInputStream extends Inspection {
        SuspiciousReturnByteInputStream() {
            super(
                    "SuspiciousReturnByteInputStream",
                    "correctness",
                    Types.REQUIRED,
                    "A `byte` returned from an `InputStream`'s `read()`, which has to return 0 to 255: bytes from 128 "
                            + "on"
                            + " become negative, and 255 becomes -1, the end of the stream. The fix adds `& 0xFF`."
            );
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitReturn(ReturnTree r, Void v) {
                    if (r.getExpression() != null && isRead()) check(r.getExpression());
                    return super.visitReturn(r, v);
                }

                private boolean isRead() {
                    for (TreePath p = getCurrentPath(); p != null; p = p.getParentPath()) {
                        if (p.getLeaf() instanceof LambdaExpressionTree) return false;
                        if (p.getLeaf() instanceof MethodTree m) {
                            return m.getName().contentEquals("read")
                                    && m.getParameters().isEmpty()
                                    && s.element(m) instanceof ExecutableElement e
                                    && e.getReturnType().getKind() == TypeKind.INT
                                    && s.isA(e.getEnclosingElement().asType(), "java.io.InputStream");
                        }
                    }
                    return false;
                }

                private void check(ExpressionTree expression) {
                    ExpressionTree e = Scan.strip(expression);
                    if (e instanceof ConditionalExpressionTree c) {
                        check(c.getTrueExpression());
                        check(c.getFalseExpression());
                    } else if (s.primitive(e) == TypeKind.BYTE && Constants.of(s.types(), e) == null) {
                        boolean wrap = e instanceof AssignmentTree || e instanceof CompoundAssignmentTree;
                        String text = s.text(e);
                        s.report(
                                e,
                                "A byte returned from 'read()' is negative from 128 on",
                                s.replace("Add & 0xFF", e, (wrap ? "(" + text + ")" : text) + " & 0xFF")
                        );
                    }
                }
            }.run();
        }
    }
}
