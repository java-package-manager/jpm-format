package dev.jpm.format.rules;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.TreeScanner;
import dev.jpm.format.FileContext;
import dev.jpm.format.Project;
import dev.jpm.format.api.Context;
import dev.jpm.format.api.Fix;
import dev.jpm.format.api.Lint;
import dev.jpm.format.api.TypeInfo;
import dev.jpm.format.inspections.Scan;

import javax.lang.model.element.Element;
import javax.lang.model.element.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A parameter of a private method or constructor that its body never uses. Only private ones, since every call of
 * them is in the file: the fix removes the parameter, its {@code @param} tag and the argument from every call, and is
 * offered only when that is certain to mean the same: every argument it removes is free of side effects, no method
 * reference names the method, and javac (with types) compiles the file with the change, or (without) no other method
 * of the class has the name and the shorter parameter list. Names starting with {@code ignored} or {@code unused},
 * {@code _}, varargs, annotated parameters and the private methods of serialization are skipped. Suppress with
 * {@code unused}.
 */
public final class UnusedParameter implements Lint {
    static final Set<String> SERIALIZATION = Set.of(
            "writeObject", "readObject", "readObjectNoData", "writeReplace", "readResolve"
    );

    @Override
    public String id() {
        return "UnusedParameter";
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
        return Set.of("unused", "UnusedDeclaration", "UnusedParameters");
    }

    @Override
    public void check(Context ctx) {
        new TreePathScanner<Void, Void>() {
            @Override
            public Void visitMethod(MethodTree m, Void v) {
                if (m.getBody() != null
                        && m.getModifiers().getFlags().contains(Modifier.PRIVATE)
                        && !Trees2.hasAnnotation(m.getModifiers(), "Override")
                        && !SERIALIZATION.contains(m.getName().toString())
                        && getCurrentPath().getParentPath().getLeaf() instanceof ClassTree owner) {
                    List<? extends VariableTree> params = m.getParameters();
                    for (int k = 0; k < params.size(); k++) {
                        VariableTree p = params.get(k);
                        String n = p.getName().toString();
                        if (UnusedLocalVariable.skipName(n)
                                || !p.getModifiers().getAnnotations().isEmpty()
                                || isVarargs(ctx, p)
                                || Trees2.usesIdentifier(m.getBody(), n)) {
                            continue;
                        }
                        UnusedLocalVariable.report(
                                ctx,
                                p,
                                "Parameter '" + n + "' is never used",
                                fix(ctx, owner, m, k)
                        );
                    }
                }
                return super.visitMethod(m, v);
            }
        }.scan(new TreePath(ctx.tree()), null);
    }

    private static boolean isVarargs(Context ctx, VariableTree p) {
        return p.getType() != null
                && ctx.source().substring(ctx.start(p), Math.max(ctx.start(p), ctx.end(p))).contains("...");
    }

    /**
     * Removes parameter {@code k} of {@code m} and the argument at {@code k} from its calls, or null.
     */
    private static Fix fix(Context ctx, ClassTree owner, MethodTree m, int k) {
        boolean constructor = m.getName().contentEquals("<init>");
        String name = constructor ? owner.getSimpleName().toString() : m.getName().toString();
        int arity = m.getParameters().size();
        if (referenced(ctx.tree(), name, constructor)) return null;
        TypeInfo ti = ctx.types().orElse(null);
        Element target = ti == null ? null : elementOf(ti, ctx.start(m));
        if (ti != null && target == null) return null;
        List<List<? extends ExpressionTree>> calls = new ArrayList<>();
        boolean[] unsure = {false};
        new TreePathScanner<Void, Void>() {
            @Override
            public Void visitMethodInvocation(MethodInvocationTree mi, Void v) {
                ExpressionTree sel = mi.getMethodSelect();
                String called = sel instanceof IdentifierTree id
                        ? id.getName().toString()
                        : sel instanceof MemberSelectTree ms ? ms.getIdentifier().toString() : "";
                boolean match = constructor ? called.equals("this") : called.equals(name);
                if (match) add(mi, mi.getArguments());
                return super.visitMethodInvocation(mi, v);
            }

            @Override
            public Void visitNewClass(NewClassTree nc, Void v) {
                if (constructor && Scan.simpleName(nc.getIdentifier()).equals(name)) add(nc, nc.getArguments());
                return super.visitNewClass(nc, v);
            }

            private void add(Tree call, List<? extends ExpressionTree> args) {
                if (ti != null) {
                    Element e = ti.elementOf(call);
                    if (e == null) {
                        if (args.size() == arity) unsure[0] = true;
                        return;
                    }
                    if (!e.equals(target)) return;
                } else if (args.size() != arity) {
                    return;
                }
                calls.add(args);
            }
        }.scan(new TreePath(ti != null ? ti.tree() : ctx.tree()), null);
        if (unsure[0] || ti == null && (overloaded(owner, m) || constructor && extended(ctx.tree(), name))) return null;
        List<Fix.Edit> edits = new ArrayList<>();
        edits.add(remove(m.getParameters(), k, ctx::start, ctx::end));
        for (List<? extends ExpressionTree> args : calls) {
            if (args.size() != arity || !Scan.pure(args.get(k))) return null;
            edits.add(remove(args, k, t -> start(ctx, ti, t), t -> end(ctx, ti, t)));
        }
        Fix.Edit doc = paramTag(ctx.source(), ctx.start(m), m.getParameters().get(k).getName().toString());
        if (doc != null) edits.add(doc);
        Fix fix = new Fix("Remove the parameter", edits);
        if (ti != null && ctx instanceof FileContext fc) {
            Project.Checked checked = fc.check(fix.apply(ctx.source()));
            if (checked == null || checked.errors()) return null;
        }
        return fix;
    }

    private static int start(Context ctx, TypeInfo ti, Tree t) {
        return ti == null ? ctx.start(t) : (int) ti.trees().getSourcePositions().getStartPosition(ti.tree(), t);
    }

    private static int end(Context ctx, TypeInfo ti, Tree t) {
        return ti == null ? ctx.end(t) : (int) ti.trees().getSourcePositions().getEndPosition(ti.tree(), t);
    }

    /**
     * The method of the attributed tree that starts where {@code m} does: both trees parse the same source.
     */
    private static Element elementOf(TypeInfo ti, long start) {
        Element[] found = {null};
        new TreePathScanner<Void, Void>() {
            @Override
            public Void visitMethod(MethodTree t, Void v) {
                if (ti.trees().getSourcePositions().getStartPosition(ti.tree(), t) == start) {
                    found[0] = ti.trees().getElement(getCurrentPath());
                }
                return super.visitMethod(t, v);
            }
        }.scan(new TreePath(ti.tree()), null);
        return found[0];
    }

    private interface Position {
        int at(Tree t);
    }

    /**
     * Deletes item {@code k} of a comma-separated list, with the comma and space before or after it.
     */
    private static Fix.Edit remove(List<? extends Tree> items, int k, Position start, Position end) {
        if (items.size() == 1) return new Fix.Edit(start.at(items.getFirst()), end.at(items.getFirst()), "");
        if (k < items.size() - 1) return new Fix.Edit(start.at(items.get(k)), start.at(items.get(k + 1)), "");
        return new Fix.Edit(end.at(items.get(k - 1)), end.at(items.get(k)), "");
    }

    /**
     * True if a method reference names the method ({@code ::name}, or {@code ::new} for a constructor).
     */
    private static boolean referenced(Tree root, String name, boolean constructor) {
        boolean[] found = {false};
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitMemberReference(MemberReferenceTree r, Void v) {
                if (constructor ? r.getName().contentEquals("<init>") : r.getName().contentEquals(name))
                    found[0] = true;
                return super.visitMemberReference(r, v);
            }
        }.scan(root, null);
        return found[0];
    }

    /**
     * True if the class has another method (or constructor) with the name, so that calls by arity are not certain.
     */
    private static boolean overloaded(ClassTree owner, MethodTree m) {
        for (Tree t : owner.getMembers()) {
            if (t instanceof MethodTree o && o != m && o.getName().equals(m.getName())) return true;
        }
        return false;
    }

    /**
     * True if a class of the file extends one named {@code name}, so that its constructors may call the
     * constructor with {@code super(...)}.
     */
    private static boolean extended(Tree root, String name) {
        boolean[] found = {false};
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitClass(ClassTree c, Void v) {
                if (c.getExtendsClause() != null && Scan.simpleName(c.getExtendsClause()).equals(name)) found[0] = true;
                return super.visitClass(c, v);
            }
        }.scan(root, null);
        return found[0];
    }

    private static final Pattern PARAM_TAG = Pattern.compile("(?m)^[ \\t]*\\*[ \\t]*@param[ \\t]+(\\S+).*\\R");

    /**
     * Deletes the {@code @param name} tag, with its continuation lines, from the Javadoc right before
     * {@code declStart}, or null if there is none.
     */
    private static Fix.Edit paramTag(String src, int declStart, String name) {
        int close = src.lastIndexOf("*/", declStart);
        int open = close < 0 ? -1 : src.lastIndexOf("/**", close);
        if (open < 0 || !src.substring(close + 2, declStart).isBlank()) return null;
        Matcher m = PARAM_TAG.matcher(src).region(open, close);
        while (m.find()) {
            if (!m.group(1).equals(name)) continue;
            int end = m.end();
            Matcher next = Pattern.compile("(?m)^[ \\t]*\\*[ \\t]*(@|/)").matcher(src).region(end, close + 2);
            int stop = next.find() ? next.start() : src.lastIndexOf('\n', close) + 1;
            return new Fix.Edit(m.start(), Math.max(end, stop), "");
        }
        return null;
    }
}
