package dev.jpm.format.rules;

import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.BlockTree;
import com.sun.source.tree.CaseTree;
import com.sun.source.tree.CatchTree;
import com.sun.source.tree.CompoundAssignmentTree;
import com.sun.source.tree.EnhancedForLoopTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.ForLoopTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.StatementTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.tree.UnionTypeTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.TreeScanner;
import dev.jpm.format.api.Context;
import dev.jpm.format.api.Fix;
import dev.jpm.format.api.Lint;
import dev.jpm.format.api.Severity;

import javax.lang.model.element.Modifier;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A local variable or parameter that is never assigned after it is initialized, so it can be {@code final}, as
 * IntelliJ's inspection of the same name reports; off by default, as there. It counts: parameters of methods, constructors and lambdas'
 * enclosing methods that have a body; local variables declared with an initializer, one per declaration; for-each
 * variables; and the parameter of a catch that catches one type. Resources, multi-catch parameters and pattern
 * variables are already final, lambda parameters and variables declared without an initializer are left alone.
 * Nothing that may be assigned is reported: any assignment, compound assignment, {@code ++} or {@code --} of a
 * simple name that is the variable's, anywhere in its scope (a whole {@code switch} for a variable in one of its
 * cases), keeps it, even if the name means another variable there. The fix adds {@code final} after the
 * declaration's annotations; it is offered, and applied only if the rule is in {@code linter.quickFix}.
 */
public final class LocalCanBeFinal implements Lint {
    @Override
    public String id() {
        return "LocalCanBeFinal";
    }

    @Override
    public String category() {
        return "style";
    }

    @Override
    public Severity severity() {
        return Severity.OFF;
    }

    @Override
    public String docs() {
        return Builtins.docs(id());
    }

    @Override
    public void check(Context ctx) {
        Map<Tree, Set<String>> assignedIn = new IdentityHashMap<>();
        new TreePathScanner<Void, Void>() {
            @Override
            public Void visitMethod(MethodTree m, Void v) {
                if (m.getBody() != null) {
                    for (VariableTree p : m.getParameters()) {
                        if (ctx.start(p) >= ctx.start(m)) candidate(p, m.getBody(), "Parameter");
                    }
                }
                return super.visitMethod(m, v);
            }

            @Override
            public Void visitBlock(BlockTree b, Void v) {
                locals(b.getStatements(), b);
                return super.visitBlock(b, v);
            }

            @Override
            public Void visitCase(CaseTree c, Void v) {
                if (c.getStatements() != null) locals(c.getStatements(), getCurrentPath().getParentPath().getLeaf());
                return super.visitCase(c, v);
            }

            @Override
            public Void visitForLoop(ForLoopTree f, Void v) {
                locals(f.getInitializer(), f);
                return super.visitForLoop(f, v);
            }

            @Override
            public Void visitEnhancedForLoop(EnhancedForLoopTree f, Void v) {
                candidate(f.getVariable(), f.getStatement(), "Variable");
                return super.visitEnhancedForLoop(f, v);
            }

            @Override
            public Void visitCatch(CatchTree c, Void v) {
                if (!(c.getParameter().getType() instanceof UnionTypeTree)) {
                    candidate(c.getParameter(), c.getBlock(), "Parameter");
                }
                return super.visitCatch(c, v);
            }

            /**
             * The local variables declared among {@code statements}, in {@code scope}; a declaration of several
             * variables (they share a start) is left alone, since {@code final} would apply to all of them.
             */
            private void locals(List<? extends StatementTree> statements, Tree scope) {
                Map<Integer, Integer> starts = new HashMap<>();
                for (StatementTree s : statements) {
                    if (s instanceof VariableTree var) starts.merge(ctx.start(var), 1, Integer::sum);
                }
                for (StatementTree s : statements) {
                    if (s instanceof VariableTree var && var.getInitializer() != null && starts.get(ctx.start(var)) == 1) {
                        candidate(var, scope, "Variable");
                    }
                }
            }

            private void candidate(VariableTree var, Tree scope, String kind) {
                if (var.getModifiers().getFlags().contains(Modifier.FINAL) || scope == null) return;
                String name = var.getName().toString();
                if (assignedIn.computeIfAbsent(scope, LocalCanBeFinal::assigned).contains(name)) return;
                int at = nameAt(ctx, var);
                if (at < 0) return;
                ctx.report(at, at + name.length(), kind + " '" + name + "' can be final", fix(ctx, var));
            }
        }.scan(new TreePath(ctx.tree()), null);
    }

    /**
     * The simple names assigned, compound-assigned, incremented or decremented anywhere in {@code scope}.
     */
    private static Set<String> assigned(Tree scope) {
        Set<String> out = new HashSet<>();
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitAssignment(AssignmentTree a, Void v) {
                add(a.getVariable());
                return super.visitAssignment(a, v);
            }

            @Override
            public Void visitCompoundAssignment(CompoundAssignmentTree a, Void v) {
                add(a.getVariable());
                return super.visitCompoundAssignment(a, v);
            }

            @Override
            public Void visitUnary(UnaryTree u, Void v) {
                switch (u.getKind()) {
                    case PREFIX_INCREMENT, PREFIX_DECREMENT, POSTFIX_INCREMENT, POSTFIX_DECREMENT ->
                            add(u.getExpression());
                    default -> {
                    }
                }
                return super.visitUnary(u, v);
            }

            private void add(ExpressionTree target) {
                while (target instanceof ParenthesizedTree p) target = p.getExpression();
                if (target instanceof IdentifierTree id) out.add(id.getName().toString());
            }
        }.scan(scope, null);
        return out;
    }

    /**
     * Where the variable's name is: the first time it appears as a word after its type, or after {@code var}.
     */
    private static int nameAt(Context ctx, VariableTree var) {
        int from = var.getType() != null && ctx.end(var.getType()) > 0 ? ctx.end(var.getType()) : ctx.start(var);
        if (from < 0) return -1;
        Matcher m = Pattern.compile("\\b" + Pattern.quote(var.getName().toString()) + "\\b").matcher(ctx.source());
        return m.find(from) ? m.start() : -1;
    }

    /**
     * Adds {@code final} after the last annotation of the declaration, or before it if it has none.
     */
    private static Fix fix(Context ctx, VariableTree var) {
        var annotations = var.getModifiers().getAnnotations();
        if (annotations.isEmpty()) return Fix.insert("Make final", ctx.start(var), "final ");
        return Fix.insert("Make final", ctx.end(annotations.get(annotations.size() - 1)), " final");
    }
}
