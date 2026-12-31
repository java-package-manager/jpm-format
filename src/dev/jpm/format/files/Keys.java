package dev.jpm.format.files;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Keys that a JSON object, a YAML mapping, a TOML table or a {@code .properties} file has twice. Only what is certain:
 * a file the scanner does not follow all of (a YAML flow mapping over several lines, a complex key, a tab in an
 * indent; a TOML key that a dotted key or a table header also defines) reports nothing, or nothing for that part.
 */
public final class Keys {
    /**
     * A key the same mapping has before it: where it is and its name.
     */
    public record Duplicate(int start, int end, String key) {
    }

    private Keys() {
    }

    /**
     * True for the files {@link #duplicates} reads.
     */
    public static boolean applies(String path) {
        return type(path) != null;
    }

    private static String type(String path) {
        int dot = path.lastIndexOf('.');
        String ext = dot < 0 ? "" : path.substring(dot + 1);
        return switch (ext) {
            case "json", "jsonc" -> "json";
            case "yml", "yaml" -> "yaml";
            case "toml" -> "toml";
            case "properties" -> "properties";
            default -> null;
        };
    }

    /**
     * The duplicate keys of {@code text}, a file at {@code path}.
     */
    public static List<Duplicate> duplicates(String path, String text) {
        String type = type(path);
        if (type == null) return List.of();
        return switch (type) {
            case "json" -> JsonFormat.duplicateKeys(text);
            case "yaml" -> yaml(text);
            case "toml" -> toml(text);
            default -> properties(text);
        };
    }

    /**
     * Line starts of {@code text}, and the text of each line without its line end.
     */
    private static List<int[]> lines(String text) {
        List<int[]> out = new ArrayList<>();
        int start = 0;
        while (start <= text.length()) {
            int nl = text.indexOf('\n', start);
            int end = nl < 0 ? text.length() : nl;
            int content = end > start && text.charAt(end - 1) == '\r' ? end - 1 : end;
            out.add(new int[]{start, content});
            if (nl < 0) break;
            start = nl + 1;
        }
        return out;
    }

    private static final Pattern YAML_KEY = Pattern.compile(
            "(\"(?:[^\"\\\\]|\\\\.)*\"|'(?:[^']|'')*'|[^\\s#\\[\\]{},&*!|>'\"%@`?:\\-][^#]*?|-[^\\s#][^#]*?)[ "
                    + "\\t]*:(?=[ \\t]|$)"
    );

    /**
     * The keys a YAML block mapping has twice. A mapping is the keys at one column under the same parent; each
     * sequence item ({@code - }) starts a new one, and so does each document ({@code ---}). Block scalars ({@code |},
     * {@code >}) are skipped by their indent. The merge key {@code <<} may repeat. Anything else that is not a key, a
     * sequence item, a comment or a blank line ends the scan.
     */
    static List<Duplicate> yaml(String text) {
        List<Duplicate> out = new ArrayList<>();
        Deque<Map.Entry<Integer, Set<String>>> scopes = new ArrayDeque<>();
        int blockIndent = -1;
        int scalarColumn = -1;
        for (int[] line : lines(text)) {
            String l = text.substring(line[0], line[1]);
            int indent = 0;
            while (indent < l.length() && l.charAt(indent) == ' ') indent++;
            String rest = l.substring(indent);
            if (blockIndent >= 0) {
                if (rest.isEmpty() || indent > blockIndent) continue;
                blockIndent = -1;
            }
            if (rest.isEmpty() || rest.startsWith("#")) continue;
            if (rest.startsWith("\t") || scalarColumn >= 0 && indent > scalarColumn) return out;
            scalarColumn = -1;
            if (indent == 0 && (rest.startsWith("---") || rest.startsWith("..."))) {
                scopes.clear();
                String after = rest.substring(3).strip();
                if (!after.isEmpty() && !after.startsWith("#")) return out;
                continue;
            }
            if (indent == 0 && rest.startsWith("%")) continue;
            int column = indent;
            boolean item = false;
            while (rest.startsWith("- ") || rest.equals("-")) {
                item = true;
                int skip = 1;
                while (skip < rest.length() && rest.charAt(skip) == ' ') skip++;
                column += skip;
                rest = rest.substring(skip);
            }
            if (item) {
                while (!scopes.isEmpty() && scopes.peek().getKey() >= column) scopes.pop();
                if (rest.isEmpty() || rest.startsWith("#")) continue;
            }
            Matcher m = YAML_KEY.matcher(rest);
            if (!m.lookingAt()) {
                if (!item || !scalar(rest)) return out;
                scalarColumn = indent;
                continue;
            }
            String raw = m.group(1).strip();
            String value = rest.substring(m.end()).strip();
            if (!value.isEmpty() && !value.startsWith("#") && !closedOnTheLine(value)) return out;
            while (!scopes.isEmpty() && scopes.peek().getKey() > column) scopes.pop();
            if (scopes.isEmpty() || scopes.peek().getKey() < column) scopes.push(Map.entry(column, new HashSet<>()));
            String key = unquote(raw);
            if (!key.equals("<<") && !scopes.peek().getValue().add(key)) {
                int at = line[0] + column + m.start(1);
                out.add(new Duplicate(at, at + raw.length(), key));
            }
            if (value.startsWith("|") || value.startsWith(">")) blockIndent = column;
            else if (!value.isEmpty() && !value.startsWith("#") && !nodeProperties(value)) scalarColumn = column;
        }
        return out;
    }

    /**
     * True if a sequence item's value is a scalar or flow collection that ends on its line.
     */
    private static boolean scalar(String value) {
        return !value.startsWith("?") && closedOnTheLine(value);
    }

    /**
     * True if a value ends on its line: quotes and flow brackets are closed, or it is a block scalar's header.
     */
    private static boolean closedOnTheLine(String value) {
        if (value.startsWith("|") || value.startsWith(">")) return true;
        if (value.startsWith("&") || value.startsWith("!")) {
            int space = value.indexOf(' ');
            return space < 0 || closedOnTheLine(value.substring(space).strip());
        }
        int depth = 0;
        char quote = 0;
        for (int k = 0; k < value.length(); k++) {
            char c = value.charAt(k);
            if (quote != 0) {
                if (c == '\\' && quote == '"') k++;
                else if (c == quote) quote = 0;
                continue;
            }
            if ((c == '"' || c == '\'') && (k == 0 || " [{,:".indexOf(value.charAt(k - 1)) >= 0)) quote = c;
            else if (c == '[' || c == '{') depth++;
            else if (c == ']' || c == '}') depth--;
            else if (c == '#' && k > 0 && value.charAt(k - 1) == ' ') break;
        }
        return quote == 0 && depth == 0;
    }

    /**
     * True if a value is only an anchor or a tag, so that the node is on the next lines.
     */
    private static boolean nodeProperties(String value) {
        for (String part : value.split("\\s+")) {
            if (part.startsWith("#")) break;
            if (!part.startsWith("&") && !part.startsWith("!")) return false;
        }
        return true;
    }

    private static String unquote(String key) {
        if (key.length() >= 2 && key.startsWith("\"") && key.endsWith("\"")) return key.substring(1, key.length() - 1);
        if (key.length() >= 2 && key.startsWith("'") && key.endsWith("'")) {
            return key.substring(1, key.length() - 1).replace("''", "'");
        }
        return key;
    }

    private static final Pattern TOML_TABLE = Pattern.compile(
            "^[ \\t]*(\\[\\[?)[ \\t]*([^\\[\\]]+?)[ \\t]*(]]?)[ \\t]*(#.*)?$"
    );
    private static final Pattern TOML_KEY = Pattern.compile(
            "^[ \\t]*((?:[A-Za-z0-9_-]+|\"(?:[^\"\\\\]|\\\\.)*\"|'[^']*')(?:[ \\t]*\\.[ "
                    + "\\t]*(?:[A-Za-z0-9_-]+|\"(?:[^\"\\\\]|\\\\.)*\"|'[^']*'))*)[ \\t]*="
    );

    /**
     * The keys a TOML table defines twice, and the tables ({@code [a]}) a file has twice. Each array-of-tables entry
     * ({@code [[a]]}) is a table of its own. Multi-line strings and arrays are skipped. A key is compared by its dotted
     * path in its table, so {@code a.b = 1} twice is a duplicate; where a dotted key and a table header define the same
     * table, nothing is said about that table.
     */
    static List<Duplicate> toml(String text) {
        List<Duplicate> out = new ArrayList<>();
        Set<String> tables = new HashSet<>();
        Set<String> keys = new HashSet<>();
        String table = "";
        int instance = 0;
        String multiline = null;
        int depth = 0;
        for (int[] line : lines(text)) {
            String l = text.substring(line[0], line[1]);
            if (multiline != null) {
                if (l.contains(multiline)) multiline = null;
                continue;
            }
            if (depth > 0) {
                depth += brackets(l);
                continue;
            }
            String t = l.strip();
            if (t.isEmpty() || t.startsWith("#")) continue;
            Matcher h = TOML_TABLE.matcher(l);
            if (h.matches() && h.group(1).length() == h.group(3).length()) {
                String name = path(h.group(2));
                if (name == null) return out;
                if (h.group(1).equals("[[")) {
                    table = name + "#" + (++instance);
                } else {
                    table = name;
                    if (!tables.add(name)) {
                        int at = line[0] + h.start(2);
                        out.add(new Duplicate(at, at + h.group(2).length(), name));
                    }
                }
                continue;
            }
            Matcher k = TOML_KEY.matcher(l);
            if (!k.lookingAt()) return out;
            String key = path(k.group(1));
            if (key == null) return out;
            String full = table + "\u0000" + key;
            if (!keys.add(full)) {
                int at = line[0] + k.start(1);
                out.add(new Duplicate(at, at + k.group(1).length(), key));
            }
            String value = l.substring(k.end()).strip();
            for (String q : new String[]{"\"\"\"", "'''"}) {
                if (value.startsWith(q) && value.indexOf(q, 3) < 0) multiline = q;
            }
            if (multiline == null) depth = brackets(value);
            if (depth < 0) return out;
        }
        return out;
    }

    /**
     * How many more brackets a line of TOML opens than it closes, outside strings and comments.
     */
    private static int brackets(String l) {
        int depth = 0;
        char quote = 0;
        for (int k = 0; k < l.length(); k++) {
            char c = l.charAt(k);
            if (quote != 0) {
                if (c == '\\' && quote == '"') k++;
                else if (c == quote) quote = 0;
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '#') {
                break;
            } else if (c == '[' || c == '{') {
                depth++;
            } else if (c == ']' || c == '}') {
                depth--;
            }
        }
        return depth;
    }

    /**
     * A dotted TOML key with its parts unquoted and joined by {@code .}, or null if a quoted part has a dot (which the
     * join could not tell apart).
     */
    private static String path(String key) {
        List<String> parts = new ArrayList<>();
        int k = 0;
        while (k < key.length()) {
            char c = key.charAt(k);
            if (c == ' ' || c == '\t' || c == '.') {
                k++;
                continue;
            }
            int end;
            if (c == '"' || c == '\'') {
                end = k + 1;
                while (end < key.length() && key.charAt(end) != c) end += key.charAt(end) == '\\' && c == '"' ? 2 : 1;
                String part = key.substring(k + 1, Math.min(end, key.length()));
                if (part.contains(".") || part.contains("\\")) return null;
                parts.add(part);
                k = end + 1;
            } else {
                end = k;
                while (end < key.length() && " \t.".indexOf(key.charAt(end)) < 0) end++;
                parts.add(key.substring(k, end));
                k = end;
            }
        }
        return parts.isEmpty() ? null : String.join(".", parts);
    }

    /**
     * The keys a {@code .properties} file has twice; the last one wins when it is read, so each later one is reported.
     */
    static List<Duplicate> properties(String text) {
        List<Duplicate> out = new ArrayList<>();
        Map<String, Integer> seen = new HashMap<>();
        boolean continued = false;
        for (int[] line : lines(text)) {
            String l = text.substring(line[0], line[1]);
            boolean wasContinued = continued;
            continued = endsWithEscape(l);
            if (wasContinued) continue;
            int k = 0;
            while (k < l.length() && (l.charAt(k) == ' ' || l.charAt(k) == '\t' || l.charAt(k) == '\f')) k++;
            if (k >= l.length() || l.charAt(k) == '#' || l.charAt(k) == '!') {
                continued = false;
                continue;
            }
            int start = k;
            StringBuilder key = new StringBuilder();
            while (k < l.length()) {
                char c = l.charAt(k);
                if (c == '\\' && k + 1 < l.length()) {
                    key.append(l.charAt(k + 1));
                    k += 2;
                    continue;
                }
                if (c == '=' || c == ':' || c == ' ' || c == '\t' || c == '\f') break;
                key.append(c);
                k++;
            }
            if (seen.merge(key.toString(), 1, Integer::sum) > 1) {
                out.add(new Duplicate(line[0] + start, line[0] + k, key.toString()));
            }
        }
        return out;
    }

    private static boolean endsWithEscape(String l) {
        int n = 0;
        for (int k = l.length() - 1; k >= 0 && l.charAt(k) == '\\'; k--) n++;
        return n % 2 == 1;
    }
}
