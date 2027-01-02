package dev.jpm.format.style;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import dev.jpm.format.Source;
import dev.jpm.format.api.Context;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Javadoc keeps its text and its line breaks. One space goes after each {@code *}, one blank line between the description and the
 * first block tag and none between tags, which are sorted; the descriptions of the {@code @param} tags start in one column, and so
 * do those of the {@code @throws} tags; paragraphs are separated by a {@code <p>}. Comments that do not have a {@code *} at the
 * start of every line are left as they are, and so is code in them.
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
                    String formatted = javadoc(comment, nl);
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
     * The comment {@code text} formatted, or null if it stays as it is: because it is so already, or because it has lines
     * that do not start with a {@code *}.
     */
    private static String javadoc(String text, String nl) {
        String[] lines = text.split("\\r?\\n", -1);
        if (lines.length == 1) return changed(text, spaced(LINK, text));
        String second = lines[1], margin = second.substring(0, second.length() - second.stripLeading().length());
        String first = lines[0].substring(3), last = lines[lines.length - 1].strip();
        if (first.startsWith("*")) return null;
        boolean ends = last.equals("*/") || last.equals("**/");
        if (!ends && last.endsWith("**/")) return null;
        List<String> raw = new ArrayList<>();
        if (!first.isBlank()) raw.add(" " + first.strip());
        for (int k = 1; k < lines.length; k++) {
            String l = lines[k].strip();
            if (!l.startsWith("*")) return null;
            if (k < lines.length - 1) raw.add(l.substring(1));
            else if (!ends) raw.add(l.substring(1, l.length() - 2).stripTrailing());
        }
        List<String> body = body(raw);
        if (body.stream().allMatch(String::isBlank)) return null;
        StringBuilder out = new StringBuilder("/**");
        for (String l : body) {
            out.append(nl).append(margin).append("*");
            if (!l.isEmpty()) out.append(l.charAt(0) == TIGHT ? l.substring(1) : " " + l);
        }
        out.append(nl).append(margin).append(ends ? last : "*/");
        return changed(text, out.toString());
    }

    /**
     * The lines of a comment, from what comes after the {@code *} of each.
     */
    private static List<String> body(List<String> raw) {
        List<String> description = new ArrayList<>(), end = new ArrayList<>();
        List<List<String>> tags = new ArrayList<>();
        Code code = new Code();
        for (String r : raw) {
            boolean tight = code.kept() && !r.isEmpty() && !r.contains("</pre>");
            String l = r.startsWith(" ") ? r.substring(1) : tight ? TIGHT + r : r;
            if (!code.open() && BLOCK_TAG.matcher(l.strip()).lookingAt()) {
                l = WIDE_TAG.matcher(l.strip()).replaceFirst("$1 ");
                tags.add(new ArrayList<>());
            }
            (tags.isEmpty() ? description : tags.getLast()).add(l);
            code.read(l);
        }
        List<String> tail = tags.isEmpty() ? description : tags.getLast();
        while (!tail.isEmpty() && tail.getLast().isBlank()) end.add(tail.removeLast());
        indents(description, 0);
        paragraphs(description);
        references(description);
        for (List<String> tag : tags) {
            while (tag.getLast().isBlank()) tag.removeLast();
            if (tag.getFirst().startsWith("@exception ")) tag.set(0, "@throws " + tag.getFirst().substring(11));
            join(tag);
            indents(tag, 1);
            paragraphs(tag);
            references(tag);
        }
        tags.sort(Comparator.comparingInt(t -> rank(t.getFirst())));
        align(tags, "param");
        align(tags, "throws");
        if (!tags.isEmpty() && !description.stream().allMatch(String::isBlank)) {
            while (description.getLast().isBlank()) description.removeLast();
            description.add("");
        }
        List<String> out = new ArrayList<>(description);
        tags.forEach(out::addAll);
        out.addAll(end);
        return out;
    }

    private static int rank(String tag) {
        int space = tag.indexOf(' ');
        return switch (space < 0 ? tag : tag.substring(0, space)) {
            case "@param" -> 0;
            case "@return" -> 1;
            case "@throws" -> 2;
            case "@see" -> 4;
            case "@since" -> 5;
            case "@deprecated" -> 6;
            default -> 3;
        };
    }

    /**
     * Moves a description that starts on a line after its tag up to it, also over empty lines between them.
     */
    private static void join(List<String> tag) {
        Matcher named = NAMED.matcher(tag.getFirst());
        boolean empty = named.matches() ? named.group(3) == null : tag.getFirst().indexOf(' ') < 0;
        if (!empty || tag.size() < 2) return;
        int text = 1;
        while (text < tag.size() - 1 && tag.get(text).isBlank()) text++;
        String next = tag.get(text).strip();
        if (next.isEmpty()
                || text > 1 && next.startsWith("<")
                || LIST.matcher(next).find()
                || PRE_START.matcher(next).find()
                || next.startsWith("{@snippet"))
            return;
        tag.set(0, tag.getFirst().stripTrailing() + " " + next);
        tag.subList(1, text + 1).clear();
    }

    /**
     * Starts the descriptions of the tags {@code name} in one column, after the longest name, and the lines that go on with
     * them, too, unless there is code among them.
     */
    private static void align(List<List<String>> tags, String name) {
        int column = 0;
        for (List<String> tag : tags) {
            Matcher m = NAMED.matcher(tag.getFirst());
            if (m.matches() && m.group(2).equals(name)) column = Math.max(column, m.group(1).length() + 1);
        }
        for (List<String> tag : tags) {
            Matcher m = NAMED.matcher(tag.getFirst());
            if (!m.matches() || !m.group(2).equals(name)) continue;
            String head = m.group(1);
            if (m.group(3) != null) tag.set(0, head + " ".repeat(column - head.length()) + m.group(3));
            if (tag.stream().anyMatch(l -> PRE_START.matcher(l).find() || l.contains("{@snippet"))) continue;
            for (int k = 1; k < tag.size(); k++)
                if (!tag.get(k).isEmpty()) tag.set(k, " ".repeat(column) + tag.get(k));
        }
    }

    /**
     * Takes the indentation of the lines from {@code from} on away, but not that of code; the lines from a list or a table on
     * keep theirs to each other.
     */
    private static void indents(List<String> lines, int from) {
        Code code = new Code();
        int list = lines.size(), least = Integer.MAX_VALUE;
        for (int k = 0; k < lines.size(); k++) {
            String l = lines.get(k);
            Matcher named = NAMED.matcher(l);
            String text = k >= from
                    ? l.strip()
                    : named.matches() && named.group(3) != null ? named.group(3) : l.substring(l.indexOf(' ') + 1);
            if (!code.open() && LIST.matcher(text).find()) list = Math.min(list, Math.max(k, from));
            if (k >= from && k >= list && !l.isBlank()) least = Math.min(least, l.length() - l.stripLeading().length());
            if (k >= from && k < list && (!code.kept() || l.isBlank())) lines.set(k, l.strip());
            code.read(l);
        }
        for (int k = list; k < lines.size(); k++) {
            String l = lines.get(k);
            lines.set(k, l.isBlank() ? "" : l.substring(least).stripTrailing());
        }
    }

    /**
     * Writes a {@code <p>} on the empty lines between two paragraphs.
     */
    private static void paragraphs(List<String> lines) {
        Code code = new Code();
        String before = "";
        for (int k = 0; k < lines.size(); k++) {
            String l = lines.get(k);
            if (!code.open()) {
                String next = k + 1 < lines.size() ? lines.get(k + 1).strip() : "";
                if (l.equalsIgnoreCase("<p>")
                        || l.isEmpty()
                                && !before.isEmpty()
                                && !before.equals("<p>")
                                && !next.isEmpty()
                                && !next.startsWith("<")) {
                    l = "<p>";
                    lines.set(k, l);
                }
            }
            if (!l.isBlank()) before = l;
            code.read(l);
        }
    }

    /**
     * Puts a space after the commas between the parameter types of a method that is linked to.
     */
    private static void references(List<String> lines) {
        Code code = new Code();
        boolean link = false;
        for (int k = 0; k < lines.size(); k++) {
            String l = lines.get(k);
            if (!code.open()) lines.set(k, spaced(SEE, spaced(LINK, link ? spaced(LINKED, l) : l)));
            link = OPEN_LINK.matcher(l).find();
            code.read(l);
        }
    }

    private static String spaced(Pattern p, String l) {
        return p.matcher(l).replaceAll(
                m -> Matcher.quoteReplacement(m.group(1) + m.group(2).replaceAll(",\\s*", ", ") + m.group(3))
        );
    }

    private static String changed(String text, String formatted) {
        return formatted.equals(text) ? null : formatted;
    }

    /**
     * Whether the next line of a comment starts in a {@code <pre>}, or in an inline tag of code that is still open: such lines
     * stay as they are, and an {@code @} in them does not start a block tag.
     */
    private static final class Code {
        private boolean pre;
        private int braces;
        private boolean snippet;

        boolean open() {
            return pre || braces > 0;
        }

        /**
         * Whether the indentation of the next line means something, too, which it does not in a {@code {@code}} tag.
         */
        boolean kept() {
            return pre || braces > 0 && snippet;
        }

        void read(String line) {
            Matcher m = PRE_START.matcher(line);
            int start = -1;
            while (m.find()) start = m.start();
            int end = line.lastIndexOf("</pre>");
            if (end >= 0 && end > start) {
                pre = false;
                braces = 0;
                return;
            }
            if (start >= 0) pre = true;
            Matcher inline = INLINE_CODE.matcher(line);
            int at = braces > 0 ? 0 : -1;
            while (true) {
                if (at < 0) {
                    if (!inline.find()) return;
                    at = inline.start();
                    snippet = inline.group().equals("{@snippet");
                }
                for (; at < line.length(); at++) {
                    if (line.charAt(at) == '{') braces++;
                    else if (line.charAt(at) == '}' && --braces == 0) break;
                }
                if (at >= line.length()) return;
                inline.region(at, line.length());
                at = -1;
            }
        }
    }

    /**
     * Marks a line of code that had no space after its {@code *}.
     */
    private static final char TIGHT = '\0';
    private static final Pattern BLOCK_TAG = Pattern.compile("@\\w");
    private static final Pattern WIDE_TAG = Pattern.compile("^(@\\w+)\\s{2,}");
    /**
     * A tag with a name, and its description.
     */
    private static final Pattern NAMED = Pattern.compile("(@(param|throws)\\s+\\S+)(?:\\s+(.*))?");
    private static final Pattern LIST = Pattern.compile("^<(?:table|ol|ul|div|dl)[\\s>/]");
    private static final Pattern PRE_START = Pattern.compile("<pre\\s*(\\w+\\s*=.*)?>");
    private static final Pattern INLINE_CODE = Pattern.compile("\\{@(?:snippet|code|literal)\\b");
    private static final Pattern LINK = Pattern.compile("(\\{@link(?:plain)?\\s+[^}\\s(]*\\()([^)}]*)(\\))");
    /**
     * A tag at the end of a line whose method is on the next, and that method.
     */
    private static final Pattern OPEN_LINK = Pattern.compile("\\{@link(?:plain)?$");
    private static final Pattern LINKED = Pattern.compile("^([^}\\s(]*\\()([^)}]*)(\\))");
    private static final Pattern SEE = Pattern.compile("^(@see\\s+[^\\s(\"<]*\\()([^)]*)(\\))");
}
