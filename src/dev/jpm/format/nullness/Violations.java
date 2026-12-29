package dev.jpm.format.nullness;

import com.sun.source.tree.ReturnTree;
import com.sun.source.util.TreePath;
import dev.jpm.format.api.TypeInfo;

import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Where a contract is wrong: clauses that do not fit the method they are on, and those its body breaks.
 */
public final class Violations {
    /**
     * The {@code return} at {@code at}, or null at the end of the body, certainly does not do what {@code clause} says.
     */
    public record Violation(Clause clause, ReturnTree at) {
    }

    private Violations() {
    }

    /**
     * Where the body of the method at {@code path} breaks {@code clauses}.
     */
    public static List<Violation> of(TypeInfo ti, TreePath path, List<Clause> clauses) {
        List<Violation> out = new ArrayList<>();
        for (int k = 0; k < clauses.size(); k++) {
            Clause c = clauses.get(k);
            if (c.effect() == Clause.Effect.ANY) continue;
            Analysis a = new Analysis(ti, path, Analysis.Mode.LENIENT);
            if (!a.run(c)) return out;
            for (Analysis.Return r : a.returns())
                if (r.certain() && !mayMatch(clauses.subList(0, k), r) && breaks(c, r))
                    out.add(new Violation(c, r.tree()));
        }
        return out;
    }

    /**
     * What is wrong with {@code c} on {@code e}, or null.
     */
    public static String problem(Clause c, ExecutableElement e) {
        int params = e.getParameters().size();
        if (c.args().size() != params) {
            return "the method has " + params + (params == 1 ? " parameter" : " parameters")
                    + ", but the clause '" + c + "' has " + c.args().size();
        }
        for (int k = 0; k < params; k++) {
            VariableElement p = e.getParameters().get(k);
            String wrong = wrong(c.args().get(k).name(), p.asType());
            if (wrong != null) return "parameter '" + p.getSimpleName() + "' " + wrong + ", in the clause '" + c + "'";
        }
        TypeMirror type = e.getReturnType();
        boolean nothing = type.getKind() == TypeKind.VOID;
        return switch (c.effect()) {
            case ANY, FAIL -> null;
            case THIS -> nothing || e.getModifiers().contains(Modifier.STATIC) || e.getKind() == ElementKind.CONSTRUCTOR
                    ? "'this' is only for instance methods that return something"
                    : null;
            case PARAM -> c.param() >= params
                    ? "there is no parameter " + (c.param() + 1)
                    : nothing ? "the method returns nothing, so its clauses can only end in 'fail'" : null;
            case NEW -> nothing && e.getKind() == ElementKind.METHOD || type.getKind().isPrimitive()
                    ? "'new' is only for methods that return an object"
                    : null;
            case NULL, NOT_NULL, TRUE, FALSE -> {
                if (nothing) yield "the method returns nothing, so its clauses can only end in 'fail'";
                String wrong = wrong(c.effect().name(), type);
                yield wrong == null ? null : "the result " + wrong + ", in the clause '" + c + "'";
            }
        };
    }

    private static String wrong(String constraint, TypeMirror type) {
        boolean primitive = type.getKind().isPrimitive();
        return switch (constraint) {
            case "NULL", "NOT_NULL" -> primitive ? "is primitive and never null" : null;
            case "TRUE", "FALSE" -> type.getKind() == TypeKind.BOOLEAN
                    || type.getKind() == TypeKind.TYPEVAR
                    || Set.of("Boolean", "Object").contains(type.toString().replaceAll(".*\\.", ""))
                    ? null
                    : "is not a boolean";
            default -> null;
        };
    }

    /**
     * True if one of {@code clauses}, which come first, may be the one that is about the path to {@code r}.
     */
    private static boolean mayMatch(List<Clause> clauses, Analysis.Return r) {
        for (Clause c : clauses) {
            boolean no = false;
            for (int k = 0; k < c.args().size(); k++) {
                no |= Boolean.FALSE.equals(Analysis.matches(c.args().get(k), r.arguments().get(k)));
            }
            if (!no) return true;
        }
        return false;
    }

    /**
     * True if what {@code r} returns is certainly not what {@code c} says.
     */
    private static boolean breaks(Clause c, Analysis.Return r) {
        Analysis.Val v = r.value();
        return switch (c.effect()) {
            case ANY -> false;
            case FAIL -> true;
            case NULL -> v.n() == Null.NON_NULL;
            case NOT_NULL -> v.n() == Null.NULL;
            case TRUE -> Boolean.FALSE.equals(v.bool());
            case FALSE -> Boolean.TRUE.equals(v.bool());
            case THIS -> v.n() == Null.NULL || v.origin() != null && !v.origin().equals("this");
            case NEW -> v.n() == Null.NULL || v.origin() != null && !v.origin().equals("new");
            case PARAM -> {
                Analysis.Val p = r.arguments().get(c.param());
                if (v.origin() != null) yield !v.origin().equals("param" + (c.param() + 1)) && v.id() != p.id();
                yield v.n() == Null.NULL && p.n() == Null.NON_NULL || v.n() == Null.NON_NULL && p.n() == Null.NULL;
            }
        };
    }
}
