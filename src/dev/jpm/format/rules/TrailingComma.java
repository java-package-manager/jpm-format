package dev.jpm.format.rules;

import dev.jpm.format.api.Context;
import dev.jpm.format.api.Fix;
import dev.jpm.format.api.Lint;
import dev.jpm.format.api.Severity;
import dev.jpm.format.files.JsonFormat;

import java.util.ArrayList;
import java.util.List;

/**
 * A comma after the last value of a JSON object or array. JSONC parsers accept it, so in {@code .jsonc} files (and the
 * {@code .json} files that are JSONC by convention, {@link #jsonc}) it is a warning; JSON does not, so in other
 * {@code .json} files it is always an error. The fix removes the comma and is applied by
 * {@code jpm format} by default. The engine runs it on the JSON files it formats ({@link #lint}); Java files have no
 * JSON, so {@link #check} does nothing.
 */
public final class TrailingComma implements Lint {
    public static final String ID = "TrailingComma";

    /**
     * One problem in a file that is not Java: where it is and how long, and the severity at the rule's level.
     */
    public record Problem(int offset, int length, Severity severity, String message, Fix fix) {
    }

    /**
     * Files named {@code .json} that are JSONC by convention: the tools that read them accept comments and trailing
     * commas.
     */
    static final List<String> JSONC_NAMES = List.of(
            ".devcontainer.json", ".eslintrc.json", ".babelrc.json", "turbo.json"
    );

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
        boolean strict = path.endsWith(".json") && !jsonc(path);
        Severity severity = strict ? Severity.ERROR : level;
        String message = strict ? "Trailing comma: JSON does not allow one" : "Trailing comma";
        List<Problem> out = new ArrayList<>();
        for (int at : JsonFormat.trailingCommas(text)) {
            out.add(new Problem(at, 1, severity, message, Fix.delete("Remove the trailing comma", at, at + 1)));
        }
        return out;
    }

    /**
     * True if {@code path} is JSONC: a {@code .jsonc} file, or a {@code .json} file that is JSONC by convention: the
     * files of {@code .vscode/}, {@code tsconfig*.json} and {@code jsconfig*.json}, {@code .devcontainer/devcontainer.json}
     * and {@link #JSONC_NAMES}.
     */
    public static boolean jsonc(String path) {
        if (path.endsWith(".jsonc")) return true;
        String name = path.substring(path.lastIndexOf('/') + 1);
        if (path.startsWith(".vscode/") || path.contains("/.vscode/")) return true;
        if (name.startsWith("tsconfig") || name.startsWith("jsconfig")) return true;
        if (name.equals("devcontainer.json"))
            return path.startsWith(".devcontainer/") || path.contains("/.devcontainer/");
        return JSONC_NAMES.contains(name);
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
