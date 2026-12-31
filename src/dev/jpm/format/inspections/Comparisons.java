package dev.jpm.format.inspections;

import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.ConditionalExpressionTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.TypeCastTree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreeScanner;
import dev.jpm.format.api.Fix;
import dev.jpm.format.api.Severity;
import dev.jpm.format.nullness.Constants;

import javax.lang.model.element.Element;
import javax.lang.model.type.TypeKind;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Inspections of comparisons that compare something else than they seem to.
 */
final class Comparisons {
    private Comparisons() {
    }

    static List<Inspection> all() {
        return List.of(new ArrayEquality(), new BigDecimalEquals(), new SubtractionInCompareTo());
    }

    /**
     * True if the leaf of {@code path} is in an {@code equals} method, not in a class inside it.
     */
    private static boolean inEquals(TreePath path) {
        for (TreePath p = path; p != null; p = p.getParentPath()) {
            if (p.getLeaf() instanceof MethodTree m) return m.getName().contentEquals("equals");
            if (p.getLeaf() instanceof ClassTree) return false;
        }
        return false;
    }

    static final class ArrayEquality extends Inspection {
        ArrayEquality() {
            super(
                    "ArrayEquality",
                    "suspicious",
                    Types.REQUIRED,
                    "`a == b` on two arrays, which is true only for the same array; `Arrays.equals(a, b)` compares "
                            + "what is"
                            + " in them. Not reported in `equals()`, where it is a shortcut. The fix calls"
                            + " `Arrays.equals()`."
            );
        }

        @Override
        public Severity severity() {
            return Severity.OFF;
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitBinary(BinaryTree b, Void v) {
                    boolean is = b.getKind() == Tree.Kind.EQUAL_TO;
                    if ((is || b.getKind() == Tree.Kind.NOT_EQUAL_TO)
                            && s.isArray(b.getLeftOperand())
                            && s.isArray(b.getRightOperand())
                            && !inEquals(getCurrentPath()))
                        s.report(
                                b,
                                "'" + (is ? "==" : "!=") + "' is about the same array, not about equal contents",
                                s.replace(
                                        "Use 'Arrays.equals()'",
                                        b,
                                        (is ? "" : "!") + NewerJava.named(s, "java.util.Arrays")
                                                + ".equals(" + s.text(Scan.strip(b.getLeftOperand()))
                                                + ", " + s.text(Scan.strip(b.getRightOperand())) + ")"
                                )
                        );
                    return super.visitBinary(b, v);
                }
            }.run();
        }
    }

    static final class BigDecimalEquals extends Inspection {
        BigDecimalEquals() {
            super(
                    "BigDecimalEquals",
                    "suspicious",
                    Types.REQUIRED,
                    "`a.equals(b)` on two `BigDecimal`s, which is false for `2.0` and `2.00`: it compares the scale "
                            + "too."
                            + " Not reported in `equals()`, which has to agree with `hashCode()`. The fix uses"
                            + " `compareTo()`."
            );
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    ExpressionTree on = Scan.receiver(m);
                    if (on != null
                            && Scan.calls(m, "equals", 1)
                            && s.is(on, "java.math.BigDecimal")
                            && s.is(m.getArguments().getFirst(), "java.math.BigDecimal")
                            && !inEquals(getCurrentPath())) {
                        Tree parent = parent();
                        boolean not = parent.getKind() == Tree.Kind.LOGICAL_COMPLEMENT;
                        Tree whole = not ? parent : m;
                        Tree around = not ? getCurrentPath().getParentPath().getParentPath().getLeaf() : parent;
                        String to = s.text(on) + ".compareTo(" + s.text(m.getArguments().getFirst())
                                + ") " + (not ? "!=" : "==") + " 0";
                        boolean tight = around instanceof BinaryTree b
                                && (b.getKind() == Tree.Kind.EQUAL_TO || b.getKind() == Tree.Kind.NOT_EQUAL_TO)
                                || around instanceof UnaryTree
                                || around instanceof TypeCastTree
                                || around instanceof MemberSelectTree;
                        s.report(
                                m,
                                "'equals()' compares the scale too: 2.0 does not equal 2.00",
                                s.replace("Use 'compareTo()'", whole, tight ? "(" + to + ")" : to)
                        );
                    }
                    return super.visitMethodInvocation(m, v);
                }
            }.run();
        }
    }

    static final class SubtractionInCompareTo extends Inspection {
        /**
         * Names of what is small, or never below zero.
         */
        private static final Pattern LIMITED = Pattern.compile(
                "(?i).*(length|size|count|ordinal|index|indexOf|numericValue|priority|modifiers|signum)|charAt"
        );

        SubtractionInCompareTo() {
            super(
                    "SubtractionInCompareTo",
                    "correctness",
                    Types.REQUIRED,
                    "`return a - b;` in `compareTo()` or a `Comparator`: the difference of a large and a negative "
                            + "number"
                            + " overflows, and `(int) (a - b)` drops the digits that tell the two apart. Lengths, "
                            + "sizes,"
                            + " indexes, characters and other numbers that cannot be that large are not reported. The "
                            + "fix uses"
                            + " `Integer.compare(a, b)` or the same for `Long`, `Double` or `Float`."
            );
        }

        @Override
        public Severity severity() {
            return Severity.OFF;
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitMethod(MethodTree m, Void v) {
                    Element e = s.element(getCurrentPath());
                    if (m.getBody() != null && e != null && e.getEnclosingElement() != null) {
                        String of = m.getName().contentEquals("compareTo") && m.getParameters().size() == 1
                                ? "java.lang.Comparable"
                                : m.getName().contentEquals("compare") && m.getParameters().size() == 2
                                        ? "java.util.Comparator"
                                        : null;
                        if (of != null && s.isA(e.getEnclosingElement().asType(), of)) results(m.getBody());
                    }
                    return super.visitMethod(m, v);
                }

                @Override
                public Void visitLambdaExpression(LambdaExpressionTree l, Void v) {
                    if (l.getParameters().size() == 2 && s.isA(l, "java.util.Comparator")) {
                        if (l.getBody() instanceof ExpressionTree e) result(e, new HashMap<>());
                        else results(l.getBody());
                    }
                    return super.visitLambdaExpression(l, v);
                }

                private void results(Tree body) {
                    Map<Element, ExpressionTree> locals = new HashMap<>();
                    new TreeScanner<Void, Void>() {
                        @Override
                        public Void visitVariable(VariableTree x, Void v) {
                            if (x.getInitializer() != null) locals.put(s.element(x), x.getInitializer());
                            return super.visitVariable(x, v);
                        }
                    }.scan(body, null);
                    new TreeScanner<Void, Void>() {
                        @Override
                        public Void visitReturn(ReturnTree r, Void v) {
                            result(r.getExpression(), locals);
                            return null;
                        }

                        @Override
                        public Void visitClass(ClassTree c, Void v) {
                            return null;
                        }

                        @Override
                        public Void visitLambdaExpression(LambdaExpressionTree l, Void v) {
                            return null;
                        }
                    }.scan(body, null);
                }

                private void result(ExpressionTree e, Map<Element, ExpressionTree> locals) {
                    switch (Scan.strip(e)) {
                        case ConditionalExpressionTree c -> {
                            result(c.getTrueExpression(), locals);
                            result(c.getFalseExpression(), locals);
                        }
                        case BinaryTree b when b.getKind() == Tree.Kind.MINUS -> difference(b, b, locals);
                        case TypeCastTree c
                                when Scan.strip(c.getExpression()) instanceof BinaryTree b
                                        && b.getKind() == Tree.Kind.MINUS -> difference(c, b, locals);
                        case IdentifierTree i when locals.remove(s.element(i)) instanceof ExpressionTree x -> result(
                                x,
                                locals
                        );
                        case null, default -> {
                        }
                    }
                }

                private void difference(ExpressionTree whole, BinaryTree b, Map<Element, ExpressionTree> locals) {
                    TypeKind kind = s.primitive(b);
                    if (kind == null) return;
                    ExpressionTree left = b.getLeftOperand(), right = b.getRightOperand();
                    boolean fraction = kind == TypeKind.DOUBLE || kind == TypeKind.FLOAT;
                    if (!fraction && limited(left, locals) && limited(right, locals)) return;
                    String type = switch (kind) {
                        case INT -> "Integer";
                        case LONG -> "Long";
                        case FLOAT -> "Float";
                        case DOUBLE -> "Double";
                        default -> null;
                    };
                    if (type == null) return;
                    Fix fix = s.hasComment(whole)
                            ? null
                            : s.replace(
                                    "Use '" + type + ".compare()'",
                                    whole,
                                    type + ".compare(" + s.text(Scan.strip(left)) + ", " + s.text(Scan.strip(right))
                                            + ")"
                            );
                    s.report(
                            whole,
                            fraction
                                    ? "The cast drops the fraction: numbers less than 1 apart compare as equal"
                                    : "The difference overflows for numbers that are far apart",
                            fix
                    );
                }

                /**
                 * True if {@code e} cannot be far enough below zero, or above it, for a difference to overflow.
                 */
                private boolean limited(ExpressionTree expression, Map<Element, ExpressionTree> locals) {
                    ExpressionTree e = Scan.strip(expression);
                    TypeKind kind = s.primitive(e);
                    if (kind == TypeKind.BYTE || kind == TypeKind.SHORT || kind == TypeKind.CHAR) return true;
                    if (Constants.of(s.types(), e) instanceof Long n) return n >= 0;
                    return switch (e) {
                        case MethodInvocationTree m -> LIMITED.matcher(Scan.name(m)).matches();
                        case MemberSelectTree m -> LIMITED.matcher(m.getIdentifier()).matches();
                        case ConditionalExpressionTree c -> limited(c.getTrueExpression(), locals)
                                && limited(c.getFalseExpression(), locals);
                        case IdentifierTree i when locals.get(s.element(i)) instanceof ExpressionTree x && x != e ->
                                limited(x, locals);
                        case IdentifierTree i -> LIMITED.matcher(i.getName()).matches();
                        case TypeCastTree c -> limited(c.getExpression(), locals);
                        case BinaryTree b -> switch (b.getKind()) {
                            case AND -> limited(b.getLeftOperand(), locals) || limited(b.getRightOperand(), locals);
                            case REMAINDER -> limited(b.getRightOperand(), locals);
                            default -> false;
                        };
                        default -> false;
                    };
                }
            }.run();
        }
    }
}
