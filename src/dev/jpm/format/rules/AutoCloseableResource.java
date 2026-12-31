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
import java.util.Map;
import java.util.Set;

/**
 * An {@code AutoCloseable} created with {@code new} into a local variable and never closed: every use of the variable
 * is a call on it, none is {@code close()}, and no call returns something that could hold it (an
 * {@code AutoCloseable}), so the object is neither closed, returned, stored nor passed on. That is certain, unlike
 * resources handed to another object or method. Classes whose {@code close()} does nothing (in-memory streams,
 * readers and writers, streams of {@code java.util.stream}) are left alone, and so are wrappers of a closeable that is
 * not created with them ({@code new BufferedReader(new InputStreamReader(System.in))}). A try-with-resources closes
 * it. The same goes for what the JDK's own methods open ({@code Files.lines}, {@code Files.walk}, {@code Arena.ofConfined},
 * the pools of {@code Executors}, which {@code shutdown} ends too), also if a call on it follows at once and nothing keeps
 * it: {@code Files.list(folder).toList()}.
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

    /**
     * Methods of the JDK that open something, by class.
     */
    private static final Map<String, Set<String>> OPENERS = Map.of(
            "java.nio.file.Files",
            Set.of(
                    "find",
                    "lines",
                    "list",
                    "newBufferedReader",
                    "newBufferedWriter",
                    "newByteChannel",
                    "newDirectoryStream",
                    "newInputStream",
                    "newOutputStream",
                    "walk"
            ),
            "java.nio.channels.FileChannel", Set.of("open"),
            "java.lang.foreign.Arena", Set.of("ofConfined", "ofShared"),
            "java.util.concurrent.Executors",
            Set.of(
                    "newFixedThreadPool",
                    "newScheduledThreadPool",
                    "newSingleThreadExecutor",
                    "newSingleThreadScheduledExecutor"
            )
    );
    /**
     * Classes that open a file when they are created.
     */
    private static final Set<String> FILES = Set.of(
            "java.io.FileInputStream",
            "java.io.FileOutputStream",
            "java.io.FileReader",
            "java.io.FileWriter",
            "java.io.RandomAccessFile",
            "java.util.jar.JarFile",
            "java.util.zip.ZipFile"
    );
    private static final String STREAM = "java.util.stream.BaseStream";
    /**
     * What ends a pool of threads, besides {@code close}.
     */
    private static final Set<String> ENDS = Set.of("close", "shutdown", "shutdownNow");
    /**
     * Calls on a stream or reader that give a stream of it.
     */
    private static final Set<String> STEPS = Set.of(
            "boxed",
            "distinct",
            "dropWhile",
            "filter",
            "flatMap",
            "limit",
            "lines",
            "map",
            "mapMulti",
            "mapToInt",
            "mapToLong",
            "mapToObj",
            "parallel",
            "peek",
            "skip",
            "sorted",
            "takeWhile"
    );
    /**
     * Calls on a stream that read it to its end and give something else.
     */
    private static final Set<String> READS = Set.of(
            "collect", "findAny", "findFirst", "max", "min", "reduce", "toArray", "toList"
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
                    if (!(st.get(k) instanceof VariableTree var)) continue;
                    ExpressionTree from = Scan.strip(var.getInitializer());
                    if (from instanceof NewClassTree nc && nc.getClassBody() == null
                            || from instanceof MethodInvocationTree m && opens(ti, m))
                        check(var, from, st.subList(k + 1, st.size()));
                }
                return super.visitBlock(b, v);
            }

            @Override
            public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                if (m.getMethodSelect() instanceof MemberSelectTree sel) checkChain(m, Scan.strip(sel.getExpression()));
                return super.visitMethodInvocation(m, v);
            }

            /**
             * Reports what {@code on} opens if {@code m}, a call on it, is the last that sees it.
             */
            private void checkChain(MethodInvocationTree m, ExpressionTree on) {
                ExpressionTree opened = on;
                while (opened instanceof MethodInvocationTree step
                        && !opens(ti, step)
                        && step.getMethodSelect() instanceof MemberSelectTree sel
                        && STEPS.contains(sel.getIdentifier().toString()))
                    opened = Scan.strip(sel.getExpression());
                boolean isFile = opened instanceof NewClassTree nc
                        && nc.getClassBody() == null
                        && FILES.stream().anyMatch(f -> ti.is(ti.typeOf(nc), f));
                if (!isFile && !(opened instanceof MethodInvocationTree open && opens(ti, open))) return;
                TypeMirror result = ti.typeOf(m);
                if (!(ti.elementOf(m) instanceof ExecutableElement e)
                        || ENDS.contains(e.getSimpleName().toString())
                        || result == null
                        || isPool(opened)
                        || result.getKind() != TypeKind.VOID && holds(result))
                    return;
                ctx.report(
                        (int) ti.trees().getSourcePositions().getStartPosition(ti.tree(), opened),
                        (int) ti.trees().getSourcePositions().getEndPosition(ti.tree(), opened),
                        "What '" + name(opened) + "' opens is never closed: use try-with-resources",
                        null
                );
            }

            private boolean isPool(ExpressionTree opened) {
                return ti.typeOf(opened) instanceof TypeMirror t && subtype(ti, t, "java.util.concurrent.Executor");
            }

            /**
             * True if {@code result} may still need what it was read from: an iterator, another resource, memory of an arena.
             */
            private boolean holds(TypeMirror result) {
                return closeable(ti, result)
                        || subtype(ti, result, "java.util.Iterator")
                        || subtype(ti, result, "java.util.Spliterator")
                        || subtype(ti, result, "java.lang.Iterable") && !subtype(ti, result, "java.util.Collection")
                        || subtype(ti, result, "java.util.Enumeration")
                        || subtype(ti, result, "java.util.zip.ZipEntry")
                        || subtype(ti, result, "java.lang.foreign.MemorySegment")
                        || subtype(ti, result, "java.io.FileDescriptor")
                        || result.getKind() == TypeKind.TYPEVAR;
            }

            private void check(VariableTree var, ExpressionTree from, List<? extends StatementTree> rest) {
                TypeMirror t = ti.typeOf(from);
                if (t == null || !closeable(ti, t)) return;
                if (from instanceof NewClassTree nc && (harmless(ti, t) || !owned(ti, nc))) return;
                boolean pool = isPool(from),
                        stream = subtype(ti, t, STREAM),
                        arena = subtype(ti, t, "java.lang.foreign.Arena");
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
                                    || (pool
                                            ? ENDS.contains(sel.getIdentifier().toString())
                                            : sel.getIdentifier().contentEquals("close"))
                                    || !(ti.elementOf(call) instanceof ExecutableElement ee)
                                    || !pool
                                            && !(arena && sel.getIdentifier().toString().startsWith("allocate"))
                                            && !(stream && READS.contains(sel.getIdentifier().toString()))
                                            && ee.getReturnType().getKind() != TypeKind.VOID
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
                        pool
                                ? "The threads of '" + var.getName()
                                        + "' never end: use try-with-resources or 'shutdown()'"
                                : from instanceof NewClassTree nc
                                        ? "'" + Scan.simpleName(nc.getIdentifier())
                                                + "' is never closed: use try-with-resources"
                                        : "What '" + name(from) + "' opens is never closed: use try-with-resources",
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

    /**
     * True if {@code m} calls one of {@link #OPENERS}.
     */
    private static boolean opens(TypeInfo ti, MethodInvocationTree m) {
        String name = Scan.name(m);
        return OPENERS.values().stream().anyMatch(names -> names.contains(name))
                && ti.elementOf(m) instanceof ExecutableElement e
                && e.getEnclosingElement() instanceof TypeElement type
                && OPENERS.getOrDefault(type.getQualifiedName().toString(), Set.of()).contains(name);
    }

    private static boolean subtype(TypeInfo ti, TypeMirror t, String type) {
        if (t.getKind() != TypeKind.DECLARED) return false;
        TypeElement e = ti.elements().getTypeElement(type);
        return e != null && ti.types().isSubtype(ti.types().erasure(t), ti.types().erasure(e.asType()));
    }

    /**
     * {@code Files.lines()} or {@code new FileReader()}, for messages.
     */
    private static String name(ExpressionTree opened) {
        return opened instanceof MethodInvocationTree m
                ? m.getMethodSelect() + "()"
                : "new " + Scan.simpleName(((NewClassTree) opened).getIdentifier()) + "()";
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
