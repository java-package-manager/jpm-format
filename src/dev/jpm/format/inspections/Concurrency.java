package dev.jpm.format.inspections;

import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.IfTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.StatementTree;
import com.sun.source.tree.SynchronizedTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreePath;
import dev.jpm.format.api.Fix;

import javax.lang.model.element.Element;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import java.util.List;
import java.util.Set;

/**
 * Inspections of code that several threads run.
 */
final class Concurrency {
    private Concurrency() {
    }

    static List<Inspection> all() {
        return List.of(
                new DoubleCheckedLocking(),
                new SynchronizeOnValueBasedClass(),
                new AtomicFieldUpdaterIssues(),
                new WaitNotInLoop()
        );
    }

    static final class DoubleCheckedLocking extends Inspection {
        DoubleCheckedLocking() {
            super(
                    "DoubleCheckedLocking",
                    "correctness",
                    Types.NONE,
                    "Double-checked locking, `if (f == null) synchronized (lock) { if (f == null) f = ...; }`, on a "
                            + "field"
                            + " that is not `volatile`: another thread may see the object before what its constructor"
                            + " wrote. The fix makes the field `volatile`."
            );
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitIf(IfTree outer, Void v) {
                    List<? extends StatementTree> then = Scan.statements(outer.getThenStatement());
                    if (then.size() == 1 && then.getFirst() instanceof SynchronizedTree sync)
                        for (StatementTree t : sync.getBlock().getStatements())
                            if (t instanceof IfTree inner && Scan.same(outer.getCondition(), inner.getCondition())) {
                                check(inner);
                                break;
                            }
                    return super.visitIf(outer, v);
                }

                private void check(IfTree inner) {
                    String name = field(inner.getCondition());
                    if (name == null
                            || !Flow.contains(
                                    inner.getThenStatement(),
                                    t -> t instanceof AssignmentTree a && name.equals(name(a.getVariable()))
                            ))
                        return;
                    VariableTree f = declaration(name);
                    if (f == null || f.getModifiers().getFlags().contains(Modifier.VOLATILE)) return;
                    Tree outer = getCurrentPath().getLeaf();
                    Fix fix = f.getModifiers().getFlags().contains(Modifier.FINAL) || f.getType() == null
                            ? null
                            : Fix.insert("Make '" + name + "' volatile", s.start(f.getType()), "volatile ");
                    s.report(
                            Scan.strip(((IfTree) outer).getCondition()),
                            "Double-checked locking on '" + name + "', which is not volatile",
                            fix
                    );
                }

                /**
                 * The name of the field that a condition such as {@code f == null} or {@code !f} looks at, or null.
                 */
                private String field(ExpressionTree condition) {
                    ExpressionTree e = Scan.strip(condition);
                    if (e instanceof UnaryTree u && u.getKind() == Tree.Kind.LOGICAL_COMPLEMENT)
                        return name(u.getExpression());
                    if (e instanceof BinaryTree b && b.getKind() == Tree.Kind.EQUAL_TO) {
                        if (Scan.isNull(b.getRightOperand())) return name(b.getLeftOperand());
                        if (Scan.isNull(b.getLeftOperand())) return name(b.getRightOperand());
                    }
                    return null;
                }

                private String name(ExpressionTree e) {
                    ExpressionTree x = Scan.strip(e);
                    if (x instanceof IdentifierTree i) return i.getName().toString();
                    if (x instanceof MemberSelectTree m
                            && m.getExpression() instanceof IdentifierTree q
                            && (q.getName().contentEquals("this") || isAround(q.getName().toString())))
                        return m.getIdentifier().toString();
                    return null;
                }

                private boolean isAround(String type) {
                    for (TreePath p = getCurrentPath(); p != null; p = p.getParentPath())
                        if (p.getLeaf() instanceof ClassTree c && c.getSimpleName().contentEquals(type)) return true;
                    return false;
                }

                /**
                 * The field {@code name} of the classes around, or null if there is none or a local variable hides it.
                 */
                private VariableTree declaration(String name) {
                    for (TreePath p = getCurrentPath(); p != null; p = p.getParentPath()) {
                        if (p.getLeaf() instanceof MethodTree m
                                && Flow.contains(
                                        m,
                                        t -> t instanceof VariableTree x && x.getName().contentEquals(name)
                                ))
                            return null;
                        if (!(p.getLeaf() instanceof ClassTree c)) continue;
                        for (Tree t : c.getMembers())
                            if (t instanceof VariableTree x && x.getName().contentEquals(name)) return x;
                    }
                    return null;
                }
            }.run();
        }
    }

    static final class SynchronizeOnValueBasedClass extends Inspection {
        private static final Set<String> VALUE_BASED = Set.of(
                "java.lang.Boolean",
                "java.lang.Byte",
                "java.lang.Character",
                "java.lang.Double",
                "java.lang.Float",
                "java.lang.Integer",
                "java.lang.Long",
                "java.lang.ProcessHandle",
                "java.lang.Runtime.Version",
                "java.lang.Short",
                "java.time.Duration",
                "java.time.Instant",
                "java.time.LocalDate",
                "java.time.LocalDateTime",
                "java.time.LocalTime",
                "java.time.MonthDay",
                "java.time.OffsetDateTime",
                "java.time.OffsetTime",
                "java.time.Period",
                "java.time.Year",
                "java.time.YearMonth",
                "java.time.ZoneId",
                "java.time.ZoneOffset",
                "java.time.ZonedDateTime",
                "java.time.chrono.HijrahDate",
                "java.time.chrono.JapaneseDate",
                "java.time.chrono.MinguoDate",
                "java.time.chrono.ThaiBuddhistDate",
                "java.util.Optional",
                "java.util.OptionalDouble",
                "java.util.OptionalInt",
                "java.util.OptionalLong"
        );

        SynchronizeOnValueBasedClass() {
            super(
                    "SynchronizeOnValueBasedClass",
                    "correctness",
                    Types.REQUIRED,
                    "`synchronized` on an `Integer`, `Optional`, `LocalDate` or another value-based class of the JDK."
                            + " Equal values may be one object or several, so that it may lock too much or nothing, and"
                            + " future Java versions throw an exception."
            );
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitSynchronized(SynchronizedTree t, Void v) {
                    ExpressionTree lock = Scan.strip(t.getExpression());
                    TypeMirror type = s.type(lock);
                    if (type != null
                            && type.getKind() == TypeKind.DECLARED
                            && s.typeUtils().asElement(type) instanceof TypeElement e
                            && VALUE_BASED.contains(e.getQualifiedName().toString())) {
                        s.report(lock, "Synchronizing on a '" + e.getSimpleName() + "', which is a value-based class");
                    }
                    return super.visitSynchronized(t, v);
                }
            }.run();
        }
    }

    static final class AtomicFieldUpdaterIssues extends Inspection {
        AtomicFieldUpdaterIssues() {
            super(
                    "AtomicFieldUpdaterIssues",
                    "correctness",
                    Types.REQUIRED,
                    "`AtomicIntegerFieldUpdater.newUpdater` and those of `AtomicLongFieldUpdater` and"
                            + " `AtomicReferenceFieldUpdater` for a field that does not exist, is `static` or not"
                            + " `volatile`, has another type, or is private in another class: they throw an exception."
            );
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (Scan.name(m).equals("newUpdater")
                            && Calls.method(s, m) instanceof Element e
                            && e.getEnclosingElement() instanceof TypeElement updater
                            && updater.getQualifiedName().toString().startsWith("java.util.concurrent.atomic."))
                        check(m, updater.getSimpleName().toString());
                    return super.visitMethodInvocation(m, v);
                }

                private void check(MethodInvocationTree m, String updater) {
                    ExpressionTree last = m.getArguments().getLast();
                    String name = Scan.string(last);
                    TypeMirror owner = literal(m.getArguments().getFirst());
                    if (name == null
                            || owner == null
                            || !(s.typeUtils().asElement(owner) instanceof TypeElement type))
                        return;
                    VariableElement field = ElementFilter.fieldsIn(type.getEnclosedElements())
                            .stream()
                            .filter(f -> f.getSimpleName().contentEquals(name))
                            .findFirst()
                            .orElse(null);
                    String wrong = field == null
                            ? "'" + type.getSimpleName() + "' has no field '" + name + "'"
                            : problem(field, m, updater);
                    if (wrong != null) s.report(last, wrong);
                }

                private String problem(VariableElement field, MethodInvocationTree m, String updater) {
                    String name = "Field '" + field.getSimpleName() + "' ";
                    TypeMirror type = field.asType();
                    String wanted = switch (updater) {
                        case "AtomicIntegerFieldUpdater" -> type.getKind() == TypeKind.INT ? null : "int";
                        case "AtomicLongFieldUpdater" -> type.getKind() == TypeKind.LONG ? null : "long";
                        default -> {
                            TypeMirror value = m.getArguments().size() == 3 ? literal(m.getArguments().get(1)) : null;
                            yield value == null
                                    || s.typeUtils()
                                            .isSameType(s.typeUtils().erasure(value), s.typeUtils().erasure(type))
                                    ? null
                                    : Calls.shown(value);
                        }
                    };
                    if (wanted != null) return name + "is of type '" + Calls.shown(type) + "', not '" + wanted + "'";
                    if (field.getModifiers().contains(Modifier.STATIC)) return name + "is static";
                    if (!field.getModifiers().contains(Modifier.VOLATILE)) return name + "is not volatile";
                    if (field.getModifiers().contains(Modifier.PRIVATE)
                            && !outermost(field).equals(outermost(s.element(around()))))
                        return name + "is private in another class";
                    return null;
                }

                private Tree around() {
                    TreePath p = getCurrentPath();
                    while (!(p.getLeaf() instanceof ClassTree)) p = p.getParentPath();
                    return p.getLeaf();
                }

                private Element outermost(Element e) {
                    Element x = e;
                    while (x.getEnclosingElement() != null && !(x.getEnclosingElement() instanceof PackageElement))
                        x = x.getEnclosingElement();
                    return x;
                }

                /**
                 * The type a class literal names, or null for another expression.
                 */
                private TypeMirror literal(ExpressionTree e) {
                    return Scan.strip(e) instanceof MemberSelectTree c && c.getIdentifier().contentEquals("class")
                            ? s.type(c.getExpression())
                            : null;
                }
            }.run();
        }
    }

    static final class WaitNotInLoop extends Inspection {
        WaitNotInLoop() {
            super(
                    "WaitNotInLoop",
                    "suspicious",
                    Types.REQUIRED,
                    "`wait()` outside a loop. A thread may wake up without a `notify()`, or after another one has "
                            + "already"
                            + " taken what it waited for, so the condition must be checked again:"
                            + " `while (queue.isEmpty()) queue.wait();`. With a timeout, returning early is expected."
            );
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (Scan.calls(m, "wait", 0) && Calls.in(Calls.method(s, m), "java.lang.Object") && !looped())
                        s.report(m, "'wait()' may return early: check the condition again in a loop");
                    return super.visitMethodInvocation(m, v);
                }

                private boolean looped() {
                    for (TreePath p = getCurrentPath(); p != null; p = p.getParentPath()) {
                        if (Flow.loop(p.getLeaf())) return true;
                        if (p.getLeaf() instanceof MethodTree
                                || p.getLeaf() instanceof ClassTree
                                || p.getLeaf() instanceof LambdaExpressionTree)
                            return false;
                    }
                    return false;
                }
            }.run();
        }
    }
}
