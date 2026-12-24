package dev.jpm.format.rules;

import dev.jpm.format.Comments;
import dev.jpm.format.FileContext;
import dev.jpm.format.api.Context;
import dev.jpm.format.api.Lint;
import dev.jpm.format.api.Severity;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A comment that marks unfinished work with {@code TODO} or {@code FIXME}, the words IntelliJ looks for, in any case. The
 * word stands alone: it is no part of a longer Java identifier. Each line of a comment with such a word is one
 * finding, at the first of them. In documentation comments, code, references, HTML tags and names of parameters are
 * not text and are left alone. Suppression comments are too. {@link NonJavadocComment} ignores the comments this
 * rule is about ({@link #marked}), whether it is on or off. Reported only.
 */
public final class TodoComment implements Lint {
    private static final Pattern MARKER = Pattern.compile(
            "(?<!\\p{javaJavaIdentifierPart})(?:todo|fixme)(?!\\p{javaJavaIdentifierPart})[^\\r\\n]*",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern INLINE_TAG = Pattern.compile("\\{@(?:code|literal|link|linkplain|snippet|value)\\b");
    private static final Pattern NOT_TEXT = Pattern.compile(
            "<(code|pre)\\b[^<>]*>.*?</\\1\\s*>|</?[a-z][^<>]*>|`[^`\\r\\n]+`|@(?:param|see)\\s+\\S+",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );

    /**
     * A marker and the text after it on its line, at an offset into the comment.
     */
    private record Marker(int start, int length, String text) {
    }

    @Override
    public String id() {
        return "TodoComment";
    }

    @Override
    public String category() {
        return "style";
    }

    @Override
    public Severity severity() {
        return Severity.WARN;
    }

    @Override
    public String docs() {
        return Builtins.docs(id());
    }

    @Override
    public void check(Context ctx) {
        for (Comments.Comment c : ((FileContext) ctx).parsed().comments()) {
            if (NonJavadocComment.suppression(c)) continue;
            for (Marker m : markers(c)) {
                int start = c.start() + m.start();
                ctx.report(start, start + m.length(), "Unresolved " + m.text(), null);
            }
        }
    }

    /**
     * True if the comment has a marker.
     */
    static boolean marked(Comments.Comment c) {
        return !markers(c).isEmpty();
    }

    private static List<Marker> markers(Comments.Comment c) {
        String text = c.line() ? c.text() : c.text().replaceFirst("\\*+/$", "");
        Matcher m = MARKER.matcher(NonJavadocComment.javadoc(c) || text.startsWith("///") ? prose(text) : text);
        List<Marker> out = new ArrayList<>();
        while (m.find()) {
            int length = Character.toLowerCase(text.charAt(m.start())) == 't' ? "todo".length() : "fixme".length();
            out.add(new Marker(m.start(), length, text.substring(m.start(), m.end()).strip()));
        }
        return out;
    }

    /**
     * The documentation comment with everything that is not text blanked, at the same offsets.
     */
    private static String prose(String s) {
        StringBuilder out = new StringBuilder(s);
        Matcher tag = INLINE_TAG.matcher(s);
        int from = 0;
        while (tag.find(from)) {
            from = BareJavadocUrl.closingBrace(s, tag.start());
            blank(out, tag.start(), from);
        }
        Matcher m = NOT_TEXT.matcher(out.toString());
        while (m.find()) blank(out, m.start(), m.end());
        return out.toString();
    }

    private static void blank(StringBuilder s, int from, int to) {
        for (int i = from; i < to; i++)
            if (s.charAt(i) != '\n' && s.charAt(i) != '\r') s.setCharAt(i, ' ');
    }
}
