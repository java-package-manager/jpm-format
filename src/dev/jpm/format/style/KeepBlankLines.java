package dev.jpm.format.style;

import dev.jpm.format.FileContext;
import dev.jpm.format.Source;
import dev.jpm.format.api.Context;

/**
 * Blank lines the code already had stay, up to {@code java.maxBlankLines}, also at the start and the end of a block,
 * but not in an empty one.
 *
 * <p>The layout engine changes only whitespace, and divides long strings and comments ({@link LongText}). Walking its input
 * and output side by side lines up every gap between two characters; where the output still breaks the line but has
 * fewer blank lines than the input had, they are put back. Gaps the layout engine joined into one line stay joined.
 */
public final class KeepBlankLines implements StyleRule {
    public static final String ID = "KeepBlankLines";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String format(Context ctx) {
        FileContext fc = (FileContext) ctx;
        String out = ctx.source();
        String in = fc.layoutInput().text;
        if (in.equals(out)) return out;
        int max = fc.settings().maxBlankLines();
        String nl = Source.newline(out);
        StringBuilder sb = new StringBuilder(out.length() + 64);
        int i = 0, j = 0;
        boolean first = true;
        while (true) {
            int i2 = skipSpace(in, i), j2 = skipSpace(out, j);
            boolean end = i2 >= in.length() || j2 >= out.length();
            if (end && (i2 < in.length() || j2 < out.length())) return out;
            String gap = out.substring(j, j2);
            boolean empty = !first && !end && out.charAt(j - 1) == '{' && out.charAt(j2) == '}';
            if (!first && !end && !empty) gap = gap(in.substring(i, i2), gap, max, nl);
            sb.append(gap);
            if (end) return sb.toString();
            if (in.charAt(i2) != out.charAt(j2)) {
                int added = added(out, j2);
                if (added < 0) return out;
                sb.append(out, j2, added);
                i = i2;
                j = added;
                continue;
            }
            sb.append(out.charAt(j2));
            i = i2 + 1;
            j = j2 + 1;
            first = false;
        }
    }

    /**
     * The end of what {@link LongText} adds at {@code k} where it divides a string or a comment, or -1.
     */
    private static int added(String out, int k) {
        if (out.startsWith("//", k)) return k + 2;
        if (out.charAt(k) != '"') return -1;
        int plus = skipSpace(out, k + 1);
        if (!out.startsWith("+", plus)) return -1;
        int next = skipSpace(out, plus + 1);
        return out.startsWith("\"", next) ? next + 1 : -1;
    }

    /**
     * The output's gap, with the blank lines of the input's gap put back, up to {@code max}.
     */
    static String gap(String in, String out, int max, String nl) {
        int lineBreaksOut = count(out), lineBreaksIn = count(in);
        if (lineBreaksOut == 0 || lineBreaksIn <= lineBreaksOut) return out;
        int want = Math.min(lineBreaksIn, max + 1);
        if (want <= lineBreaksOut) return out;
        String indent = out.substring(out.lastIndexOf('\n') + 1);
        return nl.repeat(want) + indent;
    }

    private static int count(String s) {
        int n = 0;
        for (int k = 0; k < s.length(); k++)
            if (s.charAt(k) == '\n') n++;
        return n;
    }

    private static int skipSpace(String s, int k) {
        while (k < s.length() && Character.isWhitespace(s.charAt(k))) k++;
        return k;
    }
}
