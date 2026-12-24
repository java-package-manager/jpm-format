package dev.jpm.format.inspections;

import com.sun.source.tree.ArrayAccessTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompoundAssignmentTree;
import com.sun.source.tree.ConditionalExpressionTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.IfTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.util.TreeScanner;

import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * What a method's body assigns besides its own variables.
 */
final class Effects {
    /**
     * An assignment to {@code at}, a part of {@code owner}: {@code this}, {@code static} or {@code param1}.
     */
    record Change(ExpressionTree at, String owner) {
    }

    private Effects() {
    }

    /**
     * The assignments in {@code m} to fields and array elements of something that was there before the call. Those of objects
     * the method may have made itself are left out, as are private fields that a condition of the method reads: caches.
     */
    static List<Change> of(Scan s, MethodTree m, ExecutableElement e) {
        List<Change> out = new ArrayList<>();
        Set<String> conditions = new HashSet<>(), assigned = new HashSet<>();
        new TreeScanner<Void, Void>() {
            private void target(ExpressionTree t) {
                ExpressionTree x = Scan.strip(t);
                if (x instanceof IdentifierTree i) assigned.add(i.getName().toString());
                String owner = owner(x);
                if (owner != null) out.add(new Change(x, owner));
            }

            private String owner(ExpressionTree x) {
                Element f = s.element(x);
                boolean isField = !(x instanceof ArrayAccessTree) && f != null && f.getKind().isField();
                if (!isField && !(x instanceof ArrayAccessTree)) return null;
                return isField && f.getModifiers().contains(Modifier.STATIC) ? "static" : root(x);
            }

            private String root(ExpressionTree t) {
                ExpressionTree x = Scan.strip(t);
                if (x instanceof ArrayAccessTree a) return root(a.getExpression());
                Element el = s.element(x);
                if (el != null && el.getKind().isField() && el.getModifiers().contains(Modifier.STATIC))
                    return "static";
                if (x instanceof MemberSelectTree a) return root(a.getExpression());
                if (!(x instanceof IdentifierTree i) || el == null) return null;
                if (i.getName().contentEquals("this") || el.getKind().isField()) return "this";
                int k = e.getParameters().indexOf(el);
                return k < 0 ? null : "param" + (k + 1);
            }

            private void condition(Tree t) {
                new TreeScanner<Void, Void>() {
                    @Override
                    public Void visitIdentifier(IdentifierTree i, Void v) {
                        conditions.add(i.getName().toString());
                        return null;
                    }

                    @Override
                    public Void visitMemberSelect(MemberSelectTree x, Void v) {
                        conditions.add(x.getIdentifier().toString());
                        return super.visitMemberSelect(x, v);
                    }
                }.scan(t, null);
            }

            @Override
            public Void visitIf(IfTree i, Void v) {
                condition(i.getCondition());
                return super.visitIf(i, v);
            }

            @Override
            public Void visitConditionalExpression(ConditionalExpressionTree c, Void v) {
                condition(c.getCondition());
                return super.visitConditionalExpression(c, v);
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

            @Override
            public Void visitLambdaExpression(LambdaExpressionTree l, Void v) {
                return null;
            }

            @Override
            public Void visitClass(ClassTree c, Void v) {
                return null;
            }
        }.scan(m.getBody(), null);
        out.removeIf(c -> {
            Element f = s.element(c.at());
            if (c.owner().startsWith("param"))
                return assigned.contains(e.getParameters()
                        .get(Integer.parseInt(c.owner().substring(5)) - 1)
                        .getSimpleName()
                        .toString());
            return f != null
                    && f.getKind().isField()
                    && f.getModifiers().contains(Modifier.PRIVATE)
                    && conditions.contains(f.getSimpleName().toString());
        });
        return out;
    }
}
