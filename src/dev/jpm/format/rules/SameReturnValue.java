package dev.jpm.format.rules;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.util.TreeScanner;
import dev.jpm.format.api.Context;
import dev.jpm.format.api.Lint;
import dev.jpm.format.api.Severity;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * A method whose {@code return} statements, two or more of them, all return the same literal, such as
 * {@code true}, {@code -1}, {@code "x"} or {@code null}: its branches decide nothing about the result, which is
 * either a bug or a value no caller needs. A method with a single {@code return} of a constant is left alone, since
 * that is how overrides and defaults are written, and so is a method that returns {@code Void}, whose only value is
 * {@code null}. Returns in lambdas and in nested and local classes belong to them.
 * Reported only, with no fix.
 */
public final class SameReturnValue implements Lint {
    @Override
    public String id() {
        return "SameReturnValue";
    }

    @Override
    public String category() {
        return "suspicious";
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
    public void check(Context ctx) {
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitMethod(MethodTree m, Void v) {
                if (m.getBody() != null && !voidType(m.getReturnType())) {
                    List<ExpressionTree> values = returns(m.getBody());
                    if (values.size() >= 2) {
                        Object first = literal(values.getFirst());
                        boolean same = first != Unknown.VALUE;
                        for (ExpressionTree e : values) same &= Objects.equals(first, literal(e));
                        if (same) {
                            String value = Trees2.text(ctx, unparen(values.getFirst()));
                            int[] name = MissingOverrideAnnotation.nameRange(
                                    ctx.source(),
                                    m.getName().toString(),
                                    ctx.start(m)
                            );
                            ctx.report(
                                    name[0],
                                    name[1],
                                    "Method '" + m.getName() + "' always returns '" + value + "'",
                                    null
                            );
                        }
                    }
                }
                return super.visitMethod(m, v);
            }
        }.scan(ctx.tree(), null);
    }

    /**
     * True for {@code Void} and {@code java.lang.Void}, whose only value is {@code null}.
     */
    private static boolean voidType(Tree type) {
        String t = String.valueOf(type);
        return t.equals("Void") || t.equals("java.lang.Void");
    }

    private enum Unknown {
        VALUE
    }

    /**
     * The values of the {@code return} statements of a method body, without those of the lambdas and classes in
     * it; a {@code return;} counts as a value that is never a literal.
     */
    private static List<ExpressionTree> returns(Tree body) {
        List<ExpressionTree> out = new ArrayList<>();
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitReturn(ReturnTree r, Void v) {
                out.add(r.getExpression());
                return super.visitReturn(r, v);
            }

            @Override
            public Void visitLambdaExpression(LambdaExpressionTree l, Void v) {
                return null;
            }

            @Override
            public Void visitClass(ClassTree c, Void v) {
                return null;
            }
        }.scan(body, null);
        return out;
    }

    /**
     * A literal's value, negated under a unary minus, as a list of its kind and value so that {@code 1} and
     * {@code 1L}, or {@code null} and a missing value, differ; {@link Unknown#VALUE} for anything else.
     */
    private static Object literal(ExpressionTree e) {
        if (e == null) return Unknown.VALUE;
        e = unparen(e);
        boolean negated = false;
        if (e instanceof UnaryTree u && u.getKind() == Tree.Kind.UNARY_MINUS) {
            negated = true;
            e = unparen(u.getExpression());
        }
        if (!(e instanceof LiteralTree l)) return Unknown.VALUE;
        if (negated && l.getKind() == Tree.Kind.NULL_LITERAL) return Unknown.VALUE;
        return List.of(l.getKind(), negated, String.valueOf(l.getValue()));
    }

    private static ExpressionTree unparen(ExpressionTree e) {
        while (e instanceof ParenthesizedTree p) e = p.getExpression();
        return e;
    }
}
