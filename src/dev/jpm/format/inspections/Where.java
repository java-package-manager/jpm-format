package dev.jpm.format.inspections;

import com.sun.source.tree.BlockTree;
import com.sun.source.tree.BreakTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.EnhancedForLoopTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.ForLoopTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.SynchronizedTree;
import com.sun.source.tree.ThrowTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreePath;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.Modifier;
import java.util.Locale;
import java.util.Set;

/**
 * Questions about where code runs that the inspections of threads, memory and speed ask: under a lock, again and again, or
 * on what object.
 */
final class Where {
    private static final Set<String> LOCKING = Set.of("lock", "tryLock", "lockInterruptibly", "holdsLock");
    /**
     * Methods that call a lambda once for each element.
     */
    private static final Set<String> PER_ELEMENT = Set.of(
            "allMatch",
            "anyMatch",
            "dropWhile",
            "filter",
            "flatMap",
            "forEach",
            "forEachOrdered",
            "map",
            "mapToDouble",
            "mapToInt",
            "mapToLong",
            "mapToObj",
            "noneMatch",
            "peek",
            "removeIf",
            "replaceAll",
            "takeWhile"
    );

    private Where() {
    }

    /**
     * True if the code at {@code path} may hold a lock: something around it is {@code synchronized}, its method locks one, or
     * it is given to a method whose name says that it does.
     */
    static boolean locked(TreePath path) {
        for (TreePath p = path; p != null; p = p.getParentPath()) {
            Tree t = p.getLeaf();
            if (t instanceof SynchronizedTree) return true;
            if (t instanceof MethodTree m
                    && (m.getModifiers().getFlags().contains(Modifier.SYNCHRONIZED) || locks(m)))
                return true;
            if (t instanceof LambdaExpressionTree
                    && p.getParentPath().getLeaf() instanceof MethodInvocationTree call
                    && Scan.name(call).toLowerCase(Locale.ROOT).contains("lock"))
                return true;
        }
        return false;
    }

    private static boolean locks(MethodTree m) {
        return m.getBody() != null
                && Flow.contains(
                        m.getBody(),
                        t -> t instanceof MethodInvocationTree c && LOCKING.contains(Scan.name(c))
                );
    }

    /**
     * True if a {@code synchronized} block or method around the code at {@code path} is certain to hold its lock.
     */
    static boolean isSynchronized(TreePath path) {
        for (TreePath p = path; p != null; p = p.getParentPath()) {
            Tree t = p.getLeaf();
            if (t instanceof ClassTree || t instanceof LambdaExpressionTree) return false;
            if (t instanceof BlockTree && p.getParentPath().getLeaf() instanceof SynchronizedTree) return true;
            if (t instanceof MethodTree m) return m.getModifiers().getFlags().contains(Modifier.SYNCHRONIZED);
        }
        return false;
    }

    /**
     * True if the code at {@code path} is in a loop of its method, whatever part of it.
     */
    static boolean inLoop(TreePath path) {
        for (TreePath p = path; p != null; p = p.getParentPath()) {
            Tree t = p.getLeaf();
            if (Flow.loop(t)) return true;
            if (t instanceof MethodTree || t instanceof ClassTree || t instanceof LambdaExpressionTree) return false;
        }
        return false;
    }

    /**
     * The innermost loop, or lambda that a stream or collection calls for each element, that runs the code at {@code path}
     * again and again; null if there is none. What a loop evaluates only once, and what leaves it, does not count.
     */
    static Tree repeats(Scan s, TreePath path) {
        boolean leaves = false, breaks = false;
        Tree from = null;
        for (TreePath p = path; p != null; p = p.getParentPath()) {
            Tree t = p.getLeaf();
            if (t instanceof LambdaExpressionTree) return perElement(s, p.getParentPath().getLeaf()) ? t : null;
            if (t instanceof MethodTree || t instanceof ClassTree) return null;
            Tree last = t instanceof BlockTree b && !b.getStatements().isEmpty() ? b.getStatements().getLast() : t;
            leaves |= last instanceof ReturnTree || last instanceof ThrowTree;
            breaks |= last instanceof BreakTree;
            if (Flow.loop(t)) {
                if (!leaves && !breaks && !isOnce(t, from)) return t;
                breaks = false;
            }
            from = t;
        }
        return null;
    }

    /**
     * True if {@code loop} evaluates its part {@code part} only once.
     */
    private static boolean isOnce(Tree loop, Tree part) {
        return switch (loop) {
            case ForLoopTree f -> f.getInitializer().contains(part);
            case EnhancedForLoopTree f -> f.getStatement() != part;
            default -> false;
        };
    }

    private static boolean perElement(Scan s, Tree call) {
        if (!(call instanceof MethodInvocationTree m) || !PER_ELEMENT.contains(Scan.name(m))) return false;
        ExpressionTree on = Scan.receiver(m);
        return on != null
                && (s.isA(on, "java.util.stream.BaseStream")
                        || s.isA(on, "java.lang.Iterable")
                        || s.isA(on, "java.util.Map"));
    }

    /**
     * The method around {@code path}, or null in a field, an initializer or a lambda.
     */
    static MethodTree method(TreePath path) {
        for (TreePath p = path; p != null; p = p.getParentPath()) {
            if (p.getLeaf() instanceof MethodTree m) return m;
            if (p.getLeaf() instanceof ClassTree || p.getLeaf() instanceof LambdaExpressionTree) return null;
        }
        return null;
    }

    static boolean isField(Element e) {
        return e != null && e.getKind() == ElementKind.FIELD;
    }

    /**
     * The declaration of the variable that {@code e}, seen from {@code path}, names, or null.
     */
    static VariableTree declaration(Scan s, TreePath path, ExpressionTree e) {
        Element x = s.element(Scan.strip(e));
        if (x == null) return null;
        if (isField(x)) return s.types().trees().getTree(x) instanceof VariableTree v ? v : null;
        if (!Contents.isLocal(x)) return null;
        VariableTree v = Expressions.local(path, x.getSimpleName().toString());
        return v != null && x.equals(s.element(v)) ? v : null;
    }

    /**
     * What the variable that {@code e} names was declared with, or null; {@code e} itself if it is no name.
     */
    static ExpressionTree origin(Scan s, TreePath path, ExpressionTree e) {
        VariableTree v = declaration(s, path, e);
        return v == null ? null : Scan.strip(v.getInitializer());
    }

    /**
     * True if {@code e} is a {@code type}: by its own type, or by that of what the variable it names was declared with.
     */
    static boolean holds(Scan s, TreePath path, ExpressionTree e, String type) {
        if (s.isA(e, type)) return true;
        ExpressionTree from = origin(s, path, e);
        return from != null && s.isA(from, type);
    }
}
