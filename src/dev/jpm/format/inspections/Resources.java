package dev.jpm.format.inspections;

import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.TryTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import dev.jpm.format.api.Severity;

import javax.lang.model.element.Element;
import javax.lang.model.element.Modifier;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Inspections of memory and other resources: used after they were closed, or never given back.
 */
final class Resources {
    private static final String STREAM = "java.util.stream.BaseStream";
    private static final String SEGMENT = "java.lang.foreign.MemorySegment";
    private static final String ARENA = "java.lang.foreign.Arena";

    private Resources() {
    }

    static List<Inspection> all() {
        return List.of(
                new ClosedResourceReturned(),
                new GlobalArenaAllocationInLoop(),
                new ThreadLocalSetWithoutRemove()
        );
    }

    static final class ClosedResourceReturned extends Inspection {
        /**
         * Closeables that cannot be used once they are closed.
         */
        private static final List<String> DEAD = List.of(
                STREAM,
                ARENA,
                "java.io.FileInputStream",
                "java.io.FileOutputStream",
                "java.io.FilterInputStream",
                "java.io.FilterOutputStream",
                "java.io.RandomAccessFile",
                "java.io.BufferedReader",
                "java.io.InputStreamReader",
                "java.io.BufferedWriter",
                "java.io.OutputStreamWriter",
                "java.nio.channels.Channel",
                "java.util.zip.ZipFile"
        );

        ClosedResourceReturned() {
            super(
                    "ClosedResourceReturned",
                    "correctness",
                    Types.REQUIRED,
                    "What a `try` returns, or keeps in a field, although it closes it: the resource itself, a stream "
                            + "made from it, `try (var lines = Files.lines(p)) { return lines.filter(f); }`, or a "
                            + "`MemorySegment` of its `Arena`. Whoever uses it gets an exception."
            );
        }

        @Override
        public boolean own() {
            return true;
        }

        @Override
        protected void run(Scan s) {
            new Visitor(s) {
                @Override
                public Void visitTry(TryTree t, Void v) {
                    if (!t.getResources().isEmpty()) check(t);
                    return super.visitTry(t, v);
                }

                private void check(TryTree t) {
                    Set<Element> resources = new HashSet<>();
                    for (Tree r : t.getResources()) {
                        Element e = s.element(r);
                        if (e != null && DEAD.stream().anyMatch(d -> s.isA(e.asType(), d))) resources.add(e);
                    }
                    if (resources.isEmpty()) return;
                    new TreePathScanner<Void, Void>() {
                        @Override
                        public Void visitReturn(ReturnTree r, Void v) {
                            if (r.getExpression() != null) escape(r.getExpression(), "returned");
                            return super.visitReturn(r, v);
                        }

                        @Override
                        public Void visitAssignment(AssignmentTree a, Void v) {
                            if (Where.isField(s.element(Scan.strip(a.getVariable()))))
                                escape(a.getExpression(), "kept in a field");
                            return super.visitAssignment(a, v);
                        }

                        @Override
                        public Void visitLambdaExpression(LambdaExpressionTree l, Void v) {
                            return null;
                        }

                        @Override
                        public Void visitClass(ClassTree c, Void v) {
                            return null;
                        }

                        private void escape(ExpressionTree e, String how) {
                            Element from = source(getCurrentPath(), e, resources, 0);
                            if (from == null) return;
                            s.report(
                                    Scan.strip(e),
                                    "This is " + how + ", but the 'try' closes '" + from.getSimpleName()
                                            + "', so it can no longer be used"
                            );
                        }
                    }.scan(new TreePath(getCurrentPath(), t.getBlock()), null);
                }

                /**
                 * The one of {@code resources} that {@code e} is, or cannot be used without, or null.
                 */
                private Element source(TreePath path, ExpressionTree e, Set<Element> resources, int depth) {
                    ExpressionTree x = Scan.strip(e);
                    if (x instanceof IdentifierTree) {
                        Element named = s.element(x);
                        if (resources.contains(named)) return named;
                        if (depth > 3 || !Contents.isLocal(named) || !depends(x)) return null;
                        ExpressionTree from = Where.origin(s, path, x);
                        return from == null ? null : source(path, from, resources, depth + 1);
                    }
                    if (!(x instanceof MethodInvocationTree m) || Scan.receiver(m) == null || !depends(m)) return null;
                    ExpressionTree on = Scan.strip(Scan.receiver(m));
                    if (s.isA(m, SEGMENT) && !s.isA(on, ARENA) && !s.isA(on, SEGMENT)) return null;
                    if (s.isA(m, STREAM) && !s.isA(on, STREAM) && !s.isA(on, "java.io.BufferedReader")) return null;
                    return source(path, on, resources, depth);
                }

                private boolean depends(ExpressionTree e) {
                    return s.isA(e, STREAM) || s.isA(e, SEGMENT);
                }
            }.run();
        }
    }

    static final class GlobalArenaAllocationInLoop extends Inspection {
        GlobalArenaAllocationInLoop() {
            super(
                    "GlobalArenaAllocationInLoop",
                    "suspicious",
                    Types.REQUIRED,
                    "`Arena.global().allocate(...)` in a loop: the global arena never frees its memory, so each round "
                            + "leaks. Use `try (Arena arena = Arena.ofConfined())`."
            );
        }

        @Override
        public boolean own() {
            return true;
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("Arena.global")) return;
            new Visitor(s) {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree m, Void v) {
                    if (Scan.name(m).startsWith("allocate")
                            && Scan.receiver(m) != null
                            && global(Scan.strip(Scan.receiver(m)))
                            && Where.repeats(s, getCurrentPath()) != null)
                        s.report(m, "Memory of the global arena is never freed, and this allocates some in a loop");
                    return super.visitMethodInvocation(m, v);
                }

                private boolean global(ExpressionTree on) {
                    ExpressionTree x = on instanceof MethodInvocationTree ? on : Where.origin(s, getCurrentPath(), on);
                    return Scan.callsStatic(x, "Arena", "global") && s.isA(x, ARENA);
                }
            }.run();
        }
    }

    static final class ThreadLocalSetWithoutRemove extends Inspection {
        ThreadLocalSetWithoutRemove() {
            super(
                    "ThreadLocalSetWithoutRemove",
                    "suspicious",
                    Types.REQUIRED,
                    "`set()` of a private `ThreadLocal` that nothing calls `remove()` on: the threads of a pool keep "
                            + "the value, and with it its class loader, for as long as they live."
            );
        }

        @Override
        public boolean own() {
            return true;
        }

        @Override
        public Severity severity() {
            return Severity.OFF;
        }

        @Override
        protected void run(Scan s) {
            if (!s.mentions("ThreadLocal")) return;
            Map<Element, Tree> set = new LinkedHashMap<>();
            Set<Element> other = new HashSet<>();
            new Visitor(s) {
                @Override
                public Void visitIdentifier(IdentifierTree i, Void v) {
                    Element e = s.element(getCurrentPath());
                    if (!Where.isField(e)
                            || !e.getModifiers().contains(Modifier.PRIVATE)
                            || !s.isA(e.asType(), "java.lang.ThreadLocal"))
                        return null;
                    String call = parent() instanceof MemberSelectTree m
                            && getCurrentPath()
                                    .getParentPath()
                                    .getParentPath()
                                    .getLeaf() instanceof MethodInvocationTree
                            ? m.getIdentifier().toString()
                            : "";
                    if (call.equals("set"))
                        set.putIfAbsent(e, getCurrentPath().getParentPath().getParentPath().getLeaf());
                    else if (!call.equals("get")) other.add(e);
                    return null;
                }

                @Override
                public Void visitMemberSelect(MemberSelectTree m, Void v) {
                    Element e = m.getExpression() instanceof IdentifierTree ? s.element(getCurrentPath()) : null;
                    if (Where.isField(e)) other.add(e);
                    return super.visitMemberSelect(m, v);
                }
            }.run();
            set.forEach((field, call) -> {
                if (!other.contains(field))
                    s.report(call, "'" + field.getSimpleName() + "' is set, but nothing ever calls 'remove()' on it");
            });
        }
    }
}
