package dev.jpm.format.style;

import dev.jpm.format.api.Formatter;

import java.util.Locale;

/**
 * A rule of the {@code jpm} style next to its layout engine, {@code JavaFormat}. These rules are on with the formatter, unless
 * {@code java.style} picks another formatter, whose output stays as it is.
 */
public interface StyleRule extends Formatter {
    String DOCS = "https://github.com/java-package-manager/jpm-format/blob/main/docs/rules.md#";

    @Override
    default String category() {
        return "format";
    }

    @Override
    default String docs() {
        return DOCS + id().toLowerCase(Locale.ROOT);
    }
}
