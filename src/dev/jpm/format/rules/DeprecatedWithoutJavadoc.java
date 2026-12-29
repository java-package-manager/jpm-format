package dev.jpm.format.rules;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.ModifiersTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreeScanner;
import dev.jpm.format.Comments;
import dev.jpm.format.FileContext;
import dev.jpm.format.api.Context;
import dev.jpm.format.api.Fix;
import dev.jpm.format.api.Lint;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * {@code @Deprecated} on a class, method or field whose Javadoc has no {@code @deprecated} tag saying what to use
 * instead, and a {@code @deprecated} tag without the annotation (javac's {@code dep-ann}). The fix for the latter
 * adds {@code @Deprecated}; it is offered, and applied only if the rule is in {@code linter.quickFix}.
 */
public final class DeprecatedWithoutJavadoc implements Lint {
    private static final Pattern TAG = Pattern.compile("(?m)^[\\s*]*@deprecated\\b");

    @Override
    public String id() {
        return "DeprecatedWithoutJavadoc";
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
        List<Comments.Comment> comments = ((FileContext) ctx).parsed().comments();
        Set<Integer> seen = new HashSet<>();
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitClass(ClassTree c, Void v) {
                if (!c.getSimpleName().isEmpty()) check(c, c.getModifiers(), c.getSimpleName().toString());
                for (Tree m : c.getMembers()) {
                    if (m instanceof VariableTree f) check(f, f.getModifiers(), f.getName().toString());
                    if (m instanceof MethodTree mt) {
                        boolean init = mt.getName().contentEquals("<init>");
                        check(mt, mt.getModifiers(), init ? c.getSimpleName().toString() : mt.getName().toString());
                    }
                }
                return super.visitClass(c, v);
            }

            private void check(Tree decl, ModifiersTree mods, String name) {
                int start = ctx.start(decl);
                if (start < 0 || !seen.add(start)) return;
                Comments.Comment doc = javadoc(ctx.source(), comments, start);
                boolean tag = doc != null && TAG.matcher(doc.body()).find();
                boolean annotated = Trees2.hasAnnotation(mods, "Deprecated");
                if (annotated && !tag) {
                    int[] at = annotation(mods);
                    ctx.report(
                            at[0],
                            at[1],
                            "'" + name + "' is @Deprecated but its Javadoc has no @deprecated tag"
                                    + " saying what to use instead",
                            null
                    );
                } else if (tag && !annotated) {
                    String indent = Trees2.indentAt(ctx.source(), start);
                    String insert = indent == null ? "@Deprecated " : "@Deprecated\n" + indent;
                    Matcher n = Pattern.compile("\\b" + Pattern.quote(name) + "\\b").matcher(ctx.source());
                    int[] r = n.find(start) ? new int[]{n.start(), n.end()} : new int[]{start, start};
                    ctx.report(
                            r[0],
                            r[1],
                            "'" + name + "' has a @deprecated Javadoc tag but no @Deprecated",
                            Fix.insert("Add @Deprecated", start, insert)
                    );
                }
            }

            private int[] annotation(ModifiersTree mods) {
                for (var a : mods.getAnnotations()) {
                    String t = a.getAnnotationType().toString();
                    if (t.equals("Deprecated") || t.equals("java.lang.Deprecated")) {
                        return new int[]{ctx.start(a), ctx.end(a)};
                    }
                }
                return new int[]{ctx.start(mods), ctx.end(mods)};
            }
        }.scan(ctx.tree(), null);
    }

    /**
     * The Javadoc comment right before {@code start}, with only whitespace and other comments between, or null.
     */
    public static Comments.Comment javadoc(String src, List<Comments.Comment> comments, int start) {
        int k = start;
        for (int i = comments.size() - 1; i >= 0; i--) {
            Comments.Comment c = comments.get(i);
            if (c.end() > k) continue;
            if (!Comments.blank(src, c.end(), k)) return null;
            if (!c.line() && c.text().startsWith("/**") && c.text().length() > 4) return c;
            k = c.start();
        }
        return null;
    }
}
