package dev.jpm.format.intellij;

import com.sun.source.tree.BlockTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreeScanner;
import dev.jpm.format.Comments;
import dev.jpm.format.Source;
import dev.jpm.format.api.Context;
import dev.jpm.format.api.Fix;

import javax.lang.model.element.Modifier;
import java.util.ArrayList;
import java.util.List;

/**
 * IntelliJ's "Minimum blank lines": one blank line around methods, nested classes and initializer blocks, none
 * required around fields, after the class header or before its end. The blank line goes before the member's comments, which belong
 * to it; when it has a Javadoc, before the Javadoc, as other comments before that do not belong to it, also when
 * the member is the first, and for top-level types.
 */
public final class MemberBlankLines implements IntelliJRule {
    public static final String ID = "MemberBlankLines";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public boolean ownStyle() {
        return true;
    }

    @Override
    public String format(Context ctx) {
        String src = ctx.source();
        String nl = Source.newline(src);
        List<Fix.Edit> edits = new ArrayList<>();
        List<Comments.Comment> comments = Comments.scan(src);
        for (Tree t : ctx.tree().getTypeDecls()) {
            int doc = t instanceof ClassTree && ctx.start(t) >= 0 ? javadocLine(ctx, src, comments, t) : -1;
            if (doc > 1 && afterComment(ctx, src, doc))
                edits.add(new Fix.Edit(ctx.lineStart(doc), ctx.lineStart(doc), nl));
        }
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitClass(ClassTree c, Void v) {
                List<Tree> members = new ArrayList<>();
                for (Tree m : c.getMembers()) {
                    if (ctx.start(m) < 0 || ctx.end(m) <= 0) continue;
                    if (c.getKind() == Tree.Kind.RECORD
                            && m instanceof VariableTree vt
                            && !vt.getModifiers().getFlags().contains(Modifier.STATIC))
                        continue;
                    members.add(m);
                }
                if (!members.isEmpty() && spaced(members.getFirst())) {
                    int doc = javadocLine(ctx, src, comments, members.getFirst());
                    if (doc > 1 && afterComment(ctx, src, doc)) {
                        edits.add(new Fix.Edit(ctx.lineStart(doc), ctx.lineStart(doc), nl));
                    }
                }
                for (int k = 1; k < members.size(); k++) {
                    Tree prev = members.get(k - 1), next = members.get(k);
                    if (!spaced(prev) && !spaced(next)) continue;
                    int doc = javadocLine(ctx, src, comments, next);
                    if (doc < 0 && blankBetween(ctx, src, prev, ctx.line(ctx.start(next)))) continue;
                    int at = doc > 0
                            ? lineBefore(ctx, src, prev, doc)
                            : insertionLine(ctx, src, end(ctx, src, prev), next);
                    if (at > 0) edits.add(new Fix.Edit(ctx.lineStart(at), ctx.lineStart(at), nl));
                }
                return super.visitClass(c, v);
            }
        }.scan(ctx.tree(), null);
        return edits.isEmpty() ? src : Fix.apply(src, edits);
    }

    /**
     * The line of the Javadoc comment right before {@code m}, or -1. IntelliJ counts it as part of the member, but not
     * the other comments before it, so the blank line goes between those and the Javadoc. Only the last of
     * {@code comments} (the file's, in order) that ends before {@code m} can be right before it: any other has that one
     * between it and {@code m}. It is found by binary search, as a class can have thousands of members.
     */
    static int javadocLine(Context ctx, String src, List<Comments.Comment> comments, Tree m) {
        int start = ctx.start(m);
        int lo = 0, hi = comments.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (comments.get(mid).end() <= start) lo = mid + 1;
            else hi = mid;
        }
        if (lo == 0) return -1;
        Comments.Comment c = comments.get(lo - 1);
        boolean javadoc = !c.line() && c.text().startsWith("/**");
        return javadoc && Comments.blank(src, c.end(), start) ? ctx.line(c.start()) : -1;
    }

    /**
     * {@code line} if the line before it is neither blank nor the end of {@code prev}, else -1.
     */
    static int lineBefore(Context ctx, String src, Tree prev, int line) {
        int prevLine = ctx.line(ctx.end(prev) - 1);
        if (line - 1 <= prevLine) return line - 1 == prevLine ? line : -1;
        int s = ctx.lineStart(line - 1), e = ctx.lineStart(line);
        return src.substring(s, Math.min(e, src.length())).isBlank() ? -1 : line;
    }

    /**
     * Whether a blank line is already between {@code prev} and {@code line}, also among the comments before the next
     * member: IntelliJ does not add another, unless the member has a Javadoc, which needs one right before it.
     */
    static boolean blankBetween(Context ctx, String src, Tree prev, int line) {
        for (int l = ctx.line(ctx.end(prev) - 1) + 1; l < line; l++) {
            int s = ctx.lineStart(l), e = ctx.lineStart(l + 1);
            if (src.substring(s, Math.min(e, src.length())).isBlank()) return true;
        }
        return false;
    }

    /**
     * Whether the line before {@code line} is the end of a comment: IntelliJ puts a blank line between it and the
     * Javadoc of a first method, class or initializer as well.
     */
    static boolean afterComment(Context ctx, String src, int line) {
        int s = ctx.lineStart(line - 1), e = ctx.lineStart(line);
        String text = src.substring(s, Math.min(e, src.length())).strip();
        return text.startsWith("//") || text.endsWith("*/");
    }

    /**
     * Members that want a blank line around them.
     */
    static boolean spaced(Tree m) {
        return m instanceof MethodTree || m instanceof ClassTree || m instanceof BlockTree;
    }

    /**
     * The end of {@code prev}, with the {@code ;} of an enum's last constant when comments come before it.
     */
    static int end(Context ctx, String src, Tree prev) {
        int end = ctx.end(prev);
        if (!(prev instanceof VariableTree) || src.charAt(end - 1) == ';') return end;
        int next = JavadocLayout.nextCode(src, end);
        return next < src.length() && src.charAt(next) == ';' ? next + 1 : end;
    }

    /**
     * The line to put a blank line before: the first non-blank line after {@code prevEnd} (the start of {@code next}
     * or of its comments), or -1 if a blank line is already there or both are on one line.
     */
    static int insertionLine(Context ctx, String src, int prevEnd, Tree next) {
        int prevLine = ctx.line(prevEnd - 1);
        int nextLine = ctx.line(ctx.start(next));
        int l = prevLine + 1;
        if (l > nextLine) return -1;
        int s = ctx.lineStart(l), e = ctx.lineStart(l + 1);
        return src.substring(s, Math.min(e, src.length())).isBlank() ? -1 : l;
    }
}
