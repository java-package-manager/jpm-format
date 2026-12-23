package dev.jpm.format.style;

import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The text of the {@code jpm} style's comments and strings (ADR 0012), after the layout: a string or a {@code //} comment on
 * a line of its own that ends past the line width continues on the next line, and a {@code //} is followed by a space.
 *
 * <p>A string is divided after a space, into parts with a {@code +} between them, which javac puts together again. As
 * written stay: comments that tools read ({@code //noinspection}, {@code //$NON-NLS-1$}, JBang's {@code //DEPS}), strings
 * whose method is called, and Javadoc and block comments.
 */
final class LongText {
    /**
     * Comments that are not text, but read by a tool.
     */
    private static final Pattern DIRECTIVE = Pattern.compile(
            "/.*|\\s*(?:noinspection|region|endregion|language=|jpm-ignore|@formatter|<editor-fold|</editor-fold|\\$|CHECKSTYLE|"
                    + "NOSONAR|NOPMD|spotless:|sonar\\.).*|(?:DEPS|REPOS|JAVA|KOTLIN|GROOVY|SOURCES|FILES|MAIN|MODULE|GAV|DESCRIPTION|"
                    + "PREVIEW|MANIFEST|JAVAAGENT|CDS|NOINTEGRATIONS|[A-Z]+_OPTIONS)\\b.*",
            Pattern.DOTALL
    );
    /**
     * What a line of a drawing or a heading starts with, which stays as it is.
     */
    private static final String SEPARATORS = "/-=*#+_~!";
    private static final Set<String> BEFORE = Set.of("+", "(", ",", "=", "->", "?", ":");
    private static final Set<String> AFTER = Set.of("+", ")", ",", ";", ":", "}");

    private LongText() {
    }

    /**
     * {@code text}, laid out code, with its comments and long strings adjusted.
     */
    static String format(String text, int width, int continuation) {
        if (text.indexOf('\r') >= 0) return format(text.replace("\r", ""), width, continuation).replace("\n", "\r\n");
        List<Tokens.Token> toks = Tokens.scan(text);
        StringBuilder out = new StringBuilder(text.length() + 256);
        int copied = 0;
        for (int i = 0; i < toks.size(); i++) {
            Tokens.Token t = toks.get(i);
            String now = switch (t.kind()) {
                case LINE_COMMENT -> comment(text, t, width);
                case STRING -> string(text, toks, i, width, continuation);
                default -> null;
            };
            if (now == null) continue;
            out.append(text, copied, t.start()).append(now);
            copied = t.end();
        }
        return copied == 0 ? text : out.append(text, copied, text.length()).toString();
    }

    private static String comment(String text, Tokens.Token t, int width) {
        String s = t.text().substring(2);
        if (s.isEmpty() || DIRECTIVE.matcher(s).matches()) return null;
        String spaced = SEPARATORS.indexOf(s.charAt(0)) < 0 && !Character.isWhitespace(s.charAt(0)) ? " " + s : s;
        int line = text.lastIndexOf('\n', t.start() - 1) + 1, column = t.start() - line;
        boolean alone = text.substring(line, t.start()).isBlank();
        if (!alone || !spaced.startsWith(" ") || column + 2 + spaced.length() <= width) {
            return spaced.equals(s) ? null : "//" + spaced;
        }
        String indent = text.substring(line, t.start());
        int text0 = 0;
        while (text0 < spaced.length() && spaced.charAt(text0) == ' ') text0++;
        String margin = "//" + spaced.substring(0, text0), rest = spaced.substring(text0).stripTrailing();
        int room = width - column - margin.length();
        StringBuilder out = new StringBuilder();
        while (rest.length() > room) {
            int at = rest.lastIndexOf(' ', Math.max(0, room));
            if (at <= 0) at = rest.indexOf(' ');
            if (at <= 0) break;
            out.append(margin).append(rest.substring(0, at).stripTrailing()).append('\n').append(indent);
            rest = rest.substring(at).stripLeading();
        }
        return out.append(margin).append(rest).toString();
    }

    private static String string(String text, List<Tokens.Token> toks, int i, int width, int continuation) {
        Tokens.Token t = toks.get(i);
        if (i == 0 || i + 1 >= toks.size()) return null;
        int line = text.lastIndexOf('\n', t.start()) + 1, column = t.start() - line;
        if (column + t.text().length() <= width - 2) {
            int end = text.indexOf('\n', t.end());
            if ((end < 0 ? text.length() : end) - line <= width) return null;
        }
        Tokens.Token before = toks.get(i - 1), after = toks.get(i + 1);
        if (!BEFORE.contains(before.text()) || !AFTER.contains(after.text())) return null;
        int tail = tail(text, toks, i);
        if (tail < 0) return null;
        String rest = t.text().substring(1, t.text().length() - 1);
        if (column + rest.length() + 2 + tail <= width) return null;
        int indent = 0;
        while (text.charAt(line + indent) == ' ') indent++;
        boolean continued = before.op("+") && before.start() == line + indent;
        String next = "\n" + " ".repeat(continued ? indent : indent + continuation) + "+ ";
        int room = width - column - 2;
        StringBuilder out = new StringBuilder();
        while (rest.length() + tail > room) {
            int at = rest.lastIndexOf(' ', Math.max(0, Math.min(room, rest.length() - 1) - 1));
            if (at <= 0) at = rest.indexOf(' ');
            if (at <= 0 || at == rest.length() - 1) break;
            out.append('"').append(rest, 0, at + 1).append('"').append(next);
            rest = rest.substring(at + 1);
            room = width - (next.length() - 1) - 2;
        }
        return out.isEmpty() ? null : out.append('"').append(rest).append('"').toString();
    }

    /**
     * How many characters after the string stay on its line, or -1 if a comment is among them.
     */
    private static int tail(String text, List<Tokens.Token> toks, int i) {
        int from = toks.get(i).end(), end = text.indexOf('\n', from);
        if (end < 0) end = text.length();
        for (int k = i + 1; k < toks.size() && toks.get(k).start() < end; k++) {
            if (toks.get(k).comment()) return -1;
            if (toks.get(k).op("+")) return toks.get(k).start() - 1 - from;
        }
        return end - from;
    }
}
