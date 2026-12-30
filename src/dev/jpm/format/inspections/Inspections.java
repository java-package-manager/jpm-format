package dev.jpm.format.inspections;

import java.util.ArrayList;
import java.util.List;

/**
 * Every built-in inspection, in the order docs/inspections.md lists them.
 */
public final class Inspections {
    private Inspections() {
    }

    public static List<Inspection> all() {
        List<Inspection> out = new ArrayList<>();
        out.addAll(ControlFlow.all());
        out.addAll(Declarations.all());
        out.addAll(Expressions.all());
        out.addAll(Calls.all());
        out.addAll(Values.all());
        out.addAll(Mistakes.all());
        out.addAll(Comparisons.all());
        out.addAll(Contents.all());
        out.addAll(Loops.all());
        out.addAll(Redundant.all());
        out.addAll(Shorthands.all());
        out.addAll(Members.all());
        out.addAll(Concurrency.all());
        out.addAll(Monitors.all());
        out.addAll(Sharing.all());
        out.addAll(Resources.all());
        out.addAll(Costs.all());
        out.addAll(Bulk.all());
        out.addAll(Strings.all());
        out.addAll(Patterns.all());
        out.addAll(Migrations.all());
        out.addAll(NewerJava.all());
        out.addAll(Library.all());
        out.addAll(Replacements.all());
        out.addAll(Javadoc.all());
        out.addAll(Nullness.all());
        out.addAll(Annotations.all());
        out.addAll(ProjectWide.all());
        return List.copyOf(out);
    }
}
