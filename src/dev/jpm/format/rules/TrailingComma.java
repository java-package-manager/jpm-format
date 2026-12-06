package dev.jpm.format.rules;

import dev.jpm.format.api.Context;
import dev.jpm.format.api.Fix;
import dev.jpm.format.api.Lint;
import dev.jpm.format.api.Severity;
import dev.jpm.format.files.JsonFormat;

import java.util.ArrayList;
import java.util.List;

/**
 * A comma after the last value of a JSON object or array. JSONC parsers accept it, so in {@code .jsonc} files it is a
 * warning; JSON does not, so in {@code .json} files it is always an error. The fix removes the comma and is applied by
 * {@code jpm format} by default. The engine runs it on the JSON files it formats ({@link #lint}); Java files have no
 * JSON, so {@link #check} does nothing.
 */
public final class TrailingComma implements Lint {
    public static final String ID = "TrailingComma";

    /**
     * One trailing comma: where it is, and the severity at the rule's level.
     */
    public record Problem(int offset, Severity severity, String message, Fix fix) {
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String category() {
        return "style";
    }

    @Override
    public String docs() {
        return Builtins.docs(id());
    }

    @Override
    public void check(Context ctx) {
    }

    /**
     * True for the files the rule looks at: {@code .json} and {@code .jsonc}.
     */
    public static boolean applies(String path) {
        return path.endsWith(".json") || path.endsWith(".jsonc");
    }

    /**
     * The trailing commas of {@code text}, a file at {@code path}, with the rule at {@code level}.
     */
    public static List<Problem> lint(String path, String text, Severity level) {
        boolean strict = path.endsWith(".json");
        Severity severity = strict ? Severity.ERROR : level;
        String message = strict ? "Trailing comma: JSON does not allow one" : "Trailing comma";
        List<Problem> out = new ArrayList<>();
        for (int at : JsonFormat.trailingCommas(text)) {
            out.add(new Problem(at, severity, message, Fix.delete("Remove the trailing comma", at, at + 1)));
        }
        return out;
    }

    /**
     * {@code text} without its trailing commas.
     */
    public static String remove(String text) {
        List<Fix.Edit> edits = new ArrayList<>();
        for (int at : JsonFormat.trailingCommas(text)) edits.add(new Fix.Edit(at, at + 1, ""));
        return edits.isEmpty() ? text : Fix.apply(text, edits);
    }
}
