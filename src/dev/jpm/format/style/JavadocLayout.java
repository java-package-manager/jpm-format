package dev.jpm.format.style;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import dev.jpm.format.Source;
import dev.jpm.format.api.Context;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Javadoc keeps its text and its lines; only the spaces after each {@code *} and around the name of a {@code @param} are set, and
 * the blank line between the description and the first block tag. Comments that do not have a {@code *} at the start of every
 * line are left as they are.
 */
public final class JavadocLayout implements StyleRule {
    public static final String ID = "JavadocLayout";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String format(Context ctx) {
        String src = ctx.source();
        String nl = Source.newline(src);
        Set<Integer> owners = owners(ctx);
        StringBuilder out = new StringBuilder(src.length() + 64);
        int i = 0, copied = 0, n = src.length();
        while (i < n) {
            char c = src.charAt(i);
            if (c == '"' || c == '\'') {
                i = skipLiteral(src, i);
            } else if (c == '/' && i + 1 < n && src.charAt(i + 1) == '/') {
                int end = markdownEnd(src, i);
                if (end > i && owners != null && owners.contains(nextCode(src, end))) {
                    out.append(src, copied, i).append(markdown(src.substring(i, end), nl));
                    copied = end;
                    i = end;
                }
                while (i < n && src.charAt(i) != '\n') i++;
            } else if (c == '/' && i + 1 < n && src.charAt(i + 1) == '*') {
                int end = src.indexOf("*/", i + 2);
                if (end < 0) break;
                end += 2;
                if (src.startsWith("/**", i)
                        && !src.startsWith("/**/", i)
                        && (owners == null || owners.contains(nextCode(src, end)))) {
                    String comment = src.substring(i, end);
                    String formatted = plain(comment, nl);
                    if (formatted != null) {
                        out.append(src, copied, i).append(formatted);
                        copied = end;
                    }
                }
                i = end;
            } else {
                i++;
            }
        }
        if (copied == 0) return src;
        return out.append(src, copied, n).toString();
    }

    /**
     * Where the declarations start whose Javadoc is formatted: the package, the module, top-level types and the
     * fields, methods and classes of the classes among them, not those of local or anonymous classes, nor
     * initializers or local variables. Null without a tree, and then every comment is formatted.
     */
    private static Set<Integer> owners(Context ctx) {
        CompilationUnitTree cu;
        try {
            cu = ctx.tree();
        } catch (RuntimeException e) {
            return null;
        }
        if (cu == null) return null;
        Set<Integer> out = new HashSet<>();
        if (cu.getPackage() != null) out.add(ctx.start(cu.getPackage()));
        if (cu.getModule() != null) out.add(ctx.start(cu.getModule()));
        for (Tree t : cu.getTypeDecls())
            if (t instanceof ClassTree c) members(ctx, c, out);
        return out;
    }

    private static void members(Context ctx, ClassTree c, Set<Integer> out) {
        out.add(ctx.start(c));
        for (Tree m : c.getMembers()) {
            if (m instanceof ClassTree inner) members(ctx, inner, out);
            else if (m instanceof MethodTree || m instanceof VariableTree) out.add(ctx.start(m));
        }
    }

    static int nextCode(String src, int i) {
        int n = src.length();
        while (i < n) {
            char c = src.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
            } else if (src.startsWith("//", i)) {
                while (i < n && src.charAt(i) != '\n') i++;
            } else if (src.startsWith("/*", i)) {
                int end = src.indexOf("*/", i + 2);
                if (end < 0) return n;
                i = end + 2;
            } else {
                return i;
            }
        }
        return n;
    }

    private static int skipLiteral(String src, int i) {
        char q = src.charAt(i);
        if (q == '"' && src.startsWith("\"\"\"", i)) {
            int end = src.indexOf("\"\"\"", i + 3);
            while (end > 0 && src.charAt(end - 1) == '\\') end = src.indexOf("\"\"\"", end + 1);
            return end < 0 ? src.length() : end + 3;
        }
        int j = i + 1;
        while (j < src.length()) {
            char c = src.charAt(j);
            if (c == '\\') {
                j += 2;
                continue;
            }
            if (c == q || c == '\n') return j + 1;
            j++;
        }
        return j;
    }

    private static int column(String src, int i) {
        int start = src.lastIndexOf('\n', i - 1) + 1;
        for (int k = start; k < i; k++)
            if (!Character.isWhitespace(src.charAt(k))) return -1;
        return i - start;
    }

    /**
     * The end of the {@code ///} comment that starts at {@code i}, the first on its line, or -1 for another comment.
     */
    private static int markdownEnd(String src, int i) {
        if (!markdownLine(src, i) || column(src, i) < 0) return -1;
        int end = i;
        while (true) {
            int eol = src.indexOf('\n', end);
            if (eol < 0) return src.length();
            int next = eol + 1;
            while (next < src.length() && (src.charAt(next) == ' ' || src.charAt(next) == '\t')) next++;
            if (!markdownLine(src, next)) return src.charAt(eol - 1) == '\r' ? eol - 1 : eol;
            end = next;
        }
    }

    private static boolean markdownLine(String src, int i) {
        return src.startsWith("///", i) && !src.startsWith("////", i);
    }

    /**
     * A Markdown comment with a blank line between its description and its first block tag.
     */
    private static String markdown(String text, String nl) {
        String[] lines = text.split("\\r?\\n", -1);
        boolean fenced = false;
        for (int k = 0; k < lines.length; k++) {
            String rest = lines[k].strip().substring(3).strip();
            if (rest.startsWith("```") || rest.startsWith("~~~")) fenced = !fenced;
            if (fenced || !rest.startsWith("@")) continue;
            if (k == 0 || lines[k - 1].strip().equals("///")) return text;
            List<String> out = new ArrayList<>(List.of(lines));
            out.add(k, lines[k].substring(0, lines[k].indexOf("///")) + "///");
            return String.join(nl, out);
        }
        return text;
    }

    /**
     * A comment that keeps its text and its lines: a space after each {@code *}, one before
     * and after the name of a {@code @param}, and a blank line between the description and the first block tag. Null if it
     * is so already.
     */
    private static String plain(String text, String nl) {
        String[] lines = text.split("\\r?\\n", -1);
        if (lines.length == 1) return null;
        List<String> out = new ArrayList<>(List.of(lines[0]));
        int pre = 0;
        boolean tagged = false, padded = false;
        for (int k = 1; k < lines.length; k++) {
            String l = lines[k], margin = l.substring(0, l.length() - l.stripLeading().length()) + "*";
            if (!l.startsWith(margin)) return null;
            String rest = l.substring(margin.length());
            if (k == lines.length - 1 && rest.startsWith("/")) {
                out.add(l);
                break;
            }
            if (pre == 0) {
                if (!rest.isEmpty() && rest.charAt(0) != ' ' && rest.charAt(0) != '*' && rest.charAt(0) != '\t')
                    rest = " " + rest;
                String line = rest.strip();
                if (line.startsWith("@") && !line.startsWith("@ ")) {
                    String single = PADDED.matcher(WIDE_TAG.matcher(line).replaceFirst("$1 ")).replaceFirst("$1 ");
                    padded = !rest.equals(" " + single);
                    rest = " " + single;
                    boolean blank = out.getLast().strip().equals("*") || out.getLast().strip().equals("/**");
                    if (!tagged && !blank) out.add(margin);
                    tagged = true;
                } else if (tagged && padded && rest.startsWith("      ")) {
                    rest = "     " + line;
                }
            }
            pre = Math.max(0, pre + preDepth(rest));
            out.add((margin + rest).stripTrailing());
        }
        return changed(text, String.join(nl, out));
    }

    private static final Pattern PADDED = Pattern.compile("^(@(?:param|throws|exception)\\s+\\S+)\\s{2,}");

    private static String changed(String text, String formatted) {
        return formatted.equals(text) ? null : formatted;
    }

    private static final Pattern WIDE_TAG = Pattern.compile("^(@\\w+)\\s{2,}");
    private static final Pattern PRE_START = Pattern.compile("<pre\\s*(\\w+\\s*=.*)?>");

    private static int preDepth(String l) {
        Matcher m = PRE_START.matcher(l);
        int open = -1;
        while (m.find()) open = m.start();
        int close = l.lastIndexOf("</pre>");
        if (open >= 0 && close < open) return 1;
        return close >= 0 && open < 0 ? -1 : 0;
    }
}
