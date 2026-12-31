package dev.jpm.format.rules;

import com.sun.source.tree.ArrayAccessTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.SourcePositions;
import dev.jpm.format.api.Context;
import dev.jpm.format.api.Lint;
import dev.jpm.format.api.Severity;
import dev.jpm.format.api.TypeInfo;
import dev.jpm.format.nullness.Analysis;
import dev.jpm.format.nullness.Bodies;
import dev.jpm.format.nullness.Null;
import dev.jpm.format.nullness.NullAnnotations;

import java.util.IdentityHashMap;
import java.util.Map;

/**
 * A value that may be {@code null}, by a nullness annotation, a contract or a check of it, where {@code null} fails or is not
 * allowed: dereferenced, unboxed, or passed, returned or assigned where an annotation forbids it. What fails on every
 * path is left to IntelliJ's {@code DataFlowIssue}. Also nullness annotations that say too much
 * ({@link NeedlessNullness}). Needs types.
 */
public final class Nullability implements Lint {
    public static final String ID = "Nullability";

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
        return Severity.WARN;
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
        TypeInfo ti = ctx.types().orElse(null);
        if (ti == null) return;
        NeedlessNullness.check(ctx, ti);
        Map<Tree, Analysis.Kind> certain = new IdentityHashMap<>();
        for (Analysis a : Bodies.of(ti, Analysis.Mode.CERTAIN)) {
            for (Analysis.Event e : a.events())
                if (e.operand() != null && e.alwaysNull()) certain.put(e.tree(), e.kind());
        }
        boolean lookups = Boolean.TRUE.equals(ctx.options().get("lookups"));
        SourcePositions at = ti.trees().getSourcePositions();
        for (Analysis a : Bodies.of(ti, Analysis.Mode.LENIENT)) {
            for (Analysis.Event e : a.events()) {
                Analysis.Val v = e.values().stream()
                        .filter(x -> (x.n() == Null.NULL || x.n() == Null.MAYBE)
                                && (lookups
                                        || !Analysis.MISSING_KEY.equals(x.why())
                                                && !Analysis.NO_ELEMENT.equals(x.why())))
                        .findFirst()
                        .orElse(null);
                if (v == null || certain.get(e.tree()) == e.kind()) continue;
                String operand = text(ctx, at, ti, e.operand());
                String problem = switch (e.kind()) {
                    case DEREFERENCE -> dereference(e.tree(), operand) + " may produce 'NullPointerException'";
                    case UNBOXING -> "Unboxing of '" + operand + "' may produce 'NullPointerException'";
                    case ARGUMENT -> target(
                            e,
                            "Argument '" + operand + "' may be null, but " + parameter(e)
                    );
                    case RETURN -> target(e, "'" + operand + "' may be null, but the method's result is ");
                    case ASSIGNMENT -> target(
                            e,
                            "'" + operand + "' may be null, but '" + e.target().getSimpleName() + "' is "
                    );
                    default -> null;
                };
                if (problem == null) continue;
                String why = v.why() != null
                        ? ": " + v.why()
                        : v.n() == Null.NULL ? ": it is null on a path to here" : "";
                Tree where = e.kind() == Analysis.Kind.DEREFERENCE ? e.tree() : e.operand();
                ctx.report(
                        (int) at.getStartPosition(ti.tree(), where),
                        (int) at.getEndPosition(ti.tree(), where),
                        problem + why,
                        null
                );
            }
        }
    }

    /**
     * {@code message} and what forbids null, or null if nothing does.
     */
    private static String target(Analysis.Event e, String message) {
        NullAnnotations.Declared d = NullAnnotations.of(e.target());
        return d.value() == Null.NON_NULL ? message + d.why() : null;
    }

    private static String parameter(Analysis.Event e) {
        return NullAnnotations.refusing(e.target()) != null
                ? "an argument is "
                : "parameter '" + e.target().getSimpleName() + "' is ";
    }

    private static String dereference(Tree t, String operand) {
        return switch (t) {
            case MemberSelectTree m -> "'" + m.getIdentifier() + "' of '" + operand + "'";
            case MemberReferenceTree m -> "'::" + m.getName() + "' of '" + operand + "'";
            case ArrayAccessTree ignored -> "Array access of '" + operand + "'";
            default -> "Dereference of '" + operand + "'";
        };
    }

    private static String text(Context ctx, SourcePositions at, TypeInfo ti, Tree t) {
        int start = (int) at.getStartPosition(ti.tree(), t), end = (int) at.getEndPosition(ti.tree(), t);
        if (start < 0 || end < start) return t.toString();
        String text = ctx.source().substring(start, end).replaceAll("\\s+", " ");
        return text.length() <= 60 ? text : text.substring(0, 57) + "...";
    }
}
