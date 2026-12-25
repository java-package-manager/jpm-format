package dev.jpm.format.rules;

import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.BlockTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ExpressionStatementTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.StatementTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import dev.jpm.format.FileContext;
import dev.jpm.format.api.Context;
import dev.jpm.format.api.Fix;
import dev.jpm.format.api.Lint;
import dev.jpm.format.inspections.Scan;

import javax.lang.model.element.Modifier;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A final class that only holds data, so a record says the same in fewer lines: a top-level or static class that
 * extends nothing and is not {@code Serializable}, with private final fields set by its one constructor from
 * parameters of the same names and types, in order ({@code this.x = x;} and nothing else), which declares
 * {@code equals} and {@code hashCode} itself (a record's own would compare what the class's identity compared before),
 * and whose other members are accessors ({@code x()} or {@code getX()} returning a field), {@code toString} and static
 * members. Annotations on the class, its fields or its constructor keep it a class, since frameworks may read them. The
 * fix rewrites it, keeping {@code getX()} accessors, {@code equals}, {@code hashCode} and {@code toString}; it is not
 * offered when comments would be lost.
 */
public final class ClassCanBeRecord implements Lint {
    @Override
    public String id() {
        return "ClassCanBeRecord";
    }

    @Override
    public String category() {
        return "style";
    }

    @Override
    public String docs() {
        return Builtins.docs(id());
    }

    @Override
    public void check(Context ctx) {
        if (((FileContext) ctx).isBefore(16)) return;
        new TreePathScanner<Void, Void>() {
            @Override
            public Void visitClass(ClassTree c, Void v) {
                check(ctx, c, getCurrentPath());
                return super.visitClass(c, v);
            }
        }.scan(new TreePath(ctx.tree()), null);
    }

    private static void check(Context ctx, ClassTree c, TreePath path) {
        if (c.getKind() != Tree.Kind.CLASS
                || c.getExtendsClause() != null
                || !c.getModifiers().getAnnotations().isEmpty())
            return;
        Set<Modifier> flags = c.getModifiers().getFlags();
        Tree parent = path.getParentPath().getLeaf();
        boolean topLevel = parent instanceof CompilationUnitTree;
        if (!flags.contains(Modifier.FINAL)
                || !topLevel && !(parent instanceof ClassTree && flags.contains(Modifier.STATIC)))
            return;
        for (Tree i : c.getImplementsClause()) {
            String n = Scan.simpleName(i);
            if (n.equals("Serializable") || n.equals("Externalizable")) return;
        }
        List<VariableTree> fields = new ArrayList<>();
        MethodTree constructor = null;
        List<Tree> removed = new ArrayList<>();
        boolean equals = false, hashCode = false;
        List<MethodTree> methods = new ArrayList<>();
        for (Tree m : c.getMembers()) {
            switch (m) {
                case VariableTree f when f.getModifiers().getFlags().contains(Modifier.STATIC) -> {
                }
                case VariableTree f -> {
                    Set<Modifier> ff = f.getModifiers().getFlags();
                    if (!ff.contains(Modifier.PRIVATE)
                            || !ff.contains(Modifier.FINAL)
                            || f.getInitializer() != null
                            || !f.getModifiers().getAnnotations().isEmpty()) {
                        return;
                    }
                    fields.add(f);
                }
                case MethodTree mt when mt.getName().contentEquals("<init>") -> {
                    if (constructor != null
                            || !mt.getModifiers().getAnnotations().isEmpty()
                            || !mt.getTypeParameters().isEmpty()
                            || !mt.getThrows().isEmpty()) {
                        return;
                    }
                    constructor = mt;
                }
                case MethodTree mt when mt.getModifiers().getFlags().contains(Modifier.STATIC) -> {
                }
                case MethodTree mt -> methods.add(mt);
                case ClassTree nested
                        when nested.getModifiers().getFlags().contains(Modifier.STATIC)
                                || nested.getKind() != Tree.Kind.CLASS -> {
                }
                case BlockTree b when b.isStatic() -> {
                }
                default -> {
                    return;
                }
            }
        }
        if (fields.isEmpty() || constructor == null || !canonical(constructor, fields)) return;
        removed.add(constructor);
        removed.addAll(fields);
        Map<String, VariableTree> byName = new HashMap<>();
        for (VariableTree f : fields) byName.put(f.getName().toString(), f);
        for (MethodTree m : methods) {
            String n = m.getName().toString();
            boolean noArgs = m.getParameters().isEmpty();
            if (n.equals("equals") && m.getParameters().size() == 1) {
                equals = true;
            } else if (n.equals("hashCode") && noArgs) {
                hashCode = true;
            } else if (!n.equals("toString") || !noArgs) {
                String field = returned(m);
                if (field == null || !noArgs || !m.getTypeParameters().isEmpty()) return;
                if (n.equals(field)) {
                    if (!Scan.same(m.getReturnType(), byName.get(field).getType())
                            || !m.getModifiers().getAnnotations().isEmpty()
                                    && !(m.getModifiers().getAnnotations().size() == 1
                                            && Trees2.hasAnnotation(m.getModifiers(), "Override"))) {
                        return;
                    }
                    removed.add(m);
                } else if (!n.equals("get" + capitalize(field)) && !n.equals("is" + capitalize(field))) {
                    return;
                }
            }
        }
        if (!equals || !hashCode) return;
        String name = c.getSimpleName().toString();
        int at = nameAt(ctx, c);
        if (at < 0) return;
        ctx.report(at, at + name.length(), "Class '" + name + "' can be a record", fix(ctx, c, fields, removed));
    }

    /**
     * True if {@code m}'s parameters are the fields' names and types, in order, and its body only assigns each from
     * the parameter of its name.
     */
    private static boolean canonical(MethodTree m, List<VariableTree> fields) {
        List<? extends VariableTree> params = m.getParameters();
        if (params.size() != fields.size() || m.getBody() == null) return false;
        for (int k = 0; k < params.size(); k++) {
            VariableTree p = params.get(k), f = fields.get(k);
            if (!p.getName().equals(f.getName())
                    || !Scan.same(p.getType(), f.getType())
                    || !p.getModifiers().getAnnotations().isEmpty()) {
                return false;
            }
        }
        List<? extends StatementTree> st = m.getBody().getStatements();
        if (st.size() != fields.size()) return false;
        Set<String> assigned = new HashSet<>();
        for (StatementTree s : st) {
            if (!(s instanceof ExpressionStatementTree e)
                    || !(e.getExpression() instanceof AssignmentTree a)
                    || !(a.getVariable() instanceof MemberSelectTree target)
                    || !target.getExpression().toString().equals("this")
                    || !(Scan.strip(a.getExpression()) instanceof IdentifierTree value)
                    || !value.getName().equals(target.getIdentifier())) {
                return false;
            }
            assigned.add(value.getName().toString());
        }
        for (VariableTree f : fields)
            if (!assigned.contains(f.getName().toString())) return false;
        return true;
    }

    /**
     * The field a method only returns, {@code return x;} or {@code return this.x;}, or null.
     */
    private static String returned(MethodTree m) {
        if (m.getBody() == null
                || m.getBody().getStatements().size() != 1
                || !(m.getBody().getStatements().getFirst() instanceof ReturnTree r)
                || r.getExpression() == null) {
            return null;
        }
        return switch (Scan.strip(r.getExpression())) {
            case IdentifierTree i -> i.getName().toString();
            case MemberSelectTree s when s.getExpression().toString().equals("this") -> s.getIdentifier().toString();
            default -> null;
        };
    }

    private static String capitalize(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static int nameAt(Context ctx, ClassTree c) {
        String src = ctx.source();
        int from = ctx.start(c);
        Matcher m = Pattern.compile("\\bclass\\s+(" + c.getSimpleName() + ")\\b").matcher(src);
        return m.find(from) ? m.start(1) : -1;
    }

    /**
     * Rewrites {@code class Name ...} as {@code record Name(T x, ...) ...} and deletes the fields, the constructor
     * and the accessors the record has itself; null if a comment is in what it deletes.
     */
    private static Fix fix(Context ctx, ClassTree c, List<VariableTree> fields, List<Tree> removed) {
        String src = ctx.source();
        for (Tree t : removed) {
            int[] r = Trees2.wholeLines(src, ctx.start(t), ctx.end(t));
            int docStart = src.lastIndexOf("/*", ctx.start(t));
            if (docStart >= 0
                    && src.substring(docStart, ctx.start(t)).contains("*/")
                    && src.substring(src.indexOf("*/", docStart) + 2, ctx.start(t)).isBlank()) {
                return null;
            }
            if (src.substring(r[0], r[1]).contains("//") || src.substring(r[0], r[1]).contains("/*")) return null;
        }
        List<Fix.Edit> edits = new ArrayList<>();
        int nameAt = nameAt(ctx, c);
        int classAt = src.lastIndexOf("class", nameAt);
        int finalAt = finalModifier(ctx, c);
        if (finalAt >= 0) {
            int end = finalAt + "final".length();
            while (end < src.length() && src.charAt(end) == ' ') end++;
            edits.add(new Fix.Edit(finalAt, end, ""));
        }
        edits.add(new Fix.Edit(classAt, classAt + "class".length(), "record"));
        int afterName = nameAt + c.getSimpleName().length();
        if (!c.getTypeParameters().isEmpty())
            afterName = src.indexOf('>', ctx.end(c.getTypeParameters().getLast())) + 1;
        StringBuilder components = new StringBuilder("(");
        for (VariableTree f : fields) {
            if (components.length() > 1) components.append(", ");
            components.append(Trees2.text(ctx, f.getType())).append(' ').append(f.getName());
        }
        edits.add(new Fix.Edit(afterName, afterName, components.append(')').toString()));
        for (Tree t : removed) {
            int[] r = Trees2.wholeLines(src, ctx.start(t), ctx.end(t));
            edits.add(new Fix.Edit(r[0], r[1], ""));
        }
        return new Fix("Convert to a record", edits);
    }

    private static int finalModifier(Context ctx, ClassTree c) {
        int s = ctx.start(c.getModifiers()), e = ctx.end(c.getModifiers());
        if (s < 0 || e <= s) return -1;
        Matcher m = Pattern.compile("\\bfinal\\b").matcher(ctx.source()).region(s, e);
        return m.find() ? m.start() : -1;
    }
}
