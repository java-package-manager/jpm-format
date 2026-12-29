package dev.jpm.format.rules;

import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.CompoundAssignmentTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.NewArrayTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreeScanner;
import dev.jpm.format.FileContext;
import dev.jpm.format.api.Context;
import dev.jpm.format.api.Fix;
import dev.jpm.format.api.Lint;
import dev.jpm.format.api.Severity;
import dev.jpm.format.api.TypeInfo;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import java.util.List;
import java.util.stream.Stream;

/**
 * Java 21's {@code Math.clamp} where a value is bounded with {@code Math.max} and {@code Math.min}:
 * {@code Math.max(lo, Math.min(v, hi))} and {@code Math.min(hi, Math.max(v, lo))}, with the arguments of either call
 * in any order, become {@code Math.clamp(v, lo, hi)}. Needs types: the calls must be {@link Math}'s, and the three
 * operands of the same primitive type ({@code int}, with {@code byte}, {@code short} and {@code char}, {@code long},
 * {@code float} or {@code double}), so that {@code clamp} returns the type the calls did. Of the inner call's two
 * operands, the bound is a constant if one of them is, else the second. Two constant bounds with {@code lo > hi} are
 * left alone. A warning by default; the fix is offered, and applied only if the rule is in {@code linter.quickFix}:
 * {@code Math.clamp} throws {@code IllegalArgumentException} when {@code lo > hi}, where the calls returned the
 * bound. It is not offered when it would change the order of two operands that call methods or have side effects.
 */
public final class MathClampMigration implements Lint {
    @Override
    public String id() {
        return "MathClampMigration";
    }

    @Override
    public String category() {
        return "style";
    }

    @Override
    public Severity severity() {
        return Severity.WARN;
    }

    @Override
    public String docs() {
        return Builtins.docs(id());
    }

    @Override
    public boolean typeAware() {
        return true;
    }

    /**
     * A {@code clamp} found: the operands in the order {@code Math.clamp} takes them, and in the order the calls
     * evaluated them.
     */
    private record Clamp(ExpressionTree value, ExpressionTree lo, ExpressionTree hi, List<ExpressionTree> order) {
    }

    @Override
    public void check(Context ctx) {
        if (((FileContext) ctx).isBefore(21)) return;
        TypeInfo ti = ctx.types().orElse(null);
        if (ti == null) return;
        TypeElement math = ti.elements().getTypeElement("java.lang.Math");
        if (math == null
                || math.getEnclosedElements().stream().noneMatch(e -> e.getSimpleName().contentEquals("clamp")))
            return;
        SourcePositions pos = ti.trees().getSourcePositions();
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitMethodInvocation(MethodInvocationTree call, Void v) {
                Clamp c = clamp(ti, call);
                if (c == null) return super.visitMethodInvocation(call, v);
                int start = (int) pos.getStartPosition(ti.tree(), call);
                int end = (int) pos.getEndPosition(ti.tree(), call);
                String after = "Math.clamp(" + text(ctx, pos, ti, c.value()) + ", " + text(ctx, pos, ti, c.lo())
                        + ", " + text(ctx, pos, ti, c.hi()) + ")";
                Fix fix = reordersEffects(c) ? null : Fix.replace("Use Math.clamp()", start, end, after);
                ctx.report(
                        start,
                        end,
                        "'" + oneLine(ctx.source().substring(start, end)) + "' can be replaced with '" + oneLine(after)
                                + "'",
                        fix
                );
                scan(c.order(), v);
                return null;
            }
        }.scan(ti.tree(), null);
    }

    /**
     * The {@code clamp} that {@code call} is, or null.
     */
    private static Clamp clamp(TypeInfo ti, MethodInvocationTree call) {
        String outer = mathCall(ti, call);
        if (outer == null) return null;
        ExpressionTree a = unparen(call.getArguments().getFirst()), b = unparen(call.getArguments().get(1));
        boolean innerFirst = a instanceof MethodInvocationTree ia && opposite(outer, mathCall(ti, ia));
        boolean innerSecond = b instanceof MethodInvocationTree ib && opposite(outer, mathCall(ti, ib));
        if (innerFirst == innerSecond) return null;
        MethodInvocationTree inner = (MethodInvocationTree) (innerFirst ? a : b);
        ExpressionTree bound = innerFirst ? b : a;
        ExpressionTree x = unparen(inner.getArguments().getFirst()), y = unparen(inner.getArguments().get(1));
        boolean xConstant = constant(ti, x) != null, yConstant = constant(ti, y) != null;
        ExpressionTree value = xConstant && !yConstant ? y : x;
        ExpressionTree other = value == x ? y : x;
        TypeKind kind = kind(ti, bound);
        if (kind == null || kind != kind(ti, value) || kind != kind(ti, other)) return null;
        ExpressionTree lo = outer.equals("max") ? bound : other, hi = outer.equals("max") ? other : bound;
        Object l = constant(ti, lo), h = constant(ti, hi);
        if (l instanceof Number ln && h instanceof Number hn && ln.doubleValue() > hn.doubleValue()) return null;
        List<ExpressionTree> order = innerFirst ? List.of(x, y, bound) : List.of(bound, x, y);
        return new Clamp(value, lo, hi, order);
    }

    /**
     * {@code max} or {@code min} if {@code call} is {@code Math.max} or {@code Math.min} with two arguments, written
     * as {@code Math.}, else null.
     */
    private static String mathCall(TypeInfo ti, MethodInvocationTree call) {
        if (call.getArguments().size() != 2
                || !(call.getMethodSelect() instanceof MemberSelectTree s)
                || !(s.getExpression() instanceof IdentifierTree id)
                || !id.getName().contentEquals("Math"))
            return null;
        String name = s.getIdentifier().toString();
        if (!name.equals("max") && !name.equals("min")) return null;
        Element e = ti.elementOf(call);
        return e instanceof ExecutableElement m
                && m.getEnclosingElement() instanceof TypeElement t
                && t.getQualifiedName().contentEquals("java.lang.Math")
                ? name
                : null;
    }

    private static boolean opposite(String outer, String inner) {
        return inner != null && !inner.equals(outer);
    }

    /**
     * The primitive kind of {@code e}, with {@code byte}, {@code short} and {@code char} counted as {@code int}, or
     * null if it is not a number.
     */
    private static TypeKind kind(TypeInfo ti, ExpressionTree e) {
        TypeMirror t = ti.typeOf(e);
        if (t == null) return null;
        return switch (t.getKind()) {
            case BYTE, SHORT, CHAR, INT -> TypeKind.INT;
            case LONG, FLOAT, DOUBLE -> t.getKind();
            default -> null;
        };
    }

    /**
     * The value of {@code e} if it is a number literal, a negated one, or a constant field; else null.
     */
    private static Object constant(TypeInfo ti, ExpressionTree e) {
        e = unparen(e);
        if (e instanceof LiteralTree l) return l.getValue() instanceof Number n ? n : null;
        if (e instanceof UnaryTree u
                && u.getKind() == Tree.Kind.UNARY_MINUS
                && constant(ti, u.getExpression()) instanceof Number n)
            return -n.doubleValue();
        if (e instanceof IdentifierTree || e instanceof MemberSelectTree) {
            Element el = ti.trees().getElement(TreePath.getPath(ti.tree(), e));
            if (el instanceof VariableElement v
                    && v.getKind() == ElementKind.FIELD
                    && v.getConstantValue() instanceof Number n)
                return n;
        }
        return null;
    }

    /**
     * True if {@code Math.clamp}'s order of the operands puts two of them that have effects in another order than
     * the calls evaluated them.
     */
    private static boolean reordersEffects(Clamp c) {
        List<ExpressionTree> before = c.order().stream()
                .filter(MathClampMigration::effects)
                .toList();
        List<ExpressionTree> after = Stream.of(c.value(), c.lo(), c.hi()).filter(MathClampMigration::effects).toList();
        return !before.equals(after);
    }

    /**
     * True if evaluating {@code e} may call a method or change something.
     */
    private static boolean effects(ExpressionTree e) {
        boolean[] found = {false};
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitMethodInvocation(MethodInvocationTree t, Void v) {
                found[0] = true;
                return null;
            }

            @Override
            public Void visitNewClass(NewClassTree t, Void v) {
                found[0] = true;
                return null;
            }

            @Override
            public Void visitNewArray(NewArrayTree t, Void v) {
                found[0] = true;
                return null;
            }

            @Override
            public Void visitAssignment(AssignmentTree t, Void v) {
                found[0] = true;
                return null;
            }

            @Override
            public Void visitCompoundAssignment(CompoundAssignmentTree t, Void v) {
                found[0] = true;
                return null;
            }

            @Override
            public Void visitUnary(UnaryTree t, Void v) {
                switch (t.getKind()) {
                    case PREFIX_INCREMENT, PREFIX_DECREMENT, POSTFIX_INCREMENT, POSTFIX_DECREMENT -> found[0] = true;
                    default -> {
                    }
                }
                return super.visitUnary(t, v);
            }
        }.scan(e, null);
        return found[0];
    }

    private static String text(Context ctx, SourcePositions pos, TypeInfo ti, Tree t) {
        return ctx.source().substring((int) pos.getStartPosition(ti.tree(), t), (int) pos.getEndPosition(ti.tree(), t));
    }

    private static String oneLine(String s) {
        return s.replaceAll("\\s+", " ");
    }

    private static ExpressionTree unparen(ExpressionTree e) {
        while (e instanceof ParenthesizedTree p) e = p.getExpression();
        return e;
    }
}
