package dev.jpm.format.rules;

import com.sun.source.tree.AnnotatedTypeTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.ParameterizedTypeTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import dev.jpm.format.ModuleApi;
import dev.jpm.format.api.Context;
import dev.jpm.format.api.Fix;
import dev.jpm.format.api.Lint;
import dev.jpm.format.api.Severity;
import dev.jpm.format.api.TypeInfo;
import dev.jpm.format.nullness.Contracts;
import dev.jpm.format.nullness.Mutability;

import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.ModuleElement;
import java.util.ArrayList;
import java.util.List;

/**
 * Methods that always return a collection or map which cannot be modified, but do not say so: the fix, which
 * {@code jpm format} applies, writes JetBrains' {@code @Unmodifiable}, or {@code @UnmodifiableView} if it shows the changes
 * of another collection. Only where these are on the class or module path, and for methods that are not private and that
 * cannot be overridden, as an override may return any collection. Needs types.
 */
public final class MissingUnmodifiable implements Lint {
    public static final String ID = "MissingUnmodifiable";
    private static final String UNMODIFIABLE = "org.jetbrains.annotations.Unmodifiable";
    private static final String VIEW = "org.jetbrains.annotations.UnmodifiableView";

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
        if (ti == null || !sees(ti, UNMODIFIABLE) || !sees(ti, VIEW)) return;
        SourcePositions at = ti.trees().getSourcePositions();
        Mutability mutability = new Mutability(ti);
        new TreePathScanner<Void, Void>() {
            @Override
            public Void visitMethod(MethodTree m, Void v) {
                if (m.getBody() != null
                        && m.getReturnType() != null
                        && ti.trees().getElement(getCurrentPath()) instanceof ExecutableElement e)
                    method(m, e);
                return super.visitMethod(m, v);
            }

            private void method(MethodTree m, ExecutableElement e) {
                if (e.getModifiers().contains(Modifier.PRIVATE)
                        || Contracts.overridable(e)
                        || !mutability.isCollection(e.getReturnType())
                        || Mutability.declared(e) != null)
                    return;
                String annotation = switch (mutability.returned(e)) {
                    case UNMODIFIABLE -> UNMODIFIABLE;
                    case VIEW -> VIEW;
                    case UNKNOWN, NONE -> null;
                };
                if (annotation == null) return;
                int start = start(m.getReturnType()), end = end(m.getReturnType()), place = place(m.getReturnType());
                if (start < 0 || end <= start || place < start) return;
                List<Fix.Edit> edits = new ArrayList<>();
                String name = QualifiedNames.imported(ctx.source(), ti, annotation, edits);
                edits.add(new Fix.Edit(place, place, "@" + name + " "));
                String simple = annotation.substring(annotation.lastIndexOf('.') + 1);
                ctx.report(
                        start,
                        end,
                        "The result of '" + e.getSimpleName() + "' cannot be modified; @" + simple
                                + " tells its callers",
                        new Fix("Add @" + simple, edits)
                );
            }

            private int start(Tree t) {
                return (int) at.getStartPosition(ti.tree(), t);
            }

            private int end(Tree t) {
                return (int) at.getEndPosition(ti.tree(), t);
            }

            /**
             * Where an annotation of {@code type} goes: before its simple name, also if that is qualified.
             */
            private int place(Tree type) {
                return switch (type) {
                    case AnnotatedTypeTree a -> place(a.getUnderlyingType());
                    case ParameterizedTypeTree p -> place(p.getType());
                    case MemberSelectTree s -> end(s) - s.getIdentifier().length();
                    default -> start(type);
                };
            }
        }.scan(new TreePath(ti.tree()), null);
    }

    private static boolean sees(TypeInfo ti, String annotation) {
        ModuleElement module = ModuleApi.of(ti);
        return module == null
                ? ti.elements().getTypeElement(annotation) != null
                : ti.elements().getTypeElement(module, annotation) != null;
    }
}
