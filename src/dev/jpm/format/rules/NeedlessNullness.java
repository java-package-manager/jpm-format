package dev.jpm.format.rules;

import com.sun.source.tree.AnnotatedTypeTree;
import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.ArrayTypeTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.ParameterizedTypeTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.TypeParameterTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.tree.WildcardTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import dev.jpm.format.api.Context;
import dev.jpm.format.api.Fix;
import dev.jpm.format.api.TypeInfo;
import dev.jpm.format.nullness.Analysis;
import dev.jpm.format.nullness.Bodies;
import dev.jpm.format.nullness.Null;
import dev.jpm.format.nullness.NullAnnotations;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Nullness annotations that {@link Nullability} reports as needless: a non-null one where that is the default, as in
 * {@code @NullMarked} code, and a nullable one on a final field that only ever gets values that are not null.
 */
final class NeedlessNullness {
    private final Context ctx;
    private final TypeInfo ti;
    private final Set<Integer> reported = new HashSet<>();
    /**
     * The final fields that are declared nullable, with that annotation.
     */
    private final Map<Element, AnnotationTree> nullable = new LinkedHashMap<>();
    private final Map<Element, List<Tree>> assignments = new LinkedHashMap<>();

    private NeedlessNullness(Context ctx, TypeInfo ti) {
        this.ctx = ctx;
        this.ti = ti;
    }

    static void check(Context ctx, TypeInfo ti) {
        NeedlessNullness n = new NeedlessNullness(ctx, ti);
        n.nonNull();
        n.fields();
    }

    private Element element(TreePath path) {
        return ti.trees().getElement(path);
    }

    private void report(AnnotationTree a, String message) {
        int start = (int) ti.trees().getSourcePositions().getStartPosition(ti.tree(), a);
        int end = (int) ti.trees().getSourcePositions().getEndPosition(ti.tree(), a);
        if (start < 0 || end <= start || !reported.add(start)) return;
        int to = end;
        while (to < ctx.source().length() && Character.isWhitespace(ctx.source().charAt(to))) to++;
        ctx.report(start, end, message, Fix.delete("Remove the annotation", start, to));
    }

    private void nonNull() {
        new TreePathScanner<Void, Void>() {
            @Override
            public Void visitVariable(VariableTree t, Void v) {
                Element e = element(getCurrentPath());
                if (e != null) {
                    declared(e, e.asType(), t.getModifiers().getAnnotations(), t.getType());
                    if (e.getKind() == ElementKind.FIELD
                            && e.getModifiers().contains(Modifier.FINAL)
                            && e.getEnclosingElement().getKind() != ElementKind.RECORD)
                        candidate(e, t);
                    if (e.getKind() == ElementKind.FIELD && t.getInitializer() != null)
                        assignments.computeIfAbsent(e, k -> new ArrayList<>()).add(t);
                }
                return super.visitVariable(t, v);
            }

            @Override
            public Void visitMethod(MethodTree t, Void v) {
                Element e = element(getCurrentPath());
                if (e != null && e.getKind() == ElementKind.METHOD)
                    declared(
                            e,
                            ((ExecutableElement) e).getReturnType(),
                            t.getModifiers().getAnnotations(),
                            t.getReturnType()
                    );
                return super.visitMethod(t, v);
            }

            @Override
            public Void visitAssignment(AssignmentTree t, Void v) {
                Element e = element(new TreePath(getCurrentPath(), t.getVariable()));
                if (e != null && e.getKind() == ElementKind.FIELD)
                    assignments.computeIfAbsent(e, k -> new ArrayList<>()).add(t);
                return super.visitAssignment(t, v);
            }

            /**
             * An annotation on a part of a type: a type argument, a bound or the elements of an array.
             */
            @Override
            public Void visitAnnotatedType(AnnotatedTypeTree t, Void v) {
                Tree in = getCurrentPath().getParentPath().getLeaf();
                boolean part = in instanceof ParameterizedTypeTree p && p.getTypeArguments().contains(t)
                        || in instanceof WildcardTree
                        || in instanceof ArrayTypeTree
                        || in instanceof TypeParameterTree;
                Element type = element(new TreePath(getCurrentPath(), t.getUnderlyingType()));
                if (part && (type == null || type.getKind() != ElementKind.TYPE_PARAMETER)) {
                    String marked = NullAnnotations.marked(around(getCurrentPath()));
                    if (marked != null) {
                        for (AnnotationTree a : t.getAnnotations())
                            if (says(a) instanceof TypeElement x && NullAnnotations.saysNonNull(x))
                                redundant(a, x, "@" + marked + " code");
                    }
                }
                return super.visitAnnotatedType(t, v);
            }

            private Element around(TreePath path) {
                for (TreePath p = path.getParentPath(); p != null; p = p.getParentPath()) {
                    Element e = switch (p.getLeaf()) {
                        case MethodTree ignored -> element(p);
                        case ClassTree ignored -> element(p);
                        case VariableTree ignored -> element(p);
                        default -> null;
                    };
                    if (e != null) return e;
                }
                return null;
            }

            private TypeElement says(AnnotationTree a) {
                TreePath at = new TreePath(new TreePath(new TreePath(ti.tree()), a), a.getAnnotationType());
                return a.getArguments().isEmpty() && element(at) instanceof TypeElement x ? x : null;
            }

            private void redundant(AnnotationTree a, TypeElement type, String where) {
                report(
                        a,
                        "@" + type.getSimpleName()
                                + " is redundant: everything that is not @Nullable is non-null in " + where
                );
            }

            private void declared(Element e, TypeMirror type, List<? extends AnnotationTree> modifiers, Tree tree) {
                NullAnnotations.Declared d = NullAnnotations.ofDefault(e);
                if (d.value() != Null.NON_NULL) return;
                String where = d.why().substring(d.why().indexOf('@', 1 + d.why().indexOf('@')));
                TypeMirror inner = type;
                while (inner instanceof ArrayType x) inner = x.getComponentType();
                for (AnnotationTree a : modifiers) {
                    TypeElement x = says(a);
                    if (x == null || !NullAnnotations.saysNonNull(x)) continue;
                    boolean elements = type.getKind() == TypeKind.ARRAY && NullAnnotations.typeUse(x);
                    if (!elements || inner.getKind() != TypeKind.TYPEVAR && NullAnnotations.marked(e) != null)
                        redundant(a, x, where);
                }
                if (!(tree instanceof AnnotatedTypeTree t)) return;
                for (AnnotationTree a : t.getAnnotations())
                    if (says(a) instanceof TypeElement x && NullAnnotations.saysNonNull(x)) redundant(a, x, where);
            }

            private void candidate(Element e, VariableTree t) {
                NullAnnotations.Declared d = NullAnnotations.of(e);
                if (!d.explicit() || d.value() != Null.MAYBE) return;
                List<AnnotationTree> all = new ArrayList<>(t.getModifiers().getAnnotations());
                if (t.getType() instanceof AnnotatedTypeTree x) all.addAll(x.getAnnotations());
                for (AnnotationTree a : all)
                    if (says(a) instanceof TypeElement x && NullAnnotations.saysNullable(x)) nullable.put(e, a);
            }
        }.scan(new TreePath(ti.tree()), null);
    }

    /**
     * Reports the nullable final fields for which every value is certain not to be null: that of the initializer, or of each
     * assignment in the constructors and initializer blocks.
     */
    private void fields() {
        nullable.keySet().removeIf(e -> !assignments.containsKey(e));
        if (nullable.isEmpty()) return;
        Set<Tree> proven = new HashSet<>();
        for (Analysis a : Bodies.of(ti, Analysis.Mode.INFER)) {
            for (Analysis.Event e : a.events()) {
                if (e.kind() == Analysis.Kind.ASSIGNMENT
                        && nullable.containsKey(e.target())
                        && e.values().stream().allMatch(v -> v.n() == Null.NON_NULL
                                || v.n() == Null.UNKNOWN && isNonNullParameter(e.operand(), v)))
                    proven.add(e.tree());
            }
        }
        nullable.forEach((e, a) -> {
            if (proven.containsAll(assignments.get(e)))
                report(a, "'" + e.getSimpleName() + "' is never null: it is final and only gets values that are not");
        });
    }

    /**
     * True if {@code e} is a parameter that was not assigned since the start and may not be null by its annotations.
     */
    private boolean isNonNullParameter(ExpressionTree e, Analysis.Val v) {
        ExpressionTree x = e;
        while (x instanceof ParenthesizedTree p) x = p.getExpression();
        return v.origin() != null
                && v.origin().startsWith("param")
                && x instanceof IdentifierTree
                && element(new TreePath(new TreePath(ti.tree()), x)) instanceof Element p
                && p.getKind() == ElementKind.PARAMETER
                && NullAnnotations.of(p).value() == Null.NON_NULL;
    }
}
