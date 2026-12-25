package dev.jpm.format.inspections;

import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.CatchTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompoundAssignmentTree;
import com.sun.source.tree.DoWhileLoopTree;
import com.sun.source.tree.ExpressionStatementTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.ForLoopTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.InstanceOfTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.StatementTree;
import com.sun.source.tree.ThrowTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.TryTree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.tree.UnionTypeTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.tree.WhileLoopTree;
import com.sun.source.util.TreeScanner;
import dev.jpm.format.api.Fix;
import dev.jpm.format.nullness.Constants;

import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Inspections of loops that do not end as they should, and of exceptions that are caught but never thrown.
 */
final class Loops {
    private Loops() {
    }

    static List<Inspection> all() {
        return List.of(new LoopConditionNotUpdatedInsideLoop(), new OverflowingLoopIndex(), new UnreachableCatch());
    }

    /**
     * By how much {@code update} changes {@code index}: a constant, or 0 if it does something else.
     */
    static long step(Scan s, ExpressionStatementTree update, Element index) {
        return switch (Scan.strip(update.getExpression())) {
            case UnaryTree u when index.equals(s.element(Scan.strip(u.getExpression()))) -> switch (u.getKind()) {
                case PREFIX_INCREMENT, POSTFIX_INCREMENT -> 1;
                case PREFIX_DECREMENT, POSTFIX_DECREMENT -> -1;
                default -> 0;
            };
            case CompoundAssignmentTree a
                    when index.equals(s.element(Scan.strip(a.getVariable())))
                            && Constants.of(s.types(), a.getExpression()) instanceof Long n -> switch (a.getKind()) {
                                case PLUS_ASSIGNMENT -> n;
                                case MINUS_ASSIGNMENT -> -n;
                                default -> 0;
                            };
            default -> 0;
        };
    }

    static final class LoopConditionNotUpdatedInsideLoop extends Inspection {
        LoopConditionNotUpdatedInsideLoop() {
            super(
                    "LoopConditionNotUpdatedInsideLoop",
                    "correctness",
                    Types.REQUIRED,
                    "A loop that never ends once it starts: its condition only reads local variables and constants, the"
                            + " loop changes none of these, and nothing else leaves it. Unlike IntelliJ, loops with a"
                            + " `break`, `return` or `throw` are not reported."
            );
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitWhileLoop(WhileLoopTree t, Void v) {
                    check(t, t.getCondition());
                    return super.visitWhileLoop(t, v);
                }

                @Override
                public Void visitDoWhileLoop(DoWhileLoopTree t, Void v) {
                    check(t, t.getCondition());
                    return super.visitDoWhileLoop(t, v);
                }

                @Override
                public Void visitForLoop(ForLoopTree t, Void v) {
                    if (t.getCondition() != null) check(t, t.getCondition());
                    return super.visitForLoop(t, v);
                }

                private void check(Tree loop, ExpressionTree condition) {
                    Set<Element> read = new LinkedHashSet<>();
                    if (!reads(condition, read) || read.isEmpty()) return;
                    Set<Element> changed =
                            Contents.assigned(s, loop instanceof ForLoopTree f ? f.getStatement() : loop);
                    if (loop instanceof ForLoopTree f)
                        for (StatementTree u : f.getUpdate()) changed.addAll(Contents.assigned(s, u));
                    changed.retainAll(read);
                    if (!changed.isEmpty() || Flow.exits(getCurrentPath())) return;
                    ExpressionTree c = Scan.strip(condition);
                    s.report(
                            c,
                            read.size() == 1
                                    ? "Variable '" + read.iterator().next().getSimpleName()
                                            + "' is not changed in the loop, which never ends"
                                    : "The variables of '" + s.text(c)
                                            + "' are not changed in the loop, which never ends"
                    );
                }

                /**
                 * Adds the variables {@code e} reads to {@code out}; false if it depends on anything else.
                 */
                private boolean reads(ExpressionTree e, Set<Element> out) {
                    return switch (Scan.strip(e)) {
                        case LiteralTree l -> true;
                        case BinaryTree b -> reads(b.getLeftOperand(), out) && reads(b.getRightOperand(), out);
                        case InstanceOfTree i -> i.getPattern() == null && reads(i.getExpression(), out);
                        case UnaryTree u -> switch (u.getKind()) {
                            case LOGICAL_COMPLEMENT, UNARY_MINUS, UNARY_PLUS, BITWISE_COMPLEMENT -> reads(
                                    u.getExpression(),
                                    out
                            );
                            default -> false;
                        };
                        case IdentifierTree i -> variable(i, out);
                        case MemberSelectTree m -> Constants.of(s.types(), m) != null;
                        default -> false;
                    };
                }

                private boolean variable(IdentifierTree i, Set<Element> out) {
                    if (!(s.element(i) instanceof VariableElement e)) return false;
                    if (e.getConstantValue() != null) return true;
                    if (Contents.isLocal(e)) return out.add(e) || true;
                    return false;
                }
            }.run();
        }
    }

    static final class OverflowingLoopIndex extends Inspection {
        OverflowingLoopIndex() {
            super(
                    "OverflowingLoopIndex",
                    "correctness",
                    Types.REQUIRED,
                    "A loop that counts away from its bound, `for (int i = n; i > 0; i++)`: it either runs not at all "
                            + "or"
                            + " until the index overflows. Not reported if something else changes the index or the "
                            + "bound,"
                            + " or leaves the loop."
            );
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitForLoop(ForLoopTree t, Void v) {
                    if (t.getUpdate().size() == 1
                            && t.getCondition() != null
                            && Scan.strip(t.getCondition()) instanceof BinaryTree b)
                        check(t, b);
                    return super.visitForLoop(t, v);
                }

                private void check(ForLoopTree t, BinaryTree b) {
                    int up = switch (b.getKind()) {
                        case GREATER_THAN, GREATER_THAN_EQUAL -> 1;
                        case LESS_THAN, LESS_THAN_EQUAL -> -1;
                        default -> 0;
                    };
                    if (up == 0) return;
                    if (!check(t, b.getLeftOperand(), b.getRightOperand(), up))
                        check(t, b.getRightOperand(), b.getLeftOperand(), -up);
                }

                /**
                 * Reports the loop if {@code index} is counted in the direction of {@code away} and {@code bound} stays.
                 */
                private boolean check(ForLoopTree t, ExpressionTree index, ExpressionTree bound, int away) {
                    if (!(Scan.strip(index) instanceof IdentifierTree i)
                            || s.primitive(i) != TypeKind.INT && s.primitive(i) != TypeKind.LONG)
                        return false;
                    Element e = s.element(i);
                    if (!Contents.isLocal(e)
                            || Long.signum(step(s, t.getUpdate().getFirst(), e)) != away
                            || !stays(t, bound))
                        return false;
                    if (Contents.assigned(s, t.getStatement()).contains(e) || Flow.exits(getCurrentPath()))
                        return false;
                    s.report(
                            t.getUpdate().getFirst(),
                            "The loop counts away from its bound: it runs not at all or until '" + i.getName()
                                    + "' overflows"
                    );
                    return true;
                }

                private boolean stays(ForLoopTree t, ExpressionTree bound) {
                    if (Constants.of(s.types(), bound) != null) return true;
                    ExpressionTree e = Scan.strip(bound);
                    if (e instanceof MemberSelectTree m && m.getIdentifier().contentEquals("length"))
                        e = Scan.strip(m.getExpression());
                    Element x = s.element(e);
                    return e instanceof IdentifierTree
                            && Contents.isLocal(x)
                            && !Contents.assigned(s, t.getStatement()).contains(x);
                }
            }.run();
        }
    }

    static final class UnreachableCatch extends Inspection {
        UnreachableCatch() {
            super(
                    "UnreachableCatch",
                    "correctness",
                    Types.REQUIRED,
                    "A `catch` of a checked exception that the clauses before it leave nothing for:"
                            + " `catch (IOException e)` after `catch (FileNotFoundException e)` where the `try` throws "
                            + "no"
                            + " other `IOException`. The fix removes it."
            );
        }

        /**
         * An exception that may be thrown.
         *
         * @param exact true if it is of no subclass of {@code type}
         */
        private record Thrown(TypeMirror type, boolean exact) {
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitTry(TryTree t, Void v) {
                    if (t.getCatches().size() > 1) check(t);
                    return super.visitTry(t, v);
                }

                private void check(TryTree t) {
                    List<Thrown> left = thrown(s, t);
                    if (left == null) return;
                    Tree before = t.getCatches().getFirst();
                    for (CatchTree c : t.getCatches()) {
                        Tree type = c.getParameter().getType();
                        List<? extends Tree> types =
                                type instanceof UnionTypeTree u ? u.getTypeAlternatives() : List.of(type);
                        for (Tree x : types) {
                            TypeMirror caught = s.type(x);
                            if (caught == null) return;
                            if (c != before
                                    && isChecked(s, caught)
                                    && left.stream().noneMatch(l -> reaches(l, caught))) {
                                Fix fix = types.size() > 1
                                        ? null
                                        : Fix.delete("Remove the catch clause", s.end(before), s.end(c));
                                s.report(
                                        x,
                                        "Nothing is left to catch as '" + Scan.simpleName(x)
                                                + "': the clauses before it catch all that is thrown",
                                        fix
                                );
                            }
                        }
                        for (Tree x : types) {
                            TypeMirror caught = s.type(x);
                            left.removeIf(l -> s.typeUtils().isSubtype(l.type(), caught));
                        }
                        before = c;
                    }
                }

                private boolean reaches(Thrown t, TypeMirror caught) {
                    return s.typeUtils().isSubtype(t.type(), caught)
                            || !t.exact() && s.typeUtils().isSubtype(caught, t.type());
                }
            }.run();
        }

        /**
         * True if {@code t} is a checked exception that no unchecked one is a subclass of.
         */
        private static boolean isChecked(Scan s, TypeMirror t) {
            return s.isA(t, "java.lang.Throwable")
                    && !s.isA(t, "java.lang.RuntimeException")
                    && !s.isA(t, "java.lang.Error")
                    && !s.types().is(t, "java.lang.Exception")
                    && !s.types().is(t, "java.lang.Throwable");
        }

        /**
         * What the resources and the block of {@code t} may throw, or null if that is not known.
         */
        private static List<Thrown> thrown(Scan s, TryTree t) {
            List<Thrown> out = new ArrayList<>();
            boolean[] unknown = {false};
            TreeScanner<Void, Void> scanner = new TreeScanner<>() {
                private void add(TypeMirror type, boolean exact) {
                    if (type == null || type.getKind() != TypeKind.DECLARED) unknown[0] = true;
                    else out.add(new Thrown(type, exact));
                }

                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (s.type(m.getMethodSelect()) instanceof ExecutableType e)
                        e.getThrownTypes().forEach(x -> add(x, false));
                    else unknown[0] = true;
                    return super.visitMethodInvocation(m, v);
                }

                @Override
                public Void visitNewClass(NewClassTree n, Void v) {
                    if (n.getClassBody() == null && s.element(n) instanceof ExecutableElement e)
                        e.getThrownTypes().forEach(x -> add(x, false));
                    else unknown[0] = true;
                    return super.visitNewClass(n, v);
                }

                @Override
                public Void visitThrow(ThrowTree x, Void v) {
                    ExpressionTree e = Scan.strip(x.getExpression());
                    add(s.type(e), e instanceof NewClassTree n && n.getClassBody() == null);
                    return super.visitThrow(x, v);
                }

                @Override
                public Void visitTry(TryTree x, Void v) {
                    x.getResources().forEach(this::close);
                    return super.visitTry(x, v);
                }

                private void close(Tree resource) {
                    TypeMirror type = resource instanceof VariableTree r ? s.type(r) : s.type(resource);
                    if (type instanceof DeclaredType d && d.asElement() instanceof TypeElement of) {
                        for (ExecutableElement m : ElementFilter.methodsIn(s.elementUtils().getAllMembers(of)))
                            if (m.getSimpleName().contentEquals("close") && m.getParameters().isEmpty())
                                m.getThrownTypes().forEach(y -> add(y, false));
                    } else {
                        unknown[0] = true;
                    }
                }

                @Override
                public Void visitLambdaExpression(LambdaExpressionTree l, Void v) {
                    return null;
                }

                @Override
                public Void visitClass(ClassTree c, Void v) {
                    return null;
                }

                @Override
                public Void scan(Tree x, Void v) {
                    return unknown[0] ? null : super.scan(x, v);
                }

                {
                    t.getResources().forEach(this::close);
                }
            };
            scanner.scan(t.getResources(), null);
            scanner.scan(t.getBlock(), null);
            return unknown[0] ? null : out;
        }
    }
}
