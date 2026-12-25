package dev.jpm.format.inspections;

import com.sun.source.tree.CatchTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ThrowTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.TryTree;
import com.sun.source.tree.UnionTypeTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreeScanner;

import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import java.util.ArrayList;
import java.util.List;

/**
 * An exception that code may throw, as far as the declarations of what it calls say.
 *
 * @param exact true if it is of no subclass of {@code type}
 */
record Thrown(TypeMirror type, boolean exact) {
    /**
     * True if this may be a {@code caught}.
     */
    boolean reaches(Scan s, TypeMirror caught) {
        return s.typeUtils().isSubtype(type, caught) || !exact && s.typeUtils().isSubtype(caught, type);
    }

    /**
     * What the resources and the block of {@code t} may throw, or null if that is not known.
     */
    static List<Thrown> inTry(Scan s, TryTree t) {
        Collector c = new Collector(s);
        c.guarded(t);
        return c.unknown ? null : c.out;
    }

    /**
     * What leaves {@code code}, or null if that is not known: what a {@code catch} in it takes is left out.
     */
    static List<Thrown> leaving(Scan s, List<? extends Tree> code) {
        Collector c = new Collector(s);
        c.scan(code, null);
        return c.unknown ? null : c.out;
    }

    private static final class Collector extends TreeScanner<Void, Void> {
        private final Scan s;
        private List<Thrown> out = new ArrayList<>();
        private boolean unknown;

        Collector(Scan s) {
            this.s = s;
        }

        private void add(TypeMirror type, boolean exact) {
            if (type == null || type.getKind() != TypeKind.DECLARED) unknown = true;
            else out.add(new Thrown(type, exact));
        }

        void guarded(TryTree t) {
            t.getResources().forEach(this::close);
            scan(t.getResources(), null);
            scan(t.getBlock(), null);
        }

        @Override
        public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
            if (s.type(m.getMethodSelect()) instanceof ExecutableType e) e.getThrownTypes().forEach(x -> add(x, false));
            else unknown = true;
            return super.visitMethodInvocation(m, v);
        }

        @Override
        public Void visitNewClass(NewClassTree n, Void v) {
            if (n.getClassBody() == null && s.element(n) instanceof ExecutableElement e)
                e.getThrownTypes().forEach(x -> add(x, false));
            else unknown = true;
            return super.visitNewClass(n, v);
        }

        @Override
        public Void visitThrow(ThrowTree x, Void v) {
            ExpressionTree e = Scan.strip(x.getExpression());
            add(s.type(e), e instanceof NewClassTree n && n.getClassBody() == null);
            return super.visitThrow(x, v);
        }

        @Override
        public Void visitTry(TryTree x, Void v) {
            List<Thrown> before = out;
            out = new ArrayList<>();
            guarded(x);
            for (CatchTree c : x.getCatches()) {
                Tree type = c.getParameter().getType();
                for (Tree one : type instanceof UnionTypeTree u ? u.getTypeAlternatives() : List.of(type)) {
                    TypeMirror caught = s.type(one);
                    if (caught == null) unknown = true;
                    else out.removeIf(l -> s.typeUtils().isSubtype(l.type(), caught));
                }
            }
            before.addAll(out);
            out = before;
            x.getCatches().forEach(c -> scan(c.getBlock(), null));
            return scan(x.getFinallyBlock(), null);
        }

        private void close(Tree resource) {
            TypeMirror type = resource instanceof VariableTree r ? s.type(r) : s.type(resource);
            if (type instanceof DeclaredType d && d.asElement() instanceof TypeElement of) {
                for (ExecutableElement m : ElementFilter.methodsIn(s.elementUtils().getAllMembers(of)))
                    if (m.getSimpleName().contentEquals("close") && m.getParameters().isEmpty())
                        m.getThrownTypes().forEach(y -> add(y, false));
            } else {
                unknown = true;
            }
        }

        @Override
        public Void visitLambdaExpression(LambdaExpressionTree l, Void v) {
            return null;
        }

        @Override
        public Void visitClass(ClassTree c, Void v) {
            return null;
        }

        @Override
        public Void scan(Tree x, Void v) {
            return unknown ? null : super.scan(x, v);
        }
    }
}
