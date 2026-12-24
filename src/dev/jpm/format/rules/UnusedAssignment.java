package dev.jpm.format.rules;

import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.BlockTree;
import com.sun.source.tree.CompoundAssignmentTree;
import com.sun.source.tree.ExpressionStatementTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.StatementTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreeScanner;
import dev.jpm.format.api.Context;
import dev.jpm.format.api.Fix;
import dev.jpm.format.api.Lint;
import dev.jpm.format.inspections.Scan;

import java.util.List;
import java.util.Set;

/**
 * A value assigned to a local variable that is never read: the variable is assigned again before any read, or its
 * block ends. Followed only through the statements of the block that declares the variable, one after another: a
 * statement that names the variable anywhere else, in a nested block, a loop or a condition, counts as a read. That is
 * certain, since nothing outside the block can see the variable and lambdas cannot capture one that is assigned
 * again. The initializer of a variable that is then assigned before it is read is reported too. The fix deletes the
 * assignment, or the initializer, when its value has no side effects.
 */
public final class UnusedAssignment implements Lint {
    @Override
    public String id() {
        return "UnusedAssignment";
    }

    @Override
    public String category() {
        return "suspicious";
    }

    @Override
    public String docs() {
        return Builtins.docs(id());
    }

    @Override
    public Set<String> aliases() {
        return Set.of("unused");
    }

    @Override
    public void check(Context ctx) {
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitBlock(BlockTree b, Void v) {
                List<? extends StatementTree> st = b.getStatements();
                for (int d = 0; d < st.size(); d++) {
                    if (st.get(d) instanceof VariableTree var
                            && !UnusedLocalVariable.skipName(var.getName().toString())) {
                        follow(st, d, var);
                    }
                }
                return super.visitBlock(b, v);
            }

            private void follow(List<? extends StatementTree> st, int d, VariableTree var) {
                String name = var.getName().toString();
                StatementTree pending = var.getInitializer() != null ? var : null;
                boolean read = false;
                for (int k = d + 1; k < st.size(); k++) {
                    StatementTree s = st.get(k);
                    ExpressionTree write = write(s, name);
                    if (write == null) {
                        if (Trees2.usesIdentifier(s, name)) {
                            pending = null;
                            read = true;
                        }
                        continue;
                    }
                    boolean reads =
                            !(write instanceof AssignmentTree a) || Trees2.usesIdentifier(a.getExpression(), name);
                    if (reads) read = true;
                    if (pending != null && !reads) report(pending, name, true);
                    pending = s;
                }
                if (pending != null && pending != var && read) report(pending, name, false);
            }

            private void report(StatementTree s, String name, boolean overwritten) {
                if (s instanceof VariableTree var) {
                    ExpressionTree init = var.getInitializer();
                    boolean inferred = var.getType() == null
                            || ctx.end(var.getType()) <= ctx.start(var.getType())
                            || Trees2.text(ctx, var.getType()).equals("var");
                    Fix fix = Scan.pure(init) && !inferred
                            ? Fix.delete("Remove the initializer", nameEnd(ctx, var), ctx.end(init))
                            : null;
                    ctx.report(
                            init,
                            "Initializer of '" + name + "' is never used: it is assigned again before it is read",
                            fix
                    );
                    return;
                }
                ExpressionTree e = ((ExpressionStatementTree) s).getExpression();
                ExpressionTree value = switch (e) {
                    case AssignmentTree a -> a.getExpression();
                    case CompoundAssignmentTree c -> c.getExpression();
                    default -> null;
                };
                Fix fix = value == null || Scan.pure(value) ? delete(ctx, s) : null;
                ctx.report(
                        e,
                        "The value assigned to '" + name
                                + "' is never used" + (overwritten ? ": it is assigned again before it is read" : ""),
                        fix
                );
            }
        }.scan(ctx.tree(), null);
    }

    /**
     * Where the variable's name ends, so that {@code int x = 1} becomes {@code int x}.
     */
    private static int nameEnd(Context ctx, VariableTree var) {
        String src = ctx.source();
        int eq = src.lastIndexOf('=', ctx.start(var.getInitializer()));
        int k = eq;
        while (k > 0 && Character.isWhitespace(src.charAt(k - 1))) k--;
        return k;
    }

    private static Fix delete(Context ctx, StatementTree s) {
        int[] r = Trees2.wholeLines(ctx.source(), ctx.start(s), ctx.end(s));
        return Fix.delete("Remove the assignment", r[0], r[1]);
    }

    /**
     * The write {@code s} is if it is only an assignment, compound assignment, {@code ++} or {@code --} of
     * {@code name}; otherwise null.
     */
    private static ExpressionTree write(StatementTree s, String name) {
        if (!(s instanceof ExpressionStatementTree es)) return null;
        ExpressionTree e = es.getExpression();
        ExpressionTree target = switch (e) {
            case AssignmentTree a -> a.getVariable();
            case CompoundAssignmentTree c -> c.getVariable();
            case UnaryTree u
                    when u.getKind() == Tree.Kind.POSTFIX_INCREMENT
                            || u.getKind() == Tree.Kind.PREFIX_INCREMENT
                            || u.getKind() == Tree.Kind.POSTFIX_DECREMENT
                            || u.getKind() == Tree.Kind.PREFIX_DECREMENT -> u.getExpression();
            default -> null;
        };
        return target != null && Scan.strip(target) instanceof IdentifierTree id && id.getName().contentEquals(name)
                ? e
                : null;
    }
}
