package dev.jpm.format.rules;

import dev.jpm.format.Comments;
import dev.jpm.format.FileContext;
import dev.jpm.format.api.Context;
import dev.jpm.format.api.Fix;
import dev.jpm.format.api.Lint;
import dev.jpm.format.api.Severity;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * An {@code http} or {@code https} URL in Javadoc that is not a link: Javadoc renders it as plain text. URLs in an
 * HTML tag (such as {@code <a href="…">}), between {@code <a>} and {@code </a>}, in {@code {@code}} and
 * {@code {@literal}}, and in {@code <code>} and {@code <pre>} are left alone. The fix wraps the URL in
 * {@code <a href="…">…</a>}; it is offered, never applied.
 */
public final class BareJavadocUrl implements Lint {
    private static final Pattern URL = Pattern.compile("https?://[^\\s<>\"'{}]+");

    @Override
    public String id() {
        return "BareJavadocUrl";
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
            if (!NonJavadocComment.javadoc(c)) continue;
            String text = c.text();
            boolean[] skip = skipped(text);
            Matcher m = URL.matcher(text);
            while (m.find()) {
                if (skip[m.start()]) continue;
                int end = trim(text, m.start(), m.end());
                if (text.indexOf("://", m.start()) + 3 >= end) continue;
                String url = text.substring(m.start(), end);
                int start = c.start() + m.start();
                ctx.report(
                        start,
                        c.start() + end,
                        "URL in Javadoc that is not a link",
                        Fix.replace(
                                "Wrap the URL in <a href>",
                                start,
                                c.start() + end,
                                "<a href=\"" + url + "\">" + url + "</a>"
                        )
                );
            }
        }
    }

    /**
     * The end of the URL without punctuation that ends the sentence around it, and without a closing parenthesis
     * that the URL did not open.
     */
    static int trim(String s, int start, int end) {
        while (end > start) {
            char ch = s.charAt(end - 1);
            if (".,;:!?".indexOf(ch) >= 0) end--;
            else if (ch == ')' && count(s, start, end, '(') < count(s, start, end, ')')) end--;
            else break;
        }
        return end;
    }

    private static int count(String s, int from, int to, char ch) {
        int n = 0;
        for (int i = from; i < to; i++)
            if (s.charAt(i) == ch) n++;
        return n;
    }

    /**
     * Marks the characters of a Javadoc comment where a URL is not plain text: HTML tags, the content of
     * {@code <a>}, {@code <code>} and {@code <pre>}, and {@code {@code}} and {@code {@literal}} tags.
     */
    static boolean[] skipped(String s) {
        boolean[] skip = new boolean[s.length()];
        String lower = s.toLowerCase(Locale.ROOT);
        int i = 0;
        while (i < s.length()) {
            if (s.startsWith("{@code", i) || s.startsWith("{@literal", i)) {
                int end = closingBrace(s, i);
                mark(skip, i, end);
                i = end;
            } else if (s.charAt(i) == '<') {
                int tagEnd = s.indexOf('>', i);
                if (tagEnd < 0) break;
                String element = element(lower, i);
                int end = tagEnd + 1;
                if (element.equals("a") || element.equals("code") || element.equals("pre")) {
                    int close = lower.indexOf("</" + element, end);
                    if (close >= 0) {
                        int closeEnd = s.indexOf('>', close);
                        end = closeEnd < 0 ? s.length() : closeEnd + 1;
                    }
                }
                mark(skip, i, end);
                i = end;
            } else {
                i++;
            }
        }
        return skip;
    }

    private static String element(String lower, int lt) {
        int i = lt + 1;
        int from = i;
        while (i < lower.length() && Character.isLetterOrDigit(lower.charAt(i))) i++;
        return lower.substring(from, i);
    }

    static int closingBrace(String s, int open) {
        int depth = 0;
        for (int i = open; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '{') depth++;
            else if (ch == '}' && --depth == 0) return i + 1;
        }
        return s.length();
    }

    private static void mark(boolean[] skip, int from, int to) {
        for (int i = from; i < to && i < skip.length; i++) skip[i] = true;
    }
}
