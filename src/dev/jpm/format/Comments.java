package dev.jpm.format;

import java.util.ArrayList;
import java.util.List;

/**
 * Finds the comments in Java source, skipping string, text block and char literals.
 */
public final class Comments {
    /**
     * A comment at {@code [start, end)}; {@code line} is true for {@code //} comments.
     */
    public record Comment(int start, int end, String text, boolean line) {
        /**
         * The text without its delimiters, trimmed.
         */
        public String body() {
            String t = line ? text.substring(2) : text.substring(2, Math.max(2, text.length() - 2));
            return t.strip();
        }
    }

    private Comments() {
    }

    /**
     * The comments that take a whole line and start with one of {@code markers} ({@code #} in YAML, TOML and
     * {@code .properties}, which has {@code !} too). Their text is given as {@code //} and the rest, so that
     * {@link Comment#body()} reads them as it reads Java's.
     */
    public static List<Comment> lineComments(String s, String markers) {
        List<Comment> out = new ArrayList<>();
        int start = 0;
        while (start < s.length()) {
            int nl = s.indexOf('\n', start);
            int end = nl < 0 ? s.length() : nl;
            int k = start;
            while (k < end && (s.charAt(k) == ' ' || s.charAt(k) == '\t')) k++;
            if (k < end && markers.indexOf(s.charAt(k)) >= 0) {
                int e = s.charAt(end - 1) == '\r' ? end - 1 : end;
                out.add(new Comment(k, e, "//" + s.substring(k + 1, e), true));
            }
            start = end + 1;
        }
        return out;
    }

    public static List<Comment> scan(String s) {
        List<Comment> out = new ArrayList<>();
        int n = s.length();
        int i = 0;
        while (i < n) {
            char c = s.charAt(i);
            if (c == '/' && i + 1 < n && s.charAt(i + 1) == '/') {
                int e = i;
                while (e < n && s.charAt(e) != '\n' && s.charAt(e) != '\r') e++;
                out.add(new Comment(i, e, s.substring(i, e), true));
                i = e;
            } else if (c == '/' && i + 1 < n && s.charAt(i + 1) == '*') {
                int e = s.indexOf("*/", i + 2);
                e = e < 0 ? n : e + 2;
                out.add(new Comment(i, e, s.substring(i, e), false));
                i = e;
            } else if (c == '"' && s.startsWith("\"\"\"", i)) {
                i += 3;
                while (i < n && !s.startsWith("\"\"\"", i)) i += s.charAt(i) == '\\' ? 2 : 1;
                i += 3;
            } else if (c == '"' || c == '\'') {
                i++;
                while (i < n && s.charAt(i) != c && s.charAt(i) != '\n') i += s.charAt(i) == '\\' ? 2 : 1;
                i++;
            } else {
                i++;
            }
        }
        return out;
    }

    /**
     * {@code [start, end)} of every text block ({@code """ ... """}), whose content whitespace is significant.
     */
    public static List<int[]> textBlocks(String s) {
        List<int[]> out = new ArrayList<>();
        int n = s.length();
        int i = 0;
        while (i < n) {
            char c = s.charAt(i);
            if (c == '/' && i + 1 < n && s.charAt(i + 1) == '/') {
                while (i < n && s.charAt(i) != '\n') i++;
            } else if (c == '/' && i + 1 < n && s.charAt(i + 1) == '*') {
                int e = s.indexOf("*/", i + 2);
                i = e < 0 ? n : e + 2;
            } else if (c == '"' && s.startsWith("\"\"\"", i)) {
                int st = i;
                i += 3;
                while (i < n && !s.startsWith("\"\"\"", i)) i += s.charAt(i) == '\\' ? 2 : 1;
                i = Math.min(n, i + 3);
                out.add(new int[]{st, i});
            } else if (c == '"' || c == '\'') {
                i++;
                while (i < n && s.charAt(i) != c && s.charAt(i) != '\n') i += s.charAt(i) == '\\' ? 2 : 1;
                i++;
            } else {
                i++;
            }
        }
        return out;
    }

    /**
     * True if only whitespace lies between {@code from} and {@code to}.
     */
    public static boolean blank(String s, int from, int to) {
        for (int k = from; k < to; k++)
            if (!Character.isWhitespace(s.charAt(k))) return false;
        return true;
    }
}
