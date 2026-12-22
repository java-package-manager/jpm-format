package dev.jpm.format.rules;

import dev.jpm.format.Comments;
import dev.jpm.format.FileContext;
import dev.jpm.format.Source;
import dev.jpm.format.api.Context;
import dev.jpm.format.api.Formatter;

import java.time.Year;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Puts the text {@code java.licenseHeader} at the top of every file as a comment, replacing the comments before the
 * package declaration, like Spotless's licenseHeader step. {@code $YEAR} becomes the current year, but a year (or
 * range) already in a header with the same text is kept, however that is laid out.
 */
public final class LicenseHeader implements Formatter {
    private static final String YEAR = "$YEAR";

    /**
     * What a line of a comment has besides its text.
     */
    private static final Pattern MARKERS = Pattern.compile("^\\s*(/\\*+(?!/)|//+|\\*+(?!/))|\\*+/\\s*$");

    @Override
    public String id() {
        return "LicenseHeader";
    }

    @Override
    public String category() {
        return "format";
    }

    @Override
    public String docs() {
        return Builtins.docs(id());
    }

    @Override
    public String format(Context ctx) {
        FileContext fc = (FileContext) ctx;
        String header = fc.settings().licenseHeader();
        if (header == null) return ctx.source();
        String src = ctx.source();
        String nl = Source.newline(src);
        List<Comments.Comment> comments = fc.parsed().comments();
        int code = 0;
        int firstCommentEnd = -1;
        for (Comments.Comment c : comments) {
            if (!Comments.blank(src, code, c.start())) break;
            if (firstCommentEnd < 0) firstCommentEnd = c.end();
            code = c.end();
        }
        while (code < src.length() && Character.isWhitespace(src.charAt(code))) code++;
        String prefix = src.substring(0, code);
        boolean declarationFirst = src.startsWith("package", code)
                || src.startsWith("import", code)
                || src.startsWith("module", code)
                || src.startsWith("open", code);

        String existing = declarationFirst ? prefix : firstCommentEnd < 0 ? "" : src.substring(0, firstCommentEnd);
        Matcher same = matcher(header, existing);
        boolean found = same.matches();
        String want = comment(withYear(header, found ? same : null), fc.settings().lineWidth()).replace("\n", nl);
        if (declarationFirst) {
            return want + nl + (code < src.length() ? nl : "") + src.substring(code);
        }
        if (found && existing.strip().equals(want)) return src;
        return want + nl + nl + (found ? src.substring(firstCommentEnd) : src).stripLeading();
    }

    /**
     * {@code text} as a comment: on one line if it is one and fits into {@code width}, else between lines with {@code /*}
     * and its end, with the lines that are too long wrapped.
     */
    static String comment(String text, int width) {
        String line = "/* " + text + " */";
        if (text.indexOf('\n') < 0 && line.length() <= width) return line;
        StringBuilder out = new StringBuilder("/*\n");
        for (String l : text.split("\n", -1)) {
            if (l.length() <= width) {
                out.append(l.stripTrailing()).append('\n');
                continue;
            }
            int column = 0;
            for (String word : l.strip().split("\\s+")) {
                if (column > 0 && column + 1 + word.length() > width) {
                    out.append('\n');
                    column = 0;
                } else if (column > 0) {
                    out.append(' ');
                    column++;
                }
                out.append(word);
                column += word.length();
            }
            out.append('\n');
        }
        return out.append("*/").toString();
    }

    /**
     * Matches if the comments {@code existing} say what {@code header} does, whatever their form and line breaks; its groups
     * are the years.
     */
    private static Matcher matcher(String header, String existing) {
        String[] parts = words(header).split(Pattern.quote(YEAR), -1);
        StringBuilder re = new StringBuilder();
        for (int k = 0; k < parts.length; k++) {
            if (k > 0) re.append("(\\d{4}(?:\\s*-\\s*\\d{4})?)");
            re.append(Pattern.quote(parts[k]));
        }
        return Pattern.compile(re.toString()).matcher(words(existing));
    }

    /**
     * {@code text} on one line, without what makes it a comment.
     */
    private static String words(String text) {
        return text.lines()
                .map(l -> MARKERS.matcher(l).replaceAll("").strip())
                .collect(Collectors.joining(" "))
                .replaceAll("\\s+", " ")
                .strip();
    }

    /**
     * {@code header} with {@code $YEAR} filled in: with the years {@code same} found, unless it is null, else this one.
     */
    private static String withYear(String header, Matcher same) {
        String out = header;
        for (int k = 1; same != null && k <= same.groupCount(); k++)
            out = out.replaceFirst(Pattern.quote(YEAR), same.group(k));
        return out.replace(YEAR, String.valueOf(Year.now().getValue()));
    }
}
