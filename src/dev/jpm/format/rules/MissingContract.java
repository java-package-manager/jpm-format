package dev.jpm.format.rules;

import com.sun.source.tree.ImportTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import dev.jpm.format.FileContext;
import dev.jpm.format.ModuleApi;
import dev.jpm.format.api.Context;
import dev.jpm.format.api.Fix;
import dev.jpm.format.api.Lint;
import dev.jpm.format.api.Severity;
import dev.jpm.format.api.TypeInfo;
import dev.jpm.format.nullness.Clause;
import dev.jpm.format.nullness.Contracts;
import dev.jpm.format.nullness.Null;
import dev.jpm.format.nullness.NullAnnotations;

import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.ModuleElement;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Methods whose body shows a contract that callers without the source cannot see: the fix writes it as JetBrains'
 * {@code @Contract}. Only where that is on the class or module path, for methods that cannot be overridden and that a module
 * exports. With {@code --all}, and where there is no {@code module-info.java} but the config turns the rule on, all that are not
 * private count. Contracts that only say what kind of object is always returned need {@code --all}. Needs types.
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
        boolean everywhere = ((FileContext) ctx).everywhere();
        boolean all = ModuleApi.everything((FileContext) ctx, module, id());
        if (!all && module == null) return;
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
                if (start < 0
                        || end <= start
                        || e.getModifiers().contains(Modifier.PRIVATE)
                        || !all && !ModuleApi.isExported(ti, module, e)
                        || Contracts.contract(e) != null)
                    return;
                if (Contracts.overridden(ti, e).stream().anyMatch(o -> Contracts.contract(o) != null)) return;
                Contracts.Known known = contracts.of(e);
                if (known.explicit() || known.ends()) return;
                List<Clause> clauses = known.clauses().stream().filter(c -> says(c, e)).toList();
                if (clauses.isEmpty() || !everywhere && clauses.stream().allMatch(MissingContract::isMinor)) return;
                String text = clauses.stream().map(Clause::toString).collect(Collectors.joining("; "));
                boolean pure = known.pure() && !known.fails() && e.getKind() == ElementKind.METHOD;
                String annotation =
                        "Contract(" + (pure ? "value = \"" + text + "\", pure = true" : "\"" + text + "\"") + ")";
                ctx.report(
                        start,
                        end,
                        "The contract '" + text + "' can be written as @Contract, so that callers know it",
                        fix(start, annotation));
            }

            private Fix fix(int start, String annotation) {
                List<Fix.Edit> edits = new ArrayList<>();
                boolean imported = false, other = false;
                for (ImportTree i : ti.tree().getImports()) {
                    String n = i.getQualifiedIdentifier().toString();
                    if (i.isStatic()) continue;
                    imported |= n.equals(CONTRACT) || n.equals("org.jetbrains.annotations.*");
                    other |= n.endsWith(".Contract") && !n.equals(CONTRACT);
                }
                String indent = Trees2.indentAt(ctx.source(), start);
                String name = other ? CONTRACT.substring(0, CONTRACT.lastIndexOf('.') + 1) : "";
                edits.add(new Fix.Edit(start, start, "@" + name + annotation + (indent == null ? " " : "\n" + indent)));
                if (!imported && !other) edits.add(QualifiedNames.importEdit(ctx.source(), ti, Set.of(CONTRACT)));
                return new Fix("Add @Contract", edits);
            }
        }.scan(new TreePath(ti.tree()), null);
    }

    /**
     * True if {@code c} only says that a method always returns a new object, {@code this} or something that is not null, which
     * helps callers little.
     */
    private static boolean isMinor(Clause c) {
        return c.unconditional()
                && (c.effect() == Clause.Effect.NEW
                        || c.effect() == Clause.Effect.THIS
                        || c.effect() == Clause.Effect.NOT_NULL);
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
