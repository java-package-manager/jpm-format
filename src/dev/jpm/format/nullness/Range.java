package dev.jpm.format.nullness;

import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;

/**
 * The integers {@code from} to {@code to}, both included: what a value may be.
 */
public record Range(long from, long to) {
    static Range of(long value) {
        return new Range(value, value);
    }

    /**
     * What a value of {@code type} may be, if it is an integer, a character or a box of one; else null.
     */
    public static Range of(TypeMirror type) {
        if (type == null) return null;
        String name = type instanceof DeclaredType d ? d.asElement().toString() : type.getKind().toString();
        return switch (name) {
            case "BYTE", "java.lang.Byte" -> new Range(Byte.MIN_VALUE, Byte.MAX_VALUE);
            case "SHORT", "java.lang.Short" -> new Range(Short.MIN_VALUE, Short.MAX_VALUE);
            case "CHAR", "java.lang.Character" -> new Range(Character.MIN_VALUE, Character.MAX_VALUE);
            case "INT", "java.lang.Integer" -> new Range(Integer.MIN_VALUE, Integer.MAX_VALUE);
            case "LONG", "java.lang.Long" -> new Range(Long.MIN_VALUE, Long.MAX_VALUE);
            default -> null;
        };
    }

    public boolean isOne() {
        return from == to;
    }

    boolean within(Range o) {
        return from >= o.from && to <= o.to;
    }

    /**
     * What is in both, or null if nothing is.
     */
    public Range and(Range o) {
        long a = Math.max(from, o.from), b = Math.min(to, o.to);
        return a > b ? null : new Range(a, b);
    }

    /**
     * The smallest range that has both.
     */
    public Range or(Range o) {
        return new Range(Math.min(from, o.from), Math.max(to, o.to));
    }

    /**
     * This without {@code o}, or null if nothing is left; all of it if {@code o} is in the middle.
     */
    Range without(Range o) {
        if (within(o)) return null;
        if (and(o) == null) return this;
        if (o.from <= from) return new Range(o.to + 1, to);
        return o.to >= to ? new Range(from, o.from - 1) : this;
    }

    /**
     * What of this is less than something in {@code o}, or null.
     */
    Range below(Range o) {
        return o.to == Long.MIN_VALUE ? null : and(new Range(Long.MIN_VALUE, o.to - 1));
    }

    /**
     * What of this is greater than something in {@code o}, or null.
     */
    Range above(Range o) {
        return o.from == Long.MAX_VALUE ? null : and(new Range(o.from + 1, Long.MAX_VALUE));
    }

    /**
     * In words, for a value that may be any of {@code all}: {@code less than 1}.
     */
    public String describe(Range all) {
        boolean chars = all.equals(new Range(Character.MIN_VALUE, Character.MAX_VALUE));
        if (isOne()) return text(from, chars);
        if (from == all.from) return to == all.to ? "anything" : "less than " + text(to + 1, chars);
        return to == all.to ? "greater than " + text(from - 1, chars) : text(from, chars) + " to " + text(to, chars);
    }

    private static String text(long n, boolean isChar) {
        return isChar && n > ' ' && n < 127 ? "'" + (char) n + "'" : Long.toString(n);
    }
}
