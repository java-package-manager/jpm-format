package dev.jpm.format.rules;

import dev.jpm.format.api.Context;
import dev.jpm.format.api.Lint;
import dev.jpm.format.api.Severity;

import java.util.Set;

/**
 * A method or field that is not private and that nothing in the project uses ({@link UnusedPrivateMember} reports
 * private ones). A project-wide rule: the engine runs it over every file of the project's modules at once, after the
 * files ({@code ProjectRules}); {@link #check} does nothing. Needs types, and is off by default, as a library's public
 * members are used by other projects.
 */
public final class UnusedDeclaration implements Lint {
    public static final String ID = "UnusedDeclaration";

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
        return Severity.OFF;
    }

    @Override
    public String docs() {
        return Builtins.docs(id());
    }

    @Override
    public Set<String> aliases() {
        return Set.of("unused");
    }

    @Override
    public boolean typeAware() {
        return true;
    }

    @Override
    public void check(Context ctx) {
    }
}
