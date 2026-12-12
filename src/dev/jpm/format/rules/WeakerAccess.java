package dev.jpm.format.rules;

import dev.jpm.format.api.Context;
import dev.jpm.format.api.Lint;
import dev.jpm.format.api.Severity;

/**
 * A method or field whose access can be weaker: every use is in its own top-level class (it can be {@code private})
 * or in its own package (it can be package-private). A project-wide rule: the engine runs it over every file of the
 * project's modules at once, after the files ({@code ProjectRules}); {@link #check} does nothing. Needs types, and is
 * off by default, as a library's public members are used by other projects.
 */
public final class WeakerAccess implements Lint {
    public static final String ID = "WeakerAccess";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String category() {
        return "style";
    }

    @Override
    public Severity severity() {
        return Severity.OFF;
    }

    @Override
    public String docs() {
        return Builtins.docs(id());
    }

    @Override
    public boolean typeAware() {
        return true;
    }

    @Override
    public void check(Context ctx) {
    }
}
