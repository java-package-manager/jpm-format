package dev.jpm.format.inspections;

import com.sun.source.tree.ArrayAccessTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.CompoundAssignmentTree;
import com.sun.source.tree.EnhancedForLoopTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.ForLoopTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.IfTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.StatementTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.TypeCastTree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.tree.WhileLoopTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import dev.jpm.format.api.Severity;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import java.util.List;
import java.util.Map;

/**
 * Inspections of work done one element at a time, or on objects, that one call or a primitive does at once.
 */
final class Bulk {
    private Bulk() {
    }

    static List<Inspection> all() {
        return List.of(
                new SlowAbstractSetRemoveAll(),
                new UseBulkOperation(),
                new ManualArrayToCollectionCopy(),
                new ManualArrayCopy(),
                new ReplaceInefficientStreamCount(),
                new WrapperTypeMayBePrimitive(),
                new EnumKeys("MapReplaceableByEnumMap", "HashMap", "EnumMap", "java.util.Map"),
                new EnumKeys("SetReplaceableByEnumSet", "HashSet", "EnumSet", "java.util.Set")
        );
    }

    /**
     * True if {@code a} and {@code b} are known and the same.
     */
    private static boolean same(Scan s, TypeMirror a, TypeMirror b) {
        return a != null && b != null && s.typeUtils().isSameType(a, b);
    }

    static final class SlowAbstractSetRemoveAll extends Inspection {
        SlowAbstractSetRemoveAll() {
            super(
                    "SlowAbstractSetRemoveAll",
                    "performance",
                    Types.REQUIRED,
                    "`set.removeAll(list)`: if the set is not larger than the list, `AbstractSet` calls "
                            + "`list.contains()` for each element of the set, which searches the whole list. "
                            + "`list.forEach(set::remove)` always asks the set. The fix rewrites a statement."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions(".removeAll(")) return;
            new Visitor(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (Scan.calls(m, "removeAll", 1)
                            && Scan.receiver(m) != null
                            && isSet(Scan.receiver(m))
                            && s.isA(m.getArguments().getFirst(), "java.util.List")
                            && !isSmall(m.getArguments().getFirst())) {
                        ExpressionTree set = Scan.receiver(m), list = m.getArguments().getFirst();
                        boolean simple = parent().getKind() == Tree.Kind.EXPRESSION_STATEMENT
                                && Scan.pure(set)
                                && Scan.pure(list)
                                && !(Scan.strip(list) instanceof TypeCastTree);
                        s.report(
                                m,
                                "'removeAll()' of a set may search the whole list for each element",
                                simple
                                        ? s.replace(
                                                "Remove each element",
                                                m,
                                                s.text(list) + ".forEach(" + s.text(set) + "::remove)"
                                        )
                                        : null
                        );
                    }
                    return super.visitMethodInvocation(m, v);
                }

                private boolean isSet(ExpressionTree e) {
                    return s.is(e, "java.util.Set")
                            || s.is(e, "java.util.HashSet")
                            || s.is(e, "java.util.LinkedHashSet");
                }

                private boolean isSmall(ExpressionTree list) {
                    return Scan.callsStatic(Scan.strip(list), "List", "of")
                            || Scan.callsStatic(Scan.strip(list), "Arrays", "asList");
                }
            }.run();
        }
    }

    /**
     * {@code collection.add(x)} as all that a loop over {@code x} does, or null.
     */
    private static MethodInvocationTree adds(Scan s, EnhancedForLoopTree f) {
        List<? extends StatementTree> body = Scan.statements(f.getStatement());
        return body.size() == 1
                && Scan.expression(body.getFirst()) instanceof MethodInvocationTree m
                && Scan.calls(m, "add", 1)
                && Scan.receiver(m) != null
                && Scan.pure(Scan.receiver(m))
                && Scan.strip(m.getArguments().getFirst()) instanceof IdentifierTree i
                && i.getName().equals(f.getVariable().getName())
                && !Migrations.mentions(Scan.receiver(m), i.getName().toString())
                && s.isA(Scan.receiver(m), "java.util.Collection")
                && !Scan.same(Scan.receiver(m), f.getExpression())
                ? m
                : null;
    }

    static final class UseBulkOperation extends Inspection {
        UseBulkOperation() {
            super(
                    "UseBulkOperation",
                    "performance",
                    Types.REQUIRED,
                    "`for (T x : from) to.add(x);` or `from.forEach(to::add)`, which is `to.addAll(from)`: it makes "
                            + "room for all elements at once. The fix rewrites it."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions(".add(", "::add")) return;
            new Visitor(s) {
                @Override
                public Void visitEnhancedForLoop(EnhancedForLoopTree f, Void v) {
                    MethodInvocationTree add = adds(s, f);
                    if (add != null
                            && s.isA(f.getExpression(), "java.util.Collection")
                            && s.type(f.getVariable()) instanceof TypeMirror t
                            && !t.getKind().isPrimitive())
                        report(f, Scan.receiver(add), f.getExpression());
                    return super.visitEnhancedForLoop(f, v);
                }

                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (Scan.calls(m, "forEach", 1)
                            && parent().getKind() == Tree.Kind.EXPRESSION_STATEMENT
                            && s.isA(Scan.receiver(m), "java.util.Collection")
                            && Scan.strip(m.getArguments().getFirst()) instanceof MemberReferenceTree r
                            && r.getName().contentEquals("add")
                            && Scan.pure(r.getQualifierExpression())
                            && s.isA(r.getQualifierExpression(), "java.util.Collection")
                            && !Scan.same(r.getQualifierExpression(), Scan.receiver(m)))
                        report(
                                getCurrentPath().getParentPath().getLeaf(),
                                r.getQualifierExpression(),
                                Scan.receiver(m)
                        );
                    return super.visitMethodInvocation(m, v);
                }

                private void report(Tree at, ExpressionTree to, ExpressionTree from) {
                    s.report(
                            at,
                            "Elements added one by one can be added with 'addAll()'",
                            s.hasComment(at)
                                    ? null
                                    : s.replace("Use addAll()", at, s.text(to) + ".addAll(" + s.text(from) + ");")
                    );
                }
            }.run();
        }
    }

    static final class ManualArrayToCollectionCopy extends Inspection {
        ManualArrayToCollectionCopy() {
            super(
                    "ManualArrayToCollectionCopy",
                    "performance",
                    Types.REQUIRED,
                    "`for (T x : array) list.add(x);`, which is `Collections.addAll(list, array)`. Arrays of "
                            + "primitives, whose elements are boxed, are not reported. The fix rewrites it in files "
                            + "that import `Collections`."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions(".add(")) return;
            new Visitor(s) {
                @Override
                public Void visitEnhancedForLoop(EnhancedForLoopTree f, Void v) {
                    MethodInvocationTree add = adds(s, f);
                    if (add != null
                            && s.type(f.getExpression()) instanceof ArrayType a
                            && !a.getComponentType().getKind().isPrimitive())
                        s.report(
                                f,
                                "Elements of an array added one by one can be added with 'Collections.addAll()'",
                                isImported() && !s.hasComment(f)
                                        ? s.replace(
                                                "Use Collections.addAll()",
                                                f,
                                                "Collections.addAll(" + s.text(Scan.receiver(add))
                                                        + ", " + s.text(f.getExpression()) + ");"
                                        )
                                        : null
                        );
                    return super.visitEnhancedForLoop(f, v);
                }

                private boolean isImported() {
                    return s.root().getImports().stream().anyMatch(i -> {
                        String n = i.getQualifiedIdentifier().toString();
                        return n.equals("java.util.Collections") || n.equals("java.util.*");
                    });
                }
            }.run();
        }
    }

    static final class ManualArrayCopy extends Inspection {
        ManualArrayCopy() {
            super(
                    "ManualArrayCopy",
                    "performance",
                    Types.REQUIRED,
                    "`for (int i = 0; i < from.length; i++) to[i] = from[i];`, which is `System.arraycopy(from, 0, to, "
                            + "0, from.length)`. The fix rewrites it."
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
                            && Scan.strip(a.getExpression()) instanceof ArrayAccessTree from)
                        check(f, to, from);
                    return super.visitForLoop(f, v);
                }

                private void check(ForLoopTree f, ArrayAccessTree to, ArrayAccessTree from) {
                    if (f.getInitializer().size() != 1
                            || f.getUpdate().size() != 1
                            || !(f.getInitializer().getFirst() instanceof VariableTree i)
                            || !Long.valueOf(0).equals(Scan.integer(i.getInitializer()))
                            || Loops.step(s, f.getUpdate().getFirst(), s.element(i)) != 1
                            || !isIndex(to.getIndex(), i)
                            || !isIndex(from.getIndex(), i)
                            || !(Scan.strip(f.getCondition()) instanceof BinaryTree c)
                            || c.getKind() != Tree.Kind.LESS_THAN
                            || !isIndex(c.getLeftOperand(), i)
                            || !(Scan.strip(c.getRightOperand()) instanceof MemberSelectTree n)
                            || !n.getIdentifier().contentEquals("length")
                            || !s.isArray(n.getExpression()))
                        return;
                    ExpressionTree a = to.getExpression(), b = from.getExpression();
                    String name = i.getName().toString();
                    if (!Scan.pure(a)
                            || !Scan.pure(b)
                            || Migrations.mentions(a, name)
                            || Migrations.mentions(b, name)
                            || !same(s, s.type(a), s.type(b))
                            || !Scan.same(n.getExpression(), a) && !Scan.same(n.getExpression(), b))
                        return;
                    s.report(
                            f,
                            "The loop copies an array: 'System.arraycopy()' does so at once",
                            s.hasComment(f)
                                    ? null
                                    : s.replace(
                                            "Use System.arraycopy()",
                                            f,
                                            "System.arraycopy(" + s.text(b) + ", 0, " + s.text(a) + ", 0, " + s.text(n)
                                                    + ");"
                                    )
                    );
                }

                private boolean isIndex(ExpressionTree e, VariableTree i) {
                    return Scan.strip(e) instanceof IdentifierTree x && x.getName().equals(i.getName());
                }
            }.run();
        }
    }

    static final class ReplaceInefficientStreamCount extends Inspection {
        private static final String STREAM = "java.util.stream.Stream";

        ReplaceInefficientStreamCount() {
            super(
                    "ReplaceInefficientStreamCount",
                    "performance",
                    Types.REQUIRED,
                    "`count()` where less does: `list.stream().count()` is `list.size()`, `stream.filter(p).count() > "
                            + "0` is `anyMatch(p)`, which stops at the first match, and `== 0` is `noneMatch(p)`. Also "
                            + "`stream.toList().size()` and `collect(Collectors.toList()).size()`, which fill a list "
                            + "only to count it. The fix rewrites the first in a comparison."
            );
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions(".count()", ".size()")) return;
            new Visitor(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (Scan.receiver(m) != null && Scan.strip(Scan.receiver(m)) instanceof MethodInvocationTree of) {
                        if (Scan.calls(m, "count", 0) && s.isA(of, STREAM)) count(m, of);
                        if (Scan.calls(m, "size", 0) && isList(of))
                            s.report(m, "The list is made only to be counted: use 'count()'");
                    }
                    return super.visitMethodInvocation(m, v);
                }

                private void count(MethodInvocationTree m, MethodInvocationTree of) {
                    if (Scan.calls(of, "stream", 0) && s.isA(Scan.receiver(of), "java.util.Collection")) {
                        s.report(
                                m,
                                "'stream().count()' can be 'size()'",
                                parent() instanceof BinaryTree b && isComparison(b)
                                        ? s.replace("Use size()", m, s.text(Scan.receiver(of)) + ".size()")
                                        : null
                        );
                    } else if (Scan.calls(of, "filter", 1)
                            && parent() instanceof BinaryTree b
                            && b.getLeftOperand() == m) {
                        boolean zero = Long.valueOf(0).equals(Scan.integer(b.getRightOperand()));
                        if (zero && (b.getKind() == Tree.Kind.GREATER_THAN || b.getKind() == Tree.Kind.NOT_EQUAL_TO))
                            s.report(b, "'filter().count() > 0' counts all matches: 'anyMatch()' stops at the first");
                        if (zero && b.getKind() == Tree.Kind.EQUAL_TO)
                            s.report(b, "'filter().count() == 0' counts all matches: 'noneMatch()' stops at the first");
                    }
                }

                private boolean isComparison(BinaryTree b) {
                    return switch (b.getKind()) {
                        case EQUAL_TO, NOT_EQUAL_TO, LESS_THAN, LESS_THAN_EQUAL, GREATER_THAN, GREATER_THAN_EQUAL ->
                                true;
                        default -> false;
                    };
                }

                private boolean isList(MethodInvocationTree of) {
                    return Scan.receiver(of) != null
                            && (Scan.calls(of, "toList", 0)
                                    || Scan.calls(of, "collect", 1)
                                            && Scan.callsStatic(
                                                    Scan.strip(of.getArguments().getFirst()),
                                                    "Collectors",
                                                    "toList"
                                            ))
                            && s.isA(Scan.receiver(of), STREAM);
                }
            }.run();
        }
    }

    static final class WrapperTypeMayBePrimitive extends Inspection {
        private static final Map<String, String> PRIMITIVES = Map.of(
                "Boolean",
                "boolean",
                "Byte",
                "byte",
                "Double",
                "double",
                "Float",
                "float",
                "Integer",
                "int",
                "Long",
                "long",
                "Short",
                "short"
        );

        WrapperTypeMayBePrimitive() {
            super(
                    "WrapperTypeMayBePrimitive",
                    "performance",
                    Types.REQUIRED,
                    "A local `Integer`, `Long` or the like that is only given primitive values and only used in "
                            + "arithmetic, comparisons with primitives, conditions and `return`, `Long sum = 0L; for "
                            + "(...) sum += x;`: each new value may be a new object. The fix makes it primitive."
            );
        }

        @Override
        protected void run(Scan s) {
            if (PRIMITIVES.keySet().stream().noneMatch(n -> s.mentions(n + " "))) return;
            new Visitor(s) {
                @Override
                public Void visitVariable(VariableTree x, Void v) {
                    String to = x.getType() == null || x.getInitializer() == null
                            ? null
                            : PRIMITIVES.get(x.getType().toString());
                    if (to != null
                            && s.primitive(x.getInitializer()) != null
                            && s.element(getCurrentPath()) instanceof Element e
                            && e.getKind() == ElementKind.LOCAL_VARIABLE
                            && staysPrimitive(getCurrentPath().getParentPath(), e))
                        s.report(
                                x.getType(),
                                "'" + x.getName() + "' is never null and can be '" + to + "'",
                                s.replace("Make it primitive", x.getType(), to)
                        );
                    return super.visitVariable(x, v);
                }

                private boolean staysPrimitive(TreePath scope, Element e) {
                    int[] uses = {0};
                    boolean[] boxed = {false};
                    new TreePathScanner<Void, Void>() {
                        @Override
                        public Void visitIdentifier(IdentifierTree i, Void v) {
                            if (!i.getName().equals(e.getSimpleName()) || !e.equals(s.element(getCurrentPath())))
                                return null;
                            uses[0]++;
                            TreePath up = getCurrentPath().getParentPath();
                            Tree from = i;
                            while (up.getLeaf().getKind() == Tree.Kind.PARENTHESIZED) {
                                from = up.getLeaf();
                                up = up.getParentPath();
                            }
                            boxed[0] |= !isPrimitive(up, from);
                            return null;
                        }
                    }.scan(scope, null);
                    return uses[0] > 0 && !boxed[0];
                }

                /**
                 * True if the parent {@code up} of the variable {@code use} means the same with a primitive.
                 */
                private boolean isPrimitive(TreePath up, Tree use) {
                    return switch (up.getLeaf()) {
                        case AssignmentTree a -> a.getVariable() == use
                                && s.primitive(a.getExpression()) != null
                                && up.getParentPath().getLeaf().getKind() == Tree.Kind.EXPRESSION_STATEMENT;
                        case CompoundAssignmentTree a -> a.getVariable() == use
                                ? s.primitive(a.getExpression()) != null
                                        && up.getParentPath().getLeaf().getKind() == Tree.Kind.EXPRESSION_STATEMENT
                                : s.primitive(a.getVariable()) != null;
                        case UnaryTree u -> true;
                        case BinaryTree b -> s.primitive(
                                b.getLeftOperand() == use ? b.getRightOperand() : b.getLeftOperand()
                        ) != null
                                || s.is(b, "java.lang.String");
                        case ReturnTree r -> Where.method(up) instanceof MethodTree m
                                && s.type(m.getReturnType()) instanceof TypeMirror t
                                && (t.getKind().isPrimitive() || t.getKind() == TypeKind.DECLARED);
                        case IfTree i -> true;
                        case WhileLoopTree w -> true;
                        case ArrayAccessTree a -> a.getIndex() == use;
                        default -> false;
                    };
                }
            }.run();
        }
    }

    /**
     * A hash map or set with the constants of an enum as its keys.
     */
    static final class EnumKeys extends Inspection {
        private final String hash;
        private final String instead;
        private final String of;

        EnumKeys(String id, String hash, String instead, String of) {
            super(
                    id,
                    "performance",
                    Types.REQUIRED,
                    "`new " + hash + "<>()` whose " + (hash.equals("HashMap") ? "keys" : "elements")
                            + " are the constants of an enum: `" + instead
                            + "` keeps them in an array, in their order, but takes no `null`."
            );
            this.hash = hash;
            this.instead = instead;
            this.of = of;
        }

        @Override
        public Severity severity() {
            return Severity.OFF;
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("new " + hash)) return;
            new Visitor(s) {
                @Override
                public Void visitNewClass(NewClassTree n, Void v) {
                    if (Scan.simpleName(n.getIdentifier()).equals(hash)
                            && s.type(n) instanceof DeclaredType t
                            && s.isA(t, of)
                            && !t.getTypeArguments().isEmpty()
                            && s.typeUtils().asElement(t.getTypeArguments().getFirst()) instanceof Element key
                            && key.getKind() == ElementKind.ENUM)
                        s.report(
                                n,
                                "'" + hash + "' of the enum '" + key.getSimpleName() + "' can be an '" + instead + "'"
                        );
                    return super.visitNewClass(n, v);
                }
            }.run();
        }
    }
}
