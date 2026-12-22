package dev.jpm.format.rules;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.ModifiersTree;
import com.sun.source.tree.ModuleTree;
import com.sun.source.tree.PackageTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreeScanner;
import dev.jpm.format.Comments;
import dev.jpm.format.FileContext;
import dev.jpm.format.api.Context;
import dev.jpm.format.api.Lint;
import dev.jpm.format.api.Severity;

import javax.lang.model.element.Modifier;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Javadoc without an {@code @since} block tag, on a type, method, constructor, field, enum constant, module, or the
 * package of a {@code package-info.java}. Off by default. Declarations without Javadoc are left alone, and so are
 * methods with {@code @Override} and Javadoc that is only {@code {@inheritDoc}}. Members count whatever their access,
 * and also when their class has the tag. There is no fix, as the version is not known.
 */
public final class MissingSinceTag implements Lint {
    private static final Pattern LINE_START = Pattern.compile("(?m)^[ \\t\\f]*\\**[ \\t\\f]*");
    private static final Pattern SINCE = Pattern.compile("@since(?!\\S)");
    private static final Pattern OPEN = Pattern.compile("\\bopen\\s+$");

    @Override
    public String id() {
        return "MissingSinceTag";
    }

    @Override
    public String category() {
        return "style";
    }

    @Override
    public Severity severity() {
        return Severity.OFF;
    }

    @Override
    public String docs() {
        return Builtins.docs(id());
    }

    @Override
    public void check(Context ctx) {
        String src = ctx.source();
        List<Comments.Comment> comments = ((FileContext) ctx).parsed().comments();
        Set<Integer> seen = new HashSet<>();
        PackageTree pkg = ctx.tree().getPackage();
        if (pkg != null
                && (ctx.path().equals("package-info.java") || ctx.path().endsWith("/package-info.java"))
                && missing(src, comments, ctx.start(pkg))) {
            ctx.report(pkg.getPackageName(), message(pkg.getPackageName().toString()));
        }
        ModuleTree module = ctx.tree().getModule();
        if (module != null) {
            int start = ctx.start(module);
            Matcher open = OPEN.matcher(src).region(0, start);
            if (open.find()) start = open.start();
            if (missing(src, comments, start)) ctx.report(module.getName(), message(module.getName().toString()));
        }
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitClass(ClassTree c, Void v) {
                for (Tree m : c.getMembers()) {
                    if (m instanceof VariableTree f && !component(c, f))
                        check(f, f.getModifiers(), f.getName().toString());
                    if (m instanceof MethodTree mt) {
                        boolean init = mt.getName().contentEquals("<init>");
                        check(mt, mt.getModifiers(), init ? c.getSimpleName().toString() : mt.getName().toString());
                    }
                }
                if (!c.getSimpleName().isEmpty()) check(c, c.getModifiers(), c.getSimpleName().toString());
                return super.visitClass(c, v);
            }

            private void check(Tree decl, ModifiersTree mods, String name) {
                int start = ctx.start(decl);
                if (start < 0 || !seen.add(start)) return;
                if (decl instanceof MethodTree && Trees2.hasAnnotation(mods, "Override")) return;
                if (!missing(src, comments, start)) return;
                Matcher n = Pattern.compile("\\b" + Pattern.quote(name) + "\\b").matcher(src);
                boolean found = n.find(Math.max(start, ctx.end(mods)));
                ctx.report(found ? n.start() : start, found ? n.end() : start, message(name), null);
            }
        }.scan(ctx.tree(), null);
    }

    /**
     * True if {@code f} is a component in the header of the record {@code c}, which {@code @param} documents.
     */
    private static boolean component(ClassTree c, VariableTree f) {
        return c.getKind() == Tree.Kind.RECORD && !f.getModifiers().getFlags().contains(Modifier.STATIC);
    }

    private static String message(String name) {
        return "Javadoc of '" + name + "' has no @since tag";
    }

    private static boolean missing(String src, List<Comments.Comment> comments, int start) {
        Comments.Comment doc = DeprecatedWithoutJavadoc.javadoc(src, comments, start);
        if (doc == null) return false;
        String text = LINE_START.matcher(doc.body()).replaceAll("");
        return !text.strip().equals("{@inheritDoc}") && !hasSince(text);
    }

    /**
     * True if a line of {@code text}, a Javadoc comment's without its asterisks, starts with {@code @since} outside
     * inline tags such as {@code {@code}} and {@code {@snippet}}.
     */
    private static boolean hasSince(String text) {
        Matcher since = SINCE.matcher(text);
        int i = 0;
        while (i < text.length()) {
            if (text.startsWith("{@", i)) {
                i = inlineTagEnd(text, i);
            } else if ((i == 0 || text.charAt(i - 1) == '\n') && since.region(i, text.length()).lookingAt()) {
                return true;
            } else {
                i++;
            }
        }
        return false;
    }

    /**
     * The offset after the inline tag that opens at {@code open}, or after its brace if nothing closes it.
     */
    private static int inlineTagEnd(String text, int open) {
        int depth = 0;
        for (int i = open; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == '{') depth++;
            else if (ch == '}' && --depth == 0) return i + 1;
        }
        return open + 1;
    }
}
