package dev.jpm.format.inspections;

import com.sun.source.tree.ArrayAccessTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.BindingPatternTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompoundAssignmentTree;
import com.sun.source.tree.ConditionalExpressionTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.IfTree;
import com.sun.source.tree.InstanceOfTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.TypeCastTree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreeScanner;
import dev.jpm.format.api.Context;
import dev.jpm.format.nullness.Contracts;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What a method's body changes besides its own variables.
 */
public final class Effects {
    /**
     * A change of {@code at}, a part of {@code owner}: {@code this}, {@code static} or {@code param1}. If {@code call} is not
     * null, {@code at} is the method of a call, and {@code call} says what that does; {@code owner} is {@code io} if it prints.
     */
    record Change(ExpressionTree at, String owner, String call) {
        /**
         * What the method does here, to go after "it".
         */
        String what(Scan s) {
            return call == null
                    ? "changes '" + s.text(at) + "'"
                    : "calls '" + s.text(at) + "()', which " + call;
        }
    }

    /**
     * How deep calls are followed.
     */
    private static final int MAX_DEPTH = 5;

    private static final Set<String> CHANGING = Set.of(
            "add",
            "addAll",
            "addFirst",
            "addLast",
            "clear",
            "merge",
            "offer",
            "poll",
            "pop",
            "push",
            "put",
            "putAll",
            "putIfAbsent",
            "remove",
            "removeAll",
            "removeFirst",
            "removeIf",
            "removeLast",
            "replaceAll",
            "retainAll",
            "set",
            "sort"
    );
    private static final Set<String> PRINTING = Set.of("print", "println", "printf", "append", "write", "format");

    private Effects() {
    }

    /**
     * The assignments in {@code m} to fields and array elements of something that was there before the call. Those of objects
     * the method may have made itself are left out, as are private fields that a condition of the method reads: caches.
     */
    static List<Change> of(Scan s, MethodTree m, ExecutableElement e) {
        return of(s, m, e, null);
    }

    /**
     * What {@link #of} finds, and what {@code m} changes by the methods it calls: those of collections, those of the same file
     * that cannot be overridden, and those that print to {@code System.out} or {@code System.err}. Private maps are left out:
     * they may be caches.
     */
    static List<Change> withCalls(Scan s, MethodTree m, ExecutableElement e) {
        return of(s, m, e, Set.of(e));
    }

    /**
     * True if {@code m} certainly does more than compute its result.
     */
    public static boolean any(Context ctx, MethodTree m, ExecutableElement e) {
        return !withCalls(new Scan(ctx, true), m, e).isEmpty();
    }

    /**
     * @param above the methods that are being followed, or null to follow no calls
     */
    private static List<Change> of(Scan s, MethodTree m, ExecutableElement e, Set<ExecutableElement> above) {
        List<Change> out = new ArrayList<>();
        Set<String> conditions = new HashSet<>(), assigned = new HashSet<>();
        Map<Element, String> aliases = new HashMap<>();
        new TreeScanner<Void, Void>() {
            private void target(ExpressionTree t) {
                ExpressionTree x = Scan.strip(t);
                if (x instanceof IdentifierTree i) {
                    assigned.add(i.getName().toString());
                    aliases.remove(s.element(i));
                }
                String owner = owner(x);
                if (owner != null) out.add(new Change(x, owner, null));
            }

            private String owner(ExpressionTree x) {
                Element f = s.element(x);
                boolean isField = !(x instanceof ArrayAccessTree) && f != null && f.getKind().isField();
                if (!isField && !(x instanceof ArrayAccessTree)) return null;
                return isField && f.getModifiers().contains(Modifier.STATIC) ? "static" : root(x);
            }

            private String root(ExpressionTree t) {
                ExpressionTree x = Scan.strip(t);
                if (x instanceof ArrayAccessTree a) return root(a.getExpression());
                Element el = s.element(x);
                if (el != null && el.getKind().isField() && el.getModifiers().contains(Modifier.STATIC))
                    return "static";
                if (x instanceof MemberSelectTree a) return root(a.getExpression());
                if (x instanceof TypeCastTree c) return root(c.getExpression());
                if (!(x instanceof IdentifierTree i) || el == null) return null;
                if (i.getName().contentEquals("this") || el.getKind().isField()) return "this";
                int k = e.getParameters().indexOf(el);
                return k < 0 ? aliases.get(el) : "param" + (k + 1);
            }

            /**
             * Remembers that {@code variable} is the parameter {@code value}, if it is one, also if that is cast.
             */
            private void alias(Tree variable, ExpressionTree value) {
                ExpressionTree x = Scan.strip(value);
                while (x instanceof TypeCastTree c) x = Scan.strip(c.getExpression());
                Element el = s.element(variable);
                String owner = x instanceof IdentifierTree ? root(x) : null;
                if (el != null && owner != null && owner.startsWith("param")) aliases.put(el, owner);
            }

            @Override
            public Void visitInstanceOf(InstanceOfTree t, Void v) {
                if (t.getPattern() instanceof BindingPatternTree b) alias(b.getVariable(), t.getExpression());
                return super.visitInstanceOf(t, v);
            }

            @Override
            public Void visitVariable(VariableTree t, Void v) {
                if (t.getInitializer() != null) alias(t, t.getInitializer());
                return super.visitVariable(t, v);
            }

            @Override
            public Void visitMethodInvocation(MethodInvocationTree t, Void v) {
                if (above != null && s.element(t) instanceof ExecutableElement called) call(t, called);
                return super.visitMethodInvocation(t, v);
            }

            private void call(MethodInvocationTree t, ExecutableElement called) {
                ExpressionTree on = Scan.receiver(t);
                String name = called.getSimpleName().toString();
                if (on != null && CHANGING.contains(name) && isCollection(on)) {
                    String owner = root(on);
                    if (owner != null && !isPrivateMap(on)) out.add(new Change(on, owner, null));
                    return;
                }
                if (on != null && PRINTING.contains(name) && isConsole(s.element(on))) {
                    out.add(new Change(t.getMethodSelect(), "io", "prints"));
                    return;
                }
                boolean isStatic = called.getModifiers().contains(Modifier.STATIC);
                if (!isStatic && on != null && !(on instanceof IdentifierTree i && i.getName().contentEquals("this"))
                        || called.getKind() != ElementKind.METHOD
                        || Contracts.overridable(called)
                        || Contracts.contract(called) != null
                        || above.size() >= MAX_DEPTH
                        || above.contains(called))
                    return;
                TreePath path = s.types().trees().getPath(called);
                if (path == null
                        || path.getCompilationUnit() != s.root()
                        || !(path.getLeaf() instanceof MethodTree body)
                        || body.getBody() == null)
                    return;
                Set<ExecutableElement> next = new HashSet<>(above);
                next.add(called);
                for (Change c : of(s, body, called, next)) {
                    if (c.owner().startsWith("param")) continue;
                    String does = c.call() == null ? "changes '" + s.text(c.at()) + "'" : c.call();
                    out.add(new Change(t.getMethodSelect(), c.owner(), does));
                    return;
                }
            }

            private boolean isCollection(ExpressionTree on) {
                return s.isA(on, "java.util.Collection") || s.isA(on, "java.util.Map");
            }

            private boolean isPrivateMap(ExpressionTree on) {
                Element f = s.element(Scan.strip(on));
                return f != null && f.getModifiers().contains(Modifier.PRIVATE) && s.isA(on, "java.util.Map");
            }

            private static boolean isConsole(Element f) {
                return f != null
                        && f.getKind().isField()
                        && Set.of("out", "err").contains(f.getSimpleName().toString())
                        && f.getEnclosingElement().toString().equals("java.lang.System");
            }

            private void condition(Tree t) {
                new TreeScanner<Void, Void>() {
                    @Override
                    public Void visitIdentifier(IdentifierTree i, Void v) {
                        conditions.add(i.getName().toString());
                        return null;
                    }

                    @Override
                    public Void visitMemberSelect(MemberSelectTree x, Void v) {
                        conditions.add(x.getIdentifier().toString());
                        return super.visitMemberSelect(x, v);
                    }
                }.scan(t, null);
            }

            @Override
            public Void visitIf(IfTree i, Void v) {
                condition(i.getCondition());
                return super.visitIf(i, v);
            }

            @Override
            public Void visitConditionalExpression(ConditionalExpressionTree c, Void v) {
                condition(c.getCondition());
                return super.visitConditionalExpression(c, v);
            }

            @Override
            public Void visitAssignment(AssignmentTree a, Void v) {
                target(a.getVariable());
                return super.visitAssignment(a, v);
            }

            @Override
            public Void visitCompoundAssignment(CompoundAssignmentTree a, Void v) {
                target(a.getVariable());
                return super.visitCompoundAssignment(a, v);
            }

            @Override
            public Void visitUnary(UnaryTree u, Void v) {
                switch (u.getKind()) {
                    case PREFIX_INCREMENT, PREFIX_DECREMENT, POSTFIX_INCREMENT, POSTFIX_DECREMENT -> target(
                            u.getExpression()
                    );
                    default -> {
                    }
                }
                return super.visitUnary(u, v);
            }

            @Override
            public Void visitLambdaExpression(LambdaExpressionTree l, Void v) {
                return null;
            }

            @Override
            public Void visitClass(ClassTree c, Void v) {
                return null;
            }
        }.scan(m.getBody(), null);
        out.removeIf(c -> {
            Element f = s.element(c.at());
            if (c.owner().startsWith("param")
                    && assigned.contains(e.getParameters()
                            .get(Integer.parseInt(c.owner().substring(5)) - 1)
                            .getSimpleName()
                            .toString()))
                return true;
            return f != null
                    && f.getKind().isField()
                    && f.getModifiers().contains(Modifier.PRIVATE)
                    && conditions.contains(f.getSimpleName().toString());
        });
        return out;
    }
}
