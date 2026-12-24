package dev.jpm.format;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * An <a href="https://editorconfig.org">{@code .editorconfig}</a> file. What it says about indents and line widths applies
 * where jpm-format's own config sets nothing (ADR 0013): {@code indent_style}, {@code indent_size}, {@code tab_width},
 * {@code max_line_length}, IntelliJ's {@code ij_continuation_indent_size} and shfmt's {@code binary_next_line},
 * {@code switch_case_indent} and {@code space_redirects}. Other properties, and values that are not valid, are ignored.
 *
 * @param dir  the folder of the file, which its patterns are relative to
 * @param root true if the files in the folders above do not apply
 */
record EditorConfig(Path dir, boolean root, List<Section> sections) {
    static final String FILE = ".editorconfig";

    /**
     * A {@code [pattern]} and the properties under it; {@code files} is null for a pattern that is not valid.
     */
    record Section(Pattern files, Map<String, String> properties) {
    }

    static EditorConfig parse(Path dir, String text) {
        boolean root = false;
        List<Section> sections = new ArrayList<>();
        for (String raw : text.split("\\R")) {
            String line = raw.strip();
            if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) continue;
            if (line.startsWith("[") && line.endsWith("]")) {
                sections.add(new Section(pattern(line.substring(1, line.length() - 1)), new LinkedHashMap<>()));
                continue;
            }
            int eq = line.indexOf('=');
            if (eq < 0) continue;
            String key = line.substring(0, eq).strip().toLowerCase(Locale.ROOT);
            String value = line.substring(eq + 1).strip().toLowerCase(Locale.ROOT);
            if (!sections.isEmpty()) sections.getLast().properties().put(key, value);
            else if (key.equals("root")) root = value.equals("true");
        }
        return new EditorConfig(dir, root, sections);
    }

    /**
     * What {@code files}, the innermost last, say about {@code file}, by the names of jpm-format's own settings.
     */
    static Map<String, Object> settings(List<EditorConfig> files, Path file) {
        Map<String, String> p = new LinkedHashMap<>();
        for (EditorConfig f : files) {
            if (!file.startsWith(f.dir)) continue;
            if (f.root) p.clear();
            String rel = f.dir.relativize(file).toString().replace('\\', '/');
            for (Section s : f.sections) {
                if (s.files != null && s.files.matcher(rel).matches()) p.putAll(s.properties);
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        String style = p.get("indent_style"), size = p.get("indent_size");
        if ("tab".equals(style) || "space".equals(style)) out.put("useTabs", style.equals("tab"));
        if (size == null || size.equals("tab")) size = p.get("tab_width");
        number(out, "indentWidth", size, 1, 16);
        number(out, "continuationIndentWidth", p.get("ij_continuation_indent_size"), 1, 32);
        number(out, "lineWidth", p.get("max_line_length"), 20, 1000);
        flag(out, "binaryNextLine", p.get("binary_next_line"));
        flag(out, "caseIndent", p.get("switch_case_indent"));
        flag(out, "spaceRedirects", p.get("space_redirects"));
        return out;
    }

    private static void number(Map<String, Object> out, String key, String value, int min, int max) {
        if (value == null || !value.matches("\\d{1,4}")) return;
        long n = Long.parseLong(value);
        if (n >= min && n <= max) out.put(key, n);
    }

    private static void flag(Map<String, Object> out, String key, String value) {
        if ("true".equals(value) || "false".equals(value)) out.put(key, value.equals("true"));
    }

    /**
     * The regular expression of a pattern: {@code *} is any text without a {@code /}, {@code **} any text, {@code ?} one
     * character, {@code [abc]} and {@code [!abc]} one of or none of them, {@code {a,b}} either and {@code {1..9}} a number
     * between. One without a {@code /} matches files in every folder.
     */
    private static Pattern pattern(String glob) {
        StringBuilder out = new StringBuilder();
        int slash = glob.indexOf('/');
        if (slash < 0) out.append("(?:.*/)?");
        int depth = 0;
        for (int i = slash == 0 ? 1 : 0; i < glob.length(); i++) {
            char c = glob.charAt(i);
            switch (c) {
                case '\\' -> {
                    if (++i < glob.length()) out.append(Pattern.quote(glob.substring(i, i + 1)));
                }
                case '*' -> {
                    boolean any = i + 1 < glob.length() && glob.charAt(i + 1) == '*';
                    if (any && glob.startsWith("**/", i)) {
                        out.append("(?:.*/)?");
                        i += 2;
                    } else {
                        out.append(any ? ".*" : "[^/]*");
                        if (any) i++;
                    }
                }
                case '?' -> out.append("[^/]");
                case '[' -> {
                    int end = glob.indexOf(']', i + 1);
                    if (end < 0) out.append("\\[");
                    else {
                        String in = glob.substring(i + 1, end);
                        boolean not = in.startsWith("!");
                        out.append(not ? "[^" : "[")
                                .append((not ? in.substring(1) : in).replaceAll("[\\\\\\[&^]", "\\\\$0"))
                                .append(']');
                        i = end;
                    }
                }
                case '{' -> {
                    int end = glob.indexOf('}', i);
                    String in = end < 0 ? "" : glob.substring(i + 1, end);
                    if (in.matches("-?\\d{1,9}\\.\\.-?\\d{1,9}")) {
                        out.append(range(in));
                        i = end;
                    } else if (end < 0 || !in.contains(",") && !in.contains("{")) out.append("\\{");
                    else {
                        out.append("(?:");
                        depth++;
                    }
                }
                case '}' -> {
                    out.append(depth > 0 ? ")" : "\\}");
                    if (depth > 0) depth--;
                }
                case ',' -> out.append(depth > 0 ? "|" : ",");
                default -> out.append(Pattern.quote(String.valueOf(c)));
            }
        }
        try {
            return Pattern.compile(out.toString());
        } catch (PatternSyntaxException e) {
            return null;
        }
    }

    private static String range(String in) {
        int dots = in.indexOf("..");
        long a = Long.parseLong(in.substring(0, dots)), b = Long.parseLong(in.substring(dots + 2));
        long from = Math.min(a, b), to = Math.min(Math.max(a, b), from + 1000);
        StringBuilder out = new StringBuilder("(?:");
        for (long n = from; n <= to; n++) out.append(n == from ? "" : "|").append(n);
        return out.append(')').toString();
    }
}
