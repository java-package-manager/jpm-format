package dev.jpm.format.nullness;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.type.TypeMirror;
import java.util.ArrayList;
import java.util.List;

/**
 * The numbers an annotation allows, such as JetBrains' {@code @Range} or the Checker Framework's {@code @Positive}, and its
 * name. Those of Bean Validation do not count: what they are on gets a wrong number first and is validated then.
 */
public record Limit(Range range, String annotation) {
    /**
     * What the annotations on {@code target}, a variable or a method for its result, or on its type allow; or null.
     */
    public static Limit of(Element target) {
        TypeMirror type = target instanceof ExecutableElement m ? m.getReturnType() : target.asType();
        List<AnnotationMirror> all = new ArrayList<>(target.getAnnotationMirrors());
        if (type != null) all.addAll(type.getAnnotationMirrors());
        if (all.isEmpty() || Range.of(type) == null) return null;
        for (AnnotationMirror a : all) {
            Range r = range(a);
            if (r != null) return new Limit(r, "@" + NullAnnotations.name(a));
        }
        return null;
    }

    private static Range range(AnnotationMirror a) {
        String q = NullAnnotations.qualified(a);
        if (q.contains(".validation.")) return null;
        if (q.equals("org.jetbrains.annotations.Range") || q.equals("androidx.annotation.IntRange")) {
            long from = NullAnnotations.value(a, "from") instanceof Long x ? x : Long.MIN_VALUE;
            long to = NullAnnotations.value(a, "to") instanceof Long x ? x : Long.MAX_VALUE;
            return from > to ? null : new Range(from, to);
        }
        return switch (NullAnnotations.name(a)) {
            case "Positive" -> new Range(1, Long.MAX_VALUE);
            case "PositiveOrZero", "NonNegative" -> new Range(0, Long.MAX_VALUE);
            case "Negative" -> new Range(Long.MIN_VALUE, -1);
            case "NegativeOrZero", "NonPositive" -> new Range(Long.MIN_VALUE, 0);
            default -> null;
        };
    }

    /**
     * In words: {@code at least 1}.
     */
    public String describe() {
        return range.from() == Long.MIN_VALUE
                ? "at most " + range.to()
                : range.to() == Long.MAX_VALUE ? "at least " + range.from() : range.from() + " to " + range.to();
    }
}
