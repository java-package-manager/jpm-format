package dev.jpm.format.style;

import java.util.List;
import java.util.regex.Pattern;

/**
 * The text of the {@code jpm} style's comments (ADR 0012), after the layout: a {@code //} comment on a line of its own that
 * ends past the line width continues on the next line, and a {@code //} is followed by a space.
 *
 * <p>Comments that tools read ({@code //noinspection}, {@code //$NON-NLS-1$}, JBang's {@code //DEPS}), Javadoc and block
 * comments stay as written, and so do strings, however long they are.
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

    private LongText() {
    }

    /**
     * {@code text}, laid out code, with its comments adjusted.
     */
    static String format(String text, int width) {
        if (text.indexOf('\r') >= 0) return format(text.replace("\r", ""), width).replace("\n", "\r\n");
        List<Tokens.Token> toks = Tokens.scan(text);
        StringBuilder out = new StringBuilder(text.length() + 256);
        int copied = 0;
        for (Tokens.Token t : toks) {
            String now = t.kind() == Tokens.Kind.LINE_COMMENT ? comment(text, t, width) : null;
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
}
