package dev.jpm.format.style;

import dev.jpm.format.Comments;
import dev.jpm.format.FileContext;
import dev.jpm.format.api.Context;

import java.util.List;

/**
 * A line comment keeps the text right after its {@code //}, so {@code //TODO} stays as written. The comments of the layout
 * engine's output are those of its input, in the same order, a long one as several; each one that had no space after
 * {@code //} loses the one it got, on each of its lines.
 *
 * <p>The space before a comment that ends a line of code stays as it was, too ({@code case 'a':// fall
 * through}, {@code int x;  // why}), with four spaces for a tab, where the layout engine puts one space.
 */
public final class LineCommentSpacing implements StyleRule {
    public static final String ID = "LineCommentSpacing";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String format(Context ctx) {
        if (!(ctx instanceof FileContext fc)) return ctx.source();
        return trailingSpace(fc.layoutInput().text, lineCommentText(fc, ctx.source()));
    }

    private static String lineCommentText(FileContext fc, String src) {
        List<Comments.Comment> before = lineComments(fc.layoutInput().text), after = lineComments(src);
        StringBuilder out = new StringBuilder(src.length());
        int copied = 0, i = 0;
        for (Comments.Comment was : before) {
            int from = i, left = letters(was);
            do {
                if (i == after.size()) return src;
                left -= letters(after.get(i++));
            } while (left > 0);
            if (left < 0) return src;
            if (was.text().length() <= 2 || Character.isWhitespace(was.text().charAt(2))) continue;
            for (Comments.Comment now : after.subList(from, i)) {
                if (!now.text().startsWith("// ")) continue;
                out.append(src, copied, now.start() + 2);
                copied = now.start() + 3;
            }
        }
        if (copied == 0 || i != after.size()) return src;
        return out.append(src, copied, src.length()).toString();
    }

    private static List<Comments.Comment> lineComments(String text) {
        return Comments.scan(text).stream().filter(Comments.Comment::line).toList();
    }

    /**
     * How many characters other than spaces come after the {@code //} of {@code c}.
     */
    private static int letters(Comments.Comment c) {
        return (int) c.text().chars().skip(2).filter(x -> !Character.isWhitespace(x)).count();
    }

    /**
     * Gives each comment that ends a line of code in both {@code input} and {@code src} its spacing from the input.
     */
    private static String trailingSpace(String input, String src) {
        List<Comments.Comment> before = undivided(input), after = undivided(src);
        if (before.size() != after.size()) return src;
        StringBuilder out = new StringBuilder(src.length());
        int copied = 0;
        for (int i = 0; i < after.size(); i++) {
            Comments.Comment was = before.get(i), now = after.get(i);
            if (now.text().startsWith("/**")) continue;
            String space = trailingSpace(input, was), current = trailingSpace(src, now);
            if (space != null) space = space.replace("\t", "    ");
            if (space == null || current == null || space.equals(current)) continue;
            out.append(src, copied, now.start() - current.length()).append(space);
            copied = now.start();
        }
        if (copied == 0) return src;
        return out.append(src, copied, src.length()).toString();
    }

    /**
     * The comments that stay one: all but the line comments on a line of their own.
     */
    private static List<Comments.Comment> undivided(String text) {
        return Comments.scan(text)
                .stream()
                .filter(c -> !c.line() || trailingSpace(text, c) != null)
                .toList();
    }

    /**
     * The whitespace before {@code c} if code comes before it on its line and nothing after it, or null.
     */
    private static String trailingSpace(String text, Comments.Comment c) {
        int eol = text.indexOf('\n', c.end());
        if (!text.substring(c.end(), eol < 0 ? text.length() : eol).isBlank()) return null;
        int k = c.start();
        while (k > 0 && (text.charAt(k - 1) == ' ' || text.charAt(k - 1) == '\t')) k--;
        if (k == 0 || text.charAt(k - 1) == '\n' || text.charAt(k - 1) == '\r') return null;
        return text.substring(k, c.start());
    }
}
