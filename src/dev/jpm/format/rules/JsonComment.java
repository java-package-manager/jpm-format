package dev.jpm.format.rules;

import dev.jpm.format.api.Context;
import dev.jpm.format.api.Lint;
import dev.jpm.format.api.Severity;
import dev.jpm.format.files.JsonFormat;

import java.util.ArrayList;
import java.util.List;

/**
 * A comment in a {@code .json} file, which JSON does not allow: an error at any level other than off. Files that are
 * JSONC by convention ({@link TrailingComma#jsonc}), such as {@code tsconfig.json} and {@code .vscode/settings.json},
 * may have them. The engine runs it on the JSON files it formats ({@link #lint}); {@link #check} does nothing.
 */
public final class JsonComment implements Lint {
    public static final String ID = "JsonComment";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String category() {
        return "correctness";
    }

    @Override
    public Severity severity() {
        return Severity.ERROR;
    }

    @Override
    public String docs() {
        return Builtins.docs(id());
    }

    @Override
    public void check(Context ctx) {
    }

    public static boolean applies(String path) {
        return path.endsWith(".json") && !TrailingComma.jsonc(path);
    }

    /**
     * The comments of {@code text}, a JSON file.
     */
    public static List<TrailingComma.Problem> lint(String text) {
        List<TrailingComma.Problem> out = new ArrayList<>();
        for (int[] c : JsonFormat.comments(text)) {
            out.add(new TrailingComma.Problem(
                    c[0],
                    c[1] - c[0],
                    Severity.ERROR,
                    "Comment: JSON does not allow one",
                    null
            ));
        }
        return out;
    }
}
