package dev.jpm.format.nullness;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import java.util.List;
import java.util.Set;

/**
 * What nullness annotations say about a declaration, from any of the common libraries: annotations on the declaration
 * or its type, JSR 305's nicknames for them, and the defaults that a method, class, package or module sets.
 */
public final class NullAnnotations {
    private static final Set<String> NON_NULL = Set.of(
            "NonNull", "NotNull", "Nonnull", "NonNullDecl", "RecentlyNonNull"
    );
    private static final Set<String> NULLABLE = Set.of(
            "Nullable",
            "CheckForNull",
            "PossiblyNull",
            "NullableDecl",
            "NullableType",
            "RecentlyNullable",
            "MonotonicNonNull"
    );
    private static final Set<String> UNKNOWN = Set.of(
            "UnknownNullability", "UnknownNullness", "PolyNull", "NullnessUnspecified"
    );

    /**
     * What a declaration says: {@code why} is the annotation it comes from, {@code explicit} whether that is on the
     * declaration itself, not a default.
     */
    public record Declared(Null value, String why, boolean explicit) {
        static final Declared NOTHING = new Declared(Null.UNKNOWN, null, false);
    }

    private NullAnnotations() {
    }

    /**
     * What the annotations say about the variable {@code e}, or about what the method {@code e} returns, and that the
     * parameters of {@code List.of} and the like take no null. No default makes a
     * {@code Void} non-null, as {@code null} is all it can be.
     */
    public static Declared of(Element e) {
        TypeMirror type = e instanceof ExecutableElement m ? m.getReturnType() : e.asType();
        if (type == null || type.getKind().isPrimitive() || type.getKind() == TypeKind.VOID) return Declared.NOTHING;
        for (AnnotationMirror a : e.getAnnotationMirrors()) {
            Null n = meaning(a);
            if (n == null) continue;
            if (type.getKind() == TypeKind.ARRAY && typeUse(a) && !ofType(type).explicit())
                return new Declared(Null.UNKNOWN, null, true);
            return explicit(a, n);
        }
        Declared onType = ofType(type);
        if (onType.explicit()) return onType;
        String refusing = refusing(e);
        return refusing == null ? ofDefault(e) : new Declared(Null.NON_NULL, "never null in '" + refusing + "'", false);
    }

    /**
     * The method of the JDK whose parameter {@code e} is, such as {@code List.of()}, if it throws for null, or null. The JDK's
     * parameters have no names to report.
     */
    public static String refusing(Element e) {
        return e.getKind() == ElementKind.PARAMETER
                && e.getEnclosingElement() instanceof ExecutableElement m
                && Library.refusesNull(m)
                ? m.getEnclosingElement().getSimpleName() + "." + m.getSimpleName() + "()"
                : null;
    }

    /**
     * What {@link #of} would say about {@code e} without annotations on {@code e} itself.
     */
    public static Declared ofDefault(Element e) {
        TypeMirror type = e instanceof ExecutableElement m ? m.getReturnType() : e.asType();
        if (type.getKind() != TypeKind.DECLARED && type.getKind() != TypeKind.ARRAY) return Declared.NOTHING;
        if (type instanceof DeclaredType d
                && ((TypeElement) d.asElement()).getQualifiedName().contentEquals("java.lang.Void")) {
            return Declared.NOTHING;
        }
        return byDefault(e);
    }

    /**
     * What the annotations on {@code type} itself say, not those on its type arguments or its array's elements.
     */
    public static Declared ofType(TypeMirror type) {
        if (type == null) return Declared.NOTHING;
        for (AnnotationMirror a : type.getAnnotationMirrors()) {
            Null n = meaning(a);
            if (n != null) return explicit(a, n);
        }
        return Declared.NOTHING;
    }

    /**
     * What the annotations say about the elements of the array {@code e} is.
     */
    static Declared ofElements(Element e) {
        TypeMirror type = e instanceof ExecutableElement m ? m.getReturnType() : e.asType();
        return type instanceof ArrayType a ? ofType(a.getComponentType()) : Declared.NOTHING;
    }

    private static Declared explicit(AnnotationMirror a, Null n) {
        return new Declared(n, "annotated as @" + name(a), true);
    }

    /**
     * What {@code a} says about the declaration it is on, or null if it is no nullness annotation.
     */
    public static Null meaning(AnnotationMirror a) {
        Null own = own(a);
        if (own != null) return own;
        List<? extends AnnotationMirror> meta = a.getAnnotationType().asElement().getAnnotationMirrors();
        if (meta.stream().noneMatch(m -> name(m).equals("TypeQualifierNickname"))) return null;
        for (AnnotationMirror m : meta)
            if (own(m) != null) return own(m);
        return null;
    }

    private static Null own(AnnotationMirror a) {
        String n = name(a);
        if (NULLABLE.contains(n)) return Null.MAYBE;
        if (UNKNOWN.contains(n)) return Null.UNKNOWN;
        if (!NON_NULL.contains(n) || qualified(a).contains(".validation.")) return null;
        String when = String.valueOf(value(a, "when"));
        if (when.endsWith("MAYBE") || when.endsWith("NEVER")) return Null.MAYBE;
        return when.endsWith("UNKNOWN") ? Null.UNKNOWN : Null.NON_NULL;
    }

    /**
     * What the nearest default around {@code e} says. Local variables, parameters of lambdas and the parameter of
     * {@code equals} have none.
     */
    private static Declared byDefault(Element e) {
        String where;
        if (e.getKind() == ElementKind.PARAMETER) {
            if (!(e.getEnclosingElement() instanceof ExecutableElement m)
                    || !m.getParameters().contains((VariableElement) e))
                return Declared.NOTHING;
            if (m.getSimpleName().contentEquals("equals") && m.getParameters().size() == 1) return Declared.NOTHING;
            where = "PARAMETER";
        } else if (e.getKind() == ElementKind.METHOD) {
            where = "METHOD";
        } else if (e.getKind().isField()) {
            where = "FIELD";
        } else {
            return Declared.NOTHING;
        }
        for (Element x = e; x != null; x = x.getEnclosingElement()) {
            for (AnnotationMirror a : x.getAnnotationMirrors()) {
                Null n = defaults(a, where);
                if (n == null) continue;
                if (n == Null.UNKNOWN) return Declared.NOTHING;
                String code = "@" + name(a) + " code";
                return new Declared(n, n == Null.NON_NULL ? "not @Nullable in " + code : "nullable in " + code, false);
            }
        }
        return Declared.NOTHING;
    }

    /**
     * The annotation that makes types non-null within others too, such as type arguments, where {@code e} is declared:
     * {@code @NullMarked} or {@code @NotNullByDefault}, by its name; null if there is none.
     */
    public static String marked(Element e) {
        for (Element x = e; x != null; x = x.getEnclosingElement()) {
            for (AnnotationMirror a : x.getAnnotationMirrors()) {
                switch (name(a)) {
                    case "NullMarked", "NotNullByDefault" -> {
                        return name(a);
                    }
                    case "NullUnmarked" -> {
                        return null;
                    }
                    default -> {
                    }
                }
            }
        }
        return null;
    }

    /**
     * True if the annotation type {@code a} only says that something is not null. Lombok's generates a check.
     */
    public static boolean saysNonNull(TypeElement a) {
        String q = a.getQualifiedName().toString();
        return NON_NULL.contains(a.getSimpleName().toString())
                && !q.contains(".validation.")
                && !q.startsWith("lombok.");
    }

    /**
     * True if {@code a} is the type of a nullness annotation.
     */
    public static boolean isNullness(Element a) {
        if (a == null) return false;
        String n = a.getSimpleName().toString();
        return NON_NULL.contains(n) || NULLABLE.contains(n) || UNKNOWN.contains(n);
    }

    /**
     * True if the annotation type {@code a} says that something may be null.
     */
    public static boolean saysNullable(TypeElement a) {
        return NULLABLE.contains(a.getSimpleName().toString());
    }

    /**
     * What {@code a} makes the default for a {@code PARAMETER}, {@code METHOD} (its result) or {@code FIELD}, or null.
     */
    private static Null defaults(AnnotationMirror a, String where) {
        switch (name(a)) {
            case "NullMarked", "NotNullByDefault" -> {
                return Null.NON_NULL;
            }
            case "NullUnmarked" -> {
                return Null.UNKNOWN;
            }
            case "ParametersAreNonnullByDefault" -> {
                return where.equals("PARAMETER") ? Null.NON_NULL : null;
            }
            case "ParametersAreNullableByDefault" -> {
                return where.equals("PARAMETER") ? Null.MAYBE : null;
            }
            case "NonNullApi" -> {
                return where.equals("FIELD") ? null : Null.NON_NULL;
            }
            case "NonNullFields" -> {
                return where.equals("FIELD") ? Null.NON_NULL : null;
            }
            case "NonNullByDefault" -> {
                if (!(value(a, "value") instanceof List<?> places)) return Null.NON_NULL;
                if (places.isEmpty()) return Null.UNKNOWN;
                String place = where.equals("METHOD") ? "RETURN_TYPE" : where;
                return places.stream().anyMatch(p -> p.toString().endsWith(place)) ? Null.NON_NULL : null;
            }
            default -> {
                List<? extends AnnotationMirror> meta = a.getAnnotationType().asElement().getAnnotationMirrors();
                Null says = null;
                boolean here = false;
                for (AnnotationMirror m : meta) {
                    if (own(m) != null) says = own(m);
                    here |= name(m).equals("TypeQualifierDefault")
                            && value(m, "value") instanceof List<?> places
                            && places.stream().anyMatch(p -> p.toString().endsWith(where));
                }
                return here ? says : null;
            }
        }
    }

    private static boolean typeUse(AnnotationMirror a) {
        return typeUse(a.getAnnotationType().asElement());
    }

    /**
     * True if the annotation type {@code a} is for types: before an array, it is about the elements.
     */
    public static boolean typeUse(Element a) {
        for (AnnotationMirror m : a.getAnnotationMirrors()) {
            if (name(m).equals("Target")) return String.valueOf(value(m, "value")).contains("TYPE_USE");
        }
        return false;
    }

    /**
     * The simple name of {@code a}'s type.
     */
    public static String name(AnnotationMirror a) {
        return a.getAnnotationType().asElement().getSimpleName().toString();
    }

    /**
     * The qualified name of {@code a}'s type.
     */
    public static String qualified(AnnotationMirror a) {
        return ((TypeElement) a.getAnnotationType().asElement()).getQualifiedName().toString();
    }

    /**
     * The value {@code a} is written with for its element {@code name}, or null.
     */
    public static Object value(AnnotationMirror a, String name) {
        for (var v : a.getElementValues().entrySet()) {
            if (v.getKey().getSimpleName().contentEquals(name)) {
                AnnotationValue value = v.getValue();
                return value.getValue();
            }
        }
        return null;
    }
}
