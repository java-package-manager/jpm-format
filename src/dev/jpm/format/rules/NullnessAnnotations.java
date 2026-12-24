package dev.jpm.format.rules;

import com.sun.source.tree.AnnotatedTypeTree;
import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.ParameterizedTypeTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import dev.jpm.format.api.Context;
import dev.jpm.format.api.Fix;
import dev.jpm.format.api.Lint;
import dev.jpm.format.api.Severity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Nullness annotations from another library than the project's: JSpecify's by default, or the library the option
 * {@code preferred} names ({@link #FAMILIES}). With {@code "preferred": "any"}, a file that uses two libraries is
 * reported instead. Names are resolved by the file's imports, so no types are needed. The fix moves every annotation
 * of that library in the file to the preferred one, when each is {@code Nullable} or a non-null annotation and stands
 * on a simple type (not an array or a qualified name, where type-use and declaration annotations mean different
 * things), and the library is imported by single-type imports.
 */
public final class NullnessAnnotations implements Lint {
    public static final String ID = "NullnessAnnotations";

    /**
     * A library's package, and its annotations for "may be null" and "is not null".
     */
    record Family(String name, String pkg, String nullable, String nonNull, Set<String> others) {
    }

    static final List<Family> FAMILIES = List.of(
            new Family(
                    "jspecify",
                    "org.jspecify.annotations",
                    "Nullable",
                    "NonNull",
                    Set.of("NullMarked", "NullUnmarked")
            ),
            new Family("jetbrains", "org.jetbrains.annotations", "Nullable", "NotNull", Set.of("UnknownNullability")),
            new Family(
                    "jsr305",
                    "javax.annotation",
                    "Nullable",
                    "Nonnull",
                    Set.of("CheckForNull", "ParametersAreNonnullByDefault", "ParametersAreNullableByDefault")
            ),
            new Family("jakarta", "jakarta.annotation", "Nullable", "Nonnull", Set.of()),
            new Family(
                    "spotbugs",
                    "edu.umd.cs.findbugs.annotations",
                    "Nullable",
                    "NonNull",
                    Set.of("CheckForNull", "PossiblyNull", "UnknownNullness")
            ),
            new Family(
                    "checker",
                    "org.checkerframework.checker.nullness.qual",
                    "Nullable",
                    "NonNull",
                    Set.of("MonotonicNonNull", "PolyNull")
            ),
            new Family("android", "androidx.annotation", "Nullable", "NonNull", Set.of()),
            new Family("android-support", "android.support.annotation", "Nullable", "NonNull", Set.of()),
            new Family("eclipse", "org.eclipse.jdt.annotation", "Nullable", "NonNull", Set.of("NonNullByDefault")),
            new Family(
                    "spring",
                    "org.springframework.lang",
                    "Nullable",
                    "NonNull",
                    Set.of("NonNullApi", "NonNullFields")
            )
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
    public Severity severity() {
        return Severity.WARN;
    }

    @Override
    public String docs() {
        return Builtins.docs(id());
    }

    /**
     * An annotation of a library in the file, and whether the fix can move it: its kind is {@code nullable} or
     * {@code nonNull}, and it stands where both kinds of annotation mean the same.
     */
    private record Use(AnnotationTree tree, Family family, String simple, boolean movable) {
    }

    @Override
    public void check(Context ctx) {
        Object option = ctx.options().getOrDefault("preferred", "jspecify");
        String preferredName = String.valueOf(option);
        Family preferred = FAMILIES.stream()
                .filter(f -> f.name().equals(preferredName))
                .findFirst()
                .orElse(null);
        if (preferred == null && !preferredName.equals("any")) return;
        CompilationUnitTree cu = ctx.tree();
        Map<String, Family> single = new LinkedHashMap<>();
        Map<String, ImportTree> importOf = new LinkedHashMap<>();
        Set<Family> onDemand = new LinkedHashSet<>();
        for (ImportTree i : cu.getImports()) {
            if (i.isStatic()) continue;
            String q = i.getQualifiedIdentifier().toString();
            int dot = q.lastIndexOf('.');
            String pkg = q.substring(0, dot), simple = q.substring(dot + 1);
            for (Family f : FAMILIES) {
                if (!f.pkg().equals(pkg)) continue;
                if (simple.equals("*")) onDemand.add(f);
                else if (names(f).contains(simple)) {
                    single.put(simple, f);
                    importOf.put(simple, i);
                }
            }
        }
        List<Use> uses = new ArrayList<>();
        new TreePathScanner<Void, Void>() {
            @Override
            public Void visitAnnotation(AnnotationTree a, Void v) {
                String name = a.getAnnotationType().toString();
                Family f = null;
                String simple = name.substring(name.lastIndexOf('.') + 1);
                if (name.contains(".")) {
                    String pkg = name.substring(0, name.lastIndexOf('.'));
                    f = FAMILIES.stream()
                            .filter(x -> x.pkg().equals(pkg) && names(x).contains(simple))
                            .findFirst()
                            .orElse(null);
                } else if (single.containsKey(name)) {
                    f = single.get(name);
                } else {
                    List<Family> fs = onDemand.stream().filter(x -> names(x).contains(name)).toList();
                    if (fs.size() == 1) f = fs.getFirst();
                }
                if (f != null)
                    uses.add(new Use(a, f, simple, !name.contains(".") && movable(getCurrentPath(), f, simple)));
                return super.visitAnnotation(a, v);
            }
        }.scan(cu, null);
        if (uses.isEmpty()) return;
        if (preferred == null) {
            Family firstFamily = uses.getFirst().family();
            for (Use u : uses) {
                if (u.family() != firstFamily) {
                    ctx.report(
                            ctx.start(u.tree()),
                            ctx.end(u.tree()),
                            "Nullness annotation from " + u.family().pkg()
                                    + " in a file that also uses " + firstFamily.pkg(),
                            null
                    );
                }
            }
            return;
        }
        Map<Family, Fix> fixes = new LinkedHashMap<>();
        for (Use u : uses) {
            if (u.family() == preferred) continue;
            Fix fix = fixes.computeIfAbsent(u.family(), f -> fix(ctx, f, preferred, uses, single, importOf));
            String target = u.simple().equals(u.family().nullable())
                    ? preferred.nullable()
                    : u.simple().equals(u.family().nonNull()) ? preferred.nonNull() : null;
            ctx.report(
                    ctx.start(u.tree()),
                    ctx.end(u.tree()),
                    "@" + u.simple() + " is from " + u.family().pkg() + "; the project uses " + preferred.pkg()
                            + (target == null ? "" : " (@" + target + ")"),
                    fix
            );
        }
    }

    private static Set<String> names(Family f) {
        Set<String> out = new LinkedHashSet<>(f.others());
        out.add(f.nullable());
        out.add(f.nonNull());
        return out;
    }

    /**
     * True if the annotation at {@code path}, {@code simple} of {@code f}, says "nullable" or "not null" on a simple
     * type: a type-use annotation in a type, or one before a method's simple return type or a variable's simple type.
     */
    private static boolean movable(TreePath path, Family f, String simple) {
        if (!simple.equals(f.nullable()) && !simple.equals(f.nonNull())) return false;
        TreePath up = path.getParentPath();
        if (up == null) return false;
        if (up.getLeaf() instanceof AnnotatedTypeTree at) return simpleType(at.getUnderlyingType());
        TreePath decl = up.getParentPath();
        if (decl == null) return false;
        return switch (decl.getLeaf()) {
            case MethodTree m -> simpleType(m.getReturnType());
            case VariableTree v -> simpleType(v.getType());
            default -> false;
        };
    }

    private static boolean simpleType(Tree t) {
        return t instanceof IdentifierTree
                || t instanceof ParameterizedTypeTree p && p.getType() instanceof IdentifierTree;
    }

    /**
     * The edits that move every annotation of {@code from} in the file to {@code to}, or null if one cannot move or
     * the names would clash.
     */
    private static Fix fix(
            Context ctx,
            Family from,
            Family to,
            List<Use> uses,
            Map<String, Family> single,
            Map<String, ImportTree> importOf
    ) {
        List<Fix.Edit> edits = new ArrayList<>();
        Set<String> needed = new TreeSet<>();
        for (Use u : uses) {
            if (u.family() != from) continue;
            if (!u.movable()) return null;
            String target = u.simple().equals(from.nullable()) ? to.nullable() : to.nonNull();
            needed.add(target);
            Tree type = u.tree().getAnnotationType();
            edits.add(new Fix.Edit(ctx.start(type), ctx.end(type), target));
        }
        for (String n : needed) {
            Family owner = single.get(n);
            if (owner != null && owner != from && owner != to) return null;
        }
        List<ImportTree> old = new ArrayList<>();
        for (Map.Entry<String, Family> e : single.entrySet())
            if (e.getValue() == from) old.add(importOf.get(e.getKey()));
        if (old.isEmpty()) return null;
        StringBuilder added = new StringBuilder();
        for (String n : needed) {
            if (single.get(n) != to) {
                if (!added.isEmpty()) added.append('\n');
                added.append("import ").append(to.pkg()).append('.').append(n).append(';');
            }
        }
        String src = ctx.source();
        for (int k = 0; k < old.size(); k++) {
            int s = ctx.start(old.get(k)), e = ctx.end(old.get(k));
            if (k == 0 && !added.isEmpty()) {
                edits.add(new Fix.Edit(s, e, added.toString()));
            } else {
                int ls = src.lastIndexOf('\n', s - 1) + 1;
                int le = src.indexOf('\n', e);
                edits.add(
                        src.substring(ls, s).isBlank() && (le < 0 || src.substring(e, le).isBlank())
                                ? new Fix.Edit(ls, le < 0 ? src.length() : le + 1, "")
                                : new Fix.Edit(s, e, "")
                );
            }
        }
        return new Fix("Use " + to.pkg(), edits);
    }
}
