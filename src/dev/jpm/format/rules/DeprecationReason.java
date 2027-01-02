package dev.jpm.format.rules;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Why something is deprecated, as the {@code @deprecated} tag of its Javadoc says.
 */
final class DeprecationReason {
    private static final Pattern TAG = Pattern.compile("(?m)^\\s*@deprecated\\b");
    /**
     * What ends the tag's first paragraph: a blank line, a paragraph or list in HTML, or the next tag.
     */
    private static final Pattern END = Pattern.compile(
            "\\R[ \\t]*\\R|\\R[ \\t]*@\\w|(?i)</?(p|ul|ol|dl|pre|table|h\\d|blockquote)\\b[^>]*>"
    );
    private static final Pattern HTML = Pattern.compile("</?[A-Za-z][^>]*>");

    private DeprecationReason() {
    }

    /**
     * The first paragraph of the {@code @deprecated} tag in {@code javadoc}, on one line and as plain text with code in
     * backticks; empty if there is none.
     */
    static String of(String javadoc) {
        if (javadoc == null) return "";
        Matcher tag = TAG.matcher(javadoc);
        if (!tag.find()) return "";
        String text = javadoc.substring(tag.end()).strip();
        if (text.startsWith("@")) return "";
        for (Matcher p = Pattern.compile("^<[pP]\\s*/?>\\s*").matcher(text); p.find(); p.reset(text))
            text = text.substring(p.end());
        Matcher end = END.matcher(text);
        if (end.find()) text = text.substring(0, end.start());
        return plain(text).replaceAll("\\s+", " ").strip();
    }

    private static String plain(String text) {
        StringBuilder out = new StringBuilder();
        int at = 0;
        for (int open = text.indexOf("{@"); open >= 0; open = text.indexOf("{@", at)) {
            int close = close(text, open);
            if (close < 0) break;
            out.append(html(text.substring(at, open))).append(inline(text.substring(open + 2, close)));
            at = close + 1;
        }
        return out.append(html(text.substring(at))).toString();
    }

    /**
     * The brace that closes the one at {@code open}, or -1.
     */
    private static int close(String text, int open) {
        int depth = 0;
        for (int i = open; i < text.length(); i++) {
            if (text.charAt(i) == '{') depth++;
            else if (text.charAt(i) == '}' && --depth == 0) return i;
        }
        return -1;
    }

    /**
     * An inline tag, given without its braces and {@code @}: what a link points to rather than its label, which often
     * leaves that out, but the label of a {@code linkplain}, which is a part of the sentence.
     */
    private static String inline(String tag) {
        String[] parts = tag.strip().split("\\s+", 2);
        String body = parts.length < 2 ? "" : parts[1].strip();
        return switch (parts[0]) {
            case "code" -> "`" + body + "`";
            case "link", "linkplain" -> {
                int end = reference(body);
                String label = body.substring(end).strip();
                yield parts[0].equals("linkplain") && !label.isEmpty()
                        ? html(label)
                        : "`" + body.substring(0, end) + "`";
            }
            default -> body;
        };
    }

    /**
     * Where the reference that {@code link} starts with ends: at the first space outside its parentheses.
     */
    private static int reference(String link) {
        int depth = 0;
        for (int i = 0; i < link.length(); i++) {
            char c = link.charAt(i);
            if (c == '(' || c == '<') depth++;
            else if (c == ')' || c == '>') depth--;
            else if (depth == 0 && Character.isWhitespace(c)) return i;
        }
        return link.length();
    }

    private static String html(String text) {
        return HTML.matcher(text.replaceAll("(?i)</?(code|tt)>", "`"))
                .replaceAll("")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&nbsp;", " ")
                .replace("&#64;", "@")
                .replace("&amp;", "&");
    }
}
