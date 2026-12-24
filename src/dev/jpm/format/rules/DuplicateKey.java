package dev.jpm.format.rules;

import dev.jpm.format.api.Context;
import dev.jpm.format.api.Lint;
import dev.jpm.format.api.Severity;
import dev.jpm.format.files.Keys;

import java.util.ArrayList;
import java.util.List;

/**
 * A key that a JSON object, a YAML mapping, a TOML table or a {@code .properties} file has twice: readers keep one of
 * the values, often the last, so the other is lost. TOML forbids it, so in {@code .toml} files it is always an error;
 * elsewhere a warning by default. Only what {@link Keys} is certain of. The engine runs it on the files it formats
 * ({@link #lint}); {@link #check} does nothing, as Java files have none of these keys.
 */
public final class DuplicateKey implements Lint {
    public static final String ID = "DuplicateKey";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String category() {
        return "correctness";
    }

    @Override
    public String docs() {
        return Builtins.docs(id());
    }

    @Override
    public void check(Context ctx) {
    }

    public static boolean applies(String path) {
        return Keys.applies(path);
    }

    /**
     * The duplicate keys of {@code text}, a file at {@code path}, with the rule at {@code level}.
     */
    public static List<TrailingComma.Problem> lint(String path, String text, Severity level) {
        Severity severity = path.endsWith(".toml") ? Severity.ERROR : level;
        List<TrailingComma.Problem> out = new ArrayList<>();
        for (Keys.Duplicate d : Keys.duplicates(path, text)) {
            out.add(new TrailingComma.Problem(
                    d.start(),
                    d.end() - d.start(),
                    severity,
                    "Duplicate key '" + d.key() + "'",
                    null
            ));
        }
        return out;
    }
}
