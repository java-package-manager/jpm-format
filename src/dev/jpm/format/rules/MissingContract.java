package dev.jpm.format.rules;

import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.ExpressionStatementTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ThrowTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.TreeScanner;
import dev.jpm.format.FileContext;
import dev.jpm.format.ModuleApi;
import dev.jpm.format.api.Context;
import dev.jpm.format.api.Fix;
import dev.jpm.format.api.Lint;
import dev.jpm.format.api.Severity;
import dev.jpm.format.api.TypeInfo;
import dev.jpm.format.inspections.Effects;
import dev.jpm.format.nullness.Clause;
import dev.jpm.format.nullness.Contracts;
import dev.jpm.format.nullness.Null;
import dev.jpm.format.nullness.NullAnnotations;
import dev.jpm.format.nullness.Violations;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.ModuleElement;
import javax.lang.model.type.TypeKind;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Methods whose body shows a contract, or that they are pure, which callers without the source cannot see: the fix, which
 * {@code jpm format} applies, writes it as JetBrains' {@code @Contract}. One that is there is a person's to change: if it says
 * too little or the body certainly breaks it, that is reported and the fix offered. Those that are wrong are reported
 * everywhere. Else only where that is on the class or module path, for methods that cannot be overridden and that a module
 * exports. Where there is no {@code module-info.java} but the config turns the rule on, all that are not private count. Needs types.
 * {@code equals(Object)} and {@code hashCode()} count also if they can be overridden, and as pure unless they show otherwise.
 */
public final class MissingContract implements Lint {
    public static final String ID = "MissingContract";
    private static final String CONTRACT = "org.jetbrains.annotations.Contract";

    @Override
    public String id() {
        return ID;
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

    @Override
    public void check(Context ctx) {
        TypeInfo ti = ctx.types().orElse(null);
        if (ti == null || ti.elements().getTypeElement(CONTRACT) == null) return;
        ModuleElement module = ModuleApi.of(ti);
        if (module != null && ti.elements().getTypeElement(module, CONTRACT) == null) return;
        boolean all = ModuleApi.everything((FileContext) ctx, module, id());
        Contracts contracts = Contracts.of(ti);
        var at = ti.trees().getSourcePositions();
        new TreePathScanner<Void, Void>() {
            @Override
            public Void visitMethod(MethodTree m, Void v) {
                if (m.getBody() != null && ti.trees().getElement(getCurrentPath()) instanceof ExecutableElement e)
                    method(m, e);
                return super.visitMethod(m, v);
            }

            private void method(MethodTree m, ExecutableElement e) {
                int start = (int) at.getStartPosition(ti.tree(), m),
                        end = (int) at.getStartPosition(ti.tree(), m.getBody());
                if (start < 0 || end <= start) return;
                boolean asked = !e.getModifiers().contains(Modifier.PRIVATE)
                        && (all || ModuleApi.isExported(ti, module, e));
                AnnotationMirror own = Contracts.contract(e);
                if (!asked && own == null) return;
                if (Contracts.overridden(ti, e).stream().anyMatch(o -> Contracts.contract(o) != null)) return;
                if (own != null) {
                    update(m, e, own, asked);
                    return;
                }
                Contracts.Known known = contracts.of(e);
                if (known.explicit() || known.ends() || isStub(m)) return;
                List<Clause> clauses = known.clauses().stream().filter(c -> says(c, e)).toList();
                boolean pure = (known.pure() || isAssumedPure(m, e))
                        && !known.fails()
                        && e.getKind() == ElementKind.METHOD
                        && e.getReturnType().getKind() != TypeKind.VOID;
                if (clauses.isEmpty() && !pure) return;
                String annotation = annotation(clauses, pure);
                ctx.report(
                        start,
                        end,
                        "The contract can be written as @" + annotation + ", so that callers know it",
                        fix(place(m, start), annotation)
                );
            }

            /**
             * Reports the contract {@code own} of {@code e} if it is wrong, and, if {@code asked}, if the body shows more. What a
             * person wrote and the body does not show stays.
             */
            private void update(MethodTree m, ExecutableElement e, AnnotationMirror own, boolean asked) {
                AnnotationTree tree = written(m);
                if (tree == null || !NullAnnotations.qualified(own).equals(CONTRACT)) return;
                Object pureValue = NullAnnotations.value(own, "pure");
                if (Boolean.FALSE.equals(pureValue) || NullAnnotations.value(own, "mutates") != null) return;
                List<Clause> clauses;
                try {
                    clauses = Clause.parse(NullAnnotations.value(own, "value") instanceof String s ? s : "");
                } catch (IllegalArgumentException x) {
                    return;
                }
                Contracts.Known body = contracts.shown(e);
                boolean open = body == null, assumed = isAssumedPure(m, e);
                Contracts.Known shown = open && assumed && pureValue == null
                        ? new Contracts.Known(List.of(), false, true, List.of(), false, null)
                        : body;
                if (shown == null || shown.ends() || isStub(m)) return;
                List<Clause> right = new ArrayList<>(clauses);
                right.removeIf(c -> Violations.problem(c, e) != null);
                if (right.size() == clauses.size())
                    for (Violations.Violation x : Violations.of(ti, getCurrentPath(), clauses))
                        right.remove(x.clause());
                boolean wrong = right.size() < clauses.size();
                List<Clause> now = clauses;
                boolean known = right.stream().allMatch(c -> implied(c, shown.clauses()));
                if (wrong && (open || !known)) return;
                if (wrong || asked && known) {
                    List<Clause> better = shown.clauses()
                            .stream()
                            .filter(c -> says(c, e) || implied(c, right) || right.stream().anyMatch(c::implies))
                            .toList();
                    if (wrong || !better.stream().allMatch(c -> implied(c, clauses))) now = better;
                }
                boolean isPure = Boolean.TRUE.equals(pureValue), pure = isPure;
                if (e.getKind() == ElementKind.METHOD) {
                    boolean returns = e.getReturnType().getKind() != TypeKind.VOID;
                    if (isPure) pure = returns && !Effects.any(ctx, m, e);
                    else pure = returns && (shown.pure() || assumed) && !shown.fails() && (asked || wrong);
                }
                if (now.equals(clauses) && pure == isPure) return;
                int from = (int) at.getStartPosition(ti.tree(), tree), to = (int) at.getEndPosition(ti.tree(), tree);
                String name = tree.getAnnotationType().toString();
                boolean none = now.isEmpty() && !pure;
                String text = none ? "" : annotation(now, pure).substring("Contract".length());
                String better = "@Contract" + text;
                int end = to;
                while (none && end < ctx.source().length() && Character.isWhitespace(ctx.source().charAt(end))) end++;
                ctx.report(
                        from,
                        to,
                        none
                                ? "The contract is wrong, and the method has none"
                                : wrong || isPure && !pure
                                        ? "The contract is wrong; it is " + better
                                        : "The contract can be completed to " + better + ", so that callers know it",
                        (none
                                ? Fix.delete("Remove @Contract", from, end)
                                : Fix.replace("Change to " + better, from, to, "@" + name + text))
                                .ifAsked()
                );
            }

            /**
             * True if {@code m} is an {@code equals(Object)} or {@code hashCode()}, also one that can be overridden, that
             * shows no sign of doing more than it should: compute its result.
             */
            private boolean isAssumedPure(MethodTree m, ExecutableElement e) {
                if (!Contracts.isEqualsOrHashCode(e) || Effects.any(ctx, m, e)) return false;
                boolean[] acts = {false};
                new TreeScanner<Void, Void>() {
                    @Override
                    public Void visitThrow(ThrowTree t, Void v) {
                        acts[0] = true;
                        return null;
                    }

                    @Override
                    public Void visitExpressionStatement(ExpressionStatementTree t, Void v) {
                        acts[0] |= t.getExpression() instanceof MethodInvocationTree;
                        return super.visitExpressionStatement(t, v);
                    }
                }.scan(m.getBody(), null);
                return !acts[0];
            }

            private AnnotationTree written(MethodTree m) {
                for (AnnotationTree a : m.getModifiers().getAnnotations()) {
                    String n = a.getAnnotationType().toString();
                    if (!n.equals("Contract") && !n.equals(CONTRACT)) continue;
                    boolean literal = a.getArguments().stream().allMatch(x -> x instanceof LiteralTree
                            || x instanceof AssignmentTree s && s.getExpression() instanceof LiteralTree);
                    return literal ? a : null;
                }
                return null;
            }

            /**
             * Where the annotation goes: at the {@code start} of {@code m}, or after its {@code @Override} and
             * {@code @Deprecated}.
             */
            private int place(MethodTree m, int start) {
                int place = start;
                for (AnnotationTree a : m.getModifiers().getAnnotations()) {
                    String name = a.getAnnotationType().toString();
                    if (!name.equals("Override") && !name.equals("Deprecated")) continue;
                    place = (int) at.getEndPosition(ti.tree(), a);
                    while (Character.isWhitespace(ctx.source().charAt(place))) place++;
                }
                return place;
            }

            private Fix fix(int start, String annotation) {
                List<Fix.Edit> edits = new ArrayList<>();
                String name = QualifiedNames.imported(ctx.source(), ti, CONTRACT, edits);
                String indent = Trees2.indentAt(ctx.source(), start);
                String text = "@" + name + annotation.substring("Contract".length());
                edits.add(new Fix.Edit(start, start, text + (indent == null ? " " : "\n" + indent)));
                return new Fix("Add @" + annotation, edits);
            }
        }.scan(new TreePath(ti.tree()), null);
    }

    private static boolean implied(Clause c, List<Clause> by) {
        return by.stream().anyMatch(b -> b.implies(c));
    }

    /**
     * True if {@code m} only throws an {@code UnsupportedOperationException}: it is still to be written.
     */
    private static boolean isStub(MethodTree m) {
        return m.getBody().getStatements().size() == 1
                && m.getBody().getStatements().getFirst() instanceof ThrowTree t
                && t.getExpression() instanceof NewClassTree n
                && n.getIdentifier().toString().endsWith("UnsupportedOperationException");
    }

    /**
     * The whole annotation, without its {@code @}: {@code pure} is only written if true, and a value only if there is one.
     */
    private static String annotation(List<Clause> clauses, boolean pure) {
        if (clauses.isEmpty()) return "Contract(pure = true)";
        String text = clauses.stream().map(Clause::toString).collect(Collectors.joining("; ", "\"", "\""));
        return pure ? "Contract(value = " + text + ", pure = true)" : "Contract(" + text + ")";
    }

    /**
     * False if {@code c} says no more than the nullness annotations of {@code e} do.
     */
    private static boolean says(Clause c, ExecutableElement e) {
        for (int k = 0; k < c.args().size(); k++) {
            if (c.args().get(k) == Clause.Arg.NULL
                    && NullAnnotations.of(e.getParameters().get(k)).value() == Null.NON_NULL)
                return false;
        }
        return c.effect() != Clause.Effect.NOT_NULL || NullAnnotations.of(e).value() != Null.NON_NULL;
    }
}
