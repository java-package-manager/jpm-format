package dev.jpm.format.rules;

import com.sun.source.tree.BlockTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.StatementTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import dev.jpm.format.api.Context;
import dev.jpm.format.api.Lint;
import dev.jpm.format.api.TypeInfo;
import dev.jpm.format.inspections.Scan;

import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import java.util.List;
import java.util.Set;

/**
 * An {@code AutoCloseable} created with {@code new} into a local variable and never closed: every use of the variable
 * is a call on it, none is {@code close()}, and no call returns something that could hold it (an
 * {@code AutoCloseable}), so the object is neither closed, returned, stored nor passed on. That is certain, unlike
 * resources handed to another object or method. Classes whose {@code close()} does nothing (in-memory streams,
 * readers and writers, streams of {@code java.util.stream}) are left alone, and so are wrappers of a closeable that is
 * not created with them ({@code new BufferedReader(new InputStreamReader(System.in))}). A try-with-resources closes
 * it.
 */
public final class AutoCloseableResource implements Lint {
    /**
     * Closeables whose {@code close()} has no effect.
     */
    static final Set<String> HARMLESS = Set.of(
            "java.io.ByteArrayInputStream",
            "java.io.ByteArrayOutputStream",
            "java.io.CharArrayReader",
            "java.io.CharArrayWriter",
            "java.io.StringReader",
            "java.io.StringWriter"
    );

    @Override
    public String id() {
        return "AutoCloseableResource";
    }

    @Override
    public String category() {
        return "correctness";
    }

    @Override
    public String docs() {
        return Builtins.docs(id());
    }

    @Override
    public Set<String> aliases() {
        return Set.of("resource");
    }

    @Override
    public boolean typeAware() {
        return true;
    }

    @Override
    public void check(Context ctx) {
        TypeInfo ti = ctx.types().orElse(null);
        if (ti == null) return;
        new TreePathScanner<Void, Void>() {
            @Override
            public Void visitBlock(BlockTree b, Void v) {
                List<? extends StatementTree> st = b.getStatements();
                for (int k = 0; k < st.size(); k++) {
                    if (st.get(k) instanceof VariableTree var
                            && Scan.strip(var.getInitializer()) instanceof NewClassTree nc
                            && nc.getClassBody() == null) {
                        check(var, nc, st.subList(k + 1, st.size()));
                    }
                }
                return super.visitBlock(b, v);
            }

            private void check(VariableTree var, NewClassTree nc, List<? extends StatementTree> rest) {
                TypeMirror t = ti.typeOf(nc);
                if (t == null || !closeable(ti, t) || harmless(ti, t) || !owned(ti, nc)) return;
                Element ve = ti.elementOf(var);
                if (ve == null) return;
                boolean[] escapes = {false};
                for (StatementTree s : rest) {
                    new TreePathScanner<Void, Void>() {
                        @Override
                        public Void visitIdentifier(IdentifierTree id, Void v) {
                            if (!id.getName().equals(var.getName()) || !ve.equals(ti.elementOf(id))) return null;
                            TreePath up = getCurrentPath().getParentPath();
                            if (!(up.getLeaf() instanceof MemberSelectTree sel)
                                    || !(up.getParentPath().getLeaf() instanceof MethodInvocationTree call)
                                    || call.getMethodSelect() != sel
                                    || sel.getIdentifier().contentEquals("close")
                                    || !(ti.elementOf(call) instanceof ExecutableElement ee)
                                    || ee.getReturnType().getKind() != TypeKind.VOID
                                            && !primitiveOrString(ti, ee.getReturnType())) {
                                escapes[0] = true;
                            }
                            return null;
                        }
                    }.scan(new TreePath(new TreePath(ti.tree()), s), null);
                    if (escapes[0]) return;
                }
                long start = ti.trees().getSourcePositions().getStartPosition(ti.tree(), var);
                int at = ctx.source().indexOf(
                        var.getName().toString(),
                        (int) ti.trees().getSourcePositions().getEndPosition(ti.tree(), var.getType())
                );
                if (start < 0 || at < 0) return;
                ctx.report(
                        at,
                        at + var.getName().length(),
                        "'" + Scan.simpleName(nc.getIdentifier()) + "' is never closed: use try-with-resources",
                        null
                );
            }
        }.scan(new TreePath(ti.tree()), null);
    }

    /**
     * True if every closeable that {@code nc} wraps is created right there too: a reader on {@code System.in}, or on a
     * stream from elsewhere, is not this code's to close.
     */
    private static boolean owned(TypeInfo ti, NewClassTree nc) {
        for (ExpressionTree a : nc.getArguments()) {
            TypeMirror t = ti.typeOf(a);
            if (t == null || !closeable(ti, t)) continue;
            if (!(Scan.strip(a) instanceof NewClassTree inner) || !owned(ti, inner)) return false;
        }
        return true;
    }

    private static boolean closeable(TypeInfo ti, TypeMirror t) {
        TypeElement ac = ti.elements().getTypeElement("java.lang.AutoCloseable");
        return ac != null && ti.types().isSubtype(ti.types().erasure(t), ti.types().erasure(ac.asType()));
    }

    private static boolean harmless(TypeInfo ti, TypeMirror t) {
        TypeElement e = (TypeElement) ti.types().asElement(t);
        if (e == null) return true;
        String n = e.getQualifiedName().toString();
        if (HARMLESS.contains(n) || n.startsWith("java.util.stream.")) return true;
        TypeElement base = ti.elements().getTypeElement("java.util.stream.BaseStream");
        return base != null && ti.types().isSubtype(ti.types().erasure(t), ti.types().erasure(base.asType()));
    }

    /**
     * True if a value of {@code t} cannot hold the resource: a primitive, a {@code String} or a boxed primitive.
     */
    private static boolean primitiveOrString(TypeInfo ti, TypeMirror t) {
        if (t.getKind().isPrimitive()) return true;
        return ti.is(t, "java.lang.String")
                || ti.is(t, "java.lang.Integer")
                || ti.is(t, "java.lang.Long")
                || ti.is(t, "java.lang.Boolean");
    }
}
