package dev.jpm.format.nullness;

import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.CaseTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.ConditionalExpressionTree;
import com.sun.source.tree.EnhancedForLoopTree;
import com.sun.source.tree.ExpressionStatementTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.SwitchExpressionTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.TypeCastTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.tree.YieldTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import dev.jpm.format.api.TypeInfo;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Whether the collections and maps that methods return can be modified, by the methods of the JDK they come from, by
 * JetBrains' {@code @Unmodifiable} and {@code @UnmodifiableView}, and by the bodies of methods that cannot be overridden.
 */
public final class Mutability {
    /**
     * What is known of a collection. Of two, the lesser one holds for a value that may be either.
     */
    public enum Kind {
        /**
         * It may be modified, or nothing is known.
         */
        UNKNOWN,
        /**
         * It cannot be modified, but it shows the changes of another collection.
         */
        VIEW,
        /**
         * It never changes.
         */
        UNMODIFIABLE,
        /**
         * There is no collection: {@code null}, or a value that is being looked into already.
         */
        NONE;

        private Kind or(Kind o) {
            return compareTo(o) < 0 ? this : o;
        }
    }

    private static final Set<String> COPIES = Set.of("of", "copyOf", "ofEntries");
    private static final Set<String> PARTS = Set.of("subList", "reversed", "keySet", "values", "entrySet");
    private static final Set<String> COLLECTORS = Set.of(
            "toUnmodifiableList",
            "toUnmodifiableSet",
            "toUnmodifiableMap"
    );

    private static final Set<String> READS = Set.of(
            "add",
            "put",
            "remove",
            "size",
            "isEmpty",
            "contains",
            "containsKey",
            "get",
            "getFirst",
            "getLast"
    );

    private final TypeInfo ti;
    private final Set<Element> busy = new HashSet<>();

    public Mutability(TypeInfo ti) {
        this.ti = ti;
    }

    /**
     * True if {@code type} is a {@code Collection} or a {@code Map}.
     */
    public boolean isCollection(TypeMirror type) {
        return type.getKind() == TypeKind.DECLARED && (is(type, "java.util.Collection") || is(type, "java.util.Map"));
    }

    private boolean is(TypeMirror type, String name) {
        var t = ti.elements().getTypeElement(name);
        return t != null && ti.types().isSubtype(ti.types().erasure(type), ti.types().erasure(t.asType()));
    }

    /**
     * What the annotations on {@code e}, or on its type or result, say; null if there are none.
     */
    public static Kind declared(Element e) {
        TypeMirror type = e instanceof ExecutableElement m ? m.getReturnType() : e.asType();
        for (List<? extends AnnotationMirror> all : List.of(e.getAnnotationMirrors(), type.getAnnotationMirrors())) {
            for (AnnotationMirror a : all) {
                switch (NullAnnotations.qualified(a)) {
                    case "org.jetbrains.annotations.Unmodifiable" -> {
                        return Kind.UNMODIFIABLE;
                    }
                    case "org.jetbrains.annotations.UnmodifiableView" -> {
                        return Kind.VIEW;
                    }
                    default -> {
                    }
                }
            }
        }
        return null;
    }

    /**
     * What the method {@code m} returns, by its body: the least that all of its {@code return}s have in common.
     */
    public Kind returned(ExecutableElement m) {
        if (Contracts.overridable(m)) return Kind.UNKNOWN;
        if (!busy.add(m)) return Kind.NONE;
        try {
            TreePath path = ti.attributed(m);
            if (path == null || !(path.getLeaf() instanceof MethodTree t) || t.getBody() == null) return Kind.UNKNOWN;
            Kind[] all = {Kind.NONE};
            new TreePathScanner<Void, Void>() {
                @Override
                public Void visitReturn(ReturnTree r, Void v) {
                    if (r.getExpression() != null)
                        all[0] = all[0].or(of(new TreePath(getCurrentPath(), r.getExpression())));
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
            }.scan(new TreePath(path, t.getBody()), null);
            return all[0];
        } finally {
            busy.remove(m);
        }
    }

    private Kind of(TreePath p) {
        return switch (p.getLeaf()) {
            case ParenthesizedTree t -> of(new TreePath(p, t.getExpression()));
            case TypeCastTree t -> of(new TreePath(p, t.getExpression()));
            case ConditionalExpressionTree t ->
                    of(new TreePath(p, t.getTrueExpression())).or(of(new TreePath(p, t.getFalseExpression())));
            case SwitchExpressionTree t -> results(p, t);
            case MethodInvocationTree t -> call(p, t);
            case IdentifierTree ignored -> variable(p);
            case MemberSelectTree ignored -> variable(p);
            default -> p.getLeaf().getKind() == Tree.Kind.NULL_LITERAL ? Kind.NONE : Kind.UNKNOWN;
        };
    }

    private Kind results(TreePath path, SwitchExpressionTree s) {
        Kind[] all = {Kind.NONE};
        new TreePathScanner<Void, Void>() {
            @Override
            public Void visitCase(CaseTree c, Void v) {
                if (c.getBody() instanceof ExpressionTree e) all[0] = all[0].or(of(new TreePath(getCurrentPath(), e)));
                return super.visitCase(c, v);
            }

            @Override
            public Void visitYield(YieldTree y, Void v) {
                all[0] = all[0].or(of(new TreePath(getCurrentPath(), y.getValue())));
                return null;
            }

            @Override
            public Void visitSwitchExpression(SwitchExpressionTree t, Void v) {
                return t == s ? super.visitSwitchExpression(t, v) : null;
            }

            @Override
            public Void visitLambdaExpression(LambdaExpressionTree l, Void v) {
                return null;
            }

            @Override
            public Void visitClass(ClassTree c, Void v) {
                return null;
            }
        }.scan(path, null);
        return all[0];
    }

    private Kind call(TreePath p, MethodInvocationTree t) {
        if (!(ti.trees().getElement(p) instanceof ExecutableElement e)) return Kind.UNKNOWN;
        Kind declared = declared(e);
        if (declared != null) return declared;
        String name = e.getSimpleName().toString();
        switch (e.getEnclosingElement().toString()) {
            case "java.util.List", "java.util.Set", "java.util.Map" -> {
                if (COPIES.contains(name)) return Kind.UNMODIFIABLE;
            }
            case "java.util.stream.Stream" -> {
                if (name.equals("toList")) return Kind.UNMODIFIABLE;
                if (name.equals("collect") && t.getArguments().size() == 1)
                    return collected(argument(p, t, 0));
            }
            case "java.util.Collections" -> {
                return wrapped(p, t, name);
            }
            default -> {
            }
        }
        if (PARTS.contains(name)
                && isCollection(e.getEnclosingElement().asType())
                && t.getMethodSelect() instanceof MemberSelectTree s) {
            Kind of = of(new TreePath(new TreePath(p, s), s.getExpression()));
            return of == Kind.NONE ? Kind.UNKNOWN : of;
        }
        return returned(e);
    }

    private static TreePath argument(TreePath call, MethodInvocationTree t, int k) {
        return new TreePath(call, t.getArguments().get(k));
    }

    /**
     * What a method of {@code Collections} returns. A wrapper around a new object that nothing else can hold never changes.
     */
    private Kind wrapped(TreePath p, MethodInvocationTree t, String name) {
        if (name.startsWith("empty") || name.startsWith("singleton") || name.equals("nCopies"))
            return Kind.UNMODIFIABLE;
        if (!name.startsWith("unmodifiable")) return Kind.UNKNOWN;
        TreePath of = argument(p, t, 0);
        return of(of) == Kind.UNMODIFIABLE || isCopy(of) || isOwnCopy(of) ? Kind.UNMODIFIABLE : Kind.VIEW;
    }

    /**
     * True if {@code p} makes a new collection of the JDK.
     */
    private boolean isCopy(TreePath p) {
        return p.getLeaf() instanceof NewClassTree n
                && n.getClassBody() == null
                && ti.trees().getElement(p) instanceof ExecutableElement e
                && e.getEnclosingElement().toString().startsWith("java.util.")
                && !e.getEnclosingElement().toString().equals("java.util.WeakHashMap");
    }

    /**
     * True if {@code p} is a local variable that holds a new collection which the method only fills and reads, so that nothing
     * can change it once the method returned.
     */
    private boolean isOwnCopy(TreePath p) {
        Element x = ti.trees().getElement(p);
        if (x == null || x.getKind() != ElementKind.LOCAL_VARIABLE) return false;
        TreePath method = p;
        while (method != null && !(method.getLeaf() instanceof MethodTree)) method = method.getParentPath();
        if (method == null) return false;
        boolean[] own = {false, true};
        new TreePathScanner<Void, Void>() {
            @Override
            public Void visitVariable(VariableTree t, Void v) {
                if (t.getInitializer() != null && x.equals(ti.trees().getElement(getCurrentPath())))
                    own[0] = isCopy(new TreePath(getCurrentPath(), t.getInitializer()));
                return super.visitVariable(t, v);
            }

            @Override
            public Void visitIdentifier(IdentifierTree i, Void v) {
                if (i != p.getLeaf() && x.equals(ti.trees().getElement(getCurrentPath())))
                    own[1] &= stays(getCurrentPath());
                return null;
            }
        }.scan(method, null);
        return own[0] && own[1];
    }

    /**
     * True if the variable {@code p} is only filled or read there, by code that runs at once.
     */
    private static boolean stays(TreePath p) {
        for (TreePath x = p; !(x.getLeaf() instanceof MethodTree); x = x.getParentPath())
            if (x.getLeaf() instanceof LambdaExpressionTree || x.getLeaf() instanceof ClassTree) return false;
        TreePath parent = p.getParentPath();
        if (parent.getLeaf() instanceof EnhancedForLoopTree) return true;
        if (!(parent.getLeaf() instanceof MemberSelectTree s)
                || !(parent.getParentPath().getLeaf() instanceof MethodInvocationTree m)
                || m.getMethodSelect() != s)
            return false;
        return READS.contains(s.getIdentifier().toString())
                || parent.getParentPath().getParentPath().getLeaf() instanceof ExpressionStatementTree;
    }

    private Kind collected(TreePath p) {
        if (!(p.getLeaf() instanceof MethodInvocationTree t)
                || !(ti.trees().getElement(p) instanceof ExecutableElement e)
                || !e.getEnclosingElement().toString().equals("java.util.stream.Collectors"))
            return Kind.UNKNOWN;
        String name = e.getSimpleName().toString();
        if (COLLECTORS.contains(name)) return Kind.UNMODIFIABLE;
        if (!name.equals("collectingAndThen")
                || !(argument(p, t, 1).getLeaf() instanceof MemberReferenceTree)
                || !(ti.trees().getElement(argument(p, t, 1)) instanceof ExecutableElement then))
            return Kind.UNKNOWN;
        String by = then.getSimpleName().toString();
        boolean unmodifiable = switch (then.getEnclosingElement().toString()) {
            case "java.util.List", "java.util.Set", "java.util.Map" -> COPIES.contains(by);
            case "java.util.Collections" -> by.startsWith("unmodifiable") && makesNew(argument(p, t, 0));
            default -> false;
        };
        return unmodifiable ? Kind.UNMODIFIABLE : Kind.UNKNOWN;
    }

    /**
     * True if {@code p} is a collector of the JDK that puts the elements into a new collection of its own.
     */
    private boolean makesNew(TreePath p) {
        return p.getLeaf() instanceof MethodInvocationTree
                && ti.trees().getElement(p) instanceof ExecutableElement e
                && e.getEnclosingElement().toString().equals("java.util.stream.Collectors")
                && e.getSimpleName().toString().matches("to(List|Set)|(toMap|groupingBy|partitioningBy)");
    }

    /**
     * What a variable holds: by its annotation, or by all that is ever assigned to it if it is a local variable, or a field that
     * is private or final.
     */
    private Kind variable(TreePath p) {
        Element x = ti.trees().getElement(p);
        if (x == null) return Kind.UNKNOWN;
        Kind declared = x.getKind().isField()
                || x.getKind() == ElementKind.LOCAL_VARIABLE
                || x.getKind() == ElementKind.PARAMETER
                ? declared(x)
                : null;
        if (declared != null) return declared;
        boolean field = x.getKind() == ElementKind.FIELD
                && (x.getModifiers().contains(Modifier.PRIVATE) || x.getModifiers().contains(Modifier.FINAL));
        if (!field && x.getKind() != ElementKind.LOCAL_VARIABLE) return Kind.UNKNOWN;
        if (!busy.add(x)) return Kind.NONE;
        try {
            Kind all = assigned(x, p);
            return all == Kind.NONE ? Kind.UNKNOWN : all;
        } finally {
            busy.remove(x);
        }
    }

    private Kind assigned(Element x, TreePath use) {
        TreePath in = new TreePath(use.getCompilationUnit());
        if (x.getKind().isField()) {
            TreePath declaration = ti.attributed(x);
            if (declaration == null) return Kind.UNKNOWN;
            if (x.getModifiers().contains(Modifier.FINAL)) in = declaration.getParentPath();
            else if (declaration.getCompilationUnit() != ti.tree()) return Kind.UNKNOWN;
        }
        Kind[] all = {Kind.NONE};
        new TreePathScanner<Void, Void>() {
            @Override
            public Void visitVariable(VariableTree t, Void v) {
                if (t.getInitializer() != null && x.equals(ti.trees().getElement(getCurrentPath())))
                    all[0] = all[0].or(of(new TreePath(getCurrentPath(), t.getInitializer())));
                return super.visitVariable(t, v);
            }

            @Override
            public Void visitAssignment(AssignmentTree t, Void v) {
                if (x.equals(ti.trees().getElement(new TreePath(getCurrentPath(), t.getVariable()))))
                    all[0] = all[0].or(of(new TreePath(getCurrentPath(), t.getExpression())));
                return super.visitAssignment(t, v);
            }

            @Override
            public Void visitEnhancedForLoop(EnhancedForLoopTree t, Void v) {
                if (x.equals(ti.trees().getElement(new TreePath(getCurrentPath(), t.getVariable()))))
                    all[0] = Kind.UNKNOWN;
                return super.visitEnhancedForLoop(t, v);
            }
        }.scan(in, null);
        return all[0];
    }
}
