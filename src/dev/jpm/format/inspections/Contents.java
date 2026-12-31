package dev.jpm.format.inspections;

import com.sun.source.tree.ArrayAccessTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.BlockTree;
import com.sun.source.tree.CaseTree;
import com.sun.source.tree.CompoundAssignmentTree;
import com.sun.source.tree.ContinueTree;
import com.sun.source.tree.ExpressionStatementTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.ForLoopTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.NewArrayTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.StatementTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreeScanner;
import dev.jpm.format.nullness.Constants;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Inspections of what goes into collections and arrays.
 */
final class Contents {
    private Contents() {
    }

    static List<Inspection> all() {
        return List.of(
                new OverwrittenKey(),
                new MismatchedContents.MismatchedStringBuilderQueryUpdate(),
                new MismatchedContents.MismatchedArrayReadWrite(),
                new SuspiciousListRemoveInLoop(),
                new SuspiciousSystemArraycopy(),
                new SuspiciousArrayMethodCall(),
                new SortedCollectionWithNonComparableKeys()
        );
    }

    /**
     * The local variables, parameters and fields that code in {@code t} assigns.
     */
    static Set<Element> assigned(Scan s, Tree t) {
        Set<Element> out = new HashSet<>();
        new TreeScanner<Void, Void>() {
            private void target(ExpressionTree e) {
                Element x = s.element(Scan.strip(e));
                if (x != null) out.add(x);
            }

            @Override
            public Void visitAssignment(AssignmentTree a, Void v) {
                target(a.getVariable());
                return super.visitAssignment(a, v);
            }

            @Override
            public Void visitCompoundAssignment(CompoundAssignmentTree a, Void v) {
                target(a.getVariable());
                return super.visitCompoundAssignment(a, v);
            }

            @Override
            public Void visitUnary(UnaryTree u, Void v) {
                switch (u.getKind()) {
                    case PREFIX_INCREMENT, PREFIX_DECREMENT, POSTFIX_INCREMENT, POSTFIX_DECREMENT -> target(
                            u.getExpression()
                    );
                    default -> {
                    }
                }
                return super.visitUnary(u, v);
            }
        }.scan(t, null);
        return out;
    }

    static boolean isLocal(Element e) {
        return e != null
                && switch (e.getKind()) {
                    case LOCAL_VARIABLE, PARAMETER, EXCEPTION_PARAMETER, RESOURCE_VARIABLE, BINDING_VARIABLE -> true;
                    default -> false;
                };
    }

    static final class OverwrittenKey extends Inspection {
        OverwrittenKey() {
            super(
                    "OverwrittenKey",
                    "correctness",
                    Types.REQUIRED,
                    "A key, element or index that is written twice in a row of `map.put(...)`, `set.add(...)` or"
                            + " `array[i] = ...` statements, so that the first value is lost, or given twice to"
                            + " `Map.of`, `Map.ofEntries` or `Set.of`, which throw then. Usually a copied line that was"
                            + " not changed."
            );
        }

        /**
         * A statement that puts something at {@code key} into {@code into}.
         */
        private record Put(ExpressionTree into, ExpressionTree key, ExpressionTree value) {
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitBlock(BlockTree b, Void v) {
                    statements(b.getStatements());
                    return super.visitBlock(b, v);
                }

                @Override
                public Void visitCase(CaseTree c, Void v) {
                    if (c.getStatements() != null) statements(c.getStatements());
                    return super.visitCase(c, v);
                }

                private void statements(List<? extends StatementTree> statements) {
                    Set<Object> seen = new HashSet<>();
                    ExpressionTree into = null;
                    for (StatementTree t : statements) {
                        Put put = t instanceof ExpressionStatementTree e ? put(e.getExpression()) : null;
                        if (put == null || into == null || !Scan.same(into, put.into())) seen.clear();
                        into = put == null ? null : put.into();
                        if (put == null) continue;
                        if (put.value() != null && mayReadOrAssign(put)) seen.clear();
                        Object key = key(put.key());
                        if (key != null && !seen.add(key)) {
                            s.report(
                                    put.key(),
                                    "'" + s.text(put.key()) + "' is written to '" + s.text(into)
                                            + "' again: the value before it is lost"
                            );
                        }
                    }
                }

                private Put put(ExpressionTree e) {
                    if (e instanceof AssignmentTree a
                            && Scan.strip(a.getVariable()) instanceof ArrayAccessTree x
                            && Scan.pure(x.getExpression()))
                        return new Put(x.getExpression(), x.getIndex(), a.getExpression());
                    if (!(e instanceof MethodInvocationTree m)) return null;
                    ExpressionTree r = Scan.receiver(m);
                    if (r == null || !Scan.pure(r)) return null;
                    List<? extends ExpressionTree> args = m.getArguments();
                    if (Scan.calls(m, "put", 2)
                            && s.isA(r, "java.util.Map")
                            && !s.isA(r, "java.util.IdentityHashMap"))
                        return new Put(r, args.getFirst(), args.get(1));
                    if (Scan.calls(m, "add", 1) && s.isA(r, "java.util.Set")) return new Put(r, args.getFirst(), null);
                    return null;
                }

                /**
                 * True if the value may depend on what was written before it, or changes a variable.
                 */
                private boolean mayReadOrAssign(Put put) {
                    Element into = s.element(Scan.strip(put.into()));
                    boolean local = isLocal(into);
                    return !assigned(s, put.value()).isEmpty()
                            || Flow.contains(put.value(), t -> t instanceof IdentifierTree i
                                    && into != null
                                    && into.equals(s.element(i))
                                    || t instanceof MemberSelectTree m && into != null && into.equals(s.element(m))
                                    || !local && (t instanceof MethodInvocationTree || t instanceof NewClassTree)
                                    || t instanceof LambdaExpressionTree);
                }

                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    String name = Scan.name(m);
                    boolean entries = name.equals("ofEntries");
                    if (name.equals("of") || entries) {
                        ExecutableElement method = Calls.method(s, m);
                        if (Calls.in(method, "java.util.Map")) factory(m, entries ? 1 : 2, entries);
                        else if (!entries && Calls.in(method, "java.util.Set")) factory(m, 1, false);
                    }
                    return super.visitMethodInvocation(m, v);
                }

                private void factory(MethodInvocationTree m, int step, boolean entries) {
                    Set<Object> seen = new HashSet<>();
                    for (int k = 0; k < m.getArguments().size(); k += step) {
                        ExpressionTree e = Scan.strip(m.getArguments().get(k));
                        if (entries) {
                            if (!Scan.calls(e, "entry", 2)) continue;
                            e = ((MethodInvocationTree) e).getArguments().getFirst();
                        }
                        Object key = key(e);
                        if (key != null && !seen.add(key)) {
                            s.report(
                                    e,
                                    "Duplicate '" + s.text(e) + "': '" + (step == 1 && !entries ? "Set" : "Map")
                                            + "." + Scan.name(m) + "()' throws an exception"
                            );
                        }
                    }
                }

                /**
                 * What tells the key from others: its constant value with its type, or the variable it is in.
                 */
                private Object key(ExpressionTree expression) {
                    ExpressionTree e = Scan.strip(expression);
                    Object value = Constants.of(s.types(), e);
                    if (value != null) return List.of(value, String.valueOf(s.primitive(e)));
                    if (e instanceof LiteralTree l && l.getValue() != null) return l.getValue();
                    Element x = s.element(e);
                    if (x == null) return null;
                    if (x.getKind() == ElementKind.ENUM_CONSTANT) return x;
                    return e instanceof IdentifierTree && isLocal(x) ? x : null;
                }
            }.run();
        }
    }

    static final class SuspiciousListRemoveInLoop extends Inspection {
        SuspiciousListRemoveInLoop() {
            super(
                    "SuspiciousListRemoveInLoop",
                    "correctness",
                    Types.REQUIRED,
                    "`list.remove(i)` in a loop that counts `i` up: the next element takes the removed one's place and "
                            + "is"
                            + " skipped. Not reported if the loop ends after it, changes `i` itself or adds to the "
                            + "list."
                            + " `removeIf`, an iterator or counting down work."
            );
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (Scan.calls(m, "remove", 1)
                            && Scan.receiver(m) != null
                            && Scan.strip(m.getArguments().getFirst()) instanceof IdentifierTree i
                            && s.primitive(i) == TypeKind.INT
                            && s.isA(Scan.receiver(m), "java.util.List"))
                        check(m, s.element(i), i.getName().toString());
                    return super.visitMethodInvocation(m, v);
                }

                private void check(MethodInvocationTree m, Element index, String name) {
                    TreePath p = getCurrentPath();
                    for (; p != null; p = p.getParentPath()) {
                        Tree t = p.getLeaf();
                        if (t instanceof LambdaExpressionTree || t instanceof ReturnTree) return;
                        TreePath up = p.getParentPath();
                        if (up == null) return;
                        List<? extends StatementTree> siblings = switch (up.getLeaf()) {
                            case BlockTree b -> b.getStatements();
                            case CaseTree c when c.getStatements() != null -> c.getStatements();
                            default -> List.of();
                        };
                        int at = siblings.indexOf(t);
                        for (int k = at + 1; at >= 0 && k < siblings.size(); k++)
                            if (leaves(siblings.get(k))) return;
                        if (t instanceof ForLoopTree f && counts(f, index)) {
                            if (assigned(s, f.getStatement()).contains(index) || adds(f, m)) return;
                            s.report(m, "Removing '" + name + "' in a loop that counts up skips the next element");
                            return;
                        }
                    }
                }

                private boolean leaves(StatementTree t) {
                    return Flow.jumps(t) && !(Flow.last(t) instanceof ContinueTree);
                }

                private boolean counts(ForLoopTree f, Element index) {
                    return f.getUpdate().size() == 1 && Loops.step(s, f.getUpdate().getFirst(), index) > 0;
                }

                private boolean adds(ForLoopTree f, MethodInvocationTree remove) {
                    ExpressionTree list = Scan.receiver(remove);
                    return Flow.contains(f.getStatement(), t -> t instanceof MethodInvocationTree x
                            && Scan.name(x).startsWith("add")
                            && Scan.receiver(x) != null
                            && Scan.same(Scan.receiver(x), list));
                }
            }.run();
        }
    }

    /**
     * The lengths of the arrays that local variables are only ever assigned once, where they are created.
     */
    private static Map<Element, Long> lengths(Scan s) {
        Map<Element, Long> out = new HashMap<>();
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitVariable(VariableTree t, Void v) {
                if (t.getInitializer() != null && Scan.strip(t.getInitializer()) instanceof NewArrayTree a) {
                    Object n = a.getInitializers() != null
                            ? Long.valueOf(a.getInitializers().size())
                            : a.getDimensions().isEmpty()
                                    ? null
                                    : Constants.of(s.types(), a.getDimensions().getFirst());
                    Element e = s.element(t);
                    if (e != null && e.getKind() == ElementKind.LOCAL_VARIABLE && n instanceof Long length)
                        out.put(e, length);
                }
                return super.visitVariable(t, v);
            }
        }.scan(s.root(), null);
        if (!out.isEmpty()) out.keySet().removeAll(assigned(s, s.root()));
        return out;
    }

    static final class SuspiciousSystemArraycopy extends Inspection {
        SuspiciousSystemArraycopy() {
            super(
                    "SuspiciousSystemArraycopy",
                    "correctness",
                    Types.REQUIRED,
                    "`System.arraycopy` that always throws: with something that is no array, between arrays of "
                            + "different"
                            + " primitive types or whose elements exclude each other, or of more elements than an array"
                            + " created with a known length has. Unlike IntelliJ, copying within an array is not"
                            + " reported: it works, also where the ranges overlap."
            );
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                private Map<Element, Long> lengths;

                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (Scan.calls(m, "arraycopy", 5) && Calls.in(Calls.method(s, m), "java.lang.System")) check(m);
                    return super.visitMethodInvocation(m, v);
                }

                private void check(MethodInvocationTree m) {
                    List<? extends ExpressionTree> a = m.getArguments();
                    ExpressionTree from = a.getFirst(), to = a.get(2);
                    if (isNoArray(from) || isNoArray(to)) {
                        ExpressionTree wrong = isNoArray(from) ? from : to;
                        s.report(wrong, "'" + s.text(wrong) + "' is not an array");
                        return;
                    }
                    if (s.type(from) instanceof ArrayType x
                            && s.type(to) instanceof ArrayType y
                            && differ(x.getComponentType(), y.getComponentType())) {
                        s.report(
                                to,
                                "Elements of '" + Calls.shown(x) + "' cannot be copied to '" + Calls.shown(y) + "'"
                        );
                        return;
                    }
                    if (!(Constants.of(s.types(), a.get(4)) instanceof Long n)) return;
                    if (tooLong(from, a.get(1), n)) s.report(a.get(4), "More elements than '" + s.text(from) + "' has");
                    else if (tooLong(to, a.get(3), n))
                        s.report(a.get(4), "More elements than '" + s.text(to) + "' has");
                }

                private boolean isNoArray(ExpressionTree e) {
                    return s.type(e) instanceof DeclaredType d
                            && d.getKind() == TypeKind.DECLARED
                            && !s.types().is(d, "java.lang.Object")
                            && !s.types().is(d, "java.io.Serializable")
                            && !s.types().is(d, "java.lang.Cloneable");
                }

                private boolean differ(TypeMirror x, TypeMirror y) {
                    if (x.getKind().isPrimitive() || y.getKind().isPrimitive()) return x.getKind() != y.getKind();
                    return Calls.neverEqual(s, x, y);
                }

                private boolean tooLong(ExpressionTree array, ExpressionTree from, long count) {
                    if (lengths == null) lengths = lengths(s);
                    Long length = lengths.get(s.element(Scan.strip(array)));
                    return length != null
                            && Constants.of(s.types(), from) instanceof Long start
                            && start + count > length;
                }
            }.run();
        }
    }

    static final class SuspiciousArrayMethodCall extends Inspection {
        private static final Set<String> METHODS = Set.of("fill", "binarySearch", "equals", "mismatch");

        SuspiciousArrayMethodCall() {
            super(
                    "SuspiciousArrayMethodCall",
                    "correctness",
                    Types.REQUIRED,
                    "`Arrays.fill` and `Arrays.binarySearch` with a value that the array cannot have, such as an `int`"
                            + " for a `String[]`, and `Arrays.equals` and `Arrays.mismatch` of arrays whose elements "
                            + "are"
                            + " never equal. These methods take any object, so that it compiles."
            );
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    String name = Scan.name(m);
                    if (METHODS.contains(name)
                            && Calls.method(s, m) instanceof ExecutableElement e
                            && Calls.in(e, "java.util.Arrays"))
                        check(m, name, e);
                    return super.visitMethodInvocation(m, v);
                }

                private void check(MethodInvocationTree m, String name, ExecutableElement e) {
                    List<? extends VariableElement> params = e.getParameters();
                    int other = -1;
                    if (name.equals("equals") || name.equals("mismatch")) {
                        for (int k = 1; k < params.size(); k++)
                            if (params.get(k).asType().getKind() == TypeKind.ARRAY) other = k;
                    } else {
                        other = params.size() >= 4 ? 3 : 1;
                    }
                    ExpressionTree first = m.getArguments().getFirst();
                    if (other < 0
                            || !(params.getFirst().asType() instanceof ArrayType declared)
                            || declared.getComponentType().getKind().isPrimitive()
                            || !(s.type(first) instanceof ArrayType array)
                            || getCurrentPath().getParentPath().getLeaf() instanceof MethodInvocationTree up
                                    && Scan.name(up).equals("assertFalse"))
                        return;
                    ExpressionTree arg = m.getArguments().get(other);
                    TypeMirror given = s.type(arg);
                    TypeMirror element = params.get(other).asType().getKind() == TypeKind.ARRAY
                            ? given instanceof ArrayType b ? b.getComponentType() : null
                            : given;
                    if (element == null || !Calls.neverEqual(s, array.getComponentType(), element)) return;
                    s.report(
                            arg,
                            element == given
                                    ? "'" + Calls.shown(array) + "' cannot contain a '" + Calls.shown(given) + "'"
                                    : "Elements of '" + Calls.shown(array) + "' and '" + Calls.shown(given)
                                            + "' are never equal"
                    );
                }
            }.run();
        }
    }

    static final class SortedCollectionWithNonComparableKeys extends Inspection {
        private static final Set<String> SORTED = Set.of(
                "java.util.TreeSet",
                "java.util.TreeMap",
                "java.util.PriorityQueue",
                "java.util.concurrent.ConcurrentSkipListSet",
                "java.util.concurrent.ConcurrentSkipListMap",
                "java.util.concurrent.PriorityBlockingQueue"
        );

        SortedCollectionWithNonComparableKeys() {
            super(
                    "SortedCollectionWithNonComparableKeys",
                    "correctness",
                    Types.REQUIRED,
                    "A `TreeSet`, `TreeMap`, `PriorityQueue` or another sorted collection created without a comparator"
                            + " for elements that are not `Comparable`: adding one throws a `ClassCastException`."
                            + " Collections of `Object` and of type variables are not reported."
            );
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitNewClass(NewClassTree n, Void v) {
                    if (n.getClassBody() == null
                            && s.type(n) instanceof DeclaredType d
                            && d.asElement() instanceof TypeElement type
                            && SORTED.contains(type.getQualifiedName().toString())
                            && !d.getTypeArguments().isEmpty()
                            && d.getTypeArguments().getFirst() instanceof DeclaredType key
                            && key.getKind() == TypeKind.DECLARED
                            && !s.types().is(key, "java.lang.Object")
                            && !s.isA(key, "java.lang.Comparable")
                            && s.element(n) instanceof ExecutableElement constructor
                            && isNaturallyOrdered(constructor)) {
                        s.report(
                                n,
                                "'" + Calls.shown(key) + "' is not Comparable: this '" + type.getSimpleName()
                                        + "' needs a comparator"
                        );
                    }
                    return super.visitNewClass(n, v);
                }

                /**
                 * True if nothing the constructor takes may say how to compare.
                 */
                private boolean isNaturallyOrdered(ExecutableElement constructor) {
                    return constructor.getParameters().stream().allMatch(p -> p.asType().getKind().isPrimitive());
                }
            }.run();
        }
    }
}
