package dev.jpm.format.nullness;

import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.BlockTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.TryTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import dev.jpm.format.api.TypeInfo;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The {@link Analysis} of every method, initializer and initialized field of a file.
 */
public final class Bodies {
    /**
     * The last file a thread analyzed, for the rules that ask for the same one after another.
     */
    private record Last(CompilationUnitTree tree, Map<Analysis.Mode, List<Analysis>> analyses) {
    }

    private static final ThreadLocal<WeakReference<Last>> LAST = new ThreadLocal<>();

    private Bodies() {
    }

    public static List<Analysis> of(TypeInfo ti, Analysis.Mode mode) {
        WeakReference<Last> ref = LAST.get();
        Last last = ref == null ? null : ref.get();
        if (last == null || last.tree() != ti.tree()) {
            last = new Last(ti.tree(), new EnumMap<>(Analysis.Mode.class));
            LAST.set(new WeakReference<>(last));
        }
        return last.analyses().computeIfAbsent(mode, m -> analyze(ti, m));
    }

    private static List<Analysis> analyze(TypeInfo ti, Analysis.Mode mode) {
        List<Analysis> out = new ArrayList<>();
        new TreePathScanner<Void, Void>() {
            @Override
            public Void visitMethod(MethodTree m, Void v) {
                if (m.getBody() != null) run();
                return super.visitMethod(m, v);
            }

            @Override
            public Void visitBlock(BlockTree b, Void v) {
                if (member()) run();
                return super.visitBlock(b, v);
            }

            @Override
            public Void visitVariable(VariableTree x, Void v) {
                if (member() && x.getInitializer() != null) run();
                return super.visitVariable(x, v);
            }

            private boolean member() {
                return getCurrentPath().getParentPath().getLeaf() instanceof ClassTree;
            }

            private void run() {
                Analysis a = new Analysis(ti, getCurrentPath(), mode);
                if (a.run()) out.add(a);
            }
        }.scan(new TreePath(ti.tree()), null);
        return out;
    }

    /**
     * True if the code at {@code tree} is there to see it throw: in a lambda for a method such as {@code assertThrows}, in
     * a {@code try} that catches something, or in a test whose annotation names the exception, as in JUnit 4 and TestNG.
     */
    public static boolean expectedToThrow(CompilationUnitTree unit, Tree tree) {
        Tree child = null;
        for (TreePath p = TreePath.getPath(unit, tree); p != null; p = p.getParentPath()) {
            Tree t = p.getLeaf();
            if (t instanceof MethodTree m) {
                return m.getModifiers().getAnnotations().stream()
                        .flatMap(a -> a.getArguments().stream())
                        .anyMatch(a -> a instanceof AssignmentTree x
                                && x.getVariable().toString().matches("expected(Exceptions)?"));
            }
            if (t instanceof ClassTree) return false;
            if (t instanceof TryTree y && !y.getCatches().isEmpty() && child == y.getBlock()) return true;
            if (t instanceof MethodInvocationTree m && child instanceof LambdaExpressionTree) {
                String name = m.getMethodSelect() instanceof MemberSelectTree s
                        ? s.getIdentifier().toString()
                        : m.getMethodSelect().toString();
                String n = name.toLowerCase(Locale.ROOT);
                if (n.contains("throw") || n.contains("exception") || n.contains("catch")) return true;
            }
            child = t;
        }
        return false;
    }
}
