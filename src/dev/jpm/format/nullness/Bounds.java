package dev.jpm.format.nullness;

import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.BreakTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompoundAssignmentTree;
import com.sun.source.tree.ContinueTree;
import com.sun.source.tree.DoWhileLoopTree;
import com.sun.source.tree.EnhancedForLoopTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.ForLoopTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.StatementTree;
import com.sun.source.tree.SwitchExpressionTree;
import com.sun.source.tree.SwitchTree;
import com.sun.source.tree.ThrowTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.tree.WhileLoopTree;
import com.sun.source.tree.YieldTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreeScanner;
import dev.jpm.format.api.TypeInfo;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.type.TypeKind;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Finds the loops that count up to a number in steps of one, with nothing to see in them that ends them before or
 * changes the number.
 */
final class Bounds {
    /**
     * A loop whose variable {@code name} counts up to {@code to}, itself {@code included} or not. It depends on the objects that
     * the variables {@code others} hold not being the one whose length {@code to} is.
     */
    record Count(String name, ExpressionTree to, boolean included, Set<String> others) {
    }

    /**
     * Methods that by their name are called to end what is going on.
     */
    private static final Pattern ENDS = Pattern.compile("(fail|throw|exit|abort|halt)\\w*|sneakyThrow");

    private final TypeInfo ti;
    private final TreePath unit;
    private final Contracts contracts;
    private final Map<StatementTree, Optional<Count>> counts = new HashMap<>();

    Bounds(TypeInfo ti, Contracts contracts) {
        this.ti = ti;
        this.unit = new TreePath(ti.tree());
        this.contracts = contracts;
    }

    /**
     * How {@code l} counts, or null if it does not or may end otherwise.
     */
    Count count(StatementTree l) {
        return counts.computeIfAbsent(l, x -> Optional.ofNullable(find(x))).orElse(null);
    }

    private Count find(StatementTree loop) {
        return switch (loop) {
            case ForLoopTree l when l.getUpdate().size() == 1 -> find(
                    l.getCondition(),
                    l.getStatement(),
                    l.getUpdate().getFirst().getExpression()
            );
            case WhileLoopTree l -> find(l.getCondition(), l.getStatement(), null);
            case DoWhileLoopTree l -> find(l.getCondition(), l.getStatement(), null);
            default -> null;
        };
    }

    /**
     * How the loop of {@code body} counts, whose step is {@code update}, or somewhere in the body if that is null.
     */
    private Count find(ExpressionTree condition, StatementTree body, ExpressionTree update) {
        if (condition == null || !(strip(condition) instanceof BinaryTree b)) return null;
        boolean turned = b.getKind() == Tree.Kind.GREATER_THAN || b.getKind() == Tree.Kind.GREATER_THAN_EQUAL;
        boolean included = b.getKind() == Tree.Kind.LESS_THAN_EQUAL || b.getKind() == Tree.Kind.GREATER_THAN_EQUAL;
        if (!turned && !included && b.getKind() != Tree.Kind.LESS_THAN) return null;
        ExpressionTree counter = strip(turned ? b.getRightOperand() : b.getLeftOperand());
        ExpressionTree to = strip(turned ? b.getLeftOperand() : b.getRightOperand());
        if (!(counter instanceof IdentifierTree i) || !isInt(i) || !isVariable(element(i))) return null;
        String name = i.getName().toString();
        Set<String> assigned = Analysis.assignedIn(body);
        if (update == null ? !stepsOnce(body, name) : !isStep(update, name) || assigned.contains(name)) return null;
        if (Constants.of(ti, to) != null) return scan(body, name, to, included, null, false);
        ExpressionTree object = null;
        boolean changes = false;
        if (to instanceof MemberSelectTree m && m.getIdentifier().contentEquals("length") && element(m) != null) {
            if (ti.trees().getTypeMirror(new TreePath(unit, m.getExpression())).getKind() != TypeKind.ARRAY)
                return null;
            object = strip(m.getExpression());
        } else if (to instanceof MethodInvocationTree m
                && m.getMethodSelect() instanceof MemberSelectTree s
                && element(m) instanceof ExecutableElement e
                && Library.lengths(e) instanceof Library.Lengths length
                && length.returned() == Library.Returned.LENGTH) {
            object = strip(s.getExpression());
            changes = !length.lasts();
        }
        ExpressionTree variable = object == null ? to : object;
        String simple = switch (variable) {
            case IdentifierTree x -> x.getName().toString();
            case MemberSelectTree x when x.getExpression().toString().equals("this") -> x.getIdentifier().toString();
            default -> null;
        };
        Element e = simple == null ? null : element(variable);
        if (e == null || assigned.contains(simple) || object == null && !isInt(variable)) return null;
        if (!isVariable(e)) {
            if (e.getKind() != ElementKind.FIELD || e.getModifiers().contains(Modifier.VOLATILE)) return null;
            changes |= !e.getModifiers().contains(Modifier.FINAL);
        }
        return scan(body, name, to, included, simple, changes);
    }

    /**
     * The count if the body has no way out of the loop to see and, if the number {@code changes} with other code, runs none that
     * may change it.
     */
    private Count scan(
            StatementTree body,
            String name,
            ExpressionTree to,
            boolean included,
            String object,
            boolean changes
    ) {
        Set<String> others = new HashSet<>();
        boolean[] ok = {true};
        new TreeScanner<Void, Void>() {
            private int loops;
            private int switches;
            private int yields;

            @Override
            public Void scan(Tree t, Void v) {
                if (!ok[0] || t == null) return null;
                switch (t) {
                    case ReturnTree r -> ok[0] = false;
                    case ThrowTree r -> ok[0] = false;
                    case YieldTree y -> ok[0] = yields > 0;
                    case BreakTree b -> ok[0] = b.getLabel() == null && loops + switches > 0;
                    case ContinueTree c -> ok[0] = c.getLabel() == null;
                    case LambdaExpressionTree x -> {
                        ok[0] = !changes;
                        return null;
                    }
                    case MemberReferenceTree x -> ok[0] = !changes;
                    case ClassTree c -> {
                        return null;
                    }
                    case MethodInvocationTree m -> ok[0] = stays(m, m.getMethodSelect());
                    case NewClassTree n -> ok[0] = stays(n, null);
                    default -> {
                    }
                }
                int loop = isLoop(t) ? 1 : 0,
                        choice = t instanceof SwitchTree ? 1 : 0,
                        value = t instanceof SwitchExpressionTree ? 1 : 0;
                loops += loop;
                switches += choice;
                yields += value;
                super.scan(t, v);
                loops -= loop;
                switches -= choice;
                yields -= value;
                return null;
            }

            /**
             * True if {@code call} is not known to end the loop, nor able to change its number.
             */
            private boolean stays(ExpressionTree call, ExpressionTree select) {
                if (!(element(call) instanceof ExecutableElement e)) return false;
                Contracts.Known known = contracts.of(e);
                if (known.ends()
                        || ENDS.matcher(e.getSimpleName()).matches()
                        || known.clauses().stream()
                                .anyMatch(c -> c.unconditional() && c.effect() == Clause.Effect.FAIL))
                    return false;
                if (!changes || known.pure() || Library.reads(e)) return true;
                String owner = e.getEnclosingElement().toString();
                if (owner.equals("java.io.PrintStream")) return true;
                if (!owner.startsWith("java.util.") && !owner.startsWith("java.lang.")) return false;
                if (select == null) return e.getParameters().stream().allMatch(p -> p.asType().getKind().isPrimitive());
                if (!Library.fills(e)
                        || !(select instanceof MemberSelectTree s)
                        || !(strip(s.getExpression()) instanceof IdentifierTree on)
                        || !isVariable(element(on))
                        || on.getName().contentEquals(Objects.requireNonNullElse(object, ""))) {
                    return false;
                }
                others.add(on.getName().toString());
                return true;
            }
        }.scan(body, null);
        return ok[0] ? new Count(name, to, included, others) : null;
    }

    private static boolean isLoop(Tree t) {
        return t instanceof WhileLoopTree
                || t instanceof DoWhileLoopTree
                || t instanceof ForLoopTree
                || t instanceof EnhancedForLoopTree;
    }

    /**
     * True if {@code body} adds one to {@code name} in one place, at most once in each round, and changes it nowhere else.
     */
    private static boolean stepsOnce(StatementTree body, String name) {
        int[] steps = {0};
        new TreeScanner<Void, Void>() {
            private int loops;

            @Override
            public Void scan(Tree t, Void v) {
                if (t == null || t instanceof ClassTree) return null;
                ExpressionTree target = switch (t) {
                    case UnaryTree u -> switch (u.getKind()) {
                        case PREFIX_INCREMENT, POSTFIX_INCREMENT, PREFIX_DECREMENT, POSTFIX_DECREMENT ->
                                u.getExpression();
                        default -> null;
                    };
                    case CompoundAssignmentTree a -> a.getVariable();
                    case AssignmentTree a -> a.getVariable();
                    default -> null;
                };
                if (target != null && strip(target).toString().equals(name))
                    steps[0] += loops == 0 && isStep((ExpressionTree) t, name) ? 1 : 2;
                int loop = isLoop(t) ? 1 : 0;
                loops += loop;
                super.scan(t, v);
                loops -= loop;
                return null;
            }
        }.scan(body, null);
        return steps[0] == 1;
    }

    private static boolean isStep(ExpressionTree update, String name) {
        return switch (strip(update)) {
            case UnaryTree u -> (u.getKind() == Tree.Kind.PREFIX_INCREMENT
                    || u.getKind() == Tree.Kind.POSTFIX_INCREMENT)
                    && strip(u.getExpression()).toString().equals(name);
            case CompoundAssignmentTree a -> a.getKind() == Tree.Kind.PLUS_ASSIGNMENT
                    && List.of(name, "1")
                            .equals(List.of(strip(a.getVariable()).toString(), a.getExpression().toString()));
            default -> false;
        };
    }

    private boolean isInt(ExpressionTree e) {
        return element(e) instanceof Element x && x.asType().getKind() == TypeKind.INT;
    }

    private static boolean isVariable(Element e) {
        return e != null
                && switch (e.getKind()) {
                    case LOCAL_VARIABLE, PARAMETER, EXCEPTION_PARAMETER, RESOURCE_VARIABLE, BINDING_VARIABLE -> true;
                    default -> false;
                };
    }

    private Element element(Tree t) {
        return ti.trees().getElement(new TreePath(unit, t));
    }

    private static ExpressionTree strip(ExpressionTree e) {
        ExpressionTree x = e;
        while (x instanceof ParenthesizedTree p) x = p.getExpression();
        return x;
    }
}
